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

/**
 * KHANDAQ (calls audio, 30.11.2026): the threshold of the microphone (Settings > Audio): which
 * frames of the microphone a call sends. A frame as loud as the threshold opens it; it stays open
 * for the hangover after the last such frame, so that the quiet ends of words go too; and when it
 * opens, the frames just before go first (the lookback), for a word starts quieter than it goes
 * on. Before, a word lost what came before its first loud frame: at 5 % of the slider half of the
 * onsets.
 *
 * The defaults are what threshold_sim.py chose (calls audio, 30.11.2026). Pure, not thread safe.
 */
class VoiceGate
{
public:
    /** The frames the gate stays open after the last loud one: 300 ms of 20 ms frames. */
    static constexpr int hangoverFrames = 15;
    /** The frames before a loud one that go when it opens: 100 ms. */
    static constexpr int lookbackFrames = 5;

    /**
     * A frame of volume (0..1) against threshold. Returns the frames that go now: 0 while it is
     * closed, 1 (this one) while it is open, and 1 + those held back when it opens: the backend
     * sends the held ones first, the oldest first.
     */
    int frame(double volume, double threshold);
    /** Whether the last frame opened the gate or found it open. */
    bool isOpen() const;
    /** The frames held back: the last of the closed ones, as many as lookbackFrames. */
    int held() const;
    void reset();

private:
    int hold = 0;
    int heldBack = 0;
    bool open = false;
};
