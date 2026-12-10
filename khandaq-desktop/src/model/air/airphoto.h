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

#pragma once

#include "src/model/air/airwallpaper.h"

#include <QByteArray>
#include <QImage>
#include <QJsonObject>
#include <QRgb>
#include <QSet>
#include <QSize>
#include <QString>
#include <QStringList>
#include <QVector>

#include <functional>

/**
 * KHANDAQ (task 16, stage 3, part 3): Your photo (design/DESIGN.md, "Your photo"). The port of
 * derive.oriented_size, photo_size, jpeg_attempts, blur_sigma, photo_samples, drawn_background,
 * named_photos, photos_to_delete, jpeg_markers, jpeg_is_clean and photo_entry
 * (tools/appearance/derive.py) on the constants gen-design-tokens.py writes into
 * AirTokens::Backgrounds, tested against the vectors backgrounds.photo of
 * tools/appearance/theme_vectors.json; and the picture's way to its file: decoded upright at the
 * size it is kept at, blurred, its samples taken, encoded on the JPEG ladder with nothing but its
 * pixels. Nothing here logs, and a failure says only its step: no path, no id, no pixel.
 */
namespace Air {
namespace Photo {

/** The size of a picture turned upright by its EXIF orientation: 5 to 8 swap the sides (derive.oriented_size). */
QSize orientedSize(const QSize& size, int orientation);
/**
 * The size a chosen picture is kept at (derive.photo_size): upright, its longer side at most the screen's longer side
 * in pixels and never above photoLongestSide, never enlarged, each side rounded half up and at least 1.
 */
QSize keptSize(const QSize& size, int orientation, int screenLongest);
/**
 * Whether a picture is refused before it is decoded (derive.photo_too_large): only where the decoder reads its format
 * whole (decodesSmaller false, as Qt's PNG reader), and only above photoMostSourcePixels; size from the file's header.
 */
bool tooLarge(const QSize& size, bool decodesSmaller);

/** An encoding Apply tries: a JPEG quality at a size. */
struct Attempt
{
    Attempt() = default;
    Attempt(int quality_, const QSize& size_);
    int quality = 0;
    QSize size;
    bool operator==(const Attempt& other) const;
};
/**
 * The encodings Apply tries in order (derive.jpeg_attempts): the qualities from photoQuality down by photoQualityStep
 * to photoLeastQuality at the kept size, then at the least quality each side times photoShrink (half up) while the
 * longer side stays at least photoLeastSide.
 */
QVector<Attempt> jpegAttempts(const QSize& kept);
/**
 * The attempt Apply writes: bytesOf is asked for each in order, and the first at most photoMostBytes is taken; the
 * last is taken whatever its size. Its index, -1 when there is none.
 */
int chooseAttempt(const QVector<Attempt>& attempts,
                  const std::function<qint64(const Attempt&)>& bytesOf);

/** The standard deviation in pixels of the Gaussian a blur means on a picture of that longer side (derive.blur_sigma). */
double blurSigma(int blur, int longest);
/**
 * A photo's two samples from its pixels in their order (derive.photo_samples): sorted by OKLab lightness, a tie in
 * the order of the pixels, the means in OKLab of the darkest and the lightest share. [darkest, lightest]; none for
 * no pixels.
 */
QVector<QRgb> samplesOf(const QVector<QRgb>& pixels);

/**
 * What a conversation draws (derive.drawn_background): resolve, with a photo whose file is not among present (the
 * ids of the files in the profile's folder) drawn as none in the same scope; the entry stays as it is written.
 */
Wallpaper::Resolved drawn(const QJsonObject& document, const QString& chatKey,
                          const QSet<QString>& present);
/** The ids of the photos the entries of a document name, `background` and every entry of `chats` (derive.named_photos). */
QSet<QString> named(const QJsonObject& document);
/**
 * The sweep (derive.photos_to_delete): of the names in the profile's folder, every one that is not "<id>.jpg" for an
 * id the document names, sorted.
 */
QStringList toDelete(const QJsonObject& document, const QStringList& names);
/** The markers of a JPEG file in order, as names (derive.jpeg_markers). */
QStringList jpegMarkers(const QByteArray& data);
/** Whether a file carries nothing but its pixels: every marker among photoMarkers (derive.jpeg_is_clean). */
bool jpegIsClean(const QByteArray& data);
/**
 * The entry a newly chosen photo starts as (derive.photo_entry): its id and samples, the dim of the photo it replaces
 * on the screen (else the defaults), blur 0.
 */
Wallpaper::Entry startEntry(const QString& id, const QVector<QRgb>& samples,
                            const Wallpaper::Entry* replaced);

/** Whether a string is the id of a photo: 16 lower case hexadecimal digits. */
bool isId(const QString& id);
/** A new id: 64 bits of the system's secure generator (QRandomGenerator::system()) as 16 lower case hexadecimal digits. */
QString newId();
/** The name of the file of an id in its folder: "<id>.jpg". */
QString fileName(const QString& id);

// ---- the picture ----

/** The step that failed, all a failure says. */
enum class Step
{
    None,
    /** The file could not be opened. */
    Open,
    /** It does not decode, or decodes to nothing. */
    Decode,
    /** Its decoder would read it whole, and it is larger than photoMostSourcePixels (tooLarge). */
    TooLarge,
    /** No encoding of it could be made. */
    Encode
};

/**
 * The picture of a file as it is kept (design/DESIGN.md, "Orientation and size"): upright by its orientation and
 * decoded at about its kept size (QImageReader with setAutoTransform and setScaledSize, so a large file is never
 * decoded whole; a format the reader reads only whole, as PNG, is refused above photoMostSourcePixels by the size its
 * header gives, tooLarge), then exactly keptSize; turned to sRGB when it carries another colour space, laid on white when it
 * has transparency, its first frame when it moves; a picture of its own that holds nothing but pixels (no colour
 * space, no text). Null when it does not open or decode, step saying which.
 */
QImage decode(const QString& path, int screenLongest, Step* step = nullptr);
/**
 * KHANDAQ (task 16, stage 5): the same for a picture held in memory: the JPEG of an appearance imported with its
 * photo, decoded, scaled to this device and made a picture of its own like one chosen from a file.
 */
QImage decode(const QByteArray& data, int screenLongest, Step* step = nullptr);
/**
 * KHANDAQ (parity MED-02, 10.12.2026): a photo chosen to be sent, read for an edit before it goes: as decode reads one
 * (upright by its orientation, laid on white, its first frame, a picture of its own that holds nothing but pixels; a
 * format read only whole refused above photoMostSourcePixels), its longer side at most longest and never enlarged;
 * turned to sRGB when toSrgb, else its pixels in the photo's own colour space, whose profile the edit carries
 * (Air::PhotoEdit::iccOf). Null when it does not open or decode, step saying which.
 */
QImage upright(const QString& path, int longest, bool toSrgb, Step* step = nullptr);
/**
 * The stored file of a photo cut to fill size: aspect-filled and centred, decoded at that size and no other
 * (setScaledSize and setScaledClipRect), so a conversation holds one picture of its view. Null when it does not
 * decode.
 */
QImage cut(const QString& path, const QSize& size);
/**
 * The stored file decoded to fit within longest at most, never enlarged: the picture of the screen while it shows a
 * photo already written.
 */
QImage fitted(const QString& path, int longest);
/**
 * The picture blurred: a Gaussian of blurSigma(blur, its longer side) as three box passes, the edges clamped (the
 * border pixels extend); blur 0 is the picture itself, no copy.
 */
QImage blurred(const QImage& picture, int blur);
/** The two samples of a picture as it will be stored: scaled by area to fit photoSampleSide, then samplesOf. */
QVector<QRgb> pictureSamples(const QImage& picture);
/** The picture as a JPEG of a quality with nothing but its pixels (no EXIF, ICC profile nor comment); empty on failure. */
QByteArray jpeg(const QImage& picture, int quality);
using Encoder = std::function<QByteArray(const QImage& picture, int quality)>;
/**
 * What Apply writes: the JPEG ladder over the picture (jpegAttempts of its size, chooseAttempt), a smaller attempt
 * scaled smoothly from the picture; empty when no encoding could be made.
 */
QByteArray encode(const QImage& picture, const Encoder& encoder = jpeg);

} // namespace Photo
} // namespace Air
