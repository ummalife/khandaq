/*
 * KHANDAQ (calls, 30.11) - the vendored iOS toxav (khandaq-ios/local_pod_repo/toxcore/toxcore/toxav), linked
 * from its REAL sources against the host's libopus and driven as toxav drives it. Built and run by
 * scripts/check-ios-toxav-media.py; see there for why.
 *
 * Only what links the toxav files to the rest of toxcore is stubbed here (the logger, the clock, a mutex
 * helper, byte order, and for rtp.m the Tox packet API and toxav's call lookup, which carry packets between two
 * sessions in this process); the code under test is compiled unchanged.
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
#include "rtp.h"
#include "toxav_hacks.h"
#include "video.h"

#include "../toxcore/Messenger.h"
#include "../toxcore/tox_struct.h"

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

size_t net_pack_u16(uint8_t *bytes, uint16_t v)
{
    bytes[0] = (uint8_t)(v >> 8);
    bytes[1] = (uint8_t)v;
    return 2;
}

size_t net_pack_u32(uint8_t *bytes, uint32_t v)
{
    net_pack_u16(bytes, (uint16_t)(v >> 16));
    net_pack_u16(bytes + 2, (uint16_t)v);
    return 4;
}

size_t net_pack_u64(uint8_t *bytes, uint64_t v)
{
    net_pack_u32(bytes, (uint32_t)(v >> 32));
    net_pack_u32(bytes + 4, (uint32_t)v);
    return 8;
}

size_t net_unpack_u16(const uint8_t *bytes, uint16_t *v)
{
    *v = (uint16_t)((bytes[0] << 8) | bytes[1]);
    return 2;
}

size_t net_unpack_u32(const uint8_t *bytes, uint32_t *v)
{
    uint16_t hi;
    uint16_t lo;
    net_unpack_u16(bytes, &hi);
    net_unpack_u16(bytes + 2, &lo);
    *v = ((uint32_t)hi << 16) | lo;
    return 4;
}

size_t net_unpack_u64(const uint8_t *bytes, uint64_t *v)
{
    uint32_t hi;
    uint32_t lo;
    net_unpack_u32(bytes, &hi);
    net_unpack_u32(bytes + 4, &lo);
    *v = ((uint64_t)hi << 32) | lo;
    return 8;
}

int net_error(void)
{
    return 0;
}

char *net_new_strerror(int error)
{
    (void)error;
    return NULL;
}

void net_kill_strerror(char *strerror)
{
    (void)strerror;
}

uint32_t random_u32(const Random *rng)
{
    (void)rng;
    return 12345;
}

void bwc_add_lost_v3(BWController *bwc, uint32_t bytes, bool dummy)
{
    (void)bwc;
    (void)bytes;
    (void)dummy;
}

void bwc_add_recv(BWController *bwc, uint32_t recv_bytes)
{
    (void)bwc;
    (void)recv_bytes;
}

/* Two peers in one process, A and B, each a Tox with its toxav, one call (friend 0) and its video RTP session.
 * What one sends is queued for the other; the test hands it over by calling the handler the other registered. */
typedef struct Peer {
    struct Tox tox;
    Messenger m;
    int av; /* only its address is used, as the ToxAV */
    int call; /* the same, as the ToxAVCall */
    pthread_mutex_t endcall;
    RTPSession *video_rtp;
} Peer;

#define MAX_WIRE 4096

typedef struct WirePacket {
    const Peer *to;
    bool lossless;
    size_t length;
    uint8_t data[1400];
} WirePacket;

static Peer g_peers[2];
static WirePacket g_wire[MAX_WIRE];
static int g_wire_count;

static Peer *peer_of_tox(const Tox *tox)
{
    for (int i = 0; i < 2; ++i) {
        if (&g_peers[i].tox == tox) {
            return &g_peers[i];
        }
    }

    return NULL;
}

static bool wire_send(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length, bool lossless)
{
    const Peer *from = peer_of_tox(tox);

    if (from == NULL || friend_number != 0 || length > sizeof(g_wire[0].data) || g_wire_count == MAX_WIRE) {
        return false;
    }

    WirePacket *w = &g_wire[g_wire_count++];
    w->to = from == &g_peers[0] ? &g_peers[1] : &g_peers[0];
    w->lossless = lossless;
    w->length = length;
    memcpy(w->data, data, length);
    return true;
}

bool tox_friend_send_lossy_packet(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length,
                                  Tox_Err_Friend_Custom_Packet *error)
{
    (void)error;
    return wire_send(tox, friend_number, data, length, false);
}

bool tox_friend_send_lossless_packet(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length,
                                     Tox_Err_Friend_Custom_Packet *error)
{
    (void)error;
    return wire_send(tox, friend_number, data, length, true);
}

/* As tox_private.m sets them. */
void tox_callback_friend_lossy_packet_per_pktid(Tox *tox, tox_friend_lossy_packet_cb *callback, uint8_t pktid)
{
    if (pktid >= PACKET_ID_RANGE_LOSSY_START && pktid <= PACKET_ID_RANGE_LOSSY_END) {
        tox->friend_lossy_packet_callback_per_pktid[pktid] = callback;
    }
}

void tox_callback_friend_lossless_packet_per_pktid(Tox *tox, tox_friend_lossless_packet_cb *callback, uint8_t pktid)
{
    if ((pktid >= PACKET_ID_RANGE_LOSSLESS_CUSTOM_START && pktid <= PACKET_ID_RANGE_LOSSLESS_CUSTOM_END)
            || pktid == PACKET_ID_MSI) {
        tox->friend_lossless_packet_callback_per_pktid[pktid] = callback;
    }
}

void *tox_get_av_object(const Tox *tox)
{
    Peer *peer = peer_of_tox(tox);
    return peer == NULL ? NULL : &peer->av;
}

static Peer *peer_of_av(const void *av)
{
    for (int i = 0; i < 2; ++i) {
        if ((const void *)&g_peers[i].av == av) {
            return &g_peers[i];
        }
    }

    return NULL;
}

Tox *toxav_get_tox(const ToxAV *av)
{
    Peer *peer = peer_of_av(av);
    return peer == NULL ? NULL : &peer->tox;
}

pthread_mutex_t *endcall_mutex_get(ToxAV *av)
{
    Peer *peer = peer_of_av(av);
    return peer == NULL ? NULL : &peer->endcall;
}

ToxAVCall *call_get(ToxAV *av, uint32_t friend_number)
{
    Peer *peer = peer_of_av(av);
    return peer == NULL || friend_number != 0 ? NULL : (ToxAVCall *)&peer->call;
}

RTPSession *rtp_session_get(ToxAVCall *call, int payload_type)
{
    for (int i = 0; i < 2; ++i) {
        if ((void *)&g_peers[i].call == (void *)call) {
            return payload_type == RTP_TYPE_VIDEO ? g_peers[i].video_rtp : NULL;
        }
    }

    return NULL;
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

/* KHANDAQ (calls, AU3 of docs/DESIGN-call-quality.md): the sender's packets keep one size whatever is said: CBR, as
 * the toxav of the desktop and Android sends, so their sizes give nothing of the words away through the encryption.
 * With libopus's default VBR they followed the speech. */
static void test_audio_cbr(void)
{
    const int failures_before = g_failures;
    enum { FRAMES = 120 };
    static EncodedPacket packets[FRAMES];
    encode_stream(packets, FRAMES);
    int smallest = packets[0].len;
    int largest = packets[0].len;

    for (int i = 1; i < FRAMES; ++i) {
        smallest = packets[i].len < smallest ? packets[i].len : smallest;
        largest = packets[i].len > largest ? packets[i].len : largest;
    }

    CHECK(smallest == largest, "the audio packets run from %d to %d bytes: the encoder is in VBR", smallest, largest);
    ACSession *sender = ac_new((Mono_Time *)1, NULL, NULL, 0, NULL, NULL);
    CHECK(sender != NULL && ac_reconfigure_encoder(sender, 48000, RATE, 1) == 0, "cannot set up an audio session");

    if (sender != NULL) {
        opus_int32 vbr = -1;
        opus_encoder_ctl(sender->encoder, OPUS_GET_VBR(&vbr));
        CHECK(vbr == 0, "OPUS_GET_VBR is %d, not 0", (int)vbr);
        ac_kill(sender);
    }

    if (g_failures == failures_before) {
        printf("audio: CBR, every packet %d bytes, speech or not\n", largest);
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

/* ------------------------------------------------------------------ video */

#define VW 320
#define VH 240
#define VKBPS 300
/* The size vc_new opens its encoder with (VIDEO_CODEC_DECODER_MAX_WIDTH and _HEIGHT in video.m): a camera of
 * another size gets a new encoder from vc_reconfigure_encoder on its first frame, one of this size keeps it. */
#define VNEW_W 800
#define VNEW_H 600

/* A busy picture (noise over gradients), the kind whose keyframe is large. */
static void make_picture(uint8_t *y, uint8_t *u, uint8_t *v, int w, int h, int n)
{
    uint32_t r = 2463534242u + (uint32_t)n * 977u;

    for (int i = 0; i < w * h; ++i) {
        r ^= r << 13;
        r ^= r >> 17;
        r ^= r << 5;
        y[i] = (uint8_t)(((i % w) + (i / w) * 2 + n * 3) / 2 + (r & 15));
    }

    for (int i = 0; i < w * h / 4; ++i) {
        u[i] = (uint8_t)(96 + (i % 64) + n);
        v[i] = (uint8_t)(160 - (i % 48));
    }
}

/* What toxav_video_send_frame does with one frame: set the rate and size, take the flags, encode. Returns the
 * frame's size in bytes and whether it is a keyframe. */
static int send_video_frame(VCSession *vc, int n, int w, int h, int kbps, bool *key)
{
    static uint8_t y[VNEW_W * VNEW_H], u[VNEW_W * VNEW_H / 4], v[VNEW_W * VNEW_H / 4];
    make_picture(y, u, v, w, h, n);

    if (vc_reconfigure_encoder(vc, (uint32_t)kbps * 1000, (uint16_t)w, (uint16_t)h, -1) != 0) {
        return -1;
    }

    vpx_image_t img;
    vpx_img_wrap(&img, VPX_IMG_FMT_I420, (unsigned)w, (unsigned)h, 1, y);
    img.planes[VPX_PLANE_U] = u;
    img.planes[VPX_PLANE_V] = v;
    img.stride[VPX_PLANE_U] = w / 2;
    img.stride[VPX_PLANE_V] = w / 2;

    if (vpx_codec_encode(vc->encoder, &img, vc->frame_counter, 1, vc_encode_flags(vc), 1000000 / 40) != VPX_CODEC_OK) {
        return -1;
    }

    ++vc->frame_counter;
    int size = 0;
    *key = false;
    vpx_codec_iter_t iter = NULL;

    for (const vpx_codec_cx_pkt_t *pkt = vpx_codec_get_cx_data(vc->encoder, &iter); pkt != NULL;
            pkt = vpx_codec_get_cx_data(vc->encoder, &iter)) {
        if (pkt->kind == VPX_CODEC_CX_FRAME_PKT) {
            size += (int)pkt->data.frame.sz;
            *key = *key || (pkt->data.frame.flags & VPX_FRAME_IS_KEY) != 0;
        }
    }

    return size;
}

static void test_video_sender(void)
{
    const int failures_before = g_failures;
    VCSession *vc = vc_new((Mono_Time *)1, NULL, NULL, 0, NULL, NULL);
    CHECK(vc != NULL, "vc_new failed");

    if (vc == NULL) {
        return;
    }

    /* The frames of a call: only the first is forced to be a keyframe. */
    int sizes[12];
    bool keys[12];

    for (int n = 0; n < 12; ++n) {
        sizes[n] = send_video_frame(vc, n, VW, VH, VKBPS, &keys[n]);
        CHECK(sizes[n] > 0, "frame %d was not encoded", n);
    }

    CHECK(keys[0], "the first frame of a call is not a keyframe");

    for (int n = 1; n < 12; ++n) {
        CHECK(!keys[n], "frame %d is a keyframe too: a call starts with one, not a run of them", n);
    }

    /* Constant bit rate with buffers of half a second to a second, also after the rate changed in place. */
    const vpx_codec_enc_cfg_t *cfg = vc->encoder->config.enc;
    CHECK(cfg->rc_end_usage == VPX_CBR, "the encoder is not in CBR (rc_end_usage %d)", (int)cfg->rc_end_usage);
    /* KHANDAQ (calls, VI4): a keyframe of its own at least every 100 frames, as zoff's toxav; at 40 a busy picture's
     * keyframe went out every 1.3 s. */
    CHECK(cfg->kf_max_dist == 100, "libvpx places a keyframe at least every %u frames, not 100", cfg->kf_max_dist);
    CHECK(cfg->rc_buf_initial_sz == 500 && cfg->rc_buf_optimal_sz == 600 && cfg->rc_buf_sz == 1000,
          "rate control buffers %u/%u/%u ms, not 500/600/1000", cfg->rc_buf_initial_sz, cfg->rc_buf_optimal_sz,
          cfg->rc_buf_sz);
    CHECK(vc_reconfigure_encoder(vc, 2 * VKBPS * 1000, VW, VH, -1) == 0, "the rate cannot be changed");
    cfg = vc->encoder->config.enc;
    CHECK(cfg->rc_end_usage == VPX_CBR && cfg->rc_buf_sz == 1000 && cfg->rc_target_bitrate == 2 * VKBPS,
          "after a rate change: end usage %d, buffer %u ms, target %u kbit/s", (int)cfg->rc_end_usage, cfg->rc_buf_sz,
          cfg->rc_target_bitrate);

    /* The keyframe is held to a few average frames: at VKBPS and 30 frames a second an average frame is VKBPS * 1000
     * / 8 / 30 bytes, and the cap (VIDEO_MAX_INTRA_BITRATE_PCT, 200 %) lets the encoder overshoot it only a little.
     * Uncapped, this picture's keyframe is many times larger. */
    const int average_frame = VKBPS * 1000 / 8 / 30;
    CHECK(sizes[0] <= 4 * average_frame, "the first keyframe is %d bytes, %.1f average frames (the cap allows 2)",
          sizes[0], (double)sizes[0] / average_frame);

    /* A new size makes a new encoder, whose first frame is a keyframe: the cap and CBR come with it. Four times the
     * pixels at four times the rate, so an average frame is four times larger too. */
    bool resized_key = false;
    const int resized = send_video_frame(vc, 12, 2 * VW, 2 * VH, 4 * VKBPS, &resized_key);
    cfg = vc->encoder->config.enc;
    CHECK(cfg->kf_max_dist == 100, "after a new size, a keyframe at least every %u frames, not 100",
          cfg->kf_max_dist);
    CHECK(resized_key && cfg->g_w == 2 * VW && cfg->rc_end_usage == VPX_CBR && cfg->rc_buf_sz == 1000,
          "after a new size: keyframe %d, width %u, end usage %d, buffer %u ms", (int)resized_key, cfg->g_w,
          (int)cfg->rc_end_usage, cfg->rc_buf_sz);
    CHECK(resized <= 4 * 4 * average_frame, "the keyframe after a new size is %d bytes, %.1f average frames (the cap "
          "allows 2)", resized, (double)resized / (4 * average_frame));
    vc_kill(vc);

    /* A camera of vc_new's size: the encoder vc_new made sends the first keyframe, capped as well. */
    vc = vc_new((Mono_Time *)1, NULL, NULL, 0, NULL, NULL);
    CHECK(vc != NULL, "vc_new failed");

    if (vc == NULL) {
        return;
    }

    const int same_kbps = VKBPS * (VNEW_W * VNEW_H) / (VW * VH);
    const int same_average = same_kbps * 1000 / 8 / 30;
    bool same_key = false;
    const int same = send_video_frame(vc, 0, VNEW_W, VNEW_H, same_kbps, &same_key);
    CHECK(same_key && same <= 4 * same_average, "the first keyframe at %dx%d (vc_new's encoder) is %d bytes, %.1f "
          "average frames (the cap allows 2), keyframe %d", VNEW_W, VNEW_H, same, (double)same / same_average,
          (int)same_key);
    vc_kill(vc);

    if (g_failures == failures_before) {
        printf("video: one keyframe at the start, CBR with 0.5-1 s buffers, the first keyframe %d bytes "
               "(%.1f average frames)\n", sizes[0], (double)sizes[0] / average_frame);
    }
}

/* ------------------------------------------------------------------ video keyframe recovery */

#define RW 320
#define RH 240
#define RKBPS 1200 /* a frame is several RTP pieces */
#define REF_KEEP 16

static uint8_t g_ref_y[REF_KEEP][RW * RH]; /* what a decoder given every frame whole shows, by frame number */
static int g_ref_frame = -1;
static int g_shown;
static int g_shown_exact; /* the same picture as g_ref_y of one of the last REF_KEEP frames */
static int g_shown_broken_at = -1;

static void on_ref_frame(ToxAV *av, uint32_t friend_number, uint16_t width, uint16_t height, const uint8_t *y,
                         const uint8_t *u, const uint8_t *v, int32_t ystride, int32_t ustride, int32_t vstride,
                         void *user_data)
{
    (void)av; (void)friend_number; (void)u; (void)v; (void)ustride; (void)vstride; (void)user_data;

    if (width == RW && height == RH && g_ref_frame >= 0) {
        for (int r = 0; r < RH; ++r) {
            memcpy(g_ref_y[g_ref_frame % REF_KEEP] + r * RW, y + r * ystride, RW);
        }
    }
}

static void on_shown_frame(ToxAV *av, uint32_t friend_number, uint16_t width, uint16_t height, const uint8_t *y,
                           const uint8_t *u, const uint8_t *v, int32_t ystride, int32_t ustride, int32_t vstride,
                           void *user_data)
{
    (void)av; (void)friend_number; (void)u; (void)v; (void)ustride; (void)vstride; (void)user_data;
    ++g_shown;

    for (int back = 0; back < REF_KEEP && back <= g_ref_frame; ++back) {
        const uint8_t *ref = g_ref_y[(g_ref_frame - back) % REF_KEEP];
        bool same = width == RW && height == RH;

        for (int r = 0; same && r < RH; ++r) {
            same = memcmp(ref + r * RW, y + r * ystride, RW) == 0;
        }

        if (same) {
            ++g_shown_exact;
            return;
        }
    }

    if (g_shown_broken_at < 0) {
        g_shown_broken_at = g_ref_frame;
    }
}

typedef struct Call {
    VCSession *sender; /* A's */
    VCSession *receiver; /* B's */
    VCSession *reference;
} Call;

static void call_start(Call *c)
{
    memset(g_peers, 0, sizeof(g_peers));
    g_wire_count = 0;
    g_ref_frame = -1;
    g_shown = g_shown_exact = 0;
    g_shown_broken_at = -1;

    for (int i = 0; i < 2; ++i) {
        Peer *peer = &g_peers[i];
        peer->m.mono_time = (Mono_Time *)1;
        peer->tox.m = &peer->m;
        pthread_mutex_init(&peer->endcall, NULL);
    }

    c->sender = vc_new((Mono_Time *)1, NULL, (ToxAV *)&g_peers[0].av, 0, NULL, NULL);
    c->receiver = vc_new((Mono_Time *)1, NULL, (ToxAV *)&g_peers[1].av, 0, on_shown_frame, NULL);
    c->reference = vc_new((Mono_Time *)1, NULL, NULL, 0, on_ref_frame, NULL);
    g_peers[0].video_rtp = rtp_new(RTP_TYPE_VIDEO, &g_peers[0].tox, (ToxAV *)&g_peers[0].av, 0, NULL, c->sender,
                                   vc_queue_message);
    g_peers[1].video_rtp = rtp_new(RTP_TYPE_VIDEO, &g_peers[1].tox, (ToxAV *)&g_peers[1].av, 0, NULL, c->receiver,
                                   vc_queue_message);
    rtp_allow_receiving(&g_peers[0].tox);
    rtp_allow_receiving(&g_peers[1].tox);
}

static void call_end(Call *c)
{
    for (int i = 0; i < 2; ++i) {
        rtp_kill(&g_peers[i].tox, g_peers[i].video_rtp);
        pthread_mutex_destroy(&g_peers[i].endcall);
    }

    vc_kill(c->sender);
    vc_kill(c->receiver);
    vc_kill(c->reference);
}

/* Hands what is on the wire to the handler the receiving peer registered for it; a lossy packet is dropped when
 * drop(index of the packet among this frame's, user) says so. */
static void deliver(bool (*drop)(int piece, void *user), void *user)
{
    int piece = 0;

    for (int i = 0; i < g_wire_count; ++i) {
        WirePacket *w = &g_wire[i];
        Tox *tox = (Tox *)&w->to->tox;

        if (w->lossless) {
            tox_friend_lossless_packet_cb *cb = tox->friend_lossless_packet_callback_per_pktid[w->data[0]];

            if (cb != NULL) {
                cb(tox, 0, w->data, w->length, NULL);
            }

            continue;
        }

        if (drop != NULL && drop(piece++, user)) {
            continue;
        }

        tox_friend_lossy_packet_cb *cb = tox->friend_lossy_packet_callback_per_pktid[w->data[0]];

        if (cb != NULL) {
            cb(tox, 0, w->data, w->length, NULL);
        }
    }

    g_wire_count = 0;
}

/* One frame of the call: A encodes it as toxav_video_send_frame does and sends it with rtp_send_data; the
 * reference decoder gets it whole; B gets what deliver() lets through and runs its iteration. */
static bool call_frame(Call *c, int n, bool (*drop)(int piece, void *user), void *user)
{
    static uint8_t y[RW * RH], u[RW * RH / 4], v[RW * RH / 4];
    make_picture(y, u, v, RW, RH, n);
    vc_reconfigure_encoder(c->sender, RKBPS * 1000, RW, RH, -1);

    vpx_image_t img;
    vpx_img_wrap(&img, VPX_IMG_FMT_I420, RW, RH, 1, y);
    img.planes[VPX_PLANE_U] = u;
    img.planes[VPX_PLANE_V] = v;
    img.stride[VPX_PLANE_U] = RW / 2;
    img.stride[VPX_PLANE_V] = RW / 2;
    vpx_codec_encode(c->sender->encoder, &img, c->sender->frame_counter, 1, vc_encode_flags(c->sender), 1000000 / 40);
    ++c->sender->frame_counter;

    bool key = false;
    vpx_codec_iter_t iter = NULL;

    for (const vpx_codec_cx_pkt_t *pkt = vpx_codec_get_cx_data(c->sender->encoder, &iter); pkt != NULL;
            pkt = vpx_codec_get_cx_data(c->sender->encoder, &iter)) {
        if (pkt->kind != VPX_CODEC_CX_FRAME_PKT) {
            continue;
        }

        key = (pkt->data.frame.flags & VPX_FRAME_IS_KEY) != 0;
        rtp_send_data(g_peers[0].video_rtp, (const uint8_t *)pkt->data.frame.buf, (uint32_t)pkt->data.frame.sz, key,
                      NULL);

        struct RTPMessage *whole = (struct RTPMessage *)calloc(1, sizeof(struct RTPMessage) + pkt->data.frame.sz);
        memcpy(whole->data, pkt->data.frame.buf, pkt->data.frame.sz);
        whole->header.pt = RTP_TYPE_VIDEO % 128;
        whole->header.sequnum = (uint16_t)n;
        whole->header.flags = RTP_LARGE_FRAME | (key ? RTP_KEY_FRAME : 0);
        whole->header.data_length_full = (uint32_t)pkt->data.frame.sz;
        whole->header.received_length_full = (uint32_t)pkt->data.frame.sz;
        vc_queue_message((Mono_Time *)1, c->reference, whole);
        g_ref_frame = n;
        vc_iterate(c->reference);
    }

    deliver(drop, user);

    for (int i = 0; i < 4; ++i) {
        vc_iterate(c->receiver);
    }

    return key;
}

typedef struct Losses {
    int frame; /* the frame being sent */
    int lose_piece_of[4]; /* frames that lose their second piece */
    int lose_all_of[4]; /* frames that lose every piece */
} Losses;

static bool drop_listed(int piece, void *user)
{
    const Losses *l = (const Losses *)user;

    for (int i = 0; i < 4; ++i) {
        if (l->lose_all_of[i] == l->frame || (l->lose_piece_of[i] == l->frame && piece == 1)) {
            return true;
        }
    }

    return false;
}

/* Every lossless packet B sent, checked to be a keyframe request in the zoff format; returns how many. */
static int count_requests(uint64_t *last_ms, int *too_soon)
{
    int count = 0;

    for (int i = 0; i < g_wire_count; ++i) {
        const WirePacket *w = &g_wire[i];

        if (!w->lossless || w->to != &g_peers[0]) {
            continue;
        }

        CHECK(w->length == 2 && w->data[0] == 172 && w->data[1] == 0,
              "B sent a lossless packet of %zu bytes starting {%u, %u}, not the keyframe request {172, 0}",
              w->length, (unsigned)w->data[0], (unsigned)(w->length > 1 ? w->data[1] : 0));
        ++count;

        if (*last_ms != 0 && g_now_ms - *last_ms < 1000) {
            ++*too_soon;
        }

        *last_ms = g_now_ms;
    }

    return count;
}

static void test_keyframe_recovery(void)
{
    const int failures_before = g_failures;
    Call c;

    /* The comm channel is registered with the other packet handlers, and removed with them. */
    call_start(&c);
    CHECK(g_peers[1].tox.friend_lossless_packet_callback_per_pktid[172] != NULL,
          "rtp_allow_receiving did not register a handler for the comm channel (172)");

    /* A request on it makes the next frame a keyframe, once; anything else on it does not. */
    Losses none = {0, {-1, -1, -1, -1}, {-1, -1, -1, -1}};
    for (int n = 0; n < 3; ++n) {
        none.frame = n;
        call_frame(&c, n, drop_listed, &none);
    }

    static const uint8_t not_requests[][3] = {{172, 1, 0}, {172, 3, 0}, {172, 4, 0}};
    for (size_t i = 0; i < sizeof(not_requests) / sizeof(not_requests[0]); ++i) {
        tox_friend_lossless_packet_cb *cb = g_peers[0].tox.friend_lossless_packet_callback_per_pktid[172];
        if (cb != NULL) {
            cb(&g_peers[0].tox, 0, not_requests[i], 2, NULL);
            cb(&g_peers[0].tox, 0, not_requests[i], 1, NULL);
        }
        none.frame = 3 + (int)i;
        CHECK(!call_frame(&c, 3 + (int)i, drop_listed, &none), "{172, %u} (not a keyframe request) made a keyframe",
              (unsigned)not_requests[i][1]);
    }

    static const uint8_t request[2] = {172, 0};
    tox_friend_lossless_packet_cb *cb = g_peers[0].tox.friend_lossless_packet_callback_per_pktid[172];
    CHECK(cb != NULL, "no comm channel handler on the sending side");
    if (cb != NULL) {
        cb(&g_peers[0].tox, 5, request, sizeof(request), NULL); /* no call with friend 5 */
        none.frame = 6;
        CHECK(!call_frame(&c, 6, drop_listed, &none), "a request from a friend not in a call made a keyframe");
        cb(&g_peers[0].tox, 0, request, sizeof(request), NULL);
    }
    none.frame = 7;
    CHECK(call_frame(&c, 7, drop_listed, &none), "a keyframe request {172, 0} was not answered with a keyframe");
    none.frame = 8;
    CHECK(!call_frame(&c, 8, drop_listed, &none), "a keyframe request was answered more than once");
    rtp_stop_receiving(&g_peers[1].tox);
    CHECK(g_peers[1].tox.friend_lossless_packet_callback_per_pktid[172] == NULL,
          "rtp_stop_receiving left the comm channel handler in place");
    call_end(&c);

    /* The call's first keyframe lost whole: B asks for another with the first frame it gets. */
    call_start(&c);
    Losses first_lost = {0, {-1, -1, -1, -1}, {0, -1, -1, -1}};
    uint64_t last_request = 0;
    int too_soon = 0;
    int requests = 0;
    int first_shown_at = -1;

    for (int n = 0; n < 10; ++n) {
        g_now_ms += 33;
        first_lost.frame = n;
        call_frame(&c, n, drop_listed, &first_lost);
        requests += count_requests(&last_request, &too_soon);

        if (first_shown_at < 0 && g_shown > 0) {
            first_shown_at = n;
        }

        deliver(NULL, NULL);
    }

    CHECK(requests == 1 && first_shown_at >= 1 && first_shown_at <= 3 && g_shown_broken_at < 0,
          "with the first keyframe lost, B sent %d requests and showed its first picture at frame %d (broken at %d)",
          requests, first_shown_at, g_shown_broken_at);
    call_end(&c);

    /* A piece of frames 20, 21 and 22 lost (rtp.m hands 20 on, incomplete, when 23 needs its slot), then over a
     * second later frame 60 lost whole: B asks at once, holds the last whole picture, and A answers with a keyframe;
     * B never shows a picture the whole stream would not have shown. */
    call_start(&c);
    Losses losses = {0, {20, 21, 22, -1}, {60, -1, -1, -1}};
    last_request = 0;
    too_soon = 0;
    requests = 0;
    int answered_at[2] = {-1, -1};
    int shown_before = 0;

    for (int n = 0; n < 90; ++n) {
        g_now_ms += 33;
        losses.frame = n;
        const bool key = call_frame(&c, n, drop_listed, &losses);
        const int asked = count_requests(&last_request, &too_soon);
        requests += asked;

        if (key && n > 20 && n < 60 && answered_at[0] < 0) {
            answered_at[0] = n;
        }

        if (key && n > 60 && answered_at[1] < 0) {
            answered_at[1] = n;
        }

        if (n == 19) {
            shown_before = g_shown;
        }

        deliver(NULL, NULL); /* B's requests reach A before its next frame */
    }

    CHECK(g_shown_broken_at < 0, "B showed a picture decoded from damaged frames (first at frame %d)",
          g_shown_broken_at);
    CHECK(requests == 2 && too_soon == 0, "B sent %d keyframe requests (%d within 1000 ms of the last), not one "
          "for each of the two losses", requests, too_soon);
    CHECK(answered_at[0] >= 24 && answered_at[0] <= 25 && answered_at[1] >= 61 && answered_at[1] <= 63,
          "A answered the requests with keyframes at frames %d and %d, not within two frames of them",
          answered_at[0], answered_at[1]);
    CHECK(g_shown >= shown_before + 70 - 6, "B showed %d frames from frame 20 on, of 70", g_shown - shown_before);
    call_end(&c);

    /* A peer that does not answer (an older toxav): after 1.5 s the frames are decoded as they come. Frames 50 ms
     * apart, so the sender's own keyframe (every 40 frames) comes after the fuse. */
    call_start(&c);
    tox_callback_friend_lossless_packet_per_pktid(&g_peers[0].tox, NULL, 172);
    Losses fuse = {0, {41, -1, -1, -1}, {-1, -1, -1, -1}};
    last_request = 0;
    too_soon = 0;
    requests = 0;
    int held_from = -1;
    int shown_again_at = -1;
    int shown_at_41 = 0;

    for (int n = 0; n < 80; ++n) {
        g_now_ms += 50;
        fuse.frame = n;
        call_frame(&c, n, drop_listed, &fuse);
        requests += count_requests(&last_request, &too_soon);

        if (n == 41) {
            held_from = n;
            shown_at_41 = g_shown;
        } else if (held_from >= 0 && shown_again_at < 0 && g_shown > shown_at_41) {
            shown_again_at = n;
        }

        deliver(NULL, NULL);
    }

    CHECK(shown_again_at >= 0 && (shown_again_at - 42) * 50 >= 1450 && (shown_again_at - 42) * 50 <= 1600,
          "with no answer, frames were shown again %d ms after the damage, not after the 1.5 s fuse",
          shown_again_at < 0 ? -1 : (shown_again_at - 42) * 50);
    CHECK(requests == 2 && too_soon == 0, "with no answer, B sent %d requests in 1.9 s (%d too soon), not one a "
          "second while the picture was held", requests, too_soon);
    call_end(&c);

    if (g_failures == failures_before) {
        printf("video: B asks for a keyframe on damage ({172, 0}, at most once a second) and holds the last whole "
               "picture, A answers within a frame; without an answer the fuse lets frames through after 1.5 s\n");
    }
}

int main(void)
{
    test_audio_cbr();
    test_audio_fec();
    test_video_sender();
    test_keyframe_recovery();

    if (g_failures != 0) {
        printf("%d check(s) failed\n", g_failures);
        return 1;
    }

    return 0;
}
