// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraQuality.h"

@import AVFoundation;

static NSString *const kOCTCameraQualityKey = @"KhandaqCallVideoResolution";
static NSString *const kOCTCameraQualityHD = @"hd";
static NSString *const kOCTCameraQualityFullHD = @"fullhd";

static const NSInteger kOCTCameraQualityHDKbps = 2000;
static const NSInteger kOCTCameraQualityFullHDKbps = 4000;

@implementation OCTCameraQuality

+ (NSString *)defaultsKey
{
    return kOCTCameraQualityKey;
}

+ (NSString *)valueForChoice:(OCTCameraQualityChoice)choice
{
    return (choice == OCTCameraQualityChoiceFullHD) ? kOCTCameraQualityFullHD : kOCTCameraQualityHD;
}

+ (OCTCameraQualityChoice)choiceForValue:(NSString *)value
{
    return [value isEqualToString:kOCTCameraQualityFullHD] ? OCTCameraQualityChoiceFullHD : OCTCameraQualityChoiceHD;
}

+ (OCTCameraQualityChoice)choiceInDefaults:(NSUserDefaults *)defaults
{
    return [self choiceForValue:[defaults stringForKey:kOCTCameraQualityKey]];
}

+ (OCTCameraQualityChoice)effectiveChoice:(OCTCameraQualityChoice)choice fullHdAvailable:(BOOL)fullHdAvailable
{
    return ((choice == OCTCameraQualityChoiceFullHD) && fullHdAvailable) ? OCTCameraQualityChoiceFullHD
                                                                          : OCTCameraQualityChoiceHD;
}

+ (OCTCameraQualityChoice)effectiveChoice
{
    const OCTCameraQualityChoice kept = [self choiceInDefaults:[NSUserDefaults standardUserDefaults]];
    if (kept != OCTCameraQualityChoiceFullHD) {
        return OCTCameraQualityChoiceHD;
    }
    return [self effectiveChoice:kept fullHdAvailable:[self fullHdAvailable]];
}

+ (BOOL)fullHdAvailable
{
    static dispatch_once_t once;
    static BOOL available = NO;
    dispatch_once(&once, ^{
#if TARGET_OS_SIMULATOR
        available = NO;
#else
        // The cameras as the call's engine finds them (getDeviceForPosition:), the first of each side. Asking a device
        // what it supports opens nothing: no capture session, no permission, no question to the person.
        NSNumber *front = nil;
        NSNumber *back = nil;
        for (AVCaptureDevice *device in [AVCaptureDevice devicesWithMediaType:AVMediaTypeVideo]) {
            const BOOL gives = [device supportsAVCaptureSessionPreset:AVCaptureSessionPreset1920x1080];
            if ((device.position == AVCaptureDevicePositionFront) && (front == nil)) {
                front = @(gives);
            }
            else if ((device.position == AVCaptureDevicePositionBack) && (back == nil)) {
                back = @(gives);
            }
        }
        available = [self fullHdAvailableWithFront:front back:back];
#endif
    });
    return available;
}

+ (BOOL)fullHdAvailableWithFront:(NSNumber *)front back:(NSNumber *)back
{
    if (front != nil) {
        return front.boolValue;
    }
    return back.boolValue;
}

+ (NSInteger)ceilingKbpsForChoice:(OCTCameraQualityChoice)choice
{
    return (choice == OCTCameraQualityChoiceFullHD) ? kOCTCameraQualityFullHDKbps : kOCTCameraQualityHDKbps;
}

+ (CGSize)videoBoxForChoice:(OCTCameraQualityChoice)choice
{
    return (choice == OCTCameraQualityChoiceFullHD) ? CGSizeMake(1920, 1080) : CGSizeMake(1280, 720);
}

+ (NSArray<NSString *> *)capturePresetsForChoice:(OCTCameraQualityChoice)choice
{
    // Outside any #if on purpose: the simulator build, the one the tests run on, compiles these names too.
    if (choice == OCTCameraQualityChoiceFullHD) {
        return @[AVCaptureSessionPreset1920x1080, AVCaptureSessionPreset1280x720, AVCaptureSessionPreset640x480];
    }
    return @[AVCaptureSessionPreset1280x720, AVCaptureSessionPreset640x480];
}

+ (NSArray<NSNumber *> *)squareSidesForChoice:(OCTCameraQualityChoice)choice
{
    // Task 55: not given yet (the tests of OCTCameraShape come first).
    (void)choice;
    return @[];
}

@end
