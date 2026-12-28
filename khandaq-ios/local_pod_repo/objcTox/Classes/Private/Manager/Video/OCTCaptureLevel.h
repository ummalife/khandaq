// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <CoreGraphics/CoreGraphics.h>

@class AVCaptureDevice;

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, 28.12.2026): the turn the system gives a camera's pictures so that they stand level with the
 * horizon, followed as the phone turns: videoRotationAngleForHorizonLevelCapture of AVCaptureDeviceRotationCoordinator,
 * iOS 17 and later. Nothing of how the camera is mounted is assumed: the sensor of the Center Stage front camera of the
 * iPhone 17 line is mounted upright, where every front camera before it lay on its side (Apple, WWDC26 session 341),
 * so its pictures stand level at 0 on a phone held upright, where the others need 90. Made, read and stopped on the
 * main thread, where the coordinator tells its changes.
 */
@interface OCTCaptureLevel : NSObject

/**
 * The level of `camera`, `changed` called on the main thread with each new angle until it stops; nil before iOS 17 and
 * without a camera.
 */
+ (nullable instancetype)levelOfCamera:(nullable AVCaptureDevice *)camera changed:(void (^)(CGFloat angle))changed;

/**
 * The turn now, clockwise in degrees, as AVCaptureConnection's videoRotationAngle takes it; 0 once stopped.
 */
@property (nonatomic, assign, readonly) CGFloat angle;

/**
 * Stops following: `changed` is not called again.
 */
- (void)stop;

@end

NS_ASSUME_NONNULL_END
