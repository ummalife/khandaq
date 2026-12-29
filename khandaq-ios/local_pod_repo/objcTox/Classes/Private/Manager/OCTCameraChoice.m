// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraChoice.h"

// Task 55: empty for now; the tests of the rule come first (CameraChoiceTests).

@implementation AVCaptureDevice (OCTCameraChoice)

- (BOOL)octStandsUpright
{
    return NO;
}

@end

@implementation OCTCameraChoice

+ (AVCaptureDevice *)cameraAtPosition:(AVCaptureDevicePosition)position
{
    (void)position;
    return nil;
}

+ (AVCaptureDevice *)wideAngleCameraAtPosition:(AVCaptureDevicePosition)position
{
    (void)position;
    return nil;
}

+ (NSUInteger)indexOfCameraAtPosition:(AVCaptureDevicePosition)position
                                among:(NSArray<id<OCTCameraChoiceCandidate>> *)cameras
{
    (void)position;
    (void)cameras;
    return NSNotFound;
}

@end
