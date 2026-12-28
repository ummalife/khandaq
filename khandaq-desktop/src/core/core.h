/*
    Copyright © 2013 by Maxim Biro <nurupo.contributions@gmail.com>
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

#include "groupid.h"
#include "icorefriendmessagesender.h"
#include "icoregrouphiddenlist.h"
#include "icoregroupmessagesender.h"
#include "icoregroupquery.h"
#include "icoreidhandler.h"
#include "icorenewmemberhistory.h"
#include "receiptnum.h"
#include "toxfile.h"
#include "toxid.h"
#include "toxpk.h"

#include "util/strongtype.h"
#include "util/compatiblerecursivemutex.h"
#include "src/core/bootstraphosts.h"
#include "src/core/bootstrapplanner.h"
#include "src/core/restrictednetworkmode.h"
#include "src/core/toxoptions.h"
#include "src/model/air/aircontactid.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airgroupfilequeue.h"
#include "src/model/air/airgroupfilerepair.h"
#include "src/model/air/airgroupleave.h"
#include "src/model/air/airgroupselfname.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airinvitemembers.h"
#include "src/model/air/airmemberproof.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airownsent.h"
#include "src/model/status.h"
#include <tox/tox.h>

#include <QElapsedTimer>
#include <QFuture>
#include <QHash>
#include <QMutex>
#include <QObject>
#include <QSet>
#include <QThread>
#include <QTimer>

#include <atomic>
#include <functional>
#include <memory>
#include <vector>

class CoreAV;
class CoreFile;
class CoreExt;
class QFile;
class QNetworkConfigurationManager;
class IAudioControl;
class ICoreSettings;
class QNetworkConfigurationManager;
class GroupInvite;
class Profile;
class Core;
class IBootstrapListGenerator;
class QHostInfo;
struct DhtServer;

using ToxCorePtr = std::unique_ptr<Core>;

class Core : public QObject,
             public ICoreFriendMessageSender,
             public ICoreIdHandler,
             public ICoreGroupMessageSender,
             public ICoreGroupQuery,
             public ICoreNewMemberHistory,
             public ICoreGroupHiddenList
{
    Q_OBJECT
public:
    /** KHANDAQ (task 31): what goes right after each BEGIN of a file of ours in a group (setGroupFileEnd). */
    using GroupFileEnd = std::function<QByteArray(int groupId, const QByteArray& fileId)>;
    /** KHANDAQ (26.11.2026): what became of an offer or an accept of a member to contacts. */
    enum class ContactPacketResult
    {
        Sent,
        /** The member is not online in the group now: nothing went. */
        Offline,
        /** toxcore refused it, or our own ID could not be read. */
        Failed,
    };
    enum class ToxCoreErrors
    {
        BAD_PROXY,
        INVALID_SAVE,
        FAILED_TO_START,
        ERROR_ALLOC
    };

    /** KHANDAQ (inbox #106, task 14): what came of fetchGroupFile. */
    struct GroupFileFetch
    {
        /** It comes, or came on already. */
        bool started = false;
        /** Without room for it: what it needs and what is free (-1: not known). */
        qint64 neededBytes = 0;
        qint64 freeBytes = -1;
    };
    /** KHANDAQ (task 14, desktop part 2): who a file into a group goes to now (groupSendPace). */
    struct GroupSendPace
    {
        int members = 1;
        bool relayed = false;
    };

    static ToxCorePtr makeToxCore(const QByteArray& savedata, const ICoreSettings& settings,
                                  IBootstrapListGenerator& bootstrapNodes, ToxCoreErrors* err = nullptr);
    /**
     * KHANDAQ (29.11.2026): the routes the network of the system is known by (NetworkLook) are
     * asked of sourceToward, on the thread of the core, in place of the system: a test sets them.
     * Before start() only.
     */
    void setRoutes(NetworkLook::SourceToward sourceToward);
    /**
     * KHANDAQ (task 18 S2, 09.12.2026): the loop of the core ends and its thread is waited for, so that what the loop
     * reads and calls may go: the node list, read offline every five seconds and at each pass, and the CoreAV, whose
     * callbacks tox_iterate makes. Not on the thread of the core; a core stopped does not start again.
     */
    void stop();
    /**
     * KHANDAQ (30.11.2026, C2, docs/NETWORK.md rules 16 and 19): toxcore's two calls on the relays
     * that stall, as the passes make them on the thread of the core with the loop held (rule 20):
     * tox_khandaq_drop_stalled_tcp_relays and tox_khandaq_forget_tcp_relay_stalls.
     */
    struct RelayStalls
    {
        std::function<uint32_t(Tox* tox, uint8_t* droppedKeys, uint32_t maxKeys)> drop;
        std::function<void(Tox* tox)> forget;
    };
    /** Calls made in place of toxcore's (RelayStalls): a test sets them. Before start() only. */
    void setRelayStalls(RelayStalls stalls);
    const CoreAV* getAv() const;
    CoreAV* getAv();
    void setAv(CoreAV* coreAv);

    CoreFile* getCoreFile() const;
    /**
     * KHANDAQ (task 15): a file of ours goes to a group, or one comes from a group, as process() last
     * saw; any thread. An update waits for it (docs/UPDATES.md section 7).
     */
    bool movingGroupFiles() const;
    Tox* getTox() const;
    CompatibleRecursiveMutex& getCoreLoopLock() const;

    const CoreExt* getExt() const;
    CoreExt* getExt();
    ~Core();

    static const QString TOX_EXT;
    uint64_t getMaxMessageSize() const;
    QString getPeerName(const ToxPk& id) const;
    QVector<uint32_t> getFriendList() const;
    GroupId getGroupPersistentId(uint32_t groupNumber) const override;
    uint32_t getGroupNumberPeers(int groupId) const override;
    QVector<uint32_t> getGroupPeerList(int groupId) const override;
    QString getGroupPeerName(int groupId, int peerId) const override;
    ToxPk getGroupPeerPk(int groupId, int peerId) const override;
    /** Our own key in a group, which the members know us by; empty when the group is unknown. */
    ToxPk getGroupSelfPublicKey(int groupId) const override;
    /**
     * KHANDAQ (inbox #74): the keys we had in the group before the one we have now (NGC gives us a
     * new one at every join), the oldest first: ours, never a member of it. Every key we had in it
     * when the group is unknown.
     */
    QVector<ToxPk> getGroupPreviousSelfKeys(int groupId) const;
    /**
     * KHANDAQ (GRP-19): every key we had in the group with this chat id, the oldest first, as the history
     * kept them: a group we left still knows our own entries by them.
     */
    QVector<ToxPk> getOwnGroupKeys(const QByteArray& chatId) const;
    /** KHANDAQ (inbox #74): whether key is one we had in the group before the one we have now. */
    bool isGroupPreviousSelfKey(int groupId, const ToxPk& key) const;
    /**
     * KHANDAQ (beta feedback 2026-11-22): our name in the group, as its members see it
     * (tox_group_self_get_name); empty when the group is unknown.
     */
    QString getGroupSelfName(int groupId) const;
    bool isGroupPeerPresent(int groupId, const ToxPk& peerPk) const;
    QStringList getGroupPeerNames(int groupId) const override;
    QString getGroupName(int groupId) const;
    /**
     * KHANDAQ (PRF-02): the groups toxcore holds, by their chat id with their name, for the backup
     * of the profile: those it saves, then those joined by their ID that have not synced yet.
     */
    QVector<QPair<GroupId, QString>> heldGroups() const;
    /**
     * KHANDAQ (inbox #13, 27.11): the topic of the group, which a rename sets (changeGroupTitle);
     * empty while it has none, or when the group is unknown.
     */
    QString getGroupTopic(int groupId) const;
    /**
     * KHANDAQ (inbox #13, 27.11): the title the group goes by, as on iOS and Android: its topic
     * while it has one, else its name in the group state; empty while toxcore has neither.
     * Khandaq Community keeps its own over both (Group::setTitle).
     */
    QString getGroupTitle(int groupId) const;
    bool getGroupAvEnabled(int groupId) const override;
    // What the group screens ask toxcore before they act (E13 to E15).
    /** Our own peer number in the group; UINT32_MAX when toxcore does not know it. */
    uint32_t getGroupSelfPeerId(int groupId) const;
    Tox_Group_Role getGroupSelfRole(int groupId) const;
    Tox_Group_Role getGroupPeerRole(int groupId, int peerId) const;
    /** Whether the peer is reachable now: a direct path, or a relay of the groups (E13). */
    bool isGroupPeerOnline(int groupId, int peerId) const;
    /**
     * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 5): how this computer reaches the peer
     * now (Air::memberLinkOf), which the member's own page says; None for a peer the group does not list.
     */
    Air::MemberLink getGroupPeerLink(int groupId, int peerId) const;
    /**
     * KHANDAQ (inbox #81): whether the member with this key in the group is reachable now
     * (isGroupPeerOnline); false for a key the group does not list.
     */
    bool isGroupMemberOnline(int groupId, const ToxPk& memberPk) const;
    /**
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): asks the friend whether
     * memberKey (32 bytes) is their key in the group of chatId (32 bytes), packet 162 of why 03.
     * False when it did not go: not a friend, not online, or toxcore refused it.
     */
    bool askMemberKey(const ToxPk& friendPk, const QByteArray& chatId, const QByteArray& memberKey);
    /**
     * tox_group_is_connected of this fork: 1 once the group is synced, 0 while it connects (a
     * founder's group back from the save stays there while members come to it), -1 when it is
     * not connected or unknown.
     */
    int getGroupConnection(int groupId) const;
    /**
     * KHANDAQ (task 19A, 03.12.2026): a number that changes with what the members of the group
     * show: the connection, who is listed and counted, who is reachable and the roles, ours and
     * the voice and privacy states with them. Read under one lock, without the names and keys
     * GroupChatForm::refreshMembers reads, so its tick asks this first.
     */
    quint64 getGroupPresenceStamp(int groupId) const;
    Tox_Group_Voice_State getGroupVoiceState(int groupId) const;
    Tox_Group_Privacy_State getGroupPrivacyState(int groupId) const;
    /**
     * KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): whether toxcore reports the
     * group as public. A privacy it cannot read (a number it does not know) counts as not public,
     * where getGroupPrivacyState shows such a group as open: the history of the last 130 minutes
     * goes and comes in public groups only. KHANDAQ (12.12.2026): nor before the group synced on
     * this device: toxcore reports its own default then, public, and a member who asks right after
     * the handshake, before the shared state comes, got the history of a private group.
     */
    bool isGroupPublic(int groupId) const;
    /**
     * KHANDAQ (inbox #13, 27.11): whether the founder and the moderators alone may set the topic,
     * so rename the group (Air::canRenameGroup). Unknown leaves a rename to toxcore, as on Android.
     */
    Tox_Group_Topic_Lock getGroupTopicLock(int groupId) const;
    /**
     * KHANDAQ (parity GRP-05): the password the group is joined with, which every member knows;
     * empty for none. Never written to a log.
     */
    QString getGroupPassword(int groupId) const;
    /** KHANDAQ (parity GRP-05): how many peers the group takes; 0 while unknown. */
    int getGroupPeerLimit(int groupId) const;
    /** The longest group message toxcore takes, in bytes: it refuses a longer one. */
    static uint32_t getMaxGroupMessageSize();
    /**
     * The words of a request toxcore refused, by its error; empty for one the person can do nothing
     * about, which the interface says as a request that did not go (docs/PARITY.md CNT-13).
     */
    static QString friendAddRefusal(Tox_Err_Friend_Add error);
    ToxPk getFriendPublicKey(uint32_t friendNumber) const;
    QString getFriendUsername(uint32_t friendNumber) const;

    bool isFriendOnline(uint32_t friendId) const;
    bool hasFriendWithPublicKey(const ToxPk& publicKey) const;
    /**
     * KHANDAQ (GRP-10, 12.12.2026): typedPassword is what Join with a password on the card was
     * given (docs/GROUP-SETTINGS.md section 4, rule 9.1); null for Join, which takes the password
     * held for the group, else none (rule 8). A password past 32 bytes takes nothing.
     */
    uint32_t joinGroupchat(const GroupInvite& inviteInfo, const QString& typedPassword = QString());
    /**
     * KHANDAQ (parity GRP-05): password is what the group is joined with, empty for none. toxcore
     * takes one only as it begins the join: a group that waits for its first sync, or that refused
     * us for its password (groupTakesPassword), is left without a notice for another password, and
     * joined with it once toxcore let go of it. A group we are connected to ignores it.
     */
    uint32_t joinGroupByChatId(const QByteArray& chatId, const QString& password = QString());
    uint32_t joinGroupByChatIdHex(const QString& hexId, const QString& password = QString());
    /**
     * KHANDAQ (parity GRP-05): whether the group refused us for its password and can be joined by
     * its ID with another: it never synced, whether a join by its ID or an invitation began it
     * (GRP-10), or it is public. A private group this device synced is joined by an invitation
     * only: leaving it for another password would lose it.
     */
    bool groupTakesPassword(const QByteArray& chatId) const;
    /**
     * KHANDAQ (GRP-10, 12.12.2026): whether the join by its ID that Enter password began waits for
     * an invitation (docs/GROUP-SETTINGS.md section 4, rule 9.4), and the key of the contact whose
     * invitation was taken last, which its line names; empty when there is none to name.
     */
    bool groupJoinWaits(const QByteArray& chatId, QString* inviterKey = nullptr) const;
    /**
     * KHANDAQ (GRP-10): whether this device has the group's shared state: it synced. Another
     * password joins such a group again as a new member (section 4, rule 6); one that never synced
     * loses nothing, and toxcore knows none of its settings yet (its member limit is a default).
     */
    bool groupSyncedHere(const QByteArray& chatId) const;
    void quitGroupChat(int groupId) const;
    /**
     * QA live F11: the groups whose leave the profile kept (getPendingGroupLeaves), left now and
     * without a notice: the app closed or crashed before their time came. Called right after
     * makeToxCore, before start(), so that none of them is loaded.
     */
    void leaveStoredGroups(const QString& stored);
    /** QA live F11: what the profile keeps of our leaves that are not done and saved yet. */
    QString getPendingGroupLeaves() const;
    /**
     * 0.2.56: the groups joined by their ID that had not synced when the profile last kept them
     * (getUnsyncedGroupJoins). toxcore saves a group only once it synced, so they are joined again
     * now; those it loaded synced meanwhile and are forgotten. Called after leaveStoredGroups,
     * before start(), so that the groups load with them.
     */
    void rejoinStoredGroups(const QString& stored, const QString& passwords = QString(),
                            const QString& waiting = QString());
    /** 0.2.56: what the profile keeps of the groups joined by their ID that did not sync yet. */
    QString getUnsyncedGroupJoins() const;
    /**
     * KHANDAQ (parity GRP-05): what the profile keeps of the passwords those groups were joined
     * with (Air::GroupPasswords::store).
     */
    QString getUnsyncedGroupPasswords() const;
    /**
     * KHANDAQ (GRP-10): what the profile keeps of the joins by ID that wait for an invitation, and
     * of whom their line names (Air::WaitingGroupJoins::store).
     */
    QString getWaitingGroupJoins() const;
    /**
     * KHANDAQ (beta feedback 2026-11-22): the groups with a name of our own that the profile kept
     * (getGroupSelfNames). Called before rejoinStoredGroups and start(), so that the groups are
     * joined and loaded with the right name.
     */
    void restoreGroupSelfNames(const QString& stored);
    /** What the profile keeps of the groups with a name of our own (Air::GroupSelfNames::store). */
    QString getGroupSelfNames() const;
    /**
     * KHANDAQ (inbox #74): the keys we had in each group, by its chat id, the oldest first, as the
     * history kept them (History::ownGroupKeys, ownGroupKeyNoted). Called before start(), so that a
     * text relayed under one of them is known for ours from the first one. Returns the keys noted
     * before, by the joins of rejoinStoredGroups, that kept does not have: nobody was told of them
     * (OwnGroupLedger keeps them).
     */
    QHash<QByteArray, QVector<QByteArray>>
    restoreOwnGroupKeys(const QHash<QByteArray, QVector<QByteArray>>& kept);
    /**
     * QA live F11: every leave that waits for its notice is done now, and toxcore lets go of the
     * groups: the profile closes. Returns once that is done on the thread of the node.
     */
    void leavePendingGroupsNow();
    /**
     * A file packet a member of the group sent to all (isPrivate false) or to us alone (true), as
     * toxcore's custom packet callbacks hand it over on the thread of the node. Public so that the
     * tests can hand packets over without a network.
     */
    void handleNgcFileTransferPacket(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                     size_t length, bool isPrivate);
    /**
     * KHANDAQ (29.11.2026): the packets a file of ours goes into a group as, built as they go to
     * toxcore: the 0x11 of a file of one packet, else its BEGIN and then its chunks. Empty when
     * the file cannot be read. Public so that the tests can hold them against the bytes the
     * receivers of the phones read. KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the 0x11 and
     * the BEGIN say sentMs, when the row of the file says it was sent, as their created.
     */
    static QList<QByteArray> groupFilePackets(const QByteArray& fileId, const QString& fileName,
                                              const QString& localPath, qint64 sentMs = 0);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): one packet of a file of
     * ours that goes in chunks, as it goes to toxcore: its BEGIN (chunk -1) or a chunk, of version
     * 1 or 2; a BEGIN of v2 names the hash of the file and that of the notice. Empty when the file
     * cannot be read. Public so that the tests can hold them against what the receivers read.
     * KHANDAQ (GRP-24): a BEGIN of v1 says sentMs as its created.
     */
    static QByteArray groupFilePacket(const QByteArray& fileId, const QString& fileName,
                                      const QString& localPath, int chunk, quint8 version,
                                      const QByteArray& fileSha256, const QByteArray& noticeHash,
                                      qint64 sentMs = 0);
    /**
     * KHANDAQ (task 14, desktop part 2, section 3): what a file of ours over 200 MiB needs from the
     * window: the notice for old members in the language of the app, by its name and size
     * ("name (1.2 GB): update Khandaq to get this file."), and whether the notice of a file id went
     * before, in an earlier run too (Air::LocalStore::hasNoticeSent). Called on the window's thread
     * as a file is queued. Without words no file over 200 MiB goes.
     */
    void setGroupFileNotices(std::function<QString(const QString&, qint64)> words,
                             std::function<bool(const QByteArray&)> sentBefore);
    /**
     * KHANDAQ (0.2.63): a text a member relays to us from the history of the group, the private
     * packet 0x02 of version 1 (Air::readSyncText), as toxcore's callback hands it over on the
     * thread of the node. It is told once (groupSyncedMessageReceived): not when it names us, its
     * time is out of the window (Air::syncTimeAccepted), it is a private message its author sent
     * us (Air::PrivateTextLedger), it came in this session already, live or relayed
     * (Air::SyncedTextLedger), or the group relayed more than one run takes
     * (Air::SyncedTextBudget). Public so that the tests can hand packets over without a network.
     *
     * KHANDAQ (K-01, 29.11.2026, inbox #72): relayer is the key toxcore gives the member who sent
     * the packet, read in onGroupCustomPrivatePacket; empty when it gave none. It is told with its
     * author proved only when relayer is that author (Air::relayProvesAuthor); one the author
     * relays of a text told unproved before proves it (groupSyncedTextProved).
     *
     * KHANDAQ (inbox #74): a text under a key we had in the group before the one we have now
     * (Air::OwnGroupKeys) is one of our old texts come back after a leave and a rejoin, or words
     * anybody put our old key on. Before the gate of K-01 it is told as such
     * (groupSyncedOwnTextReceived), with its bytes, for the ledger of what we sent to tell which
     * (Air::classifyRelayedText); never as a member's text.
     */
    void handleSyncedGroupText(uint32_t groupId, const ToxPk& relayer, const uint8_t* data,
                               size_t length);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): a text of a member as it came live (onGroupMessage),
     * with the key toxcore gave its peer then. Told as groupMessageReceived, unless a copy of it
     * came in this session already: one relayed with its author unproved is proved by it
     * (groupSyncedTextProved), and any other copy drops it. Public so that the tests can hand texts
     * over without a network.
     */
    void handleGroupText(uint32_t groupId, const ToxPk& author, const QString& message,
                         bool isAction, uint32_t messageId);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): a packet of the history for new members (02 60 to 02 66,
     * docs/DESIGN-history-new-members.md) from a member, as toxcore's callbacks hand it over on the
     * thread of the node: told as newMemberHistoryPacket with the member's key and whether toxcore
     * gives the member the role of founder now (rule 6), read before the peer number is another's.
     * Only the setting (02 66) may come to the whole group; the others come privately or not at all.
     * Public so that the tests can hand packets over without a network.
     */
    void handleNewMemberHistoryPacket(uint32_t groupId, uint32_t peerId, const QByteArray& packet,
                                      bool isPrivate);
    /**
     * KHANDAQ (05.12.2026): a packet of the history for new members from the member with that key,
     * once handleNewMemberHistoryPacket read who sent it: the answer (02 61) that serves the
     * request we sent opens the session here at once (Air::NewMemberHistory::ServeSessions), so
     * that the rows the server sends right after it are judged in it; then it is told as
     * newMemberHistoryPacket. Public so that the tests can hand packets over without a network.
     */
    void takeNewMemberHistoryPacket(int group, const ToxPk& member, const QByteArray& packet,
                                    bool fromFounder);
    /**
     * KHANDAQ (05.12.2026): toxcore took a packet sendHistoryPacket sent to the member: a request
     * of ours (02 60) is the one whose answer opens a serve here (ServeSessions::asked). Public for
     * the tests.
     */
    void noteHistoryPacketSent(int group, const ToxPk& member, const QByteArray& packet);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): a member asks for the history of the last 130 minutes
     * (0x01), which this client answers now (rule 37): told as groupHistoryAsked, for a public
     * group, when neither we nor the member only observe. Public for the tests.
     */
    void handleGroupHistoryRequest(uint32_t groupId, uint32_t peerId);

    // ICoreNewMemberHistory (inbox #137)
    QByteArray historyGroupChatId(int group) const override;
    int historyGroupNumber(const QByteArray& chatId) const override;
    bool historyGroupPublic(int group) const override;
    bool historySelfFounder(int group) const override;
    bool historySelfObserver(int group) const override;
    QVector<Air::NewMemberHistory::Peer> historyPeers(int group) const override;
    bool historyPeerOverRelay(int group, const ToxPk& member) const override;
    Sent sendHistoryPacket(int group, const ToxPk& member, const QByteArray& packet) override;
    Sent sendHistoryPacketToGroup(int group, const QByteArray& packet) override;
    void openHistorySession(int group, const ToxPk& server, quint32 session,
                            qint64 since) override;
    void closeHistorySession(int group, quint32 session) override;
    bool deliverHistoryFile(int group, const ToxPk& author, const QString& fileName,
                            const QByteArray& data, const QDateTime& time, const QByteArray& fileId,
                            bool preview) override;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): a 02 6D from a member, to the whole group
     * or to us alone, as toxcore's callbacks hand it over on the thread of the node: told as
     * groupHiddenListPacket with the member's key and whether toxcore gives the member the role of
     * founder or moderator now (rule 8), read before the peer number is another's. Ours, from a key
     * we had in the group before too, is dropped. Public so that the tests can hand packets over
     * without a network.
     */
    void handleGroupHiddenListPacket(uint32_t groupId, uint32_t peerId, const QByteArray& packet);

    // ICoreGroupHiddenList (task 46, GRP-31)
    QByteArray hiddenListGroupChatId(int group) const override;
    int hiddenListGroupNumber(const QByteArray& chatId) const override;
    bool hiddenListSelfManages(int group) const override;
    bool hiddenListConnected(int group) const override;
    bool sendHiddenListPacket(int group, const ToxPk& member, const QByteArray& packet) override;
    bool sendHiddenListPacketToGroup(int group, const QByteArray& packet) override;
    /**
     * KHANDAQ (26.11.2026): an offer or an accept of a member to contacts (Air::GroupContactPacket),
     * as toxcore's private packet callback hands it over on the thread of the node. Dropped for any
     * length but 54, an address whose checksum fails, a packet of ours, of an observer or of a
     * member who is gone, our own ID, and an offer of a member within a minute of the last one
     * taken (Air::ContactOfferGate); told otherwise (groupContactPacketReceived). Public so that
     * the tests can hand packets over without a network.
     */
    void handleGroupContactPacket(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                  size_t length);
    /**
     * KHANDAQ (28.11.2026): the reply a file of a member was sent as (0x45), to the group or to us
     * alone: told with the member's key (groupFileReplyReceived), never one of ours. Public so that
     * the tests can hand packets over without a network.
     */
    void handleGroupFileReply(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                              size_t length);
    /**
     * KHANDAQ (30.11.2026): a member tells us a text of ours came (a delivery receipt, 0x04;
     * Air::readDeliveryReceipt). member is the key toxcore gives the peer it came from, read in
     * onGroupCustomPrivatePacket while the peer number is still theirs. Told as
     * groupDeliveryReceiptReceived; dropped for another shape, no member, either of our keys, or a
     * group that is not there. Public so that the tests can hand packets over without a network.
     * KHANDAQ (inbox #74): a key we had in the group before is one of ours too.
     */
    void handleGroupDeliveryReceipt(uint32_t groupId, const ToxPk& member, const uint8_t* data,
                                    size_t length);
    /**
     * 0.2.57: the files of more than one packet that come, at nowMs of a steady clock: one whose
     * chunks stopped asks its sender for those it misses, and one that does not come is given up
     * (Air::FileArrival). process() calls it; public so that the tests can move the clock.
     */
    void checkGroupFileArrivals(qint64 nowMs);

    QString getUsername() const override;
    Status::Status getStatus() const;
    /**
     * KHANDAQ (01.12.2026, inbox #104): what was sent to us may still be on its way: our node is
     * offline, or the computer woke a moment ago.
     */
    bool cutOff() const;
    QString getStatusMessage() const;
    ToxId getSelfId() const override;
    ToxPk getSelfPublicKey() const override;

    QByteArray getSelfDhtId() const;
    int getSelfUdpPort() const;

    /** KHANDAQ (0.2.60): what became of an invitation to a group. */
    enum class GroupInviteResult
    {
        Sent,
        /** The contact is offline or the group disconnected: it may go once both are up. */
        Later,
        /** The group or the contact is gone. */
        Refused,
    };
    GroupInviteResult inviteToGroup(uint32_t friendId, int groupId);

public slots:
    void start();

    QByteArray getToxSaveData();

    void acceptFriendRequest(const ToxPk& friendPk);
    void requestFriendship(const ToxId& friendId, const QString& message);
    /** False when toxcore refused the invitation (the contact went offline, the group is gone). */
    bool groupInviteFriend(uint32_t friendId, int groupId);
    /** A new group with this name and privacy, founded by us; -1 when toxcore refused it. */
    int createGroup(const QString& name, Tox_Group_Privacy_State privacyState);
    /** The founder or a moderator gives a member a role; false when toxcore refused it. */
    bool setGroupPeerRole(int groupId, int peerId, Tox_Group_Role role);
    /** The founder or a moderator removes a member from the group; false when toxcore refused it. */
    bool kickGroupPeer(int groupId, int peerId);
    /**
     * The founder sets who can join; false when toxcore refused it. toxcore calls no privacy
     * callback for this change of our own: the caller shows it.
     */
    bool setGroupPrivacyState(int groupId, Tox_Group_Privacy_State privacyState);
    /**
     * KHANDAQ (parity GRP-05): the founder sets the password (empty takes it off), the member
     * limit, who may write and who may rename the group; false when toxcore did not take it. As
     * for the privacy state, toxcore calls nothing back for these changes of our own.
     */
    bool setGroupPassword(int groupId, const QString& password);
    bool setGroupPeerLimit(int groupId, int limit);
    bool setGroupVoiceState(int groupId, Tox_Group_Voice_State voiceState);
    bool setGroupTopicLock(int groupId, Tox_Group_Topic_Lock topicLock);
    /**
     * A message only the member with that key in the group gets; false when toxcore refused it,
     * nobody in the group has the key now, or the message is longer than
     * Air::groupPrivateMessageLimitBytes (1371 bytes, KHANDAQ 30.11.2026). KHANDAQ (29.11.2026,
     * P0): the member's number is
     * found here, under coreLoopLock, and checked against the key before the send: toxcore gives a
     * freed number to the next member who joins, and a number found before the lock was taken
     * could be theirs by the send.
     */
    bool sendGroupPrivateMessage(int groupId, const ToxPk& peerPk, const QString& message);
    /**
     * KHANDAQ (29.11.2026, P0): a private message the author sent us in the group with that chat
     * id, which a member may relay to us again as the group's history (handleSyncedGroupText): a
     * relayed text with its author and words is dropped. The private messages that come are kept
     * here as they come; the main window hands over those of an earlier run (Air::LocalStore).
     */
    void notePrivateGroupText(const QByteArray& groupChatId, const ToxPk& author,
                              const QString& text);
    /**
     * KHANDAQ (beta feedback 2026-11-22): our name in this group only (tox_group_self_set_name),
     * which the save of the profile keeps. Any name but the profile name is the group's own, which
     * a rename of the profile leaves as it is; the profile name makes the group follow the profile
     * again (Air::GroupSelfNames). False when toxcore refused it, or the group is unknown or being
     * left. KHANDAQ (names, 30.11.2026, NAMES.md §3.3): false as well for a name the rules refuse
     * (Names::validateOwnName); toxcore gets the name as the rules give it.
     */
    bool setGroupSelfName(int groupId, const QString& typed);

    void removeFriend(uint32_t friendId);
    void removeGroup(int groupId);

    void setStatus(Status::Status status);
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.3): a name the rules refuse (Names::validateOwnName)
     * goes nowhere and failedToSetUsername says so; toxcore gets the name as the rules give it.
     */
    void setUsername(const QString& username);
    void setStatusMessage(const QString& message);

    bool sendMessage(uint32_t friendId, const QString& message, const QByteArray& msgV3Id,
                     quint32 msgV3Time, ReceiptNum& receipt) override;
    SendResult sendGroupMessage(int groupId, const QString& message, uint32_t& wireId) override;
    SendResult sendGroupAction(int groupId, const QString& message, uint32_t& wireId) override;
    void sendGroupDeliveryReceipt(int groupId, const ToxPk& author, uint32_t messageId) override;
    /**
     * KHANDAQ (26.11.2026): sends our own Tox ID to the member of the group who has this key there, as an offer to
     * become contacts or as the accept of their offer (Air::groupContactPacket), with the nonce
     * of the offer: a lossless private packet, which goes only while the member is online.
     */
    ContactPacketResult sendGroupContactPacket(int groupId, const ToxPk& member, bool accept,
                                               const QByteArray& nonce);
    /**
     * replyHeader: KHANDAQ (28.11.2026), the head of the reply the file goes as (Air::replyHead),
     * or none: 0x45 carries it to the group right after the file's 0x11, or after each BEGIN of a
     * file of more than one packet (sendGroupFileReply).
     * KHANDAQ (29.11.2026): a file of one packet goes at once while the group has a member to send
     * it to (groupFileSent). Else it waits for one in the queue of the files of more packets, and
     * goes from the loop of the node as they do (sendGroupFileFromPath): groupFileSendStarted,
     * then groupFileSendWaiting, then groupFileSent or groupFileSendFailed. queuedId: as
     * sendGroupFileFromPath takes it. sentMs: KHANDAQ (27.12.2026, GRP-24), when it is sent,
     * which its entry stands at and its packets say: the next stamp of its chat, as the window
     * gives it (GroupChatForm), so that it goes after the texts before it; 0 for now.
     */
    bool sendGroupFile(int groupId, const QString& fileName, const QString& localPath,
                       const QByteArray& fileData, const QString& replyHeader = QString(),
                       QByteArray* queuedId = nullptr, qint64 sentMs = 0);
    /**
     * A file of more than one packet goes as its BEGIN and then its chunks, which the loop of the
     * node sends at their pace (sendGroupFileChunks): groupFileSendStarted, then
     * groupFileSendProgress, then groupFileSent or groupFileSendFailed. False when the file cannot
     * be read, or the group would refuse its packets now (it is not connected, or we only observe
     * there): nothing is sent then. replyHeader: as sendGroupFile takes it. queuedId: KHANDAQ
     * (inbox #44), the id of a file that waits in the queue, for its BEGIN (groupFileOffered)
     * or, of one packet, for a member (groupFileSent); left empty for one that went in its one
     * packet at once. sentMs: as sendGroupFile takes it.
     */
    bool sendGroupFileFromPath(int groupId, const QString& fileName, const QString& localPath,
                               const QString& replyHeader = QString(),
                               QByteArray* queuedId = nullptr, qint64 sentMs = 0);
    /**
     * KHANDAQ (30.11.2026): an item of an album (DESIGN-media-albums.md 2.5): into the queue of the
     * files of the group under fileId, its tag, a file of one packet too, so that the items go one
     * after another in the order of their index. As sendGroupFileFromPath otherwise: false, and
     * nothing sent, when the file cannot be read or the group would refuse its packets now.
     * sentMs: KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12), of a file sent again under its id,
     * when its row says it was sent, which its packets say again; of a new one, the next stamp of
     * its chat, as sendGroupFile takes it (27.12.2026); 0 for now.
     */
    bool queueGroupAlbumItem(int groupId, const QString& fileName, const QString& localPath,
                             const QString& replyHeader, const QByteArray& fileId,
                             qint64 sentMs = 0);
    /**
     * KHANDAQ (MED-19, 13.12.2026): a file of ours that a run before did not send whole, as the
     * history keeps it (History::waitingSentFiles), into the queue of the group's files again
     * under fileId, its id of before: a circle under its tag. Only while the file is the one that
     * was sent (Air::sentFileServable: there, as long, and not changed since sentMs); false, and
     * nothing queued, otherwise or as queueGroupAlbumItem refuses. Its packets say sentMs again
     * (GRP-24).
     */
    bool queueWaitingGroupFile(int groupId, const QString& fileName, const QString& localPath,
                               qint64 size, qint64 sentMs, const QString& replyHeader,
                               const QByteArray& fileId);
    /**
     * KHANDAQ (0.2.60): the answer of the history to sentGroupFileWanted. A file of ours that the
     * group with that number and chat id has: kept again for the members that ask for chunks of
     * it, and the requests that waited for it are answered. KHANDAQ (28.11.2026): replyHeader, the
     * reply it went as, goes again after each BEGIN that goes to a member alone. sentMs: KHANDAQ
     * (GRP-24), when its row says it was sent, which each such BEGIN says again.
     */
    void restoreSentGroupFile(int groupnumber, const QByteArray& chatId, const QByteArray& fileId,
                              const QString& fileName, const QString& localPath, qint64 size,
                              const QString& replyHeader = QString(), qint64 sentMs = 0);
    /** KHANDAQ (0.2.60): the history keeps no file of ours with that id that can go again. */
    void sentGroupFileUnknown(const QByteArray& fileId);
    /**
     * KHANDAQ (inbox #106, PARITY MED-12): the person cancelled a file of ours that goes into a
     * group, or waits there for a member: no packet of it goes after this, its BEGIN, a chunk or
     * a chunk a member asks for again, and a request for it waits for nothing in this session
     * (a later one asks the history, which knows the cancel: Widget::onSentGroupFileWanted). The
     * phones stop the same way; no client tells the group: a member who has part of it gives it
     * up as one that stopped coming. False, and nothing changed, when the file is not going: it
     * went whole, failed or is not ours, and groupFileSent or groupFileSendFailed tells so.
     */
    bool cancelGroupFileSend(const QByteArray& fileId);
    /**
     * KHANDAQ (01.12.2026): the group with that number showed the file whose BEGIN came again
     * (groupFileArrivalStarted) before, in an earlier run too: what came of it goes with its
     * scratch file, no chunk of it is asked for, and what comes of it again in this run is
     * dropped, as of a file that came.
     */
    void dropGroupFileArrival(int groupnumber, const QByteArray& fileId);
    /**
     * KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): the group with that number
     * goes from this device: every file still coming to it goes with its scratch file now, and no
     * chunk of it is asked for. No id is marked seen: the group is not there to send one again.
     */
    void dropGroupFileArrivals(int groupnumber);
    /**
     * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): the choice of Download
     * attachments, which a file of a member of a group follows as a person's does
     * (Air::LargeFiles::computerAutoDownload): one it does not take by itself makes no assembly at
     * its BEGIN, and waits for a tap (groupFileWaitsTap). KHANDAQ (X-5): so does every file of
     * Khandaq Community, whatever the choice.
     */
    void setGroupFileRule(Air::AttachmentMode mode, qint64 limitBytes);
    /**
     * KHANDAQ (GRP-09, 10.12.2026): the members the open profile hides (Settings::getHiddenMembers):
     * a file of theirs makes no assembly at its BEGIN, whatever its size and the download setting,
     * and waits for a tap (groupFileWaitsTap; docs/DESIGN-group-mentions-hidden.md 3.3 rule 5).
     */
    void setHiddenGroupMembers(const QStringList& keys);
    /** KHANDAQ (GRP-09): whether member is among them. */
    bool hidesGroupMember(const ToxPk& member) const;
    /**
     * KHANDAQ (inbox #106, task 14): whether a file of a member of the group with that number comes
     * by itself at its BEGIN (setGroupFileRule), with room for it; Khandaq Community's never do.
     */
    bool groupFileComesByItself(uint32_t groupId, const QString& fileName, qint64 fileSize) const;
    /**
     * KHANDAQ (MED-17, X-5): whether a file of a member that came whole (one packet, or relayed)
     * waits for a tap by that rule: nothing of it is kept then. One a tap asked for, whose
     * assembly is open (fetchGroupFile), is taken.
     */
    bool wholeGroupFileWaitsTap(uint32_t groupId, const QString& fileName, qint64 fileSize,
                                const QByteArray& fileId) const;
    /**
     * KHANDAQ (inbox #106, task 14): a tap on Accept or Download again of a file of a member: its
     * assembly is made from what its entry knows, and its sender asked for it, the whole of it while
     * nothing of it is here (packet 0x14 of 44 bytes, which every client answers); then it comes as
     * a file whose BEGIN came. Its sender serves it while it keeps it. Not started for a file over
     * the cap (one over 200 MiB comes as v2), one with no room, or one whose sender toxcore does
     * not know.
     */
    GroupFileFetch fetchGroupFile(int groupnumber, const ToxPk& sender, const QByteArray& fileId,
                                  const QString& fileName, qint64 fileSize);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the members a file into the
     * group goes to now, at least one, and whether one of them is reached over a relay: the pace
     * the question before a long send counts with (Air::LargeFiles::longSendSeconds).
     */
    GroupSendPace groupSendPace(int groupnumber) const;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /**
     * Test builds only (KHANDAQ_SCREENSHOT_HOOK; task 24, D2): the members and the relay
     * groupSendPace gives every group from now on, so a hand pass shows the question of a group
     * with many members; members 0 gives each group its own again.
     */
    void setGroupSendPaceForShots(int members, bool relayed);
#endif
    /**
     * KHANDAQ (inbox #106, task 14): Decline or Cancel on a file of a member: what came of it goes
     * with its scratch file, none of it is asked for, and its BEGIN and chunks are dropped in this
     * run until fetchGroupFile; nothing is sent to the group.
     */
    void stopGroupFile(int groupnumber, const QByteArray& fileId);
    /**
     * KHANDAQ (MED-18): whether the person stopped this file of a member here (stopGroupFile) and
     * did not ask for it again (fetchGroupFile). What the core handed on of it before the stop
     * reaches the window after it, which leaves the entry of the file as the stop left it
     * (Air::GroupFileStop).
     */
    bool groupFileStopped(int groupnumber, const QByteArray& fileId) const;
    /**
     * KHANDAQ (inbox #13, 27.11): sets the topic, which the group goes by (getGroupTitle):
     * groupTitleChanged under our name in the group once toxcore took it, groupTitleChangeFailed
     * when it refused.
     */
    void changeGroupTitle(int groupId, const QString& title);
    bool sendAction(uint32_t friendId, const QString& action, const QByteArray& msgV3Id,
                    quint32 msgV3Time, ReceiptNum& receipt) override;
    void sendTyping(uint32_t friendId, bool typing);
    /**
     * KHANDAQ (0.2.57): sends a friend a read receipt, the lossless packet 189 as Air::seenPacket
     * builds it. False when toxcore refused it, the friend being offline, say.
     */
    bool sendSeenReceipt(uint32_t friendId, const QByteArray& packet);
    /**
     * KHANDAQ (0.2.63): sends a friend a lossless packet as it is: a reaction
     * (Air::friendReactionPacket) or a read receipt. False when toxcore refused it, the friend
     * being offline, say.
     */
    bool sendFriendLosslessPacket(uint32_t friendId, const QByteArray& packet);
    /**
     * KHANDAQ (0.2.63): sends every member of a group a lossless custom packet as it is: a
     * reaction (Air::groupReactionPacket). False when toxcore refused it: the group is gone or not
     * connected, or we only observe there.
     */
    bool sendGroupCustomPacket(int groupId, const QByteArray& packet) override;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): a lossless custom packet to one
     * member of a group alone, by their key there; false when they are not online or toxcore
     * refused it.
     */
    bool sendGroupCustomPrivatePacket(int groupId, const ToxPk& member, const QByteArray& packet);
    /**
     * KHANDAQ (task 31, section 6, rule 2): what goes right after each BEGIN of a file of ours in a
     * group, as the reply of a file does (the end of the file, 02 68); empty for nothing. Called
     * on the thread of the node, under its lock: it must touch nothing of the window's.
     */
    void setGroupFileEnd(GroupFileEnd made);

    void setNospam(uint32_t nospam);

    /**
     * Asks the network again at once, as Connect again in Settings does. It runs on the thread of
     * the node: call it through a queued connection from elsewhere.
     */
    void reconnect();
    /**
     * KHANDAQ (29.11.2026, C11, docs/NETWORK.md rules 22 and 23): the system says the computer
     * woke (SleepWatch), the window in front or not. It runs on the thread of the node: call it
     * through a queued connection.
     */
    void systemWoke();
    /**
     * KHANDAQ (28.11.2026, C10): what the node says of the network now, for "Copy diagnostics"
     * (NetworkDiagnostics::diagnosticsReport): its link and since when, its transport and proxy,
     * the relays toxcore reports connected with what the node list says of them, and the last
     * passes. Whether the computer has internet is the caller's to fill in.
     */
    NetworkDiagnostics::Diagnostics networkDiagnostics() const;
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rules 47 and 48): the field of the proxy switched on that could not be used
     * when this core was made, None while the network is not held. Held, the core sends nothing: toxcore has no
     * UDP, no LAN discovery and no proxy, its loop does not run and no bootstrap pass is made, until the profile
     * opens again with what is then stored (rule 52). Set before start(), read from any thread.
     */
    ToxOptions::ProxyFault networkHeldFor() const;

signals:
    void connected();
    void disconnected();
    /** Our own link changed: a TOX_CONNECTION value (none, a TCP relay, or direct UDP). */
    void selfLinkChanged(int toxConnection);
    /** How many relays the node holds a connection to; looked at every few seconds. */
    void relaysChanged(int relays);
    /**
     * KHANDAQ (28.11.2026, C5): the restricted-network mode came or went: a network at hand let
     * nothing through for 3 minutes (RestrictedNetworkMode).
     */
    void restrictedChanged(bool restricted);
    /** A friend's link changed: a TOX_CONNECTION value, so a row can tell direct from relayed. */
    void friendLinkChanged(uint32_t friendId, int toxConnection);

    void friendRequestReceived(const ToxPk& friendPk, const QString& message);
    void friendAvatarChanged(const ToxPk& friendPk, const QByteArray& pic);
    void friendAvatarRemoved(const ToxPk& friendPk);

    void requestSent(const ToxPk& friendPk, const QString& message);
    void failedToAddFriend(const ToxPk& friendPk, const QString& errorInfo = QString());

    void usernameSet(const QString& username);
    void statusMessageSet(const QString& message);
    void statusSet(Status::Status status);
    void idSet(const ToxId& id);

    void failedToSetUsername(const QString& username);
    void failedToSetStatusMessage(const QString& message);
    void failedToSetStatus(Status::Status status);
    void failedToSetTyping(bool typing);

    void saveRequest();
    /** QA live F11: what the profile keeps of our leaves changed (getPendingGroupLeaves). */
    void pendingGroupLeavesChanged(const QString& stored);
    /** 0.2.56: what the profile keeps of our unsynced joins changed (getUnsyncedGroupJoins). */
    void unsyncedGroupJoinsChanged(const QString& stored);
    /**
     * KHANDAQ (parity GRP-05): what the profile keeps of the passwords of those joins changed
     * (getUnsyncedGroupPasswords).
     */
    void unsyncedGroupPasswordsChanged(const QString& stored);
    /** KHANDAQ (GRP-10): what the profile keeps of those joins that wait changed. */
    void waitingGroupJoinsChanged(const QString& stored);
    /**
     * KHANDAQ (beta feedback 2026-11-22): what the profile keeps of the groups with a name of our
     * own changed (getGroupSelfNames).
     */
    void groupSelfNamesChanged(const QString& stored);

    /**
     * @deprecated prefer signals using ToxPk
     */

    void fileAvatarOfferReceived(uint32_t friendId, uint32_t fileId, const QByteArray& avatarHash, uint64_t filesize);

    /**
     * msgV3Id: KHANDAQ (0.2.57) the 32-byte id of a text that came with the msgV3 trailer, which
     * read receipts, edits, deletions and reactions point at; empty for a plain text.
     * msgV3Time: KHANDAQ (sounds, 29.11.2026) the time the trailer says it was written, in seconds
     * since 1970 by the sender's clock; 0 for a plain text.
     */
    void friendMessageReceived(uint32_t friendId, const QString& message, bool isAction,
                               const QByteArray& msgV3Id, quint32 msgV3Time);
    void friendAdded(uint32_t friendId, const ToxPk& friendPk);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10, rule 2): a chat with a person begins here:
     * their request accepted, or ours sent (not a friend read at the start). After friendAdded.
     */
    void friendBegun(uint32_t friendId, const ToxPk& friendPk);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): an end of a message of a group (02 68) came
     * from sender, to the whole group or to us alone (privately).
     */
    void groupAutoDeleteReceived(int groupnumber, const ToxPk& sender, const QByteArray& packet,
                                 bool privately);
    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): when a text of sender that
     * waited on their device was written (02 69, Air::WrittenTime), from sender itself to the whole
     * group, read while the peer number is still theirs: its text takes it from its author only.
     */
    void groupWrittenTimeReceived(int groupnumber, const ToxPk& sender, const QByteArray& packet);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1, version 2.1): a row of the history
     * the member server serves us comes next (right before its own signal): a text by its message
     * id (fileId empty) or a file by its id. Only that member's relayed end may name it.
     */
    void groupServedRow(int groupnumber, const ToxPk& author, uint32_t messageId,
                        const QByteArray& fileId, const ToxPk& server);

    void friendStatusChanged(uint32_t friendId, Status::Status status);
    void friendStatusMessageChanged(uint32_t friendId, const QString& message);
    void friendUsernameChanged(uint32_t friendId, const QString& username);
    void friendTypingChanged(uint32_t friendId, bool isTyping);

    void friendRemoved(uint32_t friendId);
    void friendLastSeenChanged(uint32_t friendId, const QDateTime& dateTime);

    void emptyGroupCreated(int groupnumber, const GroupId groupId, const QString& title = QString());
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 2): this device created the group now
     * (createGroup), after its emptyGroupCreated. Never for a group held already: loadGroups tells
     * those at each start with emptyGroupCreated alone.
     */
    void groupCreatedHere(int groupnumber);
    void groupInviteReceived(const GroupInvite& inviteInfo);
    /**
     * messageId: what the edits, deletions and reactions of the group point at (stage 3, item 10).
     * author: the member's key in the group, read as the message came (onGroupMessage).
     */
    void groupMessageReceived(int groupnumber, const ToxPk& author, const QString& message,
                              bool isAction, uint32_t messageId);
    /**
     * KHANDAQ (0.2.63): a text a member relayed from the history of the group (0x02,
     * handleSyncedGroupText). author: the key that member names, which nothing proves (K-01);
     * sentAt: the time it was written (Air::syncedTextTimeMs). Never an alert.
     * KHANDAQ (K-01, 29.11.2026, inbox #72): authorProved when the member who relayed it is that
     * author (Air::relayProvesAuthor); otherwise it shows "Author not confirmed".
     */
    void groupSyncedMessageReceived(int groupnumber, const ToxPk& author, const QString& message,
                                    uint32_t messageId, const QDateTime& sentAt,
                                    bool authorProved);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the author's own copy of a text told before with its
     * author unproved came, live or relayed by them: the entry of author with that id and these
     * words takes the author's name. Nothing new is shown, and nothing alerts.
     * KHANDAQ (K-01, 30.11.2026, inbox #72): live when it came live (handleGroupText): only that
     * copy is confirmed to the author (GroupMessageDispatcher::onSyncedTextProved).
     */
    void groupSyncedTextProved(int groupnumber, const ToxPk& author, const QString& message,
                               uint32_t messageId, bool live);
    /**
     * KHANDAQ (inbox #74): a text a member relayed from the history of the group under author, a
     * key we had in it before the one we have now (handleSyncedGroupText): words are its bytes as
     * the packet carried them, sentAt the time it names (Air::syncedTextTimeMs). Ours when the
     * ledger of what we sent proves it, nobody's otherwise (Air::classifyRelayedText); never a
     * member's, and never an alert or a receipt.
     */
    void groupSyncedOwnTextReceived(int groupnumber, const ToxPk& author, const QString& message,
                                    const QByteArray& words, uint32_t messageId,
                                    const QDateTime& sentAt);
    /**
     * KHANDAQ (inbox #74): the key toxcore gave us in the group of chatId, noted the first time
     * this run learns it (Air::OwnGroupKeys): at a create, a join, a join again, a start and a
     * send. firstOfGroup when no key of the group was kept before: the history keeps it
     * (History::noteOwnGroupKey), and fills the ledger of the group once (OwnGroupLedger).
     */
    void ownGroupKeyNoted(const QByteArray& chatId, const ToxPk& key, bool firstOfGroup);
    /**
     * KHANDAQ (30.11.2026): the member of the group whose key is member got the text toxcore gave
     * the id messageId (handleGroupDeliveryReceipt): one of ours, if any of ours has that id.
     */
    void groupDeliveryReceiptReceived(int groupnumber, const ToxPk& member, uint32_t messageId);
    /** An edit, a deletion or a reaction a friend sent: lossless packet 186, 187 or 188, as it came. */
    void friendMessageEffect(uint32_t friendId, const QByteArray& packet);
    /** KHANDAQ (0.2.57): a read receipt a friend sent, lossless packet 189, as it came. */
    void friendSeenReceived(uint32_t friendId, const QByteArray& packet);
    /** KHANDAQ (task 31, docs/AUTO-DELETE.md section 4): the timer of the chat (165) or the end of a
     * message (166) a friend sent, as it came. */
    void friendAutoDeleteReceived(uint32_t friendId, const QByteArray& packet);
    /**
     * KHANDAQ (28.11.2026): the reply a file of a friend was sent as, lossless packet 191, as it
     * came (Air::readFriendFileReplyPacket reads it).
     */
    void friendFileReplyReceived(uint32_t friendId, const QByteArray& packet);
    /**
     * KHANDAQ (29.11.2026): the whole ID of a friend, 76 hexadecimal characters in upper case: the
     * one they sent (lossless packet 161, checked against their key, DESIGN-contact-ids.md §1), or
     * the one our request to them went to.
     */
    void friendAddressKnown(uint32_t friendId, const QString& address);
    /**
     * KHANDAQ (NOT-03, docs/WAKE.md section 2): the bytes after the id of a lossless packet 181 of a
     * friend, the address of their phone at the push relay as they sent it, read by the window.
     */
    void friendWakeAddressReceived(const ToxPk& friendPk, const QByteArray& address);
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): a whole lossless packet 190 of a friend (its id included), what their
     * phone gives the previews of its wakes, read by the window. It is never logged.
     */
    void friendPushPreviewPacketReceived(const ToxPk& friendPk, const QByteArray& packet);
    /**
     * KHANDAQ (29.11.2026, inbox #70): a contact told us their key in one of our groups (lossless
     * packet 162, checked as DESIGN-group-invite-members.md §2 has it): the chat id, the contact
     * and that key, 64 hexadecimal characters in upper case each. alreadyInNotice: they were in
     * the group already when our invitation to it came, which went less than 2 minutes ago.
     */
    void contactGroupKeyKnown(const QString& groupKey, const QString& contactKey,
                              const QString& memberKey, bool alreadyInNotice);
    /**
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): a friend answered a question
     * about a member (packet 162 of why 04 or 05): the subject of the question, 32 bytes, and yes.
     */
    void memberKeyAnswered(const ToxPk& friendPk, const QByteArray& subject, bool yes);
    /**
     * KHANDAQ (28.11.2026): the reply a file of a member was sent as, 0x45 to the group or to us
     * alone after the BEGIN of a resend, as it came (Air::readGroupFileReplyPacket reads it).
     * sender: the member's key in the group, resolved as it came.
     */
    void groupFileReplyReceived(int groupnumber, const ToxPk& sender, const QByteArray& packet);
    /** An edit, a deletion or a reaction a member sent to the group: 0x41, 0x42 or 0x43, as it came. */
    void groupMessageEffect(int groupnumber, const ToxPk& sender, const QByteArray& packet);
    void groupNamelistChanged(int groupnumber, int peernumber, uint8_t change);
    void groupPeerlistChanged(int groupnumber);
    /**
     * KHANDAQ (task 19A, PWR-02, 05.12.2026): a peer joined the group, with the key toxcore gives it
     * now; the members change by that one (Group::peerJoined). groupPeerlistChanged, which reads
     * the whole list, comes for a join whose key toxcore did not give.
     */
    void groupPeerJoined(int groupnumber, uint32_t peerId, const ToxPk& peerPk);
    /** KHANDAQ (task 19A, PWR-02): a peer left the group; the members change by that one (Group::peerExited). */
    void groupPeerExited(int groupnumber, uint32_t peerId);
    void groupPeerNameChanged(int groupnumber, const ToxPk& peerPk, const QString& newName);
    /**
     * A new title of a group, and who gave it: their name in the group and (KHANDAQ, 30.11.2026,
     * owner task 9) their key in it; both empty when nobody is known.
     */
    void groupTitleChanged(int groupnumber, const QString& author, const QString& title,
                           const ToxPk& authorKey);
    /**
     * KHANDAQ (inbox #13, 27.11): toxcore refused the new name of changeGroupTitle (our role, the
     * topic lock, no connection): the group keeps the title it has.
     */
    void groupTitleChangeFailed(int groupnumber);
    void groupSentFailed(int groupId);
    void groupJoined(int groupnumber, GroupId groupId);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): this device joined a group it did not hold, by its ID or
     * by an invitation (rule 8): a new member, which may get the history of the group. Not for a
     * group it founded, nor for one it held already.
     */
    void groupJoinedAsNewMember(int groupnumber, const QByteArray& chatId);
    /** KHANDAQ (inbox #137, 04.12.2026): a member of the group came online (onGroupPeerJoin). */
    void groupPeerCameOnline(int groupnumber, const ToxPk& member);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): a packet of the history for new members from a member
     * (handleNewMemberHistoryPacket); fromFounder when toxcore gave the member the role of founder
     * as it came.
     */
    void newMemberHistoryPacket(int groupnumber, const ToxPk& member, const QByteArray& packet,
                                bool fromFounder);
    /**
     * KHANDAQ (task 46, GRP-31): a 02 6D from a member (handleGroupHiddenListPacket); fromManager when
     * toxcore gave the member the role of founder or moderator as it came.
     */
    void groupHiddenListPacket(int groupnumber, const ToxPk& member, const QByteArray& packet,
                               bool fromManager);
    /** KHANDAQ (inbox #137, 04.12.2026): a member asks for the last 130 minutes (0x01). */
    void groupHistoryAsked(int groupnumber, const ToxPk& asker);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): a row of an open serve (openHistorySession) was taken, a
     * text or a file of the history, at time (seconds since 1970) and of bytes.
     */
    void historySessionRowTaken(int groupnumber, quint32 session, qint64 time, qint64 bytes);
    /**
     * 0.2.56: an invite into a group that toxcore still held (one we leave, or one joined by its ID
     * that never synced) is accepted once toxcore let go of that instance, and joinGroupchat
     * returned that instance's number; toxcore refused the invite then. A group we leave is gone;
     * one joined by its ID is joined by its ID again, and groupJoined gives its new number.
     */
    void groupInviteAcceptFailed(const QByteArray& chatId);
    /**
     * 0.2.56: that group joined by its ID could not be joined again either: toxcore holds no
     * instance of it now, and may give groupNumber, the one it had, to another group. The profile
     * keeps its chat id, and the next start joins it by its ID again (rejoinStoredGroups).
     */
    void groupRejoinFailed(const QByteArray& chatId, uint32_t groupNumber);
    /**
     * KHANDAQ (parity GRP-05): the members of the group do not let us in, for a reason of
     * Air::GroupRefusal: said once for each reason until we are in or ask for it again.
     */
    void groupJoinRefused(const QByteArray& chatId, int reason);
    /**
     * A role in the group changed, someone was removed, or the voice or privacy state changed;
     * KHANDAQ (inbox #13, 27.11): or the topic lock, which says who may rename the group;
     * KHANDAQ (parity GRP-05): or the password, or the member limit.
     */
    void groupModerationChanged(int groupnumber);
    /**
     * KHANDAQ (inbox #50, parity with iOS 29.11): a member left the group: said it is leaving
     * (Air::GroupLeaveNotices), or was removed, by us too (kickGroupPeer, on the thread that
     * called it). Not one who closed the app, timed out or lost the connection, who is still a
     * member: toxcore reports their exit the same way as a leave.
     */
    void groupMemberLeft(int groupnumber, const ToxPk& memberKey);
    /** A peer of the group wrote to us alone. */
    void groupPrivateMessageReceived(int groupnumber, const ToxPk& peerPk, const QString& message,
                                     bool isAction);
    /**
     * KHANDAQ (26.11.2026): the member of the group with this key sent us their Tox ID, as an
     * offer to become contacts or as the accept of ours, with the nonce of the offer.
     */
    void groupContactPacketReceived(int groupnumber, const ToxPk& member, bool accept,
                                    const QByteArray& address, const QByteArray& nonce);
    // KHANDAQ (external audit 2026-08-21, K-01): `wasSynced` says whether this row arrived through
    // HISTORY SYNC rather than live. It matters because the two carry completely different
    // guarantees: a live packet is authenticated by toxcore, while a synced one names an author that
    // the relaying peer simply wrote into the packet. Desktop has no signed-history consumer (0x02
    // dies at the version gate), so every synced row is unverified by construction — and until now
    // one was indistinguishable from a live one at the point where a notification is raised.
    // fileId: the 32-byte id of the file in its packets, which a deletion or a reaction points at.
    // KHANDAQ (inbox #137, 05.12.2026): authorProved, of a synced file, says whether the member who
    // relayed it is the author it names (Air::relayProvesAuthor), as for a relayed text; a file
    // another member relayed shows under "Author not confirmed". Always true for a live one.
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): sentMs, of a live one, when its packet
    // says it was sent, never later than it came; 0 for none, and for a relayed one.
    void groupFileReceived(int groupnumber, ToxPk sender, const QString& fileName,
                           const QByteArray& fileData, const QDateTime& timestamp, bool wasSynced,
                           const QByteArray& fileId, bool authorProved, qint64 sentMs);
    /**
     * KHANDAQ (task 14, desktop part 2): a file of more than one packet came whole, live, and is
     * handed over by the file its chunks were put together in, at path, of fileSize bytes, never
     * read into memory (a file of a group may be of 2 GiB). The receiver of the signal owns that
     * file from now on: it moves it where the file goes, or deletes it. sentMs: as its BEGIN said
     * (groupFileArrivalStarted).
     */
    void groupFileArrived(int groupnumber, ToxPk sender, const QString& fileName,
                          const QString& path, qint64 fileSize, const QDateTime& timestamp,
                          const QByteArray& fileId, qint64 sentMs);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a v2 BEGIN of sender named
     * the notice for old members its sender sends with it, by its hash (8 bytes): that text is
     * hidden here (Air::LargeFiles::NoticeBook), whether the file comes or not.
     */
    void groupFileNoticeNamed(int groupnumber, const ToxPk& sender, const QByteArray& noticeHash);
    /**
     * KHANDAQ (task 14, desktop part 2, section 3): the notice for old members of a file of ours
     * went, as an ordinary text right after its first BEGIN; self is our key in the group. The
     * window keeps that it went (Send again sends no second one) and hides a copy history brings.
     */
    void groupFileNoticeSent(int groupnumber, const ToxPk& self, const QByteArray& fileId,
                             const QByteArray& noticeHash, const QString& noticeText);
    /**
     * 0.2.57: a file of more than one packet comes into the group: its BEGIN came, and its chunks
     * come from now on (groupFileArrivalProgress). It ends as groupFileReceived with the same id,
     * or as groupFileArrivalFailed once it is given up. sender is empty while toxcore cannot say
     * whose the BEGIN is. sentMs: KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12), when the BEGIN
     * says the file was sent, never later than it came; 0 for none.
     */
    void groupFileArrivalStarted(int groupnumber, const ToxPk& sender, const QString& fileName,
                                 qint64 fileSize, const QByteArray& fileId, qint64 sentMs);
    /**
     * KHANDAQ (inbox #106, task 14): the BEGIN of a file of a member came that the downloads rule
     * does not take by itself (setGroupFileRule): nothing of it is kept, and its entry waits for a
     * tap (fetchGroupFile). Each BEGIN of it says so again. sentMs: as groupFileArrivalStarted
     * gives it, of its BEGIN or of its one packet.
     */
    void groupFileWaitsTap(int groupnumber, const ToxPk& sender, const QString& fileName,
                           qint64 fileSize, const QByteArray& fileId, qint64 sentMs);
    /**
     * KHANDAQ (MED-17, X-5, docs/LARGE-FILES.md section 2): a file of a member relayed whole from
     * the history of the group (history sync, the history for new members) that the downloads rule
     * does not take by itself: nothing of it is kept, and its entry waits for a tap, at the time
     * on its row (time), naming nobody unless its author relayed it (authorProved), as
     * groupFileReceived says of one taken. A file of one packet that comes live says
     * groupFileWaitsTap.
     */
    void groupFileWaitsTapRelayed(int groupnumber, const ToxPk& author, const QString& fileName,
                                  qint64 fileSize, const QByteArray& fileId,
                                  const QDateTime& time, bool authorProved);
    /** How many bytes of the file came so far, a few times a second. */
    void groupFileArrivalProgress(const QByteArray& fileId, qint64 bytesReceived);
    /** The file did not come: its chunks stopped, and asking for them did not bring them. */
    void groupFileArrivalFailed(const QByteArray& fileId);
    /**
     * A file of more than one packet that we send into the group: its chunks go from now on.
     * KHANDAQ (29.11.2026): or a file of one packet that waits for a member (sendGroupFile).
     * replyHeader: KHANDAQ (28.11.2026), the reply it goes as, which its entry shows; or none.
     * sentMs: KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12), when it was sent, which its entry
     * is dated by and its packets say.
     */
    void groupFileSendStarted(int groupnumber, const QString& fileName, const QString& localPath,
                              qint64 fileSize, const QByteArray& fileId,
                              const QString& replyHeader, qint64 sentMs);
    /**
     * KHANDAQ (inbox #44): the BEGIN of our file went to the group, from which the members draw its
     * entry: the words sent with it, its caption, go now (GroupMessageDispatcher::fileOffered). Each
     * time it starts again too.
     */
    void groupFileOffered(int groupnumber, const QByteArray& fileId);
    /** How many bytes of the file have gone so far, a few times a second. */
    void groupFileSendProgress(const QByteArray& fileId, qint64 bytesSent);
    /**
     * The group of the file has nobody to send it to (waiting), and nothing of it goes; or has
     * again, and the file goes from its start. After Air::GroupFileQueue::aloneLimitMs of
     * waiting it fails. Not waiting is said too of a file that starts again for the members that
     * came (Air::GroupFileQueue::restartMs).
     */
    void groupFileSendWaiting(const QByteArray& fileId, bool waiting);
    /** The file stopped before its last chunk: the group is gone, or refused it, or the file. */
    void groupFileSendFailed(const QByteArray& fileId);
    /**
     * Every packet of the file went to toxcore. replyHeader and sentMs: as groupFileSendStarted
     * gives them; a file of one packet that went at once has its entry made by this.
     */
    void groupFileSent(int groupnumber, const QString& fileName, const QString& localPath,
                       qint64 fileSize, const QByteArray& fileId, const QString& replyHeader,
                       qint64 sentMs);
    /**
     * KHANDAQ (0.2.60): a member asks for chunks of a file of the group that we do not hold: one
     * of ours from before a restart, maybe, or one kept too long. The window answers with
     * restoreSentGroupFile or sentGroupFileUnknown.
     */
    void sentGroupFileWanted(int groupnumber, const QByteArray& chatId, const QByteArray& fileId);
    void actionSentResult(uint32_t friendId, const QString& action, int success);

    void receiptRecieved(int friedId, ReceiptNum receipt);

    void failedToRemoveFriend(uint32_t friendId);

private:
    // KHANDAQ (names, 30.11.2026): the test that feeds raw bytes into the callbacks toxcore calls
    // (NAMES.md §12.2), test/core/namesbypass_test.cpp.
    friend class TestNamesBypass;
    // KHANDAQ (inbox #105): the one that feeds an invitation we asked for into them,
    // test/core/coregroupjoin_test.cpp.
    friend class TestCoreGroupJoin;
    // KHANDAQ (task 14, desktop part 2): the one that turns v2 sending on for its own core and
    // reads what a file of ours keeps, test/core/coregroupfile_test.cpp.
    friend class TestCoreGroupFile;
    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 43): the one that hands the packets of a group's
    // photo to both callbacks of a group's custom packets, test/core/coregroupphoto_test.cpp.
    friend class TestCoreGroupPhoto;

    Core(QThread* coreThread_, IBootstrapListGenerator& bootstrapListGenerator_, const ICoreSettings& settings_);

    static void onFriendRequest(Tox* tox, const uint8_t* cFriendPk, const uint8_t* cMessage,
                                size_t cMessageSize, void* core);
    static void onFriendMessage(Tox* tox, uint32_t friendId, Tox_Message_Type type,
                                const uint8_t* cMessage, size_t cMessageSize, void* core);
    static void onFriendNameChange(Tox* tox, uint32_t friendId, const uint8_t* cName,
                                   size_t cNameSize, void* core);
    static void onFriendTypingChange(Tox* tox, uint32_t friendId, bool isTyping, void* core);
    static void onStatusMessageChanged(Tox* tox, uint32_t friendId, const uint8_t* cMessage,
                                       size_t cMessageSize, void* core);
    static void onUserStatusChanged(Tox* tox, uint32_t friendId, Tox_User_Status userstatus,
                                    void* core);
    static void onConnectionStatusChanged(Tox* tox, uint32_t friendId, Tox_Connection status,
                                          void* vCore);
    static void onGroupInvite(Tox* tox, uint32_t friendId, const uint8_t* inviteData, size_t length,
                              const uint8_t* groupName, size_t groupNameLength, void* vCore);
    static void onGroupMessage(Tox* tox, uint32_t groupId, uint32_t peerId, Tox_Message_Type type,
                               const uint8_t* cMessage, size_t length, uint32_t messageId, void* vCore);
    static void onGroupPeerJoin(Tox* tox, uint32_t groupId, uint32_t peerId, void* vCore);
    static void onGroupPeerExit(Tox* tox, uint32_t groupId, uint32_t peerId, Tox_Group_Exit_Type exitType,
                                const uint8_t* name, size_t nameLength, const uint8_t* partMessage,
                                size_t partMessageLength, void* vCore);
    static void onGroupPeerNameChange(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* name,
                                      size_t length, void* core);
    static void onGroupTopicChange(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* topic,
                                   size_t length, void* vCore);
    static void onGroupSelfJoin(Tox* tox, uint32_t groupId, void* vCore);
    static void onGroupModeration(Tox* tox, uint32_t groupId, uint32_t sourcePeerId,
                                  uint32_t targetPeerId, Tox_Group_Mod_Event modType, void* vCore);
    static void onGroupVoiceState(Tox* tox, uint32_t groupId, Tox_Group_Voice_State voiceState,
                                  void* vCore);
    static void onGroupPrivacyState(Tox* tox, uint32_t groupId,
                                    Tox_Group_Privacy_State privacyState, void* vCore);
    static void onGroupTopicLock(Tox* tox, uint32_t groupId, Tox_Group_Topic_Lock topicLock,
                                 void* vCore);
    static void onGroupPeerLimit(Tox* tox, uint32_t groupId, uint32_t peerLimit, void* vCore);
    static void onGroupPassword(Tox* tox, uint32_t groupId, const uint8_t* password, size_t length,
                                void* vCore);
    static void onGroupPrivateMessage(Tox* tox, uint32_t groupId, uint32_t peerId,
                                      Tox_Message_Type type, const uint8_t* message, size_t length,
                                      void* vCore);
    static void onGroupJoinFail(Tox* tox, uint32_t groupId, Tox_Group_Join_Fail failType, void* vCore);
    static void onGroupCustomPacket(Tox* tox, uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                    size_t length, void* vCore);
    static void onGroupCustomPrivatePacket(Tox* tox, uint32_t groupId, uint32_t peerId,
                                           const uint8_t* data, size_t length, void* vCore);
    bool sendGroupLeaveNotice(int groupId) const;
    /**
     * KHANDAQ (inbox #105): a live text of the member with this key came, to the group or to us
     * alone: one that was gone may be back by it (Air::GroupLeaveNotices). Called with coreLoopLock
     * held.
     */
    void noteLiveGroupText(uint32_t groupId, const ToxPk& author);
    /**
     * KHANDAQ (0.2.63): asks the member with this key for the history of a public group (0x01),
     * at the pace of Air::HistoryRequestPace; the phones serve it as texts (0x02) and files
     * (0x03). Not while we, or they, only observe: toxcore carries no custom packet of an
     * observer, nor in a Debug run with Air::NewMemberHistory::qaNoRecentSyncVariable set (QA).
     * Called with coreLoopLock held.
     */
    void requestGroupHistory(uint32_t groupId, const ToxPk& peerPk);
    /**
     * KHANDAQ (0.2.63): the same a moment from now, of the member with this key, or of every
     * member for an empty key; nothing when the group number is another group's by then.
     */
    void requestGroupHistoryLater(uint32_t groupId, const ToxPk& peerPk);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): what an open serve says of a row of the history from
     * relayer, of that time (rule 27): Air::NewMemberHistory::acceptSession, acceptDrop, or
     * acceptToday when no serve of the group is open or relayer is not its server. A row taken
     * under the session's window that would pass its own bounds (500 rows, 8 MiB, rule 30) is
     * dropped too, and so is one no serve takes in a Debug run with
     * Air::NewMemberHistory::qaNoRecentSyncVariable set (acceptOfNoServeHere, QA). Called with
     * coreLoopLock held.
     */
    int historySessionAccepts(uint32_t groupId, const ToxPk& relayer, qint64 time, qint64 bytes);
    /** A row historySessionAccepts took was kept: counted, and told. With coreLoopLock held. */
    void historySessionKept(uint32_t groupId, qint64 time, qint64 bytes);
    void leaveGroupAfterNotice(int groupId);
    void leaveRecordedGroup(const Air::PendingGroupLeaves::Leave& leave, const char* event);
    uint32_t replaceLeavingGroup(const QByteArray& chatId, std::function<void()> join);
    void acceptDeferredGroupInvite(const GroupInvite& inviteInfo, uint32_t joinedByIdNum,
                                   const QString& typedPassword);
    void iterateTox();
    bool ignoresGroup(uint32_t groupNumber) const;
    struct OutgoingGroupFile;
    bool sendsGroupFileTo(const OutgoingGroupFile& send) const;
    bool queueGroupFile(int groupId, const QString& fileName, const QString& localPath,
                        qint64 size, const QString& replyHeader, const QByteArray& data,
                        QByteArray* queuedId, const QByteArray& fileId = QByteArray(),
                        qint64 sentMs = 0);
    bool sendGroupFilePacket(uint32_t groupNumber, const QByteArray& fileId,
                             const OutgoingGroupFile& send);
    bool sendGroupFileBegin(OutgoingGroupFile& send, const QByteArray& fileId);
    bool sendGroupFileChunk(OutgoingGroupFile& send, const QByteArray& fileId, int chunk);
    void sendGroupFileChunks();
    bool sendQueuedGroupFilePacket(const Air::GroupFileQueue::Packet& packet, qint64 nowMs,
                                   bool relayed);
    void tellGroupFilesWaiting();
    int groupFileMembers(int groupId) const;
    bool groupPeerRelayed(uint32_t groupId, uint32_t peerId) const;
    bool groupFileRelayed(int groupId) const;
    bool groupFileResendRelayed(int index) const;
    void failGroupFileSend(const QByteArray& fileId, const char* reason);
    void keepSentGroupFile(const QByteArray& fileId, const OutgoingGroupFile& send, qint64 nowMs);
    bool prepareGroupFileV2(OutgoingGroupFile& send, bool noticeDue);
    void hashGroupFile(const QByteArray& fileId, const QString& localPath, qint64 size);
    void tailGroupFile(const QByteArray& fileId, const QString& localPath, const QString& fileName,
                       qint64 size);
    void groupFileTailed(const QByteArray& fileId, const QString& localPath, qint64 size,
                         const QByteArray& tail);
    void flushGroupFileTails(int groupId);
    void groupFileHashed(const QByteArray& fileId, const QString& localPath, qint64 size,
                         const QByteArray& fileSha256);
    void answerGroupFileRequest(uint32_t groupId, uint32_t peerId, const uint8_t* data,
                                size_t length);
    int nextGroupFileResend(qint64 nowMs) const;
    void sendGroupFileResend(int index, qint64 nowMs, bool relayed);
    void sendGroupFileReply(uint32_t groupId, const QByteArray& fileId, const QString& replyHeader);
    void sendGroupFileReplyTo(uint32_t groupId, uint32_t peerId, const QByteArray& fileId,
                              const QString& replyHeader);
    /** version: 1, or 2 for a file of v2 (docs/LARGE-FILES.md section 3), as its REQUEST goes. */
    void askForMissingChunks(uint32_t groupId, uint32_t senderPeer, const QByteArray& msgId,
                             const QVector<bool>& received, uint8_t version);

    static void onLosslessPacket(Tox* tox, uint32_t friendId,
                                   const uint8_t* data, size_t length, void* core);
    static void onReadReceiptCallback(Tox* tox, uint32_t friendId, uint32_t receipt, void* vCore);

    SendResult sendGroupMessageWithType(int groupId, const QString& message,
                                        Tox_Message_Type type, uint32_t& wireId);
    bool sendMessageWithType(uint32_t friendId, const QString& message, Tox_Message_Type type,
                             const QByteArray& msgV3Id, quint32 msgV3Time, ReceiptNum& receipt);
    void sendHighLevelAck(uint32_t friendId, const QByteArray& msgV3Id);
    bool checkConnection();
    /** Counts the relays the node holds a connection to, at most every few seconds. */
    void countRelays();
    /**
     * KHANDAQ (28.11.2026, C5): at every turn of the loop, the restricted-network mode: whether
     * the computer slept, whether the system has a network, and whether it lets the node through.
     */
    void watchRestrictedNetwork(bool reached);
    /**
     * C5: whether the system has a network, and whether it is another one, by the routes toward
     * the node list as it comes (NetworkLook); the loop is held. True when another network came.
     */
    bool lookAtSystemNetwork();
    /**
     * KHANDAQ (28.11.2026, liveness rule 13): another network, or the system came online (detail
     * says which, in the log): full speed, the lookups of names forgotten, and the passes and the
     * backoff start over, with a pass now. The loop is held.
     */
    void changeNetwork(const QString& detail);
    /**
     * KHANDAQ (28.11.2026, rule 7): the passes ask every node on IPv6. The system has IPv6 and no
     * route to IPv4, and toxcore runs with IPv6 and without a proxy: a proxy reaches the nodes on a
     * network of its own.
     */
    bool ipv6OnlyPasses() const;
    /**
     * KHANDAQ (29.11.2026, C11, rule 23): a sign that the computer woke, of the system or of a gap
     * of the loop (source says which, in the log). The first starts the wake wakeDelayMs later, on
     * this thread; those within WakeWatch::sameWakeMs of it are that wake. The loop is held.
     */
    void noteWake(const QString& source, qint64 wallMs);
    /**
     * KHANDAQ (29.11.2026, C11, rule 21): the wake, on its timer. It does what another network
     * does, the window in front or not and whatever the node's connection status says, which on
     * Linux and macOS is the one from before the sleep: the network looked at again, full speed,
     * the lookups of names forgotten, and the passes and the backoff start over, with a pass now.
     * Another network that started the passes over since the first sign has done it all.
     */
    void resumeAfterSleep();
    /**
     * KHANDAQ (29.11.2026, C11): the one way the passes start over (liveness rule 13): as on a new
     * network for another network and a wake, on the same one for Connect again. The loop is held.
     */
    void startPassesOver(qint64 nowMs, bool newNetwork);

    void makeTox(QByteArray savedata, ICoreSettings* s);
    void loadFriends();
    void loadGroups();
    /** A bootstrap pass (BootstrapPlanner); reason names what asked for it, in the log. */
    void bootstrapDht(const QString& reason);
    /**
     * KHANDAQ (30.11.2026, C2, docs/NETWORK.md rules 16 and 17): the start of a pass of an offline
     * node, before the report of the relays is read: toxcore drops the relays that keep stalling,
     * those of the node list given then rest, and the record of the pass says which it dropped.
     */
    void dropStalledRelays(const QList<DhtServer>& nodes, NetworkDiagnostics::PassRecord* record);
    /**
     * The node list with every address an IP literal: a name stands as it was last resolved, off
     * this thread (BootstrapHosts), and for nothing until it is.
     */
    QList<DhtServer> literalBootstrapNodes();
    /**
     * Looks a name of the node list up for BootstrapHosts, with QHostInfo::fromName on a thread of
     * its own; the end comes to onHostResolved on this thread.
     */
    void lookUpHost(const QString& name, int round);
    void onHostResolved(const QString& name, int round, const QHostInfo& info);
    /** The relays toxcore holds a connection to now, from tox_get_all_tcp_relays. */
    std::vector<BootstrapPlanner::Link> connectedRelays() const;

    void checkLastOnline(uint32_t friendId);
    void reconnectGroupIfDisconnected(uint32_t groupNum) const;
    void kickstartGroupConnection(uint32_t groupNum) const;
    void maintainGroups();
    /**
     * KHANDAQ (parity GRP-05): the groups that refused us, asked again when their time comes
     * (Air::GroupJoinRefusals); the ones that never synced too, which toxcore does not list.
     */
    void retryRefusedGroups();
    /**
     * Whether the group can be joined by its ID again with another password:
     * groupTakesPassword.
     */
    bool canRejoinByChatId(uint32_t groupNumber) const;
    /** The join of a group toxcore has, again with another password: its number, or UINT32_MAX. */
    uint32_t rejoinWithPassword(uint32_t groupNumber, const QByteArray& chatId,
                                const QByteArray& password);
    /** The password a join by ID goes with, kept until the group synced; empty for none. */
    void keepGroupPassword(const QByteArray& chatId, const QByteArray& password);
    /** KHANDAQ (GRP-10): the password held for the group (rule 8); empty for none. */
    QByteArray heldGroupPassword(const QByteArray& chatId) const;
    /**
     * KHANDAQ (GRP-10): after a step of the group's invitation (Air::GroupInvitation): what the
     * profile keeps of it is told when it changed, and an entry that holds nothing goes.
     */
    void groupInvitationStepped(const QByteArray& chatId, const Air::GroupInvitation& before);
    /** How a setting of the founder's went: saves the profile once toxcore holds it. */
    bool groupSettingSet(int groupId, const char* setting, int error, bool held);
    void requestGroupInviteFromFriends(const QByteArray& chatId);
    void forgetUnsyncedGroupJoin(const QByteArray& chatId);
    std::vector<uint32_t> heldGroupNumbers() const;
    QString groupSelfNameFor(const QByteArray& chatId) const;
    bool applyGroupSelfName(uint32_t groupNumber);
    /**
     * KHANDAQ (inbox #74): our key in the group now, among the keys we have had in it
     * (ownGroupKeys); told when new (ownGroupKeyNoted). Called with coreLoopLock held.
     */
    void noteGroupSelfKey(uint32_t groupNumber);
    void resendPendingGroupInviteRequests(uint32_t friendId);
    void handleGroupInviteRequestPacket(uint32_t friendId, const uint8_t* data, size_t length);
    /** KHANDAQ (29.11.2026): our whole ID to a friend, lossless packet 161. */
    void sendOwnId(uint32_t friendId);
    /** KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P2): packet 190/04 to a friend whose connection starts. */
    void sendRouteAbility(uint32_t friendId);
    void handleContactIdPacket(uint32_t friendId, const uint8_t* data, size_t length);
    void handleWakeAddressPacket(uint32_t friendId, const uint8_t* data, size_t length);
    void handlePushPreviewPacket(uint32_t friendId, const uint8_t* data, size_t length);
    bool autoAcceptRequestedGroupInvite(const GroupInvite& inviteInfo);
    /**
     * KHANDAQ (29.11.2026, inbox #70): the group of the chat id while we are in it: synced, as a
     * join by its ID that never did is no membership yet, and not being left; UINT32_MAX otherwise.
     */
    uint32_t groupWeAreIn(const QByteArray& chatId) const;
    /** Our key in the group to the contact whose invitation to it we took or dropped (162). */
    void sendGroupKey(uint32_t friendId, uint32_t groupNumber, Air::GroupKeyReason why);
    void handleGroupKeyPacket(uint32_t friendId, const uint8_t* data, size_t length);
    /**
     * KHANDAQ (SEC-08, section 5): the answer to a friend's question about a member: yes when its
     * subject is of a group we hold and a key of ours in it, now or before. Called with
     * coreLoopLock held.
     */
    void answerMemberQuestion(uint32_t friendId, const ToxPk& friendPk, const QByteArray& subject);

    QString getFriendRequestErrorMessage(const ToxId& friendId, const QString& message) const;
    static void registerCallbacks(Tox* tox);

private slots:
    void process();
    void onStarted();
    /**
     * KHANDAQ (28.11.2026, liveness rule 13): Qt tells of a configuration that changed: another
     * network starts the passes over, any other change asks a pass as they are.
     */
    void onNetworkConfigurationChanged();
    /** Qt tells that the system went online or offline: online, as another network. */
    void onOnlineStateChanged(bool online);

private:
    struct ToxDeleter
    {
        void operator()(Tox* tox_)
        {
            tox_kill(tox_);
        }
    };
    using ToxPtr = std::unique_ptr<Tox, ToxDeleter>;
    ToxPtr tox;

    std::unique_ptr<CoreFile> file;
    CoreAV* av = nullptr;
    std::unique_ptr<CoreExt> ext;
    QTimer* toxTimer = nullptr;
    /** KHANDAQ (29.11.2026, C11): the wake starts on it, wakeDelayMs after its first sign. */
    QTimer* wakeTimer = nullptr;
    // recursive, since we might call our own functions
    mutable CompatibleRecursiveMutex coreLoopLock;
    // QA live F11: members that said they are leaving a group. Under coreLoopLock: the toxcore
    // callbacks run in process(), which holds it. Mutable: quitGroupChat() is const.
    mutable Air::GroupLeaveNotices groupLeaveNotices;
    // QA live F11: our leaves that wait for their notice, under coreLoopLock.
    Air::PendingGroupLeaves pendingGroupLeaves;
    // QA live F11: the groups we called tox_group_leave on, which toxcore deletes at the next
    // tox_iterate (iterateTox); with the chat id while the profile keeps it, and an empty one when
    // it does not. Under coreLoopLock.
    QHash<int, QByteArray> exitingGroups;
    // QA live F11: the joins of groups we were leaving, which wait for toxcore to delete the old
    // instance: it refuses to join a chat id it still has. Under coreLoopLock.
    std::vector<std::function<void()>> joinsAfterGroupLeaves;
    // KHANDAQ (0.2.57): the toxcore numbers of our msgV3 receipts (sendHighLevelAck) whose own
    // toxcore receipt is yet to come, by friend. None is a message of ours, so their receipts stop
    // in onReadReceiptCallback and never reach the message dispatcher. Dropped when the friend goes
    // offline or is removed, as toxcore drops the receipts it waits for then. Under coreLoopLock.
    QHash<uint32_t, QSet<uint32_t>> highLevelAcks;
    // KHANDAQ (29.11.2026): the friends whose connection our ID went on (DESIGN-contact-ids.md §1).
    // Under coreLoopLock.
    Air::ConnectionStarts ownIdConnections;
    // KHANDAQ (29.11.2026, inbox #70): when our key in a group last went to a contact (packet 162,
    // DESIGN-group-invite-members.md §2), and when we last invited a contact to a group, for the
    // notice of why 02. Under coreLoopLock.
    Air::ContactGroupTimes groupKeysSent{Air::groupKeyRepeatMs};
    /** KHANDAQ (SEC-08, section 5): at most 30 answers to one friend in a minute. */
    Air::MemberProof::AnswerGate memberProofAnswers;
    Air::ContactGroupTimes invitesSent{Air::groupKeyNoticeMs};
    // 0.2.56: the chat ids of the groups joined by their ID that did not sync yet: toxcore saves
    // a group only once it has its shared state (gc_group_is_valid), so the profile keeps them
    // until then. Under coreLoopLock.
    QList<QByteArray> unsyncedGroupJoins;
    // KHANDAQ (parity GRP-05): the passwords those were joined with, until they sync or are left.
    // KHANDAQ (GRP-10, 12.12.2026): with the steps of the invitations of each group, whose `held`
    // is that password (docs/GROUP-SETTINGS.md section 2, rule 6, and section 4, rules 8 and 9).
    // Under coreLoopLock. Never logged.
    QHash<QByteArray, Air::GroupInvitation> groupInvitations;
    // KHANDAQ (parity GRP-05): the groups whose members do not let us in. Under coreLoopLock.
    Air::GroupJoinRefusals groupJoinRefusals;
    // KHANDAQ (beta feedback 2026-11-22): the groups with a name of our own, which the profile
    // keeps (groupSelfNamesChanged). Under coreLoopLock.
    Air::GroupSelfNames groupSelfNames;
    // 0.2.56: a file we send into a group whose chunks have yet to go (Air::GroupFileQueue).
    struct OutgoingGroupFile
    {
        int group = -1;
        // The group's chat id when the file was chosen: a group we leave meanwhile can give its
        // number to another one.
        QByteArray chatId;
        QString fileName;
        QString localPath;
        qint64 size = 0;
        // Open from its BEGIN to its last chunk.
        std::shared_ptr<QFile> file;
        // When its progress was last told (monotonicMs).
        qint64 toldMs = 0;
        // Whether it was last told to wait for a member of its group (groupFileSendWaiting).
        bool waiting = false;
        // 0.2.57: when its last chunk went (monotonicMs), once it is in sentGroupFiles.
        qint64 doneMs = 0;
        // KHANDAQ (28.11.2026): the reply it goes as, after each of its BEGINs; empty for none.
        QString replyHeader;
        // KHANDAQ (29.11.2026): the whole of a file of one packet that waits for a member of its
        // group (sendGroupFile); empty for a file that goes in chunks, read from localPath.
        QByteArray data;
        // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the version its
        // packets go as; for v2, the hash of the whole file (empty while it is read, off the
        // node's thread), the notice for old members and its hash, and whether the notice is
        // still to go, right after its first BEGIN.
        quint8 version = 1;
        QByteArray fileSha256;
        QString noticeText;
        QByteArray noticeHash;
        bool noticeDue = false;
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when its row says it was sent, in ms;
        // every packet that starts it says so (created), a resend's and one after a restart too.
        qint64 sentMs = 0;
    };
    // 0.2.56: the files we send into groups, by file id; their order and their pace. Under
    // coreLoopLock: sendGroupFileFromPath adds them, process() sends their packets.
    QHash<QByteArray, OutgoingGroupFile> outgoingGroupFiles;
    // KHANDAQ (task 15): what process() last saw for movingGroupFiles(): a packet of a file of ours
    // that may go, or chunks of one that comes still landing.
    std::atomic<bool> groupFilesMoving{false};
    bool receivingGroupFiles() const;
    Air::GroupFileQueue groupFileQueue;
    Air::UploadPace groupFilePace;
    // 0.2.57: and the packets to members that toxcore reaches only through a relay, a packet's
    // bytes once whatever members it goes to (groupFileRelayed).
    Air::UploadPace groupFileRelayPace{Air::UploadPace::relayedBytesPerSecond};
    // 0.2.57: the files whose chunks all went, kept a while for the members that ask for chunks
    // they missed (answerGroupFileRequest), by file id. Under coreLoopLock.
    QHash<QByteArray, OutgoingGroupFile> sentGroupFiles;
    // 0.2.57: chunks of our files that members asked for again, to send to them alone, at the
    // pace of the others. Under coreLoopLock.
    struct GroupFileResend
    {
        QByteArray fileId;
        // The member, by its key in the group: its number changes when it joins again.
        ToxPk member;
        int group = -1;
        QByteArray chatId;
        QString fileName;
        QString localPath;
        qint64 size = 0;
        std::shared_ptr<QFile> file;
        // What goes: the BEGIN first, for a member that holds nothing of the file any more, then
        // the chunks it asked for (Air::ResendBudget::answer).
        Air::Resend plan;
        // When it may go again after toxcore refused it (monotonicMs), and since when it does.
        qint64 dueMs = 0;
        qint64 refusedSinceMs = -1;
        // KHANDAQ (28.11.2026): the reply the file went as, after its BEGIN to the member.
        QString replyHeader;
        // KHANDAQ (task 14, desktop part 2): the version of the file, and the hashes of a v2 BEGIN.
        quint8 version = 1;
        QByteArray fileSha256;
        QByteArray noticeHash;
        // KHANDAQ (GRP-24): when the row of the file says it was sent, which its BEGIN says.
        qint64 sentMs = 0;
    };
    QList<GroupFileResend> groupFileResends;
    Air::ResendBudget groupFileResendBudget;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the packets that start a file of ours, as
    // they go to toxcore, each with created, when the row of the file says it was sent: the 0x11
    // of a file of one packet (sendGroupFilePacket), its BEGIN (sendGroupFileBegin) and a BEGIN
    // to a member that asked (sendGroupFileResend).
    static QByteArray groupFileSingleOf(const OutgoingGroupFile& send, const QByteArray& fileId);
    static QByteArray groupFileBeginOf(const OutgoingGroupFile& send, const QByteArray& fileId);
    static QByteArray groupFileBeginOf(const GroupFileResend& resend);
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): whether files over 200
    // MiB go, as v2 (Air::LargeFiles::groupV2Send; the tests turn it on for their own core), the
    // words of their notice and what went of it (setGroupFileNotices). Under coreLoopLock.
    bool groupV2SendOn = Air::LargeFiles::groupV2Send;
    std::function<QString(const QString&, qint64)> groupFileNoticeWords;
    std::function<bool(const QByteArray&)> groupFileNoticeSentBefore;
    // The reads of our v2 files for their hash, on the threads of the files of the user; stopped
    // and waited for as the core goes. The requests that wait for the hash of a file of ours from
    // the history (restoreSentGroupFile). Under coreLoopLock.
    std::shared_ptr<std::atomic_bool> groupFileHashStop = std::make_shared<std::atomic_bool>(false);
    QVector<QFuture<void>> groupFileHashJobs;
    /**
     * KHANDAQ (task 24, D1): the files of v1 of each group waiting for the tail of a photo or a
     * video before them, in the order they were chosen; each joins the queue in that order once it
     * and every one before it is ready (flushGroupFileTails), so an album keeps its order.
     */
    struct TailWait
    {
        QByteArray fileId;
        qint64 size = 0;
        bool ready = false;
    };
    QHash<int, QList<TailWait>> groupFileTails;
    QHash<QByteArray, QList<Air::SentFileLookups::Request>> groupFileHashRequests;
    // 0.2.57: when the files that come were last looked at (checkGroupFileArrivals).
    qint64 groupFileArrivalsCheckedMs = 0;
    // KHANDAQ (inbox #106, task 14): the choice of Download attachments (setGroupFileRule), the
    // default of a new installation until the window says it. Under coreLoopLock.
    Air::AttachmentMode groupFileMode = Air::AttachmentMode::Small;
    qint64 groupFileLimitBytes = Air::smallAttachmentDefault;
    // KHANDAQ (GRP-09): setHiddenGroupMembers, by key in upper case. Under coreLoopLock.
    QSet<QString> hiddenGroupMembers;
    // 0.2.57: whether the last packet of the pace was a resend, so that the two take turns.
    bool groupFileResendWent = false;
    // 0.2.60: the requests for files we do not hold, while the history says whether they are ours
    // (sentGroupFileWanted). Under coreLoopLock.
    Air::SentFileLookups sentGroupFileLookups;
    // KHANDAQ (inbox #106): the files of ours the person cancelled in this session
    // (cancelGroupFileSend), whose requests nobody answers. Under coreLoopLock.
    QSet<QByteArray> cancelledGroupFileSends;
    // KHANDAQ (0.2.63): the texts of groups seen in this session, live or relayed from a history,
    // what the relayed ones of each group took of their budget, and when the history of a group was
    // last asked of each member. Under coreLoopLock.
    Air::SyncedTextLedger syncedGroupTexts;
    Air::SyncedTextBudget syncedGroupBudget;
    // KHANDAQ (29.11.2026, P0): the private messages members sent us (notePrivateGroupText). Under
    // coreLoopLock.
    Air::PrivateTextLedger privateGroupTexts;
    /** KHANDAQ (task 31): setGroupFileEnd. Under coreLoopLock. */
    GroupFileEnd groupFileEnd;
    // KHANDAQ (inbox #74): the keys we had in each group (noteGroupSelfKey). Under coreLoopLock.
    Air::OwnGroupKeys ownGroupKeys;
    Air::HistoryRequestPace groupHistoryRequests;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the serve open in each group, by its chat id: its server,
     * its session, the start of its window and what it kept so far. KHANDAQ (05.12.2026): opened
     * here when its answer comes (takeNewMemberHistoryPacket), mirrored and closed by the service
     * (openHistorySession, closeHistorySession). Under coreLoopLock.
     */
    Air::NewMemberHistory::ServeSessions historySessions;
    // KHANDAQ (26.11.2026): when the offer of each member to contacts was last taken, by the chat
    // id of the group and the member's key. Under coreLoopLock.
    Air::ContactOfferGate groupContactOffers;

    std::unique_ptr<QThread> coreThread;
    const IBootstrapListGenerator& bootstrapListGenerator;
    const ICoreSettings& settings;
    bool isConnected = false;
    int lastSelfConnection = -1;
    /**
     * KHANDAQ (UX-1, 03.12.2026): our own node and the members each group confirms after it comes
     * back, by group number, for the files of ours that go into it (groupFileMembers); and when it
     * came back last (monotonicMs).
     */
    mutable QHash<int, Air::NodeReturn> groupFileReturns;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    int shotPaceMembers = 0;
    bool shotPaceRelayed = false;
#endif
    qint64 selfBackMs = 0;
    /** When the relays were last counted, and how many there were (-1 before the first count). */
    QElapsedTimer relaysCounted;
    int lastRelays = -1;
    /** Of those, the relays the groups use (NetworkDiagnostics::groupRelayCount). */
    int lastGroupRelays = 0;
    /** Since the bootstrap nodes were last asked, or since the node went offline; invalid before. */
    QElapsedTimer bootstrapClock;
    /**
     * KHANDAQ (28.11.2026): while our node stays offline, the next pass comes this long after
     * bootstrapClock started: 15 s give or take 30 % (BootstrapPlanner::nextPassMs), drawn anew for
     * every pass. The start, a change of network and Connect again ask at once; a node that drops
     * off waits first, while toxcore tries the nodes it knows.
     */
    qint64 nextBootstrapMs = BootstrapPlanner::offlinePassMs;
    BootstrapPlanner bootstrapPlanner;
    /** KHANDAQ (30.11.2026, C2): toxcore's calls, unless a test set others (setRelayStalls). */
    RelayStalls relayStalls{tox_khandaq_drop_stalled_tcp_relays,
                            tox_khandaq_forget_tcp_relay_stalls};
    /** toxcore runs with IPv6: the profile asks for it and the port could be bound with it. */
    bool toxIpv6 = true;
    /** KHANDAQ (28.11.2026, C10): toxcore runs with UDP, and the proxy it goes through. */
    bool toxUdp = true;
    QString toxProxy = QStringLiteral("none");
    /** KHANDAQ (NET-02): networkHeldFor. */
    ToxOptions::ProxyFault networkHeld = ToxOptions::ProxyFault::None;
    /** The node list of the last pass, with its names resolved: the tiers of the relays. */
    QList<DhtServer> passNodes;
    /** Wall clock: since when our node is online, or offline; -1 before the first look. */
    qint64 selfLinkSinceMs = -1;
    /**
     * KHANDAQ (28.11.2026, C5): a network that lets nothing through; the wakes of the computer,
     * with the monotonic time of the first sign of the last one (C11), -1 before.
     */
    RestrictedNetworkMode restrictedMode;
    WakeWatch wakeWatch;
    qint64 wakeSignMs = -1;
    /** When the system's network was last looked at, every few seconds while offline. */
    QElapsedTimer systemNetworkChecked;
    /** Which network the system is on, by the routes toward the node list. */
    NetworkLook networkLook;
    bool systemNetwork = true;
    /**
     * KHANDAQ (28.11.2026, rule 7): the system has IPv6 and no route to IPv4, as an IPv6-only
     * network with NAT64.
     */
    bool systemIpv6Only = false;
    /** The names of a user's node list, looked up off this thread. */
    BootstrapHosts bootstrapHosts{
        [this](const QString& name, int round) { lookUpHost(name, round); }};
    class QNetworkConfigurationManager* networkManager = nullptr;
    /**
     * Monotonic: when a change of the configuration asked a pass, when another network did, and
     * when Connect again did; -1 before. Each kind runs one pass at a time of its own, and a wake
     * gives way to another network that asked one since its first sign.
     */
    qint64 lastPlainPassMs = -1;
    qint64 lastChangePassMs = -1;
    qint64 lastManualPassMs = -1;
    int groupMaintenanceTick = 0;
};
