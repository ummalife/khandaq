// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraChoice.h"

@implementation AVCaptureDevice (OCTCameraChoice)

- (BOOL)octStandsUpright
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        // By Apple's account (WWDC26, session 341): the Center Stage front camera is a builtInUltraWideCamera at the
        // front, and its square formats alone switch the shape of their pictures.
        if ((self.position != AVCaptureDevicePositionFront) ||
            ! [self.deviceType isEqualToString:AVCaptureDeviceTypeBuiltInUltraWideCamera]) {
            return NO;
        }
        for (AVCaptureDeviceFormat *format in self.formats) {
            if (format.supportedDynamicAspectRatios.count > 0) {
                return YES;
            }
        }
    }
#endif
    return NO;
}

@end

@implementation OCTCameraChoice

+ (AVCaptureDevice *)cameraAtPosition:(AVCaptureDevicePosition)position
{
    NSArray<AVCaptureDevice *> *cameras = [self camerasForVideoAtPosition:position];
    const NSUInteger index = [self indexOfCameraAtPosition:position among:cameras];
    return (index == NSNotFound) ? nil : cameras[index];
}

+ (AVCaptureDevice *)wideAngleCameraAtPosition:(AVCaptureDevicePosition)position
{
    if (@available(iOS 10.0, *)) {
        return [AVCaptureDevice defaultDeviceWithDeviceType:AVCaptureDeviceTypeBuiltInWideAngleCamera
                                                  mediaType:AVMediaTypeVideo
                                                   position:position];
    }
    return nil;
}

+ (NSUInteger)indexOfCameraAtPosition:(AVCaptureDevicePosition)position
                                among:(NSArray<id<OCTCameraChoiceCandidate>> *)cameras
{
    NSUInteger first = NSNotFound;
    for (NSUInteger index = 0; index < cameras.count; index++) {
        id<OCTCameraChoiceCandidate> camera = cameras[index];
        if (camera.position != position) {
            continue;
        }
        // Away from the front, the first, as a call has always taken it.
        if (position != AVCaptureDevicePositionFront) {
            return index;
        }
        // At the front, the first that stands upright.
        if (camera.octStandsUpright) {
            return index;
        }
        if (first == NSNotFound) {
            first = index;
        }
    }
    return first;
}

/// The cameras for video as the system lists them, in its order: the list a call has always taken its camera from. At
/// the front from iOS 26, after them, the wide-angle and ultra-wide cameras there that the list does not name (a
/// discovery session, in that order): Apple finds the Center Stage front camera by a discovery.
+ (NSArray<AVCaptureDevice *> *)camerasForVideoAtPosition:(AVCaptureDevicePosition)position
{
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
    NSArray<AVCaptureDevice *> *listed = [AVCaptureDevice devicesWithMediaType:AVMediaTypeVideo] ?: @[];
#pragma clang diagnostic pop
#if TARGET_OS_IPHONE
    if (position == AVCaptureDevicePositionFront) {
        if (@available(iOS 26.0, *)) {
            NSArray<AVCaptureDeviceType> *types = @[
                AVCaptureDeviceTypeBuiltInWideAngleCamera,
                AVCaptureDeviceTypeBuiltInUltraWideCamera,
            ];
            AVCaptureDeviceDiscoverySession *discovery =
                [AVCaptureDeviceDiscoverySession discoverySessionWithDeviceTypes:types
                                                                       mediaType:AVMediaTypeVideo
                                                                        position:AVCaptureDevicePositionFront];
            NSMutableArray<AVCaptureDevice *> *cameras = [listed mutableCopy];
            NSMutableSet<NSString *> *named = [NSMutableSet set];
            for (AVCaptureDevice *camera in listed) {
                [named addObject:camera.uniqueID];
            }
            for (AVCaptureDevice *camera in discovery.devices) {
                if (! [named containsObject:camera.uniqueID]) {
                    [named addObject:camera.uniqueID];
                    [cameras addObject:camera];
                }
            }
            return cameras;
        }
    }
#endif
    return listed;
}

@end
