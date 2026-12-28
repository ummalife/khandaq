// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerCallsImpl.h"
#import "OCTLogging.h"
#import "OCTTox.h"
#import "OCTVideoBitRateAdapter.h"
#import "OCTCameraQuality.h"
#import "OCTCallNetwork.h"
#import "OCTAutoDeleteBook.h"
#import "OCTSubmanagerChats.h"
#import "OCTMessageAbstract.h"

// KHANDAQ (calls, CALL-05 of docs/DESIGN-call-quality.md): Audio quality of Settings > Calls, in kbit/s (High 64,
// Medium 32, Low 16), as on Android and the desktop. A call sent 48 kbit/s, with no row for it.
static NSString *const kOCTCallAudioBitRateKey = @"KhandaqCallAudioBitRate";

@interface OCTSubmanagerCallsImpl () <OCTToxAVDelegate>

@property (strong, nonatomic) OCTToxAV *toxAV;
@property (strong, nonatomic) OCTAudioEngine *audioEngine;
@property (strong, nonatomic) OCTVideoEngine *videoEngine;
@property (strong, nonatomic) OCTCallTimer *timer;
@property (nonatomic, assign) dispatch_once_t setupOnceToken;

/// KHANDAQ (calls, 27.11): the rate the video is sent at, as the network lets it through, and the second's tick
/// that lets it climb; the tick runs only while the video is sent.
@property (strong, nonatomic) OCTVideoBitRateAdapter *videoBitRateAdapter;
@property (strong, nonatomic) dispatch_source_t videoBitRateTimer;
@property (nonatomic, assign) OCTToxFriendNumber videoBitRateFriendNumber;
/// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): the most the video climbs to, the lower of Camera
/// quality's, read as the video starts, and the network's, read every second.
@property (nonatomic, assign) OCTToxAVVideoBitRate videoQualityCeiling;
@property (strong, nonatomic) OCTCallNetwork *callNetwork;

/// KHANDAQ (task 10, power P4): toxav_iterate runs only while a call exists, ringing included. Main thread only.
@property (nonatomic, assign) BOOL toxAVIterating;

@end

@implementation OCTSubmanagerCallsImpl : NSObject
    @synthesize delegate = _delegate;
@synthesize dataSource = _dataSource;
@synthesize callKitAudioSessionIsActive = _callKitAudioSessionIsActive;

#pragma mark - Audio quality

+ (OCTToxAVAudioBitRate)callAudioBitRate
{
    const NSInteger chosen = [[NSUserDefaults standardUserDefaults] integerForKey:kOCTCallAudioBitRateKey];
    if (chosen == 0 || chosen >= 48) {
        return OCTToxAVAudioBitRate64;
    }
    return (chosen >= 24) ? OCTToxAVAudioBitRate32 : OCTToxAVAudioBitRate16;
}

#pragma mark - Lifecycle

- (instancetype)initWithTox:(OCTTox *)tox
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _videoBitRateAdapter = [OCTVideoBitRateAdapter adapterForCalls];
    _callNetwork = [OCTCallNetwork new];

    _toxAV = [[OCTToxAV alloc] initWithTox:tox error:nil];
    _toxAV.delegate = self;
    // KHANDAQ (task 10, power P4): toxav_iterate only decodes the media of active calls; the call signalling (MSI)
    // runs inside tox_iterate. Its timer used to wake the app every 200 ms with no call at all, so it starts with the
    // first call (createCallWithFriend:status:) and stops when the last one is gone.

    return self;
}

- (void)dealloc
{
    [self endAllCalls];
    [_callNetwork stop];
}

#pragma mark - Public

- (BOOL)setupAndReturnError:(NSError **)error
{
    NSAssert(self.dataSource, @"dataSource is needed before setup of OCTSubmanagerCalls");
    __block BOOL status = NO;
    dispatch_once(&_setupOnceToken, ^{
        OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
        self.timer = [[OCTCallTimer alloc] initWithRealmManager:realmManager];

        self.audioEngine = [OCTAudioEngine new];
        self.audioEngine.toxav = self.toxAV;
        self.videoEngine = [OCTVideoEngine new];
        self.videoEngine.toxav = self.toxAV;
        __weak OCTSubmanagerCallsImpl *weakSelf = self;
        self.videoEngine.cameraPausedHandler = ^(BOOL paused) {
            [weakSelf cameraPaused:paused];
        };

        status = [self.videoEngine setupAndReturnError:error];
    });

    return status;
}

- (OCTCall *)callToChat:(OCTChat *)chat enableAudio:(BOOL)enableAudio enableVideo:(BOOL)enableVideo error:(NSError **)error
{
    OCTToxAVAudioBitRate audioBitRate = (enableAudio) ? [OCTSubmanagerCallsImpl callAudioBitRate] : OCTToxAVAudioBitRateDisabled;
    OCTToxAVVideoBitRate videoBitRate = (enableVideo) ? self.videoBitRateAdapter.startBitRate : kOCTToxAVVideoBitRateDisable;


    if (chat.friends.count == 1) {
        OCTFriend *friend = chat.friends.lastObject;
        self.audioEngine.friendNumber = friend.friendNumber;

        if (! [self.toxAV callFriendNumber:friend.friendNumber
                              audioBitRate:audioBitRate
                              videoBitRate:videoBitRate
                                     error:error]) {
            return nil;
        }

        [self checkForCurrentActiveCallAndPause];

        OCTCall *call = [self createCallWithFriend:friend status:OCTCallStatusDialing];

        OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
        [manager updateObject:call withBlock:^(OCTCall *callToUpdate) {
            callToUpdate.status = OCTCallStatusDialing;
            callToUpdate.videoIsEnabled = enableVideo;
        }];

        self.enableMicrophone = YES;

        return call;
    }
    else {
        // TO DO: Group Calls
        return nil;
    }
    return nil;
}

- (BOOL)enableVideoSending:(BOOL)enable forCall:(OCTCall *)call error:(NSError **)error
{
    OCTToxAVVideoBitRate bitrate = (enable) ? self.videoBitRateAdapter.startBitRate : kOCTToxAVVideoBitRateDisable;
    if (! [self setVideoBitrate:bitrate forCall:call error:error]) {
        return NO;
    }

    if (enable && (! [call isPaused])) {
        OCTFriend *friend = [call.chat.friends firstObject];
        self.videoEngine.friendNumber = friend.friendNumber;
        [self.videoEngine startSendingVideo];
        [self startVideoBitRateAdaptationForFriend:friend.friendNumber];
    }
    else {
        [self stopVideoBitRateAdaptation];
        [self.videoEngine stopSendingVideo];
    }

    OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
    [manager updateObject:call withBlock:^(OCTCall *callToUpdate) {
        callToUpdate.videoIsEnabled = enable;
    }];

    return YES;
}

- (BOOL)answerCall:(OCTCall *)call enableAudio:(BOOL)enableAudio enableVideo:(BOOL)enableVideo error:(NSError **)error
{
    OCTToxAVAudioBitRate audioBitRate = (enableAudio) ? [OCTSubmanagerCallsImpl callAudioBitRate] : OCTToxAVAudioBitRateDisabled;
    OCTToxAVVideoBitRate videoBitRate = (enableVideo) ? self.videoBitRateAdapter.startBitRate : kOCTToxAVVideoBitRateDisable;

    if (call.chat.friends.count == 1) {

        OCTFriend *friend = call.chat.friends.firstObject;

        if (! [self.toxAV answerIncomingCallFromFriend:friend.friendNumber
                                          audioBitRate:audioBitRate
                                          videoBitRate:videoBitRate
                                                 error:error]) {
            return NO;
        }

        [self checkForCurrentActiveCallAndPause];

        OCTRealmManager *manager = [self.dataSource managerGetRealmManager];
        [manager updateObject:call withBlock:^(OCTCall *callToUpdate) {
            callToUpdate.status = OCTCallStatusActive;
            callToUpdate.videoIsEnabled = enableVideo;
        }];

        self.enableMicrophone = YES;
        [self startEnginesAndTimer:YES forCall:call];

        return YES;
    }
    else {
        // TO DO: Group Calls
        return NO;
    }
}

- (BOOL)enableMicrophone
{
    return self.audioEngine.enableMicrophone;
}

- (void)setEnableMicrophone:(BOOL)enableMicrophone
{
    self.audioEngine.enableMicrophone = enableMicrophone;
}

- (BOOL)sendCallControl:(OCTToxAVCallControl)control toCall:(OCTCall *)call error:(NSError **)error
{
    if (call.chat.friends.count == 1) {

        OCTFriend *friend = call.chat.friends.firstObject;

        if (! [self.toxAV sendCallControl:control toFriendNumber:friend.friendNumber error:error]) {
            return NO;
        }

        switch (control) {
            case OCTToxAVCallControlResume:
                [self checkForCurrentActiveCallAndPause];
                [self putOnPause:NO call:call];
                break;
            case OCTToxAVCallControlCancel:
                [self addMessageAndDeleteCall:call];

                if ((self.audioEngine.friendNumber == friend.friendNumber) &&
                    ([self.audioEngine isAudioRunning:nil])) {
                    [self startEnginesAndTimer:NO forCall:call];
                }

                break;
            case OCTToxAVCallControlPause:
                [self putOnPause:YES call:call];
                break;
            case OCTToxAVCallControlUnmuteAudio:
                break;
            case OCTToxAVCallControlMuteAudio:
                break;
            case OCTToxAVCallControlHideVideo:
                break;
            case OCTToxAVCallControlShowVideo:
                break;
        }
        return YES;
    }
    else {
        return NO;
    }
}

- (OCTView *)videoFeed
{
    return [self.videoEngine videoFeed];
}

#if DEBUG
- (void)qaPauseCamera:(BOOL)paused
{
    [self.videoEngine qaPauseCamera:paused];
}
#endif

- (NSUInteger)receivedVideoFrameCount
{
    return self.videoEngine.receivedFrameCount;
}

- (void)getVideoCallPreview:(void (^)(CALayer *))completionBlock
{
    [self.videoEngine getVideoCallPreview:completionBlock];
}

- (BOOL)setAudioBitrate:(int)bitrate forCall:(OCTCall *)call error:(NSError **)error
{
    if (call.chat.friends.count == 1) {

        OCTFriend *friend = call.chat.friends.firstObject;

        return [self.toxAV setAudioBitRate:bitrate force:NO forFriend:friend.friendNumber error:error];
    }
    else {
        // TO DO: Group Calls
        return NO;
    }
}

#pragma mark - Setting IO devices

#if ! TARGET_OS_IPHONE

- (BOOL)setAudioInputDevice:(NSString *)deviceUniqueID error:(NSError **)error
{
    return [self.audioEngine setInputDeviceID:deviceUniqueID error:error];
}

- (BOOL)setAudioOutputDevice:(NSString *)deviceUniqueID error:(NSError **)error
{
    return [self.audioEngine setOutputDeviceID:deviceUniqueID error:error];
}

- (BOOL)setVideoInputDevice:(NSString *)deviceUniqueID error:(NSError **)error
{
    return [self.videoEngine switchToCamera:deviceUniqueID error:error];
}

#else

- (BOOL)routeAudioToSpeaker:(BOOL)speaker error:(NSError **)error
{
    return [self.audioEngine routeAudioToSpeaker:speaker error:error];
}

- (BOOL)switchToCameraFront:(BOOL)front error:(NSError **)error
{
    return [self.videoEngine useFrontCamera:front error:error];
}

#endif

#pragma mark Private methods

- (OCTCall *)createCallWithFriend:(OCTFriend *)friend status:(OCTCallStatus)status
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    [self startToxAVIterationIfNeeded];

    return [realmManager createCallWithChat:chat status:status];
}

- (void)startToxAVIterationIfNeeded
{
    // KHANDAQ (task 10, power P5): a call may begin in the background at the idle pace, and its signalling (MSI) goes
    // past the callbacks of OCTTox, so it is no event of the core there: the call takes toxcore's pace here.
    [self.dataSource managerGetTox].idleIterationAllowed = NO;

    if (self.toxAVIterating) {
        return;
    }

    self.toxAVIterating = YES;
    [self.toxAV start];
}

- (void)stopToxAVIterationIfNoCalls
{
    if (! self.toxAVIterating) {
        return;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    if ([realmManager objectsWithClass:[OCTCall class] predicate:nil].count > 0) {
        return;
    }

    self.toxAVIterating = NO;
    [self.toxAV stop];
}

- (OCTCall *)getCurrentCallForFriendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    OCTChat *chat = [realmManager getOrCreateChatWithFriend:friend];

    return [realmManager getCurrentCallForChat:chat];
}

- (void)updateCall:(OCTCall *)call withStatus:(OCTCallStatus)status
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    [realmManager updateObject:call withBlock:^(OCTCall *callToUpdate) {
        callToUpdate.status = status;
    }];
}

- (void)endAllCalls
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    [self startEnginesAndTimer:NO forCall:nil];

    RLMResults *calls = [realmManager objectsWithClass:[OCTCall class] predicate:nil];

    for (OCTCall *call in calls) {
        OCTFriend *friend = call.chat.friends.firstObject;
        [self.toxAV sendCallControl:OCTToxAVCallControlCancel toFriendNumber:friend.friendNumber error:nil];
    }

    [realmManager convertAllCallsToMessages];
    [self stopToxAVIterationIfNoCalls];
}

- (void)putOnPause:(BOOL)pause call:(OCTCall *)call
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    BOOL wasPaused = call.pausedStatus != OCTCallPausedStatusNone;

    if (pause) {
        if (! wasPaused) {
            [self startEnginesAndTimer:NO forCall:call];
        }
    }
    else {
        OCTFriend *friend = [call.chat.friends firstObject];
        self.audioEngine.friendNumber = friend.friendNumber;

        if (call.pausedStatus == OCTCallPausedStatusByUser) {
            [self startEnginesAndTimer:YES forCall:call];
        }
    }

    [realmManager updateObject:call withBlock:^(OCTCall *callToUpdate) {
        if (pause) {
            callToUpdate.pausedStatus |= OCTCallPausedStatusByUser;
            callToUpdate.onHoldStartInterval = callToUpdate.onHoldStartInterval ?: [[NSDate date] timeIntervalSince1970];
        }
        else {
            callToUpdate.pausedStatus &= ~OCTCallPausedStatusByUser;
            callToUpdate.onHoldStartInterval = 0;
        }
    }];
}

- (void)addMessageAndDeleteCall:(OCTCall *)call
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    OCTMessageAbstract *line = [realmManager addMessageCall:call];
    // KHANDAQ (task 31, docs/AUTO-DELETE.md 3.5): a call line carries no end of its own; it ends by the timer this device
    // held at the call's time.
    id<OCTSubmanagerChats> chats = [self.dataSource managerGetChats];
    if ([chats respondsToSelector:@selector(autoDeleteBook)]) {
        [chats.autoDeleteBook judgeNewMessage:line inChat:call.chat];
    }

    if (! [call isPaused]) {
        [self.timer stopTimer];
    }

    // TODO: this one crashes when video was active, and is called directly
    //       there is a race condition somewhere -> fix me!
    __weak OCTSubmanagerCallsImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 1 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        [realmManager deleteObject:call];
        [weakSelf stopToxAVIterationIfNoCalls];
    });
}

- (void)updateCall:(OCTCall *)call withState:(OCTToxAVCallState)state pausedStatus:(OCTCallPausedStatus)pausedStatus
{
    BOOL sendingAudio = NO, sendingVideo = NO, acceptingAudio = NO, acceptingVideo = NO;

    if (state & OCTToxAVFriendCallStateAcceptingAudio) {
        acceptingAudio = YES;
    }

    if (state & OCTToxAVFriendCallStateAcceptingVideo) {
        acceptingVideo = YES;
    }

    if (state & OCTToxAVFriendCallStateSendingAudio) {
        sendingAudio = YES;
    }

    if (state & OCTToxAVFriendCallStateSendingVideo) {
        sendingVideo = YES;
    }

    BOOL wasPaused = call.pausedStatus != OCTCallPausedStatusNone;

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];
    [realmManager updateObject:call withBlock:^(OCTCall *callToUpdate) {
        callToUpdate.friendAcceptingAudio = acceptingAudio;
        callToUpdate.friendAcceptingVideo = acceptingVideo;
        callToUpdate.friendSendingAudio = sendingAudio;
        callToUpdate.friendSendingVideo = sendingVideo;
        callToUpdate.pausedStatus = pausedStatus;

        if (! wasPaused && (state == OCTToxAVFriendCallStatePaused)) {
            callToUpdate.onHoldStartInterval = [[NSDate date] timeIntervalSince1970];
        }
    }];
}

- (void)checkForCurrentActiveCallAndPause
{
    if ([self.audioEngine isAudioRunning:nil] || [self.videoEngine isSendingVideo]) {
        OCTCall *call = [self getCurrentCallForFriendNumber:self.audioEngine.friendNumber];
        [self sendCallControl:OCTToxAVCallControlPause toCall:call error:nil];
    }
}

- (BOOL)setVideoBitrate:(int)bitrate forCall:(OCTCall *)call error:(NSError **)error
{
    if (call.chat.friends.count == 1) {

        OCTFriend *friend = call.chat.friends.firstObject;

        return [self.toxAV setVideoBitRate:bitrate force:NO forFriend:friend.friendNumber error:error];
    }
    else {
        // TO DO: Group Calls
        return NO;
    }
}

- (void)startEnginesAndTimer:(BOOL)start forCall:(OCTCall *)call
{
    if (start) {
        OCTFriend *friend = [call.chat.friends firstObject] ?: [call.chat.friends lastObject];

        self.audioEngine.friendNumber = friend.friendNumber;
        self.videoEngine.friendNumber = friend.friendNumber;

        NSError *error;
        BOOL reconfigureSession = ! self.callKitAudioSessionIsActive;
        if (! [self.audioEngine startAudioFlowForVideoCall:call.videoIsEnabled
                                        reconfigureSession:reconfigureSession
                                                     error:&error]) {
            OCTLogError(@"Error starting audio flow: %@", error);
        }
        self.callKitAudioSessionIsActive = NO;

        // KHANDAQ (task 55): the ladder of the call's video starts afresh, its slow encodes too.
        [self.videoEngine resetVideoLadder];

        if (call.videoIsEnabled) {
            [self.videoEngine startSendingVideo];
            [self startVideoBitRateAdaptationForFriend:friend.friendNumber];
        }

        [self.timer startTimerForCall:call];
    }
    else {
        self.callKitAudioSessionIsActive = NO;
        [self stopVideoBitRateAdaptation];
        [self.audioEngine stopAudioFlow:nil];
        [self.videoEngine stopSendingVideo];
        [self.timer stopTimer];
    }
}

#pragma mark Video bit rate

/**
 * KHANDAQ (CALL-04): while the camera gives no pictures in the middle of a video call of ours, our video goes at a
 * rate of 0, which toxav tells the other side as a state without our video, so they show our photo and not our last
 * picture; when it gives pictures again, the call's rate again. The call's camera switch stays as it is.
 */
- (void)cameraPaused:(BOOL)paused
{
    OCTCall *call = [self getCurrentCallForFriendNumber:self.videoEngine.friendNumber];
    if (! call || call.status != OCTCallStatusActive || ! call.videoIsEnabled || [call isPaused]) {
        return;
    }
    if (paused) {
        [self stopVideoBitRateAdaptation];
        NSError *error;
        if (! [self setVideoBitrate:kOCTToxAVVideoBitRateDisable forCall:call error:&error]) {
            OCTLogInfo(@"video rate 0 for a camera that gives no pictures not set: %@", error);
        }
    }
    else {
        OCTFriend *friend = [call.chat.friends firstObject];
        [self startVideoBitRateAdaptationForFriend:friend.friendNumber];
    }
}

/// The clock of the video bit rate: monotonic, in seconds.
- (NSTimeInterval)videoBitRateClock
{
    return [NSProcessInfo processInfo].systemUptime;
}

- (void)startVideoBitRateAdaptationForFriend:(OCTToxFriendNumber)friendNumber
{
    [self stopVideoBitRateAdaptation];

    self.videoBitRateFriendNumber = friendNumber;
    // KHANDAQ (task 55): the ceiling of Camera quality as it is now, under the network's.
    const OCTCameraQualityChoice quality = [OCTCameraQuality effectiveChoice];
    self.videoQualityCeiling = (OCTToxAVVideoBitRate)[OCTCameraQuality ceilingKbpsForChoice:quality];
    const NSTimeInterval now = [self videoBitRateClock];
    [self.videoBitRateAdapter takeCeiling:[self videoCeilingNow] at:now];
    [self.videoBitRateAdapter restartAt:now];
    [self applyAdaptedVideoBitRate];

    dispatch_source_t timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, dispatch_get_main_queue());
    if (! timer) {
        return;
    }
    dispatch_source_set_timer(timer, dispatch_time(DISPATCH_TIME_NOW, (int64_t)NSEC_PER_SEC), NSEC_PER_SEC, NSEC_PER_SEC / 10);

    __weak OCTSubmanagerCallsImpl *weakSelf = self;
    dispatch_source_set_event_handler(timer, ^{
        OCTSubmanagerCallsImpl *strongSelf = weakSelf;
        if (! strongSelf) {
            return;
        }
        // KHANDAQ (task 55): a network that changed changes the ceiling: down at once, up by the climbs.
        const NSTimeInterval tick = [strongSelf videoBitRateClock];
        const BOOL lowered = [strongSelf.videoBitRateAdapter takeCeiling:[strongSelf videoCeilingNow] at:tick];
        const BOOL climbed = [strongSelf.videoBitRateAdapter tickAt:tick];
        if (lowered || climbed) {
            [strongSelf applyAdaptedVideoBitRate];
        }
    });
    self.videoBitRateTimer = timer;
    dispatch_resume(timer);
}

/// KHANDAQ (task 55): the most the video climbs to now: the lower of Camera quality's and the network's.
- (OCTToxAVVideoBitRate)videoCeilingNow
{
    return (OCTToxAVVideoBitRate)MIN((NSInteger)self.videoQualityCeiling, [self.callNetwork ceilingKbps]);
}

- (void)stopVideoBitRateAdaptation
{
    if (self.videoBitRateTimer) {
        dispatch_source_cancel(self.videoBitRateTimer);
        self.videoBitRateTimer = nil;
    }
}

- (void)applyAdaptedVideoBitRate
{
    NSError *error;
    const OCTToxAVVideoBitRate bitRate = self.videoBitRateAdapter.bitRate;

    if ([self.toxAV setVideoBitRate:bitRate force:NO forFriend:self.videoBitRateFriendNumber error:&error]) {
        OCTLogInfo(@"video bit rate %d kbit/s for friend %d", bitRate, self.videoBitRateFriendNumber);
        // KHANDAQ (task 55): the rate the ladder of the frames goes by.
        self.videoEngine.sendBitRate = bitRate;
    }
    else {
        OCTLogInfo(@"video bit rate %d kbit/s for friend %d not set: %@", bitRate, self.videoBitRateFriendNumber, error);
    }
}

#pragma mark OCTToxAV delegate methods

- (void)toxAV:(OCTToxAV *)toxAV receiveCallAudioEnabled:(BOOL)audio videoEnabled:(BOOL)video friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    NSString *publicKey = [[self.dataSource managerGetTox] publicKeyFromFriendNumber:friendNumber error:nil];
    OCTFriend *friend = [realmManager friendWithPublicKey:publicKey];
    OCTCall *call = [self createCallWithFriend:friend status:OCTCallStatusRinging];

    [realmManager updateObject:call withBlock:^(OCTCall *callToUpdate) {
        callToUpdate.status = OCTCallStatusRinging;
        callToUpdate.caller = friend;
        callToUpdate.friendSendingAudio = audio;
        callToUpdate.friendAcceptingAudio = audio;
        callToUpdate.friendSendingVideo = video;
        callToUpdate.friendAcceptingVideo = video;
    }];

    if ([self.delegate respondsToSelector:@selector(callSubmanager:receiveCall:audioEnabled:videoEnabled:)]) {
        [self.delegate callSubmanager:self receiveCall:call audioEnabled:audio videoEnabled:video];
    }
}

- (void)toxAV:(OCTToxAV *)toxAV callStateChanged:(OCTToxAVCallState)state friendNumber:(OCTToxFriendNumber)friendNumber
{
    OCTCall *call = [self getCurrentCallForFriendNumber:friendNumber];

    if ((state & OCTToxAVFriendCallStateFinished) || (state & OCTToxAVFriendCallStateError)) {

        [self addMessageAndDeleteCall:call];

        if ((self.audioEngine.friendNumber == friendNumber) && [self.audioEngine isAudioRunning:nil]) {
            [self.audioEngine stopAudioFlow:nil];
        }

        if ((self.videoEngine.friendNumber == friendNumber) && [self.videoEngine isSendingVideo]) {
            [self.videoEngine stopSendingVideo];
        }

        if (self.videoBitRateFriendNumber == friendNumber) {
            [self stopVideoBitRateAdaptation];
        }

        return;
    }

    if (call.status == OCTCallStatusDialing) {
        [self updateCall:call withStatus:OCTCallStatusActive];
        [self startEnginesAndTimer:YES forCall:call];
    }

    OCTCallPausedStatus pauseStatus = call.pausedStatus;

    if ((pauseStatus == OCTCallPausedStatusNone) && (state == OCTToxAVFriendCallStatePaused)) {
        [self startEnginesAndTimer:NO forCall:call];
    }

    if ((pauseStatus == OCTCallPausedStatusByFriend) && (state != OCTToxAVFriendCallStatePaused)) {
        [self startEnginesAndTimer:YES forCall:call];
    }

    if (state == OCTToxAVFriendCallStatePaused) {
        pauseStatus |= OCTCallPausedStatusByFriend;
    }
    else {
        pauseStatus &= ~OCTCallPausedStatusByFriend;
    }

    [self updateCall:call withState:state pausedStatus:pauseStatus];
}

- (void)   toxAV:(OCTToxAV *)toxAV
    receiveAudio:(OCTToxAVPCMData *)pcm
     sampleCount:(OCTToxAVSampleCount)sampleCount
        channels:(OCTToxAVChannels)channels
      sampleRate:(OCTToxAVSampleRate)sampleRate
    friendNumber:(OCTToxFriendNumber)friendNumber
{
    // TOXAUDIO: -incoming-audio-
    [self.audioEngine provideAudioFrames:pcm sampleCount:sampleCount channels:channels sampleRate:sampleRate fromFriend:friendNumber];
}

- (void)toxAV:(OCTToxAV *)toxAV audioBitRateStatus:(OCTToxAVAudioBitRate)audioBitRate forFriendNumber:(OCTToxFriendNumber)friendNumber
{
    // TODO https://github.com/Antidote-for-Tox/objcTox/issues/88
}

- (void)toxAV:(OCTToxAV *)toxAV videoBitRateStatus:(OCTToxAVVideoBitRate)videoBitRate forFriendNumber:(OCTToxFriendNumber)friendNumber
{
    // KHANDAQ (calls, 27.11): toxav suggests a lower rate when the other side reports a tenth or more of the call
    // lost; the video goes there. The suggestion comes through the main queue, so it may come after the video was
    // turned off: a rate set then would turn the video back on, so it counts only while the video is sent.
    if ((self.videoBitRateTimer == nil) || (friendNumber != self.videoBitRateFriendNumber)) {
        return;
    }

    if ([self.videoBitRateAdapter takeLossSuggestion:videoBitRate at:[self videoBitRateClock]]) {
        [self applyAdaptedVideoBitRate];
    }
}

- (void)                 toxAV:(OCTToxAV *)toxAV
    receiveVideoFrameWithWidth:(OCTToxAVVideoWidth)width height:(OCTToxAVVideoHeight)height
                        yPlane:(OCTToxAVPlaneData *)yPlane uPlane:(OCTToxAVPlaneData *)uPlane
                        vPlane:(OCTToxAVPlaneData *)vPlane
                       yStride:(OCTToxAVStrideData)yStride uStride:(OCTToxAVStrideData)uStride
                       vStride:(OCTToxAVStrideData)vStride
                  friendNumber:(OCTToxFriendNumber)friendNumber
{
    [self.videoEngine receiveVideoFrameWithWidth:width
                                          height:height
                                          yPlane:yPlane
                                          uPlane:uPlane
                                          vPlane:vPlane
                                         yStride:yStride
                                         uStride:uStride
                                         vStride:vStride
                                    friendNumber:friendNumber];
}

@end
