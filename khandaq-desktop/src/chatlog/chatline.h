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

#include <QPointF>
#include <QString>
#include <QRectF>
#include <QVector>
#include <memory>

class ChatWidget;
class ChatLineContent;
class QGraphicsRectItem;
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
         * An entry of the transcript (design/system kq-entry): the author above the text, and
         * (KHANDAQ, owner, 28.11.2026) the time and the state mark at the end of its last line.
         * Contents: 0 the author, 1 the text, 2 the time, and 3 the state mark when there is one;
         * then the parts setEntryParts names.
         */
        AirEntry,
        /** A day mark, set where the text of the entries starts: content 0. */
        AirDay,
        /**
         * KHANDAQ (beta ideas 2026-11-20): "Unread messages" over the first entry that came while
         * the conversation was not in front, set where the text of the entries starts: content 0.
         */
        AirUnread,
        /**
         * KHANDAQ (30.11.2026, owner task 9): a line nobody wrote ("Amina has joined the group"):
         * its words (content 1) in the middle of the text column, 4 px over and under them; the
         * author and the time are not shown (the time stays in a copy and in what a screen reader
         * says).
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
    /**
     * KHANDAQ (30.11.2026, owner task 9): a system row right under another one (Layout::AirSystem)
     * keeps no room over its words: the two stand 4 px apart.
     */
    void setJoinsAbove(bool joins);
    bool isAuthorShown() const;
    /**
     * A collapsed line takes no height and shows nothing: an item the log does not show. Returns
     * whether it changed.
     */
    bool setCollapsed(bool collapsed);
    bool isCollapsed() const;
    void moveBy(qreal deltaY);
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
     * part 2): the note that says so, on the first line under the author, and the private-soft
     * ground under the whole entry, behind its contents and the selection.
     */
    void setPrivatePart(int note);
    ChatLineContent* privatePart() const;
    /**
     * KHANDAQ (28.11.2026, owner item 2): the glow over an entry that the tap on a quote brought to
     * the middle (ChatWidget::showEntry): ink at alpha, of 255, over the whole entry, behind its
     * contents and the selection and over the ground of a private entry; 0 takes it away.
     */
    void setGlow(int alpha);
    int glowAlpha() const;
    /**
     * KHANDAQ (01.12.2026, inbox #102): the tint of an entry whose menu is open
     * (ChatWidget::tintForMenu): the selected colour over menuTintRect, behind the contents, the
     * selection and the glow and over the ground of a private entry; false takes it away.
     */
    void setMenuTint(bool tinted);
    /**
     * KHANDAQ (01.12.2026, inbox #102): what the tint covers, in the coordinates of the scene: the
     * whole entry, from margin to margin.
     */
    QRectF menuTintRect() const;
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
    int row = -1;
    QVector<ChatLineContent*> content;
    QVector<ColumnFormat> format;
    qreal width = 100.0;
    qreal columnSpacing = 15.0;
    QRectF bbox;
    bool isVisible = false;
    Layout lineLayout = Layout::Columns;
    bool authorShown = true;
    bool joinsAbove = false;
    bool collapsed = false;
    int quoteColumn = -1;
    int notesColumn = -1;
    int privateColumn = -1;
    int moreColumn = -1;
    /** The ground of a private entry; null for any other line. */
    QGraphicsRectItem* ground = nullptr;
    /** The glow of setGlow; null while it has none. */
    QGraphicsRectItem* glow = nullptr;
    /** The tint of setMenuTint; null while it has none. */
    QGraphicsRectItem* tint = nullptr;
};
