// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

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

/// The chunks of a group file of `sizeBytes`: 58,116 for 2 GiB.
+ (uint64_t)chunksForSize:(uint64_t)sizeBytes NS_SWIFT_NAME(chunks(size:));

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

@end

NS_ASSUME_NONNULL_END
