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

#include "group.h"
#include "friend.h"
#include "src/core/chatid.h"
#include "src/core/groupid.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/air/aircommunity.h"

#include <cassert>

#include <QDebug>
#include <QMap>
#include <QPair>
#include <QVector>

namespace {
const int MAX_GROUP_TITLE_LENGTH = 128;
} // namespace

Group::Group(int groupId_, const GroupId persistentGroupId, const QString& name, bool isAvGroupchat,
             const QString& selfName_, ICoreGroupQuery& groupQuery_, ICoreIdHandler& idHandler_,
             FriendList& friendList_)
    : groupQuery(groupQuery_)
    , idHandler(idHandler_)
    , selfName{selfName_}
    , title{Air::Community::groupTitle(persistentGroupId.getByteArray(), name)}
    , toxGroupNum(groupId_)
    , groupId{persistentGroupId}
    , avGroupchat{isAvGroupchat}
    , friendList{friendList_}
{
    // in groupchats, we only notify on messages containing your name <-- dumb
    // sound notifications should be on all messages, but system popup notification
    // on naming is appropriate
    hasNewMessages = 0;
    userWasMentioned = 0;
    regeneratePeerList();
}

void Group::setName(const QString& newTitle)
{
    // KHANDAQ (0.2.57): Khandaq Community keeps its name (Air::Community::groupTitle), so a rename
    // changes nothing and sets no topic (Widget::titleChangedByUser).
    const QString shortTitle =
        Air::Community::groupTitle(groupId.getByteArray(), newTitle.left(MAX_GROUP_TITLE_LENGTH));
    // KHANDAQ (inbox #13, 27.11): a rename only asks toxcore for the topic. The title and the line
    // of the rename come once toxcore took it (Core::changeGroupTitle, then setTitle); a rename it
    // refuses leaves the title the group had. The title changed here at once, and stayed so when
    // toxcore refused, though no member saw it.
    if (!shortTitle.isEmpty() && title != shortTitle) {
        emit titleChangedByUser(shortTitle);
    }
}

void Group::setTitle(const QString& author, const QString& newTitle, const ToxPk& authorKey)
{
    // KHANDAQ (0.2.57): nor does its topic or its name in the group state rename Khandaq Community.
    const QString shortTitle =
        Air::Community::groupTitle(groupId.getByteArray(), newTitle.left(MAX_GROUP_TITLE_LENGTH));
    if (!shortTitle.isEmpty() && title != shortTitle) {
        title = shortTitle;
        emit displayedNameChanged(title);
        emit titleChanged(author, title, authorKey);
    }
}

QString Group::getName() const
{
    return title;
}

QString Group::getDisplayedName() const
{
    return getName();
}

QString Group::getDisplayedName(const ToxPk& contact) const
{
    return resolveToxPk(contact);
}

void Group::regeneratePeerList()
{
    const QVector<uint32_t> peerIds = groupQuery.getGroupPeerList(toxGroupNum);
    const auto oldPeerNames = peerDisplayNames;
    QMap<ToxPk, QString> newPeerNames;
    QMap<QString, QPair<uint32_t, ToxPk>> bestByName;

    for (uint32_t peerId : peerIds) {
        const auto pk = groupQuery.getGroupPeerPk(toxGroupNum, static_cast<int>(peerId));
        if (pk.isEmpty()) {
            // peer vanished between the peerlist fetch and the pk query;
            // counting it would show a phantom user
            continue;
        }
        if (newPeerNames.contains(pk)) {
            continue;
        }

        const QString peerNameRaw = groupQuery.getGroupPeerName(toxGroupNum, static_cast<int>(peerId));
        QString peerName;
        if (pk == idHandler.getSelfPublicKey()) {
            peerName = idHandler.getUsername();
        } else {
            peerName = friendList.decideNickname(pk, peerNameRaw);
        }

        const QString nameKey = peerName.trimmed().toLower();
        if (!nameKey.isEmpty()) {
            const auto nameIt = bestByName.find(nameKey);
            if (nameIt != bestByName.end()) {
                if (peerId <= nameIt.value().first) {
                    continue;
                }
                newPeerNames.remove(nameIt.value().second);
            }
            bestByName[nameKey] = qMakePair(peerId, pk);
        }

        newPeerNames[pk] = peerName;
    }

    peerDisplayNames = newPeerNames;

    for (const auto& pk : oldPeerNames.keys()) {
        if (!peerDisplayNames.contains(pk)) {
            emit userLeft(pk, oldPeerNames.value(pk));
        }
    }
    for (const auto& pk : peerDisplayNames.keys()) {
        if (!oldPeerNames.contains(pk)) {
            emit userJoined(pk, peerDisplayNames.value(pk));
        }
    }
    for (const auto& pk : peerDisplayNames.keys()) {
        if (oldPeerNames.contains(pk) && oldPeerNames.value(pk) != peerDisplayNames.value(pk)) {
            emit peerNameChanged(pk, oldPeerNames.value(pk), peerDisplayNames.value(pk));
        }
    }
    // the user count must reflect the deduplicated peer map, not the raw
    // peerlist vector (rejoins/races could otherwise inflate the number)
    if (oldPeerNames.size() != peerDisplayNames.size() || oldPeerNames != peerDisplayNames) {
        emit numPeersChanged(getPeersCount());
    }
    emit peerListRefreshed();
}

void Group::updateUsername(ToxPk pk, const QString newName)
{
    const QString displayName = friendList.decideNickname(pk, newName);
    if (!peerDisplayNames.contains(pk)) {
        // name change for a peer we haven't regenerated yet — add it instead
        // of asserting; the next peerlist refresh will reconcile
        peerDisplayNames[pk] = displayName;
        emit numPeersChanged(getPeersCount());
        return;
    }
    if (peerDisplayNames[pk] != displayName) {
        // there could be no actual change even if their username changed due to an alias being set
        const auto oldName = peerDisplayNames[pk];
        peerDisplayNames[pk] = displayName;
        emit peerNameChanged(pk, oldName, displayName);
    }
}

bool Group::isAvGroupchat() const
{
    return avGroupchat;
}

uint32_t Group::getId() const
{
    return toxGroupNum;
}

/**
 * @brief Rebind this group to a new toxcore group number. Happens when a stuck
 * instance is replaced through a friend-assisted rejoin (leave + invite accept
 * may land on a different slot).
 */
void Group::setToxGroupNum(int newGroupNum)
{
    if (toxGroupNum == newGroupNum) {
        return;
    }
    qDebug() << "Group" << groupId.toString().left(8) << "rebound from tox number" << toxGroupNum
             << "to" << newGroupNum;
    toxGroupNum = newGroupNum;
    regeneratePeerList();
}

const GroupId& Group::getPersistentId() const
{
    return groupId;
}

int Group::getPeersCount() const
{
    return peerDisplayNames.size();
}

/**
 * @brief Gets the PKs and names of all peers
 * @return PKs and names of all peers, including our own PK and name
 */
const QMap<ToxPk, QString>& Group::getPeerList() const
{
    return peerDisplayNames;
}

void Group::setEventFlag(bool f)
{
    hasNewMessages = f;
}

bool Group::getEventFlag() const
{
    return hasNewMessages;
}

void Group::setMentionedFlag(bool f)
{
    userWasMentioned = f;
}

bool Group::getMentionedFlag() const
{
    return userWasMentioned;
}

QString Group::resolveToxPk(const ToxPk& id) const
{
    auto it = peerDisplayNames.find(id);

    if (it != peerDisplayNames.end()) {
        return *it;
    }

    return QString();
}

void Group::setSelfName(const QString& name)
{
    selfName = name;
}

QString Group::getSelfName() const
{
    return selfName;
}
