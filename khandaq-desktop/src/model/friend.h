/*
    Copyright © 2014-2019 by The qTox Project Contributors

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

#include "chat.h"
#include "src/core/core.h"
#include "src/core/extension.h"
#include "src/core/toxpk.h"
#include "src/core/chatid.h"
#include "src/model/status.h"
#include <QObject>
#include <QString>

class Friend : public Chat
{
    Q_OBJECT
public:
    Friend(uint32_t friendId_, const ToxPk& friendPk_, const QString& userAlias_ = {}, const QString& userName_ = {});
    Friend(const Friend& other) = delete;
    Friend& operator=(const Friend& other) = delete;

    void setName(const QString& name) override;
    /** KHANDAQ (names, 30.11.2026): false for an alias the name rules refuse (NAMES.md §3.3). */
    bool setAlias(const QString& typed);
    QString getDisplayedName() const override;
    QString getDisplayedName(const ToxPk& contact) const override;
    bool hasAlias() const;
    /** The name they gave themselves, cleaned; "Contact #A1B2C3" for none (NAMES.md §5.2). */
    QString getUserName() const;
    /** The name as it came, for storage and diagnostics only: never shown (NAMES.md §5.4). */
    QString rawNameForStorage() const;
    /** The shown name without the key suffix of a name another contact shows too. */
    QString getNameWithoutSuffix() const;
    /**
     * KHANDAQ (names, 30.11.2026): another contact shows the same name, so the shown one gets
     * " #A1B2C3", the end of the key (NAMES.md §5.5; FriendList::markSharedNames).
     */
    void setNameShared(bool shared);
    void setStatusMessage(const QString& message);
    QString getStatusMessage() const;

    void setEventFlag(bool f) override;
    bool getEventFlag() const override;

    const ToxPk& getPublicKey() const;
    uint32_t getId() const override;
    const ChatId& getPersistentId() const override;

    void finishNegotiation();
    void setStatus(Status::Status s);
    Status::Status getStatus() const;

    void setExtendedMessageSupport(bool supported);
    ExtensionSet getSupportedExtensions() const;

signals:
    void nameChanged(const ToxPk& friendId, const QString& name);
    void aliasChanged(const ToxPk& friendId, QString alias);
    void statusChanged(const ToxPk& friendId, Status::Status status);
    void onlineOfflineChanged(const ToxPk& friendId, bool isOnline);
    void statusMessageChanged(const ToxPk& friendId, const QString& message);
    void extensionSupportChanged(ExtensionSet extensions);
    void loadChatHistory();

public slots:
    void onNegotiationComplete();
private:
    QString userName;
    QString userAlias;
    QString statusMessage;
    ToxPk friendPk;
    uint32_t friendId;
    bool hasNewEvents;
    bool nameShared = false;
    Status::Status friendStatus;
    bool isNegotiating;
    ExtensionSet supportedExtensions;
};
