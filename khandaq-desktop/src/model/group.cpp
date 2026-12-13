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
#include "src/persistence/emojishown.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/air/aircommunity.h"
#include "src/model/names/namerules.h"

#include <cassert>

#include <QDebug>
#include <QMap>
#include <QPair>
#include <QVector>

namespace {
const int MAX_GROUP_TITLE_LENGTH = 128;
} // namespace

// The initialiser in the class declares it; C++11 also wants a definition once a reference binds
// to it.
constexpr int Group::peerListSettleMs;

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
    peerListLater.setSingleShot(true);
    peerListLater.setInterval(peerListSettleMs);
    connect(&peerListLater, &QTimer::timeout, this, &Group::regeneratePeerList);
    regeneratePeerList();
}

void Group::setName(const QString& newTitle)
{
    // KHANDAQ (0.2.57): Khandaq Community keeps its name (Air::Community::groupTitle), so a rename
    // changes nothing and sets no topic (Widget::titleChangedByUser).
    const QString shortTitle =
        Air::Community::groupTitle(groupId.getByteArray(),
                                   Names::clipUtf16(newTitle, MAX_GROUP_TITLE_LENGTH));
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
        Air::Community::groupTitle(groupId.getByteArray(),
                                   Names::clipUtf16(newTitle, MAX_GROUP_TITLE_LENGTH));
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
    // KHANDAQ (names, 30.11.2026, NAMES.md §8): kept as it came, shown display-safe: no bidi
    // controls or invisible characters, one line. Empty when nothing is left: the views have their
    // own word for a group without a name.
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the emoji the rules hide.
    return EmojiShown::drawn(Names::sanitizeDisplayText(getName())).trimmed();
}

QString Group::getDisplayedName(const ToxPk& contact) const
{
    return resolveToxPk(contact);
}

void Group::regeneratePeerList()
{
    const QVector<uint32_t> peerIds = groupQuery.getGroupPeerList(toxGroupNum);
    QMap<ToxPk, QString> rawNames;
    QHash<uint32_t, ToxPk> keys;

    for (uint32_t peerId : peerIds) {
        const auto pk = groupQuery.getGroupPeerPk(toxGroupNum, static_cast<int>(peerId));
        if (pk.isEmpty()) {
            // peer vanished between the peerlist fetch and the pk query;
            // counting it would show a phantom user
            continue;
        }
        keys.insert(peerId, pk);
        // KHANDAQ (names, 30.11.2026, audit D-3): a member is one key, never one name. Two
        // members of one name were taken for one, and the one listed last stayed: anybody who
        // took the name of a member hid them from the list (NAMES.md §5.5). Both are listed now,
        // each with the end of their key (shownNames).
        if (rawNames.contains(pk)) {
            continue;
        }
        rawNames[pk] = groupQuery.getGroupPeerName(toxGroupNum, static_cast<int>(peerId));
    }

    peerRawNames = rawNames;
    peerKeys = keys;
    showNames(true);
}

void Group::peerJoined(uint32_t peerId, const ToxPk& peerPk)
{
    if (peerPk.isEmpty()) {
        regeneratePeerListSoon();
        return;
    }
    peerKeys.insert(peerId, peerPk);
    // A member listed twice (two peers of one key) is one member: the first name stands, as in a
    // read of the whole list.
    if (!peerRawNames.contains(peerPk)) {
        peerRawNames.insert(peerPk, groupQuery.getGroupPeerName(toxGroupNum, static_cast<int>(peerId)));
    }
    showNames(true);
}

void Group::peerExited(uint32_t peerId)
{
    const auto found = peerKeys.constFind(peerId);
    if (found == peerKeys.constEnd()) {
        regeneratePeerListSoon();
        return;
    }
    const ToxPk peerPk = found.value();
    peerKeys.erase(found);
    bool listedElsewhere = false;
    for (auto it = peerKeys.cbegin(); it != peerKeys.cend() && !listedElsewhere; ++it) {
        listedElsewhere = it.value() == peerPk;
    }
    if (!listedElsewhere) {
        peerRawNames.remove(peerPk);
    }
    showNames(true);
}

void Group::regeneratePeerListSoon()
{
    // Not put off again by the next ask: a storm that goes on is still read every
    // peerListSettleMs.
    if (!peerListLater.isActive()) {
        peerListLater.start();
    }
}

QMap<ToxPk, QString> Group::plainNames() const
{
    QMap<ToxPk, QString> plain;
    for (auto it = peerRawNames.cbegin(); it != peerRawNames.cend(); ++it) {
        const ToxPk& pk = it.key();
        // KHANDAQ (names, 30.11.2026): every name cleaned (NAMES.md §5, §7): ours too, as the
        // members see it; another member's as FriendList::decideNickname shows it.
        plain.insert(pk, pk == idHandler.getSelfPublicKey()
                             ? Names::displayName(idHandler.getUsername(), pk.toString(),
                                                  Names::Role::Member)
                             : friendList.decideNickname(pk, it.value()));
    }
    return plain;
}

QMap<ToxPk, QString> Group::shownNames(const QMap<ToxPk, QString>& plain)
{
    QStringList hexKeys;
    QStringList names;
    for (auto it = plain.cbegin(); it != plain.cend(); ++it) {
        hexKeys.append(it.key().toString());
        names.append(it.value());
    }
    const QStringList shown = Names::withSharedNamesMarked(names, hexKeys);
    QMap<ToxPk, QString> shownByKey;
    int i = 0;
    for (auto it = plain.cbegin(); it != plain.cend(); ++it, ++i) {
        shownByKey.insert(it.key(), shown.at(i));
    }
    return shownByKey;
}

void Group::showNames(bool listRead)
{
    const QMap<ToxPk, QString> oldPeerNames = peerDisplayNames;
    const QMap<ToxPk, QString> oldPlainNames = peerPlainNames;
    peerPlainNames = plainNames();
    peerDisplayNames = shownNames(peerPlainNames);

    if (listRead) {
        for (auto it = oldPeerNames.cbegin(); it != oldPeerNames.cend(); ++it) {
            if (!peerDisplayNames.contains(it.key())) {
                emit userLeft(it.key(), it.value());
            }
        }
        for (auto it = peerDisplayNames.cbegin(); it != peerDisplayNames.cend(); ++it) {
            if (!oldPeerNames.contains(it.key())) {
                emit userJoined(it.key(), it.value());
            }
        }
    }
    bool shownChanged = false;
    for (auto it = peerDisplayNames.cbegin(); it != peerDisplayNames.cend(); ++it) {
        // there could be no actual change even if their username changed due to an alias being set
        const auto old = oldPeerNames.constFind(it.key());
        if (old == oldPeerNames.cend() || old.value() == it.value()) {
            continue;
        }
        shownChanged = true;
        // KHANDAQ (inbox #138, 04.12.2026): only a new name of the member is a rename. The end of
        // the key comes and goes as another member of the same name joins or leaves, and that
        // wrote "X #9CFE4F changed the name to X" and back each time the other one went offline.
        if (oldPlainNames.value(it.key()) != peerPlainNames.value(it.key())) {
            emit peerNameChanged(it.key(), old.value(), it.value());
        }
    }
    if (shownChanged) {
        emit shownNamesChanged();
    }
    // the user count must reflect the deduplicated peer map, not the raw
    // peerlist vector (rejoins/races could otherwise inflate the number)
    const bool changed = oldPeerNames != peerDisplayNames;
    if (oldPeerNames.size() != peerDisplayNames.size() || (listRead && changed)) {
        emit numPeersChanged(getPeersCount());
    }
    // KHANDAQ (task 19A, 03.12.2026): the core reads every group again every half minute; a read
    // that found the list as it was gave every entry of the log its author's name again all the
    // same. What waits for any read has peerListRead.
    if (listRead && changed) {
        emit peerListRefreshed();
    }
    if (listRead) {
        emit peerListRead();
    }
}

void Group::updateUsername(ToxPk pk, const QString newName)
{
    // KHANDAQ (names, 30.11.2026): kept as it came and shown cleaned; one new name may make two
    // members share a name, or no longer, so every name is shown again (NAMES.md §5.4, §5.5).
    // A name change for a peer we haven't regenerated yet adds it; the next peerlist refresh will
    // reconcile.
    peerRawNames[pk] = newName;
    showNames(false);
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

void Group::setLeft(bool left_)
{
    if (left == left_) {
        return;
    }
    left = left_;
    if (!left) {
        regeneratePeerList();
        emit leftChanged(false);
        return;
    }
    toxGroupNum = leftNumber;
    peerListLater.stop();
    // Nobody is told of as gone: we left, they did not.
    peerRawNames.clear();
    peerKeys.clear();
    peerPlainNames.clear();
    peerDisplayNames.clear();
    emit numPeersChanged(0);
    emit peerListRefreshed();
    emit leftChanged(true);
}

bool Group::isLeft() const
{
    return left;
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
