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

#include "src/persistence/lockvault.h"

#include <QDialog>
#include <QString>

#include <functional>
#include <memory>

class AirLockScreen;
class LockSession;

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 5.6, 11): the lock screen of a start, in a window of its own, before a
 * profile at level 2 opens by itself. A right PIN opens the main slot, whose SK opens the profile's .lockkey, whose
 * password opens the profile; "Forgot PIN?" offers the recovery key (the same way through the slot), the profile's
 * password (which opens it as it is) and Erase everything. Nothing of the profile is read before that.
 *
 * A .lockkey that does not open after a right PIN is no lock out: the start goes on to the sign-in window, which asks
 * for the profile's password, and the main window then does not ask for the PIN again.
 */
class AirStartLock final : public QDialog
{
    Q_OBJECT
public:
    /** Whether the password opens the profile's file; empty for a profile without one. */
    using PasswordCheck = std::function<bool(const QString&)>;

    struct Outcome
    {
        enum class Kind
        {
            /** The window was closed: the sign-in window comes, as without level 2. */
            Closed,
            /** The lock opened and the .lockkey gave the password. */
            Opened,
            /** The lock opened, and the .lockkey did not: the profile's password is asked at sign-in. */
            KeyFailed,
            /** Erase everything was asked for (6, 11): it has begun, and the app starts again. */
            Erase,
            /** KHANDAQ (task 18, D8): the second space's PIN or recovery key opened its slot (slot holds it). */
            Space,
        };
        Kind kind = Kind::Closed;
        /** Opened: the profile's password. */
        QString password;
        /** Opened by a recovery key or the profile's password: a new PIN is set once the window shows (11). */
        bool withoutPin = false;
        /** What a recovery key opened (its SK), for the new PIN to keep it; null otherwise. Space: its slot. */
        std::shared_ptr<LockVault::Opened> slot;
    };

    /** The start lock of profile, its .lockkey in folder, on session; check is the profile's password check. */
    AirStartLock(const QString& folder, const QString& profile, std::unique_ptr<LockSession> session,
                 PasswordCheck check, QWidget* parent = nullptr);
    ~AirStartLock() override;

    /** What came of it, once the window closed. */
    const Outcome& outcome() const;
    /** The lock screen inside, for a test. */
    AirLockScreen* screen() const;

    /** Erase everything as it starts: the marker and the lock (LockErase::begin). A test puts its own in place. */
    std::function<bool()> beginErase;

private:
    void opened(int slot, bool withoutPin);
#ifdef KHANDAQ_SCREENSHOT_HOOK
    void playShotHook();
#endif

    QString folder;
    QString profile;
    std::unique_ptr<LockSession> session;
    AirLockScreen* lockScreen = nullptr;
    /** The password typed at "Use the profile password" that opened the lock, written by its check. */
    std::shared_ptr<QString> typedPassword;
    Outcome result;
};
