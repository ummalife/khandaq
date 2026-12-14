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

#include "src/persistence/locksession.h"
#include "src/persistence/lockvault.h"

#include <QByteArray>
#include <QDir>
#include <QFile>
#include <QString>

/**
 * KHANDAQ (task 18, D2): a lock vault for the tests of the lock screen and the cover, with a light Argon2id
 * (t = 1, 1 MiB) so that an attempt takes milliseconds.
 */
namespace LockVaultKit {
/**
 * A vault in folder: the main space behind pin (format 6, or a password), and its recovery key. KHANDAQ
 * (DESIGN-spaces.md 5.5): binding Windows binds it to pepper, which no file holds: a test's stand-in for a pepper
 * DPAPI does not give back.
 */
inline QByteArray makeVault(const QString& folder, const QString& pin, LockVault::Format format,
                            LockVault::Binding binding = LockVault::Binding::None,
                            const QByteArray& pepper = QByteArray())
{
    using namespace LockVault;
    Header header;
    header.passes = 1;
    header.memoryKib = 1024;
    header.salt = randomBytes(saltSize);
    header.format = format;
    header.binding = binding;
    const QByteArray head = headerBytes(header);

    QByteArray input;
    normalizeInput(pin, format, input);
    SecretKey x;
    argon2id(input, header.salt, header.passes, header.memoryKib, x);
    SecretKey y;
    bind(x, binding, pepper, y);

    SlotContents contents;
    contents.kind = 1;
    contents.level = 1;
    contents.spaceId = QByteArray(spaceIdSize, '\0');
    contents.sk = SecretKey::fromBytes(randomBytes(keySize));
    const QByteArray unlockSlot = sealSlot(head, SlotKind::Unlock, 0, unlockKey(y, 0), randomBytes(nonceSize), contents);

    const QByteArray recovery = randomBytes(recoveryKeySize);
    SlotContents again;
    again.kind = 1;
    again.level = 1;
    again.spaceId = QByteArray(spaceIdSize, '\0');
    again.sk = SecretKey::fromBytes(contents.sk.toByteArray());
    const QByteArray recoverySlot =
        sealSlot(head, SlotKind::Recovery, 0, recoverySlotKey(recovery, 0), randomBytes(nonceSize), again);

    QFile file(QDir(folder).filePath(LockSession::vaultFile));
    file.open(QIODevice::WriteOnly);
    file.write(buildVault(head, unlockSlot, randomBytes(slotSize), recoverySlot, randomBytes(slotSize)));
    return recovery;
}
} // namespace LockVaultKit
