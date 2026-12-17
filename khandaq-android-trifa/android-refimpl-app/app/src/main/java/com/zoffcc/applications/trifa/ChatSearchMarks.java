package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.List;

/**
 * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the places of the query of a search highlighted in the words of a
 * message on the screen that it finds, as a bubble's words are (EmojiTextViewLinks.setAutoLinkTextHighlight): the
 * caption under a photo or a file, the name of a file.
 */
public final class ChatSearchMarks
{
    private ChatSearchMarks()
    {
    }

    /** The query the rows of the chat {@code context} belongs to highlight, a group's or a person's; null for none. */
    @Nullable
    static String queryOf(@Nullable final Context context)
    {
        return ChatReplyPreviewController.showsGroupChat(context) ? GroupMessageListFragment.group_search_messages_text
                                                                 : MessageListFragment.search_messages_text;
    }

    /** {@code words} with the places of {@code query} highlighted; the words themselves when it marks nothing. */
    static CharSequence marked(final Context context, @Nullable final CharSequence words, @Nullable final String query)
    {
        final List<int[]> places = (words == null) ? null : ChatSearch.places(query, words);
        if ((places == null) || places.isEmpty())
        {
            return words;
        }
        final SpannableString out = new SpannableString(words);
        for (final int[] place : places)
        {
            mark(context, out, place[0], place[0] + place[1]);
        }
        return out;
    }

    /**
     * KHANDAQ (W9, 18.12.2026; the kit's mark, as the list's search marks a message found, AirAdapter): one place of
     * the query, its words bold in ink on the tint (selected), so they read in both themes whatever the ink of the
     * bubble they stand in. It was pure yellow under the bubble's ink: white words on it could not be read in the dark
     * theme, and the kit has no such yellow. Bold as the other strong words of a message (a mention).
     */
    public static void mark(final Context context, final Spannable text, final int start, final int end)
    {
        text.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(AirUi.color(context, R.color.kq_ink)), start, end,
                     Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new BackgroundColorSpan(AirUi.color(context, R.color.kq_selected)), start, end,
                     Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
