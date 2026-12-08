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

#include "lockvault.h"

#include <QByteArray>
#include <QString>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 5.4, 7.2, 11, 13.3): setting, changing and taking off the lock of
 * this computer, in the vault of D1 kept in the settings folder. The desktop has the main space only (S1), so the
 * second slots always hold random bytes, drawn anew whenever a slot is written. Each call runs Argon2id with the
 * vault's parameters where it needs the PIN: off the GUI thread. A vault is written whole or not at all.
 *
 * What changes the lock asks first for the PIN in force, through LockSession, on the one counter of wrong tries:
 * its slot comes here opened (LockSession::takeOpened), never the PIN itself.
 */
namespace LockSetup {
/** Whether typed may become the PIN or the password of the main space in format: well formed and not weak (7.2). */
bool acceptable(const QString& typed, LockVault::Format format);

/** A vault written, and the recovery key it holds when the step made one (16 bytes, else empty). */
struct Result
{
    bool written = false;
    QByteArray recoveryKey;
};

/**
 * A new lock in folder: typed in format opens the main space (level 1, a new SK), with a new recovery key. On
 * Windows the vault is bound to this user by DPAPI (lock.pepper).
 *
 * KHANDAQ (task 18, D6): with sk, the new lock keeps that SK (a lock made anew after a recovery key opened it, 11), so
 * that the .lockkey files sealed under it (LockLevel) still open.
 */
Result make(const QString& folder, const QString& typed, LockVault::Format format,
            const LockVault::SecretKey* sk = nullptr);

/** A new PIN or password for the main space, in the format in force; its recovery key stays. */
bool changePin(const QString& folder, const LockVault::Opened& opened, const QString& typed);

/**
 * Another format: typed in format opens the main space with the SK it had, and a new recovery key replaces the old
 * one, which the new header no longer lets open anything.
 */
Result changeFormat(const QString& folder, const LockVault::Opened& opened, const QString& typed,
                    LockVault::Format format);

/** A new recovery key for the main space; the old one opens nothing from then. */
Result newRecoveryKey(const QString& folder, const LockVault::Opened& opened);

/**
 * The lock taken off: the vault and its binding go, then the .lockkey of every profile (LockLevel), which opened only
 * through the vault; each of those profiles still opens with its password. The count of wrong tries stays, as it is
 * the device's.
 */
bool remove(const QString& folder);
} // namespace LockSetup
