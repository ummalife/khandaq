// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTToxAV.h"
#import "OCTAudioQueue.h"
#import "TPCircularBuffer.h"
#import "OCTLogging.h"

@import AVFoundation;
@import AudioToolbox;

const int kBufferLength = 384000;
const int kNumberOfChannels = 1;
const int kDefaultSampleRate = 48000;
const int kSampleCount_incoming_audio = 1920;
const int kSampleCount_outgoing_audio = (1920 / 2);
const int kBitsPerByte = 8;
const int kFramesPerPacket = 1;
// if you make this too small, the output queue will silently not play,
// but you will still get fill callbacks; it's really weird
const int kFramesPerOutputBuffer_incoming_audio = kSampleCount_incoming_audio / 4;
const int kFramesPerOutputBuffer_outgoing_audio = kSampleCount_outgoing_audio / 4;
const int kBytesPerSample = sizeof(SInt16);
const int kNumberOfAudioQueueBuffers = 8;
// Tox PCM is often quiet; boost playback without clipping.
const float kCallOutputGain = 2.5f;
// KHANDAQ (calls, 30.11): the boost stops short of full scale (see OCTApplyCallOutputGain).
static const float kCallOutputCeiling = 32000.0f;
// ...and comes back by at most 1 dB a buffer (10 ms) after a loud one.
static const float kCallOutputGainRecovery = 1.122f;

OSStatus (*_AudioQueueAllocateBuffer)(AudioQueueRef inAQ,
                                      UInt32 inBufferByteSize,
                                      AudioQueueBufferRef *outBuffer) = AudioQueueAllocateBuffer;
OSStatus (*_AudioQueueDispose)(AudioQueueRef inAQ,
                               Boolean inImmediate) = AudioQueueDispose;
OSStatus (*_AudioQueueEnqueueBuffer)(AudioQueueRef inAQ,
                                     AudioQueueBufferRef inBuffer,
                                     UInt32 inNumPacketDescs,
                                     const AudioStreamPacketDescription *inPacketDescs) = AudioQueueEnqueueBuffer;
OSStatus (*_AudioQueueFreeBuffer)(AudioQueueRef inAQ,
                                  AudioQueueBufferRef inBuffer) = AudioQueueFreeBuffer;
OSStatus (*_AudioQueueNewInput)(const AudioStreamBasicDescription *inFormat,
                                AudioQueueInputCallback inCallbackProc,
                                void *inUserData,
                                CFRunLoopRef inCallbackRunLoop,
                                CFStringRef inCallbackRunLoopMode,
                                UInt32 inFlags,
                                AudioQueueRef *outAQ) = AudioQueueNewInput;
OSStatus (*_AudioQueueNewOutput)(const AudioStreamBasicDescription *inFormat,
                                 AudioQueueOutputCallback inCallbackProc,
                                 void *inUserData,
                                 CFRunLoopRef inCallbackRunLoop,
                                 CFStringRef inCallbackRunLoopMode,
                                 UInt32 inFlags,
                                 AudioQueueRef *outAQ) = AudioQueueNewOutput;
OSStatus (*_AudioQueueSetProperty)(AudioQueueRef inAQ,
                                   AudioQueuePropertyID inID,
                                   const void *inData,
                                   UInt32 inDataSize) = AudioQueueSetProperty;
OSStatus (*_AudioQueueSetParameter)(AudioQueueRef inAQ,
                                    AudioQueueParameterID inParameterID,
                                    Float32 inValue) = AudioQueueSetParameter;
OSStatus (*_AudioQueueStart)(AudioQueueRef inAQ,
                             const AudioTimeStamp *inStartTime) = AudioQueueStart;
OSStatus (*_AudioQueueStop)(AudioQueueRef inAQ,
                            Boolean inImmediate) = AudioQueueStop;
#if ! TARGET_OS_IPHONE
OSStatus (*_AudioObjectGetPropertyData)(AudioObjectID inObjectID,
                                        const AudioObjectPropertyAddress *inAddress,
                                        UInt32 inQualifierDataSize,
                                        const void *inQualifierData,
                                        UInt32 *ioDataSize,
                                        void *outData) = AudioObjectGetPropertyData;
#endif

static NSError *OCTErrorFromCoreAudioCode(OSStatus resultCode)
{
    return [NSError errorWithDomain:NSOSStatusErrorDomain
                               code:resultCode
                           userInfo:@{NSLocalizedDescriptionKey : @"Consult the CoreAudio header files/google for the meaning of the error code."}];
}

#if ! TARGET_OS_IPHONE
static NSString *OCTGetSystemAudioDevice(AudioObjectPropertySelector sel, NSError **err)
{
    AudioDeviceID devID = 0;
    OSStatus ok = 0;
    UInt32 size = sizeof(AudioDeviceID);
    AudioObjectPropertyAddress address = {
        .mSelector = sel,
        .mScope = kAudioObjectPropertyScopeGlobal,
        .mElement = kAudioObjectPropertyElementMaster
    };

    ok = _AudioObjectGetPropertyData(kAudioObjectSystemObject, &address, 0, NULL, &size, &devID);
    if (ok != kAudioHardwareNoError) {
        OCTLogCCError(@"failed AudioObjectGetPropertyData for system object: %d! Crash may or may not be imminent", ok);
        if (err) {
            *err = OCTErrorFromCoreAudioCode(ok);
        }
        return nil;
    }

    address.mSelector = kAudioDevicePropertyDeviceUID;
    CFStringRef unique = NULL;
    size = sizeof(unique);
    ok = _AudioObjectGetPropertyData(devID, &address, 0, NULL, &size, &unique);
    if (ok != kAudioHardwareNoError) {
        OCTLogCCError(@"failed AudioObjectGetPropertyData for selected device: %d! Crash may or may not be imminent", ok);
        if (err) {
            *err = OCTErrorFromCoreAudioCode(ok);
        }
        return nil;
    }

    return (__bridge NSString *)unique;
}
#endif

@interface OCTAudioQueue ()

// use this to track what nil means in terms of audio device
@property (assign, nonatomic) BOOL isOutput;
@property (assign, nonatomic) AudioStreamBasicDescription streamFmt;
@property (assign, nonatomic) AudioQueueRef audioQueue;
@property (assign, nonatomic) TPCircularBuffer buffer;
@property (assign, nonatomic) BOOL running;

@end

@implementation OCTAudioQueue
{
    AudioQueueBufferRef _AQBuffers[kNumberOfAudioQueueBuffers];
    float _outputGain;  // the output queue's callback thread only
}

- (instancetype)initWithDeviceID:(NSString *)devID isOutput:(BOOL)output error:(NSError **)error
{
    // KHANDAQ (calls, 30.11): 48 kHz on iOS too, whatever the hardware runs at; the queue converts. The queue ran at the
    // session rate, and the microphone's frames went to toxav at it: at 44.1 kHz opus_encoder_create refuses the rate,
    // toxav_audio_send_frame failed every frame, and the other side heard nothing. An output queue follows the rate of
    // the stream it plays (updateSampleRate:numberOfChannels:error:).
    _streamFmt.mSampleRate = kDefaultSampleRate;
    _outputGain = kCallOutputGain;
    _streamFmt.mFormatID = kAudioFormatLinearPCM;
    _streamFmt.mFormatFlags = kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked;
    _streamFmt.mChannelsPerFrame = kNumberOfChannels;
    _streamFmt.mBytesPerFrame = kBytesPerSample * kNumberOfChannels;
    _streamFmt.mBitsPerChannel = kBitsPerByte * kBytesPerSample;
    _streamFmt.mFramesPerPacket = kFramesPerPacket;
    _streamFmt.mBytesPerPacket = kBytesPerSample * kNumberOfChannels * kFramesPerPacket;
    _isOutput = output;
    _deviceID = devID;

    TPCircularBufferInit(&_buffer, kBufferLength);
    OSStatus res = [self createAudioQueue];
    if (res != 0) {
        if (error) {
            *error = OCTErrorFromCoreAudioCode(res);
        }
        return nil;
    }

    return self;
}


- (instancetype)initWithInputDeviceID:(NSString *)devID error:(NSError **)error
{
    // TOXAUDIO: -outgoing-audio-
    return [self initWithDeviceID:devID isOutput:NO error:error];
}

- (instancetype)initWithOutputDeviceID:(NSString *)devID error:(NSError **)error
{
    // TOXAUDIO: -incoming-audio-
    return [self initWithDeviceID:devID isOutput:YES error:error];
}

- (void)dealloc
{
    if (self.running) {
        [self stop:nil];
    }

    if (self.audioQueue) {
        _AudioQueueDispose(self.audioQueue, true);
    }

    TPCircularBufferCleanup(&_buffer);
}

- (OSStatus)createAudioQueue
{
    OSStatus err;
    if (self.isOutput) {
        // TOXAUDIO: -incoming-audio-
        err = _AudioQueueNewOutput(&_streamFmt, (void *)&FillOutputBuffer, (__bridge void *)self, NULL, kCFRunLoopCommonModes, 0, &_audioQueue);
    }
    else {
        // TOXAUDIO: -outgoing-audio-
        err = _AudioQueueNewInput(&_streamFmt, (void *)&InputAvailable, (__bridge void *)self, NULL, kCFRunLoopCommonModes, 0, &_audioQueue);
    }

    if (err != 0) {
        return err;
    }

    if (_deviceID) {
        err = _AudioQueueSetProperty(self.audioQueue, kAudioQueueProperty_CurrentDevice, &_deviceID, sizeof(CFStringRef));
    }

    return err;
}

- (BOOL)begin:(NSError **)error
{
    OCTLogVerbose(@"begin");

    if (! self.audioQueue) {
        OSStatus res = [self createAudioQueue];
        if (res != 0) {
            OCTLogError(@"Can't create the audio queue again after a presumably failed updateSampleRate:... call.");
            if (error) {
                *error = OCTErrorFromCoreAudioCode(res);
            }
            return NO;
        }
    }

    for (int i = 0; i < kNumberOfAudioQueueBuffers; ++i) {
        if (self.isOutput) {
            // TOXAUDIO: -incoming-audio-
            _AudioQueueAllocateBuffer(self.audioQueue, kBytesPerSample * kNumberOfChannels * kFramesPerOutputBuffer_incoming_audio, &(_AQBuffers[i]));
        } else {
            // TOXAUDIO: -outgoing-audio-
            _AudioQueueAllocateBuffer(self.audioQueue, kBytesPerSample * kNumberOfChannels * kFramesPerOutputBuffer_outgoing_audio, &(_AQBuffers[i]));
        }
        _AudioQueueEnqueueBuffer(self.audioQueue, _AQBuffers[i], 0, NULL);
        if (self.isOutput) {
            // TOXAUDIO: -outgoing-audio-
            // For some reason we have to fill it with zero or the callback never gets called.
            FillOutputBuffer(self, self.audioQueue, _AQBuffers[i]);
        }
    }

    OCTLogVerbose(@"Allocated buffers; starting now!");

    if (self.isOutput) {
        _AudioQueueSetParameter(self.audioQueue, kAudioQueueParam_Volume, 1.0f);
    }

    OSStatus res = _AudioQueueStart(self.audioQueue, NULL);
    if (res != 0) {
        if (error) {
            *error = OCTErrorFromCoreAudioCode(res);
        }
        return NO;
    }

    self.running = YES;
    return YES;
}

- (BOOL)stop:(NSError **)error
{
    OCTLogVerbose(@"stop");
    OSStatus res = _AudioQueueStop(self.audioQueue, true);
    if (res != 0) {
        if (error) {
            *error = OCTErrorFromCoreAudioCode(res);
        }
        return NO;
    }

    for (int i = 0; i < kNumberOfAudioQueueBuffers; ++i) {
        _AudioQueueFreeBuffer(self.audioQueue, _AQBuffers[i]);
    }

    OCTLogVerbose(@"Freed buffers");
    self.running = NO;
    return YES;
}

- (TPCircularBuffer *)getBufferPointer
{
    return &_buffer;
}

- (BOOL)setDeviceID:(NSString *)deviceID error:(NSError **)err
{
#if ! TARGET_OS_IPHONE
    if (deviceID == nil) {
        OCTLogVerbose(@"using the default device because nil passed to OCTAudioQueue setDeviceID:");
        deviceID = OCTGetSystemAudioDevice(self.isOutput ?
                                           kAudioHardwarePropertyDefaultOutputDevice :
                                           kAudioHardwarePropertyDefaultInputDevice, err);
        if (! deviceID) {
            return NO;
        }
    }

    BOOL needToRestart = self.running;

    // we need to pause the queue for a sec
    if (needToRestart && ! [self stop:err]) {
        return NO;
    }

    OSStatus ok = _AudioQueueSetProperty(self.audioQueue, kAudioQueueProperty_CurrentDevice, &deviceID, sizeof(CFStringRef));

    if (ok != 0) {
        OCTLogError(@"setDeviceID: Error while live setting device to '%@': %d", deviceID, ok);
        if (err) {
            *err = OCTErrorFromCoreAudioCode(ok);
        }
    }
    else {
        _deviceID = deviceID;
        OCTLogVerbose(@"Successfully set the device id to %@", deviceID);
    }

    if ((needToRestart && ! [self begin:err]) || (ok != 0)) {
        return NO;
    }
    else {
        return YES;
    }
#else
    return NO;
#endif
}

- (BOOL)updateSampleRate:(OCTToxAVSampleRate)sampleRate numberOfChannels:(OCTToxAVChannels)numberOfChannels error:(NSError **)err
{
    OCTLogVerbose(@"updateSampleRate %u, %u", sampleRate, (unsigned int)numberOfChannels);

    BOOL needToRestart = self.running;

    if (needToRestart && ! [self stop:err]) {
        return NO;
    }

    AudioQueueRef aq = self.audioQueue;
    self.audioQueue = nil;
    _AudioQueueDispose(aq, true);

    _streamFmt.mSampleRate = sampleRate;
    _streamFmt.mChannelsPerFrame = numberOfChannels;
    _streamFmt.mBytesPerFrame = kBytesPerSample * numberOfChannels;
    _streamFmt.mBytesPerPacket = kBytesPerSample * numberOfChannels * kFramesPerPacket;

    OSStatus res = [self createAudioQueue];
    if (res != 0) {
        OCTLogError(@"oops, could not recreate the audio queue: %d after samplerate/nc change. enjoy your overflowing buffer", (int)res);
        if (err) {
            *err = OCTErrorFromCoreAudioCode(res);
        }
        return NO;
    }
    else if (needToRestart) {
        return [self begin:err];
    }
    else {
        return YES;
    }
}

// avoid annoying bridge cast in 1st param!
static void InputAvailable(OCTAudioQueue *__unsafe_unretained context,
                           AudioQueueRef inAQ,
                           AudioQueueBufferRef inBuffer,
                           const AudioTimeStamp *inStartTime,
                           UInt32 inNumPackets,
                           const AudioStreamPacketDescription *inPacketDesc)
{
    TPCircularBufferProduceBytes(&(context->_buffer),
                                 inBuffer->mAudioData,
                                 inBuffer->mAudioDataByteSize);

    int32_t availableBytesToConsume;
    void *tail = TPCircularBufferTail(&context->_buffer, &availableBytesToConsume);

    // TOXAUDIO: -outgoing-audio-
    int32_t minimalBytesToConsume = kSampleCount_outgoing_audio * kNumberOfChannels * sizeof(SInt16);

    if (context.isOutput) {
        // TOXAUDIO: -incoming-audio-
        minimalBytesToConsume = kSampleCount_incoming_audio * kNumberOfChannels * sizeof(SInt16);
    }

    int32_t cyclesToConsume = availableBytesToConsume / minimalBytesToConsume;

    for (int32_t i = 0; i < cyclesToConsume; i++) {
        if (context.isOutput) {
            // TOXAUDIO: -incoming-audio-
            context.sendDataBlock(tail, kSampleCount_incoming_audio, context.streamFmt.mSampleRate, kNumberOfChannels);
        } else {
            // TOXAUDIO: -outgoing-audio-
            context.sendDataBlock(tail, kSampleCount_outgoing_audio, context.streamFmt.mSampleRate, kNumberOfChannels);
        }
        TPCircularBufferConsume(&context->_buffer, minimalBytesToConsume);
        tail = TPCircularBufferTail(&context->_buffer, &availableBytesToConsume);
    }

    _AudioQueueEnqueueBuffer(inAQ, inBuffer, 0, NULL);
}

// KHANDAQ (calls, 30.11): the boost was applied and then clamped, so every peak above -8 dBFS of a normal stream was
// cut flat: crackle, and without VoiceProcessingIO's echo canceller (this engine is the fallback) the other side heard
// it too. Now the gain of a buffer is at most what its loudest sample allows under full scale: lowered at once, raised
// back slowly. The waveform keeps its shape. Returns the gain to carry to the next buffer.
static float OCTApplyCallOutputGain(SInt16 *samples, int32_t sampleCount, float gain)
{
    int32_t peak = 0;
    for (int32_t i = 0; i < sampleCount; ++i) {
        peak = MAX(peak, abs((int32_t)samples[i]));
    }
    float allowed = kCallOutputGain;
    if (peak > 0) {
        allowed = MIN(kCallOutputGain, kCallOutputCeiling / (float)peak);
    }
    gain = MIN(gain * kCallOutputGainRecovery, allowed);
    for (int32_t i = 0; i < sampleCount; ++i) {
        samples[i] = (SInt16)lrintf((float)samples[i] * gain);
    }
    return gain;
}

+ (float)applyCallOutputGain:(SInt16 *)samples count:(int32_t)sampleCount gain:(float)gain
{
    return OCTApplyCallOutputGain(samples, sampleCount, gain);
}

static void FillOutputBuffer(OCTAudioQueue *__unsafe_unretained context,
                             AudioQueueRef inAQ,
                             AudioQueueBufferRef inBuffer)
{
    int32_t targetBufferSize = inBuffer->mAudioDataBytesCapacity;
    SInt16 *targetBuffer = inBuffer->mAudioData;

    int32_t availableBytes;
    SInt16 *buffer = TPCircularBufferTail(&context->_buffer, &availableBytes);

    if (buffer) {
        uint32_t cpy = MIN(availableBytes, targetBufferSize);
        memcpy(targetBuffer, buffer, cpy);
        TPCircularBufferConsume(&context->_buffer, cpy);

        int32_t sampleCount = (int32_t)(cpy / (int32_t)sizeof(SInt16));
        if (sampleCount > 0) {
            context->_outputGain = OCTApplyCallOutputGain(targetBuffer, sampleCount, context->_outputGain);
        }

        if (cpy != targetBufferSize) {
            memset(((uint8_t *)targetBuffer) + cpy, 0, targetBufferSize - cpy);
            OCTLogCCWarn(@"warning not enough frames!!!");
        }
        inBuffer->mAudioDataByteSize = targetBufferSize;
    }
    else {
        memset(targetBuffer, 0, targetBufferSize);
        inBuffer->mAudioDataByteSize = targetBufferSize;
    }

    _AudioQueueEnqueueBuffer(inAQ, inBuffer, 0, NULL);
}

@end
