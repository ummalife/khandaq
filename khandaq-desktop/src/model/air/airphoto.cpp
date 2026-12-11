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

#include "airphoto.h"

#include "src/model/air/airderive.h"

#include <QBuffer>
#include <QFile>
#include <QImageIOHandler>
#include <QImageReader>
#include <QImageWriter>
#include <QPainter>
#include <QRandomGenerator>
#include <QtGlobal>
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
#include <QColorSpace>
#endif

#include <algorithm>
#include <array>
#include <cmath>
#include <limits>
#include <vector>

namespace Air {
namespace Photo {

namespace {

namespace Spec = AirTokens::Backgrounds;

constexpr double pi = 3.14159265358979323846;
/**
 * What a picture with transparency is laid on before it becomes a JPEG, which has none (design/DESIGN.md, "Your
 * photo", the picker): white, the colour of no theme.
 */
constexpr QRgb underTransparency = 0xffffffffu;

/** The reference's rounding of a size: half up (floor of the value plus a half), never Python's round. */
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

/** The name of a marker as derive.JPEG_MARKERS names it, APPn for 0xE0 to 0xEF, else its byte in hexadecimal. */
QString markerName(uchar marker)
{
    switch (marker) {
    case 0xD8:
        return QStringLiteral("SOI");
    case 0xD9:
        return QStringLiteral("EOI");
    case 0xDA:
        return QStringLiteral("SOS");
    case 0xDB:
        return QStringLiteral("DQT");
    case 0xC4:
        return QStringLiteral("DHT");
    case 0xDD:
        return QStringLiteral("DRI");
    case 0xFE:
        return QStringLiteral("COM");
    case 0xC0:
        return QStringLiteral("SOF0");
    case 0xC1:
        return QStringLiteral("SOF1");
    case 0xC2:
        return QStringLiteral("SOF2");
    default:
        break;
    }
    if (marker >= 0xE0 && marker <= 0xEF) {
        return QStringLiteral("APP%1").arg(marker - 0xE0);
    }
    return QStringLiteral("0x") + QStringLiteral("%1").arg(marker, 2, 16, QLatin1Char('0')).toUpper();
}

bool isRestart(uchar marker)
{
    return marker >= 0xD0 && marker <= 0xD7;
}

/**
 * A picture of its own holding nothing but the pixels of image, opaque: laid on white where it has transparency, with
 * no colour space and no text, so that no encoder can carry anything of the file it came from.
 */
QImage onlyPixels(const QImage& image)
{
    QImage out(image.size(), QImage::Format_RGB32);
    if (out.isNull()) {
        return out;
    }
    out.fill(underTransparency);
    QPainter painter(&out);
    painter.setCompositionMode(QPainter::CompositionMode_SourceOver);
    painter.drawImage(0, 0, image);
    painter.end();
    return out;
}

/**
 * The image turned to sRGB when it carries another colour space; the pixels are sRGB from then on. Qt before 5.14
 * (the Windows build's 5.12) reads no colour space: the pixels are taken as they are.
 */
QImage inSrgb(QImage image)
{
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    const QColorSpace srgb(QColorSpace::SRgb);
    if (!image.colorSpace().isValid() || image.colorSpace() == srgb) {
        return image;
    }
    if (image.format() != QImage::Format_RGB32 && image.format() != QImage::Format_ARGB32) {
        image = image.convertToFormat(image.hasAlphaChannel() ? QImage::Format_ARGB32
                                                              : QImage::Format_RGB32);
    }
    image.convertToColorSpace(srgb);
#endif
    return image;
}

/** The widths of the three boxes whose passes approximate a Gaussian of sigma (each odd, at least 1). */
std::array<int, 3> boxesOf(double sigma)
{
    constexpr int passes = 3;
    const double ideal = std::sqrt(12.0 * sigma * sigma / passes + 1.0);
    int lower = static_cast<int>(std::floor(ideal));
    if (lower % 2 == 0) {
        --lower;
    }
    lower = std::max(1, lower);
    const int upper = lower + 2;
    const double share = (12.0 * sigma * sigma - passes * lower * lower - 4.0 * passes * lower - 3.0 * passes)
                         / (-4.0 * lower - 4.0);
    const int below = static_cast<int>(std::lround(share));
    std::array<int, 3> out{};
    for (int index = 0; index < passes; ++index) {
        out[static_cast<size_t>(index)] = index < below ? lower : upper;
    }
    return out;
}

/**
 * One box pass of radius along count pixels step apart in in, into count pixels side by side in out: the mean of the
 * 2 radius + 1 around each, the border pixels repeated beyond the edges.
 */
void boxPass(const QRgb* in, QRgb* out, int count, int step, int radius)
{
    const int width = 2 * radius + 1;
    const auto at = [in, step, count](int index) {
        return in[static_cast<ptrdiff_t>(std::max(0, std::min(count - 1, index))) * step];
    };
    int red = 0;
    int green = 0;
    int blue = 0;
    for (int index = -radius; index <= radius; ++index) {
        const QRgb pixel = at(index);
        red += qRed(pixel);
        green += qGreen(pixel);
        blue += qBlue(pixel);
    }
    for (int index = 0; index < count; ++index) {
        out[index] = qRgb((red + width / 2) / width, (green + width / 2) / width, (blue + width / 2) / width);
        const QRgb leaving = at(index - radius);
        const QRgb coming = at(index + radius + 1);
        red += qRed(coming) - qRed(leaving);
        green += qGreen(coming) - qGreen(leaving);
        blue += qBlue(coming) - qBlue(leaving);
    }
}
} // namespace

Attempt::Attempt(int quality_, const QSize& size_)
    : quality{quality_}
    , size{size_}
{
}

bool Attempt::operator==(const Attempt& other) const
{
    return quality == other.quality && size == other.size;
}

QSize orientedSize(const QSize& size, int orientation)
{
    return orientation >= 5 && orientation <= 8 ? size.transposed() : size;
}

QSize keptSize(const QSize& size, int orientation, int screenLongest)
{
    const QSize upright = orientedSize(size, orientation);
    const int top = std::min(screenLongest, Spec::photoLongestSide);
    const double factor =
        std::min(1.0, static_cast<double>(top) / std::max(upright.width(), upright.height()));
    return QSize(std::max(1, halfUp(upright.width() * factor)),
                 std::max(1, halfUp(upright.height() * factor)));
}

bool tooLarge(const QSize& size, bool decodesSmaller)
{
    return !decodesSmaller
           && static_cast<qint64>(size.width()) * size.height() > Spec::photoMostSourcePixels;
}

QVector<Attempt> jpegAttempts(const QSize& kept)
{
    QVector<Attempt> out;
    for (int quality = Spec::photoQuality; quality >= Spec::photoLeastQuality;
         quality -= Spec::photoQualityStep) {
        out.append(Attempt(quality, kept));
    }
    int width = kept.width();
    int height = kept.height();
    while (true) {
        width = std::max(1, halfUp(width * Spec::photoShrink));
        height = std::max(1, halfUp(height * Spec::photoShrink));
        if (std::max(width, height) < Spec::photoLeastSide) {
            break;
        }
        out.append(Attempt(Spec::photoLeastQuality, QSize(width, height)));
    }
    return out;
}

int chooseAttempt(const QVector<Attempt>& attempts,
                  const std::function<qint64(const Attempt&)>& bytesOf)
{
    for (int index = 0; index < attempts.size(); ++index) {
        const qint64 bytes = bytesOf(attempts.at(index));
        if (bytes <= Spec::photoMostBytes || index == attempts.size() - 1) {
            return index;
        }
    }
    return -1;
}

double blurSigma(int blur, int longest)
{
    return blur * Spec::photoBlurPerMille * longest / 1000.0;
}

QVector<QRgb> samplesOf(const QVector<QRgb>& pixels)
{
    if (pixels.isEmpty()) {
        return {};
    }
    struct Lit
    {
        Air::Derive::Lab lab;
        int index;
    };
    std::vector<Lit> lit;
    lit.reserve(static_cast<size_t>(pixels.size()));
    for (int index = 0; index < pixels.size(); ++index) {
        lit.push_back(Lit{Air::Derive::toOklab(pixels.at(index)), index});
    }
    // By lightness, a tie in the order of the pixels.
    std::stable_sort(lit.begin(), lit.end(),
                     [](const Lit& a, const Lit& b) { return a.lab.l < b.lab.l; });
    const int count = static_cast<int>(lit.size());
    const auto mean = [&lit](int first, int length) {
        double l = 0.0;
        double a = 0.0;
        double b = 0.0;
        for (int index = first; index < first + length; ++index) {
            const Air::Derive::Lab& one = lit[static_cast<size_t>(index)].lab;
            l += one.l;
            a += one.a;
            b += one.b;
        }
        l /= length;
        a /= length;
        b /= length;
        double hue = std::atan2(b, a) * 180.0 / pi;
        hue = std::fmod(hue, 360.0);
        if (hue < 0.0) {
            hue += 360.0;
        }
        return Air::Derive::fromOklch(l, std::hypot(a, b), hue);
    };
    const int dark = std::min(count, std::max(1, halfUp(count * Spec::photoDarkestShare)));
    const int light =
        std::min(count, std::max(1, halfUp(count * (1.0 - Spec::photoLightestShare))));
    return {mean(0, dark), mean(count - light, light)};
}

Wallpaper::Resolved drawn(const QJsonObject& document, const QString& chatKey,
                          const QSet<QString>& present)
{
    Wallpaper::Resolved out = Wallpaper::resolve(document, chatKey);
    if (out.entry.kind == Wallpaper::Kind::Photo && !present.contains(out.entry.photo)) {
        // None in the same scope: a chat's own photo without its file is that chat's plain ground.
        out.entry = Wallpaper::Entry();
    }
    return out;
}

QSet<QString> named(const QJsonObject& document)
{
    QVector<QJsonValue> entries{document.value(QStringLiteral("background"))};
    const QJsonObject chats = document.value(QStringLiteral("chats")).toObject();
    for (auto entry = chats.constBegin(); entry != chats.constEnd(); ++entry) {
        entries.append(entry.value());
    }
    QSet<QString> ids;
    for (const QJsonValue& entry : entries) {
        if (!entry.isObject()) {
            continue;
        }
        const Wallpaper::Entry read = Wallpaper::read(entry);
        if (read.kind == Wallpaper::Kind::Photo) {
            ids.insert(read.photo);
        }
    }
    return ids;
}

QStringList toDelete(const QJsonObject& document, const QStringList& names)
{
    QSet<QString> keep;
    for (const QString& id : named(document)) {
        keep.insert(fileName(id));
    }
    QStringList out;
    for (const QString& name : names) {
        if (!keep.contains(name)) {
            out.append(name);
        }
    }
    std::sort(out.begin(), out.end());
    return out;
}

QStringList jpegMarkers(const QByteArray& data)
{
    const int size = data.size();
    const auto byte = [&data, size](int index) -> int {
        return index >= 0 && index < size ? static_cast<uchar>(data.at(index)) : -1;
    };
    if (byte(0) != 0xFF || byte(1) != 0xD8) {
        return {QStringLiteral("NOT-JPEG")};
    }
    QStringList out;
    int at = 0;
    while (at < size - 1) {
        if (byte(at) != 0xFF) {
            ++at;
            continue;
        }
        const uchar marker = static_cast<uchar>(byte(at + 1));
        if (marker == 0x00 || marker == 0xFF || isRestart(marker)) {
            at += marker == 0xFF ? 1 : 2;
            continue;
        }
        out.append(markerName(marker));
        if (marker == 0xD8 || marker == 0xD9) {
            at += 2;
            if (marker == 0xD9) {
                break;
            }
            continue;
        }
        // Its length, big endian, of what of it the file holds.
        int length = 0;
        for (int index = at + 2; index < std::min(at + 4, size); ++index) {
            length = (length << 8) | byte(index);
        }
        if (marker == 0xDA) {
            // The entropy coded data runs to the next marker that is neither a stuffed byte nor a restart.
            at += 2 + length;
            while (at < size - 1
                   && !(byte(at) == 0xFF && byte(at + 1) != 0x00 && !isRestart(static_cast<uchar>(byte(at + 1))))) {
                ++at;
            }
            continue;
        }
        if (marker == 0xE0 && data.mid(at + 4, 5) != QByteArray("JFIF\0", 5)) {
            out.last() = QStringLiteral("APP0-NOT-JFIF");
        }
        at += 2 + length;
    }
    return out;
}

bool jpegIsClean(const QByteArray& data)
{
    QSet<QString> allowed;
    for (const char* const name : Spec::photoMarkers) {
        allowed.insert(QLatin1String(name));
    }
    for (const QString& marker : jpegMarkers(data)) {
        if (!allowed.contains(marker)) {
            return false;
        }
    }
    return true;
}

Wallpaper::Entry startEntry(const QString& id, const QVector<QRgb>& samples,
                            const Wallpaper::Entry* replaced)
{
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Photo;
    entry.photo = id;
    entry.dimLight = Spec::defaultDimLight;
    entry.dimDark = Spec::defaultDimDark;
    if (replaced && replaced->kind == Wallpaper::Kind::Photo) {
        entry.dimLight = replaced->dimLight;
        entry.dimDark = replaced->dimDark;
    }
    entry.blur = static_cast<int>(Spec::defaultBlur);
    entry.samples = samples;
    return entry;
}

bool isId(const QString& id)
{
    if (id.size() != 16) {
        return false;
    }
    for (const QChar character : id) {
        const ushort code = character.unicode();
        if (!((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f'))) {
            return false;
        }
    }
    return true;
}

QString newId()
{
    const quint64 bits = QRandomGenerator::system()->generate64();
    return QStringLiteral("%1").arg(bits, 16, 16, QLatin1Char('0'));
}

QString fileName(const QString& id)
{
    return id + QStringLiteral(".jpg");
}

namespace {
/**
 * decode over an open device: a file chosen, or the picture of an appearance that travelled. keep gives the size the
 * picture is kept at from its size upright.
 */
QImage decodeFrom(QIODevice* device, const std::function<QSize(const QSize&)>& keep, Step* step,
                  bool toSrgb = true)
{
    QImageReader reader(device);
    reader.setAutoTransform(true);
    const QSize stored = reader.size();
    // The reader scales before it turns the picture upright: the size it is asked for is the kept one in the file's
    // own orientation (5 to 8 swap the sides).
    const bool swaps = reader.transformation().testFlag(QImageIOHandler::TransformationRotate90);
    // Of Qt's readers only JPEG's decodes at a smaller size (libjpeg's scaling); PNG's and the others' read the whole
    // picture and scale it after, whatever they say of ScaledSize. Theirs too large is refused by the size the header
    // gives, before anything of it is decoded.
    const QByteArray format = reader.format().toLower();
    const bool decodesSmaller = format == "jpeg" || format == "jpg";
    if (stored.isValid() && tooLarge(stored, decodesSmaller)) {
        say(step, Step::TooLarge);
        return QImage();
    }
    QSize kept;
    if (stored.isValid() && !stored.isEmpty()) {
        kept = keep(orientedSize(stored, swaps ? 6 : 1));
        reader.setScaledSize(swaps ? kept.transposed() : kept);
    }
    QImage image = reader.read();
    if (image.isNull() || image.width() < 1 || image.height() < 1) {
        say(step, Step::Decode);
        return QImage();
    }
    if (!kept.isValid()) {
        // A format that gives no size before it decodes: decoded whole, then kept.
        kept = keep(image.size());
    }
    if (toSrgb) {
        image = inSrgb(image);
    }
    if (image.size() != kept) {
        image = image.scaled(kept, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
    }
    QImage out = onlyPixels(image);
    if (out.isNull()) {
        say(step, Step::Decode);
    }
    return out;
}
} // namespace

QImage decode(const QString& path, int screenLongest, Step* step)
{
    say(step, Step::None);
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        say(step, Step::Open);
        return QImage();
    }
    return decodeFrom(
        &file, [screenLongest](const QSize& upright) { return keptSize(upright, 1, screenLongest); },
        step);
}

QImage decode(const QByteArray& data, int screenLongest, Step* step)
{
    say(step, Step::None);
    QBuffer buffer;
    buffer.setData(data);
    if (!buffer.open(QIODevice::ReadOnly)) {
        say(step, Step::Open);
        return QImage();
    }
    return decodeFrom(
        &buffer, [screenLongest](const QSize& upright) { return keptSize(upright, 1, screenLongest); },
        step);
}

QImage upright(const QString& path, int longest, bool toSrgb, Step* step)
{
    say(step, Step::None);
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        say(step, Step::Open);
        return QImage();
    }
    return decodeFrom(
        &file,
        [longest](const QSize& size) {
            const double factor = std::min(
                1.0, static_cast<double>(std::max(1, longest)) / std::max(size.width(), size.height()));
            return QSize(std::max(1, halfUp(size.width() * factor)),
                         std::max(1, halfUp(size.height() * factor)));
        },
        step, toSrgb);
}

QImage cut(const QString& path, const QSize& size)
{
    if (size.isEmpty()) {
        return QImage();
    }
    QImageReader reader(path);
    const QSize stored = reader.size();
    if (!stored.isValid() || stored.isEmpty()) {
        return QImage();
    }
    // Aspect-filled: the scale that covers both sides, the middle of it kept.
    const double scale = std::max(static_cast<double>(size.width()) / stored.width(),
                                  static_cast<double>(size.height()) / stored.height());
    const QSize whole(std::max(size.width(), static_cast<int>(std::ceil(stored.width() * scale))),
                      std::max(size.height(), static_cast<int>(std::ceil(stored.height() * scale))));
    reader.setScaledSize(whole);
    reader.setScaledClipRect(QRect(QPoint((whole.width() - size.width()) / 2,
                                          (whole.height() - size.height()) / 2),
                                   size));
    QImage image = reader.read();
    if (image.isNull()) {
        return image;
    }
    if (image.size() != size) {
        image = image.scaled(size, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
    }
    return image.convertToFormat(QImage::Format_RGB32);
}

QImage fitted(const QString& path, int longest)
{
    QImageReader reader(path);
    const QSize stored = reader.size();
    if (stored.isValid() && !stored.isEmpty() && longest > 0
        && std::max(stored.width(), stored.height()) > longest) {
        reader.setScaledSize(stored.scaled(longest, longest, Qt::KeepAspectRatio));
    }
    const QImage image = reader.read();
    return image.isNull() ? image : image.convertToFormat(QImage::Format_RGB32);
}

QImage blurred(const QImage& picture, int blur)
{
    if (blur <= 0 || picture.isNull()) {
        return picture;
    }
    const int width = picture.width();
    const int height = picture.height();
    const double sigma = blurSigma(blur, std::max(width, height));
    QImage image = onlyPixels(picture);
    if (image.isNull()) {
        return image;
    }
    std::vector<QRgb> spare(static_cast<size_t>(std::max(width, height)));
    for (const int box : boxesOf(sigma)) {
        const int radius = (box - 1) / 2;
        if (radius < 1) {
            continue;
        }
        for (int y = 0; y < height; ++y) {
            auto* const row = reinterpret_cast<QRgb*>(image.scanLine(y));
            boxPass(row, spare.data(), width, 1, radius);
            std::copy(spare.begin(), spare.begin() + width, row);
        }
        const int stride = image.bytesPerLine() / static_cast<int>(sizeof(QRgb));
        auto* const pixels = reinterpret_cast<QRgb*>(image.bits());
        for (int x = 0; x < width; ++x) {
            boxPass(pixels + x, spare.data(), height, stride, radius);
            for (int y = 0; y < height; ++y) {
                pixels[static_cast<ptrdiff_t>(y) * stride + x] = spare[static_cast<size_t>(y)];
            }
        }
    }
    return image;
}

QVector<QRgb> pictureSamples(const QImage& picture)
{
    if (picture.isNull()) {
        return {};
    }
    // Scaled by area to fit the sample side, never enlarged.
    const QImage small =
        std::max(picture.width(), picture.height()) > Spec::photoSampleSide
            ? picture.scaled(Spec::photoSampleSide, Spec::photoSampleSide, Qt::KeepAspectRatio,
                             Qt::SmoothTransformation)
            : picture;
    const QImage opaque = small.convertToFormat(QImage::Format_RGB32);
    QVector<QRgb> pixels;
    pixels.reserve(opaque.width() * opaque.height());
    for (int y = 0; y < opaque.height(); ++y) {
        const auto* const row = reinterpret_cast<const QRgb*>(opaque.constScanLine(y));
        for (int x = 0; x < opaque.width(); ++x) {
            pixels.append(row[x] | 0xff000000u);
        }
    }
    return samplesOf(pixels);
}

QByteArray jpeg(const QImage& picture, int quality)
{
    if (picture.isNull()) {
        return QByteArray();
    }
    // Nothing of a file may ride along: a colour space would be written as an ICC profile, text as comments.
    bool carries = !picture.textKeys().isEmpty() || picture.hasAlphaChannel();
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    carries = carries || picture.colorSpace().isValid();
#endif
    const QImage plain = carries ? onlyPixels(picture) : picture;
    QByteArray bytes;
    QBuffer buffer(&bytes);
    if (!buffer.open(QIODevice::WriteOnly)) {
        return QByteArray();
    }
    QImageWriter writer(&buffer, QByteArrayLiteral("jpg"));
    writer.setQuality(quality);
    if (!writer.write(plain)) {
        return QByteArray();
    }
    buffer.close();
    return bytes;
}

QByteArray encode(const QImage& picture, const Encoder& encoder)
{
    if (picture.isNull() || !encoder) {
        return QByteArray();
    }
    QByteArray last;
    chooseAttempt(jpegAttempts(picture.size()), [&picture, &encoder, &last](const Attempt& attempt) {
        const QImage sized =
            attempt.size == picture.size()
                ? picture
                : picture.scaled(attempt.size, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
        last = encoder(sized, attempt.quality);
        return last.isEmpty() ? std::numeric_limits<qint64>::max() : static_cast<qint64>(last.size());
    });
    return last;
}

} // namespace Photo
} // namespace Air
