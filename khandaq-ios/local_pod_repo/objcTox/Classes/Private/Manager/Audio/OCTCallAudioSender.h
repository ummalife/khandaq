// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTCallMediaStats.h"

NS_ASSUME_NONNULL_BEGIN

/// Hands one 20 ms chunk of mono PCM (`frames` samples at `sampleRate`) to toxav. Runs on the sender's queue.
typedef OCTCallMediaSendResult (^OCTCallAudioSendBlock)(const SInt16 *pcm, int32_t frames, double sampleRate);

/**
 * KHANDAQ (calls, 30.11): the microphone side of a call, off the audio IO thread.
 *
 * The VPIO input callback encoded Opus (complexity 10) and sent the packet itself, and the send waits for tox_lock,
 * which tox_iterate holds for the whole of do_messenger: the real-time thread of the audio unit waited on a mutex,
 * missed its deadline, and both directions of the call broke up. Now the callback only copies the samples into a
 * lock-free ring and wakes a serial queue, which cuts 20 ms chunks and sends them, and may wait for a busy toxav.
 *
 * The queue never holds more than `maxPendingChunks` chunks: when it falls behind (toxav or tox_iterate held it up),
 * the oldest chunks go and are counted, so what is sent stays close to now.
 */
@interface OCTCallAudioSender : NSObject

/// The rate of the samples pushed in.
@property (nonatomic, assign, readonly) double sampleRate;
/// Samples in one chunk: 20 ms at the sample rate.
@property (nonatomic, assign, readonly) int32_t chunkFrames;
/// The most chunks that wait to be sent: 10, 200 ms.
@property (nonatomic, assign, readonly) NSUInteger maxPendingChunks;

- (instancetype)initWithSampleRate:(double)sampleRate
                             stats:(nullable OCTCallMediaStats *)stats
                         sendBlock:(OCTCallAudioSendBlock)sendBlock NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

/// OCTCallAudioSenderPush for callers that are not real-time threads (and tests).
- (void)pushPCM:(const SInt16 *)pcm frames:(UInt32)frames;

/// Handles everything pushed so far (sent, dropped as too old, or kept for a busy toxav), then returns.
- (void)drainNow;

/// No more sends; what waits is dropped. The audio unit that pushes must be stopped first.
- (void)stop;

@end

/// Real-time safe: copies the samples into the ring and wakes the send queue. Never blocks, never allocates, sends no
/// Objective-C message. A ring that is full (the queue stuck for a second) drops the samples and counts them.
void OCTCallAudioSenderPush(OCTCallAudioSender *__unsafe_unretained sender, const SInt16 *pcm, UInt32 frames);

NS_ASSUME_NONNULL_END
