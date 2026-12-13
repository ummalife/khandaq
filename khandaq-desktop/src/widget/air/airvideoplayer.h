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

#include <QElapsedTimer>
#include <QFutureWatcher>
#include <QImage>
#include <QObject>
#include <QSize>
#include <QString>
#include <QTimer>
#include <QVector>

#include <cstdint>
#include <deque>
#include <memory>
#include <vector>

class IAudioControl;
class IAudioSink;

namespace AirVideoFrame {
class Reader;
}

namespace AirVoiceDecoder {
class Stream;
}

/**
 * KHANDAQ (MED-04, 10.12.2026): plays a video someone sent inside the app, in the viewer
 * (ImageViewerWidget), one at a time, as the phones play one in theirs: play and pause, a place on
 * the bar, the volume and mute. The pictures are read with the FFmpeg of the build
 * (AirVideoFrame::Reader, MP4 or MOV in H.264, and H.265 where the build has its decoder) off the
 * main thread, a few ahead, and shown at their times in the file; the sound (AirVoiceDecoder::
 * Stream, AAC) is read a piece at a time from where the video stands and played through the output
 * of calls and voice notes, OpenAL, its volume applied to the samples here, so the output's own
 * volume (calls) is never touched. No new dependency and no system player: a video this build does
 * not read fails (failed), and the viewer leaves it to the system's.
 *
 * The sound leads: the time of the pictures never runs past the sound handed to the output, and
 * waits while the next piece of it is read. A video without a sound this build reads, muted, at
 * volume 0 or with no output plays its pictures by the clock, silent. A video with sound stops a
 * voice note and a circle; one of them that starts pauses it.
 */
class AirVideoPlayer : public QObject
{
    Q_OBJECT
public:
    static AirVideoPlayer& instance();
    ~AirVideoPlayer() override;

    /** The output to play the sound through; null plays the pictures alone. */
    void setAudio(IAudioControl* audio);

    /**
     * Opens the video at path, its pictures within most pixels and never larger than it plays, and
     * plays it once its first picture is read when playing says so. Whatever was open closes.
     */
    void open(const QString& path, const QSize& most, bool playing);
    /**
     * Stops and forgets the video: the viewer closed or shows another item. KHANDAQ (13.12.2026):
     * its file is let go at once, or by a read under way as it ends.
     */
    void close();
    /** The video open now; empty for none. */
    QString path() const;

    /** Its first picture is read: it plays here. */
    bool isReady() const;
    /** It could not be played here. */
    bool hasFailed() const;
    /**
     * It plays, or will as soon as what it needs is read; while the bar is held, whether it played
     * as it was taken.
     */
    bool isPlaying() const;
    void play();
    void pause();
    void toggle();

    /** It goes to ms exactly: playing, it plays on from there; paused, it stays paused there. */
    void seek(qint64 ms);
    /** The bar is taken: the sound stops and the pictures wait, until release. */
    void hold();
    /** The bar is dragged to ms: its picture there follows fast (the key picture before it). */
    void scrub(qint64 ms);
    /**
     * The bar is let go at ms: the place exactly, and it plays on from there if it played as the
     * bar was taken (Air::VideoPlayback::resumes).
     */
    void release(qint64 ms);
    bool isHeld() const;

    /** Where it stands, in ms from its first picture. */
    qint64 positionMs() const;
    /** Its length once open, in ms; -1 before, or when the file says none. */
    qint64 lengthMs() const;
    /** The picture it shows now; null before the first. */
    QImage picture() const;
    /** The size it plays at, upright, once open. */
    QSize shape() const;
    /** It has a sound this build plays: known once open. */
    bool hasSound() const;

    /** The volume of its sound, 0 to Air::VideoPlayback::fullVolume; it stays for the next video. */
    int volume() const;
    void setVolume(int percent);
    bool isMuted() const;
    void setMuted(bool muted);

signals:
    /** It started, paused, moved on, changed its volume, opened or closed. */
    void changed();
    /** It shows a new picture. */
    void pictureChanged();
    /** The video at path cannot be played here. */
    void failed(const QString& path);
    /** It came to its end and stands there, paused. */
    void ended();

private:
    struct Frame
    {
        qint64 ms = 0;
        QImage picture;
    };
    /** What a read of the pictures off the main thread brings. */
    struct Batch
    {
        int generation = 0;
        int seekGeneration = 0;
        /** The file was opened by this read: what follows is known. */
        bool opened = false;
        std::shared_ptr<AirVideoFrame::Reader> reader;
        std::shared_ptr<AirVoiceDecoder::Stream> sound;
        qint64 lengthMs = -1;
        double frameRate = 0;
        QSize shape;
        /** The place a seek of this read landed at; -1 for none. */
        qint64 landedAt = -1;
        QVector<Frame> frames;
        bool fine = false;
        bool ended = false;
    };
    /** A piece of the sound read off the main thread. */
    struct Piece
    {
        int generation = 0;
        bool fine = false;
        /** The frame of the sound its first frame is. */
        qint64 from = 0;
        std::vector<int16_t> samples;
        bool ended = false;
    };

    AirVideoPlayer();
    /** Reads what the pictures need next: the file, a place, or the next few. */
    void readOn();
    void onRead();
    /**
     * KHANDAQ (13.12.2026): the last read of the pictures, once over, keeps the file's reader and
     * sound in its result; those of a video closed are closed, the sound once no read of it runs.
     * Windows removes no file that is open.
     */
    void closeOldReads();
    /** The pictures go to ms, exactly or fast, once the read now ends. */
    void askPlace(qint64 ms, bool exact);
    /** The clock and the sound start, once all they need is here. */
    void startPlayback();
    void tick();
    /** Hands the output the sound of the next moments. */
    void feed();
    void readSoundOn();
    void readSoundFrom(qint64 frame);
    void onSoundRead();
    /** The clock and the sound stop where they are. */
    void silence();
    /** Stops and starts again where it is: a new volume is heard at once. */
    void restartSound();
    void fail();
    void finish();
    qint64 length() const;
    qint64 clamped(qint64 ms) const;
    bool soundWanted() const;
    bool soundHolds(qint64 frame) const;
    qint64 soundBufferEnd() const;
    qint64 soundFrameOf(qint64 ms) const;

    IAudioControl* audio = nullptr;
    std::unique_ptr<IAudioSink> sink;
    QString current;
    QSize most;

    /** Every open and close reads anew: what an older read brings is dropped. */
    int generation = 0;
    /** And every place asked for: the pictures read before it are dropped. */
    int seekGeneration = 0;
    std::shared_ptr<AirVideoFrame::Reader> reader;
    QFutureWatcher<Batch> reading;
    bool ready = false;
    bool broken = false;
    bool readerEnded = false;
    /** A place asked for that no read took yet: -1 for none. */
    qint64 pendingMs = -1;
    bool pendingExact = true;
    /** The pictures wait for the first one of a new place (an open, a seek). */
    bool landing = false;
    std::deque<Frame> waiting;
    QImage shown;
    qint64 fileLengthMs = -1;
    double frameRate = 0;
    QSize videoShape;

    bool wanted = false;
    bool held = false;
    bool heldWasPlaying = false;
    /** Where it stands while the clock does not run, or where the clock started from. */
    qint64 offsetMs = 0;
    QElapsedTimer clock;
    QTimer ticker;

    std::shared_ptr<AirVoiceDecoder::Stream> sound;
    QFutureWatcher<Piece> soundReading;
    int soundRate = 0;
    int soundChannels = 1;
    std::vector<int16_t> soundBuffer;
    qint64 soundStart = 0;
    bool soundEnds = false;
    /** The frames of the sound handed to the output: from soundFirst, the next one soundNext. */
    qint64 soundFirst = 0;
    qint64 soundNext = 0;

    int volumePercent;
    bool muted = false;
};
