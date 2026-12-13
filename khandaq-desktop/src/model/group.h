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

#include "src/core/chatid.h"
#include "src/core/groupid.h"
#include "src/core/icoregroupquery.h"
#include "src/core/icoreidhandler.h"
#include "src/core/toxpk.h"

#include <QHash>
#include <QMap>
#include <QObject>
#include <QStringList>
#include <QTimer>

class FriendList;

class Group : public Chat
{
    Q_OBJECT
public:
    Group(int groupId_, const GroupId persistentGroupId, const QString& name, bool isAvGroupchat,
          const QString& selfName_, ICoreGroupQuery& groupQuery_, ICoreIdHandler& idHandler_,
          FriendList& friendList);
    bool isAvGroupchat() const;
    uint32_t getId() const override;
    void setToxGroupNum(int newGroupNum);
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): the number of a group we left: toxcore
     * holds it no more, and may give its number to the next group joined.
     */
    static constexpr int leftNumber = -1;
    /**
     * KHANDAQ (GRP-19): a group we left and kept the history of, which stays in the list, read only. Left,
     * it lets go of its toxcore number (leftNumber), so no event of toxcore reaches it, and of its members,
     * without telling of each as gone, until a join again binds a number to it (setToxGroupNum) and
     * setLeft(false).
     */
    void setLeft(bool left);
    bool isLeft() const;
    const GroupId& getPersistentId() const override;
    int getPeersCount() const;
    void regeneratePeerList();
    /**
     * KHANDAQ (task 19A, 03.12.2026): reads the peer list a moment later, once for every ask that
     * came meanwhile (regeneratePeerList): a group coming online, whose members join one by one,
     * is read a few times, not once for each member (Widget::onGroupPeerlistChanged).
     */
    void regeneratePeerListSoon();
    /** How long regeneratePeerListSoon gathers the asks into one read, at most. */
    static constexpr int peerListSettleMs = 250;
    /**
     * KHANDAQ (task 19A, PWR-02, 05.12.2026): a peer joined, with the key toxcore gave it: the
     * members change by that one, its name asked of toxcore and nothing else, and are told as a
     * read tells them (userJoined, numPeersChanged, peerListRead). A join read the whole list.
     */
    void peerJoined(uint32_t peerId, const ToxPk& peerPk);
    /**
     * A peer left: the member of the key it was listed with goes, unless another peer of the list
     * has that key; nothing is asked of toxcore, which dropped the peer already. A peer this
     * group never listed has the list read (regeneratePeerListSoon).
     */
    void peerExited(uint32_t peerId);
    const QMap<ToxPk, QString>& getPeerList() const;
    bool peerHasNickname(ToxPk pk);

    void setEventFlag(bool f) override;
    bool getEventFlag() const override;

    void setMentionedFlag(bool f);
    bool getMentionedFlag() const;

    void updateUsername(ToxPk pk, const QString newName);
    void setName(const QString& newTitle) override;
    /** KHANDAQ (30.11.2026, owner task 9): authorKey, the author's key in the group, if known. */
    void setTitle(const QString& author, const QString& newTitle, const ToxPk& authorKey = ToxPk());
    QString getName() const;
    QString getDisplayedName() const override;
    QString getDisplayedName(const ToxPk& contact) const override;
    QString resolveToxPk(const ToxPk& id) const;
    void setSelfName(const QString& name);
    QString getSelfName() const;

signals:
    void titleChangedByUser(const QString& title);
    void titleChanged(const QString& author, const QString& title, const ToxPk& authorKey);
    void userJoined(const ToxPk& user, const QString& name);
    void userLeft(const ToxPk& user, const QString& name);
    void numPeersChanged(int numPeers);
    /**
     * A member renamed themselves: the name they go by changed, not only the end of the key that
     * tells two members of one name apart (inbox #138). oldName and newName are as shown.
     */
    void peerNameChanged(const ToxPk& peer, const QString& oldName, const QString& newName);
    /**
     * A name shown for a member changed: they renamed themselves, or the end of their key came or
     * went as another member of the same name joined, left or renamed.
     */
    void shownNamesChanged();
    /**
     * KHANDAQ (task 19A, 03.12.2026): the peer list was read again and changed: who is in the
     * group, or the name one of them shows. A read that found it as it was says nothing here.
     */
    void peerListRefreshed();
    /** KHANDAQ (GRP-19): the group was left with its history, or joined again (setLeft). */
    void leftChanged(bool left);
    /**
     * The peer list was read again, changed or not: a member joined or left, the group connected,
     * or the core looks again, as it does every half minute. What waits for toxcore to take it
     * again tries then (GroupMessageDispatcher).
     */
    void peerListRead();

private:
    /** Each member's name cleaned, ours too, without the end of a key (plainNames). */
    QMap<ToxPk, QString> plainNames() const;
    /** The plain names, with the end of the key where two are the same (NAMES.md §5.5). */
    static QMap<ToxPk, QString> shownNames(const QMap<ToxPk, QString>& plain);
    /** Shows the names again and tells who joined, left or shows a new name. */
    void showNames(bool listRead);

    ICoreGroupQuery& groupQuery;
    ICoreIdHandler& idHandler;
    QString selfName;
    QString title;
    /** KHANDAQ (names, 30.11.2026): each member's name as it came (NAMES.md §5.4). */
    QMap<ToxPk, QString> peerRawNames;
    /** KHANDAQ (task 19A, PWR-02): the key of each peer listed, by its number, for its exit. */
    QHash<uint32_t, ToxPk> peerKeys;
    /** The names the members go by, cleaned, with no key suffix (plainNames). */
    QMap<ToxPk, QString> peerPlainNames;
    /** The names shown: cleaned, and with the key suffix where two are the same (shownNames). */
    QMap<ToxPk, QString> peerDisplayNames;
    bool hasNewMessages;
    bool userWasMentioned;
    int toxGroupNum;
    bool left = false;
    const GroupId groupId;
    bool avGroupchat;
    FriendList& friendList;
    QTimer peerListLater;
};
