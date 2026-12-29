// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTVideoEngine.h"
#import "OCTVideoView.h"
#import "OCTPixelBufferPool.h"
#import "OCTManagerConstants.h"
#import "OCTLogging.h"
#import "OCTCaptureLevel.h"
#import "OCTCameraQuality.h"
#import "OCTCameraChoice.h"
#import "OCTCameraShape.h"
#import "OCTCallVideoLadder.h"
#import "OCTYuvScale.h"

@import AVFoundation;
@import CoreImage;
@import ImageIO;

static const OSType kPixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange;

@interface OCTVideoEngine () <AVCaptureVideoDataOutputSampleBufferDelegate>

@property (nonatomic, strong) AVCaptureSession *captureSession;
@property (nonatomic, strong) AVCaptureVideoDataOutput *dataOutput;
@property (nonatomic, strong) dispatch_queue_t processingQueue;
@property (nonatomic, strong) OCTVideoView *videoView;
@property (nonatomic, weak) AVCaptureVideoPreviewLayer *previewLayer;
@property (nonatomic, assign) uint8_t *reusableUChromaPlane;
@property (nonatomic, assign) uint8_t *reusableVChromaPlane;
@property (nonatomic, assign) uint8_t *reusableYChromaPlane;
@property (strong, nonatomic) OCTPixelBufferPool *pixelPool;
@property (nonatomic, assign) NSUInteger sizeOfChromaPlanes;
@property (nonatomic, assign) NSUInteger sizeOfYPlane;
// KHANDAQ (task 23): the turn the frames we send are to have, clockwise in degrees (AVCaptureConnection's
// videoRotationAngle), and whether they come from the front camera. Written on the main thread, read on the
// processing queue for every frame.
@property (atomic, assign) CGFloat captureRotationAngle;
@property (atomic, assign) BOOL captureFromFrontCamera;
#if TARGET_OS_IPHONE
// The last orientation of the phone that says how it is held (upright, upside down, on either side); main thread.
@property (nonatomic, assign) UIDeviceOrientation lastHeldOrientation;
// Whether this engine asked UIDevice for orientation notifications; main thread.
@property (nonatomic, assign) BOOL generatesOrientationNotifications;
// KHANDAQ (task 55): the level of the camera in use, followed while video is sent (iOS 17 and later); main thread.
@property (nonatomic, strong, nullable) OCTCaptureLevel *captureLevel;
#endif
/// KHANDAQ (task 55): the size of the frames sent, by the rate; and what makes a frame smaller (processing queue).
@property (nonatomic, strong) OCTCallVideoLadder *videoLadder;
@property (nonatomic, strong) OCTYuvScale *yuvScale;
#if DEBUG
// KHANDAQ (task 33): the drawn camera of a walk (qaCallMediaOn): its timer, set and cleared on the processing queue and
// read by isSendingVideo from any thread, and the number of the next picture (processing queue).
@property (atomic, strong) dispatch_source_t qaFrameTimer;
@property (nonatomic, assign) NSUInteger qaFrameNumber;
// KHANDAQ (CALL-04): the drawn camera stands paused as an interrupted camera (qaPauseCamera:); processing queue.
@property (nonatomic, assign) BOOL qaCameraPaused;
#endif

@end

@implementation OCTVideoEngine

#pragma mark - Life cycle

- (instancetype)init
{
    self = [super init];
    if (! self) {
        return nil;
    }

    OCTLogVerbose(@"init");

    // Disabling captureSession for simulator due to bug in iOS 10.
    // See https://forums.developer.apple.com/thread/62230
#if ! TARGET_OS_SIMULATOR
    // KHANDAQ (task 55, 29.12.2026): no preset before the camera: the camera first, then its square or its preset
    // (setupAndReturnError:). A preset set before a camera that does not give it keeps that camera out of the session.
    _captureSession = [AVCaptureSession new];
    // KHANDAQ (CALL-04): the camera stops giving pictures while the system interrupts its session; the call is told.
    NSNotificationCenter *center = [NSNotificationCenter defaultCenter];
    [center addObserver:self
               selector:@selector(captureSessionWasInterrupted:)
                   name:AVCaptureSessionWasInterruptedNotification
                 object:_captureSession];
    [center addObserver:self
               selector:@selector(captureSessionInterruptionEnded:)
                   name:AVCaptureSessionInterruptionEndedNotification
                 object:_captureSession];
#endif

    _dataOutput = [AVCaptureVideoDataOutput new];
    _processingQueue = dispatch_queue_create("me.dvor.objcTox.OCTVideoEngineQueue", NULL);
    _pixelPool = [[OCTPixelBufferPool alloc] initWithFormat:kPixelFormat];
    _videoLadder = [OCTCallVideoLadder new];
    _yuvScale = [OCTYuvScale new];
    // Upright, from the front camera, until the main thread has looked at the phone and the screen.
    _captureRotationAngle = 90.0;
    _captureFromFrontCamera = YES;

    return self;
}

- (void)dealloc
{
    // KHANDAQ (audit): the Y-plane (the largest of the three, ~full-frame) was malloc'd on resize but
    // never freed here — a per-engine leak of ~1-2 MB. Free it alongside U/V.
    if (self.reusableYChromaPlane) {
        free(self.reusableYChromaPlane);
    }

    if (self.reusableUChromaPlane) {
        free(self.reusableUChromaPlane);
    }

    if (self.reusableVChromaPlane) {
        free(self.reusableVChromaPlane);
    }

    [[NSNotificationCenter defaultCenter] removeObserver:self];
#if TARGET_OS_IPHONE
    if (_generatesOrientationNotifications) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [[UIDevice currentDevice] endGeneratingDeviceOrientationNotifications];
        });
    }
    // KHANDAQ (task 55): the level stops on the main thread, where its coordinator tells its changes.
    OCTCaptureLevel *level = _captureLevel;
    if (level) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [level stop];
        });
    }
#endif
}

#pragma mark - Public

- (BOOL)setupAndReturnError:(NSError **)error
{
    OCTLogVerbose(@"setupAndReturnError");
    self.receivedFrameCount = 0;
#if TARGET_OS_IPHONE
    AVCaptureDevice *videoCaptureDevice = [self getDeviceForPosition:AVCaptureDevicePositionFront];
#else
    AVCaptureDevice *videoCaptureDevice = [AVCaptureDevice defaultDeviceWithMediaType:AVMediaTypeVideo];
#endif
    // KHANDAQ (task 55, 29.12.2026): the camera first, then its square or the first preset of Camera quality the
    // session can take with it; else the wide-angle camera at that side, else the smallest format (OCTCameraShape).
    videoCaptureDevice = [OCTCameraShape takeCamera:videoCaptureDevice
                                        intoSession:self.captureSession
                                            presets:[OCTVideoEngine capturePresetsInOrder]
                                             forUse:OCTCameraShapeUseCall];

    if (! videoCaptureDevice) {
        if (error) {
            *error = [NSError errorWithDomain:@"OCTVideoEngine"
                                         code:1
                                     userInfo:@{NSLocalizedDescriptionKey: @"No camera could be taken"}];
        }
        return NO;
    }

    self.dataOutput.alwaysDiscardsLateVideoFrames = YES;
    self.dataOutput.videoSettings = @{
        (NSString *)kCVPixelBufferPixelFormatTypeKey : @(kPixelFormat),
    };
    [self.dataOutput setSampleBufferDelegate:self queue:self.processingQueue];

    [self.captureSession addOutput:self.dataOutput];

    // KHANDAQ (#203): do NOT gate orientation setup on the DEPRECATED `supportsVideoOrientation` —
    // on iOS 17+ it reports NO, so this whole block was skipped and orientationChanged() (which on
    // iOS 17+ applies videoRotationAngle) NEVER ran. The data-output connection then stayed at the
    // sensor-native LANDSCAPE default, so the video SENT to the remote peer was sideways while the
    // local preview looked fine. Always register + apply; applyCaptureRotationAngle picks the right API
    // per iOS version (videoRotationAngle on 17+, videoOrientation below).
#if TARGET_OS_IPHONE
    self.captureFromFrontCamera = (videoCaptureDevice.position != AVCaptureDevicePositionBack);
#endif
    [self registerOrientationNotification];
    [self followLevelOfCamera:videoCaptureDevice];

    return YES;
}

#if ! TARGET_OS_IPHONE

- (BOOL)switchToCamera:(NSString *)camera error:(NSError **)error
{
    AVCaptureDevice *dev = nil;

    if (! camera) {
        dev = [AVCaptureDevice defaultDeviceWithMediaType:AVMediaTypeVideo];
    }
    else {
        dev = [AVCaptureDevice deviceWithUniqueID:camera];
    }

    return [self actuallySetCamera:dev error:error];
}

#else

- (BOOL)useFrontCamera:(BOOL)front error:(NSError **)error
{
    AVCaptureDevicePosition position = front ? AVCaptureDevicePositionFront : AVCaptureDevicePositionBack;

    AVCaptureDevice *dev = [self getDeviceForPosition:position];

    return [self actuallySetCamera:dev error:error];
}

#endif

- (BOOL)actuallySetCamera:(AVCaptureDevice *)dev error:(NSError **)error
{
    OCTLogVerbose(@"actuallySetCamera: %@", dev);

    NSArray *inputs = [self.captureSession inputs];

    AVCaptureDevice *before = nil;
    AVCaptureInput *current = [inputs firstObject];
    if ([current isKindOfClass:[AVCaptureDeviceInput class]]) {
        AVCaptureDeviceInput *inputDevice = (AVCaptureDeviceInput *)current;
        if ([inputDevice.device.uniqueID isEqualToString:dev.uniqueID]) {
            return YES;
        }
        before = inputDevice.device;
    }

    for (AVCaptureInput *input in inputs) {
        [self.captureSession removeInput:input];
    }

    // KHANDAQ (task 55, 29.12.2026): the camera first, then its square or the first preset of Camera quality the
    // session can take with it; else the wide-angle camera at that side, else the smallest format (OCTCameraShape).
    // Where the session takes no camera at that side, the camera before is taken again: it never stays without one.
    NSArray<AVCaptureSessionPreset> *presets = [OCTVideoEngine capturePresetsInOrder];
    AVCaptureDevice *taken = [OCTCameraShape takeCamera:dev
                                            intoSession:self.captureSession
                                                presets:presets
                                                 forUse:OCTCameraShapeUseCall];
    const BOOL switched = (taken != nil);

    if (! switched) {
        taken = [OCTCameraShape takeCamera:before
                               intoSession:self.captureSession
                                   presets:presets
                                    forUse:OCTCameraShapeUseCall];
        if (error) {
            *error = [NSError errorWithDomain:@"OCTVideoEngine"
                                         code:2
                                     userInfo:@{NSLocalizedDescriptionKey: @"No camera at that side could be taken"}];
        }
    }

    if (! taken) {
        return NO;
    }

    // The camera the session holds from here on.
    dev = taken;

#if TARGET_OS_IPHONE
    self.captureFromFrontCamera = (dev.position != AVCaptureDevicePositionBack);
#endif
    // A new input comes with a new connection to the data output, at the camera's own turn; task 55: and with a level
    // of its own.
    [self followLevelOfCamera:dev];

    return switched;
}

// KHANDAQ (calls, VI3 and F4 of docs/DESIGN-call-quality.md): the sizes a call's camera is asked for, first the one it
// can give. Task 55 (section 8): those of Camera quality of Settings > Calls (OCTCameraQuality), as on Android and the
// desktop, HD 1280x720 by default or Full HD 1920x1080 where the camera of calls gives it, each with the smaller after
// it. It was Camera resolution, Standard 640x480 by default or HD; before that the iFrame 960x540, with no row.
// KHANDAQ (calls, 27.11): both cameras send the same size; the back one sent 1920x1080 and the front one 1280x720. At
// low rates the smaller picture is the clearer one: measured offline with this VP8 encoder, 600 kbit/s give quantizer
// 26 at 960x540 and 31 at 1280x720, 300 kbit/s 37 against 50. Since task 55 the camera opens at the size of Camera
// quality and the ladder sends fewer lines while the rate is low (captureOutput).
+ (NSArray<AVCaptureSessionPreset> *)capturePresetsInOrder
{
    return [OCTCameraQuality capturePresetsForChoice:[OCTCameraQuality effectiveChoice]];
}

// KHANDAQ (task 55, 29.12.2026): the format of the camera in use, after its input and before its session runs: the
// square format and the tall shape of the front camera that stands upright, in place of the preset, which is never set
// over them; else the first preset of Camera quality the session can take with it, as before; else the format it has
// (OCTCameraShape).
- (void)applyCaptureFormatForDevice:(AVCaptureDevice *)dev
{
#if ! TARGET_OS_SIMULATOR
    [OCTCameraShape setUpCameraInUse:dev
                           ofSession:self.captureSession
                             presets:[OCTVideoEngine capturePresetsInOrder]
                              forUse:OCTCameraShapeUseCall];
#endif
}

- (void)startSendingVideo
{
    OCTLogVerbose(@"startSendingVideo");
    [self setGeneratesOrientationNotifications:YES];

    dispatch_async(self.processingQueue, ^{
#if DEBUG
        if ([OCTVideoEngine qaCallMediaOn]) {
            self.qaCameraPaused = NO;
            [self qaStartFrames];
            return;
        }
#endif
        if ([self isSendingVideo]) {
            return;
        }
        [self allowCameraWhileMultitasking];
#if TARGET_OS_IPHONE
        // KHANDAQ (task 55): the sizes of Camera quality as it is now: a change counts from the next call. Since
        // 29.12.2026 the square and the tall shape of the front camera that stands upright in their place.
        [self applyCaptureFormatForDevice:[self cameraInUse]];
#endif
        [self.captureSession startRunning];
    });
}

- (void)stopSendingVideo
{
    OCTLogVerbose(@"stopSendingVideo");
    [self setGeneratesOrientationNotifications:NO];

    dispatch_async(self.processingQueue, ^{
#if DEBUG
        self.qaCameraPaused = NO;
        [self qaStopFrames];
#endif

        if (! [self isSendingVideo]) {
            return;
        }

        [self.captureSession stopRunning];
    });
}

/**
 * KHANDAQ (CALL-04): the camera keeps giving pictures while the app is in picture in picture (iOS 16 and later; a
 * voip app linked on iOS 18 or later needs no entitlement for it, AVCaptureSession.h). Set before the session runs;
 * on the processing queue. Before iOS 18 an iPhone still stops the camera in the background.
 */
- (void)allowCameraWhileMultitasking
{
#if TARGET_OS_IPHONE
    if (@available(iOS 16.0, *)) {
        AVCaptureSession *session = self.captureSession;
        if (session.isMultitaskingCameraAccessSupported && ! session.isMultitaskingCameraAccessEnabled) {
            session.multitaskingCameraAccessEnabled = YES;
            OCTLogInfo(@"the camera keeps giving pictures while multitasking");
        }
    }
#endif
}

- (void)captureSessionWasInterrupted:(NSNotification *)notification
{
    OCTLogInfo(@"the camera is interrupted: %@", notification.userInfo[AVCaptureSessionInterruptionReasonKey]);
    [self tellCameraPaused:YES];
}

- (void)captureSessionInterruptionEnded:(NSNotification *)notification
{
    OCTLogInfo(@"the camera gives pictures again");
    [self tellCameraPaused:NO];
}

- (void)tellCameraPaused:(BOOL)paused
{
    dispatch_async(dispatch_get_main_queue(), ^{
        void (^handler)(BOOL) = self.cameraPausedHandler;
        if (handler) {
            handler(paused);
        }
    });
}

- (BOOL)isSendingVideo
{
    OCTLogVerbose(@"isSendingVideo");
#if DEBUG
    if (self.qaFrameTimer) {
        return YES;
    }
#endif
    return self.captureSession.isRunning;
}

- (void)getVideoCallPreview:(void (^)(CALayer *))completionBlock
{
    NSParameterAssert(completionBlock);
    OCTLogVerbose(@"videoCallPreview");
    dispatch_async(self.processingQueue, ^{
        AVCaptureVideoPreviewLayer *previewLayer = self.previewLayer;

        if (! self.previewLayer) {
            previewLayer = [AVCaptureVideoPreviewLayer layerWithSession:self.captureSession];
        }

        dispatch_async(dispatch_get_main_queue(), ^{
            completionBlock(previewLayer);
        });

        self.previewLayer = previewLayer;
    });
}

- (OCTView *)videoFeed;
{
    OCTLogVerbose(@"videoFeed");

    OCTVideoView *feed = self.videoView;

    if (! feed) {
        feed = [OCTVideoView view];
        self.videoView = feed;
    }

    return feed;
}

- (void)receiveVideoFrameWithWidth:(OCTToxAVVideoWidth)width
                            height:(OCTToxAVVideoHeight)height
                            yPlane:(OCTToxAVPlaneData *)yPlane
                            uPlane:(OCTToxAVPlaneData *)uPlane
                            vPlane:(OCTToxAVPlaneData *)vPlane
                           yStride:(OCTToxAVStrideData)yStride
                           uStride:(OCTToxAVStrideData)uStride
                           vStride:(OCTToxAVStrideData)vStride
                      friendNumber:(OCTToxFriendNumber)friendNumber
{
    // KHANDAQ: count every frame the peer sends us, BEFORE any early-return, so the diagnostic
    // reflects what actually arrives over the network regardless of whether the view is ready.
    self.receivedFrameCount++;

    if (! self.videoView) {
        return;
    }

    if (! yPlane) {
        return;
    }

    if (! uPlane) {
        return;
    }

    if (! vPlane) {
        return;
    }


    size_t yBytesPerRow = MIN(width, abs(yStride));
    size_t uvBytesPerRow = MIN(width / 2, abs(uStride));

    /**
     * Create pixel buffers and copy YUV planes over
     */
    CVPixelBufferRef bufferRef = NULL;

    if (! [self.pixelPool createPixelBuffer:&bufferRef width:width height:height]) {
        return;
    }

    CVPixelBufferLockBaseAddress(bufferRef, 0);

    OCTToxAVPlaneData *ySource = yPlane;
    // if stride is negative, start reading from the left of the last row
    if (yStride < 0) {
        ySource = ySource + ((-yStride) * (height - 1));
    }

    uint8_t *yDestinationPlane = CVPixelBufferGetBaseAddressOfPlane(bufferRef, 0);
    size_t yDestinationStride = CVPixelBufferGetBytesPerRowOfPlane(bufferRef, 0);

    /* Copy yPlane data; zero stride padding to avoid green artifact at right edge */
    for (size_t yHeight = 0; yHeight < height; yHeight++) {
        memcpy(yDestinationPlane, ySource, yBytesPerRow);
        if (yDestinationStride > yBytesPerRow) {
            memset(yDestinationPlane + yBytesPerRow, 0, yDestinationStride - yBytesPerRow);
        }
        ySource += yStride;
        yDestinationPlane += yDestinationStride;
    }

    /* Interweave U and V */
    uint8_t *uvDestinationPlane = CVPixelBufferGetBaseAddressOfPlane(bufferRef, 1);
    size_t uvDestinationStride = CVPixelBufferGetBytesPerRowOfPlane(bufferRef, 1);

    OCTToxAVPlaneData *uSource = uPlane;
    if (uStride < 0) {
        uSource = uSource + ((-uStride) * ((height / 2) - 1));
    }

    OCTToxAVPlaneData *vSource = vPlane;
    if (vStride < 0) {
        vSource = vSource + ((-vStride) * ((height / 2) - 1));
    }

    const size_t uvRowBytes = uvBytesPerRow * 2;
    for (size_t yHeight = 0; yHeight < height / 2; yHeight++) {
        for (size_t index = 0; index < uvBytesPerRow; index++) {
            uvDestinationPlane[index * 2] = uSource[index];
            uvDestinationPlane[(index * 2) + 1] = vSource[index];
        }
        if (uvDestinationStride > uvRowBytes) {
            memset(uvDestinationPlane + uvRowBytes, 128, uvDestinationStride - uvRowBytes);
        }
        uvDestinationPlane += uvDestinationStride;
        uSource += uStride;
        vSource += vStride;
    }

    CVPixelBufferUnlockBaseAddress(bufferRef, 0);

    // KHANDAQ (remote-video-black fix): hand the decoded pixel buffer straight to the OCTVideoView's
    // AVSampleBufferDisplayLayer on the main thread. (Previously we built a CIImage and drew it through a
    // GLKView/EAGL CIContext, which was black on iOS 17/18/26 real devices.) Building/enqueue happens on
    // the receive thread only up to the main hop; the buffer is released after enqueue retains it.
    dispatch_async(dispatch_get_main_queue(), ^{
        [self.videoView enqueuePixelBuffer:bufferRef];
        CVPixelBufferRelease(bufferRef);
    });
}

#pragma mark - Buffer Delegate

- (void)captureOutput:(AVCaptureOutput *)captureOutput didOutputSampleBuffer:(CMSampleBufferRef)sampleBuffer fromConnection:(AVCaptureConnection *)connection
{

    CVImageBufferRef imageBuffer = CMSampleBufferGetImageBuffer(sampleBuffer);

    if (! imageBuffer) {
        return;
    }

    // KHANDAQ (#203 robust portrait fix): AVCaptureConnection.videoRotationAngle can silently be a no-op
    // on some iOS 17+ devices (isVideoRotationAngleSupported returns NO with no error), leaving the
    // delivered buffer at its sensor-native LANDSCAPE — so the remote peer saw our video on its side.
    // Physically turn such a buffer here. KHANDAQ (task 23): only a buffer whose shape is not the one the
    // turn asked for (a landscape buffer for an upright turn), by the turn and the camera; it turned every
    // landscape buffer to portrait, so a phone held on its side sent itself sideways, and the back camera
    // upside down. A buffer the connection did turn is sent as it is, so there is never a double turn.
    // KHANDAQ (task 55): not by its shape any more: what is left is the turn asked less the one this buffer's
    // connection gives, Apple's way. A shape says nothing of a connection that keeps a turn of its own, nor of a
    // camera whose pictures stand level at 0 on an upright phone (the Center Stage front camera's).
    CVPixelBufferRef rotatedBuffer = NULL;
#if TARGET_OS_IPHONE
    const CGFloat asked = self.captureRotationAngle;
    const CGFloat given = [OCTVideoEngine rotationAngleOfConnection:connection asked:asked];
    CGImagePropertyOrientation turn = [OCTVideoEngine softwareTurnForRotationAngle:asked
                                                                   connectionAngle:given
                                                                       frontCamera:self.captureFromFrontCamera];
    if (turn != kCGImagePropertyOrientationUp) {
        rotatedBuffer = [OCTVideoEngine copyPixelBuffer:imageBuffer turnedBy:turn];
    }
#endif
    BOOL usingRotatedBuffer = (rotatedBuffer != NULL);
    if (usingRotatedBuffer) {
        imageBuffer = rotatedBuffer;
    }

    CVPixelBufferLockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);

    const size_t frameWidth = CVPixelBufferGetWidthOfPlane(imageBuffer, 0);
    const size_t frameHeight = CVPixelBufferGetHeightOfPlane(imageBuffer, 0);
    const size_t chromaWidth = frameWidth / 2;
    const size_t chromaHeight = frameHeight / 2;

    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the size the ladder gives by the rate the video goes
    // at; the frame is made smaller below when it asks for fewer lines than the camera gives.
    const int64_t nowMs = (int64_t)([NSProcessInfo processInfo].systemUptime * 1000.0);
    const NSInteger side = [self.videoLadder shortSideForFrameShortSide:(NSInteger)MIN(frameWidth, frameHeight)
                                                                   kbps:self.sendBitRate
                                                                  nowMs:nowMs];
    const CGSize laddered = [OCTCallVideoLadder sizeForWidth:(NSInteger)frameWidth
                                                      height:(NSInteger)frameHeight
                                                   shortSide:side];
    size_t sentWidth = (size_t)laddered.width;
    size_t sentHeight = (size_t)laddered.height;

    size_t yHeight = CVPixelBufferGetHeightOfPlane(imageBuffer, 0);
    size_t yBytesPerRow = CVPixelBufferGetBytesPerRowOfPlane(imageBuffer, 0);

    size_t uvHeight = CVPixelBufferGetHeightOfPlane(imageBuffer, 1);
    size_t uvBytesPerRow = CVPixelBufferGetBytesPerRowOfPlane(imageBuffer, 1);

    const size_t ySize = frameWidth * frameHeight;
    const size_t numberOfElementsForChroma = chromaWidth * chromaHeight;

    /**
     * Recreate the buffers if the original ones are too small
     */
    if (numberOfElementsForChroma > self.sizeOfChromaPlanes) {

        if (self.reusableUChromaPlane) {
            free(self.reusableUChromaPlane);
        }

        if (self.reusableVChromaPlane) {
            free(self.reusableVChromaPlane);
        }

        self.reusableUChromaPlane = malloc(numberOfElementsForChroma * sizeof(OCTToxAVPlaneData));
        self.reusableVChromaPlane = malloc(numberOfElementsForChroma * sizeof(OCTToxAVPlaneData));

        self.sizeOfChromaPlanes = numberOfElementsForChroma;
    }

    if (ySize > self.sizeOfYPlane) {
        if (self.reusableYChromaPlane) {
            free(self.reusableYChromaPlane);
        }
        self.reusableYChromaPlane = malloc(ySize * sizeof(OCTToxAVPlaneData));
        self.sizeOfYPlane = ySize;
    }

    BOOL scaled = NO;
    if ((sentWidth != frameWidth) || (sentHeight != frameHeight)) {
        scaled = [self.yuvScale scaleY:CVPixelBufferGetBaseAddressOfPlane(imageBuffer, 0)
                             yRowBytes:yBytesPerRow
                                  cbcr:CVPixelBufferGetBaseAddressOfPlane(imageBuffer, 1)
                          cbcrRowBytes:uvBytesPerRow
                             fromWidth:(NSInteger)frameWidth
                            fromHeight:(NSInteger)frameHeight
                                  dstY:self.reusableYChromaPlane
                                  dstU:self.reusableUChromaPlane
                                  dstV:self.reusableVChromaPlane
                               toWidth:(NSInteger)sentWidth
                              toHeight:(NSInteger)sentHeight];
    }

    if (! scaled) {
        // The frame as the camera gives it; so is one of a size the scale does not take.
        sentWidth = frameWidth;
        sentHeight = frameHeight;

        /**
         * Pack NV12 into tight I420 planes (toxav expects width = frame pixels, not row stride).
         */
        OCTToxAVPlaneData *yPlane = CVPixelBufferGetBaseAddressOfPlane(imageBuffer, 0);
        uint8_t *yDestination = self.reusableYChromaPlane;
        for (size_t row = 0; row < frameHeight; row++) {
            memcpy(yDestination, yPlane, frameWidth);
            yPlane += yBytesPerRow;
            yDestination += frameWidth;
        }

        OCTToxAVPlaneData *uvPlane = CVPixelBufferGetBaseAddressOfPlane(imageBuffer, 1);
        uint8_t *uDestination = self.reusableUChromaPlane;
        uint8_t *vDestination = self.reusableVChromaPlane;

        for (size_t row = 0; row < chromaHeight; row++) {
            for (size_t i = 0; i < chromaWidth; i++) {
                uDestination[i] = uvPlane[i * 2];
                vDestination[i] = uvPlane[i * 2 + 1];
            }
            uvPlane += uvBytesPerRow;
            uDestination += chromaWidth;
            vDestination += chromaWidth;
        }
    }

    // KHANDAQ (task 55): unlocked with the flag it was locked with.
    CVPixelBufferUnlockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);

    if (usingRotatedBuffer) {
        CVPixelBufferRelease(rotatedBuffer);
    }

    // KHANDAQ (task 55): the time of the send, which encodes the frame, tells the ladder whether this phone keeps up.
    const NSTimeInterval sendStart = [NSProcessInfo processInfo].systemUptime;
    NSError *error;
    if (! [self.toxav sendVideoFrametoFriend:self.friendNumber
                                       width:(OCTToxAVVideoWidth)sentWidth
                                      height:(OCTToxAVVideoHeight)sentHeight
                                      yPlane:self.reusableYChromaPlane
                                      uPlane:self.reusableUChromaPlane
                                      vPlane:self.reusableVChromaPlane
                                       error:&error]) {
        OCTLogWarn(@"error:%@ width:%zu height:%zu", error, sentWidth, sentHeight);
    }
    else {
        [self.videoLadder encoded:(int64_t)(([NSProcessInfo processInfo].systemUptime - sendStart) * 1000.0)];
    }
}

#if DEBUG
#pragma mark - KHANDAQ (task 33) the drawn camera of a walk, Debug builds only

// The pictures of the drawn camera a second, as a camera gives them.
static const int64_t kOCTQAFramesPerSecond = 30;

/// KHANDAQ (task 33): KHANDAQ_QA_CALL_MEDIA=1 in the environment of a Debug build: a call takes nothing of the computer
/// the simulator runs on, no camera, microphone or speaker (the simulator has no camera of its own). This engine sends
/// a drawn picture in place of the camera's, 30 a second, through the steps every camera buffer takes
/// (captureOutput:didOutputSampleBuffer:fromConnection:), and OCTAudioEngine sends silence and plays nothing. A Release
/// build never reads it (scripts/check-ios-qa-hooks.py).
+ (BOOL)qaCallMediaOn
{
    static BOOL on = NO;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        on = [[NSProcessInfo processInfo].environment[@"KHANDAQ_QA_CALL_MEDIA"] isEqualToString:@"1"];
    });
    return on;
}

/// The drawn picture number `number` as the camera hands one over (420v), or NULL: 480x640, the Standard size an
/// upright phone sends once the connection turned it. Red at the top left, blue at the top right and green at the
/// bottom left, so a turn or a mirror on the way shows at once; a white band that moves to the right; and noise behind,
/// so the encoder has a camera's work at the rate.
+ (CVPixelBufferRef)qaCopyFrameNumber:(NSUInteger)number
{
    const size_t width = 480, height = 640, band = width / 8, side = width / 4;
    CVPixelBufferRef buffer = NULL;
    NSDictionary *attrs = @{(__bridge NSString *)kCVPixelBufferIOSurfacePropertiesKey: @{}};
    if (CVPixelBufferCreate(kCFAllocatorDefault, width, height, kPixelFormat, (__bridge CFDictionaryRef)attrs, &buffer)
            != kCVReturnSuccess) {
        return NULL;
    }
    CVPixelBufferLockBaseAddress(buffer, 0);
    uint8_t *luma = CVPixelBufferGetBaseAddressOfPlane(buffer, 0);
    const size_t lumaStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0);
    uint8_t *chroma = CVPixelBufferGetBaseAddressOfPlane(buffer, 1);
    const size_t chromaStride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 1);
    static uint32_t noise = 2463534242u; // the processing queue only
    for (size_t row = 0; row < height; ++row) {
        uint8_t *line = luma + row * lumaStride;
        for (size_t col = 0; col < width; ++col) {
            noise ^= noise << 13;
            noise ^= noise >> 17;
            noise ^= noise << 5;
            line[col] = ((col + number * 4) % width) < band ? 235 : (uint8_t)(40 + noise % 41);
        }
    }
    for (size_t row = 0; row < height / 2; ++row) {
        memset(chroma + row * chromaStride, 128, width);
    }
    // Y, Cb and Cr of each corner (BT.601, video range).
    const struct { size_t x, y; uint8_t luma, cb, cr; } corners[] = {
        {0, 0, 81, 90, 240},                     // red, top left
        {width - side, 0, 41, 240, 110},         // blue, top right
        {0, height - side, 145, 54, 34},         // green, bottom left
    };
    for (size_t c = 0; c < sizeof(corners) / sizeof(corners[0]); ++c) {
        for (size_t row = corners[c].y; row < corners[c].y + side; ++row) {
            memset(luma + row * lumaStride + corners[c].x, corners[c].luma, side);
        }
        for (size_t row = corners[c].y / 2; row < (corners[c].y + side) / 2; ++row) {
            uint8_t *line = chroma + row * chromaStride + corners[c].x;
            for (size_t col = 0; col < side / 2; ++col) {
                line[col * 2] = corners[c].cb;
                line[col * 2 + 1] = corners[c].cr;
            }
        }
    }
    CVPixelBufferUnlockBaseAddress(buffer, 0);
    return buffer;
}

/// On the processing queue: the drawn camera starts, unless it runs.
- (void)qaStartFrames
{
    if (self.qaFrameTimer) {
        return;
    }
    dispatch_source_t timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, self.processingQueue);
    dispatch_source_set_timer(timer, dispatch_time(DISPATCH_TIME_NOW, 0), NSEC_PER_SEC / kOCTQAFramesPerSecond,
                              NSEC_PER_MSEC);
    __weak OCTVideoEngine *weakSelf = self;
    dispatch_source_set_event_handler(timer, ^{
        [weakSelf qaSendFrame];
    });
    self.qaFrameTimer = timer;
    dispatch_resume(timer);
    OCTLogInfo(@"QA call media: the drawn camera starts");
}

- (void)qaPauseCamera:(BOOL)paused
{
    dispatch_async(self.processingQueue, ^{
        if (paused) {
            if (! self.qaFrameTimer) {
                return;
            }
            [self qaStopFrames];
            self.qaCameraPaused = YES;
        }
        else {
            if (! self.qaCameraPaused) {
                return;
            }
            self.qaCameraPaused = NO;
            [self qaStartFrames];
        }
        OCTLogInfo(@"QA call media: the drawn camera is %@", paused ? @"interrupted" : @"back");
        [self tellCameraPaused:paused];
    });
}

/// On the processing queue: the drawn camera stops, if it runs.
- (void)qaStopFrames
{
    dispatch_source_t timer = self.qaFrameTimer;
    if (! timer) {
        return;
    }
    dispatch_source_cancel(timer);
    self.qaFrameTimer = nil;
    OCTLogInfo(@"QA call media: the drawn camera stops after %lu pictures", (unsigned long)self.qaFrameNumber);
}

/// On the processing queue: the next drawn picture goes the way of a camera buffer.
- (void)qaSendFrame
{
    CVPixelBufferRef buffer = [OCTVideoEngine qaCopyFrameNumber:self.qaFrameNumber];
    self.qaFrameNumber += 1;
    if (! buffer) {
        return;
    }
    CMVideoFormatDescriptionRef format = NULL;
    CMSampleBufferRef sample = NULL;
    CMSampleTimingInfo timing = {kCMTimeInvalid, CMClockGetTime(CMClockGetHostTimeClock()), kCMTimeInvalid};
    if (CMVideoFormatDescriptionCreateForImageBuffer(kCFAllocatorDefault, buffer, &format) == noErr
            && CMSampleBufferCreateReadyWithImageBuffer(kCFAllocatorDefault, buffer, format, &timing, &sample) == noErr) {
        [self captureOutput:self.dataOutput didOutputSampleBuffer:sample fromConnection:nil];
    }
    if (sample) {
        CFRelease(sample);
    }
    if (format) {
        CFRelease(format);
    }
    CVPixelBufferRelease(buffer);
}

#endif

#pragma mark - Private

#if TARGET_OS_IPHONE

// KHANDAQ (task 23, task 55): the turn a captured buffer still needs before it is sent: the turn the frames are to have
// (`angle`) less the turn its connection gave it (`connectionAngle`), both clockwise in degrees, by the camera; Up for
// none. Apple's way, which the circles take too (VideoMessageUpright.turn): a connection may take no angle, or keep a
// turn of its own, and the turn that stands a camera's pictures level depends on how its sensor is mounted, so neither
// the buffer's shape nor a fixed quarter says what is left (task 23 turned only a landscape buffer, for an upright or
// upside-down turn). A quarter: the front camera's buffer turns `Left`, as verified live on a real call (`Right` sent
// the front camera upside down), the back camera's `Right`, as the EXIF orientation of an upright iPhone photo says;
// three quarters the other way round; a half turn is the same for both.
+ (CGImagePropertyOrientation)softwareTurnForRotationAngle:(CGFloat)angle
                                           connectionAngle:(CGFloat)connectionAngle
                                               frontCamera:(BOOL)front
{
    NSInteger quarter = ((((NSInteger)lround((angle - connectionAngle) / 90.0)) % 4) + 4) % 4;
    switch (quarter) {
        case 1:
            return front ? kCGImagePropertyOrientationLeft : kCGImagePropertyOrientationRight;
        case 2:
            return kCGImagePropertyOrientationDown;
        case 3:
            return front ? kCGImagePropertyOrientationRight : kCGImagePropertyOrientationLeft;
        default:
            return kCGImagePropertyOrientationUp;
    }
}

// KHANDAQ (task 55): the turn `connection` gives the buffers it hands over, clockwise in degrees: its
// videoRotationAngle on iOS 17 and later, its videoOrientation's turn before, the sensor's own (0) where it takes none.
// A buffer that comes with no connection (the drawn camera of a walk, already as a connection turns it) has the turn
// `asked`. On the processing queue.
+ (CGFloat)rotationAngleOfConnection:(nullable AVCaptureConnection *)connection asked:(CGFloat)asked
{
    if (! connection) {
        return asked;
    }
    if (@available(iOS 17.0, *)) {
        return connection.videoRotationAngle;
    }
    if (! connection.supportsVideoOrientation) {
        return 0.0;
    }
    switch (connection.videoOrientation) {
        case AVCaptureVideoOrientationLandscapeRight:
            return 0.0;
        case AVCaptureVideoOrientationLandscapeLeft:
            return 180.0;
        case AVCaptureVideoOrientationPortraitUpsideDown:
            return 270.0;
        default:
            return 90.0;
    }
}

// KHANDAQ (#203, task 23): a NEW buffer (the caller releases it) holding `src` turned by `orientation`, its sides
// swapped for a quarter turn; NULL when it cannot be made. Used to turn outgoing camera frames by what their
// connection did not turn (task 55).
+ (CVPixelBufferRef)copyPixelBuffer:(CVPixelBufferRef)src turnedBy:(CGImagePropertyOrientation)orientation
{
    size_t w = CVPixelBufferGetWidth(src);
    size_t h = CVPixelBufferGetHeight(src);
    BOOL quarter = (orientation == kCGImagePropertyOrientationLeft || orientation == kCGImagePropertyOrientationRight ||
                    orientation == kCGImagePropertyOrientationLeftMirrored ||
                    orientation == kCGImagePropertyOrientationRightMirrored);
    size_t outWidth = quarter ? h : w;
    size_t outHeight = quarter ? w : h;

    CVPixelBufferRef out = NULL;
    NSDictionary *attrs = @{(__bridge NSString *)kCVPixelBufferIOSurfacePropertiesKey: @{}};
    if (CVPixelBufferCreate(kCFAllocatorDefault, outWidth, outHeight,
                            kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                            (__bridge CFDictionaryRef)attrs, &out) != kCVReturnSuccess) {
        return NULL;
    }

    CIImage *img = [CIImage imageWithCVPixelBuffer:src];
    // Turn the frame, then move its extent back to (0,0) so it renders into the new buffer from the origin.
    img = [img imageByApplyingCGOrientation:orientation];
    img = [img imageByApplyingTransform:CGAffineTransformMakeTranslation(-img.extent.origin.x, -img.extent.origin.y)];

    static CIContext *rotationContext;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        rotationContext = [CIContext contextWithOptions:nil];
    });

    [rotationContext render:img toCVPixelBuffer:out];
    return out;
}

// KHANDAQ (task 23): the turn the frames we send are to have, clockwise in degrees, so the other person sees us
// upright: by how the phone is held (portrait 90, on its left side 0, on its right side 180, upside down 270, the
// mapping of AVCaptureConnection), else, lying flat or unknown, by how it was last held, else by how the screen
// stands. The screen of a call is upright on a phone even when the phone is on its side; the frames we send follow
// the phone, and our own preview, which the call screen turns, follows the screen.
+ (CGFloat)captureRotationAngleForDeviceOrientation:(UIDeviceOrientation)deviceOrientation
                                lastHeldOrientation:(UIDeviceOrientation)lastHeld
                               interfaceOrientation:(UIInterfaceOrientation)interfaceOrientation
{
    for (NSNumber *candidate in @[@(deviceOrientation), @(lastHeld)]) {
        switch ((UIDeviceOrientation)candidate.integerValue) {
            case UIDeviceOrientationPortrait:
                return 90.0;
            case UIDeviceOrientationPortraitUpsideDown:
                return 270.0;
            /* Landscapes are reversed: a phone turned to its left has the home button on the right */
            case UIDeviceOrientationLandscapeLeft:
                return 0.0;
            case UIDeviceOrientationLandscapeRight:
                return 180.0;
            default:
                break;
        }
    }
    switch (interfaceOrientation) {
        case UIInterfaceOrientationLandscapeRight:
            return 0.0;
        case UIInterfaceOrientationLandscapeLeft:
            return 180.0;
        case UIInterfaceOrientationPortraitUpsideDown:
            return 270.0;
        default:
            return 90.0;
    }
}

// KHANDAQ (task 55, 28.12.2026): the turn the frames we send are to have: the level of the camera in use where the
// system gives one (`levelAngle`, OCTCaptureLevel, iOS 17 and later), else by how the phone is held (task 23). The
// mapping of task 23 holds for a camera whose sensor lies as every front camera did before the iPhone 17 line: the
// Center Stage front camera's stands upright, its pictures level at 0 on an upright phone, and the 90 of the mapping
// sent us on our side.
+ (CGFloat)captureRotationAngleForLevelAngle:(nullable NSNumber *)levelAngle
                           deviceOrientation:(UIDeviceOrientation)deviceOrientation
                         lastHeldOrientation:(UIDeviceOrientation)lastHeld
                        interfaceOrientation:(UIInterfaceOrientation)interfaceOrientation
{
    if (levelAngle) {
        return levelAngle.doubleValue;
    }
    return [self captureRotationAngleForDeviceOrientation:deviceOrientation
                                      lastHeldOrientation:lastHeld
                                     interfaceOrientation:interfaceOrientation];
}

// KHANDAQ (task 55): the camera the session takes its pictures from; nil while none is attached.
- (nullable AVCaptureDevice *)cameraInUse
{
    for (AVCaptureInput *input in self.captureSession.inputs) {
        if (! [input isKindOfClass:[AVCaptureDeviceInput class]]) {
            continue;
        }
        AVCaptureDevice *device = ((AVCaptureDeviceInput *)input).device;
        if ([device hasMediaType:AVMediaTypeVideo]) {
            return device;
        }
    }
    return nil;
}

#endif

// KHANDAQ (task 55): follows the level of `camera`, the camera now in use, in place of the one before, while video is
// sent, and turns the frames we send again. No level is followed while no video is sent, as the orientation of UIDevice
// is not, and none before iOS 17. Any thread; the work is done on the main thread.
- (void)followLevelOfCamera:(nullable AVCaptureDevice *)camera
{
#if TARGET_OS_IPHONE
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self followLevelOfCamera:camera];
        });
        return;
    }
    [self.captureLevel stop];
    self.captureLevel = nil;
    if (self.generatesOrientationNotifications) {
        __weak OCTVideoEngine *weakSelf = self;
        self.captureLevel = [OCTCaptureLevel levelOfCamera:camera changed:^(CGFloat angle) {
            [weakSelf orientationChanged];
        }];
    }
#endif
    [self orientationChanged];
}

- (void)resetVideoLadder
{
    [self.videoLadder reset];
}

- (AVCaptureDevice *)getDeviceForPosition:(AVCaptureDevicePosition)position
{
    OCTLogVerbose(@"getDeviceForPosition");

    // KHANDAQ (task 55, 29.12.2026): one rule with a group's live video and a video message (OCTCameraChoice): the
    // first camera the system lists at the side, as before; at the front the one that stands upright, where one does.
    return [OCTCameraChoice cameraAtPosition:position];
}

- (void)registerOrientationNotification
{
#if TARGET_OS_IPHONE
    [[NSNotificationCenter defaultCenter] addObserver:self
                                             selector:@selector(orientationChanged)
                                                 name:UIDeviceOrientationDidChangeNotification
                                               object:nil];
#endif
}

- (void)orientationChanged
{
#if TARGET_OS_IPHONE
    // UIDevice and the scenes are read on the main thread; the setup and a switch of camera may come from elsewhere.
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self orientationChanged];
        });
        return;
    }

    UIDeviceOrientation deviceOrientation = [UIDevice currentDevice].orientation;
    if (UIDeviceOrientationIsPortrait(deviceOrientation) || UIDeviceOrientationIsLandscape(deviceOrientation)) {
        self.lastHeldOrientation = deviceOrientation;
    }
    // KHANDAQ: the device orientation is .unknown / .faceUp at call start. The old `default: return` left the capture
    // connection at its sensor-native LANDSCAPE default, so the remote always saw a sideways video. Task 23: such an
    // orientation takes how the phone was last held, else how the screen stands. Task 55: the level of the camera,
    // where the system gives one, before all of that.
    OCTCaptureLevel *level = self.captureLevel;
    CGFloat angle = [OCTVideoEngine captureRotationAngleForLevelAngle:(level ? @(level.angle) : nil)
                                                    deviceOrientation:deviceOrientation
                                                  lastHeldOrientation:self.lastHeldOrientation
                                                 interfaceOrientation:[self screenOrientation]];
    self.captureRotationAngle = angle;

    AVCaptureConnection *conn = [self.dataOutput connectionWithMediaType:AVMediaTypeVideo];
    if (conn) {
        [self applyCaptureRotationAngle:angle toConnection:conn];
    }
    // KHANDAQ (task 23): the preview layer is not turned here any more. It turned with the phone, so on an upright
    // call screen a phone held on its side, lying flat or back from the background showed our picture on its side,
    // in a box of the wrong shape. The call screen turns the preview by how the screen stands (AirCallCameraPreview).
#endif
}

#if TARGET_OS_IPHONE
- (UIInterfaceOrientation)screenOrientation
{
    UIInterfaceOrientation found = UIInterfaceOrientationUnknown;
    for (UIScene *scene in [UIApplication sharedApplication].connectedScenes) {
        if (! [scene isKindOfClass:[UIWindowScene class]]) {
            continue;
        }
        UIInterfaceOrientation orientation = ((UIWindowScene *)scene).interfaceOrientation;
        if (scene.activationState == UISceneActivationStateForegroundActive) {
            return orientation;
        }
        if (found == UIInterfaceOrientationUnknown) {
            found = orientation;
        }
    }
    return found;
}

// While video is sent the phone's orientation is followed: UIDevice reports it only between a begin and an end.
// KHANDAQ (task 55): and the level of the camera in use, where the system gives one.
- (void)setGeneratesOrientationNotifications:(BOOL)generates
{
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self setGeneratesOrientationNotifications:generates];
        });
        return;
    }
    if (generates == _generatesOrientationNotifications) {
        return;
    }
    _generatesOrientationNotifications = generates;
    if (generates) {
        [[UIDevice currentDevice] beginGeneratingDeviceOrientationNotifications];
        [self followLevelOfCamera:[self cameraInUse]];
    }
    else {
        [[UIDevice currentDevice] endGeneratingDeviceOrientationNotifications];
        [self.captureLevel stop];
        self.captureLevel = nil;
    }
}

- (void)applyCaptureRotationAngle:(CGFloat)angle toConnection:(AVCaptureConnection *)conn
{
    // KHANDAQ: AVCaptureConnection.videoOrientation is deprecated on iOS 17+ (and can be ignored there).
    // Use videoRotationAngle on iOS 17+ with Apple's documented orientation→angle mapping, and fall back
    // to videoOrientation on older systems. Without this the capture stayed landscape on iOS 17/18/26.
    if (@available(iOS 17.0, *)) {
        if ([conn isVideoRotationAngleSupported:angle]) {
            conn.videoRotationAngle = angle;
        }
    }
    else if (conn.supportsVideoOrientation) {
        AVCaptureVideoOrientation orientation;
        switch (((NSInteger)lround(angle / 90.0) % 4 + 4) % 4) {
            case 0:  orientation = AVCaptureVideoOrientationLandscapeRight;     break;
            case 2:  orientation = AVCaptureVideoOrientationLandscapeLeft;      break;
            case 3:  orientation = AVCaptureVideoOrientationPortraitUpsideDown; break;
            default: orientation = AVCaptureVideoOrientationPortrait;           break;
        }
        conn.videoOrientation = orientation;
    }
}
#endif

@end
