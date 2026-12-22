package com.zoffcc.applications.trifa;

import android.graphics.Rect;
import android.view.View;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.HashMap;
import java.util.Map;

/**
 * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): the videos of theirs the person asked for before their
 * bytes, by the tap on the box or by Accept or Download again of its row. None opens by itself once all its bytes are
 * here: a player that took the screen then would change it under what the person does meanwhile (WCAG 3.2.1, 3.2.5).
 * Its box shows its picture and Play, a tap opens it, and TalkBack is given "Video downloaded" as an announcement,
 * which takes no focus, when one is all here while its bubble is on the screen. One that stops coming is asked for no
 * more; one that comes while its chat is away, or while its row is off the screen, is not said. As iOS's
 * TheirVideosAskedFor (35b). The entries are drawn on the main thread, and so is all of this.
 */
final class TheirVideosAskedFor
{
    /** By key (keyOf): whether its chat or its row went away since its bubble was last drawn on the screen. */
    private static final Map<String, Boolean> ASKED = new HashMap<>();

    private TheirVideosAskedFor()
    {
    }

    /** The key of the video of a person's message ({@code group} false) or of a member's, by the id of its row. */
    static String keyOf(final boolean group, final long rowId)
    {
        return (group ? "g" : "p") + rowId;
    }

    /** A tap that asks for the video of {@code key} and then does {@code action}, when there is one. */
    static View.OnClickListener asking(final String key, @Nullable final View.OnClickListener action)
    {
        return view -> {
            ASKED.put(key, false);
            if (action != null)
            {
                action.onClick(view);
            }
        };
    }

    /** The chat went away (another screen over it, the app in the background, Back): what comes now is not said. */
    static void away()
    {
        for (final Map.Entry<String, Boolean> asked : ASKED.entrySet())
        {
            asked.setValue(true);
        }
    }

    /**
     * The entry of {@code key} (a video of theirs, null for any other file) was drawn in {@code row} in {@code state}.
     * One asked for that is all here now is said, once, if its bubble stands on the screen and its chat and its row
     * stayed there since it was last drawn on the screen; one that stopped is asked for no more. A row that leaves its
     * window, as it scrolls off, takes its video away until it is drawn on the screen again.
     */
    static void drawn(final View row, @Nullable final String key, final AirFileEntry.State state)
    {
        final Object tag = row.getTag(R.id.air_file_asked_video);
        final Watch watch = (key != null) ? Watch.of(row, tag) : (tag instanceof Watch) ? (Watch) tag : null;
        if (watch != null)
        {
            watch.key = key;
        }
        final Boolean away = (key != null) ? ASKED.get(key) : null;
        if (away == null)
        {
            return;
        }
        if (state == AirFileEntry.State.DONE)
        {
            ASKED.remove(key);
            if (!away)
            {
                // The row of a person's file that ends is a new one, drawn before it joins the window: whether it
                // stands on the screen is read once it does.
                row.post(() -> {
                    if (key.equals(watch.key) && onScreen(row))
                    {
                        row.announceForAccessibility(row.getContext().getString(R.string.air_file_video_downloaded));
                    }
                });
            }
        }
        else if (state == AirFileEntry.State.FAILED)
        {
            ASKED.remove(key);
        }
        else if (away && onScreen(row))
        {
            ASKED.put(key, false);
        }
    }

    /** The bubble stands on the screen: its window in front with nothing over it, and some of its row in view. */
    static boolean onScreen(final View row)
    {
        return row.hasWindowFocus() && row.isShown() && row.getGlobalVisibleRect(new Rect());
    }

    /** The video of theirs a row shows, taken away, if it is asked for, when the row leaves its window. */
    private static final class Watch implements View.OnAttachStateChangeListener
    {
        @Nullable
        private String key;

        static Watch of(final View row, @Nullable final Object tag)
        {
            if (tag instanceof Watch)
            {
                return (Watch) tag;
            }
            final Watch watch = new Watch();
            row.setTag(R.id.air_file_asked_video, watch);
            row.addOnAttachStateChangeListener(watch);
            return watch;
        }

        @Override
        public void onViewAttachedToWindow(final View view)
        {
        }

        @Override
        public void onViewDetachedFromWindow(final View view)
        {
            if (key != null && ASKED.containsKey(key))
            {
                ASKED.put(key, true);
            }
        }
    }
}
