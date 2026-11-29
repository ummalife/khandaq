package com.zoffcc.applications.trifa;

import android.util.Log;

import org.khandaq.messenger.R;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * KHANDAQ (29.11.2026): the whole Tox ID of each contact (DESIGN-contact-ids.md).
 * <p>
 * toxcore keeps only the key of a contact and never tells their antispam, so Copy on a contact gave 64 characters
 * that New contact cannot complete. Each Khandaq client sends its own ID to its contacts in the friend custom
 * lossless packet 161, once per connection and to every contact online after a new antispam:
 * <pre>
 *   A1 | 4B 51 ("KQ") | 01 | the sender's address (38): key 32, antispam 4, check 2      42 bytes
 * </pre>
 * A contact's ID is kept under their key, the one learned last in place of an earlier one: from this packet, from
 * the ID we added them by once toxcore took it, and from the group exchange (GroupContactExchange). It is kept in the
 * profile's g_opts rows, in the encrypted database with the offers and the members behind contacts, and it goes
 * with the contact. It changes only what Copy puts.
 */
final class ContactIds
{
    private static final String TAG = "trifa.ContactIds";

    /** The packet's id, free in every client before it (DESIGN-contact-ids.md, "Why 161"). */
    static final int PKT_CONTACT_ID = 161;
    static final byte VERSION = 0x01;
    private static final byte MAGIC_K = 0x4B;
    private static final byte MAGIC_Q = 0x51;
    private static final int HEADER_BYTES = 4;
    /** The whole packet, the header and the address: 42 bytes. */
    static final int LENGTH = HEADER_BYTES + GroupContactPackets.ADDRESS_BYTES;
    /** An ID in hex: key, antispam and check. */
    static final int ID_LENGTH = GroupContactPackets.ADDRESS_BYTES * 2;
    /** A key in hex. */
    static final int KEY_LENGTH = GroupContactPackets.PUBLIC_KEY_BYTES * 2;

    /** The row of a contact's ID, by their key in upper case; it holds the ID, upper case. */
    private static final String ROW = "kq_contact_id:";

    /** The profile's rows. Not final only so that a unit test, which has no database, can put rows of its own here. */
    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;

    /** What the sends ask toxcore. Not final only so that a unit test, which has no toxcore, can answer instead. */
    static volatile Friends FRIENDS = new NativeFriends();

    /** The sends after a new antispam, off the thread that asked for it, which is the main one. */
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "kq-contact-ids"));

    private ContactIds()
    {
    }

    // ---- the packet ----

    /** The packet of an ID: 76 hex characters whose check holds. Null for anything else. */
    @Nullable
    static byte[] build(@Nullable final String address)
    {
        final String id = cleanId(address);
        if (id == null)
        {
            return null;
        }
        final byte[] packet = new byte[LENGTH];
        packet[0] = (byte) PKT_CONTACT_ID;
        packet[1] = MAGIC_K;
        packet[2] = MAGIC_Q;
        packet[3] = VERSION;
        System.arraycopy(GroupContactPackets.fromHex(id, GroupContactPackets.ADDRESS_BYTES), 0, packet, HEADER_BYTES,
                         GroupContactPackets.ADDRESS_BYTES);
        return packet;
    }

    /**
     * The ID a packet 161 from the contact with {@code senderKey} carries, 76 hex characters upper case, or null.
     * Checked in the contract's order, the first check that fails drops it: the length is 42; "KQ" and version 1
     * follow the id (a later version comes with rules of its own); the check of the address holds; its key is the
     * sender's.
     */
    @Nullable
    static String read(@Nullable final byte[] data, final long length, @Nullable final String senderKey)
    {
        if (data == null || length != LENGTH || data.length < LENGTH)
        {
            return null;
        }
        if (data[0] != (byte) PKT_CONTACT_ID || data[1] != MAGIC_K || data[2] != MAGIC_Q || data[3] != VERSION)
        {
            return null;
        }
        final byte[] address = Arrays.copyOfRange(data, HEADER_BYTES, LENGTH);
        if (!GroupContactPackets.checksumMatches(address))
        {
            return null;
        }
        final String id = GroupContactPackets.toHex(address, 0, GroupContactPackets.ADDRESS_BYTES);
        final String key = cleanKey(senderKey);
        return key != null && id.startsWith(key) ? id : null;
    }

    /** A whole ID in upper case: 76 hex characters whose check holds. Null for anything else. */
    @Nullable
    static String cleanId(@Nullable final String address)
    {
        if (address == null)
        {
            return null;
        }
        final String id = address.trim().toUpperCase(Locale.ROOT);
        return GroupContactPackets.checksumMatches(GroupContactPackets.fromHex(id, GroupContactPackets.ADDRESS_BYTES))
               ? id : null;
    }

    /** A key in upper case: 64 hex characters. Null for anything else. */
    @Nullable
    static String cleanKey(@Nullable final String key)
    {
        if (key == null)
        {
            return null;
        }
        final String upper = key.trim().toUpperCase(Locale.ROOT);
        return GroupContactPackets.fromHex(upper, GroupContactPackets.PUBLIC_KEY_BYTES) == null ? null : upper;
    }

    // ---- what is kept ----

    /**
     * Keeps an ID for the contact whose key starts it, in place of an earlier one; the same ID again changes
     * nothing. True when what is kept changed.
     */
    static boolean learn(@Nullable final String address)
    {
        final String id = cleanId(address);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (id == null || !rows.ready())
        {
            return false;
        }
        final String row = ROW + id.substring(0, KEY_LENGTH);
        synchronized (ContactIds.class)
        {
            if (id.equals(rows.get(row)))
            {
                return false;
            }
            rows.put(row, id);
        }
        Log.i(TAG, "learn: a contact's ID kept");
        return true;
    }

    /** The ID kept for this contact, 76 hex characters upper case; null while only their key is known. */
    @Nullable
    static String addressOf(@Nullable final String contactKey)
    {
        final String key = cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (key == null || !rows.ready())
        {
            return null;
        }
        final String id = cleanId(rows.get(ROW + key));
        return id != null && id.startsWith(key) ? id : null;
    }

    /** The contact was removed: their ID goes with them. */
    static void forget(@Nullable final String contactKey)
    {
        final String key = cleanKey(contactKey);
        final GroupMessageTombstones.Rows rows = ROWS;
        if (key != null && rows.ready())
        {
            rows.remove(ROW + key);
        }
    }

    // ---- what Copy puts ----

    /** What Copy on a contact puts (DESIGN-contact-ids.md §2): their whole ID once it is known, else their key. */
    static final class Copy
    {
        /** The 76 characters of the ID, or the 64 of the key. */
        final String text;
        /** The ID: "Copy ID", then "ID copied". Else "Copy key" with the line beside it, then "Key copied". */
        final boolean wholeId;

        private Copy(final String text, final boolean wholeId)
        {
            this.text = text;
            this.wholeId = wholeId;
        }

        @StringRes
        int label()
        {
            return wholeId ? R.string.air_you_copy : R.string.air_dossier_copy_key;
        }

        @StringRes
        int done()
        {
            return wholeId ? R.string.air_nc_copied : R.string.air_dossier_key_copied;
        }

        /** The name the clip goes by. */
        @StringRes
        int clipName()
        {
            return wholeId ? R.string.air_nc_id_label : R.string.air_dossier_key_title;
        }
    }

    /** What Copy puts for the contact with this key, whose ID is {@code address} or not known (null). */
    static Copy copyFor(@Nullable final String contactKey, @Nullable final String address)
    {
        final String key = cleanKey(contactKey);
        final String id = cleanId(address);
        if (key != null && id != null && id.startsWith(key))
        {
            return new Copy(id, true);
        }
        return new Copy(key == null ? "" : key, false);
    }

    // ---- sending ----

    /** What the sends ask toxcore. */
    interface Friends
    {
        /** Our own address now (tox_self_get_address), or null while Tox is not up. */
        @Nullable
        String ownAddress();

        /** The friend numbers toxcore has, or null. */
        @Nullable
        long[] friends();

        /** The friend's connection now (TOX_CONNECTION). */
        int connection(long friendNumber);

        /** The friend's key, or null. */
        @Nullable
        String keyOf(long friendNumber);

        /** A push relay (ToxProxy), ours or a contact's: a friend in toxcore, never a contact. */
        boolean isRelay(String friendKey);

        /** A friend custom lossless packet: true when toxcore took it. */
        boolean send(long friendNumber, byte[] packet);
    }

    /**
     * The friend connection callback, with the friend's connection before the change and now: our ID goes once per
     * connection, from none to TCP or UDP; a change between TCP and UDP is the same connection. True when toxcore
     * took it; one it refused goes at the next connection.
     */
    static boolean onConnectionChanged(final long friendNumber, @Nullable final String friendKey,
                                       final int connectionBefore, final int connectionNow)
    {
        if (!FileResume.friendCameBack(connectionBefore, connectionNow))
        {
            return false;
        }
        try
        {
            return sendTo(FRIENDS, friendNumber, friendKey, null);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onConnectionChanged:EE:" + e.getMessage());
            return false;
        }
    }

    /** Our antispam changed: our new ID goes to every contact online now, off the caller's thread. */
    static void antispamChanged()
    {
        try
        {
            WORK.execute(ContactIds::sendToOnline);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "antispamChanged:EE:" + e.getMessage());
        }
    }

    /** Our ID to every contact online now: the number of packets toxcore took. */
    static int sendToOnline()
    {
        int sent = 0;
        try
        {
            final Friends friends = FRIENDS;
            final byte[] packet = build(friends.ownAddress());
            final long[] numbers = packet == null ? null : friends.friends();
            if (numbers == null)
            {
                return 0;
            }
            for (final long friendNumber : numbers)
            {
                if (friends.connection(friendNumber) != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value
                    && sendTo(friends, friendNumber, friends.keyOf(friendNumber), packet))
                {
                    sent++;
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "sendToOnline:EE:" + e.getMessage());
        }
        Log.i(TAG, "sendToOnline: sent=" + sent);
        return sent;
    }

    private static boolean sendTo(final Friends friends, final long friendNumber, @Nullable final String friendKey,
                                  @Nullable final byte[] built)
    {
        final String key = cleanKey(friendKey);
        if (key == null || friends.isRelay(key))
        {
            return false;
        }
        final byte[] packet = built != null ? built : build(friends.ownAddress());
        if (packet == null)
        {
            return false;
        }
        final boolean sent = friends.send(friendNumber, packet);
        if (!sent)
        {
            Log.i(TAG, "send: toxcore refused it, it goes at the next connection");
        }
        return sent;
    }

    // ---- receiving ----

    /** A packet 161 from a friend: the ID in it is kept for them; any other is dropped, silently. */
    static void onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        try
        {
            final String id = read(data, length, FRIENDS.keyOf(friendNumber));
            if (id != null && learn(id))
            {
                // An open conversation's dossier says "Copy ID" now.
                AirRepository.requestRefresh();
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /** toxcore and the database of the running profile. */
    private static final class NativeFriends implements Friends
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
        public long[] friends()
        {
            return MainActivity.tox_self_get_friend_list();
        }

        @Override
        public int connection(final long friendNumber)
        {
            return MainActivity.tox_friend_get_connection_status(friendNumber);
        }

        @Override
        public String keyOf(final long friendNumber)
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
    }
}
