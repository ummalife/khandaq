// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): what toxcore did after the app came back to the screen,
 * in milliseconds after the mark (OCTToxReturnWatch markWithSelfStatus:); -1: not since the mark.
 */
typedef struct {
    /// Since the mark; -1 before the first mark.
    int64_t sinceMarkMs;
    /// toxcore first said our node was offline.
    int64_t offlineMs;
    /// toxcore said our node was online, having said it was offline since the mark or it being offline at the mark.
    int64_t onlineMs;
    /// toxcore first dropped the link of a friend.
    int64_t friendDropMs;
    /// toxcore first brought up the link of a friend.
    int64_t friendUpMs;
    /// The first packet of a friend came: a message, a receipt or a lossless packet, a keepalive among them.
    int64_t friendPacketMs;
    /// How often toxcore failed to read its UDP socket since the mark, as its log says.
    int64_t udpReadErrors;
    /// The error (errno) of the first of them; 0: none.
    int64_t udpReadErrno;
} OCTToxReturnTimes;

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): the one watch of the process. OCTTox tells it of
 * toxcore's events from its callbacks; the app marks it as it comes back to the screen. It keeps times and counts only,
 * no key, name or address. Any thread.
 */
@interface OCTToxReturnWatch : NSObject

/// The watch OCTTox tells, on a clock that counts the device's sleep.
@property (class, nonatomic, readonly) OCTToxReturnWatch *shared;

/// A watch on `clockMs`, milliseconds on a clock that only goes forward (tests).
- (instancetype)initWithClockMs:(uint64_t (^)(void))clockMs NS_DESIGNATED_INITIALIZER;
- (instancetype)init NS_UNAVAILABLE;
+ (instancetype)new NS_UNAVAILABLE;

/// The app came back to the screen now, toxcore's status of our node being `status`: the times start over.
- (void)markWithSelfStatus:(OCTToxConnectionStatus)status NS_SWIFT_NAME(mark(selfStatus:));

/// toxcore's status of our node changed to `status`.
- (void)selfStatusChanged:(OCTToxConnectionStatus)status;

/// toxcore brought up (`up`) or dropped the link of a friend.
- (void)friendLinkChanged:(BOOL)up;

/// A packet of a friend came.
- (void)friendPacketCame;

/// toxcore failed to read its UDP socket with `error` (errno).
- (void)udpReadFailedWithError:(int)error;

/// What toxcore did since the last mark, as far as it got.
- (OCTToxReturnTimes)times;

/**
 * Whether a line of toxcore's log, by the function that wrote it and its text, says that toxcore failed to read its
 * UDP socket (network.c receivepacket); `error` is then its errno.
 */
+ (BOOL)isUdpReadErrorOfFunction:(nullable const char *)function
                         message:(nullable const char *)message
                           error:(nullable int *)error;

@end

NS_ASSUME_NONNULL_END
