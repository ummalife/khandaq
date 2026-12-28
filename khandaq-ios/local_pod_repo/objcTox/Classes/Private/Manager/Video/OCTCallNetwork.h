// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the most a call's video climbs to on the network the phone
 * is on, as on Android (HelperGeneric.applyNetworkVideoBitrateCap): Wi-Fi, a wire and a network the phone does not name
 * 5000 kbit/s, which no Camera quality reaches; a mobile network 1000, and 400 on a slow mobile link (GPRS, EDGE,
 * UMTS without HSPA, CDMA 1x, EV-DO 0 and A, eHRPD: the radios Android's own estimate puts under 1500 kbit/s). The path
 * comes from the path monitor of the Network framework and the radio of the data line from Core Telephony; neither asks
 * the person anything.
 */
@interface OCTCallNetwork : NSObject

/// Wi-Fi, a wire, a network the phone does not name (kbit/s).
@property (class, nonatomic, readonly) NSInteger wifiCeilingKbps;
/// A mobile network (kbit/s).
@property (class, nonatomic, readonly) NSInteger cellularCeilingKbps;
/// A slow mobile link (kbit/s).
@property (class, nonatomic, readonly) NSInteger slowCellularCeilingKbps;

/// The ceiling of a path that is mobile or not, `radio` the radio of its data line (a CTRadioAccessTechnology; nil
/// when it is not known).
+ (NSInteger)ceilingKbpsForCellular:(BOOL)cellular radio:(nullable NSString *)radio
    NS_SWIFT_NAME(ceilingKbps(cellular:radio:));

/// Follows the path from now on, until stop or the end of this object.
- (instancetype)init;

/// The ceiling of the path now; Wi-Fi's until the path monitor has told the first path. Any thread.
- (NSInteger)ceilingKbps;

/// Stops following the path.
- (void)stop;

@end

NS_ASSUME_NONNULL_END
