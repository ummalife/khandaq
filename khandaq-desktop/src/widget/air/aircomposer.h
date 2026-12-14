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

#include "src/model/air/airconversation.h"

#include <QPointer>
#include <QWidget>

class AirButton;
class QAbstractButton;
class AirIconButton;
class AirPlayButton;
class AirProgressBar;
class QLabel;
class QTextEdit;
class QTimer;
class QVariantAnimation;
class QVBoxLayout;

/**
 * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): the gesture of the button that records, as
 * on the phones and in Telegram: a press let go within 250 ms without moving switches between the
 * microphone and the camera; held longer (or moved) it records what it shows; slid up it locks, the
 * recording going on hands-free; slid towards the start edge it cancels; let go while held, it sends.
 * Positions in pixels, from the press.
 */
class AirRecordGesture
{
public:
    enum class Step
    {
        None,
        /** A tap: switch between the microphone and the camera. */
        Switch,
        /** Held: record what the button shows. */
        Hold,
        /** Slid up while held: the recording goes on hands-free. */
        Lock,
        /** Slid towards the start edge while held: the recording goes. */
        Cancel,
        /** Let go while held: the recording is sent. */
        Release,
    };

    /** A press let go within this is a tap. */
    static constexpr int tapMs = 250;
    /** A press that moves this far is no tap. */
    static constexpr int slop = 8;
    /** How far up a held press goes to lock. */
    static constexpr int lockDistance = 48;
    /** How far towards the start edge a held press goes to cancel. */
    static constexpr int cancelDistance = 96;

    void press(const QPoint& at);
    /** The press lasted tapMs. */
    Step held();
    Step move(const QPoint& at, bool rightToLeft);
    Step release();
    /** Forgets the press: the button went away. */
    void reset();
    bool isHeld() const;

private:
    enum class Phase
    {
        Idle,
        Pressed,
        Held,
        /** Locked, cancelled or let go: nothing more until the next press. */
        Done,
    };
    Phase phase = Phase::Idle;
    QPoint origin;
};

/**
 * kq-composer: the framed field with the paperclip, the emoji and "Send" of the same height, and
 * one quiet line under it about what our own node does to a message sent now ("Waits in transit:
 * the app is connecting") or, in a group, why it cannot go now, with the room left once a tenth of
 * a message remains. The field itself is the form's
 * own text edit, which keeps its keys and its paste handling.
 */
class AirComposer : public QWidget
{
    Q_OBJECT
public:
    AirComposer(QTextEdit* field, QWidget* parent = nullptr);

    /** Notes to yourself attach nothing. */
    void setAttachVisible(bool visible);
    /** What the paperclip says before a file is chosen: a group's limit. Empty for none. */
    void setAttachNote(const QString& note);
    /** KHANDAQ (0.2.60): the emoji button, hidden when there is no set to choose from. */
    void setEmojiVisible(bool visible);
    /** KHANDAQ (0.2.60): the microphone, hidden where no note can go (notes) or be written. */
    void setVoiceVisible(bool visible);
    /**
     * KHANDAQ (task 26): what the button records: a voice note (the microphone) or a video message
     * (the camera). animate: a click switched it, and the button says so with a flash.
     */
    enum class RecordKind
    {
        Voice,
        Circle,
    };
    void setRecordKind(RecordKind kind, bool animate = false);
    RecordKind recordKind() const;
    /** Whether a click may switch the button to the camera here (a person or a group). */
    void setCircleOffered(bool offered);
    bool isCircleOffered() const;
    /**
     * KHANDAQ (task 26): how a recording shows in the field's row. Held: the bar says "Slide to
     * cancel" and the button stays under the pointer. Locked: the bar with the recording's buttons,
     * for a voice note the cross, the pause and Send, for a video message the trash and Stop.
     * Preview: a video message stopped, with the trash and Send.
     */
    enum class RecordingStage
    {
        None,
        Held,
        Locked,
        Preview,
    };
    void setRecordingStage(RecordingStage stage);
    RecordingStage recordingStage() const;
    /**
     * A voice note being recorded (kq-progress): in place of the field the microphone, "Recording a
     * voice message", its time and how much of the longest note it takes; the cross in place of the
     * paperclip cancels it (Esc too), Send sends it (Enter too). False brings the field back.
     * KHANDAQ (beta feedback 2026-11-22): where the microphone was, a voice note's round button
     * pauses it (two bars) and lets it go on (the triangle); a new note starts unpaused.
     */
    void setRecording(bool recording);
    /** A recording shows, in any stage. */
    bool isRecording() const;
    /** The time of the note being recorded, and its share of the longest note (0 to 1). */
    void setRecordingTime(qint64 ms, double share);
    /**
     * KHANDAQ (beta feedback 2026-11-22): whether the note being recorded is paused, which the bar
     * says ("Recording paused") and the button offers to undo; pausable false disables the button
     * (no microphone open for the note).
     */
    void setRecordingPaused(bool paused, bool pausable = true);
    /**
     * An empty text hides the line; the change cross-fades in place. A text longer than the line
     * wraps, and the field moves up by the lines it takes.
     */
    void setHint(const QString& text, Air::ComposeHint::Dot dot);
    /** "120 bytes left"; empty hides it. */
    void setCounter(const QString& text);
    /** Something that belongs to the next message (a quote) sits right above the field. */
    void addAbove(QWidget* widget);
    /**
     * kq-readonly in place of the field, while you may not write in a group: why, in one sentence,
     * and a button that writes to someone who may. An empty text brings the field back. A
     * non-empty unavailable keeps the button but disables it and says why under it (kq-why).
     */
    void setReadOnly(const QString& text, const QString& action,
                     const QString& unavailable = QString());
    bool isReadOnly() const;
    /** Send waits while the text cannot go as it is: a group message over its limit. */
    void setSendBlocked(bool blocked);
    /**
     * KHANDAQ (beta feedback 2026-11-22): Send reads "Save" while the field holds a saved message
     * being edited; false brings "Send" back.
     */
    void setSaving(bool saving);

signals:
    void sendRequested();
    void attachRequested(const QPoint& globalPos);
    /** The emoji button, with the middle of its top edge: the choice opens above it. */
    void emojiRequested(const QPoint& globalPos);
    /**
     * The button pressed by a key (Enter, Space), a screen reader or click(): start recording what
     * it shows, hands-free at once (KHANDAQ, task 26: a click of the mouse switches it instead).
     */
    void voiceRequested();
    /** KHANDAQ (task 26): a click of the mouse, or its menu: switch between voice and video. */
    void recordSwitchRequested();
    /** KHANDAQ (task 26): the button held: record what it shows while it is held. */
    void recordHoldStarted();
    /** KHANDAQ (task 26): slid up while held: the recording goes on hands-free. */
    void recordHoldLocked();
    /** KHANDAQ (task 26): let go while held: send the recording. */
    void recordHoldReleased();
    /** The cross, the trash, Esc, or a held button slid towards the start edge. */
    void voiceCancelRequested();
    /** Send or Enter while a note is recorded, or a video message shown before it goes. */
    void voiceSendRequested();
    /** KHANDAQ (task 26): Stop while a video message is recorded hands-free: its preview. */
    void circleStopRequested();
    /** KHANDAQ (MED-19, 14.12.2026): the recording's stage changed (setRecordingStage). */
    void recordingStageChanged();
    /**
     * KHANDAQ (beta feedback 2026-11-22): the pause button while a note is recorded: true to pause
     * it, false to let it go on. The bar changes once setRecordingPaused says so.
     */
    void voicePauseRequested(bool paused);
    /** The button of the read-only bar. */
    void readOnlyActionRequested();

protected:
    void paintEvent(QPaintEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;

private:
    void restyle();
    /** What the gesture of the record button asks for. */
    void act(AirRecordGesture::Step step);
    /** The lock above the button while it is held, standing over the conversation. */
    void placeLockHint();
    bool filterRecordButton(QEvent* event);
    /** The line under the field: a caption high while empty, as high as its words need. */
    void keepHintHeight();
    QRect frameRect() const;

    QTextEdit* field;
    AirIconButton* attach = nullptr;
    QString attachNote;
    AirIconButton* emoji = nullptr;
    AirIconButton* voice = nullptr;
    AirIconButton* cancelVoice = nullptr;
    AirPlayButton* pauseVoice = nullptr;
    /** KHANDAQ (task 26): Stop of a video message recorded hands-free. */
    QAbstractButton* stopCircle = nullptr;
    RecordKind kind = RecordKind::Voice;
    bool circleOffered = false;
    RecordingStage stage = RecordingStage::None;
    AirRecordGesture gesture;
    QTimer* holdTimer = nullptr;
    QPointer<QLabel> lockHint;
    bool recordingPaused = false;
    bool attachShown = true;
    bool emojiShown = true;
    bool voiceShown = true;
    QWidget* recording = nullptr;
    QLabel* recordingIcon = nullptr;
    QLabel* recordingTitle = nullptr;
    QLabel* recordingTime = nullptr;
    AirProgressBar* recordingBar = nullptr;
    qint64 recordedMs = 0;
    AirButton* send = nullptr;
    bool saving = false;
    QWidget* hintLine = nullptr;
    QWidget* dot = nullptr;
    QLabel* hint = nullptr;
    QLabel* counter = nullptr;
    QWidget* frame = nullptr;
    /** Everything that is for writing: what sits above the field, the field and the line under it. */
    QWidget* writing = nullptr;
    QWidget* readOnlyBar = nullptr;
    QLabel* readOnlyIcon = nullptr;
    QLabel* readOnlyText = nullptr;
    AirButton* readOnlyButton = nullptr;
    QLabel* readOnlyWhy = nullptr;
    QVBoxLayout* column = nullptr;
    Air::ComposeHint::Dot dotKind = Air::ComposeHint::Dot::None;
    QPointer<QVariantAnimation> fade;
};
