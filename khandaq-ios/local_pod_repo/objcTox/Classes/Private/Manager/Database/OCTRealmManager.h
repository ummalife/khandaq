// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"
#import "OCTManagerConstants.h"

@class OCTObject;
@class OCTFriend;
@class OCTChat;
@class OCTCall;
@class OCTMessageAbstract;
@class OCTMessageFile;
@class OCTGroupPeer;
@class OCTNgcHistoryLongPart;
@class OCTSettingsStorageObject;
@class OCTForumTopicHeld;
@class OCTForumTopicOffer;
@class RLMResults;
@class RLMRealm;
@class RLMRealmConfiguration;

/// KHANDAQ (#170): the name of a group file without the "NNN_" prefixes a stored copy gets, so that copies of one file
/// compare equal. Also what OCTGroupMessageTombstones remembers a deleted file by.
FOUNDATION_EXTERN NSString *OCTGroupFileBaseName(NSString *fileName);

@interface OCTRealmManager : NSObject

/**
 * Storage with all objcTox settings.
 */
@property (strong, nonatomic, readonly) OCTSettingsStorageObject *settingsStorage;

/**
 * The backing Realm. Exposed read-only so submanagers (e.g. groups/chats) can run
 * RLMObject class queries (objectsInRealm:) against it. The private class extension in
 * OCTRealmManager.m redeclares it readwrite. Access on the Realm's own thread only.
 */
@property (strong, nonatomic, readonly) RLMRealm *realm;

/**
 * Migrate unencrypted database to encrypted one.
 *
 * @param databasePath Path to unencrypted database.
 * @param encryptionKey Key used to encrypt database.
 * @param error Error parameter will be filled in case of failure. It will contain RLMRealm or NSFileManager error.
 *
 * @return YES on success, NO on failure.
 */
+ (BOOL)migrateToEncryptedDatabase:(NSString *)databasePath
                     encryptionKey:(NSData *)encryptionKey
                             error:(NSError **)error;

/**
 * KHANDAQ (task 48): compacts a profile's file before it is opened, off the main thread, when it is at least 64 MB and
 * at most half of it holds data. An encrypted profile keeps every page of its file the app has read or written
 * decrypted in the app's memory while it is open, so a file grown large kept the app's memory growing towards its size
 * until the system ended it. A file open anywhere else is left as it is; a profile of another schema version is left
 * to the open, which migrates it; a file larger than three quarters of the memory the system still lets the app take
 * is not compacted, as a compaction keeps up to the whole file decrypted until it ends (when the data is spread over
 * it). The file as it was stays beside it (a hard link) until the compaction has ended, and the next call puts it back
 * if it did not end (realm-core#6807: a file the app ended in the middle of its compaction no open reads); after two
 * compactions the app did not live through (a mark beside the file counts them) the file is no longer compacted.
 *
 * @param fileURL The profile's Realm file.
 * @param encryptionKey Its key, or nil for an unencrypted file.
 *
 * @return YES when the file was compacted and is smaller.
 */
+ (BOOL)compactDatabaseIfNeededAtURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): puts back the file as it was before a compaction that did not end, as
 * +compactDatabaseIfNeededAtURL:encryptionKey: does before it reads the file, keeping the file it replaces aside under
 * a name of its own (a hard link): a compaction that ended but left the file as it was beside it may have been written
 * to since. The database put back is marked as made in place of that copy, which a start then takes back.
 *
 * @return The name of the copy kept aside, nil when nothing was put back or nothing needed keeping.
 */
+ (nullable NSString *)putBackUnfinishedCompactionAtURL:(NSURL *)fileURL encryptionKey:(nullable NSData *)encryptionKey;

/// KHANDAQ (docs/KEEP-HISTORY.md): the schema of the database this build writes.
+ (uint64_t)currentSchemaVersion;

/// KHANDAQ (docs/KEEP-HISTORY.md): whether this build leaves a database a newer version wrote as it is
/// (kOCTKeepsNewerDatabase, which tools/keep-history/check_store_schema.py records for each build).
+ (BOOL)keepsNewerDatabase;

/// The configuration every open of a profile's file uses (task 48), and every open of a copy of its history.
+ (RLMRealmConfiguration *)configurationWithFileURL:(NSURL *)fileURL encryptionKey:(nullable NSData *)encryptionKey;

/// KHANDAQ (docs/KEEP-HISTORY.md): the message `chat` shows last among all its rows in `realm`, as the adds and the
/// removals of rows leave it (lastMessageSortDescriptorsOfChat:, lastMessageOfPersonChatAmongRows:).
+ (nullable OCTMessageAbstract *)lastMessageOfChat:(OCTChat *)chat inRealm:(RLMRealm *)realm;

/**
 * Create RealmManager.
 *
 * @param fileURL path to Realm file. File will be created if it doesn't exist.
 * @param encryptionKey A 64-byte key to use to encrypt the data, or nil if encryption is not enabled.
 */
- (instancetype)initWithDatabaseFileURL:(NSURL *)fileURL encryptionKey:(NSData *)encryptionKey;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md): creates the realm manager, or tells why the database did not open. A database a
 * newer version wrote (OCTManagerInitErrorDatabaseNewerThanApp) or one that cannot be reached now
 * (OCTManagerInitErrorDatabaseUnavailable) is left as it is and nil comes back. One that never opens is kept aside
 * under a name of its own, never over an earlier copy, and an empty database takes its place, marked as made in place
 * of that copy, with a notice for the chat list.
 */
- (nullable instancetype)initWithDatabaseFileURL:(NSURL *)fileURL
                                   encryptionKey:(nullable NSData *)encryptionKey
                                           error:(NSError **)error NS_SWIFT_NAME(init(openingDatabaseAt:encryptionKey:));

- (NSURL *)realmFileURL;

#pragma mark -  Basic methods

- (id)objectWithUniqueIdentifier:(NSString *)uniqueIdentifier class:(Class)class;

/**
 * KHANDAQ (audit #2 finding 1) — the OCTNgcKeyValue table, the counterpart of Android's g_opts.
 *
 * @return the stored string, or nil when the row is absent. An EMPTY string is a real stored value
 *         (a cleared row), deliberately distinct from nil, because "we wrote nothing here" and "we
 *         wrote a blank" mean different things to the signing-key state machine.
 */
- (nullable NSString *)ngcValueForKey:(NSString *)key;

/**
 * Writes one row, creating it if needed.
 *
 * @return YES only if reading the row back returns exactly what was written. Callers holding key
 *         material MUST check it: a store that quietly drops a write is how the Android side of
 *         this feature once persisted nothing while looking healthy.
 */
- (BOOL)setNgcValue:(NSString *)value forKey:(NSString *)key;

/**
 * KHANDAQ (26.11.2026): every row whose key starts with `prefix`, key to value, copied out of Realm. Empty for an
 * empty prefix.
 */
- (NSDictionary<NSString *, NSString *> *)ngcValuesWithKeyPrefix:(NSString *)prefix;

/**
 * KHANDAQ (26.11.2026): deletes the row with this key, if there is one.
 */
- (void)removeNgcValueForKey:(NSString *)key;

/**
 * KHANDAQ (inbox #74): writes `values` and deletes `removedKeys` in ONE write transaction (a key in both is written), so
 * the rows of an entry of the ledger of our group texts and of the ring that indexes it (OCTGroupOwnSentLedger) are all
 * there or none is.
 *
 * @return YES only when the transaction committed and every row written reads back as written.
 */
- (BOOL)applyNgcValues:(NSDictionary<NSString *, NSString *> *)values removingKeys:(NSArray<NSString *> *)removedKeys;

- (RLMResults *)objectsWithClass:(Class)class predicate:(NSPredicate *)predicate;

- (void)addObject:(OCTObject *)object;
- (void)deleteObject:(OCTObject *)object;

/*
 * All realm objects should be updated ONLY using following two methods.
 *
 * Specified object will be passed in block.
 */
- (void)updateObject:(OCTObject *)object withBlock:(void (^)(id theObject))updateBlock;

- (void)updateObjectsWithClass:(Class)class
                     predicate:(NSPredicate *)predicate
                   updateBlock:(void (^)(id theObject))updateBlock;

#pragma mark -  Other methods

- (OCTFriend *)friendWithPublicKey:(NSString *)publicKey;
- (OCTChat *)getOrCreateChatWithFriend:(OCTFriend *)friend;
- (nullable OCTChat *)chatWithGroupNumber:(uint32_t)groupNumber;

// KHANDAQ: built-in local-only "Saved Messages" chat (friend-less, non-group). Messages are stored
// locally only — never sent over Tox.
- (OCTChat *)getOrCreateSavedMessagesChat;
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text toChat:(OCTChat *)chat;
// KHANDAQ (16.12.2026): as above, kept under the msgV3 id `msgv3HashHex` (64 hex, the tag of an album's caption);
// any other text keeps no id.
- (OCTMessageAbstract *)addSavedTextMessage:(NSString *)text
                               msgv3HashHex:(nullable NSString *)msgv3HashHex
                                     toChat:(OCTChat *)chat;
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                               toChat:(OCTChat *)chat;
// KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 4): as above, kept under the 32-byte id `fileIdHex` (64 hex, a circle's
// tag), as a file sent with that id keeps it; any other text keeps no id.
- (OCTMessageAbstract *)addSavedFileMessageWithPath:(NSString *)filePath
                                           fileName:(NSString *)fileName
                                           fileSize:(OCTToxFileSize)fileSize
                                            fileUTI:(nullable NSString *)fileUTI
                                          fileIdHex:(nullable NSString *)fileIdHex
                                               toChat:(OCTChat *)chat;
- (void)markMessageAsCaption:(OCTMessageAbstract *)message;
- (nullable OCTChat *)chatWithGroupChatIdHex:(NSString *)chatIdHex;
- (RLMResults *)groupChats;
- (NSArray<OCTChat *> *)groupChatsSnapshot;
- (OCTChat *)getOrCreateGroupChatWithGroupNumber:(uint32_t)groupNumber
                                      chatIdHex:(NSString *)chatIdHex
                                      groupName:(nullable NSString *)groupName
                                   privacyState:(OCTToxGroupPrivacyState)privacyState;
- (OCTCall *)createCallWithChat:(OCTChat *)chat status:(OCTCallStatus)status;

/**
 * Gets the current call for the chat if and only if it exists.
 * This will not create a call object.
 * @param chat The chat that is related to the call.
 * @return A call object if it exists, nil if no call is session for this call.
 */
- (OCTCall *)getCurrentCallForChat:(OCTChat *)chat;

- (void)removeMessages:(NSArray<OCTMessageAbstract *> *)messages;

/**
 * KHANDAQ (inbox #10, 27.11): the messages of the chat removed on this device (removeMessages:) that a reply may still
 * quote, oldest first, each as "<date in ms> <uniqueIdentifier>", the marks a reply header names its message by. The
 * newest 500 of a chat; empty when there are none. A removal of all of a chat's messages takes them away.
 */
- (NSArray<NSString *> *)deletedReplyTargetsInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
    NS_SWIFT_NAME(deletedReplyTargets(inChatWithUniqueIdentifier:));
- (void)removeAllMessagesInChat:(OCTChat *)chat removeChat:(BOOL)removeChat;

/**
 * Converts all the OCTCalls to OCTMessageCalls.
 * Only use this when first starting the app or during termination.
 */
- (void)convertAllCallsToMessages;

- (OCTMessageAbstract *)addMessageWithText:(NSString *)text
                                      type:(OCTToxMessageType)type
                                      chat:(OCTChat *)chat
                                    sender:(OCTFriend *)sender
                                 messageId:(OCTToxMessageId)messageId
                              msgv3HashHex:(NSString *)msgv3HashHex
                                  sentPush:(BOOL)sentPush
                                    tssent:(UInt32)tssent
                                    tsrcvd:(UInt32)tsrcvd;

/**
 * KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): where a person's text stands in its chat, its
 * sortTimestamp. One that came no later than 2 s after the start of the whole second it says it was written in
 * (tssent, msgV3) came live and stands where it came; one that came later stands at that second (#H5), never later
 * than it came. A text that says no second stands where it came.
 *
 * @param afterALiveRow The chat holds a text of the same person written in the same second that came live: a part of
 *        a long text then stands after it, though it came past the window.
 */
+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow;

/**
 * KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, version 11): the same, with what else carries a text live
 * (OCTPersonTextPlace): a link to the person that had stood for kOCTPersonTextLinkStoodMs as it came, and a message it
 * quotes that stands after the start of its second (rule 5). Android: DirectTextPlace.place.
 *
 * @param linkStoodMs How long the link to the person had stood as the text came, in ms; 0 when it was not up or is not
 *        known.
 * @param quotedPlace Where the message the text quotes stands (its sortTimestamp, seconds since 1970), 0 for none:
 *        called once, and only for a text that would come late otherwise. nil: it quotes none.
 */
+ (NSTimeInterval)sortTimestampOfTextWrittenInSecond:(UInt32)tssent
                                           arrivedAt:(NSTimeInterval)arrival
                                       afterALiveRow:(BOOL)afterALiveRow
                                         linkStoodMs:(int64_t)linkStoodMs
                                         quotedPlace:(nullable NSTimeInterval (^)(void))quotedPlace;

/**
 * KHANDAQ (MSG-47, version 11): a text of the person `sender` that came now, written in the whole second `tssent` its
 * msgV3 trailer says (0: it says none), stored where it stands (the rule above) with its chat's last message and time in
 * one write, as a text of a person is.
 *
 * @param linkStoodMs How long the link to the person had stood as it came, in ms (OCTFriendKeepalive); 0 when not known.
 * @param quotedPlace Where the message it quotes stands (placeOfMessageQuotedByText:inChat:personPublicKey:
 *        ownPublicKey:), asked outside the queue of the realm manager of a text that would come late otherwise.
 * @param marks KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the profile's key-value rows
 *        written in that same write, the keys the text takes; nil for none.
 */
- (OCTMessageAbstract *)addPersonText:(NSString *)text
                                 type:(OCTToxMessageType)type
                                 chat:(OCTChat *)chat
                               sender:(OCTFriend *)sender
                         msgv3HashHex:(nullable NSString *)msgv3HashHex
                               tssent:(UInt32)tssent
                          linkStoodMs:(int64_t)linkStoodMs
                          quotedPlace:(nullable NSTimeInterval (^)(void))quotedPlace
                                marks:(nullable NSDictionary<NSString *, NSString *> *)marks;

/**
 * KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push of `sender` in `chat`, in
 * one write transaction with the chat's last message and time, as a text of theirs goes in: `text` as the preview said
 * it, `msgv3HashHex` of its h or nil, `state` (OCTPushRowState) whole or cut, standing at `timeMs` (its tssent and its
 * place), and the profile's key-value rows `marks` written and `removedMarks` removed in the same transaction.
 */
- (OCTMessageAbstract *)addPushRowText:(NSString *)text
                                  chat:(OCTChat *)chat
                                sender:(OCTFriend *)sender
                          msgv3HashHex:(nullable NSString *)msgv3HashHex
                                 state:(NSInteger)state
                                timeMs:(int64_t)timeMs
                                 marks:(NSDictionary<NSString *, NSString *> *)marks
                         removingMarks:(NSArray<NSString *> *)removedMarks;

/**
 * KHANDAQ (task 57): the text `text` of `sender` that came over Tox now takes the row from a push `row` of `chat` in
 * place: its words, hash and second, the place a new text of theirs gets (as addPersonText:... gives it), no longer a
 * row from a push. It keeps when it came here, so it counts unread once; where another row of the chat stands at that
 * place (the parts of one second), it stands where it came, now, and a chat read with nothing else unread stays read.
 * The chat's last message is found again. The profile's key-value rows `marks`, the keys the text takes, are written
 * in the same transaction.
 */
- (void)takePushRow:(OCTMessageAbstract *)row
             inChat:(OCTChat *)chat
           withText:(NSString *)text
               type:(OCTToxMessageType)type
             sender:(OCTFriend *)sender
       msgv3HashHex:(nullable NSString *)msgv3HashHex
             tssent:(UInt32)tssent
        linkStoodMs:(int64_t)linkStoodMs
        quotedPlace:(nullable NSTimeInterval (^)(void))quotedPlace
              marks:(nullable NSDictionary<NSString *, NSString *> *)marks;

/**
 * KHANDAQ (MSG-47, rule 5): where the message that the text of a person `text` quotes stands in `chat` (its
 * sortTimestamp, dateInterval on a row without one), as the app's quote over the reply finds it (OCTPersonTextPlace
 * quoteFinder) among the latest kOCTPersonTextQuotedRows rows of the chat; 0 when its head names no time, none of them is
 * the one it names, or the app gave no finder. The rows are read for a text whose head names a time only.
 */
- (NSTimeInterval)placeOfMessageQuotedByText:(NSString *)text
                                      inChat:(OCTChat *)chat
                             personPublicKey:(nullable NSString *)personPublicKey
                                ownPublicKey:(nullable NSString *)ownPublicKey;

/**
 * KHANDAQ (caption above its own photo): a text this device sends, sorted at the moment it was sent.
 *
 * @param sentDateInterval The moment the text was sent, to the fraction of a second. tssent is the same
 *        moment in whole seconds, as msgV3 carries it.
 */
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

/// A text of the group with no author's key, as ours is stored once toxcore takes it: the one below, authorKeyHex nil.
- (OCTMessageAbstract *)addGroupMessageWithText:(NSString *)text
                                           type:(OCTToxMessageType)type
                                           chat:(OCTChat *)chat
                                         peerId:(uint32_t)peerId
                                       peerName:(nullable NSString *)peerName
                                      messageId:(OCTToxMessageId)messageId;

/**
 * KHANDAQ (task 48): a text of the group, its author's key and its chat's last message and time in one write
 * transaction.
 *
 * @param authorKeyHex The author's key the row keeps (groupPrivatePeerPubkey), in lower case as the caller gives it:
 *        a member's text that came live. nil or empty keeps none.
 */
- (OCTMessageAbstract *)addGroupMessageWithText:(NSString *)text
                                           type:(OCTToxMessageType)type
                                           chat:(OCTChat *)chat
                                         peerId:(uint32_t)peerId
                                       peerName:(nullable NSString *)peerName
                                      messageId:(OCTToxMessageId)messageId
                                   authorKeyHex:(nullable NSString *)authorKeyHex;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the rows of the caption that came in the fields of a BEGIN of the
 * member's file of `fileRow`, or in the tail of its record: a text of the file's author for each of `texts`, at the row
 * of the file plus 1 + j ms, with no id of its own, the mark of that row (beginCaptionOf) and the end of the file, live
 * or of the history as the row of the file is (the member that brought it, `relayerKeyHex`, kept on a row of the
 * history). The file keeps `tailSha256` (beginCaptionTail), the rows and the chat's last message in one write. Nothing
 * is written for a file that took a caption before, a row of ours or a private one: the rows written, none then.
 */
- (NSArray<OCTMessageAbstract *> *)addBeginCaptionTexts:(NSArray<NSString *> *)texts
                                              ofFileRow:(OCTMessageAbstract *)fileRow
                                                 inChat:(OCTChat *)chat
                                             tailSha256:(NSData *)tailSha256
                                           authorKeyHex:(NSString *)authorKeyHex
                                          relayerKeyHex:(nullable NSString *)relayerKeyHex;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, One way a file): the way the caption of our file `fileRow` takes as its
 * first BEGIN goes, in ONE write (OCTGroupCaptionFields writeWayOfFileRow:captionRows:kept:realmManager:), and the
 * rows of a caption that did not go written after it (writeWentWithoutOfFileRow:captionRows:realmManager:): `values`
 * first (OCTNgcKeyValue), then each of `captionRows` with the mark of its file (beginCaptionOf, the uniqueIdentifier of
 * `fileRow`), nothing to send and delivered (isDelivered), as a text of ours to the group is once it went, then `mark`
 * on the file's row (beginCaptionTail) last. YES only when the write committed and each reads back so.
 */
- (BOOL)writeOwnCaptionWayOfFileRow:(OCTMessageAbstract *)fileRow
                        captionRows:(NSArray<OCTMessageAbstract *> *)captionRows
                               mark:(NSData *)mark
                             values:(NSDictionary<NSString *, NSString *> *)values;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): at a start of the profile, the bytes kept for the BEGINs of files of ours
 * whose rows are gone, at most kOCTGroupCaptionFieldsSweptMost of them (OCTGroupCaptionFields sweepKeptInRealm:). The
 * number that went.
 */
- (NSUInteger)sweepOwnCaptionKept;

- (OCTMessageAbstract *)addGroupPendingMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat;

- (RLMResults *)pendingGroupMessagesForChat:(OCTChat *)chat;

- (void)markGroupPendingMessageSent:(OCTMessageAbstract *)message messageId:(uint32_t)messageId;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rows of one message of a text of ours to the group, one for
 * each of `texts` in their order, and its chat's last message and time, in one write transaction. The first
 * `messageIds.count` of them toxcore took, with those ids; the others wait for the group (groupPendingSend). The row k
 * is dated `firstMs` + k ms. Each row gets where it stands in that write (OCTForumTopicPlaces placeRow, GRP-16).
 */
- (NSArray<OCTMessageAbstract *> *)addOwnGroupTexts:(NSArray<NSString *> *)texts
                                               type:(OCTToxMessageType)type
                                               chat:(OCTChat *)chat
                                         messageIds:(NSArray<NSNumber *> *)messageIds
                                            firstMs:(int64_t)firstMs;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): the rows of a caption of ours to the group, one for each of
 * `texts` in their order, waiting for the group (groupPendingSend), the first marked as the caption, row j dated
 * `firstMs` + j ms, in one write transaction. The chat shows the last row when it is no older than what it shows.
 * Each row gets where it stands in that write (OCTForumTopicPlaces placeRow, GRP-16).
 */
- (NSArray<OCTMessageAbstract *> *)addOwnGroupCaptionTexts:(NSArray<NSString *> *)texts
                                                      chat:(OCTChat *)chat
                                                   firstMs:(int64_t)firstMs;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours that waited whole for the group, in the parts it
 * went as, in one write transaction: its row takes the words of the first, and each part after it is a row of its own,
 * dated k ms after it, with the end the text keeps under a timer. The first `messageIds.count` parts toxcore took,
 * with those ids; the others wait. The chat shows the last row when it is no older than what it shows. Each part
 * after the first gets where it stands in that write (OCTForumTopicPlaces placeRow, GRP-16); the row of the text
 * keeps where it stood.
 *
 * @return the rows of the parts, its own first; none when the row is gone.
 */
- (NSArray<OCTMessageAbstract *> *)splitGroupPendingMessage:(OCTMessageAbstract *)message
                                                  intoParts:(NSArray<NSString *> *)parts
                                                 messageIds:(NSArray<NSNumber *> *)messageIds
                                                       chat:(OCTChat *)chat;

- (OCTMessageAbstract *)addGroupSystemMessageWithText:(NSString *)text inChat:(OCTChat *)chat;

/// KHANDAQ (30.11.2026): a system row with the members it names and their keys (OCTMessageText.groupSystemPayload);
/// nil or empty `payload` for a row that names no member.
- (OCTMessageAbstract *)addGroupSystemMessageWithText:(NSString *)text
                                              payload:(nullable NSString *)payload
                                               inChat:(OCTChat *)chat;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md 5.1 rule 8 and 5.2 rule 3): a service line of a timer in a chat with a person or
 * a group: a system row (groupSystemMessage) that is never sent, never ends and names the change in `payload`
 * (OCTAutoDeleteBook lineKey...); `text` is the line in English, for a reader that does not know the payload.
 */
- (OCTMessageAbstract *)addAutoDeleteLineWithText:(NSString *)text payload:(NSString *)payload inChat:(OCTChat *)chat;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.9): the rows of a message of ours whose map went, in the order
 * of its parts, become one whole in one write transaction: each the uniqueIdentifier of the first, which keeps `map`
 * as it went. When none of them waits, each the place of its part from 1 too and the first the words of the whole, as
 * a whole of a member is bound; while its rest waits the places stay 0, and the log shows its parts until the last of
 * them went (completeOwnGroupWholeOfRow:). Nothing is written for fewer than two rows, a row gone, of no text or of
 * another chat, and one that is a part of a whole already.
 */
- (void)bindOwnGroupWholeRows:(NSArray<OCTMessageAbstract *> *)rows map:(NSData *)map;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.6 rule 4): the whole of ours `row` is a part of, once no part
 * of it waits, is one message, as a whole of a member is bound: in one write transaction its rows, read by its first,
 * the places of their parts from 1, its first the words of the whole, and the reactions that came on its later parts
 * on its first, with the marks of the list of chats of those that stand there. Nothing for a row of no whole, of one
 * whose places are written and of one a part of which still waits.
 */
- (void)completeOwnGroupWholeOfRow:(OCTMessageAbstract *)row;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4 and 7.9): the rows, in the order of their parts, become one whole of
 * `author` in one write transaction: each its first's uniqueIdentifier and the place of its part from 1, the first the
 * whole's words and its map, and a mark of a mention of us on a part after the first moved to the first, which then
 * has the whole's one. NO, and nothing written, for fewer than two rows; when one is gone, is not in the chat, is no
 * text of a member of the group (a private message, a line of the system, one of ours), is not of `author` (their key,
 * whatever the case of its letters) or is a part of a whole already; and when the texts as they are now put together
 * make other words than these (7.6a: a part edited while its map waited makes no whole).
 */
- (BOOL)bindGroupWholeRows:(NSArray<NSString *> *)rows
                    inChat:(OCTChat *)chat
                    author:(NSString *)author
                     words:(NSString *)words
                       map:(NSData *)map;

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9): the rows of the chat whose whole's first part is the message
/// `first`, in the order of their parts; none when it is the first part of no whole.
- (NSArray<OCTMessageAbstract *> *)groupWholeRowsOfFirst:(NSString *)first inChat:(OCTChat *)chat;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the rows of the whole of a group `row` is a part of, in the order
 * of their parts, as groupWholeRowsOfFirst:inChat: reads them, but in the realm of the row and on the thread that
 * calls: a serve of the history reads them in its walk of the rows, on the queue of the realm, where a call of the
 * manager would wait for itself. None for a row of no whole or one deleted.
 */
+ (NSArray<OCTMessageAbstract *> *)groupWholeRowsOfRowInItsRealm:(OCTMessageAbstract *)row;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): `messages`, each with the whole of a group it is a part
 * of, the rows of its chat whose first part is its first (7.9), in the order of their parts; each row once, and a
 * row deleted meanwhile left out. A row of no whole is itself alone.
 */
- (NSArray<OCTMessageAbstract *> *)messagesWithTheirGroupWholes:(NSArray<OCTMessageAbstract *> *)messages;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 5): in one write transaction, the whole `message` is a part
 * of ends, each of its rows a message of its own again and its words and map gone from its first, and `updateBlock`
 * changes `message`: the readers of the chat see the two together, never one without the other. A row of no whole is
 * only changed, as updateObject:withBlock: changes it.
 */
- (void)unbindGroupWholeOfMessage:(OCTMessageAbstract *)message
              thenUpdateWithBlock:(void (^)(OCTMessageAbstract *theMessage))updateBlock;

- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(nullable NSString *)fileUTI
                                 groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): as above, the row dated `dateInterval` rather than now: a file of
 * ours, dated as a text of ours of one message.
 */
- (OCTMessageAbstract *)addGroupMessageWithFileName:(NSString *)fileName
                                           fileSize:(uint64_t)fileSize
                                           filePath:(NSString *)filePath
                                           fileType:(OCTMessageFileType)fileType
                                               chat:(OCTChat *)chat
                                             peerId:(uint32_t)peerId
                                            fileUTI:(nullable NSString *)fileUTI
                                 groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                              groupTransferProgress:(float)groupTransferProgress
                                       dateInterval:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 33 point 3 and rule 42): as above, a member's file with the key of
 * its author, `senderPubkeyHex` (any case, kept in lower case as -freezeGroupFileSenderOnMessage:... keeps it), on its
 * file in the write that places it: where a file of a member hidden here stands reads it. nil or empty: none, as before.
 */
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

- (nullable OCTMessageAbstract *)groupMessageWithGroupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                                              chat:(OCTChat *)chat;

/**
 * KHANDAQ (audit F-5): the msg-id hash does NOT identify one row — a payload refused because it came
 * from the wrong sender is filed as ITS own row under the same hash. Pass the stable key of the peer
 * being handled to get the row that belongs to that peer. A nil key, or a row with no key frozen on it
 * (legacy / unresolved sender), falls back to the plain lookup above.
 */
- (nullable OCTMessageAbstract *)groupMessageWithGroupMsgIdHashHex:(NSString *)groupMsgIdHashHex
                                                      senderPubkey:(nullable NSString *)senderPubkey
                                                              chat:(OCTChat *)chat;

- (nullable OCTMessageAbstract *)groupIncompleteFileMessageForChat:(OCTChat *)chat
                                                            peerId:(uint32_t)peerId
                                                          fileName:(NSString *)fileName;

/**
 * KHANDAQ (audit F-5): senderPubkey is the stable key of the peer that actually delivered the file.
 * A row whose sender was frozen at BEGIN is only completed by that same peer; NO is returned for
 * anybody else, so the caller files their payload as its own message instead of into this row.
 * Pass nil when the key is unknown — the row is then completed as before.
 */
- (BOOL)markGroupIncomingFileReadyInChat:(OCTChat *)chat
                               msgIdHash:(NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(nullable NSString *)senderPubkey
                                fileName:(NSString *)fileName
                                filePath:(NSString *)filePath
                                fileSize:(uint64_t)fileSize;

/**
 * KHANDAQ (0.2.57): the same, and when the row it finds was Ready already, which it leaves as it was (YES), it
 * gives the path of that row's file in `readyFilePath` (nil when the row has none). Else `readyFilePath` gets nil.
 * The caller tells from it whether the file that came now is a second copy of one this device has.
 */
- (BOOL)markGroupIncomingFileReadyInChat:(nonnull OCTChat *)chat
                               msgIdHash:(nonnull NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(nullable NSString *)senderPubkey
                                fileName:(nonnull NSString *)fileName
                                filePath:(nonnull NSString *)filePath
                                fileSize:(uint64_t)fileSize
                           readyFilePath:(NSString *_Nullable *_Nullable)readyFilePath;

/**
 * KHANDAQ (GRP-16, docs/PARITY.md): the same, for the row `rowId` when it is a row of this file in `chat`: the row
 * written as its offer came (OCTNgcGroupFileTransfer incomingOfferedRowBlock), taken by its id, whatever the lookups
 * above would find. Without it, or for no such row, as above.
 */
- (BOOL)markGroupIncomingFileReadyInChat:(nonnull OCTChat *)chat
                               msgIdHash:(nonnull NSString *)msgIdHash
                                  peerId:(uint32_t)peerId
                            senderPubkey:(nullable NSString *)senderPubkey
                                fileName:(nonnull NSString *)fileName
                                filePath:(nonnull NSString *)filePath
                                fileSize:(uint64_t)fileSize
                                   rowId:(nullable NSString *)rowId
                           readyFilePath:(NSString *_Nullable *_Nullable)readyFilePath;

/**
 * KHANDAQ (0.2.57): ends the loading row of an incoming group file that was dropped before it was complete, as
 * the next start of the app ends it: canceled, "The download stopped". Looked up on this manager's own Realm, as
 * the row a COMPLETE finishes is. NO when there is no such row: none, not loading, or our own file.
 */
- (BOOL)markGroupIncomingFileInterruptedInChat:(OCTChat *)chat
                                     msgIdHash:(NSString *)msgIdHash
                                  senderPubkey:(nullable NSString *)senderPubkey;

/**
 * KHANDAQ (GRP-16, docs/PARITY.md): the same, for the row `rowId` while it is a loading row of this file in `chat`: the
 * row written as its offer came, taken by its id. Without it, or for no such row, as above.
 */
- (BOOL)markGroupIncomingFileInterruptedInChat:(OCTChat *)chat
                                     msgIdHash:(NSString *)msgIdHash
                                  senderPubkey:(nullable NSString *)senderPubkey
                                         rowId:(nullable NSString *)rowId;

/**
 * KHANDAQ (0.2.57): YES when the chat has a Ready row of the incoming file with this msg-id hash that `senderPubkey`
 * may own, by the test the row a COMPLETE finishes is found with. Looked up on this manager's own Realm.
 */
- (BOOL)groupIncomingFileIsReadyInChat:(nonnull OCTChat *)chat
                             msgIdHash:(nonnull NSString *)msgIdHash
                          senderPubkey:(nullable NSString *)senderPubkey;

/**
 * KHANDAQ (#170): content-level dedup for incoming NGC group files. YES when the chat already has a
 * READY file with the same size and same base file name (leading "NNN_" uniquifier prefixes ignored)
 * within the recent window — a re-broadcast / re-served copy of a file we already show.
 */
- (BOOL)groupReadyFileDuplicateExistsInChat:(OCTChat *)chat
                                   fileName:(NSString *)fileName
                                   fileSize:(uint64_t)fileSize;

/// KHANDAQ (23.12.2026): the same as of `now` (Unix seconds); the one above uses the current moment.
- (BOOL)groupReadyFileDuplicateExistsInChat:(OCTChat *)chat
                                   fileName:(NSString *)fileName
                                   fileSize:(uint64_t)fileSize
                                        now:(NSTimeInterval)now;

- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat;

/// KHANDAQ (23.12.2026): the rows of the 130 minutes before `now` (Unix seconds); the one above uses the current moment.
- (NSArray<OCTMessageAbstract *> *)groupMessagesForHistorySyncInChat:(OCTChat *)chat now:(NSTimeInterval)now;

- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                         packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock;

/// KHANDAQ (23.12.2026): the packets of the 130 minutes before `now` (Unix seconds); the one above uses the current
/// moment.
- (NSArray<NSData *> *)groupHistorySyncPacketsForGroupNumber:(uint32_t)groupNumber
                                                         now:(NSTimeInterval)now
                                           packetFromMessage:(NSData *(^)(OCTMessageAbstract *message))packetBlock;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 36): the texts of the group a long part `part` can hold, newest first, each given
 * to `rowBlock` on the queue of the realm until it says NO: dated after part.after and at part.until or before,
 * first-hand, neither private, a system line, waiting, restored nor edited, not of part.askerPubHex by the key frozen
 * on them, and not ending by part.now; kOCTNgcHistoryCatchUpLongPartRead of them at most, and none when
 * part.readsRows is NO. Returns how many it gave. `rowBlock` reads the message only: it may not call back into the
 * realm manager. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): and its files among them, by
 * the same rules, the key of their author kept with the file; KHANDAQ (docs/NETWORK.md rule 74): texts alone for a part
 * that holds no file (part.holdsFiles NO).
 */
- (NSUInteger)groupHistoryLongPartForGroupNumber:(uint32_t)groupNumber
                                            part:(OCTNgcHistoryLongPart *)part
                                  rowFromMessage:(BOOL (^)(OCTMessageAbstract *message))rowBlock;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 35): the time of the newest text or file of the group here (dateInterval), of either
 * direction, neither private nor a system line, which a client's long request asks from; 0 when it holds none.
 */
- (NSTimeInterval)groupNewestHistoryRowDateIntervalForGroupNumber:(uint32_t)groupNumber;

/**
 * KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md): the text and file rows of the group from `since` on (Unix
 * seconds), private and system rows included for the rules to leave out, in the order the chat shows them, each made
 * into what `rowBlock` gives on the queue of the realm (nil leaves a row out). `rowBlock` reads the message only: it may
 * not call back into the realm manager.
 */
- (NSArray *)groupNewMemberHistoryRowsForGroupNumber:(uint32_t)groupNumber
                                               since:(NSTimeInterval)since
                                      rowFromMessage:(id _Nullable (^)(OCTMessageAbstract *message))rowBlock;

/// KHANDAQ (inbox #137, rule 21): the time of the oldest first-hand text or file of the group here; 0 when it has none.
- (NSTimeInterval)oldestFirstHandGroupMessageDateForGroupNumber:(uint32_t)groupNumber;

/**
 * KHANDAQ (inbox #137): what `packetsBlock` makes of the message with this unique identifier, on the queue of the realm,
 * as groupHistorySyncPacketsForGroupNumber:packetFromMessage: does for every row; empty when the message is gone.
 * `packetsBlock` reads the message and what its caller read before: it may not call back into the realm manager, whose
 * queue it runs on (23.12.2026).
 */
- (NSArray<NSData *> *)groupHistoryPacketsForMessageWithUniqueIdentifier:(NSString *)uniqueIdentifier
                                                       packetsFromMessage:(NSArray<NSData *> *(^)(OCTMessageAbstract *message))packetsBlock;

/**
 * KHANDAQ (task 48): the first row the predicate finds, in its order, whose text keeps the words `text` and, when they
 * are given, the sender name `senderName` and the author's key `authorKeyHex` (in any case); nil when none does. The
 * words go here and not in the predicate: Realm checks the conditions of each row it tries in their order, reading a
 * linked object's field for each, and the lookups by time named the words before their window of time, so they read
 * the text of each row of the chat; in an encrypted file each page read stays decrypted while the profile is open
 * (Realm Core 13.4.1 lets none go before the file closes), and the first text that came into a group after a start
 * decrypted its whole history. Only the rows the predicate leaves (one chat and an id, or one author) have their words
 * read here, whatever order Realm takes, and they compare as Realm compared them: exactly. The lookups by time compare
 * 1,000 rows of their window at most, the nearest in time first.
 */
- (nullable OCTMessageAbstract *)firstRowOfPredicate:(nonnull NSPredicate *)predicate
                                            withText:(nonnull NSString *)text
                                          senderName:(nullable NSString *)senderName
                                        authorKeyHex:(nullable NSString *)authorKeyHex;

- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                           messageId:(uint32_t)messageId
                              peerId:(uint32_t)peerId
                                text:(NSString *)text;

/**
 * KHANDAQ (29.11.2026): YES when the chat keeps a private message the member with `authorPubkeyHex` sent us with this
 * very text. A history-sync record carries no private marker, so a client that serves its private rows (iOS before
 * 0.2.40 did, f464d622) hands such a message out as group history; stored as a public row, its Reply and Quote would
 * send the private words to every member.
 */
- (BOOL)groupPrivateTextMessageExistsInChat:(OCTChat *)chat
                               authorPubkey:(NSString *)authorPubkeyHex
                                       text:(NSString *)text;

// KHANDAQ (#114): peer-agnostic dedup by (chat + messageId + text). NGC relays/re-delivers the same
// logical message with the SAME messageId but a DIFFERENT (volatile) peerId, so the peerId-scoped
// variant above misses it on the live path. Window-free — a legitimate repeat carries a different
// messageId, so it is never collapsed.
- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                           messageId:(uint32_t)messageId
                                text:(NSString *)text;

/**
 * KHANDAQ (#48 packet copies): the public texts of the group kept under this message id that name `authorKeyHex` as
 * their author, whatever their words: on the text as the history brought it (messageText.groupSenderPubkey), or on
 * the row as toxcore gave it to a live one (groupPrivatePeerPubkey). Empty for an id of 0 or a key not of 64 digits.
 */
- (RLMResults *)groupPublicTextRowsInChat:(OCTChat *)chat
                                messageId:(uint32_t)messageId
                             authorKeyHex:(NSString *)authorKeyHex;

// KHANDAQ (#42): persistent dedup that survives an app restart. History-sync re-delivers a message
// with its ORIGINAL timestamp; matching chat + identical text + (near) the same dateInterval catches
// a re-synced copy whose volatile messageId no longer matches the stored one. The tight window keeps
// it from merging two genuinely distinct identical texts (those would need the very same second).
- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds;

// KHANDAQ (#88): like the above but additionally scoped to the frozen sender name, so a single
// sender's delivery-retry storm collapses while identical short text from another peer survives.
- (BOOL)groupTextMessageExistsInChat:(OCTChat *)chat
                                text:(NSString *)text
                          senderName:(NSString *)senderName
                    nearDateInterval:(NSTimeInterval)dateInterval
                       windowSeconds:(NSTimeInterval)windowSeconds;

- (OCTMessageAbstract *)addGroupSyncedMessageWithText:(NSString *)text
                                                 type:(OCTToxMessageType)type
                                                 chat:(OCTChat *)chat
                                               peerId:(uint32_t)peerId
                                             peerName:(nullable NSString *)peerName
                                      senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                            messageId:(OCTToxMessageId)messageId
                                         dateInterval:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11, rule 5): the same, with the key of the member whose
 * packet stores the row (OCTMessageAbstract.groupRelayerPubkey), in the same write. The selector above keeps none.
 */
- (OCTMessageAbstract *)addGroupSyncedMessageWithText:(NSString *)text
                                                 type:(OCTToxMessageType)type
                                                 chat:(OCTChat *)chat
                                               peerId:(uint32_t)peerId
                                             peerName:(nullable NSString *)peerName
                                      senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                            messageId:(OCTToxMessageId)messageId
                                         dateInterval:(NSTimeInterval)dateInterval
                                     relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex;

- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(nullable NSString *)peerName
                                          senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                  fileUTI:(nullable NSString *)fileUTI
                                       groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval;

/// KHANDAQ (GRP-27, section 11, rule 5): the same, with the key of the member whose packet stores the row, as a text.
- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(nullable NSString *)peerName
                                          senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                  fileUTI:(nullable NSString *)fileUTI
                                       groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex;

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 11): the same; `fileBlock` sets more of the row's
/// file before the row is written (the signature its record proved), in the same write. Nil: as the selector above.
- (OCTMessageAbstract *)addGroupSyncedMessageWithFileName:(NSString *)fileName
                                                 fileSize:(uint64_t)fileSize
                                                 filePath:(NSString *)filePath
                                                 fileType:(OCTMessageFileType)fileType
                                                     chat:(OCTChat *)chat
                                                   peerId:(uint32_t)peerId
                                                 peerName:(nullable NSString *)peerName
                                          senderPubkeyHex:(nullable NSString *)senderPubkeyHex
                                                  fileUTI:(nullable NSString *)fileUTI
                                       groupMsgIdHashHex:(nullable NSString *)groupMsgIdHashHex
                                             dateInterval:(NSTimeInterval)dateInterval
                                         relayerPubkeyHex:(nullable NSString *)relayerPubkeyHex
                                                fileBlock:(nullable void (^)(OCTMessageFile *file))fileBlock;

/**
 * KHANDAQ (inbox #74, spec B2): a text of ours that the group's history brought back under a key we had in the group
 * before, which the ledger of what we sent proves ours (OCTGroupOwnSentLedger). It is stored as our own sent text: no
 * sender, peer 0, delivered, not of the history, never waiting to go. `dateInterval` is when it went (the ledger's time,
 * never later than now). `authorPubkeyHex`, the key it went under, stays on messageText.groupSenderPubkey: no other row
 * of ours keeps one there, and the history sync never serves such a row (OCTNgcGroupHistSync).
 */
- (OCTMessageAbstract *)addGroupOwnRelayedMessageWithText:(NSString *)text
                                                     type:(OCTToxMessageType)type
                                                     chat:(OCTChat *)chat
                                          authorPubkeyHex:(NSString *)authorPubkeyHex
                                                messageId:(OCTToxMessageId)messageId
                                             dateInterval:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (inbox #74, spec B2): a copy of a text of ours that a member's history brought before this device knew it as
 * ours, stored as that member's, made ours where it is, as -addGroupOwnRelayedMessageWithText:... stores one.
 */
- (void)makeGroupSyncedMessageOwn:(OCTMessageAbstract *)message
                  authorPubkeyHex:(NSString *)authorPubkeyHex
                     dateInterval:(NSTimeInterval)dateInterval;

- (RLMResults *)groupPeersForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier;
- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(nullable NSString *)peerName;
- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(nullable NSString *)peerName peerRole:(OCTToxGroupRole)peerRole;
- (void)upsertGroupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId peerName:(nullable NSString *)peerName peerRole:(OCTToxGroupRole)peerRole peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex;

- (void)updateGroupPeerLastSeenDateInterval:(NSTimeInterval)dateInterval forChat:(OCTChat *)chat peerId:(uint32_t)peerId;

- (NSTimeInterval)groupPeerLastSeenDateIntervalForChat:(OCTChat *)chat peerId:(uint32_t)peerId;

- (NSSet<NSString *> *)knownGroupMemberPublicKeyHexesForChat:(OCTChat *)chat;

/**
 * KHANDAQ (inbox #50): the members of a group as this device knew them, by key (OCTGroupMember).
 */
- (RLMResults *)groupMembersForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier;

/**
 * KHANDAQ (inbox #50): keeps the members toxcore lists now, by key, in one write, and only what changed. Each entry
 * has @"publicKeyHex" (64 hex) and, when known, @"name" (an empty one is no name), @"role" (`OCTToxGroupRole`) and
 * @"online" (seen at `dateInterval` when YES). A member not kept yet is added.
 */
- (void)rememberGroupMembers:(NSArray<NSDictionary *> *)members forChat:(OCTChat *)chat at:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 36): when this device first saw the member with this key online in the group
 * (OCTGroupMember.firstSeenDateInterval), 0 when it never did or keeps no such member.
 */
- (NSTimeInterval)groupMemberFirstSeenDateIntervalForChat:(OCTChat *)chat
                                               publicKeyHex:(nullable NSString *)publicKeyHex;

/**
 * KHANDAQ (docs/NETWORK.md rule 74): forgets when this device first saw the member with this key in the group, so that
 * its next sight online is its first: toxcore removed it from the group, or a ban of it came to hold there. Its row
 * stays.
 */
- (void)forgetGroupMemberFirstSeenWithPublicKeyHex:(nullable NSString *)publicKeyHex forChat:(OCTChat *)chat;

/**
 * KHANDAQ (inbox #50): the member was online until `dateInterval` (toxcore no longer lists them, they did not leave).
 */
- (void)noteGroupMemberSeenWithPublicKeyHex:(nullable NSString *)publicKeyHex
                                    forChat:(OCTChat *)chat
                                         at:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (inbox #50): the member left the group (said so, or was kicked): not one of its members any more.
 */
- (void)forgetGroupMemberWithPublicKeyHex:(nullable NSString *)publicKeyHex forChat:(OCTChat *)chat;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.5, rule 2): writes into the row of the member with `publicKeyHex`
 * in the chat whether they ask not to be shown online, when it changes. NO when the member has no row: nothing is
 * written then.
 */
- (BOOL)setGroupMemberHidesOnline:(BOOL)hidesOnline
          forChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
                     publicKeyHex:(NSString *)publicKeyHex;

/// What the row of that member says; nil when the member has no row.
- (nullable NSNumber *)groupMemberHidesOnlineForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier
                                                         publicKeyHex:(NSString *)publicKeyHex;

/// KHANDAQ (PRS-02): the keys (64 hex, lower case, as the rows keep them) of the members of the chat whose rows say
/// that they ask not to be shown online, in one read.
- (NSArray<NSString *> *)groupMemberKeysHidingOnlineForChatUniqueIdentifier:(NSString *)chatUniqueIdentifier;

- (NSUInteger)removeGroupSystemMessagesInChat:(OCTChat *)chat;

- (NSUInteger)groupSystemMessageCountForChat:(OCTChat *)chat;
- (void)setGroupPeerRole:(OCTToxGroupRole)peerRole peerId:(uint32_t)peerId chat:(OCTChat *)chat;
- (void)setGroupNotificationsSilent:(BOOL)silent forChat:(OCTChat *)chat;
- (void)setGroupPeerNotificationsSilent:(BOOL)silent peerId:(uint32_t)peerId chat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): the members muted in a group, by their key in it (lowercase
 * hex), kept with the profile. Every row of a peer with a muted key says it (peerNotificationsSilent), whichever peer
 * number it has, and a row whose number another member takes says it no more. The first time a group is read, its
 * mutes come from the rows that had them (kept by the peer number before).
 */
- (BOOL)isGroupMemberMutedWithPublicKeyHex:(NSString *)publicKeyHex chat:(OCTChat *)chat;
- (void)setGroupMemberMuted:(BOOL)muted publicKeyHex:(NSString *)publicKeyHex chat:(OCTChat *)chat;
- (NSSet<NSString *> *)groupMutedMemberKeysForChat:(OCTChat *)chat;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): the chat of a group left with its history: it loses its
 * group number (toxcore gives it to the next group) and is marked as left, in one write. -getOrCreateGroupChat... takes
 * the mark off when the group is joined again.
 */
- (void)markGroupLeftKeepingHistoryForChat:(OCTChat *)chat;
- (BOOL)isGroupLeftForChat:(OCTChat *)chat;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): the line kept with the chat of a group that removed or
 * banned us (kOCTGroupModerationLineRemoved or LineBanned), next to the mark of a group left. -getOrCreateGroupChat...
 * takes it off when the group is joined again, and it goes with the chat.
 */
- (nullable NSString *)groupOutLineForChat:(nonnull OCTChat *)chat;
- (BOOL)setGroupOutLine:(nonnull NSString *)line forChat:(nonnull OCTChat *)chat;
- (void)setGroupPeerPrivateLastReadDateInterval:(NSTimeInterval)interval peerId:(uint32_t)peerId chat:(OCTChat *)chat;
// KHANDAQ (#54): clear in-group private-message unread across the whole chat (all peer rows).
- (void)markAllGroupPrivateThreadsReadForChat:(OCTChat *)chat dateInterval:(NSTimeInterval)interval;
- (int32_t)unreadPrivateMessageCountForPeerId:(uint32_t)peerId chat:(OCTChat *)chat;
- (nullable OCTGroupPeer *)groupPeerForChat:(OCTChat *)chat peerId:(uint32_t)peerId;
- (void)removeGroupPeersForChat:(OCTChat *)chat notInPeerIds:(NSSet<NSNumber *> *)peerIds;
- (void)updateGroupPeerCount:(int32_t)peerCount forChat:(OCTChat *)chat;

/**
 * KHANDAQ (task 19A, PWR-02): the peers toxcore lists now, stored in one write that touches only what changed: a peer row
 * that is new, renamed, given another role or key, or online over a minute after its last mark; the rows of the peers
 * toxcore no longer lists; the count. A refresh that found the group as it was writes nothing, so it makes no new
 * version of the profile and wakes no screen. Each entry has @"peerId", @"name", @"role" (`OCTToxGroupRole`),
 * @"peerPublicKeyHex" and @"online"; a new row for a key takes the last name the key had in the chat (#101).
 * Returns whether anything was written.
 */
- (BOOL)storeGroupPeers:(NSArray<NSDictionary *> *)entries
                forChat:(OCTChat *)chat
              peerCount:(int32_t)peerCount
                 seenAt:(NSTimeInterval)dateInterval;

/**
 * KHANDAQ (task 19A, PWR-02): the topic, name, password, topic lock, peer limit, privacy and voice state toxcore has for
 * the group, in one write and only when one of them changed, with the rules of the single updates above (a topic
 * names a group that has no name yet; an empty name is no name).
 */
- (void)updateGroupMetadataForChat:(OCTChat *)chat
                             topic:(nullable NSString *)topic
                              name:(nullable NSString *)groupName
                          password:(nullable NSString *)password
                  topicLockEnabled:(BOOL)topicLockEnabled
                         peerLimit:(int32_t)peerLimit
                      privacyState:(OCTToxGroupPrivacyState)privacyState
                        voiceState:(OCTToxGroupVoiceState)voiceState;
- (void)updateGroupTopic:(nullable NSString *)topic forChat:(OCTChat *)chat;
/// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 29): the state of a group's photo and its JPEG (nil: none), written
/// together in place of what the chat held. NO when the chat is gone or Realm did not take it.
- (BOOL)setGroupPhotoSetAt:(uint64_t)setAt
                      size:(uint32_t)size
                      hash:(NSData *)hash
                      jpeg:(nullable NSData *)jpeg
                   forChat:(OCTChat *)chat;
- (void)updateGroupName:(nullable NSString *)groupName forChat:(OCTChat *)chat;
- (void)updateGroupPassword:(nullable NSString *)password forChat:(OCTChat *)chat;
- (void)updateGroupTopicLockEnabled:(BOOL)enabled forChat:(OCTChat *)chat;
- (void)updateGroupPeerLimit:(int32_t)peerLimit forChat:(OCTChat *)chat;
- (void)updateGroupPrivacyState:(OCTToxGroupPrivacyState)privacyState forChat:(OCTChat *)chat;
- (void)updateGroupVoiceState:(OCTToxGroupVoiceState)voiceState forChat:(OCTChat *)chat;

- (OCTMessageAbstract *)addGroupPrivateMessageWithText:(NSString *)text
                                                  type:(OCTToxMessageType)type
                                                  chat:(OCTChat *)chat
                                                peerId:(uint32_t)peerId
                                              peerName:(nullable NSString *)peerName
                                         counterpartyId:(uint32_t)counterpartyId
                                    counterpartyPubkey:(NSString *)counterpartyPubkey
                                             messageId:(OCTToxMessageId)messageId
                                              isOutgoing:(BOOL)isOutgoing;

- (void)recordGroupSyncConfirmationForOutgoingTextMessageId:(uint32_t)messageId
                                           ackerPubkeyHex:(NSString *)ackerPubkeyHex
                                                   inChat:(OCTChat *)chat;

- (void)recordGroupSyncConfirmationForOutgoingFileWithHashHex:(NSString *)msgIdHashHex
                                               ackerPubkeyHex:(NSString *)ackerPubkeyHex
                                                       inChat:(OCTChat *)chat;

- (OCTMessageAbstract *)addMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                        fileType:(OCTMessageFileType)fileType
                                        fileSize:(OCTToxFileSize)fileSize
                                        fileName:(NSString *)fileName
                                        filePath:(NSString *)filePath
                                         fileUTI:(NSString *)fileUTI
                                            chat:(OCTChat *)chat
                                          sender:(OCTFriend *)sender;

/**
 * KHANDAQ (25.12.2026, docs/LONG-TEXTS.md 4.5): as above, a file of ours to a person sorted at the moment it was dated
 * by (+[OCTSubmanagerChatsImpl datedMessages:inChat:]), as a text of ours is; 0 sorts it at the moment it is stored.
 */
- (OCTMessageAbstract *)addMessageWithFileNumber:(OCTToxFileNumber)fileNumber
                                        fileType:(OCTMessageFileType)fileType
                                        fileSize:(OCTToxFileSize)fileSize
                                        fileName:(NSString *)fileName
                                        filePath:(NSString *)filePath
                                         fileUTI:(NSString *)fileUTI
                                            chat:(OCTChat *)chat
                                          sender:(OCTFriend *)sender
                                sentDateInterval:(NSTimeInterval)sentDateInterval;

- (OCTMessageAbstract *)addMessageCall:(OCTCall *)call;

#pragma mark -  KHANDAQ (task 19 B) the marks of the chat list (OCTChatBadge, docs/DESIGN-chatlist-badges.md)

/**
 * The reaction mark of actor on message: replaced by one with emoji, or taken away when emoji is nil. A reaction that
 * does not count (OCTChatBadgeRules) is passed with nil, so a mark it replaced goes.
 */
- (void)setChatBadgeReactionOnMessage:(OCTMessageAbstract *)message
                                actor:(NSString *)actor
                                emoji:(nullable NSString *)emoji;

/// The mention mark of message, written by author; one per message.
- (void)addChatBadgeMentionOnMessage:(OCTMessageAbstract *)message author:(NSString *)author;

- (void)removeChatBadgeMentionOfMessage:(OCTMessageAbstract *)message;

- (BOOL)hasChatBadgeMentionOnMessage:(OCTMessageAbstract *)message;

/**
 * Takes the marks of a chat away: those of the messages named (nil: of every message), of kind (0: of both kinds).
 * Seen on the screen, Mark all as read, a message the log no longer has.
 */
- (void)removeChatBadgesInChatWithUniqueIdentifier:(NSString *)chatUniqueIdentifier
                          messageUniqueIdentifiers:(nullable NSArray<NSString *> *)messageUniqueIdentifiers
                                              kind:(NSInteger)kind;

/// §2.3: a key blocked takes its marks, reactions and mentions, in every chat. actor in upper case.
- (void)removeChatBadgesOfActor:(NSString *)actor;

#pragma mark -  KHANDAQ (GRP-16) the topics held for each group (OCTForumTopicBook, docs/DESIGN-group-topics.md 12.5)

/// The topics the profile holds for the group of the chat id `groupId`, by id; none for an id that is none.
- (NSDictionary<NSString *, OCTForumTopicHeld *> *)forumTopicsHeldOfGroupId:(nullable NSString *)groupId;

/**
 * Rules 18, 19 and 9 in one write: `topic` merged into what the profile holds for the topic `topicId` of the group of the
 * chat id `groupId`, within the limit, and `row`, the row of the event that set it, kept as an event taken
 * (forumTopicTaken) unless the outcome is limit. Unchanged, with nothing written, for an id of a group or of a topic that
 * is none; nil when the write failed, which changed neither.
 */
- (nullable OCTForumTopicOffer *)offerForumTopic:(OCTForumTopicHeld *)topic
                                         topicId:(NSString *)topicId
                                         groupId:(NSString *)groupId
                                      markingRow:(nullable OCTMessageAbstract *)row;

/**
 * Rules 18, 19 and 26 in one write: the topics of packets, `topics[i]` for `topicIds[i]`, offered one after another in
 * their order to what the profile holds for the group of the chat id `groupId` (OCTForumTopicBook offerTopics:...), the
 * value written once; and, when any was taken, the group's chat labelled as one with topics (OCTForumTopicPlaces, task
 * 48), whose walk of the rows stored before starts after the write. The outcome of each, in their order: unchanged for
 * each, with nothing written, for an id of a group that is none or lists of two lengths; nil when the profile has no chat
 * of the group, or the write failed, which changed nothing.
 */
- (nullable NSArray<OCTForumTopicOffer *> *)offerForumTopics:(NSArray<OCTForumTopicHeld *> *)topics
                                                    topicIds:(NSArray<NSString *> *)topicIds
                                                     groupId:(NSString *)groupId;

/// Rule 21: leaving the group forgets what the profile holds for it, in a write of its own; none when it held none.
- (void)forgetForumTopicsOfGroupId:(nullable NSString *)groupId;

@end
