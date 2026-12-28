package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (redesign, E21): what the composer refused, or what failed when it sent, said on the line under
 * the field instead of in a toast (design/DESIGN.md, "Errors and questions on the phone"). A failure is
 * in the danger colour; a rule, such as a size limit, in the second ink with what to do. The words come
 * in with a fade and a 4 dp rise, are spoken, and give the line back to the conversation when the field
 * changes or after {@link #stayMs}. They are spoken by the line that shows them, once it shows them (APP-13 a14,
 * docs/SPOKEN.md section 4): the row under the field reads the line and keeps TalkBack's focus, and the line, out of
 * a screen reader's reach otherwise, is in it for plain words while they stand. Words with Details make the row a
 * button that reads them, and are announced (section 6): the line in reach would be a second button.
 */
final class AirComposerNotice
{
    static final long SHOW_MS = 6000L;
    /** {@link #reachBefore} while no notice has put the line in a screen reader's reach. */
    private static final int UNCHANGED = -1;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final TextView line;
    private final View dot;
    private final Runnable restore;
    private final ColorStateList inks;
    private final Runnable timeout = this::end;
    @Nullable
    private CharSequence words = null;
    /** Whether the line was in a screen reader's reach before the notice (its importance), put back as it ends. */
    private int reachBefore = UNCHANGED;

    /**
     * {@code line} is the panel's hint under the field and {@code dot} the dot before it; {@code restore}
     * draws the panel's own hint again once the notice is over.
     */
    AirComposerNotice(final TextView line, final View dot, final Runnable restore)
    {
        this.line = line;
        this.dot = dot;
        this.restore = restore;
        this.inks = line.getTextColors();
    }

    /** True while the line says the notice: the panel then leaves its hint for later. */
    boolean isShown()
    {
        return words != null;
    }

    void show(final CharSequence text, final boolean failed)
    {
        show(text, failed, null);
    }

    /**
     * A failure with a code for support (AirErrorCode, stage 5): the words end in Details, and the row
     * under the field opens the code with Copy (TalkBack reaches the row, not the line in it). Such words
     * stay twice as long, so there is time to open them.
     */
    void show(final CharSequence text, final boolean failed, @Nullable final String code)
    {
        if (text == null || text.length() == 0)
        {
            return;
        }
        final String details = failed ? code : null;
        if (reachBefore == UNCHANGED)
        {
            reachBefore = line.getImportantForAccessibility();
        }
        words = text;
        MAIN.removeCallbacks(timeout);
        dot.setVisibility(View.GONE);
        // In reach for plain words, which the line says itself (AirUi.sayOnLine), held from before it comes in reach
        // (AirUi.comesInReach); with Details out of it, as before.
        if (details == null)
        {
            AirUi.comesInReach(line);
        }
        else
        {
            line.setImportantForAccessibility(reachBefore);
        }
        AirUi.sayOnLine(line, text, failed, details);
        final View row = row();
        if (row != null)
        {
            AirErrorDetails.attach(row, details);
        }
        final long stay = stayMs(line.getContext(), details != null);
        if (stay != AirTimeout.STAYS)
        {
            MAIN.postDelayed(timeout, stay);
        }
    }

    /**
     * How long the words stay: {@link #SHOW_MS}, twice that with Details, or the longer time someone asked the system
     * for (accessibility A-05, WCAG 2.2.1: "Time to take action", AirTimeout.noticeMs). With Details while TalkBack is
     * on before Android 10 they stay until the field changes ({@link AirTimeout#STAYS}).
     */
    static long stayMs(final Context context, final boolean details)
    {
        return AirTimeout.noticeMs(context, details ? 2 * SHOW_MS : SHOW_MS, details);
    }

    /** Ends the notice now; the panel's own words come back. Nothing happens when none is shown. */
    void end()
    {
        MAIN.removeCallbacks(timeout);
        if (words == null)
        {
            return;
        }
        words = null;
        endDetails();
        endWords();
        line.animate().cancel();
        line.setAlpha(1f);
        line.setTranslationY(0f);
        line.setTextColor(inks);
        restore.run();
    }

    /** The panel goes: the notice ends without drawing anything. */
    void release()
    {
        MAIN.removeCallbacks(timeout);
        words = null;
        endDetails();
        endWords();
        line.animate().cancel();
    }

    /** The row the line stands in, under the field. */
    @Nullable
    private View row()
    {
        return line.getParent() instanceof View ? (View) line.getParent() : null;
    }

    /** The words end, said or not, and the line is out of a screen reader's reach again, as before the notice. */
    private void endWords()
    {
        AirUi.endSaying(line);
        if (reachBefore != UNCHANGED)
        {
            line.setImportantForAccessibility(reachBefore);
            reachBefore = UNCHANGED;
        }
    }

    private void endDetails()
    {
        AirErrorDetails.attach(line, null);
        final View row = row();
        if (row != null)
        {
            AirErrorDetails.attach(row, null);
        }
    }

    /**
     * For a call site without a panel at hand (a static send path, a helper): the words go to the
     * composer of the conversation on screen. With no conversation on screen there is no field to say
     * them under, and they come as the toast they were before.
     */
    static void say(final CharSequence text, final boolean failed)
    {
        say(text, failed, null);
    }

    /**
     * {@link #say} for a failure with a code for support: Details under the field opens it. A toast has
     * no Details, so the code goes with the words only where a field is on screen.
     */
    static void say(final CharSequence text, final boolean failed, @Nullable final String code)
    {
        if (text == null || text.length() == 0)
        {
            return;
        }
        MAIN.post(() -> afterLock(text, () -> {
            final GroupMessageListActivity group = MainActivity.group_message_list_activity;
            if (group != null && !group.isFinishing() && group.airPanel != null && group.airPanel.sayAtComposer(text,
                                                                                                                failed,
                                                                                                                code))
            {
                return;
            }
            final MessageListActivity chat = MainActivity.message_list_activity;
            if (chat != null && !chat.isFinishing() && chat.airPanel != null && chat.airPanel.sayAtComposer(text,
                                                                                                           failed,
                                                                                                           code))
            {
                return;
            }
            HelperGeneric.display_toast(text.toString(), true, 0);
        }));
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): words that come by themselves under a lock wait for it to go, within
     * ten minutes (ToastGate.later), and stand then where they would have stood: the line under a field says its words
     * as it shows them, also on a screen a page of a lock is coming over. Asked from the app's context, as the toast of
     * the same words asks it; with none, no screen of the app is there to say them on.
     */
    private static void afterLock(final CharSequence text, final Runnable said)
    {
        final Context app = MainActivity.context_s;
        if (app == null)
        {
            said.run();
            return;
        }
        ToastGate.later(app, text, ToastGate.Keep.UNTIL_UNLOCK, said);
    }

    /** A conversation's line under its field: true when the words stand there. */
    interface Field
    {
        boolean say(CharSequence text, boolean failed);

        /**
         * A failure with its code for support (AirErrorCode): a place that shows Details takes the code,
         * any other says the words alone.
         */
        default boolean say(final CharSequence text, final boolean failed, @Nullable final String code)
        {
            return say(text, failed);
        }
    }

    /** How long the words of a screen that closes wait for the conversation under it to be back. */
    static final long RETURN_MS = 2000L;

    @Nullable
    private static CharSequence returnWords = null;
    private static boolean returnFailed = false;
    private static final Runnable RETURN_TIMEOUT = () -> {
        final CharSequence words = returnWords;
        returnWords = null;
        if (words != null)
        {
            // SEC-01: a conversation back under a lock took none of them (deliverOnReturn); they wait for it to go.
            HelperGeneric.display_toast(words.toString(), true, 0, ToastGate.Keep.UNTIL_UNLOCK);
        }
    };

    /**
     * For a screen in front of a conversation that closes because of what it says (a viewer that cannot
     * show the file, a picker with nobody in it): the words wait for the conversation under it and stand
     * under its field once it is back on screen ({@link #deliverOnReturn}). When none is back within
     * {@link #RETURN_MS}, they come as the toast they were before.
     */
    static void sayOnReturn(final CharSequence text, final boolean failed)
    {
        if (text == null || text.length() == 0)
        {
            return;
        }
        MAIN.post(() -> {
            returnWords = text;
            returnFailed = failed;
            MAIN.removeCallbacks(RETURN_TIMEOUT);
            MAIN.postDelayed(RETURN_TIMEOUT, RETURN_MS);
        });
    }

    /**
     * A conversation is back on screen (main thread): words a closing screen left stand under its field. KHANDAQ
     * (SEC-01, docs/DESIGN-spaces.md 7.1): not while a lock holds words, as when a conversation comes back past the
     * lock's interval with the PIN coming over it: they come as a toast once it goes ({@link #RETURN_MS}).
     */
    static void deliverOnReturn(final Field field)
    {
        final Context app = MainActivity.context_s;
        if (app != null && ToastGate.holdsWords(app))
        {
            return;
        }
        final CharSequence words = returnWords;
        if (words != null && field.say(words, returnFailed))
        {
            returnWords = null;
            MAIN.removeCallbacks(RETURN_TIMEOUT);
        }
    }

    /**
     * For what happens by itself in one group (a message or a file that could not be read): said under
     * that group's field while the group is on screen, and nowhere else, so another screen is not
     * interrupted by it. An unknown group says nothing.
     */
    static void sayInGroup(@Nullable final String groupId, final CharSequence text, final boolean failed)
    {
        if (groupId == null || "-1".equals(groupId) || text == null || text.length() == 0)
        {
            return;
        }
        MAIN.post(() -> afterLock(text, () -> {
            final GroupMessageListActivity group = MainActivity.group_message_list_activity;
            if (group != null && !group.isFinishing() && group.airPanel != null
                && groupId.equalsIgnoreCase(group.get_current_group_id()))
            {
                group.airPanel.sayAtComposer(text, failed);
            }
        }));
    }

    /**
     * For what happens by itself with one person (a file of theirs refused for its size): said under the
     * field of their conversation while it is on screen. Elsewhere it comes as the toast it was before,
     * since no entry of the transcript keeps it and it would be lost otherwise.
     */
    static void sayInChat(@Nullable final String publicKey, final CharSequence text, final boolean failed)
    {
        if (publicKey == null || publicKey.isEmpty() || text == null || text.length() == 0)
        {
            return;
        }
        MAIN.post(() -> afterLock(text, () -> {
            final MessageListActivity chat = MainActivity.message_list_activity;
            if (chat != null && !chat.isFinishing() && chat.airPanel != null
                && publicKey.equalsIgnoreCase(chat.get_friend_pubkey()) && chat.airPanel.sayAtComposer(text, failed))
            {
                return;
            }
            // SEC-01 (docs/DESIGN-spaces.md 7.1): it comes by itself, under a lock too; it waits for it to go.
            HelperGeneric.display_toast(text.toString(), true, 0, ToastGate.Keep.UNTIL_UNLOCK);
        }));
    }
}
