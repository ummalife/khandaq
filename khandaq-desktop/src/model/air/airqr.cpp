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

#include "airqr.h"

#include <quirc.h>

#include <QBuffer>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QImageReader>
#include <QPainter>
#include <QSize>

#include <algorithm>
#include <cstring>
#include <memory>

namespace Air {
namespace {
struct QuircEnd
{
    void operator()(quirc* reader) const
    {
        quirc_destroy(reader);
    }
};

/** Under it, half the size leaves too little of a code to read. */
constexpr int halfSizeFrom = 800;

bool isHexDigit(QChar c)
{
    return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
           || (c >= QLatin1Char('A') && c <= QLatin1Char('F'))
           || (c >= QLatin1Char('a') && c <= QLatin1Char('f'));
}

/** The hex digits, upper case, of a text with nothing else but ASCII white space; "" otherwise. */
QString bareHex(const QString& text)
{
    QString hex;
    for (const QChar c : text) {
        if (isHexDigit(c)) {
            hex.append(c.toUpper());
        } else if (c != QLatin1Char(' ') && (c < QLatin1Char('\t') || c > QLatin1Char('\r'))) {
            return QString();
        }
        if (hex.size() > Links::toxIdHexChars) {
            return QString();
        }
    }
    return hex;
}

bool tooManyPixels(const QSize& size)
{
    return static_cast<qint64>(size.width()) * size.height() > qrMaxPixels;
}

QSize withinMaxSide(const QSize& size)
{
    return std::max(size.width(), size.height()) > qrMaxSide
               ? size.scaled(qrMaxSide, qrMaxSide, Qt::KeepAspectRatio).expandedTo(QSize(1, 1))
               : size;
}

/** The picture a file or bytes of one hold, once their size in bytes is within qrMaxFileBytes. */
QImage pictureOf(QIODevice* device, QrOutcome::Kind* refused)
{
    QImageReader reader(device);
    reader.setAutoTransform(true);
    static const QByteArray formats[] = {"png", "jpeg", "jpg", "bmp", "gif", "webp"};
    const QByteArray format = reader.format().toLower();
    if (std::find(std::begin(formats), std::end(formats), format) == std::end(formats)) {
        return QImage();
    }
    // A picture that does not say its size is not decoded to find it out.
    const QSize size = reader.size();
    if (!size.isValid() || size.isEmpty()) {
        return QImage();
    }
    if (tooManyPixels(size)) {
        *refused = QrOutcome::Kind::TooLarge;
        return QImage();
    }
    const QSize within = withinMaxSide(size);
    if (within != size) {
        reader.setScaledSize(within);
    }
    const QImage picture = reader.read();
    // What was read, and not what the header said.
    if (!picture.isNull() && tooManyPixels(picture.size())) {
        *refused = QrOutcome::Kind::TooLarge;
        return QImage();
    }
    return picture;
}

/** In shades of gray, on white where the picture is clear. */
QImage grayOf(const QImage& picture)
{
    if (!picture.hasAlphaChannel()) {
        return picture.convertToFormat(QImage::Format_Grayscale8);
    }
    QImage flat(picture.size(), QImage::Format_RGB32);
    if (flat.isNull()) {
        return QImage();
    }
    flat.fill(Qt::white);
    QPainter painter(&flat);
    // In pixels: the ratio of a picture of the screen is no part of its codes.
    painter.drawImage(QRect(QPoint(0, 0), flat.size()), picture);
    painter.end();
    return flat.convertToFormat(QImage::Format_Grayscale8);
}

QString textOf(const QByteArray& bytes)
{
    return Links::isStrictUtf8(bytes) ? QString::fromUtf8(bytes) : QString::fromLatin1(bytes);
}

QVector<QByteArray> codesOf(const QImage& gray)
{
    QVector<QByteArray> texts;
    const std::unique_ptr<quirc, QuircEnd> reader(quirc_new());
    if (!reader || gray.format() != QImage::Format_Grayscale8
        || quirc_resize(reader.get(), gray.width(), gray.height()) < 0) {
        return texts;
    }
    int width = 0;
    int height = 0;
    quint8* const pixels = quirc_begin(reader.get(), &width, &height);
    const size_t rowBytes = static_cast<size_t>(width);
    for (int y = 0; y < height; ++y) {
        std::memcpy(pixels + static_cast<size_t>(y) * rowBytes, gray.constScanLine(y), rowBytes);
    }
    quirc_end(reader.get());
    // Some 13 KB of the two: not for the stack of a thread.
    const std::unique_ptr<quirc_code> code(new quirc_code);
    const std::unique_ptr<quirc_data> data(new quirc_data);
    for (int i = 0; i < quirc_count(reader.get()); ++i) {
        quirc_extract(reader.get(), i, code.get());
        quirc_decode_error_t error = quirc_decode(code.get(), data.get());
        if (error == QUIRC_ERROR_FORMAT_ECC || error == QUIRC_ERROR_DATA_ECC) {
            // As a mirror shows it. Only after these: their code is of a size quirc_flip holds.
            quirc_flip(code.get());
            error = quirc_decode(code.get(), data.get());
        }
        if (error == QUIRC_SUCCESS) {
            texts.append(
                QByteArray(reinterpret_cast<const char*>(data->payload), data->payload_len));
        }
    }
    return texts;
}
} // namespace

QrOutcome::QrOutcome(Kind kind_)
    : kind{kind_}
{
}

bool QrOutcome::found() const
{
    return kind == Kind::Link || kind == Kind::Id || kind == Kind::Key;
}

QrOutcome readCodes(const QStringList& texts)
{
    QrOutcome refused(texts.isEmpty() ? QrOutcome::Kind::NoCode : QrOutcome::Kind::NotKhandaq);
    for (const QString& text : texts) {
        QrOutcome outcome;
        QString word;
        outcome.link = Links::findLink(text, &word);
        if (outcome.link.ok) {
            outcome.kind = QrOutcome::Kind::Link;
            outcome.text = word;
            return outcome;
        }
        if (Links::isOursRefused(outcome.link.code)) {
            // The first one says why; an ID inside a link that does not check out is not used.
            if (refused.kind == QrOutcome::Kind::NotKhandaq) {
                refused.kind = Links::messageOf(outcome.link.code) == QLatin1String("update")
                                   ? QrOutcome::Kind::Update
                                   : QrOutcome::Kind::Damaged;
                refused.text = word;
            }
            continue;
        }
        const QString hex = bareHex(text);
        if (hex.size() == Links::toxIdHexChars && Links::toxChecksumOk(hex)) {
            outcome.kind = QrOutcome::Kind::Id;
        } else if (hex.size() == Links::keyHexChars) {
            outcome.kind = QrOutcome::Kind::Key;
        } else {
            continue;
        }
        outcome.link = Links::Link();
        outcome.value = hex;
        return outcome;
    }
    return refused;
}

QrDecode qrDecode()
{
    return codesOf;
}

QImage loadQrPicture(const QString& path, QrOutcome::Kind* refused)
{
    *refused = QrOutcome::Kind::Unreadable;
    const QFileInfo info(path);
    if (!info.isFile()) {
        // Nor a pipe or a device, whose read may never end.
        return QImage();
    }
    if (info.size() > qrMaxFileBytes) {
        *refused = QrOutcome::Kind::TooLarge;
        return QImage();
    }
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QImage();
    }
    return pictureOf(&file, refused);
}

QImage loadQrBytes(const QByteArray& bytes, QrOutcome::Kind* refused)
{
    *refused = QrOutcome::Kind::Unreadable;
    if (bytes.size() > qrMaxFileBytes) {
        *refused = QrOutcome::Kind::TooLarge;
        return QImage();
    }
    QBuffer buffer;
    buffer.setData(bytes);
    if (!buffer.open(QIODevice::ReadOnly)) {
        return QImage();
    }
    return pictureOf(&buffer, refused);
}

QrOutcome readQr(const QImage& picture, const QrDecode& decode, const std::atomic<bool>& cancelled,
                 int passesMs)
{
    QElapsedTimer taken;
    taken.start();
    if (picture.isNull() || !decode) {
        return QrOutcome(QrOutcome::Kind::Unreadable);
    }
    if (tooManyPixels(picture.size())) {
        return QrOutcome(QrOutcome::Kind::TooLarge);
    }
    const QSize within = withinMaxSide(picture.size());
    QImage gray = grayOf(within == picture.size()
                             ? picture
                             : picture.scaled(within, Qt::IgnoreAspectRatio,
                                              Qt::SmoothTransformation));
    if (gray.isNull()) {
        return QrOutcome(QrOutcome::Kind::Unreadable);
    }
    const bool halves = std::max(gray.width(), gray.height()) >= halfSizeFrom;
    QStringList texts;
    for (int pass = 0; pass < (halves ? 4 : 2); ++pass) {
        if (cancelled) {
            return QrOutcome(QrOutcome::Kind::Cancelled);
        }
        if (pass > 0 && taken.elapsed() >= passesMs) {
            break;
        }
        if (pass == 2) {
            // Upright again, at half the size.
            gray.invertPixels();
            gray = gray.scaled(gray.size() / 2, Qt::IgnoreAspectRatio, Qt::SmoothTransformation)
                       .convertToFormat(QImage::Format_Grayscale8);
        } else if (pass > 0) {
            gray.invertPixels();
        }
        QStringList found;
        for (const QByteArray& bytes : decode(gray)) {
            found.append(textOf(bytes));
        }
        const QrOutcome outcome = readCodes(found);
        if (outcome.found()) {
            return cancelled ? QrOutcome(QrOutcome::Kind::Cancelled) : outcome;
        }
        texts += found;
    }
    return cancelled ? QrOutcome(QrOutcome::Kind::Cancelled) : readCodes(texts);
}

} // namespace Air
