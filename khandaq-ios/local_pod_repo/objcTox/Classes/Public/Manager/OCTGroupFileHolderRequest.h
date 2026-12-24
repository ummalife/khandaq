// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rules 6 and 7): the request to a member that holds
 * another member's file, 02 54. Its bytes are those of a REQUEST 01 14 in its list form (docs/LARGE-FILES.md section 5),
 * which every client reads, with the version 02 and the id 54: 44 bytes and 4 more for each chunk it lists, numbers
 * big-endian.
 *
 *     magic(6) 66 77 88 11 34 35 | 02 | 54 | file_id(32) | count(4) | count chunk indices (4 each)
 *
 * A count of 0 and nothing after it asks for the whole file: its BEGIN, then its chunks. A count of 1 to 256 asks for
 * those chunks, and a chunk past the end of the file is left out. Any other length or count drops it, and so does a list
 * with no chunk of the file: it has no bitmap form. Every client before this drops it by its version and id.
 *
 * Pure; GroupFileHolderTests runs the holder-request-* and holder-read-* vectors of ngc_histsync_vectors.py against it.
 * The same rules as Android's GroupFileHolderRequest.java.
 */

FOUNDATION_EXPORT const uint8_t kOCTGroupFileHolderRequestPacketId;
/// A request for the whole file: nothing after its count.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileHolderRequestHeaderLength;
/// The most chunks one request lists: the most a REQUEST of any client lists.
FOUNDATION_EXPORT const NSUInteger kOCTGroupFileHolderRequestListedMost;

@interface OCTGroupFileHolderRequest : NSObject

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/**
 * The request for the whole file of `fileId` (32 bytes) when `chunks` is empty, else for the chunks it lists, in their
 * order, at most 256 of them, each from 0 to 2^32 - 1; nil when it cannot be one.
 */
+ (nullable NSData *)packetWithFileId:(NSData *)fileId chunks:(NSArray<NSNumber *> *)chunks
    NS_SWIFT_NAME(packet(fileId:chunks:));

/// Whether a packet of a group is a request to a holder (02 54), of the right length or not: it goes to no other reader.
+ (BOOL)isHolderRequestPacket:(NSData *)data NS_SWIFT_NAME(isHolderRequest(_:));

/// The file a request asks for, its 32 bytes; nil for a packet that is no request to a holder.
+ (nullable NSData *)fileIdOfPacket:(NSData *)data NS_SWIFT_NAME(fileId(_:));

/**
 * What a request asks of a file of `totalChunks` chunks (rule 7): no chunk for the whole file, else the chunks it lists
 * that the file has, each once, the lowest first. nil drops it: a length other than 44 and 4 bytes a chunk, a count over
 * 256, or not one chunk of the file.
 */
+ (nullable NSIndexSet *)readPacket:(NSData *)data totalChunks:(NSUInteger)totalChunks
    NS_SWIFT_NAME(read(_:totalChunks:));

@end

NS_ASSUME_NONNULL_END
