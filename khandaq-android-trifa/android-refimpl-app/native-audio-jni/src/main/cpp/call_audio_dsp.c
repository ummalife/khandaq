/*
 * KHANDAQ (calls, 30.11): see call_audio_dsp.h.
 */
#include "call_audio_dsp.h"

#include <stdlib.h>
#include <string.h>

#include "webrtc6/webrtc/modules/audio_processing/ns/noise_suppression_x.h"
#include "webrtc6/webrtc/modules/audio_processing/aecm/echo_control_mobile.h"
#include "webrtc6/webrtc/modules/audio_processing/agc/legacy/gain_control.h"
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
#pragma GCC diagnostic ignored "-Watomic-implicit-seq-cst"
#pragma GCC diagnostic ignored "-Watomic-alignment"
#pragma GCC diagnostic ignored "-Wbad-function-cast"
#pragma GCC diagnostic ignored "-Wswitch-enum"
#pragma GCC diagnostic ignored "-Wvector-conversion"
#pragma GCC diagnostic ignored "-Wtautological-type-limit-compare"
#pragma GCC diagnostic ignored "-Wextra-semi-stmt"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wpedantic"
#pragma GCC diagnostic ignored "-Wextra"
#pragma GCC diagnostic ignored "-Wall"
#pragma GCC diagnostic ignored "-Wunused-macros"
#pragma GCC diagnostic ignored "-Wdeclaration-after-statement"
#pragma GCC diagnostic ignored "-Wcast-qual"
#include "miniaudio.h"
#pragma GCC diagnostic pop

/* How much of the far queue one capture call hands to the canceller at a time. */
#define FAR_TAKE_SAMPLES (CALL_DSP_BLOCK * 10)

struct CallDsp
{
    void *aecm;
    NsxHandle *nsx;
    void *agc;
    DenoiseState *rnnoise;
    /*
     * Three resamplers, each with one stream of its own. The microphone and the speaker reference used to
     * share one 48->16 kHz resampler: its filter carried the tail of one signal into the start of the other,
     * so the canceller saw the far end inside the microphone and the reference smeared with the microphone,
     * and the far end leaked into what was sent even with no acoustic path at all.
     */
    ma_resampler near_down;
    ma_resampler near_up;
    ma_resampler far_down;
    int near_down_ready;
    int near_up_ready;
    int far_down_ready;
    int16_t far_scratch[FAR_TAKE_SAMPLES];
};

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

    dsp->agc = WebRtcAgc_Create();
    int agc_ok = (dsp->agc != NULL) &&
                 (WebRtcAgc_Init(dsp->agc, 0, 255, kAgcModeAdaptiveDigital, CALL_DSP_SAMPLE_RATE) == 0);
    if (agc_ok)
    {
        WebRtcAgcConfig agc_config;
        agc_config.compressionGaindB = 10;
        agc_config.limiterEnable = 1;
        agc_config.targetLevelDbfs = 3;
        agc_ok = (WebRtcAgc_set_config(dsp->agc, agc_config) == 0);
    }

    dsp->rnnoise = rnnoise_create(NULL);

    if (!dsp->near_down_ready || !dsp->near_up_ready || !dsp->far_down_ready || !nsx_ok || !aecm_ok || !agc_ok ||
        (dsp->rnnoise == NULL))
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
    if (dsp->agc != NULL)
    {
        WebRtcAgc_Free(dsp->agc);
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
    free(dsp);
}

/*
 * Hands what the speaker played since the last recorded buffer to the canceller, 10 ms at a time, before the
 * microphone that may carry its echo. Any player buffer size works: the queue slices it. The old reference
 * was fed only when a player buffer was exactly 40 ms, so on devices whose buffer is 50 or 107 ms the
 * canceller ran with no reference at all, and the gain control behind it made the echo louder.
 */
static void feed_far_end(CallDsp *dsp, CallFarQueue *far, int aec)
{
    for (;;)
    {
        const size_t taken = call_far_queue_take(far, dsp->far_scratch, FAR_TAKE_SAMPLES, CALL_DSP_BLOCK);
        if (taken == 0)
        {
            return;
        }
        if (!aec)
        {
            continue;
        }
        for (size_t offset = 0; offset < taken; offset += CALL_DSP_BLOCK)
        {
            int16_t far16[CALL_DSP_BLOCK_16K];
            resample_block(&dsp->far_down, &dsp->far_scratch[offset], CALL_DSP_BLOCK, far16, CALL_DSP_BLOCK_16K);
            (void) WebRtcAecm_BufferFarend(dsp->aecm, far16, CALL_DSP_BLOCK_16K);
        }
    }
}

static void cancel_echo(CallDsp *dsp, int16_t *block, int aec_delay_ms)
{
    int16_t near16[CALL_DSP_BLOCK_16K];
    int16_t clean16[CALL_DSP_BLOCK_16K];
    int16_t out16[CALL_DSP_BLOCK_16K];
    resample_block(&dsp->near_down, block, CALL_DSP_BLOCK, near16, CALL_DSP_BLOCK_16K);
    const short *const nsx_in[] = {near16, NULL};
    short *const nsx_out[] = {clean16, NULL};
    WebRtcNsx_Process(dsp->nsx, nsx_in, 1, nsx_out);
    if (WebRtcAecm_Process(dsp->aecm, near16, clean16, out16, CALL_DSP_BLOCK_16K, (int16_t) aec_delay_ms) != 0)
    {
        memcpy(out16, clean16, sizeof(out16));
    }
    resample_block(&dsp->near_up, out16, CALL_DSP_BLOCK_16K, block, CALL_DSP_BLOCK);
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

/* The gain control as it has run: 48 kHz audio in 160-sample pieces, one band. */
static void control_gain(CallDsp *dsp, int16_t *block)
{
    for (size_t offset = 0; offset < CALL_DSP_BLOCK; offset += CALL_DSP_BLOCK_16K)
    {
        int16_t out[CALL_DSP_BLOCK_16K];
        const int16_t *in_bands[] = {&block[offset]};
        int16_t *out_bands[] = {out};
        int32_t out_mic_level = 0;
        uint8_t saturation_warning = 0;
        if (WebRtcAgc_Process(dsp->agc, in_bands, 1, CALL_DSP_BLOCK_16K, out_bands, 0, &out_mic_level, 0,
                              &saturation_warning) == 0)
        {
            memcpy(&block[offset], out, sizeof(out));
        }
    }
}

void call_dsp_process_capture(CallDsp *dsp, CallFarQueue *far, int16_t *pcm, size_t samples, int aec, int ns,
                              int agc, int aec_delay_ms)
{
    if ((dsp == NULL) || (pcm == NULL) || (samples == 0) || (samples % CALL_DSP_BLOCK != 0) ||
        (samples > CALL_DSP_MAX_CAPTURE))
    {
        return;
    }

    feed_far_end(dsp, far, aec);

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
    }
}
