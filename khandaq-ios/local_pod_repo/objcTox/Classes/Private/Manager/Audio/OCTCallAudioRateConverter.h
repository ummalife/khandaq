// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (calls, 30.11): a sample-rate converter for the decoded frames of a call, one stream at a time.
 *
 * The call resampled with straight-line interpolation, no low-pass filter, each 20 ms frame on its own: whatever
 * lay above the new Nyquist frequency folded back into the voice band (on a Bluetooth headset at 16 kHz, a
 * full-band Opus stream came out with aliasing louder than the speech), and every frame boundary left a seam. This
 * is AVAudioConverter, kept between frames so the filter runs on across them.
 *
 * Mono 16-bit PCM in and out. Not thread-safe: one caller (toxav's thread).
 */
@interface OCTCallAudioRateConverter : NSObject

@property (nonatomic, assign, readonly) double inputRate;
@property (nonatomic, assign, readonly) double outputRate;

/// Nil when AVAudioConverter cannot convert between the two rates.
- (nullable instancetype)initWithInputRate:(double)inputRate outputRate:(double)outputRate NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

/// The most output samples one call can give for `frames` input samples: what `output` must hold.
- (int32_t)outputCapacityForFrames:(int32_t)frames;

/// Converts the next `frames` samples of the stream and returns the samples written to `output` (at most
/// `capacity`). The converter's filter delays the stream by a few milliseconds, so the first calls give fewer.
- (int32_t)convert:(const SInt16 *)input frames:(int32_t)frames into:(SInt16 *)output capacity:(int32_t)capacity;

@end

NS_ASSUME_NONNULL_END
