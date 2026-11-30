/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

/*
 * Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

/* This is a JNI example where we use native methods to play sounds
 * using OpenSL ES. See the corresponding Java source file located at:
 *
 *   src/com/example/nativeaudio/NativeAudio/NativeAudio.java
 */

#include <stdlib.h>
#include <stdint.h>
#include <assert.h>
#include <jni.h>
#include <string.h>
#include <pthread.h>
#include <math.h>
#include <sys/types.h>
#include <stdbool.h>

// ------------------
// com.zoffcc.applications.trifa W/libOpenSLES: Leaving BufferQueue::Enqueue (SL_RESULT_BUFFER_INSUFFICIENT)
// ------------------

// for __android_log_print(ANDROID_LOG_INFO, "YourApp", "formatted message");
#include <android/log.h>

// for native audio
#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>

// for native asset manager
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wunused-macros"
#pragma clang diagnostic ignored "-Wdeclaration-after-statement"
/*
 *
 *
 * #########################################
 *
 *
 */
static const char *LOGTAG = "trifa.nativeaudio";
// #define DEBUG_NATIVE_AUDIO_DEEP 1 // define to activate full debug logging
// #define WEBRTC_DEBUGGING 1
/*
 *
 *
 * #########################################
 *
 *
 */

bool filteraudio_used = false;

// KHANDAQ (calls, 30.11): the echo canceller, the noise suppressors and the gain control of a call run in
// call_audio_dsp.c, which owns their state and the resamplers. Only the recorder's thread processes with it;
// the player side only appends what it played to call_far_queue. call_dsp_lock guards the pointer against
// the engine being set up again or shut down while the recorder is in the middle of a buffer.
#include "call_audio_dsp.h"

static CallDsp *call_dsp = NULL;
static pthread_mutex_t call_dsp_lock = PTHREAD_MUTEX_INITIALIZER;
static CallFarQueue call_far_queue = {PTHREAD_MUTEX_INITIALIZER};

// KHANDAQ (calls, 30.11): the speaker pulls. What arrives is pushed into call_playout (PushPCM16 from the call,
// PlayPCM16 from the group paths); the player's own callback takes 10 ms from it each time a buffer has played,
// so PLAYER_CHUNKS buffers (40 ms) are always queued. Each push used to be enqueued straight into OpenSL: a
// late frame left the queue empty, an early one was refused by a full queue, and the delay was whatever the
// timing of the Java thread made it. player_lock guards call_playout, the chunks and player_pulling against
// the player being set up again, stopped or shut down; it is taken before call_playout's own lock.
#include "call_audio_playout.h"

#define PLAYER_CHUNKS 4
static CallPlayout *call_playout = NULL;
static pthread_mutex_t player_lock = PTHREAD_MUTEX_INITIALIZER;
static int16_t *player_chunk[PLAYER_CHUNKS];
static size_t player_chunk_frames = 0;
static unsigned player_channels = 1;
static int player_chunk_next = 0;
static int player_pulling = 0;
static uint64_t player_chunks_played = 0;
// the earpiece's gain, with a limiter instead of a clip at full scale; under player_lock
static CallLimiter speaker_limiter = {1.0f, 0.0f};

int aec_active = 0;
int gainprocessing_active = 0;
int rnnoise_active = 0;
int audio_aec_delay = 80;

/*---------------------------------------------------------------------------*/
/* Android AudioPlayer and AudioRecorder configuration                       */
/*---------------------------------------------------------------------------*/

/** Audio Performance mode.
 * Performance mode tells the framework how to configure the audio path
 * for a player or recorder according to application performance and
 * functional requirements.
 * It affects the output or input latency based on acceptable tradeoffs on
 * battery drain and use of pre or post processing effects.
 * Performance mode should be set before realizing the object and should be
 * read after realizing the object to check if the requested mode could be
 * granted or not.
 */
/** Audio Performance mode key */
#ifdef SL_ANDROID_KEY_PERFORMANCE_MODE
#undef SL_ANDROID_KEY_PERFORMANCE_MODE
#endif
#define SL_ANDROID_KEY_PERFORMANCE_MODE ((const SLchar*) "androidPerformanceMode")

/** Audio performance values */
/*      No specific performance requirement. Allows HW and SW pre/post processing. */
#ifdef SL_ANDROID_PERFORMANCE_NONE
#undef SL_ANDROID_PERFORMANCE_NONE
#endif
#define SL_ANDROID_PERFORMANCE_NONE ((SLuint32) 0x00000000)
/*      Priority given to latency. No HW or software pre/post processing.
 *      This is the default if no performance mode is specified. */
#ifdef SL_ANDROID_PERFORMANCE_LATENCY
#undef SL_ANDROID_PERFORMANCE_LATENCY
#endif
#define SL_ANDROID_PERFORMANCE_LATENCY ((SLuint32) 0x00000001)
/*      Priority given to latency while still allowing HW pre and post processing. */
#ifdef SL_ANDROID_PERFORMANCE_LATENCY_EFFECTS
#undef SL_ANDROID_PERFORMANCE_LATENCY_EFFECTS
#endif
#define SL_ANDROID_PERFORMANCE_LATENCY_EFFECTS ((SLuint32) 0x00000002)
/*      Priority given to power saving if latency is not a concern.
 *      Allows HW and SW pre/post processing. */
#ifdef SL_ANDROID_PERFORMANCE_POWER_SAVING
#undef SL_ANDROID_PERFORMANCE_POWER_SAVING
#endif
#define SL_ANDROID_PERFORMANCE_POWER_SAVING ((SLuint32) 0x00000003)

// -----------------------------
JavaVM *cachedJVM = NULL;
__attribute__((unused)) static const int audio_play_buffers_in_queue_max = 4; // BAD: !!! always keep in sync with NavitAudio.java `public static final int n_audio_in_buffer_max_count = 3;` !!!
uint8_t *audio_play_buffer[4]; // always set to array depth of `audio_play_buffers_in_queue_max` !!!
long audio_play_buffer_size[4]; // always set to array depth of `audio_play_buffers_in_queue_max` !!!
int audio_play_buffers_in_queue = 0;
int audio_play_buffers_curbuf_index = 0;
#define _STOPPED 0
#define _PLAYING 1
#define _SHUTDOWN 2
int playing_state = _STOPPED;
int player_state_current = _STOPPED;
#define PLAY_BUFFERS_BETWEEN_PLAY_AND_PROCESS1 2
pthread_mutex_t play_buffer_queued_count_mutex;
int play_buffer_queued_count_mutex_valid = 0;
uint64_t t1_prev = 0;
uint64_t t2_prev = 0;

int num_rec_bufs = 3; // BAD: !!! always keep in sync with NavitAudio.java `public static final int n_rec_audio_in_buffer_max_count = 3;` !!!
uint8_t *audio_rec_buffer[20]; // always set to array depth of at least `num_rec_bufs` !!!
long audio_rec_buffer_size[20]; // always set to array depth of at least `num_rec_bufs` !!!
int rec_buf_pointer_start = 0;
int rec_buf_pointer_next = 0;
#define _RECORDING 3
int rec_state = _STOPPED;
#define RECORD_BUFFERS_BETWEEN_REC_AND_PROCESS 2
float wanted_mic_gain = 1.0f;
float wanted_mic_gain_lower = 1.0f;
bool wanted_mic_gain_lower_volume = false;
bool use_with_louderspeaker = true;

jclass NativeAudio_class = NULL;
jmethodID rec_buffer_ready_method = NULL;
// -----------------------------

static float audio_in_vu_value = 0.0f;
static float audio_out_vu_value = 0.0f;

static int native_audio_play_volume_percent_c = 100;
static int call_playback_gain_c = 2;
static float native_audio_volumeMultiplier = -20.0f;

// engine interfaces
static SLObjectItf engineObject = NULL;
static SLEngineItf engineEngine = NULL;

// output mix interfaces
static SLObjectItf outputMixObject = NULL;

// buffer queue player interfaces
static SLObjectItf bqPlayerObject = NULL;
static SLPlayItf bqPlayerPlay = NULL;
static SLAndroidSimpleBufferQueueItf bqPlayerBufferQueue = NULL;
static SLEffectSendItf bqPlayerEffectSend = NULL;
static SLMuteSoloItf bqPlayerMuteSolo = NULL;
static SLVolumeItf bqPlayerVolume = NULL;
static SLmilliHertz bqPlayerSampleRate = 0;

// recorder interfaces
static SLObjectItf recorderObject = NULL;
static SLRecordItf recorderRecord = NULL;
static SLAndroidSimpleBufferQueueItf recorderBufferQueue = NULL;


// ----- function defs ------

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1JNI_1audio_1buffer(JNIEnv *env,
                                                                             jclass clazz,
                                                                             jobject buffer,
                                                                             jlong buffer_size_in_bytes,
                                                                             jint num);

jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_PlayPCM16(JNIEnv *env, jclass clazz,
                                                                    jint bufnum);

jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_isPlaying(JNIEnv *env, jclass clazz);

jboolean Java_com_zoffcc_applications_nativeaudio_NativeAudio_StopPCM16(JNIEnv *env, jclass clazz);

jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_isRecording(JNIEnv *env, jclass clazz);

jboolean Java_com_zoffcc_applications_nativeaudio_NativeAudio_StopREC(JNIEnv *env, jclass clazz);

float audio_vu(const int16_t *pcm_data, uint32_t sample_count);

void set_aec_active(int active);

// ----- function defs ------




JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *jvm, void *reserved)
{
    JNIEnv *env_this;
    cachedJVM = jvm;

    if ((*jvm)->GetEnv(jvm, (void **) &env_this, JNI_VERSION_1_6))
    {
        // dbg(0,"Could not get JVM");
        return JNI_ERR;
    }

    // dbg(0,"++ Found JVM ++");
    return JNI_VERSION_1_6;
}


JNIEnv *jni_getenv(void)
{
    JNIEnv *env_this;
    (*cachedJVM)->GetEnv(cachedJVM, (void **) &env_this, JNI_VERSION_1_6);
    return env_this;
}


int android_find_class_global(char *name, jclass *ret)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    *ret = (*jnienv2)->FindClass(jnienv2, name);

    if (!*ret)
    {
        return 0;
    }

    *ret = (*jnienv2)->NewGlobalRef(jnienv2, *ret);
    return 1;
}

// --------------------------


// gives a counter value that increases every millisecond
__attribute__((unused)) static uint64_t current_time_monotonic_default(void); // used by DEBUG_NATIVE_AUDIO_DEEP

static uint64_t current_time_monotonic_default()
{
    uint64_t time = 0;
    struct timespec clock_mono;
    clock_gettime(CLOCK_MONOTONIC, &clock_mono);
    time = 1000ULL * clock_mono.tv_sec + (clock_mono.tv_nsec / 1000000ULL);
    return time;
}
// --------------------------

// this callback handler is called every time a buffer finishes recording
void bqRecorderCallback(SLAndroidSimpleBufferQueueItf bq, void *context)
{
#ifdef DEBUG_NATIVE_AUDIO_DEEP
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "bqRecorderCallback:A003:STATE = %d",
                        (int) rec_state);
#endif
    if (rec_state != _RECORDING)
    {
#ifdef DEBUG_NATIVE_AUDIO_DEEP
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "bqRecorderCallback:A003:RETURN");
#endif
        return;
    }

    int nextSize = 0;
    int8_t *nextBuffer = NULL;

    nextBuffer = (int8_t *) audio_rec_buffer[rec_buf_pointer_next];
    nextSize = audio_rec_buffer_size[rec_buf_pointer_next];

    if ((nextSize > 0) && (nextBuffer))
    {
        if (bq == NULL)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "bqRecorderCallback:A003:ERR:bq == NULL");
            return;
        }

#ifdef DEBUG_NATIVE_AUDIO_DEEP
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "bqRecorderCallback:A005:Enqueue -> %d, nextSize=%d",
                            rec_buf_pointer_next, (int) nextSize);
#endif

        SLAndroidSimpleBufferQueueState state;
        (*bq)->GetState(bq, &state);

        if (state.count < 1)
        {
            (*bq)->Enqueue(bq, nextBuffer,
                                    (SLuint32) nextSize);
            __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                                "bqRecorderCallback:Enqueue:more_buffers");

            (*bq)->GetState(bq, &state);

            __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                                "bqRecorderCallback:EB:real_buffer_count=%d", state.count);

            rec_buf_pointer_next++;
            if (rec_buf_pointer_next >= num_rec_bufs)
            {
                rec_buf_pointer_next = 0;
            }

            rec_buf_pointer_start++;
            if (rec_buf_pointer_start >= num_rec_bufs)
            {
                rec_buf_pointer_start = 0;
            }

            nextBuffer = (int8_t *) audio_rec_buffer[rec_buf_pointer_next];
            nextSize = audio_rec_buffer_size[rec_buf_pointer_next];

        }

        // enque the next buffer
        SLresult result = (*bq)->Enqueue(bq, nextBuffer, (SLuint32) nextSize);
        if (result != SL_RESULT_SUCCESS)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                                "bqRecorderCallback:A006:Enqueue:ERR:result=%d", (int) result);
        }
        (void) result;

        rec_buf_pointer_next++;
        if (rec_buf_pointer_next >= num_rec_bufs)
        {
            rec_buf_pointer_next = 0;
        }

        // __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:A003:ENQU-CB:max_num_bufs=%d,bs=%d,bn=%d",
        //                    (int)num_rec_bufs, (int)rec_buf_pointer_start, (int)rec_buf_pointer_next);

        // signal Java code that a new record data is available in buffer #cur_rec_buf
        if ((NativeAudio_class) && (rec_buffer_ready_method) && (rec_state == _RECORDING))
        {

            // uint64_t recording_overall_t1 = current_time_monotonic_default();

            int16_t *this_buffer_pcm16 = (int16_t *) audio_rec_buffer[rec_buf_pointer_start];
            int this_buffer_size_pcm16 = audio_rec_buffer_size[rec_buf_pointer_start] / 2;

            pthread_mutex_lock(&call_dsp_lock);
            if ((filteraudio_used) && (call_dsp != NULL))
            {
                call_dsp_process_capture(call_dsp, &call_far_queue, this_buffer_pcm16,
                                         (size_t) this_buffer_size_pcm16, aec_active == 1, rnnoise_active == 1,
                                         gainprocessing_active == 1, audio_aec_delay);
            }
            pthread_mutex_unlock(&call_dsp_lock);

            audio_in_vu_value = audio_vu(this_buffer_pcm16,
                                         (uint32_t) (this_buffer_size_pcm16 / 2));


            // TODO: rewerite this, so that it does not need to call "AttachCurrentThread" and "DetachCurrentThread"
            //       every time!
            if (rec_state == _RECORDING)
            {
                JNIEnv *jnienv2;
                jnienv2 = jni_getenv();
                if (jnienv2 == NULL)
                {
                    JavaVMAttachArgs args;
                    args.version = JNI_VERSION_1_6; // choose your JNI version
                    args.name = NULL; // you might want to give the java thread a name
                    args.group = NULL; // you might want to assign the java thread to a ThreadGroup
                    if (cachedJVM)
                    {
                        (*cachedJVM)->AttachCurrentThread(cachedJVM, (JNIEnv **) &jnienv2, &args);
                    }
                }

                if (jnienv2 != NULL)
                {
                    (*jnienv2)->CallStaticVoidMethod(jnienv2, NativeAudio_class,
                                                     rec_buffer_ready_method,
                                                     rec_buf_pointer_start);
                }

                if (cachedJVM)
                {
                    (*cachedJVM)->DetachCurrentThread(cachedJVM);
                }
            }

            // uint64_t recording_overall_t2 = current_time_monotonic_default();
            // __android_log_print(ANDROID_LOG_INFO, LOGTAG, "bqRecorderCallback:delta_overall=%d",
            //         (int)(recording_overall_t2-recording_overall_t1));

        }

        rec_buf_pointer_start++;
        if (rec_buf_pointer_start >= num_rec_bufs)
        {
            rec_buf_pointer_start = 0;
        }

        // __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:A003:ENQU-CB_PR:max_num_bufs=%d,bs=%d,bn=%d",
        //                    (int)num_rec_bufs, (int)rec_buf_pointer_start, (int)rec_buf_pointer_next);
    }
}

// this callback handler is called every time a buffer finishes playing
// Volume, the earpiece's gain and the echo canceller's reference, for one chunk about to be queued.
static void prepare_for_speaker(int16_t *pcm, size_t samples)
{
    float damping_factor = 1;
    // ------------ change PCM volume here ------------
    if((native_audio_play_volume_percent_c < 100) && (native_audio_play_volume_percent_c > 0))
    {
        damping_factor = damping_factor / native_audio_volumeMultiplier;
        if(native_audio_play_volume_percent_c < 30)
        {
            damping_factor = damping_factor * 4;
        }
        else if(native_audio_play_volume_percent_c < 20)
        {
            damping_factor = damping_factor * 7;
        }

        int16_t *pcm_buf_play_vol = pcm;
        int32_t tmp;
        for(size_t j=0;j<samples;j++)
        {
            tmp = (int16_t)((int32_t)(*pcm_buf_play_vol) / (int32_t)damping_factor);
            if (tmp < INT16_MIN)
            {
                tmp = INT16_MIN;
            }
            else if (tmp > INT16_MAX)
            {
                tmp = INT16_MAX;
            }
            *pcm_buf_play_vol = tmp;
            pcm_buf_play_vol++;
        }
    }
    // ------------ change PCM volume here ------------

    // The earpiece's x2 (call_playback_gain_c), and a change of it, glide in; a limiter keeps the peaks at
    // -1 dBFS. The hard clip at full scale it replaces flattened a fifth of a normally loud voice's frames.
    call_limiter_apply(&speaker_limiter, pcm, samples / player_channels, player_channels,
                       (float) call_playback_gain_c);

    audio_out_vu_value = audio_vu(pcm, (uint32_t) samples);

    // The canceller's reference is exactly what is queued for the speaker, of any size; the recorder's thread
    // takes it from the queue 10 ms at a time. It used to be fed only for a played buffer of exactly 40 ms.
    // With the canceller off it still tells the gain control that the far end is playing.
    if ((filteraudio_used) && (player_channels == 1))
    {
        call_far_queue_push(&call_far_queue, pcm, samples);
    }
}

static void fill_chunk_locked(int16_t *chunk)
{
    call_playout_pull(call_playout, chunk, player_chunk_frames);
    prepare_for_speaker(chunk, player_chunk_frames * player_channels);
}

static void log_playout_stats_locked(void)
{
    CallPlayoutStats stats;
    call_playout_get_stats(call_playout, &stats);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "playout:pulled=%llu silent=%llu underruns=%llu dropped=%llu trimmed=%llu flushed=%llu "
                        "fill=%u target=%u",
                        (unsigned long long) stats.pulled_frames, (unsigned long long) stats.silent_frames,
                        (unsigned long long) stats.underruns, (unsigned long long) stats.dropped_frames,
                        (unsigned long long) stats.trimmed_frames, (unsigned long long) stats.flushed_frames,
                        (unsigned) stats.fill_frames, (unsigned) stats.target_frames);
}

// this callback handler is called every time a buffer finishes playing: the chunk that has just played is
// filled again and queued behind the others
void bqPlayerCallback(SLAndroidSimpleBufferQueueItf bq, void *context)
{
#ifdef DEBUG_NATIVE_AUDIO_DEEP
    uint64_t t2 = current_time_monotonic_default();
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "bqPlayerCallback:delta=%d", (int)(t2-t2_prev));
    t2_prev = t2;
#endif

    if (bq == NULL)
    {
        return;
    }
    pthread_mutex_lock(&player_lock);
    if ((player_pulling) && (call_playout != NULL) && (player_chunk_frames > 0))
    {
        SLAndroidSimpleBufferQueueState state;
        // a full queue means the player was primed again meanwhile: every chunk is queued already
        if (((*bq)->GetState(bq, &state) == SL_RESULT_SUCCESS) && (state.count < PLAYER_CHUNKS))
        {
            int16_t *chunk = player_chunk[player_chunk_next];
            fill_chunk_locked(chunk);
            if ((*bq)->Enqueue(bq, chunk, (SLuint32) (player_chunk_frames * player_channels * 2)) ==
                SL_RESULT_SUCCESS)
            {
                player_chunk_next = (player_chunk_next + 1) % PLAYER_CHUNKS;
            }
            player_chunks_played++;
            if ((player_chunks_played % 1000) == 0)
            {
                log_playout_stats_locked();
            }
        }
    }
    pthread_mutex_unlock(&player_lock);
}

// Frees the playout and the chunks. Under player_lock, with nothing queued.
static void player_release_locked(void)
{
    player_pulling = 0;
    call_playout_destroy(call_playout);
    call_playout = NULL;
    for (int i = 0; i < PLAYER_CHUNKS; i++)
    {
        free(player_chunk[i]);
        player_chunk[i] = NULL;
    }
    player_chunk_frames = 0;
}

// Starts the player when it is not running, and primes it again when its chain of callbacks has broken off
// (nothing queued any more): with nothing queued OpenSL calls back no more.
static void player_keep_running(void)
{
    SLPlayItf start = NULL;
    pthread_mutex_lock(&player_lock);
    if ((call_playout != NULL) && (player_chunk_frames > 0) && (bqPlayerBufferQueue != NULL) && (bqPlayerPlay != NULL))
    {
        int prime = !player_pulling;
        if (!prime)
        {
            SLAndroidSimpleBufferQueueState state;
            if (((*bqPlayerBufferQueue)->GetState(bqPlayerBufferQueue, &state) == SL_RESULT_SUCCESS) &&
                (state.count == 0))
            {
                __android_log_print(ANDROID_LOG_INFO, LOGTAG, "player:queue ran empty:priming again");
                prime = 1;
            }
        }
        if (prime)
        {
            (*bqPlayerBufferQueue)->Clear(bqPlayerBufferQueue);
            for (int i = 0; i < PLAYER_CHUNKS; i++)
            {
                fill_chunk_locked(player_chunk[i]);
                (*bqPlayerBufferQueue)->Enqueue(bqPlayerBufferQueue, player_chunk[i],
                                                (SLuint32) (player_chunk_frames * player_channels * 2));
            }
            player_chunk_next = 0;
            player_pulling = 1;
            start = bqPlayerPlay;
        }
    }
    pthread_mutex_unlock(&player_lock);

    if (start != NULL)
    {
        SLuint32 pState = SL_PLAYSTATE_STOPPED;
        (*start)->GetPlayState(start, &pState);
        if (pState != SL_PLAYSTATE_PLAYING)
        {
            (*start)->SetPlayState(start, SL_PLAYSTATE_PLAYING);
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "player:SetPlayState:SL_PLAYSTATE_PLAYING");
        }
        player_state_current = _PLAYING;
    }
}

// What arrived from the other side, interleaved 16-bit, `bytes` long.
static jint player_push(const int16_t *pcm, size_t bytes)
{
    if (playing_state == _SHUTDOWN)
    {
        audio_out_vu_value = 0.0f;
        return -1;
    }
    if ((bqPlayerPlay == NULL) || (bqPlayerBufferQueue == NULL))
    {
        audio_out_vu_value = 0.0f;
        return -2;
    }
    pthread_mutex_lock(&player_lock);
    if (call_playout != NULL)
    {
        call_playout_push(call_playout, pcm, bytes / 2 / player_channels);
    }
    pthread_mutex_unlock(&player_lock);
    playing_state = _PLAYING;
    player_keep_running();
    return 0;
}

// create the engine and output mix objects
void Java_com_zoffcc_applications_nativeaudio_NativeAudio_createEngine(JNIEnv *env, jclass clazz,
                                                                       jint num_bufs)
{
    audio_in_vu_value = 0.0f;
    audio_out_vu_value = 0.0f;

    SLresult result;

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createEngine");

    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createEngine:pthread_mutex_init");
    pthread_mutex_init(&play_buffer_queued_count_mutex, NULL);
    play_buffer_queued_count_mutex_valid = 1;

    // find java methods ------------
    NativeAudio_class = NULL;
    android_find_class_global("com/zoffcc/applications/nativeaudio/NativeAudio",
                              &NativeAudio_class);
    rec_buffer_ready_method = (*env)->GetStaticMethodID(env, NativeAudio_class, "rec_buffer_ready",
                                                        "(I)V");

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createEngine:class=%p", NativeAudio_class);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createEngine:method=%p",
                        (void *) rec_buffer_ready_method);
    // find java methods ------------


    // create engine
    result = slCreateEngine(&engineObject, 0, NULL, 0, NULL, NULL);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

    // realize the engine
    result = (*engineObject)->Realize(engineObject, SL_BOOLEAN_FALSE);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

    // get the engine interface, which is needed in order to create other objects
    result = (*engineObject)->GetInterface(engineObject, SL_IID_ENGINE, &engineEngine);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

    // create output mix
    result = (*engineEngine)->CreateOutputMix(engineEngine, &outputMixObject, 0, 0, 0);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

    // realize the output mix
    result = (*outputMixObject)->Realize(outputMixObject, SL_BOOLEAN_FALSE);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

}


// create buffer queue audio player
void Java_com_zoffcc_applications_nativeaudio_NativeAudio_createBufferQueueAudioPlayer(JNIEnv *env,
                                                                                       jclass clazz,
                                                                                       jint sampleRate,
                                                                                       jint channels,
                                                                                       jint num_bufs,
                                                                                       jint eac_delay_ms)
{
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:start:engineEngine");

    SLresult result;
    if (sampleRate >= 0)
    {
        bqPlayerSampleRate = sampleRate * 1000;
    }

    pthread_mutex_lock(&play_buffer_queued_count_mutex);
    audio_play_buffers_in_queue = 0;
    pthread_mutex_unlock(&play_buffer_queued_count_mutex);

    SLuint32 _speakers = SL_SPEAKER_FRONT_CENTER;

    if (channels == 2)
    {
        _speakers = SL_SPEAKER_FRONT_LEFT | SL_SPEAKER_FRONT_RIGHT;
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createBufferQueueAudioPlayer:channels=%d",
                            (int) channels);
    }

    // configure audio source
    const int queue_buffers_max = 4;
    SLDataLocator_AndroidSimpleBufferQueue loc_bufq = {SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE,
                                                       (SLuint32) queue_buffers_max};
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:start:buffers for queue=%d",
                        queue_buffers_max);

    SLDataFormat_PCM format_pcm = {SL_DATAFORMAT_PCM, (SLuint32) channels, SL_SAMPLINGRATE_44_1,
                                   SL_PCMSAMPLEFORMAT_FIXED_16, SL_PCMSAMPLEFORMAT_FIXED_16,
                                   _speakers, SL_BYTEORDER_LITTLEENDIAN};

    /*
     * Enable Fast Audio when possible:  once we set the same rate to be the native, fast audio path
     * will be triggered
     */
    if (bqPlayerSampleRate)
    {
        format_pcm.samplesPerSec = bqPlayerSampleRate;       //sample rate in milli seconds
    }


    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:start:samplerate=%d",
                        (int) format_pcm.samplesPerSec);

    SLDataSource audioSrc = {&loc_bufq, &format_pcm};

    // configure audio sink
    SLDataLocator_OutputMix loc_outmix = {SL_DATALOCATOR_OUTPUTMIX, outputMixObject};
    SLDataSink audioSnk = {&loc_outmix, NULL};


    /*
     * create audio player:
     *     fast audio does not support SL_IID_EFFECTSEND
     */
#define  num_params  3
    const SLInterfaceID ids[num_params] = {SL_IID_BUFFERQUEUE,
                                           SL_IID_VOLUME,
                                           SL_IID_ANDROIDCONFIGURATION,
            /*SL_IID_EFFECTSEND,*/
            /*SL_IID_MUTESOLO,*/};
    const SLboolean req[num_params] = {SL_BOOLEAN_TRUE,
                                       SL_BOOLEAN_TRUE,
                                       SL_BOOLEAN_TRUE,
            /*SL_BOOLEAN_TRUE,*/
            /*SL_BOOLEAN_TRUE,*/};

    result = (*engineEngine)->CreateAudioPlayer(engineEngine, &bqPlayerObject, &audioSrc, &audioSnk,
                                                num_params, ids, req);
    assert(SL_RESULT_SUCCESS == result);
    (void) result;

    // ----------------------------------------------------------
    SLAndroidConfigurationItf playerConfig;
    result = (*bqPlayerObject)->GetInterface(bqPlayerObject, SL_IID_ANDROIDCONFIGURATION,
                                             &playerConfig);

    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_001=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);

    if (SL_RESULT_SUCCESS == result)
    {
        // SLint32 streamType = SL_ANDROID_STREAM_MEDIA;
        SLint32 streamType = SL_ANDROID_STREAM_VOICE;
        result = (*playerConfig)->SetConfiguration(playerConfig, SL_ANDROID_KEY_STREAM_TYPE,
                                                   &streamType,
                                                   sizeof(SLint32));
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createBufferQueueAudioPlayer:res_002=%d",
                            (int) result);


        SLuint32 presetValue2 = SL_ANDROID_PERFORMANCE_LATENCY;
        (*playerConfig)->SetConfiguration(playerConfig,
                                          SL_ANDROID_KEY_PERFORMANCE_MODE,
                                          &presetValue2,
                                          sizeof(SLuint32));

        // -- read what values where actually set --
        SLuint32 presetRetrieved = SL_ANDROID_RECORDING_PRESET_NONE;
        SLuint32 presetSize = 2 * sizeof(SLuint32); // intentionally too big
        (*playerConfig)->GetConfiguration(playerConfig,
                                          SL_ANDROID_KEY_PERFORMANCE_MODE,
                                          &presetSize, (void *) &presetRetrieved);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createBufferQueueAudioPlayer:performance_mode=%u",
                            presetRetrieved);

        // -- read what values where actually set --

    }
    // ----------------------------------------------------------

    // realize the player
    result = (*bqPlayerObject)->Realize(bqPlayerObject, SL_BOOLEAN_FALSE);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_Realize=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;

    // get the play interface
    result = (*bqPlayerObject)->GetInterface(bqPlayerObject, SL_IID_PLAY, &bqPlayerPlay);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_003=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;


    // get the buffer queue interface
    result = (*bqPlayerObject)->GetInterface(bqPlayerObject, SL_IID_BUFFERQUEUE,
                                             &bqPlayerBufferQueue);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_005=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;

    // register callback on the buffer queue
    result = (*bqPlayerBufferQueue)->RegisterCallback(bqPlayerBufferQueue, bqPlayerCallback, NULL);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_005a=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;

    // get the volume interface
    result = (*bqPlayerObject)->GetInterface(bqPlayerObject, SL_IID_VOLUME, &bqPlayerVolume);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_006=%d SL_RESULT_SUCCESS=%d",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;

    SLmillibel curVolume;
    (*bqPlayerVolume)->GetVolumeLevel(bqPlayerVolume, &curVolume);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:GetVolumeLevel=%d",
                        (int) curVolume);

    SLmillibel maxVolume;
    (*bqPlayerVolume)->GetMaxVolumeLevel(bqPlayerVolume, &maxVolume);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:GetMaxVolumeLevel=%d",
                        (int) maxVolume);

    // set max volume
    (*bqPlayerVolume)->SetVolumeLevel(bqPlayerVolume, maxVolume);

    // set the player's state
    result = (*bqPlayerPlay)->SetPlayState(bqPlayerPlay, SL_PLAYSTATE_STOPPED);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createBufferQueueAudioPlayer:res_007=%d SL_RESULT_SUCCESS=%d PAUSED",
                        (int) result, (int) SL_RESULT_SUCCESS);
    (void) result;

    // KHANDAQ (calls, 30.11): nothing is queued here any more; the player is primed from call_playout when the
    // first audio arrives (player_keep_running). 10 ms chunks of the player's own rate and channels.
    pthread_mutex_lock(&player_lock);
    player_release_locked();
    if ((sampleRate >= 8000) && ((channels == 1) || (channels == 2)))
    {
        call_playout = call_playout_create((unsigned) sampleRate, (unsigned) channels);
        player_channels = (unsigned) channels;
        call_limiter_init(&speaker_limiter, (float) call_playback_gain_c);
        player_chunk_frames = (size_t) sampleRate / 100;
        int chunks_ok = (call_playout != NULL);
        for (int i = 0; i < PLAYER_CHUNKS; i++)
        {
            player_chunk[i] = (int16_t *) calloc(player_chunk_frames * player_channels, sizeof(int16_t));
            chunks_ok = chunks_ok && (player_chunk[i] != NULL);
        }
        if (!chunks_ok)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "ERROR:createBufferQueueAudioPlayer:playout");
            player_release_locked();
        }
    }
    pthread_mutex_unlock(&player_lock);

    // KHANDAQ (calls, 30.11): the call's processing works on mono 48 kHz only. A previous instance is
    // replaced under the lock, so the recorder never runs on one being freed.
    pthread_mutex_lock(&call_dsp_lock);
    filteraudio_used = false;
    call_dsp_destroy(call_dsp);
    call_dsp = NULL;
    call_far_queue_clear(&call_far_queue);
    if ((channels == 1) && (sampleRate == 48000))
    {
        call_dsp = call_dsp_create();
        if (call_dsp == NULL)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "ERROR:call_dsp_create");
        }
        filteraudio_used = (call_dsp != NULL);
    }
    pthread_mutex_unlock(&call_dsp_lock);

    player_state_current = _STOPPED;
    playing_state = _STOPPED;
}


// create audio recorder: recorder is not in fast path
void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_createAudioRecorder(JNIEnv *env, jclass clazz,
                                                                         jint sampleRate,
                                                                         jint num_bufs)
{
    SLresult result;

    SLuint32 channels = 1; // always record mono
    num_rec_bufs = num_bufs;

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:start");

    // configure audio source
    SLDataLocator_IODevice loc_dev = {SL_DATALOCATOR_IODEVICE, SL_IODEVICE_AUDIOINPUT,
                                      SL_DEFAULTDEVICEID_AUDIOINPUT, NULL};

    SLDataSource audioSrc = {&loc_dev, NULL};

    SLuint32 rec_samplerate = SL_SAMPLINGRATE_16;
    if ((int) sampleRate == 48000)
    {
        rec_samplerate = SL_SAMPLINGRATE_48;
    }
    else if ((int) sampleRate == 8000)
    {
        rec_samplerate = SL_SAMPLINGRATE_8;
    }
    else if ((int) sampleRate == 32000)
    {
        rec_samplerate = SL_SAMPLINGRATE_32;
    }
    else if ((int) sampleRate == 16000)
    {
        rec_samplerate = SL_SAMPLINGRATE_16;
    }

    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "createAudioRecorder:start:samplerate=%d", (int) rec_samplerate);


    // configure audio sink
    SLDataLocator_AndroidSimpleBufferQueue loc_bq = {SL_DATALOCATOR_ANDROIDSIMPLEBUFFERQUEUE,
                                                     (SLuint32) num_rec_bufs};

    SLDataFormat_PCM format_pcm = {SL_DATAFORMAT_PCM, (SLuint32) channels,
                                   (SLuint32) rec_samplerate,
                                   SL_PCMSAMPLEFORMAT_FIXED_16, SL_PCMSAMPLEFORMAT_FIXED_16,
                                   SL_SPEAKER_FRONT_CENTER, SL_BYTEORDER_LITTLEENDIAN};

    SLDataSink audioSnk = {&loc_bq, &format_pcm};

    // create audio recorder
    // (requires the RECORD_AUDIO permission)
    const SLInterfaceID id[2] = {
            SL_IID_ANDROIDSIMPLEBUFFERQUEUE,
            SL_IID_ANDROIDCONFIGURATION
    };
    const SLboolean req[2] = {
            SL_BOOLEAN_TRUE,
            SL_BOOLEAN_TRUE
    };
    result = (*engineEngine)->CreateAudioRecorder(engineEngine, &recorderObject, &audioSrc,
                                                  &audioSnk, (2), id, req);

    if (SL_RESULT_SUCCESS != result)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:ERR:01");
        return;
    }

    // Configure the voice recognition preset which has no
    // signal processing for lower latency.
    SLAndroidConfigurationItf inputConfig;
    result = (*recorderObject)->GetInterface(recorderObject,
                                             SL_IID_ANDROIDCONFIGURATION,
                                             &inputConfig);

    if (SL_RESULT_SUCCESS == result)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_IID_ANDROIDCONFIGURATION...");

        // KHANDAQ (calls, 27.11): a call records for voice communication on every route, with a performance mode
        // that lets the platform process it, so the device's echo canceller and noise suppressor run on the call.
        // The earpiece recorded with the voice recognition preset, and every route with
        // SL_ANDROID_PERFORMANCE_LATENCY, which takes all pre-processing off ("No HW or software pre/post
        // processing", OpenSLES_AndroidConfiguration.h): no echo canceller ever ran, and both sides of a call heard
        // themselves come back. use_with_louderspeaker (set_rec_preset) no longer changes the preset.
        SLuint32 presetValue = SL_ANDROID_RECORDING_PRESET_VOICE_COMMUNICATION;
        (*inputConfig)->SetConfiguration(inputConfig,
                                         SL_ANDROID_KEY_RECORDING_PRESET,
                                         &presetValue,
                                         sizeof(SLuint32));

        SLuint32 presetValue2 = SL_ANDROID_PERFORMANCE_NONE;
        (*inputConfig)->SetConfiguration(inputConfig,
                                         SL_ANDROID_KEY_PERFORMANCE_MODE,
                                         &presetValue2,
                                         sizeof(SLuint32));

        // -- read what values where actually set --
        SLuint32 presetRetrieved = SL_ANDROID_RECORDING_PRESET_NONE;
        SLuint32 presetSize = 2 * sizeof(SLuint32); // intentionally too big
        (*inputConfig)->GetConfiguration(inputConfig,
                                         SL_ANDROID_KEY_RECORDING_PRESET,
                                         &presetSize, (void *) &presetRetrieved);

        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_RECORDING_PRESET_VOICE_RECOGNITION=3");
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_RECORDING_PRESET_VOICE_COMMUNICATION=4");
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_RECORDING_PRESET_UNPROCESSED=5");

        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:record_preset=%u",
                            presetRetrieved);

        presetRetrieved = SL_ANDROID_PERFORMANCE_NONE;
        presetSize = 2 * sizeof(SLuint32); // intentionally too big
        (*inputConfig)->GetConfiguration(inputConfig,
                                         SL_ANDROID_KEY_PERFORMANCE_MODE,
                                         &presetSize, (void *) &presetRetrieved);

        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_PERFORMANCE_NONE=0");
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_PERFORMANCE_LATENCY=1");
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "createAudioRecorder:SL_ANDROID_PERFORMANCE_LATENCY_EFFECTS=2");

        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:performance_mode=%u",
                            presetRetrieved);

        // -- read what values where actually set --

    }

    // realize the audio recorder
    result = (*recorderObject)->Realize(recorderObject, SL_BOOLEAN_FALSE);
    if (SL_RESULT_SUCCESS != result)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:ERR:02");
        return;
    }

    // get the record interface
    result = (*recorderObject)->GetInterface(recorderObject, SL_IID_RECORD, &recorderRecord);
    assert(SL_RESULT_SUCCESS == result);

#if 0
    /* Enable AEC if requested */
    SLAndroidAcousticEchoCancellationItf aecItf;
    result = (*recorderObject)->GetInterface(
        recorderObject, SL_IID_ANDROIDACOUSTICECHOCANCELLATION, (void *) &aecItf);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:AEC is %savailable",
                        SL_RESULT_SUCCESS == result ? "" : "not ");
    if (SL_RESULT_SUCCESS == result)
    {
        result = (*aecItf)->SetEnabled(aecItf, true);
        SLboolean enabled;
        result = (*aecItf)->IsEnabled(aecItf, &enabled);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:AEC is %s",
                            enabled ? "enabled" : "not enabled");
    }
#endif

#if 1
    /* Enable AGC if requested */
    const int want_agc = 0;
    if (want_agc)
    {
        SLAndroidAutomaticGainControlItf agcItf;
        result = (*recorderObject)->GetInterface(
            recorderObject, SL_IID_ANDROIDAUTOMATICGAINCONTROL, (void *) &agcItf);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:AGC is %savailable",
                            SL_RESULT_SUCCESS == result ? "" : "not ");
        if (SL_RESULT_SUCCESS == result)
        {
            result = (*agcItf)->SetEnabled(agcItf, true);
            SLboolean enabled;
            result = (*agcItf)->IsEnabled(agcItf, &enabled);
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:AGC is %s",
                                enabled ? "enabled" : "not enabled");
        }
    }
    /* Enable NS if requested */
    const int want_ns = 0;
    if (want_ns)
    {
        SLAndroidNoiseSuppressionItf nsItf;
        result = (*recorderObject)->GetInterface(
            recorderObject, SL_IID_ANDROIDNOISESUPPRESSION, (void *) &nsItf);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:NS is %savailable",
                            SL_RESULT_SUCCESS == result ? "" : "not ");
        if (SL_RESULT_SUCCESS == result)
        {
            result = (*nsItf)->SetEnabled(nsItf, true);
            SLboolean enabled;
            result = (*nsItf)->IsEnabled(nsItf, &enabled);
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:NS is %s",
                                enabled ? "enabled" : "not enabled");
        }
    }
#endif

    // get the buffer queue interface
    result = (*recorderObject)->GetInterface(recorderObject, SL_IID_ANDROIDSIMPLEBUFFERQUEUE,
                                             &recorderBufferQueue);
    assert(SL_RESULT_SUCCESS == result);

    // register callback on the buffer queue
    result = (*recorderBufferQueue)->RegisterCallback(recorderBufferQueue, bqRecorderCallback,
                                                      NULL);
    assert(SL_RESULT_SUCCESS == result);

    rec_buf_pointer_start = 0;
    rec_buf_pointer_next = 0;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:SET:001:_STOPPED");
    rec_state = _STOPPED;

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "createAudioRecorder:end");
}


void Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1JNI_1audio_1buffer(JNIEnv *env,
                                                                                  jclass clazz,
                                                                                  jobject buffer,
                                                                                  jlong buffer_size_in_bytes,
                                                                                  jint num)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_JNI_audio_buffer:num=%d, len=%d",
                        (int) num,
                        (int) buffer_size_in_bytes);

    audio_play_buffer[num] = (uint8_t *) (*jnienv2)->GetDirectBufferAddress(jnienv2, buffer);
    jlong capacity = buffer_size_in_bytes; // (*jnienv2)->GetDirectBufferCapacity(jnienv2, buffer);
    audio_play_buffer_size[num] = (long) capacity;
}

jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_PlayPCM16(JNIEnv *env, jclass clazz, jint bufnum)
{
    if ((bufnum < 0) || (bufnum >= audio_play_buffers_in_queue_max) || (audio_play_buffer[bufnum] == NULL))
    {
        return -3;
    }
    int nextSize = audio_play_buffer_size[bufnum];

#ifdef DEBUG_NATIVE_AUDIO_DEEP
    uint64_t t1 = current_time_monotonic_default();
    __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                        "PlayPCM16:delta=%d bufsize=%d", (int)(t1-t1_prev), nextSize);
    t1_prev = t1;
#endif

    if (nextSize <= 0)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,"PlayPCM16:nextSize==0");
        return 0;
    }
    // KHANDAQ (calls, 30.11): the buffer goes into call_playout; the player takes it from there.
    return player_push((const int16_t *) audio_play_buffer[bufnum], (size_t) nextSize);
}

// KHANDAQ (calls, 30.11): what a call's pump has just read, `bytes` of the direct buffer, straight into
// call_playout, 10 ms at a time rather than gathered into a whole player buffer first.
jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_PushPCM16(JNIEnv *env, jclass clazz, jobject buffer,
                                                                   jint bytes)
{
    if ((buffer == NULL) || (bytes <= 0))
    {
        return 0;
    }
    const int16_t *pcm = (const int16_t *) (*env)->GetDirectBufferAddress(env, buffer);
    const jlong capacity = (*env)->GetDirectBufferCapacity(env, buffer);
    if ((pcm == NULL) || (capacity < (jlong) bytes))
    {
        return -3;
    }
    return player_push(pcm, (size_t) bytes);
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1JNI_1audio_1rec_1buffer(JNIEnv *env,
                                                                                  jclass clazz,
                                                                                  jobject buffer,
                                                                                  jlong buffer_size_in_bytes,
                                                                                  jint num)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_JNI_audio_rec_buffer:num=%d, len=%d",
                        (int) num,
                        (int) buffer_size_in_bytes);

    audio_rec_buffer[num] = (uint8_t *) (*jnienv2)->GetDirectBufferAddress(jnienv2, buffer);
    jlong capacity = buffer_size_in_bytes; // (*jnienv2)->GetDirectBufferCapacity(jnienv2, buffer);
    audio_rec_buffer_size[num] = (long) capacity;
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_setMicGainToggle(JNIEnv *env, jclass clazz,
                                                                      jboolean lower_volume)
{
    wanted_mic_gain_lower_volume = (bool)lower_volume;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "setMicGainToggle:%d (true==%d)",
                        (int) wanted_mic_gain_lower_volume, (int)true);
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_setMicGainFactor(JNIEnv *env, jclass clazz,
                                                                      jfloat gain_factor)
{
    if (((float) gain_factor >= 1.0f) && ((float) gain_factor <= 15.0f))
    {
        wanted_mic_gain = (float) gain_factor;
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "setMicGainFactor:%f",
                            (double) wanted_mic_gain);

        if (gain_factor == 1.0f)
        {
            wanted_mic_gain_lower = 0.9f;
        }
        else if (gain_factor == 2.0f)
        {
            wanted_mic_gain_lower = 0.8f;
        }
        else if (gain_factor == 3.0f)
        {
            wanted_mic_gain_lower = 0.6f;
        }
        else if (gain_factor == 4.0f)
        {
            wanted_mic_gain_lower = 0.5f;
        }
        else if (gain_factor == 5.0f)
        {
            wanted_mic_gain_lower = 0.4f;
        }
        else
        {
            wanted_mic_gain_lower = 0.35f;
        }

        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "setMicGainFactor:lower:%f",
                            (double) wanted_mic_gain_lower);
    }
}

jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_isRecording(JNIEnv *env, jclass clazz)
{
    if (rec_state == _RECORDING)
    {
        return (jint) 1;
    }
    else
    {
        return (jint) 0;
    }
}


jboolean Java_com_zoffcc_applications_nativeaudio_NativeAudio_StopREC(JNIEnv *env, jclass clazz)
{
    rec_buf_pointer_start = 0;
    rec_buf_pointer_next = 0;

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:SET:002:_STOPPED");
    rec_state = _STOPPED;

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StopREC, state=%d", (int) rec_state);

#if 0
    if (recorderRecord != NULL)
    {
        SLuint32 curState;
        result = (*recorderRecord)->GetRecordState(recorderRecord, &curState);
        if (curState == SL_RECORDSTATE_STOPPED)
        {
            return JNI_TRUE;
        }
    }
#endif

    // stop recording and clear buffer queue
    if (recorderRecord != NULL)
    {
        (*recorderRecord)->SetRecordState(recorderRecord, SL_RECORDSTATE_STOPPED);
    }

    if (recorderBufferQueue != NULL)
    {
        (*recorderBufferQueue)->Clear(recorderBufferQueue);
    }

    // also reset buffer pointers
    rec_buf_pointer_start = 0;
    rec_buf_pointer_next = 0;

    return JNI_TRUE;
}


jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_StartREC(JNIEnv *env, jclass clazz)
{
    if (rec_state == _SHUTDOWN)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:_SHUTDOWN --> RET");
        return -1;
    }

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC");

    rec_buf_pointer_start = 0;
    rec_buf_pointer_next = 0;
    int nextSize = 0;
    short *nextBuffer = NULL;
    nextBuffer = (short *) audio_rec_buffer[rec_buf_pointer_next];
    nextSize = audio_rec_buffer_size[rec_buf_pointer_next];

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:A001:max_num_bufs=%d,bs=%d,bn=%d",
                        (int) num_rec_bufs, (int) rec_buf_pointer_start,
                        (int) rec_buf_pointer_next);

    if (nextSize > 0)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:A002x");

        if (recorderBufferQueue == NULL)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:ERR:01");
            return -2;
        }

        // in case already recording, stop recording and clear buffer queue
        SLresult result;
        result = (*recorderRecord)->SetRecordState(recorderRecord, SL_RECORDSTATE_STOPPED);
        result = (*recorderBufferQueue)->Clear(recorderBufferQueue);

        // enqueue buffers ----------------
        SLAndroidSimpleBufferQueueState state;
        result = (*recorderBufferQueue)->Enqueue(recorderBufferQueue, nextBuffer,
                                                 (SLuint32) nextSize);

        (*recorderBufferQueue)->GetState(recorderBufferQueue, &state);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "bqRecorderCallback:Enqueue:more_buffers:%d", state.count);

        rec_buf_pointer_next++;
        if (rec_buf_pointer_next >= num_rec_bufs)
        {
            rec_buf_pointer_next = 0;
        }

        rec_buf_pointer_start++;
        if (rec_buf_pointer_start >= num_rec_bufs)
        {
            rec_buf_pointer_start = 0;
        }
        // enqueue buffers ----------------

        // enqueue buffers ----------------
        result = (*recorderBufferQueue)->Enqueue(recorderBufferQueue, nextBuffer,
                                                 (SLuint32) nextSize);
        (*recorderBufferQueue)->GetState(recorderBufferQueue, &state);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "bqRecorderCallback:Enqueue:more_buffers:%d", state.count);

        rec_buf_pointer_next++;
        if (rec_buf_pointer_next >= num_rec_bufs)
        {
            rec_buf_pointer_next = 0;
        }

        rec_buf_pointer_start++;
        if (rec_buf_pointer_start >= num_rec_bufs)
        {
            rec_buf_pointer_start = 0;
        }
        // enqueue buffers ----------------

        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "StartREC:A003:ENQU-01:max_num_bufs=%d,bs=%d,bn=%d",
                            (int) num_rec_bufs, (int) rec_buf_pointer_start,
                            (int) rec_buf_pointer_next);


        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:SET:002:_RECORDING");
        rec_state = _RECORDING;

        // start recording
        result = (*recorderRecord)->SetRecordState(recorderRecord, SL_RECORDSTATE_RECORDING);

        if (SL_RESULT_SUCCESS != result)
        {
            __android_log_print(ANDROID_LOG_INFO, LOGTAG, "StartREC:ERR:03");
            return -2;
        }

        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:088");
    }

    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:099");

    return 0;
}


jint Java_com_zoffcc_applications_nativeaudio_NativeAudio_isPlaying(JNIEnv *env, jclass clazz)
{
    if (playing_state == _PLAYING)
    {
        return (jint) 1;
    }
    else
    {
        return (jint) 0;
    }
}

jboolean Java_com_zoffcc_applications_nativeaudio_NativeAudio_StopPCM16(JNIEnv *env, jclass clazz)
{
    playing_state = _STOPPED;

    pthread_mutex_lock(&player_lock);
    player_pulling = 0;
    call_playout_reset(call_playout);
    pthread_mutex_unlock(&player_lock);

    audio_out_vu_value = 0.0f;

    // set the player's state
    SLresult result;
    if (bqPlayerPlay != NULL)
    {
        result = (*bqPlayerPlay)->SetPlayState(bqPlayerPlay, SL_PLAYSTATE_STOPPED);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "player_state:res_007=%d SL_RESULT_SUCCESS=%d STOPPED",
                            (int) result, (int) SL_RESULT_SUCCESS);
    }
    else
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "player_state:res_008:bqPlayerPlay == NULL");
    }
    (void) result;

    player_state_current = _STOPPED;

    if (bqPlayerBufferQueue != NULL)
    {
        (*bqPlayerBufferQueue)->Clear(bqPlayerBufferQueue);
    }

    pthread_mutex_lock(&play_buffer_queued_count_mutex);
    audio_play_buffers_in_queue = 0;
    audio_play_buffers_curbuf_index = 0;
    pthread_mutex_unlock(&play_buffer_queued_count_mutex);

    return JNI_TRUE;
}


// shut down the native audio system
void Java_com_zoffcc_applications_nativeaudio_NativeAudio_shutdownEngine(JNIEnv *env, jclass clazz)
{
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "shutdownEngine");

    // KHANDAQ (calls, 30.11): under the lock the recorder holds while it processes a buffer, so the state is
    // never freed under it. RNNoise is freed with the rest only if it was made, which a restart with another
    // format used to get wrong.
    pthread_mutex_lock(&call_dsp_lock);
    filteraudio_used = false;
    call_dsp_destroy(call_dsp);
    call_dsp = NULL;
    call_far_queue_clear(&call_far_queue);
    pthread_mutex_unlock(&call_dsp_lock);

    playing_state = _SHUTDOWN;
    pthread_mutex_lock(&player_lock);
    player_pulling = 0;
    pthread_mutex_unlock(&player_lock);
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "rec_state:SET:002:_SHUTDOWN");
    rec_state = _SHUTDOWN;

    // set the player's state
    if (bqPlayerPlay != NULL)
    {
        SLresult result;
        result = (*bqPlayerPlay)->SetPlayState(bqPlayerPlay, SL_PLAYSTATE_STOPPED);
        (void) result;
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "player_state:res_009=%d SL_RESULT_SUCCESS=%d STOPPED",
                            (int) result, (int) SL_RESULT_SUCCESS);
    }
    else
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "player_state:bqPlayerPlay==NULL");
    }

    player_state_current = _STOPPED;

    if (bqPlayerBufferQueue != NULL)
    {
        SLAndroidSimpleBufferQueueState state;
        (*bqPlayerBufferQueue)->GetState(bqPlayerBufferQueue, &state);
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "player_state:real_buffer_count(before clear)=%d",
                            state.count);

        (*bqPlayerBufferQueue)->Clear(bqPlayerBufferQueue);
    }

    if (play_buffer_queued_count_mutex_valid == 1)
    {
        pthread_mutex_lock(&play_buffer_queued_count_mutex);
    }
    audio_play_buffers_in_queue = 0;
    audio_play_buffers_curbuf_index = 0;
    if (play_buffer_queued_count_mutex_valid == 1)
    {
        pthread_mutex_unlock(&play_buffer_queued_count_mutex);
    }

    // destroy buffer queue audio player object, and invalidate all associated interfaces
    if (bqPlayerObject != NULL)
    {
        (*bqPlayerObject)->Destroy(bqPlayerObject);
        bqPlayerObject = NULL;
        bqPlayerPlay = NULL;
        bqPlayerBufferQueue = NULL;
        bqPlayerEffectSend = NULL;
        bqPlayerMuteSolo = NULL;
        bqPlayerVolume = NULL;
    }
    pthread_mutex_lock(&player_lock);
    player_release_locked();
    pthread_mutex_unlock(&player_lock);

    // destroy output mix object, and invalidate all associated interfaces
    if (outputMixObject != NULL)
    {
        (*outputMixObject)->Destroy(outputMixObject);
        outputMixObject = NULL;
        // outputMixEnvironmentalReverb = NULL;
    }

    // destroy audio recorder object, and invalidate all associated interfaces
    if (recorderObject != NULL)
    {
        (*recorderObject)->Destroy(recorderObject);
        recorderObject = NULL;
        recorderRecord = NULL;
        recorderBufferQueue = NULL;
    }

    // destroy engine object, and invalidate all associated interfaces
    if (engineObject != NULL)
    {
        (*engineObject)->Destroy(engineObject);
        engineObject = NULL;
        engineEngine = NULL;
    }

    if (play_buffer_queued_count_mutex_valid == 1)
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "shutdownEngine:pthread_mutex_destroy");
        pthread_mutex_destroy(&play_buffer_queued_count_mutex);
    }
    else
    {
        __android_log_print(ANDROID_LOG_INFO, LOGTAG,
                            "shutdownEngine:mutex already destroyed");
    }
    play_buffer_queued_count_mutex_valid = 0;
}

float audio_vu(const int16_t *pcm_data, uint32_t sample_count)
{
    float sum = 0.0f;

    for (uint32_t i = 0; i < sample_count; i++)
    {
        sum += abs(pcm_data[i]) / 32767.0;
    }

    float vu = 20.0f * logf(sum);
    return vu;
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1rec_1preset(JNIEnv *env, jclass clazz,
                                                                      jboolean with_loud_speaker)
{
    use_with_louderspeaker = with_loud_speaker;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_rec_preset:use_with_louderspeaker=%d", use_with_louderspeaker);
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1aec_1active(JNIEnv *env, jclass clazz,
                                                                      jint active)
{
    if (filteraudio_used == 1)
    {
        aec_active = (int) active;
        __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_aec_active:aec_active=%d", aec_active);
    }
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1gainprocessing_1active(JNIEnv *env, jclass clazz,
                                                                      jint active)
{
    gainprocessing_active = (int) active;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_gainprocessing_active:gainprocessing_active=%d", gainprocessing_active);
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1rnnoise_1active(JNIEnv *env, jclass clazz,
                                                                      jint active)
{
    rnnoise_active = (int) active;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_rnnoise_active:rnnoise_active=%d", rnnoise_active);
}

jint
Java_com_zoffcc_applications_nativeaudio_NativeAudio_get_1aec_1active(JNIEnv *env, jclass clazz)
{
    return aec_active;
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_set_1audio_1aec_1delay(JNIEnv *env,
                                                                            jclass clazz,
                                                                            jint delay)
{
    audio_aec_delay = (int) delay;
    __android_log_print(ANDROID_LOG_INFO, LOGTAG, "set_audio_aec_delay:audio_aec_delay=%d",
                        audio_aec_delay);
}

jint
Java_com_zoffcc_applications_nativeaudio_NativeAudio_get_1audio_1aec_1delay(JNIEnv *env,
                                                                            jclass clazz)
{
    return audio_aec_delay;
}

jfloat Java_com_zoffcc_applications_nativeaudio_NativeAudio_get_1vu_1in(JNIEnv *env, jclass clazz)
{
    return (jfloat) audio_in_vu_value;
}

jfloat Java_com_zoffcc_applications_nativeaudio_NativeAudio_get_1vu_1out(JNIEnv *env, jclass clazz)
{
    return (jfloat) audio_out_vu_value;
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_na_1set_1audio_1play_1volume_1percent(JNIEnv *env, jclass clazz,
        jint volume_percent)
{
    if((volume_percent >= 0) && (volume_percent <= 100))
    {
        native_audio_play_volume_percent_c = volume_percent;
    }

    float native_audio_volumeLevelDb = ((float)volume_percent / 100.0f) - 1.0f;
    native_audio_volumeMultiplier = powf(20, native_audio_volumeLevelDb);
}

void
Java_com_zoffcc_applications_nativeaudio_NativeAudio_na_1set_1call_1playback_1gain(JNIEnv *env, jclass clazz,
        jint gain)
{
    if (gain >= 1 && gain <= 8)
    {
        call_playback_gain_c = (int) gain;
    }
}

#pragma clang diagnostic pop
