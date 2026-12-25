package com.zoffcc.applications.trifa;

import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;

/**
 * KHANDAQ (APP-13 a9, docs/SPOKEN.md section 4, the third way): Retry of a text of ours Not sent sends it again. With
 * the person away the text leaves the log for the tray (AirTranscript.isTrayRow, AirChatPanel.retryEntry), and the
 * focus that stood on Retry, TalkBack's or a keyboard's, went with its entry: TalkBack's to nowhere, a keyboard's to
 * the top of the screen. It follows the text: where the tray shows the text, its entry there, or the tray's heading
 * while the tray is folded, which says how many wait and why, takes the focus (AirChatPanel.followRetry), as the
 * person stays with the message the choice was about. Only within FOLLOW_MS of the press, and with the chat in front
 * (AirChatSpeech.open): later, or under a lock or another screen, the focus moves nowhere. A press with no focus on
 * Retry, a finger's with no screen reader, moves none; nothing is announced. Where the text stays in the log, its
 * entry takes the focus as Retry goes (AirTranscript.showRetry); refused again, Retry stays with its focus. The main
 * thread's alone.
 */
final class AirRetryFocus
{
    /** How long a press of Retry waits for its text to show in the tray: past it, no focus moves. */
    static final long FOLLOW_MS = 2000L;

    /** The text whose focus waits for it to show again, or -1. */
    private static long followed = -1L;
    private static boolean spoken = false;
    private static boolean keyboard = false;
    /** Uptime past which nothing waits. */
    private static long until = 0L;

    private AirRetryFocus()
    {
    }

    /** Retry {@code retry} of the text {@code messageId} is pressed: the focus it holds, if any, waits for the text. */
    static void pressed(@NonNull final View retry, final long messageId)
    {
        spoken = AirFocusKeep.spokenOn(retry);
        keyboard = retry.isFocused();
        followed = (spoken || keyboard) ? messageId : -1L;
        until = SystemClock.uptimeMillis() + FOLLOW_MS;
    }

    /** The text a focus waits for now, or -1: none was pressed with a focus, or FOLLOW_MS went by. */
    static long followed()
    {
        if (followed >= 0L && SystemClock.uptimeMillis() > until)
        {
            followed = -1L;
        }
        return followed;
    }

    /**
     * The text {@code messageId} shows at {@code place}, laid out: the focus that waits for it, TalkBack's or a
     * keyboard's as Retry held it, goes there, with the chat in front; then nothing waits. Another text, or none
     * waited for, moves nothing.
     */
    static void cameTo(final long messageId, @NonNull final View place)
    {
        if (messageId < 0L || followed() != messageId)
        {
            return;
        }
        followed = -1L;
        if (!place.isShown() || !AirChatSpeech.open(place))
        {
            return;
        }
        if (keyboard)
        {
            place.requestFocus();
        }
        if (spoken)
        {
            place.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
    }
}
