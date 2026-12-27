package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.9): the words and the map of each whole of a group, by the row of its
 * first part. A whole is the parts of one message that went or came after their map (02 6E, GroupWholeMap). Its parts
 * stay rows of their own, each with its words, its id and its time, as every text of a group keeps them, and each says
 * the whole it is of: GroupMessage.whole_first, the id of the row of its first part, and whole_index, the place of its
 * part from 1; both are 0 on every other row. The whole's words and its map, as it came or as we sent it, are here:
 * not in GroupMessage, whose rows every read of a chat's log takes whole. Table {@link #TABLE}, added by step 10265 of
 * the database. A trigger of the database deletes an entry with its row, whichever way the row goes; the step sets it,
 * each start sets it again where it is missing (a table a later step rebuilds loses its own) and sweeps the entries of
 * rows gone without it, as GroupFileTailBook does. Never sent, and not in the profile backup, which carries the parts
 * as lines of their own. Each whole it binds or unbinds is shown again where it stands (GroupWholeShown.changed).
 */
final class GroupWholeBook
{
    private static final String TAG = "trifa.GroupWholeBook";

    static final String TABLE = "GroupWholeBook";

    /** Step 10265 of the database: the table, empty (one statement for run_multi_sql). */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`message_id` INTEGER PRIMARY KEY,"
                                     + " `words` TEXT NOT NULL, `map` TEXT NOT NULL)";
    /** The entry of a whole goes with the row of its first part; one statement, a trigger's body holds a ';'. */
    static final String TRIGGER_SQL = "CREATE TRIGGER IF NOT EXISTS `" + TABLE + "_of_GroupMessage` AFTER DELETE ON"
                                      + " `GroupMessage` BEGIN DELETE FROM `" + TABLE + "` WHERE `message_id` ="
                                      + " OLD.`id`; END";
    /** A whole's words and its map (Base64), over the ones it kept. */
    static final String KEEP_SQL = "INSERT OR REPLACE INTO `" + TABLE + "` (`message_id`, `words`, `map`) VALUES (?, ?,"
                                   + " ?)";
    static final String FORGET_SQL = "DELETE FROM `" + TABLE + "` WHERE `message_id` = ?";
    static final String ALL_GONE_SQL = "DELETE FROM `" + TABLE + "`";
    /** The entries whose row went by a way the trigger did not see. */
    static final String PRUNE_SQL = "DELETE FROM `" + TABLE + "` WHERE NOT EXISTS (SELECT 1 FROM `GroupMessage` WHERE"
                                    + " `GroupMessage`.`id` = `" + TABLE + "`.`message_id`)";
    static final String READ_SQL = "SELECT `words`, `map` FROM `" + TABLE + "` WHERE `message_id` = ?";

    /** What the book keeps of a whole: its words and its map. */
    static final class Entry
    {
        final String words;
        final byte[] map;

        Entry(final String words, final byte[] map)
        {
            this.words = words;
            this.map = map;
        }
    }

    private GroupWholeBook()
    {
    }

    /** The trigger that deletes the entry of a whole with the row of its first part, where it is missing. */
    static void setTriggers()
    {
        if (OrmaDatabase.run_update_with_args(TRIGGER_SQL) < 0)
        {
            Log.i(TAG, "trigger:EE");
        }
    }

    /** At each start of a profile, before anything is deleted: the trigger, and the entries of gone rows swept. */
    static void start()
    {
        setTriggers();
        OrmaDatabase.run_update_with_args(PRUNE_SQL);
    }

    /** A profile imported over this one: every entry goes with every row. */
    static void everythingGone()
    {
        OrmaDatabase.run_update_with_args(ALL_GONE_SQL);
    }

    /**
     * A whole of ours as it went (docs/LONG-TEXTS.md 7.1): the row of its first part, stored, is the first of the
     * whole, and the book keeps the whole's words and its map as we sent it. Each part after it takes the row of the
     * first before it is stored (partOf).
     */
    static void ourFirst(final GroupMessage first, final String words, final byte[] map)
    {
        if (first == null || first.id <= 0 || words == null || map == null || TrifaToxService.orma == null)
        {
            return;
        }
        TrifaToxService.orma.updateGroupMessage().idEq(first.id).whole_first(first.id).whole_index(1).execute();
        first.whole_first = first.id;
        first.whole_index = 1;
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, first.id, words, Base64.getEncoder().encodeToString(map)) < 0)
        {
            Log.i(TAG, "keep:EE:" + first.id);
        }
        GroupWholeShown.changed(first.group_identifier, first.id, true);
    }

    /**
     * A whole of author as it came (docs/LONG-TEXTS.md 7.4): the rows of its parts, in their order, become one message.
     * Each says the whole it is of, the book keeps the whole's words and its map as it came, and the parts after the
     * first count as unread no more, so that the whole is unread when its first is; it is a mention of us when any of
     * its parts was, its one mark moved to its first (ChatBadgeBook). False, and nothing changed, when a row is not a
     * text of author in the group, or is a part of a whole already, or when the words are not those of its texts as
     * they are now: a whole is made of its texts as they are when its last part comes, and a text a map took that an
     * edit gave new words since makes none (docs/LONG-TEXTS.md 7.4, 7.6 rule 5). The reactions that came on its later
     * parts stand on it from then on, at its first (7.6 rule 4, oneReactions).
     */
    static boolean theirs(@Nullable final String groupId, @Nullable final String author, @Nullable final long[] rows,
                          @Nullable final String words, @Nullable final byte[] map)
    {
        if (groupId == null || author == null || rows == null || rows.length < 2 || words == null || map == null
            || TrifaToxService.orma == null)
        {
            return false;
        }
        final String group = groupId.toLowerCase(Locale.ROOT);
        final List<GroupMessage> parts = new ArrayList<>(rows.length);
        for (final long row : rows)
        {
            final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().idEq(row)
                                                                 .group_identifierEq(group).toList();
            if (found.isEmpty() || found.get(0).direction != 0 || found.get(0).whole_first != 0L
                || !author.equalsIgnoreCase(found.get(0).tox_group_peer_pubkey))
            {
                return false;
            }
            parts.add(found.get(0));
        }
        if (!Arrays.equals(wordsNow(parts), GroupTextBytes.of(words)))
        {
            return false;
        }
        for (int i = 0; i < rows.length; i++)
        {
            GroupMessage set = TrifaToxService.orma.updateGroupMessage().idEq(rows[i]).whole_first(rows[0])
                                                   .whole_index(i + 1);
            if (i > 0)
            {
                set = set.is_new(false);
            }
            set.execute();
        }
        if (OrmaDatabase.run_update_with_args(KEEP_SQL, rows[0], words, Base64.getEncoder().encodeToString(map)) < 0)
        {
            Log.i(TAG, "keep:EE:" + rows[0]);
        }
        oneMention(parts);
        oneReactions(parts);
        GroupWholeShown.changed(group, rows[0], true);
        return true;
    }

    /**
     * The words of a whole of these texts as they are now, as the receiver puts them together (GroupWholeReceiver): the
     * block of a topic of the first, then each text without its block (UTF-8); null when a text has none, or a block
     * other than that of the first.
     */
    @Nullable
    private static byte[] wordsNow(final List<GroupMessage> parts)
    {
        final ByteArrayOutputStream words = new ByteArrayOutputStream();
        byte[] block = null;
        for (final GroupMessage part : parts)
        {
            final byte[] text = GroupTextBytes.of(part.text);
            if (text == null)
            {
                return null;
            }
            final int blockBytes = GroupWholeReceiver.blockBytes(text);
            final byte[] own = Arrays.copyOf(text, blockBytes);
            if (block == null)
            {
                block = own;
                words.write(own, 0, own.length);
            }
            else if (!Arrays.equals(block, own))
            {
                return null;
            }
            words.write(text, blockBytes, text.length - blockBytes);
        }
        return words.toByteArray();
    }

    /** A whole is a mention of us when any of its parts was: one mark, on its first, kept by its place. */
    private static void oneMention(final List<GroupMessage> parts)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null)
        {
            return;
        }
        boolean later = false;
        for (int i = 1; i < parts.size(); i++)
        {
            final String place = ChatBadgeBook.groupChatOf(parts.get(i));
            final String entry = ChatBadgeBook.entryOf(parts.get(i).id);
            if (book.holdsMention(place, entry))
            {
                book.dropMention(place, entry);
                later = true;
            }
        }
        final GroupMessage first = parts.get(0);
        final String chat = ChatBadgeBook.groupChatOf(first);
        if (later && !book.holdsMention(chat, ChatBadgeBook.entryOf(first.id)))
        {
            book.addMention(chat, first.id, first.sent_timestamp, first.tox_group_peer_pubkey);
        }
    }

    /**
     * The reactions of a whole made (docs/LONG-TEXTS.md 7.6 rule 4): those that came on its later parts before it was
     * one, each on the part it named, stand on it at its first. Of each member the newest by the time it was sent
     * stands, its time with it, as HelperMessageReaction.handleIncomingGroupReaction keeps them; ours where the first
     * holds none, waiting to go as it waited on its part. KHANDAQ (MSG-46): a reaction that moves takes along when it
     * was given (HelperMessageReaction.groupReactionShownTime), and the reaction the first holds of a member, a later
     * part holding it too, moves nobody (sameReaction). The later parts keep none.
     */
    private static void oneReactions(final List<GroupMessage> parts)
    {
        final GroupMessage first = parts.get(0);
        String reactions = first.reactions;
        boolean pending = first.reactions_pending;
        final List<GroupMessage> reacted = new ArrayList<>();
        for (int i = 1; i < parts.size(); i++)
        {
            final GroupMessage part = parts.get(i);
            if (part.reactions == null || part.reactions.isEmpty())
            {
                continue;
            }
            reacted.add(part);
            for (final String actor : actorsOf(part.reactions))
            {
                final String emoji = HelperMessageReaction.actorEmoji(part.reactions, actor);
                final String held = HelperMessageReaction.actorEmoji(reactions, actor);
                final boolean none = held == null;
                final long given = (emoji == null)
                                   ? 0 : HelperMessageReaction.groupReactionShownTime(part.reactions, actor);
                if ((emoji != null) && emoji.equals(held))
                {
                    reactions = sameReaction(reactions, part.reactions, actor);
                    continue;
                }
                if (HelperMessageReaction.OWN_MARKER.equals(actor))
                {
                    if (emoji != null && none)
                    {
                        reactions = HelperMessageReaction.applyActor(reactions, actor, emoji, true);
                        if (given > 0)
                        {
                            reactions = HelperMessageReaction.withGroupReactionTimes(reactions, actor, 0, given);
                        }
                        pending |= part.reactions_pending;
                    }
                    continue;
                }
                final long time = HelperMessageReaction.groupReactionTime(part.reactions, actor);
                final long kept = HelperMessageReaction.groupReactionTime(reactions, actor);
                if ((time > kept) || ((time == kept) && (emoji != null) && none))
                {
                    reactions = HelperMessageReaction.applyActor(reactions, actor, (emoji == null) ? "" : emoji,
                                                                 emoji != null);
                    if ((time > kept) || (given > 0))
                    {
                        reactions = HelperMessageReaction.withGroupReactionTimes(reactions, actor,
                                                                                 (time > kept) ? time : 0, given);
                    }
                }
            }
        }
        if (reacted.isEmpty())
        {
            return;
        }
        TrifaToxService.orma.updateGroupMessage().idEq(first.id).reactions(reactions).reactions_pending(pending)
                            .execute();
        for (final GroupMessage part : reacted)
        {
            TrifaToxService.orma.updateGroupMessage().idEq(part.id).reactions(null).reactions_pending(false).execute();
        }
        first.reactions = reactions;
        reactionMarks(parts, reactions);
    }

    /**
     * KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): the reactions of a whole made, whose first holds the reaction
     * of the actor that the reactions of a later part ({@code part}) hold too. It is no new one: the actor keeps their
     * place under its emoji, and its chip its place. It was given at the earlier of the two times Who reacted shows
     * for it, one kept before that time was kept counting by the time of its packet (HelperMessageReaction.shownAt),
     * and the time of the actor's newest packet is the newer of the two, by which a copy of an older one changes
     * nothing. Ours as any member's.
     */
    private static String sameReaction(final String reactions, final String part, final String actor)
    {
        final long now = HelperMessageReaction.nowSeconds();
        final long kept = HelperMessageReaction.groupReactionShownAt(reactions, actor, now);
        final long other = HelperMessageReaction.groupReactionShownAt(part, actor, now);
        final long given = ((other > 0) && ((kept == 0) || (other < kept))) ? other : kept;
        final long time = HelperMessageReaction.groupReactionTime(part, actor);
        final long newest = (time > HelperMessageReaction.groupReactionTime(reactions, actor)) ? time : 0;
        if ((newest == 0) && (given == HelperMessageReaction.groupReactionShownTime(reactions, actor)))
        {
            return reactions;
        }
        return HelperMessageReaction.withGroupReactionTimes(reactions, actor, newest, given);
    }

    /**
     * Who the reactions of a row name: each who holds one on it, then each whose time it keeps, as
     * HelperMessageReaction keeps them; none where they cannot be read.
     */
    private static Set<String> actorsOf(final String reactions)
    {
        final Set<String> actors = new LinkedHashSet<>();
        try
        {
            final JSONArray entries = new JSONArray(reactions);
            for (int i = 0; i < entries.length(); i++)
            {
                final JSONObject entry = entries.getJSONObject(i);
                final JSONArray holders = entry.optJSONArray("p");
                for (int j = 0; (holders != null) && (j < holders.length()); j++)
                {
                    actors.add(holders.getString(j));
                }
                for (final Iterator<String> keys = entry.keys(); keys.hasNext(); )
                {
                    final JSONObject times = entry.optJSONObject(keys.next());
                    for (final Iterator<String> timed = (times == null) ? null : times.keys();
                         (timed != null) && timed.hasNext(); )
                    {
                        actors.add(timed.next());
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "actorsOf:EE:" + e.getMessage());
        }
        return actors;
    }

    /**
     * The marks in the chat list of new reactions to the later parts of a whole made, of a message of ours: each goes
     * to its first, where the reaction of its member stands now (reactions), or goes where another of theirs stands
     * there, as their newest.
     */
    private static void reactionMarks(final List<GroupMessage> parts, @Nullable final String reactions)
    {
        final ChatBadgeBook book = ChatBadgeBook.get();
        if (book == null)
        {
            return;
        }
        final GroupMessage first = parts.get(0);
        for (int i = 1; i < parts.size(); i++)
        {
            final GroupMessage part = parts.get(i);
            final String entry = ChatBadgeBook.entryOf(part.id);
            for (final ChatBadges.Mark mark : book.marks(ChatBadgeBook.groupChatOf(part)))
            {
                if (mark.kind != ChatBadges.Kind.REACTION || !mark.entry.equals(entry))
                {
                    continue;
                }
                ChatBadgeBook.groupReactionChanged(part, true, mark.actor, null);
                if (mark.emoji.equals(HelperMessageReaction.actorEmoji(reactions, mark.actor)))
                {
                    ChatBadgeBook.groupReactionChanged(first, true, mark.actor, mark.emoji);
                }
            }
        }
    }

    /** The row of the part k, from 0, of the whole whose first part's row is firstId, before the row is stored. */
    static void partOf(final GroupMessage row, final long firstId, final int k)
    {
        row.whole_first = firstId;
        row.whole_index = k + 1;
    }

    /**
     * The whole whose first part's row is firstId is no whole any more (docs/LONG-TEXTS.md 7.1, a part of a text sent
     * now refused, GroupWholeSend.sendText; 7.6 rule 5, an edit of a part of a whole of a member,
     * HelperMessageEdit.handleIncomingGroupEdit; 7.6 rule 3, a delete of any part of a whole, takeApart): the rows of
     * its parts are messages of their own, and the book forgets it.
     * Its rows are read by their first wherever they were stored: the later parts of a whole the history put together
     * may stand before it, as the long part of a serve goes newest first (docs/LONG-TEXTS.md 7.5). A whole that
     * waited, refused as the queue sends it, stays one (GroupRefusedRows).
     */
    static void unbind(@Nullable final String groupId, final long firstId)
    {
        if (groupId == null || firstId <= 0 || TrifaToxService.orma == null)
        {
            return;
        }
        TrifaToxService.orma.updateGroupMessage().group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                            .whole_firstEq(firstId).whole_first(0).whole_index(0).execute();
        OrmaDatabase.run_update_with_args(FORGET_SQL, firstId);
        GroupWholeShown.changed(groupId, firstId, false);
    }

    /**
     * A delete of any part of a whole is the delete of the whole (docs/LONG-TEXTS.md 7.6 rule 3): row went, and its
     * whole is no whole any more. The rows of its other parts, read by their first wherever they were stored, in the
     * order of their places, each a message of its own from now on (unbind): the book forgets the whole and the
     * history serves no map of it. Its caller takes each of them as the delete of row took it, each with a tombstone
     * of its own. None for a row of no whole or of one whose other parts went, and none where they cannot be read.
     */
    static List<GroupMessage> takeApart(@Nullable final GroupMessage row)
    {
        final List<GroupMessage> others = new ArrayList<>();
        if (row == null || row.whole_first <= 0L || row.group_identifier == null || TrifaToxService.orma == null)
        {
            return others;
        }
        try
        {
            for (final GroupMessage part : TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(
                    row.group_identifier.toLowerCase(Locale.ROOT)).whole_firstEq(row.whole_first).toList())
            {
                if (part.id != row.id)
                {
                    others.add(part);
                }
            }
            if (others.isEmpty())
            {
                return others;
            }
            others.sort((a, b) -> Integer.compare(a.whole_index, b.whole_index));
            unbind(row.group_identifier, row.whole_first);
        }
        catch (Exception e)
        {
            Log.i(TAG, "takeApart:EE:" + e.getMessage());
            return new ArrayList<>();
        }
        for (final GroupMessage part : others)
        {
            part.whole_first = 0L;
            part.whole_index = 0;
        }
        return others;
    }

    /**
     * Whether the row, read before, was a part of a whole that went with another of its parts since (docs/LONG-TEXTS.md
     * 7.6 rule 3): it says a whole, and no row of its id is stored now. A delete that read its rows before the first of
     * them went, as the moderation reads the messages of a member, finds the other parts of a whole gone with it, and
     * takes them no second time. False where it cannot be read.
     */
    static boolean wentWithItsWhole(@Nullable final GroupMessage row)
    {
        if (row == null || row.whole_first <= 0L || TrifaToxService.orma == null)
        {
            return false;
        }
        try
        {
            return TrifaToxService.orma.selectFromGroupMessage().idEq(row.id).toList().isEmpty();
        }
        catch (Exception e)
        {
            Log.i(TAG, "wentWithItsWhole:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * The rows of the other parts of each whole that a row of ids is a part of, not among ids (docs/LONG-TEXTS.md 7.6
     * rule 3): Delete for me and Delete for everyone take each part of a whole chosen, which the log shows as one
     * message where its first part stands. Each whole's in the order of their places, the wholes in the order of the
     * rows of ids; none where they cannot be read.
     */
    static List<Long> otherPartIds(@Nullable final List<Long> ids)
    {
        final Set<Long> out = new LinkedHashSet<>();
        if (ids == null || ids.isEmpty() || TrifaToxService.orma == null)
        {
            return new ArrayList<>(out);
        }
        try
        {
            final Set<Long> chosen = new HashSet<>(ids);
            final Set<Long> firsts = new HashSet<>();
            for (final Long id : ids)
            {
                if (id == null)
                {
                    continue;
                }
                final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
                if (found.isEmpty() || found.get(0).whole_first <= 0L || found.get(0).group_identifier == null
                    || !firsts.add(found.get(0).whole_first))
                {
                    continue;
                }
                final List<GroupMessage> parts = new ArrayList<>(TrifaToxService.orma.selectFromGroupMessage()
                        .group_identifierEq(found.get(0).group_identifier.toLowerCase(Locale.ROOT))
                        .whole_firstEq(found.get(0).whole_first).toList());
                parts.sort((a, b) -> Integer.compare(a.whole_index, b.whole_index));
                for (final GroupMessage part : parts)
                {
                    if (!chosen.contains(part.id))
                    {
                        out.add(part.id);
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "otherPartIds:EE:" + e.getMessage());
            return new ArrayList<>();
        }
        return new ArrayList<>(out);
    }

    /**
     * The row a reaction (0x43) to row stands on (docs/LONG-TEXTS.md 7.6 rule 4): for a later part of a whole the book
     * keeps, the row of its first part, where the whole stands; else row itself, as for a row whose first cannot be
     * read. A reaction names the first part of a whole; one that names another part, as a client before this version
     * may send one, stands on the whole.
     */
    @Nullable
    static GroupMessage standsOn(@Nullable final GroupMessage row)
    {
        if (row == null || row.whole_first <= 0L || row.whole_first == row.id || TrifaToxService.orma == null)
        {
            return row;
        }
        try
        {
            if (of(row.whole_first) == null)
            {
                return row;
            }
            final List<GroupMessage> first = TrifaToxService.orma.selectFromGroupMessage().idEq(row.whole_first)
                                                                 .toList();
            return first.isEmpty() ? row : first.get(0);
        }
        catch (Exception e)
        {
            Log.i(TAG, "standsOn:EE:" + e.getMessage());
            return row;
        }
    }

    /** What the book keeps of the whole whose first part's row is firstId, or null. */
    @Nullable
    static Entry of(final long firstId)
    {
        final List<Object[]> rows = OrmaDatabase.run_query_rows_with_args(READ_SQL, 2, firstId);
        if (rows.isEmpty() || !(rows.get(0)[0] instanceof String) || !(rows.get(0)[1] instanceof String))
        {
            return null;
        }
        try
        {
            return new Entry((String) rows.get(0)[0], Base64.getDecoder().decode((String) rows.get(0)[1]));
        }
        catch (IllegalArgumentException e)
        {
            Log.i(TAG, "read:EE:" + firstId);
            return null;
        }
    }
}
