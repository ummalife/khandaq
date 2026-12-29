// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <CoreMedia/CoreMedia.h>

#import "OCTCameraChoice.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (task 55, 29.12.2026): what OCTCameraShape reads of a format of a camera. AVCaptureDeviceFormat answers it
 * (OCTCameraShape.m); a test answers with a made-up format.
 */
@protocol OCTCameraShapeFormat <NSObject>

/// The size of the format's pictures, unturned, as its description gives it.
@property (nonatomic, readonly) CMVideoDimensions octDimensions;

/// The shapes the format switches its pictures to while the camera runs (supportedDynamicAspectRatios, iOS 26 and
/// later); empty for a format that switches none, and before iOS 26.
@property (nonatomic, readonly) NSArray<NSString *> *octRatios;

/// Whether one of the ranges of its frame rates holds 30 a second.
@property (nonatomic, readonly) BOOL octTakes30;

/// Whether its pictures are of 8 bits, 4:2:0 in two planes (420v or 420f), as a call and a group's video take them.
@property (nonatomic, readonly) BOOL octEightBit;

@end

/**
 * KHANDAQ (task 55, 29.12.2026): what OCTCameraShape asks of a camera, over what OCTCameraChoice reads of it.
 * AVCaptureDevice answers it (OCTCameraShape.m); a test answers with a made-up camera.
 */
@protocol OCTCameraShapeTarget <OCTCameraChoiceCandidate>

/// The camera's formats, in the system's order.
@property (nonatomic, readonly) NSArray<id<OCTCameraShapeFormat>> *octFormats;

/// The format the camera gives its pictures in now.
@property (nonatomic, readonly, nullable) id<OCTCameraShapeFormat> octActiveFormat;

/// The shape its pictures have now; nil where its format switches none.
@property (nonatomic, readonly, nullable) NSString *octRatioNow;

- (BOOL)lockForConfiguration:(NSError *_Nullable *_Nullable)outError;
- (void)unlockForConfiguration;

/// Makes `format`, one of octFormats, the camera's, at 30 frames a second at most, while the camera is locked.
- (void)octUseFormat:(id<OCTCameraShapeFormat>)format NS_SWIFT_NAME(octUse(_:));

/// Switches the pictures to `ratio`, one of the shapes of the camera's format, while the camera is locked; `done` is
/// told, on a queue of the camera's, once the pictures have it, or with the error that stopped it.
- (void)octSwitchToRatio:(NSString *)ratio done:(void (^)(NSError *_Nullable error))done
    NS_SWIFT_NAME(octSwitch(toRatio:done:));

@end

/// A format of a camera of the system answers what OCTCameraShape reads of it (OCTCameraShape.m).
@interface AVCaptureDeviceFormat (OCTCameraShape) <OCTCameraShapeFormat>
@end

/// A camera of the system answers what OCTCameraShape asks of it (OCTCameraShape.m).
@interface AVCaptureDevice (OCTCameraShape) <OCTCameraShapeTarget>
@end

/**
 * KHANDAQ (task 55, 29.12.2026): what OCTCameraShape asks of a capture session as it gives it a camera.
 * AVCaptureSession answers it (OCTCameraShape.m); a test answers with a made-up session.
 */
@protocol OCTCameraShapeSession <NSObject>

/// The session's preset now.
@property (nonatomic, readonly) NSString *octPreset;

/// Whether the session can take `preset` with the cameras it holds (canSetSessionPreset:).
- (BOOL)octCanSetPreset:(NSString *)preset NS_SWIFT_NAME(octCanSet(_:));

/// Sets `preset`, which octCanSetPreset: said the session can take.
- (void)octSetPreset:(NSString *)preset NS_SWIFT_NAME(octSet(_:));

/// Adds `camera` where the session takes it (canAddInput:); NO where it does not, or where the camera does not open.
- (BOOL)octAddCamera:(id<OCTCameraShapeTarget>)camera NS_SWIFT_NAME(octAdd(_:));

/// Takes `camera`, which the session holds, out of it.
- (void)octRemoveCamera:(id<OCTCameraShapeTarget>)camera NS_SWIFT_NAME(octRemove(_:));

@end

/// A capture session of the system answers what OCTCameraShape asks of it (OCTCameraShape.m).
@interface AVCaptureSession (OCTCameraShape) <OCTCameraShapeSession>
@end

/// Whose pictures OCTCameraShape stands up.
typedef NS_ENUM(NSInteger, OCTCameraShapeUse) {
    /// A call: 9x16 of a square of the side of Camera quality (OCTCameraQuality squareSidesForChoice:).
    OCTCameraShapeUseCall = 0,
    /// A group's live video: 3x4 of a square of 1280, 960x1280, which the group's 480x640 takes whole.
    OCTCameraShapeUseGroupVideo,
    /// A video message: no square and no shape are asked; its writer cuts the circle of whatever shape comes.
    OCTCameraShapeUseVideoMessage,
};

/// What OCTCameraShape did with a camera, as its line in the log says.
typedef NS_ENUM(NSInteger, OCTCameraShapeStep) {
    /// Not the front camera that stands upright: nothing asked; the camera keeps its preset, as before.
    OCTCameraShapeStepNotUpright = 0,
    /// No square format fits: nothing asked; the preset.
    OCTCameraShapeStepNoFormat,
    /// The square format and the tall shape are the camera's already.
    OCTCameraShapeStepAlreadyTall,
    /// The camera could not be locked for its configuration: nothing asked; the preset.
    OCTCameraShapeStepNotLocked,
    /// The camera refused the format or the shape with an exception; `done` is told its reason; the preset.
    OCTCameraShapeStepRefused,
    /// The square format was set and the tall shape asked.
    OCTCameraShapeStepAsked,
};

/// The lines of the smallest format a camera that takes no preset of its session is given: those of 640x480, the
/// smallest preset a call, a group's live video and a video message ask.
static const int32_t OCTCameraShapeFormatLines = 480;

/// How a session took its camera (takeCamera:wideAngle:intoSession:presets:tall:taken:), as its line in the log says.
typedef NS_ENUM(NSInteger, OCTCameraShapeWay) {
    /// No camera could be added: the session holds none.
    OCTCameraShapeWayNoCamera = 0,
    /// The camera took its square and its tall shape in place of a preset.
    OCTCameraShapeWayTall,
    /// The camera with the first preset the session can take with it.
    OCTCameraShapeWayPreset,
    /// The camera took no preset: the wide-angle camera at its side in its place, with the first it takes, the camera
    /// taken before 29.12.2026.
    OCTCameraShapeWayWideAngle,
    /// No camera took a preset: the first the session could add, with the smallest format of
    /// OCTCameraShapeFormatLines lines or more (indexOfSmallestFormatOfLines:among:).
    OCTCameraShapeWayFormat,
    /// No preset was taken, and no format was set: the format the camera has.
    OCTCameraShapeWayOwnFormat,
};

/**
 * KHANDAQ (task 55, 29.12.2026): on an upright phone the pictures of the front camera that stands upright
 * (OCTCameraChoiceCandidate octStandsUpright) stand taller than wide, as other phones' do. By Apple's account (WWDC26,
 * session 341), not seen here, as the simulator has no camera: that camera's square sensor is mounted upright, so its
 * pictures are level at the turn of 0 (OCTCaptureLevel), and its square formats, 1280 up to 4032 a side, switch the
 * shape of their pictures while it runs (dynamicAspectRatio, iOS 26), cutting it out of the square. With a preset its
 * pictures stood wider than tall on an upright phone (task 55, 28.12.2026). So in place of the preset that camera takes
 * the smallest square format of the side wanted or larger that switches to the tall shape, takes 30 frames a second
 * and gives 8 bits 4:2:0, and is asked for that shape: 9x16 for a call, 3x4 for a group's video, whose 480x640 takes
 * it whole. A phone held on its side turns them wider than tall by the level. Every other camera, and that one where no
 * square format fits, keeps its preset and the pictures it gave.
 *
 * A session takes its camera in one place (takeCamera:intoSession:presets:forUse:), a call's, a group's live video's
 * and a video message's: the camera first, then its square or its preset, set only where the session can take it
 * with that camera, as no camera is known here to give every preset. Where the camera takes none, the wide-angle
 * camera at its side takes its place, the camera taken before; where that one is not there either, the smallest
 * format of 480 lines or more. The session holds a camera wherever one at that side can be added.
 */
@interface OCTCameraShape : NSObject

/**
 * The index in `formats` of the square format taken: for each side of `sides` in turn, the smallest square format of
 * that side or larger whose shapes hold `ratio`, that takes 30 frames a second and gives 8 bits 4:2:0, the first of
 * those of that size; NSNotFound where none fits for any side.
 */
+ (NSUInteger)indexOfFormatWithSides:(NSArray<NSNumber *> *)sides
                               ratio:(NSString *)ratio
                               among:(NSArray<id<OCTCameraShapeFormat>> *)formats
    NS_SWIFT_NAME(indexOfFormat(sides:ratio:among:));

/**
 * Asks `camera`, where it is the front camera that stands upright, for the square format of
 * indexOfFormatWithSides:ratio:among: and for its pictures in `ratio`, under one lock of its configuration, the format
 * first. Where `kept`, the session keeping the camera's own format (AVCaptureSessionPresetInputPriority), the format is
 * not set again where it is the camera's, and nothing is asked where the shape is too; else both are set, so that the
 * session's preset gives way to them. `done` is told as the camera tells it, or at once with the reason of a refusal.
 * What was done; never throws. Any thread.
 */
+ (OCTCameraShapeStep)standUpPicturesOfCamera:(id<OCTCameraShapeTarget>)camera
                                        sides:(NSArray<NSNumber *> *)sides
                                        ratio:(NSString *)ratio
                                         kept:(BOOL)kept
                                         done:(nullable void (^)(NSError *_Nullable error))done
    NS_SWIFT_NAME(standUpPictures(of:sides:ratio:kept:done:));

/**
 * Whether a call takes Full HD of `camera`: of the front camera that stands upright, where a square format of 1920 or
 * larger switches to 9x16 (indexOfFormatWithSides:ratio:among:); of every other camera, `preset`, whether its preset
 * of 1920x1080 is given. iOS 26 and later; `preset` before.
 */
+ (BOOL)fullHdOfCamera:(id<OCTCameraShapeTarget>)camera preset:(BOOL)preset NS_SWIFT_NAME(fullHd(of:preset:));

/**
 * The index in `formats` of the smallest format, by its pixels, whose shorter side is `lines` or more, that takes 30
 * frames a second and gives 8 bits 4:2:0, the first of those of its size; NSNotFound where none does.
 */
+ (NSUInteger)indexOfSmallestFormatOfLines:(int32_t)lines among:(NSArray<id<OCTCameraShapeFormat>> *)formats
    NS_SWIFT_NAME(indexOfSmallestFormat(lines:among:));

/**
 * Sets up `camera`, which `session` holds: where `tall` says the camera took its square and its tall shape, no preset
 * is set over them (Tall); else the first of `presets` the session can take with it, set only where octCanSetPreset:
 * says so (Preset); where it can take none, nothing is set (OwnFormat). `tall` is told whether the session keeps the
 * camera's own format, its preset AVCaptureSessionPresetInputPriority (standUpPicturesOfCamera:sides:ratio:kept:done:).
 * Never throws.
 */
+ (OCTCameraShapeWay)setUpCamera:(id<OCTCameraShapeTarget>)camera
                       inSession:(id<OCTCameraShapeSession>)session
                         presets:(NSArray<NSString *> *)presets
                            tall:(nullable BOOL (^)(id<OCTCameraShapeTarget> camera, BOOL kept))tall
    NS_SWIFT_NAME(setUp(_:in:presets:tall:));

/**
 * Gives `session`, which holds no camera, a camera: the camera first, then its square or its preset. The session's
 * preset goes back to High where it is another, which every camera takes, so that the preset of the camera before
 * stands not in the way. `camera` is added and set up (setUpCamera:inSession:presets:tall:); where it is not added or
 * takes no preset, `wideAngle`, where it is another, takes its place with the first preset it takes, nothing asked of
 * its shape (WideAngle). Where neither takes a preset, the first of them the session could add is added again with
 * the smallest format of OCTCameraShapeFormatLines lines or more (indexOfSmallestFormatOfLines:among:), set under a
 * lock of its configuration (Format), else with the format it has (OwnFormat). `taken` is told the camera the session
 * holds; nil where it holds none (NoCamera). Never throws.
 */
+ (OCTCameraShapeWay)takeCamera:(nullable id<OCTCameraShapeTarget>)camera
                      wideAngle:(nullable id<OCTCameraShapeTarget>)wideAngle
                    intoSession:(id<OCTCameraShapeSession>)session
                        presets:(NSArray<NSString *> *)presets
                           tall:(nullable BOOL (^)(id<OCTCameraShapeTarget> camera, BOOL kept))tall
                          taken:(id<OCTCameraShapeTarget> _Nullable *_Nullable)taken
    NS_SWIFT_NAME(take(_:wideAngle:into:presets:tall:taken:));

/**
 * takeCamera:wideAngle:intoSession:presets:tall:taken: of `camera` into `session`, which holds no camera, for `use`,
 * with the wide-angle camera at its side (OCTCameraChoice wideAngleCameraAtPosition:) where that is another. A call
 * and a group's live video ask the front camera that stands upright for its square and its tall shape, from iOS 26
 * (standUpPicturesOfCamera:sides:ratio:kept:done:): 9x16 of the sides of Camera quality for a call
 * (OCTCameraQuality squareSidesForChoice:), 3x4 of 1280 for a group, whose 480x640 takes it whole; a video message asks
 * none. One line in the log for the session, of Warn, which a Release build writes too: the use, the side, the type
 * and the format of the camera, its square formats, what was asked and done, with the camera's answer and the size of
 * its pictures where it was asked, and the way the session took. The camera the session holds; nil where it holds
 * none, or where `camera` is nil. Within the session's configuration where it runs.
 */
+ (nullable AVCaptureDevice *)takeCamera:(nullable AVCaptureDevice *)camera
                             intoSession:(nullable AVCaptureSession *)session
                                 presets:(NSArray<AVCaptureSessionPreset> *)presets
                                  forUse:(OCTCameraShapeUse)use;

/**
 * setUpCamera:inSession:presets:tall: of `camera`, which `session` holds, for `use`, asked as
 * takeCamera:intoSession:presets:forUse: asks it, with its one line in the log; nothing where `camera` is nil. A call
 * as it starts, for Camera quality as it is then.
 */
+ (void)setUpCameraInUse:(nullable AVCaptureDevice *)camera
               ofSession:(nullable AVCaptureSession *)session
                 presets:(NSArray<AVCaptureSessionPreset> *)presets
                  forUse:(OCTCameraShapeUse)use;

@end

NS_ASSUME_NONNULL_END
