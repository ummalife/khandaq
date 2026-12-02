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

#include "airbubble.h"

#include <QBrush>
#include <QGraphicsItem>

#include <memory>

class QVariantAnimation;

/**
 * KHANDAQ (01.12.2026, #102): what a line of the log stands on: a bubble, the plate of a day or of
 * a service line, the plate of the meta, the veil over a picture. A box with four radii and a fill,
 * no border and no shadow. The line owns it (ChatLine) and puts it behind its contents, or over a
 * picture; it takes no clicks. The colours are read as it draws, so a change of the theme needs a
 * repaint only.
 */
class AirBubbleItem final : public QGraphicsItem
{
public:
    /** Beside the contents of the lines (ChatLineContent::ChatLineContentType). */
    enum
    {
        Type = QGraphicsItem::UserType + 2
    };

    /** A z of its own: it stands behind the contents of its line, or over a picture of it. */
    explicit AirBubbleItem(qreal z);
    ~AirBubbleItem() override;

    int type() const override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
               QWidget* widget) override;

    /** Where it stands in the scene, and its radii there. */
    void setBox(const QRectF& box, const AirBubble::Corners& corners);
    QRectF box() const;
    /** The radii as drawn: at most half of the box (AirBubble::fitted). */
    AirBubble::Corners corners() const;
    /** The outline of the box, in the coordinates of the scene. */
    QPainterPath outline() const;

    /**
     * Its fill at rest and while it is selected. Without a fill at rest (a large emoji, the veil
     * over a picture) it draws only while it is selected.
     */
    void setFill(AirTokens::Color rest, AirTokens::Color selected, bool filledAtRest = true);
    /** The colour it draws with now; transparent for none. */
    QColor fill() const;

    /**
     * Selected while its menu is open or it is chosen: the fill comes and goes in the tap time,
     * with reduced motion at once; of an item not drawn yet at once as well.
     */
    void setHeld(bool held);
    bool isHeld() const;
    /** The light of a message that was jumped to, 0 to 1. */
    void setLight(qreal level);
    qreal light() const;

private:
    /** How far the selected fill has come, 0 to 1. */
    qreal level() const;

    QSizeF size;
    AirBubble::Corners radii;
    QPainterPath path;
    AirTokens::Color rest = AirTokens::Color::BubbleOther;
    AirTokens::Color selected = AirTokens::Color::BubbleOtherSelected;
    bool filled = true;
    bool drawn = false;
    bool held = false;
    qreal heldLevel = 0;
    qreal lightLevel = 0;
    std::unique_ptr<QVariantAnimation> fade;
    /** The brush of the fill drawn last. */
    QBrush brush;
};
