// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (calls, 30.11): what became of the media frames of a call, counted where it happens.
 *
 * toxav gives an outgoing frame up when its lock is taken at that instant (TOXAV_ERR_SEND_FRAME_SYNC), and the call
 * only ever wrote that to the verbose log, which release builds drop. Half the frames of a call could go that way and
 * nothing said so. The counters are atomics: adding to one never blocks and never allocates, so the audio IO thread
 * counts too. Every period the call log gets one line of totals; it names no contact.
 */
typedef NS_ENUM(NSInteger, OCTCallMediaCounter) {
    /// Audio frames toxav took.
    OCTCallMediaCounterAudioSent = 0,
    /// Of those, the frames toxav took only after it had been busy at least once.
    OCTCallMediaCounterAudioSentAfterBusy = 1,
    /// Audio frames given up because toxav stayed busy.
    OCTCallMediaCounterAudioDroppedBusy = 2,
    /// Audio frames toxav refused for another reason (not in a call yet, the other side takes no audio...).
    OCTCallMediaCounterAudioFailed = 3,
    /// Video frames toxav took.
    OCTCallMediaCounterVideoSent = 4,
    /// Of those, the frames toxav took only after it had been busy at least once.
    OCTCallMediaCounterVideoSentAfterBusy = 5,
    /// Video frames given up because toxav stayed busy.
    OCTCallMediaCounterVideoDroppedBusy = 6,
    /// Video frames toxav refused for another reason.
    OCTCallMediaCounterVideoFailed = 7,
    /// toxav_iterate runs.
    OCTCallMediaCounterToxAVIterations = 8,
    /// Audio chunks dropped from the send queue as too old (it fell behind), the oldest first.
    OCTCallMediaCounterAudioDroppedStale = 9,
    OCTCallMediaCounterCount = 10,
};

/// How one attempt to hand a frame to toxav went. Failed is 0, what a message to a toxav already gone (nil) returns.
typedef NS_ENUM(NSInteger, OCTCallMediaSendResult) {
    /// toxav refused the frame for another reason.
    OCTCallMediaSendResultFailed = 0,
    /// toxav took the frame.
    OCTCallMediaSendResultSent = 1,
    /// toxav's lock was taken at that instant (TOXAV_ERR_SEND_FRAME_SYNC): the frame can be tried again.
    OCTCallMediaSendResultBusy = 2,
    /// The frame was not meant to go (the microphone is off).
    OCTCallMediaSendResultSkipped = 3,
};

@interface OCTCallMediaStats : NSObject

/// The counters of the calls of this process, reported every 10 seconds.
+ (instancetype)sharedStats;

/// How often -takeReportAt:droppedFrames: makes a report, in seconds.
@property (nonatomic, assign, readonly) NSTimeInterval reportPeriod;

- (instancetype)initWithReportPeriod:(NSTimeInterval)reportPeriod NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

/// Adds to a counter. Safe on any thread, the audio IO thread included.
- (void)add:(uint32_t)amount to:(OCTCallMediaCounter)counter;

/// The counter as it stands now, since the last report.
- (uint32_t)valueOf:(OCTCallMediaCounter)counter;

/**
 * Once a period has passed since the last report (or since the first call of this method), the line of totals for
 * the call log, and the counters start from zero again. Nil before then, and nil when no frame was sent or received
 * in the period (no call). `droppedFrames` gets the frames given up in the period, so the caller can log the line as
 * a warning when there were any. Call it from one queue.
 */
- (nullable NSString *)takeReportAt:(NSTimeInterval)now droppedFrames:(nullable uint32_t *)droppedFrames;

@end

/// -add:to: for the audio IO thread: a C call, no Objective-C message.
void OCTCallMediaStatsAdd(OCTCallMediaStats *__unsafe_unretained stats, OCTCallMediaCounter counter, uint32_t amount);

NS_ASSUME_NONNULL_END
