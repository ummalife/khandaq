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

#include "aircomposer.h"

#include "src/model/air/airmedia.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airwraplabel.h"

#include <QAction>
#include <QApplication>
#include <QContextMenuEvent>
#include <QEvent>
#include <QGraphicsOpacityEffect>
#include <QGridLayout>
#include <QHBoxLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QMenu>
#include <QMouseEvent>
#include <QPainter>
#include <QTextEdit>
#include <QTimer>
#include <QVBoxLayout>
#include <QVariantAnimation>

#include <algorithm>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;
namespace Motion = AirTokens::Motion;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;
namespace Stroke = AirTokens::Stroke;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

/** KHANDAQ (task 26): how long the button lights up after a click switched it. */
constexpr int switchFlashMs = 600;
/** The red dot of a video message being recorded (docs/VIDEO-MESSAGES.md section 1). */
constexpr qreal recordingDot = 8;

/**
 * KHANDAQ (task 26): Stop of a video message recorded hands-free: a rounded square drawn with the
 * weight of the line icons, as on Android; the button of the row otherwise as AirIconButton.
 */
class StopButton : public QAbstractButton
{
public:
    explicit StopButton(QWidget* parent)
        : QAbstractButton(parent)
    {
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::TabFocus);
        setSizePolicy(QSizePolicy::Fixed, QSizePolicy::Fixed);
        setAttribute(Qt::WA_Hover);
    }
    QSize sizeHint() const override
    {
        return QSize(Size::control, Size::control);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        if (isDown()) {
            AirPaint::box(painter, QRectF(rect()), Radius::control, air().color(Color::Selected),
                          QColor());
        } else if (underMouse()) {
            AirPaint::box(painter, QRectF(rect()), Radius::control, air().color(Color::Sunken),
                          QColor());
        }
        const qreal side = Size::icon * 0.6;
        const QRectF square(QRectF(rect()).center() - QPointF(side / 2, side / 2), QSizeF(side, side));
        QPen pen(isEnabled() ? air().color(Color::Ink) : air().color(Color::Ink3), Stroke::icon);
        pen.setJoinStyle(Qt::RoundJoin);
        painter.setPen(pen);
        painter.setBrush(Qt::NoBrush);
        painter.drawRoundedRect(square, side / 4, side / 4);
    }
};

/**
 * KHANDAQ (task 26): above the button while it is held: an arrow up and the lock, on a raised
 * pill, saying that sliding up records hands-free.
 */
class LockHint : public QLabel
{
public:
    explicit LockHint(QWidget* parent)
        : QLabel(parent)
    {
        setObjectName(QStringLiteral("composerLockHint"));
        setAttribute(Qt::WA_TransparentForMouseEvents);
        setFixedSize(Size::control, Size::control * 2);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF pill = QRectF(rect()).adjusted(1, 1, -1, -1);
        AirPaint::box(painter, pill, pill.width() / 2, air().color(Color::Raised),
                      air().color(Color::Line));
        const qreal dpr = devicePixelRatioF();
        const QPixmap lock = air().icon(QStringLiteral("lock"), air().color(Color::Ink2),
                                        Size::iconSmall, dpr);
        const QPixmap up = air().icon(QStringLiteral("arrow-up"), air().color(Color::Ink3),
                                      Size::iconSmall, dpr);
        const QSizeF glyph = QSizeF(lock.size()) / dpr;
        const qreal x = (width() - glyph.width()) / 2;
        painter.drawPixmap(QRectF(QPointF(x, height() / 4.0 - glyph.height() / 2), glyph), lock,
                           QRectF(lock.rect()));
        painter.drawPixmap(QRectF(QPointF(x, height() * 3 / 4.0 - glyph.height() / 2), glyph), up,
                           QRectF(up.rect()));
    }
};

/** kq-readonly: the sunken ground with the field's radius, under the eye, the words and the button. */
class ReadOnlyGround : public QWidget
{
public:
    explicit ReadOnlyGround(QWidget* parent)
        : QWidget(parent)
    {
        AirPaint::followTheme(this);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        AirPaint::box(painter, QRectF(rect()), Radius::field, air().color(Color::Sunken), QColor());
    }
};
} // namespace

AirComposer::AirComposer(QTextEdit* field_, QWidget* parent)
    : QWidget(parent)
    , field{field_}
{
    // A toast stands above the composer it finds by this name (AirToast::place).
    setObjectName(QStringLiteral("airComposer"));
    setSizePolicy(QSizePolicy::Preferred, QSizePolicy::Maximum);

    auto* const outer = new QVBoxLayout(this);
    outer->setContentsMargins(Space::s16, Space::s4, Space::s16, Space::s12);
    outer->setSpacing(0);
    writing = new QWidget(this);
    column = new QVBoxLayout(writing);
    column->setContentsMargins(0, 0, 0, 0);
    column->setSpacing(Space::s6);
    outer->addWidget(writing);

    // kq-compose: 4 px inside the frame, 6 between the paperclip, the field and "Send".
    frame = new QWidget(writing);
    auto* const row = new QHBoxLayout(frame);
    row->setContentsMargins(Space::s4, Space::s4, Space::s4, Space::s4);
    row->setSpacing(Space::s6);
    attach = new AirIconButton(QStringLiteral("paperclip"), frame);
    attach->setObjectName(QStringLiteral("composerAttach"));
    // KHANDAQ (0.2.60): the emoji, at the end of the field, as in the phone apps, then the
    // microphone of the voice notes. While a note is recorded the cross stands where the paperclip
    // was and the note's bar where the field was.
    emoji = new AirIconButton(QStringLiteral("smile"), frame);
    emoji->setObjectName(QStringLiteral("composerEmoji"));
    voice = new AirIconButton(QStringLiteral("mic"), frame);
    voice->setObjectName(QStringLiteral("composerVoice"));
    cancelVoice = new AirIconButton(QStringLiteral("x"), frame);
    cancelVoice->setObjectName(QStringLiteral("composerVoiceCancel"));
    cancelVoice->hide();
    // KHANDAQ (beta feedback 2026-11-22): the pause of the note, where the microphone was.
    pauseVoice = new AirPlayButton(frame);
    pauseVoice->setObjectName(QStringLiteral("composerVoicePause"));
    pauseVoice->hide();
    // KHANDAQ (task 26): Stop of a video message recorded hands-free, where the pause of a note is.
    stopCircle = new StopButton(frame);
    stopCircle->setObjectName(QStringLiteral("composerCircleStop"));
    stopCircle->hide();
    recording = new QWidget(frame);
    recording->setObjectName(QStringLiteral("composerRecording"));
    recording->setFocusPolicy(Qt::NoFocus);
    auto* const recordingColumn = new QVBoxLayout(recording);
    recordingColumn->setContentsMargins(Space::s6, 0, Space::s6, 0);
    recordingColumn->setSpacing(Space::s6);
    auto* const recordingTop = new QHBoxLayout();
    recordingTop->setContentsMargins(0, 0, 0, 0);
    recordingTop->setSpacing(Space::s8);
    recordingIcon = new QLabel(recording);
    recordingIcon->setFixedSize(Size::iconSmall, Size::iconSmall);
    recordingTitle = new QLabel(recording);
    recordingTitle->setTextFormat(Qt::PlainText);
    recordingTime = new QLabel(recording);
    recordingTime->setObjectName(QStringLiteral("composerRecordingTime"));
    recordingTime->setTextFormat(Qt::PlainText);
    recordingTop->addWidget(recordingIcon, 0, Qt::AlignVCenter);
    recordingTop->addWidget(recordingTitle, 1, Qt::AlignVCenter);
    recordingTop->addWidget(recordingTime, 0, Qt::AlignVCenter);
    recordingBar = new AirProgressBar(recording);
    recordingBar->setObjectName(QStringLiteral("composerRecordingBar"));
    recordingColumn->addLayout(recordingTop);
    recordingColumn->addWidget(recordingBar);
    recording->hide();
    send = new AirButton(AirButton::Kind::Ink, frame);
    send->setObjectName(QStringLiteral("composerSend"));
    field->setParent(frame);
    field->setFrameStyle(QFrame::NoFrame);
    field->installEventFilter(this);
    row->addWidget(cancelVoice, 0, Qt::AlignBottom);
    row->addWidget(attach, 0, Qt::AlignBottom);
    row->addWidget(field, 1, Qt::AlignBottom);
    row->addWidget(recording, 1, Qt::AlignVCenter);
    row->addWidget(emoji, 0, Qt::AlignBottom);
    row->addWidget(voice, 0, Qt::AlignBottom);
    row->addWidget(pauseVoice, 0, Qt::AlignBottom);
    row->addWidget(stopCircle, 0, Qt::AlignBottom);
    row->addWidget(send, 0, Qt::AlignBottom);
    column->addWidget(frame);
    // The field joins the frame after the buttons were made, so Tab would reach Send before it:
    // the order is the one the row shows.
    QWidget::setTabOrder(cancelVoice, attach);
    QWidget::setTabOrder(attach, field);
    QWidget::setTabOrder(field, emoji);
    QWidget::setTabOrder(emoji, voice);
    QWidget::setTabOrder(voice, pauseVoice);
    QWidget::setTabOrder(pauseVoice, stopCircle);
    QWidget::setTabOrder(stopCircle, send);

    hintLine = new QWidget(writing);
    auto* const hintRow = new QHBoxLayout(hintLine);
    hintRow->setContentsMargins(0, 0, 0, 0);
    hintRow->setSpacing(Space::s8);
    dot = new QWidget(hintLine);
    dot->setFixedSize(Size::dot, Size::dot);
    // KHANDAQ (inbox #80): the line names the person in full, so a long name, or a long
    // translation, goes on to the next line, as on the phones, rather than widening the window or
    // cutting off the words after the name; a name without spaces too long for the line breaks
    // inside, which a wrapped QLabel would keep whole. It still asks for one line at least.
    hint = new AirWrapLabel(hintLine);
    hint->setObjectName(QStringLiteral("composerHint"));
    auto* const effect = new QGraphicsOpacityEffect(hint);
    effect->setOpacity(1.0);
    hint->setGraphicsEffect(effect);
    counter = new QLabel(hintLine);
    counter->setTextFormat(Qt::PlainText);
    counter->hide();
    hintRow->addWidget(dot, 0, Qt::AlignVCenter);
    hintRow->addWidget(hint, 1);
    hintRow->addWidget(counter, 0);
    column->addWidget(hintLine);

    // kq-readonly: the eye, then the words with the button under them, 10 px down and 12 across;
    // a button that waits says why 6 px under it (kq-why).
    readOnlyBar = new ReadOnlyGround(this);
    readOnlyBar->setObjectName(QStringLiteral("composerReadOnly"));
    auto* const readOnlyGrid = new QGridLayout(readOnlyBar);
    readOnlyGrid->setContentsMargins(Space::s16, Space::s12, Space::s16, Space::s12);
    readOnlyGrid->setHorizontalSpacing(Space::s12);
    readOnlyGrid->setVerticalSpacing(Space::s10);
    readOnlyIcon = new QLabel(readOnlyBar);
    readOnlyIcon->setFixedSize(Size::icon, Size::icon);
    readOnlyText = new QLabel(readOnlyBar);
    readOnlyText->setTextFormat(Qt::PlainText);
    readOnlyText->setWordWrap(true);
    readOnlyButton = new AirButton(AirButton::Kind::Plain, readOnlyBar);
    readOnlyButton->setObjectName(QStringLiteral("composerReadOnlyAction"));
    readOnlyWhy = new QLabel(readOnlyBar);
    readOnlyWhy->setObjectName(QStringLiteral("composerReadOnlyWhy"));
    readOnlyWhy->setTextFormat(Qt::PlainText);
    readOnlyWhy->setWordWrap(true);
    readOnlyWhy->hide();
    auto* const askColumn = new QVBoxLayout();
    askColumn->setContentsMargins(0, 0, 0, 0);
    askColumn->setSpacing(Space::s6);
    askColumn->addWidget(readOnlyButton, 0, Qt::AlignLeading);
    askColumn->addWidget(readOnlyWhy);
    readOnlyGrid->addWidget(readOnlyIcon, 0, 0, Qt::AlignTop);
    readOnlyGrid->addWidget(readOnlyText, 0, 1);
    readOnlyGrid->addLayout(askColumn, 1, 1);
    readOnlyGrid->setColumnStretch(1, 1);
    outer->addWidget(readOnlyBar);
    readOnlyBar->hide();

    connect(readOnlyButton, &AirButton::clicked, this, &AirComposer::readOnlyActionRequested);
    // While a note is recorded, Send is for the note: the text in the field waits.
    connect(send, &AirButton::clicked, this, [this] {
        if (isRecording()) {
            emit voiceSendRequested();
        } else {
            emit sendRequested();
        }
    });
    // KHANDAQ (task 26): the mouse on the button is the gesture of the phones (filterRecordButton);
    // a key, a screen reader or click() records hands-free at once.
    connect(voice, &AirIconButton::clicked, this, &AirComposer::voiceRequested);
    voice->installEventFilter(this);
    holdTimer = new QTimer(this);
    holdTimer->setSingleShot(true);
    holdTimer->setInterval(AirRecordGesture::tapMs);
    connect(holdTimer, &QTimer::timeout, this, [this] { act(gesture.held()); });
    connect(stopCircle, &QAbstractButton::clicked, this, &AirComposer::circleStopRequested);
    connect(cancelVoice, &AirIconButton::clicked, this, &AirComposer::voiceCancelRequested);
    connect(pauseVoice, &AirPlayButton::clicked, this,
            [this] { emit voicePauseRequested(!recordingPaused); });
    connect(attach, &AirIconButton::clicked, this,
            [this] { emit attachRequested(attach->mapToGlobal(QPoint(0, attach->height()))); });
    connect(emoji, &AirIconButton::clicked, this,
            [this] { emit emojiRequested(emoji->mapToGlobal(QPoint(emoji->width() / 2, 0))); });
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirComposer::restyle);
    restyle();
    setHint(QString(), Air::ComposeHint::Dot::None);
}

void AirComposer::setAttachVisible(bool visible)
{
    attachShown = visible;
    attach->setVisible(visible && !isRecording());
}

void AirComposer::setEmojiVisible(bool visible)
{
    emojiShown = visible;
    emoji->setVisible(visible && !isRecording());
}

void AirComposer::setVoiceVisible(bool visible)
{
    voiceShown = visible;
    voice->setVisible(visible && !isRecording());
}

void AirComposer::setRecording(bool on)
{
    setRecordingStage(on ? RecordingStage::Locked : RecordingStage::None);
}

void AirComposer::setRecordingStage(RecordingStage stage_)
{
    if (stage == stage_) {
        return;
    }
    const RecordingStage before = stage;
    stage = stage_;
    const bool on = stage != RecordingStage::None;
    const bool held = stage == RecordingStage::Held;
    const bool locked = stage == RecordingStage::Locked;
    const bool circle = kind == RecordKind::Circle;
    const bool hadFocus = frame->isAncestorOf(QApplication::focusWidget());
    recording->setVisible(on);
    // Held, the button stays under the pointer, which it holds; the rest waits for the lock.
    cancelVoice->setVisible(on && !held);
    pauseVoice->setVisible(locked && !circle);
    stopCircle->setVisible(locked && circle);
    send->setVisible(!on || (locked && !circle) || stage == RecordingStage::Preview);
    recordingBar->setVisible(stage != RecordingStage::Preview);
    if (before == RecordingStage::None || stage == RecordingStage::None) {
        setRecordingPaused(false);
    }
    field->setVisible(!on);
    attach->setVisible(attachShown && !on);
    emoji->setVisible(emojiShown && !on);
    voice->setVisible(voiceShown && (!on || held));
    voice->setCheckable(held);
    voice->setChecked(held);
    if (!held) {
        gesture.reset();
        holdTimer->stop();
    }
    if (before == RecordingStage::None && on) {
        setRecordingTime(0, 0);
    }
    if (locked && circle) {
        // Enter stops the circle and Esc drops it from Stop (keyPressEvent).
        stopCircle->setFocus(Qt::OtherFocusReason);
    } else if (locked || stage == RecordingStage::Preview) {
        // Enter sends and Esc cancels from Send (keyPressEvent).
        send->setFocus(Qt::OtherFocusReason);
    } else if (!on && hadFocus) {
        field->setFocus(Qt::OtherFocusReason);
    }
    placeLockHint();
    restyle();
    emit recordingStageChanged();
}

AirComposer::RecordingStage AirComposer::recordingStage() const
{
    return stage;
}

bool AirComposer::isRecording() const
{
    return stage != RecordingStage::None;
}

void AirComposer::setRecordKind(RecordKind kind_, bool animate)
{
    if (kind_ == RecordKind::Circle && !circleOffered) {
        kind_ = RecordKind::Voice;
    }
    if (kind == kind_) {
        return;
    }
    kind = kind_;
    restyle();
    if (animate && !voice->isCheckable()) {
        // A click switched it: the button lights up a moment, so a voice note's user sees that the
        // click did something else than before. A colour, not a movement: so with reduced motion.
        voice->setCheckable(true);
        voice->setChecked(true);
        QTimer::singleShot(switchFlashMs, voice, [this] {
            if (stage != RecordingStage::Held) {
                voice->setChecked(false);
                voice->setCheckable(false);
            }
        });
    }
}

AirComposer::RecordKind AirComposer::recordKind() const
{
    return kind;
}

void AirComposer::setCircleOffered(bool offered)
{
    circleOffered = offered;
    if (!offered && kind == RecordKind::Circle) {
        setRecordKind(RecordKind::Voice);
    }
    restyle();
}

bool AirComposer::isCircleOffered() const
{
    return circleOffered;
}

void AirComposer::act(AirRecordGesture::Step step)
{
    switch (step) {
    case AirRecordGesture::Step::None:
        return;
    case AirRecordGesture::Step::Switch:
        // Where no circle can go (Saved Messages keeps no file id) there is nothing to switch: a
        // click records a voice note hands-free, as before, as on iOS.
        if (circleOffered) {
            emit recordSwitchRequested();
        } else {
            emit voiceRequested();
        }
        return;
    case AirRecordGesture::Step::Hold:
        emit recordHoldStarted();
        return;
    case AirRecordGesture::Step::Lock:
        emit recordHoldLocked();
        return;
    case AirRecordGesture::Step::Cancel:
        emit voiceCancelRequested();
        return;
    case AirRecordGesture::Step::Release:
        emit recordHoldReleased();
        return;
    }
}

bool AirComposer::filterRecordButton(QEvent* event)
{
    switch (event->type()) {
    case QEvent::MouseButtonPress:
    case QEvent::MouseButtonDblClick: {
        const auto* const mouse = static_cast<QMouseEvent*>(event);
        if (mouse->button() != Qt::LeftButton) {
            return false;
        }
        gesture.press(mouse->pos());
        holdTimer->start();
        return true;
    }
    case QEvent::MouseMove: {
        const auto* const mouse = static_cast<QMouseEvent*>(event);
        act(gesture.move(mouse->pos(), layoutDirection() == Qt::RightToLeft));
        return true;
    }
    case QEvent::MouseButtonRelease: {
        const auto* const mouse = static_cast<QMouseEvent*>(event);
        if (mouse->button() != Qt::LeftButton) {
            return false;
        }
        holdTimer->stop();
        act(gesture.release());
        return true;
    }
    case QEvent::KeyPress: {
        const auto* const key = static_cast<QKeyEvent*>(event);
        if (key->key() == Qt::Key_Return || key->key() == Qt::Key_Enter) {
            // As Space: a recording hands-free at once.
            voice->click();
            return true;
        }
        return false;
    }
    case QEvent::ContextMenu: {
        if (!circleOffered || isRecording()) {
            return true;
        }
        const auto* const asked = static_cast<QContextMenuEvent*>(event);
        auto* const menu = new QMenu(voice);
        menu->setObjectName(QStringLiteral("composerRecordMenu"));
        menu->setAttribute(Qt::WA_DeleteOnClose);
        QAction* const switching = menu->addAction(AirStrings::text(
            kind == RecordKind::Voice ? Text::RecordSwitchToVideo : Text::RecordSwitchToVoice));
        connect(switching, &QAction::triggered, this, &AirComposer::recordSwitchRequested);
        menu->popup(asked->globalPos());
        return true;
    }
    case QEvent::Hide:
        gesture.reset();
        holdTimer->stop();
        return false;
    default:
        return false;
    }
}

void AirComposer::placeLockHint()
{
    const bool shown = stage == RecordingStage::Held && voice->isVisible();
    if (!shown) {
        if (lockHint) {
            lockHint->hide();
        }
        return;
    }
    QWidget* const top = window();
    if (!lockHint) {
        lockHint = new LockHint(top);
    }
    if (lockHint->parentWidget() != top) {
        lockHint->setParent(top);
    }
    const QPoint corner = voice->mapTo(top, QPoint(0, 0));
    lockHint->move(corner.x() + (voice->width() - lockHint->width()) / 2,
                   corner.y() - lockHint->height() - Space::s8);
    lockHint->show();
    lockHint->raise();
}

void AirComposer::setRecordingTime(qint64 ms, double share)
{
    recordedMs = std::max<qint64>(0, ms);
    recordingTime->setText(AirStrings::durationText(recordedMs / 1000));
    recordingBar->setProgress(std::min(1.0, std::max(0.0, share)));
    recording->setAccessibleName(recordingTitle->text() + QStringLiteral(", ")
                                 + recordingTime->text());
}

void AirComposer::setRecordingPaused(bool paused, bool pausable)
{
    pauseVoice->setEnabled(pausable);
    // Two bars while the note records, as while a note plays; the triangle lets it go on.
    pauseVoice->setPlaying(!paused);
    if (recordingPaused != paused) {
        recordingPaused = paused;
        restyle();
    }
}

void AirComposer::setAttachNote(const QString& note)
{
    attachNote = note;
    restyle();
}

void AirComposer::setHint(const QString& text, Air::ComposeHint::Dot dot_)
{
    const bool changed = hint->text() != text || dotKind != dot_;
    dotKind = dot_;
    dot->setVisible(!text.isEmpty() && dotKind != Air::ComposeHint::Dot::None);
    hint->setText(text);
    keepHintHeight();
    update();
    if (!changed || !isVisible() || text.isEmpty()) {
        return;
    }
    // A change of reach cross-fades the line in place.
    auto* const effect = qobject_cast<QGraphicsOpacityEffect*>(hint->graphicsEffect());
    if (!effect) {
        return;
    }
    if (fade) {
        fade->stop();
    }
    auto* const animation = new QVariantAnimation(this);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    animation->setDuration(air().duration(Motion::state));
    connect(animation, &QVariantAnimation::valueChanged, effect,
            [effect](const QVariant& value) { effect->setOpacity(value.toReal()); });
    connect(animation, &QVariantAnimation::finished, effect, [effect] { effect->setOpacity(1.0); });
    fade = animation;
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

void AirComposer::keepHintHeight()
{
    // The line keeps its height while empty, so the field does not jump when it comes back. A
    // least height set on a label also lets a squeezed window cut its words to that height, and
    // Arabic words stand taller than the caption's line: they keep the height they need.
    hint->setMinimumHeight(
        std::max(air().lineHeight(TextRole::Caption), hint->minimumSizeHint().height()));
}

void AirComposer::setCounter(const QString& text)
{
    counter->setText(text);
    counter->setVisible(!text.isEmpty());
}

void AirComposer::addAbove(QWidget* widget)
{
    column->insertWidget(column->indexOf(frame), widget);
}

void AirComposer::setReadOnly(const QString& text, const QString& action, const QString& unavailable)
{
    const bool readOnly = !text.isEmpty();
    readOnlyText->setText(text);
    readOnlyButton->setText(action);
    readOnlyButton->setVisible(readOnly && !action.isEmpty());
    readOnlyButton->setEnabled(unavailable.isEmpty());
    readOnlyButton->setToolTip(unavailable);
    readOnlyButton->setAccessibleDescription(unavailable);
    readOnlyWhy->setText(unavailable);
    readOnlyWhy->setVisible(readOnlyButton->isVisibleTo(readOnlyBar) && !unavailable.isEmpty());
    readOnlyBar->setAccessibleName(text);
    if (readOnly == !readOnlyBar->isHidden()) {
        return;
    }
    // The bar stands where the field was; what sits above the field (a quote) goes with it.
    const bool hadFocus = field->hasFocus();
    writing->setVisible(!readOnly);
    readOnlyBar->setVisible(readOnly);
    if (readOnly && hadFocus && readOnlyButton->isVisible() && readOnlyButton->isEnabled()) {
        readOnlyButton->setFocus(Qt::OtherFocusReason);
    }
    update();
}

bool AirComposer::isReadOnly() const
{
    return !readOnlyText->text().isEmpty();
}

void AirComposer::setSendBlocked(bool blocked)
{
    send->setEnabled(!blocked);
}

void AirComposer::setSaving(bool saving_)
{
    if (saving == saving_) {
        return;
    }
    saving = saving_;
    restyle();
}

void AirComposer::restyle()
{
    send->setText(AirStrings::text(saving ? Text::ComposeSave : Text::ComposeSend));
    const QString attachName = AirStrings::text(Text::ComposeAttach);
    attach->setToolTip(attachNote.isEmpty() ? attachName : attachName + QLatin1Char('\n') + attachNote);
    attach->setAccessibleName(attachName);
    attach->setAccessibleDescription(attachNote);
    const QString emojiName = AirStrings::text(Text::ComposeEmoji);
    emoji->setToolTip(emojiName);
    emoji->setAccessibleName(emojiName);
    // KHANDAQ (task 26): the button names what it records; its tooltip says too what a click and
    // a hold do, and its description the switch (the menu's action) for a screen reader.
    const bool circle = kind == RecordKind::Circle;
    voice->setIconName(circle ? QStringLiteral("video") : QStringLiteral("mic"));
    const QString voiceName = AirStrings::text(circle ? Text::RecordVideo : Text::ComposeVoice);
    voice->setToolTip(circleOffered ? voiceName + QLatin1Char('\n')
                                          + AirStrings::text(Text::RecordButtonHint)
                                    : voiceName);
    voice->setAccessibleName(voiceName);
    voice->setAccessibleDescription(
        circleOffered ? AirStrings::text(circle ? Text::RecordSwitchToVoice : Text::RecordSwitchToVideo)
                      : QString());
    const QString cancelName =
        AirStrings::text(!circle                               ? Text::ComposeVoiceCancel
                         : stage == RecordingStage::Preview ? Text::CircleDelete
                                                            : Text::CircleCancel);
    cancelVoice->setIconName(circle ? QStringLiteral("trash") : QStringLiteral("x"));
    cancelVoice->setToolTip(cancelName);
    cancelVoice->setAccessibleName(cancelName);
    const QString stopName = AirStrings::text(Text::CircleStop);
    stopCircle->setToolTip(stopName);
    stopCircle->setAccessibleName(stopName);
    // A voice note's play button draws no words: they are its name and its tooltip.
    const QString pauseName =
        AirStrings::text(recordingPaused ? Text::ComposeVoiceResume : Text::ComposeVoicePause);
    pauseVoice->setText(pauseName);
    pauseVoice->setToolTip(pauseName);
    pauseVoice->setAccessibleName(pauseName);
    recordingTitle->setText(AirStrings::text(
        stage == RecordingStage::Held ? Text::RecordSlideToCancel
        : circle                      ? Text::VideoMessage
        : recordingPaused             ? Text::ComposeRecordingPaused
                                      : Text::ComposeRecording));
    recordingTitle->setFont(air().font(TextRole::Label));
    AirPaint::textColor(recordingTitle, air().color(Color::Ink));
    recordingTime->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(recordingTime, air().color(Color::Ink2));
    if (circle && stage == RecordingStage::Preview) {
        // Recorded, shown before it goes: no longer the dot of a recording.
        recordingIcon->setPixmap(air().icon(QStringLiteral("video"), air().color(Color::Ink2),
                                            Size::iconSmall, devicePixelRatioF()));
    } else if (circle) {
        // A video message records: the red dot of the row (it does not blink).
        const qreal dpr = devicePixelRatioF();
        QPixmap dotPicture(QSize(Size::iconSmall, Size::iconSmall) * dpr);
        dotPicture.setDevicePixelRatio(dpr);
        dotPicture.fill(Qt::transparent);
        QPainter painter(&dotPicture);
        painter.setRenderHint(QPainter::Antialiasing);
        painter.setPen(Qt::NoPen);
        painter.setBrush(air().color(Color::Danger));
        const qreal middle = Size::iconSmall / 2.0;
        painter.drawEllipse(QPointF(middle, middle), recordingDot / 2, recordingDot / 2);
        painter.end();
        recordingIcon->setPixmap(dotPicture);
    } else {
        recordingIcon->setPixmap(air().icon(QStringLiteral("mic"), air().color(Color::Ink2),
                                            Size::iconSmall, devicePixelRatioF()));
    }
    setRecordingTime(recordedMs, recordingBar->progress());
    for (QLabel* label : {hint, counter}) {
        label->setFont(air().font(TextRole::Caption));
        AirPaint::textColor(label, air().color(Color::Ink2));
    }
    keepHintHeight();
    readOnlyText->setFont(air().font(TextRole::Body));
    AirPaint::textColor(readOnlyText, air().color(Color::Ink2));
    readOnlyWhy->setFont(air().font(TextRole::Caption));
    AirPaint::textColor(readOnlyWhy, air().color(Color::Ink3));
    readOnlyIcon->setPixmap(air().icon(QStringLiteral("eye"), air().color(Color::Ink3), Size::icon,
                                       devicePixelRatioF()));
    QPalette palette = field->palette();
    palette.setColor(QPalette::Text, air().color(Color::Ink));
    palette.setColor(QPalette::PlaceholderText, air().color(Color::Ink3));
    palette.setColor(QPalette::Highlight, air().color(Color::Selected));
    palette.setColor(QPalette::HighlightedText, air().color(Color::Ink));
    field->setPalette(palette);
    update();
}

QRect AirComposer::frameRect() const
{
    return frame->geometry().translated(writing->pos());
}

void AirComposer::keyPressEvent(QKeyEvent* event)
{
    if (isRecording()) {
        switch (event->key()) {
        case Qt::Key_Escape:
            event->accept();
            emit voiceCancelRequested();
            return;
        case Qt::Key_Return:
        case Qt::Key_Enter:
            event->accept();
            if (stage == RecordingStage::Locked && kind == RecordKind::Circle) {
                // A circle recorded hands-free stops first and shows itself.
                emit circleStopRequested();
            } else if (stage != RecordingStage::Held && send->isEnabled()) {
                // As Send: not while it waits (a group where nobody would get the note).
                emit voiceSendRequested();
            }
            return;
        default:
            break;
        }
    }
    QWidget::keyPressEvent(event);
}

bool AirComposer::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == voice && filterRecordButton(event)) {
        return true;
    }
    if (watched == field && (event->type() == QEvent::FocusIn || event->type() == QEvent::FocusOut)) {
        update();
    }
    return QWidget::eventFilter(watched, event);
}

void AirComposer::paintEvent(QPaintEvent*)
{
    // While you may not write, the read-only bar stands where the field was: no frame under it,
    // whose edge would show around the bar's corners.
    if (writing->isHidden()) {
        return;
    }
    QPainter painter(this);
    painter.setRenderHint(QPainter::Antialiasing);
    // The frame turns ink while the field has the focus.
    const QColor border = field->hasFocus() ? air().color(Color::Ink) : air().color(Color::LineStrong);
    AirPaint::box(painter, frameRect(), Radius::field, air().color(Color::Surface), border);

    if (dot->isVisible()) {
        const QColor fill = dotKind == Air::ComposeHint::Dot::Transit ? air().color(Color::Transit)
                                                                      : air().color(Color::Ink3);
        painter.setPen(Qt::NoPen);
        painter.setBrush(fill);
        painter.drawEllipse(QRectF(dot->geometry().translated(writing->pos() + hintLine->pos())));
    }
}

constexpr int AirRecordGesture::tapMs;
constexpr int AirRecordGesture::slop;
constexpr int AirRecordGesture::lockDistance;
constexpr int AirRecordGesture::cancelDistance;

void AirRecordGesture::press(const QPoint& at)
{
    phase = Phase::Pressed;
    origin = at;
}

AirRecordGesture::Step AirRecordGesture::held()
{
    if (phase != Phase::Pressed) {
        return Step::None;
    }
    phase = Phase::Held;
    return Step::Hold;
}

AirRecordGesture::Step AirRecordGesture::move(const QPoint& at, bool rightToLeft)
{
    const QPoint moved = at - origin;
    if (phase == Phase::Pressed) {
        // Moved before the tap's time: no tap, a hold that already slides.
        if (moved.manhattanLength() < slop) {
            return Step::None;
        }
        phase = Phase::Held;
        return Step::Hold;
    }
    if (phase != Phase::Held) {
        return Step::None;
    }
    if (-moved.y() >= lockDistance) {
        phase = Phase::Done;
        return Step::Lock;
    }
    // Towards the start edge: the left in a left-to-right interface, the right in Arabic.
    const int towardsStart = rightToLeft ? moved.x() : -moved.x();
    if (towardsStart >= cancelDistance) {
        phase = Phase::Done;
        return Step::Cancel;
    }
    return Step::None;
}

AirRecordGesture::Step AirRecordGesture::release()
{
    const Phase was = phase;
    phase = Phase::Idle;
    switch (was) {
    case Phase::Pressed:
        return Step::Switch;
    case Phase::Held:
        return Step::Release;
    case Phase::Idle:
    case Phase::Done:
        break;
    }
    return Step::None;
}

void AirRecordGesture::reset()
{
    phase = Phase::Idle;
}

bool AirRecordGesture::isHeld() const
{
    return phase == Phase::Held;
}
