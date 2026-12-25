package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us that one chat
 * holds, and what its row of the list and its jump buttons make of them, as docs/DESIGN-chatlist-badges.md says and
 * tools/chatlist-badges/badge_vectors.json holds every client to. Pure: ChatBadgeBook keeps one per chat, the
 * database keeps the marks across starts. Not thread safe; the book guards it.
 */
final class ChatBadges
{
    enum Kind
    {
        REACTION(1),
        MENTION(2);

        /** As the database keeps it. */
        final int code;

        Kind(final int code)
        {
            this.code = code;
        }

        @Nullable
        static Kind of(final int code)
        {
            for (final Kind kind : values())
            {
                if (kind.code == code)
                {
                    return kind;
                }
            }
            return null;
        }
    }

    /** One mark a chat keeps: a new reaction to a message of ours, or an unread mention of us. */
    static final class Mark
    {
        final Kind kind;
        /** The message, by the key its marks are kept under (its row id in the log). */
        final String entry;
        /** When the message was written, in ms: where the log shows it. */
        final long messageMs;
        /**
         * Who: the key of who reacted, or of who wrote the mention, upper case, so that a block takes what that key
         * brought.
         */
        final String actor;
        /** The emoji of a reaction; "" for a mention. */
        final String emoji;

        Mark(final Kind kind, final String entry, final long messageMs, final String actor, final String emoji)
        {
            this.kind = kind;
            this.entry = entry == null ? "" : entry;
            this.messageMs = messageMs;
            this.actor = actor == null ? "" : actor;
            this.emoji = emoji == null ? "" : emoji;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Mark))
            {
                return false;
            }
            final Mark that = (Mark) other;
            return kind == that.kind && messageMs == that.messageMs && entry.equals(that.entry)
                   && actor.equals(that.actor) && emoji.equals(that.emoji);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(kind, entry, messageMs, actor, emoji);
        }

        @NonNull
        @Override
        public String toString()
        {
            return "Mark{" + kind + ", " + entry + ", " + actor + ", " + emoji + "}";
        }
    }

    /** What the row of a chat and its jump buttons show (state() of the reference). */
    static final class Summary
    {
        static final Summary NONE = new Summary(0, 0, "", "", 0L, 0, "", 0L);

        /** New reactions, one per person and message, and the messages they stand on. */
        final int reactions;
        final int reactedMessages;
        /** The emoji of the newest new reaction; "" for none. */
        final String emoji;
        /** The message with new reactions that stands first in the log, and its time; "" for none. */
        final String reactionTarget;
        final long reactionTargetMs;
        final int mentions;
        /** The unread mention that stands first in the log, and its time; "" for none. */
        final String mentionTarget;
        final long mentionTargetMs;

        Summary(final int reactions, final int reactedMessages, final String emoji, final String reactionTarget,
                final long reactionTargetMs, final int mentions, final String mentionTarget,
                final long mentionTargetMs)
        {
            this.reactions = reactions;
            this.reactedMessages = reactedMessages;
            this.emoji = emoji;
            this.reactionTarget = reactionTarget;
            this.reactionTargetMs = reactionTargetMs;
            this.mentions = mentions;
            this.mentionTarget = mentionTarget;
            this.mentionTargetMs = mentionTargetMs;
        }

        boolean isEmpty()
        {
            return reactions == 0 && mentions == 0;
        }

        int count(final Kind kind)
        {
            return kind == Kind.MENTION ? mentions : reactions;
        }

        String target(final Kind kind)
        {
            return kind == Kind.MENTION ? mentionTarget : reactionTarget;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Summary))
            {
                return false;
            }
            final Summary that = (Summary) other;
            return reactions == that.reactions && reactedMessages == that.reactedMessages
                   && reactionTargetMs == that.reactionTargetMs && mentions == that.mentions
                   && mentionTargetMs == that.mentionTargetMs && emoji.equals(that.emoji)
                   && reactionTarget.equals(that.reactionTarget) && mentionTarget.equals(that.mentionTarget);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(reactions, reactedMessages, emoji, reactionTarget, reactionTargetMs, mentions,
                                mentionTarget, mentionTargetMs);
        }
    }

    /** The marks in the order they came, the newest last. */
    private final List<Mark> kept = new ArrayList<>();
    /** How many marks stand on each message. */
    private final Map<String, Integer> perEntry = new HashMap<>();
    private Summary summed = Summary.NONE;

    ChatBadges()
    {
    }

    /** The marks as they were kept, the oldest first; a mark kept twice counts once. */
    ChatBadges(final List<Mark> stored)
    {
        for (final Mark mark : stored)
        {
            if (mark.entry.isEmpty())
            {
                continue;
            }
            if (mark.kind == Kind.REACTION)
            {
                // The newest of a person on a message wins, as setReaction keeps it.
                removeWhere(other -> other.kind == Kind.REACTION && other.entry.equals(mark.entry)
                                     && other.actor.equals(mark.actor));
                if (!mark.emoji.isEmpty())
                {
                    add(mark);
                }
            }
            else if (!holdsMention(mark.entry))
            {
                add(mark);
            }
        }
        sum();
    }

    /**
     * The reaction of {@code actor} to the message of ours at {@code entry} now shows {@code emoji}, or none for an
     * empty one: an emoji new from them is one new reaction, the newest (rule 2.1.3), one taken back takes theirs
     * away. The caller says only what changed on a message of ours, from a key that counts ({@link #reactionCounts}),
     * and every taking back. True when anything changed.
     */
    boolean setReaction(final String entry, final long messageMs, final String actor, @Nullable final String emoji)
    {
        if (entry == null || entry.isEmpty())
        {
            return false;
        }
        final String shown = emoji == null ? "" : emoji;
        final String who = actor == null ? "" : actor;
        for (final Mark mark : kept)
        {
            if (mark.kind == Kind.REACTION && mark.entry.equals(entry) && mark.actor.equals(who))
            {
                if (mark.emoji.equals(shown))
                {
                    return false;
                }
                break;
            }
        }
        final boolean removed = removeWhere(mark -> mark.kind == Kind.REACTION && mark.entry.equals(entry)
                                                    && mark.actor.equals(who));
        if (shown.isEmpty())
        {
            if (removed)
            {
                sum();
            }
            return removed;
        }
        add(new Mark(Kind.REACTION, entry, messageMs, who, shown));
        sum();
        return true;
    }

    /** An unread mention of us by {@code author} in the message at {@code entry}; once a message. */
    boolean addMention(final String entry, final long messageMs, final String author)
    {
        if (entry == null || entry.isEmpty() || holdsMention(entry))
        {
            return false;
        }
        add(new Mark(Kind.MENTION, entry, messageMs, author, ""));
        sum();
        return true;
    }

    boolean dropMention(final String entry)
    {
        final boolean removed = removeWhere(mark -> mark.kind == Kind.MENTION && mark.entry.equals(entry));
        if (removed)
        {
            sum();
        }
        return removed;
    }

    /** The message was seen: its marks go. */
    boolean seen(final String entry)
    {
        return drop(entry);
    }

    /** The message went (deleted, for us or for everyone): its marks go. */
    boolean drop(final String entry)
    {
        if (!holds(entry))
        {
            return false;
        }
        removeWhere(mark -> mark.entry.equals(entry));
        sum();
        return true;
    }

    /** A key blocked here: its reactions and its mentions go. */
    boolean dropActor(final String actor)
    {
        if (actor == null || actor.isEmpty())
        {
            return false;
        }
        final boolean removed = removeWhere(mark -> mark.actor.equalsIgnoreCase(actor));
        if (removed)
        {
            sum();
        }
        return removed;
    }

    /** Mark all as read of a jump button: the marks of that kind go. */
    boolean clear(final Kind kind)
    {
        final boolean removed = removeWhere(mark -> mark.kind == kind);
        if (removed)
        {
            sum();
        }
        return removed;
    }

    /** The history cleared, the chat or the group gone: every mark goes. */
    boolean clear()
    {
        if (kept.isEmpty())
        {
            return false;
        }
        kept.clear();
        perEntry.clear();
        sum();
        return true;
    }

    /** Whether a mark stands on the message: a set lookup, for each row of the open log. */
    boolean holds(final String entry)
    {
        return entry != null && perEntry.containsKey(entry);
    }

    boolean holdsMention(final String entry)
    {
        if (!holds(entry))
        {
            return false;
        }
        for (final Mark mark : kept)
        {
            if (mark.kind == Kind.MENTION && mark.entry.equals(entry))
            {
                return true;
            }
        }
        return false;
    }

    List<Mark> marks()
    {
        return Collections.unmodifiableList(kept);
    }

    Summary summary()
    {
        return summed;
    }

    private interface Goes
    {
        boolean test(Mark mark);
    }

    private boolean removeWhere(final Goes goes)
    {
        boolean removed = false;
        for (final Iterator<Mark> it = kept.iterator(); it.hasNext(); )
        {
            final Mark mark = it.next();
            if (!goes.test(mark))
            {
                continue;
            }
            final Integer count = perEntry.get(mark.entry);
            if (count != null)
            {
                if (count <= 1)
                {
                    perEntry.remove(mark.entry);
                }
                else
                {
                    perEntry.put(mark.entry, count - 1);
                }
            }
            it.remove();
            removed = true;
        }
        return removed;
    }

    private void add(final Mark mark)
    {
        kept.add(mark);
        final Integer count = perEntry.get(mark.entry);
        perEntry.put(mark.entry, count == null ? 1 : count + 1);
    }

    private void sum()
    {
        // "First in the log": by the time of the message, then by the order the marks came, which is the order of
        // the log for messages of one time.
        int reactions = 0;
        int mentions = 0;
        String emoji = "";
        String reactionTarget = "";
        long reactionTargetMs = 0L;
        String mentionTarget = "";
        long mentionTargetMs = 0L;
        final Set<String> reacted = new HashSet<>();
        for (final Mark mark : kept)
        {
            if (mark.kind == Kind.REACTION)
            {
                reactions++;
                emoji = mark.emoji;
                reacted.add(mark.entry);
                if (reactionTarget.isEmpty() || mark.messageMs < reactionTargetMs)
                {
                    reactionTarget = mark.entry;
                    reactionTargetMs = mark.messageMs;
                }
            }
            else
            {
                mentions++;
                if (mentionTarget.isEmpty() || mark.messageMs < mentionTargetMs)
                {
                    mentionTarget = mark.entry;
                    mentionTargetMs = mark.messageMs;
                }
            }
        }
        summed = (reactions == 0 && mentions == 0) ? Summary.NONE
                 : new Summary(reactions, reacted.size(), emoji, reactionTarget, reactionTargetMs, mentions,
                               mentionTarget, mentionTargetMs);
    }

    // ---- the rules round the marks ----

    /**
     * Whether a reaction counts for the marks (rule 2.1.2, 2.1.5): on a message of ours, from someone else whose key
     * this device does not block.
     */
    static boolean reactionCounts(final boolean ours, final boolean fromUs, final boolean blocked)
    {
        return ours && !fromUs && !blocked;
    }

    /** What a message of a group says of us, for {@link #mentionsUs}. */
    static final class MentionFacts
    {
        boolean group;
        /** Ours, under any key we have had in the group. */
        boolean ours;
        /** A private message of the group (it is ours anyway). */
        boolean isPrivate;
        /** Its author is blocked here. */
        boolean authorBlocked;
        /** Its mention block lists our key in this group (rule 2.2.1). */
        boolean keyListed;
        /** Its reply head names us as the author of the quoted message, by key (rule 2.2.2, decision D2). */
        boolean repliesToUs;
    }

    /** Whether the message is an unread mention of us when it comes (rule 2.2). */
    static boolean mentionsUs(final MentionFacts facts)
    {
        if (!facts.group || facts.ours || facts.isPrivate || facts.authorBlocked)
        {
            return false;
        }
        return facts.keyListed || facts.repliesToUs;
    }

    /**
     * Whether the mention block of a text lists one of {@code ourKeys} (our keys in the group, KHANDAQ parity GRP-15),
     * by the key alone: an {@code @word}, our name or our handle without one of our keys is none (rule 2.2.1). Keys in
     * any case.
     */
    static boolean keyListed(@Nullable final String rawText, @Nullable final Collection<String> ourKeys)
    {
        if (rawText == null || ourKeys == null || ourKeys.isEmpty())
        {
            return false;
        }
        final GroupMentionHelper.ParsedGroupText parsed = GroupMentionHelper.parse(rawText);
        if (parsed == null || parsed.mentions == null)
        {
            return false;
        }
        for (final GroupMentionHelper.MentionEntry entry : parsed.mentions)
        {
            if (entry != null && isOneOf(entry.pubkey, ourKeys))
            {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code key} is one of {@code keys}, each trimmed, in any case; a blank key is none. */
    static boolean isOneOf(@Nullable final String key, @Nullable final Collection<String> keys)
    {
        if (key == null || keys == null)
        {
            return false;
        }
        final String wanted = key.trim();
        if (wanted.isEmpty())
        {
            return false;
        }
        for (final String one : keys)
        {
            if (one != null && one.trim().equalsIgnoreCase(wanted))
            {
                return true;
            }
        }
        return false;
    }

    enum MentionEdit
    {
        NONE,
        ADD,
        DROP
    }

    /**
     * What an edit does to the mention of a message (rule 2.2.5): {@code listed}, whether it was one; {@code unseen},
     * whether the message was not seen yet; {@code mentionsUsNow}, {@link #mentionsUs} of the words after the edit.
     */
    static MentionEdit mentionAfterEdit(final boolean listed, final boolean unseen, final boolean mentionsUsNow)
    {
        if (listed && !mentionsUsNow)
        {
            return MentionEdit.DROP;
        }
        if (!listed && unseen && mentionsUsNow)
        {
            return MentionEdit.ADD;
        }
        return MentionEdit.NONE;
    }

    /**
     * Whether a row of the log between {@code rowTop} and {@code rowBottom} counts as seen in the visible part of the
     * log between {@code viewTop} and {@code viewBottom} (rule 1, is_seen of the reference): half of the row inside,
     * or half of the log for a row taller than it, while the conversation is on the screen.
     */
    static boolean rowSeen(final long rowTop, final long rowBottom, final long viewTop, final long viewBottom,
                           final boolean onScreen)
    {
        if (!onScreen || rowBottom <= rowTop || viewBottom <= viewTop)
        {
            return false;
        }
        final long inside = Math.min(rowBottom, viewBottom) - Math.max(rowTop, viewTop);
        return inside * 2 >= Math.min(rowBottom - rowTop, viewBottom - viewTop);
    }

    /** A flag of a row of the list, from the start edge to the end edge (§3). */
    enum RowFlag
    {
        TRANSIT("transit"),
        REACTION("reaction"),
        MENTION("mention"),
        UNREAD("unread"),
        PIN("pin");

        /** As the vectors name it. */
        final String vectorName;

        RowFlag(final String vectorName)
        {
            this.vectorName = vectorName;
        }
    }

    /** The flags of a row, in their order; the pin only where none of the three marks stands. */
    static List<RowFlag> rowFlags(final int transit, final int reactions, final int mentions, final int unread,
                                  final boolean pinned)
    {
        final List<RowFlag> flags = new ArrayList<>();
        if (transit > 0)
        {
            flags.add(RowFlag.TRANSIT);
        }
        if (reactions > 0)
        {
            flags.add(RowFlag.REACTION);
        }
        if (mentions > 0)
        {
            flags.add(RowFlag.MENTION);
        }
        if (unread > 0)
        {
            flags.add(RowFlag.UNREAD);
        }
        if (pinned && reactions <= 0 && mentions <= 0 && unread <= 0)
        {
            flags.add(RowFlag.PIN);
        }
        return flags;
    }

    /** Where a chat opened from its row stands (§4, decision D1). */
    enum OpenAt
    {
        UNREAD,
        MENTION,
        REACTION,
        END
    }

    static OpenAt openAt(final int unread, final boolean hasMention, final boolean hasReaction)
    {
        if (unread > 0)
        {
            return OpenAt.UNREAD;
        }
        if (hasMention)
        {
            return OpenAt.MENTION;
        }
        return hasReaction ? OpenAt.REACTION : OpenAt.END;
    }
}
