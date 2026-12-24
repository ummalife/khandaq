package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): a member of a group is shown as a contact only once that
 * contact confirms, over their own friend connection, that the member's key in the group is theirs.
 * <p>
 * The ID in an offer or an accept of the group exchange (GroupContactExchange) is only what its sender says it is: it
 * makes a claim. The contact of the claim is asked, in the friend custom lossless packet 162 with three more kinds:
 * <pre>
 *   A2 | 4B 51 ("KQ") | 01 | why: 03 question, 04 yes, 05 no | subject (32)      37 bytes
 * </pre>
 * The subject is SHA-256 over "KQ member proof 1", the chat id of the group and the member's key in it, so a contact
 * who is not that member learns nothing of the group. Their yes makes the claim a link; their no drops it, and a
 * contact the exchange made goes with it. A client answers only about itself: yes for a key it has, or had, in a group
 * it holds.
 */
final class GroupMemberProof
{
    private static final String TAG = "trifa.GroupMemberProof";

    static final int PKT = GroupInviteMembers.PKT_INVITE_MEMBER;
    static final byte WHY_QUESTION = 0x03;
    static final byte WHY_YES = 0x04;
    static final byte WHY_NO = 0x05;
    static final int SUBJECT_BYTES = 32;
    /** The id, "KQ", the version, why and the subject. */
    static final int LENGTH = 5 + SUBJECT_BYTES;
    /** A claim waits this long for the answer of its contact, with an accept of it that waits. */
    static final long CLAIM_KEEP_MS = 30L * 24L * 60L * 60L * 1000L;
    /** A claim a contact denied makes no new question about the same member for a day. */
    static final long QUIET_MS = 24L * 60L * 60L * 1000L;
    /** At most ANSWER_LIMIT answers to one contact in any ANSWER_WINDOW_MS. */
    static final long ANSWER_WINDOW_MS = 60L * 1000L;
    static final int ANSWER_LIMIT = 30;
    /** GRP-23 (section 13): a record of our invitation starts the offer to a contact for this long after it went. */
    static final long INVITED_KEEP_MS = 30L * 24L * 60L * 60L * 1000L;

    private static final byte[] PREFIX = "KQ member proof 1".getBytes(StandardCharsets.US_ASCII);
    private static final byte VERSION = 0x01;
    private static final byte MAGIC_K = 0x4B;
    private static final byte MAGIC_Q = 0x51;

    /** What the proof asks toxcore and the app. Not final only so that a unit test can answer instead. */
    static volatile Native NATIVE = new NativeTox();
    /** Where the questions and the answers are handled: off toxcore's callbacks. A test runs them at once. */
    static volatile Executor WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "kq-member-proof"));
    /** "contact:group:member" asked in the connection of their contact now; a contact's go when they go offline. */
    private static final Set<String> ASKED = Collections.synchronizedSet(new HashSet<>());
    private static final AnswerGate ANSWERS = new AnswerGate();

    private GroupMemberProof()
    {
    }

    /** What the proof asks toxcore and the app. */
    interface Native
    {
        /** The friend's key, upper case, or null. */
        @Nullable
        String friendKey(long friendNumber);

        /** The friend number of the contact, or -1. */
        long friendNumber(String contactKey);

        /** The contact's friend connection is up now. */
        boolean online(String contactKey);

        /** A friend custom lossless packet: true when toxcore took it. */
        boolean send(long friendNumber, byte[] packet);

        /** The groups toxcore holds for us: chat id in lower case -> our keys in it, the one we have now first. */
        Map<String, List<String>> heldGroups();

        /** Remove contact, as the person's Remove does it, without asking: a contact the exchange made. */
        void removeContact(String contactKey);
    }

    // ---- the rules (the vectors of tools/group-contacts) ----

    /** The subject of a question; null for a chat id or a key not of 32 bytes. */
    @Nullable
    static byte[] subject(@Nullable final byte[] chatId, @Nullable final byte[] memberKey)
    {
        if (chatId == null || memberKey == null || chatId.length != SUBJECT_BYTES || memberKey.length != SUBJECT_BYTES)
        {
            return null;
        }
        try
        {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(PREFIX);
            digest.update(chatId);
            digest.update(memberKey);
            return digest.digest();
        }
        catch (NoSuchAlgorithmException e)
        {
            return null;
        }
    }

    /** The subject of a member of a group, both in hex; null for anything that is not 64 hex characters. */
    @Nullable
    static byte[] subject(@Nullable final String chatIdHex, @Nullable final String memberKeyHex)
    {
        return subject(chatIdHex == null ? null : GroupContactPackets.fromHex(chatIdHex, SUBJECT_BYTES),
                       memberKeyHex == null ? null : GroupContactPackets.fromHex(memberKeyHex, SUBJECT_BYTES));
    }

    /** The packet of why with the subject; null for a why that is no question or answer, or a subject not of 32. */
    @Nullable
    static byte[] build(final byte why, @Nullable final byte[] subject)
    {
        if ((why != WHY_QUESTION && why != WHY_YES && why != WHY_NO) || subject == null
            || subject.length != SUBJECT_BYTES)
        {
            return null;
        }
        final byte[] packet = new byte[LENGTH];
        packet[0] = (byte) PKT;
        packet[1] = MAGIC_K;
        packet[2] = MAGIC_Q;
        packet[3] = VERSION;
        packet[4] = why;
        System.arraycopy(subject, 0, packet, 5, SUBJECT_BYTES);
        return packet;
    }

    /** A question or an answer read. */
    static final class Packet
    {
        final byte why;
        final byte[] subject;

        Packet(final byte why, final byte[] subject)
        {
            this.why = why;
            this.subject = subject;
        }
    }

    /**
     * Reads a question or an answer: 37 bytes, the id, "KQ", version 1 and why 03, 04 or 05. Null for anything else; a
     * packet 162 of why 01 or 02 is GroupInviteMembers'.
     */
    @Nullable
    static Packet read(@Nullable final byte[] data, final long length)
    {
        if (data == null || length != LENGTH || data.length < LENGTH)
        {
            return null;
        }
        if (data[0] != (byte) PKT || data[1] != MAGIC_K || data[2] != MAGIC_Q || data[3] != VERSION)
        {
            return null;
        }
        final byte why = data[4];
        if (why != WHY_QUESTION && why != WHY_YES && why != WHY_NO)
        {
            return null;
        }
        return new Packet(why, Arrays.copyOfRange(data, 5, LENGTH));
    }

    /** Section 5: yes when the subject is of a group held (chat id hex -> our keys hex) and a key of ours in it. */
    static boolean answersYes(@Nullable final byte[] subject, final Map<String, List<String>> groups)
    {
        if (subject == null || subject.length != SUBJECT_BYTES)
        {
            return false;
        }
        for (final Map.Entry<String, List<String>> group : groups.entrySet())
        {
            for (final String key : group.getValue())
            {
                final byte[] own = subject(group.getKey(), key);
                if (own != null && MessageDigest.isEqual(own, subject))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** One event of the exchange (section 3); OFFER_TO_CONTACT is a packet 63 (GRP-23, section 13). */
    enum Event
    {
        OFFER, CARD_ACCEPT, ACCEPT, REQUEST, OFFER_TO_CONTACT
    }

    /** What an event makes the client do (section 3). */
    static final class ClaimActions
    {
        boolean card;
        boolean plainRequest;
        boolean acceptNow;
        boolean request;
        boolean addContact;
        boolean takeOffer;
        boolean claim;
        boolean acceptWaits;
        boolean madeByExchange;
        boolean ask;
        boolean keepId;
        boolean fillId;
    }

    /**
     * contact: the key named is a contact now; linked: the member is linked to that key already; offerMatches: our
     * pending offer to that member with that nonce; claimWithoutId: a claim or a link of that member and key has no ID.
     */
    static ClaimActions onClaim(final Event event, final boolean contact, final boolean linked,
                                final boolean offerMatches, final boolean claimWithoutId)
    {
        final ClaimActions out = new ClaimActions();
        switch (event)
        {
            case OFFER_TO_CONTACT:
                // Section 13: an offer of a contact, as below; from a key that is no contact it is nothing, no card.
                return contact ? onClaim(Event.OFFER, true, linked, false, false) : out;
            case OFFER:
                if (!contact)
                {
                    out.card = true;
                }
                else if (linked)
                {
                    out.acceptNow = true;
                    out.keepId = true;
                }
                else
                {
                    out.claim = true;
                    out.acceptWaits = true;
                    out.ask = true;
                }
                break;
            case CARD_ACCEPT:
                out.acceptNow = true;
                if (linked)
                {
                    out.keepId = true;
                }
                else
                {
                    out.claim = true;
                    out.ask = true;
                    out.request = !contact;
                    out.madeByExchange = !contact;
                }
                break;
            case ACCEPT:
                if (!offerMatches)
                {
                    out.fillId = claimWithoutId;
                }
                else if (contact && linked)
                {
                    out.takeOffer = true;
                    out.keepId = true;
                }
                else if (contact)
                {
                    out.takeOffer = true;
                    out.claim = true;
                    out.ask = true;
                }
                // A key that is no contact: the offer waits for their own request with its nonce.
                break;
            case REQUEST:
                if (offerMatches)
                {
                    out.takeOffer = true;
                    out.addContact = true;
                    out.claim = true;
                    out.madeByExchange = true;
                    out.ask = true;
                }
                else
                {
                    out.plainRequest = true;
                }
                break;
            default:
                break;
        }
        return out;
    }

    /** What the answer of a contact to the question about a claim makes the client do (section 4). */
    static final class AnswerActions
    {
        boolean link;
        boolean keepId;
        boolean acceptNow;
        boolean acceptStillWaits;
        boolean drop;
        boolean removeContact;
        boolean quiet;
    }

    static AnswerActions onAnswer(final boolean yes, final boolean acceptWaits, final boolean memberOnline,
                                  final boolean madeByExchange, final boolean otherLinks, final boolean idKnown)
    {
        final AnswerActions out = new AnswerActions();
        out.link = yes;
        out.keepId = yes && idKnown;
        out.acceptNow = yes && acceptWaits && memberOnline;
        out.acceptStillWaits = yes && acceptWaits && !memberOnline;
        out.drop = !yes;
        out.removeContact = !yes && madeByExchange && !otherLinks;
        out.quiet = !yes;
        return out;
    }

    /** Whether the question about a claim goes now: online, once a connection, while it is no link. */
    static boolean mayAsk(final boolean online, final boolean askedThisConnection, final boolean linked)
    {
        return online && !askedThisConnection && !linked;
    }

    /** Whether a new claim is kept: not within the quiet day of a no; deniedMsAgo < 0 for none. */
    static boolean keptOnArrival(final long deniedMsAgo)
    {
        return deniedMsAgo < 0 || deniedMsAgo >= QUIET_MS;
    }

    /**
     * Sections 6 and 8: whether the member's own page says that the member was linked to one of our contacts and
     * that the link comes back once that contact confirms it, naming no contact: a record that is a claim kept before
     * this contract (made at 0), no link. A claim made since says nothing, an impostor's included (inbox #161).
     */
    static boolean keptLine(final boolean exists, final boolean confirmed, final long sinceMs)
    {
        return exists && !confirmed && sinceMs == 0;
    }

    /** Whether a link makes a silent offer once our key in its group changed (section 7). */
    static final class Reoffer
    {
        final boolean goes;
        /** Our key in the group kept with the link afterwards, upper case; empty for none. */
        final String keptSelfKeyAfter;

        Reoffer(final boolean goes, final String keptSelfKeyAfter)
        {
            this.goes = goes;
            this.keptSelfKeyAfter = keptSelfKeyAfter;
        }
    }

    static Reoffer reoffer(final boolean linked, final boolean contact, final String keptSelfKey,
                           final String selfKeyNow)
    {
        final String kept = keptSelfKey == null ? "" : keptSelfKey;
        if (!linked || !contact)
        {
            return new Reoffer(false, kept);
        }
        final String now = selfKeyNow == null ? "" : selfKeyNow.toUpperCase(Locale.ROOT);
        return new Reoffer(!kept.isEmpty() && !kept.equalsIgnoreCase(now), now);
    }

    /** GRP-23 (section 13): what a contact's packet 162 does with our record of inviting them, and our offer. */
    static final class ContactOffer
    {
        /** The silent offer to a contact (63) goes to their key in the group. */
        final boolean offer;
        /** Our record of the invitation is taken: used up by this packet. */
        final boolean takesRecord;

        ContactOffer(final boolean offer, final boolean takesRecord)
        {
            this.offer = offer;
            this.takesRecord = takesRecord;
        }
    }

    /**
     * invitedMsAgo: how long before the packet our record of the invitation was made, -1 for none; linked: the member
     * is a link already, to anyone; offerWaits: an offer of ours to the member waits or went, unanswered; blocked: the
     * contact is blocked here; hidden: the member is hidden in the group.
     */
    static ContactOffer offersToContact(final byte why, final long invitedMsAgo, final boolean linked,
                                        final boolean offerWaits, final boolean blocked, final boolean hidden)
    {
        final boolean takes = why == GroupInviteMembers.WHY_JOINED && invitedMsAgo >= 0;
        final boolean goes = takes && invitedMsAgo < INVITED_KEEP_MS && !linked && !offerWaits && !blocked && !hidden;
        return new ContactOffer(goes, takes);
    }

    /** At most ANSWER_LIMIT answers to one contact in any ANSWER_WINDOW_MS (section 5). */
    static final class AnswerGate
    {
        /** The most contacts remembered; their windows are long over by then. */
        private static final int CONTACT_LIMIT = 1024;
        private final Map<String, List<Long>> answered = new LinkedHashMap<>();

        /** Whether a question of the contact at now, a steady clock, is answered; one answered counts. */
        synchronized boolean admit(final String contact, final long now)
        {
            List<Long> times = answered.get(contact);
            if (times == null)
            {
                times = new ArrayList<>();
            }
            final List<Long> recent = new ArrayList<>();
            for (final long at : times)
            {
                if (now - at < ANSWER_WINDOW_MS)
                {
                    recent.add(at);
                }
            }
            if (recent.size() >= ANSWER_LIMIT)
            {
                answered.put(contact, recent);
                return false;
            }
            recent.add(now);
            answered.put(contact, recent);
            if (answered.size() > CONTACT_LIMIT)
            {
                final Iterator<String> oldest = answered.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            return true;
        }
    }

    // ---- the packets of a friend ----

    /** A packet 162 of why 03, 04 or 05 from a friend: true when it was one, whatever came of it. */
    static boolean onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        final Packet packet = read(data, length);
        if (packet == null)
        {
            return false;
        }
        WORK.execute(() -> {
            try
            {
                handle(friendNumber, packet, android.os.SystemClock.elapsedRealtime());
            }
            catch (Throwable e)
            {
                Log.i(TAG, "onPacket:EE:" + e.getMessage());
            }
        });
        return true;
    }

    /** A question is answered about ourselves; an answer goes to the claims of that contact. */
    static void handle(final long friendNumber, final Packet packet, final long steadyNow)
    {
        final Native tox = NATIVE;
        final String contact = ContactIds.cleanKey(tox.friendKey(friendNumber));
        if (contact == null)
        {
            return;
        }
        if (packet.why == WHY_QUESTION)
        {
            if (!ANSWERS.admit(contact, steadyNow))
            {
                Log.i(TAG, "a question about a member: too many from this contact, dropped");
                return;
            }
            final boolean yes = answersYes(packet.subject, tox.heldGroups());
            final byte[] answer = build(yes ? WHY_YES : WHY_NO, packet.subject);
            // One toxcore refuses is not tried again: the contact asks at their next connection.
            if (answer == null || !tox.send(friendNumber, answer))
            {
                Log.i(TAG, "the answer about a member did not go");
            }
            return;
        }
        answered(contact, packet.subject, packet.why == WHY_YES);
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and to the founder's word it was asked for, if any.
        GroupFounderWord.answered(contact, packet.subject, packet.why == WHY_YES);
    }

    /** Section 4: the contact's yes makes their claims with this subject links; their no drops them. */
    static void answered(final String contact, final byte[] subject, final boolean yes)
    {
        boolean removeContact = false;
        for (final GroupContactExchange.Claim claim : GroupContactExchange.claimsOfContact(contact))
        {
            final byte[] own = subject(claim.groupId, claim.memberKey);
            if (own == null || !MessageDigest.isEqual(own, subject))
            {
                continue;
            }
            final boolean memberOnline = GroupContactExchange.memberOnline(claim.groupId, claim.memberKey);
            final AnswerActions actions = onAnswer(yes, claim.acceptWaits, memberOnline, claim.madeByExchange,
                                                   !GroupContactExchange.membersOfContact(contact).isEmpty(),
                                                   claim.address != null && !claim.address.isEmpty());
            if (actions.link)
            {
                GroupContactExchange.confirmClaim(claim, GroupContactExchange.ownKeyIn(claim.groupId));
                Log.i(TAG, "a contact confirmed a member");
            }
            if (actions.keepId)
            {
                ContactIds.learn(claim.address);
            }
            if (actions.acceptNow && GroupContactExchange.sendAcceptNow(claim.groupId, claim.memberKey, claim.nonce))
            {
                GroupContactExchange.setAcceptWaits(claim.groupId, claim.memberKey, false);
            }
            if (actions.drop)
            {
                GroupContactExchange.dropClaim(claim.groupId, claim.memberKey);
                Log.i(TAG, "a contact denied a member");
            }
            if (actions.quiet)
            {
                GroupContactExchange.noteDenial(claim.groupId, claim.memberKey, contact, System.currentTimeMillis());
            }
            removeContact = removeContact || actions.removeContact;
        }
        // A contact the exchange made, whom no link stands on, goes as Remove contact takes one.
        if (removeContact && GroupContactExchange.membersOfContact(contact).isEmpty())
        {
            NATIVE.removeContact(contact);
        }
    }

    // ---- the questions ----

    /** The friend connection callback: the claims of a contact come back are asked about, once a connection. */
    static void onConnectionChanged(@Nullable final String friendKey, final int connectionBefore,
                                    final int connectionNow)
    {
        final String contact = ContactIds.cleanKey(friendKey);
        if (contact == null)
        {
            return;
        }
        if (connectionNow == ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value)
        {
            forgetAsked(contact);
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): its founder's words go with it.
            GroupFounderWord.contactWent(contact);
            return;
        }
        if (FileResume.friendCameBack(connectionBefore, connectionNow))
        {
            forgetAsked(contact);
            askLater(contact);
        }
    }

    /** The claims of the contact are asked about off the caller's thread. */
    static void askLater(@Nullable final String contactKey)
    {
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null)
        {
            return;
        }
        try
        {
            WORK.execute(() -> {
                try
                {
                    ask(contact);
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "ask:EE:" + e.getMessage());
                }
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "askLater:EE:" + e.getMessage());
        }
    }

    /** Section 4: the question about each claim of the contact goes while they are online, once a connection. */
    static int ask(final String contact)
    {
        final Native tox = NATIVE;
        GroupContactExchange.pruneClaims(System.currentTimeMillis());
        final boolean online = tox.online(contact);
        int asked = 0;
        for (final GroupContactExchange.Claim claim : GroupContactExchange.claimsOfContact(contact))
        {
            final String slot = contact + ":" + claim.groupId + ":" + claim.memberKey;
            if (!mayAsk(online, ASKED.contains(slot), claim.confirmed))
            {
                continue;
            }
            final long friendNumber = tox.friendNumber(contact);
            final byte[] question = build(WHY_QUESTION, subject(claim.groupId, claim.memberKey));
            // One toxcore refused is asked at the next connection.
            if (friendNumber >= 0 && question != null && tox.send(friendNumber, question))
            {
                ASKED.add(slot);
                asked++;
            }
        }
        return asked;
    }

    private static void forgetAsked(final String contact)
    {
        synchronized (ASKED)
        {
            ASKED.removeIf(slot -> slot.startsWith(contact + ":"));
        }
    }

    /** A new run, or another profile: nothing was asked in this one. */
    static void forgetRun()
    {
        ASKED.clear();
    }

    // ---- toxcore ----

    private static final class NativeTox implements Native
    {
        @Override
        public String friendKey(final long friendNumber)
        {
            return HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
        }

        @Override
        public long friendNumber(final String contactKey)
        {
            try
            {
                return HelperFriend.tox_friend_by_public_key__wrapper(contactKey);
            }
            catch (Throwable e)
            {
                return -1;
            }
        }

        @Override
        public boolean online(final String contactKey)
        {
            try
            {
                final long friendNumber = HelperFriend.tox_friend_by_public_key__wrapper(contactKey);
                return friendNumber >= 0 && MainActivity.tox_friend_get_connection_status(friendNumber)
                                            != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean send(final long friendNumber, final byte[] packet)
        {
            return HelperFriend.is_friend_lossless_packet_send_ok(
                    MainActivity.tox_friend_send_lossless_packet(friendNumber, packet, packet.length));
        }

        @Override
        public Map<String, List<String>> heldGroups()
        {
            final Map<String, List<String>> held = new HashMap<>();
            for (final Map.Entry<String, Long> group : GroupContactExchange.heldGroupNumbers().entrySet())
            {
                final String own = ContactIds.cleanKey(MainActivity.tox_group_self_get_public_key(group.getValue()));
                if (own == null)
                {
                    continue;
                }
                final List<String> keys = new ArrayList<>();
                keys.add(own);
                final Collection<String> former = OwnGroupKeys.previousKeys(group.getKey(), own);
                if (former != null)
                {
                    keys.addAll(former);
                }
                held.put(group.getKey(), keys);
            }
            return held;
        }

        @Override
        public void removeContact(final String contactKey)
        {
            new Handler(Looper.getMainLooper()).post(() -> FriendListHolder.delete_friend_now(contactKey));
        }
    }
}
