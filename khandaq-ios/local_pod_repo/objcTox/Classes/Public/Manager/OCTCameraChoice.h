// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <AVFoundation/AVFoundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, 29.12.2026): what OCTCameraChoice reads of a camera. AVCaptureDevice answers it
 * (OCTCameraChoice.m); a test answers with a made-up camera.
 */
@protocol OCTCameraChoiceCandidate <NSObject>

/// The side of the phone the camera looks from.
@property (nonatomic, readonly) AVCaptureDevicePosition position;

/// Whether the camera stands upright: by Apple's account (WWDC26, session 341), the Center Stage front camera, a
/// builtInUltraWideCamera at the front whose square sensor is mounted upright, its square formats switching the shape
/// of its pictures while it runs (supportedDynamicAspectRatios, iOS 26 and later). NO for every other camera, and
/// before iOS 26.
@property (nonatomic, readonly) BOOL octStandsUpright;

@end

/// A camera of the system answers what OCTCameraChoice reads of it (OCTCameraChoice.m).
@interface AVCaptureDevice (OCTCameraChoice) <OCTCameraChoiceCandidate>
@end

/**
 * KHANDAQ (task 55, 29.12.2026): the camera at a side of the phone, one rule for a call (OCTVideoEngine), a group's
 * live video (OCTNgcGroupLiveVideo), a video message (VideoMessageCamera) and the question whether the camera of calls
 * gives Full HD (OCTCameraQuality). Of the cameras for video the system lists, in its order, the first at that side, as
 * a call has always taken it; at the front from iOS 26, with the front cameras a discovery finds that the list does not
 * name after them (a discovery is how Apple finds the Center Stage front camera), the first that stands upright, where
 * one does: the camera whose pictures OCTCameraShape stands up. A phone without such a camera takes the camera a call
 * took before. A group's live video and a video message took the wide-angle camera at the side alone
 * (AVCaptureDeviceTypeBuiltInWideAngleCamera). Reading a camera opens nothing: no capture session, no permission, no
 * question to the person.
 */
@interface OCTCameraChoice : NSObject

/**
 * The camera at `position` by the rule above; nil where the phone has none there.
 */
+ (nullable AVCaptureDevice *)cameraAtPosition:(AVCaptureDevicePosition)position NS_SWIFT_NAME(camera(at:));

/**
 * The rule on its own: the index in `cameras`, in the system's order, of the one taken at `position`; NSNotFound where
 * none stands there.
 */
+ (NSUInteger)indexOfCameraAtPosition:(AVCaptureDevicePosition)position
                                among:(NSArray<id<OCTCameraChoiceCandidate>> *)cameras
    NS_SWIFT_NAME(indexOfCamera(at:among:));

/**
 * The wide-angle camera at `position` (AVCaptureDeviceTypeBuiltInWideAngleCamera), the camera a group's live video and
 * a video message took before 29.12.2026; nil where the phone has none there. A session takes it where the camera by
 * the rule takes none of its presets (OCTCameraShape).
 */
+ (nullable AVCaptureDevice *)wideAngleCameraAtPosition:(AVCaptureDevicePosition)position
    NS_SWIFT_NAME(wideAngleCamera(at:));

@end

/**
 * KHANDAQ (task 55, 29.12.2026): a video message's session takes its camera as a call's and a group's do, in one place:
 * OCTCameraShape, private to objcTox, implements it. This one opens the camera, unlike the rule above.
 */
@interface OCTCameraChoice (OCTCameraTake)

/**
 * Gives `session`, which holds no camera, `camera` for a video message: the camera first, then `preset`, set only
 * where the session can take it with that camera; where it takes it not, the wide-angle camera at its side with it,
 * the camera a video message took before; where neither does, the smallest format of 480 lines or more that takes 30
 * frames a second and gives 8 bits 4:2:0, else the format the camera has. No square and no shape are asked: the
 * writer cuts the circle of whatever comes. One line in the log. The camera the session holds; nil where it holds
 * none, or where `camera` is nil. Within the session's configuration.
 */
+ (nullable AVCaptureDevice *)takeCamera:(nullable AVCaptureDevice *)camera
                             intoSession:(AVCaptureSession *)session
                                  preset:(AVCaptureSessionPreset)preset
    NS_SWIFT_NAME(take(_:into:preset:));

@end

NS_ASSUME_NONNULL_END
