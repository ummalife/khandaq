// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTChatBadgeRules.h"
#import "OCTLargeFileRules.h"
#import "OCTSubmanagerGroupsImpl.h"
#import "OCTSpaceFiles.h"
#import "OCTTox.h"
#import "OCTTox+Private.h"
#import "OCTLogging.h"
#import "OCTRealmManager.h"
#import "OCTChat.h"
#import "OCTGroupPeer.h"
#import "OCTGroupMember.h"
#import "OCTFriend.h"
#import "OCTMessageAbstract.h"
#import "OCTMessageText.h"
#import "OCTMessageFile.h"
#import "OCTSubmanagerDataSource.h"
#import "OCTSubmanagerChatsImpl.h"
#import "OCTPushPreview.h"
#import "OCTProfileDefaults.h"
#import "OCTPushUrlValidator.h"
#import "OCTFileStorageProtocol.h"
#import "OCTFileTools.h"
#import "OCTNgcGroupFileTransfer.h"
#import "OCTNgcGroupHistSync.h"
#import "OCTNgcHistoryCatchUp.h"
#import "OCTNgcHskAnnounce.h"
#import "OCTNgcHskStore.h"
#import "OCTNgcSignedHistory.h"
#import "OCTNgcGroupLiveAudio.h"
#import "OCTNgcGroupLiveVideo.h"
#import "OCTGroupPendingLeaves.h"
#import "OCTGroupJoinRefusals.h"
#import "OCTGroupPasswordJoin.h"
#import "OCTGroupMessageTombstones.h"
#import "OCTGroupReactions.h"
#import "OCTGroupOwnKeys.h"
#import "OCTGroupOwnSentLedger.h"
#import "OCTGroupContactExchange.h"
#import "OCTGroupContactStore.h"
#import "OCTFriendRequest.h"
#import "OCTSubmanagerFriendsImpl.h"
#import "OCTSettingsStorageObject.h"
#import "OCTFileReplyPacket.h"
#import "OCTAutoDeleteBook.h"
#import "OCTGroupWrittenTime.h"
#import "OCTGroupLiveSignature.h"
#import "OCTGroupWholeMap.h"
#import "OCTGroupWholeReceive.h"
#import "OCTGroupWholeRelayed.h"
#import "OCTGroupFileHolderRequest.h"
#import "OCTGroupFileHolderServe.h"
#import "OCTGroupFileRecord.h"
#import "OCTGroupFileRecordServer.h"
#import "OCTGroupFileSignature.h"
#import "OCTGroupFileSources.h"
#import "OCTNgcHistSig.h"
#import "OCTGroupPhoto.h"
#import "OCTGroupPhotos.h"
#import "OCTGroupHiddenList.h"
#import "OCTGroupHiddenLists.h"
#import "OCTForumTopics.h"
#import "OCTForumTopicListRules.h"
#import "OCTForumTopicRules.h"
#import "OCTGroupModerations.h"
#import "OCTGroupFounderWord.h"
#import "OCTNewMemberHistory.h"
#import "OCTNewMemberHistoryStore.h"
#import "OCTNewMemberHistoryClient.h"
#import "OCTNewMemberHistoryServer.h"
#import "OCTOnlineSeen.h"
#import "OCTOnlineSeenSenders.h"
#import <toxcore/tox.h>
#import <time.h>

#if TARGET_OS_IPHONE
@import MobileCoreServices;
#endif

static NSString *const kOCTDefaultGroupPeerName = @"Khandaq";
static const uint64_t kOCTNgcMaxFileTransferBytes = 200ULL * 1024ULL * 1024ULL;
static const uint8_t kOCTLosslessPktGroupInviteRequest = 184;
static const uint8_t kOCTGroupInviteRequestVersion = 1;
static const NSTimeInterval kOCTGroupFriendFallbackAfterSec = 10.0;
/// KHANDAQ (0.2.69, group message wakes): how long after a mute or a leave our 190/03 sets go out, so that a run of
/// changes sends them once; and how long after a message of ours an away contact is checked again before its wake.
static const NSTimeInterval kOCTGroupWakeBroadcastDelaySec = 5.0;
static const NSTimeInterval kOCTGroupMessageWakeRecheckSec = 3.0;
static const NSTimeInterval kOCTGroupInviteRequestResendSec = 30.0;
static const NSTimeInterval kOCTGroupInviteReplyMinIntervalSec = 60.0;
static const NSTimeInterval kOCTGroupInviteRequestTTLSec = 600.0;
// KHANDAQ (join by ID): after we take an invite to a group, further invites to it are dropped for this
// long. Several friends answer one request, and taking each would leave the half-joined group and start
// the join over. Same length as the reply interval on the inviting side.
static const NSTimeInterval kOCTGroupInviteAcceptQuietSec = 60.0;
static const NSTimeInterval kOCTGroupMaintenanceInviteIntervalSec = 15.0;
static const NSTimeInterval kOCTGroupReconnectSuppressSec = 300.0;
// KHANDAQ (QA live, F11): the leave notice. toxcore sends the same QUIT when a member leaves and when its
// app simply closes (tox_kill sends it for every group, with no part message), so a member that leaves says
// so first, to the whole group and lossless, right before tox_group_leave: the standard NGC header and the
// next free Khandaq id (0x41-0x43 are the edits, deletes and reactions), magic(6) | 0x01 | 0x44, nothing
// after it. The same packet on Android (GroupPeerKeys) and on the desktop (src/model/air/airgroupleave.h).
static const uint8_t kOCTGroupLeaveNotice[8] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x44};
// How long a notice waits for its exit: the QUIT follows at once, a timeout after a lost QUIT within a minute.
static const NSTimeInterval kOCTGroupLeaveNoticeWindowSec = 300.0;
// KHANDAQ (inbox #105, docs/MEMBERS.md "When a gone key is back"): a live text of a key that left or was removed brings
// it back from this many seconds after its mark: a removal leaves a moment in which toxcore still hands over what that
// peer sent.
static const NSTimeInterval kOCTGroupLiveTextAfterMarkSec = 10.0;
// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a second contact offer of a member within this
// many seconds is dropped.
static const NSTimeInterval kOCTGroupContactOfferMinIntervalSec = 60.0;
// KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): at most one packet 162 to a contact about a group
// in this many seconds.
static const NSTimeInterval kOCTGroupInviteMemberMinIntervalSec = 60.0;
// KHANDAQ (QA live, F11): the chat ids of the leaves that wait for their notice's resends (OCTGroupPendingLeaves),
// in the profile's ngc key-value table, so that a leave cut short by a kill or a crash is done at the next start.
static NSString *const kOCTGroupPendingLeavesStoreKey = @"kqpendingleaves";
// KHANDAQ (GRP-10): the steps of an invitation of each group, kept between starts (docs/GROUP-SETTINGS.md section 2,
// rule 6, and section 4, rule 9.6), one row a group: this prefix and its chat id in lower case.
static NSString *const kOCTGroupPasswordJoinStorePrefix = @"kqpwjoin:";
// KHANDAQ (#25): opening a group chat forces an immediate reconnect of a stalled group instead of
// waiting up to 90s for the maintenance tick. Rate-limited so rapid open/close can't hammer.
static const NSTimeInterval kOCTGroupForegroundReconnectMinIntervalSec = 5.0;
// KHANDAQ (group connection): what waits for a group is sent this long after a peer joins, once the
// peer has confirmed us too and the sync response that follows the join has come.
static const NSTimeInterval kOCTGroupPendingFlushAfterJoinSec = 3.0;
// KHANDAQ (UX-1, NET-01): once our own node is back, what waits for a group goes when the count of the group's confirmed
// peers has not grown for this long (-ownNodeLetsGroupGoForChat:), ...
static const NSTimeInterval kOCTGroupResendSettleQuietSec = 3.0;
// ... and this long after our node came back at the most, whoever is still to confirm.
static const NSTimeInterval kOCTGroupResendSettleLimitSec = 15.0;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a member's row of the history drawn is looked
// at again this long after (groupFileRowDrawn:), as Android's GROUP_FILE_AUTO_RETRY_COOLDOWN_MS; a test shortens it.
static const NSUInteger kOCTGroupFileRowDrawnPauseMs = 15000;
// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): Delete of a group leaves it once the STOPs of its files
// went to toxcore, or after this long all the same, so that a busy queue of the files holds no Delete in sight.
static const NSTimeInterval kOCTGroupDeleteStopsWaitSec = 2.0;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the copies of the files of a group cleared or deleted wait this long
// at most for a serve here of one of them to another member to end, as on Android (CLEARED_SERVES_WAIT_MS).
static const NSTimeInterval kOCTGroupClearedServesWaitSec = 3.0;
// KHANDAQ (tester 21.11, 8256/8261; MED-16): the rows of a history cleared or deleted that the members could serve
// again (they serve their last 130 minutes at every join, the sync takes records up to 200 minutes old): those are
// remembered as deleted, and a member's file among them that waits for a tap is told stopped (CLEARED_WINDOW_MS).
static const NSTimeInterval kOCTGroupClearedWindowSec = 210.0 * 60.0;

/**
 * KHANDAQ (group connection): whether a message sent to the group now reaches somebody, for the status
 * -[OCTTox groupConnectionStatusForGroupNumber:error:] gave. toxcore sends a group message to its
 * confirmed peers only, yet refuses one only while the group is disconnected: with nobody confirmed it
 * reports the message sent. That is so while the group is still connecting, and also once it is
 * connected: a group connects on the first sync response, before any peer is confirmed, a new group is
 * connected with its founder alone, and a group whose peers all timed out stays connected. A group can
 * also stay connecting with peers confirmed (it connects on a sync response, which comes for the
 * handshakes it started), and a message sent then does reach them. So it is the peers that decide; the
 * peer count counts this client too. Call on the tox queue.
 */
static BOOL OCTGroupIsReadyToSend(OCTTox *tox, OCTToxGroupNumber groupNumber, int32_t connectionStatus)
{
    return connectionStatus >= 0 && [tox groupPeerCountForGroupNumber:groupNumber error:nil] > 1;
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a send of a group file of ours ended for want of a member: its
/// group had nobody to send to for a few seconds (OCTNgcGroupFileTransfer memberToSendToBlock).
static BOOL OCTGroupFileSendFoundNoMember(NSError *error)
{
    return [error.domain isEqualToString:kOCTNgcGroupFileTransferErrorDomain] &&
           error.code == OCTNgcGroupFileTransferErrorNoMember;
}

NSString *const kOCTSubmanagerGroupsErrorDomain = @"OCTSubmanagerGroupsErrorDomain";

typedef NS_ENUM(NSInteger, OCTSubmanagerGroupsError) {
    OCTSubmanagerGroupsErrorObserverCannotSend = 1,
};

NSNotificationName const kOCTGroupConnectionStatusChangeNotification = @"kOCTGroupConnectionStatusChangeNotification";
NSString *const kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey = @"chatUniqueIdentifier";
NSNotificationName const kOCTGroupPeersUpdatedNotification = @"kOCTGroupPeersUpdatedNotification";
NSString *const kOCTGroupPeersUpdatedChatUniqueIdentifierKey = @"chatUniqueIdentifier";
NSNotificationName const kOCTGroupLiveVideoActivityNotification = @"kOCTGroupLiveVideoActivityNotification";
NSString *const kOCTGroupLiveVideoActivityGroupNumberKey = @"groupNumber";
NSNotificationName const kOCTGroupSelfNameChangedNotification = @"kOCTGroupSelfNameChangedNotification";
NSString *const kOCTGroupSelfNameChangedChatUniqueIdentifierKey = @"chatUniqueIdentifier";
NSString *const kOCTGroupSelfNameChangedNameKey = @"name";
NSNotificationName const kOCTGroupForumTopicsChangedNotification = @"kOCTGroupForumTopicsChangedNotification";
NSString *const kOCTGroupForumTopicsChangedGroupIdKey = @"groupId";

@interface OCTSubmanagerGroupsImpl () <OCTGroupPhotosPlatform, OCTGroupHiddenListsPlatform, OCTGroupFileHolderDevice,
                                       OCTForumTopicsPlatform, OCTGroupModerationsPlatform, OCTGroupFounderWordPlatform>
@property (nonatomic, assign) BOOL networkObserverRegistered;
@property (nonatomic, assign) BOOL pendingGroupsSync;
@property (nonatomic, assign) BOOL groupsSyncInProgress;
@property (nonatomic, assign) BOOL groupBackgroundWorkPaused;
@property (nonatomic, strong) OCTNgcGroupFileTransfer *fileTransfer;
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the answers to the requests to a member that
/// holds a file (02 54) that come to us alone, made with the transfer (this object its device).
@property (nonatomic, strong, nullable) OCTGroupFileHolderServe *holderServe;
/// KHANDAQ (GRP-28, rules 5 and 6): the rows of the history that come by themselves once what keeps them back lets them
/// (OCTGroupFileRowComesByItself): their author or a source of them that joins asks for them then. The chat of each row
/// by the row's id, in this run: read from the profile the first time a chat is asked of (groupFileChatsRead), then as
/// the rows change; main thread.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSString *> *groupFileRowsComingByThemselves;
/// KHANDAQ (GRP-28, rule 5): the chats whose rows that come by themselves were read from the profile in this run.
@property (nonatomic, strong) NSMutableSet<NSString *> *groupFileChatsRead;
/// KHANDAQ (GRP-28, rule 5): the rows of the history whose transfer was given up in this run, one for each file given
/// up: drawn or their author joining, they ask no more by themselves until the app starts again. Main thread.
@property (nonatomic, strong) NSMutableSet<NSString *> *groupFileRowsGivenUp;
/// KHANDAQ (GRP-28, rule 5): when each row drawn was last looked at (groupFileRowDrawn:), by the row's id, in seconds of
/// the system's clock since its start. Main thread.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupFileRowsDrawnAt;
/// KHANDAQ (GRP-28, rule 5): the pause before a row drawn is looked at again, 15 s, as Android's.
@property (nonatomic, assign) NSUInteger groupFileRowDrawnPauseMs;
/// KHANDAQ (PRS-02): 0x72 to members and what each member asked, made when first needed.
@property (nonatomic, strong) OCTOnlineSeenMembers *memberOnlineSeen;
@property (nonatomic, strong) OCTNgcGroupLiveAudio *liveAudio;
@property (nonatomic, strong) OCTNgcGroupLiveVideo *liveVideo;
@property (nonatomic, strong) OCTNgcGroupHistSync *histSync;
@property (nonatomic, strong) OCTNgcHskAnnounce *hskAnnounce;
@property (nonatomic, strong) OCTNgcSignedHistory *signedHistory;
// KHANDAQ (inbox #137): the history for new members (docs/DESIGN-history-new-members.md): what the profile keeps of it,
// the new member's side and the server. Made with the history sync.
@property (nonatomic, strong) OCTNewMemberHistoryStore *memberHistoryStore;
@property (nonatomic, strong) OCTNewMemberHistoryClient *memberHistoryClient;
@property (nonatomic, strong) OCTNewMemberHistoryServer *memberHistoryServer;
// KHANDAQ (tester 21.11, 8256/8261): what was deleted here, so that history sync and resends do not bring it back.
@property (nonatomic, strong) OCTGroupMessageTombstones *messageTombstones;
// KHANDAQ (inbox #74): the keys this profile has had in each group, and the ledger of the texts it sent there, to know
// our own old texts when the members hand them back after a leave and a rejoin. Made when first asked for.
@property (nonatomic, strong) OCTGroupOwnKeys *ownKeys;
@property (nonatomic, strong) OCTGroupOwnSentLedger *ownSentLedger;
// KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the packets 02 69 that came before their texts. Made when
// first asked for (-groupWrittenTimes).
@property (nonatomic, strong) OCTGroupWrittenTime *writtenTimes;
// KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11): the authors' signatures (02 51) that wait for their
// texts, and the ones kept that wait to be written. Made when first asked for (-groupLiveSignatures). Main thread.
@property (nonatomic, strong) OCTGroupLiveSignature *liveSignatures;
// Each write of the kept signatures scheduled bumps it, so only the latest one runs. Main thread.
@property (nonatomic, assign) NSUInteger liveSignatureWriteGeneration;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 3): the offers of members' files that wait for
// their 02 52, with the ones that verified. Made with the first offer (-noteGroupFileOffer:...). Main thread.
@property (nonatomic, strong) OCTGroupFileOffers *groupFileOffers;
// KHANDAQ (GRP-28, rule 2): the hash of each file of ours, by its id in lower case, as its row keeps it or as the queue
// that sent it read it: a file is read for it once. Guarded by the dictionary.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSData *> *ownFileHashes;
// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md): the photos of the groups: their asks, answers, joins and our changes. Made when
// first asked for (-groupPhotos).
@property (nonatomic, strong) OCTGroupPhotos *groupPhotos;
// KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): the hidden member lists of the groups: their states, joins and our
// changes. Made when first asked for (-groupHiddenLists).
@property (nonatomic, strong) OCTGroupHiddenLists *groupHiddenLists;
// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5): the topics of the groups as their events come. Made when first
// asked for (-forumTopics). Main thread.
@property (nonatomic, strong) OCTForumTopics *forumTopics;
// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): the moderation of the groups: their entries, the states, asks and answers,
// the bans at a join, our actions and our own removal or ban. Made when first asked for (-groupModerations).
@property (nonatomic, strong) OCTGroupModerations *groupModerations;
// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on this device, an admin's: the word that
// stands, waits or is asked about, and the changes of role asked of the founder. Made when first asked for
// (-groupFounderWord); a new session is a new submanager, whose word holds nothing. Main thread.
@property (nonatomic, strong) OCTGroupFounderWord *groupFounderWord;
// KHANDAQ (inbox #74): the ledger takes in the texts of ours this device keeps once per profile; asked once per run.
@property (nonatomic, assign) BOOL ownSentBackfillStarted;
// KHANDAQ (task 14, part 2): the messages of the files of members a tap asked for that came to nothing in this run
// (groupFileWasNotSentAgain:). Main thread.
@property (nonatomic, strong) NSMutableSet<NSString *> *groupFilesNotSentAgain;
// KHANDAQ (parity GRP-05, docs/GROUP-SETTINGS.md section 4): the groups whose members refused us, told once and asked
// again in their time (-retryRefusedGroups). Made in -init. Thread-safe.
@property (nonatomic, strong, readonly) OCTGroupJoinRefusals *groupJoinRefusals;
// The retry of the refused groups that waits; a later one replaces it. Main thread.
@property (nonatomic, assign) NSUInteger refusedGroupsRetryGeneration;
// KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 8 and 9): the steps of an invitation of each group, by chat
// id in lower case, read from the profile at first use. Main thread.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTGroupPasswordJoin *> *groupPasswordJoins;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *pendingFriendAssistedJoins;
// KHANDAQ (join by ID): chat id (lowercase) -> when we last took an invite to it (ms).
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupInviteAcceptedMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupAloneSinceMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupConnectStartedMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastInviteRequestMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *lastInviteReplyMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupLastInviteRequestMs;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupPeerReconnectSuppressUntil;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupLastForegroundReconnectMs;
// KHANDAQ (#15): recent incoming group-message keys (group:peer:text -> last-seen timestamp) used to
// drop sender-retry re-deliveries. In-memory so it does not depend on cross-thread Realm reads.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *recentGroupMessageSeenAt;
@property (nonatomic) dispatch_source_t groupsMaintenanceTimer;
// KHANDAQ: pubkeys we've already announced as "joined" (group:pubkey), so a peer that merely
// reconnects / re-appears on our own reconnect doesn't spam another "X joined" notice every time.
@property (nonatomic, strong) NSMutableSet<NSString *> *groupAnnouncedJoinPubkeys;
/// KHANDAQ (task 19A, PWR-02): when a join last had the peers of each group (by chat key) read (system uptime), and the
/// groups whose joins asked for a read that waits for the end of their window (-refreshPeersSoonForChat:). A read asked
/// for by anything else is made at once and opens no window.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupPeerRefreshTimes;
@property (nonatomic, strong) NSMutableSet<NSString *> *pendingGroupPeerRefreshes;
// KHANDAQ (QA live, F11): the members that said they are leaving (chat:peerId -> @{at, pubkey}), until the
// exit that follows reads it. Keyed by peer id: toxcore has dropped the peer, and its key, by its exit.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSDictionary *> *groupLeaveNotices;
// KHANDAQ (inbox #50): the key each peer id was listed with (chat:peerId -> key), for the exit, which comes once toxcore
// has dropped the peer and its key. An id taken by another member since is listed with that one's key.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSString *> *groupListedPeerKeys;
// KHANDAQ (inbox #50, 29.11.2026): the members we removed (chat:key), out of the members until their key joins the group
// again: toxcore calls back no exit for them (gc_kick_peer) and lists them until its next iteration. KHANDAQ (inbox
// #105): each with the time of its mark, after which a live text of the key brings it back too.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupRemovedPeerKeys;
// KHANDAQ (QA live, F11): the leaves whose tox_group_leave waits for the notice's resends (-leaveGroupWithNumber:).
@property (nonatomic, strong, readonly) OCTGroupPendingLeaves *pendingGroupLeaves;
// KHANDAQ (QA live, F11): group numbers just left for a pending leave, until the main queue has run what toxcore
// reported of them before it deleted them. Counted: a number can be left twice in that time.
@property (nonatomic, strong, readonly) NSCountedSet<NSNumber *> *pendingGroupLeaveDrains;
// KHANDAQ (QA live, F11): each schedule of the due check bumps it, so only the latest one runs. Main queue.
@property (nonatomic, assign) NSUInteger pendingGroupLeaveCheckGeneration;
/// KHANDAQ (0.2.64): the latest scheduled broadcast of our group presence; an earlier one that fires late
/// sees a newer number and stands down.
@property (nonatomic, assign) NSUInteger groupPresenceBroadcastGeneration;
/// KHANDAQ (0.2.69, group message wakes): the same for the 190/03 sets after a mute or a leave. Main queue.
@property (nonatomic, assign) NSUInteger groupWakeBroadcastGeneration;
/// KHANDAQ (0.2.69, group message wakes): the event keys of the files of ours whose first offer to the group has gone
/// out and woken the away contacts: a file whose sending starts again offers itself again. Main queue.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *groupFileWakesSent;
/// KHANDAQ (28.11.2026): the replies (0x45) that came before the row of their file, by the sender's key and the file's
/// msg_id. Main queue.
@property (nonatomic, strong, readonly) OCTFileReplyWaitingStore *groupFileRepliesWaiting;
// KHANDAQ (review 0.2.56): the transfer ids of the queued group files a flush is sending now, so that the
// flushes that come meanwhile (peer joins, connection changes, maintenance) do not send them again. Main queue.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *groupFileSendsInFlight;
// KHANDAQ (wave 1, 30.11.2026): the unique identifiers of our waiting texts that no flush sends until they are let go:
// the caption of several files, held for the offer of its file (-addHeldGroupCaptionWithParts:toChat:). In memory only.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *heldGroupMessageIds;
// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the unique identifiers of the chats of the groups whose
// Delete stopped their files and waits for their STOPs to go before it leaves (-deleteGroupInChat:). Main queue.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *groupChatsBeingDeleted;
// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): and of those whose Leave stopped their files and waits
// for their STOPs so (-leaveGroupKeepingHistoryStoppingFilesInChat:error:). Main queue.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *groupChatsBeingLeft;
// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the time in ms of the row of the file of ours handed over last in
// each group, by the unique identifier of its chat: the caption held after it is dated after it. In memory only.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, NSNumber *> *ownGroupFileMs;
// KHANDAQ (0.2.57): the chat ids (lowercase) of the groups joined here whose save waits for their first member
// (-markGroupJoinedForFirstSaveWithChatIdHex:).
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *groupsAwaitingFirstSave;
// KHANDAQ (26.11.2026): when each member last offered to become a contact, by "<chat id>|<member key>" in lower case.
// Main queue.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, NSNumber *> *groupContactOffersSeenAt;
/// KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): "CONTACT|group|member" asked in the connection of
/// their contact now; a contact's go when they go offline.
@property (nonatomic, strong, readonly) NSMutableSet<NSString *> *memberQuestionsAsked;
/// KHANDAQ (SEC-08, section 5): at most 30 answers to one contact in a minute.
@property (nonatomic, strong, readonly) OCTGroupMemberProofAnswerGate *memberProofAnswers;
// KHANDAQ (29.11.2026, inbox #70): when a packet 162 last went to a contact about a group, by "<contact key>|<chat id>" in
// lower case (seconds since 1970). Only a packet toxcore took counts: one it refused is not retried, and the next
// invitation asks again. Tox queue.
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, NSNumber *> *groupInviteMemberSentAt;
// KHANDAQ (#48 packet copies): the time our newest reaction on each message of a group went with, by "<chat>:<anchor>",
// and those keys, the message reacted on last at the end (-nextGroupReactionTimeForMessageKey:now:).
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *groupReactionsSentAt;
@property (nonatomic, strong) NSMutableArray<NSString *> *groupReactionsSentOrder;
// KHANDAQ (UX-1, NET-01): when our own node last came online (kOCTSelfConnectionBecameOnlineNotification); nil until it
// first does here. Of each group since then, by its chat's identifier: the count of its confirmed peers seen last, when
// that count last grew, and whether what waits for it went already (-ownNodeLetsGroupGoForChat:).
@property (nonatomic, strong, nullable) NSDate *ownNodeOnlineSince;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSArray<NSNumber *> *> *groupResendSettles;
// The groups whose look again is scheduled while their peers confirm.
@property (nonatomic, strong) NSMutableSet<NSString *> *groupResendSettleChecks;
// kOCTGroupResendSettleQuietSec and kOCTGroupResendSettleLimitSec; a test shortens them.
@property (nonatomic, assign) NSTimeInterval groupResendSettleQuiet;
@property (nonatomic, assign) NSTimeInterval groupResendSettleLimit;
#if TARGET_OS_IPHONE
// KHANDAQ (QA live, F11): held while a leave is pending, so that the app is not suspended before it is done.
@property (nonatomic, assign) UIBackgroundTaskIdentifier pendingGroupLeaveBackgroundTask;
#endif
// KHANDAQ: stable pubkey-based group peer name resolver (declared so the receive callbacks above can
// call it before its definition further down).
- (nullable NSString *)groupPeerNameByPubkeyForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                    peerId:(uint32_t)peerId
                                                      chat:(OCTChat *)chat;
// KHANDAQ (names, docs/NAMES.md §9): the members list's name of a key, for the rows the history sync brings.
- (nullable NSString *)groupRosterPeerNameForChat:(OCTChat *)chat pubkeyHex:(NSString *)pubkeyHex;
// KHANDAQ (audit, round 5): stable author key frozen on an incoming group TEXT row (same reason as
// above — the receive callback calls it before its definition further down).
- (nullable NSString *)groupTextSenderPubkeyToFreeze:(nullable NSString *)senderPublicKeyHex
                                         groupNumber:(OCTToxGroupNumber)groupNumber
                                              peerId:(uint32_t)peerId
                                                chat:(OCTChat *)chat;
@end

NSNotificationName const kOCTGroupWholeNoticeNotification = @"kOCTGroupWholeNoticeNotification";
NSString *const kOCTGroupWholeNoticeRowsKey = @"rows";
NSString *const kOCTGroupWholeNoticeWholeKey = @"whole";

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group (OCTGroupWholeReceive).
@interface OCTSubmanagerGroupsImpl () <OCTGroupWholeReceivePlatform>
/// The maps of wholes that wait and the texts they took, made with the first map that comes (-groupWholeReceive).
/// Main thread.
@property (nonatomic, strong, nullable) OCTGroupWholeReceive *wholeReceive;
@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the history of the wholes (OCTGroupWholeRelayed).
@interface OCTSubmanagerGroupsImpl () <OCTGroupWholeRelayedPlatform>
/// The maps of the history kept, made with the first that comes (-groupWholeRelayed). Main thread.
@property (nonatomic, strong, nullable) OCTGroupWholeRelayed *wholeRelayed;
@end

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): what came of the tries of one message of a text of ours to the
/// group (-tryGroupParts:...).
@interface OCTGroupPartsTry : NSObject
/// The ids toxcore gave the parts it took, in their order.
@property (nonatomic, strong) NSMutableArray<NSNumber *> *ids;
/// Whether the part after them waits for the group, nobody being able to get it now. NO when toxcore refused it.
@property (nonatomic, assign) BOOL waits;
/// Why toxcore took that part not.
@property (nonatomic, strong, nullable) NSError *error;
/// The group's number, as the tries left it.
@property (nonatomic, assign) OCTToxGroupNumber groupNumber;
/// Our key in the group and its chat id as toxcore took the first part, for the ledger of what we sent.
@property (nonatomic, copy, nullable) NSString *selfKeyHex;
@property (nonatomic, copy, nullable) NSString *chatIdHex;
@end

@implementation OCTGroupPartsTry
@end

/// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the ms from a message of a text of ours to the next in their rows, the
/// most parts a map names; the part k of a message is dated k ms after it.
static const int64_t kOCTGroupWholeMessageMs = 16;

/// The bytes toxcore takes for a part of a text.
static NSUInteger OCTGroupPartBytes(NSString *part)
{
    return [part lengthOfBytesUsingEncoding:NSUTF8StringEncoding];
}

/// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the date of a row in whole ms, as the rows of a text of ours are dated.
static int64_t OCTGroupRowMs(NSTimeInterval dateInterval)
{
    return (int64_t)llround(dateInterval * 1000.0);
}

/// KHANDAQ (task 50, MSG-44, GRP-16): the text the parts of a message of ours make, put together as the app puts them
/// (textOfGroupParts, `join`) or, without its way, one after the other.
static NSString *OCTGroupTextOfParts(NSArray<NSString *> *parts,
                                     NSString *_Nonnull (^_Nullable join)(NSArray<NSString *> *_Nonnull))
{
    NSString *text = join ? join(parts) : nil;
    return text ?: [parts componentsJoinedByString:@""];
}

/// Whether `parts` make `text` put together as the app puts them (OCTGroupTextOfParts), each one message of the group
/// at most, 16 at the most: the parts of the app's cut (partsOfGroupText) a text that waited whole goes as.
static BOOL OCTGroupPartsMakeText(NSArray<NSString *> *_Nullable parts,
                                  NSString *text,
                                  NSString *_Nonnull (^_Nullable join)(NSArray<NSString *> *_Nonnull))
{
    if (parts.count == 0 || parts.count > kOCTGroupWholeMapCountMax) {
        return NO;
    }
    for (NSString *part in parts) {
        const NSUInteger bytes = OCTGroupPartBytes(part);
        if (bytes == 0 || bytes > kOCTToxGroupMaxMessageLength) {
            return NO;
        }
    }
    return [OCTGroupTextOfParts(parts, join) isEqualToString:text];
}

/// A text that waited whole in parts of one message of the group each, every part cut after the last whole character
/// that fits (+[OCTTox utf8LengthOfMessage:fittingLength:]); none for words that are not UTF-8.
static NSArray<NSString *> *OCTGroupPartsByCharacters(NSString *text)
{
    NSMutableArray<NSString *> *parts = [NSMutableArray new];
    NSString *rest = text;
    while (rest.length > 0) {
        NSData *utf8 = [rest dataUsingEncoding:NSUTF8StringEncoding];
        const NSUInteger fitting = [OCTTox utf8LengthOfMessage:rest fittingLength:kOCTToxGroupMaxMessageLength];
        NSString *part = (utf8.length > 0 && fitting > 0)
            ? [[NSString alloc] initWithBytes:utf8.bytes length:fitting encoding:NSUTF8StringEncoding]
            : nil;
        if (part.length == 0 || part.length > rest.length) {
            return @[];
        }
        [parts addObject:part];
        rest = [rest substringFromIndex:part.length];
    }
    return parts;
}

@implementation OCTSubmanagerGroupsImpl
@synthesize dataSource = _dataSource;
@synthesize delegate = _delegate;
@synthesize groupFileComesByItself = _groupFileComesByItself;
@synthesize groupFileWouldComeByItself = _groupFileWouldComeByItself;
@synthesize groupFileNoRoom = _groupFileNoRoom;
@synthesize largeFileNoticeNamed = _largeFileNoticeNamed;
@synthesize largeFileNoticeFate = _largeFileNoticeFate;
@synthesize groupMessageHoldsPace = _groupMessageHoldsPace;
@synthesize largeFileV2Send = _largeFileV2Send;
@synthesize largeFileNoticeText = _largeFileNoticeText;
@synthesize largeFileNoticeWent = _largeFileNoticeWent;
@synthesize largeFileNoticeSent = _largeFileNoticeSent;
@synthesize groupPhotoClean = _groupPhotoClean;
@synthesize partsOfGroupText = _partsOfGroupText;
@synthesize textOfGroupParts = _textOfGroupParts;
@synthesize groupOwnRowsWritten = _groupOwnRowsWritten;
@synthesize groupFileDated = _groupFileDated;

// KHANDAQ (leak): the 90s groupsMaintenanceTimer dispatch source was created + resumed but never
// cancelled — the class had no dealloc, so it leaked on teardown. The event handler captures weakSelf
// (no retain cycle), so a plain dealloc runs; cancel the always-resumed source here (safe to cancel a
// resumed source; never suspended, so no "release of suspended object" crash).
- (void)dealloc
{
    if (_groupsMaintenanceTimer) {
        dispatch_source_cancel(_groupsMaintenanceTimer);
        _groupsMaintenanceTimer = nil;
    }

#if TARGET_OS_IPHONE
    // KHANDAQ (QA live, F11): a manager let go of with a leave still pending gives the background time back (the app
    // leaves the pending groups before it lets go: -leavePendingGroupsNow).
    if (_pendingGroupLeaveBackgroundTask != UIBackgroundTaskInvalid) {
        [[UIApplication sharedApplication] endBackgroundTask:_pendingGroupLeaveBackgroundTask];
    }
#endif
}

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    // KHANDAQ (QA live, F11): made here rather than in -configure, so that the deferred leave works on a submanager
    // that was never configured, as the leave notices do.
    _pendingGroupLeaves = [OCTGroupPendingLeaves new];
    _pendingGroupLeaveDrains = [NSCountedSet set];
    _groupFileSendsInFlight = [NSMutableSet set];
    _heldGroupMessageIds = [NSMutableSet set];
    _groupChatsBeingDeleted = [NSMutableSet set];
    _groupChatsBeingLeft = [NSMutableSet set];
    _ownGroupFileMs = [NSMutableDictionary dictionary];
    _groupsAwaitingFirstSave = [NSMutableSet set];
    _groupFileWakesSent = [NSMutableSet set];
    _groupFileRepliesWaiting = [OCTFileReplyWaitingStore new];
    _groupJoinRefusals = [OCTGroupJoinRefusals new];
    _groupPasswordJoins = [NSMutableDictionary dictionary];
    _groupContactOffersSeenAt = [NSMutableDictionary dictionary];
    _memberQuestionsAsked = [NSMutableSet set];
    _memberProofAnswers = [OCTGroupMemberProofAnswerGate new];
    _groupInviteMemberSentAt = [NSMutableDictionary dictionary];
    _groupResendSettles = [NSMutableDictionary dictionary];
    _groupResendSettleChecks = [NSMutableSet set];
    _groupResendSettleQuiet = kOCTGroupResendSettleQuietSec;
    _groupResendSettleLimit = kOCTGroupResendSettleLimitSec;
    // KHANDAQ (task 19A, PWR-02): here, so the reads of a storm of joins are gathered on a submanager never configured too.
    _groupPeerRefreshTimes = [NSMutableDictionary dictionary];
    _pendingGroupPeerRefreshes = [NSMutableSet set];
    // KHANDAQ (GRP-28): here, as the queues that send read it.
    _ownFileHashes = [NSMutableDictionary dictionary];
    _groupFileRowsComingByThemselves = [NSMutableDictionary dictionary];
    _groupFileChatsRead = [NSMutableSet set];
    _groupFileRowsGivenUp = [NSMutableSet set];
    _groupFileRowsDrawnAt = [NSMutableDictionary dictionary];
    _groupFileRowDrawnPauseMs = kOCTGroupFileRowDrawnPauseMs;
#if TARGET_OS_IPHONE
    _pendingGroupLeaveBackgroundTask = UIBackgroundTaskInvalid;
#endif

    return self;
}

#pragma mark - Tox queue helpers

- (OCTTox *)toxInstance
{
    return [self.dataSource managerGetTox];
}

- (void)performSyncOnToxQueue:(void (^)(OCTTox *tox))block
{
    [[self toxInstance] performSyncBlockOnToxQueue:^{
        block([self toxInstance]);
    }];
}

- (NSString *)normalizedGroupChatIdHexString:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return nil;
    }

    NSCharacterSet *hexSet = [NSCharacterSet characterSetWithCharactersInString:@"0123456789ABCDEFabcdef"];
    NSMutableString *hex = [NSMutableString stringWithCapacity:64];

    for (NSUInteger i = 0; i < chatIdHex.length; i++) {
        unichar c = [chatIdHex characterAtIndex:i];

        if ([hexSet characterIsMember:c]) {
            [hex appendFormat:@"%C", c];
        }
    }

    if (hex.length != 64) {
        return nil;
    }

    return hex.uppercaseString;
}

- (OCTToxGroupNumber)groupNumberInToxForChatIdHex:(NSString *)chatIdHex onTox:(OCTTox *)tox
{
    NSString *normalized = [self normalizedGroupChatIdHexString:chatIdHex];

    if (normalized.length != 64 || ! tox) {
        return kOCTToxGroupNumberFailure;
    }

    for (NSNumber *number in [tox groupNumbers]) {
        OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;

        // KHANDAQ (QA live, F11): a group whose leave is pending is not the group of its chat id any more: the user
        // left it, and a join of the chat id makes a new instance (-leavePendingGroupsBeforeRejoinOfChatIdHex:onTox:).
        if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
            continue;
        }

        NSString *existingChatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

        if (existingChatIdHex.length > 0 &&
            [existingChatIdHex caseInsensitiveCompare:normalized] == NSOrderedSame) {
            return groupNumber;
        }
    }

    return kOCTToxGroupNumberFailure;
}

#pragma mark - OCTSubmanagerProtocol

- (void)configure
{
    if (self.networkObserverRegistered) {
        return;
    }

    // KHANDAQ (task 31): the book of auto-delete takes how the packets and the rows of groups go, before any sweep.
    [self autoDeleteBook];

    self.pendingFriendAssistedJoins = [NSMutableDictionary dictionary];
    self.groupInviteAcceptedMs = [NSMutableDictionary dictionary];
    self.groupAloneSinceMs = [NSMutableDictionary dictionary];
    self.groupConnectStartedMs = [NSMutableDictionary dictionary];
    self.lastInviteRequestMs = [NSMutableDictionary dictionary];
    self.lastInviteReplyMs = [NSMutableDictionary dictionary];
    self.groupLastInviteRequestMs = [NSMutableDictionary dictionary];
    self.groupPeerReconnectSuppressUntil = [NSMutableDictionary dictionary];
    self.groupLastForegroundReconnectMs = [NSMutableDictionary dictionary];
    self.groupAnnouncedJoinPubkeys = [NSMutableSet set];
    self.groupLeaveNotices = [NSMutableDictionary dictionary];

    // KHANDAQ (QA live, F11): before anything lists the groups.
    [self leaveGroupsOfStoredPendingLeaves];

    NSNotificationCenter *center = [self.dataSource managerGetNotificationCenter];

    [center addObserver:self
               selector:@selector(selfConnectionBecameOnline:)
                   name:kOCTSelfConnectionBecameOnlineNotification
                 object:nil];
    [center addObserver:self
               selector:@selector(networkRebootstrapCompleted:)
                   name:kOCTNetworkRebootstrapCompletedNotification
                 object:nil];
    [center addObserver:self
               selector:@selector(friendConnectionStatusChangeNotification:)
                   name:kOCTFriendConnectionStatusChangeNotification
                 object:nil];
    // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.2): a new choice of who sees that we are online, to the groups.
    [center addObserver:self
               selector:@selector(onlineSeenChanged:)
                   name:kOCTOnlineSeenChangedNotification
                 object:nil];
    self.networkObserverRegistered = YES;

    if ([self.dataSource managerIsToxConnected]) {
        [self scheduleGroupsSyncIfNeeded];
    }

    [self setupFileTransferIfNeeded];
    [self setupHistSyncIfNeeded];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the time this device first ran with the
    // condition of rule 7 in a private group, kept at the first start that has it.
    [self privateGroupFileRuleSince];
    [self startGroupsMaintenanceTimer];
}

#pragma mark - Public

- (OCTToxGroupNumber)createPublicGroupWithName:(NSString *)groupName
                                      peerName:(NSString *)peerName
                                         error:(NSError **)error
{
    OCTToxGroupNumber groupNumber = [self performGroupNewWithPrivacyState:OCTToxGroupPrivacyStatePublic
                                                                groupName:groupName
                                                                 peerName:peerName
                                                                    error:error];

    if (groupNumber == kOCTToxGroupNumberFailure) {
        return groupNumber;
    }

    [self finalizeNewGroupWithNumber:groupNumber
                           groupName:groupName
                        privacyState:OCTToxGroupPrivacyStatePublic
                      systemMessageKey:@"group_system_group_created"];
    return groupNumber;
}

- (void)createPublicGroupWithName:(NSString *)groupName
                         peerName:(NSString *)peerName
                       completion:(void (^)(OCTToxGroupNumber, NSError *))completion
{
    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if (completion) {
                    completion(kOCTToxGroupNumberFailure, nil);
                }
            });
            return;
        }

        NSError *error = nil;
        OCTToxGroupNumber groupNumber = [self performGroupNewWithPrivacyState:OCTToxGroupPrivacyStatePublic
                                                                    groupName:groupName
                                                                     peerName:peerName
                                                                        error:&error];

        dispatch_async(dispatch_get_main_queue(), ^{
            if (groupNumber != kOCTToxGroupNumberFailure && ! error) {
                [self finalizeNewGroupWithNumber:groupNumber
                                       groupName:groupName
                                    privacyState:OCTToxGroupPrivacyStatePublic
                                  systemMessageKey:@"group_system_group_created"];
            }

            if (completion) {
                completion(groupNumber, error);
            }
        });
    });
}

- (OCTToxGroupNumber)createPrivateGroupWithName:(NSString *)groupName
                                       peerName:(NSString *)peerName
                                          error:(NSError **)error
{
    OCTToxGroupNumber groupNumber = [self performGroupNewWithPrivacyState:OCTToxGroupPrivacyStatePrivate
                                                                groupName:groupName
                                                                 peerName:peerName
                                                                    error:error];

    if (groupNumber == kOCTToxGroupNumberFailure) {
        return groupNumber;
    }

    [self finalizeNewGroupWithNumber:groupNumber
                           groupName:groupName
                        privacyState:OCTToxGroupPrivacyStatePrivate
                      systemMessageKey:@"group_system_group_created"];
    return groupNumber;
}

- (void)createPrivateGroupWithName:(NSString *)groupName
                          peerName:(NSString *)peerName
                        completion:(void (^)(OCTToxGroupNumber, NSError *))completion
{
    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            dispatch_async(dispatch_get_main_queue(), ^{
                if (completion) {
                    completion(kOCTToxGroupNumberFailure, nil);
                }
            });
            return;
        }

        NSError *error = nil;
        OCTToxGroupNumber groupNumber = [self performGroupNewWithPrivacyState:OCTToxGroupPrivacyStatePrivate
                                                                    groupName:groupName
                                                                     peerName:peerName
                                                                        error:&error];

        dispatch_async(dispatch_get_main_queue(), ^{
            if (groupNumber != kOCTToxGroupNumberFailure && ! error) {
                [self finalizeNewGroupWithNumber:groupNumber
                                       groupName:groupName
                                    privacyState:OCTToxGroupPrivacyStatePrivate
                                  systemMessageKey:@"group_system_group_created"];
            }

            if (completion) {
                completion(groupNumber, error);
            }
        });
    });
}

- (OCTToxGroupNumber)joinGroupWithChatIdHex:(NSString *)chatIdHex
                                   peerName:(NSString *)peerName
                                   password:(NSString *)password
                                      error:(NSError **)error
{
    return [self joinGroupWithChatIdHex:chatIdHex peerName:peerName password:password announceJoin:YES error:error];
}

- (OCTToxGroupNumber)joinGroupWithChatIdHex:(NSString *)chatIdHex
                                   peerName:(NSString *)peerName
                                   password:(NSString *)password
                               announceJoin:(BOOL)announceJoin
                                      error:(NSError **)error
{
    NSString *normalizedChatIdHex = [self normalizedGroupChatIdHexString:chatIdHex];

    if (normalizedChatIdHex.length != 64) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupJoinBadChatId
                                     description:@"Cannot join group"
                                   failureReason:@"Chat ID must be exactly 64 hex characters"];
        }
        return kOCTToxGroupNumberFailure;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): a group kept with the line of a ban is not joined again by
    // its ID or link, before toxcore is asked; Delete of the group lifts it.
    if ([self.groupModerations refusesJoinOfChatId:normalizedChatIdHex]) {
        OCTLogInfo(@"NGC join by ID refused: the group banned us");
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupJoinBanned
                                     description:@"Cannot join group"
                                   failureReason:@"The group banned us"];
        }
        return kOCTToxGroupNumberFailure;
    }

    __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
    __block NSError *localError = nil;
    __block NSArray<OCTGroupPendingLeave *> *rejoinedLeaves = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        // KHANDAQ (QA live, F11): toxcore refuses the join while the instance whose leave is pending exists.
        rejoinedLeaves = [self leavePendingGroupsBeforeRejoinOfChatIdHex:normalizedChatIdHex onTox:tox];

        groupNumber = [tox groupJoinWithChatIdHex:normalizedChatIdHex
                                         peerName:peerName
                                         password:password
                                            error:&localError];

        if (groupNumber != kOCTToxGroupNumberFailure) {
            [self markGroupJoinedForFirstSaveWithChatIdHex:normalizedChatIdHex];
            // KHANDAQ (parity GRP-05): asked for again: a refusal from before is said again.
            [self.groupJoinRefusals forgetChatIdHex:normalizedChatIdHex];
        }
    }];

    if (rejoinedLeaves.count > 0) {
        [self pendingGroupLeavesDidChange];
    }

    if (groupNumber == kOCTToxGroupNumberFailure) {
        if (error) {
            *error = localError;
        }

        return groupNumber;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    __block OCTToxGroupPrivacyState privacyState = OCTToxGroupPrivacyStatePublic;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:nil];
    }];

    // KHANDAQ (inbox #137, rule 8): a group this profile did not hold makes this device a new member.
    const BOOL newMember = [realmManager chatWithGroupChatIdHex:normalizedChatIdHex] == nil;
    OCTChat *chat = [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                            chatIdHex:normalizedChatIdHex
                                                            groupName:nil
                                                         privacyState:privacyState];
    [self memberHistoryJoinedChatIdHex:normalizedChatIdHex newMember:newMember];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 10.2): a group joined here that this device did not hold begins with the
    // default as our own timer.
    if (newMember) {
        [[self autoDeleteBook] beginGroupWithDefaultInChat:chat];
    }
    if (password.length > 0) {
        [realmManager updateGroupPassword:password forChat:chat];
    }

    // KHANDAQ (GRP-10, rule 8): an invitation into the group is taken with the password of this join.
    NSString *keptPassword = [OCTGroupPasswordJoin cleanPassword:password ?: @"" fits:NULL];

    if (keptPassword.length > 0) {
        OCTGroupPasswordJoin *passwordJoin = [self passwordJoinForChatIdHex:normalizedChatIdHex];
        passwordJoin.held = keptPassword;
        [self savePasswordJoinForChatIdHex:normalizedChatIdHex];
    }

    [self bootstrapGroupConnectionForChat:chat groupNumber:groupNumber];
    [self sendGroupInviteRequestToFriendsForChatIdHex:normalizedChatIdHex];

    if (announceJoin) {
        [self addGroupSystemMessageWithFormatKey:@"group_system_you_joined" argument:nil toChat:chat];
    }

    return groupNumber;
}

#pragma mark - GRP-10: an invitation to a group with a password

/// KHANDAQ (GRP-10): the steps of an invitation of the group of `chatIdHex`, read from the profile at first use.
- (OCTGroupPasswordJoin *)passwordJoinForChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString ?: @"";
    OCTGroupPasswordJoin *join = self.groupPasswordJoins[key];

    if (! join) {
        NSString *stored = key.length == 64
            ? [[self.dataSource managerGetRealmManager] ngcValueForKey:[kOCTGroupPasswordJoinStorePrefix stringByAppendingString:key]]
            : nil;
        join = [OCTGroupPasswordJoin fromSerialized:stored];
        self.groupPasswordJoins[key] = join;
    }

    return join;
}

/// Keeps what the steps of the group keep between starts (the password, a join that waits, its line); a row with
/// nothing to keep goes.
- (void)savePasswordJoinForChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length != 64) {
        return;
    }

    OCTGroupPasswordJoin *join = self.groupPasswordJoins[key];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *storeKey = [kOCTGroupPasswordJoinStorePrefix stringByAppendingString:key];

    if (join.held.length > 0 || join.waits || join.line.length > 0 || join.inviter.length > 0) {
        [realmManager setNgcValue:[join serialized] forKey:storeKey];
    }
    else {
        [realmManager removeNgcValueForKey:storeKey];
    }
}

/// The group synced, or was left: nothing of its invitation is kept (section 2, rule 6; 9.6).
- (void)forgetPasswordJoinForChatIdHex:(NSString *)chatIdHex
{
    NSString *key = chatIdHex.lowercaseString;

    if (key.length != 64) {
        return;
    }

    [self.groupPasswordJoins removeObjectForKey:key];
    [[self.dataSource managerGetRealmManager] removeNgcValueForKey:[kOCTGroupPasswordJoinStorePrefix stringByAppendingString:key]];
}

- (BOOL)isPasswordJoinWaitingForChatIdHex:(NSString *)chatIdHex
{
    return chatIdHex.length == 64 && [self passwordJoinForChatIdHex:chatIdHex].waits;
}

- (nullable OCTChat *)joinGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                           inviteData:(NSData *)inviteData
                                            groupName:(nullable NSString *)groupName
                                        typedPassword:(nullable NSString *)typedPassword
                                                error:(NSError **)error
{
    NSString *chatIdHex = [self normalizedGroupChatIdHexString:[self chatIdHexFromInviteData:inviteData]].lowercaseString;

    if (chatIdHex.length != 64) {
        return [self acceptGroupInviteFromFriendNumber:friendNumber
                                            inviteData:inviteData
                                             groupName:groupName
                                              password:nil
                                                 error:error];
    }

    // 9.1 and rule 8: what was typed, else the password kept for the group, else none; past 32 bytes, nothing.
    OCTGroupPasswordJoin *passwordJoin = [self passwordJoinForChatIdHex:chatIdHex];
    NSString *inviterKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    passwordJoin.card = inviterKey.length > 0 ? inviterKey.uppercaseString : passwordJoin.card;
    OCTGroupInvitationStep *step = [passwordJoin joinTyped:typedPassword];

    if ([step.actions containsObject:kOCTGroupInvitationRefuseTooLong]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupInviteAcceptTooLong
                                     description:@"Cannot accept group invite"
                                   failureReason:@"Password is too long"];
        }
        return nil;
    }

    [self savePasswordJoinForChatIdHex:chatIdHex];

    return [self acceptGroupInviteFromFriendNumber:friendNumber
                                        inviteData:inviteData
                                         groupName:groupName
                                          password:step.password.length > 0 ? step.password : nil
                                      announceJoin:YES
                                             error:error];
}

/// KHANDAQ (GRP-10, section 4, rule 6): whether this device has the group's shared state (its name is never empty
/// then), and whether toxcore reports it public (a privacy it cannot read is not public). On the tox queue.
- (void)passwordEntryFactsForChat:(OCTChat *)chat synced:(BOOL *)synced isPublic:(BOOL *)isPublic
{
    __block BOOL hasState = NO;
    __block BOOL open = NO;
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        hasState = [tox groupNameForGroupNumber:groupNumber error:nil].length > 0;
        NSError *privacyError = nil;
        const OCTToxGroupPrivacyState privacy = [tox groupPrivacyStateForGroupNumber:groupNumber error:&privacyError];
        open = privacyError == nil && privacy == OCTToxGroupPrivacyStatePublic;
    }];

    if (synced) {
        *synced = hasState;
    }

    if (isPublic) {
        *isPublic = open || (! hasState && chat.groupPrivacyState == (int32_t)OCTToxGroupPrivacyStatePublic);
    }
}

- (BOOL)groupOffersPasswordEntryForChat:(OCTChat *)chat
{
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    if (chatIdHex.length != 64 || ! [self passwordJoinForChatIdHex:chatIdHex].asks) {
        return NO;
    }

    // Rule 6: a group that never synced loses nothing; one this device is in is joined as a new member; a group by
    // invitation only that synced cannot be joined by its ID, so nothing is offered there.
    BOOL synced = NO;
    BOOL isPublic = NO;
    [self passwordEntryFactsForChat:chat synced:&synced isPublic:&isPublic];

    return ! synced || isPublic;
}

- (BOOL)groupPasswordEntryRejoinsAsNewMemberForChat:(OCTChat *)chat
{
    BOOL synced = NO;
    [self passwordEntryFactsForChat:chat synced:&synced isPublic:NULL];
    return synced;
}

- (BOOL)enterGroupPassword:(NSString *)typedPassword forChat:(OCTChat *)chat error:(NSError **)error
{
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    if (! [self groupOffersPasswordEntryForChat:chat]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupJoinPassword
                                     description:@"Cannot join group"
                                   failureReason:@"Enter password is not offered for this group"];
        }
        return NO;
    }

    // 9.3: with a password, the client leaves the instance it has and joins the group by its ID with it.
    OCTGroupPasswordJoin *passwordJoin = [self passwordJoinForChatIdHex:chatIdHex];
    OCTGroupInvitationStep *step = [passwordJoin enterTyped:typedPassword ?: @""];

    if (! [step.actions containsObject:kOCTGroupInvitationJoinById]) {
        if (error) {
            const BOOL tooLong = [step.actions containsObject:kOCTGroupInvitationRefuseTooLong];
            *error = [OCTTox createErrorWithCode:tooLong ? OCTToxErrorGroupJoinTooLong : OCTToxErrorGroupJoinPassword
                                     description:@"Cannot join group"
                                   failureReason:tooLong ? @"Password is too long" : @"Password is empty"];
        }
        return NO;
    }

    [self savePasswordJoinForChatIdHex:chatIdHex];

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        // toxcore keeps a group it was asked to leave until its next iterate, and refuses a join of it until then.
        [tox groupLeaveWithGroupNumber:groupNumber partMessage:nil error:nil];
        [tox iterateOnce];
    }];

    OCTLogInfo(@"NGC group joined again by its ID with a password typed chatId=%@", chatIdHex);
    const OCTToxGroupNumber joined = [self joinGroupWithChatIdHex:chatIdHex
                                                         peerName:[self defaultGroupPeerName]
                                                         password:step.password
                                                     announceJoin:NO
                                                            error:error];

    return joined != kOCTToxGroupNumberFailure;
}

- (nullable NSString *)groupPasswordJoinInviterKeyForChat:(OCTChat *)chat
{
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    if (chatIdHex.length != 64) {
        return nil;
    }

    OCTGroupPasswordJoin *passwordJoin = [self passwordJoinForChatIdHex:chatIdHex];
    return passwordJoin.waits ? (passwordJoin.line ?: @"") : nil;
}

- (BOOL)leaveGroupWithNumber:(OCTToxGroupNumber)groupNumber
                partMessage:(NSString *)partMessage
                      error:(NSError **)error
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    NSString *chatIdHex = chat.groupChatIdHex;
    NSString *contactChatIdHex = chat ? [self groupContactChatIdHexForChat:chat] : nil;

    if (chat) {
        [self cancelGroupJoinRetryForChat:chat];
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): the founder's word for the group goes with it.
    [self.groupFounderWord groupGoneChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]];

    __block BOOL result = NO;
    __block NSError *localError = nil;
    __block NSString *deferredChatIdHex = nil;
    __block NSString *heldChatIdHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        // KHANDAQ (join by ID): stop asking friends to let us into a group we are leaving, so a late
        // answer cannot join it again, and let a new invite to it ask the user again.
        [self clearPendingFriendAssistedJoinForChatIdHex:chatIdHex];
        [self forgetGroupInviteAcceptedForChatIdHex:chatIdHex];

        // KHANDAQ (QA live, F11): the members hear that we leave before toxcore's QUIT, which is the same one
        // an app sends when it closes. Not on a rejoin of a stuck instance (it leaves through OCTTox directly).
        NSError *noticeError = nil;
        BOOL noticeSent = [tox groupSendCustomPacket:[OCTSubmanagerGroupsImpl groupLeaveNoticePacket]
                                         groupNumber:groupNumber
                                            lossless:YES
                                               error:&noticeError];
        const uint32_t confirmedPeerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
        OCTLogInfo(@"NGC leave notice group=%u sent=%d peers=%u error=%@", groupNumber, noticeSent, confirmedPeerCount, noticeError);

        // KHANDAQ (QA live, F11): toxcore deletes the group, with its connections and its send queue, on the iterate
        // after tox_group_leave, so the notice got a single try, and over a relay it was sometimes lost. A notice that
        // was queued to another member keeps the group until toxcore has resent it: the leave is pending
        // (OCTGroupPendingLeaves), and the group is gone for the app at once all the same. A notice that went to no
        // one (not sent, or no other member confirmed) has nothing to wait for.
        if ([OCTGroupPendingLeaves leaveWaitsForNoticeSent:noticeSent confirmedPeerCount:confirmedPeerCount]) {
            NSString *noticeChatIdHex = [self normalizedGroupChatIdHexString:[tox groupChatIdHexForGroupNumber:groupNumber error:nil]];

            if (noticeChatIdHex.length == 64) {
                deferredChatIdHex = noticeChatIdHex;
                result = YES;
                return;
            }
        }

        // KHANDAQ (NET-02, docs/NETWORK.md after rule 52): the chat id the leave is kept by while the network is held.
        NSString *toxChatIdHex = tox.networkHeld
            ? [self normalizedGroupChatIdHexString:[tox groupChatIdHexForGroupNumber:groupNumber error:nil]]
            : nil;

        result = [tox groupLeaveWithGroupNumber:groupNumber
                                    partMessage:partMessage
                                          error:&localError];

        // KHANDAQ (QA live, F11): toxcore deletes a group it was asked to leave only on its next iterate, and saves it
        // until then (gc_group_is_valid ignores flag_exit): that iterate runs now, so that the save below has it no more.
        if (result) {
            [tox iterateOnce];
        }

        // KHANDAQ (NET-02, docs/NETWORK.md after rule 52): while the network is held that iterate does nothing, and
        // toxcore keeps the group, and saves it, until a start whose network runs.
        if (result && toxChatIdHex.length == 64) {
            heldChatIdHex = toxChatIdHex;
        }
    }];

    if (deferredChatIdHex) {
        [self recordPendingGroupLeaveOfGroupNumber:groupNumber chatIdHex:deferredChatIdHex partMessage:partMessage];
    }
    else if (heldChatIdHex) {
        [self recordHeldGroupLeaveOfGroupNumber:groupNumber chatIdHex:heldChatIdHex];
    }
    else if (result) {
        // KHANDAQ: persist immediately so a left/deleted group does not reappear after a crash or
        // relaunch (toxcore otherwise keeps it in the in-memory save until the next periodic write).
        [self.dataSource managerSaveTox];
    }

    if (result) {
        // KHANDAQ (inbox #137): the setting heard for the group, the join and its attempt go with it; a later join is new.
        [self setupNewMemberHistoryIfNeeded];
        [self.memberHistoryClient leftChatId:deferredChatIdHex ?: chatIdHex];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 21): and the topics the profile holds for it.
        [[self.dataSource managerGetRealmManager] forgetForumTopicsOfGroupId:deferredChatIdHex ?: chatIdHex];
        // And what the session keeps of them: its asks, its waits, the pace of its answers and its topics not written.
        [self.forumTopics forgetChatId:deferredChatIdHex ?: chatIdHex];
        // KHANDAQ (GRP-16 stage 3): the screens of the group read what is held again.
        [self postForumTopicsChangedOfGroupId:deferredChatIdHex ?: chatIdHex];
        // KHANDAQ (0.2.69, group message wakes): a group left wakes us no more; its chat goes right after this.
        [self scheduleGroupWakeBroadcast];
        // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): leaving the group drops the offers that wait in it.
        if (contactChatIdHex != nil) {
            [[self groupContactStore] removeWaitingOffersInGroup:contactChatIdHex];
            // KHANDAQ (SEC-08): and its claims.
            [[self groupContactStore] removeClaimsInGroup:contactChatIdHex];
            // KHANDAQ (GRP-23): and our records of invitations to it, and our offers to a contact there, waiting or
            // gone.
            [[self groupContactStore] forgetInvitationsInGroup:contactChatIdHex];
        }
    }

    if (error) {
        *error = localError;
    }

    return result;
}

- (BOOL)isGroupLeftForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    return chat.isGroup && [[self.dataSource managerGetRealmManager] isGroupLeftForChat:chat];
}

- (BOOL)leaveGroupKeepingHistoryInChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (chat.groupNumber >= 0) {
        // The members this device lists now are the ones it saw last: kept by key (knownMembersForChat:).
        [self refreshPeersForChat:chat];

        if (! [self leaveGroupWithNumber:(OCTToxGroupNumber)chat.groupNumber partMessage:nil error:error]) {
            return NO;
        }
    }

    // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): its history stays, nothing comes and nothing goes, and no
    // join of it starts by itself; toxcore gives its number to the next group.
    [self cancelGroupJoinRetryForChat:chat];
    [realmManager markGroupLeftKeepingHistoryForChat:chat];
    // KHANDAQ (GRP-16, rule 21): the topics the profile holds for it go, a group toxcore no longer has too; the rows of
    // its history stay where they stand.
    [realmManager forgetForumTopicsOfGroupId:chat.groupChatIdHex];
    [self.forumTopics forgetChatId:chat.groupChatIdHex];
    [self postForumTopicsChangedOfGroupId:chat.groupChatIdHex];
    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 30): the chat keeps the group's photo; its asks and waits end here.
    if ([OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
        [self.groupPhotos forgetChatId:chat.groupChatIdHex];
    }
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupConnectionStatusChangeNotification
                                                                  object:nil
                                                                userInfo:@{kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier}];
    return YES;
}

- (BOOL)leaveGroupKeepingHistoryStoppingFilesInChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *chatId = chat.uniqueIdentifier;
    // A second Leave while the first waits for its STOPs, or one while Delete waits for its own, does nothing more.
    if ([self.groupChatsBeingLeft containsObject:chatId] || [self.groupChatsBeingDeleted containsObject:chatId]) {
        return YES;
    }

    const int32_t groupNumber = chat.groupNumber;
    if (groupNumber < 0 || [self stopFilesOfGroupLeftInChat:chat] == 0 || ! self.fileTransfer) {
        return [self leaveGroupForgettingOwnFilesInChat:chat error:error];
    }

    // A leave that waits for its notice refuses every packet to a member alone: the group is left once the STOPs went
    // to toxcore, or after kOCTGroupDeleteStopsWaitSec all the same, as Delete leaves it (-deleteGroupInChat:).
    [self.groupChatsBeingLeft addObject:chatId];
    __weak typeof(self) weakSelf = self;
    [self.fileTransfer afterStopsGoWithin:kOCTGroupDeleteStopsWaitSec run:^(BOOL went) {
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        [self.groupChatsBeingLeft removeObject:chatId];
        if (! went) {
            OCTLogWarn(@"NGC leave group=%d: its STOPs did not go within %.0f s; it leaves all the same", groupNumber,
                       kOCTGroupDeleteStopsWaitSec);
        }
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *left = [realmManager objectWithUniqueIdentifier:chatId class:[OCTChat class]];
        if (! left || left.isInvalidated || left.groupNumber != groupNumber) {
            OCTLogInfo(@"NGC leave group=%d: its chat went, or was left, meanwhile", groupNumber);
            return;
        }
        NSError *leaveError = nil;
        if (! [self leaveGroupForgettingOwnFilesInChat:left error:&leaveError]) {
            OCTLogWarn(@"NGC leave group=%d: toxcore did not leave it: %ld", groupNumber, (long)leaveError.code);
        }
    }];
    return YES;
}

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 4): the person's Leave, once the group's files stopped
/// (-stopFilesOfGroupLeftInChat:). The transfer forgets what it kept of our files of the group, as a restart of the app
/// does: a member that asks for one once the group lets us in again is answered under the number the group has then.
- (BOOL)leaveGroupForgettingOwnFilesInChat:(OCTChat *)chat error:(NSError **)error
{
    if (chat.groupNumber >= 0) {
        [self.fileTransfer forgetOwnFilesOfGroupNumber:(uint32_t)chat.groupNumber];
    }
    return [self leaveGroupKeepingHistoryInChat:chat error:error];
}

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2, docs/LARGE-FILES.md section 5): the files of a group the
/// person leaves keeping its history stop while a member alone can still be told, their rows staying. A member's file
/// that still comes stops whatever its age, and one that waits for a tap when it was sent within
/// kOCTGroupClearedWindowSec, as at Delete; each stops as its Cancel stops it (-stopGroupFileForMessage:error:), its
/// senders told (STOP). A send of ours that has not gone whole is called off as its Cancel calls it off
/// (-cancelGroupFileTransferForMessage:error:): said not sent, with Send again, out of the queue, its place gone. One
/// that went whole stays sent. The serves here to members end, and nothing marks their files. How many files told their
/// senders. Main queue.
- (NSUInteger)stopFilesOfGroupLeftInChat:(OCTChat *)chat
{
    [self setupFileTransferIfNeeded];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *withFile = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile != nil",
                             chat.uniqueIdentifier];
    // Read first: the rows change as their files stop.
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray array];
    for (OCTMessageAbstract *message in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:withFile]) {
        [rows addObject:message];
    }

    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSUInteger stops = 0;
    for (OCTMessageAbstract *message in rows) {
        OCTMessageFile *file = message.messageFile;
        if (file.groupMsgIdHashHex.length == 0) {
            continue;
        }
        if ([message isOutgoing]) {
            if (file.fileType == OCTMessageFileTypeLoading
                && ! [self.fileTransfer ownSendWentWholeForMsgIdHex:file.groupMsgIdHashHex]) {
                [self cancelGroupFileTransferForMessage:message error:nil];
            }
            continue;
        }
        const BOOL comes = file.fileType == OCTMessageFileTypeLoading;
        const BOOL waitsWithinWindow = file.fileType == OCTMessageFileTypeWaitingConfirmation
                                       && message.dateInterval > now - kOCTGroupClearedWindowSec;
        if ((comes || waitsWithinWindow) && [self stopGroupFileForMessage:message error:nil]) {
            stops++;
        }
    }

    [self.fileTransfer endOwnServesInGroupNumber:(uint32_t)chat.groupNumber];
    [self.fileTransfer endTheirServesInGroupNumber:(uint32_t)chat.groupNumber];
    return stops;
}

- (BOOL)sendMessage:(NSString *)message
               type:(OCTToxMessageType)type
        groupNumber:(OCTToxGroupNumber)groupNumber
          messageId:(uint32_t *)messageId
              error:(NSError **)error
{
    __block BOOL sent = NO;
    __block uint32_t localMessageId = 0;
    __block NSError *localError = nil;
    __block NSString *selfKeyHex = nil;
    __block NSString *chatIdHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        sent = [tox groupSendMessage:message
                                type:type
                         groupNumber:groupNumber
                           messageId:&localMessageId
                               error:&localError];

        if (sent) {
            selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
            chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        }
    }];

    // KHANDAQ (inbox #74): a text toxcore took goes into the ledger of what we sent.
    if (sent) {
        [self recordOwnGroupText:message messageId:(OCTToxMessageId)localMessageId selfKeyHex:selfKeyHex chatIdHex:chatIdHex];
    }

    if (messageId) {
        *messageId = localMessageId;
    }

    if (error) {
        *error = localError;
    }

    return sent;
}

- (NSString *)chatIdHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error
{
    return [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:error];
}

- (NSString *)chatIdHexForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupChatIdHex.length > 0) {
        return chat.groupChatIdHex;
    }

    if (chat.groupNumber < 0) {
        return nil;
    }

    return [self chatIdHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
}

- (OCTChat *)chatForGroupNumber:(OCTToxGroupNumber)groupNumber
{
    return [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
}

- (int32_t)peerCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    int32_t count = chat.groupPeerCount;

    if (count <= 0) {
        count = (int32_t)[[self peersForChat:chat] count];
    }

    if (count <= 0 && (chat.groupNumber >= 0 || chat.groupChatIdHex.length == 64)) {
        count = 1;
    }

    return count;
}

- (RLMResults *)peersForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    return [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
}

- (RLMResults *)knownMembersForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    RLMResults *members = [[self.dataSource managerGetRealmManager] groupMembersForChatUniqueIdentifier:chat.uniqueIdentifier];

    // KHANDAQ (inbox #74, spec B4): a key we have had in the group is no member of it, not even one away.
    NSArray<NSString *> *ownKeys = chat.groupChatIdHex.length > 0 ? [[self groupOwnKeys] keysForChatIdHex:chat.groupChatIdHex] : @[];

    return ownKeys.count > 0
        ? [members objectsWithPredicate:[NSPredicate predicateWithFormat:@"NOT (publicKeyHex IN %@)", ownKeys]]
        : members;
}

// KHANDAQ (#9): saved members currently offline, straight from toxcore's NGC-synced state. Total real
// members = peerCountForChat + this — the same on every client (parity with Android), instead of
// each device guessing from its own peer DB.
- (int32_t)offlinePeerCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0) {
        return 0;
    }

    __block uint32_t count = 0;
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        count = [tox groupOfflinePeerCountForGroupNumber:groupNumber error:nil];
    }];

    return (int32_t)count;
}

- (void)refreshPeersForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        [self prepareChatForGroupActivity:chat peerName:[self defaultGroupPeerName] error:nil];
    }

    if (chat.groupNumber < 0) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block NSArray<NSDictionary *> *peers = nil;
    __block uint32_t peerCount = 0;
    __block NSMutableArray<NSDictionary *> *peerUpdates = [NSMutableArray array];
    // KHANDAQ (inbox #50): you are not one of the members kept by key; while toxcore cannot say which peer is you,
    // nobody is kept.
    __block uint32_t selfPeerId = 0;
    __block BOOL knowsSelfPeerId = NO;
    // KHANDAQ (inbox #74): our key in the group now, and the group's chat id.
    __block NSString *selfKeyHex = nil;
    __block NSString *chatIdHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        peers = [tox groupPeersForGroupNumber:groupNumber error:nil];
        peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
        NSError *selfPeerIdError = nil;
        selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfPeerIdError];
        knowsSelfPeerId = selfPeerIdError == nil;
        selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

        for (NSDictionary *entry in peers) {
            uint32_t peerId = [entry[@"peerId"] unsignedIntValue];
            NSString *name = entry[@"name"];
            OCTToxGroupRole role = entry[@"role"] != nil
                ? (OCTToxGroupRole)[entry[@"role"] integerValue]
                : [tox groupPeerRoleForGroupNumber:groupNumber peerId:peerId error:nil];
            NSString *peerPublicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
            OCTToxConnectionStatus connectionStatus = [tox groupPeerConnectionStatusForGroupNumber:groupNumber
                                                                                          peerId:peerId
                                                                                           error:nil];

            [peerUpdates addObject:@{
                @"peerId": @(peerId),
                @"name": name ?: @"",
                @"role": @(role),
                @"peerPublicKeyHex": peerPublicKeyHex ?: @"",
                @"connectionStatus": @(connectionStatus),
            }];
        }
    }];

    NSMutableSet<NSNumber *> *peerIds = [NSMutableSet setWithCapacity:peerUpdates.count];
    // KHANDAQ (QA live, F11): a member that said it is leaving is out at once, though toxcore lists it until its
    // exit; it is neither written back nor counted, so its row goes with the others toxcore no longer has.
    NSString *chatKey = chat.uniqueIdentifier;
    const BOOL anyLeaving = [self hasGroupLeaveNoticesForChatKey:chatKey];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    uint32_t leavingCount = 0;
    NSMutableArray<NSDictionary *> *members = [NSMutableArray arrayWithCapacity:peerUpdates.count];
    // KHANDAQ (task 19A, PWR-02): the peer rows to keep, written at once below (storeGroupPeers:...) and only what
    // changed: a row each in its own write, and a mark of "seen now" on every online peer at every refresh, were up to
    // 2N+3 writes of the profile per refresh (55 ms at 128 members, 518 ms at 1000, all on the main thread).
    NSMutableArray<NSDictionary *> *stored = [NSMutableArray arrayWithCapacity:peerUpdates.count];

    // KHANDAQ (inbox #74, spec D1): the key we have in the group now is one of ours: a create, a join, a rejoin and
    // every start come here. The keys we had before are no member of the group (spec B4): neither listed, kept nor
    // counted, should toxcore list one. While toxcore cannot say which key is ours now, no key is taken for one of them.
    OCTGroupOwnKeys *ownKeys = [self groupOwnKeys];
    // KHANDAQ (GRP-21): a key of ours new there offers itself to the members we are linked with.
    [self noteOwnGroupKey:selfKeyHex forChatIdHex:chatIdHex inChat:chat];
    NSSet<NSString *> *previousOwnKeys = selfKeyHex.length > 0
        ? [ownKeys previousKeysInChatIdHex:chatIdHex currentKey:selfKeyHex]
        : [NSSet set];
    uint32_t previousOwnKeyCount = 0;

    for (NSDictionary *entry in peerUpdates) {
        uint32_t peerId = [entry[@"peerId"] unsignedIntValue];

        // KHANDAQ (inbox #50, 29.11.2026): not the key of a member we removed. toxcore lists it until it drops it, with
        // no exit, and an exit on its id after that is of the next peer toxcore gives the id to.
        if (! (anyLeaving && [self isGroupPeerRemovedForChatKey:chatKey publicKeyHex:entry[@"peerPublicKeyHex"]])) {
            [self noteListedGroupPeerKey:entry[@"peerPublicKeyHex"] forChatKey:chatKey peerId:peerId];
        }

        if (previousOwnKeys.count > 0 && [previousOwnKeys containsObject:[entry[@"peerPublicKeyHex"] lowercaseString]]) {
            previousOwnKeyCount++;
            continue;
        }

        if (anyLeaving && [self isGroupPeerLeavingForChatKey:chatKey
                                                      peerId:peerId
                                                publicKeyHex:entry[@"peerPublicKeyHex"]
                                                          at:now]) {
            leavingCount++;
            continue;
        }

        [peerIds addObject:@(peerId)];
        [stored addObject:@{
            @"peerId": entry[@"peerId"],
            @"name": entry[@"name"],
            @"role": entry[@"role"],
            @"peerPublicKeyHex": entry[@"peerPublicKeyHex"],
            @"online": @([entry[@"connectionStatus"] integerValue] != OCTToxConnectionStatusNone),
        }];

        if (knowsSelfPeerId && peerId != selfPeerId) {
            // The name the member has, not the stand-in OCTTox gives a peer without one ("Peer 7"): that number is
            // not theirs once they are offline.
            NSString *memberName = entry[@"name"];

            if ([memberName isEqualToString:[NSString stringWithFormat:@"Peer %u", peerId]]) {
                memberName = @"";
            }

            [members addObject:@{
                @"publicKeyHex": entry[@"peerPublicKeyHex"],
                @"name": memberName ?: @"",
                @"role": entry[@"role"],
                @"online": @([entry[@"connectionStatus"] integerValue] != OCTToxConnectionStatusNone),
            }];
        }
    }

    // toxcore's count has the leaving members in it too: it counts the same confirmed peers it lists. So with a key we
    // had in the group before (inbox #74).
    leavingCount += previousOwnKeyCount;
    peerCount = peerCount > leavingCount ? peerCount - leavingCount : 0;

    if (peerCount == 0 && peerIds.count > 0) {
        peerCount = (uint32_t)peerIds.count;
    }

    if (peerCount == 0) {
        peerCount = 1;
    }

    // The rows of the peers toxcore no longer lists go in the same write.
    [realmManager storeGroupPeers:stored forChat:chat peerCount:(int32_t)peerCount seenAt:now];
    // KHANDAQ (inbox #50): the rows above are what toxcore lists now, and after a start it lists only the members that
    // have reconnected; the members it lists are kept by key as well, so the others stay, offline (knownMembersForChat:).
    [realmManager rememberGroupMembers:members forChat:chat at:now];
    // KHANDAQ (PRS-02, 12.5, rule 2): what a member asked before their row was written goes to it now.
    [[self onlineSeenMembers] rowsWrittenInChat:chat.uniqueIdentifier];
    [self refreshGroupMetadataForChat:chat];
    // Any read is the last state: a read a join left waiting has nothing more to read.
    [self.pendingGroupPeerRefreshes removeObject:chat.uniqueIdentifier];

    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupPeersUpdatedNotification
                                                                    object:nil
                                                                  userInfo:@{
        kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier,
        @"peerCount": @(peerCount),
    }];

    // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): the member list changed, or we joined: an offer that waits for a
    // member now online here goes.
    [self sendWaitingContactOffersInChat:chat];
    // KHANDAQ (SEC-08): and the accepts that waited for their proof.
    [self sendWaitingContactAcceptsInChat:chat];
}

/// KHANDAQ (task 19A, PWR-02): how long the reads of a group's peers that its joins ask for are gathered into one.
static const NSTimeInterval kOCTGroupPeerRefreshWindow = 0.25;

/**
 * KHANDAQ (task 19A, PWR-02): a join asks for the peers to be read again. The first in a quarter of a second reads them
 * at once; the ones after it within the window are one read at its end, of what toxcore lists then, so the last state is
 * never lost. A group that comes online reports its members one by one: a storm of 36 joins was 36 reads and 36 posts
 * of kOCTGroupPeersUpdatedNotification, each answered by every open group screen, dossier and the chat list.
 */
- (void)refreshPeersSoonForChat:(OCTChat *)chat
{
    NSString *chatKey = chat.uniqueIdentifier;

    if (chatKey.length == 0) {
        return;
    }

    if ([self.pendingGroupPeerRefreshes containsObject:chatKey]) {
        return;
    }

    const NSTimeInterval now = [NSProcessInfo processInfo].systemUptime;
    NSNumber *last = self.groupPeerRefreshTimes[chatKey];
    const NSTimeInterval since = last != nil ? now - last.doubleValue : kOCTGroupPeerRefreshWindow;

    if (since >= kOCTGroupPeerRefreshWindow) {
        self.groupPeerRefreshTimes[chatKey] = @(now);
        [self refreshPeersForChat:chat];
        return;
    }

    [self.pendingGroupPeerRefreshes addObject:chatKey];
    __weak OCTSubmanagerGroupsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)((kOCTGroupPeerRefreshWindow - since) * NSEC_PER_SEC)),
                   dispatch_get_main_queue(), ^{
        [weakSelf flushPendingPeerRefreshForChatKey:chatKey];
    });
}

/// The read a join left waiting, now: at the end of its window, or before an event that needs the list as toxcore has it
/// (an exit, a new name). Nothing when none waits, when the chat is gone or its group is being left.
- (void)flushPendingPeerRefreshForChatKey:(NSString *)chatKey
{
    if (chatKey.length == 0 || ! [self.pendingGroupPeerRefreshes containsObject:chatKey]) {
        return;
    }

    [self.pendingGroupPeerRefreshes removeObject:chatKey];
    self.groupPeerRefreshTimes[chatKey] = @([NSProcessInfo processInfo].systemUptime);
    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:chatKey class:[OCTChat class]];

    if (! chat || chat.isInvalidated || ! chat.isGroup || chat.groupNumber < 0
        || [self isGroupNumberBeingLeft:(OCTToxGroupNumber)chat.groupNumber]) {
        return;
    }

    [self refreshPeersForChat:chat];
}

- (void)prepareGroupLiveMediaMonitoringForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return;
    }

    [self setupLiveVideoIfNeeded];
    [self setupLiveAudioIfNeeded];
}

- (void)syncGroupsWithTox
{
    if (self.groupBackgroundWorkPaused) {
        self.pendingGroupsSync = YES;
        return;
    }

    if (! [self.dataSource managerIsToxConnected]) {
        self.pendingGroupsSync = YES;
        OCTLogInfo(@"NGC group sync deferred until DHT is online");
        return;
    }

    if (self.groupsSyncInProgress) {
        self.pendingGroupsSync = YES;
        return;
    }

    self.groupsSyncInProgress = YES;
    self.pendingGroupsSync = NO;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    __block NSArray<NSNumber *> *groupNumbers = nil;
    __block NSDictionary<NSNumber *, NSString *> *chatIdHexByGroupNumber = nil;
    __block NSDictionary<NSNumber *, NSNumber *> *privacyByGroupNumber = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        groupNumbers = [tox groupNumbers];
        NSMutableDictionary<NSNumber *, NSString *> *chatIds = [NSMutableDictionary dictionaryWithCapacity:groupNumbers.count];
        NSMutableDictionary<NSNumber *, NSNumber *> *privacies = [NSMutableDictionary dictionaryWithCapacity:groupNumbers.count];

        for (NSNumber *number in groupNumbers) {
            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;

            // KHANDAQ (QA live, F11): a group whose leave is pending is gone for the app: its chat is not made again.
            if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                continue;
            }

            NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

            if (chatIdHex.length == 0) {
                continue;
            }

            chatIds[number] = chatIdHex;
            // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): who can join of a group that synced; before, its
            // chat keeps what it has, and a new one is not public (toxcore's public is its default then).
            if ([OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:groupNumber]) {
                privacies[number] = @([tox groupPrivacyStateForGroupNumber:groupNumber error:nil]);
            }
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

            if (connectionStatus < 0 && ! [self.groupJoinRefusals holdsChatIdHex:chatIdHex]) {
                [tox groupReconnectWithGroupNumber:groupNumber error:nil];
            }
        }

        chatIdHexByGroupNumber = chatIds;
        privacyByGroupNumber = privacies;
    }];

    for (NSNumber *number in groupNumbers) {
        NSString *chatIdHex = chatIdHexByGroupNumber[number];

        if (chatIdHex.length == 0) {
            continue;
        }

        OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;
        NSNumber *privacy = privacyByGroupNumber[number];

        if (privacy == nil) {
            OCTChat *stored = [realmManager chatWithGroupChatIdHex:chatIdHex];
            privacy = @(stored ? (OCTToxGroupPrivacyState)stored.groupPrivacyState : OCTToxGroupPrivacyStatePrivate);
        }

        OCTChat *chat = [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                                chatIdHex:chatIdHex
                                                                groupName:nil
                                                             privacyState:(OCTToxGroupPrivacyState)privacy.intValue];
        [self refreshPeersForChat:chat];
    }

    for (OCTChat *chat in [realmManager groupChatsSnapshot]) {
        [self prepareChatForGroupActivity:chat peerName:[self defaultGroupPeerName] error:nil];
    }

    [self maintainAllGroups];

    // KHANDAQ (inbox #74): once per profile, the texts of ours this device keeps go into the ledger of what we sent.
    [self scheduleOwnSentLedgerBackfillIfNeeded];

    self.groupsSyncInProgress = NO;

    if (self.pendingGroupsSync) {
        self.pendingGroupsSync = NO;
        dispatch_async(dispatch_get_main_queue(), ^{
            [self syncGroupsWithTox];
        });
    }
}

- (nullable OCTChat *)acceptGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                             inviteData:(NSData *)inviteData
                                              groupName:(NSString *)groupName
                                               password:(NSString *)password
                                                  error:(NSError **)error
{
    return [self acceptGroupInviteFromFriendNumber:friendNumber
                                        inviteData:inviteData
                                         groupName:groupName
                                          password:password
                                      announceJoin:YES
                                             error:error];
}

- (nullable OCTChat *)acceptGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                             inviteData:(NSData *)inviteData
                                              groupName:(NSString *)groupName
                                               password:(NSString *)password
                                           announceJoin:(BOOL)announceJoin
                                                  error:(NSError **)error
{
    NSParameterAssert(inviteData);

    if (inviteData.length < TOX_GROUP_CHAT_ID_SIZE) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupInviteAcceptBadInvite
                                     description:@"Cannot accept group invite"
                                   failureReason:@"Invite data is too short"];
        }
        return nil;
    }

    NSString *chatIdHex = [self normalizedGroupChatIdHexString:[self chatIdHexFromInviteData:inviteData]];

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): nor by an invitation, from its card or one that answers our
    // join by ID; Delete of the group lifts it.
    if ([self.groupModerations refusesJoinOfChatId:chatIdHex]) {
        OCTLogInfo(@"NGC group invite refused: the group banned us friend=%d", friendNumber);
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupInviteAcceptBanned
                                     description:@"Cannot accept group invite"
                                   failureReason:@"The group banned us"];
        }
        return nil;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    __block OCTToxGroupNumber existingGroupNumber = kOCTToxGroupNumberFailure;
    __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
    __block NSError *localError = nil;
    __block NSString *resolvedChatIdHex = chatIdHex;
    __block OCTToxGroupPrivacyState privacyState = OCTToxGroupPrivacyStatePublic;
    __block BOOL reusedExistingGroup = NO;
    __block NSArray<OCTGroupPendingLeave *> *rejoinedLeaves = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        // KHANDAQ (QA live, F11): the instance whose leave is pending is still connected, and toxcore would take the
        // invite next to it as a second one. It is gone before the stuck-instance check below, which runs as before.
        rejoinedLeaves = [self leavePendingGroupsBeforeRejoinOfChatIdHex:chatIdHex onTox:tox];

        existingGroupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (existingGroupNumber != kOCTToxGroupNumberFailure) {
            int32_t existingConnectionStatus = [tox groupConnectionStatusForGroupNumber:existingGroupNumber error:nil];
            uint32_t peerCount = [tox groupPeerCountForGroupNumber:existingGroupNumber error:nil];

            if (existingConnectionStatus > 0 && peerCount > 1) {
                groupNumber = existingGroupNumber;
                reusedExistingGroup = YES;
                // KHANDAQ (29.11.2026, inbox #70): an invitation taken once we were in its group another way (an older
                // card): its sender hears which member we are there, as for one that comes while we are in it (why 02).
                [self sendGroupInviteMemberPacketWithReason:OCTGroupInviteMemberReasonAlreadyMember
                                             toFriendNumber:friendNumber
                                                groupNumber:existingGroupNumber
                                                      onTox:tox];
                return;
            }

            [tox groupLeaveWithGroupNumber:existingGroupNumber partMessage:nil error:nil];
        }

        groupNumber = [tox groupInviteAcceptWithFriendNumber:friendNumber
                                                  inviteData:inviteData
                                                    peerName:[self defaultGroupPeerName]
                                                    password:password
                                                       error:&localError];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        [self noteGroupInviteAcceptedForChatIdHex:chatIdHex];
        // KHANDAQ (parity GRP-05): an invitation to it was taken: a refusal from before is said again.
        [self.groupJoinRefusals forgetChatIdHex:chatIdHex];

        // KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): the contact whose invitation this was hears
        // which member we are in the group (162, why 01): toxcore made our key there before the accept returned. Join on
        // the card, the alert and the answer to our own join by ID (184) all come here.
        [self sendGroupInviteMemberPacketWithReason:OCTGroupInviteMemberReasonJoined
                                     toFriendNumber:friendNumber
                                        groupNumber:groupNumber
                                              onTox:tox];

        NSString *fromTox = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

        if (fromTox.length > 0) {
            resolvedChatIdHex = [self normalizedGroupChatIdHexString:fromTox];
        }

        [self markGroupJoinedForFirstSaveWithChatIdHex:resolvedChatIdHex];

        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): an invitation says nothing of who can join, and
        // toxcore's public is its default until the group synced: not public until the group says so. Stored public,
        // the maintenance sent the chat id of a group by invitation only to every friend online (184).
        privacyState = [OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:groupNumber]
            ? [tox groupPrivacyStateForGroupNumber:groupNumber error:nil]
            : OCTToxGroupPrivacyStatePrivate;

        if ([tox groupConnectionStatusForGroupNumber:groupNumber error:nil] <= 0) {
            [tox groupReconnectWithGroupNumber:groupNumber error:nil];
        }
    }];

    if (rejoinedLeaves.count > 0) {
        [self pendingGroupLeavesDidChange];
    }

    if (groupNumber == kOCTToxGroupNumberFailure) {
        if (error) {
            *error = localError;
        }
        return nil;
    }

    if (reusedExistingGroup) {
        OCTChat *existingChat = [realmManager chatWithGroupNumber:groupNumber];

        if (existingChat) {
            [self refreshPeersForChat:existingChat];
            return existingChat;
        }
    }

    // KHANDAQ (inbox #137, rule 8): a group this profile did not hold makes this device a new member.
    const BOOL newMember = resolvedChatIdHex.length > 0 && [realmManager chatWithGroupChatIdHex:resolvedChatIdHex] == nil;
    OCTChat *chat = [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                            chatIdHex:resolvedChatIdHex
                                                            groupName:groupName
                                                         privacyState:privacyState];
    [self memberHistoryJoinedChatIdHex:resolvedChatIdHex newMember:newMember];
    if (newMember) {
        [[self autoDeleteBook] beginGroupWithDefaultInChat:chat];
    }

    if (password.length > 0) {
        [realmManager updateGroupPassword:password forChat:chat];
    }

    if (groupName.length > 0 && chat.groupName.length == 0) {
        [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
            theChat.groupName = groupName;
        }];
    }

    [self bootstrapGroupConnectionForChat:chat groupNumber:groupNumber];
    [self refreshPeersForChat:chat];

    if (announceJoin) {
        [self addGroupSystemMessageWithFormatKey:@"group_system_you_joined" argument:nil toChat:chat];
    }

    return chat;
}

- (BOOL)inviteFriendWithNumber:(OCTToxFriendNumber)friendNumber
                 toGroupNumber:(OCTToxGroupNumber)groupNumber
                         error:(NSError **)error
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [self prepareChatForGroupActivity:chat peerName:[self defaultGroupPeerName] error:nil];
    }

    __block BOOL result = NO;
    __block NSError *localError = nil;
    __block NSString *contactKey = nil;
    __block NSString *chatIdHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

        if (connectionStatus < 0 && ! [self isGroupHeldByRefusalWithGroupNumber:groupNumber onTox:tox]) {
            [tox groupReconnectWithGroupNumber:groupNumber error:nil];
        }

        result = [tox groupInviteFriendWithGroupNumber:groupNumber
                                          friendNumber:friendNumber
                                                 error:&localError];

        if (result) {
            contactKey = [tox publicKeyFromFriendNumber:friendNumber error:nil];
            chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        }
    }];

    // KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): toxcore took our invitation, sent at once or once
    // it waited for the contact to be online (the app's AirOutgoingInvites sends both through here): when is kept for
    // this device alone, and the contact's first why 01 for the group takes it.
    if (result) {
        [[self groupContactStore] noteInvitationOfContact:contactKey ?: @""
                                                  toGroup:chatIdHex ?: @""
                                                       at:[[NSDate date] timeIntervalSince1970]];
    }

    if (error) {
        *error = localError;
    }

    return result;
}

- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
             successBlock:(void (^)(OCTMessageAbstract *message))successBlock
             failureBlock:(void (^)(NSError *error))failureBlock
{
    NSParameterAssert(chat);
    NSParameterAssert(text);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    // KHANDAQ (review 0.2.56): toxcore takes kOCTToxGroupMaxMessageLength bytes at most. A longer text was
    // refused only when the group could take it at once; otherwise it was queued, refused at every flush and
    // never sent. It is refused here, whatever the group. (The composer and a forward split long texts.)
    if ([text lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTToxGroupMaxMessageLength) {
        if (failureBlock) {
            failureBlock([OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageTooLong
                                         description:@"Cannot send group message"
                                       failureReason:@"Message is too long"]);
        }
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *peerName = [self defaultGroupPeerName];
    uint32_t messageId = 0;
    NSError *error = nil;

    if (! [self prepareChatForGroupActivity:chat peerName:peerName error:&error]) {
        if (failureBlock) {
            failureBlock(error);
        }
        return;
    }

    if (! [self precheckCanSendInChat:chat error:&error]) {
        if (failureBlock) {
            failureBlock(error);
        }
        return;
    }

    // KHANDAQ (review 0.2.56): a new message goes after what already waits for the group. What can go now
    // goes first; while something still waits for somebody to get it, the new message waits behind it. A
    // queued text toxcore refuses for good holds nothing up (-flushPendingGroupMessagesForChat:), and the new
    // message itself is sent here, not through the queue, so a refusal of it still reaches the caller.
    BOOL waitsBehind = ! [self flushPendingGroupMessagesForChat:chat];

    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block BOOL sent = NO;
    BOOL waitsForConnection = NO;

    // KHANDAQ (UX-1, NET-01): our own node first (head-and-field, "Our own node is off or connecting": Send lets nothing
    // go). While it is not online, or its group peers still confirm after it came back, the text waits on this device at
    // once, as one to a group with nobody in it does: no retries and no reconnect, toxcore takes nothing.
    BOOL ownNodeLets = [self ownNodeLetsGroupGoForChat:chat];
    // KHANDAQ (inbox #74): our key in the group and its chat id as toxcore took the text, for the ledger of what we sent.
    __block NSString *sentSelfKeyHex = nil;
    __block NSString *sentChatIdHex = nil;

    for (NSUInteger attempt = 0; ownNodeLets && attempt < 4; attempt++) {
        if (attempt > 0) {
            [self prepareChatForGroupActivity:chat peerName:peerName error:nil];
            groupNumber = (OCTToxGroupNumber)chat.groupNumber;
            __block NSError *reconnectError = nil;

            [self performSyncOnToxQueue:^(OCTTox *tox) {
                [tox groupReconnectWithGroupNumber:groupNumber error:&reconnectError];
            }];
        }

        __block BOOL ready = NO;
        __block uint32_t localMessageId = 0;
        __block NSError *localError = nil;
        BOOL firstAttempt = (attempt == 0);

        // KHANDAQ (group connection): toxcore refuses a group message only while the group is
        // disconnected. Still connecting, as after every reconnect, or connected with every peer timed
        // out, it "sends" the message to the peers it has confirmed, none, and reports success: the
        // message showed as sent and reached nobody. Until a message reaches somebody it waits in the
        // pending queue, which is sent once it does (a peer joins, the group connects, the group
        // maintenance).
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
            ready = ! waitsBehind && OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus);

            if (ready) {
                sent = [tox groupSendMessage:text
                                        type:type
                                 groupNumber:groupNumber
                                   messageId:&localMessageId
                                       error:&localError];

                if (sent) {
                    sentSelfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
                    sentChatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
                }
            }
            else if (connectionStatus < 0 && firstAttempt &&
                     ! [self isGroupHeldByRefusalWithGroupNumber:groupNumber onTox:tox]) {
                // Disconnected: reconnect it, as the retries below did, and wait for the connection. Not one whose
                // members refused us (GRP-05): the text waits for its next try.
                [tox groupReconnectWithGroupNumber:groupNumber error:nil];
            }
        }];

        if (! ready) {
            waitsForConnection = YES;
            break;
        }

        if (sent) {
            messageId = localMessageId;
            error = localError;
            break;
        }

        error = localError;

        if (error != nil &&
            error.code != OCTToxErrorGroupSendMessageDisconnected &&
            error.code != OCTToxErrorGroupSendMessageGroupNotFound &&
            error.code != OCTToxErrorGroupSendMessageFailSend) {
            break;
        }
    }

    if (! ownNodeLets) {
        waitsForConnection = YES;
    }

    if (! sent) {
        if (waitsForConnection || [self shouldQueueGroupMessageForError:error]) {
            OCTMessageAbstract *pendingMessage = [realmManager addGroupPendingMessageWithText:text
                                                                                         type:type
                                                                                         chat:chat];
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 3.3): a text that waits keeps counting from when it was written.
            [self autoDeleteOwnGroupMessage:pendingMessage inChat:chat sendEnd:NO];
            OCTLogInfo(@"NGC group message queued until the group is connected chat=%@", chat.uniqueIdentifier);
            // KHANDAQ (0.2.69, group message wakes): the usual case of a small group whose members are away. Its wake
            // goes as it begins to wait, not when it finally goes (-flushPendingGroupTextMessage:...).
            [self wakeAwayContactsForWaitingGroupText:text groupNumber:groupNumber];

            if (successBlock) {
                successBlock(pendingMessage);
            }

            return;
        }

        if (failureBlock) {
            failureBlock(error);
        }

        return;
    }

    [self recordOwnGroupText:text messageId:(OCTToxMessageId)messageId selfKeyHex:sentSelfKeyHex chatIdHex:sentChatIdHex];

    OCTMessageAbstract *message = [realmManager addGroupMessageWithText:text
                                                                   type:type
                                                                   chat:chat
                                                                 peerId:0
                                                               peerName:nil
                                                              messageId:messageId];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): an event of ours is taken as toxcore takes it, with our key
    // and our role in the group now; one that waits, as it goes (-flushPendingGroupTextMessage:...).
    [self.forumTopics takeEventOfRow:message inChat:chat own:YES];
    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 1): its signature right after it.
    [self sendLiveSignatureOfGroupMessage:message groupNumber:groupNumber];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): under our own timer its end goes right after it.
    [self autoDeleteOwnGroupMessage:message inChat:chat sendEnd:YES];

    [self scheduleHistSyncBroadcastForGroupNumber:groupNumber];
    [self wakeAwayContactsForGroupTextWithMessageId:messageId text:text groupNumber:groupNumber];

    if (successBlock) {
        successBlock(message);
    }
}

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours to the group, `messages` the messages it goes as
 * and the parts of each, written at `writtenMs`. Each message goes as -sendMessageToChat:... sends a text, dated
 * `writtenMs` + 16 ms for each message before it: one of one part as a text of its own; one of more parts as its map
 * (02 6E), right before the first try at which the group is ready, then its parts, one right after the other in one
 * block of the tox queue, so that no other text of ours goes among them, each a row of its own dated k ms after its
 * message. After the last part that went, of each part its 02 69, its 02 51 and, under a timer, its 02 68; the push
 * wake once, with the first part.
 *
 * A message whose first part waits for the group waits whole, one row of all its words, and wakes the members away with
 * its first part; the messages after it wait whole too, and wake nobody. When a part after the first waits, the parts
 * from it on wait, each a row of its own dated as it would have gone, and the queue sends them before the texts after
 * them. A part refused stops the text: the parts that went stay messages of their own, and nothing of the text from
 * that part on is kept.
 */
- (void)sendTextToChat:(OCTChat *)chat
              messages:(NSArray<NSArray<NSString *> *> *)messages
             writtenMs:(int64_t)writtenMs
          successBlock:(void (^)(NSArray<OCTMessageAbstract *> *rows))successBlock
          failureBlock:(void (^)(NSUInteger refusedAt, NSError *error))failureBlock
{
    NSParameterAssert(chat);
    NSParameterAssert(messages);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    void (^refuse)(NSUInteger, NSError *) = ^(NSUInteger refusedAt, NSError *error) {
        if (failureBlock) {
            failureBlock(refusedAt, error);
        }
    };

    // As a text of one part (-sendMessageToChat:...): a part toxcore would refuse at any time is refused before
    // anything of the text goes, whatever the group; so is a message of no part.
    for (NSArray<NSString *> *parts in messages) {
        NSUInteger shortest = parts.count > 0 ? NSUIntegerMax : 0;
        NSUInteger longest = 0;
        for (NSString *part in parts) {
            shortest = MIN(shortest, OCTGroupPartBytes(part));
            longest = MAX(longest, OCTGroupPartBytes(part));
        }
        if (longest > kOCTToxGroupMaxMessageLength) {
            refuse(0, [OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageTooLong
                                      description:@"Cannot send group message"
                                    failureReason:@"Message is too long"]);
            return;
        }
        if (shortest == 0) {
            refuse(0, [OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageEmpty
                                      description:@"Cannot send group message"
                                    failureReason:@"Message is empty"]);
            return;
        }
    }

    NSString *peerName = [self defaultGroupPeerName];
    NSError *error = nil;

    if (! [self prepareChatForGroupActivity:chat peerName:peerName error:&error] ||
        ! [self precheckCanSendInChat:chat error:&error]) {
        refuse(0, error);
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // As a text of one part: what can go of the queue goes first, and while something of it still waits for somebody
    // to get it, the text waits behind it.
    BOOL waits = ! [self flushPendingGroupMessagesForChat:chat];
    const BOOL ownNodeLets = [self ownNodeLetsGroupGoForChat:chat];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    NSUInteger firstPart = 0;

    for (NSUInteger m = 0; m < messages.count; firstPart += messages[m].count, m++) {
        NSArray<NSString *> *parts = messages[m];
        const int64_t messageMs = writtenMs + kOCTGroupWholeMessageMs * (int64_t)m;

        if (waits) {
            // It waits whole, its parts put together as the app puts them (textOfGroupParts). Only a text that waits
            // from its first message on wakes the members away, with it.
            OCTMessageAbstract *row = [self queueOwnGroupText:OCTGroupTextOfParts(parts, self.textOfGroupParts)
                                                      dated:messageMs
                                                       chat:chat
                                                 wakingWith:(m == 0 ? parts.firstObject : nil)];
            if (row) {
                [rows addObject:row];
            }
            continue;
        }

        NSData *map = parts.count > 1 ? [self wholeMapOfParts:parts groupNumber:(OCTToxGroupNumber)chat.groupNumber]
                                      : nil;
        OCTGroupPartsTry *tried = [self tryGroupParts:parts
                                                  map:map
                                                 chat:chat
                                          ownNodeLets:ownNodeLets
                                             peerName:peerName];
        const NSUInteger went = tried.ids.count;

        if (went == 0) {
            if (! tried.waits) {
                refuse(firstPart, tried.error);
                return;
            }
            OCTMessageAbstract *row = [self queueOwnGroupText:OCTGroupTextOfParts(parts, self.textOfGroupParts)
                                                      dated:messageMs
                                                       chat:chat
                                                 wakingWith:parts.firstObject];
            if (row) {
                [rows addObject:row];
            }
            waits = YES;
            continue;
        }

        for (NSUInteger k = 0; k < went; k++) {
            [self recordOwnGroupText:parts[k]
                           messageId:(OCTToxMessageId)tried.ids[k].unsignedIntValue
                          selfKeyHex:tried.selfKeyHex
                           chatIdHex:tried.chatIdHex];
        }
        // The rest waits as its parts when nobody can get its first now; a refused part is kept not.
        NSArray<NSString *> *kept = tried.waits ? parts : [parts subarrayWithRange:NSMakeRange(0, went)];
        NSArray<OCTMessageAbstract *> *made = [realmManager addOwnGroupTexts:kept
                                                                        type:OCTToxMessageTypeNormal
                                                                        chat:chat
                                                                  messageIds:tried.ids
                                                                     firstMs:messageMs];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 9 and 55): an event of ours is taken as toxcore takes its
        // text, with our key and our role in the group now: each part that went as its row is written, in their order,
        // so an event cut in parts by the row of its first part, which it opens. A part that waits, as it goes
        // (-flushPendingGroupTextMessage:...).
        for (NSUInteger k = 0; k < went && k < made.count; k++) {
            [self.forumTopics takeEventOfRow:made[k] inChat:chat own:YES];
        }
        [self followOwnGroupParts:made went:went chat:chat groupNumber:tried.groupNumber];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.9): a message whose map went is one whole of ours from
        // then on, its rest too while it waits; the parts that went of one refused are messages of their own.
        if (map != nil && (went == parts.count || tried.waits)) {
            [realmManager bindOwnGroupWholeRows:made map:map];
        }
        [self wakeAwayContactsForGroupTextWithMessageId:tried.ids.firstObject.unsignedIntValue
                                                   text:parts.firstObject
                                            groupNumber:tried.groupNumber];
        [rows addObjectsFromArray:made];

        if (went < parts.count) {
            if (! tried.waits) {
                refuse(firstPart + went, tried.error);
                return;
            }
            OCTLogInfo(@"NGC group text waits from its part %lu of %lu chat=%@",
                       (unsigned long)went, (unsigned long)parts.count, chat.uniqueIdentifier);
            waits = YES;
        }
    }

    if (successBlock) {
        successBlock(rows);
    }
}

/// KHANDAQ (task 50): a message of a text of ours that waits for the group whole, its row dated `ms`; with
/// `wakeWords`, the first part of a text that begins to wait, the members away are woken now (0.2.69).
- (nullable OCTMessageAbstract *)queueOwnGroupText:(NSString *)text
                                            dated:(int64_t)ms
                                             chat:(OCTChat *)chat
                                       wakingWith:(nullable NSString *)wakeWords
{
    OCTMessageAbstract *row = [[self.dataSource managerGetRealmManager] addOwnGroupTexts:@[text]
                                                                                    type:OCTToxMessageTypeNormal
                                                                                    chat:chat
                                                                              messageIds:@[]
                                                                                 firstMs:ms].firstObject;
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 3.3): a text that waits keeps counting from when it was written.
    [self autoDeleteOwnGroupMessage:row inChat:chat sendEnd:NO];
    OCTLogInfo(@"NGC group message queued until the group is connected chat=%@", chat.uniqueIdentifier);
    if (wakeWords.length > 0) {
        [self wakeAwayContactsForWaitingGroupText:wakeWords groupNumber:(OCTToxGroupNumber)chat.groupNumber];
    }
    return row;
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.3): our map of the parts of one message to the group, signed with our signing
 * key of the group; nil for parts no map names (one, more than 16, more than 13660 bytes) or with no key of ours in the
 * group, and the parts go without it. It resolves the key (-prepareKeyForGroupNumber:), which reads the profile: never
 * from inside the tox queue's block that sends the parts.
 */
- (nullable NSData *)wholeMapOfParts:(NSArray<NSString *> *)parts groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (parts.count < kOCTGroupWholeMapCountMin || (int32_t)groupNumber < 0) {
        return nil;
    }
    // KHANDAQ (GRP-16, docs/LONG-TEXTS.md 7.1, docs/DESIGN-group-topics.md 12.2 rule 2): the block of a topic opens
    // every part of a text of it, and the map is of the parts without it, its lengths and its hash those of the words
    // alone: the block the first part opens with, as the part holds it (rule 4), off each part that opens with it unit
    // for unit.
    NSString *first = parts.firstObject;
    OCTForumTopicBlock *opening = [OCTForumTopicRules readBlock:first];
    NSString *block = opening.topic ? [first substringToIndex:first.length - opening.rest.length] : @"";
    NSMutableArray<NSData *> *bytes = [NSMutableArray arrayWithCapacity:parts.count];
    for (NSString *part in parts) {
        const BOOL opens = block.length > 0
            && [part rangeOfString:block options:NSAnchoredSearch | NSLiteralSearch].location == 0;
        NSData *data = [(opens ? [part substringFromIndex:block.length] : part) dataUsingEncoding:NSUTF8StringEncoding];
        if (! data) {
            return nil;
        }
        [bytes addObject:data];
    }
    NSData *signedBytes = [OCTGroupWholeMap signedBytesOfParts:bytes];
    if (! signedBytes) {
        return nil;
    }
    [self setupSignedHistoryIfNeeded];
    NSData *signature = [self.signedHistory wholeMapSignatureForGroupNumber:groupNumber signedBytes:signedBytes];
    return signature ? [OCTGroupWholeMap packetWithSignedBytes:signedBytes signature:signature] : nil;
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): one message of a text of ours to the group, `parts` its words in their
 * order, tried as -sendMessageToChat:... tries a text: our own node first, then up to four tries of the first part, the
 * group reconnected before each after the first; nobody gets it while the members are not confirmed. `map` goes right
 * before each try of the first part at which the group is ready, in the same block of the tox queue, so that nothing of
 * ours goes between a map and the parts after it; a try toxcore refuses leaves its map with no part, which a receiver
 * passes over (7.4). The parts after the first are tried once each, right after it in the same block of the tox queue.
 */
- (OCTGroupPartsTry *)tryGroupParts:(NSArray<NSString *> *)parts
                                map:(nullable NSData *)map
                               chat:(OCTChat *)chat
                        ownNodeLets:(BOOL)ownNodeLets
                           peerName:(NSString *)peerName
{
    OCTGroupPartsTry *tried = [OCTGroupPartsTry new];
    tried.ids = [NSMutableArray arrayWithCapacity:parts.count];
    tried.waits = YES;
    tried.groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    NSMutableArray<NSNumber *> *ids = tried.ids;
    BOOL waitsForConnection = ! ownNodeLets;

    for (NSUInteger attempt = 0; ownNodeLets && attempt < 4; attempt++) {
        if (attempt > 0) {
            [self prepareChatForGroupActivity:chat peerName:peerName error:nil];
            tried.groupNumber = (OCTToxGroupNumber)chat.groupNumber;
            const OCTToxGroupNumber again = tried.groupNumber;

            [self performSyncOnToxQueue:^(OCTTox *tox) {
                [tox groupReconnectWithGroupNumber:again error:nil];
            }];
        }

        const OCTToxGroupNumber groupNumber = tried.groupNumber;
        const BOOL firstAttempt = (attempt == 0);
        __block BOOL ready = NO;
        __block NSError *partError = nil;
        __block NSString *selfKeyHex = nil;
        __block NSString *chatIdHex = nil;

        // KHANDAQ (group connection): as for a text of one part, a part goes only while somebody in the group gets it.
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
            ready = OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus);

            if (ready) {
                if (map && ids.count == 0) {
                    [tox groupSendCustomPacket:map groupNumber:groupNumber lossless:YES error:nil];
                }
                partError = [self sendGroupParts:parts type:OCTToxMessageTypeNormal groupNumber:groupNumber
                                           onTox:tox ids:ids];
                if (ids.count > 0) {
                    selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
                    chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
                }
            }
            else if (connectionStatus < 0 && firstAttempt &&
                     ! [self isGroupHeldByRefusalWithGroupNumber:groupNumber onTox:tox]) {
                // Disconnected: reconnect it and wait for the connection, as for a text of one part.
                [tox groupReconnectWithGroupNumber:groupNumber error:nil];
            }
        }];

        if (! ready) {
            waitsForConnection = YES;
            break;
        }

        tried.error = partError;
        if (ids.count > 0) {
            tried.selfKeyHex = selfKeyHex;
            tried.chatIdHex = chatIdHex;
            break;
        }

        if (partError != nil &&
            partError.code != OCTToxErrorGroupSendMessageDisconnected &&
            partError.code != OCTToxErrorGroupSendMessageGroupNotFound &&
            partError.code != OCTToxErrorGroupSendMessageFailSend) {
            break;
        }
    }

    if (ids.count < parts.count) {
        // A part after the first is tried no more: it waits when nobody can get it now, as the first does.
        tried.waits = (ids.count == 0 && waitsForConnection) || [self shouldQueueGroupMessageForError:tried.error];
    }
    return tried;
}

/// KHANDAQ (task 50): on the tox queue, `parts` from the first `ids` holds no id of, each as a text of the group, until
/// toxcore takes one not; `ids` takes the id of each it took. Why it took that part not, nil when it took them all.
- (nullable NSError *)sendGroupParts:(NSArray<NSString *> *)parts
                                type:(OCTToxMessageType)type
                         groupNumber:(OCTToxGroupNumber)groupNumber
                               onTox:(OCTTox *)tox
                                 ids:(NSMutableArray<NSNumber *> *)ids
{
    while (ids.count < parts.count) {
        uint32_t messageId = 0;
        NSError *error = nil;
        if (! [tox groupSendMessage:parts[ids.count]
                               type:type
                        groupNumber:groupNumber
                          messageId:&messageId
                              error:&error]) {
            return error;
        }
        [ids addObject:@(messageId)];
    }
    return nil;
}

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): what goes with the parts toxcore took of a message of ours, `rows` their
 * rows and the first `went` of them taken, after the last part that went: of each, its 02 69 when it went more than
 * 10 s after it was written (docs/MESSAGE-TIME-AND-EDITS.md 2.5, rule 2), its 02 51 with the time its row holds and the
 * id toxcore gave it (DESIGN-ngc-signed-history-sync.md section 11, rule 1) and, under our own timer, its 02 68
 * (docs/AUTO-DELETE.md 6.2). A row that waits keeps counting its end. Then one sync of the history.
 */
- (void)followOwnGroupParts:(NSArray<OCTMessageAbstract *> *)rows
                       went:(NSUInteger)went
                       chat:(OCTChat *)chat
                groupNumber:(OCTToxGroupNumber)groupNumber
{
    [rows enumerateObjectsUsingBlock:^(OCTMessageAbstract *row, NSUInteger k, BOOL *stop) {
        if (k < went) {
            [self sendWrittenTimeOfGroupMessageId:(uint32_t)row.messageText.messageId
                                        writtenAt:row.dateInterval
                                      groupNumber:groupNumber];
            [self sendLiveSignatureOfGroupMessage:row groupNumber:groupNumber];
        }
        [self autoDeleteOwnGroupMessage:row inChat:chat sendEnd:(k < went)];
    }];
    if (went > 0) {
        [self scheduleHistSyncBroadcastForGroupNumber:groupNumber];
    }
}

- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock
{
    [self sendFileAtPath:filePath
                  toChat:chat
           moveToUploads:moveToUploads
             replyHeader:nil
            successBlock:successBlock
            failureBlock:failureBlock];
}

- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock
{
    [self sendFileAtPath:filePath
                  toChat:chat
           moveToUploads:moveToUploads
             replyHeader:replyHeader
            offeredBlock:nil
            successBlock:successBlock
            failureBlock:failureBlock];
}

- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
          offeredBlock:(nullable void (^)(OCTMessageAbstract *message))offeredBlock
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock
{
    [self sendFileAtPath:filePath
                  toChat:chat
           moveToUploads:moveToUploads
             replyHeader:replyHeader
                msgIdHex:nil
            offeredBlock:offeredBlock
            successBlock:successBlock
            failureBlock:failureBlock];
}

- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
              msgIdHex:(nullable NSString *)givenMsgIdHex
          offeredBlock:(nullable void (^)(OCTMessageAbstract *message))offeredBlock
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock
{
    NSParameterAssert(filePath);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *peerName = [self defaultGroupPeerName];
    NSError *error = nil;

    if (! [self prepareChatForGroupActivity:chat peerName:peerName error:&error]) {
        if (failureBlock) {
            failureBlock(error);
        }
        return;
    }

    if (! [self precheckCanSendInChat:chat error:&error]) {
        if (failureBlock) {
            failureBlock(error);
        }
        return;
    }

    NSString *fileName = [filePath lastPathComponent];

    if (moveToUploads) {
        NSString *uploadsDirectory = [self groupUploadsDirectory];
        NSString *toPath = [OCTFileTools createNewFilePathInDirectory:uploadsDirectory fileName:fileName];

        if (! [[NSFileManager defaultManager] moveItemAtPath:filePath toPath:toPath error:&error]) {
            if (failureBlock) {
                failureBlock(error ?: [NSError errorWithDomain:NSCocoaErrorDomain code:NSFileWriteUnknownError userInfo:nil]);
            }
            return;
        }

        filePath = toPath;
    }

    NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:&error];

    if (! attributes) {
        if (failureBlock) {
            failureBlock(error ?: [NSError errorWithDomain:NSCocoaErrorDomain code:NSFileReadUnknownError userInfo:nil]);
        }
        return;
    }

    uint64_t fileSize = [attributes[NSFileSize] unsignedLongLongValue];

    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): in the open second space the file is kept sealed under the
    // space's key, and the transfer reads its plain copy; the message keeps the sealed one.
    NSString *keptPath = filePath;
    if ([OCTSpaceFiles isInSpace:filePath]) {
        if (! [OCTSpaceFiles sealFileAtPath:filePath toPath:filePath keepPlainCopy:YES]) {
            if (failureBlock) {
                failureBlock([NSError errorWithDomain:NSCocoaErrorDomain code:NSFileWriteUnknownError userInfo:nil]);
            }
            return;
        }
        filePath = [OCTSpaceFiles transferPathForPath:keptPath] ?: keptPath;
    }

    // KHANDAQ (task 14, part 2): 200 MiB while v2 sending is off, the one cap of 2 GiB while it is on.
    if ([OCTLargeFileRules sendVersionOfSize:fileSize v2SendOn:self.largeFileV2Send] == 0) {
        if (failureBlock) {
            failureBlock([NSError errorWithDomain:kOCTNgcGroupFileTransferErrorDomain
                                             code:OCTNgcGroupFileTransferErrorFileTooLarge
                                         userInfo:nil]);
        }
        return;
    }

    // KHANDAQ (media albums): an item of an album goes with its tag as its id; any other file with a random one.
    NSString *msgIdHex = [OCTPushPreview groupFileEventKeyWithMsgIdHex:givenMsgIdHex] != nil
        ? givenMsgIdHex.uppercaseString
        : [OCTNgcGroupFileTransfer generateMsgIdHex];
    NSString *fileUTI = [self fileUTIFromFileName:fileName];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): dated as a text of ours of one message, by the app, once
    // nothing refuses it before its row: never among the messages of a text of ours. Its packets say the time.
    int64_t (^fileDated)(OCTChat *) = self.groupFileDated;
    const NSTimeInterval writtenAt = fileDated ? (NSTimeInterval)fileDated(chat) / 1000.0
                                               : [[NSDate date] timeIntervalSince1970];

    OCTMessageAbstract *message = [realmManager addGroupMessageWithFileName:fileName
                                                                   fileSize:fileSize
                                                                   filePath:keptPath
                                                                   fileType:OCTMessageFileTypeLoading
                                                                       chat:chat
                                                                     peerId:0
                                                                   fileUTI:fileUTI
                                                        groupMsgIdHashHex:msgIdHex
                                                     groupTransferProgress:0.0f
                                                              dateInterval:writtenAt];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): under our own timer it keeps its end; it goes after each BEGIN.
    [self autoDeleteOwnGroupMessage:message inChat:chat sendEnd:NO];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the caption held right after it is dated after its row.
    if (chat.uniqueIdentifier.length > 0) {
        @synchronized (self.ownGroupFileMs) {
            self.ownGroupFileMs[chat.uniqueIdentifier] = @(OCTGroupRowMs(message.dateInterval));
        }
    }

    // KHANDAQ (28.11.2026): a file sent as a reply keeps the reply on its row, before its first packet goes: each
    // offer of it tells the group the reply (0x45, offerSentBlock), a file that waits for the group too.
    if ([OCTFileReplyPacket isReplyHeader:replyHeader]) {
        [self takeGroupFileReplyHeader:replyHeader forMessage:message];
    }

    // KHANDAQ: don't push media into a group nobody in it can get it from (it would sit at 0% then
    // "Upload Failed", or show as sent and reach nobody). Gate on the group as a text is gated
    // (OCTGroupIsReadyToSend: a peer confirmed) — the chunk send broadcasts via the group mesh
    // (tox_group_send_custom_packet), which does NOT require a peer with a direct online status;
    // requiring an "online peer" here wrongly blocked media when peers were reachable but their
    // per-peer status read None. If not ready, queue as pending and let flushPendingGroupFileMessage
    // send it once somebody can get it.
    if (! [self isGroupReadyToSendForChat:chat]) {
        [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
            abstract.groupPendingSend = YES;
        }];
        OCTLogInfo(@"NGC group file queued — group not ready, will retry chat=%@", chat.uniqueIdentifier);
        // KHANDAQ (0.2.69, group message wakes): that is how a photo or a voice message to a small group whose members
        // are away goes, so the away contacts wake now, as for a text that waits. A file wakes once in a run
        // (groupFileWakesSent): its first offer after the flush (offerSentBlock) wakes nobody again.
        __weak typeof(self) weakSelfForWake = self;
        dispatch_async(dispatch_get_main_queue(), ^{
            [weakSelfForWake wakeAwayContactsForGroupFileWithMsgIdHex:msgIdHex
                                                             fileName:fileName
                                                          groupNumber:groupNumber];
        });
        if (successBlock) {
            successBlock(message);
        }
        return;
    }

    [self setupFileTransferIfNeeded];

    __weak typeof(self) weakSelf = self;
    __weak OCTMessageAbstract *weakMessage = message;
    // On the main queue, as the completion below.
    void (^offered)(void) = offeredBlock == nil ? nil : ^{
        if (! chat.isInvalidated && ! message.isInvalidated) {
            offeredBlock(message);
        }
    };

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): it goes with its signature.
    [self prepareOwnFileSignatureOfRow:message groupNumber:groupNumber];
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): its packets say the time of its row.
    [self.fileTransfer sendFileAtPath:filePath
                          groupNumber:groupNumber
                             msgIdHex:msgIdHex
                               sentAt:message.dateInterval
                              offered:offered
                             progress:^(float progress) {
                                 __strong typeof(weakSelf) self = weakSelf;
                                 __strong OCTMessageAbstract *strongMessage = weakMessage;

                                 if (! self || ! strongMessage) {
                                     return;
                                 }

                                 OCTRealmManager *realm = [self.dataSource managerGetRealmManager];
                                 [realm updateObject:strongMessage.messageFile withBlock:^(OCTMessageFile *file) {
                                     file.groupTransferProgress = progress;
                                 }];
                                 [realm updateObject:strongMessage withBlock:^(OCTMessageAbstract *abstract) {
                                     abstract.dateInterval = abstract.dateInterval;
                                 }];
                             }
                           completion:^(BOOL success, NSError *sendError) {
                               __strong typeof(weakSelf) self = weakSelf;

                               if (! self) {
                                   return;
                               }

                               OCTRealmManager *realm = [self.dataSource managerGetRealmManager];

                               if (chat.isInvalidated || message.isInvalidated) {
                                   // The chat, and its messages, were removed while the file was sent:
                                   // nothing is left to mark, to queue it in or to tell about it.
                                   return;
                               }

                               if (success) {
                                   // KHANDAQ (02.12.2026, MED-12): the person may cancel it after its last packet
                                   // went and before this came to the main thread: it stays cancelled, not sent.
                                   [realm updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
                                       if (file.fileType == OCTMessageFileTypeCanceled) {
                                           return;
                                       }
                                       file.fileType = OCTMessageFileTypeReady;
                                       file.groupTransferProgress = 1.0f;
                                       file.isDelivered = YES;
                                   }];
                                   [realm updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
                                       abstract.groupPendingSend = NO;
                                       abstract.dateInterval = abstract.dateInterval;
                                   }];
                                   // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place its send kept goes.
                                   [self dropOwnSendPlaceOfGroupFile:message chat:chat];

                                   [self scheduleHistSyncBroadcastForGroupNumber:groupNumber];

                                   if (successBlock) {
                                       successBlock(message);
                                   }
                                   return;
                               }

                               // Called off by the person: it is not queued again, however the group is. By the
                               // transfer's code of a cancel only, as the queue's flush reads it: toxcore's refusal for
                               // want of permission has the same number (4 of kOCTToxErrorDomain), and taken for a
                               // cancel it left the file "loading" for good, neither marked as not sent nor queued.
                               if (([sendError.domain isEqualToString:kOCTNgcGroupFileTransferErrorDomain] &&
                                    sendError.code == OCTNgcGroupFileTransferErrorCancelled) ||
                                   message.messageFile.fileType == OCTMessageFileTypeCanceled) {
                                   if (failureBlock) {
                                       failureBlock(sendError);
                                   }
                                   return;
                               }

                               // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its members all left in the middle
                               // of it: it waits for one, whoever is in the group by the time this runs.
                               if (OCTGroupFileSendFoundNoMember(sendError)) {
                                   [self waitForMemberWithGroupFile:message chat:chat];
                                   dispatch_async(dispatch_get_main_queue(), ^{
                                       [weakSelf wakeAwayContactsForGroupFileWithMsgIdHex:msgIdHex
                                                                                 fileName:fileName
                                                                              groupNumber:groupNumber];
                                   });

                                   if (successBlock) {
                                       successBlock(message);
                                   }
                                   return;
                               }

                               // KHANDAQ: re-queue (not fail) when nobody in the group can get the file
                               // now — the pending queue sends it once somebody can. (Sends to a group
                               // with a peer confirmed that still fail fall through to the
                               // genuine-failure path below.)
                               if (! [self isGroupReadyToSendForChat:chat]) {
                                   [realm updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
                                       abstract.groupPendingSend = YES;
                                   }];
                                   [realm updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
                                       file.fileType = OCTMessageFileTypeLoading;
                                       file.groupTransferProgress = 0.0f;
                                   }];
                                   OCTLogInfo(@"NGC group file queued (not ready) chat=%@", chat.uniqueIdentifier);
                                   // KHANDAQ (0.2.69, group message wakes): it waits now, and the away contacts wake,
                                   // unless its first offer woke them already (groupFileWakesSent).
                                   dispatch_async(dispatch_get_main_queue(), ^{
                                       [weakSelf wakeAwayContactsForGroupFileWithMsgIdHex:msgIdHex
                                                                                 fileName:fileName
                                                                              groupNumber:groupNumber];
                                   });

                                   if (successBlock) {
                                       successBlock(message);
                                   }
                                   return;
                               }

                               [realm updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
                                   file.fileType = OCTMessageFileTypeCanceled;
                               }];

                               if (failureBlock) {
                                   failureBlock(sendError ?: [NSError errorWithDomain:kOCTNgcGroupFileTransferErrorDomain
                                                                                code:OCTNgcGroupFileTransferErrorSendFailed
                                                                            userInfo:nil]);
                               }
                           }];
}

- (nullable NSArray<NSString *> *)addHeldGroupCaptionWithParts:(NSArray<NSString *> *)parts toChat:(OCTChat *)chat
{
    NSParameterAssert(parts);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (parts.count == 0 || chat.isInvalidated) {
        return nil;
    }
    for (NSString *part in parts) {
        if (part.length == 0 || [part lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTToxGroupMaxMessageLength) {
            return nil;
        }
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSMutableArray<NSString *> *identifiers = [NSMutableArray arrayWithCapacity:parts.count];

    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rows of a caption, j from 0, are dated 1 + j ms after the
    // row of its file, as Android dates them (captionFirstTimestamp), however long after it they are written; the
    // first marked as the caption, in one write.
    NSNumber *fileMs = nil;
    if (chat.uniqueIdentifier.length > 0) {
        @synchronized (self.ownGroupFileMs) {
            fileMs = self.ownGroupFileMs[chat.uniqueIdentifier];
        }
    }
    const int64_t firstMs = fileMs != nil ? fileMs.longLongValue + 1
                                          : OCTGroupRowMs([[NSDate date] timeIntervalSince1970]);
    NSArray<OCTMessageAbstract *> *rows = [realmManager addOwnGroupCaptionTexts:parts chat:chat firstMs:firstMs];

    for (OCTMessageAbstract *row in rows) {
        if (row.uniqueIdentifier.length == 0) {
            break;
        }
        [self autoDeleteOwnGroupMessage:row inChat:chat sendEnd:NO];
        // Held as it is written: no flush runs on this queue before it is.
        @synchronized (self.heldGroupMessageIds) {
            [self.heldGroupMessageIds addObject:row.uniqueIdentifier];
        }
        [identifiers addObject:row.uniqueIdentifier];
    }

    // The next text or file of ours goes after them.
    void (^written)(OCTChat *, int64_t) = self.groupOwnRowsWritten;
    if (identifiers.count > 0 && written) {
        written(chat, firstMs + (int64_t)rows.count - 1);
    }

    return identifiers.count > 0 ? identifiers : nil;
}

- (void)releaseHeldGroupMessagesWithIdentifiers:(NSArray<NSString *> *)identifiers inChat:(OCTChat *)chat
{
    [self releaseHeldGroupMessagesWithIdentifiers:identifiers inChat:chat wakeAway:YES];
}

- (void)releaseHeldGroupMessagesWithIdentifiers:(NSArray<NSString *> *)identifiers
                                         inChat:(OCTChat *)chat
                                       wakeAway:(BOOL)wakeAway
{
    NSParameterAssert(identifiers);
    NSParameterAssert(chat);

    NSMutableArray<NSString *> *released = [NSMutableArray arrayWithCapacity:identifiers.count];
    @synchronized (self.heldGroupMessageIds) {
        for (NSString *identifier in identifiers) {
            if ([self.heldGroupMessageIds containsObject:identifier]) {
                [self.heldGroupMessageIds removeObject:identifier];
                [released addObject:identifier];
            }
        }
    }

    if (released.count == 0 || chat.isInvalidated || chat.groupNumber < 0) {
        return;
    }

    [self flushPendingGroupMessagesForChat:chat];

    if (! wakeAway) {
        return;
    }

    // As a text sent now: woken for as it goes, or as it begins to wait (-sendMessageToChat:...).
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    for (NSString *identifier in released) {
        OCTMessageAbstract *row = (OCTMessageAbstract *)[realmManager objectWithUniqueIdentifier:identifier
                                                                                         class:[OCTMessageAbstract class]];
        NSString *text = row.messageText.text;
        if (row == nil || row.isInvalidated || text.length == 0) {
            continue;
        }
        if (row.groupPendingSend) {
            [self wakeAwayContactsForWaitingGroupText:text groupNumber:groupNumber];
        }
        else {
            [self wakeAwayContactsForGroupTextWithMessageId:(uint32_t)row.messageText.messageId
                                                       text:text
                                                groupNumber:groupNumber];
        }
    }
}

- (BOOL)isGroupMessageHeld:(OCTMessageAbstract *)message
{
    NSString *identifier = message.uniqueIdentifier;
    if (identifier.length == 0) {
        return NO;
    }
    @synchronized (self.heldGroupMessageIds) {
        return [self.heldGroupMessageIds containsObject:identifier];
    }
}

- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat leaveGroup:(BOOL)leaveGroup
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): Delete of a group we are a member of stops its files
    // and tells their senders before it leaves (-deleteGroupInChat:), and comes back here without leaveGroup for the
    // rest; a second Delete while the first waits does nothing more.
    const BOOL filesStoppedBefore = [self.groupChatsBeingDeleted containsObject:chat.uniqueIdentifier];
    if (leaveGroup && removeChat && chat.groupNumber >= 0) {
        if (! filesStoppedBefore) {
            [self deleteGroupInChat:chat];
        }
        return;
    }

    if (leaveGroup && chat.groupNumber >= 0) {
        [self leaveGroupWithNumber:(OCTToxGroupNumber)chat.groupNumber partMessage:nil error:nil];
    }

    if (! removeChat) {
        // KHANDAQ (tester 21.11, 8256/8261): a cleared history stays cleared. The members serve their last 130 minutes
        // at every join and the sync takes records up to 200 minutes old: those messages are remembered as deleted.
        NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND dateInterval > %@",
                                  chat.uniqueIdentifier,
                                  @([[NSDate date] timeIntervalSince1970] - kOCTGroupClearedWindowSec)];
        RLMResults *recent = [[[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class]
                                                                               predicate:predicate]
                              sortedResultsUsingKeyPath:@"dateInterval" ascending:YES];
        NSMutableArray<OCTMessageAbstract *> *messages = [NSMutableArray arrayWithCapacity:recent.count];

        for (OCTMessageAbstract *message in recent) {
            [messages addObject:message];
        }

        [self recordDeletedGroupMessages:messages inChat:chat];
    }

    // KHANDAQ (16.12.2026): the files of its messages go with them, and with the group the folder its members' files
    // came into. Nothing took them: the sweep of files (scheduleFilesCleanup) passes over the folder "group", so a
    // group deleted, or its history cleared, left every photo, video and file of it on the device.
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *folder = removeChat ? [self groupFilesDirectoryForChat:chat createIfNeeded:NO] : nil;
    NSPredicate *withFile = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile != nil",
                             chat.uniqueIdentifier];
    NSMutableArray<NSString *> *paths = [NSMutableArray array];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    for (OCTMessageAbstract *message in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:withFile]) {
        // KHANDAQ (MED-16): their senders were told already when Delete stopped the files (-deleteGroupInChat:).
        [self stopGroupFileOfClearedMessage:message inChat:chat now:now tells:! filesStoppedBefore];
        NSString *path = [message.messageFile filePath];
        if (path.length > 0) {
            [paths addObject:path];
        }
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a serve here of a member's file of the group to another member
    // ends, and the copies go once it ended, kOCTGroupClearedServesWaitSec at most, so that nothing of a file is read
    // after its copy goes; at once when none went.
    const NSUInteger servesEnded = chat.groupNumber >= 0
        ? [self.fileTransfer endTheirServesInGroupNumber:(uint32_t)chat.groupNumber]
        : 0;

    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 30): a group deleted, or left with its history deleted, takes its photo:
    // the state and the JPEG go with the chat's row, its asks, waits and counts here. A cleared history keeps it.
    NSString *photoChatId = removeChat ? chat.groupChatIdHex : nil;

    [realmManager removeAllMessagesInChat:chat removeChat:removeChat];

    if (servesEnded == 0) {
        [self removeGroupFilesAtPaths:paths folder:folder];
    }
    else {
        NSArray<NSString *> *copies = [paths copy];
        __weak typeof(self) weakSelf = self;
        [self.fileTransfer afterTheirServesEndWithin:kOCTGroupClearedServesWaitSec run:^(BOOL ended) {
            if (! ended) {
                OCTLogWarn(@"NGC group files: a serve of one did not end within %.0f s; the copies go all the same",
                           kOCTGroupClearedServesWaitSec);
            }
            [weakSelf removeGroupFilesAtPaths:copies folder:folder];
        }];
    }

    if ([OCTGroupPhoto isChatId:photoChatId]) {
        [self.groupPhotos forgetChatId:photoChatId];
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 28): the state of its member list goes the same way.
        [self.groupHiddenLists forgetChatId:photoChatId];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 21): and what the session keeps of its topics.
        [self.forumTopics forgetChatId:photoChatId];
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 74): and its moderation's entries, its asks and its waits.
        [self.groupModerations forgetChatId:photoChatId];
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and the founder's word for it.
        [self.groupFounderWord groupGoneChatId:photoChatId];
    }
}

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5, docs/LARGE-FILES.md section 5): Delete of a group we are a
/// member of. First, while a member alone can still be told: the files of the group stop as Clear history stops them
/// (-stopGroupFileOfClearedMessage:...), their senders told (STOP); a serve here of a member's file to another member
/// ends. Then the group is left and goes from this device with its rows and its files, once those STOPs went to
/// toxcore, or after kOCTGroupDeleteStopsWaitSec all the same: a leave that waits for its notice refuses every packet
/// to a member alone. At once when no STOP is to go. Main queue.
- (void)deleteGroupInChat:(OCTChat *)chat
{
    NSString *chatId = chat.uniqueIdentifier;
    const OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    [self.groupChatsBeingDeleted addObject:chatId];

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *withFile = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile != nil",
                             chatId];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSUInteger stops = 0;
    for (OCTMessageAbstract *message in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:withFile]) {
        if ([self stopGroupFileOfClearedMessage:message inChat:chat now:now tells:YES]) {
            stops++;
        }
    }
    [self.fileTransfer endTheirServesInGroupNumber:groupNumber];

    // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): a Leave of it that waits for its STOPs is waited for
    // too: its STOPs go before the group is left.
    const BOOL leaveWaits = [self.groupChatsBeingLeft containsObject:chatId];
    if ((stops == 0 && ! leaveWaits) || ! self.fileTransfer) {
        [self leaveAndRemoveGroupOfChatId:chatId groupNumber:groupNumber];
        return;
    }

    __weak typeof(self) weakSelf = self;
    [self.fileTransfer afterStopsGoWithin:kOCTGroupDeleteStopsWaitSec run:^(BOOL went) {
        if (! went) {
            OCTLogWarn(@"NGC delete group=%u: its STOPs did not go within %.0f s; it leaves all the same", groupNumber,
                       kOCTGroupDeleteStopsWaitSec);
        }
        [weakSelf leaveAndRemoveGroupOfChatId:chatId groupNumber:groupNumber];
    }];
}

/// KHANDAQ (MED-16): the rest of a Delete (-deleteGroupInChat:): the group is left while toxcore has it, and its chat
/// goes with its rows and its files, their senders not told again. A chat gone meanwhile leaves nothing. Main queue.
- (void)leaveAndRemoveGroupOfChatId:(NSString *)chatId groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:chatId class:[OCTChat class]];

    if (chat && ! chat.isInvalidated) {
        NSError *leaveError = nil;
        if (chat.groupNumber >= 0
            && ! [self leaveGroupWithNumber:(OCTToxGroupNumber)chat.groupNumber partMessage:nil error:&leaveError]) {
            // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 3): its chat goes all the same.
            OCTLogWarn(@"NGC delete group=%u: toxcore did not leave it: %ld", groupNumber, (long)leaveError.code);
        }
        [self removeAllMessagesInChat:chat removeChat:YES leaveGroup:NO];
    }
    else {
        OCTLogInfo(@"NGC delete group=%u: its chat went meanwhile", groupNumber);
    }

    [self.groupChatsBeingDeleted removeObject:chatId];
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of a history cleared or deleted here, by Android's rule
/// (#2475). A file of ours is called off, and the place its send kept goes, as Cancel takes it. A member's file that
/// still comes stops whatever its age, and one that waits for a tap stops when it was sent within
/// kOCTGroupClearedWindowSec, the rows the members could serve again: with `tells`, the members that send it are told
/// (STOP). An older one tells nobody, as a group may hold thousands. Whether a STOP was asked. Main queue.
- (BOOL)stopGroupFileOfClearedMessage:(OCTMessageAbstract *)message
                               inChat:(OCTChat *)chat
                                  now:(NSTimeInterval)now
                                tells:(BOOL)tells
{
    OCTMessageFile *file = message.isInvalidated ? nil : message.messageFile;
    NSString *msgIdHex = file.groupMsgIdHashHex;
    if (msgIdHex.length == 0 || ! chat || chat.isInvalidated) {
        return NO;
    }

    [self setupFileTransferIfNeeded];
    if ([message isOutgoing]) {
        [self.fileTransfer cancelSendForMsgIdHex:msgIdHex];
        [self dropOwnSendPlaceOfGroupFile:message chat:chat];
        return NO;
    }

    const BOOL comes = file.fileType == OCTMessageFileTypeLoading;
    const BOOL waitsWithinWindow = file.fileType == OCTMessageFileTypeWaitingConfirmation
                                   && message.dateInterval > now - kOCTGroupClearedWindowSec;
    if (! comes && ! waitsWithinWindow) {
        return NO;
    }
    if (! tells) {
        [self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber msgIdHex:msgIdHex];
        return NO;
    }

    [self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber
                                              msgIdHex:msgIdHex
                                         tellingAuthor:file.groupSenderPubkey
                                              fileSize:(uint64_t)MAX(file.fileSize, (OCTToxFileSize)0)];
    return YES;
}

/// KHANDAQ (16.12.2026): the files of the rows of a group that are gone, and the folder of a group that is gone with
/// all it holds (the files of its members, and what of one still came). Only inside the app's home
/// (removableFileAtPath:home:), and never a file a message left here holds: a row of another chat with the same file
/// keeps it.
- (void)removeGroupFilesAtPaths:(NSArray<NSString *> *)paths folder:(nullable NSString *)folder
{
    NSString *home = NSHomeDirectory();
    NSFileManager *fileManager = [NSFileManager defaultManager];
    const BOOL folderGoes = [OCTSubmanagerGroupsImpl removableFileAtPath:folder home:home];
    NSString *inFolder = folderGoes ? [[folder stringByResolvingSymlinksInPath] stringByAppendingString:@"/"] : nil;
    NSMutableArray<NSString *> *files = [paths mutableCopy];

    if (folderGoes) {
        for (NSString *relative in [fileManager enumeratorAtPath:folder]) {
            NSString *path = [folder stringByAppendingPathComponent:relative];
            BOOL isDirectory = NO;
            if ([fileManager fileExistsAtPath:path isDirectory:&isDirectory] && ! isDirectory) {
                [files addObject:path];
            }
        }
    }

    BOOL folderHoldsAFile = NO;
    for (NSString *path in files) {
        if (! [OCTSubmanagerGroupsImpl removableFileAtPath:path home:home]) {
            continue;
        }
        NSString *resolved = [path stringByResolvingSymlinksInPath];
        if ([self messageHoldsFileAtResolvedPath:resolved]) {
            folderHoldsAFile = folderHoldsAFile || (inFolder && [resolved hasPrefix:inFolder]);
            continue;
        }
        [fileManager removeItemAtPath:resolved error:nil];
    }

    if (folderGoes && ! folderHoldsAFile) {
        [fileManager removeItemAtPath:[folder stringByResolvingSymlinksInPath] error:nil];
    }
}

/// Whether a message left here holds the file at this path, its links resolved: found by the file's name, as the
/// sweep of files finds it (its stored path has one of three forms), then by its whole path.
- (BOOL)messageHoldsFileAtResolvedPath:(NSString *)resolved
{
    NSString *name = [resolved lastPathComponent];
    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"internalFilePath ENDSWITH %@ OR internalFilePath == %@",
                              [@"/" stringByAppendingString:name], name];
    for (OCTMessageFile *file in [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageFile class]
                                                                                  predicate:predicate]) {
        if ([[[file filePath] stringByResolvingSymlinksInPath] isEqualToString:resolved]) {
            return YES;
        }
    }
    return NO;
}

- (NSUInteger)removeGroupSystemMessagesInChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    return [[self.dataSource managerGetRealmManager] removeGroupSystemMessagesInChat:chat];
}

- (NSUInteger)groupSystemMessageCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    return [[self.dataSource managerGetRealmManager] groupSystemMessageCountForChat:chat];
}

- (BOOL)isGroupMessageAuthorVerified:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    // Only a relayed row has an authorship question to answer: a live one was authenticated by the
    // transport when it arrived, and a system message has no claimed author at all.
    if (message == nil || chat == nil || ! message.groupHistorySync || message.groupSystemMessage) {
        return NO;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 5 and 11): a file keeps the signature of its
    // author only once it verified over the record of that file, the author's key in the group and the row's own file:
    // its id, time, size, hash, name and tail. A bad hash of its bytes drops it.
    OCTMessageFile *messageFile = message.messageFile;
    if (messageFile != nil) {
        return messageFile.fileSig.length == kOCTNgcHistSigSignatureSize && messageFile.groupSenderPubkey.length > 0;
    }

    OCTMessageText *messageText = message.messageText;
    if (messageText.text.length == 0 || messageText.groupSenderPubkey.length == 0) {
        // Rows inserted before schema 42 have no frozen author, so nothing can be checked against
        // them. They stay unproved rather than being quietly credited.
        return NO;
    }

    if (chat.groupChatIdHex.length == 0 || self.signedHistory == nil) {
        return NO;
    }

    // KHANDAQ (inbox #65, 29.11.2026): by its author, message id and exact text, not its time. The time
    // a relayed row came with is the time the member relaying it received it, never the one the author
    // signed, so the author's signed copy did not prove it (OCTNgcSignedHistory, verdictCoversText).
    return [self.signedHistory isAuthorVerifiedForGroupId:chat.groupChatIdHex
                                                messageId:messageText.messageId
                                             authorPubHex:messageText.groupSenderPubkey
                                                     text:messageText.text];
}

/// KHANDAQ (inbox #72, K-01): whether the author's live copy proved this relayed text
/// (-proveRelayedGroupTextInChat:...): by its author, its message id and its exact words. Not a signature, so not
/// -isGroupMessageAuthorVerified:inChat:, which the report of a message names the author by.
- (BOOL)isGroupMessageAuthorProvedByLiveCopy:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    OCTMessageText *messageText = message.messageText;
    if (messageText.text.length == 0 || messageText.groupSenderPubkey.length == 0
        || chat.groupChatIdHex.length == 0 || self.signedHistory == nil) {
        return NO;
    }

    return [self.signedHistory isAuthorProvedByLiveCopyForGroupId:chat.groupChatIdHex
                                                       messageId:(uint32_t)messageText.messageId
                                                    authorPubHex:messageText.groupSenderPubkey
                                                            text:messageText.text];
}

- (BOOL)isGroupMessageAttributable:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    // A live row and a system message are outside the question, exactly as for verification.
    if (message == nil || chat == nil || ! message.groupHistorySync || message.groupSystemMessage) {
        return YES;
    }

    // KHANDAQ (inbox #74, spec B3): a relayed row under a key we have had in the group names no member: no member but us
    // ever had that key, and every member saw it, so anybody can put it on a record. Ours are only the texts the ledger
    // of what we sent proves, and those are our own rows, not rows of the history (OCTRealmManager
    // -addGroupOwnRelayedMessageWithText:...). Every other key goes on below as before.
    NSString *claimedAuthorHex = message.messageText.groupSenderPubkey.length > 0
        ? message.messageText.groupSenderPubkey
        : message.messageFile.groupSenderPubkey;
    if ([self isOwnGroupKeyHex:claimedAuthorHex inChat:chat]) {
        return NO;
    }

    if ([self isGroupMessageAuthorVerified:message inChat:chat]) {
        return YES;
    }

    // KHANDAQ (re-review 2026-08-22, KQ-03): text OR file.
    //
    // Only the text row was consulted at first, which left the easier case open: a FILE record can
    // never carry a signature (the 0x03 packet has no signed form), so a stale-key author's file row
    // is the cheapest thing in the protocol to put somebody else's name on. Its frozen author lives
    // on messageFile, not messageText.
    NSString *authorPubHex = message.messageText.groupSenderPubkey;
    if (authorPubHex.length == 0) {
        authorPubHex = message.messageFile.groupSenderPubkey;
    }
    if (authorPubHex.length == 0 || chat.groupChatIdHex.length == 0) {
        // No frozen author to reason about (pre-schema-42 rows): unchanged behaviour.
        return YES;
    }

    // KHANDAQ (22.12.2026, K-01, rule 28): a group left with its history (docs/GROUP-SETTINGS.md section 8) has no group
    // number (-1), and it no longer stops the question here: the rows of such a group nobody proved showed under the name
    // the relaying member put on them. Every proof below is kept by the group's ID, which the chat of a group left keeps,
    // so a row proved while we were in the group keeps its name.
    if (self.signedHistory == nil) {
        return YES;
    }

    // KHANDAQ (05.12.2026, K-01, docs/DESIGN-history-new-members.md rule 28): a relayed row names its author only once
    // something proved it: a signature over it (above), the author's live copy, or the author's own relayed copy (below).
    // An author who never announced a signing key (AcceptLegacy: an older client, or the desktop, which signs nothing)
    // used to keep the name the relaying member put on the row, which nothing proved; the desktop shows such a row as of
    // an author not confirmed, Android a file so, and now iOS too, whoever the author is. The decision of the K-01 gate
    // (OCTNgcHistoryDowngradeRendersAsClaimedAuthor, the policy shared with Android) is not asked here any more: the one
    // it named a row for without a proof was AcceptLegacy.
    // KHANDAQ (inbox #72, #88, K-01): the author's own copy proves the row, live or relayed by the author, as the signed
    // copy does above. A key that was ours never gets here: the check of our keys above comes first.
    OCTMessageFile *file = message.messageFile;
    return [self isGroupMessageAuthorProvedByLiveCopy:message inChat:chat]
        || (file != nil && [self.signedHistory isFileRowRelayedByAuthorForGroupId:chat.groupChatIdHex
                                                                     msgIdHashHex:file.groupMsgIdHashHex
                                                                     authorPubHex:file.groupSenderPubkey
                                                                            rowId:message.uniqueIdentifier]);
}

- (BOOL)isGroupPeerOnlineWithId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return NO;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;

    // KHANDAQ (QA live, F11): a member that said it is leaving is out of the group already.
    if ([self hasGroupLeaveNoticesForChatKey:chat.uniqueIdentifier]
            && [self isGroupPeerLeavingForChatKey:chat.uniqueIdentifier
                                           peerId:peerId
                                     publicKeyHex:[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil]
                                               at:[[NSDate date] timeIntervalSince1970]]) {
        return NO;
    }

    OCTToxConnectionStatus status = [tox groupPeerConnectionStatusForGroupNumber:groupNumber
                                                                          peerId:peerId
                                                                           error:nil];
    return status != OCTToxConnectionStatusNone;
}

/// KHANDAQ (24.12.2026, as MED-16 and GRP-28 rule 6 have it, and Android's group_peer_number_listed): whether toxcore
/// has confirmed the peer `peerId` of the group: it is one of the list of its members (tox_group_get_peerlist), which
/// the count of its members counts, read as numbers alone. toxcore finds by key a member it lists again, unconfirmed,
/// while it tries to reach them too, and gives them a connection and the role of a member; no packet reaches them
/// before their handshake.
- (BOOL)isGroupPeerConfirmedWithId:(uint32_t)peerId groupNumber:(OCTToxGroupNumber)groupNumber tox:(OCTTox *)tox
{
    return [[tox groupPeerIdsForGroupNumber:groupNumber error:nil] containsObject:@(peerId)];
}

- (NSTimeInterval)groupPeerLastSeenDateIntervalForPeerId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    return [[self.dataSource managerGetRealmManager] groupPeerLastSeenDateIntervalForChat:chat peerId:peerId];
}

- (int32_t)onlineGroupPeerCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return 0;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    int32_t onlineCount = 0;

    // KHANDAQ (QA-Live 14.11, F12): the members online besides you, as the desktop and Android count
    // them. toxcore lists you among the confirmed peers of the group (you are its peer 0, always
    // confirmed) and never reports your own connection as NONE, so you were always counted: with
    // everyone else offline the chat list read "1 online".
    NSError *selfPeerIdError = nil;
    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfPeerIdError];
    // KHANDAQ (QA live, F11): a member that said it is leaving is not online here, though toxcore lists it, and
    // as connected, until its exit.
    NSString *chatKey = chat.uniqueIdentifier;
    const BOOL anyLeaving = [self hasGroupLeaveNoticesForChatKey:chatKey];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];

    for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
        uint32_t peerId = [entry[@"peerId"] unsignedIntValue];

        if (! selfPeerIdError && peerId == selfPeerId) {
            continue;
        }

        if (anyLeaving && [self isGroupPeerLeavingForChatKey:chatKey
                                                      peerId:peerId
                                                publicKeyHex:[tox groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                               peerId:peerId
                                                                                                error:nil]
                                                          at:now]) {
            continue;
        }

        OCTToxConnectionStatus status = [tox groupPeerConnectionStatusForGroupNumber:groupNumber
                                                                              peerId:peerId
                                                                               error:nil];

        if (status != OCTToxConnectionStatusNone) {
            onlineCount++;
        }
    }

    return onlineCount;
}

- (NSString *)groupSelfPeerNameForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupStateQueriesGroupNotFound
                                     description:@"Group is not connected"
                                   failureReason:@"Invalid group number"];
        }
        return nil;
    }

    NSString *name = [[self.dataSource managerGetTox] groupSelfNameForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];

    if (name.length > 0) {
        return name;
    }

    return [self defaultGroupPeerName];
}

- (uint32_t)groupSelfPeerIdForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return 0;
    }

    return [[self.dataSource managerGetTox] groupSelfPeerIdForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
}

- (NSString *)groupSelfPublicKeyForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return nil;
    }

    return [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
}

/// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): the keys we had in the group before our key now.
- (NSArray<NSString *> *)groupEarlierSelfPublicKeysForChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated || ! chat.isGroup) {
        return @[];
    }
    return [self earlierSelfKeysInChatIdHex:chat.groupChatIdHex currentKey:[self groupSelfPublicKeyForChat:chat]];
}

/// The keys this profile had in the group of `chatIdHex` before `currentKey` (OCTGroupOwnKeys), in upper case and
/// sorted, so that two reads of the same keys compare equal; none without a key now.
- (NSArray<NSString *> *)earlierSelfKeysInChatIdHex:(nullable NSString *)chatIdHex
                                         currentKey:(nullable NSString *)currentKey
{
    if (currentKey.length == 0 || chatIdHex.length == 0) {
        return @[];
    }
    NSMutableArray<NSString *> *keys = [NSMutableArray array];
    for (NSString *key in [[self groupOwnKeys] previousKeysInChatIdHex:chatIdHex currentKey:currentKey]) {
        [keys addObject:key.uppercaseString];
    }
    [keys sortUsingSelector:@selector(compare:)];
    return keys;
}

- (BOOL)setGroupSelfPeerName:(NSString *)name forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSParameterAssert(name);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *peerName = [self defaultGroupPeerName];

    if (! [self prepareChatForGroupActivity:chat peerName:peerName error:error]) {
        return NO;
    }

    NSString *trimmed = [name stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];

    if (trimmed.length == 0) {
        trimmed = peerName;
    }
    else {
        // KHANDAQ (names, docs/NAMES.md §3.3): the core refuses an own name that breaks a rule; the screens never send
        // one. The name is checked as it was given, the check trimming its edges by the contract's rule: Foundation's
        // white space takes a zero-width space off the end, which the contract refuses. The profile's name, taken
        // when the name is empty, is announced as it is (§3.5).
        NSString *valid = OCTValidatedOwnName(name);

        if (! valid) {
            if (error) {
                *error = [NSError errorWithDomain:kOCTManagerErrorDomain
                                             code:OCTOwnNameErrorRefused
                                         userInfo:@{NSLocalizedDescriptionKey : @"The name breaks a rule of an own name"}];
            }
            return NO;
        }
        trimmed = [valid stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    }

    if (! [[self.dataSource managerGetTox] groupSelfSetName:trimmed
                                                groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                      error:error]) {
        return NO;
    }

    // KHANDAQ (tester 21.11, 8257): toxcore keeps your name of each group in the profile's save, and nothing saved the
    // profile after a rename: the next start loaded the name of before, and the members got that one from us again.
    // Saved now, on the main queue, as after a create or a leave.
    [self.dataSource managerSaveTox];
    // KHANDAQ (task 48, 24.12.2026): the name toxcore took, told to the open screens of the group at once: a row
    // tells a mention of us by the name its screen keeps, and reads no name of toxcore while it is drawn.
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupSelfNameChangedNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTGroupSelfNameChangedChatUniqueIdentifierKey: chat.uniqueIdentifier ?: @"",
        kOCTGroupSelfNameChangedNameKey: trimmed,
    }];
    return YES;
}

- (BOOL)cancelGroupFileTransferForMessage:(OCTMessageAbstract *)message error:(NSError **)error
{
    NSParameterAssert(message);

    if (! message.messageFile || message.messageFile.fileType != OCTMessageFileTypeLoading ||
        message.messageFile.groupMsgIdHashHex.length == 0) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:0
                                     userInfo:@{NSLocalizedDescriptionKey: @"No active group file transfer."}];
        }
        return NO;
    }

    NSString *msgIdHex = message.messageFile.groupMsgIdHashHex;

    if (msgIdHex.length == 0) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:0
                                     userInfo:@{NSLocalizedDescriptionKey: @"Missing transfer id."}];
        }
        return NO;
    }

    [self setupFileTransferIfNeeded];
    [self.fileTransfer cancelSendForMsgIdHex:msgIdHex];

    // KHANDAQ (task 14): ours, called off by the person, did not fail (OCTMessageFilePausedByUserCancel).
    BOOL ours = [message isOutgoing];
    [[self.dataSource managerGetRealmManager] updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeCanceled;
        file.groupTransferProgress = 0.0f;
        if (ours) {
            file.pausedBy = OCTMessageFilePausedByUserCancel;
        }
    }];
    // KHANDAQ (review 0.2.56): a queued file called off leaves the queue as well.
    [[self.dataSource managerGetRealmManager] updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.groupPendingSend = NO;
    }];
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and ours, the place its send kept. A place given meanwhile is
    // written on the main thread only for a file of ours still going, which this one is no more.
    if (ours) {
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *chat = [realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier class:[OCTChat class]];
        [self dropOwnSendPlaceOfGroupFile:message chat:chat];
    }

    return YES;
}

- (BOOL)sendGroupFileAgainForMessage:(OCTMessageAbstract *)message error:(NSError **)error
{
    NSParameterAssert(message);

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTMessageFile *messageFile = message.messageFile;
    NSString *msgIdHex = messageFile.groupMsgIdHashHex;
    // KHANDAQ (task 18, I8): a file of the second space goes again from the transfer's plain copy.
    NSString *filePath = [OCTSpaceFiles transferPathForPath:[messageFile filePath]];
    OCTChat *chat = message.chatUniqueIdentifier.length > 0
                    ? (OCTChat *)[realmManager objectWithUniqueIdentifier:message.chatUniqueIdentifier class:[OCTChat class]]
                    : nil;
    BOOL isDirectory = NO;

    if (! messageFile || messageFile.fileType != OCTMessageFileTypeCanceled || ! [message isOutgoing] ||
        msgIdHex.length == 0 || ! chat || ! chat.isGroup || chat.groupNumber < 0 || filePath.length == 0 ||
        ! [[NSFileManager defaultManager] fileExistsAtPath:filePath isDirectory:&isDirectory] || isDirectory) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:0
                                     userInfo:@{NSLocalizedDescriptionKey: @"No group file of ours to send again."}];
        }
        return NO;
    }

    if (! [self prepareChatForGroupActivity:chat peerName:[self defaultGroupPeerName] error:error] ||
        ! [self precheckCanSendInChat:chat error:error]) {
        return NO;
    }

    // It shows as going at once. It leaves no queue yet: the cancel is taken back first, below. It is no longer
    // called off (KHANDAQ, task 14).
    [realmManager updateObject:messageFile withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeLoading;
        file.groupTransferProgress = 0.0f;
        file.pausedBy = OCTMessageFilePausedByNone;
    }];
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.dateInterval = abstract.dateInterval;
    }];

    [self setupFileTransferIfNeeded];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __weak typeof(self) weakSelf = self;

    [self.fileTransfer resumeSendForMsgIdHex:msgIdHex resumed:^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || chat.isInvalidated || message.isInvalidated || messageFile.isInvalidated) {
            return;
        }

        // The send the cancel stopped has ended. One that went whole all the same stays as it went.
        if (messageFile.fileType == OCTMessageFileTypeReady || messageFile.isDelivered) {
            return;
        }

        // Its end may have marked the file called off again: it goes, through the queue of files that wait for the
        // group, as it was, with its id, its reply and its place in the conversation.
        OCTRealmManager *realm = [self.dataSource managerGetRealmManager];
        [realm updateObject:messageFile withBlock:^(OCTMessageFile *file) {
            file.fileType = OCTMessageFileTypeLoading;
            file.groupTransferProgress = 0.0f;
        }];
        [realm updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
            abstract.groupPendingSend = YES;
            abstract.dateInterval = abstract.dateInterval;
        }];

        if ([self isGroupReadyToSendForChat:chat]) {
            [self flushPendingGroupFileMessage:message chat:chat groupNumber:groupNumber];
        }
        else {
            OCTLogInfo(@"NGC group file %@ sent again waits for the group chat=%@",
                       [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : msgIdHex) lowercaseString],
                       chat.uniqueIdentifier);
        }
    }];

    return YES;
}

- (void)setGroupNotificationsSilent:(BOOL)silent forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [[self.dataSource managerGetRealmManager] setGroupNotificationsSilent:silent forChat:chat];
    // KHANDAQ (0.2.69, group message wakes): a muted group wakes us for nobody's message, and our 190/03 sets say so.
    [self scheduleGroupWakeBroadcast];
}

- (void)setPeerNotificationsSilent:(BOOL)silent peerId:(uint32_t)peerId forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [[self.dataSource managerGetRealmManager] setGroupPeerNotificationsSilent:silent peerId:peerId chat:chat];
    // KHANDAQ (0.2.69, group message wakes): a muted member wakes us no more, when it is one of our contacts.
    [self scheduleGroupWakeBroadcast];
}

- (OCTToxConnectionStatus)groupPeerConnectionStatusWithId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.isInvalidated || chat.groupNumber < 0) {
        return OCTToxConnectionStatusNone;
    }

    return [[self.dataSource managerGetTox] groupPeerConnectionStatusForGroupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                             peerId:peerId
                                                                              error:nil];
}

- (BOOL)isGroupMemberMutedWithPublicKeyHex:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    return [[self.dataSource managerGetRealmManager] isGroupMemberMutedWithPublicKeyHex:publicKeyHex chat:chat];
}

- (void)setGroupMemberMuted:(BOOL)muted publicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [[self.dataSource managerGetRealmManager] setGroupMemberMuted:muted publicKeyHex:publicKeyHex chat:chat];
    // KHANDAQ (0.2.69, group message wakes): a muted member wakes us no more, when it is one of our contacts.
    [self scheduleGroupWakeBroadcast];
}

- (void)groupMembersHiddenChanged
{
    id<OCTSubmanagerChats> chats = [(id)self.dataSource respondsToSelector:@selector(managerGetChats)]
        ? [self.dataSource managerGetChats] : nil;
    if ([chats isKindOfClass:[OCTSubmanagerChatsImpl class]]) {
        [(OCTSubmanagerChatsImpl *)chats refreshGroupHiddenMemberKeys];
    }
    // KHANDAQ (GRP-09): a hidden member wakes us no more, as a muted one (OCTSubmanagerChats.groupHiddenMemberKeys).
    [self scheduleGroupWakeBroadcast];
}

/// KHANDAQ (GRP-09): whether this device hides the messages of the member with this key (any case).
- (BOOL)isGroupMemberHiddenWithKey:(NSString *)memberKey
{
    // A data source of a test may have no chats submanager: then nobody is hidden.
    if (memberKey.length == 0 || ! [(id)self.dataSource respondsToSelector:@selector(managerGetChats)]) {
        return NO;
    }
    id<OCTSubmanagerChats> chats = [self.dataSource managerGetChats];
    return [chats respondsToSelector:@selector(isGroupMemberHidden:)] && [chats isGroupMemberHidden:memberKey];
}

- (void)setPrivateLastReadDateInterval:(NSTimeInterval)interval peerId:(uint32_t)peerId forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [[self.dataSource managerGetRealmManager] setGroupPeerPrivateLastReadDateInterval:interval peerId:peerId chat:chat];
}

- (void)markAllPrivateThreadsReadForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    [[self.dataSource managerGetRealmManager] markAllGroupPrivateThreadsReadForChat:chat
                                                                       dateInterval:[[NSDate date] timeIntervalSince1970]];
}

- (int32_t)unreadPrivateMessageCountForPeerId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    return [[self.dataSource managerGetRealmManager] unreadPrivateMessageCountForPeerId:peerId chat:chat];
}

- (int32_t)totalUnreadPrivateMessageCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *peerResults = [realmManager groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
    int32_t total = 0;

    if (peerResults.count == 0) {
        return total;
    }

    // KHANDAQ (task 48): one read of the group's private messages, counted by member here, instead of a read for each
    // member the group lists (unreadPrivateMessageCountForPeerId:inChat:), which the chat list made at every build of
    // every group, on the main thread. A member counts what that read counted: the messages the member wrote to us
    // alone (their number as the author and as the other end), after the later of the member's own read date and the
    // group's. The number goes to that read unsigned, so a number kept negative finds no message.
    const NSTimeInterval chatRead = chat.lastReadDateInterval;
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupPrivateMessage == YES AND dateInterval > %@",
                              chat.uniqueIdentifier, @(chatRead)];
    RLMResults *messages = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate];

    NSMutableDictionary<NSNumber *, NSMutableArray<NSNumber *> *> *datesByPeer = [NSMutableDictionary new];
    for (OCTMessageAbstract *message in messages) {
        const int32_t peerId = message.groupPrivatePeerId;
        if (peerId < 0 || message.groupSenderPeerId != peerId) {
            continue;
        }
        NSMutableArray<NSNumber *> *dates = datesByPeer[@(peerId)];
        if (! dates) {
            dates = [NSMutableArray new];
            datesByPeer[@(peerId)] = dates;
        }
        [dates addObject:@(message.dateInterval)];
    }

    for (OCTGroupPeer *peer in peerResults) {
        NSArray<NSNumber *> *dates = (peer.peerId < 0) ? nil : datesByPeer[@(peer.peerId)];
        if (dates.count == 0) {
            continue;
        }
        // The member's own read date as that read took it: the row under the key of their number.
        OCTGroupPeer *row = [realmManager groupPeerForChat:chat peerId:(uint32_t)peer.peerId];
        const NSTimeInterval lastRead = MAX(row ? row.privateLastReadDateInterval : 0, chatRead);
        for (NSNumber *date in dates) {
            if (date.doubleValue > lastRead) {
                total += 1;
            }
        }
    }

    return total;
}

- (BOOL)isGroupAtPeerCapacityForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    int32_t peerCount = [self peerCountForChat:chat];

    if (peerCount <= 0) {
        return NO;
    }

    int32_t limit = [self groupPeerLimitForChat:chat error:nil];

    if (limit <= 0) {
        limit = kOCTDefaultGroupPeerLimit;
    }

    return peerCount >= limit;
}

/**
 * What the screen shows: the group is reachable on the network. It does not say that a message sent
 * now reaches anybody (a group with nobody else in it counts): sending asks
 * -isGroupReadyToSendForChat: instead.
 */
- (BOOL)isGroupConnectedForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0) {
        return NO;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

    if (connectionStatus > 0) {
        return YES;
    }

    if ([self.dataSource managerIsToxConnected]) {
        uint32_t peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];

        if (peerCount >= 1) {
            return YES;
        }

        uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

        if (selfPeerId > 0) {
            return YES;
        }
    }

    return NO;
}

- (NSInteger)groupJoinAttemptForChat:(OCTChat *)chat
{
    // KHANDAQ (parity GRP-05): the refusals of the group in a row, while it is asked again by itself.
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    if ([self.groupJoinRefusals dueMsForChatIdHex:chatIdHex] < 0) {
        return 0;
    }

    return [self.groupJoinRefusals timesForChatIdHex:chatIdHex];
}

- (BOOL)isGroupJoinRetryRunningForChat:(OCTChat *)chat
{
    return [self.groupJoinRefusals dueMsForChatIdHex:[self joinRefusalChatIdHexForChat:chat]] >= 0;
}

- (BOOL)canKickPeerWithId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return NO;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];
    OCTToxGroupRole selfRole = [tox groupSelfRoleForGroupNumber:groupNumber error:nil];
    OCTToxGroupRole peerRole = [tox groupPeerRoleForGroupNumber:groupNumber peerId:peerId error:nil];

    return [self.class canKickPeerWithRole:peerRole selfRole:selfRole isSelfPeer:(peerId == selfPeerId)];
}

- (BOOL)kickPeerWithId:(uint32_t)peerId inChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (! [self canKickPeerWithId:peerId inChat:chat]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupKickPeerPermissions
                                     description:@"Cannot kick group peer"
                                   failureReason:@"Insufficient permissions"];
        }
        return NO;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    // KHANDAQ (inbox #50, 29.11.2026): toxcore calls back no removal of ours. gc_kick_peer drops the peer at its next
    // iteration with no exit and no moderation event (GC_EXIT_TYPE_NO_CALLBACK), and lists it until then, so the member
    // stayed among the members kept by key, offline, for good. It is out at once, as on the desktop
    // (Core::kickGroupPeer), and its key, read while toxcore has it, stays out until it joins the group again.
    NSString *publicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

    if (! [tox groupKickPeerWithId:peerId groupNumber:groupNumber error:error]) {
        return NO;
    }

    [self noteGroupPeerRemovedForChatKey:chat.uniqueIdentifier peerId:peerId publicKeyHex:publicKeyHex];
    [[self.dataSource managerGetRealmManager] forgetGroupMemberWithPublicKeyHex:publicKeyHex forChat:chat];
    // KHANDAQ (PRS-02, 12.5): what they asked goes with their row.
    if (publicKeyHex.length > 0) {
        [[self onlineSeenMembers] memberWithKey:publicKeyHex goneFromChat:chat.uniqueIdentifier];
    }
    // KHANDAQ (inbox #50, 29.11.2026): and off the record of joins, as a member that said it was leaving. toxcore keeps
    // the key saved, after a start too, and a saved key still on the record is a member who is away to the wakes of our
    // texts, files and reactions (-groupWakeMembersOfChat:...): they went to the member we removed. A join of the key
    // puts it back.
    [self forgetAnnouncedJoinForChat:chat pubkeyLower:publicKeyHex.lowercaseString];
    [self refreshPeersForChat:chat];

    return YES;
}

- (OCTToxGroupRole)peerRoleWithId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        OCTGroupPeer *peer = [[self.dataSource managerGetRealmManager] groupPeerForChat:chat peerId:peerId];
        return peer ? (OCTToxGroupRole)peer.peerRole : OCTToxGroupRoleUser;
    }

    return [[self.dataSource managerGetTox] groupPeerRoleForGroupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                 peerId:peerId
                                                                  error:nil];
}

- (BOOL)canSetPeerRole:(OCTToxGroupRole)role peerId:(uint32_t)peerId inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0 || role == OCTToxGroupRoleFounder) {
        return NO;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];
    OCTToxGroupRole selfRole = [tox groupSelfRoleForGroupNumber:groupNumber error:nil];
    OCTToxGroupRole peerRole = [self peerRoleWithId:peerId inChat:chat];

    return [self.class canSetPeerRole:role
                             peerRole:peerRole
                             selfRole:selfRole
                           isSelfPeer:(peerId == selfPeerId)];
}

- (BOOL)setPeerRole:(OCTToxGroupRole)role peerId:(uint32_t)peerId inChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (! [self canSetPeerRole:role peerId:peerId inChat:chat]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSetRolePermissions
                                     description:@"Cannot set group peer role"
                                   failureReason:@"Insufficient permissions"];
        }
        return NO;
    }

    BOOL result = [[self.dataSource managerGetTox] groupModSetRole:role
                                                            peerId:peerId
                                                       groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                             error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] setGroupPeerRole:role peerId:peerId chat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (void)refreshGroupMetadataForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    // Without a Tox, what a message to nil answered: nothing and zero.
    __block NSString *topic = nil;
    __block NSString *liveName = nil;
    __block NSString *password = nil;
    __block OCTToxGroupTopicLock topicLock = OCTToxGroupTopicLockEnabled;
    __block uint16_t peerLimit = 0;
    __block OCTToxGroupPrivacyState privacyState = OCTToxGroupPrivacyStatePublic;
    __block OCTToxGroupVoiceState voiceState = OCTToxGroupVoiceStateAll;

    // KHANDAQ (task 48, 24.12.2026): what toxcore holds of the group, read in one block of the tox queue: values of one
    // moment, which tox_iterate does not change between two of them, and one wait of the main thread for the queue, not
    // one a value. The Realm is written after the block: the tox queue takes no lock of the Realm.
    [tox performSyncBlockOnToxQueue:^{
        topic = [tox groupTopicForGroupNumber:groupNumber error:nil];
        // KHANDAQ (#15): pull the authoritative group name from toxcore so the chat list shows the real
        // name (e.g. "Gggg") instead of a stale placeholder / the topic (e.g. "11AE2E"). This also
        // repairs already-corrupted chats where the topic previously overwrote the name.
        liveName = [tox groupNameForGroupNumber:groupNumber error:nil];
        password = [tox groupPasswordForGroupNumber:groupNumber error:nil];
        topicLock = [tox groupTopicLockForGroupNumber:groupNumber error:nil];
        peerLimit = [tox groupPeerLimitForGroupNumber:groupNumber error:nil];
        privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:nil];
        voiceState = [tox groupVoiceStateForGroupNumber:groupNumber error:nil];
    }];

    // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6, and section 3, rule 2): before the group synced toxcore
    // holds its own defaults, public and 100, not the group's: what the profile has of who can join stays, and the
    // limit is not known. It wrote public and 100 over a group by invitation only.
    if (liveName.length == 0) {
        privacyState = (OCTToxGroupPrivacyState)chat.groupPrivacyState;
        peerLimit = 0;
    }

    // KHANDAQ (task 19A, PWR-02): in one write, and none when toxcore says what the profile has (seven writes before,
    // at every refresh of the peers).
    [realmManager updateGroupMetadataForChat:chat
                                       topic:topic
                                        name:liveName
                                    password:password
                            topicLockEnabled:(topicLock == OCTToxGroupTopicLockEnabled)
                                   peerLimit:peerLimit > 0 ? (int32_t)peerLimit : 0
                                privacyState:privacyState
                                  voiceState:voiceState];
}

- (OCTToxGroupRole)selfRoleInChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0) {
        return OCTToxGroupRoleUser;
    }

    return [[self.dataSource managerGetTox] groupSelfRoleForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
}

- (NSString *)groupTopicForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupTopic.length > 0) {
        return chat.groupTopic;
    }

    if (chat.groupNumber < 0) {
        return chat.groupName;
    }

    return [[self.dataSource managerGetTox] groupTopicForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
}

/**
 * KHANDAQ (inbox #25, 27.11): toxcore keeps a group's topic (its name here), password, topic lock, peer limit, privacy
 * and voice states and its members' roles in the profile, and nothing saved the profile after one of them changed
 * here. The change was in toxcore and in the Realm until the app was ended; after a restart toxcore loaded the profile
 * saved before it, and refreshGroupMetadataForChat wrote that older value over the Realm's: a group renamed a second
 * time went back to its first new name. A first rename stayed only because toxcore then had no topic to write over it.
 */
- (void)saveProfileAfterGroupStateChange
{
    [self.dataSource managerSaveTox];
}

- (BOOL)setGroupTopic:(NSString *)topic forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    NSString *sanitized = [self.class sanitizedGroupTopic:topic];

    if (sanitized.length == 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupTopicSetTooLong
                                     description:@"Cannot set group topic"
                                   failureReason:@"Topic is empty"];
        }
        return NO;
    }

    if (chat.groupNumber < 0) {
        [[self.dataSource managerGetRealmManager] updateGroupTopic:sanitized forChat:chat];
        return YES;
    }

    BOOL result = [[self.dataSource managerGetTox] groupSetTopic:sanitized
                                                    groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                          error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupTopic:sanitized forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (NSString *)groupPasswordForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupPassword.length > 0) {
        return chat.groupPassword;
    }

    if (chat.groupNumber < 0) {
        return nil;
    }

    return [[self.dataSource managerGetTox] groupPasswordForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
}

- (BOOL)setGroupPassword:(NSString *)password forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetPasswordGroupNotFound
                                     description:@"Cannot set group password"
                                   failureReason:@"Group is not connected"];
        }
        return NO;
    }

    NSString *sanitized = password.length > 0 ? [password stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]] : nil;
    BOOL result = [[self.dataSource managerGetTox] groupFounderSetPassword:sanitized
                                                               groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                     error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupPassword:sanitized forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (OCTToxGroupTopicLock)groupTopicLockForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0) {
        return chat.groupTopicLockEnabled ? OCTToxGroupTopicLockEnabled : OCTToxGroupTopicLockDisabled;
    }

    return [[self.dataSource managerGetTox] groupTopicLockForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
}

- (BOOL)setGroupTopicLock:(OCTToxGroupTopicLock)topicLock forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetTopicLockGroupNotFound
                                     description:@"Cannot set group topic lock"
                                   failureReason:@"Group is not connected"];
        }
        return NO;
    }

    BOOL result = [[self.dataSource managerGetTox] groupFounderSetTopicLock:topicLock
                                                               groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                     error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupTopicLockEnabled:(topicLock == OCTToxGroupTopicLockEnabled) forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (int32_t)groupPeerLimitForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupPeerLimit > 0) {
        return chat.groupPeerLimit;
    }

    if (chat.groupNumber < 0) {
        return kOCTDefaultGroupPeerLimit;
    }

    uint16_t limit = [[self.dataSource managerGetTox] groupPeerLimitForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];

    if (limit < 1) {
        return kOCTDefaultGroupPeerLimit;
    }

    return (int32_t)limit;
}

- (BOOL)setGroupPeerLimit:(int32_t)peerLimit forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (peerLimit < 1) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetPeerLimitFailSet
                                     description:@"Cannot set group peer limit"
                                   failureReason:@"Peer limit must be at least 1"];
        }
        return NO;
    }

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetPeerLimitGroupNotFound
                                     description:@"Cannot set group peer limit"
                                   failureReason:@"Group is not connected"];
        }
        return NO;
    }

    BOOL result = [[self.dataSource managerGetTox] groupFounderSetPeerLimit:(uint16_t)peerLimit
                                                               groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                     error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupPeerLimit:peerLimit forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (BOOL)canEditGroupTopicInChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    OCTToxGroupRole role = [self selfRoleInChat:chat];

    if (role == OCTToxGroupRoleObserver) {
        return NO;
    }

    if (role == OCTToxGroupRoleFounder || role == OCTToxGroupRoleModerator) {
        return YES;
    }

    return [self groupTopicLockForChat:chat error:nil] == OCTToxGroupTopicLockDisabled;
}

/// KHANDAQ (12.12.2026, docs/DESIGN-history-new-members.md rule 38; docs/GROUP-SETTINGS.md section 6, rule 6): whether
/// toxcore has the group's shared state: it gives a group a name with it, never an empty one (the desktop's
/// Core::groupWeAreIn asks the same). Before it, toxcore's settings of the group are its own defaults.
+ (BOOL)groupSyncedOnTox:(OCTTox *)tox groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (groupNumber == kOCTToxGroupNumberFailure) {
        return NO;
    }

    return [tox groupNameForGroupNumber:groupNumber error:nil].length > 0;
}

- (OCTToxGroupPrivacyState)groupPrivacyStateForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0) {
        return (OCTToxGroupPrivacyState)chat.groupPrivacyState;
    }

    OCTTox *tox = [self.dataSource managerGetTox];

    // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): before the group synced toxcore holds its own default,
    // public, which is no privacy of the group: not public then (rule 38 of DESIGN-history-new-members.md).
    if (! [OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:(OCTToxGroupNumber)chat.groupNumber]) {
        return OCTToxGroupPrivacyStatePrivate;
    }

    return [tox groupPrivacyStateForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
}

- (BOOL)isGroupSyncedForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.isInvalidated || chat.groupNumber < 0) {
        return NO;
    }

    return [OCTSubmanagerGroupsImpl groupSyncedOnTox:[self.dataSource managerGetTox]
                                         groupNumber:(OCTToxGroupNumber)chat.groupNumber];
}

- (int32_t)knownGroupPeerLimitForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (! [self isGroupSyncedForChat:chat]) {
        return 0;
    }

    return (int32_t)[[self.dataSource managerGetTox] groupPeerLimitForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
}

- (BOOL)setGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if ([self selfRoleInChat:chat] != OCTToxGroupRoleFounder) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetPrivacyStatePermissions
                                     description:@"Cannot set group privacy state"
                                   failureReason:@"Only the founder can change privacy state"];
        }
        return NO;
    }

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetPrivacyStateGroupNotFound
                                     description:@"Cannot set group privacy state"
                                   failureReason:@"Group is not connected"];
        }
        return NO;
    }

    BOOL result = [[self.dataSource managerGetTox] groupFounderSetPrivacyState:privacyState
                                                                  groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                        error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupPrivacyState:privacyState forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (OCTToxGroupVoiceState)groupVoiceStateForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);

    if (chat.groupNumber >= 0) {
        return [[self.dataSource managerGetTox] groupVoiceStateForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:error];
    }

    return (OCTToxGroupVoiceState)chat.groupVoiceState;
}

- (BOOL)setGroupVoiceState:(OCTToxGroupVoiceState)voiceState forChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if ([self selfRoleInChat:chat] != OCTToxGroupRoleFounder) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetVoiceStatePermissions
                                     description:@"Cannot set group voice state"
                                   failureReason:@"Only the founder can change voice state"];
        }
        return NO;
    }

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupFounderSetVoiceStateGroupNotFound
                                     description:@"Cannot set group voice state"
                                   failureReason:@"Group is not connected"];
        }
        return NO;
    }

    BOOL result = [[self.dataSource managerGetTox] groupFounderSetVoiceState:voiceState
                                                                 groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                       error:error];

    if (result) {
        [[self.dataSource managerGetRealmManager] updateGroupVoiceState:voiceState forChat:chat];
        [self saveProfileAfterGroupStateChange];
    }

    return result;
}

- (BOOL)startGroupLiveAudioForChat:(OCTChat *)chat error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:OCTSubmanagerGroupsErrorObserverCannotSend
                                     userInfo:@{NSLocalizedDescriptionKey: @"Group is not connected"}];
        }
        return NO;
    }

    [self setupLiveAudioIfNeeded];
    return [self.liveAudio startLiveCaptureForGroupNumber:(uint32_t)chat.groupNumber error:error];
}

- (void)stopGroupLiveAudio
{
    if (self.liveAudio) {
        [self.liveAudio stopLiveCapture];
    }
}

- (BOOL)isGroupLiveAudioActive
{
    return self.liveAudio != nil && self.liveAudio.isLiveCaptureActive;
}

- (BOOL)startGroupLiveVideoForChat:(OCTChat *)chat
                  remoteFrameBlock:(void (^ _Nullable)(UIImage * _Nullable frame))remoteFrameBlock
                   localFrameBlock:(void (^ _Nullable)(UIImage * _Nullable frame))localFrameBlock
                             error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    if (chat.groupNumber < 0) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:OCTSubmanagerGroupsErrorObserverCannotSend
                                     userInfo:@{NSLocalizedDescriptionKey: @"Group is not connected"}];
        }
        return NO;
    }

    [self setupLiveVideoIfNeeded];
    [self setupLiveAudioIfNeeded];
    [self.liveAudio prepareIncomingPlayback];

    const BOOL started = [self.liveVideo startLiveCaptureForGroupNumber:(uint32_t)chat.groupNumber
                                                       remoteFrameBlock:remoteFrameBlock
                                                        localFrameBlock:localFrameBlock
                                                                  error:error];
    return started;
}

- (void)stopGroupLiveVideo
{
    if (self.liveVideo) {
        [self.liveVideo stopLiveCapture];
    }
}

- (BOOL)isGroupLiveVideoActive
{
    return self.liveVideo != nil && self.liveVideo.isLiveCaptureActive;
}

- (void)setGroupLiveVideoHighQuality:(BOOL)highQuality forChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    (void)chat;

    if (self.liveVideo) {
        [self.liveVideo setHighQualityEnabled:highQuality];
    }
}

- (void)switchGroupLiveVideoCamera
{
    if (self.liveVideo) {
        [self.liveVideo switchCamera];
    }
}

- (BOOL)isGroupLiveVideoFrontCamera
{
    return self.liveVideo == nil || self.liveVideo.isUsingFrontCamera;
}

- (void)setGroupLiveVideoCameraEnabled:(BOOL)enabled
{
    if (self.liveVideo) {
        [self.liveVideo setCameraEnabled:enabled];
    }
}

- (BOOL)isGroupLiveVideoCameraEnabled
{
    return self.liveVideo == nil || self.liveVideo.isCameraEnabled;
}

- (void)showNextGroupLiveVideoSenderForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0 || ! self.liveVideo) {
        return;
    }

    [self.liveVideo showNextIncomingVideoPeerForGroupNumber:(uint32_t)chat.groupNumber];
}

- (BOOL)isGroupLiveVideoHighQuality
{
    return self.liveVideo != nil && self.liveVideo.isHighQualityEnabled;
}

- (OCTGroupLiveVideoIconState)groupLiveVideoIconStateForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0 || ! self.liveVideo) {
        return OCTGroupLiveVideoIconStateInactive;
    }

    const uint32_t groupNumber = (uint32_t)chat.groupNumber;

    if (self.liveVideo.isLiveCaptureActive && self.liveVideo.captureGroupNumber == groupNumber) {
        return OCTGroupLiveVideoIconStateActive;
    }

    if ([self.liveVideo hasRecentIncomingVideoForGroupNumber:groupNumber withinSeconds:2.0]) {
        return OCTGroupLiveVideoIconStateIncoming;
    }

    return OCTGroupLiveVideoIconStateInactive;
}

- (NSUInteger)recentIncomingGroupLiveVideoPeerCountForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0 || ! self.liveVideo) {
        return 0;
    }

    return [self.liveVideo recentIncomingVideoPeerCountForGroupNumber:(uint32_t)chat.groupNumber withinSeconds:5.0];
}

- (NSString *)primaryRecentIncomingGroupLiveVideoPeerNameForChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    if (chat.groupNumber < 0 || ! self.liveVideo) {
        return nil;
    }

    NSString *peerPublicKeyHex = [self.liveVideo primaryRecentIncomingVideoPeerPublicKeyHexForGroupNumber:(uint32_t)chat.groupNumber
                                                                                            withinSeconds:5.0];

    if (peerPublicKeyHex.length == 0) {
        return nil;
    }

    RLMResults *peers = [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];

    for (OCTGroupPeer *peer in peers) {
        if (peer.peerPublicKeyHex.length > 0 &&
            [peer.peerPublicKeyHex.lowercaseString isEqualToString:peerPublicKeyHex.lowercaseString]) {
            return peer.peerName.length > 0 ? peer.peerName : nil;
        }
    }

    return nil;
}

- (void)sendPrivateMessage:(NSString *)text
           toPeerPublicKey:(NSString *)peerPublicKeyHex
                    inChat:(OCTChat *)chat
              successBlock:(void (^)(OCTMessageAbstract *message))successBlock
              failureBlock:(void (^)(NSError *error))failureBlock
{
    NSParameterAssert(text);
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    // KHANDAQ (30.11.2026): a private text takes kOCTToxGroupMaxPrivateMessageLength bytes at most, a byte less than a
    // group message: a receiver released so far refuses one of TOX_GROUP_MAX_MESSAGE_LENGTH bytes without an ack, and
    // the link with the member stalls until toxcore drops them. It is refused here, whatever the member. (The private
    // composer splits long texts.)
    if ([text lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTToxGroupMaxPrivateMessageLength) {
        if (failureBlock) {
            failureBlock([OCTTox createErrorWithCode:OCTToxErrorGroupSendPrivateMessageTooLong
                                         description:@"Cannot send group private message"
                                       failureReason:@"Message is too long"]);
        }
        return;
    }

    NSString *recipientKey = peerPublicKeyHex.uppercaseString;
    NSError *notInGroup = [OCTTox createErrorWithCode:OCTToxErrorGroupSendPrivateMessagePeerNotFound
                                          description:@"Cannot send group private message"
                                        failureReason:@"The member is not in the group now"];

    if (recipientKey.length != 64) {
        if (failureBlock) {
            failureBlock(notInGroup);
        }
        return;
    }

    if (chat.groupNumber < 0) {
        if (failureBlock) {
            failureBlock([NSError errorWithDomain:@"OCTSubmanagerGroups" code:0 userInfo:@{NSLocalizedDescriptionKey: @"Group is not connected"}]);
        }
        return;
    }

    const OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block uint32_t peerId = 0;
    __block BOOL recipientFound = NO;
    __block BOOL recipientBlocked = NO;
    __block BOOL sent = NO;
    __block NSError *sendError = nil;

    // KHANDAQ (29.11.2026, P0): the member is looked up, checked and sent to in one block of the tox queue, the queue
    // tox_iterate runs on, so no member leaves or joins between the check and the send. A number found by the key
    // is sent to only once toxcore reads the same key back for it.
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        NSError *lookupError = nil;
        const uint32_t candidate = [tox groupPeerIdForPublicKeyHex:recipientKey groupNumber:groupNumber error:&lookupError];
        NSString *candidateKey = lookupError == nil
            ? [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:candidate error:nil]
            : nil;

        if (candidateKey.length == 0 || [candidateKey caseInsensitiveCompare:recipientKey] != NSOrderedSame) {
            return;
        }

        recipientFound = YES;
        peerId = candidate;

        if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {
            recipientBlocked = YES;
            return;
        }

        sent = [tox groupSendPrivateMessage:text
                                       type:OCTToxMessageTypeNormal
                                groupNumber:groupNumber
                                     peerId:peerId
                                      error:&sendError];
    }];

    if (! recipientFound) {
        OCTLogInfo(@"NGC private message not sent: the member is not in group %u now", groupNumber);

        if (failureBlock) {
            failureBlock(notInGroup);
        }
        return;
    }

    if (recipientBlocked) {
        if (failureBlock) {
            failureBlock([NSError errorWithDomain:@"OCTSubmanagerGroups" code:0 userInfo:@{NSLocalizedDescriptionKey: @"Peer is not available"}]);
        }
        return;
    }

    if (! sent) {
        if (failureBlock) {
            failureBlock(sendError ?: [NSError errorWithDomain:@"OCTSubmanagerGroups" code:0 userInfo:nil]);
        }
        return;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): toxcore gives a private message no id, so it takes one of ours: 4
    // random bytes, never all zero, the anchor of its end.
    uint32_t privateId = 0;
    while (privateId == 0) {
        privateId = arc4random();
    }
    // KHANDAQ (#55): counterparty of an OUTGOING private message is the RECIPIENT — freeze its stable
    // pubkey so the local copy threads under the right person across peer-id churn. KHANDAQ (29.11.2026): the key asked
    // for, which toxcore matched before the send; the number may be someone else's by the time it is read again.
    OCTMessageAbstract *message = [[self.dataSource managerGetRealmManager] addGroupPrivateMessageWithText:text
                                                                                                      type:OCTToxMessageTypeNormal
                                                                                                      chat:chat
                                                                                                    peerId:peerId
                                                                                                  peerName:nil
                                                                                            counterpartyId:peerId
                                                                                        counterpartyPubkey:recipientKey
                                                                                                 messageId:(OCTToxMessageId)privateId
                                                                                                isOutgoing:YES];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2 and 6.3a): under our own timer its end, of kind 3, goes right after it to
    // that member alone, private and lossless; toxcore hands it on after the text. It never goes again.
    [self autoDeleteOwnGroupMessage:message inChat:chat sendEnd:NO];
    NSData *privateEnd = [[self autoDeleteBook] groupEndPacketOfMessage:message inChat:chat];
    if (privateEnd) {
        [self sendAutoDeletePacket:privateEnd groupNumber:groupNumber peerKey:recipientKey peerId:@(peerId)];
    }

    if (successBlock) {
        successBlock(message);
    }
}

#pragma mark - A member to contacts

// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the key a group shows for a member is theirs in
// that group only (toxcore makes a key pair per group), so "Add to contacts" asks the member over the group's private
// channel to exchange IDs (packet 61) and they accept it as a contact request (packet 62, and a contact request that
// carries the nonce of the offer). The records live in OCTGroupContactStore.

- (OCTGroupContactStore *)groupContactStore
{
    return [[OCTGroupContactStore alloc] initWithRealmManager:[self.dataSource managerGetRealmManager]];
}

/// The group's chat id in lower case: the one the chat keeps, else toxcore's; nil when neither is known.
- (nullable NSString *)groupContactChatIdHexForChat:(OCTChat *)chat
{
    NSString *chatIdHex = chat.groupChatIdHex;
    if (chatIdHex.length != 64 && chat.groupNumber >= 0) {
        chatIdHex = [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
    }
    return chatIdHex.length == 64 ? chatIdHex.lowercaseString : nil;
}

- (nullable OCTGroupContactLink *)groupContactLinkForMemberPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSString *chatIdHex = chat.isGroup ? [self groupContactChatIdHexForChat:chat] : nil;
    if (chatIdHex == nil || memberPublicKeyHex.length != 64) {
        return nil;
    }
    OCTGroupContactLink *link = [[self groupContactStore] linkForMember:memberPublicKeyHex inGroup:chatIdHex];
    // A contact removed since is no contact: the member is offered "Add to contacts" again.
    if (link == nil || [[self.dataSource managerGetRealmManager] friendWithPublicKey:link.contactPublicKeyHex] == nil) {
        return nil;
    }
    return link;
}

- (nullable NSString *)contactPublicKeyForMemberPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    return [self groupContactLinkForMemberPublicKeyHex:memberPublicKeyHex inChat:chat].contactPublicKeyHex;
}

- (nullable NSString *)contactAddressForMemberPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    OCTGroupContactLink *link = [self groupContactLinkForMemberPublicKeyHex:memberPublicKeyHex inChat:chat];
    if (link == nil) {
        return nil;
    }
    // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §2): the contact's ID as their own screen copies it, which their
    // packet 161 keeps up to date, else the address of the exchange.
    NSString *known = [[self.dataSource managerGetRealmManager] friendWithPublicKey:link.contactPublicKeyHex].address;
    return known.length > 0 ? known : link.contactAddressHex;
}

- (BOOL)keptLinkWaitsForMemberPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSString *chatIdHex = chat.isGroup ? [self groupContactChatIdHexForChat:chat] : nil;
    if (chatIdHex == nil || memberPublicKeyHex.length != 64) {
        return NO;
    }
    OCTGroupContactClaim *record = [[self groupContactStore] recordForMember:memberPublicKeyHex inGroup:chatIdHex];
    if (! [OCTGroupMemberProof keptLineExists:record != nil confirmed:record.confirmed since:record.since]) {
        return NO;
    }
    // A claim goes with its contact: a contact removed since shows nothing.
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    return [realmManager friendWithPublicKey:record.contactPublicKeyHex.uppercaseString] != nil;
}

- (NSDictionary<NSString *, NSString *> *)contactPublicKeysByMemberPublicKeyHexInChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSString *chatIdHex = chat.isGroup ? [self groupContactChatIdHexForChat:chat] : nil;
    if (chatIdHex == nil) {
        return @{};
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSDictionary<NSString *, NSString *> *links = [[self groupContactStore] contactKeysByMemberInGroup:chatIdHex];
    NSMutableDictionary<NSString *, NSString *> *contacts = [NSMutableDictionary dictionaryWithCapacity:links.count];
    for (NSString *member in links) {
        // A contact removed since is no contact, as for contactPublicKeyForMemberPublicKeyHex:inChat:.
        if ([realmManager friendWithPublicKey:links[member]] != nil) {
            contacts[member.uppercaseString] = links[member];
        }
    }
    return contacts;
}

- (NSDictionary<NSString *, NSArray<NSString *> *> *)memberPublicKeysByChatIdHexForContactPublicKeyHex:(NSString *)contactPublicKeyHex
{
    NSParameterAssert(contactPublicKeyHex);
    NSString *contactKey = contactPublicKeyHex.uppercaseString;
    if (contactKey.length != 64 || [[self.dataSource managerGetRealmManager] friendWithPublicKey:contactKey] == nil) {
        return @{};
    }
    NSDictionary<NSString *, NSArray<NSString *> *> *linked = [[self groupContactStore] membersByGroupForContact:contactKey];
    NSMutableDictionary<NSString *, NSArray<NSString *> *> *members = [NSMutableDictionary dictionaryWithCapacity:linked.count];
    for (NSString *chatIdHex in linked) {
        NSMutableArray<NSString *> *keys = [NSMutableArray arrayWithCapacity:linked[chatIdHex].count];
        for (NSString *member in linked[chatIdHex]) {
            [keys addObject:member.uppercaseString];
        }
        members[chatIdHex.uppercaseString] = keys;
    }
    return members;
}

- (OCTGroupContactOfferResult)sendContactOfferToMemberWithPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);

    NSString *memberKey = memberPublicKeyHex.lowercaseString;
    NSString *chatIdHex = chat.isGroup ? [self groupContactChatIdHexForChat:chat] : nil;
    if (chatIdHex == nil || memberKey.length != 64) {
        return OCTGroupContactOfferResultFailed;
    }
    if ([self groupContactLinkForMemberPublicKeyHex:memberKey inChat:chat] != nil) {
        return OCTGroupContactOfferResultAlreadyContact;
    }
    NSString *nonceHex = [OCTGroupContactExchange randomNonceHex];
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];

    if (chat.groupNumber >= 0 && [self isGroupConnectedForChat:chat]) {
        OCTTox *tox = [self.dataSource managerGetTox];
        OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
        NSError *peerError = nil;
        uint32_t peerId = [tox groupPeerIdForPublicKeyHex:memberKey groupNumber:groupNumber error:&peerError];
        // KHANDAQ (24.12.2026): a member toxcore lists again, unconfirmed, is not online in the group, though toxcore
        // gives them a connection: the offer would fail, and waits for them below as for a member offline.
        if (peerError == nil && [self isGroupPeerConfirmedWithId:peerId groupNumber:groupNumber tox:tox]
            && [self isGroupPeerOnlineWithId:peerId inChat:chat]) {
            if (! OCTGroupContactSendPacket(tox, groupNumber, peerId, OCTGroupContactPacketKindOffer, nonceHex)) {
                return OCTGroupContactOfferResultFailed;
            }
            NSString *memberName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat] ?: @"";
            // One offer per member: a new one replaces the one before.
            [[self groupContactStore] savePendingOffer:[[OCTGroupContactPendingOffer alloc] initWithGroupChatIdHex:chatIdHex
                                                                                                memberPublicKeyHex:memberKey
                                                                                                        memberName:memberName
                                                                                                          nonceHex:nonceHex
                                                                                                            sentAt:now]];
            return OCTGroupContactOfferResultSent;
        }
    }

    // KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): a member who is not online in the group, or whom toxcore does not
    // list, is not asked now: the offer waits on disk, replacing one before, and goes by itself the first time they are
    // online there (sendWaitingContactOffersInChat:). Nothing is sent until then.
    NSString *memberName = [self knownMemberNameForPublicKeyHex:memberKey inChat:chat] ?: @"";
    [[self groupContactStore] savePendingOffer:[[OCTGroupContactPendingOffer alloc] initWithGroupChatIdHex:chatIdHex
                                                                                        memberPublicKeyHex:memberKey
                                                                                                memberName:memberName
                                                                                                  nonceHex:nonceHex
                                                                                                    sentAt:now
                                                                                                   waiting:YES]];
    return OCTGroupContactOfferResultMemberOffline;
}

- (BOOL)hasWaitingContactOfferToMemberWithPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSString *chatIdHex = chat.isGroup ? [self groupContactChatIdHexForChat:chat] : nil;
    if (chatIdHex == nil || memberPublicKeyHex.length != 64) {
        return NO;
    }
    OCTGroupContactPendingOffer *offer = [[self groupContactStore] pendingOfferToMember:memberPublicKeyHex
                                                                                inGroup:chatIdHex
                                                                                     at:[[NSDate date] timeIntervalSince1970]];
    // KHANDAQ (GRP-21): a silent offer of a key of ours that changed says nothing.
    return offer.waiting && ! offer.silent;
}

/// KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): the offers that wait in this group go to their members who are online
/// in it now, each with its own nonce; one that went is an ordinary pending offer from then on. The rest wait on.
- (void)sendWaitingContactOffersInChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated || ! chat.isGroup || chat.groupNumber < 0) {
        return;
    }
    NSString *chatIdHex = [self groupContactChatIdHexForChat:chat];
    if (chatIdHex == nil) {
        return;
    }
    OCTGroupContactStore *store = [self groupContactStore];
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSMutableArray<OCTGroupContactPendingOffer *> *waiting = [NSMutableArray array];
    for (OCTGroupContactPendingOffer *offer in [store pendingOffersInGroup:chatIdHex at:now]) {
        if (offer.waiting) {
            [waiting addObject:offer];
        }
    }
    if (waiting.count == 0 || ! [self isGroupConnectedForChat:chat]) {
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    for (OCTGroupContactPendingOffer *offer in waiting) {
        // A member who became a contact meanwhile (their own offer, a request by ID) is asked nothing more; the silent
        // offer of a key of ours that changed (GRP-21), and the one to an invited contact (GRP-23), go to a member who
        // is linked already, where a second accept finds its member linked.
        if (! offer.silent && [self groupContactLinkForMemberPublicKeyHex:offer.memberPublicKeyHex inChat:chat] != nil) {
            [store removePendingOfferToMember:offer.memberPublicKeyHex inGroup:chatIdHex];
            continue;
        }
        NSError *peerError = nil;
        uint32_t peerId = [tox groupPeerIdForPublicKeyHex:offer.memberPublicKeyHex groupNumber:groupNumber error:&peerError];
        if (peerError != nil || ! [self isGroupPeerOnlineWithId:peerId inChat:chat]) {
            continue;
        }
        // KHANDAQ (GRP-23): the offer made for an invited contact goes as an offer to a contact (63).
        if (! OCTGroupContactSendPacket(tox, groupNumber, peerId, offer.kind, offer.nonceHex)) {
            continue;
        }
        [store markWaitingOfferSentToMember:offer.memberPublicKeyHex inGroup:chatIdHex nonceHex:offer.nonceHex sentAt:now];
        OCTLogInfo(@"group contact offer that waited went: group=%u peer=%u", groupNumber, peerId);
    }
}

- (nullable NSString *)knownMemberNameForPublicKeyHex:(NSString *)memberPublicKeyHex inChat:(OCTChat *)chat
{
    NSParameterAssert(chat);
    NSString *memberKey = memberPublicKeyHex.lowercaseString;
    if (! chat.isGroup || chat.isInvalidated || memberKey.length != 64) {
        return nil;
    }
    NSString *selfKey = [self groupSelfPublicKeyForChat:chat];
    if (selfKey.length == 64 && [selfKey caseInsensitiveCompare:memberKey] == NSOrderedSame) {
        return nil;
    }
    // KHANDAQ (inbox #74, spec B4): nor for a key we had in the group before: that is you as well.
    if ([self isOwnGroupKeyHex:memberKey inChat:chat]) {
        return nil;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    // The members toxcore lists now, then the group's members this device keeps by key (inbox #50: the ones it does not
    // list now among them).
    NSString *listedName = nil;
    for (OCTGroupPeer *peer in [realmManager groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier]) {
        if (peer.peerPublicKeyHex.length == 64 && [peer.peerPublicKeyHex caseInsensitiveCompare:memberKey] == NSOrderedSame) {
            listedName = peer.peerName ?: @"";
            break;
        }
    }
    if (listedName.length > 0) {
        return listedName;
    }
    NSString *memberRowId = [NSString stringWithFormat:@"%@:%@", chat.uniqueIdentifier, memberKey];
    OCTGroupMember *kept = (OCTGroupMember *)[realmManager objectWithUniqueIdentifier:memberRowId class:[OCTGroupMember class]];
    if (kept != nil) {
        if (kept.name.length > 0) {
            return kept.name;
        }
        listedName = listedName ?: @"";
    }

    // The authors of the group's messages and files, and the other side of its private messages: the name kept with
    // their newest message. On an incoming row groupPrivatePeerPubkey is its author's key; on one of ours it is the
    // member we wrote to, and the name on it is our own, so it tells only that they are a member.
    // KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row of the history nobody confirmed
    // is not one of theirs here. The key it names is what the member who relayed it put there, so a key only such rows
    // name is nobody's (DESIGN-contact-ids.md section 3, case 4), and the name it came with names nobody.
    NSPredicate *theirs = [NSPredicate predicateWithFormat:
                           @"chatUniqueIdentifier == %@ AND (messageText.groupSenderPubkey ==[c] %@ OR messageFile.groupSenderPubkey ==[c] %@ OR groupPrivatePeerPubkey ==[c] %@)",
                           chat.uniqueIdentifier, memberKey, memberKey, memberKey];
    RLMResults<OCTMessageAbstract *> *messages = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:theirs]
                                                  sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    BOOL inHistory = NO;
    for (OCTMessageAbstract *message in messages) {
        if (message.groupHistorySync && ! [self isGroupMessageAttributable:message inChat:chat]) {
            continue;
        }
        inHistory = YES;
        if ([message isOutgoing]) {
            continue;
        }
        NSString *name = message.messageText.groupPeerName.length > 0 ? message.messageText.groupPeerName : message.messageFile.groupPeerName;
        if (name.length > 0) {
            return name;
        }
    }

    // Our offers to them, sent or waiting.
    NSString *chatIdHex = [self groupContactChatIdHexForChat:chat];
    OCTGroupContactPendingOffer *offer = chatIdHex != nil
        ? [[self groupContactStore] pendingOfferToMember:memberKey inGroup:chatIdHex at:[[NSDate date] timeIntervalSince1970]]
        : nil;
    if (offer.memberName.length > 0) {
        return offer.memberName;
    }
    return (listedName != nil || inHistory || offer != nil) ? @"" : nil;
}

/// The whole ID the exchange of a group brought, kept as the contact's own (DESIGN-contact-ids.md §1: the one learned
/// last replaces the one before).
- (void)keepContactAddressOfGroupExchange:(NSString *)addressHex
{
    id<OCTSubmanagerFriends> friends = [self.dataSource managerGetFriends];
    if ([friends isKindOfClass:[OCTSubmanagerFriendsImpl class]]) {
        [(OCTSubmanagerFriendsImpl *)friends keepContactAddressHex:addressHex];
    }
}

- (void)handleGroupContactPacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    // A length other than 54, or an address whose checksum does not hold, is dropped here.
    OCTGroupContactPacket *packet = [OCTGroupContactExchange parsePacket:data];
    if (packet == nil) {
        return;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *ownKey = tox.publicKey ?: @"";
    if ([packet.publicKeyHex caseInsensitiveCompare:ownKey] == NSOrderedSame) {
        return;
    }
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    NSString *chatIdHex = chat != nil ? [self groupContactChatIdHexForChat:chat] : nil;
    NSString *memberKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil].lowercaseString;
    if (chatIdHex == nil || memberKey.length != 64) {
        return;
    }

    // KHANDAQ (GRP-23): an offer to a contact (63) is an offer, read by the rules of section 13.
    BOOL linked = packet.kind != OCTGroupContactPacketKindAccept
        ? [self handleGroupContactOffer:packet chat:chat chatIdHex:chatIdHex groupNumber:groupNumber peerId:peerId memberKey:memberKey]
        : [self handleGroupContactAccept:packet chatIdHex:chatIdHex memberKey:memberKey];
    // KHANDAQ (inbox #90): the member is known as a contact now. One who was a contact already (by their ID, or through
    // another group, where NGC gives them another key) changes no row of a contact, and the screens of the group kept
    // their initials until its members changed: they read the members again now, and the contact's photo with them.
    if (linked) {
        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupPeersUpdatedNotification
                                                                      object:nil
                                                                    userInfo:@{kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier}];
    }
}

/// Whether we muted this member in the group: their offers are dropped as their messages ring nothing.
- (BOOL)isGroupContactSenderMutedWithKey:(NSString *)memberKey peerId:(uint32_t)peerId chat:(OCTChat *)chat
{
    // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): a member is muted by their key, listed or not.
    if (memberKey.length > 0) {
        return [[self.dataSource managerGetRealmManager] isGroupMemberMutedWithPublicKeyHex:memberKey chat:chat];
    }

    RLMResults *peers = [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
    for (OCTGroupPeer *peer in peers) {
        BOOL same = peer.peerPublicKeyHex.length > 0
            ? [peer.peerPublicKeyHex caseInsensitiveCompare:memberKey] == NSOrderedSame
            : (uint32_t)peer.peerId == peerId;
        if (same) {
            return peer.peerNotificationsSilent;
        }
    }
    return NO;
}

/// YES when the member is known as a contact now.
- (BOOL)handleGroupContactOffer:(OCTGroupContactPacket *)packet
                           chat:(OCTChat *)chat
                      chatIdHex:(NSString *)chatIdHex
                    groupNumber:(OCTToxGroupNumber)groupNumber
                         peerId:(uint32_t)peerId
                      memberKey:(NSString *)memberKey
{
    // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 7): nor one of a member hidden here.
    if ([self isGroupContactSenderMutedWithKey:memberKey peerId:peerId chat:chat] || [self isGroupMemberHiddenWithKey:memberKey]) {
        return NO;
    }
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSString *seenKey = [NSString stringWithFormat:@"%@|%@", chatIdHex, memberKey];
    NSNumber *seenAt = self.groupContactOffersSeenAt[seenKey];
    if (seenAt != nil && fabs(now - seenAt.doubleValue) < kOCTGroupContactOfferMinIntervalSec) {
        return NO;
    }
    self.groupContactOffersSeenAt[seenKey] = @(now);

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTGroupContactStore *store = [self groupContactStore];
    NSString *contactKey = packet.publicKeyHex;

    // KHANDAQ (#48 packet copies): toxcore may hand an offer over again later, also after a restart. One answered here
    // (declined, accepted, or answered at once below) or the one that waits as a request asks nothing again: no request,
    // and the one that waits keeps its card as it is. A contact hears the accept again, which changes nothing here: the
    // link and the address the first one kept stay as they are, and the member is still known as a contact.
    OCTGroupContactIncomingOffer *waiting = [store incomingOfferFromContact:contactKey];
    BOOL waits = waiting != nil && [waiting.groupChatIdHex caseInsensitiveCompare:chatIdHex] == NSOrderedSame
        && [waiting.memberPublicKeyHex caseInsensitiveCompare:memberKey] == NSOrderedSame
        && [waiting.nonceHex caseInsensitiveCompare:packet.nonceHex] == NSOrderedSame;
    if (waits || [store isOfferAnsweredFromMember:memberKey inGroup:chatIdHex nonceHex:packet.nonceHex]) {
        if ([realmManager friendWithPublicKey:contactKey] == nil) {
            return NO;
        }
        OCTGroupContactSendPacket([self.dataSource managerGetTox], groupNumber, peerId, OCTGroupContactPacketKindAccept, packet.nonceHex);
        return YES;
    }

    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): the ID of the offer is only what the member says it
    // is. A member linked to that contact already has proven it and hears the accept at once; for anyone else the contact
    // is asked first, and the accept waits for their yes: nothing goes to the member and nothing is shown.
    const BOOL contact = [realmManager friendWithPublicKey:contactKey] != nil;
    OCTGroupContactLink *link = [store linkForMember:memberKey inGroup:chatIdHex];
    const BOOL linked = link != nil && [link.contactPublicKeyHex caseInsensitiveCompare:contactKey] == NSOrderedSame;
    // KHANDAQ (GRP-23, section 13): an offer to a contact (63) is the offer of a contact; from a key that is no contact
    // it does nothing at all: no request card, no claim, no word to the screens, nothing sent.
    const OCTGroupMemberProofClaimActions actions = packet.kind == OCTGroupContactPacketKindOfferToContact
        ? [OCTGroupMemberProof actionsForOfferToContact:contact linked:linked]
        : [OCTGroupMemberProof actionsForEvent:OCTGroupMemberProofEventOffer
                                       contact:contact
                                        linked:linked
                                  offerMatches:NO
                                claimWithoutId:NO];
    if (actions & OCTGroupMemberProofClaimActionAcceptNow) {
        OCTGroupContactSendPacket([self.dataSource managerGetTox], groupNumber, peerId, OCTGroupContactPacketKindAccept, packet.nonceHex);
        // KHANDAQ (#48 packet copies): answered: a copy of it only hears the accept again.
        [store markOfferAnsweredFromMember:memberKey inGroup:chatIdHex nonceHex:packet.nonceHex at:now];
        if (actions & OCTGroupMemberProofClaimActionKeepId) {
            [store setAddressHex:packet.addressHex forLinkOfMember:memberKey inGroup:chatIdHex];
            [self keepContactAddressOfGroupExchange:packet.addressHex];
        }
        return YES;
    }
    if (actions & OCTGroupMemberProofClaimActionClaim) {
        NSString *claimName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat] ?: @"";
        OCTGroupContactClaim *claim = [[OCTGroupContactClaim alloc] initWithGroupChatIdHex:chatIdHex
                                                                        memberPublicKeyHex:memberKey
                                                                       contactPublicKeyHex:contactKey
                                                                         contactAddressHex:packet.addressHex
                                                                                memberName:claimName
                                                                                  nonceHex:packet.nonceHex
                                                                               acceptWaits:(actions & OCTGroupMemberProofClaimActionAcceptWaits) != 0
                                                                            madeByExchange:NO
                                                                                     since:now
                                                                                 confirmed:NO
                                                                                selfKeyHex:@""];
        if ([store saveClaim:claim at:now]) {
            [self askMemberClaimsOfContact:contactKey];
        }
        return NO;
    }
    if (! (actions & OCTGroupMemberProofClaimActionCard)) {
        return NO;
    }

    NSString *memberName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat] ?: @"";
    NSString *groupName = chat.groupName.length > 0
        ? chat.groupName
        : ([[self.dataSource managerGetTox] groupNameForGroupNumber:groupNumber error:nil] ?: @"");
    [store saveIncomingOffer:[[OCTGroupContactIncomingOffer alloc] initWithContactAddressHex:packet.addressHex
                                                                                    nonceHex:packet.nonceHex
                                                                              groupChatIdHex:chatIdHex
                                                                                   groupName:groupName
                                                                          memberPublicKeyHex:memberKey
                                                                                  memberName:memberName
                                                                                  receivedAt:now]];

    // An incoming contact request, where the requests by ID wait: one per key.
    NSPredicate *sameKey = [NSPredicate predicateWithFormat:@"publicKey ==[c] %@", contactKey];
    if ([realmManager objectsWithClass:[OCTFriendRequest class] predicate:sameKey].count > 0) {
        return NO;
    }
    OCTFriendRequest *request = [OCTFriendRequest new];
    request.publicKey = contactKey;
    request.message = OCTGroupContactLocalizedString(@"air_request_from_group_format", @"From the group «%@»", groupName);
    request.dateInterval = now;
    [realmManager addObject:request];
    return NO;
}

/// YES when the member is known as a contact now.
- (BOOL)handleGroupContactAccept:(OCTGroupContactPacket *)packet chatIdHex:(NSString *)chatIdHex memberKey:(NSString *)memberKey
{
    OCTGroupContactStore *store = [self groupContactStore];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSString *contactKey = packet.publicKeyHex;
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): an accept adds nobody: the ID in it is only what
    // the member says it is. Their request with the offer's nonce adds them; a contact already is asked first.
    OCTGroupContactPendingOffer *pending = [store pendingOfferToMember:memberKey inGroup:chatIdHex at:now];
    const BOOL offerMatches = pending != nil && ! pending.waiting
        && [pending.nonceHex caseInsensitiveCompare:packet.nonceHex] == NSOrderedSame;
    const BOOL contact = [[self.dataSource managerGetRealmManager] friendWithPublicKey:contactKey] != nil;
    OCTGroupContactLink *link = [store linkForMember:memberKey inGroup:chatIdHex];
    const BOOL linked = link != nil && [link.contactPublicKeyHex caseInsensitiveCompare:contactKey] == NSOrderedSame;
    OCTGroupContactClaim *record = [store recordForMember:memberKey inGroup:chatIdHex];
    const BOOL withoutId = contact && record != nil && record.contactAddressHex == nil
        && [record.contactPublicKeyHex caseInsensitiveCompare:contactKey] == NSOrderedSame;
    const OCTGroupMemberProofClaimActions actions = [OCTGroupMemberProof actionsForEvent:OCTGroupMemberProofEventAccept
                                                                                contact:contact
                                                                                 linked:linked
                                                                           offerMatches:offerMatches
                                                                         claimWithoutId:withoutId];
    if (actions & OCTGroupMemberProofClaimActionFillId) {
        // Their request came first: the whole ID fills what is kept, the contact's own once the member is linked.
        if ([store fillAddressHex:packet.addressHex ofContact:contactKey forMember:memberKey inGroup:chatIdHex filled:NULL]) {
            [self keepContactAddressOfGroupExchange:packet.addressHex];
            return YES;
        }
        return NO;
    }
    if (! (actions & OCTGroupMemberProofClaimActionTakeOffer)) {
        return NO;
    }
    // It counts only as the answer of this member, in this group, to the offer with this nonce that we sent them, and
    // only when it is the one that takes that offer.
    OCTGroupContactPendingOffer *offer = [store takePendingOfferToMember:memberKey inGroup:chatIdHex nonceHex:packet.nonceHex at:now];
    if (offer == nil) {
        return NO;
    }
    if (actions & OCTGroupMemberProofClaimActionKeepId) {
        [store setAddressHex:packet.addressHex forLinkOfMember:memberKey inGroup:chatIdHex];
        [self keepContactAddressOfGroupExchange:packet.addressHex];
        return YES;
    }
    if (actions & OCTGroupMemberProofClaimActionClaim) {
        OCTGroupContactClaim *claim = [[OCTGroupContactClaim alloc] initWithGroupChatIdHex:chatIdHex
                                                                        memberPublicKeyHex:memberKey
                                                                       contactPublicKeyHex:contactKey
                                                                         contactAddressHex:packet.addressHex
                                                                                memberName:offer.memberName
                                                                                  nonceHex:packet.nonceHex
                                                                               acceptWaits:NO
                                                                            madeByExchange:NO
                                                                                     since:now
                                                                                 confirmed:NO
                                                                                selfKeyHex:@""];
        if ([store saveClaim:claim at:now]) {
            [self askMemberClaimsOfContact:contactKey];
        }
    }
    return NO;
}

#pragma mark - The proof of a member (SEC-08, GRP-21)

/// Section 4: the questions about the claims of that contact go while they are online, once a connection.
- (void)askMemberClaimsOfContact:(NSString *)contactPublicKeyHex
{
    NSString *contactKey = contactPublicKeyHex.uppercaseString;
    if (contactKey.length != 64) {
        return;
    }
    OCTGroupContactStore *store = [self groupContactStore];
    [store pruneClaimsAt:[[NSDate date] timeIntervalSince1970]];
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTFriend *friend = [[self.dataSource managerGetRealmManager] friendWithPublicKey:contactKey];
    const BOOL online = friend != nil && ! friend.isInvalidated && friend.connectionStatus != OCTToxConnectionStatusNone;
    for (OCTGroupContactClaim *claim in [store claimsOfContact:contactKey]) {
        NSString *asked = [NSString stringWithFormat:@"%@|%@|%@", contactKey, claim.groupChatIdHex, claim.memberPublicKeyHex];
        if (! [OCTGroupMemberProof mayAskOnline:online
                            askedThisConnection:[self.memberQuestionsAsked containsObject:asked]
                                         linked:claim.confirmed]) {
            continue;
        }
        NSData *subject = [OCTGroupMemberProof subjectWithChatIdHex:claim.groupChatIdHex memberPublicKeyHex:claim.memberPublicKeyHex];
        NSData *question = subject != nil ? [OCTGroupMemberProof packetWithWhy:OCTGroupMemberProofWhyQuestion subject:subject] : nil;
        // One toxcore refused is asked at the next connection.
        if (question != nil && [tox sendLosslessPacketWithFriendNumber:friend.friendNumber bytes:question error:nil]) {
            [self.memberQuestionsAsked addObject:asked];
        }
    }
}

/// The groups toxcore holds for us: their chat ids to our keys in them, the one we have now first (section 5).
- (NSDictionary<NSString *, NSArray<NSString *> *> *)heldGroupsForMemberProof
{
    NSMutableDictionary<NSString *, NSArray<NSString *> *> *held = [NSMutableDictionary dictionary];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *groupChats = [OCTChat objectsInRealm:realmManager.realm where:@"isGroup == YES AND groupNumber >= 0"];
    for (OCTChat *chat in groupChats) {
        NSString *chatIdHex = [self groupContactChatIdHexForChat:chat];
        NSString *selfKey = [self groupSelfPublicKeyForChat:chat];
        if (chatIdHex == nil || selfKey.length != 64) {
            continue;
        }
        NSMutableArray<NSString *> *keys = [NSMutableArray arrayWithObject:selfKey];
        [keys addObjectsFromArray:[[self groupOwnKeys] previousKeysInChatIdHex:chatIdHex currentKey:selfKey].allObjects];
        held[chatIdHex] = keys;
    }
    return held;
}

/// A question about a member, or the answer of a contact to ours (packet 162 of why 03, 04 or 05).
- (void)tox:(OCTTox *)tox friendMemberProofPacket:(OCTGroupMemberProofPacket *)packet friendNumber:(OCTToxFriendNumber)friendNumber
{
    NSString *contactKey = [tox publicKeyFromFriendNumber:friendNumber error:nil].uppercaseString;
    if (contactKey.length != 64 || [[self.dataSource managerGetRealmManager] friendWithPublicKey:contactKey] == nil) {
        return;
    }
    if (packet.why == OCTGroupMemberProofWhyQuestion) {
        [self answerMemberQuestion:packet.subject ofContact:contactKey friendNumber:friendNumber];
        return;
    }
    [self contact:contactKey answeredSubject:packet.subject yes:packet.why == OCTGroupMemberProofWhyYes];
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and the founder's word it was asked for, if any.
    [self.groupFounderWord answeredContact:contactKey
                                   subject:packet.subject
                                       yes:packet.why == OCTGroupMemberProofWhyYes];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.4): a friend's founder's word, a change of role asked of the
/// founder or its answer, to the word.
- (void)tox:(OCTTox *)tox friendFounderPacket:(NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber
{
    [self.groupFounderWord packet:packet friendNumber:friendNumber];
}

/// Section 5: the answer to a contact's question: only about ourselves, and at most 30 answers to one contact in a
/// minute.
- (void)answerMemberQuestion:(NSData *)subject ofContact:(NSString *)contactKey friendNumber:(OCTToxFriendNumber)friendNumber
{
    if (! [self.memberProofAnswers admitContact:contactKey at:[[NSProcessInfo processInfo] systemUptime]]) {
        OCTLogInfo(@"a question about a member: too many from this contact, dropped");
        return;
    }
    const BOOL yes = [OCTGroupMemberProof answersYesToSubject:subject heldGroups:[self heldGroupsForMemberProof]];
    NSData *answer = [OCTGroupMemberProof packetWithWhy:(yes ? OCTGroupMemberProofWhyYes : OCTGroupMemberProofWhyNo)
                                                subject:subject];
    // One toxcore refuses is not tried again: the contact asks at their next connection.
    if (answer == nil || ! [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friendNumber bytes:answer error:nil]) {
        OCTLogInfo(@"the answer about a member did not go");
    }
}

/// Section 4: the contact's yes makes their claims with this subject links; their no drops them, silently.
- (void)contact:(NSString *)contactKey answeredSubject:(NSData *)subject yes:(BOOL)yes
{
    OCTGroupContactStore *store = [self groupContactStore];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTTox *tox = [self.dataSource managerGetTox];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    BOOL removeContact = NO;
    NSMutableSet<NSString *> *changedChats = [NSMutableSet set];
    for (OCTGroupContactClaim *claim in [store claimsOfContact:contactKey]) {
        if (! [[OCTGroupMemberProof subjectWithChatIdHex:claim.groupChatIdHex memberPublicKeyHex:claim.memberPublicKeyHex] isEqualToData:subject]) {
            continue;
        }
        OCTChat *chat = [realmManager chatWithGroupChatIdHex:claim.groupChatIdHex];
        const BOOL connected = chat != nil && chat.groupNumber >= 0 && [self isGroupConnectedForChat:chat];
        NSError *peerError = nil;
        uint32_t peerId = connected ? [tox groupPeerIdForPublicKeyHex:claim.memberPublicKeyHex
                                                          groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                error:&peerError] : 0;
        const BOOL memberOnline = connected && peerError == nil && [self isGroupPeerOnlineWithId:peerId inChat:chat];
        const OCTGroupMemberProofAnswerActions actions =
            [OCTGroupMemberProof actionsForAnswerYes:yes
                                         acceptWaits:claim.acceptWaits
                                        memberOnline:memberOnline
                                      madeByExchange:claim.madeByExchange
                                          otherLinks:[store membersByGroupForContact:contactKey].count > 0
                                             idKnown:claim.contactAddressHex != nil];
        if (actions & OCTGroupMemberProofAnswerActionLink) {
            NSString *selfKey = chat != nil ? [self groupSelfPublicKeyForChat:chat] : nil;
            [store confirmClaim:claim selfKeyHex:selfKey];
            if (chat != nil) {
                [changedChats addObject:chat.uniqueIdentifier];
            }
            OCTLogInfo(@"a contact confirmed a member");
        }
        if (actions & OCTGroupMemberProofAnswerActionKeepId) {
            [self keepContactAddressOfGroupExchange:claim.contactAddressHex];
        }
        if ((actions & OCTGroupMemberProofAnswerActionAcceptNow)
            && OCTGroupContactSendPacket(tox, (OCTToxGroupNumber)chat.groupNumber, peerId, OCTGroupContactPacketKindAccept, claim.nonceHex)) {
            [store setAcceptWaits:NO forMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex];
            // KHANDAQ (#48 packet copies): answered: a copy of it only hears the accept again.
            [store markOfferAnsweredFromMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex nonceHex:claim.nonceHex at:now];
        }
        if (actions & OCTGroupMemberProofAnswerActionDrop) {
            [store dropClaimForMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex];
            OCTLogInfo(@"a contact denied a member");
        }
        if (actions & OCTGroupMemberProofAnswerActionQuiet) {
            [store noteDenialOfMember:claim.memberPublicKeyHex inGroup:claim.groupChatIdHex byContact:contactKey at:now];
        }
        removeContact = removeContact || (actions & OCTGroupMemberProofAnswerActionRemoveContact) != 0;
    }
    // The screens of a group read its members again, and the contact's photo with them (inbox #90).
    for (NSString *chatKey in changedChats) {
        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupPeersUpdatedNotification
                                                                      object:nil
                                                                    userInfo:@{kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chatKey}];
    }
    // A contact the exchange made, whom no link stands on, goes as Remove contact takes one.
    if (removeContact && [store membersByGroupForContact:contactKey].count == 0) {
        OCTFriend *friend = [realmManager friendWithPublicKey:contactKey];
        if (friend != nil) {
            [[self.dataSource managerGetFriends] removeFriend:friend error:nil];
        }
    }
}

/// Section 4: the accepts that waited for their proof go to the members of the group online now.
- (void)sendWaitingContactAcceptsInChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated || ! chat.isGroup || chat.groupNumber < 0 || ! [self isGroupConnectedForChat:chat]) {
        return;
    }
    NSString *chatIdHex = [self groupContactChatIdHexForChat:chat];
    if (chatIdHex == nil) {
        return;
    }
    OCTGroupContactStore *store = [self groupContactStore];
    OCTTox *tox = [self.dataSource managerGetTox];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    for (OCTGroupContactClaim *link in [store linksInGroup:chatIdHex]) {
        if (! link.acceptWaits) {
            continue;
        }
        NSError *peerError = nil;
        uint32_t peerId = [tox groupPeerIdForPublicKeyHex:link.memberPublicKeyHex groupNumber:(OCTToxGroupNumber)chat.groupNumber error:&peerError];
        if (peerError != nil || ! [self isGroupPeerOnlineWithId:peerId inChat:chat]) {
            continue;
        }
        if (OCTGroupContactSendPacket(tox, (OCTToxGroupNumber)chat.groupNumber, peerId, OCTGroupContactPacketKindAccept, link.nonceHex)) {
            [store setAcceptWaits:NO forMember:link.memberPublicKeyHex inGroup:chatIdHex];
            [store markOfferAnsweredFromMember:link.memberPublicKeyHex inGroup:chatIdHex nonceHex:link.nonceHex at:now];
            OCTLogInfo(@"an accept that waited for its proof went to a member");
        }
    }
}

/// GRP-21 (section 7): our key in the group now; when it is new there (we joined again), every member we are linked
/// with in it hears a silent offer from it, which they prove as any other. Every way our key is noted comes here.
- (void)noteOwnGroupKey:(nullable NSString *)selfKeyHex forChatIdHex:(nullable NSString *)chatIdHex inChat:(nullable OCTChat *)chat
{
    OCTGroupOwnKeys *ownKeys = [self groupOwnKeys];
    NSString *newestBefore = [ownKeys keysForChatIdHex:chatIdHex].firstObject;
    [ownKeys noteKey:selfKeyHex forChatIdHex:chatIdHex];
    if (selfKeyHex.length != 64 || chatIdHex.length != 64 || newestBefore.length != 64
        || [newestBefore caseInsensitiveCompare:selfKeyHex] == NSOrderedSame) {
        return;
    }
    OCTGroupContactStore *store = [self groupContactStore];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    BOOL offered = NO;
    for (OCTGroupContactClaim *link in [store linksInGroup:chatIdHex]) {
        NSString *keptAfter = nil;
        const BOOL goes = [OCTGroupMemberProof reofferLinked:YES
                                                     contact:[realmManager friendWithPublicKey:link.contactPublicKeyHex] != nil
                                                 keptSelfKey:link.selfKeyHex
                                                  selfKeyNow:selfKeyHex
                                            keptSelfKeyAfter:&keptAfter];
        if (goes) {
            [store savePendingOffer:[[OCTGroupContactPendingOffer alloc] initWithGroupChatIdHex:chatIdHex
                                                                             memberPublicKeyHex:link.memberPublicKeyHex
                                                                                     memberName:link.memberName
                                                                                       nonceHex:[OCTGroupContactExchange randomNonceHex]
                                                                                         sentAt:now
                                                                                        waiting:YES
                                                                                         silent:YES]];
            offered = YES;
        }
        if (keptAfter.length == 64) {
            [store setSelfKeyHex:keptAfter forLinkOfMember:link.memberPublicKeyHex inGroup:chatIdHex];
        }
    }
    if (offered && chat != nil) {
        [self sendWaitingContactOffersInChat:chat];
    }
}

/// GRP-23 (section 13): a contact's packet 162 that held, of a group we are in and a key that is not ours there. The
/// first why 01 takes our record of their invitation to the group; while that record is under 30 days old, the key
/// hears a silent offer to a contact (63), kept and sent as the silent offers of section 7 are, unless the member is
/// linked already, an offer of ours to them waits or went, the contact is blocked here or the member is hidden.
- (void)startOfferToContact:(NSString *)contactPublicKeyHex
                     reason:(uint8_t)reason
         memberPublicKeyHex:(NSString *)memberPublicKeyHex
             groupChatIdHex:(NSString *)groupChatIdHex
{
    NSString *contactKey = contactPublicKeyHex.uppercaseString;
    NSString *memberKey = memberPublicKeyHex.lowercaseString;
    NSString *chatIdHex = groupChatIdHex.lowercaseString;
    OCTGroupContactStore *store = [self groupContactStore];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    NSTimeInterval invitedAt = 0;
    const BOOL recorded = [store invitationOfContact:contactKey toGroup:chatIdHex invitedAt:&invitedAt];
    if (! recorded) {
        return;
    }
    const BOOL linked = [store linkForMember:memberKey inGroup:chatIdHex] != nil;
    const BOOL offerWaits = [store pendingOfferToMember:memberKey inGroup:chatIdHex at:now] != nil;
    BOOL takes = NO;
    const BOOL goes = [OCTGroupMemberProof startsOfferToContactWithWhy:reason
                                                              recorded:recorded
                                                            invitedAgo:now - invitedAt
                                                                linked:linked
                                                            offerWaits:offerWaits
                                                               blocked:[OCTChatBadgeRules isBlockedKey:contactKey]
                                                                hidden:[self isGroupMemberHiddenWithKey:memberKey]
                                                           takesRecord:&takes];
    if (takes) {
        [store removeInvitationOfContact:contactKey toGroup:chatIdHex];
    }
    OCTChat *chat = goes ? [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatIdHex] : nil;
    if (chat == nil) {
        return;
    }
    NSString *memberName = [self knownMemberNameForPublicKeyHex:memberKey inChat:chat] ?: @"";
    OCTGroupContactPendingOffer *offer = [[OCTGroupContactPendingOffer alloc]
            initWithGroupChatIdHex:chatIdHex
                memberPublicKeyHex:memberKey
                        memberName:memberName
                          nonceHex:[OCTGroupContactExchange randomNonceHex]
                            sentAt:now
                           waiting:YES
                            silent:YES
        invitedContactPublicKeyHex:contactKey];
    [store savePendingOffer:offer];
    OCTLogInfo(@"an invited contact joined: a silent offer to a contact waits for their key");
    [self sendWaitingContactOffersInChat:chat];
}

#pragma mark - OCTToxDelegate

- (void)selfConnectionBecameOnline:(NSNotification *)notification
{
    // KHANDAQ (UX-1, NET-01): what waits for a group goes once its peers have confirmed again (-ownNodeLetsGroupGoForChat:).
    self.ownNodeOnlineSince = [NSDate date];
    [self.groupResendSettles removeAllObjects];
    [self scheduleGroupsSyncIfNeeded];
}

- (void)networkRebootstrapCompleted:(NSNotification *)notification
{
    [self scheduleGroupsSyncIfNeeded];
}

- (void)friendConnectionStatusChangeNotification:(NSNotification *)notification
{
    OCTFriend *friend = notification.object;

    if (! friend || friend.isInvalidated) {
        return;
    }
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): the claims of a contact are asked about once a
    // connection; one that goes offline is asked again at the next.
    NSString *contactKey = friend.publicKey.uppercaseString;
    if (friend.connectionStatus == OCTToxConnectionStatusNone) {
        NSString *prefix = [contactKey stringByAppendingString:@"|"];
        for (NSString *asked in [self.memberQuestionsAsked allObjects]) {
            if ([asked hasPrefix:prefix]) {
                [self.memberQuestionsAsked removeObject:asked];
            }
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): its founder's words go with it.
        [self.groupFounderWord contactWent:contactKey];
        return;
    }
    [self askMemberClaimsOfContact:contactKey];

    [self resendPendingGroupInviteRequests];
}

// KHANDAQ (#15): shared content-based dedup for incoming group messages. Records (chat:peer:text)
// with a timestamp and returns YES if the same was already seen within a short window. Covers both
// the live groupMessage path and the history-sync insert path, which otherwise duplicate because the
// sender's retry loop re-sends the same text with different messageIds. In-memory (no cross-thread
// Realm reads). Tradeoff: a genuinely identical re-send by the same peer within the window is merged.
// KHANDAQ (#155): keyed by a STABLE senderKey (the sender pubkey where available) instead of the
// volatile peer_id — during connection flaps the peer_id churns or resolves to 0, which forked the
// dedup key and let the same message through (live copy + history-sync copies rendered 2-3x).
- (BOOL)isRecentDuplicateGroupMessageInChat:(OCTChat *)chat senderKey:(NSString *)senderKey text:(NSString *)text windowSeconds:(NSTimeInterval)windowSeconds
{
    if (chat.uniqueIdentifier.length == 0 || text.length == 0) {
        return NO;
    }

    NSString *dedupKey = [NSString stringWithFormat:@"%@:%@:%@", chat.uniqueIdentifier, senderKey ?: @"", text];
    NSTimeInterval nowTs = [[NSDate date] timeIntervalSince1970];

    @synchronized(self) {
        if (! self.recentGroupMessageSeenAt) {
            self.recentGroupMessageSeenAt = [NSMutableDictionary dictionary];
        }

        NSNumber *seenAt = self.recentGroupMessageSeenAt[dedupKey];
        BOOL duplicate = (seenAt != nil && (nowTs - seenAt.doubleValue) < windowSeconds);
        self.recentGroupMessageSeenAt[dedupKey] = @(nowTs);

        if (self.recentGroupMessageSeenAt.count > 256) {
            NSMutableArray<NSString *> *stale = [NSMutableArray array];
            [self.recentGroupMessageSeenAt enumerateKeysAndObjectsUsingBlock:^(NSString *key, NSNumber *ts, BOOL *stop) {
                if (nowTs - ts.doubleValue > 300.0) {
                    [stale addObject:key];
                }
            }];
            [self.recentGroupMessageSeenAt removeObjectsForKeys:stale];
        }

        return duplicate;
    }
}

/// KHANDAQ (inbox #72, K-01): a live text is its author's own copy. toxcore names the peer that delivered it, and
/// `authorKeyHex` is that peer's key, which no other member can claim. A row another member relayed under that key,
/// with this message id and these exact words, kept named by nobody (OCTNgcGroupHistSync), takes its author's name where
/// it stands: the proof is stored apart from the verdicts of signatures (OCTNgcSignedHistory) and the chat draws the
/// group again. No row is written or changed, so nothing is counted unread or notified, and the receipt stays the one
/// every live text gets. The time is not compared: a relayed row carries the time the member relaying it received it
/// (inbox #65).
- (void)proveRelayedGroupTextInChat:(OCTChat *)chat
                          messageId:(uint32_t)messageId
                               text:(NSString *)text
                       authorKeyHex:(nullable NSString *)authorKeyHex
{
    NSString *chatIdHex = chat.groupChatIdHex;

    // An id of 0 is no id: the dedup of #114 and the receipts skip it, and the desktop takes no live text without one
    // (Core::handleGroupText). The words alone would let a short text prove every row of the same words.
    if (messageId == 0 || text.length == 0 || authorKeyHex.length == 0 || chatIdHex.length == 0) {
        return;
    }

    // KHANDAQ (task 48): the words and the author compared on the rows of the id only, which comes with every copy a
    // member relays (-[OCTRealmManager firstRowOfPredicate:withText:senderName:authorKeyHex:]).
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupHistorySync == YES AND groupSystemMessage == NO"
                              @" AND groupPrivateMessage == NO AND messageText != nil AND messageText.messageId == %d",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId];
    OCTMessageAbstract *relayed = [[self.dataSource managerGetRealmManager] firstRowOfPredicate:predicate
                                                                                       withText:text
                                                                                     senderName:nil
                                                                                   authorKeyHex:authorKeyHex];

    if (! relayed) {
        return;
    }

    // The row's own author, id and words, which the query matched to the live copy's.
    OCTMessageText *relayedText = relayed.messageText;
    [self setupSignedHistoryIfNeeded];
    [self.signedHistory recordLiveCopyProofForGroupId:chatIdHex
                                            messageId:(uint32_t)relayedText.messageId
                                         authorPubHex:relayedText.groupSenderPubkey
                                                 text:relayedText.text];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): the row names its author now: an event in it is read again,
    // by the role toxcore gives them at this moment.
    [self.forumTopics takeEventOfRow:relayed inChat:chat own:NO];
}

/// KHANDAQ (PWR-01 step 4, inbox #87): a member's text holds toxcore's pace only when the app's rule says it is for us
/// (groupMessageHoldsPace): a private group, a mention of us, a private text to us, a reply to ours.
/// KHANDAQ (task 48, 24.12.2026): decided in a block of the tox queue, which reads our name and the group's privacy
/// there: the main thread takes nothing from the decision, so it hands the text over and waits for no block of the
/// queue. The rule reads the text alone (GroupMessagePace.textHolds).
- (void)holdPaceForGroupText:(NSString *)text
                 groupNumber:(OCTToxGroupNumber)groupNumber
                  selfKeyHex:(nullable NSString *)selfKeyHex
              privateMessage:(BOOL)privateMessage
                         tox:(OCTTox *)tox
{
    BOOL (^holds)(NSString *, NSString *, NSArray<NSString *> *, NSString *, BOOL, BOOL) = self.groupMessageHoldsPace;
    if (holds == nil) {
        return;
    }
    NSString *words = text ?: @"";
    // KHANDAQ (GRP-08): the keys we had in the group before our key now, read here on the main thread with the chat
    // from the profile, not from toxcore. A private text holds the pace anyway.
    NSArray<NSString *> *earlierKeys = @[];
    if (! privateMessage && selfKeyHex.length > 0) {
        OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
        earlierKeys = [self earlierSelfKeysInChatIdHex:chat.groupChatIdHex currentKey:selfKeyHex];
    }
    __weak OCTTox *weakTox = tox;
    [tox performBlockOnToxQueue:^{
        OCTTox *strongTox = weakTox;
        if (! strongTox) {
            return;
        }
        NSError *privacyError = nil;
        const OCTToxGroupPrivacyState privacy = [strongTox groupPrivacyStateForGroupNumber:groupNumber
                                                                                     error:&privacyError];
        NSString *selfName = [strongTox groupSelfNameForGroupNumber:groupNumber error:nil];
        if (holds(words, selfKeyHex, earlierKeys, selfName,
                  privacyError != nil || privacy != OCTToxGroupPrivacyStatePublic, privateMessage)) {
            [strongTox holdToxcorePace];
        }
    }];
}

- (void)tox:(OCTTox *)tox groupMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
  messageId:(uint32_t)messageId
{
    [self tox:tox groupMessage:message type:type groupNumber:groupNumber peerId:peerId messageId:messageId
         held:NO textAtMs:(int64_t)([[NSDate date] timeIntervalSince1970] * 1000)];
}

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a member's text, held: a text that reads like the notice for
 * old members of a file whose BEGIN of v2 has not come waits noticeHoldMs for it (largeFileNoticeFate), and comes again
 * here then with `held`, shown or hidden. Its alert waits with it.
 */
- (void)tox:(OCTTox *)tox groupMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
  messageId:(uint32_t)messageId
       held:(BOOL)held
   textAtMs:(int64_t)textAtMs
{
    // KHANDAQ (QA live, F11): nothing of a group being left, here and in every group callback below.
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    // KHANDAQ (#51): also drop our OWN message echoed back by matching the STABLE self pubkey. The
    // volatile selfPeerId lookup can momentarily return 0/wrong (just after (re)connect), which let an
    // echo of our own send appear as an incoming message attributed to ourselves ("Isa iOS · …") and
    // doubled the conversation. The pubkey comparison is reliable regardless of peer-id churn.
    NSString *selfPubkeyHex = [[tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil] uppercaseString];
    NSString *senderPubkeyHex = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];

    if (selfPubkeyHex.length > 0 && senderPubkeyHex.length > 0 && [selfPubkeyHex isEqualToString:senderPubkeyHex]) {
        return;
    }

    if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice for old members of a member's file of v2 is
    // hidden where its BEGIN came, and one whose BEGIN has not come yet is held for it.
    NSInteger (^fate)(OCTChat *, NSString *, NSString *, int64_t, BOOL, BOOL) = self.largeFileNoticeFate;
    if (fate && chat && senderPubkeyHex.length > 0) {
        const NSInteger said = fate(chat, senderPubkeyHex, message, textAtMs, NO, held);
        if (said == OCTLargeFileNoticeFateHide) {
            return;
        }
        if (said == OCTLargeFileNoticeFateHold && ! held) {
            __weak typeof(self) weakSelf = self;
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTLargeFileNoticeHoldMs * NSEC_PER_MSEC)),
                           dispatch_get_main_queue(), ^{
                [weakSelf tox:tox groupMessage:message type:type groupNumber:groupNumber peerId:peerId
                    messageId:messageId held:YES textAtMs:textAtMs];
            });
            return;
        }
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a text the group's moderation keeps out is not taken,
    // and nothing tells of it; the notification its push preview showed goes.
    if (! [self.groupModerations admitsLiveOfChatId:[tox groupChatIdHexForGroupNumber:groupNumber error:nil]
                                             author:senderPubkeyHex
                                               what:kOCTGroupModerationWhatMessage
                                             anchor:[OCTGroupModeration textAnchorOfId:messageId]]) {
        [OCTAutoDeleteBook postRefusedEvent:[OCTPushPreview groupTextEventKeyWithMessageId:messageId
                                                                  senderPeerKeyHex:senderPubkeyHex]
                                     center:[self.dataSource managerGetNotificationCenter]];
        return;
    }

    if (! chat) {
        NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        chat = [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                       chatIdHex:chatIdHex
                                                       groupName:nil
                                                    privacyState:OCTToxGroupPrivacyStatePublic];
    }

    // KHANDAQ (PWR-01 step 4, inbox #87): toxcore's pace only for a text that is for us.
    [self holdPaceForGroupText:message groupNumber:groupNumber selfKeyHex:selfPubkeyHex privateMessage:NO tox:tox];

    // KHANDAQ (inbox #105): a live text of a key that left or was removed brings it back 10 s after its mark.
    [self noteGroupLiveTextInChat:chat peerId:peerId publicKeyHex:senderPubkeyHex];

    // KHANDAQ: freeze the sender name resolved by STABLE pubkey (not the volatile peerId), so it stays
    // correct on the stored message even after this peer_id is later reused by someone else. Resolved
    // up-front because the persistent dedup below scopes by this same (stable) name.
    NSString *peerName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];

    if (peerName.length == 0) {
        peerName = [NSString stringWithFormat:@"Peer %u", peerId];
    }

    // KHANDAQ (#15): incoming group messages arrived duplicated (up to 4x) because the sender's
    // send-retry loop re-transmits the same text — each copy with a DIFFERENT messageId — AND the
    // same message also arrives via the history-sync path. messageId-based dedup misses these. Use a
    // shared in-memory content dedup (group+peer+text within a short window) covering BOTH paths.
    BOOL alreadyStored = [self isRecentDuplicateGroupMessageInChat:chat
                                                          senderKey:(senderPubkeyHex.length > 0 ? senderPubkeyHex : [NSString stringWithFormat:@"%u", peerId])
                                                               text:message
                                                      windowSeconds:15.0];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the checks of a copy by the words alone, of 15 s above (which
    // keeps the words all the same) and of 45 s below, pass a text that a map of its author that waits takes as its
    // next part: two parts of a whole may hold the same words. A copy by its id (#114) is dropped as before.
    const BOOL wholeTakes = senderPubkeyHex.length > 0 && chat.groupChatIdHex.length > 0
        && [self.wholeReceive takesText:message groupId:chat.groupChatIdHex fromMember:senderPubkeyHex];
    if (wholeTakes) {
        alreadyStored = NO;
    }

    // KHANDAQ (#88): the in-memory map above is EMPTY after an app restart and is keyed by the volatile
    // peer_id, so an Android delivery-retry storm (it re-sends the same text up to ~30s apart, each with
    // a different messageId) slipped past it and inserted ~9 copies. Also consult a PERSISTENT
    // content dedup scoped by the STABLE sender name (frozen groupPeerName) so already-stored copies are
    // caught regardless of restart / peer_id churn, WITHOUT eating an identical short message ("Да")
    // legitimately sent by a DIFFERENT peer. Window 45s covers the sender's full resync spread.
    if (! alreadyStored && ! wholeTakes) {
        NSTimeInterval nowTs = [[NSDate date] timeIntervalSince1970];
        alreadyStored = [realmManager groupTextMessageExistsInChat:chat
                                                              text:message
                                                        senderName:peerName
                                                  nearDateInterval:nowTs
                                                     windowSeconds:45.0];
    }

    // KHANDAQ (#114): peer-agnostic dedup by (messageId + text). NGC relays/re-delivers the same logical
    // message with the SAME messageId but a DIFFERENT peerId, sometimes outside the content window above —
    // the stable catch is messageId + text. A legitimate repeat carries a new messageId, so this is safe.
    // (Sender retry storms use different messageIds and are still caught by the content dedup above.)
    if (! alreadyStored && messageId > 0) {
        alreadyStored = [realmManager groupTextMessageExistsInChat:chat
                                                         messageId:messageId
                                                              text:message];
    }

    // KHANDAQ (tester 21.11, 8256/8261): nor a message deleted here that its author sends again, by the same rules.
    if (! alreadyStored && [self isDeletedGroupTextInChat:chat
                                                messageId:messageId
                                                     text:message
                                                authorKey:senderPubkeyHex
                                               authorName:peerName
                                             dateInterval:[[NSDate date] timeIntervalSince1970]
                                            windowSeconds:45.0]) {
        OCTLogInfo(@"NGC group message deleted here came again, not stored group=%u msgid=%u", groupNumber, messageId);
        alreadyStored = YES;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.4): a member's text that came after its end is never kept (its receipt
    // still goes, below).
    if (! alreadyStored && messageId > 0
        && [[self autoDeleteBook] refusesGroupMessageInChat:chat
                                                  authorKey:senderPubkeyHex
                                                       kind:OCTAutoDeleteKindText
                                                  anchorHex:[OCTAutoDelete hexOfData:[OCTAutoDelete textAnchorOfGroupMessageId:messageId]]]) {
        alreadyStored = YES;
        // The notification its push preview showed goes too (the audit of MSG-34, 2j).
        [OCTAutoDeleteBook postRefusedEvent:[OCTPushPreview groupTextEventKeyWithMessageId:(uint32_t)messageId
                                                                  senderPeerKeyHex:senderPubkeyHex]
                                     center:[self.dataSource managerGetNotificationCenter]];
    }

    if (! alreadyStored) {
        // KHANDAQ (audit, round 5): freeze the author's STABLE key on the row, mirroring what #82 does
        // for file rows. Until now a text row recorded its author only as the frozen display name (a
        // nickname anyone can copy) plus the volatile peer id, so the 0x42/0x41 gates had nothing
        // unforgeable to authenticate against. This key comes from toxcore for the peer that actually
        // delivered the packet, so it cannot be claimed by another member.
        // KHANDAQ (task 48): the key goes in with the row and its chat's last message and time, in one write.
        NSString *authorKeyHex = [self groupTextSenderPubkeyToFreeze:senderPubkeyHex
                                                         groupNumber:groupNumber
                                                              peerId:peerId
                                                                chat:chat];
        OCTMessageAbstract *stored = [realmManager addGroupMessageWithText:message
                                                                      type:type
                                                                      chat:chat
                                                                    peerId:peerId
                                                                  peerName:peerName
                                                                 messageId:messageId
                                                              authorKeyHex:authorKeyHex];
        // KHANDAQ (task 19 B): an unread mention of us, by our key (docs/DESIGN-chatlist-badges.md §2.2).
        [self noteChatBadgeMentionInMessage:stored text:message authorHex:senderPubkeyHex chat:chat];
        // KHANDAQ (task 31): the end its author sent before it, if one waits.
        [[self autoDeleteBook] judgeGroupMessage:stored inChat:chat authorKey:senderPubkeyHex];
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 3): and when it was written, if its packet
        // came first.
        [self takeWaitingWrittenTimeForGroupMessage:stored inChat:chat authorKey:senderPubkeyHex];
        // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 2): and its author's signature, if it came
        // first.
        [self takeWaitingLiveSignatureForGroupMessage:stored inChat:chat groupNumber:groupNumber authorKey:senderPubkeyHex];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): an event in it is taken as it comes, by the role
        // toxcore gives its author now.
        [self.forumTopics takeEventOfRow:stored inChat:chat own:NO];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): and the maps of the group that wait: one that takes it
        // holds its notification until the whole is made or the map ends.
        if (stored && ! stored.isInvalidated && senderPubkeyHex.length > 0 && chat.groupChatIdHex.length > 0) {
            [self.wholeReceive text:message
                                row:stored.uniqueIdentifier
                            groupId:chat.groupChatIdHex
                         fromMember:senderPubkeyHex];
        }
    }
    else {
        // KHANDAQ (inbox #72, K-01): a row of the history with this id and these words is always a duplicate here
        // (#114 above finds it whoever relayed it), so its proof is looked for among the duplicates only.
        [self proveRelayedGroupTextInChat:chat messageId:messageId text:message authorKeyHex:senderPubkeyHex];
    }

    if (messageId > 0) {
        [self setupHistSyncIfNeeded];
        [self.histSync sendDeliveryReceiptForMessageId:messageId
                                           groupNumber:groupNumber
                                          senderPeerId:peerId];
    }
}

- (void)tox:(OCTTox *)tox groupConnectionStatusChanged:(int32_t)status
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTLogInfo(@"NGC group connection group=%u status=%d", groupNumber, status);

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        if (status > 0) {
            // KHANDAQ (parity GRP-05): they let us in; a refusal from now on is said again.
            [self.groupJoinRefusals forgetChatIdHex:[self joinRefusalChatIdHexForChat:chat]];
            // KHANDAQ (GRP-10, section 2, rule 6): synced, nothing of its invitation is kept.
            [self forgetPasswordJoinForChatIdHex:[self joinRefusalChatIdHexForChat:chat]];
            [self clearPendingFriendAssistedJoinForChatIdHex:chat.groupChatIdHex];
            [self flushPendingGroupMessagesForChat:chat];
        }
        // KHANDAQ (group connection): no reconnect from here. The status used to come as toxcore's raw
        // state, never 0 or below, so a reconnect here never ran; now that 0 and -1 do come, a group
        // still connecting must be left to connect (a reconnect restarts its announce lookup), and a
        // disconnected one is reconnected, as before, by the group maintenance, when its chat is
        // opened and when a message is sent to it.

        [self refreshPeersForChat:chat];

        if (status > 0) {
            [self setupHistSyncIfNeeded];
            [self.histSync handleGroupConnectedWithGroupNumber:groupNumber];
            // KHANDAQ (inbox #137): connected now, a new member's attempt may ask.
            [self.memberHistoryClient peersChangedInGroupNumber:groupNumber];
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 25): a join of our own asks the managers again, three
            // times at most.
            [self.groupModerations selfJoinedGroupNumber:groupNumber];
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and a founder's word that waits.
            [self.groupFounderWord peerCameGroupNumber:groupNumber];
            [self setupHskAnnounceIfNeeded];
            [self.hskAnnounce announceToGroupNumber:groupNumber force:NO];
            [self scheduleGroupPresenceBroadcast];
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 30): a join of our own; the asks of the topics start
            // again with the states the managers send.
            [self.forumTopics selfJoinedChat:chat];
        }

        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupConnectionStatusChangeNotification
                                                                        object:nil
                                                                      userInfo:@{
            kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier,
            @"connected": @(status > 0),
        }];
    }
}

- (void)tox:(OCTTox *)tox groupPeerJoinWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

    if (chat) {
        // KHANDAQ (QA live, F11): a notice its exit never used is not for the peer that has the id now.
        [self forgetGroupLeaveNoticeForChatKey:chat.uniqueIdentifier peerId:peerId];

        // KHANDAQ: capture whether this pubkey was ALREADY a known member (persisted from a prior
        // session, peerLastSeenDateInterval > 0) BEFORE we stamp lastSeen below — so a long-time member
        // who merely reconnects / flaps online does not re-announce "joined", even after an app restart
        // (the in-memory set alone resets on restart and let the spam back in).
        NSString *joinPubkey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
        // KHANDAQ (task 19A, PWR-02): the key of this id for its exit, at once: the read of the peers may wait for the
        // joins and exits of the quarter of a second (-refreshPeersSoonForChat:), and an exit no longer reads first.
        [self noteListedGroupPeerKey:joinPubkey forChatKey:chat.uniqueIdentifier peerId:peerId];
        // KHANDAQ (QA live, F11): a member that said it was leaving and joins again is a member again, on any id.
        [self forgetGroupLeaveNoticesForChatKey:chat.uniqueIdentifier publicKeyHex:joinPubkey];
        BOOL peerKnownBefore = NO;
        if (joinPubkey.length > 0) {
            for (OCTGroupPeer *p in [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier]) {
                if (p.peerPublicKeyHex.length > 0
                        && [p.peerPublicKeyHex caseInsensitiveCompare:joinPubkey] == NSOrderedSame
                        && p.peerLastSeenDateInterval > 0) {
                    peerKnownBefore = YES;
                    break;
                }
            }
        }

        [[self.dataSource managerGetRealmManager] updateGroupPeerLastSeenDateInterval:[[NSDate date] timeIntervalSince1970]
                                                                              forChat:chat
                                                                               peerId:peerId];
        // KHANDAQ (task 19A, PWR-02): the joins of a group coming online are read as one (-refreshPeersSoonForChat:).
        [self refreshPeersSoonForChat:chat];

        uint32_t peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];

        if (peerCount > 1) {
            [self clearPendingFriendAssistedJoinForChatIdHex:chat.groupChatIdHex];
        }

        // KHANDAQ (0.2.57): a group joined here goes into the save with its first member
        // (-markGroupJoinedForFirstSaveWithChatIdHex:). On the main queue, as after a create or a leave; never on the
        // tox queue, which a save waits for while it holds its lock.
        if ([self takeGroupJoinedForFirstSaveWithChatIdHex:chat.groupChatIdHex]) {
            [self.dataSource managerSaveTox];
        }

        // KHANDAQ (group connection): a peer confirmed is the moment a waiting message first reaches
        // somebody. toxcore marks the group connected when a sync response comes, and reports that
        // outside the pass that calls the connection callback, so the callback seldom comes: send what
        // waits a moment after the join. Not at once (review 0.2.56): we confirm the peer before it has
        // confirmed us (its peer info comes after its confirmation of us does), and until it has,
        // toxcore on its side drops what we broadcast.
        [self schedulePendingGroupMessagesFlushForChatUniqueIdentifier:chat.uniqueIdentifier];
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): the ends of our own messages go again to a member who joins.
        if (peerId != selfPeerId) {
            [self scheduleAutoDeleteEndsForJoinedPeerKey:joinPubkey chat:chat];
        }

        // KHANDAQ (inbox #74, spec B4): a key we had in the group before is no member who joins.
        if ((selfPeerId == 0 || peerId != selfPeerId) && ! [self isPreviousOwnGroupKeyHex:joinPubkey groupNumber:groupNumber inChat:chat]) {
            // Announce a peer's FIRST-ever join only: not already known from a prior session (persistent),
            // and not already announced this session (in-memory). Fall back to the timed exit-suppression
            // when the pubkey can't be resolved.
            BOOL firstAnnounce;
            if (joinPubkey.length > 0) {
                NSString *pubkeyLower = joinPubkey.lowercaseString;
                NSString *announceKey = [NSString stringWithFormat:@"%@:%@", chat.uniqueIdentifier, pubkeyLower];
                // KHANDAQ (#87): announce a pubkey's join exactly ONCE per chat, ever. Suppress if it was
                // a known member last session (peerKnownBefore), already announced this session
                // (in-memory), OR ever announced before (persistent — survives peer-row pruning on flaps
                // and app restarts). Without the persistent check, every reconnect of a volatile peer_id
                // re-announced the same long-time members and spammed the chat.
                BOOL knownAlready = peerKnownBefore
                        || [self.groupAnnouncedJoinPubkeys containsObject:announceKey]
                        || [self hasPersistentlyAnnouncedJoinForChat:chat pubkeyLower:pubkeyLower];
                firstAnnounce = ! knownAlready;
                [self.groupAnnouncedJoinPubkeys addObject:announceKey];
                [self markPersistentlyAnnouncedJoinForChat:chat pubkeyLower:pubkeyLower];
            }
            else {
                firstAnnounce = ! [self shouldSuppressGroupPeerEventForChat:chat peerId:peerId];
            }
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 23): no line of another member's join while the member
            // list is hidden from us; nothing of it shows later either.
            if (firstAnnounce && [self writesGroupPeerLinesInChat:chat]) {
                NSString *displayName = [self peerDisplayNameForGroupNumber:groupNumber peerId:peerId];
                [self addGroupSystemMessageWithFormatKey:@"group_system_peer_joined"
                                              memberName:displayName
                                         memberPublicKey:joinPubkey
                                                  toChat:chat];
            }
        }
    }

    [self setupHistSyncIfNeeded];
    [self.histSync handlePeerJoinedWithGroupNumber:groupNumber peerId:peerId];
    // KHANDAQ (inbox #137): the founder tells a member that joins its setting; a new member's attempt asks.
    if (selfPeerId == 0 || peerId != selfPeerId) {
        [self memberHistoryPeerJoinedGroupNumber:groupNumber peerId:peerId];
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.2): whether we ask the member who joined, to them alone.
        [self sendOnlineSeenToPeerId:peerId groupNumber:groupNumber];
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 20): a founder or moderator gives the group's photo to a peer that
        // joins, 5 to 11 s later.
        [self.groupPhotos peerJoinedGroupNumber:groupNumber peerId:peerId];
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 14): a founder or moderator gives the state of the member list
        // to a peer that joins, at once and again 5 to 11 s later.
        [self.groupHiddenLists peerJoinedGroupNumber:groupNumber peerId:peerId];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 29): a founder or moderator that holds topics tells a peer
        // that joins its state, or every topic to an observer, 5 to 11 s later.
        [self.forumTopics peerJoinedChat:chat groupNumber:groupNumber peerId:peerId madeMember:NO];
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 24 and 28): a founder or moderator that holds an entry gives
        // the state to a peer that joins, 5 to 11 s later, and a banned one its ban at once and its removal.
        [self.groupModerations peerJoinedGroupNumber:groupNumber peerId:peerId];
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): a founder's word that waits for the founder is checked.
        [self.groupFounderWord peerCameGroupNumber:groupNumber];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the rows of the history whose bytes
        // may come from the member ask for them again. KHANDAQ (task 48): in a pool of its own, as the lookups of task
        // 48: what its reads leave goes as it ends, not with the pool of this event; else a busy hour of a profile
        // keeps a version of the file across the texts that come after the joins (11 versions where 2 are kept).
        @autoreleasepool {
            [self groupFileSourceJoinedGroupNumber:groupNumber peerId:peerId];
        }
    }
    // KHANDAQ (audit #2 finding 1): the arriving peer can verify nothing we wrote until it
    // has our signing key, and our own connect-time announcement went out before it existed.
    [self setupHskAnnounceIfNeeded];
    [self.hskAnnounce announceForNewPeerWithGroupNumber:groupNumber peerId:peerId];

    OCTLogInfo(@"NGC group peer join group=%u peer=%u", groupNumber, peerId);
}

- (void)tox:(OCTTox *)tox groupPeerNameUpdate:(NSString *)name
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    if (chat) {
        // KHANDAQ (task 19A, PWR-02): a read joins left waiting comes first, so the name before is the one listed.
        [self flushPendingPeerRefreshForChatKey:chat.uniqueIdentifier];
        // KHANDAQ (QA live, F11): a member that said it is leaving is out of the members; a late name of it must
        // not bring its row back while toxcore still lists it.
        if ([self hasGroupLeaveNoticesForChatKey:chat.uniqueIdentifier]) {
            NSString *namePubkey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

            if ([self isGroupPeerLeavingForChatKey:chat.uniqueIdentifier
                                            peerId:peerId
                                      publicKeyHex:namePubkey
                                                at:[[NSDate date] timeIntervalSince1970]]) {
                OCTLogInfo(@"NGC group peer name of a leaving member group=%u peer=%u", groupNumber, peerId);
                return;
            }
        }

        // KHANDAQ (inbox #74, spec B4): nor is a key we had in the group before a member with a name.
        if ([self isPreviousOwnGroupKeyHex:[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil]
                               groupNumber:groupNumber
                                    inChat:chat]) {
            OCTLogInfo(@"NGC group peer name of a key we had in the group group=%u peer=%u", groupNumber, peerId);
            return;
        }

        NSString *previousName = [[self.dataSource managerGetRealmManager] groupPeerForChat:chat peerId:peerId].peerName;
        [realmManager upsertGroupPeerForChat:chat peerId:peerId peerName:name];

        NSError *selfPeerIdError = nil;
        uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfPeerIdError];

        // KHANDAQ (inbox #50): the member keeps the new name among the members kept by key, which stay when toxcore
        // no longer lists it.
        if (! selfPeerIdError && peerId != selfPeerId && name.length > 0) {
            NSString *namePubkey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

            if (namePubkey.length > 0) {
                [realmManager rememberGroupMembers:@[@{ @"publicKeyHex": namePubkey, @"name": name }]
                                           forChat:chat
                                                at:[[NSDate date] timeIntervalSince1970]];
                // KHANDAQ (PRS-02, 12.5, rule 2): and what they asked before it, the screens told.
                if ([[self onlineSeenMembers] rowsWrittenInChat:chat.uniqueIdentifier]) {
                    [self postOnlineSeenOfMembersInChat:chat];
                }
            }
        }

        if ((selfPeerId == 0 || peerId != selfPeerId) &&
            ! [self shouldSuppressGroupPeerEventForChat:chat peerId:peerId]) {
            NSString *displayName = name.length > 0 ? name : [self peerDisplayNameForGroupNumber:groupNumber peerId:peerId];

            // KHANDAQ (GRP-31, rule 23): nor of their change of name.
            if (previousName.length > 0 && ![previousName isEqualToString:displayName] && [self writesGroupPeerLinesInChat:chat]) {
                [self addGroupSystemMessageWithFormatKey:@"group_system_peer_renamed"
                                              memberName:displayName
                                         memberPublicKey:[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil]
                                                  toChat:chat];
            }
        }
    }

    OCTLogInfo(@"NGC group peer name group=%u peer=%u name=%@", groupNumber, peerId, name);
}

- (void)tox:(OCTTox *)tox groupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
 inviteData:(NSData *)inviteData
  groupName:(NSString *)groupName
{
    if ([self dropGroupInviteToJoinedGroupFromFriendNumber:friendNumber inviteData:inviteData]) {
        OCTLogInfo(@"NGC group invite ignored, already a member friend=%d groupName=%@", friendNumber, groupName);
        return;
    }

    NSString *chatIdHex = [self chatIdHexFromInviteData:inviteData].lowercaseString;

    if ([self groupInviteAcceptedRecentlyForChatIdHex:chatIdHex]) {
        OCTLogInfo(@"NGC group invite ignored, one was just taken friend=%d chatId=%@", friendNumber, chatIdHex);
        return;
    }

    // KHANDAQ (join by ID): an invite to a group we asked our friends to let us into is the answer that
    // join was waiting for, so take it without asking. The group itself cannot be looked up here: tox
    // lists a group only once a peer has answered. Invites arrive serially on this queue, so noting it
    // here keeps a second friend's answer from being taken as well.
    // KHANDAQ (GRP-10, 9.5): and the one a join by its ID after Enter password waits for, however long after it comes.
    const BOOL passwordJoinWaits = [self isPasswordJoinWaitingForChatIdHex:chatIdHex];
    const BOOL autoAccept = [self isFriendAssistedJoinPendingForChatIdHex:chatIdHex] || passwordJoinWaits;

    if (autoAccept) {
        [self noteGroupInviteAcceptedForChatIdHex:chatIdHex];
    }

    OCTLogInfo(@"NGC group invite friend=%d groupName=%@ bytes=%lu autoAccept=%d",
               friendNumber, groupName, (unsigned long)inviteData.length, autoAccept);

    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        NSString *inviterKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil].uppercaseString;

        if (passwordJoinWaits) {
            // 9.5: taken by itself with the password kept, once; the line of 9.4 goes.
            OCTGroupPasswordJoin *passwordJoin = [self passwordJoinForChatIdHex:chatIdHex];
            OCTGroupInvitationStep *step = [passwordJoin invitedFrom:inviterKey ?: @""];
            [self savePasswordJoinForChatIdHex:chatIdHex];
            [self.groupJoinRefusals forgetChatIdHex:chatIdHex];
            NSError *error = nil;
            OCTChat *chat = [self acceptGroupInviteFromFriendNumber:friendNumber
                                                         inviteData:inviteData
                                                          groupName:groupName
                                                           password:step.password.length > 0 ? step.password : nil
                                                       announceJoin:NO
                                                              error:&error];
            OCTLogInfo(@"NGC group invite taken by itself for the join after Enter password friend=%d chatId=%@ ok=%d error=%@",
                       friendNumber, chatIdHex, chat != nil, error);
            return;
        }

        if (autoAccept) {
            [self acceptFriendAssistedInviteFromFriendNumber:friendNumber
                                                  inviteData:inviteData
                                                   groupName:groupName
                                                   chatIdHex:chatIdHex];
            return;
        }

        // 9.1: the invitation waits as a card, whose Join takes it with the password kept for the group.
        [[self passwordJoinForChatIdHex:chatIdHex] invitedFrom:inviterKey ?: @""];

        id<OCTSubmanagerGroupsDelegate> delegate = self.delegate;

        if ([delegate respondsToSelector:@selector(submanagerGroups:didReceiveInviteFromFriendNumber:inviteData:groupName:)]) {
            [delegate submanagerGroups:self
    didReceiveInviteFromFriendNumber:friendNumber
                            inviteData:inviteData
                             groupName:groupName];
        }
    });
}

- (void)tox:(OCTTox *)tox friendGroupInviteRequestFromFriendNumber:(OCTToxFriendNumber)friendNumber
 chatIdData:(NSData *)chatIdData
{
    [self handleFriendGroupInviteRequestFromFriendNumber:friendNumber chatIdData:chatIdData];
}

/**
 * KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): a contact told which member of a group they are.
 * OCTTox made the checks of the bytes; the last two of the contract come here, in its order, and the first that fails
 * drops the packet silently: 4. the group is one we are in (a group whose leave is pending is not); 5. the key is not
 * our own there (when our own key there cannot be read, the check cannot be made and the packet could name us: it is
 * dropped too, as Android drops it). What holds goes to the app (kOCTGroupInviteMemberNotification), which keeps it
 * for the invite list.
 * Nothing else changes: the packet makes no contact, no message and no change in the group.
 */
- (void)tox:(OCTTox *)tox friendGroupInviteMemberWithReason:(uint8_t)reason
                                             groupChatIdHex:(NSString *)groupChatIdHex
                                         memberPublicKeyHex:(NSString *)memberPublicKeyHex
                                               friendNumber:(OCTToxFriendNumber)friendNumber
{
    __block BOOL inGroup = NO;
    __block BOOL ownKey = NO;
    __block NSString *contactPublicKeyHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *theTox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:groupChatIdHex onTox:theTox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        inGroup = YES;
        NSString *selfKey = [theTox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        ownKey = selfKey.length != 64 || [selfKey caseInsensitiveCompare:memberPublicKeyHex] == NSOrderedSame;
        contactPublicKeyHex = [theTox publicKeyFromFriendNumber:friendNumber error:nil];
    }];

    if (! inGroup || ownKey || contactPublicKeyHex.length != 64 || memberPublicKeyHex.length != 64) {
        OCTLogInfo(@"NGC invite member dropped friend=%d inGroup=%d ownKey=%d", friendNumber, inGroup, ownKey);
        return;
    }

    OCTLogInfo(@"NGC invite member friend=%d reason=%u chatId=%@", friendNumber, reason, groupChatIdHex);

    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupInviteMemberNotification
                                                                    object:nil
                                                                  userInfo:@{
        kOCTGroupInviteMemberReasonKey: @(reason),
        kOCTGroupInviteMemberGroupChatIdKey: groupChatIdHex.uppercaseString,
        kOCTGroupInviteMemberPublicKeyKey: memberPublicKeyHex.uppercaseString,
        kOCTGroupInviteMemberContactPublicKeyKey: contactPublicKeyHex.uppercaseString,
    }];

    // KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): a contact who joined by our invitation may start
    // the group exchange with their key there.
    [self startOfferToContact:contactPublicKeyHex
                       reason:reason
           memberPublicKeyHex:memberPublicKeyHex
               groupChatIdHex:groupChatIdHex];
}

- (void)tox:(OCTTox *)tox groupPeerExitWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
   exitType:(OCTToxGroupExitType)exitType
       name:(NSString *)name
partMessage:(NSString *)partMessage
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

    if (chat) {
        // KHANDAQ (task 19A, PWR-02): the exit is told by the key the peer was listed with, which its join or a read
        // noted (-noteListedGroupPeerKey:forChatKey:peerId:). The read of the peers comes once for the joins and exits
        // of a quarter of a second (-refreshPeersSoonForChat:): each exit read the whole list at once, a read waiting
        // for joins first, so the members of a group that went away together were read once each.
        [[self.dataSource managerGetRealmManager] updateGroupPeerLastSeenDateInterval:[[NSDate date] timeIntervalSince1970]
                                                                              forChat:chat
                                                                               peerId:peerId];

        // KHANDAQ (QA live, F11): only a member that said it was leaving, or was kicked, left the group. A QUIT
        // without a leave notice is an app that closed, and was announced as "left the group" before.
        NSString *leavingPubkey = nil;
        BOOL saidItWasLeaving = [self takeGroupLeaveNoticeForChatKey:chat.uniqueIdentifier
                                                              peerId:peerId
                                                                  at:[[NSDate date] timeIntervalSince1970]
                                                        publicKeyHex:&leavingPubkey];
        // KHANDAQ (inbox #50): toxcore dropped the peer, and its key, before this exit: the member is the one of the
        // notice, or the one the peer id was listed with.
        NSString *exitPubkey = leavingPubkey.length > 0
            ? leavingPubkey
            : [self listedGroupPeerKeyForChatKey:chat.uniqueIdentifier peerId:peerId];

        // KHANDAQ (inbox #137): a new member's attempt goes on without a member that left or closed its app.
        [self setupNewMemberHistoryIfNeeded];
        [self.memberHistoryClient peerLeftGroupNumber:groupNumber peerKey:exitPubkey];

        // KHANDAQ (inbox #74, spec B4): a key we had in the group before is no member who leaves.
        if ([self isPreviousOwnGroupKeyHex:exitPubkey groupNumber:groupNumber inChat:chat]) {
            [self refreshPeersSoonForChat:chat];
            OCTLogInfo(@"NGC group peer exit of a key we had in the group group=%u peer=%u", groupNumber, peerId);
            return;
        }

        if (! [OCTSubmanagerGroupsImpl groupExitEndsMembership:exitType saidItWasLeaving:saidItWasLeaving]) {
            // Still a member (its app closed, it timed out or lost the connection): offline, seen until now.
            [[self.dataSource managerGetRealmManager] noteGroupMemberSeenWithPublicKeyHex:exitPubkey
                                                                                  forChat:chat
                                                                                       at:[[NSDate date] timeIntervalSince1970]];
            [self markGroupPeerReconnectSuppressForChat:chat peerId:peerId];
            [self refreshPeersSoonForChat:chat];
            OCTLogInfo(@"NGC group peer exit (closed or reconnect noise) group=%u peer=%u type=%ld name=%@",
                       groupNumber, peerId, (long)exitType, name);
            return;
        }

        // KHANDAQ (inbox #50): it left, so it is not one of the members any more, not even offline.
        [[self.dataSource managerGetRealmManager] forgetGroupMemberWithPublicKeyHex:exitPubkey forChat:chat];
        // KHANDAQ (PRS-02, 12.5): and what it asked goes with its row.
        if (exitPubkey.length > 0) {
            [[self onlineSeenMembers] memberWithKey:exitPubkey goneFromChat:chat.uniqueIdentifier];
        }

        // It left: if it ever comes back, that join is news again. KHANDAQ (inbox #50, 29.11.2026): so with a kick,
        // which names no notice. Off the record, the key toxcore keeps saved is no member who is away to the wakes of
        // our texts, files and reactions (-groupWakeMembersOfChat:...).
        if (exitPubkey.length > 0) {
            [self forgetAnnouncedJoinForChat:chat pubkeyLower:exitPubkey.lowercaseString];
        }

        [self refreshPeersSoonForChat:chat];

        // KHANDAQ (QA live, F11): a member that said it was leaving was told as gone at its notice, so this exit,
        // its QUIT or the timeout of a lost one, adds nothing. What is left to tell is a kick.
        NSString *formatKey = [OCTSubmanagerGroupsImpl groupExitSystemMessageFormatKey:exitType
                                                                     saidItWasLeaving:saidItWasLeaving];
        // KHANDAQ (GRP-31, rule 23): nor of their exit.
        if (formatKey.length > 0 && (selfPeerId == 0 || peerId != selfPeerId) && [self writesGroupPeerLinesInChat:chat]) {
            NSString *displayName = name.length > 0 ? name : [NSString stringWithFormat:@"Peer %u", peerId];
            [self addGroupSystemMessageWithFormatKey:formatKey memberName:displayName memberPublicKey:exitPubkey toChat:chat];
        }
    }

    OCTLogInfo(@"NGC group peer exit group=%u peer=%u type=%ld name=%@",
               groupNumber, peerId, (long)exitType, name);
}

// KHANDAQ (audit, round 5): shared author test for the 0x42 retract / 0x41 edit gates.
//
// A row that RECORDS its author (frozen stable pubkey) is bound STRICTLY to that key — nothing else
// unlocks it. A row that records NO author keeps the pre-existing, weaker rule, because "no recorded
// author" does not mean "attacker": the author key only started being frozen on file rows in this
// batch, so EVERY media row a live user received through history sync before upgrading carries none.
// Refusing those outright made the sender's own, legitimate "delete for everyone" a silent no-op
// forever — a regression against shipped behaviour that hurts honest users, which no forgery vector
// justifies. Legacy rows therefore stay exactly as retractable as they are today; only new rows get
// the strict binding. An exact author match always wins over the legacy fallback.
- (nullable OCTMessageAbstract *)groupFileRowForRetractionInResults:(RLMResults<OCTMessageAbstract *> *)results
                                                        senderPubkey:(NSString *)senderPubkey
{
    OCTMessageAbstract *legacy = nil;

    for (OCTMessageAbstract *candidate in results) {
        // KHANDAQ (audit, round 6): OUR OWN outgoing media is never retractable by a remote peer, so it
        // is out of this gate entirely. The local row is created with peerId 0 and gets NO
        // groupSenderPubkey (only the incoming handlers freeze a sender), so on a fresh install it is
        // author-less — and the legacy fallback below would then hand it to whoever echoes our own
        // groupMsgIdHashHex back at us, which every group member can read off our file packets. We
        // retract our own messages locally (deleteGroupMessageForBoth), never through here. Same test
        // as -isOutgoing: peerId 0 alone is not "ours", a history-synced row carries 0 whenever its
        // author was unresolvable at insert time, and those rows keep the legacy behaviour below.
        // (The TEXT branch of this gate already excludes them at the predicate: groupSenderPeerId != 0.)
        if (candidate.groupSenderPeerId == 0 && ! candidate.groupHistorySync) {
            continue;
        }

        NSString *rowPubkey = candidate.messageFile.groupSenderPubkey;

        if (rowPubkey.length == 0) {
            if (! legacy) {
                legacy = candidate; // pre-batch row: no author on file, behave as before
            }
            continue;
        }

        if (senderPubkey.length > 0 && [rowPubkey caseInsensitiveCompare:senderPubkey] == NSOrderedSame) {
            return candidate;
        }
    }

    return legacy;
}

// KHANDAQ (audit, round 5): TEXT counterpart of the above. The old rule matched the requester's
// CURRENT display name against the name frozen on the row, and a display name is neither unique nor
// authenticated — any member who renamed itself to the victim's nickname could retract (or edit) the
// victim's messages. Bind to the author pubkey frozen on the row instead (groupPrivatePeerPubkey; see
// its header note), and keep the name rule ONLY for rows that carry no frozen key, i.e. every row
// written before this build. peerName may legitimately be empty (author no longer resolvable) — then
// only an authored row can match, which is strictly better than the old "refuse everything".
- (nullable OCTMessageAbstract *)groupTextRowForRetractionInResults:(RLMResults<OCTMessageAbstract *> *)results
                                                        senderPubkey:(NSString *)senderPubkey
                                                            peerName:(NSString *)peerName
{
    OCTMessageAbstract *legacy = nil;

    for (OCTMessageAbstract *candidate in results) {
        NSString *rowPubkey = candidate.groupPrivatePeerPubkey;

        if (rowPubkey.length > 0) {
            if (senderPubkey.length > 0 && [rowPubkey caseInsensitiveCompare:senderPubkey] == NSOrderedSame) {
                return candidate;
            }
            continue; // author on file and it is not the requester — a matching name proves nothing
        }

        if (! legacy && peerName.length > 0 && [candidate.messageText.groupPeerName isEqualToString:peerName]) {
            legacy = candidate; // pre-batch row: no author on file, behave as before
        }
    }

    return legacy;
}

// KHANDAQ (#179): delete-for-both broadcast (KQ family, mirrors Android HelperMessageDelete):
// [0..5]=0x667788113435 [6]=ver(1) [7]=0x42 [8..11]=message_id u32 BE [12..15]=ts u32 BE.
// Returns YES when the packet was a delete (consumed), regardless of whether a row matched.
- (BOOL)handleIncomingGroupDeletePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
                                                peerId:(uint32_t)peerId
                                                  data:(NSData *)data
{
    // TEXT delete = 16 bytes (message_id at [8..11]); FILE delete = 45 bytes (b[8]=0x02 anchor_type,
    // full 32-byte groupMsgIdHashHex at [9..40], ts at [41..44]).
    if (data.length != 16 && data.length != 45) {
        return NO;
    }
    const uint8_t *b = data.bytes;
    if (b[0] != 0x66 || b[1] != 0x77 || b[2] != 0x88 || b[3] != 0x11 || b[4] != 0x34 || b[5] != 0x35
        || b[6] != 0x01 || b[7] != 0x42) {
        return NO;
    }
    const BOOL isFile = (data.length == 45 && b[8] == 0x02);

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    if (! chat) {
        return YES;
    }

    // the requester's STABLE identity, resolved once for both branches (empty when toxcore can no
    // longer map the peer id — then only the legacy, author-less rows below can still match).
    // KHANDAQ (audit, round 7): use the SAME two-source resolver the stamping side uses. Every group
    // callback hops to the main queue before we run, so by now toxcore may already have dropped the peer
    // id and the direct lookup answers nothing. Stamping then falls back to the roster while checking did
    // not — so in that window an honest author's own "delete for everyone" resolved to an empty key,
    // failed to match the row it had itself authored, and silently no-opped on that recipient while
    // succeeding on the others: a half-deleted message. The roster is consulted only when no live peer
    // holds the id (a recycled id is by definition known to toxcore), so it cannot widen the gate.
    NSString *senderPubkey = [self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat];

    OCTMessageAbstract *found = nil;
    if (isFile) {
        // KHANDAQ (audit): the groupMsgIdHashHex identifies the TRANSFER, not its author, and it rides in
        // the clear in every group file packet — matching on the hash alone let ANY member retract
        // anybody's media. Bind the retraction to the stable sender key frozen on the row (#82 live path
        // / audit F-6 history-sync path both stamp it) when the row has one.
        NSMutableString *hashHex = [NSMutableString stringWithCapacity:64];
        for (int i = 9; i < 41; i++) {
            [hashHex appendFormat:@"%02x", b[i]];
        }
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                                  chat.uniqueIdentifier, hashHex];
        // scan, don't take firstObject: a payload refused because its sender did not match is filed as
        // ITS own row under the same hash (audit F-5), so the first row may be a stranger's.
        found = [self groupFileRowForRetractionInResults:[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                                             senderPubkey:senderPubkey];
    }
    else {
        const uint32_t messageId = ((uint32_t)b[8] << 24) | ((uint32_t)b[9] << 16)
                                   | ((uint32_t)b[10] << 8) | (uint32_t)b[11];
        if (messageId == 0) {
            return YES;
        }
        // authenticate by the sender's STABLE identity (the frozen peer NAME this used to match on is a
        // nickname: any member could rename itself to the victim's name and retract the victim's texts).
        // The name is still resolved, but only as the fallback for rows written before the key existed.
        NSString *peerName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];
        if (peerName.length == 0 && senderPubkey.length == 0) {
            return YES;
        }
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                  @"chatUniqueIdentifier == %@ AND messageText.messageId == %d AND groupSenderPeerId != 0"
                                  @" AND groupPrivateMessage == NO",
                                  chat.uniqueIdentifier, (int32_t)messageId];
        found = [self groupTextRowForRetractionInResults:[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                                             senderPubkey:senderPubkey
                                                 peerName:peerName];
    }
    if (found) {
        OCTLogInfo(@"group delete: removing retracted %@ message", isFile ? @"file" : @"text");
        // KHANDAQ (tester 21.11, 8256/8261): a member who missed the retraction serves the message in the history
        // sync; it is not stored again (removeGroupMessages keeps the mark).
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md Q16): and it goes as a message at its end goes: the copy of its file,
        // its transfer and its notification with it.
        [self removeGroupMessagesGoneHere:@[found] inChat:chat];
    }
    (void)tox;
    return YES;
}

// KHANDAQ (#48 packet copies): how many messages our own reaction times are kept for; only a time not older than now
// still counts (-nextGroupReactionTimeForMessageKey:now:).
static const NSUInteger kKQGroupReactionsSentLimit = 64;

/// KHANDAQ (#48 packet copies): the time our next reaction on a message of a group goes with, in seconds: now, or a
/// second after the one our reaction before it on that message went with (`sentBefore`) when that is not older than
/// now. The members keep the newest reaction of each member by it, and two of ours in one second would be one to them.
/// A time past the last second a packet carries is none: now goes then.
static uint32_t kqNextGroupReactionTime(uint32_t sentBefore, uint32_t now)
{
    return (sentBefore >= now && sentBefore < UINT32_MAX) ? sentBefore + 1 : now;
}

// KHANDAQ (inbox #73): the key a member's text kept of its author when it came, the author a reaction to it names on
// the wire: a text of the group's history keeps the key it claims on its text, a live text the key toxcore gave at
// delivery on the row (groupTextSenderPubkeyToFreeze), as AirGroupTranscript.authorKey(of:) reads them. Our
// own rows keep none (their groupPrivatePeerPubkey names whom a private message went to). nil for a row that kept no
// whole key: one stored before the keys were kept.
static NSString *kqGroupTextRowAuthorKey(OCTMessageAbstract *message)
{
    NSString *key = message.messageText.groupSenderPubkey;
    if (key.length == 0 && ! [message isOutgoing]) {
        key = message.groupPrivatePeerPubkey;
    }
    NSCharacterSet *notHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet];
    if (key.length != 64 || [key rangeOfCharacterFromSet:notHex].location != NSNotFound) {
        return nil;
    }
    return key;
}

// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md Q16): the event of a group's row as the app keys its notification
// (NotificationCoordinator eventKey(of:)): a text by its id and its author's key, a file by its id, a message private to
// the group, a row of the history and a line by the row. nil for a row without an identifier.
static NSString *_Nullable kqGroupRowEventKey(OCTMessageAbstract *message)
{
    NSString *row = message.uniqueIdentifier.length > 0 ? [@"row:" stringByAppendingString:message.uniqueIdentifier] : nil;
    if (message.groupPrivateMessage || message.groupHistorySync || message.groupSystemMessage) {
        return row;
    }
    if (message.messageText) {
        return [OCTPushPreview groupTextEventKeyWithMessageId:(uint32_t)message.messageText.messageId
                                             senderPeerKeyHex:kqGroupTextRowAuthorKey(message)] ?: row;
    }
    return [OCTPushPreview groupFileEventKeyWithMsgIdHex:message.messageFile.groupMsgIdHashHex] ?: row;
}

// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): the author the moderation asks of for a row of the group, as the
// rows an entry takes name it: ours `selfKey`, a member's text the key it kept (kqGroupTextRowAuthorKey), a member's
// file the key frozen at receipt. nil for a row that kept none.
static NSString *_Nullable OCTGroupModerationAuthorOfRow(OCTMessageAbstract *message, NSString *_Nullable selfKey)
{
    if ([message isOutgoing]) {
        return selfKey;
    }
    return message.messageFile ? message.messageFile.groupSenderPubkey : kqGroupTextRowAuthorKey(message);
}

// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): whether a row of the group goes by a way of history, by `serve`,
// the entries held when the walk of the rows began (OCTGroupModerationServe); nil serves every row. At its time as the
// chat shows it; a message private to the group and a line are not asked of.
static BOOL OCTGroupModerationServesRow(OCTGroupModerationServe *_Nullable serve,
                                        OCTMessageAbstract *message,
                                        NSString *_Nullable selfKey)
{
    OCTMessageFile *file = message.messageFile;
    if (! serve || message.groupPrivateMessage || message.groupSystemMessage || (! file && ! message.messageText)) {
        return YES;
    }
    return [serve servesAuthor:OCTGroupModerationAuthorOfRow(message, selfKey)
                          what:file ? kOCTGroupModerationWhatFile : kOCTGroupModerationWhatMessage
                        anchor:file ? [OCTGroupModeration fileAnchorOfHex:file.groupMsgIdHashHex]
                                    : [OCTGroupModeration textAnchorOfId:(uint32_t)message.messageText.messageId]
                        timeMs:(int64_t)(MAX(0.0, [message shownDateInterval]) * 1000.0)];
}

// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): `packet` of a row of the group as a serve of the
// history makes it, with the row as OCTGroupModerationServesRow asks of it, so that the sync asks of it again right
// before it goes (OCTNgcGroupHistSync servesPacketBlock): a message private to the group, a line and a row of neither
// text nor file give a packet of no row.
static OCTNgcHistoryServePacket *OCTNgcHistoryServePacketOfRow(NSData *packet,
                                                              OCTMessageAbstract *message,
                                                              NSString *_Nullable selfKey)
{
    OCTMessageFile *file = message.messageFile;
    if (message.groupPrivateMessage || message.groupSystemMessage || (! file && ! message.messageText)) {
        return [OCTNgcHistoryServePacket packetOfNoRow:packet];
    }
    return [[OCTNgcHistoryServePacket alloc]
        initWithPacket:packet
                author:OCTGroupModerationAuthorOfRow(message, selfKey)
                  what:file ? kOCTGroupModerationWhatFile : kOCTGroupModerationWhatMessage
                anchor:file ? [OCTGroupModeration fileAnchorOfHex:file.groupMsgIdHashHex]
                            : [OCTGroupModeration textAnchorOfId:(uint32_t)message.messageText.messageId]
                timeMs:(int64_t)(MAX(0.0, [message shownDateInterval]) * 1000.0)];
}

// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): `packet` of the record of `file` (its end or its
// 02 53) as a serve of the history makes it, with the file as a new member's session asks of its records
// (moderationServedRecordFiles:groupNumber:).
static OCTNgcHistoryServePacket *OCTNgcHistoryServePacketOfRecord(NSData *packet, OCTGroupFileRecordFile *file)
{
    return [[OCTNgcHistoryServePacket alloc] initWithPacket:packet
                                                     author:[OCTNgcHskStore hexFromData:file.authorKey]
                                                       what:kOCTGroupModerationWhatFile
                                                     anchor:file.fileId
                                                     timeMs:(int64_t)file.sentTs * 1000];
}

// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of the whole `message` is a part of as a serve of the
// history sends it (02 6E, OCTGroupWholeRelayed packetWithMap:author:ids:): the map its first part keeps, the key of
// its author as the rows name it (ours `selfKey`, OCTGroupModerationAuthorOfRow) and the id of each part in their
// order. nil for a row of no whole, and for a whole a part of which is not here under its id in its place: gone, a
// message private to the group, of another author, or one of ours that waits as the rest of its whole has no id yet
// (a whole of ours takes the places of its parts once none waits, 7.1); and where its first keeps no map, one it
// cannot read or one of another count of parts. Read in the realm of the row, as the walks of the serves run on its
// queue.
static NSData *_Nullable OCTGroupWholeServedMapOfRow(OCTMessageAbstract *message, NSString *_Nullable selfKey)
{
    NSArray<OCTMessageAbstract *> *parts = [OCTRealmManager groupWholeRowsOfRowInItsRealm:message];
    NSString *author = parts.count > 0 ? OCTGroupModerationAuthorOfRow(parts.firstObject, selfKey) : nil;
    if (author.length == 0) {
        return nil;
    }
    NSMutableArray<NSString *> *ids = [NSMutableArray arrayWithCapacity:parts.count];
    NSInteger index = 1;
    for (OCTMessageAbstract *part in parts) {
        NSString *partAuthor = OCTGroupModerationAuthorOfRow(part, selfKey);
        if (part.groupWholeIndex != index++ || part.groupPrivateMessage || partAuthor == nil
            || [partAuthor caseInsensitiveCompare:author] != NSOrderedSame) {
            return nil;
        }
        [ids addObject:[NSString stringWithFormat:@"%08x", (uint32_t)part.messageText.messageId]];
    }
    return [OCTGroupWholeRelayed packetWithMap:parts.firstObject.messageText.groupWholeMap author:author ids:ids];
}

/// KHANDAQ (#48 packet copies): whether the group keeps a public text of this author under this message id that a
/// record of the history adds nothing to: one that came live, one proved theirs (-isGroupMessageAttributable:inChat:,
/// as the chat names it), or one they edited. The dedup by words misses it once an edit changed the words kept, and its
/// old words came back beside the edit as a second row. A relayed row nobody proved and nobody edited does not count:
/// K-01 keeps the words relayed under one id apart until the author proves some.
- (BOOL)isGroupTextHeldInChat:(OCTChat *)chat messageId:(uint32_t)messageId authorKeyHex:(NSString *)authorKeyHex
{
    if (chat == nil || messageId == 0 || authorKeyHex.length != 64) {
        return NO;
    }
    RLMResults *rows = [[self.dataSource managerGetRealmManager] groupPublicTextRowsInChat:chat
                                                                                 messageId:messageId
                                                                              authorKeyHex:authorKeyHex];
    for (OCTMessageAbstract *row in rows) {
        NSString *rowKey = kqGroupTextRowAuthorKey(row);
        if (rowKey == nil || [rowKey caseInsensitiveCompare:authorKeyHex] != NSOrderedSame) {
            continue;
        }
        if (! row.groupHistorySync || row.edited || [self isGroupMessageAttributable:row inChat:chat]) {
            return YES;
        }
    }
    return NO;
}

// Resolve a peer's frozen display name from a pubkey hex (reactor targets the author BY pubkey;
// iOS text rows carry only the frozen groupPeerName, so we map pubkey -> name via the peer list).
- (nullable NSString *)groupPeerNameForPubkeyHex:(NSString *)pubkeyHex chat:(OCTChat *)chat
{
    if (pubkeyHex.length == 0 || ! chat) {
        return nil;
    }
    RLMResults *peers = [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
    for (OCTGroupPeer *peer in peers) {
        if (peer.peerPublicKeyHex.length > 0
            && [peer.peerPublicKeyHex caseInsensitiveCompare:pubkeyHex] == NSOrderedSame
            && peer.peerName.length > 0) {
            return peer.peerName;
        }
    }
    return nil;
}

// KHANDAQ (inbox #73): the member's text a reaction names, among the rows with its message id: the one whose kept
// author key (kqGroupTextRowAuthorKey) is the packet's, as Android and the desktop find it. The author's name now
// decided it, read from the peers toxcore lists now, so a reaction to the text of an author not listed now (offline,
// gone, or never seen live: a text of the group's history) or of one renamed since was dropped. A row with another
// author's key is never taken; a row that kept no key goes by that name, as before, when no row with the key matches.
- (nullable OCTMessageAbstract *)groupTextRowForReactionInResults:(RLMResults<OCTMessageAbstract *> *)results
                                                        authorHex:(NSString *)authorHex
                                                             chat:(OCTChat *)chat
{
    OCTMessageAbstract *legacy = nil;
    NSString *authorName = nil;
    BOOL nameResolved = NO;

    for (OCTMessageAbstract *candidate in results) {
        if ([candidate isOutgoing]) {
            continue; // ours are found by our own key
        }

        NSString *rowKey = kqGroupTextRowAuthorKey(candidate);

        if (rowKey) {
            if ([rowKey caseInsensitiveCompare:authorHex] == NSOrderedSame) {
                return candidate;
            }
            continue;
        }

        if (legacy || candidate.groupSenderPeerId == 0) {
            continue;
        }

        if (! nameResolved) {
            authorName = [self groupPeerNameForPubkeyHex:authorHex chat:chat];
            nameResolved = YES;
        }

        if (authorName.length > 0 && [candidate.messageText.groupPeerName isEqualToString:authorName]) {
            legacy = candidate;
        }
    }

    return legacy;
}

// KHANDAQ (#192): incoming reaction broadcast (KQ NGC family):
// [0..5]=magic [6]=0x01 [7]=0x43 [8]=anchor_type(1=text message_id, 2=file groupMsgIdHashHex)
// [9..40]=anchor (type 1: msg_id in first 4 bytes BE, zero-padded; type 2: full 32-byte hash)
// [41..72]=author pubkey 32B (unused for type 2) [73..76]=ts u32 BE [77]=action [78]=emojiLen
// [79..]=emoji. Returns YES when the packet was a reaction (consumed).
- (BOOL)handleIncomingGroupReactionPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
                                                  peerId:(uint32_t)peerId
                                                    data:(NSData *)data
{
    if (data.length < 80) {
        return NO;
    }
    const uint8_t *b = data.bytes;
    if (b[0] != 0x66 || b[1] != 0x77 || b[2] != 0x88 || b[3] != 0x11 || b[4] != 0x34 || b[5] != 0x35
        || b[6] != 0x01 || b[7] != 0x43) {
        return NO;
    }
    uint8_t anchorType = b[8];
    BOOL add = (b[77] == 1);
    NSUInteger emLen = b[78];
    if (emLen < 1 || emLen > 16 || data.length < 79 + emLen) {
        return YES; // malformed, but it WAS a reaction packet — consume it
    }
    if (anchorType != 1 && anchorType != 2) {
        return YES; // unknown anchor kind
    }
    NSString *emoji = [[NSString alloc] initWithBytes:(b + 79) length:emLen encoding:NSUTF8StringEncoding];
    if (add && emoji.length == 0) {
        return YES;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    if (! chat) {
        return YES;
    }

    OCTMessageAbstract *found = nil;
    if (anchorType == 2) {
        // file / media / voice: anchor is the 32-byte groupMsgIdHashHex (globally unique & symmetric,
        // so no author disambiguation needed — the hash alone identifies the transfer).
        NSMutableString *hashHex = [NSMutableString stringWithCapacity:64];
        for (int i = 9; i < 41; i++) {
            [hashHex appendFormat:@"%02x", b[i]];
        }
        NSPredicate *predicate = [NSPredicate predicateWithFormat:
                     @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                     chat.uniqueIdentifier, hashHex];
        found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
    }
    else {
        const uint32_t messageId = ((uint32_t)b[9] << 24) | ((uint32_t)b[10] << 16)
                                   | ((uint32_t)b[11] << 8) | (uint32_t)b[12];
        if (messageId == 0) {
            // KHANDAQ (inbox #73): id 0 is a text still on its way, ours waiting in the outbox among them. It names no
            // text: Android drops it, and the desktop keeps no text under it.
            return YES;
        }
        NSMutableString *authorHex = [NSMutableString stringWithCapacity:64];
        for (int i = 41; i < 73; i++) {
            [authorHex appendFormat:@"%02x", b[i]];
        }

        NSString *selfHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        // KHANDAQ (inbox #74): or a key we had in the group before: a text of ours the history brought back.
        // KHANDAQ (23.12.2026): never a private message of the group, which takes no reaction: one that names it
        // (from another client, or a build before the rule) changes nothing and tells nobody, as an edit that names
        // one.
        if ((selfHex.length > 0 && [selfHex caseInsensitiveCompare:authorHex] == NSOrderedSame)
            || [self isOwnGroupKeyHex:authorHex inChat:chat]) {
            // reaction targets an OWN (outgoing) message
            NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                      @"chatUniqueIdentifier == %@ AND messageText.messageId == %d AND groupSenderPeerId == 0"
                                      @" AND groupPrivateMessage == NO",
                                      chat.uniqueIdentifier, (int32_t)messageId];
            found = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
        }
        else {
            // KHANDAQ (inbox #73): a member's text, by its id and the key its row kept of its author.
            NSPredicate *predicate = [NSPredicate predicateWithFormat:
                                      @"chatUniqueIdentifier == %@ AND messageText.messageId == %d AND groupSystemMessage == NO"
                                      @" AND groupPrivateMessage == NO",
                                      chat.uniqueIdentifier, (int32_t)messageId];
            found = [self groupTextRowForReactionInResults:[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                                                 authorHex:authorHex
                                                      chat:chat];
        }
    }
    if (! found) {
        return YES; // reactions never create rows for unknown originals
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): one that names a later part of a whole, as a client
    // before this version may send one, stands on the whole, at its first part, as one that names the first; a part
    // whose first is gone stands alone.
    if (found.groupWholeIndex > 1 && found.groupWholeFirst.length > 0) {
        OCTMessageAbstract *first = [realmManager objectWithUniqueIdentifier:found.groupWholeFirst
                                                                       class:[OCTMessageAbstract class]];
        if (first != nil && first.groupWholeIndex == 1) {
            found = first;
        }
    }

    NSString *reactorHex = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];
    if (reactorHex.length == 0) {
        return YES;
    }
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 32): nor a reaction of a member banned here.
    if (! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex
                                             author:reactorHex
                                               what:kOCTGroupModerationWhatReaction
                                             anchor:nil]) {
        return YES;
    }
    NSString *oldJson = found.reactionsJSON;
    NSString *current = kqGroupReactionsActorEmoji(oldJson, reactorHex);
    // KHANDAQ (#48 packet copies): the packet carries the state and the time it was sent, and toxcore may hand it over
    // again later, after newer ones of the member and after a restart. The newest of each member wins: one sent before
    // the newest kept changes nothing, nor does a copy of the newest, its second and its state. Another state in that
    // second goes as it came, the time kept as it is: a build before 01.12.2026 sends two quick taps in one second,
    // which a build since never does (-nextGroupReactionTimeForMessageKey:now:). A time of 0 is none, as before.
    const uint32_t sentAt = ((uint32_t)b[73] << 24) | ((uint32_t)b[74] << 16) | ((uint32_t)b[75] << 8) | (uint32_t)b[76];
    const uint32_t keptAt = sentAt != 0 ? kqGroupReactionsActorTime(oldJson, reactorHex) : 0;
    if (sentAt != 0 && sentAt < keptAt) {
        return YES;
    }
    const BOOL sameSecond = sentAt != 0 && sentAt == keptAt;
    if (sameSecond && (add ? [emoji isEqualToString:current] : current == nil)) {
        return YES;
    }
    // KHANDAQ (0.2.64): the same reaction coming again (history sync, a resend) is not news.
    // KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): nor is a newer packet of the reaction the member shows: they
    // stay where they are under its emoji, and its chip where it is; only the time of the packet is kept (newestAt).
    NSString *newJson = (add && [emoji isEqualToString:current])
        ? oldJson : kqGroupReactionsApplyActor(oldJson, reactorHex, emoji, add);
    // KHANDAQ (MSG-46): what shows changed, which the mark of the chat list follows.
    const BOOL changed = newJson == nil ? oldJson != nil : ! [newJson isEqualToString:oldJson];
    // KHANDAQ (#48 packet copies): news only when it shows: a 13th emoji the row refuses tells nobody.
    BOOL isNewReaction = add && ! [emoji isEqualToString:current]
        && [emoji isEqualToString:kqGroupReactionsActorEmoji(newJson, reactorHex)];
    // KHANDAQ (MSG-46): a reaction that shows anew takes the time the list of who reacted shows; a copy of it, and a
    // newer packet of the same reaction, leave the one kept.
    const uint32_t newestAt = (sentAt != 0 && ! sameSecond) ? sentAt : 0;
    const uint32_t shownAt = isNewReaction
        ? kqGroupReactionsShownTime(sentAt, (uint32_t)[[NSDate date] timeIntervalSince1970]) : 0;
    if (newestAt != 0 || shownAt != 0) {
        newJson = kqGroupReactionsWithActorTimes(newJson, reactorHex, newestAt, shownAt);
    }
    if (newJson != oldJson && ! [newJson isEqualToString:oldJson]) {
        [realmManager updateObject:found withBlock:^(OCTMessageAbstract *msg) {
            msg.reactionsJSON = newJson;
        }];
    }

    NSString *ownGroupKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    BOOL reactorIsUs = ownGroupKeyHex.length > 0 && [ownGroupKeyHex caseInsensitiveCompare:reactorHex] == NSOrderedSame;
    // KHANDAQ (task 19 B): the mark of the chat list (docs/DESIGN-chatlist-badges.md §2.1): a new reaction of someone
    // else to ours makes one, one taken back takes it; the same again changes nothing. KHANDAQ (MSG-46): one taken
    // away by an emoji the message has no room for (a 13th) takes it too, as on Android.
    if (changed) {
        BOOL counts = [OCTChatBadgeRules reactionCountsOnOurs:[found isOutgoing]
                                                       fromUs:reactorIsUs || [self isOwnGroupKeyHex:reactorHex inChat:chat]
                                                      blocked:[OCTChatBadgeRules isBlockedKey:reactorHex]];
        [realmManager setChatBadgeReactionOnMessage:found actor:reactorHex emoji:(isNewReaction && counts) ? emoji : nil];
    }
    // KHANDAQ (inbox #73): ours, not merely a row with no peer number: a text of the group's history whose author was
    // not listed when it came has none either, and it is the member's. KHANDAQ (GRP-09): a hidden member's tells of
    // nothing (docs/DESIGN-group-mentions-hidden.md 3.3 rule 3).
    if (isNewReaction && ! reactorIsUs && [found isOutgoing] && ! [self isGroupMemberHiddenWithKey:reactorHex]) {
        id<OCTSubmanagerChats> chats = [self.dataSource managerGetChats];
        if ([chats isKindOfClass:[OCTSubmanagerChatsImpl class]]) {
            NSMutableString *anchorHex = [NSMutableString stringWithCapacity:64];
            for (int i = 9; i < 41; i++) {
                [anchorHex appendFormat:@"%02X", b[i]];
            }
            [(OCTSubmanagerChatsImpl *)chats postReactionOnOwnMessage:found
                                                                emoji:emoji
                                                          reactorName:[self groupPeerNameForPubkeyHex:reactorHex chat:chat]
                                                             eventKey:[NSString stringWithFormat:@"r:%@:%@", anchorHex, emoji]];
        }
    }
    return YES;
}

- (void)toggleReactionOnGroupMessage:(OCTMessageAbstract *)message
                               emoji:(NSString *)emoji
                              inChat:(OCTChat *)chat
{
    if (! message || (! message.messageText && ! message.messageFile) || emoji.length == 0
        || [emoji lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > 16 || ! chat) {
        return;
    }
    // KHANDAQ (23.12.2026): a private message of the group takes no reaction, as a reaction goes to the whole group
    // (the menu offers none on one): the row stays as it is and nothing goes, whoever asks.
    if (message.groupPrivateMessage) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *cur = kqGroupReactionsActorEmoji(message.reactionsJSON, kKQGroupOwnReactionMarker);
    BOOL add = ! [emoji isEqualToString:cur];
    NSString *newJson = kqGroupReactionsApplyActor(message.reactionsJSON, kKQGroupOwnReactionMarker, emoji, add);
    // KHANDAQ (MSG-46): ours given now, for the list of who reacted.
    if (add) {
        newJson = kqGroupReactionsWithActorTimes(newJson, kKQGroupOwnReactionMarker, 0,
                                                 (uint32_t)[[NSDate date] timeIntervalSince1970]);
    }
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *msg) {
        msg.reactionsJSON = newJson;
    }];

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    NSString *own = kqGroupReactionsActorEmoji(message.reactionsJSON, kKQGroupOwnReactionMarker);

    // FILE / media / voice: anchor on the globally-unique groupMsgIdHashHex (type 2).
    // KHANDAQ (0.2.63): the author of the file goes along, as Android sends it. Up to 0.2.62 it went out
    // zero, and Android matches a file anchor by the author together with the hash, so it dropped every
    // reaction an iPhone set on a group file. Our own file: our key in the group; a peer's file: the key
    // frozen at receipt. A row from before that key was kept goes out zero, as before (the receivers of
    // 0.2.63 find a zero-author file anchor by its hash alone).
    if (message.messageFile) {
        NSString *hashHex = message.messageFile.groupMsgIdHashHex;
        if (hashHex.length != 64) {
            return; // no shared file anchor yet (reaction still stored locally above)
        }
        // KHANDAQ (inbox #73): the key the file kept goes first. A file of the group's history whose author was not
        // listed when it came has no peer number either, and it went out under our own key.
        NSString *fileAuthorHex = message.messageFile.groupSenderPubkey;
        if (fileAuthorHex.length != 64 && message.groupSenderPeerId == 0) {
            fileAuthorHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        }
        NSData *pkt = [self kqGroupReactionPacketForMsgIdHash:hashHex
                                                    authorHex:fileAuthorHex
                                                        emoji:(own ?: @"*")
                                                          add:(own != nil)
                                                         time:[self nextGroupReactionTimeInChat:chat anchorHex:hashHex]];
        if (pkt) {
            [tox groupSendCustomPacket:pkt groupNumber:groupNumber lossless:YES error:nil];
        }
        if (add && message.groupSenderPeerId != 0) {
            [self wakeAuthorOfGroupMessage:message authorHex:fileAuthorHex anchorHex:hashHex emoji:emoji inChat:chat];
        }
        return;
    }

    // resolve the message AUTHOR's pubkey (for the wire anchor). KHANDAQ (inbox #73): the key the row kept of its
    // author (kqGroupTextRowAuthorKey), as Android and the desktop send the key of their entry. It went by the name the
    // row froze among the peers listed now, then by the volatile peerId, so an author offline, gone or renamed went out
    // as nobody or as another member, and a text of the group's history with no peer number as ours. A row that kept
    // no key goes as before: ours under our key, another by the name, then by the peerId.
    int32_t messageId = (int32_t)message.messageText.messageId;
    if (messageId == 0) {
        return; // pending send has no shared id yet
    }
    NSString *authorHex = kqGroupTextRowAuthorKey(message);
    if (authorHex == nil && message.groupSenderPeerId == 0) {
        authorHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }
    else if (authorHex == nil) {
        NSString *authorName = message.messageText.groupPeerName;
        if (authorName.length > 0) {
            RLMResults *peers = [realmManager groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
            for (OCTGroupPeer *peer in peers) {
                if ([peer.peerName isEqualToString:authorName] && peer.peerPublicKeyHex.length > 0) {
                    authorHex = peer.peerPublicKeyHex;
                    break;
                }
            }
        }
        if (authorHex.length == 0) {
            authorHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                          peerId:(uint32_t)message.groupSenderPeerId error:nil];
        }
    }
    if (authorHex.length != 64) {
        return; // cannot address the author -> local-only reaction (still stored above)
    }

    NSData *pkt = [self kqGroupReactionPacketForMessageId:messageId
                                               authorHex:authorHex
                                                   emoji:(own ?: @"*")
                                                     add:(own != nil)
                                                    time:[self nextGroupReactionTimeInChat:chat
                                                                                 anchorHex:[NSString stringWithFormat:@"%08X", (uint32_t)messageId]]];
    if (pkt) {
        [tox groupSendCustomPacket:pkt groupNumber:groupNumber lossless:YES error:nil];
    }
    if (add && message.groupSenderPeerId != 0) {
        // The anchor as it goes on the wire: the message id, big-endian, then zeros to 32 bytes.
        NSString *anchorHex = [[NSString stringWithFormat:@"%08X", (uint32_t)messageId]
                               stringByPaddingToLength:64 withString:@"0" startingAtIndex:0];
        [self wakeAuthorOfGroupMessage:message authorHex:authorHex anchorHex:anchorHex emoji:emoji inChat:chat];
    }
}

/// KHANDAQ (#48 packet copies): the time of a reaction of ours, kqNextGroupReactionTime for the message `messageKey`
/// ("<chat>:<anchor>"), kept for the kKQGroupReactionsSentLimit messages reacted on last. Each of ours on a message goes
/// after the one before it, two quick taps in one second too: the members keep the newest of each member by its time.
- (uint32_t)nextGroupReactionTimeForMessageKey:(NSString *)messageKey now:(uint32_t)now
{
    @synchronized(self) {
        if (self.groupReactionsSentAt == nil) {
            self.groupReactionsSentAt = [NSMutableDictionary dictionary];
            self.groupReactionsSentOrder = [NSMutableArray array];
        }
        uint32_t time = kqNextGroupReactionTime([self.groupReactionsSentAt[messageKey] unsignedIntValue], now);
        self.groupReactionsSentAt[messageKey] = @(time);
        [self.groupReactionsSentOrder removeObject:messageKey];
        [self.groupReactionsSentOrder addObject:messageKey];
        while (self.groupReactionsSentOrder.count > kKQGroupReactionsSentLimit) {
            [self.groupReactionsSentAt removeObjectForKey:self.groupReactionsSentOrder.firstObject];
            [self.groupReactionsSentOrder removeObjectAtIndex:0];
        }
        return time;
    }
}

- (uint32_t)nextGroupReactionTimeInChat:(OCTChat *)chat anchorHex:(NSString *)anchorHex
{
    return [self nextGroupReactionTimeForMessageKey:[NSString stringWithFormat:@"%@:%@", chat.uniqueIdentifier, anchorHex.uppercaseString]
                                                now:(uint32_t)[[NSDate date] timeIntervalSince1970]];
}

/// KHANDAQ (#48 packet copies): kqNextGroupReactionTime, for the tests.
+ (uint32_t)nextGroupReactionTimeAfter:(uint32_t)sentBefore now:(uint32_t)now
{
    return kqNextGroupReactionTime(sentBefore, now);
}

/// KHANDAQ (0.2.64): a reaction to a member's message wakes that member once, when the member is one of our
/// contacts and is away (docs/PUSH_PREVIEWS.md, "Group presence"). The contact is the one whose presence
/// holds the hash of this group and the author's key in it.
- (void)wakeAuthorOfGroupMessage:(OCTMessageAbstract *)message
                       authorHex:(NSString *)authorHex
                       anchorHex:(NSString *)anchorHex
                           emoji:(NSString *)emoji
                          inChat:(OCTChat *)chat
{
    id<OCTSubmanagerChats> chats = [self.dataSource managerGetChats];
    if (! [chats isKindOfClass:[OCTSubmanagerChatsImpl class]] || authorHex.length != 64 || anchorHex.length != 64) {
        return;
    }

    NSString *chatIdHex = chat.groupChatIdHex;
    if (chatIdHex.length != 64) {
        chatIdHex = [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
    }
    OCTFriend *author = [self groupReactionWakeContactForAuthorHex:authorHex chatIdHex:chatIdHex inChat:chat];
    if (author == nil) {
        return;
    }

    OCTSubmanagerChatsImpl *chatsImpl = (OCTSubmanagerChatsImpl *)chats;
    NSMutableDictionary<NSString *, id> *fields = [chatsImpl pushPreviewFieldsWithKind:kOCTPushPreviewKindReaction];
    fields[@"e"] = emoji;
    if (message.messageFile != nil) {
        fields[@"rk"] = [OCTPushPreview kindForFileName:message.messageFile.fileName];
    }
    else {
        fields[@"rk"] = kOCTPushPreviewKindText;
        NSString *text = [OCTPushPreview previewTextFromMessageText:message.messageText.text];
        if (text.length > 0) {
            fields[@"b"] = text;
        }
    }
    if (chat.groupName.length > 0) {
        fields[@"g"] = chat.groupName;
    }
    fields[@"gid"] = chatIdHex.uppercaseString;
    fields[@"h"] = [NSString stringWithFormat:@"r:%@:%@", anchorHex.uppercaseString, emoji];
    [chatsImpl sendPreviewWakeToFriend:author fields:fields];
}

/// The contact a reaction of ours to a text or a file of the member with this key wakes: the one whose presence holds
/// the hash of this group and the author's key in it, while that contact is away. KHANDAQ (inbox #50, 29.11.2026): not
/// for a member that left or was removed, whom the wakes of our texts and files leave out (`left` of
/// -groupWakeMembersOfChat:...). Their contact keeps the presence of the group, and the wake took them their own text
/// and the emoji.
- (nullable OCTFriend *)groupReactionWakeContactForAuthorHex:(NSString *)authorHex
                                                   chatIdHex:(NSString *)chatIdHex
                                                      inChat:(OCTChat *)chat
{
    NSString *presenceHash = [OCTPushPreview groupPresenceHashForChatIdHex:chatIdHex peerPublicKeyHex:authorHex];
    if (presenceHash == nil) {
        return nil;
    }

    OCTFriend *author = nil;
    RLMResults *friends = [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTFriend class] predicate:nil];
    for (OCTFriend *friend in friends) {
        if ([OCTPushPreview friendPublicKey:friend.publicKey hasGroupPresenceHash:presenceHash]) {
            author = friend;
            break;
        }
    }
    if (author == nil || author.isConnected) {
        return nil;
    }

    NSMutableArray<NSString *> *left = [NSMutableArray array];
    [self groupWakeMembersOfChat:chat
                     groupNumber:(OCTToxGroupNumber)chat.groupNumber
                       chatIdHex:NULL
                         members:[NSMutableArray array]
                       connected:[NSMutableArray array]
                            left:left];
    return [left containsObject:authorHex.lowercaseString] ? nil : author;
}

/// KHANDAQ (0.2.64): our group presence goes to the friends online a little after groups connect: every
/// group connects at launch, and a new one when it is joined or created.
- (void)scheduleGroupPresenceBroadcast
{
    self.groupPresenceBroadcastGeneration += 1;
    NSUInteger generation = self.groupPresenceBroadcastGeneration;
    __weak OCTSubmanagerGroupsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(10 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        OCTSubmanagerGroupsImpl *strongSelf = weakSelf;
        if (strongSelf == nil || strongSelf.groupPresenceBroadcastGeneration != generation) {
            return;
        }
        id<OCTSubmanagerChats> chats = [strongSelf.dataSource managerGetChats];
        if ([chats isKindOfClass:[OCTSubmanagerChatsImpl class]]) {
            [(OCTSubmanagerChatsImpl *)chats broadcastGroupPresenceToConnectedFriends];
        }
    });
}

#pragma mark - Group message wakes (0.2.69)

/// KHANDAQ (0.2.69, group message wakes): our 190/03 sets go to the friends online a little after a group is muted,
/// unmuted or left, or a member muted or unmuted; a run of such changes sends them once. Main queue.
- (void)scheduleGroupWakeBroadcast
{
    self.groupWakeBroadcastGeneration += 1;
    NSUInteger generation = self.groupWakeBroadcastGeneration;
    __weak OCTSubmanagerGroupsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTGroupWakeBroadcastDelaySec * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        OCTSubmanagerGroupsImpl *strongSelf = weakSelf;
        if (strongSelf == nil || strongSelf.groupWakeBroadcastGeneration != generation) {
            return;
        }
        id<OCTSubmanagerChats> chats = [strongSelf.dataSource managerGetChats];
        if ([chats isKindOfClass:[OCTSubmanagerChatsImpl class]]) {
            [(OCTSubmanagerChatsImpl *)chats broadcastGroupWakeToConnectedFriends];
        }
    });
}

/// KHANDAQ (0.2.69, group message wakes): toxcore took a text of ours for the group and gave it this id. Any queue.
- (void)wakeAwayContactsForGroupTextWithMessageId:(uint32_t)messageId
                                             text:(NSString *)text
                                      groupNumber:(OCTToxGroupNumber)groupNumber
{
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 62): our own event wakes nobody: those who take it are not
    // notified of it, so no push preview goes for it.
    if ([OCTForumTopicRules readEvent:text].event != nil) {
        return;
    }
    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        NSString *body = [OCTPushPreview previewTextFromMessageText:text];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): the topic the text stands in, by its block.
        NSString *topic = [OCTForumTopicRules readBlock:text].topic;
        [weakSelf wakeAwayContactsInGroupNumber:groupNumber
                                           kind:kOCTPushPreviewKindText
                                           body:(body.length > 0 ? body : nil)
                                    extraFields:(topic != nil ? @{@"tid": topic} : nil)
                                  mentionedKeys:[OCTPushPreview mentionedMemberKeysInText:text]
                                  eventKeyBlock:^NSString *(NSString *ownKey) {
            return [OCTPushPreview groupTextEventKeyWithMessageId:messageId senderPeerKeyHex:ownKey];
        }];
    });
}

/// KHANDAQ (0.2.69, group message wakes): a text of ours has to wait for the group, because nobody else is connected
/// in it, it is not connected, or older texts wait before it. It wakes the away contacts now: toxcore gives a text its
/// id only when it goes, so the preview has no event key and carries our key in the group (`gp`). When it goes later,
/// nobody is woken for it again. Any queue.
- (void)wakeAwayContactsForWaitingGroupText:(NSString *)text groupNumber:(OCTToxGroupNumber)groupNumber
{
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 62): our own event wakes nobody: those who take it are not
    // notified of it, so no push preview goes for it.
    if ([OCTForumTopicRules readEvent:text].event != nil) {
        return;
    }
    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        NSString *body = [OCTPushPreview previewTextFromMessageText:text];
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): the topic the text stands in, by its block.
        NSString *topic = [OCTForumTopicRules readBlock:text].topic;
        [weakSelf wakeAwayContactsInGroupNumber:groupNumber
                                           kind:kOCTPushPreviewKindText
                                           body:(body.length > 0 ? body : nil)
                                    extraFields:(topic != nil ? @{@"tid": topic} : nil)
                                  mentionedKeys:[OCTPushPreview mentionedMemberKeysInText:text]
                                  eventKeyBlock:nil];
    });
}

/// KHANDAQ (0.2.69, group message wakes): the first offer of a file of ours went to the group, or the file began to
/// wait for it (-sendFileAtPath:toChat:...). Once per file in a run: a file whose sending starts again, or that
/// waited, wakes nobody again. Main queue.
- (void)wakeAwayContactsForGroupFileWithMsgIdHex:(NSString *)msgIdHex
                                        fileName:(NSString *)fileName
                                     groupNumber:(OCTToxGroupNumber)groupNumber
{
    NSString *eventKey = [OCTPushPreview groupFileEventKeyWithMsgIdHex:msgIdHex];
    if (eventKey == nil || [self.groupFileWakesSent containsObject:eventKey]) {
        return;
    }
    [self.groupFileWakesSent addObject:eventKey];

    // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): one wake for an album, at its item 0, which says what the
    // whole album holds; its other items wake nobody.
    if (! [OCTPushPreview albumFileWakes:msgIdHex]) {
        return;
    }
    NSMutableDictionary<NSString *, id> *album = [NSMutableDictionary dictionary];
    [OCTPushPreview addAlbumWakeFields:album forFileIdHex:msgIdHex];

    NSString *kind = album[@"k"] ?: [OCTPushPreview kindForFileName:fileName];
    NSString *body = album.count == 0 && [kind isEqualToString:kOCTPushPreviewKindFile] && fileName.length > 0 ? fileName : nil;
    // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line wakes nobody; its wake says it.
    [OCTPushPreview addForwardWakeFields:album forFileIdHex:msgIdHex];
    [album removeObjectForKey:@"k"];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): the topic the file stands in, by its id.
    NSString *topic = [OCTForumTopicRules fileTopicOfId:msgIdHex inGroup:YES];
    album[@"tid"] = topic;
    [self wakeAwayContactsInGroupNumber:groupNumber
                                   kind:kind
                                   body:body
                            extraFields:album
                          eventKeyBlock:^NSString *(NSString *ownKey) {
        return eventKey;
    }];
}

/**
 * KHANDAQ (0.2.69, group message wakes): a text or a file of ours went to the group, or a text of ours began to wait
 * for it (docs/PUSH_PREVIEWS.md, "Group message wakes"). A member of it, there now or saved and not gone, that is not
 * connected wakes the one contact whose 190/03 set claims it, when that contact is offline and we have its K and push
 * address; three seconds later, if the member is still not connected and the contact still offline, one wake goes with
 * the preview. No retries: the contact's app brings the message by the group's history sync when it connects.
 * `eventKeyBlock` gives the event key from our own key in the group; it is nil for a text that waits, whose preview
 * carries that key as `gp` instead. Main queue.
 */
- (void)wakeAwayContactsInGroupNumber:(OCTToxGroupNumber)groupNumber
                                 kind:(NSString *)kind
                                 body:(nullable NSString *)body
                        eventKeyBlock:(nullable NSString *_Nullable (^)(NSString *ownKey))eventKeyBlock
{
    [self wakeAwayContactsInGroupNumber:groupNumber kind:kind body:body extraFields:nil mentionedKeys:nil
                          eventKeyBlock:eventKeyBlock];
}

- (void)wakeAwayContactsInGroupNumber:(OCTToxGroupNumber)groupNumber
                                 kind:(NSString *)kind
                                 body:(nullable NSString *)body
                          extraFields:(nullable NSDictionary<NSString *, id> *)extraFields
                        eventKeyBlock:(nullable NSString *_Nullable (^)(NSString *ownKey))eventKeyBlock
{
    [self wakeAwayContactsInGroupNumber:groupNumber kind:kind body:body extraFields:extraFields mentionedKeys:nil
                          eventKeyBlock:eventKeyBlock];
}

/// KHANDAQ (media albums): as -wakeAwayContactsInGroupNumber:kind:body:eventKeyBlock:, with `extraFields` in the preview
/// too (an album's `al`, `an`, `av` and `ac`). KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 4): the
/// preview of a contact whose member `mentionedKeys` lists (a text's mention block) carries `m`. Main queue.
- (void)wakeAwayContactsInGroupNumber:(OCTToxGroupNumber)groupNumber
                                 kind:(NSString *)kind
                                 body:(nullable NSString *)body
                          extraFields:(nullable NSDictionary<NSString *, id> *)extraFields
                        mentionedKeys:(nullable NSArray<NSString *> *)mentionedKeys
                        eventKeyBlock:(nullable NSString *_Nullable (^)(NSString *ownKey))eventKeyBlock
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    if (! [[self.dataSource managerGetChats] isKindOfClass:[OCTSubmanagerChatsImpl class]]
            || [self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    // Only a contact that sent a 190/03 set can be woken; while none did, toxcore is not asked anything.
    NSMutableDictionary<NSString *, NSArray<NSString *> *> *wakeSets = [NSMutableDictionary dictionary];
    for (OCTFriend *friend in [realmManager objectsWithClass:[OCTFriend class] predicate:nil]) {
        NSArray<NSString *> *hashes = [OCTPushPreview groupWakeHashesForFriendPublicKey:friend.publicKey];
        if (hashes.count > 0) {
            wakeSets[friend.publicKey] = hashes;
        }
    }
    OCTChat *chat = wakeSets.count > 0 ? [realmManager chatWithGroupNumber:groupNumber] : nil;
    if (chat == nil) {
        return;
    }

    NSMutableArray<NSString *> *members = [NSMutableArray array];
    NSMutableArray<NSString *> *connected = [NSMutableArray array];
    NSMutableArray<NSString *> *left = [NSMutableArray array];
    NSString *chatIdHex = nil;
    NSString *ownKey = [self groupWakeMembersOfChat:chat
                                        groupNumber:groupNumber
                                          chatIdHex:&chatIdHex
                                            members:members
                                          connected:connected
                                               left:left];
    NSString *eventKey = (ownKey != nil && eventKeyBlock != nil) ? eventKeyBlock(ownKey) : nil;
    if (chatIdHex == nil || ownKey == nil || (eventKeyBlock != nil && eventKey == nil)) {
        return;
    }

    NSDictionary<NSString *, NSString *> *claims = [OCTPushPreview groupWakeMembersForChatIdHex:chatIdHex
                                                                                     memberKeys:members
                                                                                  connectedKeys:connected
                                                                                         ownKey:ownKey
                                                                                       leftKeys:left
                                                                                contactWakeSets:wakeSets];
    NSMutableDictionary<NSString *, NSString *> *targets = [NSMutableDictionary dictionary];
    for (NSString *contactKey in claims) {
        OCTFriend *friend = [realmManager friendWithPublicKey:contactKey];
        if (friend != nil && ! friend.isConnected && [OCTPushUrlValidator isAllowedPushURL:friend.pushToken]
                && [OCTPushPreview peerKeyForFriendPublicKey:contactKey] != nil) {
            targets[contactKey] = claims[contactKey];
        }
    }
    if (targets.count == 0) {
        return;
    }

    NSMutableDictionary<NSString *, id> *own = [(OCTSubmanagerChatsImpl *)[self.dataSource managerGetChats] pushPreviewFieldsWithKind:kind];
    if (extraFields.count > 0) {
        [own addEntriesFromDictionary:extraFields];
    }
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): the topic it stands in, with the title held here, read
    // once there is someone to wake.
    NSString *topicId = own[@"tid"];
    [own removeObjectForKey:@"tid"];
    [OCTPushPreview addForumTopicWakeFields:own
                                    topicId:topicId
                                      title:[self.forumTopics titleHeldOfTopic:topicId chatId:chatIdHex]];
    NSDictionary<NSString *, id> *fields = [OCTPushPreview groupWakeFieldsWithFields:own
                                                                                body:body
                                                                           groupName:chat.groupName
                                                                           chatIdHex:chatIdHex
                                                                            eventKey:eventKey
                                                                    senderPeerKeyHex:ownKey];
    if (fields == nil) {
        return;
    }

    NSString *chatUniqueIdentifier = chat.uniqueIdentifier;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTGroupMessageWakeRecheckSec * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        id<OCTSubmanagerChats> chats = [self.dataSource managerGetChats];
        OCTRealmManager *realm = [self.dataSource managerGetRealmManager];
        OCTChat *current = [realm objectWithUniqueIdentifier:chatUniqueIdentifier class:[OCTChat class]];
        if (! [chats isKindOfClass:[OCTSubmanagerChatsImpl class]] || current == nil || current.isInvalidated
                || current.groupNumber < 0 || [self isGroupNumberBeingLeft:(OCTToxGroupNumber)current.groupNumber]) {
            return;
        }

        NSMutableArray<NSString *> *connectedNow = [NSMutableArray array];
        [self groupWakeMembersOfChat:current
                         groupNumber:(OCTToxGroupNumber)current.groupNumber
                           chatIdHex:NULL
                             members:nil
                           connected:connectedNow
                                left:nil];
        for (NSString *contactKey in targets) {
            OCTFriend *friend = [realm friendWithPublicKey:contactKey];
            if (friend == nil || friend.isConnected || [connectedNow containsObject:targets[contactKey]]) {
                continue;
            }
            NSNumber *mentioned = [OCTPushPreview mentionFieldForKind:kind
                                                        mentionedKeys:mentionedKeys ?: @[]
                                                         memberKeyHex:targets[contactKey]];
            NSDictionary<NSString *, id> *theirs = fields;
            if (mentioned != nil) {
                NSMutableDictionary<NSString *, id> *withMention = [fields mutableCopy];
                withMention[@"m"] = mentioned;
                theirs = withMention;
            }
            [(OCTSubmanagerChatsImpl *)chats sendPreviewWakeToFriend:friend fields:theirs];
        }
    });
}

/**
 * KHANDAQ (0.2.69, group message wakes): the members of the group as a wake sees them, keys in lower case. `connected`
 * gets the members toxcore lists now and has a connection to; `left`, those that said they are leaving, which are out
 * of the group already. Unless `members` is nil, it gets every member key this device knows there: the members listed
 * now and the saved ones. toxcore keeps a member saved after it leaves or is removed, so a saved member no longer on
 * the record of joins (a leave or a removal takes it off) goes to `left` as well. Returns our own key there, nil when
 * toxcore has no such group.
 * Main queue.
 */
- (nullable NSString *)groupWakeMembersOfChat:(OCTChat *)chat
                                  groupNumber:(OCTToxGroupNumber)groupNumber
                                    chatIdHex:(NSString *_Nullable *_Nullable)chatIdHex
                                      members:(nullable NSMutableArray<NSString *> *)members
                                    connected:(NSMutableArray<NSString *> *)connected
                                         left:(nullable NSMutableArray<NSString *> *)left
{
    __block NSString *ownKey = nil;
    __block NSString *toxChatIdHex = nil;
    __block NSArray<NSString *> *savedKeys = @[];
    NSMutableArray<NSArray *> *listed = [NSMutableArray array];
    // The chat is a Realm object of this thread: the block on the tox queue gets plain values.
    NSString *storedChatIdHex = chat.groupChatIdHex;
    const BOOL needsToxChatIdHex = chatIdHex != NULL && storedChatIdHex.length != 64;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        ownKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil].lowercaseString;
        if (needsToxChatIdHex) {
            toxChatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        }

        NSError *selfError = nil;
        const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfError];
        for (NSDictionary *peer in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
            const uint32_t peerId = [peer[@"peerId"] unsignedIntValue];
            if (selfError == nil && peerId == selfPeerId) {
                continue;
            }
            NSString *key = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil].lowercaseString;
            if (key.length != 64) {
                continue;
            }
            const BOOL isConnected = [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil]
                != OCTToxConnectionStatusNone;
            [listed addObject:@[@(peerId), key, @(isConnected)]];
        }

        if (members != nil) {
            savedKeys = [tox groupSavedPeerPublicKeyHexesForGroupNumber:groupNumber error:nil];
        }
    }];

    if (chatIdHex != NULL) {
        *chatIdHex = storedChatIdHex.length == 64 ? storedChatIdHex : (toxChatIdHex.length == 64 ? toxChatIdHex : nil);
    }

    NSString *chatKey = chat.uniqueIdentifier;
    const BOOL anyLeaving = [self hasGroupLeaveNoticesForChatKey:chatKey];
    const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
    for (NSArray *peer in listed) {
        NSString *key = peer[1];
        if ([key isEqualToString:ownKey]) {
            continue;
        }
        [members addObject:key];
        if (anyLeaving && [self isGroupPeerLeavingForChatKey:chatKey peerId:[peer[0] unsignedIntValue] publicKeyHex:key at:now]) {
            [left addObject:key];
        }
        else if ([peer[2] boolValue]) {
            [connected addObject:key];
        }
    }

    for (NSString *saved in savedKeys) {
        NSString *key = saved.lowercaseString;
        if ([key isEqualToString:ownKey] || [members containsObject:key]) {
            continue;
        }
        [members addObject:key];
        if (! [self hasPersistentlyAnnouncedJoinForChat:chat pubkeyLower:key]) {
            [left addObject:key];
        }
    }

    return ownKey.length == 64 ? ownKey : nil;
}

// KHANDAQ (#48 packet copies): `time` is the second it goes with (-nextGroupReactionTimeForMessageKey:now:).
- (NSData *)kqGroupReactionPacketForMessageId:(int32_t)messageId
                                    authorHex:(NSString *)authorHex
                                        emoji:(NSString *)emoji
                                          add:(BOOL)add
                                         time:(uint32_t)time
{
    NSData *em = [emoji dataUsingEncoding:NSUTF8StringEncoding];
    if (authorHex.length != 64 || em.length < 1 || em.length > 16) {
        return nil;
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:79 + em.length];
    const uint8_t header[9] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01 }; // ..anchor_type 1
    [pkt appendBytes:header length:9];
    // anchor: message_id (4 bytes BE) zero-padded to 32
    uint32_t mid = (uint32_t)messageId;
    const uint8_t midbe[4] = {
        (uint8_t)((mid >> 24) & 0xFF), (uint8_t)((mid >> 16) & 0xFF),
        (uint8_t)((mid >> 8) & 0xFF), (uint8_t)(mid & 0xFF)
    };
    [pkt appendBytes:midbe length:4];
    const uint8_t zeros[28] = {0};
    [pkt appendBytes:zeros length:28];
    // author pubkey 32 bytes
    for (int i = 0; i < 64; i += 2) {
        unsigned int v = 0;
        [[NSScanner scannerWithString:[authorHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&v];
        uint8_t byte = (uint8_t)v;
        [pkt appendBytes:&byte length:1];
    }
    uint32_t ts = time;
    const uint8_t tsbe[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tsbe length:4];
    const uint8_t action = add ? 1 : 0;
    [pkt appendBytes:&action length:1];
    const uint8_t emLen = (uint8_t)em.length;
    [pkt appendBytes:&emLen length:1];
    [pkt appendData:em];
    return pkt;
}

// KHANDAQ (#192): file/media/voice reaction packet — anchor_type 2, the full 32-byte
// groupMsgIdHashHex sits in bytes[9..40]. Layout otherwise identical to the message-id variant.
// KHANDAQ (0.2.63): the author slot [41..72] carries the file's author (authorHex, 64 hex digits):
// Android finds a file anchor by the author together with the hash. Any other authorHex (nil, a row
// that never kept its author) leaves the slot zero, which the receivers of 0.2.63 take as "the hash
// alone".
- (NSData *)kqGroupReactionPacketForMsgIdHash:(NSString *)msgIdHashHex
                                    authorHex:(NSString *)authorHex
                                        emoji:(NSString *)emoji
                                          add:(BOOL)add
{
    return [self kqGroupReactionPacketForMsgIdHash:msgIdHashHex
                                         authorHex:authorHex
                                             emoji:emoji
                                               add:add
                                              time:(uint32_t)[[NSDate date] timeIntervalSince1970]];
}

// KHANDAQ (#48 packet copies): `time` is the second it goes with (-nextGroupReactionTimeForMessageKey:now:).
- (NSData *)kqGroupReactionPacketForMsgIdHash:(NSString *)msgIdHashHex
                                    authorHex:(NSString *)authorHex
                                        emoji:(NSString *)emoji
                                          add:(BOOL)add
                                         time:(uint32_t)time
{
    NSData *em = [emoji dataUsingEncoding:NSUTF8StringEncoding];
    if (msgIdHashHex.length != 64 || em.length < 1 || em.length > 16) {
        return nil;
    }
    uint8_t author[32] = {0};
    if (authorHex.length == 64) {
        for (int i = 0; i < 32; i++) {
            unsigned int v = 0;
            NSScanner *scanner = [NSScanner scannerWithString:[authorHex substringWithRange:NSMakeRange(2 * i, 2)]];
            if (! [scanner scanHexInt:&v] || ! scanner.isAtEnd) {
                memset(author, 0, sizeof(author));
                break;
            }
            author[i] = (uint8_t)v;
        }
    }
    NSMutableData *pkt = [NSMutableData dataWithCapacity:79 + em.length];
    const uint8_t header[9] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x02 }; // anchor_type 2
    [pkt appendBytes:header length:9];
    // anchor: 32-byte hash decoded from hex
    for (int i = 0; i < 64; i += 2) {
        unsigned int v = 0;
        [[NSScanner scannerWithString:[msgIdHashHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&v];
        uint8_t byte = (uint8_t)v;
        [pkt appendBytes:&byte length:1];
    }
    // author pubkey slot [41..72]: the file's author, or zero when it is not known
    [pkt appendBytes:author length:32];
    uint32_t ts = time;
    const uint8_t tsbe[4] = {
        (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
        (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
    };
    [pkt appendBytes:tsbe length:4];
    const uint8_t action = add ? 1 : 0;
    [pkt appendBytes:&action length:1];
    const uint8_t emLen = (uint8_t)em.length;
    [pkt appendBytes:&emLen length:1];
    [pkt appendData:em];
    return pkt;
}

#pragma mark - Deleted messages (tester 21.11, 8256/8261)

/// KHANDAQ (tester 21.11, 8256/8261): the tombstones of the profile's groups (OCTGroupMessageTombstones), made when
/// first asked for. A removed row left nothing behind, so the copies the members serve at every join and reconnect
/// stored a deleted message again.
- (OCTGroupMessageTombstones *)groupMessageTombstones
{
    @synchronized(self) {
        if (! self.messageTombstones) {
            __weak typeof(self) weakSelf = self;

            self.messageTombstones = [[OCTGroupMessageTombstones alloc] initWithGetValueBlock:^NSString *(NSString *key) {
                return [[weakSelf.dataSource managerGetRealmManager] ngcValueForKey:key];
            } setValueBlock:^BOOL (NSString *key, NSString *value) {
                return [[weakSelf.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
            }];
        }

        return self.messageTombstones;
    }
}

- (NSString *)groupMessageTombstoneKeyForChat:(OCTChat *)chat
{
    return [OCTGroupMessageTombstones storeKeyForChatIdHex:chat.groupChatIdHex chatUniqueIdentifier:chat.uniqueIdentifier];
}

/// Remembers the rows of the chat that are about to be removed; to be called while they are still there.
- (void)recordDeletedGroupMessages:(NSArray<OCTMessageAbstract *> *)messages inChat:(OCTChat *)chat
{
    if (messages.count == 0 || ! chat || chat.isInvalidated) {
        return;
    }

    [[self groupMessageTombstones] recordMessages:messages
                                         storeKey:[self groupMessageTombstoneKeyForChat:chat]
                                              now:[[NSDate date] timeIntervalSince1970]];
}

- (void)removeGroupMessages:(NSArray<OCTMessageAbstract *> *)messages inChat:(OCTChat *)chat
{
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): Delete for me on a member's file that still comes stops it here
    // and tells the members that send it (STOP), as Cancel does. It came to its end before, and its bytes were thrown
    // away. A file of ours goes on as before.
    for (OCTMessageAbstract *message in messages) {
        if (! message.isInvalidated && ! [message isOutgoing]) {
            [self stopGroupFileOfMessage:message inChat:chat];
        }
    }
    [self removeStoppedGroupMessages:messages inChat:chat];
}

/// removeGroupMessages:inChat: once the files of its rows are stopped here (stopGroupFileOfMessage:inChat:); rows at
/// their end come here too (removeGroupMessagesAtTheirEnd:inChat:), stopped there, so that a STOP goes once.
- (void)removeStoppedGroupMessages:(NSArray<OCTMessageAbstract *> *)messages inChat:(OCTChat *)chat
{
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): Delete for me and the end of a timer take the whole
    // of a group a row is a part of, all its parts; a row deleted meanwhile is left out.
    messages = [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:messages];
    if (messages.count == 0) {
        return;
    }

    [self recordDeletedGroupMessages:messages inChat:chat];
    // As OCTSubmanagerChatsImpl removes messages.
    [[self.dataSource managerGetRealmManager] removeMessages:messages];
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTScheduleFileTransferCleanupNotification object:nil];
}

- (BOOL)isDeletedGroupTextInChat:(OCTChat *)chat
                       messageId:(uint32_t)messageId
                            text:(NSString *)text
                       authorKey:(NSString *)authorKey
                      authorName:(NSString *)authorName
                    dateInterval:(NSTimeInterval)dateInterval
                   windowSeconds:(NSTimeInterval)windowSeconds
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }

    return [[self groupMessageTombstones] isDeletedTextInStoreKey:[self groupMessageTombstoneKeyForChat:chat]
                                                        messageId:messageId
                                                             text:text
                                                        authorKey:authorKey
                                                       authorName:authorName
                                                     dateInterval:dateInterval
                                                    windowSeconds:windowSeconds
                                                              now:[[NSDate date] timeIntervalSince1970]];
}

- (BOOL)isDeletedGroupFileInChat:(OCTChat *)chat msgIdHashHex:(NSString *)msgIdHashHex
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }

    return [[self groupMessageTombstones] isDeletedFileInStoreKey:[self groupMessageTombstoneKeyForChat:chat]
                                                     msgIdHashHex:msgIdHashHex
                                                              now:[[NSDate date] timeIntervalSince1970]];
}

#pragma mark - Our own old texts (inbox #74)

/// KHANDAQ (inbox #74): the keys this profile has had in each group (OCTGroupOwnKeys), made when first asked for.
- (OCTGroupOwnKeys *)groupOwnKeys
{
    @synchronized(self) {
        if (! self.ownKeys) {
            __weak typeof(self) weakSelf = self;

            self.ownKeys = [[OCTGroupOwnKeys alloc] initWithGetValueBlock:^NSString *(NSString *key) {
                return [[weakSelf.dataSource managerGetRealmManager] ngcValueForKey:key];
            } setValueBlock:^BOOL (NSString *key, NSString *value) {
                return [[weakSelf.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
            }];
        }

        return self.ownKeys;
    }
}

/// KHANDAQ (inbox #74): the ledger of the texts this profile sent in each group (OCTGroupOwnSentLedger), made when first
/// asked for. An entry and the rows of its ring go in one write transaction.
- (OCTGroupOwnSentLedger *)groupOwnSentLedger
{
    @synchronized(self) {
        if (! self.ownSentLedger) {
            __weak typeof(self) weakSelf = self;

            self.ownSentLedger = [[OCTGroupOwnSentLedger alloc] initWithGetValueBlock:^NSString *(NSString *key) {
                return [[weakSelf.dataSource managerGetRealmManager] ngcValueForKey:key];
            } applyBlock:^BOOL (NSDictionary<NSString *, NSString *> *values, NSArray<NSString *> *removedKeys) {
                return [[weakSelf.dataSource managerGetRealmManager] applyNgcValues:values removingKeys:removedKeys];
            }];
        }

        return self.ownSentLedger;
    }
}

/// KHANDAQ (inbox #74): whether `keyHex` is one of the keys this profile has had in the group of `chat`, the one it has
/// now among them: no member of the group but us. Read from the keys kept in memory; a chat that does not know its chat
/// id has none.
#pragma mark - KHANDAQ (task 19 B) unread mentions of us (docs/DESIGN-chatlist-badges.md §2.2)

/// Our keys in the group: the one we have now and those we had before (inbox #74), upper case.
- (NSArray<NSString *> *)chatBadgeOurKeysInChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated) {
        return @[];
    }
    NSMutableOrderedSet<NSString *> *keys = [NSMutableOrderedSet orderedSet];
    NSString *current = [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:chat.groupNumber error:nil];
    if (current.length > 0) {
        [keys addObject:current.uppercaseString];
    }
    for (NSString *key in [[self groupOwnKeys] keysForChatIdHex:chat.groupChatIdHex]) {
        if (key.length > 0) {
            [keys addObject:key.uppercaseString];
        }
    }
    return keys.array;
}

- (BOOL)chatBadgeMessage:(NSString *)text byAuthorHex:(NSString *)authorHex mentionsUsInChat:(OCTChat *)chat
{
    NSArray<NSString *> *ourKeys = [self chatBadgeOurKeysInChat:chat];
    BOOL ours = authorHex.length > 0 && [ourKeys containsObject:authorHex.uppercaseString];
    // A member toxcore holds as an observer never gets here (isBlockedIncomingPeerId:), nor does a private text: it is
    // stored apart. A key this device blocks is asked here.
    return [OCTChatBadgeRules mentionsUsInGroup:YES
                                           ours:ours
                                      isPrivate:NO
                                  authorBlocked:[OCTChatBadgeRules isBlockedKey:authorHex]
                                        namesUs:[OCTChatBadgeRules text:text namesOneOf:ourKeys]];
}

- (void)noteChatBadgeMentionInMessage:(OCTMessageAbstract *)message
                                 text:(NSString *)text
                            authorHex:(NSString *)authorHex
                                 chat:(OCTChat *)chat
{
    if (message == nil || message.isInvalidated || authorHex.length == 0) {
        return;
    }
    if ([self chatBadgeMessage:text byAuthorHex:authorHex mentionsUsInChat:chat]) {
        [[self.dataSource managerGetRealmManager] addChatBadgeMentionOnMessage:message author:authorHex];
    }
}

- (void)noteChatBadgeMentionAfterEditOfMessage:(OCTMessageAbstract *)message
                                          text:(NSString *)text
                                     authorHex:(NSString *)authorHex
                                          chat:(OCTChat *)chat
{
    if (message == nil || message.isInvalidated || chat == nil || chat.isInvalidated) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *author = authorHex.length > 0 ? authorHex : message.messageText.groupSenderPubkey;
    // Not seen yet: newer than what the chat was last read at, the nearest this device keeps (PARITY GRP-15).
    BOOL unseen = message.dateInterval > chat.lastReadDateInterval;
    switch ([OCTChatBadgeRules mentionAfterEditListed:[realmManager hasChatBadgeMentionOnMessage:message]
                                               unseen:unseen
                                        mentionsUsNow:[self chatBadgeMessage:text byAuthorHex:author mentionsUsInChat:chat]]) {
        case OCTChatBadgeMentionEditAdd:
            [realmManager addChatBadgeMentionOnMessage:message author:author ?: @""];
            break;
        case OCTChatBadgeMentionEditDrop:
            [realmManager removeChatBadgeMentionOfMessage:message];
            break;
        case OCTChatBadgeMentionEditNone:
            break;
    }
}

- (BOOL)isOwnGroupKeyHex:(nullable NSString *)keyHex inChat:(OCTChat *)chat
{
    NSString *chatIdHex = (chat == nil || chat.isInvalidated) ? nil : chat.groupChatIdHex;

    return keyHex.length > 0 && chatIdHex.length > 0 && [[self groupOwnKeys] isOwnKey:keyHex inChatIdHex:chatIdHex];
}

/// KHANDAQ (inbox #74, spec B4): whether a key toxcore names in the group is one we had there before the one we have
/// now: no member. NO while toxcore cannot say which key is ours now.
- (BOOL)isPreviousOwnGroupKeyHex:(nullable NSString *)keyHex groupNumber:(OCTToxGroupNumber)groupNumber inChat:(OCTChat *)chat
{
    if (! [self isOwnGroupKeyHex:keyHex inChat:chat]) {
        return NO;
    }

    NSString *currentKeyHex = [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];

    return currentKeyHex.length > 0
        && [[self groupOwnKeys] isPreviousKey:keyHex inChatIdHex:chat.groupChatIdHex currentKey:currentKeyHex];
}

/// KHANDAQ (inbox #74, spec D1 and D2): a text toxcore took in the group, with the id it gave it. Our key in the group is
/// one of ours, and the text goes into the ledger of what we sent: its bytes as they went, under that key, now. Main
/// thread, as every Realm write of this client.
- (void)recordOwnGroupText:(NSString *)text
                 messageId:(OCTToxMessageId)messageId
                selfKeyHex:(nullable NSString *)selfKeyHex
                 chatIdHex:(nullable NSString *)chatIdHex
{
    if (selfKeyHex.length == 0 || chatIdHex.length == 0) {
        return;
    }

    [self noteOwnGroupKey:selfKeyHex
             forChatIdHex:chatIdHex
                   inChat:[[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatIdHex]];

    NSData *textData = [text dataUsingEncoding:NSUTF8StringEncoding];

    if (textData.length == 0 || messageId == 0) {
        return;
    }

    [[self groupOwnSentLedger] recordTextData:textData
                                    messageId:(uint32_t)messageId
                                    authorKey:selfKeyHex
                                    chatIdHex:chatIdHex
                                  sentSeconds:(int64_t)[[NSDate date] timeIntervalSince1970]];
}

/// KHANDAQ (inbox #74): our own text of the group with this message id, sent from here or brought back as ours
/// (-ownRelayedTextInGroupNumber:...); nil for none.
- (nullable OCTMessageAbstract *)ownGroupTextRowInChat:(OCTChat *)chat messageId:(uint32_t)messageId
{
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText != nil AND messageText.messageId == %d"
                              @" AND groupSenderPeerId == 0 AND groupHistorySync == NO AND groupSystemMessage == NO"
                              @" AND groupPrivateMessage == NO AND senderUniqueIdentifier == nil",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageId];

    return [[[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:predicate] firstObject];
}

/**
 * KHANDAQ (inbox #74): a text of the group's history (OCTNgcGroupHistSync ownRelayedTextBlock) under one of the keys we
 * have had in the group (OCTGroupOwnKeys). Every join gives us a new key, and after a leave and a rejoin the members
 * hand our old texts back under the key we had: they were stored as the texts of a member who is not in the group. The
 * ledger of what we sent says which are ours (OCTGroupOwnSentLedger +verdictForRelayed:...), never the key alone (K-01):
 * - ours (spec B2): stored once, as our own sent text, at the time it went (-addGroupOwnRelayedMessageWithText:...): no
 *   notification, not unread, never served or sent again. A copy of ours here already is it (an edited one too), and a
 *   copy stored as a member's under that key before this device knew it as ours becomes ours where it is; one deleted
 *   here stays deleted.
 * - not in the ledger (spec B3): the usual way, unproved: no receipt, and shown with its author not confirmed
 *   (-isGroupMessageAttributable:inChat:), never as ours and never as a member's.
 * - a copy of ours with these very words is here (spec B1), or the key is not one we had before the one we have now
 *   (spec B5, B6): the usual way, as before.
 */
- (OCTNgcGroupHistSyncOwnText)ownRelayedTextInGroupNumber:(uint32_t)groupNumber
                                             syncerPeerId:(uint32_t)syncerPeerId
                                          authorPubkeyHex:(NSString *)authorPubkeyHex
                                                messageId:(uint32_t)messageId
                                                 textData:(NSData *)textData
                                                     text:(NSString *)text
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
    OCTGroupOwnKeys *ownKeys = [self groupOwnKeys];

    // A member's text, which nearly every one is, costs a look into the keys kept in memory, nothing more.
    if (! [ownKeys isOwnKey:authorPubkeyHex inChatIdHex:chatIdHex]) {
        return OCTNgcGroupHistSyncOwnTextNotOurs;
    }

    NSString *currentKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    const BOOL previousOwnKey = [ownKeys isPreviousKey:authorPubkeyHex inChatIdHex:chatIdHex currentKey:currentKeyHex];
    OCTGroupOwnSentLedgerEntry *entry = previousOwnKey
        ? [[self groupOwnSentLedger] entryForChatIdHex:chatIdHex messageId:messageId]
        : nil;
    const OCTGroupOwnSentLedgerVerdict verdict = [OCTGroupOwnSentLedger verdictForRelayed:YES
                                                                           previousOwnKey:previousOwnKey
                                                                                    entry:entry
                                                                                chatIdHex:chatIdHex
                                                                                messageId:messageId
                                                                                authorKey:authorPubkeyHex
                                                                                 textData:textData];

    if (verdict == OCTGroupOwnSentLedgerVerdictNotOurs) {
        return OCTNgcGroupHistSyncOwnTextNotOurs;
    }

    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];

    if (! chat) {
        return verdict == OCTGroupOwnSentLedgerVerdictOurs ? OCTNgcGroupHistSyncOwnTextTaken : OCTNgcGroupHistSyncOwnTextUnproved;
    }

    OCTMessageAbstract *ownCopy = [self ownGroupTextRowInChat:chat messageId:messageId];

    // Our own copy, sent from here with these very words: the usual way finds it, and its receipt counts the member who
    // handed it over, as ever.
    if (ownCopy && ownCopy.messageText.groupSenderPubkey.length == 0 && [ownCopy.messageText.text isEqualToString:text]) {
        return OCTNgcGroupHistSyncOwnTextNotOurs;
    }

    if (verdict == OCTGroupOwnSentLedgerVerdictUnproved) {
        OCTLogInfo(@"NGC history text under a key we had in the group, not in the ledger of what we sent: kept "
                   @"without its author msgid=%u", messageId);
        return OCTNgcGroupHistSyncOwnTextUnproved;
    }

    if (ownCopy) {
        return OCTNgcGroupHistSyncOwnTextTaken;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    const NSTimeInterval sentAt = (NSTimeInterval)entry.sentSeconds;

    if ([self isDeletedGroupTextInChat:chat
                             messageId:messageId
                                  text:text
                             authorKey:authorPubkeyHex
                            authorName:nil
                          dateInterval:sentAt
                         windowSeconds:120.0]) {
        OCTLogInfo(@"NGC history text of ours deleted here skipped msgid=%u", messageId);
        return OCTNgcGroupHistSyncOwnTextTaken;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 34 and 36): and one the group's moderation keeps out, ours too.
    if ([self moderationKeepsOutHistoryInChat:chat author:authorPubkeyHex textId:messageId fileIdHex:nil dateInterval:sentAt]) {
        return OCTNgcGroupHistSyncOwnTextTaken;
    }

    // KHANDAQ (task 48): the words and the author compared on the rows of the id only
    // (-[OCTRealmManager firstRowOfPredicate:withText:senderName:authorKeyHex:]).
    NSPredicate *memberCopyPredicate = [NSPredicate predicateWithFormat:
                                        @"chatUniqueIdentifier == %@ AND messageText.messageId == %d AND groupHistorySync == YES"
                                        @" AND groupSystemMessage == NO AND groupPrivateMessage == NO",
                                        chat.uniqueIdentifier, (OCTToxMessageId)messageId];
    OCTMessageAbstract *memberCopy = [realmManager firstRowOfPredicate:memberCopyPredicate
                                                              withText:text
                                                            senderName:nil
                                                          authorKeyHex:authorPubkeyHex];

    if (memberCopy) {
        [realmManager makeGroupSyncedMessageOwn:memberCopy authorPubkeyHex:authorPubkeyHex dateInterval:sentAt];
        // KHANDAQ (GRP-16, rule 9): ours now, an event in it is ours, with our key and our role in the group now.
        [self.forumTopics takeEventOfRow:memberCopy inChat:chat own:YES];
        OCTLogInfo(@"NGC history text of ours, kept as a member's, is ours msgid=%u", messageId);
        return OCTNgcGroupHistSyncOwnTextTaken;
    }

    // A copy under another author with this id and these words: one message, as the history dedup takes it (#114).
    if ([realmManager groupTextMessageExistsInChat:chat messageId:messageId text:text]) {
        return OCTNgcGroupHistSyncOwnTextTaken;
    }

    OCTMessageAbstract *relayedOwn = [realmManager addGroupOwnRelayedMessageWithText:text
                                                                                type:OCTToxMessageTypeNormal
                                                                                chat:chat
                                                                     authorPubkeyHex:authorPubkeyHex
                                                                           messageId:(OCTToxMessageId)messageId
                                                                        dateInterval:sentAt];
    // KHANDAQ (GRP-16, rule 9): an event in it is ours.
    [self.forumTopics takeEventOfRow:relayedOwn inChat:chat own:YES];
    OCTLogInfo(@"NGC history text of ours, as the ledger of what we sent has it msgid=%u", messageId);
    return OCTNgcGroupHistSyncOwnTextTaken;
}

/**
 * KHANDAQ (inbox #74, spec D2): once per profile, the texts of ours this device keeps go into the ledger of what we sent,
 * which began with this build: the newest +[OCTGroupOwnSentLedger maxEntriesPerGroup] of each group toxcore has now, the
 * oldest first, under our key there now (or, for a text the history brought back as ours, the key it went under). One
 * group per turn of the main queue, a few hundred texts per write; the mark that it is done goes last, so a stop before
 * it starts it over, and a text in the ledger already is not taken again.
 *
 * Our own rows keep no key, and a leave deletes the chat with its texts: what we sent in a group before the join we
 * have now cannot be told apart here, and goes under the key we have now. A text of ours that comes back under an
 * older key then is not in the ledger under that key, and is shown with its author not confirmed: never as ours on the
 * strength of an entry that does not hold its key.
 */
- (void)scheduleOwnSentLedgerBackfillIfNeeded
{
    if (self.ownSentBackfillStarted) {
        return;
    }

    self.ownSentBackfillStarted = YES;

    if ([[self groupOwnSentLedger] isBackfilled]) {
        return;
    }

    __block NSMutableArray<NSArray<NSString *> *> *groups = [NSMutableArray array];

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        for (NSNumber *number in [tox groupNumbers]) {
            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;

            if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                continue;
            }

            NSString *chatIdHex = [OCTGroupOwnKeys normalizedKey:[tox groupChatIdHexForGroupNumber:groupNumber error:nil]];
            NSString *selfKeyHex = [OCTGroupOwnKeys normalizedKey:[tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil]];

            if (chatIdHex && selfKeyHex) {
                [groups addObject:@[ chatIdHex, selfKeyHex ]];
            }
        }
    }];

    [self backfillOwnSentLedgerGroups:groups index:0];
}

/// One group per turn of the main queue, and one write of its texts per turn after that (-recordOwnSentLedgerTexts:...).
- (void)backfillOwnSentLedgerGroups:(NSArray<NSArray<NSString *> *> *)groups index:(NSUInteger)index
{
    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        if (index >= groups.count) {
            if ([[self groupOwnSentLedger] markBackfilled]) {
                OCTLogInfo(@"the ledger of our group texts took in the texts this device keeps");
            }
            return;
        }

        NSString *chatIdHex = groups[index][0];
        NSArray<OCTGroupOwnSentLedgerText *> *texts = [self ownSentLedgerBackfillTextsWithChatIdHex:chatIdHex
                                                                                        selfKeyHex:groups[index][1]];

        [self recordOwnSentLedgerTexts:texts chatIdHex:chatIdHex from:0 then:^{
            [weakSelf backfillOwnSentLedgerGroups:groups index:index + 1];
        }];
    });
}

/// The texts of ours in the group that the ledger does not have, the oldest first, of the newest it keeps.
- (NSArray<OCTGroupOwnSentLedgerText *> *)ownSentLedgerBackfillTextsWithChatIdHex:(NSString *)chatIdHex
                                                                       selfKeyHex:(NSString *)selfKeyHex
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatIdHex];
    OCTGroupOwnSentLedger *ledger = [self groupOwnSentLedger];

    [self noteOwnGroupKey:selfKeyHex forChatIdHex:chatIdHex inChat:chat];

    if (! chat || chat.isInvalidated) {
        return @[];
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText != nil AND messageText.messageId != 0"
                              @" AND groupSenderPeerId == 0 AND groupHistorySync == NO AND groupSystemMessage == NO"
                              @" AND groupPrivateMessage == NO AND groupPendingSend == NO AND senderUniqueIdentifier == nil",
                              chat.uniqueIdentifier];
    RLMResults<OCTMessageAbstract *> *rows = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                                              sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    const NSUInteger count = MIN(rows.count, [OCTGroupOwnSentLedger maxEntriesPerGroup]);
    NSMutableArray<OCTGroupOwnSentLedgerText *> *texts = [NSMutableArray arrayWithCapacity:count];
    NSMutableSet<NSNumber *> *messageIds = [NSMutableSet setWithCapacity:count];

    // The oldest first, so that the ring keeps the newest.
    for (NSUInteger i = count; i > 0; i--) {
        OCTMessageAbstract *row = rows[i - 1];
        const uint32_t messageId = (uint32_t)row.messageText.messageId;
        NSData *textData = [row.messageText.text dataUsingEncoding:NSUTF8StringEncoding];

        if (textData.length == 0 || [messageIds containsObject:@(messageId)] || [ledger entryForChatIdHex:chatIdHex messageId:messageId]) {
            continue;
        }

        [messageIds addObject:@(messageId)];
        // A text the history brought back as ours went under the key it keeps.
        NSString *authorKey = [OCTGroupOwnKeys normalizedKey:row.messageText.groupSenderPubkey] ?: selfKeyHex;
        const NSTimeInterval sentAt = row.groupSyncDedupTimestamp > 0 ? row.groupSyncDedupTimestamp : row.dateInterval;
        [texts addObject:[[OCTGroupOwnSentLedgerText alloc] initWithTextData:textData
                                                                   messageId:messageId
                                                                   authorKey:authorKey
                                                                 sentSeconds:(int64_t)MAX(0.0, sentAt)]];
    }

    return texts;
}

/// The texts from `from` on, a few hundred per write and per turn of the main queue; `then` once they are written.
- (void)recordOwnSentLedgerTexts:(NSArray<OCTGroupOwnSentLedgerText *> *)texts
                       chatIdHex:(NSString *)chatIdHex
                            from:(NSUInteger)from
                            then:(dispatch_block_t)then
{
    static const NSUInteger kTextsPerWrite = 250;

    if (from >= texts.count) {
        then();
        return;
    }

    const NSRange range = NSMakeRange(from, MIN(kTextsPerWrite, texts.count - from));
    const NSUInteger recorded = [[self groupOwnSentLedger] recordTexts:[texts subarrayWithRange:range] chatIdHex:chatIdHex];

    if (recorded == 0) {
        // The write did not hold (the texts are all entries): the next start takes the backfill up again.
        OCTLogWarn(@"the ledger of our group texts did not take in the texts this device keeps; next start again");
        return;
    }

    OCTLogInfo(@"the ledger of our group texts took in %lu texts of a group", (unsigned long)recorded);

    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        [weakSelf recordOwnSentLedgerTexts:texts chatIdHex:chatIdHex from:NSMaxRange(range) then:then];
    });
}

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): Delete for everyone of a part of a whole of ours takes
/// the whole: each of its parts goes as a message of its own goes, with its 0x42 when it went, which a client before
/// this version takes part by part. A row deleted meanwhile, as a part that went with its whole, takes nothing.
- (void)deleteGroupMessageForBoth:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    NSArray<OCTMessageAbstract *> *rows = message
        ? [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:@[message]] : @[];
    for (OCTMessageAbstract *row in rows) {
        [self deleteOneGroupMessageForBoth:row inChat:chat];
    }
}

// KHANDAQ (#193/#179): SEND side of group delete-for-both (the RECEIVE side already exists at
// handleIncomingGroupDeletePacketWithGroupNumber). Broadcasts the 16-byte 0x42 packet, byte-compatible
// with Android's HelperMessageDelete.buildGroupDeletePacket. TEXT-only + own message (a file variant
// needs a 32-byte-anchor packet on both platforms). Local removal always happens.
- (void)deleteOneGroupMessageForBoth:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    do {
        // KHANDAQ (audit F-6): peerId 0 alone is not "ours" — a history-synced row carries 0 whenever
        // its author was unresolvable at insert time, and retracting it would broadcast a 0x42 for
        // someone else's message under OUR key. Local delete still works via the caller's else branch.
        //
        // KHANDAQ (audit, round 5): kept as-is after re-checking the "lost my DB, rejoined, my own
        // messages came back through history sync" case — it cannot produce a row here. A relaying peer
        // only re-serves rows it received LIVE (OCTNgcGroupHistSync buildSyncMessagePacket... returns nil
        // for groupHistorySync rows) and stamps them with the original author's key, and our own receive
        // side drops any sync packet carrying our own pubkey (handleIncomingSyncMessage/File). So a row
        // we authored never gets re-inserted as a synced row while our identity is unchanged; if the
        // identity DID change, the message is not ours to retract for others anyway. Nothing an honest
        // user can still edit/retract is lost — the UI does not even offer these actions on such a row,
        // since -isOutgoing is NO for it.
        if (! message || ! chat || message.groupSenderPeerId != 0 || message.groupHistorySync) { // own outgoing only
            break;
        }
        // KHANDAQ (14.12.2026): a private message of the group goes from this device only. The retraction goes to the whole
        // group, and our private text has an id of its own (docs/AUTO-DELETE.md 6.2), which it must not carry there.
        if (message.groupPrivateMessage) {
            break;
        }
        OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
        uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];
        const uint8_t tsbe[4] = {
            (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
            (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF)
        };
        NSMutableData *pkt = nil;

        if (message.messageFile) {
            // FILE/media/voice: 0x42 anchor_type 2, full 32-byte groupMsgIdHashHex in bytes[9..40].
            NSString *hashHex = message.messageFile.groupMsgIdHashHex;
            if (hashHex.length != 64) {
                break; // no shared file anchor yet
            }
            pkt = [NSMutableData dataWithCapacity:45];
            const uint8_t header[9] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42, 0x02 };
            [pkt appendBytes:header length:9];
            for (int i = 0; i < 64; i += 2) {
                unsigned int v = 0;
                [[NSScanner scannerWithString:[hashHex substringWithRange:NSMakeRange(i, 2)]] scanHexInt:&v];
                uint8_t byte = (uint8_t)v;
                [pkt appendBytes:&byte length:1];
            }
            [pkt appendBytes:tsbe length:4];
        }
        else if (message.messageText) {
            // TEXT: 16-byte packet, message_id at [8..11] (implicit anchor_type 1).
            int32_t messageId = (int32_t)message.messageText.messageId;
            if (messageId == 0) {
                break; // pending send has no shared id yet
            }
            pkt = [NSMutableData dataWithCapacity:16];
            const uint8_t header[8] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42 };
            [pkt appendBytes:header length:8];
            uint32_t mid = (uint32_t)messageId;
            const uint8_t midbe[4] = {
                (uint8_t)((mid >> 24) & 0xFF), (uint8_t)((mid >> 16) & 0xFF),
                (uint8_t)((mid >> 8) & 0xFF), (uint8_t)(mid & 0xFF)
            };
            [pkt appendBytes:midbe length:4];
            [pkt appendBytes:tsbe length:4];
        }

        if (pkt) {
            [[self.dataSource managerGetTox] groupSendCustomPacket:pkt groupNumber:groupNumber lossless:YES error:nil];
        }
    }
    while (0);

    // local deletion always happens — even if the message can't be retracted for everyone
    // KHANDAQ (tester 21.11, 8256/8261): and it stays deleted: a copy that comes again is not stored again.
    [self recordDeletedGroupMessages:@[message] inChat:chat];
    [[self.dataSource managerGetRealmManager] removeMessages:@[message]];
}

// KHANDAQ (#208): NGC group message EDIT (custom pkt 0x41, byte-parity with Android
// HelperMessageEdit.buildGroupEditPacket). 16-byte header: [0..5]=magic [6]=ver(1) [7]=0x41
// [8..11]=original message_id u32 BE [12..15]=edit-ts u32 BE [16..]=new text UTF-8. TEXT-only +
// own message (addressed by group+message_id+frozen author name, like the 0x42 text delete).
- (void)editGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat newText:(NSString *)newText
{
    // KHANDAQ (audit F-6): same "peerId 0 is not proof it is ours" narrowing as the 0x42 retract above,
    // and kept for the same reason (see the round-5 note there: our own messages never come back as
    // history-synced rows, so this bail costs an honest user nothing).
    if (! message || ! chat || message.groupSenderPeerId != 0 || message.groupHistorySync || message.messageText == nil) {
        return; // own outgoing text only
    }
    // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1): a private message of the group has no edit, whoever
    // asks for one, since the edit goes to the whole group: the row stays as it is and nothing goes, as for the
    // retraction.
    if (message.groupPrivateMessage) {
        return;
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 1): nor a row of a whole whose map went, whoever asks:
    // the 0x41 names one message, and the map that went the bytes of each of its parts.
    if (message.groupWholeFirst.length > 0) {
        return;
    }
    int32_t messageId = (int32_t)message.messageText.messageId;
    if (messageId == 0) {
        return; // pending send has no shared id yet
    }
    NSString *trimmed = [newText stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    if (trimmed.length == 0) {
        return;
    }
    // KHANDAQ (ideas 1): a text longer than the packet can carry is refused before the row changes; the
    // send failed silently and the text differed between this device and the group.
    if ([trimmed lengthOfBytesUsingEncoding:NSUTF8StringEncoding] > kOCTMaxEditTextBytes) {
        return;
    }
    uint32_t ts = (uint32_t)[[NSDate date] timeIntervalSince1970];

    // apply locally first (Realm notification refreshes the row)
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *m) {
        [m applyEditWithText:trimmed editedAt:(NSTimeInterval)ts];
    }];

    NSMutableData *pkt = [NSMutableData dataWithCapacity:16 + trimmed.length];
    const uint8_t header[8] = { 0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41 };
    [pkt appendBytes:header length:8];
    uint32_t mid = (uint32_t)messageId;
    const uint8_t midbe[4] = { (uint8_t)((mid >> 24) & 0xFF), (uint8_t)((mid >> 16) & 0xFF),
                               (uint8_t)((mid >> 8) & 0xFF), (uint8_t)(mid & 0xFF) };
    [pkt appendBytes:midbe length:4];
    const uint8_t tsbe[4] = { (uint8_t)((ts >> 24) & 0xFF), (uint8_t)((ts >> 16) & 0xFF),
                              (uint8_t)((ts >> 8) & 0xFF), (uint8_t)(ts & 0xFF) };
    [pkt appendBytes:tsbe length:4];
    NSData *textData = [trimmed dataUsingEncoding:NSUTF8StringEncoding];
    if (textData) {
        [pkt appendData:textData];
    }
    [[self.dataSource managerGetTox] groupSendCustomPacket:pkt groupNumber:(OCTToxGroupNumber)chat.groupNumber lossless:YES error:nil];
    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 1): the signature of the new words right after
    // the edit, with the id and the time of the row as they were.
    [self sendLiveSignatureOfGroupMessage:message groupNumber:(OCTToxGroupNumber)chat.groupNumber];
}

// Receive/apply an incoming 0x41 group edit. Returns YES when the packet was an edit (consumed).
- (BOOL)handleIncomingGroupEditPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
                                              peerId:(uint32_t)peerId
                                                data:(NSData *)data
{
    if (data.length < 16) {
        return NO;
    }
    const uint8_t *b = data.bytes;
    if (b[0] != 0x66 || b[1] != 0x77 || b[2] != 0x88 || b[3] != 0x11 || b[4] != 0x34 || b[5] != 0x35
        || b[6] != 0x01 || b[7] != 0x41) {
        return NO;
    }
    const uint32_t messageId = ((uint32_t)b[8] << 24) | ((uint32_t)b[9] << 16)
                             | ((uint32_t)b[10] << 8) | (uint32_t)b[11];
    const uint32_t editTs = ((uint32_t)b[12] << 24) | ((uint32_t)b[13] << 16)
                          | ((uint32_t)b[14] << 8) | (uint32_t)b[15];
    if (messageId == 0) {
        return YES;
    }
    NSString *newText = @"";
    if (data.length > 16) {
        newText = [[NSString alloc] initWithBytes:(b + 16) length:(data.length - 16) encoding:NSUTF8StringEncoding];
        if (newText == nil) {
            return YES;
        }
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    if (! chat) {
        return YES;
    }
    // authenticate by the author's STABLE key, exactly like the 0x42 text retract — the frozen peer NAME
    // this used to match on is a spoofable nickname, and rewriting someone else's message is at least as
    // damaging as deleting it. Rows with no frozen key (pre-batch) keep the old name rule.
    // KHANDAQ (audit, round 7): two-source resolver, same as the 0x42 gate — a peer id toxcore has
    // already forgotten by the time this main-queue callback runs otherwise resolved to an empty key and
    // the author's own edit silently no-opped on that recipient. See the resolver's own header note.
    NSString *senderPubkey = [self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat];
    NSString *peerName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];
    if (peerName.length == 0 && senderPubkey.length == 0) {
        return YES;
    }
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 32): nor an edit of a member banned here.
    if (! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex
                                             author:senderPubkey
                                               what:kOCTGroupModerationWhatEdit
                                             anchor:nil]) {
        return YES;
    }
    // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1): never a private message of the group, which has no
    // edit: an edit that names one (from another client, or a build before the rule) changes nothing, as a 0x42 that
    // names one.
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageText.messageId == %d AND groupSenderPeerId != 0"
                              @" AND groupPrivateMessage == NO",
                              chat.uniqueIdentifier, (int32_t)messageId];
    OCTMessageAbstract *found = [self groupTextRowForRetractionInResults:[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]
                                                            senderPubkey:senderPubkey
                                                                peerName:peerName];
    if (! found || found.messageText == nil) {
        return YES;
    }
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 11): an event takes no edit, taken or not: what it says of its
    // topic stays as it came.
    if ([OCTForumTopicRules readEvent:found.messageText.text].event != nil) {
        return YES;
    }
    if (found.edited && found.editedTimestamp >= (NSTimeInterval)editTs) {
        return YES; // last-write-wins
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 5): an edit of a part of a whole makes its parts messages
    // of their own again and then changes its part, in one write: the readers of the chat never see one without the
    // other.
    [realmManager unbindGroupWholeOfMessage:found thenUpdateWithBlock:^(OCTMessageAbstract *m) {
        [m applyEditWithText:newText editedAt:(NSTimeInterval)editTs];
    }];
    // KHANDAQ (task 19 B): an edit that takes our key out takes the mention; one that puts it in makes one while the
    // message is not read yet (§2.2.5).
    [self noteChatBadgeMentionAfterEditOfMessage:found text:newText authorHex:senderPubkey chat:chat];
    return YES;
}

#pragma mark - KHANDAQ (28.11.2026) group files sent as replies (custom pkt 0x45)

/**
 * A member tells which message a group file of theirs answers (0x45, OCTFileReplyPacket). The file is named by the
 * msg_id of its 0x11 or 0x12, and its row here is the one whose sender is that member: the key its BEGIN or live
 * packet came with (freezeGroupFileSenderOnMessage:). A row that has a reply keeps it, and a reply for a file of ours
 * is not the member's to give. One that comes before its file's row waits for it two minutes (groupFileRepliesWaiting).
 * Returns YES when the packet was of this kind, taken or dropped.
 */
- (BOOL)handleIncomingGroupFileReplyPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
                                                   peerId:(uint32_t)peerId
                                                     data:(NSData *)data
{
    if (! [OCTFileReplyPacket isGroupFileReplyPacket:data]) {
        return NO;
    }

    OCTFileReplyPacket *reply = [OCTFileReplyPacket replyWithGroupPacket:data];
    if (! reply) {
        OCTLogDebug(@"dropping a malformed group file reply of %lu bytes from peer %u", (unsigned long)data.length, peerId);
        return YES;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    if (! chat) {
        return YES;
    }

    NSString *senderKey = [self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat];
    if (senderKey.length == 0) {
        OCTLogInfo(@"group file reply from peer %u of group %u: the peer has no key here, dropped", peerId, groupNumber);
        return YES;
    }

    NSPredicate *theirs = [NSPredicate predicateWithFormat:
                           @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ "
                           @"AND messageFile.groupSenderPubkey ==[c] %@",
                           chat.uniqueIdentifier, reply.fileIdHex, senderKey];
    RLMResults *rows = [[realmManager objectsWithClass:[OCTMessageAbstract class] predicate:theirs]
                        sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    OCTMessageAbstract *row = rows.firstObject;
    if (row) {
        [self takeGroupFileReplyHeader:reply.header forMessage:row];
        return YES;
    }

    NSPredicate *ours = [NSPredicate predicateWithFormat:
                         @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ "
                         @"AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0 AND groupHistorySync == NO",
                         chat.uniqueIdentifier, reply.fileIdHex];
    if ([realmManager objectsWithClass:[OCTMessageAbstract class] predicate:ours].count > 0) {
        OCTLogInfo(@"group file reply from peer %u of group %u names a file of ours: ignored", peerId, groupNumber);
        return YES;
    }

    [self.groupFileRepliesWaiting keepHeader:reply.header forSenderKey:senderKey fileIdHex:reply.fileIdHex];
    return YES;
}

/// A group file of a member's that has come: the reply its 0x45 brought before it, if one waits. Main queue.
- (void)takeWaitingGroupFileReplyForMessage:(OCTMessageAbstract *)message
{
    OCTMessageFile *file = message.messageFile;
    if (file.groupSenderPubkey.length == 0 || file.groupMsgIdHashHex.length == 0) {
        return;
    }

    NSString *header = [self.groupFileRepliesWaiting takeHeaderForSenderKey:file.groupSenderPubkey
                                                                  fileIdHex:file.groupMsgIdHashHex];
    if (header) {
        [self takeGroupFileReplyHeader:header forMessage:message];
    }
}

- (void)takeGroupFileReplyHeader:(NSString *)header forMessage:(OCTMessageAbstract *)message
{
    if (! message.messageFile || message.messageFile.replyHeader.length > 0) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    [realmManager updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.replyHeader = header;
    }];
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.dateInterval = abstract.dateInterval;
    }];
}

/**
 * The reply of a group file of ours sent as one (0x45), after the file's first packet went: to the group, or, with
 * `peerId`, to the member alone that its BEGIN went to. Nothing for a file that answers nothing. Main queue.
 */
- (void)sendGroupFileReplyForMsgIdHex:(NSString *)msgIdHex
                          groupNumber:(OCTToxGroupNumber)groupNumber
                          privatelyTo:(nullable NSNumber *)peerId
{
    if (msgIdHex.length == 0 || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
        return;
    }

    OCTChat *chat = [self chatForGroupNumber:groupNumber];
    if (! chat) {
        return;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ "
                              @"AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0",
                              chat.uniqueIdentifier, msgIdHex];
    RLMResults *rows = [[[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class]
                                                                         predicate:predicate]
                        sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    NSString *header = [rows.firstObject messageFile].replyHeader;
    if (header.length == 0) {
        return;
    }

    NSData *packet = [OCTFileReplyPacket groupPacketWithFileIdHex:msgIdHex
                                                             time:(uint32_t)[[NSDate date] timeIntervalSince1970]
                                                           header:header];
    if (! packet) {
        OCTLogWarn(@"group file reply: no packet for the file %@ of group %u", msgIdHex, groupNumber);
        return;
    }

    __block BOOL sent = NO;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        if (peerId) {
            sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId.unsignedIntValue lossless:YES error:nil];
        }
        else {
            sent = [tox groupSendCustomPacket:packet groupNumber:groupNumber lossless:YES error:nil];
        }
    }];
    if (! sent) {
        OCTLogWarn(@"group file reply: 0x45 of the file %@ did not go to group %u%@", msgIdHex, groupNumber,
                   peerId ? [NSString stringWithFormat:@", peer %@", peerId] : @"");
    }
}

#pragma mark -  Who sees that we are online (PRS-02)

/// What goes to members and what each member asked (docs/DESIGN-online-badge.md 12.2 and 12.5, rule 2).
- (OCTOnlineSeenMembers *)onlineSeenMembers
{
    if (self.memberOnlineSeen == nil) {
        self.memberOnlineSeen = [[OCTOnlineSeenMembers alloc] initWithRealmManager:[self.dataSource managerGetRealmManager]];
    }
    return self.memberOnlineSeen;
}

- (BOOL)groupMemberHidesOnlineWithPublicKeyHex:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    if (publicKeyHex.length == 0 || chat.uniqueIdentifier.length == 0) {
        return NO;
    }
    return [[self onlineSeenMembers] memberWithKeyAsks:publicKeyHex inChat:chat.uniqueIdentifier];
}

- (NSDictionary<NSString *, OCTOnlineSeenMember *> *)onlineSeenOfMembersInChat:(OCTChat *)chat
{
    if (chat == nil || chat.isInvalidated || chat.uniqueIdentifier.length == 0) {
        return @{};
    }
    NSString *chatKey = chat.uniqueIdentifier;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // Who asks: on their rows, and before them in memory (12.5, rule 2).
    NSMutableSet<NSString *> *asking = [NSMutableSet new];
    for (NSString *key in [realmManager groupMemberKeysHidingOnlineForChatUniqueIdentifier:chatKey]) {
        [asking addObject:key.uppercaseString];
    }
    for (NSString *key in [[self onlineSeenMembers] waitingKeysInChat:chatKey]) {
        [asking addObject:key.uppercaseString];
    }
    NSMutableDictionary<NSString *, OCTOnlineSeenMember *> *facts = [NSMutableDictionary new];
    // The contacts behind members, by the links of the group exchange: still ours, what they ask, and their link now.
    NSDictionary<NSString *, NSString *> *contacts = chat.isGroup ? [self contactPublicKeysByMemberPublicKeyHexInChat:chat] : @{};
    for (NSString *memberKey in contacts) {
        OCTFriend *friend = [realmManager friendWithPublicKey:contacts[memberKey]];
        if (friend == nil || friend.isInvalidated) {
            continue;
        }
        NSString *key = memberKey.uppercaseString;
        facts[key] = [[OCTOnlineSeenMember alloc] initWithAsks:[asking containsObject:key]
                                                   contactAsks:@(friend.hidesOnline)
                                                 contactOnline:friend.connectionStatus != OCTToxConnectionStatusNone];
    }
    for (NSString *key in asking) {
        if (facts[key] == nil) {
            facts[key] = [[OCTOnlineSeenMember alloc] initWithAsks:YES contactAsks:nil contactOnline:NO];
        }
    }
    return facts;
}

/// The screens of a group read its members again: one of them asks otherwise now.
- (void)postOnlineSeenOfMembersInChat:(OCTChat *)chat
{
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupPeersUpdatedNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier,
    }];
}

/// A member's 0x72, by the public or the private path: kept by their key in the chat, on their row or in memory until
/// it is written. Counts only in the log, no name and no key.
- (void)takeOnlineSeen:(BOOL)asks groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber];
    NSString *publicKeyHex = [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                           peerId:peerId
                                                                                            error:nil];
    if (chat.uniqueIdentifier.length == 0 || publicKeyHex.length == 0) {
        return;
    }
    if (! [[self onlineSeenMembers] memberWithKey:publicKeyHex inChat:chat.uniqueIdentifier asks:asks]) {
        return;
    }
    OCTLogInfo(@"online seen: a member %@", asks ? @"asks not to be shown online" : @"may be shown online");
    [self postOnlineSeenOfMembersInChat:chat];
}

/// Our 0x72 to a member who joined, to them alone; nothing while the setting never changed, and nothing from an observer
/// (12.2).
- (void)sendOnlineSeenToPeerId:(uint32_t)peerId groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTOnlineSeenMembers *members = [self onlineSeenMembers];
    __block BOOL sent = NO;
    __block BOOL any = NO;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        BOOL observer = [tox groupSelfRoleForGroupNumber:groupNumber error:nil] == OCTToxGroupRoleObserver;
        NSData *packet = [members packetForJoinAsObserver:observer];
        if (packet != nil) {
            any = YES;
            sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES error:nil];
        }
    }];
    if (any && ! sent) {
        OCTLogWarn(@"online seen: 0x72 did not go to a member who joined");
    }
}

/// A new choice of who sees that we are online: 0x72 to each group connected now where we are no observer, when what
/// members are asked changed (12.2, rule 3).
- (void)onlineSeenChanged:(NSNotification *)notification
{
    NSString *before = notification.userInfo[kOCTOnlineSeenBeforeKey];
    NSString *after = notification.userInfo[kOCTOnlineSeenAfterKey];
    if (before == nil || after == nil) {
        return;
    }
    OCTOnlineSeenMembers *members = [self onlineSeenMembers];
    NSData *asMember = [members groupPacketForChangeFrom:before to:after observer:NO];
    if (asMember == nil) {
        return;
    }
    __block NSUInteger sent = 0;
    __block NSUInteger groups = 0;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        for (NSNumber *number in [tox groupNumbers]) {
            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)number.unsignedIntValue;
            if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                continue;
            }
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
            if (! OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus) ||
                [tox groupSelfRoleForGroupNumber:groupNumber error:nil] == OCTToxGroupRoleObserver) {
                continue;
            }
            groups++;
            if ([tox groupSendCustomPacket:asMember groupNumber:groupNumber lossless:YES error:nil]) {
                sent++;
            }
        }
    }];
    OCTLogInfo(@"online seen: the setting changed, 0x72 to %lu of %lu groups", (unsigned long)sent, (unsigned long)groups);
}

- (void)tox:(OCTTox *)tox groupCustomPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    // KHANDAQ (QA live, F11): a member says it is leaving. It is out of the members at once: its QUIT can be
    // lost on a TCP relay, and toxcore then keeps listing it until the timeout, about 54 s later. Read before
    // the observer check, as on Android: an observer is a member too, and leaves the member list.
    if ([OCTSubmanagerGroupsImpl isGroupLeaveNoticePacket:data]) {
        [self handleGroupLeaveNoticeWithTox:tox groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (inbox #137): the founder's setting History for new members, said to the whole group (02 66).
    if ([OCTNewMemberHistory isPacket:data withId:kOCTNewMemberHistoryPacketSetting]) {
        [self handleNewMemberHistorySettingPacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 22 to 27): the list of the topics (02 71), read the same by
    // either path and as the photo is, before the check of an observer and of a member hidden here: the rules weigh the
    // sender's role themselves.
    if ([OCTForumTopics isPacket:data]) {
        [self.forumTopics packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 14 and 18): the photo of the group (02 6A, 02 6B, 02 6C), read the same
    // by either path, before the check of an observer and of a member hidden here: the photo is the group's, as its
    // topic is, and the rules weigh the sender's role themselves.
    if ([OCTGroupPhotos isGroupPhotoPacket:data]) {
        [self.groupPhotos packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 8 and 12): the state of the group's member list (02 6D), read the
    // same by either path and as the photo is, before the check of an observer and of a member hidden here: the rules
    // weigh the sender's role themselves.
    if ([OCTGroupHiddenList isHiddenListPacket:data]) {
        [self.groupHiddenLists packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 14, 21 and 22): the entries of the group's moderation and its
    // states (02 6F, 02 70), read the same by either path and as the hidden list is, before the check of a member muted
    // or hidden here: the rules weigh the sender's role themselves.
    if ([OCTGroupModeration isModerationPacket:data]) {
        [self.groupModerations packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {
        return;
    }

    // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.2 and 12.3): whether the member asks not to be shown online, to
    // the whole group as their choice changed (0x72, exactly 9 bytes); an observer's went above.
    NSNumber *memberAsksOnline = [OCTOnlineSeen memberAsksFromData:data];
    if (memberAsksOnline != nil) {
        [self takeOnlineSeen:memberAsksOnline.boolValue groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 4 and 6.1): an end of a member's message (02 68), first hand from its author.
    if ([OCTSubmanagerGroupsImpl isAutoDeleteEndPacket:data]) {
        [self takeAutoDeleteEndPacket:data groupNumber:groupNumber peerId:peerId privately:NO];
        return;
    }

    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): when a member's text that waited on their device was
    // written (02 69), first hand from its author; a wrong one is dropped here.
    if ([OCTGroupWrittenTime isWrittenTimePacket:data]) {
        [self takeWrittenTimePacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 2): the signature a member sent with its text
    // (02 51), first hand from its author, to the group only: the private path takes none. A wrong one is dropped here.
    if ([OCTGroupLiveSignature isLiveSignaturePacket:data]) {
        [self takeLiveSignaturePacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3 and 7.4): the map of a member's whole (02 6E), first hand from
    // its author, to the group; one on the private path is of the history (7.5). A wrong one is dropped here.
    if ([OCTGroupWholeMap isWholeMapPacket:data]) {
        [self takeGroupWholeMap:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 3): the signature a member sent right after its
    // file's offer (02 52), first hand from its author, by either path. A wrong one is dropped here.
    if ([OCTGroupFileSignature isFileSignaturePacket:data]) {
        [self takeFileSignaturePacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 6): a request to a member that holds a file
    // (02 54) goes to that member alone; one that came to the whole group is dropped by every member.
    if ([OCTGroupFileHolderRequest isHolderRequestPacket:data]) {
        return;
    }

    // KHANDAQ (audit #2 finding 1, step 3): history-signing-key announcement, protocol version
    // 0x02. Checked before everything else because it is an exact-length packet whose test is three
    // fields deep (magic, version, pktid), so it cannot be confused with any of the 0x01 traffic —
    // and consuming it here keeps a malformed one out of their length arithmetic.
    [self setupHskAnnounceIfNeeded];
    if ([self.hskAnnounce handleIncomingPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    if ([self handleIncomingGroupDeletePacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    if ([self handleIncomingGroupEditPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    if ([self handleIncomingGroupReactionPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    if ([self handleIncomingGroupFileReplyPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    [self setupLiveVideoIfNeeded];
    NSString *peerPublicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    if ([self.liveVideo handleIncomingPacketWithGroupNumber:groupNumber
                                                    peerId:peerId
                                      peerPublicKeyHex:peerPublicKeyHex
                                                      data:data]) {
        return;
    }

    [self setupLiveAudioIfNeeded];
    // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 6): the voice of a member hidden here is not played.
    if ([self.liveAudio isAudioPacket:data] && [self isGroupMemberHiddenWithKey:peerPublicKeyHex]) {
        return;
    }
    if ([self.liveAudio handleIncomingPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }

    [self setupFileTransferIfNeeded];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 7): a REQUEST of a file of ours in a private
    // group is answered only as rule 7 says there.
    if ([self keepsOwnGroupFileFromRequest:data groupNumber:groupNumber peerPublicKeyHex:peerPublicKeyHex]) {
        return;
    }
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 3): a BEGIN of v1 or a 01 11 of a member waits for
    // the 02 52 its author sends right after it.
    [self noteGroupFileOffer:data groupNumber:groupNumber fromKey:peerPublicKeyHex];
    [self.fileTransfer handleIncomingPacketWithGroupNumber:groupNumber
                                                    peerId:peerId
                                          peerPublicKeyHex:peerPublicKeyHex
                                                      data:data];
}

- (void)tox:(OCTTox *)tox groupCustomPrivatePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];

    if (selfPeerId > 0 && peerId == selfPeerId) {
        return;
    }

    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 22 to 27): the list of the topics, as on the public path.
    if ([OCTForumTopics isPacket:data]) {
        [self.forumTopics packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 14 and 18): the photo of the group, as on the public path.
    if ([OCTGroupPhotos isGroupPhotoPacket:data]) {
        [self.groupPhotos packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 8 and 12): the state of the group's member list (02 6D), read the
    // same by either path and as the photo is, before the check of an observer and of a member hidden here: the rules
    // weigh the sender's role themselves.
    if ([OCTGroupHiddenList isHiddenListPacket:data]) {
        [self.groupHiddenLists packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 14, 21 and 22): the moderation's entries and states, as on the
    // public path.
    if ([OCTGroupModeration isModerationPacket:data]) {
        [self.groupModerations packet:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {
        return;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member stopped a file it gets from us (STOP, to us
    // alone): our sends of it go to that member no more until it asks for it again. One to the group is dropped there.
    if ([OCTLargeFileRules fileIdOfStopPacket:data]) {
        NSString *peerPublicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
        [self setupFileTransferIfNeeded];
        [self.fileTransfer handleIncomingStopWithGroupNumber:groupNumber
                                                      peerId:peerId
                                            peerPublicKeyHex:peerPublicKeyHex
                                                        data:data];
        return;
    }

    // KHANDAQ (PRS-02, 12.2 and 12.3): whether the member asks not to be shown online, to us alone as they saw us join.
    NSNumber *memberAsksOnline = [OCTOnlineSeen memberAsksFromData:data];
    if (memberAsksOnline != nil) {
        [self takeOnlineSeen:memberAsksOnline.boolValue groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.1 and 8.1): an end to us alone: its author's, or one a server relays
    // before the row of history it serves.
    if ([OCTSubmanagerGroupsImpl isAutoDeleteEndPacket:data]) {
        [self takeAutoDeleteEndPacket:data groupNumber:groupNumber peerId:peerId privately:YES];
        return;
    }

    // KHANDAQ (GRP-28, section 12, rules 2 and 3): the 02 52 of a file whose BEGIN came to us alone comes so too.
    if ([OCTGroupFileSignature isFileSignaturePacket:data]) {
        [self takeFileSignaturePacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-28, section 12, rule 7): a member asks us alone for a file we hold (02 54): another member's goes as
    // its author would send it, while rule 7 lets it; ours as its 01 14 asks.
    if ([OCTGroupFileHolderRequest isHolderRequestPacket:data]) {
        [self setupFileTransferIfNeeded];
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the member that asks takes back its STOP of the file.
        NSData *fileId = [OCTGroupFileHolderRequest fileIdOfPacket:data];
        if (fileId.length == 32) {
            NSString *askerKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
            [self.fileTransfer memberAsksAgainForFileWithGroupNumber:groupNumber
                                                            msgIdHex:[OCTTox binToHexString:(uint8_t *)fileId.bytes
                                                                                     length:32]
                                                    peerPublicKeyHex:askerKeyHex];
        }
        [self.holderServe takeRequest:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): a map of a whole a member serves with the history (02 6E), to
    // us alone; its author's signature alone says whose it is. A wrong one is dropped here.
    if ([OCTGroupWholeMap isWholeMapPacket:data]) {
        [self takeGroupWholeRelayed:data groupNumber:groupNumber];
        return;
    }

    // KHANDAQ (inbox #137): the history for new members, 02 60 to 02 66 (docs/DESIGN-history-new-members.md), before every
    // other handler and any size check of theirs: a preview (02 62) is up to 37,077 bytes.
    if ([OCTNewMemberHistory isNewMemberHistoryPacket:data]) {
        [self handleNewMemberHistoryPacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (26.11.2026): a member offering to become a contact, or accepting our offer (61/62). No other
    // handler takes these ids; a malformed one is dropped there.
    if ([OCTGroupContactExchange isContactPacket:data]) {
        [self handleGroupContactPacket:data groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ: Android sends NGC file-transfer (BEGIN/CHUNK) — and may send live media — as PRIVATE
    // (unicast) custom packets, so they arrive HERE, not in the broadcast callback. Previously this
    // path only ran histSync, so Android->iOS group photos/videos were silently dropped (no progress,
    // no media). Route private packets through the same media handlers as the broadcast callback
    // first; each handler ignores packets that aren't its own (magic/type), so histSync still runs for
    // genuine history-sync packets.
    // KHANDAQ (#192/#208): reactions and edits may also arrive on the private path (robustness,
    // mirrors the delete/media routing note above)
    if ([self handleIncomingGroupEditPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }
    if ([self handleIncomingGroupReactionPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }
    // KHANDAQ (28.11.2026): the reply of a file whose BEGIN came to us alone comes so too.
    if ([self handleIncomingGroupFileReplyPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }
    NSString *peerPublicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    [self setupLiveVideoIfNeeded];
    if ([self.liveVideo handleIncomingPacketWithGroupNumber:groupNumber
                                                     peerId:peerId
                                           peerPublicKeyHex:peerPublicKeyHex
                                                       data:data]) {
        return;
    }
    [self setupLiveAudioIfNeeded];
    // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 6): the voice of a member hidden here is not played.
    if ([self.liveAudio isAudioPacket:data] && [self isGroupMemberHiddenWithKey:peerPublicKeyHex]) {
        return;
    }
    if ([self.liveAudio handleIncomingPacketWithGroupNumber:groupNumber peerId:peerId data:data]) {
        return;
    }
    [self setupFileTransferIfNeeded];
    // KHANDAQ (GRP-28, section 12, rule 7): as on the public path.
    if ([self keepsOwnGroupFileFromRequest:data groupNumber:groupNumber peerPublicKeyHex:peerPublicKeyHex]) {
        return;
    }
    // KHANDAQ (GRP-28, section 12, rule 3): as on the public path.
    [self noteGroupFileOffer:data groupNumber:groupNumber fromKey:peerPublicKeyHex];
    [self.fileTransfer handleIncomingPacketWithGroupNumber:groupNumber
                                                    peerId:peerId
                                          peerPublicKeyHex:peerPublicKeyHex
                                                      data:data];

    [self setupHistSyncIfNeeded];
    [self.histSync handleIncomingPrivatePacketWithGroupNumber:groupNumber peerId:peerId data:data];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): a row of the history (01 02), stored or found here already,
    // once the sync handled it: the maps of the history that name it look for their texts.
    [self groupWholeHistoryRow:data groupNumber:groupNumber];
}

- (void)tox:(OCTTox *)tox groupModerationWithGroupNumber:(OCTToxGroupNumber)groupNumber
 sourcePeerId:(uint32_t)sourcePeerId
 targetPeerId:(uint32_t)targetPeerId
          event:(OCTToxGroupModEvent)event
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 42): toxcore's removal of our own peer, whoever removed
    // us, leaves the group keeping its history with the line of the removal, before anything else of the event. An
    // event that names no peer (UINT32_MAX) is nobody's.
    NSError *selfError = nil;
    const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfError];
    const BOOL named = ! selfError && sourcePeerId != UINT32_MAX && targetPeerId != UINT32_MAX;
    if (named && event == OCTToxGroupModEventKick && targetPeerId == selfPeerId) {
        [self.groupModerations removedGroupNumber:groupNumber];
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        OCTToxGroupRole role = [tox groupPeerRoleForGroupNumber:groupNumber peerId:targetPeerId error:nil];

        [[self.dataSource managerGetRealmManager] setGroupPeerRole:role peerId:targetPeerId chat:chat];
        [self refreshPeersForChat:chat];
        // KHANDAQ (docs/NETWORK.md rule 74): another member removed is seen anew, its next sight in the group its
        // first. toxcore tells the event while it still lists the peer, online, so the first sight goes after the
        // list was read: an exit of the kick that never comes leaves none, and one that comes drops the row. By the
        // key the peer was listed with, else toxcore's.
        if (named && event == OCTToxGroupModEventKick && targetPeerId != selfPeerId) {
            NSString *removedKey = [self listedGroupPeerKeyForChatKey:chat.uniqueIdentifier peerId:targetPeerId]
                ?: [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:targetPeerId error:nil];
            [[self.dataSource managerGetRealmManager] forgetGroupMemberFirstSeenWithPublicKeyHex:removedKey
                                                                                         forChat:chat];
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 29): one made member, by the role the event says, is told
        // the topics as a peer that joins; an observer it was could not ask.
        if (event == OCTToxGroupModEventUser) {
            [self.forumTopics peerJoinedChat:chat groupNumber:groupNumber peerId:targetPeerId madeMember:YES];
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 24): another member made member counts as a peer that joins.
        // toxcore's event does not say the role before it: one made member from moderator compares as a joiner does.
        if (named && event == OCTToxGroupModEventUser && targetPeerId != selfPeerId) {
            [self.groupModerations madeMemberGroupNumber:groupNumber peerId:targetPeerId];
        }
    }

    OCTLogInfo(@"NGC group moderation group=%u source=%u target=%u event=%ld",
               groupNumber, sourcePeerId, targetPeerId, (long)event);
}

- (void)tox:(OCTTox *)tox groupTopicUpdate:(NSString *)topic
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat && topic.length > 0) {
        [[self.dataSource managerGetRealmManager] updateGroupTopic:topic forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupPasswordUpdate:(NSString *)password
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [[self.dataSource managerGetRealmManager] updateGroupPassword:password forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupTopicLockUpdate:(OCTToxGroupTopicLock)topicLock
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [[self.dataSource managerGetRealmManager] updateGroupTopicLockEnabled:(topicLock == OCTToxGroupTopicLockEnabled) forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupPeerLimitUpdate:(uint16_t)peerLimit
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [[self.dataSource managerGetRealmManager] updateGroupPeerLimit:peerLimit > 0 ? (int32_t)peerLimit : 0 forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupPrivacyStateUpdate:(OCTToxGroupPrivacyState)privacyState
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [[self.dataSource managerGetRealmManager] updateGroupPrivacyState:privacyState forChat:chat];
        NSString *privacyLabel = [self localizedPrivacyNameForState:privacyState];
        [self addGroupSystemMessageWithFormatKey:@"group_system_privacy_changed" argument:privacyLabel toChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupVoiceStateUpdate:(OCTToxGroupVoiceState)voiceState
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat) {
        [[self.dataSource managerGetRealmManager] updateGroupVoiceState:voiceState forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupJoinFail:(OCTToxGroupJoinFail)failType
groupNumber:(OCTToxGroupNumber)groupNumber
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (! chat) {
        return;
    }

    OCTLogWarn(@"NGC group join fail group=%u type=%ld chatId=%@", groupNumber, (long)failType, chat.groupChatIdHex);

    [self refreshPeersForChat:chat];

    // KHANDAQ (parity GRP-05, docs/GROUP-SETTINGS.md section 4): a refusal is never answered with a reconnect at once,
    // and the person hears of it once for each reason, as on the desktop. Before, a full group and a wrong password
    // were told at every refusal, and the maintenance of every 90 s reconnected the group to be refused and told
    // again; any other refusal was tried four times within 25 s and told after them. Now the group waits for its time
    // (-retryRefusedGroups), and what reconnects a disconnected group (the maintenance, an opened chat, a send, an
    // invitation sent) leaves it alone until then. A wrong password of a group this device was never in waits for the
    // person: no password of theirs comes by itself.
    NSString *chatIdHex = [self joinRefusalChatIdHexForChat:chat];

    if (chatIdHex.length == 0) {
        [self notifyGroupJoinDidFail:failType forChat:chat];
        return;
    }

    const OCTGroupRefusal reason = [OCTSubmanagerGroupsImpl groupRefusalForJoinFail:failType];

    if (reason != OCTGroupRefusalUnknown) {
        // An invitation asked of our friends would be taken by itself only to be refused too.
        [self clearPendingFriendAssistedJoinForChatIdHex:chatIdHex];
    }

    // A member: the group has its shared state, whose name is never empty; a group joined by its ID, or by an
    // invitation, has none until a member gave it.
    __block BOOL member = NO;
    [self performSyncOnToxQueue:^(OCTTox *theTox) {
        member = [theTox groupNameForGroupNumber:groupNumber error:nil].length > 0;
    }];

    const BOOL told = [self.groupJoinRefusals noteChatIdHex:chatIdHex
                                                     reason:reason
                                                     member:member
                                                      nowMs:[self joinRefusalNowMs]];
    // KHANDAQ (GRP-10, 9.2): refused for its password, the password kept is dropped, a join that waited waits no more,
    // and Enter password is offered.
    [[self passwordJoinForChatIdHex:chatIdHex] refusedForPassword:(reason == OCTGroupRefusalInvalidPassword)];
    [self savePasswordJoinForChatIdHex:chatIdHex];
    [self scheduleRefusedGroupsRetry];

    if (told) {
        [self notifyGroupJoinDidFail:failType forChat:chat];
    }
}

- (void)tox:(OCTTox *)tox groupPrivateMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
{
    if ([self isGroupNumberBeingLeft:groupNumber]) {
        return;
    }

    if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    if (! chat) {
        NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        chat = [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                       chatIdHex:chatIdHex
                                                       groupName:nil
                                                    privacyState:OCTToxGroupPrivacyStatePublic];
    }

    // KHANDAQ: resolve the sender name by STABLE pubkey, not the volatile peerId.
    NSString *peerName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];
    if (peerName.length == 0) {
        peerName = [NSString stringWithFormat:@"Peer %u", peerId];
    }

    // KHANDAQ (#55): freeze the COUNTERPARTY (sender) stable pubkey so the private thread stays bound
    // to this person even after the peer id is reused — resolved now while the peer id is valid.
    NSString *senderPubkey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

    // KHANDAQ (PWR-01 step 4, inbox #87): a private text came to us alone.
    [self holdPaceForGroupText:message groupNumber:groupNumber selfKeyHex:nil privateMessage:YES tox:tox];

    // KHANDAQ (inbox #105): a private text is a live one too.
    [self noteGroupLiveTextInChat:chat peerId:peerId publicKeyHex:senderPubkey];

    [realmManager addGroupPrivateMessageWithText:message
                                            type:type
                                            chat:chat
                                          peerId:peerId
                                        peerName:peerName
                                  counterpartyId:peerId
                              counterpartyPubkey:senderPubkey
                                       messageId:0
                                      isOutgoing:NO];
}

#pragma mark - Private

- (void)recordGroupSyncConfirmationForChat:(OCTChat *)chat
                               ackerPeerId:(uint32_t)ackerPeerId
                                 messageId:(uint32_t)messageId
                               msgIdHashHex:(NSString *)msgIdHashHex
                                groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *ackerPubkeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:ackerPeerId error:nil];
    NSString *selfPubkeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];

    if (ackerPubkeyHex.length == 0) {
        return;
    }

    if (selfPubkeyHex.length > 0 &&
        [ackerPubkeyHex.uppercaseString isEqualToString:selfPubkeyHex.uppercaseString]) {
        return;
    }

    // KHANDAQ (inbox #74, spec B4): nor a key we had in the group before: no member who has read it.
    if ([self isOwnGroupKeyHex:ackerPubkeyHex inChat:chat]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (msgIdHashHex.length > 0) {
        [realmManager recordGroupSyncConfirmationForOutgoingFileWithHashHex:msgIdHashHex
                                                             ackerPubkeyHex:ackerPubkeyHex
                                                                     inChat:chat];
    }
    else if (messageId > 0) {
        [realmManager recordGroupSyncConfirmationForOutgoingTextMessageId:messageId
                                                           ackerPubkeyHex:ackerPubkeyHex
                                                                   inChat:chat];
    }
}

+ (BOOL)canKickPeerWithRole:(OCTToxGroupRole)peerRole
                   selfRole:(OCTToxGroupRole)selfRole
                 isSelfPeer:(BOOL)isSelfPeer
{
    if (isSelfPeer) {
        return NO;
    }

    if (peerRole == OCTToxGroupRoleFounder) {
        return NO;
    }

    if (selfRole != OCTToxGroupRoleFounder && selfRole != OCTToxGroupRoleModerator) {
        return NO;
    }

    if (selfRole == OCTToxGroupRoleModerator && peerRole == OCTToxGroupRoleModerator) {
        return NO;
    }

    return YES;
}

+ (BOOL)isBlockedGroupPeerWithRole:(OCTToxGroupRole)role
{
    return role == OCTToxGroupRoleObserver;
}

+ (NSString *)sanitizedGroupTopic:(NSString *)topic
{
    if (topic.length == 0) {
        return @"";
    }

    NSString *cleaned = [[topic stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]]
                         stringByReplacingOccurrencesOfString:@"\r" withString:@""];
    cleaned = [cleaned stringByReplacingOccurrencesOfString:@"\n" withString:@""];

    NSData *data = [cleaned dataUsingEncoding:NSUTF8StringEncoding];

    if (! data || data.length <= TOX_GROUP_MAX_TOPIC_LENGTH) {
        return cleaned;
    }

    return [[NSString alloc] initWithBytes:data.bytes length:TOX_GROUP_MAX_TOPIC_LENGTH encoding:NSUTF8StringEncoding] ?: cleaned;
}

+ (BOOL)canSetPeerRole:(OCTToxGroupRole)newRole
               peerRole:(OCTToxGroupRole)peerRole
               selfRole:(OCTToxGroupRole)selfRole
             isSelfPeer:(BOOL)isSelfPeer
{
    if (isSelfPeer || peerRole == OCTToxGroupRoleFounder || newRole == OCTToxGroupRoleFounder) {
        return NO;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 5): a moderator gives the role observer or member to a member or
    // an observer, and nothing else, as Air::canSetRole does. The founder's row is as it was.
    if (selfRole == OCTToxGroupRoleModerator) {
        const BOOL fromMember = peerRole == OCTToxGroupRoleUser || peerRole == OCTToxGroupRoleObserver;
        const BOOL toMember = newRole == OCTToxGroupRoleUser || newRole == OCTToxGroupRoleObserver;
        return fromMember && toMember && newRole != peerRole;
    }

    return selfRole == OCTToxGroupRoleFounder;
}

- (BOOL)isBlockedIncomingPeerId:(uint32_t)peerId groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTToxGroupRole role = [[self.dataSource managerGetTox] groupPeerRoleForGroupNumber:groupNumber
                                                                                 peerId:peerId
                                                                                  error:nil];

    return [self.class isBlockedGroupPeerWithRole:role];
}

- (void)scheduleGroupsSyncIfNeeded
{
    if (! [self.dataSource managerIsToxConnected]) {
        self.pendingGroupsSync = YES;
        return;
    }

    if (self.pendingGroupsSync) {
        self.pendingGroupsSync = NO;
        [self syncGroupsWithTox];
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if ([realmManager groupChats].count == 0 && [self.dataSource managerGetTox].groupCount == 0) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(3 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! [self.dataSource managerIsToxConnected]) {
            return;
        }

        if (self.groupBackgroundWorkPaused) {
            self.pendingGroupsSync = YES;
            return;
        }

        [self syncGroupsWithTox];
    });
}

- (void)setGroupBackgroundWorkPaused:(BOOL)paused
{
    _groupBackgroundWorkPaused = paused;

    if (! paused && self.pendingGroupsSync && [self.dataSource managerIsToxConnected]) {
        self.pendingGroupsSync = NO;
        [self syncGroupsWithTox];
    }
}

- (OCTChat *)persistGroupChatWithNumber:(OCTToxGroupNumber)groupNumber
                              groupName:(NSString *)groupName
                           privacyState:(OCTToxGroupPrivacyState)privacyState
{
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

    return [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                   chatIdHex:chatIdHex
                                                   groupName:groupName
                                                privacyState:privacyState];
}

- (OCTToxGroupNumber)performGroupNewWithPrivacyState:(OCTToxGroupPrivacyState)privacyState
                                           groupName:(NSString *)groupName
                                            peerName:(NSString *)peerName
                                               error:(NSError **)error
{
    OCTTox *tox = [self.dataSource managerGetTox];
    __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
    __block NSError *toxError = nil;

    [tox performSyncBlockOnToxQueue:^{
        groupNumber = [tox groupNewWithPrivacyState:privacyState
                                          groupName:groupName
                                           peerName:peerName
                                              error:&toxError];
    }];

    if (groupNumber != kOCTToxGroupNumberFailure) {
        // KHANDAQ: persist immediately so a newly created group survives a crash/relaunch (toxcore
        // otherwise keeps it only in the in-memory save until the next periodic write).
        [self.dataSource managerSaveTox];
    }

    if (error) {
        *error = toxError;
    }

    return groupNumber;
}

- (void)finalizeNewGroupWithNumber:(OCTToxGroupNumber)groupNumber
                         groupName:(NSString *)groupName
                      privacyState:(OCTToxGroupPrivacyState)privacyState
                    systemMessageKey:(NSString *)systemMessageKey
{
    OCTChat *chat = [self persistGroupChatWithNumber:groupNumber groupName:groupName privacyState:privacyState];
    [self finishNewGroupSetupForChat:chat groupNumber:groupNumber];
    // KHANDAQ (inbox #137): the founder's record starts here; a group made here asks nobody for its history.
    [self memberHistoryJoinedChatIdHex:[[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:nil]
                             newMember:NO];

    if (systemMessageKey.length > 0) {
        [self addGroupSystemMessageWithFormatKey:systemMessageKey argument:nil toChat:chat];
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 10.2): a group made here begins with the default as our own timer.
    [[self autoDeleteBook] beginGroupWithDefaultInChat:chat];
}

- (NSString *)defaultGroupPeerName
{
    // KHANDAQ (#15): publish the real Tox self-name as our NGC peer name (used when accepting an
    // invite / preparing group activity). Previously this returned the hard-coded "Khandaq", so
    // everyone who joined via an invite appeared — and had their messages attributed — as "Khandaq".
    NSString *selfName = [[self.dataSource managerGetTox] userName];
    if (selfName.length > 0) {
        return selfName;
    }
    return kOCTDefaultGroupPeerName;
}

- (NSString *)chatIdHexFromInviteData:(NSData *)inviteData
{
    if (inviteData.length < TOX_GROUP_CHAT_ID_SIZE) {
        return nil;
    }

    return [[self normalizedGroupChatIdHexString:[OCTTox binToHexString:(uint8_t *)inviteData.bytes length:TOX_GROUP_CHAT_ID_SIZE]] copy];
}

/**
 * KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): YES for an invitation to a group we are in, which
 * is dropped as Android drops it: no card, no notification, nothing joined. Taking it would replace our membership (and
 * a founder's key) with a new one: gc_accept_invite does not refuse it, it makes a new chat with the same id. Its sender
 * hears which member we are there instead (162, why 02). Before, only a group that was connected with members dropped
 * it, and Join on the card of any other replaced the membership.
 *
 * An invitation that answers our own join by ID (184) is still taken while no member has answered that join: it
 * replaces the instance that never connected, as before (-acceptFriendAssistedInviteFromFriendNumber:...).
 */
- (BOOL)dropGroupInviteToJoinedGroupFromFriendNumber:(OCTToxFriendNumber)friendNumber inviteData:(NSData *)inviteData
{
    NSString *chatIdHex = [self chatIdHexFromInviteData:inviteData];

    if (chatIdHex.length != 64) {
        return NO;
    }

    const BOOL joinByIdPending = [self isFriendAssistedJoinPendingForChatIdHex:chatIdHex] ||
                                 [self isPasswordJoinWaitingForChatIdHex:chatIdHex.lowercaseString];
    __block BOOL drop = NO;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        // KHANDAQ (GRP-10, 9.2 and the case i16): an instance that never synced (no shared state, no name) is no
        // membership: one the members refused for its password waits for another invitation, a card again.
        const BOOL synced = [tox groupNameForGroupNumber:groupNumber error:nil].length > 0;

        if (joinByIdPending || ! synced) {
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
            uint32_t peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];

            if (connectionStatus <= 0 || peerCount <= 1) {
                return;
            }
        }

        drop = YES;
        [self sendGroupInviteMemberPacketWithReason:OCTGroupInviteMemberReasonAlreadyMember
                                     toFriendNumber:friendNumber
                                        groupNumber:groupNumber
                                              onTox:tox];
    }];

    return drop;
}

/**
 * KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): tells the contact whose invitation to the group of
 * `groupNumber` we took (why 01) or dropped (why 02) our own key in that group, in the packet 162. Only to that contact
 * and only about that group; at most once per contact and group in 60 seconds. One that toxcore refuses (the contact is
 * not online) is not retried: the next invitation asks again. NO when nothing went. Call on the tox queue.
 */
- (BOOL)sendGroupInviteMemberPacketWithReason:(OCTGroupInviteMemberReason)reason
                               toFriendNumber:(OCTToxFriendNumber)friendNumber
                                  groupNumber:(OCTToxGroupNumber)groupNumber
                                        onTox:(OCTTox *)tox
{
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
    NSString *selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    NSString *contactKey = [tox publicKeyFromFriendNumber:friendNumber error:nil];
    NSData *packet = [OCTGroupInviteMemberPacket packetWithReason:reason
                                                   groupChatIdHex:chatIdHex ?: @""
                                               memberPublicKeyHex:selfKey ?: @""];

    if (packet == nil || contactKey.length != 64) {
        OCTLogInfo(@"NGC invite member not sent friend=%d group=%u: no chat id, own key or contact", friendNumber, groupNumber);
        return NO;
    }

    NSString *limitKey = [NSString stringWithFormat:@"%@|%@", contactKey.lowercaseString, chatIdHex.lowercaseString];
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];

    @synchronized (self.groupInviteMemberSentAt) {
        NSNumber *sentAt = self.groupInviteMemberSentAt[limitKey];

        if (sentAt != nil && now - sentAt.doubleValue >= 0 && now - sentAt.doubleValue < kOCTGroupInviteMemberMinIntervalSec) {
            OCTLogInfo(@"NGC invite member not sent friend=%d group=%u: one went less than a minute ago", friendNumber, groupNumber);
            return NO;
        }
    }

    const BOOL sent = [tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil];

    if (sent) {
        @synchronized (self.groupInviteMemberSentAt) {
            self.groupInviteMemberSentAt[limitKey] = @(now);
        }
    }

    OCTLogInfo(@"NGC invite member friend=%d group=%u reason=%u sent=%d", friendNumber, groupNumber, reason, sent);
    return sent;
}

- (OCTToxGroupNumber)groupNumberInToxForChatIdHex:(NSString *)chatIdHex
{
    __block OCTToxGroupNumber result = kOCTToxGroupNumberFailure;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        result = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];
    }];

    return result;
}

- (void)finishNewGroupSetupForChat:(OCTChat *)chat groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (! chat || groupNumber == kOCTToxGroupNumberFailure) {
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

    if (chatIdHex.length > 0 && chat.groupChatIdHex.length == 0) {
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
            theChat.groupChatIdHex = chatIdHex;
        }];
    }

    [self refreshPeersForChat:chat];

    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupConnectionStatusChangeNotification
                                                                    object:nil
                                                                  userInfo:@{
        kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier,
        @"connected": @YES,
    }];
}

- (void)bootstrapGroupConnectionForChat:(OCTChat *)chat groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (! chat || groupNumber == kOCTToxGroupNumberFailure) {
        return;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

    // 0 = connecting (announce lookup running); reconnect would restart it from zero. One whose members refused us is
    // asked again in its time (GRP-05).
    if (connectionStatus < 0 && ! [self isGroupHeldByRefusalWithGroupNumber:groupNumber onTox:tox]) {
        [tox groupReconnectWithGroupNumber:groupNumber error:nil];
        connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
    }

    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

    if (chatIdHex.length > 0 && chat.groupChatIdHex.length == 0) {
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
            theChat.groupChatIdHex = chatIdHex;
        }];
    }

    [self refreshPeersForChat:chat];
    [self maintainAllGroups];

    if (chatIdHex.length == 64) {
        [self sendGroupInviteRequestToFriendsForChatIdHex:chatIdHex];
    }

    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupConnectionStatusChangeNotification
                                                                    object:nil
                                                                  userInfo:@{
        kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier,
        @"connected": @((connectionStatus > 0) || [tox groupPeerCountForGroupNumber:groupNumber error:nil] >= 1),
    }];
}

- (BOOL)prepareChatForGroupActivity:(OCTChat *)chat
                           peerName:(NSString *)peerName
                              error:(NSError **)error
{
    NSParameterAssert(chat);
    NSAssert(chat.isGroup, @"Chat must be a group chat.");

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): a group left with its history is joined again only by an
    // invitation taken or a join by its ID, never by itself (a start of the app, opening it, sending, the maintenance).
    if ([realmManager isGroupLeftForChat:chat]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageGroupNotFound
                                     description:@"Cannot prepare group chat"
                                   failureReason:@"The group was left"];
        }
        return NO;
    }

    NSString *resolvedPeerName = peerName.length > 0 ? peerName : [self defaultGroupPeerName];
    NSString *normalizedChatId = [self normalizedGroupChatIdHexString:chat.groupChatIdHex];
    __block BOOL success = NO;
    __block NSError *localError = nil;
    __block OCTToxGroupNumber joinedGroupNumber = kOCTToxGroupNumberFailure;
    __block NSArray<OCTGroupPendingLeave *> *rejoinedLeaves = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        // KHANDAQ (QA live, F11): not the instance whose leave is pending, which is gone for the app: the group is
        // joined again below.
        if (chat.groupNumber >= 0 && ! [self.pendingGroupLeaves containsGroupNumber:(OCTToxGroupNumber)chat.groupNumber]) {
            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
            NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

            if (chatIdHex.length > 0) {
                int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

                // One whose members refused us is asked again in its time (GRP-05).
                if (connectionStatus < 0 && ! [self.groupJoinRefusals holdsChatIdHex:chatIdHex]) {
                    [tox groupReconnectWithGroupNumber:groupNumber error:nil];
                }

                success = YES;
                return;
            }
        }

        NSString *chatIdHex = normalizedChatId;

        if (chatIdHex.length == 0 && chat.groupNumber >= 0) {
            chatIdHex = [self normalizedGroupChatIdHexString:[tox groupChatIdHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil]];
        }

        if (chatIdHex.length != 64) {
            return;
        }

        OCTToxGroupNumber existingGroupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (existingGroupNumber != kOCTToxGroupNumberFailure) {
            joinedGroupNumber = existingGroupNumber;
            success = YES;
            return;
        }

        // KHANDAQ (QA live, F11): a join path too: toxcore refuses it while the instance whose leave is pending exists.
        rejoinedLeaves = [self leavePendingGroupsBeforeRejoinOfChatIdHex:chatIdHex onTox:tox];

        joinedGroupNumber = [tox groupJoinWithChatIdHex:chatIdHex
                                                 peerName:resolvedPeerName
                                                 password:chat.groupPassword
                                                    error:&localError];
        success = joinedGroupNumber != kOCTToxGroupNumberFailure;

        if (success) {
            [self markGroupJoinedForFirstSaveWithChatIdHex:chatIdHex];
        }
    }];

    if (rejoinedLeaves.count > 0) {
        [self pendingGroupLeavesDidChange];
    }

    if (! success) {
        if (error) {
            *error = localError ?: [OCTTox createErrorWithCode:OCTToxErrorGroupSendMessageGroupNotFound
                                                   description:@"Cannot prepare group chat"
                                                 failureReason:@"Group is missing from Tox and has no chat ID"];
        }
        return NO;
    }

    if (joinedGroupNumber != kOCTToxGroupNumberFailure) {
        NSString *persistChatId = normalizedChatId.length == 64 ? normalizedChatId : chat.groupChatIdHex;

        [realmManager getOrCreateGroupChatWithGroupNumber:joinedGroupNumber
                                                chatIdHex:persistChatId
                                                groupName:chat.groupName
                                             privacyState:(OCTToxGroupPrivacyState)chat.groupPrivacyState];

        [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
            theChat.groupNumber = (int32_t)joinedGroupNumber;
            if (persistChatId.length > 0) {
                theChat.groupChatIdHex = [[self normalizedGroupChatIdHexString:persistChatId] copy];
            }
        }];

        [self bootstrapGroupConnectionForChat:chat groupNumber:joinedGroupNumber];

        if (persistChatId.length == 64) {
            [self sendGroupInviteRequestToFriendsForChatIdHex:persistChatId];
        }
    }
    else if (chat.groupNumber >= 0) {
        __block NSString *chatIdHex = nil;

        [self performSyncOnToxQueue:^(OCTTox *tox) {
            chatIdHex = [tox groupChatIdHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
        }];

        if (chatIdHex.length > 0 && chat.groupChatIdHex.length == 0) {
            [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
                theChat.groupChatIdHex = [self normalizedGroupChatIdHexString:chatIdHex];
            }];
        }
    }

    return YES;
}

/// KHANDAQ (X-5): the row of a file the history sync of a group brought, under the name the members list gives its
/// author; in Khandaq Community one that waits for a tap, its bytes gone (docs/LARGE-FILES.md section 2). On the main
/// thread, where the Realm lives.
- (nullable OCTMessageAbstract *)addSyncedGroupFileInChat:(OCTChat *)chat
                                                 fileName:(NSString *)fileName
                                                 filePath:(NSString *)filePath
                                                 fileSize:(uint64_t)fileSize
                                                  fileUTI:(NSString *)fileUTI
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                             msgIdHashHex:(NSString *)msgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
{
    return [self addSyncedGroupFileInChat:chat
                                 fileName:fileName
                                 filePath:filePath
                                 fileSize:fileSize
                                  fileUTI:fileUTI
                                   peerId:peerId
                                 peerName:peerName
                          senderPubkeyHex:senderPubkeyHex
                             msgIdHashHex:msgIdHashHex
                             dateInterval:dateInterval
                         relayerPubkeyHex:nil];
}

/// KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 5): the same, with the key of the member whose
/// packet stores the row, the member who relayed it.
- (nullable OCTMessageAbstract *)addSyncedGroupFileInChat:(OCTChat *)chat
                                                 fileName:(NSString *)fileName
                                                 filePath:(NSString *)filePath
                                                 fileSize:(uint64_t)fileSize
                                                  fileUTI:(NSString *)fileUTI
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                             msgIdHashHex:(NSString *)msgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex
{
    return [self addSyncedGroupFileInChat:chat
                                 fileName:fileName
                                 filePath:filePath
                                 fileSize:fileSize
                                  fileUTI:fileUTI
                                   peerId:peerId
                                 peerName:peerName
                          senderPubkeyHex:senderPubkeyHex
                             msgIdHashHex:msgIdHashHex
                             dateInterval:dateInterval
                         relayerPubkeyHex:relayerPubkeyHex
                                fileBlock:nil];
}

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the same; a row with no `filePath` is the row
/// of a file before its bytes, which waits for them, and `fileBlock` sets more of its file in the same write.
- (nullable OCTMessageAbstract *)addSyncedGroupFileInChat:(OCTChat *)chat
                                                 fileName:(NSString *)fileName
                                                 filePath:(NSString *)filePath
                                                 fileSize:(uint64_t)fileSize
                                                  fileUTI:(NSString *)fileUTI
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                             msgIdHashHex:(NSString *)msgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex
                                                fileBlock:(nullable void (^)(OCTMessageFile *file))fileBlock
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    // KHANDAQ (audit F-6): same as the synced-text path: never let the packet's peer name into
    // the shared peer table. Prefer the name toxcore itself vouches for (resolved by the stable
    // pubkey), and fall back to the packet's claim only when the author is not in our roster;
    // either way it is frozen on this row alone.
    // KHANDAQ (names, docs/NAMES.md §9): by the author's key first, as a text is.
    NSString *rosterNameByKey = [self groupRosterPeerNameForChat:chat pubkeyHex:senderPubkeyHex];
    NSString *frozenPeerName = rosterNameByKey ?: peerName;

    if (! rosterNameByKey && peerId > 0) {
        NSString *rosterName = [self groupPeerNameByPubkeyForGroupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                  peerId:peerId
                                                                    chat:chat];

        if (rosterName.length > 0) {
            frozenPeerName = rosterName;
        }
    }

    // KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file a member relayed in Khandaq Community keeps nothing, as
    // one of one packet: its entry waits for a tap, which asks its author for it (a REQUEST). One that names no
    // author or no id of its file could never be asked for, and is not kept at all.
    NSString *rowPath = filePath;
    OCTMessageFileType rowType = filePath.length > 0 ? OCTMessageFileTypeReady : OCTMessageFileTypeWaitingConfirmation;
    if ([OCTNewMemberHistory isCommunityChatId:chat.groupChatIdHex]) {
        if (filePath.length > 0) {
            [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        }
        if (senderPubkeyHex.length != 64 || msgIdHashHex.length != 64) {
            return nil;
        }
        rowPath = @"";
        rowType = OCTMessageFileTypeWaitingConfirmation;
    }

    OCTMessageAbstract *synced = [realmManager addGroupSyncedMessageWithFileName:fileName
                                                                        fileSize:fileSize
                                                                        filePath:rowPath
                                                                        fileType:rowType
                                                                            chat:chat
                                                                          peerId:peerId
                                                                        peerName:frozenPeerName
                                                                 senderPubkeyHex:senderPubkeyHex
                                                                         fileUTI:fileUTI
                                                              groupMsgIdHashHex:msgIdHashHex
                                                                    dateInterval:dateInterval
                                                                relayerPubkeyHex:relayerPubkeyHex
                                                                       fileBlock:fileBlock];
    // KHANDAQ (task 31): the end that waited for it (one its server relayed comes right before it).
    [[self autoDeleteBook] judgeGroupMessage:synced inChat:chat authorKey:senderPubkeyHex];
    return synced;
}

/// KHANDAQ (0.2.60, GRP-24): our own row of the group's chat with the file `msgIdHex`, the latest; nil for none. On the
/// main thread: it reads the Realm.
- (nullable OCTMessageAbstract *)ownGroupFileRowForGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber];

    if (! chat || msgIdHex.length == 0) {
        return nil;
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ "
                              @"AND senderUniqueIdentifier == nil AND groupSenderPeerId == 0",
                              chat.uniqueIdentifier, msgIdHex];
    RLMResults *rows = [[[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class]
                                                                         predicate:predicate]
                        sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    return rows.firstObject;
}

/// KHANDAQ (0.2.60): where the file this device sent the group with `msgIdHex` is, while it may go again to a member
/// that missed chunks of it: our own row of the group's chat with that id, its file there, as long as it went and not
/// changed since (OCTNgcGroupFileTransfer sentFileAtPath:servableWithSize:sentAt:); nil else. On the main thread: it
/// reads the Realm.
/// KHANDAQ (02.12.2026, inbox #106, MED-12): nil for a row marked Canceled. The transfer refuses a file the person
/// cancelled only while the app runs (cancelSendForMsgIdHex:); after a restart this lookup gave it to whoever asked.
/// The mark on the row is kept with the history of the group, so a cancelled file goes to nobody, ever.
- (nullable NSString *)sentGroupFilePathForGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    OCTMessageAbstract *row = [self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex];
    OCTMessageFile *file = row.messageFile;
    // KHANDAQ (task 18, I8): a file of the second space is served from the transfer's plain copy.
    NSString *filePath = file.fileType == OCTMessageFileTypeCanceled ? [file filePath]
                                                                      : [OCTSpaceFiles transferPathForPath:[file filePath]];

    if (filePath.length == 0 || file.fileType == OCTMessageFileTypeCanceled
        || ! [OCTNgcGroupFileTransfer sentFileAtPath:filePath
                                    servableWithSize:(uint64_t)file.fileSize
                                              sentAt:row.dateInterval]) {
        return nil;
    }

    return filePath;
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place the send of our file `msgIdHex` reached, its last chunk
 * sent, kept in the profile (OCTNgcKeyValue) for a restart of the app while its row is a file of ours still going: one
 * that went whole or was called off keeps none, and a place that comes after either is not written. On the main thread.
 */
- (void)keepOwnSendPlace:(NSUInteger)lastChunk groupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber];
    OCTMessageAbstract *row = [self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex];
    NSString *key = [OCTNgcGroupFileTransfer ownSendPlaceKeyForGroupChatIdHex:chat.groupChatIdHex msgIdHex:msgIdHex];

    if (! key || ! row || row.messageFile.fileType != OCTMessageFileTypeLoading || row.messageFile.isDelivered) {
        return;
    }

    [[self.dataSource managerGetRealmManager] setNgcValue:[NSString stringWithFormat:@"%lu", (unsigned long)lastChunk]
                                                   forKey:key];
}

/// KHANDAQ (MED-16): the place an earlier run kept for the send of our file `msgIdHex` (keepOwnSendPlace:...), its last
/// chunk sent; -1 for none. On the main thread.
- (NSInteger)keptOwnSendPlaceForGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber];
    NSString *key = [OCTNgcGroupFileTransfer ownSendPlaceKeyForGroupChatIdHex:chat.groupChatIdHex msgIdHex:msgIdHex];

    if (! key) {
        return -1;
    }

    NSString *value = [[self.dataSource managerGetRealmManager] ngcValueForKey:key];
    return [OCTNgcGroupFileTransfer ownSendPlaceChunkOfValue:value];
}

/// KHANDAQ (MED-16): the place the send of our file `message` to the group of `chat` kept goes: it went whole, or the
/// person called it off. On the main thread.
- (void)dropOwnSendPlaceOfGroupFile:(OCTMessageAbstract *)message chat:(OCTChat *)chat
{
    NSString *key = [OCTNgcGroupFileTransfer ownSendPlaceKeyForGroupChatIdHex:chat.groupChatIdHex
                                                                     msgIdHex:message.messageFile.groupMsgIdHashHex];

    if (key) {
        [[self.dataSource managerGetRealmManager] removeNgcValueForKey:key];
    }
}

- (void)setupFileTransferIfNeeded
{
    if (self.fileTransfer) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.fileTransfer = [[OCTNgcGroupFileTransfer alloc]
        initWithSendPacketBlock:^BOOL(uint32_t groupNumber, NSData *packet, NSError **error) {
            __strong typeof(weakSelf) self = weakSelf;

            // KHANDAQ (QA live, F11): nothing more goes to a group whose leave is pending (the same in each send block
            // below): for the user it is gone, as it was when tox_group_leave came at once.
            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }

            // KHANDAQ (0.2.57): on the tox queue. The packets of a group file go from the transfer's own queues, and
            // toxcore, which has no lock of its own here, ran them into the send array of each member while
            // tox_iterate acknowledged, resent and dropped entries of the same arrays on its queue.
            __block BOOL sent = NO;
            __block NSError *sendError = nil;
            [self performSyncOnToxQueue:^(OCTTox *tox) {
                NSError *toxError = nil;
                sent = [tox groupSendCustomPacket:packet groupNumber:groupNumber lossless:YES error:&toxError];
                sendError = toxError;
                // KHANDAQ (PWR-01 step 4b, inbox #87): the data of a file of ours holds toxcore's pace.
                if (sent) {
                    [tox holdToxcorePace];
                }
            }];
            if (error) {
                *error = sendError;
            }
            return sent;
        }
        incomingFilesDirectory:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return @"";
            }

            OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

            if (! chat) {
                return @"";
            }

            return [self groupFilesDirectoryForChat:chat createIfNeeded:YES];
        }
        incomingBeginBlock:^(uint32_t groupNumber,
                             uint32_t peerId,
                             NSString *senderPublicKeyHex,
                             NSString *fileName,
                             NSString *filePath,
                             uint64_t fileSize,
                             NSString *msgIdHex,
                             NSTimeInterval offeredAt,
                             NSTimeInterval sentAt) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            [self handleIncomingGroupFileBeginWithGroupNumber:groupNumber
                                                       peerId:peerId
                                          senderPublicKeyHex:senderPublicKeyHex
                                                     fileName:fileName
                                                     filePath:filePath
                                                     fileSize:fileSize
                                                     msgIdHex:msgIdHex
                                                    offeredAt:offeredAt
                                                       sentAt:sentAt];
        }
        incomingCompleteBlock:^(uint32_t groupNumber,
                                uint32_t peerId,
                                NSString *senderPublicKeyHex,
                                NSString *fileName,
                                NSString *filePath,
                                uint64_t fileSize,
                                NSString *msgIdHex,
                                NSTimeInterval offeredAt,
                                NSTimeInterval sentAt) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            [self handleIncomingGroupFileCompleteWithGroupNumber:groupNumber
                                                          peerId:peerId
                                             senderPublicKeyHex:senderPublicKeyHex
                                                        fileName:fileName
                                                        filePath:filePath
                                                        fileSize:fileSize
                                                        msgIdHex:msgIdHex
                                                       offeredAt:offeredAt
                                                          sentAt:sentAt];
        }
        transferProgressBlock:^(uint32_t groupNumber, NSString *msgIdHex, float progress) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            [self handleIncomingGroupFileProgressWithGroupNumber:groupNumber
                                                        msgIdHex:msgIdHex
                                                        progress:progress];
        }];
    // KHANDAQ (PWR-01 step 4b, inbox #87): and the data of a member's file holds toxcore's pace.
    self.fileTransfer.fileDataCameBlock = ^(uint32_t groupNumber) {
        [[weakSelf.dataSource managerGetTox] holdToxcorePace];
    };
    // KHANDAQ (inbox #106, task 14): a file of a member follows the downloads rule of the app at its BEGIN, and one it
    // does not take waits in its row for a tap.
    self.fileTransfer.incomingTakesFileBlock = ^BOOL (uint32_t groupNumber, NSString *senderPublicKeyHex,
                                                      NSString *fileName, uint64_t fileSize, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;

        return self ? [self takesIncomingGroupFileWithGroupNumber:groupNumber
                                               senderPublicKeyHex:senderPublicKeyHex
                                                         fileName:fileName
                                                         fileSize:fileSize
                                                         msgIdHex:msgIdHex]
                    : YES;
    };
    self.fileTransfer.incomingWaitsTapBlock = ^(uint32_t groupNumber, uint32_t peerId, NSString *senderPublicKeyHex,
                                                NSString *fileName, NSString *filePath, uint64_t fileSize,
                                                NSString *msgIdHex, NSTimeInterval offeredAt, NSTimeInterval sentAt) {
        __strong typeof(weakSelf) self = weakSelf;

        [self handleIncomingGroupFileWaitsWithGroupNumber:groupNumber
                                                   peerId:peerId
                                       senderPublicKeyHex:senderPublicKeyHex
                                                 fileName:fileName
                                                 fileSize:fileSize
                                                 msgIdHex:msgIdHex
                                                offeredAt:offeredAt
                                                   sentAt:sentAt];
    };
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a file of one packet or a BEGIN the group's moderation
    // keeps out keeps nothing.
    self.fileTransfer.incomingKeptOutBlock = ^BOOL (uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;

        return self && [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber
                                                                     author:senderPublicKeyHex
                                                                   msgIdHex:msgIdHex];
    };
    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a file a tap asked for that came to nothing says its sender
    // did not send it, on its entry, before the drop below ends the entry.
    self.fileTransfer.incomingNotSentAgainBlock = ^(uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *chat = self ? [self chatForGroupNumber:groupNumber createIfNeeded:NO] : nil;
        OCTMessageAbstract *row = chat ? [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                           senderPubkey:senderPublicKeyHex
                                                                                   chat:chat] : nil;
        if (! row.uniqueIdentifier) {
            return;
        }
        if (! self.groupFilesNotSentAgain) {
            self.groupFilesNotSentAgain = [NSMutableSet set];
        }
        [self.groupFilesNotSentAgain addObject:row.uniqueIdentifier];
    };
    self.fileTransfer.incomingDroppedBlock = ^(uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        [self handleIncomingGroupFileDroppedWithGroupNumber:groupNumber
                                         senderPublicKeyHex:senderPublicKeyHex
                                                   msgIdHex:msgIdHex];
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file whose sender left the group waits for them with
    // what came, its row still loading, and goes on once they are back.
    self.fileTransfer.incomingSenderAwayBlock = ^(uint32_t groupNumber, NSString *senderPublicKeyHex,
                                                  NSString *msgIdHex, BOOL away) {
        __strong typeof(weakSelf) self = weakSelf;

        [self handleIncomingGroupFileSenderAwayWithGroupNumber:groupNumber
                                            senderPublicKeyHex:senderPublicKeyHex
                                                      msgIdHex:msgIdHex
                                                          away:away];
    };
    // KHANDAQ (MED-16): one given up for want of room for what it misses says so, before its row ends.
    self.fileTransfer.incomingNoRoomBlock = ^(uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex,
                                              NSString *fileName, uint64_t missingBytes) {
        __strong typeof(weakSelf) self = weakSelf;
        OCTChat *chat = self ? [self chatForGroupNumber:groupNumber createIfNeeded:NO] : nil;
        void (^noRoom)(OCTChat *, NSString *, OCTToxFileSize) = self.groupFileNoRoom;

        if (chat && noRoom) {
            noRoom(chat, fileName, (OCTToxFileSize)MIN(missingBytes, (uint64_t)LLONG_MAX));
        }
    };
    // KHANDAQ (0.2.60): a member asks for chunks of a group file the transfer does not hold: a file of ours from
    // before a restart, maybe. On the main thread, where the Realm lives.
    self.fileTransfer.sentFileLookupBlock = ^(uint32_t groupNumber, NSString *msgIdHex, void (^reply)(NSString *)) {
        __strong typeof(weakSelf) self = weakSelf;
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): and goes with its signature.
        [self prepareOwnFileSignatureOfRow:[self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex]
                               groupNumber:groupNumber];
        reply(self ? [self sentGroupFilePathForGroupNumber:groupNumber msgIdHex:msgIdHex] : nil);
    };
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): and when it went, which its BEGIN says again.
    self.fileTransfer.sentFileTimeBlock = ^NSTimeInterval (uint32_t groupNumber, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        OCTMessageAbstract *row = self ? [self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex] : nil;
        return row ? row.dateInterval : 0;
    };
    // KHANDAQ (0.2.57): the members a group file packet goes to, for the pace of what this device sends: the confirmed
    // peers but this one (the count has this one in it).
    self.fileTransfer.memberCountBlock = ^NSUInteger (uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;
        __block uint32_t count = 0;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            count = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
        }];
        return count > 1 ? (NSUInteger)(count - 1) : 0;
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether a packet of a file of ours reaches a member now: our own
    // node online (UX-1, NET-01: toxcore keeps the members confirmed for a while after the network goes) and a
    // confirmed peer but this one, as the count above. With none for a few seconds the file waits for one.
    self.fileTransfer.memberToSendToBlock = ^BOOL (uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;
        if (! self || ! [self.dataSource managerIsToxConnected]) {
            return NO;
        }
        __block uint32_t count = 0;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            count = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
        }];
        return count > 1;
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members a packet of a file of ours to the group goes to, by
    // their keys in upper case: the confirmed peers but this one, as the count above. Asked once a member stopped the
    // file (STOP): its send ends once each did. On the tox queue.
    self.fileTransfer.memberKeysToSendToBlock = ^NSSet<NSString *> *(uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return nil;
        }
        NSMutableSet<NSString *> *keys = [NSMutableSet set];
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:nil];
            for (NSNumber *peer in [tox groupPeerIdsForGroupNumber:groupNumber error:nil]) {
                if (peer.unsignedIntValue == selfPeerId) {
                    continue;
                }
                NSString *key = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                  peerId:peer.unsignedIntValue
                                                                   error:nil];
                if (key.length > 0) {
                    [keys addObject:key.uppercaseString];
                }
            }
        }];
        return keys;
    };
    // KHANDAQ (MED-16): a BEGIN of a member's file stopped or deleted here is answered with a STOP. On the main thread.
    self.fileTransfer.incomingStoppedHereBlock = ^BOOL (uint32_t groupNumber, NSString *senderPublicKeyHex,
                                                        NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        return self && [self isGroupFileStoppedHereWithGroupNumber:groupNumber
                                                senderPublicKeyHex:senderPublicKeyHex
                                                          msgIdHex:msgIdHex];
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place the send of a file of ours reached, kept for a
    // restart of the app: given on the upload queue once every 32 chunks and written on the main thread, where the
    // Realm and the file's row are; and the place an earlier run kept, asked on the main thread as a send starts.
    self.fileTransfer.keepOwnSendPlaceBlock = ^(uint32_t groupNumber, NSString *msgIdHex, NSUInteger lastChunk) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [weakSelf keepOwnSendPlace:lastChunk groupNumber:groupNumber msgIdHex:msgIdHex];
        });
    };
    self.fileTransfer.keptOwnSendPlaceBlock = ^NSInteger (uint32_t groupNumber, NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        return self ? [self keptOwnSendPlaceForGroupNumber:groupNumber msgIdHex:msgIdHex] : -1;
    };
    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a member's BEGIN of v2 named the notice for old members
    // its sender sends with it: the app keeps it, so that text is hidden here. On the main thread.
    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a file of ours over 200 MiB goes as v2 behind its switch,
    // with the notice for old members the app words, sent as an ordinary text of the group right after its first BEGIN.
    self.fileTransfer.v2SendOn = self.largeFileV2Send;
    self.fileTransfer.largeFileNoticeTextBlock = ^NSString *(NSString *fileName, uint64_t fileSize) {
        __strong typeof(weakSelf) self = weakSelf;
        NSString *(^words)(NSString *, uint64_t) = self.largeFileNoticeText;
        return words ? words(fileName, fileSize) : nil;
    };
    self.fileTransfer.largeFileNoticeWentBlock = ^BOOL (NSString *msgIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        BOOL (^went)(NSString *) = self.largeFileNoticeWent;
        return went ? went(msgIdHex) : NO;
    };
    self.fileTransfer.largeFileNoticeSendBlock = ^BOOL (uint32_t groupNumber, NSString *text) {
        __strong typeof(weakSelf) self = weakSelf;
        if (! self || text.length == 0) {
            return NO;
        }
        __block BOOL sent = NO;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            uint32_t messageId = 0;
            sent = [tox groupSendMessage:text
                                    type:OCTToxMessageTypeNormal
                             groupNumber:groupNumber
                               messageId:&messageId
                                   error:nil];
        }];
        return sent;
    };
    self.fileTransfer.largeFileNoticeSentBlock = ^(uint32_t groupNumber, NSString *msgIdHex, NSData *noticeHash) {
        __strong typeof(weakSelf) self = weakSelf;
        void (^told)(OCTChat *, NSString *, NSString *, NSData *) = self.largeFileNoticeSent;
        OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
        if (! told || ! chat) {
            return;
        }
        __block NSString *selfKeyHex = nil;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        }];
        told(chat, msgIdHex, selfKeyHex.uppercaseString ?: @"", noticeHash);
    };
    self.fileTransfer.noticeNamedBlock = ^(uint32_t groupNumber, NSString *senderPublicKeyHex, NSData *noticeHash) {
        __strong typeof(weakSelf) self = weakSelf;
        void (^named)(OCTChat *, NSString *, NSData *) = self.largeFileNoticeNamed;
        OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
        if (named && chat) {
            named(chat, senderPublicKeyHex.uppercaseString, noticeHash);
        }
    };
    // KHANDAQ (0.2.57): whether toxcore reaches a member only through a TCP relay, for the pace of the relays (as the
    // desktop, cbeb1d1f): it says TCP for a member it has no direct path to. toxcore lists this device among the peers
    // too, as TCP while it has no UDP of its own, so it is left out. On the tox queue, as the member count above.
    self.fileTransfer.anyMemberRelayedBlock = ^BOOL (uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;
        __block BOOL relayed = NO;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            NSError *selfError = nil;
            const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfError];

            for (NSDictionary *peer in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
                const uint32_t peerId = [peer[@"peerId"] unsignedIntValue];

                if (selfError == nil && peerId == selfPeerId) {
                    continue;
                }

                if ([tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil] == OCTToxConnectionStatusTCP) {
                    relayed = YES;
                    break;
                }
            }
        }];
        return relayed;
    };
    self.fileTransfer.memberRelayedBlock = ^BOOL (uint32_t groupNumber, uint32_t peerId) {
        __strong typeof(weakSelf) self = weakSelf;
        __block BOOL relayed = NO;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            relayed = [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil] == OCTToxConnectionStatusTCP;
        }];
        return relayed;
    };
    // KHANDAQ (0.2.57): a group file packet to one member alone, for a member that asks for the whole of a file this
    // device sent. On the tox queue, as the packets to the whole group above.
    self.fileTransfer.sendPrivatePacketBlock = ^BOOL (uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
            return NO;
        }

        __block BOOL sent = NO;
        __block NSError *sendError = nil;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            NSError *toxError = nil;
            sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES error:&toxError];
            sendError = toxError;
            // KHANDAQ (PWR-01 step 4b, inbox #87): the data of a file of ours holds toxcore's pace.
            if (sent) {
                [tox holdToxcorePace];
            }
        }];
        if (error) {
            *error = sendError;
        }
        return sent;
    };
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the peer of a source that a row of the
    // history keeping its author's signature asks alone for its file, its author or a member that holds it, 0 while
    // that member is not in the group. On the tox queue, as the packets above.
    self.fileTransfer.peerIdForPublicKeyBlock = ^uint32_t (uint32_t groupNumber, NSString *publicKeyHex) {
        __strong typeof(weakSelf) self = weakSelf;
        __block uint32_t peerId = 0;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            peerId = [tox groupPeerIdForPublicKeyHex:publicKeyHex groupNumber:groupNumber error:nil];
        }];
        return peerId;
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the sender of a member's file that comes is in the group only as
    // a peer toxcore has confirmed, one of the list of its members (tox_group_get_peerlist), as the count of its
    // members and the Android app have them, and so is a source of a row of the history (GRP-28 rule 6). On the tox
    // queue, as the lookup above; the numbers of the list alone, with no name or role read.
    self.fileTransfer.peerConfirmedBlock = ^BOOL (uint32_t groupNumber, uint32_t peerId) {
        __strong typeof(weakSelf) self = weakSelf;
        __block BOOL confirmed = NO;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            confirmed = [[tox groupPeerIdsForGroupNumber:groupNumber error:nil] containsObject:@(peerId)];
        }];
        return confirmed;
    };
    // KHANDAQ (GRP-28, rules 6 and 7): the row of the history the file of a BEGIN is, when it keeps its author's
    // signature, and whether the BEGIN says what that signature covers. On the main thread, where the Realm is.
    self.fileTransfer.sourcedFileBlock = ^OCTNgcSourcedFile *(uint32_t groupNumber, NSString *msgIdHex,
                                                             NSString *fromKeyHex, NSData *begin) {
        __strong typeof(weakSelf) self = weakSelf;
        return [self sourcedGroupFileOfGroupNumber:groupNumber msgIdHex:msgIdHex fromKeyHex:fromKeyHex begin:begin];
    };
    self.fileTransfer.incomingFileNamesInUseBlock = ^NSSet<NSString *> *(uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;

        return self ? [self groupFileNamesInUseForGroupNumber:groupNumber] : [NSSet set];
    };
    // KHANDAQ (0.2.69, group message wakes): a file of ours wakes the away contacts who are members when its first
    // offer goes out, not when it is queued.
    self.fileTransfer.offerSentBlock = ^(uint32_t groupNumber, NSString *msgIdHex, NSString *fileName) {
        dispatch_async(dispatch_get_main_queue(), ^{
            // KHANDAQ (28.11.2026): the reply of a file sent as one follows each start of the file (0x45).
            [weakSelf sendGroupFileReplyForMsgIdHex:msgIdHex groupNumber:groupNumber privatelyTo:nil];
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): its end right after each BEGIN, as its reply goes.
            [weakSelf sendAutoDeleteEndOfOwnGroupFile:msgIdHex groupNumber:groupNumber privatelyTo:nil];
            [weakSelf wakeAwayContactsForGroupFileWithMsgIdHex:msgIdHex fileName:fileName groupNumber:groupNumber];
        });
    };
    // KHANDAQ (28.11.2026): the BEGIN of a file of ours went to one member alone (it asked for the whole file with
    // 0x14): the reply of the file goes to that member too.
    self.fileTransfer.privateOfferSentBlock = ^(uint32_t groupNumber, uint32_t peerId, NSString *msgIdHex) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [weakSelf sendGroupFileReplyForMsgIdHex:msgIdHex groupNumber:groupNumber privatelyTo:@(peerId)];
            [weakSelf sendAutoDeleteEndOfOwnGroupFile:msgIdHex groupNumber:groupNumber privatelyTo:@(peerId)];
        });
    };
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 of a file of ours, made on the
    // queue that sends it, before its offer goes.
    self.fileTransfer.ownFileSignatureBlock = ^NSData *(uint32_t groupNumber, NSString *msgIdHex, NSString *filePath,
                                                       NSData *offer, BOOL (^stop)(void)) {
        __strong typeof(weakSelf) self = weakSelf;
        return [self ownFileSignatureOfOffer:offer groupNumber:groupNumber msgIdHex:msgIdHex filePath:filePath stop:stop];
    };
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the requests to a member that holds a file
    // (02 54), answered with this transfer.
    self.holderServe = [OCTGroupFileHolderServe new];
    self.holderServe.device = self;
}

/**
 * KHANDAQ (0.2.57): the names, in lower case, the messages of the group give their files in its folder, the files
 * gone or not. A file that comes is never given one of them (OCTFileTools createNewGroupFilePathInDirectory:...):
 * a message whose file went (to make room in Khandaq Community, or a transfer that stopped) would show the new file
 * as its own, and the cleanup that went by its name would delete or keep the wrong one. Main thread, as the Realm.
 */
- (NSSet<NSString *> *)groupFileNamesInUseForGroupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    NSString *folder = chat ? [[self groupFilesDirectoryForChat:chat createIfNeeded:NO] lastPathComponent] : nil;

    if (folder.length == 0) {
        return [NSSet set];
    }

    NSPredicate *predicate = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile != nil",
                              chat.uniqueIdentifier];
    NSMutableSet<NSString *> *names = [NSMutableSet new];

    for (OCTMessageAbstract *message in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]) {
        // Stored relative to the container, with a tilde or whole: the last two parts are the folder and the name.
        NSString *stored = message.messageFile.internalFilePath;

        if (stored.length > 0 &&
            [[[stored stringByDeletingLastPathComponent] lastPathComponent] caseInsensitiveCompare:folder] == NSOrderedSame) {
            [names addObject:[[stored lastPathComponent] lowercaseString]];
        }
    }

    return names;
}

/**
 * KHANDAQ (0.2.57, SPEC-network part 1, item 8): the transfer dropped an incoming file that stopped coming. Seen
 * live: a member's app away for 45 s in the middle of a 40 MB file; the group took two minutes to come back, the
 * file was dropped a minute after the return with its partial bytes, and its card said "41.9 MB left" until the
 * next start of the app. It ends now as that start ends it: "The download stopped".
 */
- (void)handleIncomingGroupFileDroppedWithGroupNumber:(uint32_t)groupNumber
                                   senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                             msgIdHex:(NSString *)msgIdHex
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! chat) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if ([realmManager markGroupIncomingFileInterruptedInChat:chat msgIdHash:msgIdHex senderPubkey:senderPublicKeyHex]) {
        OCTLogInfo(@"NGC group file dropped before it was complete, its card ends failed group=%u msgId=%@",
                   groupNumber, msgIdHex);
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): given up, a row of the history asks
        // for its bytes by itself no more in this run (groupFileRowDrawn:, groupFileSourceJoinedGroupNumber:peerId:).
        OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                    senderPubkey:senderPublicKeyHex
                                                                            chat:chat];
        if (row.groupHistorySync && row.uniqueIdentifier) {
            [self.groupFileRowsGivenUp addObject:row.uniqueIdentifier];
        }
    }
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the sender of a member's file that comes is not in the group
 * (`away`): the file waits for them with what came, and its row, still loading, says "Waiting for the connection" with
 * its bar (OCTMessageFilePausedByConnection); or the file waits no more, going on or ended, and the mark goes. A row of
 * ours is never marked.
 */
- (void)handleIncomingGroupFileSenderAwayWithGroupNumber:(uint32_t)groupNumber
                                      senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                                msgIdHex:(NSString *)msgIdHex
                                                    away:(BOOL)away
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTMessageAbstract *row = chat ? [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                       senderPubkey:senderPublicKeyHex
                                                                               chat:chat] : nil;
    OCTMessageFile *file = row.messageFile;

    if (! file || row.isInvalidated || [row isOutgoing]) {
        return;
    }

    const BOOL marked = (file.pausedBy & OCTMessageFilePausedByConnection) != 0;
    if (away == marked || (away && file.fileType != OCTMessageFileTypeLoading)) {
        return;
    }

    [realmManager updateObject:file withBlock:^(OCTMessageFile *theFile) {
        if (away) {
            theFile.pausedBy |= OCTMessageFilePausedByConnection;
        }
        else {
            theFile.pausedBy &= ~OCTMessageFilePausedByConnection;
        }
    }];
    [realmManager updateObject:row withBlock:^(OCTMessageAbstract *abstract) {
        abstract.dateInterval = abstract.dateInterval;
    }];
    OCTLogInfo(@"NGC group file of a member, its row %@ group=%u msgId=%@",
               away ? @"waits for its sender" : @"waits for its sender no more", groupNumber, msgIdHex);
}

- (void)setupLiveAudioIfNeeded
{
    if (self.liveAudio) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.liveAudio = [[OCTNgcGroupLiveAudio alloc]
        initWithSendPacketBlock:^BOOL(uint32_t groupNumber, NSData *packet, BOOL lossless, NSError **error) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }

            return [[self.dataSource managerGetTox] groupSendCustomPacket:packet
                                                            groupNumber:groupNumber
                                                               lossless:lossless
                                                                  error:error];
        }];
}

- (void)setupLiveVideoIfNeeded
{
    if (self.liveVideo) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.liveVideo = [[OCTNgcGroupLiveVideo alloc]
        initWithSendPacketBlock:^BOOL(uint32_t groupNumber, NSData *packet, BOOL lossless, NSError **error) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }

            return [[self.dataSource managerGetTox] groupSendCustomPacket:packet
                                                            groupNumber:groupNumber
                                                               lossless:lossless
                                                                  error:error];
        }];

    [self.liveVideo setIncomingVideoActivityBlock:^(uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupLiveVideoActivityNotification
                                                                        object:self
                                                                      userInfo:@{kOCTGroupLiveVideoActivityGroupNumberKey: @(groupNumber)}];
    }];
}

- (void)setupHskAnnounceIfNeeded
{
    if (self.hskAnnounce) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.hskAnnounce = [[OCTNgcHskAnnounce alloc]
        initWithSendBroadcastBlock:^BOOL(uint32_t groupNumber, NSData *packet) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }
            return [[self.dataSource managerGetTox] groupSendCustomPacket:packet
                                                              groupNumber:groupNumber
                                                                 lossless:YES
                                                                    error:nil];
        }
        selfGroupPubBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:groupNumber
                                                                                  error:nil];
        }
        peerGroupPubBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                 peerId:peerId
                                                                                  error:nil];
        }
        groupIdBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:nil];
        }
        selfToxPubBlock:^NSString *{
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            // The profile identity, used ONLY to decide whose stored key this is (a changed Tox
            // identity must re-mint). What a signature binds to is the per-group key above.
            return [OCTNgcHskStore toxPubFromToxId:[[self.dataSource managerGetTox] userAddress]];
        }
        peerConnectedBlock:^BOOL(uint32_t groupNumber, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return NO;
            }
            OCTToxConnectionStatus status =
                [[self.dataSource managerGetTox] groupPeerConnectionStatusForGroupNumber:groupNumber
                                                                                  peerId:peerId
                                                                                   error:nil];
            return status != OCTToxConnectionStatusNone;
        }
        getValueBlock:^NSString *(NSString *key) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetRealmManager] ngcValueForKey:key];
        }
        setValueBlock:^BOOL(NSString *key, NSString *value) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return NO;
            }
            return [[self.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
        }];
}

- (void)setupSignedHistoryIfNeeded
{
    if (self.signedHistory) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.signedHistory = [[OCTNgcSignedHistory alloc]
        initWithSendPrivateBlock:^BOOL(uint32_t groupNumber, uint32_t peerId, NSData *packet) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }
            // Unicast, like the unsigned history it travels beside: a broadcast would hand every
            // member a copy of a row only the requesting peer asked for.
            return [[self.dataSource managerGetTox] groupSendCustomPrivatePacket:packet
                                                                     groupNumber:groupNumber
                                                                          peerId:peerId
                                                                        lossless:YES
                                                                           error:nil];
        }
        groupIdBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:nil];
        }
        selfGroupPubBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:groupNumber
                                                                                  error:nil];
        }
        selfToxPubBlock:^NSString *{
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            // Same role as in the announcer: it decides only WHOSE stored key this is, so a changed
            // profile re-mints instead of signing with a stranger's key. What the signature binds to
            // is the per-group key above.
            return [OCTNgcHskStore toxPubFromToxId:[[self.dataSource managerGetTox] userAddress]];
        }
        getValueBlock:^NSString *(NSString *key) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return nil;
            }
            return [[self.dataSource managerGetRealmManager] ngcValueForKey:key];
        }
        setValueBlock:^BOOL(NSString *key, NSString *value) {
            __strong typeof(weakSelf) self = weakSelf;
            if (! self) {
                return NO;
            }
            return [[self.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
        }];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): a verdict stored names the author of the row of the history
    // it proves: an event in it is read again.
    self.signedHistory.verdictStoredBlock = ^(NSString *groupId, NSData *messageId, NSString *authorPubHex, NSString *text) {
        [weakSelf takeForumTopicEventOfVerdictInGroupId:groupId
                                              messageId:messageId
                                           authorKeyHex:authorPubHex
                                                   text:text];
    };
}

#pragma mark - KHANDAQ (inbox #137): the history for new members

/**
 * The store, the new member's side and the server of the history for new members (docs/DESIGN-history-new-members.md),
 * over what toxcore and the profile hold. Made once, on the main thread.
 */
- (void)setupNewMemberHistoryIfNeeded
{
    if (self.memberHistoryStore) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    OCTNewMemberHistoryStore *store = [[OCTNewMemberHistoryStore alloc] initWithGetBlock:^NSString *(NSString *key) {
        return [[weakSelf.dataSource managerGetRealmManager] ngcValueForKey:key];
    } setBlock:^BOOL(NSString *key, NSString *value) {
        return [[weakSelf.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
    } removeBlock:^(NSString *key) {
        [[weakSelf.dataSource managerGetRealmManager] removeNgcValueForKey:key];
    } prefixBlock:^NSDictionary<NSString *, NSString *> *(NSString *prefix) {
        return [[weakSelf.dataSource managerGetRealmManager] ngcValuesWithKeyPrefix:prefix] ?: @{};
    }];

    NSString *(^chatIdForGroupNumber)(uint32_t) = ^NSString *(uint32_t groupNumber) {
        return [[[weakSelf.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:nil] uppercaseString];
    };
    NSString *(^peerKey)(uint32_t, uint32_t) = ^NSString *(uint32_t groupNumber, uint32_t peerId) {
        return [[[weakSelf.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];
    };
    BOOL (^selfIsObserver)(uint32_t) = ^BOOL(uint32_t groupNumber) {
        return [[weakSelf.dataSource managerGetTox] groupSelfRoleForGroupNumber:groupNumber error:nil] == OCTToxGroupRoleObserver;
    };

    OCTNewMemberHistoryClient *client = [[OCTNewMemberHistoryClient alloc] initWithStore:store];
    client.chatIdForGroupNumberBlock = chatIdForGroupNumber;
    client.peerKeyBlock = peerKey;
    client.selfIsObserverBlock = selfIsObserver;
    client.groupNumberForChatIdBlock = ^int64_t(NSString *chatIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];
        }];
        return groupNumber == kOCTToxGroupNumberFailure ? -1 : (int64_t)groupNumber;
    };
    client.peersBlock = ^NSArray<OCTNewMemberHistoryPeer *> *(uint32_t groupNumber) {
        return [weakSelf memberHistoryPeersOfGroupNumber:groupNumber];
    };
    client.sendBlock = ^BOOL(uint32_t groupNumber, NSString *key, NSData *packet) {
        NSString *chatIdHex = chatIdForGroupNumber(groupNumber);
        return chatIdHex.length == 64 && [weakSelf sendMemberHistoryPacket:packet toPeerKey:key chatIdHex:chatIdHex];
    };
    client.storeFileBlock = ^OCTMessageAbstract *(uint32_t groupNumber, uint32_t peerId, OCTNewMemberHistoryFileRow *row, NSData *bytes) {
        __strong typeof(weakSelf) self = weakSelf;
        [self setupHistSyncIfNeeded];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a preview right after the record of its
        // file gives the row of that record its picture.
        return [self.histSync storeNewMemberFileWithGroupNumber:groupNumber
                                                         peerId:peerId
                                                senderPubkeyHex:row.author
                                                      timestamp:row.ts
                                                       peerName:row.name
                                                       fileName:row.filename
                                                   msgIdHashHex:[OCTNewMemberHistory upperHexOfData:row.msgId]
                                                       fileData:bytes
                                                        preview:[row isKindOfClass:[OCTNewMemberHistoryPreview class]]];
    };
    client.rowReadBlock = ^(OCTMessageAbstract *message, OCTChat *chat) {
        [weakSelf markNewMemberHistoryRowRead:message inChat:chat];
    };

    OCTNewMemberHistoryServer *server = [[OCTNewMemberHistoryServer alloc] initWithStore:store];
    server.chatIdForGroupNumberBlock = chatIdForGroupNumber;
    server.peerKeyBlock = peerKey;
    server.selfIsObserverBlock = selfIsObserver;
    server.batteryBlock = ^OCTNewMemberHistoryBattery *{
        return [OCTSubmanagerGroupsImpl memberHistoryBattery];
    };
    server.rowsBlock = ^NSArray<OCTNewMemberHistoryRow *> *(uint32_t groupNumber, uint64_t since) {
        return [weakSelf memberHistoryRowsOfGroupNumber:groupNumber since:since];
    };
    server.oldestFirstHandBlock = ^uint64_t(uint32_t groupNumber) {
        return (uint64_t)[[weakSelf.dataSource managerGetRealmManager] oldestFirstHandGroupMessageDateForGroupNumber:groupNumber];
    };
    server.prepareBlock = ^(uint32_t groupNumber) {
        // Outside the queue of the realm: the signed twin of a text of ours is minted inside it (as for 01 01).
        [weakSelf.signedHistory prepareKeyForGroupNumber:groupNumber];
        // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 3): and the authors' signatures kept in the
        // last second are written, so that the serve sends them with their rows.
        [weakSelf writeKeptLiveSignatures];
    };
    server.recordsBlock = ^OCTGroupFileRecordPlan *(uint32_t groupNumber, NSString *asker, NSArray<OCTGroupFileRecordFile *> *files) {
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): after prepareBlock, which prepared our key.
        return [weakSelf recordPlanOfFiles:files groupNumber:groupNumber askerKeyHex:asker session:YES];
    };
    server.packetsBlock = ^NSArray<NSData *> *(uint32_t groupNumber, OCTNewMemberHistoryServeItem *item) {
        __strong typeof(weakSelf) self = weakSelf;
        OCTNgcGroupHistSync *histSync = self.histSync;
        if (! histSync) {
            return @[];
        }
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        // KHANDAQ (23.12.2026): what the block below needs of the realm manager is read here, before it, as for 01 01. The
        // block runs on the manager's own queue, and a call of the manager there is a dispatch_sync onto the queue this
        // thread already holds: the app ended at the serve of a row to a new member. The chat is the one the rows of the
        // serve were chosen from (rowsBlock).
        OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
        OCTChat *servedChat = [realmManager chatWithGroupNumber:groupNumber];
        return [realmManager groupHistoryPacketsForMessageWithUniqueIdentifier:item.messageId
                                                            packetsFromMessage:^NSArray<NSData *> *(OCTMessageAbstract *message) {
            NSData *signedTwin = nil;
            NSData *packet = [histSync buildSyncPacketForMessage:message groupNumber:groupNumber signedTwin:&signedTwin];
            if (! packet) {
                return @[];
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1): a row past its end, or 60 s from it, is not served; one with an
            // end goes right after its 02 68.
            if (! [OCTAutoDelete servesExpires:message.autoDeleteExpires nowMs:[autoDelete nowMs]]) {
                return @[];
            }
            // The end of a row of that chat only; no call of the manager in here (above).
            NSData *end = [servedChat.uniqueIdentifier isEqualToString:message.chatUniqueIdentifier]
                ? [autoDelete groupEndPacketOfMessage:message inChat:servedChat]
                : nil;
            NSMutableArray<NSData *> *sent = [NSMutableArray new];
            if (end) {
                [sent addObject:end];
            }
            // The signed copy first, as the serve of 01 01 sends it.
            if (signedTwin) {
                [sent addObject:signedTwin];
            }
            [sent addObject:packet];
            return sent;
        }];
    };
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): asked again as each row and each record goes, by the entries
    // held then: one taken during a serve stops what follows of its member.
    server.servesItemBlock = ^BOOL (uint32_t groupNumber, OCTNewMemberHistoryServeItem *item) {
        return [weakSelf moderationServesItem:item groupNumber:groupNumber];
    };
    server.servedRecordsBlock = ^NSArray<OCTGroupFileRecordFile *> *(uint32_t groupNumber, NSArray<OCTGroupFileRecordFile *> *files) {
        return [weakSelf moderationServedRecordFiles:files groupNumber:groupNumber] ?: files;
    };
    server.sendBlock = ^BOOL(NSString *chatIdHex, NSString *key, NSData *packet) {
        return [weakSelf sendMemberHistoryPacket:packet toPeerKey:key chatIdHex:chatIdHex];
    };
    server.presentBlock = ^BOOL(NSString *chatIdHex, NSString *key) {
        return [weakSelf memberHistoryConnectionOfPeerKey:key chatIdHex:chatIdHex] != OCTToxConnectionStatusNone;
    };
    server.relayedBlock = ^BOOL(NSString *chatIdHex, NSString *key) {
        return [weakSelf memberHistoryConnectionOfPeerKey:key chatIdHex:chatIdHex] == OCTToxConnectionStatusTCP;
    };

    self.memberHistoryStore = store;
    self.memberHistoryClient = client;
    self.memberHistoryServer = server;
}

/// A packet `02 60` to `02 66` from a member, privately.
- (void)handleNewMemberHistoryPacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    [self setupHistSyncIfNeeded];
    const uint8_t packetId = ((const uint8_t *)data.bytes)[7];

    if (packetId == kOCTNewMemberHistoryPacketRequest) {
        [self.memberHistoryServer handleRequest:data groupNumber:groupNumber peerId:peerId];
    }
    else if (packetId == kOCTNewMemberHistoryPacketSetting) {
        [self handleNewMemberHistorySettingPacket:data groupNumber:groupNumber peerId:peerId];
    }
    else {
        [self.memberHistoryClient handlePacket:data groupNumber:groupNumber peerId:peerId];
    }
}

/// A `02 66`, to the group or to us: taken from the founder alone, never for Khandaq Community (rule 6).
- (void)handleNewMemberHistorySettingPacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    [self setupNewMemberHistoryIfNeeded];
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

    if (chatIdHex.length != 64 || [OCTNewMemberHistory isCommunityChatId:chatIdHex]) {
        return;
    }

    NSError *roleError = nil;
    OCTToxGroupRole role = [tox groupPeerRoleForGroupNumber:groupNumber peerId:peerId error:&roleError];
    OCTNewMemberHistorySetting held = [self.memberHistoryStore heldForChatId:chatIdHex];
    OCTNewMemberHistorySetting after = [OCTNewMemberHistory settingAfterChatId:chatIdHex
                                                                   fromFounder:! roleError && role == OCTToxGroupRoleFounder
                                                                          data:data
                                                                          held:held];
    if (after != held) {
        [self.memberHistoryStore hold:after forChatId:chatIdHex];
        OCTLogInfo(@"new member history: the founder of %@ says %ld", [chatIdHex substringToIndex:8], (long)after);
    }
}

/// A peer joined: the founder who chose on this device tells it, 5 to 11 s later (rule 6), and an attempt may ask.
- (void)memberHistoryPeerJoinedGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    [self setupNewMemberHistoryIfNeeded];
    [self.memberHistoryClient peersChangedInGroupNumber:groupNumber];

    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *chatIdHex = [[tox groupChatIdHexForGroupNumber:groupNumber error:nil] uppercaseString];
    NSString *key = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];

    if (chatIdHex.length != 64 || key.length != 64 || [OCTNewMemberHistory isCommunityChatId:chatIdHex]
        || [tox groupSelfRoleForGroupNumber:groupNumber error:nil] != OCTToxGroupRoleFounder) {
        return;
    }

    OCTNewMemberHistorySetting own = [self.memberHistoryStore ownForChatId:chatIdHex];

    if (own == OCTNewMemberHistorySettingUnknown) {
        return;
    }

    NSData *packet = [OCTNewMemberHistory settingPacketVisible:own == OCTNewMemberHistorySettingVisible];
    NSTimeInterval delay = 5.0 + arc4random_uniform(6001) / 1000.0;
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)),
                   dispatch_get_global_queue(QOS_CLASS_UTILITY, 0), ^{
        [weakSelf sendMemberHistoryPacket:packet toPeerKey:key chatIdHex:chatIdHex];
    });
}

/// This device joined the group (rule 8): a new member when the profile did not hold the group before the join.
- (void)memberHistoryJoinedChatIdHex:(nullable NSString *)chatIdHex newMember:(BOOL)newMember
{
    if (chatIdHex.length != 64) {
        return;
    }
    [self setupNewMemberHistoryIfNeeded];
    [self.memberHistoryClient joinedChatId:chatIdHex newMember:newMember];
}

/// The members of a group as an attempt sees them: their keys, whether toxcore reaches them, whether they observe, and
/// whether a key is one of ours, the ones we had there before included (rule 15). Main thread.
- (NSArray<OCTNewMemberHistoryPeer *> *)memberHistoryPeersOfGroupNumber:(uint32_t)groupNumber
{
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    NSString *selfKey = [[tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil] uppercaseString];
    NSMutableArray<OCTNewMemberHistoryPeer *> *peers = [NSMutableArray array];

    for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
        uint32_t peerId = [entry[@"peerId"] unsignedIntValue];
        NSString *key = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];

        if (key.length != 64) {
            continue;
        }

        BOOL own = [key isEqualToString:selfKey] || (chat && [self isOwnGroupKeyHex:key inChat:chat]);
        BOOL online = [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil] != OCTToxConnectionStatusNone;
        BOOL observer = [entry[@"role"] integerValue] == OCTToxGroupRoleObserver;
        [peers addObject:[[OCTNewMemberHistoryPeer alloc] initWithKey:key observer:observer online:online own:own]];
    }

    return peers;
}

/// The rows of a group from `since` on, as a serve weighs them (rules 9 to 12), each tagged with what the serve needs to
/// send it. On a queue of the server.
- (NSArray<OCTNewMemberHistoryRow *> *)memberHistoryRowsOfGroupNumber:(uint32_t)groupNumber since:(uint64_t)since
{
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (! tox || ! realmManager) {
        return @[];
    }

    NSString *selfKey = [[tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil] uppercaseString];
    NSString *selfName = [self defaultGroupPeerName];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): what the record of a file needs of the realm
    // manager is read here, before the block below runs on its queue.
    OCTNgcGroupHistSync *histSync = self.histSync;
    OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
    OCTChat *servedChat = [realmManager chatWithGroupNumber:groupNumber];
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): read here, as the block below runs on the queue of the realm. A
    // row it keeps out counts for nothing, as one deleted here; the server asks again as each row goes.
    OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of each whole as the session sends it, by its first
    // part, read once for the whole; NSNull for a whole that has none to send.
    NSMutableDictionary<NSString *, id> *wholeMaps = [NSMutableDictionary new];

    return [realmManager groupNewMemberHistoryRowsForGroupNumber:groupNumber
                                                           since:(NSTimeInterval)since
                                                  rowFromMessage:^id (OCTMessageAbstract *message) {
        const BOOL served = OCTGroupModerationServesRow(moderation, message, selfKey);
        OCTNewMemberHistoryServeItem *item = [OCTNewMemberHistoryServeItem new];
        item.messageId = message.uniqueIdentifier ?: @"";
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a member by when it said it was sent.
        item.ts = (uint64_t)MAX(0.0, [message shownDateInterval]);
        BOOL text = message.messageText != nil;
        uint64_t bytes = 0;
        BOOL hasAuthor = NO;
        int64_t preview = -1;

        if (text) {
            OCTMessageText *messageText = message.messageText;
            bytes = [messageText.text dataUsingEncoding:NSUTF8StringEncoding].length;
            // As the builder of 01 02 names the author (OCTNgcGroupHistSync): the key frozen on the row, ours for a row
            // of ours, never a text of ours under a key we had before.
            NSString *kept = message.groupPrivatePeerPubkey;
            NSString *author = kept.length > 0
                ? kept
                : (message.groupSenderPeerId == 0
                   ? (messageText.groupSenderPubkey.length > 0 ? nil : selfKey)
                   : [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:message.groupSenderPeerId error:nil]);
            hasAuthor = author.length == 64 && bytes > 0;
            item.textId = (uint32_t)messageText.messageId;
            item.authorKey = OCTGroupModerationAuthorOfRow(message, selfKey).uppercaseString ?: @"";
            // A part of a whole: the whole's first part and its map, as the rows are read.
            NSString *whole = message.groupWholeFirst;
            if (whole.length > 0) {
                id map = wholeMaps[whole];
                if (map == nil) {
                    map = OCTGroupWholeServedMapOfRow(message, selfKey) ?: [NSNull null];
                    wholeMaps[whole] = map;
                }
                if ([map isKindOfClass:[NSData class]]) {
                    item.wholeFirst = whole;
                    item.wholeMap = map;
                }
            }
        }
        else {
            OCTMessageFile *file = message.messageFile;
            BOOL ready = file.fileType == OCTMessageFileTypeReady && file.groupMsgIdHashHex.length == 64;
            bytes = file.fileSize;
            // As the builder of 01 03 names it: the key frozen at receipt, ours for a row of ours.
            NSString *author = file.groupSenderPubkey.length > 0
                ? file.groupSenderPubkey
                : (message.groupSenderPeerId == 0
                   ? selfKey
                   : [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:message.groupSenderPeerId error:nil]);
            hasAuthor = ready && author.length == 64;
            item.authorKey = author.uppercaseString ?: @"";
            item.authorName = file.groupPeerName.length > 0
                ? file.groupPeerName
                : (message.groupSenderPeerId == 0 && file.groupSenderPubkey.length == 0 ? selfName : @"peer");
            // KHANDAQ (task 18, I8): read from the transfer's plain copy in the second space.
            item.filePath = [OCTSpaceFiles transferPathForPath:[file filePath]];
            item.fileName = file.fileName;
            item.fileSize = file.fileSize;
            item.msgIdHex = file.groupMsgIdHashHex.uppercaseString;
            if ([OCTNewMemberHistory isPhoto:file.fileName] && file.fileSize > kOCTNewMemberHistoryWholeFileMax) {
                // Counted at its most: the preview is made when its turn comes.
                preview = (int64_t)kOCTNewMemberHistoryPreviewMax;
            }
            item.recordFile = served ? [self recordFileOfMessage:message
                                                     groupNumber:groupNumber
                                                         selfKey:selfKey
                                                        histSync:histSync
                                                      autoDelete:autoDelete
                                                      servedChat:servedChat]
                                     : nil;
        }

        return [[OCTNewMemberHistoryRow alloc] initWithTs:item.ts
                                                     text:text
                                                    bytes:bytes
                                                 filename:item.fileName
                                                  preview:preview
                                                firstHand:! message.groupHistorySync
                                               privateRow:message.groupPrivateMessage
                                                  deleted:! served
                                                  pending:message.groupPendingSend
                                                hasAuthor:hasAuthor
                                                      tag:item];
    }];
}

/// A private lossless packet to the member of that key in that group, one try, on the queue of toxcore.
- (BOOL)sendMemberHistoryPacket:(NSData *)packet toPeerKey:(NSString *)peerKey chatIdHex:(NSString *)chatIdHex
{
    __block BOOL sent = NO;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        NSError *error = nil;
        uint32_t peerId = [tox groupPeerIdForPublicKeyHex:peerKey groupNumber:groupNumber error:&error];

        if (error) {
            return;
        }

        sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES error:nil];
    }];

    return sent;
}

/// How toxcore reaches the member of that key in that group; None when it is not there.
- (OCTToxConnectionStatus)memberHistoryConnectionOfPeerKey:(NSString *)peerKey chatIdHex:(NSString *)chatIdHex
{
    __block OCTToxConnectionStatus status = OCTToxConnectionStatusNone;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        NSError *error = nil;
        uint32_t peerId = [tox groupPeerIdForPublicKeyHex:peerKey groupNumber:groupNumber error:&error];

        if (! error) {
            status = [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil];
        }
    }];

    return status;
}

/// The battery when a member is asked (rule 22). Main thread.
+ (OCTNewMemberHistoryBattery *)memberHistoryBattery
{
    OCTNewMemberHistoryBattery *battery = [OCTNewMemberHistoryBattery new];
#if TARGET_OS_IPHONE
    UIDevice *device = [UIDevice currentDevice];

    if (! device.batteryMonitoringEnabled) {
        device.batteryMonitoringEnabled = YES;
    }

    battery.charging = device.batteryState == UIDeviceBatteryStateCharging || device.batteryState == UIDeviceBatteryStateFull;
    battery.percent = device.batteryLevel >= 0 ? (NSInteger)lround(device.batteryLevel * 100.0) : 100;
#endif
    battery.saver = [NSProcessInfo processInfo].isLowPowerModeEnabled;
    return battery;
}

/**
 * A row of a new member's session is read (rule 29): the chat reads up to it, unless a message that came live and is
 * not read yet lies before it, which stays unread.
 */
- (void)markNewMemberHistoryRowRead:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    if (! message || message.isInvalidated || ! chat || chat.isInvalidated) {
        return;
    }

    const NSTimeInterval date = message.dateInterval;

    if (chat.lastReadDateInterval >= date) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *live = [NSPredicate predicateWithFormat:
                         @"chatUniqueIdentifier == %@ AND dateInterval > %@ AND dateInterval <= %@ AND groupHistorySync == NO "
                         @"AND groupSystemMessage == NO AND senderUniqueIdentifier == nil AND groupSenderPeerId != 0",
                         chat.uniqueIdentifier, @(chat.lastReadDateInterval), @(date)];

    if ([realmManager objectsWithClass:[OCTMessageAbstract class] predicate:live].count > 0) {
        return;
    }

    [realmManager updateObject:chat withBlock:^(OCTChat *theChat) {
        theChat.lastReadDateInterval = MAX(theChat.lastReadDateInterval, date);
    }];
}

- (BOOL)isNewMemberHistoryVisibleInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || chat.groupChatIdHex.length != 64) {
        return NO;
    }
    [self setupNewMemberHistoryIfNeeded];
    return [self.memberHistoryStore heldForChatId:chat.groupChatIdHex] == OCTNewMemberHistorySettingVisible;
}

- (BOOL)canChooseNewMemberHistoryInChat:(OCTChat *)chat
{
    return chat && ! chat.isInvalidated && chat.isGroup && chat.groupNumber >= 0 && chat.groupChatIdHex.length == 64
        && ! [OCTNewMemberHistory isCommunityChatId:chat.groupChatIdHex]
        && [self selfRoleInChat:chat] == OCTToxGroupRoleFounder;
}

- (BOOL)setNewMemberHistoryVisible:(BOOL)visible inChat:(OCTChat *)chat error:(NSError **)error
{
    if (! [self canChooseNewMemberHistoryInChat:chat]) {
        if (error) {
            *error = [OCTTox createErrorWithCode:OCTToxErrorGroupSendCustomPacketPermissions
                                     description:@"Cannot change the history for new members"
                                   failureReason:@"Only the founder of the group changes it"];
        }
        return NO;
    }

    [self setupNewMemberHistoryIfNeeded];
    NSData *packet = [OCTNewMemberHistory settingPacketVisible:visible];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block BOOL sent = NO;
    __block NSError *sendError = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        sent = [tox groupSendCustomPacket:packet groupNumber:groupNumber lossless:YES error:&sendError];
    }];

    if (! sent) {
        if (error) {
            *error = sendError ?: [OCTTox createErrorWithCode:OCTToxErrorGroupSendCustomPacketDisconnected
                                                  description:@"Cannot change the history for new members"
                                                failureReason:@"The group did not take the change"];
        }
        return NO;
    }

    // Kept only once toxcore took it, so a founder who chose here tells every member that joins (rule 6).
    [self.memberHistoryStore chooseVisible:visible forChatId:chat.groupChatIdHex];
    return YES;
}

/// Whether the file with this id in this chat is a preview this device got as a new member (rule 31).
- (BOOL)isNewMemberHistoryPreviewInChat:(OCTChat *)chat msgIdHex:(NSString *)msgIdHex
{
    if (! chat || chat.isInvalidated || chat.groupChatIdHex.length != 64 || msgIdHex.length == 0) {
        return NO;
    }
    [self setupNewMemberHistoryIfNeeded];
    return [self.memberHistoryStore isPreviewInChatId:chat.groupChatIdHex msgId:msgIdHex];
}

- (BOOL)isNewMemberHistoryPreview:(OCTMessageAbstract *)message
{
    if (! message || message.isInvalidated || message.messageFile.groupMsgIdHashHex.length == 0) {
        return NO;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                                                    class:[OCTChat class]];

    if (! chat || chat.groupChatIdHex.length != 64) {
        return NO;
    }

    [self setupNewMemberHistoryIfNeeded];
    return [self.memberHistoryStore isPreviewInChatId:chat.groupChatIdHex msgId:message.messageFile.groupMsgIdHashHex];
}

- (void)setupHistSyncIfNeeded
{
    if (self.histSync) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.histSync = [[OCTNgcGroupHistSync alloc]
        initWithSendPrivatePacketBlock:^BOOL(uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self || [self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
                return NO;
            }

            return [[self.dataSource managerGetTox] groupSendCustomPrivatePacket:packet
                                                                   groupNumber:groupNumber
                                                                        peerId:peerId
                                                                      lossless:YES
                                                                         error:error];
        }
        peerPublicKeyBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            return [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                 peerId:peerId
                                                                                  error:nil];
        }
        peerNameForPeerIdBlock:^NSString *(uint32_t groupNumber, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            for (NSDictionary *peer in [[self.dataSource managerGetTox] groupPeersForGroupNumber:groupNumber error:nil]) {
                if ([peer[@"peerId"] unsignedIntValue] == peerId) {
                    return peer[@"name"];
                }
            }

            return nil;
        }
        defaultPeerNameBlock:^NSString * {
            __strong typeof(weakSelf) self = weakSelf;

            return self ? [self defaultGroupPeerName] : @"peer";
        }
        selfPublicKeyBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            return [[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        }
        peerIdForPublicKeyBlock:^uint32_t(uint32_t groupNumber, NSString *publicKeyHex) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return 0;
            }

            return [[self.dataSource managerGetTox] groupPeerIdForPublicKeyHex:publicKeyHex
                                                                 groupNumber:groupNumber
                                                                       error:nil];
        }
        isPublicGroupBlock:^BOOL(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return NO;
            }

            if ([[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber] == nil) {
                return NO;
            }

            // KHANDAQ (11.12.2026): the history sync (01 01 asked, the rows of the last 130 minutes served on a
            // request, on a join and when the group connects) is for PUBLIC groups only, as the desktop serves it
            // (handleGroupHistoryRequest) and Android on a join and on a request: docs/DESIGN-history-new-members.md,
            // rules 5, 14 and 38 (both ways: what comes in such a group is dropped too, OCTNgcGroupHistSync). This said yes for any group with a chat, so a new member of a private group got the
            // recent messages from its iOS members, where the founder is told that new members get no earlier
            // message unless they made the history Visible (that serve is 02 60, not this one). A group whose privacy
            // toxcore cannot tell is not public: OCTTox says public then, with an error (as the answer to 184).
            NSError *privacyError = nil;
            OCTTox *tox = [self.dataSource managerGetTox];
            const OCTToxGroupPrivacyState privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:&privacyError];

            // KHANDAQ (12.12.2026, rule 38): the privacy is read only from a group whose shared state this device has
            // (its name is known). Before that toxcore says public, without an error, which is its own default and no
            // privacy of the group: unreadable, so neither served nor taken. A member who asked right after the
            // handshake, before the state, got our last 130 minutes of a private group.
            return privacyError == nil && privacyState == OCTToxGroupPrivacyStatePublic
                && [OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:groupNumber];
        }
        selfPeerIdBlock:^uint32_t(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return 0;
            }

            return [[self.dataSource managerGetTox] groupSelfPeerIdForGroupNumber:groupNumber error:nil];
        }
        peerIdsBlock:^NSArray<NSNumber *> *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return @[];
            }

            NSMutableArray<NSNumber *> *peerIds = [NSMutableArray new];

            for (NSDictionary *peer in [[self.dataSource managerGetTox] groupPeersForGroupNumber:groupNumber error:nil]) {
                [peerIds addObject:peer[@"peerId"]];
            }

            return peerIds;
        }
        chatForGroupBlock:^OCTChat *(uint32_t groupNumber, BOOL createIfNeeded) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            return [self chatForGroupNumber:groupNumber createIfNeeded:createIfNeeded];
        }
        messagesToSyncBlock:^NSArray<OCTMessageAbstract *> *(OCTChat *chat) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return @[];
            }

            return [[self.dataSource managerGetRealmManager] groupMessagesForHistorySyncInChat:chat];
        }
        messageExistsBlock:^BOOL(OCTChat *chat, uint32_t messageId, uint32_t peerId, NSString *senderPubkeyHex, NSString *peerName, NSString *text, NSTimeInterval dateInterval) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return NO;
            }

            OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

            // KHANDAQ (tester 21.11, 8256/8261): a message deleted here is one we have. The members that still hold
            // it serve it at every join and reconnect, and it came back as "Relayed from history".
            if ([self isDeletedGroupTextInChat:chat
                                     messageId:messageId
                                          text:text
                                     authorKey:senderPubkeyHex
                                    authorName:peerName
                                  dateInterval:dateInterval
                                 windowSeconds:120.0]) {
                OCTLogInfo(@"NGC history copy of a message deleted here skipped msgid=%u", messageId);
                return YES;
            }

            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): so is one the group's moderation keeps out, by the time
            // its author's app wrote for it.
            if ([self moderationKeepsOutHistoryInChat:chat
                                               author:senderPubkeyHex
                                               textId:messageId
                                            fileIdHex:nil
                                         dateInterval:dateInterval]) {
                return YES;
            }

            // KHANDAQ (#48 packet copies): toxcore may hand a record over again later. One of a text kept here under its
            // author and id, live, proved or edited since, is no second row, whatever its words: old words never come
            // back beside an edit, and once the author is proved the other words under that id are dropped.
            if ([self isGroupTextHeldInChat:chat messageId:messageId authorKeyHex:senderPubkeyHex]) {
                OCTLogInfo(@"NGC history copy of a text kept under its author and id skipped msgid=%u", messageId);
                return YES;
            }

            // KHANDAQ (29.11.2026, P0): a private message its author sent us, served to us as group history by a client
            // that serves private rows (iOS before 0.2.40 did, f464d622), is that private message, never a new one of
            // the group: stored public, its Reply and Quote would send its words to everyone. Known by its author's key
            // and its text. Answered here, the copy only goes unstored: no receipt leaves for it.
            if ([realmManager groupPrivateTextMessageExistsInChat:chat authorPubkey:senderPubkeyHex text:text]) {
                OCTLogInfo(@"NGC history copy of a private message skipped msgid=%u", messageId);
                return YES;
            }

            // KHANDAQ (#15): share the live path's content dedup so a message that arrived live (with
            // a different messageId due to the sender's retries) is recognised here and not inserted
            // again by history-sync. Keyed by the stable sender pubkey (#155) so it actually matches
            // the live path's entry even when the volatile peer_id churned or resolved to 0.
            if ([self isRecentDuplicateGroupMessageInChat:chat
                                                senderKey:(senderPubkeyHex.length > 0 ? senderPubkeyHex : [NSString stringWithFormat:@"%u", peerId])
                                                     text:text
                                            windowSeconds:15.0]) {
                return YES;
            }

            // KHANDAQ (#155): persistent, sender-scoped content check (mirrors the live path's #88
            // layer, which history-sync lacked). The live-arrived copy is stored with the ARRIVAL time
            // while the synced copy carries the ORIGINAL send timestamp, so the narrow 3s window below
            // misses it whenever delivery lagged or the link flapped — a reconnect storm then rendered
            // the same message 2-3x. The frozen sender name + wide window catches those without eating
            // an identical short text from a DIFFERENT peer.
            if (peerName.length > 0 &&
                [realmManager groupTextMessageExistsInChat:chat
                                                      text:text
                                                senderName:peerName
                                          nearDateInterval:dateInterval
                                             windowSeconds:120.0]) {
                return YES;
            }

            // KHANDAQ (#42): persistent check — survives an app restart. A re-synced copy carries the
            // ORIGINAL timestamp, so chat + identical text + (near) the same dateInterval recognises it
            // even though its volatile messageId no longer matches the stored one. This is what kills
            // the post-restart duplicate flood (the in-memory map above is empty after a relaunch).
            if ([realmManager groupTextMessageExistsInChat:chat text:text nearDateInterval:dateInterval windowSeconds:3.0]) {
                return YES;
            }

            // KHANDAQ (#114): peer-agnostic dedup. A relayed / re-synced copy carries the SAME messageId
            // but a DIFFERENT (volatile) peerId, so the peerId-scoped variant let it slip through and
            // history-sync inserted a duplicate — surfacing the same message many times under different
            // sender attributions. Match the live path: collapse by (messageId + text) regardless of the
            // relaying peer.
            return [realmManager groupTextMessageExistsInChat:chat
                                                    messageId:messageId
                                                         text:text];
        }
        fileExistsBlock:^BOOL(OCTChat *chat, NSString *msgIdHashHex) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return NO;
            }

            // KHANDAQ (tester 21.11, 8256/8261): so is a file deleted here.
            return [[self.dataSource managerGetRealmManager] groupMessageWithGroupMsgIdHashHex:msgIdHashHex chat:chat] != nil
                || [self isDeletedGroupFileInChat:chat msgIdHashHex:msgIdHashHex];
        }
        insertSyncedMessageBlock:^OCTMessageAbstract *(OCTChat *chat,
                                                         NSString *text,
                                                         OCTToxMessageType type,
                                                         uint32_t peerId,
                                                         NSString *peerName,
                                                         NSString *senderPubkeyHex,
                                                         uint32_t messageId,
                                                         NSTimeInterval dateInterval,
                                                         NSString *relayerPubkeyHex) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

            // KHANDAQ (audit F-6): the peer name inside a history-sync packet is UNAUTHENTICATED — the
            // relaying member types whatever it wants there. Writing it into the shared peer table
            // renamed that peer EVERYWHERE (member list, live messages, "X сменил имя" notices), so one
            // member could impersonate another across the whole UI. The name now stays on this row only
            // (messageText.groupPeerName below); real peer names keep coming from toxcore's own roster.
            // KHANDAQ (names, docs/NAMES.md §9, finding X-4): and the row is frozen under the name the members list
            // gives the author's key; the packet's name, which anyone may write, only for an author it does not list.
            // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice of a member's file whose BEGIN came, in
            // this run or one before, stays hidden when history sync brings it.
            NSInteger (^fate)(OCTChat *, NSString *, NSString *, int64_t, BOOL, BOOL) = self.largeFileNoticeFate;
            if (fate && senderPubkeyHex.length > 0
                && fate(chat, senderPubkeyHex.uppercaseString, text, (int64_t)(dateInterval * 1000), YES, NO)
                       == OCTLargeFileNoticeFateHide) {
                return nil;
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.2): a row of history that came after its end is never stored.
            if (messageId > 0 && [[self autoDeleteBook] refusesGroupMessageInChat:chat
                                                                         authorKey:senderPubkeyHex
                                                                              kind:OCTAutoDeleteKindText
                                                                         anchorHex:[OCTAutoDelete hexOfData:[OCTAutoDelete textAnchorOfGroupMessageId:messageId]]]) {
                return nil;
            }
            // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 5): the row keeps the member who
            // relayed it (relayerPubkeyHex below); its name stays the members list's (finding X-4).
            NSString *rosterName = [self groupRosterPeerNameForChat:chat pubkeyHex:senderPubkeyHex];
            OCTMessageAbstract *stored = [realmManager addGroupSyncedMessageWithText:text
                                                                                type:type
                                                                                chat:chat
                                                                              peerId:peerId
                                                                            peerName:rosterName ?: peerName
                                                                     senderPubkeyHex:senderPubkeyHex
                                                                           messageId:messageId
                                                                        dateInterval:dateInterval
                                                                    relayerPubkeyHex:relayerPubkeyHex];
            // KHANDAQ (task 19 B): a mention of us the group's history brings is unread here as well (§2.2.4).
            [self noteChatBadgeMentionInMessage:stored text:text authorHex:senderPubkeyHex chat:chat];
            [[self autoDeleteBook] judgeGroupMessage:stored inChat:chat authorKey:senderPubkeyHex];
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): an event in it is taken once its row names its
            // author, who is online with the role of a manager.
            [self.forumTopics takeEventOfRow:stored inChat:chat own:NO];
            return stored;
        }
        insertSyncedFileBlock:^OCTMessageAbstract *(OCTChat *chat,
                                                    NSString *fileName,
                                                    NSString *filePath,
                                                    uint64_t fileSize,
                                                    NSString *fileUTI,
                                                    uint32_t peerId,
                                                    NSString *peerName,
                                                    NSString *senderPubkeyHex,
                                                    NSString *msgIdHashHex,
                                                    NSTimeInterval dateInterval,
                                                    NSString *relayerPubkeyHex) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return nil;
            }

            OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

            // KHANDAQ (#15): cross-path file dedup — the same file also arrives via the live BEGIN
            // path (with a different msgIdHashHex from the sender's retries), so the msgIdHashHex
            // check can miss it. Drop the history-sync copy if we already have it (peer + name + size).
            if ([self isRecentDuplicateGroupMessageInChat:chat
                                                 senderKey:[NSString stringWithFormat:@"%u", peerId]
                                                      text:[NSString stringWithFormat:@"file:%@:%llu", fileName ?: @"", fileSize]
                                             windowSeconds:120.0]) {
                return nil;
            }

            // KHANDAQ (#170): the check above compares exact name + volatile peer id inside 120s —
            // a re-served copy after a rejoin has a NEW peer id and a storage-prefixed name, so it
            // slipped through. Collapse by content (size + base name) against what we already show.
            if ([realmManager groupReadyFileDuplicateExistsInChat:chat fileName:fileName fileSize:fileSize]) {
                OCTLogInfo(@"NGC sync-file dup-skip name=%@ size=%llu", fileName, fileSize);
                [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
                return nil;
            }

            // KHANDAQ (tester 21.11, 8256/8261): nor a copy of a file deleted here, by the same content rule.
            if (! chat.isInvalidated
                && [[self groupMessageTombstones] isDeletedFileInStoreKey:[self groupMessageTombstoneKeyForChat:chat]
                                                                 baseName:OCTGroupFileBaseName(fileName)
                                                                 fileSize:fileSize
                                                             dateInterval:dateInterval
                                                                      now:[[NSDate date] timeIntervalSince1970]]) {
                OCTLogInfo(@"NGC sync-file of a deleted file skipped size=%llu", fileSize);
                [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
                return nil;
            }

            return [self addSyncedGroupFileInChat:chat
                                         fileName:fileName
                                         filePath:filePath
                                         fileSize:fileSize
                                          fileUTI:fileUTI
                                           peerId:peerId
                                         peerName:peerName
                                  senderPubkeyHex:senderPubkeyHex
                                     msgIdHashHex:msgIdHashHex
                                     dateInterval:dateInterval
                                 relayerPubkeyHex:relayerPubkeyHex];
        }
        incomingFilesDirectoryBlock:^NSString *(uint32_t groupNumber) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return @"";
            }

            OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];

            return chat ? [self groupFilesDirectoryForChat:chat createIfNeeded:YES] : @"";
        }
        fileUTIBlock:^NSString *(NSString *fileName) {
            __strong typeof(weakSelf) self = weakSelf;

            return self ? [self fileUTIFromFileName:fileName] : @"";
        }
        isBlockedPeerBlock:^BOOL(uint32_t groupNumber, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return NO;
            }

            return [self isBlockedIncomingPeerId:peerId groupNumber:groupNumber];
        }
        deliveryReceiptBlock:^(OCTChat *chat, uint32_t messageId, uint32_t peerId) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            [self recordGroupSyncConfirmationForChat:chat
                                         ackerPeerId:peerId
                                           messageId:messageId
                                         msgIdHashHex:nil
                                          groupNumber:(OCTToxGroupNumber)chat.groupNumber];
        }
        fileSyncConfirmationBlock:^(OCTChat *chat, NSString *msgIdHashHex, uint32_t syncerPeerId) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            [self recordGroupSyncConfirmationForChat:chat
                                         ackerPeerId:syncerPeerId
                                           messageId:0
                                         msgIdHashHex:msgIdHashHex
                                          groupNumber:(OCTToxGroupNumber)chat.groupNumber];
        }];

    // KHANDAQ (external audit #2, finding 1, step 4): hand the sync layer the signer. Both objects are
    // owned here so the signing layer has exactly one on/off point; with the property left nil nothing
    // is signed and 0x02 records stay dropped, i.e. the pre-signing behaviour.
    [self setupSignedHistoryIfNeeded];
    self.histSync.signedHistory = self.signedHistory;

    // KHANDAQ (inbox #137): a new member's open session gives the rows of its server a window of its own (rule 27).
    [self setupNewMemberHistoryIfNeeded];
    self.histSync.sessionWindow = self.memberHistoryClient;

    self.histSync.incomingFileNamesInUseBlock = ^NSSet<NSString *> *(uint32_t groupNumber) {
        __strong typeof(weakSelf) self = weakSelf;

        return self ? [self groupFileNamesInUseForGroupNumber:groupNumber] : [NSSet set];
    };

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the records of members' files (02 53), and the
    // row of one that the file of a 01 03, or the preview of a new member's session, fills.
    self.histSync.takeFileRecordBlock = ^OCTNgcGroupHistSyncRecord (uint32_t groupNumber,
                                                                     uint32_t serverPeerId,
                                                                     OCTGroupFileRecordPacket *record,
                                                                     NSString *peerName,
                                                                     BOOL sessionRow,
                                                                     BOOL fits) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return OCTNgcGroupHistSyncRecordDropped;
        }

        return [self takeGroupFileRecord:record
                             groupNumber:groupNumber
                            serverPeerId:serverPeerId
                                peerName:peerName
                              sessionRow:sessionRow
                                    fits:fits];
    };
    self.histSync.recordRowBlock = ^OCTMessageAbstract *(OCTChat *chat,
                                                         uint32_t groupNumber,
                                                         uint32_t serverPeerId,
                                                         NSString *authorPubkeyHex,
                                                         NSString *msgIdHashHex,
                                                         NSData *fileData,
                                                         BOOL preview) {
        return [weakSelf groupFileRecordRowInChat:chat
                                      groupNumber:groupNumber
                                     serverPeerId:serverPeerId
                                        authorKey:authorPubkeyHex
                                        fileIdHex:msgIdHashHex
                                         fileData:fileData
                                          preview:preview];
    };
    self.histSync.fillRecordRowBlock = ^BOOL (OCTMessageAbstract *row,
                                              uint32_t groupNumber,
                                              uint32_t serverPeerId,
                                              NSString *filePath,
                                              NSData *fileData,
                                              BOOL preview) {
        return [weakSelf fillGroupFileRecordRow:row
                                    groupNumber:groupNumber
                                   serverPeerId:serverPeerId
                                       filePath:filePath
                                       fileData:fileData
                                        preview:preview];
    };
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a file of the history the group's moderation keeps out.
    self.histSync.fileKeptOutBlock = ^BOOL (OCTChat *chat, NSString *senderPubkeyHex, NSString *msgIdHashHex, uint64_t timestamp) {
        return [weakSelf moderationKeepsOutHistoryInChat:chat
                                                  author:senderPubkeyHex
                                                  textId:0
                                               fileIdHex:msgIdHashHex
                                            dateInterval:(NSTimeInterval)timestamp];
    };

    // KHANDAQ (inbox #74): our own old texts, which the members hand back under a key we had in the group before.
    self.histSync.ownRelayedTextBlock = ^OCTNgcGroupHistSyncOwnText (uint32_t groupNumber,
                                                                      uint32_t syncerPeerId,
                                                                      NSString *authorPubkeyHex,
                                                                      uint32_t messageId,
                                                                      NSData *textData,
                                                                      NSString *text) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return OCTNgcGroupHistSyncOwnTextNotOurs;
        }

        return [self ownRelayedTextInGroupNumber:groupNumber
                                    syncerPeerId:syncerPeerId
                                 authorPubkeyHex:authorPubkeyHex
                                       messageId:messageId
                                        textData:textData
                                            text:text];
    };

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1, version 2.1): where a row of a serve came from, so that only the member
    // who served it may name it in a relayed end.
    self.histSync.servedRowBlock = ^(OCTChat *chat, uint32_t groupNumber, uint32_t serverPeerId, NSString *authorPubkeyHex,
                                     uint32_t messageId, NSString *fileIdHex) {
        __strong typeof(weakSelf) self = weakSelf;
        OCTAutoDeleteBook *book = [self autoDeleteBook];
        if (! book) {
            return;
        }
        NSString *serverKey = [[[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                             peerId:serverPeerId
                                                                                              error:nil] uppercaseString];
        NSString *anchor = fileIdHex ?: [OCTAutoDelete hexOfData:[OCTAutoDelete textAnchorOfGroupMessageId:messageId]];
        [book noteServedRowInChat:chat
                        authorKey:authorPubkeyHex
                             kind:(fileIdHex ? OCTAutoDeleteKindFile : OCTAutoDeleteKindText)
                        anchorHex:anchor
                        serverKey:serverKey];
    };

    // KHANDAQ (inbox #88, K-01): the author's own relayed copy proves a row as their live copy does (#72).
    self.histSync.authorRelayedTextBlock = ^(OCTChat *chat, uint32_t messageId, NSString *text, NSString *authorPubkeyHex) {
        [weakSelf proveRelayedGroupTextInChat:chat messageId:messageId text:text authorKeyHex:authorPubkeyHex];
    };
    self.histSync.authorRelayedFileBlock = ^(OCTChat *chat, OCTMessageAbstract *message) {
        __strong typeof(weakSelf) self = weakSelf;

        [self setupSignedHistoryIfNeeded];
        [self.signedHistory recordAuthorRelayedFileForGroupId:chat.groupChatIdHex
                                                 msgIdHashHex:message.messageFile.groupMsgIdHashHex
                                                 authorPubHex:message.messageFile.groupSenderPubkey
                                                        rowId:message.uniqueIdentifier];
    };

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): each packet of a serve, by the entries held as
    // it goes, as a new member's session asks of its rows (servesItemBlock).
    self.histSync.servesPacketBlock = ^BOOL (uint32_t groupNumber, OCTNgcHistoryServePacket *packet) {
        return [weakSelf moderationServesPacket:packet groupNumber:groupNumber];
    };

    self.histSync.historySyncPacketsForGroupBlock = ^NSArray<OCTNgcHistoryServePacket *> *(uint32_t groupNumber,
                                                                                         uint32_t peerId) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! self.histSync) {
            return @[];
        }

        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

        // Resolve the signing key BEFORE entering Realm's queue below. The store reads and writes
        // through that same serial queue, and the per-message block runs inside it — looking the key
        // up there is a dispatch_sync onto the queue this thread already owns, which crashes the
        // process and takes the shipped unsigned history path down with it.
        [self.signedHistory prepareKeyForGroupNumber:groupNumber];
        // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 3): the authors' signatures kept in the
        // last second go with the rows they are kept with, so they are written first, outside that queue too.
        [self writeKeptLiveSignatures];
        OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
        OCTChat *servedChat = [realmManager chatWithGroupNumber:groupNumber];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records (02 53) of the files of the
        // 130 minutes, read and planned before the walk, outside the queue of the realm.
        const NSTimeInterval now = [[NSDate date] timeIntervalSince1970];
        __block NSString *askerKey = nil;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            askerKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
        }];
        OCTGroupFileRecordPlan *records = [self recordPlanOfServeOfGroupNumber:groupNumber
                                                                   askerKeyHex:askerKey
                                                                           now:now
                                                                   longCatchUp:@[]
                                                                    autoDelete:autoDelete
                                                                    servedChat:servedChat];

        return [self recentHistoryPacketsOfGroupNumber:groupNumber
                                                   now:now
                                               records:records
                                            autoDelete:autoDelete
                                            servedChat:servedChat
                                                wholes:[NSMutableSet new]];
    };

    // KHANDAQ (docs/NETWORK.md C6 rule 36): the long part of a serve, after the 130 minutes: the texts of the group
    // between since and the 130 minutes that this device can send with their 02 02, written after it first saw the
    // member, newest first, each with its 02 02 right before its 01 02 and its end (02 68) before both. The realm gives
    // the rows its query can choose (OCTRealmManager groupHistoryLongPartForGroupNumber:part:rowFromMessage:), and the
    // long part checks each again, by the packets the serve makes of it. KHANDAQ (GRP-28,
    // DESIGN-ngc-signed-history-sync.md section 12 rule 4): its files go on once its texts are full, each as its signed
    // record alone, in its place after its end. One plan gives the records of the files of both parts of the serve
    // under one cap: the 130 minutes go from here too, when `recent`, and else their files keep their places in the cap
    // and their records do not go again.
    self.histSync.historyLongPartPacketsForGroupBlock = ^NSArray<OCTNgcHistoryServePacket *> *(uint32_t groupNumber,
                                                                                             BOOL recent,
                                                                                             NSString *askerPubHex,
                                                                                             uint64_t since,
                                                                                             NSTimeInterval now) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! self.histSync) {
            return @[];
        }

        OCTNgcGroupHistSync *histSync = self.histSync;
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *servedChat = [realmManager chatWithGroupNumber:groupNumber];
        NSTimeInterval firstSeen = servedChat ? [realmManager groupMemberFirstSeenDateIntervalForChat:servedChat
                                                                                         publicKeyHex:askerPubHex]
                                              : 0;
        OCTNgcHistoryLongPart *part = [[OCTNgcHistoryLongPart alloc] initWithAskerPubHex:askerPubHex
                                                                                   since:since
                                                                                     now:now
                                                                               firstSeen:firstSeen];

        if (! part.readsRows && ! recent) {
            return @[];
        }

        // Outside the queue of the realm, as for the 130 minutes above.
        [self.signedHistory prepareKeyForGroupNumber:groupNumber];
        [self writeKeptLiveSignatures];
        OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
        NSPredicate *notEnding = [OCTAutoDeleteBook servedPredicateAtMs:(int64_t)(now * 1000.0)];
        __block NSString *selfKey = nil;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        }];
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): read here, as for the 130 minutes.
        OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
        // Each row it holds, newest first: the packets of a text, or the file of a record (OCTGroupFileRecordFile).
        NSMutableArray *rows = [NSMutableArray new];
        NSMutableArray<OCTGroupFileRecordFile *> *files = [NSMutableArray new];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): by the place in `rows` of the newest text of a whole the
        // walk took, the first part of that whole and its map as the serve sends it, read on the queue of the realm.
        NSMutableDictionary<NSNumber *, NSString *> *wholeFirsts = [NSMutableDictionary new];
        NSMutableDictionary<NSNumber *, OCTNgcHistoryServePacket *> *wholeMaps = [NSMutableDictionary new];
        NSMutableSet<NSString *> *walkedWholes = [NSMutableSet new];

        [realmManager groupHistoryLongPartForGroupNumber:groupNumber
                                                    part:part
                                          rowFromMessage:^BOOL (OCTMessageAbstract *message) {
            if (! OCTGroupModerationServesRow(moderation, message, selfKey)) {
                return YES;
            }
            if (message.messageFile) {
                OCTGroupFileRecordFile *file = [self recordFileOfMessage:message
                                                             groupNumber:groupNumber
                                                                 selfKey:selfKey
                                                                histSync:histSync
                                                              autoDelete:autoDelete
                                                              servedChat:servedChat];

                if (file && [part takesFileAt:message.dateInterval
                                 authorPubHex:[OCTNgcHskStore hexFromData:file.authorKey]
                                       served:[notEnding evaluateWithObject:message]
                                       edited:message.edited]) {
                    file.longCatchUp = YES;
                    [rows addObject:file];
                    [files addObject:file];
                }

                return YES;
            }

            // The files go on once the texts are full.
            if (part.full) {
                return YES;
            }

            NSData *signedTwin = nil;
            NSData *packet = [histSync buildSyncPacketForMessage:message
                                                     groupNumber:groupNumber
                                                      signedTwin:&signedTwin];
            const BOOL served = packet != nil && ! message.restoredFromBackup && [notEnding evaluateWithObject:message];

            if ([part takesTextAt:message.dateInterval
                     authorPubHex:[OCTNgcHistoryCatchUp authorOfHistoryText:packet]
                           served:served
                           edited:message.edited
                       signedCopy:signedTwin != nil
                            bytes:packet.length + signedTwin.length]) {
                NSData *end = [autoDelete groupEndPacketOfMessage:message inChat:servedChat];
                OCTNgcHistoryServePacket *servedTwin = OCTNgcHistoryServePacketOfRow(signedTwin, message, selfKey);
                OCTNgcHistoryServePacket *servedText = OCTNgcHistoryServePacketOfRow(packet, message, selfKey);

                [rows addObject:end ? @[OCTNgcHistoryServePacketOfRow(end, message, selfKey), servedTwin, servedText]
                                    : @[servedTwin, servedText]];
                NSString *whole = message.groupWholeFirst;
                if (whole.length > 0 && ! [walkedWholes containsObject:whole]) {
                    [walkedWholes addObject:whole];
                    NSData *map = OCTGroupWholeServedMapOfRow(message, selfKey);
                    if (map) {
                        wholeFirsts[@(rows.count - 1)] = whole;
                        wholeMaps[@(rows.count - 1)] = OCTNgcHistoryServePacketOfRow(map, message, selfKey);
                    }
                }
            }

            return YES;
        }];

        // The plan takes the files in the order their rows stand: the long part read them newest first.
        NSArray<OCTGroupFileRecordFile *> *oldestFirst = [[files reverseObjectEnumerator] allObjects];
        OCTGroupFileRecordPlan *records = [self recordPlanOfServeOfGroupNumber:groupNumber
                                                                   askerKeyHex:askerPubHex
                                                                           now:now
                                                                   longCatchUp:oldestFirst
                                                                    autoDelete:autoDelete
                                                                    servedChat:servedChat];
        OCTGroupFileRecordPlan *longRecords = [records takeLongCatchUp];
        NSMutableArray<OCTNgcHistoryServePacket *> *packets = [NSMutableArray new];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the 130 minutes and their long part are one serve, which
        // sends the map of a whole once.
        NSMutableSet<NSString *> *wholes = [NSMutableSet new];

        if (recent) {
            [packets addObjectsFromArray:[self recentHistoryPacketsOfGroupNumber:groupNumber
                                                                             now:now
                                                                         records:records
                                                                      autoDelete:autoDelete
                                                                      servedChat:servedChat
                                                                          wholes:wholes]];
        }

        for (NSUInteger i = 0; i < rows.count; i++) {
            id row = rows[i];
            if ([row isKindOfClass:[OCTGroupFileRecordFile class]]) {
                OCTGroupFileRecordFile *recorded = [longRecords takeFileOfRow:((OCTGroupFileRecordFile *)row).rowId];

                [self appendRecordsOfFiles:recorded ? @[recorded] : @[] toPackets:packets];
            }
            else {
                // The map of a whole right before the newest of its parts the long part sends, all that goes with
                // that part after it, unless the 130 minutes of this serve tried it.
                NSString *whole = wholeFirsts[@(i)];
                if (whole && ! [wholes containsObject:whole]) {
                    [wholes addObject:whole];
                    [packets addObject:wholeMaps[@(i)]];
                }
                [packets addObjectsFromArray:row];
            }
        }

        return packets;
    };

    // KHANDAQ (docs/NETWORK.md C6 rule 35): what the client of the long catch-up reads of the group: its newest row
    // here, and the members online, ours and the ones we had there before left out (memberHistoryPeersOfGroupNumber:).
    self.histSync.newestHistoryRowBlock = ^NSTimeInterval (uint32_t groupNumber) {
        OCTRealmManager *realmManager = [weakSelf.dataSource managerGetRealmManager];

        return [realmManager groupNewestHistoryRowDateIntervalForGroupNumber:groupNumber];
    };
    self.histSync.onlineMemberKeysBlock = ^NSArray<NSString *> *(uint32_t groupNumber) {
        NSMutableArray<NSString *> *keys = [NSMutableArray array];

        for (OCTNewMemberHistoryPeer *peer in [weakSelf memberHistoryPeersOfGroupNumber:groupNumber]) {
            if (peer.online && ! peer.own) {
                [keys addObject:peer.key];
            }
        }

        return keys;
    };

    // KHANDAQ (docs/NETWORK.md rule 74): the long catch-up in a private group. Whether the group's privacy reads as
    // private, from a group whose shared state is here, as isPublicGroupBlock reads a public one.
    self.histSync.isPrivateGroupBlock = ^BOOL (uint32_t groupNumber) {
        return [weakSelf groupPrivacyReadsPrivateOfGroupNumber:groupNumber];
    };
    // Served there: a member this device first saw in the group and does not hold banned.
    self.histSync.servesPrivateCatchUpBlock = ^BOOL (uint32_t groupNumber, NSString *askerPubHex) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return NO;
        }

        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

        if (! chat || chat.isInvalidated) {
            return NO;
        }

        return [realmManager groupMemberFirstSeenDateIntervalForChat:chat publicKeyHex:askerPubHex] > 0
            && ! [self groupModerationBannedMemberWithPublicKey:askerPubHex inChat:chat];
    };
    // What it is served: the long part of C6 rule 36 up to now, each text signed, as the long part above makes it
    // (OCTNgcHistoryLongPart initPrivateWithAskerPubHex:since:now:firstSeen:). KHANDAQ (task 50, MSG-44,
    // docs/LONG-TEXTS.md 7.5): with the map of a whole once, right before the newest of its parts that goes. KHANDAQ
    // (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): its files go among its texts and on once its texts
    // are full, each as its signed record alone, in its place after its end, under a cap of their own.
    self.histSync.historyPrivatePartPacketsForGroupBlock = ^NSArray<OCTNgcHistoryServePacket *> *(uint32_t groupNumber,
                                                                                                NSString *askerPubHex,
                                                                                                uint64_t since,
                                                                                                NSTimeInterval now) {
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! self.histSync) {
            return @[];
        }

        OCTNgcGroupHistSync *histSync = self.histSync;
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTChat *servedChat = [realmManager chatWithGroupNumber:groupNumber];
        NSTimeInterval firstSeen = servedChat ? [realmManager groupMemberFirstSeenDateIntervalForChat:servedChat
                                                                                         publicKeyHex:askerPubHex]
                                              : 0;
        OCTNgcHistoryLongPart *part = [[OCTNgcHistoryLongPart alloc] initPrivateWithAskerPubHex:askerPubHex
                                                                                          since:since
                                                                                            now:now
                                                                                      firstSeen:firstSeen];

        if (! part.readsRows) {
            return @[];
        }

        // Outside the queue of the realm, as for the long part above.
        [self.signedHistory prepareKeyForGroupNumber:groupNumber];
        [self writeKeptLiveSignatures];
        OCTAutoDeleteBook *autoDelete = [self autoDeleteBook];
        NSPredicate *notEnding = [OCTAutoDeleteBook servedPredicateAtMs:(int64_t)(now * 1000.0)];
        __block NSString *selfKey = nil;
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
        }];
        OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
        // Each row it holds, newest first: the packets of a text, or the file of a record (OCTGroupFileRecordFile).
        NSMutableArray *rows = [NSMutableArray new];
        NSMutableArray<OCTGroupFileRecordFile *> *files = [NSMutableArray new];
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the first parts of the wholes the walk took a text of,
        // whose map was tried; read on the queue of the realm.
        NSMutableSet<NSString *> *wholes = [NSMutableSet new];

        [realmManager groupHistoryLongPartForGroupNumber:groupNumber
                                                    part:part
                                          rowFromMessage:^BOOL (OCTMessageAbstract *message) {
            if (! OCTGroupModerationServesRow(moderation, message, selfKey)) {
                return YES;
            }

            // KHANDAQ (GRP-28): a file by the rules of the long part above, the asker's own and a private one left out.
            if (message.messageFile) {
                OCTGroupFileRecordFile *file = [self recordFileOfMessage:message
                                                             groupNumber:groupNumber
                                                                 selfKey:selfKey
                                                                histSync:histSync
                                                              autoDelete:autoDelete
                                                              servedChat:servedChat];

                if (file && [part takesFileAt:message.dateInterval
                                 authorPubHex:[OCTNgcHskStore hexFromData:file.authorKey]
                                       served:[notEnding evaluateWithObject:message]
                                       edited:message.edited]) {
                    file.longCatchUp = YES;
                    [rows addObject:file];
                    [files addObject:file];
                }

                return YES;
            }

            // The files go on once the texts are full.
            if (part.full) {
                return YES;
            }

            NSData *signedTwin = nil;
            NSData *packet = [histSync buildSyncPacketForMessage:message
                                                     groupNumber:groupNumber
                                                      signedTwin:&signedTwin];
            const BOOL served = packet != nil && ! message.restoredFromBackup && [notEnding evaluateWithObject:message];

            if ([part takesTextAt:message.dateInterval
                     authorPubHex:[OCTNgcHistoryCatchUp authorOfHistoryText:packet]
                           served:served
                           edited:message.edited
                       signedCopy:signedTwin != nil
                            bytes:packet.length + signedTwin.length]) {
                NSMutableArray<OCTNgcHistoryServePacket *> *textPackets = [NSMutableArray new];
                NSData *end = [autoDelete groupEndPacketOfMessage:message inChat:servedChat];
                // The map of a whole right before the newest of its parts that goes, the first of them the walk takes,
                // and all that goes with that part after it; a packet of that row, which the moderation asks of again.
                NSString *whole = message.groupWholeFirst;

                if (whole.length > 0 && ! [wholes containsObject:whole]) {
                    [wholes addObject:whole];
                    NSData *map = OCTGroupWholeServedMapOfRow(message, selfKey);

                    if (map) {
                        [textPackets addObject:OCTNgcHistoryServePacketOfRow(map, message, selfKey)];
                    }
                }

                if (end) {
                    [textPackets addObject:OCTNgcHistoryServePacketOfRow(end, message, selfKey)];
                }

                [textPackets addObject:OCTNgcHistoryServePacketOfRow(signedTwin, message, selfKey)];
                [textPackets addObject:OCTNgcHistoryServePacketOfRow(packet, message, selfKey)];
                [rows addObject:textPackets];
            }

            return YES;
        }];

        // KHANDAQ (GRP-28): the records of its files under a cap of their own, the plan made outside the queue of the
        // realm, in the order their rows stand: the walk read them newest first. Only a signed record of each goes.
        NSArray<OCTGroupFileRecordFile *> *oldestFirst = [[files reverseObjectEnumerator] allObjects];
        OCTGroupFileRecordPlan *records = nil;

        if (oldestFirst.count > 0) {
            records = [[self recordPlanOfFiles:oldestFirst
                                   groupNumber:groupNumber
                                   askerKeyHex:askerPubHex
                                       session:NO] takeLongCatchUp];
        }

        NSMutableArray<OCTNgcHistoryServePacket *> *packets = [NSMutableArray new];

        for (id row in rows) {
            if ([row isKindOfClass:[OCTGroupFileRecordFile class]]) {
                OCTGroupFileRecordFile *recorded = [records takeFileOfRow:((OCTGroupFileRecordFile *)row).rowId];

                [self appendRecordsOfFiles:recorded ? @[recorded] : @[] toPackets:packets];
            }
            else {
                [packets addObjectsFromArray:row];
            }
        }

        return packets;
    };
}

- (OCTChat *)chatForGroupNumber:(uint32_t)groupNumber createIfNeeded:(BOOL)createIfNeeded
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    if (chat || ! createIfNeeded) {
        return chat;
    }

    // KHANDAQ (QA live, F11): the chat of a group whose leave is pending is not made again.
    if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
        return nil;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];

    // KHANDAQ (0.2.56): an incoming group file now finishes on main, a moment after its last packet. A group
    // left in that moment has no chat id any more, and a chat made without one asserts in Debug and is a
    // chat of no group in Release; the file has no chat to go to then.
    if (chatIdHex.length == 0) {
        return nil;
    }

    return [realmManager getOrCreateGroupChatWithGroupNumber:groupNumber
                                                   chatIdHex:chatIdHex
                                                   groupName:nil
                                                privacyState:OCTToxGroupPrivacyStatePublic];
}

/**
 * KHANDAQ (inbox #77): the row of a member's file is dated when the file's offer came (offeredAt, see
 * OCTNgcGroupFileTransferIncomingFileBlock), not when it is written. It is written once the transfer's queue has taken
 * the offer in, and a text that came right after the offer was stored in between: the caption Android and the desktop
 * send right after a photo's offer was older than the photo, above it and on its own (Khandaq Community, iPhone 1.4.34),
 * where every app reads a text 0 to 5 s after a photo of the same author as its caption (ChatGroupController.isCaption).
 * A row whose call came with no offer keeps the time it was written.
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): and it says when its first packet says it was sent (sentAt, 0 for
 * none), never later than it came: tssent, which its bubble, the list, Attachments and the head of a reply show
 * (shownDate). It stands where it came: dateInterval and sortTimestamp keep the arrival (main, 15.12.2026).
 */
- (void)dateIncomingGroupFileMessage:(OCTMessageAbstract *)message
                           offeredAt:(NSTimeInterval)offeredAt
                              sentAt:(NSTimeInterval)sentAt
{
    if (! message) {
        return;
    }

    const BOOL offeredEarlier = offeredAt > 0 && offeredAt < message.dateInterval;

    if (! offeredEarlier && sentAt <= 0) {
        return;
    }

    [[self.dataSource managerGetRealmManager] updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        if (offeredEarlier) {
            abstract.dateInterval = offeredAt;
            abstract.sortTimestamp = offeredAt; // KHANDAQ (#H5): group live = arrival
        }
        if (sentAt > 0) {
            abstract.tssent = MIN(sentAt, abstract.dateInterval);
        }
    }];
}

/// KHANDAQ (28.12.2026): whether `row` is the row of a file of a member the person stopped here (Cancel): cancelled
/// with the mark of the stop (OCTMessageFilePausedByUserCancel). One cancelled without it (the app closed on it, or it
/// came to nothing) is not. Main thread, as the Realm.
static BOOL OCTGroupFileRowStoppedHere(OCTMessageAbstract *_Nullable row)
{
    OCTMessageFile *file = (! row || row.isInvalidated) ? nil : row.messageFile;

    return file != nil && file.fileType == OCTMessageFileTypeCanceled
           && (file.pausedBy & OCTMessageFilePausedByUserCancel) != 0;
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether the file `msgIdHex` of the member `senderPublicKeyHex` was
/// deleted here (isDeletedGroupFileInChat:msgIdHashHex:) or its row stopped here (OCTGroupFileRowStoppedHere): a BEGIN
/// of it is answered with a STOP. Main thread, as the Realm.
- (BOOL)isGroupFileStoppedHereWithGroupNumber:(uint32_t)groupNumber
                           senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                     msgIdHex:(NSString *)msgIdHex
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    if (! chat || msgIdHex.length == 0) {
        return NO;
    }
    if ([self isDeletedGroupFileInChat:chat msgIdHashHex:msgIdHex]) {
        return YES;
    }
    return OCTGroupFileRowStoppedHere([realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                        senderPubkey:senderPublicKeyHex
                                                                                chat:chat]);
}

- (void)handleIncomingGroupFileBeginWithGroupNumber:(uint32_t)groupNumber
                                             peerId:(uint32_t)peerId
                                 senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                           fileName:(NSString *)fileName
                                           filePath:(NSString *)filePath
                                           fileSize:(uint64_t)fileSize
                                           msgIdHex:(NSString *)msgIdHex
                                          offeredAt:(NSTimeInterval)offeredAt
                                             sentAt:(NSTimeInterval)sentAt
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];

    if (! chat) {
        return;
    }

    // KHANDAQ (tester 21.11, 8256/8261): a file deleted here gets no row when its sender sends it again.
    if ([self isDeletedGroupFileInChat:chat msgIdHashHex:msgIdHex]) {
        OCTLogInfo(@"NGC group file %@ of group %u: BEGIN of a file deleted here, no row",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString], groupNumber);
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): nor does it come: the transfer forgets it again. The BEGIN
        // was answered with a STOP (incomingStoppedHereBlock). It came to its end before, and its bytes were thrown
        // away.
        [self.fileTransfer stopIncomingFileWithGroupNumber:groupNumber msgIdHex:msgIdHex];
        return;
    }

    // KHANDAQ (0.2.57): the lookup below goes to the default Realm (+objectsWithPredicate:), which in the app is not
    // the manager's Realm and holds nothing, so it never found a finished row. A BEGIN of a file whose message is Ready
    // (a file sent again after a restart, which the transfer no longer remembers; a re-served copy of our own file)
    // added a second, loading row that no completion finished. The test that row is finished is asked of the
    // manager's Realm here; the rest of the lookup stays as it was.
    // KHANDAQ (15.12.2026, MED-18): the lookup below reads the manager's Realm as well now.
    // KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31): a full picture with the id of a preview this device
    // got as a new member takes its place: the preview's row takes the transfer, as a resumed one does.
    const BOOL replacesPreview = [self isNewMemberHistoryPreviewInChat:chat msgIdHex:msgIdHex];

    if (! replacesPreview && [realmManager groupIncomingFileIsReadyInChat:chat msgIdHash:msgIdHex senderPubkey:senderPublicKeyHex]) {
        OCTLogInfo(@"NGC group file %@ of group %u: BEGIN from peer %u, its message is Ready here: no new row",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString],
                   groupNumber, peerId);
        return;
    }

    // KHANDAQ (audit F-5): only the peer a row already names may re-open (resume) it. The in-memory
    // BEGIN dedup stops a second BEGIN only while the assembly lives — after the NACK eviction (see
    // OCTNgcGroupFileTransfer) the row is still 'Loading' with no assembly behind it, and a foreign peer
    // could then re-point it at its own file name/path/sender. The ownership test belongs in the lookup,
    // not after it: the msg-id hash is public AND not unique (a refused COMPLETE files its payload as
    // its own row under the same hash), so firstObject can return a stranger's row. Asking for OUR
    // sender's row means a genuine resume still lands here, while a foreign hash collision simply falls
    // through and gets a row of its own below — no legitimate transfer is dropped. Rows with no frozen
    // key (legacy/unresolved sender) keep matching any sender, as before.
    OCTMessageAbstract *existing = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                      senderPubkey:senderPublicKeyHex
                                                                              chat:chat];

    if (existing) {
        if (existing.messageFile.fileType == OCTMessageFileTypeReady && ! replacesPreview) {
            // A finished row is never re-opened. This is also what absorbs a re-served copy of our OWN
            // file (#170): our row is Ready as soon as the upload succeeded, so the own-outgoing guard
            // below is never reached for it and no duplicate is created.
            return;
        }

        // KHANDAQ (audit, round 7): a foreign BEGIN may NEVER adopt our own outgoing row. Our msgIdHex
        // rides in the clear in our own BEGIN and in every CHUNK we broadcast, and our row is created
        // with peerId 0 and NO frozen author key (only the incoming handlers freeze one) — so it is
        // exactly the row the author-less branch of the lookup above hands out. It stays adoptable for a
        // long time: Loading for the whole upload, Canceled forever if a connected send failed. Adopting
        // it rewrote our file name/path, stamped the ATTACKER's peer id and froze the ATTACKER's key onto
        // it — which then satisfied the 0x42 retract gate (peerId != 0 and the row's key == the
        // requester's) and deleted our own photo on our own device. Same "ours" test as the retract gate:
        // peerId 0 alone is not ours, a history-synced row can carry 0 when its author was unresolvable.
        // Dropping the match here (instead of returning) keeps the foreign BEGIN honest — it falls
        // through and gets a row of its own, attributed to its real sender.
        if (existing.groupSenderPeerId == 0 && ! existing.groupHistorySync) {
            OCTLogWarn(@"NGC group file BEGIN targeting our own outgoing row refused group=%u peer=%u",
                       groupNumber, peerId);
            existing = nil;
        }
    }

    // KHANDAQ (28.12.2026): a file the person stopped here stays stopped (OCTGroupFileRowStoppedHere). A BEGIN that
    // reaches its row after the stop leaves the row as it is, and the transfer forgets the file again. Two did not: the
    // BEGIN of a fetch (Download again) the person stopped again before the main thread ran it made the row come again,
    // loading with nothing behind it; and one of its sender, taken for the file that still came while the stop was on
    // its way to the transfer, opened the file again after the stop, so its chunks brought the file into the row. A row
    // cancelled without the mark (the app closed on it, or it came to nothing) takes a BEGIN as before.
    if (OCTGroupFileRowStoppedHere(existing)) {
        OCTLogInfo(@"NGC group file %@ of group %u: BEGIN from peer %u of a file stopped here: its row stays stopped",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString],
                   groupNumber, peerId);
        [self.fileTransfer stopIncomingFileWithGroupNumber:groupNumber msgIdHex:msgIdHex];
        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor one whose bytes the group's moderation keeps out
    // now: a ban came to hold after the member that sends it was asked of (incomingKeptOutBlock), while its assembly
    // opened and before the main thread ran this. Its row stops as on Cancel; with none, the member that sends it is
    // asked of again, as at its BEGIN, and no row is made.
    const BOOL keptOut = existing ? [self moderationKeepsOutBytesOfGroupFileRow:existing inChat:chat]
                                  : [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber
                                                                                  author:senderPublicKeyHex
                                                                                msgIdHex:msgIdHex];
    if (keptOut) {
        OCTLogInfo(@"NGC group file %@ of group %u: BEGIN from peer %u of a file the moderation keeps out: stopped",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString],
                   groupNumber, peerId);
        [self moderationStopGroupFileOfRow:existing msgIdHex:msgIdHex groupNumber:groupNumber];
        return;
    }

    if (existing) {
        NSString *fileUTI = [self fileUTIFromFileName:fileName];

        if (replacesPreview) {
            NSString *previewPath = [existing.messageFile storedFilePath];
            if (previewPath.length > 0 && ! [previewPath isEqualToString:filePath]) {
                [OCTSpaceFiles removeFileAtPath:previewPath];
            }
            [self.memberHistoryStore markPreview:NO inChatId:chat.groupChatIdHex msgId:msgIdHex];
            OCTLogInfo(@"NGC group file %@ of group %u: the full picture takes the place of its preview",
                       [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString], groupNumber);
        }

        [realmManager updateObject:existing.messageFile withBlock:^(OCTMessageFile *file) {
            file.fileName = fileName;
            file.fileSize = fileSize;
            file.fileUTI = fileUTI;
            [file internalSetFilePath:filePath];
            file.fileType = OCTMessageFileTypeLoading;
            file.groupTransferProgress = 0.0f;
        }];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): its author's own BEGIN names the row of
        // the history nobody named. A fetch opens the transfer with no peer (UINT32_MAX): that BEGIN is no one's, and the
        // one that answers it names the row once its bytes are here (groupFileRow:cameWholeFromKey:inChat:).
        if (peerId != UINT32_MAX) {
            [self nameGroupFileRow:existing byBeginFromKey:senderPublicKeyHex fileName:fileName fileSize:fileSize inChat:chat];
        }
        // KHANDAQ (15.12.2026, MED-18): a fetch (a tap, fetchGroupFileForMessage:) opens the assembly with no peer
        // number, UINT32_MAX, and the row keeps the one of its BEGIN: stored, UINT32_MAX reads -1, and a row of -1 is
        // one of ours (OCTMessageAbstract isOutgoing), so the file of the member stood as ours.
        [realmManager updateObject:existing withBlock:^(OCTMessageAbstract *abstract) {
            if (peerId != UINT32_MAX) {
                abstract.groupSenderPeerId = peerId;
            }
            abstract.dateInterval = abstract.dateInterval;
        }];
        [self freezeGroupFileSenderOnMessage:existing
                                 groupNumber:groupNumber
                                      peerId:peerId
                          senderPublicKeyHex:senderPublicKeyHex
                                        chat:chat];
        [self takeWaitingGroupFileReplyForMessage:existing];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 3): the 02 52 of this BEGIN, if it came first.
        [self takeHeldFileSignatureForRow:existing inChat:chat fromKey:senderPublicKeyHex];
        return;
    }

    // KHANDAQ (#15): dedup re-delivered file BEGINs whose msgIdHex differs (the sender's retries hash
    // a changing messageId), matched by peer + file name + size within a short window — same approach
    // as incoming text. Placed after the msgIdHex match so a legitimate resume (same hash) still
    // updates the existing transfer above.
    if ([self isRecentDuplicateGroupMessageInChat:chat
                                         senderKey:[NSString stringWithFormat:@"%u", peerId]
                                              text:[NSString stringWithFormat:@"file:%@:%llu", fileName ?: @"", fileSize]
                                     windowSeconds:120.0]) {
        return;
    }

    NSString *fileUTI = [self fileUTIFromFileName:fileName];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): its author's key, in the write that places it.
    NSString *authorKey = [self groupFileSenderPubkeyToStore:senderPublicKeyHex
                                                 groupNumber:groupNumber
                                                      peerId:peerId
                                                        chat:chat];

    OCTMessageAbstract *beginMessage = [realmManager addGroupMessageWithFileName:fileName
                                     fileSize:fileSize
                                     filePath:filePath
                                     fileType:OCTMessageFileTypeLoading
                                         chat:chat
                                       peerId:peerId
                                     fileUTI:fileUTI
                          groupMsgIdHashHex:msgIdHex
                       groupTransferProgress:0.0f
                                dateInterval:[[NSDate date] timeIntervalSince1970]
                             senderPubkeyHex:authorKey];
    [self dateIncomingGroupFileMessage:beginMessage offeredAt:offeredAt sentAt:sentAt];
    [self freezeGroupFileSenderOnMessage:beginMessage
                             groupNumber:groupNumber
                                  peerId:peerId
                      senderPublicKeyHex:senderPublicKeyHex
                                    chat:chat];
    [self takeWaitingGroupFileReplyForMessage:beginMessage];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 3): the 02 52 of its BEGIN, which came first.
    [self takeHeldFileSignatureForRow:beginMessage inChat:chat fromKey:senderPublicKeyHex];
    // KHANDAQ (task 31): the end its author sent with its BEGIN, if one waits.
    [[self autoDeleteBook] judgeGroupMessage:beginMessage inChat:chat authorKey:nil];
}

/**
 * KHANDAQ (inbox #106, task 14): whether the BEGIN of a file of a member opens its assembly: one fetched, or coming,
 * does; one stopped here (OCTMessageFilePausedByUserCancel), one waiting for its tap and one here whole do not; any other
 * as the app's rule says (groupFileComesByItself). Main thread, as the Realm.
 */
- (BOOL)takesIncomingGroupFileWithGroupNumber:(uint32_t)groupNumber
                           senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                     fileName:(NSString *)fileName
                                     fileSize:(uint64_t)fileSize
                                     msgIdHex:(NSString *)msgIdHex
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];

    if (! chat) {
        return YES;
    }

    OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                senderPubkey:senderPublicKeyHex
                                                                        chat:chat];

    if (row && ! [row isOutgoing] && row.messageFile) {
        switch (row.messageFile.fileType) {
            case OCTMessageFileTypeLoading:
                return YES;
            case OCTMessageFileTypeWaitingConfirmation:
            case OCTMessageFileTypeReady:
                return NO;
            case OCTMessageFileTypeCanceled:
                if ((row.messageFile.pausedBy & OCTMessageFilePausedByUserCancel) != 0) {
                    return NO;
                }
                break;
            default:
                break;
        }
    }

    // KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 5): a file of a member hidden here, a voice message
    // too, waits for a tap whatever its size and the download setting.
    if ([self isGroupMemberHiddenWithKey:senderPublicKeyHex]) {
        return NO;
    }
    BOOL (^rule)(OCTChat *, NSString *, OCTToxFileSize) = self.groupFileComesByItself;
    return rule ? rule(chat, fileName ?: @"", (OCTToxFileSize)fileSize) : YES;
}

/**
 * KHANDAQ (inbox #106, task 14): the row of a file of a member that waits for a tap, made as for its BEGIN, with its size
 * and no path. One its row shows already (waiting, stopped here, coming or here whole) keeps it as it is.
 */
- (void)handleIncomingGroupFileWaitsWithGroupNumber:(uint32_t)groupNumber
                                             peerId:(uint32_t)peerId
                                 senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                           fileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           msgIdHex:(NSString *)msgIdHex
                                          offeredAt:(NSTimeInterval)offeredAt
                                             sentAt:(NSTimeInterval)sentAt
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];
    OCTMessageAbstract *shown = chat ? [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                          senderPubkey:senderPublicKeyHex
                                                                                  chat:chat] : nil;

    if (! chat || shown) {
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): its author's own BEGIN names the row of
        // the history nobody named, though its bytes wait for a tap.
        [self nameGroupFileRow:shown byBeginFromKey:senderPublicKeyHex fileName:fileName fileSize:fileSize inChat:chat];
        return;
    }

    [self handleIncomingGroupFileBeginWithGroupNumber:groupNumber
                                               peerId:peerId
                                   senderPublicKeyHex:senderPublicKeyHex
                                             fileName:fileName
                                             filePath:@""
                                             fileSize:fileSize
                                             msgIdHex:msgIdHex
                                            offeredAt:offeredAt
                                               sentAt:sentAt];
    OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                senderPubkey:senderPublicKeyHex
                                                                        chat:chat];

    if (! row || [row isOutgoing] || row.messageFile.fileType != OCTMessageFileTypeLoading) {
        return;
    }

    [realmManager updateObject:row.messageFile withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeWaitingConfirmation;
        file.groupTransferProgress = 0.0f;
    }];
}

/** KHANDAQ (inbox #106, task 14): the group of a file of a member, with its id; nil when it is no such file. */
- (nullable OCTChat *)groupOfIncomingFile:(OCTMessageAbstract *)message
{
    OCTMessageFile *file = message.messageFile;

    if (! file || [message isOutgoing] || file.groupMsgIdHashHex.length != 64 || message.chatUniqueIdentifier.length == 0) {
        return nil;
    }

    OCTChat *chat = (OCTChat *)[[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:message.chatUniqueIdentifier
                                                                                                class:[OCTChat class]];
    return (chat && chat.isGroup && chat.groupNumber >= 0) ? chat : nil;
}

- (void)groupFilePaceForChat:(OCTChat *)chat completion:(void (^)(NSUInteger members, BOOL relayed))completion
{
    NSParameterAssert(completion);

    if (! chat || chat.isInvalidated || ! chat.isGroup || chat.groupNumber < 0) {
        dispatch_async(dispatch_get_main_queue(), ^{
            completion(0, NO);
        });
        return;
    }

    [self setupFileTransferIfNeeded];
    const uint32_t groupNumber = (uint32_t)chat.groupNumber;
    NSUInteger (^count)(uint32_t) = self.fileTransfer.memberCountBlock;
    BOOL (^anyRelayed)(uint32_t) = self.fileTransfer.anyMemberRelayedBlock;

    // The blocks wait for the tox queue: never on the main thread.
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        const NSUInteger members = count ? count(groupNumber) : 0;
        const BOOL relayed = anyRelayed ? anyRelayed(groupNumber) : NO;
        dispatch_async(dispatch_get_main_queue(), ^{
            completion(members, relayed);
        });
    });
}

- (BOOL)groupFileWasNotSentAgain:(OCTMessageAbstract *)message
{
    return message.uniqueIdentifier != nil && [self.groupFilesNotSentAgain containsObject:message.uniqueIdentifier];
}

- (void)setLargeFileV2Send:(BOOL)largeFileV2Send
{
    _largeFileV2Send = largeFileV2Send;
    self.fileTransfer.v2SendOn = largeFileV2Send;
}

- (BOOL)fetchGroupFileForMessage:(OCTMessageAbstract *)message error:(NSError **)error
{
    NSParameterAssert(message);

    OCTChat *chat = [self groupOfIncomingFile:message];
    OCTMessageFile *file = message.messageFile;
    BOOL waits = file.fileType == OCTMessageFileTypeWaitingConfirmation || file.fileType == OCTMessageFileTypeCanceled;

    if (! chat || ! waits || file.groupSenderPubkey.length == 0 || file.fileSize < 1) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:0
                                     userInfo:@{NSLocalizedDescriptionKey: @"No file of a member to ask for."}];
        }
        return NO;
    }

    [self setupFileTransferIfNeeded];
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a file whose bytes the group's moderation keeps out
    // is asked of nobody, and no packet goes: its row stops here at once, as on Cancel, and asks again once the entries
    // no longer keep it out. Android asks, and stops the file at its first chunk. A row of the history that keeps its
    // author's signature asks its sources, which the entries keep from asking anyone (below).
    if (! [self isSourcedGroupFileRow:message] && [self moderationKeepsOutBytesOfGroupFileRow:message inChat:chat]) {
        [self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber msgIdHex:file.groupMsgIdHashHex];
        [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *f) {
            f.fileType = OCTMessageFileTypeCanceled;
            f.pausedBy = OCTMessageFilePausedByUserCancel;
            f.groupTransferProgress = 0.0f;
        }];
        return YES;
    }
    // Asked for again: nothing is said of it until it comes to nothing again.
    if (message.uniqueIdentifier) {
        [self.groupFilesNotSentAgain removeObject:message.uniqueIdentifier];
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): nor is it one kept back or given up,
        // until it stops coming again.
        [self.groupFileRowsComingByThemselves removeObjectForKey:message.uniqueIdentifier];
        [self.groupFileRowsGivenUp removeObject:message.uniqueIdentifier];
    }
    // KHANDAQ (task 24): asked for again, it is no longer one the person stopped or the app closed on, nor one kept
    // back (GRP-28).
    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *f) {
        f.fileType = OCTMessageFileTypeLoading;
        f.pausedBy = OCTMessageFilePausedByNone;
        f.groupTransferProgress = 0.0f;
    }];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history that keeps its author's
    // signature asks its sources for its bytes, one at a time, each alone, never the whole group, from the first again;
    // any other row asks the group, as before, a live one that keeps the 02 52 of its author's BEGIN too (rule 3).
    if ([self isSourcedGroupFileRow:message]) {
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): one whose file the group's moderation keeps out asks
        // nobody, and comes to nothing as a file with no source in the group does.
        [self moderationKeepsOutSourcesOfGroupFileRow:message inChat:chat groupNumber:(uint32_t)chat.groupNumber];
        [self.fileTransfer.sources askedAgainInGroupNumber:(uint32_t)chat.groupNumber fileIdHex:file.groupMsgIdHashHex];
        [self.fileTransfer fetchSourcedFileWithGroupNumber:(uint32_t)chat.groupNumber
                                        authorPublicKeyHex:file.groupSenderPubkey
                                                  fileName:file.fileName ?: @""
                                                  fileSize:(uint64_t)file.fileSize
                                                  msgIdHex:file.groupMsgIdHashHex
                                              signedSha256:file.fileSha256];
        return YES;
    }
    [self.fileTransfer fetchIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber
                                     senderPublicKeyHex:file.groupSenderPubkey
                                               fileName:file.fileName ?: @""
                                               fileSize:(uint64_t)file.fileSize
                                               msgIdHex:file.groupMsgIdHashHex];
    return YES;
}

- (BOOL)stopGroupFileForMessage:(OCTMessageAbstract *)message error:(NSError **)error
{
    NSParameterAssert(message);

    OCTChat *chat = [self groupOfIncomingFile:message];
    OCTMessageFile *file = message.messageFile;
    BOOL stops = file.fileType == OCTMessageFileTypeWaitingConfirmation || file.fileType == OCTMessageFileTypeLoading;

    if (! chat || ! stops) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:0
                                     userInfo:@{NSLocalizedDescriptionKey: @"No file of a member to stop."}];
        }
        return NO;
    }

    [self setupFileTransferIfNeeded];
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members that send it are told (STOP).
    [self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber
                                              msgIdHex:file.groupMsgIdHashHex
                                         tellingAuthor:file.groupSenderPubkey
                                              fileSize:(uint64_t)MAX(file.fileSize, (OCTToxFileSize)0)];
    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *f) {
        f.fileType = OCTMessageFileTypeCanceled;
        f.pausedBy = OCTMessageFilePausedByUserCancel;
        f.groupTransferProgress = 0.0f;
    }];
    return YES;
}

- (void)handleIncomingGroupFileProgressWithGroupNumber:(uint32_t)groupNumber
                                              msgIdHex:(NSString *)msgIdHex
                                              progress:(float)progress
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];
    OCTMessageAbstract *message = chat ? [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex chat:chat] : nil;

    // KHANDAQ (15.12.2026, MED-18): the row of a file of a member that comes. A file of ours tells its row how far it
    // went itself (the progress of sendFileAtPath:), and nothing comes for a row that waits, was stopped or is here
    // whole.
    if (! message || [message isOutgoing] || message.messageFile.fileType != OCTMessageFileTypeLoading) {
        return;
    }

    [realmManager updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.groupTransferProgress = progress;
    }];
    [realmManager updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.dateInterval = abstract.dateInterval;
    }];
}

// KHANDAQ (0.2.57): what tells one file on disk from another, whatever the spelling of its path (a symlink in it, the
// container re-rooted); nil when the path names no regular file, or when that cannot be read.
static id OCTGroupRegularFileIdentifier(NSString *path)
{
    if (path.length == 0) {
        return nil;
    }

    NSDictionary<NSURLResourceKey, id> *values =
        [[NSURL fileURLWithPath:path] resourceValuesForKeys:@[NSURLFileResourceIdentifierKey, NSURLIsRegularFileKey]
                                                      error:nil];

    return [values[NSURLIsRegularFileKey] boolValue] ? values[NSURLFileResourceIdentifierKey] : nil;
}

- (void)handleIncomingGroupFileCompleteWithGroupNumber:(uint32_t)groupNumber
                                                peerId:(uint32_t)peerId
                                    senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                              fileName:(NSString *)fileName
                                              filePath:(NSString *)filePath
                                              fileSize:(uint64_t)fileSize
                                              msgIdHex:(NSString *)msgIdHex
                                             offeredAt:(NSTimeInterval)offeredAt
                                                sentAt:(NSTimeInterval)sentAt
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];

    if (! chat) {
        return;
    }

    // KHANDAQ (tester 21.11, 8256/8261): nor when it is complete; the copy put together goes.
    if ([self isDeletedGroupFileInChat:chat msgIdHashHex:msgIdHex]) {
        OCTLogInfo(@"NGC group file %@ of group %u: completed copy of a file deleted here removed",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString], groupNumber);
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return;
    }

    // KHANDAQ (28.12.2026): nor one the person stopped here (OCTGroupFileRowStoppedHere) that the transfer put together
    // before the stop reached it: its last chunk was in, or its one packet, taken for the file a tap asked for while
    // the stop was on its way. The copy put together goes, as for a file deleted here, and the row stays as the stop
    // left it. It was made Ready below.
    OCTMessageAbstract *stored = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                    senderPubkey:senderPublicKeyHex
                                                                            chat:chat];
    if (OCTGroupFileRowStoppedHere(stored)) {
        OCTLogInfo(@"NGC group file %@ of group %u: completed copy of a file stopped here removed",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString],
                   groupNumber);
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor one whose row the group's moderation keeps out
    // now, put together before the ban that came to hold reached it: the copy goes, and the row stops as on Cancel. A
    // file with no row is asked of below, by the member that sends it.
    if (stored && [self moderationKeepsOutBytesOfGroupFileRow:stored inChat:chat]) {
        OCTLogInfo(@"NGC group file %@ of group %u: completed copy of a file the moderation keeps out removed",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString],
                   groupNumber);
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        [self moderationStopGroupFileOfRow:stored msgIdHex:msgIdHex groupNumber:groupNumber];
        return;
    }

    // KHANDAQ (#15): find the loading bubble AND mark it ready atomically on the realm's own queue
    // (the old split lookup-then-update used a stale default realm, so byHash/byContent missed the
    // BEGIN message and a duplicate "ready" copy was created — the stuck grey image + a loaded one).
    // KHANDAQ (audit F-5): the msg-id hash is public inside the group, so the row lookup alone lets any
    // member finish somebody else's transfer with its own payload. Pass the key of the peer this file
    // really came from — the row keeps the sender frozen at BEGIN and refuses a different one.
    NSString *readyFilePath = nil;
    BOOL handled = [realmManager markGroupIncomingFileReadyInChat:chat
                                                        msgIdHash:msgIdHex
                                                           peerId:peerId
                                                     senderPubkey:senderPublicKeyHex
                                                         fileName:fileName
                                                         filePath:filePath
                                                         fileSize:fileSize
                                                    readyFilePath:&readyFilePath];

    if (handled) {
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 3, 5 and 6): these bytes are its row's file
        // now, all of them from the key its transfer is bound to (audit F-5); those of a row of the history that keeps
        // its author's signature from the one source they came from, its author or a member that holds the file.
        if (readyFilePath.length == 0) {
            OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex
                                                                          senderPubkey:senderPublicKeyHex
                                                                                  chat:chat];
            NSString *from = [self isSourcedGroupFileRow:row]
                             ? [self.fileTransfer.sources bytesFromInGroupNumber:groupNumber fileIdHex:msgIdHex]
                             : senderPublicKeyHex;

            [self groupFileRow:row cameWholeFromKey:from inChat:chat];
        }

        // KHANDAQ (0.2.57): the message of this file was Ready already. The transfer remembers the files it put
        // together only while the app runs, so a member that sends one again after a restart has it put together once
        // more, under a name of its own, and that copy stayed on disk with no message. It goes when the message's own
        // file is on disk; when that file went (to make room), the copy is the only one and stays.
        id keptFile = OCTGroupRegularFileIdentifier(readyFilePath);
        id newFile = OCTGroupRegularFileIdentifier(filePath);

        if (keptFile && newFile && ! [keptFile isEqual:newFile]) {
            NSString *shortMsgId = [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString];
            NSError *error = nil;

            if ([[NSFileManager defaultManager] removeItemAtPath:filePath error:&error]) {
                OCTLogInfo(@"NGC group file %@ of group %u came again; its message has it as %@: the copy %@ is removed",
                           shortMsgId, groupNumber, readyFilePath.lastPathComponent, filePath.lastPathComponent);
            }
            else {
                OCTLogWarn(@"NGC group file %@ of group %u came again: cannot remove the copy %@: %@",
                           shortMsgId, groupNumber, filePath.lastPathComponent, error);
            }
        }

        return;
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a file whole that has no row, kept out by an entry
    // taken while it came, keeps nothing: its copy goes.
    if ([self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber author:senderPublicKeyHex msgIdHex:msgIdHex]) {
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return;
    }

    // KHANDAQ (#170): a re-broadcast/re-served copy arrives with a DIFFERENT msg-id hash and a
    // storage-prefixed file name, so the hash dedup above cannot catch it. Collapse by content
    // (same size + same base name in this chat) instead of stacking another identical photo.
    if ([realmManager groupReadyFileDuplicateExistsInChat:chat fileName:fileName fileSize:fileSize]) {
        OCTLogInfo(@"NGC live-file dup-skip group=%u name=%@ size=%llu", groupNumber, fileName, fileSize);
        [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];
        return;
    }

    NSString *fileUTI = [self fileUTIFromFileName:fileName];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): its author's key, in the write that places it.
    NSString *authorKey = [self groupFileSenderPubkeyToStore:senderPublicKeyHex
                                                 groupNumber:groupNumber
                                                      peerId:peerId
                                                        chat:chat];

    OCTMessageAbstract *completeMessage = [realmManager addGroupMessageWithFileName:fileName
                                     fileSize:fileSize
                                     filePath:filePath
                                     fileType:OCTMessageFileTypeReady
                                         chat:chat
                                       peerId:peerId
                                     fileUTI:fileUTI
                          groupMsgIdHashHex:msgIdHex
                       groupTransferProgress:1.0f
                                dateInterval:[[NSDate date] timeIntervalSince1970]
                             senderPubkeyHex:authorKey];
    [self dateIncomingGroupFileMessage:completeMessage offeredAt:offeredAt sentAt:sentAt];
    [self freezeGroupFileSenderOnMessage:completeMessage
                             groupNumber:groupNumber
                                  peerId:peerId
                      senderPublicKeyHex:senderPublicKeyHex
                                    chat:chat];
    [self takeWaitingGroupFileReplyForMessage:completeMessage];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 3): the 02 52 of its 01 11 or BEGIN, which came
    // before its row: kept, and its bytes, all here, read for the signed hash.
    [self takeHeldFileSignatureForRow:completeMessage inChat:chat fromKey:senderPublicKeyHex];
    [[self autoDeleteBook] judgeGroupMessage:completeMessage inChat:chat authorKey:nil];
}

- (void)handleIncomingGroupFileWithGroupNumber:(uint32_t)groupNumber
                                        peerId:(uint32_t)peerId
                            senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                      fileName:(NSString *)fileName
                                      filePath:(NSString *)filePath
                                      fileSize:(uint64_t)fileSize
                                      msgIdHex:(NSString *)msgIdHex
{
    [self handleIncomingGroupFileCompleteWithGroupNumber:groupNumber
                                                  peerId:peerId
                                     senderPublicKeyHex:senderPublicKeyHex
                                                fileName:fileName
                                                filePath:filePath
                                                fileSize:fileSize
                                                msgIdHex:msgIdHex
                                               offeredAt:0
                                                  sentAt:0];
}

- (NSString *)groupFilesDirectoryForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return @"";
    }

    id<OCTFileStorageProtocol> fileStorage = [self.dataSource managerGetFileStorage];

    return [[fileStorage pathForDownloadedFilesDirectory]
        stringByAppendingPathComponent:[NSString stringWithFormat:@"group/%@", [chatIdHex lowercaseString]]];
}

- (NSSet<NSString *> *)incomingGroupFilePathsInProgress
{
    return [self.fileTransfer incomingFilePathsInProgress] ?: [NSSet set];
}

- (NSString *)groupFilesDirectoryForChat:(OCTChat *)chat createIfNeeded:(BOOL)createIfNeeded
{
    NSString *chatIdHex = chat.groupChatIdHex;

    if (chatIdHex.length == 0) {
        chatIdHex = [self chatIdHexForChat:chat error:nil];
    }

    if (chatIdHex.length == 0) {
        return @"";
    }

    NSString *path = [self groupFilesDirectoryForChatIdHex:chatIdHex];

    if (createIfNeeded) {
        NSFileManager *fileManager = [NSFileManager defaultManager];
        BOOL isDirectory = NO;

        if (! [fileManager fileExistsAtPath:path isDirectory:&isDirectory] || ! isDirectory) {
            [fileManager createDirectoryAtPath:path withIntermediateDirectories:YES attributes:nil error:nil];
        }
    }

    return path;
}

- (NSString *)groupUploadsDirectory
{
    id<OCTFileStorageProtocol> fileStorage = [self.dataSource managerGetFileStorage];
    NSString *path = [[fileStorage pathForUploadedFilesDirectory] stringByAppendingPathComponent:@"group"];
    NSFileManager *fileManager = [NSFileManager defaultManager];
    BOOL isDirectory = NO;

    if (! [fileManager fileExistsAtPath:path isDirectory:&isDirectory] || ! isDirectory) {
        [fileManager createDirectoryAtPath:path withIntermediateDirectories:YES attributes:nil error:nil];
    }

    return path;
}

- (NSString *)fileUTIFromFileName:(NSString *)fileName
{
    // KHANDAQ (names, docs/NAMES.md §8): the type of the name as it is shown, not of what a bidi control hides.
    NSString *extension = [[OCTFileTools displaySafeFileName:fileName] pathExtension];

    if (extension.length == 0) {
        return nil;
    }

#if TARGET_OS_IPHONE
    return (__bridge_transfer NSString *)UTTypeCreatePreferredIdentifierForTag(
        kUTTagClassFilenameExtension,
        (__bridge CFStringRef)extension,
        NULL);
#else
    return extension;
#endif
}

/// KHANDAQ (parity GRP-05): the chat id the refusals of the chat's group are kept under; nil without one.
- (NSString *)joinRefusalChatIdHexForChat:(OCTChat *)chat
{
    return [self normalizedGroupChatIdHexString:chat.groupChatIdHex].lowercaseString;
}

- (void)cancelGroupJoinRetryForChat:(OCTChat *)chat
{
    // KHANDAQ (parity GRP-05): a group we leave is not asked again, and a later join of it starts afresh.
    [self.groupJoinRefusals forgetChatIdHex:[self joinRefusalChatIdHexForChat:chat]];
    // KHANDAQ (GRP-10): nor is anything of its invitation kept.
    [self forgetPasswordJoinForChatIdHex:[self joinRefusalChatIdHexForChat:chat]];
}

- (void)notifyGroupJoinDidFail:(OCTToxGroupJoinFail)failType forChat:(OCTChat *)chat
{
    id<OCTSubmanagerGroupsDelegate> delegate = self.delegate;

    if ([delegate respondsToSelector:@selector(submanagerGroups:groupJoinDidFail:forChat:)]) {
        [delegate submanagerGroups:self groupJoinDidFail:failType forChat:chat];
    }
}

+ (OCTGroupRefusal)groupRefusalForJoinFail:(OCTToxGroupJoinFail)failType
{
    switch (failType) {
        case OCTToxGroupJoinFailPeerLimit:
            return OCTGroupRefusalPeerLimit;
        case OCTToxGroupJoinFailInvalidPassword:
            return OCTGroupRefusalInvalidPassword;
        case OCTToxGroupJoinFailUnknown:
            return OCTGroupRefusalUnknown;
    }

    return OCTGroupRefusalUnknown;
}

/// The clock of the refusals: monotonic, in milliseconds, the one dispatch_after waits on.
- (int64_t)joinRefusalNowMs
{
    return (int64_t)([NSProcessInfo processInfo].systemUptime * 1000.0);
}

/// KHANDAQ (parity GRP-05): whether the group is not reconnected by itself now: its members refused us, and it is asked
/// again in its time (-retryRefusedGroups). On the tox queue.
- (BOOL)isGroupHeldByRefusalWithGroupNumber:(OCTToxGroupNumber)groupNumber onTox:(OCTTox *)tox
{
    NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
    return chatIdHex.length > 0 && [self.groupJoinRefusals holdsChatIdHex:chatIdHex];
}

/// The next try of a refused group, on the main queue; a later schedule replaces this one. The maintenance of every
/// 90 s tries what is due as well, so a try that finds our own node offline or the groups paused is not lost.
- (void)scheduleRefusedGroupsRetry
{
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self scheduleRefusedGroupsRetry];
        });
        return;
    }

    const int64_t nextMs = [self.groupJoinRefusals nextDueMs];

    if (nextMs < 0) {
        return;
    }

    const NSUInteger generation = ++self.refusedGroupsRetryGeneration;
    const int64_t waitMs = MAX(0, nextMs - [self joinRefusalNowMs]) + 100;
    __weak typeof(self) weakSelf = self;

    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, waitMs * (int64_t)NSEC_PER_MSEC), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || generation != self.refusedGroupsRetryGeneration) {
            return;
        }

        if (self.groupBackgroundWorkPaused || ! [self.dataSource managerIsToxConnected]) {
            return;
        }

        [self retryRefusedGroups];
    });
}

- (void)retryRefusedGroups
{
    [self retryRefusedGroupsAtMs:[self joinRefusalNowMs]];
}

/// KHANDAQ (parity GRP-05): the refused groups whose time came are asked again; one toxcore no longer has is forgotten.
- (void)retryRefusedGroupsAtMs:(int64_t)nowMs
{
    NSArray<NSString *> *due = [self.groupJoinRefusals takeDueAtMs:nowMs];

    for (NSString *chatIdHex in due) {
        __block BOOL gone = NO;

        [self performSyncOnToxQueue:^(OCTTox *tox) {
            OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

            if (groupNumber == kOCTToxGroupNumberFailure) {
                gone = YES;
                return;
            }

            OCTLogInfo(@"NGC group that refused us is asked again group=%u", groupNumber);
            [tox groupReconnectWithGroupNumber:groupNumber error:nil];
        }];

        if (gone) {
            [self.groupJoinRefusals forgetChatIdHex:chatIdHex];
        }
    }

    if (due.count > 0) {
        [self scheduleRefusedGroupsRetry];
    }
}

- (void)scheduleHistSyncBroadcastForGroupNumber:(OCTToxGroupNumber)groupNumber
{
    if (groupNumber == kOCTToxGroupNumberFailure) {
        return;
    }

    [self setupHistSyncIfNeeded];
    [self.histSync scheduleBroadcastHistoryToAllPeersWithGroupNumber:groupNumber];
}

#pragma mark - Friend-assisted join + pending send queue

- (BOOL)shouldQueueGroupMessageForError:(NSError *)error
{
    if (! error) {
        return YES;
    }

    return error.code == OCTToxErrorGroupSendMessageDisconnected ||
           error.code == OCTToxErrorGroupSendMessageGroupNotFound ||
           error.code == OCTToxErrorGroupSendMessageFailSend;
}

/**
 * KHANDAQ (group connection): whether a message sent to the group now reaches anybody. See
 * OCTGroupIsReadyToSend. Every decision to send or to keep a message for later asks this.
 * -isGroupConnectedForChat: also counts a group with nobody else in it, connected or still
 * connecting, which is right for what the screen shows but not for sending.
 */
- (BOOL)isGroupReadyToSendForChat:(OCTChat *)chat
{
    if (chat.groupNumber < 0) {
        return NO;
    }

    // KHANDAQ (UX-1, NET-01): our own node first, for a file and for what waits as for a text.
    if (! [self ownNodeLetsGroupGoForChat:chat]) {
        return NO;
    }

    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block BOOL ready = NO;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
        ready = OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus);
    }];

    return ready;
}

/**
 * KHANDAQ (UX-1, NET-01): whether what is sent to the group may go now as far as our own node goes (head-and-field, "Our
 * own node is off or connecting": Send lets nothing go). Not while our node is not online: toxcore counts a group
 * connected, and its members confirmed, for a while after the network goes, and took a text that reached nobody. Once
 * our node is back, not before the count of the group's confirmed peers has not grown for groupResendSettleQuiet
 * seconds, and groupResendSettleLimit seconds after our node came back at the most: toxcore sends a group text only to
 * the peers it has confirmed at that moment, and a member who confirmed a second later never got it (Android, 2
 * December: the text went 2 seconds after our node was back). Once a group's queue may go it goes, until our node comes
 * back the next time. While it may not, with our node online, the group is looked at again shortly and its queue goes
 * when it may. The first look at a group counts as growth: its peers confirm from when our node came back.
 */
- (BOOL)ownNodeLetsGroupGoForChat:(OCTChat *)chat
{
    if (! [self.dataSource managerIsToxConnected]) {
        return NO;
    }

    NSDate *since = self.ownNodeOnlineSince;

    if (! since || ! chat || chat.isInvalidated || chat.groupNumber < 0) {
        return YES;
    }

    NSString *key = chat.uniqueIdentifier;
    NSArray<NSNumber *> *settle = self.groupResendSettles[key];

    if (settle.count == 3 && settle[2].boolValue) {
        return YES;
    }

    NSDate *now = [NSDate date];
    NSTimeInterval limitLeft = self.groupResendSettleLimit - [now timeIntervalSinceDate:since];

    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    __block uint32_t peerCount = 0;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
    }];

    NSTimeInterval grewAt = now.timeIntervalSince1970;

    if (settle.count == 3 && peerCount <= settle[0].unsignedIntValue) {
        grewAt = settle[1].doubleValue;
    }

    NSTimeInterval quietLeft = self.groupResendSettleQuiet - (now.timeIntervalSince1970 - grewAt);
    BOOL lets = limitLeft <= 0 || quietLeft <= 0;

    self.groupResendSettles[key] = @[ @(MAX(peerCount, settle.count == 3 ? settle[0].unsignedIntValue : 0)),
                                      @(grewAt),
                                      @(lets) ];

    if (! lets && ! [self.groupResendSettleChecks containsObject:key]) {
        // A look at the count about three times in the quiet time, to see it grow, and once the time is up at the latest.
        [self.groupResendSettleChecks addObject:key];
        NSTimeInterval look = MIN(self.groupResendSettleQuiet / 3.0, MIN(quietLeft, limitLeft));
        [self schedulePendingGroupMessagesFlushForChatUniqueIdentifier:key after:MAX(look, 0.05)];
    }

    return lets;
}

/**
 * Sends what waits for the group, in the order it was written, if somebody in the group can get it now.
 * NO when something stays waiting for that (the group is not ready, or toxcore said it is not); YES
 * otherwise, also when nothing waited.
 */
- (BOOL)changeQueuedGroupMessage:(OCTMessageAbstract *)message toText:(NSString *)text
{
    NSAssert([NSThread isMainThread], @"the queue of a group is sent from the main queue");
    if (! message || message.isInvalidated || text.length == 0) {
        return NO;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTMessageAbstract *current = [realmManager objectWithUniqueIdentifier:message.uniqueIdentifier
                                                                     class:[OCTMessageAbstract class]];
    if (! current || current.isInvalidated || ! current.groupPendingSend || ! current.messageText
        || current.messageText.messageId != 0) {
        return NO;
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 1): nor a part that waits as the rest of a whole whose map
    // went: the map names the bytes of each of its parts.
    if (current.groupWholeFirst.length > 0) {
        return NO;
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a caption goes with its file in messages of the group of its
    // own and is never a whole: it takes no words longer than one message of the group.
    if (current.isCaption && OCTGroupPartBytes(text) > kOCTToxGroupMaxMessageLength) {
        return NO;
    }
    [realmManager updateObject:current withBlock:^(OCTMessageAbstract *theMessage) {
        theMessage.messageText.text = text;
    }];
    return YES;
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): our file `message`, whose members all left in the middle of its
 * send, waits for one: queued for the group with its progress, its entry "Waiting for the connection" with its bar
 * (OCTMessageFilePausedByConnection, which its next chunk takes away), and it goes on from the chunk it reached once a
 * member is there (the transfer keeps it). The queue is looked at again shortly, for a member back meanwhile. While
 * nobody at all was left it went on to nobody to its end, and was marked sent.
 */
- (void)waitForMemberWithGroupFile:(OCTMessageAbstract *)message chat:(OCTChat *)chat
{
    OCTRealmManager *realm = [self.dataSource managerGetRealmManager];

    [realm updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        file.fileType = OCTMessageFileTypeLoading;
        file.pausedBy |= OCTMessageFilePausedByConnection;
    }];
    [realm updateObject:message withBlock:^(OCTMessageAbstract *abstract) {
        abstract.groupPendingSend = YES;
        abstract.dateInterval = abstract.dateInterval;
    }];
    OCTLogInfo(@"NGC group file of ours waits for a member chat=%@", chat.uniqueIdentifier);
    [self schedulePendingGroupMessagesFlushForChatUniqueIdentifier:chat.uniqueIdentifier];
}

- (BOOL)flushPendingGroupMessagesForChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *pendingMessages = [realmManager pendingGroupMessagesForChat:chat];

    // KHANDAQ (review 0.2.56): the queue first; it is empty nearly always. Whether the group is ready is
    // asked on the tox queue, and a bootstrap holds that queue for its DNS lookup: every flush waited on
    // it, mostly on the main queue, for nothing to send.
    if (pendingMessages.count == 0) {
        return YES;
    }

    if (chat.groupNumber < 0 || ! [self isGroupReadyToSendForChat:chat]) {
        return NO;
    }

    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;

    for (OCTMessageAbstract *pendingMessage in pendingMessages) {
        // KHANDAQ (wave 1, 30.11.2026): a caption held for the offer of its file waits for it; what was written after
        // it does not.
        if ([self isGroupMessageHeld:pendingMessage]) {
            continue;
        }
        if (pendingMessage.messageText) {
            if (! [self flushPendingGroupTextMessage:pendingMessage chat:chat groupNumber:groupNumber realmManager:realmManager]) {
                // Nobody can get it now: it waits for the next flush, and so does what was written after it.
                return NO;
            }
        }
        else if (pendingMessage.messageFile) {
            [self flushPendingGroupFileMessage:pendingMessage chat:chat groupNumber:groupNumber];
        }
    }

    return YES;
}

- (void)schedulePendingGroupMessagesFlushForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
{
    [self schedulePendingGroupMessagesFlushForChatUniqueIdentifier:chatUniqueIdentifier after:kOCTGroupPendingFlushAfterJoinSec];
}

- (void)schedulePendingGroupMessagesFlushForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier after:(NSTimeInterval)delay
{
    if (chatUniqueIdentifier.length == 0) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }
        [self.groupResendSettleChecks removeObject:chatUniqueIdentifier];

        // The chat may have been left in the meantime.
        OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:chatUniqueIdentifier
                                                                                       class:[OCTChat class]];

        if (chat && ! chat.isInvalidated && chat.groupNumber >= 0 &&
            ! [self isGroupNumberBeingLeft:(OCTToxGroupNumber)chat.groupNumber]) {
            [self flushPendingGroupMessagesForChat:chat];
        }
    });
}

- (void)flushAllPendingGroupMessagesIfNeeded
{
    if (! [self.dataSource managerIsToxConnected]) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    RLMResults *groupChats = [OCTChat objectsInRealm:realmManager.realm where:@"isGroup == YES"];

    for (OCTChat *chat in groupChats) {
        [self flushPendingGroupMessagesForChat:chat];
    }
}

/**
 * Sends one queued text. NO when nobody in the group can get it now: it stays queued. YES when it went,
 * and also when toxcore refused it for another reason (too long, no right to write): it stays queued
 * then as well, but what was written after it does not wait for it.
 */
- (BOOL)flushPendingGroupTextMessage:(OCTMessageAbstract *)pendingMessage
                                chat:(OCTChat *)chat
                         groupNumber:(OCTToxGroupNumber)groupNumber
                        realmManager:(OCTRealmManager *)realmManager
{
    OCTMessageText *messageText = pendingMessage.messageText;
    NSString *text = messageText.text;
    OCTToxMessageType type = messageText.type;

    if (text.length == 0) {
        return YES;
    }

    // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.8): a text that ended while it waited is never sent; the sweep takes it.
    if ([OCTAutoDeleteBook isMessage:pendingMessage hiddenAtMs:[[self autoDeleteBook] nowMs]]) {
        return YES;
    }

    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): one longer than a message of the group waited whole, and goes
    // as a whole; never a caption, which goes as one message of its own, as before, and is never a whole.
    if (! pendingMessage.isCaption && OCTGroupPartBytes(text) > kOCTToxGroupMaxMessageLength) {
        return [self flushPendingGroupWhole:pendingMessage chat:chat groupNumber:groupNumber realmManager:realmManager];
    }

    __block BOOL ready = NO;
    __block BOOL sent = NO;
    __block uint32_t messageId = 0;
    __block NSError *error = nil;
    // KHANDAQ (inbox #74): our key in the group and its chat id as toxcore took the text, for the ledger of what we sent.
    __block NSString *selfKeyHex = nil;
    __block NSString *chatIdHex = nil;

    // KHANDAQ (review 0.2.56): on the tox queue, as every other call into toxcore here, and in one pass
    // with the check that somebody can get it: the last peer can time out between a check and a send.
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
        ready = OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus);

        if (ready) {
            sent = [tox groupSendMessage:text
                                    type:type
                             groupNumber:groupNumber
                               messageId:&messageId
                                   error:&error];

            if (sent) {
                selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
                chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
            }
        }
    }];

    if (! ready) {
        return NO;
    }

    if (! sent) {
        if ([self shouldQueueGroupMessageForError:error]) {
            return NO;
        }

        OCTLogInfo(@"NGC pending group message send failed chat=%@ error=%@", chat.uniqueIdentifier, error);
        return YES;
    }

    // KHANDAQ (MSG-35): its row is dated when it was written.
    const NSTimeInterval writtenAt = pendingMessage.dateInterval;
    [self recordOwnGroupText:text messageId:(OCTToxMessageId)messageId selfKeyHex:selfKeyHex chatIdHex:chatIdHex];
    [realmManager markGroupPendingMessageSent:pendingMessage messageId:messageId];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the last part of the rest of a whole of ours to go makes the
    // whole one message.
    [realmManager completeOwnGroupWholeOfRow:pendingMessage];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9 and 12.15): an event of ours that waited is taken as toxcore
    // takes it, with our key and our role in the group now; one that ended while it waited never went.
    [self.forumTopics takeEventOfRow:pendingMessage inChat:chat own:YES];
    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 2): one toxcore took more than 10 s after it was
    // written says when, right after it; each part of a long text and a caption by its own row and id.
    [self sendWrittenTimeOfGroupMessageId:messageId writtenAt:writtenAt groupNumber:groupNumber];
    // KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 1): and its signature, with the time its row
    // holds (when it was written) and the id toxcore gave it now.
    [self sendLiveSignatureOfGroupMessage:pendingMessage groupNumber:groupNumber];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): a waiting text's end goes once it went with its id.
    [self autoDeleteOwnGroupMessage:pendingMessage inChat:chat sendEnd:YES];
    [self scheduleHistSyncBroadcastForGroupNumber:groupNumber];
    // KHANDAQ (0.2.69, group message wakes): nobody is woken now. The text woke the away contacts when it began to
    // wait (-sendMessageToChat:...), and one queued before 0.2.69 wakes nobody.
    return YES;
}

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours that waited whole and is longer than a message of
 * the group goes as its parts cut from its words as they are now, as the app cuts them (partsOfGroupText) or, without
 * a cut that is its words, after the last whole character that fits; its map right before the first part, and the
 * parts one right after the other in one block of the tox queue. Its row becomes the first part and each part after it
 * a row of its own, dated k ms after it (OCTRealmManager splitGroupPendingMessage:...); then of each part that went its
 * 02 69, 02 51 and 02 68, and nobody is woken: the members away were when it began to wait. The parts of the cut are
 * its words when they make them as the app puts them together (textOfGroupParts), as its row was when it began to wait.
 *
 * As a text of one part: NO when nobody can get its first part now, and it waits whole. When a part after the first
 * waits, the parts from it on wait as rows of their own, and so does what was written after them (NO). One toxcore
 * refuses stays queued, its first part as the whole and a later one as the rows of the parts from it on, and what was
 * written after it does not wait for it (YES).
 */
- (BOOL)flushPendingGroupWhole:(OCTMessageAbstract *)pendingMessage
                          chat:(OCTChat *)chat
                   groupNumber:(OCTToxGroupNumber)groupNumber
                  realmManager:(OCTRealmManager *)realmManager
{
    NSString *text = pendingMessage.messageText.text;
    const OCTToxMessageType type = pendingMessage.messageText.type;
    NSArray<NSString *> *(^cut)(NSString *) = self.partsOfGroupText;
    NSArray<NSString *> *parts = cut ? cut(text) : nil;

    if (! OCTGroupPartsMakeText(parts, text, self.textOfGroupParts)) {
        parts = OCTGroupPartsByCharacters(text);
    }
    if (parts.count == 0) {
        OCTLogInfo(@"NGC pending group text has no parts chat=%@", chat.uniqueIdentifier);
        return YES;
    }

    NSData *map = [self wholeMapOfParts:parts groupNumber:groupNumber];
    NSMutableArray<NSNumber *> *ids = [NSMutableArray arrayWithCapacity:parts.count];
    __block BOOL ready = NO;
    __block NSError *error = nil;
    __block NSString *selfKeyHex = nil;
    __block NSString *chatIdHex = nil;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
        ready = OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus);

        if (! ready) {
            return;
        }
        if (map) {
            [tox groupSendCustomPacket:map groupNumber:groupNumber lossless:YES error:nil];
        }
        error = [self sendGroupParts:parts type:type groupNumber:groupNumber onTox:tox ids:ids];
        if (ids.count > 0) {
            selfKeyHex = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
            chatIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        }
    }];

    if (! ready) {
        return NO;
    }

    const BOOL restWaits = ids.count < parts.count && [self shouldQueueGroupMessageForError:error];

    if (ids.count == 0) {
        if (restWaits) {
            return NO;
        }
        OCTLogInfo(@"NGC pending group message send failed chat=%@ error=%@", chat.uniqueIdentifier, error);
        return YES;
    }

    for (NSUInteger k = 0; k < ids.count; k++) {
        [self recordOwnGroupText:parts[k]
                       messageId:(OCTToxMessageId)ids[k].unsignedIntValue
                      selfKeyHex:selfKeyHex
                       chatIdHex:chatIdHex];
    }
    NSArray<OCTMessageAbstract *> *rows = [realmManager splitGroupPendingMessage:pendingMessage
                                                                       intoParts:parts
                                                                      messageIds:ids
                                                                            chat:chat];
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 9 and 55): each part that went is taken as its row is written,
    // in their order, with our role in the group now: an event by the row of its first part, the row it waited in. A
    // part that still waits, as it goes. No row when the text was deleted meanwhile, and nothing is taken.
    for (NSUInteger k = 0; k < ids.count && k < rows.count; k++) {
        [self.forumTopics takeEventOfRow:rows[k] inChat:chat own:YES];
    }
    [self followOwnGroupParts:rows went:ids.count chat:chat groupNumber:groupNumber];
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.9): a whole that waited is one whole of ours as its map
    // goes, its rest too while it waits, refused or not.
    if (map != nil) {
        [realmManager bindOwnGroupWholeRows:rows map:map];
    }

    if (ids.count < parts.count) {
        OCTLogInfo(@"NGC pending group text went to its part %lu of %lu chat=%@ error=%@",
                   (unsigned long)ids.count, (unsigned long)parts.count, chat.uniqueIdentifier, error);
    }
    return ! restWaits;
}

- (void)flushPendingGroupFileMessage:(OCTMessageAbstract *)pendingMessage
                                chat:(OCTChat *)chat
                         groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTMessageFile *messageFile = pendingMessage.messageFile;

    // KHANDAQ (review 0.2.56): a queued file that already went, or that the person called off, is not sent
    // again: it only leaves the queue. (A cancel marks the file and leaves it queued; the transfer refuses
    // a cancelled id only until the app quits, so after a restart the flush sent the whole file again.)
    if (messageFile.fileType == OCTMessageFileTypeReady || messageFile.isDelivered ||
        messageFile.fileType == OCTMessageFileTypeCanceled) {
        [[self.dataSource managerGetRealmManager] updateObject:pendingMessage withBlock:^(OCTMessageAbstract *abstract) {
            abstract.groupPendingSend = NO;
        }];
        return;
    }

    // KHANDAQ (task 18, I8): a file of the second space goes from the transfer's plain copy.
    NSString *filePath = [OCTSpaceFiles transferPathForPath:[messageFile filePath]];
    NSString *msgIdHex = messageFile.groupMsgIdHashHex;

    if (filePath.length == 0 || msgIdHex.length == 0) {
        return;
    }

    // KHANDAQ (review 0.2.56): one send of a queued file at a time. A flush comes on every peer join,
    // connection change and maintenance tick, and each one sent the whole file again while the send a
    // flush before had started was still under way.
    if ([self.groupFileSendsInFlight containsObject:msgIdHex]) {
        return;
    }

    [self.groupFileSendsInFlight addObject:msgIdHex];
    [self setupFileTransferIfNeeded];
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): it goes with its signature.
    [self prepareOwnFileSignatureOfRow:pendingMessage groupNumber:groupNumber];

    __weak typeof(self) weakSelf = self;

    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the time of its row, as when it first went.
    [self.fileTransfer sendFileAtPath:filePath
                          groupNumber:groupNumber
                             msgIdHex:msgIdHex
                               sentAt:pendingMessage.dateInterval
                              offered:nil
                             progress:^(float progress) {
                                 __strong typeof(weakSelf) self = weakSelf;

                                 if (! self) {
                                     return;
                                 }

                                 OCTRealmManager *realm = [self.dataSource managerGetRealmManager];
                                 [realm updateObject:messageFile withBlock:^(OCTMessageFile *file) {
                                     file.groupTransferProgress = progress;
                                     // KHANDAQ (MED-16): it goes on: it waits for a member no more.
                                     file.pausedBy &= ~OCTMessageFilePausedByConnection;
                                 }];
                             }
                           completion:^(BOOL success, NSError *sendError) {
                               __strong typeof(weakSelf) self = weakSelf;

                               if (! self) {
                                   return;
                               }

                               [self.groupFileSendsInFlight removeObject:msgIdHex];

                               if (chat.isInvalidated || pendingMessage.isInvalidated || messageFile.isInvalidated) {
                                   // The chat, and its messages, were removed while the file was sent.
                                   return;
                               }

                               OCTRealmManager *realm = [self.dataSource managerGetRealmManager];

                               if (success) {
                                   // KHANDAQ (02.12.2026, MED-12): one cancelled after its last packet went stays
                                   // cancelled (the send of a file of ours above).
                                   [realm updateObject:messageFile withBlock:^(OCTMessageFile *file) {
                                       if (file.fileType == OCTMessageFileTypeCanceled) {
                                           return;
                                       }
                                       file.fileType = OCTMessageFileTypeReady;
                                       file.groupTransferProgress = 1.0f;
                                       file.isDelivered = YES;
                                   }];
                                   [realm updateObject:pendingMessage withBlock:^(OCTMessageAbstract *abstract) {
                                       abstract.groupPendingSend = NO;
                                   }];
                                   // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place its send kept goes.
                                   [self dropOwnSendPlaceOfGroupFile:pendingMessage chat:chat];
                                   [self scheduleHistSyncBroadcastForGroupNumber:groupNumber];
                                   return;
                               }

                               // A file that went meanwhile is never taken back.
                               if (messageFile.fileType == OCTMessageFileTypeReady || messageFile.isDelivered) {
                                   [realm updateObject:pendingMessage withBlock:^(OCTMessageAbstract *abstract) {
                                       abstract.groupPendingSend = NO;
                                   }];
                                   return;
                               }

                               // One the person called off stays called off and leaves the queue.
                               if (messageFile.fileType == OCTMessageFileTypeCanceled ||
                                   ([sendError.domain isEqualToString:kOCTNgcGroupFileTransferErrorDomain] &&
                                    sendError.code == OCTNgcGroupFileTransferErrorCancelled)) {
                                   [realm updateObject:messageFile withBlock:^(OCTMessageFile *file) {
                                       file.fileType = OCTMessageFileTypeCanceled;
                                   }];
                                   [realm updateObject:pendingMessage withBlock:^(OCTMessageAbstract *abstract) {
                                       abstract.groupPendingSend = NO;
                                   }];
                                   return;
                               }

                               // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its members all left in the middle
                               // of it: it waits for one, whoever is in the group by the time this runs.
                               if (OCTGroupFileSendFoundNoMember(sendError)) {
                                   [self waitForMemberWithGroupFile:pendingMessage chat:chat];
                                   return;
                               }

                               // Nobody in the group can get it now: it stays queued for the next flush.
                               if (! [self isGroupReadyToSendForChat:chat]) {
                                   return;
                               }

                               [realm updateObject:messageFile withBlock:^(OCTMessageFile *file) {
                                   file.fileType = OCTMessageFileTypeCanceled;
                               }];
                               [realm updateObject:pendingMessage withBlock:^(OCTMessageAbstract *abstract) {
                                   abstract.groupPendingSend = NO;
                               }];
                               OCTLogInfo(@"NGC pending group file send failed chat=%@ error=%@", chat.uniqueIdentifier, sendError);
                           }];
}

- (void)maintainAllGroups
{
    if (! [self.dataSource managerIsToxConnected]) {
        return;
    }

    // KHANDAQ (parity GRP-05): the groups whose members refused us and whose time came.
    [self retryRefusedGroups];

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSArray<OCTChat *> *groupChatsSnapshot = [realmManager groupChatsSnapshot];
    NSMutableArray<NSNumber *> *connectedGroupNumbers = [NSMutableArray array];

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        for (OCTChat *chat in groupChatsSnapshot) {
            if (chat.groupNumber < 0) {
                continue;
            }

            OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];
            uint32_t peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
            OCTToxGroupPrivacyState privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:nil];

            if (peerCount <= 1) {
                [self maintainAloneGroupForChat:chat
                                      groupNumber:groupNumber
                                connectionStatus:connectionStatus
                                        peerCount:peerCount];
            }

            if (connectionStatus > 0) {
                [self flushPendingGroupMessagesForChat:chat];
                [connectedGroupNumbers addObject:@(groupNumber)];
            }
            else if (OCTGroupIsReadyToSend(tox, groupNumber, connectionStatus)) {
                // KHANDAQ (group connection): still connecting, with a peer confirmed: what waits
                // reaches that peer.
                [self flushPendingGroupMessagesForChat:chat];
            }
        }
    }];

    // KHANDAQ (audit#2 finding 1): periodic re-announcement of our signing key. Announcing only on
    // connect and on peer-join leaves a hole nothing else closes: a member who was already present
    // when we connected, and who never triggers a join callback for us afterwards (it simply never
    // left), can miss both and then has no way to verify a single row we ever wrote. Android does
    // the same thing from its own group maintenance pass. announceToGroupNumber keeps a per-group
    // interval of its own — ten minutes plus a per-client spread — so calling it on every 90 s
    // maintenance tick costs one packet per group per ten minutes at most.
    //
    // Deliberately OUTSIDE performSyncOnToxQueue: building the packet reads the key store, which
    // reaches the database on its own serial queue, and doing that from inside the tox queue is the
    // shape that already produced one crash in this feature (see -prepareKeyForGroupNumber:).
    if (connectedGroupNumbers.count > 0) {
        [self setupHskAnnounceIfNeeded];

        for (NSNumber *number in connectedGroupNumbers) {
            [self.hskAnnounce announceToGroupNumber:(uint32_t)number.unsignedIntValue force:NO];
        }
    }

    [self resendPendingGroupInviteRequests];
}

- (void)maintainAloneGroupForChat:(OCTChat *)chat
                        groupNumber:(OCTToxGroupNumber)groupNumber
                  connectionStatus:(int32_t)connectionStatus
                          peerCount:(uint32_t)peerCount
{
    NSString *chatIdHex = chat.groupChatIdHex.lowercaseString;

    if (chatIdHex.length != 64) {
        return;
    }

    if (peerCount > 1) {
        [self.groupAloneSinceMs removeObjectForKey:chatIdHex];

        if (connectionStatus > 0) {
            [self clearPendingFriendAssistedJoinForChatIdHex:chatIdHex];
        }

        return;
    }

    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;

    if (! self.groupAloneSinceMs[chatIdHex]) {
        self.groupAloneSinceMs[chatIdHex] = @(nowMs);
    }

    if (connectionStatus <= 0 && ! self.groupConnectStartedMs[chatIdHex]) {
        self.groupConnectStartedMs[chatIdHex] = @(nowMs);
    }

    NSTimeInterval connectStartedMs = [self.groupConnectStartedMs[chatIdHex] doubleValue];

    if (connectStartedMs <= 0) {
        connectStartedMs = nowMs;
        self.groupConnectStartedMs[chatIdHex] = @(nowMs);
    }

    // KHANDAQ (parity GRP-05): one whose members refused us is asked again in its time; an invitation of a friend would
    // be taken by itself, to be refused again and told again.
    if ([self.groupJoinRefusals holdsChatIdHex:chatIdHex]) {
        return;
    }

    if ((nowMs - connectStartedMs) >= (kOCTGroupFriendFallbackAfterSec * 1000.0)) {
        if ([self shouldRunGroupMaintenanceForKey:chatIdHex
                                       lastRunMap:self.groupLastInviteRequestMs
                                         interval:kOCTGroupMaintenanceInviteIntervalSec]) {
            [self sendGroupInviteRequestToKnownMemberFriendsForChatIdHex:chatIdHex];
            [self sendGroupInviteRequestToFriendsForChatIdHex:chatIdHex pubkeyFilter:nil];
        }
    }

    if (connectionStatus < 0) {
        [[self.dataSource managerGetTox] groupReconnectWithGroupNumber:groupNumber error:nil];
    }
}

// KHANDAQ (#25): the user opened the chat — force an immediate reconnect of a stalled group instead
// of waiting up to 90s for the maintenance tick. Rate-limited (5s) and guarded the same way the tick
// is: status 0 = connecting (announce in progress) and reconnect would restart it from zero, so we
// only revive a genuinely disconnected group (status < 0).
- (void)foregroundReconnectForChat:(OCTChat *)chat
{
    if (! chat || ! chat.isGroup || chat.groupNumber < 0) {
        return;
    }
    if (! [self.dataSource managerIsToxConnected]) {
        return;
    }

    NSString *chatIdHex = chat.groupChatIdHex.lowercaseString;
    if (chatIdHex.length == 64 &&
        ! [self shouldRunGroupMaintenanceForKey:chatIdHex
                                     lastRunMap:self.groupLastForegroundReconnectMs
                                       interval:kOCTGroupForegroundReconnectMinIntervalSec]) {
        return;
    }

    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        // Not one whose members refused us: it is asked again in its time (GRP-05).
        if ([tox groupConnectionStatusForGroupNumber:groupNumber error:nil] < 0 &&
            ! [self isGroupHeldByRefusalWithGroupNumber:groupNumber onTox:tox]) {
            [tox groupReconnectWithGroupNumber:groupNumber error:nil];
        }
    }];
    [self refreshPeersForChat:chat];
}

- (BOOL)shouldRunGroupMaintenanceForKey:(NSString *)key
                             lastRunMap:(NSMutableDictionary<NSString *, NSNumber *> *)lastRunMap
                               interval:(NSTimeInterval)intervalSec
{
    if (key.length == 0) {
        return NO;
    }

    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;
    NSTimeInterval lastMs = [lastRunMap[key] doubleValue];

    if (lastMs > 0 && (nowMs - lastMs) < (intervalSec * 1000.0)) {
        return NO;
    }

    lastRunMap[key] = @(nowMs);
    return YES;
}

- (void)sendGroupInviteRequestToKnownMemberFriendsForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length != 64) {
        return;
    }

    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatIdHex];

    if (! chat) {
        chat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:[self normalizedGroupChatIdHexString:chatIdHex]];
    }

    NSSet<NSString *> *knownPubkeys = [self collectKnownGroupMemberPublicKeyHexesForChat:chat];

    if (knownPubkeys.count == 0) {
        return;
    }

    [self sendGroupInviteRequestToFriendsForChatIdHex:chatIdHex pubkeyFilter:knownPubkeys];
}

- (NSSet<NSString *> *)collectKnownGroupMemberPublicKeyHexesForChat:(OCTChat *)chat
{
    NSMutableSet<NSString *> *pubkeys = [[self.dataSource managerGetRealmManager] knownGroupMemberPublicKeyHexesForChat:chat].mutableCopy;

    if (chat.groupNumber < 0) {
        return pubkeys;
    }

    OCTTox *tox = [self.dataSource managerGetTox];
    OCTToxGroupNumber groupNumber = (OCTToxGroupNumber)chat.groupNumber;

    for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
        uint32_t peerId = [entry[@"peerId"] unsignedIntValue];
        NSString *peerPublicKeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

        if (peerPublicKeyHex.length > 0) {
            [pubkeys addObject:peerPublicKeyHex.lowercaseString];
        }
    }

    return pubkeys;
}

- (void)sendGroupInviteRequestToFriendsForChatIdHex:(NSString *)chatIdHex
{
    [self sendGroupInviteRequestToFriendsForChatIdHex:chatIdHex pubkeyFilter:nil];
}

- (void)sendGroupInviteRequestToFriendsForChatIdHex:(NSString *)chatIdHex pubkeyFilter:(NSSet<NSString *> *)pubkeyFilter
{
    if (! [self.dataSource managerIsToxConnected] || chatIdHex.length != 64) {
        return;
    }

    NSString *chatIdLower = chatIdHex.lowercaseString;

    // KHANDAQ (2026-08-23): do not broadcast a PRIVATE group's chat id. The receiving side refuses
    // this packet for private groups (knowing the id is not membership there), so every one of these
    // is now certain to be declined — while still handing the group's 32-byte chat id to every online
    // friend, including those not in it, every 30 seconds for as long as the reconnect keeps retrying.
    // Read from the stored chat rather than from tox: this runs exactly when the group is not
    // connected. A chat we do not have stored is treated as before, so public groups are unaffected.
    OCTChat *storedChat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatIdLower];

    if (storedChat && (storedChat.groupPrivacyState == (int32_t)OCTToxGroupPrivacyStatePrivate)) {
        return;
    }

    uint8_t *chatIdBytes = [OCTTox hexStringToBin:chatIdLower];

    if (! chatIdBytes) {
        return;
    }

    @synchronized (self.pendingFriendAssistedJoins) {
        self.pendingFriendAssistedJoins[chatIdLower] = @([[NSDate date] timeIntervalSince1970] * 1000.0);
    }

    NSMutableData *packet = [NSMutableData dataWithCapacity:(2 + TOX_GROUP_CHAT_ID_SIZE)];
    uint8_t header[] = { kOCTLosslessPktGroupInviteRequest, kOCTGroupInviteRequestVersion };
    [packet appendBytes:header length:sizeof(header)];
    [packet appendBytes:chatIdBytes length:TOX_GROUP_CHAT_ID_SIZE];
    free(chatIdBytes);

    OCTTox *tox = [self.dataSource managerGetTox];
    NSArray<NSNumber *> *friendNumbers = [tox friendsArray];
    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;
    NSUInteger sentCount = 0;

    for (NSNumber *number in friendNumbers) {
        OCTToxFriendNumber friendNumber = (OCTToxFriendNumber)number.intValue;

        if ([tox friendConnectionStatusWithFriendNumber:friendNumber error:nil] == OCTToxConnectionStatusNone) {
            continue;
        }

        if (pubkeyFilter.count > 0) {
            NSString *friendPubkey = [tox publicKeyFromFriendNumber:friendNumber error:nil];

            if (friendPubkey.length == 0 || ! [pubkeyFilter containsObject:friendPubkey.lowercaseString]) {
                continue;
            }
        }

        NSString *rateKey = [NSString stringWithFormat:@"%d:%@", friendNumber, chatIdLower];
        NSTimeInterval lastRequestMs = [self.lastInviteRequestMs[rateKey] doubleValue];

        if (lastRequestMs > 0 && (nowMs - lastRequestMs) < (kOCTGroupInviteRequestResendSec * 1000.0)) {
            continue;
        }

        self.lastInviteRequestMs[rateKey] = @(nowMs);

        if ([tox sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil]) {
            sentCount++;
        }
    }

    OCTLogInfo(@"NGC friend-assisted join request chatId=%@ sent=%lu", chatIdLower, (unsigned long)sentCount);
}

- (void)handleFriendGroupInviteRequestFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                            chatIdData:(NSData *)chatIdData
{
    if (chatIdData.length != TOX_GROUP_CHAT_ID_SIZE) {
        return;
    }

    NSString *chatIdHex = [self normalizedGroupChatIdHexString:[[OCTTox binToHexString:(uint8_t *)chatIdData.bytes length:chatIdData.length] copy]];
    __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
    __block BOOL invited = NO;
    __block BOOL refused = NO;

    if (chatIdHex.length != 64) {
        return;
    }

    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

        if (groupNumber == kOCTToxGroupNumberFailure) {
            return;
        }

        // KHANDAQ (audit 2026-08-20, M-01 of docs/audits/INTERNAL-AUDIT-2026-08-22.md; docs/GROUP-SETTINGS.md section 4,
        // rule 9): only into a group whose chat id is enough to join it anyway, as the desktop and Android answer.
        //
        // The request carries nothing but a chat id, and a chat id is not a secret: every member has it, and a member
        // who was removed keeps it. For a PUBLIC group that costs nothing: the id is the joining credential, and anyone
        // holding it walks in through the DHT without asking us. For a PRIVATE group an invitation of a member is the
        // whole access control, and answering the request let any contact who had ever learned the id (an ex-member, or
        // whoever they passed it to) back in, without asking the member whose client sent the invitation. A group whose
        // privacy toxcore cannot tell is refused too: OCTTox says public then. The rate limit below bounds how often, not
        // whether.
        NSError *privacyError = nil;
        const OCTToxGroupPrivacyState privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:&privacyError];

        // KHANDAQ (12.12.2026, rule 38): nor into a group whose shared state has not come here: toxcore says public then,
        // without an error, whatever the group is.
        if (privacyError || privacyState != OCTToxGroupPrivacyStatePublic
            || ! [OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:groupNumber]) {
            refused = YES;
            return;
        }

        NSString *rateKey = [NSString stringWithFormat:@"%d:%u", friendNumber, groupNumber];
        NSTimeInterval lastReplyMs = [self.lastInviteReplyMs[rateKey] doubleValue];

        if (lastReplyMs > 0 && (nowMs - lastReplyMs) < (kOCTGroupInviteReplyMinIntervalSec * 1000.0)) {
            return;
        }

        self.lastInviteReplyMs[rateKey] = @(nowMs);
        invited = [tox groupInviteFriendWithGroupNumber:groupNumber friendNumber:friendNumber error:nil];
    }];

    if (groupNumber == kOCTToxGroupNumberFailure) {
        return;
    }

    if (refused) {
        OCTLogInfo(@"NGC friend-assisted join refused, the group is not public friend=%d group=%u", friendNumber, groupNumber);
        return;
    }

    OCTLogInfo(@"NGC friend-assisted join reply friend=%d chatId=%@ invited=%d",
               friendNumber, chatIdHex, invited);
}

- (void)resendPendingGroupInviteRequests
{
    NSDictionary<NSString *, NSNumber *> *pendingSnapshot = nil;

    @synchronized (self.pendingFriendAssistedJoins) {
        if (self.pendingFriendAssistedJoins.count == 0) {
            return;
        }

        pendingSnapshot = [self.pendingFriendAssistedJoins copy];
    }

    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;
    NSMutableArray<NSString *> *expiredKeys = [NSMutableArray array];

    for (NSString *chatIdLower in pendingSnapshot) {
        NSTimeInterval startedMs = [pendingSnapshot[chatIdLower] doubleValue];

        if ((nowMs - startedMs) > (kOCTGroupInviteRequestTTLSec * 1000.0)) {
            [expiredKeys addObject:chatIdLower];
            continue;
        }

        OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdLower];

        if (groupNumber != kOCTToxGroupNumberFailure) {
            OCTTox *tox = [self.dataSource managerGetTox];
            uint32_t peerCount = [tox groupPeerCountForGroupNumber:groupNumber error:nil];
            int32_t connectionStatus = [tox groupConnectionStatusForGroupNumber:groupNumber error:nil];

            if (peerCount > 1 && connectionStatus > 0) {
                [expiredKeys addObject:chatIdLower];
                continue;
            }
        }

        [self sendGroupInviteRequestToFriendsForChatIdHex:chatIdLower];
    }

    if (expiredKeys.count == 0) {
        return;
    }

    @synchronized (self.pendingFriendAssistedJoins) {
        for (NSString *key in expiredKeys) {
            [self.pendingFriendAssistedJoins removeObjectForKey:key];
        }
    }
}

- (void)clearPendingFriendAssistedJoinForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return;
    }

    NSString *key = chatIdHex.lowercaseString;

    @synchronized (self.pendingFriendAssistedJoins) {
        [self.pendingFriendAssistedJoins removeObjectForKey:key];
    }

    [self.groupAloneSinceMs removeObjectForKey:key];
    [self.groupConnectStartedMs removeObjectForKey:key];
}

- (BOOL)isFriendAssistedJoinPendingForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return NO;
    }

    @synchronized (self.pendingFriendAssistedJoins) {
        return self.pendingFriendAssistedJoins[chatIdHex.lowercaseString] != nil;
    }
}

- (BOOL)groupInviteAcceptedRecentlyForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return NO;
    }

    NSTimeInterval nowMs = [[NSDate date] timeIntervalSince1970] * 1000.0;

    @synchronized (self.groupInviteAcceptedMs) {
        NSTimeInterval acceptedMs = [self.groupInviteAcceptedMs[chatIdHex.lowercaseString] doubleValue];

        return acceptedMs > 0 && (nowMs - acceptedMs) < (kOCTGroupInviteAcceptQuietSec * 1000.0);
    }
}

- (void)noteGroupInviteAcceptedForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return;
    }

    @synchronized (self.groupInviteAcceptedMs) {
        self.groupInviteAcceptedMs[chatIdHex.lowercaseString] = @([[NSDate date] timeIntervalSince1970] * 1000.0);
    }
}

- (void)forgetGroupInviteAcceptedForChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return;
    }

    @synchronized (self.groupInviteAcceptedMs) {
        [self.groupInviteAcceptedMs removeObjectForKey:chatIdHex.lowercaseString];
    }
}

/**
 * KHANDAQ (0.2.57): marks the group of `chatIdHex`, just joined or accepted in toxcore, for a save of the profile when
 * its first member joins (-tox:groupPeerJoinWithGroupNumber:peerId:). Nothing saved such a group: after a restart the
 * profile came back without it, and the founder of a private group refuses a join by its id.
 *
 * Not at once, as after a create or a leave: toxcore writes a group into the save only once it holds the group's
 * state (gc_group_is_valid), which a member sends it, so a save at the join leaves the group out. After an accept
 * that replaced a stuck instance of the group (gc_accept_invite deletes that one at once), such a save would drop
 * both. A member's join comes after that state (toxcore asks for its info on the sync response), and it puts the
 * member among the saved peers the group reconnects through after a restart.
 *
 * Called on the tox queue, right after the join: no callback of the group can come before the mark.
 */
- (void)markGroupJoinedForFirstSaveWithChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return;
    }

    @synchronized (self.groupsAwaitingFirstSave) {
        [self.groupsAwaitingFirstSave addObject:chatIdHex.lowercaseString];
    }
}

/// KHANDAQ (0.2.57): YES, once, for a group marked by -markGroupJoinedForFirstSaveWithChatIdHex:; the mark goes.
- (BOOL)takeGroupJoinedForFirstSaveWithChatIdHex:(NSString *)chatIdHex
{
    if (chatIdHex.length == 0) {
        return NO;
    }

    NSString *key = chatIdHex.lowercaseString;

    @synchronized (self.groupsAwaitingFirstSave) {
        if (! [self.groupsAwaitingFirstSave containsObject:key]) {
            return NO;
        }

        [self.groupsAwaitingFirstSave removeObject:key];
        return YES;
    }
}

- (void)acceptFriendAssistedInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                        inviteData:(NSData *)inviteData
                                         groupName:(NSString *)groupName
                                         chatIdHex:(NSString *)chatIdHex
{
    // The chat is already in the list: the join by ID made it, said "you joined" and kept the password
    // typed for it. Taking the invite only replaces the group nobody had answered yet.
    OCTChat *storedChat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatIdHex];

    if (! storedChat) {
        // Deleted while the friends were still being asked: do not bring it back.
        [self performSyncOnToxQueue:^(OCTTox *tox) {
            [self clearPendingFriendAssistedJoinForChatIdHex:chatIdHex];
        }];
        OCTLogInfo(@"NGC friend-assisted join dropped, the chat is gone friend=%d chatId=%@", friendNumber, chatIdHex);
        return;
    }

    // KHANDAQ (GRP-10, rule 8): the password kept for this join, else the one the chat holds.
    NSString *kept = [self passwordJoinForChatIdHex:chatIdHex].held;
    NSString *password = kept.length > 0 ? kept : (storedChat.groupPassword.length > 0 ? storedChat.groupPassword : nil);
    NSError *error = nil;
    OCTChat *chat = [self acceptGroupInviteFromFriendNumber:friendNumber
                                                 inviteData:inviteData
                                                  groupName:groupName
                                                   password:password
                                               announceJoin:NO
                                                      error:&error];

    OCTLogInfo(@"NGC friend-assisted join accepted friend=%d chatId=%@ ok=%d error=%@",
               friendNumber, chatIdHex, chat != nil, error);
}

- (void)startGroupsMaintenanceTimer
{
    if (self.groupsMaintenanceTimer) {
        return;
    }

    dispatch_queue_t queue = dispatch_get_global_queue(QOS_CLASS_UTILITY, 0);
    self.groupsMaintenanceTimer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, queue);
    dispatch_source_set_timer(self.groupsMaintenanceTimer,
                            dispatch_time(DISPATCH_TIME_NOW, (int64_t)(90 * NSEC_PER_SEC)),
                            (int64_t)(90 * NSEC_PER_SEC),
                            (int64_t)(5 * NSEC_PER_SEC));

    __weak typeof(self) weakSelf = self;

    dispatch_source_set_event_handler(self.groupsMaintenanceTimer, ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || ! [self.dataSource managerIsToxConnected]) {
            return;
        }

        if (self.groupBackgroundWorkPaused) {
            return;
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            __strong typeof(weakSelf) selfOnMain = weakSelf;

            if (! selfOnMain || selfOnMain.groupBackgroundWorkPaused) {
                return;
            }

            [selfOnMain syncGroupsWithTox];
        });
    });
    dispatch_resume(self.groupsMaintenanceTimer);
}

- (NSString *)groupSystemMessageWithFormatKey:(NSString *)key argument:(NSString *)argument
{
    NSString *format = [[NSBundle mainBundle] localizedStringForKey:key value:@"%@" table:nil];

    if (argument.length == 0) {
        return format;
    }

    // REVIEWED (re-review 2026-08-22, KQ-10): `format` is localizedStringForKey: eight lines up —
    // a value that ships inside the binary under a key we choose. The untrusted value is `argument`,
    // which sits in the ARGUMENT position where it belongs. Semgrep runs in generic mode here (the
    // open-source engine has no Objective-C parser) and cannot see that far, so the suppression is
    // pinned to this line with its reason beside it.
    // nosemgrep: khandaq-objc-format-string-from-variable
    return [NSString stringWithFormat:format, argument];
}

- (void)addGroupSystemMessageWithFormatKey:(NSString *)key argument:(NSString *)argument toChat:(OCTChat *)chat
{
    [self addGroupSystemMessageWithFormatKey:key argument:argument payload:nil toChat:chat];
}

/// KHANDAQ (30.11.2026, system rows): a row that names a member, `name` in the place of the template's placeholder, kept
/// with the member's public key in the group as toxcore has it now (nil or empty when it has none), so the app opens
/// that member from the name and nobody else of that name.
- (void)addGroupSystemMessageWithFormatKey:(NSString *)key
                                memberName:(NSString *)name
                           memberPublicKey:(nullable NSString *)publicKey
                                    toChat:(OCTChat *)chat
{
    NSString *payload = name.length > 0
        ? [OCTSubmanagerGroupsImpl groupSystemPayloadWithFormatKey:key names:@[name] publicKeys:@[publicKey ?: @""]]
        : nil;
    [self addGroupSystemMessageWithFormatKey:key argument:name payload:payload toChat:chat];
}

- (void)addGroupSystemMessageWithFormatKey:(NSString *)key
                                  argument:(NSString *)argument
                                   payload:(nullable NSString *)payload
                                    toChat:(OCTChat *)chat
{
    if (! chat || key.length == 0) {
        return;
    }

    if (! [[self.dataSource managerGetRealmManager].settingsStorage groupShowSystemMessages]) {
        return;
    }

    NSString *text = [self groupSystemMessageWithFormatKey:key argument:argument];

    if (text.length == 0) {
        return;
    }

    [[self.dataSource managerGetRealmManager] addGroupSystemMessageWithText:text payload:payload inChat:chat];
}

/// KHANDAQ (30.11.2026, system rows): OCTMessageText.groupSystemPayload of a row made from the template `formatKey`, the
/// names in the order of its arguments, each with the member's public key in the group. A key that is not 64 hex digits
/// is kept empty: that name is drawn as words and opens nobody. nil without a template or a name, or when the two lists
/// differ in length.
+ (nullable NSString *)groupSystemPayloadWithFormatKey:(NSString *)formatKey
                                                 names:(NSArray<NSString *> *)names
                                            publicKeys:(NSArray<NSString *> *)publicKeys
{
    if (formatKey.length == 0 || names.count == 0 || names.count != publicKeys.count) {
        return nil;
    }

    NSCharacterSet *notHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet];
    NSMutableArray<NSDictionary *> *entries = [NSMutableArray arrayWithCapacity:names.count];

    for (NSUInteger index = 0; index < names.count; index++) {
        NSString *name = names[index];
        NSString *key = publicKeys[index];

        if (! [name isKindOfClass:[NSString class]] || name.length == 0) {
            return nil;
        }
        if (! [key isKindOfClass:[NSString class]] || key.length != 64 || [key rangeOfCharacterFromSet:notHex].location != NSNotFound) {
            key = @"";
        }
        [entries addObject:@{ @"name": name, @"key": key.uppercaseString }];
    }

    NSDictionary *payload = @{ @"v": @1, @"format": formatKey, @"names": entries };
    NSData *data = [NSJSONSerialization dataWithJSONObject:payload options:NSJSONWritingSortedKeys error:nil];
    return data ? [[NSString alloc] initWithData:data encoding:NSUTF8StringEncoding] : nil;
}

/**
 * KHANDAQ (names, docs/NAMES.md §9): the name the members list of `chat` gives the member with `pubkeyHex`, as it came
 * (the app cleans it); nil for a key it does not list, or one listed without a name.
 */
- (nullable NSString *)groupRosterPeerNameForChat:(OCTChat *)chat pubkeyHex:(NSString *)pubkeyHex
{
    if (! chat || chat.isInvalidated || pubkeyHex.length != 64) {
        return nil;
    }

    RLMResults *peers = [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
    for (OCTGroupPeer *peer in peers) {
        if (peer.peerPublicKeyHex.length > 0 && [peer.peerPublicKeyHex caseInsensitiveCompare:pubkeyHex] == NSOrderedSame) {
            return peer.peerName.length > 0 ? peer.peerName : nil;
        }
    }
    return nil;
}

// KHANDAQ: resolve a group peer's display name by STABLE pubkey, not the volatile peerId (which NGC
// reuses on leave/rejoin). The pubkey is captured from the still-valid peerId at the callback instant,
// then matched against the roster by pubkey, so a later peer_id reuse can't attach the wrong name.
// Returns nil if no name resolves (caller supplies a "Peer N" fallback).
- (nullable NSString *)groupPeerNameByPubkeyForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                    peerId:(uint32_t)peerId
                                                      chat:(OCTChat *)chat
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *pubkeyHex = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];

    if (chat && pubkeyHex.length > 0) {
        RLMResults *peers = [[self.dataSource managerGetRealmManager] groupPeersForChatUniqueIdentifier:chat.uniqueIdentifier];
        for (OCTGroupPeer *peer in peers) {
            if (peer.peerPublicKeyHex.length > 0 &&
                [peer.peerPublicKeyHex caseInsensitiveCompare:pubkeyHex] == NSOrderedSame) {
                if (peer.peerName.length > 0) {
                    return peer.peerName;
                }
                break;
            }
        }
    }

    // toxcore direct lookup (peerId valid at this instant) as a last resort before the fallback
    NSArray<NSDictionary *> *tpeers = [tox groupPeersForGroupNumber:groupNumber error:nil];
    for (NSDictionary *entry in tpeers) {
        if ([entry[@"peerId"] unsignedIntValue] == peerId) {
            NSString *name = entry[@"name"];
            if (name.length > 0) {
                return name;
            }
            break;
        }
    }
    return nil;
}

// KHANDAQ (audit, round 6): resolve the STABLE key of the peer a packet came from, for freezing it as
// the row's author. Every toxcore group callback hops to the main queue before we run, so the peer id
// can already be gone from toxcore's list by then and the direct lookup answers nothing — the row is
// stored author-less, and an author-less row falls into the LEGACY branch of the 0x42/0x41 gates,
// where any member can retract it. The roster is the second source: its rows are keyed by peer id and
// dropped only by -removeGroupPeersForChat:notInPeerIds: inside refreshPeersForChat (main queue too,
// so it cannot interleave with us). It is consulted ONLY after toxcore came up empty, i.e. when no
// live peer holds that id — a recycled id is by definition known to toxcore and answered above — so
// the roster row can only be the departed original sender. Returns nil when neither source knows the
// id, which needs toxcore to have delivered a packet from a peer it and our roster both already
// forgot; the caller logs that case so it can be counted in the field instead of guessed at.
- (nullable NSString *)groupStableSenderPubkeyHexForGroupNumber:(OCTToxGroupNumber)groupNumber
                                                         peerId:(uint32_t)peerId
                                                           chat:(OCTChat *)chat
{
    NSString *pubkey = [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                     peerId:peerId
                                                                                      error:nil];

    if (pubkey.length > 0) {
        return pubkey;
    }

    if (! chat) {
        return nil;
    }

    OCTGroupPeer *peer = [[self.dataSource managerGetRealmManager] groupPeerForChat:chat peerId:peerId];

    return peer.peerPublicKeyHex.length > 0 ? peer.peerPublicKeyHex : nil;
}

// KHANDAQ (#82/#83): freeze the FILE sender's display name + stable pubkey onto the message at
// receipt, mirroring the text path (resolved by pubkey, not the volatile peerId). Only stamps when
// empty, so a later BEGIN-resume / COMPLETE for the same transfer never overwrites the original
// sender. Without this the file-cell label & reply-quote author were resolved from the volatile
// groupSenderPeerId at render time and drifted to the wrong peer ("Неизвестно"/self) after a restart.
- (void)freezeGroupFileSenderOnMessage:(OCTMessageAbstract *)message
                           groupNumber:(OCTToxGroupNumber)groupNumber
                                peerId:(uint32_t)peerId
                    senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                  chat:(OCTChat *)chat
{
    if (! message.messageFile) {
        return;
    }

    NSString *peerName = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];
    if (peerName.length == 0) {
        peerName = [NSString stringWithFormat:@"Peer %u", peerId];
    }
    // KHANDAQ (audit F-5): prefer the key captured when the packet was delivered. Re-resolving it from
    // the volatile peerId here can stamp the wrong key if the peer number was recycled in between, and
    // that key is now what guards the row against a foreign sender finishing the transfer.
    NSString *pubkey = [senderPublicKeyHex lowercaseString];
    if (pubkey.length == 0) {
        // KHANDAQ (audit, round 6): toxcore first, then the roster — see the resolver's note. A row we
        // leave author-less here is one ANY member can retract via the legacy branch of the 0x42 gate,
        // so it is worth the second lookup. BEGIN and COMPLETE both call this method and it only stamps
        // an empty field, so a transfer whose BEGIN could not resolve still gets stamped at COMPLETE.
        pubkey = [[self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat] lowercaseString];
    }

    if (pubkey.length == 0) {
        OCTLogWarn(@"NGC group file row stored with no author key group=%u peer=%u", groupNumber, peerId);
    }

    [[self.dataSource managerGetRealmManager] updateObject:message.messageFile withBlock:^(OCTMessageFile *file) {
        if (file.groupPeerName.length == 0) {
            file.groupPeerName = peerName;
        }
        if (pubkey.length > 0 && file.groupSenderPubkey.length == 0) {
            file.groupSenderPubkey = pubkey;
        }
    }];
}

// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): the key of the author of a member's file that comes
// live, found as freezeGroupFileSenderOnMessage: above finds it (the packet's, else toxcore's, else the roster's), in
// lower case, before its row is stored: it goes into the write that places the row, where a file of a member hidden here
// stands reads it. nil when no source knows the peer; the freeze after the add logs that case.
- (nullable NSString *)groupFileSenderPubkeyToStore:(nullable NSString *)senderPublicKeyHex
                                        groupNumber:(OCTToxGroupNumber)groupNumber
                                             peerId:(uint32_t)peerId
                                               chat:(OCTChat *)chat
{
    NSString *pubkey = [senderPublicKeyHex lowercaseString];

    if (pubkey.length == 0) {
        pubkey = [[self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat] lowercaseString];
    }

    return pubkey.length > 0 ? pubkey : nil;
}

// KHANDAQ (audit, round 5): freeze the TEXT sender's stable pubkey onto an incoming group row, the
// counterpart of freezeGroupFileSenderOnMessage above. OCTMessageText has no key column of its own and
// this batch adds no schema, so the row-level groupPrivatePeerPubkey carries it — for an INCOMING row
// that field already means "the other peer's stable key" (see its header note), which is the author.
// Only a new row is stamped, so a later touch never re-attributes an existing message.
//
// KHANDAQ (audit, round 6): takes the group/peer/chat too, so that when the key captured at delivery
// is empty it can go through the same two-source resolver the file path uses. A text row has no
// second event to be stamped by later (unlike a file's BEGIN/COMPLETE pair): whatever it is stamped
// with here is final, and staying author-less is what drops it into the legacy branch of the gates.
//
// KHANDAQ (task 48): the key, in lower case, is found before the row is stored and goes into the row's own write
// (-[OCTRealmManager addGroupMessageWithText:...authorKeyHex:]); it was a write of its own after the row. nil when
// neither source knows the peer: the row keeps no key.
- (nullable NSString *)groupTextSenderPubkeyToFreeze:(nullable NSString *)senderPublicKeyHex
                                         groupNumber:(OCTToxGroupNumber)groupNumber
                                              peerId:(uint32_t)peerId
                                                chat:(OCTChat *)chat
{
    NSString *pubkey = [senderPublicKeyHex lowercaseString];

    if (pubkey.length == 0) {
        pubkey = [[self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat] lowercaseString];
    }

    if (pubkey.length == 0) {
        OCTLogWarn(@"NGC group text row stored with no author key group=%u peer=%u", groupNumber, peerId);
        return nil;
    }

    return pubkey;
}

- (NSString *)peerDisplayNameForGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    NSString *name = [self groupPeerNameByPubkeyForGroupNumber:groupNumber peerId:peerId chat:chat];
    if (name.length > 0) {
        return name;
    }
    return [NSString stringWithFormat:@"Peer %u", peerId];
}

#pragma mark - Leave notice (QA live, F11)

+ (NSData *)groupLeaveNoticePacket
{
    return [NSData dataWithBytes:kOCTGroupLeaveNotice length:sizeof(kOCTGroupLeaveNotice)];
}

/// A later version may add bytes after the header; they are not read.
+ (BOOL)isGroupLeaveNoticePacket:(NSData *)data
{
    return data.length >= sizeof(kOCTGroupLeaveNotice)
        && memcmp(data.bytes, kOCTGroupLeaveNotice, sizeof(kOCTGroupLeaveNotice)) == 0;
}

/// A kick, or any exit after the member said it was leaving: the QUIT itself can be lost and end as a timeout.
+ (BOOL)groupExitEndsMembership:(OCTToxGroupExitType)exitType saidItWasLeaving:(BOOL)saidItWasLeaving
{
    return saidItWasLeaving || exitType == OCTToxGroupExitTypeKick;
}

/// What an exit tells the group. A member that said it was leaving was told as gone at its notice, so nothing
/// then, whatever the exit. Without a notice only a kick is told: a bare QUIT is an app that closed.
+ (nullable NSString *)groupExitSystemMessageFormatKey:(OCTToxGroupExitType)exitType
                                      saidItWasLeaving:(BOOL)saidItWasLeaving
{
    if (saidItWasLeaving) {
        return nil;
    }
    return exitType == OCTToxGroupExitTypeKick ? @"group_system_peer_kicked" : nil;
}

/// A notice and a peer are the same member when their keys match, or when either key is unknown.
+ (BOOL)groupLeaveNoticeKey:(nullable NSString *)noticeKey matchesKey:(nullable NSString *)peerKey
{
    if (noticeKey.length == 0 || peerKey.length == 0) {
        return YES;
    }
    return [noticeKey caseInsensitiveCompare:peerKey] == NSOrderedSame;
}

/// Pending: within the window, in which the exit follows (at once, or as the timeout of a lost QUIT).
+ (BOOL)groupLeaveNotice:(NSDictionary *)notice isPendingAt:(NSTimeInterval)now
{
    NSTimeInterval at = [notice[@"at"] doubleValue];
    return now >= at && now - at <= kOCTGroupLeaveNoticeWindowSec;
}

/// A member said it is leaving: it is out of the members at once and the group is told so, once. Its name and
/// key are taken now, while toxcore still has the peer, since refreshing the peers drops its row. The exit that
/// follows, its QUIT or the timeout of a lost one about 54 s later, then adds nothing.
- (void)handleGroupLeaveNoticeWithTox:(OCTTox *)tox groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

    if (chat.uniqueIdentifier.length == 0) {
        OCTLogInfo(@"NGC leave notice received, no chat group=%u peer=%u", groupNumber, peerId);
        return;
    }

    NSString *pubkey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    NSString *displayName = [self peerDisplayNameForGroupNumber:groupNumber peerId:peerId];
    const BOOL news = [self noteGroupLeaveNoticeForChatKey:chat.uniqueIdentifier
                                                    peerId:peerId
                                              publicKeyHex:pubkey
                                                        at:[[NSDate date] timeIntervalSince1970]];
    OCTLogInfo(@"NGC leave notice received group=%u peer=%u news=%d", groupNumber, peerId, news);

    if (news) {
        // It left: if it ever comes back, that join is news again.
        if (pubkey.length > 0) {
            [self forgetAnnouncedJoinForChat:chat pubkeyLower:pubkey.lowercaseString];
        }
        // KHANDAQ (inbox #50): and it is not one of the members kept by key any more. A notice that lapses (the member
        // stayed) lists it again, and the next refresh keeps it again.
        [[self.dataSource managerGetRealmManager] forgetGroupMemberWithPublicKeyHex:pubkey forChat:chat];
        // KHANDAQ (PRS-02, 12.5): and what it asked goes with its row.
        if (pubkey.length > 0) {
            [[self onlineSeenMembers] memberWithKey:pubkey goneFromChat:chat.uniqueIdentifier];
        }
        // KHANDAQ (GRP-31, rule 23): nor of their leave.
        if ([self writesGroupPeerLinesInChat:chat]) {
            [self addGroupSystemMessageWithFormatKey:@"group_system_peer_left" memberName:displayName memberPublicKey:pubkey toChat:chat];
        }
        [self scheduleGroupLeaveNoticeLapseForChatKey:chat.uniqueIdentifier groupNumber:groupNumber];
    }

    [self refreshPeersForChat:chat];
}

/// A notice that no exit follows in its window lapses (the member said it was leaving and stayed): the member is
/// shown again if toxcore still has it. Refreshed on the main queue, as the periodic group sync is.
- (void)scheduleGroupLeaveNoticeLapseForChatKey:(NSString *)chatKey groupNumber:(OCTToxGroupNumber)groupNumber
{
    __weak typeof(self) weakSelf = self;
    dispatch_time_t lapse = dispatch_time(DISPATCH_TIME_NOW, (int64_t)((kOCTGroupLeaveNoticeWindowSec + 1.0) * NSEC_PER_SEC));

    dispatch_after(lapse, dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self || self.groupBackgroundWorkPaused) {
            return;
        }

        OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];

        if ([chat.uniqueIdentifier isEqualToString:chatKey]) {
            [self refreshPeersForChat:chat];
        }
    });
}

/// KHANDAQ (inbox #50): made on first use, so it works on a submanager that was never configured.
- (NSMutableDictionary<NSString *, NSString *> *)groupListedPeerKeyStore
{
    @synchronized(self) {
        if (! self.groupListedPeerKeys) {
            self.groupListedPeerKeys = [NSMutableDictionary dictionary];
        }
        return self.groupListedPeerKeys;
    }
}

- (void)noteListedGroupPeerKey:(nullable NSString *)publicKeyHex forChatKey:(NSString *)chatKey peerId:(uint32_t)peerId
{
    if (chatKey.length == 0 || publicKeyHex.length != 64) {
        return;
    }
    NSMutableDictionary<NSString *, NSString *> *store = [self groupListedPeerKeyStore];
    @synchronized(store) {
        store[[self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId]] = publicKeyHex.lowercaseString;
    }
}

- (nullable NSString *)listedGroupPeerKeyForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId
{
    if (chatKey.length == 0) {
        return nil;
    }
    NSMutableDictionary<NSString *, NSString *> *store = [self groupListedPeerKeyStore];
    @synchronized(store) {
        return store[[self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId]];
    }
}

/// KHANDAQ (inbox #50, 29.11.2026): made on first use, as the store of the listed keys.
- (NSMutableDictionary<NSString *, NSNumber *> *)groupRemovedPeerKeyStore
{
    @synchronized(self) {
        if (! self.groupRemovedPeerKeys) {
            self.groupRemovedPeerKeys = [NSMutableDictionary dictionary];
        }
        return self.groupRemovedPeerKeys;
    }
}

- (NSString *)groupRemovedPeerKeyForChatKey:(NSString *)chatKey publicKeyHex:(NSString *)publicKeyHex
{
    return [NSString stringWithFormat:@"%@:%@", chatKey, publicKeyHex.lowercaseString];
}

/// We removed the member on this id: it is out of the members until its key joins the group again. Neither the key
/// the id was listed with nor a notice of the id goes to the next peer toxcore gives it to (the lowest free one), so
/// the exit toxcore reports on it is that peer's.
- (void)noteGroupPeerRemovedForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId publicKeyHex:(nullable NSString *)publicKeyHex
{
    if (chatKey.length == 0) {
        return;
    }
    if (publicKeyHex.length == 64) {
        NSMutableDictionary<NSString *, NSNumber *> *removed = [self groupRemovedPeerKeyStore];
        @synchronized(removed) {
            removed[[self groupRemovedPeerKeyForChatKey:chatKey publicKeyHex:publicKeyHex]] = @([[NSDate date] timeIntervalSince1970]);
        }
    }
    NSMutableDictionary<NSString *, NSString *> *listed = [self groupListedPeerKeyStore];
    @synchronized(listed) {
        [listed removeObjectForKey:[self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId]];
    }
    [self forgetGroupLeaveNoticeForChatKey:chatKey peerId:peerId];
}

- (BOOL)isGroupPeerRemovedForChatKey:(NSString *)chatKey publicKeyHex:(nullable NSString *)publicKeyHex
{
    if (chatKey.length == 0 || publicKeyHex.length == 0) {
        return NO;
    }
    NSMutableDictionary<NSString *, NSNumber *> *removed = [self groupRemovedPeerKeyStore];
    @synchronized(removed) {
        return removed[[self groupRemovedPeerKeyForChatKey:chatKey publicKeyHex:publicKeyHex]] != nil;
    }
}

/// Whether a live text at `now` ends a mark made at `at`: 10 s or more after it, or before it (a clock moved back).
+ (BOOL)groupMarkAt:(NSTimeInterval)at endsOnLiveTextAt:(NSTimeInterval)now
{
    return now < at || now - at >= kOCTGroupLiveTextAfterMarkSec;
}

/// KHANDAQ (inbox #105, docs/MEMBERS.md "When a gone key is back"): a live text, public or private, came from the key
/// on this id. Its marks, our removal of it and a leave notice of it still pending, end when the text comes 10 s or
/// more after each: before, it is what toxcore still hands over of a peer that went. YES when a mark ended and none is
/// left, so the key is back. A join ended them alone, and a member whose join this device missed stayed out of the
/// members though its texts came in. The notice stays on record as ended ("back"): an exit after it is still a leave,
/// and marks the key anew.
- (BOOL)endGroupMarksOnLiveTextForChatKey:(NSString *)chatKey
                                   peerId:(uint32_t)peerId
                             publicKeyHex:(nullable NSString *)publicKeyHex
                                       at:(NSTimeInterval)now
{
    if (chatKey.length == 0 || publicKeyHex.length == 0) {
        return NO;
    }
    NSString *removedKey = [self groupRemovedPeerKeyForChatKey:chatKey publicKeyHex:publicKeyHex];
    NSString *noticeKey = [self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId];
    NSMutableDictionary<NSString *, NSNumber *> *removed = [self groupRemovedPeerKeyStore];
    NSMutableDictionary<NSString *, NSDictionary *> *notices = [self groupLeaveNoticeStore];
    NSNumber *removedAt = nil;
    @synchronized(removed) {
        removedAt = removed[removedKey];
    }
    NSDictionary *notice = nil;
    @synchronized(notices) {
        NSDictionary *pending = notices[noticeKey];
        if (pending
                && ! [pending[@"back"] boolValue]
                && [OCTSubmanagerGroupsImpl groupLeaveNotice:pending isPendingAt:now]
                && [OCTSubmanagerGroupsImpl groupLeaveNoticeKey:pending[@"pubkey"] matchesKey:publicKeyHex]) {
            notice = pending;
        }
    }
    if (! removedAt && ! notice) {
        return NO;
    }
    if ((removedAt && ! [OCTSubmanagerGroupsImpl groupMarkAt:removedAt.doubleValue endsOnLiveTextAt:now])
            || (notice && ! [OCTSubmanagerGroupsImpl groupMarkAt:[notice[@"at"] doubleValue] endsOnLiveTextAt:now])) {
        return NO;
    }
    // Only the marks read above: one made since is newer than this text.
    if (removedAt) {
        @synchronized(removed) {
            if ([removed[removedKey] isEqualToNumber:removedAt]) {
                [removed removeObjectForKey:removedKey];
            }
        }
    }
    if (notice) {
        @synchronized(notices) {
            if (notices[noticeKey] == notice) {
                NSMutableDictionary *ended = [notice mutableCopy];
                ended[@"back"] = @YES;
                notices[noticeKey] = [ended copy];
            }
        }
    }
    return YES;
}

/// The live text of a member in `chat`: when it ends the mark that kept its key out, the members are read again and it
/// is among them.
- (void)noteGroupLiveTextInChat:(OCTChat *)chat peerId:(uint32_t)peerId publicKeyHex:(nullable NSString *)publicKeyHex
{
    if (! chat || publicKeyHex.length != 64) {
        return;
    }
    if (! [self endGroupMarksOnLiveTextForChatKey:chat.uniqueIdentifier
                                           peerId:peerId
                                     publicKeyHex:publicKeyHex
                                               at:[[NSDate date] timeIntervalSince1970]]) {
        return;
    }
    OCTLogInfo(@"NGC group live text ended the mark of a member, it is back peer=%u", peerId);
    [self refreshPeersForChat:chat];
}

/// Made on first use as well as in -configure, so the notices work on a submanager that was never configured.
- (NSMutableDictionary<NSString *, NSDictionary *> *)groupLeaveNoticeStore
{
    @synchronized(self) {
        if (! self.groupLeaveNotices) {
            self.groupLeaveNotices = [NSMutableDictionary dictionary];
        }
        return self.groupLeaveNotices;
    }
}

- (NSString *)groupLeaveNoticeKeyForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId
{
    return [NSString stringWithFormat:@"%@:%u", chatKey, peerId];
}

/// Notes that the member on this id said it is leaving. YES when that is news: no notice of the same member is
/// pending. A repeated notice keeps the first time, so it cannot stretch the window; notices that lapsed go.
- (BOOL)noteGroupLeaveNoticeForChatKey:(NSString *)chatKey
                                peerId:(uint32_t)peerId
                          publicKeyHex:(nullable NSString *)publicKeyHex
                                    at:(NSTimeInterval)now
{
    if (chatKey.length == 0) {
        return NO;
    }
    NSString *key = [self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId];
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        for (NSString *other in [store allKeys]) {
            if (! [OCTSubmanagerGroupsImpl groupLeaveNotice:store[other] isPendingAt:now]) {
                [store removeObjectForKey:other];
            }
        }
        NSDictionary *pending = store[key];
        // KHANDAQ (inbox #105): a notice that a live text ended is no notice pending: a new one is news.
        if (pending && ! [pending[@"back"] boolValue]
                && [OCTSubmanagerGroupsImpl groupLeaveNoticeKey:pending[@"pubkey"] matchesKey:publicKeyHex]) {
            return NO;
        }
        store[key] = @{
            @"at": @(now),
            @"pubkey": publicKeyHex ?: @"",
        };
        return YES;
    }
}

/// Whether the member on this id said it is leaving and its notice is pending: it is out of the members at once,
/// though toxcore lists it until its exit. A member that toxcore gave the id to later has another key, and is not.
/// KHANDAQ (inbox #50, 29.11.2026): and a member we removed, by its key, until it joins again.
- (BOOL)isGroupPeerLeavingForChatKey:(NSString *)chatKey
                              peerId:(uint32_t)peerId
                        publicKeyHex:(nullable NSString *)publicKeyHex
                                  at:(NSTimeInterval)now
{
    if (chatKey.length == 0) {
        return NO;
    }
    if ([self isGroupPeerRemovedForChatKey:chatKey publicKeyHex:publicKeyHex]) {
        return YES;
    }
    NSDictionary *notice = nil;
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        notice = store[[self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId]];
    }
    return notice != nil
        && ! [notice[@"back"] boolValue]
        && [OCTSubmanagerGroupsImpl groupLeaveNotice:notice isPendingAt:now]
        && [OCTSubmanagerGroupsImpl groupLeaveNoticeKey:notice[@"pubkey"] matchesKey:publicKeyHex];
}

/// Whether any notice of the chat is on record, pending or not, or any member we removed there: the cheap test
/// before any key is read.
- (BOOL)hasGroupLeaveNoticesForChatKey:(NSString *)chatKey
{
    if (chatKey.length == 0) {
        return NO;
    }
    NSString *prefix = [chatKey stringByAppendingString:@":"];
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        for (NSString *key in store) {
            if ([key hasPrefix:prefix]) {
                return YES;
            }
        }
    }
    NSMutableDictionary<NSString *, NSNumber *> *removed = [self groupRemovedPeerKeyStore];
    @synchronized(removed) {
        for (NSString *key in removed) {
            if ([key hasPrefix:prefix]) {
                return YES;
            }
        }
    }
    return NO;
}

/// Whether the member on this id said it was leaving within the window. Used up either way, so a later exit
/// of the same id (it came back and closed the app) is not a leave.
- (BOOL)takeGroupLeaveNoticeForChatKey:(NSString *)chatKey
                                peerId:(uint32_t)peerId
                                    at:(NSTimeInterval)now
                          publicKeyHex:(NSString *_Nullable *_Nullable)publicKeyHex
{
    if (chatKey.length == 0) {
        return NO;
    }
    NSDictionary *notice = nil;
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        NSString *key = [self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId];
        notice = store[key];
        [store removeObjectForKey:key];
    }
    if (! notice || ! [OCTSubmanagerGroupsImpl groupLeaveNotice:notice isPendingAt:now]) {
        return NO;
    }
    if (publicKeyHex) {
        *publicKeyHex = notice[@"pubkey"];
    }
    return YES;
}

- (void)forgetGroupLeaveNoticeForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId
{
    if (chatKey.length == 0) {
        return;
    }
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        [store removeObjectForKey:[self groupLeaveNoticeKeyForChatKey:chatKey peerId:peerId]];
    }
}

/// A join of the key: the member is in the group again, on whatever id it has now, whether it said it was leaving or
/// we removed it.
- (void)forgetGroupLeaveNoticesForChatKey:(NSString *)chatKey publicKeyHex:(nullable NSString *)publicKeyHex
{
    if (chatKey.length == 0 || publicKeyHex.length == 0) {
        return;
    }
    NSString *prefix = [chatKey stringByAppendingString:@":"];
    NSMutableDictionary<NSString *, NSDictionary *> *store = [self groupLeaveNoticeStore];
    @synchronized(store) {
        for (NSString *key in [store allKeys]) {
            NSString *noticeKey = store[key][@"pubkey"];

            if ([key hasPrefix:prefix] && noticeKey.length > 0
                    && [noticeKey caseInsensitiveCompare:publicKeyHex] == NSOrderedSame) {
                [store removeObjectForKey:key];
            }
        }
    }
    NSMutableDictionary<NSString *, NSNumber *> *removed = [self groupRemovedPeerKeyStore];
    @synchronized(removed) {
        [removed removeObjectForKey:[self groupRemovedPeerKeyForChatKey:chatKey publicKeyHex:publicKeyHex]];
    }
}

/// The member left: a later join of its key is announced again (the join announces a key once per chat).
- (void)forgetAnnouncedJoinForChat:(OCTChat *)chat pubkeyLower:(NSString *)pubkeyLower
{
    if (chat.uniqueIdentifier.length == 0 || pubkeyLower.length == 0) {
        return;
    }
    [self.groupAnnouncedJoinPubkeys removeObject:[NSString stringWithFormat:@"%@:%@", chat.uniqueIdentifier, pubkeyLower]];
    NSString *key = [self persistentAnnouncedJoinsKeyForChat:chat];
    NSArray *existing = [OCTProfileDefaults arrayForKey:key];
    if (! [existing containsObject:pubkeyLower]) {
        return;
    }
    NSMutableArray *updated = [existing mutableCopy];
    [updated removeObject:pubkeyLower];
    [OCTProfileDefaults setObject:updated forKey:key];
}

#pragma mark - Deferred leave (QA live, F11)

- (void)leavePendingGroupsNow
{
    [self completePendingGroupLeaves:[self.pendingGroupLeaves allEntries] event:@"flushed"];
}

/// The group callbacks drop what toxcore reports of a group being left: no UI, rows, notifications, receipts or
/// answers. That is a group whose leave is pending, and one just left until the main queue has run what toxcore
/// reported of it before deleting it, the iterate after tox_group_leave included (the group callbacks reach the main
/// queue in their order). Code that is not a callback checks the pending leaves alone: when it runs, a group just
/// left is deleted, and its number may already be the group joined again.
- (BOOL)isGroupNumberBeingLeft:(OCTToxGroupNumber)groupNumber
{
    if ([self.pendingGroupLeaves containsGroupNumber:groupNumber]) {
        return YES;
    }

    NSCountedSet<NSNumber *> *drains = self.pendingGroupLeaveDrains;

    @synchronized(drains) {
        return [drains countForObject:@(groupNumber)] > 0;
    }
}

/// The clock of the pending leaves: the uptime, which dispatch_after counts in too, so that a change of the wall
/// clock moves no leave. It is never stored.
- (NSTimeInterval)pendingGroupLeaveClock
{
    return [NSProcessInfo processInfo].systemUptime;
}

/// Main queue: the leave notice of the group was queued, so its tox_group_leave waits for the resends.
- (void)recordPendingGroupLeaveOfGroupNumber:(OCTToxGroupNumber)groupNumber
                                   chatIdHex:(NSString *)chatIdHex
                                 partMessage:(NSString *)partMessage
{
    [self.pendingGroupLeaves recordLeaveOfGroupNumber:groupNumber
                                            chatIdHex:chatIdHex
                                          partMessage:partMessage
                                                   at:[self pendingGroupLeaveClock]];
    OCTLogInfo(@"NGC pending leave recorded group=%u in=%.0fs", groupNumber, [OCTGroupPendingLeaves delay]);

    [self storePendingGroupLeaves];
    [self pendingGroupLeavesDidChange];
}

/// Main queue: a leave made while the network is held (docs/NETWORK.md, after rule 52). toxcore lets go of a group only
/// in its loop, which does not run then, and saves the group meanwhile: the leave stays recorded, so that the group is
/// gone for the app, and stored by its chat id, so that the first start whose network runs leaves the group
/// (-leaveGroupsOfStoredPendingLeaves) and the save never brings it back. Nothing is due while the network is held
/// (-completePendingGroupLeaves:event:), so no check is scheduled and no background time asked for.
- (void)recordHeldGroupLeaveOfGroupNumber:(OCTToxGroupNumber)groupNumber chatIdHex:(NSString *)chatIdHex
{
    [self.pendingGroupLeaves recordLeaveOfGroupNumber:groupNumber
                                            chatIdHex:chatIdHex
                                          partMessage:nil
                                                   at:[self pendingGroupLeaveClock]];
    OCTLogInfo(@"NGC leave while the network is held group=%u: kept for a start whose network runs", groupNumber);

    [self storePendingGroupLeaves];
}

/// On the tox queue: the leave itself, when it is due, at a flush, at the start or before a rejoin. A group is left
/// only while its number still holds its chat id; the chat id is never looked for under another number, which may be
/// the group joined again. toxcore deletes the groups on the iterate run here, so a save after this has them no more,
/// and their numbers stay "being left" until the main queue has run what that iterate and the ones before it queued.
- (NSUInteger)leaveGroupsOfPendingLeaves:(NSArray<OCTGroupPendingLeave *> *)entries
                                   event:(NSString *)event
                                   onTox:(OCTTox *)tox
{
    NSMutableArray<NSNumber *> *leftGroupNumbers = [NSMutableArray array];

    for (OCTGroupPendingLeave *entry in entries) {
        NSString *chatIdHex = [tox groupChatIdHexForGroupNumber:entry.groupNumber error:nil];
        const BOOL sameGroup = chatIdHex.length > 0 && [chatIdHex caseInsensitiveCompare:entry.chatIdHex] == NSOrderedSame;

        if (sameGroup) {
            [self beginPendingGroupLeaveDrainForGroupNumber:entry.groupNumber];
        }

        const BOOL left = sameGroup && [tox groupLeaveWithGroupNumber:entry.groupNumber
                                                          partMessage:entry.partMessage
                                                                error:nil];
        OCTLogInfo(@"NGC pending leave %@ group=%u sameGroup=%d left=%d", event, entry.groupNumber, sameGroup, left);

        if (sameGroup) {
            [leftGroupNumbers addObject:@(entry.groupNumber)];
        }
    }

    if (leftGroupNumbers.count == 0) {
        return 0;
    }

    [tox iterateOnce];

    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        for (NSNumber *groupNumber in leftGroupNumbers) {
            [self endPendingGroupLeaveDrainForGroupNumber:groupNumber.unsignedIntValue];
        }
    });

    return leftGroupNumbers.count;
}

- (void)beginPendingGroupLeaveDrainForGroupNumber:(OCTToxGroupNumber)groupNumber
{
    NSCountedSet<NSNumber *> *drains = self.pendingGroupLeaveDrains;

    @synchronized(drains) {
        [drains addObject:@(groupNumber)];
    }
}

- (void)endPendingGroupLeaveDrainForGroupNumber:(OCTToxGroupNumber)groupNumber
{
    NSCountedSet<NSNumber *> *drains = self.pendingGroupLeaveDrains;

    @synchronized(drains) {
        [drains removeObject:@(groupNumber)];
    }
}

/// Drops these leaves and writes what is still pending to the profile. Any queue.
- (void)removePendingGroupLeaves:(NSArray<OCTGroupPendingLeave *> *)entries
{
    for (OCTGroupPendingLeave *entry in entries) {
        [self.pendingGroupLeaves removeEntry:entry];
    }

    [self storePendingGroupLeaves];
}

/// Main queue: the due-path, also run at once for every leave at a flush. The groups are left and deleted, the
/// profile is saved without them, and only then do their chat ids leave the stored list: a stop between the two
/// leaves them again at the next start, and never brings one back.
- (void)completePendingGroupLeaves:(NSArray<OCTGroupPendingLeave *> *)entries event:(NSString *)event
{
    if (entries.count == 0) {
        return;
    }

    // KHANDAQ (NET-02, docs/NETWORK.md after rule 52): while the network is held toxcore deletes no group, its loop does
    // not run, so the save would still hold these: they stay recorded and stored for the first start whose network runs.
    if ([self toxInstance].networkHeld) {
        OCTLogInfo(@"NGC pending leave %@ while the network is held: kept for a start whose network runs", event);
        return;
    }

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        [self leaveGroupsOfPendingLeaves:entries event:event onTox:tox];
    }];

    [self.dataSource managerSaveTox];
    [self removePendingGroupLeaves:entries];
    [self pendingGroupLeavesDidChange];
    // KHANDAQ (0.2.69, group message wakes): toxcore has these groups no more, whether or not their chats are kept.
    [self scheduleGroupWakeBroadcast];
}

/// On the tox queue, right before a join of this chat id (by the ID or a link, an invite, a stuck instance). toxcore
/// still has the instance whose leave is pending: a join by the ID fails on it, and an invite makes a second instance
/// next to it. Its leave is dropped, so that no due-path runs against the new instance, and it is left now, without a
/// new notice; toxcore deletes it before the caller joins. Its chat id leaves the stored list at once, before any
/// save: the group is joined again, and a start that found the id would leave the new instance. Returns the leaves
/// dropped: the caller then runs -pendingGroupLeavesDidChange on the main queue.
- (NSArray<OCTGroupPendingLeave *> *)leavePendingGroupsBeforeRejoinOfChatIdHex:(NSString *)chatIdHex onTox:(OCTTox *)tox
{
    NSArray<OCTGroupPendingLeave *> *entries = [self.pendingGroupLeaves entriesForChatIdHex:chatIdHex];

    if (entries.count > 0) {
        [self leaveGroupsOfPendingLeaves:entries event:@"cancelled by rejoin" onTox:tox];
        [self removePendingGroupLeaves:entries];
    }

    return entries;
}

/// At the start, before anything lists the groups: the leaves that were pending when the app stopped (it was killed,
/// it crashed, its background time ran out) saved the profile with their groups in it. They are left now, without a
/// notice, which could reach no one now, and toxcore deletes them on the iterate run with that.
- (void)leaveGroupsOfStoredPendingLeaves
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSArray<NSString *> *chatIdHexes = [OCTGroupPendingLeaves chatIdHexesFromSerialized:[realmManager ngcValueForKey:kOCTGroupPendingLeavesStoreKey]];

    if (chatIdHexes.count == 0) {
        return;
    }

    __block BOOL held = NO;

    [self performSyncOnToxQueue:^(OCTTox *tox) {
        NSMutableArray<OCTGroupPendingLeave *> *entries = [NSMutableArray array];

        for (NSString *chatIdHex in chatIdHexes) {
            OCTToxGroupNumber groupNumber = [self groupNumberInToxForChatIdHex:chatIdHex onTox:tox];

            if (groupNumber == kOCTToxGroupNumberFailure) {
                OCTLogInfo(@"NGC pending leave startup: the group is not in the profile");
                continue;
            }

            [entries addObject:[[OCTGroupPendingLeave alloc] initWithGroupNumber:groupNumber
                                                                       chatIdHex:chatIdHex
                                                                     partMessage:nil
                                                                           dueAt:0]];
        }

        // KHANDAQ (NET-02, docs/NETWORK.md after rule 52): a start whose network is held deletes no group (toxcore's loop
        // does not run): the leaves stay recorded, so that their groups are gone for the app, and stored, for the first
        // start whose network runs.
        if (tox.networkHeld) {
            held = YES;

            for (OCTGroupPendingLeave *entry in entries) {
                [self.pendingGroupLeaves recordLeaveOfGroupNumber:entry.groupNumber
                                                        chatIdHex:entry.chatIdHex
                                                      partMessage:nil
                                                               at:[self pendingGroupLeaveClock]];
            }
            return;
        }

        [self leaveGroupsOfPendingLeaves:entries event:@"startup" onTox:tox];
    }];

    if (held) {
        OCTLogInfo(@"NGC pending leave startup while the network is held: %lu kept for a start whose network runs",
                   (unsigned long)self.pendingGroupLeaves.count);
        // Only the chat ids of groups the profile has stay stored.
        [self storePendingGroupLeaves];
        return;
    }

    // The profile is saved without the groups first, and only then is the list cleared (nothing is pending this
    // early): a stop between the two leaves them again at the next start.
    [self.dataSource managerSaveTox];
    [self storePendingGroupLeaves];
}

/// The chat ids of the pending leaves, in the profile: written when a leave is recorded and when one is done.
- (void)storePendingGroupLeaves
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (realmManager && ! [realmManager setNgcValue:[self.pendingGroupLeaves serializedChatIds] forKey:kOCTGroupPendingLeavesStoreKey]) {
        OCTLogWarn(@"NGC pending leave list not stored");
    }
}

/// After a leave was recorded or done: the background task and the due check follow. Main queue.
- (void)pendingGroupLeavesDidChange
{
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self pendingGroupLeavesDidChange];
        });
        return;
    }

    [self updatePendingGroupLeaveBackgroundTask];
    [self schedulePendingGroupLeaveCheck];
}

/// One check, at the earliest due leave; scheduling again replaces it.
- (void)schedulePendingGroupLeaveCheck
{
    const NSUInteger generation = ++self.pendingGroupLeaveCheckGeneration;

    if (self.pendingGroupLeaves.count == 0) {
        return;
    }

    const NSTimeInterval delay = MAX([self.pendingGroupLeaves nextDueAt] - [self pendingGroupLeaveClock], 0.0);
    __weak typeof(self) weakSelf = self;

    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (self && self.pendingGroupLeaveCheckGeneration == generation) {
            [self leaveDuePendingGroups];
        }
    });
}

- (void)leaveDuePendingGroups
{
    NSArray<OCTGroupPendingLeave *> *due = [self.pendingGroupLeaves dueEntriesAt:[self pendingGroupLeaveClock]];

    if (due.count == 0) {
        [self schedulePendingGroupLeaveCheck];
        return;
    }

    [self completePendingGroupLeaves:due event:@"due"];
}

/// iOS: a background task is held while a leave is pending, so that a leave made just before the app went to the
/// background is still done. When the system ends that time first, the groups are left at once. Main queue.
- (void)updatePendingGroupLeaveBackgroundTask
{
#if TARGET_OS_IPHONE
    UIApplication *application = [UIApplication sharedApplication];

    if (self.pendingGroupLeaves.count == 0) {
        if (self.pendingGroupLeaveBackgroundTask != UIBackgroundTaskInvalid) {
            [application endBackgroundTask:self.pendingGroupLeaveBackgroundTask];
            self.pendingGroupLeaveBackgroundTask = UIBackgroundTaskInvalid;
        }
        return;
    }

    if (self.pendingGroupLeaveBackgroundTask != UIBackgroundTaskInvalid) {
        return;
    }

    __weak typeof(self) weakSelf = self;

    self.pendingGroupLeaveBackgroundTask = [application beginBackgroundTaskWithName:@"NGC pending leave" expirationHandler:^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        [self completePendingGroupLeaves:[self.pendingGroupLeaves allEntries] event:@"flushed, background time ended"];

        // Ended above once nothing is pending; never left running past its expiry.
        if (self.pendingGroupLeaveBackgroundTask != UIBackgroundTaskInvalid) {
            [application endBackgroundTask:self.pendingGroupLeaveBackgroundTask];
            self.pendingGroupLeaveBackgroundTask = UIBackgroundTaskInvalid;
        }
    }];
#endif
}

#pragma mark - Reconnect noise & send precheck

- (NSString *)groupPeerEventKeyForChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    return [NSString stringWithFormat:@"%@:%u", chat.uniqueIdentifier, peerId];
}

- (void)markGroupPeerReconnectSuppressForChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    NSTimeInterval until = [[NSDate date] timeIntervalSince1970] + kOCTGroupReconnectSuppressSec;
    self.groupPeerReconnectSuppressUntil[[self groupPeerEventKeyForChat:chat peerId:peerId]] = @(until);
}

// KHANDAQ (#87): a PERSISTENT record of every pubkey we've already processed a join for in a chat.
// The peer-row table (used by the peerKnownBefore check) is pruned by refreshPeersForChat whenever a
// volatile NGC peer_id drops from toxcore's list on a flap, so a long-time member who merely
// reconnects looked "new" again and re-announced "joined" — endlessly. This store is never pruned and
// survives app restarts, so a join is announced exactly once per pubkey per chat.
- (NSString *)persistentAnnouncedJoinsKeyForChat:(OCTChat *)chat
{
    return [@"KhandaqAnnouncedJoins:" stringByAppendingString:chat.uniqueIdentifier ?: @""];
}

- (BOOL)hasPersistentlyAnnouncedJoinForChat:(OCTChat *)chat pubkeyLower:(NSString *)pubkeyLower
{
    if (chat.uniqueIdentifier.length == 0 || pubkeyLower.length == 0) {
        return NO;
    }
    NSArray *arr = [OCTProfileDefaults arrayForKey:[self persistentAnnouncedJoinsKeyForChat:chat]];
    return arr != nil && [arr containsObject:pubkeyLower];
}

- (void)markPersistentlyAnnouncedJoinForChat:(OCTChat *)chat pubkeyLower:(NSString *)pubkeyLower
{
    if (chat.uniqueIdentifier.length == 0 || pubkeyLower.length == 0) {
        return;
    }
    NSString *key = [self persistentAnnouncedJoinsKeyForChat:chat];
    NSArray *existing = [OCTProfileDefaults arrayForKey:key];
    if ([existing containsObject:pubkeyLower]) {
        return;
    }
    NSMutableArray *updated = existing ? [existing mutableCopy] : [NSMutableArray array];
    [updated addObject:pubkeyLower];
    if (updated.count > 512) {
        [updated removeObjectsInRange:NSMakeRange(0, updated.count - 512)];
    }
    [OCTProfileDefaults setObject:updated forKey:key];
}

- (BOOL)shouldSuppressGroupPeerEventForChat:(OCTChat *)chat peerId:(uint32_t)peerId
{
    NSString *key = [self groupPeerEventKeyForChat:chat peerId:peerId];
    NSNumber *until = self.groupPeerReconnectSuppressUntil[key];

    if (! until) {
        return NO;
    }

    if ([[NSDate date] timeIntervalSince1970] > until.doubleValue) {
        [self.groupPeerReconnectSuppressUntil removeObjectForKey:key];
        return NO;
    }

    return YES;
}

- (BOOL)precheckCanSendInChat:(OCTChat *)chat error:(NSError **)error
{
    if ([self selfRoleInChat:chat] == OCTToxGroupRoleObserver) {
        if (error) {
            *error = [NSError errorWithDomain:kOCTSubmanagerGroupsErrorDomain
                                         code:OCTSubmanagerGroupsErrorObserverCannotSend
                                     userInfo:nil];
        }
        return NO;
    }

    return YES;
}

- (NSString *)localizedPrivacyNameForState:(OCTToxGroupPrivacyState)privacyState
{
    NSString *key = privacyState == OCTToxGroupPrivacyStatePrivate
        ? @"group_system_privacy_private"
        : @"group_system_privacy_public";
    return [[NSBundle mainBundle] localizedStringForKey:key value:key table:nil];
}

#pragma mark - KHANDAQ (GRP-16) the topics of a group (docs/DESIGN-group-topics.md 12.3 and 12.5)

- (OCTForumTopics *)forumTopics
{
    if (! _forumTopics) {
        _forumTopics = [[OCTForumTopics alloc] initWithPlatform:self];
    }
    return _forumTopics;
}

/// Rule 9: the row of the history that a verdict of OCTNgcSignedHistory proves names its author now, and an event in it
/// is read again, by the role toxcore gives the author at this moment. Only words that open as an event cost a query,
/// of the rows of their id.
- (void)takeForumTopicEventOfVerdictInGroupId:(NSString *)groupId
                                    messageId:(NSData *)messageId
                                 authorKeyHex:(NSString *)authorKeyHex
                                         text:(nullable NSString *)text
{
    if (! [text hasPrefix:kOCTForumTopicEventPrefix] || messageId.length != 4 || ! [OCTGroupPhoto isChatId:groupId]
        || ! [OCTGroupPhoto isChatId:authorKeyHex]) {
        return;
    }
    const uint8_t *bytes = messageId.bytes;
    const uint32_t messageNumber = ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8)
                                   | (uint32_t)bytes[3];
    // An id of 0 is no id, as -proveRelayedGroupTextInChat:... has it.
    if (messageNumber == 0) {
        return;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:groupId];
    if (chat == nil || chat.isInvalidated) {
        return;
    }
    // The rows of the id alone, as -proveRelayedGroupTextInChat:... reads them, and of those the one of these words and
    // this author (-[OCTRealmManager firstRowOfPredicate:withText:senderName:authorKeyHex:]).
    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND groupHistorySync == YES AND groupSystemMessage == NO"
                              @" AND groupPrivateMessage == NO AND forumTopicTaken == NO AND messageText != nil"
                              @" AND messageText.messageId == %d",
                              chat.uniqueIdentifier, (OCTToxMessageId)messageNumber];
    OCTMessageAbstract *row = [realmManager firstRowOfPredicate:predicate
                                                       withText:text
                                                     senderName:nil
                                                   authorKeyHex:authorKeyHex];
    [self.forumTopics takeEventOfRow:row inChat:chat own:NO];
}

#pragma mark OCTForumTopicsPlatform

- (int64_t)forumTopicNowMs
{
    return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

- (int64_t)forumTopicGroupNumberOfChatId:(NSString *)chatId
{
    return [self groupPhotoGroupNumberOfChatId:chatId];
}

- (NSInteger)forumTopicSelfRole:(uint32_t)groupNumber
{
    return [self groupPhotoSelfRole:groupNumber];
}

- (nullable NSString *)forumTopicSelfKey:(uint32_t)groupNumber
{
    NSString *key = [self groupPhotoSelfKey:groupNumber];
    return [OCTGroupPhoto isChatId:key] ? key : nil;
}

- (NSInteger)forumTopicRoleOfKey:(NSString *)key group:(uint32_t)groupNumber
{
    // A member toxcore has confirmed and reaches now (-groupPhotoPeerOfKey:group:): one it lists again, unconfirmed,
    // has the role of a member until toxcore confirms them.
    const int64_t peerId = [self groupPhotoPeerOfKey:key.uppercaseString group:groupNumber];
    return peerId < 0 ? -1 : [self groupPhotoRoleOfPeer:(uint32_t)peerId group:groupNumber];
}

- (nullable NSString *)forumTopicAuthorKeyOfRow:(OCTMessageAbstract *)row
{
    return kqGroupTextRowAuthorKey(row);
}

- (BOOL)forumTopicRowNamesItsAuthor:(OCTMessageAbstract *)row inChat:(OCTChat *)chat
{
    return [self isGroupMessageAttributable:row inChat:chat];
}

- (nullable OCTForumTopicOffer *)forumTopicOffer:(OCTForumTopicHeld *)topic
                                         topicId:(NSString *)topicId
                                          chatId:(NSString *)chatId
                                      markingRow:(OCTMessageAbstract *)row
{
    OCTForumTopicOffer *offer = [[self.dataSource managerGetRealmManager] offerForumTopic:topic
                                                                                 topicId:topicId
                                                                                 groupId:chatId
                                                                              markingRow:row];
    if (offer != nil && [OCTSubmanagerGroupsImpl forumTopicOfferChangedHeld:offer]) {
        [self postForumTopicsChangedOfGroupId:chatId];
    }
    return offer;
}

- (int64_t)forumTopicElapsedMs
{
    // A clock that does not go back and goes on while the device sleeps: the pace of the answers (rule 31).
    return (int64_t)(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / NSEC_PER_MSEC);
}

- (uint32_t)forumTopicRandom:(uint32_t)bound
{
    return [self groupPhotoRandom:bound];
}

- (dispatch_block_t)forumTopicAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block
{
    return [self groupPhotoAfter:seconds run:block];
}

- (nullable NSString *)forumTopicChatIdOfGroupNumber:(uint32_t)groupNumber
{
    return [self groupPhotoChatIdOfGroupNumber:groupNumber];
}

- (int64_t)forumTopicSelfPeerId:(uint32_t)groupNumber
{
    NSError *error = nil;
    const uint32_t peerId = [[self.dataSource managerGetTox] groupSelfPeerIdForGroupNumber:groupNumber error:&error];
    return error ? -1 : (int64_t)peerId;
}

- (NSInteger)forumTopicRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [self groupPhotoRoleOfPeer:peerId group:groupNumber];
}

- (nullable NSString *)forumTopicKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    NSString *key = [self groupPhotoKeyOfPeer:peerId group:groupNumber];
    return [OCTGroupPhoto isChatId:key] ? key : nil;
}

- (int64_t)forumTopicPeerOfKey:(NSString *)key group:(uint32_t)groupNumber
{
    return [self groupPhotoPeerOfKey:key.uppercaseString group:groupNumber];
}

- (BOOL)forumTopicSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
{
    return [self groupPhotoSendToPeer:peerId group:groupNumber packet:packet];
}

- (NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicHeldOfChatId:(NSString *)chatId
{
    return [[self.dataSource managerGetRealmManager] forumTopicsHeldOfGroupId:chatId];
}

- (nullable NSArray<OCTForumTopicOffer *> *)forumTopicOfferTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                                         topicIds:(NSArray<NSString *> *)topicIds
                                                           chatId:(NSString *)chatId
{
    NSArray<OCTForumTopicOffer *> *offers =
        [[self.dataSource managerGetRealmManager] offerForumTopics:topics topicIds:topicIds groupId:chatId];
    for (OCTForumTopicOffer *offer in offers) {
        if ([OCTSubmanagerGroupsImpl forumTopicOfferChangedHeld:offer]) {
            [self postForumTopicsChangedOfGroupId:chatId];
            break;
        }
    }
    return offers;
}

#pragma mark - KHANDAQ (GRP-16 stage 3) what the app reads of the topics held

/// Whether an offer changed what the profile holds: a topic taken, or one gone to make room.
+ (BOOL)forumTopicOfferChangedHeld:(OCTForumTopicOffer *)offer
{
    return [offer.outcome isEqualToString:kOCTForumTopicOutcomeTaken] || offer.gone.length > 0;
}

- (NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicsHeldInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup || ! [OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
        return @{};
    }
    return [[self.dataSource managerGetRealmManager] forumTopicsHeldOfGroupId:chat.groupChatIdHex] ?: @{};
}

/// kOCTGroupForumTopicsChangedNotification for the group of `groupId`, a turn later on the main thread: never inside
/// the write, nor inside the callback of toxcore that took the event.
- (void)postForumTopicsChangedOfGroupId:(nullable NSString *)groupId
{
    if (! [OCTGroupPhoto isChatId:groupId]) {
        return;
    }
    NSNotificationCenter *center = [self.dataSource managerGetNotificationCenter];
    NSDictionary *userInfo = @{kOCTGroupForumTopicsChangedGroupIdKey: groupId.uppercaseString};
    dispatch_async(dispatch_get_main_queue(), ^{
        [center postNotificationName:kOCTGroupForumTopicsChangedNotification object:nil userInfo:userInfo];
    });
}

#pragma mark - KHANDAQ (GRP-25) the photo of a group (docs/GROUP-PHOTO.md)

- (OCTGroupPhotos *)groupPhotos
{
    if (! _groupPhotos) {
        _groupPhotos = [[OCTGroupPhotos alloc] initWithPlatform:self];
    }
    return _groupPhotos;
}

- (OCTGroupPhotoResult)groupPhotoEditCheckInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup || ! [OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
        return OCTGroupPhotoResultNotAllowed;
    }
    return (OCTGroupPhotoResult)[self.groupPhotos allowedForChatId:chat.groupChatIdHex];
}

- (BOOL)canEditGroupPhotoInChat:(OCTChat *)chat
{
    return [self groupPhotoEditCheckInChat:chat] == OCTGroupPhotoResultDone;
}

- (void)setGroupPhoto:(UIImage *)image inChat:(OCTChat *)chat completion:(void (^)(OCTGroupPhotoResult result))completion
{
    [self setGroupPhotoFromImage:^UIImage *{
        return image;
    } inChat:chat completion:completion];
}

- (void)setGroupPhotoData:(NSData *)data inChat:(OCTChat *)chat completion:(void (^)(OCTGroupPhotoResult result))completion
{
    NSData *bytes = [data copy];
    [self setGroupPhotoFromImage:^UIImage *{
        return [OCTGroupPhoto imageWithData:bytes];
    } inChat:chat completion:completion];
}

/// The picture is made and encoded off the main thread; the change is made on it, allowed again then (rules 1 to 3).
- (void)setGroupPhotoFromImage:(UIImage * (^)(void))image
                        inChat:(OCTChat *)chat
                    completion:(void (^)(OCTGroupPhotoResult result))completion
{
    const OCTGroupPhotoResult allowed = [self groupPhotoEditCheckInChat:chat];
    if (allowed != OCTGroupPhotoResultDone) {
        if (completion) {
            completion(allowed);
        }
        return;
    }

    NSString *chatId = chat.groupChatIdHex.uppercaseString;
    NSData *_Nullable (^clean)(NSData *) = self.groupPhotoClean;
    __weak typeof(self) weakSelf = self;

    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        OCTGroupPhotoResult encoded = OCTGroupPhotoResultUnusable;
        NSData *jpeg = [OCTGroupPhoto jpegForImage:image() clean:clean result:&encoded];

        dispatch_async(dispatch_get_main_queue(), ^{
            OCTGroupPhotoResult result = encoded;
            if (jpeg) {
                OCTGroupPhotos *photos = weakSelf.groupPhotos;
                result = photos ? (OCTGroupPhotoResult)[photos changeChatId:chatId jpeg:jpeg] : OCTGroupPhotoResultFailed;
            }
            if (completion) {
                completion(result);
            }
        });
    });
}

- (OCTGroupPhotoResult)removeGroupPhotoInChat:(OCTChat *)chat
{
    const OCTGroupPhotoResult allowed = [self groupPhotoEditCheckInChat:chat];
    if (allowed != OCTGroupPhotoResultDone) {
        return allowed;
    }
    return (OCTGroupPhotoResult)[self.groupPhotos changeChatId:chat.groupChatIdHex jpeg:nil];
}

#pragma mark OCTGroupPhotosPlatform

- (int64_t)groupPhotoNowMs
{
    return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

- (uint32_t)groupPhotoRandom:(uint32_t)bound
{
    return bound > 0 ? arc4random_uniform(bound) : 0;
}

- (dispatch_block_t)groupPhotoAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block
{
    dispatch_block_t work = dispatch_block_create(0, block);
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(MAX(seconds, 0.0) * NSEC_PER_SEC)), dispatch_get_main_queue(), work);
    return ^{
        dispatch_block_cancel(work);
    };
}

- (int64_t)groupPhotoGroupNumberOfChatId:(NSString *)chatId
{
    if (! [OCTGroupPhoto isChatId:chatId]) {
        return -1;
    }
    __block OCTToxGroupNumber groupNumber = kOCTToxGroupNumberFailure;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        groupNumber = [self groupNumberInToxForChatIdHex:chatId onTox:tox];
    }];
    return groupNumber == kOCTToxGroupNumberFailure ? -1 : (int64_t)groupNumber;
}

- (NSString *)groupPhotoChatIdOfGroupNumber:(uint32_t)groupNumber
{
    NSString *chatId = [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber error:nil];
    return [OCTGroupPhoto isChatId:chatId] ? chatId.uppercaseString : nil;
}

- (BOOL)groupPhotoConnected:(uint32_t)groupNumber
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    return chat && ! chat.isInvalidated && [self isGroupConnectedForChat:chat];
}

- (NSInteger)groupPhotoSelfRole:(uint32_t)groupNumber
{
    NSError *error = nil;
    const OCTToxGroupRole role = [[self.dataSource managerGetTox] groupSelfRoleForGroupNumber:groupNumber error:&error];
    return error ? -1 : role;
}

- (NSString *)groupPhotoSelfKey:(uint32_t)groupNumber
{
    return [[[self.dataSource managerGetTox] groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil] uppercaseString];
}

- (NSInteger)groupPhotoRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    NSError *error = nil;
    const OCTToxGroupRole role = [[self.dataSource managerGetTox] groupPeerRoleForGroupNumber:groupNumber
                                                                                       peerId:peerId
                                                                                        error:&error];
    return error ? -1 : role;
}

- (NSString *)groupPhotoKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [[[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];
}

- (int64_t)groupPhotoPeerOfKey:(NSString *)key group:(uint32_t)groupNumber
{
    if (key.length != 64) {
        return -1;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    NSError *error = nil;
    const uint32_t peerId = [tox groupPeerIdForPublicKeyHex:key groupNumber:groupNumber error:&error];
    // KHANDAQ (24.12.2026): toxcore reaches a member it has confirmed. One it lists again, unconfirmed, has a
    // connection by toxcore and takes no packet: an ask of the photo goes past them to the next sender at once
    // (rule 21), not after the wait for an answer that cannot come.
    if (error || ! [self isGroupPeerConfirmedWithId:peerId groupNumber:groupNumber tox:tox]
        || [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil] == OCTToxConnectionStatusNone) {
        return -1;
    }
    return peerId;
}

- (NSArray<NSNumber *> *)groupPhotoPeersOnline:(uint32_t)groupNumber
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSError *error = nil;
    const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&error];
    NSMutableArray<NSNumber *> *peers = [NSMutableArray array];

    for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
        const uint32_t peerId = [entry[@"peerId"] unsignedIntValue];
        if ((! error && peerId == selfPeerId)
            || [tox groupPeerConnectionStatusForGroupNumber:groupNumber peerId:peerId error:nil] == OCTToxConnectionStatusNone) {
            continue;
        }
        [peers addObject:@(peerId)];
    }
    return peers;
}

- (BOOL)groupPhotoSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet
{
    __block BOOL sent = NO;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        sent = [tox groupSendCustomPacket:packet groupNumber:groupNumber lossless:YES error:nil];
    }];
    return sent;
}

- (BOOL)groupPhotoSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
{
    __block BOOL sent = NO;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES error:nil];
    }];
    return sent;
}

- (BOOL)groupPhotoDecodes:(NSData *)jpeg
{
    return [OCTGroupPhoto decodes:jpeg];
}

/// Rule 37: "%@ changed the group photo" / "%@ removed the group photo", a service line of this device alone, naming
/// the sender as its other lines do, or ourselves for our own change.
- (void)groupPhotoLineInGroup:(uint32_t)groupNumber peerId:(int64_t)peerId removed:(BOOL)removed
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (! chat || chat.isInvalidated) {
        return;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *name = nil;
    NSString *key = nil;
    if (peerId < 0) {
        name = [self groupSelfPeerNameForChat:chat error:nil];
        key = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }
    else {
        name = [self peerDisplayNameForGroupNumber:groupNumber peerId:(uint32_t)peerId];
        key = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:(uint32_t)peerId error:nil];
    }
    [self addGroupSystemMessageWithFormatKey:removed ? @"group_system_peer_removed_photo" : @"group_system_peer_changed_photo"
                                  memberName:name ?: @""
                             memberPublicKey:key
                                      toChat:chat];
}

/// The store of rule 29 takes a chat id alone: for anything else it reads, writes and makes nothing.
- (OCTGroupPhotoState *)groupPhotoStateOfChatId:(NSString *)chatId
{
    OCTChat *chat = [OCTGroupPhoto isChatId:chatId] ? [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatId] : nil;
    if (! chat || chat.isInvalidated || chat.groupPhotoSetAt == 0 || chat.groupPhotoHash.length != 32) {
        return nil;
    }
    return [[OCTGroupPhotoState alloc] initWithSetAt:(uint64_t)chat.groupPhotoSetAt
                                                size:(uint32_t)chat.groupPhotoSize
                                              digest:chat.groupPhotoHash];
}

- (NSData *)groupPhotoJpegOfChatId:(NSString *)chatId
{
    OCTChat *chat = [OCTGroupPhoto isChatId:chatId] ? [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatId] : nil;
    if (! chat || chat.isInvalidated || chat.groupPhotoSize <= 0) {
        return nil;
    }
    return chat.groupPhotoData;
}

- (BOOL)groupPhotoPutState:(OCTGroupPhotoState *)state jpeg:(NSData *)jpeg chatId:(NSString *)chatId
{
    if (! [OCTGroupPhoto isChatId:chatId]) {
        return NO;
    }
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];
    if (! chat || chat.isInvalidated || ! [OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
        return NO;
    }
    return [realmManager setGroupPhotoSetAt:state.setAt size:state.size hash:state.digest jpeg:jpeg forChat:chat];
}

#pragma mark - KHANDAQ (GRP-31) a group's hidden member list (docs/GROUP-HIDDEN-LIST.md)

- (OCTGroupHiddenLists *)groupHiddenLists
{
    if (! _groupHiddenLists) {
        _groupHiddenLists = [[OCTGroupHiddenLists alloc] initWithPlatform:self];
    }
    return _groupHiddenLists;
}

- (OCTGroupModerations *)groupModerations
{
    if (! _groupModerations) {
        _groupModerations = [[OCTGroupModerations alloc] initWithPlatform:self];
    }
    return _groupModerations;
}

- (OCTGroupFounderWord *)groupFounderWord
{
    if (! _groupFounderWord) {
        _groupFounderWord = [[OCTGroupFounderWord alloc] initWithPlatform:self];
    }
    return _groupFounderWord;
}

/// Our role in the group as toxcore gives it; -1 for a group we left with its history, whose role is not known (rule 17).
- (NSInteger)hiddenListOurRoleInChat:(OCTChat *)chat
{
    return chat.groupNumber >= 0 ? [self hiddenListSelfRole:(uint32_t)chat.groupNumber] : -1;
}

- (BOOL)groupMemberListHiddenFromUsInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup || ! [OCTGroupPhoto isChatId:chat.groupChatIdHex]) {
        return NO;
    }
    return [self.groupHiddenLists hiddenFromChatId:chat.groupChatIdHex ourRole:[self hiddenListOurRoleInChat:chat]];
}

- (BOOL)groupMemberListHiddenInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup) {
        return NO;
    }
    OCTGroupHiddenListState *held = [self.groupHiddenLists heldForChatId:chat.groupChatIdHex];
    return held != nil && held.hidden;
}

- (OCTGroupHiddenListResult)groupMemberListEditCheckInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup) {
        return OCTGroupHiddenListResultNotAllowed;
    }
    return [self.groupHiddenLists allowedForChatId:chat.groupChatIdHex];
}

- (OCTGroupHiddenListResult)setGroupMemberListHidden:(BOOL)hidden inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || ! chat.isGroup) {
        return OCTGroupHiddenListResultNotAllowed;
    }
    return [self.groupHiddenLists changeChatId:chat.groupChatIdHex hidden:hidden];
}

- (BOOL)groupMemberListHidesMemberWithPublicKey:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    // A member's key has the form of a chat id: 64 ASCII hex digits. Any other, the empty one too, is nobody's: it
    // hides nobody. One of that form toxcore lists by no role and this device kept no role for is an ordinary
    // member's (rule 17).
    if (! [OCTGroupPhoto isChatId:publicKeyHex] || ! [self groupMemberListHiddenFromUsInChat:chat]) {
        return NO;
    }
    const NSInteger role = [self lastKnownRoleOfMemberWithPublicKey:publicKeyHex inChat:chat];
    return ! [OCTGroupHiddenList offersContactInHiddenView:YES manager:[OCTGroupPhoto isManagerRole:role]];
}

/// The role of a member as last known (main, 22.12.2026): toxcore's while it lists them, confirmed, else the one this
/// device kept with the member's key (knownMembersForChat:); -1 for none.
- (NSInteger)lastKnownRoleOfMemberWithPublicKey:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    // A member's key has the form of a chat id: 64 ASCII hex digits. Any other finds nobody, in toxcore or here.
    if (! [OCTGroupPhoto isChatId:publicKeyHex]) {
        return -1;
    }
    NSString *upper = publicKeyHex.uppercaseString;
    if (chat.groupNumber >= 0) {
        NSError *error = nil;
        const uint32_t peerId = [[self.dataSource managerGetTox] groupPeerIdForPublicKeyHex:upper
                                                                                groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                                                      error:&error];
        // KHANDAQ (24.12.2026): toxcore gives a member it lists again, unconfirmed, the role of a member, as it gives
        // its roles to the peers it has confirmed alone: a founder or a moderator would read as a member while toxcore
        // tries to reach them. Their role is the one kept below until toxcore confirms them, as GROUP-MODERATION.md
        // rule 1 has it for a member toxcore does not list.
        if (! error && [self isGroupPeerConfirmedWithId:peerId
                                            groupNumber:(OCTToxGroupNumber)chat.groupNumber
                                                    tox:[self.dataSource managerGetTox]]) {
            const NSInteger role = [self hiddenListRoleOfPeer:peerId group:(uint32_t)chat.groupNumber];
            if (role >= 0) {
                return role;
            }
        }
    }
    RLMResults *known = [[self.dataSource managerGetRealmManager] groupMembersForChatUniqueIdentifier:chat.uniqueIdentifier];
    OCTGroupMember *member = [known objectsWhere:@"publicKeyHex ==[c] %@", upper].firstObject;
    return member && ! member.isInvalidated ? (NSInteger)member.role : -1;
}

/// Rule 23: the lines of another member's join, exit and change of name are written while the list is not hidden from
/// us.
- (BOOL)writesGroupPeerLinesInChat:(OCTChat *)chat
{
    return ! [self groupMemberListHiddenFromUsInChat:chat];
}

#pragma mark OCTGroupHiddenListsPlatform

- (int64_t)hiddenListNowMs
{
    return [self groupPhotoNowMs];
}

- (uint32_t)hiddenListRandom:(uint32_t)bound
{
    return [self groupPhotoRandom:bound];
}

- (dispatch_block_t)hiddenListAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block
{
    return [self groupPhotoAfter:seconds run:block];
}

- (int64_t)hiddenListGroupNumberOfChatId:(NSString *)chatId
{
    return [self groupPhotoGroupNumberOfChatId:chatId];
}

- (NSString *)hiddenListChatIdOfGroupNumber:(uint32_t)groupNumber
{
    return [self groupPhotoChatIdOfGroupNumber:groupNumber];
}

- (BOOL)hiddenListConnected:(uint32_t)groupNumber
{
    return [self groupPhotoConnected:groupNumber];
}

- (NSInteger)hiddenListSelfRole:(uint32_t)groupNumber
{
    return [self groupPhotoSelfRole:groupNumber];
}

- (NSInteger)hiddenListRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [self groupPhotoRoleOfPeer:peerId group:groupNumber];
}

- (NSString *)hiddenListKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [self groupPhotoKeyOfPeer:peerId group:groupNumber];
}

- (int64_t)hiddenListPeerOfKey:(NSString *)key group:(uint32_t)groupNumber
{
    return [self groupPhotoPeerOfKey:key group:groupNumber];
}

- (BOOL)hiddenListSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet
{
    return [self groupPhotoSendToGroup:groupNumber packet:packet];
}

- (BOOL)hiddenListSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
{
    return [self groupPhotoSendToPeer:peerId group:groupNumber packet:packet];
}

/// Rule 26: "%@ hid the member list" / "%@ made the member list visible", a service line of this device alone, naming
/// the sender as its other lines do, or ourselves for our own change.
- (void)hiddenListLineInGroup:(uint32_t)groupNumber peerId:(int64_t)peerId hidden:(BOOL)hidden
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (! chat || chat.isInvalidated) {
        return;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *name = nil;
    NSString *key = nil;
    if (peerId < 0) {
        name = [self groupSelfPeerNameForChat:chat error:nil];
        key = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }
    else {
        name = [self peerDisplayNameForGroupNumber:groupNumber peerId:(uint32_t)peerId];
        key = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:(uint32_t)peerId error:nil];
    }
    [self addGroupSystemMessageWithFormatKey:hidden ? @"group_system_peer_hid_list" : @"group_system_peer_showed_list"
                                  memberName:name ?: @""
                             memberPublicKey:key
                                      toChat:chat];
}

- (NSString *)hiddenListValueForKey:(NSString *)key
{
    return [[self.dataSource managerGetRealmManager] ngcValueForKey:key];
}

- (BOOL)hiddenListSetValue:(NSString *)value forKey:(NSString *)key
{
    return [[self.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
}

- (void)hiddenListRemoveValueForKey:(NSString *)key
{
    [[self.dataSource managerGetRealmManager] removeNgcValueForKey:key];
}

/// The screens of the group read its members again: the list, its search, the @mentions and the switch follow.
- (void)hiddenListChangedOfChatId:(NSString *)chatId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatId];
    if (! chat || chat.isInvalidated) {
        return;
    }
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupPeersUpdatedNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier,
    }];
}

#pragma mark - KHANDAQ (GRP-33) a group's moderation from the screens (docs/GROUP-MODERATION.md)

- (NSInteger)groupModerationRoleOfMemberWithPublicKey:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    // A group of no id has no entries and is found by none (moderationMemberRoleOfKey:chatId: finds it by its id).
    if (! chat || chat.isInvalidated || chat.groupChatIdHex.length == 0) {
        return OCTToxGroupRoleUser;
    }
    return [self moderationMemberRoleOfKey:publicKeyHex chatId:chat.groupChatIdHex];
}

- (BOOL)groupModerationListsMemberWithPublicKey:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated || chat.groupNumber < 0) {
        return NO;
    }
    return [self groupPhotoPeerOfKey:publicKeyHex.uppercaseString group:(uint32_t)chat.groupNumber] >= 0;
}

- (OCTGroupModerationActionResult)groupModerate:(OCTGroupModerationAction *)action inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return OCTGroupModerationActionResultNotAllowed;
    }
    return [self.groupModerations moderateChatId:chat.groupChatIdHex action:action];
}

- (void)groupModerationRemoveBanned:(OCTGroupModerationAction *)action inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return;
    }
    [self.groupModerations removeBannedOfChatId:chat.groupChatIdHex action:action];
}

- (nullable NSString *)groupModerationLineInChat:(OCTChat *)chat
{
    // A chat deleted reads nothing: its line went with its row (rule 40).
    if (! chat || chat.isInvalidated) {
        return nil;
    }
    return [self.groupModerations lineForChatId:chat.groupChatIdHex];
}

- (NSArray<OCTGroupModerationEntry *> *)groupModerationBansInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return @[];
    }
    return [self.groupModerations bansForChatId:chat.groupChatIdHex];
}

- (BOOL)groupModerationBannedMemberWithPublicKey:(NSString *)publicKeyHex inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }
    return [self.groupModerations isBannedKey:publicKeyHex chatId:chat.groupChatIdHex];
}

- (BOOL)groupFounderWordStandsInChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }
    return [self.groupFounderWord standsForChatId:chat.groupChatIdHex];
}

- (void)groupAskFounderToGiveRole:(OCTToxGroupRole)role
              memberWithPublicKey:(NSString *)publicKeyHex
                           inChat:(OCTChat *)chat
                           answer:(void (^)(OCTGroupFounderWordOutcome outcome))answer
{
    // A chat deleted has no word that stands: the ask fails, told on the main thread as every answer is.
    NSString *chatId = chat && ! chat.isInvalidated ? chat.groupChatIdHex : nil;
    [self.groupFounderWord askChatId:chatId member:publicKeyHex role:role answer:answer];
}

#pragma mark OCTGroupModerationsPlatform

- (int64_t)moderationNowMs
{
    return [self groupPhotoNowMs];
}

- (uint32_t)moderationRandom:(uint32_t)bound
{
    return [self groupPhotoRandom:bound];
}

- (dispatch_block_t)moderationAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block
{
    return [self groupPhotoAfter:seconds run:block];
}

- (int64_t)moderationGroupNumberOfChatId:(NSString *)chatId
{
    return [self groupPhotoGroupNumberOfChatId:chatId];
}

- (NSString *)moderationChatIdOfGroupNumber:(uint32_t)groupNumber
{
    return [self groupPhotoChatIdOfGroupNumber:groupNumber];
}

- (BOOL)moderationConnected:(uint32_t)groupNumber
{
    return [self groupPhotoConnected:groupNumber];
}

- (NSInteger)moderationSelfRole:(uint32_t)groupNumber
{
    return [self groupPhotoSelfRole:groupNumber];
}

- (NSString *)moderationSelfKey:(uint32_t)groupNumber
{
    return [self groupPhotoSelfKey:groupNumber];
}

- (NSInteger)moderationRoleOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [self groupPhotoRoleOfPeer:peerId group:groupNumber];
}

- (NSString *)moderationKeyOfPeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    return [self groupPhotoKeyOfPeer:peerId group:groupNumber];
}

- (int64_t)moderationPeerOfKey:(NSString *)key group:(uint32_t)groupNumber
{
    return [self groupPhotoPeerOfKey:key group:groupNumber];
}

/// Rule 1: toxcore's role while it lists the member, else the one this device kept with their key, else member.
- (NSInteger)moderationMemberRoleOfKey:(NSString *)key chatId:(NSString *)chatId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatId];
    const NSInteger role = chat && ! chat.isInvalidated ? [self lastKnownRoleOfMemberWithPublicKey:key inChat:chat] : -1;
    return role >= 0 ? role : OCTToxGroupRoleUser;
}

- (BOOL)moderationSendToGroup:(uint32_t)groupNumber packet:(NSData *)packet
{
    return [self groupPhotoSendToGroup:groupNumber packet:packet];
}

- (BOOL)moderationSendToPeer:(uint32_t)peerId group:(uint32_t)groupNumber packet:(NSData *)packet
{
    return [self groupPhotoSendToPeer:peerId group:groupNumber packet:packet];
}

/// As Remove from the group removes a member: toxcore's removal, and the member goes from the lists here at once.
- (BOOL)moderationRemovePeer:(uint32_t)peerId group:(uint32_t)groupNumber
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (! chat || chat.isInvalidated) {
        return NO;
    }
    NSError *error = nil;
    const BOOL removed = [self kickPeerWithId:peerId inChat:chat error:&error];
    if (! removed) {
        OCTLogInfo(@"moderation: group %u, toxcore did not remove a member: %ld", groupNumber, (long)error.code);
    }
    return removed;
}

/// Rules 30, 31 and 34: the rows here that a deletion or a purge takes go as a message whose end came goes, each with its
/// file, its transfer and its notification (Q16); nothing is said (rule 35).
- (void)moderationApplyEntry:(OCTGroupModerationEntry *)entry
                      chatId:(NSString *)chatId
                      moment:(BOOL)moment
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];
    if (! chat || chat.isInvalidated) {
        return;
    }
    NSArray<OCTMessageAbstract *> *rows = [self groupRowsTakenByModerationEntry:entry inChat:chat moment:moment];
    if (rows.count == 0) {
        return;
    }
    OCTLogInfo(@"moderation: group %ld, an entry takes %lu rows here", (long)chat.groupNumber, (unsigned long)rows.count);
    [self removeGroupMessagesGoneHere:rows inChat:chat];
}

/// The rows of the group that an entry takes here, ours among them (rule 34), none private to the group and no line, as
/// OCTGroupModeration entry:takesRowOfAuthor:... says of each by its author's key, its ids and its time as the chat shows
/// it. A row of our own is of the key it went with as the ledger of our texts keeps it, else of our key now.
- (NSArray<OCTMessageAbstract *> *)groupRowsTakenByModerationEntry:(OCTGroupModerationEntry *)entry
                                                            inChat:(OCTChat *)chat
                                                            moment:(BOOL)moment
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSString *key = entry.keyHex;
    NSString *selfKey = [self groupPhotoSelfKey:(uint32_t)chat.groupNumber];
    const BOOL ours = [OCTGroupPhoto isChatId:key]
                      && ([key isEqualToString:selfKey] || [self isOwnGroupKeyHex:key inChat:chat]);
    NSPredicate *named = nil;
    if (entry.kind == OCTGroupModerationKindDeletion && entry.anchorKind == OCTGroupModerationAnchorKindText) {
        named = [NSPredicate predicateWithFormat:@"messageText.messageId == %d", (int32_t)entry.textId];
    }
    else if (entry.kind == OCTGroupModerationKindDeletion && entry.anchorKind == OCTGroupModerationAnchorKindFile) {
        named = [NSPredicate predicateWithFormat:@"messageFile.groupMsgIdHashHex ==[c] %@", entry.anchorHex];
    }
    else if (entry.kind == OCTGroupModerationKindPurge) {
        // The key as a row keeps it: on the text of the history, on the file, on the row of a live text. A row of our
        // own keeps none (isOutgoing).
        NSString *format = @"messageText.groupSenderPubkey ==[c] %@ OR messageFile.groupSenderPubkey ==[c] %@"
                           @" OR groupPrivatePeerPubkey ==[c] %@";
        if (ours) {
            format = [format stringByAppendingString:@" OR (groupHistorySync == NO AND groupSenderPeerId <= 0"
                                                     @" AND senderUniqueIdentifier == nil)"];
        }
        named = [NSPredicate predicateWithFormat:format, key, key, key];
    }
    if (! named) {
        return @[];
    }
    NSPredicate *inChat = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND groupPrivateMessage == NO"
                                                           @" AND groupSystemMessage == NO",
                                                           chat.uniqueIdentifier];
    RLMResults *found = [realmManager objectsWithClass:[OCTMessageAbstract class]
                                             predicate:[NSCompoundPredicate andPredicateWithSubpredicates:@[inChat, named]]];
    NSMutableArray<OCTMessageAbstract *> *taken = [NSMutableArray array];
    for (OCTMessageAbstract *row in found) {
        NSString *author = nil;
        if ([row isOutgoing]) {
            OCTGroupOwnSentLedgerEntry *sent = row.messageText
                ? [[self groupOwnSentLedger] entryForChatIdHex:chat.groupChatIdHex messageId:(uint32_t)row.messageText.messageId]
                : nil;
            author = [OCTGroupPhoto isChatId:sent.authorKey] ? sent.authorKey : selfKey;
        }
        else {
            author = row.messageText ? kqGroupTextRowAuthorKey(row) : row.messageFile.groupSenderPubkey;
        }
        const uint64_t time = (uint64_t)MAX(0.0, [row shownDateInterval]);
        if ([OCTGroupModeration entry:entry
                     takesRowOfAuthor:author
                               textId:row.messageText ? (uint32_t)row.messageText.messageId : 0
                            fileIdHex:row.messageFile.groupMsgIdHashHex
                                 time:time
                               moment:moment]) {
            [taken addObject:row];
        }
    }
    return [taken copy];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): whether the group's moderation keeps out a member's file
/// that comes live, by the member that sends it and its id; the notification its push preview showed goes then.
- (BOOL)moderationKeepsOutLiveGroupFileWithGroupNumber:(uint32_t)groupNumber
                                                author:(nullable NSString *)author
                                              msgIdHex:(NSString *)msgIdHex
{
    if ([self.groupModerations admitsLiveOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]
                                           author:author
                                             what:kOCTGroupModerationWhatFile
                                           anchor:[OCTGroupModeration fileAnchorOfHex:msgIdHex]]) {
        return NO;
    }
    [OCTAutoDeleteBook postRefusedEvent:[OCTPushPreview groupFileEventKeyWithMsgIdHex:msgIdHex]
                                 center:[self.dataSource managerGetNotificationCenter]];
    return YES;
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): whether the group's moderation keeps out a message of `author`
/// that a way of history brings, a text by its id or a file by its id, at the time its author's app wrote for it. One
/// kept out goes as one deleted here goes.
- (BOOL)moderationKeepsOutHistoryInChat:(nullable OCTChat *)chat
                                 author:(nullable NSString *)author
                                 textId:(uint32_t)textId
                              fileIdHex:(nullable NSString *)fileIdHex
                           dateInterval:(NSTimeInterval)dateInterval
{
    if (! chat || chat.isInvalidated) {
        return NO;
    }
    const BOOL file = fileIdHex.length > 0;
    return ! [self.groupModerations admitsHistoryOfChatId:chat.groupChatIdHex
                                                   author:author
                                                     what:file ? kOCTGroupModerationWhatFile : kOCTGroupModerationWhatMessage
                                                   anchor:file ? [OCTGroupModeration fileAnchorOfHex:fileIdHex]
                                                               : [OCTGroupModeration textAnchorOfId:textId]
                                                   timeMs:(int64_t)(MAX(0.0, dateInterval) * 1000.0)];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): whether the group's moderation keeps out the file of `row`, a row
/// of the history that keeps its author's signature, by its author and its time as the chat shows it, as a file that a
/// member that holds it sends (02 54). A row stored before the entry came stays, and takes no bytes: its sources hear
/// it (OCTGroupFileSources keptOut:...), so that nothing of the file is asked of anyone and no BEGIN of a member that
/// holds it is taken. Main thread.
- (BOOL)moderationKeepsOutSourcesOfGroupFileRow:(OCTMessageAbstract *)row
                                         inChat:(OCTChat *)chat
                                    groupNumber:(uint32_t)groupNumber
{
    OCTMessageFile *file = row.messageFile;
    const BOOL keptOut = [self moderationKeepsOutHistoryInChat:chat
                                                        author:file.groupSenderPubkey
                                                        textId:0
                                                     fileIdHex:file.groupMsgIdHashHex
                                                  dateInterval:[row shownDateInterval]];
    [self.fileTransfer.sources keptOut:keptOut
                         inGroupNumber:groupNumber
                             fileIdHex:file.groupMsgIdHashHex ?: @""
                          authorKeyHex:file.groupSenderPubkey ?: @""];
    return keptOut;
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): whether the group's moderation keeps out now the bytes
/// that come for `row`, the row of a member's file here (Android's GroupModeration.takesBytesNow, negated): those of
/// any row by its author and its time as the chat shows it, as a member that holds the file would serve it (rule 36);
/// and those of a row that came live by its author and its id as well, however long ago it began (rule 32). A row of
/// the history written before a ban of its author still takes its bytes. A row of ours, or one private to a member, is
/// never kept out here. Main thread.
- (BOOL)moderationKeepsOutBytesOfGroupFileRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat
{
    OCTMessageFile *file = (! row || row.isInvalidated) ? nil : row.messageFile;

    if (! file || file.groupMsgIdHashHex.length == 0 || ! chat || chat.isInvalidated || [row isOutgoing]
        || row.groupPrivateMessage) {
        return NO;
    }
    if ([self moderationKeepsOutHistoryInChat:chat
                                       author:file.groupSenderPubkey
                                       textId:0
                                    fileIdHex:file.groupMsgIdHashHex
                                 dateInterval:[row shownDateInterval]]) {
        return YES;
    }
    return ! row.groupHistorySync
           && ! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex
                                                  author:file.groupSenderPubkey
                                                    what:kOCTGroupModerationWhatFile
                                                  anchor:[OCTGroupModeration fileAnchorOfHex:file.groupMsgIdHashHex]];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): the file `msgIdHex` of a member, which the group's
/// moderation keeps out, stops here: with a row that waits or comes, as on Cancel (stopGroupFileForMessage:error:), the
/// members that send it told; else the transfer forgets it, telling nobody, and a row here whole or cancelled before
/// stays as it is. Main thread.
- (void)moderationStopGroupFileOfRow:(nullable OCTMessageAbstract *)row
                            msgIdHex:(NSString *)msgIdHex
                         groupNumber:(uint32_t)groupNumber
{
    if (row && [self stopGroupFileForMessage:row error:nil]) {
        return;
    }
    [self.fileTransfer stopIncomingFileWithGroupNumber:groupNumber msgIdHex:msgIdHex];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a ban came to hold in the group of `chat`. Each file of
/// a member that comes into it now and whose bytes the entries keep out stops at once, and what came of it goes
/// (Android's NgcGroupFileTransfer.stopKeptOut): one with a row by its row (moderationKeepsOutBytesOfGroupFileRow:
/// inChat:), one whose BEGIN made no row yet by the member that sends it, as its BEGIN was asked of. Main thread.
- (void)moderationStopGroupFilesKeptOutInChat:(OCTChat *)chat
{
    if (! self.fileTransfer || chat.groupNumber < 0) {
        return;
    }

    const uint32_t groupNumber = (uint32_t)chat.groupNumber;
    NSDictionary<NSString *, NSString *> *coming = [self.fileTransfer incomingFilesComingInGroupNumber:groupNumber];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    for (NSString *msgIdHex in coming) {
        NSString *key = coming[msgIdHex];
        OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex senderPubkey:key chat:chat];
        const BOOL keptOut = row ? [self moderationKeepsOutBytesOfGroupFileRow:row inChat:chat]
                                 : [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber
                                                                                 author:key
                                                                               msgIdHex:msgIdHex];
        if (! keptOut) {
            continue;
        }
        OCTLogInfo(@"NGC group file %@ of group %u: under way as a ban came to hold, kept out: stopped",
                   [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : msgIdHex) lowercaseString], groupNumber);
        [self moderationStopGroupFileOfRow:row msgIdHex:msgIdHex groupNumber:groupNumber];
    }
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): the entries held for the group now, for a walk of its rows on the
/// queue of the realm, where the moderation may not be read (OCTGroupModerationServe); nil when nothing is held. Main
/// thread, before the walk.
- (nullable OCTGroupModerationServe *)moderationServeOfGroupNumber:(uint32_t)groupNumber
{
    return [self.groupModerations serveOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): whether a row of a new member's session still goes as the server
/// sends it, by the entries held now. Main thread, in a hop of the server.
- (BOOL)moderationServesItem:(OCTNewMemberHistoryServeItem *)item groupNumber:(uint32_t)groupNumber
{
    const BOOL file = item.msgIdHex.length > 0;
    return [self.groupModerations servesOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]
                                          author:item.authorKey
                                            what:file ? kOCTGroupModerationWhatFile : kOCTGroupModerationWhatMessage
                                          anchor:file ? [OCTGroupModeration fileAnchorOfHex:item.msgIdHex]
                                                      : [OCTGroupModeration textAnchorOfId:item.textId]
                                          timeMs:(int64_t)item.ts * 1000];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): whether a packet of a serve of the history still
/// goes as the sync sends it, by the entries held now. Main thread, in a hop of the sync.
- (BOOL)moderationServesPacket:(OCTNgcHistoryServePacket *)packet groupNumber:(uint32_t)groupNumber
{
    if (! packet.what) {
        return YES;
    }
    return [self.groupModerations servesOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]
                                          author:packet.author
                                            what:packet.what
                                          anchor:packet.anchor
                                          timeMs:packet.timeMs];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): of the records of `files` a new member's session sends, those
/// that still go by the entries held now; nil when nothing is held, as all go. Main thread, in a hop of the server.
- (nullable NSArray<OCTGroupFileRecordFile *> *)moderationServedRecordFiles:(NSArray<OCTGroupFileRecordFile *> *)files
                                                               groupNumber:(uint32_t)groupNumber
{
    OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
    if (! moderation) {
        return nil;
    }
    NSMutableArray<OCTGroupFileRecordFile *> *served = [NSMutableArray arrayWithCapacity:files.count];
    for (OCTGroupFileRecordFile *file in files) {
        if ([moderation servesAuthor:[OCTNgcHskStore hexFromData:file.authorKey]
                                what:kOCTGroupModerationWhatFile
                              anchor:file.fileId
                              timeMs:(int64_t)file.sentTs * 1000]) {
            [served addObject:file];
        }
    }
    return served;
}

/// KHANDAQ (docs/NETWORK.md rule 74): the next sight of a member banned here is its first; an unban gives nothing back.
/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): and the files that come into the group now and that the
/// entries keep out stop (moderationStopGroupFilesKeptOutInChat:); an unban stops nothing.
- (void)moderationBanHeldKey:(NSString *)key chatId:(NSString *)chatId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];
    if (! chat || chat.isInvalidated) {
        return;
    }
    [realmManager forgetGroupMemberFirstSeenWithPublicKeyHex:key forChat:chat];
    [self moderationStopGroupFilesKeptOutInChat:chat];
}

/// As Leave and keep the history (rule 41): left in toxcore, kept in the list, never joined again by itself, Khandaq
/// Community included.
- (void)moderationLeaveChatId:(NSString *)chatId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupChatIdHex:chatId];
    if (! chat || chat.isInvalidated) {
        return;
    }
    const int32_t groupNumber = chat.groupNumber;
    NSError *error = nil;
    if (! [self leaveGroupKeepingHistoryInChat:chat error:&error]) {
        OCTLogWarn(@"moderation: group %d, the leave did not go: %ld", groupNumber, (long)error.code);
    }
}

- (NSString *)moderationLineOfChatId:(NSString *)chatId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];
    return chat && ! chat.isInvalidated ? [realmManager groupOutLineForChat:chat] : nil;
}

- (BOOL)moderationKeepLine:(NSString *)line chatId:(NSString *)chatId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];
    return chat && ! chat.isInvalidated && [realmManager setGroupOutLine:line forChat:chat];
}

- (NSString *)moderationValueForKey:(NSString *)key
{
    return [[self.dataSource managerGetRealmManager] ngcValueForKey:key];
}

- (BOOL)moderationSetValue:(NSString *)value forKey:(NSString *)key
{
    return [[self.dataSource managerGetRealmManager] setNgcValue:value forKey:key];
}

- (void)moderationRemoveValueForKey:(NSString *)key
{
    [[self.dataSource managerGetRealmManager] removeNgcValueForKey:key];
}

/// As a change of the hidden list: the screens of the group read it again.
- (void)moderationChangedOfChatId:(NSString *)chatId
{
    [self hiddenListChangedOfChatId:chatId];
}

#pragma mark OCTGroupFounderWordPlatform

- (NSString *)founderWordKeyOfFriend:(OCTToxFriendNumber)friendNumber
{
    return [[[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil] uppercaseString];
}

- (int64_t)founderWordFriendOfKey:(NSString *)contactKey
{
    if (contactKey.length != kOCTToxPublicKeyLength) {
        return -1;
    }
    NSError *error = nil;
    const OCTToxFriendNumber friendNumber = [[self.dataSource managerGetTox] friendNumberWithPublicKey:contactKey error:&error];
    return error || friendNumber == kOCTToxFriendNumberFailure ? -1 : friendNumber;
}

- (BOOL)founderWordSend:(NSData *)packet toFriend:(OCTToxFriendNumber)friendNumber
{
    return [[self.dataSource managerGetTox] sendLosslessPacketWithFriendNumber:friendNumber bytes:packet error:nil];
}

- (int64_t)founderWordGroupNumberOfChatId:(NSString *)chatId
{
    return [self groupPhotoGroupNumberOfChatId:chatId];
}

/// The key of the peer that toxcore lists as the group's founder. A group has one founder: none, or two that toxcore
/// gives as such, are none to be sure of.
- (NSString *)founderWordFounderKeyOfGroup:(uint32_t)groupNumber
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *founder = nil;
    NSUInteger founders = 0;
    for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {
        if ([entry[@"role"] integerValue] != OCTToxGroupRoleFounder) {
            continue;
        }
        founders += 1;
        founder = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:[entry[@"peerId"] unsignedIntValue] error:nil]
                   uppercaseString];
    }
    return founders == 1 ? founder : nil;
}

- (uint32_t)founderWordNonce
{
    return arc4random();
}

- (dispatch_block_t)founderWordAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block
{
    return [self groupPhotoAfter:seconds run:block];
}

- (void)founderWordOnMain:(dispatch_block_t)block
{
    dispatch_async(dispatch_get_main_queue(), block);
}

#pragma mark - KHANDAQ (MSG-35) when a text of a group that waited was written (docs/MESSAGE-TIME-AND-EDITS.md 2.5)

/// The packets that came before their texts; made when first asked for. Main thread.
- (OCTGroupWrittenTime *)groupWrittenTimes
{
    if (! self.writtenTimes) {
        self.writtenTimes = [OCTGroupWrittenTime new];
    }
    return self.writtenTimes;
}

static int64_t OCTGroupWrittenNowMs(void)
{
    return (int64_t)llround([[NSDate date] timeIntervalSince1970] * 1000.0);
}

/// Rule 2: a text of ours that toxcore took now with messageId, written at writtenAt (its row's time): its packet right
/// after it, to the group, lossless, when it went more than 10 s after.
- (void)sendWrittenTimeOfGroupMessageId:(uint32_t)messageId
                              writtenAt:(NSTimeInterval)writtenAt
                            groupNumber:(OCTToxGroupNumber)groupNumber
{
    const int64_t writtenMs = (int64_t)llround(writtenAt * 1000.0);
    if (messageId == 0 || ! [OCTGroupWrittenTime goesWithWrittenMs:writtenMs wentMs:OCTGroupWrittenNowMs()]) {
        return;
    }
    NSData *packet = [OCTGroupWrittenTime packetWithMessageId:messageId writtenMs:writtenMs];
    [self sendAutoDeletePacket:packet groupNumber:(int32_t)groupNumber peerKey:nil peerId:nil];
}

/// The newest text of the group that came live from authorKey with messageId: the key frozen on the row
/// (groupTextSenderPubkeyToFreeze); never ours, a private one or a row of the history.
- (nullable OCTMessageAbstract *)liveGroupTextInChat:(OCTChat *)chat
                                           authorKey:(NSString *)authorKey
                                           messageId:(uint32_t)messageId
{
    return [self liveGroupTextsInChat:chat authorKey:authorKey messageId:messageId most:1].firstObject;
}

/// The texts of the group that came live from authorKey with messageId, the newest first, `most` at the most: the key
/// frozen on the row; never ours, a private one or a row of the history.
- (NSArray<OCTMessageAbstract *> *)liveGroupTextsInChat:(OCTChat *)chat
                                              authorKey:(NSString *)authorKey
                                              messageId:(uint32_t)messageId
                                                   most:(NSUInteger)most
{
    if (! chat || authorKey.length == 0 || messageId == 0 || most == 0) {
        return @[];
    }
    NSPredicate *predicate =
        [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageText != nil AND messageText.messageId == %d "
                                         @"AND groupHistorySync == NO AND groupPrivateMessage == NO "
                                         @"AND groupPrivatePeerPubkey ==[c] %@",
                                         chat.uniqueIdentifier, (int)messageId, authorKey];
    RLMResults *rows = [[[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class]
                                                                         predicate:predicate]
                        sortedResultsUsingKeyPath:@"dateInterval" ascending:NO];
    NSMutableArray<OCTMessageAbstract *> *found = [NSMutableArray new];
    for (OCTMessageAbstract *row in rows) {
        [found addObject:row];
        if (found.count >= most) {
            break;
        }
    }
    return found;
}

/// Rules 3 to 5: the text is dated by the packet from now on, never later than it came (tssent, which shownDateInterval
/// reads), when it takes it; it stays where it came (dateInterval and sortTimestamp keep the arrival).
- (void)dateGroupText:(OCTMessageAbstract *)row authorKey:(NSString *)authorKey packet:(OCTGroupWrittenTimePacket *)packet
{
    if (! row || row.isInvalidated) {
        return;
    }
    const int64_t arrivedMs = (int64_t)llround(row.dateInterval * 1000.0);
    const int64_t sentMs = row.tssent > 0 ? (int64_t)llround(row.tssent * 1000.0) : 0;
    if (! [OCTGroupWrittenTime textOfAuthorKey:row.groupPrivatePeerPubkey ?: @""
                                     messageId:(uint32_t)row.messageText.messageId
                                     arrivedMs:arrivedMs
                                        sentMs:sentMs
                            takesPacketFromKey:authorKey
                                        packet:packet]) {
        return;
    }
    const NSTimeInterval written = (NSTimeInterval)packet.writtenMs / 1000.0;
    [[self.dataSource managerGetRealmManager] updateObject:row withBlock:^(OCTMessageAbstract *abstract) {
        if (abstract.tssent <= 0) {
            abstract.tssent = MIN(written, abstract.dateInterval);
        }
    }];
}

/// A 02 69 of a member: its text takes it, or it waits for its text.
- (void)takeWrittenTimePacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTGroupWrittenTimePacket *packet = [OCTGroupWrittenTime readPacket:data];
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (! packet || ! chat) {
        return;
    }
    __block NSString *senderKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        senderKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    }];
    if (senderKey.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE) {
        return;
    }
    OCTMessageAbstract *row = [self liveGroupTextInChat:chat authorKey:senderKey messageId:packet.messageId];
    if (! row) {
        // Its text has not come: it waits for it 60 s. A row relayed from the history came no other way, and keeps
        // its record's time.
        [[self groupWrittenTimes] holdPacket:packet
                                     fromKey:senderKey
                                    groupKey:chat.uniqueIdentifier
                                       nowMs:OCTGroupWrittenNowMs()];
        return;
    }
    [self dateGroupText:row authorKey:senderKey packet:packet];
}

/// A member's text that came live, stored: the packet of its author that waits for it, if any, dates it.
- (void)takeWaitingWrittenTimeForGroupMessage:(nullable OCTMessageAbstract *)stored
                                       inChat:(OCTChat *)chat
                                    authorKey:(nullable NSString *)authorKey
{
    if (! stored || stored.isInvalidated || ! stored.messageText || authorKey.length == 0 || ! self.writtenTimes) {
        return;
    }
    OCTGroupWrittenTimePacket *packet =
        [self.writtenTimes takePacketOfAuthorKey:authorKey
                                       messageId:(uint32_t)stored.messageText.messageId
                                        groupKey:chat.uniqueIdentifier
                                           nowMs:OCTGroupWrittenNowMs()];
    if (packet) {
        [self dateGroupText:stored authorKey:authorKey packet:packet];
    }
}

#pragma mark - KHANDAQ (GRP-27) another member's text with its author's signature (DESIGN-ngc-signed-history-sync.md 11)

/// The signatures that wait for their texts and the ones kept that wait to be written; made when first asked for, with
/// the leave of the app, which writes what waits at once (main, 23.12.2026). Main thread.
- (OCTGroupLiveSignature *)groupLiveSignatures
{
    if (! self.liveSignatures) {
        self.liveSignatures = [OCTGroupLiveSignature new];
#if TARGET_OS_IPHONE
        NSNotificationCenter *center = [NSNotificationCenter defaultCenter];
        for (NSNotificationName name in @[UIApplicationWillResignActiveNotification,
                                          UIApplicationDidEnterBackgroundNotification,
                                          UIApplicationWillTerminateNotification]) {
            [center addObserver:self selector:@selector(appLeavesWithKeptLiveSignatures:) name:name object:nil];
        }
#endif
    }
    return self.liveSignatures;
}

/// The app goes to the background or ends: the signatures kept that wait are written now.
- (void)appLeavesWithKeptLiveSignatures:(NSNotification *)notification
{
    [self writeKeptLiveSignatures];
}

/// Rule 1: a text of ours to the group that toxcore took with its id, its row `row`: its signature right after it, to
/// the group, lossless, with the time the row holds in whole seconds (the time its own 02 02 of the row carries). After
/// an edit, of the new words with the id and the time unchanged. None for a private message, one toxcore gave no id, or
/// in a group with no signing key here.
- (void)sendLiveSignatureOfGroupMessage:(nullable OCTMessageAbstract *)row groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (! row || row.isInvalidated || row.groupPrivateMessage || ! row.messageText || (int32_t)groupNumber < 0) {
        return;
    }
    const uint32_t messageId = (uint32_t)row.messageText.messageId;
    NSString *words = row.messageText.text;
    if (messageId == 0 || words.length == 0) {
        return;
    }
    const uint64_t timestamp = (uint64_t)MAX(row.dateInterval, 0.0);
    [self setupSignedHistoryIfNeeded];
    NSData *signature = [self.signedHistory liveSignatureForGroupNumber:groupNumber
                                                              messageId:messageId
                                                              timestamp:timestamp
                                                                   text:words];
    NSData *packet = signature ? [OCTGroupLiveSignature packetWithMessageId:messageId timestamp:timestamp signature:signature]
                               : nil;
    if (packet) {
        [self sendAutoDeletePacket:packet groupNumber:(int32_t)groupNumber peerKey:nil peerId:nil];
    }
}

/// Rule 2: a 02 51 of a member, the peer toxcore names. It is kept with each text of that member with that id that came
/// live and whose words it verifies over, when this device learned the member's signing key; it waits 60 s for its text
/// when no such text is here yet. Otherwise nothing is kept, and nothing is said.
- (void)takeLiveSignaturePacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTGroupLiveSignaturePacket *packet = [OCTGroupLiveSignature readPacket:data];
    OCTChat *chat = packet ? [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber] : nil;
    if (! packet || ! chat) {
        return;
    }
    __block NSString *senderKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        senderKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    }];
    if (senderKey.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE) {
        return;
    }
    [self setupSignedHistoryIfNeeded];
    NSData *signingKey = [self.signedHistory learnedSigningKeyForGroupNumber:groupNumber authorPubHex:senderKey];
    if (! signingKey) {
        return;
    }
    NSArray<OCTMessageAbstract *> *rows = [self liveGroupTextsInChat:chat
                                                           authorKey:senderKey
                                                           messageId:packet.messageId
                                                                most:kOCTGroupLiveSignatureRowsMost];
    if (rows.count == 0) {
        [[self groupLiveSignatures] holdPacket:packet
                                       fromKey:senderKey
                                      groupKey:chat.uniqueIdentifier
                                         nowMs:OCTGroupWrittenNowMs()];
        return;
    }
    for (OCTMessageAbstract *row in rows) {
        [self keepLiveSignature:packet onRow:row authorKey:senderKey groupNumber:groupNumber signingKey:signingKey];
    }
}

/// Rule 2: a member's text that came live, stored: the first signature of its author that waits for it and verifies over
/// its words is kept with it; one over other words waits on.
- (void)takeWaitingLiveSignatureForGroupMessage:(nullable OCTMessageAbstract *)stored
                                         inChat:(OCTChat *)chat
                                    groupNumber:(OCTToxGroupNumber)groupNumber
                                      authorKey:(nullable NSString *)authorKey
{
    if (! stored || stored.isInvalidated || ! stored.messageText || authorKey.length == 0 || ! self.liveSignatures) {
        return;
    }
    NSArray<OCTGroupLiveSignaturePacket *> *waiting =
        [self.liveSignatures packetsOfAuthorKey:authorKey
                                      messageId:(uint32_t)stored.messageText.messageId
                                       groupKey:chat.uniqueIdentifier
                                          nowMs:OCTGroupWrittenNowMs()];
    if (waiting.count == 0) {
        return;
    }
    [self setupSignedHistoryIfNeeded];
    NSData *signingKey = [self.signedHistory learnedSigningKeyForGroupNumber:groupNumber authorPubHex:authorKey];
    if (! signingKey) {
        return;
    }
    for (OCTGroupLiveSignaturePacket *packet in waiting) {
        if ([self keepLiveSignature:packet onRow:stored authorKey:authorKey groupNumber:groupNumber signingKey:signingKey]) {
            [self.liveSignatures takePacket:packet groupKey:chat.uniqueIdentifier];
            return;
        }
    }
}

/// Whether the signature verifies over the words the row holds now; then it is the row's, in place of one the row kept
/// before (rule 2), and goes into the profile with the others kept within kOCTGroupLiveSignatureWriteWindow.
- (BOOL)keepLiveSignature:(OCTGroupLiveSignaturePacket *)packet
                    onRow:(OCTMessageAbstract *)row
                authorKey:(NSString *)authorKey
              groupNumber:(OCTToxGroupNumber)groupNumber
               signingKey:(NSData *)signingKey
{
    if (row.isInvalidated || ! row.messageText) {
        return NO;
    }
    NSString *words = row.messageText.text;
    if (! [self.signedHistory liveSignature:packet.signature
                     verifiesForGroupNumber:groupNumber
                               authorPubHex:authorKey
                                  messageId:packet.messageId
                                  timestamp:packet.timestamp
                                       text:words
                                 signingKey:signingKey]) {
        return NO;
    }
    // The row keeps this one already: nothing to write.
    if ((uint64_t)row.messageText.authorSigTs == packet.timestamp && [row.messageText.authorSig isEqualToData:packet.signature]) {
        return YES;
    }
    if ([[self groupLiveSignatures] keepPacket:packet rowId:row.uniqueIdentifier words:words]) {
        const NSUInteger generation = ++self.liveSignatureWriteGeneration;
        __weak typeof(self) weakSelf = self;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kOCTGroupLiveSignatureWriteWindow * NSEC_PER_SEC)),
                       dispatch_get_main_queue(), ^{
            __strong typeof(weakSelf) self = weakSelf;
            if (self && self.liveSignatureWriteGeneration == generation) {
                [self writeKeptLiveSignatures];
            }
        });
    }
    return YES;
}

/// The signatures kept since the last write go into the profile in one write (main, 23.12.2026: a stream of small
/// writes into the encrypted profile is what makes its memory grow): each on its row while the row still holds the words
/// it verified over. An edit since dropped it, and a row gone takes nothing. Before a serve too, so that it sends them.
- (void)writeKeptLiveSignatures
{
    NSArray<OCTGroupLiveSignatureKept *> *kept = [self.liveSignatures takeKept];
    if (kept.count == 0) {
        return;
    }
    NSMutableDictionary<NSString *, OCTGroupLiveSignatureKept *> *byRow = [NSMutableDictionary dictionaryWithCapacity:kept.count];
    for (OCTGroupLiveSignatureKept *one in kept) {
        byRow[one.rowId] = one;
    }
    [[self.dataSource managerGetRealmManager] updateObjectsWithClass:[OCTMessageAbstract class]
                                                           predicate:[NSPredicate predicateWithFormat:@"uniqueIdentifier IN %@",
                                                                      byRow.allKeys]
                                                         updateBlock:^(OCTMessageAbstract *row) {
        OCTGroupLiveSignatureKept *one = byRow[row.uniqueIdentifier];
        if (! one || ! row.messageText || ! [row.messageText.text isEqualToString:one.words]) {
            return;
        }
        row.messageText.authorSigTs = (int64_t)one.packet.timestamp;
        row.messageText.authorSig = one.packet.signature;
    }];
}

#pragma mark - KHANDAQ (GRP-28) a member's file in the history: its record (DESIGN-ngc-signed-history-sync.md 12)

/// KHANDAQ (GRP-28, iOS): the rows of the history of a chat that ask for their bytes at the same time. The row of a record
/// of a file in chunks past them waits for a tap: a serve carries up to 64 records, and the transfer keeps at most 16
/// files coming for all the groups.
static const NSUInteger kOCTGroupFileRecordFetchesMost = 4;

/// The reads of members' files for the hash their authors signed: one file at a time, off the main thread, as Android
/// reads them (GroupFileSignature.offTheToxThread).
static dispatch_queue_t OCTGroupFileSignatureChecks(void)
{
    static dispatch_queue_t queue;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        queue = dispatch_queue_create("ngc-group-file-signature-check", DISPATCH_QUEUE_SERIAL);
    });
    return queue;
}

/// Rule 11: what the author's signature a record proved covers, kept with the row of its file: the time it signed, the
/// hash of the whole file, the signature, the hash of the tail and the tail as it came (none while it is withheld).
static void OCTGroupFileRecordKeep(OCTGroupFileRecordPacket *record, OCTMessageFile *file)
{
    file.fileSigTs = (int64_t)record.timestamp;
    file.fileSha256 = record.fileSha256;
    file.fileSig = record.signature;
    file.fileTailSha256 = record.tailSha256;
    file.fileTail = record.tail.length > 0 ? record.tail : nil;
}

/// Rule 5: what a record that proves nothing says of the tail of its file, kept with the row it made: the hash, and the
/// tail as it came (none while it is withheld). The record's word, not a proof: the row keeps no signature, so the tail
/// serves its drawing alone (ChatGroupController tailBeforeBytes), and the row is no source of the file, no holder
/// serves it and no record goes of it (isSourcedGroupFileRow:, holderFileOfRow:..., recordFileOfMessage:...).
static void OCTGroupFileRecordKeepTail(OCTGroupFileRecordPacket *record, OCTMessageFile *file)
{
    file.fileTailSha256 = record.tailSha256;
    file.fileTail = record.tail.length > 0 ? record.tail : nil;
}

/// The signature a row kept, dropped with what it covers.
static void OCTGroupFileRecordForget(OCTMessageFile *file)
{
    file.fileSigTs = 0;
    file.fileSha256 = nil;
    file.fileSig = nil;
    file.fileTailSha256 = nil;
    file.fileTail = nil;
}

/**
 * Rule 5: a record of a member's file (02 53) from `serverPeerId` that the history sync took (OCTNgcGroupHistSync). One
 * whose signature does not verify with the author's key this device learned is dropped, and so is one of a file deleted
 * here. A file whose id is here gets no second row: a record that proves its author names the row of it nobody named.
 * Otherwise, when the budget of the run takes it, its row is new: a file of theirs before its bytes, dated by its time
 * and never later than it came, the author's when the signature proved it or the author sent the record and nobody's
 * else, keeping what the signature covers (rule 11), or what the record says of its tail when nothing proved it (rule
 * 5), drawn from its tail. A file in chunks then asks for its bytes when they come by themselves; a row of a new
 * member's session is read, and waits for a tap. Main thread, as the Realm.
 */
- (OCTNgcGroupHistSyncRecord)takeGroupFileRecord:(OCTGroupFileRecordPacket *)record
                                     groupNumber:(uint32_t)groupNumber
                                    serverPeerId:(uint32_t)serverPeerId
                                        peerName:(NSString *)peerName
                                      sessionRow:(BOOL)sessionRow
                                            fits:(BOOL)fits
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:YES];
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *serverKey = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:serverPeerId error:nil] uppercaseString];

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor one of a file the group's moderation keeps out, as one of a
    // file deleted here.
    if (! chat || chat.groupChatIdHex.length == 0 || serverKey.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE
        || [self isDeletedGroupFileInChat:chat msgIdHashHex:record.fileIdHex]
        || [self moderationKeepsOutHistoryInChat:chat
                                          author:record.authorKeyHex
                                          textId:0
                                       fileIdHex:record.fileIdHex
                                    dateInterval:(NSTimeInterval)record.timestamp]) {
        return OCTNgcGroupHistSyncRecordDropped;
    }

    [self setupSignedHistoryIfNeeded];
    const OCTGroupFileRecordProof proof = [self.signedHistory proofOfFileRecord:record groupNumber:groupNumber];

    if (proof == OCTGroupFileRecordProofForged) {
        return OCTNgcGroupHistSyncRecordDropped;
    }

    const BOOL proved = proof == OCTGroupFileRecordProofProved;
    NSString *displayName = record.displayName;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    NSPredicate *ofTheFile = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                              chat.uniqueIdentifier, record.fileIdHex];
    RLMResults<OCTMessageAbstract *> *here = [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:ofTheFile];

    if (here.count > 0) {
        if (! proved) {
            return OCTNgcGroupHistSyncRecordHeld;
        }
        NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray arrayWithCapacity:here.count];
        for (OCTMessageAbstract *row in here) {
            [rows addObject:row];
        }
        const OCTNgcGroupHistSyncRecord came = [self nameGroupFileRowsOf:here
                                                              withRecord:record
                                                             displayName:displayName
                                                                  inChat:chat];
        // KHANDAQ (GRP-28, rule 6): a member whose record said that it holds the file is a source of its bytes, the
        // first when its record named a row; a row whose bytes wait for a source asks for them.
        [self groupFileRecord:record
                  cameFromKey:serverKey
                  groupNumber:groupNumber
                  madeOrNamed:came == OCTNgcGroupHistSyncRecordNamed];
        if (record.holds) {
            for (OCTMessageAbstract *row in rows) {
                [self groupFileSourceMayHaveComeForRow:row inChat:chat groupNumber:groupNumber];
            }
        }
        return came;
    }

    if (! fits) {
        return OCTNgcGroupHistSyncRecordDropped;
    }

    const BOOL senderIsAuthor = [serverKey caseInsensitiveCompare:record.authorKeyHex] == NSOrderedSame;
    const uint32_t authorPeerId = [tox groupPeerIdForPublicKeyHex:record.authorKeyHex groupNumber:groupNumber error:nil];

    // As for the file of a 01 03: the member whose serve brings it (task 31, version 2.1).
    if (self.histSync.servedRowBlock) {
        self.histSync.servedRowBlock(chat, groupNumber, serverPeerId, record.authorKeyHex, 0, record.fileIdHex);
    }
    // Its row is drawn with its tail from the first time (docs/LARGE-FILES.md section 11.3).
    [OCTBeginTail keepTheirs:[OCTBeginTail tailOfRecordWithFileId:record.fileId name:record.name tail:record.tail]
                      fileId:record.fileIdHex];

    void (^keepFromRecord)(OCTMessageFile *) = nil;

    if (proved) {
        keepFromRecord = ^(OCTMessageFile *file) {
            OCTGroupFileRecordKeep(record, file);
        };
    }
    else {
        // KHANDAQ (GRP-28, rule 5): one that proves nothing gives the row the hash of its tail and its tail, for its
        // drawing alone.
        keepFromRecord = ^(OCTMessageFile *file) {
            OCTGroupFileRecordKeepTail(record, file);
        };
    }

    OCTMessageAbstract *row = [self addSyncedGroupFileInChat:chat
                                                    fileName:displayName
                                                    filePath:@""
                                                    fileSize:record.size
                                                     fileUTI:[self fileUTIFromFileName:displayName]
                                                      peerId:authorPeerId
                                                    peerName:peerName
                                             senderPubkeyHex:record.authorKeyHex
                                                msgIdHashHex:record.fileIdHex
                                                dateInterval:(NSTimeInterval)record.timestamp
                                            relayerPubkeyHex:serverKey
                                                   fileBlock:keepFromRecord];

    if (! row) {
        return OCTNgcGroupHistSyncRecordDropped;
    }

    // The author's own copy names it, as a file of the author's 01 03 does (inbox #88).
    if (senderIsAuthor) {
        [self.signedHistory recordAuthorRelayedFileForGroupId:chat.groupChatIdHex
                                                 msgIdHashHex:row.messageFile.groupMsgIdHashHex
                                                 authorPubHex:row.messageFile.groupSenderPubkey
                                                        rowId:row.uniqueIdentifier];
    }

    // KHANDAQ (GRP-28, rule 6): its sources, when the record said that its sender holds the file: that member first.
    if (proved) {
        [self groupFileRecord:record cameFromKey:serverKey groupNumber:groupNumber madeOrNamed:YES];
    }

    if (sessionRow) {
        [self markNewMemberHistoryRowRead:row inChat:chat];
    }
    else {
        [self fetchGroupFileRecordRowIfItComesByItself:row inChat:chat authorPeerId:authorPeerId];
    }

    return OCTNgcGroupHistSyncRecordStored;
}

/// Rule 6: the record of a file proved its author and came from the member of `senderKey`: when it said that it holds
/// the file, that member is a source of the file's bytes, the first when its record made a row or named one.
- (void)groupFileRecord:(OCTGroupFileRecordPacket *)record
            cameFromKey:(NSString *)senderKey
            groupNumber:(uint32_t)groupNumber
            madeOrNamed:(BOOL)madeOrNamed
{
    [self setupFileTransferIfNeeded];
    [self.fileTransfer.sources recordCameInGroupNumber:groupNumber
                                             fileIdHex:record.fileIdHex
                                          authorKeyHex:record.authorKeyHex
                                          senderKeyHex:senderKey
                                                 holds:record.holds
                                           madeOrNamed:madeOrNamed
                                                 nowMs:OCTGroupFileSourcesNowMs()];
}

/// Rule 5: whether a record that proves its author names `row` (Android's namedBy): a member's row of the history nobody
/// named (no signature kept, not served by its author), of the author the record names, with the size and the name it
/// signed, as the row came with them.
- (BOOL)isGroupFileRow:(OCTMessageAbstract *)row
         namedByRecord:(OCTGroupFileRecordPacket *)record
           displayName:(NSString *)displayName
               groupId:(NSString *)groupId
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;

    if (! file || ! row.groupHistorySync || file.fileSig.length > 0 || file.groupSenderPubkey.length == 0
        || [file.groupSenderPubkey caseInsensitiveCompare:record.authorKeyHex] != NSOrderedSame
        || (uint64_t)file.fileSize != record.size || ! [file.fileName isEqualToString:displayName]) {
        return NO;
    }

    return ! [self.signedHistory isFileRowRelayedByAuthorForGroupId:groupId
                                                       msgIdHashHex:file.groupMsgIdHashHex
                                                       authorPubHex:file.groupSenderPubkey
                                                              rowId:row.uniqueIdentifier];
}

/**
 * Rule 5: the rows of a file here that a record proving its author names (Android's nameHere). Each keeps what the
 * signature covers at once while its bytes are not here (a preview of a new member's session is not its bytes), or once
 * its bytes here, read off the main thread, have the signed hash. Named when the record names one, else Held.
 */
- (OCTNgcGroupHistSyncRecord)nameGroupFileRowsOf:(RLMResults<OCTMessageAbstract *> *)here
                                      withRecord:(OCTGroupFileRecordPacket *)record
                                     displayName:(NSString *)displayName
                                          inChat:(OCTChat *)chat
{
    NSString *groupId = chat.groupChatIdHex;
    NSMutableArray<OCTMessageAbstract *> *named = [NSMutableArray new];

    for (OCTMessageAbstract *row in here) {
        if ([self isGroupFileRow:row namedByRecord:record displayName:displayName groupId:groupId]) {
            [named addObject:row];
        }
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    __weak typeof(self) weakSelf = self;

    for (OCTMessageAbstract *row in named) {
        OCTMessageFile *file = row.messageFile;
        NSString *path = [file storedFilePath];
        const BOOL bytesHere = file.fileType == OCTMessageFileTypeReady && path.length > 0
            && ! [self isNewMemberHistoryPreviewInChat:chat msgIdHex:file.groupMsgIdHashHex];

        if (! bytesHere) {
            [realmManager updateObject:file withBlock:^(OCTMessageFile *theFile) {
                OCTGroupFileRecordKeep(record, theFile);
            }];
            continue;
        }

        NSString *rowId = row.uniqueIdentifier;
        BOOL (^rowGone)(void) = [self stopOnceGroupRowIsGone:rowId];
        dispatch_async(OCTGroupFileSignatureChecks(), ^{
            NSData *sha256 = [OCTGroupFileSignature sha256OfStoredFileAtPath:path stop:rowGone];
            if (! [sha256 isEqualToData:record.fileSha256]) {
                // None when the read stopped, its row or its file gone.
                if (sha256) {
                    OCTLogInfo(@"NGC group file %@: its bytes here are not the ones its author signed: not named",
                               [record.fileIdHex substringToIndex:8]);
                }
                return;
            }
            dispatch_async(dispatch_get_main_queue(), ^{
                __strong typeof(weakSelf) self = weakSelf;
                OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
                OCTMessageAbstract *again = manager ? [manager objectWithUniqueIdentifier:rowId class:[OCTMessageAbstract class]]
                                                    : nil;

                // Still nobody's, and still here whole.
                if (! again || ! [self isGroupFileRow:again namedByRecord:record displayName:displayName groupId:groupId]
                    || again.messageFile.fileType != OCTMessageFileTypeReady) {
                    return;
                }
                [manager updateObject:again.messageFile withBlock:^(OCTMessageFile *theFile) {
                    OCTGroupFileRecordKeep(record, theFile);
                }];
            });
        });
    }

    return named.count > 0 ? OCTNgcGroupHistSyncRecordNamed : OCTNgcGroupHistSyncRecordHeld;
}

/**
 * Rule 5 and docs/LARGE-FILES.md section 2: a member's row of the history of a file in chunks asks for its bytes by
 * itself when the downloads setting takes them now, a source of them is in the group and fewer than
 * kOCTGroupFileRecordFetchesMost rows of the history of the chat are coming. Its source: for a row that keeps its
 * author's signature, its author or a member whose record said it holds the file (rule 6); for any other row its author.
 * A row that waits, kept back by its member hidden here (GRP-09), by no source in the group or by the setting, carries
 * the mark of a row kept back (OCTMessageFilePausedByKeptBack) and asks once they let it, when it is drawn or its author
 * or a source comes (groupFileRowDrawn:, groupFileSourceJoinedGroupNumber:peerId:); the count refusing it takes the
 * mark, and it waits for a tap. A row without its author's signature whose author is not in the group stays as it is:
 * as its record comes, it waits for a tap from then on. A row that asked here and stopped coming stays as it is when it
 * does not ask. Never in Khandaq Community. A file of one packet comes whole in the 01 03 right after its record.
 */
- (void)fetchGroupFileRecordRowIfItComesByItself:(OCTMessageAbstract *)row
                                          inChat:(OCTChat *)chat
                                    authorPeerId:(uint32_t)authorPeerId
{
    OCTMessageFile *file = row.messageFile;

    if (! [OCTNgcGroupFileTransfer shouldUseChunkedTransferForFileSize:(uint64_t)file.fileSize]
        || [OCTNewMemberHistory isCommunityChatId:chat.groupChatIdHex]) {
        return;
    }

    const BOOL sourced = [self isSourcedGroupFileRow:row];

    if (! sourced && authorPeerId == 0) {
        return;
    }

    BOOL (^rule)(OCTChat *, NSString *, OCTToxFileSize) = self.groupFileComesByItself;

    if ([self isGroupMemberHiddenWithKey:file.groupSenderPubkey]
        || (sourced && ! [self hasSourceOfGroupFileRow:row inChat:chat])
        || (rule && ! rule(chat, file.fileName ?: @"", file.fileSize))) {
        [self groupFileRow:row inChat:chat keptBack:YES];
        return;
    }

    NSPredicate *coming = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND groupHistorySync == YES AND messageFile.fileType == %d",
                           chat.uniqueIdentifier, (int)OCTMessageFileTypeLoading];

    if ([[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:coming].count
        >= kOCTGroupFileRecordFetchesMost) {
        [self groupFileRow:row inChat:chat keptBack:NO];
        return;
    }

    [self fetchGroupFileForMessage:row error:nil];
}

/**
 * Rule 5: the row a record made that takes `fileData` from `serverPeerId` now (Android's fillOf and previewOver): a
 * member's row whose bytes are neither here nor coming. One that keeps its author's signature takes only bytes of the
 * signed size and hash; one of the history its author named, only bytes its author serves; one nobody named, any. A
 * preview of a new member's session goes only into a row of the history its server relayed. Never in Khandaq Community,
 * where such a row waits for a tap, nor a file the person stopped here, nor one the downloads setting would not take by
 * itself now. Main thread, as the Realm.
 */
- (nullable OCTMessageAbstract *)groupFileRecordRowInChat:(OCTChat *)chat
                                              groupNumber:(uint32_t)groupNumber
                                             serverPeerId:(uint32_t)serverPeerId
                                                authorKey:(NSString *)authorKey
                                                fileIdHex:(NSString *)fileIdHex
                                                 fileData:(NSData *)fileData
                                                  preview:(BOOL)preview
{
    OCTMessageAbstract *row = [[self.dataSource managerGetRealmManager] groupMessageWithGroupMsgIdHashHex:fileIdHex
                                                                                             senderPubkey:authorKey
                                                                                                     chat:chat];
    OCTMessageFile *file = row.messageFile;
    NSString *serverKey = [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                        peerId:serverPeerId
                                                                                         error:nil];
    const BOOL waits = file.fileType == OCTMessageFileTypeWaitingConfirmation
        || (file.fileType == OCTMessageFileTypeCanceled && (file.pausedBy & OCTMessageFilePausedByUserCancel) == 0);

    if (! file || [row isOutgoing] || ! waits || fileData.length == 0 || serverKey.length == 0
        || file.groupSenderPubkey.length == 0 || [OCTNewMemberHistory isCommunityChatId:chat.groupChatIdHex]) {
        return nil;
    }

    if (preview) {
        if (! row.groupHistorySync || row.groupRelayerPubkey.length == 0
            || [row.groupRelayerPubkey caseInsensitiveCompare:serverKey] != NSOrderedSame) {
            return nil;
        }
    }
    else if (file.fileSha256.length == kOCTGroupFileSignatureHashLength) {
        if ((uint64_t)file.fileSize != fileData.length || ! [OCTNgcHistSigSha256(fileData) isEqualToData:file.fileSha256]) {
            return nil;
        }
    }
    else if (! row.groupHistorySync) {
        return nil;
    }
    else {
        [self setupSignedHistoryIfNeeded];
        const BOOL authorsRow = [self.signedHistory isFileRowRelayedByAuthorForGroupId:chat.groupChatIdHex
                                                                          msgIdHashHex:file.groupMsgIdHashHex
                                                                          authorPubHex:file.groupSenderPubkey
                                                                                 rowId:row.uniqueIdentifier];
        if (authorsRow && [serverKey caseInsensitiveCompare:file.groupSenderPubkey] != NSOrderedSame) {
            return nil;
        }
    }

    if ([self isGroupMemberHiddenWithKey:file.groupSenderPubkey]) {
        return nil;
    }

    BOOL (^rule)(OCTChat *, NSString *, OCTToxFileSize) = self.groupFileComesByItself;

    return (! rule || rule(chat, file.fileName ?: @"", (OCTToxFileSize)fileData.length)) ? row : nil;
}

/// Rule 5: the record's row takes the bytes written at `filePath`: its file here whole, or its picture as a preview; the
/// size it says is theirs. A row of the history nobody named that its author fills is the author's from now (Android's
/// FILL_AND_NAME).
- (BOOL)fillGroupFileRecordRow:(OCTMessageAbstract *)row
                   groupNumber:(uint32_t)groupNumber
                  serverPeerId:(uint32_t)serverPeerId
                      filePath:(NSString *)filePath
                      fileData:(NSData *)fileData
                       preview:(BOOL)preview
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;
    OCTChat *chat = file ? [self chatForGroupNumber:groupNumber] : nil;

    if (! file || ! chat || filePath.length == 0) {
        return NO;
    }

    NSString *serverKey = [[self.dataSource managerGetTox] groupPeerPublicKeyHexForGroupNumber:groupNumber
                                                                                        peerId:serverPeerId
                                                                                         error:nil];
    [self setupSignedHistoryIfNeeded];
    const BOOL names = ! preview && row.groupHistorySync && file.fileSig.length == 0 && serverKey.length > 0
        && [serverKey caseInsensitiveCompare:file.groupSenderPubkey] == NSOrderedSame
        && ! [self.signedHistory isFileRowRelayedByAuthorForGroupId:chat.groupChatIdHex
                                                       msgIdHashHex:file.groupMsgIdHashHex
                                                       authorPubHex:file.groupSenderPubkey
                                                              rowId:row.uniqueIdentifier];

    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
        [theFile internalSetFilePath:filePath];
        theFile.fileType = OCTMessageFileTypeReady;
        theFile.fileSize = (OCTToxFileSize)fileData.length;
        theFile.groupTransferProgress = 1.0f;
        theFile.pausedBy = OCTMessageFilePausedByNone;
    }];

    if (names) {
        [self.signedHistory recordAuthorRelayedFileForGroupId:chat.groupChatIdHex
                                                 msgIdHashHex:file.groupMsgIdHashHex
                                                 authorPubHex:file.groupSenderPubkey
                                                        rowId:row.uniqueIdentifier];
    }

    return YES;
}

/**
 * Rule 5: the author's own BEGIN of a file, from the author's peer, names the row of the history of that file that nobody
 * named while its bytes are not here (Android's namedByItsBegin), whether they come now or on a tap, as the author's
 * live copy names a text (section 10). A row that waits says the name, the size and the tail the BEGIN says: the tail
 * as it waits for its 02 52 (OCTGroupFileOffers), never one of a 01 11. The row keeps the hash of that tail, still no
 * proof: it keeps no signature.
 */
- (void)nameGroupFileRow:(nullable OCTMessageAbstract *)row
          byBeginFromKey:(NSString *)senderKey
                fileName:(NSString *)fileName
                fileSize:(uint64_t)fileSize
                  inChat:(nullable OCTChat *)chat
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;

    if (! file || chat.groupChatIdHex.length == 0 || ! row.groupHistorySync || file.fileSig.length > 0
        || fileName.length == 0 || fileSize < 1 || senderKey.length == 0 || file.groupSenderPubkey.length == 0
        || [file.groupSenderPubkey caseInsensitiveCompare:senderKey] != NSOrderedSame) {
        return;
    }

    const BOOL waits = file.fileType != OCTMessageFileTypeReady;

    if (! waits && ! [self isNewMemberHistoryPreviewInChat:chat msgIdHex:file.groupMsgIdHashHex]) {
        return;
    }

    [self setupSignedHistoryIfNeeded];

    if ([self.signedHistory isFileRowRelayedByAuthorForGroupId:chat.groupChatIdHex
                                                  msgIdHashHex:file.groupMsgIdHashHex
                                                  authorPubHex:file.groupSenderPubkey
                                                         rowId:row.uniqueIdentifier]) {
        return;
    }

    if (waits && (! [file.fileName isEqualToString:fileName] || (uint64_t)file.fileSize != fileSize)) {
        NSString *fileUTI = [self fileUTIFromFileName:fileName];
        [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
            theFile.fileName = fileName;
            theFile.fileSize = (OCTToxFileSize)fileSize;
            theFile.fileUTI = fileUTI;
        }];
    }

    // KHANDAQ (GRP-28, rule 5): over the tail the record of another member said, the row is drawn with the one its
    // author's BEGIN says alone. A BEGIN this device did not keep, and a 01 11, leave the hash as it was.
    NSData *tail = waits ? [self.groupFileOffers tailOfBeginOfFileIdHex:file.groupMsgIdHashHex
                                                                fromKey:senderKey
                                                               groupKey:chat.uniqueIdentifier
                                                                   size:fileSize
                                                                  nowMs:OCTGroupWrittenNowMs()]
                         : nil;

    if (tail) {
        NSData *tailSha256 = OCTNgcHistSigSha256(tail);
        [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
            theFile.fileTailSha256 = tailSha256;
            theFile.fileTail = tail.length > 0 ? tail : nil;
        }];
    }

    [self.signedHistory recordAuthorRelayedFileForGroupId:chat.groupChatIdHex
                                             msgIdHashHex:file.groupMsgIdHashHex
                                             authorPubHex:file.groupSenderPubkey
                                                    rowId:row.uniqueIdentifier];
}

/**
 * Rules 3, 5 and 6: all the bytes of a member's file came in chunks, each from the peer of `senderKey`, the key its
 * transfer is bound to (audit F-5), and are its row's file now; for a row of the history that keeps its author's
 * signature, the key of the source they came from, nil when it is not known. A row of the history whose author sent
 * them is the author's from now: the author's BEGIN that answers our REQUEST names it on Android, and here the transfer
 * a fetch opened takes that BEGIN as its own and tells nothing of it. A member that holds the file names no row. A row
 * that keeps its author's signature keeps it only while they have the signed hash, and stays the author's without it,
 * as they came from the author.
 */
- (void)groupFileRow:(nullable OCTMessageAbstract *)row
    cameWholeFromKey:(nullable NSString *)senderKey
              inChat:(OCTChat *)chat
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;

    if (! file) {
        return;
    }

    if (row.groupHistorySync && chat.groupChatIdHex.length > 0 && senderKey.length > 0
        && file.groupSenderPubkey.length > 0 && [file.groupSenderPubkey caseInsensitiveCompare:senderKey] == NSOrderedSame) {
        [self setupSignedHistoryIfNeeded];

        if (! [self.signedHistory isFileRowRelayedByAuthorForGroupId:chat.groupChatIdHex
                                                       msgIdHashHex:file.groupMsgIdHashHex
                                                       authorPubHex:file.groupSenderPubkey
                                                              rowId:row.uniqueIdentifier]) {
            [self.signedHistory recordAuthorRelayedFileForGroupId:chat.groupChatIdHex
                                                     msgIdHashHex:file.groupMsgIdHashHex
                                                     authorPubHex:file.groupSenderPubkey
                                                            rowId:row.uniqueIdentifier];
        }
    }

    [self checkSignedHashOfGroupFileRow:row];
}

/**
 * Rules 3 and 6: a row that keeps its author's signature reads its file off the main thread, and a hash other than the
 * signed one drops the signature; the file stays as it is, the author's, as it came from the author's peer (Android's
 * GroupFileSignature.afterComplete). A read stopped by its row or its file gone says nothing of the bytes (main,
 * 23.12.2026: a row or a file deleted ends the read of its file).
 */
- (void)checkSignedHashOfGroupFileRow:(nullable OCTMessageAbstract *)row
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;
    NSData *signedHash = file.fileSha256;
    NSString *path = file.fileType == OCTMessageFileTypeReady ? [file storedFilePath] : nil;
    NSString *rowId = row.uniqueIdentifier;

    if (signedHash.length != kOCTGroupFileSignatureHashLength || path.length == 0 || rowId.length == 0) {
        return;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): what the read finds answers a member that
    // asks this device alone for the file, in this run (OCTGroupFileHolderServe).
    OCTGroupFileHolderServe *holderServe = self.holderServe;
    OCTChat *chat = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:row.chatUniqueIdentifier
                                                                                   class:[OCTChat class]];
    const int32_t groupNumber = (chat && ! chat.isInvalidated) ? chat.groupNumber : -1;
    NSString *fileIdHex = file.groupMsgIdHashHex;
    __weak typeof(self) weakSelf = self;
    BOOL (^rowGone)(void) = [self stopOnceGroupRowIsGone:rowId];
    dispatch_async(OCTGroupFileSignatureChecks(), ^{
        NSData *sha256 = [OCTGroupFileSignature sha256OfStoredFileAtPath:path stop:rowGone];
        if (sha256 && groupNumber >= 0 && fileIdHex.length > 0) {
            [holderServe setChecked:[sha256 isEqualToData:signedHash]
                          fileIdHex:fileIdHex
                        groupNumber:(uint32_t)groupNumber
                             sha256:signedHash];
        }
        // The row gone is looked up again below.
        if ([sha256 isEqualToData:signedHash] || (! sha256 && ! [[NSFileManager defaultManager] fileExistsAtPath:path])) {
            return;
        }
        dispatch_async(dispatch_get_main_queue(), ^{
            __strong typeof(weakSelf) self = weakSelf;
            OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
            OCTMessageAbstract *again = manager ? [manager objectWithUniqueIdentifier:rowId class:[OCTMessageAbstract class]]
                                                : nil;
            OCTMessageFile *theFile = again.isInvalidated ? nil : again.messageFile;

            if (! [theFile.fileSha256 isEqualToData:signedHash]) {
                return;
            }
            OCTLogInfo(@"NGC group file %@: its bytes are not the ones its author signed: the signature is dropped",
                       [theFile.groupMsgIdHashHex substringToIndex:MIN((NSUInteger)8, theFile.groupMsgIdHashHex.length)]);
            [manager updateObject:theFile withBlock:^(OCTMessageFile *f) {
                OCTGroupFileRecordForget(f);
            }];
        });
    });
}

/// A stop for the read of the file of the row `rowId` (OCTGroupFileSignature sha256OfStoredFileAtPath:stop:): YES once the
/// row is gone, as the main thread finds it at most once a second.
- (BOOL (^)(void))stopOnceGroupRowIsGone:(NSString *)rowId
{
    __weak typeof(self) weakSelf = self;
    return [OCTGroupFileSignature stopAskingMainQueue:^BOOL {
        __strong typeof(weakSelf) self = weakSelf;
        OCTMessageAbstract *row = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:rowId
                                                                                                 class:[OCTMessageAbstract class]];
        return ! row || row.isInvalidated;
    }];
}

#pragma mark - KHANDAQ (GRP-28) a file's signature right after its offer (DESIGN-ngc-signed-history-sync.md 12, 2 and 3)

/// The hashes of files of ours kept for their next sends (ownFileHashes), at most.
static const NSUInteger kOCTGroupOwnFileHashesMost = 64;

/// Rule 2: the key that signs a file of ours, ready before its send starts (the queue that sends reads only a key
/// prepared before), and the hash its row keeps from a send before, so its file is not read for it again. Main thread.
- (void)prepareOwnFileSignatureOfRow:(nullable OCTMessageAbstract *)row groupNumber:(uint32_t)groupNumber
{
    [self setupSignedHistoryIfNeeded];
    [self.signedHistory prepareKeyForGroupNumber:groupNumber];

    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;
    if (file.groupMsgIdHashHex.length > 0 && file.fileSha256.length == kOCTGroupFileSignatureHashLength) {
        [self keepOwnFileHash:file.fileSha256 msgIdHex:file.groupMsgIdHashHex];
    }
}

- (void)keepOwnFileHash:(NSData *)sha256 msgIdHex:(NSString *)msgIdHex
{
    NSMutableDictionary<NSString *, NSData *> *hashes = self.ownFileHashes;
    @synchronized (hashes) {
        hashes[msgIdHex.lowercaseString] = sha256;
        while (hashes.count > kOCTGroupOwnFileHashesMost) {
            [hashes removeObjectForKey:hashes.allKeys.firstObject];
        }
    }
}

/**
 * Rule 2: the 02 52 of the offer of a file of ours (ownFileSignatureBlock), on the queue that sends it: our signing key's
 * signature over the pre-image of rule 1 of the offer, its time and the hash of the whole file. A 01 11 carries its
 * bytes; a file in chunks is read for its hash once (ownFileHashOfPath:...). Nil for an offer of v2, in a group with no
 * key prepared, or when the file cannot be read. Our row keeps what was signed, for the records of the file (rule 4).
 */
- (nullable NSData *)ownFileSignatureOfOffer:(NSData *)offerPacket
                                 groupNumber:(uint32_t)groupNumber
                                    msgIdHex:(NSString *)msgIdHex
                                    filePath:(NSString *)filePath
                                        stop:(BOOL (^)(void))stop
{
    OCTGroupFileOffer *offer = [OCTGroupFileSignature offerOfPacket:offerPacket];
    OCTNgcSignedHistory *signedHistory = self.signedHistory;

    if (! offer || ! signedHistory || [offer.fileIdHex caseInsensitiveCompare:msgIdHex] != NSOrderedSame) {
        return nil;
    }

    __block NSString *groupIdHex = nil;
    __block NSString *selfKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        groupIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
        selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }];
    NSData *groupId = [OCTNgcHskStore dataFromHex:groupIdHex];
    NSData *authorKey = [OCTNgcHskStore dataFromHex:selfKey];

    if (groupId.length != kOCTNgcHistSigGroupIdSize || authorKey.length != kOCTNgcHistSigPubKeySize) {
        return nil;
    }

    NSData *sha256 = offer.dataSha256 ?: [self ownFileHashOfPath:filePath groupNumber:groupNumber msgIdHex:msgIdHex stop:stop];
    NSData *preimage = sha256 ? [OCTGroupFileSignature preimageWithGroupId:groupId
                                                                 authorKey:authorKey
                                                                     offer:offer
                                                                 timestamp:offer.created
                                                                fileSha256:sha256]
                              : nil;
    NSData *signature = [signedHistory ownFileSignatureOfPreimage:preimage groupIdHex:groupIdHex];
    NSData *packet = signature ? [OCTGroupFileSignature packetWithFileId:offer.fileId
                                                               timestamp:offer.created
                                                              fileSha256:sha256
                                                               signature:signature]
                               : nil;
    OCTGroupFileSignaturePacket *signedPacket = packet ? [OCTGroupFileSignature readPacket:packet] : nil;

    if (! signedPacket) {
        return nil;
    }

    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        [self keepFileSignature:signedPacket offer:offer onRow:[self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex]];
    });
    return packet;
}

/**
 * Rule 2: the hash of a file of ours in chunks: the one kept, or its file read for it on the queue that sends it, never on
 * the main thread, a piece at a time (OCTGroupFileSignature sha256OfStoredFileAtPath:stop:). The read stops once the
 * file is cancelled, once its row is gone and once the file is (main, 23.12.2026).
 */
- (nullable NSData *)ownFileHashOfPath:(NSString *)filePath
                           groupNumber:(uint32_t)groupNumber
                              msgIdHex:(NSString *)msgIdHex
                                  stop:(BOOL (^)(void))stop
{
    NSMutableDictionary<NSString *, NSData *> *hashes = self.ownFileHashes;
    NSData *kept = nil;
    @synchronized (hashes) {
        kept = hashes[msgIdHex.lowercaseString];
    }
    if (kept) {
        return kept;
    }

    __weak typeof(self) weakSelf = self;
    BOOL (^rowGone)(void) = [OCTGroupFileSignature stopAskingMainQueue:^BOOL {
        __strong typeof(weakSelf) self = weakSelf;
        return ! [self ownGroupFileRowForGroupNumber:groupNumber msgIdHex:msgIdHex];
    }];
    NSData *sha256 = [OCTGroupFileSignature sha256OfStoredFileAtPath:filePath stop:^BOOL {
        return (stop && stop()) || rowGone();
    }];

    if (sha256) {
        [self keepOwnFileHash:sha256 msgIdHex:msgIdHex];
    }
    return sha256;
}

/// Rules 2 and 3: a row keeps the signature of its file and what it covers: the time and the hash its 02 52 says, the
/// signature, the hash of the tail of the offer and that tail (none for a 01 11). YES when it did not keep them so yet.
- (BOOL)keepFileSignature:(OCTGroupFileSignaturePacket *)packet
                    offer:(OCTGroupFileOffer *)offer
                    onRow:(nullable OCTMessageAbstract *)row
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;
    NSData *tailSha256 = OCTNgcHistSigSha256(offer.tail);

    if (! file || ! packet || tailSha256.length != kOCTGroupFileSignatureHashLength) {
        return NO;
    }
    if ((uint64_t)file.fileSigTs == packet.timestamp && [file.fileSha256 isEqualToData:packet.fileSha256]
        && [file.fileSig isEqualToData:packet.signature] && [file.fileTailSha256 isEqualToData:tailSha256]) {
        return NO;
    }
    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
        theFile.fileSigTs = (int64_t)packet.timestamp;
        theFile.fileSha256 = packet.fileSha256;
        theFile.fileSig = packet.signature;
        theFile.fileTailSha256 = tailSha256;
        theFile.fileTail = offer.tail.length > 0 ? offer.tail : nil;
    }];
    return YES;
}

/// Rule 3: a BEGIN of v1 or a 01 11 of a member, from the peer of `fromKey`, waits for the 02 52 its author sends right
/// after it. The bytes of a 01 11, at most 36,701, are hashed as they came, never read from a file.
- (void)noteGroupFileOffer:(NSData *)data groupNumber:(uint32_t)groupNumber fromKey:(nullable NSString *)fromKey
{
    OCTGroupFileOffer *offer = fromKey.length > 0 ? [OCTGroupFileSignature offerOfPacket:data] : nil;
    OCTChat *chat = offer ? [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber] : nil;

    if (! chat) {
        return;
    }
    if (! self.groupFileOffers) {
        self.groupFileOffers = [OCTGroupFileOffers new];
    }
    [self.groupFileOffers noteOffer:offer fromKey:fromKey groupKey:chat.uniqueIdentifier nowMs:OCTGroupWrittenNowMs()];
}

/**
 * Rule 3: a 02 52 of a member, the peer toxcore names. It is kept with that member's rows of the file when the BEGIN or
 * the 01 11 of the file came from the same peer less than kOCTGroupFileSignatureOfferKeptMs ago, this device learned the
 * member's signing key live, it verifies over the pre-image of that offer with its time and hash, and the bytes of a
 * 01 11 have that hash; it stays with the offer for a row of the file made after it. Otherwise nothing is kept, and
 * nothing is said.
 */
- (void)takeFileSignaturePacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTGroupFileSignaturePacket *packet = self.groupFileOffers ? [OCTGroupFileSignature readPacket:data] : nil;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = packet ? [realmManager chatWithGroupNumber:groupNumber] : nil;

    if (! chat) {
        return;
    }

    __block NSString *senderKey = nil;
    __block NSString *groupIdHex = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        senderKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
        // The group's id as toxcore says it, as the author's own 02 52 takes it (ownFileSignatureOfOffer:...).
        groupIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
    }];
    OCTGroupFileOffer *offer = senderKey.length == 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE
        ? [self.groupFileOffers offerOfFileIdHex:packet.fileIdHex
                                         fromKey:senderKey
                                        groupKey:chat.uniqueIdentifier
                                           nowMs:OCTGroupWrittenNowMs()]
        : nil;

    // The bytes of a 01 11 came with it: a hash other than theirs is not of the file it offered.
    if (! offer || (offer.dataSha256 && ! [offer.dataSha256 isEqualToData:packet.fileSha256])) {
        return;
    }

    [self setupSignedHistoryIfNeeded];
    NSData *signingKey = [self.signedHistory learnedSigningKeyForGroupNumber:groupNumber authorPubHex:senderKey];
    NSData *preimage = signingKey ? [OCTGroupFileSignature preimageWithGroupId:[OCTNgcHskStore dataFromHex:groupIdHex] ?: [NSData data]
                                                                     authorKey:[OCTNgcHskStore dataFromHex:senderKey] ?: [NSData data]
                                                                         offer:offer
                                                                     timestamp:packet.timestamp
                                                                    fileSha256:packet.fileSha256]
                                  : nil;

    if (! preimage || ! OCTNgcHistSigVerify(preimage, packet.signature, signingKey)) {
        return;
    }

    [self.groupFileOffers holdPacket:packet ofOffer:offer fromKey:senderKey groupKey:chat.uniqueIdentifier];

    NSPredicate *predicate = [NSPredicate predicateWithFormat:
                              @"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@ "
                              @"AND messageFile.groupSenderPubkey ==[c] %@",
                              chat.uniqueIdentifier, packet.fileIdHex, senderKey];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    for (OCTMessageAbstract *row in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:predicate]) {
        [rows addObject:row];
    }
    for (OCTMessageAbstract *row in rows) {
        [self keepFileSignature:packet offer:offer onMembersRow:row inChat:chat];
    }
}

/// Rule 3: a member's row of a file made after the 02 52 of its offer came keeps the one that verified.
- (void)takeHeldFileSignatureForRow:(nullable OCTMessageAbstract *)row
                             inChat:(OCTChat *)chat
                            fromKey:(nullable NSString *)fromKey
{
    NSString *fileIdHex = row.isInvalidated ? nil : row.messageFile.groupMsgIdHashHex;

    if (! self.groupFileOffers || fileIdHex.length == 0 || fromKey.length == 0 || ! chat || chat.isInvalidated) {
        return;
    }

    const int64_t nowMs = OCTGroupWrittenNowMs();
    OCTGroupFileSignaturePacket *packet = [self.groupFileOffers heldPacketOfFileIdHex:fileIdHex
                                                                              fromKey:fromKey
                                                                             groupKey:chat.uniqueIdentifier
                                                                                nowMs:nowMs];
    OCTGroupFileOffer *offer = packet ? [self.groupFileOffers offerOfFileIdHex:fileIdHex
                                                                       fromKey:fromKey
                                                                      groupKey:chat.uniqueIdentifier
                                                                         nowMs:nowMs]
                                      : nil;
    if (offer) {
        [self keepFileSignature:packet offer:offer onMembersRow:row inChat:chat];
    }
}

/// Rule 3: a member's row keeps a 02 52 that verified, and its bytes, once all here, are read for the signed hash off the
/// main thread (checkSignedHashOfGroupFileRow:); a preview of a new member's session is not its bytes.
- (void)keepFileSignature:(OCTGroupFileSignaturePacket *)packet
                    offer:(OCTGroupFileOffer *)offer
             onMembersRow:(OCTMessageAbstract *)row
                   inChat:(OCTChat *)chat
{
    if ([self keepFileSignature:packet offer:offer onRow:row]
        && ! [self isNewMemberHistoryPreviewInChat:chat msgIdHex:row.messageFile.groupMsgIdHashHex]) {
        [self checkSignedHashOfGroupFileRow:row];
    }
}

#pragma mark - KHANDAQ (GRP-28) the records of a serve (DESIGN-ngc-signed-history-sync.md 12, rule 4)

/// The 130 minutes a serve walks (OCTRealmManager groupHistorySyncPacketsForGroupNumber:now:packetFromMessage:).
static const NSTimeInterval kOCTGroupFileRecordRecentSeconds = 130 * 60;

/// Flag bit 1 of the record of a file of ours: a 01 14 for it gets it (sentGroupFilePathForGroupNumber:msgIdHex:). A file
/// of the second space says no: the plain copy the answer reads is made only when a 01 14 comes.
static BOOL OCTGroupFileRecordHoldsOwnFile(OCTMessageAbstract *row)
{
    OCTMessageFile *file = row.messageFile;
    NSString *filePath = [file filePath];

    return filePath.length > 0 && file.fileType != OCTMessageFileTypeCanceled && ! [OCTSpaceFiles isInSpace:filePath]
           && [OCTNgcGroupFileTransfer sentFileAtPath:filePath servableWithSize:(uint64_t)file.fileSize sentAt:row.dateInterval];
}

/// The end and the record of each file of `files`, in its place among `packets`, each with its file.
- (void)appendRecordsOfFiles:(NSArray<OCTGroupFileRecordFile *> *)files
                   toPackets:(NSMutableArray<OCTNgcHistoryServePacket *> *)packets
{
    for (OCTGroupFileRecordFile *file in files) {
        if (file.end) {
            [packets addObject:OCTNgcHistoryServePacketOfRecord(file.end, file)];
        }
        if (file.record) {
            [packets addObject:OCTNgcHistoryServePacketOfRecord(file.record, file)];
        }
    }
}

/**
 * Rule 4: the file of `message` as a serve may give it a record (OCTGroupFileRecordPlan): a file of v1 of ours, or a
 * member's that came first hand, never a private, pending or restored one, with its id and the key of its author, ours
 * or the one frozen on its row; nil for any other row. On the queue of the realm: it reads the message and what its
 * caller read before, never the realm manager.
 */
- (nullable OCTGroupFileRecordFile *)recordFileOfMessage:(OCTMessageAbstract *)message
                                             groupNumber:(uint32_t)groupNumber
                                                 selfKey:(nullable NSString *)selfKey
                                                histSync:(nullable OCTNgcGroupHistSync *)histSync
                                              autoDelete:(nullable OCTAutoDeleteBook *)autoDelete
                                              servedChat:(nullable OCTChat *)servedChat
{
    OCTMessageFile *messageFile = message.messageFile;

    if (! messageFile || ! histSync || message.groupHistorySync || message.groupPrivateMessage || message.groupSystemMessage
        || message.groupPendingSend || message.restoredFromBackup || ! [OCTGroupFileRecord takesSize:(uint64_t)messageFile.fileSize]) {
        return nil;
    }

    NSString *authorHex = messageFile.groupSenderPubkey.length > 0 ? messageFile.groupSenderPubkey
                                                                   : (message.isOutgoing ? selfKey : nil);
    NSData *fileId = [OCTNgcHskStore dataFromHex:messageFile.groupMsgIdHashHex];
    NSData *authorKey = [OCTNgcHskStore dataFromHex:authorHex];

    if (fileId.length != kOCTGroupFileSignatureHashLength || authorKey.length != kOCTNgcHistSigPubKeySize) {
        return nil;
    }

    OCTGroupFileRecordFile *file = [OCTGroupFileRecordFile new];
    file.rowId = message.uniqueIdentifier;
    file.place = message.sortTimestamp;
    file.placeAfter = message.dateInterval;
    file.fileId = fileId;
    file.authorKey = authorKey;
    file.ours = selfKey.length > 0 && [authorHex caseInsensitiveCompare:selfKey] == NSOrderedSame;
    file.authorName = [histSync fileAuthorNameOfMessage:message groupNumber:groupNumber];
    file.size = (uint64_t)messageFile.fileSize;
    file.fileName = messageFile.fileName ?: @"";
    // The bytes its BEGIN or 01 11 carried (OCTNgcGroupFileTransfer appendFilename:toData:): the name it came or went
    // with, and for ours the name of the file it went from, which a name taken in its folder changed.
    NSMutableArray<NSData *> *names = [NSMutableArray array];
    for (NSString *name in @[file.fileName, (file.ours ? [[messageFile filePath] lastPathComponent] : nil) ?: @""]) {
        NSData *bytes = OCTToxFileNameBytes(name);
        if (bytes) {
            [names addObject:bytes];
        }
    }
    file.names = names;
    file.sentTs = (uint64_t)MAX(0.0, [message shownDateInterval]);
    file.sigTs = messageFile.fileSigTs;
    file.fileSha256 = messageFile.fileSha256;
    file.signature = messageFile.fileSig;
    file.tailSha256 = messageFile.fileTailSha256;
    file.tail = messageFile.fileTail;
    // A member's file this device holds says so too, read on the main thread (markHeldGroupFilesOf:groupNumber:).
    file.holds = file.ours && OCTGroupFileRecordHoldsOwnFile(message);
    file.end = servedChat ? [autoDelete groupEndPacketOfMessage:message inChat:servedChat] : nil;
    file.expiresMs = message.autoDeleteExpires;
    return file;
}

/**
 * Rule 4: the records of a serve of the group to the member of `askerKeyHex` (OCTGroupFileRecordPlan), with the signing
 * keys this device knows: ours, prepared before the serve (prepareKeyForGroupNumber:), and those it learned live of the
 * members. On the main thread, outside the queue of the realm: a learned key is read from the profile. KHANDAQ (GRP-28,
 * rule 7): a member's file this device holds and would serve to a member that asks it alone says so (flag bit 1).
 */
- (OCTGroupFileRecordPlan *)recordPlanOfFiles:(NSArray<OCTGroupFileRecordFile *> *)files
                                  groupNumber:(uint32_t)groupNumber
                                  askerKeyHex:(nullable NSString *)askerKeyHex
                                      session:(BOOL)session
{
    [self markHeldGroupFilesOf:files groupNumber:groupNumber];
    __block NSString *groupIdHex = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        groupIdHex = [tox groupChatIdHexForGroupNumber:groupNumber error:nil];
    }];
    [self setupSignedHistoryIfNeeded];
    OCTNgcSignedHistory *signedHistory = self.signedHistory;
    NSData *ownKey = [signedHistory ownSigningKeyForGroupIdHex:groupIdHex];

    return [OCTGroupFileRecordPlan planOfFiles:files
                                       groupId:[OCTNgcHskStore dataFromHex:groupIdHex] ?: [NSData data]
                                      askerKey:[OCTNgcHskStore dataFromHex:askerKeyHex]
                                       session:session
                                    signingKey:^NSData *(OCTGroupFileRecordFile *file) {
        return file.ours ? ownKey
                         : [signedHistory learnedSigningKeyForGroupNumber:groupNumber
                                                             authorPubHex:[OCTNgcHskStore hexFromData:file.authorKey]];
    }];
}

/**
 * Rule 4: the records of a serve to the member of `askerKeyHex` at `now`: of the files of the 130 minutes before it,
 * read as the serve walks its rows (after the 130 minutes began, never past its end), each in its row's place; and of
 * `longCatchUp`, the files of the long part that follows them (docs/NETWORK.md C6 rule 36), oldest first, which stand
 * before them: one cap for both. On the main thread, before the walk.
 */
- (OCTGroupFileRecordPlan *)recordPlanOfServeOfGroupNumber:(uint32_t)groupNumber
                                               askerKeyHex:(nullable NSString *)askerKeyHex
                                                       now:(NSTimeInterval)now
                                               longCatchUp:(NSArray<OCTGroupFileRecordFile *> *)longCatchUp
                                                autoDelete:(nullable OCTAutoDeleteBook *)autoDelete
                                                servedChat:(nullable OCTChat *)servedChat
{
    __block NSString *selfKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }];
    OCTNgcGroupHistSync *histSync = self.histSync;
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): read here, as the walk below runs on the queue of the realm.
    OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
    const NSTimeInterval since = now - kOCTGroupFileRecordRecentSeconds;
    NSArray<OCTGroupFileRecordFile *> *files =
        [[self.dataSource managerGetRealmManager] groupNewMemberHistoryRowsForGroupNumber:groupNumber
                                                                                    since:since
                                                                           rowFromMessage:^id (OCTMessageAbstract *message) {
        if (! OCTGroupModerationServesRow(moderation, message, selfKey)) {
            return nil;
        }
        return message.dateInterval > since ? [self recordFileOfMessage:message
                                                            groupNumber:groupNumber
                                                                selfKey:selfKey
                                                               histSync:histSync
                                                             autoDelete:autoDelete
                                                             servedChat:servedChat]
                                            : nil;
    }];

    return [self recordPlanOfFiles:[longCatchUp arrayByAddingObjectsFromArray:files]
                       groupNumber:groupNumber
                       askerKeyHex:askerKeyHex
                           session:NO];
}

/**
 * The packets of the 130 minutes before `now` of a serve of the group (OCTRealmManager
 * groupHistorySyncPacketsForGroupNumber:now:packetFromMessage:), the signed copies first, each row that has an end
 * right after its 02 68. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records of
 * `records` (02 53), each in its file's place after its end: one the walk does not send whole alone, one it sends whole
 * (01 03) signed only and right before it. On the main thread, once the key of the group is prepared and the kept live
 * signatures written. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of a whole (02 6E) before the first of
 * its parts that goes, after the signed copies and before all else that goes with that part, for a whole `wholes`
 * does not name: the wholes this serve tried, by their first parts, to which it adds the ones it tries.
 */
- (NSArray<OCTNgcHistoryServePacket *> *)recentHistoryPacketsOfGroupNumber:(uint32_t)groupNumber
                                                    now:(NSTimeInterval)now
                                                records:(OCTGroupFileRecordPlan *)records
                                             autoDelete:(nullable OCTAutoDeleteBook *)autoDelete
                                             servedChat:(nullable OCTChat *)servedChat
                                                 wholes:(NSMutableSet<NSString *> *)wholes
{
    OCTNgcGroupHistSync *histSync = self.histSync;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): the entries held now, read here: on the queue of the realm, in
    // the block below, a read of them would wait for itself. Our own rows are asked of by our key now.
    OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];
    NSString *selfKey = [self groupPhotoSelfKey:groupNumber];

    // Filled from inside the per-message block below, which Realm runs serially on its own queue,
    // so no locking is needed and every twin belongs to the row built immediately before it.
    NSMutableArray<OCTNgcHistoryServePacket *> *signedPackets = [NSMutableArray new];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.1): each row that has an end goes right after its 02 68.
    NSMutableArray<OCTNgcHistoryServePacket *> *withEnds = [NSMutableArray new];

    [realmManager groupHistorySyncPacketsForGroupNumber:groupNumber
                                                    now:now
                                      packetFromMessage:^NSData *(OCTMessageAbstract *message) {
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): where the map of the whole of this row goes, when it goes
        // with it: before the records due before it, its end and its row.
        const NSUInteger place = withEnds.count;
        [self appendRecordsOfFiles:[records takeFilesBeforePlace:message.sortTimestamp after:message.dateInterval]
                         toPackets:withEnds];
        if (! OCTGroupModerationServesRow(moderation, message, selfKey)) {
            return nil;
        }
        NSData *signedTwin = nil;
        NSData *packet = [histSync buildSyncPacketForMessage:message
                                                 groupNumber:groupNumber
                                                  signedTwin:&signedTwin];
        OCTGroupFileRecordFile *recorded = [records takeFileOfRow:message.uniqueIdentifier];

        // Only when the unsigned copy actually goes out: a twin for a row the caller discarded
        // would be a signature over a message the peer never receives, which reads on the far side
        // as a signed record for a row that does not exist.
        if (packet && signedTwin) {
            [signedPackets addObject:OCTNgcHistoryServePacketOfRow(signedTwin, message, selfKey)];
        }
        if (packet || recorded) {
            NSData *end = servedChat ? [autoDelete groupEndPacketOfMessage:message inChat:servedChat] : nil;
            if (end) {
                [withEnds addObject:OCTNgcHistoryServePacketOfRow(end, message, selfKey)];
            }
            if (recorded.record) {
                [withEnds addObject:OCTNgcHistoryServePacketOfRecord(recorded.record, recorded)];
            }
            if (packet) {
                [withEnds addObject:OCTNgcHistoryServePacketOfRow(packet, message, selfKey)];
            }
        }
        // The map of its whole at that place, when this row is the first part of it that goes: a packet of the row, so
        // that the moderation asks of it as of the row, right before it goes (servesPacketBlock).
        NSString *whole = message.groupWholeFirst;
        if (packet && whole.length > 0 && ! [wholes containsObject:whole]) {
            [wholes addObject:whole];
            NSData *map = OCTGroupWholeServedMapOfRow(message, selfKey);
            if (map) {
                [withEnds insertObject:OCTNgcHistoryServePacketOfRow(map, message, selfKey) atIndex:place];
            }
        }

        return packet;
    }];
    [self appendRecordsOfFiles:[records takeFilesLeft] toPackets:withEnds];

    if (signedPackets.count == 0) {
        return withEnds;
    }

    // KHANDAQ (external audit 2026-08-21, K-01): signed copies now go FIRST.
    //
    // They used to go last, with the reasoning that a verdict must never arrive before the row it
    // is about. That was right while a verdict only removed a marker, and it is exactly backwards
    // once the receiver uses the verdict to decide whether the unsigned row is a downgrade. The
    // 0x02 handler still inserts nothing, so the unsigned packet still creates the row; it simply
    // has to arrive second, or the receiver would reject every legitimately signed message in the
    // group. Clients that have not upgraded drop 0x02 unread and are unaffected by the order.
    return [signedPackets arrayByAddingObjectsFromArray:withEnds];
}

#pragma mark - KHANDAQ (GRP-28) the sources of a member's file and a member that holds one (section 12, rules 6 and 7)

/// The most rows of the history that come by themselves kept in memory in this run (groupFileRowsComingByThemselves),
/// and the most rows drawn whose last look is kept (groupFileRowsDrawnAt).
static const NSUInteger kOCTGroupFileRowsComingByThemselvesMost = 1024;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): whether `row` is a member's row of the history
 * of a file in chunks that comes by itself once what keeps it back lets it: one that waits with the mark of a row kept
 * back (OCTMessageFilePausedByKeptBack), or one that asked here and stopped coming, cut off by a close or given up, that
 * the person did not stop. A row that waits without the mark waits for a tap.
 */
static BOOL OCTGroupFileRowComesByItself(OCTMessageAbstract *_Nullable row)
{
    OCTMessageFile *file = (! row || row.isInvalidated) ? nil : row.messageFile;

    if (! file || ! row.groupHistorySync || [row isOutgoing] || file.groupSenderPubkey.length == 0
        || file.groupMsgIdHashHex.length == 0
        || ! [OCTNgcGroupFileTransfer shouldUseChunkedTransferForFileSize:(uint64_t)file.fileSize]) {
        return NO;
    }
    switch (file.fileType) {
        case OCTMessageFileTypeWaitingConfirmation:
            return (file.pausedBy & OCTMessageFilePausedByKeptBack) != 0;
        case OCTMessageFileTypeCanceled:
            return (file.pausedBy & OCTMessageFilePausedByUserCancel) == 0;
        default:
            return NO;
    }
}

/// The rows of the chat of the file `fileIdHex`, ours and members'. Main thread, as the Realm.
- (RLMResults *)groupFileRowsWithFileIdHex:(NSString *)fileIdHex inChat:(OCTChat *)chat
{
    NSPredicate *ofTheFile =
        [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                                         chat.uniqueIdentifier, fileIdHex];
    return [[self.dataSource managerGetRealmManager] objectsWithClass:[OCTMessageAbstract class] predicate:ofTheFile];
}

/**
 * Rule 6: whether the bytes of `row` come from its sources (OCTGroupFileSources): a member's row of the history of a
 * file of v1 with its id and its author that keeps its author's signature (Android's GroupFileSources.sourced).
 */
- (BOOL)isSourcedGroupFileRow:(nullable OCTMessageAbstract *)row
{
    OCTMessageFile *file = (! row || row.isInvalidated) ? nil : row.messageFile;

    return file && row.groupHistorySync && ! [row isOutgoing]
           && file.fileSig.length == kOCTNgcHistSigSignatureSize
           && file.fileSha256.length == kOCTGroupFileSignatureHashLength
           && file.fileTailSha256.length == kOCTGroupFileSignatureHashLength
           && [OCTGroupFileRecord takesSize:(uint64_t)file.fileSize]
           && file.groupSenderPubkey.length == 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE
           && file.groupMsgIdHashHex.length == 2 * kOCTGroupFileSignatureHashLength;
}

/**
 * Rules 6 and 7: whether the signature `row` keeps verifies over `name`, the name field of a BEGIN, with the key of its
 * author this device learned (Android's GroupFileSignature.verifiesRow). The group's id as toxcore says it, as the
 * records are proved (OCTNgcSignedHistory proofOfFileRecord:groupNumber:).
 */
- (BOOL)groupFileRow:(OCTMessageAbstract *)row signsName:(nullable NSData *)name groupNumber:(uint32_t)groupNumber
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;

    if (! file || name.length == 0 || file.fileSig.length != kOCTNgcHistSigSignatureSize || file.fileSigTs < 0) {
        return NO;
    }

    [self setupSignedHistoryIfNeeded];
    NSData *signingKey = [self.signedHistory learnedSigningKeyForGroupNumber:groupNumber
                                                                authorPubHex:file.groupSenderPubkey];
    NSString *groupIdHex = signingKey ? [[self.dataSource managerGetTox] groupChatIdHexForGroupNumber:groupNumber
                                                                                                error:nil]
                                      : nil;
    NSData *groupId = [OCTNgcHskStore dataFromHex:groupIdHex];
    NSData *authorKey = [OCTNgcHskStore dataFromHex:file.groupSenderPubkey];
    NSData *fileId = [OCTNgcHskStore dataFromHex:file.groupMsgIdHashHex];
    NSData *preimage = (groupId && authorKey && fileId && file.fileSha256 && file.fileTailSha256)
        ? [OCTGroupFileSignature preimageWithGroupId:groupId
                                           authorKey:authorKey
                                              fileId:fileId
                                           timestamp:(uint64_t)file.fileSigTs
                                                size:(uint64_t)file.fileSize
                                          fileSha256:file.fileSha256
                                                name:name
                                          tailSha256:file.fileTailSha256]
        : nil;

    return preimage && OCTNgcHistSigVerify(preimage, file.fileSig, signingKey);
}

/**
 * Rules 6 and 7: the tail the signature `row` keeps covers: no bytes for a file of none, else the one the row keeps
 * when it has the signed hash; nil when the row keeps no such tail (a record of a new member's session withholds it).
 */
- (nullable NSData *)keptTailOfGroupFileRow:(OCTMessageAbstract *)row
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;
    NSData *tailSha256 = file.fileTailSha256;

    if (tailSha256.length != kOCTGroupFileSignatureHashLength) {
        return nil;
    }
    if ([tailSha256 isEqualToData:OCTNgcHistSigSha256([NSData data])]) {
        return [NSData data];
    }
    NSData *tail = file.fileTail;
    return (tail.length > 0 && [OCTNgcHistSigSha256(tail) isEqualToData:tailSha256]) ? tail : nil;
}

/**
 * Rules 5 and 11: `row`, which keeps the hash of its tail and no tail (its record withheld it), keeps `tail`, the tail
 * of a BEGIN of its file, when it has that hash: the row is drawn with it from then on. For a row that keeps its
 * author's signature, which covers the hash, its records and its bytes go with it too (keptTailOfGroupFileRow:); a row
 * whose record proved nothing has the hash as that record said it, and the tail serves its drawing alone. Any other
 * tail changes nothing. Main thread, as the Realm.
 */
- (void)keepTail:(nullable NSData *)tail ofBeginOnGroupFileRow:(OCTMessageAbstract *)row
{
    OCTMessageFile *file = row.isInvalidated ? nil : row.messageFile;

    if (! file || tail.length == 0 || file.fileTail.length > 0
        || ! [OCTNgcHistSigSha256(tail) isEqualToData:file.fileTailSha256]) {
        return;
    }
    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
        theFile.fileTail = tail;
    }];
}

/**
 * Rules 6 and 7: the row of the history the file `msgIdHex` of a BEGIN of v1 from the member of `fromKeyHex` is, when
 * it keeps its author's signature (OCTNgcSourcedFile): that member's own row with the id when there is one, else a row
 * of another author with the id, whose file that member may hold. `beginAsSigned`: the BEGIN says the size, the tail
 * and a name the signature covers. nil for any other file, whose BEGIN comes as before. A row of the file whose record
 * proved nothing keeps the tail of the BEGIN when it has the hash that record said (rule 5). Main thread, as the Realm.
 */
- (nullable OCTNgcSourcedFile *)sourcedGroupFileOfGroupNumber:(uint32_t)groupNumber
                                                     msgIdHex:(NSString *)msgIdHex
                                                   fromKeyHex:(NSString *)fromKeyHex
                                                        begin:(NSData *)begin
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! realmManager || ! chat || chat.isInvalidated || msgIdHex.length == 0) {
        return nil;
    }

    RLMResults<OCTMessageAbstract *> *ofTheFile = [self groupFileRowsWithFileIdHex:msgIdHex inChat:chat];
    // KHANDAQ (GRP-28, rule 5): whoever sends it, a BEGIN with the tail whose hash a record that proved nothing said
    // gives that tail to the row of the record, as below to a row that keeps its author's signature; any other tail
    // gives it nothing. Such a row is no source of the file: its BEGIN comes as before.
    NSMutableArray<OCTMessageAbstract *> *provedNothing = [NSMutableArray new];
    for (OCTMessageAbstract *candidate in ofTheFile) {
        OCTMessageFile *candidateFile = candidate.messageFile;
        if (candidate.groupHistorySync && candidateFile.fileSig.length == 0
            && candidateFile.fileTailSha256.length > 0) {
            [provedNothing addObject:candidate];
        }
    }
    NSData *beginTail = provedNothing.count > 0 ? [OCTGroupFileSignature offerOfPacket:begin].tail : nil;
    for (OCTMessageAbstract *candidate in provedNothing) {
        [self keepTail:beginTail ofBeginOnGroupFileRow:candidate];
    }

    OCTMessageAbstract *row = nil;

    for (OCTMessageAbstract *candidate in ofTheFile) {
        NSString *author = candidate.messageFile.groupSenderPubkey;

        if (fromKeyHex.length > 0 && author.length > 0 && [author caseInsensitiveCompare:fromKeyHex] == NSOrderedSame) {
            row = candidate;
            break;
        }
        if (! row && [self isSourcedGroupFileRow:candidate]) {
            row = candidate;
        }
    }

    if (! [self isSourcedGroupFileRow:row]) {
        return nil;
    }

    OCTMessageFile *file = row.messageFile;
    OCTNgcSourcedFile *sourced = [OCTNgcSourcedFile new];
    sourced.authorKeyHex = [file.groupSenderPubkey uppercaseString];
    sourced.signedSha256 = file.fileSha256;
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a row whose file the group's moderation keeps out takes nothing
    // of the BEGIN, its tail neither: its sources hear it, so no member that holds the file is the one asked.
    if ([self moderationKeepsOutSourcesOfGroupFileRow:row inChat:chat groupNumber:groupNumber]) {
        return sourced;
    }
    OCTGroupFileOffer *offer = [OCTGroupFileSignature offerOfPacket:begin];
    // Rule 5: whoever sends it, a BEGIN with the signed tail gives it to a row whose record withheld it.
    [self keepTail:offer.tail ofBeginOnGroupFileRow:row];
    sourced.beginAsSigned = offer && offer.size == (uint64_t)file.fileSize
                            && [OCTNgcHistSigSha256(offer.tail) isEqualToData:file.fileTailSha256]
                            && [self groupFileRow:row signsName:offer.name groupNumber:groupNumber];
    return sourced;
}

/**
 * Rule 6: whether a source of the bytes of `row` is in the group now, as the transfer would pick one: its author, or a
 * member whose record said it holds the file, each by its key a peer toxcore has confirmed, one of the list of its
 * members (the transfer's peerConfirmedBlock): not one it lists again, unconfirmed, while it tries to reach them. Main
 * thread: toxcore is asked here, as the callbacks of a group ask it, and its list is read once, for the first source
 * whose key has a peer.
 */
- (BOOL)hasSourceOfGroupFileRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat
{
    OCTMessageFile *file = row.messageFile;
    const int32_t groupNumber = chat.groupNumber;

    if (groupNumber < 0 || ! file) {
        return NO;
    }

    [self setupFileTransferIfNeeded];
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a file the group's moderation keeps out has none.
    if ([self moderationKeepsOutSourcesOfGroupFileRow:row inChat:chat groupNumber:(uint32_t)groupNumber]) {
        return NO;
    }
    OCTTox *tox = [self.dataSource managerGetTox];
    __block NSSet<NSNumber *> *confirmed = nil;
    return [self.fileTransfer.sources hasSourceInGroupNumber:(uint32_t)groupNumber
                                                   fileIdHex:file.groupMsgIdHashHex
                                                authorKeyHex:file.groupSenderPubkey
                                                     inGroup:^BOOL (NSString *member) {
        const uint32_t peerId = [tox groupPeerIdForPublicKeyHex:member groupNumber:(uint32_t)groupNumber error:nil];
        if (peerId == 0) {
            return NO;
        }
        if (! confirmed) {
            confirmed = [NSSet setWithArray:[tox groupPeerIdsForGroupNumber:(uint32_t)groupNumber error:nil]];
        }
        return [confirmed containsObject:@(peerId)];
    }
                                                       nowMs:OCTGroupFileSourcesNowMs()];
}

/**
 * Rule 5: `row` is kept back now (`keptBack`), by its member hidden here, by no source of its bytes in the group or by
 * the downloads setting, or refused by the count of the rows of the history of its chat that come (not). A row that
 * waits carries the mark of a row kept back while it is, and comes by itself once they let it; refused, it waits for a
 * tap. One that asked here and stopped coming stays as it is, and comes by itself later. Main thread.
 */
- (void)groupFileRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat keptBack:(BOOL)keptBack
{
    OCTMessageFile *file = row.messageFile;
    NSString *rowId = row.uniqueIdentifier;
    NSString *chatId = chat.uniqueIdentifier;

    if (rowId.length == 0 || chatId.length == 0) {
        return;
    }
    if (keptBack) {
        [self groupFileRowId:rowId comesByItselfInChatId:chatId];
    }
    if (file.fileType != OCTMessageFileTypeWaitingConfirmation) {
        return;
    }
    if (! keptBack) {
        [self.groupFileRowsComingByThemselves removeObjectForKey:rowId];
    }
    if (((file.pausedBy & OCTMessageFilePausedByKeptBack) != 0) == keptBack) {
        return;
    }
    [[self.dataSource managerGetRealmManager] updateObject:file withBlock:^(OCTMessageFile *theFile) {
        if (keptBack) {
            theFile.pausedBy |= OCTMessageFilePausedByKeptBack;
        }
        else {
            theFile.pausedBy &= ~OCTMessageFilePausedByKeptBack;
        }
    }];
}

/// Rule 5: the row of `rowId` comes by itself in the chat of `chatId` (groupFileRowsComingByThemselves). A bound: past
/// it the rows kept go, and the chats are read from the profile again, which keeps their marks. Main thread.
- (void)groupFileRowId:(NSString *)rowId comesByItselfInChatId:(NSString *)chatId
{
    if (self.groupFileRowsComingByThemselves.count >= kOCTGroupFileRowsComingByThemselvesMost
        && ! self.groupFileRowsComingByThemselves[rowId]) {
        [self.groupFileRowsComingByThemselves removeAllObjects];
        [self.groupFileChatsRead removeAllObjects];
    }
    self.groupFileRowsComingByThemselves[rowId] = chatId;
}

/// Rule 5: the ids of the rows of the history of `chat` that come by themselves (OCTGroupFileRowComesByItself), read
/// from the profile the first time in this run, then kept as they change. Main thread, as the Realm.
- (NSArray<NSString *> *)groupFileRowIdsComingByThemselvesInChat:(OCTChat *)chat
{
    NSString *chatId = chat.uniqueIdentifier;
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (chatId.length == 0 || ! realmManager) {
        return @[];
    }
    if (! [self.groupFileChatsRead containsObject:chatId]) {
        [self.groupFileChatsRead addObject:chatId];
        NSPredicate *waiting = [NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND groupHistorySync == YES AND (messageFile.fileType == %d OR messageFile.fileType == %d)",
                                chatId, (int)OCTMessageFileTypeWaitingConfirmation, (int)OCTMessageFileTypeCanceled];
        for (OCTMessageAbstract *row in [realmManager objectsWithClass:[OCTMessageAbstract class] predicate:waiting]) {
            if (OCTGroupFileRowComesByItself(row) && row.uniqueIdentifier) {
                [self groupFileRowId:row.uniqueIdentifier comesByItselfInChatId:chatId];
            }
        }
    }
    return [self.groupFileRowsComingByThemselves allKeysForObject:chatId];
}

- (void)groupFileRowDrawn:(OCTMessageAbstract *)message
{
    NSString *rowId = message.uniqueIdentifier;
    OCTChat *chat = OCTGroupFileRowComesByItself(message) ? [self groupOfIncomingFile:message] : nil;

    if (! chat || rowId.length == 0 || [self.groupFileRowsGivenUp containsObject:rowId]) {
        return;
    }
    // A row without its author's signature is looked at while its author is in the group: at once once they are back.
    if (! [self isSourcedGroupFileRow:message]
        && [[self.dataSource managerGetTox] groupPeerIdForPublicKeyHex:message.messageFile.groupSenderPubkey
                                                             groupNumber:(uint32_t)chat.groupNumber
                                                                   error:nil] == 0) {
        return;
    }

    const NSTimeInterval now = [NSProcessInfo processInfo].systemUptime;
    NSNumber *lookedAt = self.groupFileRowsDrawnAt[rowId];

    if (lookedAt && (now - lookedAt.doubleValue) * 1000.0 < (double)self.groupFileRowDrawnPauseMs) {
        return;
    }
    if (! lookedAt && self.groupFileRowsDrawnAt.count >= kOCTGroupFileRowsComingByThemselvesMost) {
        [self.groupFileRowsDrawnAt removeAllObjects];
    }
    self.groupFileRowsDrawnAt[rowId] = @(now);

    // Out of the drawing of the screen: asking for it writes its row.
    NSString *chatId = chat.uniqueIdentifier;
    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        OCTMessageAbstract *row = [realmManager objectWithUniqueIdentifier:rowId class:[OCTMessageAbstract class]];
        OCTChat *again = (OCTChat *)[realmManager objectWithUniqueIdentifier:chatId class:[OCTChat class]];

        if (! OCTGroupFileRowComesByItself(row) || ! again || again.isInvalidated || again.groupNumber < 0
            || [self.groupFileRowsGivenUp containsObject:rowId]) {
            return;
        }
        const uint32_t authorPeerId = [[self.dataSource managerGetTox] groupPeerIdForPublicKeyHex:row.messageFile.groupSenderPubkey
                                                                                       groupNumber:(uint32_t)again.groupNumber
                                                                                             error:nil];
        [self fetchGroupFileRecordRowIfItComesByItself:row inChat:again authorPeerId:authorPeerId];
    });
}

/**
 * Rule 6: a source of the bytes of a row of the history that keeps its author's signature came, into the group or by a
 * record that said it holds the file (Android's group_file_source_came). A row coming that found no source is asked
 * again from its first source; one given up or cut off is asked again from it as such a row asks by itself, and one
 * kept back (OCTMessageFilePausedByKeptBack) asks as such a row does. One the person stopped, one waiting for its tap
 * and one here whole stay as they are. Main thread.
 */
- (void)groupFileSourceMayHaveComeForRow:(OCTMessageAbstract *)row
                                  inChat:(OCTChat *)chat
                             groupNumber:(uint32_t)groupNumber
{
    if (! self.fileTransfer || ! [self isSourcedGroupFileRow:row]) {
        return;
    }

    OCTMessageFile *file = row.messageFile;
    NSString *fileIdHex = file.groupMsgIdHashHex;
    OCTGroupFileSources *sources = self.fileTransfer.sources;

    switch (file.fileType) {
        case OCTMessageFileTypeLoading:
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor one whose file the group's moderation keeps out.
            if ([sources stoppedInGroupNumber:groupNumber fileIdHex:fileIdHex]
                && ! [self moderationKeepsOutSourcesOfGroupFileRow:row inChat:chat groupNumber:groupNumber]) {
                [sources askedAgainInGroupNumber:groupNumber fileIdHex:fileIdHex];
                [self.fileTransfer fetchSourcedFileWithGroupNumber:groupNumber
                                                authorPublicKeyHex:file.groupSenderPubkey
                                                          fileName:file.fileName ?: @""
                                                          fileSize:(uint64_t)file.fileSize
                                                          msgIdHex:fileIdHex
                                                      signedSha256:file.fileSha256];
            }
            break;
        case OCTMessageFileTypeCanceled:
            if ((file.pausedBy & OCTMessageFilePausedByUserCancel) == 0) {
                [sources askedAgainInGroupNumber:groupNumber fileIdHex:fileIdHex];
                [self fetchGroupFileRecordRowIfItComesByItself:row inChat:chat authorPeerId:0];
            }
            break;
        case OCTMessageFileTypeWaitingConfirmation:
            if ((file.pausedBy & OCTMessageFilePausedByKeptBack) != 0) {
                [self fetchGroupFileRecordRowIfItComesByItself:row inChat:chat authorPeerId:0];
            }
            break;
        default:
            break;
    }
}

/**
 * Rule 6: the member of `peerId` joined the group: the rows of the history whose source it is in this run, as their
 * author or as a member whose record said it holds the file, ask for their bytes as a source that came makes them
 * (groupFileSourceMayHaveComeForRow:...). Rule 5: and its own rows that come by themselves, after a start too, ask as
 * such a row does, unless their transfer was given up in this run (Android's retry_pending_incoming_group_files_for_peer).
 * Main thread.
 */
- (void)groupFileSourceJoinedGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! realmManager || ! chat || chat.isInvalidated) {
        return;
    }

    NSArray<NSString *> *comingIds = [self groupFileRowIdsComingByThemselvesInChat:chat];

    if (comingIds.count > 0) {
        [self setupFileTransferIfNeeded];
    }

    NSString *memberKey = self.fileTransfer ? [self holderMemberKeyOfGroupNumber:groupNumber peerId:peerId] : nil;

    if (memberKey.length == 0) {
        return;
    }

    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray new];
    NSMutableSet<NSString *> *rowIds = [NSMutableSet new];

    for (NSString *fileIdHex in [self.fileTransfer.sources filesOfGroupNumber:groupNumber memberKeyHex:memberKey]) {
        for (OCTMessageAbstract *row in [self groupFileRowsWithFileIdHex:fileIdHex inChat:chat]) {
            if (row.uniqueIdentifier && ! [rowIds containsObject:row.uniqueIdentifier]) {
                [rowIds addObject:row.uniqueIdentifier];
                [rows addObject:row];
            }
        }
    }
    NSMutableArray<OCTMessageAbstract *> *own = [NSMutableArray new];

    for (NSString *rowId in comingIds) {
        if ([rowIds containsObject:rowId]) {
            continue;
        }
        OCTMessageAbstract *row = [realmManager objectWithUniqueIdentifier:rowId class:[OCTMessageAbstract class]];
        if (! OCTGroupFileRowComesByItself(row)) {
            [self.groupFileRowsComingByThemselves removeObjectForKey:rowId];
            continue;
        }
        if ([row.messageFile.groupSenderPubkey caseInsensitiveCompare:memberKey] == NSOrderedSame) {
            [own addObject:row];
        }
    }

    for (OCTMessageAbstract *row in rows) {
        if (! row.isInvalidated) {
            [self groupFileSourceMayHaveComeForRow:row inChat:chat groupNumber:groupNumber];
        }
    }
    for (OCTMessageAbstract *row in own) {
        if (OCTGroupFileRowComesByItself(row) && ! [self.groupFileRowsGivenUp containsObject:row.uniqueIdentifier]) {
            [self fetchGroupFileRecordRowIfItComesByItself:row inChat:chat authorPeerId:peerId];
        }
    }
}

/// KHANDAQ (GRP-28, rule 7 in a private group, docs/NETWORK.md rule 74): the row of the profile that keeps when this
/// device first ran with that condition (privateGroupFileRuleSince).
static NSString *const kOCTGroupFilePrivateRuleSinceKey = @"kqgroupfile_private_rule_since";

/// KHANDAQ (GRP-28, rule 7 in a private group): the time of a file of ours that the first sight of a member is weighed
/// against: the time its 02 52 signed, else the time its row shows (a file of v2, which no one signs).
static int64_t OCTGroupFileOwnTime(OCTMessageAbstract *row)
{
    const int64_t signedAt = row.messageFile.fileSigTs;

    return signedAt > 0 ? signedAt : (int64_t)floor(MAX(0.0, [row shownDateInterval]));
}

/// KHANDAQ (GRP-28, rule 7): the id of the file a REQUEST names (66 77 88 11 34 35, its version, 14, the id, a count),
/// of v1 or of v2; nil for any other packet.
static NSData *_Nullable OCTGroupFileRequestFileId(NSData *data)
{
    static const uint8_t magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
    const uint8_t *bytes = data.bytes;

    if (data.length < sizeof(magic) + 2 + kOCTGroupFileSignatureHashLength + 4
        || memcmp(bytes, magic, sizeof(magic)) != 0
        || (bytes[6] != kOCTLargeFileVersionV1 && bytes[6] != kOCTLargeFileVersionV2) || bytes[7] != 0x14) {
        return nil;
    }
    return [data subdataWithRange:NSMakeRange(8, kOCTGroupFileSignatureHashLength)];
}

/**
 * Rule 7: the file of `row` as a 02 54 reads it (OCTGroupFileHolderFile), ours or a member's, the row of the history of
 * one too; nil for a row of no file of v1 with its id. Whole: here, at the path its row names, out of the second space
 * and no preview of a new member's session. Its downloads setting takes it when the app's rule would take it by itself
 * now (groupFileWouldComeByItself), never of a member hidden here. Main thread, as the Realm.
 */
- (nullable OCTGroupFileHolderFile *)holderFileOfRow:(nullable OCTMessageAbstract *)row
                                              inChat:(OCTChat *)chat
                                         groupNumber:(uint32_t)groupNumber
                                               nowMs:(uint64_t)nowMs
{
    OCTMessageFile *file = (! row || row.isInvalidated) ? nil : row.messageFile;

    if (! file || file.groupMsgIdHashHex.length != 2 * kOCTGroupFileSignatureHashLength
        || ! [OCTGroupFileRecord takesSize:(uint64_t)file.fileSize]) {
        return nil;
    }

    OCTGroupFileHolderFile *holder = [OCTGroupFileHolderFile new];
    holder.fileIdHex = [file.groupMsgIdHashHex uppercaseString];
    holder.own = [row isOutgoing];
    holder.size = (uint64_t)file.fileSize;
    holder.totalChunks = [OCTNgcGroupFileTransfer chunksOfFileSize:holder.size];

    if (holder.own) {
        // KHANDAQ (GRP-28, rule 7 in a private group): the time the first sight of the member that asks is weighed
        // against.
        holder.sigTs = OCTGroupFileOwnTime(row);
        return holder;
    }

    NSString *path = file.fileType == OCTMessageFileTypeReady ? [file filePath] : nil;
    NSData *name = OCTToxFileNameBytes(file.fileName ?: @"");
    NSData *tail = [self keptTailOfGroupFileRow:row];
    const BOOL signs = tail && file.fileSigTs <= (int64_t)UINT32_MAX
                       && [self groupFileRow:row signsName:name groupNumber:groupNumber];
    BOOL (^would)(OCTChat *, NSString *, OCTToxFileSize) = self.groupFileWouldComeByItself;

    holder.fileSha256 = file.fileSha256;
    holder.signature = signs;
    holder.signedName = signs ? name : nil;
    holder.tail = signs ? tail : nil;
    holder.sigTs = file.fileSigTs;
    holder.whole = path.length > 0 && ! [OCTSpaceFiles isInSpace:path]
                   && [[NSFileManager defaultManager] fileExistsAtPath:path]
                   && ! [self isNewMemberHistoryPreviewInChat:chat msgIdHex:file.groupMsgIdHashHex];
    holder.path = holder.whole ? path : nil;
    holder.privateFile = row.groupPrivateMessage;
    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): so is one the group's moderation keeps out.
    holder.deleted = [self isDeletedGroupFileInChat:chat msgIdHashHex:file.groupMsgIdHashHex]
                     || ! OCTGroupModerationServesRow([self moderationServeOfGroupNumber:groupNumber], row, nil);
    holder.restored = row.restoredFromBackup;
    holder.ends = ! [[OCTAutoDeleteBook servedPredicateAtMs:(int64_t)nowMs] evaluateWithObject:row];
    holder.takes = would && ! [self isGroupMemberHiddenWithKey:file.groupSenderPubkey]
                   && would(chat, file.fileName ?: @"", file.fileSize);
    return holder;
}

/// Rules 4 and 7: bit 1 of the record of each member's file of `files` this device holds whole and would serve to a
/// member that asks it alone (OCTGroupFileHolderServe holdsFile:...). Main thread.
- (void)markHeldGroupFilesOf:(NSArray<OCTGroupFileRecordFile *> *)files groupNumber:(uint32_t)groupNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! realmManager || ! chat || chat.isInvalidated) {
        return;
    }

    [self setupFileTransferIfNeeded];
    const uint64_t nowMs = OCTGroupFileSourcesNowMs();

    for (OCTGroupFileRecordFile *file in files) {
        if (file.ours || file.rowId.length == 0) {
            continue;
        }
        OCTMessageAbstract *row = [realmManager objectWithUniqueIdentifier:file.rowId class:[OCTMessageAbstract class]];
        OCTGroupFileHolderFile *held = [self holderFileOfRow:row inChat:chat groupNumber:groupNumber nowMs:nowMs];
        file.holds = held && [self.holderServe holdsFile:held groupNumber:groupNumber nowMs:nowMs];
    }
}

#pragma mark OCTGroupFileHolderDevice

- (nullable NSString *)holderMemberKeyOfGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    OCTTox *tox = [self.dataSource managerGetTox];
    NSString *key = [[tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil] uppercaseString];
    NSString *selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];

    if (key.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE
        || (selfKey.length > 0 && [key caseInsensitiveCompare:selfKey] == NSOrderedSame)) {
        return nil;
    }
    return key;
}

- (nullable OCTGroupFileHolderFile *)holderFileOfGroupNumber:(uint32_t)groupNumber
                                                   fileIdHex:(NSString *)fileIdHex
                                                       nowMs:(uint64_t)nowMs
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! realmManager || ! chat || chat.isInvalidated || fileIdHex.length == 0) {
        return nil;
    }

    // Our own row first, then a member's that keeps its author's signature over a file here, then any.
    OCTMessageAbstract *chosen = nil;
    NSInteger chosenRank = -1;

    for (OCTMessageAbstract *row in [self groupFileRowsWithFileIdHex:fileIdHex inChat:chat]) {
        OCTMessageFile *file = row.messageFile;
        if (! file) {
            continue;
        }
        const NSInteger rank = [row isOutgoing] ? 4
                               : (file.fileSig.length == kOCTNgcHistSigSignatureSize ? 2 : 0)
                                 + (file.fileType == OCTMessageFileTypeReady ? 1 : 0);
        if (rank > chosenRank) {
            chosen = row;
            chosenRank = rank;
        }
    }

    return [self holderFileOfRow:chosen inChat:chat groupNumber:groupNumber nowMs:nowMs];
}

- (BOOL)holderHashFile:(OCTGroupFileHolderFile *)file then:(void (^)(BOOL good))then
{
    NSString *path = file.path;
    NSData *signedHash = file.fileSha256;

    if (path.length == 0 || signedHash.length != kOCTGroupFileSignatureHashLength || ! then) {
        return NO;
    }

    dispatch_async(OCTGroupFileSignatureChecks(), ^{
        NSData *sha256 = [OCTGroupFileSignature sha256OfStoredFileAtPath:path];
        const BOOL good = [sha256 isEqualToData:signedHash];
        dispatch_async(dispatch_get_main_queue(), ^{
            then(good);
        });
    });
    return YES;
}

- (void)holderAnswerAsAuthorWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId request:(NSData *)request
{
    [self setupFileTransferIfNeeded];
    [self.fileTransfer handleIncomingPacketWithGroupNumber:groupNumber
                                                    peerId:peerId
                                          peerPublicKeyHex:[self holderMemberKeyOfGroupNumber:groupNumber peerId:peerId]
                                                      data:request];
}

- (void)holderServeFile:(OCTGroupFileHolderFile *)file
            groupNumber:(uint32_t)groupNumber
                 peerId:(uint32_t)peerId
                 chunks:(nullable NSIndexSet *)chunks
{
    if (file.path.length == 0 || file.signedName.length == 0 || ! file.tail) {
        return;
    }

    [self setupFileTransferIfNeeded];
    [self.fileTransfer serveTheirFileAtPath:file.path
                                groupNumber:groupNumber
                                     peerId:peerId
                                   msgIdHex:file.fileIdHex
                                   fileSize:file.size
                                 signedName:file.signedName
                                    created:(uint32_t)file.sigTs
                                       tail:file.tail
                                     chunks:chunks];
}

- (BOOL)holderServesFileIdHex:(NSString *)fileIdHex groupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
{
    return [self.fileTransfer servesTheirFileWithMsgIdHex:fileIdHex groupNumber:groupNumber toPeerId:peerId];
}

- (BOOL)holderPrivateGroupOfGroupNumber:(uint32_t)groupNumber
{
    return [self groupPrivacyReadsPrivateOfGroupNumber:groupNumber];
}

- (BOOL)holderVisibleOfGroupNumber:(uint32_t)groupNumber
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    return chat && [self isNewMemberHistoryVisibleInChat:chat];
}

- (NSTimeInterval)holderFirstSightOfGroupNumber:(uint32_t)groupNumber memberKey:(NSString *)memberKey
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! realmManager || ! chat || chat.isInvalidated) {
        return 0;
    }
    return [realmManager groupMemberFirstSeenDateIntervalForChat:chat publicKeyHex:memberKey];
}

- (BOOL)holderBannedOfGroupNumber:(uint32_t)groupNumber memberKey:(NSString *)memberKey
{
    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    return chat && [self groupModerationBannedMemberWithPublicKey:memberKey inChat:chat];
}

- (int64_t)holderPrivateRuleSince
{
    return [self privateGroupFileRuleSince];
}

#pragma mark KHANDAQ (GRP-28) rule 7 in a private group (docs/NETWORK.md rule 74)

/**
 * When this device first ran with the condition of rule 7 in a group whose privacy reads as private, in Unix seconds,
 * kept once in the profile: written now when none is kept, at a start of the app or at the first answer that weighs
 * it. The first sight of a member decides only for a file signed after it; an earlier file is answered as before. 0
 * without a profile.
 */
- (int64_t)privateGroupFileRuleSince
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if (! realmManager) {
        return 0;
    }

    const long long kept = [[realmManager ngcValueForKey:kOCTGroupFilePrivateRuleSinceKey] longLongValue];

    if (kept > 0) {
        return (int64_t)kept;
    }

    const int64_t now = (int64_t)floor(MAX(0.0, [[NSDate date] timeIntervalSince1970]));
    [realmManager setNgcValue:[NSString stringWithFormat:@"%lld", (long long)now]
                       forKey:kOCTGroupFilePrivateRuleSinceKey];
    return now;
}

/// Whether the group's privacy reads as private, from a group whose shared state is here, as the history sync reads a
/// public one (isPublicGroupBlock).
- (BOOL)groupPrivacyReadsPrivateOfGroupNumber:(uint32_t)groupNumber
{
    if ([[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber] == nil) {
        return NO;
    }

    NSError *privacyError = nil;
    OCTTox *tox = [self.dataSource managerGetTox];
    const OCTToxGroupPrivacyState privacyState = [tox groupPrivacyStateForGroupNumber:groupNumber error:&privacyError];

    return privacyError == nil && privacyState == OCTToxGroupPrivacyStatePrivate
        && [OCTSubmanagerGroupsImpl groupSyncedOnTox:tox groupNumber:groupNumber];
}

/**
 * DESIGN-ngc-signed-history-sync.md section 12 rule 7 and docs/LARGE-FILES.md section 5: whether a REQUEST (01 14 or
 * 02 14) of the member of `peerPublicKeyHex` for a file of ours goes unanswered. In a group whose privacy reads as
 * private and whose history for new members this device does not hold Visible, a file of ours signed after the time
 * this device first ran with that condition goes only to a member it first saw there before the file and does not hold
 * banned, as a 02 54 of it does (OCTGroupFileHolderServe answersOwnFile:groupNumber:memberKey:); a file of v2, which no
 * one signs, by the time its row shows. Any other packet goes on. Main thread.
 */
- (BOOL)keepsOwnGroupFileFromRequest:(NSData *)data
                         groupNumber:(uint32_t)groupNumber
                    peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
{
    NSData *fileId = OCTGroupFileRequestFileId(data);

    if (! fileId || ! [self groupPrivacyReadsPrivateOfGroupNumber:groupNumber]) {
        return NO;
    }

    OCTChat *chat = [self chatForGroupNumber:groupNumber createIfNeeded:NO];

    if (! chat || chat.isInvalidated) {
        return NO;
    }

    NSString *fileIdHex = [OCTTox binToHexString:(uint8_t *)fileId.bytes length:(NSUInteger)fileId.length];

    for (OCTMessageAbstract *row in [self groupFileRowsWithFileIdHex:fileIdHex inChat:chat]) {
        if (! [row isOutgoing] || ! row.messageFile) {
            continue;
        }
        OCTGroupFileHolderFile *own = [OCTGroupFileHolderFile new];
        own.fileIdHex = [fileIdHex uppercaseString];
        own.own = YES;
        own.sigTs = OCTGroupFileOwnTime(row);
        [self setupFileTransferIfNeeded];
        const BOOL answers = [self.holderServe answersOwnFile:own
                                                  groupNumber:groupNumber
                                                    memberKey:[peerPublicKeyHex uppercaseString]];
        if (! answers) {
            OCTLogInfo(@"NGC group file %@: a request in a private group of a member not seen there before it, "
                       @"not answered", [fileIdHex substringToIndex:8]);
        }
        return ! answers;
    }
    return NO;
}

#pragma mark - KHANDAQ (task 31) auto-delete in groups (docs/AUTO-DELETE.md)

/// An end of a message of a group: 66 77 88 11 34 35 02 68, of any length (the book drops a wrong one).
+ (BOOL)isAutoDeleteEndPacket:(NSData *)data
{
    static const uint8_t head[8] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x68};
    return data.length >= sizeof(head) && memcmp(data.bytes, head, sizeof(head)) == 0;
}

/// The chats submanager's book, with how the packets and the rows of groups go put in once; nil without one (a test's
/// manager that has no chats submanager).
- (nullable OCTAutoDeleteBook *)autoDeleteBook
{
    id dataSource = self.dataSource;
    if (! [dataSource respondsToSelector:@selector(managerGetChats)]) {
        return nil;
    }
    id<OCTSubmanagerChats> chats = [dataSource managerGetChats];
    OCTAutoDeleteBook *book = [chats respondsToSelector:@selector(autoDeleteBook)] ? chats.autoDeleteBook : nil;
    if (book && ! book.sendGroupPacket) {
        __weak typeof(self) weakSelf = self;
        book.sendGroupPacket = ^BOOL (OCTChat *chat, NSString *peerKey, NSData *packet) {
            return [weakSelf sendAutoDeletePacket:packet groupNumber:chat.groupNumber peerKey:peerKey peerId:nil];
        };
        book.ourGroupKey = ^NSString *(OCTChat *chat) {
            __block NSString *key = nil;
            if (chat.groupNumber >= 0) {
                [weakSelf performSyncOnToxQueue:^(OCTTox *tox) {
                    key = [tox groupSelfPublicKeyHexForGroupNumber:(OCTToxGroupNumber)chat.groupNumber error:nil];
                }];
            }
            return key.uppercaseString;
        };
        book.removeGroupMessages = ^(NSArray<OCTMessageAbstract *> *messages, OCTChat *chat) {
            [weakSelf removeGroupMessagesAtTheirEnd:messages inChat:chat];
        };
    }
    return book;
}

/// A custom packet of auto-delete, lossless: to the group, or privately to the member of `peerKey` (or `peerId`).
- (BOOL)sendAutoDeletePacket:(NSData *)packet
                 groupNumber:(int32_t)groupNumber
                     peerKey:(nullable NSString *)peerKey
                      peerId:(nullable NSNumber *)peerId
{
    if (groupNumber < 0 || packet.length == 0) {
        return NO;
    }
    __block BOOL sent = NO;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        if (! peerKey && ! peerId) {
            sent = [tox groupSendCustomPacket:packet groupNumber:(OCTToxGroupNumber)groupNumber lossless:YES error:nil];
            return;
        }
        NSError *error = nil;
        const uint32_t peer = peerId ? peerId.unsignedIntValue
                                     : [tox groupPeerIdForPublicKeyHex:peerKey groupNumber:(OCTToxGroupNumber)groupNumber error:&error];
        if (error) {
            return;
        }
        sent = [tox groupSendCustomPrivatePacket:packet groupNumber:(OCTToxGroupNumber)groupNumber peerId:peer lossless:YES error:nil];
    }];
    return sent;
}

/// A message of ours in a group: under our own timer it keeps its end, and with `sendEnd` (a text that went with its
/// id) the end goes to the group right after it (section 6, rule 2). The end of a private one goes where it is sent,
/// of kind 3, to its member alone.
- (void)autoDeleteOwnGroupMessage:(nullable OCTMessageAbstract *)message inChat:(nullable OCTChat *)chat sendEnd:(BOOL)sendEnd
{
    OCTAutoDeleteBook *book = [self autoDeleteBook];
    if (! book || ! message || message.isInvalidated || ! chat || chat.isInvalidated) {
        return;
    }
    [book markOurGroupMessage:message inChat:chat];
    if (! sendEnd || message.groupPrivateMessage) {
        return;
    }
    NSData *packet = [book groupEndPacketOfMessage:message inChat:chat];
    if (packet) {
        [self sendAutoDeletePacket:packet groupNumber:chat.groupNumber peerKey:nil peerId:nil];
    }
}

/// Right after each BEGIN of a file of ours: its end, to the group or to the member the BEGIN went to. Main thread.
- (void)sendAutoDeleteEndOfOwnGroupFile:(NSString *)msgIdHex groupNumber:(uint32_t)groupNumber privatelyTo:(nullable NSNumber *)peerId
{
    OCTAutoDeleteBook *book = [self autoDeleteBook];
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = [realmManager chatWithGroupNumber:groupNumber];
    if (! book || ! chat || msgIdHex.length != 64) {
        return;
    }
    RLMResults *rows = [realmManager objectsWithClass:[OCTMessageAbstract class]
                                            predicate:[NSPredicate predicateWithFormat:@"chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                                                       chat.uniqueIdentifier, msgIdHex]];
    for (OCTMessageAbstract *row in rows) {
        if (! row.isOutgoing) {
            continue;
        }
        NSData *packet = [book groupEndPacketOfMessage:row inChat:chat];
        if (packet) {
            [self sendAutoDeletePacket:packet groupNumber:chat.groupNumber peerKey:nil peerId:peerId];
        }
        return;
    }
}

/// A 02 68 from a member of the group.
- (void)takeAutoDeleteEndPacket:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId privately:(BOOL)privately
{
    OCTAutoDeleteBook *book = [self autoDeleteBook];
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (! book || ! chat) {
        return;
    }
    __block NSString *senderKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        senderKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
    }];
    [book takeGroupEndPacket:data inChat:chat senderKey:senderKey privately:privately];
}

/// A member joined: the ends of our own messages go to them 5 + random(0..6) s on (section 6, rule 2).
- (void)scheduleAutoDeleteEndsForJoinedPeerKey:(nullable NSString *)peerKey chat:(OCTChat *)chat
{
    if (peerKey.length != 64 || ! [[self autoDeleteBook] groupKeyOfChat:chat]) {
        return;
    }
    NSString *chatId = chat.uniqueIdentifier;
    const double delay = 5.0 + (double)arc4random_uniform(7);
    __weak typeof(self) weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(delay * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;
        OCTChat *now = [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:chatId class:[OCTChat class]];
        OCTAutoDeleteBook *book = [self autoDeleteBook];
        if (! self || ! now || now.isInvalidated || ! book) {
            return;
        }
        NSUInteger sent = 0;
        for (NSData *packet in [book groupEndPacketsToResendInChat:now]) {
            if ([self sendAutoDeletePacket:packet groupNumber:now.groupNumber peerKey:peerKey peerId:nil]) {
                sent++;
            }
        }
        if (sent > 0) {
            OCTLogInfo(@"auto-delete: ends sent again to a member who joined: %lu", (unsigned long)sent);
        }
    });
}

/// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7; the audit of MSG-34, 2h): a file still going stops at its end, as
/// the desktop and Android stop it: one of ours, sent or waiting in the queue, is called off; one of a member that
/// still comes stops coming here, as Cancel stops it, and the members that send it are told, each alone (STOP,
/// MED-16). Nothing is sent to the group.
- (void)stopGroupFileOfMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat
{
    OCTMessageFile *file = message.isInvalidated ? nil : message.messageFile;
    NSString *msgIdHex = file.groupMsgIdHashHex;
    if (msgIdHex.length > 0 && chat && ! chat.isInvalidated) {
        [self setupFileTransferIfNeeded];
        if ([message isOutgoing]) {
            [self.fileTransfer cancelSendForMsgIdHex:msgIdHex];
        }
        else if (file.fileType == OCTMessageFileTypeWaitingConfirmation || file.fileType == OCTMessageFileTypeLoading) {
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members that send it are told (STOP).
            [self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber
                                                      msgIdHex:msgIdHex
                                                 tellingAuthor:file.groupSenderPubkey
                                                      fileSize:(uint64_t)MAX(file.fileSize, (OCTToxFileSize)0)];
        }
    }
}

/// The rows of a group at their end, as a delete for this device goes there: the files the app holds for them, then
/// the rows, with the mark that keeps them deleted against a serve (section 7).
+ (BOOL)removableFileAtPath:(NSString *)path home:(NSString *)home
{
    if (path.length == 0 || home.length == 0) {
        return NO;
    }
    // As LoginCoordinator removes a handed copy: inside the home, its links resolved, never the home itself.
    NSString *inside = [[home stringByResolvingSymlinksInPath] stringByAppendingString:@"/"];
    NSString *resolved = [path stringByResolvingSymlinksInPath];
    return [resolved hasPrefix:inside] && ! [resolved.pathComponents containsObject:@".."];
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md Q16): rows of the group that go here as a message whose end came goes
/// (removeGroupMessagesAtTheirEnd:inChat:): the copy of a file, its transfer and the mark against a serve; then the
/// screens and the notifications are told by the events the app keyed them with, read before the rows go.
- (void)removeGroupMessagesGoneHere:(NSArray<OCTMessageAbstract *> *)messages
                             inChat:(OCTChat *)chat
{
    if (! chat || chat.isInvalidated) {
        return;
    }
    // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): a part of a whole goes with its whole here too, by a
    // 0x42 of its author and by a deletion or a purge of a moderator alike, so that the screens and the notifications
    // are told of every part; the 0x42 of another part of it, which Delete for everyone sends too, then finds no row.
    // removeGroupMessages, under it, takes the wholes again and finds no row more: each is here once.
    messages = [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:messages];
    NSMutableArray<OCTMessageAbstract *> *rows = [NSMutableArray array];
    NSMutableArray<NSString *> *identifiers = [NSMutableArray array];
    NSMutableArray<NSString *> *eventKeys = [NSMutableArray array];
    for (OCTMessageAbstract *message in messages) {
        if (message.isInvalidated) {
            continue;
        }
        [rows addObject:message];
        if (message.uniqueIdentifier.length > 0) {
            [identifiers addObject:message.uniqueIdentifier];
        }
        NSString *eventKey = kqGroupRowEventKey(message);
        if (eventKey) {
            [eventKeys addObject:eventKey];
        }
    }
    if (rows.count == 0) {
        return;
    }
    NSString *chatIdentifier = chat.uniqueIdentifier;
    [self removeGroupMessagesAtTheirEnd:rows inChat:chat];
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTAutoDeleteRemovedIdentifiersKey : identifiers,
        kOCTAutoDeleteRemovedEventKeysKey : eventKeys,
        kOCTAutoDeleteRemovedChatsKey : chatIdentifier ? @[chatIdentifier] : @[],
    }];
}

- (void)removeGroupMessagesAtTheirEnd:(NSArray<OCTMessageAbstract *> *)messages inChat:(OCTChat *)chat
{
    NSString *home = NSHomeDirectory();
    for (OCTMessageAbstract *message in messages) {
        [self stopGroupFileOfMessage:message inChat:chat];
        NSString *path = message.isInvalidated ? nil : [message.messageFile filePath];
        // KHANDAQ (16.12.2026): only a file inside the app's home (removableFileAtPath:home:).
        if ([OCTSubmanagerGroupsImpl removableFileAtPath:path home:home]) {
            [[NSFileManager defaultManager] removeItemAtPath:[path stringByResolvingSymlinksInPath] error:nil];
        }
    }
    [self removeStoppedGroupMessages:messages inChat:chat];
}

#pragma mark - KHANDAQ (task 50, MSG-44) the wholes of a group (docs/LONG-TEXTS.md 7.4)

/// The live path of the wholes, made with the first map that comes (OCTGroupWholeReceive). Main thread.
- (OCTGroupWholeReceive *)groupWholeReceive
{
    if (! self.wholeReceive) {
        self.wholeReceive = [[OCTGroupWholeReceive alloc] initWithPlatform:self];
    }
    return self.wholeReceive;
}

/// A map of a member's whole (02 6E) that came to the group, to the receiver of its group: its author is the member
/// toxcore names as its sender (7.3); one of ours, came back, is dropped.
- (void)takeGroupWholeMap:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (chat.groupChatIdHex.length == 0) {
        return;
    }
    __block NSString *senderKey = nil;
    __block NSString *selfKey = nil;
    [self performSyncOnToxQueue:^(OCTTox *tox) {
        senderKey = [tox groupPeerPublicKeyHexForGroupNumber:groupNumber peerId:peerId error:nil];
        selfKey = [tox groupSelfPublicKeyHexForGroupNumber:groupNumber error:nil];
    }];
    if (senderKey.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE
        || (selfKey.length > 0 && [senderKey caseInsensitiveCompare:selfKey] == NSOrderedSame)) {
        return;
    }
    [[self groupWholeReceive] map:data groupId:chat.groupChatIdHex fromMember:senderKey.uppercaseString];
}

/// The maps of the history of the wholes, made with the first map that comes (OCTGroupWholeRelayed). Main thread.
- (OCTGroupWholeRelayed *)groupWholeRelayed
{
    if (! self.wholeRelayed) {
        self.wholeRelayed = [[OCTGroupWholeRelayed alloc] initWithPlatform:self];
    }
    return self.wholeRelayed;
}

/// A map of a whole a member served us with the history (02 6E on the private path), to the maps of its group (7.5).
- (void)takeGroupWholeRelayed:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber
{
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (chat.groupChatIdHex.length == 0) {
        return;
    }
    [[self groupWholeRelayed] relayed:data groupId:chat.groupChatIdHex];
}

/// A packet to us alone once the sync handled it: a row of the history (01 02) makes the maps of the history of its
/// group that name it look for their texts. Nothing to do while none came.
- (void)groupWholeHistoryRow:(NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber
{
    if (self.wholeRelayed == nil || ! [OCTGroupWholeRelayed isHistoryRowPacket:data]) {
        return;
    }
    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];
    if (chat.groupChatIdHex.length == 0) {
        return;
    }
    [self.wholeRelayed historyRow:data groupId:chat.groupChatIdHex];
}

- (void)endGroupWholeMapsNow
{
    [self.wholeReceive ends];
    [self.wholeRelayed ends];
}

- (BOOL)groupWholeHoldsMessage:(nullable OCTMessageAbstract *)message
{
    return message != nil && ! message.isInvalidated && [self.wholeReceive holdsRow:message.uniqueIdentifier];
}

#pragma mark OCTGroupWholeReceivePlatform

- (int64_t)wholeNowMs
{
    // The 60 s of a map go on while the device sleeps, as its author's do.
    return (int64_t)(clock_gettime_nsec_np(CLOCK_MONOTONIC) / NSEC_PER_MSEC);
}

- (void)wholeAfterMs:(int64_t)delayMs run:(dispatch_block_t)block
{
    dispatch_after(dispatch_walltime(NULL, MAX((int64_t)0, delayMs) * (int64_t)NSEC_PER_MSEC),
                   dispatch_get_main_queue(), block);
}

- (nullable NSData *)wholeSigningKeyOfMember:(NSString *)member groupId:(NSString *)groupId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = groupId.length > 0 ? [realmManager chatWithGroupChatIdHex:groupId] : nil;
    if (! chat || member.length == 0) {
        return nil;
    }
    [self setupSignedHistoryIfNeeded];
    return [self.signedHistory learnedSigningKeyForGroupNumber:(OCTToxGroupNumber)chat.groupNumber authorPubHex:member];
}

- (BOOL)wholeBindRows:(NSArray<NSString *> *)rows
              groupId:(NSString *)groupId
               author:(NSString *)author
                words:(NSString *)words
                  map:(NSData *)map
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = groupId.length > 0 ? [realmManager chatWithGroupChatIdHex:groupId] : nil;
    return chat != nil && [realmManager bindGroupWholeRows:rows inChat:chat author:author words:words map:map];
}

- (BOOL)wholeRowStored:(NSString *)row
{
    OCTMessageAbstract *message = row.length > 0
        ? [[self.dataSource managerGetRealmManager] objectWithUniqueIdentifier:row class:[OCTMessageAbstract class]]
        : nil;
    return message != nil && ! message.isInvalidated;
}

- (void)wholeNotifyRows:(NSArray<NSString *> *)rows groupId:(NSString *)groupId whole:(BOOL)whole
{
    [[self.dataSource managerGetNotificationCenter] postNotificationName:kOCTGroupWholeNoticeNotification
                                                                  object:nil
                                                                userInfo:@{
        kOCTGroupWholeNoticeRowsKey: [rows copy] ?: @[],
        kOCTGroupWholeNoticeWholeKey: @(whole),
    }];
}

#pragma mark OCTGroupWholeRelayedPlatform

- (nullable OCTGroupWholeRelayedRow *)wholeTextOfAuthor:(NSString *)author
                                              messageId:(NSString *)messageId
                                                groupId:(NSString *)groupId
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTChat *chat = groupId.length > 0 ? [realmManager chatWithGroupChatIdHex:groupId] : nil;
    NSData *idBytes = [OCTNgcHskStore dataFromHex:messageId];
    if (chat == nil || idBytes.length != 4 || author.length != 2 * TOX_GROUP_PEER_PUBLIC_KEY_SIZE) {
        return nil;
    }
    const uint8_t *bytes = idBytes.bytes;
    const uint32_t textId = (uint32_t)bytes[0] << 24 | (uint32_t)bytes[1] << 16 | (uint32_t)bytes[2] << 8 | bytes[3];
    RLMResults *rows = [realmManager groupPublicTextRowsInChat:chat messageId:textId authorKeyHex:author];
    // The key each text kept of its author when it came, as a reaction to it names them (kqGroupTextRowAuthorKey).
    for (OCTMessageAbstract *row in rows) {
        NSString *rowKey = kqGroupTextRowAuthorKey(row);
        if (rowKey == nil || [rowKey caseInsensitiveCompare:author] != NSOrderedSame) {
            continue;
        }
        NSString *unique = row.uniqueIdentifier ?: @"";
        return [[OCTGroupWholeRelayedRow alloc]
            initWithRow:unique
                  words:[row.messageText.text dataUsingEncoding:NSUTF8StringEncoding] ?: [NSData data]
                   free:row.groupWholeFirst.length == 0 && ! [self.wholeReceive holdsRow:unique]];
    }
    return nil;
}

@end
