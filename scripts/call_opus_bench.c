/*
 * KHANDAQ (calls, section 5 of docs/DESIGN-call-quality.md): the Opus bench. Encodes synthetic speech with the
 * encoder settings each client sends (and the ones a change of the contract would make), loses packets as a network
 * does, decodes what is left the way the receivers of every client do, and compares what is played with what was
 * spoken. Built against libopus 1.3.1 and run by scripts/check-call-opus.py, which applies the rules.
 *
 * No files and no randomness from outside: the speech and the loss traces come from fixed seeds, so a number that
 * moves is libopus or a setting that moved.
 *
 * Output: one line per encoder, bit rate and loss trace:
 *   row <encoder> <kbps> <trace> <segsnr_db> <lsd_db> <matched> <talking> <bytes> <min_packet> <max_packet> <celt>
 * Over the 20 ms frames where the speaker talks, over every trial: segsnr_db is the mean segmental SNR against what
 * was spoken (higher is better), lsd_db the mean log-spectral distance to it (lower is better; a parametric codec
 * such as SILK keeps the spectrum better than the waveform, so the two are read together); matched counts the frames
 * played within 6 dB SNR of what the lossless stream of the same encoder plays there; celt counts the packets in
 * CELT-only mode, which carries no FEC copy (configurations 16 to 31 of the TOC byte, RFC 6716 3.1).
 */
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <opus.h>

#define RATE 48000
#define SECONDS 30
#define TOTAL (RATE * SECONDS)
#define BLOCK 960 /* the 20 ms over which a frame is judged */
#define MAX_PACKET 1500
#define TRIALS 12
#define MAX_LAG 1200
#define FFT_SIZE 1024
#define LSD_BINS 256 /* up to 12 kHz: the voice and its breath */

typedef struct {
    const char *name;
    int frame_ms;
    int expected_loss; /* OPUS_SET_PACKET_LOSS_PERC */
    int vbr;
    int voice; /* OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE): no client sets it; see below */
} Encoder;

/* zf-2: zoff's toxav as the desktop and Android send today; zf-10: the same with AU2 (and iOS since AU3, whose
 * settings are the same); it-vbr: iOS before AU3; zf-2-40ms: Android before AU1.
 * libopus picks CELT, SILK or both by what its speech and music classifier hears, and with in-band FEC it takes SILK
 * only when the loss it expects is above what that guess allows. The synthetic speech may be classed otherwise than a
 * real voice, so the -voice pair encodes it as libopus would a voice it is sure of (the signal hint), the classifier's
 * guess left out: the two pairs bound what a real call gets. */
static const Encoder ENCODERS[] = {
    {"zf-2", 20, 2, 0, 0},
    {"zf-10", 20, 10, 0, 0},
    {"it-vbr", 20, 10, 1, 0},
    {"zf-2-40ms", 40, 2, 0, 0},
    {"zf-2-voice", 20, 2, 0, 1},
    {"zf-10-voice", 20, 10, 0, 1},
};

static const int BITRATES[] = {64, 32, 16};

typedef enum { TRACE_NONE, TRACE_RANDOM_5, TRACE_RANDOM_15, TRACE_BURSTS } Trace;

static const char *const TRACE_NAMES[] = {"0", "random5", "random15", "bursts"};

static uint32_t rng_state;

static double rng_uniform(void)
{
    rng_state = rng_state * 1664525u + 1013904223u;
    return ((rng_state >> 8) / 16777216.0) * 2.0 - 1.0;
}

static double rng_unit(void)
{
    return (rng_uniform() + 1.0) / 2.0;
}

static int16_t clip16(double v)
{
    if (v > 32767.0) {
        return 32767;
    }
    if (v < -32768.0) {
        return -32768;
    }
    return (int16_t)lrint(v);
}

/* The speech of scripts/android_call_audio_harness.c, unchanged: syllables of 120-320 ms with 60-260 ms between
 * them, each a gliding 90-230 Hz voice with harmonics up to 6 kHz falling at 1/k, plus breath noise, under a smooth
 * envelope. */
static void make_speech(int16_t *out, size_t n, uint32_t seed, double rms_dbfs)
{
    rng_state = seed;
    const double amp = 32768.0 * pow(10.0, rms_dbfs / 20.0) * 1.9;
    size_t i = 0;
    double phase[64] = {0};
    double noise_lp = 0.0;

    while (i < n) {
        const size_t gap = (size_t)((0.16 + 0.10 * rng_uniform()) * RATE);
        for (size_t k = 0; k < gap && i < n; k++, i++) {
            out[i] = 0;
        }
        const size_t len = (size_t)((0.22 + 0.10 * rng_uniform()) * RATE);
        const double f0_start = 160.0 + 70.0 * rng_uniform();
        const double f0_end = f0_start * (1.0 + 0.25 * rng_uniform());
        const double level = 0.6 + 0.4 * fabs(rng_uniform());
        for (size_t k = 0; k < len && i < n; k++, i++) {
            const double t = (double)k / (double)len;
            const double env = sin(M_PI * t) * level;
            const double f0 = f0_start + (f0_end - f0_start) * t;
            double v = 0.0;
            for (int h = 1; h < 64 && f0 * h < 6000.0; h++) {
                phase[h] += 2.0 * M_PI * f0 * h / RATE;
                if (phase[h] > 2.0 * M_PI) {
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

typedef struct {
    int count;
    int frame;
    int *len;
    unsigned char (*data)[MAX_PACKET];
} Stream;

/* The sender as zoff's toxav and the iOS toxav set it: VOIP, in-band FEC, complexity 10, the expected loss and VBR
 * of the encoder, mono at 48 kHz. */
static void encode(const Encoder *e, int kbps, const int16_t *pcm, Stream *s)
{
    int err = 0;
    OpusEncoder *enc = opus_encoder_create(RATE, 1, OPUS_APPLICATION_VOIP, &err);

    if (enc == NULL || err != OPUS_OK) {
        printf("FAIL: opus_encoder_create: %s\n", opus_strerror(err));
        exit(1);
    }

    opus_encoder_ctl(enc, OPUS_SET_BITRATE(kbps * 1000));
    opus_encoder_ctl(enc, OPUS_SET_INBAND_FEC(1));
    opus_encoder_ctl(enc, OPUS_SET_PACKET_LOSS_PERC(e->expected_loss));
    opus_encoder_ctl(enc, OPUS_SET_VBR(e->vbr));
    opus_encoder_ctl(enc, OPUS_SET_COMPLEXITY(10));

    if (e->voice) {
        opus_encoder_ctl(enc, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE));
    }
    s->frame = RATE * e->frame_ms / 1000;
    s->count = TOTAL / s->frame;
    s->len = calloc((size_t)s->count, sizeof(int));
    s->data = calloc((size_t)s->count, MAX_PACKET);

    for (int i = 0; i < s->count; ++i) {
        s->len[i] = opus_encode(enc, pcm + (size_t)i * s->frame, s->frame, s->data[i], MAX_PACKET);

        if (s->len[i] <= 0) {
            printf("FAIL: opus_encode: %s\n", opus_strerror(s->len[i]));
            exit(1);
        }
    }

    opus_encoder_destroy(enc);
}

/* Which packets arrive. Random loss, or bursts from a two-state chain (a good state that loses nothing and a bad one
 * that loses everything, mean burst three packets, about 11 % lost). The jitter of the contract (60 ms) stays within
 * the receivers' buffers, so a packet that is sent arrives in time and only lost packets are missing. */
static void make_trace(Trace trace, int trial, int count, unsigned char *arrives)
{
    rng_state = 9001u + 7919u * (uint32_t)trial + 104729u * (uint32_t)trace;
    int bad = 0;

    for (int i = 0; i < count; ++i) {
        switch (trace) {
        case TRACE_NONE:
            arrives[i] = 1;
            break;
        case TRACE_RANDOM_5:
            arrives[i] = rng_unit() >= 0.05;
            break;
        case TRACE_RANDOM_15:
            arrives[i] = rng_unit() >= 0.15;
            break;
        case TRACE_BURSTS:
            bad = bad ? (rng_unit() >= 1.0 / 3.0) : (rng_unit() < 0.04);
            arrives[i] = !bad;
            break;
        }
    }
}

/* The receivers of every client (zoff's ac_conceal_lost_frames on the desktop and Android, the iOS toxav since
 * #436): the frames missing before a packet that came are made up by PLC, the last of them from the FEC copy that
 * packet carries, then the packet is decoded; frames missing at the end are PLC. The timeline stays whole (zoff's
 * toxav makes up at most 120 ms of one gap; the bench conceals every missing frame so the streams stay aligned). */
static void decode(const Stream *s, const unsigned char *arrives, int16_t *out)
{
    int err = 0;
    OpusDecoder *dec = opus_decoder_create(RATE, 1, &err);

    if (dec == NULL || err != OPUS_OK) {
        printf("FAIL: opus_decoder_create: %s\n", opus_strerror(err));
        exit(1);
    }

    int gap = 0;

    for (int i = 0; i < s->count; ++i) {
        if (!arrives[i]) {
            ++gap;
            continue;
        }

        for (int k = gap; k > 0; --k) {
            int16_t *at = out + (size_t)(i - k) * s->frame;
            const int rc = k == 1 ? opus_decode(dec, s->data[i], s->len[i], at, s->frame, 1)
                                  : opus_decode(dec, NULL, 0, at, s->frame, 0);

            if (rc != s->frame) {
                printf("FAIL: concealing frame %d: %d\n", i - k, rc);
                exit(1);
            }
        }

        gap = 0;
        const int rc = opus_decode(dec, s->data[i], s->len[i], out + (size_t)i * s->frame, s->frame, 0);

        if (rc != s->frame) {
            printf("FAIL: decoding frame %d: %d\n", i, rc);
            exit(1);
        }
    }

    for (int k = gap; k > 0; --k) {
        if (opus_decode(dec, NULL, 0, out + (size_t)(s->count - k) * s->frame, s->frame, 0) != s->frame) {
            printf("FAIL: concealing frame %d at the end\n", s->count - k);
            exit(1);
        }
    }

    opus_decoder_destroy(dec);
}

/* The decoder's delay: the lag of the lossless stream that best matches what was spoken. */
static int find_lag(const int16_t *spoken, const int16_t *played)
{
    int best = 0;
    double best_corr = -1e300;

    for (int lag = 0; lag <= MAX_LAG; ++lag) {
        double corr = 0.0;

        for (size_t i = RATE; i < (size_t)TOTAL - MAX_LAG; i += 2) {
            corr += (double)spoken[i] * (double)played[i + (size_t)lag];
        }

        if (corr > best_corr) {
            best_corr = corr;
            best = lag;
        }
    }

    return best;
}

static double energy(const int16_t *x, size_t n)
{
    double e = 0.0;

    for (size_t i = 0; i < n; ++i) {
        e += (double)x[i] * (double)x[i];
    }

    return e;
}

static double block_snr(const int16_t *ref, const int16_t *got)
{
    double signal = 0.0;
    double noise = 0.0;

    for (int i = 0; i < BLOCK; ++i) {
        const double d = (double)ref[i] - (double)got[i];
        signal += (double)ref[i] * (double)ref[i];
        noise += d * d;
    }

    double snr = 10.0 * log10((signal + 1.0) / (noise + 1.0));
    return snr < -10.0 ? -10.0 : (snr > 35.0 ? 35.0 : snr);
}

/* The power spectrum of one Hann-windowed block, zero-padded to FFT_SIZE, bins 1 to LSD_BINS (a radix-2 FFT). */
static void block_spectrum(const int16_t *x, double *power)
{
    static double re[FFT_SIZE];
    static double im[FFT_SIZE];

    for (int i = 0; i < FFT_SIZE; ++i) {
        re[i] = i < BLOCK ? (double)x[i] * (0.5 - 0.5 * cos(2.0 * M_PI * i / (BLOCK - 1))) : 0.0;
        im[i] = 0.0;
    }

    for (int i = 1, j = 0; i < FFT_SIZE; ++i) {
        int bit = FFT_SIZE >> 1;

        for (; j & bit; bit >>= 1) {
            j ^= bit;
        }

        j ^= bit;

        if (i < j) {
            double t = re[i];
            re[i] = re[j];
            re[j] = t;
            t = im[i];
            im[i] = im[j];
            im[j] = t;
        }
    }

    for (int len = 2; len <= FFT_SIZE; len <<= 1) {
        const double angle = -2.0 * M_PI / len;

        for (int i = 0; i < FFT_SIZE; i += len) {
            for (int k = 0; k < len / 2; ++k) {
                const double wr = cos(angle * k);
                const double wi = sin(angle * k);
                const int a = i + k;
                const int b = i + k + len / 2;
                const double xr = re[b] * wr - im[b] * wi;
                const double xi = re[b] * wi + im[b] * wr;
                re[b] = re[a] - xr;
                im[b] = im[a] - xi;
                re[a] += xr;
                im[a] += xi;
            }
        }
    }

    for (int k = 1; k <= LSD_BINS; ++k) {
        power[k - 1] = re[k] * re[k] + im[k] * im[k];
    }
}

/* The log-spectral distance of a played block to the spoken one, over the bins within 50 dB of the spoken block's
 * strongest (the floor keeps a silent bin from deciding). */
static double block_lsd(const double *ref, const int16_t *got)
{
    double power[LSD_BINS];
    double peak = 0.0;
    double sum = 0.0;
    block_spectrum(got, power);

    for (int k = 0; k < LSD_BINS; ++k) {
        peak = ref[k] > peak ? ref[k] : peak;
    }

    const double floor = peak * 1e-5 + 1.0;

    for (int k = 0; k < LSD_BINS; ++k) {
        const double d = 10.0 * log10((ref[k] + floor) / (power[k] + floor));
        sum += d * d;
    }

    return sqrt(sum / LSD_BINS);
}

int main(void)
{
    int16_t *spoken = calloc(TOTAL, sizeof(int16_t));
    int16_t *clean = calloc(TOTAL, sizeof(int16_t));
    int16_t *played = calloc(TOTAL, sizeof(int16_t));
    unsigned char *arrives = calloc(TOTAL, 1);
    make_speech(spoken, TOTAL, 2611u, -26.0);
    printf("libopus %s\n", opus_get_version_string());

    /* The frames where the speaker talks: above -50 dBFS. */
    const int blocks = TOTAL / BLOCK - 2;
    unsigned char *talking = calloc((size_t)blocks, 1);

    for (int b = 0; b < blocks; ++b) {
        const double rms = sqrt(energy(spoken + (size_t)b * BLOCK, BLOCK) / BLOCK);
        talking[b] = rms > 32768.0 * pow(10.0, -50.0 / 20.0);
    }

    double (*spectra)[LSD_BINS] = calloc((size_t)blocks, sizeof(*spectra));

    for (int b = 0; b < blocks; ++b) {
        if (talking[b]) {
            block_spectrum(spoken + (size_t)b * BLOCK, spectra[b]);
        }
    }

    for (size_t e = 0; e < sizeof(ENCODERS) / sizeof(ENCODERS[0]); ++e) {
        for (size_t r = 0; r < sizeof(BITRATES) / sizeof(BITRATES[0]); ++r) {
            Stream s;
            encode(&ENCODERS[e], BITRATES[r], spoken, &s);
            long bytes = 0;
            int min_packet = MAX_PACKET;
            int max_packet = 0;
            int celt = 0;

            for (int i = 0; i < s.count; ++i) {
                bytes += s.len[i];
                celt += (s.data[i][0] >> 3) >= 16;
                min_packet = s.len[i] < min_packet ? s.len[i] : min_packet;
                max_packet = s.len[i] > max_packet ? s.len[i] : max_packet;
            }

            memset(arrives, 1, (size_t)s.count);
            decode(&s, arrives, clean);
            const int lag = find_lag(spoken, clean);

            for (int trace = TRACE_NONE; trace <= TRACE_BURSTS; ++trace) {
                double snr_sum = 0.0;
                double lsd_sum = 0.0;
                long matched = 0;
                long judged = 0;
                const int trials = trace == TRACE_NONE ? 1 : TRIALS;

                for (int trial = 0; trial < trials; ++trial) {
                    make_trace((Trace)trace, trial, s.count, arrives);
                    decode(&s, arrives, played);

                    for (int b = 0; b < blocks; ++b) {
                        if (!talking[b]) {
                            continue;
                        }

                        const size_t at = (size_t)b * BLOCK;
                        snr_sum += block_snr(spoken + at, played + at + lag);
                        lsd_sum += block_lsd(spectra[b], played + at + lag);
                        matched += block_snr(clean + at + lag, played + at + lag) >= 6.0;
                        ++judged;
                    }
                }

                printf("row %s %d %s %.3f %.3f %ld %ld %ld %d %d %d\n", ENCODERS[e].name, BITRATES[r],
                       TRACE_NAMES[trace], snr_sum / (double)judged, lsd_sum / (double)judged, matched, judged, bytes,
                       min_packet, max_packet, celt);
            }

            free(s.len);
            free(s.data);
        }
    }

    free(spoken);
    free(clean);
    free(played);
    free(arrives);
    free(talking);
    free(spectra);
    return 0;
}
