package com.zoffcc.applications.trifa;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;

import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (MSG-13; design/DESIGN.md, the conversation header): Back while the search of a conversation is open closes
 * it as its X with no words does, and the field of the message comes back as it was. The platform's SearchView folded
 * with Back; the kit's field that took its place (ChatSearchField, redesign v2 W1) did not, and Back left the
 * conversation with the search open. The callback is on only while the search is open, so Back with none stays the
 * system's, with its predictive animation. Select over the search ends first (its action mode takes Back before the
 * dispatcher), and a Back with the keyboard up takes only the keyboard down (the system's). KHANDAQ (inbox #181): the list
 * of what the search found goes first, and the search stays open.
 */
final class ChatSearchBack
{
    private ChatSearchBack()
    {
    }

    /**
     * Call once from onCreate, before the callbacks of what stands over the search (the dossier of a person, a group
     * call's screen), as the dispatcher asks the newest first. {@code close} closes the search; the chat turns the
     * callback on as the search opens and off as it closes, by Back or by its X.
     */
    static OnBackPressedCallback attach(@NonNull final ComponentActivity activity, @NonNull final Runnable close)
    {
        return attach(activity, () -> false, close);
    }

    /**
     * As {@link #attach(ComponentActivity, Runnable)}, {@code listAway} asked first: true when it took the list of what
     * the search found away (ChatSearchSession.hideList), which is all this Back does; the search stays open.
     */
    static OnBackPressedCallback attach(@NonNull final ComponentActivity activity,
                                        @NonNull final BooleanSupplier listAway, @NonNull final Runnable close)
    {
        final OnBackPressedCallback callback = new OnBackPressedCallback(false)
        {
            @Override
            public void handleOnBackPressed()
            {
                if (listAway.getAsBoolean())
                {
                    return;
                }
                close.run();
                if (isEnabled())
                {
                    // The search did not close: Back goes on as if this were off, never caught for good.
                    setEnabled(false);
                    activity.getOnBackPressedDispatcher().onBackPressed();
                }
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, callback);
        return callback;
    }
}
