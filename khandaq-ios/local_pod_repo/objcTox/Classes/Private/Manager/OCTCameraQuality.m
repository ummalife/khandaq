// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraQuality.h"

// KHANDAQ (task 55): not written yet; every answer refuses, so the tests of the rules fail.
@implementation OCTCameraQuality

+ (NSString *)defaultsKey
{
    return @"";
}

+ (NSString *)valueForChoice:(OCTCameraQualityChoice)choice
{
    return @"";
}

+ (OCTCameraQualityChoice)choiceForValue:(NSString *)value
{
    return OCTCameraQualityChoiceHD;
}

+ (OCTCameraQualityChoice)choiceInDefaults:(NSUserDefaults *)defaults
{
    return OCTCameraQualityChoiceHD;
}

+ (OCTCameraQualityChoice)effectiveChoice:(OCTCameraQualityChoice)choice fullHdAvailable:(BOOL)fullHdAvailable
{
    return OCTCameraQualityChoiceHD;
}

+ (OCTCameraQualityChoice)effectiveChoice
{
    return OCTCameraQualityChoiceHD;
}

+ (BOOL)fullHdAvailable
{
    return NO;
}

+ (BOOL)fullHdAvailableWithFront:(NSNumber *)front back:(NSNumber *)back
{
    return NO;
}

+ (NSInteger)ceilingKbpsForChoice:(OCTCameraQualityChoice)choice
{
    return 0;
}

+ (CGSize)videoBoxForChoice:(OCTCameraQualityChoice)choice
{
    return CGSizeZero;
}

+ (NSArray<NSString *> *)capturePresetsForChoice:(OCTCameraQualityChoice)choice
{
    return @[];
}

@end
