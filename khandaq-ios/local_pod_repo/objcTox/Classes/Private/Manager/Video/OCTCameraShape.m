// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraShape.h"

// Task 55: empty for now; the tests of the shape come first (CameraShapeTests).

@implementation AVCaptureDeviceFormat (OCTCameraShape)

- (CMVideoDimensions)octDimensions
{
    return (CMVideoDimensions) {0, 0};
}

- (NSArray<NSString *> *)octRatios
{
    return @[];
}

- (BOOL)octTakes30
{
    return NO;
}

- (BOOL)octEightBit
{
    return NO;
}

@end

@implementation AVCaptureDevice (OCTCameraShape)

- (NSArray<id<OCTCameraShapeFormat>> *)octFormats
{
    return @[];
}

- (id<OCTCameraShapeFormat>)octActiveFormat
{
    return nil;
}

- (NSString *)octRatioNow
{
    return nil;
}

- (void)octUseFormat:(id<OCTCameraShapeFormat>)format
{
    (void)format;
}

- (void)octSwitchToRatio:(NSString *)ratio done:(void (^)(NSError *))done
{
    (void)ratio;
    (void)done;
}

@end

@implementation AVCaptureSession (OCTCameraShape)

- (NSString *)octPreset
{
    return @"";
}

- (BOOL)octCanSetPreset:(NSString *)preset
{
    (void)preset;
    return NO;
}

- (void)octSetPreset:(NSString *)preset
{
    (void)preset;
}

- (BOOL)octAddCamera:(id<OCTCameraShapeTarget>)camera
{
    (void)camera;
    return NO;
}

- (void)octRemoveCamera:(id<OCTCameraShapeTarget>)camera
{
    (void)camera;
}

@end

@implementation OCTCameraShape

+ (NSUInteger)indexOfFormatWithSides:(NSArray<NSNumber *> *)sides
                               ratio:(NSString *)ratio
                               among:(NSArray<id<OCTCameraShapeFormat>> *)formats
{
    (void)sides;
    (void)ratio;
    (void)formats;
    return NSNotFound;
}

+ (OCTCameraShapeStep)standUpPicturesOfCamera:(id<OCTCameraShapeTarget>)camera
                                        sides:(NSArray<NSNumber *> *)sides
                                        ratio:(NSString *)ratio
                                         kept:(BOOL)kept
                                         done:(void (^)(NSError *))done
{
    (void)camera;
    (void)sides;
    (void)ratio;
    (void)kept;
    (void)done;
    return OCTCameraShapeStepNotUpright;
}

+ (BOOL)fullHdOfCamera:(id<OCTCameraShapeTarget>)camera preset:(BOOL)preset
{
    (void)camera;
    return preset;
}

+ (NSUInteger)indexOfSmallestFormatOfLines:(int32_t)lines among:(NSArray<id<OCTCameraShapeFormat>> *)formats
{
    (void)lines;
    (void)formats;
    return NSNotFound;
}

+ (OCTCameraShapeWay)setUpCamera:(id<OCTCameraShapeTarget>)camera
                       inSession:(id<OCTCameraShapeSession>)session
                         presets:(NSArray<NSString *> *)presets
                            tall:(BOOL (^)(id<OCTCameraShapeTarget>, BOOL))tall
{
    (void)camera;
    (void)session;
    (void)presets;
    (void)tall;
    return OCTCameraShapeWayOwnFormat;
}

+ (OCTCameraShapeWay)takeCamera:(id<OCTCameraShapeTarget>)camera
                      wideAngle:(id<OCTCameraShapeTarget>)wideAngle
                    intoSession:(id<OCTCameraShapeSession>)session
                        presets:(NSArray<NSString *> *)presets
                           tall:(BOOL (^)(id<OCTCameraShapeTarget>, BOOL))tall
                          taken:(id<OCTCameraShapeTarget> *)taken
{
    (void)camera;
    (void)wideAngle;
    (void)session;
    (void)presets;
    (void)tall;
    if (taken) {
        *taken = nil;
    }
    return OCTCameraShapeWayNoCamera;
}

+ (AVCaptureDevice *)takeCamera:(AVCaptureDevice *)camera
                    intoSession:(AVCaptureSession *)session
                        presets:(NSArray<AVCaptureSessionPreset> *)presets
                         forUse:(OCTCameraShapeUse)use
{
    (void)camera;
    (void)session;
    (void)presets;
    (void)use;
    return nil;
}

+ (void)setUpCameraInUse:(AVCaptureDevice *)camera
               ofSession:(AVCaptureSession *)session
                 presets:(NSArray<AVCaptureSessionPreset> *)presets
                  forUse:(OCTCameraShapeUse)use
{
    (void)camera;
    (void)session;
    (void)presets;
    (void)use;
}

@end

@implementation OCTCameraChoice (OCTCameraTake)

+ (AVCaptureDevice *)takeCamera:(AVCaptureDevice *)camera
                    intoSession:(AVCaptureSession *)session
                         preset:(AVCaptureSessionPreset)preset
{
    (void)camera;
    (void)session;
    (void)preset;
    return nil;
}

@end
