/*
 * KHANDAQ (calls, 30.11): drives the Android call's sound processing, the REAL
 * khandaq-android-trifa/.../native-audio-jni/src/main/cpp/call_audio_dsp.c linked as is, through recorded-buffer
 * and played-buffer timelines like a phone's, with a modelled echo path. Built and run by
 * scripts/check-android-call-audio.py; exits 1 on any failed expectation.
 *
 * No files and no randomness from outside: every signal is synthesised from fixed seeds, so a number that
 * moves is the code that moved.
 */
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "call_audio_dsp.h"
#include "call_audio_playout.h"

/*
 * The call's receive ring in khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c, its functions taken out of
 * that file by check-android-call-audio.py (jni_pipe_extract.c) and built as they are.
 */
extern int16_t *global_group_audio_peerbuffers_buffer;
extern size_t *global_group_audio_peerbuffers_buffer_start_pos;
extern size_t *global_group_audio_peerbuffers_buffer_end_pos;
extern const size_t jni_pipe_capacity_samples;
uint32_t videocall_audio_get_samples_in_buffer(void);
uint32_t videocall_audio_any_have_sample_count_in_buffer_count(uint32_t sample_count);
void videocall_audio_add_buffer(const int16_t *pcm, uint32_t num_samples);
void videocall_audio_read_buffer(uint32_t num_samples, int16_t *ret_buffer);

#define RATE 48000
/* the recorder delivers 40 ms */
#define REC_FRAME 1920
#define BLOCK 480

static int failures;

#define EXPECT(cond, ...)                                                                                          \
    do                                                                                                             \
    {                                                                                                              \
        if (!(cond))                                                                                               \
        {                                                                                                          \
            failures++;                                                                                            \
            printf("FAIL %s:%d: ", __FILE__, __LINE__);                                                            \
            printf(__VA_ARGS__);                                                                                   \
            printf("\n");                                                                                          \
        }                                                                                                          \
    } while (0)

static uint32_t rng_state;

static double rng_uniform(void)
{
    rng_state = rng_state * 1664525u + 1013904223u;
    return ((rng_state >> 8) / 16777216.0) * 2.0 - 1.0;
}

static int16_t clip16(double v)
{
    if (v > 32767.0)
    {
        return 32767;
    }
    if (v < -32768.0)
    {
        return -32768;
    }
    return (int16_t) lrint(v);
}

/*
 * Speech-like: syllables of 120-320 ms with 60-260 ms between them, each a gliding 90-230 Hz voice with
 * harmonics up to 6 kHz falling at 1/k, plus breath noise, under a smooth envelope. Active level about
 * rms_dbfs.
 */
static void make_speech(int16_t *out, size_t n, uint32_t seed, double rms_dbfs)
{
    rng_state = seed;
    const double amp = 32768.0 * pow(10.0, rms_dbfs / 20.0) * 1.9;
    size_t i = 0;
    double phase[64] = {0};
    double noise_lp = 0.0;
    while (i < n)
    {
        const size_t gap = (size_t) ((0.16 + 0.10 * rng_uniform()) * RATE);
        for (size_t k = 0; k < gap && i < n; k++, i++)
        {
            out[i] = 0;
        }
        const size_t len = (size_t) ((0.22 + 0.10 * rng_uniform()) * RATE);
        const double f0_start = 160.0 + 70.0 * rng_uniform();
        const double f0_end = f0_start * (1.0 + 0.25 * rng_uniform());
        const double level = 0.6 + 0.4 * fabs(rng_uniform());
        for (size_t k = 0; k < len && i < n; k++, i++)
        {
            const double t = (double) k / (double) len;
            const double env = sin(M_PI * t) * level;
            const double f0 = f0_start + (f0_end - f0_start) * t;
            double v = 0.0;
            for (int h = 1; h < 64 && f0 * h < 6000.0; h++)
            {
                phase[h] += 2.0 * M_PI * f0 * h / RATE;
                if (phase[h] > 2.0 * M_PI)
                {
                    phase[h] -= 2.0 * M_PI;
                }
                v += sin(phase[h]) / h;
            }
            noise_lp += 0.3 * (rng_uniform() - noise_lp);
            v = 0.45 * v + 0.25 * noise_lp;
            out[i] = clip16(amp * env * v);
        }
    }
}

static double energy(const int16_t *x, size_t n)
{
    double sum = 0.0;
    for (size_t i = 0; i < n; i++)
    {
        sum += (double) x[i] * (double) x[i];
    }
    return sum;
}

static double rms_dbfs(const int16_t *x, size_t n)
{
    return 10.0 * log10(energy(x, n) / ((double) n * 32768.0 * 32768.0) + 1e-20);
}

/* ---- the far queue ---- */

static void test_far_queue(void)
{
    static CallFarQueue queue;
    call_far_queue_init(&queue);
    static int16_t in[CALL_FAR_QUEUE_SAMPLES * 2];
    static int16_t out[CALL_FAR_QUEUE_SAMPLES * 2];
    for (size_t i = 0; i < sizeof(in) / sizeof(in[0]); i++)
    {
        in[i] = (int16_t) (i * 7 + 3);
    }

    /* any push size; taken in whole 10 ms blocks, in order, the remainder kept for the next take */
    call_far_queue_push(&queue, in, 1000);
    call_far_queue_push(&queue, in + 1000, 700);
    size_t got = call_far_queue_take(&queue, out, 4800, BLOCK);
    EXPECT(got == 1440, "take of 1700 queued samples in 480s returned %zu, expected 1440", got);
    EXPECT(memcmp(out, in, 1440 * sizeof(int16_t)) == 0, "the far queue changed the order of samples");
    call_far_queue_push(&queue, in + 1700, 220);
    got = call_far_queue_take(&queue, out, 4800, BLOCK);
    EXPECT(got == 480 && memcmp(out, in + 1440, 480 * sizeof(int16_t)) == 0,
           "the remainder of a push was not handed on with the next one (got %zu)", got);

    /* against a model, through many wrap-arounds of the ring */
    call_far_queue_clear(&queue);
    size_t produced = 0;
    size_t consumed = 0;
    rng_state = 99u;
    int mismatches = 0;
    for (int round = 0; round < 4000; round++)
    {
        const size_t push = (size_t) (1 + (rng_uniform() + 1.0) * 1400.0);
        if (produced + push > sizeof(in) / sizeof(in[0]))
        {
            produced = consumed = 0;
            call_far_queue_clear(&queue);
        }
        call_far_queue_push(&queue, in + produced, push);
        produced += push;
        got = call_far_queue_take(&queue, out, 4800, BLOCK);
        if ((got % BLOCK != 0) || memcmp(out, in + consumed, got * sizeof(int16_t)) != 0)
        {
            mismatches++;
        }
        consumed += got;
    }
    EXPECT(mismatches == 0, "%d takes from the far queue did not match the pushed stream", mismatches);

    /* overflow: the oldest go, the newest are kept in order, and the loss is counted */
    call_far_queue_clear(&queue);
    const uint64_t dropped_before = queue.dropped;
    call_far_queue_push(&queue, in, CALL_FAR_QUEUE_SAMPLES + 1000);
    EXPECT(queue.dropped - dropped_before == 1000, "an overflowing push dropped %llu samples, expected 1000",
           (unsigned long long) (queue.dropped - dropped_before));
    got = call_far_queue_take(&queue, out, CALL_FAR_QUEUE_SAMPLES, 1);
    EXPECT(got == CALL_FAR_QUEUE_SAMPLES && memcmp(out, in + 1000, got * sizeof(int16_t)) == 0,
           "after an overflow the far queue did not hold the newest samples in order");
    /* the same when the queue was nearly full and a normal push runs it over */
    call_far_queue_push(&queue, in, CALL_FAR_QUEUE_SAMPLES - 100);
    call_far_queue_push(&queue, in + CALL_FAR_QUEUE_SAMPLES - 100, 1000);
    EXPECT(queue.dropped - dropped_before == 1900, "a push into a nearly full queue dropped %llu in all, expected 1900",
           (unsigned long long) (queue.dropped - dropped_before));
    got = call_far_queue_take(&queue, out, CALL_FAR_QUEUE_SAMPLES, 1);
    EXPECT(got == CALL_FAR_QUEUE_SAMPLES && memcmp(out, in + 900, got * sizeof(int16_t)) == 0,
           "a push into a nearly full queue did not keep the newest samples in order");
    call_far_queue_destroy(&queue);
    printf("far queue: any push size, whole 10 ms takes, order kept through wrap-around, overflow drops oldest\n");
}

/* ---- a call: the speaker plays, the microphone hears it back ---- */

typedef struct
{
    size_t play_buffer;     /* samples the player takes per buffer */
    int play_gain;          /* the earpiece's x2 */
    double echo_delay_ms;   /* speaker to microphone */
    double echo_gain_db;    /* at the main tap */
    int aec, ns, agc;
    int far_silent;         /* the speaker plays digital silence */
    int near_seed;          /* 0: the talker at the phone is silent */
    double mic_noise_dbfs;  /* 0: a digitally silent microphone */
} CallCase;

typedef struct
{
    double erle_db;         /* echo at the microphone over what is sent, where there is echo */
    double out_rms_dbfs;
    double near_ratio_db;   /* what is sent over the talker's own speech, for a case without echo */
} CallResult;

#define CALL_SECONDS 12
#define CALL_SAMPLES (RATE * CALL_SECONDS)

static CallResult run_call(const CallCase *c)
{
    static int16_t far[CALL_SAMPLES];
    static int16_t played[CALL_SAMPLES + RATE];
    static int16_t near[CALL_SAMPLES];
    static int16_t echo[CALL_SAMPLES];
    static int16_t sent[CALL_SAMPLES];
    static CallFarQueue queue;
    CallResult result = {0, 0, 0};

    if (c->far_silent)
    {
        memset(far, 0, sizeof(far));
    }
    else
    {
        make_speech(far, CALL_SAMPLES, 4242u, -20.0);
    }
    if (c->near_seed != 0)
    {
        make_speech(near, CALL_SAMPLES, (uint32_t) c->near_seed, -26.0);
    }
    else
    {
        memset(near, 0, sizeof(near));
    }

    CallDsp *dsp = call_dsp_create();
    EXPECT(dsp != NULL, "call_dsp_create failed");
    if (dsp == NULL)
    {
        return result;
    }
    call_far_queue_init(&queue);

    const long delay = (long) (c->echo_delay_ms * RATE / 1000.0);
    const double g = pow(10.0, c->echo_gain_db / 20.0);
    const double noise = 32768.0 * pow(10.0, c->mic_noise_dbfs / 20.0) * sqrt(3.0);
    long played_until = 0;
    rng_state = 777u;
    for (long frame = 0; frame + REC_FRAME <= CALL_SAMPLES; frame += REC_FRAME)
    {
        /* every player buffer that has started by now has been handed to the speaker */
        while (played_until <= frame)
        {
            int16_t *chunk = &played[played_until];
            for (size_t i = 0; i < c->play_buffer; i++)
            {
                const long at = played_until + (long) i;
                const int32_t v = (at < CALL_SAMPLES ? far[at] : 0) * c->play_gain;
                chunk[i] = clip16(v);
            }
            if (c->aec)
            {
                call_far_queue_push(&queue, chunk, c->play_buffer);
            }
            played_until += (long) c->play_buffer;
        }
        int16_t mic[REC_FRAME];
        for (long i = 0; i < REC_FRAME; i++)
        {
            const long at = frame + i;
            double e = 0.0;
            const long taps[3] = {0, 37, 151};
            const double tap_gain[3] = {1.0, 0.45, -0.25};
            for (int t = 0; t < 3; t++)
            {
                const long src = at - delay - taps[t];
                if (src >= 0 && src < played_until)
                {
                    e += tap_gain[t] * played[src];
                }
            }
            e *= g;
            echo[at] = clip16(e);
            mic[i] = clip16(near[at] + e + (c->mic_noise_dbfs < 0.0 ? noise * rng_uniform() : 0.0));
        }
        call_dsp_process_capture(dsp, &queue, mic, REC_FRAME, c->aec, c->ns, c->agc, 80);
        memcpy(&sent[frame], mic, sizeof(mic));
    }
    call_dsp_destroy(dsp);
    call_far_queue_destroy(&queue);

    /* the last 6 s: the canceller has converged */
    const size_t from = (size_t) RATE * 6;
    double echo_energy = 0.0;
    double residue = 0.0;
    for (size_t b = from; b + BLOCK <= CALL_SAMPLES; b += BLOCK)
    {
        const double eb = energy(&echo[b], BLOCK);
        if (eb / (BLOCK * 32768.0 * 32768.0) > 1e-5) /* echo above -50 dBFS */
        {
            echo_energy += eb;
            residue += energy(&sent[b], BLOCK);
        }
    }
    result.erle_db = 10.0 * log10((echo_energy + 1e-9) / (residue + 1e-9));
    result.out_rms_dbfs = rms_dbfs(&sent[from], CALL_SAMPLES - from);
    if (c->near_seed != 0)
    {
        result.near_ratio_db = 10.0 * log10((energy(&sent[from], CALL_SAMPLES - from) + 1e-9) /
                                            (energy(&near[from], CALL_SAMPLES - from) + 1e-9));
    }
    return result;
}

static void test_echo_any_player_buffer(void)
{
    /* 20 ms, 40 ms (what the reference used to need), 50 ms and 106.7 ms player buffers */
    const size_t buffers[] = {960, 1920, 2400, 5120};
    for (size_t k = 0; k < sizeof(buffers) / sizeof(buffers[0]); k++)
    {
        CallCase c = {buffers[k], 1, 100.0, -9.0, 1, 0, 0, 0, 0, -75.0};
        const CallResult canceller = run_call(&c);
        c.ns = 1;
        c.agc = 1;
        const CallResult chain = run_call(&c);
        printf("echo, player buffer %4zu samples (%5.1f ms): ERLE canceller %6.2f dB, whole chain %6.2f dB\n",
               buffers[k], buffers[k] * 1000.0 / RATE, canceller.erle_db, chain.erle_db);
        EXPECT(canceller.erle_db >= 15.0,
               "player buffer %zu: the canceller took only %.2f dB of echo off (needs >= 15): it is not getting "
               "the speaker's signal as its reference",
               buffers[k], canceller.erle_db);
    }
}

static void test_far_end_does_not_leak_into_the_microphone(void)
{
    /*
     * No acoustic path, a digitally silent microphone. What is still sent while the far end talks is the
     * canceller's comfort noise (about -84 dBFS here; with cngMode off it is exactly zero). The far end
     * carried over through a resampler shared by the microphone and the reference came out at about
     * -62 dBFS on top of it.
     */
    CallCase c = {1920, 1, 100.0, -200.0, 1, 0, 0, 0, 0, 0.0};
    const CallResult leak = run_call(&c);
    c.far_silent = 1;
    const CallResult quiet = run_call(&c);
    printf("no acoustic path, silent microphone: sent %.2f dBFS with the far end talking, %.2f dBFS without\n",
           leak.out_rms_dbfs, quiet.out_rms_dbfs);
    EXPECT(leak.out_rms_dbfs < -75.0,
           "with no acoustic path the far end still reached what is sent at %.2f dBFS (must be < -75): the "
           "microphone and the reference share processing state",
           leak.out_rms_dbfs);
    EXPECT(quiet.out_rms_dbfs < -150.0, "a silent call sent %.2f dBFS", quiet.out_rms_dbfs);
}

static void test_the_talker_is_not_cancelled(void)
{
    /* no far end: the canceller must leave the talker's own speech where it was */
    CallCase c = {1920, 1, 100.0, -200.0, 1, 0, 0, 1, 1234, -75.0};
    const CallResult r = run_call(&c);
    printf("talker alone through the canceller: sent/spoken %.2f dB\n", r.near_ratio_db);
    EXPECT(fabs(r.near_ratio_db) < 3.0, "the canceller changed the talker's level by %.2f dB with no far end",
           r.near_ratio_db);
}

/* ---- playback: what arrives, the buffer, and what the speaker pulls ---- */

/* 10 ms at 48 kHz: what the player pulls each time a buffer has played */
#define PULL 480

/* a sample value that tells where in the stream it came from */
static int16_t stream_value(size_t index)
{
    return (int16_t) ((int) (index % 30000) - 15000);
}

static void stream_chunk(int16_t *out, size_t from, size_t frames)
{
    for (size_t i = 0; i < frames; i++)
    {
        out[i] = stream_value(from + i);
    }
}

static void test_playout_fills_then_plays_in_order(void)
{
    CallPlayout *p = call_playout_create(48000, 1);
    EXPECT(p != NULL, "call_playout_create(48000, 1) failed");
    if (p == NULL)
    {
        return;
    }
    /* a sender of 20 ms frames, one every second pull */
    int16_t in[960];
    int16_t out[PULL];
    size_t pushed = 0;
    size_t expected = 0;
    size_t silent_pulls = 0;
    int mismatches = 0;
    int started = 0;
    for (int pull = 0; pull < 500; pull++)
    {
        if ((pull % 2) == 0)
        {
            stream_chunk(in, pushed, 960);
            call_playout_push(p, in, 960);
            pushed += 960;
        }
        call_playout_pull(p, out, PULL);
        int silent = 1;
        for (size_t i = 0; i < PULL; i++)
        {
            silent = silent && (out[i] == 0);
        }
        if (!started && silent)
        {
            silent_pulls++;
            continue;
        }
        for (size_t i = 0; i < PULL; i++)
        {
            const int16_t want = stream_value(expected + i);
            /* the first 2.5 ms fade in */
            const int ok = (!started && i < 120) ? (abs(out[i]) <= abs(want)) : (out[i] == want);
            mismatches += !ok;
        }
        expected += PULL;
        started = 1;
    }
    CallPlayoutStats st;
    call_playout_get_stats(p, &st);
    printf("playout, 20 ms frames: %zu ms of silence while 60 ms fill, then %zu ms in order; underruns %llu, cut %llu\n",
           silent_pulls * 10, expected / 48, (unsigned long long) st.underruns,
           (unsigned long long) st.trimmed_frames);
    EXPECT(silent_pulls == 4, "playback started after %zu silent pulls, expected 4 (60 ms buffered)", silent_pulls);
    EXPECT(mismatches == 0, "%d samples were not the arriving audio in order", mismatches);
    EXPECT(st.underruns == 0 && st.trimmed_frames == 0 && st.dropped_frames == 0,
           "a steady stream ran dry %llu times, was cut by %llu and dropped %llu frames",
           (unsigned long long) st.underruns, (unsigned long long) st.trimmed_frames,
           (unsigned long long) st.dropped_frames);
    call_playout_destroy(p);
}

static void test_playout_runs_dry_into_silence_never_old_audio(void)
{
    CallPlayout *p = call_playout_create(48000, 1);
    if (p == NULL)
    {
        failures++;
        return;
    }
    static int16_t in[48000];
    int16_t out[PULL];
    /* 105 ms, then nothing: the eleventh pull finds only half of what it needs */
    stream_chunk(in, 0, 5040);
    call_playout_push(p, in, 5040);
    size_t played = 0;
    int nonzero_after_end = 0;
    int faded = 1;
    for (int pull = 0; pull < 100; pull++)
    {
        /* whatever the caller's buffer held before must not come out */
        for (size_t i = 0; i < PULL; i++)
        {
            out[i] = 0x4444;
        }
        call_playout_pull(p, out, PULL);
        for (size_t i = 0; i < PULL; i++, played++)
        {
            if (played >= 5040)
            {
                nonzero_after_end += (out[i] != 0);
            }
            else if (played >= 5040 - 120)
            {
                faded = faded && (abs(out[i]) <= abs(stream_value(played)));
            }
        }
    }
    CallPlayoutStats st;
    call_playout_get_stats(p, &st);
    EXPECT(nonzero_after_end == 0, "after the audio ran out %d samples were not silence", nonzero_after_end);
    EXPECT(faded, "the last 2.5 ms before running dry were not faded out");
    EXPECT(st.underruns == 1, "running out once counted %llu underruns", (unsigned long long) st.underruns);
    EXPECT(st.target_frames == 48 * 70, "after running dry the target is %zu frames, expected 70 ms",
           st.target_frames);

    /* new audio: waits for half the new target, then plays the NEW audio */
    stream_chunk(in, 20000, 9600);
    size_t pushed = 0;
    int first_audio_pull = -1;
    int old_audio = 0;
    for (int pull = 0; pull < 20; pull++)
    {
        call_playout_push(p, in + pushed, PULL);
        pushed += PULL;
        call_playout_pull(p, out, PULL);
        for (size_t i = 0; i < PULL; i++)
        {
            if (out[i] != 0 && first_audio_pull < 0)
            {
                first_audio_pull = pull;
            }
        }
        if (first_audio_pull >= 0)
        {
            for (size_t i = 120; i < PULL; i++)
            {
                const size_t index = 20000 + (size_t) (pull - first_audio_pull) * PULL + i;
                old_audio += (out[i] != stream_value(index));
            }
        }
    }
    printf("playout, ran dry: silence after a 2.5 ms fade, target 60 -> 70 ms, resumed after %d ms with new audio\n",
           (first_audio_pull + 1) * 10);
    EXPECT(first_audio_pull == 3, "resumed at pull %d, expected 3 (40 ms buffered: half the target)", first_audio_pull);
    EXPECT(old_audio == 0, "%d samples after resuming were not the new audio in order", old_audio);
    call_playout_destroy(p);
}

static void test_playout_throws_away_leftovers_of_a_stopped_stream(void)
{
    CallPlayout *p = call_playout_create(48000, 1);
    if (p == NULL)
    {
        failures++;
        return;
    }
    int16_t in[4800];
    int16_t out[PULL];
    stream_chunk(in, 0, 1440);
    call_playout_push(p, in, 1440); /* 30 ms: too little to start, and then the stream stops */
    for (int pull = 0; pull < 30; pull++)
    {
        call_playout_pull(p, out, PULL);
    }
    CallPlayoutStats st;
    call_playout_get_stats(p, &st);
    EXPECT(st.flushed_frames == 1440, "leftovers of a stopped stream: %llu frames thrown away, expected 1440",
           (unsigned long long) st.flushed_frames);
    stream_chunk(in, 10000, 4800);
    call_playout_push(p, in, 4800);
    call_playout_pull(p, out, PULL);
    int old = 0;
    for (size_t i = 120; i < PULL; i++)
    {
        old += (out[i] != stream_value(10000 + i));
    }
    EXPECT(old == 0, "the leftovers of the stopped stream were played before the new audio");
    call_playout_destroy(p);
}

static void test_playout_is_bounded_and_drops_only_the_oldest(void)
{
    CallPlayout *p = call_playout_create(48000, 1);
    if (p == NULL)
    {
        failures++;
        return;
    }
    static int16_t in[48000 * 3];
    int16_t out[PULL];
    stream_chunk(in, 0, 48000 * 3);
    call_playout_push(p, in, 48000 * 2);
    call_playout_push(p, in + 48000 * 2, 48000); /* 3 s in all */
    CallPlayoutStats st;
    call_playout_get_stats(p, &st);
    EXPECT(st.fill_frames <= st.capacity_frames && st.capacity_frames <= 48000,
           "the playout holds %zu frames (capacity %zu): it is not bounded", st.fill_frames, st.capacity_frames);
    EXPECT(st.dropped_frames == 48000 * 3 - st.capacity_frames, "3 s pushed into %zu frames dropped %llu",
           st.capacity_frames, (unsigned long long) st.dropped_frames);
    call_playout_pull(p, out, PULL);
    int wrong = 0;
    const size_t first = 48000 * 3 - st.capacity_frames;
    for (size_t i = 120; i < PULL; i++)
    {
        wrong += (out[i] != stream_value(first + i));
    }
    EXPECT(wrong == 0, "after an overflow the playout did not go on with the oldest audio it kept");
    printf("playout, 3 s pushed at once: holds %zu ms, dropped the oldest %llu ms, plays on from there\n",
           st.capacity_frames / 48, (unsigned long long) st.dropped_frames / 48);
    call_playout_destroy(p);
}

/*
 * A call's arrival pattern against a speaker pulling 10 ms every 10 ms: sender frames of frame_ms with
 * Gaussian network jitter, a stall now and then, and the sender's clock `drift` faster (0.005 = 0.5 %).
 */
typedef struct
{
    double delay_p50_ms, delay_p95_ms, delay_max_ms;
    double silence_pct;
    CallPlayoutStats stats;
} PlayoutRun;

static int compare_double(const void *a, const void *b)
{
    const double x = *(const double *) a;
    const double y = *(const double *) b;
    return (x > y) - (x < y);
}

static PlayoutRun run_network(double frame_ms, double jitter_ms, double drift, int seconds, uint32_t seed,
                              size_t backlog_frames)
{
    PlayoutRun r;
    memset(&r, 0, sizeof(r));
    CallPlayout *p = call_playout_create(48000, 1);
    if (p == NULL)
    {
        failures++;
        return r;
    }
    rng_state = seed;
    const size_t frame = (size_t) (frame_ms * 48.0);
    static int16_t in[48000];
    static int16_t backlog[48000];
    int16_t out[PULL];
    stream_chunk(in, 0, frame);
    const int pulls = seconds * 100;
    static double delays[100 * 600];
    int n_delays = 0;
    double next_send = 0.0;
    double next_arrival = 60.0;
    double last_arrival = 0.0;
    if (backlog_frames > 0)
    {
        call_playout_push(p, backlog, backlog_frames);
    }
    for (int pull = 0; pull < pulls; pull++)
    {
        const double now = pull * 10.0;
        while (next_arrival <= now)
        {
            call_playout_push(p, in, frame);
            next_send += frame_ms / (1.0 + drift);
            /* jitter, but never reordered: a frame arrives no earlier than the one before */
            double a = next_send + 60.0 + jitter_ms * (rng_uniform() + rng_uniform() + rng_uniform()) / 1.5;
            /* a 300 ms stall every 20 s */
            if (fmod(next_send, 20000.0) < 300.0)
            {
                a += 300.0 - fmod(next_send, 20000.0);
            }
            next_arrival = a > last_arrival ? a : last_arrival;
            last_arrival = next_arrival;
        }
        CallPlayoutStats st;
        call_playout_get_stats(p, &st);
        if (pull >= 500 && n_delays < (int) (sizeof(delays) / sizeof(delays[0])))
        {
            delays[n_delays++] = st.fill_frames / 48.0;
        }
        call_playout_pull(p, out, PULL);
    }
    call_playout_get_stats(p, &r.stats);
    qsort(delays, (size_t) n_delays, sizeof(double), compare_double);
    if (n_delays > 0)
    {
        r.delay_p50_ms = delays[n_delays / 2];
        r.delay_p95_ms = delays[(int) (0.95 * (n_delays - 1))];
        r.delay_max_ms = delays[n_delays - 1];
    }
    r.silence_pct = 100.0 * (double) r.stats.silent_frames / (double) (r.stats.pulled_frames + 1);
    call_playout_destroy(p);
    return r;
}

static void test_playout_follows_the_network(void)
{
    const double frames[] = {20.0, 40.0, 60.0};
    for (size_t k = 0; k < 3; k++)
    {
        const PlayoutRun r = run_network(frames[k], 20.0, 0.0, 120, 11u + (uint32_t) k, 0);
        printf("playout, %2.0f ms frames, jitter 20 ms, 300 ms stall every 20 s: delay p50 %.0f / p95 %.0f / max "
               "%.0f ms, silence %.2f %%, underruns %llu, cut %llu ms, dropped %llu\n",
               frames[k], r.delay_p50_ms, r.delay_p95_ms, r.delay_max_ms, r.silence_pct,
               (unsigned long long) r.stats.underruns, (unsigned long long) r.stats.trimmed_frames / 48,
               (unsigned long long) r.stats.dropped_frames);
        EXPECT(r.stats.dropped_frames == 0, "%.0f ms frames: %llu frames dropped", frames[k],
               (unsigned long long) r.stats.dropped_frames);
        EXPECT(r.delay_p95_ms <= 250.0, "%.0f ms frames: delay p95 %.0f ms", frames[k], r.delay_p95_ms);
        /* the stalls alone are 1.5 % of the time */
        EXPECT(r.silence_pct < 4.0, "%.0f ms frames: %.2f %% silence", frames[k], r.silence_pct);
    }
    /* the sender's clock 0.5 % fast: the delay must not grow without end */
    const PlayoutRun fast = run_network(20.0, 5.0, 0.005, 120, 21u, 0);
    printf("playout, sender 0.5 %% fast for 120 s: delay p95 %.0f / max %.0f ms, cut %llu ms\n", fast.delay_p95_ms,
           fast.delay_max_ms, (unsigned long long) fast.stats.trimmed_frames / 48);
    EXPECT(fast.delay_max_ms < 400.0 && fast.stats.dropped_frames == 0,
           "a fast sender pushed the delay to %.0f ms (dropped %llu)", fast.delay_max_ms,
           (unsigned long long) fast.stats.dropped_frames);
    /* half a second of backlog at once: brought back down by cutting, not by dropping it all */
    const PlayoutRun backlog = run_network(20.0, 5.0, 0.0, 30, 31u, 24000);
    printf("playout, 500 ms backlog: delay p95 %.0f ms after the first 5 s, cut %llu ms, underruns %llu\n",
           backlog.delay_p95_ms, (unsigned long long) backlog.stats.trimmed_frames / 48,
           (unsigned long long) backlog.stats.underruns);
    EXPECT(backlog.delay_p95_ms < 150.0, "a 500 ms backlog still held the delay at %.0f ms", backlog.delay_p95_ms);
}

static void test_playout_keeps_stereo_frames_whole(void)
{
    CallPlayout *p = call_playout_create(48000, 2);
    if (p == NULL)
    {
        failures++;
        return;
    }
    int16_t in[960 * 2];
    int16_t out[PULL * 2];
    int broken = 0;
    size_t n = 0;
    for (int pull = 0; pull < 300; pull++)
    {
        if ((pull % 2) == 0)
        {
            for (size_t i = 0; i < 960; i++, n++)
            {
                in[2 * i] = stream_value(n);
                in[2 * i + 1] = (int16_t) -stream_value(n);
            }
            call_playout_push(p, in, 960);
        }
        call_playout_pull(p, out, PULL);
        for (size_t i = 0; i < PULL; i++)
        {
            broken += (out[2 * i] != -out[2 * i + 1]) && (out[2 * i] != -32768);
        }
    }
    EXPECT(broken == 0, "%d stereo frames came out with their channels apart", broken);
    call_playout_destroy(p);
}

/* ---- the JNI ring the call's pump reads from ---- */

static void jni_pipe_setup(void)
{
    free(global_group_audio_peerbuffers_buffer);
    free(global_group_audio_peerbuffers_buffer_start_pos);
    free(global_group_audio_peerbuffers_buffer_end_pos);
    global_group_audio_peerbuffers_buffer = (int16_t *) calloc(jni_pipe_capacity_samples, sizeof(int16_t));
    global_group_audio_peerbuffers_buffer_start_pos = (size_t *) calloc(1, sizeof(size_t));
    global_group_audio_peerbuffers_buffer_end_pos = (size_t *) calloc(1, sizeof(size_t));
}

static void test_jni_ring(void)
{
    static int16_t in[48000];
    static int16_t out[48000];
    stream_chunk(in, 0, 48000);

    /* ready only when the whole request is there */
    jni_pipe_setup();
    videocall_audio_add_buffer(in, 120);
    EXPECT(videocall_audio_get_samples_in_buffer() == 120, "120 samples buffered counted as %u",
           videocall_audio_get_samples_in_buffer());
    EXPECT(videocall_audio_any_have_sample_count_in_buffer_count(480) == 0,
           "a 10 ms read counted as ready with a quarter of it buffered");
    videocall_audio_add_buffer(in + 120, 360);
    EXPECT(videocall_audio_any_have_sample_count_in_buffer_count(480) == 1, "a full 10 ms did not count as ready");

    /* what is not there reads as silence, not as what the buffer held */
    jni_pipe_setup();
    for (size_t i = 0; i < 480; i++)
    {
        out[i] = 0x1234;
    }
    videocall_audio_add_buffer(in, 200);
    videocall_audio_read_buffer(480, out);
    int stale = 0;
    for (size_t i = 0; i < 480; i++)
    {
        stale += (i < 200) ? (out[i] != in[i]) : (out[i] != 0);
    }
    EXPECT(stale == 0, "a short read left %d samples of what the buffer held before", stale);

    /* a frame that does not fit drops the oldest audio, not everything */
    jni_pipe_setup();
    const size_t cap = jni_pipe_capacity_samples;
    static int16_t big[48000 * 2];
    stream_chunk(big, 0, cap + 1920);
    videocall_audio_add_buffer(big, (uint32_t) (cap - 2000));
    videocall_audio_add_buffer(big + cap - 2000, 1920);
    videocall_audio_add_buffer(big + cap - 80, 1920);
    const uint32_t held = videocall_audio_get_samples_in_buffer();
    EXPECT(held > cap - 1920, "an overflowing frame left %u of %zu samples: the ring was reset", held, cap);
    static int16_t all[48000 * 2];
    videocall_audio_read_buffer(held, all);
    const size_t first = cap + 1840 - held;
    int order = 0;
    for (size_t i = 0; i < held; i++)
    {
        order += (all[i] != big[first + i]);
    }
    EXPECT(order == 0, "after an overflow the ring did not hold the newest %u samples in order", held);
    printf("JNI ring: ready only with the whole request, short reads padded with silence, overflow drops the "
           "oldest (%u of %zu samples kept)\n", held, cap);
}

int main(void)
{
    setvbuf(stdout, NULL, _IONBF, 0);
    test_far_queue();
    test_echo_any_player_buffer();
    test_far_end_does_not_leak_into_the_microphone();
    test_the_talker_is_not_cancelled();
    test_playout_fills_then_plays_in_order();
    test_playout_runs_dry_into_silence_never_old_audio();
    test_playout_throws_away_leftovers_of_a_stopped_stream();
    test_playout_is_bounded_and_drops_only_the_oldest();
    test_playout_follows_the_network();
    test_playout_keeps_stereo_frames_whole();
    test_jni_ring();
    if (failures != 0)
    {
        printf("%d expectation(s) failed\n", failures);
        return 1;
    }
    printf("all call audio expectations hold\n");
    return 0;
}
