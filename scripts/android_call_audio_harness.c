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

int main(void)
{
    setvbuf(stdout, NULL, _IONBF, 0);
    test_far_queue();
    test_echo_any_player_buffer();
    test_far_end_does_not_leak_into_the_microphone();
    test_the_talker_is_not_cancelled();
    if (failures != 0)
    {
        printf("%d expectation(s) failed\n", failures);
        return 1;
    }
    printf("all call audio expectations hold\n");
    return 0;
}
