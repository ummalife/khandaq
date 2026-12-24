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

#include "airlabel.h"

#include "src/model/air/airfilesteps.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/persistence/emojishown.h"
#include "src/persistence/smileypack.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"

#include <QFontMetricsF>
#include <QGlyphRun>
#include <QGraphicsSceneHoverEvent>
#include <QGuiApplication>
#include <QPainter>
#include <QPainterPath>
#include <QStyle>
#include <QStyleOptionGraphicsItem>
#include <QTextLayout>
#include <QWidget>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <cmath>
#include <limits>
#include <tuple>

using AirTokens::Color;

namespace {
AirStyle& air()
{
    return AirStyle::instance();
}

/** A reaction's chip: 4 px over and under its line, 8 px at either end, 4 px from the next one. */
constexpr int reactionChipEdge = AirTokens::Space::s4;
constexpr int reactionChipPadding = AirTokens::Space::s8;
constexpr int reactionChipGap = AirTokens::Space::s4;
/** The room between the bubble and its chips. */
constexpr int reactionChipsTop = AirTokens::Space::s4;
/** The emoji of a chip: a picture of the pack, or the emoji font at this size, as tall as a line of
 * the caption the count is set in. */
constexpr int reactionEmojiSide = AirTokens::Size::iconSmall;

QFont reactionCountFont()
{
    return air().font(AirTokens::TextRole::Caption);
}

int reactionChipHeight()
{
    return reactionChipEdge + air().lineHeight(AirTokens::TextRole::Caption) + reactionChipEdge;
}

QFont reactionEmojiFont()
{
    QFont font(SmileyPack::emojiFontFamily());
    font.setPixelSize(reactionEmojiSide);
    return font;
}

/** The room of a reaction's emoji: the picture, or what the emoji font takes, at least as wide. */
qreal reactionEmojiWidth(const QString& emoji, bool picture)
{
    if (picture) {
        return reactionEmojiSide;
    }
    return qMax<qreal>(reactionEmojiSide,
                       std::ceil(QFontMetricsF(reactionEmojiFont()).horizontalAdvance(emoji)));
}

/** The room of a reaction's count with the gap before it; none for a reaction of one person. */
qreal reactionCountWidth(const QString& count)
{
    if (count.isEmpty()) {
        return 0;
    }
    return AirTokens::Space::s4
           + std::ceil(QFontMetricsF(reactionCountFont()).horizontalAdvance(count));
}

/** Read more: the label type, underlined, as on the phones. */
QFont readMoreFont()
{
    QFont font = air().font(AirTokens::TextRole::Label);
    font.setUnderline(true);
    return font;
}

QString readMoreWords()
{
    return AirStrings::text(AirStrings::Text::MessageReadMore);
}
} // namespace

AirLines::AirLines(AirTokens::TextRole role_, int weight_, int most_,
                   QTextOption::WrapMode wrapMode_)
    : role{role_}
    , weight{weight_}
    , most{most_}
    , wrapMode{wrapMode_}
{
}

void AirLines::fit(const QString& words, qreal room)
{
    const QFont type = font();
    if (words == from && type == fromFont && room <= fromRoom && widest <= room) {
        return;
    }
    from = words;
    fromFont = type;
    fromRoom = room;
    broken = room >= 1 ? AirPaint::linesOf(words, type, static_cast<int>(room), most, wrapMode)
                       : QStringList();
    const QFontMetricsF metrics(type);
    widest = 0;
    for (const QString& line : broken) {
        widest = std::max(widest, std::ceil(metrics.horizontalAdvance(line)));
    }
}

const QStringList& AirLines::lines() const
{
    return broken;
}

qreal AirLines::width() const
{
    return widest;
}

QFont AirLines::font() const
{
    if (used) {
        return air().font(use, size);
    }
    QFont result = air().font(role);
    if (weight > 0) {
        result.setWeight(weight);
    }
    return result;
}

int AirLines::lineHeight() const
{
    return used ? air().lineHeight(use, size) : air().lineHeight(role);
}

void AirLines::setUse(AirTokens::TypeUse use_, const AirStyle::MessageSize& size_)
{
    // The type changes: fit() breaks the words again, as it does for any new font.
    used = true;
    use = use_;
    size = size_;
}

AirLabel::AirLabel(const QString& text_, AirTokens::TextRole role_, Ink ink_, int weight_,
                   bool copied_, int tone_)
    : text{text_}
    , role{role_}
    , ink{ink_}
    , weight{weight_}
    , copied{copied_}
    , tone{tone_}
{
}

void AirLabel::setText(const QString& text_)
{
    if (text == text_) {
        return;
    }
    prepareGeometryChange();
    text = text_;
    wordsChanged();
    update();
}

bool AirLabel::setInk(Ink ink_, int tone_)
{
    if (ink == ink_ && tone == tone_) {
        return false;
    }
    ink = ink_;
    tone = tone_;
    update();
    return true;
}

AirLabel::Ink AirLabel::getInk() const
{
    return ink;
}

int AirLabel::getTone() const
{
    return tone;
}

QFont AirLabel::font() const
{
    if (sizeSource) {
        return air().font(use, size);
    }
    QFont result = air().font(role);
    if (weight > 0) {
        result.setWeight(weight);
    }
    return result;
}

bool AirLabel::setLead(const QString& lead_)
{
    if (lead == lead_) {
        return false;
    }
    prepareGeometryChange();
    lead = lead_;
    wordsChanged();
    update();
    return true;
}

QString AirLabel::getLead() const
{
    return lead;
}

qreal AirLabel::naturalWidth() const
{
    const QFontMetricsF metrics(font());
    const qreal own = metrics.horizontalAdvance(text);
    return lead.isEmpty() ? own : metrics.horizontalAdvance(lead) + AirTokens::Space::s4 + own;
}

qreal AirLabel::baseline() const
{
    // QPainter::drawText centres one line by its ascent and descent, without the leading.
    const QFontMetricsF metrics(font());
    return (boundingRect().height() - metrics.ascent() - metrics.descent()) / 2.0 + metrics.ascent();
}

QRectF AirLabel::textRect() const
{
    const QRectF box = boundingRect();
    const qreal shown = std::min(naturalWidth(), box.width());
    // At the start edge, as paint() aligns it.
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return QRectF(rightToLeft ? box.right() - shown : box.left(), box.top(), shown, box.height());
}

void AirLabel::setOpensMenu(bool opens_)
{
    if (opens == opens_) {
        return;
    }
    opens = opens_;
    setAcceptHoverEvents(opens);
    if (!opens) {
        unsetCursor();
    }
}

bool AirLabel::opensMenu() const
{
    return opens;
}

void AirLabel::setUse(AirTokens::TypeUse use_, const Settings& settings)
{
    prepareGeometryChange();
    use = use_;
    sizeSource = &settings;
    size = AirStyle::messageSizeOf(settings);
    wordsChanged();
    useChanged(use, size);
    update();
}

void AirLabel::fontChanged(const QFont& font)
{
    // The font of message text tells only that the settings changed: the use reads them as message text does.
    std::ignore = font;
    if (sizeSource && AirStyle::messageSizeOf(*sizeSource) != size) {
        setUse(use, *sizeSource);
    }
}

void AirLabel::useChanged(AirTokens::TypeUse use_, const AirStyle::MessageSize& size_)
{
    std::ignore = use_;
    std::ignore = size_;
}

void AirLabel::hoverMoveEvent(QGraphicsSceneHoverEvent* event)
{
    // A hand over the words only: the rest of the line is the text's to select.
    if (opens && textRect().contains(event->pos())) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
    }
}

void AirLabel::hoverLeaveEvent(QGraphicsSceneHoverEvent* event)
{
    std::ignore = event;
    unsetCursor();
}

void AirLabel::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
}

ChatLineContent::Measure AirLabel::measureWithin(qreal most)
{
    Measure measure;
    measure.width = std::min(most, std::ceil(naturalWidth()));
    measure.lastLine = measure.width;
    return measure;
}

qreal AirLabel::lineHeight() const
{
    // The direction picks which Plex face leads (AirStyle::font); a new language lays the words out again.
    const Qt::LayoutDirection direction = QGuiApplication::layoutDirection();
    if (!measured || measuredDirection != direction) {
        measured = true;
        measuredDirection = direction;
        measuredHeight = tallerFacesHeight(drawnWords(), font());
    }
    const int line = sizeSource ? air().lineHeight(use, size) : air().lineHeight(role);
    return std::max<qreal>(line, measuredHeight);
}

QString AirLabel::drawnWords() const
{
    return lead.isEmpty() ? text : lead + QLatin1Char(' ') + text;
}

void AirLabel::wordsChanged()
{
    measured = false;
}

qreal AirLabel::tallerFacesHeight(const QString& words, const QFont& shown)
{
    // A face of Arabic script leads in a right-to-left interface: Plex Sans Arabic, or Noto Naskh
    // Arabic for our own words in Sindhi (AirStyle::ownArabic). The role was set for Plex Sans all
    // the same, and the faces of the chain draw Latin there too.
    const bool arabicFirst = shown.family() == QLatin1String(AirTokens::arabicFamily)
                             || shown.family() == QLatin1String(AirTokens::naskhFamily);
    // Latin with its marks, punctuation and figures, in the face the role was set for: nothing to lay out.
    const bool latin =
        std::all_of(words.cbegin(), words.cend(), [](QChar c) { return c.unicode() < 0x0250; });
    if (words.isEmpty() || (latin && !arabicFirst)) {
        return 0.0;
    }
    QFont own = shown;
    const QString ownFamily = arabicFirst ? QString::fromLatin1(AirTokens::textFamily) : shown.family();
    own.setFamily(ownFamily);
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    own.setFamilies({ownFamily});
#endif
    const QFontMetricsF ownMetrics(own);
    const qreal ownLine = ownMetrics.ascent() + ownMetrics.descent();

    QTextLayout layout(words, shown);
    layout.beginLayout();
    for (QTextLine line = layout.createLine(); line.isValid(); line = layout.createLine()) {
        line.setLineWidth(std::numeric_limits<int>::max() / 4);
    }
    layout.endLayout();
    qreal tallest = 0.0;
    for (const QGlyphRun& run : layout.glyphRuns()) {
        const QRawFont face = run.rawFont();
        tallest = std::max(tallest, face.ascent() + face.descent());
    }
    // Plex Sans at any weight measures as the role's own face: a small difference is rounding, not a taller face.
    return tallest > ownLine + 0.5 ? std::ceil(tallest) : 0.0;
}

QRectF AirLabel::boundingRect() const
{
    return QRectF(0, 0, width, lineHeight());
}

QRectF AirLabel::leadRect() const
{
    if (lead.isEmpty()) {
        return QRectF();
    }
    const QRectF box = boundingRect();
    const qreal leadRoom =
        std::min(QFontMetricsF(font()).horizontalAdvance(lead) + AirTokens::Space::s4, box.width());
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return QRectF(rightToLeft ? box.right() - leadRoom : box.left(), box.top(), leadRoom,
                  box.height());
}

void AirLabel::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;

    const QFont labelFont = font();
    const QFontMetricsF metrics(labelFont);
    painter->setFont(labelFont);
    painter->setPen(paintedColor());
    // As the names in the list: at the start edge of the interface, written in the label's own
    // direction. The alignment is absolute, so the view's painter does not mirror it once more.
    const Qt::Alignment start =
        QStyle::visualAlignment(QGuiApplication::layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    const int flags = static_cast<int>(start) | Qt::TextSingleLine;
    QRectF box = boundingRect();
    if (!lead.isEmpty()) {
        // The lead at the start edge, the text after it and the gap.
        const QRectF leadBox = leadRect();
        AirPaint::ownText(*painter, leadBox.toRect(), flags, lead);
        box.setWidth(box.width() - leadBox.width());
        if (QGuiApplication::layoutDirection() != Qt::RightToLeft) {
            box.moveLeft(leadBox.right());
        }
    }
    const QString shown = metrics.elidedText(text, Qt::ElideRight, box.width());
    AirPaint::ownText(*painter, box.toRect(), flags, shown);
}

QString AirLabel::getText() const
{
    return copied ? text : QString();
}

QString AirLabel::getSpokenText() const
{
    return text;
}

qreal AirLabel::getAscent() const
{
    return QFontMetricsF(font()).ascent();
}

void AirLabel::setBubbleInks(const AirBubble::Inks& inks)
{
    inkColor = inks.ink;
    ink2Color = inks.meta;
    ink3Color = inks.meta;
    update();
}

QColor AirLabel::paintedColor() const
{
    switch (ink) {
    case Ink::Ink:
        break;
    case Ink::Ink2:
        return air().color(ink2Color);
    case Ink::Ink3:
        return air().color(ink3Color);
    case Ink::Tone:
        return air().tone(tone);
    }
    return air().color(inkColor);
}

namespace {
/** The lines an author's name takes before it is cut. */
constexpr int authorLines = 2;
} // namespace

AirAuthorName::AirAuthorName(const QString& name, Ink ink_, int tone_)
    : AirLabel(name, AirTokens::TextRole::Label, ink_, QFont::DemiBold, true, tone_)
    , lines{AirTokens::TextRole::Label, QFont::DemiBold, authorLines,
            QTextOption::WrapAtWordBoundaryOrAnywhere}
{
}

bool AirAuthorName::setRole(const QString& memberRole_)
{
    if (memberRole == memberRole_) {
        return false;
    }
    prepareGeometryChange();
    memberRole = memberRole_;
    wordsChanged();
    update();
    return true;
}

QString AirAuthorName::getRole() const
{
    return memberRole;
}

QString AirAuthorName::drawnWords() const
{
    return words();
}

void AirAuthorName::useChanged(AirTokens::TypeUse use_, const AirStyle::MessageSize& size_)
{
    // Its lines are broken in the type it is drawn in.
    lines.setUse(use_, size_);
    lines.fit(words(), width);
}

QString AirAuthorName::words() const
{
    const QString name = getText();
    return memberRole.isEmpty() ? name : AirStrings::groupAuthorText(name, memberRole);
}

QRectF AirAuthorName::textRect() const
{
    const QRectF box = boundingRect();
    const qreal shown = std::min(lines.width(), box.width());
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return QRectF(rightToLeft ? box.right() - shown : box.left(), box.top(), shown, box.height());
}

void AirAuthorName::setWidth(float width_)
{
    AirLabel::setWidth(width_);
    lines.fit(words(), width);
}

ChatLineContent::Measure AirAuthorName::measureWithin(qreal most)
{
    lines.fit(words(), most);
    Measure measure;
    measure.width = std::min(most, lines.width());
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirAuthorName::boundingRect() const
{
    return QRectF(0, 0, width, std::max(1, lines.lines().size()) * lineHeight());
}

void AirAuthorName::paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
                          QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;
    painter->setFont(font());
    painter->setPen(paintedColor());
    const int flags = static_cast<int>(QStyle::visualAlignment(QGuiApplication::layoutDirection(),
                                                               Qt::AlignLeft | Qt::AlignVCenter))
                      | Qt::TextSingleLine;
    // A name runs as its own letters do; with the role after it, the line is the interface's and
    // the name stands isolated in it.
    const Qt::LayoutDirection interfaceDirection = painter->layoutDirection();
    painter->setLayoutDirection(memberRole.isEmpty() ? AirPaint::ownDirection(getText())
                                                     : QGuiApplication::layoutDirection());
    qreal top = 0.0;
    for (const QString& line : lines.lines()) {
        painter->drawText(QRectF(0, top, width, lineHeight()), flags, line);
        top += lineHeight();
    }
    painter->setLayoutDirection(interfaceDirection);
}

AirPlateLabel::AirPlateLabel(const QString& text_, Ink ink_)
    : AirLabel(text_, AirTokens::TextRole::Caption, ink_, QFont::Medium, false)
    , lines{AirTokens::TextRole::Caption, QFont::Medium, std::numeric_limits<int>::max(),
            QTextOption::WrapAtWordBoundaryOrAnywhere}
{
}

QRectF AirPlateLabel::textRect() const
{
    const QRectF box = boundingRect();
    const qreal shown = std::min(lines.width(), box.width());
    return QRectF(box.left() + (box.width() - shown) / 2, box.top(), shown, box.height());
}

void AirPlateLabel::setWidth(float width_)
{
    AirLabel::setWidth(width_);
    lines.fit(getSpokenText(), width);
}

ChatLineContent::Measure AirPlateLabel::measureWithin(qreal most)
{
    lines.fit(getSpokenText(), most);
    Measure measure;
    measure.width = std::min(most, lines.width());
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirPlateLabel::boundingRect() const
{
    return QRectF(0, 0, width, lines.lines().size() * lineHeight());
}

void AirPlateLabel::paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
                          QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;
    painter->setFont(font());
    painter->setPen(paintedColor());
    const int flags = Qt::AlignCenter | Qt::TextSingleLine;
    qreal top = 0.0;
    for (const QString& line : lines.lines()) {
        AirPaint::ownText(*painter, QRectF(0, top, width, lineHeight()).toRect(), flags, line);
        top += lineHeight();
    }
}

AirForwardLine::AirForwardLine(const QString& words)
    : AirLabel(words, AirTokens::TextRole::Label, Ink::Ink3, -1, false)
{
}

ChatLineContent::Measure AirForwardLine::measureWithin(qreal most)
{
    return getSpokenText().isEmpty() ? Measure() : AirLabel::measureWithin(most);
}

QRectF AirForwardLine::boundingRect() const
{
    return getSpokenText().isEmpty() ? QRectF() : AirLabel::boundingRect();
}

void AirForwardLine::paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
                           QWidget* widget)
{
    if (!getSpokenText().isEmpty()) {
        AirLabel::paint(painter, option, widget);
    }
}

AirMark::AirMark(Air::EntryStatus status_)
    : status{status_}
{
}

void AirMark::setStatus(Air::EntryStatus status_)
{
    if (status == status_) {
        return;
    }
    status = status_;
    update();
}

Air::EntryStatus AirMark::getStatus() const
{
    return status;
}

bool AirMark::isShown() const
{
    return !Air::statusIconName(status).isEmpty();
}

void AirMark::setWidth(float width)
{
    std::ignore = width;
}

QRectF AirMark::boundingRect() const
{
    return QRectF(0, 0, AirTokens::Size::mark, AirTokens::Size::mark);
}

void AirMark::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    const QString icon = Air::statusIconName(status);
    if (icon.isEmpty()) {
        return;
    }

    // kq-st-sending: the faint clock of a message leaving right now.
    const qreal opacity = status == Air::EntryStatus::Sending ? 0.45 : 1.0;
    const qreal dpr = widget ? widget->devicePixelRatioF() : qApp->devicePixelRatio();
    const int size = AirTokens::Size::iconSmall;
    const QPixmap glyph = air().icon(icon, paintedColor(), size, dpr);
    const qreal inset = (AirTokens::Size::mark - size) / 2.0;
    const qreal shownOpacity = painter->opacity();
    painter->setOpacity(shownOpacity * opacity);
    painter->drawPixmap(QPointF(inset, inset), glyph);
    painter->setOpacity(shownOpacity);
}

void AirMark::setBubbleInks(const AirBubble::Inks& inks)
{
    metaColor = inks.meta;
    seenColor = inks.seen;
    transitColor = inks.transit;
    dangerColor = inks.danger;
    update();
}

QColor AirMark::paintedColor() const
{
    switch (status) {
    case Air::EntryStatus::Transit:
        return air().color(transitColor);
    case Air::EntryStatus::Seen:
        return air().color(seenColor);
    case Air::EntryStatus::Failed:
        return air().color(dangerColor);
    case Air::EntryStatus::None:
    case Air::EntryStatus::Sending:
    case Air::EntryStatus::Sent:
    case Air::EntryStatus::Delivered:
        break;
    }
    // KHANDAQ (0.2.57): sent and delivered in the ink of the time beside them, as on the phones, so
    // that only the teal of a message seen stands out. KHANDAQ (30.11.2026): our texts in a group
    // reach them too, never seen (Air::groupTextStatus).
    return air().color(metaColor);
}

AirCallLine::AirCallLine(const QString& text_)
    : text{text_}
{
}

void AirCallLine::setText(const QString& text_)
{
    if (text == text_) {
        return;
    }
    text = text_;
    natural = -1.0;
    update();
}

void AirCallLine::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
}

ChatLineContent::Measure AirCallLine::measureWithin(qreal most)
{
    if (natural < 0) {
        const QFontMetricsF metrics(air().font(AirTokens::TextRole::Body));
        natural = AirTokens::Size::control + AirTokens::Space::s10
                  + std::ceil(metrics.horizontalAdvance(text));
    }
    Measure measure;
    measure.width = std::min(most, natural);
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirCallLine::boundingRect() const
{
    return QRectF(0, 0, width, AirTokens::Size::control);
}

void AirCallLine::reloadTheme()
{
    natural = -1.0;
    update();
}

void AirCallLine::setBubbleInks(const AirBubble::Inks& inks)
{
    colors = inks;
    update();
}

void AirCallLine::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    const QRectF box = boundingRect();
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const int side = AirTokens::Size::control;
    const int glyph = AirTokens::Size::icon;
    const qreal gap = AirTokens::Space::s10;
    const qreal dpr = widget ? widget->devicePixelRatioF() : qApp->devicePixelRatio();
    const QRectF plate(rightToLeft ? box.right() - side : box.left(), box.top(), side, side);
    const bool smooth = painter->testRenderHint(QPainter::Antialiasing);
    painter->setRenderHint(QPainter::Antialiasing, true);
    painter->setPen(Qt::NoPen);
    painter->setBrush(air().color(colors.plate));
    painter->drawRoundedRect(plate, AirTokens::Radius::control, AirTokens::Radius::control);
    painter->setRenderHint(QPainter::Antialiasing, smooth);
    const qreal edge = (side - glyph) / 2.0;
    painter->drawPixmap(plate.topLeft() + QPointF(edge, edge),
                        air().icon(QStringLiteral("phone"), air().color(colors.meta), glyph, dpr));

    const QFont font = air().font(AirTokens::TextRole::Body);
    painter->setFont(font);
    painter->setPen(air().color(colors.ink));
    const QRectF words =
        rightToLeft
            ? QRectF(box.left(), box.top(), box.width() - side - gap, box.height())
            : QRectF(box.left() + side + gap, box.top(), box.width() - side - gap, box.height());
    const QString shown = QFontMetricsF(font).elidedText(text, Qt::ElideRight, words.width());
    const Qt::Alignment start =
        QStyle::visualAlignment(QGuiApplication::layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    painter->drawText(words, static_cast<int>(start) | Qt::TextSingleLine, shown);
}

QString AirCallLine::getText() const
{
    return text;
}

qreal AirCallLine::getAscent() const
{
    return QFontMetricsF(air().font(AirTokens::TextRole::Body)).ascent();
}

namespace {
/** The start edge of the interface as an absolute alignment, so the view does not mirror it again. */
Qt::Alignment startEdge()
{
    return QStyle::visualAlignment(QGuiApplication::layoutDirection(),
                                   Qt::AlignLeft | Qt::AlignVCenter);
}
} // namespace

namespace {
/** The lines of the quoted words before they are cut. */
constexpr int quoteLines = 2;

/** The lock before the note of a private entry: as tall as a line of the caption it stands in. */
constexpr int privateLockSide = AirTokens::Size::iconSmall;
/** The lock and the gap after it. */
constexpr int privateLockRoom = privateLockSide + AirTokens::Space::s4;
/** The lines the note takes before it is cut. */
constexpr int privateLines = 2;
} // namespace

AirReadMore::AirReadMore(bool shown_)
    : shown{shown_}
{
    setAcceptHoverEvents(shown);
}

void AirReadMore::setShown(bool shown_)
{
    if (shown == shown_) {
        return;
    }
    prepareGeometryChange();
    shown = shown_;
    setAcceptHoverEvents(shown);
    if (!shown) {
        unsetCursor();
    }
    update();
}

bool AirReadMore::isShown() const
{
    return shown;
}

QRectF AirReadMore::textRect() const
{
    if (!shown) {
        return QRectF();
    }
    const QRectF box = boundingRect();
    const qreal words =
        std::min<qreal>(std::ceil(QFontMetricsF(readMoreFont()).horizontalAdvance(readMoreWords())),
                        box.width());
    const qreal top = AirTokens::Space::s4;
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return QRectF(rightToLeft ? box.right() - words : box.left(), top, words, box.height() - top);
}

qreal AirReadMore::baseline() const
{
    // As paint() sets it, by the ascent and descent of the one line.
    const QFontMetricsF metrics(readMoreFont());
    const QRectF words = textRect();
    return words.top() + (words.height() - metrics.ascent() - metrics.descent()) / 2.0
           + metrics.ascent();
}

void AirReadMore::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
}

ChatLineContent::Measure AirReadMore::measureWithin(qreal most)
{
    Measure measure;
    if (shown) {
        measure.width = std::min(
            most, std::ceil(QFontMetricsF(readMoreFont()).horizontalAdvance(readMoreWords())));
    }
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirReadMore::boundingRect() const
{
    // 4 px under the words, then a line of the label type.
    return QRectF(0, 0, width,
                  shown ? AirTokens::Space::s4 + air().lineHeight(AirTokens::TextRole::Label) : 0);
}

void AirReadMore::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;
    if (!shown) {
        return;
    }
    painter->setFont(readMoreFont());
    painter->setPen(paintedColor());
    const Qt::Alignment start =
        QStyle::visualAlignment(QGuiApplication::layoutDirection(), Qt::AlignLeft | Qt::AlignVCenter);
    AirPaint::ownText(*painter, textRect().toAlignedRect(),
                      static_cast<int>(start) | Qt::TextSingleLine, readMoreWords());
}

QString AirReadMore::getSpokenText() const
{
    return shown ? readMoreWords() : QString();
}

void AirReadMore::setBubbleInks(const AirBubble::Inks& inks)
{
    color = inks.meta;
    update();
}

QColor AirReadMore::paintedColor() const
{
    return air().color(color);
}

void AirReadMore::hoverMoveEvent(QGraphicsSceneHoverEvent* event)
{
    // A hand over the words only, as over a name that opens a menu.
    if (textRect().contains(event->pos())) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
    }
}

void AirReadMore::hoverLeaveEvent(QGraphicsSceneHoverEvent* event)
{
    std::ignore = event;
    unsetCursor();
}

AirPrivateNote::AirPrivateNote(const QString& note_)
    : note{note_}
    , lines{AirTokens::TextRole::Caption, -1, privateLines, QTextOption::WordWrap}
{
}

void AirPrivateNote::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
    lines.fit(note, width - privateLockRoom);
}

ChatLineContent::Measure AirPrivateNote::measureWithin(qreal most)
{
    lines.fit(note, most - privateLockRoom);
    Measure measure;
    if (!lines.lines().isEmpty()) {
        measure.width = std::min(most, privateLockRoom + lines.width());
    }
    measure.lastLine = measure.width;
    return measure;
}

QRectF AirPrivateNote::boundingRect() const
{
    if (lines.lines().isEmpty()) {
        return QRectF();
    }
    const qreal caption = air().lineHeight(AirTokens::TextRole::Caption);
    return QRectF(0, 0, width, qMax<qreal>(privateLockSide, lines.lines().size() * caption));
}

void AirPrivateNote::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    using namespace AirTokens;
    std::ignore = option;
    if (lines.lines().isEmpty()) {
        return;
    }
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const QColor tint = air().color(Color::Private);
    const qreal dpr = widget ? widget->devicePixelRatioF() : qApp->devicePixelRatio();
    const qreal caption = air().lineHeight(TextRole::Caption);
    const qreal lockX = rightToLeft ? width - privateLockSide : 0;
    painter->drawPixmap(QPointF(lockX, (caption - privateLockSide) / 2.0),
                        air().icon(QStringLiteral("lock"), tint, privateLockSide, dpr));

    painter->setFont(air().font(TextRole::Caption));
    painter->setPen(tint);
    const int room = static_cast<int>(width) - privateLockRoom;
    const int flags = static_cast<int>(startEdge()) | Qt::TextSingleLine;
    qreal y = 0;
    for (const QString& line : lines.lines()) {
        const QRect box(rightToLeft ? 0 : privateLockRoom, static_cast<int>(y), room,
                        static_cast<int>(caption));
        AirPaint::ownText(*painter, box, flags, line);
        y += caption;
    }
}

QString AirPrivateNote::getText() const
{
    return note;
}

QString AirPrivateNote::getSpokenText() const
{
    return note;
}

qreal AirPrivateNote::getAscent() const
{
    return QFontMetricsF(air().font(AirTokens::TextRole::Caption)).ascent();
}

AirQuote::AirQuote(const Air::QuotedAuthor& author_, const QString& preview_)
    : author{author_}
    , name{AirStrings::quotedName(author_)}
    , preview{preview_}
    , nameLine{AirTokens::TextRole::Label, QFont::DemiBold, 1, QTextOption::WordWrap}
    , lines{AirTokens::TextRole::Caption, -1, quoteLines,
            QTextOption::WrapAtWordBoundaryOrAnywhere}
{
    updateHover();
}

bool AirQuote::setQuote(const Air::QuotedAuthor& author_, const QString& preview_)
{
    // The words of the name change with the language too.
    const QString name_ = AirStrings::quotedName(author_);
    if (author != author_) {
        author = author_;
        update();
    }
    if (name == name_ && preview == preview_) {
        return false;
    }
    // KHANDAQ (#102): the bubble may be as wide as the quote.
    const bool shown = !preview.isEmpty() || !preview_.isEmpty();
    prepareGeometryChange();
    name = name_;
    preview = preview_;
    fit(width);
    update();
    updateHover();
    return shown;
}

bool AirQuote::setDeleted(bool deleted_)
{
    if (deleted == deleted_) {
        return false;
    }
    prepareGeometryChange();
    deleted = deleted_;
    fit(width);
    update();
    updateHover();
    return !preview.isEmpty();
}

bool AirQuote::isDeleted() const
{
    return deleted;
}

void AirQuote::setNamed(bool named_)
{
    if (named == named_) {
        return;
    }
    named = named_;
    updateHover();
}

bool AirQuote::leads() const
{
    return !preview.isEmpty() && named && !deleted;
}

int AirQuote::getTone() const
{
    return author.tone;
}

const Air::QuotedAuthor& AirQuote::quotedAuthor() const
{
    return author;
}

QString AirQuote::shownWords() const
{
    // KHANDAQ (28.11.2026): the quote of a place, as every client sends it, shows its name and
    // coordinates. KHANDAQ (inbox #84): one of a voice note by its file's name says "Voice message".
    // KHANDAQ (task 26): one of a video message says so, whatever words its header carries.
    if (deleted) {
        return AirStrings::text(AirStrings::Text::ReplyDeleted);
    }
    return circle ? AirStrings::text(AirStrings::Text::VideoMessage) : AirStrings::shownQuote(preview);
}

bool AirQuote::setCircle(bool circle_, const QString& path)
{
    if (circle == circle_ && circlePath == path) {
        return false;
    }
    const bool roomChanged = circle != circle_;
    prepareGeometryChange();
    circle = circle_;
    if (circlePath != path) {
        circlePath = path;
        circlePicture = QImage();
        circleReadPending = circle && !path.isEmpty();
    }
    fit(width);
    update();
    return roomChanged && !preview.isEmpty();
}

bool AirQuote::quotesCircle() const
{
    return circle;
}

void AirQuote::followMessageSize(const Settings& settings)
{
    prepareGeometryChange();
    sizeSource = &settings;
    size = AirStyle::messageSizeOf(settings);
    nameLine.setUse(AirTokens::TypeUse::QuoteName, size);
    lines.setUse(AirTokens::TypeUse::QuoteText, size);
    fit(width);
    update();
}

void AirQuote::fontChanged(const QFont& font)
{
    std::ignore = font;
    if (sizeSource && AirStyle::messageSizeOf(*sizeSource) != size) {
        followMessageSize(*sizeSource);
    }
}

qreal AirQuote::circleRoom() const
{
    return circle && !deleted ? Air::VideoMessage::quoteSide + AirTokens::Space::s8 : 0.0;
}

void AirQuote::updateHover()
{
    setAcceptHoverEvents(leads());
    if (!leads()) {
        unsetCursor();
    }
}

void AirQuote::hoverMoveEvent(QGraphicsSceneHoverEvent* event)
{
    if (leads() && boundingRect().contains(event->pos())) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
    }
}

void AirQuote::hoverLeaveEvent(QGraphicsSceneHoverEvent* event)
{
    std::ignore = event;
    unsetCursor();
}

void AirQuote::fit(qreal most)
{
    const qreal room = most - 2 * AirTokens::Space::s8 - circleRoom();
    plateWidth = 0;
    if (preview.isEmpty() || room < 1) {
        return;
    }
    nameLine.fit(name, room);
    lines.fit(shownWords(), room);
    if (!lines.lines().isEmpty()) {
        plateWidth = std::min(most, std::max(nameLine.width(), lines.width())
                                        + 2 * AirTokens::Space::s8 + circleRoom());
    }
}

void AirQuote::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
    fit(width);
}

ChatLineContent::Measure AirQuote::measureWithin(qreal most)
{
    prepareGeometryChange();
    fit(most);
    Measure measure;
    measure.width = plateWidth;
    measure.lastLine = plateWidth;
    return measure;
}

QRectF AirQuote::boundingRect() const
{
    using namespace AirTokens;
    if (plateWidth <= 0) {
        return QRectF();
    }
    const qreal words = Space::s4 + nameLine.lineHeight() + Space::s2
                        + lines.lines().size() * lines.lineHeight() + Space::s4;
    // KHANDAQ (task 26): the small circle of a video message fits in it.
    const qreal round = circleRoom() > 0 ? Space::s4 + Air::VideoMessage::quoteSide + Space::s4 : 0.0;
    return QRectF(0, 0, plateWidth, std::max(words, round));
}

void AirQuote::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    using namespace AirTokens;
    std::ignore = option;
    std::ignore = widget;
    if (plateWidth <= 0) {
        return;
    }
    const QRectF plate = boundingRect();
    painter->save();
    painter->setRenderHint(QPainter::Antialiasing);
    AirPaint::box(*painter, plate, Radius::small, air().color(colors.plate), QColor());
    painter->restore();

    // KHANDAQ (task 26): a video message is quoted as a small circle at the start, its first
    // picture once it is read, never mirrored.
    const qreal round = circleRoom();
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    if (round > 0) {
        readCirclePicture(widget ? widget->devicePixelRatioF() : qApp->devicePixelRatio());
        const qreal side = Air::VideoMessage::quoteSide;
        const QRectF disc(rightToLeft ? plate.width() - Space::s8 - side : Space::s8, Space::s4,
                          side, side);
        painter->save();
        painter->setRenderHint(QPainter::Antialiasing);
        painter->setRenderHint(QPainter::SmoothPixmapTransform);
        QPainterPath clip;
        clip.addEllipse(disc);
        painter->setClipPath(clip);
        painter->fillRect(disc, air().color(Color::Sunken));
        if (!circlePicture.isNull()) {
            const qreal cut = std::min(circlePicture.width(), circlePicture.height());
            painter->drawImage(disc, circlePicture,
                               QRectF((circlePicture.width() - cut) / 2,
                                      (circlePicture.height() - cut) / 2, cut, cut));
        }
        painter->restore();
    }
    const int start = Space::s8 + static_cast<int>(rightToLeft ? 0 : round);
    const int room = static_cast<int>(plate.width() - 2 * Space::s8 - round);
    const int flags = static_cast<int>(startEdge()) | Qt::TextSingleLine;
    int y = Space::s4;
    painter->setFont(nameLine.font());
    painter->setPen(nameColor());
    const int label = nameLine.lineHeight();
    for (const QString& line : nameLine.lines()) {
        AirPaint::ownText(*painter, QRect(start, y, room, label), flags, line);
    }
    y += label + Space::s2;
    painter->setFont(lines.font());
    painter->setPen(air().color(colors.ink));
    const int caption = lines.lineHeight();
    for (const QString& line : lines.lines()) {
        AirPaint::ownText(*painter, QRect(start, y, room, caption), flags, line);
        y += caption;
    }
}

void AirQuote::readCirclePicture(qreal ratio)
{
    if (!circleReadPending) {
        return;
    }
    circleReadPending = false;
    if (!circleRead) {
        circleRead = new QFutureWatcher<QImage>(this);
        connect(circleRead, &QFutureWatcher<QImage>::finished, this, [this] {
            const QFuture<QImage> read = circleRead->future();
            if (read.resultCount() > 0 && circle) {
                circlePicture = read.result();
                update();
            }
        });
    }
    const QString path = circlePath;
    const int pixels = static_cast<int>(std::ceil(Air::VideoMessage::quoteSide * std::max(1.0, ratio)));
    // Off the main thread, as an entry reads its file (Air::fileReads).
    circleRead->setFuture(QtConcurrent::run(&Air::fileReads(), [path, pixels]() {
        return AirVideoFrame::firstPicture(path, QSize(pixels * 2, pixels * 2)).image;
    }));
}

QString AirQuote::getSpokenText() const
{
    return preview.isEmpty() ? QString() : AirStrings::spokenQuote(author, shownWords());
}

qreal AirQuote::getAscent() const
{
    return QFontMetricsF(nameLine.font()).ascent();
}

void AirQuote::setBubbleInks(const AirBubble::Inks& inks)
{
    colors = inks;
    update();
}

QColor AirQuote::nameColor() const
{
    if (author.tone < 0) {
        return air().color(colors.meta);
    }
    return nameInInk ? air().color(colors.ink) : air().tone(author.tone);
}

void AirQuote::setNameInInk(bool inInk)
{
    if (nameInInk != inInk) {
        nameInInk = inInk;
        update();
    }
}

AirEntryNotes::AirEntryNotes(const Air::EntryMarks& marks, const SmileyPack* smileys_)
    : smileys{smileys_}
{
    setNotes(marks);
}

bool AirEntryNotes::setNotes(const Air::EntryMarks& marks)
{
    edited = marks.edited;
    if (reactions == marks.reactions) {
        return false;
    }
    prepareGeometryChange();
    reactions = marks.reactions;
    shown.clear();
    for (const Air::Reaction& reaction : reactions) {
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): a reaction the rules hide is not drawn, nor counted.
        if (!EmojiShown::offered(reaction.emoji)) {
            continue;
        }
        const int people = reaction.actors.size();
        shown.append({reaction.emoji, pictureOf(reaction.emoji),
                      people > 1 ? AirStrings::appNumber(people) : QString(),
                      reaction.actors.contains(Air::ownReactionActor()), 0.0, 0.0, 0.0});
    }
    measureChips();
    flow(width);
    update();
    return true;
}

void AirEntryNotes::setOwn(bool ours)
{
    if (own == ours) {
        return;
    }
    own = ours;
    update();
}

QIcon AirEntryNotes::pictureOf(const QString& emoji) const
{
    return smileys ? smileys->pictureOf(emoji) : QIcon();
}

void AirEntryNotes::measureChips()
{
    for (Shown& reaction : shown) {
        reaction.emojiWidth = reactionEmojiWidth(reaction.emoji, !reaction.picture.isNull());
        reaction.countWidth = reactionCountWidth(reaction.count);
        reaction.width = reactionChipPadding + reaction.emojiWidth + reaction.countWidth
                         + reactionChipPadding;
    }
    flowedRoom = -1;
}

void AirEntryNotes::flow(qreal room)
{
    // In a room between the widest row and the one they were put in, they stand as they stood.
    if (flowedRoom >= 0 && room <= flowedRoom
        && (rows.isEmpty() || *std::max_element(rows.cbegin(), rows.cend()) <= room)) {
        return;
    }
    flowedRoom = room;
    spots.clear();
    rows.clear();
    for (const Shown& reaction : shown) {
        if (rows.isEmpty() || rows.last() + reactionChipGap + reaction.width > room) {
            spots.append({rows.size(), 0.0});
            rows.append(reaction.width);
        } else {
            spots.append({rows.size() - 1, rows.last() + reactionChipGap});
            rows.last() += reactionChipGap + reaction.width;
        }
    }
}

qreal AirEntryNotes::height() const
{
    // KHANDAQ (owner, 28.11.2026): "edited" takes no line here any more: it stands before the
    // time, at the end of the entry.
    return rows.isEmpty() ? 0
                          : reactionChipsTop + rows.size() * reactionChipHeight()
                                + (rows.size() - 1) * reactionChipGap;
}

void AirEntryNotes::setWidth(float width_)
{
    prepareGeometryChange();
    width = static_cast<qreal>(width_);
    flow(width);
}

ChatLineContent::Measure AirEntryNotes::measureWithin(qreal most)
{
    prepareGeometryChange();
    flow(most);
    Measure measure;
    if (!rows.isEmpty()) {
        measure.width = std::min(most, *std::max_element(rows.cbegin(), rows.cend()));
    }
    measure.lastLine = measure.width;
    return measure;
}

void AirEntryNotes::reloadTheme()
{
    prepareGeometryChange();
    measureChips();
    flow(width);
    update();
}

QRectF AirEntryNotes::boundingRect() const
{
    const qreal total = height();
    return total > 0 ? QRectF(0, 0, width, total) : QRectF();
}

QVector<QRectF> AirEntryNotes::plates() const
{
    QVector<QRectF> result;
    result.reserve(spots.size());
    for (int i = 0; i < spots.size(); ++i) {
        result.append(plateAt(i));
    }
    return result;
}

QRectF AirEntryNotes::plateAt(int index) const
{
    const Spot& spot = spots.at(index);
    const qreal chipWidth = shown.at(index).width;
    const int chipHeight = reactionChipHeight();
    const qreal start = spot.start + (own ? width - rows.at(spot.row) : 0.0);
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return QRectF(rightToLeft ? width - start - chipWidth : start,
                  reactionChipsTop + spot.row * (chipHeight + reactionChipGap), chipWidth,
                  chipHeight);
}

void AirEntryNotes::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    using namespace AirTokens;
    std::ignore = option;
    std::ignore = widget;
    if (!spots.isEmpty()) {
        const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
        painter->save();
        painter->setRenderHint(QPainter::Antialiasing, true);
        for (int i = 0; i < spots.size(); ++i) {
            const Shown& reaction = shown.at(i);
            const QRectF plate = plateAt(i);
            const QColor ink =
                air().color(reaction.ours ? Color::BubbleOwnInk : Color::BubbleOtherInk);
            AirPaint::box(*painter, plate, plate.height() / 2,
                          air().color(reaction.ours ? Color::BubbleOwn : Color::BubbleOther),
                          QColor());
            // The emoji at the start edge of the plate, the count after it.
            const qreal emojiWidth = reaction.emojiWidth;
            const qreal countWidth = reaction.countWidth;
            const qreal emojiX = rightToLeft ? plate.right() - reactionChipPadding - emojiWidth
                                             : plate.left() + reactionChipPadding;
            const QRectF emojiBox(emojiX, plate.top(), emojiWidth, plate.height());
            if (!reaction.picture.isNull()) {
                const QRect pictureBox(qRound(emojiBox.center().x() - reactionEmojiSide / 2.0),
                                       qRound(plate.center().y() - reactionEmojiSide / 2.0),
                                       reactionEmojiSide, reactionEmojiSide);
                reaction.picture.paint(painter, pictureBox);
            } else {
                // A colour glyph takes no pen; a font without one draws it in ink.
                painter->setFont(reactionEmojiFont());
                painter->setPen(ink);
                painter->drawText(emojiBox, Qt::AlignCenter | Qt::TextSingleLine, reaction.emoji);
            }
            if (countWidth > 0) {
                const qreal numberWidth = countWidth - Space::s4;
                const qreal countX = rightToLeft ? emojiBox.left() - countWidth : emojiBox.right() + Space::s4;
                painter->setFont(reactionCountFont());
                painter->setPen(ink);
                painter->drawText(QRectF(countX, plate.top(), numberWidth, plate.height()),
                                  Qt::AlignAbsolute | Qt::AlignLeft | Qt::AlignVCenter | Qt::TextSingleLine,
                                  reaction.count);
            }
        }
        painter->restore();
    }
}

QString AirEntryNotes::getSpokenText() const
{
    Air::EntryMarks marks;
    // KHANDAQ (task 27): the reactions drawn, never one the rules hide.
    for (const Air::Reaction& reaction : reactions) {
        if (EmojiShown::offered(reaction.emoji)) {
            marks.reactions.append(reaction);
        }
    }
    return AirStrings::spokenNotes(edited, marks.reactionsText());
}

qreal AirEntryNotes::getAscent() const
{
    return QFontMetricsF(air().font(AirTokens::TextRole::Label)).ascent();
}
