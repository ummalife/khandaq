package com.zoffcc.applications.trifa;

import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The group screens (design/redesign/02-plan.md, E13 to E15) as plain values: the same rules as
 * AirGroupModel.swift on iOS, case for case. Who is in the group and in what order, who gets a message
 * right now, who may write, and what the founder and the moderators may change. The rules mirror NGC
 * (toxcore): the screens ask toxcore before acting, these only decide what to show. Roles and voice
 * states are toxcore's numbers (ToxVars.Tox_Group_Role, ToxVars.Tox_Group_Voice_State).
 */
final class AirGroupModel
{
    static final int ROLE_FOUNDER = 0;
    static final int ROLE_MODERATOR = 1;
    static final int ROLE_USER = 2;
    static final int ROLE_OBSERVER = 3;

    static final int VOICE_ALL = 0;
    static final int VOICE_MODERATOR = 1;
    static final int VOICE_FOUNDER = 2;

    /** From this many members on, the member list offers a search by name. */
    static final int SEARCH_THRESHOLD = 20;
    /** NGC takes at most 48 bytes of a group name (TOX_GROUP_MAX_GROUP_NAME_LENGTH). */
    static final int NAME_MAX_BYTES = 48;
    /**
     * NGC carries at most 1372 bytes in one group message (TOX_GROUP_MAX_MESSAGE_LENGTH) and toxcore
     * refuses a longer one instead of cutting it, so a longer text goes as several messages (textParts).
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text in parts of this many bytes (textRows), its counter
     * counting characters; a caption as textParts cuts it.
     */
    static final int COMPOSE_LIMIT_BYTES = 1372;
    /**
     * KHANDAQ (30.11.2026): a private message to a member holds 1371 bytes, not 1372. toxcore sends the byte
     * of its type before the text, and every released toxcore counts that byte too when the message arrives
     * (handle_gc_private_message: 1 + 1372 > TOX_GROUP_MAX_MESSAGE_LENGTH). The sender takes 1372 bytes, but
     * the member never takes them: nothing is confirmed, the packet goes again and holds back all that follows
     * it, and about 58 s later the sender drops the member with all it sent them since. Nothing longer is
     * sent (privateOverflow, GroupMemberActions.sendPrivateGroupMessage).
     */
    static final int PRIVATE_LIMIT_BYTES = COMPOSE_LIMIT_BYTES - 1;

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 3, docs/LONG-TEXTS.md 7.1): what one message of the group
     * holds after the block that opens it, null or "" for none: 1372 bytes, 1348 after the block of a topic.
     */
    static int roomAfter(final String block)
    {
        return COMPOSE_LIMIT_BYTES - ((block == null) ? 0 : AirUtf8Limit.nativeLength(block));
    }

    private AirGroupModel()
    {
    }

    // ---- roles ----

    /** Founder first, observers last; a role toxcore did not report sorts with the members. */
    static int rank(final int role)
    {
        switch (role)
        {
            case ROLE_FOUNDER:
                return 0;
            case ROLE_MODERATOR:
                return 1;
            case ROLE_OBSERVER:
                return 3;
            case ROLE_USER:
            default:
                return 2;
        }
    }

    static boolean isKnownRole(final int role)
    {
        return role >= ROLE_FOUNDER && role <= ROLE_OBSERVER;
    }

    /** No role to show: the row says none, and no change of role or removal is offered. */
    static final int ROLE_UNKNOWN = -1;

    /**
     * The role a member's row shows (stage 5). Yours always: toxcore keeps it with the group's state on
     * this device. Another member's only while the group is connected: until the group syncs, toxcore
     * reports everyone it has not confirmed yet as a member, which would show a moderator as one, and a
     * role stored here may be out of date. iOS shows toxcore's role then; here the row says none.
     */
    static int shownRole(final boolean groupConnected, final boolean self, final int role)
    {
        return isKnownRole(role) && (self || groupConnected) ? role : ROLE_UNKNOWN;
    }

    /**
     * KHANDAQ (QA live 2026-11-14): the role another member's stored row keeps when toxcore reports one. A
     * member who is offline is shown with this stored role, and an offline founder was sometimes shown as a
     * member. A role read before the group synced was stored, and one read of a member toxcore listed again,
     * unconfirmed, while it reconnected: toxcore reports such members as members (see {@link #shownRole}).
     *
     * <ul>
     * <li>A role read while the group is not connected, or of a peer toxcore has not confirmed, is not stored.</li>
     * <li>A failed read (no known role) keeps what is stored.</li>
     * <li>The founder stays the founder: toxcore gives that role to no one and takes it from no one.</li>
     * </ul>
     *
     * @param readIsKnown whether toxcore's read is the member's own role: the group is connected and the peer
     *                    confirmed (HelperGroup.group_peer_role_is_known)
     * @return the role to store; {@link #ROLE_UNKNOWN} while none is known
     */
    static int roleToStore(final int stored, final int read, final boolean readIsKnown)
    {
        if (stored == ROLE_FOUNDER || !readIsKnown || !isKnownRole(read))
        {
            return isKnownRole(stored) ? stored : ROLE_UNKNOWN;
        }
        return read;
    }

    /**
     * KHANDAQ (QA live 2026-11-14): whether a member missing from toxcore's saved-peer roster is still listed
     * offline. toxcore leaves out of that roster the members online when it is read, so a member seen online at
     * or after the read is missing from it for that reason alone; one last seen before it was dropped by toxcore.
     *
     * @param lastSeenMs   when the member was last seen online, 0 if never
     * @param rosterReadMs when the roster was read, null while it has not been
     */
    static boolean seenSinceRosterRead(final long lastSeenMs, final Long rosterReadMs)
    {
        return rosterReadMs != null && lastSeenMs > 0L && lastSeenMs >= rosterReadMs;
    }

    /**
     * Whether {@code actor} may give {@code target} the role {@code role}: the founder gives any role but
     * founder to anyone else; a moderator moves members and observers between those two roles.
     */
    static boolean canSet(final int role, final int target, final int actor)
    {
        if (!isKnownRole(role) || !isKnownRole(target) || role == target || role == ROLE_FOUNDER
            || target == ROLE_FOUNDER)
        {
            return false;
        }
        switch (actor)
        {
            case ROLE_FOUNDER:
                return true;
            case ROLE_MODERATOR:
                return target != ROLE_MODERATOR && role != ROLE_MODERATOR;
            default:
                return false;
        }
    }

    /** Whether {@code actor} may remove a member with the role {@code target} from the group. */
    static boolean canKick(final int target, final int actor)
    {
        if (!isKnownRole(target))
        {
            return false;
        }
        switch (actor)
        {
            case ROLE_FOUNDER:
                return target != ROLE_FOUNDER;
            case ROLE_MODERATOR:
                return target == ROLE_USER || target == ROLE_OBSERVER;
            default:
                return false;
        }
    }

    // ---- members ----

    /** A member of a group as the group screens show them. */
    static final class Member
    {
        /** The member's key in this group (NGC keys are per group), upper case; empty when unknown. */
        final String publicKey;
        final String name;
        final int role;
        final boolean online;
        /** When this device last saw the member online, 0 when it never did. */
        final long lastSeenMs;
        final boolean self;
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12.6): their presence shows approximately
         * (AirMemberPresence). {@link #online} and {@link #lastSeenMs} stay the truth, for the counts, for who gets a
         * message now and for the part of the list the member stands in; a row, its dot and its place among the others
         * go
         * by {@link #showsOnline}, {@link #shownSeenMs} and {@link #word}.
         */
        final boolean approximate;

        Member(final String publicKey, final String name, final int role, final boolean online,
               final long lastSeenMs, final boolean self)
        {
            this(publicKey, name, role, online, lastSeenMs, self, false);
        }

        Member(final String publicKey, final String name, final int role, final boolean online,
               final long lastSeenMs, final boolean self, final boolean approximate)
        {
            this.publicKey = publicKey == null ? "" : publicKey.trim().toUpperCase(Locale.ROOT);
            this.name = name == null ? "" : name;
            this.role = role;
            this.online = online;
            this.lastSeenMs = Math.max(0L, lastSeenMs);
            this.self = self;
            this.approximate = approximate;
        }

        /** Whether the list says "online" of them. */
        boolean showsOnline()
        {
            return online && !approximate;
        }

        /** When they were last seen, as the list orders them by it: 0, no date, for somebody approximate. */
        long shownSeenMs()
        {
            return approximate ? 0L : lastSeenMs;
        }

        /** The words in place of "online" and of any time; null while their presence shows as it is. */
        AirPresence.Word word(final long nowMs)
        {
            return approximate ? AirPresence.word(online, lastSeenMs > 0L ? Long.valueOf(nowMs - lastSeenMs) : null)
                               : null;
        }

        /** The key the member's tone and initials come from: the group key when known, else the name. */
        String toneKey()
        {
            return publicKey.isEmpty() ? name : publicKey;
        }
    }

    /**
     * Whether a member's row says "online". You are online while the group is connected, as on iOS
     * (AirGroupDossier.members). Another member is too, only while the group is connected: the header and
     * the delivery line count nobody online without that connection, and the rows say the same.
     */
    static boolean shownOnline(final boolean groupConnected, final boolean self, final boolean seenOnline)
    {
        return groupConnected && (self || seenOnline);
    }

    /** By role, then the ones online now, then the most recently seen, then by name. */
    static List<Member> sorted(final List<Member> members)
    {
        final List<Member> result = new ArrayList<>(members);
        final Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        Collections.sort(result, new Comparator<Member>()
        {
            @Override
            public int compare(final Member left, final Member right)
            {
                final int byRank = Integer.compare(rank(left.role), rank(right.role));
                if (byRank != 0)
                {
                    return byRank;
                }
                if (left.showsOnline() != right.showsOnline())
                {
                    return left.showsOnline() ? -1 : 1;
                }
                if (left.shownSeenMs() != right.shownSeenMs())
                {
                    return left.shownSeenMs() > right.shownSeenMs() ? -1 : 1;
                }
                final int byName = collator.compare(left.name, right.name);
                if (byName != 0)
                {
                    return byName;
                }
                return left.publicKey.compareTo(right.publicKey);
            }
        });
        return result;
    }

    /**
     * KHANDAQ (inbox #55, 29.11.2026; as iOS AirGroupRoster.offersSearch): whether the dossier offers the search by
     * name. From {@link #SEARCH_THRESHOLD} members on, the ones offline too (HelperGroup lists them), and, once it has
     * offered it, until the screen closes: a member who left a group of 20, or one the list lost for a moment while
     * toxcore's roster was being read, took the field away from under a search, and the words in it.
     */
    static boolean offersSearch(final int memberCount, final boolean offeredBefore)
    {
        return offeredBefore || memberCount >= SEARCH_THRESHOLD;
    }

    /** The members whose name contains the query, ignoring case and diacritics. */
    static List<Member> filtered(final List<Member> members, final String query)
    {
        final String needle = AirModel.fold(query == null ? "" : query.trim());
        if (needle.isEmpty())
        {
            return new ArrayList<>(members);
        }
        final List<Member> result = new ArrayList<>();
        for (final Member member : members)
        {
            if (AirModel.fold(member.name).contains(needle))
            {
                result.add(member);
            }
        }
        return result;
    }

    /** The people an observer can ask for the right to write: moderators and the founder, online first. */
    static List<Member> moderators(final List<Member> members)
    {
        final List<Member> result = new ArrayList<>();
        for (final Member member : members)
        {
            if (!member.self && (member.role == ROLE_MODERATOR || member.role == ROLE_FOUNDER))
            {
                result.add(member);
            }
        }
        return sorted(result);
    }

    // ---- who gets it now ----

    /**
     * How many are in the group and how many get a message now, as GroupMemberCounts counts them, and what is said of
     * that: the line under the header, the hint under the field, the heading of the members and the note over them.
     * The kinds are those of docs/MEMBERS.md (inbox #105) by name. A public group says no total: no device knows it.
     */
    static final class Reach
    {
        enum Header
        {
            /** A public group: "not connected to the group". */
            OFFLINE,
            /** A public group: "only you online now". */
            ONLY_YOU,
            /** A public group: "52 online". */
            ONLINE,
            /** "9 members, not connected to the group". */
            MEMBERS_OFFLINE,
            /** "9 members, only you online now": none of the others is online, and connected means you are. */
            MEMBERS_ONLY_YOU,
            /** "9 members, 4 online now". */
            MEMBERS_ONLINE
        }

        enum Hint
        {
            /** No connection to the group: messages wait on this device. */
            OFFLINE,
            /** Only you are in the group so far. */
            ALONE,
            /** Nobody is online: members get it when they come online. */
            NOBODY,
            /** The one other member is online and gets it now. */
            ONE_OTHER,
            /** All N get it now. */
            ALL,
            /** M of N get it now, the rest when they come online. */
            SOME,
            /** M get it now, the rest when they come online: nobody knows of how many. */
            OPEN
        }

        /** What stands over the members. */
        enum Heading
        {
            /** A public group: "Members this device has seen: 225". */
            SEEN,
            /** "Who gets a message now", or "Members" for whoever only reads. */
            MEMBERS
        }

        /** What stands under that heading, for whoever may write. */
        enum Note
        {
            /** What the hint under the field says. */
            HINT,
            /** "Online now: 52, not counting you". */
            ONLINE,
            /** "Online now: 4 of 8, not counting you". */
            ONLINE_OF
        }

        /** Not known to be open by invitation only. */
        final boolean open;
        final int total;
        /** The others online, you left out. */
        final int online;
        /** Some member was not seen for a long time: in none of the numbers here, but a message reaches them too. */
        final boolean hasOld;
        final boolean connected;

        Reach(final boolean open, final int total, final int online, final boolean hasOld, final boolean connected)
        {
            this.open = open;
            this.total = Math.max(total, 1);
            this.online = connected ? Math.min(Math.max(online, 0), this.total - 1) : 0;
            this.hasOld = hasOld;
            this.connected = connected;
        }

        /** Everyone a message is for: the members but you. */
        int recipients()
        {
            return total - 1;
        }

        Header header()
        {
            if (!connected)
            {
                return open ? Header.OFFLINE : Header.MEMBERS_OFFLINE;
            }
            if (online == 0)
            {
                return open ? Header.ONLY_YOU : Header.MEMBERS_ONLY_YOU;
            }
            return open ? Header.ONLINE : Header.MEMBERS_ONLINE;
        }

        Hint hint()
        {
            if (!connected)
            {
                return Hint.OFFLINE;
            }
            if (!open && recipients() == 0 && !hasOld)
            {
                return Hint.ALONE;
            }
            if (online == 0)
            {
                return Hint.NOBODY;
            }
            if (open)
            {
                return Hint.OPEN;
            }
            if (online == recipients())
            {
                if (hasOld)
                {
                    return Hint.OPEN;
                }
                // One other member is a case of its own, not a plural form: Russian takes 21 as "one" too.
                return recipients() == 1 ? Hint.ONE_OTHER : Hint.ALL;
            }
            return Hint.SOME;
        }

        Heading heading()
        {
            return open ? Heading.SEEN : Heading.MEMBERS;
        }

        Note note()
        {
            if (!connected || recipients() == 0 || (open && online == 0))
            {
                return Note.HINT;
            }
            return open ? Note.ONLINE : Note.ONLINE_OF;
        }

        AirConversationModel.ComposeHint.Dot dot()
        {
            switch (hint())
            {
                case OFFLINE:
                case NOBODY:
                    return AirConversationModel.ComposeHint.Dot.TRANSIT;
                case ALONE:
                    return AirConversationModel.ComposeHint.Dot.NONE;
                default:
                    return AirConversationModel.ComposeHint.Dot.LIVE;
            }
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Reach))
            {
                return false;
            }
            final Reach that = (Reach) other;
            return open == that.open && total == that.total && online == that.online && hasOld == that.hasOld
                   && connected == that.connected;
        }

        @Override
        public int hashCode()
        {
            return (total * 31 + online) * 8 + (open ? 4 : 0) + (hasOld ? 2 : 0) + (connected ? 1 : 0);
        }
    }

    // ---- who may write ----

    /**
     * Whether you may write in the group now. Observers never may, not even privately; the founder can
     * also leave the writing to the moderators or to themselves alone (the voice state).
     */
    enum ComposeRight
    {
        WRITE,
        OBSERVER,
        MODERATORS_ONLY,
        FOUNDER_ONLY;

        static ComposeRight make(final int selfRole, final int voiceState)
        {
            if (selfRole == ROLE_OBSERVER)
            {
                return OBSERVER;
            }
            switch (voiceState)
            {
                case VOICE_MODERATOR:
                    return selfRole == ROLE_FOUNDER || selfRole == ROLE_MODERATOR ? WRITE : MODERATORS_ONLY;
                case VOICE_FOUNDER:
                    return selfRole == ROLE_FOUNDER ? WRITE : FOUNDER_ONLY;
                case VOICE_ALL:
                default:
                    return WRITE;
            }
        }

        /** "Write to the founder" instead of "Write to a moderator". */
        boolean asksFounder()
        {
            return this == FOUNDER_ONLY;
        }

        /**
         * Whether the read-only bar offers "Write to a moderator" or "Write to the founder", a private
         * message: only where the voice state keeps a member from writing to everyone. An observer cannot
         * write privately either (writesPrivately), so their bar says why instead
         * (air_group_observer_no_private), as on the computer.
         */
        boolean asks()
        {
            return this == MODERATORS_ONLY || this == FOUNDER_ONLY;
        }

        /** Whether you may write privately to a member of the group: {@link AirGroupModel#writesPrivately}. */
        boolean writesPrivately()
        {
            return this != OBSERVER;
        }
    }

    /**
     * Whether toxcore takes a private message from you in the group. Never from an observer:
     * gc_send_private_message gives -5 while your own role is GR_OBSERVER, so the field is off and
     * nothing tries to go; an observer still reads what a moderator writes to them. While your role is
     * not known (-1) the field stays, as the group's own does (ComposeRight.make).
     */
    static boolean writesPrivately(final int selfRole)
    {
        return selfRole != ROLE_OBSERVER;
    }

    // ---- what the founder and the moderators may do ----

    /** What the founder or a moderator can do to one member, in the order of the menu. */
    enum MemberAction
    {
        MAKE_MODERATOR(ROLE_MODERATOR),
        MAKE_USER(ROLE_USER),
        MAKE_OBSERVER(ROLE_OBSERVER),
        KICK(-1);

        /** The role the action gives, -1 for removing. */
        final int role;

        MemberAction(final int role)
        {
            this.role = role;
        }

        /** The actions on {@code target} that {@code actor} may take, by the rules above. */
        static List<MemberAction> available(final int target, final int actor)
        {
            final List<MemberAction> actions = new ArrayList<>();
            for (final MemberAction action : new MemberAction[]{MAKE_MODERATOR, MAKE_USER, MAKE_OBSERVER})
            {
                if (canSet(action.role, target, actor))
                {
                    actions.add(action);
                }
            }
            if (canKick(target, actor))
            {
                actions.add(KICK);
            }
            return actions;
        }

        /** The action that puts a member back into {@code role}: Undo of a change of role. */
        static MemberAction giving(final int role)
        {
            switch (role)
            {
                case ROLE_MODERATOR:
                    return MAKE_MODERATOR;
                case ROLE_OBSERVER:
                    return MAKE_OBSERVER;
                case ROLE_USER:
                    return MAKE_USER;
                default:
                    return null;
            }
        }
    }

    // ---- inviting ----

    /** A contact on the invitation list of "New group". */
    static final class InviteCandidate
    {
        final long friendNumber;
        final String publicKey;
        final String name;
        /** Their presence as the list was read, whatever our own node does (AirRepository.friendReachRead). */
        final AirModel.Reach reach;
        /** Already in this group: shown, but not offered again. */
        final boolean member;

        InviteCandidate(final long friendNumber, final String publicKey, final String name, final AirModel.Reach reach,
                        final boolean member)
        {
            this.friendNumber = friendNumber;
            this.publicKey = publicKey == null ? "" : publicKey.trim().toUpperCase(Locale.ROOT);
            this.name = name == null ? "" : name;
            this.reach = reach;
            this.member = member;
        }

        /**
         * KHANDAQ (0.2.60): a contact offline can be chosen too. tox_group_invite_friend goes over the friend
         * connection, so their invitation waits (GroupPendingInvites) and goes once they are online.
         */
        boolean canInvite()
        {
            return !member && friendNumber >= 0;
        }

        /** KHANDAQ (PRS-01): the contact with the presence known now. */
        InviteCandidate withReach(final AirModel.Reach now)
        {
            return now.equals(reach) ? this : new InviteCandidate(friendNumber, publicKey, name, now, member);
        }
    }

    enum InviteNote
    {
        NONE,
        ALREADY_MEMBER,
        WHEN_ONLINE,
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): the approximate words alone ({@link
         * AirModel.Reach#word}), none while our own node is not online; never that the invitation waits for them.
         */
        APPROXIMATE;

        static InviteNote of(final InviteCandidate candidate)
        {
            if (candidate.member)
            {
                return ALREADY_MEMBER;
            }
            if (candidate.reach.approximate)
            {
                return APPROXIMATE;
            }
            return candidate.reach.showsOnline() ? NONE : WHEN_ONLINE;
        }
    }

    /**
     * Those who can be invited first, then online, then by name; a search keeps names containing it. KHANDAQ (PRS-02):
     * somebody whose presence shows approximately stands among those offline, connected or not.
     */
    static List<InviteCandidate> arranged(final List<InviteCandidate> candidates, final String query)
    {
        final String needle = AirModel.fold(query == null ? "" : query.trim());
        final List<InviteCandidate> kept = new ArrayList<>();
        for (final InviteCandidate candidate : candidates)
        {
            if (needle.isEmpty() || AirModel.fold(candidate.name).contains(needle))
            {
                kept.add(candidate);
            }
        }
        final Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        Collections.sort(kept, new Comparator<InviteCandidate>()
        {
            @Override
            public int compare(final InviteCandidate left, final InviteCandidate right)
            {
                if (left.canInvite() != right.canInvite())
                {
                    return left.canInvite() ? -1 : 1;
                }
                if (left.reach.showsOnline() != right.reach.showsOnline())
                {
                    return left.reach.showsOnline() ? -1 : 1;
                }
                final int byName = collator.compare(left.name, right.name);
                if (byName != 0)
                {
                    return byName;
                }
                return left.publicKey.compareTo(right.publicKey);
            }
        });
        return kept;
    }

    // ---- who can join ----

    /** toxcore's privacy states (ToxVars.TOX_GROUP_PRIVACY_STATE): announced, so the key lets anyone in. */
    static final int PRIVACY_PUBLIC = 0;
    /** Never announced: only an invitation from a member lets someone in. */
    static final int PRIVACY_PRIVATE = 1;
    /** Neither toxcore nor the profile says. */
    static final int PRIVACY_UNKNOWN = -1;

    static boolean isKnownPrivacy(final int privacy)
    {
        return privacy == PRIVACY_PUBLIC || privacy == PRIVACY_PRIVATE;
    }

    /**
     * KHANDAQ (0.2.56): who can join a group, as the dossier and the group settings say it. toxcore's answer
     * once the group is connected. Before that it is not the group's: toxcore starts a group joined by its key
     * (or joined again after it dropped out of toxcore) as public and keeps it so until a member sends the
     * group's state, which for a group open by invitation only may never come. The stored state, which the
     * privacy callback and the founder's own change keep, comes first then; toxcore's answer is left for a
     * group with nothing stored.
     *
     * @param fromTox   tox_group_get_privacy_state, negative when toxcore did not answer
     * @param connected whether toxcore reports the group connected (TOX_GROUP_CONNECTION_STATUS_CONNECTED)
     * @param stored    GroupDB.privacy_state, negative when there is no row
     */
    static int privacyToShow(final int fromTox, final boolean connected, final int stored)
    {
        return privacyToShow(fromTox, connected, stored, false);
    }

    /**
     * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): {@code unsynced}, toxcore holds the group but has
     * not its shared state yet (a join by its ID, or an invitation taken, that no member answered): toxcore's privacy
     * is its default then (public), not the group's, and what was stored at that join was the same default. The
     * privacy is not known: the key is neither shown nor copied nor shared, and Who can join says Connecting, as rule
     * 38 of docs/DESIGN-history-new-members.md takes a privacy that cannot be read for not public.
     */
    static int privacyToShow(final int fromTox, final boolean connected, final int stored, final boolean unsynced)
    {
        if (unsynced)
        {
            return PRIVACY_UNKNOWN;
        }
        if (isKnownPrivacy(fromTox) && (connected || !isKnownPrivacy(stored)))
        {
            return fromTox;
        }
        return isKnownPrivacy(stored) ? stored : PRIVACY_UNKNOWN;
    }

    /**
     * KHANDAQ (0.2.56): whether the dossier shows the group key, Copy and the QR code. Only for a group known to
     * be open: toxcore never announces a group open by invitation only, so its key lets nobody in. Testers
     * handed out the key of such a group and nobody could join it from any device.
     */
    /**
     * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): whether the privacy of a group this device is in is
     * not known here: toxcore holds the group without its shared state ({@code synced} false), or does not hold it at
     * all (the first seconds after a start, before it loaded the group), where the stored privacy may be the public
     * that the versions before 12.12.2026 stored at a join by its ID. A group left keeps what it stored (section 8,
     * rule 2: its dossier shows its key).
     */
    static boolean privacyUnknownHere(final boolean inTox, final boolean synced, final boolean left)
    {
        return !left && (!inTox || !synced);
    }

    static boolean showsKey(final int privacy)
    {
        return privacy == PRIVACY_PUBLIC;
    }

    // ---- new group ----

    /** One line: a pasted line break or a run of spaces becomes one space, and the ends are trimmed. */
    static String cleanName(final String text)
    {
        if (text == null)
        {
            return "";
        }
        final StringBuilder out = new StringBuilder(text.length());
        boolean space = false;
        int i = 0;
        while (i < text.length())
        {
            final int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (AirConversationModel.isSpace(codePoint))
            {
                space = out.length() > 0;
                continue;
            }
            if (space)
            {
                out.append(' ');
                space = false;
            }
            out.appendCodePoint(codePoint);
        }
        return out.toString();
    }

    /** 0 while the name fits; otherwise the bytes over the limit. */
    static int nameOverflow(final String text)
    {
        final int bytes = cleanName(text).getBytes(StandardCharsets.UTF_8).length;
        return bytes > NAME_MAX_BYTES ? bytes - NAME_MAX_BYTES : 0;
    }

    /**
     * 0 while the text goes as one private message; otherwise the bytes over PRIVATE_LIMIT_BYTES, counted as
     * the native layer hands the text to toxcore (AirUtf8Limit.nativeLength).
     */
    static int privateOverflow(final String text)
    {
        final int bytes = text == null ? 0 : AirUtf8Limit.nativeLength(text);
        return bytes > PRIVATE_LIMIT_BYTES ? bytes - PRIVATE_LIMIT_BYTES : 0;
    }

    /**
     * KHANDAQ (0.2.56): where the parts of a group text lie in wire, as {start, end}, in the order they go.
     * Send refused a text over COMPOSE_LIMIT_BYTES, so a long text or a paste could not go at all; now it
     * goes as several messages, cut as a long direct message is (MessageSplitter: at a line break, else at
     * a space, else after a whole character). What opens wire before body, the reply header and the
     * mention block, stays in the first part.
     */
    static List<int[]> textParts(final String wire, final String body)
    {
        return textParts(wire, body, null);
    }

    /**
     * As textParts, for a caption that goes into the topic topic, null for none. KHANDAQ (GRP-16,
     * docs/DESIGN-group-topics.md 12.2 rules 2 and 3): the block of the topic opens every part, so each part holds
     * the 1348 bytes left after it; wire is the text without it.
     */
    static List<int[]> textParts(final String wire, final String body, final String topic)
    {
        return MessageSplitter.ranges(wire, headChars(wire, body), roomAfter(ForumTopicRules.blockFor(topic)));
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): where the parts of a text to the group lie in wire, {start, end}, in
     * the order they go: its messages of up to 4096 characters by section 2, what opens wire before its words (the
     * reply header and the mention block) in the first and counted in none, each message in parts of up to
     * COMPOSE_LIMIT_BYTES cut as section 7.2 says (MessageSplitter.groupMessages). A caption still goes as textParts.
     */
    static List<int[]> textRows(final String wire)
    {
        final List<int[]> rows = new ArrayList<>();
        for (final MessageSplitter.GroupCut message : textMessages(wire))
        {
            rows.addAll(message.parts);
        }
        return rows;
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the messages a text to the group goes as, each with its parts, in
     * chars of wire, as textRows has them: each message goes as one message of the group, or as its parts after
     * their map (GroupWholeSend). What opens wire is what the queue finds there when the text waited and goes
     * (GroupWholeSend.headOf), so a text is cut the same whether it goes at once or from the queue.
     */
    static List<MessageSplitter.GroupCut> textMessages(final String wire)
    {
        return textMessages(wire, null);
    }

    /**
     * As textMessages, for a text that goes into the topic topic, null for none. KHANDAQ (GRP-16,
     * docs/DESIGN-group-topics.md 12.2 rules 2 and 3): the block of the topic opens every part
     * (GroupWholeSend.sendText), so each part holds the 1348 bytes left after it; wire is the text without it.
     */
    static List<MessageSplitter.GroupCut> textMessages(final String wire, final String topic)
    {
        return MessageSplitter.groupMessages(wire, GroupWholeSend.headOf(wire),
                                             roomAfter(ForumTopicRules.blockFor(topic)));
    }

    /**
     * Whether what opens wire before body leaves the first part room for some of the text. A mention block
     * that does not would be cut through and show as markup, so Send leaves it out then: the handles in
     * the text still name the members.
     */
    static boolean headFits(final String wire, final String body)
    {
        return headFits(wire, body, null);
    }

    /** As headFits, in the room a part has in the topic topic, null for none (textMessages). */
    static boolean headFits(final String wire, final String body, final String topic)
    {
        return AirUtf8Limit.utf8Length(wire, 0, headChars(wire, body)) < roomAfter(ForumTopicRules.blockFor(topic));
    }

    private static int headChars(final String wire, final String body)
    {
        return wire != null && body != null && wire.endsWith(body) ? wire.length() - body.length() : 0;
    }
}
