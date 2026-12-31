package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.luseen.autolinklibrary.EmojiTextViewLinks;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.MainActivity.PREF__global_font_size;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_TEXT_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;

/**
 * KHANDAQ: Telegram-style media captions (parity with iOS ChatPrivateController "captionMessage").
 * The wire format is unchanged — a captioned photo is still a FILE message followed by a plain TEXT
 * message. A TEXT that arrives right after a FILE (same direction / same group sender, within a
 * short window) is treated as that file's caption: it renders INSIDE the media bubble and its own
 * standalone row is collapsed. Merge only happens while the file row actually shows an inline media
 * preview, otherwise the caption stays a normal bubble (mirrors iOS isFileDisplayedInline).
 */
public class ChatCaptionHelper
{
    static final long CAPTION_WINDOW_MS = 5000;

    // sender clocks and receive clocks must not be mixed: an incoming msgV3 TEXT can carry the
    // sender's timestamp while the FILE row carries receive time (or vice versa). Accept the pair
    // if EITHER metric places the text 0..5s after the file.
    // KHANDAQ (QA 02.10): 0 means "not set" and must never match. An outgoing FILE row never gets a
    // rcvd_timestamp and an outgoing TEXT keeps 0 until the peer's receipt, so ANY text sent after a
    // photo (a minute later, say) counted as "0 s apart" and was folded into the photo as its caption.
    // The receipt then set the text's timestamp, the text row re-rendered on its own, and the photo
    // above still showed it — the same text twice until the chat was reopened.
    static boolean within_window(final long file_ts, final long text_ts)
    {
        if ((file_ts <= 0) || (text_ts <= 0))
        {
            return false;
        }
        final long delta = text_ts - file_ts;
        return (delta >= 0) && (delta <= CAPTION_WINDOW_MS);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): of {@code ours}, rows of ours of one chat in the order of their sent
     * times, the rows of the caption of the file at {@code at} and of the parts it goes on in: from the row after the
     * file on, as long as each follows the one before it, the file first, by the rule of its chat ({@code follows}:
     * DirectCaptionHold.captionRowsAfter with a person, GroupCaptionRows.captionRowsAfter in a group). Empty when
     * {@code at} is no place in {@code ours}.
     */
    static <T> List<T> caption_rows_after(@Nullable final List<T> ours, final int at, final BiPredicate<T, T> follows)
    {
        final List<T> rows = new ArrayList<>();
        if ((ours == null) || (at < 0) || (at >= ours.size()))
        {
            return rows;
        }
        T before = ours.get(at);
        for (int next = at + 1; next < ours.size(); next++)
        {
            final T row = ours.get(next);
            if (!follows.test(before, row))
            {
                break;
            }
            rows.add(row);
            before = row;
        }
        return rows;
    }

    // ---------------------------------- 1:1 chats ----------------------------------

    static boolean is_caption_pair(final Message file_msg, final Message text_msg)
    {
        if ((file_msg == null) || (text_msg == null))
        {
            return false;
        }
        if (file_msg.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return false;
        }
        if (text_msg.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return false;
        }
        if ((text_msg.text == null) || (text_msg.text.trim().length() == 0))
        {
            return false;
        }
        // a shared location renders as its own map bubble — never fold it into the
        // previous media's caption (iOS parity: `LocationMessage.parse(text) == nil`)
        if (HelperLocationMessage.parse(text_msg.text) != null)
        {
            return false;
        }
        // KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a text forwarded right after a picture stands
        // under its own line "Forwarded from", never as the picture's caption.
        if (HelperMessageEdit.isForwarded(HelperMessageEdit.directEditBody(text_msg.text)))
        {
            return false;
        }
        // KHANDAQ (15.12.2026, inbox #171, section 5.1): a file forwarded with its line takes its caption from the line
        // (ForwardLineUi), never from the text after it; and the line of a forwarded file, its header alone too, is
        // the caption of no other picture.
        if (ForwardLine.saysALineFollows(file_msg.ft_id_anchor_hex) || ForwardLine.isLineTag(text_msg.msg_idv3_hash))
        {
            return false;
        }
        if (text_msg.direction != file_msg.direction)
        {
            return false;
        }
        if (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(text_msg.tox_friendpubkey))
        {
            return false;
        }
        if (within_window(file_msg.sent_timestamp, text_msg.sent_timestamp))
        {
            return true;
        }
        // On an OUTGOING 1:1 row rcvd_timestamp is the peer's receipt time (never set on a FILE, and
        // stored in seconds in Favorites), not when the row was written — a caption we send is paired
        // by sent_timestamp alone, only incoming rows may fall back to the receive clock.
        return (file_msg.direction == 0) && within_window(file_msg.rcvd_timestamp, text_msg.rcvd_timestamp);
    }

    /**
     * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): whether {@code text_msg}, a person's words that the log
     * stands right BEFORE their file, are its caption all the same: they came 0 to 5 s after the file came, and no
     * later than 5 s after the second they say (they did not wait), and are a caption by is_caption_pair otherwise. The
     * log stands a person's text that came more than 2 s after the start of its second at that second
     * (DirectTextPlace), so a caption that came a moment after its photo stood over it, a text of its own. Words that
     * came before the file never are its caption; nor are ours, which stand where we sent them.
     */
    static boolean is_late_caption_pair(final Message file_msg, final Message text_msg)
    {
        return (file_msg != null) && (text_msg != null) && (file_msg.direction == 0) && (text_msg.sent_timestamp > 0)
               && (text_msg.rcvd_timestamp - text_msg.sent_timestamp <= CAPTION_WINDOW_MS)
               && within_window(file_msg.rcvd_timestamp, text_msg.rcvd_timestamp)
               && is_caption_pair(file_msg, text_msg);
    }

    /**
     * KHANDAQ (14.12.2026, inbox #163): whether the chat draws {@code text}, the row right after {@code file}, under it
     * as its caption (is_merged_caption, without the album that draws its own).
     */
    static boolean draws_as_caption(final Context c, final Message file, final Message text)
    {
        return is_caption_pair(file, text) && file_shows_inline_media(c, file);
    }

    // KHANDAQ (QA live, F3): whether a 1:1 file row shows its photo or video inline in this transfer state,
    // as the row holders and AirFileEntry draw it: ours from the moment it is sent until it is cancelled
    // (iOS isFileDisplayedInline: outgoing, or ready), theirs once it is here. Ours used to merge only
    // once delivered, so right after sending the caption stood as an entry of its own under the photo,
    // and was folded into it (styled differently) by a later rebind.
    static boolean shows_media_inline(final int direction, final int state, final long filedb_id,
                                      final long filetransfer_id)
    {
        if (direction == 1)
        {
            // a cancelled send (over, no file row) draws a file row, not its photo
            return (state != TOX_FILE_CONTROL_CANCEL.value) || (filedb_id != -1);
        }
        // theirs: by the rule MessagelistAdapter picks the row holder with
        return HelperFiletransfer.incoming_file_is_here(state, filedb_id, filetransfer_id);
    }

    static boolean file_shows_inline_media(final Context c, final Message m)
    {
        if ((m == null) || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value))
        {
            return false;
        }
        // KHANDAQ (task 26): a circle has no caption; a text after it stays a text.
        if (CircleRows.direct(m) != null)
        {
            return false;
        }
        // KHANDAQ (task 24, docs/LARGE-FILES.md section 11.1): a photo or a video of theirs before its bytes stands in
        // the box of its kind, by its name, and its caption under it, as under a picture.
        // KHANDAQ (ANR, 17.12.2026): whole by its facts on the main thread (FileRowFacts.complete): every bind of a
        // file row and of the text after it asked FileDB and the store here (the walk caught the main thread in its
        // stat in a frame of 618 ms, opening a chat of 55 files).
        if ((m.direction == 0)
            && (!shows_media_inline(m.direction, m.state, m.filedb_id, m.filetransfer_id)
                || !FileRowFacts.complete(m)))
        {
            return AirFileEntry.beforeBytes(AirFileEntry.directFileName(m)) != null;
        }
        if (!shows_media_inline(m.direction, m.state, m.filedb_id, m.filetransfer_id))
        {
            return false;
        }
        final String mime = HelperFiletransfer.guess_message_file_mime_type(c, m);
        if (mime == null)
        {
            return false;
        }
        return mime.startsWith("image/") || mime.startsWith("video/");
    }

    static String caption_for_file(final Context c, final List<Message> items, final int pos)
    {
        final Message caption = caption_message_for_file(c, items, pos);
        return (caption == null) ? null : caption.text;
    }

    /** KHANDAQ (task 24): the text {@link #caption_for_file} shows, as its row; null for none. */
    @Nullable
    static Message caption_message_for_file(final Context c, final List<Message> items, final int pos)
    {
        return row_at(items, caption_position(c, items, pos, null));
    }

    static boolean is_merged_caption(final Context c, final List<Message> items, final int pos)
    {
        return caption_file_position(c, items, pos, null) >= 0;
    }

    /**
     * KHANDAQ (01.12.2026): as above in a chat with {@code albums}. A photo that an album draws takes no caption of its
     * own, the album draws the one of the album (MediaAlbumUi): a text right after an album without one was folded into
     * its last photo and shown by nobody.
     */
    static boolean is_merged_caption(final Context c, final List<Message> items, final int pos,
                                     final MediaAlbumUi.Index albums)
    {
        return caption_file_position(c, items, pos, albums) >= 0;
    }

    /**
     * KHANDAQ (01.12.2026, #109): the text that the row of the photo or the video at {@code pos} shows as its caption;
     * null for none.
     */
    @Nullable
    static Message caption_row(final Context c, final List<Message> items, final int pos,
                               final MediaAlbumUi.Index albums)
    {
        return row_at(items, caption_position(c, items, pos, albums));
    }

    /**
     * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): where the text stands that the photo or the video at
     * {@code pos} shows as its caption: the row right after it (is_caption_pair), or a person's words the log stood
     * right before it (is_late_caption_pair), never words that may be the caption of the picture above them; of the
     * two, the one that came first, the row after it when they came at once. -1 for none. A photo that {@code albums}
     * draws takes none, nor words it draws; without {@code albums} no album is asked.
     */
    static int caption_position(final Context c, final List<Message> items, final int pos,
                                @Nullable final MediaAlbumUi.Index albums)
    {
        try
        {
            final Message file = row_at(items, pos);
            final Message after = row_at(items, pos + 1);
            final Message before = row_at(items, pos - 1);
            final boolean forward = is_caption_pair(file, after);
            final boolean late = is_late_caption_pair(file, before);
            if ((!forward && !late) || !file_shows_inline_media(c, file) || ((albums != null) && albums.draws(file.id)))
            {
                return -1;
            }
            if (late && (!forward || (before.rcvd_timestamp < after.rcvd_timestamp))
                && ((albums == null) || !albums.draws(before.id)) && !draws_as_caption(c, row_at(items, pos - 2), before))
            {
                return pos - 1;
            }
            return forward ? (pos + 1) : -1;
        }
        catch (Exception e)
        {
            return -1;
        }
    }

    /**
     * KHANDAQ (23.12.2026): where the photo or the video stands that shows the text at {@code pos} as its caption
     * (caption_position): the row before it, or the one after it; -1 for none.
     */
    static int caption_file_position(final Context c, final List<Message> items, final int pos,
                                     @Nullable final MediaAlbumUi.Index albums)
    {
        if (caption_position(c, items, pos - 1, albums) == pos)
        {
            return pos - 1;
        }
        return (caption_position(c, items, pos + 1, albums) == pos) ? (pos + 1) : -1;
    }

    @Nullable
    private static Message row_at(final List<Message> items, final int pos)
    {
        return ((items == null) || (pos < 0) || (pos >= items.size())) ? null : items.get(pos);
    }

    static void apply_caption_state(final Context c, final List<Message> items, final int pos,
                                    final RecyclerView.ViewHolder holder, final MediaAlbumUi.Index albums)
    {
        try
        {
            final Message m = items.get(pos);
            if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                // KHANDAQ (23.12.2026): by the rule its caption's row folds by, albums too (caption_position).
                final Message caption = caption_row(c, items, pos, albums);
                show_caption(holder.itemView, (caption == null) ? null : caption.text,
                             (caption != null) && caption.edited);
                // KHANDAQ (inbox #185): a tap on "edited" shows what the caption said before.
                AirEditHistory.bindCaption(holder.itemView, caption);
            }
            else
            {
                collapse_text_row(holder, is_merged_caption(c, items, pos, albums));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // ---------------------------------- NGC groups ----------------------------------

    /**
     * KHANDAQ (01.12.2026): whether the row names its author for certain. Ours does; a row whose author is not confirmed
     * (KQ-03) is the caption only of a row like it, and takes only such a caption (same_proof).
     */
    static boolean author_confirmed(final GroupMessage m)
    {
        return (m.direction == 1)
               || !GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, m);
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): whether two rows of a group may be one, a
     * picture and its caption or the items of an album. Both name their author for certain, whoever relayed them; or
     * both name nobody and claim their author through one member that relayed both, kept for both. A row that names
     * its author and one that names nobody never are (tools/replies/reply_vectors.json, "relayed").
     */
    static boolean same_proof(final GroupMessage a, final GroupMessage b)
    {
        final boolean confirmed = author_confirmed(a);
        if (confirmed != author_confirmed(b))
        {
            return false;
        }
        if (confirmed)
        {
            return true;
        }
        final String via = relayer_of(a);
        return (via != null) && via.equals(relayer_of(b));
    }

    /**
     * KHANDAQ (GRP-29, rule 6): the member through whom a row that names nobody claims its author, the key in capitals;
     * null for a row of its author for certain, whoever relayed it, and for one kept without that member.
     */
    @Nullable
    static String relayer_of(final GroupMessage m)
    {
        if (author_confirmed(m) || !HelperGroup.is_valid_group_peer_pubkey(m.tox_group_peer_pubkey_syncer_01))
        {
            return null;
        }
        final String via = m.tox_group_peer_pubkey_syncer_01.trim().toUpperCase(Locale.ROOT);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a row of a caption its author proved claims the author
        // through the member the row of its file claims the author through, none when there is no such row.
        if (GroupBeginCaption.isCaptionRow(m) && via.equalsIgnoreCase(m.tox_group_peer_pubkey))
        {
            final GroupMessage file = GroupBeginCaption.fileOf(m);
            return (file == null) ? null : relayer_of(file);
        }
        return via;
    }

    static boolean is_group_caption_pair(final GroupMessage file_msg, final GroupMessage text_msg)
    {
        if ((file_msg == null) || (text_msg == null))
        {
            return false;
        }
        if (file_msg.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return false;
        }
        if (text_msg.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return false;
        }
        if ((text_msg.text == null) || (text_msg.text.trim().length() == 0))
        {
            return false;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3 rule 10): an event taken is a service line, and no
        // caption of a picture before it, as on iOS (ForumTopicScreens.isServiceLine).
        if (text_msg.forum_topic_taken)
        {
            return false;
        }
        if (HelperLocationMessage.parse(text_msg.text) != null)
        {
            return false;
        }
        // KHANDAQ (inbox #153): nor is a text forwarded right after a picture its caption.
        if (HelperMessageEdit.isForwarded(HelperMessageEdit.groupEditBody(text_msg.text)))
        {
            return false;
        }
        // KHANDAQ (15.12.2026, inbox #171): nor does a file forwarded with its line take another.
        if (ForwardLine.saysALineFollows(file_msg.msg_id_hash))
        {
            return false;
        }
        if (text_msg.direction != file_msg.direction)
        {
            return false;
        }
        // KHANDAQ (01.12.2026): a private message is for one member: no caption of what went to all.
        if ((file_msg.private_message != 0) || (text_msg.private_message != 0))
        {
            return false;
        }
        // groups have many senders — a caption must come from the SAME peer as the file
        if ((file_msg.tox_group_peer_pubkey == null) || (text_msg.tox_group_peer_pubkey == null)
            || (!file_msg.tox_group_peer_pubkey.equalsIgnoreCase(text_msg.tox_group_peer_pubkey)))
        {
            return false;
        }
        // KHANDAQ (GRP-29, rule 6): both of that author for certain, or both claiming them through one member.
        if (!same_proof(file_msg, text_msg))
        {
            return false;
        }
        return within_window(file_msg.sent_timestamp, text_msg.sent_timestamp)
               || within_window(file_msg.rcvd_timestamp, text_msg.rcvd_timestamp);
    }

    /** KHANDAQ (14.12.2026, inbox #163): as {@link #draws_as_caption}, in a group. */
    static boolean draws_as_group_caption(final Context c, final GroupMessage file, final GroupMessage text)
    {
        return is_group_caption_pair(file, text) && group_file_is_media_bubble(c, file);
    }

    private static boolean group_file_is_media_bubble(final Context c, final GroupMessage m)
    {
        // group FT rows always render media-shaped bubbles for image/video (incl. the
        // tap-to-download placeholder), so the caption can merge in every state.
        if ((m == null) || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value))
        {
            return false;
        }
        // KHANDAQ (task 26): a circle has no caption; a text after it stays a text.
        if (CircleRows.group(m) != null)
        {
            return false;
        }
        return HelperFiletransfer.isGroupImageMessage(c, m) || HelperFiletransfer.isGroupVideoMessage(c, m);
    }

    static String group_caption_for_file(final Context c, final List<GroupMessage> items, final int pos)
    {
        final GroupMessage caption = group_caption_message_for_file(c, items, pos);
        return (caption == null) ? null : caption.text;
    }

    /** KHANDAQ (task 24): the text {@link #group_caption_for_file} shows, as its row; null for none. */
    @Nullable
    static GroupMessage group_caption_message_for_file(final Context c, final List<GroupMessage> items, final int pos)
    {
        try
        {
            final GroupMessage file_msg = items.get(pos);
            if (!group_file_is_media_bubble(c, file_msg))
            {
                return null;
            }
            if ((pos + 1) >= items.size())
            {
                return null;
            }
            final GroupMessage next = items.get(pos + 1);
            return is_group_caption_pair(file_msg, next) ? next : null;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    static boolean is_merged_group_caption(final Context c, final List<GroupMessage> items, final int pos)
    {
        try
        {
            if (pos < 1)
            {
                return false;
            }
            final GroupMessage prev = items.get(pos - 1);
            final GroupMessage cur = items.get(pos);
            return is_group_caption_pair(prev, cur) && group_file_is_media_bubble(c, prev);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** KHANDAQ (01.12.2026): as above in a group with {@code albums}: not into a photo that an album draws. */
    static boolean is_merged_group_caption(final Context c, final List<GroupMessage> items, final int pos,
                                           final MediaAlbumUi.Index albums)
    {
        return is_merged_group_caption(c, items, pos) && !albums.draws(items.get(pos - 1).id);
    }

    /** KHANDAQ (01.12.2026, #109): as {@link #caption_row}, in a group. */
    @Nullable
    static GroupMessage group_caption_row(final Context c, final List<GroupMessage> items, final int pos,
                                          final MediaAlbumUi.Index albums)
    {
        return ((pos >= 0) && ((pos + 1) < items.size()) && is_merged_group_caption(c, items, pos + 1, albums))
               ? items.get(pos + 1) : null;
    }

    static void apply_group_caption_state(final Context c, final List<GroupMessage> items, final int pos,
                                          final RecyclerView.ViewHolder holder, final MediaAlbumUi.Index albums)
    {
        try
        {
            final GroupMessage m = items.get(pos);
            if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                final GroupMessage caption = group_caption_message_for_file(c, items, pos);
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 4 and 5): the words of the caption as its
                // text reads in a bubble and as an album reads its caption (MediaAlbumUi.shownText): after the block
                // of its topic, which is never shown, and its mentions; a block with nothing after it says so.
                // KHANDAQ (GRP-38): the members its block names drawn as in its text, in the ink of the file's bubble.
                show_caption(holder.itemView,
                             (caption == null) ? null : GroupMessageLayoutHelper.plainTextForMessage(c, caption),
                             GroupCaption.of(m, caption), (caption != null) && caption.edited);
                AirEditHistory.bindCaption(holder.itemView, caption); // inbox #185
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): under a caption of ours that did not
                // go with its file, the mark of a message that did not go.
                show_not_sent(holder.itemView, GroupBeginCaption.notSentWith(m, caption));
            }
            else
            {
                collapse_text_row(holder, is_merged_group_caption(c, items, pos, albums));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (GRP-38, DESIGN-group-contacts-private-mentions.md section 3, Showing): what the caption of a file of a
     * group draws its mentions by: its group, the members its block names, and the fill of the bubble of its file,
     * whose ink they take.
     */
    static final class GroupCaption
    {
        final String group;
        @Nullable
        final List<GroupMentionHelper.MentionEntry> mentions;
        final AirBubbleFill fill;

        private GroupCaption(final String group, @Nullable final List<GroupMentionHelper.MentionEntry> mentions,
                             final AirBubbleFill fill)
        {
            this.group = group;
            this.mentions = mentions;
            this.fill = fill;
        }

        /** The row {@code caption}, the caption of the file {@code file} of a group; null for none or no group. */
        @Nullable
        static GroupCaption of(@Nullable final GroupMessage file, @Nullable final GroupMessage caption)
        {
            if ((file == null) || (caption == null) || (caption.text == null) || (caption.group_identifier == null))
            {
                return null;
            }
            return new GroupCaption(caption.group_identifier, GroupMentionHelper.parse(caption.text).mentions,
                                    AirTranscript.fillOf(file, false));
        }
    }

    // ---------------------------------- view plumbing ----------------------------------

    /** The caption under a photo of this file row; none when null or blank. Also the caption of an album (MediaAlbumUi). */
    static void show_caption(final View itemView, final String caption)
    {
        show_caption(itemView, caption, false);
    }

    /** KHANDAQ (task 24): as above; {@code edited}, the caption was edited, and the time says so, as a text's does. */
    static void show_caption(final View itemView, final String original, final boolean edited)
    {
        show_caption(itemView, original, null, edited);
    }

    /**
     * KHANDAQ (GRP-38): as above; {@code group}, the caption of a file of a group, whose mentions are drawn as those of
     * a text of the group (GroupMentionHelper.showWords); null in a chat with a person and for the line of a forward.
     */
    static void show_caption(final View itemView, final String original, @Nullable final GroupCaption group,
                             final boolean edited)
    {
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): no mark of a caption that did not go, until the
        // caller that knows it shows it (show_not_sent); an entry drawn again never keeps that of another row.
        show_not_sent(itemView, false);
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): as drawn, without the emoji the rules hide; one with nothing left goes.
        final String caption = original == null ? null : KhandaqEmojiShown.lineOrNothing(original);
        final boolean shown = (caption != null) && (caption.trim().length() > 0);
        final TextView editedView = itemView.findViewById(R.id.air_entry_edited);
        if (editedView != null)
        {
            // Its words are the layout's (message_edited_marker), as the time's place is.
            editedView.setVisibility(shown && edited ? View.VISIBLE : View.GONE);
        }
        final EmojiTextViewLinks tv = itemView.findViewById(R.id.ft_caption_text);
        if (tv == null)
        {
            return;
        }
        if (!shown)
        {
            tv.setVisibility(View.GONE);
            return;
        }
        // KHANDAQ (MSG-17): the links of a caption are those of a text (docs/LINKS.md section 16): a web address where
        // WebAddress starts and ends it, an e-mail address and a tox: ID, each opened after the question a text asks
        // (AirLinkQuestion). Its view linked web addresses itself before (android:autoLink="web"), by Linkify's rules:
        // a sign of the sentence was taken in, a bracket the address opened was left out, a domain without a scheme was
        // a link, and a tap opened it without asking.
        final Context context = tv.getContext();
        // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): a caption a search finds shows its places, as a text does.
        final String query = ChatSearchMarks.queryOf(context);
        if (group != null)
        {
            // KHANDAQ (GRP-38, DESIGN-group-contacts-private-mentions.md section 3): the caption of a file of a group
            // shows its words as a text of the group does: its links, and the members its block names bold, a tap
            // opening that member. A mention keeps the ink it is drawn in, so the view takes the inks of the bubble
            // first, as the words of a text do (AirTranscript.beforeGroupText); its entry gives them again after
            // (AirFileEntry).
            AirTranscript.inkWords(tv, group.fill);
            GroupMentionHelper.showWords(tv, caption, group.mentions, group.group, query,
                                         GroupMessageBubbleTextHelper.createAutoLinkListener(context, group.group));
        }
        else
        {
            tv.setCustomRegex(TOXURL_PATTERN);
            tv.addAutoLinkMode(ChatLinkModes.words());
            tv.setAutoLinkOnClickListener((mode, matched) -> AirLinkQuestion.open(context, mode, matched));
            // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 2): a caption is formatted as a text is.
            tv.formatNextWords(null);
            if (query != null)
            {
                tv.setAutoLinkTextHighlight(caption, query);
            }
            else
            {
                tv.setAutoLinkText(caption);
            }
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, MESSAGE_TEXT_SIZE[PREF__global_font_size]);
        // KHANDAQ (#emoji-caption): render the caption with the app's Google-sprite emoji (ft_caption_text
        // is now an EmojiTextViewLinks, not a plain TextView that fell back to the device font) and boost a
        // single-emoji caption to the sticker size — so 🦍 sent with a photo shows the SAME emoji the user
        // typed, at a readable size, instead of a tiny device-native glyph that looked like a different one.
        ChatBubbleUiHelper.configure_message_emoji_size(tv, caption, PREF__global_font_size, false);
        // KHANDAQ (owner task 1, copy link): a caption with a link takes its touches itself; its long press is the
        // entry's, as that of a text is, and opens the menu. One without a link leaves them to the entry.
        final View container = itemView.findViewById(R.id.layout_message_container);
        if (container != null && tv.getMovementMethod() != null)
        {
            tv.setOnLongClickListener(v -> container.performLongClick());
        }
        tv.setVisibility(View.VISIBLE);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): under the words of the caption
     * {@link #show_caption} shows in {@code itemView}, the mark of a message that did not go and its words, for a
     * caption of ours that did not go with its file ({@code notSent}, GroupBeginCaption.notSentWith); TalkBack then
     * says its words and "not sent" as one (spokenNotSent). Nothing for any other caption, for none shown, and in a
     * layout without the mark.
     */
    static void show_not_sent(final View itemView, final boolean notSent)
    {
        final TextView words = itemView.findViewById(R.id.ft_caption_text);
        final View mark = itemView.findViewById(R.id.air_caption_not_sent);
        final boolean shown = notSent && (words != null) && (words.getVisibility() == View.VISIBLE) && (mark != null);
        if (words != null)
        {
            words.setTag(R.id.air_caption_not_sent, shown ? Boolean.TRUE : null);
        }
        if (mark != null)
        {
            mark.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): what TalkBack says of the caption {@code words}
     * shows while it has the mark of one that did not go (show_not_sent): its words and "not sent", as one; null for a
     * caption without it and for none shown.
     */
    @Nullable
    static String spokenNotSent(final Context context, @Nullable final TextView words, final SpokenJoin join)
    {
        if ((words == null) || (words.getVisibility() != View.VISIBLE)
            || !Boolean.TRUE.equals(words.getTag(R.id.air_caption_not_sent)))
        {
            return null;
        }
        final CharSequence said = words.getText();
        if ((said == null) || said.toString().trim().isEmpty())
        {
            return null;
        }
        return said + join.parts + context.getString(R.string.air_delivery_failed);
    }

    private static void collapse_text_row(final RecyclerView.ViewHolder holder, final boolean collapse)
    {
        collapse_row(holder.itemView, collapse);
    }

    /** A row at no height, or back at its own when it was; also a row a media album holds (MediaAlbumUi). */
    static void collapse_row(final View v, final boolean collapse)
    {
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null)
        {
            return;
        }
        if (collapse)
        {
            lp.height = 0;
            v.setVisibility(View.GONE);
        }
        else if (lp.height == 0)
        {
            // recycled holder that was collapsed before — restore
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            v.setVisibility(View.VISIBLE);
        }
        v.setLayoutParams(lp);
    }
}
