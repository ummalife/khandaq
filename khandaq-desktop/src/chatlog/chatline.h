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

#pragma once

#include "airbubble.h"

#include <QPointF>
#include <QString>
#include <QRectF>
#include <QVector>
#include <array>
#include <memory>

class AirBubbleItem;
class AirTileItem;
class ChatWidget;
class ChatLineContent;
class QGraphicsItem;
class QGraphicsScene;
class QStyleOptionGraphicsItem;
class QFont;

struct ColumnFormat
{
    enum Policy
    {
        FixedSize,
        VariableSize,
    };

    enum Align
    {
        Left,
        Center,
        Right,
    };

    ColumnFormat()
    {
    }
    ColumnFormat(qreal s, Policy p, Align halign = Left)
        : size(s)
        , policy(p)
        , hAlign(halign)
    {
    }

    qreal size = 1.0;
    Policy policy = VariableSize;
    Align hAlign = Left;
};

using ColumnFormats = QVector<ColumnFormat>;

class ChatLine
{
public:
    using Ptr = std::shared_ptr<ChatLine>;

    /** How the contents of the line are placed. */
    enum class Layout
    {
        /** The classic row of columns, sized by their ColumnFormat. */
        Columns,
        /**
         * KHANDAQ (01.12.2026, #102): a message in its bubble (design/DESIGN.md, "Bubbles"): the
         * author, the text, the time and the state mark at the end of its last line.
         * Contents: 0 the author, 1 the text, 2 the time, and 3 the state mark when there is one;
         * then the parts setEntryParts names.
         */
        AirEntry,
        /** A day mark on its plate in the middle of the column: content 0. */
        AirDay,
        /**
         * KHANDAQ (beta ideas 2026-11-20): "Unread messages" over the first entry that came while
         * the conversation was not in front, on its plate in the middle of the column: content 0.
         */
        AirUnread,
        /**
         * KHANDAQ (30.11.2026, owner task 9): a line nobody wrote ("Amina has joined the group"):
         * its words (content 1) on their plate in the middle of the column; the author and the time
         * are not shown (the time stays in a copy and in what a screen reader says).
         */
        AirSystem,
    };

    ChatLine();
    virtual ~ChatLine();

    QRectF sceneBoundingRect() const;

    void replaceContent(int col, ChatLineContent* lineContent);
    void layout(qreal width, QPointF scenePos);
    void setLayout(Layout layout);
    Layout getLayout() const;
    /** An entry shows its author only where a run of one author starts. Returns whether it changed. */
    bool setAuthorShown(bool shown);
    bool isAuthorShown() const;
    /**
     * A collapsed line takes no height and shows nothing: an item the log does not show. Returns
     * whether it changed.
     */
    bool setCollapsed(bool collapsed);
    bool isCollapsed() const;
    /**
     * KHANDAQ (01.12.2026, #102): what the bubble of an entry is filled with, and whether it is
     * ours (setBubble).
     */
    AirBubble::Fill bubbleFill() const;
    bool isOwn() const;
    /** Where the entry stands in its run (AirBubble::placeOf). Returns whether it changed. */
    bool setRunPlace(const AirBubble::Place& place);
    const AirBubble::Place& runPlace() const;
    /**
     * The gap to the line shown above it: AirBubble::gapBetween what the two are. Where the line
     * stands in its run says whether they are of one.
     */
    qreal gapUnder(const ChatLine& above) const;
    /** The message font against the standard one, which the widest bubble follows. */
    void setMessageScale(qreal scale);
    /**
     * In a group the bubbles of the others start after the column of the tile, whichever of a run
     * shows it. Returns whether it changed.
     */
    bool setTileColumn(bool kept);
    /** The tile of its author, beside the last bubble of a run. Returns whether it came or went. */
    bool setTileShown(bool shown);
    /** Null while it shows none. */
    AirTileItem* tileItem() const;
    /**
     * KHANDAQ (#102): one to three emoji and nothing else: they stand without a bubble, large,
     * their meta on a plate under them.
     */
    bool isLargeEmoji() const;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the entry is a video message, a round
     * tile with no bubble around it: on the start side for theirs, the end side for ours; its meta on
     * a service plate at its lower end corner; the author, a forwarded line or a reply on a plate
     * above it.
     */
    void setCircle(bool circle);
    bool isCircle() const;
    /**
     * What the entry stands on, in the coordinates of the scene; empty for a line without it. Of a
     * large emoji, what its selected fill covers.
     */
    QRectF bubbleRect() const;
    /** The item that draws it; null for a line without it. */
    const AirBubbleItem* bubbleItem() const;
    /**
     * The plate of a line nobody wrote, or of the meta that stands out of its bubble or over its
     * picture; null for an entry whose meta stands in the bubble.
     */
    const AirBubbleItem* plateItem() const;
    /**
     * KHANDAQ (#102): what covers the picture of a bubble that is all picture while that is
     * selected; null for any other.
     */
    const AirBubbleItem* veilItem() const;
    /**
     * KHANDAQ (#102): the next line says the caption of the photo of this one, in a bubble that
     * goes on from its own (ChatWidget::isCaptionOf); tellsMark: the mark of this one says no more
     * than that of the caption. It shows so while the photo is there and nobody has reacted to it.
     * Returns whether it changed.
     */
    bool setCaptionBelow(bool below, bool tellsMark);
    /** The line says the caption of the photo of the line above it. Returns whether it changed. */
    bool setCaptionOfAbove(bool caption);
    /** Takes the width of the photo above, the last line shown before this one, or null. */
    void followPhoto(const ChatLine* above);
    /** Whether the bubble of the photo goes on in the caption under it, as laid out. */
    bool goesOnInCaption() const;
    /** Whether the line says the caption in the bubble of the photo above it, as laid out. */
    bool standsUnderPhoto() const;
    /**
     * KHANDAQ (#102): whether the line shows something of its message at scenePos: its bubble, or
     * what stands out of one (the reactions, the meta of a large emoji and the name over that, the
     * plate of a line nobody wrote); not the tile, nor the ground beside them.
     */
    bool showsAt(QPointF scenePos) const;
    void moveBy(qreal deltaY);
    /**
     * KHANDAQ (01.12.2026, #102): draws the line so much lower than it is drawn now, while one
     * under it arrives (ChatWidget::arrive); its place in the log stays.
     */
    void drawLower(qreal by);
    /**
     * KHANDAQ (#102): draws it on its way as it arrives: rise lower than else, and so much of it, 0
     * to 1. A tile that went to it from the bubble above is in its place at once.
     */
    void setArrival(qreal rise, qreal opacity);
    void removeFromScene();
    void addToScene(QGraphicsScene* scene);
    void setVisible(bool visible);
    void selectionCleared();
    void selectionFocusChanged(bool focusIn);
    void fontChanged(const QFont& font);
    void reloadTheme();

    int getColumnCount();

    ChatLineContent* getContent(int col) const;
    ChatLineContent* getContent(QPointF scenePos) const;
    /** What a screen reader says for the line: here the words of its contents, in order. */
    virtual QString spokenText() const;

    bool isOverSelection(QPointF scenePos);

    // comparators
    static bool lessThanBSRectTop(const ChatLine::Ptr& lhs, const qreal& rhs);
    static bool lessThanBSRectBottom(const ChatLine::Ptr& lhs, const qreal& rhs);

protected:
    friend class ChatWidget;

    QPointF mapToContent(ChatLineContent* c, QPointF pos);

    void addColumn(ChatLineContent* item, ColumnFormat fmt);
    /**
     * Where an entry keeps what it shows besides its text (stage 3, item 10): the quote of the
     * message it answers, above the text, and its notes (the reactions, "edited") under it. -1 for
     * a part it does not have; a part that takes no room is left out.
     */
    void setEntryParts(int quote, int notes);
    ChatLineContent* quotePart() const;
    ChatLineContent* notesPart() const;
    /**
     * KHANDAQ (26.11.2026): a private message of a group (DESIGN-group-contacts-private-mentions.md,
     * part 2): the note that says so, on the first line under the author; its bubble is private
     * (setBubble).
     */
    void setPrivatePart(int note);
    ChatLineContent* privatePart() const;
    /** KHANDAQ (01.12.2026, #102): who wrote what a forward carries, on a line over its quote. */
    void setForwardPart(int line);
    ChatLineContent* forwardPart() const;
    /**
     * KHANDAQ (01.12.2026, #102): the bubble of an entry: what it is filled with, and whether it is
     * ours, at the end edge of the column (DESIGN.md, "Bubbles"). Its contents take the inks of it.
     * Returns whether anything changed.
     */
    bool setBubble(AirBubble::Fill fill, bool own);
    void setLargeEmoji(bool large);
    /**
     * KHANDAQ (28.11.2026, owner item 2): the light on an entry that the tap on a quote brought to
     * the middle (ChatWidget::showEntry). KHANDAQ (#102): its bubble in the selected fill at level,
     * 0 to 1.
     */
    void setLight(qreal level);
    qreal light() const;
    /**
     * KHANDAQ (01.12.2026, inbox #102): the tint of an entry whose menu is open
     * (ChatWidget::tintForMenu): its bubble takes the selected fill, and gives it back.
     */
    void setMenuTint(bool tinted);
    /** KHANDAQ (01.12.2026, #102): so does that of a chosen entry (ChatWidget::showChoice). */
    void setChosen(bool chosen);
    /**
     * KHANDAQ (parity 28.11.2026, Android #247): Read more under the text and its meta, above the
     * notes, while the text shows only its start (AirReadMore); -1 for an entry without it.
     */
    void setMorePart(int more);
    ChatLineContent* morePart() const;
    void updateBBox();
    void layoutAir(QPointF scenePos);
    void visibilityChanged(bool visible);

private:
    /** What the meta of an entry stands on: its bubble, or a plate of its own. */
    enum class MetaGround
    {
        Bubble,
        /** Under a large emoji. */
        ServicePlate,
        /** Over a picture. */
        MediaPlate,
    };
    /** "edited" and the time, then the mark of ours while it shows a glyph, as laid out. */
    struct Meta;

    /** The items of the line besides its contents, null for those it does not have. */
    std::array<QGraphicsItem*, 4> ownItems() const;
    /** Adds an item of the line to the scene its contents are in. */
    void joinScene(QGraphicsItem* item) const;
    /** Draws an item of the line, or all of them, where it is now (drawLower, setArrival). */
    void drawMoved(QGraphicsItem* item) const;
    void drawMoved();
    bool isMoved() const;
    /** Takes an item of the line out of its scene and deletes it. */
    static void dropItem(QGraphicsItem* item);
    /** The bubble's fill, and the inks of what stands in it, from what the entry is now. */
    void inkBubble();
    /** The time and the mark in the inks of what they stand on. */
    void inkMeta();
    /** Where the meta stands; its plate comes with it and goes. */
    void setMetaGround(MetaGround ground);
    /** Makes the plate with the fill of inks, at z. */
    void makePlate(const AirBubble::Inks& inks, qreal z);
    /** Whether the bubble is all picture: what covers it comes with that and goes. */
    void setVeiled(bool veiled);
    /** The bubble, and what covers its picture, selected while the menu or the choice asks. */
    void holdBubble();
    Meta measureMeta() const;
    /** Places the meta, start from the start edge of the line and top from its top. */
    void placeMeta(const Meta& meta, qreal start, qreal top);
    /** An entry in its bubble (Layout::AirEntry). */
    void layoutEntry();
    /** KHANDAQ (task 26): a video message, round, without a bubble (setCircle). */
    void layoutCircle();
    /** A line nobody wrote: the words of one content on a plate, the others hidden. */
    void layoutWords(int column);
    /**
     * Places a part in the line, start from its start edge and top from its top; one that takes no
     * room is not shown. Returns its height.
     */
    qreal placePart(ChatLineContent* part, qreal start, qreal top, qreal partWidth);
    /** Where something partWidth wide stands whose start edge is start from that of the line. */
    qreal leftOf(qreal start, qreal partWidth) const;

    int row = -1;
    QVector<ChatLineContent*> content;
    QVector<ColumnFormat> format;
    qreal width = 100.0;
    qreal columnSpacing = 15.0;
    QRectF bbox;
    bool isVisible = false;
    Layout lineLayout = Layout::Columns;
    bool authorShown = true;
    bool collapsed = false;
    int quoteColumn = -1;
    int notesColumn = -1;
    int privateColumn = -1;
    int forwardColumn = -1;
    int moreColumn = -1;
    /** KHANDAQ (#102): what an entry stands on; null for a line that is none. */
    AirBubbleItem* bubble = nullptr;
    AirBubble::Fill fill = AirBubble::Fill::Other;
    bool own = false;
    bool largeEmoji = false;
    /** KHANDAQ (task 26): a video message (setCircle), and whether a plate of heads stands over it. */
    bool circleEntry = false;
    bool circleHeaded = false;
    MetaGround metaGround = MetaGround::Bubble;
    /** What the meta stands on while it is not the bubble, and the words nobody wrote. */
    AirBubbleItem* plate = nullptr;
    /** What covers the picture of a bubble that is all picture while it is selected. */
    AirBubbleItem* veil = nullptr;
    bool heldForMenu = false;
    bool heldForChoice = false;
    /** How much lower than it stands it is drawn, with the log and as it arrives. */
    qreal logLower = 0.0;
    qreal arrivalRise = 0.0;
    qreal arrivalOpacity = 1.0;
    bool captionBelow = false;
    bool captionTellsMark = false;
    bool captionOfAbove = false;
    /** As laid out: the caption under it goes on in its bubble. */
    bool goesOn = false;
    /** How wide the bubble of the photo above is whose caption it says; 0 for none. */
    qreal photoWidth = 0.0;
    AirBubble::Place run;
    qreal messageScale = 1.0;
    bool tileColumn = false;
    /** The tile of the author; null for an entry without it. */
    AirTileItem* tile = nullptr;
};
