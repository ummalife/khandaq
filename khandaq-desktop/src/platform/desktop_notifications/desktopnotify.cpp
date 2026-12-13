/*
    Copyright © 2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#if DESKTOP_NOTIFICATIONS
#include "desktopnotify.h"

#include <src/persistence/settings.h>

#include <libsnore/snore.h>

#include <QDebug>
#include <QThread>

DesktopNotify::DesktopNotify(Settings& settings_)
    : notifyCore{Snore::SnoreCore::instance()}
    , snoreIcon{":/img/icons/khandaq.svg"}
    , settings{settings_}
{

    notifyCore.loadPlugins(Snore::SnorePlugin::Backend);
    qDebug() << "primary notification backend:" << notifyCore.primaryNotificationBackend();

    snoreApp = Snore::Application("Khandaq", snoreIcon);

    notifyCore.registerApplication(snoreApp);

    connect(&notifyCore, &Snore::SnoreCore::notificationClosed, this, &DesktopNotify::onNotificationClose);
}

void DesktopNotify::closeShown()
{
    if (lastNotification.isValid()) {
        notifyCore.requestCloseNotification(lastNotification, Snore::Notification::CloseReasons::Dismissed);
        lastNotification = Snore::Notification();
    }
}

void DesktopNotify::notifyMessage(const NotificationData& notificationData)
{
    if(!(settings.getNotify() && settings.getDesktopNotify())) {
        return;
    }

    auto icon = notificationData.pixmap.isNull() ? snoreIcon : Snore::Icon(notificationData.pixmap);
    auto newNotification = Snore::Notification{snoreApp, Snore::Alert(), notificationData.title, notificationData.message, icon, 0};
    // KHANDAQ (inbox #85): the app plays its own sound for what comes, once and never twice
    // (docs/SOUNDS.md, rule 3), and none for what has none, a reaction among them. The toast of
    // Windows (snore's SnoreToast backend) played Windows' own sound with every notification;
    // "silent" runs it with -silent.
    newNotification.hints().setValue("silent", true);
    latestId = newNotification.id();

    if (lastNotification.isValid()) {
        // Workaround for broken updating behavior in snore. Snore increments
        // the message count when a notification is updated. Snore also caps the
        // number of outgoing messages at 3. This means that if we update
        // notifications more than 3 times we do not get notifications until the
        // user activates the notification.
        //
        // We work around this by closing the existing notification and replacing
        // it with a new one. We then only process the notification close if the
        // latest notification id is the same as the one we are closing. This allows
        // us to continue counting how many unread messages a user has until they
        // close the notification themselves.
        //
        // I've filed a bug on the snorenotify mailing list but the project seems
        // pretty dead. I filed a ticket on March 11 2020, and as of April 5 2020
        // the moderators have not even acknowledged the message. A previous message
        // got a response starting with "Snorenotify isn't that well maintained any more"
        // (see https://mail.kde.org/pipermail/snorenotify/2019-March/000004.html)
        // so I don't have hope of this being fixed any time soon
        notifyCore.requestCloseNotification(lastNotification, Snore::Notification::CloseReasons::Dismissed);
    }

    notifyCore.broadcastNotification(newNotification);
    lastNotification = newNotification;
}

void DesktopNotify::onNotificationClose(Snore::Notification notification)
{
    if (notification.id() == latestId) {
        lastNotification = {};
        emit notificationClosed();
        // KHANDAQ (inbox #91): a toast the person clicked closes as Activated (SnoreToast ends
        // with 0); one that timed out, was dismissed or gave way to the next does not.
        if (notification.closeReason() == Snore::Notification::Activated) {
            emit activated();
        }
    }
}
#endif
