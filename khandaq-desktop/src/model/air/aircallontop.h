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

#include <QPoint>
#include <QRect>
#include <QSize>
#include <QString>

/**
 * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md): the small window of a call that stays over
 * other programs while Khandaq's window is not in front: when it shows (section 2), its size (1.1)
 * and its place on a screen (1.2).
 */
namespace Air {
namespace CallOnTop {

/** The call the small window follows, as the band of its conversation has it. */
enum class Call
{
    None,
    /** Theirs rings for us. */
    Theirs,
    /** Ours rings on their side. */
    Ours,
    /** It is on. */
    On,
    /** We wait for them to come online, to call (CALL-02). */
    Waiting,
};

/** What section 2 of the contract reads. */
struct Scene
{
    Call call = Call::None;
    /** Khandaq's window is shown and not minimised. */
    bool windowShown = false;
    /**
     * Khandaq is the active program, and not only because a press on the small window made it so:
     * a window of Khandaq is in front.
     */
    bool active = false;
    /** The lock is up. */
    bool locked = false;
    /** Settings > Calls > Keep the call on top. */
    bool enabled = true;
    /** The system can keep a window over others (section 5). */
    bool canStayOnTop = true;
};

/** Whether the small window shows in scene (section 2). */
bool shows(const Scene& scene);

/** Whether a program on Qt's platform of that name can keep a window over others: Wayland cannot. */
bool canStayOnTop(const QString& platformName);

/** The size of the window of an audio call. */
QSize audioSize();
/**
 * The size of the window of a video call for their picture: the longer side 320, the shorter one
 * by the picture's shape and never under 180; 320 by 180 before their first picture (empty).
 */
QSize videoSize(const QSize& picture);

/** Between the window and the edges of the work area, the first time and when it is kept inside. */
int edgeGap();

/** The first place on a screen: the top end corner of its work area, edgeGap() in from both edges. */
QPoint firstPlace(const QRect& workArea, const QSize& size, bool rightToLeft);

/**
 * at moved so that the whole window stands in the work area; where the area is smaller than the
 * window, its top start corner stands at the area's.
 */
QPoint keptInside(const QRect& workArea, const QSize& size, const QPoint& at);

/** The name a screen's place is kept under: the screen's name and its size. */
QString screenKey(const QString& name, const QSize& size);

} // namespace CallOnTop
} // namespace Air
