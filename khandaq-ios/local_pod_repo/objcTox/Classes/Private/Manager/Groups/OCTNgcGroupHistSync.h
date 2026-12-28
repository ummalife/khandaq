// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"
#import "OCTNewMemberHistory.h"
#import "OCTNgcHistoryCatchUp.h"

@class OCTChat;
@class OCTMessageAbstract;
@class OCTNgcSignedHistory;
@class OCTGroupFileRecordPacket;

typedef BOOL (^OCTNgcGroupHistSyncIsBlockedPeerBlock)(uint32_t groupNumber, uint32_t peerId);
typedef void (^OCTNgcGroupHistSyncDeliveryReceiptBlock)(OCTChat *chat, uint32_t messageId, uint32_t peerId);
typedef void (^OCTNgcGroupHistSyncFileSyncConfirmationBlock)(OCTChat *chat, NSString *msgIdHashHex, uint32_t syncerPeerId);

typedef BOOL (^OCTNgcGroupHistSyncSendPrivatePacketBlock)(uint32_t groupNumber,
                                                          uint32_t peerId,
                                                          NSData *packet,
                                                          NSError **error);

typedef NSString *(^OCTNgcGroupHistSyncPeerNameBlock)(uint32_t groupNumber, uint32_t peerId);
typedef NSString *(^OCTNgcGroupHistSyncDefaultPeerNameBlock)(void);
typedef NSString *(^OCTNgcGroupHistSyncPeerPublicKeyBlock)(uint32_t groupNumber, uint32_t peerId);
typedef NSString *(^OCTNgcGroupHistSyncSelfPublicKeyBlock)(uint32_t groupNumber);
typedef uint32_t (^OCTNgcGroupHistSyncPeerIdForPublicKeyBlock)(uint32_t groupNumber, NSString *publicKeyHex);
typedef BOOL (^OCTNgcGroupHistSyncIsPublicGroupBlock)(uint32_t groupNumber);
typedef uint32_t (^OCTNgcGroupHistSyncSelfPeerIdBlock)(uint32_t groupNumber);
typedef NSArray<NSNumber *> *(^OCTNgcGroupHistSyncPeerIdsBlock)(uint32_t groupNumber);
typedef OCTChat *(^OCTNgcGroupHistSyncChatForGroupBlock)(uint32_t groupNumber, BOOL createIfNeeded);
typedef NSArray<OCTMessageAbstract *> *(^OCTNgcGroupHistSyncMessagesToSyncBlock)(OCTChat *chat);
typedef BOOL (^OCTNgcGroupHistSyncMessageExistsBlock)(OCTChat *chat,
                                                      uint32_t messageId,
                                                      uint32_t peerId,
                                                      NSString *senderPubkeyHex,
                                                      NSString *peerName,
                                                      NSString *text,
                                                      NSTimeInterval dateInterval);
typedef BOOL (^OCTNgcGroupHistSyncFileExistsBlock)(OCTChat *chat, NSString *msgIdHashHex);
/// `peerId` is the author's peer (0 when the author is not in the group); `relayerPubkeyHex` the key of the member whose
/// packet stores the row, the member who relayed it (KHANDAQ GRP-27, DESIGN-ngc-signed-history-sync.md section 11 rule
/// 5), nil when toxcore does not know it.
typedef OCTMessageAbstract *(^OCTNgcGroupHistSyncInsertSyncedMessageBlock)(OCTChat *chat,
                                                                           NSString *text,
                                                                           OCTToxMessageType type,
                                                                           uint32_t peerId,
                                                                           NSString *peerName,
                                                                           NSString *senderPubkeyHex,
                                                                           uint32_t messageId,
                                                                           NSTimeInterval dateInterval,
                                                                           NSString *relayerPubkeyHex);
typedef OCTMessageAbstract *(^OCTNgcGroupHistSyncInsertSyncedFileBlock)(OCTChat *chat,
                                                                         NSString *fileName,
                                                                         NSString *filePath,
                                                                         uint64_t fileSize,
                                                                         NSString *fileUTI,
                                                                         uint32_t peerId,
                                                                         NSString *peerName,
                                                                         NSString *senderPubkeyHex,
                                                                         NSString *msgIdHashHex,
                                                                         NSTimeInterval dateInterval,
                                                                         NSString *relayerPubkeyHex);
typedef NSString *(^OCTNgcGroupHistSyncIncomingFilesDirectoryBlock)(uint32_t groupNumber);
typedef NSString *(^OCTNgcGroupHistSyncFileUTIBlock)(NSString *fileName);

/// KHANDAQ (inbox #74): what a relayed text is when its author key may be one we had in the group (ownRelayedTextBlock).
typedef NS_ENUM(NSInteger, OCTNgcGroupHistSyncOwnText) {
    /// Not under a key we had in the group before the one we have now: the record goes the usual way (spec B5, B6).
    OCTNgcGroupHistSyncOwnTextNotOurs = 0,
    /// Under a key we had before, and the ledger of what we sent does not hold it: it goes the usual way, unproved (no
    /// receipt, never attributed to the key: spec B3).
    OCTNgcGroupHistSyncOwnTextUnproved = 1,
    /// One of ours: it is stored as ours, or a copy here already holds it (spec B1, B2). Nothing more is done with it.
    OCTNgcGroupHistSyncOwnTextTaken = 2,
};

typedef OCTNgcGroupHistSyncOwnText (^OCTNgcGroupHistSyncOwnRelayedTextBlock)(uint32_t groupNumber,
                                                                             uint32_t syncerPeerId,
                                                                             NSString *authorPubkeyHex,
                                                                             uint32_t messageId,
                                                                             NSData *textData,
                                                                             NSString *text);

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): what the record of a file (02 53) did here.
typedef NS_ENUM(NSInteger, OCTNgcGroupHistSyncRecord) {
    /// Nothing of it is kept.
    OCTNgcGroupHistSyncRecordDropped = 0,
    /// A new row of its file, before its bytes.
    OCTNgcGroupHistSyncRecordStored = 1,
    /// A row of its file is here, and the record names none.
    OCTNgcGroupHistSyncRecordHeld = 2,
    /// A row of its file is here, and the record, which proves its author, names it: at once, or once its bytes there
    /// have the hash the author signed.
    OCTNgcGroupHistSyncRecordNamed = 3,
};

/**
 * KHANDAQ (GRP-28): a record of a file from `serverPeerId` that passed the checks of its packet (its length and its tail,
 * a size a file of v1 has, an author that is neither us nor blocked, its time or the window of a new member's session,
 * a public group or that session's server). `peerName` is the author's name it carries, read as the name of a row of the
 * history; `sessionRow` whether it is a record of the session; `fits` whether the budget of the run takes one more row of
 * its tail (YES for the session's, which its session bounds).
 */
typedef OCTNgcGroupHistSyncRecord (^OCTNgcGroupHistSyncTakeFileRecordBlock)(uint32_t groupNumber,
                                                                             uint32_t serverPeerId,
                                                                             OCTGroupFileRecordPacket *record,
                                                                             NSString *peerName,
                                                                             BOOL sessionRow,
                                                                             BOOL fits);

/**
 * KHANDAQ (GRP-28, section 12 rule 5): the row a record made of the file `msgIdHashHex` of `authorPubkeyHex`, if it takes
 * `fileData` from `serverPeerId` now: the bytes of a 01 03, or the picture of a preview 02 62 of a new member's session
 * (`preview`). Nil when there is none, or it does not take them.
 */
typedef OCTMessageAbstract *(^OCTNgcGroupHistSyncRecordRowBlock)(OCTChat *chat,
                                                                 uint32_t groupNumber,
                                                                 uint32_t serverPeerId,
                                                                 NSString *authorPubkeyHex,
                                                                 NSString *msgIdHashHex,
                                                                 NSData *fileData,
                                                                 BOOL preview);

/// KHANDAQ (GRP-28): that row takes the bytes written at `filePath`; NO when it did not, and the file there goes.
typedef BOOL (^OCTNgcGroupHistSyncFillRecordRowBlock)(OCTMessageAbstract *row,
                                                      uint32_t groupNumber,
                                                      uint32_t serverPeerId,
                                                      NSString *filePath,
                                                      NSData *fileData,
                                                      BOOL preview);

/**
 * KHANDAQ (inbox #137): the window of a new member's open session (docs/DESIGN-history-new-members.md, rules 27 to 30),
 * which a history row from the session's server takes in place of the 200 minutes. Asked on the thread of the row.
 */
@protocol OCTNgcGroupHistSyncSessionWindow <NSObject>

/// What a history row from `peerId`, taken at `timestamp`, does against the open session of the group.
- (OCTNewMemberHistoryAccept)sessionWindowAcceptInGroupNumber:(uint32_t)groupNumber
                                                       peerId:(uint32_t)peerId
                                                    timestamp:(uint64_t)timestamp;

/// Whether one more row of the session, of `bytes`, stays within its own 500 rows and 8 MiB (rule 30).
- (BOOL)sessionWindowFitsInGroupNumber:(uint32_t)groupNumber bytes:(uint64_t)bytes;

/// A row of the session was stored as `message`: it counts for the session (rule 19) and is read (rule 29).
- (void)sessionWindowStored:(OCTMessageAbstract *)message
                     inChat:(OCTChat *)chat
                groupNumber:(uint32_t)groupNumber
                     peerId:(uint32_t)peerId
                  timestamp:(uint64_t)timestamp
                      bytes:(uint64_t)bytes;

@optional

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): whether the open session of the group takes one
/// more record of a file from `peerId`: at most 64 a session, each of which is a packet of the session that keeps it from
/// stalling. Taken when this is not implemented.
- (BOOL)sessionWindowTakesRecordInGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId;

@end

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): a packet of a serve of the history with the row it
 * is of, as the group's moderation asks of that row (-[OCTGroupModerations servesOfChatId:author:what:anchor:timeMs:]).
 * A serve is made at once and sent a packet at a time, and each packet is asked of again right before it goes: an entry
 * taken while the serve goes keeps out what is left of the rows it keeps out. `what` nil: a packet of no row asked of,
 * which goes.
 */
@interface OCTNgcHistoryServePacket : NSObject

@property (nonatomic, copy, readonly, nonnull) NSData *packet;
/// The key of the row's author in hex; nil for a row that kept none.
@property (nonatomic, copy, readonly, nullable) NSString *author;
/// kOCTGroupModerationWhatMessage or kOCTGroupModerationWhatFile; nil for a packet of no row asked of.
@property (nonatomic, copy, readonly, nullable) NSString *what;
/// The row's text or file as the moderation names it (OCTGroupModeration textAnchorOfId:, fileAnchorOfHex:).
@property (nonatomic, copy, readonly, nullable) NSData *anchor;
/// The row's time as the chat shows it, in ms since 1970.
@property (nonatomic, assign, readonly) int64_t timeMs;

/// A packet of no row asked of.
+ (nonnull instancetype)packetOfNoRow:(nonnull NSData *)packet;
- (nonnull instancetype)initWithPacket:(nonnull NSData *)packet
                                author:(nullable NSString *)author
                                  what:(nullable NSString *)what
                                anchor:(nullable NSData *)anchor
                                timeMs:(int64_t)timeMs NS_DESIGNATED_INITIALIZER;
- (nonnull instancetype)init NS_UNAVAILABLE;

@end

@interface OCTNgcGroupHistSync : NSObject

/// KHANDAQ (inbox #137): the sessions of a new member; nil keeps every row to the 200 minutes, as before.
@property (nonatomic, weak, nullable) id<OCTNgcGroupHistSyncSessionWindow> sessionWindow;

/// The packets of a serve of the 130 minutes to the member `peerId`. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md
/// section 12 rule 4): the member, whose own files get no record.
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *(^historySyncPacketsForGroupBlock)
    (uint32_t groupNumber, uint32_t peerId);

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 36): the long part of a serve to the member with the key `askerPubHex`, of its long
 * request from `since` at `now` (Unix seconds), which goes after the 130 minutes. Nil sends none. KHANDAQ (GRP-28,
 * DESIGN-ngc-signed-history-sync.md section 12 rule 4): the 130 minutes before it too, when `recent`: the records of
 * the files of both take one cap, those of the 130 minutes also when they do not go.
 */
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *(^historyLongPartPacketsForGroupBlock)
    (uint32_t groupNumber, BOOL recent, NSString *askerPubHex, uint64_t since, NSTimeInterval now);

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): whether a packet of a serve of a row still goes,
/// by the entries held now, asked right before it goes. On the main thread; nil sends every packet.
@property (nonatomic, copy, nullable) BOOL (^servesPacketBlock)(uint32_t groupNumber, OCTNgcHistoryServePacket *packet);

/**
 * KHANDAQ (docs/NETWORK.md C6 rule 35): the client of the long catch-up, which this sync is the device of (on the main
 * thread); made with the sync. Nil asks for nothing past the 130 minutes.
 */
@property (nonatomic, strong, nullable) OCTNgcHistoryCatchUpClient *catchUp;

/// KHANDAQ (rule 35): the time of the newest text or file of the group here, of either direction, neither private nor
/// a system line (Unix seconds), 0 for none; nil: none. On the main thread.
@property (nonatomic, copy, nullable) NSTimeInterval (^newestHistoryRowBlock)(uint32_t groupNumber);

/// KHANDAQ (rule 35): the keys of the members of the group online now, ours left out, in the order toxcore lists them;
/// nil: none. On the main thread.
@property (nonatomic, copy, nullable) NSArray<NSString *> *(^onlineMemberKeysBlock)(uint32_t groupNumber);

/// KHANDAQ (docs/NETWORK.md rule 74): whether the group's privacy reads as private, where the long catch-up asks,
/// serves and takes too; nil: no group is. On the main thread.
@property (nonatomic, copy, nullable) BOOL (^isPrivateGroupBlock)(uint32_t groupNumber);

/// KHANDAQ (rule 74): whether this device serves the member with the key `askerPubHex` in a private group: one it first
/// saw there and does not hold banned; nil: none. On the main thread.
@property (nonatomic, copy, nullable) BOOL (^servesPrivateCatchUpBlock)(uint32_t groupNumber,
                                                                        NSString *_Nonnull askerPubHex);

/**
 * KHANDAQ (rule 74): what this device serves in a private group to the long request from `since` at `now` (Unix
 * seconds) of the member with the key `askerPubHex`: its texts up to now, each 02 02 before its 01 02
 * (OCTNgcHistoryLongPart initPrivateWithAskerPubHex:since:now:firstSeen:); the map of a whole (02 6E) once, right
 * before the newest of its parts that goes (docs/LONG-TEXTS.md 7.5). KHANDAQ (GRP-28): the signed record (02 53) of
 * each of its files alone, in its place, and no bytes of it. Nil serves nothing there. On the main thread.
 */
@property (nonatomic, copy, nullable) NSArray<OCTNgcHistoryServePacket *> *_Nonnull
    (^historyPrivatePartPacketsForGroupBlock)(uint32_t groupNumber, NSString *_Nonnull askerPubHex, uint64_t since,
                                              NSTimeInterval now);

/**
 * KHANDAQ (inbox #74): asked first for every text record (0x02), before the anti-downgrade gate (K-01): is it one of our
 * own texts under a key we had in the group before, as the ledger of what we sent proves (OCTGroupOwnSentLedger)? Nil
 * leaves every record to the usual way, as before this property existed.
 */
@property (nonatomic, copy, nullable) OCTNgcGroupHistSyncOwnRelayedTextBlock ownRelayedTextBlock;

/**
 * KHANDAQ (inbox #88, K-01): a text record the author's own peer served (syncerIsAuthor: toxcore names the member a
 * private packet came from, and it is the one with the key the record claims), after it was stored or found stored
 * already. The text with this message id and these words under that key is the author's, as their live copy proves it
 * (inbox #72), whatever the gate decided for it. Nil names such a row by nothing more, as before this property existed.
 */
@property (nonatomic, copy, nullable) void (^authorRelayedTextBlock)(OCTChat *chat, uint32_t messageId, NSString *text,
                                                                      NSString *authorPubkeyHex);

/**
 * KHANDAQ (inbox #88, K-01): a file record the author's own peer served, once it is stored as `message`. Only the copy
 * that made the row counts: a file record has no words to compare, so a later copy of a row another member served
 * proves nothing of what that member put in it (as on Android, which names such a row at its insert only).
 */
@property (nonatomic, copy, nullable) void (^authorRelayedFileBlock)(OCTChat *chat, OCTMessageAbstract *message);

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1, version 2.1): a row of a serve is about to be stored, right
 * before its insert block: the member `serverPeerId` served it, a text by its message id (`fileIdHex` nil) or a file by
 * its id. Only that member's relayed end may name the row, within a minute. Nil: nothing is kept of where a row came from.
 */
@property (nonatomic, copy, nullable) void (^servedRowBlock)(OCTChat *chat, uint32_t groupNumber, uint32_t serverPeerId,
                                                              NSString *authorPubkeyHex, uint32_t messageId,
                                                              NSString *_Nullable fileIdHex);

/// KHANDAQ (0.2.57): the names, in lower case, the messages of the group give their files in its folder, gone or
/// not, for the name of a file the group's history brings (OCTFileTools createNewGroupFilePathInDirectory:...).
@property (nonatomic, copy, nullable) NSSet<NSString *> *(^incomingFileNamesInUseBlock)(uint32_t groupNumber);

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the records of files (02 53) a member serves us
 * alone. Nil drops every record, as before this property existed; a record is charged to the budget of the run, by
 * its tail, only when it stored a row.
 */
@property (nonatomic, copy, nullable) OCTNgcGroupHistSyncTakeFileRecordBlock takeFileRecordBlock;

/// KHANDAQ (GRP-28, rule 5): the row of a record that the file of a 01 03, or of a preview, fills before it would make a
/// row of its own. Both nil: none is filled, and such a file finds its id here, as before these properties existed.
@property (nonatomic, copy, nullable) OCTNgcGroupHistSyncRecordRowBlock recordRowBlock;
@property (nonatomic, copy, nullable) OCTNgcGroupHistSyncFillRecordRowBlock fillRecordRowBlock;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): whether the group's moderation keeps out a member's file that the
 * history brings (01 03, a file of a new member's session), by its author, its id and the time its author's app wrote
 * for it: asked before anything of it is kept, the row of a record that waits for its bytes, its copy or a row. One kept
 * out goes as a file deleted here goes (fileExistsBlock). Nil asks nothing.
 */
@property (nonatomic, copy, nullable) BOOL (^fileKeptOutBlock)(OCTChat *_Nonnull chat,
                                                              NSString *_Nullable senderPubkeyHex,
                                                              NSString *_Nonnull msgIdHashHex,
                                                              uint64_t timestamp);

/**
 * KHANDAQ (external audit #2, finding 1, step 4) — signed history, wired in as an OPTIONAL twin.
 *
 * Nil means the whole version-0x02 layer is off: nothing is signed on the way out and 0x02 records
 * are dropped on the way in exactly as before this property existed. That is deliberate — it keeps
 * the signing layer switchable from the one place that owns it (the submanager) without a second
 * flag that could disagree with it.
 */
@property (nonatomic, strong, nullable) OCTNgcSignedHistory *signedHistory;

- (instancetype)initWithSendPrivatePacketBlock:(OCTNgcGroupHistSyncSendPrivatePacketBlock)sendPrivatePacketBlock
                          peerPublicKeyBlock:(OCTNgcGroupHistSyncPeerPublicKeyBlock)peerPublicKeyBlock
                            peerNameForPeerIdBlock:(OCTNgcGroupHistSyncPeerNameBlock)peerNameForPeerIdBlock
                           defaultPeerNameBlock:(OCTNgcGroupHistSyncDefaultPeerNameBlock)defaultPeerNameBlock
                         selfPublicKeyBlock:(OCTNgcGroupHistSyncSelfPublicKeyBlock)selfPublicKeyBlock
                    peerIdForPublicKeyBlock:(OCTNgcGroupHistSyncPeerIdForPublicKeyBlock)peerIdForPublicKeyBlock
                           isPublicGroupBlock:(OCTNgcGroupHistSyncIsPublicGroupBlock)isPublicGroupBlock
                              selfPeerIdBlock:(OCTNgcGroupHistSyncSelfPeerIdBlock)selfPeerIdBlock
                              peerIdsBlock:(OCTNgcGroupHistSyncPeerIdsBlock)peerIdsBlock
                           chatForGroupBlock:(OCTNgcGroupHistSyncChatForGroupBlock)chatForGroupBlock
                        messagesToSyncBlock:(OCTNgcGroupHistSyncMessagesToSyncBlock)messagesToSyncBlock
                           messageExistsBlock:(OCTNgcGroupHistSyncMessageExistsBlock)messageExistsBlock
                             fileExistsBlock:(OCTNgcGroupHistSyncFileExistsBlock)fileExistsBlock
                    insertSyncedMessageBlock:(OCTNgcGroupHistSyncInsertSyncedMessageBlock)insertSyncedMessageBlock
                       insertSyncedFileBlock:(OCTNgcGroupHistSyncInsertSyncedFileBlock)insertSyncedFileBlock
                  incomingFilesDirectoryBlock:(OCTNgcGroupHistSyncIncomingFilesDirectoryBlock)incomingFilesDirectoryBlock
                               fileUTIBlock:(OCTNgcGroupHistSyncFileUTIBlock)fileUTIBlock
                        isBlockedPeerBlock:(OCTNgcGroupHistSyncIsBlockedPeerBlock)isBlockedPeerBlock
                   deliveryReceiptBlock:(OCTNgcGroupHistSyncDeliveryReceiptBlock)deliveryReceiptBlock
              fileSyncConfirmationBlock:(OCTNgcGroupHistSyncFileSyncConfirmationBlock)fileSyncConfirmationBlock;

- (void)handleIncomingPrivatePacketWithGroupNumber:(uint32_t)groupNumber
                                            peerId:(uint32_t)peerId
                                              data:(NSData *)data;

/**
 * KHANDAQ (inbox #137): a file of a new member's session, a preview (`02 62`) or a voice note put together (`02 63`,
 * `02 64`), kept as a file of history sync is kept (rule 28): the author's own and deleted checks, the same id, stored
 * as relayed and named by the author's own serve only, outside the budget of the run and read. Nil when nothing was
 * stored: a file with this id is here already, or the author is blocked.
 */
- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the same; a `preview` (02 62) right after the
 * record of its file gives the row that record made its picture, as a preview (docs/DESIGN-history-new-members.md rule
 * 31), and returns that row. A voice note makes no row where its file has one, as before.
 */
- (nullable OCTMessageAbstract *)storeNewMemberFileWithGroupNumber:(uint32_t)groupNumber
                                                            peerId:(uint32_t)peerId
                                                   senderPubkeyHex:(NSString *)senderPubkeyHex
                                                         timestamp:(uint64_t)timestamp
                                                          peerName:(nullable NSString *)peerName
                                                          fileName:(NSString *)fileName
                                                      msgIdHashHex:(NSString *)msgIdHashHex
                                                          fileData:(NSData *)fileData
                                                           preview:(BOOL)preview;

- (void)handlePeerJoinedWithGroupNumber:(uint32_t)groupNumber peerId:(uint32_t)peerId;

- (void)handleGroupConnectedWithGroupNumber:(uint32_t)groupNumber;

- (void)sendDeliveryReceiptForMessageId:(uint32_t)messageId
                            groupNumber:(uint32_t)groupNumber
                           senderPeerId:(uint32_t)senderPeerId;

- (void)scheduleBroadcastHistoryToAllPeersWithGroupNumber:(uint32_t)groupNumber;

- (nullable NSData *)buildSyncPacketForMessage:(OCTMessageAbstract *)message groupNumber:(uint32_t)groupNumber;

/**
 * The same build, additionally handing back the signed (version 0x02) twin of the very same row.
 *
 * The out-parameter exists so that the signed record can NEVER be derived from a second look at the
 * message. Author, peer name, message id and timestamp would each have to be resolved again — through
 * the volatile groupSenderPeerId, the live roster, the self-key fallback — and any of those can answer
 * differently a moment later (NGC re-issues peer ids, a peer renames, a row is re-resolved after the
 * author left). The signature would then attest to a row nobody sent, which is strictly worse than no
 * signature at all: a receiver counts it as a FAILED verification, not as an old client.
 *
 * @param signedTwin receives the signed packet, or nil when there is none — a file row, someone else's
 *                   text, or signedHistory being unset. NULL is allowed and means "unsigned only".
 * @return the unsigned packet exactly as the selector above returns it. It, not the twin, is what
 *         inserts the row on the far side, so it is emitted first and is never withheld because
 *         signing failed.
 */
- (nullable NSData *)buildSyncPacketForMessage:(OCTMessageAbstract *)message
                                    groupNumber:(uint32_t)groupNumber
                                     signedTwin:(NSData **)signedTwin;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the author's name the 01 03 of the file of
 * `message` goes under, as its 25 bytes carry it without the zeros after it; the record of the file (02 53) carries the
 * same. It reads the message and asks toxcore, never the profile's realm, so the realm's own queue calls it.
 */
- (NSData *)fileAuthorNameOfMessage:(OCTMessageAbstract *)message groupNumber:(uint32_t)groupNumber;

@end

