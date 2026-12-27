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

#include "airattachmentspanel.h"

#include "src/chatlog/airbubble.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/model/ichatlog.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QBoxLayout>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QKeyEvent>
#include <QLabel>
#include <QMenu>
#include <QPainter>
#include <QPainterPath>
#include <QPointer>
#include <QScrollArea>
#include <QScrollBar>
#include <QStyle>
#include <QTextDocument>
#include <QTimeZone>
#include <QUrl>
#include <QtConcurrent/QtConcurrentRun>
#include <QtMath>

#include <algorithm>
#include <utility>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Gallery = Air::ChatGallery;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace {

using Entry = AirAttachmentsPanel::Entry;
using Look = AirAttachmentsPanel::Look;

const AirStyle& air()
{
    return AirStyle::instance();
}

/** The tabs in their order (docs/CHAT-GALLERY.md section 3). */
constexpr Gallery::Tab tabsInOrder[] = {Gallery::Tab::Media, Gallery::Tab::Files,
                                       Gallery::Tab::Voice};
constexpr int tabCount = 3;

int indexOfTab(Gallery::Tab tab)
{
    for (int index = 0; index < tabCount; ++index) {
        if (tabsInOrder[index] == tab) {
            return index;
        }
    }
    return 0;
}

/** The side, in points, a picture is read at before its tile has a size: the big tile's. */
constexpr int pictureSide = 224;
/** How many files one read off the main thread takes, so that the first come soon. */
constexpr int probesAtOnce = 24;
/** The longest wait planned for the next end; a later one is planned again then. */
constexpr qint64 longestEndWaitMs = 24LL * 60 * 60 * 1000;
/** The line of the progress of a file that comes. */
constexpr qreal ringWidth = 2.5;
/** The most the disc of a mark takes in a tile. */
constexpr qreal markDisc = 44;

/** The reader a test gave (setPictureReader); empty for the log's own. */
AirAttachmentsPanel::PictureReader& givenReader()
{
    static AirAttachmentsPanel::PictureReader reader;
    return reader;
}

/** A picture as the log makes the square of an album about to go, and the length of a video. */
AirAttachmentsPanel::Picture logPicture(const QString& path, Gallery::Kind kind, int side)
{
    AirAttachmentsPanel::Picture picture;
    picture.image = FileEntryParts::mediaSquare(path, side);
    if (kind == Gallery::Kind::Video || kind == Gallery::Kind::Circle) {
        picture.lengthMs = Air::videoLengthMs(path);
    }
    return picture;
}

/** The line under an item: its parts with a middle dot between them, the empty ones left out. */
QString joinedMeta(const QStringList& parts)
{
    QStringList kept;
    for (const QString& part : parts) {
        if (!part.isEmpty()) {
            kept.append(part);
        }
    }
    return kept.join(QStringLiteral(" \u00b7 "));
}

/** What a screen reader says of parts, one after another, the empty ones left out. */
QString spokenOf(const QStringList& parts)
{
    QString spoken;
    for (const QString& part : parts) {
        if (part.isEmpty()) {
            continue;
        }
        spoken = spoken.isEmpty() ? part
                                  : AirStrings::text(Text::FileNameAndSize).arg(spoken, part);
    }
    return spoken;
}

/**
 * The kind of a file as the head of its entry writes it before its size on the phones (Android
 * AirFileEntry.kindLabel): its ending in capitals, one to five Latin letters and digits after the
 * last dot with something before it; empty for any other name, which says its size alone.
 */
QString kindLabelOf(const QString& name)
{
    const int dot = name.lastIndexOf(QLatin1Char('.'));
    const int length = name.size() - dot - 1;
    if (dot < 1 || length < 1 || length > 5) {
        return QString();
    }
    for (int index = dot + 1; index < name.size(); ++index) {
        const ushort code = name.at(index).unicode();
        const bool latin = (code >= 'a' && code <= 'z') || (code >= 'A' && code <= 'Z')
                           || (code >= '0' && code <= '9');
        if (!latin) {
            return QString();
        }
    }
    return name.mid(dot + 1).toUpper();
}

/** The name of a file as its entry shows and says it (docs/NAMES.md section 8). */
QString shownName(const Air::Attachment& file)
{
    const QString shown = Names::shownFileName(file.name);
    return shown.isEmpty() ? AirStrings::text(Text::FileWithoutName) : shown;
}

/** The day an item stands under, as its mark says it. */
QString dayWords(const QDate& day)
{
    return AirStrings::dayMarkText(day, QDate::currentDate(), Translator::locale());
}

/**
 * KHANDAQ (parity MSG-31): the time as a bubble writes it, on the system's clock. KHANDAQ (GRP-24):
 * of a file of a member, when it says it was sent.
 */
QString timeWords(const Air::Attachment& file)
{
    const qint64 shownMs = file.shownMs > 0 ? file.shownMs : file.timeMs;
    return AirStrings::messageTimeText(QDateTime::fromMSecsSinceEpoch(shownMs).time(),
                                       Translator::locale());
}

/** In a group, the member who sent a file of theirs, as its entry named them; empty for none. */
QString memberOf(const Entry& entry)
{
    const QString name = Names::sanitizeDisplayText(entry.file.authorName);
    return entry.group && !entry.file.ours && !name.isEmpty() ? Names::isolate(name) : QString();
}

/** The album of a file, by its author: empty for none; index takes its place in it. */
QByteArray albumKeyOf(const Air::Attachment& file, int* index)
{
    Air::Album::Tag tag;
    if (!Air::Album::readTag(file.fileId, Air::Album::Where::File, &tag)) {
        return QByteArray();
    }
    if (index) {
        *index = tag.index;
    }
    return tag.albumId + file.author.toUtf8();
}

/** Of an item that is here by its state: its file is known to be gone from where it was kept. */
bool goneWith(const Entry& entry, const Look& look)
{
    return entry.standing.state == Gallery::State::Here
           && (entry.file.path.isEmpty() || (look.path == entry.file.path && !look.onDisk));
}

/** An item whose bytes are on this computer, as far as is known. */
bool hereOf(const Entry& entry, const Look& look)
{
    return entry.standing.state == Gallery::State::Here && !goneWith(entry, look);
}

/** The share of the bytes of a file that came, 0 to 1; -1 when its size is not known. */
qreal shareOf(const Air::Attachment& file)
{
    if (file.size <= 0) {
        return -1;
    }
    return qBound<qreal>(0, static_cast<qreal>(file.moved) / static_cast<qreal>(file.size), 1);
}

/** What the entry of an item that is not here says of its state; empty for one that is here. */
QString stateWords(const Entry& entry, const Look& look)
{
    if (goneWith(entry, look)) {
        return AirStrings::text(Text::AttachmentsGone);
    }
    switch (entry.standing.state) {
    case Gallery::State::Here:
        return QString();
    case Gallery::State::Waiting:
        return AirStrings::text(Text::AttachmentsNotDownloaded);
    case Gallery::State::Preparing:
    case Gallery::State::Coming:
        if (entry.file.transfer == Air::ChatGallery::Transfer::WaitsConnection) {
            return AirStrings::text(Text::FileWaitsConnection);
        }
        return AirStrings::text(Text::FileLeft)
            .arg(AirStrings::byteSizeText(std::max<qint64>(0, entry.file.size - entry.file.moved),
                                          Translator::locale()));
    case Gallery::State::Stopped:
        return AirStrings::text(Text::FileDownloadStopped);
    case Gallery::State::Unshown:
        return AirStrings::text(Text::FileWaitsTap);
    }
    return QString();
}

/** Whether the mark of a state is the progress of the bytes. */
bool showsProgress(Gallery::State state)
{
    return state == Gallery::State::Coming || state == Gallery::State::Preparing;
}

/** The glyph of the mark of a state: Download and Download again as the entries mark them. */
QString markGlyph(Gallery::State state)
{
    switch (state) {
    case Gallery::State::Waiting:
    case Gallery::State::Stopped:
        return QStringLiteral("chevron-down");
    case Gallery::State::Unshown:
        return QStringLiteral("eye");
    case Gallery::State::Here:
    case Gallery::State::Preparing:
    case Gallery::State::Coming:
        break;
    }
    return QString();
}

/**
 * The mark of an item in area: the progress of its bytes as a ring, or glyph; on a disc of the
 * colour disc where it is valid, in the colour ink.
 */
void paintMark(QPainter& painter, const QRectF& area, const Entry& entry, const QString& glyph,
               const QColor& disc, const QColor& ink, qreal pixelRatio)
{
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing);
    if (disc.isValid()) {
        painter.setPen(Qt::NoPen);
        painter.setBrush(disc);
        painter.drawEllipse(area);
    }
    if (showsProgress(entry.standing.state)) {
        const qreal inset = disc.isValid() ? area.width() / 5 : ringWidth / 2;
        const QRectF ring = area.adjusted(inset, inset, -inset, -inset);
        QColor track = ink;
        track.setAlpha(0x55);
        painter.setBrush(Qt::NoBrush);
        painter.setPen(QPen(track, ringWidth));
        painter.drawEllipse(ring);
        const qreal share = shareOf(entry.file);
        if (share > 0) {
            QPen arc(air().color(Color::Accent), ringWidth);
            arc.setCapStyle(Qt::RoundCap);
            painter.setPen(arc);
            painter.drawArc(ring, 90 * 16, -qRound(share * 360 * 16));
        }
    } else if (!glyph.isEmpty()) {
        const int side = std::min(static_cast<int>(Size::icon), qFloor(area.height() * 0.6));
        const QRect place(qRound(area.center().x() - side / 2.0),
                          qRound(area.center().y() - side / 2.0), side, side);
        painter.drawPixmap(place, air().icon(glyph, ink, side, pixelRatio));
    }
    painter.restore();
}

/** The part of a picture of size source that fills target, cut to its middle. */
QRectF middleOf(const QSize& source, const QSizeF& target)
{
    if (source.isEmpty() || target.isEmpty()) {
        return QRectF(QPointF(0, 0), QSizeF(source));
    }
    const qreal scale =
        std::max(target.width() / source.width(), target.height() / source.height());
    const QSizeF cut(target.width() / scale, target.height() / scale);
    return QRectF(QPointF((source.width() - cut.width()) / 2, (source.height() - cut.height()) / 2),
                  cut);
}

/**
 * The length of a video in a plate at the bottom end corner of its tile, after the play glyph;
 * the glyph alone where the length does not fit, which the screen reader says then.
 */
void paintLength(QPainter& painter, const QRectF& tile, const QString& length,
                 Qt::LayoutDirection direction)
{
    const QFont font = air().font(TextRole::Caption);
    const qreal height = air().lineHeight(TextRole::Caption) + 2 * Space::s2;
    const qreal glyph = height / 2;
    const qreal words = length.isEmpty() ? 0 : QFontMetricsF(font).horizontalAdvance(length);
    const qreal inset = Space::s6;
    bool withWords = words > 0;
    qreal width = 2 * Space::s6 + glyph + (withWords ? Space::s4 + words : 0);
    if (width > tile.width() - 2 * inset) {
        withWords = false;
        width = 2 * Space::s6 + glyph;
    }
    if (width > tile.width() - 2 * inset || height > tile.height() - 2 * inset) {
        return;
    }
    const bool rightToLeft = direction == Qt::RightToLeft;
    const QRectF plate(rightToLeft ? tile.left() + inset : tile.right() - inset - width,
                       tile.bottom() - inset - height, width, height);
    painter.save();
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    painter.setBrush(air().color(Color::MediaShade));
    painter.drawRoundedRect(plate, height / 2, height / 2);
    // The play glyph points the way a video goes, in either direction of the language.
    const qreal glyphLeft =
        rightToLeft ? plate.right() - Space::s6 - glyph : plate.left() + Space::s6;
    const QRectF glyphBox(glyphLeft, plate.center().y() - glyph / 2, glyph, glyph);
    QPainterPath triangle;
    triangle.moveTo(glyphBox.left(), glyphBox.top());
    triangle.lineTo(glyphBox.left(), glyphBox.bottom());
    triangle.lineTo(glyphBox.right(), glyphBox.center().y());
    triangle.closeSubpath();
    painter.setBrush(air().color(Color::FixedWhite));
    painter.drawPath(triangle);
    if (withWords) {
        const qreal before = Space::s6 + glyph + Space::s4;
        const QRectF wordsBox = rightToLeft ? plate.adjusted(Space::s6, 0, -before, 0)
                                            : plate.adjusted(before, 0, -Space::s6, 0);
        painter.setFont(font);
        painter.setPen(air().color(Color::FixedWhite));
        painter.drawText(wordsBox, Qt::AlignCenter | Qt::TextSingleLine, length);
    }
    painter.restore();
}

/** Opens the folder that holds path, as the entry of the file in the transcript does. */
void showInFolder(const QString& path)
{
    QDesktopServices::openUrl(QUrl::fromLocalFile(QFileInfo(path).dir().path()));
}

/** The folder button of a row: "Show in folder", said with the name of the file. */
AirButton* folderButton(QWidget* parent)
{
    auto* const button = new AirButton(AirButton::Kind::Quiet, parent);
    button->setObjectName(QStringLiteral("attachmentFolder"));
    button->setText(AirStrings::text(Text::FileShowInFolder));
    return button;
}

/** A day's mark in the font and ink of the theme. */
void styleDay(QLabel* label)
{
    label->setFont(air().font(TextRole::Label));
    AirPaint::textColor(label, air().color(Color::Ink2));
}

/** One line of words, cut short in the middle when it is longer than its room. */
class TextLine : public QWidget
{
public:
    TextLine(TextRole role_, Color color_, bool ownWords_, QWidget* parent)
        : QWidget(parent)
        , role{role_}
        , color{color_}
        , ownWords{ownWords_}
    {
        setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
        AirPaint::followTheme(this);
    }

    void setText(const QString& text)
    {
        if (words == text) {
            return;
        }
        words = text;
        updateGeometry();
        update();
    }

    QString text() const
    {
        return words;
    }

    QSize sizeHint() const override
    {
        return QSize(QFontMetrics(air().font(role)).horizontalAdvance(words),
                     air().lineHeight(role));
    }

    QSize minimumSizeHint() const override
    {
        return QSize(0, air().lineHeight(role));
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setFont(air().font(role));
        painter.setPen(air().color(color));
        // A file name keeps its ending in view: "a long na...me.pdf".
        const QString shown = painter.fontMetrics().elidedText(words, Qt::ElideMiddle, width());
        const int flags = static_cast<int>(
            QStyle::visualAlignment(layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter));
        if (ownWords) {
            AirPaint::ownText(painter, rect(), flags, shown);
        } else {
            painter.drawText(rect(), flags, shown);
        }
    }

private:
    TextRole role;
    Color color;
    bool ownWords;
    QString words;
};

/** An item of the gallery, told what it shows and what was read of its file. */
class ItemView
{
public:
    virtual ~ItemView() = default;
    virtual void setEntry(const Entry& entry, const Look& look) = 0;
};

/**
 * KHANDAQ (MED-29, section 5): a photo or a video of Photos and videos: its picture cut to its
 * middle, and a video's length at the bottom end corner with the play glyph; an item that is not
 * here the plate of a picture before its bytes with the mark of its state. The corners of its
 * day's block it stands at are rounded. A click or Enter is its tap; its menu, Show in chat.
 */
class Tile : public QAbstractButton, public ItemView
{
public:
    explicit Tile(QWidget* parent)
        : QAbstractButton(parent)
    {
        setObjectName(QStringLiteral("attachmentTile"));
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setContextMenuPolicy(Qt::CustomContextMenu);
        setShortcut(QKeySequence());
        AirPaint::followTheme(this);
    }

    void setEntry(const Entry& entry_, const Look& look_) override
    {
        entry = entry_;
        look = look_;
        const bool here = hereOf(entry, look);
        length = here && look.lengthMs > 0 ? AirStrings::durationText(look.lengthMs / 1000)
                                           : QString();
        const bool video = entry.kind == Gallery::Kind::Video;
        const QString kind = AirStrings::text(video ? Text::NotifyVideo : Text::NotifyPhoto);
        setAccessibleName(spokenOf({kind, stateWords(entry, look), length, dayWords(entry.day),
                                    timeWords(entry.file),
                                    entry.preview ? AirStrings::text(Text::HistoryPreviewOnly)
                                                  : QString()}));
        update();
    }

    void setPlace(const Air::ChatGallery::Place& place_)
    {
        place = place_;
        update();
    }

    QSize sizeHint() const override
    {
        return QSize(Size::rowDesk, Size::rowDesk);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        const QRectF box(rect());
        const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
        // The start corners of the block stand at the right in a language written right to left.
        const qreal radius = Radius::sheet;
        const AirBubble::Corners corners = AirBubble::fitted(
            AirBubble::Corners((rightToLeft ? place.topEnd : place.topStart) ? radius : 0,
                               (rightToLeft ? place.topStart : place.topEnd) ? radius : 0,
                               (rightToLeft ? place.bottomStart : place.bottomEnd) ? radius : 0,
                               (rightToLeft ? place.bottomEnd : place.bottomStart) ? radius : 0),
            box.size());
        painter.save();
        painter.setClipPath(AirBubble::pathOf(box, corners));
        const bool here = hereOf(entry, look);
        const bool pictured = here && !look.picture.isNull();
        if (pictured) {
            painter.drawImage(box, look.picture, middleOf(look.picture.size(), box.size()));
        } else {
            painter.fillRect(box, air().color(Color::Sunken));
            // The plate of a picture before its bytes: the mark of its state, or that of its kind
            // while nothing else is said (a picture not read yet, or gone).
            QString glyph = markGlyph(entry.standing.state);
            if (glyph.isEmpty() && !showsProgress(entry.standing.state)) {
                glyph = entry.kind == Gallery::Kind::Video ? QStringLiteral("video")
                                                           : QStringLiteral("image");
            }
            const qreal side = std::min(std::min(box.width(), box.height()) / 2, markDisc);
            const QRectF disc(box.center() - QPointF(side / 2, side / 2), QSizeF(side, side));
            paintMark(painter, disc, entry, glyph, air().color(Color::MediaShade),
                      air().color(Color::FixedWhite), devicePixelRatioF());
        }
        if (here && entry.kind == Gallery::Kind::Video) {
            paintLength(painter, box, length, layoutDirection());
        }
        painter.restore();
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box.adjusted(1.5, 1.5, -1.5, -1.5), Radius::small);
        }
    }

private:
    Entry entry;
    Look look;
    QString length;
    Air::ChatGallery::Place place;
};

/**
 * KHANDAQ (MED-29, section 5): the tiles of a day, three to a row, AirAttachmentsPanel::tileGap
 * apart, at the places ChatGallery::placesOf gives them (the newest day the mosaic); mirrored in a
 * language written right to left.
 */
class TileBlock : public QWidget
{
public:
    explicit TileBlock(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("attachmentsBlock"));
        QSizePolicy policy(QSizePolicy::Expanding, QSizePolicy::Preferred);
        policy.setHeightForWidth(true);
        setSizePolicy(policy);
    }

    /** Stands tiles at places, one for each; a tile of another block comes into this one. */
    void setTiles(const QVector<Tile*>& tiles_, const QVector<Air::ChatGallery::Place>& places_)
    {
        tiles = tiles_;
        places = places_;
        for (int index = 0; index < tiles.size(); ++index) {
            Tile* const tile = tiles.at(index);
            if (tile->parentWidget() != this) {
                tile->setParent(this);
            }
            tile->setPlace(places.value(index));
            tile->show();
        }
        updateGeometry();
        placeTiles();
    }

    bool hasHeightForWidth() const override
    {
        return true;
    }

    int heightForWidth(int width) const override
    {
        int taken = 0;
        for (const Air::ChatGallery::Place& place : places) {
            taken = std::max(taken, place.row + (place.big ? 2 : 1));
        }
        if (taken == 0) {
            return 0;
        }
        return taken * cellOf(width) + (taken - 1) * AirAttachmentsPanel::tileGap;
    }

    QSize sizeHint() const override
    {
        return QSize(Size::listColumn, heightForWidth(Size::listColumn));
    }

protected:
    void resizeEvent(QResizeEvent* event) override
    {
        QWidget::resizeEvent(event);
        placeTiles();
    }

    void changeEvent(QEvent* event) override
    {
        QWidget::changeEvent(event);
        if (event->type() == QEvent::LayoutDirectionChange) {
            placeTiles();
        }
    }

private:
    static int cellOf(int width)
    {
        const int gaps = (Air::ChatGallery::tileColumns - 1) * AirAttachmentsPanel::tileGap;
        return std::max(1, (width - gaps) / Air::ChatGallery::tileColumns);
    }

    void placeTiles()
    {
        const int cell = cellOf(width());
        const int gap = AirAttachmentsPanel::tileGap;
        for (int index = 0; index < tiles.size() && index < places.size(); ++index) {
            const Air::ChatGallery::Place& place = places.at(index);
            const int high = place.big ? 2 : 1;
            const QRect logical(place.column * (cell + gap), place.row * (cell + gap),
                                place.span * cell + (place.span - 1) * gap,
                                high * cell + (high - 1) * gap);
            tiles.at(index)->setGeometry(QStyle::visualRect(layoutDirection(), rect(), logical));
        }
    }

    QVector<Tile*> tiles;
    QVector<Air::ChatGallery::Place> places;
};

/**
 * KHANDAQ (MED-29, section 5): a row of Files or of Voice messages. At its start the glyph of a
 * file, the round picture of a circle, or the mark of an item that is not here; its name, or
 * Voice message or Video message; under it the line of its kind, size, length, time and member,
 * and what keeps it from opening; "Show in folder" at its end edge while a file is here. A click
 * or Enter opens a file that is here and takes any other item to its message; its menu, Show in
 * chat.
 */
class ItemRow : public QAbstractButton, public ItemView
{
public:
    ItemRow(bool voiceRow, QWidget* parent)
        : QAbstractButton(parent)
        , voice{voiceRow}
    {
        setObjectName(voice ? QStringLiteral("attachmentVoice") : QStringLiteral("attachmentFile"));
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setAttribute(Qt::WA_Hover);
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setContextMenuPolicy(Qt::CustomContextMenu);
        // The name of a file may hold an "&": no shortcut is made of it.
        setShortcut(QKeySequence());
        folder = folderButton(this);
        connect(folder, &QAbstractButton::clicked, this, [this] { showInFolder(entry.file.path); });
        AirPaint::followTheme(this);
    }

    void setEntry(const Entry& entry_, const Look& look_) override
    {
        entry = entry_;
        look = look_;
        const bool here = hereOf(entry, look);
        const bool circle = entry.kind == Gallery::Kind::Circle;
        if (voice) {
            setObjectName(circle ? QStringLiteral("attachmentCircle")
                                 : QStringLiteral("attachmentVoice"));
        }
        const QString time = timeWords(entry.file);
        // A circle's length is in its tag, here or not; another's once its file is read.
        const qint64 tagged =
            circle ? Air::VideoMessage::kindOf(entry.file.name, entry.file.size, entry.file.fileId)
                         .durationMs
                   : -1;
        const qint64 lengthMs = tagged > 0 ? tagged : here ? look.lengthMs : -1;
        const QString length =
            lengthMs > 0 ? AirStrings::durationText(lengthMs / 1000) : QString();
        if (voice) {
            name = AirStrings::text(circle ? Text::VideoMessage : Text::VoiceNote);
            meta = joinedMeta({length, time, memberOf(entry)});
        } else {
            name = shownName(entry.file);
            meta = joinedMeta({kindLabelOf(name),
                               AirStrings::byteSizeText(entry.file.size, Translator::locale()),
                               time});
        }
        note = stateWords(entry, look);
        // A file that is here opens and shows in its folder; anything else goes to its message.
        folder->setVisible(!voice && here);
        folder->setAccessibleName(
            AirStrings::text(Text::AttachmentShowInFolder).arg(Names::isolate(name)));
        if (voice) {
            setAccessibleName(spokenOf(
                {name, note, length, dayWords(entry.day), time, memberOf(entry)}));
            setToolTip(QString());
        } else {
            setAccessibleName(spokenOf({Names::isolate(name), meta, dayWords(entry.day), note}));
            setToolTip(Qt::convertFromPlainText(name, Qt::WhiteSpaceNormal));
        }
        updateGeometry();
        placeFolder();
        update();
    }

    QSize sizeHint() const override
    {
        int height = 2 * Space::s8 + air().lineHeight(TextRole::Body) + Space::s2
                     + air().lineHeight(TextRole::Caption);
        if (!note.isEmpty()) {
            height += Space::s2 + air().lineHeight(TextRole::Caption);
        }
        if (voice) {
            height = std::max(height, 2 * Space::s8 + Size::control);
        }
        return QSize(Size::listColumn, std::max(height, Size::rowDesk));
    }

    QSize minimumSizeHint() const override
    {
        return QSize(0, sizeHint().height());
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setRenderHint(QPainter::SmoothPixmapTransform);
        const QRectF box = QRectF(rect()).adjusted(0.5, 0.5, -0.5, -0.5);
        if (underMouse()) {
            AirPaint::box(painter, box, Radius::control, air().color(Color::Sunken), QColor());
        }
        const Qt::LayoutDirection direction = layoutDirection();
        const QRect inner = rect().adjusted(Space::s8, Space::s8, -Space::s8, -Space::s8);
        // At the start edge: a voice message's disc beside its words, a file's glyph level with
        // its name.
        const int lead = voice ? Size::control : Size::icon;
        const int nameHeight = air().lineHeight(TextRole::Body);
        const int leadTop = voice ? inner.top() : inner.top() + (nameHeight - Size::icon) / 2;
        paintLeading(painter, QStyle::visualRect(direction, rect(),
                                                 QRect(inner.left(), leadTop, lead, lead)));
        // The words between it and the folder button.
        const int start = inner.left() + lead + Space::s12;
        const int end = folder->isVisible() ? width() - Space::s8 - folder->width() - Space::s12
                                            : inner.right() + 1;
        const int room = std::max(0, end - start);
        const int flags = static_cast<int>(
            QStyle::visualAlignment(direction, Qt::AlignLeft | Qt::AlignVCenter));
        int top = inner.top();
        const auto line = [&](TextRole role, Color color, const QString& words, bool own) {
            const int height = air().lineHeight(role);
            const QRect place =
                QStyle::visualRect(direction, rect(), QRect(start, top, room, height));
            painter.setFont(air().font(role));
            painter.setPen(air().color(color));
            const QString shown = painter.fontMetrics().elidedText(words, Qt::ElideMiddle, room);
            if (own) {
                AirPaint::ownText(painter, place, flags, shown);
            } else {
                painter.drawText(place, flags, shown);
            }
            top += height + Space::s2;
        };
        line(TextRole::Body, Color::Ink, name, !voice);
        line(TextRole::Caption, Color::Ink2, meta, false);
        if (!note.isEmpty()) {
            line(TextRole::Caption, Color::Ink2, note, false);
        }
        if (AirPaint::keyboardFocus(this)) {
            AirPaint::focusRing(painter, box, Radius::control);
        }
    }

    void resizeEvent(QResizeEvent* event) override
    {
        QAbstractButton::resizeEvent(event);
        placeFolder();
    }

    void keyPressEvent(QKeyEvent* event) override
    {
        // Enter on Show in folder comes up through the row: the panel presses that button.
        if ((event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) && hasFocus()) {
            click();
            return;
        }
        QAbstractButton::keyPressEvent(event);
    }

    void changeEvent(QEvent* event) override
    {
        QAbstractButton::changeEvent(event);
        if (event->type() == QEvent::LayoutDirectionChange) {
            placeFolder();
        }
    }

private:
    void paintLeading(QPainter& painter, const QRect& area)
    {
        const bool here = hereOf(entry, look);
        const qreal ratio = devicePixelRatioF();
        const QColor disc = voice ? air().color(Color::Sunken) : QColor();
        if (entry.kind == Gallery::Kind::Circle && here && !look.picture.isNull()) {
            // The round picture of a circle.
            painter.save();
            QPainterPath circle;
            circle.addEllipse(QRectF(area));
            painter.setClipPath(circle);
            painter.drawImage(QRectF(area), look.picture,
                              middleOf(look.picture.size(), QSizeF(area.size())));
            painter.restore();
            return;
        }
        if (entry.standing.state != Gallery::State::Here) {
            paintMark(painter, QRectF(area), entry, markGlyph(entry.standing.state), disc,
                      air().color(Color::Ink2), ratio);
            return;
        }
        // The glyph of its kind; quieter for a file that is gone.
        const QString glyph = entry.kind == Gallery::Kind::Circle  ? QStringLiteral("video")
                              : entry.kind == Gallery::Kind::Voice ? QStringLiteral("mic")
                                                          : QStringLiteral("file");
        if (voice) {
            painter.save();
            painter.setPen(Qt::NoPen);
            painter.setBrush(disc);
            painter.drawEllipse(QRectF(area));
            painter.restore();
            const QRect icon(area.center().x() - Size::icon / 2, area.center().y() - Size::icon / 2,
                             Size::icon, Size::icon);
            painter.drawPixmap(icon,
                               air().icon(glyph, air().color(Color::Ink2), Size::icon, ratio));
            return;
        }
        painter.drawPixmap(area, air().icon(glyph, air().color(here ? Color::Ink2 : Color::Ink3),
                                            Size::icon, ratio));
    }

    void placeFolder()
    {
        const QSize size = folder->sizeHint();
        folder->resize(size);
        const QRect logical(width() - Space::s8 - size.width(), (height() - size.height()) / 2,
                            size.width(), size.height());
        folder->setGeometry(QStyle::visualRect(layoutDirection(), rect(), logical));
    }

    bool voice;
    Entry entry;
    Look look;
    QString name;
    QString meta;
    QString note;
    AirButton* folder = nullptr;
};

/**
 * An audio file or a voice note that is here: the note of the transcript, from the one player,
 * the name of an audio file over it, and under it the line of its kind, size and time, or of a
 * voice note's time and member; "Show in folder" beside it. Its menu, Show in chat.
 */
class NoteRow : public QWidget, public ItemView
{
public:
    NoteRow(bool voiceRow, QWidget* parent)
        : QWidget(parent)
        , voice{voiceRow}
    {
        setObjectName(QStringLiteral("attachmentNote"));
        setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
        setContextMenuPolicy(Qt::CustomContextMenu);
        auto* const column = new QVBoxLayout(this);
        column->setContentsMargins(Space::s8, Space::s6, Space::s8, Space::s6);
        column->setSpacing(Space::s2);
        titleLine = new TextLine(TextRole::Body, Color::Ink, true, this);
        titleLine->setVisible(!voice);
        column->addWidget(titleLine);
        auto* const line = new QHBoxLayout();
        line->setSpacing(Space::s12);
        note = new AirVoiceNote(this);
        line->addWidget(note, 1);
        folder = folderButton(this);
        connect(folder, &QAbstractButton::clicked, this, [this] { showInFolder(entry.file.path); });
        line->addWidget(folder, 0, Qt::AlignVCenter);
        column->addLayout(line);
        metaLine = new TextLine(TextRole::Caption, Color::Ink2, false, this);
        column->addWidget(metaLine);
        noteLine = new TextLine(TextRole::Caption, Color::Ink2, false, this);
        column->addWidget(noteLine);
    }

    void setEntry(const Entry& entry_, const Look& look_) override
    {
        entry = entry_;
        look = look_;
        const bool here = hereOf(entry, look);
        const QString name = voice ? AirStrings::text(Text::VoiceNote) : shownName(entry.file);
        const QString size = AirStrings::byteSizeText(entry.file.size, Translator::locale());
        const QString time = timeWords(entry.file);
        const QString meta = voice ? joinedMeta({time, memberOf(entry)})
                                   : joinedMeta({kindLabelOf(name), size, time});
        titleLine->setText(name);
        note->setTitle(voice ? QString() : name);
        const qint64 lengthMs = look.path == entry.file.path ? look.lengthMs : -1;
        if (shownPath != entry.file.path || shownLengthMs != lengthMs || shownHere != here
            || shownSize != size) {
            shownPath = entry.file.path;
            shownLengthMs = lengthMs;
            shownHere = here;
            shownSize = size;
            note->setNote(shownPath, shownLengthMs, shownHere, shownSize);
        }
        folder->setVisible(here);
        folder->setAccessibleName(
            AirStrings::text(Text::AttachmentShowInFolder).arg(Names::isolate(name)));
        metaLine->setText(meta);
        const QString why = stateWords(entry, look);
        noteLine->setText(why);
        noteLine->setVisible(!why.isEmpty());
        note->setAccessibleDescription(spokenOf({meta, dayWords(entry.day), why}));
    }

private:
    bool voice;
    Entry entry;
    Look look;
    TextLine* titleLine = nullptr;
    AirVoiceNote* note = nullptr;
    AirButton* folder = nullptr;
    TextLine* metaLine = nullptr;
    TextLine* noteLine = nullptr;
    QString shownPath;
    qint64 shownLengthMs = -2;
    bool shownHere = false;
    QString shownSize;
};

/** What sort of view shows an item. */
enum class Sort
{
    Tile,
    Row,
    Note,
};

Sort sortOfView(const QWidget& view)
{
    if (view.objectName() == QLatin1String("attachmentTile")) {
        return Sort::Tile;
    }
    return view.objectName() == QLatin1String("attachmentNote") ? Sort::Note : Sort::Row;
}

/**
 * The view as what it is told: the build has no RTTI for a cross cast, and a reference keeps GCC
 * from seeing a null in the casts (-Werror=null-dereference on Windows).
 */
ItemView& viewOf(QWidget& view)
{
    switch (sortOfView(view)) {
    case Sort::Tile:
        return static_cast<Tile&>(view);
    case Sort::Note:
        return static_cast<NoteRow&>(view);
    case Sort::Row:
        break;
    }
    return static_cast<ItemRow&>(view);
}

} // namespace

constexpr int AirAttachmentsPanel::settleMs;
constexpr int AirAttachmentsPanel::tileGap;

AirAttachmentsPanel::AirAttachmentsPanel(QWidget* parent)
    : AirFoldPanel(parent)
    , list{[this](const Air::AttachmentPlace& place, int count, bool* readFailed) {
        return source ? source(place, count, readFailed) : QVector<Air::Attachment>();
    }}
{
    setObjectName(QStringLiteral("attachmentsPanel"));
    QWidget* const pageWidget = page();
    QVBoxLayout* const sections = pageLayout();
    sections->setSpacing(Space::s12);

    // The head: the title and the button that folds back to the dossier.
    auto* const head = new QHBoxLayout();
    head->setSpacing(Space::s8);
    title = new QLabel(pageWidget);
    title->setTextFormat(Qt::PlainText);
    head->addWidget(title, 1, Qt::AlignVCenter);
    closeButton = new AirIconButton(QStringLiteral("x"), pageWidget);
    closeButton->setObjectName(QStringLiteral("attachmentsClose"));
    head->addWidget(closeButton, 0, Qt::AlignVCenter);
    sections->addLayout(head);

    // KHANDAQ (MED-29, section 3): Photos and videos, Files, Voice messages.
    tabs = new AirSegment(pageWidget);
    tabs->setObjectName(QStringLiteral("attachmentsTabs"));
    tabs->setChoices(tabCount, [this](int index) { showTab(tabsInOrder[index]); });
    sections->addWidget(tabs, 0, Qt::AlignLeading);

    empty = new QLabel(pageWidget);
    empty->setObjectName(QStringLiteral("attachmentsEmpty"));
    empty->setTextFormat(Qt::PlainText);
    empty->setAlignment(Qt::AlignCenter);
    empty->setContentsMargins(0, Space::s24, 0, Space::s24);
    sections->addWidget(empty);

    // KHANDAQ (MED-29, section 3): a read that failed says so, with Retry.
    failed = new QWidget(pageWidget);
    failed->setObjectName(QStringLiteral("attachmentsFailed"));
    auto* const failedColumn = new QVBoxLayout(failed);
    failedColumn->setContentsMargins(0, Space::s24, 0, Space::s24);
    failedColumn->setSpacing(Space::s12);
    failedText = new QLabel(failed);
    failedText->setObjectName(QStringLiteral("attachmentsFailedText"));
    failedText->setTextFormat(Qt::PlainText);
    failedText->setAlignment(Qt::AlignCenter);
    failedText->setWordWrap(true);
    failedColumn->addWidget(failedText);
    retryButton = new AirButton(AirButton::Kind::Plain, failed);
    retryButton->setObjectName(QStringLiteral("attachmentsRetry"));
    failedColumn->addWidget(retryButton, 0, Qt::AlignHCenter);
    failed->hide();
    sections->addWidget(failed);

    rowsHolder = new QWidget(pageWidget);
    rowsHolder->setObjectName(QStringLiteral("attachmentsRows"));
    rows = new QVBoxLayout(rowsHolder);
    rows->setContentsMargins(0, 0, 0, 0);
    rows->setSpacing(0);
    sections->addWidget(rowsHolder);
    sections->addStretch();

    connect(closeButton, &AirIconButton::clicked, this, &AirAttachmentsPanel::close);
    connect(retryButton, &AirButton::clicked, this, [this] { showTab(shownTab); });
    // The items go on as the list is scrolled to its end, and while they do not fill the view.
    QScrollBar* const bar = pageScroller()->verticalScrollBar();
    connect(bar, &QScrollBar::valueChanged, this, &AirAttachmentsPanel::readOnIfShort);
    connect(bar, &QScrollBar::rangeChanged, this, &AirAttachmentsPanel::readOnIfShort);
    settle.setSingleShot(true);
    settle.setInterval(settleMs);
    connect(&settle, &QTimer::timeout, this, &AirAttachmentsPanel::readAgain);
    // KHANDAQ (MED-29, section 2): never early, so that the item has gone when it fires.
    nextEnd.setSingleShot(true);
    nextEnd.setTimerType(Qt::PreciseTimer);
    connect(&nextEnd, &QTimer::timeout, this, &AirAttachmentsPanel::showEntries);
    connect(&looking, &QFutureWatcher<QVector<Look>>::finished, this,
            &AirAttachmentsPanel::onLooked);
    // The dossier it opens over folds it away with itself.
    if (auto* const dossier = qobject_cast<AirFoldPanel*>(parent)) {
        connect(dossier, &AirFoldPanel::openChanged, this, [this](bool open) {
            if (!open) {
                close();
            }
        });
    }

    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirAttachmentsPanel::restyle);
    Translator::registerHandler(std::bind(&AirAttachmentsPanel::retranslate, this), this);
    restyle();
    retranslate();
}

AirAttachmentsPanel::~AirAttachmentsPanel()
{
    Translator::unregister(this);
}

void AirAttachmentsPanel::setSource(Air::AttachmentList::Read read, bool group)
{
    source = std::move(read);
    byTime = group;
}

void AirAttachmentsPanel::follow(const IChatLog& log, bool byTime_)
{
    looks.clear();
    const QPointer<const IChatLog> followed(&log);
    setSource(
        [followed, byTime_](const Air::AttachmentPlace& place, int count, bool* readFailed) {
            // Read once: GCC sees QPointer read twice as a possible null
            // (-Werror=null-dereference).
            const IChatLog* const read = followed.data();
            return read ? read->attachments(place, count, byTime_, readFailed)
                        : QVector<Air::Attachment>();
        },
        byTime_);
    connect(&log, &IChatLog::itemUpdated, this, &AirAttachmentsPanel::filesChanged);
    // Every entry went, or a member was hidden or shown again (GRP-09): the tab is read again
    // from the newest.
    const auto again = [this] {
        if (isOpen()) {
            showTab(shownTab);
        }
    };
    connect(&log, &IChatLog::cleared, this, again);
    connect(&log, &IChatLog::shownChanged, this, again);
}

void AirAttachmentsPanel::setEndOf(std::function<qint64(const QByteArray& fileId)> endOfFile)
{
    endOf = std::move(endOfFile);
}

void AirAttachmentsPanel::setCaptionOf(
    std::function<QString(const Air::Attachment& file)> captionOfFile)
{
    captionOf = std::move(captionOfFile);
    captions.clear();
}

void AirAttachmentsPanel::setPreviewFiles(std::function<bool(const QByteArray& fileId)> previewFile)
{
    isPreview = std::move(previewFile);
}

void AirAttachmentsPanel::setPictureReader(PictureReader reader)
{
    givenReader() = std::move(reader);
}

void AirAttachmentsPanel::openOnMedia()
{
    showTab(Gallery::Tab::Media);
    open();
    // A screen reader says where the focus lands: "Photos and videos", chosen.
    if (QAbstractButton* const first = tabs->choice(0)) {
        first->setFocus(Qt::OtherFocusReason);
    }
}

Gallery::Tab AirAttachmentsPanel::tab() const
{
    return shownTab;
}

void AirAttachmentsPanel::showTab(Gallery::Tab shown)
{
    shownTab = shown;
    tabs->setCurrent(indexOfTab(shown));
    settle.stop();
    captions.clear();
    list.reload();
    list.loadMore(shown, Air::AttachmentList::pageSize);
    clearViews();
    showEntries();
    pageScroller()->verticalScrollBar()->setValue(0);
    // Read on while the items do not fill the view, once it has laid them out.
    QTimer::singleShot(0, this, &AirAttachmentsPanel::readOnIfShort);
}

void AirAttachmentsPanel::filesChanged()
{
    // At most one read in a while, also under a stream of changes, such as a file that moves.
    if (isOpen() && !settle.isActive()) {
        settle.start();
    }
}

void AirAttachmentsPanel::arrange(int width)
{
    tabs->fitInto(width - 2 * Space::s16);
}

void AirAttachmentsPanel::aboutToFold()
{
    settle.stop();
    nextEnd.stop();
}

void AirAttachmentsPanel::keyPressEvent(QKeyEvent* event)
{
    // Enter presses the button with the focus: a tab, an item, Show in folder, Listen, Retry.
    if (event->key() == Qt::Key_Return || event->key() == Qt::Key_Enter) {
        auto* const button = qobject_cast<QAbstractButton*>(QApplication::focusWidget());
        if (button && isAncestorOf(button) && button->isEnabled()) {
            button->click();
            return;
        }
    }
    AirFoldPanel::keyPressEvent(event);
}

void AirAttachmentsPanel::retranslate()
{
    title->setText(AirStrings::text(Text::AttachmentsTitle));
    setAccessibleName(title->text());
    closeButton->setToolTip(AirStrings::text(Text::Close));
    closeButton->setAccessibleName(AirStrings::text(Text::Close));
    tabs->setTexts({AirStrings::text(Text::AttachmentsMedia),
                    AirStrings::text(Text::AttachmentsFiles),
                    AirStrings::text(Text::AttachmentsVoiceMessages)});
    tabs->setAccessibleName(title->text());
    empty->setText(AirStrings::text(Text::AttachmentsEmpty));
    failedText->setText(AirStrings::text(Text::AttachmentsReadFailed));
    retryButton->setText(AirStrings::text(Text::Retry));
    // The days, sizes, times and states in the new language.
    if (isOpen()) {
        showEntries();
    }
}

void AirAttachmentsPanel::restyle()
{
    title->setFont(air().font(TextRole::Heading));
    AirPaint::textColor(title, air().color(Color::Ink));
    empty->setFont(air().font(TextRole::Body));
    AirPaint::textColor(empty, air().color(Color::Ink2));
    failedText->setFont(air().font(TextRole::Body));
    AirPaint::textColor(failedText, air().color(Color::Ink2));
    for (QLabel* const label : dayLabels) {
        styleDay(label);
    }
}

void AirAttachmentsPanel::clearViews()
{
    while (QLayoutItem* const item = rows->takeAt(0)) {
        delete item;
    }
    // A tile goes before its block, which would take it along.
    for (QWidget* const view : views) {
        view->hide();
        view->deleteLater();
    }
    for (QLabel* const label : dayLabels) {
        label->hide();
        label->deleteLater();
    }
    for (QWidget* const block : dayBlocks) {
        block->hide();
        block->deleteLater();
    }
    views.clear();
    dayLabels.clear();
    dayBlocks.clear();
    entries.clear();
    entryAt.clear();
}

void AirAttachmentsPanel::showEntries()
{
    const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
    const QVector<Air::Attachment>& read = list.of(shownTab);

    // Section 2: an item past the end its auto-delete set goes, as its entry does.
    QVector<Air::ChatGallery::Row> ends;
    ends.reserve(read.size());
    for (const Air::Attachment& file : read) {
        Air::ChatGallery::Row row;
        row.id = file.order;
        const qint64 endMs = endOf ? endOf(file.fileId) : 0;
        row.hasEnd = endMs > 0;
        row.endMs = endMs;
        ends.append(row);
    }
    const Air::ChatGallery::Shown shown = Air::ChatGallery::shownOf(ends, nowMs);
    QSet<qint64> kept;
    for (const qint64 id : shown.ids) {
        kept.insert(id);
    }
    if (shown.hasNextEnd) {
        nextEnd.start(static_cast<int>(
            std::min(std::max<qint64>(shown.nextEndMs - nowMs + 1, 0), longestEndWaitMs)));
    } else {
        nextEnd.stop();
    }

    // Section 4: the days, the newest first, an album together where its earliest row stands.
    QHash<qint64, const Air::Attachment*> byOrder;
    QVector<Air::ChatGallery::Item> items;
    items.reserve(read.size());
    for (int index = read.size() - 1; index >= 0; --index) {
        const Air::Attachment& file = read.at(index);
        if (!kept.contains(file.order)) {
            continue;
        }
        byOrder.insert(file.order, &file);
        Air::ChatGallery::Item item;
        item.id = file.order;
        item.timeMs = file.shownMs > 0 ? file.shownMs : file.timeMs;
        item.album = albumKeyOf(file, &item.albumIndex);
        items.append(item);
    }
    const QVector<Air::ChatGallery::Section> days =
        Air::ChatGallery::sectionsOf(items, nowMs, QTimeZone::systemTimeZone());

    // The item with the focus keeps it, or hands it to the one that takes its place.
    QWidget* const focused = QApplication::focusWidget();
    qint64 focusedOrder = -1;
    for (auto at = views.cbegin(); focused && at != views.cend(); ++at) {
        if (at.value() == focused || at.value()->isAncestorOf(focused)) {
            focusedOrder = at.key();
            break;
        }
    }
    const int focusedIndex = entryAt.value(focusedOrder, -1);

    // What can be kept is kept: the views of the same files, the marks and blocks of the same days.
    QHash<qint64, QWidget*> oldViews = views;
    QHash<QDate, QLabel*> oldLabels = dayLabels;
    QHash<QDate, QWidget*> oldBlocks = dayBlocks;
    views.clear();
    dayLabels.clear();
    dayBlocks.clear();
    entries.clear();
    entryAt.clear();
    while (QLayoutItem* const item = rows->takeAt(0)) {
        delete item;
    }
    const bool media = shownTab == Gallery::Tab::Media;
    const QDate today = QDate::currentDate();
    for (int index = 0; index < days.size(); ++index) {
        const Air::ChatGallery::Section& day = days.at(index);
        QLabel* label = oldLabels.take(day.day);
        if (!label) {
            label = new QLabel(rowsHolder);
            label->setObjectName(QStringLiteral("attachmentsDay"));
            label->setTextFormat(Qt::PlainText);
            styleDay(label);
        }
        label->setContentsMargins(0, index == 0 ? 0 : Space::s12, 0, Space::s6);
        label->setText(AirStrings::dayMarkText(day.day, today, Translator::locale()));
        rows->addWidget(label);
        label->show();
        dayLabels.insert(day.day, label);

        QVector<Tile*> tiles;
        for (const qint64 id : day.ids) {
            const Air::Attachment* const file = byOrder.value(id);
            if (!file) {
                continue;
            }
            Entry entry;
            entry.file = *file;
            const Air::ChatGallery::Placement placement = Air::ChatGallery::tabOf(
                file->name, file->size, file->fileId, Air::LargeFiles::drawsPhoto);
            entry.kind = placement.kind;
            entry.standing = Air::ChatGallery::standingOf(placement.kind, file->ours,
                                                          file->transfer, file->held);
            entry.day = day.day;
            entry.album = albumKeyOf(*file, &entry.albumIndex);
            const bool picture = placement.kind == Gallery::Kind::Photo
                                 || placement.kind == Gallery::Kind::Video;
            entry.preview = isPreview && picture && isPreview(file->fileId);
            entry.group = byTime;
            entryAt.insert(id, entries.size());
            entries.append(entry);
            QWidget* const view = viewFor(entry, oldViews);
            views.insert(id, view);
            if (media) {
                tiles.append(static_cast<Tile*>(view));
            } else {
                rows->addWidget(view);
                view->show();
            }
        }
        if (media) {
            auto* block = static_cast<TileBlock*>(oldBlocks.take(day.day));
            if (!block) {
                block = new TileBlock(rowsHolder);
            }
            block->setTiles(tiles, Air::ChatGallery::placesOf(tiles.size(), index == 0));
            rows->addWidget(block);
            block->show();
            dayBlocks.insert(day.day, block);
        }
    }
    // What is no longer shown goes; a block that stays took its tiles out of the one that goes.
    for (QWidget* const view : oldViews) {
        view->hide();
        view->deleteLater();
    }
    for (QLabel* const label : oldLabels) {
        label->hide();
        label->deleteLater();
    }
    for (QWidget* const block : oldBlocks) {
        block->hide();
        block->deleteLater();
    }
    // A picture is kept while its item shows.
    for (auto at = looks.begin(); at != looks.end();) {
        if (entryAt.contains(at.key())) {
            ++at;
        } else {
            at = looks.erase(at);
        }
    }

    const bool broke = list.failed();
    failed->setVisible(broke);
    empty->setVisible(!broke && entries.isEmpty());
    rowsHolder->setVisible(!broke && !entries.isEmpty());
    // Tab reaches the items where they stand, after the tabs, in the order they show.
    QList<QWidget*> order;
    for (const Entry& entry : entries) {
        QWidget* const view = views.value(entry.file.order);
        if (view->focusPolicy() & Qt::TabFocus) {
            order.append(view);
        }
        order << AirFocus::made(view);
    }
    AirFocus::inPlace(rowsHolder, order);
    if (focusedOrder >= 0) {
        QWidget* target = views.value(focusedOrder);
        if (!target && !entries.isEmpty()) {
            const int next = std::min(std::max(focusedIndex, 0), entries.size() - 1);
            target = views.value(entries.at(next).file.order);
        }
        if (!target) {
            target = tabs->choice(tabs->current());
        }
        QWidget* const now = QApplication::focusWidget();
        if (target && !(now == target || target->isAncestorOf(now))) {
            target->setFocus(Qt::OtherFocusReason);
        }
    }
    lookOn();
}

QWidget* AirAttachmentsPanel::viewFor(const Entry& entry, QHash<qint64, QWidget*>& old)
{
    const qint64 order = entry.file.order;
    const bool voiceTab = shownTab == Gallery::Tab::Voice;
    const bool here = entry.standing.state == Gallery::State::Here && !entry.file.path.isEmpty();
    // A voice note that is here plays in its row, and an audio file the player reads.
    const bool plays =
        here
        && ((voiceTab && entry.kind == Gallery::Kind::Voice)
            || (!voiceTab && entry.kind == Gallery::Kind::File
                && AirVoiceDecoder::canReadAudioFile(entry.file.name)));
    const Sort wanted = shownTab == Gallery::Tab::Media ? Sort::Tile
                        : plays                             ? Sort::Note
                                                            : Sort::Row;
    QWidget* view = old.value(order);
    if (view && sortOfView(*view) == wanted) {
        old.remove(order);
    } else {
        // One of another sort goes with the rest of what is no longer shown.
        switch (wanted) {
        case Sort::Tile:
            view = new Tile(rowsHolder);
            break;
        case Sort::Note:
            view = new NoteRow(voiceTab, rowsHolder);
            break;
        case Sort::Row:
            view = new ItemRow(voiceTab, rowsHolder);
            break;
        }
        if (auto* const button = qobject_cast<QAbstractButton*>(view)) {
            connect(button, &QAbstractButton::clicked, this, [this, order] { tapped(order); });
        }
        QWidget* const shown = view;
        connect(view, &QWidget::customContextMenuRequested, this,
                [this, order, shown](const QPoint& at) {
                    showMenu(order, shown->mapToGlobal(at));
                });
    }
    viewOf(*view).setEntry(entry, looks.value(order));
    return view;
}

void AirAttachmentsPanel::readAgain()
{
    if (!isOpen() || !source) {
        return;
    }
    // As far as the files were read, so that what shows stays where it is.
    const int wanted = std::max(list.rowsRead(), static_cast<int>(Air::AttachmentList::pageSize));
    list.reload();
    list.readAsFarAs(wanted);
    showEntries();
}

void AirAttachmentsPanel::readOnIfShort()
{
    if (!isOpen() || readingOn || list.atEnd() || list.failed()) {
        return;
    }
    // A row is a desktop row high at least, and a row of tiles a third of the view wide: so many
    // fill the view whether or not it has laid them out yet. Then the list reads on only once it
    // is scrolled to its end.
    const QWidget* const viewport = pageScroller()->viewport();
    const int count = entries.size();
    const qint64 high =
        shownTab == Gallery::Tab::Media
            ? static_cast<qint64>((count + Air::ChatGallery::tileColumns - 1)
                                  / Air::ChatGallery::tileColumns)
                  * (viewport->width() / Air::ChatGallery::tileColumns)
            : static_cast<qint64>(count) * Size::rowDesk;
    const bool filled = high >= viewport->height();
    const QScrollBar* const bar = pageScroller()->verticalScrollBar();
    const bool atEnd = bar->maximum() > 0 && bar->value() >= bar->maximum() - 2 * Size::rowDesk;
    if (filled && !atEnd) {
        return;
    }
    readingOn = true;
    list.loadMore(shownTab, Air::AttachmentList::pageSize);
    readingOn = false;
    showEntries();
    QTimer::singleShot(0, this, &AirAttachmentsPanel::readOnIfShort);
}

void AirAttachmentsPanel::tapped(qint64 order)
{
    const int at = entryAt.value(order, -1);
    if (at < 0) {
        return;
    }
    // A copy: what it starts may read the files again.
    const Entry entry = entries.at(at);
    Look look = looks.value(order);
    if (entry.standing.state == Gallery::State::Here && look.path != entry.file.path) {
        // Tapped before the read of its file came: this one file is asked now.
        look.path = entry.file.path;
        look.onDisk = !look.path.isEmpty() && QFileInfo(look.path).isFile();
    }
    if (!hereOf(entry, look)) {
        // Section 6 item 5: in place in a version to come; to its message until then.
        emit messageRequested(entry.file);
        return;
    }
    switch (entry.standing.tap) {
    case Gallery::Tap::View:
        openViewer(order);
        break;
    case Gallery::Tap::Open:
        emit fileOpenRequested(entry.file.path);
        break;
    case Gallery::Tap::Play:
        // It plays in its row, from its own Listen.
        break;
    case Gallery::Tap::Message:
        emit messageRequested(entry.file);
        break;
    }
}

void AirAttachmentsPanel::showMenu(qint64 order, const QPoint& globalPos)
{
    const int at = entryAt.value(order, -1);
    if (at < 0) {
        return;
    }
    // A copy: the menu runs its own loop, and the files may be read again meanwhile.
    const Air::Attachment file = entries.at(at).file;
    QMenu menu(this);
    menu.setObjectName(QStringLiteral("attachmentsMenu"));
    QAction* const showInChat = menu.addAction(AirStrings::text(Text::ShowInChat));
    // Chosen by the menu, or triggered as a screen reader triggers an action.
    bool showAsked = false;
    connect(showInChat, &QAction::triggered, &menu, [&showAsked] { showAsked = true; });
    const QPointer<AirAttachmentsPanel> self(this);
    QAction* const chosen = menu.exec(globalPos);
    if (self && (showAsked || chosen == showInChat)) {
        emit messageRequested(file);
    }
}

void AirAttachmentsPanel::openViewer(qint64 order)
{
    // Section 6 item 1: every photo and video of the tab that is here, in the gallery's order.
    QStringList paths;
    QVector<Air::Attachment> pageFiles;
    QVector<QByteArray> albums;
    QVector<bool> previews;
    int at = -1;
    for (const Entry& entry : entries) {
        if (entry.standing.tap != Gallery::Tap::View
            || !hereOf(entry, looks.value(entry.file.order))) {
            continue;
        }
        if (entry.file.order == order) {
            at = paths.size();
        }
        paths.append(entry.file.path);
        pageFiles.append(entry.file);
        albums.append(entry.album);
        previews.append(entry.preview);
    }
    if (at < 0) {
        return;
    }
    // An item of an album says its place among those of its album that are here.
    QHash<QByteArray, int> albumCount;
    for (const QByteArray& album : albums) {
        if (!album.isEmpty()) {
            ++albumCount[album];
        }
    }
    QHash<QByteArray, int> albumSeen;
    QVector<ImageViewerWidget::Place> places(paths.size());
    for (int index = 0; index < albums.size(); ++index) {
        const QByteArray& album = albums.at(index);
        if (album.isEmpty()) {
            continue;
        }
        places[index].number = ++albumSeen[album];
        places[index].count = albumCount.value(album);
    }
    auto* const viewer = new ImageViewerWidget(paths, at, QString());
    const QPointer<AirAttachmentsPanel> self(this);
    viewer->setPlaces(places, [self, pageFiles](int index) {
        // Read once: GCC sees QPointer read twice as a possible null (-Werror=null-dereference).
        AirAttachmentsPanel* const panel = self.data();
        return panel && index >= 0 && index < pageFiles.size()
                   ? panel->captionFor(pageFiles.at(index))
                   : QString();
    });
    // KHANDAQ (inbox #137): a picture a new member got as a preview says so under it.
    for (int index = 0; index < previews.size(); ++index) {
        if (previews.at(index)) {
            viewer->setNote(index, AirStrings::text(Text::HistoryPreviewOnly));
        }
    }
    viewer->show();
}

QString AirAttachmentsPanel::captionFor(const Air::Attachment& file)
{
    const QByteArray album = albumKeyOf(file, nullptr);
    if (album.isEmpty() || !captionOf) {
        return QString();
    }
    const auto found = captions.constFind(album);
    if (found != captions.constEnd()) {
        return found.value();
    }
    const QString caption = captionOf(file);
    captions.insert(album, caption);
    return caption;
}

void AirAttachmentsPanel::lookOn()
{
    if (looking.isRunning()) {
        // The items shown meanwhile are read once this read ends (onLooked).
        return;
    }
    QVector<Probe> probes;
    lookOrders.clear();
    const qreal ratio = devicePixelRatioF();
    for (const Entry& entry : entries) {
        const qint64 order = entry.file.order;
        if (entry.file.path.isEmpty() || asked.contains(order)
            || looks.value(order).path == entry.file.path) {
            continue;
        }
        Probe probe;
        probe.path = entry.file.path;
        probe.kind = entry.kind;
        probe.pictured = entry.kind == Gallery::Kind::Photo || entry.kind == Gallery::Kind::Video
                         || entry.kind == Gallery::Kind::Circle;
        probe.plays = entry.kind == Gallery::Kind::Voice
                      || (entry.kind == Gallery::Kind::File
                          && AirVoiceDecoder::canReadAudioFile(entry.file.name));
        // As large as its tile shows it once it has a size.
        const QWidget* const view = views.value(order);
        const int side = view && view->width() > 0 ? std::max(view->width(), view->height())
                                                    : pictureSide;
        probe.side = std::max(1, qCeil(side * ratio));
        probes.append(probe);
        lookOrders.append(order);
        asked.insert(order);
        if (probes.size() >= probesAtOnce) {
            break;
        }
    }
    if (probes.isEmpty()) {
        return;
    }
    const PictureReader reader = givenReader() ? givenReader() : PictureReader(&logPicture);
    // KHANDAQ (0.2.91): a file the system holds back holds its read, so it is read off the main
    // thread, on the pool of the reads of files (Air::fileReads).
    looking.setFuture(QtConcurrent::run(&Air::fileReads(), [probes, reader]() {
        QVector<Look> found;
        found.reserve(probes.size());
        for (const Probe& probe : probes) {
            Look look;
            look.path = probe.path;
            look.onDisk = QFileInfo(probe.path).isFile();
            if (look.onDisk && probe.pictured) {
                const Picture picture = reader(probe.path, probe.kind, probe.side);
                look.picture = picture.image;
                look.lengthMs = picture.lengthMs;
            } else if (look.onDisk && probe.plays) {
                if (probe.kind == Gallery::Kind::Voice) {
                    QFile file(probe.path);
                    look.lengthMs = file.open(QIODevice::ReadOnly) ? Air::mp4DurationMs(file) : -1;
                } else {
                    look.lengthMs = AirVoiceDecoder::probeLengthMs(probe.path);
                }
            }
            found.append(look);
        }
        return found;
    }));
}

void AirAttachmentsPanel::onLooked()
{
    const QFuture<QVector<Look>> read = looking.future();
    const QVector<qint64> orders = lookOrders;
    lookOrders.clear();
    for (const qint64 order : orders) {
        asked.remove(order);
    }
    if (read.isFinished() && read.resultCount() > 0) {
        const QVector<Look> found = read.result();
        for (int index = 0; index < found.size() && index < orders.size(); ++index) {
            const qint64 order = orders.at(index);
            const int at = entryAt.value(order, -1);
            QWidget* const view = views.value(order);
            // An item that went meanwhile keeps nothing.
            if (at < 0 || !view) {
                continue;
            }
            looks.insert(order, found.at(index));
            viewOf(*view).setEntry(entries.at(at), found.at(index));
        }
    }
    lookOn();
}
