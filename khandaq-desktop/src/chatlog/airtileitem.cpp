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

#include "airtileitem.h"

#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"

#include <QCursor>
#include <QGuiApplication>
#include <QPainter>
#include <QWidget>

#include <tuple>

namespace {
constexpr int side = AirTokens::Size::tileCompact;
} // namespace

bool AirTileItem::Drawn::operator==(const Drawn& other) const
{
    return qFuzzyCompare(1.0 + dpr, 1.0 + other.dpr) && ground == other.ground
           && outline == other.outline && ink == other.ink && rightToLeft == other.rightToLeft;
}

AirTileItem::AirTileItem(qreal z)
{
    setZValue(z);
    setAcceptedMouseButtons(Qt::NoButton);
    setAcceptHoverEvents(false);
}

int AirTileItem::type() const
{
    return Type;
}

QRectF AirTileItem::boundingRect() const
{
    return QRectF(0, 0, side, side);
}

void AirTileItem::paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget)
{
    using AirTokens::Color;
    std::ignore = option;
    const AirStyle& air = AirStyle::instance();
    Drawn now;
    now.dpr = widget ? widget->devicePixelRatioF() : qApp->devicePixelRatio();
    now.ground = air.color(Color::Sunken).rgba();
    now.outline = air.color(Color::Line).rgba();
    now.ink = air.tone(face.tone).rgba();
    now.rightToLeft = QGuiApplication::layoutDirection() == Qt::RightToLeft;
    if (picture.isNull() || !(now == drawn)) {
        const int pixels = qRound(side * now.dpr);
        picture = QPixmap(pixels, pixels);
        picture.setDevicePixelRatio(now.dpr);
        picture.fill(Qt::transparent);
        QPainter tile(&picture);
        AirTile::paintFace(tile, QPoint(), side, face, now.rightToLeft, now.dpr);
        drawn = now;
    }
    painter->drawPixmap(QPointF(), picture);
}

void AirTileItem::setFace(const AirTile::Face& face_)
{
    if (face.title == face_.title && face.tone == face_.tone && face.kind == face_.kind
        && face.photo.cacheKey() == face_.photo.cacheKey()) {
        return;
    }
    face = face_;
    picture = QPixmap();
    update();
}

const AirTile::Face& AirTileItem::shownFace() const
{
    return face;
}

void AirTileItem::setOpensMenu(bool opens_)
{
    if (opens == opens_) {
        return;
    }
    opens = opens_;
    if (opens) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
    }
}

bool AirTileItem::opensMenu() const
{
    return opens;
}
