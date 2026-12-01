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

#include "src/widget/air/airchatparts.h"

#include <QColor>
#include <QGraphicsItem>
#include <QPixmap>

/**
 * KHANDAQ (01.12.2026, #102): the tile of the member who wrote a run of a group, beside the last
 * bubble of it (DESIGN.md, "Bubbles"): the tile of the band and the dossier (AirTile), drawn in the
 * scene. The line owns it (ChatLine); a click on it is the log's (ChatWidget::authorNameAt).
 */
class AirTileItem final : public QGraphicsItem
{
public:
    /** Beside the contents of the lines and what they stand on (AirBubbleItem). */
    enum
    {
        Type = QGraphicsItem::UserType + 3
    };

    explicit AirTileItem(qreal z);

    int type() const override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
               QWidget* widget) override;

    void setFace(const AirTile::Face& face);
    const AirTile::Face& shownFace() const;
    /** Whether it opens the member: the pointer turns to a hand over it. */
    void setOpensMenu(bool opens);
    bool opensMenu() const;

private:
    /** What the picture was drawn with: it is drawn again when any of it changes. */
    struct Drawn
    {
        qreal dpr = 0;
        QRgb ground = 0;
        QRgb outline = 0;
        QRgb ink = 0;
        bool rightToLeft = false;

        bool operator==(const Drawn& other) const;
    };

    AirTile::Face face;
    bool opens = false;
    QPixmap picture;
    Drawn drawn;
};
