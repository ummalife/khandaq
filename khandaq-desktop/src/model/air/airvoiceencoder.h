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

#include <QByteArray>
#include <QString>

#include <cstdint>
#include <vector>

namespace AirMp4 {
class Boxes;
}

/**
 * KHANDAQ (0.2.60): the voice notes the desktop records, written as the phones write theirs: AAC-LC
 * at 64 kbit/s, one channel, in an M4A (MP4) file named "voice_<8 hex>.file.m4a". FFmpeg's native
 * AAC encoder codes the sound and the boxes of the file are written here: the builds link no FFmpeg
 * muxer, which the FFmpeg waivers in security-waivers.json rest on. A build whose FFmpeg has no AAC
 * encoder cannot write notes, and canEncode() says so.
 */
namespace AirVoiceEncoder {

/** The bit rate of a note: a minute is under half a megabyte, as on the phones. */
constexpr int bitRate = 64000;

/** Whether this build can write voice notes at all. */
bool canEncode();

/**
 * Writes samples (one channel of 16 bits at sampleRate, a rate of AAC from 8 to 48 kHz) to path.
 * The file is written beside it under a ".part" name and takes its own name only once whole; on
 * failure nothing is left at either. False for no samples, a rate the encoder does not
 * take, a path that is there already or cannot be written.
 */
bool encode(const std::vector<int16_t>& samples, int sampleRate, const QString& path);

/** A new name for a note: "voice_" and eight random hexadecimal digits, then ".file.m4a". */
QString newNoteName();

// ---- KHANDAQ (task 26): the sound of a video message is coded and boxed the same way ----

/** What FFmpeg's AAC encoder makes of a stretch of sound: raw AAC frames and how to read them. */
struct Aac
{
    std::vector<QByteArray> frames;
    /** The AudioSpecificConfig of the stream (ISO 14496-3), for the esds box. */
    QByteArray config;
    /** Samples of the encoder's delay at the start (1024 for AAC), which the edit list skips. */
    int priming = 0;
    int frameSize = 1024;
};

/**
 * Codes samples (one channel of 16 bits at sampleRate) as AAC-LC frames of one channel at bitRate;
 * false on any error or for no samples.
 */
bool codeAac(const std::vector<int16_t>& samples, int sampleRate, int bitRate, Aac* out);

/**
 * Where the sound lies in the coded frames. The priming of the encoder comes first; the last frame
 * kept holds the end of the sound and lasts only to it, so the track is as long as the priming and
 * the sound together. Apple's reader (that of iOS) takes the edit list only then; otherwise it
 * guesses 2112 samples of priming and cuts the start of the sound.
 */
struct AacSpan
{
    /** Samples of sound the edit list shows after the priming. */
    uint32_t shown = 0;
    /** The length of the track in samples: the priming and the sound. */
    uint32_t length = 0;
    /** The frames the file keeps; any after them hold only the padding of the encoder. */
    uint32_t frames = 0;
};

AacSpan spanOf(const Aac& coded, uint32_t soundSamples);

/**
 * The trak of the sound, as the phones and iTunes write it: an edit list that skips the priming, so
 * the length is that of the sound; times zero. The movie's timescale must be sampleRate: Android
 * before 10 reads the start of the edit in the timescale of the movie. The kept frames lie in
 * chunks of chunkCounts frames each, starting at chunkOffsets in the file.
 */
void writeAudioTrak(AirMp4::Boxes& out, const Aac& coded, int sampleRate, const AacSpan& span,
                    uint32_t trackId, int bitRate, const std::vector<uint32_t>& chunkCounts,
                    const std::vector<uint32_t>& chunkOffsets);

} // namespace AirVoiceEncoder
