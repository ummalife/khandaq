// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>

#import "OCTToxConstants.h"
#import "OCTGroupContactExchange.h"
#import "OCTGroupPhoto.h"
#import "OCTGroupHiddenList.h"
#import "OCTGroupModeration.h"

@class OCTChat;
@class OCTForumTopicHeld;
@class OCTMessageAbstract;
@class OCTOnlineSeenMember;
@class RLMResults;

FOUNDATION_EXPORT NSNotificationName const kOCTGroupConnectionStatusChangeNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey;
FOUNDATION_EXPORT NSNotificationName const kOCTGroupPeersUpdatedNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupPeersUpdatedChatUniqueIdentifierKey;
FOUNDATION_EXPORT NSNotificationName const kOCTGroupLiveVideoActivityNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupLiveVideoActivityGroupNumberKey;
/**
 * KHANDAQ (task 48, 24.12.2026): our name in a group, changed by setGroupSelfPeerName:forChat:error:, posted on the
 * thread that renamed us once toxcore took it: the chat (kOCTGroupSelfNameChangedChatUniqueIdentifierKey) and the name
 * toxcore took (kOCTGroupSelfNameChangedNameKey). An open screen of the group keeps it for the mentions of us.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTGroupSelfNameChangedNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupSelfNameChangedChatUniqueIdentifierKey;
FOUNDATION_EXPORT NSString *const kOCTGroupSelfNameChangedNameKey;
/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): texts of a group notify now as one message, posted on the main
 * thread as the receive path decides it: a whole bound (kOCTGroupWholeNoticeWholeKey YES), its rows in the order of its
 * parts, the first the message it notifies as, with the whole's words; or a text a map took and gave back, a message of
 * its own, its row alone. kOCTGroupWholeNoticeRowsKey: the uniqueIdentifiers of their messages.
 */
FOUNDATION_EXPORT NSNotificationName const kOCTGroupWholeNoticeNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupWholeNoticeRowsKey;
FOUNDATION_EXPORT NSString *const kOCTGroupWholeNoticeWholeKey;
/**
 * KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 34, 35 and 54): what the profile holds of the topics of a
 * group changed: a topic taken (made, renamed, closed or reopened, by an event or a packet of the list), or every one
 * forgotten as we left the group. Posted on the main thread, a turn after the write: the group's chat id in upper case
 * (kOCTGroupForumTopicsChangedGroupIdKey). The list of topics and the screens of the group read what is held again
 * (forumTopicsHeldInChat:).
 */
FOUNDATION_EXPORT NSNotificationName const kOCTGroupForumTopicsChangedNotification;
FOUNDATION_EXPORT NSString *const kOCTGroupForumTopicsChangedGroupIdKey;

typedef NS_ENUM(NSInteger, OCTGroupLiveVideoIconState) {
    OCTGroupLiveVideoIconStateInactive = 0,
    OCTGroupLiveVideoIconStateIncoming = 1,
    OCTGroupLiveVideoIconStateActive = 2,
};

@protocol OCTSubmanagerGroups;
@protocol OCTSubmanagerGroupsDelegate <NSObject>
- (void)submanagerGroups:(nonnull id<OCTSubmanagerGroups>)submanager
didReceiveInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
              inviteData:(nonnull NSData *)inviteData
               groupName:(nullable NSString *)groupName;

- (void)submanagerGroups:(nonnull id<OCTSubmanagerGroups>)submanager
          groupJoinDidFail:(OCTToxGroupJoinFail)failType
                   forChat:(nonnull OCTChat *)chat;
@end

@protocol OCTSubmanagerGroups <NSObject>

@property (weak, nonatomic, nullable) id<OCTSubmanagerGroupsDelegate> delegate;

- (OCTToxGroupNumber)createPublicGroupWithName:(NSString *)groupName
                                      peerName:(NSString *)peerName
                                         error:(NSError **)error;

- (void)createPublicGroupWithName:(NSString *)groupName
                         peerName:(NSString *)peerName
                       completion:(void (^)(OCTToxGroupNumber groupNumber, NSError *_Nullable error))completion;

- (OCTToxGroupNumber)createPrivateGroupWithName:(NSString *)groupName
                                       peerName:(NSString *)peerName
                                          error:(NSError **)error;

- (void)createPrivateGroupWithName:(NSString *)groupName
                          peerName:(NSString *)peerName
                        completion:(void (^)(OCTToxGroupNumber groupNumber, NSError *_Nullable error))completion;

- (OCTToxGroupNumber)joinGroupWithChatIdHex:(NSString *)chatIdHex
                                   peerName:(NSString *)peerName
                                   password:(nullable NSString *)password
                                      error:(NSError **)error;

/**
 * KHANDAQ (QA live, F11): when the leave notice to the group was queued, tox_group_leave follows about 12 s later,
 * once toxcore has resent the notice; for the app the group is gone at once all the same, and YES is returned.
 */
- (BOOL)leaveGroupWithNumber:(OCTToxGroupNumber)groupNumber
                partMessage:(nullable NSString *)partMessage
                      error:(NSError **)error;

/**
 * KHANDAQ (QA live, F11): leaves at once the groups whose leave still waits for the notice's resends, clears their
 * record in the profile and saves it. The app calls it before the manager goes: quit, logout, switching or deleting
 * the profile, a tox restart. Main queue.
 */
- (void)leavePendingGroupsNow;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the session ends: every map of a whole that waits ends now, as at
 * its 60 s, and the texts it took notify now (kOCTGroupWholeNoticeNotification); none waits into the next. The app
 * calls it before the manager goes on quit, logout and a tox restart. Main queue.
 */
- (void)endGroupWholeMapsNow;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): whether a map of a whole that waits took this text of a group: its
 * notification waits for the notice that names it (kOCTGroupWholeNoticeNotification). Main queue.
 */
- (BOOL)groupWholeHoldsMessage:(nullable OCTMessageAbstract *)message NS_SWIFT_NAME(groupWholeHolds(_:));

- (BOOL)sendMessage:(NSString *)message
               type:(OCTToxMessageType)type
        groupNumber:(OCTToxGroupNumber)groupNumber
          messageId:(nullable uint32_t *)messageId
              error:(NSError **)error;

- (nullable NSString *)chatIdHexForGroupNumber:(OCTToxGroupNumber)groupNumber error:(NSError **)error;

- (nullable NSString *)chatIdHexForChat:(OCTChat *)chat error:(NSError **)error;

- (nullable OCTChat *)chatForGroupNumber:(OCTToxGroupNumber)groupNumber;

- (int32_t)peerCountForChat:(OCTChat *)chat;

// KHANDAQ (#9): saved members currently offline. Total real members = peerCountForChat + this.
- (int32_t)offlinePeerCountForChat:(OCTChat *)chat;

- (RLMResults *)peersForChat:(OCTChat *)chat;

/**
 * KHANDAQ (inbox #50): the members this device knew in the group, by their key in it (OCTGroupMember): the ones
 * toxcore lists now (also in peersForChat:) and the ones it does not. After a start toxcore lists only the members
 * that have reconnected; the others are offline. A member that left, and you, are not among them.
 */
- (RLMResults *)knownMembersForChat:(OCTChat *)chat;

- (void)refreshPeersForChat:(OCTChat *)chat;

// KHANDAQ (#25): force an immediate reconnect of a stalled group when its chat is opened.
- (void)foregroundReconnectForChat:(OCTChat *)chat;

- (void)prepareGroupLiveMediaMonitoringForChat:(OCTChat *)chat;

- (void)syncGroupsWithTox;

- (void)setGroupBackgroundWorkPaused:(BOOL)paused;

- (nullable OCTChat *)acceptGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                             inviteData:(NSData *)inviteData
                                              groupName:(nullable NSString *)groupName
                                               password:(nullable NSString *)password
                                                  error:(NSError **)error;

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 8 and 9.1): Join (`typedPassword` nil) or Join with a password
 * on an invitation. It is taken with what was typed, its white space around taken off, else with the password kept for
 * the group (a join of it by its ID that waits for its first sync), else with none. A password past 32 bytes takes
 * nothing: nil with OCTToxErrorGroupInviteAcceptTooLong.
 */
- (nullable OCTChat *)joinGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
                                           inviteData:(NSData *)inviteData
                                            groupName:(nullable NSString *)groupName
                                        typedPassword:(nullable NSString *)typedPassword
                                                error:(NSError **)error;

/// KHANDAQ (GRP-10, section 4, rules 6 and 9.2): whether Enter password is offered for the chat's group now: its
/// members refused it for its password last, and it never synced on this device, or it is public.
- (BOOL)groupOffersPasswordEntryForChat:(OCTChat *)chat;

/// KHANDAQ (GRP-10, section 4, rule 6): whether Enter password joins the group as a new member: this device synced
/// it. The history stays, the role does not; the person is told so before.
- (BOOL)groupPasswordEntryRejoinsAsNewMemberForChat:(OCTChat *)chat;

/**
 * KHANDAQ (GRP-10, section 4, rules 6 and 9.3): Enter password. Leaves the instance this device has of the group and
 * joins the group by its ID with the password typed, white space around it taken off, which is kept beside the chat
 * id; an invitation into the group is taken by itself with it then. NO with an error when it is not offered, empty or
 * past 32 bytes, or when toxcore refuses the join.
 */
- (BOOL)enterGroupPassword:(NSString *)typedPassword forChat:(OCTChat *)chat error:(NSError **)error;

/// KHANDAQ (GRP-10, section 4, rule 9.4): while a join of the group by its ID after Enter password waits for an
/// invitation, the key of the contact whose invitation was taken last ("" when there was none); nil when none waits.
- (nullable NSString *)groupPasswordJoinInviterKeyForChat:(OCTChat *)chat;

- (BOOL)inviteFriendWithNumber:(OCTToxFriendNumber)friendNumber
                 toGroupNumber:(OCTToxGroupNumber)groupNumber
                         error:(NSError **)error;

- (void)sendMessageToChat:(OCTChat *)chat
                     text:(NSString *)text
                     type:(OCTToxMessageType)type
             successBlock:(void (^)(OCTMessageAbstract *message))successBlock
             failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours with no file to the group. `messages` are its
 * messages in their order (section 2), each its parts in their order as 7.2 cuts them (AirTextLimit.groupMessages),
 * a part of at most kOCTToxGroupMaxMessageLength bytes. Message m is dated writtenMs + 16m and its part k
 * writtenMs + 16m + k, in ms since 1970 (the dates of 7.1; the app keeps the floor of each group, GroupWholeSend). A
 * message of one part goes as a text of its own. One of more goes as its map (OCTGroupWholeMap, 02 6E), signed with our
 * history-signing key of the group, right before the first try of its first part at which the group is ready, then
 * its parts, in one block of the tox queue: no other text of ours goes between the map and its last part. A try that
 * toxcore refuses sends no map again. With no signing key, or parts no map names, no map goes, and the parts go as
 * messages of their own. Each part that went is a row of its own with the id toxcore gave it; the 02 69, 02 51 and
 * 02 68 of the parts of a message go after its last part, in their order. Each message that went wakes the members
 * away once, with its first part.
 *
 * What waits for the group, as -sendMessageToChat:text:... has a text wait: when the first part of a message waits, the
 * message waits whole, one row of all its words dated as the message, which wakes the members away with its first part
 * and goes from the queue cut as it is then, as its map and its parts; when a part after the first waits, the parts
 * from it on wait, each a row of its own dated as it would have gone, and go from the queue before any text of ours
 * written after them, with no map and no wake. Each message after one that waits waits whole, and wakes nobody.
 * successBlock: the rows of the text, those that went and those that wait, in their order. failureBlock: the first
 * part that did not go, counted over all the parts of the text, and toxcore's error: the parts before it went and stay
 * messages of their own, and nothing of the text from it on is kept. A part longer than one message of the group is
 * refused before anything goes, at 0.
 */
- (void)sendTextToChat:(nonnull OCTChat *)chat
              messages:(nonnull NSArray<NSArray<NSString *> *> *)messages
             writtenMs:(int64_t)writtenMs
          successBlock:(nullable void (^)(NSArray<OCTMessageAbstract *> *_Nonnull rows))successBlock
          failureBlock:(nullable void (^)(NSUInteger refusedAt, NSError *_Nullable error))failureBlock
    NS_SWIFT_NAME(sendText(to:messages:writtenMs:successBlock:failureBlock:));

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours that waited for the group whole, in the parts it
 * goes as now, as the app cuts a message of a text to a group (AirTextLimit.groupParts(ofWaiting:)). Asked on the main
 * thread, where the queue of a group is sent. nil, or parts that do not make the text as the app puts them together
 * (textOfGroupParts), each of at most one message of the group and 16 at the most: the text is cut after the last whole
 * character that fits.
 */
@property (nonatomic, copy, nullable) NSArray<NSString *> *_Nonnull (^partsOfGroupText)(NSString *_Nonnull text);

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1; GRP-16): the text a message of a text of ours to a group is made
 * of, put together from the parts it goes as: the row it waits in for the group whole, and what the parts of
 * partsOfGroupText must make again for the queue to send them. nil: the parts one after the other, as they are. The
 * app gives it when its parts are not its words cut, as those of a text of a topic, each of which opens with the
 * block of the topic. Asked on the main thread, as partsOfGroupText.
 */
@property (nonatomic, copy, nullable) NSString *_Nonnull (^textOfGroupParts)(NSArray<NSString *> *_Nonnull parts);

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): told, on the main thread, the time in ms since 1970 of the last of
 * the rows of ours just written into the log of the group that the app did not date: those of a caption, after its
 * file (-addHeldGroupCaptionWithParts:toChat:). The app dates the next text or file of ours there at least 1 ms after
 * it (GroupWholeSend.rowsWritten). nil: nobody is told.
 */
@property (nonatomic, copy, nullable) void (^groupOwnRowsWritten)(OCTChat *_Nonnull chat, int64_t lastMs);

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): asked, as the row of a file of ours to the group is written, the
 * time in ms since 1970 it is dated by: that of a text of ours of one message written now (GroupWholeSend.dated), so
 * that no file of ours stands among the messages of a text of ours. Its packets say the whole seconds of it (created,
 * docs/LARGE-FILES.md section 12), and the rows of its caption are dated after it. Asked on the thread the file is
 * handed over on, once nothing refuses it before its row. nil: now.
 */
@property (nonatomic, copy, nullable) int64_t (^groupFileDated)(OCTChat *_Nonnull chat);

- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (28.11.2026): as sendFileAtPath:toChat:moveToUploads:successBlock:failureBlock:, for a file sent as a reply.
 * `replyHeader` is the header a text reply carries, with an empty body: the file's message keeps it, and the group
 * gets it in packet 0x45 each time the file starts (its live packet or its BEGIN). nil, or one that is not a reply
 * header, sends the file as before.
 */
- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (inbox #77): as sendFileAtPath:toChat:moveToUploads:replyHeader:successBlock:failureBlock:, and
 * `offeredBlock` runs on the main queue, with the file's message, once this send handed the file's offer to toxcore:
 * its single packet, or the BEGIN of a file in chunks, before the chunks and before successBlock. A member takes a text
 * of the file's author that comes 0 to 5 s after the offer for its caption, so a caption sent from here stays with the
 * file however long its chunks take. It does not run for a file that waits for the group (successBlock runs at once
 * then), for a file refused on the spot, for one that stops before its offer went, or once the chat or the message
 * has been removed.
 */
- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
          offeredBlock:(nullable void (^)(OCTMessageAbstract *message))offeredBlock
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (media albums, DESIGN-media-albums.md 2.5): as
 * sendFileAtPath:toChat:moveToUploads:replyHeader:offeredBlock:successBlock:failureBlock:, with the 32-byte id the file
 * goes with: `msgIdHex`, 64 hex, the item's album tag. nil, or one of another length, makes a random id, as before.
 */
- (void)sendFileAtPath:(NSString *)filePath
                toChat:(OCTChat *)chat
          moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
              msgIdHex:(nullable NSString *)msgIdHex
          offeredBlock:(nullable void (^)(OCTMessageAbstract *message))offeredBlock
          successBlock:(void (^)(OCTMessageAbstract *message))successBlock
          failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * KHANDAQ (wave 1, 30.11.2026): the caption of several photos or videos sent at once, as Android writes it
 * (MediaSendPreviewHelper.writeWaitingGroupCaption, GroupCaptionHold). Its rows are written now, waiting for the
 * group, the first one flagged as the caption, so that it stands under its file in the sender's feed at once. They are
 * held: no flush of the group sends them until -releaseHeldGroupMessagesWithIdentifiers:inChat: lets them go, once
 * their file's offer went. The hold is kept in memory only: after a restart the rows go with the group's next flush.
 * `parts` are the texts of the caption in order, each within one group message. Returns the unique identifiers of the
 * rows written, in order; nil when none could be. Main queue. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the
 * rows, j from 0, are dated 1 + j ms after the row of the file of ours handed over last in the chat in this run, the
 * caption's, which the app hands over right before; with none, from now; groupOwnRowsWritten is told the last of them.
 */
- (nullable NSArray<NSString *> *)addHeldGroupCaptionWithParts:(NSArray<NSString *> *)parts toChat:(OCTChat *)chat;

/**
 * KHANDAQ (wave 1, 30.11.2026): lets rows held by -addHeldGroupCaptionWithParts:toChat: go. They are sent now when the
 * group can take them and wait for it otherwise; either way the away contacts wake for them, as for a text sent now.
 * Identifiers that are not held are left as they are. Main queue.
 */
- (void)releaseHeldGroupMessagesWithIdentifiers:(NSArray<NSString *> *)identifiers inChat:(OCTChat *)chat;

/**
 * KHANDAQ (media albums, DESIGN-media-albums.md 5.6): as -releaseHeldGroupMessagesWithIdentifiers:inChat:, and
 * `wakeAway` says whether the away contacts wake for the rows let go. The caption of an album wakes nobody: the wake of
 * its item 0 carried it. Main queue.
 */
- (void)releaseHeldGroupMessagesWithIdentifiers:(NSArray<NSString *> *)identifiers
                                         inChat:(OCTChat *)chat
                                       wakeAway:(BOOL)wakeAway;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): the caption of the file of ours
 * `msgIdHex` in the chat, as the app sends it once that file settled, its rows not written held with it
 * (-addHeldGroupCaptionWithParts:toChat:). While rule 7 decided for the send of that file in this run, or, where this
 * run decided nothing for it, decides for it now, the caption goes only as its rows: written now under that file, 1 + j
 * ms after its row, the first flagged as the caption, and let go at once, with `wakeAway` as
 * -releaseHeldGroupMessagesWithIdentifiers:inChat:wakeAway: takes it; they wait for the offer of the file. Rows that
 * cannot be written so, or whose place under the file a row of ours holds, are not, and the caption does not go. YES
 * then. NO where rule 7 decides for no such file: nothing is written, and the app sends the caption as before. `parts`
 * as -addHeldGroupCaptionWithParts:toChat: takes them. Main queue.
 */
- (BOOL)sendGroupCaptionUnderRule7WithParts:(nonnull NSArray<NSString *> *)parts
                         ofFileWithMsgIdHex:(nonnull NSString *)msgIdHex
                                     toChat:(nonnull OCTChat *)chat
                                   wakeAway:(BOOL)wakeAway
    NS_SWIFT_NAME(sendGroupCaptionUnderRule7(withParts:ofFileWithMsgIdHex:to:wakeAway:));

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/POWER.md, 29.12.2026): whether
 * `message`, a row of ours that waits in a private group, waits there under rule 7 as the last check of its group's
 * queue found it: a file of ours for a member it goes to, the check at its send and at each flush, until a member
 * joins that group; or a row of the caption of a file of ours for the offer of that file, the check at each flush,
 * until that offer goes. Nothing of such a row can go then: it is no work for a push wake or for the pace of the loop.
 * Read from memory alone, never from the database or on the tox queue: NO for every other row, and after a start of
 * the app until a check finds it waiting. Main thread.
 */
- (BOOL)groupMessageWaitsUnderRule7:(nullable OCTMessageAbstract *)message
    NS_SWIFT_NAME(groupMessageWaitsUnderRule7(_:));

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): whether rule 7 decides for a file of ours sent to the
 * group of `chat` now, as it would decide for the send of such a file (DESIGN-ngc-signed-history-sync.md section 12
 * rule 7): the caption of that send goes in the fields of the first BEGIN of its last file then, and the preview of the
 * send weighs it by their room. NO while groupCaptionFieldsSend is off, for a chat of no group here, and where rule 7
 * decides for no such file. Main thread: it reads the Realm.
 */
- (BOOL)ownFileSentNowDecidedByRule7InChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(ownFileSentNowDecidedByRule7(in:));

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long; docs/LONG-TEXTS.md 7.6 rule 2): whether `text` in place
 * of the words of `row`, a row of the caption of a file of ours whose first BEGIN is still to go, leaves the caption
 * with the words of its other rows no room in the fields of that BEGIN (OCTBeginCaption
 * +captionOfMessages:hasRoomInVersion:, of the version the size of the file makes), where the caption takes the fields
 * there: rule 7 decides for the file, which is not from before the switch, and the caption does not go as texts. NO
 * while groupCaptionFieldsSend is off, for any other row, and where the room cannot be weighed. Main thread: it reads
 * the Realm.
 */
- (BOOL)ownCaptionRow:(nonnull OCTMessageAbstract *)row editHasNoRoomWithText:(nonnull NSString *)text
    NS_SWIFT_NAME(ownCaptionRow(_:editHasNoRoomWithText:));

- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat leaveGroup:(BOOL)leaveGroup;

- (NSUInteger)removeGroupSystemMessagesInChat:(OCTChat *)chat;

- (NSUInteger)groupSystemMessageCountForChat:(OCTChat *)chat;

/**
 * Posted on the main queue, with the group's chat-id hex as `object`, when a signature has just
 * proved a row that is probably already on screen wearing the "sender not verified" marker. The
 * verdict is not part of the message object, so no Realm notification fires for it — an open chat
 * has to be told to ask again. Declared here as well so the UI layer can observe it.
 *
 * KHANDAQ (inbox #72): posted the same way when the author's live copy has proved such a row
 * (-isGroupMessageAttributable:inChat:).
 */
extern NSString *const kOCTNgcSignedHistoryVerdictStoredNotification;

/**
 * KHANDAQ (audit#2 finding 1): does a signature prove who wrote this relayed row?
 *
 * Only history-synced rows can answer anything but NO: a live row is authenticated by the
 * transport itself. A file answers as said below. The verdict of a text is
 * re-derived from the row being asked about — its timestamp and its exact text — so a verdict
 * earned by one message can never vouch for another that reuses the same (group, msg_id, author).
 *
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a file answers YES once it
 * keeps its author's signature, which verified over the record of that file (02 53) before the row
 * kept it, and which a hash of its bytes other than the signed one drops.
 *
 * @return NO whenever the claim is merely unproved, which is every message until both sides run a
 *         client that announces a signing key. "Unproved" is not "forged": the UI says so in words.
 *         NO too for a row only the author's live copy proved (inbox #72): that is no signature.
 */
- (BOOL)isGroupMessageAuthorVerified:(nullable OCTMessageAbstract *)message inChat:(nullable OCTChat *)chat;

/**
 * KHANDAQ (re-review 2026-08-22, KQ-03) — may this relayed row be shown as a message FROM the author
 * it names?
 *
 * NO exactly when the claimed author is known to sign, this row carries no verifying signature, and
 * their signing key is old enough that the directory would accept a replacement. That combination is
 * the one in which any other group member can relay a record naming an absent author, and it used to
 * be displayed under that identity with only a small marker beside it.
 *
 * The row itself is kept — discarding it would lose real history whenever a peer loses its key — but
 * the caller must render it as relayed content of unknown authorship.
 *
 * KHANDAQ (inbox #72, K-01): YES as well once the author's live copy proved the row: a live text
 * toxcore took from the peer with the key the row claims, with its message id and exact words. A
 * row under a key that was ours stays NO.
 *
 * KHANDAQ (inbox #88): and once the author's own peer served the row as history (syncerIsAuthor, as
 * Android and the desktop name it): a text by its message id and exact words, a file only for the row
 * that copy made. The row does not say who relayed it, so the sync stores that proof when the copy
 * comes (OCTNgcSignedHistory). A copy another member relays stays NO, as before.
 *
 * KHANDAQ (05.12.2026, K-01, docs/DESIGN-history-new-members.md rule 28): and NO for every other relayed row that
 * nothing proved, also of an author who never announced a signing key (an older client, or the desktop): such a row was
 * named for the author its relaying member claimed. A row stored before this rule takes the name as any row does, once
 * one of the proofs is recorded for it.
 */
- (BOOL)isGroupMessageAttributable:(nullable OCTMessageAbstract *)message inChat:(nullable OCTChat *)chat;

- (BOOL)isGroupPeerOnlineWithId:(uint32_t)peerId inChat:(OCTChat *)chat;

- (NSTimeInterval)groupPeerLastSeenDateIntervalForPeerId:(uint32_t)peerId inChat:(OCTChat *)chat;

/**
 * The members of the group online now besides you: the peers toxcore lists for the group, you left
 * out, whose connection is not NONE. peerCount, by contrast, counts you too.
 */
- (int32_t)onlineGroupPeerCountForChat:(OCTChat *)chat;

- (nullable NSString *)groupSelfPeerNameForChat:(OCTChat *)chat error:(NSError **)error;

- (uint32_t)groupSelfPeerIdForChat:(OCTChat *)chat;

/**
 * KHANDAQ (28.11.2026, the tap on a quote): your own public key in the group (NGC keys are per group), in hex; nil while
 * toxcore does not have the group. A reply to your own message names you by its tail, as Android and the desktop do.
 */
- (nullable NSString *)groupSelfPublicKeyForChat:(OCTChat *)chat;

/**
 * KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): the keys this profile had in the group before the
 * one it has now (a member gets a new key at every join), in upper case and sorted; none while toxcore gives us no key
 * in the group. A block of mentions that lists one names us by itself, as the chat list counts it (GRP-15). Read from
 * the keys kept for the group, not from its members.
 */
- (nonnull NSArray<NSString *> *)groupEarlierSelfPublicKeysForChat:(OCTChat *)chat;

- (BOOL)setGroupSelfPeerName:(NSString *)name forChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)cancelGroupFileTransferForMessage:(OCTMessageAbstract *)message error:(NSError **)error;

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): whether a file of a member that comes in chunks comes by
 * itself, as the downloads rule of the app says (a file of Khandaq Community: yes, held there); asked on the main thread
 * at its BEGIN. nil takes every file, as before. One not taken keeps nothing, and its row waits for a tap
 * (fetchGroupFileForMessage:error:) with its size.
 */
@property (nonatomic, copy, nullable) BOOL (^groupFileComesByItself)(OCTChat *_Nonnull chat,
                                                                     NSString *_Nonnull fileName,
                                                                     OCTToxFileSize fileSize);

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether the downloads rule of the app would
 * take a member's file of that name and size by itself now, as groupFileComesByItself says, without the room the file
 * needs here and saying nothing. A file of another member this device holds goes to a member that asks it alone only
 * then. Asked on the main thread. nil: it would not, and no file of another member goes.
 */
@property (nonatomic, copy, nullable) BOOL (^groupFileWouldComeByItself)(OCTChat *_Nonnull chat,
                                                                         NSString *_Nonnull fileName,
                                                                         OCTToxFileSize fileSize);

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file whose sender left the group was given up for want of
 * room for the bytes it misses (`missingBytes`) and max(5 %, 100 MB), as its wait would start, during it or once they
 * are back; told on the main thread, before its row ends. nil says nothing.
 */
@property (nonatomic, copy, nullable) void (^groupFileNoRoom)(OCTChat *_Nonnull chat,
                                                              NSString *_Nonnull fileName,
                                                              OCTToxFileSize missingBytes);

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice for old members of a member's file of v2.
 * largeFileNoticeNamed hears that a BEGIN of v2 named it, by its hash, on the main thread, whether the file is taken or
 * not. largeFileNoticeFate answers for a member's text (its sender's key in upper case, when it came): shown, hidden,
 * or held for its BEGIN, when it is asked again noticeHoldMs later with `released`; `synced` for one history sync
 * brings. nil shows every text, as before.
 */
@property (nonatomic, copy, nullable) void (^largeFileNoticeNamed)(OCTChat *_Nonnull chat,
                                                                   NSString *_Nonnull senderPublicKeyHex,
                                                                   NSData *_Nonnull noticeHash);
@property (nonatomic, copy, nullable) NSInteger (^largeFileNoticeFate)(OCTChat *_Nonnull chat,
                                                                       NSString *_Nonnull senderPublicKeyHex,
                                                                       NSString *_Nonnull text,
                                                                       int64_t textAtMs,
                                                                       BOOL synced,
                                                                       BOOL released);

/**
 * KHANDAQ (PWR-01 step 4, inbox #87): whether a member's text holds toxcore's pace (OCTTox holdToxcorePace), asked on
 * the main thread for each text that comes, after its drops (a group being left, our own echo, a blocked member, a
 * notice hidden or held): the text, our key and our name in the group (nil when toxcore cannot say), whether the
 * group is private (YES when toxcore cannot say, as on Android) and whether the text came to us alone. No other
 * callback of a group holds the pace (OCTTox). nil: no text holds it.
 * KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): and the keys we had in the group before our key now
 * (-groupEarlierSelfPublicKeysForChat:), read on the main thread before the block goes to the tox queue.
 */
@property (nonatomic, copy, nullable) BOOL (^groupMessageHoldsPace)(NSString *_Nonnull text,
                                                                    NSString *_Nullable selfPublicKeyHex,
                                                                    NSArray<NSString *> *_Nonnull earlierKeysHex,
                                                                    NSString *_Nullable selfName,
                                                                    BOOL privateGroup,
                                                                    BOOL privateMessage);

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a file of ours over 200 MiB goes as v2 while
 * largeFileV2Send is on (the app's LargeFileRules.groupV2Send); off, nothing over 200 MiB leaves. largeFileNoticeText
 * words its notice for old members in the language of the app, on any thread; largeFileNoticeWent says, on the main
 * thread, whether the notice of the file `msgIdHex` went before; largeFileNoticeSent hears, on the main thread, that it
 * went now, with our key in the group in upper case and its hash, which the file's BEGIN names.
 */
@property (nonatomic, assign) BOOL largeFileV2Send;
/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a file of ours, and the line of a forward of it,
 * go in the fields of the file's BEGIN where rule 7 decides for the file as its first BEGIN goes, while
 * groupCaptionFieldsSend is on (the app's LargeFileRules.groupCaptionFieldsSend); off, a caption goes as section 12
 * rule 7 says it goes now, and every BEGIN of ours goes as before.
 */
@property (nonatomic, assign) BOOL groupCaptionFieldsSend;
@property (nonatomic, copy, nullable) NSString *_Nullable (^largeFileNoticeText)(NSString *_Nonnull fileName,
                                                                                 uint64_t fileSize);
@property (nonatomic, copy, nullable) BOOL (^largeFileNoticeWent)(NSString *_Nonnull msgIdHex);
@property (nonatomic, copy, nullable) void (^largeFileNoticeSent)(OCTChat *_Nonnull chat,
                                                                  NSString *_Nonnull msgIdHex,
                                                                  NSString *_Nonnull selfPublicKeyHex,
                                                                  NSData *_Nonnull noticeHash);

/**
 * KHANDAQ (inbox #106, task 14): Accept on a file of a member that waits for a tap, or Download again on one that
 * stopped, was declined or was cancelled here: the group is asked for it again (the whole file while nothing of it is
 * here), and it comes into its row while its sender keeps it.
 */
- (BOOL)fetchGroupFileForMessage:(OCTMessageAbstract *)message error:(NSError **)error;

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): whether the file of a member a tap asked for (Accept,
 * Download again) was given up in this run with nothing of it here: its sender did not send it. Until it is asked
 * for again. Main thread.
 */
- (BOOL)groupFileWasNotSentAgain:(OCTMessageAbstract *)message;

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the pace a file of ours goes at in `chat`, for the question
 * before a long send, as the pace of the group's files counts it: the members a file goes to now (the peers but this
 * device) and whether toxcore reaches one of them only through a TCP relay. Read on the tox queue, never on the main
 * thread; `completion` runs on the main queue, with 0 members for a chat that is no group here.
 */
- (void)groupFilePaceForChat:(OCTChat *)chat
                  completion:(void (^)(NSUInteger members, BOOL relayed))completion
    NS_SWIFT_NAME(groupFilePace(for:completion:));

/**
 * KHANDAQ (inbox #106, task 14): Decline on a file of a member that waits for a tap, or Cancel on one that comes: what
 * came of it goes, nothing more of it is kept or asked for, after a restart too, until a fetch; nothing is sent to the
 * group. Its row is cancelled by the person (OCTMessageFilePausedByUserCancel).
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members that send it are told, each alone (STOP): its author,
 * and the member its bytes come from when that is another.
 */
- (BOOL)stopGroupFileForMessage:(OCTMessageAbstract *)message error:(NSError **)error;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the screen of the chat draws the row of a
 * member's file. A row of the history kept back (OCTMessageFilePausedByKeptBack), or one that asked here and stopped
 * coming without the person stopping it, asks for its bytes by itself once the downloads setting, its member and a
 * source of its bytes let it, under the count of the rows of the history of its chat that come. A row is looked at at
 * most once in 15 seconds, while its author is in the group for a row without its author's signature; one given up in
 * this run is not. Main thread; it is looked at on a later turn of the main queue, out of the drawing of the screen.
 */
- (void)groupFileRowDrawn:(nonnull OCTMessageAbstract *)message;

/**
 * KHANDAQ (02.12.2026, MED-13): Send again on a file of ours in a group that did not go, cancelled or failed. The same
 * entry goes again, with the same id: it shows as going at once, a member who has a part of it completes that one, and
 * a member who asks for it later gets it. It waits for the group as a new file does when nobody there can get it now.
 *
 * @return NO, with `error`, when the message is no such file, its file is gone, or we may send nothing in its group.
 */
- (BOOL)sendGroupFileAgainForMessage:(OCTMessageAbstract *)message error:(NSError **)error;

- (void)setGroupNotificationsSilent:(BOOL)silent forChat:(OCTChat *)chat;

- (void)setPeerNotificationsSilent:(BOOL)silent peerId:(uint32_t)peerId forChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): a member muted in the group, kept by their key in it, listed
 * or not: the rows of the peers that have the key now and later say so (OCTGroupPeer.peerNotificationsSilent), and a
 * peer number toxcore gives to the next member who joins takes nothing of it.
 */
- (BOOL)isGroupMemberMutedWithPublicKeyHex:(NSString *)publicKeyHex inChat:(OCTChat *)chat;

- (void)setGroupMemberMuted:(BOOL)muted publicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat;

/**
 * KHANDAQ (GRP-09): a member was hidden or shown again (OCTSubmanagerChats.groupMemberHidden): the 190/03 sets go to
 * the friends online again a little later, as after a member is muted (docs/PUSH_PREVIEWS.md, "Group message wakes").
 */
- (void)groupMembersHiddenChanged;

- (BOOL)canKickPeerWithId:(uint32_t)peerId inChat:(OCTChat *)chat;

- (BOOL)kickPeerWithId:(uint32_t)peerId inChat:(OCTChat *)chat error:(NSError **)error;

- (OCTToxGroupRole)peerRoleWithId:(uint32_t)peerId inChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 5): how this device reaches a member toxcore lists now: UDP
 * (direct, with no relay), TCP (via a relay), or none.
 */
- (OCTToxConnectionStatus)groupPeerConnectionStatusWithId:(uint32_t)peerId inChat:(OCTChat *)chat;

- (BOOL)canSetPeerRole:(OCTToxGroupRole)role peerId:(uint32_t)peerId inChat:(OCTChat *)chat;

- (BOOL)setPeerRole:(OCTToxGroupRole)role peerId:(uint32_t)peerId inChat:(OCTChat *)chat error:(NSError **)error;

- (void)refreshGroupMetadataForChat:(OCTChat *)chat;

- (OCTToxGroupRole)selfRoleInChat:(OCTChat *)chat;

- (nullable NSString *)groupTopicForChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)setGroupTopic:(NSString *)topic forChat:(OCTChat *)chat error:(NSError **)error;

- (nullable NSString *)groupPasswordForChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)setGroupPassword:(nullable NSString *)password forChat:(OCTChat *)chat error:(NSError **)error;

- (OCTToxGroupTopicLock)groupTopicLockForChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)setGroupTopicLock:(OCTToxGroupTopicLock)topicLock forChat:(OCTChat *)chat error:(NSError **)error;

- (int32_t)groupPeerLimitForChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)setGroupPeerLimit:(int32_t)peerLimit forChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)canEditGroupTopicInChat:(OCTChat *)chat;

- (void)setPrivateLastReadDateInterval:(NSTimeInterval)interval peerId:(uint32_t)peerId forChat:(OCTChat *)chat;

// KHANDAQ (#54): clear the in-group private-message unread count for the whole chat (all peer rows).
- (void)markAllPrivateThreadsReadForChat:(OCTChat *)chat;

- (int32_t)unreadPrivateMessageCountForPeerId:(uint32_t)peerId inChat:(OCTChat *)chat;

- (int32_t)totalUnreadPrivateMessageCountForChat:(OCTChat *)chat;

- (BOOL)isGroupAtPeerCapacityForChat:(OCTChat *)chat;

- (BOOL)isGroupConnectedForChat:(OCTChat *)chat;

- (NSInteger)groupJoinAttemptForChat:(OCTChat *)chat;

- (BOOL)isGroupJoinRetryRunningForChat:(OCTChat *)chat;

/**
 * Who can join, as toxcore holds it. KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): private before the group
 * synced on this device, as toxcore holds its own default then (public), not the group's: a privacy that cannot be read
 * is not public (docs/DESIGN-history-new-members.md, rule 38), and -isGroupSyncedForChat: says it is not known.
 */
- (OCTToxGroupPrivacyState)groupPrivacyStateForChat:(OCTChat *)chat error:(NSError **)error;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): whether this device has the group's shared state: a join by
 * its ID or an invitation taken that no member answered yet has none, and toxcore's settings of it are its own
 * defaults. toxcore gives a group a name with its shared state, never an empty one. NO for a group not in toxcore.
 */
- (BOOL)isGroupSyncedForChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 3, rule 2): the member limit toxcore holds for the group, 0 while it is
 * not known: toxcore answers 0, or the group has not synced on this device (its limit is toxcore's default then).
 */
- (int32_t)knownGroupPeerLimitForChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): a group left with its history: it stays in the list, read only, with
 * the members this device saw last, and nothing joins it again by itself (a start of the app, opening it, the
 * maintenance). An invitation taken into it or a join by its ID makes it ours again, the same chat.
 */
- (BOOL)isGroupLeftForChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): Leave and keep the history: the group is left as
 * -leaveGroupWithNumber: leaves it (the leave notice, then toxcore's leave) and its chat stays, without a group number,
 * marked as left. NO, with `error`, when toxcore did not leave it; the chat is left as it was then.
 * KHANDAQ (MED-16): its files are left as they are, for a leave the app makes by itself (we were removed or banned,
 * docs/GROUP-MODERATION.md rules 39 and 40); the person's Leave is -leaveGroupKeepingHistoryStoppingFilesInChat:error:.
 */
- (BOOL)leaveGroupKeepingHistoryInChat:(OCTChat *)chat error:(NSError **)error;

/**
 * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2, docs/LARGE-FILES.md section 5): Leave and keep the history,
 * as the person chooses it. The files of the group stop first, while a member alone can still be told, their rows
 * staying: a member's file that still comes, and one that waits for a tap sent within 210 minutes, stops as its Cancel
 * stops it, its senders told (STOP); a send of ours that has not gone whole is called off as its Cancel calls it off,
 * said not sent, with Send again; a file of ours that went whole stays sent; the serves here to members end. Then the
 * group is left as -leaveGroupKeepingHistoryInChat:error: leaves it: at once when no STOP is to go, else once the STOPs
 * went to toxcore, 2 s at most. As it is left, what the transfer kept of our files of the group is forgotten, as at a
 * restart of the app: a member that asks for one once the group lets us in again is answered under the number the
 * group has then (rule 4). A second Leave while one waits does nothing more. NO, with `error`, when toxcore did not
 * leave it at once; a leave after the STOPs says so in the log. Main queue.
 */
- (BOOL)leaveGroupKeepingHistoryStoppingFilesInChat:(OCTChat *)chat error:(NSError **)error;


- (BOOL)setGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState forChat:(OCTChat *)chat error:(NSError **)error;

- (OCTToxGroupVoiceState)groupVoiceStateForChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)setGroupVoiceState:(OCTToxGroupVoiceState)voiceState forChat:(OCTChat *)chat error:(NSError **)error;

- (BOOL)startGroupLiveAudioForChat:(OCTChat *)chat error:(NSError **)error;

- (void)stopGroupLiveAudio;

- (BOOL)isGroupLiveAudioActive;

- (BOOL)startGroupLiveVideoForChat:(OCTChat *)chat
                  remoteFrameBlock:(void (^ _Nullable)(UIImage * _Nullable frame))remoteFrameBlock
                   localFrameBlock:(void (^ _Nullable)(UIImage * _Nullable frame))localFrameBlock
                             error:(NSError **)error;

- (void)stopGroupLiveVideo;

- (BOOL)isGroupLiveVideoActive;

- (void)setGroupLiveVideoHighQuality:(BOOL)highQuality forChat:(OCTChat *)chat;

- (BOOL)isGroupLiveVideoHighQuality;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Flip of the group call: our camera turns to the other side, front or
 * back, on the capture queue. Nothing while no video goes.
 */
- (void)switchGroupLiveVideoCamera;

/// Whether our picture in the group call comes from the front camera.
- (BOOL)isGroupLiveVideoFrontCamera;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Camera of the group call: off, our camera stops and no picture of ours
 * goes while the others' video goes on coming; on, it starts again. Nothing while no video goes.
 */
- (void)setGroupLiveVideoCameraEnabled:(BOOL)enabled;

/// Whether our camera sends in the group call.
- (BOOL)isGroupLiveVideoCameraEnabled;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Next of the group call: the next member who sends video in `chat` is
 * shown from their next frame, in the order of their keys; the name of the one shown follows
 * (primaryRecentIncomingGroupLiveVideoPeerNameForChat). Nothing with no other sender.
 */
- (void)showNextGroupLiveVideoSenderForChat:(OCTChat *)chat;

- (OCTGroupLiveVideoIconState)groupLiveVideoIconStateForChat:(OCTChat *)chat;

- (NSUInteger)recentIncomingGroupLiveVideoPeerCountForChat:(OCTChat *)chat;

- (nullable NSString *)primaryRecentIncomingGroupLiveVideoPeerNameForChat:(OCTChat *)chat;

/**
 * KHANDAQ (29.11.2026): a private message of the group to the member whose key in the group is `peerPublicKeyHex`
 * (64 hex digits). toxcore gives a freed peer number to the next member who joins, so a number a screen kept can
 * name someone else by the time it is used. The member's number now is found by the key and checked against it on
 * the tox queue, in the same block as the send, and nothing leaves when the key is not in the group: the failure
 * carries OCTToxErrorGroupSendPrivateMessagePeerNotFound. The row kept of the message names the key asked for.
 * KHANDAQ (30.11.2026): a text longer than kOCTToxGroupMaxPrivateMessageLength bytes is refused before anything else,
 * with OCTToxErrorGroupSendPrivateMessageTooLong.
 */
- (void)sendPrivateMessage:(NSString *)text
           toPeerPublicKey:(NSString *)peerPublicKeyHex
                    inChat:(OCTChat *)chat
              successBlock:(void (^)(OCTMessageAbstract *message))successBlock
              failureBlock:(void (^)(NSError *error))failureBlock;

/**
 * Flush queued group text/file messages for all connected groups.
 */
- (void)flushAllPendingGroupMessagesIfNeeded;

/**
 * KHANDAQ (#192): toggle the OWN reaction on a group TEXT message and broadcast it to the group
 * (KQ NGC custom packet 0x43, wire-compatible with Android). Same emoji removes, a different one
 * replaces. Applied to Realm immediately; best-effort broadcast like group edits/deletes. A private message of the
 * group takes none: it stays as it is and nothing goes.
 */
- (void)toggleReactionOnGroupMessage:(OCTMessageAbstract *)message
                               emoji:(NSString *)emoji
                              inChat:(OCTChat *)chat;

/**
 * KHANDAQ (#193/#179): delete an OWN group TEXT message locally AND retract it for the whole group
 * (KQ NGC packet 0x42, wire-compatible with Android + the existing iOS receiver). Best effort:
 * offline members and old clients keep their copy. Falls back to plain local removal for anything
 * that cannot be retracted (files, incoming messages, pending sends).
 */
- (void)deleteGroupMessageForBoth:(OCTMessageAbstract *)message inChat:(OCTChat *)chat;

/**
 * KHANDAQ (tester 21.11, 8256/8261): delete messages of the group on this device only, for good: a copy that comes
 * again (the members serve the last 130 minutes in the history sync at every join, a sender resends) is not stored
 * again. -deleteGroupMessageForBoth:inChat: and a retraction by the author keep it the same way.
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file that still comes stops coming here, and the members
 * that send it are told (STOP), as Cancel does; a file of ours goes on.
 */
- (void)removeGroupMessages:(NSArray<OCTMessageAbstract *> *)messages inChat:(OCTChat *)chat;

/**
 * KHANDAQ (#208): edit an OWN group TEXT message in place and broadcast the new text to the group
 * (KQ NGC packet 0x41, byte-parity with Android). Own text only; addressed by message_id + frozen
 * author name. Applied to Realm immediately. A private message of the group has no edit
 * (docs/MESSAGE-TIME-AND-EDITS.md 3.1): it stays as it is and nothing goes.
 */
- (void)editGroupMessage:(OCTMessageAbstract *)message inChat:(OCTChat *)chat newText:(NSString *)newText;

/**
 * KHANDAQ (13.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 3.1, MSG-03): the words of a text of ours that waits for its
 * group (groupPendingSend, no message id yet) changed where it waits, on the main queue, where the queue of the group
 * is sent from: it goes with the new words, no packet, no "edited" mark. YES when it still waited and changed; NO when
 * it had left meanwhile or is gone. KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): NO also for a caption and words
 * longer than one message of the group: a caption is never a whole. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too
 * long): NO also for words that leave the caption of our file no room in the fields of its first BEGIN, where it
 * takes them there (-ownCaptionRow:editHasNoRoomWithText:).
 */
- (BOOL)changeQueuedGroupMessage:(OCTMessageAbstract *)message toText:(NSString *)text;

/**
 * KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): "Add to contacts" on a member. A member's key is
 * theirs in this group only, so it never makes a contact: the offer asks the member over the group to exchange IDs,
 * and they accept it as a contact request. To a member who is not online in the group (29.11.2026,
 * DESIGN-contact-ids.md §3) the offer waits, for up to 30 days, and goes by itself the first time they are online
 * there: OCTGroupContactOfferResultMemberOffline.
 */
- (OCTGroupContactOfferResult)sendContactOfferToMemberWithPublicKeyHex:(nonnull NSString *)memberPublicKeyHex
                                                                inChat:(nonnull OCTChat *)chat;

/**
 * KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): whether an offer to that member of this group waits for them to be
 * back in it (nothing has gone yet).
 */
- (BOOL)hasWaitingContactOfferToMemberWithPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat;

/**
 * KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): the name of the member of this group whose key in it is
 * `memberPublicKeyHex`, found among every member this device knows of, whether in the group now or not: the members
 * toxcore lists now, the members it keeps by key (knownMembersForChat:), the authors of its messages and files and the
 * other side of its private messages (the name kept with their newest message), and our offers to them. An empty string for a member known
 * without a name; nil for you, and for a key no member of the group had.
 * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row of the history nobody confirmed
 * (-isGroupMessageAttributable:inChat:) is no message of the key it names: it makes nobody a member here, and the name
 * it came with names nobody.
 */
- (nullable NSString *)knownMemberNameForPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat;

/**
 * KHANDAQ (26.11.2026): the key (64 hex, upper case) of the contact behind a member of this group, once the two of you
 * exchanged IDs and while that contact is still one of yours; nil otherwise.
 */
- (nullable NSString *)contactPublicKeyForMemberPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat;

/**
 * KHANDAQ (26.11.2026): the whole ID (76 hex, upper case) of the contact behind a member of this group: the one the
 * contact's own screen copies (29.11.2026, DESIGN-contact-ids.md §2), else the one the exchange brought; nil otherwise.
 */
- (nullable NSString *)contactAddressForMemberPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat;

/**
 * KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): whether this member's link to one of your
 * contacts, kept before the proof, waits for that contact to confirm it, while that contact is still yours. NO for a
 * link, for a claim made since and for none. It names no contact.
 */
- (BOOL)keptLinkWaitsForMemberPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(keptLinkWaits(forMemberPublicKeyHex:in:));

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.5, rule 2): whether this member asks the Khandaq apps not to show
 * that they are online (their 0x72), kept on their row or, before it is written, in memory. It stays while they are
 * offline or an observer, and goes when they are gone.
 */
- (BOOL)groupMemberHidesOnlineWithPublicKeyHex:(nonnull NSString *)memberPublicKeyHex inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupMemberHidesOnline(withPublicKeyHex:in:));

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 2): what decides how the presence of the members of this group
 * shows, for those who ask not to be shown online and those behind whom a contact of ours stands (the exchange of IDs):
 * by the member's key (64 hex, upper case), in one read of their rows, the links and the contacts. A member not in it
 * neither asks nor has a contact behind them.
 */
- (nonnull NSDictionary<NSString *, OCTOnlineSeenMember *> *)onlineSeenOfMembersInChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(onlineSeenOfMembers(in:));

/**
 * KHANDAQ (inbox #81): every member of this group behind whom contactPublicKeyForMemberPublicKeyHex:inChat: finds a
 * contact, in one read of the links: the member's key to the contact's, both 64 hex, upper case. Empty when there is
 * none.
 */
- (nonnull NSDictionary<NSString *, NSString *> *)contactPublicKeysByMemberPublicKeyHexInChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(contactPublicKeysByMemberPublicKeyHex(in:));

/**
 * KHANDAQ (inbox #81): the members known as this contact, in one read of the links of every group: by the chat id of
 * each group (64 hex, upper case), the keys there of the members the two of you exchanged IDs as (64 hex, upper case).
 * Empty when there is none, and for a key that is not one of your contacts.
 */
- (nonnull NSDictionary<NSString *, NSArray<NSString *> *> *)memberPublicKeysByChatIdHexForContactPublicKeyHex:(nonnull NSString *)contactPublicKeyHex
    NS_SWIFT_NAME(memberPublicKeysByChatIdHex(forContactPublicKeyHex:));

/**
 * KHANDAQ (0.2.57): the folder of the files that come in the group with this chat id, files/group/<chat id in lower
 * case>, whether the group's chat is still here or not; nothing is created. Empty for an empty chat id.
 */
- (nonnull NSString *)groupFilesDirectoryForChatIdHex:(nonnull NSString *)chatIdHex;

/**
 * KHANDAQ (0.2.57): the paths of the files of groups being written now, a chunked file under way each. Nothing may
 * delete them.
 */
- (nonnull NSSet<NSString *> *)incomingGroupFilePathsInProgress;

/**
 * KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md section 1): whether the founder of this group lets a new member
 * get up to 500 messages of the last 7 days from a member online (Visible). Khandaq Community always does; a group whose
 * founder this device never heard says Hidden (rule 3).
 */
- (BOOL)isNewMemberHistoryVisibleInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(isNewMemberHistoryVisible(in:));

/// KHANDAQ (inbox #137): whether this device may choose it: the founder's, never Khandaq Community's (rules 2 and 4).
- (BOOL)canChooseNewMemberHistoryInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(canChooseNewMemberHistory(in:));

/**
 * KHANDAQ (inbox #137, rule 6): the founder chooses. The choice goes to the group (`02 66`) and is kept on this device,
 * which tells it to every member that joins from then on; NO, and nothing kept, when toxcore did not take it (the group
 * is not connected) or this device is not the founder.
 */
- (BOOL)setNewMemberHistoryVisible:(BOOL)visible inChat:(nonnull OCTChat *)chat error:(NSError *_Nullable *_Nullable)error
    NS_SWIFT_NAME(setNewMemberHistoryVisible(_:in:));

/// KHANDAQ (inbox #137, rule 31): whether `message` is a picture this device got as a preview when it joined the group.
- (BOOL)isNewMemberHistoryPreview:(nonnull OCTMessageAbstract *)message NS_SWIFT_NAME(isNewMemberHistoryPreview(_:));

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md section 1): whether this device may set, change or remove the group's photo now:
 * Done for its founder and moderators while the group is connected here (toxcore's role and connection now);
 * NotConnected while it is not, which the controls say (rule 2); NotAllowed for anyone else and for Khandaq Community
 * (rules 1 and 3). The photo itself is the chat's: OCTChat.groupPhotoData, observed through Realm.
 */
- (OCTGroupPhotoResult)groupPhotoEditCheckInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupPhotoEditCheck(in:));

/// KHANDAQ (GRP-25): groupPhotoEditCheckInChat: is Done.
- (BOOL)canEditGroupPhotoInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(canEditGroupPhoto(in:));

/**
 * KHANDAQ (GRP-25, rules 6, 7, 13, 19 and 26): sets or changes the group's photo from the square the person chose. The
 * picture is encoded anew off the main thread (upright, sRGB, over white, by the ladder 512/85 to 256/55, cleaned by
 * groupPhotoClean); the group's chat then holds it at once, a line says so in its log, and the state and the photo go
 * to the group, at most one change in 30 s (a sooner one goes when they end, the last alone). `completion` on the main
 * thread: Done, NotAllowed, NotConnected, TooSmall (a shorter side under 64 px), Unusable (no step fits 36,701 bytes,
 * or no picture) or Failed (the profile did not keep it). Main thread.
 */
- (void)setGroupPhoto:(nonnull UIImage *)image
               inChat:(nonnull OCTChat *)chat
           completion:(nullable void (^)(OCTGroupPhotoResult result))completion NS_SWIFT_NAME(setGroupPhoto(_:in:completion:));

/// KHANDAQ (GRP-25): the same from the bytes of the square (any picture the system decodes).
- (void)setGroupPhotoData:(nonnull NSData *)data
                   inChat:(nonnull OCTChat *)chat
               completion:(nullable void (^)(OCTGroupPhotoResult result))completion
    NS_SWIFT_NAME(setGroupPhoto(data:in:completion:));

/// KHANDAQ (GRP-25, rule 19): removes the group's photo: the chat shows its initials at once, a line says so in its
/// log, and the removal goes to the group as a change does. Main thread.
- (OCTGroupPhotoResult)removeGroupPhotoInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(removeGroupPhoto(in:));

/**
 * KHANDAQ (GRP-25, rule 8, docs/MEDIA-METADATA.md section 4): what the app's cleaning of metadata makes of a JPEG the
 * encoder wrote (UIKit writes an Exif of its own); nil for one it cannot clean, which no step keeps. Any thread. nil:
 * the encoder's bytes go as they are.
 */
@property (nonatomic, copy, nullable) NSData *_Nullable (^groupPhotoClean)(NSData *_Nonnull jpeg);

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): whether the group's member list is hidden from us: we are neither
 * its founder nor a moderator by toxcore's role now (a group left with its history included), and the state this device
 * holds says hidden; never in Khandaq Community. The list, its search and the @mentions then show the founder, the
 * moderators and us; every number stays. A change of the state posts kOCTGroupPeersUpdatedNotification. Main thread.
 */
- (BOOL)groupMemberListHiddenFromUsInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupMemberListHiddenFromUs(in:));

/// KHANDAQ (GRP-31, rule 25): whether the state this device holds says the list is hidden: the switch's value.
- (BOOL)groupMemberListHiddenInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupMemberListHidden(in:));

/// KHANDAQ (GRP-31, rules 1 to 3): Done while this device may hide or show the list (a founder or moderator, the group
/// connected); NotConnected while it is not, which the switch says; NotAllowed for anyone else and Khandaq Community.
- (OCTGroupHiddenListResult)groupMemberListEditCheckInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupMemberListEditCheck(in:));

/**
 * KHANDAQ (GRP-31, rules 7, 13, 15 and 26): hides or shows the list: kept here at once, a line in the log, and the state
 * to the group, at most one change in 30 s (a sooner one goes when they end, the last alone). Done for what is held
 * already, with nothing sent. Main thread.
 */
- (OCTGroupHiddenListResult)setGroupMemberListHidden:(BOOL)hidden
                                              inChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(setGroupMemberListHidden(_:in:));

/**
 * KHANDAQ (GRP-31, rule 22): whether the list hides the member of this key from us: it is hidden from us and the member
 * is neither founder nor moderator by the role last known (toxcore's, else the one kept here). Such a member's menu and
 * page offer no Add to contacts, and their key typed in New contact finds no member. A key not of 64 hex digits, the
 * empty one too, hides nobody; one of that form with no role known is an ordinary member's.
 */
- (BOOL)groupMemberListHidesMemberWithPublicKey:(nonnull NSString *)publicKeyHex
                                         inChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupMemberListHidesMember(publicKey:in:));

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 1): the role of the member of this key as the moderation reads it
 * (an OCTToxGroupRole): toxcore's while it lists them, confirmed, else the one this device kept with their key, else
 * member. Main thread.
 */
- (NSInteger)groupModerationRoleOfMemberWithPublicKey:(nonnull NSString *)publicKeyHex
                                               inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupModerationRole(ofMember:in:));

/// KHANDAQ (GRP-33, rules 7 and 8): whether toxcore lists the member of this key in the group now and reaches them.
/// Main thread.
- (BOOL)groupModerationListsMemberWithPublicKey:(nonnull NSString *)publicKeyHex
                                         inChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupModerationLists(member:in:));

/**
 * KHANDAQ (GRP-33, rules 8, 10, 23 and 43): a manager's action, its entries in their order: held here at once, what they
 * take gone from this device, and sent to the group. Done, or why nothing of it was made. The removal of a member that it
 * bans is a step of its own (groupModerationRemoveBanned:inChat:). Main thread.
 */
- (OCTGroupModerationActionResult)groupModerate:(nonnull OCTGroupModerationAction *)action
                                         inChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupModerate(_:in:));

/// KHANDAQ (GRP-33, rule 8, step 3): once the entries of an action went, and ours after them by `01 42` whether those
/// went or not, the member of each of its bans is removed while the ban is held and toxcore lists them. Main thread.
- (void)groupModerationRemoveBanned:(nonnull OCTGroupModerationAction *)action
                             inChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupModerationRemoveBanned(_:in:));

/// KHANDAQ (GRP-33, rules 39 and 40): the line kept with a group that we left once toxcore removed us or a ban of our
/// key came, kOCTGroupModerationLineRemoved or kOCTGroupModerationLineBanned, said in place of the field; nil for any
/// other group and for a chat deleted. A join of a group kept with the line of a ban is refused by objcTox itself
/// (OCTToxErrorGroupJoinBanned, OCTToxErrorGroupInviteAcceptBanned). Main thread.
- (nullable NSString *)groupModerationLineInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupModerationLine(in:));

/// KHANDAQ (GRP-33, rule 44): the bans held here for the group, the newest first (of two at the same second, the
/// smaller key first); none for a chat deleted or of no group id. Main thread.
- (nonnull NSArray<OCTGroupModerationEntry *> *)groupModerationBansInChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupModerationBans(in:));

/// KHANDAQ (GRP-33, rule 43): whether the key, of any case, is banned in the group here: the member's menu offers Unban
/// in place of Ban. Main thread.
- (BOOL)groupModerationBannedMemberWithPublicKey:(nonnull NSString *)publicKeyHex
                                          inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupModerationBanned(member:in:));

/// KHANDAQ (GRP-33, rules 51 and 52): whether the founder's word stands for the group: a moderator is offered the
/// founder's Make moderator and Make member. Main thread.
- (BOOL)groupFounderWordStandsInChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupFounderWordStands(in:));

/**
 * KHANDAQ (GRP-33, rule 52): asks the founder's contact to give the member of this key the role,
 * OCTToxGroupRoleModerator or OCTToxGroupRoleUser. The answer is told once, on the main thread and never within the
 * call: what the founder said, or that it did not answer within 10 s; it fails at once without a word that stands,
 * for a chat deleted too. Main thread.
 */
- (void)groupAskFounderToGiveRole:(OCTToxGroupRole)role
              memberWithPublicKey:(nonnull NSString *)publicKeyHex
                           inChat:(nonnull OCTChat *)chat
                           answer:(nonnull void (^)(OCTGroupFounderWordOutcome outcome))answer
    NS_SWIFT_NAME(groupAskFounder(toGive:member:in:answer:));

/**
 * KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 34 and 35): the topics the profile holds for the group of
 * `chat`, by their ids (16 small hex digits); none for a chat that is no group or whose chat id is not known yet. A read
 * of the profile on the realm manager's queue, never in one of its writes: the list of topics reads it as it opens and
 * at kOCTGroupForumTopicsChangedNotification.
 */
- (nonnull NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicsHeldInChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(forumTopicsHeld(in:));

@end
