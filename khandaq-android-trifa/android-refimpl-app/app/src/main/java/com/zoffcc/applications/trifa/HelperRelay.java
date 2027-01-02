/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2020 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.ConferenceDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.RelayListDB;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static com.zoffcc.applications.trifa.HelperFiletransfer.check_auto_accept_incoming_filetransfer;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online_real;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;
import static com.zoffcc.applications.trifa.HelperGroup.is_group_we_left;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_invite;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_send_lossless_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_invite_friend;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONTROL_PROXY_MESSAGE_TYPE.CONTROL_PROXY_MESSAGE_TYPE_FRIEND_PUBKEY_FOR_PROXY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONTROL_PROXY_MESSAGE_TYPE.CONTROL_PROXY_MESSAGE_TYPE_GROUP_ID_FOR_PROXY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONTROL_PROXY_MESSAGE_TYPE.CONTROL_PROXY_MESSAGE_TYPE_NOTIFICATION_TOKEN;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONTROL_PROXY_MESSAGE_TYPE.CONTROL_PROXY_MESSAGE_TYPE_PROXY_PUBKEY_FOR_FRIEND;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MAX_PUSH_URL_LENGTH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_FCM_PUSH_URL_PREFIX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_FCM_PUSH_URL_PREFIX_OLD;

import org.khandaq.messenger.KhandaqPush;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_NTFY_PUSH_URL_PREFIX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_SUNUP_PUSH_URL_PREFIX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY_NEED_ACK;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_UP_PUSH_URL_PREFIX;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_CHAT_ID_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class HelperRelay
{
    private static final String TAG = "trifa.Hlp.Relay";

    static void add_or_update_friend_relay(String relay_public_key_string, String friend_pubkey)
    {
        if (relay_public_key_string == null)
        {
            // Log.d(TAG, "add_or_update_friend_relay:ret01");
            return;
        }

        if (friend_pubkey == null)
        {
            // Log.d(TAG, "add_or_update_friend_relay:ret02");
            return;
        }

        try
        {
            if (!is_any_relay(friend_pubkey))
            {
                String friend_old_relay_pubkey = get_relay_for_friend(friend_pubkey);

                if (friend_old_relay_pubkey != null)
                {
                    // delete old relay
                    delete_friend_current_relay(friend_pubkey);
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            if (!is_any_relay(friend_pubkey))
            {
                FriendList fl = HelperFriend.main_get_friend(tox_friend_by_public_key__wrapper(friend_pubkey));

                if (fl != null)
                {
                    // add relay to DB table
                    RelayListDB new_relay = new RelayListDB();
                    new_relay.own_relay = false;
                    new_relay.TOX_CONNECTION = fl.TOX_CONNECTION;
                    new_relay.TOX_CONNECTION_on_off = fl.TOX_CONNECTION_on_off;
                    new_relay.last_online_timestamp = fl.last_online_timestamp;
                    new_relay.tox_public_key_string = relay_public_key_string.toUpperCase();
                    new_relay.tox_public_key_string_of_owner = friend_pubkey;

                    //
                    try
                    {
                        orma.insertIntoRelayListDB(new_relay);
                        // Log.i(TAG, "add_or_update_friend_relay:+ADD friend relay+ owner pubkey=" + friend_pubkey);
                    }
                    catch (Exception e2)
                    {
                        e2.printStackTrace();
                    }

                    // friend exists -> update
                    try
                    {
                        orma.updateFriendList().tox_public_key_stringEq(relay_public_key_string).is_relay(
                                true).execute();
                    }
                    catch (Exception e2)
                    {
                        e2.printStackTrace();
                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void delete_friend_current_relay(String friend_pubkey)
    {
        try
        {
            String friend_current_relay_pubkey = get_relay_for_friend(friend_pubkey);

            if (friend_current_relay_pubkey != null)
            {
                try
                {
                    orma.updateFriendList().tox_public_key_stringEq(friend_current_relay_pubkey).is_relay(
                            false).execute();
                }
                catch (Exception e1)
                {
                    e1.printStackTrace();
                }

                try
                {
                    orma.deleteFromRelayListDB().tox_public_key_string_of_ownerEq(friend_pubkey).execute();
                }
                catch (Exception e1)
                {
                    e1.printStackTrace();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void send_relay_pubkey_to_all_friends(String relay_public_key_string)
    {
        List<com.zoffcc.applications.sorm.FriendList> fl = orma.selectFromFriendList().is_relayNotEq(true).toList();

        if (fl != null)
        {
            if (fl.size() > 0)
            {
                long friend_num = -1;
                int i = 0;

                for (i = 0; i < fl.size(); i++)
                {
                    FriendList n = (FriendList) fl.get(i);
                    friend_num = tox_friend_by_public_key__wrapper(n.tox_public_key_string);
                    byte[] data = HelperGeneric.hex_to_bytes("FF" + relay_public_key_string);
                    data[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_PROXY_PUBKEY_FOR_FRIEND.value;
                    tox_friend_send_lossless_packet(friend_num, data, TOX_PUBLIC_KEY_SIZE + 1);
                }
            }
        }
    }

    static void send_all_friend_pubkeys_to_relay(String relay_public_key_string)
    {
        List<com.zoffcc.applications.sorm.FriendList> fl = orma.selectFromFriendList().is_relayNotEq(true).toList();

        if (fl != null)
        {
            if (fl.size() > 0)
            {
                int i = 0;
                long friend_num = tox_friend_by_public_key__wrapper(relay_public_key_string);

                for (i = 0; i < fl.size(); i++)
                {
                    FriendList n = (FriendList) fl.get(i);
                    byte[] data = HelperGeneric.hex_to_bytes("FF" + n.tox_public_key_string);
                    data[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_FRIEND_PUBKEY_FOR_PROXY.value;
                    tox_friend_send_lossless_packet(friend_num, data, TOX_PUBLIC_KEY_SIZE + 1);
                }
            }
        }
    }

    static void invite_to_all_conferences_own_relay(String relay_public_key_string)
    {
        try
        {
            List<com.zoffcc.applications.sorm.ConferenceDB> c = orma.selectFromConferenceDB().conference_activeEq(
                    true).tox_conference_numberNotEq(-1).toList();

            if (c != null)
            {
                if (c.size() > 0)
                {
                    for (int i = 0; i < c.size(); i++)
                    {
                        ConferenceDB conf = (ConferenceDB) c.get(i);
                        int res = tox_conference_invite(tox_friend_by_public_key__wrapper(relay_public_key_string),
                                                        conf.tox_conference_number);

                        // Log.i(TAG,
                        //       "invite_to_all_conferences_own_relay:confnum=" + conf.tox_conference_number + " res=" +
                        //       res);

                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static int invite_to_conference_own_relay(long conference_num)
    {
        return tox_conference_invite(tox_friend_by_public_key__wrapper(HelperRelay.get_own_relay_pubkey()),
                                     conference_num);
    }

    static void invite_to_all_groups_own_relay(String relay_public_key_string)
    {
        try
        {
            List<com.zoffcc.applications.sorm.GroupDB> c = orma.selectFromGroupDB().toList();

            if (c != null)
            {
                if (c.size() > 0)
                {
                    for (int i = 0; i < c.size(); i++)
                    {
                        GroupDB conf = (GroupDB) c.get(i);
                        if (!is_group_we_left(conf.group_identifier))
                        {
                            // only send group to relay, if we have NOT left it
                            final long group_num = tox_group_by_groupid__wrapper(conf.group_identifier);
                            int res = tox_group_invite_friend(group_num,
                                                              tox_friend_by_public_key__wrapper(relay_public_key_string));
                            HelperGeneric.update_savedata_file_wrapper_async();

                            byte[] data = HelperGeneric.hex_to_bytes("FF" + conf.group_identifier);
                            data[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_GROUP_ID_FOR_PROXY.value;
                            tox_friend_send_lossless_packet(tox_friend_by_public_key__wrapper(relay_public_key_string),
                                                            data, TOX_GROUP_CHAT_ID_SIZE + 1);
                        }
                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static int invite_to_group_own_relay(long group_num)
    {
        int res = tox_group_invite_friend(group_num,
                                       tox_friend_by_public_key__wrapper(HelperRelay.get_own_relay_pubkey()));
        HelperGeneric.update_savedata_file_wrapper_async();
        return res;
    }

    static boolean is_any_relay(String friend_pubkey)
    {
        boolean ret = false;
        int num = orma.selectFromFriendList().tox_public_key_stringEq(friend_pubkey).is_relayEq(true).count();

        if (num > 0)
        {
            ret = true;
        }

        return ret;
    }

    static void send_friend_pubkey_to_relay(String relay_public_key_string, String friend_pubkey)
    {
        int i = 0;
        long friend_num = tox_friend_by_public_key__wrapper(relay_public_key_string);
        byte[] data = HelperGeneric.hex_to_bytes("FF" + friend_pubkey);
        data[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_FRIEND_PUBKEY_FOR_PROXY.value;
        // Log.d(TAG, "send_friend_pubkey_to_relay:data=" + data);
        int result = tox_friend_send_lossless_packet(friend_num, data, TOX_PUBLIC_KEY_SIZE + 1);
        // Log.d(TAG, "send_friend_pubkey_to_relay:res=" + result);
    }

    static void send_relay_pubkey_to_friend(String relay_public_key_string, String friend_pubkey)
    {
        int i = 0;
        long friend_num = tox_friend_by_public_key__wrapper(friend_pubkey);
        byte[] data = HelperGeneric.hex_to_bytes("FF" + relay_public_key_string);
        data[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_PROXY_PUBKEY_FOR_FRIEND.value;
        // Log.d(TAG, "send_relay_pubkey_to_friend:data=" + data);
        int result = tox_friend_send_lossless_packet(friend_num, data, TOX_PUBLIC_KEY_SIZE + 1);
        // Log.d(TAG, "send_relay_pubkey_to_friend:res=" + result);
    }

    static boolean have_own_relay()
    {
        // DB init runs on a background thread; right after a profile-import
        // restart the profile UI can bind before "orma" exists.
        if (orma == null)
        {
            return false;
        }

        try
        {
            return (orma.selectFromRelayListDB().own_relayEq(true).count() == 1);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /*
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): on an emulator a step back to the chat list
     * while one write held the database's one connection was an ANR, the main thread standing in
     * MainActivity.onResume on get_g_opts of the push token. With no token stored (a phone without FCM) every
     * resume read it again, twice; FCM hands its token over on the main thread at each start, and that read it,
     * and wrote, there too. The stored token of a profile is kept here now, read once off the main thread; a token
     * is applied, and the legacy one that waits for its ack read, on the token's own thread.
     */
    private static final Object TOKEN_LOCK = new Object();
    /** The database whose stored token is known (guarded by TOKEN_LOCK); another profile's is read again. */
    private static Object token_source = null;
    /** That database's stored token, null: none (guarded by TOKEN_LOCK). */
    private static String token_stored = null;
    private static final AtomicBoolean token_read_asked = new AtomicBoolean(false);
    /** The token's own thread: reads and writes of the token, in the order they were asked for. */
    static final Executor TOKEN_THREAD = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-push-token");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * KHANDAQ (SEC-05, R2 A6; docs/WAKE.md 2.1 P6, docs/DESIGN-spaces.md 10): the device's token while the second space
     * runs and registers push. The second space uses it for its route id and its contacts' capabilities only: it gives
     * no address but its route address (P4), keeps no token in its database and sends none to a relay of its own.
     */
    private static volatile String second_space_token = null;

    /**
     * The token the open space registers push with: the main space's own (own_push_token_load), the second space's
     * while it registers push (PushRoutes.secondRegisters); null otherwise.
     */
    static String route_space_token()
    {
        if (Spaces.secondLive())
        {
            return PushRoutes.secondRegisters() ? second_space_token : null;
        }
        own_push_token_load();
        return TRIFAGlobals.global_notification_token;
    }

    static void own_push_token_load()
    {
        if (Spaces.secondLive() || PushOff.off)
        {
            // KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 10): the second space gives no token address, wakes no relay
            // of its own and keeps no token (from R2 it registers push by route ids, route_space_token); with it closed
            // it gets nothing. KHANDAQ (SEC-05): nor the main space at Off (PushOff).
            TRIFAGlobals.global_notification_token = null;
            return;
        }
        if (PushOff.deleteFirst)
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): nor while the token of a profile deleted or erased is still to go,
            // which a profile set aside and opened again may have stored (PushOff).
            TRIFAGlobals.global_notification_token = null;
            return;
        }
        if (TRIFAGlobals.global_notification_token == null)
        {
            final String stored = own_push_token_stored();
            if (stored != null)
            {
                TRIFAGlobals.global_notification_token = stored;
            }
        }
    }

    /**
     * The token stored in this profile's database, read once per profile and then kept; null: none. On the main
     * thread one not read yet is read on the token's thread, and is null until it has been.
     */
    @Nullable
    static String own_push_token_stored()
    {
        final OrmaDatabase db = orma;
        if (db == null)
        {
            return null;
        }
        synchronized (TOKEN_LOCK)
        {
            if (token_source == db)
            {
                return token_stored;
            }
        }
        if (SavedMessagesCopy.onMainThread())
        {
            read_own_push_token_later();
            return null;
        }
        final String stored = get_g_opts(NOTIFICATION_TOKEN_DB_KEY);
        synchronized (TOKEN_LOCK)
        {
            if (token_source == db)
            {
                // A token written while this read ran is the one kept.
                return token_stored;
            }
            if (orma == db)
            {
                token_source = db;
                token_stored = stored;
            }
            return stored;
        }
    }

    /** At the profile's start, off the main thread: its stored token, so that no screen has to read it. */
    static void read_own_push_token()
    {
        own_push_token_stored();
        own_push_token_load();
    }

    private static void read_own_push_token_later()
    {
        if (token_read_asked.compareAndSet(false, true))
        {
            TOKEN_THREAD.execute(() -> {
                token_read_asked.set(false);
                read_own_push_token();
            });
        }
    }

    /** What {@code db} has stored now, written there by this class. */
    private static void keep_own_push_token(final Object db, @Nullable final String stored)
    {
        synchronized (TOKEN_LOCK)
        {
            token_source = db;
            token_stored = stored;
        }
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): at each resume of the main screen, on the token's thread and not there: the token
     * that came before the database was open and the legacy one that waits for its ack.
     */
    static void apply_pending_tokens_later()
    {
        TOKEN_THREAD.execute(() -> {
            try
            {
                // KHANDAQ (0.2.56): and one that came before the database was open (kept again while it is not).
                apply_notification_token_waiting_for_db();
                final String waiting_for_ack = get_g_opts(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK);
                if (waiting_for_ack != null)
                {
                    apply_notification_token_auto(waiting_for_ack);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "NOTIFICATION_TOKEN_DB_KEY_NEED_ACK:EE03:" + e.getMessage());
            }
        });
    }

    /**
     * KHANDAQ (0.2.56): a token that came before the database was open. FCM hands the token over from
     * MainApplication.onCreate, while MainActivity is still opening the database on its own thread (or waits on
     * the sign-in page), and a token dropped there was not asked for again: such an install never stored it and
     * never published its push address to anyone.
     */
    private static final AtomicReference<String> token_waiting_for_db = new AtomicReference<>();

    /** Apply FCM/push token silently — no user dialog (Khandaq 0.2 embedded FCM). */
    public static void apply_notification_token_auto(final String token)
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (SEC-05, R2 A6): the second space registers push with the device's token while neither space is
            // at Off, in memory only; a new one asks for a new route id (PushRoutes).
            final String normalized = PushUrlValidator.normalizeOwnToken(token);
            if ((normalized != null) && PushRoutes.secondRegisters() && !normalized.equals(second_space_token))
            {
                second_space_token = normalized;
                PushRoutes.tokenChanged();
            }
            return;
        }
        if (PushOff.off)
        {
            // KHANDAQ (task 18, A10): the device's token is the main space's; the second space keeps none (10).
            // KHANDAQ (SEC-05): at Off none is kept or given out; leaving Off gives the next (PushOff).
            return;
        }
        if (PushOff.deleteFirst)
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the token of a profile deleted or erased is still to go: none is
            // kept or given out until it went, and then the next comes (PushOff).
            return;
        }
        final String normalized = PushUrlValidator.normalizeOwnToken(token);
        if (normalized == null)
        {
            Log.w(TAG, "notification token rejected by whitelist");
            return;
        }
        final OrmaDatabase db = orma;
        if (db == null)
        {
            token_waiting_for_db.set(normalized);
            return;
        }
        if (SavedMessagesCopy.onMainThread())
        {
            // KHANDAQ (ANR, 16.12.2026): FCM hands its token over on the main thread at each start.
            TOKEN_THREAD.execute(() -> apply_notification_token_auto(normalized));
            return;
        }

        own_push_token_load();
        final String current = get_g_opts(NOTIFICATION_TOKEN_DB_KEY);
        if (normalized.equals(current))
        {
            del_g_opts(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK);
            return;
        }

        try
        {
            set_g_opts(NOTIFICATION_TOKEN_DB_KEY, normalized);
            keep_own_push_token(db, normalized);
            del_g_opts(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK);
            TRIFAGlobals.global_notification_token = normalized;
            // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P5, P6): the route id held named the old token; every friend
            // online gets what P4 gives now (with push on, PushRoutes.sink), and a new route id is asked for.
            PushRoutes.tokenChanged();
            send_pushtoken_to_relay();
            Log.i(TAG, "notification token auto-applied");
        }
        catch (Exception e)
        {
            Log.w(TAG, "apply_notification_token_auto: " + e.getMessage());
        }
    }

    /** KHANDAQ (0.2.56): applies the token that came before the database was open, once it is open. */
    static void apply_notification_token_waiting_for_db()
    {
        final String waiting = token_waiting_for_db.getAndSet(null);
        if (waiting != null)
        {
            // Kept again by apply_notification_token_auto while the database is still not open.
            apply_notification_token_auto(waiting);
        }
    }

    /** The token kept until the database is open, or null (for tests). */
    static String notification_token_waiting_for_db()
    {
        return token_waiting_for_db.get();
    }

    static String push_token_to_push_url(final String push_token)
    {
        return PushUrlValidator.toPushUrl(push_token);
    }

    static boolean have_own_pushurl()
    {
        if (PushOff.off || PushOff.deleteFirst)
        {
            // KHANDAQ (SEC-05): at Off this phone has no address to show; one kept from before is never given.
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): nor while the token of a profile deleted or erased is still to go.
            return false;
        }
        try
        {
            // KHANDAQ (ANR, 16.12.2026): the kept token, not a read on the profile screen's main thread.
            final String tmp = own_push_token_stored();
            if ((tmp != null) && (tmp.length() > 5))
            {
                return true;
            }
        }
        catch (Exception ignored)
        {
        }

        return false;
    }

    static FriendList get_friend_for_relay(String relay_pubkey)
    {
        FriendList ret = null;

        try
        {
            String f_pubkey = orma.selectFromRelayListDB().own_relayEq(false).tox_public_key_stringEq(relay_pubkey).get(
                    0).tox_public_key_string_of_owner;
            ret = (FriendList) orma.selectFromFriendList().tox_public_key_stringEq(f_pubkey).get(0);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        return ret;
    }

    static boolean is_own_relay(String friend_pubkey)
    {
        boolean ret = false;

        try
        {
            String own_relay_pubkey = get_own_relay_pubkey();

            if (own_relay_pubkey != null)
            {
                if (friend_pubkey.equals(own_relay_pubkey) == true)
                {
                    ret = true;
                }
            }
        }
        catch (Exception e)
        {
        }

        return ret;
    }

    static String get_own_relay_pubkey()
    {
        String ret = null;

        try
        {
            ret = orma.selectFromRelayListDB().own_relayEq(true).get(0).tox_public_key_string;
        }
        catch (Exception e)
        {
        }

        return ret;
    }

    static int get_own_relay_connection_status_real()
    {
        int ret = 0;

        try
        {
            return is_friend_online_real(tox_friend_by_public_key__wrapper(get_own_relay_pubkey()));
        }
        catch (Exception e)
        {
        }

        return ret;
    }

    static String get_relay_for_friend(String friend_pubkey)
    {
        String ret = null;

        try
        {
            ret = orma.selectFromRelayListDB().own_relayEq(false).tox_public_key_string_of_ownerEq(friend_pubkey).get(
                    0).tox_public_key_string;
        }
        catch (Exception e)
        {
        }

        return ret;
    }

    static String get_pushurl_for_friend(String friend_pubkey)
    {
        String ret = null;

        try
        {
            ret = orma.selectFromFriendList().tox_public_key_stringEq(friend_pubkey).get(0).push_url;
        }
        catch (Exception e)
        {
        }

        return ret;
    }

    static boolean is_valid_pushurl_for_friend_with_whitelist(String push_url)
    {
        return PushUrlValidator.isAllowedPushUrl(push_url);
    }

    static boolean set_friend_as_own_relay_in_db(String friend_public_key)
    {
        boolean ret = false;

        try
        {
            final List<com.zoffcc.applications.sorm.FriendList> fl = orma.selectFromFriendList().tox_public_key_stringEq(friend_public_key).toList();

            if (fl.size() == 1)
            {
                // add relay to DB table
                RelayListDB new_relay = new RelayListDB();
                new_relay.own_relay = true;
                new_relay.TOX_CONNECTION = fl.get(0).TOX_CONNECTION;
                new_relay.TOX_CONNECTION_on_off = fl.get(0).TOX_CONNECTION_on_off;
                new_relay.last_online_timestamp = fl.get(0).last_online_timestamp;
                new_relay.tox_public_key_string = friend_public_key;
                new_relay.tox_public_key_string_of_owner = "-- OWN RELAY --";
                //
                orma.insertIntoRelayListDB(new_relay);
                // Log.i(TAG, "friend_as_relay_own_in_db:+ADD own relay+");
                // friend exists -> update
                orma.updateFriendList().tox_public_key_stringEq(friend_public_key).is_relay(true).execute();
                // Log.i(TAG, "friend_as_relay_own_in_db:+UPDATE friend+");
                ret = true;
            }
        }
        catch (Exception e1)
        {
            Log.i(TAG, "friend_as_relay_own_in_db:EE3:" + e1.getMessage());
        }

        return ret;
    }

    static boolean remove_friend_relay_in_db(String friend_pubkey)
    {
        boolean ret = false;

        try
        {
            String friend_relay_pubkey = get_relay_for_friend(friend_pubkey);

            if (friend_relay_pubkey != null)
            {
                try
                {
                    orma.updateFriendList().tox_public_key_stringEq(friend_relay_pubkey).is_relay(false).execute();
                }
                catch (Exception e3)
                {
                    e3.printStackTrace();
                }

                try
                {
                    orma.deleteFromRelayListDB().tox_public_key_string_of_ownerEq(friend_pubkey).execute();
                }
                catch (Exception e3)
                {
                    e3.printStackTrace();
                }
            }
        }
        catch (Exception e1)
        {
            Log.i(TAG, "remove_friend_relay_in_db:EE3:" + e1.getMessage());
        }

        return ret;
    }

    static void remove_friend_pushurl_in_db(String friend_pubkey)
    {
        try
        {
            orma.updateFriendList().tox_public_key_stringEq(friend_pubkey).push_url(null).execute();
        }
        catch (Exception e1)
        {
            Log.i(TAG, "remove_friend_pushurl_in_db:EE3:" + e1.getMessage());
        }
    }

    static boolean remove_own_relay_in_db()
    {
        boolean ret = false;

        try
        {
            final List<com.zoffcc.applications.sorm.RelayListDB> rl = orma.selectFromRelayListDB().own_relayEq(true).toList();

            if (rl.size() == 1)
            {
                orma.deleteFromRelayListDB().tox_public_key_stringEq(rl.get(0).tox_public_key_string).execute();
                // friend exists -> update
                orma.updateFriendList().tox_public_key_stringEq(rl.get(0).tox_public_key_string).is_relay(
                        false).execute();
                // Log.i(TAG, "remove_own_relay_in_db:+UPDATE friend+");
                ret = true;
            }
        }
        catch (Exception e1)
        {
            Log.i(TAG, "remove_own_relay_in_db:EE3:" + e1.getMessage());
        }

        return ret;
    }

    static void remove_own_pushurl_in_db()
    {
        // KHANDAQ (ANR, 16.12.2026): a tap on the profile screen; the row goes on the token's thread.
        final OrmaDatabase db = orma;
        if (db == null)
        {
            return;
        }
        keep_own_push_token(db, null);
        TOKEN_THREAD.execute(() -> {
            if (orma == db)
            {
                del_g_opts(NOTIFICATION_TOKEN_DB_KEY);
            }
        });
    }

    static void send_pushtoken_to_relay()
    {
        own_push_token_load();

        if (TRIFAGlobals.global_notification_token != null)
        {
            if ((TRIFAGlobals.global_notification_token.length() > 10) &&
                (TRIFAGlobals.global_notification_token.length() < 300))
            {
                final String notification_push_url = push_token_to_push_url(TRIFAGlobals.global_notification_token);

                // send my relay the current notification token
                String temp_string =
                        "A" + notification_push_url; //  "A" is a placeholder to put the pkgID later
                byte[] data_bin = temp_string.getBytes(); // TODO: use specific characterset
                int data_bin_len = data_bin.length;
                data_bin[0] = (byte) CONTROL_PROXY_MESSAGE_TYPE_NOTIFICATION_TOKEN.value; // replace "A" with pkgID
                int res = tox_friend_send_lossless_packet(tox_friend_by_public_key__wrapper(get_own_relay_pubkey()),
                                                          data_bin, data_bin_len);

                // Log.i(TAG, "send_pushtoken_to_relay:" + res + " token=" + temp_string);
                // HINT: we see the relay online, but the relay itself may not yet be receiving our packets.
                //       so we defer sending 20 seconds
                if (res != 0)
                {
                    final Thread t = new Thread()
                    {
                        @Override
                        public void run()
                        {
                            try
                            {
                                sleep(20 * 1000);
                            }
                            catch (Exception e2)
                            {
                            }
                            try
                            {
                                int res = tox_friend_send_lossless_packet(tox_friend_by_public_key__wrapper(get_own_relay_pubkey()), data_bin,
                                                                          data_bin_len);
                                // Log.i(TAG, "send_pushtoken_to_relay:defered:" + res + " token=" + temp_string);
                            }
                            catch(Exception e)
                            {
                            }
                        }
                    };
                    t.start();
                }
            }
        }
    }
}
