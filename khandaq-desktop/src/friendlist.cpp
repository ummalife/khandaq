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

#include "friendlist.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/friend.h"
#include "src/persistence/settings.h"
#include "src/core/chatid.h"
#include "src/core/toxpk.h"
#include "src/model/names/namerules.h"

#include <QDebug>
#include <QHash>
#include <QMenu>

Friend* FriendList::addFriend(uint32_t friendId, const ToxPk& friendPk, Settings& settings)
{
    auto friendChecker = friendList.find(friendPk);
    if (friendChecker != friendList.end()) {
        qWarning() << "addFriend: friendPk already taken";
    }

    QString alias = settings.getFriendAlias(friendPk);
    Friend* newfriend = new Friend(friendId, friendPk, alias);
    friendList[friendPk] = newfriend;
    id2key[friendId] = friendPk;

    return newfriend;
}

Friend* FriendList::findFriend(const ToxPk& friendPk)
{
    auto f_it = friendList.find(friendPk);
    if (f_it != friendList.end()) {
        return *f_it;
    }

    return nullptr;
}

const ToxPk& FriendList::id2Key(uint32_t friendId)
{
    return id2key[friendId];
}

void FriendList::removeFriend(const ToxPk& friendPk, Settings& settings, bool fake)
{
    auto f_it = friendList.find(friendPk);
    if (f_it != friendList.end()) {
        if (!fake)
            settings.removeFriendSettings(f_it.value()->getPublicKey());
        friendList.erase(f_it);
    }
}

bool FriendList::takePushPreviewPacket(const ToxPk& sender, const QByteArray& packet, Settings& settings)
{
    Air::PushPreview::FriendKept kept{settings.getFriendPushPreviewKey(sender), settings.getFriendGroupPresence(sender),
                                      settings.getFriendGroupWake(sender)};
    if (!Air::PushPreview::take(packet, findFriend(sender) != nullptr, &kept)) {
        return false;
    }
    settings.setFriendPushPreviewKey(sender, kept.key);
    settings.setFriendGroupPresence(sender, kept.presence);
    settings.setFriendGroupWake(sender, kept.groupWake);
    settings.saveFriendSettings(sender);
    return true;
}

void FriendList::clear()
{
    for (auto friendptr : friendList)
        delete friendptr;
    friendList.clear();
}

QList<Friend*> FriendList::getAllFriends()
{
    return friendList.values();
}

QString FriendList::decideNickname(const ToxPk& friendPk, const QString& origName)
{
    // KHANDAQ (names, 30.11.2026): a contact by the name this device shows them by, anybody else
    // by their own name, cleaned, or "Member #A1B2C3" (NAMES.md §5.2). Without the key suffix of
    // a name another contact shows too: the list it goes into tells its own names apart.
    Friend* f = FriendList::findFriend(friendPk);
    if (f != nullptr) {
        return f->getNameWithoutSuffix();
    }
    return Names::shownName(origName, friendPk.toString(), Names::Role::Member);
}

void FriendList::markSharedNames()
{
    // NAMES.md §5.5: two contacts who show the same name each show the end of their key too.
    const QList<Friend*> all = friendList.values();
    QStringList names;
    QStringList keys;
    for (const Friend* f : all) {
        names.append(f->getNameWithoutSuffix());
        keys.append(f->getPublicKey().toString());
    }
    const QStringList shown = Names::withSharedNamesMarked(names, keys);
    for (int i = 0; i < all.size(); ++i) {
        all.at(i)->setNameShared(shown.at(i) != names.at(i));
    }
}
