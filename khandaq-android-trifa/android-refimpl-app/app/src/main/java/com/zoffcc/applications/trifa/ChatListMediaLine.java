package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the line under a chat's name when the message it shows is a
 * photo, a video or an album, or the caption the conversation shows with one: the glyph of its kind, an album's own
 * whatever it holds (rule 9), and the words of the caption, else what it is ("Photo", "Album: 5 photos", rules 3
 * and 11). A screen reader hears the kind before the words (rule 12, AirRowPreview.spoken). The caption is the one
 * the conversation draws with it (rule 10: ChatCaptionHelper, MediaAlbumUi), found among the messages around the
 * last one in the order the conversation shows them. Any other message keeps its own line, as before.
 */
final class ChatListMediaLine
{
    /**
     * How many of a person's newest messages the line reads when its last may be a picture, an album or a caption:
     * an album of the most items, its caption, and as many messages between them (MediaAlbum.MAX_COUNT).
     */
    static final int LOOK = 2 * MediaAlbum.MAX_COUNT + 2;
    /**
     * How many of a person's newest messages say whether a text of no album may be a caption: it and the one
     * before it.
     */
    static final int NEAR = 2;

    /** By the time each was sent, as the conversation reads its log (MessageListFragment.get_messages). */
    private static final Comparator<Message> SENT = (a, b) -> {
        if (a.sent_timestamp != b.sent_timestamp)
        {
            return Long.compare(a.sent_timestamp, b.sent_timestamp);
        }
        if (a.sent_timestamp_ms != b.sent_timestamp_ms)
        {
            return Long.compare(a.sent_timestamp_ms, b.sent_timestamp_ms);
        }
        return Long.compare(a.id, b.id);
    };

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
     * Whether the last message of a person's chat may be a picture, an album or a caption: a file, or a text of an
     * album, or one of {@code newest}, the newest messages read, a file. Else it is its own line, and no more of the
     * chat is read for it.
     */
    static boolean mayShowAPicture(final Message last, @Nullable final List<Message> newest)
    {
        if (isFile(last) || MediaAlbumUi.mayBeTag(last.msg_idv3_hash))
        {
            return true;
        }
        if (newest != null)
        {
            for (final Message m : newest)
            {
                if (isFile(m))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the line of the last message of a group, or of a place of it, may need more of its messages than the
     * first read of its newest took: an item of an album may, whose other items and caption may stand past them
     * (rule 11). Any other's stands among them: a caption 0 to 5 s after the item or the picture it follows (rule
     * 10), and a picture that is the last has none after it.
     */
    static boolean mayBeAnAlbumItem(final GroupMessage last)
    {
        return isFile(last) && MediaAlbumUi.mayBeTag(last.msg_id_hash);
    }

    /**
     * The line of a chat with a person, or of Saved Messages, whose last message is {@code last}, among the messages
     * of {@code log} around it, in any order.
     */
    static Line direct(final Context context, final List<Message> log, final Message last)
    {
        final List<Message> rows = inLogOrder(log, last);
        final int at = MediaAlbumUi.positionOf(rows, last.id);
        if (at >= 0)
        {
            // The albums of the rows read, as the conversation assembles them: no adapter draws them again.
            final MediaAlbumUi.Index albums = new MediaAlbumUi.Index(null, rows, false);
            final MediaAlbumUi.Album album = albums.albumOf(last.id);
            if (album != null)
            {
                return albumLine(context, album, "");
            }
            final int picture = isFile(last) ? at
                                : ChatCaptionHelper.caption_file_position(context, rows, at, albums);
            if (picture >= 0)
            {
                final Message file = rows.get(picture);
                final ChatListUiHelper.Preview own = own(context, file);
                if (isPicture(own))
                {
                    return pictureLine(context, file, ChatCaptionHelper.caption_row(context, rows, picture, albums),
                                       own);
                }
                if (file.id == last.id)
                {
                    return new Line(last, null, own);
                }
            }
        }
        return new Line(last, null, own(context, last));
    }

    /** The line of a group, or of a place of it, whose last message is {@code last}, among {@code log} around it. */
    static Line group(final Context context, final List<GroupMessage> log, final GroupMessage last)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        boolean found = false;
        for (final GroupMessage m : (log == null) ? Collections.<GroupMessage>emptyList() : log)
        {
            if ((m != null) && (MediaAlbumUi.positionOf(rows, m.id) < 0))
            {
                rows.add(m);
                found |= (m.id == last.id);
            }
        }
        if (!found)
        {
            rows.add(last);
        }
        // In the order the group's conversation shows them (GroupMessageListFragment).
        GroupMessageLayoutHelper.sortMessagesForChatDisplay(rows);
        final int at = MediaAlbumUi.positionOf(rows, last.id);
        final MediaAlbumUi.Index albums = new MediaAlbumUi.Index(null, rows, true);
        final MediaAlbumUi.Album album = albums.albumOf(last.id);
        if (album != null)
        {
            final Object first = album.present().isEmpty() ? album.caption : album.present().get(0);
            return albumLine(context, album, (first instanceof GroupMessage)
                                             ? ChatListUiHelper.group_message_author(context, (GroupMessage) first)
                                             : "");
        }
        final int picture = isFile(last) ? at
                            : ChatCaptionHelper.is_merged_group_caption(context, rows, at, albums) ? (at - 1) : -1;
        if (picture >= 0)
        {
            final GroupMessage file = rows.get(picture);
            final ChatListUiHelper.Preview own = ChatListUiHelper.air_group_preview_parts(context, file);
            if (isPicture(own))
            {
                return pictureLine(context, file,
                                   ChatCaptionHelper.group_caption_row(context, rows, picture, albums), own);
            }
            if (file.id == last.id)
            {
                return new Line(last, null, own);
            }
        }
        return new Line(last, null, ChatListUiHelper.air_group_preview_parts(context, last));
    }

    /**
     * {@code log} and {@code last}, each once, in the order of the conversation (MessageListFragment.get_messages):
     * by the time each was sent, a person's text that came live where it came (DirectTextPlace), without the
     * messages past their end (AutoDeleteFriend).
     */
    static List<Message> inLogOrder(@Nullable final List<Message> log, final Message last)
    {
        final List<Message> rows = new ArrayList<>();
        boolean found = false;
        for (final Message m : (log == null) ? Collections.<Message>emptyList() : log)
        {
            if ((m != null) && (MediaAlbumUi.positionOf(rows, m.id) < 0))
            {
                rows.add(m);
                found |= (m.id == last.id);
            }
        }
        if (!found)
        {
            rows.add(last);
        }
        Collections.sort(rows, SENT);
        return AutoDeleteFriend.shown(DirectTextPlace.inLogOrder(rows));
    }

    /** The line of a person's message itself (owner task 4: an album says its caption, or "Album: 5 photos"). */
    private static ChatListUiHelper.Preview own(final Context context, final Message last)
    {
        final String album = MediaAlbumUi.listPreview(context, last);
        return (album != null) ? ChatListUiHelper.air_message_preview(context, album, null)
                               : ChatListUiHelper.air_message_preview(context, HelperCall.shownText(context, last),
                                                                      last.filename_fullpath);
    }

    /**
     * The line of the photo or the video {@code picture}, whose own line is {@code own} ("Photo" or "Video", its
     * glyph, its member in a group): the words of its {@code caption}, else what it is.
     */
    private static Line pictureLine(final Context context, final Object picture, @Nullable final Object caption,
                                    final ChatListUiHelper.Preview own)
    {
        return new Line(picture, caption, said(own.author, own.media, own.text, wordsOf(context, caption)));
    }

    /** The line of an album: its glyph whatever it holds, the words of its caption, else "Album: 5 photos". */
    private static Line albumLine(final Context context, final MediaAlbumUi.Album album, final String author)
    {
        final List<Object> here = album.present();
        final String kind = MediaAlbum.albumText(album.grid.shape.count, album.grid.shape.videos,
                                                 MediaAlbumUi.words(context));
        return new Line(here.isEmpty() ? album.caption : here.get(0), album.caption,
                        said(author, AirModel.PreviewMedia.ALBUM, kind, wordsOf(context, album.caption)));
    }

    /** Rule 3: a caption with no words is none: the line says what it is, and a screen reader hears that alone. */
    private static ChatListUiHelper.Preview said(final String author, final AirModel.PreviewMedia media,
                                                 final String kind, @Nullable final String words)
    {
        return (words == null)
               ? new ChatListUiHelper.Preview(author, kind, media)
               : new ChatListUiHelper.Preview(author, ChatListUiHelper.cut_preview(words), media, kind);
    }

    /** The words of a caption on the line (rules 1 to 4), as the conversation shows them; null for none. */
    @Nullable
    private static String wordsOf(final Context context, @Nullable final Object caption)
    {
        final String shown = (caption == null) ? null : MediaAlbumUi.shownText(context, caption);
        return (shown == null) ? null : ChatListUiHelper.line_words(context, shown);
    }

    private static boolean isPicture(final ChatListUiHelper.Preview own)
    {
        return (own.media == AirModel.PreviewMedia.PHOTO) || (own.media == AirModel.PreviewMedia.VIDEO);
    }

    private static boolean isFile(@Nullable final Object row)
    {
        if (row instanceof Message)
        {
            return ((Message) row).TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
        }
        return (row instanceof GroupMessage) && (((GroupMessage) row).TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value);
    }
}
