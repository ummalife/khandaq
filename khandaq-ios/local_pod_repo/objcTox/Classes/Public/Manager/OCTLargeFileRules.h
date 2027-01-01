// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <CoreGraphics/CoreGraphics.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md sections 2 and 3): the one cap of a file, the cap of a group file every member
 * takes (v1), and the v2 offer of a group file over it, byte for byte as Android (LargeFileRules) and the desktop
 * (Air::LargeFiles) write and read them. AntidoteTests runs them against tools/large-files/large_file_vectors.json.
 */
FOUNDATION_EXPORT const uint64_t kOCTLargeFileCapBytes;
FOUNDATION_EXPORT const uint64_t kOCTLargeFileV1GroupCapBytes;
FOUNDATION_EXPORT const uint32_t kOCTLargeFileChunkPayload;
FOUNDATION_EXPORT const uint8_t kOCTLargeFileVersionV1;
FOUNDATION_EXPORT const uint8_t kOCTLargeFileVersionV2;
FOUNDATION_EXPORT const NSUInteger kOCTLargeFileBeginV2Length;
FOUNDATION_EXPORT const NSUInteger kOCTLargeFileNoticeHashLength;
/// How long a text that reads like a notice waits for its BEGIN (section 3).
FOUNDATION_EXPORT const int64_t kOCTLargeFileNoticeHoldMs;
/// The most REQUESTs one receiver sends for one file in a window, and the window (section 5).
FOUNDATION_EXPORT const NSUInteger kOCTLargeFileNackRequests;
FOUNDATION_EXPORT const uint64_t kOCTLargeFileNackWindowMs;
/// An earlier Android refuses a file to a person of this size or more at its offer (its incoming cap was >=), and a
/// cancel of theirs within kOCTLargeFileTheirLimitCancelMs of our offer is that refusal (section 8).
FOUNDATION_EXPORT const uint64_t kOCTLargeFileEarlierAndroidRefusesFromBytes;
FOUNDATION_EXPORT const int64_t kOCTLargeFileTheirLimitCancelMs;
/// KHANDAQ (MED-16, docs/LARGE-FILES.md section 3): the id of a STOP of a group file, and its length.
FOUNDATION_EXPORT const uint8_t kOCTLargeFileStopPacketId;
FOUNDATION_EXPORT const NSUInteger kOCTLargeFileStopLength;

/// What becomes of a member's text that may be the notice for old members of a file of v2 (largeFileNoticeFate).
typedef NS_ENUM(NSInteger, OCTLargeFileNoticeFate) {
    OCTLargeFileNoticeFateShow = 0,
    OCTLargeFileNoticeFateHide = 1,
    OCTLargeFileNoticeFateHold = 2,
};

/// What a BEGIN of v2 says of its file.
@interface OCTLargeFileBeginV2 : NSObject

@property (nonatomic, copy, readonly) NSData *msgId;
@property (nonatomic, readonly) uint32_t flags;
@property (nonatomic, copy, readonly) NSString *name;
@property (nonatomic, readonly) uint64_t sizeBytes;
@property (nonatomic, readonly) uint32_t chunks;
@property (nonatomic, copy, readonly) NSData *fileSha256;
@property (nonatomic, copy, readonly) NSData *noticeHash;

@end

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 5): the REQUESTs one receiver sends for one file: at most 24 in a
 * window of 10 minutes that starts again at each progress, a missing chunk that came (vectors nack), as the app's
 * LargeFileRules.NackWindow, Android's and the desktop's. A file that makes progress never runs out of them. Not thread
 * safe: its owner guards it.
 */
@interface OCTLargeFileNackWindow : NSObject

/// A missing chunk came at `atMs`: the window starts again.
- (void)progressAtMs:(uint64_t)atMs NS_SWIFT_NAME(progress(atMs:));

/// Whether a REQUEST may go at `atMs`; one that may is counted.
- (BOOL)requestAtMs:(uint64_t)atMs NS_SWIFT_NAME(request(atMs:));

@end

@interface OCTLargeFileRules : NSObject

/**
 * KHANDAQ (task 14, section 2): whether a file of `sizeBytes` is within the one cap of a file: a file of exactly the cap
 * goes and is taken, one byte more is refused by its sender before anything of it is copied, and by its receiver at
 * the offer.
 */
+ (BOOL)withinCap:(uint64_t)sizeBytes NS_SWIFT_NAME(withinCap(_:));

/**
 * KHANDAQ (task 14, section 8): whether the friend's cancel of a file of ours is an earlier Android refusing it for its
 * size, so that its sender says "Their Khandaq takes files up to 200 MB.": a file of 200 MiB or more, not taken
 * (no Resume), no byte of it sent, called off within 10 s of its offer (`offeredAtMs` of 0 or less: not known).
 * As Android's OutgoingFileLimit.cancelledByTheirLimit and the desktop's Air::LargeFiles::cancelledByTheirLimit.
 */
+ (BOOL)cancelledByTheirLimitOfSize:(uint64_t)sizeBytes
                           accepted:(BOOL)accepted
                      positionBytes:(uint64_t)positionBytes
                        offeredAtMs:(int64_t)offeredAtMs
                              nowMs:(int64_t)nowMs
    NS_SWIFT_NAME(cancelledByTheirLimit(size:accepted:positionBytes:offeredAtMs:nowMs:));

/// The chunks of a group file of `sizeBytes`: 58,116 for 2 GiB.
+ (uint64_t)chunksForSize:(uint64_t)sizeBytes NS_SWIFT_NAME(chunks(size:));

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 2 and 5): the free bytes a file of `sizeBytes` needs: its size and
 * max(5 %, 100 MB), as the app's LargeFileRules.freeSpaceNeeded (vectors freeSpace). A member's file that waits for its
 * sender needs it for the bytes it misses.
 */
+ (uint64_t)freeSpaceNeededForSize:(uint64_t)sizeBytes NS_SWIFT_NAME(freeSpaceNeeded(size:));

/// The first 8 bytes of SHA-256 over the UTF-8 bytes of the notice for old members, exactly as it is sent.
+ (NSData *)noticeHashOfText:(NSString *)noticeText NS_SWIFT_NAME(noticeHash(text:));

/**
 * A BEGIN of v2 (02 12, 355 bytes): the layout of v1, then the SHA-256 of the whole file and the hash of the notice.
 * The message id, the name (UTF-8) and the hashes are cut or zero padded to their fields.
 */
+ (NSData *)beginV2WithMsgId:(NSData *)msgId
                        name:(NSString *)name
                        size:(uint64_t)sizeBytes
                  fileSha256:(NSData *)fileSha256
                  noticeHash:(NSData *)noticeHash
                       flags:(uint32_t)flags NS_SWIFT_NAME(beginV2(msgId:name:size:fileSha256:noticeHash:flags:));

/**
 * KHANDAQ (task 14, part 2): the SHA-256 of the file at `path`, read 4 MiB at a time, never whole in memory; nil when it
 * cannot be read. Off the main thread.
 */
+ (nullable NSData *)sha256OfFileAtPath:(NSString *)path NS_SWIFT_NAME(sha256(path:));

/**
 * KHANDAQ (task 14, part 2): as above, and nil once `stop` says so between two pieces: a file of ours cancelled while it
 * is read for its hash goes to nobody.
 */
+ (nullable NSData *)sha256OfFileAtPath:(NSString *)path stop:(nullable BOOL (^)(void))stop NS_SWIFT_NAME(sha256(path:stop:));

/**
 * KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the version a group file of ours of `sizeBytes` goes in: 1 up
 * to 200 MiB, which every member takes; 2 above it, up to the cap, only while v2 sending is on (`v2SendOn`); 0, none,
 * for any other size (the desktop's Air::LargeFiles::sendVersionOf).
 */
+ (uint8_t)sendVersionOfSize:(uint64_t)sizeBytes v2SendOn:(BOOL)v2SendOn NS_SWIFT_NAME(sendVersion(size:v2SendOn:));

/**
 * What a BEGIN of v2 says; nil for any other packet, and for one whose size is 0 or over the cap, or whose chunk size or
 * number of chunks does not match its size.
 */
+ (nullable OCTLargeFileBeginV2 *)parseBeginV2:(NSData *)data NS_SWIFT_NAME(parseBeginV2(_:));

/**
 * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): what a sender writes in created of every packet that starts a file
 * of a group: the whole seconds of the moment its own row of the file is dated by (`sentMs`); 0, no time, before 1970 or
 * past what four bytes hold. A forward is a new row, so it carries the time of the forward (vectors createdWrite).
 */
+ (uint32_t)createdOfSentMs:(int64_t)sentMs NS_SWIFT_NAME(created(sentMs:));

/**
 * KHANDAQ (GRP-24): the time a group's file says it was sent, in milliseconds, 0 for none (vectors createdRead): the
 * created of a 01 11 holding one byte of file at least, or of a BEGIN of v1 of its 315 bytes or more. A CHUNK, a
 * REQUEST, a BEGIN of v2, whose offset 40 holds its flags, and a packet cut short say none; so does 0, an older
 * sender's.
 */
+ (int64_t)createdSentMsOfPacket:(NSData *)packet NS_SWIFT_NAME(createdSentMs(_:));

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOP of the group file `msgId` (its 32 bytes), in the
 * version of the file, 1 or 2 (vectors stopPacket): a member that gets the file and stops it says so to a member that
 * sends it, to that member alone. nil for another version, or for an id of another length.
 */
+ (nullable NSData *)stopPacketWithVersion:(uint8_t)version msgId:(NSData *)msgId
    NS_SWIFT_NAME(stopPacket(version:msgId:));

/**
 * KHANDAQ (MED-16): the id of the file a STOP names, its 32 bytes; nil for any other packet (vectors stopParse):
 * exactly 40 bytes, the magic, version 1 or 2, id 0x15.
 */
+ (nullable NSData *)fileIdOfStopPacket:(NSData *)packet NS_SWIFT_NAME(stopFileId(_:));

@end

/** KHANDAQ (task 24, D1): the kind a BEGIN tail says. */
typedef NS_ENUM(NSInteger, OCTBeginTailKind) {
    OCTBeginTailKindPhoto = 1,
    OCTBeginTailKindVideo = 2,
};

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a group file of v1 in chunks says of itself in the tail
 * of its BEGIN before its bytes come: its kind, the shape of the original, the length of a video and a small poster.
 * Old clients read nothing after the 315 bytes of a BEGIN. The reference is
 * tools/large-files/build_large_file_vectors.py (write_tail, read_tail, tail_for, poster_drawn); AntidoteTests runs its
 * vectors.
 */
@interface OCTBeginTail : NSObject

@property (assign, nonatomic, readonly) OCTBeginTailKind kind;
/** The original as it is shown, upright; 0 by 0 when not known. */
@property (assign, nonatomic, readonly) NSInteger width;
@property (assign, nonatomic, readonly) NSInteger height;
/** The length of a video; 0 when not known, and for a photo. */
@property (assign, nonatomic, readonly) uint32_t durationMs;
/** A JPEG that passed posterDrawn; nil when there is none, or it was dropped. */
@property (copy, nonatomic, readonly, nullable) NSData *poster;

/** The bytes of a BEGIN of v1 before its tail. */
+ (NSUInteger)beginV1Length;
+ (NSUInteger)posterMaxBytes;
+ (NSUInteger)posterMaxSide;

/** The tail of a BEGIN of v1; nil when it cannot be written (a poster over the cap, a photo with a length, one side
 * without the other). */
+ (nullable NSData *)writeKind:(OCTBeginTailKind)kind
                         width:(NSInteger)width
                        height:(NSInteger)height
                    durationMs:(uint32_t)durationMs
                        poster:(nullable NSData *)poster NS_SWIFT_NAME(write(kind:width:height:durationMs:poster:));

/** KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the tail of a BEGIN of v1 with `fields` after its poster
 * (write_tail_with_fields); with none, the tail of write(kind:width:height:durationMs:poster:). A file with no picture
 * holds them in a tail of kind kOCTBeginTailKindNone (OCTBeginCaption.h): no sides, no length and no poster. nil when
 * it cannot be written, by the rules of that write, or past kOCTBeginTailMostBytes. */
+ (nullable NSData *)writeKind:(NSInteger)kind
                         width:(NSInteger)width
                        height:(NSInteger)height
                    durationMs:(uint32_t)durationMs
                        poster:(nullable NSData *)poster
                        fields:(nullable NSData *)fields
    NS_SWIFT_NAME(write(kind:width:height:durationMs:poster:fields:));

/** What the tail of a group BEGIN says (read_tail), the name and the id not looked at; nil when nothing. */
+ (nullable OCTBeginTail *)readBegin:(NSData *)begin NS_SWIFT_NAME(read(begin:));

/** The tail a receiver uses (tail_for): kept only when its kind is that of the file's name and, for a circle's id on
 * an .mp4, when it says the circle's length and side; nil otherwise, the whole tail ignored. */
+ (nullable OCTBeginTail *)tailOfBegin:(NSData *)begin NS_SWIFT_NAME(tail(begin:));

/** KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tail a receiver uses from the record of a
 * file (02 53), which carries the file's id, its name field up to its first zero byte and the tail of its BEGIN: what
 * tail(begin:) says of that BEGIN. nil for an id that is not 32 bytes, a name over 255 bytes or no tail. */
+ (nullable OCTBeginTail *)tailOfRecordWithFileId:(NSData *)fileId
                                             name:(NSData *)name
                                             tail:(NSData *)tail NS_SWIFT_NAME(tail(recordFileId:name:tail:));

/** Width and height of the first SOF0, SOF1 or SOF2 of a JPEG; CGSizeZero without one. */
+ (CGSize)jpegSides:(NSData *)data NS_SWIFT_NAME(jpegSides(_:));

/** The markers of a JPEG in order, as derive.jpeg_markers names them. */
+ (NSArray<NSString *> *)jpegMarkers:(NSData *)data NS_SWIFT_NAME(jpegMarkers(_:));

/** Whether a poster may go to a decoder: only the markers of a photo of stage 3, ending with EOI, then a SOF of 1 to
 * posterMaxSide a side. Checked before any decoder sees it. */
+ (BOOL)posterDrawn:(nullable NSData *)data NS_SWIFT_NAME(posterDrawn(_:));

/** The poster of a picture: fitted to posterMaxSide, a JPEG with nothing but its pixels at the first quality within
 * posterMaxBytes; nil when none is. */
+ (nullable NSData *)posterOfImage:(CGImageRef)image NS_SWIFT_NAME(poster(of:));

/** KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Room): the poster of posterOfImage: within `maxBytes`, at the
 * first quality that brings it within; nil when none does. */
+ (nullable NSData *)posterOfImage:(CGImageRef)image maxBytes:(NSUInteger)maxBytes NS_SWIFT_NAME(poster(of:maxBytes:));

/** The tail of a file of ours at path named name: a photo from the photo itself, a video from its first frame and its
 * length; nil for a file. Reads the file: never on the main thread. */
+ (nullable NSData *)tailOfFileAtPath:(NSString *)path name:(NSString *)name NS_SWIFT_NAME(tail(path:name:));

/** The same, sent under fileId: a circle's (docs/VIDEO-MESSAGES.md section 4) says its tag's length and its side as
 * width and height, with its cover as its poster (section 5, task 47). */
+ (nullable NSData *)tailOfFileAtPath:(NSString *)path
                                 name:(NSString *)name
                               fileId:(nullable NSData *)fileId NS_SWIFT_NAME(tail(path:name:fileId:));

/** KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Room): the same with its poster within `posterMaxBytes`, as
 * posterOfImage:maxBytes: makes it, and none when none is within. Reads the file: never on the main thread. */
+ (nullable NSData *)tailOfFileAtPath:(NSString *)path
                                 name:(NSString *)name
                               fileId:(nullable NSData *)fileId
                       posterMaxBytes:(NSUInteger)posterMaxBytes NS_SWIFT_NAME(tail(path:name:fileId:posterMaxBytes:));

/** The tails this run keeps, by file id in hex (theirs) and by path (ours, as their BEGINs carry them); the oldest go
 * past 512 of each. */
+ (void)keepTheirs:(nullable OCTBeginTail *)tail
            fileId:(nullable NSString *)fileId NS_SWIFT_NAME(keepTheirs(_:fileId:));
+ (nullable OCTBeginTail *)theirsForFileId:(nullable NSString *)fileId NS_SWIFT_NAME(theirs(fileId:));
+ (void)keepOurs:(NSData *)tail path:(NSString *)path NS_SWIFT_NAME(keepOurs(_:path:));
+ (nullable NSData *)oursForPath:(NSString *)path NS_SWIFT_NAME(ours(path:));
+ (void)forgetAll;

@end

NS_ASSUME_NONNULL_END
