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
#include "chatlinecontentproxy.h"
#include "content/airlabel.h"
#include "content/airsystemline.h"
#include "content/text.h"

#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QDebug>
#include <QGraphicsScene>
#include <QGuiApplication>
#include <QStringList>
#include <QWidget>

#include <algorithm>
#include <cmath>

namespace {
/** What a line stands on, behind the selection (-1) and the contents. */
constexpr qreal bubbleZ = -2.0;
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
        if (!item) {
            continue;
        }
        if (item->scene()) {
            item->scene()->removeItem(item);
        }
        delete item;
    }
}

std::array<QGraphicsItem*, 2> ChatLine::ownItems() const
{
    return {{bubble, tile}};
}

void ChatLine::joinScene(QGraphicsItem* item) const
{
    if (!content.isEmpty() && content.first()->scene()) {
        content.first()->scene()->addItem(item);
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
    const AirBubble::Inks inks = AirBubble::inksOf(fill);
    bubble->setFill(inks.fill, inks.selected);
    for (ChatLineContent* const part : content) {
        part->setBubbleInks(inks);
    }
    return true;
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
    return AirBubble::gapBetween(standsOf(above.lineLayout), standsOf(lineLayout), run.joinsAbove);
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
        if (tile->scene()) {
            tile->scene()->removeItem(tile);
        }
        delete tile;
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

void ChatLine::setLight(qreal level)
{
    if (bubble) {
        bubble->setLight(level);
    }
}

qreal ChatLine::light() const
{
    return bubble ? bubble->light() : 0.0;
}

void ChatLine::setMenuTint(bool tinted)
{
    if (bubble) {
        bubble->setHeld(tinted);
    }
}

QRectF ChatLine::menuTintRect() const
{
    return bubbleRect();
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
        }

        if (scene)
            scene->addItem(content[col]);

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

void ChatLine::layoutWords(int column)
{
    const AirBubble::Column logColumn = AirBubble::columnOf(width);
    const qreal edge = AirTokens::Space::s16;
    for (int i = 0; i < content.size(); ++i) {
        if (i != column) {
            content[i]->setVisible(false);
        }
    }
    bbox.setHeight(placePart(content[column], logColumn.start + edge, 0,
                             qMax(0.0, logColumn.width - 2 * edge)));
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
 */
void ChatLine::layoutEntry()
{
    using namespace AirTokens;
    const bool rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    const AirBubble::Column column = AirBubble::columnOf(width);
    const qreal tileRoom = tileColumn ? AirBubble::tileRoom() : 0.0;
    const qreal widest = AirBubble::widestOf(column.width, messageScale, tileRoom);
    const qreal side = Space::s12;
    const qreal innerMost = qMax(0.0, widest - 2 * side);

    // The meta: the time with "edited" before it, then the mark of ours while it shows a glyph.
    auto* const time = qobject_cast<AirLabel*>(content[2]);
    auto* const mark = qobject_cast<AirMark*>(getContent(3));
    const bool markShown = mark && mark->isShown();
    const qreal timeWidth = time ? std::ceil(time->naturalWidth()) : 0.0;
    const qreal timeHeight = time ? time->boundingRect().height() : 0.0;
    const qreal markGap = timeWidth > 0 && markShown ? Space::s4 : 0.0;
    const qreal metaWidth = timeWidth + markGap + (markShown ? Size::mark : 0);
    const qreal metaHeight = qMax<qreal>(timeHeight, markShown ? Size::mark : 0);
    const qreal metaRoom = metaWidth > 0 ? Space::s8 + metaWidth : 0.0;

    // How wide the bubble is inside: as wide as any part of it needs, at most innerMost.
    ChatLineContent* const body = content[1];
    const Text* const text = qobject_cast<const Text*>(body);
    auto* const more = qobject_cast<AirReadMore*>(morePart());
    const bool moreShown = text && more && more->isShown();
    const ChatLineContent::Measure words = body->measureWithin(innerMost);
    AirBubble::Fit fit;
    if (moreShown) {
        const qreal moreWidth = more->measureWithin(innerMost).width;
        fit = AirBubble::fitText(qMax(words.width, moreWidth), moreWidth, true, metaWidth,
                                 innerMost);
    } else if (text) {
        fit = AirBubble::fitText(words.width, words.lastLine, words.runsWithInterface, metaWidth,
                                 innerMost);
    } else {
        fit = AirBubble::fitBody(words.width, metaWidth, innerMost);
    }
    qreal inner = fit.inner;
    // What stands over the body, with the room under each.
    struct Head
    {
        ChatLineContent* part;
        qreal gap;
    };
    const std::array<Head, 3> heads = {{{authorShown ? content[0] : nullptr, Space::s2},
                                        {privatePart(), Space::s4},
                                        {quotePart(), Space::s4}}};
    for (const Head& head : heads) {
        if (head.part) {
            inner = qMax(inner, head.part->measureWithin(innerMost).width);
        }
    }
    if (!authorShown) {
        content[0]->setVisible(false);
    }

    const qreal bubbleWidth = inner + 2 * side;
    const qreal bubbleStart = own ? column.start + column.width - Space::s16 - bubbleWidth
                                  : column.start + Space::s16 + tileRoom;
    const qreal innerStart = bubbleStart + side;

    qreal y = Space::s6;
    for (const Head& head : heads) {
        const qreal height = head.part ? placePart(head.part, innerStart, y, inner) : 0.0;
        // A part that takes no room is left out, with its gap.
        y += height > 0 ? height + head.gap : 0.0;
    }

    const qreal bodyTop = y;
    y += placePart(body, innerStart, y, text ? inner : words.width);
    const qreal bodyWidth = body->boundingRect().width();

    // The top of the meta's own box, metaHeight tall: the time and the mark stand in its middle.
    bool metaOnItsLine = metaWidth > 0;
    qreal metaTop = y;
    const auto onBaseline = [&](qreal baseline) {
        metaOnItsLine = false;
        metaTop = baseline - time->baseline() - (metaHeight - timeHeight) / 2;
    };
    if (moreShown) {
        const qreal moreTop = y;
        y += placePart(more, innerStart, y, inner);
        metaTop = y;
        if (fit.metaShares && time) {
            onBaseline(moreTop + more->baseline());
        }
    } else if (text) {
        QRectF lastLine;
        qreal lastBaseline = 0.0;
        if (fit.metaShares && time && text->lastTextLine(&lastLine, &lastBaseline)) {
            // The room the last line leaves at the end edge, the right one in a left-to-right
            // interface and the left one in a right-to-left one: the item is not mirrored.
            const qreal room = rightToLeft ? lastLine.left() - (bodyWidth - inner)
                                           : inner - lastLine.right();
            if (room >= metaRoom) {
                onBaseline(bodyTop + lastBaseline);
            }
        }
    } else if (fit.metaShares) {
        // At the foot of the body, which kept clear of it. A card stands in its proxy with some
        // room under it, which is not the card's.
        const auto* const card = qobject_cast<const ChatLineContentProxy*>(body);
        const qreal foot = card && card->getWidget()
                               ? qMin(y, bodyTop + card->getWidget()->height())
                               : y;
        metaOnItsLine = false;
        metaTop = qMax(bodyTop, foot - metaHeight);
        y = qMax(y, metaTop + metaHeight);
    }
    if (more && !moreShown) {
        more->setVisible(false);
    }
    if (metaOnItsLine) {
        y += metaHeight;
    }

    const qreal metaStart = innerStart + inner - metaWidth;
    if (time) {
        placePart(time, metaStart, metaTop + (metaHeight - timeHeight) / 2, timeWidth);
    }
    if (markShown) {
        placePart(mark, metaStart + timeWidth + markGap, metaTop + (metaHeight - Size::mark) / 2,
                  Size::mark);
    } else if (mark) {
        mark->setVisible(false);
    }

    // Whole pixels, whatever the lines of the text come to.
    const qreal bubbleHeight = std::ceil(y + Space::s6);
    if (bubble) {
        bubble->setBox(QRectF(leftOf(bubbleStart, bubbleWidth), bbox.top(), bubbleWidth,
                              bubbleHeight),
                       run.corners);
        bubble->setVisible(true);
    }
    if (tile) {
        // Level with the bottom of the bubble, whatever stands under it.
        const qreal tileSide = tile->boundingRect().width();
        tile->setPos(leftOf(column.start + Space::s16, tileSide),
                     bbox.top() + bubbleHeight - tileSide);
        tile->setVisible(true);
    }

    qreal bottom = bubbleHeight;
    ChatLineContent* const notes = notesPart();
    if (notes) {
        // From the start edge of the bubble of theirs, to the end edge of ours.
        const qreal notesWidth = notes->measureWithin(widest).width;
        const qreal notesStart = own ? bubbleStart + bubbleWidth - notesWidth : bubbleStart;
        bottom += placePart(notes, notesStart, bottom, notesWidth);
    }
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

bool ChatLine::lessThanBSRectTop(const ChatLine::Ptr& lhs, const qreal& rhs)
{
    return lhs->sceneBoundingRect().top() < rhs;
}

bool ChatLine::lessThanBSRectBottom(const ChatLine::Ptr& lhs, const qreal& rhs)
{
    return lhs->sceneBoundingRect().bottom() < rhs;
}
