/*
    Copyright © 2015-2021 by The qTox Project Contributors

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

#pragma once

#include <QObject>
#include <QDateTime>
#include <QString>

#include <array>

enum class SystemMessageType
{
    // DO NOT CHANGE ORDER
    // These values are saved directly to the DB and read back, changing the
    // order will break persistence!
    fileSendFailed = 0,
    userJoinedGroup,
    userLeftGroup,
    peerNameChanged,
    peerStateChange,
    titleChanged,
    cleared,
    unexpectedCallEnd,
    outgoingCall,
    incomingCall,
    callEnd,
    messageSendFailed,
    selfJoinedGroup,
    selfLeftGroup,
};

struct SystemMessage
{
    using Args = std::array<QString, 4>;
    SystemMessageType messageType;
    QDateTime timestamp;
    Args args;

    /**
     * KHANDAQ (30.11.2026, owner task 9): the words of the row in the current language, with %1
     * and %2 where its arguments go (Air::systemRow puts them in as parts).
     */
    QString pattern() const
    {
        switch (messageType) {
        case SystemMessageType::fileSendFailed:
            return QObject::tr("Failed to send file \"%1\"");
        case SystemMessageType::userJoinedGroup:
            return QObject::tr("%1 has joined the group");
        case SystemMessageType::userLeftGroup:
            return QObject::tr("%1 has left the group");
        case SystemMessageType::peerNameChanged:
            return QObject::tr("%1 is now known as %2");
        case SystemMessageType::titleChanged:
            // KHANDAQ (inbox #13, 27.11): a group has one name, and this line says it was renamed.
            return QObject::tr("%1 renamed the group to %2");
        case SystemMessageType::cleared:
            return QObject::tr("Cleared");
        case SystemMessageType::unexpectedCallEnd:
            return QObject::tr("Call with %1 ended unexpectedly. %2");
        case SystemMessageType::callEnd:
            return QObject::tr("Call with %1 ended. %2");
        case SystemMessageType::peerStateChange:
            return QObject::tr("%1 is now %2", "e.g. \"Dubslow is now online\"");
        case SystemMessageType::outgoingCall:
            return QObject::tr("Calling %1");
        case SystemMessageType::incomingCall:
            return QObject::tr("%1 calling");
        case SystemMessageType::messageSendFailed:
            return QObject::tr("Message failed to send");
        case SystemMessageType::selfJoinedGroup:
            return QObject::tr("You have joined the group");
        case SystemMessageType::selfLeftGroup:
            return QObject::tr("You have left the group");
        }
        return {};
    }

    QString toString() const
    {
        // Both arguments at once: a "%1" or a "%2" in a name stays as it is.
        switch (messageType) {
        case SystemMessageType::fileSendFailed:
        case SystemMessageType::userJoinedGroup:
        case SystemMessageType::userLeftGroup:
        case SystemMessageType::outgoingCall:
        case SystemMessageType::incomingCall:
            return pattern().arg(args[0]);
        case SystemMessageType::peerNameChanged:
        case SystemMessageType::titleChanged:
        case SystemMessageType::unexpectedCallEnd:
        case SystemMessageType::callEnd:
        case SystemMessageType::peerStateChange:
            return pattern().arg(args[0], args[1]);
        case SystemMessageType::cleared:
        case SystemMessageType::messageSendFailed:
        case SystemMessageType::selfJoinedGroup:
        case SystemMessageType::selfLeftGroup:
            return pattern();
        }
        return {};
    }
};
