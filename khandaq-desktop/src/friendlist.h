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

#include <cstdint>

#include <QHash>

template <class T>
class QList;
class Friend;
class QByteArray;
class QString;
class ToxPk;
class Settings;

class FriendList
{
public:
    Friend* addFriend(uint32_t friendId, const ToxPk& friendPk, Settings& settings);
    Friend* findFriend(const ToxPk& friendPk);
    const ToxPk& id2Key(uint32_t friendId);
    QList<Friend*> getAllFriends();
    void removeFriend(const ToxPk& friendPk, Settings& settings, bool fake = false);
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): takes a whole packet 190 into what the profile keeps of its sender's
     * phone, and saves it, only when the sender is one of the friends here. Of anyone else, a member of one of our
     * groups who is no friend or a friend removed before the packet came, nothing is written. True when it was.
     */
    bool takePushPreviewPacket(const ToxPk& sender, const QByteArray& packet, Settings& settings);
    void clear();
    QString decideNickname(const ToxPk& friendPk, const QString& origName);
    /**
     * KHANDAQ (names, 30.11.2026): gives each contact who shows the same name as another the key
     * suffix (Friend::setNameShared); after any contact is added or removed or shows a new name.
     */
    void markSharedNames();

private:
    QHash<ToxPk, Friend*> friendList;
    QHash<uint32_t, ToxPk> id2key;
};
