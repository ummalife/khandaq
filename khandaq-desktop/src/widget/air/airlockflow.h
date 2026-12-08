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

#include "src/persistence/locklevel.h"
#include "src/persistence/lockvault.h"

#include <QByteArray>
#include <QString>
#include <QStringList>

#include <functional>
#include <memory>

class AirDialog;
class Paths;
class LockSession;
class QObject;
class QWidget;

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 7.2, 11, 13.3): the questions that set, change and take off the lock,
 * in dialogs over the window of anchor (LockSetup does the work, off the GUI thread).
 *
 * What changes a lock that is set asks first for its PIN or password, which counts on the one counter of wrong tries
 * as at the lock screen: a wrong one is said in the lock's words, a wait is kept, and the tenth in a row with erasing
 * on calls eraseDue. A new PIN is typed twice and refused, with the same words whatever the reason, when weak (7.2).
 * A new recovery key is shown once; one not kept is said in one sentence (11).
 */
namespace AirLockFlow {
/** Where the lock is kept, and what a wrong try leads to. */
struct Place
{
    /** The settings folder. */
    QString folder;
    /** Erase after ten wrong tries in a row (13.1). */
    bool eraseOn = false;
    /** The tenth wrong try in a row with erasing on: everything is to go (6, 11). */
    std::function<void()> eraseDue;
    /** The session that tries the PIN in force; null for the one of folder (a test keeps its own store). */
    std::function<LockSession*(QObject* parent)> makeSession;
    /**
     * KHANDAQ (task 18, D8): the slot of the space that is open, 0 the main space or 1 the second: the PIN in force
     * is its PIN, and one that opens the other slot is said as a wrong one.
     */
    int slot = 0;

    /** KHANDAQ (task 18, D6; DESIGN-spaces.md 5.6): the profile that is open, for its level. */
    struct OpenProfile
    {
        /** Its name; empty without a profile. */
        QString name;
        /** Whether a password opens its file (Profile::passwordOpens); empty for a profile without a password. */
        std::function<bool(const QString&)> passwordOpens;
        /** Whether it logs in by itself at a start (Settings::getAutoLogin). */
        bool autoLogin = false;
        /** Where the copy of its password is kept (LockLevel::systemStore). */
        LockLevel::CopyStore store;
    };
    OpenProfile profile;
};

/** KHANDAQ (task 18, D6; DESIGN-spaces.md 11): what opened the lock without the PIN, for the lock made anew. */
struct Kept
{
    /** What a recovery key opened: the new lock keeps its SK, and every .lockkey with it. */
    std::shared_ptr<LockVault::Opened> slot;
    /** The profile's password that opened it: the open profile's .lockkey is sealed again under the new SK. */
    std::shared_ptr<QString> password;
};

/** Called once at the end: whether the lock changed. */
using Done = std::function<void(bool changed)>;

/** A new lock of 6 digits, then its recovery key. */
void turnOn(QWidget* anchor, const Place& place, Done done);
/**
 * The lock taken off, after its PIN. KHANDAQ (task 18, D6): while the open profile opens only with the PIN, that is
 * asked to be turned off first, and the lock stays on (done(true) once level 1 is back).
 */
void turnOff(QWidget* anchor, const Place& place, Done done);
/** A new PIN or password in the format in force, after the one in force; the recovery key stays. */
void changePin(QWidget* anchor, const Place& place, Done done);
/** Another format, after the PIN in force: a new PIN or password in it, and a new recovery key. */
void changeFormat(QWidget* anchor, const Place& place, LockVault::Format format, Done done);
/** A new recovery key, after the PIN in force. */
void newRecoveryKey(QWidget* anchor, const Place& place, Done done);
/**
 * After a recovery key or the profile's password opened the lock (11): a new PIN in the format in force, and a new
 * recovery key, for a lock made anew. KHANDAQ (task 18, D6): it keeps the SK a recovery key opened, so every .lockkey
 * still opens; after the profile's password there is no SK to keep, so the open profile's .lockkey is sealed again
 * under the new one, and those of the computer's other profiles go (each opens with its password).
 */
void setAfterForgot(QWidget* anchor, const Place& place, const Kept& kept, Done done);

/**
 * KHANDAQ (task 18, D6; DESIGN-spaces.md 5.6): "Open the profile only with the PIN" for the profile of place: the
 * question and its warning, the PIN in force and the profile's password, then LockLevel::turnOn.
 */
void levelTwoOn(QWidget* anchor, const Place& place, Done done);
/** Back to level 1 for the profile of place, after the PIN in force: LockLevel::turnOff. */
void levelTwoOff(QWidget* anchor, const Place& place, Done done);
/** Whether the profile of place is at level 2. */
bool levelTwoIsOn(const Place& place);
/** The profile name as a Place takes it: its password checked against its file where it has one (encrypted). */
Place::OpenProfile openProfile(const QString& name, bool encrypted, Paths& paths, bool autoLogin);
/** A recovery key shown once, as its 28 characters; done when the person closes it. */
void showRecoveryKey(QWidget* anchor, const QByteArray& key, std::function<void()> done);

/**
 * KHANDAQ (task 18, D8; docs/DESIGN-spaces.md 3.1, 13.3, F11): Create a second space, from the main space: the
 * question that says, every time, what it erases; the PIN in force; with fromFile, the profile file it takes (picked
 * by pickFile, its password asked when it has one, refused when it is the open profile, whose ID is ownId); a new PIN
 * of the format in force, typed twice and refused when weak or the main one; then LockSetup::makeSecond and its
 * recovery key, shown once.
 */
void createSpace(QWidget* anchor, const Place& place, bool fromFile, const QString& ownId,
                 std::function<QString(QWidget*)> pickFile, Done done);
/**
 * KHANDAQ (task 18, D8; DESIGN-spaces.md 13.3): Delete this space, from the second space: the question and its PIN once
 * more, then confirmed; the space is deleted by who closes it (Nexus), and done(true).
 */
void deleteSpace(QWidget* anchor, const Place& place, std::function<void()> confirmed, Done done);
/** The words a change of the lock that erases any second space adds, while the second space is offered (13.3). */
QString spaceEraseWords();

/**
 * KHANDAQ (task 18, D10; docs/DESIGN-spaces.md 11, 13.3): the question before Erase everything, over the window of
 * anchor. It names the profiles of this computer that go, says it cannot be undone, and acts only once its verb is
 * held for 3 seconds (a press without the hold, as a screen reader's, is asked once more): then confirmed runs.
 * Returned, so that the lock screen keeps it as its own; null when it could not be shown.
 */
AirDialog* askErase(QWidget* anchor, const QStringList& profiles, std::function<void()> confirmed);
/** What the question of Erase everything says goes: one profile, several, or only the lock. */
QString eraseWords(const QStringList& profiles);

/** "6 digits", "4 digits" or "Password", in the app's numerals. */
QString formatName(LockVault::Format format);
/** "Immediately", "1 minute" up to "1 hour", in the app's numerals. */
QString intervalName(int seconds);
} // namespace AirLockFlow
