/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "airphotoedit.h"

#include "src/model/air/airphoto.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QMap>
#include <QSaveFile>
#include <QTransform>
#include <QtEndian>

#include <algorithm>
#include <cmath>

namespace Air {
namespace PhotoEdit {

namespace {

/** The folder of each edit written begins so; discard removes no other. */
const QString folderPrefix = QStringLiteral("edit-");
/** The name of an edit whose photo has no name before its suffix: the one the desktop gives a picture it makes. */
const QString unnamed = QStringLiteral("Khandaq_Image");

int halfUp(double value)
{
    return static_cast<int>(std::floor(value + 0.5));
}

void say(Step* step, Step what)
{
    if (step) {
        *step = what;
    }
}

/** The start of an APP2 segment that holds a part of a colour profile, before its number and the count of parts. */
const QByteArray iccMark("ICC_PROFILE\0", 12);
/** The most of a profile one segment holds: 65535 less the length field, the mark and the two counts. */
constexpr int iccPartBytes = 65535 - 2 - 12 - 2;
/** The most of a file read for its profile: a JPEG's and a PNG's stand before their pixels. */
constexpr qint64 iccReadMost = 16 * 1024 * 1024;
/** The most compressed bytes of a PNG's profile inflated. */
constexpr int iccCompressedMost = 64 * 1024;

/** Whether bytes are a whole ICC profile of the RGB colour space: its size, its signature and its space. */
bool rgbProfile(const QByteArray& icc)
{
    if (icc.size() < 132 || icc.size() > iccMostBytes) {
        return false;
    }
    const auto* const bytes = reinterpret_cast<const uchar*>(icc.constData());
    return qFromBigEndian<quint32>(bytes) == static_cast<quint32>(icc.size()) && icc.mid(36, 4) == "acsp"
           && icc.mid(16, 4) == "RGB ";
}

QByteArray iccOfJpeg(const QByteArray& data)
{
    const int size = data.size();
    const auto byte = [&data](int index) { return static_cast<uchar>(data.at(index)); };
    QMap<int, QByteArray> parts;
    int count = 0;
    int at = 2;
    while (at + 4 <= size && byte(at) == 0xFF) {
        const uchar marker = byte(at + 1);
        if (marker == 0xDA || marker == 0xD9) {
            break;
        }
        const int length = (byte(at + 2) << 8) | byte(at + 3);
        if (length < 2 || at + 2 + length > size) {
            return QByteArray();
        }
        const QByteArray body = data.mid(at + 4, length - 2);
        if (marker == 0xE2 && body.startsWith(iccMark) && body.size() >= iccMark.size() + 2) {
            const int number = static_cast<uchar>(body.at(iccMark.size()));
            const int of = static_cast<uchar>(body.at(iccMark.size() + 1));
            if (number < 1 || of < 1 || number > of || (count != 0 && of != count) || parts.contains(number)) {
                return QByteArray();
            }
            count = of;
            parts.insert(number, body.mid(iccMark.size() + 2));
        }
        at += 2 + length;
    }
    if (count == 0 || parts.size() != count) {
        return QByteArray();
    }
    QByteArray icc;
    for (const QByteArray& part : parts) {
        icc += part;
    }
    return icc;
}

QByteArray iccOfPng(const QByteArray& data)
{
    const int size = data.size();
    int at = 8;
    while (at + 12 <= size) {
        const auto* const head = reinterpret_cast<const uchar*>(data.constData() + at);
        const quint32 length = qFromBigEndian<quint32>(head);
        const QByteArray type = data.mid(at + 4, 4);
        if (length > static_cast<quint32>(size - at - 12)) {
            return QByteArray();
        }
        if (type == "iCCP") {
            const QByteArray body = data.mid(at + 8, static_cast<int>(length));
            // A name of 1 to 79 bytes, its end, the method (0, deflate), then the zlib stream.
            const int end = body.indexOf('\0');
            if (end < 1 || end > 79 || end + 2 > body.size() || body.at(end + 1) != 0) {
                return QByteArray();
            }
            const QByteArray stream = body.mid(end + 2);
            if (stream.size() > iccCompressedMost) {
                return QByteArray();
            }
            // qUncompress reads a zlib stream after the size it expects, which only sizes its first try.
            QByteArray framed(4, '\0');
            qToBigEndian<quint32>(65536, reinterpret_cast<uchar*>(framed.data()));
            return qUncompress(framed + stream);
        }
        if (type == "IDAT" || type == "IEND") {
            break;
        }
        at += 12 + static_cast<int>(length);
    }
    return QByteArray();
}

/** The least side of a frame on a picture of bounds. */
double leastOn(const QSize& bounds)
{
    return std::max(1, std::min({leastSide, bounds.width(), bounds.height()}));
}

/** A frame of doubles as whole pixels, on the picture. */
QRect onPicture(double x, double y, double width, double height, const QSize& bounds)
{
    const int w = std::max(1, std::min(bounds.width(), halfUp(width)));
    const int h = std::max(1, std::min(bounds.height(), halfUp(height)));
    const int left = std::max(0, std::min(bounds.width() - w, halfUp(x)));
    const int top = std::max(0, std::min(bounds.height() - h, halfUp(y)));
    return QRect(left, top, w, h);
}

bool hasLeft(Grip grip)
{
    return grip == Grip::Left || grip == Grip::TopLeft || grip == Grip::BottomLeft;
}
bool hasRight(Grip grip)
{
    return grip == Grip::Right || grip == Grip::TopRight || grip == Grip::BottomRight;
}
bool hasTop(Grip grip)
{
    return grip == Grip::Top || grip == Grip::TopLeft || grip == Grip::TopRight;
}
bool hasBottom(Grip grip)
{
    return grip == Grip::Bottom || grip == Grip::BottomLeft || grip == Grip::BottomRight;
}

/** The width of a frame held to ratio, within the room it has and at least its least side both ways. */
double heldWidth(double wanted, double roomWidth, double roomHeight, double ratio, double least)
{
    const double most = std::min(roomWidth, roomHeight * ratio);
    const double fewest = std::max(least, least * ratio);
    return std::max(std::min(wanted, most), std::min(fewest, most));
}

} // namespace

double valueOf(Ratio ratio, const QSize& picture)
{
    switch (ratio) {
    case Ratio::Free:
        return 0;
    case Ratio::Original:
        return picture.height() > 0 ? static_cast<double>(picture.width()) / picture.height() : 0;
    case Ratio::Square:
        return 1;
    case Ratio::FourThree:
        return 4.0 / 3.0;
    case Ratio::ThreeFour:
        return 3.0 / 4.0;
    case Ratio::SixteenNine:
        return 16.0 / 9.0;
    case Ratio::NineSixteen:
        return 9.0 / 16.0;
    }
    return 0;
}

Ratio turnedRatio(Ratio ratio)
{
    switch (ratio) {
    case Ratio::FourThree:
        return Ratio::ThreeFour;
    case Ratio::ThreeFour:
        return Ratio::FourThree;
    case Ratio::SixteenNine:
        return Ratio::NineSixteen;
    case Ratio::NineSixteen:
        return Ratio::SixteenNine;
    default:
        return ratio;
    }
}

bool Edit::operator==(const Edit& other) const
{
    return turns == other.turns && crop == other.crop && ratio == other.ratio;
}

bool Edit::operator!=(const Edit& other) const
{
    return !(*this == other);
}

QSize turnedSize(const QSize& size, int turns)
{
    return (turns % 2 != 0) ? size.transposed() : size;
}

QRect turnedLeft(const QRect& rect, const QSize& size)
{
    // A point (x, y) of a picture W wide is (y, W - x) once the picture is turned a quarter to the left.
    return QRect(rect.y(), size.width() - rect.x() - rect.width(), rect.height(), rect.width());
}

QRect frameOf(const Edit& edit, const QSize& upright)
{
    const QRect whole(QPoint(0, 0), turnedSize(upright, edit.turns));
    if (edit.crop.isNull()) {
        return whole;
    }
    const QRect frame = edit.crop.intersected(whole);
    return frame.isEmpty() ? whole : frame;
}

bool changesNothing(const Edit& edit, const QSize& upright)
{
    return edit.turns % 4 == 0 && frameOf(edit, upright) == QRect(QPoint(0, 0), upright);
}

Edit turned(const Edit& edit, const QSize& upright)
{
    const QSize before = turnedSize(upright, edit.turns);
    Edit out;
    out.turns = (edit.turns + 1) % 4;
    out.crop = edit.crop.isNull() ? QRect() : turnedLeft(frameOf(edit, upright), before);
    out.ratio = turnedRatio(edit.ratio);
    return out;
}

Edit withRatio(const Edit& edit, Ratio ratio, const QSize& upright)
{
    Edit out = edit;
    out.ratio = ratio;
    const QSize bounds = turnedSize(upright, edit.turns);
    const double value = valueOf(ratio, bounds);
    if (value <= 0 || bounds.isEmpty()) {
        return out;
    }
    double width = bounds.width();
    double height = bounds.height();
    if (width / height > value) {
        width = height * value;
    } else {
        height = width / value;
    }
    const QRect frame = frameOf(edit, upright);
    const QPointF middle = QRectF(frame).center();
    out.crop = onPicture(middle.x() - width / 2.0, middle.y() - height / 2.0, width, height, bounds);
    return out;
}

QRect moved(const QRect& frame, const QPoint& delta, const QSize& bounds)
{
    const int left = std::max(0, std::min(bounds.width() - frame.width(), frame.x() + delta.x()));
    const int top = std::max(0, std::min(bounds.height() - frame.height(), frame.y() + delta.y()));
    return QRect(left, top, frame.width(), frame.height());
}

QRect dragged(const QRect& frame, Grip grip, const QPoint& delta, const QSize& bounds, double ratio)
{
    if (grip == Grip::None || bounds.isEmpty()) {
        return frame;
    }
    if (grip == Grip::Inside) {
        return moved(frame, delta, bounds);
    }
    const double least = leastOn(bounds);
    const double width = bounds.width();
    const double height = bounds.height();
    double left = frame.x();
    double top = frame.y();
    double right = frame.x() + frame.width();
    double bottom = frame.y() + frame.height();

    if (ratio <= 0) {
        if (hasLeft(grip)) {
            left = std::max(0.0, std::min(right - least, left + delta.x()));
        }
        if (hasRight(grip)) {
            right = std::min(width, std::max(left + least, right + delta.x()));
        }
        if (hasTop(grip)) {
            top = std::max(0.0, std::min(bottom - least, top + delta.y()));
        }
        if (hasBottom(grip)) {
            bottom = std::min(height, std::max(top + least, bottom + delta.y()));
        }
        return onPicture(left, top, right - left, bottom - top, bounds);
    }

    const bool corner = (hasLeft(grip) || hasRight(grip)) && (hasTop(grip) || hasBottom(grip));
    if (corner) {
        // The opposite corner stays; the side that moved further leads, the other follows the ratio.
        const double anchorX = hasLeft(grip) ? right : left;
        const double anchorY = hasTop(grip) ? bottom : top;
        const double wantedWidth = hasLeft(grip) ? anchorX - (left + delta.x()) : (right + delta.x()) - anchorX;
        const double wantedHeight = hasTop(grip) ? anchorY - (top + delta.y()) : (bottom + delta.y()) - anchorY;
        const double lead = std::abs(delta.x()) >= std::abs(delta.y() * ratio) ? wantedWidth : wantedHeight * ratio;
        const double roomWidth = hasLeft(grip) ? anchorX : width - anchorX;
        const double roomHeight = hasTop(grip) ? anchorY : height - anchorY;
        const double w = heldWidth(lead, roomWidth, roomHeight, ratio, least);
        const double h = w / ratio;
        return onPicture(hasLeft(grip) ? anchorX - w : anchorX, hasTop(grip) ? anchorY - h : anchorY, w, h, bounds);
    }
    if (hasLeft(grip) || hasRight(grip)) {
        // The edge opposite stays, the middle of the top and the bottom too, as far as the picture lets it.
        const double anchorX = hasLeft(grip) ? right : left;
        const double wanted = hasLeft(grip) ? anchorX - (left + delta.x()) : (right + delta.x()) - anchorX;
        const double roomWidth = hasLeft(grip) ? anchorX : width - anchorX;
        const double w = heldWidth(wanted, roomWidth, height, ratio, least);
        const double h = w / ratio;
        const double middle = (top + bottom) / 2.0;
        return onPicture(hasLeft(grip) ? anchorX - w : anchorX, middle - h / 2.0, w, h, bounds);
    }
    const double anchorY = hasTop(grip) ? bottom : top;
    const double wanted = hasTop(grip) ? anchorY - (top + delta.y()) : (bottom + delta.y()) - anchorY;
    const double roomHeight = hasTop(grip) ? anchorY : height - anchorY;
    const double w = heldWidth(wanted * ratio, width, roomHeight, ratio, least);
    const double h = w / ratio;
    const double middle = (left + right) / 2.0;
    return onPicture(middle - w / 2.0, hasTop(grip) ? anchorY - h : anchorY, w, h, bounds);
}

QRect resized(const QRect& frame, const QPoint& delta, const QSize& bounds, double ratio)
{
    if (ratio <= 0) {
        return dragged(frame, Grip::BottomRight, delta, bounds, 0);
    }
    const double least = leastOn(bounds);
    const double wanted = delta.x() != 0 ? frame.width() + delta.x() : (frame.height() + delta.y()) * ratio;
    const double w = heldWidth(wanted, bounds.width() - frame.x(), bounds.height() - frame.y(), ratio, least);
    return onPicture(frame.x(), frame.y(), w, w / ratio, bounds);
}

int keyStep(const QSize& size)
{
    return std::max(1, halfUp(std::min(size.width(), size.height()) / 100.0));
}

QImage applied(const QImage& upright, const Edit& edit)
{
    if (upright.isNull()) {
        return QImage();
    }
    const int turns = ((edit.turns % 4) + 4) % 4;
    // A quarter to the left is -90 degrees in Qt's coordinates, whose y axis points down; whole quarters turn the
    // pixels exactly.
    const QImage turnedPicture =
        turns == 0 ? upright : upright.transformed(QTransform().rotate(-90.0 * turns));
    Edit inRange = edit;
    inRange.turns = turns;
    return turnedPicture.copy(frameOf(inRange, upright.size()));
}

QByteArray encoded(const QImage& upright, const Edit& edit, const QByteArray& icc)
{
    QImage picture = applied(upright, edit);
    if (picture.isNull()) {
        return QByteArray();
    }
    const int longest = std::max(picture.width(), picture.height());
    if (longest > longestSide) {
        const double factor = static_cast<double>(longestSide) / longest;
        picture = picture.scaled(std::max(1, halfUp(picture.width() * factor)),
                                 std::max(1, halfUp(picture.height() * factor)), Qt::IgnoreAspectRatio,
                                 Qt::SmoothTransformation);
    }
    return withIcc(Air::Photo::jpeg(picture, quality), icc);
}

QByteArray iccOfData(const QByteArray& data)
{
    QByteArray icc;
    if (data.startsWith("\xFF\xD8")) {
        icc = iccOfJpeg(data);
    } else if (data.startsWith("\x89PNG\r\n\x1A\n")) {
        icc = iccOfPng(data);
    }
    return rgbProfile(icc) ? icc : QByteArray();
}

QByteArray iccOf(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QByteArray();
    }
    return iccOfData(file.read(iccReadMost));
}

QByteArray withIcc(const QByteArray& jpeg, const QByteArray& icc)
{
    if (icc.isEmpty() || jpeg.size() < 4 || !jpeg.startsWith("\xFF\xD8")) {
        return jpeg;
    }
    const int count = (icc.size() + iccPartBytes - 1) / iccPartBytes;
    if (count > 255) {
        return jpeg;
    }
    // After the start of the image and its APP0 (JFIF), where a profile stands in a camera's file.
    int at = 2;
    if (static_cast<uchar>(jpeg.at(2)) == 0xFF && static_cast<uchar>(jpeg.at(3)) == 0xE0 && jpeg.size() >= 6) {
        at += 2 + ((static_cast<uchar>(jpeg.at(4)) << 8) | static_cast<uchar>(jpeg.at(5)));
    }
    QByteArray segments;
    for (int part = 0; part < count; ++part) {
        const QByteArray piece = icc.mid(part * iccPartBytes, iccPartBytes);
        const int length = 2 + iccMark.size() + 2 + piece.size();
        segments.append(static_cast<char>(0xFF));
        segments.append(static_cast<char>(0xE2));
        segments.append(static_cast<char>((length >> 8) & 0xFF));
        segments.append(static_cast<char>(length & 0xFF));
        segments.append(iccMark);
        segments.append(static_cast<char>(part + 1));
        segments.append(static_cast<char>(count));
        segments.append(piece);
    }
    return jpeg.left(at) + segments + jpeg.mid(at);
}

bool editable(const QString& path)
{
    const QString suffix = QFileInfo(path).suffix().toLower();
    return suffix == QLatin1String("jpg") || suffix == QLatin1String("jpeg") || suffix == QLatin1String("png");
}

QImage read(const QString& path, Step* step, QByteArray* icc, int longest)
{
    // A profile that is carried keeps the photo's own colours; without one they are turned to sRGB.
    const QByteArray profile = iccOf(path);
    if (icc) {
        *icc = profile;
    }
    Air::Photo::Step photoStep = Air::Photo::Step::None;
    const QImage picture = Air::Photo::upright(path, longest, profile.isEmpty(), &photoStep);
    switch (photoStep) {
    case Air::Photo::Step::None:
        say(step, picture.isNull() ? Step::Decode : Step::None);
        break;
    case Air::Photo::Step::Open:
        say(step, Step::Open);
        break;
    case Air::Photo::Step::TooLarge:
        say(step, Step::TooLarge);
        break;
    case Air::Photo::Step::Decode:
        say(step, Step::Decode);
        break;
    case Air::Photo::Step::Encode:
        say(step, Step::Encode);
        break;
    }
    return picture;
}

QString write(const QImage& upright, const Edit& edit, const QString& folder, const QString& original, Step* step,
              const QByteArray& icc)
{
    say(step, Step::None);
    const QByteArray bytes = encoded(upright, edit, icc);
    if (bytes.isEmpty()) {
        say(step, Step::Encode);
        return QString();
    }
    const QString own = folderPrefix + Air::Photo::newId();
    QDir base(folder);
    if (!base.mkpath(own)) {
        say(step, Step::Write);
        return QString();
    }
    QString name = QFileInfo(original).completeBaseName();
    if (name.isEmpty()) {
        name = unnamed;
    }
    const QString path = base.filePath(own + QLatin1Char('/') + name + QStringLiteral(".jpg"));
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size() || !file.commit()) {
        base.rmdir(own);
        say(step, Step::Write);
        return QString();
    }
    return path;
}

bool discard(const QString& written)
{
    const QFileInfo info(written);
    QDir folder = info.absoluteDir();
    const QString own = folder.dirName();
    // Only a file of a folder write made.
    if (!own.startsWith(folderPrefix) || own.size() == folderPrefix.size()) {
        return false;
    }
    if (info.exists() && !QFile::remove(info.absoluteFilePath())) {
        return false;
    }
    folder.cdUp();
    folder.rmdir(own);
    return !QFileInfo::exists(written);
}

} // namespace PhotoEdit
} // namespace Air
