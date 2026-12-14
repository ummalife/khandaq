// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import "OCTToxConstants.h"

@class OCTTox;

NS_ASSUME_NONNULL_BEGIN

typedef void (^OCTSendMessageOperationSuccessBlock)(OCTToxMessageId messageId);
typedef void (^OCTSendMessageOperationFailureBlock)(NSError *error);

@interface OCTSendMessageOperation : NSOperation

/// KHANDAQ (13.12.2026, MSG-03): the msgV3 hash of the text it sends, by which a change in place finds a send of that
/// text still waiting with its old words.
@property (copy, nonatomic, readonly, nullable) NSString *msgv3HashHex;

/// KHANDAQ (task 31, docs/AUTO-DELETE.md 6.2): a friend custom lossless packet that goes right before the text, on the
/// same connection: the end of the text (166). Nil sends none.
@property (copy, nonatomic, nullable) NSData *precedingPacket;

/**
 * Create operation.
 *
 * @param tox Tox object to send to.
 * @param friendNumber Number of friend to send to.
 * @param messageType Type of the message to send.
 * @param message Message to send.
 * @param msgv3HashHex the messageV3 Hash Hexstring or nil.
 * @param successBlock Block called on operation success. Block will be called on main thread.
 * @param failureBlock Block called on loading error. Block will be called on main thread.
 */
- (instancetype)initWithTox:(OCTTox *)tox
               friendNumber:(OCTToxFriendNumber)friendNumber
                messageType:(OCTToxMessageType)messageType
                    message:(NSString *)message
               msgv3HashHex:(NSString *)msgv3HashHex
                 msgv3tssec:(UInt32)msgv3tssec
               successBlock:(nullable OCTSendMessageOperationSuccessBlock)successBlock
               failureBlock:(nullable OCTSendMessageOperationFailureBlock)failureBlock;

- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

@end

NS_ASSUME_NONNULL_END
