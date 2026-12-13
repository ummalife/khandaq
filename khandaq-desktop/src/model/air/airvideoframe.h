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

#include <QImage>
#include <QSize>
#include <QString>

#include <memory>

/**
 * KHANDAQ (parity 28.11.2026, inbox #34): the first picture of a video, which its entry shows as
 * the phones do, read with the FFmpeg the client links for calls and voice notes. The builds read
 * MP4 and MOV files (the MOV demuxer) in H.264 and H.265 (on Windows since MED-04); any other video
 * has no picture, and its entry stays the line of a file.
 */
namespace AirVideoFrame {

struct Picture
{
    /** The first picture, upright, within the size asked for; null when there is none. */
    QImage image;
    /** The size the video plays at, upright: its turn and the shape of its pixels applied. */
    QSize shape;
};

/** Whether this build reads videos at all: the MOV demuxer and the H.264 decoder. */
bool canRead();

/**
 * The first picture of the video at path, scaled to fit within most and never larger than the
 * video plays. A video comes from another person, so only what the phones send is read: MP4 or
 * MOV with H.264 or H.265, at most 64 megapixels a picture, its first picture among the first
 * packets of the file. Anything else has no picture.
 * Reads and decodes the file: never on the main thread.
 */
Picture firstPicture(const QString& path, const QSize& most);

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the pictures of a video one after another,
 * as a circle plays in its tile: each upright, within the size asked for and never larger than the
 * video plays, with its time from the first one. What is read is what firstPicture reads (MP4 or
 * MOV, H.264 or H.265, at most 64 megapixels a picture); the sound and the other tracks are not
 * read. Reads and decodes the file: never on the main thread, and by one thread at a time.
 */
class Reader
{
public:
    Reader();
    ~Reader();
    Reader(const Reader&) = delete;
    Reader& operator=(const Reader&) = delete;

    /**
     * Opens the video at path; false when there is none this build reads. KHANDAQ (MED-04):
     * threads decode it, 1 as a circle is read, 0 as many as the computer has (the viewer's
     * videos are as large as a phone records).
     */
    bool open(const QString& path, const QSize& most, int threads = 1);
    /** The pictures a second the file says it plays at; 0 when it says none. */
    double frameRate() const;
    /** The length the file says it has, in milliseconds; -1 when it says none. */
    qint64 lengthMs() const;
    /** The size the video plays at, upright, once open. */
    QSize shape() const;
    /**
     * The next picture and its time in milliseconds from the first one; false when there is none:
     * ended says that the file came to its end, else it could not be read on.
     */
    bool next(QImage* picture, qint64* ms, bool* ended);
    /**
     * KHANDAQ (MED-04, 10.12.2026): the next picture is the one at ms (from the first one), or
     * the last one when ms is past them: exact, the first picture at ms or later (half the time of
     * a picture early counts as at ms), decoded on from the key picture before it; not exact, that
     * key picture itself, as a dragged bar shows where it is fast. False when the file cannot be
     * read from there; it is then read no more.
     */
    bool seek(qint64 ms, bool exact);
    /**
     * KHANDAQ (13.12.2026): the file is closed now, not when the last holder of the reader lets it
     * go; it reads nothing more. Windows removes no file that is open.
     */
    void close();

private:
    struct State;
    std::unique_ptr<State> state;
};

} // namespace AirVideoFrame
