/*
 * KHANDAQ (calls, 30.11): see call_audio_playout.h.
 */
#include "call_audio_playout.h"

#include <pthread.h>
#include <stdlib.h>
#include <string.h>

#define PLAYOUT_CAPACITY_MS 1000
#define PLAYOUT_TARGET_START_MS 60
#define PLAYOUT_TARGET_MIN_MS 40
#define PLAYOUT_TARGET_MAX_MS 200
#define PLAYOUT_TARGET_UP_MS 10
#define PLAYOUT_TARGET_DOWN_MS 10
#define PLAYOUT_CALM_MS 5000
/* the lowest fill is taken over this much pulled audio */
#define PLAYOUT_WINDOW_MS 500
/* cut only what is this far above the target */
#define PLAYOUT_TRIM_MARGIN_MS 20
/* at most this much is cut out of one pull, unless the audio there is quiet */
#define PLAYOUT_TRIM_STEP_MS 5
#define PLAYOUT_QUIET_CUT_MS 10
/* an excess this large (what arrives in one go after the network stalled) is skipped at once */
#define PLAYOUT_SKIP_MS 120
/* the mean square below which audio counts as quiet: -50 dBFS */
#define PLAYOUT_QUIET_ENERGY (32768.0f * 32768.0f * 1e-5f)
/* fade length for starts, stops and cuts: 2.5 ms */
#define PLAYOUT_FADE_DIVISOR 400
/* a stream with nothing new for this long while waiting to fill has stopped */
#define PLAYOUT_STALE_MS 200

typedef enum
{
    PLAYOUT_FILLING,
    PLAYOUT_PLAYING
} PlayoutState;

struct CallPlayout
{
    pthread_mutex_t lock;
    unsigned channels;
    size_t rate;
    size_t capacity;    /* frames */
    int16_t *ring;      /* capacity * channels samples */
    size_t read;        /* frame index */
    size_t fill;        /* frames */
    PlayoutState state;
    int fade_in;        /* the next audio handed out starts with a fade-in */
    size_t target;
    size_t target_min;
    size_t target_max;
    size_t target_up;
    size_t target_down;
    size_t calm_frames;     /* pulled since the last time it ran dry */
    size_t window_frames;   /* pulled in the current window */
    size_t window_min;      /* the lowest fill seen in it */
    size_t trim_pending;    /* frames still to be cut */
    size_t since_push;      /* frames pulled since the last push */
    size_t fade;
    int after_underrun;     /* it ran dry since the start: it goes on again with half the target */
    CallPlayoutStats stats;
};

static size_t ms_to_frames(const CallPlayout *p, size_t ms)
{
    return p->rate * ms / 1000;
}

CallPlayout *call_playout_create(unsigned sample_rate, unsigned channels)
{
    if ((sample_rate < 8000) || (sample_rate > 96000) || (channels < 1) || (channels > 2))
    {
        return NULL;
    }
    CallPlayout *p = (CallPlayout *) calloc(1, sizeof(CallPlayout));
    if (p == NULL)
    {
        return NULL;
    }
    p->channels = channels;
    p->rate = sample_rate;
    p->capacity = ms_to_frames(p, PLAYOUT_CAPACITY_MS);
    p->ring = (int16_t *) calloc(p->capacity * channels, sizeof(int16_t));
    if ((p->ring == NULL) || (pthread_mutex_init(&p->lock, NULL) != 0))
    {
        free(p->ring);
        free(p);
        return NULL;
    }
    p->target_min = ms_to_frames(p, PLAYOUT_TARGET_MIN_MS);
    p->target_max = ms_to_frames(p, PLAYOUT_TARGET_MAX_MS);
    p->target_up = ms_to_frames(p, PLAYOUT_TARGET_UP_MS);
    p->target_down = ms_to_frames(p, PLAYOUT_TARGET_DOWN_MS);
    p->fade = sample_rate / PLAYOUT_FADE_DIVISOR;
    p->stats.capacity_frames = p->capacity;
    p->state = PLAYOUT_FILLING;
    p->target = ms_to_frames(p, PLAYOUT_TARGET_START_MS);
    p->window_min = (size_t) -1;
    return p;
}

void call_playout_destroy(CallPlayout *p)
{
    if (p == NULL)
    {
        return;
    }
    pthread_mutex_destroy(&p->lock);
    free(p->ring);
    free(p);
}

static void reset_locked(CallPlayout *p)
{
    p->read = 0;
    p->fill = 0;
    p->state = PLAYOUT_FILLING;
    p->fade_in = 0;
    p->target = ms_to_frames(p, PLAYOUT_TARGET_START_MS);
    p->calm_frames = 0;
    p->window_frames = 0;
    p->window_min = (size_t) -1;
    p->trim_pending = 0;
    p->since_push = 0;
    p->after_underrun = 0;
}

void call_playout_reset(CallPlayout *p)
{
    if (p == NULL)
    {
        return;
    }
    pthread_mutex_lock(&p->lock);
    reset_locked(p);
    pthread_mutex_unlock(&p->lock);
}

/* Drops the oldest `frames` frames. */
static void discard_locked(CallPlayout *p, size_t frames)
{
    if (frames > p->fill)
    {
        frames = p->fill;
    }
    p->read = (p->read + frames) % p->capacity;
    p->fill -= frames;
}

void call_playout_push(CallPlayout *p, const int16_t *pcm, size_t frames)
{
    if ((p == NULL) || (pcm == NULL) || (frames == 0))
    {
        return;
    }
    pthread_mutex_lock(&p->lock);
    p->since_push = 0;
    if (frames > p->capacity)
    {
        p->stats.dropped_frames += frames - p->capacity;
        pcm += (frames - p->capacity) * p->channels;
        frames = p->capacity;
    }
    if (p->fill + frames > p->capacity)
    {
        const size_t drop = p->fill + frames - p->capacity;
        discard_locked(p, drop);
        p->stats.dropped_frames += drop;
        p->trim_pending = p->trim_pending > drop ? p->trim_pending - drop : 0;
    }
    size_t write = (p->read + p->fill) % p->capacity;
    size_t first = p->capacity - write;
    if (first > frames)
    {
        first = frames;
    }
    memcpy(&p->ring[write * p->channels], pcm, first * p->channels * sizeof(int16_t));
    memcpy(&p->ring[0], pcm + first * p->channels, (frames - first) * p->channels * sizeof(int16_t));
    p->fill += frames;
    pthread_mutex_unlock(&p->lock);
}

/* The sample `frame` frames after the read position, channel `ch`. */
static int16_t at_locked(const CallPlayout *p, size_t frame, unsigned ch)
{
    return p->ring[((p->read + frame) % p->capacity) * p->channels + ch];
}

/* Copies `frames` frames from the read position to out and consumes them. */
static void take_locked(CallPlayout *p, int16_t *out, size_t frames)
{
    size_t first = p->capacity - p->read;
    if (first > frames)
    {
        first = frames;
    }
    memcpy(out, &p->ring[p->read * p->channels], first * p->channels * sizeof(int16_t));
    memcpy(out + first * p->channels, &p->ring[0], (frames - first) * p->channels * sizeof(int16_t));
    discard_locked(p, frames);
}

static float mean_square_locked(const CallPlayout *p, size_t frames)
{
    float sum = 0.0f;
    for (size_t i = 0; i < frames; i++)
    {
        for (unsigned ch = 0; ch < p->channels; ch++)
        {
            const float v = at_locked(p, i, ch);
            sum += v * v;
        }
    }
    return sum / (float) (frames * p->channels);
}

/*
 * Cuts `cut` frames right after the read position: hands out `fade` frames that cross from the audio here
 * to the audio `cut` frames later, and goes on from there. Needs fill >= cut + fade.
 */
static void cut_locked(CallPlayout *p, int16_t *out, size_t cut)
{
    const size_t fade = p->fade;
    for (size_t i = 0; i < fade; i++)
    {
        const float w = (float) (i + 1) / (float) (fade + 1);
        for (unsigned ch = 0; ch < p->channels; ch++)
        {
            const float a = at_locked(p, i, ch);
            const float b = at_locked(p, cut + i, ch);
            out[i * p->channels + ch] = (int16_t) (a + (b - a) * w);
        }
    }
    discard_locked(p, cut + fade);
}

static void ramp(int16_t *pcm, size_t frames, unsigned channels, int up)
{
    for (size_t i = 0; i < frames; i++)
    {
        const float w = up ? (float) (i + 1) / (float) (frames + 1) : (float) (frames - i) / (float) (frames + 1);
        for (unsigned ch = 0; ch < channels; ch++)
        {
            pcm[i * channels + ch] = (int16_t) ((float) pcm[i * channels + ch] * w);
        }
    }
}

/* Keeps the target and the cuts in step with what the network has been doing. */
static void regulate_locked(CallPlayout *p, size_t frames)
{
    if (p->fill < p->window_min)
    {
        p->window_min = p->fill;
    }
    p->window_frames += frames;
    if (p->window_frames >= ms_to_frames(p, PLAYOUT_WINDOW_MS))
    {
        const size_t margin = ms_to_frames(p, PLAYOUT_TRIM_MARGIN_MS);
        if ((p->state == PLAYOUT_PLAYING) && (p->window_min != (size_t) -1) && (p->window_min > p->target + margin))
        {
            p->trim_pending = p->window_min - p->target;
        }
        p->window_frames = 0;
        p->window_min = (size_t) -1;
    }
    p->calm_frames += frames;
    if (p->calm_frames >= ms_to_frames(p, PLAYOUT_CALM_MS))
    {
        p->calm_frames = 0;
        p->target = p->target > p->target_min + p->target_down ? p->target - p->target_down : p->target_min;
    }
}

void call_playout_pull(CallPlayout *p, int16_t *out, size_t frames)
{
    if ((out == NULL) || (frames == 0))
    {
        return;
    }
    if (p == NULL)
    {
        memset(out, 0, frames * sizeof(int16_t));
        return;
    }
    pthread_mutex_lock(&p->lock);
    const size_t samples = frames * p->channels;
    p->stats.pulled_frames += frames;
    p->since_push += frames;
    regulate_locked(p, frames);

    /*
     * The first start waits for the whole target. After running dry it goes on with half of it: what was missing
     * is mostly lost audio rather than late audio, and waiting for the whole target turned every lost frame into
     * a longer silence (measured on the call model: delay p95 270 -> 240 ms with the same silence).
     */
    const size_t start_at = p->after_underrun ? p->target / 2 : p->target;
    if ((p->state == PLAYOUT_FILLING) && (p->fill >= start_at) && (p->fill > 0))
    {
        p->state = PLAYOUT_PLAYING;
        p->fade_in = 1;
    }
    if (p->state == PLAYOUT_FILLING)
    {
        if ((p->fill > 0) && (p->since_push >= ms_to_frames(p, PLAYOUT_STALE_MS)))
        {
            p->stats.flushed_frames += p->fill;
            discard_locked(p, p->fill);
        }
        memset(out, 0, samples * sizeof(int16_t));
        p->stats.silent_frames += frames;
        pthread_mutex_unlock(&p->lock);
        return;
    }

    size_t produced = 0;
    if ((p->trim_pending > 0) && (p->fill >= frames + p->fade + 1))
    {
        size_t cut = ms_to_frames(p, PLAYOUT_TRIM_STEP_MS);
        const size_t quiet_cut = ms_to_frames(p, PLAYOUT_QUIET_CUT_MS);
        if (p->trim_pending >= ms_to_frames(p, PLAYOUT_SKIP_MS))
        {
            cut = p->trim_pending;
        }
        else if ((p->trim_pending >= quiet_cut) && (p->fill >= quiet_cut + frames + p->fade) &&
                 (mean_square_locked(p, quiet_cut + p->fade) < PLAYOUT_QUIET_ENERGY))
        {
            cut = quiet_cut;
        }
        if (cut > p->trim_pending)
        {
            cut = p->trim_pending;
        }
        if (p->fill >= cut + frames + p->fade)
        {
            cut_locked(p, out, cut);
            p->trim_pending -= cut;
            p->stats.trimmed_frames += cut;
            produced = p->fade;
        }
    }

    size_t take = frames - produced;
    if (take > p->fill)
    {
        take = p->fill;
    }
    take_locked(p, out + produced * p->channels, take);
    if (p->fade_in)
    {
        ramp(out, produced + take < p->fade ? produced + take : p->fade, p->channels, 1);
        p->fade_in = 0;
    }
    produced += take;

    if ((produced < frames) || (p->fill == 0))
    {
        /*
         * Ran dry, or will at the next pull unless audio arrives within these 10 ms: fade out what there was,
         * silence for the rest, and fill up again before going on.
         */
        const size_t tail = produced < p->fade ? produced : p->fade;
        ramp(out + (produced - tail) * p->channels, tail, p->channels, 0);
        memset(out + produced * p->channels, 0, (frames - produced) * p->channels * sizeof(int16_t));
        p->stats.silent_frames += frames - produced;
        p->stats.underruns++;
        p->after_underrun = 1;
        p->state = PLAYOUT_FILLING;
        p->trim_pending = 0;
        p->calm_frames = 0;
        p->target = p->target + p->target_up < p->target_max ? p->target + p->target_up : p->target_max;
    }
    pthread_mutex_unlock(&p->lock);
}

void call_playout_get_stats(CallPlayout *p, CallPlayoutStats *stats)
{
    if ((p == NULL) || (stats == NULL))
    {
        return;
    }
    pthread_mutex_lock(&p->lock);
    *stats = p->stats;
    stats->fill_frames = p->fill;
    stats->target_frames = p->target;
    pthread_mutex_unlock(&p->lock);
}
