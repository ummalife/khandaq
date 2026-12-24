package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (29.11.2026, inbox #70): which contacts are already in a group, for its invite list
 * (DESIGN-group-invite-members.md).
 * <p>
 * toxcore makes a new key pair for every group it creates or joins, so a member's key is never the key of a contact, and
 * an invitation tells its sender nothing back: "Invite to group" offered contacts who were in the group already and
 * said the invitation went. Only the member can say which member they are, so a Khandaq client tells the contact whose
 * invitation it took, or dropped because it is in that group already, in the friend custom lossless packet 162:
 * <pre>
 *   A2 | 4B 51 ("KQ") | 01 | why | the group's chat id (32) | the sender's own key in that group (32)      69 bytes
 * </pre>
 * why 01: I joined by your invitation; 02: I was already in the group when your invitation came. At most one packet
 * per contact and group in a minute, none retried, only to the contact the invitation came from.
 * <p>
 * The inviter keeps {group, contact} -> key in the group in the profile's g_opts rows, in place of an earlier one, and
 * drops its invitation of that contact to that group that waits for them to come online (GroupPendingInvites). A why 02
 * that answers an invitation of the last two minutes says "«name» is already in the group". The invite list
 * (FriendSelectSingleActivity with a group) shows a contact as already in the group, read but not chosen, while the
 * kept key, or the member the group exchange (GroupContactExchange) links to the contact, is a member the client lists
 * there now. Leaving or deleting the group drops its entries, removing the contact drops theirs.
 * <p>
 * KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): the inviter also keeps, for itself alone, when
 * toxcore took its invitation of a contact to a group. The first why 01 of that contact for that group takes it, and
 * GroupContactExchange may then send the contact's key a silent offer to a contact (63), proven as any other.
 * Leaving or deleting the group, and removing or blocking the contact, drop those records too.
 */
final class GroupInviteMembers
{
    private static final String TAG = "trifa.GroupInviteMembers";

    /** The packet's id, free in every client before it (DESIGN-contact-ids.md, "Why 161"). */
    static final int PKT_INVITE_MEMBER = 162;
    static final byte VERSION = 0x01;
    /** I joined the group by your invitation. */
    static final byte WHY_JOINED = 0x01;
    /** I was already in the group when your invitation came. */
    static final byte WHY_ALREADY_IN = 0x02;
    private static final byte MAGIC_K = 0x4B;
    private static final byte MAGIC_Q = 0x51;
    /** The id, "KQ", the version and why. */
    private static final int HEADER_BYTES = 5;
    private static final int CHAT_ID_BYTES = ToxVars.TOX_GROUP_CHAT_ID_SIZE;
    private static final int KEY_BYTES = GroupContactPackets.PUBLIC_KEY_BYTES;
    /** The whole packet: the header, the group's chat id and the key: 69 bytes. */
    static final int LENGTH = HEADER_BYTES + CHAT_ID_BYTES + KEY_BYTES;
    /** At most one packet to a contact for a group in this long. */
    static final long REPEAT_MS = 60L * 1000L;
    /** A why 02 says the contact is in the group when we invited them there less than this long ago. */
    static final long SAY_WITHIN_MS = 2L * 60L * 1000L;

    /** The row of a group's kept keys, by its chat id in lower case: a JSON object, contact key -> their key there. */
    private static final String ROW = "kq_group_invite_member:";
    /** The chat ids of the groups that have such a row, a JSON array: a contact removed goes from each of them. */
    private static final String GROUPS_ROW = "kq_group_invite_member_groups";
    /**
     * KHANDAQ (GRP-23): our invitations of a group that toxcore took, by its chat id in lower case: a JSON object,
     * contact key -> when, in ms since 1970. Never sent anywhere.
     */
    private static final String INVITED_ROW = "kq_group_invited:";
    /** The chat ids of the groups that have such a row, a JSON array. */
    private static final String INVITED_GROUPS_ROW = "kq_group_invited_groups";

    /** The profile's rows. Not final only so that a unit test, which has no database, can put rows of its own here. */
    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;

    /** What the packet asks toxcore and the app. Not final only so that a unit test can answer instead. */
    static volatile Groups GROUPS = new NativeGroups();

    /** "contact key:chat id" -> when our packet for that group went to that contact (elapsed realtime). */
    private static final Map<String, Long> SENT = new HashMap<>();
    /** "contact key:chat id" -> when toxcore took our invitation of that contact to that group (elapsed realtime). */
    private static final Map<String, Long> INVITED = new HashMap<>();

    private GroupInviteMembers()
    {
    }

    /** What the packet asks toxcore and the app. */
    interface Groups
    {
        /** The group's number, or -1 while we are not in it. */
        long groupNumber(String groupId);

        /** Our own key in the group (tox_group_self_get_public_key), or null. */
        @Nullable
        String ownKey(long groupNum);

        /** The friend's key, or null. */
        @Nullable
        String friendKey(long friendNumber);

        /** A push relay (ToxProxy), ours or a contact's: a friend in toxcore, never a contact. */
        boolean isRelay(String friendKey);

        /** A friend custom lossless packet: true when toxcore took it. */
        boolean send(long friendNumber, byte[] packet);

        /** The invitation of this contact to the group that waits for them to come online is dropped. */
        void dropWaitingInvitation(String contactKey, String groupId);

        /** "«name» is already in the group", with the contact's name as the invite list shows it. */
        void sayAlreadyIn(String contactKey);

        /** An invite list of the group that is open reads who is in the group again. */
        void membersChanged(String groupId);

        /** The keys of the members the client lists in the group now, online or offline, ours left out. */
        Collection<String> listedMembers(String groupId);

        /** The contacts the group exchange links to members of the group: member key -> contact key. */
        Map<String, String> exchangedMembers(String groupId);

        /**
         * KHANDAQ (GRP-23): the contact joined the group by our invitation of invitedMsAgo before, and named memberKey
         * as theirs there: the group exchange may offer itself to that key (docs/DESIGN-group-member-proof.md 13).
         */
        void joinedByInvitation(String groupId, String contactKey, String memberKey, long invitedMsAgo);
    }

    // ---- the packet ----

    /** A packet 162 read: why, the group's chat id (lower case) and the sender's key in that group (upper case). */
    static final class Packet
    {
        final byte why;
        final String groupId;
        final String memberKey;

        private Packet(final byte why, final String groupId, final String memberKey)
        {
            this.why = why;
            this.groupId = groupId;
            this.memberKey = memberKey;
        }
    }

    /** The packet for why 01 or 02, a group's chat id and our key in it (hex); null for anything else. */
    @Nullable
    static byte[] build(final byte why, @Nullable final String groupId, @Nullable final String ownKey)
    {
        final String gid = cleanGroupId(groupId);
        final String key = ContactIds.cleanKey(ownKey);
        if ((why != WHY_JOINED && why != WHY_ALREADY_IN) || gid == null || key == null)
        {
            return null;
        }
        final byte[] packet = new byte[LENGTH];
        packet[0] = (byte) PKT_INVITE_MEMBER;
        packet[1] = MAGIC_K;
        packet[2] = MAGIC_Q;
        packet[3] = VERSION;
        packet[4] = why;
        System.arraycopy(GroupContactPackets.fromHex(gid, CHAT_ID_BYTES), 0, packet, HEADER_BYTES, CHAT_ID_BYTES);
        System.arraycopy(GroupContactPackets.fromHex(key, KEY_BYTES), 0, packet, HEADER_BYTES + CHAT_ID_BYTES,
                         KEY_BYTES);
        return packet;
    }

    /**
     * The first three checks of the contract, in its order, the first that fails drops the packet: the length is 69;
     * "KQ" and version 1 follow the id (a later version comes with rules of its own); why is 01 or 02.
     */
    @Nullable
    static Packet read(@Nullable final byte[] data, final long length)
    {
        if (data == null || length != LENGTH || data.length < LENGTH)
        {
            return null;
        }
        if (data[0] != (byte) PKT_INVITE_MEMBER || data[1] != MAGIC_K || data[2] != MAGIC_Q || data[3] != VERSION)
        {
            return null;
        }
        final byte why = data[4];
        if (why != WHY_JOINED && why != WHY_ALREADY_IN)
        {
            return null;
        }
        return new Packet(why, GroupContactPackets.toHex(data, HEADER_BYTES, CHAT_ID_BYTES).toLowerCase(Locale.ROOT),
                          GroupContactPackets.toHex(data, HEADER_BYTES + CHAT_ID_BYTES, KEY_BYTES));
    }

    /**
     * A packet that passes every check of the contract, in its order: the three of {@link #read}, then the group is
     * one we are in and the key is not our own key in that group. Null for any other.
     */
    @Nullable
    static Packet accepted(final Groups groups, @Nullable final byte[] data, final long length)
    {
        final Packet packet = read(data, length);
        if (packet == null)
        {
            return null;
        }
        final long groupNum = groups.groupNumber(packet.groupId);
        if (groupNum < 0)
        {
            return null;
        }
        final String own = ContactIds.cleanKey(groups.ownKey(groupNum));
        return own != null && !own.equals(packet.memberKey) ? packet : null;
    }

    /** A group's chat id in lower case: 64 hex characters. Null for anything else. */
    @Nullable
    static String cleanGroupId(@Nullable final String groupId)
    {
        if (groupId == null)
        {
            return null;
        }
        final String gid = groupId.trim().toLowerCase(Locale.ROOT);
        return GroupContactPackets.fromHex(gid, CHAT_ID_BYTES) == null ? null : gid;
    }

    // ---- sending: the member ----

    /** tox_group_invite_accept took this friend's invitation: why 01 to them, with our key in the new group. */
    static boolean joined(final long friendNumber, @Nullable final String groupId)
    {
        return send(GROUPS, friendNumber, groupId, WHY_JOINED, SystemClock.elapsedRealtime());
    }

    /** This friend invited us to a group we are in, and the invitation is dropped: why 02 to them, with our key there. */
    static boolean alreadyIn(final long friendNumber, @Nullable final String groupId)
    {
        return send(GROUPS, friendNumber, groupId, WHY_ALREADY_IN, SystemClock.elapsedRealtime());
    }

    /**
     * Our key in the group to the friend whose invitation it answers, once per contact and group in a minute. True when
     * toxcore took it; one it refused is not retried, the next invitation asks again.
     */
    static boolean send(final Groups groups, final long friendNumber, @Nullable final String groupId, final byte why,
                        final long now)
    {
        try
        {
            final String gid = cleanGroupId(groupId);
            final String friend = ContactIds.cleanKey(groups.friendKey(friendNumber));
            if (gid == null || friend == null || groups.isRelay(friend))
            {
                return false;
            }
            final long groupNum = groups.groupNumber(gid);
            final byte[] packet = groupNum < 0 ? null : build(why, gid, groups.ownKey(groupNum));
            if (packet == null)
            {
                return false;
            }
            final String slot = slot(friend, gid);
            synchronized (SENT)
            {
                final Long last = SENT.get(slot);
                if (last != null && now >= last && now - last < REPEAT_MS)
                {
                    return false;
                }
                forgetOlder(SENT, now, REPEAT_MS);
                // Taken before toxcore is asked: two invitations at once send one packet, and toxcore is never asked
                // under this lock, which its callbacks take too (group_invite_cb).
                SENT.put(slot, now);
            }
            if (!groups.send(friendNumber, packet))
            {
                synchronized (SENT)
                {
                    SENT.remove(slot, now);
                }
                Log.i(TAG, "send: toxcore refused it, the next invitation asks again");
                return false;
            }
            Log.i(TAG, "send: why=" + why);
            return true;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "send:EE:" + e.getMessage());
            return false;
        }
    }

    // ---- receiving: the inviter ----

    /**
     * toxcore took our invitation of this contact to the group: a why 02 from them in two minutes is said, and a why 01
     * in thirty days may start the group exchange (GRP-23).
     */
    static void invited(@Nullable final String groupId, @Nullable final String contactKey)
    {
        invited(groupId, contactKey, SystemClock.elapsedRealtime());
        recordInvitation(groupId, contactKey, System.currentTimeMillis());
    }

    static void invited(@Nullable final String groupId, @Nullable final String contactKey, final long now)
    {
        final String gid = cleanGroupId(groupId);
        final String contact = ContactIds.cleanKey(contactKey);
        if (gid == null || contact == null)
        {
            return;
        }
        synchronized (INVITED)
        {
            forgetOlder(INVITED, now, SAY_WITHIN_MS);
            INVITED.put(slot(contact, gid), now);
        }
    }

    /** Whether we invited this contact to the group less than two minutes ago; an invitation is answered once. */
    private static boolean tookInvited(final String contact, final String gid, final long now)
    {
        synchronized (INVITED)
        {
            final Long at = INVITED.remove(slot(contact, gid));
            return at != null && now >= at && now - at < SAY_WITHIN_MS;
        }
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): "X is already in the group", the answer to our invitation, with no
     * tap of the person's: under a lock it waits for the lock to go, at most {@link #SAY_WITHIN_MS} from the answer,
     * the time an invitation is answered in.
     */
    static void sayAlreadyIn(final Context context, final String name)
    {
        HelperGeneric.display_toast_with_context(context, context.getString(R.string.air_invite_already_in_group_format,
                                                                            name), false, 0,
                                                 ToastGate.Keep.untilUnlock(SAY_WITHIN_MS, null));
    }

    /** A packet 162 from a friend: what it says is kept; any other is dropped, silently. */
    static void onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 2): why 03, 04 and 05, of 37 bytes, are the
        // question about a member and its answers.
        if (GroupMemberProof.onPacket(friendNumber, data, length))
        {
            return;
        }
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): why 06, 07 and 08 are the founder's word.
        if (GroupFounderWord.onPacket(friendNumber, data, length))
        {
            return;
        }
        onPacket(GROUPS, friendNumber, data, length, SystemClock.elapsedRealtime());
    }

    /** True when the packet passed every check and what it says was taken. */
    static boolean onPacket(final Groups groups, final long friendNumber, @Nullable final byte[] data,
                            final long length, final long now)
    {
        return onPacket(groups, friendNumber, data, length, now, System.currentTimeMillis());
    }

    /** {@code now} on the steady clock of the toast's two minutes, {@code wallNow} in ms since 1970 for the record. */
    static boolean onPacket(final Groups groups, final long friendNumber, @Nullable final byte[] data,
                            final long length, final long now, final long wallNow)
    {
        try
        {
            final Packet packet = accepted(groups, data, length);
            final String contact = packet == null ? null : ContactIds.cleanKey(groups.friendKey(friendNumber));
            if (contact == null)
            {
                return false;
            }
            keep(packet.groupId, contact, packet.memberKey);
            // They are in: an invitation of ours that waits for them to come online would only ask again.
            groups.dropWaitingInvitation(contact, packet.groupId);
            if (packet.why == WHY_ALREADY_IN && tookInvited(contact, packet.groupId, now))
            {
                groups.sayAlreadyIn(contact);
            }
            // KHANDAQ (GRP-23, docs/DESIGN-group-member-proof.md section 13): the first why 01 takes our record of
            // the invitation, which may start the group exchange with their key; a why 02 leaves it.
            if (packet.why == WHY_JOINED)
            {
                final long invitedMsAgo = takeInvitation(packet.groupId, contact, wallNow);
                if (invitedMsAgo >= 0)
                {
                    groups.joinedByInvitation(packet.groupId, contact, packet.memberKey, invitedMsAgo);
                }
            }
            groups.membersChanged(packet.groupId);
            Log.i(TAG, "onPacket: why=" + packet.why);
            return true;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
            return false;
        }
    }

    // ---- what is kept ----

    /**
     * Keeps the contact's key in the group, in place of an earlier one of that pair; the same key again changes
     * nothing. True when what is kept changed.
     */
    static boolean keep(@Nullable final String groupId, @Nullable final String contactKey,
                        @Nullable final String memberKey)
    {
        final String gid = cleanGroupId(groupId);
        final String contact = ContactIds.cleanKey(contactKey);
        final String member = ContactIds.cleanKey(memberKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || contact == null || member == null || !rows.ready())
        {
            return false;
        }
        synchronized (GroupInviteMembers.class)
        {
            final JsonObject kept = object(rows.get(ROW + gid));
            if (member.equals(text(kept.get(contact))))
            {
                return false;
            }
            kept.addProperty(contact, member);
            rows.put(ROW + gid, kept.toString());
            final List<String> groups = groups(rows, GROUPS_ROW);
            if (!groups.contains(gid))
            {
                groups.add(gid);
                writeGroups(rows, GROUPS_ROW, groups);
            }
        }
        return true;
    }

    /** The key kept for the contact in the group, upper case; null for none. */
    @Nullable
    static String keptKey(@Nullable final String groupId, @Nullable final String contactKey)
    {
        final String contact = ContactIds.cleanKey(contactKey);
        return contact == null ? null : kept(groupId).get(contact);
    }

    /** The keys kept for the group: contact key -> their key in the group, upper case. */
    static Map<String, String> kept(@Nullable final String groupId)
    {
        final Map<String, String> kept = new HashMap<>();
        final String gid = cleanGroupId(groupId);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || !rows.ready())
        {
            return kept;
        }
        final JsonObject row;
        synchronized (GroupInviteMembers.class)
        {
            row = object(rows.get(ROW + gid));
        }
        for (final Map.Entry<String, JsonElement> entry : row.entrySet())
        {
            final String contact = ContactIds.cleanKey(entry.getKey());
            final String member = ContactIds.cleanKey(text(entry.getValue()));
            if (contact != null && member != null)
            {
                kept.put(contact, member);
            }
        }
        return kept;
    }

    /** We left the group, or it was deleted: what was kept for it goes, our records of invitations to it too. */
    static void forgetGroup(@Nullable final String groupId)
    {
        final String gid = cleanGroupId(groupId);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || !rows.ready())
        {
            return;
        }
        synchronized (GroupInviteMembers.class)
        {
            forgetGroupRow(rows, ROW, GROUPS_ROW, gid);
            forgetGroupRow(rows, INVITED_ROW, INVITED_GROUPS_ROW, gid);
        }
    }

    /** The contact was removed or blocked: what was kept for them goes, in every group, our records of them too. */
    static void forgetContact(@Nullable final String contactKey)
    {
        final String contact = ContactIds.cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (contact == null || !rows.ready())
        {
            return;
        }
        synchronized (GroupInviteMembers.class)
        {
            forgetContactRows(rows, ROW, GROUPS_ROW, contact);
            forgetContactRows(rows, INVITED_ROW, INVITED_GROUPS_ROW, contact);
        }
    }

    /** The row of one group goes, and the group leaves the list. The caller holds the class lock. */
    private static void forgetGroupRow(final GroupMessageTombstones.Rows rows, final String row,
                                       final String listRow, final String gid)
    {
        final List<String> groups = groups(rows, listRow);
        if (rows.get(row + gid) != null)
        {
            rows.remove(row + gid);
        }
        if (groups.remove(gid))
        {
            writeGroups(rows, listRow, groups);
        }
    }

    /** The contact's entry goes from the row of every group on the list. The caller holds the class lock. */
    private static void forgetContactRows(final GroupMessageTombstones.Rows rows, final String row,
                                          final String listRow, final String contact)
    {
        final List<String> groups = groups(rows, listRow);
        boolean listChanged = false;
        for (final Iterator<String> it = groups.iterator(); it.hasNext(); )
        {
            final String gid = it.next();
            final JsonObject kept = object(rows.get(row + gid));
            final boolean had = kept.remove(contact) != null;
            if (kept.size() == 0)
            {
                // Their entry was the last one of the group, or the group's row is gone: it leaves the list.
                rows.remove(row + gid);
                it.remove();
                listChanged = true;
            }
            else if (had)
            {
                rows.put(row + gid, kept.toString());
            }
        }
        if (listChanged)
        {
            writeGroups(rows, listRow, groups);
        }
    }

    // ---- our invitations (GRP-23) ----

    /**
     * toxcore took our invitation of the contact to the group at {@code now} (ms since 1970): kept in place of an
     * earlier one of that pair. Records of the group older than thirty days go on the way. True when it was kept.
     */
    static boolean recordInvitation(@Nullable final String groupId, @Nullable final String contactKey,
                                    final long now)
    {
        final String gid = cleanGroupId(groupId);
        final String contact = ContactIds.cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || contact == null || !rows.ready())
        {
            return false;
        }
        synchronized (GroupInviteMembers.class)
        {
            final JsonObject invited = object(rows.get(INVITED_ROW + gid));
            for (final Iterator<Map.Entry<String, JsonElement>> it = invited.entrySet().iterator(); it.hasNext(); )
            {
                final long at = millis(it.next().getValue());
                if (at <= 0 || (now >= at && now - at >= GroupMemberProof.INVITED_KEEP_MS))
                {
                    it.remove();
                }
            }
            invited.addProperty(contact, now);
            rows.put(INVITED_ROW + gid, invited.toString());
            final List<String> groups = groups(rows, INVITED_GROUPS_ROW);
            if (!groups.contains(gid))
            {
                groups.add(gid);
                writeGroups(rows, INVITED_GROUPS_ROW, groups);
            }
        }
        return true;
    }

    /**
     * Takes our record of inviting the contact to the group: how long before {@code now} (ms since 1970) it was made,
     * 0 for a time ahead of now, or -1 for none. It is gone afterwards, whatever its age.
     */
    static long takeInvitation(@Nullable final String groupId, @Nullable final String contactKey, final long now)
    {
        final String gid = cleanGroupId(groupId);
        final String contact = ContactIds.cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || contact == null || !rows.ready())
        {
            return -1;
        }
        synchronized (GroupInviteMembers.class)
        {
            final JsonObject invited = object(rows.get(INVITED_ROW + gid));
            final JsonElement value = invited.remove(contact);
            if (value == null)
            {
                return -1;
            }
            if (invited.size() == 0)
            {
                forgetGroupRow(rows, INVITED_ROW, INVITED_GROUPS_ROW, gid);
            }
            else
            {
                rows.put(INVITED_ROW + gid, invited.toString());
            }
            final long at = millis(value);
            return at <= 0 ? -1 : Math.max(0L, now - at);
        }
    }

    /** When our record of inviting the contact to the group was made, ms since 1970; -1 for none. */
    static long invitedAt(@Nullable final String groupId, @Nullable final String contactKey)
    {
        final String gid = cleanGroupId(groupId);
        final String contact = ContactIds.cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (gid == null || contact == null || !rows.ready())
        {
            return -1;
        }
        final JsonObject invited;
        synchronized (GroupInviteMembers.class)
        {
            invited = object(rows.get(INVITED_ROW + gid));
        }
        final long at = millis(invited.get(contact));
        return at <= 0 ? -1 : at;
    }

    // ---- the invite list ----

    /**
     * The contacts already in a group (DESIGN-group-invite-members.md §3), upper case: the one whose kept key is a
     * member listed there now, and the one the group exchange links to a member listed there now.
     *
     * @param kept      contact key -> their key in the group, kept from packets 162
     * @param listed    the keys of the members the client lists in the group now, online or offline
     * @param exchanged member key -> contact key, from the group exchange
     */
    static Set<String> alreadyIn(@Nullable final Map<String, String> kept, @Nullable final Collection<String> listed,
                                 @Nullable final Map<String, String> exchanged)
    {
        final Set<String> in = new HashSet<>();
        final Set<String> members = new HashSet<>();
        if (listed != null)
        {
            for (final String key : listed)
            {
                final String member = ContactIds.cleanKey(key);
                if (member != null)
                {
                    members.add(member);
                }
            }
        }
        if (members.isEmpty())
        {
            return in;
        }
        if (kept != null)
        {
            for (final Map.Entry<String, String> entry : kept.entrySet())
            {
                final String contact = ContactIds.cleanKey(entry.getKey());
                final String member = ContactIds.cleanKey(entry.getValue());
                if (contact != null && member != null && members.contains(member))
                {
                    in.add(contact);
                }
            }
        }
        if (exchanged != null)
        {
            for (final Map.Entry<String, String> entry : exchanged.entrySet())
            {
                final String member = ContactIds.cleanKey(entry.getKey());
                final String contact = ContactIds.cleanKey(entry.getValue());
                if (contact != null && member != null && members.contains(member))
                {
                    in.add(contact);
                }
            }
        }
        return in;
    }

    /** The contacts already in the group, upper case, for its invite list. Reads toxcore and the database. */
    static Set<String> contactsInGroup(@Nullable final String groupId)
    {
        final String gid = cleanGroupId(groupId);
        if (gid == null)
        {
            return new HashSet<>();
        }
        try
        {
            final Groups groups = GROUPS;
            final Map<String, String> kept = kept(gid);
            final Map<String, String> exchanged = groups.exchangedMembers(gid);
            if (kept.isEmpty() && exchanged.isEmpty())
            {
                // Nobody told us they are in it: the members need not be read.
                return new HashSet<>();
            }
            return alreadyIn(kept, groups.listedMembers(gid), exchanged);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "contactsInGroup:EE:" + e.getMessage());
            return new HashSet<>();
        }
    }

    /** Unit tests only: the packets sent and the invitations made in this run are forgotten. */
    static void resetForTest()
    {
        synchronized (SENT)
        {
            SENT.clear();
        }
        synchronized (INVITED)
        {
            INVITED.clear();
        }
    }

    // ---- helpers ----

    private static String slot(final String contact, final String gid)
    {
        return contact + ":" + gid;
    }

    /** Drops what is older than the window, so that the maps stay small. The caller holds the map's lock. */
    private static void forgetOlder(final Map<String, Long> times, final long now, final long window)
    {
        for (final Iterator<Long> it = times.values().iterator(); it.hasNext(); )
        {
            final long at = it.next();
            if (now < at || now - at >= window)
            {
                it.remove();
            }
        }
    }

    private static JsonObject object(@Nullable final String json)
    {
        if (json != null && !json.isEmpty())
        {
            try
            {
                final JsonElement root = JsonParser.parseString(json);
                if (root.isJsonObject())
                {
                    return root.getAsJsonObject();
                }
            }
            catch (RuntimeException ignored)
            {
            }
        }
        return new JsonObject();
    }

    @Nullable
    private static String text(@Nullable final JsonElement value)
    {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
               ? value.getAsString() : null;
    }

    /** A number of ms since 1970 kept in a row; 0 for anything else. */
    private static long millis(@Nullable final JsonElement value)
    {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsLong()
                                                                                                    : 0L;
    }

    /**
     * The chat ids on a list row: those with a row of kept keys (GROUPS_ROW), or of our invitations
     * (INVITED_GROUPS_ROW). The caller holds the class lock.
     */
    private static List<String> groups(final GroupMessageTombstones.Rows rows, final String listRow)
    {
        final List<String> groups = new ArrayList<>();
        final String json = rows.get(listRow);
        if (json == null || json.isEmpty())
        {
            return groups;
        }
        try
        {
            final JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray())
            {
                for (final JsonElement element : root.getAsJsonArray())
                {
                    final String gid = cleanGroupId(text(element));
                    if (gid != null && !groups.contains(gid))
                    {
                        groups.add(gid);
                    }
                }
            }
        }
        catch (RuntimeException ignored)
        {
        }
        return groups;
    }

    private static void writeGroups(final GroupMessageTombstones.Rows rows, final String listRow,
                                    final List<String> groups)
    {
        if (groups.isEmpty())
        {
            rows.remove(listRow);
            return;
        }
        final JsonArray array = new JsonArray();
        for (final String gid : groups)
        {
            array.add(gid);
        }
        rows.put(listRow, array.toString());
    }

    /** toxcore and the running profile. */
    private static final class NativeGroups implements Groups
    {
        @Override
        public long groupNumber(final String groupId)
        {
            try
            {
                return HelperGroup.tox_group_by_groupid__wrapper(groupId);
            }
            catch (Throwable e)
            {
                return -1;
            }
        }

        @Override
        public String ownKey(final long groupNum)
        {
            try
            {
                return MainActivity.tox_group_self_get_public_key(groupNum);
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public String friendKey(final long friendNumber)
        {
            return HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
        }

        @Override
        public boolean isRelay(final String friendKey)
        {
            try
            {
                return HelperRelay.is_any_relay(friendKey);
            }
            catch (Exception e)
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
        public void dropWaitingInvitation(final String contactKey, final String groupId)
        {
            HelperGroup.forget_manual_group_invite(contactKey, groupId);
        }

        @Override
        public void sayAlreadyIn(final String contactKey)
        {
            final Context context = MainActivity.context_s;
            if (context != null)
            {
                GroupInviteMembers.sayAlreadyIn(context, FriendSelectSingleActivity.contact_name(contactKey));
            }
        }

        @Override
        public void membersChanged(final String groupId)
        {
            FriendSelectSingleActivity.group_members_changed(groupId);
        }

        @Override
        public Collection<String> listedMembers(final String groupId)
        {
            final Set<String> keys = new HashSet<>();
            for (final HelperGroup.GroupMemberDisplay member : HelperGroup.collect_group_members_for_display(groupId))
            {
                final String key = member == null || member.self ? null : ContactIds.cleanKey(member.pubkey);
                if (key != null)
                {
                    keys.add(key);
                }
            }
            return keys;
        }

        @Override
        public Map<String, String> exchangedMembers(final String groupId)
        {
            return GroupContactExchange.contactsOfMembers(groupId);
        }

        @Override
        public void joinedByInvitation(final String groupId, final String contactKey, final String memberKey,
                                       final long invitedMsAgo)
        {
            GroupContactExchange.offerToContactLater(groupId, memberKey, contactKey, invitedMsAgo);
        }
    }
}
