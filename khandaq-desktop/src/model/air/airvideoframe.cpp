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

#include "airvideoframe.h"

#include "src/model/air/airvoicedecoder.h"

#include <QFile>
#include <QTransform>
#include <QtGlobal>

#include <cmath>
#include <cstdint>

extern "C"
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wold-style-cast"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/display.h>
#include <libavutil/frame.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>
#pragma GCC diagnostic pop
}

namespace AirVideoFrame {

namespace {
// A video comes from another person, so what is read of it in-process is kept to what the phones
// send: pictures no larger than a photo the transcript reads (the guard of filetransferwidget.cpp),
// and the first of them among the first packets of the file.
constexpr qint64 mostPixels = 64LL * 1000 * 1000;
constexpr int mostSide = 16384;
constexpr int mostPackets = 512;
/**
 * KHANDAQ (MED-04): the pictures a seek decodes at most from the key picture before its place on:
 * a phone writes a key picture every second or two, so this is far more than any of its videos
 * needs, and a file that needs more lands where it got to.
 */
constexpr int mostSeekPictures = 900;
constexpr int ioBufferSize = 32 * 1024;

struct Session
{
    QFile file;
    AVIOContext* io = nullptr;
    AVFormatContext* format = nullptr;
    AVCodecContext* codec = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    /** KHANDAQ (MED-04): the picture before the one decoded last, while a seek decodes on. */
    AVFrame* kept = nullptr;
    SwsContext* scaler = nullptr;

    explicit Session(const QString& path)
        : file(path)
    {
    }

    ~Session()
    {
        sws_freeContext(scaler);
        av_frame_free(&kept);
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

bool sizeAllowed(int width, int height)
{
    return width > 0 && height > 0 && width <= mostSide && height <= mostSide
           && static_cast<qint64>(width) * height <= mostPixels;
}

/** Opens the file as MP4 or MOV and nothing else, through the file itself; false when it is not. */
bool openSession(Session& session)
{
    if (!session.file.open(QIODevice::ReadOnly)) {
        return false;
    }
    auto* const buffer = static_cast<unsigned char*>(av_malloc(ioBufferSize));
    if (!buffer) {
        return false;
    }
    session.io = avio_alloc_context(buffer, ioBufferSize, 0, &session.file,
                                    &AirVoiceDecoder::readFile, nullptr,
                                    &AirVoiceDecoder::seekFile);
    if (!session.io) {
        av_free(buffer);
        return false;
    }
    session.format = avformat_alloc_context();
    if (!session.format) {
        return false;
    }
    session.format->pb = session.io;
    session.format->flags |= AVFMT_FLAG_CUSTOM_IO;
    // As a voice note is read (AirVoiceDecoder::decode): no guessing at other formats, the video
    // decoders of the phones' videos only, no other file or protocol opened from inside it. A phone
    // writes a few tracks of its own beside the picture and the sound.
    session.format->format_whitelist = av_strdup("mov,mp4,m4a,3gp,3g2,mj2");
    session.format->codec_whitelist = av_strdup("h264,hevc");
    session.format->protocol_whitelist = av_strdup("none");
    session.format->max_streams = 16;
    if (!session.format->format_whitelist || !session.format->codec_whitelist
        || !session.format->protocol_whitelist) {
        return false;
    }
    // On failure avformat_open_input frees the context and clears the pointer. Its boxes name the
    // tracks and their codecs, so nothing is decoded to learn them (avformat_find_stream_info).
    return avformat_open_input(&session.format, nullptr, av_find_input_format("mov"), nullptr) >= 0;
}

/** The matrix that says how the video is turned to be shown, from its track or its picture. */
const int32_t* displayMatrix(const AVStream* stream, const AVFrame* frame)
{
    const size_t matrixBytes = 9 * sizeof(int32_t);
#if LIBAVCODEC_VERSION_INT >= AV_VERSION_INT(60, 30, 100)
    const AVPacketSideData* const kept =
        av_packet_side_data_get(stream->codecpar->coded_side_data,
                                stream->codecpar->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX);
    if (kept && kept->size >= matrixBytes) {
        return reinterpret_cast<const int32_t*>(kept->data);
    }
#else
    const uint8_t* const kept = av_stream_get_side_data(stream, AV_PKT_DATA_DISPLAYMATRIX, nullptr);
    if (kept) {
        return reinterpret_cast<const int32_t*>(kept);
    }
#endif
    const AVFrameSideData* const carried =
        av_frame_get_side_data(frame, AV_FRAME_DATA_DISPLAYMATRIX);
    if (carried && static_cast<size_t>(carried->size) >= matrixBytes) {
        return reinterpret_cast<const int32_t*>(carried->data);
    }
    return nullptr;
}

/**
 * The quarter turns, clockwise in degrees, that make the picture upright: a phone held upright
 * writes its pictures on their side and says so in the matrix (fftools' get_rotation).
 */
int turnOf(const AVStream* stream, const AVFrame* frame)
{
    const int32_t* const matrix = displayMatrix(stream, frame);
    if (!matrix) {
        return 0;
    }
    // FFmpeg gives the turn counter-clockwise; the picture is turned back by it.
    const double rotation = av_display_rotation_get(matrix);
    if (std::isnan(rotation)) {
        return 0;
    }
    int turn = qRound(-rotation) % 360;
    if (turn < 0) {
        turn += 360;
    }
    return (turn + 45) / 90 % 4 * 90;
}

/** The picture the decoder has ready, if it has one. */
bool received(Session& session)
{
    return avcodec_receive_frame(session.codec, session.frame) >= 0;
}

/** Decodes until the first picture of the stream at index; false when none comes in time. */
bool decodeFirst(Session& session, int index)
{
    for (int packets = 0; packets < mostPackets; ++packets) {
        if (av_read_frame(session.format, session.packet) < 0) {
            break;
        }
        const bool ours = session.packet->stream_index == index;
        // A packet the decoder cannot take is skipped: the next key picture may do.
        const bool taken = ours && avcodec_send_packet(session.codec, session.packet) >= 0;
        av_packet_unref(session.packet);
        if (taken && received(session)) {
            return true;
        }
    }
    // What the decoder still holds: a file of one picture ends before the picture comes out.
    return avcodec_send_packet(session.codec, nullptr) >= 0 && received(session);
}

/** The frame as an image of size pixels, in its colours as the video says them. */
QImage scaled(Session& session, const QSize& size)
{
    const AVFrame* const frame = session.frame;
    QImage image(size, QImage::Format_RGB32);
    if (image.isNull()) {
        return QImage();
    }
    const auto format = static_cast<AVPixelFormat>(frame->format);
    const int flags = size.width() < frame->width ? SWS_AREA : SWS_BICUBIC;
    // KHANDAQ (task 26): kept for the next picture of the same size (Reader), never leaked.
    session.scaler = sws_getCachedContext(session.scaler, frame->width, frame->height, format,
                                          size.width(), size.height(), AV_PIX_FMT_RGB32, flags,
                                          nullptr, nullptr, nullptr);
    if (!session.scaler) {
        return QImage();
    }
    // The phones record in BT.709 and say so; swscale would read BT.601 without being told.
    const int space = frame->colorspace == AVCOL_SPC_UNSPECIFIED
                          ? SWS_CS_DEFAULT
                          : static_cast<int>(frame->colorspace);
    const int fullRange = frame->color_range == AVCOL_RANGE_JPEG ? 1 : 0;
    sws_setColorspaceDetails(session.scaler, sws_getCoefficients(space), fullRange,
                             sws_getCoefficients(SWS_CS_DEFAULT), 1, 0, 1 << 16, 1 << 16);
    uint8_t* const planes[4] = {image.bits(), nullptr, nullptr, nullptr};
    const int strides[4] = {image.bytesPerLine(), 0, 0, 0};
    if (sws_scale(session.scaler, frame->data, frame->linesize, 0, frame->height, planes, strides)
        != size.height()) {
        return QImage();
    }
    return image;
}
} // namespace

bool canRead()
{
    return av_find_input_format("mov") != nullptr
           && avcodec_find_decoder(AV_CODEC_ID_H264) != nullptr;
}

namespace {
/**
 * Opens the file and the decoder of its video: the index of that track, or -1 when the file has
 * none this build reads (MP4 or MOV, H.264 or H.265, at most 64 megapixels).
 */
int openVideo(Session& session, int threads)
{
    if (!openSession(session)) {
        return -1;
    }
    const int index = av_find_best_stream(session.format, AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    if (index < 0) {
        return -1;
    }
    AVStream* const stream = session.format->streams[index];
    const AVCodecParameters* const parameters = stream->codecpar;
    if ((parameters->codec_id != AV_CODEC_ID_H264 && parameters->codec_id != AV_CODEC_ID_HEVC)
        || !sizeAllowed(parameters->width, parameters->height)) {
        return -1;
    }
    // KHANDAQ (MED-04): every build has the H.265 decoder since Windows got it (build_ffmpeg.sh).
    const AVCodec* const decoder = avcodec_find_decoder(parameters->codec_id);
    if (!decoder) {
        return -1;
    }
    // The sound and the tracks of the phone are not read at all.
    for (unsigned int i = 0; i < session.format->nb_streams; ++i) {
        if (static_cast<int>(i) != index) {
            session.format->streams[i]->discard = AVDISCARD_ALL;
        }
    }
    session.codec = avcodec_alloc_context3(decoder);
    session.packet = av_packet_alloc();
    session.frame = av_frame_alloc();
    if (!session.codec || !session.packet || !session.frame
        || avcodec_parameters_to_context(session.codec, parameters) < 0) {
        return -1;
    }
    // One thread gives the first picture out of its first packet; the decoder refuses a larger one.
    // KHANDAQ (MED-04): the viewer asks for more, to keep up with what a phone records.
    session.codec->thread_count = qMax(0, threads);
    session.codec->max_pixels = mostPixels;
    if (avcodec_open2(session.codec, decoder, nullptr) < 0) {
        return -1;
    }
    return index;
}

/**
 * The picture the decoder has ready, upright and within most; null when it cannot be shown. shape
 * takes the size the video plays at, upright: its pixels may not be square, and a phone held
 * upright turns it.
 */
QImage uprightPicture(Session& session, AVStream* stream, const QSize& most, QSize* shape)
{
    if (!sizeAllowed(session.frame->width, session.frame->height) || session.frame->format < 0) {
        return QImage();
    }
    const AVRational aspect = av_guess_sample_aspect_ratio(session.format, stream, session.frame);
    int width = session.frame->width;
    if (aspect.num > 0 && aspect.den > 0) {
        width = qMax(1, qRound(static_cast<double>(width) * aspect.num / aspect.den));
    }
    const QSize plays(width, session.frame->height);
    const int turn = turnOf(stream, session.frame);
    const bool sideways = turn == 90 || turn == 270;
    const QSize upright = sideways ? plays.transposed() : plays;
    QSize fit = upright;
    if (fit.width() > most.width() || fit.height() > most.height()) {
        fit = upright.scaled(most, Qt::KeepAspectRatio).expandedTo(QSize(1, 1));
    }
    QImage image = scaled(session, sideways ? fit.transposed() : fit);
    if (image.isNull()) {
        return QImage();
    }
    if (turn != 0) {
        image = image.transformed(QTransform().rotate(turn));
    }
    *shape = upright;
    return image;
}
} // namespace

Picture firstPicture(const QString& path, const QSize& most)
{
    Picture result;
    if (!most.isValid() || most.isEmpty() || !canRead()) {
        return result;
    }
    Session session(path);
    const int index = openVideo(session, 1);
    if (index < 0 || !decodeFirst(session, index)) {
        return result;
    }
    QSize shape;
    const QImage image = uprightPicture(session, session.format->streams[index], most, &shape);
    if (image.isNull()) {
        return result;
    }
    result.image = image;
    result.shape = shape;
    return result;
}

// ---- Reader ----

struct Reader::State
{
    explicit State(const QString& path)
        : session(path)
    {
    }

    Session session;
    int index = -1;
    QSize most;
    QSize shape;
    double rate = 0;
    qint64 length = -1;
    /** The time of the first picture, in the time base of the track; none before it. */
    int64_t origin = AV_NOPTS_VALUE;
    /** The time of the picture given last, in ms; -1 before the first. */
    qint64 lastMs = -1;
    /**
     * The first picture was decoded by open and is given by the first next. KHANDAQ (MED-04): as
     * the picture a seek landed on is.
     */
    bool firstWaits = false;
    /** The decoder was told that no packet comes any more. */
    bool flushed = false;
};

namespace {
/**
 * The next picture of the track at index into the frame of the session; false when there is none:
 * ended says that the file came to its end, else it could not be read on. flushed: the decoder was
 * told that no packet comes any more.
 */
bool decodeNext(Session& session, int index, bool* flushed, bool* ended)
{
    for (int packets = 0; packets < mostPackets;) {
        const int received = avcodec_receive_frame(session.codec, session.frame);
        if (received >= 0) {
            return true;
        }
        if (received == AirVoiceDecoder::endOfFile || (received == AVERROR(EAGAIN) && *flushed)) {
            *ended = true;
            return false;
        }
        if (received != AVERROR(EAGAIN)) {
            return false;
        }
        if (av_read_frame(session.format, session.packet) < 0) {
            // What the decoder still holds.
            *flushed = true;
            if (avcodec_send_packet(session.codec, nullptr) < 0) {
                *ended = true;
                return false;
            }
        } else {
            ++packets;
            // A packet the decoder cannot take is skipped, as for the first picture.
            if (session.packet->stream_index == index) {
                avcodec_send_packet(session.codec, session.packet);
            }
            av_packet_unref(session.packet);
        }
    }
    return false;
}

/** The time of the frame of the session, in the time base of the track; none when it says none. */
int64_t timeOf(const AVFrame* frame)
{
    const int64_t best = frame->best_effort_timestamp;
    return best != AV_NOPTS_VALUE ? best : frame->pts;
}
} // namespace

Reader::Reader() = default;
Reader::~Reader() = default;

bool Reader::open(const QString& path, const QSize& most, int threads)
{
    state.reset();
    if (!most.isValid() || most.isEmpty() || !canRead()) {
        return false;
    }
    std::unique_ptr<State> opened(new State(path));
    Session& session = opened->session;
    opened->index = openVideo(session, threads);
    // The first picture tells the shape, and that the file is one this build plays.
    if (opened->index < 0 || !decodeFirst(session, opened->index)) {
        return false;
    }
    AVStream* const stream = session.format->streams[opened->index];
    QSize shape;
    if (uprightPicture(session, stream, QSize(1, 1), &shape).isNull()) {
        return false;
    }
    opened->most = most;
    opened->shape = shape;
    // KHANDAQ (MED-04): the times of the pictures count from this one, a seek before the first
    // next included.
    opened->origin = timeOf(session.frame);
    const AVRational rate = av_guess_frame_rate(session.format, stream, session.frame);
    opened->rate = rate.num > 0 && rate.den > 0 ? av_q2d(rate) : 0;
    if (session.format->duration > 0) {
        opened->length = av_rescale(session.format->duration, 1000, AV_TIME_BASE);
    } else if (stream->duration > 0) {
        opened->length = av_rescale_q(stream->duration, stream->time_base, AVRational{1, 1000});
    }
    opened->firstWaits = true;
    state = std::move(opened);
    return true;
}

double Reader::frameRate() const
{
    return state ? state->rate : 0;
}

qint64 Reader::lengthMs() const
{
    return state ? state->length : -1;
}

QSize Reader::shape() const
{
    return state ? state->shape : QSize();
}

bool Reader::next(QImage* picture, qint64* ms, bool* ended)
{
    *ended = false;
    if (!state) {
        return false;
    }
    State& now = *state;
    Session& session = now.session;
    if (now.firstWaits) {
        now.firstWaits = false;
    } else if (!decodeNext(session, now.index, &now.flushed, ended)) {
        return false;
    }
    AVStream* const stream = session.format->streams[now.index];
    QSize shape;
    const QImage image = uprightPicture(session, stream, now.most, &shape);
    const int64_t time = timeOf(session.frame);
    av_frame_unref(session.frame);
    if (image.isNull()) {
        return false;
    }
    qint64 at = now.lastMs < 0 ? 0 : now.lastMs + (now.rate > 0 ? qRound(1000.0 / now.rate) : 33);
    if (time != AV_NOPTS_VALUE) {
        if (now.origin == AV_NOPTS_VALUE) {
            now.origin = time;
        }
        at = av_rescale_q(time - now.origin, stream->time_base, AVRational{1, 1000});
    }
    // Never back in time: a picture out of order shows at once.
    at = qMax(at, now.lastMs);
    now.lastMs = at;
    *picture = image;
    *ms = at;
    return true;
}

void Reader::close()
{
    state.reset();
}

bool Reader::seek(qint64 ms, bool exact)
{
    if (!state) {
        return false;
    }
    State& now = *state;
    Session& session = now.session;
    AVStream* const stream = session.format->streams[now.index];
    if (!session.kept) {
        session.kept = av_frame_alloc();
    }
    const int64_t origin = now.origin != AV_NOPTS_VALUE
                               ? now.origin
                               : (stream->start_time != AV_NOPTS_VALUE ? stream->start_time : 0);
    const qint64 target = qMax<qint64>(0, ms);
    av_frame_unref(session.frame);
    if (!session.kept
        || av_seek_frame(session.format, now.index,
                         origin + av_rescale_q(target, AVRational{1, 1000}, stream->time_base),
                         AVSEEK_FLAG_BACKWARD)
               < 0) {
        state.reset();
        return false;
    }
    av_frame_unref(session.kept);
    avcodec_flush_buffers(session.codec);
    now.flushed = false;
    now.firstWaits = false;
    now.lastMs = -1;
    // A picture half its time early is the one shown at the place.
    const qint64 early = now.rate > 0 ? qRound(500.0 / now.rate) : 16;
    for (int pictures = 0; pictures < mostSeekPictures; ++pictures) {
        bool ended = false;
        if (!decodeNext(session, now.index, &now.flushed, &ended)) {
            if (!ended || !session.kept->buf[0]) {
                state.reset();
                return false;
            }
            // Past the last picture: the last one is the place.
            av_frame_move_ref(session.frame, session.kept);
            break;
        }
        const int64_t time = timeOf(session.frame);
        if (!exact || time == AV_NOPTS_VALUE
            || av_rescale_q(time - origin, stream->time_base, AVRational{1, 1000}) + early
                   >= target) {
            break;
        }
        // Before the place: kept, in case it is the last picture of the file.
        av_frame_unref(session.kept);
        av_frame_move_ref(session.kept, session.frame);
    }
    if (!session.frame->buf[0]) {
        // As many pictures as a seek decodes, all before the place: it lands on the last of them.
        av_frame_move_ref(session.frame, session.kept);
    }
    av_frame_unref(session.kept);
    if (!session.frame->buf[0]) {
        state.reset();
        return false;
    }
    now.firstWaits = true;
    return true;
}

} // namespace AirVideoFrame
