// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>
#import "OCTView.h"

#import "OCTToxAV.h"

@interface OCTVideoEngine : NSObject

@property (weak, nonatomic) OCTToxAV *toxav;

/**
 * Current friend number that video engine should
 * process video data to and from.
 */
// KHANDAQ (data race): read on the AVCapture processing queue while written on the calls-submanager
// thread — make it atomic (mirrors the audio-engine fix). All access is via the accessor.
@property (atomic, assign) OCTToxFriendNumber friendNumber;

// KHANDAQ: total incoming (decoded) video frames received from the peer. Surfaced on the call screen
// to diagnose "I don't see the other camera": 0 = peer isn't transmitting / toxav isn't receiving;
// >0 = frames do arrive (so the issue is feed attachment / render, not the network).
@property (atomic, assign) NSUInteger receivedFrameCount;

/**
 * KHANDAQ (CALL-04): told on the main queue when the camera stops giving pictures while it sends (its session is
 * interrupted: the app left the screen without picture in picture, the phone locked, another app took the camera)
 * and when it gives them again. Not told as sending starts or stops.
 */
@property (copy, nonatomic) void (^cameraPausedHandler)(BOOL paused);

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.1): the rate the video is sent at, as set on toxav, in
 * kbit/s; the ladder of the frames sent goes by it (OCTCallVideoLadder). Written by the calls submanager, read on the
 * processing queue.
 */
@property (atomic, assign) OCTToxAVVideoBitRate sendBitRate;

/**
 * KHANDAQ (task 55): the ladder starts afresh, for a new call: the first frame takes the rung of the rate, and the slow
 * encodes of the call before are forgotten.
 */
- (void)resetVideoLadder;

/**
 * This must be called prior to using the video session.
 * @param error Pointer to error object.
 * @return YES if successful, otherwise NO.
 */
- (BOOL)setupAndReturnError:(NSError **)error;

/**
 * Start sending video data.
 * This will turn on processIncomingVideo to YES
 */
- (void)startSendingVideo;

/**
 * Stop sending video data.
 * This will turn off processIncomingVideo to NO
 */
- (void)stopSendingVideo;

/**
 * Indicates if the video engine is sending video.
 * @return YES if running, NO otherwise.
 */
- (BOOL)isSendingVideo;

/**
 * Generate a OCTView with the current incoming video feed.
 */
- (OCTView *)videoFeed;

/**
 * Layer of the preview video.
 * Layer will be nil if videoSession is not running.
 * @param completionBlock Block responsible for using the layer. This
 * must not be nil.
 */
- (void)getVideoCallPreview:(void (^)(CALayer *layer))completionBlock;

/**
 * Provide video frames to video engine to process.
 * @param width Width of the frame in pixels.
 * @param height Height of the frame in pixels.
 * @param yPlane
 * @param uPlane
 * @param vPlane Plane data.
 *          The size of plane data is derived from width and height where
 *          Y = MAX(width, abs(ystride)) * height,
 *          U = MAX(width/2, abs(ustride)) * (height/2) and
 *          V = MAX(width/2, abs(vstride)) * (height/2).
 * @param yStride
 * @param uStride
 * @param vStride Strides data. Strides represent padding for each plane
 *                that may or may not be present. You must handle strides in
 *                your image processing code. Strides are negative if the
 *                image is bottom-up hence why you MUST abs() it when
 *                calculating plane buffer size.
 * @param friendNumber The friend number of the friend who sent an audio frame.
 *
 */
- (void)receiveVideoFrameWithWidth:(OCTToxAVVideoWidth)width
                            height:(OCTToxAVVideoHeight)height
                            yPlane:(OCTToxAVPlaneData *)yPlane
                            uPlane:(OCTToxAVPlaneData *)uPlane
                            vPlane:(OCTToxAVPlaneData *)vPlane
                           yStride:(OCTToxAVStrideData)yStride
                           uStride:(OCTToxAVStrideData)uStride
                           vStride:(OCTToxAVStrideData)vStride
                      friendNumber:(OCTToxFriendNumber)friendNumber;

#if DEBUG
/**
 * KHANDAQ (task 33): whether the calls of this Debug process take their media from no device of the computer: the
 * drawn camera of this engine, and silence from OCTAudioEngine, which plays nothing. Absent from Release builds.
 */
+ (BOOL)qaCallMediaOn;

/**
 * KHANDAQ (CALL-04): the drawn camera stops and starts again as a camera the system interrupts, and
 * cameraPausedHandler is told as for one. Nothing while the drawn camera does not send. Absent from Release builds.
 */
- (void)qaPauseCamera:(BOOL)paused;
#endif
@end

#if ! TARGET_OS_IPHONE

@interface OCTVideoEngine (MacDevice)

/**
 * Use a different camera for input.
 * @param camera The camera's AVFoundation device ID.
 * @param error Pointer to error object.
 * @return YES on success, otherwise NO.
 */
- (BOOL)switchToCamera:(NSString *)camera error:(NSError **)error;

@end

#else

@interface OCTVideoEngine (iOSDevice)

/**
 * Use a different camera for input.
 * @param camera The camera's AVFoundation device ID.
 * @param error Pointer to error object.
 * @return YES on success, otherwise NO.
 */
- (BOOL)useFrontCamera:(BOOL)front error:(NSError **)error;

@end

#endif
