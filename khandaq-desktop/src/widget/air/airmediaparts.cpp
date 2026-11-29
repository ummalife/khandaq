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
#include "src/widget/translator.h"

#include <QAccessible>
#include <QAccessibleWidget>
#include <QDebug>
#include <QDesktopServices>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QUrl>
#include <QVBoxLayout>
#include <QtConcurrent/QtConcurrentRun>

#include <cmath>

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

using DecodedPcm = std::shared_ptr<AirVoiceDecoder::Pcm>;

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
    painter.setBrush(air().color(Color::Sunken));
    painter.drawRoundedRect(track, radius, radius);
    if (share <= 0) {
        return;
    }
    // The part done grows from the start of the line: the left in English, the right in Arabic.
    const qreal done = qMax(track.height(), track.width() * share);
    const QRectF fill = layoutDirection() == Qt::RightToLeft
                            ? QRectF(track.right() - done, track.top(), done, track.height())
                            : QRectF(track.left(), track.top(), done, track.height());
    painter.setBrush(air().color(Color::Ink));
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
        .arg(Air::clockText(at / 1000), Air::clockText(lengthMs / 1000));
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
    const QColor playedColor = air().color(isEnabled() ? Color::Ink : Color::Ink3);
    const QColor restColor = air().color(isEnabled() ? Color::LineStrong : Color::Line);
    // A bar is played once the knob has passed its middle, so the ink ends at the knob.
    const qreal reached = share * track;
    for (int index = 0; index < waveBars; ++index) {
        const qreal barHeightPx = qMax<qreal>(Space::s2, barHeight(index) * height());
        const qreal fromStart = index * step;
        const qreal left =
            rightToLeft ? width() - knobInset - fromStart - barWidth : knobInset + fromStart;
        const QRectF bar(left, (height() - barHeightPx) / 2, barWidth, barHeightPx);
        painter.setBrush(fromStart + barWidth / 2 <= reached ? playedColor : restColor);
        painter.drawRoundedRect(bar, barWidth / 2, barWidth / 2);
    }
    // The knob, over the bars, in the colour of the part played.
    const qreal diameter = knobDiameter();
    const QPointF centre(Air::VoiceSeek::knobX(share, width(), knobInset, rightToLeft),
                         height() / 2.0);
    const QRectF knob(centre.x() - diameter / 2, centre.y() - diameter / 2, diameter, diameter);
    painter.setBrush(playedColor);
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
    connect(&reading, &QFutureWatcher<DecodedPcm>::finished, this, &AirVoicePlayer::onRead);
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
        offsetMs = currentPositionMs();
        wanted = false;
        pendingShare = -1;
        silence();
        emit changed(path);
        return;
    }
    select(path);
    wanted = true;
    if (pcm) {
        playFrom(offsetMs);
    } else {
        read(path);
    }
    emit changed(path);
}

void AirVoicePlayer::seek(const QString& path, double share)
{
    select(path);
    const double clamped = std::isfinite(share) ? qBound(0.0, share, 1.0) : 0.0;
    wanted = true;
    const qint64 length = pcm ? pcm->lengthMs() : 0;
    if (length > 0) {
        playFrom(static_cast<qint64>(std::llround(clamped * static_cast<double>(length))));
    } else {
        // The share becomes a time once the note is read and its length known.
        pendingShare = clamped;
        read(path);
    }
    emit changed(path);
}

void AirVoicePlayer::place(const QString& path, qint64 ms)
{
    select(path);
    // A note on its way from the disk stays paused once read (onRead).
    wanted = false;
    pendingShare = -1;
    silence();
    const qint64 length = pcm ? pcm->lengthMs() : -1;
    offsetMs = qMax<qint64>(0, length > 0 ? qMin(ms, length) : ms);
    emit changed(path);
}

void AirVoicePlayer::stop()
{
    if (current.isEmpty()) {
        return;
    }
    wanted = false;
    offsetMs = 0;
    pendingShare = -1;
    silence();
    emit changed(current);
}

bool AirVoicePlayer::isPlaying(const QString& path) const
{
    return wanted && path == current;
}

qint64 AirVoicePlayer::positionMs(const QString& path) const
{
    return path == current ? currentPositionMs() : 0;
}

qint64 AirVoicePlayer::lengthMs(const QString& path) const
{
    return path == current && pcm ? pcm->lengthMs() : -1;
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
    pcm.reset();
    current = path;
    if (!before.isEmpty()) {
        emit changed(before);
    }
}

void AirVoicePlayer::read(const QString& path)
{
    if (reading.isRunning() && readingPath == path) {
        return;
    }
    if (!audio || !AirVoiceDecoder::canDecode()) {
        handOver(path);
        return;
    }
    readingPath = path;
    reading.setFuture(QtConcurrent::run([path]() {
        auto decoded = std::make_shared<AirVoiceDecoder::Pcm>();
        if (!AirVoiceDecoder::decode(path, decoded.get())) {
            decoded.reset();
        }
        return decoded;
    }));
}

void AirVoicePlayer::onRead()
{
    const QString path = readingPath;
    const DecodedPcm decoded = reading.result();
    readingPath.clear();
    if (path != current) {
        // Another note was chosen while this one was read.
        return;
    }
    if (!decoded) {
        handOver(path);
        return;
    }
    pcm = decoded;
    if (pendingShare >= 0) {
        offsetMs =
            static_cast<qint64>(std::llround(pendingShare * static_cast<double>(pcm->lengthMs())));
        pendingShare = -1;
    }
    if (wanted) {
        playFrom(offsetMs);
    }
    emit changed(path);
}

void AirVoicePlayer::playFrom(qint64 ms)
{
    const qint64 length = pcm ? pcm->lengthMs() : 0;
    if (length <= 0) {
        return;
    }
    offsetMs = qBound<qint64>(0, ms, length);
    if (offsetMs >= length) {
        // From the end means from the start again.
        offsetMs = 0;
    }
    silence();
    sink = audio ? audio->makeSink() : nullptr;
    if (!sink) {
        handOver(current);
        return;
    }
    startSample = static_cast<size_t>(offsetMs * pcm->sampleRate / 1000);
    nextSample = startSample;
    clock.start();
    feed();
    ticker.start();
}

void AirVoicePlayer::feed()
{
    if (!sink || !pcm || pcm->sampleRate <= 0 || !clock.isValid()) {
        return;
    }
    // A little ahead of what is heard, in pieces of half a second: the output never runs dry and
    // never holds more than a few pieces, so a seek or a pause costs nothing.
    const size_t total = pcm->samples.size();
    const size_t rate = static_cast<size_t>(pcm->sampleRate);
    const size_t ahead = static_cast<size_t>(clock.elapsed() + leadMs) * rate / 1000;
    const size_t until = qMin(total, startSample + ahead);
    const size_t piece = rate / 2;
    while (nextSample < until) {
        const size_t count = qMin(piece, total - nextSample);
        sink->playAudioBuffer(pcm->samples.data() + nextSample, static_cast<int>(count), 1,
                              pcm->sampleRate);
        nextSample += count;
    }
}

void AirVoicePlayer::tick()
{
    if (!wanted || !pcm) {
        ticker.stop();
        return;
    }
    if (currentPositionMs() >= pcm->lengthMs()) {
        // The end: the note goes back to its start, ready to be heard again.
        wanted = false;
        offsetMs = 0;
        silence();
    } else {
        feed();
    }
    emit changed(current);
}

void AirVoicePlayer::silence()
{
    sink.reset();
    ticker.stop();
    clock.invalidate();
}

void AirVoicePlayer::handOver(const QString& path)
{
    // This build cannot play it here: the system's player takes the file.
    wanted = false;
    offsetMs = 0;
    pendingShare = -1;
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
    const qint64 length = pcm ? pcm->lengthMs() : 0;
    return qMin(length, offsetMs + clock.elapsed());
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
    time = new QLabel(this);
    time->setTextFormat(Qt::PlainText);
    time->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Preferred);

    auto* const layout = new QHBoxLayout(this);
    layout->setContentsMargins(0, 0, 0, 0);
    layout->setSpacing(Space::s10);
    layout->addWidget(button);
    layout->addWidget(wave, 1);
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
    // With the focus on the play button the arrows move the note too.
    button->installEventFilter(this);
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

QString AirVoiceNote::spokenText() const
{
    return AirStrings::text(Text::FileNameAndSize).arg(AirStrings::text(Text::VoiceNote), time->text());
}

bool AirVoiceNote::isSeeking() const
{
    return wave->isHeld();
}

bool AirVoiceNote::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == button && event->type() == QEvent::KeyPress) {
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
    AirPaint::textColor(time, air().color(Color::Ink3));
    wave->update();
}

void AirVoiceNote::retranslate()
{
    // KHANDAQ (voice knob, 29.11.2026): a screen reader hears the wave as the slider of the note.
    wave->setAccessibleName(AirStrings::text(Text::VoiceNote));
    refresh();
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
    // At rest the length of the note, while it plays the time played so far, and while the knob
    // is dragged the time where it is. A note whose length is not known yet, as one not here, says
    // its size instead of "0:00".
    QString words;
    if (wave->isHeld() && length > 0) {
        words = Air::clockText(Air::VoiceSeek::positionAt(wave->played(), length) / 1000);
    } else if (playing) {
        words = Air::clockText(position / 1000);
    } else if (length > 0 || sizeText.isEmpty()) {
        words = Air::clockText(qMax<qint64>(0, length) / 1000);
    } else {
        words = sizeText;
    }
    time->setText(words);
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
}

void AirCallBand::setMuted(bool microphone, bool sound)
{
    microphoneMuted = microphone;
    soundMuted = sound;
    retranslate();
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
        words = AirStrings::text(Text::CallWaiting).arg(person);
        break;
    }
    state->setText(words);
    note->setText(AirStrings::text(Text::CallWaitingNote));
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
