// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCaptureLevel.h"

@import AVFoundation;

// The property of the coordinator followed, and the context its changes come with.
static NSString *const kOCTCaptureLevelKeyPath = @"videoRotationAngleForHorizonLevelCapture";
static void *kOCTCaptureLevelContext = &kOCTCaptureLevelContext;

@interface OCTCaptureLevel ()

// AVCaptureDeviceRotationCoordinator, iOS 17 and later; nil once stopped.
@property (nonatomic, strong, nullable) id coordinator;
@property (nonatomic, copy, nullable) void (^changed)(CGFloat angle);

@end

@implementation OCTCaptureLevel

+ (instancetype)levelOfCamera:(AVCaptureDevice *)camera changed:(void (^)(CGFloat))changed
{
#if TARGET_OS_IPHONE
    if (! camera) {
        return nil;
    }
    if (@available(iOS 17.0, *)) {
        OCTCaptureLevel *level = [[self alloc] init];
        AVCaptureDeviceRotationCoordinator *coordinator =
            [[AVCaptureDeviceRotationCoordinator alloc] initWithDevice:camera previewLayer:nil];
        level.coordinator = coordinator;
        level.changed = changed;
        [coordinator addObserver:level
                      forKeyPath:kOCTCaptureLevelKeyPath
                         options:NSKeyValueObservingOptionNew
                         context:kOCTCaptureLevelContext];
        return level;
    }
#endif
    return nil;
}

- (void)dealloc
{
    [self stop];
}

- (CGFloat)angle
{
#if TARGET_OS_IPHONE
    if (@available(iOS 17.0, *)) {
        AVCaptureDeviceRotationCoordinator *coordinator = self.coordinator;
        return coordinator ? coordinator.videoRotationAngleForHorizonLevelCapture : 0;
    }
#endif
    return 0;
}

- (void)stop
{
    id coordinator = self.coordinator;
    if (! coordinator) {
        return;
    }
    self.coordinator = nil;
    self.changed = nil;
    [coordinator removeObserver:self forKeyPath:kOCTCaptureLevelKeyPath context:kOCTCaptureLevelContext];
}

- (void)observeValueForKeyPath:(NSString *)keyPath
                      ofObject:(id)object
                        change:(NSDictionary<NSKeyValueChangeKey, id> *)change
                       context:(void *)context
{
    if (context != kOCTCaptureLevelContext) {
        [super observeValueForKeyPath:keyPath ofObject:object change:change context:context];
        return;
    }
    // The coordinator tells its changes on the main thread; were one to come from elsewhere, it is told there.
    if (! [NSThread isMainThread]) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [self tellChange];
        });
        return;
    }
    [self tellChange];
}

- (void)tellChange
{
    void (^changed)(CGFloat) = self.changed;
    if (changed) {
        changed(self.angle);
    }
}

@end
