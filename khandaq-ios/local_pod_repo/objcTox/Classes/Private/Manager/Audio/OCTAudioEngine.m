// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTAudioEngine+Private.h"
#import "OCTToxAV+Private.h"
#import "OCTAudioQueue.h"
#import "OCTCallAudioPlayout.h"
#import "OCTCallAudioRateConverter.h"
#import "OCTCallAudioSender.h"
#import "OCTCallMediaStats.h"
#import "OCTLogging.h"
#if DEBUG
#import "OCTVideoEngine.h"
#endif

@import AVFoundation;
@import AudioToolbox;

#if TARGET_OS_IPHONE

// KHANDAQ (#112/#166): call audio ran on software AudioQueues — no VoiceProcessingIO, so no echo
// cancellation and no system voice volume handling (calls were quiet and echoed). OCTVoiceUnitIO
// below is a VoiceProcessingIO-based replacement. The AudioQueue path stays as an automatic
// fallback (VPIO start failure) and as a user-visible escape hatch: set this NSUserDefaults key
// to YES (Settings → Advanced) to force the legacy engine.
NSString *const kOCTCallAudioVPIODisabledKey = @"KhandaqCallAudioVPIODisabled";
// KHANDAQ (calls, CALL-05): Automatic microphone level of Settings > Calls, on unless this is YES; the voice processing
// unit's AGC was always on, with no row of its own.
static NSString *const kOCTCallAudioAGCDisabledKey = @"KhandaqCallAudioAGCDisabled";

// toxav accepts only 8/12/16/24/48 kHz.
static BOOL OCTIsToxLegalRate(double rate)
{
    return (rate == 8000.0) || (rate == 12000.0) || (rate == 16000.0) || (rate == 24000.0) || (rate == 48000.0);
}

// KHANDAQ (calls, 30.11): the client format of the unit, whatever the route. VoiceProcessingIO converts it to and from
// the hardware rate (44.1 kHz, Bluetooth HFP at 16 or 8 kHz) with its own filters. The unit used to run at the
// session rate, and the call resampled to and from it itself, with straight-line interpolation and no filter: on a
// Bluetooth headset a full-band stream folded back over the voice.
static const double kOCTVoiceClientRate = 48000.0;

@interface OCTVoiceUnitIO : NSObject

// KHANDAQ (calls, 30.11): the client rate for the unit: 48 kHz first, then the session rate, only when toxav takes it as
// it is. `trySet` sets the client format at a rate and says whether the unit took it. 0 when it took none: the unit
// does not start and the call falls back to the AudioQueue engine.
+ (double)clientRateForSessionRate:(double)sessionRate tryingEach:(OSStatus (^)(double rate))trySet;

// KHANDAQ (calls, CALL-05): the unit's AGC, 1 or 0, as Automatic microphone level says.
+ (UInt32)automaticLevel;

// What is queued for the speaker (for the tests).
@property (nonatomic, strong, readonly) OCTCallAudioPlayout *playout;

// KHANDAQ (calls, 30.11): hands one 20 ms chunk of the microphone to toxav. Called on the queue of the
// OCTCallAudioSender, never on the audio IO thread, at a toxav-legal rate.
@property (copy, nonatomic) OCTCallAudioSendBlock sendDataBlock;
@property (assign, nonatomic, readonly) BOOL running;

- (BOOL)begin:(NSError **)error;
- (void)stop;
- (void)provideIncomingPCM:(const SInt16 *)pcm
               sampleCount:(OCTToxAVSampleCount)sampleCount
                  channels:(OCTToxAVChannels)channels
                sampleRate:(OCTToxAVSampleRate)sampleRate;

@end

@implementation OCTVoiceUnitIO
{
    AudioUnit _unit;
    OCTCallAudioSender *_sender;      // the mic (IO thread) to toxav, in 20 ms chunks on the sender's queue
    OCTCallAudioPlayout *_playout;    // toxav's thread to the speaker's render callback, its depth held at a target
    double _unitRate;
    BOOL _unitCreated;
    SInt16 *_renderScratch;           // input-callback pull target
    int32_t _renderScratchFrames;
    OCTCallAudioRateConverter *_incomingConverter;  // toxav's thread only: a stream at another rate than the unit's
}

+ (UInt32)automaticLevel
{
    return [[NSUserDefaults standardUserDefaults] boolForKey:kOCTCallAudioAGCDisabledKey] ? 0 : 1;
}

@synthesize running = _running;

static const int32_t kOCTVoiceScratchFrames = 8192;

- (instancetype)init
{
    self = [super init];
    if (! self) {
        return nil;
    }
    // One for the life of the unit IO: the producer (toxav's thread) holds no lock to read it. startUnit resets it.
    _unitRate = kOCTVoiceClientRate;  // until begin: the rate the unit is asked to run at
    _playout = [[OCTCallAudioPlayout alloc] initWithSampleRate:_unitRate stats:[OCTCallMediaStats sharedStats]];
    _renderScratchFrames = kOCTVoiceScratchFrames;
    _renderScratch = malloc(sizeof(SInt16) * kOCTVoiceScratchFrames);
    return self;
}

- (void)dealloc
{
    [self stop];
    free(_renderScratch);
}

// Speaker: pull PCM queued by provideIncomingPCM; zero-fill on underrun (silence, not garbage).
static OSStatus OCTVoiceRenderOutput(void *inRefCon,
                                     AudioUnitRenderActionFlags *ioActionFlags,
                                     const AudioTimeStamp *inTimeStamp,
                                     UInt32 inBusNumber,
                                     UInt32 inNumberFrames,
                                     AudioBufferList *ioData)
{
    OCTVoiceUnitIO *__unsafe_unretained io = (__bridge OCTVoiceUnitIO *)inRefCon;
    OCTCallAudioPlayout *__unsafe_unretained playout = io->_playout;

    for (UInt32 b = 0; b < ioData->mNumberBuffers; b++) {
        uint8_t *target = ioData->mBuffers[b].mData;
        UInt32 wanted = ioData->mBuffers[b].mDataByteSize;
        UInt32 frames = wanted / (UInt32)sizeof(SInt16);

        OCTCallAudioPlayoutRender(playout, (SInt16 *)target, frames);
        if (frames * (UInt32)sizeof(SInt16) < wanted) {
            target[wanted - 1] = 0;
        }
    }

    return noErr;
}

// Mic: render the hardware input into scratch and push it to the sender. KHANDAQ (calls, 30.11): that is all the
// real-time thread does; the 20 ms chunks, the Opus encoding and toxav's locks are on the sender's queue.
static OSStatus OCTVoiceInputAvailable(void *inRefCon,
                                       AudioUnitRenderActionFlags *ioActionFlags,
                                       const AudioTimeStamp *inTimeStamp,
                                       UInt32 inBusNumber,
                                       UInt32 inNumberFrames,
                                       AudioBufferList *ioData)
{
    OCTVoiceUnitIO *__unsafe_unretained io = (__bridge OCTVoiceUnitIO *)inRefCon;

    if (inNumberFrames > (UInt32)io->_renderScratchFrames) {
        return noErr;
    }

    AudioBufferList abl;
    abl.mNumberBuffers = 1;
    abl.mBuffers[0].mNumberChannels = 1;
    abl.mBuffers[0].mDataByteSize = inNumberFrames * sizeof(SInt16);
    abl.mBuffers[0].mData = io->_renderScratch;

    OSStatus status = AudioUnitRender(io->_unit, ioActionFlags, inTimeStamp, inBusNumber, inNumberFrames, &abl);
    if (status != noErr) {
        return status;
    }

    // The sender is replaced only while the unit is stopped, so no reference is taken here (no retain on this thread).
    OCTCallAudioSender *__unsafe_unretained sender = io->_sender;
    OCTCallAudioSenderPush(sender, abl.mBuffers[0].mData, abl.mBuffers[0].mDataByteSize / (UInt32)sizeof(SInt16));

    return noErr;
}

- (BOOL)begin:(NSError **)error
{
    if (_running) {
        return YES;
    }

    // KHANDAQ (#166): a VoiceProcessingIO unit is invalidated by the system on an audio-session
    // interruption (incoming PSTN call / Siri) or a media-services reset, but nothing here would
    // notice — _running stays YES and audio dies for the rest of the call. Observe both and rebuild
    // the unit. Remove-then-add keeps observers single even if begin is retried.
    NSNotificationCenter *nc = [NSNotificationCenter defaultCenter];
    [nc removeObserver:self name:AVAudioSessionInterruptionNotification object:nil];
    [nc removeObserver:self name:AVAudioSessionMediaServicesWereResetNotification object:nil];
    [nc addObserver:self selector:@selector(handleAudioInterruption:)
               name:AVAudioSessionInterruptionNotification object:nil];
    [nc addObserver:self selector:@selector(handleMediaServicesReset:)
               name:AVAudioSessionMediaServicesWereResetNotification object:nil];

    return [self startUnit:error];
}

- (BOOL)startUnit:(NSError **)error
{
    OSStatus status = noErr;

    AudioComponentDescription desc;
    desc.componentType = kAudioUnitType_Output;
    desc.componentSubType = kAudioUnitSubType_VoiceProcessingIO;
    desc.componentManufacturer = kAudioUnitManufacturer_Apple;
    desc.componentFlags = 0;
    desc.componentFlagsMask = 0;

    AudioComponent component = AudioComponentFindNext(NULL, &desc);
    if (! component) {
        return [self failBegin:error status:-1 stage:@"component"];
    }

    status = AudioComponentInstanceNew(component, &_unit);
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"instance"];
    }
    _unitCreated = YES;

    UInt32 enable = 1;
    status = AudioUnitSetProperty(_unit, kAudioOutputUnitProperty_EnableIO,
                                  kAudioUnitScope_Input, 1, &enable, sizeof(enable));
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"enable-input"];
    }
    status = AudioUnitSetProperty(_unit, kAudioOutputUnitProperty_EnableIO,
                                  kAudioUnitScope_Output, 0, &enable, sizeof(enable));
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"enable-output"];
    }

    // Client format on both app-facing scopes; the unit converts to/from the hardware format.
    double sessionRate = [AVAudioSession sharedInstance].sampleRate;
    AudioUnit unit = _unit;
    __block OSStatus formatStatus = noErr;
    __block NSString *formatStage = @"format";
    double clientRate = [OCTVoiceUnitIO clientRateForSessionRate:sessionRate tryingEach:^OSStatus (double rate) {
        AudioStreamBasicDescription fmt;
        memset(&fmt, 0, sizeof(fmt));
        fmt.mSampleRate = rate;
        fmt.mFormatID = kAudioFormatLinearPCM;
        fmt.mFormatFlags = kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked;
        fmt.mChannelsPerFrame = 1;
        fmt.mBytesPerFrame = sizeof(SInt16);
        fmt.mBitsPerChannel = 8 * sizeof(SInt16);
        fmt.mFramesPerPacket = 1;
        fmt.mBytesPerPacket = sizeof(SInt16);

        formatStage = @"format-input";
        formatStatus = AudioUnitSetProperty(unit, kAudioUnitProperty_StreamFormat,
                                            kAudioUnitScope_Output, 1, &fmt, sizeof(fmt));
        if (formatStatus == noErr) {
            formatStage = @"format-output";
            formatStatus = AudioUnitSetProperty(unit, kAudioUnitProperty_StreamFormat,
                                                kAudioUnitScope_Input, 0, &fmt, sizeof(fmt));
        }
        if (formatStatus != noErr) {
            OCTLogWarn(@"VPIO refused a %.0f Hz client format at %@: %d", rate, formatStage, (int)formatStatus);
        }
        return formatStatus;
    }];
    if (clientRate <= 0) {
        return [self failBegin:error status:((formatStatus != noErr) ? formatStatus : -1) stage:formatStage];
    }
    _unitRate = clientRate;

    // KHANDAQ (calls, 30.11): what was queued for the speaker an interruption ago is not played now, and the new unit
    // may run at another rate.
    [_playout resetWithSampleRate:_unitRate];

    // A new unit gets a new sender: what the old one still held (an interruption ago) is not sent. The unit's rate is
    // one toxav takes, so the chunks go as they are.
    OCTCallAudioSendBlock send = self.sendDataBlock ?: ^OCTCallMediaSendResult (const SInt16 *pcm, int32_t frames,
                                                                                double rate) {
        return OCTCallMediaSendResultSkipped;
    };
    [_sender stop];
    _sender = [[OCTCallAudioSender alloc] initWithSampleRate:_unitRate
                                                       stats:[OCTCallMediaStats sharedStats]
                                                   sendBlock:send];

    AURenderCallbackStruct renderCallback;
    renderCallback.inputProc = OCTVoiceRenderOutput;
    renderCallback.inputProcRefCon = (__bridge void *)self;
    status = AudioUnitSetProperty(_unit, kAudioUnitProperty_SetRenderCallback,
                                  kAudioUnitScope_Input, 0, &renderCallback, sizeof(renderCallback));
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"render-callback"];
    }

    AURenderCallbackStruct inputCallback;
    inputCallback.inputProc = OCTVoiceInputAvailable;
    inputCallback.inputProcRefCon = (__bridge void *)self;
    status = AudioUnitSetProperty(_unit, kAudioOutputUnitProperty_SetInputCallback,
                                  kAudioUnitScope_Global, 1, &inputCallback, sizeof(inputCallback));
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"input-callback"];
    }

    // AGC directly addresses the "very quiet call" complaint; ignore failure (older devices). KHANDAQ (calls,
    // CALL-05): it follows Automatic microphone level of Settings > Calls, read as the call starts.
    UInt32 agc = [OCTVoiceUnitIO automaticLevel];
    AudioUnitSetProperty(_unit, kAUVoiceIOProperty_VoiceProcessingEnableAGC,
                         kAudioUnitScope_Global, 1, &agc, sizeof(agc));

    status = AudioUnitInitialize(_unit);
    if (status != noErr) {
        return [self failBegin:error status:status stage:@"initialize"];
    }

    status = AudioOutputUnitStart(_unit);
    if (status != noErr) {
        AudioUnitUninitialize(_unit);
        return [self failBegin:error status:status stage:@"start"];
    }

    OCTLogInfo(@"VPIO call audio started (client format %.0f Hz, session %.0f Hz)", _unitRate, sessionRate);
    _running = YES;
    return YES;
}

- (BOOL)failBegin:(NSError **)error status:(OSStatus)status stage:(NSString *)stage
{
    OCTLogError(@"VPIO setup failed at %@: %d", stage, (int)status);
    if (_unitCreated) {
        AudioComponentInstanceDispose(_unit);
        _unit = NULL;
        _unitCreated = NO;
    }
    if (error) {
        *error = [NSError errorWithDomain:NSOSStatusErrorDomain
                                     code:status
                                 userInfo:@{NSLocalizedDescriptionKey :
                                                [NSString stringWithFormat:@"VoiceProcessingIO setup failed at %@", stage]}];
    }
    return NO;
}

- (void)stop
{
    // Unregister first so no interruption/reset notification can restart the unit during teardown.
    [[NSNotificationCenter defaultCenter] removeObserver:self];
    [self disposeUnit];
    [_sender stop];
    _sender = nil;
    _running = NO;
}

- (OCTCallAudioPlayout *)playout
{
    return _playout;
}

+ (double)clientRateForSessionRate:(double)sessionRate tryingEach:(OSStatus (^)(double rate))trySet
{
    if (trySet(kOCTVoiceClientRate) == noErr) {
        return kOCTVoiceClientRate;
    }
    if ((sessionRate != kOCTVoiceClientRate) && OCTIsToxLegalRate(sessionRate) && (trySet(sessionRate) == noErr)) {
        return sessionRate;
    }
    return 0;
}

// Tears down the AudioUnit but keeps the object + ring buffers alive (used by stop and restartUnit).
- (void)disposeUnit
{
    if (_unitCreated) {
        if (_running) {
            AudioOutputUnitStop(_unit);
            AudioUnitUninitialize(_unit);
        }
        AudioComponentInstanceDispose(_unit);
        _unit = NULL;
        _unitCreated = NO;
    }
}

- (void)handleAudioInterruption:(NSNotification *)note
{
    NSNumber *type = note.userInfo[AVAudioSessionInterruptionTypeKey];
    // On .began the system already stopped our unit; rebuild it when the interruption ends.
    if (type.unsignedIntegerValue == AVAudioSessionInterruptionTypeEnded) {
        [self restartUnit];
    }
}

- (void)handleMediaServicesReset:(NSNotification *)note
{
    // After a media-services reset EVERY audio object is invalid — full rebuild.
    [self restartUnit];
}

- (void)restartUnit
{
    OCTLogInfo(@"VPIO restarting unit after audio-session event");
    [self disposeUnit];
    _running = NO;

    // Best-effort: the call session may need reactivating before the unit can start.
    NSError *sessionErr = nil;
    [[AVAudioSession sharedInstance] setActive:YES error:&sessionErr];

    NSError *startErr = nil;
    if (! [self startUnit:&startErr]) {
        OCTLogError(@"VPIO restart failed: %@", startErr);
    }
}

- (void)provideIncomingPCM:(const SInt16 *)pcm
               sampleCount:(OCTToxAVSampleCount)sampleCount
                  channels:(OCTToxAVChannels)channels
                sampleRate:(OCTToxAVSampleRate)sampleRate
{
    if ((! pcm) || (sampleCount == 0) || (channels == 0)) {
        return;
    }

    // Downmix to mono in a local buffer (frames from toxav are ≤ 60ms, well under the scratch cap).
    static const int32_t kMaxIncomingFrames = kOCTVoiceScratchFrames;
    SInt16 mono[kMaxIncomingFrames];
    int32_t frames = (int32_t)MIN((int32_t)sampleCount, kMaxIncomingFrames);

    if (channels == 1) {
        memcpy(mono, pcm, frames * sizeof(SInt16));
    }
    else {
        for (int32_t i = 0; i < frames; i++) {
            int32_t sum = 0;
            for (int32_t c = 0; c < (int32_t)channels; c++) {
                sum += pcm[i * channels + c];
            }
            mono[i] = (SInt16)(sum / (int32_t)channels);
        }
    }

    NSTimeInterval now = [NSProcessInfo processInfo].systemUptime;
    const double unitRate = _unitRate;
    if ((double)sampleRate == unitRate) {
        [_playout enqueuePCM:mono frames:frames at:now];
        return;
    }

    // KHANDAQ (calls, 30.11): a stream at another rate than the unit's (the other side sends 16 or 24 kHz, or the unit
    // took the session rate) goes through AVAudioConverter, kept from frame to frame so its filter runs on across them.
    OCTCallAudioRateConverter *converter = _incomingConverter;
    if ((converter == nil) || (converter.inputRate != (double)sampleRate) || (converter.outputRate != unitRate)) {
        converter = [[OCTCallAudioRateConverter alloc] initWithInputRate:(double)sampleRate outputRate:unitRate];
        _incomingConverter = converter;
        if (converter == nil) {
            return;
        }
    }
    // In pieces whose output fits `converted` (outputCapacityForFrames keeps 256 samples of room for the filter):
    // nothing is cut off, whatever the two rates.
    SInt16 converted[kMaxIncomingFrames];
    const int32_t piece = MAX(1, (int32_t)floor((double)(kMaxIncomingFrames - 256) * (double)sampleRate / unitRate) - 1);
    for (int32_t offset = 0; offset < frames; offset += piece) {
        const int32_t take = MIN(piece, frames - offset);
        int32_t out = [converter convert:mono + offset frames:take into:converted capacity:kMaxIncomingFrames];
        if (out > 0) {
            [_playout enqueuePCM:converted frames:out at:now];
        }
    }
}

@end

#endif

@interface OCTAudioEngine ()

@property (nonatomic, assign) OCTToxAVSampleRate outputSampleRate;
@property (nonatomic, assign) OCTToxAVChannels outputNumberOfChannels;
#if TARGET_OS_IPHONE
// KHANDAQ (#166): ATOMIC on purpose — provideAudioFrames runs on the toxav receive thread and reads
// voiceIO while stopAudioFlow nils it on the main thread. A nonatomic getter would hand back a pointer
// that stopAudioFlow can dealloc mid-use (freeing the ring buffers under provideIncomingPCM →
// use-after-free crash). The atomic getter retains+autoreleases, so a local strong capture keeps the
// object alive across the call. Every read below takes a local strong ref before use.
@property (atomic, strong) OCTVoiceUnitIO *voiceIO;
#endif
#if DEBUG
// KHANDAQ (task 33): the silence a walk sends in place of the microphone (OCTVideoEngine qaCallMediaOn); set and cleared
// on the main thread, read by isAudioRunning from any thread.
@property (atomic, strong) dispatch_source_t qaSilenceTimer;
#endif

@end

@implementation OCTAudioEngine

// The AudioQueue fallback sends from the queue's callback thread, which may wait this long for a busy toxav.
static const NSUInteger kOCTAudioQueueSendAttempts = 4;
static const useconds_t kOCTAudioQueueSendRetryPauseUs = 500;

#pragma mark - LifeCycle
- (instancetype)init
{
    self = [super init];
    if (! self) {
        return nil;
    }

    _outputSampleRate = kDefaultSampleRate;
    _outputNumberOfChannels = kNumberOfChannels;
    _enableMicrophone = YES;

    return self;
}

#pragma mark - SPI

#if ! TARGET_OS_IPHONE

- (BOOL)setInputDeviceID:(NSString *)inputDeviceID error:(NSError **)error
{
    // if audio is not active, we can't really be bothered to check that the
    // device exists; we rely on startAudioFlow: to fail later.
    if (! self.inputQueue) {
        _inputDeviceID = inputDeviceID;
        return YES;
    }

    if ([self.inputQueue setDeviceID:inputDeviceID error:error]) {
        _inputDeviceID = inputDeviceID;
        return YES;
    }

    return NO;
}

- (BOOL)setOutputDeviceID:(NSString *)outputDeviceID error:(NSError **)error
{
    if (! self.outputQueue) {
        _outputDeviceID = outputDeviceID;
        return YES;
    }

    if ([self.outputQueue setDeviceID:outputDeviceID error:error]) {
        _outputDeviceID = outputDeviceID;
        return YES;
    }

    return NO;
}

#else

- (BOOL)routeAudioToSpeaker:(BOOL)speaker error:(NSError **)error
{
    AVAudioSession *session = [AVAudioSession sharedInstance];

    AVAudioSessionPortOverride override = speaker
        ? AVAudioSessionPortOverrideSpeaker
        : AVAudioSessionPortOverrideNone;

    // KHANDAQ: a speaker toggle must be a *pure* output-port override. We previously also
    // re-applied setMode: on every toggle ("keep the active call mode"). The call audio ran on
    // software AudioQueues then; they remain the fallback when the VoiceProcessingIO unit
    // (OCTVoiceUnitIO, the engine since #112/#166) cannot start or is switched off in
    // Settings > Calls, and OCTAudioQueue does NOT observe route-change/interruption
    // notifications, so the extra setMode: reconfiguration tore down the still-running input
    // and output queues on rapid toggles, leaving the mic and speaker both dead after a couple
    // of taps mid-call. overrideOutputAudioPort: alone reroutes output without disturbing either
    // engine.
    return [session overrideOutputAudioPort:override error:error];
}

#endif

#if TARGET_OS_IPHONE
- (BOOL)ensureRecordPermission:(NSError **)error
{
    AVAudioSessionRecordPermission permission = [[AVAudioSession sharedInstance] recordPermission];

    if (permission == AVAudioSessionRecordPermissionGranted) {
        return YES;
    }

    if (error) {
        NSString *message = (permission == AVAudioSessionRecordPermissionDenied)
            ? @"Microphone permission denied"
            : @"Microphone permission not granted";
        *error = [NSError errorWithDomain:@"OCTAudioEngine"
                                     code:1
                                 userInfo:@{NSLocalizedDescriptionKey : message}];
    }

    return NO;
}

- (BOOL)configureAudioSessionForVideoCall:(BOOL)videoCall
                            reconfigure:(BOOL)reconfigure
                                  error:(NSError **)error
{
    AVAudioSession *session = [AVAudioSession sharedInstance];
    AVAudioSessionCategoryOptions options = AVAudioSessionCategoryOptionAllowBluetooth;
    if (videoCall) {
        options |= AVAudioSessionCategoryOptionDefaultToSpeaker;
    }
    NSString *mode = videoCall ? AVAudioSessionModeVideoChat : AVAudioSessionModeVoiceChat;
    AVAudioSessionPortOverride portOverride = videoCall
        ? AVAudioSessionPortOverrideSpeaker
        : AVAudioSessionPortOverrideNone;

    // Always apply category/mode/route — even when CallKit already activated the session.
    if (! [session setCategory:AVAudioSessionCategoryPlayAndRecord
                   withOptions:options
                         error:error]) {
        return NO;
    }
    if (! [session setPreferredSampleRate:kDefaultSampleRate error:error]) {
        return NO;
    }
    if (! [session setPreferredIOBufferDuration:0.005 error:error]) {
        return NO;
    }
    if (! [session setMode:mode error:error]) {
        return NO;
    }
    if (! [session overrideOutputAudioPort:portOverride error:error]) {
        return NO;
    }

    if (reconfigure) {
        if (! [session setActive:YES error:error]) {
            return NO;
        }
    }

    return YES;
}
#endif

- (BOOL)startAudioFlow:(NSError **)error
{
    return [self startAudioFlowForVideoCall:NO reconfigureSession:YES error:error];
}

- (BOOL)startAudioFlowForVideoCall:(BOOL)videoCall
              reconfigureSession:(BOOL)reconfigureSession
                           error:(NSError **)error
{
#if DEBUG
    if ([OCTVideoEngine qaCallMediaOn]) {
        [self qaStartSilence];
        return YES;
    }
#endif
#if TARGET_OS_IPHONE
    if (! [self ensureRecordPermission:error]) {
        OCTLogError(@"Cannot start audio flow without microphone permission: %@", error ? *error : nil);
        return NO;
    }

    if (! [self configureAudioSessionForVideoCall:videoCall
                                    reconfigure:reconfigureSession
                                          error:error]) {
        OCTLogError(@"Failed to configure AVAudioSession: %@", error ? *error : nil);
        return NO;
    }
#endif

#if TARGET_OS_IPHONE
    // KHANDAQ (#112/#166): prefer the VoiceProcessingIO engine (AEC + AGC + proper voice volume);
    // fall back to the legacy AudioQueue path automatically if it fails to start, or when the
    // user disabled it in Settings → Advanced.
    if (! [[NSUserDefaults standardUserDefaults] boolForKey:kOCTCallAudioVPIODisabledKey]) {
        OCTVoiceUnitIO *voiceIO = [[OCTVoiceUnitIO alloc] init];

        OCTAudioEngine *__weak welfVoice = self;
        voiceIO.sendDataBlock = ^OCTCallMediaSendResult (const SInt16 *pcm, int32_t frames, double rate) {
            OCTAudioEngine *aoi = welfVoice;

            if (! aoi.enableMicrophone) {
                return OCTCallMediaSendResultSkipped;
            }
            // On the sender's queue; the sender retries a busy toxav and counts the outcome.
            return [aoi.toxav trySendAudioFrame:pcm
                                    sampleCount:(OCTToxAVSampleCount)frames
                                       channels:1
                                     sampleRate:(OCTToxAVSampleRate)rate
                                       toFriend:aoi.friendNumber];
        };

        NSError *voiceError = nil;
        if ([voiceIO begin:&voiceError]) {
            self.voiceIO = voiceIO;
            return YES;
        }

        OCTLogError(@"VPIO engine failed to start (%@) — falling back to AudioQueue call audio", voiceError);
    }
#endif

    [self makeQueues:error];

    if (! (self.outputQueue && self.inputQueue)) {
        return NO;
    }

    OCTAudioEngine *__weak welf = self;
    self.inputQueue.sendDataBlock = ^(void *data, OCTToxAVSampleCount samples, OCTToxAVSampleRate rate, OCTToxAVChannels channelCount) {
        OCTAudioEngine *aoi = welf;

        if (aoi.enableMicrophone) {
            // TOXAUDIO: -outgoing-audio-
            // KHANDAQ (calls, 30.11): the AudioQueue callback thread may wait a moment, so a busy toxav gets the
            // chunk again instead of losing it; what still fails is counted for the call log.
            OCTToxAV *toxav = aoi.toxav;
            OCTToxFriendNumber friendNumber = aoi.friendNumber;
            __block OCTCallMediaSendResult result = OCTCallMediaSendResultFailed;
            NSUInteger attempts = [OCTToxAV attemptWhileBusy:^BOOL {
                result = [toxav trySendAudioFrame:data
                                      sampleCount:samples
                                         channels:channelCount
                                       sampleRate:rate
                                         toFriend:friendNumber];
                return result == OCTCallMediaSendResultBusy;
            } maxAttempts:kOCTAudioQueueSendAttempts pauseMicroseconds:kOCTAudioQueueSendRetryPauseUs];
            OCTCallMediaStats *stats = [OCTCallMediaStats sharedStats];
            if (result == OCTCallMediaSendResultSent) {
                OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioSent, 1);
                if (attempts > 1) {
                    OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioSentAfterBusy, 1);
                }
            }
            else if (result == OCTCallMediaSendResultBusy) {
                OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioDroppedBusy, 1);
            }
            else {
                OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioFailed, 1);
            }
        }
    };

    // TOXAUDIO: -incoming-audio-
    [self.outputQueue updateSampleRate:self.outputSampleRate numberOfChannels:self.outputNumberOfChannels error:nil];

    if (! [self.inputQueue begin:error] || ! [self.outputQueue begin:error]) {
        OCTLogError(@"Failed to start audio queues: %@", error ? *error : nil);
        return NO;
    }

    return YES;
}

- (BOOL)stopAudioFlow:(NSError **)error
{
#if DEBUG
    if ([OCTVideoEngine qaCallMediaOn]) {
        [self qaStopSilence];
        return YES;
    }
#endif
#if TARGET_OS_IPHONE
    if (self.voiceIO) {
        [self.voiceIO stop];
        self.voiceIO = nil;

        AVAudioSession *session = [AVAudioSession sharedInstance];
        return [session setActive:NO error:error];
    }
#endif

    if (! [self.inputQueue stop:error] || ! [self.outputQueue stop:error]) {
        return NO;
    }

#if TARGET_OS_IPHONE
    AVAudioSession *session = [AVAudioSession sharedInstance];
    BOOL ret = [session setActive:NO error:error];
#else
    BOOL ret = YES;
#endif

    self.inputQueue = nil;
    self.outputQueue = nil;
    return ret;
}

- (void)provideAudioFrames:(OCTToxAVPCMData *)pcm sampleCount:(OCTToxAVSampleCount)sampleCount channels:(OCTToxAVChannels)channels sampleRate:(OCTToxAVSampleRate)sampleRate fromFriend:(OCTToxFriendNumber)friendNumber
{
#if DEBUG
    if ([OCTVideoEngine qaCallMediaOn]) {
        // Counted for the call log as the playout counts it, and played nowhere.
        OCTCallMediaStatsAdd([OCTCallMediaStats sharedStats], OCTCallMediaCounterAudioReceived, 1);
        return;
    }
#endif
#if TARGET_OS_IPHONE
    OCTVoiceUnitIO *io = self.voiceIO; // atomic getter → strong ref, safe against concurrent stop
    if (io) {
        [io provideIncomingPCM:pcm sampleCount:sampleCount channels:channels sampleRate:sampleRate];
        return;
    }
#endif

    // TOXAUDIO: -incoming-audio-
    // KHANDAQ (audit): take a local strong ref so a concurrent stopAudioFlow (main thread) can't
    // dealloc the queue between the nil-check and the buffer write on this (toxav) thread.
    OCTAudioQueue *outQ = self.outputQueue;
    if (outQ == nil) {
        return;
    }
    int32_t len = (int32_t)(channels * sampleCount * sizeof(OCTToxAVPCMData));
    TPCircularBuffer *buf = [outQ getBufferPointer];
    if (buf) {
        TPCircularBufferProduceBytes(buf, pcm, len);
    }

    if ((self.outputSampleRate != sampleRate) || (self.outputNumberOfChannels != channels)) {
        // failure is logged by OCTAudioQueue.
        [outQ updateSampleRate:sampleRate numberOfChannels:channels error:nil];

        self.outputSampleRate = sampleRate;
        self.outputNumberOfChannels = channels;
    }
}

- (BOOL)isAudioRunning:(NSError **)error
{
#if DEBUG
    if ([OCTVideoEngine qaCallMediaOn]) {
        return self.qaSilenceTimer != nil;
    }
#endif
#if TARGET_OS_IPHONE
    OCTVoiceUnitIO *io = self.voiceIO;
    if (io) {
        return io.running;
    }
#endif
    return self.inputQueue.running && self.outputQueue.running;
}

#if DEBUG
#pragma mark - KHANDAQ (task 33) the silence of a walk, Debug builds only

/// 20 ms of silence at 48 kHz, mono, every 20 ms while the microphone is on, counted as the microphone's would be; no
/// audio unit, queue or session is touched.
- (void)qaStartSilence
{
    if (self.qaSilenceTimer) {
        return;
    }
    dispatch_queue_t queue = dispatch_queue_create("me.dvor.objcTox.OCTAudioEngine.qaSilence", DISPATCH_QUEUE_SERIAL);
    dispatch_source_t timer = dispatch_source_create(DISPATCH_SOURCE_TYPE_TIMER, 0, 0, queue);
    dispatch_source_set_timer(timer, dispatch_time(DISPATCH_TIME_NOW, 0), 20 * NSEC_PER_MSEC, NSEC_PER_MSEC);
    __weak OCTAudioEngine *weakSelf = self;
    dispatch_source_set_event_handler(timer, ^{
        static OCTToxAVPCMData silence[960];
        OCTAudioEngine *engine = weakSelf;
        if (! engine.enableMicrophone) {
            return;
        }
        OCTCallMediaSendResult result = [engine.toxav trySendAudioFrame:silence
                                                            sampleCount:960
                                                               channels:1
                                                             sampleRate:48000
                                                               toFriend:engine.friendNumber];
        OCTCallMediaStats *stats = [OCTCallMediaStats sharedStats];
        if (result == OCTCallMediaSendResultSent) {
            OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioSent, 1);
        }
        else if (result == OCTCallMediaSendResultBusy) {
            OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioDroppedBusy, 1);
        }
        else {
            OCTCallMediaStatsAdd(stats, OCTCallMediaCounterAudioFailed, 1);
        }
    });
    self.qaSilenceTimer = timer;
    dispatch_resume(timer);
    OCTLogInfo(@"QA call media: silence in place of the microphone");
}

- (void)qaStopSilence
{
    dispatch_source_t timer = self.qaSilenceTimer;
    if (! timer) {
        return;
    }
    dispatch_source_cancel(timer);
    self.qaSilenceTimer = nil;
    OCTLogInfo(@"QA call media: silence stops");
}
#endif

- (void)makeQueues:(NSError **)error
{
    // Note: OCTAudioQueue handles the case where the device ids are nil - in that case
    // we don't set the device explicitly, and the default is used.
#if TARGET_OS_IPHONE
    // TOXAUDIO: -incoming-audio-
    self.outputQueue = [[OCTAudioQueue alloc] initWithOutputDeviceID:nil error:error];
    // TOXAUDIO: -outgoing-audio-
    self.inputQueue = [[OCTAudioQueue alloc] initWithInputDeviceID:nil error:error];
#else
    self.outputQueue = [[OCTAudioQueue alloc] initWithOutputDeviceID:self.outputDeviceID error:error];
    self.inputQueue = [[OCTAudioQueue alloc] initWithInputDeviceID:self.inputDeviceID error:error];
#endif
}

@end
