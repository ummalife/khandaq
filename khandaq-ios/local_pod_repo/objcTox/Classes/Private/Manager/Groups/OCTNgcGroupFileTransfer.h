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
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group of a file of ours had no member to send it to
    // (memberToSendToBlock): it waits for one, and sent again it goes on from the chunk it reached.
    OCTNgcGroupFileTransferErrorNoMember,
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

// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the sender of an incoming file of chunks is not in the group, and
// the file waits for them with what came (`away` YES); or it waits no more: a packet of theirs came for it, they are in
// the group again, or the file ended (NO). senderPublicKeyHex is the key of its row, as in the dropped block.
typedef void (^OCTNgcGroupFileTransferIncomingSenderAwayBlock)(uint32_t groupNumber,
                                                               NSString *_Nullable senderPublicKeyHex,
                                                               NSString *msgIdHex,
                                                               BOOL away);

// KHANDAQ (MED-16): an incoming file of chunks was given up for want of room for the bytes it misses (`missingBytes`)
// and max(5 %, 100 MB); fileName is the name its BEGIN gave it.
typedef void (^OCTNgcGroupFileTransferIncomingNoRoomBlock)(uint32_t groupNumber,
                                                           NSString *_Nullable senderPublicKeyHex,
                                                           NSString *msgIdHex,
                                                           NSString *fileName,
                                                           uint64_t missingBytes);

// KHANDAQ (GRP-16, docs/PARITY.md, inbox #77): the begin or the complete block of a member's file whose row was
// written as its offer came (incomingOfferedRowBlock), with the id of that row, rowId: the row the file comes into.
typedef void (^OCTNgcGroupFileTransferIncomingRowBlock)(uint32_t groupNumber,
                                                        uint32_t peerId,
                                                        NSString *_Nullable senderPublicKeyHex,
                                                        NSString *fileName,
                                                        NSString *filePath,
                                                        uint64_t fileSize,
                                                        NSString *msgIdHex,
                                                        NSTimeInterval offeredAt,
                                                        NSTimeInterval sentAt,
                                                        NSString *rowId);

@class OCTGroupFileSources;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): a row of the history that keeps its
 * author's signature, as the app tells the transfer of it (sourcedFileBlock): its bytes come from its sources alone,
 * and the whole is taken only with the hash its author signed.
 */
@interface OCTNgcSourcedFile : NSObject

/// The key of its author, whose row it is, 64 hex digits.
@property (nonatomic, copy) NSString *authorKeyHex;
/// The hash of the whole file its author signed, 32 bytes.
@property (nonatomic, copy) NSData *signedSha256;
/// Whether the BEGIN asked about says the name, the size and the tail its author signed.
@property (nonatomic, assign) BOOL beginAsSigned;

@end

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): what rule 7
 * says of one send of a file of ours, its first send, a send again or its resume (ownSendRuleBlock): whether
 * it decides for the file and, while it does, the members the file goes to. The send asks it before each of its
 * packets, on the queue that sends: it answers at once, from what it holds, and never waits for the main thread.
 * KHANDAQ (GRP-28, rule 7, 29.12.2026): and of a send of a file to the one member that asked for it, a file of ours
 * (memberSendRuleBlock) or another member's held here (serveTheirFileAtPath:...rule:).
 */
@protocol OCTNgcOwnSendRule <NSObject>

/// Whether rule 7 decides for the file now, in a group whose privacy reads as private now (`privateGroup`) or not.
- (BOOL)decidesInPrivateGroup:(BOOL)privateGroup NS_SWIFT_NAME(decides(privateGroup:));
/// Whether the file goes to the member of `memberKey`, 64 hex digits of any case, while rule 7 decides; NO for none.
- (BOOL)admitsMemberKey:(nullable NSString *)memberKey NS_SWIFT_NAME(admits(memberKey:));

@end

@interface OCTNgcGroupFileTransfer : NSObject

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): where the bytes of the rows of the history
 * that keep their authors' signatures come from in this run: the app tells it of the members whose records said they
 * hold a file, and the transfer asks one source at a time, alone (fetchSourcedFileWithGroupNumber:...).
 */
@property (nonatomic, strong, readonly) OCTGroupFileSources *sources;

/**
 * KHANDAQ (GRP-28, rules 6 and 7): the row of the history the file of a BEGIN of v1 that comes is, when that row keeps
 * its author's signature (OCTNgcSourcedFile); nil for any other file, which comes as before. Asked on the main thread,
 * where the Realm is, before anything else is asked of the BEGIN, with the key of the member it came from and the whole
 * BEGIN: that member's own row with the id when there is one, else a row of another author with the id, whose file
 * that member may hold. Such a BEGIN is taken only from the source asked: its author's while no other member is asked;
 * another member's only for the file that comes of that row, from the member asked whose record said it holds the
 * file, with the name, the size and the tail its author signed. Without it every BEGIN comes as before.
 */
@property (atomic, copy, nullable) OCTNgcSourcedFile *_Nullable (^sourcedFileBlock)
    (uint32_t groupNumber, NSString *msgIdHex, NSString *fromKeyHex, NSData *begin);

/// KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 2): whether a file of a member that comes in chunks is taken
/// at its BEGIN (an assembly, its chunks kept), asked on the main thread, where the Realm and the settings are, with what
/// the BEGIN says; nil takes every file, as before. One a file coming already is always taken.
@property (atomic, copy, nullable) BOOL (^incomingTakesFileBlock)
    (uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *fileName, uint64_t fileSize,
     NSString *msgIdHex);
/// KHANDAQ (inbox #106, task 14): the BEGIN of a file not taken (incomingTakesFileBlock): nothing of it is kept, and its
/// row waits for a tap (fetchIncomingFileWithGroupNumber:...). On the main thread; the path is empty.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingBeginBlock incomingWaitsTapBlock;
/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): whether a file of one packet or a BEGIN of a member is
/// kept out by the group's moderation, asked by the member that sends it and the file's id, on the main thread, before
/// anything else is asked of it but the notice of v2 it names; YES keeps nothing of it, no row and no transfer, as no
/// file came. nil keeps nothing out.
@property (atomic, copy, nullable) BOOL (^incomingKeptOutBlock)
    (uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *msgIdHex);
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether the file `msgIdHex` of the member `senderPublicKeyHex` (the
/// key of its row: its author's for a row of the history) was stopped or deleted here. A BEGIN of such a file is
/// answered with a STOP to the member that sent it, alone, at most once in 5 s for the file and that member, and goes
/// on as before: a sender keeps a STOP in memory only. Asked on the main thread, where the Realm is, after the
/// moderation and the source of the BEGIN; nil answers no BEGIN.
@property (atomic, copy, nullable) BOOL (^incomingStoppedHereBlock)
    (uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex);

/// KHANDAQ (0.2.57): hears every incoming file dropped before it was complete, on the main queue like the
/// other blocks. Set it before the first packet comes.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingDroppedBlock incomingDroppedBlock;
/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): a file of a member a tap asked for (Accept, Download again,
/// a file of Khandaq Community over 200 MiB) was given up with nothing of it here: its sender did not send it, as they
/// may hold it no more, or be away. On the main queue, before incomingDroppedBlock tells of the same file.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingDroppedBlock incomingNotSentAgainBlock;
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file of chunks whose sender is not in the group
/// (peerIdForPublicKeyBlock) keeps its part and waits for them, asking nothing and counting no silence meanwhile, up to
/// 24 hours; once they are back it asks at once for what it misses, from its first missing chunk. This hears the wait
/// start and end, on the main queue, an end before incomingDroppedBlock tells of the same file.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingSenderAwayBlock incomingSenderAwayBlock;
/// KHANDAQ (MED-16): such a file is given up when the volume has no room for the bytes it misses and max(5 %, 100 MB),
/// looked at when its wait starts, each minute of it and before it asks again once its sender is back. This hears it,
/// on the main queue, before incomingDroppedBlock tells of the same file.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingNoRoomBlock incomingNoRoomBlock;

/// KHANDAQ (GRP-16, docs/PARITY.md, inbox #77): the row of a member's file, written as its offer comes, as on
/// Android: a file of one packet or a BEGIN this transfer takes is told here, on the main thread, after the downloads
/// rule and before the hop to the queue that takes files in, with what its offer says (the size of the whole file for a
/// BEGIN of v2) and when it came. A text its sender sends right after it, the caption of a photo, is stored after its
/// row then: its callback waits on the main thread behind this one. Returns the id of the row written, or nil when none
/// was; the begin, complete and dropped blocks of the file then carry that id (the blocks below, in place of the
/// others). Not told of a BEGIN of a row of the history that keeps its author's signature (sourcedFileBlock), nor of a
/// file this transfer would not take in: one coming or complete here lately, a packet or a BEGIN that does not hold.
/// nil writes no row: the row comes with the begin or the complete block, as before.
@property (atomic, copy, nullable) NSString *_Nullable (^incomingOfferedRowBlock)
    (uint32_t groupNumber, uint32_t peerId, NSString *_Nullable senderPublicKeyHex, NSString *fileName,
     uint64_t fileSize, NSString *msgIdHex, NSTimeInterval offeredAt, NSTimeInterval sentAt, BOOL onePacket);
/// KHANDAQ (GRP-16): the begin block of a file whose row incomingOfferedRowBlock wrote, in place of the other.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingRowBlock incomingBeginOfRowBlock;
/// KHANDAQ (GRP-16): the complete block of such a file, in place of the other.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferIncomingRowBlock incomingCompleteOfRowBlock;
/// KHANDAQ (GRP-16): the dropped block of such a file, in place of the other, with the id of its row. Told too, on the
/// main queue, when the queue takes nothing of the offer that wrote the row (no room for another file that comes, its
/// part or its file not written): the row ends as a file that came to nothing ends.
@property (atomic, copy, nullable) void (^incomingDroppedOfRowBlock)
    (uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *msgIdHex, NSString *rowId);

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

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether a packet to the group reaches a member now: toxcore has one
/// confirmed besides this device, and our own node is online (toxcore keeps members confirmed for a while after the
/// network goes, and takes the packets for nobody). A file of ours whose group has none for 5 s stops before its next
/// packet and ends with OCTNgcGroupFileTransferErrorNoMember; sent again in this run, it goes on from the chunk it
/// reached, after its BEGIN, as Android's waitForMember. Called on the upload queue, never on the main one. Without it
/// every group has a member.
@property (atomic, copy, nullable) BOOL (^memberToSendToBlock)(uint32_t groupNumber);
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members a packet of a file of ours to the group goes to, by
/// their keys in upper case: the peers toxcore confirmed but this device. A send of a file of ours to the group ends as
/// one that went whole once each of them stopped it (STOP) and none asked for it again; while one did not, it goes on
/// to the group. Asked only once a member stopped the file, on the queues that send, never on the main one. Without it
/// no send ends so.
@property (atomic, copy, nullable) NSSet<NSString *> *_Nullable (^memberKeysToSendToBlock)(uint32_t groupNumber);
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the place the send of a file of ours in chunks reached, kept for a
/// restart of the app: its last chunk sent, given here once every 32 chunks (about 1.2 MB), on the upload queue, once
/// that chunk went; never for a file cancelled, nor once cancelSendForMsgIdHex: returned. The app keeps it with the
/// file (OCTNgcKeyValue) until the file went whole or was cancelled. Without it nothing is kept.
@property (atomic, copy, nullable) void (^keepOwnSendPlaceBlock)(uint32_t groupNumber, NSString *msgIdHex,
                                                                  NSUInteger lastChunk);
/// KHANDAQ (MED-16): the place an earlier run of the app kept for the file of ours `msgIdHex` (keepOwnSendPlaceBlock),
/// its last chunk sent, or -1 for none; asked on the thread of the caller of sendFileAtPath:..., where the app keeps
/// it. A send of a file this run has not sent goes on after it, after its BEGIN, and a member asks for what it missed;
/// a place that names no chunk of the file is not taken, and in a run that sent the file its own place counts, as
/// before. Without it such a file goes from its start.
@property (atomic, copy, nullable) NSInteger (^keptOwnSendPlaceBlock)(uint32_t groupNumber, NSString *msgIdHex);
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
/// member that asks for all of it (an Android that has the file's message and no BEGIN of it asks so). KHANDAQ (MED-16,
/// docs/LARGE-FILES.md section 5): and the chunks of it a member asks for again, to that member. Called on the queues
/// that send, never on the main one. Set it before the first request comes; without it such a request is not served.
@property (atomic, copy, nullable) OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivatePacketBlock;
/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the peer number of the member whose key is
/// `publicKeyHex` in the group now, 0 for none: the source a row of the history that keeps its author's signature asks
/// alone, its author or a member that holds the file (fetchSourcedFileWithGroupNumber:...). Called on the queues that
/// send, never on the main one. Without it such a file asks nobody. KHANDAQ (MED-16): it says too whether the sender of
/// a member's file that comes is in the group (incomingSenderAwayBlock); without it they always count as there.
@property (atomic, copy, nullable) uint32_t (^peerIdForPublicKeyBlock)(uint32_t groupNumber, NSString *publicKeyHex);
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether toxcore has confirmed the peer `peerId` of the group, as
/// the list of its members has them: the sender of a member's file that comes is in the group only then, and so is a
/// source of a row of the history that keeps its author's signature (GRP-28, DESIGN-ngc-signed-history-sync.md
/// section 12 rule 6). A member it timed out is listed again at once, unconfirmed, while it tries to reach them (the
/// saved members of a group this device is left alone in, the announces of a public one), and
/// peerIdForPublicKeyBlock finds them: such a file took its sender for there and was given up after its minute of
/// silence, and such a row asked a source that could not answer. Called on the queues that send, never on the main
/// one. Without it a peer peerIdForPublicKeyBlock finds counts as there.
@property (atomic, copy, nullable) BOOL (^peerConfirmedBlock)(uint32_t groupNumber, uint32_t peerId);
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the chat id of the group the number `groupNumber` names now, as
/// toxcore has it; nil for none, and for a group this device leaves or deletes. With `peerKeyHex`, also the key of the
/// member its peer `peerId` names there now, nil for none, in the same step. A request for a file of ours is answered,
/// and each packet of a file goes, only while the number still names the group of the file, and a packet to one member
/// alone only while its peer id still names the member it went to first: a file ends at its next packet otherwise, and
/// a request for chunks whose peer id names no member gets nothing. A file of ours is kept for the group its number
/// named when it was found, and found again under the number the group has when a member asks there. Called on the main
/// thread and on the queues that send. Without it every number names the group of the file, and every peer id its
/// member.
@property (atomic, copy, nullable) NSString *_Nullable (^groupChatIdHexBlock)
    (uint32_t groupNumber, uint32_t peerId, NSString *_Nullable *_Nullable peerKeyHex);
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
/// asked for the whole file (sendPrivatePacketBlock). Called on the queues that send, never on the main one. KHANDAQ
/// (GRP-28, rule 7): and to a member a send that goes to members alone goes to (ownSendRuleBlock).
@property (atomic, copy, nullable) void (^privateOfferSentBlock)(uint32_t groupNumber, uint32_t peerId, NSString *msgIdHex);
/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): what rule 7
 * says of a send of the file of ours `msgIdHex` that starts (OCTNgcOwnSendRule), which the file goes by; nil
 * where it never decides for the file. Asked on the thread of the caller of sendFileAtPath:..., as
 * keptOwnSendPlaceBlock. Before each packet of the send, and again as the pace lets it go, the rule is asked whether it
 * decides, with the privacy of the group read then (groupReadsPrivateBlock). From the first packet it decides at, the
 * send goes to members alone to its end, and nothing more of it to the group: to each member online
 * (membersOnlineBlock) the rule lets the file go to while it decides, and to each member online once it no longer
 * does, a packet to a member only while that holds as the pace lets it go. A member it goes to alone for the first
 * time in the send, or again once it was gone or stopped the file, gets its BEGIN, its 02 52 and what goes with them
 * (privateOfferSentBlock) alone before its next chunk; a member that stopped the file (STOP) gets nothing more of it
 * until it asks for it again, and the send ends as one that went whole once each member left did. With no member to
 * go to for 5 s, the send stops before its next packet, ends with OCTNgcGroupFileTransferErrorNoMember and waits for
 * one. Without it every send goes to the group. A file of one packet goes as a file in chunks goes, as its BEGIN and
 * its one chunk, once the rule decides for it as its send starts or as the pace lets its 01 11 go; else as its 01 11,
 * to the group.
 */
@property (atomic, copy, nullable) id<OCTNgcOwnSendRule> _Nullable (^ownSendRuleBlock)(uint32_t groupNumber,
                                                                                       NSString *msgIdHex);
/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5, 29.12.2026):
 * what rule 7 says of a send of the file of ours `msgIdHex` to the one member of `memberKey` that asked for it, the
 * whole file or the chunks it asked for (OCTNgcOwnSendRule); nil where it never decides for the file. Called on the
 * main thread: as a request of a file this transfer holds comes, or once a request that waited for its file is to be
 * answered, the request going on after it on the queue of the packets; neither waits for the other. Before each packet
 * of such a send, as the pace lets it go, the rule is asked whether it decides, with the privacy of the group read then
 * (groupReadsPrivateBlock), and while it does whether it lets the file go to that member: once it does not, nothing
 * more of the send goes, as when a packet does not go to that member. Without it such a send goes as before.
 */
@property (atomic, copy, nullable) id<OCTNgcOwnSendRule> _Nullable (^memberSendRuleBlock)(uint32_t groupNumber,
                                                                                          NSString *msgIdHex,
                                                                                          NSString *memberKey);
/// KHANDAQ (GRP-28, rule 7): whether the privacy of the group reads as private now, for each packet of a send of a
/// file of ours that ownSendRuleBlock answered. Called on the upload queue, never on the main one. Without it the
/// group reads as private. KHANDAQ (29.12.2026): and of a send of a file to the one member that asked for it with a
/// rule (memberSendRuleBlock, serveTheirFileAtPath:...rule:), on the queue that sends it.
@property (atomic, copy, nullable) BOOL (^groupReadsPrivateBlock)(uint32_t groupNumber);
/// KHANDAQ (GRP-28, rule 7): the members online now, each by its peer id with its key in upper case: the peers toxcore
/// confirmed but this device, and none while our own node is not online. Called on the upload queue, never on the main
/// one. Without it a send that goes to members alone has none to go to.
@property (atomic, copy, nullable) NSDictionary<NSNumber *, NSString *> *_Nullable (^membersOnlineBlock)
    (uint32_t groupNumber);
/// KHANDAQ (GRP-28, rule 7): a send of a file of ours that went to members alone before its first chunk sent its BEGIN
/// to one member at least: once in the send, in place of offerSentBlock. Called on the queues that send, never on the
/// main one.
@property (atomic, copy, nullable) void (^offerSentAloneBlock)(uint32_t groupNumber, NSString *msgIdHex,
                                                                NSString *fileName);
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
/// KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): whether the caption of a file of ours goes in the fields of its
/// BEGIN where rule 7 decides for the file as its first BEGIN goes (ownCaptionWayBlock). Off, as the app's
/// LargeFileRules.groupCaptionFieldsSend, every BEGIN of ours goes as before: made with its 02 52 before rule 7 is
/// weighed and a member waited for, byte for byte as it was.
@property (atomic, assign) BOOL captionFieldsSendOn;
/// KHANDAQ (GRP-37, One way a file): with captionFieldsSendOn, the BEGIN of our file `msgIdHex` that goes now, `begin`
/// as it was made (sentContextOfFileAtPath:...), as the way of its caption says, the way taken by the first BEGIN of
/// the file to go: `begin`, `begin` with the bytes its caption goes in, or nil when no BEGIN goes, and the next one
/// takes the way again. `alone`: it goes to members alone as rule 7 decides for it. Called on the queues that send,
/// after a member is there and right before the BEGIN goes, its 02 52 made after it; never on the main thread.
@property (atomic, copy, nullable) NSData *_Nullable (^ownCaptionWayBlock)
    (uint32_t groupNumber, NSString *msgIdHex, NSData *begin, NSString *filePath, BOOL alone);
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
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history that keeps its author's
 * signature asks for its bytes: from its sources (sources), one at a time, each alone, never the whole group nor each
 * member (#126): the author with a REQUEST (01 14), any other member with 02 54 (OCTGroupFileHolderRequest). The source
 * asked stays the one while it is in the group, sent no bytes of the file with another hash and was not silent for a
 * minute; then the next is asked, the whole file first, and the bytes another source sent go. The whole is taken only
 * with `signedSha256`: bytes with another hash go at once, and the member that sent them, the author too, is not asked
 * for the file again. With no source in the group nothing is asked, and the file is given up after a minute of nothing,
 * as any file. Call it on the main thread; the incoming begin block comes as for a fetch, with the author's key.
 */
- (void)fetchSourcedFileWithGroupNumber:(uint32_t)groupNumber
                     authorPublicKeyHex:(NSString *)authorPublicKeyHex
                               fileName:(NSString *)fileName
                               fileSize:(uint64_t)fileSize
                               msgIdHex:(NSString *)msgIdHex
                           signedSha256:(NSData *)signedSha256;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): another member's file of v1 this device holds,
 * at `filePath`, goes to the member `peerId` that asked it alone (02 54), as a file of ours goes to a member that asks
 * for it whole: when `chunks` is nil, a BEGIN as its author's, with its id, `created` (the time its author signed),
 * `signedName` (the bytes the author's signature covers, cut at 255) and `tail`, then all its chunks; else the chunks
 * asked, which join a send of the file to that member that runs. To that member alone, at the pace of the group files,
 * never with a 02 52, which is its author's alone. Any thread; it goes on a queue of its own.
 */
- (void)serveTheirFileAtPath:(NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
                    msgIdHex:(NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                  signedName:(NSData *)signedName
                     created:(uint32_t)created
                        tail:(NSData *)tail
                      chunks:(nullable NSIndexSet *)chunks;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): as
 * serveTheirFileAtPath:groupNumber:peerId:msgIdHex:fileSize:signedName:created:tail:chunks:, and before each of its
 * packets, as the pace lets it go, rule 7 alone is asked again for that member with `rule` (OCTNgcOwnSendRule), the
 * privacy of the group read then (groupReadsPrivateBlock): once it no longer lets the file go to that member, nothing
 * more of it goes. What else a holder weighs was weighed as the member asked. A send of the file to that member that
 * runs keeps its own. nil, as before.
 */
- (void)serveTheirFileAtPath:(NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
                    msgIdHex:(NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                  signedName:(NSData *)signedName
                     created:(uint32_t)created
                        tail:(NSData *)tail
                      chunks:(nullable NSIndexSet *)chunks
                        rule:(nullable id<OCTNgcOwnSendRule>)rule;

/// KHANDAQ (GRP-28, rule 7): whether a send of another member's file `msgIdHex` to the member `peerId` is queued or
/// runs (serveTheirFileAtPath:...). Any thread.
- (BOOL)servesTheirFileWithMsgIdHex:(NSString *)msgIdHex groupNumber:(uint32_t)groupNumber toPeerId:(uint32_t)peerId;

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the sends of other members' files to members of the group
/// `groupNumber` (serveTheirFileAtPath:...) end, as a STOP of their member ends one: none takes a chunk more, and each
/// ends at the packet it holds. Their number, those queued among them. Any thread.
- (NSUInteger)endTheirServesInGroupNumber:(uint32_t)groupNumber;

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rules 2 and 4): the sends of files of ours to members of the group
/// `groupNumber` again, of the chunks they asked for or of the whole file to one of them, end: none takes a chunk more,
/// and each ends at the packet it holds. Nothing of a file is marked: a member that asks for it later is served as
/// before. Their number. Any thread.
- (NSUInteger)endOwnServesInGroupNumber:(uint32_t)groupNumber;

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): whether a send of our file `msgIdHex` in this run handed
/// its last packet to toxcore: the file went whole, its send ending or ended. Any thread.
- (BOOL)ownSendWentWholeForMsgIdHex:(NSString *)msgIdHex;

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 4): forgets what this transfer kept of the files of ours sent
/// to the group `groupNumber`, as a restart of the app does: a member that asks for one later is answered once the app
/// finds it again (sentFileLookupBlock), under the number of the request. On sendQueue, after what went there before
/// and before a request that comes later. Any thread.
- (void)forgetOwnFilesOfGroupNumber:(uint32_t)groupNumber;

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): `block` runs once on the main thread: with YES once the sends of
/// other members' files queued or running now have ended, or with NO after `seconds`, whichever comes first. Any
/// thread.
- (void)afterTheirServesEndWithin:(NSTimeInterval)seconds run:(void (^)(BOOL ended))block;

/// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): `block` runs once on the main thread: with YES once the
/// stops of files of members asked now have run, their STOPs handed to toxcore
/// (stopIncomingFileWithGroupNumber:msgIdHex:tellingAuthor:fileSize:), or with NO after `seconds`, whichever comes
/// first. Any thread.
- (void)afterStopsGoWithin:(NSTimeInterval)seconds run:(void (^)(BOOL went))block;

/// KHANDAQ (GRP-28, rule 7): the chunks a BEGIN of v1 says for a file of `fileSize` bytes.
+ (NSUInteger)chunksOfFileSize:(uint64_t)fileSize;

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the key of the place the send of the file of ours `msgIdHex` to the
/// group `chatIdHex` kept (keepOwnSendPlaceBlock), as Android keeps it in g_opts: "kqngcresume_", then the group's id
/// and the file's in lower case with "|" between them; nil when either is empty.
+ (nullable NSString *)ownSendPlaceKeyForGroupChatIdHex:(nullable NSString *)chatIdHex
                                               msgIdHex:(nullable NSString *)msgIdHex;
/// KHANDAQ (MED-16): what every such key starts with.
+ (NSString *)ownSendPlaceKeyPrefix;
/// KHANDAQ (MED-16): the chunk a kept place says, written as its digits; -1 for anything else.
+ (NSInteger)ownSendPlaceChunkOfValue:(nullable NSString *)value;

/**
 * KHANDAQ (inbox #106, task 14): Decline or Cancel on a file of a member: its assembly goes, with its hidden file and
 * the chunks kept for it; nothing of it is asked for or kept after this, until a fetch. Nothing is sent to the group, and
 * no dropped block comes: the row is the caller's.
 */
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): as stopIncomingFileWithGroupNumber:msgIdHex:, for a file
 * stopped here before all of it came (Cancel, Decline, its row deleted here), and the members that send it are told
 * so, each alone and once, with a STOP in the version of the file: its author, `authorPublicKeyHex`, and the member its
 * bytes come from when that is another. A member not in the group is not told: its next BEGIN of the file is answered
 * (incomingStoppedHereBlock). The version is that of the file that comes, else that of `fileSize`.
 */
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber
                               msgIdHex:(NSString *)msgIdHex
                          tellingAuthor:(nullable NSString *)authorPublicKeyHex
                               fileSize:(uint64_t)fileSize;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a STOP that came to this device alone, from the member
 * `peerId` whose key is `peerPublicKeyHex`. It is kept only while a send of its file goes from here: the send of a file
 * of ours, a resend of its chunks, the whole of it to a member, or another member's file to a member. A whole file, the
 * chunks that member asked for again and another member's file to that member end at their next packet; a send to the
 * group ends once each member it goes to stopped it (memberKeysToSendToBlock). The member's STOP stays in memory until
 * it asks for the file again (memberAsksAgainForFileWithGroupNumber:...), after the send ends too. A STOP that comes to
 * the group is dropped by handleIncomingPacketWithGroupNumber:... Any thread; the app's callback of private packets
 * hands it over.
 */
- (void)handleIncomingStopWithGroupNumber:(uint32_t)groupNumber
                                   peerId:(uint32_t)peerId
                         peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                     data:(NSData *)data;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the member whose key is `peerPublicKeyHex` asks for the file
 * `msgIdHex` again (02 54 to a member that holds it; a REQUEST does so in handleIncomingPacketWithGroupNumber:...): its
 * STOP of the file goes. Any thread, before the request is served.
 */
- (void)memberAsksAgainForFileWithGroupNumber:(uint32_t)groupNumber
                                     msgIdHex:(NSString *)msgIdHex
                             peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex;

/// KHANDAQ (0.2.57): the paths of the incoming files being written now, two per chunked file under way: where it
/// goes once complete, and its hidden file (partialPathForGroupFilePath:msgIdHex:). From any thread.
- (NSSet<NSString *> *)incomingFilePathsInProgress;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): the files of members that come into group `groupNumber`
 * now, each by its id (upper-case hex) with the key its row is looked up by: its author for a file of a row of the
 * history that keeps its author's signature, else the member that sends it. Those a ban that comes to hold stops
 * (Android's NgcGroupFileTransfer.stopKeptOut). From any thread.
 */
- (NSDictionary<NSString *, NSString *> *)incomingFilesComingInGroupNumber:(uint32_t)groupNumber;

/**
 * KHANDAQ (0.2.57): the hidden file the chunks of the group file `msgIdHex`, to go to `filePath`, are written to until
 * the last one is in: ".<msgIdHex in lower case>.part" in the folder of `filePath`. Nothing is under the file's name
 * before that.
 */
+ (NSString *)partialPathForGroupFilePath:(NSString *)filePath msgIdHex:(NSString *)msgIdHex;

@end

NS_ASSUME_NONNULL_END
