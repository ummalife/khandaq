package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.khandaq.messenger.R;

import java.security.SecureRandom;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperGroup.get_group_peernum_from_peer_pubkey;
import static com.zoffcc.applications.trifa.HelperGroup.is_ngc_custom_packet_send_ok;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupnum__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_public_key__wrapper;
import static com.zoffcc.applications.trifa.TRIFAGlobals.UINT32_MAX_JAVA;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (26.11.2026): a member of a group becomes a contact (DESIGN-group-contacts-private-mentions.md).
 * <p>
 * "Add to contacts" sends the member an offer with our Tox ID over the group's private channel and keeps
 * it as a pending offer. The member sees it as a contact request "from the group"; accepting it sends us
 * a Tox contact request marked with the offer's nonce, and an accept packet with their ID over the group.
 * Whichever of the two reaches us first adds them without asking again: we asked first. Declining sends
 * nothing, as with any request.
 * <p>
 * KHANDAQ (29.11.2026, DESIGN-contact-ids.md §3): an offer to a member who is not online in the group waits for
 * them there, marked waiting, and goes by itself the first time they are online in it: the group's waiting offers
 * are tried whenever its member list changes and when we join it.
 * <p>
 * Both sides keep which contact stands behind the member, so the member's sheet offers the conversation
 * and copies their real ID. Everything is kept in the encrypted database (g_opts).
 */
final class GroupContactExchange
{
    private static final String TAG = "trifa.GroupContacts";

    /**
     * An offer nobody answered is forgotten after thirty days: a waiting one from when it was made, a pending one
     * from when it went.
     */
    static final long OFFER_LIFETIME_MS = 30L * 24L * 60L * 60L * 1000L;
    /** A second offer from the same member within a minute is dropped. */
    static final long REPEAT_OFFER_MS = 60L * 1000L;
    /** A group without a name goes by the start of its id in the words of a waiting offer, as in the chat list. */
    private static final int GROUP_ID_SHOWN = 8;

    private static final String OFFER_KEY = "kq_group_contact_offer:";
    private static final String OFFER_TO_MEMBER_KEY = "kq_group_contact_offer_to:";
    private static final String MEMBER_KEY = "kq_group_contact_member:";
    /** The nonces of a group's waiting offers, a JSON array: they are tried without reading every offer. */
    private static final String WAITING_KEY = "kq_group_contact_waiting:";
    /** keyLike pattern of the rows of MEMBER_KEY: its "_" escaped, as LIKE reads it as any character. */
    private static final String MEMBER_LIKE = "kq\\_group\\_contact\\_member:%";
    /** The start of the keyLike pattern of one group's rows of MEMBER_KEY: the group's id and ":%" follow it. */
    private static final String MEMBER_LIKE_OF_GROUP = "kq\\_group\\_contact\\_member:";

    private static final String FIELD_GROUP = "group";
    private static final String FIELD_MEMBER = "member";
    private static final String FIELD_NAME = "name";
    private static final String FIELD_AT = "at";
    private static final String FIELD_WAITING = "waiting";
    private static final String FIELD_ADDRESS = "address";
    private static final String FIELD_KEY = "key";
    /**
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): a member is a link only once its contact confirmed it, marked
     * so in its row of MEMBER_KEY; a row there without the mark was kept before the proof and is a claim. A new claim
     * has a row of its own, under CLAIM_KEY, which a client of before never reads, so it never shows one as a link.
     */
    private static final String CLAIM_KEY = "kq_group_contact_claim:";
    /** keyLike pattern of the rows of CLAIM_KEY, "_" escaped. */
    private static final String CLAIM_LIKE = "kq\\_group\\_contact\\_claim:%";
    /** A contact said no about a member: "<group id>:<MEMBER>:<CONTACT>" -> when, in ms since 1970. */
    private static final String DENIED_KEY = "kq_group_contact_denied:";
    private static final String FIELD_CONFIRMED = "confirmed";
    private static final String FIELD_SELF = "self";
    private static final String FIELD_NONCE = "nonce";
    private static final String FIELD_ACCEPT_WAITS = "acceptWaits";
    private static final String FIELD_MADE = "made";
    private static final String FIELD_SINCE = "since";
    /**
     * KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): an offer that goes as an offer to a contact (63),
     * for the contact who joined by our invitation and named this member: their key, upper case.
     */
    private static final String FIELD_FOR = "for";
    /** keyLike pattern of the rows of OFFER_KEY, "_" escaped. */
    private static final String OFFER_LIKE = "kq\\_group\\_contact\\_offer:%";
    /** The start of the keyLike pattern of one group's rows of OFFER_TO_MEMBER_KEY: the group's id and ":%" follow. */
    private static final String OFFER_TO_MEMBER_LIKE_OF_GROUP = "kq\\_group\\_contact\\_offer\\_to:";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Long> LAST_OFFER_FROM = new ConcurrentHashMap<>();
    /** Whether the IDs the exchange kept before contacts' IDs were (29.11.2026) are contacts' IDs now, this run. */
    private static final AtomicBoolean ADOPTED = new AtomicBoolean(false);
    /**
     * toxcore's callbacks hand us the packets and the requests; adding a contact or answering goes on here,
     * after the callback returned, as add_friend_to_system does for the same reason. The waiting offers are
     * tried here too.
     */
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "kq-group-contacts"));

    /** The profile's rows. Not final only so that a unit test, which has no database, can put rows of its own here. */
    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;

    /** What an offer asks toxcore. Not final only so that a unit test, which has no toxcore, can answer instead. */
    static volatile Groups GROUPS = new NativeGroups();

    /**
     * The rows whose keys start with a prefix (row key, value), read from the database by its keyLike pattern. Not final
     * only so that a unit test, which has no database, can read its own rows instead.
     */
    static volatile Scan SCAN = GroupContactExchange::scanDatabase;

    /** The rows whose keys start with prefix, found by the keyLike pattern like (its "_" escaped). */
    interface Scan
    {
        List<Map.Entry<String, String>> rows(String like, String prefix);
    }

    /**
     * KHANDAQ (CNT-11): where the name of a member is looked up (toxcore, the members kept, the group's history). Not
     * final only so that a unit test, which has neither toxcore nor a database, can answer instead.
     */
    static volatile MemberNames NAMES = GroupContactExchange::knownName;

    private GroupContactExchange()
    {
    }

    /** Where the result of "Add to contacts" is said: the sheet's toast, the member screen's note. */
    interface Say
    {
        void say(CharSequence text, boolean failed);
    }

    /** What an offer asks toxcore. */
    interface Groups
    {
        /** Our own address now (tox_self_get_address), or null while Tox is not up. */
        @Nullable
        String ownAddress();

        /** The group's number, or -1 while we are not in it. */
        long groupNumber(String groupId);

        /** The member's peer number while they are online in the group, else -1. */
        long onlinePeer(long groupNum, String groupId, String memberKey);

        /** A lossless private packet to the member: true when toxcore took it. */
        boolean send(long groupNum, long peerId, byte[] packet);

        /** KHANDAQ (SEC-08): our own key in the group now, upper case, or null. */
        @Nullable
        default String ownKey(long groupNum)
        {
            return null;
        }
    }

    /** The name a member is known by in a group now, cleaned; null for none (no name, or only the label of the key). */
    interface MemberNames
    {
        @Nullable
        String known(String groupId, String memberKey);
    }

    /** What became of an offer: it went, it waits until the member is online in the group, or it failed. */
    enum Offered
    {
        SENT, WAITING, FAILED
    }

    // ---- the one who asks ----

    /**
     * "Add to contacts" on a member: the offer goes to them now while they are online in the group, and waits for
     * them there otherwise. {@code say} gets the words of what became of it.
     */
    static Offered offer(final Context context, final String groupId, final String memberKey,
                         final String memberName, final Say say)
    {
        final String gid = groupId.toLowerCase(Locale.ROOT);
        final String name = TextUtils.isEmpty(memberName) ? context.getString(R.string.group_peer_unknown) : memberName;
        if (!HelperFriend.is_tox_profile_ready())
        {
            say.say(context.getString(R.string.add_friend_failed_not_ready), true);
            return Offered.FAILED;
        }
        final Offered offered = offer(gid, memberKey, name, System.currentTimeMillis());
        switch (offered)
        {
            case SENT:
                say.say(context.getString(R.string.air_group_contact_sent_format, NameRules.isolate(name)), false);
                break;
            case WAITING:
                say.say(context.getString(R.string.air_group_contact_waiting_format, name,
                                          groupLabel(gid, groupName(gid))), false);
                break;
            default:
                say.say(context.getString(R.string.air_group_contact_failed), true);
                break;
        }
        return offered;
    }

    /**
     * The offer itself, made at {@code now}: sent while the member is online in the group, kept waiting for them
     * when they are not online there or not in it now. It replaces an earlier offer to them either way.
     */
    static Offered offer(final String groupId, final String memberKey, final String name, final long now)
    {
        final String gid = groupId.toLowerCase(Locale.ROOT);
        final String member = memberKey.toUpperCase(Locale.ROOT);
        final Groups groups = GROUPS;
        final byte[] address = ownAddress(groups);
        final long groupNum = groups.groupNumber(gid);
        if (address == null || groupNum < 0 || !ROWS.ready())
        {
            return Offered.FAILED;
        }
        final byte[] nonce = new byte[GroupContactPackets.NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        final String nonceHex = GroupContactPackets.toHex(nonce, 0, nonce.length).toLowerCase(Locale.ROOT);
        final long peerId = groups.onlinePeer(groupNum, gid, member);
        if (peerId < 0)
        {
            keepOffer(gid, member, name, nonceHex, now, true);
            Log.i(TAG, "offer: the member is not online in the group, it waits for them");
            return Offered.WAITING;
        }
        // Kept before it goes, so that an answer coming at once finds it.
        keepOffer(gid, member, name, nonceHex, now, false);
        if (!sendOffer(groups, groupNum, peerId, address, nonce, GroupContactPackets.PKT_OFFER))
        {
            dropOffer(nonceHex);
            return Offered.FAILED;
        }
        return Offered.SENT;
    }

    /** The member list of a group changed, or we joined it: its waiting offers go to the members online there now. */
    static void membersChanged(@Nullable final String groupId)
    {
        if (TextUtils.isEmpty(groupId))
        {
            return;
        }
        final String gid = groupId.toLowerCase(Locale.ROOT);
        try
        {
            WORK.execute(() -> {
                try
                {
                    tryWaitingOffers(gid, System.currentTimeMillis());
                    // KHANDAQ (SEC-08): and the accepts that waited for their proof.
                    sendWaitingAccepts(gid);
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "membersChanged:EE:" + e.getMessage());
                }
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "membersChanged:EE:" + e.getMessage());
        }
    }

    /**
     * The group's waiting offers to the members online in it now go: each one that went is an ordinary pending offer
     * from then on, its thirty days counted from {@code now}. One past its thirty days is dropped, silently. The
     * number that went.
     */
    static int tryWaitingOffers(final String groupId, final long now)
    {
        final String gid = groupId.toLowerCase(Locale.ROOT);
        if (!ROWS.ready())
        {
            return 0;
        }
        final List<String> nonces = waitingNonces(gid);
        if (nonces.isEmpty())
        {
            return 0;
        }
        final Groups groups = GROUPS;
        final long groupNum = groups.groupNumber(gid);
        if (groupNum < 0)
        {
            // Not joined yet: they are tried at the join. A group we left took its waiting offers with it.
            return 0;
        }
        byte[] address = null;
        int sent = 0;
        for (final String nonceHex : nonces)
        {
            final JsonObject offer = dueWaiting(gid, nonceHex, now);
            final byte[] nonce = GroupContactPackets.fromHex(nonceHex, GroupContactPackets.NONCE_BYTES);
            if (offer == null || nonce == null)
            {
                continue;
            }
            // toxcore is asked outside the lock, which toxcore's own thread takes for a contact request.
            final long peerId = groups.onlinePeer(groupNum, gid, string(offer, FIELD_MEMBER));
            if (peerId < 0)
            {
                continue;
            }
            if (address == null)
            {
                address = ownAddress(groups);
                if (address == null)
                {
                    return sent;
                }
            }
            // Pending before it goes, so that an answer coming at once finds it.
            final long madeAt = goesNow(gid, nonceHex, now);
            if (madeAt < 0)
            {
                continue;
            }
            if (sendOffer(groups, groupNum, peerId, address, nonce, kindOf(offer)))
            {
                sent++;
                Log.i(TAG, "a waiting offer went: the member is online in the group");
            }
            else
            {
                waitsAgain(gid, nonceHex, now, madeAt);
            }
        }
        return sent;
    }

    /**
     * We left the group, or it was deleted: its waiting offers go with it, silently. The pending ones stay: the
     * marked contact request of the member still answers them. A pending offer to a contact (GRP-23) goes too: no
     * request ever answers one.
     */
    static void groupLeft(@Nullable final String groupId)
    {
        if (TextUtils.isEmpty(groupId))
        {
            return;
        }
        final String gid = groupId.toLowerCase(Locale.ROOT);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (!rows.ready())
        {
            return;
        }
        synchronized (GroupContactExchange.class)
        {
            for (final String nonce : waitingNonces(gid))
            {
                final JsonObject offer = parse(rows.get(OFFER_KEY + nonce));
                if (offer != null && isWaiting(offer))
                {
                    dropOffer(nonce, offer);
                }
            }
            rows.remove(WAITING_KEY + gid);
        }
        for (final Map.Entry<String, String> row : SCAN.rows(OFFER_TO_MEMBER_LIKE_OF_GROUP + gid + ":%",
                                                              OFFER_TO_MEMBER_KEY + gid + ":"))
        {
            synchronized (GroupContactExchange.class)
            {
                final String nonce = row.getValue() == null ? "" : row.getValue();
                final JsonObject offer = parse(rows.get(OFFER_KEY + nonce));
                if (offer != null && !string(offer, FIELD_FOR).isEmpty())
                {
                    dropOffer(nonce, offer);
                }
            }
        }
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): the claims of the group go with it.
        for (final Map.Entry<String, String> row : SCAN.rows(CLAIM_LIKE, CLAIM_KEY + gid + ":"))
        {
            synchronized (GroupContactExchange.class)
            {
                rows.remove(row.getKey());
            }
        }
    }

    private static boolean sendOffer(final Groups groups, final long groupNum, final long peerId, final byte[] address,
                                     final byte[] nonce, final byte kind)
    {
        final byte[] packet = GroupContactPackets.build(kind, address, nonce);
        final boolean sent = packet != null && groups.send(groupNum, peerId, packet);
        if (!sent)
        {
            Log.i(TAG, "offer: toxcore did not take it");
        }
        return sent;
    }

    /**
     * A Tox contact request: one that answers an offer of ours is accepted here, without a card, and
     * true comes back. Any other request is the caller's, with the marker of an unknown offer taken off;
     * so is one with the nonce of a waiting offer, which has not gone.
     */
    static boolean onFriendRequest(final String publicKey, final String message)
    {
        final String nonce = GroupContactPackets.nonceOfRequest(message);
        if (nonce == null)
        {
            return false;
        }
        // KHANDAQ (GRP-23, section 13): an offer to a contact asked nobody to become one: a request with its nonce is
        // an ordinary request.
        final JsonObject offer = takeSentOfferToAnyone(nonce);
        if (offer == null)
        {
            return false;
        }
        final String gid = string(offer, FIELD_GROUP);
        final String member = string(offer, FIELD_MEMBER);
        final String name = string(offer, FIELD_NAME);
        final String key = publicKey.toUpperCase(Locale.ROOT);
        Log.i(TAG, "friend request answers our offer: adding");
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): added without asking, as we asked first; that
        // they are the member is theirs to confirm, and their no takes the contact away again.
        final GroupMemberProof.ClaimActions actions = GroupMemberProof.onClaim(GroupMemberProof.Event.REQUEST, false,
                                                                               false, true, false);
        WORK.execute(() -> {
            if (!gid.isEmpty() && !member.isEmpty() && actions.claim)
            {
                keepClaim(gid, member, key, null, name, nonce, false, actions.madeByExchange);
            }
            addAsked(key, name);
            GroupMemberProof.askLater(key);
        });
        return true;
    }

    // ---- packets from the group ----

    /** An offer or an accept from a member, from the group's private packet callback. */
    static void onPacket(final long groupNum, final long peerId, final byte[] data, final long length)
    {
        final GroupContactPackets.Packet packet = GroupContactPackets.parse(data, length);
        if (packet == null)
        {
            Log.i(TAG, "packet dropped: length or checksum, len=" + length);
            return;
        }
        final String gid = tox_group_by_groupnum__wrapper(groupNum);
        final String member = tox_group_peer_get_public_key__wrapper(groupNum, peerId);
        if (gid == null || member == null || member.length() != GroupContactPackets.PUBLIC_KEY_BYTES * 2)
        {
            return;
        }
        final String publicKey = packet.publicKeyHex();
        final String own = ownAddressHex(GROUPS);
        if (own.length() >= publicKey.length() && own.substring(0, publicKey.length()).equalsIgnoreCase(publicKey))
        {
            return;
        }
        final String groupId = gid.toLowerCase(Locale.ROOT);
        final String memberKey = member.toUpperCase(Locale.ROOT);
        WORK.execute(() -> {
            if (packet.isOffer())
            {
                onOffer(groupId, memberKey, packet);
            }
            else
            {
                onAccept(groupId, memberKey, packet);
            }
        });
    }

    private static void onOffer(final String gid, final String member, final GroupContactPackets.Packet packet)
    {
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): while the list of blocked keys does not read, the offer waits unseen
        // and is judged again on WORK once it reads, before its repeat check, so that the one judged again is no
        // repeat.
        if (AirBlockList.holdsUntilRead(() -> WORK.execute(() -> onOffer(gid, member, packet))))
        {
            Log.i(TAG, "offer: waits for the list of blocked keys to read");
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): so while the requests or the offers answered do not read: whether it
        // is a copy of one answered is never judged against answers that did not read.
        if (AirRequestStore.holdsUntilRead(() -> WORK.execute(() -> onOffer(gid, member, packet))))
        {
            Log.i(TAG, "offer: waits for the requests to read");
            return;
        }
        // KHANDAQ (SYS-08): so while the hidden members do not read. An offer of a member hidden here is not taken
        // (GroupHiddenMembers.takesContactPacket), which its packet could not be told while the list did not read.
        if (GroupHiddenMembers.holdsUntilRead(() -> WORK.execute(() -> onOffer(gid, member, packet))))
        {
            Log.i(TAG, "offer: waits for the hidden members to read");
            return;
        }
        if (GroupHiddenMembers.isHidden(gid, member))
        {
            Log.i(TAG, "offer: dropped, the member is hidden on this device");
            return;
        }
        final long now = System.currentTimeMillis();
        final String from = gid + ":" + member;
        final Long last = LAST_OFFER_FROM.get(from);
        if (last != null && now - last < REPEAT_OFFER_MS)
        {
            Log.i(TAG, "offer: a repeat within a minute, dropped");
            return;
        }
        LAST_OFFER_FROM.put(from, now);

        final String publicKey = packet.publicKeyHex();
        if (AirBlockList.isBlocked(publicKey))
        {
            Log.i(TAG, "offer: dropped, the key is blocked on this device");
            return;
        }
        final String name = memberName(gid, member);
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): the ID of the offer is only what the member
        // says it is. A member linked to that contact already has proven it; for anyone else the contact is asked
        // first, and the accept waits for their yes.
        final boolean contact = HelperFriend.lookup_friendlist_by_pubkey(publicKey) != null;
        // KHANDAQ (GRP-23, section 13): an offer to a contact (63) is this offer when the ID is a contact here, and
        // nothing at all otherwise.
        final GroupMemberProof.ClaimActions actions = GroupMemberProof.onClaim(
                packet.isToContact() ? GroupMemberProof.Event.OFFER_TO_CONTACT : GroupMemberProof.Event.OFFER, contact,
                isLinked(gid, member, publicKey), false, false);
        if (actions.acceptNow)
        {
            if (actions.keepId)
            {
                fillLinkId(gid, member, publicKey, packet.addressHex());
                ContactIds.learn(packet.addressHex());
            }
            sendAccept(gid, member, packet.nonceHex());
            return;
        }
        if (actions.claim)
        {
            if (keepClaim(gid, member, publicKey, packet.addressHex(), name, packet.nonceHex(), actions.acceptWaits,
                          false))
            {
                GroupMemberProof.askLater(publicKey);
            }
            return;
        }
        if (!actions.card)
        {
            // An offer to a contact whose ID is no contact here: no card, no claim, nothing sent.
            Log.i(TAG, "offer to a contact: the ID is no contact here, dropped");
            return;
        }
        // KHANDAQ (01.12.2026): toxcore may hand an offer over again later, also after a restart. One answered here,
        // declined, or accepted and the contact removed since, asks nothing again; a copy of the offer that waits
        // leaves its card where it is and tells nobody again.
        if (AirRequestStore.isAnswered(gid, member, packet.nonceHex()))
        {
            Log.i(TAG, "offer: answered here before, dropped");
            return;
        }
        final AirRequestStore.Pending waiting = AirRequestStore.find(publicKey);
        final String offerKey = AirRequestStore.offerKey(gid, member, packet.nonceHex());
        if (waiting != null && waiting.group != null && offerKey != null
            && offerKey.equals(AirRequestStore.offerKey(waiting.group.groupId, waiting.group.memberKey,
                                                        waiting.group.nonce)))
        {
            Log.i(TAG, "offer: it waits already, dropped");
            return;
        }
        final String groupName = groupName(gid);
        final AirRequestStore.Pending pending = AirRequestStore.Pending.fromGroup(
                publicKey, new AirRequestStore.GroupOffer(packet.addressHex(), gid, member, packet.nonceHex(), name,
                                                          groupName), now);
        if (pending == null)
        {
            return;
        }
        final boolean toldBefore = HelperMsgNotification.is_request_waiting(publicKey);
        AirRequestStore.add(pending);
        final Context context = MainActivity.context_s;
        if (!toldBefore && context != null)
        {
            HelperMsgNotification.notify_incoming_request(
                    publicKey, groupName.isEmpty()
                               ? context.getString(R.string.air_group_contact_band_unnamed_format, NameRules.isolate(name))
                               : context.getString(R.string.air_group_contact_band_format, NameRules.isolate(name),
                                                   NameRules.isolate(groupName)));
        }
    }

    private static void onAccept(final String gid, final String member, final GroupContactPackets.Packet packet)
    {
        final String publicKey = packet.publicKeyHex();
        final JsonObject offer = loadSentOffer(packet.nonceHex(), System.currentTimeMillis());
        final boolean offerMatches = offer != null && gid.equalsIgnoreCase(string(offer, FIELD_GROUP))
                                     && member.equalsIgnoreCase(string(offer, FIELD_MEMBER));
        final boolean contact = HelperFriend.lookup_friendlist_by_pubkey(publicKey) != null;
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): an accept adds nobody: the ID in it is only
        // what the member says it is. Their request with the offer's nonce adds them; a contact already is asked.
        final GroupMemberProof.ClaimActions actions = GroupMemberProof.onClaim(
                GroupMemberProof.Event.ACCEPT, contact, isLinked(gid, member, publicKey), offerMatches,
                contact && withoutId(gid, member, publicKey));
        if (actions.fillId)
        {
            // Their request came first: the whole ID fills what is kept, the contact's own once the member is linked.
            if (fillClaimId(gid, member, publicKey, packet.addressHex()))
            {
                Log.i(TAG, "accept: their ID fills what their request made");
            }
            return;
        }
        if (!actions.takeOffer)
        {
            Log.i(TAG, offerMatches ? "accept: no contact is added by an accept; their request adds them"
                                    : "accept: no offer of ours went to this member with that nonce");
            return;
        }
        if (takeSentOffer(packet.nonceHex()) == null)
        {
            Log.i(TAG, "accept: their contact request answered the offer first");
            return;
        }
        if (actions.keepId)
        {
            fillLinkId(gid, member, publicKey, packet.addressHex());
            ContactIds.learn(packet.addressHex());
        }
        if (actions.claim && keepClaim(gid, member, publicKey, packet.addressHex(), string(offer, FIELD_NAME),
                                       packet.nonceHex(), false, false))
        {
            GroupMemberProof.askLater(publicKey);
        }
    }

    // ---- the one who is asked ----

    /**
     * Accept on the card of an offer: our contact request goes to their ID with the offer's marker, and
     * the accept to them over the group while they are there. True when the request went.
     */
    static boolean accept(final Context context, final AirRequestStore.Pending pending,
                          @Nullable final AirComposerNotice.Field refusals)
    {
        final AirRequestStore.GroupOffer offer = pending == null ? null : pending.group;
        if (offer == null)
        {
            return false;
        }
        final String words = offer.groupName.isEmpty()
                             ? context.getString(R.string.air_group_contact_request_words)
                             : context.getString(R.string.air_group_contact_request_words_format, NameRules.isolate(offer.groupName));
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): who they are in the group is a claim until
        // they confirm it, made by the exchange when they were no contact; their no takes the contact away again.
        final boolean contactBefore = HelperFriend.lookup_friendlist_by_pubkey(pending.publicKey) != null;
        final GroupMemberProof.ClaimActions actions = GroupMemberProof.onClaim(
                GroupMemberProof.Event.CARD_ACCEPT, contactBefore,
                isLinked(offer.groupId, offer.memberKey, pending.publicKey), false, false);
        if (actions.claim)
        {
            keepClaim(offer.groupId, offer.memberKey, pending.publicKey, offer.address, offer.memberName, offer.nonce,
                      false, actions.madeByExchange);
        }
        final boolean asked = HelperFriend.add_friend_real(offer.address,
                                                           GroupContactPackets.requestMessage(offer.nonce, words),
                                                           refusals);
        if (!asked && HelperFriend.lookup_friendlist_by_pubkey(pending.publicKey) == null)
        {
            dropClaim(offer.groupId, offer.memberKey);
            return false;
        }
        nameContact(pending.publicKey, offer.memberName);
        if (actions.keepId)
        {
            // Linked meanwhile: their ID of the offer is theirs (DESIGN-contact-ids.md §1).
            ContactIds.learn(offer.address);
        }
        GroupMemberProof.askLater(pending.publicKey);
        sendAccept(offer.groupId, offer.memberKey, offer.nonce);
        // KHANDAQ (01.12.2026): answered: a copy of the offer, after the contact is removed too, asks nothing again.
        AirRequestStore.markAnswered(offer);
        return true;
    }

    /** The accept, to the member while they are in the group; the marked request answers otherwise. */
    private static void sendAccept(final String gid, final String member, final String nonceHex)
    {
        final Groups groups = GROUPS;
        final long groupNum = groups.groupNumber(gid);
        final long peerId = groupNum < 0 ? -1 : groups.onlinePeer(groupNum, gid, member);
        if (peerId < 0)
        {
            Log.i(TAG, "accept: the member is not in the group now, the request answers alone");
            return;
        }
        final byte[] address = ownAddress(groups);
        final byte[] nonce = GroupContactPackets.fromHex(nonceHex, GroupContactPackets.NONCE_BYTES);
        final byte[] packet = GroupContactPackets.build(GroupContactPackets.PKT_ACCEPT, address, nonce);
        if (packet == null)
        {
            return;
        }
        Log.i(TAG, "accept sent: ok=" + groups.send(groupNum, peerId, packet));
    }

    // ---- the member behind a contact ----

    /** The contact's public key behind this member, when the two of them traded IDs; else null. */
    @Nullable
    static String contactOfMember(@Nullable final String groupId, @Nullable final String memberKey)
    {
        // KHANDAQ (SEC-08): a member is a contact only once that contact confirmed it.
        final JsonObject known = loadLink(groupId, memberKey);
        final String key = known == null ? "" : string(known, FIELD_KEY);
        return key.length() == GroupContactPackets.PUBLIC_KEY_BYTES * 2
               && HelperFriend.lookup_friendlist_by_pubkey(key) != null ? key : null;
    }

    /**
     * KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): whether the member's link to one of our
     * contacts, kept before the proof, waits for that contact to confirm it, while that contact is still ours. False
     * for a link, for a claim made since and for none. It names no contact.
     */
    static boolean keptLinkWaits(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        final String member = ContactIds.cleanKey(memberKey);
        if (gid == null || member == null || !ROWS.ready())
        {
            return false;
        }
        final Claim record = recordOf(gid, member);
        return record != null && GroupMemberProof.keptLine(true, record.confirmed, record.since)
               && HelperFriend.lookup_friendlist_by_pubkey(record.contactKey) != null;
    }

    /** The member's whole Tox ID from the exchange, when they are a contact we traded IDs with; else null. */
    @Nullable
    static String addressOfMember(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String contact = contactOfMember(groupId, memberKey);
        if (contact == null)
        {
            return null;
        }
        final JsonObject known = loadLink(groupId, memberKey);
        final String address = ContactIds.cleanId(known == null ? null : string(known, FIELD_ADDRESS));
        return address != null && address.startsWith(contact.toUpperCase(Locale.ROOT)) ? address : null;
    }

    /**
     * What "Copy ID" puts for a member who is a contact (DESIGN-contact-ids.md §2): the contact's whole ID, else
     * the one of the exchange. Null for a member who is no contact, or whose ID is not known.
     */
    @Nullable
    static String idOfMember(@Nullable final String groupId, @Nullable final String memberKey)
    {
        final String contact = contactOfMember(groupId, memberKey);
        if (contact == null)
        {
            return null;
        }
        final String id = ContactIds.addressOf(contact);
        return id != null ? id : addressOfMember(groupId, memberKey);
    }

    /**
     * The contact behind this key of a member in a group, in any group the exchange was made in ({group id,
     * group key} -> contact key, DESIGN-contact-ids.md §3, case 2): their key; null for none. Reads the database.
     */
    @Nullable
    static String contactOfMemberKey(@Nullable final String hex)
    {
        final String key = ContactIds.cleanKey(hex);
        if (key == null)
        {
            return null;
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE, MEMBER_KEY))
        {
            final MemberOfContact member = memberOfRow(row.getKey());
            final JsonObject known = parse(row.getValue());
            final String contact = ContactIds.cleanKey(known == null ? null : string(known, FIELD_KEY));
            // KHANDAQ (SEC-08): a link only, which its contact confirmed.
            if (member != null && key.equals(member.memberKey) && contact != null && isConfirmed(known)
                && HelperFriend.lookup_friendlist_by_pubkey(contact) != null)
            {
                return contact;
            }
        }
        return null;
    }

    /**
     * KHANDAQ (29.11.2026, inbox #70): the contacts behind the members of one group ({group id, group key} -> contact
     * key), for its invite list (DESIGN-group-invite-members.md §3): member key -> contact key, upper case. Reads the
     * database.
     */
    static Map<String, String> contactsOfMembers(@Nullable final String groupId)
    {
        final Map<String, String> contacts = new LinkedHashMap<>();
        // Only hex goes into the pattern, so nothing in it reads as a wildcard.
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        if (gid == null)
        {
            return contacts;
        }
        final String head = MEMBER_KEY + gid + ":";
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE_OF_GROUP + gid + ":%", head))
        {
            final JsonObject known = parse(row.getValue());
            final String member = ContactIds.cleanKey(row.getKey().substring(head.length()));
            final String contact = ContactIds.cleanKey(known == null ? null : string(known, FIELD_KEY));
            // KHANDAQ (SEC-08): a link only, which its contact confirmed.
            if (member != null && contact != null && isConfirmed(known))
            {
                contacts.put(member, contact);
            }
        }
        return contacts;
    }

    /** KHANDAQ (inbox #81): a member of a group behind a contact: the group's id, lower case, and their key in it. */
    static final class MemberOfContact
    {
        final String groupId;
        final String memberKey;

        MemberOfContact(final String groupId, final String memberKey)
        {
            this.groupId = groupId;
            this.memberKey = memberKey;
        }
    }

    /**
     * KHANDAQ (inbox #81): every member behind this contact, one for each group the exchange was made in ({group id,
     * group key} -> contact key, the other way round from contactOfMember); none for a contact made otherwise.
     * Whether the contact is still one is the caller's to know. Reads the database.
     */
    static List<MemberOfContact> membersOfContact(@Nullable final String contactKey)
    {
        final List<MemberOfContact> members = new ArrayList<>();
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null)
        {
            return members;
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE, MEMBER_KEY))
        {
            final MemberOfContact member = memberOfRow(row.getKey());
            final JsonObject known = parse(row.getValue());
            final String key = ContactIds.cleanKey(known == null ? null : string(known, FIELD_KEY));
            // KHANDAQ (SEC-08): a link only, which its contact confirmed.
            if (member != null && contact.equals(key) && isConfirmed(known))
            {
                members.add(member);
            }
        }
        return members;
    }

    /** The group and the member a row of MEMBER_KEY is kept for: "kq_group_contact_member:<group id>:<KEY>". */
    @Nullable
    static MemberOfContact memberOfRow(@Nullable final String rowKey)
    {
        if (rowKey == null || !rowKey.startsWith(MEMBER_KEY))
        {
            return null;
        }
        final String rest = rowKey.substring(MEMBER_KEY.length());
        final int colon = rest.lastIndexOf(':');
        final String gid = colon > 0 ? GroupInviteMembers.cleanGroupId(rest.substring(0, colon)) : null;
        final String member = colon > 0 ? ContactIds.cleanKey(rest.substring(colon + 1)) : null;
        return gid == null || member == null ? null : new MemberOfContact(gid, member);
    }

    /**
     * The whole IDs the exchange kept for the members behind contacts before contacts' own IDs were kept
     * (29.11.2026) become those contacts' IDs, where none is kept yet: once per run. Reads the database.
     */
    static void adoptExchangedIds()
    {
        if (ADOPTED.get() || orma == null || !ContactIds.ROWS.ready())
        {
            return;
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE, MEMBER_KEY))
        {
            final JsonObject known = parse(row.getValue());
            final String contact = ContactIds.cleanKey(known == null ? null : string(known, FIELD_KEY));
            final String address = ContactIds.cleanId(known == null ? null : string(known, FIELD_ADDRESS));
            // KHANDAQ (SEC-08): the ID of a link only: that of a claim is only what the member said.
            if (contact != null && address != null && address.startsWith(contact) && isConfirmed(known)
                && ContactIds.addressOf(contact) == null && HelperFriend.lookup_friendlist_by_pubkey(contact) != null)
            {
                ContactIds.learn(address);
            }
        }
        ADOPTED.set(true);
    }

    // ---- a key typed or pasted in New contact ----

    /** Our own key in one of our groups (DESIGN-contact-ids.md §3, case 1). */
    static boolean isOwnGroupKey(@Nullable final String hex)
    {
        final String key = ContactIds.cleanKey(hex);
        if (key == null)
        {
            return false;
        }
        for (final long groupNum : ourGroups().values())
        {
            try
            {
                if (key.equalsIgnoreCase(MainActivity.tox_group_self_get_public_key(groupNum)))
                {
                    return true;
                }
            }
            catch (Throwable ignored)
            {
            }
        }
        return false;
    }

    /**
     * The member of one of our groups whose key there this is, ourselves left out (DESIGN-contact-ids.md §3, case
     * 3): one online there now first, then one the group's records know: its list of members, our offers (pending or
     * waiting), its history (their messages and files, and our private messages to them). Null for any other key.
     * Reads toxcore and the database.
     *
     * <p>KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row nobody confirmed is not one of
     * theirs here. The key it names is what the member who relayed it put there, so a key only such rows name is
     * nobody's (case 4), and the name they came with names nobody.
     */
    @Nullable
    static AirNewContactModel.GroupMember findMember(@Nullable final String hex)
    {
        final String key = ContactIds.cleanKey(hex);
        if (key == null || orma == null)
        {
            return null;
        }
        try
        {
            final List<String> notThere = new ArrayList<>();
            for (final Map.Entry<String, Long> group : ourGroups().entrySet())
            {
                final String gid = group.getKey();
                if (key.equalsIgnoreCase(MainActivity.tox_group_self_get_public_key(group.getValue())))
                {
                    continue;
                }
                // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): a member the group's list hides from us is not
                // found, so no request through the group goes to them; the founder and the moderators are, as before.
                if (GroupHiddenList.hidesMember(gid, group.getValue(),
                                                MainActivity.tox_group_self_get_role(group.getValue()), key))
                {
                    continue;
                }
                if (get_group_peernum_from_peer_pubkey(gid, key) >= 0)
                {
                    return member(gid, key, null);
                }
                notThere.add(gid);
            }
            for (final String gid : notThere)
            {
                final GroupMessage newest = newestMessageFrom(gid, key);
                if (newest != null || HelperGroup.lookup_group_peer_by_pubkey(gid, key) != null
                    || ROWS.get(OFFER_TO_MEMBER_KEY + gid + ":" + key) != null || sentPrivatelyTo(gid, key))
                {
                    return member(gid, key, newest == null ? null : newest.tox_group_peername);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "findMember:EE:" + e.getMessage());
        }
        return null;
    }

    private static AirNewContactModel.GroupMember member(final String gid, final String key,
                                                         @Nullable final String nameFromHistory)
    {
        String name = knownName(gid, key);
        if (TextUtils.isEmpty(name))
        {
            // KHANDAQ (docs/NAMES.md §5): the name the newest entry kept, cleaned; none: the key's label.
            final String kept = HelperGroup.clean_group_peer_name(nameFromHistory, key);
            name = kept.isEmpty() ? HelperFriend.member_fallback_label(key) : kept;
        }
        return new AirNewContactModel.GroupMember(gid, key, name, groupName(gid),
                                                  waitsFor(gid, key, System.currentTimeMillis()));
    }

    /**
     * The newest message or file of the member in the group's history, received or sent privately to us; a row
     * nobody confirmed is not theirs (GRP-29, rule 5).
     */
    @Nullable
    private static GroupMessage newestMessageFrom(final String gid, final String key)
    {
        for (final String variant : new String[]{key, key.toLowerCase(Locale.ROOT)})
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().group_identifierEq(gid)
                    .tox_group_peer_pubkeyEq(variant).TRIFA_SYNC_TYPENotEq(UNCONFIRMED)
                    .orderBySent_timestampDesc().limit(1).toList();
            if (rows != null && !rows.isEmpty())
            {
                return rows.get(0);
            }
        }
        return null;
    }

    /** One of our private messages in the group went to the member. */
    private static boolean sentPrivatelyTo(final String gid, final String key)
    {
        for (final String variant : new String[]{key, key.toLowerCase(Locale.ROOT)})
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().group_identifierEq(gid)
                    .sent_privately_to_tox_group_peer_pubkeyEq(variant).limit(1).toList();
            if (rows != null && !rows.isEmpty())
            {
                return true;
            }
        }
        return false;
    }

    /** The groups we are in now, by their ids in lower case, with their numbers; none while Tox is not up. */
    private static Map<String, Long> ourGroups()
    {
        final Map<String, Long> groups = new LinkedHashMap<>();
        if (!TrifaToxService.is_tox_started)
        {
            return groups;
        }
        final long[] numbers;
        try
        {
            numbers = MainActivity.tox_group_get_grouplist();
        }
        catch (Throwable e)
        {
            return groups;
        }
        if (numbers == null)
        {
            return groups;
        }
        for (final long groupNum : numbers)
        {
            // A group being left is gone for the app (GroupPendingLeaves) while toxcore still holds it.
            if (groupNum < 0 || GroupPendingLeaves.holdsGroupNumber(groupNum))
            {
                continue;
            }
            final String gid = tox_group_by_groupnum__wrapper(groupNum);
            if (gid != null && !gid.isEmpty())
            {
                groups.put(gid.toLowerCase(Locale.ROOT), groupNum);
            }
        }
        return groups;
    }

    // ---- storage ----
    // The offers are read and taken from the toxcore thread (a contact request), from WORK (an accept packet, the
    // waiting offers) and from the screens (a new offer), so these are synchronized: whichever answer comes first
    // takes the offer, and only that one adds. toxcore is never asked while the lock is held.

    private static synchronized void keepOffer(final String gid, final String member, final String name,
                                               final String nonce, final long at, final boolean waiting)
    {
        keepOffer(gid, member, name, nonce, at, waiting, null);
    }

    /** forContact: the contact an offer to a contact (GRP-23) is made for, upper case; null for an offer to anyone. */
    private static synchronized void keepOffer(final String gid, final String member, final String name,
                                               final String nonce, final long at, final boolean waiting,
                                               @Nullable final String forContact)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        final String toMember = OFFER_TO_MEMBER_KEY + gid + ":" + member;
        final String previous = rows.get(toMember);
        if (previous != null && !previous.equals(nonce))
        {
            rows.remove(OFFER_KEY + previous);
            unlistWaiting(gid, previous);
        }
        final JsonObject offer = new JsonObject();
        offer.addProperty(FIELD_GROUP, gid);
        offer.addProperty(FIELD_MEMBER, member);
        offer.addProperty(FIELD_NAME, name);
        offer.addProperty(FIELD_AT, at);
        if (waiting)
        {
            offer.addProperty(FIELD_WAITING, true);
        }
        if (forContact != null)
        {
            offer.addProperty(FIELD_FOR, forContact);
        }
        rows.put(OFFER_KEY + nonce, offer.toString());
        rows.put(toMember, nonce);
        if (waiting)
        {
            listWaiting(gid, nonce);
        }
    }

    /** The packet an offer goes as: an offer to a contact (63) for one made for a contact, else an offer (61). */
    private static byte kindOf(final JsonObject offer)
    {
        return string(offer, FIELD_FOR).isEmpty() ? GroupContactPackets.PKT_OFFER
                                                  : GroupContactPackets.PKT_OFFER_TO_CONTACT;
    }

    /** An offer of ours to the member in the group waits, or went and is still in its thirty days unanswered. */
    private static synchronized boolean hasOfferTo(final String gid, final String member, final long now)
    {
        final String nonce = ROWS.get(OFFER_TO_MEMBER_KEY + gid + ":" + member);
        final JsonObject offer = nonce == null ? null : parse(ROWS.get(OFFER_KEY + nonce));
        return offer != null && now - at(offer) <= OFFER_LIFETIME_MS;
    }

    /**
     * The pending offer with this nonce, one that went, still in its thirty days; an older one is forgotten. Null
     * for a waiting one: it has not gone.
     */
    @Nullable
    private static synchronized JsonObject loadSentOffer(final String nonce, final long now)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer == null || isWaiting(offer))
        {
            return null;
        }
        if (now - at(offer) > OFFER_LIFETIME_MS)
        {
            dropOffer(nonce, offer);
            return null;
        }
        return offer;
    }

    /** The offer that went, answered: it no longer waits. Null for none, and for a waiting one, which has not gone. */
    @Nullable
    private static synchronized JsonObject takeSentOffer(final String nonce)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer != null && isWaiting(offer))
        {
            return null;
        }
        dropOffer(nonce, offer);
        return offer;
    }

    /** As takeSentOffer, but an offer to a contact (GRP-23) is left where it is: null. */
    @Nullable
    private static synchronized JsonObject takeSentOfferToAnyone(final String nonce)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer != null && !string(offer, FIELD_FOR).isEmpty())
        {
            return null;
        }
        return takeSentOffer(nonce);
    }

    /** The group's waiting offer with this nonce, still in its thirty days; null for none. An older one is dropped. */
    @Nullable
    private static synchronized JsonObject dueWaiting(final String gid, final String nonce, final long now)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer == null || !isWaiting(offer) || !gid.equals(string(offer, FIELD_GROUP)))
        {
            unlistWaiting(gid, nonce);
            return null;
        }
        if (now - at(offer) > OFFER_LIFETIME_MS)
        {
            Log.i(TAG, "a waiting offer is thirty days old: dropped");
            dropOffer(nonce, offer);
            return null;
        }
        return offer;
    }

    /**
     * The waiting offer goes now: a pending one from {@code now} on. The time it was made, or -1 when it no longer
     * waits (answered, replaced or dropped meanwhile): then it does not go.
     */
    private static synchronized long goesNow(final String gid, final String nonce, final long now)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer == null || !isWaiting(offer))
        {
            return -1;
        }
        final long madeAt = at(offer);
        offer.remove(FIELD_WAITING);
        offer.addProperty(FIELD_AT, now);
        ROWS.put(OFFER_KEY + nonce, offer.toString());
        unlistWaiting(gid, nonce);
        return madeAt;
    }

    /** toxcore did not take it: it waits again, from when it was made, unless something else came for it meanwhile. */
    private static synchronized void waitsAgain(final String gid, final String nonce, final long wentAt,
                                                final long madeAt)
    {
        final JsonObject offer = parse(ROWS.get(OFFER_KEY + nonce));
        if (offer == null || isWaiting(offer) || at(offer) != wentAt)
        {
            return;
        }
        offer.addProperty(FIELD_WAITING, true);
        offer.addProperty(FIELD_AT, madeAt);
        ROWS.put(OFFER_KEY + nonce, offer.toString());
        listWaiting(gid, nonce);
    }

    /** An offer of ours to the member waits for them in the group now. */
    static synchronized boolean waitsFor(final String groupId, final String memberKey, final long now)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        if (!rows.ready())
        {
            return false;
        }
        final String nonce = rows.get(OFFER_TO_MEMBER_KEY + groupId.toLowerCase(Locale.ROOT) + ":"
                                      + memberKey.toUpperCase(Locale.ROOT));
        final JsonObject offer = nonce == null ? null : parse(rows.get(OFFER_KEY + nonce));
        return offer != null && isWaiting(offer) && now - at(offer) <= OFFER_LIFETIME_MS;
    }

    private static synchronized void dropOffer(final String nonce)
    {
        dropOffer(nonce, parse(ROWS.get(OFFER_KEY + nonce)));
    }

    /** The offer goes: its row, the member's pointer to it, and its place among the group's waiting offers. */
    private static synchronized void dropOffer(final String nonce, @Nullable final JsonObject offer)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        rows.remove(OFFER_KEY + nonce);
        if (offer == null)
        {
            return;
        }
        final String gid = string(offer, FIELD_GROUP);
        final String toMember = OFFER_TO_MEMBER_KEY + gid + ":" + string(offer, FIELD_MEMBER);
        if (nonce.equals(rows.get(toMember)))
        {
            rows.remove(toMember);
        }
        if (isWaiting(offer))
        {
            unlistWaiting(gid, nonce);
        }
    }

    /** The nonces of the group's waiting offers, oldest first. */
    private static synchronized List<String> waitingNonces(final String gid)
    {
        final List<String> nonces = new ArrayList<>();
        final String json = ROWS.get(WAITING_KEY + gid);
        if (json == null || json.isEmpty())
        {
            return nonces;
        }
        try
        {
            final JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray())
            {
                for (final JsonElement element : root.getAsJsonArray())
                {
                    if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString())
                    {
                        nonces.add(element.getAsString());
                    }
                }
            }
        }
        catch (RuntimeException ignored)
        {
        }
        return nonces;
    }

    private static synchronized void listWaiting(final String gid, final String nonce)
    {
        final List<String> nonces = waitingNonces(gid);
        if (!nonces.contains(nonce))
        {
            nonces.add(nonce);
            writeWaiting(gid, nonces);
        }
    }

    private static synchronized void unlistWaiting(final String gid, final String nonce)
    {
        final List<String> nonces = waitingNonces(gid);
        if (nonces.remove(nonce))
        {
            writeWaiting(gid, nonces);
        }
    }

    private static void writeWaiting(final String gid, final List<String> nonces)
    {
        if (nonces.isEmpty())
        {
            ROWS.remove(WAITING_KEY + gid);
            return;
        }
        final JsonArray array = new JsonArray();
        for (final String nonce : nonces)
        {
            array.add(nonce);
        }
        ROWS.put(WAITING_KEY + gid, array.toString());
    }

    private static boolean isWaiting(final JsonObject offer)
    {
        final JsonElement value = offer.get(FIELD_WAITING);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
               && value.getAsBoolean();
    }

    private static long at(final JsonObject offer)
    {
        final JsonElement at = offer.get(FIELD_AT);
        return at != null && at.isJsonPrimitive() && at.getAsJsonPrimitive().isNumber() ? at.getAsLong() : 0L;
    }

    @Nullable
    private static JsonObject loadMember(@Nullable final String gid, @Nullable final String member)
    {
        if (gid == null || member == null || !ROWS.ready())
        {
            return null;
        }
        return parse(ROWS.get(MEMBER_KEY + gid.toLowerCase(Locale.ROOT) + ":" + member.toUpperCase(Locale.ROOT)));
    }

    // ---- the proof (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md) ----

    /**
     * A member of a group tied to a contact by the exchange: a claim until the contact confirmed it, a link after. The
     * group's id in lower case, the keys upper case, the ID upper case or empty, the nonce of the offer lower case or
     * empty.
     */
    static final class Claim
    {
        final String groupId;
        final String memberKey;
        final String contactKey;
        final String address;
        final String name;
        final String nonce;
        final boolean acceptWaits;
        final boolean madeByExchange;
        /** When it was made, in ms since 1970; 0 for one kept before the proof, which waits for its answer for good. */
        final long since;
        final boolean confirmed;
        /** Our key in the group when its contact confirmed it, upper case; empty for none. */
        final String selfKey;

        Claim(final String groupId, final String memberKey, final String contactKey, final String address,
              final String name, final String nonce, final boolean acceptWaits, final boolean madeByExchange,
              final long since, final boolean confirmed, final String selfKey)
        {
            this.groupId = groupId;
            this.memberKey = memberKey;
            this.contactKey = contactKey;
            this.address = address;
            this.name = name;
            this.nonce = nonce;
            this.acceptWaits = acceptWaits;
            this.madeByExchange = madeByExchange;
            this.since = since;
            this.confirmed = confirmed;
            this.selfKey = selfKey;
        }
    }

    private static boolean isConfirmed(@Nullable final JsonObject row)
    {
        return row != null && flag(row, FIELD_CONFIRMED);
    }

    private static boolean flag(final JsonObject row, final String name)
    {
        final JsonElement value = row.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
               && value.getAsBoolean();
    }

    private static long number(final JsonObject row, final String name)
    {
        final JsonElement value = row.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsLong()
                                                                                                    : 0L;
    }

    /** The link of a member, which its contact confirmed; null for none (a claim is none). */
    @Nullable
    private static JsonObject loadLink(@Nullable final String gid, @Nullable final String member)
    {
        final JsonObject known = loadMember(gid, member);
        return isConfirmed(known) ? known : null;
    }

    /** The member is linked to that contact already. */
    static boolean isLinked(final String gid, final String member, final String contactKey)
    {
        final JsonObject link = loadLink(gid, member);
        return link != null && contactKey.equalsIgnoreCase(string(link, FIELD_KEY));
    }

    /** The slot of a member's claim among the rows. */
    private static String claimSlot(final String gid, final String member)
    {
        return CLAIM_KEY + gid.toLowerCase(Locale.ROOT) + ":" + member.toUpperCase(Locale.ROOT);
    }

    private static String memberSlot(final String gid, final String member)
    {
        return MEMBER_KEY + gid.toLowerCase(Locale.ROOT) + ":" + member.toUpperCase(Locale.ROOT);
    }

    @Nullable
    private static Claim claimOf(final String slot, @Nullable final String value, final boolean ofMembers)
    {
        final JsonObject row = parse(value);
        final MemberOfContact member = ofMembers ? memberOfRow(slot) : memberOfClaimRow(slot);
        final String contact = ContactIds.cleanKey(row == null ? null : string(row, FIELD_KEY));
        if (row == null || member == null || contact == null)
        {
            return null;
        }
        final String address = ContactIds.cleanId(string(row, FIELD_ADDRESS));
        return new Claim(member.groupId, member.memberKey, contact, address == null ? "" : address,
                         string(row, FIELD_NAME), string(row, FIELD_NONCE).toLowerCase(Locale.ROOT),
                         flag(row, FIELD_ACCEPT_WAITS), flag(row, FIELD_MADE), number(row, FIELD_SINCE),
                         isConfirmed(row), string(row, FIELD_SELF).toUpperCase(Locale.ROOT));
    }

    /** The claim or the link of that member, a claim made since first; null for none. */
    @Nullable
    private static Claim recordOf(final String gid, final String member)
    {
        final String claim = claimSlot(gid, member);
        final Claim made = claimOf(claim, ROWS.get(claim), false);
        if (made != null)
        {
            return made;
        }
        final String kept = memberSlot(gid, member);
        return claimOf(kept, ROWS.get(kept), true);
    }

    /** The group and the member a row of CLAIM_KEY is kept for: "kq_group_contact_claim:<group id>:<KEY>". */
    @Nullable
    private static MemberOfContact memberOfClaimRow(@Nullable final String rowKey)
    {
        return rowKey == null || !rowKey.startsWith(CLAIM_KEY) ? null
                                                               : memberOfRow(MEMBER_KEY + rowKey.substring(CLAIM_KEY.length()));
    }

    /**
     * Keeps a claim of the exchange (section 3), in place of one of that member: false, and nothing kept, when its
     * contact denied it less than a day ago (section 4), or the member is linked to that contact already.
     */
    static synchronized boolean keepClaim(final String gid, final String member, final String contactKey,
                                          @Nullable final String address, @Nullable final String name,
                                          @Nullable final String nonce, final boolean acceptWaits,
                                          final boolean madeByExchange)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        final String group = GroupInviteMembers.cleanGroupId(gid);
        final String memberKey = ContactIds.cleanKey(member);
        final String contact = ContactIds.cleanKey(contactKey);
        if (group == null || memberKey == null || contact == null || !rows.ready())
        {
            return false;
        }
        final long now = System.currentTimeMillis();
        if (!GroupMemberProof.keptOnArrival(deniedMsAgo(group, memberKey, contact, now)))
        {
            Log.i(TAG, "a claim its contact denied lately: dropped");
            return false;
        }
        if (isLinked(group, memberKey, contact))
        {
            return false;
        }
        final JsonObject row = new JsonObject();
        row.addProperty(FIELD_KEY, contact);
        final String id = ContactIds.cleanId(address);
        row.addProperty(FIELD_ADDRESS, id != null && id.startsWith(contact) ? id : "");
        row.addProperty(FIELD_NAME, name == null ? "" : name);
        row.addProperty(FIELD_NONCE, nonce == null ? "" : nonce.toLowerCase(Locale.ROOT));
        if (acceptWaits)
        {
            row.addProperty(FIELD_ACCEPT_WAITS, true);
        }
        if (madeByExchange)
        {
            row.addProperty(FIELD_MADE, true);
        }
        row.addProperty(FIELD_SINCE, now);
        rows.put(claimSlot(group, memberKey), row.toString());
        // A member kept before the proof is this claim from now on.
        final JsonObject before = parse(rows.get(memberSlot(group, memberKey)));
        if (before != null && !isConfirmed(before))
        {
            rows.remove(memberSlot(group, memberKey));
        }
        return true;
    }

    /** The claims of a contact that are no links yet: new ones and members kept before the proof. */
    static List<Claim> claimsOfContact(@Nullable final String contactKey)
    {
        final List<Claim> claims = new ArrayList<>();
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null)
        {
            return claims;
        }
        for (final Map.Entry<String, String> row : SCAN.rows(CLAIM_LIKE, CLAIM_KEY))
        {
            final Claim claim = claimOf(row.getKey(), row.getValue(), false);
            if (claim != null && contact.equals(claim.contactKey))
            {
                claims.add(claim);
            }
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE, MEMBER_KEY))
        {
            final Claim claim = claimOf(row.getKey(), row.getValue(), true);
            if (claim != null && !claim.confirmed && contact.equals(claim.contactKey))
            {
                claims.add(claim);
            }
        }
        return claims;
    }

    /** The links of a group (GRP-21, and the accepts that wait). */
    static List<Claim> linksOfGroup(@Nullable final String groupId)
    {
        final List<Claim> links = new ArrayList<>();
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        if (gid == null)
        {
            return links;
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE_OF_GROUP + gid + ":%",
                                                              MEMBER_KEY + gid + ":"))
        {
            final Claim link = claimOf(row.getKey(), row.getValue(), true);
            if (link != null && link.confirmed)
            {
                links.add(link);
            }
        }
        return links;
    }

    /** Section 4: the contact's yes: the claim is a link, with our own key in the group now. */
    static synchronized void confirmClaim(final Claim claim, @Nullable final String selfKey)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        if (!rows.ready())
        {
            return;
        }
        final JsonObject link = new JsonObject();
        link.addProperty(FIELD_KEY, claim.contactKey);
        link.addProperty(FIELD_ADDRESS, claim.address);
        link.addProperty(FIELD_CONFIRMED, true);
        final String self = ContactIds.cleanKey(selfKey);
        if (self != null)
        {
            link.addProperty(FIELD_SELF, self);
        }
        if (!claim.nonce.isEmpty())
        {
            link.addProperty(FIELD_NONCE, claim.nonce);
        }
        if (claim.acceptWaits)
        {
            link.addProperty(FIELD_ACCEPT_WAITS, true);
        }
        if (claim.since > 0)
        {
            link.addProperty(FIELD_SINCE, claim.since);
        }
        rows.put(memberSlot(claim.groupId, claim.memberKey), link.toString());
        rows.remove(claimSlot(claim.groupId, claim.memberKey));
        // KHANDAQ (inbox #81): the member shows the contact's photo from now on, and the conversation with the
        // contact says when they are online in the group only.
        AirMemberContacts.forgetGroup(claim.groupId);
        AirRepository.requestChatRefresh();
    }

    /** Drops the claim of a member, and a member kept before the proof; never a link. */
    static synchronized void dropClaim(final String gid, final String member)
    {
        final GroupMessageTombstones.Rows rows = ROWS;
        if (!rows.ready())
        {
            return;
        }
        rows.remove(claimSlot(gid, member));
        final JsonObject before = parse(rows.get(memberSlot(gid, member)));
        if (before != null && !isConfirmed(before))
        {
            rows.remove(memberSlot(gid, member));
        }
    }

    /** Whether the accept of a link still waits to go. */
    static synchronized void setAcceptWaits(final String gid, final String member, final boolean waits)
    {
        final JsonObject link = loadLink(gid, member);
        if (link == null || flag(link, FIELD_ACCEPT_WAITS) == waits)
        {
            return;
        }
        if (waits)
        {
            link.addProperty(FIELD_ACCEPT_WAITS, true);
        }
        else
        {
            link.remove(FIELD_ACCEPT_WAITS);
        }
        ROWS.put(memberSlot(gid, member), link.toString());
    }

    /** GRP-21: our key in the group kept with a link. */
    static synchronized void setLinkSelfKey(final String gid, final String member, final String selfKey)
    {
        final JsonObject link = loadLink(gid, member);
        final String self = ContactIds.cleanKey(selfKey);
        if (link == null || self == null || self.equals(string(link, FIELD_SELF)))
        {
            return;
        }
        link.addProperty(FIELD_SELF, self);
        ROWS.put(memberSlot(gid, member), link.toString());
    }

    /** The whole ID of a link of that member and contact, from a packet of the member, who proved to be them. */
    private static synchronized void fillLinkId(final String gid, final String member, final String contactKey,
                                                @Nullable final String address)
    {
        final JsonObject link = loadLink(gid, member);
        final String id = ContactIds.cleanId(address);
        if (link == null || id == null || !contactKey.equalsIgnoreCase(string(link, FIELD_KEY))
            || !id.startsWith(contactKey.toUpperCase(Locale.ROOT)) || id.equals(string(link, FIELD_ADDRESS)))
        {
            return;
        }
        link.addProperty(FIELD_ADDRESS, id);
        ROWS.put(memberSlot(gid, member), link.toString());
    }

    /** A claim or a link of that member and contact without an ID. */
    private static synchronized boolean withoutId(final String gid, final String member, final String contactKey)
    {
        final JsonObject claim = parse(ROWS.get(claimSlot(gid, member)));
        if (claim != null && contactKey.equalsIgnoreCase(string(claim, FIELD_KEY)))
        {
            return string(claim, FIELD_ADDRESS).isEmpty();
        }
        final JsonObject known = loadMember(gid, member);
        return known != null && contactKey.equalsIgnoreCase(string(known, FIELD_KEY))
               && string(known, FIELD_ADDRESS).isEmpty();
    }

    /** Their request came first: the ID of their accept fills the claim or the link; the contact's own for a link. */
    private static synchronized boolean fillClaimId(final String gid, final String member, final String contactKey,
                                                    @Nullable final String address)
    {
        final String id = ContactIds.cleanId(address);
        if (id == null || !id.startsWith(contactKey.toUpperCase(Locale.ROOT)))
        {
            return false;
        }
        final String slot = claimSlot(gid, member);
        final JsonObject claim = parse(ROWS.get(slot));
        if (claim != null && contactKey.equalsIgnoreCase(string(claim, FIELD_KEY)))
        {
            claim.addProperty(FIELD_ADDRESS, id);
            ROWS.put(slot, claim.toString());
            return true;
        }
        final JsonObject known = loadMember(gid, member);
        if (known == null || !contactKey.equalsIgnoreCase(string(known, FIELD_KEY)))
        {
            return false;
        }
        known.addProperty(FIELD_ADDRESS, id);
        ROWS.put(memberSlot(gid, member), known.toString());
        if (isConfirmed(known))
        {
            ContactIds.learn(id);
        }
        return true;
    }

    /**
     * Section 3: the claims made thirty days ago or more go (those kept before the proof wait for their answer), and
     * so do the accepts of links that waited as long.
     */
    static void pruneClaims(final long now)
    {
        for (final Map.Entry<String, String> row : SCAN.rows(CLAIM_LIKE, CLAIM_KEY))
        {
            final Claim claim = claimOf(row.getKey(), row.getValue(), false);
            if (claim != null && claim.since > 0 && now - claim.since >= GroupMemberProof.CLAIM_KEEP_MS)
            {
                synchronized (GroupContactExchange.class)
                {
                    ROWS.remove(row.getKey());
                }
            }
        }
        for (final Map.Entry<String, String> row : SCAN.rows(MEMBER_LIKE, MEMBER_KEY))
        {
            final Claim link = claimOf(row.getKey(), row.getValue(), true);
            if (link != null && link.confirmed && link.acceptWaits && link.since > 0
                && now - link.since >= GroupMemberProof.CLAIM_KEEP_MS)
            {
                setAcceptWaits(link.groupId, link.memberKey, false);
            }
        }
    }

    /** The contact said no about the member (section 4): the quiet day starts at now. */
    static synchronized void noteDenial(final String gid, final String member, final String contactKey, final long now)
    {
        final String group = GroupInviteMembers.cleanGroupId(gid);
        final String memberKey = ContactIds.cleanKey(member);
        final String contact = ContactIds.cleanKey(contactKey);
        if (group == null || memberKey == null || contact == null || !ROWS.ready())
        {
            return;
        }
        ROWS.put(DENIED_KEY + group + ":" + memberKey + ":" + contact, Long.toString(now));
    }

    /** How long before now the contact said no about the member; -1 for never. */
    static synchronized long deniedMsAgo(final String gid, final String member, final String contactKey,
                                         final long now)
    {
        final String at = ROWS.ready() ? ROWS.get(DENIED_KEY + gid.toLowerCase(Locale.ROOT) + ":"
                                                  + member.toUpperCase(Locale.ROOT) + ":"
                                                  + contactKey.toUpperCase(Locale.ROOT)) : null;
        if (at == null)
        {
            return -1;
        }
        try
        {
            return Math.max(0L, now - Long.parseLong(at));
        }
        catch (NumberFormatException e)
        {
            return -1;
        }
    }

    /** The member is online in the group now. */
    static boolean memberOnline(final String gid, final String member)
    {
        final Groups groups = GROUPS;
        final long groupNum = groups.groupNumber(gid);
        return groupNum >= 0 && groups.onlinePeer(groupNum, gid, member) >= 0;
    }

    /** Our own key in the group now, upper case; null while we are not in it. */
    @Nullable
    static String ownKeyIn(final String gid)
    {
        final Groups groups = GROUPS;
        final long groupNum = groups.groupNumber(gid);
        return groupNum < 0 ? null : ContactIds.cleanKey(groups.ownKey(groupNum));
    }

    /** The accept with our ID to the member now: true when toxcore took it. */
    static boolean sendAcceptNow(final String gid, final String member, @Nullable final String nonceHex)
    {
        final Groups groups = GROUPS;
        final long groupNum = groups.groupNumber(gid);
        final long peerId = groupNum < 0 ? -1 : groups.onlinePeer(groupNum, gid, member);
        final byte[] address = peerId < 0 ? null : ownAddress(groups);
        final byte[] nonce = nonceHex == null ? null : GroupContactPackets.fromHex(nonceHex, GroupContactPackets.NONCE_BYTES);
        final byte[] packet = address == null || nonce == null ? null
                                                               : GroupContactPackets.build(GroupContactPackets.PKT_ACCEPT,
                                                                                           address, nonce);
        return packet != null && groups.send(groupNum, peerId, packet);
    }

    /** Section 4: the accepts that waited for their proof go to the members of the group online now. */
    static int sendWaitingAccepts(final String gid)
    {
        int sent = 0;
        for (final Claim link : linksOfGroup(gid))
        {
            if (link.acceptWaits && memberOnline(link.groupId, link.memberKey)
                && sendAcceptNow(link.groupId, link.memberKey, link.nonce))
            {
                setAcceptWaits(link.groupId, link.memberKey, false);
                sent++;
                Log.i(TAG, "an accept that waited for its proof went");
            }
        }
        return sent;
    }

    /**
     * GRP-21 (section 7): toxcore gave us a new key in the group (we joined it again): every member we are linked with
     * there hears a silent offer from it, which they prove as any other. The number of offers made.
     */
    static int ownKeyChanged(@Nullable final String groupId, @Nullable final String newKey, final long now)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        final String key = ContactIds.cleanKey(newKey);
        if (gid == null || key == null || !ROWS.ready())
        {
            return 0;
        }
        int offered = 0;
        for (final Claim link : linksOfGroup(gid))
        {
            final GroupMemberProof.Reoffer reoffer = GroupMemberProof.reoffer(
                    true, HelperFriend.lookup_friendlist_by_pubkey(link.contactKey) != null, link.selfKey, key);
            if (reoffer.goes)
            {
                final byte[] nonce = new byte[GroupContactPackets.NONCE_BYTES];
                RANDOM.nextBytes(nonce);
                keepOffer(gid, link.memberKey, link.name.isEmpty() ? memberName(gid, link.memberKey) : link.name,
                          GroupContactPackets.toHex(nonce, 0, nonce.length).toLowerCase(Locale.ROOT), now, true);
                offered++;
            }
            if (!reoffer.keptSelfKeyAfter.isEmpty())
            {
                setLinkSelfKey(gid, link.memberKey, reoffer.keptSelfKeyAfter);
            }
        }
        if (offered > 0)
        {
            tryWaitingOffers(gid, now);
        }
        return offered;
    }

    /** GRP-21: our key in the group changed; the silent offers are made off the caller's thread. */
    static void ownKeyChangedLater(@Nullable final String groupId, @Nullable final String newKey)
    {
        try
        {
            WORK.execute(() -> {
                try
                {
                    ownKeyChanged(groupId, newKey, System.currentTimeMillis());
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "ownKeyChanged:EE:" + e.getMessage());
                }
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "ownKeyChangedLater:EE:" + e.getMessage());
        }
    }

    /**
     * GRP-23 (section 13): the contact joined the group by our invitation of invitedMsAgo before and named memberKey as
     * theirs there. A silent offer to a contact (63) waits for that member, and goes as soon as they are online in the
     * group, unless the rules of GroupMemberProof.offersToContact say no. True when it was made.
     */
    static boolean offerToContact(@Nullable final String groupId, @Nullable final String memberKey,
                                  @Nullable final String contactKey, final long invitedMsAgo, final long now)
    {
        final String gid = GroupInviteMembers.cleanGroupId(groupId);
        final String member = ContactIds.cleanKey(memberKey);
        final String contact = ContactIds.cleanKey(contactKey);
        if (gid == null || member == null || contact == null || !ROWS.ready() || GROUPS.groupNumber(gid) < 0)
        {
            return false;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): while the list of blocked keys does not read, the offer waits and is
        // made once it reads, as late as it is then.
        if (AirBlockList.holdsUntilRead(() -> offerToContactLater(groupId, memberKey, contactKey,
                                                                  invitedMsAgo + (System.currentTimeMillis() - now))))
        {
            Log.i(TAG, "offer to a contact: waits for the list of blocked keys to read");
            return false;
        }
        // KHANDAQ (SYS-08): so while the hidden members do not read: a member hidden here gets no offer.
        if (GroupHiddenMembers.holdsUntilRead(() -> offerToContactLater(groupId, memberKey, contactKey,
                                                                        invitedMsAgo + (System.currentTimeMillis()
                                                                                        - now))))
        {
            Log.i(TAG, "offer to a contact: waits for the hidden members to read");
            return false;
        }
        final boolean blocked = AirBlockList.isBlocked(contact);
        final boolean hidden = GroupHiddenMembers.isHidden(gid, member);
        final String name = memberName(gid, member);
        final byte[] nonce = new byte[GroupContactPackets.NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        synchronized (GroupContactExchange.class)
        {
            final GroupMemberProof.ContactOffer rule = GroupMemberProof.offersToContact(
                    GroupInviteMembers.WHY_JOINED, invitedMsAgo, loadLink(gid, member) != null,
                    hasOfferTo(gid, member, now), blocked, hidden);
            if (!rule.offer)
            {
                Log.i(TAG, "offer to a contact: not made (linked, an offer of ours, blocked, hidden or too late)");
                return false;
            }
            keepOffer(gid, member, name, GroupContactPackets.toHex(nonce, 0, nonce.length).toLowerCase(Locale.ROOT),
                      now, true, contact);
        }
        Log.i(TAG, "offer to a contact: it waits for the member who joined by our invitation");
        tryWaitingOffers(gid, now);
        return true;
    }

    /** GRP-23: offerToContact off the caller's thread, toxcore's callback of packet 162. */
    static void offerToContactLater(@Nullable final String groupId, @Nullable final String memberKey,
                                    @Nullable final String contactKey, final long invitedMsAgo)
    {
        try
        {
            WORK.execute(() -> {
                try
                {
                    offerToContact(groupId, memberKey, contactKey, invitedMsAgo, System.currentTimeMillis());
                }
                catch (Throwable e)
                {
                    Log.i(TAG, "offerToContact:EE:" + e.getMessage());
                }
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "offerToContactLater:EE:" + e.getMessage());
        }
    }

    /**
     * GRP-23: the contact was removed or blocked: our offers to a contact made for them go, waiting or gone, in every
     * group. The number that went.
     */
    static int forgetOffersFor(@Nullable final String contactKey)
    {
        final String contact = ContactIds.cleanKey(contactKey);
        if (contact == null || !ROWS.ready())
        {
            return 0;
        }
        int dropped = 0;
        for (final Map.Entry<String, String> row : SCAN.rows(OFFER_LIKE, OFFER_KEY))
        {
            synchronized (GroupContactExchange.class)
            {
                final JsonObject offer = parse(ROWS.get(row.getKey()));
                if (offer != null && contact.equals(string(offer, FIELD_FOR)))
                {
                    dropOffer(row.getKey().substring(OFFER_KEY.length()), offer);
                    dropped++;
                }
            }
        }
        return dropped;
    }

    /** A contact removed: their claims go; a link stays, shown only while the key is a contact. */
    static void forgetClaimsOf(@Nullable final String contactKey)
    {
        for (final Claim claim : claimsOfContact(contactKey))
        {
            dropClaim(claim.groupId, claim.memberKey);
        }
    }

    /** The groups we are in now, by their ids in lower case, with their numbers. */
    static Map<String, Long> heldGroupNumbers()
    {
        return ourGroups();
    }

    // ---- contacts ----

    /** The member who accepted our offer becomes a contact without a request back: we asked first. */
    private static void addAsked(final String publicKey, final String name)
    {
        if (HelperFriend.lookup_friendlist_by_pubkey(publicKey) != null)
        {
            AirRequestStore.remove(publicKey);
            return;
        }
        // Marked first, as Accept on a card does, so the new contact never reads as our own pending request.
        AirRequestStore.markAccepted(publicKey);
        final long friendnum = MainActivity.tox_friend_add_norequest(publicKey);
        if (friendnum < 0 || friendnum == UINT32_MAX_JAVA)
        {
            Log.i(TAG, "addAsked: toxcore refused, " + friendnum);
            if (!HelperFriend.sync_tox_friend_to_contacts(publicKey))
            {
                return;
            }
        }
        else
        {
            HelperGeneric.update_savedata_file_wrapper_async();
            AirBlockList.unblock(publicKey);
            if (!HelperFriend.persist_new_friend_contact(publicKey, friendnum))
            {
                return;
            }
        }
        AirRequestStore.remove(publicKey);
        nameContact(publicKey, name);
        AirRepository.requestRefresh();
        sayAdded(publicKey, name);
    }

    /** Whether a contact is in the list, by their key (the test of addAsked above). */
    static Predicate<String> contactThere =
            key -> HelperFriend.lookup_friendlist_by_pubkey(key) != null;

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): "X is now in your contacts", with no tap of the person's: under a
     * lock it waits for the lock to go, within ToastGate's ten minutes, and only while the contact is still there.
     */
    static void sayAdded(final String publicKey, final String name)
    {
        if (MainActivity.context_s != null && !TextUtils.isEmpty(name))
        {
            HelperGeneric.display_toast(MainActivity.context_s.getString(R.string.air_group_contact_added_format, NameRules.isolate(name)),
                                        false, 300, ToastGate.Keep.untilUnlock(ToastGate.UNTIL_UNLOCK_MS,
                                                                               () -> contactThere.test(publicKey)));
        }
    }

    /** A new contact is called by their name in the group until their own name arrives. */
    private static void nameContact(final String publicKey, @Nullable final String name)
    {
        if (TextUtils.isEmpty(name))
        {
            return;
        }
        // KHANDAQ (docs/NAMES.md §5.2): a label of the member's key ("Member #A1B2C3") is no name to keep.
        final String cleaned = NameRules.sanitizeIncomingName(name);
        if (cleaned.isEmpty() || name.indexOf('#') >= 0)
        {
            return;
        }
        try
        {
            final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(publicKey);
            if (friend == null || !(TextUtils.isEmpty(friend.name)
                                    || HelperFriend.is_placeholder_friend_name(friend.name, publicKey)))
            {
                return;
            }
            friend.name = cleaned;
            HelperFriend.update_friend_in_db_name(friend);
            HelperFriend.update_single_friend_in_friendlist_view(friend);
        }
        catch (Exception e)
        {
            Log.i(TAG, "nameContact:EE:" + e.getMessage());
        }
    }

    // ---- names ----

    /** The name a member has in the group (cleaned), else the label of their key ("Member #A1B2C3"). */
    static String memberName(final String gid, final String member)
    {
        final String name = knownName(gid, member);
        return TextUtils.isEmpty(name) ? HelperFriend.member_fallback_label(member) : name;
    }

    /**
     * The name a member has in the group now, else the one kept in its list of members, else the newest their entries
     * in its history kept (CNT-11, as the desktop and iOS look); null for none.
     */
    @Nullable
    private static String knownName(final String gid, final String member)
    {
        String name = null;
        try
        {
            name = HelperGroup.tox_group_peer_get_name__wrapper(gid, member);
        }
        catch (Exception ignored)
        {
        }
        if (TextUtils.isEmpty(name) || "-1".equals(name) || HelperGroup.is_short_hex_peer_id(name, member))
        {
            // KHANDAQ (docs/NAMES.md §5): the row keeps the name as it arrived; cleaned here.
            final GroupPeerDB peer = HelperGroup.lookup_group_peer_by_pubkey(gid, member);
            name = peer == null ? null : HelperGroup.clean_group_peer_name(peer.peer_name, member);
        }
        if (TextUtils.isEmpty(name) || "-1".equals(name))
        {
            name = nameInHistory(gid, member);
        }
        return TextUtils.isEmpty(name) || "-1".equals(name) ? null : name;
    }

    /** How many of a member's newest entries in a group are read for a name. */
    private static final int HISTORY_NAME_ROWS = 50;

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row of the group's history nobody
     * confirmed. The author it names and the name it came with are the claim of the member who relayed it, so neither
     * finds nor names anybody here. Every row is stored with its type, so the column is never empty.
     */
    private static final int UNCONFIRMED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;

    /**
     * The name the newest of a member's entries in the group kept (as it arrived, cleaned here); null for none. A row
     * nobody confirmed is not theirs (GRP-29, rule 5).
     */
    @Nullable
    private static String nameInHistory(@Nullable final String gid, @Nullable final String member)
    {
        if (orma == null || TextUtils.isEmpty(gid) || TextUtils.isEmpty(member))
        {
            return null;
        }
        final String trimmed = member.trim();
        final List<String> variants = new ArrayList<>();
        for (final String variant : new String[]{trimmed, trimmed.toUpperCase(Locale.ROOT), trimmed.toLowerCase(Locale.ROOT)})
        {
            if (!variants.contains(variant))
            {
                variants.add(variant);
            }
        }
        for (final String variant : variants)
        {
            try
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage()
                                                    .group_identifierEq(gid.toLowerCase(Locale.ROOT))
                                                    .tox_group_peer_pubkeyEq(variant)
                                                    .tox_group_peernameIsNotNull()
                                                    .TRIFA_SYNC_TYPENotEq(UNCONFIRMED)
                                                    .orderByIdDesc()
                                                    .limit(HISTORY_NAME_ROWS)
                                                    .toList();
                for (final GroupMessage row : rows)
                {
                    final String cleaned = HelperGroup.clean_group_peer_name(row.tox_group_peername, member);
                    if (!TextUtils.isEmpty(cleaned))
                    {
                        return cleaned;
                    }
                }
            }
            catch (Exception ignored)
            {
            }
        }
        return null;
    }

    /**
     * KHANDAQ (CNT-11, inbox #141): a waiting offer whose member had no name when it came (no name, or the label of their
     * key) takes the one known for them in the group by now, and keeps it: the store is told, so the card says it
     * after a restart too, whatever the group knows then, and Accept names the new contact by it. Called before the
     * cards are built; off the main thread.
     */
    static void learnWaitingNames()
    {
        final Map<String, String> learned = namesToLearn(AirRequestStore.snapshot(), NAMES);
        for (final Map.Entry<String, String> entry : learned.entrySet())
        {
            AirRequestStore.nameMember(entry.getKey(), entry.getValue());
        }
    }

    /** The names {@code names} knows for the members of waiting offers that kept none, by the key of the offer. */
    static Map<String, String> namesToLearn(@Nullable final List<AirRequestStore.Pending> waiting,
                                            final MemberNames names)
    {
        final Map<String, String> learned = new LinkedHashMap<>();
        if (waiting == null || names == null)
        {
            return learned;
        }
        for (final AirRequestStore.Pending pending : waiting)
        {
            if (pending == null || pending.group == null || !AirRequestStore.memberUnnamed(pending.group))
            {
                continue;
            }
            String known = null;
            try
            {
                known = names.known(pending.group.groupId, pending.group.memberKey);
            }
            catch (Exception ignored)
            {
            }
            if (AirRequestStore.isMemberName(known, pending.group.memberKey))
            {
                learned.put(pending.publicKey, known.trim());
            }
        }
        return learned;
    }

    static String groupName(final String gid)
    {
        String raw = "";
        try
        {
            if (orma != null)
            {
                final List<GroupDB> rows = orma.selectFromGroupDB().group_identifierEq(gid.toLowerCase(Locale.ROOT))
                                               .toList();
                if (rows != null && !rows.isEmpty() && rows.get(0).name != null)
                {
                    raw = rows.get(0).name;
                }
            }
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (docs/NAMES.md §8): display-safe.
        return HelperGroup.group_display_text(HelperGroup.get_group_display_name(gid, raw));
    }

    /** What a group is called in the words of a waiting offer: its name, else the start of its id. */
    static String groupLabel(final String gid, @Nullable final String groupName)
    {
        if (!TextUtils.isEmpty(groupName))
        {
            return groupName;
        }
        return gid == null ? "" : gid.substring(0, Math.min(GROUP_ID_SHOWN, gid.length()));
    }

    // ---- our own ID ----

    @Nullable
    private static byte[] ownAddress(final Groups groups)
    {
        return GroupContactPackets.fromHex(ownAddressHex(groups), GroupContactPackets.ADDRESS_BYTES);
    }

    /** Our ID now, upper case, from toxcore: with the antispam in use, also after a new one. "" while Tox is down. */
    private static String ownAddressHex(final Groups groups)
    {
        final String own = groups.ownAddress();
        return own == null ? "" : own.trim().toUpperCase(Locale.ROOT);
    }

    @Nullable
    private static JsonObject parse(@Nullable final String json)
    {
        if (json == null || json.isEmpty())
        {
            return null;
        }
        try
        {
            final JsonElement root = JsonParser.parseString(json);
            return root.isJsonObject() ? root.getAsJsonObject() : null;
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    private static String string(final JsonObject object, final String name)
    {
        final JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
               ? value.getAsString() : "";
    }

    /** toxcore and the running profile. */
    private static final class NativeGroups implements Groups
    {
        @Override
        public String ownAddress()
        {
            try
            {
                return MainActivity.get_my_toxid();
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return tox_group_by_groupid__wrapper(groupId);
        }

        @Override
        public long onlinePeer(final long groupNum, final String groupId, final String memberKey)
        {
            final long peerId = get_group_peernum_from_peer_pubkey(groupId, memberKey);
            if (peerId < 0)
            {
                return -1;
            }
            return MainActivity.tox_group_peer_get_connection_status(groupNum, peerId)
                   == ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value ? -1 : peerId;
        }

        @Override
        public boolean send(final long groupNum, final long peerId, final byte[] packet)
        {
            return is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_private_packet(groupNum, peerId, 1, packet, packet.length));
        }

        @Override
        public String ownKey(final long groupNum)
        {
            try
            {
                return ContactIds.cleanKey(MainActivity.tox_group_self_get_public_key(groupNum));
            }
            catch (Throwable e)
            {
                return null;
            }
        }
    }

    /** The rows of the database whose keys start with prefix, by the keyLike pattern like. */
    static List<Map.Entry<String, String>> scanDatabase(final String like, final String prefix)
    {
        final List<Map.Entry<String, String>> found = new ArrayList<>();
        if (orma == null)
        {
            return found;
        }
        try
        {
            final List<TRIFADatabaseGlobalsNew> rows = orma.selectFromTRIFADatabaseGlobalsNew().keyLike(like).toList();
            if (rows != null)
            {
                for (final TRIFADatabaseGlobalsNew row : rows)
                {
                    if (row != null && row.key != null && row.key.startsWith(prefix))
                    {
                        found.add(new AbstractMap.SimpleImmutableEntry<>(row.key, row.value));
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "scanDatabase:EE:" + e.getMessage());
        }
        return found;
    }
}
