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

#include "airstartlock.h"

#include "airlockscreen.h"

#include "src/persistence/locklevel.h"
#include "src/persistence/locksession.h"

#include <QApplication>
#include <QTimer>

#ifdef KHANDAQ_SCREENSHOT_HOOK
#include <QDebug>
#include <QKeyEvent>
#endif

AirStartLock::AirStartLock(const QString& folder_, const QString& profile_, std::unique_ptr<LockSession> session_,
                           PasswordCheck check, QWidget* parent)
    : QDialog(parent)
    , folder(folder_)
    , profile(profile_)
    , session(std::move(session_))
    , typedPassword(std::make_shared<QString>())
{
    setWindowTitle(QApplication::applicationName());
    setMinimumSize(360, 520);
    resize(460, 640);
    AirLockScreen::PasswordCheck profilePassword;
    if (check) {
        // Off the GUI thread (LockSession::attemptPassword): what opened the profile's file is kept to open it.
        const std::shared_ptr<QString> kept = typedPassword;
        profilePassword = [check, kept](const QString& typed) {
            const bool opens = check(typed);
            if (opens) {
                *kept = typed;
            }
            return opens;
        };
    }
    lockScreen = new AirLockScreen(this, *session, std::move(profilePassword));
    lockScreen->setObjectName(QStringLiteral("startLockScreen"));
    connect(lockScreen, &AirLockScreen::unlocked, this, &AirStartLock::opened);
    connect(lockScreen, &AirLockScreen::eraseDue, this, [this] {
        // DESIGN-spaces.md 6, 11: the marker and the lock now; the rest at the next start, before any profile.
        if (beginErase && beginErase()) {
            result.kind = Outcome::Kind::Erase;
            accept();
        }
    });
    QTimer::singleShot(0, lockScreen, &AirLockScreen::open);
#ifdef KHANDAQ_SCREENSHOT_HOOK
    playShotHook();
#endif
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
/**
 * Test builds only (cmake -DKHANDAQ_SCREENSHOT_HOOK=ON): KHANDAQ_START_LOCK_SHOT saves the window as a PNG once it
 * shows, then KHANDAQ_START_LOCK_TYPE is typed into the lock screen, key by key, as a person would.
 */
void AirStartLock::playShotHook()
{
    const QString shot = qEnvironmentVariable("KHANDAQ_START_LOCK_SHOT");
    const QString typed = qEnvironmentVariable("KHANDAQ_START_LOCK_TYPE");
    if (shot.isEmpty() && typed.isEmpty()) {
        return;
    }
    QTimer::singleShot(2000, this, [this, shot, typed] {
        if (!shot.isEmpty() && !grab().save(shot)) {
            qWarning() << "Start lock screenshot not saved";
        }
        for (const QChar key : typed) {
            QKeyEvent press(QEvent::KeyPress, Qt::Key_unknown, Qt::NoModifier, QString(key));
            QCoreApplication::sendEvent(lockScreen, &press);
            QKeyEvent release(QEvent::KeyRelease, Qt::Key_unknown, Qt::NoModifier, QString(key));
            QCoreApplication::sendEvent(lockScreen, &release);
        }
    });
}
#endif

AirStartLock::~AirStartLock()
{
    typedPassword->fill(QChar(0));
    result.password.fill(QChar(0));
}

const AirStartLock::Outcome& AirStartLock::outcome() const
{
    return result;
}

AirLockScreen* AirStartLock::screen() const
{
    return lockScreen;
}

void AirStartLock::opened(int slot, bool withoutPin)
{
    result.withoutPin = withoutPin;
    if (!typedPassword->isEmpty()) {
        // The profile's password opened the lock: it opens the profile as it is.
        result.kind = Outcome::Kind::Opened;
        result.password = *typedPassword;
        typedPassword->fill(QChar(0));
        typedPassword->clear();
        accept();
        return;
    }
    const std::shared_ptr<LockVault::Opened> taken = std::make_shared<LockVault::Opened>();
    if (slot == 1 && session->takeOpened(*taken)) {
        // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3): the second space opens, the profile of this start does not.
        result.kind = Outcome::Kind::Space;
        result.slot = taken;
        accept();
        return;
    }
    const bool slotTaken = slot == 0 && session->takeOpened(*taken);
    if (slotTaken && withoutPin) {
        // A recovery key: the new PIN keeps this SK, and with it every .lockkey of the computer.
        result.slot = taken;
    }
    QString password;
    if (slotTaken && LockLevel::read(folder, profile, taken->contents.sk, password)) {
        result.kind = Outcome::Kind::Opened;
        result.password = password;
    } else {
        // The lock opened, and the file did not: the profile's password, at sign-in.
        result.kind = Outcome::Kind::KeyFailed;
    }
    password.fill(QChar(0));
    accept();
}
