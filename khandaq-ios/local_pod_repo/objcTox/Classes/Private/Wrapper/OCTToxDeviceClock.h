// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): the two clocks of the device, in milliseconds from a
 * point of their own. One goes on while the device sleeps; the other stops while it sleeps, as the clock toxcore reads
 * by itself on Apple (mono_time.m reads the Mach SYSTEM_CLOCK). OCTTox runs toxcore on what OCTToxCoreTimeMs reads of
 * them; a test stands in for the device here. Any thread.
 */
@protocol OCTToxDeviceClock <NSObject>

/// Milliseconds on a clock that goes on while the device sleeps (CLOCK_MONOTONIC on Apple).
- (uint64_t)sleepCountingMs;

/// Milliseconds on a clock that stops while the device sleeps (CLOCK_UPTIME_RAW).
- (uint64_t)uptimeMs;

@end

/// The device's own two clocks.
@interface OCTToxSystemDeviceClock : NSObject <OCTToxDeviceClock>

+ (instancetype)shared;

@end

/**
 * The milliseconds toxcore runs on, of the device's two clocks (Tox_System.mono_time_callback): the clock that goes on
 * while the device sleeps (docs/NETWORK.md rule 65). After a sleep the first tox_iterate sees how long the links went
 * without a word, and drops those that went quiet for longer than toxcore gives them.
 */
extern uint64_t OCTToxCoreTimeMs(id<OCTToxDeviceClock> clock);

NS_ASSUME_NONNULL_END
