// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTNgcGroupFileTransfer.h"
#import "OCTGroupFileHolderRequest.h"
#import "OCTGroupFileSources.h"
#import "OCTNgcFileStops.h"
#import "OCTSpaceFiles.h"
#import "OCTLargeFileRules.h"
#import "OCTTox+Private.h"
#import "OCTFileTools.h"
#import "OCTForumTopicRules.h"
#import "OCTLogging.h"
#import <Security/Security.h>
#import <time.h>

static const uint8_t kOCTNgcPktFileSingle = 0x11;
static const uint8_t kOCTNgcPktFileBegin = 0x12;
static const uint8_t kOCTNgcPktFileChunk = 0x13;
// KHANDAQ (#15): selective NACK so chunked transfers recover from dropped chunks (NGC custom packets
// can be lossy/rate-limited). The receiver asks for the chunk indices it is still missing; the
// original sender re-sends just those. Without this a single lost chunk left the file stuck loading.
static const uint8_t kOCTNgcPktFileRequest = 0x14;
// Silent rounds IN A ROW after which an assembly is dropped (24 x 2.5 s = the 60 s of kOCTNgcAssemblyStaleTimeout).
// The requests one file sends are those of its window (OCTLargeFileNackWindow).
static const int kOCTNgcNackMaxRounds = 24;
// The time between two rounds of the NACK timer.
static const uint64_t kOCTNgcNackIntervalMs = 2500;
static const int kOCTNgcNackMaxIndicesPerPacket = 256;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the longest a member's file waits for its sender to be in the group
// again, on the clock of the waits (awayNowMsBlock), and how often meanwhile the room for what it misses is looked at.
static const uint64_t kOCTNgcSenderAwayMaxMs = 24ULL * 60 * 60 * 1000;
static const uint64_t kOCTNgcSenderAwayRoomLookMs = 60 * 1000;
// KHANDAQ (0.2.57): a member's request for the whole of a file is taken once in this time at most, counted from its
// request taken before (Android's RESEND_SERVICE_THROTTLE_MS); and one such resend of a file goes at a time.
static const uint64_t kOCTNgcWholeFileRequestThrottleMs = 4000;
// KHANDAQ (0.2.57): the pace of the group file packets this device sends (OCTNgcUploadPace): Android's NgcUploadPace
// and the desktop's Air::UploadPace, with their numbers. About 4 Mbit/s, shared by the members a packet goes to.
static const uint64_t kOCTNgcUploadBytesPerSecond = 512 * 1024;
// KHANDAQ (0.2.57): and the pace of the packets that go to a member toxcore reaches only through a TCP relay: the
// desktop's UploadPace::relayedBytesPerSecond (cbeb1d1f), a packet's bytes counted once however many such members it
// goes to. toxcore sends every part of a chunk again about 3 s later, the parts of the same second at once, and a relay
// passes a packet on only while its connection has room for it: over a relay those bursts are lost first. Measured live
// by the desktop: chunks lost at 256 and 128 KiB/s a member over a relay, whole at 64 and 32; direct paths whole at 512.
static const uint64_t kOCTNgcRelayedUploadBytesPerSecond = 64 * 1024;
// After a pause, at most this much of the rate goes at once.
static const uint64_t kOCTNgcUploadBurstMs = 250;
// Longer pauses fill the credit all the same; the bound keeps the product in range.
static const int64_t kOCTNgcUploadLongestPauseMs = 60 * 60 * 1000;
// The longest a paced send sleeps in one go, so that a cancel stops it soon.
static const uint64_t kOCTNgcUploadLongestSleepMs = 50;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of ours whose group has had no member to send to for this
// long stops and waits for one (Android's NO_MEMBER_GRACE_MS): a member a moment away, a peer count read between two of
// toxcore's updates or a link that drops for a second, does not stop it. And how often the group is looked at
// meanwhile.
static const uint64_t kOCTNgcNoMemberGraceMs = 5000;
static const uint64_t kOCTNgcNoMemberLookMs = 500;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): how often the send of a file of ours keeps its place for a restart
// of the app (keepOwnSendPlaceBlock): once every 32 chunks it sent, about 1.2 MB, as Android's RESUME_POINT_CHUNKS;
// and what the key of such a place starts with, as Android's key of g_opts.
static const NSUInteger kOCTNgcOwnSendPlaceChunks = 32;
static NSString *const kOCTNgcOwnSendPlaceKeyPrefix = @"kqngcresume_";

static const size_t kOCTNgcMaxFileSize = 36701;
static const size_t kOCTNgcMaxPacketSize = 37000;
static const uint64_t kOCTNgcMaxFileTransferBytes = 200ULL * 1024ULL * 1024ULL;

static const size_t kOCTNgcSingleFileHeader = 6 + 1 + 1 + 32 + 4 + 255;
static const size_t kOCTNgcFileBeginHeader = 6 + 1 + 1 + 32 + 4 + 255 + 8 + 4 + 4;
static const size_t kOCTNgcFileChunkHeader = 6 + 1 + 1 + 32 + 4 + 4;
// A request for missing chunks: the magic, the type, the msg id, a count; what follows depends on its form
// (chunksWantedByRequest:totalChunks:).
static const size_t kOCTNgcFileRequestHeader = 6 + 1 + 1 + 32 + 4;
static const size_t kOCTNgcChunkPayloadMax = kOCTNgcMaxPacketSize - kOCTNgcFileChunkHeader;
static const NSUInteger kOCTNgcMaxOrphanChunks = 64;
// KHANDAQ (audit F-4): orphan chunks (chunks that beat their BEGIN) were kept per assembly key with no
// TTL and no cap on the number of keys, so any peer could grow the map for the whole process lifetime
// by sending chunks under msgIds whose BEGIN never arrives. The legit race lasts milliseconds.
static const NSUInteger kOCTNgcMaxOrphanAssemblies = 8;
static const NSTimeInterval kOCTNgcOrphanChunkTTL = 60.0;
// KHANDAQ (audit A38): cap the number of concurrent incoming assemblies, like the desktop client does
// (core.cpp, same limit). Until now an assembly was only deduped on its key, so one group member could
// open as many DISTINCT assemblies as it liked — each one costs a received[] array, a pre-truncated
// partial file in the group's incoming directory, and a NACK timer that broadcasts a request packet to
// the whole group every 2.5s (that amplification is worse than the memory). Only files above
// kOCTNgcMaxFileSize are chunked, so a real slot is one member actively uploading a photo/video; a
// lively group has a handful of those at once and 16 leaves roughly double that headroom.
static const NSUInteger kOCTNgcMaxIncomingAssemblies = 16;
// Same 60s window the audit #13 stall eviction uses (kOCTNgcNackMaxRounds x 2.5s): an assembly that has
// not taken a chunk for this long is dead and is swept before the cap is measured.
static const NSTimeInterval kOCTNgcAssemblyStaleTimeout = 60.0;
// Floor for sacrificing a PARTIALLY received assembly to admit a new one: never touch a transfer that
// has moved recently — losing a file the user is already receiving is worse than missing the new one.
static const NSTimeInterval kOCTNgcAssemblyIdleTimeout = 20.0;
// KHANDAQ (0.2.57): an incoming file of several chunks is remembered complete this long, and this many of them at most
// (the oldest go first). A BEGIN of one in that time is its sender's again, not a new file: Android sends the BEGIN
// once more with each resend it serves, and a resend queued behind others can go after the file was complete here.
// That BEGIN opened a new assembly, which took the whole file again and stored it under a name of its own (seen live:
// "qa057-grp-3m 2.bin", which no message showed). The requests for a file end within minutes; half an hour leaves
// room for a resend that waited behind others.
static const uint64_t kOCTNgcCompletedAssemblyMemoryMs = 30 * 60 * 1000;
static const NSUInteger kOCTNgcMaxCompletedAssemblies = 512;

NSString *const kOCTNgcGroupFileTransferErrorDomain = @"OCTNgcGroupFileTransferErrorDomain";

// The first 8 hex digits of a msg id, in lower case: how the logs of every client name a group file.
static NSString *OCTNgcShortMsgId(NSString *msgIdHex)
{
    return [(msgIdHex.length > 8 ? [msgIdHex substringToIndex:8] : (msgIdHex ?: @"")) lowercaseString];
}

// KHANDAQ (MED-16): whether two ids in hex, a chat id or a key, are the same one, whatever case toxcore gave each in;
// never for none.
static BOOL OCTNgcSameHex(NSString *_Nullable one, NSString *_Nullable other)
{
    return one.length > 0 && other.length > 0 && [one caseInsensitiveCompare:other] == NSOrderedSame;
}

// Whether a BEGIN of v1 that says these holds: a size within the cap, a size of chunk within a packet, and as many
// chunks as the two give. Asked on the queue that takes files in, and on the main thread of the row of its offer.
static BOOL OCTNgcBeginOfV1Holds(uint64_t totalSize, uint32_t chunkPayload, uint32_t totalChunks)
{
    if (totalSize < 1 || totalSize > kOCTNgcMaxFileTransferBytes || totalChunks < 1 ||
        chunkPayload < 1 || chunkPayload > kOCTNgcChunkPayloadMax) {
        return NO;
    }

    // KHANDAQ (audit #6): a crafted BEGIN with a huge totalChunks (e.g. 0xFFFFFFFF) passes the >=1
    // check, then the received[] pre-fill loop of the assembly tries to append ~4 billion NSNumbers -> OOM
    // crash (remotely triggerable by any group peer). Require totalChunks to exactly match the count
    // implied by the (already size-capped) totalSize / chunkPayload.
    uint64_t expectedChunks = (totalSize + chunkPayload - 1) / chunkPayload;
    // KHANDAQ (audit #6, re-verify): the equality alone is not enough: chunkPayload is attacker-controlled
    // (only validated >= 1), so totalSize=200MB + chunkPayload=1 still passes with expectedChunks=200M and
    // OOMs the received[] pre-fill. Every real Khandaq sender uses kOCTNgcChunkPayloadMax, so a legit 200MB
    // file needs at most ~5.7k chunks; cap generously so a tiny chunkPayload can't inflate the array.
    uint64_t maxLegitChunks = (kOCTNgcMaxFileTransferBytes + kOCTNgcChunkPayloadMax - 1) / kOCTNgcChunkPayloadMax;
    return (uint64_t)totalChunks == expectedChunks && expectedChunks <= maxLegitChunks;
}

// KHANDAQ (MED-16): the free bytes of the volume the file at `path` is on, as the system counts them for what the
// person asked for (the app's AirFileLimits.freeBytes); -1 when it does not say.
static int64_t OCTNgcFreeBytesNearPath(NSString *path)
{
    if (path.length == 0) {
        return -1;
    }
    NSURL *folder = [[NSURL fileURLWithPath:path] URLByDeletingLastPathComponent];
    if (@available(iOS 11.0, macOS 10.13, *)) {
        NSNumber *freeBytes = nil;
        if ([folder getResourceValue:&freeBytes forKey:NSURLVolumeAvailableCapacityForImportantUsageKey error:nil]
            && freeBytes) {
            return freeBytes.longLongValue;
        }
    }
    return -1;
}

typedef NS_ENUM(NSInteger, OCTNgcGroupFileTransferErrorPrivate) {
    OCTNgcGroupFileTransferErrorPrivateFileTooLarge = OCTNgcGroupFileTransferErrorFileTooLarge,
    OCTNgcGroupFileTransferErrorPrivateMissingFile = OCTNgcGroupFileTransferErrorMissingFile,
    OCTNgcGroupFileTransferErrorPrivateSendFailed = OCTNgcGroupFileTransferErrorSendFailed,
    OCTNgcGroupFileTransferErrorPrivateCancelled = OCTNgcGroupFileTransferErrorCancelled,
};

@interface OCTNgcIncomingAssembly : NSObject
@property (nonatomic, copy) NSString *displayFilename;
@property (nonatomic, copy) NSString *filename;
// Where the file goes once complete. Nothing is there before: the chunks go to partialPath.
@property (nonatomic, copy) NSString *outPath;
// KHANDAQ (0.2.57): the hidden file the chunks are written to (partialPathForGroupFilePath:msgIdHex:).
@property (nonatomic, copy) NSString *partialPath;
@property (nonatomic, assign) uint64_t totalSize;
@property (nonatomic, assign) int totalChunks;
@property (nonatomic, assign) int chunkPayload;
@property (nonatomic, strong) NSMutableData *msgId;
@property (nonatomic, strong) NSMutableArray<NSNumber *> *received;
@property (nonatomic, assign) int receivedCount;
// KHANDAQ (audit A38): time of the BEGIN or of the last chunk actually stored, used to pick which
// assembly to drop when the cap is hit and to sweep dead ones. KHANDAQ (MED-16): and of a packet of its sender that
// came for it again, or of their return to the group.
@property (nonatomic, assign) NSTimeInterval lastActivityTime;
// KHANDAQ (audit F-5): the peer that sent the BEGIN owns this assembly; chunks from anyone else are dropped.
@property (nonatomic, assign) uint32_t originPeerId;
@property (nonatomic, copy) NSString *originPublicKeyHex;
// KHANDAQ (#15): NACK retransmit state.
@property (nonatomic, assign) uint32_t groupNumber;
@property (nonatomic, strong) dispatch_source_t nackTimer;
@property (nonatomic, assign) int lastReceivedCount;
@property (nonatomic, assign) int nackRounds;
// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 5): the requests for missing chunks this assembly may send,
// at most 24 in a window of 10 minutes that starts again at each new chunk (it was 24 in its whole life, so a file of
// 2 GiB that came for hours ran out of them). Each one goes to the whole group. Guarded by the assembly.
@property (nonatomic, strong) OCTLargeFileNackWindow *nackWindow;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the packets of its sender that came for it again, a chunk here
// already or its BEGIN (Android's NgcFileNackBudget.heard): a round with none and no new chunk is silent, so a file its
// sender sends again from its start is not given up meanwhile, and asks for nothing until that stops. On sendQueue.
@property (nonatomic, assign) uint64_t heardCount;
@property (nonatomic, assign) uint64_t lastHeardCount;
// KHANDAQ (MED-16): since when its sender is not in the group (awayNowMsBlock), 0 while they are: it keeps its part and
// waits, sends no request and counts no silent round; and when the room for what it misses was looked at last. On
// sendQueue.
@property (nonatomic, assign) uint64_t senderAwaySinceMs;
@property (nonatomic, assign) uint64_t roomLookedAtMs;
// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the version of its packets, 2 for a file over 200 MiB; for
// v2 the SHA-256 of the whole file its BEGIN named (empty while none came, for one a tap fetches); and whether its
// chunks all came and the whole is read for that hash, off sendQueue: nothing more of it is taken meanwhile.
@property (nonatomic, assign) uint8_t version;
@property (nonatomic, copy) NSData *fileSha256;
@property (nonatomic, assign) BOOL checking;
// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): opened by a tap (fetchIncomingFileWithGroupNumber:...),
// not by a BEGIN that came by itself.
@property (nonatomic, assign) BOOL askedByTap;
// KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when the BEGIN that opened it says the file was sent, in seconds
// since 1970; 0 for none, and for one a tap opened.
@property (nonatomic, assign) NSTimeInterval sentAt;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history that keeps its author's
// signature: its bytes come from its sources (OCTGroupFileSources), the one asked alone, bound to it by its BEGIN
// (originPublicKeyHex: none while a new source is asked, until its BEGIN came); its whole is taken only with
// signedSha256. Guarded by the assembly.
@property (nonatomic, assign) BOOL sourced;
@property (nonatomic, copy, nullable) NSData *signedSha256;
// KHANDAQ (GRP-28): the key of its row, which the blocks of the row are told: its author's for a sourced file, whoever
// sends its bytes; else that of the peer that opened it, as originPublicKeyHex.
@property (nonatomic, copy) NSString *rowPublicKeyHex;
// KHANDAQ (GRP-16, inbox #77): the id of the row its BEGIN wrote as it came (incomingOfferedRowBlock), which the begin,
// complete and dropped blocks of the file are told; nil for none, and for one a tap opened.
@property (nonatomic, copy, nullable) NSString *offeredRowId;
@end

@implementation OCTNgcIncomingAssembly
@end

@implementation OCTNgcSourcedFile

- (instancetype)init
{
    self = [super init];
    if (self) {
        _authorKeyHex = @"";
        _signedSha256 = [NSData data];
    }
    return self;
}

@end

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): another member's file this device sends to
/// one member that asked it alone (02 54): its BEGIN as its author's, then its chunks; or the chunks asked.
@interface OCTNgcTheirServe : NSObject
@property (nonatomic, copy) NSString *filePath;
@property (nonatomic, copy) NSData *msgId;
@property (nonatomic, assign) uint64_t fileSize;
@property (nonatomic, assign) uint32_t groupNumber;
@property (nonatomic, assign) uint32_t peerId;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group its number named and the member its peer id named as it
// started (groupChatIdHexBlock); nil without that block. Set before it goes.
@property (nonatomic, copy, nullable) NSString *chatIdHex;
@property (nonatomic, copy, nullable) NSString *peerKeyHex;
// Sent first, for the whole file; nil for chunks.
@property (nonatomic, copy, nullable) NSData *beginPacket;
// The chunks still to go: those asked meanwhile join them. Guarded by theirServes.
@property (nonatomic, strong) NSMutableIndexSet *pending;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): what rule 7 says of it, asked
// before each of its packets (serveTheirFileAtPath:...rule:); nil for none. Set before it goes.
@property (nonatomic, strong, nullable) id<OCTNgcOwnSendRule> rule;
@end

@implementation OCTNgcTheirServe
@end

// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): what a member asked for again of a file of ours, which goes to it
// alone: the key its peer id named as it asked (empty without groupChatIdHexBlock), and the chunks still to go to it.
// Guarded by the file it is of (OCTNgcSentChunkedFile). KHANDAQ (GRP-28, rule 7, 29.12.2026): and what rule 7 says of
// what goes to it, asked before each chunk (memberSendRuleBlock), as read for the newest of its requests; nil for none.
@interface OCTNgcMemberResend : NSObject
@property (nonatomic, copy) NSString *peerKeyHex;
@property (nonatomic, strong) NSMutableIndexSet *pending;
@property (nonatomic, strong, nullable) id<OCTNgcOwnSendRule> rule;
@end

@implementation OCTNgcMemberResend
@end

// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): what rule 7 says of a send of a
// file of ours to the member of `memberKey` that asks for it (memberSendRuleBlock), read on the main thread for a
// request: `rule`, nil where it never decides for the file. A request comes with none when it was not read.
@interface OCTNgcRequestRule : NSObject
// The key of that member as the request named it, empty for none.
@property (nonatomic, copy) NSString *memberKey;
@property (nonatomic, strong, nullable) id<OCTNgcOwnSendRule> rule;
@end

@implementation OCTNgcRequestRule
@end

// KHANDAQ (#15): kept by the sender so it can re-send chunks the receiver asks for via NACK.
@interface OCTNgcSentChunkedFile : NSObject
@property (nonatomic, copy) NSString *filePath;
@property (nonatomic, strong) NSData *msgId;
@property (nonatomic, assign) uint64_t fileSize;
@property (nonatomic, assign) int totalChunks;
@property (nonatomic, assign) uint32_t groupNumber;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group `groupNumber` named when the file was sent or found again
// (groupChatIdHexBlock): a request is answered, and each packet of the file goes, only while the number still names
// it. Nil without that block. Set before it is kept.
@property (nonatomic, copy, nullable) NSString *chatIdHex;
// KHANDAQ (0.2.57): the chunks members asked for again that have not gone again yet, and whether they are going
// (resendQueue). A request that comes meanwhile adds to them, so a chunk asked for twice goes once more, not twice:
// at the pace a resend takes seconds, and members ask again every few. Guarded by the object. KHANDAQ (MED-16,
// docs/LARGE-FILES.md section 5): each member's, to it alone, by its peer id (memberResends), and the members in turn
// (memberResendTurns: each member with chunks to go once, in the order it asked), as Android and the desktop send
// them; they were one set for every member, sent to the whole group.
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, OCTNgcMemberResend *> *memberResends;
@property (nonatomic, strong) NSMutableArray<NSNumber *> *memberResendTurns;
@property (nonatomic, assign) BOOL resendUnderWay;
// KHANDAQ (0.2.57): whether this device still sends the file, and how many of its chunks it has handed over so far.
// The chunks it has not are not sent again for a request: they come all the same. At the pace a chunk to a big group
// takes seconds, and a member that hears nothing for a round asks for every chunk it lacks. Guarded by the object.
@property (nonatomic, assign) BOOL uploadUnderWay;
@property (nonatomic, assign) NSUInteger chunksHandedOver;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its send ended with OCTNgcGroupFileTransferErrorNoMember: sent
// again in this run it goes on from chunksHandedOver. Guarded by the object.
@property (nonatomic, assign) BOOL waitsForMember;
// KHANDAQ (MED-16): it is kept by a send of the file in this run (sendChunkedFileAtPath:...), not kept again for the
// requests of members (keepRestoredFileAtPath:...): a place an earlier run kept counts only for a file this run has not
// sent. Guarded by the object.
@property (nonatomic, assign) BOOL ownSend;
// KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): a send of the file in this run handed its last packet to
// toxcore: it went whole, its send ending or ended (ownSendWentWholeForMsgIdHex:). Guarded by the object.
@property (nonatomic, assign) BOOL wentWhole;
// KHANDAQ (0.2.57): the BEGIN the file went with: it goes first to a member that asks for the whole file. KHANDAQ
// (GRP-37, docs/LARGE-FILES.md 11.4): atomic, as the way of its caption may give it its fields on a queue that sends
// while another reads it (takeCaptionWayOfContext:msgIdHex:alone:), under the object with captionWayTaken.
@property (atomic, copy) NSData *beginPacket;
// KHANDAQ (0.2.57): the member the whole file goes to now, alone, for its request (wholeFileQueue), and the chunks still
// to go to it: all of them at first, and those its requests for chunks add meanwhile. Guarded by the object.
@property (nonatomic, assign) BOOL wholeFileUnderWay;
@property (nonatomic, assign) uint32_t wholeFilePeerId;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the key wholeFilePeerId named when its request was taken: the whole
// file goes only while that peer id still names that member. Guarded by the object.
@property (nonatomic, copy, nullable) NSString *wholeFilePeerKeyHex;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): what rule 7 says of that send
// (memberSendRuleBlock), from its request until the send takes it: the send holds it alone, and it goes with the send.
// nil for none. Guarded by the object.
@property (nonatomic, strong, nullable) id<OCTNgcOwnSendRule> wholeFileRule;
@property (nonatomic, strong) NSMutableIndexSet *wholeFilePending;
// When (nowMsBlock) the request of a member for the whole file was last taken, by its peer id. Guarded by the object.
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, NSNumber *> *wholeFileTakenAtMs;
// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the version its packets go in, 2 for a file over 200 MiB:
// its BEGIN, its chunks and every resend; a REQUEST is answered only in it.
@property (nonatomic, assign) uint8_t version;
// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 that goes right after each BEGIN of
// it, made once (ownFileSignatureBlock); none for a file of v2. Guarded by the object.
@property (nonatomic, copy, nullable) NSData *signaturePacket;
// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, One way a file): with captionFieldsSendOn, a BEGIN of it took the way of
// its caption, beginPacket as the way says, and every BEGIN of it goes so; and a BEGIN of the round of its send to
// members alone found no way (sendOwnPacket:targets:context:signature:msgIdHex:error:). Guarded by the object.
@property (nonatomic, assign) BOOL captionWayTaken;
@property (nonatomic, assign) BOOL captionWayRefused;
@end

@implementation OCTNgcSentChunkedFile

- (instancetype)init
{
    self = [super init];

    if (self) {
        _memberResends = [NSMutableDictionary new];
        _memberResendTurns = [NSMutableArray new];
    }

    return self;
}

@end

// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether two keys of members name the same member: both none (no
// key was read: without groupChatIdHexBlock), or the same id in hex, whatever case toxcore gave each in.
static BOOL OCTNgcSameMemberKey(NSString *_Nullable one, NSString *_Nullable other)
{
    return (one.length == 0 && other.length == 0) || OCTNgcSameHex(one, other);
}

// KHANDAQ (MED-16): nothing more goes again to the member `peer` alone of the file of `context`. Under its lock.
static void OCTNgcDropMemberResend(OCTNgcSentChunkedFile *context, NSNumber *peer)
{
    [context.memberResends removeObjectForKey:peer];
    [context.memberResendTurns removeObject:peer];
}

// KHANDAQ (MED-16): nothing more of the file of `context` goes again to any member. Under its lock.
static void OCTNgcDropMemberResends(OCTNgcSentChunkedFile *context)
{
    [context.memberResends removeAllObjects];
    [context.memberResendTurns removeAllObjects];
}

// KHANDAQ (MED-16): the chunks of the file of `context` from `firstChunk` on go to no member again: its upload has not
// handed them over yet, and they come with it. A member left with none loses its turn. Under its lock.
static void OCTNgcTrimMemberResends(OCTNgcSentChunkedFile *context, NSUInteger firstChunk)
{
    for (NSNumber *peer in context.memberResends.allKeys) {
        OCTNgcMemberResend *member = context.memberResends[peer];
        [member.pending removeIndexesInRange:NSMakeRange(firstChunk, NSUIntegerMax - firstChunk)];
        if (member.pending.count == 0) {
            OCTNgcDropMemberResend(context, peer);
        }
    }
}

// KHANDAQ (MED-16): adds `chunks` to what goes again to the member `peerId` of `peerKeyHex` alone of the file of
// `context`, at the end of the turns when it has none to go yet; what a member of another key at that peer id asked for
// does not go. YES when the resend of the file is to start. Under its lock. KHANDAQ (GRP-28, rule 7, 29.12.2026): what
// goes to that member goes by `rule` from now on, when one was read (memberSendRuleBlock).
static BOOL OCTNgcAddMemberResend(OCTNgcSentChunkedFile *context,
                                  uint32_t peerId,
                                  NSString *_Nullable peerKeyHex,
                                  NSIndexSet *chunks,
                                  id<OCTNgcOwnSendRule> _Nullable rule)
{
    NSNumber *peer = @(peerId);
    OCTNgcMemberResend *member = context.memberResends[peer];

    if (! member || ! OCTNgcSameMemberKey(member.peerKeyHex, peerKeyHex)) {
        if (! member) {
            [context.memberResendTurns addObject:peer];
        }
        member = [OCTNgcMemberResend new];
        member.peerKeyHex = peerKeyHex ?: @"";
        member.pending = [NSMutableIndexSet indexSet];
        context.memberResends[peer] = member;
    }
    [member.pending addIndexes:chunks];
    if (rule) {
        member.rule = rule;
    }

    if (context.resendUnderWay) {
        return NO;
    }
    context.resendUnderWay = YES;
    return YES;
}

// KHANDAQ (MED-16): the member whose turn it is, with its lowest chunk still to go (`chunk`) and its peer id
// (`peerId`); its turn goes to the end of the turns while it has more to go, else it goes. nil once none is left.
// Under the lock of `context`.
static OCTNgcMemberResend *_Nullable OCTNgcTakeMemberResend(OCTNgcSentChunkedFile *context,
                                                           NSUInteger *chunk,
                                                           uint32_t *peerId)
{
    while (context.memberResendTurns.count > 0) {
        NSNumber *peer = context.memberResendTurns.firstObject;
        [context.memberResendTurns removeObjectAtIndex:0];
        OCTNgcMemberResend *member = context.memberResends[peer];

        if (! member || member.pending.count == 0) {
            [context.memberResends removeObjectForKey:peer];
            continue;
        }

        *chunk = member.pending.firstIndex;
        *peerId = peer.unsignedIntValue;
        [member.pending removeIndex:*chunk];

        if (member.pending.count > 0) {
            [context.memberResendTurns addObject:peer];
        }
        else {
            [context.memberResends removeObjectForKey:peer];
        }
        return member;
    }

    return nil;
}

// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): what a packet
// of a send of a file of ours to members alone came to (sendOwnPacket:targets:context:signature:msgIdHex:error:).
typedef NS_ENUM(NSInteger, OCTNgcAloneSend) {
    // It went to one member at least.
    OCTNgcAloneSendWent,
    // It went to no member for kOCTNgcNoMemberGraceMs, or the number of the group no longer names it: it waits.
    OCTNgcAloneSendNoMember,
    // Each member it was to go to stopped the file (STOP).
    OCTNgcAloneSendAllStopped,
    // The file was cancelled.
    OCTNgcAloneSendCancelled,
};

// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): one send of a
// file of ours, as rule 7 weighs it (ownSendRuleBlock): whether it goes to members alone, which it does from
// the first packet rule 7 decided for its file at to its end, and the members that had its BEGIN alone in it, each by
// its peer id with the key that peer id named then. On the upload queue alone.
@interface OCTNgcOwnSendTargets : NSObject
@property (nonatomic, strong, readonly, nullable) id<OCTNgcOwnSendRule> rule;
@property (nonatomic, assign) BOOL alone;
@property (nonatomic, strong, readonly) NSMutableDictionary<NSNumber *, NSString *> *begun;
- (instancetype)initWithRule:(nullable id<OCTNgcOwnSendRule>)rule;
// A member no longer among `members`, or whose peer id names another member there now, has its BEGIN again once the
// send goes to it again.
- (void)keepBegunOf:(NSDictionary<NSNumber *, NSString *> *)members;
@end

@implementation OCTNgcOwnSendTargets

- (instancetype)initWithRule:(nullable id<OCTNgcOwnSendRule>)rule
{
    self = [super init];

    if (self) {
        _rule = rule;
        _begun = [NSMutableDictionary new];
    }

    return self;
}

- (void)keepBegunOf:(NSDictionary<NSNumber *, NSString *> *)members
{
    for (NSNumber *peer in self.begun.allKeys) {
        if (! OCTNgcSameMemberKey(members[peer], self.begun[peer])) {
            [self.begun removeObjectForKey:peer];
        }
    }
}

@end

// KHANDAQ (0.2.60): the requests for files of ours this transfer no longer holds, while the app looks them up
// (sentFileLookupBlock); the desktop's Air::SentFileLookups, with its numbers. A request for such a file asks the app
// once; those that come meanwhile wait for its answer, the newest of each member, a few at most, and are answered
// once the file is found: a member asks again only some seconds later. This client asks the whole group, so most of
// these files are another member's: one the app does not know is not looked up again for half an hour.
static const NSUInteger kOCTNgcSentFileLookupMaxRequests = 4;
static const NSUInteger kOCTNgcSentFileLookupMaxKept = 256;
static const uint64_t kOCTNgcSentFileLookupAnswerWaitMs = 30000;
static const uint64_t kOCTNgcSentFileLookupNotOursMs = 30ULL * 60ULL * 1000ULL;
// The steps of 2 s in which FAT keeps the time of a change.
static const NSTimeInterval kOCTNgcSentFileModifiedSlack = 2.0;

typedef NS_ENUM(NSInteger, OCTNgcSentFileLookupStep) {
    OCTNgcSentFileLookupStepAsk,
    OCTNgcSentFileLookupStepWait,
    OCTNgcSentFileLookupStepDrop,
};

@interface OCTNgcSentFileLookup : NSObject
// Whether the app is asked now; NO once it said the file is not ours.
@property (nonatomic, assign) BOOL asked;
// When the app was asked, or said the file is not ours (nowMsBlock).
@property (nonatomic, assign) uint64_t sinceMs;
// The order in which the lookups were made: the lowest is the oldest.
@property (nonatomic, assign) uint64_t order;
// The requests that wait: each a peer id (NSNumber), its packet (NSData) and the key of the member that asked, as its
// peer id named it as the request came (NSString, empty for none).
@property (nonatomic, strong) NSMutableArray<NSArray *> *requests;
@end

@implementation OCTNgcSentFileLookup
@end

/**
 * KHANDAQ (0.2.57): the pace of the group file packets this device sends: Android's NgcUploadPace and the desktop's
 * Air::UploadPace, with their numbers.
 *
 * toxcore tells nothing of how full a member's send array is (GCC_BUFFER_SIZE, 8192 entries; a chunk takes 28 of
 * them, all sent at once), keeps each part until the member acknowledges it, and the member drops every part after a
 * lost one until that one comes again. iOS handed the chunks of a file to toxcore back to back (a pause of 2 ms every
 * 8): of a file of 86 chunks an Android member got 27 and the desktop none, and neither got the rest.
 *
 * The rate counts what this device uploads, a packet once for every member it goes to. A packet may go whenever the
 * credit is positive, however much it costs: a costly one is paid for by the wait after it. Its methods hold its lock;
 * a caller that wants readyAtMs: and msUntilReadyAtMs: as one answer holds it around both.
 */
@interface OCTNgcUploadPace : NSObject
- (instancetype)initWithBytesPerSecond:(uint64_t)bytesPerSecond burstMs:(uint64_t)burstMs;
/// What a packet of this size costs when it goes to this many members: at least one.
+ (uint64_t)costOfPacketBytes:(uint64_t)packetBytes members:(NSUInteger)members;
/// Whether a packet may go at `nowMs`, a monotonic clock.
- (BOOL)readyAtMs:(uint64_t)nowMs;
/// A packet went that cost this much (costOfPacketBytes:members:).
- (void)spend:(uint64_t)cost;
/// How long after `nowMs` readyAtMs: first says a packet may go: 0 when it may at `nowMs`.
- (uint64_t)msUntilReadyAtMs:(uint64_t)nowMs;
@end

@implementation OCTNgcUploadPace {
    int64_t _bytesPerSecond;
    int64_t _burstBytes;
    int64_t _credit;
    // -1 before the first packet.
    int64_t _lastMs;
}

- (instancetype)initWithBytesPerSecond:(uint64_t)bytesPerSecond burstMs:(uint64_t)burstMs
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _bytesPerSecond = MAX((int64_t)bytesPerSecond, (int64_t)1);
    _burstBytes = MAX(_bytesPerSecond * (int64_t)burstMs / 1000, (int64_t)1);
    _credit = 0;
    _lastMs = -1;

    return self;
}

+ (uint64_t)costOfPacketBytes:(uint64_t)packetBytes members:(NSUInteger)members
{
    return packetBytes * MAX((uint64_t)members, (uint64_t)1);
}

- (BOOL)readyAtMs:(uint64_t)nowMs
{
    @synchronized (self) {
        const int64_t now = (int64_t)nowMs;

        if (_lastMs < 0) {
            _credit = _burstBytes;
        }
        else if (now > _lastMs) {
            const int64_t pauseMs = MIN(now - _lastMs, kOCTNgcUploadLongestPauseMs);
            _credit = MIN(_burstBytes, _credit + pauseMs * _bytesPerSecond / 1000);
        }

        _lastMs = MAX(_lastMs, now);
        return _credit > 0;
    }
}

- (void)spend:(uint64_t)cost
{
    @synchronized (self) {
        _credit -= (int64_t)MIN(cost, (uint64_t)INT32_MAX);
    }
}

- (uint64_t)msUntilReadyAtMs:(uint64_t)nowMs
{
    @synchronized (self) {
        if (_lastMs < 0 || _credit > 0) {
            return 0;
        }

        // The shortest pause whose share of the rate, rounded down as readyAtMs: rounds it, makes the credit positive.
        const int64_t pauseMs = ((1 - _credit) * 1000 + _bytesPerSecond - 1) / _bytesPerSecond;
        return (uint64_t)MAX((int64_t)0, _lastMs + pauseMs - (int64_t)nowMs);
    }
}

@end

@interface OCTNgcOrphanChunk : NSObject
@property (nonatomic, copy) NSData *data;
// KHANDAQ (audit F-5): remember who sent it — these are replayed once the BEGIN lands, and until then
// anyone in the group can queue chunks under a foreign msgId.
@property (nonatomic, assign) uint32_t originPeerId;
@property (nonatomic, copy) NSString *originPublicKeyHex;
// KHANDAQ (audit F-4): queue time, so stale entries can be evicted instead of living forever.
@property (nonatomic, assign) NSTimeInterval timestamp;
@end

@implementation OCTNgcOrphanChunk
@end

@interface OCTNgcGroupFileTransfer ()
@property (nonatomic, copy) OCTNgcGroupFileTransferSendPacketBlock sendPacketBlock;
@property (nonatomic, copy) NSString *(^incomingFilesDirectoryBlock)(uint32_t groupNumber);
@property (nonatomic, copy, nullable) OCTNgcGroupFileTransferIncomingBeginBlock incomingBeginBlock;
@property (nonatomic, copy) OCTNgcGroupFileTransferIncomingFileBlock incomingCompleteBlock;
@property (nonatomic, copy, nullable) OCTNgcGroupFileTransferProgressBlock transferProgressBlock;
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTNgcIncomingAssembly *> *assemblies;
// KHANDAQ (0.2.57): the assembly keys of the incoming files complete lately, and when (nowMsBlock); see
// kOCTNgcCompletedAssemblyMemoryMs. Guarded by the lock of `assemblies`: a key leaves that map for this one in one
// step, so a BEGIN always finds its file in one of the two.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *completedAssemblyKeys;
// KHANDAQ (inbox #106, task 14): the files of members not taken at their BEGIN, or stopped here, by assembly key: their
// chunks are dropped, not kept as orphans for a BEGIN, until a fetch. With self.assemblies locked.
@property (nonatomic, strong) NSMutableSet<NSString *> *untakenAssemblyKeys;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<OCTNgcOrphanChunk *> *> *orphanChunks;
@property (nonatomic, strong) NSMutableSet<NSString *> *cancelledMsgIdHexes;
// KHANDAQ (02.12.2026, MED-13): the files of ours whose cancel waits on the upload queue to be taken back
// (resumeSendForMsgIdHex:resumed:), in lower case. Guarded by the lock of `cancelledMsgIdHexes`.
@property (nonatomic, strong) NSMutableSet<NSString *> *resumingMsgIdHexes;
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTNgcSentChunkedFile *> *sentChunkedFiles;
// KHANDAQ (0.2.60): the files of ours looked up now or lately (sentFileLookupBlock), by msg id hex in lower case.
// Guarded by the object.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTNgcSentFileLookup *> *sentFileLookups;
@property (nonatomic, assign) uint64_t sentFileLookupsMade;
// Incoming packets, and the requests for missing chunks this device sends. Never waits for the pace.
@property (nonatomic, strong) dispatch_queue_t sendQueue;
// KHANDAQ (0.2.57): the group files this device sends, one at a time, at the pace (uploadPace); and the chunks members
// ask for again, at the same pace. On sendQueue a paced file held up every packet that came for seconds.
@property (nonatomic, strong) dispatch_queue_t uploadQueue;
@property (nonatomic, strong) dispatch_queue_t resendQueue;
// KHANDAQ (task 14, part 2): the reads of a whole file of v2 for its hash, one at a time, off sendQueue.
@property (nonatomic, strong) dispatch_queue_t checkQueue;
// KHANDAQ (0.2.57): the whole files members ask for, each to its member alone, one at a time, at the same pace. Apart
// from resendQueue, so a big file for one member never holds up the chunks the others ask for.
@property (nonatomic, strong) dispatch_queue_t wholeFileQueue;
@property (nonatomic, strong) OCTNgcUploadPace *uploadPace;
// KHANDAQ (0.2.57): the pace of the relays (kOCTNgcRelayedUploadBytesPerSecond), which a packet to a member over a
// relay waits for too. Its lock is taken inside the lock of uploadPace, never the other way round.
@property (nonatomic, strong) OCTNgcUploadPace *relayPace;
// The monotonic clock of the pace, in milliseconds, and how a paced send waits. Tests give their own.
@property (atomic, copy) uint64_t (^nowMsBlock)(void);
// KHANDAQ (task 14, part 2): the time between two rounds of the NACK timer of an assembly; tests give a shorter one.
@property (atomic, assign) uint64_t nackIntervalMs;
// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the clock of a file that waits for its sender, in milliseconds: it
// goes on while the device sleeps (CLOCK_MONOTONIC_RAW), so its 24 hours are those of a day. Tests give their own.
@property (atomic, copy) uint64_t (^awayNowMsBlock)(void);
// KHANDAQ (MED-16): the free bytes of the volume of the file at `path` for what the person asked for, -1 when the
// system does not say (OCTNgcFreeBytesNearPath). Tests give their own.
@property (atomic, copy) int64_t (^freeBytesBlock)(NSString *path);
@property (atomic, copy) void (^sleepMsBlock)(uint64_t ms);
@property (nonatomic, strong, readwrite) OCTGroupFileSources *sources;
// KHANDAQ (GRP-28, rule 7): the sends of other members' files to one member each, queued or running, by
// "group|FILE ID|peer"; and the queue they go on, one at a time, at the pace. Guarded by the object.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTNgcTheirServe *> *theirServes;
@property (nonatomic, strong) dispatch_queue_t theirFileQueue;
// KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOPs of the members our sends of a file go to, and when
// a BEGIN of a file stopped or deleted here was answered last, by "group:file" (stopFileKeyOfGroupNumber:msgIdHex:).
@property (nonatomic, strong) OCTNgcFileStops *stops;
@end

@implementation OCTNgcGroupFileTransfer

- (instancetype)initWithSendPacketBlock:(OCTNgcGroupFileTransferSendPacketBlock)sendPacketBlock
                incomingFilesDirectory:(NSString *(^)(uint32_t groupNumber))incomingFilesDirectoryBlock
                   incomingBeginBlock:(OCTNgcGroupFileTransferIncomingBeginBlock)incomingBeginBlock
                incomingCompleteBlock:(OCTNgcGroupFileTransferIncomingFileBlock)incomingCompleteBlock
                  transferProgressBlock:(OCTNgcGroupFileTransferProgressBlock)transferProgressBlock
{
    NSParameterAssert(sendPacketBlock);
    NSParameterAssert(incomingFilesDirectoryBlock);
    NSParameterAssert(incomingCompleteBlock);

    self = [super init];

    if (! self) {
        return nil;
    }

    _sendPacketBlock = [sendPacketBlock copy];
    _incomingFilesDirectoryBlock = [incomingFilesDirectoryBlock copy];
    _incomingBeginBlock = [incomingBeginBlock copy];
    _incomingCompleteBlock = [incomingCompleteBlock copy];
    _transferProgressBlock = [transferProgressBlock copy];
    _assemblies = [NSMutableDictionary new];
    _completedAssemblyKeys = [NSMutableDictionary new];
    _untakenAssemblyKeys = [NSMutableSet new];
    _orphanChunks = [NSMutableDictionary new];
    _cancelledMsgIdHexes = [NSMutableSet set];
    _resumingMsgIdHexes = [NSMutableSet set];
    _sentChunkedFiles = [NSMutableDictionary new];
    _sentFileLookups = [NSMutableDictionary new];
    // KHANDAQ (GRP-28, rule 7, 31.12.2026): the queues a rule of a send to one member goes through, the one of what
    // comes in, where its request is taken, and those that send the chunks it asked for, our file whole and a
    // member's file held here, run each block in an autorelease pool of its own: what a block leaves to the pool, the
    // rule among it, goes as that block ends, not once the thread that ran it drains its pool.
    dispatch_queue_attr_t serialWithPoolPerBlock =
        dispatch_queue_attr_make_with_autorelease_frequency(DISPATCH_QUEUE_SERIAL,
                                                            DISPATCH_AUTORELEASE_FREQUENCY_WORK_ITEM);
    _sendQueue = dispatch_queue_create("ngc-group-file-send", serialWithPoolPerBlock);
    _uploadQueue = dispatch_queue_create("ngc-group-file-upload", DISPATCH_QUEUE_SERIAL);
    _resendQueue = dispatch_queue_create("ngc-group-file-resend", serialWithPoolPerBlock);
    _checkQueue = dispatch_queue_create("ngc-group-file-check", DISPATCH_QUEUE_SERIAL);
    _wholeFileQueue = dispatch_queue_create("ngc-group-file-whole", serialWithPoolPerBlock);
    _sources = [OCTGroupFileSources new];
    _theirServes = [NSMutableDictionary new];
    _theirFileQueue = dispatch_queue_create("ngc-group-file-theirs", serialWithPoolPerBlock);
    _stops = [OCTNgcFileStops new];
    _uploadPace = [[OCTNgcUploadPace alloc] initWithBytesPerSecond:kOCTNgcUploadBytesPerSecond burstMs:kOCTNgcUploadBurstMs];
    _relayPace = [[OCTNgcUploadPace alloc] initWithBytesPerSecond:kOCTNgcRelayedUploadBytesPerSecond
                                                          burstMs:kOCTNgcUploadBurstMs];
    _nowMsBlock = ^uint64_t {
        return clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / NSEC_PER_MSEC;
    };
    _nackIntervalMs = kOCTNgcNackIntervalMs;
    _awayNowMsBlock = ^uint64_t {
        return clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / NSEC_PER_MSEC;
    };
    _freeBytesBlock = ^int64_t (NSString *path) {
        return OCTNgcFreeBytesNearPath(path);
    };
    _sleepMsBlock = ^(uint64_t ms) {
        usleep((useconds_t)(ms * 1000));
    };

    return self;
}

// KHANDAQ (audit A38): a running NACK timer retains its assembly and the assembly retains the timer, so
// an assembly still in flight when this object goes away (logout / profile switch) would keep the
// dispatch source firing every 2.5s for the whole process lifetime. Cancelling releases the handler and
// breaks that cycle; the partial files go with it — an incomplete assembly can never be resumed.
- (void)dealloc
{
    NSArray<OCTNgcIncomingAssembly *> *pending = nil;

    @synchronized (_assemblies) {
        pending = _assemblies.allValues;
        [_assemblies removeAllObjects];
    }

    for (OCTNgcIncomingAssembly *assembly in pending) {
        [self stopNackTimerForAssembly:assembly];

        // KHANDAQ (0.2.57): the bytes of a file still coming are in its hidden file; nothing is under its name.
        if (assembly.partialPath.length > 0) {
            [[NSFileManager defaultManager] removeItemAtPath:assembly.partialPath error:nil];
        }
    }
}

#pragma mark - Public

+ (BOOL)shouldUseChunkedTransferForFileSize:(uint64_t)fileSize
{
    return fileSize > kOCTNgcMaxFileSize;
}

+ (NSString *)generateMsgIdHex
{
    uint8_t bytes[32];

    if (SecRandomCopyBytes(kSecRandomDefault, sizeof(bytes), bytes) != errSecSuccess) {
        arc4random_buf(bytes, sizeof(bytes));
    }

    return [OCTTox binToHexString:bytes length:sizeof(bytes)];
}

- (NSSet<NSString *> *)incomingFilePathsInProgress
{
    NSMutableSet<NSString *> *paths = [NSMutableSet new];

    @synchronized (self.assemblies) {
        for (OCTNgcIncomingAssembly *assembly in self.assemblies.allValues) {
            if (assembly.outPath.length > 0) {
                [paths addObject:assembly.outPath];
            }
            if (assembly.partialPath.length > 0) {
                [paths addObject:assembly.partialPath];
            }
        }
    }

    return paths;
}

- (NSDictionary<NSString *, NSString *> *)incomingFilesComingInGroupNumber:(uint32_t)groupNumber
{
    NSArray<OCTNgcIncomingAssembly *> *coming = nil;

    // A copy, then each assembly under its own lock: never one lock inside the other.
    @synchronized (self.assemblies) {
        coming = self.assemblies.allValues;
    }

    NSMutableDictionary<NSString *, NSString *> *files = [NSMutableDictionary new];

    for (OCTNgcIncomingAssembly *assembly in coming) {
        @synchronized (assembly) {
            if (assembly.groupNumber == groupNumber && assembly.msgId.length == 32) {
                NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
                files[msgIdHex] = assembly.rowPublicKeyHex ?: @"";
            }
        }
    }

    return [files copy];
}

+ (NSString *)partialPathForGroupFilePath:(NSString *)filePath msgIdHex:(NSString *)msgIdHex
{
    NSString *name = [NSString stringWithFormat:@".%@.part", msgIdHex.lowercaseString];
    // KHANDAQ (task 18, I8): a file of the open second space comes into its temporary folder, never plain into its own.
    NSString *folder = [OCTSpaceFiles partialFolderForPath:filePath] ?: [filePath stringByDeletingLastPathComponent];
    return [folder stringByAppendingPathComponent:name];
}

/**
 * KHANDAQ (0.2.57): the names, in lower case, a file that comes now cannot take: those the messages of the group give
 * their files (namesInUse), and those of the files still coming, which are not on disk before their last chunk.
 */
- (NSSet<NSString *> *)namesTakenWithNamesInUse:(NSSet<NSString *> *)namesInUse
{
    NSMutableSet<NSString *> *taken = namesInUse ? [namesInUse mutableCopy] : [NSMutableSet new];

    @synchronized (self.assemblies) {
        for (OCTNgcIncomingAssembly *assembly in self.assemblies.allValues) {
            if (assembly.outPath.length > 0) {
                [taken addObject:[[assembly.outPath lastPathComponent] lowercaseString]];
            }
        }
    }

    return taken;
}

- (void)cancelSendForMsgIdHex:(NSString *)msgIdHex
{
    if (msgIdHex.length == 0) {
        return;
    }

    // KHANDAQ (0.2.57): at once: the file may be waiting for the pace on another queue, and stops at its next packet.
    // KHANDAQ (02.12.2026, MED-13): a Send again that waits to take the cancel back gives way to this one.
    @synchronized (self.cancelledMsgIdHexes) {
        [self.cancelledMsgIdHexes addObject:msgIdHex.lowercaseString];
        [self.resumingMsgIdHexes removeObject:msgIdHex.lowercaseString];
    }
}

- (void)resumeSendForMsgIdHex:(NSString *)msgIdHex resumed:(void (^)(void))resumed
{
    NSParameterAssert(resumed);

    if (msgIdHex.length == 0) {
        return;
    }

    NSString *key = msgIdHex.lowercaseString;
    @synchronized (self.cancelledMsgIdHexes) {
        [self.resumingMsgIdHexes addObject:key];
    }

    // The upload queue runs one send at a time: this comes after the send the cancel stopped, which ends at its next
    // packet, and before any send asked for after it. Taken back sooner, the cancel would let that send go on.
    dispatch_async(self.uploadQueue, ^{
        BOOL resumes = NO;
        @synchronized (self.cancelledMsgIdHexes) {
            resumes = [self.resumingMsgIdHexes containsObject:key];
            if (resumes) {
                [self.resumingMsgIdHexes removeObject:key];
                [self.cancelledMsgIdHexes removeObject:key];
            }
        }

        if (resumes) {
            dispatch_async(dispatch_get_main_queue(), resumed);
        }
    });
}

- (BOOL)isSendCancelledForMsgIdHex:(NSString *)msgIdHex
{
    if (msgIdHex.length == 0) {
        return NO;
    }

    @synchronized (self.cancelledMsgIdHexes) {
        return [self.cancelledMsgIdHexes containsObject:msgIdHex.lowercaseString];
    }
}

- (void)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                           peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                       data:(NSData *)data
{
    if (data.length < 8) {
        return;
    }

    const uint8_t *bytes = data.bytes;

    if (! [self isKhandaqMagic:bytes]) {
        return;
    }

    const uint8_t pkt = bytes[7];

    // KHANDAQ (PWR-01 step 4b, PRS-02): only the four packets of a file go on. Any other packet of version 1 comes here
    // too, the rows of history to us alone (01 01 to 01 04) or one of a later Khandaq (01 72, docs/DESIGN-online-badge.md
    // section 12), and each held toxcore's pace 30 s below as the data of a file does.
    if (pkt != kOCTNgcPktFileSingle && pkt != kOCTNgcPktFileBegin && pkt != kOCTNgcPktFileChunk
        && pkt != kOCTNgcPktFileRequest) {
        return;
    }

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a file over 200 MiB comes as v2, its BEGIN and its
    // chunks; a REQUEST of v2 asks for a file of ours of v2.
    const BOOL v2 = bytes[6] == kOCTLargeFileVersionV2
                    && (pkt == kOCTNgcPktFileBegin || pkt == kOCTNgcPktFileChunk || pkt == kOCTNgcPktFileRequest);
    if (bytes[6] != kOCTLargeFileVersionV1 && ! v2) {
        return;
    }
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member that asks for a file takes back its STOP of it, before
    // the request is served: our sends of it go to that member again.
    if (pkt == kOCTNgcPktFileRequest && data.length >= kOCTNgcFileRequestHeader) {
        [self memberAsksAgainForFileWithGroupNumber:groupNumber
                                           msgIdHex:[OCTTox binToHexString:(uint8_t *)data.bytes + 8 length:32]
                                   peerPublicKeyHex:peerPublicKeyHex];
    }
    // The notice for old members a BEGIN of v2 names is told here, on the main thread, whether its file is taken or
    // not: the text is hidden where the BEGIN came (docs/LARGE-FILES.md section 3).
    if (v2 && pkt == kOCTNgcPktFileBegin) {
        OCTLargeFileBeginV2 *begin = [OCTLargeFileRules parseBeginV2:data];
        if (! begin || begin.sizeBytes <= kOCTLargeFileV1GroupCapBytes) {
            return;
        }
        void (^named)(uint32_t, NSString *, NSData *) = self.noticeNamedBlock;
        if (named && peerPublicKeyHex.length > 0) {
            named(groupNumber, peerPublicKeyHex, begin.noticeHash);
        }
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a file of one packet or a BEGIN the group's moderation
    // keeps out keeps nothing, asked by the member that sends it before a source or the downloads rule is.
    if ((pkt == kOCTNgcPktFileSingle || pkt == kOCTNgcPktFileBegin)
        && [self keepsOutFileData:data groupNumber:groupNumber peerPublicKeyHex:peerPublicKeyHex]) {
        return;
    }

    // KHANDAQ (0.2.56): the directory block reads the Realm (it looks the group's chat up), and the Realm
    // lives on the main thread, the thread of this callback. It ran on sendQueue with the handlers below
    // and threw "Realm accessed from incorrect thread" on EVERY incoming group file, a photo of a few
    // kilobytes as much as a video. Look it up here, before the hop: only a SINGLE or a BEGIN stores a file.
    NSString *directory = nil;
    NSSet<NSString *> *namesInUse = nil;
    // KHANDAQ (inbox #77): and when the offer came, for its row. A text its sender sends right after the offer (the
    // caption of a photo, Android since #281, the desktop since #323) has its callback queued on the main thread before
    // the hop below comes back, and was stored first: older than its photo, above it and on its own.
    NSTimeInterval offeredAt = 0;
    // KHANDAQ (GRP-16, docs/PARITY.md): and the row itself, written then (incomingOfferedRowBlock), whose id the blocks
    // of the file carry: the caption that comes right after the offer is stored after its photo, as on Android.
    NSString *offeredRowId = nil;

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): a BEGIN of v1 of a row of the
    // history that keeps its author's signature is taken only from the source asked; the row is its author's, whoever
    // sends its bytes. Asked here, on the main thread, where the Realm is.
    OCTNgcSourcedFile *sourced = nil;
    NSString *rowPublicKeyHex = peerPublicKeyHex;
    if (pkt == kOCTNgcPktFileBegin && ! v2 && data.length >= kOCTNgcFileBeginHeader) {
        NSString *refusal = nil;
        sourced = [self sourcedFileOfBeginData:data
                                   groupNumber:groupNumber
                              peerPublicKeyHex:peerPublicKeyHex
                                       refusal:&refusal];
        if (refusal) {
            OCTLogInfo(@"NGC group file %@: BEGIN from peer %u, %@: dropped",
                       OCTNgcShortMsgId([OCTTox binToHexString:(uint8_t *)data.bytes + 8 length:32]), peerId, refusal);
            return;
        }
        if (sourced) {
            rowPublicKeyHex = sourced.authorKeyHex;
        }
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a BEGIN of a file stopped or deleted here is answered with a
    // STOP to the member that sent it, alone, at most once in 5 s, and goes on as before.
    if (pkt == kOCTNgcPktFileBegin) {
        [self answerBeginData:data
                  groupNumber:groupNumber
                       peerId:peerId
             peerPublicKeyHex:peerPublicKeyHex
              rowPublicKeyHex:rowPublicKeyHex];
    }

    // KHANDAQ (inbox #106, task 14): a chunked file of a member that the downloads rule does not take keeps nothing:
    // its row waits for a tap (fetchIncomingFileWithGroupNumber:...). Asked here, on the main thread, where the rule
    // reads the Realm and the settings; a file that comes already, as one a tap fetched, is taken.
    if (pkt == kOCTNgcPktFileBegin && data.length >= kOCTNgcFileBeginHeader && ! [self takesBeginData:data
                                                                                        groupNumber:groupNumber
                                                                                             peerId:peerId
                                                                                   peerPublicKeyHex:rowPublicKeyHex]) {
        return;
    }
    // KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file of one packet the rule does not take keeps nothing either, as
    // on Android and the desktop: its row waits for a tap, which asks its sender (a BEGIN and its one chunk come).
    if (pkt == kOCTNgcPktFileSingle && data.length > kOCTNgcSingleFileHeader && data.length <= kOCTNgcMaxPacketSize
        && ! [self takesSingleData:data groupNumber:groupNumber peerId:peerId peerPublicKeyHex:peerPublicKeyHex]) {
        return;
    }

    if (pkt == kOCTNgcPktFileSingle || pkt == kOCTNgcPktFileBegin) {
        directory = self.incomingFilesDirectoryBlock(groupNumber) ?: @"";
        NSSet<NSString *> *(^namesInUseBlock)(uint32_t) = self.incomingFileNamesInUseBlock;
        namesInUse = namesInUseBlock ? namesInUseBlock(groupNumber) : nil;
        offeredAt = [[NSDate date] timeIntervalSince1970];
        if (! sourced) {
            offeredRowId = [self rowOfOfferData:data
                                    groupNumber:groupNumber
                                         peerId:peerId
                               peerPublicKeyHex:peerPublicKeyHex
                                      directory:directory
                                      offeredAt:offeredAt];
        }
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): what rule 7 says of a send of
    // a file of ours this transfer holds to the member that asks for it, read here, on the main thread, where the Realm
    // is (memberSendRuleBlock); a request that finds its file only on the queue below reads it there.
    OCTNgcRequestRule *requestRule = pkt == kOCTNgcPktFileRequest
                                     ? [self requestRuleOfData:data groupNumber:groupNumber
                                              peerPublicKeyHex:peerPublicKeyHex]
                                     : nil;

    // KHANDAQ (PWR-01 step 4b, inbox #87): the data of a file holds toxcore's pace.
    void (^came)(uint32_t) = self.fileDataCameBlock;
    if (came) {
        came(groupNumber);
    }

    // KHANDAQ (audit): the Single/Chunk handlers do synchronous file I/O (writeToFile:) that would jank
    // the UI, so all incoming assembly runs on the serial sendQueue: it keeps the chunks in order and the
    // @synchronized guards make the handlers thread-safe. Nothing on that queue may touch the Realm: the
    // directory is looked up above, and every block that updates the chat is handed to the main queue.
    dispatch_async(self.sendQueue, ^{
        switch (pkt) {
            case kOCTNgcPktFileSingle:
                [self handleIncomingSingleWithGroupNumber:groupNumber
                                                   peerId:peerId
                                         peerPublicKeyHex:peerPublicKeyHex
                                                     data:data
                                                directory:directory
                                               namesInUse:namesInUse
                                                offeredAt:offeredAt
                                             offeredRowId:offeredRowId];
                break;
            case kOCTNgcPktFileBegin:
                [self handleIncomingBeginWithGroupNumber:groupNumber
                                                  peerId:peerId
                                        peerPublicKeyHex:peerPublicKeyHex
                                                    data:data
                                               directory:directory
                                              namesInUse:namesInUse
                                               offeredAt:offeredAt
                                                 sourced:sourced
                                            offeredRowId:offeredRowId];
                break;
            case kOCTNgcPktFileChunk:
                [self handleIncomingChunkWithGroupNumber:groupNumber
                                                  peerId:peerId
                                        peerPublicKeyHex:peerPublicKeyHex
                                                    data:data];
                break;
            case kOCTNgcPktFileRequest:
                [self handleIncomingRequestWithGroupNumber:groupNumber peerId:peerId data:data requestRule:requestRule];
                break;
            default:
                break;
        }
    });
}

- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
              progress:(void (^)(float))progressBlock
            completion:(void (^)(BOOL, NSError *))completion
{
    [self sendFileAtPath:filePath
             groupNumber:groupNumber
                msgIdHex:msgIdHex
                 offered:nil
                progress:progressBlock
              completion:completion];
}

- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
               offered:(void (^)(void))offeredBlock
              progress:(void (^)(float))progressBlock
            completion:(void (^)(BOOL, NSError *))completion
{
    [self sendFileAtPath:filePath
             groupNumber:groupNumber
                msgIdHex:msgIdHex
                  sentAt:0
                 offered:offeredBlock
                progress:progressBlock
              completion:completion];
}

- (void)sendFileAtPath:(NSString *)filePath
           groupNumber:(uint32_t)groupNumber
              msgIdHex:(NSString *)msgIdHex
                sentAt:(NSTimeInterval)sentAt
               offered:(void (^)(void))offeredBlock
              progress:(void (^)(float))progressBlock
            completion:(void (^)(BOOL, NSError *))completion
{
    NSParameterAssert(filePath);
    NSParameterAssert(msgIdHex);

    // KHANDAQ (task 14, part 2): whether the notice for old members of a file of v2 went before, asked here, on the
    // thread of the caller, where the app keeps it.
    BOOL (^went)(NSString *) = self.largeFileNoticeWentBlock;
    const BOOL noticeWent = went ? went(msgIdHex.lowercaseString) : NO;
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and the place an earlier run kept for its send.
    NSInteger (^kept)(uint32_t, NSString *) = self.keptOwnSendPlaceBlock;
    const NSInteger keptChunk = kept ? kept(groupNumber, msgIdHex.lowercaseString) : -1;
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and the group its number names now (groupChatIdHexBlock): the
    // file goes only while the number still names it.
    NSString *(^chatIdAt)(uint32_t, uint32_t, NSString **) = self.groupChatIdHexBlock;
    NSString *chatIdHex = chatIdAt ? chatIdAt(groupNumber, 0, NULL) : nil;
    const BOOL groupKnown = ! chatIdAt || chatIdHex.length > 0;
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): and what rule 7 says of this send, which
    // its packets ask on the queue that sends.
    id<OCTNgcOwnSendRule> (^ruleOf)(uint32_t, NSString *) = self.ownSendRuleBlock;
    id<OCTNgcOwnSendRule> rule = ruleOf ? ruleOf(groupNumber, msgIdHex) : nil;

    dispatch_async(self.uploadQueue, ^{
        NSError *error = nil;
        BOOL success = [self sendFileAtPathOnWorker:filePath
                                        groupNumber:groupNumber
                                          chatIdHex:chatIdHex
                                         groupKnown:groupKnown
                                           msgIdHex:msgIdHex
                                            created:[OCTLargeFileRules createdOfSentMs:(int64_t)(sentAt * 1000.0)]
                                         noticeWent:noticeWent
                                          keptChunk:keptChunk
                                               rule:rule
                                            offered:offeredBlock
                                           progress:progressBlock
                                              error:&error];

        if (completion) {
            dispatch_async(dispatch_get_main_queue(), ^{
                completion(success, error);
            });
        }
    });
}

#pragma mark - Send

- (BOOL)sendFileAtPathOnWorker:(NSString *)filePath
                   groupNumber:(uint32_t)groupNumber
                     chatIdHex:(nullable NSString *)chatIdHex
                    groupKnown:(BOOL)groupKnown
                      msgIdHex:(NSString *)msgIdHex
                       created:(uint32_t)created
                    noticeWent:(BOOL)noticeWent
                     keptChunk:(NSInteger)keptChunk
                          rule:(nullable id<OCTNgcOwnSendRule>)rule
                       offered:(void (^)(void))offeredBlock
                      progress:(void (^)(float))progressBlock
                         error:(NSError **)error
{
    NSFileManager *fileManager = [NSFileManager defaultManager];
    BOOL isDirectory = NO;

    if (! [fileManager fileExistsAtPath:filePath isDirectory:&isDirectory] || isDirectory) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"File not found"];
        return NO;
    }

    NSDictionary *attributes = [fileManager attributesOfItemAtPath:filePath error:nil];
    uint64_t fileSize = [attributes[NSFileSize] unsignedLongLongValue];

    // KHANDAQ (task 14, part 2): 1 up to 200 MiB, 2 above it while v2 sending is on, and no other.
    const uint8_t version = [OCTLargeFileRules sendVersionOfSize:fileSize v2SendOn:self.v2SendOn];
    if (version == 0) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorFileTooLarge reason:@"File size is not supported"];
        return NO;
    }

    NSData *msgId = [self msgIdDataFromHex:msgIdHex];

    if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
        return NO;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its number named no group as it started: it ends as a send with
    // no member, which waits for one and goes under the number its group has then.
    if (! groupKnown) {
        OCTLogInfo(@"NGC group file %@: group %u is not at its number: it waits", OCTNgcShortMsgId(msgIdHex),
                   groupNumber);
        [self fillError:error code:OCTNgcGroupFileTransferErrorNoMember reason:@"The group is not at its number"];
        return NO;
    }

    if ([self.class shouldUseChunkedTransferForFileSize:fileSize]) {
        return [self sendChunkedFileAtPath:filePath
                               groupNumber:groupNumber
                                 chatIdHex:chatIdHex
                                     msgId:msgId
                                  fileSize:fileSize
                                  fileName:[filePath lastPathComponent]
                                   version:version
                                   created:created
                                noticeWent:noticeWent
                                 keptChunk:keptChunk
                                      rule:rule
                                   offered:offeredBlock
                                  progress:progressBlock
                                     error:error];
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): a file of
    // one packet goes as a file in chunks goes, as its BEGIN and its one chunk to each member the rule lets it go to,
    // alone, once rule 7 decides for it: as its send starts, or as the pace lets its 01 11 go. Else its 01 11 goes to
    // the group, as before.
    OCTNgcOwnSendTargets *targets = [[OCTNgcOwnSendTargets alloc] initWithRule:rule];
    if (! [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex]) {
        if (progressBlock) {
            dispatch_async(dispatch_get_main_queue(), ^{
                progressBlock(0.5f);
            });
        }

        BOOL (^toGroup)(void) = rule ? ^BOOL {
            return ! [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex];
        } : nil;
        BOOL sent = [self sendSingleFileAtPath:filePath
                                   groupNumber:groupNumber
                                     chatIdHex:chatIdHex
                                         msgId:msgId
                                      msgIdHex:msgIdHex
                                      fileSize:fileSize
                                      fileName:[filePath lastPathComponent]
                                       created:created
                                          goes:toGroup
                                       offered:offeredBlock
                                         error:error];

        if (sent && progressBlock) {
            dispatch_async(dispatch_get_main_queue(), ^{
                progressBlock(1.0f);
            });
        }

        // Its 01 11 did not go only because rule 7 decided for it as the pace let it go: it goes alone below.
        if (sent || ! targets.alone) {
            return sent;
        }
    }

    return [self sendChunkedFileAtPath:filePath
                           groupNumber:groupNumber
                             chatIdHex:chatIdHex
                                 msgId:msgId
                              fileSize:fileSize
                              fileName:[filePath lastPathComponent]
                               version:version
                               created:created
                            noticeWent:noticeWent
                             keptChunk:keptChunk
                                  rule:rule
                               offered:offeredBlock
                              progress:progressBlock
                                 error:error];
}

/// A file of one packet to its group, as its 01 11 and its 02 52 right after it. KHANDAQ (GRP-28, rule 7): its 01 11
/// goes only while `goes`, asked as the pace lets it go, says YES: NO otherwise, with no error.
- (BOOL)sendSingleFileAtPath:(NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                   chatIdHex:(nullable NSString *)chatIdHex
                       msgId:(NSData *)msgId
                    msgIdHex:(NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                    fileName:(NSString *)fileName
                     created:(uint32_t)created
                        goes:(nullable BOOL (^)(void))goes
                     offered:(void (^)(void))offeredBlock
                       error:(NSError **)error
{
    NSData *fileData = [NSData dataWithContentsOfFile:filePath options:NSDataReadingMappedIfSafe error:error];

    if (! fileData) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"Cannot read file"];
        return NO;
    }

    if (fileData.length != fileSize) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"Unexpected file size"];
        return NO;
    }

    NSMutableData *packet = [NSMutableData dataWithCapacity:kOCTNgcSingleFileHeader + fileData.length];
    [self appendMagicToData:packet];
    [packet appendBytes:&(uint8_t){kOCTNgcPktFileSingle} length:1];
    [self appendMsgId:msgId toData:packet];
    [self appendU32BE:created toData:packet];
    [self appendFilename:fileName toData:packet];
    [packet appendData:fileData];

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): its 02 52, made from the bytes it carries,
    // goes right after it to the group; the file went whether it goes or not.
    NSData *signature = [self ownFileSignatureOfOffer:packet filePath:filePath groupNumber:groupNumber msgIdHex:msgIdHex];

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): to a group with a member only.
    if (! [self awaitMemberOfGroupNumber:groupNumber msgIdHex:msgIdHex error:error] ||
        ! [self sendPacedPacket:packet groupNumber:groupNumber chatIdHex:chatIdHex msgIdHex:msgIdHex goes:goes
                          error:error]) {
        return NO;
    }

    if (signature) {
        [self sendPacedPacket:signature groupNumber:groupNumber chatIdHex:chatIdHex msgIdHex:msgIdHex error:nil];
    }

    // KHANDAQ (X-5, docs/LARGE-FILES.md section 2): kept for a member who asks for it (a tap in Khandaq Community, where
    // nothing comes by itself), a file of one packet too, as on Android and the desktop: by its path, never its bytes;
    // it goes again as a BEGIN and its one chunk, read again from the file. One without a path is not kept.
    if (filePath.length > 0) {
        OCTNgcSentChunkedFile *kept = [self sentContextOfFileAtPath:filePath
                                                        groupNumber:groupNumber
                                                          chatIdHex:chatIdHex
                                                              msgId:msgId
                                                           fileSize:fileSize
                                                           fileName:fileName
                                                            version:kOCTLargeFileVersionV1
                                                            created:created
                                                         fileSha256:nil
                                                         noticeHash:nil];
        // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): its one packet went to toxcore in this run.
        kept.wentWhole = YES;
        [self keepSentContext:kept msgIdHex:msgIdHex];
    }

    void (^offerSent)(uint32_t, NSString *, NSString *) = self.offerSentBlock;
    if (offerSent) {
        offerSent(groupNumber, msgIdHex, fileName);
    }
    if (offeredBlock) {
        dispatch_async(dispatch_get_main_queue(), offeredBlock);
    }
    return YES;
}

- (BOOL)sendChunkedFileAtPath:(NSString *)filePath
                  groupNumber:(uint32_t)groupNumber
                    chatIdHex:(nullable NSString *)chatIdHex
                        msgId:(NSData *)msgId
                     fileSize:(uint64_t)fileSize
                     fileName:(NSString *)fileName
                      version:(uint8_t)version
                      created:(uint32_t)created
                   noticeWent:(BOOL)noticeWent
                    keptChunk:(NSInteger)keptChunk
                         rule:(nullable id<OCTNgcOwnSendRule>)rule
                      offered:(void (^)(void))offeredBlock
                     progress:(void (^)(float))progressBlock
                        error:(NSError **)error
{
    NSString *msgIdHex = [OCTTox binToHexString:msgId.bytes length:msgId.length];

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a file of v2 is read whole for its SHA-256 here, on the
    // upload queue, never on the main thread nor on the queue of the packets, and its BEGIN names it with the hash of
    // the notice for old members: none goes without them. One cancelled while it is read goes to nobody.
    NSString *noticeText = nil;
    NSData *fileSha256 = nil;
    NSData *noticeHash = nil;
    if (version == kOCTLargeFileVersionV2) {
        noticeText = [self largeFileNoticeTextOfFileName:fileName fileSize:fileSize msgIdHex:msgIdHex];
        if (noticeText.length == 0) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorSendFailed reason:@"No words for the notice"];
            return NO;
        }
        __weak typeof(self) weakSelf = self;
        fileSha256 = [OCTLargeFileRules sha256OfFileAtPath:filePath stop:^BOOL {
            __strong typeof(weakSelf) self = weakSelf;
            return ! self || [self isSendCancelledForMsgIdHex:msgIdHex];
        }];
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
            return NO;
        }
        if (fileSha256.length != 32) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"Cannot read file"];
            return NO;
        }
        noticeHash = [OCTLargeFileRules noticeHashOfText:noticeText];
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a send of it that ended for want of a member goes on from the
    // chunk it reached; one of a file this run has not sent, after the place an earlier run kept.
    const NSUInteger firstChunk = [self chunkToGoOnFromForMsgIdHex:msgIdHex
                                                          filePath:filePath
                                                       groupNumber:groupNumber
                                                          fileSize:fileSize
                                                           version:version
                                                         keptChunk:keptChunk];

    // KHANDAQ (#15): remember this send so we can re-serve chunks a receiver NACKs for.
    OCTNgcSentChunkedFile *sentContext = [self sentContextOfFileAtPath:filePath
                                                          groupNumber:groupNumber
                                                            chatIdHex:chatIdHex
                                                                msgId:msgId
                                                             fileSize:fileSize
                                                             fileName:fileName
                                                              version:version
                                                              created:created
                                                           fileSha256:fileSha256
                                                           noticeHash:noticeHash];
    const int totalChunks = sentContext.totalChunks;
    NSData *beginPacket = sentContext.beginPacket;
    sentContext.uploadUnderWay = YES;
    sentContext.ownSend = YES;
    // The chunks before it went to the members that were there (a request of one is answered for them meanwhile).
    sentContext.chunksHandedOver = MIN(firstChunk, (NSUInteger)totalChunks);
    BOOL (^endUpload)(BOOL) = ^BOOL (BOOL sent) {
        @synchronized (sentContext) {
            sentContext.uploadUnderWay = NO;
        }
        return sent;
    };
    // KHANDAQ (MED-16): its group had no member (awaitMemberOfGroupNumber:msgIdHex:error:): it stops where it is and
    // waits for one; or it was cancelled meanwhile.
    BOOL (^endWithoutMember)(NSError *) = ^BOOL (NSError *why) {
        if ([why.domain isEqualToString:kOCTNgcGroupFileTransferErrorDomain] &&
            why.code == OCTNgcGroupFileTransferErrorNoMember) {
            NSUInteger reached = 0;
            @synchronized (sentContext) {
                sentContext.waitsForMember = YES;
                reached = sentContext.chunksHandedOver;
            }
            OCTLogInfo(@"NGC group file %@ waits for a member of group %u at chunk %lu of %d",
                       OCTNgcShortMsgId(msgIdHex), groupNumber, (unsigned long)reached, totalChunks);
        }
        if (error) {
            *error = why;
        }
        return endUpload(NO);
    };
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): what members asked for of the file kept again for them alone
    // goes with this send, once; from here on their requests come to the send.
    OCTNgcSentChunkedFile *keptAgain = nil;
    @synchronized (self.sentChunkedFiles) {
        keptAgain = self.sentChunkedFiles[msgIdHex.lowercaseString];
    }
    [self keepSentContext:sentContext msgIdHex:msgIdHex];
    [self takeResendsOfFileKeptAgain:keptAgain intoContext:sentContext firstChunk:firstChunk];

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 of a BEGIN of v1, made before the
    // BEGIN goes (the file is read for its hash), goes right after it to the group; the file goes whether it goes or not.
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): with the switch on, made of the BEGIN that goes once the way of its
    // caption is taken: below for the group, and in sendOwnBeginOfContext:... for a member alone.
    NSData *signature = self.captionFieldsSendOn ? nil : [self signatureOfSentContext:sentContext msgIdHex:msgIdHex];
    // KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): whether its packets go to members alone,
    // weighed before each of them, and again as the pace lets one go to the group
    // (ownSendGoesAlone:groupNumber:msgIdHex:): once rule 7 decides for it then, that packet goes to members alone too.
    OCTNgcOwnSendTargets *targets = [[OCTNgcOwnSendTargets alloc] initWithRule:rule];
    const BOOL beginsAlone = [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex];
    BOOL (^toGroup)(void) = rule ? ^BOOL {
        return ! [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex];
    } : nil;
    NSError *sendError = nil;

    NSError *noMember = nil;
    if (! beginsAlone && ! [self awaitMemberOfGroupNumber:groupNumber msgIdHex:msgIdHex error:&noMember]) {
        return endWithoutMember(noMember);
    }
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): sent again in this run once each member it goes to stopped it
    // (STOP), and none asked for it again: nothing of it goes, and it ends as a send that went whole.
    if (! beginsAlone && [self everyMemberStoppedFileWithGroupNumber:groupNumber msgIdHex:msgIdHex]) {
        OCTLogInfo(@"NGC group file %@: each member it goes to stopped it: nothing of it goes",
                   OCTNgcShortMsgId(msgIdHex));
        return endUpload(YES);
    }
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, One way a file): with the switch on, the BEGIN to the group goes as
    // the way of its caption says, taken once a member is there and right before it goes, and its 02 52 is made of
    // it; with no way neither goes, and the send ends as one that failed, as Android's does: Send again takes it again.
    if (! beginsAlone && self.captionFieldsSendOn) {
        if (! [self takeCaptionWayOfContext:sentContext msgIdHex:msgIdHex alone:NO]) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorSendFailed reason:@"No way of its caption"];
            return endUpload(NO);
        }
        beginPacket = sentContext.beginPacket;
        signature = [self signatureOfSentContext:sentContext msgIdHex:msgIdHex];
    }
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its group no longer at its number, it ends as a send with no
    // member, from where it stands (sendPacedPacket:groupNumber:chatIdHex:msgIdHex:error:).
    if (! beginsAlone && ! [self sendPacedPacket:beginPacket groupNumber:groupNumber chatIdHex:chatIdHex
                                        msgIdHex:msgIdHex goes:toGroup error:&sendError] && ! targets.alone) {
        return endWithoutMember(sendError);
    }

    if (! targets.alone && signature) {
        [self sendPacedPacket:signature groupNumber:groupNumber chatIdHex:chatIdHex msgIdHex:msgIdHex goes:toGroup
                        error:nil];
    }

    if (targets.alone) {
        // KHANDAQ (GRP-28, rule 7): its BEGIN, its 02 52 and what goes with them to each member it goes to, alone.
        const OCTNgcAloneSend begun = [self sendOwnPacket:nil
                                                  targets:targets
                                                  context:sentContext
                                                signature:signature
                                                 msgIdHex:msgIdHex
                                                    error:&sendError];
        if (begun == OCTNgcAloneSendAllStopped) {
            OCTLogInfo(@"NGC group file %@: each member it goes to alone stopped it: nothing of it goes",
                       OCTNgcShortMsgId(msgIdHex));
            return endUpload(YES);
        }
        if (begun != OCTNgcAloneSendWent) {
            return endWithoutMember(sendError);
        }
    }

    // KHANDAQ (task 14, part 2): the notice for old members, as an ordinary text right after the first BEGIN of v2 that
    // went, before the members are told of the entry; never with a BEGIN again, nor once it went before.
    if (version == kOCTLargeFileVersionV2 && ! noticeWent) {
        BOOL (^sendNotice)(uint32_t, NSString *) = self.largeFileNoticeSendBlock;
        if (sendNotice && sendNotice(groupNumber, noticeText)) {
            void (^sent)(uint32_t, NSString *, NSData *) = self.largeFileNoticeSentBlock;
            if (sent) {
                NSString *sentIdHex = msgIdHex.lowercaseString;
                NSData *sentHash = noticeHash;
                dispatch_async(dispatch_get_main_queue(), ^{
                    sent(groupNumber, sentIdHex, sentHash);
                });
            }
        }
    }

    // KHANDAQ (GRP-28, rule 7): nothing of a send to members alone goes to the group: what goes with its BEGIN went to
    // each member with it (privateOfferSentBlock).
    void (^offerSent)(uint32_t, NSString *, NSString *) = targets.alone ? self.offerSentAloneBlock
                                                                         : self.offerSentBlock;
    if (offerSent) {
        offerSent(groupNumber, msgIdHex, fileName);
    }
    // KHANDAQ (inbox #77): before the chunks, which take long over a relay; a text sent from it is what the members
    // get right after the offer.
    if (offeredBlock) {
        dispatch_async(dispatch_get_main_queue(), offeredBlock);
    }

    NSFileHandle *handle = [NSFileHandle fileHandleForReadingAtPath:filePath];

    if (! handle) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"Cannot read file"];
        return endUpload(NO);
    }

    if (firstChunk > 0) {
        OCTLogInfo(@"NGC group file %@ goes on from chunk %lu of %d", OCTNgcShortMsgId(msgIdHex),
                   (unsigned long)firstChunk, totalChunks);
    }

    for (int chunkIndex = (int)MIN(firstChunk, (NSUInteger)totalChunks); chunkIndex < totalChunks; chunkIndex++) {
        uint64_t offset = (uint64_t)chunkIndex * kOCTNgcChunkPayloadMax;
        NSUInteger toRead = (NSUInteger)MIN(kOCTNgcChunkPayloadMax, fileSize - offset);
        [handle seekToFileOffset:offset];
        NSData *payload = [handle readDataOfLength:toRead];

        if (payload.length != toRead) {
            [handle closeFile];
            [self fillError:error code:OCTNgcGroupFileTransferErrorMissingFile reason:@"Unexpected EOF"];
            return endUpload(NO);
        }

        NSMutableData *chunkPacket = [NSMutableData dataWithCapacity:kOCTNgcFileChunkHeader + payload.length];
        [self appendMagicToData:chunkPacket version:version];
        [chunkPacket appendBytes:&(uint8_t){kOCTNgcPktFileChunk} length:1];
        [self appendMsgId:msgId toData:chunkPacket];
        [self appendU32BE:(uint32_t)chunkIndex toData:chunkPacket];
        [self appendU32BE:(uint32_t)payload.length toData:chunkPacket];
        [chunkPacket appendData:payload];

        // KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): to members alone from the first packet
        // rule 7 decided for it at, as the pace let a packet go to the group too, to the end of the send.
        const BOOL alone = [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex];
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): to a group with a member only. With none it went on to
        // nobody, at the pace of one member, to its end, and was marked sent.
        if (! alone && ! [self awaitMemberOfGroupNumber:groupNumber msgIdHex:msgIdHex error:&noMember]) {
            [handle closeFile];
            return endWithoutMember(noMember);
        }
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a packet to the group goes to each member, so it goes on
        // while one member it goes to did not stop it (STOP), and ends as a send that went whole once each did: a
        // member that wants it later asks for it.
        if (! alone && [self everyMemberStoppedFileWithGroupNumber:groupNumber msgIdHex:msgIdHex]) {
            [handle closeFile];
            OCTLogInfo(@"NGC group file %@: each member it goes to stopped it at chunk %d of %d: it ends as sent",
                       OCTNgcShortMsgId(msgIdHex), chunkIndex, totalChunks);
            return endUpload(YES);
        }
        // KHANDAQ (0.2.57): at the pace, so a member's send array never fills.
        if (! alone && ! [self sendPacedPacket:chunkPacket groupNumber:groupNumber chatIdHex:chatIdHex
                                      msgIdHex:msgIdHex goes:toGroup error:&sendError] && ! targets.alone) {
            [handle closeFile];
            return endWithoutMember(sendError);
        }
        if (targets.alone) {
            const OCTNgcAloneSend sent = [self sendOwnPacket:chunkPacket
                                                     targets:targets
                                                     context:sentContext
                                                   signature:signature
                                                    msgIdHex:msgIdHex
                                                       error:&sendError];
            if (sent == OCTNgcAloneSendAllStopped) {
                [handle closeFile];
                OCTLogInfo(@"NGC group file %@: each member it goes to alone stopped it at chunk %d of %d: it ends as "
                           @"sent", OCTNgcShortMsgId(msgIdHex), chunkIndex, totalChunks);
                return endUpload(YES);
            }
            if (sent != OCTNgcAloneSendWent) {
                [handle closeFile];
                return endWithoutMember(sendError);
            }
        }
        @synchronized (sentContext) {
            sentContext.chunksHandedOver = (NSUInteger)chunkIndex + 1;
            // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): its last chunk went: it went whole.
            sentContext.wentWhole = chunkIndex + 1 == totalChunks;
        }
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and once every 32 chunks the app keeps where it stands.
        [self keepOwnSendPlaceOfMsgIdHex:msgIdHex groupNumber:groupNumber lastChunk:(NSUInteger)chunkIndex];

        if (progressBlock || self.transferProgressBlock) {
            float chunkProgress = (float)(chunkIndex + 1) / (float)totalChunks;

            if (progressBlock) {
                dispatch_async(dispatch_get_main_queue(), ^{
                    progressBlock(chunkProgress);
                });
            }

            if (self.transferProgressBlock) {
                dispatch_async(dispatch_get_main_queue(), ^{
                    self.transferProgressBlock(groupNumber, msgIdHex, chunkProgress);
                });
            }
        }
    }

    [handle closeFile];
    return endUpload(YES);
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): YES once the group of the file of ours `msgIdHex` has a member to
 * send to (memberToSendToBlock), at once or within kOCTNgcNoMemberGraceMs; NO, with
 * OCTNgcGroupFileTransferErrorNoMember, when it has none for that long, and with the error "cancelled" once the file is
 * cancelled meanwhile.
 */
- (BOOL)awaitMemberOfGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex error:(NSError **)error
{
    BOOL (^member)(uint32_t) = self.memberToSendToBlock;

    if (! member || member(groupNumber)) {
        return YES;
    }

    const uint64_t since = self.nowMsBlock();
    while (YES) {
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
            return NO;
        }
        const uint64_t now = self.nowMsBlock();
        if (now >= since && now - since >= kOCTNgcNoMemberGraceMs) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorNoMember reason:@"No member to send to"];
            return NO;
        }
        self.sleepMsBlock(kOCTNgcNoMemberLookMs);
        if (member(groupNumber)) {
            return YES;
        }
    }
}

#pragma mark - KHANDAQ (GRP-28) rule 7 for a send of a file of ours (docs/LARGE-FILES.md section 5)

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): whether the
 * next packet of the send of `targets` goes to members alone: from the first packet rule 7 decided for its file at,
 * asked before each packet with the privacy of the group read then, to the end of the send. On the upload queue.
 */
- (BOOL)ownSendGoesAlone:(OCTNgcOwnSendTargets *)targets groupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    if (! targets.alone && targets.rule
        && [targets.rule decidesInPrivateGroup:[self groupReadsPrivateOfGroupNumber:groupNumber]]) {
        targets.alone = YES;
        OCTLogInfo(@"NGC group file %@: rule 7 decides for it: from here on it goes to members alone",
                   OCTNgcShortMsgId(msgIdHex));
    }
    return targets.alone;
}

/// KHANDAQ (GRP-28, rule 7): whether the privacy of the group reads as private now (groupReadsPrivateBlock); it does
/// without that block. On the upload queue.
- (BOOL)groupReadsPrivateOfGroupNumber:(uint32_t)groupNumber
{
    BOOL (^reads)(uint32_t) = self.groupReadsPrivateBlock;
    return reads ? reads(groupNumber) : YES;
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): the members
 * online now (membersOnlineBlock) the next packet of the send of `targets` goes to alone, each by its peer id with its
 * key: while rule 7 decides, with the privacy of the group read now, each it lets the file go to; each once it no
 * longer does. A member that stopped the file (STOP) is left out until it asks for it again; `allStopped` says YES
 * when each member left was. On the upload queue.
 */
- (NSDictionary<NSNumber *, NSString *> *)ownSendMembersOf:(OCTNgcOwnSendTargets *)targets
                                               groupNumber:(uint32_t)groupNumber
                                                  msgIdHex:(NSString *)msgIdHex
                                                allStopped:(BOOL *)allStopped
{
    NSDictionary<NSNumber *, NSString *> *_Nullable (^online)(uint32_t) = self.membersOnlineBlock;
    NSDictionary<NSNumber *, NSString *> *members = online ? online(groupNumber) : nil;
    const BOOL decides = [targets.rule decidesInPrivateGroup:[self groupReadsPrivateOfGroupNumber:groupNumber]];
    NSString *fileKey = [self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex];
    const BOOL anyStopped = [self.stops anyOfFile:fileKey];
    NSMutableDictionary<NSNumber *, NSString *> *goesTo = [NSMutableDictionary dictionary];
    NSUInteger stopped = 0;

    for (NSNumber *peer in members) {
        NSString *key = members[peer];
        if (key.length == 0 || (decides && ! [targets.rule admitsMemberKey:key])) {
            continue;
        }
        if (anyStopped && [self.stops hasFile:fileKey member:key]) {
            stopped++;
            continue;
        }
        goesTo[peer] = key;
    }

    *allStopped = goesTo.count == 0 && stopped > 0;
    return goesTo;
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether a packet of the send of `targets` goes
 * to the member of `memberKey` alone now, asked as the pace lets it go: not once that member stopped the file (STOP)
 * and did not ask for it again; while rule 7 decides, with the privacy of the group read now, only when it lets the
 * file go to that member. On the upload queue.
 */
- (BOOL)ownSend:(OCTNgcOwnSendTargets *)targets
    goesToMemberKey:(NSString *)memberKey
        groupNumber:(uint32_t)groupNumber
           msgIdHex:(NSString *)msgIdHex
{
    if ([self.stops hasFile:[self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex] member:memberKey]) {
        return NO;
    }
    return ! [targets.rule decidesInPrivateGroup:[self groupReadsPrivateOfGroupNumber:groupNumber]]
        || [targets.rule admitsMemberKey:memberKey];
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5, 29.12.2026):
 * whether a packet of a send of a file to the one member of `memberKey` that asked for it goes, as `rule` says
 * (memberSendRuleBlock, serveTheirFileAtPath:...rule:), asked as the pace lets it go: while rule 7 decides, with the
 * privacy of the group read then, only when it lets the file go to that member. nil, for every packet, without a
 * rule. On the queues that send.
 */
- (nullable BOOL (^)(void))goesOfRule:(nullable id<OCTNgcOwnSendRule>)rule
                          toMemberKey:(nullable NSString *)memberKey
                          groupNumber:(uint32_t)groupNumber
{
    if (! rule) {
        return nil;
    }
    return ^BOOL {
        return ! [rule decidesInPrivateGroup:[self groupReadsPrivateOfGroupNumber:groupNumber]]
            || [rule admitsMemberKey:memberKey];
    };
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 5): the packet
 * `packet` of the send of the file of ours of `context`, a chunk, or nil for its BEGIN, to each member it goes to now
 * (ownSendMembersOf:groupNumber:msgIdHex:allStopped:), alone, at the pace of one member each, and only while the peer
 * id of that member still names it and it still goes to that member as the pace lets it go
 * (ownSend:goesToMemberKey:groupNumber:msgIdHex:): before it, to each that has not had them in the send, its BEGIN, its
 * 02 52 `signature` and what goes with them (sendOwnBeginOfContext:signature:toPeerId:peerKeyHex:msgIdHex:goes:).
 * While it goes to none, it looks again, for kOCTNgcNoMemberGraceMs at most. On the upload queue.
 */
- (OCTNgcAloneSend)sendOwnPacket:(nullable NSData *)packet
                         targets:(OCTNgcOwnSendTargets *)targets
                         context:(OCTNgcSentChunkedFile *)context
                       signature:(nullable NSData *)signature
                        msgIdHex:(NSString *)msgIdHex
                           error:(NSError **)error
{
    const uint32_t groupNumber = context.groupNumber;
    NSString *chatIdHex = context.chatIdHex;
    const uint64_t since = self.nowMsBlock();
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): whether a BEGIN of this round finds no way of its caption.
    if (! packet) {
        @synchronized (context) {
            context.captionWayRefused = NO;
        }
    }

    while (YES) {
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
            return OCTNgcAloneSendCancelled;
        }
        // KHANDAQ (MED-16): as to the group, only while the number of the group still names the group of the file.
        if (! [self groupNumber:groupNumber namesChatIdHex:chatIdHex peerId:0 peerKeyHex:nil alone:NO]) {
            [self fillError:error
                       code:OCTNgcGroupFileTransferErrorNoMember
                     reason:@"The group of the file is not at its number"];
            return OCTNgcAloneSendNoMember;
        }

        BOOL allStopped = NO;
        NSDictionary<NSNumber *, NSString *> *members = [self ownSendMembersOf:targets
                                                                   groupNumber:groupNumber
                                                                      msgIdHex:msgIdHex
                                                                    allStopped:&allStopped];
        if (allStopped) {
            return OCTNgcAloneSendAllStopped;
        }
        [targets keepBegunOf:members];

        NSUInteger took = 0;
        for (NSNumber *peer in [members.allKeys sortedArrayUsingSelector:@selector(compare:)]) {
            const uint32_t peerId = peer.unsignedIntValue;
            NSString *key = members[peer];
            BOOL (^goes)(void) = ^BOOL {
                return [self ownSend:targets goesToMemberKey:key groupNumber:groupNumber msgIdHex:msgIdHex];
            };

            if (! targets.begun[peer]) {
                if (! [self sendOwnBeginOfContext:context
                                        signature:signature
                                         toPeerId:peerId
                                       peerKeyHex:key
                                         msgIdHex:msgIdHex
                                             goes:goes]) {
                    continue;
                }
                targets.begun[peer] = key;
                if (! packet) {
                    took++;
                }
            }
            if (packet && [self sendPacedPacket:packet
                                    groupNumber:groupNumber
                                      chatIdHex:chatIdHex
                                       toPeerId:peerId
                                     peerKeyHex:key
                                       msgIdHex:msgIdHex
                                            goes:goes]) {
                took++;
            }
        }

        if (took > 0) {
            return OCTNgcAloneSendWent;
        }
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            continue;
        }
        const uint64_t now = self.nowMsBlock();
        if (now >= since && now - since >= kOCTNgcNoMemberGraceMs) {
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): its BEGIN went to none for want of the way of its caption:
            // the send ends as one that failed, as to the group, not as one with no member.
            BOOL noWay = NO;
            @synchronized (context) {
                noWay = context.captionWayRefused && ! context.captionWayTaken;
            }
            if (noWay) {
                [self fillError:error code:OCTNgcGroupFileTransferErrorSendFailed reason:@"No way of its caption"];
                return OCTNgcAloneSendNoMember;
            }
            [self fillError:error code:OCTNgcGroupFileTransferErrorNoMember reason:@"No member to send to"];
            return OCTNgcAloneSendNoMember;
        }
        self.sleepMsBlock(kOCTNgcNoMemberLookMs);
    }
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the BEGIN of the file of ours of `context` to
 * the member `peerId` of `peerKeyHex` alone, its 02 52 `signature` right after it, and what goes with them
 * (privateOfferSentBlock), as the whole file goes to a member that asks for it, each packet while `goes` says YES as
 * the pace lets it go: YES once the BEGIN went. On the upload queue.
 */
- (BOOL)sendOwnBeginOfContext:(OCTNgcSentChunkedFile *)context
                    signature:(nullable NSData *)signature
                     toPeerId:(uint32_t)peerId
                   peerKeyHex:(NSString *)peerKeyHex
                     msgIdHex:(NSString *)msgIdHex
                         goes:(BOOL (^)(void))goes
{
    // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, One way a file): with the switch on, the BEGIN goes as the way of its
    // caption says, taken right before the first BEGIN of the file goes, and its 02 52 is made of it; with no way
    // neither goes to the member, and the next BEGIN takes the way again.
    if (self.captionFieldsSendOn) {
        if (! [self takeCaptionWayOfContext:context msgIdHex:msgIdHex alone:YES]) {
            return NO;
        }
        signature = [self signatureOfSentContext:context msgIdHex:msgIdHex];
    }
    if (! [self sendPacedPacket:context.beginPacket
                    groupNumber:context.groupNumber
                      chatIdHex:context.chatIdHex
                       toPeerId:peerId
                     peerKeyHex:peerKeyHex
                       msgIdHex:msgIdHex
                           goes:goes]) {
        return NO;
    }

    if (signature) {
        [self sendPacedPacket:signature
                  groupNumber:context.groupNumber
                    chatIdHex:context.chatIdHex
                     toPeerId:peerId
                   peerKeyHex:peerKeyHex
                     msgIdHex:msgIdHex
                         goes:goes];
    }

    void (^privateOfferSent)(uint32_t, uint32_t, NSString *) = self.privateOfferSentBlock;
    if (privateOfferSent) {
        privateOfferSent(context.groupNumber, peerId, msgIdHex);
    }
    OCTLogInfo(@"NGC group file %@: its BEGIN to peer %u alone", OCTNgcShortMsgId(msgIdHex), peerId);
    return YES;
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the chunk a send of the file of ours `msgIdHex` goes on from: the
 * one its send before in this run reached, when that send ended for want of a member (waitsForMember) with the same
 * file to the same group, and 0 for any other send of a file this run sent. A send of a file this run has not sent (a
 * restart forgot the run before, and what members asked for since keeps it again for them alone) goes on after the
 * place an earlier run kept, `keptChunk` (keptOwnSendPlaceBlock), when it names a chunk of the file; from its start
 * for none. It went from its start after every restart.
 */
- (NSUInteger)chunkToGoOnFromForMsgIdHex:(NSString *)msgIdHex
                                filePath:(NSString *)filePath
                             groupNumber:(uint32_t)groupNumber
                                fileSize:(uint64_t)fileSize
                                 version:(uint8_t)version
                               keptChunk:(NSInteger)keptChunk
{
    OCTNgcSentChunkedFile *before = nil;
    @synchronized (self.sentChunkedFiles) {
        before = self.sentChunkedFiles[msgIdHex.lowercaseString];
    }

    if (before) {
        @synchronized (before) {
            if (before.ownSend) {
                const BOOL same = before.groupNumber == groupNumber && before.fileSize == fileSize &&
                                  before.version == version && [before.filePath isEqualToString:filePath];
                return (before.waitsForMember && same) ? before.chunksHandedOver : 0;
            }
        }
    }

    const NSUInteger totalChunks = [OCTNgcGroupFileTransfer chunksOfFileSize:fileSize];
    if (keptChunk < 0 || (NSUInteger)keptChunk >= totalChunks) {
        return 0;
    }

    OCTLogInfo(@"NGC group file %@: the place an earlier run kept, chunk %ld of %lu", OCTNgcShortMsgId(msgIdHex),
               (long)keptChunk, (unsigned long)totalChunks);
    return (NSUInteger)keptChunk + 1;
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): `context`, the send of a file of ours that begins, took the place of
 * `keptAgain`, the file the transfer kept again for the requests of members alone (keepRestoredFileAtPath:...). What
 * they asked for of it and is still to go goes with the send: the chunks before `firstChunk` by the resend of the send,
 * the others with the send itself; the resend of `keptAgain` ends with the chunk it is sending. That resend went on
 * beside the send, which does not trim what a file kept again has to send, so each chunk of it still to go after the
 * place went twice. Another file under the same id (by its path, size, version or group) and a send of ours keep their
 * own. On the upload queue. KHANDAQ (MED-16): each chunk goes to the member that asked for it alone, the members in the
 * turns they had; a member whose requests came to the send already gets them with its own, and what a member of
 * another key at that peer id asked for of the file kept again does not go.
 */
- (void)takeResendsOfFileKeptAgain:(OCTNgcSentChunkedFile *)keptAgain
                       intoContext:(OCTNgcSentChunkedFile *)context
                        firstChunk:(NSUInteger)firstChunk
{
    if (! keptAgain || keptAgain == context) {
        return;
    }

    // Each member's, in its turn: its peer id, its key and its chunks. KHANDAQ (GRP-28, rule 7, 29.12.2026): and what
    // rule 7 says of what goes to it (NSNull for none), which it goes by with the send.
    NSMutableArray<NSArray *> *asked = [NSMutableArray new];
    @synchronized (keptAgain) {
        const BOOL same = keptAgain.groupNumber == context.groupNumber && keptAgain.fileSize == context.fileSize &&
                          keptAgain.version == context.version && [keptAgain.filePath isEqualToString:context.filePath];
        if (keptAgain.ownSend || ! same || keptAgain.memberResends.count == 0) {
            return;
        }
        for (NSNumber *peer in keptAgain.memberResendTurns) {
            OCTNgcMemberResend *member = keptAgain.memberResends[peer];
            NSMutableIndexSet *chunks = [member.pending mutableCopy];
            [chunks removeIndexesInRange:NSMakeRange(firstChunk, NSUIntegerMax - firstChunk)];
            if (member && chunks.count > 0) {
                [asked addObject:@[peer, member.peerKeyHex ?: @"", chunks, member.rule ?: (id)[NSNull null]]];
            }
        }
        OCTNgcDropMemberResends(keptAgain);
    }

    // As a request adds to what the send has to send again: one may have come to it since it took the place.
    NSUInteger taken = 0;
    BOOL startResend = NO;
    @synchronized (context) {
        for (NSArray *member in asked) {
            NSNumber *peer = member[0];
            OCTNgcMemberResend *now = context.memberResends[peer];
            if (now && ! OCTNgcSameMemberKey(now.peerKeyHex, member[1])) {
                continue;
            }
            NSIndexSet *chunks = member[2];
            id<OCTNgcOwnSendRule> rule = member[3] == [NSNull null] ? nil : member[3];
            taken += chunks.count;
            if (OCTNgcAddMemberResend(context, peer.unsignedIntValue, member[1], chunks, rule)) {
                startResend = YES;
            }
        }
    }

    if (taken == 0) {
        return;
    }

    NSString *msgIdHex = [[OCTTox binToHexString:context.msgId.bytes length:context.msgId.length] lowercaseString];
    OCTLogInfo(@"NGC group file %@: %lu chunks members asked for before chunk %lu go with its send",
               OCTNgcShortMsgId(msgIdHex), (unsigned long)taken, (unsigned long)firstChunk);

    if (startResend) {
        dispatch_async(self.resendQueue, ^{
            [self resendPendingChunksOfContext:context];
        });
    }
}

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): where the send of the file of ours `msgIdHex` stands, given to the
 * app for a restart (keepOwnSendPlaceBlock) once every kOCTNgcOwnSendPlaceChunks chunks, `lastChunk` the last that
 * went. Never for a file cancelled: given under the lock of the cancels, which cancelSendForMsgIdHex: takes too, so
 * none is given once that returned. On the upload queue.
 */
- (void)keepOwnSendPlaceOfMsgIdHex:(NSString *)msgIdHex
                       groupNumber:(uint32_t)groupNumber
                         lastChunk:(NSUInteger)lastChunk
{
    void (^keep)(uint32_t, NSString *, NSUInteger) = self.keepOwnSendPlaceBlock;

    if (! keep || (lastChunk + 1) % kOCTNgcOwnSendPlaceChunks != 0) {
        return;
    }

    NSString *key = msgIdHex.lowercaseString;
    @synchronized (self.cancelledMsgIdHexes) {
        if (! [self.cancelledMsgIdHexes containsObject:key]) {
            keep(groupNumber, key, lastChunk);
        }
    }
}

/// KHANDAQ (GRP-28): as sendPacedPacket:groupNumber:chatIdHex:msgIdHex:goes:error:, whatever goes with it.
- (BOOL)sendPacedPacket:(NSData *)packet
            groupNumber:(uint32_t)groupNumber
              chatIdHex:(nullable NSString *)chatIdHex
               msgIdHex:(NSString *)msgIdHex
                  error:(NSError **)error
{
    return [self sendPacedPacket:packet groupNumber:groupNumber chatIdHex:chatIdHex msgIdHex:msgIdHex goes:nil
                           error:error];
}

/**
 * KHANDAQ (0.2.57): a packet of the group file `msgIdHex` to its group, once the pace lets it go (OCTNgcUploadPace),
 * and the pace of the relays too while a member of the group is over a relay (anyMemberRelayedBlock).
 * NO, with the error "cancelled", once that file is cancelled, while it waits too. KHANDAQ (MED-16, docs/LARGE-FILES.md
 * section 5): and only while its number still names `chatIdHex`, the group of the file, as the pace lets it go: NO
 * otherwise, with OCTNgcGroupFileTransferErrorNoMember, or "cancelled" for a file cancelled meanwhile. KHANDAQ (GRP-28,
 * DESIGN-ngc-signed-history-sync.md section 12 rule 7): and only while `goes`, asked then, says YES: NO otherwise,
 * with no error.
 */
- (BOOL)sendPacedPacket:(NSData *)packet
            groupNumber:(uint32_t)groupNumber
              chatIdHex:(nullable NSString *)chatIdHex
               msgIdHex:(NSString *)msgIdHex
                   goes:(nullable BOOL (^)(void))goes
                  error:(NSError **)error
{
    BOOL (^anyMemberRelayedBlock)(uint32_t) = self.anyMemberRelayedBlock;
    const BOOL relayed = anyMemberRelayedBlock ? anyMemberRelayedBlock(groupNumber) : NO;
    [self logRelayedPacket:packet relayed:relayed groupNumber:groupNumber toPeerId:nil msgIdHex:msgIdHex];

    if (! [self awaitPaceForMsgIdHex:msgIdHex relayed:relayed]) {
        [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
        return NO;
    }

    if (! [self groupNumber:groupNumber namesChatIdHex:chatIdHex peerId:0 peerKeyHex:nil alone:NO]) {
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorCancelled reason:@"Transfer cancelled"];
        }
        else {
            [self fillError:error
                       code:OCTNgcGroupFileTransferErrorNoMember
                     reason:@"The group of the file is not at its number"];
        }
        return NO;
    }

    if (goes && ! goes()) {
        return NO;
    }

    if (! [self sendPacket:packet groupNumber:groupNumber error:error]) {
        return NO;
    }

    NSUInteger (^memberCountBlock)(uint32_t) = self.memberCountBlock;
    const NSUInteger members = memberCountBlock ? memberCountBlock(groupNumber) : 1;
    [self spendPacedPacket:packet members:members relayed:relayed];

    return YES;
}

/// KHANDAQ (GRP-28): as sendPacedPacket:groupNumber:chatIdHex:toPeerId:peerKeyHex:msgIdHex:goes:, whatever goes with
/// it.
- (BOOL)sendPacedPacket:(NSData *)packet
            groupNumber:(uint32_t)groupNumber
              chatIdHex:(nullable NSString *)chatIdHex
               toPeerId:(uint32_t)peerId
             peerKeyHex:(nullable NSString *)peerKeyHex
               msgIdHex:(NSString *)msgIdHex
{
    return [self sendPacedPacket:packet groupNumber:groupNumber chatIdHex:chatIdHex toPeerId:peerId
                      peerKeyHex:peerKeyHex msgIdHex:msgIdHex goes:nil];
}

/**
 * KHANDAQ (0.2.57): as sendPacedPacket:groupNumber:chatIdHex:msgIdHex:error:, to the member `peerId` alone
 * (sendPrivatePacketBlock), which the pace counts as one member. It waits for the pace of the relays only when that
 * member is over a relay (memberRelayedBlock), whatever the other members are. NO once the file is cancelled, or when
 * the packet did not go. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): NO too unless, as the pace lets it go, the
 * number still names `chatIdHex`, the group of the file, and `peerId` still the member of `peerKeyHex` it went to.
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): and unless `goes`, asked then, says YES.
 */
- (BOOL)sendPacedPacket:(NSData *)packet
            groupNumber:(uint32_t)groupNumber
              chatIdHex:(nullable NSString *)chatIdHex
               toPeerId:(uint32_t)peerId
             peerKeyHex:(nullable NSString *)peerKeyHex
               msgIdHex:(NSString *)msgIdHex
                    goes:(nullable BOOL (^)(void))goes
{
    OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivatePacketBlock = self.sendPrivatePacketBlock;

    if (! sendPrivatePacketBlock) {
        return NO;
    }

    BOOL (^memberRelayedBlock)(uint32_t, uint32_t) = self.memberRelayedBlock;
    const BOOL relayed = memberRelayedBlock ? memberRelayedBlock(groupNumber, peerId) : NO;
    [self logRelayedPacket:packet relayed:relayed groupNumber:groupNumber toPeerId:@(peerId) msgIdHex:msgIdHex];

    if (! [self awaitPaceForMsgIdHex:msgIdHex relayed:relayed]) {
        return NO;
    }

    if (! [self groupNumber:groupNumber namesChatIdHex:chatIdHex peerId:peerId peerKeyHex:peerKeyHex alone:YES]) {
        OCTLogInfo(@"NGC group file %@: group %u or its peer %u is not the one it went to: it stops",
                   OCTNgcShortMsgId(msgIdHex), groupNumber, peerId);
        return NO;
    }

    if (goes && ! goes()) {
        OCTLogInfo(@"NGC group file %@: it no longer goes to peer %u", OCTNgcShortMsgId(msgIdHex), peerId);
        return NO;
    }

    NSError *error = nil;
    if (! sendPrivatePacketBlock(groupNumber, peerId, packet, &error)) {
        OCTLogWarn(@"NGC group file: a packet of %@ did not go to peer %u: %@", OCTNgcShortMsgId(msgIdHex), peerId, error);
        return NO;
    }

    [self spendPacedPacket:packet members:1 relayed:relayed];

    return YES;
}

/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether the number `groupNumber` still names the group `chatIdHex`,
/// as toxcore has it now (groupChatIdHexBlock), and, for a packet to one member `alone`, whether its peer `peerId`
/// still names the member of `peerKeyHex`: both read in one step. Never for a group or a member not known; always
/// without the block.
- (BOOL)groupNumber:(uint32_t)groupNumber
     namesChatIdHex:(nullable NSString *)chatIdHex
             peerId:(uint32_t)peerId
         peerKeyHex:(nullable NSString *)peerKeyHex
              alone:(BOOL)alone
{
    NSString *(^chatIdAt)(uint32_t, uint32_t, NSString **) = self.groupChatIdHexBlock;
    if (! chatIdAt) {
        return YES;
    }

    BOOL same = NO;
    // Once for each packet: what the block hands back goes with it.
    @autoreleasepool {
        __autoreleasing NSString *keyNow = nil;
        NSString *chatIdNow = chatIdAt(groupNumber, peerId, alone ? &keyNow : NULL);
        same = OCTNgcSameHex(chatIdNow, chatIdHex) && (! alone || OCTNgcSameHex(keyNow, peerKeyHex));
    }
    return same;
}

/// KHANDAQ (0.2.57): the packet went to `members` members, over a relay to at least one of them when `relayed`.
- (void)spendPacedPacket:(NSData *)packet members:(NSUInteger)members relayed:(BOOL)relayed
{
    [self.uploadPace spend:[OCTNgcUploadPace costOfPacketBytes:packet.length members:members]];

    if (relayed) {
        [self.relayPace spend:packet.length];
    }
}

/// KHANDAQ (0.2.57): a line for the first packet of a file (its BEGIN, or the file in one packet) that waits for the
/// pace of the relays, so a log tells which pace a file went at.
- (void)logRelayedPacket:(NSData *)packet
                 relayed:(BOOL)relayed
             groupNumber:(uint32_t)groupNumber
                toPeerId:(nullable NSNumber *)peerId
                msgIdHex:(NSString *)msgIdHex
{
    const uint8_t type = packet.length > 7 ? ((const uint8_t *)packet.bytes)[7] : 0;

    if (! relayed || (type != kOCTNgcPktFileBegin && type != kOCTNgcPktFileSingle)) {
        return;
    }

    if (peerId) {
        OCTLogInfo(@"NGC group file %@ goes to peer %@ of group %u at the pace of the relays: it is over a relay",
                   OCTNgcShortMsgId(msgIdHex), peerId, groupNumber);
    }
    else {
        OCTLogInfo(@"NGC group file %@ goes to group %u at the pace of the relays: a member is over a relay",
                   OCTNgcShortMsgId(msgIdHex), groupNumber);
    }
}

/// Waits until the pace lets a packet go, and the pace of the relays too when `relayed`. NO once the file is cancelled.
- (BOOL)awaitPaceForMsgIdHex:(NSString *)msgIdHex relayed:(BOOL)relayed
{
    while (YES) {
        if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
            return NO;
        }

        uint64_t waitMs = 0;
        @synchronized (self.uploadPace) {
            @synchronized (self.relayPace) {
                const uint64_t now = self.nowMsBlock();
                const BOOL ready = [self.uploadPace readyAtMs:now];
                const BOOL relayReady = ! relayed || [self.relayPace readyAtMs:now];

                if (ready && relayReady) {
                    return YES;
                }

                waitMs = MAX(ready ? 0 : [self.uploadPace msUntilReadyAtMs:now],
                             relayReady ? 0 : [self.relayPace msUntilReadyAtMs:now]);
            }
        }

        self.sleepMsBlock(MAX((uint64_t)1, MIN(waitMs, kOCTNgcUploadLongestSleepMs)));
    }
}

- (BOOL)sendPacket:(NSData *)packet groupNumber:(uint32_t)groupNumber error:(NSError **)error
{
    if (! self.sendPacketBlock(groupNumber, packet, error)) {
        if (error && ! *error) {
            [self fillError:error code:OCTNgcGroupFileTransferErrorSendFailed reason:@"Custom packet send failed"];
        }
        return NO;
    }

    return YES;
}

#pragma mark - Receive

- (void)handleIncomingSingleWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                           peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                       data:(NSData *)data
                                  directory:(NSString *)directory
                                 namesInUse:(NSSet<NSString *> *)namesInUse
                                  offeredAt:(NSTimeInterval)offeredAt
                               offeredRowId:(nullable NSString *)offeredRowId
{
    if (data.length <= kOCTNgcSingleFileHeader || data.length > kOCTNgcMaxPacketSize) {
        return;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *msgIdHex = [OCTTox binToHexString:msgId.bytes length:msgId.length];
    NSString *fileName = [self utf8FilenameFromData:data offset:44 length:255];
    uint64_t fileSize = data.length - kOCTNgcSingleFileHeader;

    if (fileSize < 1 || fileSize > kOCTNgcMaxFileTransferBytes) {
        return;
    }

    if (directory.length == 0) {
        return;
    }

    // KHANDAQ (0.2.57): never a hidden name, never the name of a file a message of the group still names, nor of one
    // still coming.
    NSString *localName = [OCTFileTools createNewGroupFilePathInDirectory:directory
                                                                 fileName:fileName
                                                               namesInUse:[self namesTakenWithNamesInUse:namesInUse]];
    NSData *payload = [data subdataWithRange:NSMakeRange(kOCTNgcSingleFileHeader, fileSize)];
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when it says it was sent, in seconds; 0 for none.
    const NSTimeInterval sentAt = [OCTLargeFileRules createdSentMsOfPacket:data] / 1000.0;

    if (! [payload writeToFile:localName atomically:YES]) {
        OCTLogWarn(@"NGC group file: cannot write incoming single file %@", localName);
        [self dropOfferedRowId:offeredRowId
                   groupNumber:groupNumber
              peerPublicKeyHex:peerPublicKeyHex
                      msgIdHex:msgIdHex];
        return;
    }
    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): in the open second space it is kept sealed.
    if ([OCTSpaceFiles isInSpace:localName] && ! [OCTSpaceFiles sealInPlace:localName]) {
        [[NSFileManager defaultManager] removeItemAtPath:localName error:nil];
        [self dropOfferedRowId:offeredRowId
                   groupNumber:groupNumber
              peerPublicKeyHex:peerPublicKeyHex
                      msgIdHex:msgIdHex];
        return;
    }

    // KHANDAQ (X-5): one a tap asked for came whole in one packet: the assembly the tap opened for it ends without a
    // word (no "did not send it again", nothing dropped).
    [self closeAssemblyTakenWholeWithKey:[self assemblyKeyForGroupNumber:groupNumber msgId:msgId]];

    // KHANDAQ (audit F-5): a single-packet file carries an attacker-choosable msgId just like a chunked
    // one, so hand the delivering peer's key up with it — the row it lands on is matched on that key.
    // KHANDAQ (MED-06, 16.12.2026; design/DESIGN.md "Files, voice and calls on the phone"): told by the name it came
    // with, as a file of chunks is (displayFilename), never by the one it is kept under: that name says whether it is
    // a voice note. A voice note whose name a message of the group gave already in other letters was kept and told as
    // "Voice_1A2B3C4D.FILE 2.M4A", a file in its bubble, the row of the list and its notification.
    NSString *toldName = fileName.length > 0 ? fileName : [localName lastPathComponent];
    [self reportIncomingFileWithGroupNumber:groupNumber
                                     peerId:peerId
                           peerPublicKeyHex:peerPublicKeyHex
                                   fileName:toldName
                                   filePath:localName
                                   fileSize:fileSize
                                   msgIdHex:msgIdHex
                                  offeredAt:offeredAt
                                     sentAt:sentAt
                                      rowId:offeredRowId];
}

/**
 * KHANDAQ (GRP-16, docs/PARITY.md): the row written as the offer of a file came (incomingOfferedRowBlock) ends as a
 * file that came to nothing ends: the queue took nothing of its offer in, or its file is dropped. Told as a file
 * dropped is, with the id of that row. Nothing for no row. On the queue that takes files in.
 */
- (void)dropOfferedRowId:(nullable NSString *)rowId
             groupNumber:(uint32_t)groupNumber
        peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                msgIdHex:(NSString *)msgIdHex
{
    if (rowId.length == 0) {
        return;
    }
    void (^ofRow)(uint32_t, NSString *, NSString *, NSString *) = self.incomingDroppedOfRowBlock;
    OCTNgcGroupFileTransferIncomingDroppedBlock dropped = self.incomingDroppedBlock;

    OCTLogInfo(@"NGC group file %@: the row of its offer ends", OCTNgcShortMsgId(msgIdHex));
    dispatch_async(dispatch_get_main_queue(), ^{
        if (ofRow) {
            ofRow(groupNumber, peerPublicKeyHex, msgIdHex, rowId);
        }
        else if (dropped) {
            dropped(groupNumber, peerPublicKeyHex, msgIdHex);
        }
    });
}

// KHANDAQ (0.2.56): the complete block writes the file's row in the Realm, which lives on the main thread.
// It was called right here on sendQueue and threw, so it goes to the main queue, as the begin and progress
// blocks already do. That queue is FIFO, so the row still sees its BEGIN and its progress before this.
- (void)reportIncomingFileWithGroupNumber:(uint32_t)groupNumber
                                   peerId:(uint32_t)peerId
                         peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                 fileName:(NSString *)fileName
                                 filePath:(NSString *)filePath
                                 fileSize:(uint64_t)fileSize
                                 msgIdHex:(NSString *)msgIdHex
                                offeredAt:(NSTimeInterval)offeredAt
                                   sentAt:(NSTimeInterval)sentAt
                                    rowId:(nullable NSString *)rowId
{
    OCTNgcGroupFileTransferIncomingFileBlock completeBlock = self.incomingCompleteBlock;
    // KHANDAQ (GRP-16): a file whose row was written as its offer came comes into that row.
    OCTNgcGroupFileTransferIncomingRowBlock ofRow = rowId.length > 0 ? self.incomingCompleteOfRowBlock : nil;

    dispatch_async(dispatch_get_main_queue(), ^{
        if (ofRow) {
            ofRow(groupNumber, peerId, peerPublicKeyHex, fileName, filePath, fileSize, msgIdHex, offeredAt, sentAt,
                  rowId);
            return;
        }
        completeBlock(groupNumber, peerId, peerPublicKeyHex, fileName, filePath, fileSize, msgIdHex, offeredAt, sentAt);
    });
}

- (void)handleIncomingBeginWithGroupNumber:(uint32_t)groupNumber
                                    peerId:(uint32_t)peerId
                          peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                      data:(NSData *)data
                                 directory:(NSString *)directory
                                namesInUse:(NSSet<NSString *> *)namesInUse
                                 offeredAt:(NSTimeInterval)offeredAt
                                   sourced:(nullable OCTNgcSourcedFile *)sourced
                              offeredRowId:(nullable NSString *)offeredRowId
{
    if (data.length < kOCTNgcFileBeginHeader) {
        return;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *msgIdHex = [OCTTox binToHexString:msgId.bytes length:msgId.length];
    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the BEGIN of the source asked of a row of
    // the history that keeps its author's signature, whose file comes bound to another member or to none: its bytes
    // come from that source from now on (takeSourceBegin:...).
    OCTNgcIncomingAssembly *sourcedComing = nil;
    BOOL fromNewSource = NO;
    if (sourced) {
        @synchronized (self.assemblies) {
            sourcedComing = self.assemblies[assemblyKey];
        }
        NSString *comingRowKeyHex = nil;
        if (sourcedComing) {
            @synchronized (sourcedComing) {
                comingRowKeyHex = sourcedComing.sourced ? sourcedComing.rowPublicKeyHex : nil;
            }
        }
        if (comingRowKeyHex && [comingRowKeyHex caseInsensitiveCompare:sourced.authorKeyHex] != NSOrderedSame) {
            OCTLogInfo(@"NGC group file %@: BEGIN from peer %u of another author's row with the id of the file that "
                       "comes: dropped", OCTNgcShortMsgId(msgIdHex), peerId);
            return;
        }
        // Another member's BEGIN opens nothing: it was asked for a file that comes (rule 7).
        if (! sourcedComing && [peerPublicKeyHex caseInsensitiveCompare:sourced.authorKeyHex] != NSOrderedSame) {
            OCTLogInfo(@"NGC group file %@: BEGIN from peer %u, a member that holds it, for a file that comes no more: "
                       "dropped", OCTNgcShortMsgId(msgIdHex), peerId);
            return;
        }
        fromNewSource = comingRowKeyHex != nil && ! [self isChunkFromOriginPeerId:peerId
                                                                  peerPublicKeyHex:peerPublicKeyHex
                                                                          assembly:sourcedComing];
    }

    // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a BEGIN of v1 says of its photo or video before the
    // bytes, for its entry; a tail that does not hold, and the bytes after a BEGIN of v2, say nothing.
    [OCTBeginTail keepTheirs:[OCTBeginTail tailOfBegin:data] fileId:msgIdHex];

    if (fromNewSource) {
        [self takeSourceBegin:data ofAssembly:sourcedComing peerId:peerId peerPublicKeyHex:peerPublicKeyHex
                     msgIdHex:msgIdHex];
        return;
    }

    // KHANDAQ (0.2.57): a BEGIN of a file that comes now, or came lately, is its sender's again (Android sends one with
    // each resend it serves): the assembly stays as it is, and a file complete here is not taken a second time.
    NSString *repeated = nil;
    OCTNgcIncomingAssembly *comingAgain = nil;
    @synchronized (self.assemblies) {
        OCTNgcIncomingAssembly *coming = self.assemblies[assemblyKey];

        if (coming) {
            repeated = [NSString stringWithFormat:@"while it comes (%d of %d chunks)", coming.receivedCount, coming.totalChunks];
            comingAgain = coming;
            // KHANDAQ (task 14, part 2): a file of v2 a tap fetched takes its hash from the BEGIN its sender leads it
            // with.
            if (coming.version == kOCTLargeFileVersionV2 && coming.fileSha256.length == 0) {
                OCTLargeFileBeginV2 *begin = [OCTLargeFileRules parseBeginV2:data];
                if (begin && begin.sizeBytes == coming.totalSize) {
                    coming.fileSha256 = begin.fileSha256;
                }
            }
        }
        else if ([self isAssemblyKeyCompletedLately:assemblyKey atMs:self.nowMsBlock()]) {
            repeated = @"complete here already";
        }
    }

    if (repeated) {
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender's BEGIN again is no silence (Android's
        // NgcFileNackBudget.heard). A row of the history asks its sources as before.
        if (comingAgain && ! [self isSourcedAssembly:comingAgain]
            && [self isChunkFromOriginPeerId:peerId peerPublicKeyHex:peerPublicKeyHex assembly:comingAgain]) {
            [self heardSenderOfAssembly:comingAgain];
        }
        OCTLogInfo(@"NGC group file: BEGIN of %@ again from peer %u, %@: ignored", OCTNgcShortMsgId(msgIdHex), peerId, repeated);
        return;
    }

    NSString *fileName = [self utf8FilenameFromData:data offset:44 length:255];
    uint64_t totalSize = [self readU64BEFromData:data offset:299];
    uint32_t chunkPayload = [self readU32BEFromData:data offset:307];
    uint32_t totalChunks = [self readU32BEFromData:data offset:311];
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when a BEGIN of v1 says the file was sent; 0 for none.
    const NSTimeInterval sentAt = [OCTLargeFileRules createdSentMsOfPacket:data] / 1000.0;

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a BEGIN of v2, of a file over 200 MiB up to the cap,
    // whose chunks match its size (OCTLargeFileRules), with the hash of the whole file.
    const uint8_t version = ((const uint8_t *)data.bytes)[6];
    if (version == kOCTLargeFileVersionV2) {
        OCTLargeFileBeginV2 *begin = [OCTLargeFileRules parseBeginV2:data];
        if (! begin || begin.sizeBytes <= kOCTLargeFileV1GroupCapBytes) {
            [self dropOfferedRowId:offeredRowId
                       groupNumber:groupNumber
                  peerPublicKeyHex:peerPublicKeyHex
                          msgIdHex:msgIdHex];
            return;
        }
        [self openAssemblyWithGroupNumber:groupNumber
                                   peerId:peerId
                         peerPublicKeyHex:peerPublicKeyHex
                                    msgId:msgId
                                 msgIdHex:msgIdHex
                              assemblyKey:assemblyKey
                                 fileName:fileName
                                totalSize:begin.sizeBytes
                             chunkPayload:kOCTLargeFileChunkPayload
                              totalChunks:begin.chunks
                                  version:kOCTLargeFileVersionV2
                               fileSha256:begin.fileSha256
                                directory:directory
                               namesInUse:namesInUse
                                offeredAt:offeredAt
                                   sentAt:sentAt
                                  sourced:nil
                             offeredRowId:offeredRowId];
        return;
    }

    if (! OCTNgcBeginOfV1Holds(totalSize, chunkPayload, totalChunks)) {
        [self dropOfferedRowId:offeredRowId
                   groupNumber:groupNumber
              peerPublicKeyHex:peerPublicKeyHex
                      msgIdHex:msgIdHex];
        return;
    }

    // KHANDAQ (GRP-28, rule 6): its author's BEGIN of a row of the history that keeps the signature: its bytes are the
    // author's, and the whole is taken only with the signed hash.
    [self openAssemblyWithGroupNumber:groupNumber
                               peerId:peerId
                     peerPublicKeyHex:peerPublicKeyHex
                                msgId:msgId
                             msgIdHex:msgIdHex
                          assemblyKey:assemblyKey
                             fileName:fileName
                            totalSize:totalSize
                         chunkPayload:chunkPayload
                          totalChunks:totalChunks
                              version:kOCTLargeFileVersionV1
                           fileSha256:nil
                            directory:directory
                           namesInUse:namesInUse
                            offeredAt:offeredAt
                               sentAt:sentAt
                              sourced:sourced
                         offeredRowId:offeredRowId];
}

/**
 * KHANDAQ (inbox #106, task 14): the assembly of a file whose BEGIN came, or that a tap fetches: its hidden file sized to
 * the file, its chunks kept from now on (those that came before it too), the requests for what is missing, and the begin
 * block. nil when it cannot be made. KHANDAQ (GRP-28, rule 6): the file of a row of the history that keeps its author's
 * signature when `sourced` says so, opened by its author's BEGIN or by a fetch. On sendQueue.
 */
- (nullable OCTNgcIncomingAssembly *)openAssemblyWithGroupNumber:(uint32_t)groupNumber
                                                          peerId:(uint32_t)peerId
                                                peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                                           msgId:(NSData *)msgId
                                                        msgIdHex:(NSString *)msgIdHex
                                                     assemblyKey:(NSString *)assemblyKey
                                                        fileName:(NSString *)fileName
                                                       totalSize:(uint64_t)totalSize
                                                    chunkPayload:(uint32_t)chunkPayload
                                                     totalChunks:(uint32_t)totalChunks
                                                         version:(uint8_t)version
                                                      fileSha256:(NSData *)fileSha256
                                                       directory:(NSString *)directory
                                                      namesInUse:(NSSet<NSString *> *)namesInUse
                                                       offeredAt:(NSTimeInterval)offeredAt
                                                          sentAt:(NSTimeInterval)sentAt
                                                         sourced:(nullable OCTNgcSourcedFile *)sourced
                                                    offeredRowId:(nullable NSString *)offeredRowId
{
    // KHANDAQ (GRP-16): an offer whose row was written as it came, of which nothing is taken in, ends that row.
    void (^dropRow)(void) = ^{
        [self dropOfferedRowId:offeredRowId
                   groupNumber:groupNumber
              peerPublicKeyHex:peerPublicKeyHex
                      msgIdHex:msgIdHex];
    };

    if (directory.length == 0) {
        dropRow();
        return nil;
    }

    // KHANDAQ (audit A38): bound the number of concurrent assemblies BEFORE allocating anything for this
    // one. Last check before the file is created, so neither a malformed BEGIN nor one we cannot store
    // anyway can cause eviction churn.
    if (! [self makeRoomForNewIncomingAssembly]) {
        dropRow();
        return nil;
    }

    // KHANDAQ (0.2.57): never a hidden name, never the name of a file a message of the group still names, nor of one
    // still coming.
    NSString *outPath = [OCTFileTools createNewGroupFilePathInDirectory:directory
                                                               fileName:fileName
                                                             namesInUse:[self namesTakenWithNamesInUse:namesInUse]];
    // KHANDAQ (0.2.57): the chunks go to a hidden file next to it, which takes the name once the last one is in. The
    // file was made under its name, as long as the whole file: zeros where nothing had come yet, under the real name
    // while it came (seen: 3 MiB of zeros as g-a.bin), and a start of the app took one that stopped for complete.
    NSString *partialPath = [[self class] partialPathForGroupFilePath:outPath msgIdHex:msgIdHex];

    if (! [[NSFileManager defaultManager] createFileAtPath:partialPath contents:nil attributes:nil]) {
        dropRow();
        return nil;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): the part stays out of the iCloud backup; the file it becomes
    // goes into it (moveCompleteAssemblyToItsName:).
    if (! [OCTFileTools setExcludedFromBackup:YES atPath:partialPath]) {
        OCTLogWarn(@"NGC group file: cannot keep %@ out of the backup", partialPath);
    }

    NSFileHandle *handle = [NSFileHandle fileHandleForWritingAtPath:partialPath];

    if (! handle) {
        // KHANDAQ (audit A38): the empty file already exists — don't leave it behind in the group's
        // incoming directory when the assembly never starts.
        [[NSFileManager defaultManager] removeItemAtPath:partialPath error:nil];
        dropRow();
        return nil;
    }

    if (totalSize > 0) {
        [handle truncateFileAtOffset:totalSize];
    }

    [handle closeFile];

    OCTNgcIncomingAssembly *assembly = [OCTNgcIncomingAssembly new];
    assembly.displayFilename = fileName;
    assembly.filename = [outPath lastPathComponent];
    assembly.outPath = outPath;
    assembly.partialPath = partialPath;
    assembly.totalSize = totalSize;
    assembly.totalChunks = (int)totalChunks;
    assembly.chunkPayload = (int)chunkPayload;
    assembly.version = version;
    assembly.fileSha256 = fileSha256 ?: [NSData data];
    assembly.msgId = [msgId mutableCopy];
    assembly.groupNumber = groupNumber;
    // KHANDAQ (audit F-5): bind the assembly to the peer that opened it.
    assembly.originPeerId = peerId;
    assembly.originPublicKeyHex = peerPublicKeyHex;
    assembly.rowPublicKeyHex = peerPublicKeyHex ?: @"";
    // KHANDAQ (GRP-28, rule 6): its bytes are those of the peer that opened it: its author's BEGIN, or a fetch, which
    // asks its source.
    if (sourced && version == kOCTLargeFileVersionV1) {
        [self markAssembly:assembly sourced:sourced];
        if (peerId != UINT32_MAX) {
            [self.sources bytesComeInGroupNumber:groupNumber fileIdHex:msgIdHex authorKeyHex:sourced.authorKeyHex
                                      fromKeyHex:peerPublicKeyHex bytesHere:NO];
        }
        else {
            // A fetch: bound to the source asked once its BEGIN comes (takeSourceBegin:...), to nobody before.
            assembly.originPublicKeyHex = @"";
        }
    }
    assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];   // KHANDAQ (audit A38)
    assembly.sentAt = sentAt;   // KHANDAQ (GRP-24)
    assembly.offeredRowId = offeredRowId;   // KHANDAQ (GRP-16)
    assembly.received = [NSMutableArray arrayWithCapacity:totalChunks];
    assembly.nackWindow = [OCTLargeFileNackWindow new];

    for (uint32_t i = 0; i < totalChunks; i++) {
        [assembly.received addObject:@NO];
    }

    @synchronized (self.assemblies) {
        self.assemblies[assemblyKey] = assembly;
        // KHANDAQ (inbox #106, task 14): taken now, by its BEGIN or a fetch.
        [self.untakenAssemblyKeys removeObject:assemblyKey];
    }

    [self flushOrphanChunksForAssemblyKey:assemblyKey groupNumber:groupNumber];

    // KHANDAQ (#15): start the NACK retransmit timer if the file is still incomplete after applying
    // any orphan chunks. The receiver periodically asks the sender to re-send missing chunks.
    BOOL stillIncomplete = NO;
    @synchronized (self.assemblies) {
        stillIncomplete = (self.assemblies[assemblyKey] == assembly) && (assembly.receivedCount < assembly.totalChunks);
    }
    if (stillIncomplete) {
        [self startNackTimerForAssembly:assembly assemblyKey:assemblyKey];
    }

    // KHANDAQ (GRP-16): a BEGIN whose row was written as it came tells that row.
    OCTNgcGroupFileTransferIncomingRowBlock ofRow = offeredRowId.length > 0 ? self.incomingBeginOfRowBlock : nil;
    if (ofRow) {
        NSString *displayName = assembly.displayFilename.length > 0 ? assembly.displayFilename : assembly.filename;
        dispatch_async(dispatch_get_main_queue(), ^{
            ofRow(groupNumber, peerId, assembly.rowPublicKeyHex, displayName, assembly.outPath, assembly.totalSize,
                  msgIdHex, offeredAt, sentAt, offeredRowId);
        });
    }
    else if (self.incomingBeginBlock) {
        NSString *displayName = assembly.displayFilename.length > 0 ? assembly.displayFilename : assembly.filename;
        dispatch_async(dispatch_get_main_queue(), ^{
            self.incomingBeginBlock(groupNumber,
                                    peerId,
                                    assembly.rowPublicKeyHex,
                                    displayName,
                                    assembly.outPath,
                                    assembly.totalSize,
                                    msgIdHex,
                                    offeredAt,
                                    sentAt);
        });
    }
    return assembly;
}

/**
 * KHANDAQ (inbox #106, task 14): whether the BEGIN in `data` opens an assembly (incomingTakesFileBlock). One not taken
 * tells incomingWaitsTapBlock. On the main thread.
 */
- (BOOL)takesBeginData:(NSData *)data
           groupNumber:(uint32_t)groupNumber
                peerId:(uint32_t)peerId
      peerPublicKeyHex:(NSString *)peerPublicKeyHex
{
    return [self takesFileWithGroupNumber:groupNumber
                                   peerId:peerId
                         peerPublicKeyHex:peerPublicKeyHex
                                    msgId:[data subdataWithRange:NSMakeRange(8, 32)]
                                 fileName:[self utf8FilenameFromData:data offset:44 length:255]
                                 fileSize:[self readU64BEFromData:data offset:299]
                                   sentAt:[OCTLargeFileRules createdSentMsOfPacket:data] / 1000.0
                                     what:@"BEGIN"];
}

/**
 * KHANDAQ (GRP-16, docs/PARITY.md, inbox #77): the row of the file of one packet or of the BEGIN in `data`, written
 * now, as its offer came (incomingOfferedRowBlock), and its id; nil for none. Asked only of a file the queue takes in:
 * what the packet says holds as the queue asks it to, and the file is neither coming nor complete here lately. What a
 * BEGIN of v1 tells of its photo or video before the bytes is kept first (OCTBeginTail). On the main thread, after the
 * downloads rule took the file.
 */
- (nullable NSString *)rowOfOfferData:(NSData *)data
                          groupNumber:(uint32_t)groupNumber
                               peerId:(uint32_t)peerId
                     peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                            directory:(NSString *)directory
                            offeredAt:(NSTimeInterval)offeredAt
{
    NSString *_Nullable (^offered)(uint32_t, uint32_t, NSString *, NSString *, uint64_t, NSString *, NSTimeInterval,
                                   NSTimeInterval, BOOL) = self.incomingOfferedRowBlock;

    if (! offered || directory.length == 0 || data.length < 40) {
        return nil;
    }

    const uint8_t *bytes = data.bytes;
    const uint8_t pkt = bytes[7];
    uint64_t fileSize = 0;

    if (pkt == kOCTNgcPktFileSingle) {
        if (data.length <= kOCTNgcSingleFileHeader || data.length > kOCTNgcMaxPacketSize) {
            return nil;
        }
        fileSize = data.length - kOCTNgcSingleFileHeader;
        if (fileSize > kOCTNgcMaxFileTransferBytes) {
            return nil;
        }
    }
    else if (pkt == kOCTNgcPktFileBegin && data.length < kOCTNgcFileBeginHeader) {
        return nil;
    }
    else if (pkt == kOCTNgcPktFileBegin && bytes[6] == kOCTLargeFileVersionV2) {
        OCTLargeFileBeginV2 *begin = [OCTLargeFileRules parseBeginV2:data];
        if (! begin || begin.sizeBytes <= kOCTLargeFileV1GroupCapBytes) {
            return nil;
        }
        fileSize = begin.sizeBytes;
    }
    else if (pkt == kOCTNgcPktFileBegin) {
        fileSize = [self readU64BEFromData:data offset:299];
        if (! OCTNgcBeginOfV1Holds(fileSize, [self readU32BEFromData:data offset:307],
                                   [self readU32BEFromData:data offset:311])) {
            return nil;
        }
    }
    else {
        return nil;
    }

    // Told by the name it came with, as the queue tells it ("file" for none).
    NSString *fileName = [self utf8FilenameFromData:data offset:44 length:255];
    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];

    @synchronized (self.assemblies) {
        if (self.assemblies[assemblyKey] || [self isAssemblyKeyCompletedLately:assemblyKey atMs:self.nowMsBlock()]) {
            return nil;
        }
    }

    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length];
    // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a BEGIN of v1 tells of its photo or video before
    // the bytes, kept before its row is written, as the queue keeps it: the row is drawn with it from the first.
    if (pkt == kOCTNgcPktFileBegin) {
        [OCTBeginTail keepTheirs:[OCTBeginTail tailOfBegin:data] fileId:msgIdHex];
    }

    return offered(groupNumber,
                   peerId,
                   peerPublicKeyHex,
                   fileName,
                   fileSize,
                   msgIdHex,
                   offeredAt,
                   [OCTLargeFileRules createdSentMsOfPacket:data] / 1000.0,
                   pkt == kOCTNgcPktFileSingle);
}

/// KHANDAQ (GRP-33): whether the group's moderation keeps out the file of one packet or the BEGIN in `data`
/// (incomingKeptOutBlock), by the member that sends it and the file's id in its bytes 8 to 39. On the main thread.
- (BOOL)keepsOutFileData:(NSData *)data
             groupNumber:(uint32_t)groupNumber
        peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
{
    BOOL (^keptOut)(uint32_t, NSString *, NSString *) = self.incomingKeptOutBlock;
    if (! keptOut || data.length < 40) {
        return NO;
    }
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)data.bytes + 8 length:32];
    if (! keptOut(groupNumber, peerPublicKeyHex, msgIdHex)) {
        return NO;
    }
    OCTLogInfo(@"NGC group file %@: kept out by the group's moderation", OCTNgcShortMsgId(msgIdHex));
    return YES;
}

/// KHANDAQ (X-5): whether the file of one packet in `data` is written here (incomingTakesFileBlock), as a BEGIN is
/// asked. One not taken keeps nothing, and tells incomingWaitsTapBlock. On the main thread.
- (BOOL)takesSingleData:(NSData *)data
            groupNumber:(uint32_t)groupNumber
                 peerId:(uint32_t)peerId
       peerPublicKeyHex:(NSString *)peerPublicKeyHex
{
    return [self takesFileWithGroupNumber:groupNumber
                                   peerId:peerId
                         peerPublicKeyHex:peerPublicKeyHex
                                    msgId:[data subdataWithRange:NSMakeRange(8, 32)]
                                 fileName:[self utf8FilenameFromData:data offset:44 length:255]
                                 fileSize:data.length - kOCTNgcSingleFileHeader
                                   sentAt:[OCTLargeFileRules createdSentMsOfPacket:data] / 1000.0
                                     what:@"file of one packet"];
}

- (BOOL)takesFileWithGroupNumber:(uint32_t)groupNumber
                          peerId:(uint32_t)peerId
                peerPublicKeyHex:(NSString *)peerPublicKeyHex
                           msgId:(NSData *)msgId
                        fileName:(NSString *)fileName
                        fileSize:(uint64_t)totalSize
                          sentAt:(NSTimeInterval)sentAt
                            what:(NSString *)what
{
    BOOL (^takes)(uint32_t, NSString *, NSString *, uint64_t, NSString *) = self.incomingTakesFileBlock;

    if (! takes) {
        return YES;
    }

    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];

    @synchronized (self.assemblies) {
        if (self.assemblies[assemblyKey]) {
            return YES;
        }
    }

    NSString *msgIdHex = [OCTTox binToHexString:msgId.bytes length:msgId.length];

    if (takes(groupNumber, peerPublicKeyHex, fileName, totalSize, msgIdHex)) {
        return YES;
    }

    OCTLogInfo(@"NGC group file: %@ of %@ from peer %u waits for a tap", what, OCTNgcShortMsgId(msgIdHex), peerId);
    [self markUntakenAssemblyKey:assemblyKey];
    OCTNgcGroupFileTransferIncomingBeginBlock waits = self.incomingWaitsTapBlock;

    if (waits) {
        waits(groupNumber, peerId, peerPublicKeyHex, fileName, @"", totalSize, msgIdHex,
              [[NSDate date] timeIntervalSince1970], sentAt);
    }
    return NO;
}

- (void)fetchIncomingFileWithGroupNumber:(uint32_t)groupNumber
                       senderPublicKeyHex:(NSString *)senderPublicKeyHex
                                 fileName:(NSString *)fileName
                                 fileSize:(uint64_t)fileSize
                                 msgIdHex:(NSString *)msgIdHex
{
    [self fetchFileWithGroupNumber:groupNumber
                senderPublicKeyHex:senderPublicKeyHex
                          fileName:fileName
                          fileSize:fileSize
                          msgIdHex:msgIdHex
                           sourced:nil];
}

- (void)fetchSourcedFileWithGroupNumber:(uint32_t)groupNumber
                     authorPublicKeyHex:(NSString *)authorPublicKeyHex
                               fileName:(NSString *)fileName
                               fileSize:(uint64_t)fileSize
                               msgIdHex:(NSString *)msgIdHex
                           signedSha256:(NSData *)signedSha256
{
    // A file of v1 only: the records of rule 4 are of files of v1.
    if (signedSha256.length != 32 || fileSize > kOCTLargeFileV1GroupCapBytes) {
        OCTLogWarn(@"NGC group file %@: not fetched from its sources (size %llu)", OCTNgcShortMsgId(msgIdHex),
                   fileSize);
        return;
    }

    OCTNgcSourcedFile *sourced = [OCTNgcSourcedFile new];
    sourced.authorKeyHex = authorPublicKeyHex ?: @"";
    sourced.signedSha256 = signedSha256;
    [self fetchFileWithGroupNumber:groupNumber
                senderPublicKeyHex:authorPublicKeyHex
                          fileName:fileName
                          fileSize:fileSize
                          msgIdHex:msgIdHex
                           sourced:sourced];
}

/// The fetch of a file of a member: from the whole group, or from its sources (`sourced`).
- (void)fetchFileWithGroupNumber:(uint32_t)groupNumber
              senderPublicKeyHex:(NSString *)senderPublicKeyHex
                        fileName:(NSString *)fileName
                        fileSize:(uint64_t)fileSize
                        msgIdHex:(NSString *)msgIdHex
                         sourced:(nullable OCTNgcSourcedFile *)sourced
{
    NSData *msgId = msgIdHex.length == 64 ? [self msgIdDataFromHex:msgIdHex] : nil;

    // KHANDAQ (task 14, part 2): up to the cap; a file over 200 MiB is one of v2, asked for and taken in v2.
    if (msgId.length != 32 || fileSize < 1 || ! [OCTLargeFileRules withinCap:fileSize]
        || senderPublicKeyHex.length == 0) {
        OCTLogWarn(@"NGC group file %@: not fetched (size %llu)", OCTNgcShortMsgId(msgIdHex), fileSize);
        return;
    }

    NSString *directory = self.incomingFilesDirectoryBlock(groupNumber) ?: @"";
    NSSet<NSString *> *(^namesInUseBlock)(uint32_t) = self.incomingFileNamesInUseBlock;
    NSSet<NSString *> *namesInUse = namesInUseBlock ? namesInUseBlock(groupNumber) : nil;
    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];
    uint32_t chunkPayload = (uint32_t)kOCTNgcChunkPayloadMax;
    uint32_t totalChunks = (uint32_t)((fileSize + chunkPayload - 1) / chunkPayload);

    dispatch_async(self.sendQueue, ^{
        OCTNgcIncomingAssembly *coming = nil;
        @synchronized (self.assemblies) {
            coming = self.assemblies[assemblyKey];
            [self.completedAssemblyKeys removeObjectForKey:assemblyKey];
            [self.untakenAssemblyKeys removeObject:assemblyKey];
        }

        if (! coming) {
            // Bound to its sender's key: the chunks of anyone else are not taken (audit F-5). Its peer number is not
            // known here, and is no fallback.
            coming = [self openAssemblyWithGroupNumber:groupNumber
                                                peerId:UINT32_MAX
                                      peerPublicKeyHex:senderPublicKeyHex
                                                 msgId:msgId
                                              msgIdHex:msgIdHex
                                           assemblyKey:assemblyKey
                                              fileName:fileName
                                             totalSize:fileSize
                                          chunkPayload:chunkPayload
                                           totalChunks:totalChunks
                                               version:(fileSize > kOCTLargeFileV1GroupCapBytes ? kOCTLargeFileVersionV2
                                                                                               : kOCTLargeFileVersionV1)
                                            fileSha256:nil
                                             directory:directory
                                            namesInUse:namesInUse
                                             offeredAt:0
                                                sentAt:0
                                               sourced:sourced
                                          offeredRowId:nil];
        }

        if (! coming) {
            OCTLogWarn(@"NGC group file %@: no assembly for the fetch", OCTNgcShortMsgId(msgIdHex));
            return;
        }

        @synchronized (coming) {
            coming.askedByTap = YES;
            // A file that came by itself becomes one of its sources: bytes of no source known go, and the source asked
            // binds it with its BEGIN.
            if (sourced && coming.version == kOCTLargeFileVersionV1 && ! coming.sourced) {
                if (coming.receivedCount > 0 && ! coming.checking) {
                    [self restartAssembly:coming];
                }
                [self markAssembly:coming sourced:sourced];
                coming.originPublicKeyHex = @"";
                coming.originPeerId = UINT32_MAX;
            }
        }
        [self sendWholeFileRequestForAssembly:coming];
    });
}

/**
 * KHANDAQ (inbox #106, task 14): asks the group for the whole of the file of `assembly` while nothing of it is here,
 * else for the chunks it misses: a REQUEST of 44 bytes with a count of 0, as Android asks, which every client answers
 * with its BEGIN and every chunk to the member that asked.
 */
- (void)sendWholeFileRequestForAssembly:(OCTNgcIncomingAssembly *)assembly
{
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a file of a row of the history that keeps
    // its author's signature asks its source alone.
    if ([self isSourcedAssembly:assembly]) {
        [self askSourceForAssembly:assembly];
        return;
    }

    if (assembly.receivedCount > 0) {
        [self sendNackForAssembly:assembly];
        return;
    }

    NSMutableData *packet = [NSMutableData data];
    [self appendMagicToData:packet version:assembly.version];
    [packet appendBytes:&(uint8_t){kOCTNgcPktFileRequest} length:1];
    [self appendMsgId:assembly.msgId toData:packet];
    [self appendU32BE:0 toData:packet];
    [self sendPacket:packet groupNumber:assembly.groupNumber error:nil];
}

/** KHANDAQ (inbox #106, task 14): nothing of the file under `assemblyKey` is kept, the chunks that came before too. */
- (void)markUntakenAssemblyKey:(NSString *)assemblyKey
{
    @synchronized (self.assemblies) {
        // A bound: the oldest marks go with the rest; a chunk of such a file is then kept as an orphan a minute at most.
        if (self.untakenAssemblyKeys.count >= 512) {
            [self.untakenAssemblyKeys removeAllObjects];
        }
        [self.untakenAssemblyKeys addObject:assemblyKey];
    }
    @synchronized (self.orphanChunks) {
        [self.orphanChunks removeObjectForKey:assemblyKey];
    }
}

- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    [self stopIncomingFileWithGroupNumber:groupNumber msgIdHex:msgIdHex tells:NO authorPublicKeyHex:nil fileSize:0];
}

- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber
                               msgIdHex:(NSString *)msgIdHex
                          tellingAuthor:(nullable NSString *)authorPublicKeyHex
                               fileSize:(uint64_t)fileSize
{
    [self stopIncomingFileWithGroupNumber:groupNumber
                                 msgIdHex:msgIdHex
                                    tells:YES
                       authorPublicKeyHex:authorPublicKeyHex
                                 fileSize:fileSize];
}

/// The stop of the file `msgIdHex` of a member here; with `tells`, its author and the member its bytes come from are
/// told (MED-16): in the version of the file that comes, else in that of `fileSize`.
- (void)stopIncomingFileWithGroupNumber:(uint32_t)groupNumber
                               msgIdHex:(NSString *)msgIdHex
                                  tells:(BOOL)tells
                     authorPublicKeyHex:(nullable NSString *)authorPublicKeyHex
                               fileSize:(uint64_t)fileSize
{
    NSData *msgId = msgIdHex.length == 64 ? [self msgIdDataFromHex:msgIdHex] : nil;

    if (msgId.length != 32) {
        return;
    }

    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];

    dispatch_async(self.sendQueue, ^{
        OCTNgcIncomingAssembly *assembly = nil;
        @synchronized (self.assemblies) {
            assembly = self.assemblies[assemblyKey];
            [self.assemblies removeObjectForKey:assemblyKey];
        }
        [self markUntakenAssemblyKey:assemblyKey];

        if (tells) {
            uint8_t version = fileSize > kOCTLargeFileV1GroupCapBytes ? kOCTLargeFileVersionV2 : kOCTLargeFileVersionV1;
            NSString *originPublicKeyHex = nil;
            if (assembly) {
                @synchronized (assembly) {
                    if (assembly.version == kOCTLargeFileVersionV1 || assembly.version == kOCTLargeFileVersionV2) {
                        version = assembly.version;
                    }
                    originPublicKeyHex = assembly.originPublicKeyHex;
                }
            }
            [self tellStopOfMsgId:msgId
                          version:version
                      groupNumber:groupNumber
                             keys:@[authorPublicKeyHex ?: @"", originPublicKeyHex ?: @""]];
        }

        if (! assembly) {
            return;
        }

        [self stopNackTimerForAssembly:assembly];
        // KHANDAQ (MED-16): one that waited for its sender says so no more.
        [self endSenderAwayOfAssembly:assembly];

        if (assembly.partialPath.length > 0) {
            [[NSFileManager defaultManager] removeItemAtPath:assembly.partialPath error:nil];
        }
        OCTLogInfo(@"NGC group file %@: stopped here, %d of %d chunks", OCTNgcShortMsgId(msgIdHex),
                   assembly.receivedCount, assembly.totalChunks);
    });
}

- (void)afterStopsGoWithin:(NSTimeInterval)seconds run:(void (^)(BOOL went))block
{
    // The stops run on sendQueue in their order (stopIncomingFileWithGroupNumber:...), their STOPs handed to toxcore.
    [self runOnMainAfterQueue:self.sendQueue within:seconds block:block];
}

- (void)handleIncomingChunkWithGroupNumber:(uint32_t)groupNumber
                                    peerId:(uint32_t)peerId
                          peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                      data:(NSData *)data
{
    if (data.length < kOCTNgcFileChunkHeader + 1) {
        return;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *assemblyKey = [self assemblyKeyForGroupNumber:groupNumber msgId:msgId];
    OCTNgcIncomingAssembly *assembly = nil;
    BOOL completedLately = NO;

    @synchronized (self.assemblies) {
        assembly = self.assemblies[assemblyKey];

        if (! assembly) {
            completedLately = [self isAssemblyKeyCompletedLately:assemblyKey atMs:self.nowMsBlock()];
        }
    }

    // KHANDAQ (0.2.57): a chunk of a file complete here already goes with the BEGIN that came again: no BEGIN opens
    // that file now, and kept as an orphan the chunk would only push out those of a file still to come.
    // KHANDAQ (inbox #106, task 14): so does one of a file not taken, or stopped here: nothing of it is kept.
    if (completedLately) {
        return;
    }

    if (! assembly) {
        @synchronized (self.assemblies) {
            if ([self.untakenAssemblyKeys containsObject:assemblyKey]) {
                return;
            }
        }
    }

    if (! assembly) {
        [self queueOrphanChunkWithAssemblyKey:assemblyKey
                                       peerId:peerId
                             peerPublicKeyHex:peerPublicKeyHex
                                         data:data];
        return;
    }

    [self applyIncomingChunkWithGroupNumber:groupNumber
                                     peerId:peerId
                           peerPublicKeyHex:peerPublicKeyHex
                                assemblyKey:assemblyKey
                                  assembly:assembly
                                       data:data];
}

// KHANDAQ (audit F-5): an assembly belongs to exactly ONE peer — the one that started it. The msgId
// travels in the clear in every group message, so without this check any member could push chunks into
// another member's transfer and corrupt the file they receive. Match on the public key whenever both
// sides are known: peerId is toxcore's transient per-group index and is re-assigned when a peer
// reconnects, so a peerId-only match would reject the rest of a legitimate transfer after a reconnect.
- (BOOL)isChunkFromOriginPeerId:(uint32_t)peerId
               peerPublicKeyHex:(NSString *)peerPublicKeyHex
                       assembly:(OCTNgcIncomingAssembly *)assembly
{
    if (assembly.originPublicKeyHex.length > 0 && peerPublicKeyHex.length > 0) {
        return [assembly.originPublicKeyHex caseInsensitiveCompare:peerPublicKeyHex] == NSOrderedSame;
    }

    // Key unavailable on one side (peer left mid-transfer) — fall back to the peer number seen at BEGIN.
    return peerId == assembly.originPeerId;
}

- (void)applyIncomingChunkWithGroupNumber:(uint32_t)groupNumber
                                   peerId:(uint32_t)peerId
                         peerPublicKeyHex:(NSString *)peerPublicKeyHex
                              assemblyKey:(NSString *)assemblyKey
                                assembly:(OCTNgcIncomingAssembly *)assembly
                                     data:(NSData *)data
{
    // KHANDAQ (audit F-5): drop ONLY the foreign packet — the real transfer keeps running (nothing is
    // marked received, the NACK state is untouched), so an injector cannot kill the download either.
    if (! [self isChunkFromOriginPeerId:peerId peerPublicKeyHex:peerPublicKeyHex assembly:assembly]) {
        return;
    }
    // KHANDAQ (task 14, part 2): the chunks of a file of v2 are of v2, those of v1 of v1; and nothing more of a file
    // whose whole is read for its hash.
    if (((const uint8_t *)data.bytes)[6] != assembly.version || assembly.checking) {
        return;
    }

    uint32_t chunkIndex = [self readU32BEFromData:data offset:40];
    uint32_t chunkSize = [self readU32BEFromData:data offset:44];
    uint64_t offset = (uint64_t)chunkIndex * (uint64_t)assembly.chunkPayload;

    // KHANDAQ (audit F-4): the chunk has to fit the geometry the BEGIN declared *and* the packet we
    // actually received. Without the chunkPayload/totalSize bounds a peer can write past the size we
    // truncated the file to; offset is 64-bit so a high chunkIndex cannot wrap.
    if (chunkIndex >= (uint32_t)assembly.totalChunks || chunkSize < 1 ||
        chunkSize > (uint32_t)assembly.chunkPayload ||
        (kOCTNgcFileChunkHeader + (uint64_t)chunkSize) > data.length ||
        (offset + chunkSize) > assembly.totalSize) {
        return;
    }

    if ([assembly.received[chunkIndex] boolValue]) {
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender sends it again, a send that waited for this
        // member going again from its first chunk: that is no silence, and its requests wait until it stops (Android's
        // NgcFileNackBudget.heard). A row of the history asks its sources as before.
        if (! [self isSourcedAssembly:assembly]) {
            [self heardSenderOfAssembly:assembly];
        }
        return;
    }

    NSFileHandle *handle = [NSFileHandle fileHandleForWritingAtPath:assembly.partialPath];

    if (! handle) {
        return;
    }

    [handle seekToFileOffset:offset];
    NSData *payload = [data subdataWithRange:NSMakeRange(kOCTNgcFileChunkHeader, chunkSize)];
    [handle writeData:payload];
    [handle closeFile];

    @synchronized (assembly) {
        assembly.received[chunkIndex] = @YES;
        assembly.receivedCount++;
        assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];   // KHANDAQ (audit A38)
        // KHANDAQ (task 14, part 2): progress: its requests start again.
        [assembly.nackWindow progressAtMs:self.nowMsBlock()];
    }
    // KHANDAQ (MED-16): a chunk of its sender: the file waits for them no more.
    [self endSenderAwayOfAssembly:assembly];

    if (self.transferProgressBlock) {
        NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
        float chunkProgress = (float)assembly.receivedCount / (float)assembly.totalChunks;

        if ((assembly.receivedCount & 15) == 0 || assembly.receivedCount >= assembly.totalChunks) {
            dispatch_async(dispatch_get_main_queue(), ^{
                self.transferProgressBlock(groupNumber, msgIdHex, chunkProgress);
            });
        }
    }

    if (assembly.receivedCount >= assembly.totalChunks && assembly.version == kOCTLargeFileVersionV2) {
        [self checkCompleteAssemblyOfV2:assembly assemblyKey:assemblyKey groupNumber:groupNumber peerId:peerId];
        return;
    }

    // KHANDAQ (GRP-28, rule 6): a row of the history that keeps its author's signature takes its whole only with the
    // signed hash.
    if (assembly.receivedCount >= assembly.totalChunks && [self isSourcedAssembly:assembly]) {
        [self checkSourcedAssembly:assembly assemblyKey:assemblyKey groupNumber:groupNumber peerId:peerId];
        return;
    }

    if (assembly.receivedCount >= assembly.totalChunks) {
        [self finishCompleteAssembly:assembly assemblyKey:assemblyKey groupNumber:groupNumber peerId:peerId];
    }
}

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the whole of a file of v2 is read for its hash on a queue of
 * its own, so the packets of other files go on meanwhile; that file, and only it, is finished then. One that is not the
 * file its BEGIN named, or whose hash never came, is dropped, and Download again asks for it whole. On sendQueue.
 */
- (void)checkCompleteAssemblyOfV2:(OCTNgcIncomingAssembly *)assembly
                      assemblyKey:(NSString *)assemblyKey
                      groupNumber:(uint32_t)groupNumber
                           peerId:(uint32_t)peerId
{
    assembly.checking = YES;
    [self stopNackTimerForAssembly:assembly];
    NSString *partialPath = assembly.partialPath;
    NSData *expected = assembly.fileSha256;
    dispatch_async(self.checkQueue, ^{
        NSData *whole = [OCTLargeFileRules sha256OfFileAtPath:partialPath];
        const BOOL same = expected.length == 32 && [whole isEqualToData:expected];
        dispatch_async(self.sendQueue, ^{
            @synchronized (self.assemblies) {
                if (self.assemblies[assemblyKey] != assembly) {
                    return;
                }
            }
            if (! same) {
                OCTLogWarn(@"NGC group file %@: the whole is not the file its BEGIN named; dropped",
                           OCTNgcShortMsgId([OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length]));
                [self discardIncomingAssembly:assembly forKey:assemblyKey];
                return;
            }
            [self finishCompleteAssembly:assembly assemblyKey:assemblyKey groupNumber:groupNumber peerId:peerId];
        });
    });
}

/** The file whose chunks all came takes its name and is told. On sendQueue. */
- (void)finishCompleteAssembly:(OCTNgcIncomingAssembly *)assembly
                   assemblyKey:(NSString *)assemblyKey
                   groupNumber:(uint32_t)groupNumber
                        peerId:(uint32_t)peerId
{
    // KHANDAQ (0.2.57): the file takes its name now, and a file it ends under is never a partial one.
    if (! [self moveCompleteAssemblyToItsName:assembly]) {
        [self discardIncomingAssembly:assembly forKey:assemblyKey];
        return;
    }

    [self stopNackTimerForAssembly:assembly];

    @synchronized (self.assemblies) {
        [self.assemblies removeObjectForKey:assemblyKey];
        [self rememberCompletedAssemblyKey:assemblyKey atMs:self.nowMsBlock()];
    }

    @synchronized (self.orphanChunks) {
        [self.orphanChunks removeObjectForKey:assemblyKey];
    }

    NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
    NSString *displayName = assembly.displayFilename.length > 0 ? assembly.displayFilename : assembly.filename;
    // KHANDAQ (audit F-5): report the BEGIN opener, not whoever happened to deliver the last chunk
    // — they are the same peer by the guard above, but the opener is what the row was stamped with.
    // KHANDAQ (GRP-28, rule 6): the key of its row, its author's for a row of the history whose source sent the bytes.
    [self reportIncomingFileWithGroupNumber:groupNumber
                                     peerId:peerId
                           peerPublicKeyHex:assembly.rowPublicKeyHex
                                   fileName:displayName
                                   filePath:assembly.outPath
                                   fileSize:assembly.totalSize
                                   msgIdHex:msgIdHex
                                  offeredAt:0
                                     sentAt:assembly.sentAt
                                      rowId:assembly.offeredRowId];
}

/**
 * KHANDAQ (0.2.57): the bytes of a complete file leave their hidden file for the file's name. A file that came to have
 * that name meanwhile stays, and this one takes another name in the folder (outPath says which).
 */
- (BOOL)moveCompleteAssemblyToItsName:(OCTNgcIncomingAssembly *)assembly
{
    NSFileManager *fileManager = [NSFileManager defaultManager];

    if ([fileManager fileExistsAtPath:assembly.outPath]) {
        NSString *taken = assembly.outPath;
        assembly.outPath = [OCTFileTools createNewGroupFilePathInDirectory:[taken stringByDeletingLastPathComponent]
                                                                  fileName:assembly.filename
                                                                namesInUse:[self namesTakenWithNamesInUse:nil]];
        assembly.filename = [assembly.outPath lastPathComponent];
        OCTLogInfo(@"NGC group file: %@ is another file now, this one goes to %@", taken, assembly.outPath);
    }

    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md F12): in the open second space it is kept sealed; nothing of it stays
    // plain.
    if ([OCTSpaceFiles isInSpace:assembly.outPath]) {
        if (! [OCTSpaceFiles sealFileAtPath:assembly.partialPath toPath:assembly.outPath keepPlainCopy:NO]) {
            OCTLogWarn(@"NGC group file: cannot seal the file in the space");
            return NO;
        }
        return YES;
    }

    NSError *error = nil;
    if (! [fileManager moveItemAtPath:assembly.partialPath toPath:assembly.outPath error:&error]) {
        OCTLogWarn(@"NGC group file: cannot move %@ to %@: %@", assembly.partialPath, assembly.outPath, error);
        return NO;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 4): the mark of its part came with it; a file that came is in the
    // backup like any other (one of Khandaq Community that waits for Show goes out of it there).
    if (! [OCTFileTools setExcludedFromBackup:NO atPath:assembly.outPath]) {
        OCTLogWarn(@"NGC group file: cannot put %@ into the backup", assembly.outPath);
    }

    return YES;
}

// KHANDAQ (audit #13 / A38): the single teardown path for an incoming assembly that will never complete.
// Stops the NACK timer (it retains the assembly, so leaving it running leaks both and keeps broadcasting
// requests), drops the assembly and any orphan chunks queued under its key, and removes the partial file.
// Never call it for a COMPLETED assembly: its file under outPath is the one handed to incomingCompleteBlock.
- (void)discardIncomingAssembly:(OCTNgcIncomingAssembly *)assembly forKey:(NSString *)assemblyKey
{
    [self stopNackTimerForAssembly:assembly];
    // KHANDAQ (MED-16): one that waited for its sender says so no more before its entry ends.
    [self endSenderAwayOfAssembly:assembly];

    @synchronized (self.assemblies) {
        if (self.assemblies[assemblyKey] == assembly) {
            [self.assemblies removeObjectForKey:assemblyKey];
        }
    }

    @synchronized (self.orphanChunks) {
        [self.orphanChunks removeObjectForKey:assemblyKey];
    }

    // KHANDAQ (0.2.57): its bytes are in the hidden file alone; nothing of it is under its name.
    if (assembly.partialPath.length > 0) {
        [[NSFileManager defaultManager] removeItemAtPath:assembly.partialPath error:nil];
    }

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): one a tap asked for of which nothing came: its sender
    // did not send it. One that came in part, or was not that file, says so on its entry only.
    BOOL askedByTap = NO;
    int receivedCount = 0;
    @synchronized (assembly) {
        askedByTap = assembly.askedByTap;
        receivedCount = assembly.receivedCount;
    }
    OCTNgcGroupFileTransferIncomingDroppedBlock notSentAgainBlock = self.incomingNotSentAgainBlock;
    if (notSentAgainBlock && askedByTap && receivedCount == 0 && assembly.msgId.length > 0) {
        uint32_t groupNumber = assembly.groupNumber;
        // KHANDAQ (GRP-28): the key of its row.
        NSString *senderPublicKeyHex = assembly.rowPublicKeyHex;
        NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
        dispatch_async(dispatch_get_main_queue(), ^{
            notSentAgainBlock(groupNumber, senderPublicKeyHex, msgIdHex);
        });
    }

    // KHANDAQ (GRP-16): one whose row was written as its offer came tells that row.
    if (assembly.offeredRowId.length > 0 && self.incomingDroppedOfRowBlock && assembly.msgId.length > 0) {
        [self dropOfferedRowId:assembly.offeredRowId
                   groupNumber:assembly.groupNumber
              peerPublicKeyHex:assembly.rowPublicKeyHex
                      msgIdHex:[OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length]];
        return;
    }
    // KHANDAQ (0.2.57): the file's card said it was coming, and nothing ended it until the next start of the
    // app: the sender does not send this file again, and a BEGIN of it would open a new assembly anyway.
    OCTNgcGroupFileTransferIncomingDroppedBlock droppedBlock = self.incomingDroppedBlock;
    if (droppedBlock && assembly.msgId.length > 0) {
        uint32_t groupNumber = assembly.groupNumber;
        NSString *senderPublicKeyHex = assembly.rowPublicKeyHex;
        NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
        dispatch_async(dispatch_get_main_queue(), ^{
            droppedBlock(groupNumber, senderPublicKeyHex, msgIdHex);
        });
    }
}

/// KHANDAQ (X-5): the assembly of `assemblyKey`, if any, ends as one that came whole: nothing more is asked for and
/// nothing is said of it. On sendQueue.
- (void)closeAssemblyTakenWholeWithKey:(NSString *)assemblyKey
{
    OCTNgcIncomingAssembly *assembly = nil;
    @synchronized (self.assemblies) {
        assembly = self.assemblies[assemblyKey];
        if (assembly) {
            [self.assemblies removeObjectForKey:assemblyKey];
            [self rememberCompletedAssemblyKey:assemblyKey atMs:self.nowMsBlock()];
        }
    }

    if (! assembly) {
        return;
    }

    [self stopNackTimerForAssembly:assembly];
    // KHANDAQ (MED-16): one that waited for its sender says so no more.
    [self endSenderAwayOfAssembly:assembly];
    @synchronized (self.orphanChunks) {
        [self.orphanChunks removeObjectForKey:assemblyKey];
    }
    if (assembly.partialPath.length > 0) {
        [[NSFileManager defaultManager] removeItemAtPath:assembly.partialPath error:nil];
    }
}

// KHANDAQ (0.2.57): whether the file of `assemblyKey` was complete here within kOCTNgcCompletedAssemblyMemoryMs of
// `nowMs`. With self.assemblies locked, as the next one.
- (BOOL)isAssemblyKeyCompletedLately:(NSString *)assemblyKey atMs:(uint64_t)nowMs
{
    NSNumber *completedAt = self.completedAssemblyKeys[assemblyKey];

    if (! completedAt) {
        return NO;
    }

    const uint64_t at = completedAt.unsignedLongLongValue;

    if (nowMs > at && nowMs - at > kOCTNgcCompletedAssemblyMemoryMs) {
        [self.completedAssemblyKeys removeObjectForKey:assemblyKey];
        return NO;
    }

    return YES;
}

// KHANDAQ (0.2.57): the file of `assemblyKey` is complete at `nowMs`. Beyond kOCTNgcMaxCompletedAssemblies the files
// remembered past their time go, then the one complete first.
- (void)rememberCompletedAssemblyKey:(NSString *)assemblyKey atMs:(uint64_t)nowMs
{
    self.completedAssemblyKeys[assemblyKey] = @(nowMs);

    if (self.completedAssemblyKeys.count <= kOCTNgcMaxCompletedAssemblies) {
        return;
    }

    NSMutableArray<NSString *> *expired = [NSMutableArray new];
    NSString *oldestKey = nil;
    uint64_t oldestAt = UINT64_MAX;

    for (NSString *key in self.completedAssemblyKeys) {
        const uint64_t at = self.completedAssemblyKeys[key].unsignedLongLongValue;

        if (nowMs > at && nowMs - at > kOCTNgcCompletedAssemblyMemoryMs) {
            [expired addObject:key];
        }
        else if (at < oldestAt) {
            oldestKey = key;
            oldestAt = at;
        }
    }

    [self.completedAssemblyKeys removeObjectsForKeys:expired];

    if (self.completedAssemblyKeys.count > kOCTNgcMaxCompletedAssemblies && oldestKey) {
        [self.completedAssemblyKeys removeObjectForKey:oldestKey];
    }
}

// KHANDAQ (audit A38): free a slot for an incoming BEGIN, or refuse it. Returns NO only when every slot
// is held by a transfer that has taken a chunk recently — killing one of those to admit a new file would
// lose a file the user is already receiving, which is worse than missing the new one.
- (BOOL)makeRoomForNewIncomingAssembly
{
    NSTimeInterval now = [NSDate timeIntervalSinceReferenceDate];
    NSDictionary<NSString *, OCTNgcIncomingAssembly *> *snapshot = nil;

    @synchronized (self.assemblies) {
        snapshot = [self.assemblies copy];
    }

    // 1) Sweep what is provably dead first, on the same 60s stall window the audit #13 eviction uses.
    // This also covers assemblies whose NACK timer never ran them out (its ticks only accumulate while
    // the transfer is stalled, and it stops firing while the app is suspended).
    NSMutableDictionary<NSString *, OCTNgcIncomingAssembly *> *live = [snapshot mutableCopy];

    for (NSString *key in snapshot) {
        OCTNgcIncomingAssembly *assembly = snapshot[key];

        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): one that waits for its sender is not dead.
        if (assembly.senderAwaySinceMs == 0 && (now - assembly.lastActivityTime) > kOCTNgcAssemblyStaleTimeout) {
            [self discardIncomingAssembly:assembly forKey:key];
            [live removeObjectForKey:key];
        }
    }

    if (live.count < kOCTNgcMaxIncomingAssemblies) {
        return YES;
    }

    // 2) Still full: sacrifice the least useful slot. A BEGIN that never took a single chunk is the
    // flood signature and costs the user nothing, so those go first, oldest one out.
    NSString *victimKey = nil;
    OCTNgcIncomingAssembly *victim = nil;

    for (NSString *key in live) {
        OCTNgcIncomingAssembly *candidate = live[key];

        if (candidate.receivedCount > 0) {
            continue;
        }

        if (! victim || candidate.lastActivityTime < victim.lastActivityTime) {
            victimKey = key;
            victim = candidate;
        }
    }

    // 3) Only if every slot has received data do we consider a partial transfer, and then only one that
    // has been silent for kOCTNgcAssemblyIdleTimeout — a peer sending BEGIN + one chunk each can pin the
    // cap for that long at most, while a transfer that is actually moving is never dropped.
    if (! victim) {
        for (NSString *key in live) {
            OCTNgcIncomingAssembly *candidate = live[key];

            if ((now - candidate.lastActivityTime) < kOCTNgcAssemblyIdleTimeout) {
                continue;
            }

            if (! victim || candidate.lastActivityTime < victim.lastActivityTime) {
                victimKey = key;
                victim = candidate;
            }
        }
    }

    if (! victim) {
        return NO;
    }

    [self discardIncomingAssembly:victim forKey:victimKey];
    return YES;
}

#pragma mark - KHANDAQ (GRP-28) the sources of a row of the history (section 12, rules 6 and 7)

/// Whether the bytes of the file of `assembly` come from its sources. Any thread.
- (BOOL)isSourcedAssembly:(OCTNgcIncomingAssembly *)assembly
{
    @synchronized (assembly) {
        return assembly.sourced;
    }
}

/// `assembly` is the file of the row of the history `sourced`, which keeps its author's signature. Under the lock of
/// the assembly, or before it is shared.
- (void)markAssembly:(OCTNgcIncomingAssembly *)assembly sourced:(OCTNgcSourcedFile *)sourced
{
    assembly.sourced = YES;
    assembly.signedSha256 = sourced.signedSha256;
    assembly.rowPublicKeyHex = sourced.authorKeyHex;
}

/**
 * The row of the history the file of the BEGIN of v1 in `data` is, when it keeps its author's signature
 * (sourcedFileBlock) and the BEGIN is taken; nil for a BEGIN of any other file, taken as before. `refusal` says why
 * such a BEGIN is dropped: its author's while another member is asked; another member's unless it is the member asked
 * for a file that comes, whose record said it holds the file, with the name, the size and the tail its author signed.
 * On the main thread.
 */
- (nullable OCTNgcSourcedFile *)sourcedFileOfBeginData:(NSData *)data
                                           groupNumber:(uint32_t)groupNumber
                                      peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                               refusal:(NSString *_Nullable *_Nonnull)refusal
{
    OCTNgcSourcedFile *_Nullable (^sourcedBlock)(uint32_t, NSString *, NSString *, NSData *) = self.sourcedFileBlock;

    if (! sourcedBlock) {
        return nil;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length];
    OCTNgcSourcedFile *sourced = sourcedBlock(groupNumber, msgIdHex, peerPublicKeyHex ?: @"", data);

    if (! sourced || sourced.authorKeyHex.length == 0 || sourced.signedSha256.length != 32) {
        return nil;
    }
    if (peerPublicKeyHex.length == 0) {
        *refusal = @"from a member not known";
        return nil;
    }

    OCTGroupFileSources *sources = self.sources;

    if ([peerPublicKeyHex caseInsensitiveCompare:sourced.authorKeyHex] == NSOrderedSame) {
        if ([sources notAskedInGroupNumber:groupNumber fileIdHex:msgIdHex fromKeyHex:peerPublicKeyHex]) {
            *refusal = @"its author's while another member is asked";
            return nil;
        }
        return sourced;
    }

    BOOL coming = NO;
    @synchronized (self.assemblies) {
        coming = self.assemblies[[self assemblyKeyForGroupNumber:groupNumber msgId:msgId]] != nil;
    }
    if (! coming || ! [sources holderAskedInGroupNumber:groupNumber fileIdHex:msgIdHex memberKeyHex:peerPublicKeyHex]) {
        *refusal = @"from a member not asked for it";
        return nil;
    }
    if (! sourced.beginAsSigned) {
        *refusal = @"not the name, the size and the tail its author signed";
        return nil;
    }
    return sourced;
}

/**
 * The source of the file of `assembly` is asked for it alone (OCTGroupFileSources pick): its author with a REQUEST
 * (01 14), another member with 02 54; the whole file when nothing of it came from that source, else the chunks it
 * misses, 256 at most. Bytes another source sent go first, and nothing is taken from a source before its BEGIN came.
 * Nothing is asked while no source is in the group, each as a member toxcore has confirmed
 * (isMemberWithKeyHex:inGroupNumber:). On sendQueue.
 */
- (void)askSourceForAssembly:(OCTNgcIncomingAssembly *)assembly
{
    const uint32_t groupNumber = assembly.groupNumber;
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)assembly.msgId.bytes length:assembly.msgId.length];
    uint32_t (^peerIdBlock)(uint32_t, NSString *) = self.peerIdForPublicKeyBlock;
    OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivatePacketBlock = self.sendPrivatePacketBlock;
    OCTGroupFileSources *sources = self.sources;
    NSString *author = nil;
    @synchronized (assembly) {
        author = assembly.rowPublicKeyHex;
    }

    NSString *before = [sources askedInGroupNumber:groupNumber fileIdHex:msgIdHex];
    NSString *source = [sources pickInGroupNumber:groupNumber
                                        fileIdHex:msgIdHex
                                     authorKeyHex:author
                                          inGroup:^BOOL (NSString *member) {
        return [self isMemberWithKeyHex:member inGroupNumber:groupNumber];
    }
                                            nowMs:OCTGroupFileSourcesNowMs()];

    if (! source) {
        OCTLogInfo(@"NGC group file %@: no source of it in group %u, nothing asked", OCTNgcShortMsgId(msgIdHex),
                   groupNumber);
        return;
    }
    // Another source than the one asked before has its minute.
    if (! before || [before caseInsensitiveCompare:source] != NSOrderedSame) {
        assembly.nackRounds = 0;
        @synchronized (assembly) {
            assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
        }
    }

    BOOL whole = NO;
    NSMutableArray<NSNumber *> *missing = [NSMutableArray array];
    @synchronized (assembly) {
        if (assembly.checking) {
            return;
        }
        // All the bytes of a file come from one source: those of another go first.
        if ([sources otherBytesInGroupNumber:groupNumber fileIdHex:msgIdHex thanKeyHex:source]) {
            [self restartAssembly:assembly];
            [sources bytesDroppedInGroupNumber:groupNumber fileIdHex:msgIdHex];
        }
        const BOOL bound = assembly.originPublicKeyHex.length > 0
                           && [assembly.originPublicKeyHex caseInsensitiveCompare:source] == NSOrderedSame;
        if (! bound) {
            // Its bytes come from the source once its BEGIN came (takeSourceBegin:...), from nobody meanwhile.
            assembly.originPublicKeyHex = @"";
            assembly.originPeerId = UINT32_MAX;
        }
        whole = ! bound || assembly.receivedCount == 0;
        const NSUInteger most = (NSUInteger)kOCTNgcNackMaxIndicesPerPacket;
        for (int i = 0; ! whole && i < assembly.totalChunks && missing.count < most; i++) {
            if (! [assembly.received[i] boolValue]) {
                [missing addObject:@(i)];
            }
        }
    }

    if (! whole && missing.count == 0) {
        return;
    }

    const BOOL byAuthor = [source caseInsensitiveCompare:author] == NSOrderedSame;
    NSData *packet = nil;
    if (byAuthor) {
        NSMutableData *request = [NSMutableData data];
        [self appendMagicToData:request version:kOCTLargeFileVersionV1];
        [request appendBytes:&(uint8_t){kOCTNgcPktFileRequest} length:1];
        [self appendMsgId:assembly.msgId toData:request];
        [self appendU32BE:(uint32_t)missing.count toData:request];
        for (NSNumber *index in missing) {
            [self appendU32BE:index.unsignedIntValue toData:request];
        }
        packet = request;
    }
    else {
        packet = [OCTGroupFileHolderRequest packetWithFileId:assembly.msgId chunks:missing];
    }

    const uint32_t peerId = peerIdBlock ? peerIdBlock(groupNumber, source) : 0;
    if (! packet || peerId == 0 || ! sendPrivatePacketBlock) {
        OCTLogInfo(@"NGC group file %@: its source is not in group %u, nothing asked", OCTNgcShortMsgId(msgIdHex),
                   groupNumber);
        return;
    }

    NSError *error = nil;
    if (! sendPrivatePacketBlock(groupNumber, peerId, packet, &error)) {
        OCTLogWarn(@"NGC group file %@: its request did not go to peer %u: %@", OCTNgcShortMsgId(msgIdHex), peerId,
                   error);
        return;
    }
    OCTLogInfo(@"NGC group file %@: asks its source, peer %u (%@), for %@", OCTNgcShortMsgId(msgIdHex), peerId,
               byAuthor ? @"its author" : @"a member that holds it",
               whole ? @"the whole file" : [NSString stringWithFormat:@"%lu chunks", (unsigned long)missing.count]);
}

/**
 * The source of the file of `assembly` sent nothing for a minute and gives way to the next, asked with all the requests
 * of a file that starts. NO when none is left: the file is given up as any file. On sendQueue.
 */
- (BOOL)askNextSourceForAssembly:(OCTNgcIncomingAssembly *)assembly
{
    const uint32_t groupNumber = assembly.groupNumber;
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)assembly.msgId.bytes length:assembly.msgId.length];
    OCTGroupFileSources *sources = self.sources;
    NSString *author = nil;
    @synchronized (assembly) {
        author = assembly.rowPublicKeyHex;
    }

    [sources silentInGroupNumber:groupNumber fileIdHex:msgIdHex];
    if (! [sources hasSourceInGroupNumber:groupNumber
                                fileIdHex:msgIdHex
                             authorKeyHex:author
                                  inGroup:^BOOL (NSString *member) {
        return [self isMemberWithKeyHex:member inGroupNumber:groupNumber];
    }
                                    nowMs:OCTGroupFileSourcesNowMs()]) {
        OCTLogInfo(@"NGC group file %@: its source sent nothing for a minute, and none is left",
                   OCTNgcShortMsgId(msgIdHex));
        return NO;
    }

    OCTLogInfo(@"NGC group file %@: its source sent nothing for a minute: the next is asked",
               OCTNgcShortMsgId(msgIdHex));
    assembly.nackRounds = 0;
    assembly.lastReceivedCount = -1;
    @synchronized (assembly) {
        assembly.nackWindow = [OCTLargeFileNackWindow new];
        // The next source has its minute too (makeRoomForNewIncomingAssembly).
        assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
    }
    [self askSourceForAssembly:assembly];
    return YES;
}

/// Nothing of the file of `assembly` is kept from before: all its chunks are asked again. Under the lock of the
/// assembly or on sendQueue.
- (void)restartAssembly:(OCTNgcIncomingAssembly *)assembly
{
    @synchronized (assembly) {
        for (NSUInteger i = 0; i < assembly.received.count; i++) {
            assembly.received[i] = @NO;
        }
        assembly.receivedCount = 0;
        assembly.nackWindow = [OCTLargeFileNackWindow new];
    }
}

/**
 * The BEGIN of the source asked of the file of `assembly`, which comes bound to another member or to none: its bytes
 * come from that source from now on, and those another source sent go (rule 6). A BEGIN of another size, chunk or count
 * of chunks is not of the file that comes. On sendQueue.
 */
- (void)takeSourceBegin:(NSData *)data
             ofAssembly:(OCTNgcIncomingAssembly *)assembly
                 peerId:(uint32_t)peerId
       peerPublicKeyHex:(NSString *)peerPublicKeyHex
               msgIdHex:(NSString *)msgIdHex
{
    const uint64_t totalSize = [self readU64BEFromData:data offset:299];
    const uint32_t chunkPayload = [self readU32BEFromData:data offset:307];
    const uint32_t totalChunks = [self readU32BEFromData:data offset:311];
    OCTGroupFileSources *sources = self.sources;
    const uint32_t groupNumber = assembly.groupNumber;

    @synchronized (assembly) {
        if (assembly.checking || totalSize != assembly.totalSize || chunkPayload != (uint32_t)assembly.chunkPayload
            || totalChunks != (uint32_t)assembly.totalChunks || peerPublicKeyHex.length == 0) {
            OCTLogInfo(@"NGC group file %@: BEGIN from peer %u, its source, of another file or while it is read: "
                       "ignored", OCTNgcShortMsgId(msgIdHex), peerId);
            return;
        }
        if ([sources otherBytesInGroupNumber:groupNumber fileIdHex:msgIdHex thanKeyHex:peerPublicKeyHex]) {
            [self restartAssembly:assembly];
            [sources bytesDroppedInGroupNumber:groupNumber fileIdHex:msgIdHex];
        }
        assembly.originPublicKeyHex = peerPublicKeyHex;
        assembly.originPeerId = peerId;
        assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
        [sources bytesComeInGroupNumber:groupNumber
                              fileIdHex:msgIdHex
                           authorKeyHex:assembly.rowPublicKeyHex
                             fromKeyHex:peerPublicKeyHex
                              bytesHere:assembly.receivedCount > 0];
    }
    assembly.nackRounds = 0;
    OCTLogInfo(@"NGC group file %@: the BEGIN of its source, peer %u: its bytes come from that member",
               OCTNgcShortMsgId(msgIdHex), peerId);
}

/**
 * All the chunks of the file of a row of the history that keeps its author's signature came: the whole is read for its
 * hash off sendQueue, and the file is complete only with the signed one. Bytes with another hash go at once, the member
 * that sent them is not asked for the file again, and the next source is asked (rule 6). On sendQueue.
 */
- (void)checkSourcedAssembly:(OCTNgcIncomingAssembly *)assembly
                 assemblyKey:(NSString *)assemblyKey
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
{
    assembly.checking = YES;
    [self stopNackTimerForAssembly:assembly];
    NSString *partialPath = assembly.partialPath;
    NSData *expected = nil;
    @synchronized (assembly) {
        expected = assembly.signedSha256;
    }
    dispatch_async(self.checkQueue, ^{
        NSData *whole = [OCTLargeFileRules sha256OfFileAtPath:partialPath];
        const BOOL same = expected.length == 32 && [whole isEqualToData:expected];
        dispatch_async(self.sendQueue, ^{
            @synchronized (self.assemblies) {
                if (self.assemblies[assemblyKey] != assembly) {
                    return;
                }
            }
            if (same) {
                [self finishCompleteAssembly:assembly assemblyKey:assemblyKey groupNumber:groupNumber peerId:peerId];
                return;
            }
            NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)assembly.msgId.bytes length:assembly.msgId.length];
            // A part this device cannot read says nothing of its bytes: no member is blamed for it.
            if (! whole) {
                OCTLogWarn(@"NGC group file %@: its whole could not be read; dropped", OCTNgcShortMsgId(msgIdHex));
                [self discardIncomingAssembly:assembly forKey:assemblyKey];
                return;
            }
            NSString *from = [self.sources wrongBytesInGroupNumber:groupNumber fileIdHex:msgIdHex];
            OCTLogWarn(@"NGC group file %@: the whole is not the file its author signed: its bytes go, and %@ is not "
                       "asked for it again", OCTNgcShortMsgId(msgIdHex),
                       from ? [NSString stringWithFormat:@"the member %@", OCTNgcShortMsgId(from)] : @"no member");
            @synchronized (assembly) {
                [self restartAssembly:assembly];
                assembly.originPublicKeyHex = @"";
                assembly.originPeerId = UINT32_MAX;
                assembly.checking = NO;
                assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
            }
            assembly.nackRounds = 0;
            [self startNackTimerForAssembly:assembly assemblyKey:assemblyKey];
            [self askSourceForAssembly:assembly];
        });
    });
}

#pragma mark - KHANDAQ (MED-16) a member's file whose sender left the group (docs/LARGE-FILES.md section 5)

/// Whether the member of `keyHex` is in group `groupNumber` now: by its key toxcore has a peer of theirs
/// (peerIdForPublicKeyBlock, 0 for none) and has confirmed it (peerConfirmedBlock), as the count of the members and the
/// Android app have them. One it lists again while it tries to reach them is not. The sender of a member's file that
/// comes (MED-16) and a source of a row of the history (GRP-28 rule 6) are in the group only so. NO without the first
/// block or without a key; without the second, a peer the first finds is there. On sendQueue.
- (BOOL)isMemberWithKeyHex:(NSString *)keyHex inGroupNumber:(uint32_t)groupNumber
{
    return [self peerIdOfMemberWithKeyHex:keyHex inGroupNumber:groupNumber] != 0;
}

/// KHANDAQ (MED-16): the peer of the member of `keyHex` in group `groupNumber` now, as
/// isMemberWithKeyHex:inGroupNumber: says it is there; 0 for none. On sendQueue.
- (uint32_t)peerIdOfMemberWithKeyHex:(NSString *)keyHex inGroupNumber:(uint32_t)groupNumber
{
    uint32_t (^peerIdBlock)(uint32_t, NSString *) = self.peerIdForPublicKeyBlock;
    BOOL (^confirmedBlock)(uint32_t, uint32_t) = self.peerConfirmedBlock;

    if (! peerIdBlock || keyHex.length == 0) {
        return 0;
    }
    const uint32_t peerId = peerIdBlock(groupNumber, keyHex);
    return (peerId != 0 && (! confirmedBlock || confirmedBlock(groupNumber, peerId))) ? peerId : 0;
}

/// Whether the member that sends the file of `assembly` is in its group now (isMemberWithKeyHex:inGroupNumber:): one
/// toxcore lists again while it tries to reach them is away. Without peerIdForPublicKeyBlock, or without a key, they
/// count as there. On sendQueue.
- (BOOL)isSenderOfAssemblyInGroup:(OCTNgcIncomingAssembly *)assembly
{
    NSString *senderKeyHex = nil;
    @synchronized (assembly) {
        senderKeyHex = assembly.originPublicKeyHex;
    }
    if (! self.peerIdForPublicKeyBlock || senderKeyHex.length == 0) {
        return YES;
    }
    return [self isMemberWithKeyHex:senderKeyHex inGroupNumber:assembly.groupNumber];
}

/// The bytes the file of `assembly` misses: those of its chunks not here, the last one the rest of the file. Any
/// thread.
- (uint64_t)missingBytesOfAssembly:(OCTNgcIncomingAssembly *)assembly
{
    @synchronized (assembly) {
        const int totalChunks = assembly.totalChunks;
        if (totalChunks < 1 || assembly.chunkPayload < 1) {
            return 0;
        }
        const uint64_t payload = (uint64_t)assembly.chunkPayload;
        const uint64_t beforeLast = (uint64_t)(totalChunks - 1) * payload;
        uint64_t here = (uint64_t)MAX(assembly.receivedCount, 0) * payload;
        if ([assembly.received.lastObject boolValue] && assembly.totalSize > beforeLast) {
            here -= payload - MIN(payload, assembly.totalSize - beforeLast);
        }
        return here >= assembly.totalSize ? 0 : assembly.totalSize - here;
    }
}

/// Whether the volume of the part of `assembly` has room for the bytes it misses and max(5 %, 100 MB), as a tap asks of
/// a file (OCTLargeFileRules freeSpaceNeededForSize:); a room the system does not say is room. On sendQueue.
- (BOOL)hasRoomForRestOfAssembly:(OCTNgcIncomingAssembly *)assembly
{
    const uint64_t missingBytes = [self missingBytesOfAssembly:assembly];
    int64_t (^freeBytesBlock)(NSString *) = self.freeBytesBlock;
    const int64_t freeBytes = freeBytesBlock ? freeBytesBlock(assembly.partialPath ?: @"") : -1;
    if (missingBytes == 0 || freeBytes < 0) {
        return YES;
    }
    return (uint64_t)freeBytes >= [OCTLargeFileRules freeSpaceNeededForSize:missingBytes];
}

/// Tells the app that the file of `assembly` waits for its sender (`away`), or no more. On sendQueue.
- (void)tellSenderAway:(BOOL)away ofAssembly:(OCTNgcIncomingAssembly *)assembly
{
    OCTNgcGroupFileTransferIncomingSenderAwayBlock block = self.incomingSenderAwayBlock;
    if (! block || assembly.msgId.length == 0) {
        return;
    }
    uint32_t groupNumber = assembly.groupNumber;
    NSString *senderPublicKeyHex = assembly.rowPublicKeyHex;
    NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
    dispatch_async(dispatch_get_main_queue(), ^{
        block(groupNumber, senderPublicKeyHex, msgIdHex, away);
    });
}

/// The file of `assembly` waits for its sender no more: its rounds count silence again from now, with a new window of
/// requests, and the app hears it. Nothing for one that does not wait. On sendQueue.
- (void)endSenderAwayOfAssembly:(OCTNgcIncomingAssembly *)assembly
{
    if (assembly.senderAwaySinceMs == 0) {
        return;
    }
    assembly.senderAwaySinceMs = 0;
    assembly.roomLookedAtMs = 0;
    assembly.nackRounds = 0;
    @synchronized (assembly) {
        assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
        [assembly.nackWindow progressAtMs:self.nowMsBlock()];
    }
    OCTLogInfo(@"NGC group file %@: it waits for its sender no more",
               OCTNgcShortMsgId([OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length]));
    [self tellSenderAway:NO ofAssembly:assembly];
}

/// A packet of the sender of the file of `assembly` came for it again, a chunk here already or its BEGIN: the round is
/// not silent, and the file waits for them no more. On sendQueue.
- (void)heardSenderOfAssembly:(OCTNgcIncomingAssembly *)assembly
{
    assembly.heardCount++;
    @synchronized (assembly) {
        assembly.lastActivityTime = [NSDate timeIntervalSinceReferenceDate];
    }
    [self endSenderAwayOfAssembly:assembly];
}

/// The file of `assembly` is given up for want of room for the bytes it misses: the app hears it, then its entry ends;
/// it does not say that its sender did not send it. On sendQueue.
- (void)giveUpAssemblyForWantOfRoom:(OCTNgcIncomingAssembly *)assembly assemblyKey:(NSString *)assemblyKey
{
    const uint64_t missingBytes = [self missingBytesOfAssembly:assembly];
    NSString *msgIdHex = [OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length];
    OCTLogInfo(@"NGC group file %@: no room for the %llu bytes it misses: given up", OCTNgcShortMsgId(msgIdHex),
               missingBytes);
    OCTNgcGroupFileTransferIncomingNoRoomBlock noRoomBlock = self.incomingNoRoomBlock;
    if (noRoomBlock && assembly.msgId.length > 0) {
        uint32_t groupNumber = assembly.groupNumber;
        NSString *senderPublicKeyHex = assembly.rowPublicKeyHex;
        NSString *fileName = assembly.displayFilename.length > 0 ? assembly.displayFilename
                                                                  : (assembly.filename ?: @"");
        dispatch_async(dispatch_get_main_queue(), ^{
            noRoomBlock(groupNumber, senderPublicKeyHex, msgIdHex, fileName, missingBytes);
        });
    }
    @synchronized (assembly) {
        assembly.askedByTap = NO;
    }
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender is told, when it is in the group.
    [self tellStopOfAssembly:assembly];
    [self discardIncomingAssembly:assembly forKey:assemblyKey];
}

/**
 * A silent round of the file of `assembly`. While its sender is not in the group it keeps its part and waits, asking
 * nothing and counting no silence: kOCTNgcSenderAwayMaxMs at most, and while the volume has room for what it misses,
 * looked at when the wait starts, each kOCTNgcSenderAwayRoomLookMs and before it asks again. Once they are back it
 * asks for that at once, from its first missing chunk, with a new window of requests. YES when the round ends here. A
 * row of the history asks its sources as before. On sendQueue.
 */
- (BOOL)waitsForSenderOfAssembly:(OCTNgcIncomingAssembly *)assembly assemblyKey:(NSString *)assemblyKey
{
    if ([self isSourcedAssembly:assembly]) {
        return NO;
    }
    NSString *shortId = OCTNgcShortMsgId([OCTTox binToHexString:assembly.msgId.bytes length:assembly.msgId.length]);
    const uint64_t now = self.awayNowMsBlock();

    if ([self isSenderOfAssemblyInGroup:assembly]) {
        if (assembly.senderAwaySinceMs == 0) {
            return NO;
        }
        if (! [self hasRoomForRestOfAssembly:assembly]) {
            [self giveUpAssemblyForWantOfRoom:assembly assemblyKey:assemblyKey];
            return YES;
        }
        [self endSenderAwayOfAssembly:assembly];
        OCTLogInfo(@"NGC group file %@: its sender is back, asking for the %d chunks it misses", shortId,
                   assembly.totalChunks - assembly.receivedCount);
        BOOL asks = NO;
        @synchronized (assembly) {
            asks = [assembly.nackWindow requestAtMs:self.nowMsBlock()];
        }
        if (asks) {
            [self sendWholeFileRequestForAssembly:assembly];
        }
        return YES;
    }

    if (assembly.senderAwaySinceMs == 0) {
        if (! [self hasRoomForRestOfAssembly:assembly]) {
            [self giveUpAssemblyForWantOfRoom:assembly assemblyKey:assemblyKey];
            return YES;
        }
        assembly.senderAwaySinceMs = MAX(now, (uint64_t)1);
        assembly.roomLookedAtMs = assembly.senderAwaySinceMs;
        OCTLogInfo(@"NGC group file %@: its sender is not in the group, %d of %d chunks here: it waits for them",
                   shortId, assembly.receivedCount, assembly.totalChunks);
        [self tellSenderAway:YES ofAssembly:assembly];
        return YES;
    }

    if (now > assembly.senderAwaySinceMs && now - assembly.senderAwaySinceMs >= kOCTNgcSenderAwayMaxMs) {
        OCTLogInfo(@"NGC group file %@: its sender was away for 24 hours: given up", shortId);
        [self discardIncomingAssembly:assembly forKey:assemblyKey];
        return YES;
    }

    if (now > assembly.roomLookedAtMs && now - assembly.roomLookedAtMs >= kOCTNgcSenderAwayRoomLookMs) {
        assembly.roomLookedAtMs = now;
        if (! [self hasRoomForRestOfAssembly:assembly]) {
            [self giveUpAssemblyForWantOfRoom:assembly assemblyKey:assemblyKey];
            return YES;
        }
    }
    return YES;
}

#pragma mark - NACK (selective retransmit)

- (void)startNackTimerForAssembly:(OCTNgcIncomingAssembly *)assembly assemblyKey:(NSString *)assemblyKey
{
    dispatch_source_t timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, self.sendQueue);
    const uint64_t intervalMs = MAX((uint64_t)1, self.nackIntervalMs);
    uint64_t interval = intervalMs * NSEC_PER_MSEC;
    dispatch_source_set_timer(timer, dispatch_time(DISPATCH_TIME_NOW, (int64_t)interval), interval,
                              MIN((uint64_t)500, MAX((uint64_t)1, intervalMs / 5)) * NSEC_PER_MSEC);

    __weak typeof(self) weakSelf = self;
    dispatch_source_set_event_handler(timer, ^{
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        [self nackTickForAssembly:assembly assemblyKey:assemblyKey];
    });

    assembly.lastReceivedCount = -1;
    assembly.nackTimer = timer;
    dispatch_resume(timer);
}

- (void)stopNackTimerForAssembly:(OCTNgcIncomingAssembly *)assembly
{
    dispatch_source_t timer = assembly.nackTimer;
    if (timer) {
        assembly.nackTimer = nil;
        dispatch_source_cancel(timer);
    }
}

- (void)nackTickForAssembly:(OCTNgcIncomingAssembly *)assembly assemblyKey:(NSString *)assemblyKey
{
    BOOL active = NO;
    @synchronized (self.assemblies) {
        active = (self.assemblies[assemblyKey] == assembly);
    }

    if (! active || assembly.receivedCount >= assembly.totalChunks) {
        [self stopNackTimerForAssembly:assembly];
        return;
    }

    // Only ask for re-sends when the transfer has stalled (no new chunk since the last tick), so a
    // normally-progressing transfer is never disturbed.
    // KHANDAQ (MED-16): a packet of its sender that came for it again (heardSenderOfAssembly:) is no silence either.
    BOOL stalled = (assembly.receivedCount == assembly.lastReceivedCount
                    && assembly.heardCount == assembly.lastHeardCount);
    assembly.lastReceivedCount = assembly.receivedCount;
    assembly.lastHeardCount = assembly.heardCount;

    if (! stalled) {
        // KHANDAQ (0.2.56): a chunk came, so the count of silent rounds starts again: an assembly is dropped
        // after kOCTNgcNackMaxRounds silent rounds in a row, as kOCTNgcAssemblyStaleTimeout says. The count
        // never went back to zero, so a sender that paces its chunks for a big group (one every few seconds:
        // the desktop waits up to 40 s) had every file of more than about a dozen chunks dropped half way,
        // and nothing sent it again.
        assembly.nackRounds = 0;
        return;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file whose sender is not in the group waits for them.
    if ([self waitsForSenderOfAssembly:assembly assemblyKey:assemblyKey]) {
        return;
    }

    assembly.nackRounds++;
    if (assembly.nackRounds > kOCTNgcNackMaxRounds) {
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the source of a row of the history
        // sent nothing for a minute: the next is asked. With none left the file is given up, as any file.
        if ([self isSourcedAssembly:assembly] && [self askNextSourceForAssembly:assembly]) {
            return;
        }
        [self stopNackTimerForAssembly:assembly];
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): given up after a minute without a packet of its sender while
        // they are in the group: the members that send it are told (STOP), so that they send it here no more.
        [self tellStopOfAssembly:assembly];
        // KHANDAQ (audit #13): evict the stalled state + partial file. Without this the assembly (its
        // received[] array) and the truncated on-disk file leak for the process lifetime, AND because
        // BEGIN dedups on assemblyKey a later re-broadcast of the same msgId returns early — so the
        // transfer can never recover and the bubble stays stuck 'loading' forever.
        [self discardIncomingAssembly:assembly forKey:assemblyKey];
        return;
    }

    // KHANDAQ (0.2.56, task 14 part 2): a slowly paced transfer is silent at most rounds, and a request goes to the
    // whole group: one file asks at most 24 times in a window of 10 minutes without a new chunk (docs/LARGE-FILES.md
    // section 5). It was 24 in its whole life, so a file of hours ran out of requests and was given up.
    BOOL asks = NO;
    @synchronized (assembly) {
        asks = [assembly.nackWindow requestAtMs:self.nowMsBlock()];
    }
    if (! asks) {
        return;
    }

    [self sendNackForAssembly:assembly];
}

- (void)sendNackForAssembly:(OCTNgcIncomingAssembly *)assembly
{
    // KHANDAQ (GRP-28, rule 6): a file of a row of the history that keeps its author's signature asks its source alone.
    if ([self isSourcedAssembly:assembly]) {
        [self askSourceForAssembly:assembly];
        return;
    }

    NSMutableData *indexData = [NSMutableData data];
    uint32_t count = 0;

    @synchronized (assembly) {
        for (int i = 0; i < assembly.totalChunks && count < kOCTNgcNackMaxIndicesPerPacket; i++) {
            if (! [assembly.received[i] boolValue]) {
                [self appendU32BE:(uint32_t)i toData:indexData];
                count++;
            }
        }
    }

    if (count == 0) {
        return;
    }

    NSMutableData *packet = [NSMutableData data];
    [self appendMagicToData:packet version:assembly.version];
    [packet appendBytes:&(uint8_t){kOCTNgcPktFileRequest} length:1];
    [self appendMsgId:assembly.msgId toData:packet];
    [self appendU32BE:count toData:packet];
    [packet appendData:indexData];

    [self sendPacket:packet groupNumber:assembly.groupNumber error:nil];
}

- (void)handleIncomingRequestWithGroupNumber:(uint32_t)groupNumber
                                      peerId:(uint32_t)peerId
                                        data:(NSData *)data
                                 requestRule:(nullable OCTNgcRequestRule *)requestRule
{
    [self handleIncomingRequestWithGroupNumber:groupNumber
                                        peerId:peerId
                                          data:data
                                  keyOfRequest:nil
                                   requestRule:requestRule];
}

/// A request of `peerId` for a file of ours. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): `keyOfRequest`, for a
/// request that waited for its file to be found, the key of the member that asked as its peer id named it then (empty
/// for none): the file goes to that member or nowhere, whoever the peer id names now. nil for a request as it comes,
/// whose key is read now. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026):
/// `requestRule`, what rule 7 says of the send to that member as the main thread read it; nil when it did not.
- (void)handleIncomingRequestWithGroupNumber:(uint32_t)groupNumber
                                      peerId:(uint32_t)peerId
                                        data:(NSData *)data
                                keyOfRequest:(nullable NSString *)keyOfRequest
                                 requestRule:(nullable OCTNgcRequestRule *)requestRule
{
    if (data.length < 8 + 32 + 4) {
        return;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *msgIdHex = [[OCTTox binToHexString:msgId.bytes length:msgId.length] lowercaseString];

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group the number names now and the member that asks, read
    // in one step: a file is answered only for the group it is kept for, and the whole of it goes to that member only
    // while its peer id still names it. A request that waited for its file keeps the member that asked: the file goes
    // to it or nowhere, whoever its peer id names now.
    NSString *(^chatIdAt)(uint32_t, uint32_t, NSString **) = self.groupChatIdHexBlock;
    NSString *chatIdHex = nil;
    NSString *peerKeyHex = keyOfRequest;
    if (chatIdAt) {
        __autoreleasing NSString *keyNow = nil;
        chatIdHex = chatIdAt(groupNumber, peerId, &keyNow);
        if (! keyOfRequest) {
            peerKeyHex = keyNow;
        }
    }

    OCTNgcSentChunkedFile *context = nil;
    @synchronized (self.sentChunkedFiles) {
        context = self.sentChunkedFiles[msgIdHex];
    }

    // A request under a number that no longer names the group the file is kept for gets nothing. A file kept under a
    // number its group no longer has is found again under the number the group has now; a send of it under the old
    // number ends at its next packet.
    if (context && chatIdAt && (context.groupNumber != groupNumber || ! OCTNgcSameHex(context.chatIdHex, chatIdHex))) {
        if (! OCTNgcSameHex(context.chatIdHex, chatIdHex)) {
            OCTLogInfo(@"NGC group file %@: peer %u asks for it under group %u, not the one it is kept for: dropped",
                       OCTNgcShortMsgId(msgIdHex), peerId, groupNumber);
            return;
        }
        @synchronized (self.sentChunkedFiles) {
            if (self.sentChunkedFiles[msgIdHex] == context) {
                [self.sentChunkedFiles removeObjectForKey:msgIdHex];
            }
        }
        OCTLogInfo(@"NGC group file %@: its group is at number %u now, not %u: it is looked up there",
                   OCTNgcShortMsgId(msgIdHex), groupNumber, context.groupNumber);
        context = nil;
    }

    if (! context) {
        // KHANDAQ (0.2.60): not a file of ours, whose sender answers, or one of ours this transfer no longer holds (a
        // restart, or more than it keeps): the app says, and the request waits for it, with the key of its member.
        [self lookUpSentFileWithGroupNumber:groupNumber
                                      msgId:msgId
                                   msgIdHex:msgIdHex
                                     peerId:peerId
                                 peerKeyHex:peerKeyHex
                                       data:data];
        return;
    }

    // KHANDAQ (task 14, part 2): a REQUEST is answered only in the version of its file (the desktop's
    // Air::LargeFiles::requestServes): one of v1 for a file of v2 is a client of before, which takes none of it.
    if (((const uint8_t *)data.bytes)[6] != context.version) {
        return;
    }

    // KHANDAQ (0.2.57): the count 0 and nothing after it asks for the whole file. Android 0.2.57 asks so when it has the
    // file's message and no assembly of it (no BEGIN came, or the assembly was dropped). It was read here as a request
    // for no chunk, so such a member never got the file from an iPhone.
    if (data.length == kOCTNgcFileRequestHeader && [self readU32BEFromData:data offset:40] == 0) {
        if ([self request:data ofPeerId:peerId groupNumber:groupNumber msgIdHex:msgIdHex peerKeyHex:peerKeyHex
                waitsForItsRule:requestRule]) {
            return;
        }
        [self takeWholeFileRequestOfContext:context
                                   msgIdHex:msgIdHex
                                     peerId:peerId
                                 peerKeyHex:peerKeyHex
                                       rule:requestRule.rule];
        return;
    }

    // Duplicates are free to send and expensive to serve: 256 copies of index 0 used to mean 256
    // full chunk broadcasts. An index set collapses them, and keeps the result ordered, which is
    // also what the receiver's assembler prefers.
    NSIndexSet *wanted = [self chunksWantedByRequest:data totalChunks:context.totalChunks];
    if (wanted.count == 0) {
        return;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the chunks go to the member that asks alone, by its key, as
    // Android and the desktop send them; they went to the whole group. A peer id that names no member as the request is
    // taken gets nothing, as on Android ("no key of the member"), and nothing goes to one member without
    // sendPrivatePacketBlock.
    if (! self.sendPrivatePacketBlock || (chatIdAt && peerKeyHex.length == 0)) {
        OCTLogInfo(@"NGC group file %@: peer %u asks for %lu of its chunks, %@: dropped", OCTNgcShortMsgId(msgIdHex),
                   peerId, (unsigned long)wanted.count,
                   self.sendPrivatePacketBlock ? @"its peer id names no member" : @"nothing here sends to one member");
        return;
    }

    // KHANDAQ (0.2.57): the chunks the member the whole file goes to now asks for go with it, to it alone, lowest first.
    // The chunks the resend has not reached are in it already, and one it sent and the member still lacks goes again.
    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): only while its peer id names the member the whole file goes to:
    // another member at that peer id asks for its own.
    BOOL joinedWholeFile = NO;
    @synchronized (context) {
        if (context.wholeFileUnderWay && context.wholeFilePeerId == peerId
            && (! chatIdAt || OCTNgcSameHex(context.wholeFilePeerKeyHex, peerKeyHex))) {
            [context.wholeFilePending addIndexes:wanted];
            joinedWholeFile = YES;
        }
    }

    if (joinedWholeFile) {
        return;
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): and by what rule 7 says of
    // what goes to that member, read on the main thread first when it was not.
    if ([self request:data ofPeerId:peerId groupNumber:groupNumber msgIdHex:msgIdHex peerKeyHex:peerKeyHex
            waitsForItsRule:requestRule]) {
        return;
    }

    // KHANDAQ (0.2.57): the chunks go at the pace on resendQueue, never on sendQueue, which carries what comes in. A
    // request that comes while they go adds to them: each chunk asked for goes once more, however often it is asked
    // for, and the work a file can make is its count of chunks.
    //
    // No request is dropped for coming soon after another one. The audit of 2026-08-20 allowed one request per member
    // and file in 2 s, when each request had its chunks broadcast again at once. That limit also dropped all packets but
    // the first of a request for more than 256 chunks, which Android 0.2.57 sends together; Android dropped its own
    // limit for that reason. The load stays bounded without it: the requests of a member for a file merge into one set
    // (KHANDAQ, MED-16: of that member, at most the count of chunks of the file), one resend of a file runs at a time,
    // on one queue for all files, and the pace caps what this device sends. One request could already name 256 chunks,
    // more than the pace sends in 2 s.
    BOOL startResend = NO;
    @synchronized (context) {
        startResend = OCTNgcAddMemberResend(context, peerId, peerKeyHex, wanted, requestRule.rule);
    }

    if (startResend) {
        dispatch_async(self.resendQueue, ^{
            [self resendPendingChunksOfContext:context];
        });
    }
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): what rule 7 says of a send of
 * the file the REQUEST `data` names to the member of `peerPublicKeyHex` that asks for it (memberSendRuleBlock), when
 * this transfer holds that file; nil for a file it does not hold, and without the block: such a request reads it once
 * its file is held (request:ofPeerId:groupNumber:msgIdHex:peerKeyHex:waitsForItsRule:). Main thread, where the Realm
 * is.
 */
- (nullable OCTNgcRequestRule *)requestRuleOfData:(NSData *)data
                                      groupNumber:(uint32_t)groupNumber
                                 peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
{
    id<OCTNgcOwnSendRule> (^ruleBlock)(uint32_t, NSString *, NSString *) = self.memberSendRuleBlock;

    if (! ruleBlock || data.length < kOCTNgcFileRequestHeader) {
        return nil;
    }

    NSString *msgIdHex = [[OCTTox binToHexString:(uint8_t *)data.bytes + 8 length:32] lowercaseString];
    @synchronized (self.sentChunkedFiles) {
        if (! self.sentChunkedFiles[msgIdHex]) {
            return nil;
        }
    }

    OCTNgcRequestRule *read = [OCTNgcRequestRule new];
    read.memberKey = peerPublicKeyHex ?: @"";
    read.rule = ruleBlock(groupNumber, msgIdHex, read.memberKey);
    return read;
}

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): on sendQueue: whether the REQUEST
 * `data` of `peerId`, the member of `peerKeyHex`, for the file of ours `msgIdHex` waits for what rule 7 says of what
 * goes to that member (memberSendRuleBlock): when `requestRule` was not read for that member, it is read on the main
 * thread, and the request is handled again here after it, for that member alone. Each queue hands it to the other and
 * goes on: neither waits for the other. NO without the block.
 */
- (BOOL)request:(NSData *)data
           ofPeerId:(uint32_t)peerId
        groupNumber:(uint32_t)groupNumber
           msgIdHex:(NSString *)msgIdHex
         peerKeyHex:(nullable NSString *)peerKeyHex
    waitsForItsRule:(nullable OCTNgcRequestRule *)requestRule
{
    id<OCTNgcOwnSendRule> (^ruleBlock)(uint32_t, NSString *, NSString *) = self.memberSendRuleBlock;

    if (! ruleBlock || (requestRule && OCTNgcSameMemberKey(requestRule.memberKey, peerKeyHex))) {
        return NO;
    }

    NSString *memberKey = peerKeyHex ?: @"";
    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        __strong typeof(weakSelf) self = weakSelf;

        if (! self) {
            return;
        }

        OCTNgcRequestRule *read = [OCTNgcRequestRule new];
        read.memberKey = memberKey;
        read.rule = ruleBlock(groupNumber, msgIdHex, memberKey);
        dispatch_async(self.sendQueue, ^{
            [self handleIncomingRequestWithGroupNumber:groupNumber
                                                peerId:peerId
                                                  data:data
                                          keyOfRequest:memberKey
                                           requestRule:read];
        });
    });
    return YES;
}

#pragma mark - KHANDAQ (0.2.60): files of ours from the app

/// What this transfer keeps of a chunked file it sends: its BEGIN and what the requests of members need of it. KHANDAQ
/// (GRP-24, docs/LARGE-FILES.md section 12): a BEGIN of v1 says `created`, the time of the file's row, so it is the same
/// one whenever it is made; one of v2 says none. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): kept for `chatIdHex`,
/// the group `groupNumber` named as it went or was found.
- (OCTNgcSentChunkedFile *)sentContextOfFileAtPath:(NSString *)filePath
                                       groupNumber:(uint32_t)groupNumber
                                         chatIdHex:(nullable NSString *)chatIdHex
                                             msgId:(NSData *)msgId
                                          fileSize:(uint64_t)fileSize
                                          fileName:(NSString *)fileName
                                           version:(uint8_t)version
                                           created:(uint32_t)created
                                        fileSha256:(NSData *)fileSha256
                                        noticeHash:(NSData *)noticeHash
{
    const int totalChunks = (int)((fileSize + kOCTNgcChunkPayloadMax - 1) / kOCTNgcChunkPayloadMax);

    NSData *beginPacket = nil;
    if (version == kOCTLargeFileVersionV2) {
        // KHANDAQ (task 14, part 2): the BEGIN of v2, byte for byte as every client writes it (OCTLargeFileRules).
        beginPacket = [OCTLargeFileRules beginV2WithMsgId:msgId
                                                     name:fileName
                                                     size:fileSize
                                               fileSha256:fileSha256 ?: [NSData data]
                                               noticeHash:noticeHash ?: [NSData data]
                                                    flags:0];
    }
    else {
        NSMutableData *begin = [NSMutableData dataWithCapacity:kOCTNgcFileBeginHeader];
        [self appendMagicToData:begin];
        [begin appendBytes:&(uint8_t){kOCTNgcPktFileBegin} length:1];
        [self appendMsgId:msgId toData:begin];
        [self appendU32BE:created toData:begin];
        [self appendFilename:fileName toData:begin];
        [self appendU64BE:fileSize toData:begin];
        [self appendU32BE:(uint32_t)kOCTNgcChunkPayloadMax toData:begin];
        [self appendU32BE:(uint32_t)totalChunks toData:begin];
        // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): a photo or a video of ours carries the tail made
        // from its picture, once, and kept for every BEGIN of it after; a file carries none. KHANDAQ (task 47): a
        // circle's, by its id, says its tag's length and side, with its cover as its poster.
        NSData *tail = [OCTBeginTail oursForPath:filePath];
        if (tail == nil) {
            tail = [OCTBeginTail tailOfFileAtPath:filePath name:fileName fileId:msgId] ?: [NSData data];
            [OCTBeginTail keepOurs:tail path:filePath];
        }
        [begin appendData:tail];
        beginPacket = begin;
    }

    OCTNgcSentChunkedFile *context = [OCTNgcSentChunkedFile new];
    context.filePath = filePath;
    context.msgId = msgId;
    context.fileSize = fileSize;
    context.totalChunks = totalChunks;
    context.groupNumber = groupNumber;
    context.chatIdHex = chatIdHex;
    context.beginPacket = beginPacket;
    context.version = version == kOCTLargeFileVersionV2 ? kOCTLargeFileVersionV2 : kOCTLargeFileVersionV1;
    return context;
}

- (void)keepSentContext:(OCTNgcSentChunkedFile *)context msgIdHex:(NSString *)msgIdHex
{
    @synchronized (self.sentChunkedFiles) {
        self.sentChunkedFiles[msgIdHex.lowercaseString] = context;
        while (self.sentChunkedFiles.count > 24) {
            [self.sentChunkedFiles removeObjectForKey:self.sentChunkedFiles.allKeys.firstObject];
        }
    }
}

/// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 of `offer`, the 01 11 or the BEGIN of
/// a file of ours (ownFileSignatureBlock); nil for none. Its read of the file stops once the file is cancelled.
- (nullable NSData *)ownFileSignatureOfOffer:(NSData *)offer
                                    filePath:(NSString *)filePath
                                 groupNumber:(uint32_t)groupNumber
                                    msgIdHex:(NSString *)msgIdHex
{
    NSData *_Nullable (^sign)(uint32_t, NSString *, NSString *, NSData *, BOOL (^)(void)) = self.ownFileSignatureBlock;

    if (! sign || offer.length == 0 || msgIdHex.length == 0) {
        return nil;
    }

    __weak typeof(self) weakSelf = self;
    return sign(groupNumber, msgIdHex, filePath ?: @"", offer, ^BOOL {
        __strong typeof(weakSelf) self = weakSelf;
        return ! self || [self isSendCancelledForMsgIdHex:msgIdHex];
    });
}

/// KHANDAQ (GRP-28, rule 2): the 02 52 of the BEGIN of `context`, made once and kept with it; nil for a file of v2, and
/// when none is made. On the queues that send.
- (nullable NSData *)signatureOfSentContext:(OCTNgcSentChunkedFile *)context msgIdHex:(NSString *)msgIdHex
{
    if (context.version != kOCTLargeFileVersionV1) {
        return nil;
    }

    @synchronized (context) {
        if (context.signaturePacket) {
            return context.signaturePacket;
        }
    }

    NSData *signature = [self ownFileSignatureOfOffer:context.beginPacket
                                             filePath:context.filePath
                                          groupNumber:context.groupNumber
                                             msgIdHex:msgIdHex];
    if (signature) {
        @synchronized (context) {
            context.signaturePacket = signature;
        }
    }
    return signature;
}

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, One way a file): with captionFieldsSendOn, the way of the caption of the
/// file of ours of `context`, taken by its first BEGIN to go (ownCaptionWayBlock), `alone` where rule 7 decides for it
/// as it goes: its BEGIN, as the way says, kept as beginPacket, and its 02 52 made of it again. YES once taken, by this
/// BEGIN or one before it; and with the switch off or without the block, as before. NO when no BEGIN goes: the next
/// takes the way again. On the queues that send, never on the main thread.
- (BOOL)takeCaptionWayOfContext:(OCTNgcSentChunkedFile *)context msgIdHex:(NSString *)msgIdHex alone:(BOOL)alone
{
    if (! self.captionFieldsSendOn) {
        return YES;
    }
    NSData *begin = nil;
    @synchronized (context) {
        if (context.captionWayTaken) {
            return YES;
        }
        begin = context.beginPacket;
    }
    NSData *_Nullable (^way)(uint32_t, NSString *, NSData *, NSString *, BOOL) = self.ownCaptionWayBlock;
    if (! way || begin.length == 0) {
        return YES;
    }

    NSData *taken = way(context.groupNumber, msgIdHex, begin, context.filePath ?: @"", alone);
    @synchronized (context) {
        if (context.captionWayTaken) {
            return YES;
        }
        if (taken.length == 0) {
            context.captionWayRefused = YES;
        }
        else {
            context.captionWayTaken = YES;
            if (! [taken isEqualToData:begin]) {
                context.beginPacket = taken;
                context.signaturePacket = nil;
            }
        }
    }
    if (taken.length == 0) {
        OCTLogInfo(@"NGC group file %@: no way of its caption: its BEGIN does not go", OCTNgcShortMsgId(msgIdHex));
        return NO;
    }
    return YES;
}

/// A request of `peerId` for `msgIdHex`, a file this transfer does not hold: whether to ask the app (Ask), to wait for
/// the answer it is asked for already (Wait: the request waits with it), or to drop it (a file not ours, lately). It
/// waits with `peerKeyHex`, the key of the member that asked (MED-16).
- (OCTNgcSentFileLookupStep)sentFileLookupStepForMsgIdHex:(NSString *)msgIdHex
                                                   peerId:(uint32_t)peerId
                                               peerKeyHex:(nullable NSString *)peerKeyHex
                                                     data:(NSData *)data
                                                    nowMs:(uint64_t)nowMs
{
    NSArray *request = @[@(peerId), data, peerKeyHex ?: @""];

    @synchronized (self.sentFileLookups) {
        OCTNgcSentFileLookup *lookup = self.sentFileLookups[msgIdHex];

        if (lookup) {
            if (lookup.asked && nowMs - lookup.sinceMs < kOCTNgcSentFileLookupAnswerWaitMs) {
                // The newest request of each member waits: it names what that member misses now.
                for (NSUInteger i = 0; i < lookup.requests.count; i++) {
                    if ([lookup.requests[i][0] unsignedIntValue] == peerId) {
                        lookup.requests[i] = request;
                        return OCTNgcSentFileLookupStepWait;
                    }
                }
                if (lookup.requests.count < kOCTNgcSentFileLookupMaxRequests) {
                    [lookup.requests addObject:request];
                }
                return OCTNgcSentFileLookupStepWait;
            }
            if (! lookup.asked && nowMs - lookup.sinceMs < kOCTNgcSentFileLookupNotOursMs) {
                return OCTNgcSentFileLookupStepDrop;
            }
            [self.sentFileLookups removeObjectForKey:msgIdHex];
        }

        while (self.sentFileLookups.count >= kOCTNgcSentFileLookupMaxKept) {
            NSString *oldestKey = nil;
            uint64_t oldestOrder = UINT64_MAX;
            for (NSString *key in self.sentFileLookups) {
                if (self.sentFileLookups[key].order < oldestOrder) {
                    oldestOrder = self.sentFileLookups[key].order;
                    oldestKey = key;
                }
            }
            [self.sentFileLookups removeObjectForKey:oldestKey];
        }

        lookup = [OCTNgcSentFileLookup new];
        lookup.asked = YES;
        lookup.sinceMs = nowMs;
        lookup.order = ++self.sentFileLookupsMade;
        lookup.requests = [NSMutableArray arrayWithObject:request];
        self.sentFileLookups[msgIdHex] = lookup;
        return OCTNgcSentFileLookupStepAsk;
    }
}

/// The app found `msgIdHex` ours: the requests that waited for it, each a peer id, its packet and the key of its
/// member.
- (NSArray<NSArray *> *)takeSentFileLookupRequestsForMsgIdHex:(NSString *)msgIdHex
{
    @synchronized (self.sentFileLookups) {
        NSArray<NSArray *> *requests = [self.sentFileLookups[msgIdHex].requests copy] ?: @[];
        [self.sentFileLookups removeObjectForKey:msgIdHex];
        return requests;
    }
}

/// The app keeps no file of ours with `msgIdHex` that may go again: its requests go, and it is dropped a while.
- (void)forgetSentFileLookupForMsgIdHex:(NSString *)msgIdHex nowMs:(uint64_t)nowMs
{
    @synchronized (self.sentFileLookups) {
        OCTNgcSentFileLookup *lookup = self.sentFileLookups[msgIdHex];
        lookup.asked = NO;
        lookup.sinceMs = nowMs;
        [lookup.requests removeAllObjects];
    }
}

/// On sendQueue: a request for a file this transfer does not hold asks the app, on the main thread where the Realm
/// lives, whether it is ours; the answer comes back here (restoreSentFileAtPath:...).
- (void)lookUpSentFileWithGroupNumber:(uint32_t)groupNumber
                                msgId:(NSData *)msgId
                             msgIdHex:(NSString *)msgIdHex
                               peerId:(uint32_t)peerId
                           peerKeyHex:(nullable NSString *)peerKeyHex
                                 data:(NSData *)data
{
    void (^lookupBlock)(uint32_t, NSString *, void (^)(NSString *)) = self.sentFileLookupBlock;
    NSTimeInterval (^timeBlock)(uint32_t, NSString *) = self.sentFileTimeBlock;

    if (! lookupBlock || [self isSendCancelledForMsgIdHex:msgIdHex]) {
        return;
    }

    if ([self sentFileLookupStepForMsgIdHex:msgIdHex
                                     peerId:peerId
                                 peerKeyHex:peerKeyHex
                                       data:data
                                      nowMs:self.nowMsBlock()] != OCTNgcSentFileLookupStepAsk) {
        return;
    }

    NSString *(^chatIdAt)(uint32_t, uint32_t, NSString **) = self.groupChatIdHexBlock;
    __weak typeof(self) weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group the number names as the file is found, which it is
        // kept for; a number that names none now (a group this device leaves or deletes too) finds nothing, and its
        // requests go.
        NSString *chatIdHex = chatIdAt ? chatIdAt(groupNumber, 0, NULL) : nil;
        if (chatIdAt && chatIdHex.length == 0) {
            __strong typeof(weakSelf) self = weakSelf;
            [self takeSentFileLookupRequestsForMsgIdHex:msgIdHex];
            OCTLogInfo(@"NGC group file %@: group %u is not at its number: not looked up", OCTNgcShortMsgId(msgIdHex),
                       groupNumber);
            return;
        }
        // KHANDAQ (GRP-24): asked here, on the main thread, where the Realm lives.
        const NSTimeInterval sentAt = timeBlock ? timeBlock(groupNumber, msgIdHex) : 0;
        lookupBlock(groupNumber, msgIdHex, ^(NSString *filePath) {
            __strong typeof(weakSelf) self = weakSelf;

            if (! self) {
                return;
            }

            dispatch_async(self.sendQueue, ^{
                [self restoreSentFileAtPath:filePath
                                groupNumber:groupNumber
                                  chatIdHex:chatIdHex
                                      msgId:msgId
                                   msgIdHex:msgIdHex
                                    created:[OCTLargeFileRules createdOfSentMs:(int64_t)(sentAt * 1000.0)]];
            });
        });
    });
}

/// On sendQueue: the answer of the app. A file of ours is kept again, as when it went, and the requests that waited
/// for it are answered. KHANDAQ (GRP-24): `created` is the time its row is dated by, which its BEGIN says again.
- (void)restoreSentFileAtPath:(nullable NSString *)filePath
                  groupNumber:(uint32_t)groupNumber
                    chatIdHex:(nullable NSString *)chatIdHex
                        msgId:(NSData *)msgId
                     msgIdHex:(NSString *)msgIdHex
                      created:(uint32_t)created
{
    NSDictionary *attributes = filePath.length > 0
                               ? [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:nil]
                               : nil;
    const uint64_t fileSize = [attributes[NSFileSize] unsignedLongLongValue];
    // KHANDAQ (task 14, part 2): in the version it went in; one over 200 MiB only while v2 sending is on.
    const uint8_t version = [OCTLargeFileRules sendVersionOfSize:fileSize v2SendOn:self.v2SendOn];

    // KHANDAQ (X-5): a file of one packet too, which goes again as a BEGIN and its one chunk (it was refused here: the
    // tap of a member in Khandaq Community, where nothing comes by itself, brought nothing of it).
    if (! attributes || version == 0 || fileSize == 0
        || [self isSendCancelledForMsgIdHex:msgIdHex]) {
        [self forgetSentFileLookupForMsgIdHex:msgIdHex nowMs:self.nowMsBlock()];
        return;
    }

    BOOL held = NO;
    @synchronized (self.sentChunkedFiles) {
        held = self.sentChunkedFiles[msgIdHex] != nil;
    }

    if (held || version == kOCTLargeFileVersionV1) {
        [self keepRestoredFileAtPath:filePath groupNumber:groupNumber chatIdHex:chatIdHex msgId:msgId
                            msgIdHex:msgIdHex fileSize:fileSize version:version created:created fileSha256:nil
                          noticeHash:nil];
        return;
    }

    // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): one of v2 is read again for its hash, on checkQueue, off
    // the queue of the packets, and its notice is named as the app words it now (Android's fallbackNotice); the
    // requests wait for the hash.
    NSString *fileName = [filePath lastPathComponent];
    __weak typeof(self) weakSelf = self;
    dispatch_async(self.checkQueue, ^{
        __strong typeof(weakSelf) self = weakSelf;
        if (! self) {
            return;
        }
        NSString *noticeText = [self largeFileNoticeTextOfFileName:fileName fileSize:fileSize msgIdHex:msgIdHex];
        NSData *fileSha256 = noticeText.length == 0 ? nil : [OCTLargeFileRules sha256OfFileAtPath:filePath stop:^BOOL {
            __strong typeof(weakSelf) self = weakSelf;
            return ! self || [self isSendCancelledForMsgIdHex:msgIdHex];
        }];
        dispatch_async(self.sendQueue, ^{
            if (fileSha256.length != 32 || [self isSendCancelledForMsgIdHex:msgIdHex]) {
                [self forgetSentFileLookupForMsgIdHex:msgIdHex nowMs:self.nowMsBlock()];
                return;
            }
            [self keepRestoredFileAtPath:filePath
                             groupNumber:groupNumber
                               chatIdHex:chatIdHex
                                   msgId:msgId
                                msgIdHex:msgIdHex
                                fileSize:fileSize
                                 version:version
                                 created:created
                              fileSha256:fileSha256
                              noticeHash:[OCTLargeFileRules noticeHashOfText:noticeText]];
        });
    });
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 56): the notice for old members of our file `msgIdHex` as the
/// app words it (largeFileNoticeTextBlock), opening with the block of the topic that the id names (12.4 rule 14), as a
/// text of ours in a topic does: its BEGIN names the hash of that, as it goes and as it is made again after a restart.
/// A file of General has the words alone; nil for none.
- (nullable NSString *)largeFileNoticeTextOfFileName:(NSString *)fileName
                                            fileSize:(uint64_t)fileSize
                                            msgIdHex:(NSString *)msgIdHex
{
    NSString *(^words)(NSString *, uint64_t) = self.largeFileNoticeTextBlock;
    NSString *text = words ? words(fileName, fileSize) : nil;
    NSString *topic = [OCTForumTopicRules fileTopicOfId:msgIdHex inGroup:YES];
    if (text.length == 0 || topic == nil) {
        return text;
    }
    return [OCTForumTopicRules writeBlockOfTopic:topic text:text] ?: text;
}

/// On sendQueue: a file of ours from the app kept again, as when it went, and the requests that waited for it answered.
- (void)keepRestoredFileAtPath:(NSString *)filePath
                   groupNumber:(uint32_t)groupNumber
                     chatIdHex:(nullable NSString *)chatIdHex
                         msgId:(NSData *)msgId
                      msgIdHex:(NSString *)msgIdHex
                      fileSize:(uint64_t)fileSize
                       version:(uint8_t)version
                       created:(uint32_t)created
                    fileSha256:(NSData *)fileSha256
                    noticeHash:(NSData *)noticeHash
{
    NSArray<NSArray *> *requests = [self takeSentFileLookupRequestsForMsgIdHex:msgIdHex];
    BOOL held = NO;
    @synchronized (self.sentChunkedFiles) {
        held = self.sentChunkedFiles[msgIdHex] != nil;
    }

    if (! held) {
        // As this device named it when it went (sendFileAtPath: takes the name of the file it sends).
        OCTNgcSentChunkedFile *context = [self sentContextOfFileAtPath:filePath
                                                           groupNumber:groupNumber
                                                             chatIdHex:chatIdHex
                                                                 msgId:msgId
                                                              fileSize:fileSize
                                                              fileName:[filePath lastPathComponent]
                                                               version:version
                                                               created:created
                                                            fileSha256:fileSha256
                                                            noticeHash:noticeHash];
        [self keepSentContext:context msgIdHex:msgIdHex];
        OCTLogInfo(@"NGC group file %@ is ours, from the app: the members that ask for it get it again",
                   OCTNgcShortMsgId(msgIdHex));
    }

    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): each reads what rule 7 says of
    // what goes to its member first, on the main thread
    // (request:ofPeerId:groupNumber:msgIdHex:peerKeyHex:waitsForItsRule:).
    for (NSArray *request in requests) {
        [self handleIncomingRequestWithGroupNumber:groupNumber
                                            peerId:[request[0] unsignedIntValue]
                                              data:request[1]
                                      keyOfRequest:request[2]
                                       requestRule:nil];
    }
}

+ (BOOL)sentFileAtPath:(NSString *)filePath servableWithSize:(uint64_t)fileSize sentAt:(NSTimeInterval)sentAt
{
    BOOL isDirectory = NO;

    if (filePath.length == 0 || fileSize == 0 || sentAt <= 0
        || ! [[NSFileManager defaultManager] fileExistsAtPath:filePath isDirectory:&isDirectory] || isDirectory) {
        return NO;
    }

    NSDictionary *attributes = [[NSFileManager defaultManager] attributesOfItemAtPath:filePath error:nil];
    NSDate *modified = attributes[NSFileModificationDate];

    return [attributes[NSFileSize] unsignedLongLongValue] == fileSize && modified != nil
           && modified.timeIntervalSince1970 <= sentAt + kOCTNgcSentFileModifiedSlack;
}

/**
 * KHANDAQ (0.2.57): the chunks a request asks for, of a file of `totalChunks` chunks; empty for a request of no form
 * known here. After the magic, the type and the msg id come one of two forms:
 * - a list, as this client sends it (sendNackForAssembly): a count n of 1 to kOCTNgcNackMaxIndicesPerPacket (u32),
 *   then n chunk indices (u32 each);
 * - a bitmap, as Android sends it: the file's count of chunks (u32), then (count + 7) / 8 bytes, the bit i & 7 of
 *   byte i >> 3 set when chunk i is missing.
 * A bitmap of n chunks is (n + 7) / 8 bytes, never 4 n, so the two never read as each other. Android's request was
 * dropped here as a list too short for its count: an iPhone never sent the chunks an Android member missed. The request
 * for the whole file, the count 0 and nothing after it, asks for no chunk here: it is served apart
 * (takeWholeFileRequestOfContext:msgIdHex:peerId:).
 */
- (NSIndexSet *)chunksWantedByRequest:(NSData *)data totalChunks:(int)totalChunks
{
    NSMutableIndexSet *wanted = [NSMutableIndexSet indexSet];

    if (data.length < kOCTNgcFileRequestHeader || totalChunks < 1) {
        return wanted;
    }

    const uint32_t count = [self readU32BEFromData:data offset:40];

    if (count >= 1 && count <= kOCTNgcNackMaxIndicesPerPacket && data.length >= kOCTNgcFileRequestHeader + (NSUInteger)count * 4) {
        for (uint32_t i = 0; i < count; i++) {
            uint32_t idx = [self readU32BEFromData:data offset:(kOCTNgcFileRequestHeader + i * 4)];
            if (idx < (uint32_t)totalChunks) {
                [wanted addIndex:(NSUInteger)idx];
            }
        }
        return wanted;
    }

    if (count != (uint32_t)totalChunks || data.length < kOCTNgcFileRequestHeader + ((NSUInteger)count + 7) / 8) {
        return wanted;
    }

    const uint8_t *bitmap = (const uint8_t *)data.bytes + kOCTNgcFileRequestHeader;
    for (uint32_t i = 0; i < count; i++) {
        if (bitmap[i >> 3] & (1u << (i & 7))) {
            [wanted addIndex:(NSUInteger)i];
        }
    }

    return wanted;
}

/**
 * KHANDAQ (0.2.57): the chunks of `context` members asked for again, lowest first, at the pace, until none is left.
 * On resendQueue. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): each to the member that asked for it alone, by its
 * key (memberResends), the members in turn, a chunk each. What goes to a member ends at its STOP
 * (handleIncomingStopWithGroupNumber:...) and at the first packet that does not go to it: its peer id names another
 * member or none, or toxcore did not take the packet (it asks again while it lacks them). They went to the whole group,
 * and ended once each member they went to stopped the file.
 */
- (void)resendPendingChunksOfContext:(OCTNgcSentChunkedFile *)context
{
    // KHANDAQ (audit 2026-08-20): a cancelled send must stay cancelled. A peer asking for chunks of
    // a transfer the user has stopped would otherwise resurrect it — the same rule Android enforces
    // before servicing a resend. Checked again before each chunk, and while one waits for the pace.
    NSString *msgIdHex = [[OCTTox binToHexString:context.msgId.bytes length:context.msgId.length] lowercaseString];
    NSFileHandle *handle = nil;

    while (YES) {
        NSUInteger chunkIndex = NSNotFound;
        uint32_t peerId = 0;
        OCTNgcMemberResend *member = nil;
        @synchronized (context) {
            if (context.uploadUnderWay) {
                OCTNgcTrimMemberResends(context, context.chunksHandedOver);
            }
            if (! [self isSendCancelledForMsgIdHex:msgIdHex]) {
                member = OCTNgcTakeMemberResend(context, &chunkIndex, &peerId);
            }

            if (! member) {
                OCTNgcDropMemberResends(context);
                context.resendUnderWay = NO;
                break;
            }
        }

        if (! handle) {
            handle = [NSFileHandle fileHandleForReadingAtPath:context.filePath];
        }
        if (! handle) {
            // The file is gone: nothing of it can go again.
            @synchronized (context) {
                OCTNgcDropMemberResends(context);
                context.resendUnderWay = NO;
            }
            break;
        }

        NSData *chunkPacket = [self chunkPacketOfContext:context index:chunkIndex handle:handle];
        if (! chunkPacket) {
            continue;
        }

        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): and as the rule of its
        // requests says, asked as the pace lets it go.
        id<OCTNgcOwnSendRule> rule = nil;
        @synchronized (context) {
            rule = member.rule;
        }
        if ([self sendPacedPacket:chunkPacket
                      groupNumber:context.groupNumber
                        chatIdHex:context.chatIdHex
                         toPeerId:peerId
                       peerKeyHex:member.peerKeyHex
                         msgIdHex:msgIdHex
                             goes:[self goesOfRule:rule toMemberKey:member.peerKeyHex
                                       groupNumber:context.groupNumber]]) {
            continue;
        }

        // The packet did not go to that member: nothing more goes to it alone until it asks again. What a member of
        // another key at its peer id asked for meanwhile is its own, and goes on.
        @synchronized (context) {
            if (context.memberResends[@(peerId)] == member) {
                OCTNgcDropMemberResend(context, @(peerId));
            }
        }

        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): once its number no longer names the group of the file,
        // nothing of what was asked goes: a member that asks under the number the group has then finds it again.
        const BOOL atItsNumber = [self groupNumber:context.groupNumber
                                    namesChatIdHex:context.chatIdHex
                                            peerId:0
                                        peerKeyHex:nil
                                             alone:NO];
        if (! atItsNumber) {
            @synchronized (context) {
                OCTNgcDropMemberResends(context);
                context.resendUnderWay = NO;
            }
            OCTLogInfo(@"NGC group file %@: group %u is not at its number: what was asked of it again does not go",
                       OCTNgcShortMsgId(msgIdHex), context.groupNumber);
            break;
        }
    }

    [handle closeFile];
}

/// The packet of chunk `chunkIndex` of the file of `context`, read with `handle`; nil when the file has no such chunk
/// (any more).
- (NSData *)chunkPacketOfContext:(OCTNgcSentChunkedFile *)context index:(NSUInteger)chunkIndex handle:(NSFileHandle *)handle
{
    return [self chunkPacketOfMsgId:context.msgId
                            version:context.version
                           fileSize:context.fileSize
                              index:chunkIndex
                             handle:handle];
}

/// The packet of chunk `chunkIndex` of the file `msgId` of `fileSize` bytes in `version`, read with `handle`; nil when
/// the file has no such chunk (any more).
- (NSData *)chunkPacketOfMsgId:(NSData *)msgId
                       version:(uint8_t)version
                      fileSize:(uint64_t)fileSize
                         index:(NSUInteger)chunkIndex
                        handle:(NSFileHandle *)handle
{
    const uint64_t offset = (uint64_t)chunkIndex * (uint64_t)kOCTNgcChunkPayloadMax;
    if (offset >= fileSize) {
        return nil;
    }

    NSUInteger toRead = (NSUInteger)MIN((uint64_t)kOCTNgcChunkPayloadMax, fileSize - offset);
    [handle seekToFileOffset:offset];
    NSData *payload = [handle readDataOfLength:toRead];

    if (payload.length != toRead) {
        return nil;
    }

    NSMutableData *chunkPacket = [NSMutableData dataWithCapacity:kOCTNgcFileChunkHeader + payload.length];
    [self appendMagicToData:chunkPacket version:version];
    [chunkPacket appendBytes:&(uint8_t){kOCTNgcPktFileChunk} length:1];
    [self appendMsgId:msgId toData:chunkPacket];
    [self appendU32BE:(uint32_t)chunkIndex toData:chunkPacket];
    [self appendU32BE:(uint32_t)payload.length toData:chunkPacket];
    [chunkPacket appendData:payload];
    return chunkPacket;
}

/**
 * KHANDAQ (0.2.57): the request of the member `peerId` for the whole file of `context`. It is taken unless the whole
 * file goes to a member already (one such resend of a file at a time), or a request of this member for it was taken
 * less than kOCTNgcWholeFileRequestThrottleMs ago: Android serves this request so (RESEND_SERVICE_THROTTLE_MS), and
 * asks again every few seconds while it still lacks the file. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the
 * member is `peerKeyHex`, read with the group (groupChatIdHexBlock): the whole file goes only while its peer id still
 * names that member. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): and while
 * `rule`, asked before each packet, lets it go to that member (memberSendRuleBlock); nil for none.
 */
- (void)takeWholeFileRequestOfContext:(OCTNgcSentChunkedFile *)context
                             msgIdHex:(NSString *)msgIdHex
                               peerId:(uint32_t)peerId
                           peerKeyHex:(nullable NSString *)peerKeyHex
                                 rule:(nullable id<OCTNgcOwnSendRule>)rule
{
    NSString *file = OCTNgcShortMsgId(msgIdHex);
    NSString *refusal = nil;

    if (! self.sendPrivatePacketBlock) {
        refusal = @"nothing here sends to one member";
    }
    else if ([self isSendCancelledForMsgIdHex:msgIdHex]) {
        refusal = @"its send was cancelled";
    }
    else {
        refusal = [self startWholeFileOfContext:context
                                      forPeerId:peerId
                                     peerKeyHex:peerKeyHex
                                           rule:rule
                                           atMs:self.nowMsBlock()];
    }

    if (refusal) {
        OCTLogInfo(@"NGC group file: peer %u asks for the whole of %@, %@: dropped", peerId, file, refusal);
        return;
    }

    OCTLogInfo(@"NGC group file: peer %u asks for the whole of %@ (%d chunks): it goes to that peer alone",
               peerId, file, context.totalChunks);
    dispatch_async(self.wholeFileQueue, ^{
        [self sendWholeFileOfContext:context msgIdHex:msgIdHex];
    });
}

/// KHANDAQ (0.2.57): marks the whole file of `context` as going to `peerId`, the member of `peerKeyHex`, and returns
/// nil; or, when it may not go now, returns why. KHANDAQ (GRP-28, rule 7, 29.12.2026): by `rule`, for its send to take.
- (NSString *)startWholeFileOfContext:(OCTNgcSentChunkedFile *)context
                            forPeerId:(uint32_t)peerId
                           peerKeyHex:(nullable NSString *)peerKeyHex
                                 rule:(nullable id<OCTNgcOwnSendRule>)rule
                                 atMs:(uint64_t)nowMs
{
    @synchronized (context) {
        if (context.wholeFileUnderWay) {
            return [NSString stringWithFormat:@"it goes to peer %u now", context.wholeFilePeerId];
        }

        NSNumber *takenAt = context.wholeFileTakenAtMs[@(peerId)];
        const uint64_t since = (takenAt && nowMs > takenAt.unsignedLongLongValue) ? nowMs - takenAt.unsignedLongLongValue : 0;

        if (takenAt && since < kOCTNgcWholeFileRequestThrottleMs) {
            return [NSString stringWithFormat:@"its request before was taken %llu ms ago", since];
        }

        if (! context.wholeFileTakenAtMs) {
            context.wholeFileTakenAtMs = [NSMutableDictionary new];
        }

        // The requests taken longer ago than the throttle hold nothing back now.
        for (NSNumber *member in context.wholeFileTakenAtMs.allKeys) {
            const uint64_t at = context.wholeFileTakenAtMs[member].unsignedLongLongValue;
            if (nowMs > at && nowMs - at >= kOCTNgcWholeFileRequestThrottleMs) {
                [context.wholeFileTakenAtMs removeObjectForKey:member];
            }
        }

        context.wholeFileTakenAtMs[@(peerId)] = @(nowMs);
        context.wholeFileUnderWay = YES;
        context.wholeFilePeerId = peerId;
        context.wholeFilePeerKeyHex = peerKeyHex;
        context.wholeFileRule = rule;
        context.wholeFilePending = [NSMutableIndexSet indexSetWithIndexesInRange:NSMakeRange(0, (NSUInteger)context.totalChunks)];
        return nil;
    }
}

/**
 * KHANDAQ (0.2.57): the whole file of `context` to the member that asked for it (wholeFilePeerId), alone: its BEGIN,
 * then its chunks lowest first, with those the member's requests add meanwhile, at the pace. A chunk the file's own
 * upload has not reached is left to the upload, as for any request. It stops at a cancel and at the first packet that
 * does not go (the member left, or toxcore holds too much for it already): the member asks again while it lacks the
 * file. On wholeFileQueue. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): and at
 * the first packet the rule of its request (wholeFileRule) no longer lets go to that member.
 */
- (void)sendWholeFileOfContext:(OCTNgcSentChunkedFile *)context msgIdHex:(NSString *)msgIdHex
{
    uint32_t peerId = 0;
    NSString *peerKeyHex = nil;
    id<OCTNgcOwnSendRule> rule = nil;
    @synchronized (context) {
        peerId = context.wholeFilePeerId;
        peerKeyHex = context.wholeFilePeerKeyHex;
        rule = context.wholeFileRule;
        context.wholeFileRule = nil;
    }
    NSString *chatIdHex = context.chatIdHex;
    BOOL (^goes)(void) = [self goesOfRule:rule toMemberKey:peerKeyHex groupNumber:context.groupNumber];

    NSUInteger chunksSent = 0;
    NSFileHandle *handle = nil;
    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 2): the 02 52 of its BEGIN, made once, right
    // after the BEGIN to that member alone too. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): with the switch on, its
    // BEGIN as the way of its caption says, taken right before it goes when no BEGIN of the file took it, alone where
    // rule 7 decides for the file now; with no way nothing goes, and the member asks again.
    const BOOL decides = self.captionFieldsSendOn && rule != nil
                         && [rule decidesInPrivateGroup:[self groupReadsPrivateOfGroupNumber:context.groupNumber]];
    const BOOL taken = context.beginPacket.length > 0
                       && [self takeCaptionWayOfContext:context msgIdHex:msgIdHex alone:decides];
    NSData *signature = taken ? [self signatureOfSentContext:context msgIdHex:msgIdHex] : nil;
    BOOL stopped = ! taken ||
                   ! [self sendPacedPacket:context.beginPacket
                               groupNumber:context.groupNumber
                                 chatIdHex:chatIdHex
                                  toPeerId:peerId
                                peerKeyHex:peerKeyHex
                                  msgIdHex:msgIdHex
                                      goes:goes];

    if (! stopped && signature) {
        [self sendPacedPacket:signature
                  groupNumber:context.groupNumber
                    chatIdHex:chatIdHex
                     toPeerId:peerId
                   peerKeyHex:peerKeyHex
                     msgIdHex:msgIdHex
                         goes:goes];
    }

    void (^privateOfferSent)(uint32_t, uint32_t, NSString *) = self.privateOfferSentBlock;
    if (! stopped && privateOfferSent) {
        privateOfferSent(context.groupNumber, peerId, msgIdHex);
    }

    while (! stopped) {
        NSUInteger chunkIndex = NSNotFound;
        @synchronized (context) {
            if (context.uploadUnderWay) {
                const NSUInteger handedOver = context.chunksHandedOver;
                [context.wholeFilePending removeIndexesInRange:NSMakeRange(handedOver, NSUIntegerMax - handedOver)];
            }
            chunkIndex = context.wholeFilePending.firstIndex;

            // In the same step as the check: a request of the member that comes after this goes the usual way.
            if (chunkIndex == NSNotFound) {
                context.wholeFileUnderWay = NO;
                break;
            }

            [context.wholeFilePending removeIndex:chunkIndex];
        }

        if (! handle) {
            handle = [NSFileHandle fileHandleForReadingAtPath:context.filePath];
        }
        if (! handle) {
            stopped = YES;
            break;
        }

        NSData *chunkPacket = [self chunkPacketOfContext:context index:chunkIndex handle:handle];
        if (! chunkPacket) {
            continue;
        }

        if (! [self sendPacedPacket:chunkPacket
                        groupNumber:context.groupNumber
                          chatIdHex:chatIdHex
                           toPeerId:peerId
                         peerKeyHex:peerKeyHex
                           msgIdHex:msgIdHex
                               goes:goes]) {
            stopped = YES;
            break;
        }
        chunksSent++;
    }

    [handle closeFile];

    if (stopped) {
        @synchronized (context) {
            [context.wholeFilePending removeAllIndexes];
            context.wholeFileUnderWay = NO;
        }
    }

    OCTLogInfo(@"NGC group file: the whole of %@ to peer %u %@, %lu chunks",
               OCTNgcShortMsgId(msgIdHex), peerId, stopped ? @"stopped" : @"went", (unsigned long)chunksSent);
}

- (void)queueOrphanChunkWithAssemblyKey:(NSString *)assemblyKey
                                 peerId:(uint32_t)peerId
                       peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                   data:(NSData *)data
{
    NSTimeInterval now = [NSDate timeIntervalSinceReferenceDate];

    @synchronized (self.orphanChunks) {
        [self pruneExpiredOrphanChunksAtTime:now];

        NSMutableArray *list = self.orphanChunks[assemblyKey];

        if (! list) {
            // KHANDAQ (audit F-4): cap the number of assemblies we hold chunks for, and make the peer
            // that is filling the map pay for it: evict the oldest key fed by THIS peer first, so a
            // flood of msgIds that never get a BEGIN recycles its own slots instead of pushing out the
            // orphans of the honest sender racing its own BEGIN (a millisecond-scale race). Only when
            // this peer holds no slot at all do we fall back to the global least-recently-fed key.
            while (self.orphanChunks.count >= kOCTNgcMaxOrphanAssemblies) {
                NSString *staleKey = [self leastRecentlyFedOrphanKeyFromPeerId:peerId
                                                              peerPublicKeyHex:peerPublicKeyHex
                                                                     anyOrigin:NO];

                if (! staleKey) {
                    staleKey = [self leastRecentlyFedOrphanKeyFromPeerId:peerId
                                                        peerPublicKeyHex:peerPublicKeyHex
                                                               anyOrigin:YES];
                }

                if (! staleKey) {
                    break;
                }

                [self.orphanChunks removeObjectForKey:staleKey];
            }

            list = [NSMutableArray array];
            self.orphanChunks[assemblyKey] = list;
        }

        if (list.count >= kOCTNgcMaxOrphanChunks) {
            [list removeObjectAtIndex:0];
        }

        OCTNgcOrphanChunk *orphan = [OCTNgcOrphanChunk new];
        orphan.data = [data copy];
        orphan.originPeerId = peerId;
        orphan.originPublicKeyHex = peerPublicKeyHex;
        orphan.timestamp = now;
        [list addObject:orphan];
    }
}

// Both helpers below must be called with self.orphanChunks locked.
- (void)pruneExpiredOrphanChunksAtTime:(NSTimeInterval)now
{
    NSMutableArray<NSString *> *emptyKeys = nil;

    for (NSString *key in self.orphanChunks) {
        NSMutableArray<OCTNgcOrphanChunk *> *list = self.orphanChunks[key];

        // Chunks are appended in arrival order, so the head is always the oldest.
        while (list.count > 0 && (now - list.firstObject.timestamp) > kOCTNgcOrphanChunkTTL) {
            [list removeObjectAtIndex:0];
        }

        if (list.count == 0) {
            if (! emptyKeys) {
                emptyKeys = [NSMutableArray array];
            }

            [emptyKeys addObject:key];
        }
    }

    if (emptyKeys) {
        [self.orphanChunks removeObjectsForKeys:emptyKeys];
    }
}

// Returns the key whose most recent chunk is the OLDEST — restricted to keys last fed by the given
// peer unless anyOrigin is YES. Same peer match as the assembly binding: stable key when both sides
// know it, transient peer number otherwise.
- (NSString *)leastRecentlyFedOrphanKeyFromPeerId:(uint32_t)peerId
                                 peerPublicKeyHex:(NSString *)peerPublicKeyHex
                                        anyOrigin:(BOOL)anyOrigin
{
    NSString *staleKey = nil;
    NSTimeInterval staleTimestamp = 0;

    for (NSString *key in self.orphanChunks) {
        OCTNgcOrphanChunk *last = self.orphanChunks[key].lastObject;

        if (! last) {
            continue;
        }

        if (! anyOrigin) {
            BOOL sameOrigin = (last.originPublicKeyHex.length > 0 && peerPublicKeyHex.length > 0)
                ? ([last.originPublicKeyHex caseInsensitiveCompare:peerPublicKeyHex] == NSOrderedSame)
                : (last.originPeerId == peerId);

            if (! sameOrigin) {
                continue;
            }
        }

        if (! staleKey || last.timestamp < staleTimestamp) {
            staleKey = key;
            staleTimestamp = last.timestamp;
        }
    }

    return staleKey;
}

- (void)flushOrphanChunksForAssemblyKey:(NSString *)assemblyKey
                            groupNumber:(uint32_t)groupNumber
{
    NSMutableArray<OCTNgcOrphanChunk *> *list = nil;

    @synchronized (self.orphanChunks) {
        list = [self.orphanChunks[assemblyKey] mutableCopy];
        [self.orphanChunks removeObjectForKey:assemblyKey];
    }

    if (list.count == 0) {
        return;
    }

    OCTNgcIncomingAssembly *assembly = nil;

    @synchronized (self.assemblies) {
        assembly = self.assemblies[assemblyKey];
    }

    if (! assembly) {
        return;
    }

    NSTimeInterval now = [NSDate timeIntervalSinceReferenceDate];

    for (OCTNgcOrphanChunk *orphan in list) {
        if ((now - orphan.timestamp) > kOCTNgcOrphanChunkTTL) {
            continue;
        }

        // KHANDAQ (audit F-5): replay with the origin recorded at queue time, not the peer that delivered
        // the BEGIN — applyIncomingChunk drops the ones that came from somebody else.
        [self applyIncomingChunkWithGroupNumber:groupNumber
                                         peerId:orphan.originPeerId
                               peerPublicKeyHex:orphan.originPublicKeyHex
                                    assemblyKey:assemblyKey
                                      assembly:assembly
                                           data:orphan.data];
    }
}

#pragma mark - KHANDAQ (GRP-28) another member's file to a member that asks it alone (section 12, rule 7)

+ (NSUInteger)chunksOfFileSize:(uint64_t)fileSize
{
    return (NSUInteger)((fileSize + kOCTNgcChunkPayloadMax - 1) / kOCTNgcChunkPayloadMax);
}

+ (nullable NSString *)ownSendPlaceKeyForGroupChatIdHex:(nullable NSString *)chatIdHex
                                               msgIdHex:(nullable NSString *)msgIdHex
{
    if (chatIdHex.length == 0 || msgIdHex.length == 0) {
        return nil;
    }

    return [NSString stringWithFormat:@"%@%@|%@", kOCTNgcOwnSendPlaceKeyPrefix, chatIdHex.lowercaseString,
            msgIdHex.lowercaseString];
}

+ (NSString *)ownSendPlaceKeyPrefix
{
    return kOCTNgcOwnSendPlaceKeyPrefix;
}

+ (NSInteger)ownSendPlaceChunkOfValue:(nullable NSString *)value
{
    // Its digits alone, as the app writes it, and few enough for a chunk of a file of 2 GiB.
    NSCharacterSet *notDigits = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789"] invertedSet];
    if (value.length == 0 || value.length > 9 || [value rangeOfCharacterFromSet:notDigits].location != NSNotFound) {
        return -1;
    }

    return value.integerValue;
}

- (NSString *)theirServeKeyOfGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex peerId:(uint32_t)peerId
{
    return [NSString stringWithFormat:@"%u|%@|%u", groupNumber, msgIdHex.uppercaseString, peerId];
}

- (void)serveTheirFileAtPath:(NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
                    msgIdHex:(NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                  signedName:(NSData *)signedName
                     created:(uint32_t)created
                        tail:(NSData *)tail
                      chunks:(nullable NSIndexSet *)chunks
{
    [self serveTheirFileAtPath:filePath
                   groupNumber:groupNumber
                        peerId:peerId
                      msgIdHex:msgIdHex
                      fileSize:fileSize
                    signedName:signedName
                       created:created
                          tail:tail
                        chunks:chunks
                          rule:nil];
}

- (void)serveTheirFileAtPath:(NSString *)filePath
                 groupNumber:(uint32_t)groupNumber
                      peerId:(uint32_t)peerId
                    msgIdHex:(NSString *)msgIdHex
                    fileSize:(uint64_t)fileSize
                  signedName:(NSData *)signedName
                     created:(uint32_t)created
                        tail:(NSData *)tail
                      chunks:(nullable NSIndexSet *)chunks
                        rule:(nullable id<OCTNgcOwnSendRule>)rule
{
    NSData *msgId = msgIdHex.length == 64 ? [self msgIdDataFromHex:msgIdHex] : nil;

    if (msgId.length != 32 || filePath.length == 0 || fileSize < 1 || fileSize > kOCTLargeFileV1GroupCapBytes
        || ! self.sendPrivatePacketBlock || (! chunks && signedName.length == 0)) {
        return;
    }

    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the group the number names and the member the peer id names
    // there, read in one step: each packet goes only while both still name them.
    NSString *(^chatIdAt)(uint32_t, uint32_t, NSString **) = self.groupChatIdHexBlock;
    NSString *chatIdHex = nil;
    NSString *peerKeyHex = nil;
    if (chatIdAt) {
        __autoreleasing NSString *keyNow = nil;
        chatIdHex = chatIdAt(groupNumber, peerId, &keyNow);
        peerKeyHex = keyNow;
    }

    const NSUInteger totalChunks = [[self class] chunksOfFileSize:fileSize];
    NSMutableIndexSet *wanted = [NSMutableIndexSet indexSet];
    if (chunks) {
        [wanted addIndexes:chunks];
        [wanted removeIndexesInRange:NSMakeRange(totalChunks, NSUIntegerMax - totalChunks)];
        if (wanted.count == 0) {
            return;
        }
    }
    else {
        [wanted addIndexesInRange:NSMakeRange(0, totalChunks)];
    }

    NSString *key = [self theirServeKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex peerId:peerId];
    OCTNgcTheirServe *serve = nil;
    @synchronized (self.theirServes) {
        OCTNgcTheirServe *running = self.theirServes[key];
        if (running) {
            // The chunks the member asks for while its file goes join that send.
            if (chunks) {
                [running.pending addIndexes:wanted];
            }
            return;
        }
        serve = [OCTNgcTheirServe new];
        serve.filePath = filePath;
        serve.msgId = msgId;
        serve.fileSize = fileSize;
        serve.groupNumber = groupNumber;
        serve.peerId = peerId;
        serve.chatIdHex = chatIdHex;
        serve.peerKeyHex = peerKeyHex;
        serve.rule = rule;
        serve.pending = wanted;
        serve.beginPacket = chunks ? nil : [self theirBeginOfMsgId:msgId
                                                        signedName:signedName
                                                          fileSize:fileSize
                                                       totalChunks:(uint32_t)totalChunks
                                                           created:created
                                                              tail:tail ?: [NSData data]];
        self.theirServes[key] = serve;
    }

    dispatch_async(self.theirFileQueue, ^{
        [self sendTheirServe:serve key:key msgIdHex:msgIdHex];
    });
}

- (BOOL)servesTheirFileWithMsgIdHex:(NSString *)msgIdHex groupNumber:(uint32_t)groupNumber toPeerId:(uint32_t)peerId
{
    NSString *key = [self theirServeKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex peerId:peerId];
    @synchronized (self.theirServes) {
        return self.theirServes[key] != nil;
    }
}

- (NSUInteger)endTheirServesInGroupNumber:(uint32_t)groupNumber
{
    // The keys are "group|MSGID|peer" (theirServeKeyOfGroupNumber:msgIdHex:peerId:).
    NSString *prefix = [NSString stringWithFormat:@"%u|", groupNumber];
    NSUInteger ended = 0;

    @synchronized (self.theirServes) {
        for (NSString *key in self.theirServes) {
            if ([key hasPrefix:prefix]) {
                // As a STOP of its member ends it (handleIncomingStopWithGroupNumber:...): no chunk more is taken.
                [self.theirServes[key].pending removeAllIndexes];
                ended++;
            }
        }
    }

    return ended;
}

- (NSUInteger)endOwnServesInGroupNumber:(uint32_t)groupNumber
{
    NSArray<OCTNgcSentChunkedFile *> *contexts = nil;
    @synchronized (self.sentChunkedFiles) {
        contexts = self.sentChunkedFiles.allValues;
    }

    NSUInteger ended = 0;
    for (OCTNgcSentChunkedFile *context in contexts) {
        @synchronized (context) {
            if (context.groupNumber != groupNumber || (! context.resendUnderWay && ! context.wholeFileUnderWay)) {
                continue;
            }
            // As their serves end (endTheirServesInGroupNumber:): no chunk more is taken, and nothing is marked, so a
            // member that asks for the file later is served as before.
            OCTNgcDropMemberResends(context);
            [context.wholeFilePending removeAllIndexes];
            ended++;
        }
    }

    return ended;
}

- (BOOL)ownSendWentWholeForMsgIdHex:(NSString *)msgIdHex
{
    OCTNgcSentChunkedFile *context = nil;
    @synchronized (self.sentChunkedFiles) {
        context = self.sentChunkedFiles[msgIdHex.lowercaseString];
    }

    if (! context) {
        return NO;
    }
    @synchronized (context) {
        return context.wentWhole;
    }
}

- (void)forgetOwnFilesOfGroupNumber:(uint32_t)groupNumber
{
    // On sendQueue, where the requests are served and a file the app finds again is kept (keepRestoredFileAtPath:...).
    dispatch_async(self.sendQueue, ^{
        NSUInteger forgotten = 0;
        @synchronized (self.sentChunkedFiles) {
            for (NSString *msgIdHex in self.sentChunkedFiles.allKeys) {
                if (self.sentChunkedFiles[msgIdHex].groupNumber == groupNumber) {
                    [self.sentChunkedFiles removeObjectForKey:msgIdHex];
                    forgotten++;
                }
            }
        }
        if (forgotten > 0) {
            OCTLogInfo(@"NGC group %u: %lu files of ours it kept are forgotten", groupNumber, (unsigned long)forgotten);
        }
    });
}

- (void)afterTheirServesEndWithin:(NSTimeInterval)seconds run:(void (^)(BOOL ended))block
{
    // One serve after another on theirFileQueue: what is queued after them runs once they ended.
    [self runOnMainAfterQueue:self.theirFileQueue within:seconds block:block];
}

/// `block` runs once on the main thread: with YES once what `queue` holds now has run, or with NO after `seconds`,
/// whichever comes first.
- (void)runOnMainAfterQueue:(dispatch_queue_t)queue within:(NSTimeInterval)seconds block:(void (^)(BOOL inTime))block
{
    if (! block) {
        return;
    }

    // Read and set on the main thread alone.
    __block BOOL ran = NO;
    void (^once)(BOOL) = ^(BOOL inTime) {
        if (ran) {
            return;
        }
        ran = YES;
        block(inTime);
    };

    dispatch_async(queue, ^{
        dispatch_async(dispatch_get_main_queue(), ^{
            once(YES);
        });
    });
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(seconds * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        once(NO);
    });
}

/// The BEGIN of v1 of another member's file, as its author's: its id, the time its author signed as `created`, the
/// bytes of the name its author's signature covers cut at 255, its size, chunk and count of chunks, and its tail.
- (NSData *)theirBeginOfMsgId:(NSData *)msgId
                   signedName:(NSData *)signedName
                     fileSize:(uint64_t)fileSize
                  totalChunks:(uint32_t)totalChunks
                      created:(uint32_t)created
                         tail:(NSData *)tail
{
    NSMutableData *begin = [NSMutableData dataWithCapacity:kOCTNgcFileBeginHeader + tail.length];
    [self appendMagicToData:begin];
    [begin appendBytes:&(uint8_t){kOCTNgcPktFileBegin} length:1];
    [self appendMsgId:msgId toData:begin];
    [self appendU32BE:created toData:begin];
    NSMutableData *name = [NSMutableData dataWithLength:255];
    [name replaceBytesInRange:NSMakeRange(0, MIN(signedName.length, (NSUInteger)255)) withBytes:signedName.bytes];
    [begin appendData:name];
    [self appendU64BE:fileSize toData:begin];
    [self appendU32BE:(uint32_t)kOCTNgcChunkPayloadMax toData:begin];
    [self appendU32BE:totalChunks toData:begin];
    [begin appendData:tail];
    return begin;
}

/// Another member's file to the member that asked it alone: its BEGIN for the whole file, then the chunks, lowest
/// first, with those it asks for meanwhile, at the pace. It stops at the first packet that does not go (the member
/// left, or toxcore holds too much for it): the member asks again. On theirFileQueue. KHANDAQ (GRP-28,
/// DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): and at the first packet its rule no longer lets go
/// to that member.
- (void)sendTheirServe:(OCTNgcTheirServe *)serve key:(NSString *)key msgIdHex:(NSString *)msgIdHex
{
    BOOL (^goes)(void) = [self goesOfRule:serve.rule toMemberKey:serve.peerKeyHex groupNumber:serve.groupNumber];
    BOOL stopped = serve.beginPacket && ! [self sendPacedPacket:serve.beginPacket
                                                    groupNumber:serve.groupNumber
                                                      chatIdHex:serve.chatIdHex
                                                       toPeerId:serve.peerId
                                                     peerKeyHex:serve.peerKeyHex
                                                       msgIdHex:msgIdHex
                                                           goes:goes];
    NSUInteger chunksSent = 0;
    NSFileHandle *handle = nil;

    while (! stopped) {
        NSUInteger chunkIndex = NSNotFound;
        @synchronized (self.theirServes) {
            chunkIndex = serve.pending.firstIndex;
            // In the same step as the check: chunks asked after it start a send of their own.
            if (chunkIndex == NSNotFound) {
                [self.theirServes removeObjectForKey:key];
                break;
            }
            [serve.pending removeIndex:chunkIndex];
        }

        if (! handle) {
            handle = [NSFileHandle fileHandleForReadingAtPath:serve.filePath];
        }
        NSData *chunkPacket = handle ? [self chunkPacketOfMsgId:serve.msgId
                                                        version:kOCTLargeFileVersionV1
                                                       fileSize:serve.fileSize
                                                          index:chunkIndex
                                                         handle:handle]
                                     : nil;
        if (! chunkPacket || ! [self sendPacedPacket:chunkPacket
                                         groupNumber:serve.groupNumber
                                           chatIdHex:serve.chatIdHex
                                            toPeerId:serve.peerId
                                          peerKeyHex:serve.peerKeyHex
                                            msgIdHex:msgIdHex
                                                goes:goes]) {
            stopped = YES;
            break;
        }
        chunksSent++;
    }

    [handle closeFile];

    if (stopped) {
        @synchronized (self.theirServes) {
            if (self.theirServes[key] == serve) {
                [self.theirServes removeObjectForKey:key];
            }
        }
    }

    OCTLogInfo(@"NGC group file %@ of another member to peer %u %@, %@%lu chunks", OCTNgcShortMsgId(msgIdHex),
               serve.peerId, stopped ? @"stopped" : @"went", serve.beginPacket ? @"its BEGIN and " : @"",
               (unsigned long)chunksSent);
}

#pragma mark - KHANDAQ (MED-16) the STOP of a group file (docs/LARGE-FILES.md sections 3 and 5)

/// The key of the file `msgIdHex` of group `groupNumber` among the STOPs: "group:file".
- (NSString *)stopFileKeyOfGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    return [NSString stringWithFormat:@"%u:%@", groupNumber, msgIdHex.lowercaseString];
}

- (void)handleIncomingStopWithGroupNumber:(uint32_t)groupNumber
                                   peerId:(uint32_t)peerId
                         peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                     data:(NSData *)data
{
    NSData *msgId = [OCTLargeFileRules fileIdOfStopPacket:data];

    if (msgId.length != 32 || peerPublicKeyHex.length == 0) {
        return;
    }

    NSString *msgIdHex = [[OCTTox binToHexString:(uint8_t *)msgId.bytes length:32] lowercaseString];

    // The send of the file of ours to the group, a resend of its chunks, or its whole to a member: the whole to the
    // member that stopped it ends at its next packet. KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and so do the
    // chunks it asked for again, which go to it alone; those of the other members go on.
    OCTNgcSentChunkedFile *context = nil;
    @synchronized (self.sentChunkedFiles) {
        context = self.sentChunkedFiles[msgIdHex];
    }
    BOOL sends = NO;
    BOOL endsWholeFile = NO;
    BOOL endsResend = NO;
    if (context && context.groupNumber == groupNumber) {
        @synchronized (context) {
            sends = context.uploadUnderWay || context.resendUnderWay || context.wholeFileUnderWay;
            if (context.wholeFileUnderWay && context.wholeFilePeerId == peerId) {
                [context.wholeFilePending removeAllIndexes];
                endsWholeFile = YES;
            }
            OCTNgcMemberResend *member = context.memberResends[@(peerId)];
            if (member && (member.peerKeyHex.length == 0 || OCTNgcSameHex(member.peerKeyHex, peerPublicKeyHex))) {
                OCTNgcDropMemberResend(context, @(peerId));
                endsResend = YES;
            }
        }
    }

    // Another member's file to a member (theirServeKeyOfGroupNumber:msgIdHex:peerId:): the one to the member that
    // stopped it ends at its next packet.
    NSString *serveKey = [self theirServeKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex peerId:peerId];
    NSString *servesOfFile = [NSString stringWithFormat:@"%u|%@|", groupNumber, msgIdHex.uppercaseString];
    BOOL endsServe = NO;
    @synchronized (self.theirServes) {
        OCTNgcTheirServe *serve = self.theirServes[serveKey];
        if (serve) {
            [serve.pending removeAllIndexes];
            endsServe = YES;
        }
        if (! sends) {
            for (NSString *key in self.theirServes) {
                if ([key hasPrefix:servesOfFile]) {
                    sends = YES;
                    break;
                }
            }
        }
    }

    // Any member can name any file: a STOP of a file no send of ours sends is not kept.
    if (! sends) {
        OCTLogInfo(@"NGC group file %@: STOP from peer %u, no send of it here: dropped", OCTNgcShortMsgId(msgIdHex),
                   peerId);
        return;
    }

    const BOOL kept = [self.stops stopFile:[self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex]
                                    member:peerPublicKeyHex];
    OCTLogInfo(@"NGC group file %@: peer %u stopped it%@%@%@%@", OCTNgcShortMsgId(msgIdHex), peerId,
               kept ? @"" : @" (kept already)", endsWholeFile ? @", its whole to that peer ends" : @"",
               endsResend ? @", the chunks that peer asked for again end" : @"",
               endsServe ? @", its serve to that peer ends" : @"");
}

- (void)memberAsksAgainForFileWithGroupNumber:(uint32_t)groupNumber
                                     msgIdHex:(NSString *)msgIdHex
                             peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
{
    if (msgIdHex.length == 0 || peerPublicKeyHex.length == 0) {
        return;
    }

    if ([self.stops asksFile:[self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex] member:peerPublicKeyHex]) {
        OCTLogInfo(@"NGC group file %@: a member that stopped it asks for it again", OCTNgcShortMsgId(msgIdHex));
    }
}

/// Whether each member a packet of the file `msgIdHex` to group `groupNumber` goes to stopped it (STOP), and none asked
/// for it again: the keys of memberKeysToSendToBlock, one at least. NO while one did not, and without that block. On
/// the queues that send.
- (BOOL)everyMemberStoppedFileWithGroupNumber:(uint32_t)groupNumber msgIdHex:(NSString *)msgIdHex
{
    NSString *fileKey = [self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex];

    if (! [self.stops anyOfFile:fileKey]) {
        return NO;
    }

    NSSet<NSString *> *_Nullable (^keysBlock)(uint32_t) = self.memberKeysToSendToBlock;
    NSSet<NSString *> *keys = keysBlock ? keysBlock(groupNumber) : nil;

    if (keys.count == 0) {
        return NO;
    }

    for (NSString *key in keys) {
        if (! [self.stops hasFile:fileKey member:key]) {
            return NO;
        }
    }
    return YES;
}

/// A BEGIN of a file stopped or deleted here (incomingStoppedHereBlock, asked with the key of its row): the member that
/// sent it is told so with a STOP in its version, alone, once in kOCTNgcFileStopsAnswerGapMs for the file and that
/// member. A sender keeps a STOP in memory only: one that was away or started again sends the file again. On the main
/// thread.
- (void)answerBeginData:(NSData *)data
            groupNumber:(uint32_t)groupNumber
                 peerId:(uint32_t)peerId
       peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
        rowPublicKeyHex:(nullable NSString *)rowPublicKeyHex
{
    BOOL (^stoppedHere)(uint32_t, NSString *, NSString *) = self.incomingStoppedHereBlock;

    if (! stoppedHere || data.length < 40 || peerPublicKeyHex.length == 0) {
        return;
    }

    NSData *msgId = [data subdataWithRange:NSMakeRange(8, 32)];
    NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)msgId.bytes length:32];
    NSString *rowKeyHex = rowPublicKeyHex.length > 0 ? rowPublicKeyHex : peerPublicKeyHex;

    if (! stoppedHere(groupNumber, rowKeyHex, msgIdHex)) {
        return;
    }

    if (! [self.stops mayAnswerFile:[self stopFileKeyOfGroupNumber:groupNumber msgIdHex:msgIdHex]
                             member:peerPublicKeyHex
                               atMs:self.nowMsBlock()]) {
        OCTLogInfo(@"NGC group file %@: BEGIN from peer %u of a file stopped here, answered lately",
                   OCTNgcShortMsgId(msgIdHex), peerId);
        return;
    }

    NSData *stop = [OCTLargeFileRules stopPacketWithVersion:((const uint8_t *)data.bytes)[6] msgId:msgId];
    OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivate = self.sendPrivatePacketBlock;

    if (! stop || ! sendPrivate) {
        return;
    }

    dispatch_async(self.sendQueue, ^{
        const BOOL sent = sendPrivate(groupNumber, peerId, stop, nil);
        OCTLogInfo(@"NGC group file %@: BEGIN from peer %u of a file stopped here: its STOP %@",
                   OCTNgcShortMsgId(msgIdHex), peerId, sent ? @"went" : @"did not go");
    });
}

/// The STOP of the file `msgId` in `version` to each member of `keys` in the group now
/// (peerIdOfMemberWithKeyHex:inGroupNumber:), once each, alone: one not in the group is not told. On sendQueue.
- (void)tellStopOfMsgId:(NSData *)msgId
                version:(uint8_t)version
            groupNumber:(uint32_t)groupNumber
                   keys:(NSArray<NSString *> *)keys
{
    NSData *stop = [OCTLargeFileRules stopPacketWithVersion:version msgId:msgId];
    OCTNgcGroupFileTransferSendPrivatePacketBlock sendPrivate = self.sendPrivatePacketBlock;

    if (! stop || ! sendPrivate) {
        return;
    }

    NSString *shortId = OCTNgcShortMsgId([OCTTox binToHexString:(uint8_t *)msgId.bytes length:msgId.length]);
    NSMutableSet<NSString *> *told = [NSMutableSet set];

    for (NSString *key in keys) {
        NSString *upper = key.uppercaseString;
        if (upper.length != 64 || [told containsObject:upper]) {
            continue;
        }
        [told addObject:upper];

        const uint32_t peerId = [self peerIdOfMemberWithKeyHex:upper inGroupNumber:groupNumber];
        if (peerId == 0) {
            OCTLogInfo(@"NGC group file %@: stopped here, a sender not in the group is not told", shortId);
            continue;
        }
        const BOOL sent = sendPrivate(groupNumber, peerId, stop, nil);
        OCTLogInfo(@"NGC group file %@: stopped here, its STOP v%u to peer %u %@", shortId, (unsigned)version, peerId,
                   sent ? @"went" : @"did not go");
    }
}

/// The members that send the file of `assembly` are told it stopped here: the key of its row (its author's for a row of
/// the history) and the member its bytes come from (tellStopOfMsgId:...). On sendQueue.
- (void)tellStopOfAssembly:(OCTNgcIncomingAssembly *)assembly
{
    NSData *msgId = nil;
    uint8_t version = 0;
    NSString *rowKeyHex = nil;
    NSString *originKeyHex = nil;

    @synchronized (assembly) {
        msgId = [assembly.msgId copy];
        version = assembly.version;
        rowKeyHex = assembly.rowPublicKeyHex;
        originKeyHex = assembly.originPublicKeyHex;
    }

    if (msgId.length != 32) {
        return;
    }

    [self tellStopOfMsgId:msgId
                  version:version
              groupNumber:assembly.groupNumber
                     keys:@[rowKeyHex ?: @"", originKeyHex ?: @""]];
}

#pragma mark - Helpers

- (BOOL)isKhandaqMagic:(const uint8_t *)bytes
{
    return bytes[0] == 0x66 && bytes[1] == 0x77 && bytes[2] == 0x88 && bytes[3] == 0x11 &&
           bytes[4] == 0x34 && bytes[5] == 0x35;
}

- (void)appendMagicToData:(NSMutableData *)data
{
    [self appendMagicToData:data version:kOCTLargeFileVersionV1];
}

/// KHANDAQ (task 14, part 2): the mark, and the version of the file the packet is of (2 for one over 200 MiB).
- (void)appendMagicToData:(NSMutableData *)data version:(uint8_t)version
{
    const uint8_t magic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version == 0 ? kOCTLargeFileVersionV1 : version};
    [data appendBytes:magic length:sizeof(magic)];
}

- (void)appendMsgId:(NSData *)msgId toData:(NSMutableData *)data
{
    NSData *fixed = msgId;

    if (msgId.length != 32) {
        NSMutableData *padded = [NSMutableData dataWithLength:32];
        [padded replaceBytesInRange:NSMakeRange(0, MIN(msgId.length, 32)) withBytes:msgId.bytes];
        fixed = padded;
    }

    [data appendData:fixed];
}

- (void)appendFilename:(NSString *)fileName toData:(NSMutableData *)data
{
    // KHANDAQ (0.2.57): cut at 255 bytes in the middle of a letter, the name did not read back as UTF-8 and came as
    // "file"; it keeps its extension and its whole characters, as for a file offered to a friend.
    NSData *nameData = OCTToxFileNameBytes(fileName) ?: [NSData data];

    [data appendData:nameData];

    if (nameData.length < 255) {
        NSMutableData *padding = [NSMutableData dataWithLength:255 - nameData.length];
        [data appendData:padding];
    }
}

- (void)appendU32BE:(uint32_t)value toData:(NSMutableData *)data
{
    uint8_t bytes[4] = {
        (uint8_t)((value >> 24) & 0xff),
        (uint8_t)((value >> 16) & 0xff),
        (uint8_t)((value >> 8) & 0xff),
        (uint8_t)(value & 0xff),
    };
    [data appendBytes:bytes length:4];
}

- (void)appendU64BE:(uint64_t)value toData:(NSMutableData *)data
{
    for (NSInteger i = 7; i >= 0; i--) {
        uint8_t byte = (uint8_t)((value >> (i * 8)) & 0xff);
        [data appendBytes:&byte length:1];
    }
}

- (uint32_t)readU32BEFromData:(NSData *)data offset:(NSUInteger)offset
{
    if (data.length < offset + 4) {
        return 0;
    }

    const uint8_t *bytes = data.bytes + offset;
    return ((uint32_t)bytes[0] << 24) | ((uint32_t)bytes[1] << 16) | ((uint32_t)bytes[2] << 8) | (uint32_t)bytes[3];
}

- (uint64_t)readU64BEFromData:(NSData *)data offset:(NSUInteger)offset
{
    if (data.length < offset + 8) {
        return 0;
    }

    const uint8_t *bytes = data.bytes + offset;
    uint64_t value = 0;

    for (NSUInteger i = 0; i < 8; i++) {
        value = (value << 8) | bytes[i];
    }

    return value;
}

- (NSString *)utf8FilenameFromData:(NSData *)data offset:(NSUInteger)offset length:(NSUInteger)maxLen
{
    if (data.length < offset + maxLen) {
        return @"file";
    }

    const uint8_t *bytes = data.bytes + offset;
    NSUInteger end = 0;

    while (end < maxLen && bytes[end] != 0) {
        end++;
    }

    if (end == 0) {
        return @"file";
    }

    return [[NSString alloc] initWithBytes:bytes length:end encoding:NSUTF8StringEncoding] ?: @"file";
}

- (NSString *)assemblyKeyForGroupNumber:(uint32_t)groupNumber msgId:(NSData *)msgId
{
    return [NSString stringWithFormat:@"%u:%@", groupNumber, [OCTTox binToHexString:msgId.bytes length:msgId.length]];
}

- (NSData *)msgIdDataFromHex:(NSString *)msgIdHex
{
    uint8_t *bytes = [OCTTox hexStringToBin:msgIdHex];
    NSData *data = [NSData dataWithBytes:bytes length:32];
    free(bytes);
    return data;
}

- (void)fillError:(NSError **)error code:(OCTNgcGroupFileTransferError)code reason:(NSString *)reason
{
    if (! error) {
        return;
    }

    *error = [NSError errorWithDomain:kOCTNgcGroupFileTransferErrorDomain
                                 code:code
                             userInfo:@{NSLocalizedFailureReasonErrorKey : reason}];
}

@end
