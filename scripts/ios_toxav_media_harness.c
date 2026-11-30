/*
 * KHANDAQ (calls, 30.11) - the vendored iOS toxav (khandaq-ios/local_pod_repo/toxcore/toxcore/toxav), linked
 * from its REAL sources against the host's libopus and driven as toxav drives it. Built and run by
 * scripts/check-ios-toxav-media.py; see there for why.
 *
 * Only what links the toxav files to the rest of toxcore is stubbed here (the logger, the clock, a mutex
 * helper, byte order); the code under test is compiled unchanged.
 */
#include <arpa/inet.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "audio.h"

static int g_failures = 0;
static uint64_t g_now_ms = 100000;

#define CHECK(cond, ...)                                       \
    do {                                                       \
        if (!(cond)) {                                         \
            ++g_failures;                                      \
            printf("FAIL %s:%d: ", __func__, __LINE__);        \
            printf(__VA_ARGS__);                               \
            printf("\n");                                      \
        }                                                      \
    } while (0)

/* ------------------------------------------------------------------ toxcore stubs */

void logger_write(const Logger *log, Logger_Level level, const char *file, int line, const char *func,
                  const char *format, ...)
{
    (void)log;
    (void)level;
    (void)file;
    (void)line;
    (void)func;
    (void)format;
}

uint64_t current_time_monotonic(Mono_Time *mono_time)
{
    (void)mono_time;
    return g_now_ms;
}

int create_recursive_mutex(pthread_mutex_t *mutex)
{
    pthread_mutexattr_t attr;

    if (pthread_mutexattr_init(&attr) != 0) {
        return -1;
    }

    pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
    const int rc = pthread_mutex_init(mutex, &attr);
    pthread_mutexattr_destroy(&attr);
    return rc;
}

uint32_t net_ntohl(uint32_t hostlong)
{
    return ntohl(hostlong);
}

/* ------------------------------------------------------------------ audio */

#define RATE 48000
#define FRAME 960 /* 20 ms */
#define MAX_FRAMES 200

typedef struct EncodedPacket {
    uint8_t data[1500];
    int len; /* Opus bytes, without the four bytes of sampling rate */
} EncodedPacket;

typedef struct Received {
    int count;
    int samples[MAX_FRAMES];
    uint8_t channels[MAX_FRAMES];
    uint32_t rates[MAX_FRAMES];
    int16_t pcm[MAX_FRAMES][FRAME * 2];
} Received;

static void on_audio(ToxAV *av, uint32_t friend_number, const int16_t *pcm, size_t sample_count, uint8_t channels,
                     uint32_t sampling_rate, void *user_data)
{
    (void)av;
    (void)friend_number;
    Received *r = (Received *)user_data;

    if (r->count >= MAX_FRAMES) {
        return;
    }

    const size_t n = sample_count * channels;
    memcpy(r->pcm[r->count], pcm, (n > FRAME * 2 ? FRAME * 2 : n) * sizeof(int16_t));
    r->samples[r->count] = (int)sample_count;
    r->channels[r->count] = channels;
    r->rates[r->count] = sampling_rate;
    ++r->count;
}

/* Voiced, speech-like input: a glottal pulse train with a wandering pitch through three formant resonators,
 * shaped into syllables. Opus codes it in its SILK or hybrid modes, the ones that carry in-band FEC. */
static void make_speech(int16_t *out, int frames)
{
    const double formants[3][2] = {{700, 130}, {1220, 70}, {2600, 160}};
    double y1[3] = {0}, y2[3] = {0};
    double phase = 0;

    for (int i = 0; i < frames * FRAME; ++i) {
        const double t = (double)i / RATE;
        const double f0 = 140 + 30 * sin(2 * M_PI * 1.3 * t) + 10 * sin(2 * M_PI * 0.37 * t);
        phase += f0 / RATE;
        double x = 0;

        if (phase >= 1.0) {
            phase -= 1.0;
            x = 1.0;
        }

        double s = 0;

        for (int k = 0; k < 3; ++k) {
            const double r = exp(-M_PI * formants[k][1] / RATE);
            const double c = 2 * r * cos(2 * M_PI * formants[k][0] / RATE);
            const double y = x + c * y1[k] - r * r * y2[k];
            y2[k] = y1[k];
            y1[k] = y;
            s += y;
        }

        const double syllable = 0.55 + 0.45 * sin(2 * M_PI * 3.1 * t);
        double v = s * syllable * 900.0;
        v = v > 32000 ? 32000 : (v < -32000 ? -32000 : v);
        out[i] = (int16_t)v;
    }
}

/* A sender as toxav_audio_send_frame makes one: the encoder ac_new creates, set the way the app sets it (48 kHz,
 * mono, OCTToxAVAudioBitRate48). */
static int encode_stream(EncodedPacket *packets, int frames)
{
    ACSession *sender = ac_new((Mono_Time *)1, NULL, NULL, 0, NULL, NULL);

    if (sender == NULL || ac_reconfigure_encoder(sender, 48000, RATE, 1) != 0) {
        printf("FAIL: cannot set up the sending audio session\n");
        exit(1);
    }

    int16_t *pcm = (int16_t *)calloc((size_t)frames * FRAME, sizeof(int16_t));
    make_speech(pcm, frames);
    int silk_or_hybrid = 0;

    for (int i = 0; i < frames; ++i) {
        packets[i].len = opus_encode(sender->encoder, pcm + (size_t)i * FRAME, FRAME, packets[i].data,
                                     (opus_int32)sizeof(packets[i].data));

        if (packets[i].len <= 0) {
            printf("FAIL: opus_encode: %d\n", packets[i].len);
            exit(1);
        }

        silk_or_hybrid += (packets[i].data[0] >> 3) < 16;
    }

    free(pcm);
    ac_kill(sender);
    return silk_or_hybrid;
}

/* An RTP message as handle_rtp_packet_for_session hands it to ac_queue_message. */
static struct RTPMessage *audio_message(const EncodedPacket *p, uint16_t sequnum, uint32_t sampling_rate)
{
    struct RTPMessage *msg = (struct RTPMessage *)calloc(1, sizeof(struct RTPMessage) + 4 + (size_t)p->len);
    msg->header.pt = RTP_TYPE_AUDIO % 128;
    msg->header.sequnum = sequnum;
    msg->len = (uint16_t)(4 + p->len);
    const uint32_t be = htonl(sampling_rate);
    memcpy(msg->data, &be, 4);
    memcpy(msg->data + 4, p->data, (size_t)p->len);
    return msg;
}

/* Plays `frames` packets but the `lost` ones through the real receiving session, one read per packet as toxav's
 * iteration does, then reads what is left. `rates` may override the sampling rate a packet announces. */
static void play(const EncodedPacket *packets, int frames, const bool *lost, const uint32_t *rates, Received *got)
{
    memset(got, 0, sizeof(*got));
    ACSession *ac = ac_new((Mono_Time *)1, NULL, NULL, 0, on_audio, got);

    if (ac == NULL) {
        printf("FAIL: ac_new\n");
        exit(1);
    }

    for (int i = 0; i < frames; ++i) {
        if (!lost[i]) {
            ac_queue_message((Mono_Time *)1, ac, audio_message(&packets[i], (uint16_t)i, rates ? rates[i] : RATE));
        }

        g_now_ms += 20;
        ac_iterate(ac);
    }

    for (int i = 0; i < 8; ++i) {
        g_now_ms += 20;
        ac_iterate(ac);
    }

    ac_kill(ac);
}

/* The decoder history of the receiver, kept in a copy so one position can be decoded two ways. */
typedef struct Reference {
    OpusDecoder *dec;
    int size;
} Reference;

static Reference reference_new(void)
{
    Reference r;
    int err;
    r.size = opus_decoder_get_size(1);
    r.dec = opus_decoder_create(RATE, 1, &err);
    return r;
}

static Reference reference_copy(const Reference *from)
{
    Reference r = *from;
    r.dec = (OpusDecoder *)malloc((size_t)from->size);
    memcpy(r.dec, from->dec, (size_t)from->size);
    return r;
}

static void reference_free(Reference *r)
{
    free(r->dec);
    r->dec = NULL;
}

static int same_pcm(const int16_t *a, const int16_t *b, int n)
{
    return memcmp(a, b, (size_t)n * sizeof(int16_t)) == 0;
}

/* The first position from `from` at which the FEC copy in the next packet decodes to something else than PLC, so
 * that telling the two apart means something. */
static int find_fec_position(const EncodedPacket *packets, int frames, int from)
{
    Reference r = reference_new();
    int16_t a[FRAME], b[FRAME];

    for (int i = 0; i < frames - 1; ++i) {
        if (i >= from && (packets[i + 1].data[0] >> 3) < 16) {
            Reference fec = reference_copy(&r), plc = reference_copy(&r);
            const int na = opus_decode(fec.dec, packets[i + 1].data, packets[i + 1].len, a, FRAME, 1);
            const int nb = opus_decode(plc.dec, NULL, 0, b, FRAME, 1);
            reference_free(&fec);
            reference_free(&plc);

            if (na == FRAME && nb == FRAME && !same_pcm(a, b, FRAME)) {
                opus_decoder_destroy(r.dec);
                return i;
            }
        }

        opus_decode(r.dec, packets[i].data, packets[i].len, a, FRAME, 0);
    }

    opus_decoder_destroy(r.dec);
    return -1;
}

/* Decodes the stream as the receiver should: `kinds[i]` is 'd' (its own packet), 'f' (FEC from the next packet)
 * or 'p' (PLC). */
static void expected(const EncodedPacket *packets, int frames, const char *kinds, int16_t (*out)[FRAME])
{
    Reference r = reference_new();

    for (int i = 0; i < frames; ++i) {
        if (kinds[i] == 'd') {
            opus_decode(r.dec, packets[i].data, packets[i].len, out[i], FRAME, 0);
        } else if (kinds[i] == 'f') {
            opus_decode(r.dec, packets[i + 1].data, packets[i + 1].len, out[i], FRAME, 1);
        } else {
            opus_decode(r.dec, NULL, 0, out[i], FRAME, 1);
        }
    }

    opus_decoder_destroy(r.dec);
}

static void check_positions(const char *what, const Received *got, int16_t (*want)[FRAME], int frames, int from,
                            int to)
{
    CHECK(frames < 0 || got->count == frames, "%s: %d frames played for %d positions (each position, lost or not, "
          "is played exactly once)", what, got->count, frames);

    /* The first frame that differs is reported; every frame after it differs too, the decoders having parted. */
    for (int i = from; i <= to && i < got->count; ++i) {
        const bool format = got->samples[i] == FRAME && got->channels[i] == 1 && got->rates[i] == RATE;
        const bool content = same_pcm(got->pcm[i], want[i], FRAME);
        CHECK(format, "%s: frame %d is %d samples, %u channels at %u Hz", what, i, got->samples[i],
              (unsigned)got->channels[i], (unsigned)got->rates[i]);
        CHECK(content, "%s: frame %d is not what the receiver should have decoded there", what, i);

        if (!format || !content) {
            return;
        }
    }
}

static void test_audio_fec(void)
{
    const int failures_before = g_failures;
    enum { FRAMES = 120 };
    static EncodedPacket packets[FRAMES];
    static int16_t want[FRAMES][FRAME];
    static int16_t plc_instead[FRAMES][FRAME];
    static Received got;
    char kinds[FRAMES + 1];
    bool lost[FRAMES];

    const int coded_with_fec_modes = encode_stream(packets, FRAMES);
    CHECK(coded_with_fec_modes > FRAMES / 2, "only %d of %d packets in SILK or hybrid mode: the input no longer "
          "exercises in-band FEC", coded_with_fec_modes, FRAMES);

    const int one = find_fec_position(packets, FRAMES, 20);
    const int run = one < 0 ? -1 : find_fec_position(packets, FRAMES, one + 20);
    CHECK(one > 0 && run > 0, "no position where the FEC copy differs from PLC: the check would prove nothing");

    if (one <= 0 || run <= 0) {
        return;
    }

    /* One packet lost: it is decoded from the next packet's FEC, and that packet is then played as well. */
    memset(lost, 0, sizeof(lost));
    memset(kinds, 'd', FRAMES);
    lost[one] = true;
    kinds[one] = 'f';
    expected(packets, FRAMES, kinds, want);
    kinds[one] = 'p';
    expected(packets, FRAMES, kinds, plc_instead);
    CHECK(!same_pcm(want[one], plc_instead[one], FRAME), "FEC and PLC agree at %d", one);
    play(packets, FRAMES, lost, NULL, &got);
    check_positions("one lost packet", &got, want, FRAMES, 0, FRAMES - 1);

    CHECK(got.count <= one || !same_pcm(got.pcm[one], plc_instead[one], FRAME), "frame %d was made up by PLC "
          "although the next packet, which carries it, was queued", one);

    /* Two in a row: the first has nothing to be recovered from (PLC), the second comes from the packet after. */
    memset(lost, 0, sizeof(lost));
    memset(kinds, 'd', FRAMES);
    lost[run - 1] = lost[run] = true;
    kinds[run - 1] = 'p';
    kinds[run] = 'f';
    expected(packets, FRAMES, kinds, want);
    play(packets, FRAMES, lost, NULL, &got);
    check_positions("two lost packets", &got, want, FRAMES, 0, FRAMES - 1);

    /* The next packet announces another sampling rate: the decoder does not take it as it is, so no FEC. The
     * frames after it are not compared: the decoder is set up again for that rate, which is not what is checked. */
    static uint32_t rates[FRAMES];

    for (int i = 0; i < FRAMES; ++i) {
        rates[i] = RATE;
    }

    memset(lost, 0, sizeof(lost));
    memset(kinds, 'd', FRAMES);
    lost[one] = true;
    rates[one + 1] = 24000;
    kinds[one] = 'p';
    expected(packets, FRAMES, kinds, want);
    play(packets, FRAMES, lost, rates, &got);
    CHECK(got.count > one && same_pcm(got.pcm[one], want[one], FRAME), "a lost frame was decoded from a packet at "
          "another sampling rate instead of being concealed");
    check_positions("next packet at another rate", &got, want, -1, 0, one);

    /* Nothing lost: every packet decoded as it is. */
    memset(lost, 0, sizeof(lost));
    memset(kinds, 'd', FRAMES);
    expected(packets, FRAMES, kinds, want);
    play(packets, FRAMES, lost, NULL, &got);
    check_positions("no loss", &got, want, FRAMES, 0, FRAMES - 1);

    if (g_failures == failures_before) {
        printf("audio: a lost frame is decoded from the FEC of the next packet (positions %d and %d), the packet "
               "is then played, PLC fills the rest\n", one, run);
    }
}

int main(void)
{
    test_audio_fec();

    if (g_failures != 0) {
        printf("%d check(s) failed\n", g_failures);
        return 1;
    }

    return 0;
}
