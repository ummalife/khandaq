package com.zoffcc.applications.trifa;

import android.content.res.ColorStateList;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import org.khandaq.messenger.R;

import androidx.core.view.ViewCompat;

/**
 * Telegram-style inline voice recording bar (replaces input bar, not fullscreen overlay).
 */
final class ChatVoiceRecordingUiHelper
{
    interface RecordingActionListener
    {
        void onSend();

        void onCancel();

        /**
         * KHANDAQ (Khandaq Testers 8249): the pause button was tapped. Pauses a recording that runs or goes on
         * with a paused one, and says whether it is paused now.
         */
        default boolean onTogglePause()
        {
            return false;
        }

        /**
         * KHANDAQ (redesign v2, C04): Lock was tapped while the microphone is held: the recording goes on hands-free,
         * as the slide up makes it (AirVoiceHold.lock).
         */
        default void onLock()
        {
        }
    }

    private final View inputBar;
    private final View recordingBar;
    private final TextView timerView;
    private final ImageButton sendButton;
    /** KHANDAQ (Khandaq Testers 8249): pause and resume, while the recording runs hands-free. */
    private final ImageButton pauseButton;
    /** KHANDAQ (redesign v2, C04): the live wave, the row of Cancel and Lock over the bar, Lock while held. */
    private final VoiceRecordingWaveView wave;
    private final View hintsRow;
    private final View lockView;
    /**
     * KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 4): the microphone of the row the bar covers.
     * The focus it held, TalkBack's or a keyboard's, goes to the bar's Send as the bar comes, and a focus in the bar
     * or in its row of Cancel and Lock comes back to it as the bar goes. Null in a layout without it.
     */
    private final View micButton;
    /** The row's own importantForAccessibility from before the bar covered it; UNCOVERED while it covers nothing. */
    private int rowImportance = UNCOVERED;
    private static final int UNCOVERED = -1;
    private RecordingActionListener actionListener;
    /** KHANDAQ (UX-1): the recording goes on hands-free, by a tap or the slide up: it can pause then. */
    private boolean locked = false;
    /**
     * KHANDAQ (redesign, stage 2): the one-to-one chat draws this bar with the design system. Its
     * recording dot stays still, as the design system's dots never pulse (the timer running beside it
     * already says that it records), and the send button takes the design-system glyphs.
     */
    boolean airStyle = false;
    private float swipeStartX;
    private boolean swipeCancelTriggered;

    private ChatVoiceRecordingUiHelper(final View inputBar,
                                       final View recordingBar,
                                       final TextView timerView,
                                       final TextView cancelView,
                                       final ImageButton sendButton,
                                       final ImageButton pauseButton,
                                       final VoiceRecordingWaveView wave,
                                       final View hintsRow,
                                       final View lockView,
                                       final View micButton)
    {
        this.inputBar = inputBar;
        this.recordingBar = recordingBar;
        this.timerView = timerView;
        // KHANDAQ (accessibility, APP-13 a3b; docs/SPOKEN.md section 4): the timer's words run, read once
        // (RunningLine): TalkBack's focus on the timer read each of its seconds; it reads the time as its focus comes
        // to it. The timer shows nothing but the time, so they run from here on.
        if (timerView.getParent() instanceof ViewGroup)
        {
            RunningLine.of((ViewGroup) timerView.getParent(), timerView).start();
        }
        this.sendButton = sendButton;
        this.pauseButton = pauseButton;
        this.wave = wave;
        this.hintsRow = hintsRow;
        this.lockView = lockView;
        this.micButton = micButton;

        // KHANDAQ (accessibility A-34, 23.12.2026): Cancel and Lock are words a tap acts on: TalkBack says them as
        // buttons, as it says Retry and Read more.
        AirUi.markAsButton(cancelView);
        if (lockView != null)
        {
            AirUi.markAsButton(lockView);
        }
        if (wave != null)
        {
            wave.setOnRoomChanged(this::showWaveOrDot);
        }
        if (lockView != null)
        {
            lockView.setOnClickListener(v -> {
                if (actionListener != null)
                {
                    actionListener.onLock();
                }
            });
        }

        if (pauseButton != null)
        {
            pauseButton.setOnClickListener(v -> {
                if (actionListener != null)
                {
                    setPausedUi(actionListener.onTogglePause());
                }
            });
        }

        cancelView.setOnClickListener(v -> {
            if (actionListener != null)
            {
                actionListener.onCancel();
            }
        });

        sendButton.setOnClickListener(v -> {
            if (actionListener != null)
            {
                actionListener.onSend();
            }
        });

        recordingBar.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    swipeStartX = event.getX();
                    swipeCancelTriggered = false;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    // KHANDAQ (UX-1): toward the start edge, mirrored in a right-to-left interface, and as far as
                    // the slide of the microphone (AirVoiceHold), in dp: it was 120 pixels, always to the left.
                    if (!swipeCancelTriggered && AirVoiceHold.cancels(event.getX() - swipeStartX,
                                                                      v.getResources().getDisplayMetrics().density,
                                                                      AirVoiceHold.rightToLeft(v)))
                    {
                        swipeCancelTriggered = true;
                        if (actionListener != null)
                        {
                            actionListener.onCancel();
                        }
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    return true;

                default:
                    return false;
            }
        });
    }

    static ChatVoiceRecordingUiHelper bind(final View emojiBarRoot, final RecordingActionListener listener)
    {
        if (emojiBarRoot == null)
        {
            return null;
        }

        final View inputBar = emojiBarRoot.findViewById(R.id.emoji_bar_input);
        final View recordingBar = emojiBarRoot.findViewById(R.id.voice_recording_bar);
        final TextView timerView = emojiBarRoot.findViewById(R.id.voice_recording_timer);
        // KHANDAQ (redesign v2, C04): Cancel and Lock stand in their row over the composer, outside the emoji bar.
        final View hintsRow = emojiBarRoot.getRootView().findViewById(R.id.voice_recording_hints);
        final TextView cancelView = (hintsRow == null) ? null : hintsRow.findViewById(R.id.voice_recording_cancel);
        final ImageButton sendButton = emojiBarRoot.findViewById(R.id.voice_recording_send);
        final ImageButton pauseButton = emojiBarRoot.findViewById(R.id.voice_recording_pause);
        final VoiceRecordingWaveView wave = emojiBarRoot.findViewById(R.id.voice_recording_wave);
        final View lockView = (hintsRow == null) ? null : hintsRow.findViewById(R.id.voice_recording_lock);

        if (inputBar == null || recordingBar == null || timerView == null
                || cancelView == null || sendButton == null)
        {
            return null;
        }

        final ChatVoiceRecordingUiHelper helper = new ChatVoiceRecordingUiHelper(
                inputBar, recordingBar, timerView, cancelView, sendButton, pauseButton, wave, hintsRow, lockView,
                inputBar.findViewById(R.id.ml_button_recaudio));
        helper.actionListener = listener;
        return helper;
    }

    void show()
    {
        // KHANDAQ (iOS hold-to-record): the recording bar is OPAQUE and overlays the input row on
        // top — we do NOT hide the input bar, so the mic button stays alive UNDER the overlay and
        // keeps the touch gesture it captured on ACTION_DOWN (release = send, slide = cancel).
        if (recordingBar != null)
        {
            // KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 2): the bar says what goes on, as a pane
            // of its own, each time it comes: the recording, or the recording locked, when a tap of TalkBack or Enter
            // locked it before the bar came (lock_voice_recording of the chats).
            ViewCompat.setAccessibilityPaneTitle(recordingBar, paneTitle());
            recordingBar.setVisibility(View.VISIBLE);
        }
        if (hintsRow != null)
        {
            hintsRow.setVisibility(View.VISIBLE);
        }
        setPausedUi(false);
        updatePauseButton();
        setTimerText("0:00");
        if (wave != null)
        {
            wave.clear();
        }
        showWaveOrDot();
        cover();
    }

    /** The words of the bar's pane: the recording, or the recording locked. */
    private CharSequence paneTitle()
    {
        return recordingBar.getContext().getString(
                locked ? R.string.voice_recording_locked : R.string.voice_recording_title);
    }

    /**
     * KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 4): while the bar covers the row of the field,
     * the row leaves what TalkBack reads, as it leaves the eye; the microphone keeps the touch it holds, which is no
     * reading. The focus the microphone held, TalkBack's or a keyboard's, goes to the bar's Send before the row leaves,
     * as a row that leaves the reading takes TalkBack's focus with it; a focus elsewhere stays. A second show changes
     * nothing: the row's own value stays the one kept.
     */
    private void cover()
    {
        if (micButton != null)
        {
            AirFocusKeep.pass(micButton, sendButton);
        }
        if (rowImportance == UNCOVERED)
        {
            rowImportance = inputBar.getImportantForAccessibility();
            inputBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    /**
     * KHANDAQ (accessibility A-07): the row back in what TalkBack reads with its own value, not AUTO; a focus in the
     * bar or in its row of Cancel and Lock back on the microphone, and a focus elsewhere where it is. The pane's words
     * go, so the next show says them again. Every end of a recording comes here: Send, Cancel, the slide, the lift, a
     * playback or a call that stops it, a failure and the chat's pause.
     */
    private void uncover()
    {
        if (rowImportance != UNCOVERED)
        {
            inputBar.setImportantForAccessibility(rowImportance);
            rowImportance = UNCOVERED;
        }
        if (micButton != null)
        {
            AirFocusKeep.pass(recordingBar, micButton);
            if (hintsRow != null)
            {
                AirFocusKeep.pass(hintsRow, micButton);
            }
        }
        ViewCompat.setAccessibilityPaneTitle(recordingBar, null);
    }

    /** KHANDAQ (redesign v2, C04): a level of the recorder for the live wave; NONE (paused) adds no bar. Main thread. */
    void addLevel(final float level)
    {
        if ((wave != null) && (recordingBar != null) && (recordingBar.getVisibility() == View.VISIBLE))
        {
            wave.add(level);
        }
    }

    /** The live wave where it has room for its bars, else the still dot. */
    private void showWaveOrDot()
    {
        final View dot = (recordingBar == null) ? null : recordingBar.findViewById(R.id.voice_recording_dot);
        if (dot != null)
        {
            dot.setVisibility((wave != null) && wave.hasRoom() ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * KHANDAQ (Khandaq Testers 8249): a paused recording shows the mic, which goes on with it, and a still grey
     * dot; a running one the two bars and the red dot. TalkBack names what the button does.
     */
    void setPausedUi(final boolean paused)
    {
        if (pauseButton != null)
        {
            pauseButton.setImageResource(paused ? R.drawable.kq_ic_mic : R.drawable.air_voice_ic_pause);
            pauseButton.setContentDescription(pauseButton.getContext().getString(
                    paused ? R.string.voice_recording_resume : R.string.voice_recording_pause));
        }
        final View dot = (recordingBar == null) ? null : recordingBar.findViewById(R.id.voice_recording_dot);
        if (dot == null)
        {
            return;
        }
        dot.clearAnimation();
        // KHANDAQ (task 16, APP-01): in the palette in force (AirUi.color); a token's resource is Air's in every theme.
        if (paused)
        {
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(
                    AirUi.color(dot.getContext(), R.color.kq_ink_3)));
        }
        else if (airStyle)
        {
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(
                    AirUi.color(dot.getContext(), R.color.kq_danger)));
        }
        else
        {
            ViewCompat.setBackgroundTintList(dot, null);
            final android.view.animation.AlphaAnimation blink =
                    new android.view.animation.AlphaAnimation(1f, 0.2f);
            blink.setDuration(600);
            blink.setRepeatMode(android.view.animation.Animation.REVERSE);
            blink.setRepeatCount(android.view.animation.Animation.INFINITE);
            dot.startAnimation(blink);
        }
    }

    private void updatePauseButton()
    {
        if ((pauseButton != null) && (lockView != null))
        {
            // KHANDAQ (accessibility A-07, 23.12.2026): Lock goes as the recording locks and Pause comes, and the
            // focus Lock held goes to Pause (AirFocusKeep.handOver); the other way round as the bar goes.
            if (locked)
            {
                AirFocusKeep.handOver(lockView, pauseButton);
            }
            else
            {
                AirFocusKeep.handOver(pauseButton, lockView);
            }
            return;
        }
        if (pauseButton != null)
        {
            // KHANDAQ (UX-1): in a person's chat and in a group alike, once the recording is locked.
            pauseButton.setVisibility(locked ? View.VISIBLE : View.GONE);
        }
        if (lockView != null)
        {
            // KHANDAQ (redesign v2, C04): Lock while the microphone is held, until the recording is locked.
            lockView.setVisibility(locked ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * KHANDAQ (voice lock): while locked the big bar button acts as SEND — swap the mic glyph for
     * an up-arrow so it's obvious the recording keeps running and a tap sends it.
     */
    void setLockedUi(final boolean locked)
    {
        this.locked = locked;
        updatePauseButton();
        if (locked && (recordingBar != null) && (recordingBar.getVisibility() == View.VISIBLE))
        {
            // KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 2): the pane of the bar says the
            // recording is locked, by the slide, Lock or a tap; the same words again change nothing.
            ViewCompat.setAccessibilityPaneTitle(recordingBar, paneTitle());
        }
        if (sendButton != null)
        {
            if (airStyle)
            {
                // KHANDAQ (redesign v2, C04): the composer's Send, the kit's paper plane, mirrored right to left.
                if (locked)
                {
                    sendButton.setImageDrawable(AirChatPanel.sendIcon(sendButton.getContext()));
                }
                else
                {
                    sendButton.setImageResource(R.drawable.kq_ic_mic);
                }
            }
            else
            {
                sendButton.setImageResource(locked ? R.drawable.baseline_arrow_upward_24
                                                   : R.drawable.baseline_keyboard_voice_24);
            }
        }
    }

    void hide()
    {
        uncover();
        setLockedUi(false);
        if (recordingBar != null)
        {
            final View dot = recordingBar.findViewById(R.id.voice_recording_dot);
            if (dot != null)
            {
                dot.clearAnimation();
            }
            recordingBar.setVisibility(View.GONE);
        }
        if (hintsRow != null)
        {
            hintsRow.setVisibility(View.GONE);
        }
        if (wave != null)
        {
            wave.clear();
        }
        if (inputBar != null)
        {
            inputBar.setVisibility(View.VISIBLE);
        }
    }

    void setTimerText(final CharSequence text)
    {
        if (timerView != null && text != null)
        {
            timerView.setText(text);
        }
    }
}
