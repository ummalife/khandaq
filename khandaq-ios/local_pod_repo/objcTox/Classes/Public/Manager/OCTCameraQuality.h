// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <CoreGraphics/CoreGraphics.h>

NS_ASSUME_NONNULL_BEGIN

/// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the choices of Camera quality, Settings > Calls.
typedef NS_ENUM(NSInteger, OCTCameraQualityChoice) {
    /// 1280 by 720, the default.
    OCTCameraQualityChoiceHD NS_SWIFT_NAME(hd) = 1,
    /// 1920 by 1080, where the camera of calls gives it.
    OCTCameraQualityChoiceFullHD NS_SWIFT_NAME(fullHD) = 2,
};

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality of Settings > Calls, HD (the default) or Full
 * HD, and what each means on iOS, as Android's CameraQuality: the sizes the camera of a call is asked for, the most a
 * call's video climbs to, and the box a video recorded in the app is fitted into. Full HD where the camera of calls
 * cannot give 1920 by 1080 is HD, and Settings shows it unavailable. The choice is kept in the standard user defaults,
 * as the other rows of Settings > Calls, and read as a call's video starts.
 */
@interface OCTCameraQuality : NSObject

/// The key the choice is kept under: KhandaqCallVideoResolution, the key of Camera resolution before it.
@property (class, nonatomic, copy, readonly) NSString *defaultsKey;

/// The value `choice` is kept as: "hd" or "fullhd".
+ (NSString *)valueForChoice:(OCTCameraQualityChoice)choice NS_SWIFT_NAME(value(for:));

/// The choice a kept value reads as: "fullhd" Full HD; anything else HD, the "standard" of Camera resolution and none
/// too.
+ (OCTCameraQualityChoice)choiceForValue:(nullable NSString *)value NS_SWIFT_NAME(choice(forValue:));

/// The choice kept in `defaults`.
+ (OCTCameraQualityChoice)choiceInDefaults:(NSUserDefaults *)defaults NS_SWIFT_NAME(choice(in:));

/// The choice in force: Full HD only where the camera of calls gives it.
+ (OCTCameraQualityChoice)effectiveChoice:(OCTCameraQualityChoice)choice fullHdAvailable:(BOOL)fullHdAvailable
    NS_SWIFT_NAME(effective(_:fullHdAvailable:));

/// The choice in force on this device: the one kept in the standard user defaults, Full HD only where it is available.
+ (OCTCameraQualityChoice)effectiveChoice NS_SWIFT_NAME(effective());

/**
 * Whether the camera of calls, the front one or else the first at the back, gives 1920 by 1080: asked of the camera's
 * device, which needs no capture session, no permission and no question to the person; kept once known. NO on the
 * simulator, which has no camera. Any thread.
 */
+ (BOOL)fullHdAvailable;

/// The rule of fullHdAvailable: the front camera's answer where there is a front camera, else the back one's (nil: no
/// such camera).
+ (BOOL)fullHdAvailableWithFront:(nullable NSNumber *)front back:(nullable NSNumber *)back
    NS_SWIFT_NAME(fullHdAvailable(front:back:));

/// The most a call's video climbs to with `choice` in force, and the rate of a video recorded in the app: kbit/s, 2000
/// for HD and 4000 for Full HD.
+ (NSInteger)ceilingKbpsForChoice:(OCTCameraQualityChoice)choice NS_SWIFT_NAME(ceilingKbps(for:));

/// The box a video recorded in the app is fitted into with `choice` in force, either way it stands: its long side by
/// its short side, 1280 by 720 for HD and 1920 by 1080 for Full HD.
+ (CGSize)videoBoxForChoice:(OCTCameraQualityChoice)choice NS_SWIFT_NAME(videoBox(for:));

/// The sizes the camera of a call is asked for with `choice` in force (AVCaptureSessionPreset), the first it can give:
/// 1920x1080, 1280x720 then 640x480 for Full HD; 1280x720 then 640x480 for HD.
+ (NSArray<NSString *> *)capturePresetsForChoice:(OCTCameraQualityChoice)choice NS_SWIFT_NAME(capturePresets(for:));

/// Task 55 (29.12.2026): the sides of the square formats the front camera that stands upright is asked for in a call
/// with `choice` in force, the first it gives (OCTCameraShape): 1920 then 1280 for Full HD, 1280 for HD.
+ (NSArray<NSNumber *> *)squareSidesForChoice:(OCTCameraQualityChoice)choice NS_SWIFT_NAME(squareSides(for:));

@end

NS_ASSUME_NONNULL_END
