package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md): the declarations the tests of task 54 read, with the behaviour the list
 * had: no sets, and the line of a text as the row drew it (ChatListUiHelper.clip_preview), its line feeds and returns
 * spaces, trimmed, null for none.
 */
final class ChatListLine
{
    static final int[] LINE_BREAKS = {};
    static final int[][] NO_WORDS = {};
    static final int[][] JOINING = {};
    static final int[][] DIRECTION = {};

    private ChatListLine()
    {
    }

    @Nullable
    static String words(@Nullable final CharSequence text)
    {
        if (text == null)
        {
            return null;
        }
        final String single = text.toString().replace('\n', ' ').replace('\r', ' ').trim();
        return single.isEmpty() ? null : single;
    }
}
