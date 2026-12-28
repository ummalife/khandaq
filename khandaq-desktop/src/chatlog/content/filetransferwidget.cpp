/*
    Copyright © 2014-2019 by The qTox Project Contributors
    Copyright © 2026 by The Khandaq Project

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "filetransferwidget.h"

#include "src/chatlog/content/aircircletile.h"
#include "src/core/corefile.h"
#include "src/core/khandaqlimits.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airbegintail.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediabox.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/names/namerules.h"
#include "src/persistence/settings.h"
#include "src/persistence/spaces.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airphotoeditor.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QCache>
#include <QDateTime>
#include <QDebug>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFileDialog>
#include <QFileInfo>
#include <QFontMetricsF>
#include <QGraphicsProxyWidget>
#include <QGraphicsScene>
#include <QGraphicsView>
#include <QHBoxLayout>
#include <QImageReader>
#include <QLabel>
#include <QLineEdit>
#include <QMouseEvent>
#include <QMutex>
#include <QMutexLocker>
#include <QPainter>
#include <QPainterPath>
#include <QPointer>
#include <QStandardPaths>
#include <QStyle>
#include <QTextDocument>
#include <QTimer>
#include <QUrl>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>
#include <QtMath>

#include <algorithm>
#include <chrono>
#include <iterator>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/**
 * KHANDAQ (01.12.2026, #102): how wide a file that moves is, whatever its words say now: as wide as
 * the entry of a file was at least before it stood in a bubble.
 */
constexpr int movingWidth = 320;

/**
 * A picture a contact sent is read only when it is one of these formats and its header does not
 * claim a size that would take the process down (the guard of pixmapFromFile in
 * imagepreviewwidget.cpp, KHANDAQ security D-2): no SVG, at most 64 megapixels, 16384 a side.
 */
constexpr qint64 previewMaxPixels = 64LL * 1000 * 1000;
constexpr int previewMaxSide = 16384;

/** KHANDAQ (task 14, desktop part 2, section 6): the steady clock the entry draws by. */
qint64 steadyMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

bool previewFormat(const QString& path)
{
    // KHANDAQ (12.12.2026, docs/LARGE-FILES.md section 11.1): a photo this computer draws, a HEIC,
    // a HEIF, a WebP or an AVIF too where Qt reads it here; it took png, jpg and gif alone, so a
    // HEIC that came stood as the line of a file on a Mac, which reads it.
    return Air::LargeFiles::drawsPhotoNamed(QFileInfo(path).fileName());
}

/**
 * KHANDAQ (parity 28.11.2026, inbox #34): a video, by the end of its name, as the phones and the
 * notifications name one (Air::fileKindOf). Its entry shows its first picture.
 */
bool videoFormat(const QString& path)
{
    return Air::fileKindOf(QFileInfo(path).fileName()) == Air::FileKind::Video;
}

/** KHANDAQ (0.2.91): what an entry shows of its file, so what the read of it reads (readLook). */
enum class Shows
{
    /** The line of a file: only whether the file is there. */
    Line,
    Photo,
    Video,
    VoiceNote,
    /** KHANDAQ (media seek, 30.11.2026): an audio file that plays in its entry once it is here. */
    AudioFile,
};

/**
 * KHANDAQ (media seek, 30.11.2026): an audio file that plays in its entry as a voice note does,
 * under its line (AirVoiceDecoder::canReadAudioFile); any other opens in the system's player.
 */
bool playsHere(const ToxFile& file)
{
    return !Air::isVoiceNote(file.fileName) && AirVoiceDecoder::canReadAudioFile(file.fileName);
}

/**
 * KHANDAQ (names, 01.12.2026): the name of a file as its entry shows and says it (NAMES.md §8):
 * display-safe however it was kept, as an entry of history from before the rules may keep it.
 * KHANDAQ (12.12.2026): a file without a name (an empty one, or only an extension) shows and says
 * the word File, before its size; the entry showed an empty name and a screen reader heard
 * ", 41 KB".
 */
QString shownFileName(const ToxFile& file)
{
    const QString shown = Names::shownFileName(file.fileName);
    return shown.isEmpty() ? AirStrings::text(Text::FileWithoutName) : shown;
}

Shows showsOf(const ToxFile& file)
{
    if (Air::isVoiceNote(file.fileName)) {
        return Shows::VoiceNote;
    }
    if (playsHere(file)) {
        return Shows::AudioFile;
    }
    if (previewFormat(file.filePath)) {
        return Shows::Photo;
    }
    return videoFormat(file.filePath) && AirVideoFrame::canRead() ? Shows::Video : Shows::Line;
}

/**
 * A picture as a box shows it, and the size and the time of the file it was read from; null for a
 * file that has none.
 */
struct KeptPicture
{
    qint64 bytes = -1;
    qint64 modifiedMs = -1;
    QImage picture;
    /** KHANDAQ (#102): the length of a video, in milliseconds; -1 for none known. */
    qint64 videoLengthMs = -1;
    /** KHANDAQ (task 14, part 2): the size the picture stands for, upright (Look::shape). */
    QSize shape;
};

/**
 * KHANDAQ (parity 28.11.2026): the pictures of photos and the first ones of videos as their boxes
 * show them, so that an entry drawn again, as the transcript scrolls back to it, shows its picture
 * at once instead of reading its file again; a file that has none is kept too, as a null picture.
 * KHANDAQ (0.2.91): the key is the path alone, so the main thread finds one without touching the
 * file; the read checks it against the size and the time of the file, so a file written again is
 * read again. The reads off the main thread keep them, so the cache is locked, and it is never
 * freed: a read may still run while the app ends.
 */
QMutex& picturesLock()
{
    static QMutex* const lock = new QMutex;
    return *lock;
}

QCache<QString, KeptPicture>& keptPictures()
{
    // In kilobytes: some twenty boxes of the largest size on a screen of twice the density.
    static auto* const pictures = new QCache<QString, KeptPicture>(24 * 1024);
    return *pictures;
}

QString pictureKey(const QString& path, qreal ratio, bool cell)
{
    return QStringLiteral("%1|%2|%3")
        .arg(ratio)
        .arg(cell ? QStringLiteral("cell") : QString(), path);
}

bool keptPicture(const QString& key, KeptPicture* picture)
{
    QMutexLocker locker(&picturesLock());
    const KeptPicture* const kept = keptPictures().object(key);
    if (!kept) {
        return false;
    }
    *picture = *kept;
    return true;
}

void keepPicture(const QString& key, const KeptPicture& picture)
{
    QMutexLocker locker(&picturesLock());
    const int kilobytes = static_cast<int>(picture.picture.sizeInBytes() / 1024);
    keptPictures().insert(key, new KeptPicture(picture), qMax(1, kilobytes));
}

/** The size of the picture as it shows, upright; invalid when it must not be read. */
QSize uprightSize(QImageReader& reader)
{
    QSize size = reader.size();
    if (!size.isValid() || size.width() > previewMaxSide || size.height() > previewMaxSide
        || static_cast<qint64>(size.width()) * size.height() > previewMaxPixels) {
        return QSize();
    }
    if (reader.transformation() & QImageIOHandler::TransformationRotate90) {
        size.transpose();
    }
    return size;
}

/**
 * KHANDAQ (task 14): the picture a cell of an album reads, as a single photo was read before
 * docs/MEDIA-BOX.md: in its own shape, at most 240 wide and 300 high, never larger than the
 * picture itself; the cell shows the part of it that fills it (coverOf).
 */
constexpr int cellReadWidth = 240;
constexpr int cellReadHeight = 300;

QSize cellBoxFor(const QSize& picture)
{
    if (!picture.isValid() || picture.isEmpty()) {
        return QSize();
    }
    if (picture.width() <= cellReadWidth && picture.height() <= cellReadHeight) {
        return picture;
    }
    return picture.scaled(cellReadWidth, cellReadHeight, Qt::KeepAspectRatio);
}

/**
 * KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md section 3): of a picture read upright, image,
 * whose size as it shows is upright, the part its box shows (Air::MediaBox::cut) at pixels.
 */
QImage cutForBox(const QImage& image, const QSize& upright, const QSize& pixels)
{
    const QRect cut = Air::MediaBox::cut(upright);
    if (image.isNull() || cut.isEmpty() || pixels.isEmpty()) {
        return QImage();
    }
    const qreal across = qreal(image.width()) / upright.width();
    const qreal down = qreal(image.height()) / upright.height();
    const QRect part = QRectF(cut.x() * across, cut.y() * down, cut.width() * across,
                              cut.height() * down)
                           .toAlignedRect()
                           .intersected(image.rect());
    const QImage shown = image.copy(part);
    return shown.size() == pixels
               ? shown
               : shown.scaled(pixels, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
}

/** Reads the picture at path scaled to pixels (upright), off the main thread. */
QImage readPicture(const QString& path, const QSize& pixels)
{
    QImageReader reader(path);
    reader.setAutoTransform(true);
    const QSize upright = uprightSize(reader);
    if (!upright.isValid() || !pixels.isValid()) {
        return QImage();
    }
    // The reader scales before it turns the picture upright.
    const bool turned = reader.transformation() & QImageIOHandler::TransformationRotate90;
    reader.setScaledSize(turned ? pixels.transposed() : pixels);
    return reader.read();
}

/**
 * KHANDAQ (13.12.2026): the pictures of owner still read off the main thread end first. A read
 * holds its file open, and the edits of photos that did not go are removed as a list or an album
 * goes (AirPhotoEdits, its child, after its own destructor): Windows removes no file that is open,
 * and an edit just made stayed on the disk when the dialog closed at once.
 */
void waitForPictureReads(QObject& owner)
{
    for (QFutureWatcherBase* const loading :
         owner.findChildren<QFutureWatcherBase*>(QString(), Qt::FindDirectChildrenOnly)) {
        loading->waitForFinished();
    }
}

/**
 * The picture at path as a square of side pixels cut from its middle, as a list shows a photo
 * beside its name (OutgoingFileList); null when it is not to be read. Off the main thread.
 */
QImage squarePicture(const QString& path, int side)
{
    QImageReader reader(path);
    reader.setAutoTransform(true);
    const QSize upright = uprightSize(reader);
    if (!upright.isValid() || upright.isEmpty()) {
        return QImage();
    }
    const QImage image =
        readPicture(path, upright.scaled(side, side, Qt::KeepAspectRatioByExpanding));
    if (image.isNull()) {
        return QImage();
    }
    const int width = qMin(side, image.width());
    const int height = qMin(side, image.height());
    return image.copy((image.width() - width) / 2, (image.height() - height) / 2, width, height);
}

/**
 * KHANDAQ (0.2.91): the photo at path in the pixels of its box (Air::MediaBox::box), upright, the
 * part of it the box shows (inbox #170 and #177); of a cell of an album (cell), the whole photo in
 * the pixels of cellBoxFor; null for none. shape takes the size of the photo, upright (task 14,
 * part 2). Off the main thread.
 */
QImage photoPicture(const QString& path, qreal ratio, bool cell, QSize* shape)
{
    QImageReader reader(path);
    const QSize upright = uprightSize(reader);
    if (cell) {
        const QSize box = cellBoxFor(upright);
        if (!box.isValid()) {
            return QImage();
        }
        const QImage picture =
            readPicture(path, QSize(qRound(box.width() * ratio), qRound(box.height() * ratio)));
        *shape = picture.isNull() ? QSize() : upright;
        return picture;
    }
    const QSize box = Air::MediaBox::box(upright);
    if (!box.isValid()) {
        return QImage();
    }
    const QSize pixels(qRound(box.width() * ratio), qRound(box.height() * ratio));
    // The whole photo at the scale at which the part its box shows covers those pixels.
    const QRect cut = Air::MediaBox::cut(upright);
    const qreal scale =
        qMax(qreal(pixels.width()) / cut.width(), qreal(pixels.height()) / cut.height());
    const QSize whole(qMax(1, qCeil(upright.width() * scale)),
                      qMax(1, qCeil(upright.height() * scale)));
    const QImage picture = cutForBox(readPicture(path, whole), upright, pixels);
    *shape = picture.isNull() ? QSize() : upright;
    return picture;
}

/**
 * KHANDAQ (parity 28.11.2026): the first picture of the video at path in the pixels of the box of a
 * photo of its shape; null for none. shape takes the size the video plays at, upright (task 14,
 * part 2). Off the main thread.
 */
QImage videoPicture(const QString& path, qreal ratio, bool cell, QSize* shape)
{
    // A single video's picture large enough that the part its box shows covers the box, whatever
    // its shape: the middle at 3:4 of an upright one is 400 high, of a wide one at 16:9 300 wide.
    const int side = qRound(Air::MediaBox::highest * 16 / 9 * ratio);
    const QSize most = cell ? QSize(qRound(cellReadWidth * ratio), qRound(cellReadHeight * ratio))
                            : QSize(side, side);
    const AirVideoFrame::Picture first = AirVideoFrame::firstPicture(path, most);
    const QSize box = cell ? cellBoxFor(first.shape) : Air::MediaBox::box(first.shape);
    if (first.image.isNull() || !box.isValid()) {
        return QImage();
    }
    *shape = first.shape;
    // The box of a photo of that shape, pixel for pixel: of a single video the part of the picture
    // its box shows, of a cell the whole picture.
    const QSize pixels(qRound(box.width() * ratio), qRound(box.height() * ratio));
    if (!cell) {
        return cutForBox(first.image, first.shape, pixels);
    }
    return first.image.size() == pixels
               ? first.image
               : first.image.scaled(pixels, Qt::IgnoreAspectRatio, Qt::SmoothTransformation);
}

/**
 * KHANDAQ (0.2.91): the picture of the photo or the video at path (info) as its box shows it: the
 * one kept while the file is the one it was read from, else read now and kept. Off the main thread.
 */
KeptPicture boxPicture(const QString& path, const QFileInfo& info, bool video, qreal ratio,
                       bool cell)
{
    KeptPicture now;
    if (info.isFile()) {
        now.bytes = info.size();
        const QDateTime modified = info.lastModified();
        now.modifiedMs = modified.isValid() ? modified.toMSecsSinceEpoch() : -1;
    }
    const QString key = pictureKey(path, ratio, cell);
    KeptPicture kept;
    if (now.bytes >= 0 && keptPicture(key, &kept) && kept.bytes == now.bytes
        && kept.modifiedMs == now.modifiedMs) {
        return kept;
    }
    now.picture = video ? videoPicture(path, ratio, cell, &now.shape)
                        : photoPicture(path, ratio, cell, &now.shape);
    now.videoLengthMs = video && !now.picture.isNull() ? Air::videoLengthMs(path) : -1;
    // Only a file that is there is kept: the picture of one that is not goes with its entry.
    if (now.bytes >= 0) {
        keepPicture(key, now);
    }
    return now;
}

/**
 * KHANDAQ (0.2.91): what an entry finds of its file, as it shows it: whether the file is there;
 * the picture of a photo or a video of ours, which shows while it goes, or of the person's once it
 * is here; the length of a voice note, or of an audio file that plays in its entry, once it is
 * here. Reads the file: off the main thread, on Air::fileReads, as the system may hold the read
 * for as long as it likes.
 */
FileEntryParts::Look readLook(const QString& path, Shows shows, bool incoming, bool finished,
                              qreal ratio, bool cell)
{
    FileEntryParts::Look look;
    const QFileInfo info(path);
    look.onDisk = info.isFile();
    const bool here = finished && look.onDisk;
    switch (shows) {
    case Shows::Photo:
    case Shows::Video:
        if (here || !incoming) {
            const KeptPicture found =
                boxPicture(path, info, shows == Shows::Video, ratio, cell);
            look.picture = found.picture;
            look.videoLengthMs = found.videoLengthMs;
            look.shape = found.shape;
        }
        break;
    case Shows::VoiceNote:
        // KHANDAQ (task 29): a note of ours plays while it goes: its length is read as it shows.
        if (here || (!incoming && look.onDisk)) {
            QFile file(path);
            look.voiceLengthMs = file.open(QIODevice::ReadOnly) ? Air::mp4DurationMs(file) : -1;
        }
        break;
    case Shows::AudioFile:
        if (here) {
            look.voiceLengthMs = AirVoiceDecoder::probeLengthMs(path);
        }
        break;
    case Shows::Line:
        break;
    }
    return look;
}
} // namespace

namespace FileEntryParts {

/** The file name on one line, cut in the middle when it is long, in its own direction. */
class Name : public QWidget
{
public:
    explicit Name(QWidget* parent)
        : QWidget(parent)
    {
        setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
        setFixedHeight(qCeil(air().lineHeight(TextRole::Label)));
        AirPaint::followTheme(this);
    }
    ~Name() override;

    void setText(const QString& text_)
    {
        if (text == text_) {
            return;
        }
        text = text_;
        wholeWidth = -1;
        update();
    }

    /** KHANDAQ (01.12.2026, #102): the ink of the bubble it stands in. */
    void setInk(Color ink_)
    {
        ink = ink_;
        // The type may have changed with the theme.
        wholeWidth = -1;
        update();
    }

    /** KHANDAQ (#102): how wide the whole name is. */
    int naturalWidth() const
    {
        if (wholeWidth < 0) {
            wholeWidth = qCeil(QFontMetricsF(type()).horizontalAdvance(text));
        }
        return wholeWidth;
    }

    QSize minimumSizeHint() const override
    {
        return QSize(Size::icon, height());
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        const QFont drawn = type();
        painter.setFont(drawn);
        painter.setPen(air().color(ink));
        const QString shown = QFontMetricsF(drawn).elidedText(text, Qt::ElideMiddle, width());
        const Qt::Alignment start =
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
        AirPaint::ownText(painter, rect(), static_cast<int>(start) | Qt::TextSingleLine, shown);
    }

private:
    static QFont type()
    {
        QFont result = air().font(TextRole::Label);
        result.setWeight(QFont::DemiBold);
        return result;
    }

    QString text;
    Color ink = Color::Ink;
    /** The width of the whole name once it was asked for; -1 before. */
    mutable int wholeWidth = -1;
};

Name::~Name() = default;

/** KHANDAQ (01.12.2026, #102): the glyph of a file on the plate of the bubble it stands in. */
class Glyph : public QWidget
{
public:
    explicit Glyph(QWidget* parent)
        : QWidget(parent)
    {
        setFixedSize(Size::control, Size::control);
        AirPaint::followTheme(this);
    }
    ~Glyph() override;

    void setInks(Color plate_, Color ink_)
    {
        plate = plate_;
        ink = ink_;
        update();
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(plate));
        painter.drawRoundedRect(QRectF(rect()), Radius::control, Radius::control);
        const int edge = (Size::control - Size::icon) / 2;
        painter.drawPixmap(QPoint(edge, edge), air().icon(QStringLiteral("file"), air().color(ink),
                                                          Size::icon, devicePixelRatioF()));
    }

private:
    Color plate = Color::BubbleOtherPlate;
    Color ink = Color::BubbleOtherMeta;
};

Glyph::~Glyph() = default;

/**
 * KHANDAQ (01.12.2026, #102): the actions of an entry as words in a row, which goes on under itself
 * where the bubble is narrower, as under a portrait photo.
 */
class Actions : public QWidget
{
public:
    explicit Actions(QWidget* parent)
        : QWidget(parent)
    {
        setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Preferred);
    }
    ~Actions() override;

    /** The buttons, children of it, in their order. */
    void setButtons(const QVector<AirButton*>& shown)
    {
        buttons = shown;
        place();
        updateGeometry();
    }

    /** How wide they are in one row. */
    int rowWidth() const
    {
        return lastRowWidth(QWIDGETSIZE_MAX);
    }

    /** How wide the widest of them is, the least room they take. */
    int widest() const
    {
        int most = 0;
        for (const AirButton* const button : buttons) {
            most = qMax(most, button->sizeHint().width());
        }
        return most;
    }

    /** How wide the last of their rows is in a room that wide. */
    int lastRowWidth(int room) const
    {
        const QVector<QRect> boxes = boxesIn(room);
        return boxes.isEmpty() ? 0 : boxes.last().x() + boxes.last().width();
    }

    bool hasHeightForWidth() const override
    {
        return true;
    }

    int heightForWidth(int room) const override
    {
        const QVector<QRect> boxes = boxesIn(room);
        return boxes.isEmpty() ? 0 : boxes.last().y() + boxes.last().height();
    }

    QSize sizeHint() const override
    {
        return QSize(rowWidth(), heightForWidth(QWIDGETSIZE_MAX));
    }

    QSize minimumSizeHint() const override
    {
        return QSize(widest(), heightForWidth(QWIDGETSIZE_MAX));
    }

protected:
    void resizeEvent(QResizeEvent* event) override
    {
        QWidget::resizeEvent(event);
        place();
    }

    void changeEvent(QEvent* event) override
    {
        QWidget::changeEvent(event);
        if (event->type() == QEvent::LayoutDirectionChange) {
            place();
        }
    }

private:
    /** Where the buttons stand in a room that wide, from its start edge. */
    QVector<QRect> boxesIn(int room) const
    {
        QVector<QRect> boxes;
        boxes.reserve(buttons.size());
        int start = 0;
        int top = 0;
        int rowHeight = 0;
        for (const AirButton* const button : buttons) {
            const QSize hint = button->sizeHint();
            if (start > 0 && hint.width() > room - start) {
                start = 0;
                top += rowHeight;
                rowHeight = 0;
            }
            boxes.append(QRect(QPoint(start, top), hint));
            start += hint.width() + Space::s16;
            rowHeight = qMax(rowHeight, hint.height());
        }
        return boxes;
    }

    void place()
    {
        const QVector<QRect> boxes = boxesIn(width());
        for (int i = 0; i < boxes.size(); ++i) {
            buttons.at(i)->setGeometry(QStyle::visualRect(layoutDirection(), rect(), boxes.at(i)));
        }
    }

    QVector<AirButton*> buttons;
};

Actions::~Actions() = default;

/**
 * The box of a photo: the sunken ground until the picture has come, then the picture. KHANDAQ
 * (parity 28.11.2026): the first picture of a video, with the mark of one over it. KHANDAQ
 * (01.12.2026, #102): in a bubble it is cut by the outline of that and stands on its plate.
 */
class Preview : public QWidget
{
public:
    explicit Preview(QWidget* parent)
        : QWidget(parent)
    {
        setCursor(Qt::PointingHandCursor);
        AirPaint::followTheme(this);
    }
    ~Preview() override;

    void setPicture(const QImage& image)
    {
        picture = image;
        marksChanged();
    }

    bool hasPicture() const
    {
        return !picture.isNull();
    }

    QString lengthShown() const
    {
        return length;
    }

    void setPlayMark(bool shown)
    {
        playMark = shown;
        marksChanged();
    }

    /** KHANDAQ (#102): the length of a video, at its top start corner; empty for none. */
    void setLength(const QString& length_)
    {
        length = length_;
        marksChanged();
    }

    /**
     * KHANDAQ (#102): the outline of the bubble it stands in, in its own coordinates: it is cut by
     * that, not by corners of its own, and the ground of it is that of a plate.
     */
    void setCut(const QRectF& box, const AirBubble::Corners& corners, Color ground_)
    {
        if (!cutPath.isEmpty() && cutBox == box && cutCorners == corners && ground == ground_) {
            return;
        }
        cutBox = box;
        cutCorners = corners;
        cutPath = AirBubble::pathOf(box, corners);
        ground = ground_;
        update();
    }

    /**
     * KHANDAQ (30.11.2026): a cell of an album (FileTransferWidget::setCell): the picture fills the
     * box, cut to its shape from the middle, as every client draws a cell (DESIGN-media-albums.md
     * 4.1), the bar of the transfer along its foot, and the glyph of what it waits for in its
     * middle.
     */
    void setCell(bool cell_)
    {
        cell = cell_;
        update();
    }

    /** KHANDAQ (30.11.2026): the share of a cell's file that moved, 0 to 1; negative for none. */
    void setProgress(double share)
    {
        if (!qFuzzyCompare(progress + 2.0, share + 2.0)) {
            const bool barCame = (progress < 0) != (share < 0);
            progress = share;
            if (barCame) {
                marksChanged();
            } else {
                update();
            }
        }
    }

    /** KHANDAQ (30.11.2026): the glyph a cell shows on a dark disc in its middle; null for none. */
    void setGlyph(const QPixmap& shown)
    {
        glyph = shown;
        marksChanged();
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): what a cell has over its picture, in its own
     * coordinates, for its grid to place (Air::Album::placeMarks).
     */
    Air::Album::CellMarks marks() const
    {
        Air::Album::CellMarks has;
        const QRectF area(rect());
        if (!glyph.isNull()) {
            const qreal radius = glyphRadius(area);
            has.state = QSizeF(2 * radius, 2 * radius);
        } else if (!picture.isNull() && playMark) {
            has.play = true;
        }
        if (!picture.isNull()) {
            has.length = AirPaint::mediaLengthPlate(area, length, layoutDirection());
        }
        if (progress >= 0) {
            has.bar = barTrack(area);
        }
        return has;
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): where the grid placed the marks of the cell:
     * nothing of it under the line or the time of the album.
     */
    void setPlaced(const Air::Album::PlacedMarks& at)
    {
        placed = at;
        hasPlaced = true;
        update();
    }

    const Air::Album::PlacedMarks& placedMarks() const
    {
        return placed;
    }

    std::function<void()> onClick;
    /** KHANDAQ (task 14): what the cell has over its picture changed: its grid places it again. */
    std::function<void()> onMarks;

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        QPainterPath box = cutPath;
        if (box.isEmpty()) {
            box.addRoundedRect(QRectF(rect()), Radius::card, Radius::card);
        }
        painter.setClipPath(box);
        painter.fillRect(rect(), air().color(ground));
        if (!picture.isNull()) {
            // The part of it that fills the box, never stretched: a cell's, and the poster of a video
            // before its bytes in the box of docs/MEDIA-BOX.md; a single picture read for its box
            // fills it whole.
            painter.drawImage(QRectF(rect()), picture, coverOf(picture.size()));
            if (playMark && glyph.isNull()) {
                if (!placedInCell()) {
                    AirPaint::playMark(painter, QRectF(rect()));
                } else if (!placed.markHidden && !placed.mark.isEmpty()) {
                    // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): at the side and the place the
                    // plates over the grid leave it.
                    AirPaint::playDisc(painter, placed.mark);
                }
            }
            // KHANDAQ (task 14, 03.12.2026): a cell of an album says the length of its video too
            // (DESIGN-media-albums.md 1.2), unless a plate stands over it or it gives way to a mark.
            if (!length.isEmpty() && (!placedInCell() || placed.lengthShown)) {
                AirPaint::mediaLength(painter, QRectF(rect()), length, layoutDirection());
            }
        }
        if (cell) {
            paintCellState(painter);
        }
    }

    /** KHANDAQ (30.11.2026): the part of a picture of pixels that fills the box (a cell's, or its own). */
    QRectF coverOf(const QSize& pixels) const
    {
        const qreal boxShape = qreal(qMax(1, width())) / qMax(1, height());
        const qreal pictureShape = qreal(qMax(1, pixels.width())) / qMax(1, pixels.height());
        if (pictureShape > boxShape) {
            const qreal cut = pixels.height() * boxShape;
            return QRectF((pixels.width() - cut) / 2, 0, cut, pixels.height());
        }
        const qreal cut = pixels.width() / boxShape;
        return QRectF(0, (pixels.height() - cut) / 2, pixels.width(), cut);
    }

    /**
     * KHANDAQ (30.11.2026): the state of a cell over its picture, the same in both themes as the
     * mark of a video: the glyph white on a dark disc, the bar white on a dark track.
     */
    void paintCellState(QPainter& painter) const
    {
        const QRectF area(rect());
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): above the plates over the grid, or hidden
        // under them: the cell still says its state to a screen reader and acts on a click.
        if (!glyph.isNull() && !(placedInCell() && placed.markHidden)) {
            const qreal radius = glyphRadius(area);
            const QPointF middle =
                placedInCell() && !placed.mark.isEmpty() ? placed.mark.center() : area.center();
            painter.setPen(Qt::NoPen);
            painter.setBrush(QColor(0, 0, 0, 0x88));
            painter.drawEllipse(middle, radius, radius);
            const QSizeF side = QSizeF(glyph.size()) / glyph.devicePixelRatioF();
            const QPointF corner = middle - QPointF(side.width(), side.height()) / 2;
            painter.drawPixmap(QRectF(corner, side), glyph, QRectF(glyph.rect()));
        }
        if (progress >= 0 && (!placedInCell() || placed.barShown)) {
            const QRectF track = barTrack(area);
            painter.setPen(Qt::NoPen);
            painter.setBrush(QColor(0, 0, 0, 0x66));
            painter.drawRoundedRect(track, 1.5, 1.5);
            painter.setBrush(Qt::white);
            QRectF done = track;
            done.setWidth(track.width() * qBound(0.0, progress, 1.0));
            if (layoutDirection() == Qt::RightToLeft) {
                done.moveRight(track.right());
            }
            painter.drawRoundedRect(done, 1.5, 1.5);
        }
    }

    /**
     * KHANDAQ (01.12.2026, inbox #107): the box takes the press of a click: in the scene of the
     * transcript the release of a press that nobody took comes to nobody, so a click on a photo, on
     * a video or on a cell of an album did nothing, the hand over it notwithstanding.
     */
    void mousePressEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton || !onClick) {
            QWidget::mousePressEvent(event);
            return;
        }
        pressed = true;
        pressedAt = event->globalPos();
    }

    void mouseReleaseEvent(QMouseEvent* event) override
    {
        if (event->button() != Qt::LeftButton || !pressed) {
            QWidget::mouseReleaseEvent(event);
            return;
        }
        pressed = false;
        // A drag from the box, which selects in the transcript, is no click.
        if (!rect().contains(event->pos())
            || (event->globalPos() - pressedAt).manhattanLength()
                   >= QApplication::startDragDistance()) {
            return;
        }
        // Once this event is done: what the click does may ask in a loop of its own, and the entry
        // may go meanwhile.
        QTimer::singleShot(0, this, [this] {
            if (onClick) {
                onClick();
            }
        });
    }

private:
    static qreal glyphRadius(const QRectF& area)
    {
        return qMin(qreal(Size::icon), qMin(area.width(), area.height()) * 0.3);
    }

    static QRectF barTrack(const QRectF& area)
    {
        const qreal inset = Space::s6;
        return QRectF(area.left() + inset, area.bottom() - inset - 3,
                      qMax(0.0, area.width() - 2 * inset), 3);
    }

    /** A cell its grid placed the marks of (setPlaced). */
    bool placedInCell() const
    {
        return cell && hasPlaced;
    }

    void marksChanged()
    {
        update();
        if (cell && onMarks) {
            onMarks();
        }
    }

    QImage picture;
    bool pressed = false;
    QPoint pressedAt;
    bool playMark = false;
    bool cell = false;
    double progress = -1;
    QPixmap glyph;
    QString length;
    Air::Album::PlacedMarks placed;
    bool hasPlaced = false;
    /** The outline of the bubble; empty for a box with corners of its own. */
    QPainterPath cutPath;
    QRectF cutBox;
    AirBubble::Corners cutCorners;
    Color ground = Color::Sunken;
};

Preview::~Preview() = default;

} // namespace FileEntryParts

using FileEntryParts::Actions;
using FileEntryParts::Glyph;
using FileEntryParts::Name;
using FileEntryParts::Preview;

namespace {
/**
 * KHANDAQ (30.11.2026): the glyph a cell of an album shows for the state of its file: what a tap
 * does (Accept or Resume, Send again, Show), a stop, or a wait; none while it moves or once it is
 * here.
 */
/**
 * KHANDAQ (task 26): what a tap on a circle does to its transfer, the first that holds: show one
 * held here, bring one of theirs (Accept, Download again, Resume), send ours again, or stop one of
 * theirs that moves or waits; oursHere, one of ours whose file is here, only Send again. False:
 * nothing, and the tap plays it.
 */
bool circleTap(const QVector<Air::FileAction>& actions, bool oursHere, Air::FileAction* action)
{
    for (const Air::FileAction wanted :
         {Air::FileAction::Show, Air::FileAction::Accept, Air::FileAction::DownloadAgain,
          Air::FileAction::Resume, Air::FileAction::SendAgain, Air::FileAction::Cancel}) {
        // KHANDAQ (MED-19, 12.12.2026): one of ours, here while it goes, plays on a tap, as on the
        // phones (iOS ChatCircleCell.middleAction, Android AirFileEntry.circleBinding); the menu's
        // Delete stops its sending (MESSAGE-MENU.md 2.2). One that failed is sent again.
        if (oursHere && wanted != Air::FileAction::SendAgain) {
            continue;
        }
        if (actions.contains(wanted)) {
            *action = wanted;
            return true;
        }
    }
    return false;
}

/** KHANDAQ (task 26): the glyph of that tap on the tile of a circle. */
QString circleGlyphName(Air::FileAction action)
{
    switch (action) {
    case Air::FileAction::Show:
        return QStringLiteral("eye");
    case Air::FileAction::SendAgain:
        return QStringLiteral("arrow-up");
    case Air::FileAction::Cancel:
        return QStringLiteral("x");
    case Air::FileAction::Accept:
    case Air::FileAction::DownloadAgain:
    case Air::FileAction::Resume:
    case Air::FileAction::Decline:
    case Air::FileAction::Pause:
    case Air::FileAction::Open:
    case Air::FileAction::ShowInFolder:
        break;
    }
    return QStringLiteral("chevron-down");
}

QString cellGlyphName(const Air::FileEntryState& state)
{
    // KHANDAQ (inbox #106): a file of Khandaq Community that is here already has nothing to come:
    // the tap shows it.
    if (state.actions.contains(Air::FileAction::Show)) {
        return QStringLiteral("eye");
    }
    if (state.actions.contains(Air::FileAction::Accept)
        || state.actions.contains(Air::FileAction::Resume)
        || state.actions.contains(Air::FileAction::DownloadAgain)) {
        return QStringLiteral("chevron-down");
    }
    if (state.actions.contains(Air::FileAction::SendAgain)) {
        return QStringLiteral("arrow-up");
    }
    if (state.isProblem()) {
        return QStringLiteral("alert");
    }
    switch (state.note) {
    case Air::FileNote::Paused:
    case Air::FileNote::PausedThere:
    case Air::FileNote::WaitsAccept:
    case Air::FileNote::WaitsMembers:
    case Air::FileNote::WaitsOwnNode:
    case Air::FileNote::WaitsConnection:
        return QStringLiteral("clock");
    case Air::FileNote::None:
    case Air::FileNote::Left:
    case Air::FileNote::DownloadStopped:
    case Air::FileNote::StoppedByYou:
    case Air::FileNote::StoppedSenderOffline:
    case Air::FileNote::StoppedSilence:
    case Air::FileNote::StoppedAppClosed:
    case Air::FileNote::CancelledThere:
    case Air::FileNote::NotSent:
        break;
    }
    return QString();
}

/**
 * KHANDAQ (inbox #106): what a screen reader hears of the state after the name and the size: the
 * words under the name, and for a file of Khandaq Community that is here and waits that it waits
 * for a tap, which the eye cannot miss (Show) and nothing else says.
 */
QString spokenState(const Air::FileEntryState& state, const QString& words)
{
    if (state.actions.contains(Air::FileAction::Show)) {
        const QString waits = AirStrings::text(AirStrings::Text::FileWaitsTap);
        return words.isEmpty() ? waits
                               : AirStrings::text(AirStrings::Text::FileNameAndSize).arg(words, waits);
    }
    return words;
}
} // namespace

FileTransferWidget::FileTransferWidget(QWidget* parent, CoreFile& _coreFile, ToxFile file,
                                       Settings& settings_, Style& style_,
                                       IMessageBoxManager& messageBoxManager_)
    : QWidget(parent)
    , coreFile{_coreFile}
    , fileInfo(file)
    , settings(settings_)
    , style{style_}
    , messageBoxManager{messageBoxManager_}
{
    // The entry lies on the ground of its bubble.
    setAttribute(Qt::WA_TranslucentBackground, true);
    setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Preferred);

    preview = new Preview(this);
    preview->setObjectName(QStringLiteral("filePreview"));
    preview->onClick = [this] {
        // KHANDAQ (task 24, section 11.1): the box of one before its bytes does what it waits for.
        if (boxBeforeBytes) {
            const QVector<Air::FileAction> actions = offeredActions();
            for (const Air::FileAction wanted :
                 {Air::FileAction::Show, Air::FileAction::Accept, Air::FileAction::DownloadAgain,
                  Air::FileAction::Cancel}) {
                if (actions.contains(wanted)) {
                    act(wanted);
                    return;
                }
            }
            return;
        }
        open();
    };
    preview->hide();

    lines = new QWidget(this);
    column = new QVBoxLayout(lines);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s6);

    voice = new AirVoiceNote(lines);
    voice->hide();
    connect(voice, &AirVoiceNote::listenRequested, this, [this] { acceptVoiceNote(true); });

    // The glyph, the name and the size on one line.
    head = new QWidget(lines);
    auto* const headLayout = new QHBoxLayout(head);
    headLayout->setContentsMargins(0, 0, 0, 0);
    headLayout->setSpacing(Space::s10);
    icon = new Glyph(head);
    name = new Name(head);
    size = new QLabel(head);
    size->setTextFormat(Qt::PlainText);
    size->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    headLayout->addWidget(icon, 0, Qt::AlignVCenter);
    headLayout->addWidget(name, 1, Qt::AlignVCenter);
    headLayout->addWidget(size, 0, Qt::AlignVCenter);
    column->addWidget(head);
    // KHANDAQ (media seek, 30.11.2026): under the line of an audio file; a voice note has none.
    column->addWidget(voice);

    bar = new AirProgressBar(lines);
    bar->setObjectName(QStringLiteral("fileBar"));
    bar->hide();
    column->addWidget(bar);

    note = new QLabel(lines);
    note->setObjectName(QStringLiteral("fileNote"));
    note->setTextFormat(Qt::PlainText);
    note->setWordWrap(true);
    note->hide();
    column->addWidget(note);

    actionsRow = new Actions(lines);
    actionsRow->hide();
    column->addWidget(actionsRow);

    connect(&fileRead, &QFutureWatcher<FileEntryParts::Look>::finished, this,
            &FileTransferWidget::onFileRead);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &FileTransferWidget::restyle);

    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md): a circle is its round tile, without a bubble. One
    // that is not one by the rules (an ordinary id, a .mov, over the cap), or a build that reads no
    // video, stays what it was.
    const Air::VideoMessage::Kind kind = Air::VideoMessage::kindOf(
        fileInfo.fileName, static_cast<qint64>(fileInfo.progress.getFileSize()),
        fileInfo.resumeFileId);
    if (kind.isCircle() && AirVideoFrame::canRead()) {
        circleMs = kind.durationMs;
        circle = new AirCircleTile(this);
        circle->setCircle(fileInfo.resumeFileId, circleMs,
                          fileInfo.direction == ToxFile::RECEIVING);
        circle->onClick = [this] {
            Air::FileAction action = Air::FileAction::Open;
            const bool oursHere = fileInfo.direction == ToxFile::SENDING && circle
                                  && !circle->path().isEmpty();
            if (circleTap(offeredActions(), oursHere, &action)) {
                act(action);
            }
        };
        connect(circle, &AirCircleTile::sideChanged, this, &FileTransferWidget::tellHeight);
        // Heard to its end: a screen reader no longer says it was not played.
        connect(&AirCirclePlayer::instance(), &AirCirclePlayer::playedToEnd, this,
                [this](const QString& path) {
                    if (circle && !path.isEmpty() && path == circle->path()) {
                        refresh();
                    }
                });
        preview->hide();
        lines->hide();
    }
    Translator::registerHandler(std::bind(&FileTransferWidget::retranslate, this), this);

    // restyle() shows the state too.
    restyle();
}

FileTransferWidget::~FileTransferWidget()
{
    Translator::unregister(this);
    // KHANDAQ (0.2.91): the read of the file is not waited for: one the system holds would hold the
    // window with it. It holds nothing of the entry, its result goes with the watcher, and a
    // picture it finds is kept for the next entry of that file.
}

bool FileTransferWidget::isActive() const
{
    return active;
}

bool FileTransferWidget::holdsPointer() const
{
    return voice->isSeeking();
}

void FileTransferWidget::onFileTransferUpdate(ToxFile file)
{
    const bool sameState = file.status == fileInfo.status
                           && file.pauseStatus.localPaused() == fileInfo.pauseStatus.localPaused()
                           && file.pauseStatus.remotePaused() == fileInfo.pauseStatus.remotePaused()
                           && file.filePath == fileInfo.filePath
                           && file.connectionLost == fileInfo.connectionLost
                           && file.cancelledThere == fileInfo.cancelledThere;
    fileInfo = file;
    // KHANDAQ (0.2.57): Send again goes on in this entry, so it can be offered again once that
    // transfer has ended too.
    if (file.status != ToxFile::FINISHED && file.status != ToxFile::CANCELED
        && file.status != ToxFile::BROKEN) {
        resent = false;
    }
    // While it moves, the bar and the words go on at most twice a second, not at every packet
    // (KHANDAQ task 14, docs/LARGE-FILES.md section 6).
    if (sameState && file.status == ToxFile::TRANSMITTING && !redraw.bytesCame(steadyMs())) {
        return;
    }
    refresh();
}

void FileTransferWidget::setOnScreen(bool shown)
{
    // KHANDAQ (task 26, section 5): a circle scrolled away stops, and shrinks back.
    if (circle && !shown) {
        AirCirclePlayer::instance().stop(circle->path());
    }
    if (redraw.onScreen(shown)) {
        refresh();
        return;
    }
    syncStillClock();
}

bool FileTransferWidget::redrawsByItself() const
{
    return stillClock != nullptr && stillClock->isActive();
}

void FileTransferWidget::syncStillClock()
{
    if (!redraw.ticks()) {
        if (stillClock != nullptr) {
            stillClock->stop();
        }
        return;
    }
    if (stillClock == nullptr) {
        stillClock = new QTimer(this);
        stillClock->setInterval(static_cast<int>(Air::LargeFiles::EntryRedraw::stillEveryMs));
        connect(stillClock, &QTimer::timeout, this, [this] {
            // A transcript hidden behind another chat, or in a minimized window, draws nothing.
            if (redraw.tick(steadyMs()) && viewShown()) {
                refresh();
            }
        });
    }
    if (!stillClock->isActive()) {
        stillClock->start();
    }
}

bool FileTransferWidget::viewShown() const
{
    const QGraphicsProxyWidget* const shownBy = graphicsProxyWidget();
    const QGraphicsScene* const scene = shownBy != nullptr ? shownBy->scene() : nullptr;
    if (scene == nullptr) {
        return false;
    }
    const QList<QGraphicsView*> views = scene->views();
    return std::any_of(views.cbegin(), views.cend(), [](const QGraphicsView* view) {
        return view->isVisible() && !view->window()->isMinimized();
    });
}

void FileTransferWidget::setConversation(bool group_, const QString& personName_,
                                         bool personOnline_, Air::NetworkState network_)
{
    if (group == group_ && personName == personName_ && personOnline == personOnline_
        && network == network_) {
        return;
    }
    group = group_;
    personName = personName_;
    personOnline = personOnline_;
    network = network_;
    refresh();
}

void FileTransferWidget::setSender(const QString& sender, bool online)
{
    // KHANDAQ (task 26): not "name", which shadows the part of the entry (-Wshadow, the strict build).
    if (senderName == sender && senderOnline == online) {
        return;
    }
    senderName = sender;
    senderOnline = online;
    refresh();
}

bool FileTransferWidget::showsBoxBeforeBytes() const
{
    return boxBeforeBytes;
}

bool FileTransferWidget::showsPosterBeforeBytes() const
{
    return boxBeforeBytes && preview->hasPicture();
}

QString FileTransferWidget::shownLength() const
{
    return preview->lengthShown();
}

bool FileTransferWidget::isCircle() const
{
    return circle != nullptr;
}

AirCircleTile* FileTransferWidget::circleTile() const
{
    return circle;
}

QString FileTransferWidget::circlePath() const
{
    return circle ? circle->path() : QString();
}

bool FileTransferWidget::playerHasFocus() const
{
    return circle ? circle->hasFocus() : (!voice->isHidden() && voice->holdsFocus());
}

void FileTransferWidget::focusPlayer()
{
    if (circle) {
        circle->setFocus(Qt::OtherFocusReason);
    } else if (!voice->isHidden()) {
        voice->focusListen();
    }
}

void FileTransferWidget::setCircleAuthor(const QString& author)
{
    if (circleAuthor == author) {
        return;
    }
    circleAuthor = author;
    if (circle) {
        refresh();
    }
}

Air::EntryStatus FileTransferWidget::status() const
{
    if (group || fileInfo.direction != ToxFile::SENDING) {
        return Air::EntryStatus::None;
    }
    return Air::fileStatus(fileInfo, personOnline);
}

void FileTransferWidget::setCellOutline(const QRectF& box, const AirBubble::Corners& corners)
{
    preview->setCut(box, corners, inks.plate);
}

Air::Album::CellMarks FileTransferWidget::cellMarks() const
{
    return preview->marks();
}

void FileTransferWidget::setCellMarks(const Air::Album::PlacedMarks& placed)
{
    preview->setPlaced(placed);
}

Air::Album::PlacedMarks FileTransferWidget::placedCellMarks() const
{
    return preview->placedMarks();
}

void FileTransferWidget::setCell(const QSize& size_)
{
    cellSize = size_;
    preview->setCell(true);
    preview->move(0, 0);
    preview->setFixedSize(cellSize);
    preview->onMarks = [this] { emit cellMarksChanged(); };
    // A tap does what the file waits for, or opens the album on it once it is here.
    preview->onClick = [this] {
        const QVector<Air::FileAction> actions = offeredActions();
        for (const Air::FileAction wanted :
             {Air::FileAction::Show, Air::FileAction::Accept, Air::FileAction::SendAgain,
              Air::FileAction::DownloadAgain, Air::FileAction::Resume}) {
            if (actions.contains(wanted)) {
                act(wanted);
                return;
            }
        }
        if (actions.contains(Air::FileAction::Open)) {
            emit cellOpened();
        }
    };
    setFixedSize(cellSize);
    refresh();
}

QVector<Air::FileAction> FileTransferWidget::offeredActions() const
{
    return Air::fileEntryState(facts()).actions;
}

void FileTransferWidget::perform(Air::FileAction action)
{
    act(action);
}

const ToxFile& FileTransferWidget::file() const
{
    return fileInfo;
}

bool FileTransferWidget::asksWhereToSave() const
{
    // A group file goes where the files of its group go; a circle where voice notes go (task 26).
    return offeredActions().contains(Air::FileAction::Accept) && !group
           && !Air::isVoiceNote(fileInfo.fileName) && !circle;
}

bool FileTransferWidget::acceptInto(const QString& folder)
{
    if (!asksWhereToSave()) {
        if (offeredActions().contains(Air::FileAction::Accept)) {
            accept();
        }
        return true;
    }
    // Neither a file there nor the part of one (Air::partFilePath), as a voice note goes.
    const QString path = Air::freeFilePath(folder, fileInfo.fileName, [](const QString& candidate) {
        return QFileInfo::exists(candidate) || QFileInfo::exists(Air::partFilePath(candidate));
    });
    QFile probe(path);
    if (path.isEmpty() || !probe.open(QIODevice::WriteOnly)) {
        qWarning() << "The chosen folder cannot be written to:" << folder << probe.errorString();
        return false;
    }
    probe.remove();
    coreFile.acceptFileRecvRequest(fileInfo.friendId, fileInfo.fileNum, path);
    return true;
}

bool FileTransferWidget::hasHeightForWidth() const
{
    return true;
}

int FileTransferWidget::heightForWidth(int width) const
{
    if (cellSize.isValid()) {
        return cellSize.height();
    }
    if (circle) {
        return circle->side();
    }
    const bool pictured = !preview->isHidden();
    const int above = pictured ? previewBox(width).height() : 0;
    if (!hasLines()) {
        return above;
    }
    const int room = qMax(0, pictured ? width - 2 * Space::s12 : width);
    const int height = column->heightForWidth(room);
    return above + (pictured ? Space::s6 : 0)
           + (height >= 0 ? height : column->sizeHint().height());
}

QSize FileTransferWidget::sizeHint() const
{
    if (cellSize.isValid()) {
        return cellSize;
    }
    if (circle) {
        return QSize(circle->side(), circle->side());
    }
    const int needed = qRound(measureWithin(QWIDGETSIZE_MAX).width);
    return QSize(needed, heightForWidth(qMax(needed, width())));
}

QSize FileTransferWidget::previewBox(int entryWidth) const
{
    if (pictureBox.width() <= entryWidth) {
        return pictureBox;
    }
    return Air::MediaBox::within(pictureBox, entryWidth).expandedTo(QSize(1, 1));
}

bool FileTransferWidget::hasLines() const
{
    const QWidget* const parts[] = {head, voice, bar, note, actionsRow};
    return std::any_of(std::begin(parts), std::end(parts),
                       [](const QWidget* part) { return !part->isHidden(); });
}

int FileTransferWidget::noteWidth() const
{
    // And one for a line that is wider by a part of a pixel, which would break.
    return QFontMetrics(note->font()).horizontalAdvance(note->text()) + 1;
}

int FileTransferWidget::linesWidth() const
{
    int needed = 0;
    if (!head->isHidden()) {
        needed = Size::control + Space::s10 + name->naturalWidth() + Space::s10
                 + size->sizeHint().width();
    }
    if (!voice->isHidden()) {
        needed = qMax(needed, voice->sizeHint().width());
    }
    if (!bar->isHidden()) {
        needed = qMax(needed, movingWidth);
    } else if (!note->isHidden()) {
        needed = qMax(needed, noteWidth());
    }
    if (!actionsRow->isHidden()) {
        needed = qMax(needed, actionsRow->rowWidth());
    }
    return needed;
}

int FileTransferWidget::lastLineWidth(int room) const
{
    if (!actionsRow->isHidden()) {
        return qMin(room, actionsRow->lastRowWidth(room));
    }
    return note->isHidden() ? room : qMin(room, noteWidth());
}

ChatLineContent::Measure FileTransferWidget::measureWithin(int most) const
{
    ChatLineContent::Measure measure;
    if (cellSize.isValid()) {
        measure.width = qMin(most, cellSize.width());
        measure.lastLine = measure.width;
        return measure;
    }
    // KHANDAQ (task 26): a circle is as wide as it is round, whatever the room.
    if (circle) {
        measure.width = circle->side();
        measure.lastLine = measure.width;
        return measure;
    }
    const bool pictured = !preview->isHidden();
    const int sides = pictured ? 2 * Space::s12 : 0;
    int needed = 0;
    if (pictured) {
        // As wide as the picture, whose words go on under themselves.
        needed = qMax<int>(pictureBox.width(), Size::bubbleMin);
        if (!actionsRow->isHidden()) {
            needed = qMax(needed, actionsRow->widest() + sides);
        }
    } else {
        needed = linesWidth();
    }
    const int width = qMin(most, needed);
    measure.width = width;
    measure.lastLine = lastLineWidth(qMax(0, width - sides));
    return measure;
}

ChatLineContent::Picture FileTransferWidget::picture() const
{
    ChatLineContent::Picture shown;
    if (!cellSize.isValid() && !preview->isHidden()) {
        shown.height = previewBox(width()).height();
        shown.alone = !hasLines();
    }
    return shown;
}

qreal FileTransferWidget::lastBaseline() const
{
    // The meta stands level with the foot of the entry.
    return -1.0;
}

void FileTransferWidget::setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners)
{
    if (outline.isEmpty() || outlineBox != box || outlineCorners != corners) {
        outlineBox = box;
        outlineCorners = corners;
        outline = AirBubble::pathOf(box, corners);
        update();
    }
    place();
}

void FileTransferWidget::setBubbleInks(const AirBubble::Inks& inks_)
{
    if (inks.fill == inks_.fill) {
        return;
    }
    inks = inks_;
    restyle();
    place();
}

void FileTransferWidget::place()
{
    if (cellSize.isValid()) {
        return;
    }
    if (circle) {
        circle->move(0, 0);
        return;
    }
    int top = 0;
    int side = 0;
    if (!preview->isHidden()) {
        // In the middle of a bubble wider than it.
        const QSize box = previewBox(width());
        preview->setFixedSize(box);
        preview->move((width() - box.width()) / 2, 0);
        const QRectF bubble = outline.isEmpty() ? QRectF(rect()) : outlineBox;
        preview->setCut(bubble.translated(-preview->pos()), outlineCorners, inks.plate);
        top = box.height() + Space::s6;
        side = Space::s12;
    }
    lines->setGeometry(side, top, qMax(0, width() - 2 * side), qMax(0, height() - top));
}

void FileTransferWidget::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    place();
}

Air::FileFacts FileTransferWidget::facts() const
{
    Air::FileFacts result;
    result.status = fileInfo.status;
    result.incoming = fileInfo.direction == ToxFile::RECEIVING;
    result.pausedHere = fileInfo.pauseStatus.localPaused();
    result.pausedThere = fileInfo.pauseStatus.remotePaused();
    result.size = static_cast<qint64>(fileInfo.progress.getFileSize());
    result.progress = fileInfo.progress.getProgress();
    result.bytesPerSecond = figures.bytesPerSecond;
    result.etaSeconds = figures.etaSeconds;
    result.bytesDone = static_cast<qint64>(fileInfo.progress.getBytesSent());
    result.group = group;
    result.voiceNote = Air::isVoiceNote(fileInfo.fileName);
    // KHANDAQ (0.2.91): whether the file is there comes with the read of it, off the main thread
    // (readFile); until it has come, the file is taken to be at its path, as the history has it.
    const bool onDisk = !fileInfo.filePath.isEmpty()
                        && (diskPath != fileInfo.filePath || fileOnDisk);
    result.here = fileInfo.status == ToxFile::FINISHED && onDisk;
    // KHANDAQ (task 14, 03.12.2026): in a group too, for a file that failed; one the person
    // cancelled stays given to nobody (inbox #106), and the group says whether it takes it.
    result.canSendAgain = !result.incoming && !resent && onDisk
                          && (group ? fileInfo.status == ToxFile::BROKEN : personOnline);
    result.waitsConnection = fileInfo.connectionLost;
    result.cancelledThere = fileInfo.cancelledThere;
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): its sender, a person or a member.
    result.senderOnline = group ? senderOnline : personOnline;
    result.stoppedAtClose = fileInfo.stoppedAtClose;
    // KHANDAQ (0.2.57): a group file that is not on this computer yet came and waits for Show.
    // KHANDAQ (inbox #106, task 14): the window says so (ToxFile::held); any other of a member that
    // waits does so for a tap that fetches it.
    result.held = group && result.incoming && fileInfo.status == ToxFile::INITIALIZING
                  && fileInfo.held;
    result.network = network;
    return result;
}

QString FileTransferWidget::sizeText() const
{
    return AirStrings::byteSizeText(static_cast<qint64>(fileInfo.progress.getFileSize()),
                                    Translator::locale());
}

void FileTransferWidget::restyle()
{
    icon->setInks(inks.plate, inks.meta);
    name->setInk(inks.ink);
    size->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(size, air().color(inks.meta));
    note->setFont(air().font(TextRole::Caption));
    bar->setInks(inks.plate, inks.ink);
    voice->setInks(inks.plate, inks.ink, inks.meta);
    for (AirButton* const button : actionButtons) {
        button->setInks(inks.ink, inks.meta);
    }
    refresh();
}

void FileTransferWidget::retranslate()
{
    // The actions, the note and the sizes are words of the interface.
    shownActions.clear();
    refresh();
}

void FileTransferWidget::refresh()
{
    // KHANDAQ (task 14, desktop part 2, section 6): the speed and the time left of its pass, while
    // it moves; a cell of an album says neither and needs no clock.
    const qint64 nowMs = steadyMs();
    const bool moving = fileInfo.status == ToxFile::TRANSMITTING && !fileInfo.connectionLost;
    if (moving) {
        figures = pass.moving(nowMs, static_cast<qint64>(fileInfo.progress.getBytesSent()),
                              static_cast<qint64>(fileInfo.progress.getFileSize()));
    } else {
        pass.stopped();
        figures = Air::LargeFiles::TransferPass::Figures();
    }
    redraw.drawn(nowMs, moving && !cellSize.isValid());
    syncStillClock();

    askFileRead();
    const Air::FileFacts now = facts();
    const Air::FileEntryState state = Air::fileEntryState(now);
    active = fileInfo.status != ToxFile::FINISHED && fileInfo.status != ToxFile::CANCELED
             && fileInfo.status != ToxFile::BROKEN;
    if (circle) {
        refreshCircle(now, state);
        return;
    }

    // A photo that is here shows itself; a voice note is a player; any other file is its line.
    // KHANDAQ (parity 28.11.2026, inbox #34): a video shows its first picture as the phones show
    // it, ours while it goes and theirs once it is here; one without a picture stays its line.
    const bool shown =
        !now.voiceNote && !fileInfo.filePath.isEmpty() && (now.here || !now.incoming);
    const bool picture = shown && previewFormat(fileInfo.filePath);
    const bool video = shown && !picture && videoFormat(fileInfo.filePath)
                       && AirVideoFrame::canRead();
    // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs before its
    // bytes stands in the box of its kind, by its name, with the mark of what it waits for and
    // nothing of the file; it stood as the line of a file until every byte was here.
    const Air::LargeFiles::TheirKind before =
        (now.incoming && !now.here && !now.voiceNote && !picture && !video && !cellSize.isValid()
         && fileInfo.status != ToxFile::FINISHED)
            ? Air::LargeFiles::kindBeforeBytes(fileInfo.fileName)
            : Air::LargeFiles::TheirKind::File;
    if (before != Air::LargeFiles::TheirKind::File) {
        previewPath.clear();
        boxBeforeBytes = true;
        // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what the BEGIN of a group file
        // said of it: the shape of the original, the length of a video, a poster drawn blurred. In
        // Khandaq Community the poster waits for Show, as everything of a file of another member.
        const Air::BeginTail::Tail tail = group ? Air::BeginTail::Kept::of(fileInfo.resumeFileId)
                                                : Air::BeginTail::Tail();
        const bool told = tail.valid && tail.kind == before;
        const QSize shape = told && tail.shape.isValid() ? tail.shape
                                                         : Air::LargeFiles::boxBeforeShape(before);
        // KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box it has once its bytes are
        // here, of the shape the tail gave or of its kind; the entry takes it to its own width
        // (previewBox).
        pictureBox = Air::MediaBox::box(shape);
        preview->setFixedSize(pictureBox);
        const bool posterShown =
            told && !tail.poster.isEmpty() && !state.actions.contains(Air::FileAction::Show);
        if (posterShown && posterOf != tail.poster) {
            posterOf = tail.poster;
            posterBlurred =
                Air::Photo::blurred(Air::BeginTail::posterPicture(tail.poster), posterBlur);
        }
        preview->setPicture(posterShown ? posterBlurred : QImage());
        preview->setLength(told && tail.durationMs > 0
                               ? AirStrings::durationText(tail.durationMs / 1000)
                               : QString());
        preview->setPlayMark(before == Air::LargeFiles::TheirKind::Video);
        preview->setProgress(state.progress);
        // Drawn as a cell of an album is: the glyph of what it waits for on a dark disc in its
        // middle, the mark of its kind while nothing else is said, the bar along its foot.
        preview->setCell(true);
        QString glyph = cellGlyphName(state);
        if (glyph.isEmpty()) {
            glyph = before == Air::LargeFiles::TheirKind::Video ? QStringLiteral("video")
                                                                : QStringLiteral("image");
        }
        preview->setGlyph(
            air().icon(glyph, air().color(Color::FixedWhite), Size::icon, devicePixelRatioF()));
        preview->show();
        setPictureShape(shape);
    } else if (boxBeforeBytes) {
        boxBeforeBytes = false;
        posterOf.clear();
        posterBlurred = QImage();
        preview->setCell(false);
        preview->setGlyph(QPixmap());
        preview->setProgress(-1);
        preview->hide();
        setPictureShape(QSize());
    }
    if ((picture || video) && previewPath != fileInfo.filePath) {
        previewPath = fileInfo.filePath;
        // KHANDAQ (0.2.91): the picture comes with the read of the file (readFile).
        showKeptPicture(video);
    } else if (!picture && !video && !previewPath.isEmpty()) {
        previewPath.clear();
        preview->hide();
        setPictureShape(QSize());
    }

    if (cellSize.isValid()) {
        // KHANDAQ (30.11.2026): a cell of an album, its box always there (setCell).
        const QString words = AirStrings::fileNoteText(state, group ? senderName : personName,
                                                       Translator::locale());
        voice->hide();
        head->hide();
        bar->hide();
        note->hide();
        actionsRow->hide();
        lines->hide();
        preview->setPlayMark(video);
        preview->setProgress(state.progress);
        const QString glyph = cellGlyphName(state);
        preview->setGlyph(glyph.isEmpty() ? QPixmap()
                                          : air().icon(glyph, Qt::white, Size::icon,
                                                       devicePixelRatioF()));
        preview->show();
        const QString named =
            AirStrings::text(Text::FileNameAndSize).arg(shownFileName(fileInfo), sizeText());
        const QString heard = spokenState(state, words);
        const QString spoken = withPreviewWords(
            heard.isEmpty() ? named : AirStrings::text(Text::FileNameAndSize).arg(named, heard));
        // KHANDAQ (names, 01.12.2026): as text: a file name may look like markup (NAMES.md §6.1).
        preview->setToolTip(Qt::convertFromPlainText(spoken, Qt::WhiteSpaceNormal));
        setAccessibleName(spoken);
        return;
    }

    // KHANDAQ (media seek, 30.11.2026): an audio file that is here plays under its line, from the
    // player of voice notes, with its length from the read of the file.
    const bool audioFile = !now.voiceNote && now.here && playsHere(fileInfo);
    voice->setVisible(now.voiceNote || audioFile);
    if (audioFile) {
        voice->setTitle(shownFileName(fileInfo));
        voice->setNote(fileInfo.filePath, diskPath == fileInfo.filePath ? voiceLengthMs : -1, true,
                       sizeText());
    }
    if (now.voiceNote) {
        // KHANDAQ (0.2.91): the length of the note comes from its header with the read of the file.
        const qint64 lengthMs = diskPath == fileInfo.filePath ? voiceLengthMs : -1;
        // A note of a person that waits for Accept: Listen fetches it (acceptVoiceNote). So does
        // a note of a group that holds it, or waits for a tap (inbox #106, task 14).
        const bool fetchable = now.incoming && fileInfo.status == ToxFile::INITIALIZING;
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 1): a note of ours is here while its file is
        // on this computer, as a circle of ours is (refreshCircle): it plays while it goes, waits or
        // failed to go, by a tap and in a chain.
        const bool ownOnDisk = !now.incoming && !fileInfo.filePath.isEmpty()
                               && (diskPath != fileInfo.filePath || fileOnDisk);
        voice->setNote(fileInfo.filePath, lengthMs, now.here || ownOnDisk, sizeText(), fetchable);
        if (playWhenHere && now.here) {
            playWhenHere = false;
            AirVoicePlayer& player = AirVoicePlayer::instance();
            if (!player.isPlaying(fileInfo.filePath)) {
                player.toggle(fileInfo.filePath);
            }
        } else if (fileInfo.status == ToxFile::CANCELED || fileInfo.status == ToxFile::BROKEN) {
            playWhenHere = false;
        }
    }

    // Under a picture or a voice note the line is the transfer alone.
    const bool showsHead = !now.voiceNote && preview->isHidden();
    head->setVisible(showsHead);
    name->setText(now.voiceNote ? AirStrings::text(Text::VoiceNote) : shownFileName(fileInfo));
    size->setText(sizeText());

    // KHANDAQ (task 24): the box of one of theirs before its bytes draws its bar along its foot; a
    // second one under it stood as a dot while little had come.
    bar->setVisible(state.progress >= 0 && !boxBeforeBytes);
    bar->setProgress(qMax(0.0, state.progress));

    const QString words =
        AirStrings::fileNoteText(state, group ? senderName : personName, Translator::locale());
    // KHANDAQ (task 24, section 11.1): under the box its size stands where the line of a file was.
    const QString shownWords =
        (boxBeforeBytes && words.isEmpty() && state.progress < 0) ? sizeText() : words;
    note->setText(shownWords);
    note->setVisible(!shownWords.isEmpty());
    AirPaint::textColor(note, air().color(state.isProblem() ? inks.danger : inks.meta));

    setActions(state.actions);
    lines->setVisible(hasLines());
    if (preview->isHidden()) {
        // The picture may have gone; one that came is placed with the line of the transcript.
        place();
    }

    // What a screen reader says for the entry: the name and the size, then the state.
    QString spoken = now.voiceNote ? voice->spokenText()
                                   : AirStrings::text(Text::FileNameAndSize)
                                         .arg(shownFileName(fileInfo), sizeText());
    const QString heard = spokenState(state, words);
    if (!heard.isEmpty()) {
        spoken = AirStrings::text(Text::FileNameAndSize).arg(spoken, heard);
    }
    setAccessibleName(withPreviewWords(spoken));

    tellHeight();
}

void FileTransferWidget::refreshCircle(const Air::FileFacts& now, const Air::FileEntryState& state)
{
    preview->hide();
    lines->hide();
    // Here: theirs once all of it came, ours while its file is on this computer (it shows while it
    // goes, as a video of ours does).
    const bool onDisk = !fileInfo.filePath.isEmpty() && (diskPath != fileInfo.filePath || fileOnDisk);
    const bool here = now.incoming ? now.here : onDisk;
    const QString path = here ? fileInfo.filePath : QString();
    if (here && path != circle->path()) {
        // A first picture read before shows at once; the read of the file checks it (boxPicture).
        KeptPicture kept;
        if (keptPicture(pictureKey(path, qMax<qreal>(1.0, devicePixelRatioF()), false), &kept)) {
            circle->setFirstPicture(kept.picture);
        }
    }
    const bool pathMoved = path != circle->path();
    circle->setPath(path);
    Air::FileAction tap = Air::FileAction::Open;
    const bool waits = circleTap(state.actions, !now.incoming && here, &tap);
    circle->setTransfer(waits ? circleGlyphName(tap) : QString(), state.progress, sizeText());
    circle->setTransferAction(waits ? AirStrings::fileActionText(tap) : QString());

    // One element for a screen reader (section 6): "Video message, 0:12, from Amina", "not played
    // yet" while one of theirs is not heard to its end, then how its transfer goes.
    const bool notPlayed = now.incoming && circle->showsUnreadDot();
    QString spoken =
        AirStrings::spokenVideoMessage(circleMs, now.incoming ? circleAuthor : QString(), notPlayed);
    const QString words =
        AirStrings::fileNoteText(state, group ? senderName : personName, Translator::locale());
    const QString heard = spokenState(state, words);
    if (!heard.isEmpty()) {
        spoken = AirStrings::text(Text::FileNameAndSize).arg(spoken, heard);
    }
    spoken = withPreviewWords(spoken);
    setAccessibleName(spoken);
    circle->setAccessibleName(spoken);
    circle->setToolTip(Qt::convertFromPlainText(spoken, Qt::WhiteSpaceNormal));
    place();
    tellHeight();
    if (pathMoved) {
        emit circleChanged();
    }
}

void FileTransferWidget::setActions(const QVector<Air::FileAction>& actions)
{
    if (actions == shownActions && actionButtons.size() == actions.size()) {
        actionsRow->setVisible(!actions.isEmpty());
        return;
    }
    for (AirButton* const button : actionButtons) {
        button->hide();
        button->deleteLater();
    }
    actionButtons.clear();
    shownActions = actions;
    for (const Air::FileAction action : actions) {
        auto* const button = new AirButton(AirButton::Kind::Quiet, actionsRow);
        button->setText(AirStrings::fileActionText(action));
        // The first action in the ink of the bubble, the rest in its meta.
        button->setInks(inks.ink, inks.meta);
        button->setEmphasis(actionButtons.isEmpty());
        button->setObjectName(QStringLiteral("fileAction%1").arg(static_cast<int>(action)));
        connect(button, &AirButton::clicked, this, [this, action] { act(action); });
        button->show();
        actionButtons.append(button);
    }
    actionsRow->setButtons(actionButtons);
    actionsRow->setVisible(!actions.isEmpty());
}

void FileTransferWidget::act(Air::FileAction action)
{
    const bool incoming = fileInfo.direction == ToxFile::RECEIVING;
    switch (action) {
    case Air::FileAction::Accept:
        accept();
        return;
    case Air::FileAction::Decline:
        // KHANDAQ (inbox #106, task 14): a group file is no transfer of CoreFile: the window stops
        // it, and nothing is said to the group.
        if (group) {
            emit groupFileWanted(fileInfo, false);
            return;
        }
        coreFile.rejectFileRecvRequest(fileInfo.friendId, fileInfo.fileNum);
        return;
    case Air::FileAction::Pause:
    case Air::FileAction::Resume:
        coreFile.pauseResumeFile(fileInfo.friendId, fileInfo.fileNum);
        return;
    case Air::FileAction::Cancel:
        if (group) {
            // KHANDAQ (inbox #106): a group file is no transfer of CoreFile (its friendId is the
            // number of the group): the main window stops ours (Core::cancelGroupFileSend).
            if (!incoming) {
                emit groupFileSendCancelled(fileInfo);
            } else {
                // KHANDAQ (inbox #106, task 14): one of a member stops here alone.
                emit groupFileWanted(fileInfo, false);
            }
            return;
        }
        if (incoming) {
            coreFile.cancelFileRecv(fileInfo.friendId, fileInfo.fileNum);
        } else {
            coreFile.cancelFileSend(fileInfo.friendId, fileInfo.fileNum);
        }
        return;
    case Air::FileAction::SendAgain:
        sendAgain();
        return;
    case Air::FileAction::Open:
        open();
        return;
    case Air::FileAction::ShowInFolder:
        showInFolder();
        return;
    case Air::FileAction::Show:
        // KHANDAQ (inbox #106): it is here, held in memory (accept writes it, the group's way).
        accept();
        return;
    case Air::FileAction::DownloadAgain:
        // KHANDAQ (inbox #106, task 14): its sender is asked for it again, in this entry; a person
        // with packet 164 (docs/LARGE-FILES.md section 10), and the offer that answers it is taken.
        if (group) {
            emit groupFileWanted(fileInfo, true);
        } else if (incoming && !fileInfo.resumeFileId.isEmpty()) {
            coreFile.askFileAgain(fileInfo.friendId, fileInfo.resumeFileId);
        }
        return;
    }
}

void FileTransferWidget::accept()
{
    if (facts().held) {
        // KHANDAQ (0.2.57): the file is here already, in memory; the app writes it where the
        // files of its group go.
        emit heldFileAccepted(fileInfo);
        return;
    }
    if (group) {
        // KHANDAQ (inbox #106, task 14): a file of a member that waits for a tap: the window asks
        // its sender for it, and it goes where the files of its group go.
        emit groupFileWanted(fileInfo, true);
        return;
    }
    if (Air::isVoiceNote(fileInfo.fileName)) {
        acceptVoiceNote(false);
        return;
    }
    // KHANDAQ (task 26): a circle is watched in the app, not kept as a file: it goes into the app's
    // own folder of circles, as a voice note goes into its own.
    if (circle) {
        acceptIntoApp(Air::videoMessageFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath())), false);
        return;
    }
    acceptAsked();
}

void FileTransferWidget::acceptVoiceNote(bool play)
{
    if (facts().held) {
        playWhenHere = play;
        emit heldFileAccepted(fileInfo);
        return;
    }
    if (group) {
        playWhenHere = play;
        emit groupFileWanted(fileInfo, true);
        return;
    }
    // KHANDAQ (QA live 2026-11-14): a voice note is listened to, not kept as a file. It had to be
    // accepted and saved somewhere before Listen would play it. Accept and Listen now take it into
    // the app's own folder without asking where. It still comes only when one of them is pressed.
    // KHANDAQ (task 18, D9): in the second space, its own folder.
    acceptIntoApp(Air::voiceNoteFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath())), play);
}

void FileTransferWidget::acceptIntoApp(const QString& folder, bool play)
{
    QString path;
    if (QDir().mkpath(folder)) {
        // Neither a note there nor the part of one (Air::partFilePath).
        path = Air::freeFilePath(folder, fileInfo.fileName, [](const QString& candidate) {
            return QFileInfo::exists(candidate)
                   || QFileInfo::exists(Air::partFilePath(candidate));
        });
    }
    QFile probe(path);
    const bool writable = !path.isEmpty() && probe.open(QIODevice::WriteOnly);
    if (writable) {
        probe.remove();
    }
    if (!writable) {
        // The folder of the app cannot be written to: where the file goes is asked, as for any file.
        qWarning() << "The folder of the app for this file cannot be written to";
        acceptAsked();
        return;
    }
    playWhenHere = play;
    coreFile.acceptFileRecvRequest(fileInfo.friendId, fileInfo.fileNum, path);
}

void FileTransferWidget::acceptAsked()
{
    // KHANDAQ (0.2.57): a folder of the settings that is empty or gone no longer opens the question
    // at the root of the disk, where macOS lets nothing be written.
    const QString folder = Air::saveQuestionFolder(
        settings.getGlobalAutoAcceptDir(),
        QStandardPaths::writableLocation(QStandardPaths::DownloadLocation), QDir::homePath(),
        [](const QString& candidate) { return QFileInfo(candidate).isDir(); });
    // KHANDAQ (15.12.2026): in that folder, under the last part of the name that came.
    askWhereToSave(Air::saveQuestionPath(folder, fileInfo.fileName));
}

void FileTransferWidget::askWhereToSave(const QString& suggested)
{
    // Asked over the window, which it belongs to, rather than as a window of its own.
    // KHANDAQ (0.2.57): the window that shows the transcript. To Qt this entry is a window of its
    // own, and a dialog given it as its parent went into the transcript's scene with it.
    const QString path =
        QFileDialog::getSaveFileName(AirWindow::of(this), AirStrings::text(Text::FileSaveTitle),
                                     suggested);
    if (path.isEmpty()) {
        return;
    }
    // Whether the place can be written to; the file dialog asked before replacing a file there.
    QFile probe(path);
    if (!probe.open(QIODevice::WriteOnly)) {
        // KHANDAQ (0.2.57): the reason goes to the log. On macOS "Operation not permitted" is the
        // privacy protection of the folder, "Permission denied" the rights on the folder itself.
        // A file already there that could not be opened is no longer removed with the probe.
        qWarning() << "The chosen folder cannot be written to:" << QFileInfo(path).absolutePath()
                   << probe.errorString();
        AirDialog* const notice =
            AirDialog::notice(this, AirStrings::text(Text::FileAcceptFailedTitle),
                              AirStrings::text(Text::FileNotWritable));
        if (notice) {
            // KHANDAQ (0.2.57): the notice says to choose another folder, so OK asks again, in the
            // folder chosen last. Esc, a click beside the notice or Cancel in the question end it.
            connect(notice, &AirDialog::finished, this, [this, path](bool confirmed) {
                if (!confirmed) {
                    return;
                }
                // Once the notice has gone, and only while the file still waits for an answer.
                QTimer::singleShot(0, this, [this, path] {
                    if (fileInfo.status == ToxFile::INITIALIZING
                        && fileInfo.direction == ToxFile::RECEIVING) {
                        askWhereToSave(path);
                    }
                });
            });
        }
        return;
    }
    probe.remove();
    // KHANDAQ (task 31, the audit of MSG-34, D3): the person chose the place: auto-delete never
    // takes the file from there.
    coreFile.acceptFileRecvRequest(fileInfo.friendId, fileInfo.fileNum, path, QByteArray(), true);
}

void FileTransferWidget::sendAgain()
{
    const QFileInfo info(fileInfo.filePath);
    if (!info.isFile() || info.size() <= 0) {
        AirDialog::notice(this, AirStrings::text(Text::FileNotSentTitle),
                          AirStrings::text(Text::FileUnreadable)
                              .arg(Names::isolate(fileInfo.fileName)));
        return;
    }
    // KHANDAQ (task 14): a file grown over the limit since it went is refused here as on its first
    // send, with its name, its size and the limit; it was offered again, past every check. In a
    // group it was refused later, as if the group were not connected.
    // A group takes 200 MB until v2 goes (docs/LARGE-FILES.md section 3).
    const qint64 cap = group ? Air::LargeFiles::groupSendCapBytes : Air::LargeFiles::capBytes;
    if (info.size() > cap) {
        AirDialog::notice(this, AirStrings::text(Text::FileNotSentTitle),
                          AirStrings::fileTooLargeText(
                              fileInfo.fileName, info.size(),
                              group ? Air::groupFileLimitShownBytes : Air::fileLimitShownBytes,
                              Translator::locale()));
        return;
    }
    if (group) {
        // KHANDAQ (task 14, 03.12.2026): the main window queues it into the group, or says why the
        // group does not take it now (Widget::sendGroupFileAgain); its entry moves again once it
        // goes, which ends the offer, and one that goes already is not queued twice.
        emit groupFileSentAgain(fileInfo);
        return;
    }
    if (!personOnline) {
        AirDialog::notice(this, AirStrings::text(Text::FileNotSentTitle),
                          AirStrings::text(Text::FileOffline).arg(Names::isolate(personName)));
        return;
    }
    resent = true;
    // KHANDAQ (0.2.57): the same file goes under the same Tox file id, so the person can go on
    // with what they have of it, in its entry. A file changed since is another file: its length or
    // its last change tells it, and one whose last change is not known goes as a new file.
    const bool same =
        Air::isSameSource(fileInfo.stamp, static_cast<qint64>(fileInfo.progress.getFileSize()),
                          Air::fileStampAt(fileInfo.filePath));
    // KHANDAQ (28.11.2026): a file sent as a reply goes again as that reply.
    coreFile.sendFile(fileInfo.friendId, fileInfo.fileName, fileInfo.filePath, info.size(),
                      same ? fileInfo.resumeFileId : QByteArray(), fileInfo.replyHeader);
    refresh();
}

void FileTransferWidget::open()
{
    if (fileInfo.status != ToxFile::FINISHED && fileInfo.direction == ToxFile::RECEIVING) {
        return;
    }
    // Pictures open in the viewer of the app; anything else as the system opens it, an
    // executable only after a question.
    if (ImageViewerWidget::isImagePath(fileInfo.filePath)) {
        auto* const viewer = new ImageViewerWidget(fileInfo.filePath);
        // KHANDAQ (inbox #137, 04.12.2026): a preview says so under its picture.
        if (previewOnly) {
            viewer->setNote(0, AirStrings::text(Text::HistoryPreviewOnly));
        }
        viewer->show();
    } else if (videoFormat(fileInfo.filePath) && ImageViewerWidget::playsHere(fileInfo.filePath)) {
        // KHANDAQ (MED-04, 10.12.2026): a video this build reads plays in the viewer of the app,
        // at once, with its controls; any other still plays in the system's player.
        auto* const viewer =
            new ImageViewerWidget(QStringList{fileInfo.filePath}, 0, QString());
        if (previewOnly) {
            viewer->setNote(0, AirStrings::text(Text::HistoryPreviewOnly));
        }
        viewer->show();
    } else {
        messageBoxManager.confirmExecutableOpen(QFileInfo(fileInfo.filePath));
    }
}

void FileTransferWidget::showInFolder()
{
    const QString folder = QFileInfo(fileInfo.filePath).dir().path();
    QDesktopServices::openUrl(QUrl::fromLocalFile(folder));
}

void FileTransferWidget::paintEvent(QPaintEvent* event)
{
    // KHANDAQ (0.2.91): the entry is drawn only on a screen, so the read of its file starts here.
    // Neither its show nor the lines the transcript counts in view say so: the proxy of the line
    // shows the entry as it takes it, and a transcript built hidden counts the lines of a view
    // nobody sees.
    readFile();
    if (!cellSize.isValid() && !preview->isHidden() && preview->width() < width()) {
        // KHANDAQ (#102): a picture narrower than its bubble stands on the plate.
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setClipRect(0, 0, width(), preview->height());
        painter.fillPath(outline, air().color(inks.plate));
    }
    QWidget::paintEvent(event);
}

void FileTransferWidget::askFileRead()
{
    // A file of the person is read once it has come whole; ours whenever it shows, as it goes too.
    const bool incoming = fileInfo.direction == ToxFile::RECEIVING;
    const bool finished = fileInfo.status == ToxFile::FINISHED;
    const QString key = fileInfo.filePath.isEmpty() || (incoming && !finished)
                            ? QString()
                            : QStringLiteral("%1|%2").arg(finished ? 1 : 0).arg(fileInfo.filePath);
    if (key == readKey) {
        return;
    }
    readKey = key;
    readPending = !key.isEmpty();
    if (readPending) {
        // Drawn again if it is on a screen, which starts the read.
        update();
        // KHANDAQ (MED-05, 14.12.2026): the read of a voice note is its MP4 header alone
        // (readLook, Air::mp4DurationMs): it starts at once, not when the entry is drawn, so that
        // its length is known before it shows, to a screen reader and in the time of its line. One
        // above the view after a start said "--:--".
        if (showsOf(fileInfo) == Shows::VoiceNote) {
            readFile();
        }
    }
}

void FileTransferWidget::readFile()
{
    if (!readPending) {
        return;
    }
    readPending = false;
    readingKey = readKey;
    const QString path = fileInfo.filePath;
    const Shows shows = showsOf(fileInfo);
    const bool incoming = fileInfo.direction == ToxFile::RECEIVING;
    const bool finished = fileInfo.status == ToxFile::FINISHED;
    const qreal ratio = qMax<qreal>(1.0, devicePixelRatioF());
    // A cell of an album cuts its picture itself; a single photo or video has it cut to its box.
    const bool cell = cellSize.isValid();
    fileRead.setFuture(
        QtConcurrent::run(&Air::fileReads(), [path, shows, incoming, finished, ratio, cell]() {
            return readLook(path, shows, incoming, finished, ratio, cell);
        }));
}

void FileTransferWidget::onFileRead()
{
    // The read of a file the entry has left, or of this one before it came whole, is not of what
    // it shows now, which is read in turn. The watcher may still be told of the end of the read it
    // watched before: the one it watches now may go on, and its result is never waited for here.
    const QFuture<FileEntryParts::Look> read = fileRead.future();
    if (readingKey != readKey || !read.isFinished() || read.resultCount() < 1) {
        return;
    }
    const FileEntryParts::Look look = read.result();
    diskPath = fileInfo.filePath;
    fileOnDisk = look.onDisk;
    voiceLengthMs = look.voiceLengthMs;
    // KHANDAQ (task 26): a circle's first picture, in its square.
    if (circle) {
        circle->setFirstPicture(look.picture);
    }
    if (!previewPath.isEmpty() && !showPicture(look.picture, look.videoLengthMs, look.shape)) {
        // Not a picture after all, or not here: the entry goes back to its line.
        preview->hide();
        setPictureShape(QSize());
    }
    // The line of the file goes or comes, the actions follow what was found, and the entry says
    // its new height.
    refresh();
}

void FileTransferWidget::showKeptPicture(bool video)
{
    // The shape of the box is known from the picture only: until it comes the photo or the video
    // is the line of a file, which it stays when none comes.
    preview->hide();
    preview->setPicture(QImage());
    preview->setPlayMark(video);
    KeptPicture kept;
    if (keptPicture(pictureKey(previewPath, qMax<qreal>(1.0, devicePixelRatioF()),
                               cellSize.isValid()),
                    &kept)
        && showPicture(kept.picture, kept.videoLengthMs, kept.shape)) {
        // Read before: it shows at once, and the read of the file checks that the file is still
        // the one it was read from (boxPicture).
        return;
    }
    setPictureShape(QSize());
}

QSize FileTransferWidget::pictureShape() const
{
    return shownShape;
}

void FileTransferWidget::setPreviewOnly(bool previewOnly_)
{
    if (previewOnly == previewOnly_) {
        return;
    }
    previewOnly = previewOnly_;
    refresh();
}

bool FileTransferWidget::isPreviewOnly() const
{
    return previewOnly;
}

QString FileTransferWidget::withPreviewWords(const QString& spoken) const
{
    return previewOnly ? AirStrings::text(Text::FileNameAndSize)
                             .arg(spoken, AirStrings::text(Text::HistoryPreviewOnly))
                       : spoken;
}

void FileTransferWidget::setPictureShape(const QSize& shape)
{
    if (shape == shownShape) {
        return;
    }
    shownShape = shape;
    emit pictureShapeChanged();
}

bool FileTransferWidget::showPicture(const QImage& image, qint64 videoLengthMs, const QSize& shape)
{
    if (image.isNull()) {
        return false;
    }
    const qreal ratio = qMax<qreal>(1.0, devicePixelRatioF());
    QImage shown = image;
    shown.setDevicePixelRatio(ratio);
    // KHANDAQ (30.11.2026): a cell of an album keeps its square, and the picture fills it.
    if (!cellSize.isValid()) {
        pictureBox = QSize(qRound(image.width() / ratio), qRound(image.height() / ratio));
        preview->setFixedSize(pictureBox);
    }
    preview->setLength(videoLengthMs > 0 ? AirStrings::durationText(videoLengthMs / 1000)
                                         : QString());
    preview->setPicture(shown);
    preview->show();
    setPictureShape(shape);
    return true;
}

void FileTransferWidget::tellHeight()
{
    // The constructor gets here through restyle(), so the calls are spelled out: the class is
    // final, and these are the functions dynamic binding would pick at any other time as well.
    const int needed = qRound(FileTransferWidget::measureWithin(QWIDGETSIZE_MAX).width);
    const bool widthMoved = needed != toldWidth;
    toldWidth = needed;
    if (widthMoved || FileTransferWidget::heightForWidth(width()) != height()) {
        updateGeometry();
        emit heightChanged();
    }
}

// ---- OutgoingFileList ----

// The initialiser in the class declares it; C++11 also wants a definition once a reference binds to
// it, as QCOMPARE's does, or the Windows build of the tests fails to link.
constexpr int OutgoingFileList::linesMax;

int OutgoingFileList::shownOf(int count)
{
    return count <= linesMax ? count : linesMax - 1;
}

OutgoingFileList::OutgoingFileList(const QStringList& paths, QWidget* parent, AirPhotoEdits* edits_)
    : QWidget(parent)
    , files{paths}
    , edits{edits_}
{
    setAttribute(Qt::WA_TranslucentBackground, true);
    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s8);

    const QLocale locale = Translator::locale();
    const int shown = shownOf(paths.size());
    for (int i = 0; i < shown; ++i) {
        const QString path = paths.at(i);
        const QFileInfo info(path);
        // A file that is not there has no size to say; Send says why it does not go.
        const QString sizeText =
            info.isFile() ? AirStrings::byteSizeText(info.size(), locale) : QString();

        // The glyph, the name and the size on one line, as a file entry has them; the square of a
        // photo takes the place of the glyph, and every line is as tall as it, so the names align.
        auto* const row = new QWidget(this);
        row->setFixedHeight(Size::tileDesk);
        auto* const rowLayout = new QHBoxLayout(row);
        rowLayout->setContentsMargins(0, 0, 0, 0);
        rowLayout->setSpacing(Space::s10);
        Line line;
        line.glyph = new QLabel(row);
        line.glyph->setObjectName(QStringLiteral("fileGlyph"));
        line.glyph->setFixedSize(Size::tileDesk, Size::tileDesk);
        line.glyph->setAlignment(Qt::AlignCenter);
        rowLayout->addWidget(line.glyph, 0, Qt::AlignVCenter);
        if (previewFormat(path)) {
            line.glyph->hide();
            line.picture = new Preview(row);
            line.picture->setObjectName(QStringLiteral("filePicture"));
            line.picture->setFixedSize(Size::tileDesk, Size::tileDesk);
            // Nothing opens from here.
            line.picture->setCursor(Qt::ArrowCursor);
            rowLayout->addWidget(line.picture, 0, Qt::AlignVCenter);
        }
        line.name = new Name(row);
        line.name->setText(info.fileName());
        rowLayout->addWidget(line.name, 1, Qt::AlignVCenter);
        line.size = new QLabel(row);
        line.size->setTextFormat(Qt::PlainText);
        line.size->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        line.size->setText(sizeText);
        rowLayout->addWidget(line.size, 0, Qt::AlignVCenter);
        // KHANDAQ (parity MED-02, 10.12.2026): a photo is cropped and turned, drawn and written on (11.12.2026) before
        // it goes, as on the phones.
        if (edits && AirPhotoEdits::takes(path)) {
            auto* const edit = new AirIconButton(QStringLiteral("edit"), row);
            edit->setObjectName(QStringLiteral("filePhotoEdit"));
            // As tall as the line, as the square of the photo is.
            edit->setFixedSize(Size::tileDesk, Size::tileDesk);
            edit->setToolTip(AirStrings::text(Text::PhotoEdit));
            edit->setAccessibleName(AirStrings::text(Text::PhotoEdit) + QLatin1Char(' ') + info.fileName());
            rowLayout->addWidget(edit, 0, Qt::AlignVCenter);
            connect(edit, &QAbstractButton::clicked, this, [this, i] { editLine(i); });
            line.edit = edit;
        }
        column->addWidget(row);
        lines.append(line);
        if (line.picture) {
            showPicture(i);
        }
    }
    if (shown < paths.size()) {
        more = new QLabel(this);
        more->setObjectName(QStringLiteral("filesMore"));
        more->setTextFormat(Qt::PlainText);
        more->setText(AirStrings::text(Text::FilesSendMore, paths.size() - shown));
        column->addWidget(more);
    }
    sayFiles();

    connect(&AirStyle::instance(), &AirStyle::changed, this, &OutgoingFileList::restyle);
    restyle();
}

void OutgoingFileList::showPicture(int index)
{
    const Line& line = lines.at(index);
    if (!line.picture) {
        return;
    }
    const QString path = files.at(index);
    // A photo is read at twice the size of its square at least, so it stays sharp on any screen.
    const int side = qRound(Size::tileDesk * qMax<qreal>(2.0, devicePixelRatioF()));
    auto* const loading = new QFutureWatcher<QImage>(this);
    Preview* const picture = line.picture;
    QLabel* const glyph = line.glyph;
    connect(loading, &QFutureWatcher<QImage>::finished, this, [loading, picture, glyph] {
        const QImage image = loading->result();
        loading->deleteLater();
        if (image.isNull()) {
            // Not a picture after all: the glyph of a file stands in its place.
            picture->hide();
            glyph->show();
            return;
        }
        glyph->hide();
        picture->show();
        picture->setPicture(image);
    });
    // KHANDAQ (0.2.91): on the threads of the files of the user, off the global pool.
    loading->setFuture(
        QtConcurrent::run(&Air::fileReads(), [path, side]() { return squarePicture(path, side); }));
}

void OutgoingFileList::sayFiles()
{
    const QLocale locale = Translator::locale();
    QStringList said;
    for (const QString& path : files) {
        const QFileInfo info(path);
        const QString sizeText =
            info.isFile() ? AirStrings::byteSizeText(info.size(), locale) : QString();
        said.append(sizeText.isEmpty()
                        ? info.fileName()
                        : AirStrings::text(Text::FileNameAndSize).arg(info.fileName(), sizeText));
    }
    spoken = said.join(QLatin1Char('\n'));
    setAccessibleName(spoken);
}

QStringList OutgoingFileList::paths() const
{
    return files;
}

QVector<QWidget*> OutgoingFileList::editControls() const
{
    QVector<QWidget*> controls;
    for (const Line& line : lines) {
        if (line.edit) {
            controls.append(line.edit);
        }
    }
    return controls;
}

void OutgoingFileList::editLine(int index)
{
    if (!edits || index < 0 || index >= lines.size() || !lines.at(index).edit) {
        return;
    }
    const QPointer<OutgoingFileList> self(this);
    edits->chooseEdit(lines.at(index).edit, files.at(index), [self, index](const QString& now) {
        OutgoingFileList* const list = self.data();
        if (!list || index >= list->lines.size()) {
            return;
        }
        list->files[index] = now;
        const Line& line = list->lines.at(index);
        const QFileInfo info(now);
        line.name->setText(info.fileName());
        line.size->setText(info.isFile() ? AirStrings::byteSizeText(info.size(), Translator::locale())
                                         : QString());
        line.edit->setAccessibleName(AirStrings::text(Text::PhotoEdit) + QLatin1Char(' ') + info.fileName());
        list->showPicture(index);
        list->sayFiles();
        emit list->changed();
    });
}

OutgoingFileList::~OutgoingFileList()
{
    waitForPictureReads(*this);
}

QString OutgoingFileList::spokenText() const
{
    return spoken;
}

void OutgoingFileList::restyle()
{
    const QPixmap glyph = air().icon(QStringLiteral("file"), air().color(Color::Ink2), Size::icon,
                                     devicePixelRatioF());
    for (const Line& line : lines) {
        line.glyph->setPixmap(glyph);
        line.size->setFont(air().font(TextRole::Caption));
        AirPaint::textColor(line.size, air().color(Color::Ink3));
    }
    if (more) {
        more->setFont(air().font(TextRole::Caption));
        AirPaint::textColor(more, air().color(Color::Ink3));
    }
}

// ---- OutgoingAlbum ----

constexpr int OutgoingAlbum::tileSide;
constexpr int OutgoingAlbum::tileGap;

namespace {
/**
 * KHANDAQ (30.11.2026): a photo, or the first picture of a video, at path as a square of side
 * pixels cut from its middle; null when it is not to be read. Off the main thread.
 */
QImage squareOfMedia(const QString& path, int side)
{
    if (!videoFormat(path)) {
        return squarePicture(path, side);
    }
    if (!AirVideoFrame::canRead()) {
        return QImage();
    }
    const QImage first = AirVideoFrame::firstPicture(path, QSize(4 * side, 4 * side)).image;
    if (first.isNull()) {
        return QImage();
    }
    const QImage scaled =
        first.scaled(side, side, Qt::KeepAspectRatioByExpanding, Qt::SmoothTransformation);
    return scaled.copy((scaled.width() - side) / 2, (scaled.height() - side) / 2, side, side);
}
} // namespace

QImage FileEntryParts::mediaSquare(const QString& path, int side)
{
    return squareOfMedia(path, side);
}

namespace {

/**
 * KHANDAQ (30.11.2026): the control that removes a square of the album before it goes: a white
 * cross on a dark disc in its corner, the same in both themes, as the mark of a video. KHANDAQ
 * (parity MED-02, 10.12.2026): with the pencil, Edit photo in the other corner.
 */
class CornerMark final : public QAbstractButton
{
public:
    static constexpr int side = 20;

    CornerMark(QWidget* parent, const QString& glyph_)
        : QAbstractButton(parent)
        , glyph{glyph_}
    {
        setCursor(Qt::PointingHandCursor);
        setFixedSize(side, side);
        setFocusPolicy(Qt::TabFocus);
    }

protected:
    void paintEvent(QPaintEvent* event) override
    {
        std::ignore = event;
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(QColor(0, 0, 0, underMouse() ? 0xcc : 0x99));
        painter.drawEllipse(QRectF(rect()).adjusted(1, 1, -1, -1));
        const int glyphSide = 12;
        const QPixmap mark = air().icon(glyph, Qt::white, glyphSide, devicePixelRatioF());
        painter.drawPixmap(
            QRect((width() - glyphSide) / 2, (height() - glyphSide) / 2, glyphSide, glyphSide), mark);
        if (hasFocus()) {
            AirPaint::focusRing(painter, QRectF(rect()).adjusted(1, 1, -1, -1), side / 2.0);
        }
    }

private:
    QString glyph;
};
} // namespace

bool OutgoingAlbum::takes(const QStringList& paths)
{
    if (paths.size() < Air::Album::minCount) {
        return false;
    }
    for (const QString& path : paths) {
        if (!Air::Album::isMedia(QFileInfo(path).fileName())) {
            return false;
        }
    }
    return true;
}

OutgoingAlbum::OutgoingAlbum(const QStringList& paths_, QWidget* parent, AirPhotoEdits* edits_)
    : QWidget(parent)
    , edits{edits_}
{
    setAttribute(Qt::WA_TranslucentBackground, true);
    auto* const column = new QVBoxLayout(this);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s8);

    // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): how many are chosen, of the most an album
    // takes.
    counter = new QLabel(this);
    counter->setTextFormat(Qt::PlainText);
    column->addWidget(counter);

    strip = new QWidget(this);
    strip->installEventFilter(this);
    column->addWidget(strip);
    for (const QString& path : paths_) {
        tiles.append(makeTile(path));
    }

    groupRow = new QWidget(this);
    auto* const row = new QHBoxLayout(groupRow);
    row->setContentsMargins(0, 0, 0, 0);
    row->setSpacing(Space::s10);
    groupLabel = new QLabel(AirStrings::text(Text::AlbumGroup), groupRow);
    groupLabel->setTextFormat(Qt::PlainText);
    group = new AirSwitch(groupRow);
    group->setChecked(true);
    group->setAccessibleName(groupLabel->text());
    groupLabel->setBuddy(group);
    row->addWidget(groupLabel, 1, Qt::AlignVCenter);
    row->addWidget(group, 0, Qt::AlignVCenter);
    column->addWidget(groupRow);
    connect(group, &QAbstractButton::toggled, this, &OutgoingAlbum::refresh);

    tooMany = new QLabel(AirStrings::text(Text::AlbumTooMany), this);
    tooMany->setTextFormat(Qt::PlainText);
    tooMany->setWordWrap(true);
    column->addWidget(tooMany);

    field = new QLineEdit(this);
    field->setPlaceholderText(AirStrings::text(Text::AlbumCaptionHint));
    field->setAccessibleName(AirStrings::text(Text::AlbumCaptionHint));
    field->setFixedHeight(Size::field);
    column->addWidget(field);
    connect(field, &QLineEdit::textChanged, this, &OutgoingAlbum::refresh);

    tooLong = new QLabel(AirStrings::text(Text::AlbumCaptionTooLong), this);
    tooLong->setTextFormat(Qt::PlainText);
    tooLong->setWordWrap(true);
    column->addWidget(tooLong);

    summary = new QLabel(this);
    summary->setTextFormat(Qt::PlainText);
    summary->setWordWrap(true);
    column->addWidget(summary);

    connect(&AirStyle::instance(), &AirStyle::changed, this, &OutgoingAlbum::restyle);
    restyle();
    placeTiles();
    refresh();
}

OutgoingAlbum::~OutgoingAlbum()
{
    waitForPictureReads(*this);
}

OutgoingAlbum::Tile OutgoingAlbum::makeTile(const QString& path)
{
    Tile tile;
    tile.path = path;
    tile.box = new QWidget(strip);
    tile.box->setFixedSize(tileSide, tileSide);
    tile.box->setCursor(Qt::OpenHandCursor);
    tile.box->installEventFilter(this);
    tile.picture = new Preview(tile.box);
    tile.picture->setGeometry(0, 0, tileSide, tileSide);
    // The square is dragged by its box; nothing opens from here.
    tile.picture->setAttribute(Qt::WA_TransparentForMouseEvents, true);
    tile.picture->setCell(true);
    tile.picture->setPlayMark(videoFormat(path));
    auto* const remove = new CornerMark(tile.box, QStringLiteral("x"));
    remove->setToolTip(AirStrings::text(Text::AlbumRemoveItem));
    tile.remove = remove;
    QWidget* const box = tile.box;
    // KHANDAQ (parity MED-02, 10.12.2026): a photo is cropped and turned, drawn and written on (11.12.2026) before it
    // goes, as on the phones.
    if (edits && !videoFormat(path) && AirPhotoEdits::takes(path)) {
        auto* const edit = new CornerMark(tile.box, QStringLiteral("edit"));
        edit->setObjectName(QStringLiteral("albumPhotoEdit"));
        edit->setToolTip(AirStrings::text(Text::PhotoEdit));
        tile.edit = edit;
        connect(edit, &QAbstractButton::clicked, this, [this, box] {
            for (int i = 0; i < tiles.size(); ++i) {
                if (tiles.at(i).box == box) {
                    editItem(i);
                    return;
                }
            }
        });
    }
    nameTile(tile);
    connect(remove, &QAbstractButton::clicked, this, [this, box] {
        for (int i = 0; i < tiles.size(); ++i) {
            if (tiles.at(i).box == box) {
                removeItem(i);
                return;
            }
        }
    });

    showSquare(tile);
    tile.box->show();
    return tile;
}

void OutgoingAlbum::showSquare(const Tile& tile)
{
    auto* const loading = new QFutureWatcher<QImage>(this);
    const QPointer<Preview> picture(tile.picture);
    connect(loading, &QFutureWatcher<QImage>::finished, this, [loading, picture] {
        const QImage image = loading->result();
        loading->deleteLater();
        // The square may have been removed meanwhile.
        if (Preview* const shown = picture.data()) {
            shown->setPicture(image);
        }
    });
    const int side = qRound(tileSide * qMax<qreal>(2.0, devicePixelRatioF()));
    const QString path = tile.path;
    loading->setFuture(
        QtConcurrent::run(&Air::fileReads(), [path, side]() { return squareOfMedia(path, side); }));
}

void OutgoingAlbum::nameTile(const Tile& tile)
{
    const QString name = QFileInfo(tile.path).fileName();
    // KHANDAQ (names, 01.12.2026): as text: the name of a file kept from another may look like
    // markup (NAMES.md §6.1).
    tile.box->setToolTip(Qt::convertFromPlainText(
        name + QLatin1Char('\n') + AirStrings::text(Text::AlbumMoveItem), Qt::WhiteSpaceNormal));
    tile.remove->setAccessibleName(AirStrings::text(Text::AlbumRemoveItem) + QLatin1Char(' ') + name);
    if (tile.edit) {
        tile.edit->setAccessibleName(AirStrings::text(Text::PhotoEdit) + QLatin1Char(' ') + name);
    }
}

QVector<QWidget*> OutgoingAlbum::editControls() const
{
    QVector<QWidget*> controls;
    for (const Tile& tile : tiles) {
        if (tile.edit) {
            controls.append(tile.edit);
        }
    }
    return controls;
}

void OutgoingAlbum::editItem(int index)
{
    if (!edits || index < 0 || index >= tiles.size() || !tiles.at(index).edit) {
        return;
    }
    const QPointer<OutgoingAlbum> self(this);
    QWidget* const box = tiles.at(index).box;
    edits->chooseEdit(tiles.at(index).edit, tiles.at(index).path, [self, box](const QString& now) {
        OutgoingAlbum* const album = self.data();
        if (!album) {
            return;
        }
        // The square may have moved meanwhile, or gone.
        for (Tile& tile : album->tiles) {
            if (tile.box == box) {
                tile.path = now;
                album->nameTile(tile);
                album->showSquare(tile);
                album->refresh();
                return;
            }
        }
    });
}

QStringList OutgoingAlbum::paths() const
{
    QStringList list;
    for (const Tile& tile : tiles) {
        list.append(tile.path);
    }
    return list;
}

QString OutgoingAlbum::caption() const
{
    return field->text().trimmed();
}

bool OutgoingAlbum::asAlbum() const
{
    return group->isChecked() && tiles.size() >= Air::Album::minCount
           && tiles.size() <= Air::Album::maxCount;
}

bool OutgoingAlbum::sendable() const
{
    return !tiles.isEmpty() && Air::Album::captionFits(caption());
}

QString OutgoingAlbum::summaryText() const
{
    if (!asAlbum()) {
        return QString();
    }
    int videos = 0;
    qint64 bytes = 0;
    for (const Tile& tile : tiles) {
        if (videoFormat(tile.path)) {
            ++videos;
        }
        const QFileInfo info(tile.path);
        bytes += info.isFile() ? info.size() : 0;
    }
    return AirStrings::text(Text::AlbumAndSize)
        .arg(AirStrings::albumText(static_cast<int>(tiles.size()), videos),
             AirStrings::byteSizeText(bytes, Translator::locale()));
}

QString OutgoingAlbum::counterText() const
{
    return AirStrings::text(Text::AlbumChosen)
        .arg(AirStrings::appNumber(static_cast<int>(tiles.size())),
             AirStrings::appNumber(Air::Album::maxCount));
}

QString OutgoingAlbum::spokenText() const
{
    QStringList said{counterText()};
    const QString what = summaryText();
    if (!what.isEmpty()) {
        said.append(what);
    }
    for (const Tile& tile : tiles) {
        said.append(QFileInfo(tile.path).fileName());
    }
    return said.join(QLatin1Char('\n'));
}

void OutgoingAlbum::moveItem(int from, int to)
{
    if (from < 0 || from >= tiles.size() || to < 0 || to >= tiles.size()) {
        return;
    }
    if (from != to) {
        tiles.move(from, to);
    }
    placeTiles();
    refresh();
}

void OutgoingAlbum::removeItem(int index)
{
    if (index < 0 || index >= tiles.size()) {
        return;
    }
    // Later: the control that asked is the square's own.
    QWidget* const box = tiles.at(index).box;
    box->hide();
    box->deleteLater();
    tiles.remove(index);
    pressed = -1;
    dragging = false;
    if (tiles.isEmpty()) {
        emit emptied();
        return;
    }
    placeTiles();
    refresh();
}

void OutgoingAlbum::setGrouped(bool grouped)
{
    group->setChecked(grouped);
}

void OutgoingAlbum::setCaption(const QString& words)
{
    field->setText(words);
}

int OutgoingAlbum::columns() const
{
    // Before the dialog lays it out, as wide as the card leaves it.
    const int width = strip->width() > 0 ? strip->width() : Size::dialog - 2 * Space::s20;
    return qMax(1, (width + tileGap) / (tileSide + tileGap));
}

QPoint OutgoingAlbum::cellAt(int index) const
{
    const int across = columns();
    const int x = (index % across) * (tileSide + tileGap);
    const int y = (index / across) * (tileSide + tileGap);
    // From the start edge, as the language reads.
    return QPoint(layoutDirection() == Qt::RightToLeft ? strip->width() - tileSide - x : x, y);
}

void OutgoingAlbum::placeTiles()
{
    for (int i = 0; i < tiles.size(); ++i) {
        if (!(dragging && i == pressed)) {
            tiles.at(i).box->move(cellAt(i));
        }
        QAbstractButton* const remove = tiles.at(i).remove;
        const int inset = 2;
        remove->move(layoutDirection() == Qt::RightToLeft ? inset
                                                          : tileSide - inset - remove->width(),
                     inset);
        // KHANDAQ (parity MED-02): Edit photo in the other top corner.
        if (QAbstractButton* const edit = tiles.at(i).edit) {
            edit->move(layoutDirection() == Qt::RightToLeft ? tileSide - inset - edit->width() : inset, inset);
        }
    }
    const int across = columns();
    const int rows = (static_cast<int>(tiles.size()) + across - 1) / across;
    const int height = rows > 0 ? rows * (tileSide + tileGap) - tileGap : 0;
    if (strip->minimumHeight() != height || strip->maximumHeight() != height) {
        strip->setFixedHeight(height);
        emit changed();
    }
}

bool OutgoingAlbum::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == strip) {
        if (event->type() == QEvent::Resize || event->type() == QEvent::LayoutDirectionChange) {
            placeTiles();
        }
        return QWidget::eventFilter(watched, event);
    }
    int index = -1;
    for (int i = 0; i < tiles.size(); ++i) {
        if (tiles.at(i).box == watched) {
            index = i;
            break;
        }
    }
    if (index < 0) {
        return QWidget::eventFilter(watched, event);
    }
    QWidget* const box = tiles.at(index).box;
    switch (event->type()) {
    case QEvent::MouseButtonPress: {
        auto* const mouse = static_cast<QMouseEvent*>(event);
        if (mouse->button() != Qt::LeftButton) {
            break;
        }
        pressed = index;
        pressedAt = mouse->globalPos();
        pressedOrigin = box->pos();
        dragging = false;
        return true;
    }
    case QEvent::MouseMove: {
        auto* const mouse = static_cast<QMouseEvent*>(event);
        if (pressed != index || !(mouse->buttons() & Qt::LeftButton)) {
            break;
        }
        const QPoint moved = mouse->globalPos() - pressedAt;
        if (!dragging && moved.manhattanLength() >= QApplication::startDragDistance()) {
            dragging = true;
            box->raise();
            box->setCursor(Qt::ClosedHandCursor);
        }
        if (dragging) {
            const QPoint to = pressedOrigin + moved;
            box->move(qBound(0, to.x(), qMax(0, strip->width() - tileSide)),
                      qBound(0, to.y(), qMax(0, strip->height() - tileSide)));
        }
        return true;
    }
    case QEvent::MouseButtonRelease: {
        if (pressed != index) {
            break;
        }
        const bool wasDragging = dragging;
        pressed = -1;
        dragging = false;
        box->setCursor(Qt::OpenHandCursor);
        if (wasDragging) {
            // The place whose middle is nearest the middle of the square where it was let go.
            const QPoint middle = box->geometry().center();
            int nearest = index;
            int best = -1;
            for (int i = 0; i < tiles.size(); ++i) {
                const QPoint cell = cellAt(i) + QPoint(tileSide / 2, tileSide / 2);
                const int distance = (cell - middle).manhattanLength();
                if (best < 0 || distance < best) {
                    best = distance;
                    nearest = i;
                }
            }
            moveItem(index, nearest);
        }
        return true;
    }
    default:
        break;
    }
    return QWidget::eventFilter(watched, event);
}

void OutgoingAlbum::refresh()
{
    const int count = static_cast<int>(tiles.size());
    const bool fits = count >= Air::Album::minCount && count <= Air::Album::maxCount;
    groupRow->setVisible(count >= Air::Album::minCount);
    // More than 20 go one by one: the switch is off and says why; at 20 it is on again, as each
    // time the dialog opens.
    if (!fits && group->isChecked()) {
        const QSignalBlocker quiet(group);
        group->setChecked(false);
        groupHeldOff = true;
    } else if (fits && groupHeldOff) {
        const QSignalBlocker quiet(group);
        group->setChecked(true);
        groupHeldOff = false;
    }
    group->setEnabled(fits);
    counter->setText(counterText());
    tooMany->setVisible(count > Air::Album::maxCount);
    tooLong->setVisible(!Air::Album::captionFits(caption()));
    const QString what = summaryText();
    summary->setText(what);
    summary->setVisible(!what.isEmpty());
    setAccessibleName(spokenText());
    emit changed();
}

void OutgoingAlbum::restyle()
{
    groupLabel->setFont(air().font(TextRole::Body));
    AirPaint::textColor(groupLabel, air().color(Color::Ink));
    for (QLabel* const note : {counter, tooMany, summary}) {
        note->setFont(air().font(TextRole::Caption));
        AirPaint::textColor(note, air().color(Color::Ink2));
    }
    tooLong->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(tooLong, air().color(Color::Danger));
    field->setFont(air().font(TextRole::Body));
    const QColor ink = air().color(Color::Ink);
    const QColor selected = air().color(Color::Selected);
    QPalette palette = field->palette();
    palette.setColor(QPalette::PlaceholderText, air().color(Color::Ink3));
    field->setPalette(palette);
    // A window's legacy style sheet frames and paints every QLineEdit; the field's own wins.
    field->setStyleSheet(QStringLiteral("QLineEdit { background: %1; border: 1px solid %2;"
                                        " border-radius: %3px; padding: 0 %4px; color: %5;"
                                        " selection-background-color: %6; selection-color: %5; }")
                             .arg(air().color(Color::Sunken).name(QColor::HexArgb),
                                  air().color(Color::Line).name(QColor::HexArgb))
                             .arg(Radius::field)
                             .arg(Space::s10)
                             .arg(ink.name(QColor::HexArgb), selected.name(QColor::HexArgb)));
    update();
}
