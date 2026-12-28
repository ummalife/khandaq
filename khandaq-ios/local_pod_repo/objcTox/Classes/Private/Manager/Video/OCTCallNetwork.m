// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallNetwork.h"

#import <Network/Network.h>

#if TARGET_OS_IPHONE
@import CoreTelephony;
#endif

static const NSInteger kOCTCallNetworkWifiKbps = 5000;
static const NSInteger kOCTCallNetworkCellularKbps = 1000;
static const NSInteger kOCTCallNetworkSlowCellularKbps = 400;

@interface OCTCallNetwork ()

@property (strong, nonatomic) nw_path_monitor_t pathMonitor;
@property (strong, nonatomic) dispatch_queue_t pathQueue;
#if TARGET_OS_IPHONE
@property (strong, nonatomic) CTTelephonyNetworkInfo *telephony;
#endif
/// The path goes over a mobile network alone. Written on the path queue, read on any.
@property (assign, atomic) BOOL cellular;

@end

@implementation OCTCallNetwork

+ (NSInteger)wifiCeilingKbps
{
    return kOCTCallNetworkWifiKbps;
}

+ (NSInteger)cellularCeilingKbps
{
    return kOCTCallNetworkCellularKbps;
}

+ (NSInteger)slowCellularCeilingKbps
{
    return kOCTCallNetworkSlowCellularKbps;
}

+ (NSInteger)ceilingKbpsForCellular:(BOOL)cellular radio:(NSString *)radio
{
    if (! cellular) {
        return kOCTCallNetworkWifiKbps;
    }
#if TARGET_OS_IPHONE
    static NSSet<NSString *> *slow;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        slow = [NSSet setWithArray:@[
                       CTRadioAccessTechnologyGPRS,
                       CTRadioAccessTechnologyEdge,
                       CTRadioAccessTechnologyWCDMA,
                       CTRadioAccessTechnologyCDMA1x,
                       CTRadioAccessTechnologyCDMAEVDORev0,
                       CTRadioAccessTechnologyCDMAEVDORevA,
                       CTRadioAccessTechnologyeHRPD,
                   ]];
    });
    if ((radio != nil) && [slow containsObject:radio]) {
        return kOCTCallNetworkSlowCellularKbps;
    }
#endif
    return kOCTCallNetworkCellularKbps;
}

- (instancetype)init
{
    self = [super init];
    if (! self) {
        return nil;
    }

#if TARGET_OS_IPHONE
    _telephony = [CTTelephonyNetworkInfo new];
#endif
    _pathQueue = dispatch_queue_create("me.dvor.objcTox.OCTCallNetworkQueue", DISPATCH_QUEUE_SERIAL);
    __weak OCTCallNetwork *weakSelf = self;
    _pathMonitor = nw_path_monitor_create();
    nw_path_monitor_set_queue(_pathMonitor, _pathQueue);
    nw_path_monitor_set_update_handler(_pathMonitor, ^(nw_path_t path) {
        const BOOL cellular = (nw_path_get_status(path) == nw_path_status_satisfied)
                              && nw_path_uses_interface_type(path, nw_interface_type_cellular)
                              && ! nw_path_uses_interface_type(path, nw_interface_type_wifi)
                              && ! nw_path_uses_interface_type(path, nw_interface_type_wired);
        weakSelf.cellular = cellular;
    });
    nw_path_monitor_start(_pathMonitor);

    return self;
}

- (void)dealloc
{
    [self stop];
}

- (NSInteger)ceilingKbps
{
    if (! self.cellular) {
        return kOCTCallNetworkWifiKbps;
    }
    NSString *radio = nil;
#if TARGET_OS_IPHONE
    CTTelephonyNetworkInfo *telephony = self.telephony;
    NSString *service = telephony.dataServiceIdentifier;
    radio = (service != nil) ? telephony.serviceCurrentRadioAccessTechnology[service] : nil;
#endif
    return [OCTCallNetwork ceilingKbpsForCellular:YES radio:radio];
}

- (void)stop
{
    @synchronized(self) {
        if (_pathMonitor) {
            nw_path_monitor_cancel(_pathMonitor);
            _pathMonitor = nil;
        }
    }
}

@end
