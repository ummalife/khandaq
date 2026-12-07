/*
    Copyright © 2014-2019 by The qTox Project Contributors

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

#include "chatline.h"
#include "airbubbleitem.h"
#include "airtileitem.h"
#include "chatlinecontent.h"
#include "content/airlabel.h"
#include "content/airsystemline.h"
#include "content/text.h"

#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QDebug>
#include <QGraphicsScene>
#include <QGuiApplication>
#include <QStringList>
#include <QTransform>

#include <algorithm>
#include <cmath>

namespace {
/** What a line stands on, behind the selection (-1) and the contents. */
constexpr qreal bubbleZ = -2.0;
/** Over a picture, which is a content (0): the veil, the plate of the meta, the meta. */
constexpr qreal veilZ = 0.2;
constexpr qreal mediaPlateZ = 0.25;
constexpr qreal mediaMetaZ = 0.5;
/** How far the selected fill of a large emoji goes around it: as a bubble over its words. */
constexpr qreal emojiEdge = AirTokens::Space::s6;
/** The room between the edges of a service plate and its words. */
constexpr qreal platePadding = AirTokens::Space::s10;
constexpr qreal plateEdge = AirTokens::Space::s4;
/** The room between the edges of the plate over a picture and the meta, and around that plate. */
constexpr qreal mediaPadding = AirTokens::Space::s6;
constexpr qreal mediaEdge = AirTokens::Space::s2;
constexpr qreal mediaMargin = AirTokens::Space::s6;
/**
 * How far the bubble of a caption reaches into the one of its photo: at a scale of the interface
 * that is no whole number their edges would show the ground between them.
 */
constexpr qreal captionOverlap = 1.0;
/** The tile beside a bubble, among the contents. */
constexpr qreal tileZ = 0.0;

/** How a line stands in the log (AirBubble::gapBetween). */
AirBubble::Stands standsOf(ChatLine::Layout layout)
{
    switch (layout) {
    case ChatLine::Layout::AirDay:
    case ChatLine::Layout::AirUnread:
        return AirBubble::Stands::Mark;
    case ChatLine::Layout::AirSystem:
        return AirBubble::Stands::Service;
    case ChatLine::Layout::AirEntry:
    case ChatLine::Layout::Columns:
        break;
    }
    return AirBubble::Stands::Bubble;
}
} // namespace

struct ChatLine::Meta
{
    AirLabel* time = nullptr;
    /** Null while it shows no glyph. */
    AirMark* mark = nullptr;
    qreal timeWidth = 0;
    qreal timeHeight = 0;
    qreal width = 0;
    qreal height = 0;
};

ChatLine::ChatLine()
{
}

ChatLine::~ChatLine()
{
    for (ChatLineContent* c : content) {
        if (c->scene())
            c->scene()->removeItem(c);

        delete c;
    }
    for (QGraphicsItem* const item : ownItems()) {
        dropItem(item);
    }
}

std::array<QGraphicsItem*, 4> ChatLine::ownItems() const
{
    return {{bubble, plate, veil, tile}};
}

void ChatLine::dropItem(QGraphicsItem* item)
{
    if (item && item->scene()) {
        item->scene()->removeItem(item);
    }
    delete item;
}

void ChatLine::joinScene(QGraphicsItem* item) const
{
    if (!content.isEmpty() && content.first()->scene()) {
        content.first()->scene()->addItem(item);
    }
    if (isMoved()) {
        drawMoved(item);
    }
}

void ChatLine::visibilityChanged(bool visible)
{
    if (isVisible != visible) {
        for (ChatLineContent* c : content)
            c->visibilityChanged(visible);
    }

    isVisible = visible;
}

ChatLineContent* ChatLine::getContent(int col) const
{
    if (col < content.size() && col >= 0)
        return content[col];

    return nullptr;
}

ChatLineContent* ChatLine::getContent(QPointF scenePos) const
{
    for (ChatLineContent* c : content) {
        // KHANDAQ (#102): a part that is not shown keeps the place it had.
        if (c->isVisible() && c->sceneBoundingRect().contains(scenePos))
            return c;
    }

    return nullptr;
}

void ChatLine::removeFromScene()
{
    for (ChatLineContent* c : content) {
        if (c->scene())
            c->scene()->removeItem(c);
    }
    for (QGraphicsItem* const item : ownItems()) {
        if (item && item->scene()) {
            item->scene()->removeItem(item);
        }
    }
}

void ChatLine::addToScene(QGraphicsScene* scene)
{
    if (!scene)
        return;

    for (ChatLineContent* c : content)
        scene->addItem(c);
    for (QGraphicsItem* const item : ownItems()) {
        if (item) {
            scene->addItem(item);
        }
    }
}

void ChatLine::setVisible(bool visible)
{
    for (ChatLineContent* c : content)
        c->setVisible(visible);
    for (QGraphicsItem* const item : ownItems()) {
        if (item) {
            item->setVisible(visible && !collapsed);
        }
    }
}

void ChatLine::selectionCleared()
{
    for (ChatLineContent* c : content)
        c->selectionCleared();
}

void ChatLine::selectionFocusChanged(bool focusIn)
{
    for (ChatLineContent* c : content)
        c->selectionFocusChanged(focusIn);
}

void ChatLine::fontChanged(const QFont& font)
{
    for (ChatLineContent* c : content)
        c->fontChanged(font);
}

void ChatLine::reloadTheme()
{
    for (ChatLineContent* c : content) {
        c->reloadTheme();
    }
    for (QGraphicsItem* const item : ownItems()) {
        if (item) {
            item->update();
        }
    }
}

int ChatLine::getColumnCount()
{
    return content.size();
}

QString ChatLine::spokenText() const
{
    QStringList words;
    for (const ChatLineContent* const column : content) {
        const QString text = column->getSpokenText().simplified();
        if (!text.isEmpty()) {
            words.append(text);
        }
    }
    return words.join(QStringLiteral(", "));
}

void ChatLine::updateBBox()
{
    bbox.setHeight(0);
    bbox.setWidth(width);

    for (ChatLineContent* c : content)
        bbox.setHeight(qMax(c->sceneBoundingRect().top() - bbox.top() + c->sceneBoundingRect().height(),
                            bbox.height()));
}

QRectF ChatLine::sceneBoundingRect() const
{
    return bbox;
}

void ChatLine::addColumn(ChatLineContent* item, ColumnFormat fmt)
{
    if (!item)
        return;

    format.push_back(fmt);
    content.push_back(item);
    item->setIndex(0, content.size() -1 );
}

void ChatLine::setEntryParts(int quote, int notes)
{
    quoteColumn = quote;
    notesColumn = notes;
}

ChatLineContent* ChatLine::quotePart() const
{
    return quoteColumn >= 0 ? getContent(quoteColumn) : nullptr;
}

ChatLineContent* ChatLine::notesPart() const
{
    return notesColumn >= 0 ? getContent(notesColumn) : nullptr;
}

void ChatLine::setPrivatePart(int note)
{
    privateColumn = note;
}

ChatLineContent* ChatLine::privatePart() const
{
    return privateColumn >= 0 ? getContent(privateColumn) : nullptr;
}

void ChatLine::setForwardPart(int line)
{
    forwardColumn = line;
}

ChatLineContent* ChatLine::forwardPart() const
{
    return forwardColumn >= 0 ? getContent(forwardColumn) : nullptr;
}

bool ChatLine::setBubble(AirBubble::Fill fill_, bool own_)
{
    const bool made = !bubble;
    if (!made && fill == fill_ && own == own_) {
        return false;
    }
    fill = fill_;
    own = own_;
    if (made) {
        bubble = new AirBubbleItem(bubbleZ);
        bubble->setVisible(!collapsed);
        joinScene(bubble);
    }
    inkBubble();
    return true;
}

void ChatLine::inkBubble()
{
    const AirBubble::Inks inks = AirBubble::inksOf(fill);
    // A large emoji stands on nothing until it is selected; so does a circle, but for the plate of
    // what stands over it (task 26).
    bubble->setFill(inks.fill, inks.selected, !largeEmoji && (!circleEntry || circleHeaded));
    for (ChatLineContent* const part : content) {
        part->setBubbleInks(inks);
    }
    inkMeta();
}

void ChatLine::inkMeta()
{
    const bool overPicture = metaGround == MetaGround::MediaPlate;
    const AirBubble::Inks inks =
        overPicture                              ? AirBubble::mediaInks()
        : metaGround == MetaGround::ServicePlate ? AirBubble::serviceInks()
                                                 : AirBubble::inksOf(fill);
    for (ChatLineContent* const part : {getContent(2), getContent(3)}) {
        if (qobject_cast<AirLabel*>(part) || qobject_cast<AirMark*>(part)) {
            part->setBubbleInks(inks);
            part->setZValue(overPicture ? mediaMetaZ : 0.0);
        }
    }
}

void ChatLine::setMetaGround(MetaGround ground)
{
    if (metaGround == ground) {
        return;
    }
    metaGround = ground;
    inkMeta();
    if (ground == MetaGround::Bubble) {
        dropItem(plate);
        plate = nullptr;
    } else if (ground == MetaGround::MediaPlate) {
        makePlate(AirBubble::mediaInks(), mediaPlateZ);
    } else {
        makePlate(AirBubble::serviceInks(), bubbleZ);
    }
}

void ChatLine::makePlate(const AirBubble::Inks& inks, qreal z)
{
    if (!plate) {
        plate = new AirBubbleItem(z);
        joinScene(plate);
    }
    // It keeps its colour while the entry is selected.
    plate->setFill(inks.fill, inks.selected);
    plate->setZValue(z);
}

void ChatLine::setVeiled(bool veiled)
{
    if (veiled == (veil != nullptr)) {
        return;
    }
    if (!veiled) {
        dropItem(veil);
        veil = nullptr;
        return;
    }
    veil = new AirBubbleItem(veilZ);
    veil->setFill(AirTokens::Color::Scrim, AirTokens::Color::Scrim, false);
    if (bubble) {
        veil->setHeld(bubble->isHeld());
        veil->setLight(bubble->light());
    }
    joinScene(veil);
}

void ChatLine::setLargeEmoji(bool large)
{
    if (largeEmoji == large) {
        return;
    }
    largeEmoji = large;
    if (bubble) {
        inkBubble();
    }
}

bool ChatLine::isLargeEmoji() const
{
    return largeEmoji;
}

void ChatLine::setCircle(bool circle)
{
    if (circleEntry == circle) {
        return;
    }
    circleEntry = circle;
    if (bubble) {
        inkBubble();
    }
}

bool ChatLine::isCircle() const
{
    return circleEntry;
}

AirBubble::Fill ChatLine::bubbleFill() const
{
    return fill;
}

bool ChatLine::isOwn() const
{
    return own;
}

bool ChatLine::setRunPlace(const AirBubble::Place& place)
{
    const bool changed = run.joinsAbove != place.joinsAbove || run.joinsBelow != place.joinsBelow
                         || run.gapAbove != place.gapAbove || run.corners != place.corners;
    run = place;
    return changed;
}

const AirBubble::Place& ChatLine::runPlace() const
{
    return run;
}

qreal ChatLine::gapUnder(const ChatLine& above) const
{
    if (standsUnderPhoto()) {
        return 0.0;
    }
    return AirBubble::gapBetween(standsOf(above.lineLayout), standsOf(lineLayout), run.joinsAbove);
}

bool ChatLine::setCaptionBelow(bool below, bool tellsMark)
{
    if (captionBelow == below && captionTellsMark == tellsMark) {
        return false;
    }
    captionBelow = below;
    captionTellsMark = tellsMark;
    return true;
}

bool ChatLine::setCaptionOfAbove(bool caption)
{
    if (captionOfAbove == caption) {
        return false;
    }
    captionOfAbove = caption;
    return true;
}

void ChatLine::followPhoto(const ChatLine* above)
{
    photoWidth = captionOfAbove && above && above->goesOnInCaption() ? above->bubbleRect().width()
                                                                     : 0.0;
}

bool ChatLine::goesOnInCaption() const
{
    return goesOn;
}

bool ChatLine::standsUnderPhoto() const
{
    return photoWidth > 0;
}

bool ChatLine::showsAt(QPointF scenePos) const
{
    return bubbleRect().contains(scenePos)
           || (plate && plate->isVisible() && plate->box().contains(scenePos))
           || getContent(scenePos) != nullptr;
}

void ChatLine::setMessageScale(qreal scale)
{
    messageScale = scale;
}

bool ChatLine::setTileColumn(bool kept)
{
    if (tileColumn == kept) {
        return false;
    }
    tileColumn = kept;
    return true;
}

bool ChatLine::setTileShown(bool shown)
{
    if (shown == (tile != nullptr)) {
        return false;
    }
    if (shown) {
        tile = new AirTileItem(tileZ);
        tile->setVisible(!collapsed);
        joinScene(tile);
    } else {
        dropItem(tile);
        tile = nullptr;
    }
    return true;
}

AirTileItem* ChatLine::tileItem() const
{
    return tile;
}

QRectF ChatLine::bubbleRect() const
{
    return bubble && !collapsed ? bubble->box() : QRectF();
}

const AirBubbleItem* ChatLine::bubbleItem() const
{
    return bubble;
}

const AirBubbleItem* ChatLine::plateItem() const
{
    return plate;
}

const AirBubbleItem* ChatLine::veilItem() const
{
    return veil;
}

void ChatLine::setLight(qreal level)
{
    if (bubble) {
        bubble->setLight(level);
    }
    if (veil) {
        veil->setLight(level);
    }
}

qreal ChatLine::light() const
{
    return bubble ? bubble->light() : 0.0;
}

void ChatLine::setMenuTint(bool tinted)
{
    heldForMenu = tinted;
    holdBubble();
}

void ChatLine::setChosen(bool chosen)
{
    heldForChoice = chosen;
    holdBubble();
}

void ChatLine::holdBubble()
{
    for (AirBubbleItem* const item : {bubble, veil}) {
        if (item) {
            item->setHeld(heldForMenu || heldForChoice);
        }
    }
}

void ChatLine::setMorePart(int more)
{
    moreColumn = more;
}

ChatLineContent* ChatLine::morePart() const
{
    return moreColumn >= 0 ? getContent(moreColumn) : nullptr;
}

void ChatLine::replaceContent(int col, ChatLineContent* lineContent)
{
    if (col >= 0 && col < content.size() && lineContent) {
        QGraphicsScene* scene = content[col]->scene();
        delete content[col];

        content[col] = lineContent;
        lineContent->setIndex(row, col);
        if (bubble) {
            lineContent->setBubbleInks(AirBubble::inksOf(fill));
            inkMeta();
        }

        if (scene)
            scene->addItem(content[col]);
        if (isMoved()) {
            drawMoved(content[col]);
        }

        layout(width, bbox.topLeft());
        content[col]->visibilityChanged(isVisible);
        content[col]->update();
    }
}

void ChatLine::setLayout(Layout layout_)
{
    lineLayout = layout_;
}

ChatLine::Layout ChatLine::getLayout() const
{
    return lineLayout;
}

bool ChatLine::setAuthorShown(bool shown)
{
    if (authorShown == shown) {
        return false;
    }
    authorShown = shown;
    return true;
}

bool ChatLine::isAuthorShown() const
{
    return authorShown;
}

bool ChatLine::setCollapsed(bool collapsed_)
{
    if (collapsed == collapsed_) {
        return false;
    }
    collapsed = collapsed_;
    return true;
}

bool ChatLine::isCollapsed() const
{
    return collapsed;
}

qreal ChatLine::leftOf(qreal start, qreal partWidth) const
{
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    return rightToLeft ? bbox.left() + width - start - partWidth : bbox.left() + start;
}

qreal ChatLine::placePart(ChatLineContent* part, qreal start, qreal top, qreal partWidth)
{
    part->setWidth(static_cast<float>(partWidth));
    // A part may come out narrower than its room; it stands at the start edge.
    const QRectF box = part->boundingRect();
    part->setVisible(box.height() > 0);
    part->setPos(leftOf(start, box.width()), bbox.top() + top);
    return box.height();
}

/**
 * @brief Places a line of the log: an entry in its bubble, or the words of a line nobody wrote. A
 * collapsed line takes no room and shows nothing. What starts an edge starts the start edge of the
 * interface, the left one in left-to-right languages.
 */
void ChatLine::layoutAir(QPointF scenePos)
{
    bbox.setTopLeft(scenePos);
    bbox.setWidth(width);

    if (collapsed) {
        for (ChatLineContent* c : content) {
            c->setVisible(false);
            c->setPos(scenePos);
        }
        for (QGraphicsItem* const item : ownItems()) {
            if (item) {
                item->setVisible(false);
            }
        }
        bbox.setHeight(0);
        goesOn = false;
        return;
    }

    switch (lineLayout) {
    case Layout::AirDay:
    case Layout::AirUnread:
        layoutWords(0);
        break;
    case Layout::AirSystem:
        layoutWords(1);
        break;
    case Layout::AirEntry:
        layoutEntry();
        break;
    case Layout::Columns:
        break;
    }
}

/**
 * @brief Places a line nobody wrote, a day, the unread mark or a service line (DESIGN.md,
 * "Bubbles"): its words on a plate in the middle of the column, at most as wide as the widest
 * bubble.
 */
void ChatLine::layoutWords(int column)
{
    const AirBubble::Column logColumn = AirBubble::columnOf(width);
    const qreal widest = AirBubble::widestOf(logColumn.width, messageScale, 0.0);
    for (int i = 0; i < content.size(); ++i) {
        if (i != column) {
            content[i]->setVisible(false);
        }
    }
    ChatLineContent* const words = content[column];
    const qreal wordsWidth = words->measureWithin(qMax(0.0, widest - 2 * platePadding)).width;
    const qreal plateWidth = wordsWidth + 2 * platePadding;
    // On a whole pixel, which keeps its edges sharp.
    const qreal start = logColumn.start + std::floor((logColumn.width - plateWidth) / 2);
    const qreal wordsHeight = placePart(words, start + platePadding, plateEdge, wordsWidth);
    bbox.setHeight(wordsHeight > 0 ? wordsHeight + 2 * plateEdge : 0.0);

    makePlate(AirBubble::serviceInks(), bubbleZ);
    plate->setBox(QRectF(leftOf(start, plateWidth), bbox.top(), plateWidth, bbox.height()),
                  AirBubble::sameCorners(AirTokens::Radius::bubble));
    plate->setVisible(wordsHeight > 0);
}

ChatLine::Meta ChatLine::measureMeta() const
{
    Meta meta;
    meta.time = qobject_cast<AirLabel*>(content[2]);
    if (meta.time) {
        meta.timeWidth = std::ceil(meta.time->naturalWidth());
        meta.timeHeight = meta.time->boundingRect().height();
    }
    auto* const mark = qobject_cast<AirMark*>(getContent(3));
    meta.mark = mark && mark->isShown() ? mark : nullptr;
    const qreal markWidth = meta.mark ? AirTokens::Size::mark : 0.0;
    const qreal gap = meta.timeWidth > 0 && meta.mark ? AirTokens::Space::s4 : 0.0;
    meta.width = meta.timeWidth + gap + markWidth;
    meta.height = qMax(meta.timeHeight, markWidth);
    return meta;
}

void ChatLine::placeMeta(const Meta& meta, qreal start, qreal top)
{
    // The time and the mark stand in the middle of the meta's height.
    if (meta.time) {
        placePart(meta.time, start, top + (meta.height - meta.timeHeight) / 2, meta.timeWidth);
    } else if (auto* const time = qobject_cast<AirLabel*>(content[2])) {
        time->setVisible(false);
    }
    const qreal markSide = AirTokens::Size::mark;
    if (meta.mark) {
        placePart(meta.mark, start + meta.width - markSide, top + (meta.height - markSide) / 2,
                  markSide);
    } else if (auto* const mark = qobject_cast<AirMark*>(getContent(3))) {
        mark->setVisible(false);
    }
}

/**
 * @brief Places an entry in its bubble (DESIGN.md, "Bubbles"): in the column of the log, ours at
 * its end edge, theirs at its start edge, after the column of the tile in a group; as wide as what
 * it holds, at most the widest bubble. Inside, 12 px from the sides and 6 from the top and the
 * bottom: the author of a run, the note of a private message, the quote of a reply, the text, Read
 * more; the reactions under the bubble.
 *
 * KHANDAQ (owner, 28.11.2026): the meta, "edited" and the time (content 2) and then the mark of
 * ours (content 3) 4 px apart, stands at the end edge: on the last line of the text, on its
 * baseline, when that line leaves 8 px and the meta free within the widest bubble; else on a line
 * of its own right under the text. Read more shares its line with it by the same rule. A body that
 * is not words (a file, a call, a place) keeps 8 px clear of the meta, which stands at its foot.
 *
 * KHANDAQ (#102): a large emoji stands without a bubble, the author over it, the meta on a plate
 * 2 px under it, at its end edge; a plate wider than the emoji of someone else starts with it.
 *
 * KHANDAQ (#102): a picture fills its bubble from edge to edge, which is as wide as it, and is cut
 * by its corners; only what stands over it and under it keeps the padding. With nothing under it
 * the meta stands over it, on a plate 6 px from its bottom and end edges. The caption of a photo
 * the client pairs with it (setCaptionBelow) goes on in its bubble, as wide as that, with the meta
 * of both.
 */
void ChatLine::layoutEntry()
{
    if (circleEntry) {
        layoutCircle();
        return;
    }
    using namespace AirTokens;
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const AirBubble::Column column = AirBubble::columnOf(width);
    const qreal tileRoom = tileColumn ? AirBubble::tileRoom() : 0.0;
    const qreal widest = AirBubble::widestOf(column.width, messageScale, tileRoom);

    ChatLineContent* const body = content[1];
    auto* const text = qobject_cast<Text*>(body);
    const bool emoji = largeEmoji && text;
    if (text) {
        text->setEmojiSide(emoji ? qRound(Size::emojiDesk * messageScale) : 0);
    }
    const bool pictured = body->picture().height > 0;
    ChatLineContent* const notes = notesPart();
    // The chips of reactions under a photo would stand between it and its caption.
    goesOn = captionBelow && pictured && !(notes && notes->boundingRect().height() > 0);
    const bool captioned = standsUnderPhoto();

    const Meta meta = goesOn && captionTellsMark ? Meta() : measureMeta();
    const qreal metaRoom = meta.width > 0 ? Space::s8 + meta.width : 0.0;
    const qreal side = emoji ? 0 : Space::s12;
    const qreal edge = emoji ? 0 : Space::s6;
    const qreal outerMost = captioned ? photoWidth : widest;
    const qreal innerMost = qMax(0.0, outerMost - 2 * side);

    // How wide the bubble is inside: as wide as any part of it needs, at most innerMost.
    auto* const more = qobject_cast<AirReadMore*>(morePart());
    const bool moreShown = text && more && more->isShown();
    const ChatLineContent::Measure words = body->measureWithin(pictured ? outerMost : innerMost);
    AirBubble::Fit fit;
    if (emoji) {
        fit.inner = words.width;
        fit.metaShares = false;
    } else if (pictured) {
        fit.inner = qMax(0.0, words.width - 2 * side);
        fit.metaShares = words.runsWithInterface && words.lastLine + metaRoom <= fit.inner;
    } else if (moreShown) {
        const qreal moreWidth = more->measureWithin(innerMost).width;
        fit = AirBubble::fitText(qMax(words.width, moreWidth), moreWidth, true, meta.width,
                                 innerMost);
    } else if (text) {
        fit = AirBubble::fitText(words.width, words.lastLine, words.runsWithInterface, meta.width,
                                 innerMost);
    } else {
        fit = AirBubble::fitBody(words.width, meta.width, innerMost);
    }
    // A caption is as wide as its photo, and what stands over a picture keeps to that.
    qreal inner = captioned ? innerMost : fit.inner;
    // What stands over the body, with the room under each.
    struct Head
    {
        ChatLineContent* part;
        qreal gap;
    };
    const std::array<Head, 4> heads = {{{authorShown ? content[0] : nullptr, Space::s2},
                                        {privatePart(), Space::s4},
                                        {forwardPart(), Space::s4},
                                        {quotePart(), Space::s4}}};
    for (const Head& head : heads) {
        if (head.part && !pictured) {
            inner = qMax(inner, head.part->measureWithin(innerMost).width);
        }
    }
    if (!authorShown) {
        content[0]->setVisible(false);
    }

    const qreal bubbleWidth = pictured ? words.width : inner + 2 * side;
    const qreal bubbleStart = own ? column.start + column.width - Space::s16 - bubbleWidth
                                  : column.start + Space::s16 + tileRoom;
    const qreal innerStart = bubbleStart + side;

    qreal y = edge;
    for (const Head& head : heads) {
        const qreal height = head.part ? placePart(head.part, innerStart, y, inner) : 0.0;
        // A part that takes no room is left out, with its gap.
        y += height > 0 ? height + head.gap : 0.0;
    }
    const bool headed = y > edge;
    if (pictured && !headed) {
        y = 0;
    }

    const qreal bodyTop = y;
    y += placePart(body, pictured ? bubbleStart : innerStart, y,
                   pictured ? bubbleWidth : text && !emoji ? inner : words.width);
    const qreal bodyWidth = body->boundingRect().width();
    const QRectF bodyBox(leftOf(innerStart, bodyWidth), bbox.top() + bodyTop, bodyWidth,
                         y - bodyTop);

    // The top of the meta's own box, meta.height tall; its plate, from the start edge of the line
    // and from its top.
    bool metaOnItsLine = meta.width > 0;
    qreal metaStart = innerStart + inner - meta.width;
    qreal metaTop = y;
    MetaGround ground = MetaGround::Bubble;
    QRectF plateBox;
    const auto onBaseline = [&](qreal baseline) {
        metaOnItsLine = false;
        metaTop = baseline - meta.time->baseline() - (meta.height - meta.timeHeight) / 2;
    };
    const auto onPlate = [&](MetaGround stands, const QPointF& corner, qreal sides, qreal ends) {
        ground = stands;
        metaOnItsLine = false;
        plateBox = QRectF(corner, QSizeF(meta.width + 2 * sides, meta.height + 2 * ends));
        metaStart = corner.x() + sides;
        metaTop = corner.y() + ends;
    };
    // Nothing but the picture stands from its top to the foot of the bubble.
    bool toTheFoot = false;
    if (emoji) {
        metaOnItsLine = false;
        if (meta.width > 0) {
            const qreal plateWidth = meta.width + 2 * platePadding;
            const qreal plateStart =
                innerStart + (own ? inner - plateWidth : qMax(0.0, words.width - plateWidth));
            onPlate(MetaGround::ServicePlate, QPointF(plateStart, y + Space::s2), platePadding,
                    plateEdge);
            y = plateBox.bottom();
        }
    } else if (pictured && body->picture().alone) {
        const qreal plateWidth = meta.width + 2 * mediaPadding;
        const qreal plateHeight = meta.height + 2 * mediaEdge;
        toTheFoot = meta.width <= 0;
        if (meta.width > 0 && plateWidth + 2 * mediaMargin <= bubbleWidth
            && plateHeight + 2 * mediaMargin <= y - bodyTop) {
            onPlate(MetaGround::MediaPlate,
                    QPointF(bubbleStart + bubbleWidth - mediaMargin - plateWidth,
                            y - mediaMargin - plateHeight),
                    mediaPadding, mediaEdge);
            toTheFoot = true;
        } else if (meta.width > 0) {
            // Under a picture too small for it.
            y += Space::s6;
            metaTop = y;
        }
    } else if (moreShown) {
        const qreal moreTop = y;
        y += placePart(more, innerStart, y, inner);
        metaTop = y;
        if (fit.metaShares && meta.time) {
            onBaseline(moreTop + more->baseline());
        }
    } else if (text) {
        QRectF lastLine;
        qreal lastBaseline = 0.0;
        if (fit.metaShares && meta.time && text->lastTextLine(&lastLine, &lastBaseline)) {
            // The room the last line leaves at the end edge, the right one in a left-to-right
            // interface and the left one in a right-to-left one: the item is not mirrored.
            const qreal room = rightToLeft ? lastLine.left() - (bodyWidth - inner)
                                           : inner - lastLine.right();
            if (room >= metaRoom) {
                onBaseline(bodyTop + lastBaseline);
            }
        }
    } else if (fit.metaShares) {
        const qreal wordsBaseline = body->lastBaseline();
        if (wordsBaseline >= 0 && meta.time) {
            // The words that end it, as the caption of an album.
            onBaseline(bodyTop + wordsBaseline);
        } else {
            // At the foot of the body, which kept clear of it.
            metaOnItsLine = false;
            metaTop = qMax(bodyTop, y - meta.height);
            y = qMax(y, bodyTop + meta.height);
        }
    }
    if (more && !moreShown) {
        more->setVisible(false);
    }
    if (metaOnItsLine) {
        y += meta.height;
    }
    setMetaGround(ground);
    placeMeta(meta, metaStart, metaTop);
    const QRectF placedPlate =
        plateBox.translated(leftOf(plateBox.left(), plateBox.width()) - plateBox.left(), bbox.top());
    if (plate) {
        plate->setBox(placedPlate,
                      AirBubble::sameCorners(ground == MetaGround::MediaPlate ? Radius::round
                                                                              : Radius::bubble));
        plate->setVisible(true);
    }
    // KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the time over a picture is a plate the body
    // keeps what it draws clear of (an album's cells).
    body->setMetaPlate(ground == MetaGround::MediaPlate && !plateBox.isEmpty()
                           ? placedPlate.translated(-body->pos())
                           : QRectF());

    // Whole pixels, whatever the lines of the text come to.
    const qreal foot = std::ceil(toTheFoot || goesOn ? y : y + edge);
    if (bubble) {
        QRectF box(leftOf(bubbleStart, bubbleWidth), bbox.top(), bubbleWidth, foot);
        AirBubble::Corners corners = run.corners;
        if (emoji) {
            box = bodyBox.adjusted(-emojiEdge, -emojiEdge, emojiEdge, emojiEdge);
            corners = AirBubble::sameCorners(Radius::bubble);
        }
        if (goesOn) {
            corners.bottomLeft = 0;
            corners.bottomRight = 0;
        }
        if (captioned) {
            corners.topLeft = 0;
            corners.topRight = 0;
            box.setTop(box.top() - captionOverlap);
        }
        bubble->setBox(box, corners);
        bubble->setVisible(true);
        body->setBubbleOutline(bubble->box().translated(-body->pos()), bubble->corners());
        setVeiled(toTheFoot && !headed);
        if (veil) {
            veil->setBox(bubble->box(), bubble->corners());
            veil->setVisible(true);
        }
    }
    if (tile) {
        // Level with the bottom of the bubble, whatever stands under it.
        const qreal tileSide = tile->boundingRect().width();
        tile->setPos(leftOf(column.start + Space::s16, tileSide), bbox.top() + foot - tileSide);
        tile->setVisible(true);
    }

    qreal bottom = foot;
    if (notes) {
        // From the start edge of the bubble of theirs, to the end edge of ours.
        if (auto* const chips = qobject_cast<AirEntryNotes*>(notes)) {
            chips->setOwn(own);
        }
        const qreal notesWidth = notes->measureWithin(widest).width;
        const qreal notesStart = own ? bubbleStart + bubbleWidth - notesWidth : bubbleStart;
        bottom += placePart(notes, notesStart, bottom, notesWidth);
    }
    bbox.setHeight(bottom);
}

/**
 * @brief KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): places a video message, a round tile
 * with no bubble around it, in the column of the log: theirs at its start edge (after the column of
 * the tile in a group), ours at its end edge. What stands over it (the author of a run, the note of
 * a private message, a forwarded line, the quote of a reply) stands on a plate of the bubble's
 * fill above it, 4 px over the circle. The meta stands on a service plate at the lower end corner
 * of its square, where the circle leaves room. The reactions under it.
 */
void ChatLine::layoutCircle()
{
    using namespace AirTokens;
    const AirBubble::Column column = AirBubble::columnOf(width);
    const qreal tileRoom = tileColumn ? AirBubble::tileRoom() : 0.0;
    const qreal widest = AirBubble::widestOf(column.width, messageScale, tileRoom);
    ChatLineContent* const body = content[1];
    const qreal side = body->measureWithin(widest).width;
    const qreal circleStart = own ? column.start + column.width - Space::s16 - side
                                  : column.start + Space::s16 + tileRoom;

    // What stands over it, on a plate as wide as it needs, from the same edge as the circle.
    struct Head
    {
        ChatLineContent* part;
        qreal gap;
    };
    const std::array<Head, 4> heads = {{{authorShown ? content[0] : nullptr, Space::s2},
                                        {privatePart(), Space::s4},
                                        {forwardPart(), Space::s4},
                                        {quotePart(), Space::s4}}};
    if (!authorShown) {
        content[0]->setVisible(false);
    }
    const qreal innerMost = qMax(0.0, widest - 2 * Space::s12);
    qreal inner = 0.0;
    for (const Head& head : heads) {
        if (head.part) {
            inner = qMax(inner, head.part->measureWithin(innerMost).width);
        }
    }
    const qreal plateWidth = inner + 2 * Space::s12;
    const qreal plateStart =
        own ? column.start + column.width - Space::s16 - plateWidth : circleStart;
    qreal y = Space::s6;
    qreal lastGap = 0.0;
    for (const Head& head : heads) {
        const qreal height = head.part ? placePart(head.part, plateStart + Space::s12, y, inner) : 0.0;
        if (height > 0) {
            y += height + head.gap;
            lastGap = head.gap;
        }
    }
    const bool headed = y > Space::s6;
    const qreal platedHeight = headed ? y - lastGap + Space::s6 : 0.0;
    if (circleHeaded != headed) {
        circleHeaded = headed;
        if (bubble) {
            inkBubble();
        }
    }
    const qreal bodyTop = headed ? platedHeight + Space::s4 : 0.0;
    placePart(body, circleStart, bodyTop, side);

    // The meta on a service plate at the lower end corner of the circle's square.
    const Meta meta = measureMeta();
    QRectF plateBox;
    MetaGround ground = MetaGround::Bubble;
    if (meta.width > 0) {
        ground = MetaGround::ServicePlate;
        const QSizeF metaPlate(meta.width + 2 * platePadding, meta.height + 2 * plateEdge);
        plateBox = QRectF(QPointF(circleStart + side - metaPlate.width(),
                                  bodyTop + side - metaPlate.height()),
                          metaPlate);
        placeMeta(meta, plateBox.left() + platePadding, plateBox.top() + plateEdge);
    } else {
        placeMeta(meta, circleStart, bodyTop + side);
    }
    setMetaGround(ground);
    if (plate) {
        plate->setBox(plateBox.translated(leftOf(plateBox.left(), plateBox.width()) - plateBox.left(),
                                          bbox.top()),
                      AirBubble::sameCorners(Radius::bubble));
        plate->setVisible(!plateBox.isEmpty());
    }
    body->setMetaPlate(QRectF());
    // Nothing of a bubble but what stands over it; else the square of the circle, filled only while
    // the entry is selected, round.
    const qreal foot = std::ceil(bodyTop + side);
    if (bubble) {
        if (headed) {
            bubble->setBox(QRectF(leftOf(plateStart, plateWidth), bbox.top(), plateWidth, platedHeight),
                           AirBubble::sameCorners(Radius::bubble));
        } else {
            bubble->setBox(QRectF(leftOf(circleStart, side), bbox.top() + bodyTop, side, side),
                           AirBubble::sameCorners(side / 2));
        }
        bubble->setVisible(true);
        setVeiled(false);
    }
    if (tile) {
        // Level with the bottom of the circle.
        const qreal tileSide = tile->boundingRect().width();
        tile->setPos(leftOf(column.start + Space::s16, tileSide), bbox.top() + foot - tileSide);
        tile->setVisible(true);
    }
    qreal bottom = foot;
    if (ChatLineContent* const notes = notesPart()) {
        if (auto* const chips = qobject_cast<AirEntryNotes*>(notes)) {
            chips->setOwn(own);
        }
        const qreal notesWidth = notes->measureWithin(widest).width;
        const qreal notesStart = own ? circleStart + side - notesWidth : circleStart;
        bottom += placePart(notes, notesStart, bottom, notesWidth);
    }
    goesOn = false;
    bbox.setHeight(bottom);
}

void ChatLine::layout(qreal w, QPointF scenePos)
{
    if (!content.size())
        return;

    width = w;
    if (lineLayout != Layout::Columns) {
        layoutAir(scenePos);
        return;
    }

    bbox.setTopLeft(scenePos);

    qreal fixedWidth = (content.size() - 1) * columnSpacing;
    qreal varWidth = 0.0; // used for normalisation

    for (int i = 0; i < format.size(); ++i) {
        if (format[i].policy == ColumnFormat::FixedSize)
            fixedWidth += format[i].size;
        else
            varWidth += format[i].size;
    }

    if (varWidth == 0.0)
        varWidth = 1.0;

    qreal leftover = qMax(0.0, width - fixedWidth);

    qreal maxVOffset = 0.0;
    qreal xOffset = 0.0;
    QVector<qreal> xPos(content.size());

    for (int i = 0; i < content.size(); ++i) {
        // calculate the effective width of the current column
        qreal contentWidth;
        if (format[i].policy == ColumnFormat::FixedSize)
            contentWidth = format[i].size;
        else
            contentWidth = format[i].size / varWidth * leftover;

        // set the width of the current column
        content[i]->setWidth(contentWidth);

        // calculate horizontal alignment
        qreal xAlign = 0.0;

        switch (format[i].hAlign) {
        case ColumnFormat::Left:
            break;
        case ColumnFormat::Right:
            xAlign = contentWidth - content[i]->boundingRect().width();
            break;
        case ColumnFormat::Center:
            xAlign = (contentWidth - content[i]->boundingRect().width()) / 2.0;
            break;
        }

        // reposition
        xPos[i] = scenePos.x() + xOffset + xAlign;

        xOffset += contentWidth + columnSpacing;
        maxVOffset = qMax(maxVOffset, content[i]->getAscent());
    }

    for (int i = 0; i < content.size(); ++i) {
        // calculate vertical alignment
        // vertical alignment may depend on width, so we do it in a second pass
        qreal yOffset = maxVOffset - content[i]->getAscent();

        // reposition
        content[i]->setPos(xPos[i], scenePos.y() + yOffset);
    }

    updateBBox();
}

void ChatLine::moveBy(qreal deltaY)
{
    // reposition only
    for (ChatLineContent* c : content)
        c->moveBy(0, deltaY);
    for (QGraphicsItem* const item : ownItems()) {
        if (item) {
            item->moveBy(0, deltaY);
        }
    }

    bbox.moveTop(bbox.top() + deltaY);
}

void ChatLine::drawLower(qreal by)
{
    logLower += by;
    drawMoved();
}

void ChatLine::setArrival(qreal rise, qreal opacity)
{
    arrivalRise = rise;
    arrivalOpacity = opacity;
    drawMoved();
}

void ChatLine::drawMoved(QGraphicsItem* item) const
{
    const bool arrives = item != tile || !run.joinsAbove;
    // By whole pixels, which keeps the words sharp.
    const qreal by = std::round(arrives ? logLower + arrivalRise : logLower);
    item->setTransform(QTransform::fromTranslate(0.0, by));
    item->setOpacity(arrives ? arrivalOpacity : 1.0);
}

void ChatLine::drawMoved()
{
    for (ChatLineContent* const part : content) {
        drawMoved(part);
    }
    for (QGraphicsItem* const item : ownItems()) {
        if (item) {
            drawMoved(item);
        }
    }
}

bool ChatLine::isMoved() const
{
    return std::round(logLower + arrivalRise) > 0 || arrivalOpacity < 1;
}

bool ChatLine::lessThanBSRectTop(const ChatLine::Ptr& lhs, const qreal& rhs)
{
    return lhs->sceneBoundingRect().top() < rhs;
}

bool ChatLine::lessThanBSRectBottom(const ChatLine::Ptr& lhs, const qreal& rhs)
{
    return lhs->sceneBoundingRect().bottom() < rhs;
}
