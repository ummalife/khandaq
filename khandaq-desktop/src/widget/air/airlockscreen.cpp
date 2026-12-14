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

#include "airlockscreen.h"

#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"
#include "src/persistence/lockerase.h"
#include "src/persistence/locksession.h"
#include "src/platform/systemappearance.h"
#include "src/widget/air/airlockflow.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"

#include <QAbstractButton>
#include <QAccessible>
#include <QBoxLayout>
#include <QEvent>
#include <QGridLayout>
#include <QKeyEvent>
#include <QLabel>
#include <QLineEdit>
#include <QPainter>
#include <QPointer>
#include <QVariantAnimation>

#include <algorithm>
#include <cmath>
#include <iterator>
#include <memory>

using AirStrings::Text;
using AirTokens::Color;
using AirTokens::TextRole;

namespace {
const AirStyle& air()
{
    return AirStyle::instance();
}

QString words(Text id)
{
    return AirStrings::text(id);
}

/** The lock's colours: the lock ground and light words on it, by the system's light or dark (7.1). */
QColor lockColor(Color role)
{
    const QRgb* const palette = SystemAppearance::prefersDark() ? AirTokens::darkColors : AirTokens::lightColors;
    return QColor::fromRgba(palette[static_cast<int>(role)]);
}

/** On the lock ground, dark in both, the words and the keys are those of the dark palette. */
QColor onLock(Color role)
{
    return QColor::fromRgba(AirTokens::darkColors[static_cast<int>(role)]);
}

/**
 * KHANDAQ (task 18): the column from the roomiest to the tightest, the first that fits the window taken: the side of a
 * key, the gap between the parts of the column and between the keys, and the margins the style gives the column and
 * the keypad (the roomiest is the lock as it always was). The least window of the app is 420 px high (widget.cpp
 * leastSingleHeight); the tightest fits the wordmark, a PIN, a call, the longest wait of every language and Forgot PIN
 * in it, its keys still 32 px across.
 *
 * KHANDAQ (12.12.2026): the last step lets the status take the width of the window instead of its column of 280 px,
 * so that the longest words wrap into fewer lines. Set in a wider face than the Mac's (DejaVu Sans, a Linux without
 * other faces), the Kyrgyz wait with the tries left took five lines at 280 px and squeezed the cells of the PIN to
 * nothing in a window of 720 x 420 during a call.
 */
struct ColumnStep
{
    int key;
    int gap;
    int keyGap;
    bool margins;
    bool wideStatus;
};
constexpr ColumnStep columnSteps[] = {
    {64, 16, 8, true, false},
    {56, 10, 6, false, false},
    {52, 8, 6, false, false},
    {44, 6, 4, false, false},
    {40, 4, 4, false, false},
    {40, 4, 4, false, true},
};
/** The column of the status, but in the last step. */
constexpr int statusColumn = 280;
constexpr int columnStepCount = static_cast<int>(sizeof columnSteps / sizeof columnSteps[0]);

/** The cells of a PIN: one ring per digit, filled for each one typed. */
class Cells final : public QWidget
{
public:
    Cells(int count_, QWidget* parent)
        : QWidget(parent)
        , count(count_)
    {
        setFocusPolicy(Qt::NoFocus);
    }

    void setFilled(int filled_)
    {
        filled = filled_;
        update();
    }

    QSize sizeHint() const override
    {
        return QSize(count * 28, 28);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QColor ink = onLock(Color::Ink);
        const int step = width() / std::max(count, 1);
        for (int i = 0; i < count; ++i) {
            const QRectF ring(i * step + step / 2 - 7, height() / 2 - 7, 14, 14);
            painter.setPen(QPen(ink, 1.5));
            painter.setBrush(i < filled ? ink : Qt::transparent);
            painter.drawEllipse(ring);
        }
    }

private:
    int count;
    int filled = 0;
};

/** A key of the keypad: a round plate with its digit, or the key that deletes one. */
class PadKey final : public QAbstractButton
{
public:
    PadKey(const QString& label, const QString& spoken, QWidget* parent)
        : QAbstractButton(parent)
    {
        setText(label);
        setAccessibleName(spoken);
        setFocusPolicy(Qt::NoFocus);
        setCursor(Qt::PointingHandCursor);
        setFont(air().font(TextRole::Display));
    }

    QSize sizeHint() const override
    {
        return QSize(64, 64);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF plate = QRectF(rect()).adjusted(4, 4, -4, -4);
        QColor fill = onLock(Color::MediaControl);
        if (isDown()) {
            fill.setAlphaF(std::min(1.0, fill.alphaF() * 2));
        }
        painter.setPen(Qt::NoPen);
        painter.setBrush(isEnabled() ? fill : Qt::transparent);
        painter.drawEllipse(plate);
        painter.setPen(onLock(isEnabled() ? Color::Ink : Color::Ink3));
        painter.drawText(rect(), Qt::AlignCenter, text());
    }
};

/** KHANDAQ (task 18, D4b): a button of the lock's call band, a pill in the lock's colours; danger in red. */
/**
 * KHANDAQ (task 18): Forgot PIN, the underlined words of a toast (AirButton::Kind::OnInk), which stand on ink. The lock
 * ground is ink on both sides, so they take the light side's words on ink: a dark side's are dark, and on the lock
 * ground they were not seen.
 */
class LockLink final : public AirButton
{
public:
    explicit LockLink(QWidget* parent)
        : AirButton(AirButton::Kind::OnInk, parent)
    {
    }

protected:
    void paintEvent(QPaintEvent* event) override
    {
        static const Air::Derive::Palette lightSide = [] {
            Air::Derive::Palette palette{};
            std::copy(std::begin(AirTokens::lightColors), std::end(AirTokens::lightColors), palette.begin());
            return palette;
        }();
        const AirStyle::Drawing drawing(&lightSide);
        AirButton::paintEvent(event);
    }
};

class LockPill final : public QAbstractButton
{
public:
    LockPill(const QString& name, bool danger_, QWidget* parent)
        : QAbstractButton(parent)
        , danger(danger_)
    {
        setObjectName(name);
        setFocusPolicy(Qt::StrongFocus);
        setCursor(Qt::PointingHandCursor);
        setFont(air().font(TextRole::Label));
    }

    QSize sizeHint() const override
    {
        const QFontMetrics metrics(font());
        return QSize(metrics.horizontalAdvance(text()) + 40, 40);
    }

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter painter(this);
        painter.setRenderHint(QPainter::Antialiasing);
        const QRectF plate = QRectF(rect()).adjusted(1, 1, -1, -1);
        QColor fill = onLock(danger ? Color::Danger : Color::MediaControl);
        if (isDown()) {
            fill.setAlphaF(std::min(1.0, fill.alphaF() * 1.6));
        }
        painter.setPen(hasFocus() ? QPen(onLock(Color::Ink), 2) : Qt::NoPen);
        painter.setBrush(fill);
        painter.drawRoundedRect(plate, plate.height() / 2, plate.height() / 2);
        painter.setPen(onLock(Color::Ink));
        painter.drawText(rect(), Qt::AlignCenter, text());
    }

private:
    bool danger = false;
};
} // namespace

/**
 * KHANDAQ (task 18, D4b; DESIGN-spaces.md 9.4): the call of the chat, on the lock screen, in the lock's colours: the
 * caller's name where the level shows it, what the call is at, and its buttons, which press those of the chat's band.
 * Nothing of the chat shows; the lock stays.
 */
class AirLockScreen::CallStrip final : public QWidget
{
public:
    explicit CallStrip(QWidget* parent)
        : QWidget(parent)
    {
        setObjectName(QStringLiteral("lockCall"));
        auto* const column = new QVBoxLayout(this);
        column->setContentsMargins(0, 0, 0, 0);
        column->setSpacing(8);
        caller = new QLabel(this);
        caller->setObjectName(QStringLiteral("lockCallCaller"));
        caller->setFont(air().font(TextRole::Heading));
        state = new QLabel(this);
        state->setObjectName(QStringLiteral("lockCallState"));
        state->setFont(air().font(TextRole::Body));
        for (QLabel* const label : {caller, state}) {
            label->setAlignment(Qt::AlignCenter);
            column->addWidget(label, 0, Qt::AlignHCenter);
        }
        paintWords();
        // KHANDAQ (task 18): the window's new theme clears every sheet under it (Widget::reloadTheme); its words
        // take the lock's colours again.
        connect(&AirStyle::instance(), &AirStyle::changed, this, [this] { paintWords(); });
        auto* const row = new QHBoxLayout();
        row->setSpacing(8);
        decline = new LockPill(QStringLiteral("lockCallDecline"), true, this);
        answer = new LockPill(QStringLiteral("lockCallAnswer"), false, this);
        microphone = new LockPill(QStringLiteral("lockCallMicrophone"), false, this);
        sound = new LockPill(QStringLiteral("lockCallSound"), false, this);
        end = new LockPill(QStringLiteral("lockCallEnd"), true, this);
        for (LockPill* const pill : {decline, answer, microphone, sound, end}) {
            row->addWidget(pill);
        }
        column->addLayout(row);
        connect(decline, &QAbstractButton::clicked, this, [this] {
            if (lead) {
                lead->decline();
            }
        });
        // A voice answer: the video of a call shows in its chat, behind the lock.
        connect(answer, &QAbstractButton::clicked, this, [this] {
            if (lead) {
                lead->answer(false);
            }
        });
        connect(microphone, &QAbstractButton::clicked, this, [this] {
            if (lead) {
                lead->toggleMicrophone();
            }
        });
        connect(sound, &QAbstractButton::clicked, this, [this] {
            if (lead) {
                lead->toggleSound();
            }
        });
        connect(end, &QAbstractButton::clicked, this, [this] {
            if (lead) {
                lead->end();
            }
        });
        hide();
    }

    /** Its words in the lock's colours, over the window's labels' ink (AirLockScreen::paintWords). */
    void paintWords()
    {
        for (QLabel* const label : {caller, state}) {
            AirPaint::textColor(label, onLock(Color::Ink));
        }
    }

    void follow(AirCallBand* next, bool showName_)
    {
        if (lead) {
            disconnect(lead, nullptr, this, nullptr);
        }
        lead = next;
        showName = showName_;
        if (lead) {
            connect(lead, &AirCallBand::changed, this, [this] { refresh(); });
            // The chat goes with its band: the call goes from the lock, its band no longer read.
            connect(lead, &QObject::destroyed, this, [this] {
                lead.clear();
                refresh();
            });
        }
        refresh();
    }

    void refresh()
    {
        using Phase = AirCallBand::Phase;
        const Phase phase = lead ? lead->phase() : Phase::None;
        // Waiting for the person to come online is no call yet: the lock does not carry it.
        const bool shown = phase == Phase::Incoming || phase == Phase::Outgoing || phase == Phase::Active;
        if (shown != isVisibleTo(parentWidget())) {
            setVisible(shown);
            // The column makes room for the call, or takes it back.
            if (auto* const screen = qobject_cast<AirLockScreen*>(parentWidget())) {
                screen->fitColumn();
            }
        }
        if (!shown) {
            return;
        }
        const AirCallBand& band = *lead;
        caller->setText(showName ? Names::isolate(band.personName()) : QString());
        caller->setVisible(showName && !band.personName().isEmpty());
        QString words;
        if (phase == Phase::Incoming) {
            words = AirStrings::text(Text::CallIncoming);
        } else if (phase == Phase::Outgoing) {
            words = AirStrings::text(Text::CallCalling);
        } else {
            Air::CallEntry entry;
            entry.seconds = band.elapsedSeconds();
            words = AirStrings::callEntryText(entry);
        }
        state->setText(words);
        setAccessibleName(caller->isVisible() ? caller->text() + QLatin1String(", ") + words : words);
        decline->setText(AirStrings::text(Text::CallDecline));
        answer->setText(AirStrings::text(Text::CallAnswer));
        microphone->setText(AirStrings::text(band.microphoneOff() ? Text::CallMicUnmute : Text::CallMicMute));
        sound->setText(AirStrings::text(band.soundOff() ? Text::CallSoundUnmute : Text::CallSoundMute));
        end->setText(AirStrings::text(Text::CallEnd));
        decline->setVisible(phase == Phase::Incoming);
        answer->setVisible(phase == Phase::Incoming);
        microphone->setVisible(phase == Phase::Active);
        sound->setVisible(phase == Phase::Active);
        end->setVisible(phase == Phase::Outgoing || phase == Phase::Active);
        for (LockPill* const pill : {decline, answer, microphone, sound, end}) {
            pill->setAccessibleName(pill->text());
            pill->updateGeometry();
        }
    }

private:
    QPointer<AirCallBand> lead;
    bool showName = true;
    QLabel* caller = nullptr;
    QLabel* state = nullptr;
    LockPill* decline = nullptr;
    LockPill* answer = nullptr;
    LockPill* microphone = nullptr;
    LockPill* sound = nullptr;
    LockPill* end = nullptr;
};

namespace {
QString minutesAndSeconds(qint64 seconds)
{
    const qint64 minutes = seconds / 60;
    const qint64 rest = seconds % 60;
    return AirStrings::appDigits(QStringLiteral("%1:%2").arg(minutes).arg(rest, 2, 10, QLatin1Char('0')));
}
} // namespace

AirLockScreen::AirLockScreen(QWidget* window, LockSession& session_, PasswordCheck profilePassword_)
    : QWidget(window)
    , session(session_)
    , profilePassword(std::move(profilePassword_))
{
    const LockVault::Format format = session.format();
    length = format == LockVault::Format::Password ? 0 : static_cast<int>(format);
    setFocusPolicy(Qt::StrongFocus);
    setAttribute(Qt::WA_OpaquePaintEvent);
    build();
    retranslate();
    if (window) {
        window->installEventFilter(this);
        setGeometry(window->rect());
    }
    waitTimer.setInterval(1000);
    connect(&waitTimer, &QTimer::timeout, this, &AirLockScreen::tick);
    connect(&session, &LockSession::opened, this, [this](int slot, bool recovery) {
        clearInput();
        setTakesInput(true);
        // KHANDAQ (task 18, D3): opened without the PIN, by a recovery key or the profile's password (11).
        const bool withoutPin = recovery || byProfilePassword;
        byProfilePassword = false;
        emit unlocked(slot, withoutPin);
    });
    connect(&session, &LockSession::wrong, this, &AirLockScreen::showWrong);
    connect(&session, &LockSession::refused, this, [this](qint64 wait) {
        clearInput();
        startWait(wait);
    });
    // KHANDAQ (DESIGN-spaces.md 5.5): the binding gave no answer: not a wrong PIN, nothing counted; Forgot PIN, below,
    // takes the recovery key, which needs no binding.
    connect(&session, &LockSession::unbound, this, [this] {
        clearInput();
        setTakesInput(true);
        say(words(Text::LockUnbound), true);
    });
    connect(&session, &LockSession::eraseDue, this, &AirLockScreen::eraseDue);
}

AirLockScreen::~AirLockScreen()
{
    typed.fill(QChar(0));
}

void AirLockScreen::build()
{
    auto* const column = new QVBoxLayout(this);
    column->setAlignment(Qt::AlignCenter);
    column->setSpacing(16);
    columnMargins = column->contentsMargins();

    // KHANDAQ (task 18, D4b): a call of the chat, above the lock, while there is one.
    call = new CallStrip(this);
    column->addWidget(call, 0, Qt::AlignHCenter);

    wordmark = new QLabel(QStringLiteral("Khandaq"), this);
    wordmark->setObjectName(QStringLiteral("lockWordmark"));
    wordmark->setFont(air().font(TextRole::Display));
    prompt = new QLabel(this);
    prompt->setObjectName(QStringLiteral("lockPrompt"));
    prompt->setFont(air().font(TextRole::Body));
    status = new QLabel(this);
    status->setObjectName(QStringLiteral("lockStatus"));
    status->setFont(air().font(TextRole::Caption));
    status->setWordWrap(true);
    status->setAlignment(Qt::AlignCenter);
    status->setMinimumWidth(statusColumn);
    for (QLabel* const label : {wordmark, prompt, status}) {
        label->setAlignment(Qt::AlignCenter);
    }
    paintWords();
    // KHANDAQ (task 18): the window's new theme clears every sheet under it (Widget::reloadTheme); the words take the
    // lock's colours again.
    connect(&AirStyle::instance(), &AirStyle::changed, this, &AirLockScreen::paintWords);
    column->addWidget(wordmark, 0, Qt::AlignHCenter);
    column->addWidget(prompt, 0, Qt::AlignHCenter);

    if (length > 0) {
        cells = new Cells(length, this);
        cells->setObjectName(QStringLiteral("lockCells"));
        cells->setAccessibleName(QString());
        column->addWidget(cells, 0, Qt::AlignHCenter);
        shaken = cells;
    } else {
        field = new AirSecretField(this);
        field->setMinimumWidth(280);
        // No suggestions and no learning: the system's input methods take a password field as one.
        field->edit()->setInputMethodHints(Qt::ImhSensitiveData | Qt::ImhNoPredictiveText | Qt::ImhNoAutoUppercase);
        connect(field, &AirSecretField::submitted, this, &AirLockScreen::submit);
        column->addWidget(field, 0, Qt::AlignHCenter);
        shaken = field;
    }
    column->addWidget(status, 0, Qt::AlignHCenter);

    if (length > 0) {
        keypad = new QWidget(this);
        // The keypad keeps its order in a language written from right to left, as on the phones.
        keypad->setLayoutDirection(Qt::LeftToRight);
        auto* const grid = new QGridLayout(keypad);
        grid->setSpacing(8);
        keypadMargins = grid->contentsMargins();
        for (int digit = 1; digit <= 10; ++digit) {
            const int value = digit % 10;
            const QString label = AirStrings::appDigits(QString::number(value));
            auto* const key = new PadKey(label, QString::number(value), keypad);
            keys.append(key);
            key->setObjectName(QStringLiteral("lockKey%1").arg(value));
            const char ascii = static_cast<char>('0' + value);
            connect(key, &QAbstractButton::clicked, this, [this, ascii] { typeDigit(ascii); });
            if (value == 0) {
                grid->addWidget(key, 3, 1);
            } else {
                grid->addWidget(key, (value - 1) / 3, (value - 1) % 3);
            }
        }
        auto* const erase = new PadKey(QString(QChar(0x232B)), words(Text::LockErase), keypad);
        keys.append(erase);
        erase->setObjectName(QStringLiteral("lockKeyErase"));
        connect(erase, &QAbstractButton::clicked, this, &AirLockScreen::eraseDigit);
        grid->addWidget(erase, 3, 2);
        column->addWidget(keypad, 0, Qt::AlignHCenter);
    }

    forgot = new LockLink(this);
    forgot->setObjectName(QStringLiteral("lockForgot"));
    connect(forgot, &AirButton::clicked, this, &AirLockScreen::askForgot);
    column->addWidget(forgot, 0, Qt::AlignHCenter);
}

void AirLockScreen::resizeEvent(QResizeEvent* event)
{
    QWidget::resizeEvent(event);
    fitColumn();
}

void AirLockScreen::fitColumn()
{
    auto* const column = qobject_cast<QBoxLayout*>(layout());
    if (!column) {
        return;
    }
    // Each step is laid out in place, the keypad first, and taken when the column squeezed none of its parts: what
    // a part needs is only known from it as it stands (the status wraps at its own width).
    const auto layOut = [this, column] {
        if (keypad && keypad->layout()) {
            keypad->layout()->activate();
        }
        column->activate();
    };
    const auto squeezed = [column] {
        for (int index = 0; index < column->count(); ++index) {
            const QWidget* const part = column->itemAt(index)->widget();
            if (!part || part->isHidden()) {
                continue;
            }
            const int wanted =
                part->hasHeightForWidth() ? part->heightForWidth(part->width()) : part->sizeHint().height();
            if (part->height() < wanted) {
                return true;
            }
        }
        return false;
    };
    int step = 0;
    for (; step < columnStepCount - 1; ++step) {
        takeColumnStep(step);
        layOut();
        if (!squeezed()) {
            return;
        }
    }
    takeColumnStep(step);
    layOut();
}

void AirLockScreen::takeColumnStep(int step)
{
    const ColumnStep& taken = columnSteps[std::max(0, std::min(step, columnStepCount - 1))];
    if (auto* const column = qobject_cast<QBoxLayout*>(layout())) {
        column->setSpacing(taken.gap);
        column->setContentsMargins(taken.margins ? columnMargins : QMargins());
    }
    if (keypad) {
        if (auto* const grid = qobject_cast<QGridLayout*>(keypad->layout())) {
            grid->setSpacing(taken.keyGap);
            grid->setContentsMargins(taken.margins ? keypadMargins : QMargins());
        }
    }
    for (QAbstractButton* const key : keys) {
        key->setFixedSize(taken.key, taken.key);
    }
    const int wide = width() - 2 * AirTokens::Space::s16;
    status->setMinimumWidth(taken.wideStatus && wide > statusColumn ? wide : statusColumn);
}

void AirLockScreen::retranslate()
{
    const bool password = length == 0;
    prompt->setText(words(password ? Text::LockEnterPassword : Text::LockEnterPin));
    forgot->setText(words(password ? Text::LockForgotPassword : Text::LockForgotPin));
    if (field) {
        field->setPlaceholder(prompt->text());
        field->edit()->setAccessibleName(prompt->text());
    }
    refreshCells();
}

void AirLockScreen::open()
{
    if (QWidget* const window = parentWidget()) {
        setGeometry(window->rect());
    }
    raise();
    show();
    setFocus(Qt::OtherFocusReason);
    if (field) {
        field->edit()->setFocus(Qt::OtherFocusReason);
    }
    const qint64 left = session.waitLeft();
    if (left > 0) {
        startWait(left);
    } else {
        setTakesInput(true);
        say(QString(), false);
    }
}

bool AirLockScreen::takesInput() const
{
    return input;
}

int AirLockScreen::typedCount() const
{
    return typed.size();
}

QString AirLockScreen::statusText() const
{
    return status->text();
}

bool AirLockScreen::holds(const QObject* object) const
{
    // The parents, not isAncestorOf: a menu of a field is a window of its own, and a dialog belongs to the window.
    for (const QObject* step = object; step != nullptr; step = step->parent()) {
        if (step == this) {
            return true;
        }
        for (const QPointer<QWidget>& dialog : dialogs) {
            if (dialog.data() == step) {
                return true;
            }
        }
    }
    return false;
}

QVector<QWidget*> AirLockScreen::openDialogs() const
{
    QVector<QWidget*> open;
    for (const QPointer<QWidget>& dialog : dialogs) {
        if (dialog) {
            open.append(dialog.data());
        }
    }
    return open;
}

void AirLockScreen::showCall(AirCallBand* lead, bool showName)
{
    call->follow(lead, showName);
}

QString AirLockScreen::wrongWords(bool password, int remaining)
{
    QString said = words(password ? Text::LockWrongPassword : Text::LockWrongPin);
    if (remaining >= 0) {
        said += QLatin1Char(' ') + AirStrings::appDigits(words(Text::LockRemaining).arg(remaining));
    }
    return said;
}

QString AirLockScreen::waitWords(qint64 seconds)
{
    return words(Text::LockWait).arg(minutesAndSeconds(seconds));
}

QString AirLockScreen::waitWords(qint64 seconds, int remaining)
{
    QString said = waitWords(seconds);
    if (remaining >= 0) {
        said += QLatin1Char(' ') + AirStrings::appDigits(words(Text::LockRemaining).arg(remaining));
    }
    return said;
}

void AirLockScreen::keep(QWidget* dialog)
{
    if (!dialog) {
        return;
    }
    for (int i = dialogs.size() - 1; i >= 0; --i) {
        if (!dialogs.at(i)) {
            dialogs.remove(i);
        }
    }
    dialogs.append(dialog);
    // The question asked once more for a press without its hold is the lock's too (D10).
    if (auto* const asked = qobject_cast<AirDialog*>(dialog)) {
        connect(asked, &AirDialog::followUp, this, [this](AirDialog* next) { keep(next); });
    }
}

bool AirLockScreen::eventFilter(QObject* watched, QEvent* event)
{
    if (watched == parentWidget() && event->type() == QEvent::Resize) {
        setGeometry(parentWidget()->rect());
    }
    return QWidget::eventFilter(watched, event);
}

void AirLockScreen::keyPressEvent(QKeyEvent* event)
{
    if (event->key() == Qt::Key_Escape) {
        clearInput();
        event->accept();
        return;
    }
    if (length == 0 || !input) {
        // A password goes to its field; a wait takes no keys.
        QWidget::keyPressEvent(event);
        return;
    }
    if (event->key() == Qt::Key_Backspace) {
        eraseDigit();
        event->accept();
        return;
    }
    for (const QChar ch : event->text()) {
        const char digit = LockVault::digitOf(ch.unicode());
        if (digit != 0) {
            typeDigit(digit);
        }
    }
    event->accept();
}

void AirLockScreen::paintEvent(QPaintEvent*)
{
    QPainter painter(this);
    painter.fillRect(rect(), lockColor(Color::LockTop));
}

void AirLockScreen::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::LanguageChange) {
        retranslate();
    }
    QWidget::changeEvent(event);
}

void AirLockScreen::typeDigit(char digit)
{
    if (!input || length == 0 || typed.size() >= length) {
        return;
    }
    typed.append(QLatin1Char(digit));
    refreshCells();
    if (typed.size() == length) {
        submit();
    }
}

void AirLockScreen::eraseDigit()
{
    if (!input || typed.isEmpty()) {
        return;
    }
    typed[typed.size() - 1] = QChar(0);
    typed.chop(1);
    refreshCells();
}

void AirLockScreen::clearInput()
{
    typed.fill(QChar(0));
    typed.clear();
    if (field) {
        field->clear();
    }
    refreshCells();
}

void AirLockScreen::submit()
{
    if (!input || session.busy()) {
        return;
    }
    QString attempt;
    if (field) {
        attempt = field->text();
        if (attempt.isEmpty()) {
            return;
        }
        field->clear();
    } else {
        attempt = typed;
        typed.fill(QChar(0));
        typed.clear();
    }
    setTakesInput(false);
    byProfilePassword = false;
    session.attemptPin(std::move(attempt));
}

void AirLockScreen::refreshCells()
{
    if (auto* const shown = static_cast<Cells*>(cells)) {
        shown->setFilled(typed.size());
        shown->setAccessibleName(prompt->text());
        shown->setAccessibleDescription(AirStrings::appDigits(
            words(Text::LockEntered).arg(typed.size()).arg(length)));
    }
}

void AirLockScreen::setTakesInput(bool takes)
{
    input = takes;
    if (keypad) {
        keypad->setEnabled(takes);
    }
    if (field) {
        field->setEnabled(takes);
        if (takes) {
            field->edit()->setFocus(Qt::OtherFocusReason);
        }
    }
}

void AirLockScreen::showWrong(int remaining, qint64 wait)
{
    clearInput();
    shake();
    if (wait > 0) {
        // KHANDAQ (K5, X-2; DESIGN-spaces.md 7.3): the refusal, then the wait takes its place; the tries left stay
        // after the wait for the whole of it.
        startWait(wait);
        status->setText(wrongWords(length == 0, -1) + QLatin1Char(' ') + status->text());
        fitColumn();
    } else {
        setTakesInput(true);
        say(wrongWords(length == 0, remaining), true);
    }
}

void AirLockScreen::startWait(qint64 seconds)
{
    waitEnds = seconds;
    ticks = 0;
    setTakesInput(false);
    say(waitWords(seconds, session.remaining()), true);
    waitTimer.start();
}

void AirLockScreen::tick()
{
    ++ticks;
    --waitEnds;
    if (ticks % 60 == 0) {
        // About once a minute the running clock is written and the wait read from it again (section 6).
        waitEnds = session.waitLeft();
    }
    if (waitEnds <= 0) {
        waitTimer.stop();
        setTakesInput(true);
        say(QString(), false);
        return;
    }
    status->setText(waitWords(waitEnds, session.remaining()));
}

void AirLockScreen::shake()
{
    if (!shaken || air().reducedMotion()) {
        return;
    }
    if (field) {
        field->shake();
        return;
    }
    if (shaking) {
        shaking->stop();
    }
    const QPoint rest = shaken->pos();
    auto* const animation = new QVariantAnimation(this);
    animation->setDuration(360);
    animation->setStartValue(0.0);
    animation->setEndValue(1.0);
    connect(animation, &QVariantAnimation::valueChanged, this, [this, rest](const QVariant& value) {
        const double at = value.toDouble();
        const int offset = static_cast<int>(10 * (1.0 - at) * std::sin(at * 6 * 3.14159265));
        shaken->move(rest.x() + offset, rest.y());
    });
    connect(animation, &QVariantAnimation::finished, this, [this, rest] { shaken->move(rest); });
    shaking = animation;
    animation->start(QAbstractAnimation::DeleteWhenStopped);
}

void AirLockScreen::say(const QString& said, bool problem)
{
    status->setText(said);
    saysProblem = problem;
    paintWords();
    fitColumn();
    status->setAccessibleName(said);
    if (!said.isEmpty()) {
        QAccessibleEvent event(status, QAccessible::NameChanged);
        QAccessible::updateAccessibility(&event);
    }
}

void AirLockScreen::paintWords()
{
    // A style sheet of their own, over the window's (window/general.css gives every QLabel the theme's ink, which on a
    // light side is the lock ground's own colour, and a style sheet wins over a palette).
    AirPaint::textColor(wordmark, onLock(Color::Ink));
    AirPaint::textColor(prompt, onLock(Color::Ink));
    AirPaint::textColor(status, onLock(saysProblem ? Color::Danger : Color::Ink));
}

void AirLockScreen::askForgot()
{
    AirDialog* const dialog =
        AirDialog::confirm(this, words(Text::LockForgotTitle), words(Text::LockForgotMessage),
                           words(Text::LockUseRecovery), AirDialog::Verb::Ink, [this] { askRecovery(); });
    keep(dialog);
    if (dialog && profilePassword) {
        dialog->addChoice(words(Text::LockUseProfilePassword), [this] { askProfilePassword(); });
    }
    // KHANDAQ (task 18, D10; 11): the third way, always offered: everything of this computer goes, once held.
    if (dialog) {
        dialog->addChoice(words(Text::LockEraseEverything), [this] { askErase(); });
    }
}

void AirLockScreen::askErase()
{
    const QPointer<AirLockScreen> self(this);
    keep(AirLockFlow::askErase(this, LockErase::profiles(session.folderOfLock()), [self] {
        if (AirLockScreen* const screen = self.data()) {
            emit screen->eraseDue();
        }
    }));
}

void AirLockScreen::askRecovery()
{
    auto* const edit = new QLineEdit;
    edit->setObjectName(QStringLiteral("lockRecoveryField"));
    edit->setPlaceholderText(words(Text::LockRecoveryPlaceholder));
    edit->setInputMethodHints(Qt::ImhSensitiveData | Qt::ImhNoPredictiveText);
    const QPointer<QLineEdit> typedKey(edit);
    AirDialog* const dialog = AirDialog::confirm(this, words(Text::LockUseRecovery), QString(), words(Text::LockOpen),
                                                 AirDialog::Verb::Ink, [this, typedKey] {
                                                     QLineEdit* const shown = typedKey.data();
                                                     if (!shown) {
                                                         return;
                                                     }
                                                     const QString key = shown->text();
                                                     shown->clear();
                                                     if (!session.attemptRecovery(key)) {
                                                         keep(AirDialog::notice(this, words(Text::LockUseRecovery),
                                                                                words(Text::LockNotRecovery)));
                                                         return;
                                                     }
                                                     setTakesInput(false);
                                                 });
    if (!dialog) {
        delete edit;
        return;
    }
    keep(dialog);
    dialog->setContent(edit);
    connect(edit, &QLineEdit::returnPressed, dialog, [dialog] { dialog->accept(); });
    edit->setFocus(Qt::OtherFocusReason);
}

void AirLockScreen::askProfilePassword()
{
    auto* const secret = new AirSecretField;
    secret->setObjectName(QStringLiteral("lockProfilePasswordField"));
    secret->setPlaceholder(words(Text::StartPasswordPlaceholder));
    const QPointer<AirSecretField> typedPassword(secret);
    AirDialog* const dialog = AirDialog::confirm(
        this, words(Text::LockUseProfilePassword), QString(), words(Text::LockOpen), AirDialog::Verb::Ink,
        [this, typedPassword] {
            AirSecretField* const shown = typedPassword.data();
            if (!shown || !profilePassword) {
                return;
            }
            const std::shared_ptr<QString> password = std::make_shared<QString>(shown->text());
            shown->clear();
            const PasswordCheck check = profilePassword;
            setTakesInput(false);
            byProfilePassword = true;
            session.attemptPassword([check, password]() -> bool {
                const bool opens = check(*password);
                password->fill(QChar(0));
                return opens;
            });
        });
    if (!dialog) {
        delete secret;
        return;
    }
    keep(dialog);
    dialog->setContent(secret);
    connect(secret, &AirSecretField::submitted, dialog, [dialog] { dialog->accept(); });
    secret->edit()->setFocus(Qt::OtherFocusReason);
}
