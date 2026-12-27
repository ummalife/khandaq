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

#include <QString>

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

/**
 * The sound of a voice note (an M4A file of the phones) as one channel of 16-bit samples, read with
 * the FFmpeg the client already links for video. Builds whose FFmpeg has no MP4 demuxer or no AAC
 * decoder (Windows before v0.2.50) cannot read it; canDecode() says so before anything is tried.
 *
 * KHANDAQ (media seek, 30.11.2026): an audio file someone sent is read the same way, from any
 * point and a piece at a time (Stream), so that an hour of it is never held in memory.
 */
namespace AirVoiceDecoder {

struct Pcm
{
    /** One channel. */
    std::vector<int16_t> samples;
    int sampleRate = 0;

    qint64 lengthMs() const;
};

/** The sample types of the decoder's frames. */
enum class SampleKind
{
    U8,
    S16,
    S32,
    Float,
    Double,
};

/** KHANDAQ (media seek, 30.11.2026): what a file is read as. */
enum class Source
{
    /**
     * A voice note of the phones: M4A with AAC only, up to 32 MB, 15 minutes and 48 kHz, as one
     * channel.
     */
    VoiceNote,
    /**
     * An audio file someone sent: the container and the codecs its extension names
     * (canReadAudioFile), of any size and length, as one channel, or two when it has two.
     */
    AudioFile,
    /**
     * KHANDAQ (MED-04, 10.12.2026): the sound of a video someone sent, as the viewer plays it: MP4
     * or MOV with AAC (canDecode), its first sound track, of any size and length, as one channel,
     * or two when it has two. The pictures and the other tracks are not read.
     */
    VideoSound,
};

/**
 * How FFmpeg reads a file opened as the QFile opaque (avio_alloc_context): the builds carry no
 * FFmpeg protocol, the file one included. KHANDAQ (parity 28.11.2026): AirVideoFrame reads the
 * first picture of a video through them too.
 */
int readFile(void* opaque, uint8_t* buffer, int size);
int64_t seekFile(void* opaque, int64_t offset, int whence);

/** Whether this build can read voice notes at all. */
bool canDecode();

/**
 * KHANDAQ (media seek, 30.11.2026): whether fileName is an audio file the transcript plays in its
 * entry, as iOS plays one (VoiceMessageHelper.inlineAudioExtensions, and Ogg and Opus), and this
 * build of FFmpeg has the container its extension names and a decoder of it: m4a, m4b, aac, mp3,
 * wav, aif, aiff, aifc, caf, flac, ogg, oga or opus, in any case. The builds of the desktop carry
 * the MP4 demuxer and AAC only, so there it is M4A and M4B; any other plays in the system's player.
 * Only the name says so; nothing about the file is trusted from it.
 */
bool canReadAudioFile(const QString& fileName);

/**
 * The whole file as one channel; false, with out left empty, when it cannot be read or is not the
 * kind of note the phones send: M4A with AAC only, up to 32 MB, 15 minutes and 48 kHz.
 */
bool decode(const QString& path, Pcm* out);
/**
 * KHANDAQ (13.12.2026): decode(path, out), ending at its next packet once *cancel is set from any
 * thread (false then): a circle let go does not wait for the whole of its sound.
 */
bool decode(const QString& path, Pcm* out, const std::atomic<bool>* cancel);

/**
 * KHANDAQ (27.12.2026): a read made slow for a test, at any speed of the computer: every read of a
 * Stream, decode() and a circle's included, waits microseconds after each packet it decodes, and a
 * cancel ends the wait as it ends the read. 0, as it is unless a test sets it, waits for nothing,
 * so nothing reads otherwise than before. Atomic: set on the test's thread, read on the decoder's.
 */
void setPacketLingerForTest(int microseconds);

/**
 * KHANDAQ (media seek, 30.11.2026): the length an audio file says it has, in milliseconds, from
 * its header and its first frame; -1 when it says none or cannot be read. Reads the file: off the
 * main thread.
 */
qint64 probeLengthMs(const QString& path);

/**
 * KHANDAQ (media seek, 30.11.2026): a file read from any frame on, a piece at a time. A seek lands
 * on the frame asked for, sample for sample: the decoder starts a little before it, so the frame
 * comes out as a reading from the start would give it. Not shared between threads: one at a time
 * uses it.
 */
class Stream
{
public:
    Stream();
    ~Stream();
    Stream(const Stream&) = delete;
    Stream& operator=(const Stream&) = delete;

    /** Opens the file at path as source; false when it cannot be read as one. */
    bool open(const QString& path, Source source);
    /** The frames a second, once open. */
    int sampleRate() const;
    /**
     * The samples of a frame it gives, interleaved: 1, or 2 for an audio file or the sound of a
     * video (KHANDAQ, MED-04) of two channels.
     */
    int channels() const;
    /** The length the file says it has, in milliseconds; -1 when it says none. */
    qint64 lengthMs() const;
    /** The frame the next read starts at, counted from the first frame of the file. */
    qint64 position() const;
    /** The next read starts at frame; false when the file cannot be read from there. */
    bool seek(qint64 frame);
    /**
     * Appends up to frames frames to out; ended says that the file has no more after them. False
     * when the file cannot be read on, or a voice note goes past its limits.
     */
    bool read(qint64 frames, std::vector<int16_t>* out, bool* ended);
    /**
     * KHANDAQ (13.12.2026): the file is closed now, not when the last holder of the stream lets it
     * go; it reads nothing more. Windows removes no file that is open.
     */
    void close();
    /**
     * KHANDAQ (13.12.2026): a read under way on another thread ends at its next packet, as one of a
     * file that cannot be read on, and so does every read after it. Any thread may call it: a note
     * deleted does not wait for the whole of it to be decoded.
     */
    void cancel();
    /**
     * KHANDAQ (13.12.2026): reads end as cancel() has them end once *flag is set too; flag outlives
     * every read of the stream.
     */
    void cancelOn(const std::atomic<bool>* flag);

private:
    struct Session;

    bool start();
    /** The next frame of the decoder appended to out, and the sample it starts at (-1: none). */
    bool decodeNext(std::vector<int16_t>* out, qint64* startSample, bool* ended);
    /** Reads on and drops what comes until frame; false when it cannot. */
    bool skipTo(qint64 frame);
    /** Back to the first frame, as when the file was opened. */
    bool rewind();

    std::unique_ptr<Session> session;
    QString path;
    Source source = Source::VoiceNote;
    int rate = 0;
    int outChannels = 1;
    qint64 length = -1;
    /** The time of the first frame, in samples: the frames are counted from it. */
    qint64 originSample = 0;
    qint64 next = 0;
    /** What the decoder gave from next on that no read has taken yet. */
    std::vector<int16_t> carry;
    bool drained = false;
    std::atomic<bool> cancelled{false};
    const std::atomic<bool>* cancelFlag = nullptr;
};

/**
 * Appends frames of the decoder to one channel: the channels are averaged, floats clipped to the
 * 16-bit range. planes holds one pointer per channel when planar, else one interleaved buffer.
 */
void appendMono(const uint8_t* const* planes, SampleKind kind, bool planar, int channels,
                int frames, std::vector<int16_t>* out);

/**
 * KHANDAQ (media seek, 30.11.2026): appends frames of two channels as they are, interleaved,
 * floats clipped to the 16-bit range; as appendMono for the layout of planes.
 */
void appendStereo(const uint8_t* const* planes, SampleKind kind, bool planar, int frames,
                  std::vector<int16_t>* out);

/**
 * AVERROR_EOF without the C cast inside its macro, which the warnings of the CI builds reject;
 * AirVoiceEncoder reads the end of its encoder with it too.
 */
constexpr int endOfFile =
    -static_cast<int>(static_cast<unsigned>('E') | (static_cast<unsigned>('O') << 8)
                      | (static_cast<unsigned>('F') << 16) | (static_cast<unsigned>(' ') << 24));

} // namespace AirVoiceDecoder
