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

#pragma once

#include "src/model/air/airvideomessage.h"
#include "src/model/air/airvoiceencoder.h"

#include <QByteArray>
#include <QString>

#include <cstdint>
#include <memory>
#include <vector>

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 2 and 7): the video messages the desktop
 * records, written as the phones write theirs: H.264 Main at level 3.1, 480 by 480, 30 frames a
 * second, 1000 kbit/s with a peak of 1200, and AAC-LC of one channel at 64 kbit/s, in an MP4 file
 * whose index comes first, with no metadata of the camera.
 *
 * The pictures are coded by x264 itself, the library every desktop build ships for the H.264 of
 * calls (toxav); the sound by FFmpeg's own AAC encoder, as a voice note's; the boxes of the file
 * are written here (AirMp4), as a voice note's are. The FFmpeg of the builds stays without an H.264
 * encoder on Windows and without any muxer, which its waivers rest on.
 */
namespace AirCircleEncoder {

/** Whether this build can write circles: x264, and FFmpeg's AAC encoder and H.264 decoder. */
bool canEncode();

/** What x264 codes a circle with, as x264 itself reports it once open (for the tests). */
struct VideoSettings
{
    bool open = false;
    /** profile_idc of the stream: 77 for Main. */
    int profileIdc = 0;
    /** level_idc: 31 for 3.1. */
    int levelIdc = 0;
    int width = 0;
    int height = 0;
    int fpsNum = 0;
    int fpsDen = 0;
    /** ABR at this target, in kbit/s, held under the peak by the VBV. */
    int bitrateKbps = 0;
    int maxBitrateKbps = 0;
    int bufferKbits = 0;
    int bFrames = 0;
    int keyintMax = 0;
    /** The stream is written with lengths before its units (for MP4), never Annex B. */
    bool annexB = true;
    /** The headers (SPS, PPS, x264's own notice) are not repeated in the stream. */
    bool repeatHeaders = true;
    int threads = 0;
};

/**
 * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): what a track is coded as: a circle's
 * square (circle()), or the picture of a video of the camera. Always H.264 Main, 30 a second, no B
 * pictures, a key picture every two seconds, held under its peak by the VBV.
 */
struct Format
{
    /** Even, at least 2. */
    int width = 0;
    int height = 0;
    int kbps = 0;
    int maxKbps = 0;
    /** level_idc: 31 for 3.1 (up to 1280 by 720 at 30 a second). */
    int level = 31;
    /**
     * KHANDAQ (task 55): the threads of x264: one, as a circle's, for a picture of up to 720
     * lines; a video of Full HD has more.
     */
    int threads = 1;

    /** A circle's: 480 by 480 at kbps, its peak in the proportion of section 2. */
    static Format circle(int kbps);
};

/** The settings x264 takes for a circle coded at kbps. */
VideoSettings videoSettings(int kbps);
/** The settings x264 takes for format. */
VideoSettings videoSettings(const Format& format);

/** The coded pictures of a circle, one sample each, in their order, as an MP4 track holds them. */
struct Video
{
    /** The pictures' size; a circle's is a square. */
    int width = 0;
    int height = 0;
    int fps = 0;
    /** Each picture: its NAL units with a 4-byte length before each. */
    std::vector<QByteArray> samples;
    /** Which of them start a picture that needs no other (IDR). */
    std::vector<bool> keys;
    /** The sequence and picture parameter sets, without lengths. */
    QByteArray sps;
    QByteArray pps;

    /** The length of the pictures in milliseconds. */
    qint64 lengthMs() const;
};

/**
 * Codes the pictures of a circle as they come, one for each step of the 30-a-second clock. Not
 * thread-safe: one thread at a time.
 */
class VideoTrack
{
public:
    explicit VideoTrack(int kbps = Air::VideoMessage::videoKbps);
    /** KHANDAQ (parity MED-07): a track of format's size and rate. */
    explicit VideoTrack(const Format& format);
    ~VideoTrack();
    VideoTrack(const VideoTrack&) = delete;
    VideoTrack& operator=(const VideoTrack&) = delete;

    /** x264 opened: pictures can be added. */
    bool isOpen() const;
    /**
     * Codes the next picture: planes of 4:2:0, the luma of the track's size, the chroma half that;
     * false on an error, after finish(), or when not open.
     */
    bool add(const uint8_t* y, int yStride, const uint8_t* u, int uStride, const uint8_t* v,
             int vStride);
    /** Codes what x264 still holds; no picture is added after. False on an error. */
    bool finish();
    /** The pictures added so far. */
    int added() const;
    /** What is coded; whole after finish(). */
    const Video& video() const;
    /** Hands over what is coded; whole after finish(). */
    Video take();

private:
    struct State;
    std::unique_ptr<State> state;
};

/** The avcC box's content (ISO 14496-15) of the parameter sets; empty when they are not whole. */
QByteArray avcConfig(const QByteArray& sps, const QByteArray& pps);

/**
 * The bytes of a circle's file: ftyp, moov (the pictures as track 1, the sound as track 2), then
 * mdat, the two interleaved a second at a time. Empty when they cannot be put together.
 */
QByteArray mp4(const Video& video, const AirVoiceEncoder::Aac& sound, int sampleRate,
               uint32_t soundSamples);

/**
 * Decodes the pictures with FFmpeg's H.264 decoder and codes them again at kbps: a circle over the
 * cap is made once more at retryVideoKbps (section 2). False on any error.
 */
bool recode(const Video& video, int kbps, Video* out);

enum class Outcome
{
    Written,
    /** Over the cap even at retryVideoKbps: nothing is written. */
    TooLarge,
    /** It could not be coded or written: nothing is written. */
    Failed,
};

/**
 * Puts a recorded circle together and writes it to path: the sound (one channel of 16 bits at
 * sampleRate) coded as AAC-LC, the file made once more at retryVideoKbps when over cap. The file is
 * written beside path under a ".part" name and takes its own name only once whole. Nothing is left
 * at either name unless Written. Never on the main thread: it codes the sound and may code the
 * pictures again.
 */
Outcome write(const Video& video, const std::vector<int16_t>& samples, int sampleRate,
              const QString& path, qint64 cap = Air::VideoMessage::capBytes);

} // namespace AirCircleEncoder
