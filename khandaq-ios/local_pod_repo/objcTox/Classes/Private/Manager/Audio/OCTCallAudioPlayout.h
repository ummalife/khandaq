// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTCallMediaStats.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (calls, 30.11): the speaker side of a call, between toxav's decoded frames and the audio unit.
 *
 * The frames went into a 4-second ring that the render callback drained at the hardware rate, and nothing ever took
 * anything out of it otherwise: every burst after a network stall, every concealment frame the jitter buffer made
 * up, stayed in it as delay for the rest of the call. In a model of a call over Wi-Fi the delay grew by 400 ms in
 * five minutes.
 *
 * Now the depth of the ring is held at a target, set by the jitter the arrivals show:
 *   - the need: how far the arrivals fell behind the frame clock (a Lindley deficit, reset by a pause of a second),
 *     its peak held for 10 s and then let down 5 ms a second; every time the speaker ran dry adds 20 ms;
 *   - the target: the need plus 10 ms, never under 20 ms or over 300 ms;
 *   - the depth that counts is the trough, the lowest seen over the last 0.5-1 s, so a burst that is played out
 *     anyway does not count as excess;
 *   - an excess of a frame or more drops a quiet frame as it comes; if no quiet frame comes for a second, or the
 *     excess is three frames or more, a loud one goes (at most one per 100 ms), crossfaded so there is no click;
 *   - a shortfall of a frame plays a quiet frame twice (at most one per 100 ms);
 *   - past 500 ms, a frame is dropped whatever it holds.
 */
@interface OCTCallAudioPlayout : NSObject

/// The rate of the samples, mono (the producer's view: a reset to another rate takes effect at its next frame).
@property (nonatomic, assign, readonly) double sampleRate;

/// What the producer last worked out (read them on the producer's thread, or when it is idle).
@property (nonatomic, assign, readonly) double targetMs;
@property (nonatomic, assign, readonly) NSUInteger shedFrames;
@property (nonatomic, assign, readonly) NSUInteger forcedShedFrames;
@property (nonatomic, assign, readonly) NSUInteger insertedFrames;

/// The audio waiting for the speaker, ms. Any thread.
@property (nonatomic, assign, readonly) double depthMs;

/// Times the speaker ran out of audio after the stream had started. Any thread.
@property (nonatomic, assign, readonly) uint32_t underrunEpisodes;

- (instancetype)initWithSampleRate:(double)sampleRate stats:(nullable OCTCallMediaStats *)stats NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

/// One decoded frame, mono at the sample rate, as it arrives; `now` in seconds of a monotonic clock. Called from one
/// thread (toxav's), never the render thread.
- (void)enqueuePCM:(const SInt16 *)pcm frames:(int32_t)frames at:(NSTimeInterval)now;

/// OCTCallAudioPlayoutRender for tests and callers that are not the render thread.
- (UInt32)renderInto:(SInt16 *)output frames:(UInt32)frames;

/// Empties the ring and starts the controller over, for samples at `sampleRate` from now on (a rebuilt audio unit
/// may run at another rate). The render callback must be stopped (the unit disposed); the producer may go on.
- (void)resetWithSampleRate:(double)sampleRate;

@end

/// Real-time safe: fills `output` with `frames` samples, what is queued and then silence. Never blocks, never
/// allocates, sends no Objective-C message. Returns the samples that came from the ring.
UInt32 OCTCallAudioPlayoutRender(OCTCallAudioPlayout *__unsafe_unretained playout, SInt16 *output, UInt32 frames);

NS_ASSUME_NONNULL_END
