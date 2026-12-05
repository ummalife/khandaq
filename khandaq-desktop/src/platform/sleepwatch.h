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

#include <QObject>

#include <memory>

class QWidget;

/**
 * KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 22): the system says the computer woke from a
 * sleep. The core takes it as it takes a gap of its loop (WakeWatch): the passes start over as on
 * another network.
 *
 * - Windows: WM_POWERBROADCAST with PBT_APMRESUMEAUTOMATIC, which the main window is registered
 *   for (RegisterSuspendResumeNotification, Windows 8 and later) so that a Modern Standby machine
 *   sends it too (sleepwatch_win.cpp).
 * - macOS: NSWorkspaceDidWakeNotification, on the notification center of NSWorkspace
 *   (sleepwatch_osx.mm).
 * - Linux: logind's PrepareForSleep(false) on the system bus, in a build with Qt5DBus
 *   (sleepwatch_linux.cpp). A build without it, a Flatpak without the talk name of logind and a
 *   system without logind say nothing: the core has WakeWatch alone there.
 *
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.1): it also says when the screen turns off for the person, which
 * starts the auto-lock interval, and when it is back:
 * - Windows: PBT_APMSUSPEND, and WTS_SESSION_LOCK and WTS_SESSION_UNLOCK, which the main window is registered for
 *   (WTSRegisterSessionNotification, from wtsapi32 when it runs).
 * - macOS: NSWorkspace's will-sleep, screens-did-sleep and session-did-resign-active and their returns, and
 *   com.apple.screenIsLocked and screenIsUnlocked on the distributed notification center.
 * - Linux: PrepareForSleep(true), and the Lock and Unlock signals and LockedHint of this session at logind.
 */
class SleepWatch final : public QObject
{
    Q_OBJECT
public:
    /**
     * Watches for as long as the window lives, which owns it. Windows tells the main window, whose
     * native window this makes when it was never shown, as while it stays in the tray.
     */
    explicit SleepWatch(QWidget& window);
    ~SleepWatch() override;

signals:
    /** The computer woke. On the GUI thread; one wake may tell it more than once. */
    void woke();
    /** The screen turned off for the person: the session locked, or the computer going to sleep. */
    void screenOff();
    /** The session unlocked, or the screens came back on. A wake says woke(). */
    void screenOn();

private:
    class Source;
    std::unique_ptr<Source> source;
};
