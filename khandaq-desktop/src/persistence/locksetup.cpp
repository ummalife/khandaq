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

#include "locksetup.h"

#include "locklevel.h"
#include "locksession.h"

#include <QDir>
#include <QFile>
#include <QSaveFile>

#include <sodium.h>

namespace {
using namespace LockVault;

/** Overwrites bytes this code holds the only copy of. */
void sodiumWipe(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<size_t>(bytes.size()));
    }
    bytes.clear();
}

QString pathIn(const QString& folder, const QString& name)
{
    return QDir(folder).filePath(name);
}

/** The vault as it is in folder, and its header; false without one this version reads. */
bool readVault(const QString& folder, QByteArray& vault, Header& header)
{
    QFile file(pathIn(folder, LockSession::vaultFile));
    if (!file.open(QIODevice::ReadOnly)) {
        return false;
    }
    vault = file.readAll();
    return readHeader(vault, header);
}

/** The pepper of the binding: read or made for Windows, none for the others. */
bool pepperFor(const QString& folder, Binding binding, QByteArray& pepper)
{
    if (binding != Binding::Windows) {
        pepper.clear();
        return binding == Binding::None;
    }
    return windowsPepper(pathIn(folder, LockSession::pepperFile), pepper);
}

/** The key of unlock slot 0 for typed under header; false for input that is not of its format. */
bool unlockKeyFor(const QString& folder, const Header& header, const QString& typed, SecretKey& key)
{
    QByteArray input;
    if (!normalizeInput(typed, header.format, input)) {
        return false;
    }
    SecretKey x;
    const bool derived = argon2id(input, header.salt, header.passes, header.memoryKib, x);
    sodiumWipe(input);
    if (!derived) {
        return false;
    }
    QByteArray pepper;
    if (!pepperFor(folder, header.binding, pepper)) {
        return false;
    }
    SecretKey y;
    const bool bound = bind(x, header.binding, pepper, y);
    sodiumWipe(pepper);
    if (!bound) {
        return false;
    }
    key = unlockKey(y, 0);
    return true;
}

/** What the main space's slots hold, with the SK given. */
SlotContents mainContents(const SecretKey& sk)
{
    SlotContents contents;
    contents.kind = 1;
    contents.level = 1;
    contents.spaceId = QByteArray(spaceIdSize, '\0');
    QByteArray bytes = sk.toByteArray();
    contents.sk = SecretKey::fromBytes(bytes);
    sodiumWipe(bytes);
    return contents;
}

/** The recovery slot 0 of a new key under head. */
QByteArray recoverySlot(const QByteArray& head, const SecretKey& sk, QByteArray& recoveryKey)
{
    recoveryKey = randomBytes(recoveryKeySize);
    return sealSlot(head, SlotKind::Recovery, 0, recoverySlotKey(recoveryKey, 0), randomBytes(nonceSize),
                    mainContents(sk));
}

/** The slots as stored, in their order; recovery 0 is the bytes at its place. */
QByteArray slotAt(const QByteArray& vault, int place)
{
    return vault.mid(headerSize + place * slotSize, slotSize);
}

/** The vault whole, in place of the old one, or nothing. The second slots are drawn anew. */
bool writeVault(const QString& folder, const QByteArray& head, const QByteArray& unlock0, const QByteArray& recovery0)
{
    const QByteArray vault =
        buildVault(head, unlock0, randomBytes(slotSize), recovery0, randomBytes(slotSize));
    if (vault.size() != vaultSize) {
        return false;
    }
    QSaveFile file(pathIn(folder, LockSession::vaultFile));
    if (!file.open(QIODevice::WriteOnly) || file.write(vault) != vault.size()) {
        file.cancelWriting();
        return false;
    }
    return file.commit();
}
} // namespace

namespace LockSetup {
bool acceptable(const QString& typed, LockVault::Format format)
{
    QByteArray input;
    // A password of nothing is no lock.
    if (!normalizeInput(typed, format, input) || input.isEmpty()) {
        return false;
    }
    const bool weak = format != Format::Password && weakReason(input) != WeakReason::None;
    sodiumWipe(input);
    return !weak;
}

Result make(const QString& folder, const QString& typed, LockVault::Format format, const LockVault::SecretKey* kept)
{
    Result result;
    if (!ready() || !acceptable(typed, format)) {
        return result;
    }
    Header header;
    header.salt = randomBytes(saltSize);
    header.binding = localBinding();
    header.format = format;
    const QByteArray head = headerBytes(header);
    SecretKey key;
    if (!unlockKeyFor(folder, header, typed, key)) {
        return result;
    }
    QByteArray fresh = kept ? kept->toByteArray() : randomBytes(keySize);
    const SecretKey sk = SecretKey::fromBytes(fresh);
    sodiumWipe(fresh);
    const QByteArray unlock0 = sealSlot(head, SlotKind::Unlock, 0, key, randomBytes(nonceSize), mainContents(sk));
    QByteArray recoveryKey;
    const QByteArray recovery0 = recoverySlot(head, sk, recoveryKey);
    result.written = writeVault(folder, head, unlock0, recovery0);
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    return result;
}

bool changePin(const QString& folder, const LockVault::Opened& opened, const QString& typed)
{
    QByteArray vault;
    Header header;
    if (opened.slot != 0 || !readVault(folder, vault, header) || !acceptable(typed, header.format)) {
        return false;
    }
    const QByteArray head = headerBytes(header);
    SecretKey key;
    if (!unlockKeyFor(folder, header, typed, key)) {
        return false;
    }
    const QByteArray unlock0 =
        sealSlot(head, SlotKind::Unlock, 0, key, randomBytes(nonceSize), mainContents(opened.contents.sk));
    return writeVault(folder, head, unlock0, slotAt(vault, 2));
}

Result changeFormat(const QString& folder, const LockVault::Opened& opened, const QString& typed,
                    LockVault::Format format)
{
    Result result;
    QByteArray vault;
    Header header;
    if (opened.slot != 0 || !readVault(folder, vault, header) || !acceptable(typed, format)) {
        return result;
    }
    header.format = format;
    header.salt = randomBytes(saltSize);
    const QByteArray head = headerBytes(header);
    SecretKey key;
    if (!unlockKeyFor(folder, header, typed, key)) {
        return result;
    }
    const QByteArray unlock0 =
        sealSlot(head, SlotKind::Unlock, 0, key, randomBytes(nonceSize), mainContents(opened.contents.sk));
    QByteArray recoveryKey;
    const QByteArray recovery0 = recoverySlot(head, opened.contents.sk, recoveryKey);
    result.written = writeVault(folder, head, unlock0, recovery0);
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    return result;
}

Result newRecoveryKey(const QString& folder, const LockVault::Opened& opened)
{
    Result result;
    QByteArray vault;
    Header header;
    if (opened.slot != 0 || !readVault(folder, vault, header)) {
        return result;
    }
    const QByteArray head = headerBytes(header);
    QByteArray recoveryKey;
    const QByteArray recovery0 = recoverySlot(head, opened.contents.sk, recoveryKey);
    result.written = writeVault(folder, head, slotAt(vault, 0), recovery0);
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    return result;
}

bool remove(const QString& folder)
{
    const QString vault = pathIn(folder, LockSession::vaultFile);
    const QString pepper = pathIn(folder, LockSession::pepperFile);
    const bool vaultGone = !QFile::exists(vault) || QFile::remove(vault);
    const bool pepperGone = !QFile::exists(pepper) || QFile::remove(pepper);
    if (!vaultGone) {
        return false;
    }
    // KHANDAQ (task 18, D6): without the vault no .lockkey opens; each profile opens with its password again.
    bool keysGone = true;
    for (const QString& profile : LockLevel::profiles(folder)) {
        keysGone = LockLevel::remove(folder, profile) && keysGone;
    }
    return pepperGone && keysGone;
}
} // namespace LockSetup
