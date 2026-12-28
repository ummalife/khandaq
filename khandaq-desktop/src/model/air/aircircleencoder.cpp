/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "aircircleencoder.h"

#include "airmp4boxes.h"
#include "airvoicedecoder.h"

#include <QDebug>
#include <QFile>

#include <algorithm>
#include <cstring>
#include <functional>
#include <limits>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavcodec/avcodec.h>
#include <libavutil/avutil.h>
#include <libavutil/frame.h>
#pragma GCC diagnostic pop
}

#include <x264.h>

namespace AirCircleEncoder {

namespace {
using namespace Air::VideoMessage;

/** The pictures' timescale in the file: 512 a picture at 30 a second, as FFmpeg writes MP4. */
constexpr uint32_t videoTicksPerPicture = 512;
/** The pictures start a picture that needs no other every two seconds. */
constexpr int keyintSeconds = 2;
const QString partSuffix = QStringLiteral(".part");

/** The parameters of x264 for format; false when x264 does not take them. */
bool trackParams(const Format& format, x264_param_t* param)
{
    if (format.width < 2 || format.height < 2 || format.width % 2 != 0 || format.height % 2 != 0
        || format.kbps <= 0 || format.maxKbps < format.kbps) {
        return false;
    }
    // veryfast: a minute of 480 by 480 codes on any computer faster than it plays, on one thread.
    if (x264_param_default_preset(param, "veryfast", nullptr) < 0) {
        return false;
    }
    param->i_csp = X264_CSP_I420;
    param->i_width = format.width;
    param->i_height = format.height;
    param->i_fps_num = static_cast<uint32_t>(fps);
    param->i_fps_den = 1;
    param->i_timebase_num = 1;
    param->i_timebase_den = static_cast<uint32_t>(fps);
    param->b_vfr_input = 0;
    // One thread for up to 720 lines: the recording goes on beside it; KHANDAQ (task 55): four for
    // a video of Full HD (Format::threads). A count fixed in advance, and x264 deterministic, so
    // that every build codes the same bytes.
    param->i_threads = format.threads;
    param->b_sliced_threads = 0;
    param->b_deterministic = 1;
    param->i_keyint_max = fps * keyintSeconds;
    // No B pictures: the order of decoding is the order of showing, and the file needs no ctts.
    param->i_bframe = 0;
    param->rc.i_rc_method = X264_RC_ABR;
    param->rc.i_bitrate = format.kbps;
    param->rc.i_vbv_max_bitrate = format.maxKbps;
    param->rc.i_vbv_buffer_size = format.maxKbps;
    param->i_level_idc = format.level;
    // Lengths before the units, for MP4; the parameter sets go into avcC, and x264's notice of
    // itself, which the headers carry, into no file.
    param->b_annexb = 0;
    param->b_repeat_headers = 0;
    param->b_aud = 0;
    param->i_log_level = X264_LOG_NONE;
    return x264_param_apply_profile(param, "main") >= 0;
}

/** The NAL unit types of a picture that go into a sample: its slices. */
bool isSlice(int type)
{
    return type == NAL_SLICE || type == NAL_SLICE_IDR;
}

/** A unit as x264 gives it with its length first, without the length. */
QByteArray unitBody(const x264_nal_t& nal)
{
    if (nal.i_payload <= 4) {
        return QByteArray();
    }
    return QByteArray(reinterpret_cast<const char*>(nal.p_payload) + 4, nal.i_payload - 4);
}

/** Everything FFmpeg allocates to decode the pictures again, freed in one place. */
struct Decoding
{
    AVCodecContext* codec = nullptr;
    AVFrame* frame = nullptr;
    AVPacket* packet = nullptr;

    Decoding() = default;
    ~Decoding()
    {
        av_packet_free(&packet);
        av_frame_free(&frame);
        avcodec_free_context(&codec);
    }
    Decoding(const Decoding&) = delete;
    Decoding& operator=(const Decoding&) = delete;
};

/** Every picture the decoder has ready goes to the track; false on an error. */
bool drainPictures(Decoding& decoding, VideoTrack* track)
{
    while (true) {
        const int got = avcodec_receive_frame(decoding.codec, decoding.frame);
        if (got == AVERROR(EAGAIN) || got == AirVoiceDecoder::endOfFile) {
            return true;
        }
        if (got < 0) {
            return false;
        }
        const AVFrame* const frame = decoding.frame;
        const bool fits = frame->width == track->video().width && frame->height == track->video().height
                          && (frame->format == AV_PIX_FMT_YUV420P
                              || frame->format == AV_PIX_FMT_YUVJ420P);
        const bool added = fits
                           && track->add(frame->data[0], frame->linesize[0], frame->data[1],
                                         frame->linesize[1], frame->data[2], frame->linesize[2]);
        av_frame_unref(decoding.frame);
        if (!added) {
            return false;
        }
    }
}

/** The chunks of a track: the samples of each, in order, and where the first of each is. */
struct Chunk
{
    uint32_t first = 0;
    uint32_t count = 0;
};

/** The sizes of samples, for stsz. */
template <typename Sizes>
void sampleSizes(AirMp4::Boxes& out, const Sizes& sizes, uint32_t count)
{
    const int stsz = out.openFull("stsz", 0, 0);
    out.u32(0);
    out.u32(count);
    for (uint32_t i = 0; i < count; ++i) {
        out.u32(static_cast<uint32_t>(sizes[i].size()));
    }
    out.close(stsz);
}

/** The video trak: avc1 with its avcC, one picture every 512 ticks of 15360 a second. */
void writeVideoTrak(AirMp4::Boxes& out, const Video& video, const QByteArray& config,
                    uint32_t movieTimescale, const std::vector<uint32_t>& chunkCounts,
                    const std::vector<uint32_t>& chunkOffsets)
{
    const auto pictures = static_cast<uint32_t>(video.samples.size());
    const auto width = static_cast<uint32_t>(video.width);
    const auto height = static_cast<uint32_t>(video.height);
    const uint32_t timescale = videoTicksPerPicture * static_cast<uint32_t>(video.fps);
    const uint64_t movieLength =
        static_cast<uint64_t>(pictures) * movieTimescale / static_cast<uint64_t>(video.fps);

    const int trak = out.open("trak");
    const int tkhd = out.openFull("tkhd", 0, 0x000003); // enabled, in the movie
    out.u32(0);
    out.u32(0);
    out.u32(1); // track 1
    out.u32(0);
    out.u32(static_cast<uint32_t>(movieLength));
    out.zeros(8);
    out.u16(0); // layer
    out.u16(0); // alternate group
    out.u16(0); // volume: none for pictures
    out.u16(0);
    out.matrix(); // upright: the turn is in the pixels
    out.u32(width << 16);
    out.u32(height << 16);
    out.close(tkhd);

    const int mdia = out.open("mdia");
    const int mdhd = out.openFull("mdhd", 0, 0);
    out.u32(0);
    out.u32(0);
    out.u32(timescale);
    out.u32(pictures * videoTicksPerPicture);
    out.u16(0x55C4); // "und"
    out.u16(0);
    out.close(mdhd);
    const int hdlr = out.openFull("hdlr", 0, 0);
    out.u32(0);
    out.type("vide");
    out.zeros(12);
    out.raw(QByteArray("VideoHandler", 13)); // with its terminating zero
    out.close(hdlr);

    const int minf = out.open("minf");
    const int vmhd = out.openFull("vmhd", 0, 0x000001);
    out.u16(0); // graphics mode: copy
    out.zeros(6);
    out.close(vmhd);
    const int dinf = out.open("dinf");
    const int dref = out.openFull("dref", 0, 0);
    out.u32(1);
    const int url = out.openFull("url ", 0, 0x000001); // the data is in this file
    out.close(url);
    out.close(dref);
    out.close(dinf);

    const int stbl = out.open("stbl");
    const int stsd = out.openFull("stsd", 0, 0);
    out.u32(1);
    const int avc1 = out.open("avc1");
    out.zeros(6);
    out.u16(1); // data reference
    out.zeros(16);
    out.u16(static_cast<uint16_t>(width));
    out.u16(static_cast<uint16_t>(height));
    out.u32(0x00480000); // 72 dpi
    out.u32(0x00480000);
    out.u32(0);
    out.u16(1);     // one picture a sample
    out.zeros(32);  // no name of a compressor
    out.u16(0x18);  // colour, no alpha
    out.u16(0xFFFF);
    const int avcC = out.open("avcC");
    out.raw(config);
    out.close(avcC);
    out.close(avc1);
    out.close(stsd);

    const int stts = out.openFull("stts", 0, 0);
    out.u32(1);
    out.u32(pictures);
    out.u32(videoTicksPerPicture);
    out.close(stts);
    const int stss = out.openFull("stss", 0, 0);
    const auto keys = static_cast<uint32_t>(std::count(video.keys.begin(), video.keys.end(), true));
    out.u32(keys);
    for (uint32_t i = 0; i < pictures; ++i) {
        if (video.keys[i]) {
            out.u32(i + 1);
        }
    }
    out.close(stss);
    out.chunkSamples(chunkCounts);
    sampleSizes(out, video.samples, pictures);
    out.chunkOffsets(chunkOffsets);
    out.close(stbl);
    out.close(minf);
    out.close(mdia);
    out.close(trak);
}

/** The movie of a circle: ftyp and moov, its chunks where offsets say. */
QByteArray header(const Video& video, const QByteArray& config, const AirVoiceEncoder::Aac& sound,
                  int sampleRate, const AirVoiceEncoder::AacSpan& span,
                  const std::vector<uint32_t>& videoCounts,
                  const std::vector<uint32_t>& videoOffsets,
                  const std::vector<uint32_t>& soundCounts,
                  const std::vector<uint32_t>& soundOffsets)
{
    const auto rate = static_cast<uint32_t>(sampleRate);
    const uint64_t videoLength = static_cast<uint64_t>(video.samples.size()) * rate
                                 / static_cast<uint64_t>(video.fps);
    const auto length = static_cast<uint32_t>(std::max<uint64_t>(videoLength, span.shown));

    AirMp4::Boxes out;
    const int ftyp = out.open("ftyp");
    out.type("isom");
    out.u32(0x200);
    out.type("isom");
    out.type("iso2");
    out.type("avc1");
    out.type("mp41");
    out.close(ftyp);

    const int moov = out.open("moov");
    const int mvhd = out.openFull("mvhd", 0, 0);
    // No times: a circle does not say when it was recorded beyond its message.
    out.u32(0);
    out.u32(0);
    // The timescale of the sound: Android before 10 reads the start of the sound's edit in it.
    out.u32(rate);
    out.u32(length);
    out.u32(0x00010000); // rate 1.0
    out.u16(0x0100);     // volume 1.0
    out.zeros(10);
    out.matrix();
    out.zeros(24);
    out.u32(3); // the next track
    out.close(mvhd);
    writeVideoTrak(out, video, config, rate, videoCounts, videoOffsets);
    AirVoiceEncoder::writeAudioTrak(out, sound, sampleRate, span, 2, audioKbps * 1000,
                                    soundCounts, soundOffsets);
    out.close(moov);
    return out.bytes;
}

/** Splits the samples of a track into the chunks of each second. */
std::vector<Chunk> chunksBySecond(uint32_t count, const std::function<uint32_t(uint32_t)>& second)
{
    std::vector<Chunk> chunks;
    uint32_t current = std::numeric_limits<uint32_t>::max();
    for (uint32_t i = 0; i < count; ++i) {
        const uint32_t at = second(i);
        if (chunks.empty() || at != current) {
            current = at;
            Chunk chunk;
            chunk.first = i;
            chunks.push_back(chunk);
        }
        ++chunks.back().count;
    }
    return chunks;
}
} // namespace

bool canEncode()
{
    // x264 is linked; what can be missing is FFmpeg's part.
    return AirVoiceEncoder::canEncode() && avcodec_find_decoder(AV_CODEC_ID_H264) != nullptr;
}

Format Format::circle(int kbps)
{
    Format made;
    made.width = sidePx;
    made.height = sidePx;
    made.kbps = kbps;
    made.maxKbps = kbps * videoMaxKbps / videoKbps;
    made.level = 31;
    return made;
}

VideoSettings videoSettings(int kbps)
{
    return videoSettings(Format::circle(kbps));
}

VideoSettings videoSettings(const Format& format)
{
    VideoSettings settings;
    x264_param_t param;
    if (!trackParams(format, &param)) {
        return settings;
    }
    x264_t* const encoder = x264_encoder_open(&param);
    if (!encoder) {
        return settings;
    }
    x264_param_t used;
    x264_encoder_parameters(encoder, &used);
    x264_nal_t* nals = nullptr;
    int count = 0;
    if (x264_encoder_headers(encoder, &nals, &count) >= 0) {
        for (int i = 0; i < count; ++i) {
            if (nals[i].i_type == NAL_SPS) {
                const QByteArray sps = unitBody(nals[i]);
                if (sps.size() > 3) {
                    settings.profileIdc = static_cast<uint8_t>(sps[1]);
                    settings.levelIdc = static_cast<uint8_t>(sps[3]);
                }
            }
        }
    }
    x264_encoder_close(encoder);
    settings.open = true;
    settings.width = used.i_width;
    settings.height = used.i_height;
    settings.fpsNum = static_cast<int>(used.i_fps_num);
    settings.fpsDen = static_cast<int>(used.i_fps_den);
    settings.bitrateKbps = used.rc.i_bitrate;
    settings.maxBitrateKbps = used.rc.i_vbv_max_bitrate;
    settings.bufferKbits = used.rc.i_vbv_buffer_size;
    settings.bFrames = used.i_bframe;
    settings.keyintMax = used.i_keyint_max;
    settings.annexB = used.b_annexb != 0;
    settings.repeatHeaders = used.b_repeat_headers != 0;
    settings.threads = used.i_threads;
    return settings;
}

qint64 Video::lengthMs() const
{
    return fps > 0 ? static_cast<qint64>(samples.size()) * 1000 / fps : 0;
}

struct VideoTrack::State
{
    x264_t* encoder = nullptr;
    Video video;
    int added = 0;
    bool finished = false;
    bool failed = false;

    /** Keeps the slices of what x264 handed out as one sample. */
    void keep(const x264_nal_t* nals, int count, const x264_picture_t& out)
    {
        QByteArray sample;
        for (int i = 0; i < count; ++i) {
            if (isSlice(nals[i].i_type)) {
                sample.append(reinterpret_cast<const char*>(nals[i].p_payload), nals[i].i_payload);
            }
        }
        if (sample.isEmpty()) {
            return;
        }
        video.samples.push_back(sample);
        video.keys.push_back(out.b_keyframe != 0);
    }
};

VideoTrack::VideoTrack(int kbps)
    : VideoTrack(Format::circle(kbps))
{
}

VideoTrack::VideoTrack(const Format& format)
    : state(new State)
{
    state->video.width = format.width;
    state->video.height = format.height;
    state->video.fps = fps;
    x264_param_t param;
    if (!trackParams(format, &param)) {
        return;
    }
    state->encoder = x264_encoder_open(&param);
    if (!state->encoder) {
        return;
    }
    x264_nal_t* nals = nullptr;
    int count = 0;
    if (x264_encoder_headers(state->encoder, &nals, &count) < 0) {
        x264_encoder_close(state->encoder);
        state->encoder = nullptr;
        return;
    }
    for (int i = 0; i < count; ++i) {
        if (nals[i].i_type == NAL_SPS) {
            state->video.sps = unitBody(nals[i]);
        } else if (nals[i].i_type == NAL_PPS) {
            state->video.pps = unitBody(nals[i]);
        }
    }
    if (state->video.sps.isEmpty() || state->video.pps.isEmpty()) {
        x264_encoder_close(state->encoder);
        state->encoder = nullptr;
    }
}

VideoTrack::~VideoTrack()
{
    if (state->encoder) {
        x264_encoder_close(state->encoder);
    }
}

bool VideoTrack::isOpen() const
{
    return state->encoder != nullptr && !state->finished && !state->failed;
}

bool VideoTrack::add(const uint8_t* y, int yStride, const uint8_t* u, int uStride, const uint8_t* v,
                     int vStride)
{
    if (!isOpen() || !y || !u || !v || yStride < state->video.width || uStride < state->video.width / 2
        || vStride < state->video.width / 2) {
        return false;
    }
    x264_picture_t in;
    x264_picture_init(&in);
    in.img.i_csp = X264_CSP_I420;
    in.img.i_plane = 3;
    // x264 reads the planes only.
    in.img.plane[0] = const_cast<uint8_t*>(y);
    in.img.plane[1] = const_cast<uint8_t*>(u);
    in.img.plane[2] = const_cast<uint8_t*>(v);
    in.img.i_stride[0] = yStride;
    in.img.i_stride[1] = uStride;
    in.img.i_stride[2] = vStride;
    in.i_pts = state->added;
    x264_picture_t out;
    x264_nal_t* nals = nullptr;
    int count = 0;
    if (x264_encoder_encode(state->encoder, &nals, &count, &in, &out) < 0) {
        state->failed = true;
        return false;
    }
    ++state->added;
    state->keep(nals, count, out);
    return true;
}

bool VideoTrack::finish()
{
    if (!isOpen()) {
        return false;
    }
    while (x264_encoder_delayed_frames(state->encoder) > 0) {
        x264_picture_t out;
        x264_nal_t* nals = nullptr;
        int count = 0;
        if (x264_encoder_encode(state->encoder, &nals, &count, nullptr, &out) < 0) {
            state->failed = true;
            return false;
        }
        state->keep(nals, count, out);
    }
    state->finished = true;
    x264_encoder_close(state->encoder);
    state->encoder = nullptr;
    return static_cast<int>(state->video.samples.size()) == state->added;
}

int VideoTrack::added() const
{
    return state->added;
}

const Video& VideoTrack::video() const
{
    return state->video;
}

Video VideoTrack::take()
{
    Video taken = std::move(state->video);
    state->video = Video();
    state->video.width = taken.width;
    state->video.height = taken.height;
    state->video.fps = fps;
    return taken;
}

QByteArray avcConfig(const QByteArray& sps, const QByteArray& pps)
{
    if (sps.size() < 4 || pps.isEmpty() || sps.size() > 0xFFFF || pps.size() > 0xFFFF) {
        return QByteArray();
    }
    AirMp4::Boxes out;
    out.u8(1); // configurationVersion
    out.u8(static_cast<uint8_t>(sps[1])); // profile
    out.u8(static_cast<uint8_t>(sps[2])); // its compatibility
    out.u8(static_cast<uint8_t>(sps[3])); // level
    out.u8(0xFF); // lengths of 4 bytes
    out.u8(0xE1); // one SPS
    out.u16(static_cast<uint32_t>(sps.size()));
    out.raw(sps);
    out.u8(1); // one PPS
    out.u16(static_cast<uint32_t>(pps.size()));
    out.raw(pps);
    return out.bytes;
}

QByteArray mp4(const Video& video, const AirVoiceEncoder::Aac& sound, int sampleRate,
               uint32_t soundSamples)
{
    const QByteArray config = avcConfig(video.sps, video.pps);
    const auto pictures = static_cast<uint32_t>(video.samples.size());
    const AirVoiceEncoder::AacSpan span = AirVoiceEncoder::spanOf(sound, soundSamples);
    if (config.isEmpty() || pictures == 0 || video.keys.size() != video.samples.size()
        || !video.keys.front() || video.fps <= 0 || video.width <= 0 || video.height <= 0 || sampleRate <= 0
        || span.shown == 0 || span.frames > sound.frames.size()) {
        return QByteArray();
    }
    uint64_t data = 0;
    for (const QByteArray& sample : video.samples) {
        data += static_cast<uint64_t>(sample.size());
    }
    for (uint32_t i = 0; i < span.frames; ++i) {
        data += static_cast<uint64_t>(sound.frames[i].size());
    }
    // A circle is at most a minute and some megabytes, a video of the camera ten minutes and some
    // hundred: one mdat of a 32-bit size holds either.
    if (data + 8 > std::numeric_limits<uint32_t>::max() / 2) {
        return QByteArray();
    }

    // Each second's pictures, then the sound of that second: a reader that plays the file from
    // its start finds the two side by side.
    const auto fpsCount = static_cast<uint32_t>(video.fps);
    const std::vector<Chunk> videoChunks =
        chunksBySecond(pictures, [fpsCount](uint32_t i) { return i / fpsCount; });
    const auto frameSize = static_cast<uint64_t>(sound.frameSize);
    const auto priming = static_cast<uint64_t>(sound.priming);
    const auto rate = static_cast<uint64_t>(sampleRate);
    const std::vector<Chunk> soundChunks =
        chunksBySecond(span.frames, [frameSize, priming, rate](uint32_t i) {
            const uint64_t at = static_cast<uint64_t>(i) * frameSize;
            return static_cast<uint32_t>((at > priming ? at - priming : 0) / rate);
        });

    std::vector<uint32_t> videoCounts;
    std::vector<uint32_t> soundCounts;
    for (const Chunk& chunk : videoChunks) {
        videoCounts.push_back(chunk.count);
    }
    for (const Chunk& chunk : soundChunks) {
        soundCounts.push_back(chunk.count);
    }
    // The header keeps its size whatever offsets it holds: built once to learn where the data
    // starts, then with them.
    std::vector<uint32_t> videoOffsets(videoChunks.size(), 0);
    std::vector<uint32_t> soundOffsets(soundChunks.size(), 0);
    const QByteArray sized = header(video, config, sound, sampleRate, span, videoCounts,
                                    videoOffsets, soundCounts, soundOffsets);

    QByteArray payload;
    payload.reserve(static_cast<int>(data));
    const uint32_t start = static_cast<uint32_t>(sized.size()) + 8;
    const size_t seconds = std::max(videoChunks.size(), soundChunks.size());
    size_t nextVideo = 0;
    size_t nextSound = 0;
    for (size_t second = 0; second < seconds; ++second) {
        if (nextVideo < videoChunks.size()) {
            const Chunk& chunk = videoChunks[nextVideo++];
            videoOffsets[nextVideo - 1] = start + static_cast<uint32_t>(payload.size());
            for (uint32_t i = 0; i < chunk.count; ++i) {
                payload.append(video.samples[chunk.first + i]);
            }
        }
        if (nextSound < soundChunks.size()) {
            const Chunk& chunk = soundChunks[nextSound++];
            soundOffsets[nextSound - 1] = start + static_cast<uint32_t>(payload.size());
            for (uint32_t i = 0; i < chunk.count; ++i) {
                payload.append(sound.frames[chunk.first + i]);
            }
        }
    }
    QByteArray file = header(video, config, sound, sampleRate, span, videoCounts, videoOffsets,
                             soundCounts, soundOffsets);
    if (file.size() != sized.size()) {
        return QByteArray();
    }
    AirMp4::Boxes mdat;
    mdat.u32(static_cast<uint32_t>(payload.size()) + 8);
    mdat.type("mdat");
    file.append(mdat.bytes);
    file.append(payload);
    return file;
}

bool recode(const Video& video, int kbps, Video* out)
{
    const QByteArray config = avcConfig(video.sps, video.pps);
    const AVCodec* const decoder = avcodec_find_decoder(AV_CODEC_ID_H264);
    if (!out || config.isEmpty() || !decoder || video.samples.empty()) {
        return false;
    }
    Decoding decoding;
    decoding.codec = avcodec_alloc_context3(decoder);
    decoding.frame = av_frame_alloc();
    decoding.packet = av_packet_alloc();
    if (!decoding.codec || !decoding.frame || !decoding.packet) {
        return false;
    }
    decoding.codec->extradata =
        static_cast<uint8_t*>(av_mallocz(static_cast<size_t>(config.size())
                                         + AV_INPUT_BUFFER_PADDING_SIZE));
    if (!decoding.codec->extradata) {
        return false;
    }
    std::memcpy(decoding.codec->extradata, config.constData(), static_cast<size_t>(config.size()));
    decoding.codec->extradata_size = config.size();
    decoding.codec->thread_count = 1;
    if (avcodec_open2(decoding.codec, decoder, nullptr) < 0) {
        return false;
    }
    // The pictures keep their size: a circle's square, or a video of the camera's.
    Format format = Format::circle(kbps);
    format.width = video.width;
    format.height = video.height;
    VideoTrack track(format);
    if (!track.isOpen()) {
        return false;
    }
    for (const QByteArray& sample : video.samples) {
        if (av_new_packet(decoding.packet, sample.size()) < 0) {
            return false;
        }
        std::memcpy(decoding.packet->data, sample.constData(), static_cast<size_t>(sample.size()));
        const bool sent = avcodec_send_packet(decoding.codec, decoding.packet) >= 0;
        av_packet_unref(decoding.packet);
        if (!sent || !drainPictures(decoding, &track)) {
            return false;
        }
    }
    if (avcodec_send_packet(decoding.codec, nullptr) < 0 || !drainPictures(decoding, &track)
        || track.added() != static_cast<int>(video.samples.size()) || !track.finish()) {
        return false;
    }
    *out = track.take();
    return true;
}

Outcome write(const Video& video, const std::vector<int16_t>& samples, int sampleRate,
              const QString& path, qint64 cap)
{
    if (video.samples.empty() || samples.empty() || path.isEmpty() || QFile::exists(path)
        || samples.size() > std::numeric_limits<uint32_t>::max() / 2 || !canEncode()) {
        return Outcome::Failed;
    }
    AirVoiceEncoder::Aac sound;
    if (!AirVoiceEncoder::codeAac(samples, sampleRate, audioKbps * 1000, &sound)) {
        qWarning() << "A video message could not be coded: the sound";
        return Outcome::Failed;
    }
    const auto soundSamples = static_cast<uint32_t>(samples.size());
    QByteArray file = mp4(video, sound, sampleRate, soundSamples);
    if (file.isEmpty()) {
        qWarning() << "A video message could not be put together";
        return Outcome::Failed;
    }
    if (file.size() > cap) {
        // Made once more at the lower rate (section 2); the pictures are the ones recorded.
        Video again;
        if (!recode(video, retryVideoKbps, &again)) {
            qWarning() << "A video message over the cap could not be coded again";
            return Outcome::Failed;
        }
        file = mp4(again, sound, sampleRate, soundSamples);
        if (file.isEmpty()) {
            return Outcome::Failed;
        }
        if (file.size() > cap) {
            return Outcome::TooLarge;
        }
    }
    const QString partPath = path + partSuffix;
    QFile::remove(partPath);
    QFile part(partPath);
    bool written =
        part.open(QIODevice::WriteOnly | QIODevice::NewOnly) && part.write(file) == file.size();
    part.close();
    written = written && part.error() == QFileDevice::NoError;
    if (!written || !QFile::rename(partPath, path)) {
        qWarning() << "A video message could not be written";
        QFile::remove(partPath);
        return Outcome::Failed;
    }
    return Outcome::Written;
}

} // namespace AirCircleEncoder
