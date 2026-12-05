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

#include <QGraphicsItem>

class ChatLine;

class ChatLineContent : public QObject, public QGraphicsItem
{
    Q_OBJECT
    Q_INTERFACES(QGraphicsItem)

public:
    enum GraphicsItemType
    {
        ChatLineContentType = QGraphicsItem::UserType + 1,
    };

    int getColumn() const;

    virtual void setWidth(float width) = 0;

    /**
     * KHANDAQ (01.12.2026, #102): how a content lies within a width: a bubble is as wide as its
     * contents need (DESIGN.md, "Bubbles").
     */
    struct Measure
    {
        /** As wide as it needs to be, at most what it was measured within. */
        qreal width = 0.0;
        /** Its last line of words; as wide as it is for one that is not words. */
        qreal lastLine = 0.0;
        /** Its last paragraph runs as the interface does. */
        bool runsWithInterface = true;
    };
    /**
     * Measured within most; the layout that follows gives it a width of its own (setWidth), at
     * least that measure's. A text keeps the answer until its words or their type change.
     */
    virtual Measure measureWithin(qreal most);

    /**
     * KHANDAQ (01.12.2026, #102): the picture a content shows (a photo, the first one of a video,
     * an album, a map). It fills its bubble from edge to edge and is cut by its corners (DESIGN.md,
     * "Pictures, files, voice, calls, places"): such a content is measured and laid out as wide as
     * the bubble, its words 12 px from the sides.
     */
    struct Picture
    {
        /** How tall it is from the top of the content, as laid out; 0 for none. */
        qreal height = 0.0;
        /** Nothing stands under it in the content. */
        bool alone = false;
    };
    virtual Picture picture() const;
    /** The outline of the bubble in the coordinates of the content: it cuts the picture. */
    virtual void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners);
    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plate of the meta over the picture, in the
     * coordinates of the content; empty while the meta stands elsewhere.
     */
    virtual void setMetaPlate(const QRectF& plate);
    /**
     * Under the top of the content, as laid out, the baseline of the last line of the words that
     * end it; negative for one that ends with something else.
     */
    virtual qreal lastBaseline() const;

    int type() const final;

    virtual void selectionMouseMove(QPointF scenePos);
    virtual void selectionStarted(QPointF scenePos);
    virtual void selectionCleared();
    virtual void selectionDoubleClick(QPointF scenePos);
    virtual void selectionTripleClick(QPointF scenePos);
    virtual void selectionFocusChanged(bool focusIn);
    virtual bool isOverSelection(QPointF scenePos) const;
    virtual QString getSelectedText() const;
    /**
     * KHANDAQ (01.12.2026, inbox #102): whether the tint of an entry whose menu is open
     * (ChatLine::setMenuTint) would hide what is selected here: it has the colour of the tint.
     */
    virtual bool menuTintHidesSelection() const;
    virtual void fontChanged(const QFont& font);

    virtual QString getText() const;
    /**
     * What a screen reader says for the content: its text, also where a copied selection leaves
     * the text out (a day mark), and the words of a widget that stands in the log (a file).
     */
    virtual QString getSpokenText() const;

    virtual qreal getAscent() const;

    virtual QRectF boundingRect() const = 0;
    virtual void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) = 0;

    virtual void visibilityChanged(bool visible);
    virtual void reloadTheme();

    /**
     * KHANDAQ (01.12.2026, #102): the colours of the bubble the content stands in
     * (ChatLine::setBubble): it draws with them from then on. One that stands in no bubble keeps
     * the inks of the log.
     */
    virtual void setBubbleInks(const AirBubble::Inks& inks);

private:
    friend class ChatLine;
    void setIndex(int row, int col);

private:
    int row = -1;
    int col = -1;
};
