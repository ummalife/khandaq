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

#include "src/model/air/airplaybackspeed.h"
#include "src/model/air/airtimestretch.h"
#include "src/model/air/airvoicedecoder.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airtokens.h"

#include <QElapsedTimer>
#include <QFutureWatcher>
#include <QPointer>
#include <QTimer>
#include <QWidget>

#include <memory>

class AirButton;
class AirPlayButton;
class IAudioControl;
class IAudioSink;
class QLabel;
class VideoSource;

/**
 * kq-bar: the bar of a transfer, 6 px high, a round track on the sunken ground and the part done in
 * ink. It fills from the start edge of the interface.
 */
class AirProgressBar : public QWidget
{
    Q_OBJECT
public:
    explicit AirProgressBar(QWidget* parent = nullptr);

    /** 0 to 1. */
    void setProgress(double share);
    double progress() const;
    /** KHANDAQ (#102): in a bubble: the track in its plate, the part done in its ink. */
    void setInks(AirTokens::Color track, AirTokens::Color done);

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    double share = 0;
    AirTokens::Color trackColor = AirTokens::Color::Sunken;
    AirTokens::Color doneColor = AirTokens::Color::Ink;
};

/**
 * The wave of a voice note. The notes carry no samples to draw, so the bars are a fixed
 * pseudo-wave, the same on every client (ChatVoiceMessageView.swift); the part played is in ink. A
 * click moves the note to that point.
 *
 * KHANDAQ (voice knob, 29.11.2026): a round knob in the colour of the part played stands where the
 * note is, at its start before it is heard. The pointer drags it, and it grows while it does; with
 * the focus the arrows move it by 5 s (Air::VoiceSeek). A screen reader hears a slider whose value
 * is "0:12 of 0:40".
 */
class AirVoiceWave : public QWidget
{
    Q_OBJECT
public:
    explicit AirVoiceWave(QWidget* parent = nullptr);

    void setPlayed(double share);
    double played() const;
    /** The length of the note in ms, for the arrows and the value; -1 while it is not known. */
    void setLength(qint64 lengthMs);
    qint64 length() const;
    /** The pointer drags the knob: from a press on the wave to its release. */
    bool isHeld() const;
    /** The knob across, in px: Air::VoiceSeek::heldKnobPx while it is held, else knobPx. */
    int knobDiameter() const;
    /**
     * KHANDAQ (01.12.2026, #102): in a bubble: the part played and the knob in its ink, the rest in
     * its meta, all of it in meta while the note is not here.
     */
    void setInks(AirTokens::Color ink, AirTokens::Color meta);
    /** A screen reader hears this as its value, "0:12 of 0:40"; empty for an unknown length. */
    QString valueText() const;
    /**
     * The knob goes to positionMs and the note is asked to go on from there, as by an arrow; false
     * says it did not: the note is not here, its length is not known, or the pointer holds it.
     */
    bool moveTo(qint64 positionMs);
    /**
     * An arrow with no modifier moves the note by Air::VoiceSeek::stepMs, and true says it did. The
     * note sends here the arrows its other parts get.
     */
    bool takeArrow(int key, Qt::KeyboardModifiers modifiers);

    QSize sizeHint() const override;

signals:
    /**
     * The note should go on from share (0 to 1) of its length: a click, the end of a drag, or an
     * arrow.
     */
    void seekRequested(double share);
    /** The pointer drags the knob to share, a press or a move of a drag. */
    void scrubbed(double share);

protected:
    void paintEvent(QPaintEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void mouseMoveEvent(QMouseEvent* event) override;
    void mouseReleaseEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    double shareAt(const QPoint& point) const;
    void showShare(double value);
    /** Tells a screen reader that the knob moved, after a move of the person. */
    void tellValue();

    double share = 0;
    /** The share the last paint showed: the wave repaints once the knob has moved half a pixel. */
    double paintedShare = 0;
    qint64 lengthMs = -1;
    /** A drag is on: the wave follows the pointer, not the player, until it is let go. */
    bool held = false;
    AirTokens::Color playedColor = AirTokens::Color::Ink;
    AirTokens::Color restColor = AirTokens::Color::LineStrong;
    /** While the note is not here: the part played, and the rest. */
    AirTokens::Color playedDisabled = AirTokens::Color::Ink3;
    AirTokens::Color restDisabled = AirTokens::Color::Line;
};

/**
 * Plays voice notes, one at a time, inside the app: the note is read whole into one channel
 * (AirVoiceDecoder) and played through the audio output of calls. Where this build cannot read a
 * note (an FFmpeg without the M4A demuxer or the AAC decoder), or there is no audio output, the
 * note opens in the system's player instead.
 *
 * KHANDAQ (media seek, 30.11.2026): an audio file plays here too (AirVoiceDecoder::
 * canReadAudioFile), read a piece at a time from where it plays (AirVoiceDecoder::Stream), so an
 * hour of it takes a few seconds of memory. A point not read yet waits for its piece with the knob
 * already there; the sound goes on from it once the piece is here.
 *
 * KHANDAQ (media speed, 30.11.2026): it plays at the speed of the app (Air::PlaybackSpeed), the
 * pitch kept (Air::TimeStretch); a new speed goes on from where the note is.
 */
class AirVoicePlayer : public QObject
{
    Q_OBJECT
public:
    static AirVoicePlayer& instance();
    ~AirVoicePlayer() override;

    /** The output to play through; null stops whatever plays and leaves only the system player. */
    void setAudio(IAudioControl* audio);

    /** Plays the note at path from where it stands, or pauses it while it plays. */
    void toggle(const QString& path);
    /** Plays the note at path from share (0 to 1) of its length. */
    void seek(const QString& path, double share);
    /**
     * KHANDAQ (voice knob, 29.11.2026): the note at path stands at ms, paused, and plays from there
     * when it plays next: the knob was moved on a note that did not play. Nothing is read for it.
     */
    void place(const QString& path, qint64 ms);
    /**
     * Stops the note that plays, if any, and puts it back to its start. KHANDAQ (13.12.2026): it
     * lets go of its file, which the next play reads again; a read under way closes it as it ends.
     */
    void stop();
    /**
     * KHANDAQ (13.12.2026): the note at path stops and the player lets go of its file, so that it
     * can be removed: Windows removes no file that is open. A read under way is cancelled at its
     * next packet and waited for at most releaseWaitMs, so a note deleted never waits for the
     * whole of a long one to be decoded; one still running then (a loaded or emulated machine)
     * closes the file as it ends, and a removal tries again (NotesDispatcher::removeNote).
     */
    void release(const QString& path);
    static constexpr int releaseWaitMs = 50;

    /** The note at path plays, or is about to once it is read. */
    bool isPlaying(const QString& path) const;
    /**
     * KHANDAQ (media seek, 30.11.2026): the note at path should play and waits for the piece of
     * the file where it stands to be read.
     */
    bool isWaiting(const QString& path) const;
    /** How far the note at path has played, in milliseconds; 0 for any other. */
    qint64 positionMs(const QString& path) const;
    /**
     * The length of the note at path once it has been read, in milliseconds; -1 before. KHANDAQ
     * (media seek, 30.11.2026): for an audio file, the length its header says until its end has
     * been read, and -1 while neither is known.
     */
    qint64 lengthMs(const QString& path) const;

    /**
     * KHANDAQ (media speed, 30.11.2026): the speed every note plays at, in percent
     * (Air::PlaybackSpeed); a note that plays goes on at it from where it is.
     */
    void setSpeed(int percent);
    int speed() const;
    /** The next speed of Air::PlaybackSpeed, as a press on the speed of a note asks. */
    void cycleSpeed();

signals:
    /** The note at path started, paused, ended or went on. */
    void changed(const QString& path);
    /** The note at path can be played neither here nor by the system. */
    void failed(const QString& path);
    /** KHANDAQ (media speed, 30.11.2026): the speed changed, to be kept for the next start. */
    void speedChanged(int percent);
    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md section 2): the note at path played to the end of its file
     * by itself, told after changed; never after a pause, a stop, another note, a piece of the file
     * that could not be read, or the output gone. seekLeftMs: how much of it was left to play after
     * the last seek by hand, -1 for none since it was started from its start.
     */
    void playedToEnd(const QString& path, qint64 seekLeftMs);
    /**
     * KHANDAQ (task 29): stop() was asked, whether a note played or not: a call, a recording or a
     * circle that starts. A chain that waits for its next one ends with it.
     */
    void stopped();

private:
    /** KHANDAQ (media seek, 30.11.2026): a piece of the file read off the main thread. */
    struct Piece
    {
        std::shared_ptr<AirVoiceDecoder::Stream> stream;
        bool fine = false;
        int sampleRate = 0;
        int channels = 1;
        qint64 lengthMs = -1;
        /** The frame of the file its first frame is. */
        qint64 from = 0;
        std::vector<int16_t> samples;
        bool ended = false;
    };

    AirVoicePlayer();
    void select(const QString& path);
    /**
     * KHANDAQ (13.12.2026): what was read of the note goes, and its file is closed; a read under
     * way is of what went.
     */
    void letGoOfFile();
    /**
     * KHANDAQ (13.12.2026): the last read, once over, keeps its stream in its result; one that is
     * not the stream in use is closed.
     */
    void closeOldRead();
    /** Asks for the piece the note needs next, if it needs one and none is read now. */
    void readOn();
    /** Reads from fromFrame, or from fromMs once the file is open (0 or more). */
    void readFrom(qint64 fromFrame, qint64 fromMs);
    void onRead();
    /** Starts the sound at ms, or waits for its piece. */
    void playFrom(qint64 ms);
    /** Hands the output the sound of the next seconds, a short piece at a time. */
    void feed();
    void tick();
    void silence();
    /** KHANDAQ (task 29): the note stops where it stands, as a pause does, told as such. */
    void pauseHere();
    /** KHANDAQ (task 29): the output of the sink that plays went (OpenAL's device changed). */
    void onSinkLost();
    void handOver(const QString& path);
    qint64 currentPositionMs() const;
    bool opened() const;
    /** Whether the frame is read, or past the end of the file. */
    bool holds(qint64 frame) const;
    qint64 bufferEnd() const;
    qint64 frameOf(qint64 ms) const;
    qint64 msOf(qint64 frame) const;

    IAudioControl* audio = nullptr;
    std::unique_ptr<IAudioSink> sink;
    QString current;
    /** The file at current, once open, and what is read of it from bufferStart on. */
    std::shared_ptr<AirVoiceDecoder::Stream> stream;
    int sampleRate = 0;
    int channels = 1;
    qint64 noteLengthMs = -1;
    std::vector<int16_t> buffer;
    qint64 bufferStart = 0;
    /** The file ends where the buffer does. */
    bool bufferEnds = false;
    QFutureWatcher<Piece> reading;
    QString readingPath;
    /**
     * KHANDAQ (13.12.2026): the stream of the read under way, or of the last one: a read of a note
     * let go is cancelled through it, and closed with it once it ends.
     */
    std::shared_ptr<AirVoiceDecoder::Stream> readingStream;
    /** The note should play: it does, or it will once read. */
    bool wanted = false;
    /** Where the note stands while it does not play, or where the sound started from. */
    qint64 offsetMs = 0;
    /** A seek that waits for the note to be read, 0 to 1; negative for none. */
    double pendingShare = -1;
    /**
     * KHANDAQ (task 29): where the last seek by hand put the note, in ms of the file; -1 for none
     * since it started from its start. handSeekWaits: one waits for the note to be read.
     */
    qint64 handSeekMs = -1;
    bool handSeekWaits = false;
    /**
     * KHANDAQ (task 29): a piece of the file could not be read: the buffer ends there, and the note
     * stops there as a failure rather than an end of its file.
     */
    bool readFailed = false;
    /** KHANDAQ (task 29): the output of the sink went; the note pauses at the next turn of the loop. */
    bool sinkLost = false;
    /** The next frame of the file to hand the stretch, and the frames handed the output. */
    qint64 nextFrame = 0;
    qint64 handedFrames = 0;
    bool stretchFinished = false;
    Air::TimeStretch stretch;
    int speedPercent = Air::PlaybackSpeed::normal;
    QElapsedTimer clock;
    QTimer ticker;
};

/**
 * A voice note in the transcript: Listen and Pause on a button of one width, the wave, and the
 * length in tabular figures (the time played while it plays). A note that is not here yet shows its
 * size. Its button waits, unless the note can be fetched now: then Listen asks for it
 * (listenRequested).
 *
 * KHANDAQ (media seek, 30.11.2026): an audio file that is here plays from the same player under its
 * name, with the same knob, arrows and pauses (setTitle). Once the note has been heard part of the
 * way, the time says where it is of its length, "0:42 / 3:15"; "--:--" stands for a length not
 * known yet.
 *
 * KHANDAQ (media speed, 30.11.2026): while it plays or stands part of the way through, a button
 * beside the time says the speed, "1.25x", and a press on it goes to the next one
 * (AirVoicePlayer::cycleSpeed). Its place is kept while it is hidden, so the wave never moves.
 */
class AirVoiceNote : public QWidget
{
    Q_OBJECT
public:
    explicit AirVoiceNote(QWidget* parent = nullptr);
    ~AirVoiceNote() override;

    /**
     * lengthMs comes from the file's header (-1 when unknown); sizeText shows until it is here.
     * fetchable: the note is not here but can be asked for now, so Listen is pressed for it.
     */
    void setNote(const QString& path, qint64 lengthMs, bool here, const QString& sizeText,
                 bool fetchable = false);

    /**
     * KHANDAQ (media seek, 30.11.2026): what it is called, for a screen reader: the name of an
     * audio file; empty for a voice note, which is "Voice message".
     */
    void setTitle(const QString& title);

    /** KHANDAQ (01.12.2026, #102): the inks of the bubble the note stands in. */
    void setInks(AirTokens::Color plate, AirTokens::Color ink, AirTokens::Color meta);

    /** What a screen reader says for it: "Voice message, 0:42". */
    QString spokenText() const;
    /**
     * KHANDAQ (voice knob, 29.11.2026): the pointer drags the knob of the note, from the press on
     * its wave to the release.
     */
    bool isSeeking() const;
    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md section 7): the keyboard focus is on a part of the note
     * (Listen, the wave, the speed); focusListen puts it on Listen.
     */
    bool holdsFocus() const;
    void focusListen();

signals:
    /** Listen was pressed for a note that is not here and can be fetched. */
    void listenRequested();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void restyle();
    void retranslate();
    /** KHANDAQ (media speed, 30.11.2026): the speed button as wide as its widest words. */
    void keepSpeedWidth();
    void refresh();
    void refresh(const QString& changedPath);
    void showFailure(const QString& failedPath);
    /** The length of the note: the player's once it has read it, else the header's; -1 for none. */
    qint64 knownLength() const;
    /**
     * The knob was let go at share, or moved by an arrow: a note that plays goes on from there, one
     * that does not stands there, paused.
     */
    void seekTo(double share);
    /** While the note plays, the knob moves with the sound at every frame. */
    void followSound();

    /** The name a screen reader says: the title, or "Voice message". */
    QString name() const;

    AirPlayButton* button = nullptr;
    AirVoiceWave* wave = nullptr;
    AirButton* speedButton = nullptr;
    QLabel* time = nullptr;
    QTimer* frames = nullptr;
    QString path;
    QString title;
    QString sizeText;
    qint64 headerLengthMs = -1;
    bool here = false;
    bool fetchable = false;
    AirTokens::Color timeColor = AirTokens::Color::Ink3;
};

/**
 * A call in the head of a conversation (E9 on the desktop): a band under the name with the state in
 * words and the buttons of that state, so the transcript stays in view. Nothing on it moves; the
 * time of a call counts in tabular figures.
 */
class AirCallBand : public QWidget
{
    Q_OBJECT
public:
    enum class Phase
    {
        /** No call: the band is hidden. */
        None,
        /** Theirs rings: Decline, With video for a video call, Answer. */
        Incoming,
        /** Ours rings: End. */
        Outgoing,
        /** On a call: the time, the microphone and the sound, End. */
        Active,
        /** Waits for the person to come online, then calls: Cancel. */
        Waiting,
    };

    explicit AirCallBand(QWidget* parent = nullptr);
    ~AirCallBand() override;

    /**
     * person is the short name, for "Waiting for Yusuf to come online"; video says that theirs is a
     * video call, so With video is offered.
     */
    void setPhase(Phase phase, const QString& person = QString(), bool video = false);
    Phase phase() const;
    /** How long the call has been on, shown while Active. */
    void setSeconds(qint64 seconds);
    /** Whether our microphone and their sound are off, for the words of the two switches. */
    void setMuted(bool microphone, bool sound);
    /**
     * KHANDAQ (NOT-03): while it waits, whether the note says that a signal with no text went to
     * their phone (a wake can go to it), as the phones say it.
     */
    void setWakeNote(bool phoneWoken);
    bool wakeNote() const;

    /**
     * KHANDAQ (task 18, D4b): what the band shows, for the band of the lock screen that shows the same call
     * (DESIGN-spaces.md 9.4).
     */
    QString personName() const;
    bool videoOffered() const;
    qint64 elapsedSeconds() const;
    bool microphoneOff() const;
    bool soundOff() const;
    /** Its buttons, pressed from the lock screen's band: as a press on them here. */
    void answer(bool withVideo);
    void decline();
    void end();
    void toggleMicrophone();
    void toggleSound();

    /**
     * KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md): what the small window of the call shows
     * besides: whether the call that is on is a video call and our camera is off in it, their video,
     * and who they are as the tile of the conversation draws them.
     */
    void setVideo(bool video, bool cameraOff);
    bool videoCall() const;
    bool cameraOff() const;
    void setRemoteVideo(VideoSource* source);
    VideoSource* remoteVideo() const;
    void setFace(const AirTile::Face& face);
    AirTile::Face face() const;
    /** Camera pressed in the small window: as Camera on the stage, in a video call that is on. */
    void toggleCamera();

signals:
    /** KHANDAQ (task 18, D4b): the phase, the time or the switches changed. */
    void changed();
    void answerRequested(bool video);
    void declineRequested();
    void endRequested();
    void microphoneToggled();
    void soundToggled();
    void waitCancelled();
    /** KHANDAQ (CALL-04, 13.12.2026): Camera, pressed in the small window of the call. */
    void cameraToggled();

private:
    void restyle();
    void retranslate();

    Phase current = Phase::None;
    QString person;
    bool video = false;
    qint64 seconds = 0;
    bool microphoneMuted = false;
    bool soundMuted = false;
    bool phoneWoken = false;
    bool callVideo = false;
    bool ourCameraOff = false;
    QPointer<VideoSource> theirVideo;
    AirTile::Face who;

    QLabel* glyph = nullptr;
    QLabel* state = nullptr;
    QLabel* note = nullptr;
    AirButton* declineButton = nullptr;
    AirButton* videoButton = nullptr;
    AirButton* answerButton = nullptr;
    AirButton* microphoneButton = nullptr;
    AirButton* soundButton = nullptr;
    AirButton* endButton = nullptr;
    AirButton* cancelButton = nullptr;
};
