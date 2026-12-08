// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTFileBaseOperation.h"

@protocol OCTFileInputProtocol;

@interface OCTFileUploadOperation : OCTFileBaseOperation

@property (strong, nonatomic, readonly, nonnull) id<OCTFileInputProtocol> input;

/**
 * Create operation.
 *
 * @param fileInput Input to use as a source for file transfer.
 *
 * For other parameters description see OCTFileBaseOperation.
 */
- (nullable instancetype)initWithTox:(nonnull OCTTox *)tox
                           fileInput:(nonnull id<OCTFileInputProtocol>)fileInput
                        friendNumber:(OCTToxFriendNumber)friendNumber
                          fileNumber:(OCTToxFileNumber)fileNumber
                            fileSize:(OCTToxFileSize)fileSize
                            userInfo:(nullable NSDictionary *)userInfo
                       progressBlock:(nullable OCTFileBaseOperationProgressBlock)progressBlock
                      etaUpdateBlock:(nullable OCTFileBaseOperationProgressBlock)etaUpdateBlock
                        successBlock:(nullable OCTFileBaseOperationSuccessBlock)successBlock
                        failureBlock:(nullable OCTFileBaseOperationFailureBlock)failureBlock;

/**
 * Call this method to request next chunk.
 *
 * @param position The file or stream position from which to continue reading.
 * @param length The number of bytes requested for the current chunk.
 */
- (void)chunkRequestWithPosition:(OCTToxFileSize)position length:(size_t)length;

/**
 * KHANDAQ (task 26, 08.12.2026): an ask of the friend's that came before this operation was in the queue: kept in its
 * order and sent with those that follow, by sendHeldChunks or once the operation has started.
 */
- (void)holdChunkRequestWithPosition:(OCTToxFileSize)position length:(size_t)length;

/**
 * KHANDAQ (task 26, 08.12.2026): the asks held go out, once the file can be read.
 */
- (void)sendHeldChunks;

@end
