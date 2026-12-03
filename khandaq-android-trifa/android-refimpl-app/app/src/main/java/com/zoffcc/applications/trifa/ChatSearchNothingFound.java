package com.zoffcc.applications.trifa;

import android.view.View;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (inbox #114): a search in a conversation that finds nothing says so, "Nothing found", over the empty log of
 * the chat with a person and of a group, as the desktop and iOS say it. The log was empty, and nothing was said. The
 * search there reads the whole history from the database, so an empty log under a search is a search that found
 * nothing.
 */
final class ChatSearchNothingFound
{
    private ChatSearchNothingFound()
    {
    }

    /** Whether the words are up: a search leaves messages out of the log, and the log shows none. */
    static boolean says(final boolean searchFiltersLog, final int rows)
    {
        return searchFiltersLog && (rows == 0);
    }

    /** Shows the words in {@code root}, the layout of the log, or hides them. Main thread. */
    static void show(@Nullable final View root, final boolean searchFiltersLog, final int rows)
    {
        if (root == null)
        {
            return;
        }
        final View words = root.findViewById(R.id.chat_search_nothing_found);
        if (words == null)
        {
            return;
        }
        final int visibility = says(searchFiltersLog, rows) ? View.VISIBLE : View.GONE;
        if (words.getVisibility() != visibility)
        {
            words.setVisibility(visibility);
        }
    }
}
