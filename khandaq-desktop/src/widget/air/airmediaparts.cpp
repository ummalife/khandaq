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

#include "airmediaparts.h"

#include "airoverlay.h"
#include "airstrings.h"
#include "airstyle.h"
#include "airwidgets.h"

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvoiceseek.h"
#include "src/model/names/namerules.h"
#include "src/video/videosource.h"
#include "src/widget/translator.h"

#include <QAccessible>
#include <QAccessibleWidget>
#include <QDebug>
#include <QDesktopServices>
#include <QElapsedTimer>
#include <QFontMetrics>
#include <QFileInfo>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QThread>
#include <QUrl>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>

#include <cmath>
#include <limits>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** How often the time played moves on while a note plays. */
constexpr int tickMs = 200;

/** How far ahead of what is heard the output gets the sound. */
constexpr qint64 leadMs = 2000;

/**
 * KHANDAQ (voice knob, 29.11.2026): how often the knob follows the sound while a note plays, about
 * the rate of a screen: the time played moves on only every tickMs.
 */
constexpr int frameMs = 16;

/** The bars of the wave: the same heights as on the phones, 0.25 to 0.95 of the wave's height. */
constexpr int waveBars = 44;

/**
 * KHANDAQ (voice knob, 29.11.2026): the bars and the track of the knob keep half of the knob held
 * off each edge of the wave, so the knob is never cut.
 */
constexpr qreal knobInset = Air::VoiceSeek::heldKnobPx / 2.0;

double barHeight(int index)
{
    const double a = std::sin(index * 1.3);
    const double b = std::sin(index * 0.7 + 1.1);
    return 0.25 + 0.7 * std::fabs(a * 0.6 + b * 0.4);
}

/**
 * KHANDAQ (media seek, 30.11.2026): an audio file is read in pieces this long; the next one is read
 * once less than readAheadMs is left of what was read, and keptBehindMs of what was heard stays
 * for the arrows.
 */
constexpr qint64 pieceOfFileMs = 20000;
constexpr qint64 readAheadMs = 8000;
constexpr qint64 keptBehindMs = 6000;

/** KHANDAQ (media seek, 30.11.2026): what a note whose length is not known yet says instead. */
const char unknownLength[] = "--:--";

/** "0:42 / 3:15": where a note is of its length, in the digits of the app's language. */
QString positionOfLength(qint64 positionMs, qint64 lengthMs)
{
    return QStringLiteral("%1 / %2").arg(AirStrings::durationText(positionMs / 1000),
                                         AirStrings::durationText(lengthMs / 1000));
}

/** KHANDAQ (media speed, 30.11.2026): "1.25x", as the speed button says it. */
QString speedText(int percent)
{
    return Air::PlaybackSpeed::label(percent);
}

/** Whether the file at path is a voice note, read whole, rather than an audio file. */
bool isVoiceFile(const QString& path)
{
    return Air::isVoiceNote(QFileInfo(path).fileName());
}

/** Whole seconds of ms, as a slider of a screen reader counts the note. */
int secondsOf(qint64 ms)
{
    return static_cast<int>(qMax<qint64>(0, ms) / 1000);
}

/**
 * KHANDAQ (voice knob, 29.11.2026): the wave as a screen reader hears it, a slider. Its value says
 * where the knob stands of how long the note is ("0:12 of 0:40"); as a number it counts seconds,
 * by steps of the arrows, and a screen reader can move it.
 */
class WaveAccessible : public QAccessibleWidget, public QAccessibleValueInterface
{
public:
    explicit WaveAccessible(AirVoiceWave* subject)
        : QAccessibleWidget(subject, QAccessible::Slider)
    {
    }

    void* interface_cast(QAccessible::InterfaceType type) override
    {
        if (type == QAccessible::ValueInterface) {
            return static_cast<QAccessibleValueInterface*>(this);
        }
        return QAccessibleWidget::interface_cast(type);
    }

    QString text(QAccessible::Text kind) const override
    {
        if (kind == QAccessible::Value) {
            return wave()->valueText();
        }
        return QAccessibleWidget::text(kind);
    }

    QVariant currentValue() const override
    {
        return secondsOf(Air::VoiceSeek::positionAt(wave()->played(), wave()->length()));
    }

    void setCurrentValue(const QVariant& value) override
    {
        wave()->moveTo(static_cast<qint64>(std::llround(value.toDouble() * 1000.0)));
    }

    QVariant maximumValue() const override
    {
        return secondsOf(wave()->length());
    }

    QVariant minimumValue() const override
    {
        return 0;
    }

    QVariant minimumStepSize() const override
    {
        return secondsOf(Air::VoiceSeek::stepMs);
    }

private:
    AirVoiceWave* wave() const
    {
        return static_cast<AirVoiceWave*>(widget());
    }
};

QAccessibleInterface* waveAccessible(const QString& key, QObject* object)
{
    if (key != QLatin1String("AirVoiceWave")) {
        return nullptr;
    }
    AirVoiceWave* const wave = qobject_cast<AirVoiceWave*>(object);
    return wave ? new WaveAccessible(wave) : nullptr;
}
} // namespace

// ---- AirProgressBar ----

AirProgressBar::AirProgressBar(QWidget* parent)
    : QWidget(parent)
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    setFixedHeight(Size::bar);
    setAttribute(Qt::WA_TransparentForMouseEvents);
    AirPaint::followTheme(this);
}

void AirProgressBar::setProgress(double value)
{
    const double clamped = std::isfinite(value) ? qBound(0.0, value, 1.0) : 0.0;
    if (qFuzzyCompare(clamped + 1.0, share + 1.0)) {
        return;
    }
    share = clamped;
    update();
}

double AirProgressBar::progress() const
{
    return share;
}

void AirProgressBar::setInks(Color track, Color done)
{
    trackColor = track;
    doneColor = done;
    update();
}

QSize AirProgressBar::sizeHint() const
{
    return QSize(Size::controlSmall * 4, Size::bar);
}

void AirProgressBar::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    const QRectF track(rect());
    const qreal radius = track.height() / 2;
    painter.setBrush(air().color(trackColor));
    painter.drawRoundedRect(track, radius, radius);
    if (share <= 0) {
        return;
    }
    // The part done grows from the start of the line: the left in English, the right in Arabic.
    const qreal done = qMax(track.height(), track.width() * share);
    const QRectF fill = layoutDirection() == Qt::RightToLeft
                            ? QRectF(track.right() - done, track.top(), done, track.height())
                            : QRectF(track.left(), track.top(), done, track.height());
    painter.setBrush(air().color(doneColor));
    painter.drawRoundedRect(fill, radius, radius);
}

// ---- AirVoiceWave ----

AirVoiceWave::AirVoiceWave(QWidget* parent)
    : QWidget(parent)
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    setFixedHeight(Size::controlSmall);
    setCursor(Qt::PointingHandCursor);
    // KHANDAQ (voice knob, 29.11.2026): Tab brings the focus here, and the arrows move the knob; a
    // click leaves the focus where it was, as the play button does.
    setFocusPolicy(Qt::TabFocus);
    static const bool spoken = []() -> bool {
        QAccessible::installFactory(&waveAccessible);
        return true;
    }();
    Q_UNUSED(spoken)
    AirPaint::followTheme(this);
}

void AirVoiceWave::setPlayed(double value)
{
    if (held) {
        return;
    }
    showShare(value);
}

double AirVoiceWave::played() const
{
    return share;
}

void AirVoiceWave::setLength(qint64 value)
{
    lengthMs = value > 0 ? value : -1;
}

qint64 AirVoiceWave::length() const
{
    return lengthMs;
}

bool AirVoiceWave::isHeld() const
{
    return held;
}

void AirVoiceWave::setInks(Color ink, Color meta)
{
    playedColor = ink;
    restColor = meta;
    playedDisabled = meta;
    restDisabled = meta;
    update();
}

int AirVoiceWave::knobDiameter() const
{
    return held ? Air::VoiceSeek::heldKnobPx : Air::VoiceSeek::knobPx;
}

QString AirVoiceWave::valueText() const
{
    if (lengthMs <= 0) {
        return QString();
    }
    const qint64 at = Air::VoiceSeek::positionAt(share, lengthMs);
    return AirStrings::text(Text::VoicePositionOfLength)
        .arg(AirStrings::durationText(at / 1000), AirStrings::durationText(lengthMs / 1000));
}

bool AirVoiceWave::moveTo(qint64 positionMs)
{
    if (!isEnabled() || held || lengthMs <= 0) {
        return false;
    }
    showShare(Air::VoiceSeek::shareOf(positionMs, lengthMs));
    emit seekRequested(share);
    tellValue();
    return true;
}

bool AirVoiceWave::takeArrow(int key, Qt::KeyboardModifiers modifiers)
{
    // The arrows of the keypad carry its modifier, and those of a Mac always do.
    if (modifiers & ~Qt::KeypadModifier) {
        return false;
    }
    const int steps = Air::VoiceSeek::arrowSteps(key, layoutDirection() == Qt::RightToLeft);
    return steps != 0
           && moveTo(Air::VoiceSeek::stepped(Air::VoiceSeek::positionAt(share, lengthMs), steps,
                                             lengthMs));
}

void AirVoiceWave::showShare(double value)
{
    const double clamped = std::isfinite(value) ? qBound(0.0, value, 1.0) : 0.0;
    if (qFuzzyCompare(clamped + 1.0, share + 1.0)) {
        return;
    }
    share = clamped;
    // While a note plays the knob moves a little at every frame: the wave repaints once it has gone
    // half a pixel, the least a screen shows.
    const qreal track = width() - 2 * knobInset;
    if (std::fabs(share - paintedShare) * track >= 0.5) {
        update();
    }
}

void AirVoiceWave::tellValue()
{
    if (!QAccessible::isActive()) {
        return;
    }
    QAccessibleValueChangeEvent event(this, secondsOf(Air::VoiceSeek::positionAt(share, lengthMs)));
    QAccessible::updateAccessibility(&event);
}

QSize AirVoiceWave::sizeHint() const
{
    const int width =
        static_cast<int>(std::ceil(waveBars * (Stroke::strong + Space::s2) + 2 * knobInset));
    return QSize(width, Size::controlSmall);
}

void AirVoiceWave::paintEvent(QPaintEvent*)
{
    paintedShare = share;
    if (width() <= 0 || height() <= 0) {
        return;
    }
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    const qreal track = qMax<qreal>(0, width() - 2 * knobInset);
    const qreal spacing = Space::s2;
    const qreal barWidth =
        qMax<qreal>(Stroke::strong, (track - spacing * (waveBars - 1)) / waveBars);
    const qreal step = barWidth + spacing;
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    const QColor playedInk = air().color(isEnabled() ? playedColor : playedDisabled);
    const QColor restInk = air().color(isEnabled() ? restColor : restDisabled);
    // A bar is played once the knob has passed its middle, so the ink ends at the knob.
    const qreal reached = share * track;
    for (int index = 0; index < waveBars; ++index) {
        const qreal barHeightPx = qMax<qreal>(Space::s2, barHeight(index) * height());
        const qreal fromStart = index * step;
        const qreal left =
            rightToLeft ? width() - knobInset - fromStart - barWidth : knobInset + fromStart;
        const QRectF bar(left, (height() - barHeightPx) / 2, barWidth, barHeightPx);
        painter.setBrush(fromStart + barWidth / 2 <= reached ? playedInk : restInk);
        painter.drawRoundedRect(bar, barWidth / 2, barWidth / 2);
    }
    // The knob, over the bars, in the colour of the part played.
    const qreal diameter = knobDiameter();
    const QPointF centre(Air::VoiceSeek::knobX(share, width(), knobInset, rightToLeft),
                         height() / 2.0);
    const QRectF knob(centre.x() - diameter / 2, centre.y() - diameter / 2, diameter, diameter);
    painter.setBrush(playedInk);
    painter.drawEllipse(knob);
    if (AirPaint::keyboardFocus(this)) {
        const qreal ring = Stroke::focus + 1;
        AirPaint::focusRing(painter, knob.adjusted(-ring, -ring, ring, ring), knob.width());
    }
}

double AirVoiceWave::shareAt(const QPoint& point) const
{
    // The note runs from the start edge: the right one in Arabic.
    return Air::VoiceSeek::shareAt(point.x(), width(), knobInset,
                                   layoutDirection() == Qt::RightToLeft);
}

void AirVoiceWave::mousePressEvent(QMouseEvent* event)
{
    if (event->button() != Qt::LeftButton || !isEnabled()) {
        QWidget::mousePressEvent(event);
        return;
    }
    held = true;
    showShare(shareAt(event->pos()));
    // The knob grows while it is held.
    update();
    emit scrubbed(share);
}

void AirVoiceWave::mouseMoveEvent(QMouseEvent* event)
{
    if (!held) {
        QWidget::mouseMoveEvent(event);
        return;
    }
    showShare(shareAt(event->pos()));
    emit scrubbed(share);
}

void AirVoiceWave::mouseReleaseEvent(QMouseEvent* event)
{
    if (!held || event->button() != Qt::LeftButton) {
        QWidget::mouseReleaseEvent(event);
        return;
    }
    held = false;
    // The sound moves once, where the drag ends, rather than at every step of it.
    showShare(shareAt(event->pos()));
    update();
    emit seekRequested(share);
    tellValue();
}

void AirVoiceWave::keyPressEvent(QKeyEvent* event)
{
    if (!takeArrow(event->key(), event->modifiers())) {
        QWidget::keyPressEvent(event);
    }
}

void AirVoiceWave::changeEvent(QEvent* event)
{
    QWidget::changeEvent(event);
    if (event->type() != QEvent::EnabledChange) {
        return;
    }
    // A note that is not here does not move: no pointer of what moves, and no drag goes on.
    if (isEnabled()) {
        setCursor(Qt::PointingHandCursor);
    } else {
        unsetCursor();
        held = false;
    }
    update();
}

// ---- AirVoicePlayer ----

AirVoicePlayer& AirVoicePlayer::instance()
{
    static AirVoicePlayer player;
    return player;
}

AirVoicePlayer::AirVoicePlayer()
{
    ticker.setInterval(tickMs);
    connect(&ticker, &QTimer::timeout, this, &AirVoicePlayer::tick);
    connect(&reading, &QFutureWatcher<Piece>::finished, this, &AirVoicePlayer::onRead);
}

AirVoicePlayer::~AirVoicePlayer()
{
    reading.waitForFinished();
}

void AirVoicePlayer::setAudio(IAudioControl* audio_)
{
    if (audio == audio_) {
        return;
    }
    // The sink belongs to the output it came from: it goes before the output does.
    stop();
    sink.reset();
    audio = audio_;
}

void AirVoicePlayer::toggle(const QString& path)
{
    if (path == current && wanted) {
        // Pause where it stands.
        pauseHere();
        return;
    }
    select(path);
    wanted = true;
    if (opened()) {
        playFrom(offsetMs);
    } else {
        readOn();
    }
    emit changed(path);
}

void AirVoicePlayer::seek(const QString& path, double share)
{
    select(path);
    const double clamped = std::isfinite(share) ? qBound(0.0, share, 1.0) : 0.0;
    wanted = true;
    if (noteLengthMs > 0) {
        // KHANDAQ (task 29): a seek by hand, kept for how much it leaves to play; one to the end
        // starts the note again (playFrom), from its start.
        handSeekMs = static_cast<qint64>(std::llround(clamped * static_cast<double>(noteLengthMs)));
        playFrom(handSeekMs);
    } else {
        // The share becomes a time once the note is read and its length known.
        pendingShare = clamped;
        handSeekWaits = true;
        readOn();
    }
    emit changed(path);
}

void AirVoicePlayer::place(const QString& path, qint64 ms)
{
    select(path);
    // A note on its way from the disk stays paused once read (onRead).
    wanted = false;
    pendingShare = -1;
    handSeekWaits = false;
    silence();
    offsetMs = qMax<qint64>(0, noteLengthMs > 0 ? qMin(ms, noteLengthMs) : ms);
    // KHANDAQ (task 29): a seek by hand too.
    handSeekMs = offsetMs;
    emit changed(path);
}

void AirVoicePlayer::stop()
{
    if (!current.isEmpty()) {
        wanted = false;
        offsetMs = 0;
        pendingShare = -1;
        handSeekMs = -1;
        handSeekWaits = false;
        silence();
        letGoOfFile();
        emit changed(current);
    }
    // KHANDAQ (task 29): told even when nothing plays: a chain may wait for its next one.
    emit stopped();
}

void AirVoicePlayer::release(const QString& path)
{
    if (!path.isEmpty() && path == current) {
        stop();
    }
    // A read of a note let go was cancelled (letGoOfFile) and ends at its next packet: that end is
    // waited for, briefly.
    if (readingPath.isEmpty() || readingPath != current) {
        const QFuture<Piece> under = reading.future();
        QElapsedTimer waited;
        waited.start();
        while (!under.isFinished() && waited.elapsed() < releaseWaitMs) {
            QThread::msleep(1);
        }
    }
    closeOldRead();
}

bool AirVoicePlayer::isPlaying(const QString& path) const
{
    return wanted && path == current;
}

bool AirVoicePlayer::isWaiting(const QString& path) const
{
    return wanted && path == current && !sink;
}

qint64 AirVoicePlayer::positionMs(const QString& path) const
{
    return path == current ? currentPositionMs() : 0;
}

qint64 AirVoicePlayer::lengthMs(const QString& path) const
{
    return path == current && opened() ? noteLengthMs : -1;
}

void AirVoicePlayer::setSpeed(int percent)
{
    const int value = Air::PlaybackSpeed::valid(percent);
    if (value == speedPercent) {
        return;
    }
    // The sound that plays goes on from where it is, at the new speed, with no jump.
    const bool sounding = wanted && sink && clock.isValid();
    const qint64 at = currentPositionMs();
    speedPercent = value;
    if (sounding) {
        playFrom(at);
    }
    emit speedChanged(speedPercent);
    if (!current.isEmpty()) {
        emit changed(current);
    }
}

int AirVoicePlayer::speed() const
{
    return speedPercent;
}

void AirVoicePlayer::cycleSpeed()
{
    setSpeed(Air::PlaybackSpeed::next(speedPercent));
}

void AirVoicePlayer::select(const QString& path)
{
    if (path == current) {
        return;
    }
    // Another note: the one before goes back to its start.
    const QString before = current;
    silence();
    wanted = false;
    offsetMs = 0;
    pendingShare = -1;
    handSeekMs = -1;
    handSeekWaits = false;
    letGoOfFile();
    current = path;
    if (!before.isEmpty()) {
        emit changed(before);
    }
}

void AirVoicePlayer::letGoOfFile()
{
    readFailed = false;
    stream.reset();
    sampleRate = 0;
    channels = 1;
    noteLengthMs = -1;
    buffer.clear();
    bufferStart = 0;
    bufferEnds = false;
    // A read under way is of the file let go: it is cancelled at its next packet, dropped, and its
    // stream closed as it ends.
    if (readingStream && !reading.future().isFinished()) {
        readingStream->cancel();
    }
    readingPath.clear();
    closeOldRead();
}

void AirVoicePlayer::closeOldRead()
{
    // The state of the read itself: the watcher's says finished only once its signal came.
    const QFuture<Piece> last = reading.future();
    if (!last.isFinished() || last.resultCount() == 0) {
        return;
    }
    const Piece piece = last.result();
    if (piece.stream && piece.stream != stream) {
        piece.stream->close();
    }
    // A read that ended before its stream was in its result (cancelled while it opened or sought).
    if (readingStream && readingStream != stream) {
        readingStream->close();
    }
    readingStream.reset();
}

bool AirVoicePlayer::opened() const
{
    return stream != nullptr && sampleRate > 0;
}

qint64 AirVoicePlayer::bufferEnd() const
{
    return bufferStart + static_cast<qint64>(buffer.size()) / channels;
}

bool AirVoicePlayer::holds(qint64 frame) const
{
    const qint64 end = bufferEnd();
    return (frame >= bufferStart && frame < end) || (bufferEnds && frame >= end);
}

qint64 AirVoicePlayer::frameOf(qint64 ms) const
{
    return sampleRate > 0 ? ms * sampleRate / 1000 : 0;
}

qint64 AirVoicePlayer::msOf(qint64 frame) const
{
    return sampleRate > 0 ? frame * 1000 / sampleRate : 0;
}

void AirVoicePlayer::readOn()
{
    if (current.isEmpty() || (reading.isRunning() && readingPath == current)) {
        return;
    }
    if (!opened()) {
        // A note is read once it should play: one only placed is not.
        if (!wanted) {
            return;
        }
        if (!audio || (isVoiceFile(current) ? !AirVoiceDecoder::canDecode()
                                              : !AirVoiceDecoder::canReadAudioFile(current))) {
            handOver(current);
            return;
        }
        // A voice note is read whole from its start; an audio file from where it stands.
        readFrom(0, pendingShare >= 0 || isVoiceFile(current) ? 0 : offsetMs);
        return;
    }
    if (!wanted || reading.isRunning()) {
        return;
    }
    const qint64 target = sink ? nextFrame : frameOf(offsetMs);
    if (!holds(target)) {
        readFrom(target, -1);
    } else if (!bufferEnds && bufferEnd() - target < frameOf(readAheadMs)) {
        readFrom(bufferEnd(), -1);
    }
}

void AirVoicePlayer::readFrom(qint64 fromFrame, qint64 fromMs)
{
    if (reading.isRunning()) {
        return;
    }
    const QString path = current;
    const bool voice = isVoiceFile(path);
    // KHANDAQ (13.12.2026): a stream made here, so that a read of a note let go can be cancelled.
    const bool fresh = !stream;
    const std::shared_ptr<AirVoiceDecoder::Stream> file =
        fresh ? std::make_shared<AirVoiceDecoder::Stream>() : stream;
    // A voice note is read whole, as before; an audio file a piece at a time.
    const qint64 pieceMs = voice ? -1 : pieceOfFileMs;
    readingPath = path;
    readingStream = file;
    reading.setFuture(QtConcurrent::run([path, voice, file, fresh, fromFrame, fromMs, pieceMs]() {
        Piece piece;
        if (fresh) {
            const auto source = voice ? AirVoiceDecoder::Source::VoiceNote
                                      : AirVoiceDecoder::Source::AudioFile;
            if (!file->open(path, source)) {
                return piece;
            }
        }
        const qint64 rate = file->sampleRate();
        const qint64 from = fromMs >= 0 ? fromMs * rate / 1000 : fromFrame;
        if (!file->seek(from)) {
            return piece;
        }
        piece.stream = file;
        piece.sampleRate = file->sampleRate();
        piece.channels = file->channels();
        piece.lengthMs = file->lengthMs();
        piece.from = file->position();
        const qint64 frames =
            pieceMs < 0 ? std::numeric_limits<qint64>::max() : pieceMs * rate / 1000;
        piece.fine = file->read(frames, &piece.samples, &piece.ended);
        return piece;
    }));
}

void AirVoicePlayer::onRead()
{
    const QString path = readingPath;
    readingPath.clear();
    Piece piece = reading.result();
    if (path.isEmpty() || path != current) {
        // Another note was chosen while this one was read, or it was let go: its file is closed,
        // and what the note now needs is read.
        closeOldRead();
        readOn();
        return;
    }
    if (!opened()) {
        if (!piece.fine || piece.sampleRate <= 0) {
            handOver(path);
            return;
        }
        stream = piece.stream;
        sampleRate = piece.sampleRate;
        channels = piece.channels;
        noteLengthMs = piece.lengthMs;
    } else if (!piece.fine) {
        // A piece that cannot be read ends what plays where it is read up to. KHANDAQ (task 29): as
        // a failure, not as the end of the file (tick).
        bufferEnds = true;
        readFailed = true;
    }
    if (piece.fine) {
        const qint64 frames = static_cast<qint64>(piece.samples.size()) / channels;
        const qint64 target = sink ? nextFrame : frameOf(offsetMs);
        if (piece.from == bufferEnd() && !buffer.empty()) {
            buffer.insert(buffer.end(), piece.samples.begin(), piece.samples.end());
        } else if (buffer.empty() || !holds(target)) {
            buffer = std::move(piece.samples);
            bufferStart = piece.from;
            bufferEnds = false;
        }
        if (piece.ended && piece.from + frames == bufferEnd()) {
            bufferEnds = true;
            // Now the length is the one of the sound itself.
            noteLengthMs = msOf(bufferEnd());
        }
        // What has been heard goes, a little kept for the arrows; a voice note stays whole.
        const qint64 keep = frameOf(keptBehindMs);
        if (!isVoiceFile(path) && target - bufferStart > keep && holds(target)) {
            const qint64 drop = qMin(target - keep, bufferEnd()) - bufferStart;
            const auto dropped = static_cast<std::ptrdiff_t>(drop * channels);
            buffer.erase(buffer.begin(), buffer.begin() + dropped);
            bufferStart += drop;
        }
    }
    if (pendingShare >= 0) {
        offsetMs = static_cast<qint64>(
            std::llround(pendingShare * static_cast<double>(qMax<qint64>(0, noteLengthMs))));
        pendingShare = -1;
        if (handSeekWaits) {
            handSeekMs = offsetMs;
        }
    }
    handSeekWaits = false;
    if (wanted && !sink) {
        playFrom(offsetMs);
    } else if (wanted) {
        feed();
    }
    readOn();
    emit changed(path);
}

void AirVoicePlayer::playFrom(qint64 ms)
{
    if (!opened()) {
        return;
    }
    const qint64 length = noteLengthMs;
    offsetMs = qMax<qint64>(0, length > 0 ? qMin(ms, length) : ms);
    if (length > 0 && offsetMs >= length) {
        // From the end means from the start again. KHANDAQ (task 29): as a start by a tap, which no
        // seek by hand leaves short.
        offsetMs = 0;
        handSeekMs = -1;
    }
    silence();
    if (!holds(frameOf(offsetMs))) {
        // KHANDAQ (media seek, 30.11.2026): the knob waits where it is for its piece (onRead).
        readOn();
        return;
    }
    sink = audio ? audio->makeSink() : nullptr;
    if (!sink) {
        handOver(current);
        return;
    }
    // KHANDAQ (task 29, docs/PLAY-NEXT.md section 2): the output gone (another device chosen) stops
    // the note where it is, as a pause, rather than letting its clock run on in silence. The sink
    // tells it from inside OpenAL's change of device: the note pauses once that is over.
    sink->connectTo_invalidated(this, [this] {
        sinkLost = true;
        QTimer::singleShot(0, this, &AirVoicePlayer::onSinkLost);
    });
    nextFrame = frameOf(offsetMs);
    handedFrames = 0;
    stretchFinished = false;
    stretch.reset(sampleRate, channels, Air::PlaybackSpeed::factor(speedPercent));
    clock.start();
    feed();
    ticker.start();
    readOn();
}

void AirVoicePlayer::feed()
{
    if (!sink || !opened() || !clock.isValid()) {
        return;
    }
    // A little ahead of what is heard, in pieces of half a second: the output never runs dry and
    // never holds more than a few pieces, so a seek or a pause costs nothing.
    const qint64 rate = sampleRate;
    const qint64 until = (clock.elapsed() + leadMs) * rate / 1000;
    const size_t piece = static_cast<size_t>(rate / 2);
    std::vector<int16_t> out;
    while (handedFrames < until) {
        while (stretch.available() == 0) {
            const qint64 end = bufferEnd();
            if (nextFrame < end && nextFrame >= bufferStart) {
                const qint64 count = qMin<qint64>(end - nextFrame, rate / 4);
                stretch.put(buffer.data() + (nextFrame - bufferStart) * channels,
                            static_cast<size_t>(count));
                nextFrame += count;
            } else if (bufferEnds && !stretchFinished) {
                stretch.finish();
                stretchFinished = true;
            } else {
                break;
            }
        }
        const size_t most = static_cast<size_t>(qMin<qint64>(until - handedFrames, piece));
        out.clear();
        const size_t count = stretch.take(&out, most);
        if (count == 0) {
            break;
        }
        sink->playAudioBuffer(out.data(), static_cast<int>(count), static_cast<unsigned>(channels),
                              sampleRate);
        handedFrames += static_cast<qint64>(count);
    }
}

void AirVoicePlayer::tick()
{
    if (!wanted || !opened() || !sink) {
        ticker.stop();
        return;
    }
    const qint64 position = currentPositionMs();
    const qint64 length = noteLengthMs > 0 ? noteLengthMs : -1;
    if ((length > 0 && position >= length)
        || (bufferEnds && nextFrame >= bufferEnd() && stretch.available() == 0
            && position >= msOf(bufferEnd()))) {
        if (readFailed) {
            // KHANDAQ (task 29): a piece could not be read: the note stands where it stopped, and
            // the next play reads that piece again. No end of the file, so nothing follows it.
            offsetMs = qMin(position, msOf(bufferEnd()));
            wanted = false;
            readFailed = false;
            bufferEnds = false;
            silence();
            emit changed(current);
            return;
        }
        // The end: the note goes back to its start, ready to be heard again.
        wanted = false;
        offsetMs = 0;
        silence();
        // KHANDAQ (task 29): how much the last seek by hand left to play, from the length the
        // sound itself has now.
        const qint64 heard = noteLengthMs > 0 ? noteLengthMs : msOf(bufferEnd());
        const qint64 seekLeft = handSeekMs >= 0 ? qMax<qint64>(0, heard - handSeekMs) : -1;
        handSeekMs = -1;
        // What was told of first, then the end itself: the next note of the conversation may
        // start from it, and its start is told after this one's rest.
        const QString ended = current;
        emit changed(ended);
        emit playedToEnd(ended, seekLeft);
        return;
    }
    if (!bufferEnds && position >= msOf(nextFrame)) {
        // KHANDAQ (media seek, 30.11.2026): what was read has been heard and the next piece is not
        // here: the note waits where it is, and goes on once it comes (onRead).
        offsetMs = position;
        silence();
        readOn();
    } else {
        feed();
        readOn();
    }
    emit changed(current);
}

void AirVoicePlayer::silence()
{
    sink.reset();
    sinkLost = false;
    ticker.stop();
    clock.invalidate();
}

void AirVoicePlayer::pauseHere()
{
    offsetMs = currentPositionMs();
    wanted = false;
    pendingShare = -1;
    handSeekWaits = false;
    silence();
    emit changed(current);
}

void AirVoicePlayer::onSinkLost()
{
    // Only the sink that went: one made since for another start is another's.
    if (!sinkLost) {
        return;
    }
    sinkLost = false;
    if (wanted && sink) {
        pauseHere();
    }
}

void AirVoicePlayer::handOver(const QString& path)
{
    // This build cannot play it here: the system's player takes the file.
    wanted = false;
    offsetMs = 0;
    pendingShare = -1;
    handSeekMs = -1;
    handSeekWaits = false;
    silence();
#ifdef KHANDAQ_SCREENSHOT_HOOK
    // The walk never hands a file to the system: its player would open on the screen of the
    // computer the walk runs on.
    qWarning() << "Voice note not played here:" << path;
    emit failed(path);
#else
    if (!QDesktopServices::openUrl(QUrl::fromLocalFile(path))) {
        emit failed(path);
    }
#endif
    emit changed(path);
}

qint64 AirVoicePlayer::currentPositionMs() const
{
    if (!wanted || !sink || !clock.isValid()) {
        return offsetMs;
    }
    // KHANDAQ (media speed, 30.11.2026): the note moves speed times as fast as the clock, and
    // never past the sound handed so far.
    const qint64 moved = Air::PlaybackSpeed::sourceMs(clock.elapsed(), speedPercent);
    qint64 position = qMin(offsetMs + moved, msOf(nextFrame));
    if (noteLengthMs > 0) {
        position = qMin(position, noteLengthMs);
    }
    return qMax(offsetMs, position);
}

// ---- AirVoiceNote ----

AirVoiceNote::AirVoiceNote(QWidget* parent)
    : QWidget(parent)
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    // QA live: a play button as in the phone apps and Telegram, not the word Listen.
    button = new AirPlayButton(this);
    button->setObjectName(QStringLiteral("voiceListen"));
    wave = new AirVoiceWave(this);
    // KHANDAQ (media speed, 30.11.2026): the speed, shown while the note has begun; its place is
    // kept while it is hidden, so the wave keeps its width when the note starts.
    speedButton = new AirButton(AirButton::Kind::Quiet, this);
    speedButton->setObjectName(QStringLiteral("voiceSpeed"));
    QSizePolicy speedPolicy = speedButton->sizePolicy();
    speedPolicy.setRetainSizeWhenHidden(true);
    speedButton->setSizePolicy(speedPolicy);
    speedButton->hide();
    time = new QLabel(this);
    time->setTextFormat(Qt::PlainText);
    time->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Preferred);
    // KHANDAQ (media seek, 30.11.2026): it keeps the width of "3:15 / 3:15", its words at its end.
    time->setAlignment(Qt::AlignTrailing | Qt::AlignVCenter);

    auto* const layout = new QHBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(Space::s10);
    layout->addWidget(button);
    layout->addWidget(wave, 1);
    layout->addWidget(speedButton);
    layout->addWidget(time);

    connect(button, &AirPlayButton::clicked, this, [this] {
        if (here) {
            AirVoicePlayer::instance().toggle(path);
        } else if (fetchable) {
            emit listenRequested();
        }
    });
    // KHANDAQ (voice knob, 29.11.2026): while the knob is dragged the time says where it is; let
    // go, the note goes on from there, or stands there paused (seekTo).
    connect(wave, &AirVoiceWave::scrubbed, this,
            static_cast<void (AirVoiceNote::*)()>(&AirVoiceNote::refresh));
    connect(wave, &AirVoiceWave::seekRequested, this, &AirVoiceNote::seekTo);
    connect(speedButton, &AirButton::clicked, this,
            [] { AirVoicePlayer::instance().cycleSpeed(); });
    // With the focus on the play button, or on the speed, the arrows move the note too.
    button->installEventFilter(this);
    speedButton->installEventFilter(this);
    frames = new QTimer(this);
    frames->setInterval(frameMs);
    connect(frames, &QTimer::timeout, this, &AirVoiceNote::followSound);
    AirVoicePlayer& player = AirVoicePlayer::instance();
    connect(&player, &AirVoicePlayer::changed, this,
            static_cast<void (AirVoiceNote::*)(const QString&)>(&AirVoiceNote::refresh));
    connect(&player, &AirVoicePlayer::failed, this, &AirVoiceNote::showFailure);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirVoiceNote::restyle);
    Translator::registerHandler(std::bind(&AirVoiceNote::retranslate, this), this);
    restyle();
    retranslate();
}

AirVoiceNote::~AirVoiceNote()
{
    Translator::unregister(this);
}

void AirVoiceNote::setNote(const QString& path_, qint64 lengthMs, bool here_, const QString& sizeText_,
                           bool fetchable_)
{
    path = path_;
    headerLengthMs = lengthMs;
    here = here_;
    sizeText = sizeText_;
    fetchable = !here_ && fetchable_;
    refresh();
}

void AirVoiceNote::setTitle(const QString& title_)
{
    if (title == title_) {
        return;
    }
    title = title_;
    wave->setAccessibleName(name());
    refresh();
}

void AirVoiceNote::setInks(Color plate, Color ink, Color meta)
{
    button->setInks(plate, ink, meta);
    wave->setInks(ink, meta);
    speedButton->setPlate(plate, ink);
    timeColor = meta;
    restyle();
}

QString AirVoiceNote::name() const
{
    return title.isEmpty() ? AirStrings::text(Text::VoiceNote) : title;
}

QString AirVoiceNote::spokenText() const
{
    return AirStrings::text(Text::FileNameAndSize).arg(name(), time->text());
}

bool AirVoiceNote::isSeeking() const
{
    return wave->isHeld();
}

bool AirVoiceNote::holdsFocus() const
{
    return button->hasFocus() || wave->hasFocus() || speedButton->hasFocus();
}

void AirVoiceNote::focusListen()
{
    button->setFocus(Qt::OtherFocusReason);
}

bool AirVoiceNote::eventFilter(QObject* watched, QEvent* event)
{
    if ((watched == button || watched == speedButton) && event->type() == QEvent::KeyPress) {
        const auto* const key = static_cast<QKeyEvent*>(event);
        if (wave->takeArrow(key->key(), key->modifiers())) {
            return true;
        }
    }
    return QWidget::eventFilter(watched, event);
}

qint64 AirVoiceNote::knownLength() const
{
    const qint64 length = AirVoicePlayer::instance().lengthMs(path);
    return length > 0 ? length : headerLengthMs;
}

void AirVoiceNote::seekTo(double share)
{
    if (!here) {
        return;
    }
    AirVoicePlayer& player = AirVoicePlayer::instance();
    const qint64 length = knownLength();
    if (player.isPlaying(path) || length <= 0) {
        // A note whose length is not known yet has no time to stand at: it plays from the share.
        player.seek(path, share);
    } else {
        player.place(path, Air::VoiceSeek::positionAt(share, length));
    }
}

void AirVoiceNote::followSound()
{
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    if (!here || !player.isPlaying(path)) {
        frames->stop();
        return;
    }
    wave->setPlayed(Air::VoiceSeek::shareOf(player.positionMs(path), knownLength()));
}

void AirVoiceNote::restyle()
{
    time->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(time, air().color(timeColor));
    wave->update();
    keepSpeedWidth();
}

void AirVoiceNote::retranslate()
{
    // KHANDAQ (voice knob, 29.11.2026): a screen reader hears the wave as the slider of the note.
    wave->setAccessibleName(name());
    speedButton->setToolTip(AirStrings::text(Text::VoiceSpeedName));
    speedButton->setAccessibleName(AirStrings::text(Text::VoiceSpeedName));
    keepSpeedWidth();
    refresh();
}

void AirVoiceNote::keepSpeedWidth()
{
    // As wide as the widest speed, so that a press on it never moves the wave.
    int widest = 0;
    for (const int step : Air::PlaybackSpeed::steps) {
        speedButton->setText(speedText(step));
        widest = qMax(widest, speedButton->sizeHint().width());
    }
    speedButton->setMinimumWidth(widest);
    speedButton->setText(speedText(AirVoicePlayer::instance().speed()));
}

void AirVoiceNote::refresh(const QString& changedPath)
{
    if (changedPath == path) {
        refresh();
    }
}

void AirVoiceNote::refresh()
{
    const AirVoicePlayer& player = AirVoicePlayer::instance();
    const bool playing = here && player.isPlaying(path);
    const QString action = AirStrings::text(playing ? Text::VoicePause : Text::VoiceListen);
    button->setPlaying(playing);
    // Not drawn: the words are what a screen reader says for the button, and its tooltip.
    button->setText(action);
    button->setToolTip(action);
    button->setEnabled(here || fetchable);
    wave->setEnabled(here);

    const qint64 length = knownLength();
    wave->setLength(length);
    const qint64 position = player.positionMs(path);
    wave->setPlayed(Air::VoiceSeek::shareOf(position, length));
    // KHANDAQ (voice knob, 29.11.2026): while the note plays the knob goes with the sound at every
    // frame (followSound), not only at every tick of the player.
    if (playing && !frames->isActive()) {
        frames->start();
    } else if (!playing) {
        frames->stop();
    }
    // At rest the length of the note; KHANDAQ (media seek, 30.11.2026): once it has begun, where
    // it is of its length, "0:42 / 3:15", and while the knob is dragged where the knob is. A note
    // that is not here says its size, and one whose length is not known yet "--:--", not "0:00".
    QString words;
    if (wave->isHeld() && length > 0) {
        words = positionOfLength(Air::VoiceSeek::positionAt(wave->played(), length), length);
    } else if (playing || (here && position > 0)) {
        words = length > 0 ? positionOfLength(position, length)
                           : AirStrings::durationText(position / 1000);
    } else if (length > 0) {
        words = AirStrings::durationText(length / 1000);
    } else if (!here && !sizeText.isEmpty()) {
        words = sizeText;
    } else {
        words = QString::fromLatin1(unknownLength);
    }
    time->setText(words);
    // As wide as the widest it gets for this length, so that the wave does not move as it plays,
    // and two pixels more for figures not all of one width.
    const QString widest = length > 0 ? positionOfLength(length, length) : words;
    time->setMinimumWidth(QFontMetrics(time->font()).horizontalAdvance(widest) + 2);
    // KHANDAQ (media speed, 30.11.2026): the speed, while the note has begun.
    speedButton->setText(speedText(player.speed()));
    speedButton->setAccessibleDescription(speedButton->text());
    speedButton->setVisible(here && (playing || position > 0));
    // KHANDAQ (media seek, 30.11.2026): while the piece of the file where the knob is is read, the
    // pointer over the wave says the note is busy.
    if (here) {
        const Qt::CursorShape shape =
            player.isWaiting(path) ? Qt::BusyCursor : Qt::PointingHandCursor;
        if (wave->cursor().shape() != shape) {
            wave->setCursor(shape);
        }
    }
    button->setAccessibleDescription(words);
    setAccessibleName(spokenText());
}

void AirVoiceNote::showFailure(const QString& failedPath)
{
    if (failedPath != path || !isVisible()) {
        return;
    }
    AirDialog::notice(this, AirStrings::text(Text::VoiceFailedTitle), AirStrings::text(Text::TryAgain));
}

// ---- AirCallBand ----

AirCallBand::AirCallBand(QWidget* parent)
    : QWidget(parent)
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    glyph = new QLabel(this);
    glyph->setFixedSize(Size::icon, Size::icon);
    state = new QLabel(this);
    state->setTextFormat(Qt::PlainText);
    note = new QLabel(this);
    note->setTextFormat(Qt::PlainText);
    note->setWordWrap(true);

    auto* const words = new QVBoxLayout();
    words->setContentsMargins(0, 0, 0, 0);
    words->setSpacing(Space::s2);
    words->addWidget(state);
    words->addWidget(note);

    const auto makeButton = [this](AirButton::Kind kind, const char* name) {
        auto* const button = new AirButton(kind, this);
        button->setObjectName(QLatin1String(name));
        return button;
    };
    declineButton = makeButton(AirButton::Kind::Danger, "callDecline");
    videoButton = makeButton(AirButton::Kind::Plain, "callAnswerVideo");
    answerButton = makeButton(AirButton::Kind::Ink, "callAnswer");
    microphoneButton = makeButton(AirButton::Kind::Plain, "callMicrophone");
    soundButton = makeButton(AirButton::Kind::Plain, "callSound");
    endButton = makeButton(AirButton::Kind::Danger, "callEnd");
    cancelButton = makeButton(AirButton::Kind::Plain, "callWaitCancel");

    auto* const layout = new QHBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(Space::s8);
    layout->addWidget(glyph, 0, Qt::AlignVCenter);
    layout->addSpacing(Space::s2);
    layout->addLayout(words, 1);
    layout->addSpacing(Space::s8);
    for (AirButton* const button : {declineButton, videoButton, answerButton, microphoneButton,
                                    soundButton, endButton, cancelButton}) {
        layout->addWidget(button, 0, Qt::AlignVCenter);
    }

    connect(declineButton, &AirButton::clicked, this, &AirCallBand::declineRequested);
    connect(videoButton, &AirButton::clicked, this, [this] { emit answerRequested(true); });
    connect(answerButton, &AirButton::clicked, this, [this] { emit answerRequested(false); });
    connect(microphoneButton, &AirButton::clicked, this, &AirCallBand::microphoneToggled);
    connect(soundButton, &AirButton::clicked, this, &AirCallBand::soundToggled);
    connect(endButton, &AirButton::clicked, this, &AirCallBand::endRequested);
    connect(cancelButton, &AirButton::clicked, this, &AirCallBand::waitCancelled);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirCallBand::restyle);
    Translator::registerHandler(std::bind(&AirCallBand::retranslate, this), this);
    restyle();
    setPhase(Phase::None);
}

AirCallBand::~AirCallBand()
{
    Translator::unregister(this);
}

void AirCallBand::setWakeNote(bool phoneWoken_)
{
    if (phoneWoken != phoneWoken_) {
        phoneWoken = phoneWoken_;
        retranslate();
    }
}

bool AirCallBand::wakeNote() const
{
    return phoneWoken;
}

void AirCallBand::setPhase(Phase phase_, const QString& person_, bool video_)
{
    current = phase_;
    person = person_;
    video = video_;
    if (current != Phase::Active) {
        seconds = 0;
    }
    declineButton->setVisible(current == Phase::Incoming);
    videoButton->setVisible(current == Phase::Incoming && video);
    answerButton->setVisible(current == Phase::Incoming);
    microphoneButton->setVisible(current == Phase::Active);
    soundButton->setVisible(current == Phase::Active);
    endButton->setVisible(current == Phase::Outgoing || current == Phase::Active);
    cancelButton->setVisible(current == Phase::Waiting);
    note->setVisible(current == Phase::Waiting);
    setVisible(current != Phase::None);
    retranslate();
    emit changed();
}

AirCallBand::Phase AirCallBand::phase() const
{
    return current;
}

void AirCallBand::setSeconds(qint64 seconds_)
{
    seconds = seconds_;
    if (current == Phase::Active) {
        retranslate();
    }
    emit changed();
}

void AirCallBand::setMuted(bool microphone, bool sound)
{
    microphoneMuted = microphone;
    soundMuted = sound;
    retranslate();
    emit changed();
}

QString AirCallBand::personName() const
{
    return person;
}

bool AirCallBand::videoOffered() const
{
    return video;
}

qint64 AirCallBand::elapsedSeconds() const
{
    return seconds;
}

bool AirCallBand::microphoneOff() const
{
    return microphoneMuted;
}

bool AirCallBand::soundOff() const
{
    return soundMuted;
}

void AirCallBand::answer(bool withVideo)
{
    if (current == Phase::Incoming) {
        emit answerRequested(withVideo);
    }
}

void AirCallBand::decline()
{
    if (current == Phase::Incoming) {
        emit declineRequested();
    }
}

void AirCallBand::end()
{
    if (current == Phase::Outgoing || current == Phase::Active) {
        emit endRequested();
    }
}

void AirCallBand::toggleMicrophone()
{
    if (current == Phase::Active) {
        emit microphoneToggled();
    }
}

void AirCallBand::toggleSound()
{
    if (current == Phase::Active) {
        emit soundToggled();
    }
}

void AirCallBand::setVideo(bool video_, bool cameraOff_)
{
    if (callVideo == video_ && ourCameraOff == cameraOff_) {
        return;
    }
    callVideo = video_;
    ourCameraOff = cameraOff_;
    emit changed();
}

bool AirCallBand::videoCall() const
{
    return callVideo;
}

bool AirCallBand::cameraOff() const
{
    return ourCameraOff;
}

void AirCallBand::setRemoteVideo(VideoSource* source)
{
    if (theirVideo == source) {
        return;
    }
    theirVideo = source;
    emit changed();
}

VideoSource* AirCallBand::remoteVideo() const
{
    return theirVideo.data();
}

void AirCallBand::setFace(const AirTile::Face& face_)
{
    who = face_;
    emit changed();
}

AirTile::Face AirCallBand::face() const
{
    return who;
}

void AirCallBand::toggleCamera()
{
    if (current == Phase::Active && callVideo) {
        emit cameraToggled();
    }
}

void AirCallBand::restyle()
{
    glyph->setPixmap(air().icon(QStringLiteral("phone"), air().color(Color::Ink2), Size::icon,
                                devicePixelRatioF()));
    state->setFont(air().font(TextRole::Label));
    AirPaint::textColor(state, air().color(Color::Ink));
    note->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(note, air().color(Color::Ink2));
}

void AirCallBand::retranslate()
{
    QString words;
    switch (current) {
    case Phase::None:
        break;
    case Phase::Incoming:
        words = AirStrings::text(Text::CallIncoming);
        break;
    case Phase::Outgoing:
        words = AirStrings::text(Text::CallCalling);
        break;
    case Phase::Active: {
        Air::CallEntry entry;
        entry.seconds = seconds;
        words = AirStrings::callEntryText(entry);
        break;
    }
    case Phase::Waiting:
        words = AirStrings::text(Text::CallWaiting).arg(Names::isolate(person));
        break;
    }
    state->setText(words);
    note->setText(AirStrings::text(phoneWoken ? Text::CallWaitingNoteWake : Text::CallWaitingNote));
    declineButton->setText(AirStrings::text(Text::CallDecline));
    videoButton->setText(AirStrings::text(Text::CallAnswerVideo));
    answerButton->setText(AirStrings::text(Text::CallAnswer));
    microphoneButton->setText(
        AirStrings::text(microphoneMuted ? Text::CallMicUnmute : Text::CallMicMute));
    soundButton->setText(AirStrings::text(soundMuted ? Text::CallSoundUnmute : Text::CallSoundMute));
    endButton->setText(AirStrings::text(Text::CallEnd));
    cancelButton->setText(AirStrings::text(Text::CallCancel));
    setAccessibleName(words);
    state->setAccessibleName(words);
}
