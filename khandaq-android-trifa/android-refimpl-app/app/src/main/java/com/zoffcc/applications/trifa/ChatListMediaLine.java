package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.List;

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line under a chat's name when the message it shows is a
 * photo, a video or an album: the glyph of its kind and the words of the caption the conversation shows with it, else
 * what it is. Any other message keeps its own line.
 */
final class ChatListMediaLine
{
    private ChatListMediaLine()
    {
    }

    /** A chat's line: the row it is of, the row of its caption, and its parts as the row draws them. */
    static final class Line
    {
        /** The row the line is of: the picture, the first item of the album, or the message itself. */
        final Object of;
        /** The row whose words the line shows as the caption of {@link #of}; null for none. */
        @Nullable
        final Object caption;
        final ChatListUiHelper.Preview preview;

        Line(final Object of, @Nullable final Object caption, final ChatListUiHelper.Preview preview)
        {
            this.of = of;
            this.caption = caption;
            this.preview = preview;
        }
    }

    /**
     * The line of a chat with a person, or of Saved Messages, whose last message is {@code last}, among the messages
     * of {@code log} around it.
     */
    static Line direct(final Context context, final List<Message> log, final Message last)
    {
        return new Line(last, null, own(context, last));
    }

    /** The line of a group, or of a place of it, whose last message is {@code last}, among {@code log} around it. */
    static Line group(final Context context, final List<GroupMessage> log, final GroupMessage last)
    {
        return new Line(last, null, ChatListUiHelper.air_group_preview_parts(context, last));
    }

    /** The line of a person's message itself (owner task 4: an album says its caption, or "Album: 5 photos"). */
    private static ChatListUiHelper.Preview own(final Context context, final Message last)
    {
        final String album = MediaAlbumUi.listPreview(context, last);
        return (album != null) ? ChatListUiHelper.air_message_preview(context, album, null)
                               : ChatListUiHelper.air_message_preview(context, HelperCall.shownText(context, last),
                                                                      last.filename_fullpath);
    }
}
