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
#include "chatlinecontent.h"

#include <QObject>

/**
 * KHANDAQ (01.12.2026, #102): a widget that stands in a bubble of the log (a file, an album),
 * through its proxy (ChatLineContentProxy): what the line asks of its contents is asked of the
 * widget.
 */
class AirBubbleBody
{
public:
    AirBubbleBody() = default;
    virtual ~AirBubbleBody();

    AirBubbleBody(const AirBubbleBody&) = delete;
    AirBubbleBody& operator=(const AirBubbleBody&) = delete;

    /** As ChatLineContent::measureWithin; nothing is laid out. */
    virtual ChatLineContent::Measure measureWithin(int most) const = 0;
    /** As ChatLineContent::picture. */
    virtual ChatLineContent::Picture picture() const = 0;
    /** As ChatLineContent::setBubbleOutline. */
    virtual void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners) = 0;
    /** As ChatLineContent::lastBaseline. */
    virtual qreal lastBaseline() const = 0;
    /** As ChatLineContent::setBubbleInks. */
    virtual void setBubbleInks(const AirBubble::Inks& inks) = 0;
    /** As ChatLineContent::setMetaPlate: nothing, for a body that draws nothing under it. */
    virtual void setMetaPlate(const QRectF& plate);
};

Q_DECLARE_INTERFACE(AirBubbleBody, "chat.khandaq.AirBubbleBody")
