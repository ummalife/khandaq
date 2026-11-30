// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTCallAudioRateConverter.h"

@import AVFoundation;

// toxav's frames are at most 120 ms; at 48 kHz that is 5760 samples.
static const AVAudioFrameCount kOCTRateConverterMaxInputFrames = 8192;

@implementation OCTCallAudioRateConverter
{
    AVAudioConverter *_converter;
    AVAudioPCMBuffer *_input;
    AVAudioPCMBuffer *_output;
}

- (instancetype)initWithInputRate:(double)inputRate outputRate:(double)outputRate
{
    self = [super init];
    if (! self) {
        return nil;
    }
    if ((inputRate <= 0) || (outputRate <= 0)) {
        return nil;
    }
    _inputRate = inputRate;
    _outputRate = outputRate;

    AVAudioFormat *inputFormat = [[AVAudioFormat alloc] initWithCommonFormat:AVAudioPCMFormatInt16
                                                                  sampleRate:inputRate
                                                                    channels:1
                                                                 interleaved:YES];
    AVAudioFormat *outputFormat = [[AVAudioFormat alloc] initWithCommonFormat:AVAudioPCMFormatInt16
                                                                   sampleRate:outputRate
                                                                     channels:1
                                                                  interleaved:YES];
    if ((inputFormat == nil) || (outputFormat == nil)) {
        return nil;
    }
    _converter = [[AVAudioConverter alloc] initFromFormat:inputFormat toFormat:outputFormat];
    if (_converter == nil) {
        return nil;
    }
    // Normal at the highest quality: measured on the mac, a 16 kHz stream comes out at 48 kHz about 3 ms later with
    // speech 72 dB clean in its band. Mastering is cleaner still but holds back about 36 ms, too much for a call.
    _converter.sampleRateConverterAlgorithm = AVSampleRateConverterAlgorithm_Normal;
    _converter.sampleRateConverterQuality = AVAudioQualityMax;

    _input = [[AVAudioPCMBuffer alloc] initWithPCMFormat:inputFormat frameCapacity:kOCTRateConverterMaxInputFrames];
    _output = [[AVAudioPCMBuffer alloc] initWithPCMFormat:outputFormat
                                            frameCapacity:(AVAudioFrameCount)[self outputCapacityForFrames:
                                                                              (int32_t)kOCTRateConverterMaxInputFrames]];
    if ((_input == nil) || (_output == nil)) {
        return nil;
    }
    return self;
}

- (int32_t)outputCapacityForFrames:(int32_t)frames
{
    // What the frames make at the new rate, and room for what the filter held back from the frames before.
    return (int32_t)ceil((double)frames * _outputRate / _inputRate) + 256;
}

- (int32_t)convert:(const SInt16 *)input frames:(int32_t)frames into:(SInt16 *)output capacity:(int32_t)capacity
{
    if ((input == NULL) || (output == NULL) || (frames <= 0) || (capacity <= 0)) {
        return 0;
    }
    int32_t written = 0;
    int32_t offset = 0;
    while (offset < frames) {
        const int32_t take = MIN(frames - offset, (int32_t)kOCTRateConverterMaxInputFrames);
        memcpy(_input.int16ChannelData[0], input + offset, (size_t)take * sizeof(SInt16));
        _input.frameLength = (AVAudioFrameCount)take;
        offset += take;

        _output.frameLength = 0;
        __block BOOL supplied = NO;
        AVAudioPCMBuffer *source = _input;
        NSError *error = nil;
        AVAudioConverterOutputStatus status =
            [_converter convertToBuffer:_output error:&error withInputFromBlock:^AVAudioBuffer *(
                            AVAudioPacketCount packets, AVAudioConverterInputStatus *inputStatus) {
                if (supplied) {
                    // The stream goes on: the converter keeps its filter's state for the next frame.
                    *inputStatus = AVAudioConverterInputStatus_NoDataNow;
                    return nil;
                }
                supplied = YES;
                *inputStatus = AVAudioConverterInputStatus_HaveData;
                return source;
            }];
        if (status == AVAudioConverterOutputStatus_Error) {
            return written;
        }
        const int32_t produced = MIN((int32_t)_output.frameLength, capacity - written);
        if (produced > 0) {
            memcpy(output + written, _output.int16ChannelData[0], (size_t)produced * sizeof(SInt16));
            written += produced;
        }
    }
    return written;
}

@end
