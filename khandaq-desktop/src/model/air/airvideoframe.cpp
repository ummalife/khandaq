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
constexpr int ioBufferSize = 32 * 1024;

struct Session
{
    QFile file;
    AVIOContext* io = nullptr;
    AVFormatContext* format = nullptr;
    AVCodecContext* codec = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    SwsContext* scaler = nullptr;

    explicit Session(const QString& path)
        : file(path)
    {
    }

    ~Session()
    {
        sws_freeContext(scaler);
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
bool open(Session& session)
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
    session.scaler = sws_getContext(frame->width, frame->height, format, size.width(),
                                    size.height(), AV_PIX_FMT_RGB32, flags, nullptr, nullptr,
                                    nullptr);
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

Picture firstPicture(const QString& path, const QSize& most)
{
    Picture result;
    if (!most.isValid() || most.isEmpty() || !canRead()) {
        return result;
    }
    Session session(path);
    if (!open(session)) {
        return result;
    }
    const int index = av_find_best_stream(session.format, AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    if (index < 0) {
        return result;
    }
    AVStream* const stream = session.format->streams[index];
    const AVCodecParameters* const parameters = stream->codecpar;
    if ((parameters->codec_id != AV_CODEC_ID_H264 && parameters->codec_id != AV_CODEC_ID_HEVC)
        || !sizeAllowed(parameters->width, parameters->height)) {
        return result;
    }
    // None for H.265 on Windows, whose FFmpeg has no such decoder.
    const AVCodec* const decoder = avcodec_find_decoder(parameters->codec_id);
    if (!decoder) {
        return result;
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
        return result;
    }
    // One thread gives the first picture out of its first packet; the decoder refuses a larger one.
    session.codec->thread_count = 1;
    session.codec->max_pixels = mostPixels;
    if (avcodec_open2(session.codec, decoder, nullptr) < 0 || !decodeFirst(session, index)
        || !sizeAllowed(session.frame->width, session.frame->height)
        || session.frame->format < 0) {
        return result;
    }

    // The size it plays at: its pixels may not be square, and a phone held upright turns it.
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
        return result;
    }
    if (turn != 0) {
        image = image.transformed(QTransform().rotate(turn));
    }
    result.image = image;
    result.shape = upright;
    return result;
}

} // namespace AirVideoFrame
