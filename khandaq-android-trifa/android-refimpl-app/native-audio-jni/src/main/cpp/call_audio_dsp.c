/*
 * KHANDAQ (calls, 30.11): see call_audio_dsp.h.
 */
#include "call_audio_dsp.h"

#include <math.h>
#include <stdlib.h>
#include <string.h>

#include "webrtc6/webrtc/modules/audio_processing/ns/noise_suppression_x.h"
#include "webrtc6/webrtc/modules/audio_processing/aecm/echo_control_mobile.h"
#include "rnnoise1/include/rnnoise.h"

#define MINIAUDIO_IMPLEMENTATION
#define MA_NO_DEVICE_IO
#define MA_NO_DECODING
#define MA_NO_ENCODING
#define MA_NO_GENERATION
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_NODE_GRAPH
#define MA_NO_ENGINE
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wdouble-promotion"
/* clang's own names: GCC takes a name it does not know here for a warning (-Wpragmas), an error under -Werror */
#if defined(__clang__)
#pragma GCC diagnostic ignored "-Watomic-implicit-seq-cst"
#pragma GCC diagnostic ignored "-Watomic-alignment"
#endif
#pragma GCC diagnostic ignored "-Wbad-function-cast"
#pragma GCC diagnostic ignored "-Wswitch-enum"
#if defined(__clang__)
#pragma GCC diagnostic ignored "-Wvector-conversion"
#pragma GCC diagnostic ignored "-Wtautological-type-limit-compare"
#pragma GCC diagnostic ignored "-Wextra-semi-stmt"
#endif
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wpedantic"
#pragma GCC diagnostic ignored "-Wextra"
#pragma GCC diagnostic ignored "-Wall"
/* GCC does not take -Wall here for the warnings it groups: miniaudio's thread helpers nothing calls (no device I/O) */
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-macros"
#pragma GCC diagnostic ignored "-Wdeclaration-after-statement"
#pragma GCC diagnostic ignored "-Wcast-qual"
#include "miniaudio.h"
#pragma GCC diagnostic pop

/* How much of the far queue one capture call hands to the canceller at a time. */
#define FAR_TAKE_SAMPLES (CALL_DSP_BLOCK * 10)

/*
 * The band the 16 kHz echo canceller cannot carry. The microphone goes down to 16 kHz and back up for the
 * canceller, and everything from about 5 kHz up used to come back weakened (-7 dB at 7 kHz, nothing above
 * 8 kHz): the voice sounded muffled. Now the part of each block the 16 kHz path does not give back, the
 * block less up(down(block)), stays at 48 kHz, goes round the canceller and is added back behind it.
 * Where the canceller leaves the block alone, the two parts add up to the microphone itself, only later.
 * While the far end plays (and its echo can still come back), the band that went round is turned down as
 * much as the canceller turned down the top of its own band, so the echo's high band does not get past it.
 * With nothing playing there is no echo to take off, and the canceller's dips at the start of words are not
 * copied up. The room's noise up there is RNNoise's, which works on the whole band behind.
 */
/* how late the 48 -> 16 -> 48 kHz resamplers return a signal */
#define SPLIT_RESAMPLER_DELAY 7
/* how late the 16 kHz noise suppressor in front of the canceller returns it: 96 samples at 16 kHz */
#define SPLIT_SUPPRESSOR_DELAY 288
/* the band that went round may rise by 3 dB a block at most; it falls at once */
#define SPLIT_GAIN_RISE 1.4125f
#define SPLIT_GAIN_FLOOR 0.001f
/* below this (first-difference energy of a 16 kHz block) there is nothing for the canceller to measure */
#define SPLIT_MIN_ENERGY 160.0f

/*
 * The gain control. It works on 10 ms blocks after the echo canceller and the noise suppressors and moves
 * slowly: it measures the level of the talker's speech only, over about a second of it, aims it at
 * AGC_TARGET_DB, leaves the gain alone until it is AGC_DEADBAND_DB off, then moves it all the way there by at
 * most AGC_UP_DB_PER_BLOCK / AGC_DOWN_DB_PER_BLOCK, and holds it in pauses and silences, so the room's noise
 * is not pulled up between words. While the far end plays (and for the echo's way back after it) the gain
 * does not rise and the level is not measured: what is left of the echo is quiet, and a gain control that
 * took it for a quiet talker would lift it. A limiter behind it keeps every sample under -1 dBFS.
 * The legacy WebRTC gain control that ran here was a fixed compressor curve, fed 48 kHz audio as if it were
 * 16 kHz: about +7 dB for any talker, so a quiet one stayed quiet and a loud one reached full scale with its
 * gain swinging by 5 dB, and the same +7 dB went onto the canceller's residue while only the far end talked.
 */
#define AGC_TARGET_DB (-21.0f)
#define AGC_MAX_GAIN_DB 14.0f
#define AGC_MIN_GAIN_DB (-10.0f)
#define AGC_UP_DB_PER_BLOCK 0.03f
#define AGC_DOWN_DB_PER_BLOCK 0.06f
/* over the first AGC_QUICK_BLOCKS blocks of speech it finds the talker's level quicker */
#define AGC_DB_PER_BLOCK_QUICK 0.1f
#define AGC_DEADBAND_DB 1.5f
/* the speech level: the mean energy of speech blocks, over about 1 s of speech (0.1 s at first) */
#define AGC_LEVEL_ALPHA 0.01f
#define AGC_LEVEL_ALPHA_QUICK 0.1f
#define AGC_QUICK_BLOCKS 100
/* a block is speech when it is above this and AGC_SPEECH_OVER_FLOOR_DB above the noise floor */
#define AGC_SPEECH_MIN_DB (-60.0f)
#define AGC_SPEECH_OVER_FLOOR_DB 9.0f
/* the floor follows a quieter block at once and otherwise rises by 0.01 dB a block (1 dB/s) */
#define AGC_FLOOR_RISE 1.0023f

/*
 * The far end plays: a block of it above FAR_ACTIVE_DB, and for FAR_HOLD_BLOCKS (500 ms, the echo's way back)
 * after it. Meanwhile the gain control's gain does not rise, and the band that goes round the canceller is
 * turned down with it.
 */
#define FAR_ACTIVE_DB (-50.0f)
#define FAR_HOLD_BLOCKS 50

/* the limiter lets go of a peak over about 20 ms (per frame at 48 kHz) */
#define LIMITER_RELEASE 0.999f

struct CallDsp
{
    void *aecm;
    NsxHandle *nsx;
    DenoiseState *rnnoise;
    /*
     * The resamplers, each with one stream of its own. The microphone and the speaker reference used to
     * share one 48->16 kHz resampler: its filter carried the tail of one signal into the start of the other,
     * so the canceller saw the far end inside the microphone and the reference smeared with the microphone,
     * and the far end leaked into what was sent even with no acoustic path at all.
     */
    ma_resampler near_down;
    ma_resampler near_up;
    ma_resampler far_down;
    /* up(down(block)) on its own: what the 16 kHz path gives back of the block when nothing touches it */
    ma_resampler band_up;
    int near_down_ready;
    int near_up_ready;
    int far_down_ready;
    int band_up_ready;
    int16_t far_scratch[FAR_TAKE_SAMPLES];

    /* the band that goes round the canceller */
    int16_t split_history[SPLIT_RESAMPLER_DELAY];
    float split_delay[SPLIT_SUPPRESSOR_DELAY];
    size_t split_delay_pos;
    float split_gain;
    int16_t split_clean_last;
    int16_t split_out_last;

    /* the gain control */
    float gain_db;
    float speech_level;
    int speech_blocks;
    float noise_floor;
    int far_hold_blocks;
    int gain_settling;
    CallLimiter limiter;
};

void call_limiter_init(CallLimiter *limiter, float gain)
{
    if (limiter == NULL)
    {
        return;
    }
    limiter->gain = gain;
    limiter->envelope = 0.0f;
}

void call_limiter_apply(CallLimiter *limiter, int16_t *pcm, size_t frames, unsigned channels, float gain)
{
    if ((limiter == NULL) || (pcm == NULL) || (frames == 0) || (channels == 0))
    {
        return;
    }
    const float from = limiter->gain;
    const float step = (gain - from) / (float) frames;
    float envelope = limiter->envelope;
    for (size_t f = 0; f < frames; f++)
    {
        int16_t *frame = &pcm[f * channels];
        const float g = from + step * (float) (f + 1);
        float peak = 0.0f;
        for (unsigned c = 0; c < channels; c++)
        {
            const float magnitude = fabsf((float) frame[c] * g);
            if (magnitude > peak)
            {
                peak = magnitude;
            }
        }
        envelope *= LIMITER_RELEASE;
        if (peak > envelope)
        {
            envelope = peak;
        }
        const float scale = envelope > (float) CALL_LIMITER_CEILING ? g * (float) CALL_LIMITER_CEILING / envelope : g;
        for (unsigned c = 0; c < channels; c++)
        {
            const long v = lrintf((float) frame[c] * scale);
            frame[c] = (int16_t) v;
        }
    }
    limiter->envelope = envelope;
    limiter->gain = gain;
}

void call_far_queue_init(CallFarQueue *queue)
{
    pthread_mutex_init(&queue->lock, NULL);
    queue->read = 0;
    queue->count = 0;
    queue->dropped = 0;
}

void call_far_queue_destroy(CallFarQueue *queue)
{
    pthread_mutex_destroy(&queue->lock);
}

void call_far_queue_push(CallFarQueue *queue, const int16_t *pcm, size_t samples)
{
    if ((queue == NULL) || (pcm == NULL) || (samples == 0))
    {
        return;
    }
    pthread_mutex_lock(&queue->lock);
    if (samples > CALL_FAR_QUEUE_SAMPLES)
    {
        /* only the newest part can still matter */
        queue->dropped += (uint64_t) (samples - CALL_FAR_QUEUE_SAMPLES);
        pcm += samples - CALL_FAR_QUEUE_SAMPLES;
        samples = CALL_FAR_QUEUE_SAMPLES;
    }
    if (queue->count + samples > CALL_FAR_QUEUE_SAMPLES)
    {
        const size_t drop = queue->count + samples - CALL_FAR_QUEUE_SAMPLES;
        queue->read = (queue->read + drop) % CALL_FAR_QUEUE_SAMPLES;
        queue->count -= drop;
        queue->dropped += (uint64_t) drop;
    }
    size_t write = (queue->read + queue->count) % CALL_FAR_QUEUE_SAMPLES;
    size_t first = CALL_FAR_QUEUE_SAMPLES - write;
    if (first > samples)
    {
        first = samples;
    }
    memcpy(&queue->samples[write], pcm, first * sizeof(int16_t));
    memcpy(&queue->samples[0], pcm + first, (samples - first) * sizeof(int16_t));
    queue->count += samples;
    pthread_mutex_unlock(&queue->lock);
}

void call_far_queue_clear(CallFarQueue *queue)
{
    if (queue == NULL)
    {
        return;
    }
    pthread_mutex_lock(&queue->lock);
    queue->read = 0;
    queue->count = 0;
    pthread_mutex_unlock(&queue->lock);
}

size_t call_far_queue_take(CallFarQueue *queue, int16_t *out, size_t max_samples, size_t multiple)
{
    if ((queue == NULL) || (out == NULL) || (multiple == 0))
    {
        return 0;
    }
    pthread_mutex_lock(&queue->lock);
    size_t n = queue->count < max_samples ? queue->count : max_samples;
    n -= n % multiple;
    size_t first = CALL_FAR_QUEUE_SAMPLES - queue->read;
    if (first > n)
    {
        first = n;
    }
    memcpy(out, &queue->samples[queue->read], first * sizeof(int16_t));
    memcpy(out + first, &queue->samples[0], (n - first) * sizeof(int16_t));
    queue->read = (queue->read + n) % CALL_FAR_QUEUE_SAMPLES;
    queue->count -= n;
    pthread_mutex_unlock(&queue->lock);
    return n;
}

static int resampler_init(ma_resampler *resampler, ma_uint32 rate_in, ma_uint32 rate_out)
{
    ma_resampler_config config = ma_resampler_config_init(ma_format_s16, 1, rate_in, rate_out,
                                                          ma_resample_algorithm_linear);
    return ma_resampler_init(&config, NULL, resampler) == MA_SUCCESS;
}

/* Resamples by an exact factor; whatever the resampler holds back at the start stays silent. */
static void resample_block(ma_resampler *resampler, const int16_t *in, size_t in_count, int16_t *out,
                           size_t out_count)
{
    ma_uint64 frames_in = in_count;
    ma_uint64 frames_out = out_count;
    memset(out, 0, out_count * sizeof(int16_t));
    (void) ma_resampler_process_pcm_frames(resampler, in, &frames_in, out, &frames_out);
}

CallDsp *call_dsp_create(void)
{
    CallDsp *dsp = (CallDsp *) calloc(1, sizeof(CallDsp));
    if (dsp == NULL)
    {
        return NULL;
    }

    dsp->near_down_ready = resampler_init(&dsp->near_down, CALL_DSP_SAMPLE_RATE, CALL_DSP_SAMPLE_RATE / 3);
    dsp->near_up_ready = resampler_init(&dsp->near_up, CALL_DSP_SAMPLE_RATE / 3, CALL_DSP_SAMPLE_RATE);
    dsp->far_down_ready = resampler_init(&dsp->far_down, CALL_DSP_SAMPLE_RATE, CALL_DSP_SAMPLE_RATE / 3);
    dsp->band_up_ready = resampler_init(&dsp->band_up, CALL_DSP_SAMPLE_RATE / 3, CALL_DSP_SAMPLE_RATE);

    dsp->nsx = WebRtcNsx_Create();
    /* As it has always been initialised: at 48 kHz, fed one 16 kHz band. */
    int nsx_ok = (dsp->nsx != NULL) && (WebRtcNsx_Init(dsp->nsx, CALL_DSP_SAMPLE_RATE) == 0) &&
                 (WebRtcNsx_set_policy(dsp->nsx, 2) == 0);

    dsp->aecm = WebRtcAecm_Create();
    int aecm_ok = (dsp->aecm != NULL) && (WebRtcAecm_Init(dsp->aecm, CALL_DSP_SAMPLE_RATE / 3) == 0);
    if (aecm_ok)
    {
        /*
         * The configuration the canceller has actually run with. The old {echoMode = 1, cngMode = 2} was
         * refused as a whole (cngMode only takes 0 or 1) and left these defaults in force; asked for
         * explicitly, they now are what the code says, and a refusal is seen.
         */
        AecmConfig config;
        config.cngMode = AecmTrue;
        config.echoMode = 3;
        aecm_ok = (WebRtcAecm_set_config(dsp->aecm, config) == 0);
    }

    dsp->rnnoise = rnnoise_create(NULL);

    dsp->split_gain = 1.0f;
    dsp->noise_floor = 1e-6f;
    call_limiter_init(&dsp->limiter, 1.0f);

    if (!dsp->near_down_ready || !dsp->near_up_ready || !dsp->far_down_ready || !dsp->band_up_ready || !nsx_ok ||
        !aecm_ok || (dsp->rnnoise == NULL))
    {
        call_dsp_destroy(dsp);
        return NULL;
    }
    return dsp;
}

void call_dsp_destroy(CallDsp *dsp)
{
    if (dsp == NULL)
    {
        return;
    }
    if (dsp->aecm != NULL)
    {
        WebRtcAecm_Free(dsp->aecm);
    }
    if (dsp->nsx != NULL)
    {
        WebRtcNsx_Free(dsp->nsx);
    }
    if (dsp->rnnoise != NULL)
    {
        rnnoise_destroy(dsp->rnnoise);
    }
    if (dsp->near_down_ready)
    {
        ma_resampler_uninit(&dsp->near_down, NULL);
    }
    if (dsp->near_up_ready)
    {
        ma_resampler_uninit(&dsp->near_up, NULL);
    }
    if (dsp->far_down_ready)
    {
        ma_resampler_uninit(&dsp->far_down, NULL);
    }
    if (dsp->band_up_ready)
    {
        ma_resampler_uninit(&dsp->band_up, NULL);
    }
    free(dsp);
}

/* Mean energy of a 48 kHz block, full scale = 1. */
static float block_energy(const int16_t *block)
{
    float sum = 0.0f;
    for (size_t i = 0; i < CALL_DSP_BLOCK; i++)
    {
        const float v = (float) block[i];
        sum += v * v;
    }
    return sum / ((float) CALL_DSP_BLOCK * 32768.0f * 32768.0f);
}

static float energy_db(float energy)
{
    return 10.0f * log10f(energy + 1e-12f);
}

static int16_t to_sample(float v)
{
    if (v > 32767.0f)
    {
        return 32767;
    }
    if (v < -32768.0f)
    {
        return -32768;
    }
    const long r = lrintf(v);
    return (int16_t) r;
}

/*
 * Hands what the speaker played since the last recorded buffer to the canceller, 10 ms at a time, before the
 * microphone that may carry its echo. Any player buffer size works: the queue slices it. The old reference
 * was fed only when a player buffer was exactly 40 ms, so on devices whose buffer is 50 or 107 ms the
 * canceller ran with no reference at all, and the gain control behind it made the echo louder. With or
 * without the canceller, a far end that is playing holds the gain control.
 */
static void feed_far_end(CallDsp *dsp, CallFarQueue *far_queue, int aec)
{
    for (;;)
    {
        const size_t taken = call_far_queue_take(far_queue, dsp->far_scratch, FAR_TAKE_SAMPLES, CALL_DSP_BLOCK);
        if (taken == 0)
        {
            return;
        }
        for (size_t offset = 0; offset < taken; offset += CALL_DSP_BLOCK)
        {
            if (energy_db(block_energy(&dsp->far_scratch[offset])) > FAR_ACTIVE_DB)
            {
                dsp->far_hold_blocks = FAR_HOLD_BLOCKS;
            }
            if (!aec)
            {
                continue;
            }
            int16_t far16[CALL_DSP_BLOCK_16K];
            resample_block(&dsp->far_down, &dsp->far_scratch[offset], CALL_DSP_BLOCK, far16, CALL_DSP_BLOCK_16K);
            (void) WebRtcAecm_BufferFarend(dsp->aecm, far16, CALL_DSP_BLOCK_16K);
        }
    }
}

/* Energy of a 16 kHz block's first difference: it weighs the top of the band most. */
static float top_energy(const int16_t *block16, int16_t *last)
{
    float sum = 0.0f;
    int16_t previous = *last;
    for (size_t i = 0; i < CALL_DSP_BLOCK_16K; i++)
    {
        const float d = (float) block16[i] - (float) previous;
        sum += d * d;
        previous = block16[i];
    }
    *last = previous;
    return sum;
}

static void cancel_echo(CallDsp *dsp, int16_t *block, int aec_delay_ms)
{
    int16_t near16[CALL_DSP_BLOCK_16K];
    int16_t clean16[CALL_DSP_BLOCK_16K];
    int16_t out16[CALL_DSP_BLOCK_16K];
    int16_t low[CALL_DSP_BLOCK];
    float high[CALL_DSP_BLOCK];
    resample_block(&dsp->near_down, block, CALL_DSP_BLOCK, near16, CALL_DSP_BLOCK_16K);

    /* the band above what the 16 kHz path carries: the block, as late as that path, less what it gives back */
    resample_block(&dsp->band_up, near16, CALL_DSP_BLOCK_16K, low, CALL_DSP_BLOCK);
    for (size_t i = 0; i < CALL_DSP_BLOCK; i++)
    {
        const int16_t late = i < SPLIT_RESAMPLER_DELAY ? dsp->split_history[i] : block[i - SPLIT_RESAMPLER_DELAY];
        high[i] = (float) late - (float) low[i];
    }
    memcpy(dsp->split_history, &block[CALL_DSP_BLOCK - SPLIT_RESAMPLER_DELAY], sizeof(dsp->split_history));

    const short *const nsx_in[] = {near16, NULL};
    short *const nsx_out[] = {clean16, NULL};
    WebRtcNsx_Process(dsp->nsx, nsx_in, 1, nsx_out);
    if (WebRtcAecm_Process(dsp->aecm, near16, clean16, out16, CALL_DSP_BLOCK_16K, (int16_t) aec_delay_ms) != 0)
    {
        memcpy(out16, clean16, sizeof(out16));
    }

    /* as much as the canceller turned the top of its band down in this block, at once; back up gradually */
    const float in_energy = top_energy(clean16, &dsp->split_clean_last);
    const float out_energy = top_energy(out16, &dsp->split_out_last);
    float wanted = 1.0f;
    if ((dsp->far_hold_blocks > 0) && (in_energy > SPLIT_MIN_ENERGY) && (out_energy < in_energy))
    {
        wanted = sqrtf(out_energy / in_energy);
    }
    const float from = dsp->split_gain;
    const float to = fminf(wanted, fmaxf(from, SPLIT_GAIN_FLOOR) * SPLIT_GAIN_RISE);
    const float step = (to - from) / (float) CALL_DSP_BLOCK;

    resample_block(&dsp->near_up, out16, CALL_DSP_BLOCK_16K, block, CALL_DSP_BLOCK);
    for (size_t i = 0; i < CALL_DSP_BLOCK; i++)
    {
        /* the band that went round, as late as the noise suppressor made the rest */
        const float h = dsp->split_delay[dsp->split_delay_pos];
        dsp->split_delay[dsp->split_delay_pos] = high[i];
        dsp->split_delay_pos = (dsp->split_delay_pos + 1) % SPLIT_SUPPRESSOR_DELAY;
        block[i] = to_sample((float) block[i] + h * (from + step * (float) (i + 1)));
    }
    dsp->split_gain = to;
}

static void suppress_noise(CallDsp *dsp, int16_t *block)
{
    float frame[CALL_DSP_BLOCK];
    for (size_t i = 0; i < CALL_DSP_BLOCK; i++)
    {
        frame[i] = block[i];
    }
    (void) rnnoise_process_frame(dsp->rnnoise, frame, frame);
    for (size_t i = 0; i < CALL_DSP_BLOCK; i++)
    {
        float v = frame[i];
        if (v > 32767.0f)
        {
            v = 32767.0f;
        }
        else if (v < -32768.0f)
        {
            v = -32768.0f;
        }
        block[i] = (int16_t) v;
    }
}

static void control_gain(CallDsp *dsp, int16_t *block)
{
    const float energy = block_energy(block);
    const float level_db = energy_db(energy);

    if (energy < dsp->noise_floor)
    {
        dsp->noise_floor = energy;
    }
    else
    {
        dsp->noise_floor *= AGC_FLOOR_RISE;
    }
    const int speech = (level_db > AGC_SPEECH_MIN_DB) &&
                       (level_db > energy_db(dsp->noise_floor) + AGC_SPEECH_OVER_FLOOR_DB);
    const int far_active = dsp->far_hold_blocks > 0;
    const int quick = dsp->speech_blocks < AGC_QUICK_BLOCKS;

    if (speech && !far_active)
    {
        if (dsp->speech_blocks == 0)
        {
            dsp->speech_level = energy;
        }
        else
        {
            dsp->speech_level += (quick ? AGC_LEVEL_ALPHA_QUICK : AGC_LEVEL_ALPHA) * (energy - dsp->speech_level);
        }
        dsp->speech_blocks++;
    }

    float gain_db = dsp->gain_db;
    if (speech && (dsp->speech_blocks > 0))
    {
        const float wanted =
            fmaxf(AGC_MIN_GAIN_DB, fminf(AGC_MAX_GAIN_DB, AGC_TARGET_DB - energy_db(dsp->speech_level)));
        if (fabsf(wanted - gain_db) > AGC_DEADBAND_DB)
        {
            dsp->gain_settling = 1;
        }
        if (dsp->gain_settling)
        {
            if ((wanted > gain_db) && !far_active)
            {
                gain_db = fminf(wanted, gain_db + (quick ? AGC_DB_PER_BLOCK_QUICK : AGC_UP_DB_PER_BLOCK));
            }
            else if (wanted < gain_db)
            {
                gain_db = fmaxf(wanted, gain_db - (quick ? AGC_DB_PER_BLOCK_QUICK : AGC_DOWN_DB_PER_BLOCK));
            }
            dsp->gain_settling = fabsf(wanted - gain_db) > 0.01f;
        }
    }
    dsp->gain_db = gain_db;
    call_limiter_apply(&dsp->limiter, block, CALL_DSP_BLOCK, 1, powf(10.0f, gain_db / 20.0f));
}

void call_dsp_process_capture(CallDsp *dsp, CallFarQueue *far_queue, int16_t *pcm, size_t samples, int aec, int ns,
                              int agc, int aec_delay_ms)
{
    if ((dsp == NULL) || (pcm == NULL) || (samples == 0) || (samples % CALL_DSP_BLOCK != 0) ||
        (samples > CALL_DSP_MAX_CAPTURE))
    {
        return;
    }

    feed_far_end(dsp, far_queue, aec);

    for (size_t offset = 0; offset < samples; offset += CALL_DSP_BLOCK)
    {
        int16_t *block = &pcm[offset];
        if (aec)
        {
            cancel_echo(dsp, block, aec_delay_ms);
        }
        if (ns)
        {
            suppress_noise(dsp, block);
        }
        if (agc)
        {
            control_gain(dsp, block);
        }
        if (dsp->far_hold_blocks > 0)
        {
            dsp->far_hold_blocks--;
        }
    }
}
