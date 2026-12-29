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

#include <QString>

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality of Settings > Calls, HD
 * by default or Full HD by choice, for the camera of a call and for the videos recorded in the app
 * (Camera of the attach menu; circles keep their 480 lines). Settings keeps it as
 * Video/cameraQuality, as iOS keeps its own: "fullhd" reads as Full HD, any other value or none as
 * HD. A call takes the choice as it is when the call begins.
 */
namespace Air {
namespace CameraQuality {

enum class Choice
{
    Hd,
    FullHd,
};

/** What Video/cameraQuality keeps for a choice: "hd" or "fullhd". */
QString key(Choice choice);
/** Full HD for "fullhd"; HD for any other value, for none and for one that cannot be read. */
Choice fromKey(const QString& value);

/** The lines a call's picture climbs to: 720 in HD, 1080 in Full HD. */
constexpr int callLines(Choice choice)
{
    return choice == Choice::FullHd ? 1080 : 720;
}

/** The most a call's video climbs to, in kbit/s: 2000 in HD, 4000 in Full HD. */
constexpr int callCeilingKbps(Choice choice)
{
    return choice == Choice::FullHd ? 4000 : 2000;
}

/**
 * The quality in force: Full HD only when it is chosen and the camera's pictures have 1080 lines
 * or more on their short side; HD otherwise, as where the device cannot give Full HD.
 */
constexpr Choice acting(Choice chosen, int lines)
{
    return chosen == Choice::FullHd && lines >= 1080 ? Choice::FullHd : Choice::Hd;
}

} // namespace CameraQuality
} // namespace Air
