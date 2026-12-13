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

#include "airvideoplayer.h"

#include "aircircleplayer.h"
#include "airmediaparts.h"
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "src/model/air/airvideoframe.h"
#include "src/model/air/airvideoplayback.h"
#include "src/model/air/airvoicedecoder.h"

#include <QDebug>
#include <QtConcurrent/QtConcurrentRun>

namespace Play = Air::VideoPlayback;

namespace {
/** How often the picture and the bar follow the clock: about the rate of a screen. */
constexpr int tickMs = 15;
/**
 * How far ahead of what is heard the output gets the sound, in whole pieces of half a second: the
 * circles' measure (AirCirclePlayer::feed), under the 16 buffers OpenAL keeps a source.
 */
constexpr qint64 leadMs = 1000;
/** Pictures read at a time, and how few may wait before the next ones are read. */
constexpr int batchFrames = 4;
constexpr size_t fewFrames = 3;
/**
 * The sound is read in pieces this long; the next one once less than soundAheadMs is left of what
 * was read, and soundKeptMs of what was heard stays.
 */
constexpr qint64 soundPieceMs = 10000;
constexpr qint64 soundAheadMs = 4000;
constexpr qint64 soundKeptMs = 2000;
} // namespace

AirVideoPlayer& AirVideoPlayer::instance()
{
    static AirVideoPlayer player;
    return player;
}

AirVideoPlayer::AirVideoPlayer()
    : volumePercent(Play::fullVolume)
{
    ticker.setInterval(tickMs);
    connect(&ticker, &QTimer::timeout, this, &AirVideoPlayer::tick);
    connect(&reading, &QFutureWatcher<Batch>::finished, this, &AirVideoPlayer::onRead);
    connect(&soundReading, &QFutureWatcher<Piece>::finished, this, &AirVideoPlayer::onSoundRead);
    // One sound at a time: a voice note or a circle that starts with sound pauses the video.
    connect(&AirVoicePlayer::instance(), &AirVoicePlayer::changed, this, [this](const QString& note) {
        if (wanted && AirVoicePlayer::instance().isPlaying(note)) {
            pause();
        }
    });
    connect(&AirCirclePlayer::instance(), &AirCirclePlayer::modeChanged, this,
            [this](const QString& circle) {
                if (wanted
                    && AirCirclePlayer::instance().mode(circle) == AirCirclePlayer::Mode::Sound) {
                    pause();
                }
            });
}

AirVideoPlayer::~AirVideoPlayer()
{
    reading.waitForFinished();
    soundReading.waitForFinished();
}

void AirVideoPlayer::setAudio(IAudioControl* audio_)
{
    if (audio == audio_) {
        return;
    }
    // The sink belongs to the output it came from: it goes before the output does.
    const bool running = clock.isValid();
    if (running) {
        offsetMs = positionMs();
    }
    silence();
    audio = audio_;
    if (running) {
        startPlayback();
    }
}

void AirVideoPlayer::open(const QString& path, const QSize& most_, bool playing)
{
    close();
    if (path.isEmpty()) {
        return;
    }
    current = path;
    most = most_.isValid() && !most_.isEmpty() ? most_ : QSize(1920, 1080);
    wanted = playing;
    landing = true;
    readOn();
    emit changed();
}

void AirVideoPlayer::close()
{
    silence();
    ++generation;
    ++seekGeneration;
    const bool hadOne = !current.isEmpty();
    current.clear();
    reader.reset();
    sound.reset();
    closeOldReads();
    ready = false;
    broken = false;
    readerEnded = false;
    pendingMs = -1;
    landing = false;
    waiting.clear();
    shown = QImage();
    fileLengthMs = -1;
    frameRate = 0;
    videoShape = QSize();
    wanted = false;
    held = false;
    heldWasPlaying = false;
    offsetMs = 0;
    soundRate = 0;
    soundChannels = 1;
    soundBuffer.clear();
    soundStart = 0;
    soundEnds = false;
    soundFirst = 0;
    soundNext = 0;
    if (hadOne) {
        emit changed();
    }
}

QString AirVideoPlayer::path() const
{
    return current;
}

bool AirVideoPlayer::isReady() const
{
    return ready && !broken;
}

bool AirVideoPlayer::hasFailed() const
{
    return broken;
}

bool AirVideoPlayer::isPlaying() const
{
    return held ? heldWasPlaying : wanted;
}

void AirVideoPlayer::play()
{
    if (current.isEmpty() || broken || held || wanted) {
        return;
    }
    wanted = true;
    if (ready && !landing) {
        // KHANDAQ (MED-04): from where it stands, or from the beginning once played out.
        const qint64 from = Play::startAt(offsetMs, length());
        if (from != offsetMs) {
            offsetMs = from;
            askPlace(from, true);
        } else {
            startPlayback();
        }
    }
    emit changed();
}

void AirVideoPlayer::pause()
{
    if (!wanted || held) {
        return;
    }
    offsetMs = positionMs();
    wanted = false;
    silence();
    emit changed();
}

void AirVideoPlayer::toggle()
{
    if (isPlaying()) {
        pause();
    } else {
        play();
    }
}

void AirVideoPlayer::seek(qint64 ms)
{
    if (current.isEmpty() || broken || held) {
        return;
    }
    silence();
    offsetMs = clamped(ms);
    askPlace(offsetMs, true);
    emit changed();
}

void AirVideoPlayer::hold()
{
    if (current.isEmpty() || broken || held) {
        return;
    }
    heldWasPlaying = wanted;
    if (clock.isValid()) {
        offsetMs = positionMs();
    }
    silence();
    held = true;
    emit changed();
}

void AirVideoPlayer::scrub(qint64 ms)
{
    if (current.isEmpty() || broken) {
        return;
    }
    if (!held) {
        hold();
    }
    offsetMs = clamped(ms);
    askPlace(offsetMs, false);
    emit changed();
}

void AirVideoPlayer::release(qint64 ms)
{
    if (!held) {
        seek(ms);
        return;
    }
    held = false;
    // The bar held, nothing played: it plays on from there only if it played as it was taken.
    wanted = Play::resumes(heldWasPlaying, false);
    heldWasPlaying = false;
    offsetMs = clamped(ms);
    askPlace(offsetMs, true);
    emit changed();
}

bool AirVideoPlayer::isHeld() const
{
    return held;
}

qint64 AirVideoPlayer::positionMs() const
{
    if (!clock.isValid()) {
        return offsetMs;
    }
    qint64 position = offsetMs + clock.elapsed();
    if (sink && soundRate > 0 && !(soundEnds && soundNext >= soundBufferEnd())) {
        // Never past the sound handed so far, while there is more of it.
        position = qMin(position, offsetMs + (soundNext - soundFirst) * 1000 / soundRate);
    }
    const qint64 end = length();
    if (end > 0) {
        position = qMin(position, end);
    }
    return qMax(offsetMs, position);
}

qint64 AirVideoPlayer::lengthMs() const
{
    return ready ? length() : -1;
}

QImage AirVideoPlayer::picture() const
{
    return shown;
}

QSize AirVideoPlayer::shape() const
{
    return videoShape;
}

bool AirVideoPlayer::hasSound() const
{
    return sound != nullptr && soundRate > 0;
}

int AirVideoPlayer::volume() const
{
    return volumePercent;
}

void AirVideoPlayer::setVolume(int percent)
{
    const int value = Play::volumeStepped(percent, 0);
    if (value == volumePercent) {
        return;
    }
    volumePercent = value;
    restartSound();
    emit changed();
}

bool AirVideoPlayer::isMuted() const
{
    return muted;
}

void AirVideoPlayer::setMuted(bool value)
{
    if (value == muted) {
        return;
    }
    muted = value;
    restartSound();
    emit changed();
}

void AirVideoPlayer::askPlace(qint64 ms, bool exact)
{
    pendingMs = ms;
    pendingExact = exact;
    ++seekGeneration;
    waiting.clear();
    landing = true;
    readerEnded = false;
    readOn();
}

void AirVideoPlayer::readOn()
{
    if (current.isEmpty() || broken || reading.isRunning()) {
        return;
    }
    const bool place = pendingMs >= 0 && reader;
    if (reader && !place && (readerEnded || landing || held || waiting.size() >= fewFrames)) {
        return;
    }
    const int batchGeneration = generation;
    const int batchSeek = seekGeneration;
    const std::shared_ptr<AirVideoFrame::Reader> open = reader;
    const QString path = current;
    const QSize size = most;
    const qint64 placeMs = place ? pendingMs : -1;
    const bool exact = pendingExact;
    if (place) {
        pendingMs = -1;
    }
    reading.setFuture(
        QtConcurrent::run([batchGeneration, batchSeek, open, path, size, placeMs, exact]() {
            Batch batch;
            batch.generation = batchGeneration;
            batch.seekGeneration = batchSeek;
            std::shared_ptr<AirVideoFrame::Reader> file = open;
            if (!file) {
                file = std::make_shared<AirVideoFrame::Reader>();
                // As many threads as the computer has: a phone records large pictures.
                if (!file->open(path, size, 0)) {
                    return batch;
                }
                batch.opened = true;
                auto stream = std::make_shared<AirVoiceDecoder::Stream>();
                if (stream->open(path, AirVoiceDecoder::Source::VideoSound)) {
                    batch.sound = stream;
                }
            }
            batch.reader = file;
            batch.lengthMs = file->lengthMs();
            batch.frameRate = file->frameRate();
            batch.shape = file->shape();
            if (placeMs >= 0) {
                if (!file->seek(placeMs, exact)) {
                    return batch;
                }
                batch.landedAt = placeMs;
            }
            // A place found fast, for a dragged bar, shows its one picture.
            const int count = placeMs >= 0 && !exact ? 1 : batchFrames;
            for (int i = 0; i < count; ++i) {
                Frame frame;
                if (!file->next(&frame.picture, &frame.ms, &batch.ended)) {
                    // A picture that cannot be read ends the file there.
                    batch.ended = true;
                    break;
                }
                batch.frames.append(frame);
            }
            batch.fine = true;
            return batch;
        }));
}

void AirVideoPlayer::closeOldReads()
{
    // The state of the reads themselves: a watcher's says finished only once its signal came.
    const QFuture<Batch> last = reading.future();
    if (!last.isFinished() || last.resultCount() == 0) {
        return;
    }
    const Batch batch = last.result();
    if (batch.generation == generation) {
        return;
    }
    if (batch.reader && batch.reader != reader) {
        batch.reader->close();
    }
    // A read of the sound under way uses it on its own thread: it is closed when that read ends.
    if (batch.sound && batch.sound != sound && soundReading.future().isFinished()) {
        batch.sound->close();
    }
}

void AirVideoPlayer::onRead()
{
    Batch batch = reading.result();
    if (batch.generation != generation || current.isEmpty()) {
        // Of a video that is closed: its file is let go, and what the one open now needs is read
        // in turn.
        closeOldReads();
        readOn();
        return;
    }
    if (batch.opened) {
        reader = batch.reader;
        sound = batch.sound;
        soundRate = sound ? sound->sampleRate() : 0;
        soundChannels = sound ? sound->channels() : 1;
        fileLengthMs = batch.lengthMs;
        frameRate = batch.frameRate;
        videoShape = batch.shape;
        if (sound && sound->lengthMs() > fileLengthMs) {
            fileLengthMs = sound->lengthMs();
        }
        ready = true;
    }
    if (!batch.fine && !reader) {
        // Not a video this build plays: the viewer leaves it to the system's player.
        fail();
        return;
    }
    if (batch.seekGeneration != seekGeneration) {
        // A place was asked for since: these pictures are of the place before it.
        readOn();
        return;
    }
    if (!batch.fine) {
        // The file cannot be read on from here: its pictures end where they are.
        readerEnded = true;
        landing = false;
    } else {
        if (landing && !batch.frames.isEmpty()) {
            // The first picture of the new place shows at once.
            shown = batch.frames.first().picture;
            batch.frames.removeFirst();
            landing = false;
            emit pictureChanged();
        } else if (landing && batch.ended) {
            landing = false;
        }
        for (const Frame& frame : batch.frames) {
            waiting.push_back(frame);
        }
        readerEnded = batch.ended;
    }
    startPlayback();
    readOn();
    readSoundOn();
    emit changed();
}

bool AirVideoPlayer::soundWanted() const
{
    return sound && soundRate > 0 && audio && !muted && volumePercent > 0;
}

void AirVideoPlayer::startPlayback()
{
    if (!wanted || !ready || broken || landing || held || clock.isValid()) {
        return;
    }
    const bool withSound = soundWanted();
    soundFirst = soundFrameOf(offsetMs);
    soundNext = soundFirst;
    if (withSound && !soundHolds(soundFirst)) {
        // The clock waits for the sound of the place (onSoundRead).
        readSoundOn();
        return;
    }
    if (withSound) {
        sink = audio->makeSink();
        if (sink) {
            // One sound at a time: a voice note or a circle with sound stops.
            AirVoicePlayer::instance().stop();
            AirCirclePlayer::instance().stopAll();
        }
    }
    clock.start();
    ticker.start();
    feed();
    readOn();
    readSoundOn();
}

void AirVideoPlayer::tick()
{
    if (!clock.isValid()) {
        ticker.stop();
        return;
    }
    const qint64 now = positionMs();
    bool moved = false;
    while (!waiting.empty() && waiting.front().ms <= now) {
        shown = waiting.front().picture;
        waiting.pop_front();
        moved = true;
    }
    feed();
    const qint64 end = length();
    const bool picturesDone = readerEnded && waiting.empty() && !reading.isRunning();
    const bool soundDone = !sink || (soundEnds && soundNext >= soundBufferEnd());
    if ((end > 0 && now >= end) || (end <= 0 && picturesDone && soundDone)) {
        if (moved) {
            emit pictureChanged();
        }
        finish();
        return;
    }
    if (sink && !soundEnds && !soundHolds(soundNext)
        && now >= offsetMs + (soundNext - soundFirst) * 1000 / qMax(1, soundRate)) {
        // What was read of the sound has been heard and the next piece is not here: the video
        // waits where it is, and goes on once it comes (onSoundRead).
        offsetMs = now;
        silence();
    }
    readOn();
    readSoundOn();
    if (moved) {
        emit pictureChanged();
    }
    emit changed();
}

void AirVideoPlayer::feed()
{
    if (!sink || !clock.isValid() || soundRate <= 0) {
        return;
    }
    const qint64 rate = soundRate;
    const qint64 until = soundFirst + (clock.elapsed() + leadMs) * rate / 1000;
    const qint64 piece = rate / 2;
    const double gain = Play::gainOf(volumePercent, muted);
    std::vector<int16_t> out;
    while (soundNext < until && soundHolds(soundNext)) {
        const qint64 count = qMin(soundBufferEnd() - soundNext, piece);
        // Whole pieces once they are due, as the circles hand them; the last one as it is.
        if (count <= 0 || soundNext + count > until) {
            break;
        }
        const auto from = soundBuffer.begin()
                          + static_cast<std::ptrdiff_t>((soundNext - soundStart) * soundChannels);
        out.assign(from, from + static_cast<std::ptrdiff_t>(count * soundChannels));
        Play::applyGain(out.data(), out.size(), gain);
        sink->playAudioBuffer(out.data(), static_cast<int>(count),
                              static_cast<unsigned>(soundChannels), soundRate);
        soundNext += count;
    }
}

void AirVideoPlayer::readSoundOn()
{
    if (!soundWanted() || !wanted || held || soundReading.isRunning()) {
        return;
    }
    const qint64 target = sink ? soundNext : soundFrameOf(offsetMs);
    if (!soundHolds(target)) {
        readSoundFrom(target);
    } else if (!soundEnds && soundBufferEnd() - target < soundFrameOf(soundAheadMs)) {
        readSoundFrom(soundBufferEnd());
    }
}

void AirVideoPlayer::readSoundFrom(qint64 frame)
{
    const std::shared_ptr<AirVoiceDecoder::Stream> stream = sound;
    const int pieceGeneration = generation;
    const qint64 frames = soundFrameOf(soundPieceMs);
    soundReading.setFuture(QtConcurrent::run([stream, pieceGeneration, frame, frames]() {
        Piece piece;
        piece.generation = pieceGeneration;
        if (!stream || !stream->seek(frame)) {
            return piece;
        }
        piece.from = stream->position();
        piece.fine = stream->read(frames, &piece.samples, &piece.ended);
        return piece;
    }));
}

void AirVideoPlayer::onSoundRead()
{
    Piece piece = soundReading.result();
    if (piece.generation != generation || !sound) {
        // Of a video that is closed: its file is let go, and the sound the one open now needs is
        // read in turn (its own read waited for this one to end).
        closeOldReads();
        readSoundOn();
        return;
    }
    if (!piece.fine) {
        // The sound cannot be read on: it ends where it is read up to, and the pictures go on.
        soundEnds = true;
    } else {
        const qint64 frames = static_cast<qint64>(piece.samples.size()) / soundChannels;
        const qint64 target = sink ? soundNext : soundFrameOf(offsetMs);
        if (piece.from == soundBufferEnd() && !soundBuffer.empty()) {
            soundBuffer.insert(soundBuffer.end(), piece.samples.begin(), piece.samples.end());
        } else if (soundBuffer.empty() || !soundHolds(target)) {
            soundBuffer = std::move(piece.samples);
            soundStart = piece.from;
            soundEnds = false;
        }
        if (piece.ended && piece.from + frames == soundBufferEnd()) {
            soundEnds = true;
        }
        // What has been heard goes, a little kept for the arrows.
        const qint64 keep = soundFrameOf(soundKeptMs);
        if (target - soundStart > keep && soundHolds(target) && target < soundBufferEnd()) {
            const qint64 drop = target - keep - soundStart;
            soundBuffer.erase(soundBuffer.begin(),
                              soundBuffer.begin() + static_cast<std::ptrdiff_t>(drop * soundChannels));
            soundStart += drop;
        }
    }
    if (clock.isValid()) {
        feed();
    } else {
        startPlayback();
    }
    readSoundOn();
}

void AirVideoPlayer::silence()
{
    sink.reset();
    ticker.stop();
    clock.invalidate();
}

void AirVideoPlayer::restartSound()
{
    if (clock.isValid()) {
        offsetMs = positionMs();
        silence();
    }
    // A video that waited for its sound may need none now (muted), or need it now.
    startPlayback();
}

void AirVideoPlayer::fail()
{
    const QString path = current;
    qWarning() << "A video could not be played here";
    silence();
    broken = true;
    wanted = false;
    landing = false;
    emit failed(path);
    emit changed();
}

void AirVideoPlayer::finish()
{
    // At the end it stands there, paused; Play goes from the beginning (Air::VideoPlayback).
    offsetMs = length() > 0 ? length() : positionMs();
    wanted = false;
    silence();
    emit changed();
    emit ended();
}

qint64 AirVideoPlayer::length() const
{
    return fileLengthMs;
}

qint64 AirVideoPlayer::clamped(qint64 ms) const
{
    const qint64 end = length();
    return qMax<qint64>(0, end > 0 ? qMin(ms, end) : ms);
}

bool AirVideoPlayer::soundHolds(qint64 frame) const
{
    const qint64 end = soundBufferEnd();
    // Past the end of the sound there is nothing more to read: the pictures go on alone.
    return (frame >= soundStart && frame < end) || (soundEnds && frame >= end);
}

qint64 AirVideoPlayer::soundBufferEnd() const
{
    return soundStart + static_cast<qint64>(soundBuffer.size()) / qMax(1, soundChannels);
}

qint64 AirVideoPlayer::soundFrameOf(qint64 ms) const
{
    return soundRate > 0 ? ms * soundRate / 1000 : 0;
}
