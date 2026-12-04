// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTVideoEngine.h"
#import "OCTVideoView.h"
#import "OCTPixelBufferPool.h"
#import "OCTManagerConstants.h"
#import "OCTLogging.h"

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
    _captureSession = [AVCaptureSession new];
    [self applyCapturePresetForPosition:AVCaptureDevicePositionFront];
#endif

    _dataOutput = [AVCaptureVideoDataOutput new];
    _processingQueue = dispatch_queue_create("me.dvor.objcTox.OCTVideoEngineQueue", NULL);
    _pixelPool = [[OCTPixelBufferPool alloc] initWithFormat:kPixelFormat];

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
    AVCaptureDeviceInput *videoInput = [AVCaptureDeviceInput deviceInputWithDevice:videoCaptureDevice error:error];

    if (! videoInput) {
        return NO;
    }

    if ([self.captureSession canAddInput:videoInput]) {
        [self.captureSession addInput:videoInput];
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
    // local preview looked fine. Always register + apply; applyCaptureOrientation picks the right API
    // per iOS version (videoRotationAngle on 17+, videoOrientation below).
    [self registerOrientationNotification];
    [self orientationChanged];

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

    AVCaptureInput *current = [inputs firstObject];
    if ([current isKindOfClass:[AVCaptureDeviceInput class]]) {
        AVCaptureDeviceInput *inputDevice = (AVCaptureDeviceInput *)current;
        if ([inputDevice.device.uniqueID isEqualToString:dev.uniqueID]) {
            return YES;
        }
    }

    for (AVCaptureInput *input in inputs) {
        [self.captureSession removeInput:input];
    }

    AVCaptureDeviceInput *videoInput = [AVCaptureDeviceInput deviceInputWithDevice:dev error:error];

    if (! videoInput) {
        return NO;
    }

    if (! [self.captureSession canAddInput:videoInput]) {
        return NO;
    }

    [self.captureSession addInput:videoInput];

    [self applyCapturePresetForDevice:dev];

    [self orientationChanged];

    return YES;
}

// KHANDAQ (calls, VI3 and F4 of docs/DESIGN-call-quality.md): the sizes a call's camera is asked for, first the one it
// can give: Camera resolution of Settings > Calls, as on Android and the desktop, Standard 640x480 by default or HD
// 1280x720, each with the other after it for a camera without it. It was the iFrame 960x540 first, with no row; one
// Standard on every client was chosen (F4), the cap of 1200 kbit/s keeping 640x480 at 30 fps clear. Outside the
// #if below on purpose: the simulator build, the one the tests run on, compiles these names too, so a name iOS does not
// have stops the tests and not only the release archive.
static NSString *const kOCTCallVideoResolutionKey = @"KhandaqCallVideoResolution";
static NSString *const kOCTCallVideoResolutionHD = @"hd";

+ (NSArray<AVCaptureSessionPreset> *)capturePresetsInOrder
{
    NSString *resolution = [[NSUserDefaults standardUserDefaults] stringForKey:kOCTCallVideoResolutionKey];
    return [self capturePresetsInOrderForHD:[resolution isEqualToString:kOCTCallVideoResolutionHD]];
}

+ (NSArray<AVCaptureSessionPreset> *)capturePresetsInOrderForHD:(BOOL)hd
{
    if (hd) {
        return @[AVCaptureSessionPreset1280x720, AVCaptureSessionPreset640x480];
    }
    return @[AVCaptureSessionPreset640x480, AVCaptureSessionPreset1280x720];
}

- (void)applyCapturePresetForPosition:(AVCaptureDevicePosition)position
{
#if ! TARGET_OS_SIMULATOR
    // KHANDAQ (calls, 27.11): both cameras send the same size; the back one sent 1920x1080 and the front one
    // 1280x720. A call sends its video at 150 to 1200 kbit/s (OCTVideoBitRateAdapter), and at those rates the smaller
    // picture is the clearer one: measured offline with this VP8 encoder, 600 kbit/s give quantizer 26 at 960x540 and
    // 31 at 1280x720, 300 kbit/s 37 against 50. Since CALL-05 the size is Settings > Calls, Standard by default.
    for (AVCaptureSessionPreset preset in [OCTVideoEngine capturePresetsInOrder]) {
        if ([self.captureSession canSetSessionPreset:preset]) {
            self.captureSession.sessionPreset = preset;
            return;
        }
    }
#endif
}

- (void)applyCapturePresetForDevice:(AVCaptureDevice *)dev
{
#if ! TARGET_OS_SIMULATOR
    if (dev == nil) {
        return;
    }
    [self applyCapturePresetForPosition:dev.position];
#endif
}

- (void)startSendingVideo
{
    OCTLogVerbose(@"startSendingVideo");

    dispatch_async(self.processingQueue, ^{
        if ([self isSendingVideo]) {
            return;
        }
        [self.captureSession startRunning];
    });
}

- (void)stopSendingVideo
{
    OCTLogVerbose(@"stopSendingVideo");

    dispatch_async(self.processingQueue, ^{

        if (! [self isSendingVideo]) {
            return;
        }

        [self.captureSession stopRunning];
    });
}

- (BOOL)isSendingVideo
{
    OCTLogVerbose(@"isSendingVideo");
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
    // The camera-connection rotation only affects the display preview reliably, not the data-output
    // buffer on every device. Physically rotate a landscape buffer to portrait here. The guard inside
    // (height >= width -> return NULL) means that if the connection DID already rotate to portrait we
    // skip, so there is never a double rotation.
    CVPixelBufferRef rotatedBuffer = [self portraitBufferIfLandscape:imageBuffer];
    BOOL usingRotatedBuffer = (rotatedBuffer != NULL);
    if (usingRotatedBuffer) {
        imageBuffer = rotatedBuffer;
    }

    CVPixelBufferLockBaseAddress(imageBuffer, kCVPixelBufferLock_ReadOnly);

    const size_t frameWidth = CVPixelBufferGetWidthOfPlane(imageBuffer, 0);
    const size_t frameHeight = CVPixelBufferGetHeightOfPlane(imageBuffer, 0);
    const size_t chromaWidth = frameWidth / 2;
    const size_t chromaHeight = frameHeight / 2;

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

    CVPixelBufferUnlockBaseAddress(imageBuffer, 0);

    if (usingRotatedBuffer) {
        CVPixelBufferRelease(rotatedBuffer);
    }
    uDestination = nil;
    vDestination = nil;

    NSError *error;
    if (! [self.toxav sendVideoFrametoFriend:self.friendNumber
                                       width:(OCTToxAVVideoWidth)frameWidth
                                      height:(OCTToxAVVideoHeight)frameHeight
                                      yPlane:self.reusableYChromaPlane
                                      uPlane:self.reusableUChromaPlane
                                      vPlane:self.reusableVChromaPlane
                                       error:&error]) {
        OCTLogWarn(@"error:%@ width:%zu height:%zu", error, frameWidth, frameHeight);
    }
}

#pragma mark - Private

// KHANDAQ (#203): return a NEW portrait CVPixelBuffer (caller must release) when `src` is landscape
// (width > height), else NULL. Used to physically rotate outgoing camera frames to portrait when the
// AVCaptureConnection rotation was not honored, so the remote peer sees upright video. The height>=width
// guard skips already-portrait buffers, so it never double-rotates a frame the connection DID rotate.
- (CVPixelBufferRef)portraitBufferIfLandscape:(CVImageBufferRef)src
{
    size_t w = CVPixelBufferGetWidth(src);
    size_t h = CVPixelBufferGetHeight(src);
    if (h >= w) {
        return NULL;
    }

    CVPixelBufferRef out = NULL;
    NSDictionary *attrs = @{(__bridge NSString *)kCVPixelBufferIOSurfacePropertiesKey: @{}};
    if (CVPixelBufferCreate(kCFAllocatorDefault, (size_t)h, (size_t)w,
                            kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                            (__bridge CFDictionaryRef)attrs, &out) != kCVReturnSuccess) {
        return NULL;
    }

    CIImage *img = [CIImage imageWithCVPixelBuffer:src];
    // Rotate the sensor-landscape frame 90° to portrait, then move its extent back to (0,0) so it
    // renders into the new buffer from the origin. Front camera: `Right` produced an upside-down
    // portrait on the remote (verified live on a real call), so use `Left` (90° the other way) for
    // an upright portrait.
    img = [img imageByApplyingCGOrientation:kCGImagePropertyOrientationLeft];
    img = [img imageByApplyingTransform:CGAffineTransformMakeTranslation(-img.extent.origin.x, -img.extent.origin.y)];

    static CIContext *rotationContext;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        rotationContext = [CIContext contextWithOptions:nil];
    });

    [rotationContext render:img toCVPixelBuffer:out];
    return out;
}

- (AVCaptureDevice *)getDeviceForPosition:(AVCaptureDevicePosition)position
{
    OCTLogVerbose(@"getDeviceForPosition");

    NSArray *devices = [AVCaptureDevice devicesWithMediaType:AVMediaTypeVideo];
    for (AVCaptureDevice *device in devices) {
        if ([device position] == position) {
            return device;
        }
    }

    return nil;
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
    AVCaptureConnection *conn = [self.dataOutput connectionWithMediaType:AVMediaTypeVideo];
    if (! conn) {
        return;
    }

    UIDeviceOrientation deviceOrientation = [UIDevice currentDevice].orientation;
    AVCaptureVideoOrientation orientation;

    switch (deviceOrientation) {
        case UIDeviceOrientationPortraitUpsideDown:
            orientation = AVCaptureVideoOrientationPortraitUpsideDown;
            break;
        /* Landscapes are reversed, otherwise for some reason the video will be upside down */
        case UIDeviceOrientationLandscapeLeft:
            orientation = AVCaptureVideoOrientationLandscapeRight;
            break;
        case UIDeviceOrientationLandscapeRight:
            orientation = AVCaptureVideoOrientationLandscapeLeft;
            break;
        case UIDeviceOrientationPortrait:
        default:
            // KHANDAQ: the call UI is locked to portrait, and the device orientation is .unknown /
            // .faceUp at call start — and we never call beginGeneratingDeviceOrientationNotifications,
            // so it is effectively ALWAYS .unknown. The old `default: return` then left the capture
            // connection at its sensor-native LANDSCAPE default, so the remote always saw a sideways
            // video. Default to portrait to match the portrait-locked call UI.
            orientation = AVCaptureVideoOrientationPortrait;
            break;
    }

    [self applyCaptureOrientation:orientation toConnection:conn];
    if (self.previewLayer.connection) {
        [self applyCaptureOrientation:orientation toConnection:self.previewLayer.connection];
    }
#endif
}

#if TARGET_OS_IPHONE
- (void)applyCaptureOrientation:(AVCaptureVideoOrientation)orientation toConnection:(AVCaptureConnection *)conn
{
    // KHANDAQ: AVCaptureConnection.videoOrientation is deprecated on iOS 17+ (and can be ignored there).
    // Use videoRotationAngle on iOS 17+ with Apple's documented orientation→angle mapping, and fall back
    // to videoOrientation on older systems. Without this the capture stayed landscape on iOS 17/18/26.
    if (@available(iOS 17.0, *)) {
        CGFloat angle;
        switch (orientation) {
            case AVCaptureVideoOrientationPortrait:           angle = 90.0;  break;
            case AVCaptureVideoOrientationPortraitUpsideDown: angle = 270.0; break;
            case AVCaptureVideoOrientationLandscapeRight:     angle = 0.0;   break;
            case AVCaptureVideoOrientationLandscapeLeft:      angle = 180.0; break;
            default:                                          angle = 90.0;  break;
        }
        if ([conn isVideoRotationAngleSupported:angle]) {
            conn.videoRotationAngle = angle;
        }
    }
    else if (conn.supportsVideoOrientation) {
        conn.videoOrientation = orientation;
    }
}
#endif

@end
