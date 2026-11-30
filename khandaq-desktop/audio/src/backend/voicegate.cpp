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

#include "voicegate.h"

#include <algorithm>

// Defined here too: std::min and QCOMPARE take them by reference (C++11).
constexpr int VoiceGate::hangoverFrames;
constexpr int VoiceGate::lookbackFrames;

int VoiceGate::frame(double volume, double threshold)
{
    if (volume >= threshold) {
        const int out = open ? 1 : 1 + heldBack;
        open = true;
        hold = hangoverFrames;
        heldBack = 0;
        return out;
    }
    if (open && hold > 0) {
        --hold;
        return 1;
    }
    open = false;
    heldBack = std::min(heldBack + 1, lookbackFrames);
    return 0;
}

bool VoiceGate::isOpen() const
{
    return open;
}

int VoiceGate::held() const
{
    return heldBack;
}

void VoiceGate::reset()
{
    *this = VoiceGate();
}
