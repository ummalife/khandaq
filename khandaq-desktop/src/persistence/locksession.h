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

#include "lockstore.h"
#include "locktries.h"
#include "lockvault.h"

#include <QElapsedTimer>
#include <QObject>
#include <QString>

#include <functional>
#include <memory>

/**
 * KHANDAQ (task 18, D2): the attempts of the lock screen on this computer (docs/DESIGN-spaces.md 5.5, 6, 7.3):
 * the vault of D1 (lock.vault), the wrong tries of D2a (lock.state), the clocks of the system. An attempt runs off
 * the GUI thread (Argon2id takes its time), every attempt counts on the one counter whatever opened it, a try
 * during a wait is refused before anything typed is read, and no answer comes earlier than minimumAnswerMs after
 * the attempt, so a right and a wrong one cannot be told apart by their time. What was typed is wiped once read.
 */
class LockSession final : public QObject
{
    Q_OBJECT
public:
    static constexpr int minimumAnswerMs = 600;
    static const QString vaultFile;
    /** The DPAPI-protected pepper of the Windows binding, beside the vault. */
    static const QString pepperFile;

    /** The lock kept in folder (the settings folder). eraseOn: erase after ten wrong tries in a row (13.1). */
    explicit LockSession(const QString& folder, bool eraseOn = false, QObject* parent = nullptr);
    /** The same with the store of the wrong tries given: a test keeps it off the system's credential store. */
    LockSession(const QString& folder, const LockStore& store, QObject* parent = nullptr);

    /** Whether there is a vault this version reads. */
    bool available() const;
    /** KHANDAQ (task 18, D3): whether folder holds a vault this version reads, the lock of this device, and its
     * format; the store of the wrong tries is not read. */
    static bool exists(const QString& folder, LockVault::Format* format = nullptr);
    LockVault::Format format() const;
    /** Whether an attempt waits for its answer. */
    bool busy() const;

    /** What is left of a wait now, in seconds; the running clock is written, as each showing of the lock does. */
    qint64 waitLeft();
    /** KHANDAQ (K5, X-2; DESIGN-spaces.md 7.3): the tries left the lock says now, -1 when it says none. */
    int remaining() const;

    /** An attempt with a PIN or a password, in the vault's format. */
    void attemptPin(QString typed);
    /** An attempt with a recovery key; false, and nothing counted, for text that is no recovery key. */
    bool attemptRecovery(const QString& typed);
    /** An attempt with the profile's password: check runs off the GUI thread and says whether it opens. */
    void attemptPassword(std::function<bool()> check);

    /** The store of the wrong tries, for a test that reads what was kept. */
    LockStore& store();
    /** KHANDAQ (task 18, D10): the folder of the lock, the settings folder. */
    QString folderOfLock() const;
    /**
     * KHANDAQ (task 18, D3): the slot the last right PIN, password or recovery key opened, and what it holds, taken
     * once: what changes the lock reseals it (LockSetup). False after the profile's password, which opens no slot.
     */
    bool takeOpened(LockVault::Opened& opened);

signals:
    /** A right attempt opened the slot (0 the main space, 1 the second); recovery when a recovery key did it. */
    void opened(int slot, bool recovery);
    /** A wrong attempt: what the lock says from n = 7 when erasing is on (-1 otherwise), and the wait it starts. */
    void wrong(int remaining, qint64 wait);
    /** An attempt during a wait, refused unread: the wait that is left. */
    void refused(qint64 wait);
    /**
     * KHANDAQ (DESIGN-spaces.md 5.5): the binding gave no answer (Windows: DPAPI did not give the pepper back, or it
     * is not there), so nothing was checked: the try is not counted. The recovery key still opens the lock.
     */
    void unbound();
    /** The tenth wrong try in a row with erasing on: every space, the vault and the keys are to go. */
    void eraseDue();

private:
    void readVault();
    /** Whether the binding of the vault answers: its pepper read, again if it did not answer before. */
    bool bindingAnswers();
    /** The answer to an attempt the binding could not check, after the same time as any other. */
    void answerUnbound();
    /** check says the slot that opened, or -1; discard wipes what it holds when it does not run. */
    void run(std::function<int(LockVault::Opened&)> check, bool recovery, std::function<void()> discard);
    void answer(int slot, bool recovery, const std::shared_ptr<LockVault::Opened>& found);

    QString folder;
    QByteArray vault;
    LockVault::Header header;
    bool headerRead = false;
    LockStore lockStore;
    LockTries::Lock lock;
    QByteArray pepper;
    bool running = false;
    /** What the last right attempt opened, until taken. */
    LockVault::Opened kept;
    bool keptValid = false;
    QElapsedTimer sinceAsked;
};
