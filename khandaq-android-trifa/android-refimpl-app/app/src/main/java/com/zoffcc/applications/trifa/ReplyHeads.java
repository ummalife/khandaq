package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, as it goes out and as the line over the quote shows
 * it (docs/NAMES.md §9). The cases the clients share: "heads" in tools/replies/reply_vectors.json.
 */
final class ReplyHeads
{
    /** What the clients up to 0.2.98 wrote in place of a name they did not have. */
    private static final String[] UNKNOWN_WORDS = {"Unknown", "Неизвестно", "غير معروف", "未知"};
    /** What a client shows in place of the name of whoever uses it, as names are compared by their look. */
    private static final Set<String> SELF_WORDS = lookOf("You", "Вы", "أنت", "你");
    /** What the clients write for a photo, a video, a sound, a voice message and a file without a name. */
    private static final Set<String> FILE_LABELS = new HashSet<>(Arrays.asList(
            "Photo", "Video", "Audio", "Voice message", "File",
            "Фото", "Видео", "Аудио", "Голосовое сообщение", "Файл",
            "صورة", "فيديو", "صوت", "رسالة صوتية", "ملف",
            "照片", "视频", "音频", "语音消息", "文件",
            // KHANDAQ (task 26): a circle, docs/VIDEO-MESSAGES.md section 8.
            "Video message", "Видеосообщение", "رسالة فيديو", "视频消息"));
    /** KHANDAQ (task 26): the words a circle is quoted by, in the languages of section 8. */
    private static final Set<String> CIRCLE_LABELS = new HashSet<>(Arrays.asList(
            "Video message", "Видеосообщение", "رسالة فيديو", "视频消息"));
    /** And for an album, "#" for a number. */
    private static final List<AlbumLabel> ALBUM_LABELS = Arrays.asList(
            new AlbumLabel("Album: ", Arrays.asList("# photo", "# photos"), ", ", Arrays.asList("# video", "# videos")),
            new AlbumLabel("Альбом: ", Collections.singletonList("# фото"), ", ",
                           Collections.singletonList("# видео")),
            new AlbumLabel("ألبوم: ", Arrays.asList("# صورة", "صورة واحدة", "صورتان", "# صور"), "، ",
                           Arrays.asList("# فيديو", "فيديو واحد", "فيديوهان", "# فيديوهات")),
            new AlbumLabel("相册：", Collections.singletonList("# 张照片"), "，",
                           Collections.singletonList("# 个视频")));
    private static final Pattern NUMBER = Pattern.compile("\\p{Nd}+");

    private ReplyHeads()
    {
    }

    /** The label of an album in one language: how it opens, what it holds, and what joins the two. */
    private static final class AlbumLabel
    {
        final String opens;
        final List<String> photos;
        final String joins;
        final List<String> videos;

        AlbumLabel(final String opens, final List<String> photos, final String joins, final List<String> videos)
        {
            this.opens = opens;
            this.photos = photos;
            this.joins = joins;
            this.videos = videos;
        }

        boolean says(final String words)
        {
            if (!words.startsWith(opens))
            {
                return false;
            }
            final String holds = words.substring(opens.length());
            final int joint = holds.indexOf(joins);
            return photos.contains(holds) || videos.contains(holds)
                   || ((joint >= 0) && photos.contains(holds.substring(0, joint))
                       && videos.contains(holds.substring(joint + joins.length())));
        }
    }

    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 6): a photo or a video near the time of a head, as a quote
     * names it when it shows no caption: of its kind, or the label of its album.
     */
    static final class Picture
    {
        final boolean video;
        /** The items of its album, and its videos; 0 for a picture of no album. */
        final int albumCount;
        final int albumVideos;
        /** The items of its album say that it has a caption. */
        final boolean albumHasCaption;
        /** Its date as the marks of the messages deleted here date one (ReplyTargetTombstones). */
        final long dateMs;

        Picture(final boolean video, final int albumCount, final int albumVideos, final boolean albumHasCaption,
                final long dateMs)
        {
            this.video = video;
            this.albumCount = albumCount;
            this.albumVideos = albumVideos;
            this.albumHasCaption = albumHasCaption;
            this.dateMs = dateMs;
        }

        boolean ofAlbum()
        {
            return albumCount > 0;
        }

        /** Its label in the words of this device: "Photo", "Video", "Album: 2 photos". */
        String label(final Context context)
        {
            if (ofAlbum())
            {
                return MediaAlbum.albumText(albumCount, albumVideos, MediaAlbumUi.words(context));
            }
            return context.getString(video ? R.string.media_label_video : R.string.media_label_photo);
        }

        /** A file of a name, an item of an album by its tag: null for a file that is no photo nor video. */
        @Nullable
        static Picture of(@Nullable final MediaAlbum.Tag tag, @Nullable final String name, final long dateMs)
        {
            if (tag != null)
            {
                return new Picture(false, tag.count, tag.videos, tag.hasCaption, dateMs);
            }
            final String mime = (name == null) ? null : HelperFiletransfer.guess_mime_type_from_filename(name);
            if (mime == null)
            {
                return null;
            }
            if (mime.startsWith("image/"))
            {
                return new Picture(false, 0, 0, false, dateMs);
            }
            return mime.startsWith("video/") ? new Picture(true, 0, 0, false, dateMs) : null;
        }
    }

    /** A message dated near the time of a head. */
    static final class Near
    {
        final ReplyTargetMatcher.Row row;
        /** We sent it. */
        final boolean ours;
        /** The key of whoever it is of; of one that is not confirmed, the key it claims. */
        final String authorKey;
        /** The name that the entry of a group kept with it; null for none. */
        @Nullable
        final String keptName;
        final boolean confirmed;
        /** Said to all: not a private message of a group. */
        final boolean toAll;
        /** The names of a file, null for none of them; null for a message that is no file. */
        @Nullable
        private final List<String> fileNames;
        private final boolean ofAlbum;
        /**
         * KHANDAQ (B1): a photo or a video, when its row reads the caption under it; null for any other message, and
         * for a picture read from the database alone, which knows no caption.
         */
        @Nullable
        Picture picture;

        private Near(final ReplyTargetMatcher.Row row, final boolean ours, @Nullable final String authorKey,
                     @Nullable final String keptName, final boolean confirmed, final boolean toAll,
                     @Nullable final List<String> fileNames, final boolean ofAlbum)
        {
            this.row = row;
            this.ours = ours;
            this.authorKey = (authorKey == null) ? "" : authorKey.trim();
            this.keptName = keptName;
            this.confirmed = confirmed;
            this.toAll = toAll;
            this.fileNames = fileNames;
            this.ofAlbum = ofAlbum;
        }

        /** A message of the chat with one person: whoever sent it is certain. */
        static Near of(final Message m, final ReplyTargetMatcher.Row row)
        {
            final boolean ours = m.direction == 1;
            final boolean file = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
            return new Near(row, ours, ours ? MessageReplyHelper.ownPublicKey() : m.tox_friendpubkey, null, true, true,
                            file ? Collections.singletonList(HelperFiletransfer.display_name_from_message_text(m.text))
                                 : null,
                            file && (MediaAlbum.readTag(m.ft_id_anchor_hex, MediaAlbum.Where.FILE) != null));
        }

        /**
         * KHANDAQ (B1): a message of the chat with one person whose row reads the caption under a picture
         * (MessagelistAdapter): a photo or a video says what it is.
         */
        static Near withCaptions(final Message m, final ReplyTargetMatcher.Row row)
        {
            final Near near = of(m, row);
            if ((m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) && !HelperFiletransfer.isVoiceMessage(m)
                && (CircleRows.direct(m) == null))
            {
                near.picture = Picture.of(MediaAlbum.readTag(m.ft_id_anchor_hex, MediaAlbum.Where.FILE),
                                          HelperFiletransfer.display_name_from_message_text(m.text),
                                          HelperReply.replyDate(m));
            }
            return near;
        }

        /** KHANDAQ (B1): a message of a group whose row reads the caption under a picture (GroupMessagelistAdapter). */
        static Near withCaptions(final GroupMessage m, final ReplyTargetMatcher.Row row)
        {
            final Near near = of(m, row);
            if ((m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) && !HelperFiletransfer.isGroupVoiceMessage(m)
                && (CircleRows.group(m) == null))
            {
                final String name = ((m.file_name != null) && !m.file_name.isEmpty())
                                    ? m.file_name : HelperFiletransfer.display_name_from_message_text(m.text);
                near.picture = Picture.of(MediaAlbum.readTag(m.msg_id_hash, MediaAlbum.Where.FILE), name,
                                          HelperReply.replyDate(m));
            }
            return near;
        }

        /** A message of a group. */
        static Near of(final GroupMessage m, final ReplyTargetMatcher.Row row)
        {
            final boolean file = m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
            return new Near(row, m.direction == 1, m.tox_group_peer_pubkey, m.tox_group_peername,
                            ChatCaptionHelper.author_confirmed(m), m.private_message == 0,
                            file ? Arrays.asList(m.file_name,
                                                 HelperFiletransfer.display_name_from_message_text(m.text)) : null,
                            file && (MediaAlbum.readTag(m.msg_id_hash, MediaAlbum.Where.FILE) != null));
        }

        private boolean says(@Nullable final String quoted)
        {
            return ReplyTargetMatcher.sameWords(quoted, row.words());
        }

        /** Whether the words are what a client quotes this file by when it shows no caption. */
        private boolean isNamedBy(@Nullable final String quoted)
        {
            if (fileNames == null)
            {
                return false;
            }
            for (final String name : fileNames)
            {
                if (ReplyTargetMatcher.sameWords(quoted, name))
                {
                    return true;
                }
            }
            return isFileLabel(quoted) || (ofAlbum && isAlbumLabel(quoted));
        }
    }

    /** The chat a reply stands in, as the rule asks it. */
    interface Chat
    {
        /** Whether a key that ends so is ours here. */
        boolean isOurs(String tail);

        /** The key of the person or the member that ends so; null for nobody known here. */
        @Nullable
        String keyOf(String tail);

        /** How this device shows whoever has the key, by name or by label; null when what is under it is ours. */
        @Nullable
        String shown(String key, @Nullable String keptName);

        /** The messages dated within ReplyTargetMatcher.SAME_TIME_MS of the head's time, without the reply itself. */
        List<Near> near(long headMs);
    }

    /**
     * KHANDAQ (B1): whether a message of the chat dated from fromMs to toMs was deleted here (ReplyTargetTombstones).
     * KHANDAQ (MSG-47): or a person's message that came here then.
     */
    interface Deleted
    {
        boolean within(long fromMs, long toMs);
    }

    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote of a reply says now, set on it
     * (wordsNow, pictureNow): the words of the message it quotes (target) when they were edited and are not those it
     * carries; the label of a picture whose caption it quotes and that shows none now, when the items of its album say
     * that it had one or a message was deleted here in the while of its caption; else nothing, and the quote says what
     * it carries. A file it names by a label or by its name keeps them. A quote of a message deleted here says so
     * before this is asked.
     */
    static void sayWordsNow(final MessageReplyHelper.ReplyMeta reply, final Chat chat, final Deleted deleted)
    {
        reply.wordsNow = null;
        reply.pictureNow = null;
        if (reply.targetDeleted || reply.legacyQuote || (reply.sortTimestampMs <= 0L))
        {
            return;
        }
        final Near row = target(chat.near(reply.sortTimestampMs), reply);
        if ((row == null) || row.isNamedBy(reply.previewText))
        {
            return;
        }
        final String words = row.row.words();
        if (words == null)
        {
            final Picture picture = row.picture;
            if ((picture != null) && (picture.ofAlbum() ? picture.albumHasCaption
                                                        : deleted.within(picture.dateMs,
                                                                         picture.dateMs + MediaAlbum.CAPTION_WINDOW_MS)))
            {
                reply.pictureNow = picture;
            }
            return;
        }
        if (row.row.wordsEdited() && !ReplyTargetMatcher.sameWords(reply.previewText, words))
        {
            reply.wordsNow = words;
        }
    }

    /** Whether a name is one of the words that older versions wrote in place of a name; such a word is no name. */
    static boolean isUnknownWord(@Nullable final String name)
    {
        final String clean = NameRules.sanitizeIncomingName(name);
        for (final String word : UNKNOWN_WORDS)
        {
            if (word.equalsIgnoreCase(clean))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a name looks like the word that a client shows for whoever uses it (docs/NAMES.md §5.5): over a quote it
     * would be read as "You", which is said of ours alone.
     */
    static boolean isSelfWord(@Nullable final String name)
    {
        return SELF_WORDS.contains(NameRules.sharedNameKey(NameRules.sanitizeIncomingName(name)));
    }

    private static Set<String> lookOf(final String... words)
    {
        final Set<String> looks = new HashSet<>();
        for (final String word : words)
        {
            looks.add(NameRules.sharedNameKey(word));
        }
        return looks;
    }

    /** The name an author gave themselves, as a head carries it; "" for none. */
    static String carried(@Nullable final String name)
    {
        return (isUnknownWord(name) || isSelfWord(name)) ? "" : NameRules.sanitizeIncomingName(name);
    }

    static boolean isFileLabel(@Nullable final String words)
    {
        return FILE_LABELS.contains(ReplyTargetMatcher.oneLine(words));
    }

    /** KHANDAQ (task 26): whether a quote says "Video message", in any of the languages. */
    static boolean isCircleLabel(@Nullable final String words)
    {
        return CIRCLE_LABELS.contains(ReplyTargetMatcher.oneLine(words));
    }

    /**
     * KHANDAQ (task 26): the row id of the message a head quotes among {@code near}, by the rule that names its author;
     * -1 for none.
     */
    static long targetRowId(final List<Near> near, final MessageReplyHelper.ReplyMeta head)
    {
        final Near row = target(near, head);
        return (row == null) ? -1L : row.row.rowId;
    }

    static boolean isAlbumLabel(@Nullable final String words)
    {
        final String said = NUMBER.matcher(ReplyTargetMatcher.oneLine(words)).replaceAll("#");
        for (final AlbumLabel label : ALBUM_LABELS)
        {
            if (label.says(said))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Whom the line over the quote of a reply names, said in the reply: ours (authorIsSelf), the person or the member
     * with a key (authorKey, shownName), the name that came and no key (shownName), an author nobody confirmed
     * (authorUnconfirmed), or nobody known. The header stays as it came.
     */
    static void name(final MessageReplyHelper.ReplyMeta reply, final Chat chat, final boolean ourReply)
    {
        reply.authorIsSelf = false;
        reply.authorKey = null;
        reply.authorUnconfirmed = false;
        reply.shownName = "";
        if (reply.legacyQuote || isUnknownWord(reply.senderName))
        {
            return;
        }
        final String tail = MessageReplyHelper.authorTail(reply);
        // So it stays when the chat knows no more of the author, or cannot be asked.
        reply.shownName = carried(reply.senderName);
        reply.authorUnconfirmed = tail.isEmpty() && NameRules.sanitizeIncomingName(reply.senderName).isEmpty();
        if (reply.authorUnconfirmed)
        {
            final Near row = quoted(chat.near(reply.sortTimestampMs), reply);
            if (row != null)
            {
                show(reply, row.authorKey, row.ours ? null : chat.shown(row.authorKey, row.keptName));
            }
        }
        else if (chat.isOurs(tail))
        {
            if (quotesOurs(chat.near(reply.sortTimestampMs), reply, ourReply))
            {
                show(reply, null, null);
            }
        }
        else
        {
            final String key = chat.keyOf(tail);
            if (key != null)
            {
                show(reply, key, chat.shown(key, null));
            }
        }
    }

    /** The person or the member with the key, as this device shows them; ours for null. */
    private static void show(final MessageReplyHelper.ReplyMeta reply, @Nullable final String key,
                             @Nullable final String shown)
    {
        reply.authorUnconfirmed = false;
        reply.authorIsSelf = shown == null;
        reply.authorKey = (shown == null) ? null : key;
        reply.shownName = (shown == null) ? "" : shown;
    }

    /**
     * Whether a head with our key is of a message of ours for certain: it is named by more than its time, by its row in
     * a reply of ours (an id in another is of a row on the device of its author), by its words or, being a file, by its
     * name or a label of a file, in any of the languages. KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10):
     * or it was edited since, its words or a picture's caption: only its author edits it.
     */
    private static boolean quotesOurs(final List<Near> near, final MessageReplyHelper.ReplyMeta head,
                                      final boolean ourReply)
    {
        final Near row = target(near, head);
        if ((row == null) || !row.ours)
        {
            return false;
        }
        return (ourReply && (head.localMessageId == row.row.rowId)) || row.says(head.previewText)
               || row.isNamedBy(head.previewText) || row.row.wordsEdited();
    }

    /**
     * The message that a head without an author quotes: it says the words, and nobody else said them to all then; null
     * for none.
     */
    @Nullable
    private static Near quoted(final List<Near> near, final MessageReplyHelper.ReplyMeta head)
    {
        final Near row = target(near, head);
        if ((row == null) || !row.says(head.previewText))
        {
            return null;
        }
        for (final Near other : near)
        {
            if (other.toAll && other.says(head.previewText) && !other.authorKey.equalsIgnoreCase(row.authorKey))
            {
                return null;
            }
        }
        return row;
    }

    /**
     * The message of that while that a head quotes; null for none, for one whose author nobody confirmed, and for a
     * private one, which is not quoted to the group.
     */
    @Nullable
    private static Near target(final List<Near> near, final MessageReplyHelper.ReplyMeta head)
    {
        final List<ReplyTargetMatcher.Row> rows = new ArrayList<>(near.size());
        for (final Near one : near)
        {
            rows.add(one.row);
        }
        final int found = ReplyTargetMatcher.find(rows, head);
        final Near row = (found < 0) ? null : near.get(found);
        return ((row != null) && row.confirmed && row.toAll) ? row : null;
    }
}
