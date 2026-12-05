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

#include <QByteArray>
#include <QString>
#include <QStringList>

#include <functional>

class AirDialog;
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
};

/** Called once at the end: whether the lock changed. */
using Done = std::function<void(bool changed)>;

/** A new lock of 6 digits, then its recovery key. */
void turnOn(QWidget* anchor, const Place& place, Done done);
/** The lock taken off, after its PIN. */
void turnOff(QWidget* anchor, const Place& place, Done done);
/** A new PIN or password in the format in force, after the one in force; the recovery key stays. */
void changePin(QWidget* anchor, const Place& place, Done done);
/** Another format, after the PIN in force: a new PIN or password in it, and a new recovery key. */
void changeFormat(QWidget* anchor, const Place& place, LockVault::Format format, Done done);
/** A new recovery key, after the PIN in force. */
void newRecoveryKey(QWidget* anchor, const Place& place, Done done);
/**
 * After a recovery key or the profile's password opened the lock (11): a new PIN in the format in force, and a new
 * recovery key, for a lock made anew. The desktop has the main space only (S1), at level 1, so nothing else holds
 * its SK.
 */
void setAfterForgot(QWidget* anchor, const Place& place, Done done);
/** A recovery key shown once, as its 28 characters; done when the person closes it. */
void showRecoveryKey(QWidget* anchor, const QByteArray& key, std::function<void()> done);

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
