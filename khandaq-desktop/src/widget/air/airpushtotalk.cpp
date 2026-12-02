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

#include "airpushtotalk.h"

#include <QKeyEvent>

bool AirPushToTalk::isStart(const QKeyEvent& event) const
{
    return !isHeld && !event.isAutoRepeat() && event.key() == Qt::Key_P
           && event.modifiers().testFlag(Qt::ControlModifier);
}

AirPushToTalk::Mic AirPushToTalk::start(bool muted)
{
    if (isHeld) {
        return Mic::Keep;
    }
    isHeld = true;
    mutedBefore = muted;
    return muted ? Mic::On : Mic::Keep;
}

AirPushToTalk::Mic AirPushToTalk::release(const QKeyEvent& event)
{
    // Qt::Key_Control is Command on macOS, as Qt::ControlModifier is.
    if (event.isAutoRepeat() || (event.key() != Qt::Key_P && event.key() != Qt::Key_Control)) {
        return Mic::Keep;
    }
    return stop();
}

AirPushToTalk::Mic AirPushToTalk::stop()
{
    if (!isHeld) {
        return Mic::Keep;
    }
    isHeld = false;
    return mutedBefore ? Mic::Off : Mic::Keep;
}

bool AirPushToTalk::held() const
{
    return isHeld;
}
