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
#include "spaces.h"

#include <QDir>
#include <QFile>
#include <QSaveFile>

#include <sodium.h>

namespace {
using namespace LockVault;

/** The places of the four slots in a vault, in their order. */
enum Place
{
    Unlock0 = 0,
    Unlock1 = 1,
    Recovery0 = 2,
    Recovery1 = 3,
};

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

/**
 * The pepper of the binding, none for the others. Windows: the one there, read; KHANDAQ (DESIGN-spaces.md 5.5) a new
 * one only for a vault made anew (fresh), when none is there or DPAPI does not give it back: the old vault's PINs
 * opened nothing then, and its recovery slots need no pepper. A vault that stays never gets a new one.
 */
bool pepperFor(const QString& folder, Binding binding, QByteArray& pepper, bool fresh)
{
    if (binding != Binding::Windows) {
        pepper.clear();
        return binding == Binding::None;
    }
    const QString path = pathIn(folder, LockSession::pepperFile);
    return windowsPepper(path, pepper) || (fresh && newWindowsPepper(path, pepper));
}

/**
 * The keys of both unlock slots for typed under header; false for input that is not of its format, or when the
 * binding gives no answer. fresh: for a vault made anew (pepperFor).
 */
bool unlockKeysFor(const QString& folder, const Header& header, const QString& typed, SecretKey& key0,
                   SecretKey& key1, bool fresh = false)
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
    if (!pepperFor(folder, header.binding, pepper, fresh)) {
        return false;
    }
    SecretKey y;
    const bool bound = bind(x, header.binding, pepper, y);
    sodiumWipe(pepper);
    if (!bound) {
        return false;
    }
    key0 = unlockKey(y, 0);
    key1 = unlockKey(y, 1);
    return true;
}

/** The key of unlock slot 0 for typed under header; false for input that is not of its format. */
bool unlockKeyFor(const QString& folder, const Header& header, const QString& typed, SecretKey& key,
                  bool fresh = false)
{
    SecretKey other;
    return unlockKeysFor(folder, header, typed, key, other, fresh);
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

/** KHANDAQ (task 18, D8): what the second space's slots hold: always level 2 (5.6). */
SlotContents secondContents(const QByteArray& id, const SecretKey& sk)
{
    SlotContents contents;
    contents.kind = 2;
    contents.level = 2;
    contents.spaceId = id;
    QByteArray bytes = sk.toByteArray();
    contents.sk = SecretKey::fromBytes(bytes);
    sodiumWipe(bytes);
    return contents;
}

/** What the slot of opened holds, as it is written again; false for a slot that holds no space of its index. */
bool contentsOf(int slot, const SlotContents& opened, SlotContents& contents)
{
    if (slot == 0 && opened.kind == 1) {
        contents = mainContents(opened.sk);
        return true;
    }
    if (slot == 1 && opened.kind == 2 && opened.spaceId.size() == spaceIdSize
        && opened.spaceId != QByteArray(spaceIdSize, '\0')) {
        contents = secondContents(opened.spaceId, opened.sk);
        return true;
    }
    return false;
}

/** A recovery slot of slot's index under a new recovery key, under head. */
QByteArray recoverySlot(const QByteArray& head, int slot, const SlotContents& contents, QByteArray& recoveryKey)
{
    recoveryKey = randomBytes(recoveryKeySize);
    return sealSlot(head, SlotKind::Recovery, slot, recoverySlotKey(recoveryKey, slot), randomBytes(nonceSize),
                    contents);
}

/** The slots as stored, in their order. */
QByteArray slotAt(const QByteArray& vault, int place)
{
    return vault.mid(headerSize + place * slotSize, slotSize);
}

/**
 * The vault whole, in place of the old one, or nothing. A slot given empty is drawn anew (it holds nothing), as is
 * every second slot while no space folder is there to keep.
 */
bool writeVault(const QString& folder, const QByteArray& head, QByteArray unlock0, QByteArray unlock1,
                QByteArray recovery0, QByteArray recovery1)
{
    // KHANDAQ (task 18, D8): the second space's slots stay only while it is there.
    if (!Spaces::present(folder)) {
        unlock1.clear();
        recovery1.clear();
    }
    for (QByteArray* const slot : {&unlock0, &unlock1, &recovery0, &recovery1}) {
        if (slot->isEmpty()) {
            *slot = randomBytes(slotSize);
        }
    }
    const QByteArray vault = buildVault(head, unlock0, unlock1, recovery0, recovery1);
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
    // A vault made anew: a Windows pepper that is not there, or that DPAPI does not give back, is made anew with it.
    if (!unlockKeyFor(folder, header, typed, key, true)) {
        return result;
    }
    QByteArray fresh = kept ? kept->toByteArray() : randomBytes(keySize);
    const SecretKey sk = SecretKey::fromBytes(fresh);
    sodiumWipe(fresh);
    const SlotContents contents = mainContents(sk);
    const QByteArray unlock0 = sealSlot(head, SlotKind::Unlock, 0, key, randomBytes(nonceSize), contents);
    QByteArray recoveryKey;
    const QByteArray recovery0 = recoverySlot(head, 0, contents, recoveryKey);
    // KHANDAQ (task 18, D8): a lock made anew has no second space; one there before opens nothing under it.
    Spaces::removeAll(folder);
    result.written = writeVault(folder, head, unlock0, QByteArray(), recovery0, QByteArray());
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    return result;
}

Change changePinOf(const QString& folder, const LockVault::Opened& opened, const QString& typed)
{
    QByteArray vault;
    Header header;
    SlotContents contents;
    if (!contentsOf(opened.slot, opened.contents, contents) || !readVault(folder, vault, header)) {
        return Change::Failed;
    }
    if (!acceptable(typed, header.format)) {
        return Change::Refused;
    }
    const QByteArray head = headerBytes(header);
    SecretKey keys[2];
    if (!unlockKeysFor(folder, header, typed, keys[0], keys[1])) {
        return Change::Failed;
    }
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 7.2): a PIN that opens the other space's slot is refused, in the same
    // words as a weak one.
    const int other = 1 - opened.slot;
    SlotContents probe;
    if (openSlot(vault, SlotKind::Unlock, other, keys[other], probe)) {
        return Change::Refused;
    }
    QByteArray stored[4] = {slotAt(vault, Unlock0), slotAt(vault, Unlock1), slotAt(vault, Recovery0),
                           slotAt(vault, Recovery1)};
    stored[opened.slot] =
        sealSlot(head, SlotKind::Unlock, opened.slot, keys[opened.slot], randomBytes(nonceSize), contents);
    return writeVault(folder, head, stored[0], stored[1], stored[2], stored[3]) ? Change::Written : Change::Failed;
}

bool changePin(const QString& folder, const LockVault::Opened& opened, const QString& typed)
{
    return changePinOf(folder, opened, typed) == Change::Written;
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
    const SlotContents contents = mainContents(opened.contents.sk);
    const QByteArray unlock0 = sealSlot(head, SlotKind::Unlock, 0, key, randomBytes(nonceSize), contents);
    QByteArray recoveryKey;
    const QByteArray recovery0 = recoverySlot(head, 0, contents, recoveryKey);
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3): the second space's PIN cannot be asked here, and its slot opens
    // nothing under the new header: it goes, with its folder.
    Spaces::removeAll(folder);
    result.written = writeVault(folder, head, unlock0, QByteArray(), recovery0, QByteArray());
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
    SlotContents contents;
    if (!contentsOf(opened.slot, opened.contents, contents) || !readVault(folder, vault, header)) {
        return result;
    }
    const QByteArray head = headerBytes(header);
    QByteArray stored[4] = {slotAt(vault, Unlock0), slotAt(vault, Unlock1), slotAt(vault, Recovery0),
                           slotAt(vault, Recovery1)};
    QByteArray recoveryKey;
    stored[Recovery0 + opened.slot] = recoverySlot(head, opened.slot, contents, recoveryKey);
    result.written = writeVault(folder, head, stored[0], stored[1], stored[2], stored[3]);
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    return result;
}

Result renew(const QString& folder, const QString& typed, int slot, const LockVault::SlotContents& opened,
             Change* change)
{
    Result result;
    const auto said = [change](Change value) {
        if (change) {
            *change = value;
        }
    };
    said(Change::Failed);
    QByteArray vault;
    Header header;
    SlotContents contents;
    if (!contentsOf(slot, opened, contents) || !readVault(folder, vault, header)) {
        return result;
    }
    if (!acceptable(typed, header.format)) {
        said(Change::Refused);
        return result;
    }
    if (slot == 0 && !Spaces::present(folder)) {
        // No second space to keep: the lock made anew, as before the second space.
        result = make(folder, typed, header.format, &contents.sk);
        said(result.written ? Change::Written : Change::Failed);
        return result;
    }
    const QByteArray head = headerBytes(header);
    SecretKey keys[2];
    if (!unlockKeysFor(folder, header, typed, keys[0], keys[1])) {
        return result;
    }
    SlotContents probe;
    if (openSlot(vault, SlotKind::Unlock, 1 - slot, keys[1 - slot], probe)) {
        said(Change::Refused);
        return result;
    }
    QByteArray stored[4] = {slotAt(vault, Unlock0), slotAt(vault, Unlock1), slotAt(vault, Recovery0),
                           slotAt(vault, Recovery1)};
    stored[slot] = sealSlot(head, SlotKind::Unlock, slot, keys[slot], randomBytes(nonceSize), contents);
    QByteArray recoveryKey;
    stored[Recovery0 + slot] = recoverySlot(head, slot, contents, recoveryKey);
    result.written = writeVault(folder, head, stored[0], stored[1], stored[2], stored[3]);
    if (result.written) {
        result.recoveryKey = recoveryKey;
    }
    sodiumWipe(recoveryKey);
    said(result.written ? Change::Written : Change::Failed);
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
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3): and without the vault no second space opens: it goes.
    const bool spacesGone = Spaces::removeAll(folder);
    return pepperGone && keysGone && spacesGone;
}

Second makeSecond(const QString& folder, const QString& typed,
                  const std::function<bool(const QByteArray& id, const QString& secret)>& prepare)
{
    Second made;
    QByteArray vault;
    Header header;
    if (!ready() || !readVault(folder, vault, header)) {
        return made;
    }
    if (!acceptable(typed, header.format)) {
        made.change = Change::Refused;
        return made;
    }
    const QByteArray head = headerBytes(header);
    SecretKey keys[2];
    if (!unlockKeysFor(folder, header, typed, keys[0], keys[1])) {
        return made;
    }
    // The main space's PIN is not the second's (7.2).
    SlotContents probe;
    if (openSlot(vault, SlotKind::Unlock, 0, keys[0], probe)) {
        made.change = Change::Refused;
        return made;
    }
    // Its secret first, in a folder of a new id: nothing opens it until the vault names it.
    const QByteArray id = Spaces::newId();
    QByteArray fresh = randomBytes(keySize);
    const SecretKey sk = SecretKey::fromBytes(fresh);
    sodiumWipe(fresh);
    QString secret = Spaces::newSecret();
    bool prepared = Spaces::writeSecret(folder, id, sk, secret);
    if (prepared && prepare) {
        prepared = prepare(id, secret);
    }
    secret.fill(QChar(0));
    secret.clear();
    if (!prepared) {
        QDir(Spaces::folderOf(folder, id)).removeRecursively();
        return made;
    }
    const SlotContents contents = secondContents(id, sk);
    const QByteArray unlock1 = sealSlot(head, SlotKind::Unlock, 1, keys[1], randomBytes(nonceSize), contents);
    QByteArray recoveryKey;
    const QByteArray recovery1 = recoverySlot(head, 1, contents, recoveryKey);
    if (!writeVault(folder, head, slotAt(vault, Unlock0), unlock1, slotAt(vault, Recovery0), recovery1)) {
        QDir(Spaces::folderOf(folder, id)).removeRecursively();
        sodiumWipe(recoveryKey);
        return made;
    }
    // F11: any earlier second space goes; its slot, overwritten, took its key already.
    Spaces::removeAll(folder, id);
    made.change = Change::Written;
    made.recoveryKey = recoveryKey;
    made.id = id;
    sodiumWipe(recoveryKey);
    return made;
}

bool removeSecond(const QString& folder)
{
    QByteArray vault;
    Header header;
    if (!readVault(folder, vault, header)) {
        return false;
    }
    // The slots first, which takes the key; then the folders, whose files nothing opens any more.
    const QByteArray head = headerBytes(header);
    if (!writeVault(folder, head, slotAt(vault, Unlock0), QByteArray(), slotAt(vault, Recovery0), QByteArray())) {
        return false;
    }
    return Spaces::removeAll(folder);
}
} // namespace LockSetup
