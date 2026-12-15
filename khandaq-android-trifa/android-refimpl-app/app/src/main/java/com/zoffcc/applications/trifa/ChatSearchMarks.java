package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;

import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.EmojiTextViewLinks;

import java.util.List;

/**
 * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the places of the query of a search highlighted in the words of a
 * message on the screen that it finds, as a bubble's words are (EmojiTextViewLinks.setAutoLinkTextHighlight): the
 * caption under a photo or a file, the name of a file.
 */
final class ChatSearchMarks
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
    static CharSequence marked(@Nullable final CharSequence words, @Nullable final String query)
    {
        final List<int[]> places = (words == null) ? null : ChatSearch.places(query, words);
        if ((places == null) || places.isEmpty())
        {
            return words;
        }
        final SpannableString out = new SpannableString(words);
        for (final int[] place : places)
        {
            out.setSpan(new BackgroundColorSpan(EmojiTextViewLinks.SEARCH_MARK), place[0], place[0] + place[1],
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }
}
