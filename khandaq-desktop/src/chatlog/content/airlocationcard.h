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

#include "../chatlinecontent.h"

#include "src/model/air/airlocation.h"

#include <QImage>
#include <QPainterPath>
#include <QString>

class ICoreSettings;
class LocationMapLoader;
class Style;

/**
 * KHANDAQ (28.11.2026): a place a phone shared, in the transcript, as the phones show one: its map,
 * 260 by 120 at most, with the dot of the place in the middle and the attribution OpenStreetMap
 * asks for, then "Location" and the coordinates in the caption. The map is fetched once the entry
 * comes into view (LocationMapLoader); until it is drawn, and without a network, the box shows the
 * glyph of a place at the same size, so the entry keeps its height when the map comes. A click
 * opens the place on openstreetmap.org; a copy and a screen reader take the coordinates, never the
 * words the place came as. KHANDAQ (01.12.2026, #102): in a bubble the map fills it from edge to
 * edge and is cut by its outline, and the words, in its inks, keep 12 px off the sides.
 */
class AirLocationCard : public ChatLineContent
{
    Q_OBJECT
public:
    /**
     * settings gives the proxy the tiles go through, without settings no map is fetched; style the
     * colour of a selection, as a text of the transcript has it.
     */
    AirLocationCard(const Air::Location& place, const ICoreSettings* settings, Style& style,
                    LocationMapLoader& maps);

    const Air::Location& location() const;
    /** The map is drawn: the box no longer shows the glyph. */
    bool showsMap() const;
    /** The box of the map in the card, at its start edge. */
    QRectF mapRect() const;
    /** Where the dot of the place is in the card. */
    QPointF markerPoint() const;

    void setWidth(float width) override;
    Measure measureWithin(qreal most) override;
    Picture picture() const override;
    void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners) override;
    qreal lastBaseline() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;
    QRectF boundingRect() const override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;

    // A selection takes the card whole: the coordinates are one piece.
    void selectionMouseMove(QPointF scenePos) override;
    void selectionStarted(QPointF scenePos) override;
    void selectionCleared() override;
    void selectionDoubleClick(QPointF scenePos) override;
    void selectionTripleClick(QPointF scenePos) override;
    bool isOverSelection(QPointF scenePos) const override;
    QString getSelectedText() const override;

    QString getText() const override;
    QString getSpokenText() const override;
    qreal getAscent() const override;
    void visibilityChanged(bool visible) override;
    void reloadTheme() override;

protected:
    void mousePressEvent(QGraphicsSceneMouseEvent* event) override;
    void mouseDoubleClickEvent(QGraphicsSceneMouseEvent* event) override;
    void mouseReleaseEvent(QGraphicsSceneMouseEvent* event) override;

private:
    void mapReady(const QString& readyKey);
    void select(bool on);
    qreal cardWidth() const;
    /** KHANDAQ (#102): the lines of the title and of the coordinates. */
    QRectF titleRect() const;
    QRectF coordinatesRect() const;

    const Air::Location place;
    const QString key;
    /** The place in the window of its map (Air::LocationMap::Layout::marker). */
    const QPointF placeInMap;
    const ICoreSettings* const settings;
    Style& style;
    LocationMapLoader& maps;
    QImage map;
    qreal width = 0;
    bool selected = false;
    bool pressed = false;
    /** KHANDAQ (#102): the card stands in a bubble, in these inks; outside one in the log's. */
    bool inBubble = false;
    AirTokens::Color inkColor = AirTokens::Color::Ink;
    AirTokens::Color metaColor = AirTokens::Color::Ink2;
    AirTokens::Color glyphColor = AirTokens::Color::Ink3;
    AirTokens::Color groundColor = AirTokens::Color::Sunken;
    /** What the bubble leaves of the map; empty outside one. */
    QPainterPath mapShape;
    QRectF outlineBox;
    AirBubble::Corners outlineCorners;
};
