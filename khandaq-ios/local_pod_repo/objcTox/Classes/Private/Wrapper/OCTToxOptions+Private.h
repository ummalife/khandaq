// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxOptions.h"

@protocol OCTToxDeviceClock;

@interface OCTToxOptions (Private)

@property (nonatomic, assign, readonly) struct Tox_Options *options;

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 65): the clocks of the device the Tox of these options
/// runs on; nil for the device's own (OCTToxSystemDeviceClock). A test stands in for the device here.
@property (nonatomic, strong) id<OCTToxDeviceClock> deviceClock;

@end
