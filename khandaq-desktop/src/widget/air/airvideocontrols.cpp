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

#include "airvideocontrols.h"

#include "airstrings.h"
#include "airstyle.h"
#include "airvideoplayer.h"
#include "airwidgets.h"
#include "src/model/air/airvideoplayback.h"
#include "src/model/air/airvoiceseek.h"

#include <QAccessible>
#include <QAccessibleWidget>
#include <QEvent>
#include <QFontMetrics>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>

#include <cmath>

namespace Play = Air::VideoPlayback;
namespace Seek = Air::VoiceSeek;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Radius = AirTokens::Radius;
using AirTokens::Color;
using AirTokens::TextRole;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** The track of a bar is this thick; the knob keeps half of its held size off each edge. */
constexpr qreal trackPx = 4;
constexpr qreal knobInset = Seek::heldKnobPx / 2.0;
/** The volume bar is this wide: a short one, as the players of the computers have it. */
constexpr int volumeWidth = 88;

/** What a length not known yet says instead, as a voice note's does. */
const char unknownLength[] = "--:--";

QString lengthText(qint64 ms)
{
    return ms > 0 ? AirStrings::durationText(ms / 1000) : QString::fromLatin1(unknownLength);
}

/**
 * A bar as a screen reader hears it: a slider whose value says its words ("0:12 of 3:15"); as a
 * number it counts its unit, by the steps of the arrows, and a screen reader can move it.
 */
class SliderAccessible : public QAccessibleWidget, public QAccessibleValueInterface
{
public:
    explicit SliderAccessible(AirVideoSlider* subject)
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
            return slider()->valueText();
        }
        return QAccessibleWidget::text(kind);
    }

    QVariant currentValue() const override
    {
        return slider()->value() / unit();
    }

    void setCurrentValue(const QVariant& value) override
    {
        slider()->moveTo(static_cast<qint64>(std::llround(value.toDouble() * unit())));
    }

    QVariant maximumValue() const override
    {
        return qMax<qint64>(0, slider()->maximum()) / unit();
    }

    QVariant minimumValue() const override
    {
        return 0;
    }

    QVariant minimumStepSize() const override
    {
        return 1;
    }

private:
    AirVideoSlider* slider() const
    {
        return static_cast<AirVideoSlider*>(widget());
    }

    qint64 unit() const
    {
        return qMax<qint64>(1, slider()->property("unit").toLongLong());
    }
};

QAccessibleInterface* sliderAccessible(const QString& key, QObject* object)
{
    if (key != QLatin1String("AirVideoSlider")) {
        return nullptr;
    }
    AirVideoSlider* const slider = qobject_cast<AirVideoSlider*>(object);
    return slider ? new SliderAccessible(slider) : nullptr;
}
} // namespace

// ---- AirVideoSlider ----

AirVideoSlider::AirVideoSlider(QWidget* parent)
    : QWidget(parent)
{
    setSizePolicy(QSizePolicy::Expanding, QSizePolicy::Fixed);
    setFixedHeight(Size::controlSmall);
    setCursor(Qt::PointingHandCursor);
    // Tab brings the focus here and the arrows move the knob; a click leaves the focus where it
    // was, so the keys of the viewer stay its own.
    setFocusPolicy(Qt::TabFocus);
    setProperty("unit", unitSize);
    static const bool spoken = []() -> bool {
        QAccessible::installFactory(&sliderAccessible);
        return true;
    }();
    Q_UNUSED(spoken)
    AirPaint::followTheme(this);
}

void AirVideoSlider::setMaximum(qint64 maximum_)
{
    if (most == maximum_) {
        return;
    }
    most = maximum_;
    update();
}

qint64 AirVideoSlider::maximum() const
{
    return most;
}

void AirVideoSlider::setValue(qint64 value_)
{
    if (held) {
        return;
    }
    show(value_);
}

qint64 AirVideoSlider::value() const
{
    return current;
}

void AirVideoSlider::setStep(qint64 step)
{
    stepSize = qMax<qint64>(1, step);
}

void AirVideoSlider::setUnit(qint64 unit)
{
    unitSize = qMax<qint64>(1, unit);
    setProperty("unit", unitSize);
}

void AirVideoSlider::setWords(const std::function<QString(qint64, qint64)>& words)
{
    wordsOf = words;
}

QString AirVideoSlider::valueText() const
{
    return wordsOf ? wordsOf(current, most) : QString::number(current);
}

bool AirVideoSlider::isHeld() const
{
    return held;
}

bool AirVideoSlider::stepBy(int steps)
{
    if (held || most <= 0) {
        return false;
    }
    return moveTo(current + steps * stepSize);
}

bool AirVideoSlider::moveTo(qint64 value_)
{
    if (held || most <= 0) {
        return false;
    }
    show(qBound<qint64>(0, value_, most));
    tellValue();
    emit stepped(current);
    return true;
}

QSize AirVideoSlider::sizeHint() const
{
    return QSize(Size::control * 4, Size::controlSmall);
}

void AirVideoSlider::show(qint64 value_)
{
    const qint64 bounded = most > 0 ? qBound<qint64>(0, value_, most) : qMax<qint64>(0, value_);
    if (bounded == current) {
        return;
    }
    current = bounded;
    update();
}

qint64 AirVideoSlider::valueAt(const QPoint& point) const
{
    const double share =
        Seek::shareAt(point.x(), width(), knobInset, layoutDirection() == Qt::RightToLeft);
    return Seek::positionAt(share, most);
}

void AirVideoSlider::tellValue()
{
    if (!QAccessible::isActive()) {
        return;
    }
    QAccessibleValueChangeEvent event(this, static_cast<int>(current / unitSize));
    QAccessible::updateAccessibility(&event);
}

void AirVideoSlider::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    const bool rightToLeft = layoutDirection() == Qt::RightToLeft;
    const qreal middle = height() / 2.0;
    const QRectF track(knobInset, middle - trackPx / 2.0, qMax<qreal>(0, width() - 2 * knobInset),
                       trackPx);
    const qreal round = trackPx / 2.0;
    painter.setBrush(air().color(Color::MediaControl));
    painter.drawRoundedRect(track, round, round);
    const double share = Seek::shareOf(current, most);
    const qreal knob = Seek::knobX(share, width(), knobInset, rightToLeft);
    // The part before the knob, from the start edge of the interface.
    const QRectF done = rightToLeft ? QRectF(knob, track.top(), track.right() - knob, trackPx)
                                    : QRectF(track.left(), track.top(), knob - track.left(), trackPx);
    painter.setBrush(air().color(Color::FixedWhite));
    if (done.width() > 0) {
        painter.drawRoundedRect(done, round, round);
    }
    if (most > 0) {
        const qreal side = held ? Seek::heldKnobPx : Seek::knobPx;
        painter.drawEllipse(QRectF(knob - side / 2.0, middle - side / 2.0, side, side));
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, QRectF(rect()), Radius::control);
    }
}

void AirVideoSlider::mousePressEvent(QMouseEvent* event)
{
    if (event->button() != Qt::LeftButton || most <= 0) {
        QWidget::mousePressEvent(event);
        return;
    }
    held = true;
    current = valueAt(event->pos());
    update();
    emit taken(current);
    emit dragged(current);
    event->accept();
}

void AirVideoSlider::mouseMoveEvent(QMouseEvent* event)
{
    if (!held) {
        QWidget::mouseMoveEvent(event);
        return;
    }
    const qint64 at = valueAt(event->pos());
    if (at != current) {
        current = at;
        update();
        emit dragged(current);
    }
    event->accept();
}

void AirVideoSlider::mouseReleaseEvent(QMouseEvent* event)
{
    if (!held) {
        QWidget::mouseReleaseEvent(event);
        return;
    }
    held = false;
    current = valueAt(event->pos());
    update();
    tellValue();
    emit letGo(current);
    event->accept();
}

void AirVideoSlider::keyPressEvent(QKeyEvent* event)
{
    if ((event->modifiers() & ~Qt::KeypadModifier) == Qt::NoModifier) {
        int steps = Seek::arrowSteps(event->key(), layoutDirection() == Qt::RightToLeft);
        if (event->key() == Qt::Key_Up) {
            steps = 1;
        } else if (event->key() == Qt::Key_Down) {
            steps = -1;
        }
        if (steps != 0 && stepBy(steps)) {
            event->accept();
            return;
        }
    }
    QWidget::keyPressEvent(event);
}

void AirVideoSlider::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LayoutDirectionChange) {
        update();
    }
    QWidget::changeEvent(event);
}

// ---- AirMediaButton ----

AirMediaButton::AirMediaButton(Glyph glyph_, QWidget* parent)
    : QAbstractButton(parent)
    , shown(glyph_)
{
    setCursor(Qt::PointingHandCursor);
    setFocusPolicy(Qt::TabFocus);
    setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    AirPaint::followTheme(this);
}

void AirMediaButton::setGlyph(Glyph glyph_)
{
    if (shown == glyph_) {
        return;
    }
    shown = glyph_;
    update();
}

AirMediaButton::Glyph AirMediaButton::glyph() const
{
    return shown;
}

QSize AirMediaButton::sizeHint() const
{
    return QSize(Size::control, Size::control);
}

void AirMediaButton::enterEvent(QEvent* event)
{
    hovered = true;
    update();
    QAbstractButton::enterEvent(event);
}

void AirMediaButton::leaveEvent(QEvent* event)
{
    hovered = false;
    update();
    QAbstractButton::leaveEvent(event);
}

void AirMediaButton::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    const QRectF box = rect();
    const qreal side = qMin(box.width(), box.height());
    const QRectF disc(box.center().x() - side / 2.0, box.center().y() - side / 2.0, side, side);
    painter.setPen(Qt::NoPen);
    if (hovered || isDown()) {
        painter.setBrush(air().color(Color::MediaControl));
        painter.drawEllipse(disc);
    }
    const QColor ink = air().color(Color::FixedWhite);
    const QPointF centre = disc.center();
    // Drawn for the 36 px disc and scaled with it; never mirrored, as media controls are not.
    const qreal unit = side / Size::control;
    const QPen line(ink, 2.0 * unit, Qt::SolidLine, Qt::RoundCap, Qt::RoundJoin);
    switch (shown) {
    case Glyph::Play: {
        // As the play button of a voice note: a little past the centre, so it looks centred.
        const qreal width = 11.0 * unit;
        const qreal height = 13.0 * unit;
        const qreal left = centre.x() - width / 2.0 + 1.5 * unit;
        QPainterPath triangle;
        triangle.moveTo(left, centre.y() - height / 2.0);
        triangle.lineTo(left + width, centre.y());
        triangle.lineTo(left, centre.y() + height / 2.0);
        triangle.closeSubpath();
        painter.setBrush(ink);
        painter.setPen(line);
        painter.drawPath(triangle);
        break;
    }
    case Glyph::Pause: {
        const qreal width = 3.5 * unit;
        const qreal height = 13.0 * unit;
        const qreal gap = 4.0 * unit;
        const qreal top = centre.y() - height / 2.0;
        const qreal round = width / 2.0;
        painter.setBrush(ink);
        painter.drawRoundedRect(QRectF(centre.x() - gap / 2.0 - width, top, width, height), round,
                                round);
        painter.drawRoundedRect(QRectF(centre.x() + gap / 2.0, top, width, height), round, round);
        break;
    }
    case Glyph::Sound:
    case Glyph::Muted: {
        // A speaker: its box and its cone, then two waves, or a cross while it is silent.
        const qreal left = centre.x() - 8.0 * unit;
        QPainterPath speaker;
        speaker.moveTo(left, centre.y() - 3.0 * unit);
        speaker.lineTo(left + 3.5 * unit, centre.y() - 3.0 * unit);
        speaker.lineTo(left + 8.0 * unit, centre.y() - 7.0 * unit);
        speaker.lineTo(left + 8.0 * unit, centre.y() + 7.0 * unit);
        speaker.lineTo(left + 3.5 * unit, centre.y() + 3.0 * unit);
        speaker.lineTo(left, centre.y() + 3.0 * unit);
        speaker.closeSubpath();
        painter.setPen(line);
        painter.setBrush(ink);
        painter.drawPath(speaker);
        painter.setBrush(Qt::NoBrush);
        const qreal from = left + 11.0 * unit;
        if (shown == Glyph::Sound) {
            painter.drawArc(QRectF(from - 4.0 * unit, centre.y() - 4.0 * unit, 8.0 * unit, 8.0 * unit),
                            -60 * 16, 120 * 16);
            painter.drawArc(
                QRectF(from - 6.0 * unit, centre.y() - 8.0 * unit, 16.0 * unit, 16.0 * unit),
                -60 * 16, 120 * 16);
        } else {
            const qreal half = 3.5 * unit;
            const QPointF cross(from + 2.0 * unit, centre.y());
            painter.drawLine(cross + QPointF(-half, -half), cross + QPointF(half, half));
            painter.drawLine(cross + QPointF(-half, half), cross + QPointF(half, -half));
        }
        break;
    }
    case Glyph::More: {
        const qreal dot = 3.0 * unit;
        painter.setBrush(ink);
        for (int i = -1; i <= 1; ++i) {
            painter.drawEllipse(QPointF(centre.x() + i * 6.0 * unit, centre.y()), dot / 2.0, dot / 2.0);
        }
        break;
    }
    }
    if (AirPaint::keyboardFocus(this)) {
        AirPaint::focusRing(painter, disc, Radius::round);
    }
}

// ---- AirVideoControls ----

AirVideoControls::AirVideoControls(QWidget* parent)
    : QWidget(parent)
{
    setObjectName(QStringLiteral("videoControls"));
    setAttribute(Qt::WA_TranslucentBackground, true);
    auto* const row = new QHBoxLayout(this);
    row->setContentsMargins(Space::s8, Space::s6, Space::s16, Space::s6);
    row->setSpacing(Space::s8);

    play = new AirMediaButton(AirMediaButton::Glyph::Play, this);
    play->setObjectName(QStringLiteral("videoPlay"));
    time = new QLabel(this);
    time->setObjectName(QStringLiteral("videoTime"));
    time->setTextFormat(Qt::PlainText);
    time->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Preferred);
    time->setAlignment(Qt::AlignCenter);
    place = new AirVideoSlider(this);
    place->setObjectName(QStringLiteral("videoPlace"));
    place->setStep(Seek::stepMs);
    place->setUnit(1000);
    place->setWords([](qint64 value, qint64 maximum) {
        return AirStrings::text(AirStrings::Text::VoicePositionOfLength)
            .arg(AirStrings::durationText(value / 1000), lengthText(maximum));
    });
    sound = new AirMediaButton(AirMediaButton::Glyph::Sound, this);
    sound->setObjectName(QStringLiteral("videoSound"));
    volume = new AirVideoSlider(this);
    volume->setObjectName(QStringLiteral("videoVolume"));
    volume->setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
    volume->setFixedWidth(volumeWidth);
    volume->setMaximum(Play::fullVolume);
    volume->setStep(Play::volumeStep);
    volume->setWords([](qint64 value, qint64) {
        return QStringLiteral("%1%").arg(AirStrings::appNumber(value));
    });
    more = new AirMediaButton(AirMediaButton::Glyph::More, this);
    more->setObjectName(QStringLiteral("videoMore"));

    row->addWidget(play);
    row->addWidget(time);
    row->addWidget(place, 1);
    row->addWidget(sound);
    row->addWidget(volume);
    row->addWidget(more);

    AirVideoPlayer& player = AirVideoPlayer::instance();
    connect(play, &QAbstractButton::clicked, this, [this] {
        AirVideoPlayer::instance().toggle();
        emit touched();
    });
    connect(place, &AirVideoSlider::taken, this, [this](qint64) {
        AirVideoPlayer::instance().hold();
        emit touched();
    });
    connect(place, &AirVideoSlider::dragged, this, [this](qint64 ms) {
        AirVideoPlayer::instance().scrub(ms);
        emit touched();
    });
    connect(place, &AirVideoSlider::letGo, this, [this](qint64 ms) {
        AirVideoPlayer::instance().release(ms);
        emit touched();
    });
    connect(place, &AirVideoSlider::stepped, this, [this](qint64 ms) {
        AirVideoPlayer::instance().seek(ms);
        emit touched();
    });
    connect(sound, &QAbstractButton::clicked, this, [this] {
        AirVideoPlayer& now = AirVideoPlayer::instance();
        if (now.isMuted() || now.volume() == 0) {
            // Back to a volume that is heard.
            now.setMuted(false);
            if (now.volume() == 0) {
                now.setVolume(Play::fullVolume / 2);
            }
        } else {
            now.setMuted(true);
        }
        emit touched();
    });
    const auto toVolume = [this](qint64 value) {
        AirVideoPlayer& now = AirVideoPlayer::instance();
        // A volume chosen is meant to be heard.
        now.setMuted(false);
        now.setVolume(static_cast<int>(value));
        emit touched();
    };
    connect(volume, &AirVideoSlider::dragged, this, toVolume);
    connect(volume, &AirVideoSlider::letGo, this, toVolume);
    connect(volume, &AirVideoSlider::stepped, this, toVolume);
    connect(more, &QAbstractButton::clicked, this, [this] {
        const QPoint corner = layoutDirection() == Qt::RightToLeft ? more->rect().bottomLeft()
                                                                    : more->rect().bottomRight();
        emit moreRequested(more->mapToGlobal(corner));
        emit touched();
    });
    connect(&player, &AirVideoPlayer::changed, this, &AirVideoControls::refresh);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirVideoControls::restyle);
    restyle();
    retranslate();
    refresh();
}

void AirVideoControls::follow(const QString& path)
{
    followed = path;
    refresh();
}

QString AirVideoControls::path() const
{
    return followed;
}

AirVideoSlider* AirVideoControls::placeBar() const
{
    return place;
}

AirVideoSlider* AirVideoControls::volumeBar() const
{
    return volume;
}

AirMediaButton* AirVideoControls::playButton() const
{
    return play;
}

AirMediaButton* AirVideoControls::soundButton() const
{
    return sound;
}

AirMediaButton* AirVideoControls::moreButton() const
{
    return more;
}

QString AirVideoControls::timeText() const
{
    return time->text();
}

bool AirVideoControls::inUse() const
{
    if (place->isHeld() || volume->isHeld() || underMouse()) {
        return true;
    }
    const QWidget* const focus = focusWidget();
    return focus && isAncestorOf(focus) && focus->hasFocus();
}

void AirVideoControls::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    painter.setPen(Qt::NoPen);
    painter.setBrush(air().color(Color::MediaShade));
    const QRectF plate(rect());
    const qreal round = plate.height() / 2.0;
    painter.drawRoundedRect(plate, round, round);
}

void AirVideoControls::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LanguageChange) {
        retranslate();
        refresh();
    }
    QWidget::changeEvent(event);
}

void AirVideoControls::restyle()
{
    time->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(time, air().color(Color::FixedWhite));
    update();
}

void AirVideoControls::retranslate()
{
    more->setText(AirStrings::text(AirStrings::Text::VideoMore));
    more->setToolTip(more->text());
    place->setAccessibleName(AirStrings::text(AirStrings::Text::VideoPosition));
    volume->setAccessibleName(AirStrings::text(AirStrings::Text::VideoVolume));
    volume->setToolTip(volume->accessibleName());
}

void AirVideoControls::refresh()
{
    const AirVideoPlayer& player = AirVideoPlayer::instance();
    const bool ours = !followed.isEmpty() && player.path() == followed;
    const bool playing = ours && player.isPlaying();
    play->setGlyph(playing ? AirMediaButton::Glyph::Pause : AirMediaButton::Glyph::Play);
    play->setText(AirStrings::text(playing ? AirStrings::Text::VideoPause : AirStrings::Text::VideoPlay));
    play->setToolTip(play->text());
    const qint64 length = ours ? player.lengthMs() : -1;
    const qint64 position = ours ? player.positionMs() : 0;
    place->setMaximum(length);
    place->setValue(position);
    const QString words = QStringLiteral("%1 / %2").arg(AirStrings::durationText(position / 1000),
                                                         lengthText(length));
    if (time->text() != words) {
        time->setText(words);
    }
    // As wide as the widest it says for this length, so the bar never moves while it plays.
    const QString widest = QStringLiteral("%1 / %2").arg(lengthText(length), lengthText(length));
    time->setMinimumWidth(QFontMetrics(time->font()).horizontalAdvance(widest) + Space::s4);
    const bool silent = player.isMuted() || player.volume() == 0;
    sound->setGlyph(silent ? AirMediaButton::Glyph::Muted : AirMediaButton::Glyph::Sound);
    sound->setText(AirStrings::text(silent ? AirStrings::Text::VideoUnmute : AirStrings::Text::VideoMute));
    sound->setToolTip(sound->text());
    // The volume stays where it is while muted: Unmute and Up go back to it.
    volume->setValue(player.volume());
    const bool usable = ours && player.isReady();
    place->setEnabled(usable);
    play->setEnabled(usable || (ours && !player.hasFailed()));
    // A video without a sound this build plays has nothing to make louder.
    const bool heard = usable && player.hasSound();
    sound->setVisible(heard);
    volume->setVisible(heard);
}
