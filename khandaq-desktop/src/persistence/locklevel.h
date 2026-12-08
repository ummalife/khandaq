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

#include <QString>
#include <QStringList>

#include <functional>

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 5.1, 5.6): level 2 of a profile on the desktop, where the profile's
 * secret is its password. At level 2 the password lives only in <name>.lockkey beside <name>.tox, sealed under the SK
 * of the main slot of the computer's lock vault (the key.bin of 5.4: KHQSKEY1, a nonce, XChaCha20-Poly1305 with the
 * main space's id in the associated data), and no copy of it stays in the system's credential store: at a start the
 * PIN (or the recovery key) opens the slot, the slot's SK opens the file, and the password opens the profile.
 *
 * Only a profile with a password of its own takes level 2, so its password always opens it too: a file that does
 * not open (damaged, or sealed under an SK the vault no longer holds) leads back to the password, never to a lock
 * out. Each profile of the computer has its level; they share the main slot, whose SK a new PIN, format or recovery
 * key keeps.
 *
 * Every move keeps a way in at each step: to level 2 the file is written and read back before the copy goes; back,
 * the copy is written and read back (when the profile logs in by itself) before the file goes. Nothing here logs a
 * name, a path or the password.
 */
namespace LockLevel {
/** The ending of the file of a profile at level 2, after its name, in the settings folder. A function, not a global
 * object: lists of other files built at static initialization take it (LockErase). */
QString fileSuffix();
/** No file of this kind is larger: a password of a profile is short. */
constexpr int maxFileSize = 4096;

/** The file of profile at level 2 in folder (the settings folder). */
QString pathOf(const QString& folder, const QString& profile);
/** Whether profile is at level 2: its file is there. */
bool isOn(const QString& folder, const QString& profile);
/** The profiles of folder at level 2, sorted. */
QStringList profiles(const QString& folder);
/**
 * Whether the system's credential store may keep a copy of the password of profile: never at level 2 (DESIGN-spaces.md
 * 5.1, "removed and never written again").
 */
bool copyAllowed(const QString& folder, const QString& profile);

/** The copy of a password in the system's credential store, as CredentialStore keeps it; a test gives its own. */
struct CopyStore
{
    /** Whether the system has a store at all; without one no copy was ever kept. */
    bool supported = false;
    std::function<bool(const QString& profile, QString& password)> load;
    std::function<bool(const QString& profile, const QString& password)> save;
    std::function<bool(const QString& profile)> remove;
};
/** CredentialStore, where the system has one. */
CopyStore systemStore();

/** password sealed under sk into the file of profile, whole or not at all (a temporary file, synced, then renamed),
 * readable by this user only. */
bool write(const QString& folder, const QString& profile, const LockVault::SecretKey& sk, const QString& password);
/** The password in the file of profile; false for no file, one too large, a damaged one or another SK. */
bool read(const QString& folder, const QString& profile, const LockVault::SecretKey& sk, QString& password);
/** The file of profile gone; true when there is none now. */
bool remove(const QString& folder, const QString& profile);
/** The file of from renamed for to, as the profile's other files are; true when from had none. */
bool rename(const QString& folder, const QString& from, const QString& to);

/**
 * Level 2 for profile, whose password is password (checked by the caller against the profile's file): the file
 * written and read back, then the copy in the credential store removed. False, with the copy where it was and no
 * file, when a step failed.
 */
bool turnOn(const QString& folder, const QString& profile, const LockVault::SecretKey& sk, const QString& password,
            const CopyStore& store);
/**
 * Back to level 1: the password read from the file; when the profile logs in by itself (autoLogin) and the system
 * has a store, its copy written and read back; then the file removed. A file that does not open leaves nothing to
 * write: it goes, and the profile asks for its password at the next start. False, with the file kept, when the copy
 * could not be written or read back, or the file could not be removed.
 */
bool turnOff(const QString& folder, const QString& profile, const LockVault::SecretKey& sk, bool autoLogin,
             const CopyStore& store);
} // namespace LockLevel
