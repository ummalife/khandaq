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

#include "aircircleplayer.h"

#include "airmediaparts.h"
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideomessage.h"
#include "src/platform/systemappearance.h"

#include <QDebug>
#include <QGuiApplication>
#include <QThread>
#include <QtConcurrent/QtConcurrentRun>
#include <QtMath>

namespace {
/** How often the picture and the ring follow the clock: about the rate of a screen. */
constexpr int tickMs = 15;
/** How far ahead of what is heard the output gets the sound. */
constexpr qint64 leadMs = 1000;
/** Pictures read at a time, and how few may wait before the next ones are read. */
constexpr int batchFrames = 6;
constexpr size_t fewFrames = 4;

/** The pixels of the largest picture a tile shows: the grown circle on this screen. */
QSize mostPixels()
{
    const qreal ratio = qMax<qreal>(1.0, qGuiApp ? qGuiApp->devicePixelRatio() : 1.0);
    const int side = qCeil(Air::VideoMessage::grownSide * ratio);
    return QSize(side, side);
}
/** KHANDAQ (13.12.2026): setReadLingerForTest. */
std::atomic<int>& readLingerMs()
{
    static std::atomic<int> ms{0};
    return ms;
}
} // namespace

AirCirclePlayer& AirCirclePlayer::instance()
{
    static AirCirclePlayer player;
    return player;
}

AirCirclePlayer::AirCirclePlayer()
{
    ticker.setInterval(tickMs);
    connect(&ticker, &QTimer::timeout, this, &AirCirclePlayer::tick);
    connect(&reading, &QFutureWatcher<Batch>::finished, this, &AirCirclePlayer::onRead);
    // A voice note that starts stops a circle with sound: one sound at a time.
    connect(&AirVoicePlayer::instance(), &AirVoicePlayer::changed, this, [this](const QString& note) {
        if ((currentMode == Mode::Sound || currentMode == Mode::Paused)
            && AirVoicePlayer::instance().isPlaying(note)) {
            toRest();
        }
    });
}

AirCirclePlayer::~AirCirclePlayer()
{
    reading.waitForFinished();
}

void AirCirclePlayer::setAudio(IAudioControl* audio_)
{
    if (audio == audio_) {
        return;
    }
    // The sink belongs to the output it came from: it goes before the output does.
    if (currentMode == Mode::Sound || currentMode == Mode::Paused) {
        toRest();
    }
    sink.reset();
    audio = audio_;
}

void AirCirclePlayer::setSystemAsks(const std::function<SystemAsks()>& source)
{
    asks = source;
}

AirCirclePlayer::SystemAsks AirCirclePlayer::systemAsks() const
{
    if (asks) {
        return asks();
    }
    SystemAsks now;
    now.reducedMotion = SystemAppearance::prefersReducedMotion();
    now.powerSaver = SystemAppearance::prefersLessPower();
    return now;
}

void AirCirclePlayer::setPlayedMarks(const PlayedMarks& marks_)
{
    marks = marks_;
}

bool AirCirclePlayer::isPlayed(const QByteArray& fileId) const
{
    return marks.played && marks.played(fileId);
}

void AirCirclePlayer::setAutoplay(const QString& path)
{
    if (currentMode == Mode::Sound || currentMode == Mode::Paused) {
        return;
    }
    if (path.isEmpty()) {
        if (currentMode == Mode::Muted) {
            toRest();
        }
        return;
    }
    if ((path == current && currentMode == Mode::Muted) || unplayable.contains(path)) {
        return;
    }
    start(path, Mode::Muted);
}

QString AirCirclePlayer::autoplaying() const
{
    return currentMode == Mode::Muted ? current : QString();
}

void AirCirclePlayer::toggle(const QString& path, const QByteArray& fileId, bool theirs)
{
    if (path.isEmpty()) {
        return;
    }
    if (path == current && currentMode == Mode::Sound) {
        // Paused where it stands, grown.
        pauseHere();
        return;
    }
    if (path == current && currentMode == Mode::Paused) {
        currentMode = Mode::Sound;
        startSound(offsetMs);
        emit changed(path);
        emit modeChanged(path);
        return;
    }
    // From the start, with sound: a voice note that plays stops. A file that failed is tried again.
    AirVoicePlayer::instance().stop();
    unplayable.remove(path);
    start(path, Mode::Sound);
    currentId = fileId;
    currentTheirs = theirs;
}

void AirCirclePlayer::pauseSound()
{
    if (currentMode == Mode::Sound) {
        pauseHere();
    }
}

void AirCirclePlayer::stop(const QString& path)
{
    if (!path.isEmpty() && path == current) {
        toRest();
    }
}

void AirCirclePlayer::stopAll()
{
    if (!current.isEmpty()) {
        toRest();
    }
}

void AirCirclePlayer::setReadLingerForTest(int ms)
{
    readLingerMs().store(qMax(0, ms), std::memory_order_relaxed);
}

void AirCirclePlayer::release(const QString& path)
{
    stop(path);
    // A read of an older start was cancelled (closeOldRead) and ends at its next picture or packet
    // of sound: that end is waited for, briefly.
    if (readingGeneration != generation) {
        const QFuture<Batch> under = reading.future();
        QElapsedTimer waited;
        waited.start();
        while (!under.isFinished() && waited.elapsed() < releaseWaitMs) {
            QThread::msleep(1);
        }
    }
    closeOldRead();
}

AirCirclePlayer::Mode AirCirclePlayer::mode(const QString& path) const
{
    return !path.isEmpty() && path == current ? currentMode : Mode::Rest;
}

qint64 AirCirclePlayer::positionMs(const QString& path) const
{
    if (path.isEmpty() || path != current
        || (currentMode != Mode::Sound && currentMode != Mode::Paused)) {
        return 0;
    }
    const qint64 position = qMax<qint64>(0, clockMs());
    const qint64 end = length();
    return end > 0 ? qMin(position, end) : position;
}

qint64 AirCirclePlayer::lengthMs(const QString& path) const
{
    return !path.isEmpty() && path == current ? length() : -1;
}

QImage AirCirclePlayer::picture(const QString& path) const
{
    return !path.isEmpty() && path == current ? shown : QImage();
}

void AirCirclePlayer::start(const QString& path, Mode mode_)
{
    const QString before = current;
    silence();
    clock.invalidate();
    ++generation;
    reader.reset();
    closeOldRead();
    readerEnded = false;
    waiting.clear();
    // The same circle keeps the picture it shows until the first one of its new start comes.
    if (path != before) {
        shown = QImage();
    }
    current = path;
    currentId.clear();
    currentTheirs = false;
    currentMode = mode_;
    sound.reset();
    soundWanted = mode_ == Mode::Sound;
    offsetMs = 0;
    loopStartMs = 0;
    lastFrameMs = 0;
    fileLengthMs = -1;
    frameRate = 0;
    if (!before.isEmpty() && before != path) {
        emit changed(before);
        emit modeChanged(before);
    }
    readOn();
    emit changed(path);
    emit modeChanged(path);
}

void AirCirclePlayer::toRest()
{
    const QString path = current;
    silence();
    clock.invalidate();
    ++generation;
    reader.reset();
    closeOldRead();
    readerEnded = false;
    waiting.clear();
    shown = QImage();
    sound.reset();
    soundWanted = false;
    currentMode = Mode::Rest;
    current.clear();
    currentId.clear();
    currentTheirs = false;
    if (!path.isEmpty()) {
        emit changed(path);
        emit modeChanged(path);
    }
}

void AirCirclePlayer::closeOldRead()
{
    // The state of the read itself: the watcher's says finished only once its signal came.
    const QFuture<Batch> last = reading.future();
    if (!last.isFinished()) {
        // Under way for an older start: it ends at its next picture or packet of sound.
        if (readingGeneration != generation && readingCancel) {
            readingCancel->store(true, std::memory_order_relaxed);
        }
        return;
    }
    if (last.resultCount() == 0) {
        return;
    }
    const Batch batch = last.result();
    if (batch.generation != generation && batch.reader && batch.reader != reader) {
        batch.reader->close();
    }
}

void AirCirclePlayer::readOn()
{
    if (current.isEmpty() || currentMode == Mode::Rest || reading.isRunning() || readerEnded) {
        return;
    }
    if (reader && waiting.size() >= fewFrames) {
        return;
    }
    const int batchGeneration = generation;
    const std::shared_ptr<AirVideoFrame::Reader> open = reader;
    const QString path = current;
    const bool withSound = soundWanted;
    const QSize most = mostPixels();
    readingGeneration = batchGeneration;
    const auto cancel = std::make_shared<std::atomic<bool>>(false);
    readingCancel = cancel;
    reading.setFuture(QtConcurrent::run([batchGeneration, open, path, withSound, most, cancel]() {
        Batch batch;
        batch.generation = batchGeneration;
        // Cancelled before it began: of an older start, it opens nothing.
        if (cancel->load(std::memory_order_relaxed)) {
            return batch;
        }
        std::shared_ptr<AirVideoFrame::Reader> file = open;
        if (!file) {
            file = std::make_shared<AirVideoFrame::Reader>();
            if (!file->open(path, most)) {
                return batch;
            }
        }
        batch.reader = file;
        if (const int linger = readLingerMs().load(std::memory_order_relaxed)) {
            QThread::msleep(static_cast<unsigned long>(linger));
        }
        batch.lengthMs = file->lengthMs();
        batch.frameRate = file->frameRate();
        if (withSound) {
            batch.soundAsked = true;
            auto pcm = std::make_shared<AirVoiceDecoder::Pcm>();
            if (AirVoiceDecoder::decode(path, pcm.get(), cancel.get()) && pcm->sampleRate > 0) {
                batch.sound = pcm;
            }
        }
        for (int i = 0; i < batchFrames; ++i) {
            // Cancelled: of an older start, it is dropped as it ends.
            if (cancel->load(std::memory_order_relaxed)) {
                return batch;
            }
            Frame frame;
            if (!file->next(&frame.picture, &frame.ms, &batch.ended)) {
                if (!batch.ended) {
                    // A picture that cannot be read ends the file there.
                    batch.ended = true;
                }
                break;
            }
            batch.frames.append(frame);
        }
        batch.fine = true;
        return batch;
    }));
}

void AirCirclePlayer::onRead()
{
    const Batch batch = reading.result();
    if (batch.generation != generation || current.isEmpty() || currentMode == Mode::Rest) {
        // Of a start that is over: its file is closed, and what the circle needs now is read in
        // turn.
        closeOldRead();
        readOn();
        return;
    }
    if (!batch.fine) {
        // Not a video this build plays after all: it stays at rest, its first picture.
        qWarning() << "A video message could not be played";
        unplayable.insert(current);
        toRest();
        return;
    }
    reader = batch.reader;
    if (batch.lengthMs > 0) {
        fileLengthMs = batch.lengthMs;
    }
    frameRate = batch.frameRate;
    for (const Frame& frame : batch.frames) {
        waiting.push_back(frame);
        lastFrameMs = frame.ms;
    }
    readerEnded = batch.ended;
    if (batch.soundAsked) {
        sound = batch.sound;
        soundWanted = false;
    }
    if (!clock.isValid() && currentMode == Mode::Muted) {
        clock.start();
        ticker.start();
    } else if (!clock.isValid() && currentMode == Mode::Sound) {
        startSound(offsetMs);
    }
    readOn();
    tick();
}

qint64 AirCirclePlayer::clockMs() const
{
    if (!clock.isValid()) {
        return offsetMs;
    }
    if (currentMode == Mode::Muted) {
        return clock.elapsed() - loopStartMs;
    }
    qint64 position = offsetMs + clock.elapsed();
    if (sink && sound && sound->sampleRate > 0) {
        // Never past the sound handed so far.
        position = qMin(position, nextSample * 1000 / sound->sampleRate);
    }
    return position;
}

qint64 AirCirclePlayer::length() const
{
    const qint64 heard = sound ? sound->lengthMs() : -1;
    return qMax(fileLengthMs, heard);
}

void AirCirclePlayer::tick()
{
    if (current.isEmpty() || !clock.isValid()
        || (currentMode != Mode::Muted && currentMode != Mode::Sound)) {
        ticker.stop();
        return;
    }
    const QString path = current;
    const qint64 now = clockMs();
    bool moved = false;
    while (!waiting.empty() && waiting.front().ms <= now) {
        shown = waiting.front().picture;
        waiting.pop_front();
        moved = true;
    }
    const qint64 step = frameRate > 0 ? qRound(1000.0 / frameRate) : 33;
    const bool allShown = readerEnded && waiting.empty() && !reading.isRunning();
    if (currentMode == Mode::Muted) {
        const qint64 loop = qMax(fileLengthMs, lastFrameMs + step);
        if (allShown && now >= loop) {
            // Looping: the next round reads the file from its start.
            loopStartMs += loop;
            ++generation;
            reader.reset();
            closeOldRead();
            readerEnded = false;
            lastFrameMs = 0;
        }
    } else {
        feed();
        const qint64 end = length();
        const bool soundDone = !sink || !sound
                               || nextSample >= static_cast<qint64>(sound->samples.size());
        if ((end > 0 && now >= end) || (end <= 0 && allShown && soundDone && now >= lastFrameMs + step)) {
            const QByteArray id = currentId;
            const bool theirs = currentTheirs;
            toRest();
            // Heard to its end with sound: its unread dot goes, here only. An autoplay never ends.
            if (theirs && marks.mark) {
                marks.mark(id);
            }
            emit playedToEnd(path);
            return;
        }
    }
    readOn();
    if (moved) {
        emit pictureChanged(path);
    }
    if (currentMode == Mode::Sound) {
        emit changed(path);
    }
}

void AirCirclePlayer::startSound(qint64 fromMs)
{
    silence();
    offsetMs = fromMs;
    if (audio && sound && sound->sampleRate > 0) {
        sink = audio->makeSink();
    }
    if (sink) {
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 2): the output gone pauses the circle rather
        // than letting its clock run on in silence to an end that would start the next one.
        sink->connectTo_invalidated(this, [this] {
            sinkLost = true;
            QTimer::singleShot(0, this, &AirCirclePlayer::onSinkLost);
        });
    }
    firstSample = sound ? fromMs * sound->sampleRate / 1000 : 0;
    nextSample = firstSample;
    clock.start();
    feed();
    ticker.start();
}

void AirCirclePlayer::feed()
{
    if (!sink || !sound || !clock.isValid() || sound->sampleRate <= 0) {
        return;
    }
    // A little ahead of what is heard, in whole pieces of half a second, as the voice notes' player
    // hands them (AirVoicePlayer::feed). KHANDAQ (task 26, 08.12.2026): OpenAL keeps 16 buffers a
    // source and drops what comes while they are all queued and none has ended; a piece at each tick
    // of 15 ms filled them in a fifth of a second, so about 0.8 s of the first second of the sound
    // was dropped, and the rest ran ahead of the picture.
    const qint64 rate = sound->sampleRate;
    const qint64 total = static_cast<qint64>(sound->samples.size());
    const qint64 piece = rate / 2;
    const qint64 until = qMin(total, firstSample + (clock.elapsed() + leadMs) * rate / 1000);
    while (nextSample < until) {
        const qint64 count = qMin(total - nextSample, piece);
        if (nextSample + count > until) {
            // The next piece goes whole once it is due.
            break;
        }
        sink->playAudioBuffer(sound->samples.data() + nextSample, static_cast<int>(count), 1u,
                              static_cast<int>(rate));
        nextSample += count;
    }
}

void AirCirclePlayer::silence()
{
    sink.reset();
    sinkLost = false;
    ticker.stop();
    clock.invalidate();
}

void AirCirclePlayer::pauseHere()
{
    const QString path = current;
    offsetMs = clockMs();
    silence();
    currentMode = Mode::Paused;
    emit changed(path);
    emit modeChanged(path);
}

void AirCirclePlayer::onSinkLost()
{
    // Only the sink that went: one made since for another start is another's.
    if (!sinkLost) {
        return;
    }
    sinkLost = false;
    if (currentMode == Mode::Sound && sink) {
        pauseHere();
    }
}
