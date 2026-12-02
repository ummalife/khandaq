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

class QKeyEvent;

/**
 * KHANDAQ (UX-1, 02.12.2026): Ctrl+P held is talk in a voice call of an old group (Command+P on
 * macOS), as the held button of Android's call of an old group: the mic is on while the keys are
 * held, and as it was before once they are let go. It used to turn the mic over at every press
 * and every release, the repeat of a held key among them, so a held key made it stutter, and a
 * mic already on went off while the keys were held.
 *
 * The repeat of a held key is neither a press nor a release. Letting go of either key ends it,
 * P or Ctrl, in either order; so does anything that takes the keys elsewhere, as their release
 * does not come back (the conversation hidden, the focus in another window or another part of
 * this one, the call left).
 */
class AirPushToTalk
{
public:
    /** What becomes of the mic of the call. */
    enum class Mic
    {
        Keep,
        On,
        Off,
    };

    /** Whether event starts talk: Ctrl+P going down, not its repeat, while nothing is held. */
    bool isStart(const QKeyEvent& event) const;
    /** Talk starts; muted: whether the mic of the call is off now. */
    Mic start(bool muted);
    /** A key came up: P or Ctrl, not a repeat, ends what is held. */
    Mic release(const QKeyEvent& event);
    /** The keys went elsewhere: what is held ends here. */
    Mic stop();
    bool held() const;

private:
    bool isHeld = false;
    bool mutedBefore = false;
};
