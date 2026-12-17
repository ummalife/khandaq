// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>
#import <AVFoundation/AVFoundation.h>

NS_ASSUME_NONNULL_BEGIN

typedef BOOL (^OCTNgcGroupLiveVideoSendPacketBlock)(uint32_t groupNumber, NSData *packet, BOOL lossless, NSError **error);
typedef void (^OCTNgcGroupLiveVideoFrameBlock)(UIImage * _Nullable frame);
typedef void (^OCTNgcGroupLiveVideoActivityBlock)(uint32_t groupNumber);

@interface OCTNgcGroupLiveVideo : NSObject

- (instancetype)initWithSendPacketBlock:(OCTNgcGroupLiveVideoSendPacketBlock)sendPacketBlock;

- (BOOL)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber
                                     peerId:(uint32_t)peerId
                       peerPublicKeyHex:(nullable NSString *)peerPublicKeyHex
                                       data:(NSData *)data;

- (BOOL)startLiveCaptureForGroupNumber:(uint32_t)groupNumber
                      remoteFrameBlock:(nullable OCTNgcGroupLiveVideoFrameBlock)remoteFrameBlock
                       localFrameBlock:(nullable OCTNgcGroupLiveVideoFrameBlock)localFrameBlock
                                 error:(NSError **)error;

- (void)stopLiveCapture;

- (BOOL)isLiveCaptureActive;

@property (nonatomic, readonly, assign) uint32_t captureGroupNumber;

- (void)setHighQualityEnabled:(BOOL)enabled;

- (BOOL)isHighQualityEnabled;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Flip of the group call. Our camera turns to the other side, front or
 * back, on the capture queue (the session is configured there, never on main); the front camera's picture is
 * mirrored, the back camera's not. Nothing while no capture runs, or where the device has no camera on that side.
 */
- (void)switchCamera;

/// Whether our picture comes from the front camera (the one a capture starts with).
- (BOOL)isUsingFrontCamera;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Camera of the group call. Off, our camera stops and no picture of ours
 * goes (our preview goes too, the screen shows our face); the others' video goes on coming. On, it starts again. The
 * session starts and stops on the capture queue, never on main. A capture starts with the camera on.
 */
- (void)setCameraEnabled:(BOOL)enabled;

/// Whether our camera sends: on from the start of a capture until Camera turns it off.
- (BOOL)isCameraEnabled;

/**
 * KHANDAQ (W6, 17.12.2026, parity with Android): Next of the group call. The sender after the one shown, among those
 * who sent video in the last five seconds in the order of their keys, is shown from their next frame (the decoder
 * starts afresh); until it comes the one shown stays out. With no other sender, nothing changes. Returns the key of
 * the one who will show, nil with nobody.
 */
- (nullable NSString *)showNextIncomingVideoPeerForGroupNumber:(uint32_t)groupNumber;

/// Whether a frame from this member is shown: the one shown, or the first to come (the one Next chose, when it chose).
- (BOOL)showsFrameFromPeerId:(uint32_t)peerId publicKeyHex:(nullable NSString *)peerPublicKeyHex;

/// The sender after `current` among `peers` in the order of their keys (case aside), from the first again after the
/// last; the first when `current` is none of them; nil with no peers.
+ (nullable NSString *)peerAfter:(nullable NSString *)current among:(NSArray<NSString *> *)peers;

/// The side Flip turns to from `position`: the back from the front, the front from any other.
+ (AVCaptureDevicePosition)positionAfterPosition:(AVCaptureDevicePosition)position NS_SWIFT_NAME(position(after:));

/// Whether the picture of a camera on `position` is mirrored: the front camera's, as a mirror shows us.
+ (BOOL)mirrorsPictureAtPosition:(AVCaptureDevicePosition)position NS_SWIFT_NAME(mirrorsPicture(at:));

- (void)setIncomingVideoActivityBlock:(nullable OCTNgcGroupLiveVideoActivityBlock)block;

- (BOOL)hasRecentIncomingVideoForGroupNumber:(uint32_t)groupNumber withinSeconds:(NSTimeInterval)seconds;

- (NSUInteger)recentIncomingVideoPeerCountForGroupNumber:(uint32_t)groupNumber withinSeconds:(NSTimeInterval)seconds;

- (nullable NSString *)primaryRecentIncomingVideoPeerPublicKeyHexForGroupNumber:(uint32_t)groupNumber
                                                                 withinSeconds:(NSTimeInterval)seconds;

@end

NS_ASSUME_NONNULL_END
