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

#include <functional>

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 5.4, 7.2, 11, 13.3): setting, changing and taking off the lock of
 * this computer, in the vault of D1 kept in the settings folder. Each call runs Argon2id with the vault's parameters
 * where it needs the PIN: off the GUI thread. A vault is written whole or not at all.
 *
 * KHANDAQ (task 18, D8): the second slots hold the second space once one is made (makeSecond); until then, and once
 * it is deleted, they hold random bytes, drawn anew whenever a slot is written. A slot of the other space is kept as
 * it is while a space folder is there (Spaces::present): the main space cannot open the second's slot, nor the second
 * the main's, and a change of one space's PIN or recovery key leaves the other's. A new format, a lock made anew
 * without its vault and the lock taken off erase any second space (13.3, F11).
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

/** KHANDAQ (task 18, D8): what setting a PIN for a slot came to. */
enum class Change
{
    Written,
    /** Weak, or it opens the other slot (7.2): the same words to the person whatever the reason. */
    Refused,
    Failed,
};

/**
 * A new lock in folder: typed in format opens the main space (level 1, a new SK), with a new recovery key. On
 * Windows the vault is bound to this user by DPAPI (lock.pepper).
 *
 * KHANDAQ (task 18, D6): with sk, the new lock keeps that SK (a lock made anew after a recovery key opened it, 11), so
 * that the .lockkey files sealed under it (LockLevel) still open. KHANDAQ (task 18, D8): any second space goes.
 */
Result make(const QString& folder, const QString& typed, LockVault::Format format,
            const LockVault::SecretKey* sk = nullptr);

/**
 * A new PIN or password for the space whose slot opened (the main space, or since D8 the second), in the format in
 * force; its recovery key stays, and so does the other space's slot. Refused when weak or when it opens the other
 * slot.
 */
Change changePinOf(const QString& folder, const LockVault::Opened& opened, const QString& typed);
/** changePinOf, written or not. */
bool changePin(const QString& folder, const LockVault::Opened& opened, const QString& typed);

/**
 * Another format: typed in format opens the main space with the SK it had, and a new recovery key replaces the old
 * one, which the new header no longer lets open anything. Any second space goes with the old header (13.3).
 */
Result changeFormat(const QString& folder, const LockVault::Opened& opened, const QString& typed,
                    LockVault::Format format);

/** A new recovery key for the space whose slot opened; the old one opens nothing from then. */
Result newRecoveryKey(const QString& folder, const LockVault::Opened& opened);

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 11): after a recovery key or the profile's password opened the lock, the slot
 * of the space it opened written again in the vault in force: typed opens it, sk is its SK (the one a recovery key
 * opened, or a new one), and a new recovery key replaces its old one; the other space's slots stay. For the main space
 * of a computer without a second space it is make() with sk, as before. Refused or failed: nothing written.
 */
Result renew(const QString& folder, const QString& typed, int slot, const LockVault::SlotContents& contents,
             Change* change = nullptr);

/**
 * The lock taken off: the vault and its binding go, then the .lockkey of every profile (LockLevel), which opened only
 * through the vault; each of those profiles still opens with its password. KHANDAQ (task 18, D8): any second space
 * goes too. The count of wrong tries stays, as it is the device's.
 */
bool remove(const QString& folder);

/** KHANDAQ (task 18, D8): a second space made, and what it came to. */
struct Second
{
    Change change = Change::Failed;
    /** The recovery key of its slot (16 bytes). */
    QByteArray recoveryKey;
    /** Its id. */
    QByteArray id;
};

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 3.1, 5.4, 13.3, F11): a second space in the vault of folder, opened by typed
 * in the format in force (refused when weak or when it opens the main slot): a new id, a new SK and a random profile
 * secret sealed in its key.bin, then prepare (when given: an imported profile file put in its folder under the
 * secret), then its unlock slot (kind 2, level 2) and its recovery slot under a new recovery key, the main space's
 * slots kept; then every other folder under spaces/, whatever space it held, goes. Nothing of it is written when a
 * step fails before the vault.
 */
Second makeSecond(const QString& folder, const QString& typed,
                  const std::function<bool(const QByteArray& id, const QString& secret)>& prepare = {});

/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3): the second space deleted: its unlock and recovery slots filled with
 * random bytes, which takes its key, then every folder under spaces/. The main space's slots stay.
 */
bool removeSecond(const QString& folder);
} // namespace LockSetup
