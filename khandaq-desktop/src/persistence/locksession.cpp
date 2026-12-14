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

#include "locksession.h"

#include "spaces.h"

#include "src/platform/bootclock.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFutureWatcher>
#include <QTimer>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <memory>
#include <utility>

const QString LockSession::vaultFile = QStringLiteral("lock.vault");
const QString LockSession::pepperFile = QStringLiteral("lock.pepper");

namespace {


/** Overwrites the characters of a QString this code holds the only copy of. */
void wipe(QString& typed)
{
    typed.fill(QChar(0));
    typed.clear();
}
} // namespace

LockSession::LockSession(const QString& folder_, bool eraseOn, QObject* parent)
    : LockSession(folder_, LockStore::inFolder(folder_, eraseOn), parent)
{}

LockSession::LockSession(const QString& folder_, const LockStore& store_, QObject* parent)
    : QObject(parent)
    , folder(folder_)
    , lockStore(store_)
    , lock(lockStore.load())
{
    readVault();
}

void LockSession::readVault()
{
    QFile file(QDir(folder).filePath(vaultFile));
    if (file.open(QIODevice::ReadOnly)) {
        vault = file.readAll();
        headerRead = LockVault::readHeader(vault, header);
    }
    // KHANDAQ (DESIGN-spaces.md 5.5): read only; one that is not there or does not open is never made here
    // (bindingAnswers says so at the attempt).
    if (headerRead && header.binding == LockVault::Binding::Windows) {
        LockVault::windowsPepper(QDir(folder).filePath(pepperFile), pepper);
    }
}

bool LockSession::bindingAnswers()
{
    if (header.binding != LockVault::Binding::Windows) {
        return true;
    }
    // Asked again at each try: DPAPI may answer now what it did not when the lock came up.
    return !pepper.isEmpty() || LockVault::windowsPepper(QDir(folder).filePath(pepperFile), pepper);
}

void LockSession::answerUnbound()
{
    sinceAsked.start();
    // A wait in force is said first, as for any try; nothing is counted either way.
    const qint64 left = waitLeft();
    running = true;
    QTimer::singleShot(minimumAnswerMs, this, [this, left] {
        running = false;
        if (left > 0) {
            emit refused(left);
        } else {
            emit unbound();
        }
    });
}

bool LockSession::available() const
{
    return headerRead;
}

bool LockSession::exists(const QString& folder, LockVault::Format* format)
{
    QFile file(QDir(folder).filePath(vaultFile));
    if (!file.open(QIODevice::ReadOnly)) {
        return false;
    }
    LockVault::Header header;
    if (!LockVault::readHeader(file.readAll(), header)) {
        return false;
    }
    if (format) {
        *format = header.format;
    }
    return true;
}

LockVault::Format LockSession::format() const
{
    return header.format;
}

bool LockSession::busy() const
{
    return running;
}

LockStore& LockSession::store()
{
    return lockStore;
}

QString LockSession::folderOfLock() const
{
    return folder;
}

bool LockSession::takeOpened(LockVault::Opened& opened)
{
    if (!keptValid) {
        return false;
    }
    opened = std::move(kept);
    kept = LockVault::Opened();
    keptValid = false;
    return true;
}

qint64 LockSession::waitLeft()
{
    const qint64 left = lock.show(BootClock::bootId(), BootClock::monotonicSeconds(),
                                  QDateTime::currentSecsSinceEpoch());
    lockStore.save(lock);
    return left;
}

void LockSession::attemptPin(QString typed)
{
    if (!headerRead || running) {
        wipe(typed);
        return;
    }
    if (!bindingAnswers()) {
        wipe(typed);
        answerUnbound();
        return;
    }
    const QByteArray vaultBytes = vault;
    const QByteArray pepperBytes = pepper;
    // One buffer for what was typed, whatever copies of the check are made: the check wipes it in place once the
    // vault has read it, and no copy of the text is left behind.
    const std::shared_ptr<QString> secret = std::make_shared<QString>(std::move(typed));
    run(
        [vaultBytes, pepperBytes, secret](LockVault::Opened& opened) -> int {
            const bool open = LockVault::unlock(vaultBytes, *secret, opened, pepperBytes);
            wipe(*secret);
            return open ? opened.slot : -1;
        },
        false, [secret] { wipe(*secret); });
}

bool LockSession::attemptRecovery(const QString& typed)
{
    QByteArray key;
    if (!headerRead || !LockVault::readRecovery(typed, key)) {
        return false;
    }
    const QByteArray vaultBytes = vault;
    const std::shared_ptr<QByteArray> secret = std::make_shared<QByteArray>(std::move(key));
    run(
        [vaultBytes, secret](LockVault::Opened& opened) -> int {
            const bool open = LockVault::unlockWithRecovery(vaultBytes, *secret, opened);
            secret->fill('\0');
            return open ? opened.slot : -1;
        },
        true, [secret] { secret->fill('\0'); });
    return true;
}

int LockSession::remaining() const
{
    return lock.tries.remaining();
}

void LockSession::attemptPassword(std::function<bool()> check)
{
    // The profile's password opens the profile, not a slot: nothing is kept for it.
    run([check](LockVault::Opened&) -> int { return check() ? 0 : -1; }, false, [] {});
}

void LockSession::run(std::function<int(LockVault::Opened&)> check, bool recovery, std::function<void()> discard)
{
    if (running) {
        discard();
        return;
    }
    sinceAsked.start();
    const qint64 left = waitLeft();
    if (left > 0) {
        discard();
        // Refused before anything typed is read: it counts for nothing.
        const int delay = std::max<qint64>(0, minimumAnswerMs - sinceAsked.elapsed());
        QTimer::singleShot(delay, this, [this, left] { emit refused(left); });
        return;
    }
    running = true;
    // Written by the check off the GUI thread, read here once it finished.
    const std::shared_ptr<LockVault::Opened> found = std::make_shared<LockVault::Opened>();
    auto* const watcher = new QFutureWatcher<int>(this);
    connect(watcher, &QFutureWatcher<int>::finished, this, [this, watcher, recovery, found] {
        int slot = watcher->result();
        watcher->deleteLater();
        // KHANDAQ (task 18, D8): without the second space (the build switch off), its slot opens nothing, as before it
        // could hold one: its PIN is a wrong one.
        if (slot == 1 && !Spaces::enabled()) {
            *found = LockVault::Opened();
            slot = -1;
        }
        answer(slot, recovery, found);
    });
    watcher->setFuture(QtConcurrent::run([check, found]() -> int { return check(*found); }));
}

void LockSession::answer(int slot, bool recovery, const std::shared_ptr<LockVault::Opened>& found)
{
    const LockTries::Attempt counted = lock.attempt(BootClock::bootId(), BootClock::monotonicSeconds(),
                                                    QDateTime::currentSecsSinceEpoch(), slot >= 0);
    lockStore.save(lock);
    // The SK of a slot that opened, kept for what changes the lock; any other answer keeps nothing.
    keptValid = counted.accepted && slot >= 0 && !found->contents.spaceId.isEmpty();
    kept = keptValid ? std::move(*found) : LockVault::Opened();
    const int delay = std::max<qint64>(0, minimumAnswerMs - sinceAsked.elapsed());
    QTimer::singleShot(delay, this, [this, counted, slot, recovery] {
        running = false;
        if (!counted.accepted) {
            emit refused(counted.wait);
        } else if (slot >= 0) {
            emit opened(slot, recovery);
        } else if (counted.erase) {
            emit eraseDue();
        } else {
            emit wrong(counted.remaining, counted.wait);
        }
    });
}
