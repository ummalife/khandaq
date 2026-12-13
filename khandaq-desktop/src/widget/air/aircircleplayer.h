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

#include "src/model/air/airvoicedecoder.h"

#include <QByteArray>
#include <QElapsedTimer>
#include <QFutureWatcher>
#include <QImage>
#include <QObject>
#include <QSet>
#include <QString>
#include <QTimer>
#include <QVector>

#include <atomic>
#include <deque>
#include <functional>
#include <memory>

class IAudioControl;
class IAudioSink;

namespace AirVideoFrame {
class Reader;
}

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): plays video messages, the circles, inside
 * the app, one at a time: muted and looping while one autoplays, from the start with sound on a
 * tap. The pictures are read with the FFmpeg of the build (AirVideoFrame::Reader) off the main
 * thread, a few ahead, and shown at their times in the file; the sound is read whole as a voice
 * note's is (AirVoiceDecoder::decode: AAC, its floats turned into 16-bit samples here) and played
 * through the output of calls and voice notes, OpenAL. No new dependency, no system player: other
 * videos still go to the system's player (MED-04).
 *
 * A circle with sound stops a voice note, and a voice note stops it. A circle whose sound cannot be
 * read, or with no output, plays its pictures by the clock, silent.
 */
class AirCirclePlayer : public QObject
{
    Q_OBJECT
public:
    enum class Mode
    {
        /** Its first picture, as its entry shows it. */
        Rest,
        /** Autoplay: muted, looping. */
        Muted,
        /** A tap: with sound, the ring running. */
        Sound,
        /** A second tap: where it stood, grown. */
        Paused,
    };

    /**
     * The marks of the circles of theirs played with sound to their end, on this device only
     * (Air::LocalStore): whether one is played, and marking one.
     */
    struct PlayedMarks
    {
        std::function<bool(const QByteArray& fileId)> played;
        std::function<void(const QByteArray& fileId)> mark;
    };

    /** What the system asks of an autoplay (docs/VIDEO-MESSAGES.md section 5). */
    struct SystemAsks
    {
        bool reducedMotion = false;
        bool powerSaver = false;
    };

    static AirCirclePlayer& instance();
    ~AirCirclePlayer() override;

    /**
     * Where what the system asks is read when a transcript chooses its autoplay: the system's own
     * answers (SystemAppearance), asked live, unless a test gives its own; null takes the system's
     * back.
     */
    void setSystemAsks(const std::function<SystemAsks()>& source);
    SystemAsks systemAsks() const;

    /** The output to play the sound through; null stops a circle with sound. */
    void setAudio(IAudioControl* audio);
    void setPlayedMarks(const PlayedMarks& marks);
    /** Whether the circle of fileId was played with sound to its end on this device. */
    bool isPlayed(const QByteArray& fileId) const;

    /**
     * The circle at path autoplays, muted and looping; any other that autoplayed stops. Empty: none
     * autoplays. Nothing changes while a circle plays with sound or stands paused.
     */
    void setAutoplay(const QString& path);
    /** The circle that autoplays now; empty for none. */
    QString autoplaying() const;

    /**
     * A tap on the circle at path: from the start with sound; a second tap pauses it, a third goes
     * on from there. theirs: once it is heard to its end it is marked played (setPlayedMarks).
     */
    void toggle(const QString& path, const QByteArray& fileId, bool theirs);
    /** The circle at path stops, if it plays or stands paused, and is back at rest. */
    void stop(const QString& path);
    /** Whatever plays stops: the conversation was left. */
    void stopAll();
    /**
     * KHANDAQ (13.12.2026): the circle at path stops and the player lets go of its file, so that
     * it can be removed: Windows removes no file that is open. A read under way is cancelled at its
     * next picture or packet of sound and waited for at most releaseWaitMs, so a circle deleted
     * never waits for the whole of a long sound; one still running then (a loaded or emulated
     * machine) closes the file as it ends.
     */
    void release(const QString& path);
    static constexpr int releaseWaitMs = 50;
    /**
     * KHANDAQ (13.12.2026): for a test, every read of a circle holds its file ms longer once open,
     * and a cancel does not shorten it: a read that runs past releaseWaitMs, as on a loaded
     * machine. 0, as the app has it, for none.
     */
    static void setReadLingerForTest(int ms);
    /**
     * KHANDAQ (MED-19, docs/VIDEO-MESSAGES.md section 5): a recording starts: the circle that plays
     * with sound pauses where it stands, as a second tap pauses it (the microphone would hear it,
     * and nothing follows it); a muted autoplay goes on.
     */
    void pauseSound();

    Mode mode(const QString& path) const;
    /** Where the circle at path is, with sound or paused, in ms; 0 for any other. */
    qint64 positionMs(const QString& path) const;
    /** Its length once known, in ms; -1 before, and for any other. */
    qint64 lengthMs(const QString& path) const;
    /** The picture it shows now; null while it shows none of its own (Rest, or before the first). */
    QImage picture(const QString& path) const;

signals:
    /** The circle at path changed its mode, or moved on (the ring, the time left). */
    void changed(const QString& path);
    /** The circle at path changed its mode only: it started, paused, went on or stopped. */
    void modeChanged(const QString& path);
    /** The circle at path shows a new picture. */
    void pictureChanged(const QString& path);
    /** The circle at path was heard to its end. */
    void playedToEnd(const QString& path);

private:
    struct Frame
    {
        qint64 ms = 0;
        QImage picture;
    };
    /** What a read off the main thread brings. */
    struct Batch
    {
        int generation = 0;
        std::shared_ptr<AirVideoFrame::Reader> reader;
        QVector<Frame> frames;
        bool fine = false;
        bool ended = false;
        qint64 lengthMs = -1;
        double frameRate = 0;
        /** The sound, read with the first batch of a play with sound. */
        std::shared_ptr<AirVoiceDecoder::Pcm> sound;
        bool soundAsked = false;
    };

    AirCirclePlayer();
    /** Leaves whatever played for path in mode, from the start. */
    void start(const QString& path, Mode mode);
    void toRest();
    /**
     * KHANDAQ (13.12.2026): the last read, once over, keeps its reader in its result; one of an
     * older start or loop is closed, so a circle that stopped does not keep its file open.
     */
    void closeOldRead();
    /** Asks for the next pictures when few wait and none are read now. */
    void readOn();
    void onRead();
    void tick();
    /** The time of the pictures now, in ms of the file (of its loop, while muted). */
    qint64 clockMs() const;
    /** Hands the output the sound of the next moments. */
    void feed();
    void startSound(qint64 fromMs);
    void silence();
    /** KHANDAQ (task 29): a circle with sound pauses where it stands, grown, as a second tap does. */
    void pauseHere();
    /** KHANDAQ (task 29): the output of the sink that plays went (OpenAL's device changed). */
    void onSinkLost();
    qint64 length() const;

    IAudioControl* audio = nullptr;
    std::unique_ptr<IAudioSink> sink;
    PlayedMarks marks;
    std::function<SystemAsks()> asks;

    /**
     * The files that could not be played: none of them autoplays again, so a transcript does not
     * ask for one over and over; a tap still tries.
     */
    QSet<QString> unplayable;
    QString current;
    QByteArray currentId;
    bool currentTheirs = false;
    Mode currentMode = Mode::Rest;
    /** Every start, and every new loop, reads anew: what an older read brings is dropped. */
    int generation = 0;
    std::shared_ptr<AirVideoFrame::Reader> reader;
    bool readerEnded = false;
    /** The read asks for the sound with its first batch. */
    bool soundWanted = false;
    QFutureWatcher<Batch> reading;
    int readingGeneration = -1;
    /**
     * KHANDAQ (13.12.2026): set, the read under way ends at its next picture or packet of sound: a
     * read of an older start is cancelled (closeOldRead), so a circle let go waits for none of it.
     */
    std::shared_ptr<std::atomic<bool>> readingCancel;
    std::deque<Frame> waiting;
    QImage shown;
    qint64 fileLengthMs = -1;
    double frameRate = 0;
    /** The time of the last picture of a loop, and where the loop started on the clock. */
    qint64 lastFrameMs = 0;
    qint64 loopStartMs = 0;

    std::shared_ptr<AirVoiceDecoder::Pcm> sound;
    /** Where the clock started from, in ms of the file; the clock runs while it plays. */
    qint64 offsetMs = 0;
    QElapsedTimer clock;
    /** The next sample of the sound to hand the output. */
    qint64 nextSample = 0;
    qint64 firstSample = 0;
    /** KHANDAQ (task 29): the output of the sink went; the circle pauses at the next turn of the loop. */
    bool sinkLost = false;
    QTimer ticker;
};
