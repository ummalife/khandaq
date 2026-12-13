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

#include <QAnimationDriver>
#include <QBasicTimer>
#include <QPointer>

#include <functional>

class QEvent;
class QTimerEvent;
class QWindow;

/**
 * KHANDAQ (APP-10): the app's animations once a frame of the screen, 120 times a second on a
 * ProMotion Mac, where Qt 5 steps every animation from a timer of 16 ms whatever the screen. The
 * window in front asks Qt for its next frame (QWindow::requestUpdate), which Qt delivers on macOS
 * from the display link of the window's screen, and each frame steps the animations once: in time
 * with the screen, and not a timer the system may wake late. Qt's 16 ms timer steps them instead
 * under Low Power Mode or Battery Saver, when the system asks for reduced motion, on a screen of
 * 60 Hz or less, and while no window on screen is in front. A frame that does not come within
 * 100 ms (the screen asleep, the window covered) is stepped by the timer, so an animation always
 * ends. Qt starts the driver with the first animation that runs and stops it after the last, so
 * at rest it costs nothing; a long animation takes another screen, window or power saver within a
 * second.
 *
 * Installed on macOS only (AppManager): there Qt delivers the frames from the display link. Qt 5
 * on Windows and Linux delivers them from a timer of its own, not measured there.
 */
class ScreenRateAnimationDriver final : public QAnimationDriver
{
    Q_OBJECT
public:
    /** The refresh rate in hertz of the screen of the window in front. */
    using Rate = std::function<qreal()>;
    /** Whether to step at Qt's 16 ms whatever the screen. */
    using Slowed = std::function<bool()>;
    /** The window whose frames step the animations, null for none. */
    using Front = std::function<QWindow*()>;

    /** The window in front, its screen's rate, slowed by a power saver or reduced motion. */
    explicit ScreenRateAnimationDriver(QObject* parent = nullptr);
    ScreenRateAnimationDriver(Rate rate, Slowed slowed, Front front, QObject* parent = nullptr);

    /** Qt's step, 60 Hz (QUnifiedTimer's default interval). */
    static constexpr int qtInterval = 16;
    /** How long a frame may stay away before the timer steps the animations. */
    static constexpr int frameWait = 100;
    /** Every how long a running driver asks the window, the rate and the power saver again. */
    static constexpr int recheckInterval = 1000;

    /**
     * Whether a screen of refreshRate hertz steps the animations once a frame: above 60 Hz, not
     * slowed.
     */
    static bool followsScreen(qreal refreshRate, bool slowedDown);
    /** The window with the focus, else the first of the app's windows on screen; null for none. */
    static QWindow* frontWindow();
    /**
     * The refresh rate of the screen of the window in front, else of the primary screen; 0 when
     * unknown.
     */
    static qreal frontScreenRate();

    /** The window whose frames step the animations now; null while Qt's timer does or none runs. */
    QWindow* steppingWindow() const;
    /** The step of the timer in milliseconds: Qt's 16 ms, or the wait for a frame; 0 at rest. */
    int timerInterval() const;

protected:
    void start() override;
    void stop() override;
    void timerEvent(QTimerEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void choose();
    void follow(QWindow* next);
    void askFrame();

    Rate rate;
    Slowed slowed;
    Front front;
    QPointer<QWindow> window;
    QBasicTimer timer;
    int timerStep = 0;
    bool frameAsked = false;
    qint64 frameAt = 0;
    qint64 checkedAt = 0;
};
