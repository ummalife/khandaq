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

#include "airvoicedecoder.h"

#include <QDebug>
#include <QElapsedTimer>
#include <QFile>

#include <cerrno>
#include <cmath>
#include <cstring>
#include <memory>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/mem.h>
#include <libavutil/samplefmt.h>
#pragma GCC diagnostic pop
}

namespace AirVoiceDecoder {

namespace {
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
static_assert(endOfFile == AVERROR_EOF, "the end of a file as FFmpeg says it");
#pragma GCC diagnostic pop

// The file comes from another person, so what is read in-process is kept small. A note held whole
// in memory takes 2 bytes a sample: 15 minutes at 48 kHz is under 90 MB. Anything past these limits
// is not a voice note the phones send, and it is left to the system player.
constexpr qint64 longestSeconds = 15 * 60;
constexpr int highestSampleRate = 48000;
constexpr int mostChannels = 8;
constexpr qint64 largestFileBytes = 32LL * 1024 * 1024;
constexpr int ioBufferSize = 32 * 1024;

/**
 * KHANDAQ (media seek, 30.11.2026): an audio file is read a piece at a time, so its size and length
 * are free; its rate stays one an output plays.
 */
constexpr int highestFileSampleRate = 192000;
constexpr int mostFileStreams = 8;
/** KHANDAQ (MED-04): the tracks of a video, as its pictures are read (AirVideoFrame). */
constexpr int mostVideoStreams = 16;
/**
 * How far before the frame asked for a seek starts the decoder, in ms: an AAC frame is shaped by
 * the one before it, so a frame decoded right after a seek is not what a reading from the start
 * gives.
 */
constexpr qint64 prerollMs = 100;
/** A seek forward by no more than this reads on to the frame rather than seeking, in ms. */
constexpr qint64 readOnMs = 3000;

/** The voice notes of the phones: M4A with AAC. */
const char* const voiceFormats = "mov,mp4,m4a,3gp,3g2,mj2";
const char* const voiceCodecs = "aac";

/**
 * KHANDAQ (media seek, 30.11.2026): an audio file by its extension: the demuxer that reads it, the
 * formats and the codecs FFmpeg may open in it, and the codecs one of which it carries.
 */
struct AudioKind
{
    const char* extension;
    const char* demuxer;
    const char* formats;
    const char* codecs;
    AVCodecID ids[4];
};

const AudioKind audioKinds[] = {
    {"m4a", "mov", voiceFormats, "aac,alac", {AV_CODEC_ID_AAC, AV_CODEC_ID_ALAC, AV_CODEC_ID_NONE}},
    {"m4b", "mov", voiceFormats, "aac,alac", {AV_CODEC_ID_AAC, AV_CODEC_ID_ALAC, AV_CODEC_ID_NONE}},
    {"aac", "aac", "aac", "aac", {AV_CODEC_ID_AAC, AV_CODEC_ID_NONE}},
    {"mp3", "mp3", "mp3", "mp3,mp3float", {AV_CODEC_ID_MP3, AV_CODEC_ID_NONE}},
    {"wav",
     "wav",
     "wav",
     "pcm_s16le,pcm_s24le,pcm_f32le,pcm_u8",
     {AV_CODEC_ID_PCM_S16LE, AV_CODEC_ID_PCM_S24LE, AV_CODEC_ID_PCM_F32LE, AV_CODEC_ID_PCM_U8}},
    {"aif",
     "aiff",
     "aiff",
     "pcm_s16be,pcm_s24be",
     {AV_CODEC_ID_PCM_S16BE, AV_CODEC_ID_PCM_S24BE, AV_CODEC_ID_NONE}},
    {"aiff",
     "aiff",
     "aiff",
     "pcm_s16be,pcm_s24be",
     {AV_CODEC_ID_PCM_S16BE, AV_CODEC_ID_PCM_S24BE, AV_CODEC_ID_NONE}},
    {"aifc",
     "aiff",
     "aiff",
     "pcm_s16be,pcm_s24be",
     {AV_CODEC_ID_PCM_S16BE, AV_CODEC_ID_PCM_S24BE, AV_CODEC_ID_NONE}},
    {"caf",
     "caf",
     "caf",
     "aac,alac,pcm_s16le,pcm_s16be",
     {AV_CODEC_ID_AAC, AV_CODEC_ID_ALAC, AV_CODEC_ID_PCM_S16LE, AV_CODEC_ID_PCM_S16BE}},
    {"flac", "flac", "flac", "flac", {AV_CODEC_ID_FLAC, AV_CODEC_ID_NONE}},
    {"ogg", "ogg", "ogg", "opus,vorbis", {AV_CODEC_ID_OPUS, AV_CODEC_ID_VORBIS, AV_CODEC_ID_NONE}},
    {"oga", "ogg", "ogg", "opus,vorbis", {AV_CODEC_ID_OPUS, AV_CODEC_ID_VORBIS, AV_CODEC_ID_NONE}},
    {"opus", "ogg", "ogg", "opus", {AV_CODEC_ID_OPUS, AV_CODEC_ID_NONE}},
};

/** The kind of an audio file by the extension of fileName, in any case; null for none. */
const AudioKind* audioKindOf(const QString& fileName)
{
    const int dot = fileName.lastIndexOf(QLatin1Char('.'));
    if (dot <= 0) {
        return nullptr;
    }
    const QString extension = fileName.mid(dot + 1).toLower();
    for (const AudioKind& kind : audioKinds) {
        if (extension == QLatin1String(kind.extension)) {
            return &kind;
        }
    }
    return nullptr;
}

/** Whether ids holds id. */
bool carries(const AudioKind& kind, AVCodecID id)
{
    for (const AVCodecID one : kind.ids) {
        if (one != AV_CODEC_ID_NONE && one == id) {
            return true;
        }
    }
    return false;
}

double sampleAt(const uint8_t* where, SampleKind kind)
{
    switch (kind) {
    case SampleKind::U8:
        return (static_cast<double>(*where) - 128.0) / 128.0;
    case SampleKind::S16: {
        int16_t value;
        std::memcpy(&value, where, sizeof(value));
        return value / 32768.0;
    }
    case SampleKind::S32: {
        int32_t value;
        std::memcpy(&value, where, sizeof(value));
        return value / 2147483648.0;
    }
    case SampleKind::Float: {
        float value;
        std::memcpy(&value, where, sizeof(value));
        return static_cast<double>(value);
    }
    case SampleKind::Double: {
        double value;
        std::memcpy(&value, where, sizeof(value));
        return value;
    }
    }
    return 0.0;
}

int bytesOf(SampleKind kind)
{
    switch (kind) {
    case SampleKind::U8:
        return 1;
    case SampleKind::S16:
        return 2;
    case SampleKind::S32:
    case SampleKind::Float:
        return 4;
    case SampleKind::Double:
        return 8;
    }
    return 1;
}

bool kindOf(AVSampleFormat format, SampleKind* kind)
{
    switch (av_get_packed_sample_fmt(format)) {
    case AV_SAMPLE_FMT_U8:
        *kind = SampleKind::U8;
        return true;
    case AV_SAMPLE_FMT_S16:
        *kind = SampleKind::S16;
        return true;
    case AV_SAMPLE_FMT_S32:
        *kind = SampleKind::S32;
        return true;
    case AV_SAMPLE_FMT_FLT:
        *kind = SampleKind::Float;
        return true;
    case AV_SAMPLE_FMT_DBL:
        *kind = SampleKind::Double;
        return true;
    default:
        return false;
    }
}

/** The sample at index of a frame of planes, as appendMono lays them out. */
const uint8_t* sampleOf(const uint8_t* const* planes, bool planar, int channels, int channel,
                        int index, int bytes)
{
    return planar ? planes[channel] + static_cast<size_t>(index) * static_cast<size_t>(bytes)
                  : planes[0]
                        + (static_cast<size_t>(index) * static_cast<size_t>(channels)
                           + static_cast<size_t>(channel))
                              * static_cast<size_t>(bytes);
}

int16_t sixteenBits(double value)
{
    return static_cast<int16_t>(std::lround(qBound(-1.0, value, 1.0) * 32767.0));
}

/** KHANDAQ (27.12.2026): setPacketLingerForTest. */
std::atomic<int>& packetLingerUs()
{
    static std::atomic<int> us{0};
    return us;
}
} // namespace

/** Everything FFmpeg allocates for one file, freed in one place. */
struct Stream::Session
{
    QFile file;
    AVIOContext* io = nullptr;
    AVFormatContext* format = nullptr;
    AVCodecContext* codec = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    int index = -1;
    /** The decoder was told that no packet comes any more. */
    bool flushed = false;

    explicit Session(const QString& path)
        : file(path)
    {
    }

    ~Session()
    {
        av_frame_free(&frame);
        av_packet_free(&packet);
        avcodec_free_context(&codec);
        avformat_close_input(&format);
        if (io) {
            av_freep(&io->buffer);
            avio_context_free(&io);
        }
    }

    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;
};

qint64 Pcm::lengthMs() const
{
    if (sampleRate <= 0) {
        return 0;
    }
    return static_cast<qint64>(samples.size()) * 1000 / sampleRate;
}

int readFile(void* opaque, uint8_t* buffer, int size)
{
    auto* const file = static_cast<QFile*>(opaque);
    const qint64 read = file->read(reinterpret_cast<char*>(buffer), size);
    if (read < 0) {
        return AVERROR(EIO);
    }
    return read == 0 ? endOfFile : static_cast<int>(read);
}

int64_t seekFile(void* opaque, int64_t offset, int whence)
{
    auto* const file = static_cast<QFile*>(opaque);
    if (whence & AVSEEK_SIZE) {
        return file->size();
    }
    qint64 target = offset;
    switch (whence & ~AVSEEK_FORCE) {
    case SEEK_SET:
        break;
    case SEEK_CUR:
        target += file->pos();
        break;
    case SEEK_END:
        target += file->size();
        break;
    default:
        return -1;
    }
    return file->seek(target) ? target : -1;
}

bool canDecode()
{
    return av_find_input_format("mov") != nullptr && avcodec_find_decoder(AV_CODEC_ID_AAC) != nullptr;
}

bool canReadAudioFile(const QString& fileName)
{
    const AudioKind* const kind = audioKindOf(fileName);
    if (!kind || !av_find_input_format(kind->demuxer)) {
        return false;
    }
    for (const AVCodecID id : kind->ids) {
        if (id != AV_CODEC_ID_NONE && avcodec_find_decoder(id)) {
            return true;
        }
    }
    return false;
}

void setPacketLingerForTest(int microseconds)
{
    packetLingerUs().store(qMax(0, microseconds), std::memory_order_relaxed);
}

bool decode(const QString& path, Pcm* out)
{
    return decode(path, out, nullptr);
}

bool decode(const QString& path, Pcm* out, const std::atomic<bool>* cancel)
{
    out->samples.clear();
    out->sampleRate = 0;
    if (!canDecode()) {
        return false;
    }
    Stream stream;
    stream.cancelOn(cancel);
    if (!stream.open(path, Source::VoiceNote)) {
        return false;
    }
    std::vector<int16_t> samples;
    bool ended = false;
    // One frame past the longest note: a longer one fails the read.
    const qint64 most = longestSeconds * stream.sampleRate() + 1;
    if (!stream.read(most, &samples, &ended) || !ended || samples.empty()) {
        qDebug() << "A voice note could not be decoded";
        return false;
    }
    out->samples = std::move(samples);
    out->sampleRate = stream.sampleRate();
    return true;
}

qint64 probeLengthMs(const QString& path)
{
    Stream stream;
    return stream.open(path, Source::AudioFile) ? stream.lengthMs() : -1;
}

// ---- Stream ----

Stream::Stream() = default;
Stream::~Stream() = default;

bool Stream::open(const QString& path_, Source source_)
{
    session.reset();
    path = path_;
    source = source_;
    rate = 0;
    outChannels = 1;
    length = -1;
    originSample = 0;
    // KHANDAQ (13.12.2026): a read cancelled before it began does not open the file at all.
    if (cancelled.load(std::memory_order_relaxed)
        || (cancelFlag && cancelFlag->load(std::memory_order_relaxed))) {
        return false;
    }
    if (source == Source::AudioFile ? !canReadAudioFile(path) : !canDecode()) {
        return false;
    }
    if (!start()) {
        session.reset();
        return false;
    }
    // The first frame of the file sets the rate and the time the frames are counted from.
    std::vector<int16_t> first;
    qint64 firstSample = -1;
    bool ended = false;
    while (first.empty()) {
        if (!decodeNext(&first, &firstSample, &ended) || (ended && first.empty())) {
            session.reset();
            return false;
        }
    }
    originSample = firstSample >= 0 ? firstSample : 0;
    carry = std::move(first);
    next = 0;
    drained = false;
    const AVFormatContext* const format = session->format;
    const AVStream* const stream = format->streams[session->index];
    if (format->duration > 0) {
        length = av_rescale(format->duration, 1000, AV_TIME_BASE);
    } else if (stream->duration > 0) {
        length = av_rescale_q(stream->duration, stream->time_base, AVRational{1, 1000});
    }
    return true;
}

bool Stream::start()
{
    session.reset(new Session(path));
    Session& now = *session;
    const AudioKind* const kind = source == Source::AudioFile ? audioKindOf(path) : nullptr;
    if (source == Source::AudioFile && !kind) {
        return false;
    }
    if (!now.file.open(QIODevice::ReadOnly)
        || (source == Source::VoiceNote && now.file.size() > largestFileBytes)) {
        return false;
    }
    auto* const buffer = static_cast<unsigned char*>(av_malloc(ioBufferSize));
    if (!buffer) {
        return false;
    }
    now.io = avio_alloc_context(buffer, ioBufferSize, 0, &now.file, &readFile, nullptr, &seekFile);
    if (!now.io) {
        av_free(buffer);
        return false;
    }
    now.format = avformat_alloc_context();
    if (!now.format) {
        return false;
    }
    now.format->pb = now.io;
    now.format->flags |= AVFMT_FLAG_CUSTOM_IO;
    // The file is read as what its kind says and nothing else: no guessing at other formats, its
    // codecs as the only decoders, no other file or protocol opened from inside it, a handful of
    // streams at most.
    now.format->format_whitelist = av_strdup(kind ? kind->formats : voiceFormats);
    now.format->codec_whitelist = av_strdup(kind ? kind->codecs : voiceCodecs);
    now.format->protocol_whitelist = av_strdup("none");
    // KHANDAQ (MED-04): a phone writes a few tracks of its own beside the picture and the sound.
    now.format->max_streams =
        kind ? mostFileStreams : (source == Source::VideoSound ? mostVideoStreams : 4);
    if (!now.format->format_whitelist || !now.format->codec_whitelist
        || !now.format->protocol_whitelist) {
        return false;
    }
    const auto demuxer = av_find_input_format(kind ? kind->demuxer : "mov");
    // On failure avformat_open_input frees the context and clears the pointer.
    if (!demuxer || avformat_open_input(&now.format, nullptr, demuxer, nullptr) < 0) {
        return false;
    }
    // KHANDAQ (MED-04): the boxes of a video name its tracks and their codecs, so nothing is decoded
    // to learn them, as its pictures are read (AirVideoFrame): its picture has no decoder here.
    if (source != Source::VideoSound && avformat_find_stream_info(now.format, nullptr) < 0) {
        return false;
    }
    now.index = av_find_best_stream(now.format, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (now.index < 0) {
        return false;
    }
    if (source == Source::VideoSound) {
        // The picture and the other tracks of the video are not read at all.
        for (unsigned int i = 0; i < now.format->nb_streams; ++i) {
            if (static_cast<int>(i) != now.index) {
                now.format->streams[i]->discard = AVDISCARD_ALL;
            }
        }
    }
    const AVCodecParameters* const parameters = now.format->streams[now.index]->codecpar;
    if (kind ? !carries(*kind, parameters->codec_id) : parameters->codec_id != AV_CODEC_ID_AAC) {
        return false;
    }
    const AVCodec* const decoder = avcodec_find_decoder(parameters->codec_id);
    if (!decoder) {
        return false;
    }
    now.codec = avcodec_alloc_context3(decoder);
    now.packet = av_packet_alloc();
    now.frame = av_frame_alloc();
    if (!now.codec || !now.packet || !now.frame
        || avcodec_parameters_to_context(now.codec, parameters) < 0
        || avcodec_open2(now.codec, decoder, nullptr) < 0) {
        return false;
    }
    return true;
}

bool Stream::decodeNext(std::vector<int16_t>* out, qint64* startSample, bool* ended)
{
    *ended = false;
    *startSample = -1;
    Session& now = *session;
    while (true) {
        const int got = avcodec_receive_frame(now.codec, now.frame);
        if (got == endOfFile) {
            *ended = true;
            return true;
        }
        if (got == AVERROR(EAGAIN)) {
            if (now.flushed) {
                *ended = true;
                return true;
            }
            if (av_read_frame(now.format, now.packet) < 0) {
                // What the decoder still holds.
                now.flushed = true;
                if (avcodec_send_packet(now.codec, nullptr) < 0) {
                    *ended = true;
                    return true;
                }
                continue;
            }
            const bool ours = now.packet->stream_index == now.index;
            const bool sent = !ours || avcodec_send_packet(now.codec, now.packet) >= 0;
            av_packet_unref(now.packet);
            if (!sent) {
                return false;
            }
            continue;
        }
        if (got < 0) {
            return false;
        }
        AVFrame* const frame = now.frame;
        SampleKind kind;
        if (!kindOf(static_cast<AVSampleFormat>(frame->format), &kind)) {
            av_frame_unref(frame);
            return false;
        }
#if LIBAVUTIL_VERSION_INT >= AV_VERSION_INT(57, 24, 100)
        const int channels = frame->ch_layout.nb_channels;
#else
        const int channels = frame->channels;
#endif
        if (rate == 0) {
            rate = frame->sample_rate;
            outChannels = source != Source::VoiceNote && channels == 2 ? 2 : 1;
        }
        // One rate and one layout for the whole file, as the phones record a note.
        const int highest = source == Source::VoiceNote ? highestSampleRate : highestFileSampleRate;
        if (channels <= 0 || channels > mostChannels || frame->sample_rate != rate || rate <= 0
            || rate > highest || (outChannels == 2 && channels != 2)) {
            av_frame_unref(frame);
            return false;
        }
        const int64_t best = frame->best_effort_timestamp;
        const int64_t time = best != AV_NOPTS_VALUE ? best : frame->pts;
        if (time != AV_NOPTS_VALUE) {
            *startSample =
                av_rescale_q(time, now.format->streams[now.index]->time_base, AVRational{1, rate});
        }
        const AVSampleFormat format = static_cast<AVSampleFormat>(frame->format);
        const bool planar = av_sample_fmt_is_planar(format) != 0;
        if (outChannels == 2) {
            appendStereo(frame->extended_data, kind, planar, frame->nb_samples, out);
        } else {
            appendMono(frame->extended_data, kind, planar, channels, frame->nb_samples, out);
        }
        av_frame_unref(frame);
        return true;
    }
}

int Stream::sampleRate() const
{
    return rate;
}

int Stream::channels() const
{
    return outChannels;
}

qint64 Stream::lengthMs() const
{
    return length;
}

qint64 Stream::position() const
{
    return next;
}

bool Stream::read(qint64 frames, std::vector<int16_t>* out, bool* ended)
{
    *ended = false;
    if (!session || frames < 0) {
        return false;
    }
    const size_t width = static_cast<size_t>(outChannels);
    qint64 given = 0;
    while (given < frames) {
        if (!carry.empty()) {
            const qint64 held = static_cast<qint64>(carry.size() / width);
            const qint64 count = qMin(held, frames - given);
            const auto until = carry.begin() + static_cast<std::ptrdiff_t>(count * outChannels);
            out->insert(out->end(), carry.begin(), until);
            carry.erase(carry.begin(), until);
            given += count;
            next += count;
            continue;
        }
        if (drained) {
            *ended = true;
            return true;
        }
        if (cancelled.load(std::memory_order_relaxed)
            || (cancelFlag && cancelFlag->load(std::memory_order_relaxed))) {
            return false;
        }
        qint64 startSample = -1;
        bool end = false;
        if (!decodeNext(&carry, &startSample, &end)) {
            return false;
        }
        // KHANDAQ (27.12.2026): a read slowed for a test (setPacketLingerForTest), the cancel
        // watched all the while; 0, as everywhere else, waits for nothing.
        const int lingerUs = packetLingerUs().load(std::memory_order_relaxed);
        if (lingerUs > 0) {
            QElapsedTimer lingered;
            lingered.start();
            while (lingered.nsecsElapsed() < lingerUs * 1000LL
                   && !cancelled.load(std::memory_order_relaxed)
                   && !(cancelFlag && cancelFlag->load(std::memory_order_relaxed))) {
            }
        }
        if (end && carry.empty()) {
            drained = true;
        }
        // A voice note longer than the phones send is none.
        if (source == Source::VoiceNote
            && next + static_cast<qint64>(carry.size() / width) > longestSeconds * rate) {
            return false;
        }
    }
    *ended = drained && carry.empty();
    return true;
}

void Stream::close()
{
    session.reset();
}

void Stream::cancel()
{
    cancelled.store(true, std::memory_order_relaxed);
}

void Stream::cancelOn(const std::atomic<bool>* flag)
{
    cancelFlag = flag;
}

bool Stream::rewind()
{
    session.reset();
    carry.clear();
    drained = false;
    next = 0;
    const int keptRate = rate;
    const int keptChannels = outChannels;
    if (!start()) {
        session.reset();
        return false;
    }
    rate = keptRate;
    outChannels = keptChannels;
    qint64 startSample = -1;
    bool end = false;
    while (carry.empty() && !end) {
        if (!decodeNext(&carry, &startSample, &end)) {
            return false;
        }
    }
    drained = end && carry.empty();
    return true;
}

bool Stream::skipTo(qint64 frame)
{
    std::vector<int16_t> dropped;
    while (next < frame) {
        dropped.clear();
        bool ended = false;
        const qint64 piece = qMin<qint64>(frame - next, rate > 0 ? rate : 4096);
        if (!read(piece, &dropped, &ended)) {
            return false;
        }
        if (ended && next < frame) {
            // Past the end: the next read gives nothing.
            return true;
        }
    }
    return true;
}

bool Stream::seek(qint64 frame)
{
    if (!session || rate <= 0) {
        return false;
    }
    frame = qMax<qint64>(0, frame);
    if (frame == next) {
        return true;
    }
    const qint64 preroll = prerollMs * rate / 1000;
    if (frame > next && frame - next <= readOnMs * rate / 1000) {
        return skipTo(frame);
    }
    if (frame < preroll + 1) {
        return rewind() && skipTo(frame);
    }
    // To a little before it by the time of the file, then on to it frame by frame.
    Session& now = *session;
    const AVStream* const stream = now.format->streams[now.index];
    const int64_t time =
        av_rescale_q(frame - preroll + originSample, AVRational{1, rate}, stream->time_base);
    bool landed = false;
    if (av_seek_frame(now.format, now.index, time, AVSEEK_FLAG_BACKWARD) >= 0) {
        avcodec_flush_buffers(now.codec);
        now.flushed = false;
        carry.clear();
        drained = false;
        std::vector<int16_t> piece;
        while (true) {
            piece.clear();
            qint64 startSample = -1;
            bool ended = false;
            if (!decodeNext(&piece, &startSample, &ended)) {
                break;
            }
            if (piece.empty()) {
                if (ended) {
                    // Past the end: where the file ends is found from the start.
                    break;
                }
                continue;
            }
            const qint64 at = startSample - originSample;
            const qint64 count = static_cast<qint64>(piece.size()) / outChannels;
            if (startSample < 0 || at > frame) {
                // No time to go by, or it landed past the frame.
                break;
            }
            if (at + count <= frame) {
                continue;
            }
            carry.assign(piece.begin() + static_cast<std::ptrdiff_t>((frame - at) * outChannels),
                         piece.end());
            next = frame;
            landed = true;
            break;
        }
    }
    // A file that cannot be sought in this way is read from the start to the frame.
    return landed || (rewind() && skipTo(frame));
}

void appendMono(const uint8_t* const* planes, SampleKind kind, bool planar, int channels,
                int frames, std::vector<int16_t>* out)
{
    if (!planes || channels <= 0 || frames <= 0) {
        return;
    }
    const int bytes = bytesOf(kind);
    out->reserve(out->size() + static_cast<size_t>(frames));
    for (int i = 0; i < frames; ++i) {
        double sum = 0.0;
        for (int channel = 0; channel < channels; ++channel) {
            sum += sampleAt(sampleOf(planes, planar, channels, channel, i, bytes), kind);
        }
        out->push_back(sixteenBits(sum / channels));
    }
}

void appendStereo(const uint8_t* const* planes, SampleKind kind, bool planar, int frames,
                  std::vector<int16_t>* out)
{
    if (!planes || frames <= 0) {
        return;
    }
    const int bytes = bytesOf(kind);
    out->reserve(out->size() + 2 * static_cast<size_t>(frames));
    for (int i = 0; i < frames; ++i) {
        for (int channel = 0; channel < 2; ++channel) {
            const uint8_t* const at = sampleOf(planes, planar, 2, channel, i, bytes);
            out->push_back(sixteenBits(sampleAt(at, kind)));
        }
    }
}

} // namespace AirVoiceDecoder
