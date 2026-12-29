// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraQuality.h"
#import "OCTCameraChoice.h"
#import "OCTCameraShape.h"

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
        // The camera of calls at each side, as the call's engine takes it (OCTCameraChoice, task 55), and Full HD of it
        // as a call takes it (callTakesFullHdOfCamera:). Asking a device what it supports opens nothing: no capture
        // session, no permission, no question to the person.
        AVCaptureDevice *frontCamera = [OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionFront];
        AVCaptureDevice *backCamera = [OCTCameraChoice cameraAtPosition:AVCaptureDevicePositionBack];
        NSNumber *front = frontCamera ? @([self callTakesFullHdOfCamera:frontCamera]) : nil;
        NSNumber *back = backCamera ? @([self callTakesFullHdOfCamera:backCamera]) : nil;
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

/// Task 55 (29.12.2026): whether a call takes Full HD of `camera`: of the front camera that stands upright, a square of
/// 1920 or larger in 9x16; of every other camera, its preset of 1920x1080, as before (OCTCameraShape).
+ (BOOL)callTakesFullHdOfCamera:(AVCaptureDevice *)camera
{
    const BOOL preset = [camera supportsAVCaptureSessionPreset:AVCaptureSessionPreset1920x1080];
    return [OCTCameraShape fullHdOfCamera:camera preset:preset];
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
    return (choice == OCTCameraQualityChoiceFullHD) ? @[@1920, @1280] : @[@1280];
}

@end
