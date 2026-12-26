package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * KHANDAQ (inbox #122): a forward to several chats at once (docs/DESIGN-forward-multi.md, sections 4 to 6): the chats
 * the picker lists and in what order, what a tap on one does, what goes to each chat chosen, and what the person is
 * told after Send. The cases the clients share are tools/forward-targets/forward_target_vectors.json
 * (ForwardTargetVectorsTest). Pure Java, no Android runtime.
 */
final class AirForwardTargets
{
    /**
     * How many chats one forward goes to at most (decision F2). The words that say it write the number
     * (R.string.air_forward_full), so a change of it changes them too.
     */
    static final int MAX_CHATS = 20;

    enum Kind
    {
        SAVED,
        PERSON,
        GROUP
    }

    /** Why the picker never lists a chat. */
    enum Gone
    {
        NONE,
        /** A group we left. */
        LEFT,
        /** A key we blocked. */
        BLOCKED,
        /** A request we have not accepted. */
        REQUEST,
        /** An old conference. */
        CONFERENCE,
        /** A friend that only relays. */
        RELAY
    }

    /** A chat the picker of a forward may show. */
    static final class Chat
    {
        final String id;
        final Kind kind;
        final String title;
        final boolean pinned;
        /** Where among the pins: 0 for the one pinned last; -1 for a chat the product pins (Khandaq Community). */
        final int pinIndex;
        /** When its latest message is, in milliseconds; 0 for a contact without a conversation. */
        final long latestMs;
        /**
         * Why it takes no forward now, in the words of its own hint ("Read only"): its row is dimmed and takes no
         * mark. Empty when it takes one; a person offline does, their texts wait.
         */
        final String refusal;
        final Gone gone;
        /** The row of the list of chats it stands for (its tile), or null in a test of the rule. */
        @Nullable
        final AirModel.Entry entry;
        /**
         * KHANDAQ (GRP-16, section 8): the place chosen for a group with topics, General or a topic; null for none, a
         * chat without topics.
         */
        @Nullable
        final ForumTopicPlace place;
        /** The title of {@link #place} as the picker named it; null for none. */
        @Nullable
        final String placeTitle;

        Chat(final String id, final Kind kind, final String title, final boolean pinned, final int pinIndex,
             final long latestMs, final String refusal, final Gone gone, @Nullable final AirModel.Entry entry)
        {
            this(id, kind, title, pinned, pinIndex, latestMs, refusal, gone, entry, null, null);
        }

        private Chat(final String id, final Kind kind, final String title, final boolean pinned, final int pinIndex,
                     final long latestMs, final String refusal, final Gone gone, @Nullable final AirModel.Entry entry,
                     @Nullable final ForumTopicPlace place, @Nullable final String placeTitle)
        {
            this.id = id;
            this.kind = kind;
            this.title = (title == null) ? "" : title;
            this.pinned = pinned;
            this.pinIndex = pinIndex;
            this.latestMs = latestMs;
            this.refusal = (refusal == null) ? "" : refusal;
            this.gone = (gone == null) ? Gone.NONE : gone;
            this.entry = entry;
            this.place = place;
            this.placeTitle = placeTitle;
        }

        boolean dimmed()
        {
            return !refusal.isEmpty();
        }

        /** This chat with the place {@code place} chosen for it, named {@code named}; none for null. */
        Chat in(@Nullable final ForumTopicPlace place, @Nullable final String named)
        {
            return new Chat(id, kind, this.title, pinned, pinIndex, latestMs, refusal, gone, entry, place,
                            (place == null) ? null : named);
        }

        /** The topic a send to it goes into: that of its place; null for General and for none (12.2 rule 2). */
        @Nullable
        String topic()
        {
            return (place == null) ? null : place.topic;
        }

        /**
         * The chat of a row of the list of chats: Saved Messages, a person (with a conversation or without), a group;
         * {@code gone} for a row the picker never lists (an old conference always is).
         */
        static Chat of(final AirModel.Entry entry, final String refusal, final Gone gone)
        {
            final Kind kind;
            if (entry.kind == AirModel.EntryKind.SAVED)
            {
                kind = Kind.SAVED;
            }
            else if (entry.kind == AirModel.EntryKind.GROUP)
            {
                kind = Kind.GROUP;
            }
            else
            {
                kind = Kind.PERSON;
            }
            final Gone why = entry.id.startsWith(AirRepository.CONFERENCE_PREFIX) ? Gone.CONFERENCE : gone;
            // AirModel.Entry: 0 Saved Messages, 1 the chat pinned last, and on; PIN_PRODUCT for Khandaq Community.
            final int pinIndex = (entry.pinRank == AirModel.Entry.PIN_PRODUCT) ? -1 : Math.max(0, entry.pinRank - 1);
            return new Chat(entry.id, kind, entry.title, entry.pinned, pinIndex, Math.max(0L, entry.activity), refusal,
                            why, entry);
        }
    }

    private AirForwardTargets()
    {
    }

    // ---- the rows ----

    /** Whether a search finds {@code title}: {@code query}, trimmed, in any part of it, case and marks folded. */
    static boolean titleMatches(final String title, final String query)
    {
        final String needle = AirModel.fold((query == null) ? "" : query.trim());
        return needle.isEmpty() || AirModel.fold(title).contains(needle);
    }

    /**
     * The order of section 4: Saved Messages, the chats pinned (the one pinned last first, then those the product
     * pins), the conversations by their latest message, the newest first, then the contacts without one; ties by the
     * folded title, the title, then the id, in UTF-16 code units (String.compareTo).
     */
    static final Comparator<Chat> ORDER = (a, b) -> {
        final long[] first = place(a);
        final long[] second = place(b);
        for (int i = 0; i < first.length; i++)
        {
            if (first[i] != second[i])
            {
                return (first[i] < second[i]) ? -1 : 1;
            }
        }
        int by = AirModel.fold(a.title).compareTo(AirModel.fold(b.title));
        if (by == 0)
        {
            by = a.title.compareTo(b.title);
        }
        return (by != 0) ? by : a.id.compareTo(b.id);
    };

    private static long[] place(final Chat chat)
    {
        if (chat.kind == Kind.SAVED)
        {
            return new long[]{0L, 0L, 0L};
        }
        if (chat.pinned)
        {
            return new long[]{1L, (chat.pinIndex >= 0) ? chat.pinIndex : (1L << 30), 0L};
        }
        if (chat.latestMs > 0L)
        {
            return new long[]{2L, 0L, -chat.latestMs};
        }
        return new long[]{3L, 0L, 0L};
    }

    private static boolean listed(final Chat chat, @Nullable final String privateOf)
    {
        return (chat.gone == Gone.NONE) && !chat.id.equals(privateOf);
    }

    /**
     * The rows of the picker (section 4), in {@link #ORDER}: never a chat that is gone, nor {@code privateOf}, the group
     * of a private message forwarded; those whose title holds {@code query}, folded and trimmed; every one for an empty
     * query.
     */
    static List<Chat> rows(final List<Chat> chats, @Nullable final String privateOf, @Nullable final String query)
    {
        final List<Chat> shown = new ArrayList<>();
        for (final Chat chat : chats)
        {
            if (listed(chat, privateOf) && titleMatches(chat.title, query))
            {
                shown.add(chat);
            }
        }
        Collections.sort(shown, ORDER);
        return shown;
    }

    /**
     * The chats of {@code chosen} still marked, in the order they were marked: those the picker lists (a search hides
     * no mark), so a chat that went takes its mark with it.
     */
    static List<String> marked(final List<String> chosen, final List<Chat> chats, @Nullable final String privateOf)
    {
        final Set<String> ids = new HashSet<>();
        for (final Chat chat : chats)
        {
            if (listed(chat, privateOf))
            {
                ids.add(chat.id);
            }
        }
        final List<String> kept = new ArrayList<>();
        for (final String one : chosen)
        {
            if (ids.contains(one))
            {
                kept.add(one);
            }
        }
        return kept;
    }

    // ---- a tap ----

    /** What a tap on a row of the picker did. */
    enum Tap
    {
        MARKED,
        UNMARKED,
        /** {@link #MAX_CHATS} are marked already: nothing changed, and the picker says so. */
        FULL,
        /** The row takes no forward now: nothing changed. */
        DIMMED,
        /**
         * KHANDAQ (GRP-16, section 8): a group with topics: nothing changed yet, its places are asked for, and the
         * place chosen marks it.
         */
        PLACE
    }

    /** A tap on the row of {@code chat}: its mark taken away, or given when it may have one (section 5). */
    static Tap tap(final List<String> chosen, final Chat chat)
    {
        return tap(chosen, chat, false);
    }

    /**
     * KHANDAQ (GRP-16, section 8): a tap on {@code chat}; {@code asksPlace}, a group with topics: unmarked, dimmed or
     * past twenty as any chat, else nothing is marked until its place is chosen ({@link #markIn}).
     */
    static Tap tap(final List<String> chosen, final Chat chat, final boolean asksPlace)
    {
        if (chosen.remove(chat.id))
        {
            return Tap.UNMARKED;
        }
        if (chat.dimmed())
        {
            return Tap.DIMMED;
        }
        if (chosen.size() >= MAX_CHATS)
        {
            return Tap.FULL;
        }
        if (asksPlace)
        {
            return Tap.PLACE;
        }
        chosen.add(chat.id);
        return Tap.MARKED;
    }

    /**
     * KHANDAQ (GRP-16, section 8): the place of the group {@code chat} chosen: it is marked, where it stands among the
     * marks when it was marked already; dimmed and past twenty as a tap.
     */
    static Tap markIn(final List<String> chosen, final Chat chat)
    {
        return chosen.contains(chat.id) ? Tap.MARKED : tap(chosen, chat, false);
    }

    // ---- the plan ----

    /** What the plan knows of a message forwarded. */
    static final class Fact
    {
        enum Kind
        {
            TEXT,
            FILE,
            ALBUM,
            LOCATION
        }

        final Kind kind;
        /** It was deleted since the picker opened (or its file is no longer on this device). */
        final boolean gone;

        Fact(final Kind kind, final boolean gone)
        {
            this.kind = kind;
            this.gone = gone;
        }
    }

    /** One thing Send hands a chat. */
    static final class Send
    {
        enum Kind
        {
            COMMENT,
            TEXT,
            FILE,
            ALBUM
        }

        final Kind kind;
        /** The message it is, by its place among the messages forwarded; -1 for the comment. */
        final int message;
        /** A text written for Saved Messages, not for people (AirForward.write). */
        final boolean toSaved;
        /** The words of the comment, trimmed; "" for any other. */
        final String words;

        Send(final Kind kind, final int message, final boolean toSaved, final String words)
        {
            this.kind = kind;
            this.message = message;
            this.toSaved = toSaved;
            this.words = (words == null) ? "" : words;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Send))
            {
                return false;
            }
            final Send that = (Send) other;
            return (kind == that.kind) && (message == that.message) && (toSaved == that.toSaved)
                   && words.equals(that.words);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(kind, message, toSaved, words);
        }

        @Override
        public String toString()
        {
            return kind + "(" + message + (toSaved ? ", saved" : "") + (words.isEmpty() ? "" : ", " + words) + ")";
        }
    }

    /** What Send hands one chat, in its order. */
    static final class ChatPlan
    {
        final String id;
        final List<Send> sends;

        ChatPlan(final String id, final List<Send> sends)
        {
            this.id = id;
            this.sends = Collections.unmodifiableList(sends);
        }
    }

    static final class Plan
    {
        /** The chats that get something, in the order they were marked. */
        final List<ChatPlan> chats;
        /** The messages deleted since the picker opened, which are left out. */
        final int deleted;

        Plan(final List<ChatPlan> chats, final int deleted)
        {
            this.chats = Collections.unmodifiableList(chats);
            this.deleted = deleted;
        }
    }

    /**
     * What Send sends (section 5): to each chat of {@code chosen}, in the order they were marked, {@code comment} first
     * when it has words (trimmed), then every message still there, in the order given, each as a message of its own: a
     * text (a location is one) under one header for Saved Messages or for people, a file, an album. A chat that would
     * get nothing is left out.
     */
    static Plan plan(final List<Chat> chosen, final List<Fact> messages, @Nullable final String comment)
    {
        final String words = (comment == null) ? "" : comment.trim();
        int deleted = 0;
        for (final Fact message : messages)
        {
            deleted += message.gone ? 1 : 0;
        }
        final List<ChatPlan> chats = new ArrayList<>();
        for (final Chat chat : chosen)
        {
            final List<Send> sends = new ArrayList<>();
            if (!words.isEmpty())
            {
                sends.add(new Send(Send.Kind.COMMENT, -1, false, words));
            }
            for (int index = 0; index < messages.size(); index++)
            {
                final Fact message = messages.get(index);
                if (message.gone)
                {
                    continue;
                }
                switch (message.kind)
                {
                    case FILE:
                        sends.add(new Send(Send.Kind.FILE, index, false, ""));
                        break;
                    case ALBUM:
                        sends.add(new Send(Send.Kind.ALBUM, index, false, ""));
                        break;
                    case TEXT:
                    case LOCATION:
                    default:
                        sends.add(new Send(Send.Kind.TEXT, index, chat.kind == Kind.SAVED, ""));
                        break;
                }
            }
            if (!sends.isEmpty())
            {
                chats.add(new ChatPlan(chat.id, sends));
            }
        }
        return new Plan(chats, deleted);
    }

    // ---- the result ----

    /** What one chat came to. */
    static final class Outcome
    {
        final String id;
        /** Its title, as the toast names it. */
        final String title;
        /** Something went there, or waits in transit. */
        final boolean went;
        /** Why something did not, in the words of that chat; "" when everything went. */
        final String refusal;

        Outcome(final String id, final String title, final boolean went, final String refusal)
        {
            this.id = id;
            this.title = (title == null) ? "" : title;
            this.went = went;
            this.refusal = (refusal == null) ? "" : refusal;
        }
    }

    /** A line of the toast after Send. */
    static final class ToastLine
    {
        enum Kind
        {
            /** "Forwarded to chats: 3". */
            FORWARDED,
            /** "Not sent to «Lessons»: Read only". */
            NOT_SENT,
            /** "A deleted message was not forwarded". */
            DELETED
        }

        final Kind kind;
        final int count;
        final String title;
        final String refusal;

        ToastLine(final Kind kind, final int count, final String title, final String refusal)
        {
            this.kind = kind;
            this.count = count;
            this.title = (title == null) ? "" : title;
            this.refusal = (refusal == null) ? "" : refusal;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof ToastLine))
            {
                return false;
            }
            final ToastLine that = (ToastLine) other;
            return (kind == that.kind) && (count == that.count) && title.equals(that.title)
                   && refusal.equals(that.refusal);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(kind, count, title, refusal);
        }

        @Override
        public String toString()
        {
            return kind + "(" + count + ", " + title + ", " + refusal + ")";
        }
    }

    /** What the person is told after Send (section 6). */
    static final class Result
    {
        /** The chat that opens: the one chosen, when it was one and took something; null to stay. */
        @Nullable
        final String open;
        final List<ToastLine> lines;
        /** The toast stays until it is closed: it names a chat. */
        final boolean held;
        /** The sent sound plays, once: something went. */
        final boolean sound;

        Result(@Nullable final String open, final List<ToastLine> lines, final boolean held, final boolean sound)
        {
            this.open = open;
            this.lines = Collections.unmodifiableList(lines);
            this.held = held;
            this.sound = sound;
        }
    }

    /**
     * One chat chosen that took something opens; else the person stays. The toast counts the chats something went to,
     * when more than one was chosen; names each chat that did not take all of it, with why; and says when a message
     * deleted meanwhile was left out.
     */
    static Result result(final List<Outcome> outcomes, final int deleted)
    {
        int went = 0;
        for (final Outcome outcome : outcomes)
        {
            went += outcome.went ? 1 : 0;
        }
        final boolean one = outcomes.size() == 1;
        final List<ToastLine> lines = new ArrayList<>();
        if (!one && (went > 0))
        {
            lines.add(new ToastLine(ToastLine.Kind.FORWARDED, went, "", ""));
        }
        boolean named = false;
        for (final Outcome outcome : outcomes)
        {
            if (!outcome.went || !outcome.refusal.isEmpty())
            {
                lines.add(new ToastLine(ToastLine.Kind.NOT_SENT, 0, outcome.title, outcome.refusal));
                named = true;
            }
        }
        if (deleted > 0)
        {
            lines.add(new ToastLine(ToastLine.Kind.DELETED, 0, "", ""));
        }
        final String open = (one && (went > 0)) ? outcomes.get(0).id : null;
        return new Result(open, lines, named, went > 0);
    }
}
