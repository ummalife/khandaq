//
//  Use this file to import your target's public headers that you would like to expose to Swift.
//

#import <objcTox/OCTCall.h>
#import <objcTox/OCTChat.h>
#import <objcTox/OCTDefaultFileStorage.h>
#import <objcTox/OCTFriend.h>
#import <objcTox/OCTFriendRequest.h>
#import <objcTox/OCTGroupMember.h>
#import <objcTox/OCTChatBadge.h>
#import <objcTox/OCTChatBadgeRules.h>
#import <objcTox/OCTAutoDelete.h>
#import <objcTox/OCTAutoDeleteBook.h>
#import <objcTox/OCTGroupWrittenTime.h>
#import <objcTox/OCTGroupContactExchange.h>
#import <objcTox/OCTFileReoffer.h>
#import <objcTox/OCTManager.h>
#import <objcTox/OCTManagerFactory.h>
#import <objcTox/OCTManagerConfiguration.h>
#import <objcTox/OCTManagerConstants.h>
#import <objcTox/OCTWakePlan.h>
#import <objcTox/OCTWakeService.h>
#import <objcTox/OCTMessageAbstract.h>
#import <objcTox/OCTMessageCall.h>
#import <objcTox/OCTMessageFile.h>
#import <objcTox/OCTMessageText.h>
#import <objcTox/OCTSubmanagerBootstrap.h>
#import <objcTox/OCTSubmanagerCalls.h>
#import <objcTox/OCTSubmanagerCallsDelegate.h>
#import <objcTox/OCTSubmanagerChats.h>
#import <objcTox/OCTSubmanagerFiles.h>
#import <objcTox/OCTSubmanagerFilesProgressSubscriber.h>
#import <objcTox/OCTSubmanagerFriends.h>
#import <objcTox/OCTSubmanagerGroups.h>
#import <objcTox/OCTSubmanagerObjects.h>
#import <objcTox/OCTSubmanagerUser.h>
#import <objcTox/OCTTox.h>
#import <objcTox/OCTToxEncryptSave.h>
#import <objcTox/OCTToxConstants.h>
#import <objcTox/OCTView.h>
#import <objcTox/OCTPushPreview.h>
#import <objcTox/OCTPushRows.h>
#import <objcTox/OCTPushRoutes.h>
// KHANDAQ (task 18, I8): the second space's files under its key, and its store for what objcTox keeps.
#import <objcTox/OCTSpaceFiles.h>
#import <objcTox/OCTProfileDefaults.h>
// KHANDAQ (task 50): a long text between two people as objcTox writes and reads it: its chunks (182), the slices of an
// edit (186) and the keepalive (185) (LongTextVectorsTests).
#import <objcTox/OCTMessageChunks.h>
#import <objcTox/OCTEditSlices.h>
#import <objcTox/OCTFriendKeepalive.h>
// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the receiver of a group's maps and texts, which puts the parts of
// a whole together (GroupWholeReceiverTests, LongTextVectorsTests).
#import <objcTox/OCTGroupWholeReceiver.h>
// KHANDAQ (task 18, I8): a download landing in the second space, as objcTox writes it.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Files/OCTFilePathOutput.h"
// KHANDAQ (task 48): the governor of Realm's page reclaimer while a test of ProfileMemoryTests runs.
#import "T48ReclaimProbe.h"

// The order of a 1:1 chat (QA-Live 14.11): objcTox's realm manager, declared here so the tests can keep
// a chat in a Realm of their own, store a file message as sending a file does, and read the chat in the
// order the app shows it. objcTox is unchanged by these declarations.
@interface OCTRealmManager : NSObject
- (instancetype)initWithDatabaseFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey;
- (void)addObject:(OCTObject *)object;
- (void)deleteObject:(OCTObject *)object;
- (OCTChat *)getOrCreateChatWithFriend:(OCTFriend *)friend;
- (RLMResults *)objectsWithClass:(Class)class predicate:(NSPredicate *)predicate;
// MED-18 (15.12.2026): the rows of the files of a group, looked up in the profile: by their id, by their name while
// they come, and one of ours a member's sync confirms (GroupFileFromDesktopTests).
- (nullable OCTMessageAbstract *)groupMessageWithGroupMsgIdHashHex:(nonnull NSString *)groupMsgIdHashHex
                                                              chat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupMessage(withGroupMsgIdHashHex:chat:));
- (nullable OCTMessageAbstract *)groupIncompleteFileMessageForChat:(nonnull OCTChat *)chat
                                                            peerId:(uint32_t)peerId
                                                          fileName:(nonnull NSString *)fileName
    NS_SWIFT_NAME(groupIncompleteFileMessage(for:peerId:fileName:));
- (void)recordGroupSyncConfirmationForOutgoingFileWithHashHex:(nonnull NSString *)msgIdHashHex
                                               ackerPubkeyHex:(nonnull NSString *)ackerPubkeyHex
                                                       inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(recordGroupSyncConfirmationForOutgoingFile(withHashHex:ackerPubkeyHex:in:));
- (OCTMessageAbstract *)addMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                        fileType:(OCTMessageFileType)fileType
                                        fileSize:(OCTToxFileSize)fileSize
                                        fileName:(NSString *)fileName
                                        filePath:(NSString *)filePath
                                         fileUTI:(NSString *)fileUTI
                                            chat:(OCTChat *)chat
                                          sender:(OCTFriend *)sender;
// QA live F11 (deferred leave): the profile's key-value rows, which keep the chat ids of the pending leaves.
- (NSString *)ngcValueForKey:(NSString *)key;
- (BOOL)setNgcValue:(NSString *)value forKey:(NSString *)key;
// 05.12.2026 (#713): the removal the store of the history for new members makes there (the prefix read is below).
- (void)removeNgcValueForKey:(NSString *)key;
// Who can join a group (new groups public by default): the Realm the dossier watches, written as the privacy
// callback of toxcore writes it.
@property (strong, nonatomic, readonly) RLMRealm *realm;
// The group settings and the dossier while objcTox stores what toxcore holds of a group: its writes, made
// through the queue of the realm manager.
- (void)updateGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState forChat:(OCTChat *)chat;
- (void)updateGroupVoiceState:(OCTToxGroupVoiceState)voiceState forChat:(OCTChat *)chat;
// KHANDAQ (notification parity, 2026-11-20): the rows the history sync stores, the unread count and the badges read
// as they are stored, the author's key included.
- (OCTMessageAbstract *)addGroupSyncedMessageWithText:(NSString *)text
                                                 type:(OCTToxMessageType)type
                                                 chat:(OCTChat *)chat
                                               peerId:(uint32_t)peerId
                                             peerName:(NSString *)peerName
                                      senderPubkeyHex:(NSString *)senderPubkeyHex
                                            messageId:(OCTToxMessageId)messageId
                                         dateInterval:(NSTimeInterval)dateInterval;
- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(NSString *)peerName
                                          senderPubkeyHex:(NSString *)senderPubkeyHex
                                                  fileUTI:(NSString *)fileUTI
                                       groupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval;
// Tester 21.11 (8256/8257/8261): the chat of a group made on a Tox of the test's own, and the plain removal of rows
// that the app used for the group messages deleted on this device.
- (OCTChat *)getOrCreateGroupChatWithGroupNumber:(uint32_t)groupNumber
                                       chatIdHex:(NSString *)chatIdHex
                                       groupName:(NSString *)groupName
                                    privacyState:(OCTToxGroupPrivacyState)privacyState;
- (void)removeMessages:(NSArray<OCTMessageAbstract *> *)messages;
// KHANDAQ (inbox #10, 27.11): what a chat keeps of the messages removed from it, for the replies that quote them, and
// the removal of a whole conversation, which takes it with the replies.
- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat;
// KHANDAQ (task 19 B): the marks of the chat list (OCTChatBadge), written and taken as objcTox does.
- (void)setChatBadgeReactionOnMessage:(OCTMessageAbstract *)message actor:(NSString *)actor emoji:(NSString *)emoji
    NS_SWIFT_NAME(setChatBadgeReaction(on:actor:emoji:));
- (void)addChatBadgeMentionOnMessage:(OCTMessageAbstract *)message author:(NSString *)author
    NS_SWIFT_NAME(addChatBadgeMention(on:author:));
- (NSArray<NSString *> *)deletedReplyTargetsInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
    NS_SWIFT_NAME(deletedReplyTargets(inChatWithUniqueIdentifier:));
// Beta 8253 (an edited note of Saved Messages): the Saved chat and a note in it as the app keeps them, and a text
// to a friend as objcTox stores one it sent.
- (OCTChat *)getOrCreateSavedMessagesChat;
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text toChat:(OCTChat *)chat;
// 16.12.2026: a note kept under a msgV3 id, the caption of an album kept in Saved Messages.
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text
                               msgv3HashHex:(nullable NSString *)msgv3HashHex
                                     toChat:(OCTChat *)chat;
// Task 30: a file of a group as objcTox stores one, ours (peer 0) or a member's.
- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(nullable NSString *)fileUTI
                                 groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress;
// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 33 and 42): as above, a member's file with the key of its author
// in the write that places it, as OCTSubmanagerGroupsImpl adds one; nil or empty: none.
- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(nullable NSString *)fileUTI
                                 groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress
                                       dateInterval:(NSTimeInterval)dateInterval
                                    senderPubkeyHex:(nullable NSString *)senderPubkeyHex;
// Task 30 (docs/VIDEO-MESSAGES.md section 4): a file of Saved Messages, and one kept under an id (a circle's tag).
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                               toChat:(OCTChat *)chat;
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                          fileIdHex:(nullable NSString *)fileIdHex
                                               toChat:(OCTChat *)chat;
- (OCTMessageAbstract *)addMessageWithText:(NSString *)text
                                      type:(OCTToxMessageType)type
                                      chat:(OCTChat *)chat
                                    sender:(OCTFriend *)sender
                                 messageId:(OCTToxMessageId)messageId
                              msgv3HashHex:(NSString *)msgv3HashHex
                                  sentPush:(BOOL)sentPush
                                    tssent:(UInt32)tssent
                                    tsrcvd:(UInt32)tsrcvd;
// 16.12.2026 (docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): where a person's text stands, live or late, among texts of ours
// sent at a moment of the test's (OwnCaptionOrderTests).
+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow
    NS_SWIFT_NAME(sortTimestamp(ofTextWrittenInSecond:arrivedAt:afterALiveRow:));
// MSG-47 (27.12.2026, version 11 of docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): the same rule with how long the link to the
// person had stood and where the message the text quotes stands (PersonTextPlaceTests). A core before it has none: the
// tests ask the class first.
+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow
                                         linkStoodMs:(int64_t)linkStoodMs
                                         quotedPlace:(nullable NSTimeInterval (^)(void))quotedPlace
    NS_SWIFT_NAME(sortTimestamp(ofTextWrittenInSecond:arrivedAt:afterALiveRow:linkStoodMs:quotedPlace:));
- (OCTMessageAbstract *)addMessageWithText:(NSString *)text
                                      type:(OCTToxMessageType)type
                                      chat:(OCTChat *)chat
                                    sender:(OCTFriend *)sender
                                 messageId:(OCTToxMessageId)messageId
                              msgv3HashHex:(NSString *)msgv3HashHex
                                  sentPush:(BOOL)sentPush
                                    tssent:(UInt32)tssent
                                    tsrcvd:(UInt32)tsrcvd
                          sentDateInterval:(NSTimeInterval)sentDateInterval;
// 26.11.2026 (DESIGN-group-contacts-private-mentions.md): the two queries the group history sync serves from, which
// must never hand out a private message.
- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat;
- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                         packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock;
// 23.12.2026 (PredicateTimeBoundsTests): the bounds of time of objcTox's queries, at moments the test picks: the 130
// minutes the history serves, the windows in which a group's text is a copy of one here, the day of a group's file.
- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat now:(NSTimeInterval)now
    NS_SWIFT_NAME(groupMessagesForHistorySync(in:now:));
- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                                         now:(NSTimeInterval)now
                                           packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock
    NS_SWIFT_NAME(groupHistorySyncPackets(forGroupNumber:now:packetFromMessage:));
- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds
    NS_SWIFT_NAME(groupTextMessageExists(in:text:nearDateInterval:windowSeconds:));
- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                          senderName:(NSString *)senderName
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds
    NS_SWIFT_NAME(groupTextMessageExists(in:text:senderName:nearDateInterval:windowSeconds:));
- (BOOL)groupReadyFileDuplicateExistsInChat:(OCTChat *)chat
                                   fileName:(NSString *)fileName
                                   fileSize:(uint64_t)fileSize
                                        now:(NSTimeInterval)now
    NS_SWIFT_NAME(groupReadyFileDuplicateExists(in:fileName:fileSize:now:));
// 29.11.2026 (DESIGN-contact-ids.md §3): a private message of a group as objcTox stores one, ours or theirs.
- (OCTMessageAbstract *)addGroupPrivateMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat
                                                peerId:(uint32_t)peerId
                                              peerName:(NSString *)peerName
                                         counterpartyId:(uint32_t)counterpartyId
                                    counterpartyPubkey:(NSString *)counterpartyPubkey
                                             messageId:(OCTToxMessageId)messageId
                                              isOutgoing:(BOOL)isOutgoing;
// 29.11.2026: a member's receipt (0x04) for a text of ours to the group, counted on its row.
- (void)recordGroupSyncConfirmationForOutgoingTextMessageId:(uint32_t)messageId
                                           ackerPubkeyHex:(NSString *)ackerPubkeyHex
                                                   inChat:(OCTChat *)chat;
// Inbox #74: a text of ours to the group as objcTox stores one toxcore took (peer 0), and the members kept by key
// (inbox #50) as a build before this one kept them.
- (OCTMessageAbstract *)addGroupMessageWithText:(NSString *)text
                                           type:(OCTToxMessageType)type
                                           chat:(OCTChat *)chat
                                         peerId:(uint32_t)peerId
                                       peerName:(NSString *)peerName
                                      messageId:(OCTToxMessageId)messageId;
- (void)rememberGroupMembers:(NSArray<NSDictionary *> *)members forChat:(OCTChat *)chat at:(NSTimeInterval)dateInterval;
- (void)forgetGroupMemberWithPublicKeyHex:(NSString *)publicKeyHex forChat:(OCTChat *)chat;
// Task 48 (AirListTransitTests): a text of ours to the group waiting to be sent, and its send, as objcTox writes them.
- (OCTMessageAbstract *)addGroupPendingMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat;
- (void)markGroupPendingMessageSent:(OCTMessageAbstract *)message messageId:(uint32_t)messageId;
// System rows (30.11.2026): a local line of the group, with what it is made of (OCTMessageText.groupSystemPayload).
- (nullable OCTMessageAbstract *)addGroupSystemMessageWithText:(nonnull NSString *)text
                                                       payload:(nullable NSString *)payload
                                                        inChat:(nonnull OCTChat *)chat;
@end

// 04.12.2026 (inbox #137, docs/DESIGN-history-new-members.md): the history for new members as objcTox has it: its rules
// and packets, what the profile keeps of it and the server, from their own headers (Foundation only); and the window of a
// new member's session the history sync asks, declared here as the sync below is.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNewMemberHistory.h"
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNewMemberHistoryStore.h"
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNewMemberHistoryServer.h"
// 23.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records of the files of a serve, which the
// server above and the 130 minutes send, from their own header (Foundation only), which GroupFileRecordServeTests runs.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupFileRecordServer.h"

@protocol OCTNgcGroupHistSyncSessionWindow <NSObject>
- (OCTNewMemberHistoryAccept)sessionWindowAcceptInGroupNumber:(uint32_t)groupNumber
                                                       peerId:(uint32_t)peerId
                                                    timestamp:(uint64_t)timestamp
    NS_SWIFT_NAME(sessionWindowAccept(inGroupNumber:peerId:timestamp:));
- (BOOL)sessionWindowFitsInGroupNumber:(uint32_t)groupNumber bytes:(uint64_t)bytes
    NS_SWIFT_NAME(sessionWindowFits(inGroupNumber:bytes:));
- (void)sessionWindowStored:(nonnull OCTMessageAbstract *)message
                     inChat:(nonnull OCTChat *)chat
                groupNumber:(uint32_t)groupNumber
                     peerId:(uint32_t)peerId
                  timestamp:(uint64_t)timestamp
                      bytes:(uint64_t)bytes
    NS_SWIFT_NAME(sessionWindowStored(_:in:groupNumber:peerId:timestamp:bytes:));
// 23.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): whether the open session takes one more
// record of a file from that member, at most 64 a session; taken when a window does not say.
@optional
- (BOOL)sessionWindowTakesRecordInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId
    NS_SWIFT_NAME(sessionWindowTakesRecord(inGroupNumber:peerId:));
@end

// 26.12.2026 (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): a packet of a serve of the history with the row
// the moderation asks of right before it goes.
@interface OCTNgcHistoryServePacket : NSObject
@property (nonatomic, copy, readonly, nonnull) NSData *packet;
@property (nonatomic, copy, readonly, nullable) NSString *author;
@property (nonatomic, copy, readonly, nullable) NSString *what;
@property (nonatomic, copy, readonly, nullable) NSData *anchor;
@property (nonatomic, assign, readonly) int64_t timeMs;
@end

// 26.11.2026 (DESIGN-group-contacts-private-mentions.md): the builder of the group history sync's packets, which
// refuses a private message as the queries above do. objcTox is unchanged by these declarations.
@interface OCTNgcGroupHistSync : NSObject
- (instancetype)initWithSendPrivatePacketBlock:(BOOL (^)(uint32_t groupNumber, uint32_t peerId, NSData *packet, NSError **error))sendPrivatePacketBlock
                            peerPublicKeyBlock:(NSString *(^)(uint32_t groupNumber, uint32_t peerId))peerPublicKeyBlock
                        peerNameForPeerIdBlock:(NSString *(^)(uint32_t groupNumber, uint32_t peerId))peerNameForPeerIdBlock
                          defaultPeerNameBlock:(NSString *(^)(void))defaultPeerNameBlock
                            selfPublicKeyBlock:(NSString *(^)(uint32_t groupNumber))selfPublicKeyBlock
                       peerIdForPublicKeyBlock:(uint32_t (^)(uint32_t groupNumber, NSString *publicKeyHex))peerIdForPublicKeyBlock
                            isPublicGroupBlock:(BOOL (^)(uint32_t groupNumber))isPublicGroupBlock
                               selfPeerIdBlock:(uint32_t (^)(uint32_t groupNumber))selfPeerIdBlock
                                  peerIdsBlock:(NSArray<NSNumber *> *(^)(uint32_t groupNumber))peerIdsBlock
                             chatForGroupBlock:(OCTChat *(^)(uint32_t groupNumber, BOOL createIfNeeded))chatForGroupBlock
                           messagesToSyncBlock:(NSArray<OCTMessageAbstract *> *(^)(OCTChat *chat))messagesToSyncBlock
                            messageExistsBlock:(BOOL (^)(OCTChat *chat, uint32_t messageId, uint32_t peerId, NSString *senderPubkeyHex, NSString *peerName, NSString *text, NSTimeInterval dateInterval))messageExistsBlock
                               fileExistsBlock:(BOOL (^)(OCTChat *chat, NSString *msgIdHashHex))fileExistsBlock
                      insertSyncedMessageBlock:(OCTMessageAbstract *(^)(OCTChat *chat, NSString *text, OCTToxMessageType type, uint32_t peerId, NSString *peerName, NSString *senderPubkeyHex, uint32_t messageId, NSTimeInterval dateInterval, NSString *relayerPubkeyHex))insertSyncedMessageBlock
                         insertSyncedFileBlock:(OCTMessageAbstract *(^)(OCTChat *chat, NSString *fileName, NSString *filePath, uint64_t fileSize, NSString *fileUTI, uint32_t peerId, NSString *peerName, NSString *senderPubkeyHex, NSString *msgIdHashHex, NSTimeInterval dateInterval, NSString *relayerPubkeyHex))insertSyncedFileBlock
                   incomingFilesDirectoryBlock:(NSString *(^)(uint32_t groupNumber))incomingFilesDirectoryBlock
                                  fileUTIBlock:(NSString *(^)(NSString *fileName))fileUTIBlock
                            isBlockedPeerBlock:(BOOL (^)(uint32_t groupNumber, uint32_t peerId))isBlockedPeerBlock
                          deliveryReceiptBlock:(void (^)(OCTChat *chat, uint32_t messageId, uint32_t peerId))deliveryReceiptBlock
                     fileSyncConfirmationBlock:(void (^)(OCTChat *chat, NSString *msgIdHashHex, uint32_t syncerPeerId))fileSyncConfirmationBlock;
- (NSData *)buildSyncPacketForMessage:(OCTMessageAbstract *)message groupNumber:(uint32_t)groupNumber
    NS_SWIFT_NAME(syncPacket(for:groupNumber:));
// Tester 21.11 (8256/8261): the history sync of a group, handed a member's packet as toxcore hands it over.
- (void)handleIncomingPrivatePacketWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId data:(NSData *)data;
// 29.11.2026 (inbox #65): the blocks the sync was made with (OCTNgcGroupHistSync.m), so a test can put the author of a
// relayed text among the members and see the receipts that leave for the text.
@property (nonatomic, copy, nullable) BOOL (^sendPrivatePacketBlock)(uint32_t groupNumber, uint32_t peerId, NSData *_Nonnull packet, NSError *_Nullable *_Nullable error);
@property (nonatomic, copy, nullable) uint32_t (^peerIdForPublicKeyBlock)(uint32_t groupNumber, NSString *_Nullable publicKeyHex);
@property (nonatomic, copy, nullable) BOOL (^isBlockedPeerBlock)(uint32_t groupNumber, uint32_t peerId);
@property (nonatomic, copy, nullable) void (^deliveryReceiptBlock)(OCTChat *_Nullable chat, uint32_t messageId, uint32_t peerId);
// 04.12.2026 (inbox #137): the window of a new member's open session, kept weakly.
@property (nonatomic, weak, nullable) id<OCTNgcGroupHistSyncSessionWindow> sessionWindow;
// 05.12.2026 (task 19A, PWR-02): a member's join as the groups submanager hands it on, and the list of history the sync
// builds for each member it serves.
- (void)handlePeerJoinedWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId;
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *_Nonnull (^historySyncPacketsForGroupBlock)
    (uint32_t groupNumber, uint32_t peerId);
// 23.12.2026 (docs/NETWORK.md C6 rule 36): the long part of a serve to a member that asked with the long request, and
// (GRP-28) the 130 minutes before it when `recent`, the records of the files of both under one cap.
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *_Nonnull
    (^historyLongPartPacketsForGroupBlock)(uint32_t groupNumber, BOOL recent, NSString *_Nonnull askerPubHex,
                                           uint64_t since, NSTimeInterval now);
// 05.12.2026 (inbox #137): a file of a serve put together by the new member's side (a preview, 02 62, or a voice note,
// 02 63 and 02 64), stored as its storeFileBlock stores it.
- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData;
// 23.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the same; a preview gives the row the record
// of its file made its picture, and returns that row.
- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData
                                                           preview:(BOOL)preview;
@end

// 24.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): a row of the history that keeps its
// author's signature, as the app tells the receiver of the group files of it (GroupFileSourcesTests).
@class OCTGroupFileSources;
@interface OCTNgcSourcedFile : NSObject
@property (nonatomic, copy, nonnull) NSString *authorKeyHex;
@property (nonatomic, copy, nonnull) NSData *signedSha256;
@property (nonatomic, assign) BOOL beginAsSigned;
@end

// 29.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): what rule 7
// says of a send of a file of ours in chunks (GroupFileOwnSendRuleTests).
@protocol OCTNgcOwnSendRule <NSObject>
- (BOOL)decidesInPrivateGroup:(BOOL)privateGroup NS_SWIFT_NAME(decides(privateGroup:));
- (BOOL)admitsMemberKey:(nullable NSString *)memberKey NS_SWIFT_NAME(admits(memberKey:));
@end

// 29.11.2026 (owner: the files sent from the desktop did not reach the phones of a group): the receiver of the group
// files, handed the packets a desktop sends as toxcore hands them over. objcTox is unchanged by these declarations.
@interface OCTNgcGroupFileTransfer : NSObject
@property (atomic, copy, nullable) BOOL (^sendPrivatePacketBlock)(uint32_t groupNumber, uint32_t peerId, NSData *_Nonnull packet, NSError *_Nullable *_Nullable error);
// 24.12.2026 (GRP-28, rules 6 and 7): where the bytes of a row of the history come from, the row of a BEGIN, the peer of a
// member, the fetch of such a row; and another member's file served to the member that asked it alone
// (GroupFileSourcesTests, GroupFileHolderTests).
@property (nonatomic, strong, readonly, nonnull) OCTGroupFileSources *sources;
@property (atomic, copy, nullable) OCTNgcSourcedFile *_Nullable (^sourcedFileBlock)
    (uint32_t groupNumber, NSString *_Nonnull msgIdHex, NSString *_Nonnull fromKeyHex, NSData *_Nonnull begin);
@property (atomic, copy, nullable) uint32_t (^peerIdForPublicKeyBlock)(uint32_t groupNumber,
                                                                       NSString *_Nonnull publicKeyHex);
// 24.12.2026 (GRP-28 rule 6, MED-16): whether toxcore has confirmed a peer: a source is in the group only then
// (GroupFileSourcesTests).
@property (atomic, copy, nullable) BOOL (^peerConfirmedBlock)(uint32_t groupNumber, uint32_t peerId);
- (void)fetchSourcedFileWithGroupNumber:(uint32_t)groupNumber
                     authorPublicKeyHex:(nonnull NSString *)authorPublicKeyHex
                               fileName:(nonnull NSString *)fileName
                               fileSize:(uint64_t)fileSize
                               msgIdHex:(nonnull NSString *)msgIdHex
                           signedSha256:(nonnull NSData *)signedSha256;
- (void)serveTheirFileAtPath:(nonnull NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
                    msgIdHex:(nonnull NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                  signedName:(nonnull NSData *)signedName
                     created:(uint32_t)created
                        tail:(nonnull NSData *)tail
                      chunks:(nullable NSIndexSet *)chunks;
- (BOOL)servesTheirFileWithMsgIdHex:(nonnull NSString *)msgIdHex
                        groupNumber:(uint32_t)groupNumber
                           toPeerId:(uint32_t)peerId;
+ (NSUInteger)chunksOfFileSize:(uint64_t)fileSize;
// KHANDAQ (inbox #106, task 14): the downloads rule at a BEGIN, the row that waits for a tap, the fetch and the stop.
@property (atomic, copy, nullable) BOOL (^incomingTakesFileBlock)(uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull fileName, uint64_t fileSize, NSString *_Nonnull msgIdHex);
@property (atomic, copy, nullable) void (^incomingWaitsTapBlock)(uint32_t groupNumber, uint32_t peerId, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull fileName, NSString *_Nonnull filePath, uint64_t fileSize, NSString *_Nonnull msgIdHex, NSTimeInterval offeredAt, NSTimeInterval sentAt);
- (void)fetchIncomingFileWithGroupNumber:(uint32_t)groupNumber senderPublicKeyHex:(nonnull NSString *)senderPublicKeyHex fileName:(nonnull NSString *)fileName fileSize:(uint64_t)fileSize msgIdHex:(nonnull NSString *)msgIdHex;
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(nonnull NSString *)msgIdHex;
// KHANDAQ (task 14, part 2): a file that came in part and is given up, or is not the file its BEGIN named; and the
// notice for old members a BEGIN of v2 names.
@property (atomic, copy, nullable) void (^incomingDroppedBlock)(uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull msgIdHex);
// KHANDAQ (task 14, part 2): a file a tap asked for given up with nothing of it here.
@property (atomic, copy, nullable) void (^incomingNotSentAgainBlock)(uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull msgIdHex);
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file whose sender left the group waits for them: the wait
// and its end, one given up for want of room, the clock of the waits and the free bytes (GroupFileSenderAwayTests).
@property (atomic, copy, nullable) void (^incomingSenderAwayBlock)(uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull msgIdHex, BOOL away);
@property (atomic, copy, nullable) void (^incomingNoRoomBlock)(uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull msgIdHex, NSString *_Nonnull fileName, uint64_t missingBytes);
@property (atomic, copy, nonnull) uint64_t (^awayNowMsBlock)(void);
@property (atomic, copy, nonnull) int64_t (^freeBytesBlock)(NSString *_Nonnull path);
@property (atomic, copy, nullable) void (^noticeNamedBlock)(uint32_t groupNumber, NSString *_Nonnull senderPublicKeyHex, NSData *_Nonnull noticeHash);
// KHANDAQ (PWR-01 step 4b): a packet of a file came and is handled: it holds toxcore's pace.
@property (atomic, copy, nullable) void (^fileDataCameBlock)(uint32_t groupNumber);
// KHANDAQ (task 14, part 2): the time between two rounds of the NACK timer of a file that comes, 2.5 s in the app.
@property (atomic, assign) uint64_t nackIntervalMs;
// KHANDAQ (task 14, part 2): the sender of a file of ours over 200 MiB, as v2 behind its switch, with its notice for old
// members; the clock of the pace and its wait, which a test gives so the pace never waits; a file of ours looked up
// after a restart; and the send itself.
@property (atomic, assign) BOOL v2SendOn;
@property (atomic, copy, nullable) NSString *_Nullable (^largeFileNoticeTextBlock)(NSString *_Nonnull fileName, uint64_t fileSize);
@property (atomic, copy, nullable) BOOL (^largeFileNoticeWentBlock)(NSString *_Nonnull msgIdHex);
@property (atomic, copy, nullable) BOOL (^largeFileNoticeSendBlock)(uint32_t groupNumber, NSString *_Nonnull text);
@property (atomic, copy, nullable) void (^largeFileNoticeSentBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex, NSData *_Nonnull noticeHash);
@property (atomic, copy, nullable) void (^offerSentBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex, NSString *_Nonnull fileName);
@property (atomic, copy, nullable) void (^sentFileLookupBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex, void (^_Nonnull reply)(NSString *_Nullable filePath));
// KHANDAQ (GRP-24): when the file of ours went, which its BEGIN given back after a restart says again.
@property (atomic, copy, nullable) NSTimeInterval (^sentFileTimeBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex);
@property (atomic, copy, nonnull) uint64_t (^nowMsBlock)(void);
@property (atomic, copy, nonnull) void (^sleepMsBlock)(uint64_t ms);
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether a packet to the group reaches a member now; a file of ours
// whose group has none for 5 s waits for one (GroupFileSendWaitsForMemberTests).
@property (atomic, copy, nullable) BOOL (^memberToSendToBlock)(uint32_t groupNumber);
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place the send of a file of ours keeps for a restart of the app,
// once every 32 chunks, and the place an earlier run kept, which a send of a file this run has not sent goes on after;
// the key the app keeps such a place under, and the chunk a kept value says (GroupFileSendAfterRestartTests).
@property (atomic, copy, nullable) void (^keepOwnSendPlaceBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex,
                                                                  NSUInteger lastChunk);
@property (atomic, copy, nullable) NSInteger (^keptOwnSendPlaceBlock)(uint32_t groupNumber,
                                                                      NSString *_Nonnull msgIdHex);
+ (nullable NSString *)ownSendPlaceKeyForGroupChatIdHex:(nullable NSString *)chatIdHex
                                               msgIdHex:(nullable NSString *)msgIdHex
    NS_SWIFT_NAME(ownSendPlaceKey(groupChatIdHex:msgIdHex:));
+ (nonnull NSString *)ownSendPlaceKeyPrefix NS_SWIFT_NAME(ownSendPlaceKeyPrefix());
+ (NSInteger)ownSendPlaceChunkOfValue:(nullable NSString *)value NS_SWIFT_NAME(ownSendPlaceChunk(value:));
- (void)sendFileAtPath:(nonnull NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(nonnull NSString *)msgIdHex
               offered:(nullable void (^)(void))offeredBlock
              progress:(nullable void (^)(float progress))progressBlock
            completion:(nonnull void (^)(BOOL success, NSError *_Nullable error))completion;
// KHANDAQ (GRP-24): its packets say `sentAt`, the time of its row.
- (void)sendFileAtPath:(nonnull NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(nonnull NSString *)msgIdHex
                sentAt:(NSTimeInterval)sentAt
               offered:(nullable void (^)(void))offeredBlock
              progress:(nullable void (^)(float progress))progressBlock
            completion:(nonnull void (^)(BOOL success, NSError *_Nullable error))completion;
- (void)cancelSendForMsgIdHex:(nonnull NSString *)msgIdHex;
- (nonnull instancetype)initWithSendPacketBlock:(nonnull BOOL (^)(uint32_t groupNumber, NSData *_Nonnull packet, NSError *_Nullable *_Nullable error))sendPacketBlock
                         incomingFilesDirectory:(nonnull NSString *_Nonnull (^)(uint32_t groupNumber))incomingFilesDirectoryBlock
                             incomingBeginBlock:(nullable void (^)(uint32_t groupNumber, uint32_t peerId, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull fileName, NSString *_Nonnull filePath, uint64_t fileSize, NSString *_Nonnull msgIdHex, NSTimeInterval offeredAt, NSTimeInterval sentAt))incomingBeginBlock
                          incomingCompleteBlock:(nonnull void (^)(uint32_t groupNumber, uint32_t peerId, NSString *_Nullable senderPublicKeyHex, NSString *_Nonnull fileName, NSString *_Nonnull filePath, uint64_t fileSize, NSString *_Nonnull msgIdHex, NSTimeInterval offeredAt, NSTimeInterval sentAt))incomingCompleteBlock
                          transferProgressBlock:(nullable void (^)(uint32_t groupNumber, NSString *_Nonnull msgIdHex, float progress))transferProgressBlock;
- (void)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                           peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                       data:(nonnull NSData *)data;
// 28.12.2026 (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member that stops a group file says so to the members
// that send it (STOP): the members a file of ours goes to, a file stopped or deleted here, the stop that tells, a STOP
// that came to us alone and a member that asks for a file again (GroupFileStopToldTests).
@property (atomic, copy, nullable) NSSet<NSString *> *_Nullable (^memberKeysToSendToBlock)(uint32_t groupNumber);
@property (atomic, copy, nullable) BOOL (^incomingStoppedHereBlock)(uint32_t groupNumber,
                                                                    NSString *_Nonnull senderPublicKeyHex,
                                                                    NSString *_Nonnull msgIdHex);
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber
                               msgIdHex:(nonnull NSString *)msgIdHex
                          tellingAuthor:(nullable NSString *)authorPublicKeyHex
                               fileSize:(uint64_t)fileSize;
- (void)handleIncomingStopWithGroupNumber:(uint32_t)groupNumber
                                   peerId:(uint32_t)peerId
                         peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                     data:(nonnull NSData *)data;
- (void)memberAsksAgainForFileWithGroupNumber:(uint32_t)groupNumber
                                     msgIdHex:(nonnull NSString *)msgIdHex
                             peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex;
// 29.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): rule 7 for
// a send of a file of ours in chunks, the privacy of its group, the members online and its offer that went to members
// alone; and the 02 52 of a file of ours and its BEGIN that went to a member alone (GroupFileOwnSendRuleTests).
@property (atomic, copy, nullable) id<OCTNgcOwnSendRule> _Nullable (^ownSendRuleBlock)(uint32_t groupNumber,
                                                                                       NSString *_Nonnull msgIdHex);
@property (atomic, copy, nullable) BOOL (^groupReadsPrivateBlock)(uint32_t groupNumber);
@property (atomic, copy, nullable) NSDictionary<NSNumber *, NSString *> *_Nullable (^membersOnlineBlock)
    (uint32_t groupNumber);
@property (atomic, copy, nullable) void (^offerSentAloneBlock)(uint32_t groupNumber, NSString *_Nonnull msgIdHex,
                                                                NSString *_Nonnull fileName);
@property (atomic, copy, nullable) void (^privateOfferSentBlock)(uint32_t groupNumber, uint32_t peerId,
                                                                  NSString *_Nonnull msgIdHex);
@property (atomic, copy, nullable) NSData *_Nullable (^ownFileSignatureBlock)
    (uint32_t groupNumber, NSString *_Nonnull msgIdHex, NSString *_Nonnull filePath, NSData *_Nonnull offer,
     BOOL (^_Nonnull stop)(void));
@end

// 28.12.2026 (MED-16, docs/LARGE-FILES.md sections 3 and 5): what a sender keeps of the STOPs of its members, and how
// often a BEGIN of a file stopped here is answered (OCTNgcFileStops.h, Foundation only), which NgcFileStopsTests runs
// and GroupFileFromDesktopTests reads. objcTox is unchanged by this import.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcFileStops.h"

// 29.11.2026 (inbox #65): what the device believes about the signing key of a member of a group, as the directory of
// keys stores it (OCTNgcHskDirectory.h), so a test can make the author of a relayed text one whose key is fresh.
// objcTox is unchanged by these declarations.
@interface OCTNgcHskRecord : NSObject
- (instancetype)initWithHskPub:(NSData *)hskPub firstSeenMs:(uint64_t)firstSeenMs lastSeenMs:(uint64_t)lastSeenMs;
@end

@interface OCTNgcHskDirectory : NSObject
+ (NSString *)rowKeyWithGroupId:(NSString *)groupId peerGroupPubHex:(NSString *)peerGroupPubHex
    NS_SWIFT_NAME(rowKey(groupId:peerGroupPubHex:));
+ (NSString *)encodeRecord:(OCTNgcHskRecord *)record NS_SWIFT_NAME(encodeRecord(_:));
// 30.11.2026 (K-01, inbox #72): how long a key goes unseen before the history takes it for stale
// (OCTNgcHistoryDowngradePolicy.h), so a test can make the author of a relayed text one whose key went stale.
+ (uint64_t)replaceGraceMs;
@end

// 29.11.2026 (inbox #65): the device of a member, which mints their signing key for a group (OCTNgcHskStore.h) and
// signs their own history rows with it (OCTNgcSignedHistory.h), so a test can be the author whose signed copy proves
// the row another member relayed. objcTox is unchanged by these declarations.
@interface OCTNgcHskStore : NSObject
+ (BOOL)ensureKeypairForGroup:(nullable NSString *)groupId
                currentToxPub:(nullable NSString *)currentToxPubHex
                     getBlock:(NSString *_Nullable (^_Nonnull)(NSString *_Nonnull key))getBlock
                     setBlock:(BOOL (^_Nonnull)(NSString *_Nonnull key, NSString *_Nonnull value))setBlock
                       outPub:(NSData *_Nullable *_Nonnull)outPub
                       outSec:(NSData *_Nullable *_Nonnull)outSec
    NS_SWIFT_NAME(ensureKeypair(groupId:ownerToxPub:get:set:pub:sec:));
@end

@interface OCTNgcSignedHistory : NSObject
- (nonnull instancetype)initWithSendPrivateBlock:(BOOL (^_Nonnull)(uint32_t groupNumber, uint32_t peerId, NSData *_Nonnull packet))sendPrivateBlock
                                    groupIdBlock:(NSString *_Nullable (^_Nonnull)(uint32_t groupNumber))groupIdBlock
                               selfGroupPubBlock:(NSString *_Nullable (^_Nonnull)(uint32_t groupNumber))selfGroupPubBlock
                                 selfToxPubBlock:(NSString *_Nullable (^_Nonnull)(void))selfToxPubBlock
                                   getValueBlock:(NSString *_Nullable (^_Nonnull)(NSString *_Nonnull key))getValueBlock
                                   setValueBlock:(BOOL (^_Nonnull)(NSString *_Nonnull key, NSString *_Nonnull value))setValueBlock
    NS_SWIFT_NAME(init(sendPrivate:groupId:selfGroupPub:selfToxPub:getValue:setValue:));
- (BOOL)prepareKeyForGroupNumber:(uint32_t)groupNumber NS_SWIFT_NAME(prepareKey(groupNumber:));
- (nullable NSData *)buildSignedTextForGroupNumber:(uint32_t)groupNumber
                                      authorPubHex:(nullable NSString *)authorPubHex
                                         messageId:(uint32_t)messageId
                                         timestamp:(uint64_t)timestampSeconds
                                          peerName:(nullable NSString *)peerName
                                              text:(nullable NSString *)text
    NS_SWIFT_NAME(signedText(groupNumber:authorPubHex:messageId:timestamp:peerName:text:));
@end

// 26.11.2026 (DESIGN-group-contacts-private-mentions.md): the offers of the member-to-contact exchange, which the
// accept over the group and the contact request with the offer's nonce each take, only one of them. objcTox is
// unchanged by these declarations.
@interface OCTGroupContactPendingOffer : NSObject
@property (nonatomic, copy, readonly) NSString *memberPublicKeyHex;
@property (nonatomic, copy, readonly) NSString *nonceHex;
// 29.11.2026 (DESIGN-contact-ids.md §3): an offer to a member who is not online in the group waits for them.
@property (nonatomic, copy, readonly) NSString *memberName;
@property (nonatomic, assign, readonly) NSTimeInterval sentAt;
@property (nonatomic, assign, readonly) BOOL waiting;
- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt;
- (instancetype)initWithGroupChatIdHex:(NSString *)groupChatIdHex
                    memberPublicKeyHex:(NSString *)memberPublicKeyHex
                            memberName:(NSString *)memberName
                              nonceHex:(NSString *)nonceHex
                                sentAt:(NSTimeInterval)sentAt
                               waiting:(BOOL)waiting;
@end

@interface OCTGroupContactLink : NSObject
- (instancetype)initWithContactPublicKeyHex:(NSString *)contactPublicKeyHex contactAddressHex:(NSString *)contactAddressHex;
@end

@interface OCTGroupContactStore : NSObject
- (instancetype)initWithRealmManager:(OCTRealmManager *)realmManager;
- (void)savePendingOffer:(OCTGroupContactPendingOffer *)offer;
- (OCTGroupContactPendingOffer *)takePendingOfferToMember:(NSString *)memberPublicKeyHex
                                                  inGroup:(NSString *)groupChatIdHex
                                                 nonceHex:(NSString *)nonceHex
                                                       at:(NSTimeInterval)now;
- (OCTGroupContactPendingOffer *)takePendingOfferWithNonceHex:(NSString *)nonceHex at:(NSTimeInterval)now;
// 29.11.2026 (DESIGN-contact-ids.md §3): the offers that wait. The array is untyped: its offers are of the app's copy
// of the class (OCTGroupPendingLeaves says why), so the tests read them by key.
- (OCTGroupContactPendingOffer *)pendingOfferToMember:(NSString *)memberPublicKeyHex
                                              inGroup:(NSString *)groupChatIdHex
                                                   at:(NSTimeInterval)now
    NS_SWIFT_NAME(pendingOffer(toMember:inGroup:at:));
- (NSArray *)pendingOffersInGroup:(NSString *)groupChatIdHex at:(NSTimeInterval)now NS_SWIFT_NAME(pendingOffers(inGroup:at:));
- (BOOL)markWaitingOfferSentToMember:(NSString *)memberPublicKeyHex
                             inGroup:(NSString *)groupChatIdHex
                            nonceHex:(NSString *)nonceHex
                              sentAt:(NSTimeInterval)sentAt
    NS_SWIFT_NAME(markWaitingOfferSent(toMember:inGroup:nonceHex:sentAt:));
- (void)removeWaitingOffersInGroup:(NSString *)groupChatIdHex NS_SWIFT_NAME(removeWaitingOffers(inGroup:));
// A member who is a contact: their contact's key and the ID the exchange brought.
- (void)saveLink:(OCTGroupContactLink *)link forMember:(NSString *)memberPublicKeyHex inGroup:(NSString *)groupChatIdHex
    NS_SWIFT_NAME(saveLink(_:forMember:inGroup:));
@end

// 29.11.2026 (DESIGN-contact-ids.md §1): our whole ID to a contact in the friend packet 161, and the ID of a contact
// that Copy puts, kept when theirs comes. objcTox is unchanged by these declarations.
extern const uint8_t kOCTContactIdPacketId;
extern const NSUInteger kOCTContactIdPacketLength;

@interface OCTContactIdPacket : NSObject
+ (NSData *)packetWithAddressHex:(NSString *)addressHex NS_SWIFT_NAME(packet(addressHex:));
+ (NSString *)addressHexFromBytes:(const uint8_t *)bytes length:(size_t)length senderPublicKeyHex:(NSString *)senderPublicKeyHex
    NS_SWIFT_NAME(addressHex(bytes:length:senderPublicKeyHex:));
@end

@interface OCTSubmanagerFriendsImpl : NSObject
- (BOOL)keepContactAddressHex:(NSString *)addressHex NS_SWIFT_NAME(keepContactAddress(_:));
- (void)tox:(id)tox friendContactAddress:(NSString *)addressHex friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(receiveContactAddress(tox:addressHex:friendNumber:));
- (void)tox:(id)tox friendConnectionStatusChanged:(OCTToxConnectionStatus)status friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendConnectionChanged(tox:status:friendNumber:));
@end

// Tester 21.11 (8256/8261): the group messages deleted on this device, which the history sync and a resend do not
// store again; and the base name of a group file, which a deleted file is also known by.
@interface OCTGroupMessageTombstones : NSObject
+ (NSTimeInterval)retention;
+ (NSUInteger)capacityPerChat;
+ (NSString *)storeKeyForChatIdHex:(NSString *)chatIdHex chatUniqueIdentifier:(NSString *)chatUniqueIdentifier;
- (instancetype)initWithGetValueBlock:(NSString *(^)(NSString *key))getValueBlock
                        setValueBlock:(BOOL (^)(NSString *key, NSString *value))setValueBlock;
- (void)recordMessages:(NSArray<OCTMessageAbstract *> *)messages storeKey:(NSString *)storeKey now:(NSTimeInterval)now;
- (BOOL)isDeletedTextInStoreKey:(NSString *)storeKey
                      messageId:(uint32_t)messageId
                           text:(NSString *)text
                      authorKey:(NSString *)authorKey
                     authorName:(NSString *)authorName
                   dateInterval:(NSTimeInterval)dateInterval
                  windowSeconds:(NSTimeInterval)windowSeconds
                            now:(NSTimeInterval)now;
- (BOOL)isDeletedFileInStoreKey:(NSString *)storeKey msgIdHashHex:(NSString *)msgIdHashHex now:(NSTimeInterval)now;
- (BOOL)isDeletedFileInStoreKey:(NSString *)storeKey
                       baseName:(NSString *)baseName
                       fileSize:(uint64_t)fileSize
                   dateInterval:(NSTimeInterval)dateInterval
                            now:(NSTimeInterval)now;
- (NSUInteger)countInStoreKey:(NSString *)storeKey now:(NSTimeInterval)now;
@end

NSString *OCTGroupFileBaseName(NSString *fileName);

// Inbox #74: the keys we have had in each group and the ledger of the texts we sent there, which tell our own old texts
// when the members hand them back after a leave and a rejoin. objcTox's private headers have the whole of it
// (OCTGroupOwnKeys.h, OCTGroupOwnSentLedger.h); objcTox is unchanged by these declarations.
NS_ASSUME_NONNULL_BEGIN

@interface OCTGroupOwnKeys : NSObject
+ (NSUInteger)maxKeysPerGroup;
+ (NSString *)rowPrefix;
+ (nullable NSString *)normalizedKey:(nullable NSString *)key;
+ (nullable NSString *)rowKeyForChatIdHex:(nullable NSString *)chatIdHex;
+ (NSArray<NSString *> *)keysFromStored:(nullable NSString *)stored;
+ (NSString *)storedFromKeys:(NSArray<NSString *> *)keys;
+ (NSArray<NSString *> *)keys:(NSArray<NSString *> *)keys withNewest:(nullable NSString *)key;
+ (BOOL)isPreviousKey:(nullable NSString *)candidate
              ownKeys:(nullable NSArray<NSString *> *)ownKeys
           currentKey:(nullable NSString *)currentKey;
- (instancetype)initWithGetValueBlock:(NSString *_Nullable (^)(NSString *key))getValueBlock
                        setValueBlock:(BOOL (^)(NSString *key, NSString *value))setValueBlock
    NS_SWIFT_NAME(init(getValueBlock:setValueBlock:));
- (NSArray<NSString *> *)keysForChatIdHex:(nullable NSString *)chatIdHex;
- (BOOL)noteKey:(nullable NSString *)key forChatIdHex:(nullable NSString *)chatIdHex;
- (BOOL)isOwnKey:(nullable NSString *)candidate inChatIdHex:(nullable NSString *)chatIdHex;
- (BOOL)isPreviousKey:(nullable NSString *)candidate
          inChatIdHex:(nullable NSString *)chatIdHex
           currentKey:(nullable NSString *)currentKey;
- (NSSet<NSString *> *)previousKeysInChatIdHex:(nullable NSString *)chatIdHex currentKey:(nullable NSString *)currentKey;
@end

typedef NS_ENUM(NSInteger, OCTGroupOwnSentLedgerVerdict) {
    OCTGroupOwnSentLedgerVerdictNotOurs = 0,
    OCTGroupOwnSentLedgerVerdictOurs = 1,
    OCTGroupOwnSentLedgerVerdictUnproved = 2,
};

@interface OCTGroupOwnSentLedgerEntry : NSObject
@property (nonatomic, copy, readonly) NSString *chatIdHex;
@property (nonatomic, copy, readonly) NSString *messageIdHex;
@property (nonatomic, assign, readonly) int64_t seq;
@property (nonatomic, assign, readonly) int64_t sentSeconds;
@property (nonatomic, copy, readonly) NSString *authorKey;
@property (nonatomic, copy, readonly) NSString *sha256Hex;
- (instancetype)initWithChatIdHex:(NSString *)chatIdHex
                     messageIdHex:(NSString *)messageIdHex
                              seq:(int64_t)seq
                      sentSeconds:(int64_t)sentSeconds
                        authorKey:(NSString *)authorKey
                        sha256Hex:(NSString *)sha256Hex;
@end

@interface OCTGroupOwnSentLedgerText : NSObject
- (instancetype)initWithTextData:(NSData *)textData
                       messageId:(uint32_t)messageId
                       authorKey:(NSString *)authorKey
                     sentSeconds:(int64_t)sentSeconds
    NS_SWIFT_NAME(init(textData:messageId:authorKey:sentSeconds:));
@end

@interface OCTGroupOwnSentLedger : NSObject
+ (NSUInteger)maxEntriesPerGroup;
+ (NSUInteger)maxGroups;
+ (OCTGroupOwnSentLedgerVerdict)verdictForRelayed:(BOOL)relayed
                                   previousOwnKey:(BOOL)previousOwnKey
                                            entry:(nullable OCTGroupOwnSentLedgerEntry *)entry
                                        chatIdHex:(nullable NSString *)chatIdHex
                                        messageId:(uint32_t)messageId
                                        authorKey:(nullable NSString *)authorKey
                                         textData:(nullable NSData *)textData
    NS_SWIFT_NAME(verdict(forRelayed:previousOwnKey:entry:chatIdHex:messageId:authorKey:textData:));
+ (BOOL)entry:(nullable OCTGroupOwnSentLedgerEntry *)entry coversTextData:(nullable NSData *)textData
    NS_SWIFT_NAME(entry(_:coversTextData:));
+ (nullable NSString *)sha256HexOfData:(nullable NSData *)data NS_SWIFT_NAME(sha256HexOfData(_:));
+ (NSString *)messageIdHexForMessageId:(uint32_t)messageId;
+ (NSString *)entryRowForChatIdHex:(NSString *)chatIdHex messageIdHex:(NSString *)messageIdHex;
+ (NSString *)slotRowForChatIdHex:(NSString *)chatIdHex slot:(NSUInteger)slot;
+ (NSString *)metaRowForChatIdHex:(NSString *)chatIdHex;
+ (NSString *)groupsRow;
+ (NSString *)backfilledRow;
+ (nullable NSString *)entryValueWithSeq:(int64_t)seq
                             sentSeconds:(int64_t)sentSeconds
                               authorKey:(nullable NSString *)authorKey
                               sha256Hex:(nullable NSString *)sha256Hex;
+ (nullable OCTGroupOwnSentLedgerEntry *)entryWithChatIdHex:(nullable NSString *)chatIdHex
                                               messageIdHex:(nullable NSString *)messageIdHex
                                                     stored:(nullable NSString *)stored;
+ (NSUInteger)slotOfSeq:(int64_t)seq;
+ (nullable NSString *)leastRecentlyWrittenOf:(NSDictionary<NSString *, NSNumber *> *)lastWriteSecondsByChatIdHex;
- (instancetype)initWithGetValueBlock:(NSString *_Nullable (^)(NSString *key))getValueBlock
                           applyBlock:(BOOL (^)(NSDictionary<NSString *, NSString *> *values, NSArray<NSString *> *removedKeys))applyBlock
    NS_SWIFT_NAME(init(getValueBlock:applyBlock:));
- (BOOL)recordTextData:(NSData *)textData
             messageId:(uint32_t)messageId
             authorKey:(NSString *)authorKey
             chatIdHex:(NSString *)chatIdHex
           sentSeconds:(int64_t)sentSeconds
    NS_SWIFT_NAME(recordTextData(_:messageId:authorKey:chatIdHex:sentSeconds:));
- (NSUInteger)recordTexts:(NSArray<OCTGroupOwnSentLedgerText *> *)texts chatIdHex:(NSString *)chatIdHex
    NS_SWIFT_NAME(recordTexts(_:chatIdHex:));
- (nullable OCTGroupOwnSentLedgerEntry *)entryForChatIdHex:(nullable NSString *)chatIdHex messageId:(uint32_t)messageId;
- (BOOL)isBackfilled;
- (BOOL)markBackfilled;
@end

NS_ASSUME_NONNULL_END

// Redesign stage 3, item 10: the receive paths of the KQ packets (1:1 186, 187, 188 and group 0x41,
// 0x42, 0x43), declared here so the tests can hand them the bytes Android sends. objcTox is unchanged.
void friendLosslessPacketCallback(void *cTox, uint32_t friendNumber, const uint8_t *data, size_t length, void *userData);

// QA live F11 (deferred leave): the leaves that wait for the leave notice's resends, declared here so the tests can
// keep their books and run the glue that leaves them on a Tox made without the network. The arrays of leaves that
// objcTox returns are untyped: objcTox is in the app and in this bundle ("implemented in both"), and an array of its
// leaves does not bridge to a Swift array of the class, so the tests read them by key.
@interface OCTGroupPendingLeave : NSObject
@property (nonatomic, assign, readonly) OCTToxGroupNumber groupNumber;
@property (nonatomic, copy, readonly) NSString *chatIdHex;
@property (nonatomic, copy, readonly) NSString *partMessage;
@property (nonatomic, assign, readonly) NSTimeInterval dueAt;
- (instancetype)initWithGroupNumber:(OCTToxGroupNumber)groupNumber chatIdHex:(NSString *)chatIdHex partMessage:(NSString *)partMessage dueAt:(NSTimeInterval)dueAt;
@end

@interface OCTGroupPendingLeaves : NSObject
+ (NSTimeInterval)delay;
+ (BOOL)leaveWaitsForNoticeSent:(BOOL)noticeSent confirmedPeerCount:(uint32_t)confirmedPeerCount;
+ (NSArray<NSString *> *)chatIdHexesFromSerialized:(NSString *)serialized;
@property (nonatomic, assign, readonly) NSUInteger count;
- (OCTGroupPendingLeave *)recordLeaveOfGroupNumber:(OCTToxGroupNumber)groupNumber chatIdHex:(NSString *)chatIdHex partMessage:(NSString *)partMessage at:(NSTimeInterval)now;
- (BOOL)removeEntry:(OCTGroupPendingLeave *)entry;
- (BOOL)containsGroupNumber:(OCTToxGroupNumber)groupNumber;
- (NSArray *)entriesForChatIdHex:(NSString *)chatIdHex;
- (NSArray *)dueEntriesAt:(NSTimeInterval)now;
- (NSArray *)allEntries;
- (NSTimeInterval)nextDueAt;
- (NSString *)serializedChatIds;
@end

@interface OCTSubmanagerGroupsImpl : NSObject
// GRP-33 (rule 43): the refresh of a group's members that the screens ask of objcTox (GroupModerationStoreTests).
- (void)refreshPeersForChat:(OCTChat *)chat;
// 16.12.2026: whether the file of a row at its end may be removed (AutoDeleteGroupTests).
+ (BOOL)removableFileAtPath:(nullable NSString *)path home:(nonnull NSString *)home
    NS_SWIFT_NAME(removableFile(atPath:home:));
// X-5 (10.12.2026): the row of a file the history sync of a group brings; in Khandaq Community one that waits for a tap.
- (nullable OCTMessageAbstract *)addSyncedGroupFileInChat:(nonnull OCTChat *)chat
                                                 fileName:(nonnull NSString *)fileName
                                                 filePath:(nonnull NSString *)filePath
                                                 fileSize:(uint64_t)fileSize
                                                  fileUTI:(nullable NSString *)fileUTI
                                                   peerId:(uint32_t)peerId
                                                 peerName:(nullable NSString *)peerName
                                          senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                             msgIdHashHex:(nullable NSString *)msgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
    NS_SWIFT_NAME(addSyncedGroupFile(in:fileName:filePath:fileSize:fileUTI:peerId:peerName:senderPubkeyHex:msgIdHashHex:dateInterval:));
// GRP-09 (10.12.2026): whether a member is hidden here, and whether a file of a member comes by itself
// (GroupHiddenMembersTests).
- (BOOL)isGroupMemberHiddenWithKey:(nonnull NSString *)memberKey;
// MED-18 (15.12.2026): how far a file of a member came, which its row shows (GroupFileFromDesktopTests).
- (void)handleIncomingGroupFileProgressWithGroupNumber:(uint32_t)groupNumber
                                              msgIdHex:(nonnull NSString *)msgIdHex
                                              progress:(float)progress
    NS_SWIFT_NAME(handleIncomingGroupFileProgress(withGroupNumber:msgIdHex:progress:));
- (BOOL)takesIncomingGroupFileWithGroupNumber:(uint32_t)groupNumber
                           senderPublicKeyHex:(nonnull NSString *)senderPublicKeyHex
                                     fileName:(nonnull NSString *)fileName
                                     fileSize:(uint64_t)fileSize
                                     msgIdHex:(nonnull NSString *)msgIdHex;
// Wave 1 (30.11.2026): what waits for the group goes, a caption held for its photo's offer excepted.
- (BOOL)flushPendingGroupMessagesForChat:(OCTChat *)chat;
// MED-12 (02.12.2026): where a file of ours is, for a member who asks for its chunks; nil when it goes to nobody.
- (nullable NSString *)sentGroupFilePathForGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex;
// NET-01 (03.12.2026): our own node came online; what waits for a group goes once its confirmed peers stop growing for
// the quiet time, the limit after our node came back at the most (seconds; 3 and 15 in the app).
- (void)selfConnectionBecameOnline:(nullable NSNotification *)notification;
@property (nonatomic, assign) NSTimeInterval groupResendSettleQuiet;
@property (nonatomic, assign) NSTimeInterval groupResendSettleLimit;
- (BOOL)handleIncomingGroupEditPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId data:(NSData *)data;
- (BOOL)handleIncomingGroupDeletePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId data:(NSData *)data;
- (BOOL)handleIncomingGroupReactionPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId data:(NSData *)data;
// 0.2.63: the reaction packet on a group file names the file's author (nil or not 64 hex digits: zero).
- (NSData *)kqGroupReactionPacketForMsgIdHash:(NSString *)msgIdHashHex authorHex:(NSString *)authorHex emoji:(NSString *)emoji add:(BOOL)add;
// QA live F11: the leave notice that tells a member who leaves from an app that closes.
+ (NSData *)groupLeaveNoticePacket;
+ (BOOL)isGroupLeaveNoticePacket:(NSData *)data;
+ (BOOL)groupExitEndsMembership:(OCTToxGroupExitType)exitType saidItWasLeaving:(BOOL)saidItWasLeaving;
+ (NSString *)groupExitSystemMessageFormatKey:(OCTToxGroupExitType)exitType saidItWasLeaving:(BOOL)saidItWasLeaving;
// System rows (30.11.2026): what a line that names members keeps of them.
+ (nullable NSString *)groupSystemPayloadWithFormatKey:(nonnull NSString *)formatKey
                                                 names:(nonnull NSArray<NSString *> *)names
                                            publicKeys:(nonnull NSArray<NSString *> *)publicKeys;
- (BOOL)noteGroupLeaveNoticeForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId publicKeyHex:(NSString *)publicKeyHex at:(NSTimeInterval)now;
- (BOOL)takeGroupLeaveNoticeForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId at:(NSTimeInterval)now publicKeyHex:(NSString **)publicKeyHex;
- (void)forgetGroupLeaveNoticeForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId;
// QA live F11: a member that said it is leaving is out of the members at once, until its exit or the window.
- (BOOL)isGroupPeerLeavingForChatKey:(NSString *)chatKey peerId:(uint32_t)peerId publicKeyHex:(NSString *)publicKeyHex at:(NSTimeInterval)now;
- (BOOL)hasGroupLeaveNoticesForChatKey:(NSString *)chatKey;
- (void)forgetGroupLeaveNoticesForChatKey:(NSString *)chatKey publicKeyHex:(NSString *)publicKeyHex;
// QA live F11 (deferred leave): the glue around OCTGroupPendingLeaves.
- (BOOL)leaveGroupWithNumber:(OCTToxGroupNumber)groupNumber partMessage:(NSString *)partMessage error:(NSError **)error;
// Inbox #50: the members kept by key, as toxcore reports an exit and a member says it is leaving (the Tox is any object
// that answers as OCTTox does).
- (void)tox:(id)tox groupPeerExitWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
   exitType:(OCTToxGroupExitType)exitType
       name:(NSString *)name
partMessage:(NSString *)partMessage;
- (void)handleGroupLeaveNoticeWithTox:(id)tox groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId;
// 29.11.2026 (inbox #50): and a join, which makes a member we removed a member again.
- (void)tox:(id)tox groupPeerJoinWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId;
// Inbox #105 (docs/MEMBERS.md g3): and a live text of a key that left or was removed, which brings it back 10 s after its
// mark and not before.
- (BOOL)endGroupMarksOnLiveTextForChatKey:(NSString *)chatKey
                                   peerId:(uint32_t)peerId
                             publicKeyHex:(NSString *)publicKeyHex
                                       at:(NSTimeInterval)now;
// Inbox #74: and a member's name, as toxcore reports it.
- (void)tox:(id)tox groupPeerNameUpdate:(NSString *)name groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId;
// System rows (30.11.2026): and the group's privacy, a line that names nobody.
- (void)tox:(id)tox groupPrivacyStateUpdate:(OCTToxGroupPrivacyState)privacyState groupNumber:(OCTToxGroupNumber)groupNumber;
// 29.11.2026 (inbox #77): a member's text and a member's packet to the group, as the callbacks of toxcore hand them over on
// the main thread.
- (void)tox:(id)tox groupMessage:(NSString *)message
       type:(OCTToxMessageType)type
groupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
  messageId:(uint32_t)messageId;
- (void)tox:(id)tox groupCustomPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data;
// Inbox #90: and a member's private packet, a packet of the contact exchange among them.
- (void)tox:(id)tox groupCustomPrivatePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber
     peerId:(uint32_t)peerId
       data:(NSData *)data;
// 29.11.2026 (inbox #50): the members of the group as a wake for a text or a file of ours sees them.
- (nullable NSString *)groupWakeMembersOfChat:(nonnull OCTChat *)chat
                                  groupNumber:(OCTToxGroupNumber)groupNumber
                                    chatIdHex:(NSString *_Nullable *_Nullable)chatIdHex
                                      members:(nullable NSMutableArray<NSString *> *)members
                                    connected:(nonnull NSMutableArray<NSString *> *)connected
                                         left:(nullable NSMutableArray<NSString *> *)left
    NS_SWIFT_NAME(groupWakeMembers(of:groupNumber:chatIdHex:members:connected:left:));
// 29.11.2026 (inbox #50): the contact a reaction of ours to a member's text or file wakes.
- (nullable OCTFriend *)groupReactionWakeContactForAuthorHex:(nonnull NSString *)authorHex
                                                   chatIdHex:(nullable NSString *)chatIdHex
                                                      inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupReactionWakeContact(forAuthorHex:chatIdHex:in:));
@property (nonatomic, strong, readonly) OCTGroupPendingLeaves *pendingGroupLeaves;
- (BOOL)isGroupNumberBeingLeft:(OCTToxGroupNumber)groupNumber;
- (NSUInteger)leaveGroupsOfPendingLeaves:(NSArray<OCTGroupPendingLeave *> *)entries event:(NSString *)event onTox:(OCTTox *)tox;
- (NSArray *)leavePendingGroupsBeforeRejoinOfChatIdHex:(NSString *)chatIdHex onTox:(OCTTox *)tox;
- (OCTToxGroupNumber)groupNumberInToxForChatIdHex:(NSString *)chatIdHex onTox:(OCTTox *)tox;
- (void)recordPendingGroupLeaveOfGroupNumber:(OCTToxGroupNumber)groupNumber chatIdHex:(NSString *)chatIdHex partMessage:(NSString *)partMessage;
- (void)leaveGroupsOfStoredPendingLeaves;
- (void)leavePendingGroupsNow;
// Tester 21.11 (8256/8261): the history sync as the submanager sets it up, with its dedup and its store.
@property (nonatomic, strong) OCTNgcGroupHistSync *histSync;
- (void)setupHistSyncIfNeeded;
// 04.12.2026 (inbox #137): a row of a new member's session is read, unless a message that came live lies before it.
- (void)markNewMemberHistoryRowRead:(nonnull OCTMessageAbstract *)message inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(markNewMemberHistoryRowRead(_:in:));
// 28.11.2026: the reply a group file was sent as (0x45).
- (BOOL)handleIncomingGroupFileReplyPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId data:(NSData *)data;
// 29.11.2026 (inbox #70, DESIGN-group-invite-members.md §2): the receipt of a packet 162 once OCTTox has checked its bytes,
// and an invitation as toxcore hands it over, which is dropped for a group we are in (the Tox is any object that answers
// as OCTTox does).
- (void)tox:(id)tox friendGroupInviteMemberWithReason:(uint8_t)reason
                                       groupChatIdHex:(NSString *)groupChatIdHex
                                   memberPublicKeyHex:(NSString *)memberPublicKeyHex
                                         friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(receiveInviteMember(tox:reason:groupChatIdHex:memberPublicKeyHex:friendNumber:));
- (void)tox:(id)tox groupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber
 inviteData:(NSData *)inviteData
  groupName:(NSString *)groupName
    NS_SWIFT_NAME(receiveGroupInvite(tox:friendNumber:inviteData:groupName:));
@end

// 28.11.2026 (groups-2811 SPEC, item 2): the reply a file was sent as, in packet 191 between two people and 0x45 in a
// group, declared here so the tests can check the bytes against the SPEC's vectors and hand the receive paths what
// Android sends. objcTox's private header has the whole of it (OCTFileReplyPacket.h).
@interface OCTFileReplyPacket : NSObject
@property (copy, nonatomic, readonly) NSString *fileIdHex;
@property (assign, nonatomic, readonly) uint32_t time;
@property (copy, nonatomic, readonly) NSString *header;
+ (BOOL)isReplyHeader:(NSString *)header NS_SWIFT_NAME(isReplyHeader(_:));
+ (NSData *)friendPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header
    NS_SWIFT_NAME(friendPacket(fileIdHex:time:header:));
+ (NSData *)groupPacketWithFileIdHex:(NSString *)fileIdHex time:(uint32_t)time header:(NSString *)header
    NS_SWIFT_NAME(groupPacket(fileIdHex:time:header:));
+ (instancetype)replyWithFriendBytes:(const uint8_t *)bytes length:(size_t)length NS_SWIFT_NAME(reply(friendBytes:length:));
+ (instancetype)replyWithGroupPacket:(NSData *)packet NS_SWIFT_NAME(reply(groupPacket:));
+ (BOOL)isGroupFileReplyPacket:(NSData *)packet NS_SWIFT_NAME(isGroupFileReplyPacket(_:));
@end

@interface OCTFileReplyWaitingStore : NSObject
- (instancetype)initWithLifetime:(NSTimeInterval)lifetime capacity:(NSUInteger)capacity clock:(NSTimeInterval (^)(void))clock;
- (void)keepHeader:(NSString *)header forSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(keep(header:senderKey:fileIdHex:));
- (NSString *)takeHeaderForSenderKey:(NSString *)senderKey fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(takeHeader(senderKey:fileIdHex:));
@property (assign, nonatomic, readonly) NSUInteger count;
@end

// 28.11.2026: the 1:1 side, where a reply of the friend's lands on the row of their file and ours goes out in 191.
@interface OCTSubmanagerFilesImpl : NSObject
- (void)tox:(OCTTox *)tox friendFileReplyWithFileIdHex:(NSString *)fileIdHex header:(NSString *)header friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(receiveFileReply(tox:fileIdHex:header:friendNumber:));
- (void)sendFileReplyOfMessage:(OCTMessageAbstract *)message friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(sendFileReply(of:friendNumber:));
- (void)takeWaitingFileReplyForMessage:(OCTMessageAbstract *)message friend:(OCTFriend *)friend
    NS_SWIFT_NAME(takeWaitingFileReply(for:friend:));
@end

// Task 14, step 0: the person's Pause and Resume of a file and the friend's, as PersonFileStateTests gives them to a file
// that has ended; the queue holds the transfers under way.
@interface OCTSubmanagerFilesImpl (PersonFileState)
@property (strong, nonatomic, readonly) NSOperationQueue *queue;
- (BOOL)pauseFileTransfer:(BOOL)pause message:(OCTMessageAbstract *)message error:(NSError **)error;
- (BOOL)cancelFileTransfer:(OCTMessageAbstract *)message error:(NSError **)error;
- (void)tox:(OCTTox *)tox fileReceiveControl:(OCTToxFileControl)control friendNumber:(OCTToxFriendNumber)friendNumber
    fileNumber:(OCTToxFileNumber)fileNumber;
// KHANDAQ (inbox #106, task 14): what the sender offers again when the person asks for a file of ours again.
@property (copy, nonatomic, nullable) BOOL (^friendBlockedPolicy)(NSString *publicKey);
- (nullable OCTMessageAbstract *)servedFileOfFriend:(OCTFriend *)friend fileIdHex:(NSString *)fileIdHex
    NS_SWIFT_NAME(servedFile(of:fileIdHex:));
- (BOOL)fileWasNotSentAgain:(OCTMessageAbstract *)message;
@end

// KHANDAQ (task 26, 08.12.2026): a file of ours offered to a friend who takes it at once, as
// UploadToQuickReceiverTests gives it: the offer, Send again and the friend's asks for chunks.
@interface OCTSubmanagerFilesImpl (UploadToQuickReceiver)
- (void)sendFileAtPath:(nonnull NSString *)filePath
         moveToUploads:(BOOL)moveToUploads
           replyHeader:(nullable NSString *)replyHeader
             fileIdHex:(nullable NSString *)fileIdHex
                toChat:(nonnull OCTChat *)chat
          failureBlock:(nullable void (^)(NSError *_Nonnull error))failureBlock;
- (void)retrySendingFile:(nonnull OCTMessageAbstract *)message failureBlock:(nullable void (^)(NSError *_Nonnull error))failureBlock;
- (void)tox:(nullable OCTTox *)tox fileChunkRequestForFileNumber:(OCTToxFileNumber)fileNumber
    friendNumber:(OCTToxFriendNumber)friendNumber
        position:(OCTToxFileSize)position
          length:(size_t)length NS_SWIFT_NAME(receiveChunkRequest(tox:fileNumber:friendNumber:position:length:));
@end

// KHANDAQ (task 24, docs/LARGE-FILES.md section 11): what a start does with a file of a member of a group, as
// LargeFileRulesTests gives it files.
@interface OCTSubmanagerFilesImpl (StartOfAGroupFile)
+ (BOOL)keepsWaitingAfterAStart:(OCTMessageFile *)file NS_SWIFT_NAME(keepsWaitingAfterAStart(_:));
+ (OCTMessageFilePausedBy)pausedByAfterAStart:(OCTMessageFile *)file NS_SWIFT_NAME(pausedByAfterAStart(_:));
@end

// KHANDAQ (MED-16, 17.12.2026): a person's file that stalls, as StalledDownloadTests gives it chunks: the download, the
// failure that makes it wait for the connection, and the grace of a link. objcTox is unchanged by these declarations.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Files/OCTFileDownloadOperation.h"
@interface OCTSubmanagerFilesImpl (StalledDownload)
@property (assign, nonatomic) NSTimeInterval reofferGraceInterval;
@property (strong, nonatomic, readonly, nonnull) NSMutableDictionary *friendLinkGenerations;
- (nonnull OCTFileBaseOperationFailureBlock)fileFailureBlockWithMessage:(nonnull OCTMessageAbstract *)message
    userFailureBlock:(nullable void (^)(NSError *_Nonnull))userFailureBlock
    NS_SWIFT_NAME(fileFailureBlock(with:userFailureBlock:));
- (void)endReofferGraceForFriendWithPublicKey:(nonnull NSString *)publicKey generation:(NSUInteger)generation
    NS_SWIFT_NAME(endReofferGrace(publicKey:generation:));
@end

// KHANDAQ (msgV3 receipt shown as "_"): the 1:1 message receive path and the msgV3 receipt sender,
// declared here so MsgV3ReceiptTests can check which message gets a receipt. cType is a
// TOX_MESSAGE_TYPE (0 normal, 1 action, 2 receipt).
void friendMessageCallback(void *cTox, uint32_t friendNumber, uint32_t cType, const uint8_t *cMessage, size_t length, void *userData);

#if DEBUG
// KHANDAQ (D1 of 14.12.2026): the relay of a walk of a Debug build, as a call to the relay goes to it, and the anchors
// of its CA (WakeRouteTests). objcTox is unchanged by this declaration.
@interface KhandaqPushWakeTransport (Walk)
+ (nonnull NSURLRequest *)walkRequestFor:(nonnull NSURLRequest *)request;
+ (nullable NSArray *)walkAnchors;
@end
#endif

@interface OCTSubmanagerChatsImpl : NSObject
@property (strong, nonatomic, readonly) NSOperationQueue *sendMessageQueue;
// KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): the clock our texts and files to a person are dated by, a test's own
// while it sets one (LongTextSendTests).
@property (class, nonatomic, copy, null_resettable) NSTimeInterval (^now)(void);
// GRP-09 (10.12.2026): the hidden members and the groups of the 190/03 sets (GroupHiddenMembersTests).
@property (nonatomic, copy, nullable) NSArray<NSString *> *_Nonnull (^groupHiddenMemberKeys)(void);
- (BOOL)isGroupMemberHidden:(nullable NSString *)memberPublicKeyHex;
- (nonnull NSArray<OCTPushPreviewGroup *> *)groupWakeGroupsWithTox:(nonnull OCTTox *)tox;
- (void)tox:(OCTTox *)tox sendFriendHighlevelACK:(NSString *)message friendNumber:(OCTToxFriendNumber)friendNumber msgv3HashHex:(NSString *)msgv3HashHex sendTimestamp:(uint32_t)sendTimestamp;
// KHANDAQ (wave 1, 30.11.2026): the receipts of a friend, as toxcore hands them (ReceiptMomentsTests).
- (void)tox:(OCTTox *)tox friendSeenWithAnchorType:(uint8_t)anchorType anchorHex:(NSString *)anchorHex seenTime:(uint32_t)seenTime friendNumber:(OCTToxFriendNumber)friendNumber;
- (void)tox:(OCTTox *)tox friendHighLevelACK:(NSString *)message friendNumber:(OCTToxFriendNumber)friendNumber msgv3HashHex:(NSString *)msgv3HashHex sendTimestamp:(uint32_t)sendTimestamp;
- (void)tox:(OCTTox *)tox messageDelivered:(OCTToxMessageId)messageId friendNumber:(OCTToxFriendNumber)friendNumber;
// KHANDAQ (NET-02): the way of the profile's calls to the relay, and one call of a wake by it (WakeRouteTests).
- (nonnull KhandaqRelayRoute *)relayRoute;
// KHANDAQ (NOT-03): the facts of the wakes as the profile reads them from its Realm, Wait and call by its chat and the
// words of a wait (WakeFactsTests). The facts and the service are objcTox's of the app: read by key.
- (nonnull NSArray *)wakeFactsWithKeys:(nonnull NSSet<NSString *> *)keys;
@property (nonatomic, strong, readonly, nonnull) id wakeService;
- (void)startWakingForCallInChat:(nonnull OCTChat *)chat;
- (void)stopWakingForCallInChat:(nonnull OCTChat *)chat;
- (BOOL)canWakeFriend:(nullable OCTFriend *)friend;
- (BOOL)friendHasWakeAddress:(nullable OCTFriend *)friend;
- (void)sendWakeRequest:(nonnull NSURLRequest *)request
             completion:(void (^_Nonnull)(NSData *_Nullable data, NSURLResponse *_Nullable response, NSError *_Nullable error))completion;
// KHANDAQ (task 18 R1): the request a wake goes as (PushRouteIdsTests).
+ (nullable NSURLRequest *)khandaqWakeRequestForPushURL:(nonnull NSString *)pushUrl
                                          previewFields:(nullable NSDictionary<NSString *, NSString *> *)previewFields;
// KHANDAQ (task 31): auto-delete as the manager sets it up and toxcore hands it the packets, the texts and the changes of
// a friend's connection (AutoDeleteEngineTests).
- (void)configure;
@property (nonatomic, strong, readonly, nullable) OCTAutoDeleteBook *autoDeleteBook;
- (void)sweepAutoDelete;
- (void)tox:(nullable OCTTox *)tox friendAutoDeletePacket:(nonnull NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber;
- (void)tox:(nullable OCTTox *)tox friendMessage:(nonnull NSString *)message type:(OCTToxMessageType)type friendNumber:(OCTToxFriendNumber)friendNumber msgv3HashHex:(nullable NSString *)msgv3HashHex sendTimestamp:(uint32_t)sendTimestamp;
- (void)friendConnectionStatusChangeNotification:(nonnull NSNotification *)notification;
- (void)resendUndeliveredMessagesToFriend:(nonnull OCTFriend *)friend;
// KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a file of ours that waited for its offer, sent
// right after it (OwnCaptionOrderTests).
- (void)sendCaptionOfOfferedFile:(nonnull OCTMessageAbstract *)file NS_SWIFT_NAME(sendCaption(ofOfferedFile:));
// KHANDAQ (inbox #185): a text of a friend edited and taken back by them, as toxcore's wrapper hands them on
// (EditHistoryTests).
- (void)tox:(nullable OCTTox *)tox friendMessageEditWithMsgv3Hash:(nonnull NSString *)msgv3HashHex newText:(nonnull NSString *)newText editTs:(uint32_t)editTs friendNumber:(OCTToxFriendNumber)friendNumber;
- (void)tox:(nullable OCTTox *)tox friendMessageDeleteWithMsgv3Hash:(nonnull NSString *)msgv3HashHex friendNumber:(OCTToxFriendNumber)friendNumber;
// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a kept preview put in as a row from a push,
// the sweep of the rows whose text will not come at a moment of the test's own, the read receipt of a chat, and the
// fields of a preview with the second of the text it tells of (PushRowsTests).
- (nonnull NSString *)putPushRowFromFriendWithPublicKey:(nonnull NSString *)friendPublicKey
                                                    pid:(nonnull NSString *)pid
                                               eventKey:(nullable NSString *)eventKey
                                                   body:(nonnull NSString *)body
                                                     ts:(int64_t)ts
                                         plaintextBytes:(NSUInteger)plaintextBytes
                                                 cameMs:(int64_t)cameMs
    NS_SWIFT_NAME(putPushRow(friendPublicKey:pid:eventKey:body:ts:plaintextBytes:cameMs:));
- (void)sweepPushRowsAtMs:(int64_t)nowMs;
- (void)reportSeenInChat:(nonnull OCTChat *)chat;
- (nonnull NSMutableDictionary<NSString *, id> *)pushPreviewFieldsWithKind:(nonnull NSString *)kind second:(int64_t)second;
// KHANDAQ (task 50): what a friend's keepalive said, as toxcore's wrapper hands it on (LongTextReceiveTests).
- (void)tox:(nullable OCTTox *)tox friendKeepaliveSaysReassembles:(BOOL)reassembles friendNumber:(OCTToxFriendNumber)friendNumber;
// KHANDAQ (task 50): a friend's link up for 10 s with no keepalive, as the loop of toxcore tells it (LongTextSendTests).
- (void)tox:(nullable OCTTox *)tox friendKeepaliveGraceOverWithFriendNumber:(OCTToxFriendNumber)friendNumber;
@end

// KHANDAQ (task 18 R1): objcTox's check of a contact's push address, declared here so the tests can read which
// addresses it takes (PushRouteIdsTests). objcTox is unchanged by this declaration.
@interface OCTPushUrlValidator : NSObject
+ (BOOL)isAllowedPushURL:(nullable NSString *)pushUrl;
+ (nullable NSString *)routeIdInPushURL:(nullable NSString *)pushUrl;
@end

// KHANDAQ (calls stage, 26.11): objcTox's view of the remote video, declared here so the tests can feed it frames
// and read the size it takes from them. objcTox is unchanged by these declarations.
#import <CoreVideo/CoreVideo.h>
@interface OCTVideoView : UIView
+ (instancetype)view;
- (void)enqueuePixelBuffer:(CVPixelBufferRef)pixelBuffer;
@end

// KHANDAQ (calls, 27.11): the rate a call sends its video at, declared here so the tests can follow it as toxav's
// loss suggestions and the seconds come.
@interface OCTVideoBitRateAdapter : NSObject
@property (nonatomic, assign, readonly) OCTToxAVVideoBitRate startBitRate;
@property (nonatomic, assign, readonly) OCTToxAVVideoBitRate floorBitRate;
@property (nonatomic, assign, readonly) OCTToxAVVideoBitRate ceilingBitRate;
@property (nonatomic, assign, readonly) OCTToxAVVideoBitRate bitRate;
+ (nonnull instancetype)adapterForCalls NS_SWIFT_NAME(forCalls());
- (void)restartAt:(NSTimeInterval)now;
- (BOOL)takeLossSuggestion:(OCTToxAVVideoBitRate)suggestedBitRate at:(NSTimeInterval)now;
// KHANDAQ (task 55): the ceiling of Camera quality and of the network.
- (BOOL)takeCeiling:(OCTToxAVVideoBitRate)ceilingBitRate at:(NSTimeInterval)now;
- (BOOL)tickAt:(NSTimeInterval)now;
@end

// KHANDAQ (task 55): Camera quality, HD or Full HD, and the ladder of a call's video, the scale of its frames and the
// ceiling of the network (private to objcTox), imported so the tests can run them.
#import <objcTox/OCTCameraQuality.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCallVideoLadder.h"
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTYuvScale.h"
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCallNetwork.h"
// KHANDAQ (task 55, 29.12.2026): the camera a call, a group's live video and a video message take at a side, how a
// session takes it, and the square format and the tall shape the front camera that stands upright is asked for
// (private to objcTox), imported so the tests can run them on made-up cameras, formats and sessions.
#import <objcTox/OCTCameraChoice.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCameraShape.h"

// KHANDAQ (calls, 27.11): the sizes a call's camera is asked for, declared here so a test can read them; since task 55
// those of Camera quality (OCTCameraQuality).
@class AVCaptureConnection;
@interface OCTVideoEngine : NSObject
+ (nonnull NSArray<NSString *> *)capturePresetsInOrder;
// KHANDAQ (task 23, task 55): the turn the frames we send are to have, by the camera's level where there is one, the
// turn a buffer still needs after its connection's, that connection's turn, and a turn applied, declared here so the
// tests can run them on made-up buffers.
+ (CGFloat)captureRotationAngleForDeviceOrientation:(UIDeviceOrientation)deviceOrientation
                                lastHeldOrientation:(UIDeviceOrientation)lastHeld
                               interfaceOrientation:(UIInterfaceOrientation)interfaceOrientation
    NS_SWIFT_NAME(captureRotationAngle(device:lastHeld:interface:));
+ (CGFloat)captureRotationAngleForLevelAngle:(nullable NSNumber *)levelAngle
                           deviceOrientation:(UIDeviceOrientation)deviceOrientation
                         lastHeldOrientation:(UIDeviceOrientation)lastHeld
                        interfaceOrientation:(UIInterfaceOrientation)interfaceOrientation
    NS_SWIFT_NAME(captureRotationAngle(level:device:lastHeld:interface:));
+ (CGImagePropertyOrientation)softwareTurnForRotationAngle:(CGFloat)angle
                                           connectionAngle:(CGFloat)connectionAngle
                                               frontCamera:(BOOL)front
    NS_SWIFT_NAME(softwareTurn(rotationAngle:connectionAngle:frontCamera:));
+ (CGFloat)rotationAngleOfConnection:(nullable AVCaptureConnection *)connection asked:(CGFloat)asked
    NS_SWIFT_NAME(rotationAngle(of:asked:));
+ (nullable CVPixelBufferRef)copyPixelBuffer:(nonnull CVPixelBufferRef)src
                                    turnedBy:(CGImagePropertyOrientation)orientation
    CF_RETURNS_RETAINED NS_SWIFT_NAME(copyPixelBuffer(_:turnedBy:));
@end

// KHANDAQ (calls, CALL-05): the audio bit rate a call starts with, from Audio quality of Settings > Calls
// (OCTSubmanagerCallsImpl.h), declared here so a test can read it. objcTox is unchanged by this declaration.
@interface OCTSubmanagerCallsImpl : NSObject
+ (NSInteger)callAudioBitRate;
@end

// KHANDAQ (calls, 30.11): the floor of the toxav timer and the retry of a frame toxav was too busy to take
// (OCTToxAV+Private.h), and the counters the call log reports (OCTCallMediaStats.h), declared here so the tests can run
// them. objcTox is unchanged by these declarations.
#import <objcTox/OCTToxAV.h>
@interface OCTToxAV (CallMediaTesting)
+ (uint32_t)timerIntervalForIterationInterval:(uint32_t)iterationInterval
    NS_SWIFT_NAME(timerInterval(forIterationInterval:));
+ (NSUInteger)attemptWhileBusy:(BOOL (^_Nonnull)(void))attempt
                   maxAttempts:(NSUInteger)maxAttempts
             pauseMicroseconds:(useconds_t)pauseMicroseconds
    NS_SWIFT_NAME(attemptWhileBusy(_:maxAttempts:pauseMicroseconds:));
@end

typedef NS_ENUM(NSInteger, OCTCallMediaCounter) {
    OCTCallMediaCounterAudioSent = 0,
    OCTCallMediaCounterAudioSentAfterBusy = 1,
    OCTCallMediaCounterAudioDroppedBusy = 2,
    OCTCallMediaCounterAudioFailed = 3,
    OCTCallMediaCounterVideoSent = 4,
    OCTCallMediaCounterVideoSentAfterBusy = 5,
    OCTCallMediaCounterVideoDroppedBusy = 6,
    OCTCallMediaCounterVideoFailed = 7,
    OCTCallMediaCounterToxAVIterations = 8,
    OCTCallMediaCounterAudioDroppedStale = 9,
    OCTCallMediaCounterAudioReceived = 10,
    OCTCallMediaCounterPlayoutShed = 11,
    OCTCallMediaCounterPlayoutForcedShed = 12,
    OCTCallMediaCounterPlayoutInserted = 13,
    OCTCallMediaCounterPlayoutUnderruns = 14,
    OCTCallMediaCounterPlayoutTargetMs = 15,
    OCTCallMediaCounterPlayoutDepthMs = 16,
};

// KHANDAQ (task 10, power P4): the calls submanager of objcTox (OCTSubmanagerCallsImpl, not public) makes a call and
// lets toxav_iterate go once none is left; declared here so the tests can run the rule. objcTox is unchanged by these
// declarations.
@interface NSObject (KhandaqPowerCallsTesting)
- (nullable OCTCall *)createCallWithFriend:(nonnull OCTFriend *)friend status:(OCTCallStatus)status;
- (void)stopToxAVIterationIfNoCalls;
@end

@interface OCTCallMediaStats : NSObject
+ (nonnull instancetype)sharedStats;
- (nonnull instancetype)initWithReportPeriod:(NSTimeInterval)reportPeriod;
- (void)add:(uint32_t)amount to:(OCTCallMediaCounter)counter NS_SWIFT_NAME(add(_:to:));
- (uint32_t)valueOf:(OCTCallMediaCounter)counter NS_SWIFT_NAME(valueOf(_:));
- (nullable NSString *)takeReportAt:(NSTimeInterval)now droppedFrames:(nullable uint32_t *)droppedFrames
    NS_SWIFT_NAME(takeReport(at:droppedFrames:));
@end

// KHANDAQ (calls, 30.11): the microphone side of a call, off the audio IO thread (OCTCallAudioSender.h), declared here
// so the tests can push samples into it and see what it sends. objcTox is unchanged by these declarations.
typedef NS_ENUM(NSInteger, OCTCallMediaSendResult) {
    OCTCallMediaSendResultFailed = 0,
    OCTCallMediaSendResultSent = 1,
    OCTCallMediaSendResultBusy = 2,
    OCTCallMediaSendResultSkipped = 3,
};
typedef OCTCallMediaSendResult (^OCTCallAudioSendBlock)(const SInt16 *_Nonnull pcm, int32_t frames, double sampleRate);

@interface OCTCallAudioSender : NSObject
@property (nonatomic, assign, readonly) int32_t chunkFrames;
@property (nonatomic, assign, readonly) NSUInteger maxPendingChunks;
- (nonnull instancetype)initWithSampleRate:(double)sampleRate
                                     stats:(nullable OCTCallMediaStats *)stats
                                 sendBlock:(nonnull OCTCallAudioSendBlock)sendBlock;
- (void)pushPCM:(const SInt16 *_Nonnull)pcm frames:(UInt32)frames NS_SWIFT_NAME(pushPCM(_:frames:));
- (void)drainNow;
- (void)stop;
@end

// KHANDAQ (calls, 30.11): the speaker side of a call, its depth held at a target (OCTCallAudioPlayout.h), declared
// here so the tests can play a call into it on a clock of their own. objcTox is unchanged by these declarations.
@interface OCTCallAudioPlayout : NSObject
@property (nonatomic, assign, readonly) double sampleRate;
@property (nonatomic, assign, readonly) double targetMs;
@property (nonatomic, assign, readonly) NSUInteger shedFrames;
@property (nonatomic, assign, readonly) NSUInteger forcedShedFrames;
@property (nonatomic, assign, readonly) NSUInteger insertedFrames;
@property (nonatomic, assign, readonly) double depthMs;
@property (nonatomic, assign, readonly) uint32_t underrunEpisodes;
- (nonnull instancetype)initWithSampleRate:(double)sampleRate stats:(nullable OCTCallMediaStats *)stats;
- (void)enqueuePCM:(const SInt16 *_Nonnull)pcm frames:(int32_t)frames at:(NSTimeInterval)now
    NS_SWIFT_NAME(enqueue(_:frames:at:));
- (UInt32)renderInto:(SInt16 *_Nonnull)output frames:(UInt32)frames NS_SWIFT_NAME(render(into:frames:));
- (void)resetWithSampleRate:(double)sampleRate NS_SWIFT_NAME(reset(sampleRate:));
@end

// KHANDAQ (calls, 30.11): the client rate of the VoiceProcessingIO unit and its resampling of a stream at another rate
// (OCTAudioEngine.m, OCTCallAudioRateConverter.h), declared here so the tests can run them without starting a unit.
// objcTox is unchanged by these declarations.
@interface OCTVoiceUnitIO : NSObject
@property (nonatomic, strong, readonly, nonnull) OCTCallAudioPlayout *playout;
+ (double)clientRateForSessionRate:(double)sessionRate tryingEach:(OSStatus (^_Nonnull)(double rate))trySet
    NS_SWIFT_NAME(clientRate(forSessionRate:tryingEach:));
- (void)provideIncomingPCM:(const SInt16 *_Nonnull)pcm
               sampleCount:(OCTToxAVSampleCount)sampleCount
                  channels:(OCTToxAVChannels)channels
                sampleRate:(OCTToxAVSampleRate)sampleRate;
// KHANDAQ (calls, CALL-05): the unit's AGC, as Automatic microphone level of Settings > Calls says.
+ (UInt32)automaticLevel;
@end

@interface OCTCallAudioRateConverter : NSObject
@property (nonatomic, assign, readonly) double inputRate;
@property (nonatomic, assign, readonly) double outputRate;
- (nullable instancetype)initWithInputRate:(double)inputRate outputRate:(double)outputRate;
- (int32_t)outputCapacityForFrames:(int32_t)frames;
- (int32_t)convert:(const SInt16 *_Nonnull)input
            frames:(int32_t)frames
              into:(SInt16 *_Nonnull)output
          capacity:(int32_t)capacity NS_SWIFT_NAME(convert(_:frames:into:capacity:));
@end

// KHANDAQ (calls, 30.11): the AudioQueue fallback engine (OCTAudioQueue.h): its playback boost, and the hook that
// creates its microphone queue (objcTox's own tests replace it, so no queue is made), declared here so the tests can
// run them without audio hardware. objcTox is unchanged by these declarations.
#import <AudioToolbox/AudioToolbox.h>
extern OSStatus (*_Nonnull _AudioQueueNewInput)(const AudioStreamBasicDescription *_Nonnull inFormat,
                                                AudioQueueInputCallback _Nonnull inCallbackProc,
                                                void *_Nullable inUserData,
                                                CFRunLoopRef _Nullable inCallbackRunLoop,
                                                CFStringRef _Nullable inCallbackRunLoopMode,
                                                UInt32 inFlags,
                                                AudioQueueRef _Nullable *_Nonnull outAQ);
@interface OCTAudioQueue : NSObject
- (nullable instancetype)initWithInputDeviceID:(nullable NSString *)devID error:(NSError *_Nullable *_Nullable)error;
+ (float)applyCallOutputGain:(SInt16 *_Nonnull)samples count:(int32_t)sampleCount gain:(float)gain
    NS_SWIFT_NAME(applyCallOutputGain(_:count:gain:));
@end

// KHANDAQ (RU wave 1): the bootstrap planner of docs/NETWORK.md and the nodes it takes, declared here so the tests can
// run its passes on a clock of their own. Its arrays are untyped, as those of the pending leaves above: the tests read
// their objects by key. objcTox is unchanged by these declarations.
@interface OCTNode : NSObject
- (instancetype)initWithIpv4Host:(NSString *)ipv4Host
                        ipv6Host:(NSString *)ipv6Host
                         udpPort:(OCTToxPort)udpPort
                        tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                       publicKey:(NSString *)publicKey
                            tier:(NSString *)tier
                             asn:(NSString *)asn
                            fast:(BOOL)fast;
@end

@interface OCTBootstrapPass : NSObject
@property (nonatomic, copy, readonly) NSArray *udpEndpoints;
@property (nonatomic, copy, readonly) NSArray *relayEndpoints;
@property (nonatomic, copy, readonly) NSArray<NSString *> *udpAddresses;
@property (nonatomic, copy, readonly) NSArray<NSString *> *relayAddresses;
@property (nonatomic, assign, readonly) BOOL fastOnly;
@property (nonatomic, assign, readonly) NSUInteger connectedRelays;
@property (nonatomic, assign, readonly) NSUInteger settlingRelays;
@property (nonatomic, assign, readonly) NSUInteger restingRelays;
@end

// The values of OCTBootstrapPlanner.h.
typedef NS_ENUM(NSInteger, OCTBootstrapFamilies) {
    OCTBootstrapFamiliesOnlyV4,
    OCTBootstrapFamiliesBoth,
    OCTBootstrapFamiliesOnlyV6,
    OCTBootstrapFamiliesProxied,
};

@interface OCTBootstrapPlanner : NSObject
+ (NSArray *)nodesFromJSONData:(NSData *)data;
+ (NSString *)canonicalIPLiteral:(NSString *)host;
+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval unit:(double)unit;
+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval;
- (OCTBootstrapPass *)planPassWithNodes:(NSArray *)nodes
                           relaysReport:(NSString *)report
                                     at:(NSTimeInterval)now
                               fastOnly:(BOOL)fastOnly
                               families:(OCTBootstrapFamilies)families
                                 online:(BOOL)online;
- (void)forgetFailures;
- (void)startOverOnNewNetwork:(BOOL)newNetwork NS_SWIFT_NAME(startOver(onNewNetwork:));
// iOS return to the network (rule 67): for 15 s from `now` a pass plans as offline, whatever our node's status.
- (void)doubtConnectedRelaysAt:(NSTimeInterval)now NS_SWIFT_NAME(doubtConnectedRelays(at:));
// Wave 2 (C2): the relays toxcore dropped for stalling, by their keys, unless the passes started over meanwhile.
- (NSUInteger)startOvers;
- (void)dropped:(nonnull NSArray<NSString *> *)keys
             ofNodes:(nonnull NSArray *)nodes
                  at:(NSTimeInterval)now
    startOversBefore:(NSUInteger)startOversBefore;
+ (nonnull NSArray *)relayDiagnosticsInReport:(nullable NSString *)report nodes:(nonnull NSArray *)nodes;
@end

// RU wave 1: when tox_iterate runs, as OCTTox keeps it for the log of a push wake (OCTTox.m).
@interface OCTToxIterateClock : NSObject
- (void)iterateAt:(NSTimeInterval)clock uptime:(NSTimeInterval)uptime NS_SWIFT_NAME(iterate(at:uptime:));
- (OCTToxIterateTimes)timesAt:(NSTimeInterval)clock NS_SWIFT_NAME(times(at:));
@end

// RU wave 1 (C10): the passes "Copy diagnostics" keeps, and how one is made. The arrays are untyped, as the
// planner's: the test bundle has a copy of objcTox of its own, and an array typed by one of its classes fails to
// bridge ("Expected OCTBootstrapRelayDiagnostics but found OCTBootstrapRelayDiagnostics").
@interface OCTBootstrapPassDiagnostics (Testing)
- (nonnull instancetype)initWithDate:(nonnull NSDate *)date
                               clock:(NSTimeInterval)clock
                            fastOnly:(BOOL)fastOnly
                                took:(NSTimeInterval)took
                         udpAccepted:(NSUInteger)udpAccepted
                            udpTotal:(NSUInteger)udpTotal
                         relaysAdded:(NSUInteger)relaysAdded
                           connected:(NSUInteger)connected
                            settling:(NSUInteger)settling
                             resting:(NSUInteger)resting;
@end

@interface OCTBootstrapPassLog : NSObject
@property (class, nonatomic, readonly) NSUInteger capacity;
- (void)recordPass:(nonnull OCTBootstrapPassDiagnostics *)pass;
- (nonnull NSArray *)passes;
@end

// KHANDAQ (wave 2, C2): objcTox's bootstrap submanager, declared here so the tests can run its passes and start overs
// on a stand-in for toxcore (its dataSource and nodes set by key), and toxcore's drop as OCTTox makes it
// (OCTTox+Private.h), so a test can stand in for toxcore under dropStalledTCPRelays. objcTox is unchanged by these
// declarations.
@interface OCTSubmanagerBootstrapImpl : NSObject <OCTSubmanagerBootstrap>
- (void)configure;
@end

// KHANDAQ (NET-04, docs/NETWORK.md rule 7): the address families of a pass, from toxcore's socket (Use IPv6) and the
// path. objcTox is unchanged by this declaration.
@interface OCTSubmanagerBootstrapImpl (NetworkSwitches)
+ (OCTBootstrapFamilies)familiesWithIPv6:(BOOL)ipv6Enabled
                                 proxied:(BOOL)proxied
                            ipv6OnlyPath:(BOOL)ipv6OnlyPath
                              globalIPv6:(BOOL)globalIPv6
    NS_SWIFT_NAME(families(ipv6:proxied:ipv6OnlyPath:globalIPv6:));
@end

@interface OCTTox (StalledRelaysTesting)
- (uint32_t)dropStalledTCPRelaysIntoKeys:(nonnull uint8_t *)keys room:(uint32_t)room
    NS_SWIFT_NAME(dropStalledTCPRelays(intoKeys:room:));
@end

// KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 55, 57 and 58): the save without the nodes of the last run, the
// lookups of the names of a person's own nodes (on a queue and a lookup of the tests', handed to the bootstrap
// submanager by key, nameResolver) and the passes in a row a relay did not answer, declared here so the tests can run
// them on the shared vectors and on a stand-in for toxcore. objcTox is unchanged by these declarations.
@interface OCTToxSaveSections : NSObject
@property (class, nonatomic, readonly, nonnull) NSArray<NSNumber *> *networkTypes;
+ (nullable NSData *)dataWithoutNetworkSections:(nullable NSData *)data parsed:(nullable BOOL *)parsed
    NS_SWIFT_NAME(withoutNetworkSections(_:parsed:));
@end

@interface OCTBootstrapNameResolver : NSObject
@property (class, nonatomic, readonly) NSTimeInterval freshTime;
- (nonnull instancetype)initWithQueue:(nonnull dispatch_queue_t)queue
                               lookup:(NSArray<NSString *> *_Nonnull (^_Nonnull)(NSString *_Nonnull name))lookup;
- (nonnull NSArray<NSString *> *)addressesOfName:(nonnull NSString *)name at:(NSTimeInterval)now lookUp:(BOOL)lookUp
    NS_SWIFT_NAME(addresses(ofName:at:lookUp:));
- (OCTOwnNodeLookup)lookupOfName:(nonnull NSString *)name NS_SWIFT_NAME(lookup(ofName:));
- (void)forget;
@end

@interface OCTBootstrapPlanner (OwnNodes)
- (NSUInteger)unansweredPassesOfKey:(nonnull NSString *)key NS_SWIFT_NAME(unansweredPasses(ofKey:));
@end

// KHANDAQ (#48 packet copies): a copy of a group custom packet that toxcore hands over again, after a restart too:
// the times of the reactions, the offers answered here, and the texts the history brings again
// (GroupPacketCopiesTests). objcTox is unchanged by these declarations.
@interface OCTSubmanagerGroupsImpl (PacketCopies)
- (void)handleGroupContactPacket:(nonnull NSData *)data groupNumber:(OCTToxGroupNumber)groupNumber peerId:(uint32_t)peerId;
// KHANDAQ (SEC-08): the answer of a contact to our question about a member (packet 162 of why 04 or 05).
- (void)contact:(nonnull NSString *)contactKey answeredSubject:(nonnull NSData *)subject yes:(BOOL)yes
    NS_SWIFT_NAME(contact(_:answeredSubject:yes:));
// KHANDAQ (SEC-08): our answer to a contact's question about a member (packet 162 of why 03).
- (void)answerMemberQuestion:(nonnull NSData *)subject ofContact:(nonnull NSString *)contactKey
                friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(answerMemberQuestion(_:ofContact:friendNumber:));
// KHANDAQ (SEC-08): toxcore's word that a contact's friend connection changed: their claims are asked about.
- (void)friendConnectionStatusChangeNotification:(nonnull NSNotification *)notification
    NS_SWIFT_NAME(friendConnectionStatusChange(_:));
// KHANDAQ (GRP-21): our key in a group, as every way the submanager learns it notes it.
- (void)noteOwnGroupKey:(nullable NSString *)selfKeyHex forChatIdHex:(nullable NSString *)chatIdHex inChat:(nullable OCTChat *)chat
    NS_SWIFT_NAME(noteOwnGroupKey(_:forChatIdHex:inChat:));
- (uint32_t)nextGroupReactionTimeForMessageKey:(nonnull NSString *)messageKey now:(uint32_t)now
    NS_SWIFT_NAME(nextGroupReactionTime(forMessageKey:now:));
+ (uint32_t)nextGroupReactionTimeAfter:(uint32_t)sentBefore now:(uint32_t)now NS_SWIFT_NAME(nextGroupReactionTime(after:now:));
@end

@interface OCTGroupContactStore (PacketCopies)
- (void)markOfferAnsweredFromMember:(nonnull NSString *)memberPublicKeyHex
                            inGroup:(nonnull NSString *)groupChatIdHex
                           nonceHex:(nonnull NSString *)nonceHex
                                 at:(NSTimeInterval)now
    NS_SWIFT_NAME(markOfferAnswered(fromMember:inGroup:nonceHex:at:));
- (BOOL)isOfferAnsweredFromMember:(nonnull NSString *)memberPublicKeyHex
                          inGroup:(nonnull NSString *)groupChatIdHex
                         nonceHex:(nonnull NSString *)nonceHex
    NS_SWIFT_NAME(isOfferAnswered(fromMember:inGroup:nonceHex:));
- (nullable NSObject *)incomingOfferFromContact:(nonnull NSString *)contactPublicKeyHex NS_SWIFT_NAME(incomingOffer(fromContact:));
- (nullable OCTGroupContactLink *)linkForMember:(nonnull NSString *)memberPublicKeyHex inGroup:(nonnull NSString *)groupChatIdHex
    NS_SWIFT_NAME(link(forMember:inGroup:));
@end

@interface OCTRealmManager (PacketCopies)
- (nonnull NSDictionary<NSString *, NSString *> *)ngcValuesWithKeyPrefix:(nonnull NSString *)prefix;
@end

// KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): the claims of the exchange and their proof, as objcTox keeps them
// (GroupMemberProofTests). objcTox is unchanged by these declarations.
@interface OCTGroupContactClaim : NSObject
@property (nonatomic, copy, readonly, nonnull) NSString *groupChatIdHex;
@property (nonatomic, copy, readonly, nonnull) NSString *memberPublicKeyHex;
@property (nonatomic, copy, readonly, nonnull) NSString *contactPublicKeyHex;
@property (nonatomic, copy, readonly, nullable) NSString *contactAddressHex;
@property (nonatomic, copy, readonly, nonnull) NSString *memberName;
@property (nonatomic, copy, readonly, nonnull) NSString *nonceHex;
@property (nonatomic, assign, readonly) BOOL acceptWaits;
@property (nonatomic, assign, readonly) BOOL madeByExchange;
@property (nonatomic, assign, readonly) NSTimeInterval since;
@property (nonatomic, assign, readonly) BOOL confirmed;
@property (nonatomic, copy, readonly, nonnull) NSString *selfKeyHex;
- (nonnull instancetype)initWithGroupChatIdHex:(nonnull NSString *)groupChatIdHex
                            memberPublicKeyHex:(nonnull NSString *)memberPublicKeyHex
                           contactPublicKeyHex:(nonnull NSString *)contactPublicKeyHex
                             contactAddressHex:(nullable NSString *)contactAddressHex
                                    memberName:(nonnull NSString *)memberName
                                      nonceHex:(nonnull NSString *)nonceHex
                                   acceptWaits:(BOOL)acceptWaits
                                madeByExchange:(BOOL)madeByExchange
                                         since:(NSTimeInterval)since
                                     confirmed:(BOOL)confirmed
                                    selfKeyHex:(nonnull NSString *)selfKeyHex;
@end

@interface OCTGroupContactStore (MemberProof)
- (nonnull NSDictionary<NSString *, NSString *> *)contactKeysByMemberInGroup:(nonnull NSString *)groupChatIdHex
    NS_SWIFT_NAME(contactKeysByMember(inGroup:));
- (nonnull NSDictionary<NSString *, NSArray<NSString *> *> *)membersByGroupForContact:(nonnull NSString *)contactPublicKeyHex
    NS_SWIFT_NAME(membersByGroup(forContact:));
- (BOOL)saveClaim:(nonnull OCTGroupContactClaim *)claim at:(NSTimeInterval)now NS_SWIFT_NAME(save(_:at:));
- (nonnull NSArray<OCTGroupContactClaim *> *)claimsOfContact:(nonnull NSString *)contactPublicKeyHex
    NS_SWIFT_NAME(claims(ofContact:));
- (nonnull NSArray<OCTGroupContactClaim *> *)linksInGroup:(nonnull NSString *)groupChatIdHex NS_SWIFT_NAME(links(inGroup:));
- (void)confirmClaim:(nonnull OCTGroupContactClaim *)claim selfKeyHex:(nullable NSString *)selfKeyHex
    NS_SWIFT_NAME(confirm(_:selfKeyHex:));
- (void)dropClaimForMember:(nonnull NSString *)memberPublicKeyHex inGroup:(nonnull NSString *)groupChatIdHex
    NS_SWIFT_NAME(dropClaim(forMember:inGroup:));
- (void)pruneClaimsAt:(NSTimeInterval)now NS_SWIFT_NAME(pruneClaims(at:));
- (void)removeClaimsOfContact:(nonnull NSString *)contactPublicKeyHex NS_SWIFT_NAME(removeClaims(ofContact:));
- (void)noteDenialOfMember:(nonnull NSString *)memberPublicKeyHex
                   inGroup:(nonnull NSString *)groupChatIdHex
                 byContact:(nonnull NSString *)contactPublicKeyHex
                        at:(NSTimeInterval)now NS_SWIFT_NAME(noteDenial(ofMember:inGroup:byContact:at:));
- (NSTimeInterval)deniedAgoOfMember:(nonnull NSString *)memberPublicKeyHex
                            inGroup:(nonnull NSString *)groupChatIdHex
                          byContact:(nonnull NSString *)contactPublicKeyHex
                                 at:(NSTimeInterval)now NS_SWIFT_NAME(deniedAgo(ofMember:inGroup:byContact:at:));
@end

// KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): our record of an invitation of a contact to a group
// and the offer to a contact (63) it starts, as objcTox keeps them (GroupPacketCopiesTests). objcTox is unchanged by
// these declarations.
@interface OCTGroupContactPendingOffer (OfferToContact)
@property (nonatomic, assign, readonly) BOOL silent;
@property (nonatomic, copy, readonly, nonnull) NSString *invitedContactPublicKeyHex;
@property (nonatomic, assign, readonly) OCTGroupContactPacketKind kind;
- (nonnull instancetype)initWithGroupChatIdHex:(nonnull NSString *)groupChatIdHex
                            memberPublicKeyHex:(nonnull NSString *)memberPublicKeyHex
                                    memberName:(nonnull NSString *)memberName
                                      nonceHex:(nonnull NSString *)nonceHex
                                        sentAt:(NSTimeInterval)sentAt
                                       waiting:(BOOL)waiting
                                        silent:(BOOL)silent
                    invitedContactPublicKeyHex:(nullable NSString *)invitedContactPublicKeyHex;
@end

@interface OCTSubmanagerFriendsImpl (OfferToContact)
- (void)tox:(nonnull id)tox friendRequestWithMessage:(nonnull NSString *)message publicKey:(nonnull NSString *)publicKey
    NS_SWIFT_NAME(receiveFriendRequest(tox:message:publicKey:));
@end

@interface OCTGroupContactStore (OfferToContact)
- (void)noteInvitationOfContact:(nonnull NSString *)contactPublicKeyHex
                        toGroup:(nonnull NSString *)groupChatIdHex
                             at:(NSTimeInterval)now NS_SWIFT_NAME(noteInvitation(ofContact:toGroup:at:));
- (BOOL)invitationOfContact:(nonnull NSString *)contactPublicKeyHex
                    toGroup:(nonnull NSString *)groupChatIdHex
                  invitedAt:(nullable NSTimeInterval *)invitedAt
    NS_SWIFT_NAME(invitation(ofContact:toGroup:invitedAt:));
@end

// KHANDAQ (PRF-02): the other ways the history of a group serves rows, which never serve a row a backup restored.
@interface OCTRealmManager (RestoredRows)
- (nonnull NSArray *)groupNewMemberHistoryRowsForGroupNumber:(uint32_t)groupNumber
                                                       since:(NSTimeInterval)since
                                              rowFromMessage:(id _Nullable (^ _Nonnull)(OCTMessageAbstract * _Nonnull message))rowBlock;
- (NSTimeInterval)oldestFirstHandGroupMessageDateForGroupNumber:(uint32_t)groupNumber;
- (nonnull NSArray<NSData *> *)groupHistoryPacketsForMessageWithUniqueIdentifier:(nonnull NSString *)uniqueIdentifier
                                                               packetsFromMessage:(NSArray<NSData *> * _Nonnull (^ _Nonnull)(OCTMessageAbstract * _Nonnull message))packetsBlock
    NS_SWIFT_NAME(historyPackets(ofMessage:packets:));
@end

#undef LOG_INFO
#undef LOG_DEBUG
#import "DDLog.h"
#import "DDASLLogger.h"
#import "DDTTYLogger.h"

#import <LNNotificationsUI/LNNotificationsUI.h>
#import <SDCAlertView/SDCAlertController.h>
#import <UITextView+Placeholder/UITextView+Placeholder.h>
#import <JGProgressHUD/JGProgressHUD.h>

// KHANDAQ (names, docs/NAMES.md §12.2): the receive path of a friend's name in objcTox, for the tests that feed it raw
// bytes: toxcore's callback itself and the decoding of the getters. objcTox is unchanged by these declarations.
struct Tox;
extern void friendNameCallback(struct Tox *_Nullable cTox, uint32_t friendNumber, const uint8_t *_Nullable cName, size_t length,
                               void *_Nullable userData);
extern NSString *_Nonnull OCTToxStringFromUTF8BytesLossy(const uint8_t *_Nullable bytes, size_t length);
// Task 28: toxcore's callback of a friend's typing, for the tests that feed it as toxcore calls it (TypingIndicatorTests).
extern void friendTypingCallback(struct Tox *_Nullable cTox, uint32_t friendNumber, bool isTyping, void *_Nullable userData);
// The submanagers that keep the profile's name and a contact's alias (docs/NAMES.md §3.3), made by the tests; objcTox is
// unchanged by these declarations.
@interface OCTSubmanagerUserImpl : NSObject
@end

@interface OCTSubmanagerObjectsImpl : NSObject
@end

// The name a file is stored and typed by (OCTFileTools.h, docs/NAMES.md §8). objcTox is unchanged by these declarations.
@interface OCTFileTools : NSObject
+ (nonnull NSString *)displaySafeFileName:(nullable NSString *)fileName;
+ (nonnull NSString *)createNewFilePathInDirectory:(nonnull NSString *)directory fileName:(nonnull NSString *)fileName;
+ (nonnull NSString *)createNewGroupFilePathInDirectory:(nonnull NSString *)directory
                                               fileName:(nonnull NSString *)fileName
                                             namesInUse:(nullable NSSet<NSString *> *)namesInUse;
@end

#import "ExceptionHandling.h"

#import "FBSnapshotTestCase.h"

// 10.12.2026 (audit M-01 on iOS, docs/GROUP-SETTINGS.md section 4, rule 9): a friend's request for an invitation (184),
// objcTox's own delegate method.
@interface OCTSubmanagerGroupsImpl (InviteRequest)
- (void)tox:(nullable OCTTox *)tox friendGroupInviteRequestFromFriendNumber:(OCTToxFriendNumber)friendNumber
 chatIdData:(nonnull NSData *)chatIdData;
@end

// 10.12.2026 (parity GRP-05, docs/GROUP-SETTINGS.md section 4): the runs of refusals as objcTox keeps them, from their own
// header (Foundation only), and the submanager's part: a refusal (objcTox's own delegate method) and the retry.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupJoinRefusals.h"

@interface OCTSubmanagerGroupsImpl (JoinRefusals)
@property (nonatomic, strong, readonly, nonnull) OCTGroupJoinRefusals *groupJoinRefusals;
- (void)retryRefusedGroupsAtMs:(int64_t)nowMs;
- (void)tox:(nullable OCTTox *)tox groupJoinFail:(OCTToxGroupJoinFail)failType groupNumber:(OCTToxGroupNumber)groupNumber;
@end

// 11.12.2026 (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 8 and 9): the steps of an invitation as objcTox runs them,
// from their own header (Foundation only).
#import <objcTox/OCTGroupPasswordJoin.h>

// 12.12.2026 (X-3, docs/GROUP-SETTINGS.md sections 7 and 8): the chat of a group by its chat id, the peers toxcore lists
// as objcTox stores them and one of them, and a write of a row, as objcTox makes them.
#import <objcTox/OCTGroupPeer.h>

@interface OCTRealmManager (GroupLeaveSyncMute)
- (nullable OCTChat *)chatWithGroupChatIdHex:(nonnull NSString *)chatIdHex;
- (BOOL)storeGroupPeers:(nonnull NSArray<NSDictionary *> *)entries
                forChat:(nonnull OCTChat *)chat
              peerCount:(int32_t)peerCount
                 seenAt:(NSTimeInterval)dateInterval;
- (nullable OCTGroupPeer *)groupPeerForChat:(nonnull OCTChat *)chat peerId:(uint32_t)peerId;
- (void)updateObject:(nonnull OCTObject *)object withBlock:(void (^_Nonnull)(id _Nonnull theObject))updateBlock;
@end

// 17.12.2026 (GRP-25, docs/GROUP-PHOTO.md): the photo of a group: its rules, the runtime over them from its own header
// (Foundation only), and what of them the submanager and the realm manager hold: the store of rule 29 and its write
// (GroupPhotoStoreTests). objcTox is unchanged by these declarations.
#import <objcTox/OCTGroupPhoto.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupPhotos.h"
// KHANDAQ (W6, 17.12.2026): the group call's camera and the choice of whose video shows (GroupVideoPanelTests).
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupLiveVideo.h"

@interface OCTSubmanagerGroupsImpl (GroupPhoto)
@property (nonatomic, strong, nonnull) OCTGroupPhotos *groupPhotos;
- (nullable OCTGroupPhotoState *)groupPhotoStateOfChatId:(nonnull NSString *)chatId NS_SWIFT_NAME(groupPhotoState(chatId:));
- (nullable NSData *)groupPhotoJpegOfChatId:(nonnull NSString *)chatId NS_SWIFT_NAME(groupPhotoJpeg(chatId:));
- (BOOL)groupPhotoPutState:(nonnull OCTGroupPhotoState *)state
                      jpeg:(nullable NSData *)jpeg
                    chatId:(nonnull NSString *)chatId NS_SWIFT_NAME(groupPhotoPut(state:jpeg:chatId:));
- (int64_t)groupPhotoGroupNumberOfChatId:(nonnull NSString *)chatId NS_SWIFT_NAME(groupPhotoGroupNumber(chatId:));
@end

@interface OCTRealmManager (GroupPhoto)
- (BOOL)setGroupPhotoSetAt:(uint64_t)setAt
                      size:(uint32_t)size
                      hash:(nonnull NSData *)hash
                      jpeg:(nullable NSData *)jpeg
                   forChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(setGroupPhoto(setAt:size:hash:jpeg:for:));
@end

// 22.12.2026 (PRS-02, docs/DESIGN-online-badge.md 12.1 to 12.9): who sees that we are online as objcTox keeps and sends
// it: the packets and the setting of the profile (OCTOnlineSeen), the senders of the requests and what is kept of
// members, declared here as their own header (OCTOnlineSeenSenders.h) has them; the request to a member who joined; and
// the rows of contacts and members that say who asks (OnlineSeenVectorsTests). objcTox is unchanged by these
// declarations.
#import <objcTox/OCTOnlineSeen.h>

@interface OCTOnlineSeenContacts : NSObject
- (nonnull instancetype)initWithRealmManager:(nonnull OCTRealmManager *)realmManager
                                        send:(BOOL (^_Nonnull)(OCTToxFriendNumber friendNumber, NSData *_Nonnull packet))send
                                   connected:(BOOL (^_Nonnull)(OCTToxFriendNumber friendNumber))connected;
@property (copy, nonatomic, nonnull) void (^schedule)(NSTimeInterval delay, dispatch_block_t _Nonnull block);
- (void)linkOf:(OCTToxFriendNumber)friendNumber
     movedFrom:(OCTToxConnectionStatus)before
            to:(OCTToxConnectionStatus)after NS_SWIFT_NAME(link(of:movedFrom:to:));
- (void)settingChangedFrom:(nonnull NSString *)before
                        to:(nonnull NSString *)after
                    online:(nonnull NSArray<NSNumber *> *)online NS_SWIFT_NAME(settingChanged(from:to:online:));
- (BOOL)waitsFor:(OCTToxFriendNumber)friendNumber NS_SWIFT_NAME(waits(for:));
@end

@interface OCTOnlineSeenMembers : NSObject
- (nonnull instancetype)initWithRealmManager:(nonnull OCTRealmManager *)realmManager;
- (nullable NSData *)packetForJoinAsObserver:(BOOL)observer NS_SWIFT_NAME(packetForJoin(asObserver:));
- (nullable NSData *)groupPacketForChangeFrom:(nonnull NSString *)before
                                           to:(nonnull NSString *)after
                                     observer:(BOOL)observer NS_SWIFT_NAME(groupPacketForChange(from:to:observer:));
- (BOOL)memberWithKey:(nonnull NSString *)publicKeyHex
               inChat:(nonnull NSString *)chatUniqueIdentifier
                 asks:(BOOL)asks NS_SWIFT_NAME(member(key:chat:asks:));
- (BOOL)rowsWrittenInChat:(nonnull NSString *)chatUniqueIdentifier NS_SWIFT_NAME(rowsWritten(chat:));
- (void)memberWithKey:(nonnull NSString *)publicKeyHex
         goneFromChat:(nonnull NSString *)chatUniqueIdentifier NS_SWIFT_NAME(member(key:goneFrom:));
- (BOOL)memberWithKeyAsks:(nonnull NSString *)publicKeyHex
                   inChat:(nonnull NSString *)chatUniqueIdentifier NS_SWIFT_NAME(memberAsks(key:chat:));
- (BOOL)memberWithKeyWaits:(nonnull NSString *)publicKeyHex
                    inChat:(nonnull NSString *)chatUniqueIdentifier NS_SWIFT_NAME(memberWaits(key:chat:));
@end

@interface OCTSubmanagerGroupsImpl (OnlineSeen)
// What goes to members and what each member asked, made at its first use.
- (nonnull OCTOnlineSeenMembers *)onlineSeenMembers;
- (void)sendOnlineSeenToPeerId:(uint32_t)peerId groupNumber:(OCTToxGroupNumber)groupNumber
    NS_SWIFT_NAME(sendOnlineSeen(toPeerId:groupNumber:));
// A role given, as toxcore's callback of moderation hands it over: nothing of who sees us goes with it (12.2).
- (void)tox:(nullable id)tox groupModerationWithGroupNumber:(OCTToxGroupNumber)groupNumber
 sourcePeerId:(uint32_t)sourcePeerId
 targetPeerId:(uint32_t)targetPeerId
        event:(OCTToxGroupModEvent)event;
@end

@interface OCTRealmManager (OnlineSeen)
- (nullable NSNumber *)groupMemberHidesOnlineForChatUniqueIdentifier:(nonnull NSString *)chatUniqueIdentifier
                                                         publicKeyHex:(nonnull NSString *)publicKeyHex
    NS_SWIFT_NAME(groupMemberHidesOnline(chat:key:));
- (BOOL)setGroupMemberHidesOnline:(BOOL)hidesOnline
          forChatUniqueIdentifier:(nonnull NSString *)chatUniqueIdentifier
                     publicKeyHex:(nonnull NSString *)publicKeyHex NS_SWIFT_NAME(setGroupMemberHidesOnline(_:chat:key:));
- (nullable OCTFriend *)friendWithPublicKey:(nonnull NSString *)publicKey NS_SWIFT_NAME(friend(publicKey:));
@end

// The request of a contact as the receive path hands it over (OCTToxDelegate), and the start of a session, which reads
// the contacts toxcore has and their links: OnlineSeenVectorsTests runs the first seconds after a start through it.
@interface OCTSubmanagerFriendsImpl (OnlineSeen)
- (void)tox:(nonnull id)tox friendHidesOnline:(BOOL)hidesOnline friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendHidesOnline(tox:hidesOnline:friendNumber:));
- (void)configure;
// The sender of packet 163, made at its first use: a test hands its retries to a schedule of its own.
- (nonnull OCTOnlineSeenContacts *)onlineSeenContacts;
@end

// Task 48 (ProfileMemoryTests): what toxcore tells of a contact again at each of their connections.
@interface OCTSubmanagerFriendsImpl (ProfileMemory)
- (void)tox:(nonnull id)tox friendNameUpdate:(nonnull NSString *)name friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendNameChanged(tox:name:friendNumber:));
- (void)tox:(nonnull id)tox friendStatusMessageUpdate:(nonnull NSString *)statusMessage friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendStatusMessageChanged(tox:statusMessage:friendNumber:));
- (void)tox:(nonnull id)tox friendStatusUpdate:(OCTToxUserStatus)status friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendStatusChanged(tox:status:friendNumber:));
- (void)tox:(nonnull id)tox friendIsTypingUpdate:(BOOL)isTyping friendNumber:(OCTToxFriendNumber)friendNumber
    NS_SWIFT_NAME(friendTypingChanged(tox:isTyping:friendNumber:));
@end

// 23.12.2026 (GRP-31, docs/GROUP-HIDDEN-LIST.md): a group's hidden member list: its rules and the runtime over them, from
// its own header (Foundation only), which GroupHiddenListRuntimeTests runs over a platform of its own. objcTox is
// unchanged by these declarations.
#import <objcTox/OCTGroupHiddenList.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupHiddenLists.h"

// 23.12.2026 (GRP-27, DESIGN-ngc-signed-history-sync.md section 11): another member's text with its author's signature:
// the packet and the signatures that wait (OCTGroupLiveSignature.h), what the groups submanager keeps of them and
// writes, and the server of the history for new members, which sends them (GroupLiveSignatureTests). objcTox is
// unchanged by these declarations.
#import <objcTox/OCTGroupLiveSignature.h>
@interface OCTSubmanagerGroupsImpl (LiveSignature)
@property (nonatomic, strong, readonly, nullable) OCTGroupLiveSignature *liveSignatures;
- (void)writeKeptLiveSignatures;
- (void)setupNewMemberHistoryIfNeeded;
@property (nonatomic, strong, readonly, nullable) OCTNewMemberHistoryServer *memberHistoryServer;
@end

// 23.12.2026 (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): the signed history the groups submanager
// sets up at its start, which says whether a row of the history names its author, and the proof of such a text by its
// author's live copy, as a live text from the author's peer gives it (ContactIdTests). objcTox is unchanged by these
// declarations.
@interface OCTSubmanagerGroupsImpl (RowsNobodyConfirmed)
- (void)setupSignedHistoryIfNeeded;
- (void)proveRelayedGroupTextInChat:(nonnull OCTChat *)chat
                          messageId:(uint32_t)messageId
                               text:(nonnull NSString *)text
                       authorKeyHex:(nullable NSString *)authorKeyHex
    NS_SWIFT_NAME(proveRelayedGroupText(in:messageId:text:authorKeyHex:));
@end

// 23.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12): a member's file in the history before its bytes:
// what its author signs (OCTGroupFileSignature.h) and its record, 02 53 (OCTGroupFileRecord.h), which
// GroupFileSignatureTests, GroupFileRecordTests and GroupFileRecordClientTests run. objcTox is unchanged by these
// declarations.
#import <objcTox/OCTGroupFileSignature.h>
#import <objcTox/OCTGroupFileRecord.h>

// 24.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): the request to a member that holds
// another member's file (02 54, OCTGroupFileHolderRequest.h), where the bytes of a row of the history come from
// (OCTGroupFileSources.h) and what a member that holds a file answers (OCTGroupFileHolderServe.h), from their own headers
// (Foundation only), which GroupFileHolderTests and GroupFileSourcesTests run. objcTox is unchanged by these declarations.
#import <objcTox/OCTGroupFileHolderRequest.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupFileSources.h"
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupFileHolderServe.h"

// 27.12.2026 (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the realm manager's write of a member's
// file that came whole into its row (OCTRealmManager.h), which GroupFileRecordClientTests calls for a row kept back
// whose file comes by another way than its transfer. objcTox is unchanged by this declaration.
@interface OCTRealmManager (GroupFileCameWhole)
- (BOOL)markGroupIncomingFileReadyInChat:(nonnull OCTChat *)chat
                               msgIdHash:(nonnull NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(nullable NSString *)senderPubkey
                                fileName:(nonnull NSString *)fileName
                                filePath:(nonnull NSString *)filePath
                                fileSize:(uint64_t)fileSize
    NS_SWIFT_NAME(markGroupIncomingFileReady(in:msgIdHash:peerId:senderPubkey:fileName:filePath:fileSize:));
@end

// 23.12.2026 (docs/NETWORK.md C6, GRP-32): the rules of the long catch-up of a group's history
// (OCTNgcHistoryCatchUp.h), which GroupLongCatchUpTests runs; what the profile reads for a long part and for the client
// that asks (GroupLongCatchUpTests, GroupLiveSignatureTests); and that client in the history sync, which is its device.
// objcTox is unchanged by these declarations.
#import <objcTox/OCTNgcHistoryCatchUp.h>
@interface OCTRealmManager (LongCatchUp)
- (NSUInteger)groupHistoryLongPartForGroupNumber:(uint32_t)groupNumber
                                            part:(nonnull OCTNgcHistoryLongPart *)part
                                  rowFromMessage:(BOOL (^_Nonnull)(OCTMessageAbstract *_Nonnull message))rowBlock
    NS_SWIFT_NAME(groupHistoryLongPart(groupNumber:part:rowFromMessage:));
- (NSTimeInterval)groupMemberFirstSeenDateIntervalForChat:(nonnull OCTChat *)chat
                                               publicKeyHex:(nullable NSString *)publicKeyHex
    NS_SWIFT_NAME(groupMemberFirstSeen(chat:key:));
- (NSTimeInterval)groupNewestHistoryRowDateIntervalForGroupNumber:(uint32_t)groupNumber
    NS_SWIFT_NAME(groupNewestHistoryRow(groupNumber:));
@end
@interface OCTNgcGroupHistSync (LongCatchUp) <OCTNgcHistoryCatchUpDevice>
@property (nonatomic, strong, nullable) OCTNgcHistoryCatchUpClient *catchUp;
@property (nonatomic, copy, nullable) NSTimeInterval (^newestHistoryRowBlock)(uint32_t groupNumber);
@property (nonatomic, copy, nullable) NSArray<NSString *> *_Nonnull (^onlineMemberKeysBlock)(uint32_t groupNumber);
@end
// 27.12.2026 (docs/NETWORK.md rule 74, GRP-36): the first sight of a member forgotten with its row kept, and a member
// noted seen at an exit that is no leave, as objcTox writes them (GroupLongCatchUpTests). objcTox is unchanged by these
// declarations.
@interface OCTRealmManager (PrivateCatchUp)
- (void)forgetGroupMemberFirstSeenWithPublicKeyHex:(nullable NSString *)publicKeyHex forChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(forgetGroupMemberFirstSeen(key:chat:));
- (void)noteGroupMemberSeenWithPublicKeyHex:(nullable NSString *)publicKeyHex
                                    forChat:(nonnull OCTChat *)chat
                                         at:(NSTimeInterval)dateInterval
    NS_SWIFT_NAME(noteGroupMemberSeen(key:chat:at:));
@end
// 28.12.2026 (task 50, MSG-44, docs/NETWORK.md rule 74): the private part of the long catch-up of a private group, as
// the sync makes it for the member of the key `askerPubHex`, each packet with its row (GroupWholeServeTests). objcTox
// is unchanged by these declarations.
@interface OCTNgcGroupHistSync (PrivatePart)
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *_Nonnull
    (^historyPrivatePartPacketsForGroupBlock)(uint32_t groupNumber, NSString *_Nonnull askerPubHex, uint64_t since,
                                              NSTimeInterval now);
@end

// 25.12.2026 (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the map of a whole (OCTGroupWholeMap.h), which
// LongTextVectorsTests holds against the reference and GroupTextWholesTests reads off the wire, and the signature of a
// pre-image by a key of the reference (OCTNgcHistSig.h, Foundation only). objcTox is unchanged by these declarations.
#import <objcTox/OCTGroupWholeMap.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcHistSig.h"

// 24.12.2026 (GRP-16, docs/DESIGN-group-topics.md 12.2 and 12.8): the rules of the topics of a group, where a row of a
// group stands as it is stored and the times kept of the rows of a group with topics, from their own headers, which the
// ForumTopic tests run; and the adds of a row of a group the declarations above leave out (ForumTopicStoreTests).
// objcTox is unchanged by these declarations.
#import <objcTox/OCTForumTopicRules.h>
#import <objcTox/OCTForumTopicPlaces.h>
#import <objcTox/OCTForumTopicDated.h>
@interface OCTRealmManager (ForumTopics)
// Task 50 (MSG-44): the writes of the rows of ours, a text as its messages, a caption and the parts of a text that
// waited whole, each in a write of its own (ForumTopicStoreTests).
- (nonnull NSArray<OCTMessageAbstract *> *)addOwnGroupTexts:(nonnull NSArray<NSString *> *)texts
                                                       type:(OCTToxMessageType)type
                                                       chat:(nonnull OCTChat *)chat
                                                 messageIds:(nonnull NSArray<NSNumber *> *)messageIds
                                                    firstMs:(int64_t)firstMs;
- (nonnull NSArray<OCTMessageAbstract *> *)addOwnGroupCaptionTexts:(nonnull NSArray<NSString *> *)texts
                                                              chat:(nonnull OCTChat *)chat
                                                           firstMs:(int64_t)firstMs;
- (nonnull NSArray<OCTMessageAbstract *> *)splitGroupPendingMessage:(nonnull OCTMessageAbstract *)message
                                                          intoParts:(nonnull NSArray<NSString *> *)parts
                                                         messageIds:(nonnull NSArray<NSNumber *> *)messageIds
                                                               chat:(nonnull OCTChat *)chat;
- (nonnull OCTMessageAbstract *)addGroupMessageWithText:(nonnull NSString *)text
                                                   type:(OCTToxMessageType)type
                                                   chat:(nonnull OCTChat *)chat
                                                 peerId:(uint32_t)peerId
                                               peerName:(nullable NSString *)peerName
                                              messageId:(OCTToxMessageId)messageId
                                           authorKeyHex:(nullable NSString *)authorKeyHex;
- (nonnull OCTMessageAbstract *)addGroupSyncedMessageWithText:(nonnull NSString *)text
                                                         type:(OCTToxMessageType)type
                                                         chat:(nonnull OCTChat *)chat
                                                       peerId:(uint32_t)peerId
                                                     peerName:(nullable NSString *)peerName
                                              senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                    messageId:(OCTToxMessageId)messageId
                                                 dateInterval:(NSTimeInterval)dateInterval
                                             relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex;
- (nonnull OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(nonnull NSString *)fileName
                                                         fileSize:(uint64_t)fileSize
                                                         filePath:(nonnull NSString *)filePath
                                                         fileType:(OCTMessageFileType)fileType
                                                             chat:(nonnull OCTChat *)chat
                                                           peerId:(uint32_t)peerId
                                                         peerName:(nullable NSString *)peerName
                                                  senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                          fileUTI:(nullable NSString *)fileUTI
                                               groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                                                     dateInterval:(NSTimeInterval)dateInterval
                                                 relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex;
- (nonnull OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(nonnull NSString *)fileName
                                                         fileSize:(uint64_t)fileSize
                                                         filePath:(nonnull NSString *)filePath
                                                         fileType:(OCTMessageFileType)fileType
                                                             chat:(nonnull OCTChat *)chat
                                                           peerId:(uint32_t)peerId
                                                         peerName:(nullable NSString *)peerName
                                                  senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                          fileUTI:(nullable NSString *)fileUTI
                                               groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                                                     dateInterval:(NSTimeInterval)dateInterval
                                                 relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex
                                                        fileBlock:(nullable void (^)(OCTMessageFile *_Nonnull file))fileBlock
    NS_SWIFT_NAME(addGroupSyncedMessage(withFileName:fileSize:filePath:fileType:chat:peerId:peerName:senderPubkeyHex:fileUTI:groupMsgIdHashHex:dateInterval:relayerPubkeyHex:fileBlock:));
- (nonnull OCTMessageAbstract *)addGroupOwnRelayedMessageWithText:(nonnull NSString *)text
                                                             type:(OCTToxMessageType)type
                                                             chat:(nonnull OCTChat *)chat
                                                  authorPubkeyHex:(nonnull NSString *)authorPubkeyHex
                                                        messageId:(OCTToxMessageId)messageId
                                                     dateInterval:(NSTimeInterval)dateInterval;
- (nullable OCTMessageAbstract *)addGroupSystemMessageWithText:(nonnull NSString *)text inChat:(nonnull OCTChat *)chat;
- (nonnull OCTMessageAbstract *)addAutoDeleteLineWithText:(nonnull NSString *)text
                                                  payload:(nonnull NSString *)payload
                                                   inChat:(nonnull OCTChat *)chat;
// GRP-16 on iOS: a copy of a text of ours that a member's history brought, made ours where it is (inbox #74), its
// times kept within their second as each add of a row of a group keeps them (ForumTopicStoreTests).
- (void)makeGroupSyncedMessageOwn:(null_unspecified OCTMessageAbstract *)message
                  authorPubkeyHex:(nonnull NSString *)authorPubkeyHex
                     dateInterval:(NSTimeInterval)dateInterval;
@end

// 25.12.2026 (GRP-16, docs/DESIGN-group-topics.md rule 9 of 12.3 and 12.5): the topics a device holds for a group, from
// their own headers: their rules, which ForumTopicListVectorTests runs against the vectors, the events of the rows of a
// group as they are stored (OCTForumTopics), and what the profile holds of them, through the realm manager
// (ForumTopicHeldTests); and the topics of the packets 02 71 offered together (12.6 and 12.7, ForumTopicListRuntimeTests).
// The topics read back and the outcomes of the packets are of the app's classes: the dictionary and the array are read
// as they come. objcTox is unchanged by these declarations.
#import <objcTox/OCTForumTopicListRules.h>
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTForumTopics.h"
@interface OCTRealmManager (ForumTopicsHeld)
- (nonnull NSDictionary *)forumTopicsHeldOfGroupId:(nullable NSString *)groupId;
- (nullable OCTForumTopicOffer *)offerForumTopic:(nonnull OCTForumTopicHeld *)topic
                                         topicId:(nonnull NSString *)topicId
                                         groupId:(nonnull NSString *)groupId
                                      markingRow:(nullable OCTMessageAbstract *)row;
- (nullable NSArray *)offerForumTopics:(nonnull NSArray<OCTForumTopicHeld *> *)topics
                              topicIds:(nonnull NSArray<NSString *> *)topicIds
                               groupId:(nonnull NSString *)groupId;
- (void)forgetForumTopicsOfGroupId:(nullable NSString *)groupId;
@end

// 26.12.2026 (task 50, MSG-44, docs/LONG-TEXTS.md 7.4, 7.6 and 7.9): the live path of the wholes of a group
// (OCTGroupWholeReceive.h), which GroupWholeReceiveTests runs with an app of the test's own; the rows of a whole as
// the profile binds and reads them, and the clock and the waits of the groups submanager (GroupWholeLiveTests).
// objcTox is unchanged by these declarations.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupWholeReceive.h"
@interface OCTRealmManager (GroupWholes)
- (BOOL)bindGroupWholeRows:(nonnull NSArray<NSString *> *)rows
                    inChat:(nonnull OCTChat *)chat
                    author:(nonnull NSString *)author
                     words:(nonnull NSString *)words
                       map:(nonnull NSData *)map NS_SWIFT_NAME(bindGroupWhole(rows:in:author:words:map:));
- (nonnull NSArray<OCTMessageAbstract *> *)groupWholeRowsOfFirst:(nonnull NSString *)first
                                                          inChat:(nonnull OCTChat *)chat
    NS_SWIFT_NAME(groupWholeRows(ofFirst:in:));
// The write of an edit of a part, which unbinds its whole with it (GroupWholeLogTests).
- (void)unbindGroupWholeOfMessage:(nonnull OCTMessageAbstract *)message
              thenUpdateWithBlock:(nonnull void (^)(OCTMessageAbstract *_Nonnull theMessage))updateBlock
    NS_SWIFT_NAME(unbindGroupWhole(of:thenUpdate:));
@end
@interface OCTSubmanagerGroupsImpl (GroupWholes)
- (int64_t)wholeNowMs NS_SWIFT_NAME(wholeNowMs());
- (void)wholeAfterMs:(int64_t)delayMs run:(nonnull dispatch_block_t)block NS_SWIFT_NAME(wholeAfter(ms:run:));
@end

// 27.12.2026 (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the wholes a member serves with the history
// (OCTGroupWholeRelayed.h), which GroupWholeRelayedTests and the runs of LongTextVectorsTests play with an app of the
// test's own. objcTox is unchanged by this declaration.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupWholeRelayed.h"

// 27.12.2026 (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.5): a whole of ours as the profile binds it, while a part
// waits and once none does, which GroupWholeServeTests serves with the history. objcTox is unchanged by these
// declarations.
@interface OCTRealmManager (GroupWholeServe)
- (void)bindOwnGroupWholeRows:(nonnull NSArray<OCTMessageAbstract *> *)rows
                          map:(nonnull NSData *)map NS_SWIFT_NAME(bindOwnGroupWhole(rows:map:));
- (void)completeOwnGroupWholeOfRow:(nonnull OCTMessageAbstract *)row NS_SWIFT_NAME(completeOwnGroupWhole(ofRow:));
@end

// 24.12.2026 (GRP-33, docs/GROUP-MODERATION.md): the rules of a group's moderation, from their own header (Foundation
// only), which GroupModerationVectorTests runs against every case of the vectors.
#import <objcTox/OCTGroupModeration.h>

// 24.12.2026 (GRP-33, docs/GROUP-MODERATION.md sections 5, 8 and 10): a group's moderation on this device, the runtime
// over the rules (OCTGroupModerations.h, Foundation only), which GroupModerationRuntimeTests runs over a platform of its
// own; the runtime of the groups submanager and the line the profile keeps with a group that removed or banned us
// (GroupModerationStoreTests). objcTox is unchanged by these declarations.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupModerations.h"
@interface OCTSubmanagerGroupsImpl (Moderation)
@property (nonatomic, strong, readonly, nonnull) OCTGroupModerations *groupModerations;
@end
@interface OCTRealmManager (Moderation)
- (nullable NSString *)groupOutLineForChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(groupOutLine(for:));
@end

// 24.12.2026 (GRP-33, docs/GROUP-MODERATION.md section 10.2 and rule 5): the founder's word on an admin's device
// (OCTGroupFounderWord.h, Foundation only), which GroupFounderWordTests runs over a platform of its own; the word of
// the groups submanager, which a friend's packets and member proof's answers reach (GroupFounderWordStoreTests); and
// who may give a member which role (GroupModeratorRoleTests). objcTox is unchanged by these declarations.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupFounderWord.h"
@interface OCTSubmanagerGroupsImpl (FounderWord)
@property (nonatomic, strong, readonly, nonnull) OCTGroupFounderWord *groupFounderWord;
- (void)tox:(nonnull id)tox friendFounderPacket:(nonnull NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber;
- (void)tox:(nonnull id)tox friendMemberProofPacket:(nonnull OCTGroupMemberProofPacket *)packet
    friendNumber:(OCTToxFriendNumber)friendNumber;
+ (BOOL)canSetPeerRole:(OCTToxGroupRole)newRole
              peerRole:(OCTToxGroupRole)peerRole
              selfRole:(OCTToxGroupRole)selfRole
            isSelfPeer:(BOOL)isSelfPeer NS_SWIFT_NAME(canSetPeerRole(_:peerRole:selfRole:isSelfPeer:));
@end

// 29.12.2026 (GRP-37, docs/LARGE-FILES.md 11.4): the fields of a group BEGIN as iOS reads them (OCTBeginCaption.h,
// Foundation only), which BeginCaptionFieldsTests runs against the vectors; the rows of a caption that came in them as
// the profile writes them (BeginCaptionRowsTests), and the outbox of a group, which never holds one of them
// (GroupBeginCaptionTests). objcTox is unchanged by these declarations.
#import <objcTox/OCTBeginCaption.h>
@interface OCTRealmManager (BeginCaptions)
- (nonnull NSArray<OCTMessageAbstract *> *)addBeginCaptionTexts:(nonnull NSArray<NSString *> *)texts
                                                      ofFileRow:(nonnull OCTMessageAbstract *)fileRow
                                                         inChat:(nonnull OCTChat *)chat
                                                     tailSha256:(nonnull NSData *)tailSha256
                                                   authorKeyHex:(nonnull NSString *)authorKeyHex
                                                  relayerKeyHex:(nullable NSString *)relayerKeyHex
    NS_SWIFT_NAME(addBeginCaption(texts:ofFileRow:in:tailSha256:authorKeyHex:relayerKeyHex:));
- (nonnull RLMResults *)pendingGroupMessagesForChat:(nonnull OCTChat *)chat NS_SWIFT_NAME(pendingGroupMessages(for:));
@end

// 31.12.2026 (GRP-37, docs/LARGE-FILES.md 11.4): the caption of a group file of ours in the fields of its BEGIN, as
// iOS writes it behind its switch (OCTGroupCaptionFields.h, Foundation only): the way of a caption and the bytes kept
// for the BEGINs of its file as the profile keeps them, their sweep at a start, a row held for the offer of its file,
// what rule 7 decided for the send of a file of ours as its offer keeps it, the way the groups submanager takes for a
// BEGIN the transfer asks of it, and the transfer that asks it right before a BEGIN goes (GroupCaptionFieldsTests,
// BeginCaptionFieldsWriteTests). objcTox is unchanged by these declarations.
#import "../local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTGroupCaptionFields.h"
@interface OCTRealmManager (CaptionFields)
- (BOOL)applyNgcValues:(nonnull NSDictionary<NSString *, NSString *> *)values
          removingKeys:(nonnull NSArray<NSString *> *)removedKeys;
- (NSUInteger)sweepOwnCaptionKept;
@end
@interface OCTSubmanagerGroupsImpl (CaptionFields)
- (BOOL)isGroupMessageHeld:(nonnull OCTMessageAbstract *)message;
- (void)keepRule7Decision:(BOOL)decided ofOwnGroupFile:(nullable NSString *)msgIdHex
    NS_SWIFT_NAME(keepRule7Decision(_:ofOwnGroupFile:));
- (nullable NSData *)ownCaptionBeginOfGroupNumber:(uint32_t)groupNumber
                                         msgIdHex:(nonnull NSString *)msgIdHex
                                            begin:(nonnull NSData *)begin
                                         filePath:(nonnull NSString *)filePath
                                            alone:(BOOL)alone
    NS_SWIFT_NAME(ownCaptionBegin(groupNumber:msgIdHex:begin:filePath:alone:));
@end
@interface OCTNgcGroupFileTransfer (CaptionFields)
@property (atomic, assign) BOOL captionFieldsSendOn;
@property (atomic, copy, nullable) NSData *_Nullable (^ownCaptionWayBlock)(uint32_t groupNumber,
                                                                           NSString *_Nonnull msgIdHex,
                                                                           NSData *_Nonnull begin,
                                                                           NSString *_Nonnull filePath,
                                                                           BOOL alone);
@end

// KHANDAQ (docs/KEEP-HISTORY.md): a profile's history kept across versions: the start of a profile's database
// (OCTKeepHistory) and the open that tells why a database did not open (OldProfileMigrationTests,
// AirProfileAccessTests). objcTox is unchanged by these declarations.
#import <objcTox/OCTKeepHistory.h>

@interface OCTRealmManager (KeepHistory)
+ (uint64_t)currentSchemaVersion;
- (nullable instancetype)initWithDatabaseFileURL:(nonnull NSURL *)fileURL
                                   encryptionKey:(nullable NSData *)encryptionKey
                                           error:(NSError *_Nullable *_Nullable)error
    NS_SWIFT_NAME(init(openingDatabaseAt:encryptionKey:));
@end
