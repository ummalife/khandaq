// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

FOUNDATION_EXPORT NSString *const kOCTNgcGroupFileTransferErrorDomain;

typedef NS_ENUM(NSInteger, OCTNgcGroupFileTransferError) {
    OCTNgcGroupFileTransferErrorFileTooLarge = 1,
    OCTNgcGroupFileTransferErrorMissingFile,
    OCTNgcGroupFileTransferErrorSendFailed,
    OCTNgcGroupFileTransferErrorCancelled,
};

typedef BOOL (^OCTNgcGroupFileTransferSendPacketBlock)(uint32_t groupNumber, NSData *packet, NSError **error);

// KHANDAQ (0.2.57): a packet to the member `peerId` of the group alone.
typedef BOOL (^OCTNgcGroupFileTransferSendPrivatePacketBlock)(uint32_t groupNumber,
                                                              uint32_t peerId,
                                                              NSData *packet,
                                                              NSError **error);

// KHANDAQ (audit F-5): senderPublicKeyHex is the STABLE key of the peer this file really came from
// (the BEGIN opener for a chunked transfer, the delivering peer for a single-packet one). The msgId is
// public inside the group, so the row it lands on must be matched on the key, not on the msgId alone.
// nil when toxcore cannot resolve the peer right now — callers then keep the pre-existing behaviour.
// KHANDAQ (inbox #77): offeredAt is when the offer of the file came (its BEGIN, or its one packet), in seconds since 1970:
// the moment handleIncomingPacketWithGroupNumber: was handed it on the main thread, before the hop to the queue that takes
// files in. The row of the file is dated then, as the row of a text is dated when its callback runs there. 0 when no offer
// came with this call: the last chunk of a chunked file, whose row its BEGIN made.
// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): sentAt is when the file's first packet (its one packet, or the BEGIN
// of v1 that opened it) says it was sent, in whole seconds since 1970 (OCTLargeFileRules createdSentMsOfPacket:); 0 when
// it says nothing: a sender before GRP-24, a BEGIN of v2. A new row of the file is dated by it, never after it came, and
// stands where it came; the last chunk of a chunked file hands on what its BEGIN said.
typedef void (^OCTNgcGroupFileTransferIncomingFileBlock)(uint32_t groupNumber,
                                                         uint32_t peerId,
                                                         NSString *_Nullable senderPublicKeyHex,
                                                         NSString *fileName,
                                                         NSString *filePath,
                                                         uint64_t fileSize,
                                                         NSString *msgIdHex,
                                                         NSTimeInterval offeredAt,
                                                         NSTimeInterval sentAt);

typedef void (^OCTNgcGroupFileTransferIncomingBeginBlock)(uint32_t groupNumber,
                                                          uint32_t peerId,
                                                          NSString *_Nullable senderPublicKeyHex,
                                                          NSString *fileName,
                                                          NSString *filePath,
                                                          uint64_t fileSize,
                                                          NSString *msgIdHex,
                                                          NSTimeInterval offeredAt,
                                                          NSTimeInterval sentAt);

typedef void (^OCTNgcGroupFileTransferProgressBlock)(uint32_t groupNumber,
                                                     NSString *msgIdHex,
                                                     float progress);

// KHANDAQ (0.2.57): an incoming chunked file that will never complete was dropped, with its partial file: no
// chunk came for a minute (the sender's network went, or ours and the group took longer to come back), or its
// slot was needed for another file. senderPublicKeyHex is the opener's key, as in the begin block.
typedef void (^OCTNgcGroupFileTransferIncomingDroppedBlock)(uint32_t groupNumber,
                                                            NSString *_Nullable senderPublicKeyHex,
                                                            NSString *msgIdHex);

@interface OCTNgcGroupFileTransfer : NSObject

/// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): whether a file of a member that comes in chunks is taken
/// at its BEGIN (an assembly, its chunks kept), asked on the main thread, where the Realm and the settings are, with what
/// the BEGIN says; nil takes every file, as before. One a file coming already is always taken.
@property (atomic, copy, nullable) BOOL (^incomingTakesFileBlock)
    (uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *fileName, uint64_t fileSize,
     NSString *msgIdHex);
/// KHANDAQ (inbox #106, task 14): the BEGIN of a file not taken (incomingTakesFileBlock): nothing of it is kept, and its
/// row waits for a tap (fetchIncomingFileWithGroupNumber:...). On the main thread; the path is empty.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingBeginBlock incomingWaitsTapBlock;

/// KHANDAQ (0.2.57): hears every incoming file dropped before it was complete, on the main queue like the
/// other blocks. Set it before the first packet comes.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingDroppedBlock incomingDroppedBlock;
/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a file of a member a tap asked for (Accept, Download again,
/// a file of Khandaq Community over 200 MiB) was given up with nothing of it here: its sender did not send it, as they
/// may hold it no more, or be away. On the main queue, before incomingDroppedBlock tells of the same file.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingDroppedBlock incomingNotSentAgainBlock;

/// KHANDAQ (0.2.57): the names, in lower case, the messages of the group give their files in its folder, gone or
/// not (OCTFileTools createNewGroupFilePathInDirectory:fileName:namesInUse:). Called on the main thread with the
/// directory block, for a file that is about to be stored. Set it before the first packet comes.
@property (atomic, copy, nullable) NSSet<NSString *> *(^incomingFileNamesInUseBlock)(uint32_t groupNumber);

/// KHANDAQ (0.2.57): how many members a packet to the group goes to now, for the pace of the group file packets this
/// device sends: a packet costs its bytes once for each. Called on the queues that send, never on the main one. Set it
/// before the first file goes; without it a packet costs as if it went to one member.
@property (atomic, copy, nullable) NSUInteger (^memberCountBlock)(uint32_t groupNumber);

/// KHANDAQ (0.2.57): whether a packet to the group goes to a member toxcore reaches only through a TCP relay (its
/// connection status is TCP; this device, which toxcore lists too, left out). Such a packet waits for the pace of the
/// relays too, which counts its bytes once. Called on the queues that send, never on the main one. Without it no packet
/// waits for that pace.
@property (atomic, copy, nullable) BOOL (^anyMemberRelayedBlock)(uint32_t groupNumber);
/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a member's BEGIN of v2 named the notice for old members its
 * sender sends with it, by its hash (8 bytes): that text is hidden where the BEGIN came. On the main thread, whether the
 * file is taken or not.
 */
@property (atomic, copy, nullable) void (^noticeNamedBlock)(uint32_t groupNumber, NSString *senderPublicKeyHex,
                                                             NSData *noticeHash);

/// KHANDAQ (PWR-01 step 4b, inbox #87): a packet of a file came and is handled (a SINGLE or a BEGIN taken, a CHUNK or
/// a REQUEST, and no other packet), on the main thread before its handler: the data of a file holds toxcore's pace, as
/// on Android, now that no callback of a group does.
@property (atomic, copy, nullable) void (^fileDataCameBlock)(uint32_t groupNumber);

/// KHANDAQ (0.2.57): whether toxcore reaches the member `peerId` of the group only through a TCP relay, for a packet to
/// that member alone (sendPrivatePacketBlock). Called on the queues that send, never on the main one. Without it no
/// such packet waits for the pace of the relays.
@property (atomic, copy, nullable) BOOL (^memberRelayedBlock)(uint32_t groupNumber, uint32_t peerId);

/// KHANDAQ (0.2.57): sends a packet of a group file to one member alone: the whole of a file this device sent, to a
/// member that asks for all of it (an Android that has the file's message and no BEGIN of it asks so). Called on the
/// queues that send, never on the main one. Set it before the first request comes; without it such a request is not
/// served.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivatePacketBlock;
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the peer number of the member whose key is
/// `publicKeyHex` in the group now, 0 for none: the sender a file that asks its sender alone sends its requests to
/// (fetchIncomingFileWithGroupNumber:...fromSenderAlone:). Called on the queues that send, never on the main one.
/// Without it such a file asks nobody.
@property (atomic, copy, nullable) uint32_t (^peerIdForPublicKeyBlock)(uint32_t groupNumber, NSString *publicKeyHex);
/// KHANDAQ (0.2.60): where a file this device sent the group with `msgIdHex` is on the device, while it may go again;
/// reply nil when the app keeps no such file. A member that missed chunks of a file of ours asks for them; after a
/// restart, or once the file left what this transfer keeps (24 files), the request went unanswered and the member
/// gave the file up a minute later. Called on the main thread, where the Realm lives; `reply` takes any thread.
@property (atomic, copy, nullable) void (^sentFileLookupBlock)
    (uint32_t groupNumber, NSString *msgIdHex, void (^reply)(NSString *_Nullable filePath));
/// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when the file of ours `msgIdHex` went, the moment its row is dated
/// by, in seconds since 1970; 0 for none. Asked on the main thread with sentFileLookupBlock: the BEGIN of a file of ours
/// given back after a restart says the time every BEGIN of it said. Without it that BEGIN says none.
@property (atomic, copy, nullable) NSTimeInterval (^sentFileTimeBlock)(uint32_t groupNumber, NSString *msgIdHex);
/// KHANDAQ (0.2.69, group message wakes): the offer of a file this device sends the group went out, its single packet
/// or the BEGIN of a chunked one, under the name the members get. Each time a sending of it starts, so a file sent
/// again offers itself again. Called on the queues that send, never on the main one.
@property (atomic, copy, nullable) void (^offerSentBlock)(uint32_t groupNumber, NSString *msgIdHex, NSString *fileName);
/// KHANDAQ (28.11.2026): the BEGIN of a file this device sent the group went to the member `peerId` alone, which
/// asked for the whole file (sendPrivatePacketBlock). Called on the queues that send, never on the main one.
@property (atomic, copy, nullable) void (^privateOfferSentBlock)(uint32_t groupNumber, uint32_t peerId, NSString *msgIdHex);
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 of the file of ours of v1 at
/// `filePath` whose offer is `offer` (its 01 11 or its BEGIN), to go right after each offer of it, to the members that
/// offer goes to; nil for none. A file in chunks is read for its hash here: `stop` says YES once its send is cancelled.
/// Called on the queues that send, before the offer goes, never on the main one; made once for a file in chunks and
/// kept with what this transfer keeps of it. Without it no file of ours goes with its signature.
@property (atomic, copy, nullable) NSData *_Nullable (^ownFileSignatureBlock)
    (uint32_t groupNumber, NSString *msgIdHex, NSString *filePath, NSData *offer, BOOL (^stop)(void));

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): whether a file of ours over 200 MiB goes, as v2. Off, as
/// the app's LargeFileRules.groupV2Send, nothing over 200 MiB leaves, by a send, Send again or a member's request.
@property (atomic, assign) BOOL v2SendOn;
/// KHANDAQ (task 14, part 2): the words of the notice for old members of a file of ours of v2, `fileName (size): update
/// Khandaq to get this file.` in the language of the app; its BEGIN names their hash, and no BEGIN of v2 goes without
/// them. Called on the queues that send, so it reads nothing of the Realm.
@property (atomic, copy, nullable) NSString *_Nullable (^largeFileNoticeTextBlock)(NSString *fileName, uint64_t fileSize);
/// KHANDAQ (task 14, part 2): whether the notice of the file of ours `msgIdHex` went before, in this run or one before;
/// asked on the thread that sends the file, the main one. One that went goes no more.
@property (atomic, copy, nullable) BOOL (^largeFileNoticeWentBlock)(NSString *msgIdHex);
/// KHANDAQ (task 14, part 2): the notice as an ordinary text of the group, right after the first BEGIN of v2 that went;
/// YES when toxcore took it. Called on the upload queue.
@property (atomic, copy, nullable) BOOL (^largeFileNoticeSendBlock)(uint32_t groupNumber, NSString *text);
/// KHANDAQ (task 14, part 2): the notice of the file of ours `msgIdHex` went, with `noticeHash`, which its BEGIN names.
/// On the main queue.
@property (atomic, copy, nullable) void (^largeFileNoticeSentBlock)(uint32_t groupNumber, NSString *msgIdHex, NSData *noticeHash);

- (instancetype)initWithSendPacketBlock:(OCTNgcGroupFileTransferSendPacketBlock)sendPacketBlock
                incomingFilesDirectory:(NSString *(^)(uint32_t groupNumber))incomingFilesDirectoryBlock
                   incomingBeginBlock:(nullable OCTNgcGroupFileTransferIncomingBeginBlock)incomingBeginBlock
                incomingCompleteBlock:(OCTNgcGroupFileTransferIncomingFileBlock)incomingCompleteBlock
                  transferProgressBlock:(nullable OCTNgcGroupFileTransferProgressBlock)transferProgressBlock;

- (instancetype)initWithSendPacketBlock:(OCTNgcGroupFileTransferSendPacketBlock)sendPacketBlock
                incomingFilesDirectory:(NSString *(^)(uint32_t groupNumber))incomingFilesDirectoryBlock
                    incomingFileBlock:(OCTNgcGroupFileTransferIncomingFileBlock)incomingFileBlock
    NS_UNAVAILABLE;

// KHANDAQ (audit F-5): peerPublicKeyHex identifies the peer that actually delivered the packet, so a
// chunked assembly can be bound to the peer that opened it (peerId alone is re-assigned on reconnect).
// KHANDAQ (0.2.56): call it on the main thread. The directory block is called right here, and the begin,
// complete and progress blocks come on the main queue: they may all use the Realm, which lives there.
- (void)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                           peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                       data:(NSData *)data;

- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
              progress:(nullable void (^)(float progress))progressBlock
            completion:(void (^)(BOOL success, NSError *_Nullable error))completion;
/// KHANDAQ (inbox #77): as above, and `offeredBlock` runs on the main queue once this sending's offer went to toxcore
/// (the single packet of a small file, or the BEGIN of a chunked one), before `completion`. It does not run when the
/// file stops before its offer went.
- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
               offered:(nullable void (^)(void))offeredBlock
              progress:(nullable void (^)(float progress))progressBlock
            completion:(void (^)(BOOL success, NSError *_Nullable error))completion;
/// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): as above, and each packet that starts the file, its one packet or
/// every BEGIN of v1 of it (one a member asks for again too), says `sentAt`: the moment its row is dated by, in seconds
/// since 1970, the same each time the file goes. The two above say none (0).
- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
                sentAt:(NSTimeInterval)sentAt
               offered:(nullable void (^)(void))offeredBlock
              progress:(nullable void (^)(float progress))progressBlock
            completion:(void (^)(BOOL success, NSError *_Nullable error))completion;

+ (BOOL)shouldUseChunkedTransferForFileSize:(uint64_t)fileSize;
/// KHANDAQ (0.2.60): whether a file this device sent a group, kept at `filePath`, may answer the members that ask for
/// chunks of it again: a file there, `fileSize` bytes as it went, and not changed since it went (`sentAt`, seconds since
/// 1970) give or take the 2 s steps of FAT. A file changed since would give a member chunks of two contents.
+ (BOOL)sentFileAtPath:(NSString *)filePath servableWithSize:(uint64_t)fileSize sentAt:(NSTimeInterval)sentAt;
+ (NSString *)generateMsgIdHex;

- (void)cancelSendForMsgIdHex:(NSString *)msgIdHex;

/**
 * KHANDAQ (02.12.2026, MED-13): takes back the cancel of the file of ours `msgIdHex`, for Send again on its entry. It is
 * taken back on the upload queue, once the send the cancel stopped has ended there, so that send does not go on; and
 * only if the file is not cancelled again before that. `resumed` comes then, on the main queue: a send of the file
 * after it goes, and members that ask for its chunks get them again. Nothing comes when it was cancelled again.
 */
- (void)resumeSendForMsgIdHex:(NSString *)msgIdHex resumed:(void (^)(void))resumed;

/**
 * KHANDAQ (inbox #106, task 14): Accept or Download again on a file of a member: its assembly is made from what its row
 * knows, bound to its sender's key, and the group is asked for the whole file (a REQUEST of 44 bytes with a count of 0,
 * which its sender answers with its BEGIN and every chunk to us alone, while it keeps the file); the incoming begin block
 * comes as for a BEGIN. Call it on the main thread. A file of no size, or over the cap of v1, is not fetched.
 */
- (void)fetchIncomingFileWithGroupNumber:(uint32_t)groupNumber
                       senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                 fileName:(NSString *)fileName
                                 fileSize:(uint64_t)fileSize
                                 msgIdHex:(NSString *)msgIdHex;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): as fetchIncomingFileWithGroupNumber:..., and
 * when `fromSenderAlone` the file asks its sender alone, never the whole group: that REQUEST for the whole file, then
 * those for the chunks it misses, go to the sender's peer now (peerIdForPublicKeyBlock, sendPrivatePacketBlock), and
 * none goes while the sender is not in the group. For a row of the history that keeps its author's signature.
 */
- (void)fetchIncomingFileWithGroupNumber:(uint32_t)groupNumber
                       senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                 fileName:(NSString *)fileName
                                 fileSize:(uint64_t)fileSize
                                 msgIdHex:(NSString *)msgIdHex
                          fromSenderAlone:(BOOL)fromSenderAlone;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the file `msgIdHex` that comes now asks its
 * sender alone for the chunks it misses from now on, as one fetched from its sender alone: for a row of the history that
 * keeps its author's signature, whose transfer its author's BEGIN opened. Nothing when no such file comes. Any thread.
 */
- (void)askSenderAloneForIncomingFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex;

/**
 * KHANDAQ (inbox #106, task 14): Decline or Cancel on a file of a member: its assembly goes, with its hidden file and
 * the chunks kept for it; nothing of it is asked for or kept after this, until a fetch. Nothing is sent to the group, and
 * no dropped block comes: the row is the caller's.
 */
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex;

/// KHANDAQ (0.2.57): the paths of the incoming files being written now, two per chunked file under way: where it
/// goes once complete, and its hidden file (partialPathForGroupFilePath:msgIdHex:). From any thread.
- (NSSet<NSString *> *)incomingFilePathsInProgress;

/**
 * KHANDAQ (0.2.57): the hidden file the chunks of the group file `msgIdHex`, to go to `filePath`, are written to until
 * the last one is in: ".<msgIdHex in lower case>.part" in the folder of `filePath`. Nothing is under the file's name
 * before that.
 */
+ (NSString *)partialPathForGroupFilePath:(NSString *)filePath msgIdHex:(NSString *)msgIdHex;

@end

NS_ASSUME_NONNULL_END
