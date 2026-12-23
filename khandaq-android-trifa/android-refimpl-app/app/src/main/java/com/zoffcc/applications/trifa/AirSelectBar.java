package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): the bar of the messages picked (chat_select_bar), in the
 * place of the field of a chat while Select is on (AirFieldHold), as iOS's ChatSelectBar and the desktop's bar:
 * Forward, Copy, the count of the picked in the words of the list's Select, and Delete in danger. Its buttons do what
 * the items Forward, Copy and Delete of the selection bar at the top did (ToolbarActionMode), on the selection as it
 * is; the bar at the top keeps what acts on one message.
 */
final class AirSelectBar
{
    /** A chat screen whose field gives its place to the bar while Select is on (ToolbarActionMode tells it). */
    interface Host
    {
        /** Select starts (true) or ends (false): the bar takes the place of the field, or gives it back as it was. */
        void selectTakesComposer(boolean takes);

        /** The messages picked changed: the bar counts them again. */
        void selectionChanged();
    }

    final View root;
    final View forward;
    final View copy;
    final TextView count;
    final View delete;
    /** The words of the count, "Selected: 3" in the app's language (air_chats_selected_format). */
    private final IntFunction<String> words;

    /** {@code act} gets the item of the selection bar a button stands for: R.id.action_forward, _copy or _delete. */
    AirSelectBar(@NonNull final View root, @NonNull final View forward, @NonNull final View copy,
                 @NonNull final TextView count, @NonNull final View delete, @NonNull final IntFunction<String> words,
                 @NonNull final IntConsumer act)
    {
        this.root = root;
        this.forward = forward;
        this.copy = copy;
        this.count = count;
        this.delete = delete;
        this.words = words;
        forward.setOnClickListener(v -> act.accept(R.id.action_forward));
        copy.setOnClickListener(v -> act.accept(R.id.action_copy));
        delete.setOnClickListener(v -> act.accept(R.id.action_delete));
    }

    /** The bar in {@code content} (chat_select_bar), null when the layout has none. */
    @Nullable
    static AirSelectBar in(@Nullable final View content, @NonNull final IntConsumer act)
    {
        final View root = (content == null) ? null : content.findViewById(R.id.chat_select_bar);
        if (root == null)
        {
            return null;
        }
        final Context context = root.getContext();
        final TextView count = root.findViewById(R.id.chat_select_count);
        // A live region of the bar: it tells nothing under a lock (SEC-01, docs/DESIGN-spaces.md 7.1).
        SpokenOnce.quietUnderLock(count);
        return new AirSelectBar(root, root.findViewById(R.id.chat_select_forward),
                                root.findViewById(R.id.chat_select_copy), count,
                                root.findViewById(R.id.chat_select_delete),
                                picked -> context.getString(R.string.air_chats_selected_format, picked), act);
    }

    /** The chat screen of {@code context} with such a bar; null where Select keeps its items at the top (conference). */
    @Nullable
    static Host hostOf(@Nullable final Context context)
    {
        final Activity activity = (context == null) ? null : AirSheet.activityOf(context);
        return (activity instanceof Host) ? (Host) activity : null;
    }

    /**
     * Counts the messages picked; Forward, Copy and Delete wait for one. The words change only when the count does:
     * the count is a polite live region, which TalkBack says on each change.
     */
    void count(final int picked)
    {
        final String said = words.apply(picked);
        if (!TextUtils.equals(count.getText(), said))
        {
            count.setText(said);
        }
        final boolean any = picked > 0;
        forward.setEnabled(any);
        copy.setEnabled(any);
        delete.setEnabled(any);
    }

    /** Select ended, the bar gone: the count is said again the next time it shows, even the same. */
    void forget()
    {
        count.setText("");
    }
}
