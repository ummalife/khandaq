package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): the rules of a group's hidden member list, with nothing of toxcore, the
 * store or the screens: the packet {@code 02 6D} and what a receiver reads from it (rule 11), which state is newer
 * (rule 6), the time a setter writes (rule 7), what a state comes to and the line it adds to the log (rules 8, 9 and
 * 26), what goes to a peer that joins (rule 14), when a setter's changes go to the group (rules 13 and 15), and what a
 * member's screens show (rules 17 to 25). Every case of tools/groups/hidden_list_vectors.json runs against it
 * (GroupHiddenListVectorsTest); GroupHiddenList does the rest.
 */
final class GroupHiddenListRules
{
    static final int VERSION = 0x02;
    static final int PKT_STATE = 0x6D;
    static final int HEAD = 8;
    static final int STATE_SIZE = 18;
    static final int FLAG_CHANGE = 0x01;
    static final long CLOCK_SLACK_SECONDS = 300L;
    static final long JOIN_DELAY_SECONDS = 5L;
    static final long JOIN_JITTER_SECONDS = 6L;
    static final long CHANGE_SECONDS = 30L;

    // The reasons a packet is dropped and the outcomes, as the vectors name them.
    static final String NOT_THIS_PACKET = "notThisPacket";
    static final String LENGTH = "length";
    static final String TIME = "time";
    static final String HIDDEN = "hidden";
    static final String ROLE = "role";
    static final String COMMUNITY = "community";
    static final String FUTURE = "future";

    static final String NEWER = "newer";
    static final String SAME = "same";
    static final String OLDER = "older";
    static final String DROPPED = "dropped";

    /** The lines of rule 26: the list was hidden, or made visible. */
    static final String LINE_HID = "hid";
    static final String LINE_SHOWED = "showed";

    private GroupHiddenListRules()
    {
    }

    /** A group's state of its list (rule 5): setAt is unsigned. */
    static final class State
    {
        final long setAt;
        final boolean hidden;

        State(final long setAt, final boolean hidden)
        {
            this.setAt = setAt;
            this.hidden = hidden;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof State))
            {
                return false;
            }
            final State that = (State) other;
            return setAt == that.setAt && hidden == that.hidden;
        }

        @Override
        public int hashCode()
        {
            return Long.hashCode(setAt) * 2 + (hidden ? 1 : 0);
        }

        @Override
        public String toString()
        {
            return "State(" + Long.toUnsignedString(setAt) + ", " + (hidden ? "hidden" : "shown") + ")";
        }
    }

    // ---- the packet (section 3) ----

    static byte[] statePacket(final int flags, final long setAt, final int hidden)
    {
        final ByteBuffer b = ByteBuffer.allocate(STATE_SIZE);
        b.put(GroupPhotoRules.MAGIC).put((byte) VERSION).put((byte) PKT_STATE);
        b.put((byte) flags).putLong(setAt).put((byte) hidden);
        return b.array();
    }

    static byte[] statePacket(final boolean change, final State state)
    {
        return statePacket(change ? FLAG_CHANGE : 0, state.setAt, state.hidden ? 1 : 0);
    }

    /** Whether the packet is this contract's, whatever its length after the head ({@code 02 6D}). */
    static boolean isOurs(@Nullable final byte[] data, final long length)
    {
        if (data == null || length < HEAD || data.length < length)
        {
            return false;
        }
        for (int i = 0; i < GroupPhotoRules.MAGIC.length; i++)
        {
            if (data[i] != GroupPhotoRules.MAGIC[i])
            {
                return false;
            }
        }
        return (data[6] & 0xFF) == VERSION && (data[7] & 0xFF) == PKT_STATE;
    }

    /** What a receiver reads from a packet: the state and its bit 0, or why it drops it (rule 11). */
    static final class StateRead
    {
        @Nullable
        final State state;
        final boolean change;
        @Nullable
        final String reason;

        private StateRead(@Nullable final State state, final boolean change, @Nullable final String reason)
        {
            this.state = state;
            this.change = change;
            this.reason = reason;
        }
    }

    static StateRead readState(final byte[] data)
    {
        if (!isOurs(data, data.length))
        {
            return new StateRead(null, false, NOT_THIS_PACKET);
        }
        if (data.length != STATE_SIZE)
        {
            return new StateRead(null, false, LENGTH);
        }
        final ByteBuffer b = ByteBuffer.wrap(data, HEAD, STATE_SIZE - HEAD);
        final int flags = b.get() & 0xFF;
        final long setAt = b.getLong();
        final int hidden = b.get() & 0xFF;
        if (setAt == 0L)
        {
            return new StateRead(null, false, TIME);
        }
        if (hidden > 1)
        {
            return new StateRead(null, false, HIDDEN);
        }
        return new StateRead(new State(setAt, hidden == 1), (flags & FLAG_CHANGE) != 0, null);
    }

    // ---- the state (section 2) ----

    /** Which state is newer (rule 6): the greater setAt, unsigned; at the same setAt, hidden over shown. */
    static int compare(final State a, final State b)
    {
        final int byTime = Long.compareUnsigned(a.setAt, b.setAt);
        if (byTime != 0)
        {
            return byTime;
        }
        return Boolean.compare(a.hidden, b.hidden);
    }

    /** What a state packet comes to (rules 8 and 9), and the line of rule 26 it adds (null: none). */
    static final class StateOutcome
    {
        final String outcome;
        @Nullable
        final String reason;
        @Nullable
        final State held;
        @Nullable
        final String line;

        StateOutcome(final String outcome, @Nullable final String reason, @Nullable final State held,
                     @Nullable final String line)
        {
            this.outcome = outcome;
            this.reason = reason;
            this.held = held;
            this.line = line;
        }

        boolean taken()
        {
            return NEWER.equals(outcome);
        }
    }

    static StateOutcome takeState(@Nullable final State held, final byte[] packet, final int senderRole,
                                  final boolean community, final long now)
    {
        if (community)
        {
            return new StateOutcome(DROPPED, COMMUNITY, held, null);
        }
        final StateRead read = readState(packet);
        if (read.state == null)
        {
            return new StateOutcome(DROPPED, read.reason, held, null);
        }
        if (!GroupPhotoRules.isManager(senderRole))
        {
            return new StateOutcome(DROPPED, ROLE, held, null);
        }
        if (Long.compareUnsigned(read.state.setAt, now + CLOCK_SLACK_SECONDS) > 0)
        {
            return new StateOutcome(DROPPED, FUTURE, held, null);
        }
        final State state = read.state;
        if (held == null || compare(state, held) > 0)
        {
            return new StateOutcome(NEWER, null, state, lineOf(read.change, held, state));
        }
        if (compare(state, held) == 0)
        {
            return new StateOutcome(SAME, null, held, null);
        }
        return new StateOutcome(OLDER, null, held, null);
    }

    /**
     * The line of rule 26 for a state taken: only with bit 0, and only when it changes what is shown (no state held
     * shows the list).
     */
    @Nullable
    static String lineOf(final boolean change, @Nullable final State before, final State after)
    {
        final boolean wasHidden = before != null && before.hidden;
        if (!change || after.hidden == wasHidden)
        {
            return null;
        }
        return after.hidden ? LINE_HID : LINE_SHOWED;
    }

    /** The time a setter writes into a change (rule 7). */
    static long setAtFor(@Nullable final State held, final long now)
    {
        return held == null ? now : Math.max(now, held.setAt + 1L);
    }

    // ---- what travels (section 4) ----

    /** Whether a device sends its state to a peer that joins, at once and again later (rule 14). */
    static boolean sendsAtJoin(final boolean community, final int ourRole, @Nullable final State held)
    {
        return !community && GroupPhotoRules.isManager(ourRole) && held != null;
    }

    /** The delay of the second send to a peer that joins (rule 14), in ms, for a random draw of 0 to 6,000 ms. */
    static long secondSendMs(final long drawMs)
    {
        return JOIN_DELAY_SECONDS * 1000L + Math.max(0L, Math.min(JOIN_JITTER_SECONDS * 1000L, drawMs));
    }

    /**
     * The pace of a setter's changes to the group (rule 15): at most one in 30 s; a change made sooner waits for the
     * end of the 30 s, the last one alone. Times are in ms; one of these per group, kept in memory.
     */
    static final class ChangePace
    {
        static final long SPAN_MS = CHANGE_SECONDS * 1000L;

        private boolean sentOnce = false;
        private long sentAtMs = 0L;
        @Nullable
        private State waiting = null;

        /** A change made at {@code nowMs}: whether it goes at once; otherwise it waits until {@link #dueAtMs}. */
        boolean change(final long nowMs, final State state)
        {
            if (!sentOnce || nowMs - sentAtMs >= SPAN_MS || nowMs < sentAtMs)
            {
                sentOnce = true;
                sentAtMs = nowMs;
                waiting = null;
                return true;
            }
            waiting = state;
            return false;
        }

        /** When the waiting change goes, or -1 with none waiting. */
        long dueAtMs()
        {
            return waiting == null ? -1L : sentAtMs + SPAN_MS;
        }

        /** The waiting change, taken out, once its time came; null otherwise. It goes at the end of the 30 s. */
        @Nullable
        State takeDue(final long nowMs)
        {
            if (waiting == null || nowMs < sentAtMs + SPAN_MS)
            {
                return null;
            }
            final State due = waiting;
            waiting = null;
            sentAtMs = sentAtMs + SPAN_MS;
            return due;
        }

        /** Nothing waits any more: the group went, or its setter is no longer one. */
        void drop()
        {
            waiting = null;
        }
    }

    // ---- what is shown (sections 5 and 6) ----

    /**
     * Whether this member sees the list hidden (rule 17): a member who is neither founder nor moderator (a group left
     * with its history included: its role is not known), while the state held says hidden, never in Khandaq
     * Community.
     */
    static boolean hiddenFrom(final boolean community, final int ourRole, @Nullable final State held)
    {
        return !community && held != null && held.hidden && !GroupPhotoRules.isManager(ourRole);
    }

    /**
     * Whether a row is in the list and its search (rule 18): all of them unless hidden; then the founder's and the
     * moderators' ({@code manager}) and yours.
     */
    static boolean shows(final boolean hiddenView, final boolean manager, final boolean you)
    {
        return !hiddenView || you || manager;
    }

    /** Whether a member the list of @mentions offers today stays in it (rule 21). */
    static boolean mentionable(final boolean hiddenView, final boolean manager, final boolean author)
    {
        return !hiddenView || author || manager;
    }

    /**
     * Whether a member's page or menu may offer Add to contacts as today, and a key typed or pasted in New contact
     * find them for a request through the group (rule 22).
     */
    static boolean offersContact(final boolean hiddenView, final boolean manager)
    {
        return !hiddenView || manager;
    }

    /** Whether the service lines of another member's join, exit and change of name are written (rule 23). */
    static boolean writesPeerLines(final boolean hiddenView)
    {
        return !hiddenView;
    }

    /**
     * Whether the line of another member's new role is written (rule 23): every one while the list is shown; while it
     * is hidden, only a new role of moderator, for the list shows them from then on. The lines about ourselves are
     * written whatever the list.
     */
    static boolean writesRoleLine(final boolean hiddenView, final int newRole)
    {
        return !hiddenView || newRole == GroupPhotoRules.ROLE_MODERATOR;
    }

    /** Whether the switch of rule 25 is offered: to the founder and the moderators, never in Khandaq Community. */
    static boolean switchOffered(final boolean community, final int ourRole)
    {
        return !community && GroupPhotoRules.isManager(ourRole);
    }

    /** A row of the list as MEMBERS.md gives it: its key, its role and its part. */
    static final class Row
    {
        final String key;
        final int role;
        final boolean old;

        Row(final String key, final int role, final boolean old)
        {
            this.key = key;
            this.role = role;
            this.old = old;
        }
    }

    /** What the screens show of the members (sections 5 and 6), as the view cases of the vectors say it. */
    static final class View
    {
        final boolean hidden;
        final List<String> list;
        final boolean oldHeading;
        final boolean othersLine;
        final List<String> mentions;
        final List<String> contactsOffer;
        final boolean peerLines;
        /** The lines of another member's new role that are written: "moderator", "member", "observer". */
        final List<String> roleLines;
        /** The lines about ourselves, written whatever the list. */
        final boolean ownLines;
        /** The authors whose messages keep their name in the log: every one (rule 24). */
        final List<String> namedAuthors;
        /** Null: no switch; else whether it is on, and whether it can be used. */
        @Nullable
        final boolean[] control;

        View(final boolean hidden, final List<String> list, final boolean oldHeading, final boolean othersLine,
             final List<String> mentions, final List<String> contactsOffer, final boolean peerLines,
             final List<String> roleLines, final boolean ownLines, final List<String> namedAuthors,
             @Nullable final boolean[] control)
        {
            this.hidden = hidden;
            this.list = list;
            this.oldHeading = oldHeading;
            this.othersLine = othersLine;
            this.mentions = mentions;
            this.contactsOffer = contactsOffer;
            this.peerLines = peerLines;
            this.roleLines = roleLines;
            this.ownLines = ownLines;
            this.namedAuthors = namedAuthors;
            this.control = control;
        }
    }

    static View view(final boolean community, final int ourRole, @Nullable final State held, final boolean connected,
                     final String you, final List<Row> rows, final Collection<String> authors)
    {
        final boolean hiddenView = hiddenFrom(community, ourRole, held);
        final String own = key(you);
        final Set<String> wrote = new HashSet<>();
        for (final String author : authors)
        {
            wrote.add(key(author));
        }
        final List<String> list = new ArrayList<>();
        final List<String> mentions = new ArrayList<>();
        final List<String> contacts = new ArrayList<>();
        boolean oldHeading = false;
        for (final Row row : rows)
        {
            final String k = key(row.key);
            final boolean isYou = k.equals(own);
            final boolean manager = GroupPhotoRules.isManager(row.role);
            if (shows(hiddenView, manager, isYou))
            {
                list.add(k);
                oldHeading |= row.old;
            }
            if (isYou)
            {
                continue;
            }
            if (mentionable(hiddenView, manager, wrote.contains(k)))
            {
                mentions.add(k);
            }
            if (offersContact(hiddenView, manager))
            {
                contacts.add(k);
            }
        }
        Collections.sort(mentions);
        Collections.sort(contacts);
        final List<String> roleLines = new ArrayList<>();
        final int[] roles = {GroupPhotoRules.ROLE_MODERATOR, GroupPhotoRules.ROLE_USER, GroupPhotoRules.ROLE_OBSERVER};
        final String[] names = {"moderator", "member", "observer"};
        for (int i = 0; i < roles.length; i++)
        {
            if (writesRoleLine(hiddenView, roles[i]))
            {
                roleLines.add(names[i]);
            }
        }
        final List<String> named = new ArrayList<>(wrote);
        Collections.sort(named);
        final boolean[] control = switchOffered(community, ourRole)
                                  ? new boolean[]{held != null && held.hidden, connected} : null;
        return new View(hiddenView, list, oldHeading, list.size() < rows.size(), mentions, contacts,
                        writesPeerLines(hiddenView), roleLines, true, named, control);
    }

    /** A member's key as the rules compare it: upper case. */
    static String key(@Nullable final String key)
    {
        return key == null ? "" : key.toUpperCase(Locale.ROOT);
    }
}
