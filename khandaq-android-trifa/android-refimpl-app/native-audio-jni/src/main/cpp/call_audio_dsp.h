/*
 * KHANDAQ (calls, 30.11): the microphone side of a call's sound processing, and the reference the echo
 * canceller takes from the speaker side.
 *
 * It lives apart from native-audio-jni.c so that it has no OpenSL and no JNI in it: the same file is built
 * into the app and into scripts/check-android-call-audio.py, which runs it on recorded speech with a
 * modelled echo. What the check measures is this code, not a copy of it.
 *
 * Threads: the player side only ever calls call_far_queue_push(). Everything else, the echo canceller
 * included, runs on the recorder's thread, so no processing state is shared between the two.
 */
#ifndef KHANDAQ_CALL_AUDIO_DSP_H
#define KHANDAQ_CALL_AUDIO_DSP_H

#include <pthread.h>
#include <stddef.h>
#include <stdint.h>

#define CALL_DSP_SAMPLE_RATE 48000
/* 10 ms at 48 kHz: the unit the processing works in. A recorded buffer is a whole number of these. */
#define CALL_DSP_BLOCK 480
/* The same 10 ms at the 16 kHz the echo canceller runs at. */
#define CALL_DSP_BLOCK_16K 160
/* The longest recorded buffer the processing takes (the recorder delivers 40 ms). */
#define CALL_DSP_MAX_CAPTURE (CALL_DSP_BLOCK * 12)
/* What the speaker played and the recorder thread has not yet handed to the canceller: 500 ms. */
#define CALL_FAR_QUEUE_SAMPLES (CALL_DSP_SAMPLE_RATE / 2)

/*
 * What the speaker played, mono 48 kHz, in the order it was played. A static instance needs only
 * {PTHREAD_MUTEX_INITIALIZER}; anything else is set up with call_far_queue_init().
 */
typedef struct CallFarQueue
{
    pthread_mutex_t lock;
    int16_t samples[CALL_FAR_QUEUE_SAMPLES];
    size_t read;
    size_t count;
    /* samples the recorder thread did not take in time, oldest first, and that were overwritten */
    uint64_t dropped;
} CallFarQueue;

void call_far_queue_init(CallFarQueue *queue);

void call_far_queue_destroy(CallFarQueue *queue);

/* Any number of samples, from any thread. When the queue is full the oldest samples go. */
void call_far_queue_push(CallFarQueue *queue, const int16_t *pcm, size_t samples);

void call_far_queue_clear(CallFarQueue *queue);

/* Takes the oldest whole multiples of `multiple` samples, at most `max_samples`. Returns how many. */
size_t call_far_queue_take(CallFarQueue *queue, int16_t *out, size_t max_samples, size_t multiple);

typedef struct CallDsp CallDsp;

/* NULL when a part could not be set up; the caller then sends the microphone unprocessed. */
CallDsp *call_dsp_create(void);

void call_dsp_destroy(CallDsp *dsp);

/*
 * One recorded buffer, mono 48 kHz, processed in place. A buffer that is not a whole number of 10 ms
 * blocks, or longer than CALL_DSP_MAX_CAPTURE, is left as it is.
 *   aec            the echo canceller (and the 16 kHz noise suppressor in front of it)
 *   ns             RNNoise
 *   agc            the gain control
 *   aec_delay_ms   the canceller's starting guess of the speaker-to-microphone delay
 */
void call_dsp_process_capture(CallDsp *dsp, CallFarQueue *far, int16_t *pcm, size_t samples, int aec, int ns,
                              int agc, int aec_delay_ms);

#endif
