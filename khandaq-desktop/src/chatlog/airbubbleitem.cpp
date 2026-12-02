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

#include "airbubbleitem.h"

#include "src/widget/air/airstyle.h"

#include <QPainter>
#include <QVariantAnimation>

#include <tuple>

namespace {
/** from with to over it at level, 0 to 1, every channel of it. */
QColor mixed(const QColor& from, const QColor& to, qreal level)
{
    const auto channel = [level](int a, int b) { return qRound(a + (b - a) * level); };
    return QColor(channel(from.red(), to.red()), channel(from.green(), to.green()),
                  channel(from.blue(), to.blue()), channel(from.alpha(), to.alpha()));
}
} // namespace

AirBubbleItem::AirBubbleItem(qreal z)
    : brush(Qt::SolidPattern)
{
    setZValue(z);
    setAcceptedMouseButtons(Qt::NoButton);
    setAcceptHoverEvents(false);
}

AirBubbleItem::~AirBubbleItem() = default;

int AirBubbleItem::type() const
{
    return Type;
}

QRectF AirBubbleItem::boundingRect() const
{
    return QRectF(QPointF(), size);
}

void AirBubbleItem::paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
                          QWidget* widget)
{
    std::ignore = option;
    std::ignore = widget;
    drawn = true;
    const QColor color = fill();
    if (color.alpha() == 0) {
        return;
    }
    if (brush.color() != color) {
        brush.setColor(color);
    }
    const bool smooth = painter->testRenderHint(QPainter::Antialiasing);
    painter->setRenderHint(QPainter::Antialiasing, true);
    painter->fillPath(path, brush);
    painter->setRenderHint(QPainter::Antialiasing, smooth);
}

void AirBubbleItem::setBox(const QRectF& box_, const AirBubble::Corners& corners_)
{
    const AirBubble::Corners fitted = AirBubble::fitted(corners_, box_.size());
    if (size != box_.size() || radii != fitted) {
        prepareGeometryChange();
        size = box_.size();
        radii = fitted;
        path = AirBubble::pathOf(QRectF(QPointF(), size), radii);
        update();
    }
    setPos(box_.topLeft());
}

QRectF AirBubbleItem::box() const
{
    return QRectF(pos(), size);
}

AirBubble::Corners AirBubbleItem::corners() const
{
    return radii;
}

QPainterPath AirBubbleItem::outline() const
{
    return path.translated(pos());
}

void AirBubbleItem::setFill(AirTokens::Color rest_, AirTokens::Color selected_, bool filledAtRest)
{
    if (rest == rest_ && selected == selected_ && filled == filledAtRest) {
        return;
    }
    rest = rest_;
    selected = selected_;
    filled = filledAtRest;
    update();
}

QColor AirBubbleItem::fill() const
{
    const AirStyle& air = AirStyle::instance();
    const qreal shown = level();
    const QColor to = air.color(selected);
    if (filled) {
        return shown > 0 ? mixed(air.color(rest), to, shown) : air.color(rest);
    }
    QColor from = to;
    from.setAlpha(0);
    return mixed(from, to, shown);
}

void AirBubbleItem::setHeld(bool held_)
{
    if (held == held_) {
        return;
    }
    held = held_;
    fade.reset();
    const qreal target = held ? 1.0 : 0.0;
    const AirStyle& air = AirStyle::instance();
    if (air.reducedMotion() || !drawn || !scene()) {
        heldLevel = target;
        update();
        return;
    }
    fade.reset(new QVariantAnimation);
    fade->setStartValue(heldLevel);
    fade->setEndValue(target);
    fade->setDuration(air.duration(AirTokens::Motion::tap));
    fade->setEasingCurve(air.easeStandard());
    // The connection goes with the animation, which goes with the item.
    QObject::connect(fade.get(), &QVariantAnimation::valueChanged, [this](const QVariant& value) {
        heldLevel = value.toReal();
        update();
    });
    fade->start();
}

bool AirBubbleItem::isHeld() const
{
    return held;
}

void AirBubbleItem::setLight(qreal level_)
{
    const qreal bounded = qBound<qreal>(0.0, level_, 1.0);
    if (qFuzzyCompare(1.0 + lightLevel, 1.0 + bounded)) {
        return;
    }
    lightLevel = bounded;
    update();
}

qreal AirBubbleItem::light() const
{
    return lightLevel;
}

qreal AirBubbleItem::level() const
{
    return qMax(heldLevel, lightLevel);
}
