// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallNetwork.h"

// KHANDAQ (task 55): not written yet; every answer refuses, so the tests of the ceilings fail.
@implementation OCTCallNetwork

+ (NSInteger)wifiCeilingKbps
{
    return 0;
}

+ (NSInteger)cellularCeilingKbps
{
    return 0;
}

+ (NSInteger)slowCellularCeilingKbps
{
    return 0;
}

+ (NSInteger)ceilingKbpsForCellular:(BOOL)cellular radio:(NSString *)radio
{
    return 0;
}

- (instancetype)init
{
    return [super init];
}

- (NSInteger)ceilingKbps
{
    return 0;
}

- (void)stop
{
}

@end
