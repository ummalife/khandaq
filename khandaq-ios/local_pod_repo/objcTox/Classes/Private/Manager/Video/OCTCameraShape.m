// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCameraShape.h"
#import "OCTCameraQuality.h"
#import "OCTLogging.h"

@import AVFoundation;

/**
 * KHANDAQ (task 55, 29.12.2026): the one line of a session in the log, of Warn, which a Release build writes too
 * (LOG_LEVEL_DEF): what the camera was asked and did, its answer where it was asked its shape, and the way the session
 * took. Written once, when the way is known and, where the camera was asked, its answer too, whichever comes last and
 * on whichever queue. Nothing of the person.
 */
@interface OCTCameraShapeLine : NSObject

- (instancetype)initWithAbout:(NSString *)about;

/// What standUpPicturesOfCamera:sides:ratio:kept:done: did with the camera.
- (void)tellStep:(OCTCameraShapeStep)step;

/// The camera's answer to the shape asked: nil where it has it, else the error that stopped it.
- (void)tellAnswer:(nullable NSError *)error ofCamera:(nullable AVCaptureDevice *)camera;

/// The way the session took its camera, in words.
- (void)tellWay:(NSString *)way;

@end

@implementation OCTCameraShapeLine {
    NSString *_about;
    NSString *_done;
    NSString *_answer;
    NSString *_way;
    BOOL _asked;
    BOOL _written;
}

- (instancetype)initWithAbout:(NSString *)about
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _about = [about copy];
    return self;
}

- (void)tellStep:(OCTCameraShapeStep)step
{
    @synchronized(self) {
        _done = [OCTCameraShapeLine wordsForStep:step];
        _asked = (step == OCTCameraShapeStepAsked);
        [self writeWhenWhole];
    }
}

- (void)tellAnswer:(NSError *)error ofCamera:(AVCaptureDevice *)camera
{
    NSString *pictures = [OCTCameraShapeLine sizeOfPicturesOf:camera];
    NSString *answer = error ? [NSString stringWithFormat:@"not done: %@", error]
                             : [NSString stringWithFormat:@"done, pictures %@", pictures];
    @synchronized(self) {
        _answer = answer;
        [self writeWhenWhole];
    }
}

- (void)tellWay:(NSString *)way
{
    @synchronized(self) {
        _way = [way copy];
        [self writeWhenWhole];
    }
}

/// Under the lock of self.
- (void)writeWhenWhole
{
    if (_written || ! _way || (_asked && ! _answer)) {
        return;
    }
    _written = YES;
    NSString *done = _done ?: @"nothing asked";
    if (_answer) {
        OCTLogWarn(@"%@: %@: %@; way: %@", _about, done, _answer, _way);
    }
    else {
        OCTLogWarn(@"%@: %@; way: %@", _about, done, _way);
    }
}

+ (NSString *)wordsForStep:(OCTCameraShapeStep)step
{
    switch (step) {
        case OCTCameraShapeStepNotUpright:
            return @"it does not stand upright";
        case OCTCameraShapeStepNoFormat:
            return @"no square fits";
        case OCTCameraShapeStepAlreadyTall:
            return @"the square and the shape are its already";
        case OCTCameraShapeStepNotLocked:
            return @"it could not be locked; nothing asked";
        case OCTCameraShapeStepRefused:
            return @"it refused";
        case OCTCameraShapeStepAsked:
            return @"asked";
    }
    return @"";
}

/// The size of the pictures `camera` gives in the shape it switched them to.
+ (NSString *)sizeOfPicturesOf:(nullable AVCaptureDevice *)camera
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        if (camera) {
            const CMVideoDimensions size = camera.dynamicDimensions;
            return [NSString stringWithFormat:@"%dx%d", size.width, size.height];
        }
    }
#endif
    return @"unknown";
}

@end

@implementation AVCaptureDeviceFormat (OCTCameraShape)

- (CMVideoDimensions)octDimensions
{
    if (! self.formatDescription) {
        return (CMVideoDimensions) {0, 0};
    }
    return CMVideoFormatDescriptionGetDimensions(self.formatDescription);
}

- (NSArray<NSString *> *)octRatios
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        return self.supportedDynamicAspectRatios ?: @[];
    }
#endif
    return @[];
}

- (BOOL)octTakes30
{
    for (AVFrameRateRange *range in self.videoSupportedFrameRateRanges) {
        if ((range.minFrameRate <= 30.0) && (range.maxFrameRate >= 30.0)) {
            return YES;
        }
    }
    return NO;
}

- (BOOL)octEightBit
{
    if (! self.formatDescription) {
        return NO;
    }
    const FourCharCode subtype = CMFormatDescriptionGetMediaSubType(self.formatDescription);
    return (subtype == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange) ||
           (subtype == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange);
}

@end

@implementation AVCaptureDevice (OCTCameraShape)

- (NSArray<id<OCTCameraShapeFormat>> *)octFormats
{
    return self.formats;
}

- (id<OCTCameraShapeFormat>)octActiveFormat
{
    return self.activeFormat;
}

- (NSString *)octRatioNow
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        return self.dynamicAspectRatio;
    }
#endif
    return nil;
}

- (void)octUseFormat:(id<OCTCameraShapeFormat>)format
{
    // The session's preset gives way to the format (AVCaptureSessionPresetInputPriority) until a preset is set again.
    self.activeFormat = (AVCaptureDeviceFormat *)format;
    self.activeVideoMinFrameDuration = CMTimeMake(1, 30);
}

- (void)octSwitchToRatio:(NSString *)ratio done:(void (^)(NSError *))done
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        [self setDynamicAspectRatio:ratio completionHandler:^(CMTime syncTime, NSError *error) {
            (void)syncTime;
            done(error);
        }];
        return;
    }
#endif
    done([NSError errorWithDomain:@"OCTCameraShape"
                             code:1
                         userInfo:@{NSLocalizedDescriptionKey: @"no shape is switched before iOS 26"}]);
}

@end

@implementation AVCaptureSession (OCTCameraShape)

- (NSString *)octPreset
{
    return self.sessionPreset;
}

- (BOOL)octCanSetPreset:(NSString *)preset
{
    return [self canSetSessionPreset:preset];
}

- (void)octSetPreset:(NSString *)preset
{
    self.sessionPreset = preset;
}

- (BOOL)octAddCamera:(id<OCTCameraShapeTarget>)camera
{
    if (! [(id)camera isKindOfClass:[AVCaptureDevice class]]) {
        return NO;
    }
    NSError *error = nil;
    AVCaptureDeviceInput *input = [AVCaptureDeviceInput deviceInputWithDevice:(AVCaptureDevice *)camera error:&error];
    if (! input || ! [self canAddInput:input]) {
        return NO;
    }
    [self addInput:input];
    return YES;
}

- (void)octRemoveCamera:(id<OCTCameraShapeTarget>)camera
{
    for (AVCaptureInput *input in self.inputs) {
        if ([input isKindOfClass:[AVCaptureDeviceInput class]] &&
            ((id)((AVCaptureDeviceInput *)input).device == (id)camera)) {
            [self removeInput:input];
        }
    }
}

@end

@implementation OCTCameraShape

+ (NSUInteger)indexOfFormatWithSides:(NSArray<NSNumber *> *)sides
                               ratio:(NSString *)ratio
                               among:(NSArray<id<OCTCameraShapeFormat>> *)formats
{
    for (NSNumber *side in sides) {
        const int32_t wanted = side.intValue;
        NSUInteger taken = NSNotFound;
        int32_t takenSide = 0;
        for (NSUInteger index = 0; index < formats.count; index++) {
            id<OCTCameraShapeFormat> format = formats[index];
            const CMVideoDimensions size = format.octDimensions;
            // A square, of the side wanted or larger, that switches to the shape, takes 30 frames a second and gives
            // 8 bits 4:2:0.
            if (size.width != size.height) {
                continue;
            }
            if (size.width < wanted) {
                continue;
            }
            if (! [format.octRatios containsObject:ratio]) {
                continue;
            }
            if (! format.octTakes30) {
                continue;
            }
            if (! format.octEightBit) {
                continue;
            }
            // The smallest such, the first of its size.
            if ((taken == NSNotFound) || (size.width < takenSide)) {
                taken = index;
                takenSide = size.width;
            }
        }
        if (taken != NSNotFound) {
            return taken;
        }
    }
    return NSNotFound;
}

+ (OCTCameraShapeStep)standUpPicturesOfCamera:(id<OCTCameraShapeTarget>)camera
                                        sides:(NSArray<NSNumber *> *)sides
                                        ratio:(NSString *)ratio
                                         kept:(BOOL)kept
                                         done:(void (^)(NSError *))done
{
    if ((camera.position != AVCaptureDevicePositionFront) || ! camera.octStandsUpright) {
        return OCTCameraShapeStepNotUpright;
    }
    NSArray<id<OCTCameraShapeFormat>> *formats = camera.octFormats;
    const NSUInteger index = [self indexOfFormatWithSides:sides ratio:ratio among:formats];
    if (index == NSNotFound) {
        return OCTCameraShapeStepNoFormat;
    }
    id<OCTCameraShapeFormat> format = formats[index];
    // A square in use is the camera's only where the session keeps the camera's own format; else the session's preset
    // would take its place, and the square is set again so that the preset gives way to it.
    const BOOL formatInUse = kept && [camera.octActiveFormat isEqual:format];
    if (formatInUse && [camera.octRatioNow isEqualToString:ratio]) {
        return OCTCameraShapeStepAlreadyTall;
    }
    if (! [camera lockForConfiguration:nil]) {
        return OCTCameraShapeStepNotLocked;
    }
    NSError *refusal = nil;
    @try {
        // The format first: a shape is one of the shapes of the format in use.
        if (! formatInUse) {
            [camera octUseFormat:format];
        }
        [camera octSwitchToRatio:ratio done:^(NSError *error) {
            if (done) {
                done(error);
            }
        }];
    }
    @catch (NSException *exception) {
        refusal = [NSError errorWithDomain:@"OCTCameraShape"
                                      code:2
                                  userInfo:@{NSLocalizedDescriptionKey: exception.reason ?: exception.name}];
    }
    @finally {
        [camera unlockForConfiguration];
    }
    if (! refusal) {
        return OCTCameraShapeStepAsked;
    }
    if (done) {
        done(refusal);
    }
    return OCTCameraShapeStepRefused;
}

+ (BOOL)fullHdOfCamera:(id<OCTCameraShapeTarget>)camera preset:(BOOL)preset
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        if ((camera.position == AVCaptureDevicePositionFront) && camera.octStandsUpright) {
            // The side of Full HD (OCTCameraQuality squareSidesForChoice:), in the shape of a call.
            const NSUInteger index = [self indexOfFormatWithSides:@[@1920]
                                                            ratio:AVCaptureAspectRatio9x16
                                                            among:camera.octFormats];
            return index != NSNotFound;
        }
    }
#endif
    return preset;
}

+ (NSUInteger)indexOfSmallestFormatOfLines:(int32_t)lines among:(NSArray<id<OCTCameraShapeFormat>> *)formats
{
    NSUInteger taken = NSNotFound;
    int64_t takenPixels = 0;
    for (NSUInteger index = 0; index < formats.count; index++) {
        id<OCTCameraShapeFormat> format = formats[index];
        const CMVideoDimensions size = format.octDimensions;
        // Of the lines wanted or more, as the preset of 640x480 gave them, at 30 frames a second in 8 bits 4:2:0.
        if (MIN(size.width, size.height) < lines) {
            continue;
        }
        if (! format.octTakes30) {
            continue;
        }
        if (! format.octEightBit) {
            continue;
        }
        // The smallest by its pixels, the first of its size.
        const int64_t pixels = (int64_t)size.width * (int64_t)size.height;
        if ((taken == NSNotFound) || (pixels < takenPixels)) {
            taken = index;
            takenPixels = pixels;
        }
    }
    return taken;
}

+ (OCTCameraShapeWay)setUpCamera:(id<OCTCameraShapeTarget>)camera
                       inSession:(id<OCTCameraShapeSession>)session
                         presets:(NSArray<NSString *> *)presets
                            tall:(BOOL (^)(id<OCTCameraShapeTarget>, BOOL))tall
{
    // The square and the tall shape in place of a preset, which is never set over them. The session keeps the
    // camera's own format once a format is set (InputPriority); a session that does not would give its preset's.
#if TARGET_OS_IPHONE
    const BOOL kept = [session.octPreset isEqualToString:AVCaptureSessionPresetInputPriority];
#else
    const BOOL kept = NO;
#endif
    if (tall && tall(camera, kept)) {
        return OCTCameraShapeWayTall;
    }
    // Else the first preset the session can take with this camera; none it cannot.
    for (NSString *preset in presets) {
        if ([session octCanSetPreset:preset]) {
            [session octSetPreset:preset];
            return OCTCameraShapeWayPreset;
        }
    }
    return OCTCameraShapeWayOwnFormat;
}

+ (OCTCameraShapeWay)takeCamera:(id<OCTCameraShapeTarget>)camera
                      wideAngle:(id<OCTCameraShapeTarget>)wideAngle
                    intoSession:(id<OCTCameraShapeSession>)session
                        presets:(NSArray<NSString *> *)presets
                           tall:(BOOL (^)(id<OCTCameraShapeTarget>, BOOL))tall
                          taken:(id<OCTCameraShapeTarget> *)taken
{
    if (taken) {
        *taken = nil;
    }
    // The preset of the camera before stands not in the way of this one: High, which every camera takes.
    if (! [session.octPreset isEqualToString:AVCaptureSessionPresetHigh] &&
        [session octCanSetPreset:AVCaptureSessionPresetHigh]) {
        [session octSetPreset:AVCaptureSessionPresetHigh];
    }
    NSMutableArray<id<OCTCameraShapeTarget>> *cameras = [NSMutableArray array];
    if (camera) {
        [cameras addObject:camera];
    }
    if (wideAngle && (wideAngle != camera)) {
        [cameras addObject:wideAngle];
    }
    // The camera first, then its square or its preset; where it takes no preset, the wide-angle camera in its place,
    // nothing asked of its shape.
    NSMutableArray<id<OCTCameraShapeTarget>> *added = [NSMutableArray array];
    for (id<OCTCameraShapeTarget> candidate in cameras) {
        if (! [session octAddCamera:candidate]) {
            continue;
        }
        const OCTCameraShapeWay way =
            [self setUpCamera:candidate inSession:session presets:presets tall:((candidate == camera) ? tall : nil)];
        if (way != OCTCameraShapeWayOwnFormat) {
            if (taken) {
                *taken = candidate;
            }
            return ((candidate == camera) || (way != OCTCameraShapeWayPreset)) ? way : OCTCameraShapeWayWideAngle;
        }
        [session octRemoveCamera:candidate];
        [added addObject:candidate];
    }
    // No camera took a preset: the first the session could add, with the smallest format of the lines of 640x480.
    id<OCTCameraShapeTarget> first = added.firstObject;
    if (! first || ! [session octAddCamera:first]) {
        return OCTCameraShapeWayNoCamera;
    }
    if (taken) {
        *taken = first;
    }
    return [self useSmallestFormatOfCamera:first] ? OCTCameraShapeWayFormat : OCTCameraShapeWayOwnFormat;
}

+ (AVCaptureDevice *)takeCamera:(AVCaptureDevice *)camera
                    intoSession:(AVCaptureSession *)session
                        presets:(NSArray<AVCaptureSessionPreset> *)presets
                         forUse:(OCTCameraShapeUse)use
{
    if (! camera || ! session) {
        return nil;
    }
    // The camera taken before at that side, where it is another (OCTCameraChoice).
    AVCaptureDevice *wideAngle = [OCTCameraChoice wideAngleCameraAtPosition:camera.position];
    if ([wideAngle.uniqueID isEqualToString:camera.uniqueID]) {
        wideAngle = nil;
    }
    OCTCameraShapeLine *line = [self lineOfCamera:camera forUse:use];
    id<OCTCameraShapeTarget> taken = nil;
    const OCTCameraShapeWay way = [self takeCamera:camera
                                         wideAngle:wideAngle
                                       intoSession:session
                                           presets:presets
                                              tall:[self tallForUse:use camera:camera line:line]
                                             taken:&taken];
    AVCaptureDevice *device = [(id)taken isKindOfClass:[AVCaptureDevice class]] ? (AVCaptureDevice *)taken : nil;
    [line tellWay:[self wordsForWay:way ofCamera:device inSession:session]];
    return device;
}

+ (void)setUpCameraInUse:(AVCaptureDevice *)camera
               ofSession:(AVCaptureSession *)session
                 presets:(NSArray<AVCaptureSessionPreset> *)presets
                  forUse:(OCTCameraShapeUse)use
{
    if (! camera || ! session) {
        return;
    }
    OCTCameraShapeLine *line = [self lineOfCamera:camera forUse:use];
    const OCTCameraShapeWay way = [self setUpCamera:camera
                                          inSession:session
                                            presets:presets
                                               tall:[self tallForUse:use camera:camera line:line]];
    [line tellWay:[self wordsForWay:way ofCamera:camera inSession:session]];
}

#pragma mark - Private

/// Gives `camera`, which takes no preset, the smallest format of OCTCameraShapeFormatLines lines or more under a lock
/// of its configuration; NO where none fits, or where it could not be locked or refused the format.
+ (BOOL)useSmallestFormatOfCamera:(id<OCTCameraShapeTarget>)camera
{
    NSArray<id<OCTCameraShapeFormat>> *formats = camera.octFormats;
    const NSUInteger index = [self indexOfSmallestFormatOfLines:OCTCameraShapeFormatLines among:formats];
    if (index == NSNotFound) {
        return NO;
    }
    if (! [camera lockForConfiguration:nil]) {
        return NO;
    }
    BOOL used = YES;
    @try {
        [camera octUseFormat:formats[index]];
    }
    @catch (NSException *exception) {
        (void)exception;
        used = NO;
    }
    @finally {
        [camera unlockForConfiguration];
    }
    return used;
}

/// What asks `camera` for its square and its tall shape for `use`, telling `line` what was done and the camera's
/// answer: 9x16 of the sides of Camera quality for a call, 3x4 of 1280 for a group's live video, whose 480x640 takes it
/// whole; nil for a video message, which asks none, and before iOS 26.
+ (nullable BOOL (^)(id<OCTCameraShapeTarget>, BOOL))tallForUse:(OCTCameraShapeUse)use
                                                        camera:(AVCaptureDevice *)camera
                                                          line:(OCTCameraShapeLine *)line
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        NSString *ratio = [self ratioForUse:use];
        if (! ratio) {
            return nil;
        }
        NSArray<NSNumber *> *sides = [self sidesForUse:use];
        __weak AVCaptureDevice *weakCamera = camera;
        return ^BOOL (id<OCTCameraShapeTarget> candidate, BOOL kept) {
            const OCTCameraShapeStep step = [OCTCameraShape standUpPicturesOfCamera:candidate
                                                                              sides:sides
                                                                              ratio:ratio
                                                                               kept:kept
                                                                               done:^(NSError *error) {
                [line tellAnswer:error ofCamera:weakCamera];
            }];
            [line tellStep:step];
            return (step == OCTCameraShapeStepAsked) || (step == OCTCameraShapeStepAlreadyTall);
        };
    }
#endif
    (void)use;
    (void)camera;
    (void)line;
    return nil;
}

/// The shape asked for `use`: 9x16 for a call, 3x4 for a group's live video; none for a video message, and none before
/// iOS 26.
+ (nullable NSString *)ratioForUse:(OCTCameraShapeUse)use
{
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        switch (use) {
            case OCTCameraShapeUseCall:
                return AVCaptureAspectRatio9x16;
            case OCTCameraShapeUseGroupVideo:
                return AVCaptureAspectRatio3x4;
            case OCTCameraShapeUseVideoMessage:
                return nil;
        }
    }
#endif
    (void)use;
    return nil;
}

/// The sides of the square asked for `use`: those of Camera quality for a call, 1280 for a group's live video.
+ (NSArray<NSNumber *> *)sidesForUse:(OCTCameraShapeUse)use
{
    switch (use) {
        case OCTCameraShapeUseCall:
            return [OCTCameraQuality squareSidesForChoice:[OCTCameraQuality effectiveChoice]];
        case OCTCameraShapeUseGroupVideo:
            return @[@1280];
        case OCTCameraShapeUseVideoMessage:
            return @[];
    }
    return @[];
}

/// The line of a session for `use` of `camera`: the use, the side, the type and the format of the camera, its square
/// formats and what is asked. Nothing of the person.
+ (OCTCameraShapeLine *)lineOfCamera:(AVCaptureDevice *)camera forUse:(OCTCameraShapeUse)use
{
    NSString *asked = @"no square asked";
#if TARGET_OS_IPHONE
    if (@available(iOS 26.0, *)) {
        NSString *ratio = [self ratioForUse:use];
        if (ratio) {
            NSString *sides = [[self sidesForUse:use] componentsJoinedByString:@" or "];
            asked = [NSString stringWithFormat:@"%@ of %@", ratio, sides];
        }
    }
#endif
    const CMVideoDimensions format = camera.activeFormat.octDimensions;
    NSString *about = [NSString stringWithFormat:@"camera shape, %@: %@ camera %@, format %dx%d, squares [%@], %@",
                       [self nameOfUse:use], [self nameOfSide:camera.position], camera.deviceType, format.width,
                       format.height, [self squaresOfCamera:camera], asked];
    return [[OCTCameraShapeLine alloc] initWithAbout:about];
}

/// The way a session took its camera, `camera` the one it holds, in words.
+ (NSString *)wordsForWay:(OCTCameraShapeWay)way
                 ofCamera:(nullable AVCaptureDevice *)camera
                inSession:(AVCaptureSession *)session
{
    const CMVideoDimensions format = camera ? camera.activeFormat.octDimensions : (CMVideoDimensions) {0, 0};
    switch (way) {
        case OCTCameraShapeWayNoCamera:
            return @"no camera could be added";
        case OCTCameraShapeWayTall:
            return @"the square in place of a preset";
        case OCTCameraShapeWayPreset:
            return [NSString stringWithFormat:@"the preset %@", session.sessionPreset];
        case OCTCameraShapeWayWideAngle:
            return [NSString stringWithFormat:@"the wide-angle camera in its place with the preset %@, as before",
                    session.sessionPreset];
        case OCTCameraShapeWayFormat:
            return [NSString stringWithFormat:@"no camera took a preset; the smallest format of %d lines or more, "
                                               @"%dx%d",
                    OCTCameraShapeFormatLines, format.width, format.height];
        case OCTCameraShapeWayOwnFormat:
            return [NSString stringWithFormat:@"no preset and no format set; the session's preset %@, format %dx%d",
                    session.sessionPreset, format.width, format.height];
    }
    return @"";
}

+ (NSString *)nameOfUse:(OCTCameraShapeUse)use
{
    switch (use) {
        case OCTCameraShapeUseCall:
            return @"call";
        case OCTCameraShapeUseGroupVideo:
            return @"group video";
        case OCTCameraShapeUseVideoMessage:
            return @"video message";
    }
    return @"other";
}

/// The square formats of `camera`, each once: its side, the shapes it switches to, whether it takes 30 frames a second
/// and whether it gives 8 bits 4:2:0.
+ (NSString *)squaresOfCamera:(AVCaptureDevice *)camera
{
    NSMutableOrderedSet<NSString *> *squares = [NSMutableOrderedSet orderedSet];
    for (AVCaptureDeviceFormat *format in camera.formats) {
        const CMVideoDimensions size = format.octDimensions;
        if ((size.width != size.height) || (size.width <= 0)) {
            continue;
        }
        [squares addObject:[NSString stringWithFormat:@"%d %@%@%@", size.width,
                            [format.octRatios componentsJoinedByString:@"/"],
                            format.octTakes30 ? @" 30" : @" no 30",
                            format.octEightBit ? @" 8-bit" : @" not 8-bit"]];
    }
    return [squares.array componentsJoinedByString:@", "];
}

+ (NSString *)nameOfSide:(AVCaptureDevicePosition)position
{
    switch (position) {
        case AVCaptureDevicePositionFront:
            return @"front";
        case AVCaptureDevicePositionBack:
            return @"back";
        default:
            return @"other";
    }
}

@end

@implementation OCTCameraChoice (OCTCameraTake)

+ (AVCaptureDevice *)takeCamera:(AVCaptureDevice *)camera
                    intoSession:(AVCaptureSession *)session
                         preset:(AVCaptureSessionPreset)preset
{
    return [OCTCameraShape takeCamera:camera
                          intoSession:session
                              presets:@[preset]
                               forUse:OCTCameraShapeUseVideoMessage];
}

@end
