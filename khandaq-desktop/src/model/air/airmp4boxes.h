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

#include <cstdint>
#include <vector>

/**
 * KHANDAQ (0.2.60; shared since task 26): the boxes of the MP4 files the desktop writes itself, the
 * voice notes (AirVoiceEncoder) and the video messages (AirCircleEncoder). The builds link no FFmpeg
 * muxer, which the FFmpeg waivers in security-waivers.json rest on, so the files are put together
 * here.
 */
namespace AirMp4 {

/**
 * ISO base media boxes (ISO 14496-12), big-endian, written into one buffer: open() leaves room for
 * the size, close() writes it once the box is whole.
 */
class Boxes
{
public:
    void u8(uint32_t value)
    {
        bytes.append(static_cast<char>(static_cast<uint8_t>(value & 0xFF)));
    }
    void u16(uint32_t value)
    {
        u8(value >> 8);
        u8(value);
    }
    void u24(uint32_t value)
    {
        u8(value >> 16);
        u16(value & 0xFFFF);
    }
    void u32(uint32_t value)
    {
        u16(value >> 16);
        u16(value & 0xFFFF);
    }
    void type(const char* fourcc)
    {
        bytes.append(fourcc, 4);
    }
    void zeros(int count)
    {
        bytes.append(QByteArray(count, '\0'));
    }
    void raw(const QByteArray& data)
    {
        bytes.append(data);
    }
    /** The unity matrix of mvhd and tkhd. */
    void matrix()
    {
        const uint32_t unity[9] = {0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000};
        for (const uint32_t value : unity) {
            u32(value);
        }
    }
    int open(const char* fourcc)
    {
        const int at = bytes.size();
        u32(0);
        type(fourcc);
        return at;
    }
    int openFull(const char* fourcc, uint32_t version, uint32_t flags)
    {
        const int at = open(fourcc);
        u8(version);
        u24(flags);
        return at;
    }
    void close(int at)
    {
        const auto size = static_cast<uint32_t>(bytes.size() - at);
        for (int i = 0; i < 4; ++i) {
            bytes[at + i] = static_cast<char>(static_cast<uint8_t>((size >> (24 - 8 * i)) & 0xFF));
        }
    }
    /** A descriptor of esds (ISO 14496-1): its tag, then its size in four bytes of 7 bits. */
    void descriptor(uint32_t tag, uint32_t size)
    {
        u8(tag);
        u8(((size >> 21) & 0x7F) | 0x80);
        u8(((size >> 14) & 0x7F) | 0x80);
        u8(((size >> 7) & 0x7F) | 0x80);
        u8(size & 0x7F);
    }
    /**
     * stsc: which chunk holds how many samples, from the samples of each chunk in their order; a
     * run of chunks of the same count is one entry.
     */
    void chunkSamples(const std::vector<uint32_t>& counts)
    {
        const int stsc = openFull("stsc", 0, 0);
        const int entriesAt = bytes.size();
        u32(0);
        uint32_t entries = 0;
        for (size_t i = 0; i < counts.size(); ++i) {
            if (i > 0 && counts[i] == counts[i - 1]) {
                continue;
            }
            u32(static_cast<uint32_t>(i + 1)); // the first chunk of the run
            u32(counts[i]);
            u32(1); // the sample entry
            ++entries;
        }
        for (int i = 0; i < 4; ++i) {
            bytes[entriesAt + i] =
                static_cast<char>(static_cast<uint8_t>((entries >> (24 - 8 * i)) & 0xFF));
        }
        close(stsc);
    }
    /** stco: where each chunk starts in the file. */
    void chunkOffsets(const std::vector<uint32_t>& offsets)
    {
        const int stco = openFull("stco", 0, 0);
        u32(static_cast<uint32_t>(offsets.size()));
        for (const uint32_t offset : offsets) {
            u32(offset);
        }
        close(stco);
    }

    QByteArray bytes;
};

} // namespace AirMp4
