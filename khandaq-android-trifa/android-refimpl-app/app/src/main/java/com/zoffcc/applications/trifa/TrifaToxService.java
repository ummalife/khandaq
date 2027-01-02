/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 - 2019 Zoff <zoff@zoff.cc>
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

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;


import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.widget.Toast;

import com.zoffcc.applications.nativeaudio.NativeAudio;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import androidx.core.app.ServiceCompat;
import info.guardianproject.iocipher.VirtualFileSystem;

import static com.zoffcc.applications.nativeaudio.NativeAudio.set_aec_active;
import static com.zoffcc.applications.trifa.CombinedFriendsAndConferences.COMBINED_IS_FRIEND;
import static com.zoffcc.applications.trifa.HelperConference.new_or_updated_conference;
import static com.zoffcc.applications.trifa.HelperConference.set_all_conferences_inactive;
import static com.zoffcc.applications.trifa.HelperFiletransfer.set_all_filetransfers_inactive;
import static com.zoffcc.applications.trifa.HelperFiletransfer.start_outgoing_ft;
import static com.zoffcc.applications.trifa.HelperFriend.add_friend_real_norequest;
import static com.zoffcc.applications.trifa.HelperFriend.remove_legacy_echobot_contact_if_present;
import static com.zoffcc.applications.trifa.HelperFriend.get_friend_msgv3_capability;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online_real;
import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperFriend.set_all_friends_offline;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_get_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperFriend.update_friend_in_db_connection_status;
import static com.zoffcc.applications.trifa.HelperGeneric.append_logger_msg;
import static com.zoffcc.applications.trifa.HelperGeneric.battery_saving_can_sleep;
import static com.zoffcc.applications.trifa.HelperGeneric.bootstrap_single_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.bytebuffer_to_hexstring;
import static com.zoffcc.applications.trifa.HelperGeneric.bytes_to_hex;
import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_combined_connection_status;
import static com.zoffcc.applications.trifa.HelperGeneric.get_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_toxconnection_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.hex_to_bytes;
import static com.zoffcc.applications.trifa.HelperGeneric.long_date_time_format;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.tox_friend_resend_msgv3_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.tox_friend_send_message_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.trigger_proper_wakeup_from_tox_service_thread;
import static com.zoffcc.applications.trifa.HelperGeneric.trigger_proper_wakeup_outside_tox_service_thread;
import static com.zoffcc.applications.trifa.HelperGeneric.vfs__unmount;
import static com.zoffcc.applications.trifa.HelperGroup.is_valid_group_title_string;
import static com.zoffcc.applications.trifa.HelperGroup.prune_stale_tox_groups;
import static com.zoffcc.applications.trifa.HelperGroup.remove_legacy_public_community_group;
import static com.zoffcc.applications.trifa.HelperGroup.new_or_updated_group;
import static com.zoffcc.applications.trifa.HelperGroup.update_group_in_db_name;
import static com.zoffcc.applications.trifa.HelperGroup.update_group_in_db_privacy_state;
import static com.zoffcc.applications.trifa.HelperGroup.update_group_in_db_topic;
import static com.zoffcc.applications.trifa.HelperMessage.set_message_queueing_from_id;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_messageid;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_msg_idv3_hash;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_no_read_recvedts;
import static com.zoffcc.applications.trifa.HelperMessage.update_message_in_db_resend_count;
import static com.zoffcc.applications.trifa.HelperRelay.get_relay_for_friend;
import static com.zoffcc.applications.trifa.HelperRelay.is_any_relay;
import static com.zoffcc.applications.trifa.HelperToxNotification.tox_notification_cancel;
import static com.zoffcc.applications.trifa.HelperToxNotification.tox_notification_change;
import static com.zoffcc.applications.trifa.HelperToxNotification.tox_notification_change_wrapper;
import static com.zoffcc.applications.trifa.HelperToxNotification.tox_notification_setup;
import static com.zoffcc.applications.trifa.MainActivity.DEBUG_BATTERY_OPTIMIZATION_LOGGING;
import static com.zoffcc.applications.trifa.MainActivity.DEBUG_USE_LOGFRIEND;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_battery_saving_mode;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_battery_saving_timeout;
import static com.zoffcc.applications.trifa.MainActivity.PREF__force_udp_only;
import static com.zoffcc.applications.trifa.MainActivity.PREF__ipv6_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__orbot_enabled;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_push_service;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_DEBUG_DIR;
import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;
import static com.zoffcc.applications.trifa.MainActivity.cache_confid_confnum;
import static com.zoffcc.applications.trifa.MainActivity.cache_fnum_pubkey;
import static com.zoffcc.applications.trifa.MainActivity.cache_pubkey_fnum;
import static com.zoffcc.applications.trifa.MainActivity.conference_audio_activity;
import static com.zoffcc.applications.trifa.MainActivity.conference_message_list_activity;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.get_my_toxid;
import static com.zoffcc.applications.trifa.MainActivity.group_message_list_activity;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.receiver1;
import static com.zoffcc.applications.trifa.MainActivity.receiver2;
import static com.zoffcc.applications.trifa.MainActivity.receiver3;
import static com.zoffcc.applications.trifa.MainActivity.receiver4;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_get_chatlist;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_get_chatlist_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_get_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_get_type;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_chat_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_grouplist;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_topic;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_number_groups;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_privacy_state;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_is_connected;
import static com.zoffcc.applications.trifa.MainActivity.tox_iteration_interval;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_capabilites;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_capabilities;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_status_message;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_status_message_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_set_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_set_status_message;
import static com.zoffcc.applications.trifa.MainActivity.tox_service_fg;
import static com.zoffcc.applications.trifa.MainActivity.tox_util_friend_resend_message_v2;
import static com.zoffcc.applications.trifa.TRIFAGlobals.BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONFERENCE_ID_LENGTH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GROUP_ID_LENGTH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_ON_STARTUP_DONE_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_TOXID_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOG_FRIEND_INIT_NAME;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOG_FRIEND_INIT_STATUSMSG;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOG_FRIEND_TOXID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_BOOTSTRAP_AGAIN_AFTER_OFFLINE_MILLIS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_BOOTSTRAP_MIN_INTERVAL_SECS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.bootstrapListsLock;
import static com.zoffcc.applications.trifa.TRIFAGlobals.bootstrapping;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_for_battery_savings_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_bootstrap_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_name;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_status_message;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_toxid;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_connection_status;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_last_went_offline_timestamp;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_showing_anygroupview;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_showing_messageview;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_HASH_LENGTH;

public class TrifaToxService extends Service
{
    /** KHANDAQ (task 18, A8): the second space's preferences and folders, while this process runs it (Spaces.wrap). */
    @Override
    protected void attachBaseContext(final android.content.Context base)
    {
        super.attachBaseContext(Spaces.wrap(base));
    }

    static final String TAG = "trifa.ToxService";
    Notification notification2 = null;
    NotificationManager nmn2 = null;
    static Thread ToxServiceThread = null;
    // static EchoCanceller canceller = null;
    static boolean stop_me = false;
    static OrmaDatabase orma = null;
    static VirtualFileSystem vfs = null;
    // KHANDAQ (#249): volatile because both flags are written by the tox teardown/startup threads and
    // polled by the import + logout worker threads ("wait until tox is really down", "did the restart
    // take?"). Without it those polls may spin on a cached value and time out for no reason.
    static volatile boolean is_tox_started = false;
    // KHANDAQ (0.2.57, review): the tox sessions of this process, counted. A new one begins with every start of tox,
    // also after a profile import or a logout and login, which start tox again in the same process. Work that waits
    // across a start (the join of Khandaq Community) keeps the number it began in and stops once it changed.
    static final AtomicInteger tox_session_number = new AtomicInteger(0);
    static boolean manually_logged_out = false;
    static boolean global_toxid_text_set = false;
    static Thread trifa_service_thread = null;
    static long last_resend_pending_messages0_ms = -1;
    static long last_resend_pending_messages1_ms = -1;
    static long last_resend_pending_messages2_ms = -1;
    static long last_resend_pending_messages3_ms = -1;
    static long last_start_queued_fts_ms = -1;
    static long last_resend_unsent_text_messages_ms = -1;
    static long last_delivery_watchdog_ms = -1;
    static boolean need_wakeup_now = false;
    static int tox_thread_starting_up = 0;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId)
    {
        HelperGeneric.logI(TAG, "onStartCommand");
        // this gets called all the time!
        tox_service_fg = this;
        // KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 6, commit 6): the service does not count as the
        // start of Tox (ToxStart.claim), and a second command to it does nothing twice: the notification is made in
        // onCreate, the thread of Tox by the start that took it, the worker by the application.
        // KHANDAQ (SYS-03, commit 8): but the command of a start by itself (ToxStart.ask) starts Tox with no screen,
        // once it takes the start. Only the app sends it: the service is not exported.
        if (intent != null && ToxStart.ACTION_ALONE.equals(intent.getAction()))
        {
            ToxStart.alone(this, intent, in_foreground);
        }
        return START_NOT_STICKY; // START_STICKY;
    }

    @Override
    public void onCreate()
    {
        HelperGeneric.logI(TAG, "onCreate");
        // serivce is created ---
        super.onCreate();

        start_me();
    }

    /*
     *
     * ------ this really stops the whole thing ------
     *
     */
    void stop_me(boolean exit_app)
    {
        HelperGeneric.logI(TAG, "stop_me:001:tox_thread_starting_up=" + tox_thread_starting_up);
        stopForeground(true);

        HelperGeneric.logI(TAG, "stop_me:002:tox_thread_starting_up=" + tox_thread_starting_up);
        tox_notification_cancel(this);
        HelperGeneric.logI(TAG, "stop_me:003");

        final Context static_context = this;

        if (exit_app)
        {
            try
            {
                HelperGeneric.logI(TAG, "stop_me:004:tox_thread_starting_up=" + tox_thread_starting_up);
                Thread t = new Thread()
                {
                    @Override
                    public void run()
                    {
                        HelperGeneric.logI(TAG, "stop_me:005:tox_thread_starting_up=" + tox_thread_starting_up);
                        set_aec_active(0);
                        long i = 0;
                        while (is_tox_started)
                        {
                            i++;
                            if (i > 40)
                            {
                                break;
                            }

                            HelperGeneric.logI(TAG, "stop_me:006:tox_thread_starting_up=" + tox_thread_starting_up);

                            try
                            {
                                Thread.sleep(150);
                            }
                            catch (Exception e)
                            {
                                e.printStackTrace();
                            }
                        }
                        HelperGeneric.logI(TAG, "stop_me:006a:tox_thread_starting_up=" + tox_thread_starting_up);

                        HelperGeneric.logI(TAG, "stop_me:unmount sql database");
                        OrmaDatabase.shutdown();

                        if (VFS_ENCRYPT)
                        {
                            HelperGeneric.logI(TAG, "stop_me:006b");
                            try
                            {
                                HelperGeneric.logI(TAG, "stop_me:006c");
                                if (vfs.isMounted())
                                {
                                    HelperGeneric.logI(TAG, "stop_me:006d");
                                    HelperGeneric.logI(TAG, "VFS:detach:start:vfs.isMounted()=" + vfs.isMounted() + " " +
                                               Thread.currentThread().getId() + ":" + Thread.currentThread().getName());
                                    // vfs__detach();
                                    HelperGeneric.logI(TAG, "stop_me:006e");
                                    Thread.sleep(1);
                                    HelperGeneric.logI(TAG, "VFS:unmount:start:vfs.isMounted()=" + vfs.isMounted() + " " +
                                               Thread.currentThread().getId() + ":" + Thread.currentThread().getName());
                                    vfs__unmount();
                                    HelperGeneric.logI(TAG, "stop_me:006f");
                                }
                                else
                                {
                                    HelperGeneric.logI(TAG, "stop_me:006g");
                                    HelperGeneric.logI(TAG, "VFS:unmount:NOT MOUNTED");
                                }
                            }
                            catch (Exception e)
                            {
                                e.printStackTrace();
                                HelperGeneric.logI(TAG, "VFS:unmount:EE:" + e.getMessage());
                                HelperGeneric.logI(TAG, "stop_me:006h");
                            }
                        }

                        HelperGeneric.logI(TAG, "stop_me:007");

                        try
                        {
                            unregisterReceiver(receiver1);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        try
                        {
                            unregisterReceiver(receiver2);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        try
                        {
                            unregisterReceiver(receiver3);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        try
                        {
                            unregisterReceiver(receiver4);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        HelperGeneric.logI(TAG, "stop_me:008");
                        tox_notification_cancel(static_context);
                        HelperGeneric.logI(TAG, "stop_me:009");

                        HelperGeneric.logI(TAG, "stop_me:010");
                        stopSelf();
                        HelperGeneric.logI(TAG, "stop_me:011");

                        try
                        {
                            HelperGeneric.logI(TAG, "stop_me:012");
                            Thread.sleep(300);
                            HelperGeneric.logI(TAG, "stop_me:013");
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        HelperGeneric.logI(TAG, "stop_me:014");
                        tox_notification_cancel(static_context);
                        HelperGeneric.logI(TAG, "stop_me:015");

                        // MainActivity.exit();
                        try
                        {
                            System.exit(0);
                        }
                        catch (Exception ignored)
                        {
                        }

                        HelperGeneric.logI(TAG, "stop_me:089");
                    }
                };
                t.start();
                HelperGeneric.logI(TAG, "stop_me:099");
            }
            catch (Exception e)
            {
                e.printStackTrace();
                try
                {
                    stopSelf();
                }
                catch (Exception e2)
                {
                    e2.printStackTrace();
                }

                try
                {
                    System.exit(0);
                }
                catch (Exception ignored)
                {
                }
            }
        }
    }

    static boolean stop_tox_fg_done = false;

    void stop_tox_fg(final boolean want_exit)
    {
        stop_tox_fg_done = false;
        HelperGeneric.logI(TAG, "stop_tox_fg:001");
        Thread t = new Thread()
        {
            @Override
            public void run()
            {
                HelperGeneric.logI(TAG, "stop_tox_fg:002:a");
                // KHANDAQ (task 48): the save on tox shutdown, asked for before the loop is told to stop: the tox
                // thread writes it between two of its tox_iterate calls, at the latest at the end of its loop
                // (update_savedata_file_wrapper_if_waiting), not this thread beside its tox_iterate.
                HelperGeneric.tox_save_window.now();
                HelperGeneric.logI(TAG, "stop_tox_fg:002:b");
                stop_me = true;

                try
                {
                    ToxServiceThread.interrupt();
                }
                catch (Exception e)
                {

                }

                HelperGeneric.logI(TAG, "stop_tox_fg:003");
                try
                {
                    HelperGeneric.logI(TAG, "stop_tox_fg:004");
                    ToxServiceThread.join();
                    HelperGeneric.logI(TAG, "stop_tox_fg:005");
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "stop_tox_fg:006:EE:" + e.getMessage());
                    e.printStackTrace();
                }

                stop_me = false; // reset flag again!
                HelperGeneric.logI(TAG, "stop_tox_fg:007");
                tox_notification_change_wrapper(0, ""); // set to offline
                HelperGeneric.logI(TAG, "stop_tox_fg:008");
                set_all_friends_offline();
                HelperGeneric.logI(TAG, "set_all_conferences_inactive:003");
                set_all_conferences_inactive();

                // so that the app knows we went offline
                global_self_connection_status = TOX_CONNECTION_NONE.value;

                HelperGeneric.logI(TAG, "stop_tox_fg:009");

                if (want_exit)
                {
                    tox_notification_cancel(context_s);
                    HelperGeneric.logI(TAG, "stop_tox_fg:clear_tox_notification");
                }

                try
                {
                    HelperGeneric.logI(TAG, "stop_tox_fg:010a");
                    Thread.sleep(500);
                    HelperGeneric.logI(TAG, "stop_tox_fg:010b");
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                stop_tox_fg_done = true;
                is_tox_started = false;

                HelperGeneric.logI(TAG, "stop_tox_fg:thread:done");
            }
        };

        HelperGeneric.logI(TAG, "stop_tox_fg:HH:001");
        t.start();
        HelperGeneric.logI(TAG, "stop_tox_fg:HH:004");
        HelperGeneric.logI(TAG, "stop_tox_fg:099");
    }

    void load_and_add_all_friends()
    {

        // --- load and update all friends ---
        long[] friends = MainActivity.tox_self_get_friend_list();
        HelperGeneric.logI(TAG, "loading_friend:number_of_friends=" + friends.length);

        int fc = 0;
        boolean exists_in_db = false;

        for (fc = 0; fc < friends.length; fc++)
        {
            // HelperGeneric.logI(TAG, "loading_friend:" + fc + " friendnum=" + MainActivity.friends[fc]);
            // HelperGeneric.logI(TAG, "loading_friend:" + fc + " pubkey=" + tox_friend_get_public_key__wrapper(MainActivity.friends[fc]));

            FriendList f;
            List<com.zoffcc.applications.sorm.FriendList> fl = orma.selectFromFriendList().tox_public_key_stringEq(
                    tox_friend_get_public_key__wrapper(friends[fc])).toList();

            // HelperGeneric.logI(TAG, "loading_friend:" + fc + " db entry size=" + fl);

            if (fl.size() > 0)
            {
                f = (FriendList) fl.get(0);
                // HelperGeneric.logI(TAG, "loading_friend:" + fc + " db entry=" + f);
            }
            else
            {
                f = null;
            }

            if (f == null)
            {
                HelperGeneric.logI(TAG, "loading_friend:c is null");

                f = new FriendList();
                f.tox_public_key_string = "" + (long) ((Math.random() * 10000000d));
                try
                {
                    f.tox_public_key_string = tox_friend_get_public_key__wrapper(friends[fc]);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
                // KHANDAQ (#24): this friend is in toxcore but not yet in our DB (typically right after
                // importing a .tox profile). Use the name toxcore restored from the savedata instead of
                // a "friend #N" placeholder, so imported contacts keep their real names immediately —
                // previously the placeholder stuck until each friend happened to reconnect and re-send
                // their name.
                String live_name = null;
                try
                {
                    live_name = MainActivity.tox_friend_get_name(friends[fc]);
                }
                catch (Exception ignored)
                {
                }
                if ((live_name != null) &&
                    !HelperFriend.is_placeholder_friend_name(live_name, f.tox_public_key_string))
                {
                    f.name = live_name;
                }
                else
                {
                    f.name = "friend #" + fc;
                }
                exists_in_db = false;
                // HelperGeneric.logI(TAG, "loading_friend:c is null fnew=" + f);
            }
            else
            {
                // HelperGeneric.logI(TAG, "loading_friend:found friend in DB " + f.tox_public_key_string + " f=" + f);
                exists_in_db = true;
                // KHANDAQ (PRF-02): a row restored from a version 2 backup has no name yet; the save has it.
                if (HelperFriend.is_placeholder_friend_name(f.name, f.tox_public_key_string))
                {
                    String live_name = null;
                    try
                    {
                        live_name = MainActivity.tox_friend_get_name(friends[fc]);
                    }
                    catch (Exception ignored)
                    {
                    }
                    f.name = HelperFriend.stored_friend_name_at_start(f.name, f.tox_public_key_string, live_name);
                }
            }

            try
            {
                // get the real "live" connection status of this friend
                // the value in the database may be old (and wrong)
                int status_new = tox_friend_get_connection_status(friends[fc]);
                int combined_connection_status_ = get_combined_connection_status(f.tox_public_key_string, status_new);

                f.TOX_CONNECTION = combined_connection_status_;
                f.TOX_CONNECTION_on_off = get_toxconnection_wrapper(f.TOX_CONNECTION);
                f.TOX_CONNECTION_real = status_new;
                f.TOX_CONNECTION_on_off_real = get_toxconnection_wrapper(f.TOX_CONNECTION_real);

                f.added_timestamp = System.currentTimeMillis();

                if ((status_new != 0) && (combined_connection_status_ != 0))
                {
                    // HelperGeneric.logI(TAG, "non_relay_status:ALL:" + friends[fc] + " pk=" +
                    //           get_friend_name_from_pubkey(f.tox_public_key_string) + " status=" + status_new +
                    //           " combined_connection_status_=" + combined_connection_status_);
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            if (exists_in_db == false)
            {
                // HelperGeneric.logI(TAG, "loading_friend:1:insertIntoFriendList:" + " f=" + f);
                orma.insertIntoFriendList(f);
                // HelperGeneric.logI(TAG, "loading_friend:2:insertIntoFriendList:" + " f=" + f);
            }
            else
            {
                // HelperGeneric.logI(TAG, "loading_friend:1:updateFriendList:" + " f=" + f);

                // @formatter:off
                orma.updateFriendList().
                        tox_public_key_stringEq(tox_friend_get_public_key__wrapper(friends[fc])).
                        name(f.name).
                        status_message(f.status_message).
                        TOX_CONNECTION(f.TOX_CONNECTION).
                        TOX_CONNECTION_on_off(get_toxconnection_wrapper(f.TOX_CONNECTION)).
                        TOX_CONNECTION_real(f.TOX_CONNECTION_real).
                        TOX_CONNECTION_on_off_real(get_toxconnection_wrapper(f.TOX_CONNECTION_real)).
                        TOX_USER_STATUS(f.TOX_USER_STATUS).
                        execute();
                // @formatter:on
                // HelperGeneric.logI(TAG, "loading_friend:1:updateFriendList:" + " f=" + f);
            }

            try_update_friend_in_friendlist(friends[fc]);
        }
        // --- load and update all friends ---

        // now run thru the list again to account for relays ----------------

        for (fc = 0; fc < friends.length; fc++)
        {
            try
            {
                List<com.zoffcc.applications.sorm.FriendList> fl = orma.selectFromFriendList().tox_public_key_stringEq(
                        tox_friend_get_public_key__wrapper(friends[fc])).toList();

                if (fl.size() > 0)
                {
                    final FriendList f = (FriendList) fl.get(0);
                    if (!is_any_relay(f.tox_public_key_string))
                    {
                        final int status_new = tox_friend_get_connection_status(friends[fc]);
                        final String friends_relay = HelperRelay.get_relay_for_friend(f.tox_public_key_string);
                        if (friends_relay != null)
                        {
                            int combined_connection_status_ = get_combined_connection_status(f.tox_public_key_string,
                                                                                             status_new);

                            // HelperGeneric.logI(TAG, "non_relay_status:FWR:" + friends[fc] + " pk=" +
                            //           get_friend_name_from_pubkey(f.tox_public_key_string) + " status=" + status_new +
                            //           " combined_connection_status_=" + combined_connection_status_);

                            f.TOX_CONNECTION = combined_connection_status_;
                            f.TOX_CONNECTION_on_off = get_toxconnection_wrapper(f.TOX_CONNECTION);
                            update_friend_in_db_connection_status(f);
                            try_update_friend_in_friendlist(friends[fc]);
                        }
                    }
                }
            }
            catch (Exception e)
            {
            }
        }
        // now run thru the list again to account for relays ----------------


    }

    static void try_update_friend_in_friendlist(long friendnum)
    {
        FriendList f_check;
        List<com.zoffcc.applications.sorm.FriendList> fl_check = orma.selectFromFriendList().tox_public_key_stringEq(
                tox_friend_get_public_key__wrapper(friendnum)).toList();
        // HelperGeneric.logI(TAG, "loading_friend:check:" + " db entry=" + fl_check);
        try
        {
            // HelperGeneric.logI(TAG, "loading_friend:check:" + " db entry=" + fl_check.get(0));

            try
            {
                CombinedFriendsAndConferences cc = null;
                if (MainActivity.friend_list_fragment != null)
                {
                    // reload friend in friendlist
                    cc = new CombinedFriendsAndConferences();
                    cc.is_friend = COMBINED_IS_FRIEND;
                    cc.friend_item = (FriendList) fl_check.get(0);
                    MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
                }
                if (MainActivity.contacts_list_fragment != null)
                {
                    if (cc == null)
                    {
                        cc = new CombinedFriendsAndConferences();
                        cc.is_friend = COMBINED_IS_FRIEND;
                        cc.friend_item = (FriendList) fl_check.get(0);
                    }
                    MainActivity.contacts_list_fragment.modify_friend(cc, cc.is_friend);
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "loading_friend:check:EE:" + e.getMessage());
        }
    }

    void load_and_add_all_conferences()
    {
        long num_conferences = tox_conference_get_chatlist_size();
        HelperGeneric.logI(TAG, "load conferences at startup: num=" + num_conferences);

        long[] conference_numbers = tox_conference_get_chatlist();
        ByteBuffer cookie_buf3 = ByteBuffer.allocateDirect(CONFERENCE_ID_LENGTH * 2);

        int conf_ = 0;
        for (conf_ = 0; conf_ < num_conferences; conf_++)
        {
            cookie_buf3.clear();
            if (tox_conference_get_id(conference_numbers[conf_], cookie_buf3) == 0)
            {
                byte[] cookie_buffer = new byte[CONFERENCE_ID_LENGTH];
                cookie_buf3.get(cookie_buffer, 0, CONFERENCE_ID_LENGTH);
                String conference_identifier = bytes_to_hex(cookie_buffer);
                // HelperGeneric.logI(TAG, "load conference num=" + conference_numbers[conf_] + " cookie=" + conference_identifier +
                //           " offset=" + cookie_buf3.arrayOffset());

                // final ConferenceDB conf2 = orma.selectFromConferenceDB().toList().get(0);
                //HelperGeneric.logI(TAG,
                //      "conference 0 in db:" + conf2.conference_identifier + " " + conf2.tox_conference_number + " " +
                //      conf2.name);

                new_or_updated_conference(conference_numbers[conf_], tox_friend_get_public_key__wrapper(0),
                                          conference_identifier, tox_conference_get_type(
                                conference_numbers[conf_])); // rejoin a saved conference

                //if (tox_conference_get_type(conference_numbers[conf_]) == TOX_CONFERENCE_TYPE_AV.value)
                //{
                //    // TODO: this returns error. check it
                //    long result = toxav_groupchat_disable_av(conference_numbers[conf_]);
                //    HelperGeneric.logI(TAG, "load conference num=" + conference_numbers[conf_] + " toxav_groupchat_disable_av res=" +
                //               result);
                //}

                try
                {
                    if (conference_message_list_activity != null)
                    {
                        if (conference_message_list_activity.get_current_conf_id().equals(conference_identifier))
                        {
                            conference_message_list_activity.set_conference_connection_status_icon();
                        }
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    if (conference_audio_activity != null)
                    {
                        if (conference_audio_activity.get_current_conf_id().equals(conference_identifier))
                        {
                            conference_audio_activity.set_conference_connection_status_icon();
                        }
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

            }
        }
    }

    void load_and_add_all_groups()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        remove_legacy_public_community_group();
        prune_stale_tox_groups();
        HelperGroup.store_community_display_name();

        long num_groups = tox_group_get_number_groups();
        HelperGeneric.logI(TAG, "load groups at startup: num=" + num_groups);

        long[] group_numbers = tox_group_get_grouplist();
        ByteBuffer groupid_buf3 = ByteBuffer.allocateDirect(GROUP_ID_LENGTH * 2);

        // KHANDAQ #202: bound the loop by the ACTUAL grouplist length — prune/leave can make grouplist
        // shorter than num_groups, and a null list right after import would otherwise NPE / AIOOBE.
        final long safe_num_groups = (group_numbers == null) ? 0L : Math.min(num_groups, group_numbers.length);
        int conf_ = 0;
        for (conf_ = 0; conf_ < safe_num_groups; conf_++)
        {
            // KHANDAQ (QA live, F11): a group we are leaving is not ours any more, toxcore only keeps it a little.
            if (HelperGroup.is_group_leave_pending(group_numbers[conf_]))
            {
                continue;
            }
            groupid_buf3.clear();

            if (tox_group_get_chat_id(group_numbers[conf_], groupid_buf3) == 0)
            {
                byte[] groupid_buffer = new byte[GROUP_ID_LENGTH];
                groupid_buf3.get(groupid_buffer, 0, GROUP_ID_LENGTH);
                String group_identifier = bytes_to_hex(groupid_buffer);
                int is_connected = tox_group_is_connected(group_numbers[conf_]);
                HelperGeneric.logI(TAG, "load group num=" + group_numbers[conf_] + " connected=" + is_connected);

                new_or_updated_group(group_numbers[conf_], tox_friend_get_public_key__wrapper(0), group_identifier,
                                     tox_group_get_privacy_state(group_numbers[conf_]));

                String group_name = tox_group_get_name(group_numbers[conf_]);
                if (group_name == null)
                {
                    group_name = "";
                }

                String group_topic = tox_group_get_topic(group_numbers[conf_]);
                if (is_valid_group_title_string(group_topic))
                {
                    update_group_in_db_name(group_identifier, group_topic);
                    update_group_in_db_topic(group_identifier, group_topic);
                }
                else if (group_name.length() > 0)
                {
                    // KHANDAQ (redesign, stage 5): an empty name from toxcore never replaces the one the
                    // group has, such as the invitation's (MainActivity.join_invite).
                    update_group_in_db_name(group_identifier, group_name);
                }

                final int new_privacy_state = tox_group_get_privacy_state(group_numbers[conf_]);
                update_group_in_db_privacy_state(group_identifier, new_privacy_state);
            }
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    static void write_debug_file(String filename)
    {
        if (DEBUG_BATTERY_OPTIMIZATION_LOGGING)
        {
            try
            {
                Log.d("BATTOPTDEBUG", "" + filename);

                File dir = new File(SD_CARD_FILES_DEBUG_DIR);
                dir.mkdirs();
                String filename2 = long_date_time_format(System.currentTimeMillis()) + "_" + filename;
                File file = new File(dir, filename2);

                FileOutputStream f = new FileOutputStream(file);
                f.write(1);
                f.close();
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): the profile did not open, and the process ends four seconds later
     * (tox_thread_start_fg). The one toast past ToastGate, on its list of exceptions (ToastGateSitesTest): its words
     * could not wait for a lock to go, and they name no one (no contact, chat or file), only what became of the save.
     */
    static void sayProfileNotOpened(final Context context, final boolean parked)
    {
        sayProfileNotOpened(context, parked, false);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, W8b): and the save of an import over the profile that did not open, whose place
     * the save before it took back (ImportSwap.notLoaded): the import did not go through.
     */
    static void sayProfileNotOpened(final Context context, final boolean parked, final boolean importBack)
    {
        Toast.makeText(context, importBack ? R.string.settings_import_tox_profile_failed
                                           : parked ? R.string.air_profile_load_failed_parked
                                                    : R.string.air_profile_load_failed_kept,
                       Toast.LENGTH_LONG).show();
    }

    void tox_thread_start_fg()
    {
        HelperGeneric.logI(TAG, "tox_thread_start_fg");

        ToxServiceThread = new Thread()
        {
            @Override
            public void run()
            {

                tox_thread_starting_up = 0;

                try
                {
                    this.setName("tox_iterate()");
                }
                catch (Exception e)
                {
                }

                // KHANDAQ #153: the native init() refuses to create a Tox instance when
                // savedata.tox is corrupt or password-encrypted (e.g. an encrypted .tox was
                // imported). Every native call below would then SIGSEGV on the NULL tox handle,
                // crash-looping the app forever. Park the broken file and restart clean instead.
                if (get_my_toxid() == null)
                {
                    HelperGeneric.logI(TAG, "tox_thread_start_fg:tox init FAILED (NULL tox)");
                    // KHANDAQ (docs/KEEP-HISTORY.md, W8b): the save of an import over the profile that does not open
                    // gives its place back to the save before it, whose chats the tables still hold (ImportSwap).
                    final boolean import_back = ImportSwap.notLoaded(TrifaToxService.this,
                                                                     new File(MainActivity.app_files_directory));
                    boolean parked_now = false;
                    try
                    {
                        // KHANDAQ (#244): park the profile ONLY when this device never had a working
                        // identity — the #153 case, where a password-encrypted .tox was imported and
                        // blocks every startup, so moving it aside is the only way in. Once an identity
                        // HAS loaded here before, savedata.tox is the sole copy of the user's keypair:
                        // parking it made the next starts find no profile and mint a fresh keypair,
                        // permanently orphaning every contact (#244, reproduced on device). Keep the
                        // file, fail loudly, stay recoverable. Park under a timestamped name so an
                        // earlier good parked copy is never clobbered either.
                        final File current_savedata = new File(MainActivity.app_files_directory, "savedata.tox");
                        if (import_back)
                        {
                            HelperGeneric.logI(TAG, "tox_thread_start_fg:the save before the import is back");
                        }
                        else if (current_savedata.exists() && !MainActivity.has_identity_anchor(context_s))
                        {
                            parked_now = current_savedata.renameTo(new File(MainActivity.app_files_directory,
                                                               "savedata.tox.broken." + System.currentTimeMillis()));
                            HelperGeneric.logI(TAG, "tox_thread_start_fg:parked unloadable savedata (no prior identity)");
                        }
                        else if (current_savedata.exists())
                        {
                            HelperGeneric.logI(TAG, "tox_thread_start_fg:KEEPING savedata (identity anchor present)");
                            if (MainActivity.savedata_not_opened)
                            {
                                // KHANDAQ (stage 5): no key on this phone opens the save, so every start
                                // ended on this toast. The next start stops on the sign-in page, which
                                // says why and offers Update, and Set aside and create new (level B); the save
                                // stays as it is.
                                CheckPasswordActivity.noteProfileNotOpened(context_s);
                            }
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                    // E21: this exit is fatal and comes before any screen can stand, so it stays a toast.
                    // Its words now say what happened to the file: set aside (no identity loaded here
                    // before), or kept as it is (the old words claimed a rename in both cases).
                    // KHANDAQ (docs/KEEP-HISTORY.md, level B): set aside only when this start set it aside. A start
                    // that found no save to open (MainActivity.init_tox_with_heal) keeps what there is and never
                    // starts with a new profile by itself, so it is not told it would.
                    final boolean savedata_parked = parked_now;
                    if (main_handler_s != null)
                    {
                        main_handler_s.post(() ->
                        {
                            try
                            {
                                sayProfileNotOpened(context_s, savedata_parked, import_back);
                            }
                            catch (Exception ignored)
                            {
                            }
                        });
                    }

                    try
                    {
                        Thread.sleep(4000); // let the user read the toast
                    }
                    catch (Exception ignored)
                    {
                    }

                    System.exit(0);
                    return;
                }

                // KHANDAQ (docs/KEEP-HISTORY.md, W8b): the tables of the chats an import over the profile left to this
                // start go in one transaction, before anything reads a row. A wipe that failed deleted no row; it, or
                // an identity refused, ends the start as one whose profile did not open, and the next does it again.
                if (!ImportSwap.atStart(TrifaToxService.this, new File(MainActivity.app_files_directory),
                                        MainActivity.identity_load_blocked))
                {
                    if (main_handler_s != null)
                    {
                        main_handler_s.post(() ->
                        {
                            try
                            {
                                sayProfileNotOpened(context_s, false);
                            }
                            catch (Exception ignored)
                            {
                            }
                        });
                    }
                    try
                    {
                        Thread.sleep(4000); // let the user read the toast
                    }
                    catch (Exception ignored)
                    {
                    }
                    System.exit(0);
                    return;
                }

                // ------ correct startup order ------
                boolean old_is_tox_started = is_tox_started;
                HelperGeneric.logI(TAG, "is_tox_started:==============================");
                HelperGeneric.logI(TAG, "is_tox_started=" + is_tox_started);
                HelperGeneric.logI(TAG, "is_tox_started:==============================");

                // KHANDAQ (docs/KEEP-HISTORY.md, H1c): what an import over the profile left outside the tables of the
                // chats (wiped just above since W8b) goes first, by the rule of the own key, before anything here reads
                // those rows again.
                ImportLeftovers.atStart(TrifaToxService.this, ImportLeftovers.TOXCORE);

                // KHANDAQ (QA live, F11): groups the app was leaving when it stopped go before anything can read the
                // groups of this tox instance into the list or the database.
                HelperGroup.leave_groups_pending_at_last_stop();
                // KHANDAQ (0.2.60): the group invitations this profile kept for contacts who were offline.
                HelperGroup.load_pending_manual_group_invites();

                // KHANDAQ (0.2.56): a new session, also after a profile switch or a service restart in this
                // process: what the last one queued to group peers went with it (NgcHistoryServeLedger).
                NgcHistoryServeLedger.reset();
                // KHANDAQ (tester 21.11, 8257): the groups' own names are read again, from this profile's database.
                HelperGroup.forget_group_own_names_read();
                // KHANDAQ (task 48, PWR-03): and the first sighting of each member asks for their files at once.
                HelperGroup.forget_all_group_peer_files_asked();
                // KHANDAQ (tester 21.11, 8256/8261): and what was deleted in its groups.
                HelperMessageDelete.forgetGroupDeletesRead();
                // KHANDAQ (inbox #10, 27.11): and what was deleted in its chats that replies quote.
                HelperReply.REPLY_TARGETS.forgetRead();
                // KHANDAQ (inbox #74): and the keys it had in its groups and the ledger of the texts it sent there; once
                // per profile, the history it keeps gives what was sent before the ledger was (OwnSentLedger).
                OwnSentLedger.forgetRead();
                OwnSentLedger.backfillLater();
                // KHANDAQ (ANR, 16.12.2026): and its chats' drafts, read on their writer before a chat opens.
                ChatDraftHelper.read_all_later();
                // KHANDAQ (PRS-02): and who sees whom online (OnlineAsks), before the first contact connects.
                OnlineAsks.readLater();
                // KHANDAQ (task 50): and which friends put chunks together, as their keepalives said (DirectTextRoute).
                DirectTextRoute.readLater();
                // KHANDAQ (ANR, 16.12.2026): the dates of old messages, once, here and not at each open of a chat.
                MessageListActivity.migrate_old_dates_once();
                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and the founders' words of the last one.
                GroupFounderWord.forgetAll();
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): and the time this profile
                // first ran with the condition of rule 7 in a private group, kept once (GroupFileHolderServe).
                GroupFileHolderServe.keepPrivateRuleSince();
                // KHANDAQ (ANR, 16.12.2026): and its stored push token, so that no screen has to read it.
                HelperRelay.read_own_push_token();
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): and the tails of files the
                // last one kept, to draw them and for offers of ours (BeginTail), as on iOS.
                BeginTail.forgetAll();
                // KHANDAQ (ANR, 16.12.2026): and the photos found for its rows (PeerPhotos).
                PeerPhotos.forgetAll();
                // KHANDAQ (inbox #81): and the contacts behind the members of its groups, with their photos.
                AirMemberContacts.forgetAll();
                tox_session_number.incrementAndGet();
                // KHANDAQ (wave 2, docs/NETWORK.md rule 20): from now on a pass asked for on another thread waits for
                // this one (tox_thread_tasks.drain in the loop below) instead of running beside its tox_iterate. Others
                // ask for passes once is_tox_started is true, and this thread iterates and adds relays before its loop.
                tox_thread_tasks.open();
                is_tox_started = true;
                // KHANDAQ (SYS-03): this profile is in use on this phone.
                StartGate.toxRuns(getApplicationContext());
                // KHANDAQ (NOT-03, docs/WAKE.md W9): the schedule of the wakes lives in memory: it starts again, and
                // a contact whose texts still wait gets one wake for the last slot their newest reached.
                WakeService.get().restart();
                // KHANDAQ (logout crash fix): tox is up again, so we are no longer "logged out". Clearing
                // here (cold start AND same-process re-login) re-enables the reloadProfileFromTox guard
                // that manually_log_out() armed, without leaving it stuck true forever.
                manually_logged_out = false;
                // KHANDAQ (task 19C, CNT-11): the status picked on My profile goes to Tox again.
                OwnStatus.toxStarted(getApplicationContext());

                // KHANDAQ (#245): the ID only exists once Tox is up. If the user is already sitting on the
                // profile screen it is showing the "loading" placeholder, so refresh it now instead of
                // making them leave and come back.
                try { ProfileActivity.update_toxid_display_s(); } catch (Exception ignored) {}

                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        if (!global_toxid_text_set)
                        {
                            global_toxid_text_set = true;
                            // MainActivity.mt.setText(MainActivity.mt.getText() + "\n" + "my_ToxId=" + get_my_toxid());
                        }
                    }
                };

                if (main_handler_s != null)
                {
                    main_handler_s.post(myRunnable);
                }

                if (!old_is_tox_started)
                {
                    HelperGeneric.logI(TAG, "set_all_conferences_inactive:004");
                    set_all_friends_offline();
                    set_all_conferences_inactive();
                    set_all_filetransfers_inactive();
                    // KHANDAQ (0.2.56): copies for sending that the end of the last run cut short.
                    HelperFiletransfer.discard_unfinished_outgoing_copies();
                    // KHANDAQ (task 14): and those of files to a group, with their rows.
                    GroupOutgoingCopy.discardUnfinished();
                    MainActivity.init_tox_callbacks();
                    HelperGeneric.update_savedata_file_wrapper();
                }
                // ------ correct startup order ------

                cache_pubkey_fnum.clear();
                cache_fnum_pubkey.clear();
                cache_confid_confnum.clear();

                try
                {
                    orma.updateFriendList().ip_addr_str("").execute();
                }
                catch(Exception e)
                {
                }

                tox_self_capabilites = tox_self_get_capabilities();
                //HelperGeneric.logI(TAG, "tox_self_capabilites:" + tox_self_capabilites + " decoded:" +
                //           TOX_CAPABILITY_DECODE_TO_STRING(TOX_CAPABILITY_DECODE(tox_self_capabilites)) + " " +
                //           (1L << 63L));

                // ----- convert old conference messages which did not contain a sent timestamp -----
                try
                {
                    boolean need_migrate_old_conf_msg_date = true;

                    if (get_g_opts("MIGRATE_OLD_CONF_MSG_DATE_done") != null)
                    {
                        if (get_g_opts("MIGRATE_OLD_CONF_MSG_DATE_done").equals("true"))
                        {
                            need_migrate_old_conf_msg_date = false;
                        }
                    }

                    if (need_migrate_old_conf_msg_date == true)
                    {
                        try
                        {
                            orma.run_multi_sql(
                                    "update ConferenceMessage set sent_timestamp=rcvd_timestamp" + " where " +
                                    " sent_timestamp='0'");
                            HelperGeneric.logI(TAG, "onCreate:migrate_old_conf_msg_date");
                        }
                        catch (Exception e)
                        {
                            HelperGeneric.logI(TAG, "onCreate:migrate_old_conf_msg_date:EE01");
                        }
                        // now remember that we did that, and don't do it again
                        set_g_opts("MIGRATE_OLD_CONF_MSG_DATE_done", "true");
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    HelperGeneric.logI(TAG, "onCreate:migrate_old_conf_msg_date:EE:" + e.getMessage());
                }
                // ----- convert old conference messages which did not contain a sent timestamp -----

                // ----- convert old NULL's into 0 or false -----
                // KHANDAQ (ANR, 16.12.2026): once for each version of the schema and a slice of rows at a time; each
                // fill went over its whole table at every start under the database's lock (StartupBackfill).
                try
                {
                    final int fills = StartupBackfill.runOnce(StartupBackfill.ORMA,
                                                              MainActivity.ORMA_CURRENT_DB_SCHEMA_VERSION);
                    HelperGeneric.logI(TAG, "onCreate:null_backfill:" + fills);
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "onCreate:null_backfill:EE01");
                }
                // ----- convert old NULL's into 0 or false -----

                // KHANDAQ (PRF-02, 14.12.2026): the texts of theirs a restore of 0.2.109 or 0.2.110 kept as read show
                // their words again, once per profile.
                try
                {
                    if (AndroidBackupImport.repairRestoredTextsOnce())
                    {
                        HelperGeneric.logI(TAG, "onCreate:restored_texts_read_repaired");
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "onCreate:restored_texts_read_repaired:EE01");
                }


                // TODO --------
                String my_tox_id_local = get_my_toxid();
                global_my_toxid = my_tox_id_local;
                if (tox_self_get_name_size() > 0)
                {
                    String tmp_name = tox_self_get_name();
                    if (tmp_name != null)
                    {
                        if (tmp_name.length() > 0)
                        {
                            android.content.SharedPreferences profile_prefs =
                                    android.preference.PreferenceManager.getDefaultSharedPreferences(context_s);
                            if (is_legacy_trifa_profile_name(tmp_name) &&
                                !profile_prefs.getBoolean("legacy_trifa_profile_name_migrated", false))
                            {
                                tmp_name = default_self_display_name(my_tox_id_local);
                                tox_self_set_name(tmp_name);
                                profile_prefs.edit().putBoolean("legacy_trifa_profile_name_migrated", true).apply();
                            }
                            global_my_name = tmp_name;
                            // HelperGeneric.logI(TAG, "AAA:003:" + global_my_name + " size=" + tox_self_get_name_size());
                        }
                    }
                }
                else
                {
                    // KHANDAQ: new profile — use the name typed on the "Создание профиля" onboarding step
                    // (one-shot pref), else fall back to the auto display name.
                    final android.content.SharedPreferences onb_prefs =
                            android.preference.PreferenceManager.getDefaultSharedPreferences(context_s);
                    final String onboarding_name = onb_prefs.getString(
                            CreateProfileActivity.PREF_ONBOARDING_DISPLAY_NAME, "");
                    // KHANDAQ (docs/NAMES.md §3.3): the typed name only when validate_own_name accepts it, normalized.
                    final String typed_name = HelperGroup.own_name_to_set(onboarding_name);
                    final String new_name = (typed_name != null) ? typed_name
                                                                 : default_self_display_name(my_tox_id_local);
                    tox_self_set_name(new_name);
                    global_my_name = new_name;
                    onb_prefs.edit().remove(CreateProfileActivity.PREF_ONBOARDING_DISPLAY_NAME).apply();
                    HelperGeneric.logI(TAG, "AAA:005");
                }
                // KHANDAQ (redesign stage 4, E20): the sign-in page shows this name before the profile is open.
                DbSecretKeyStorage.rememberProfileName(context_s, global_my_name);
                // KHANDAQ (testers' ideas, 0.2.67): the photo picked with the name on the first launch becomes ours
                // now that the profile is open; it waits for the next start when it could not (AirFirstPhoto).
                AirFirstPhoto.applySoon(context_s);

                if (tox_self_get_status_message_size() > 0)
                {
                    String tmp_status = tox_self_get_status_message();
                    if (tmp_status != null)
                    {
                        if (tmp_status.length() > 0)
                        {
                            if (is_legacy_trifa_profile_status(tmp_status))
                            {
                                tmp_status = "";
                                tox_self_set_status_message(tmp_status);
                            }
                            global_my_status_message = tmp_status;
                            // HelperGeneric.logI(TAG, "AAA:008:" + global_my_status_message + " size=" + tox_self_get_status_message_size());
                        }
                    }
                }
                else
                {
                    tox_self_set_status_message("");
                    global_my_status_message = "";
                    HelperGeneric.logI(TAG, "AAA:010");
                }
                HelperGeneric.logI(TAG, "AAA:011");

                HelperGeneric.update_savedata_file_wrapper();

                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.9): the words and the maps of the wholes of groups go with the
                // rows of their first parts (GroupWholeBook), from before the first deletion of this start.
                GroupWholeBook.start();
                load_and_add_all_friends();
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the tails of members' file
                // rows go with their rows (GroupFileTailBook), from before the first deletion of this start.
                GroupFileTailBook.start();
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the bytes kept of our files' captions go with
                // their rows (GroupCaptionFields), from before the first deletion of this start.
                GroupCaptionFields.start();
                // KHANDAQ (inbox #185): the versions of edited messages go with their message (EditHistoryBook), from
                // before the first deletion of this start.
                EditHistoryBook.start();
                // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 8): what ended while the app was not running
                // goes now, and the next end is planned.
                AutoDeleteFriend.start();
                HelperFriend.sync_db_contacts_to_tox_core();
                HelperFriend.repair_corrupt_friend_display_names();
                remove_legacy_echobot_contact_if_present();
                DbSecretKeyStorage.persistLastWorkingDbSecretKey(context_s, MainActivity.PREF__DB_secrect_key);

                // --------------- bootstrap ---------------
                // --------------- bootstrap ---------------
                // --------------- bootstrap ---------------
                if (!old_is_tox_started)
                {
                    bootstrapping = true;
                    global_self_last_went_offline_timestamp = System.currentTimeMillis();
                    HelperGeneric.logI(TAG, "global_self_last_went_offline_timestamp[1]=" + global_self_last_went_offline_timestamp +
                               " HAVE_INTERNET_CONNECTIVITY=" + HAVE_INTERNET_CONNECTIVITY);
                    HelperGeneric.logI(TAG, "bootrapping:set to true[1]");
                    try
                    {
                        tox_notification_change(context_s, nmn2, 0, ""); // set notification to "bootstrapping"
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                    try
                    {
                        TrifaToxService.write_debug_file("STARTUP__start__bootstrapping");
                        bootstrap_me(true);
                        TrifaToxService.write_debug_file("STARTUP__finish__bootstrapping");
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "bootstrap_me:001:EE:" + e.getMessage());
                    }

                    check_if_still_bootstrapping();
                }

                // --------------- bootstrap ---------------
                // --------------- bootstrap ---------------
                // --------------- bootstrap ---------------

                long tox_iteration_interval_ms = tox_iteration_interval();
                HelperGeneric.logI(TAG, "tox_iteration_interval_ms=" + tox_iteration_interval_ms);

                // KHANDAQ (audit #20): guard the startup iterate like the main-loop one (#202) — a native
                // Error or a Throwable from a friend/group callback fired here would otherwise kill the tox
                // thread and hit the global crash screen instead of surviving (tox offline until relaunch).
                try { tox_iterate_unless_held(); } catch (Throwable t) { t.printStackTrace(); }

                // -------- add log friend --------
                // -------- add log friend --------
                // -------- add log friend --------
                if (DEBUG_USE_LOGFRIEND)
                {
                    boolean need_add_log_pseudo_friend = true;
                    try
                    {
                        if (get_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY) != null)
                        {
                            if (get_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY).equals("true"))
                            {
                                if (get_g_opts(LOGFRIEND_TOXID_DB_KEY) != null)
                                {
                                    if (get_g_opts(LOGFRIEND_TOXID_DB_KEY).length() > 2)
                                    {
                                        LOG_FRIEND_TOXID = get_g_opts(LOGFRIEND_TOXID_DB_KEY);
                                        need_add_log_pseudo_friend = false;
                                        HelperGeneric.logI(TAG, "need_add_log_pseudo_friend=false");
                                    }
                                }
                            }
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                    if (need_add_log_pseudo_friend)
                    {
                        HelperGeneric.logI(TAG, "need_add_log_pseudo_friend:start");

                        ByteBuffer hash_bytes = ByteBuffer.allocateDirect(TOX_HASH_LENGTH);
                        MainActivity.tox_messagev3_get_new_message_id(hash_bytes);
                        LOG_FRIEND_TOXID = bytebuffer_to_hexstring(hash_bytes, true);
                        if (LOG_FRIEND_TOXID == null)
                        {
                            del_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY);
                            del_g_opts(LOGFRIEND_TOXID_DB_KEY);
                            HelperGeneric.logI(TAG, "need_add_log_pseudo_friend:some error generating the ID for log_pseudo_friend");
                        }
                        else
                        {
                            HelperGeneric.logI(TAG, "need_add_log_pseudo_friend:LOG_FRIEND_TOXID=" + LOG_FRIEND_TOXID + " len=" +
                                       LOG_FRIEND_TOXID.length());
                            add_friend_real_norequest(LOG_FRIEND_TOXID);
                            set_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY, "true");
                            set_g_opts(LOGFRIEND_TOXID_DB_KEY, LOG_FRIEND_TOXID);
                            // HelperGeneric.logI(TAG, "need_add_log_pseudo_friend:get:" + LOG_FRIEND_TOXID + " :: " + (LOG_FRIEND_TOXID.substring(0, 32 * 2).toUpperCase()));
                            FriendList f_log_friend = main_get_friend(
                                    LOG_FRIEND_TOXID.substring(0, 32 * 2).toUpperCase());
                            if (f_log_friend != null)
                            {
                                f_log_friend.status_message = LOG_FRIEND_INIT_STATUSMSG;
                                f_log_friend.name = LOG_FRIEND_INIT_NAME;
                                HelperFriend.update_friend_in_db_name(f_log_friend);
                                HelperFriend.update_friend_in_db_status_message(f_log_friend);
                                HelperFriend.update_single_friend_in_friendlist_view(f_log_friend);
                                HelperGeneric.logI(TAG, "need_add_log_pseudo_friend=update meta data");
                            }
                            HelperGeneric.logI(TAG, "need_add_log_pseudo_friend=true (INSERT)");
                            append_logger_msg("need_add_log_pseudo_friend=true (INSERT)");
                        }
                    }
                    else
                    {
                        if ((LOG_FRIEND_TOXID != null) && (LOG_FRIEND_TOXID.length() > 2))
                        {
                            add_friend_real_norequest(LOG_FRIEND_TOXID);
                            FriendList f_log_friend = main_get_friend(
                                    LOG_FRIEND_TOXID.substring(0, 32 * 2).toUpperCase());
                            if (f_log_friend != null)
                            {
                                f_log_friend.status_message = LOG_FRIEND_INIT_STATUSMSG;
                                f_log_friend.name = LOG_FRIEND_INIT_NAME;
                                HelperFriend.update_friend_in_db_name(f_log_friend);
                                HelperFriend.update_friend_in_db_status_message(f_log_friend);
                                HelperFriend.update_single_friend_in_friendlist_view(f_log_friend);
                                HelperGeneric.logI(TAG, "need_add_log_pseudo_friend=update meta data");
                            }
                            HelperGeneric.logI(TAG, "need_add_log_pseudo_friend=true (refresh)");
                        }
                    }
                }
                // -------- add log friend --------
                // -------- add log friend --------
                // -------- add log friend --------

                boolean chats_loaded = true;
                try
                {
                    load_and_add_all_conferences();
                }
                catch (Throwable e)
                {
                    chats_loaded = false;
                    e.printStackTrace();
                }

                try
                {
                    load_and_add_all_groups();
                }
                catch (Throwable e) // KHANDAQ #202: also catch Error (OOM/UnsatisfiedLinkError) so import survives
                {
                    chats_loaded = false;
                    e.printStackTrace();
                }
                // KHANDAQ (docs/KEEP-HISTORY.md, H1b): the friends (above), the conferences and the groups of toxcore
                // are in the database now, when there are none too: an import over the profile no longer holds it
                // (ImportHold). A load that threw leaves the mark to the next start.
                // KHANDAQ (docs/KEEP-HISTORY.md, W8b): and the copy of the save from before it goes (ImportSwap).
                if (chats_loaded)
                {
                    ImportSwap.chatsLoaded(TrifaToxService.this, new File(MainActivity.app_files_directory));
                    ImportHold.chatsLoaded(TrifaToxService.this);
                }

                global_last_activity_for_battery_savings_ts = System.currentTimeMillis();
                global_self_last_went_offline_timestamp = System.currentTimeMillis();
                HelperGeneric.logI(TAG, "global_self_last_went_offline_timestamp[2]=" + global_self_last_went_offline_timestamp +
                           " HAVE_INTERNET_CONNECTIVITY=" + HAVE_INTERNET_CONNECTIVITY);


                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                append_logger_msg(TAG + "::" + "tox main loop START");
                tox_thread_starting_up = 1;
                while (!stop_me)
                {
                    try
                    {
                        if (tox_iteration_interval_ms < 1)
                        {
                            Thread.sleep(1);
                        }
                        else
                        {
                            if ((PREF__X_battery_saving_mode) && (battery_saving_can_sleep()))
                            {
                                // KHANDAQ (task 48): a save that waits its window is written before the long sleep.
                                HelperGeneric.update_savedata_file_wrapper_if_waiting();
                                need_wakeup_now = false;
                                trifa_service_thread = Thread.currentThread();

                                BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS = PREF__X_battery_saving_timeout * 1000 * 60;
                                append_logger_msg(TAG + "::" + "entering BATTERY SAVINGS MODE ... BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS=" + BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS);

                                append_logger_msg(TAG + "::" + "setting alarm ...");
                                set_alarm_for_battery_saving_sleep();

                                tox_notification_change_wrapper(TOX_CONNECTION_NONE.value, "");
                                set_all_friends_offline();
                                set_all_conferences_inactive();
                                global_self_last_went_offline_timestamp = System.currentTimeMillis();
                                global_self_connection_status = TOX_CONNECTION_NONE.value;

                                long sleep_in_sec = BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS;
                                // add some random value, so that the sleep is not always exactly the same
                                sleep_in_sec = sleep_in_sec + (int) (Math.random() * 15000d) + 5000;
                                sleep_in_sec = sleep_in_sec / 1000;
                                sleep_in_sec = sleep_in_sec / 10; // now in 10s of seconds!!
                                append_logger_msg(TAG + "::" + "entering BATTERY SAVINGS MODE ... sleep for " + (10 * sleep_in_sec) + "s");

                                for (int ii = 0; ii < sleep_in_sec; ii++)
                                {
                                    if ((global_showing_messageview) || (global_showing_anygroupview))
                                    {
                                        // if the user opens the message view, or any group view -> go online, to be able to send messages
                                        trigger_proper_wakeup_from_tox_service_thread();
                                        append_logger_msg(TAG + "::finish BATTERY SAVINGS MODE (Message view opened)");
                                        break;
                                    }

                                    if (need_wakeup_now)
                                    {
                                        trigger_proper_wakeup_from_tox_service_thread();
                                        append_logger_msg(TAG + "::" + "need_wakeup_now trigger 001");
                                        break;
                                    }

                                    try
                                    {
                                        // android OS will freeze the app (CPU cycles) here
                                        // android OS will freeze the app (CPU cycles) here
                                        Thread.sleep(10 * 1000); // sleep very long!!
                                        // android OS will freeze the app (CPU cycles) here
                                        // android OS will freeze the app (CPU cycles) here
                                    }
                                    catch (Exception es)
                                    {
                                        append_logger_msg(TAG + "::" + "BATTERY_SAVINGS_MODE__finish__interrupted");
                                        break;
                                    }
                                }
                                append_logger_msg(TAG + "::" + "finish BATTERY SAVINGS MODE, connecting again");
                                // KHANDAQ (battery saving, which only debug builds have): the end of a sleep counts as
                                // activity, whatever ended it, as a wake by the alarm, a push or the keepalive does, so
                                // that the node stays online SECONDS_TO_STAY_ONLINE_IN_BATTERY_SAVINGS_MODE before the
                                // next sleep. The time our node went online cannot hold it: right after a sleep toxcore
                                // still says what it said before it, so that time is from before the sleep.
                                global_last_activity_for_battery_savings_ts = System.currentTimeMillis();

                                // KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67 and 70): the pause of the
                                // sleep ends first: toxcore drops the links the friends dropped meanwhile and forgets
                                // the stalls of the relays before the friends and our node are read from it again.
                                final long paused_ms = end_battery_saving_pause();
                                update_friends_and_groups();

                                need_wakeup_now = false;
                                trifa_service_thread = null;

                                int TOX_CONNECTION_a = tox_self_get_connection_status();
                                global_self_connection_status = TOX_CONNECTION_a;
                                // KHANDAQ (Android NET-09, rules 67 and 69): back after more than 30 s with the screen
                                // on, toxcore's word on its relays and on our node is as old as the sleep: for 15 s
                                // the passes plan as offline, and our node reads connecting until somebody is heard
                                // from. With the screen off nobody looks, and each relay more costs a handshake.
                                if ((paused_ms > LoopPause.CHECK_AFTER_MS) && PowerSignals.pacer.isScreenOn())
                                {
                                    final long back_ms = SystemClock.elapsedRealtime();
                                    bootstrap_planner.doubtConnectedRelays(back_ms);
                                    ReturnCheck.SHARED.returned(TOX_CONNECTION_a != TOX_CONNECTION_NONE.value,
                                                                back_ms);
                                }

                                bootstrapping = true;
                                global_self_last_went_offline_timestamp = System.currentTimeMillis();
                                tox_notification_change_wrapper(TOX_CONNECTION_a,"");
                                bootstrap_me(true);
                                // KHANDAQ (audit #20): the battery-wake iterate sits in a try that only
                                // catches Interrupted/Exception — a native Error escapes and kills the thread.
                                try { tox_iterate_unless_held(); } catch (Throwable t) { t.printStackTrace(); }
                                // KHANDAQ (Android NET-09, rule 69): what that tox_iterate took waited in the sockets
                                // through the sleep; what toxcore says from now on is new.
                                ReturnCheck.SHARED.socketsRead();
                                check_if_still_bootstrapping();
                            }
                            else
                            {
                                // KHANDAQ (power, task 10, P1): a push, a call, a network change, the screen or the
                                // app coming on cut it short (PowerSignals).
                                PowerSignals.sleeper.sleep(tox_iteration_interval_ms);
                            }
                        }

                        // ----------
                        check_if_need_bootstrap_again();
                    }
                    catch (InterruptedException e)
                    {
                        e.printStackTrace();
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                    // KHANDAQ #153/#202: the group-callback burst right after an import (all imported NGC
                    // groups reconnect and their members join at once) can leave an uncaught Throwable/Error
                    // here — which the global uncaught-exception handler turns into the "Khandaq crashed"
                    // screen. Catch it so the import survives and the real cause is logged, not fatal.
                    try
                    {
                        tox_iterate_unless_held();
                        HelperGroup.run_pending_group_leaves();
                        HelperGroup.maintain_all_groups();
                    }
                    catch (Throwable t)
                    {
                        t.printStackTrace();
                    }
                    // KHANDAQ (wave 2, docs/NETWORK.md rule 20): the passes other threads asked for, between two
                    // tox_iterate calls of this thread.
                    tox_thread_tasks.drain();
                    ConnectionHealthMonitor.tick();
                    // KHANDAQ (task 48): the save of the profile that waited its window (ToxSaveWindow).
                    HelperGeneric.update_savedata_file_wrapper_if_due();
                    // KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): the check of a return ended: the bootstrap of
                    // the return may count as done now, and what reads our node reads it again.
                    if (ReturnCheck.SHARED.takeEnd(SystemClock.elapsedRealtime()))
                    {
                        check_if_still_bootstrapping();
                        own_node_shown_changed();
                    }

                    // KHANDAQ (power, task 10, P1): the cadence as it was (5 ms in group audio, 10 ms in a call, 20 ms
                    // while a group connects, 5 ms right after file data, else toxcore's), and 250 ms in the
                    // background or with the screen off while nothing needs more (IteratePacer).
                    tox_iteration_interval_ms = PowerSignals.iterate_sleep_ms();

                    if (global_self_connection_status != TOX_CONNECTION_NONE.value)
                    {
                        send_or_resend_pending_messages();
                    }

                    if (global_self_connection_status != TOX_CONNECTION_NONE.value)
                    {
                        start_queued_filetransfers();
                    }
                }
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------
                // ------- MAIN TOX LOOP ---------------------------------------------------------------

                append_logger_msg(TAG + "::" + "tox main loop stop");

                tox_thread_starting_up = 2;

                try
                {
                    Thread.sleep(100); // wait a bit, for "something" to finish up in the native code
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                // KHANDAQ (QA live, F11): groups still being left are left now, and saved without them.
                HelperGroup.flush_pending_group_leaves();
                // KHANDAQ (task 48): and a save that still waits, on this thread while the queue below is still open:
                // the one stop_tox_fg asked for before it told the loop to stop, if no pass wrote it yet, or one that
                // waits its window; one save writes both (ToxSaveWindow).
                HelperGeneric.update_savedata_file_wrapper_if_waiting();

                try
                {
                    NativeAudio.shutdownEngine();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): every map of a whole that waits ends now, as at
                // its 60 s, and the texts it took notify: none waits into the next session.
                GroupWholeReceive.sessionEnds();
                // KHANDAQ (task 48, docs/NETWORK.md rule 20): each text still held back as the notice of a large
                // file goes back to the receive path now, while toxcore still has its group and its sender, rather
                // than with its pass dropped once the queue has closed.
                HelperGroup.release_held_large_file_notices();
                // KHANDAQ (wave 2, docs/NETWORK.md rule 20): the queue stayed open through the tox_iterate of the
                // flush above, so no pass ran beside it. What is queued runs now, right before the tox instance goes;
                // a pass asked for later is dropped, its onDropped run (task 48): it never runs in the next session.
                tox_thread_tasks.close();

                try
                {
                    // this stops Tox
                    MainActivity.tox_kill();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    Thread.sleep(100); // wait a bit, for "something" to finish up in the native code
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                //HelperGeneric.logI(TAG, "VFS:detachThread:(TrifaToxService):" + Thread.currentThread().getId() + ":" +
                //           Thread.currentThread().getName());
                //vfs.detachThread();
                //HelperGeneric.logI(TAG, "VFS:detachThread:(TrifaToxService):OK");
            }
        };

        ToxServiceThread.start();
    }

    private void update_friends_and_groups()
    {
        // update all friends again
        try
        {
            load_and_add_all_friends();
        }
        catch (Exception e)
        {
        }
        // load conferences again
        try
        {
            load_and_add_all_conferences();
        }
        catch (Exception e)
        {
        }
        // load groups again
        try
        {
            load_and_add_all_groups();
        }
        catch (Exception e)
        {
        }
    }

    private void set_alarm_for_battery_saving_sleep()
    {
        // ---------------------------------------------------------
        Intent intent_wakeup = new Intent(getApplicationContext(), WakeupAlarmReceiver.class);
        // intentWakeFullBroacastReceiver.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        PendingIntent alarmIntent = PendingIntent.getBroadcast(getApplicationContext(), 1001,
                                                               intent_wakeup,
                                                               PendingIntent.FLAG_CANCEL_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        getApplicationContext();
        AlarmManager alarmManager = (AlarmManager) getApplicationContext().getSystemService(
                ALARM_SERVICE);


        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
        {
            //alarmManager.setExactAndAllowWhileIdle(
            //        AlarmManager.ELAPSED_REALTIME_WAKEUP,
            //        SystemClock.elapsedRealtime() +
            //        BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS +
            //        (int) (Math.random() * 15000d) + 5000, alarmIntent);

            HelperGeneric.logI(TAG, "get BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS:" +
                       BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS);

            try
            {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                {
                    if (alarmManager.canScheduleExactAlarms())
                    {
                        HelperGeneric.logI(TAG, "canScheduleExactAlarms:true");
                    }
                    else
                    {
                        HelperGeneric.logI(TAG, "canScheduleExactAlarms:**FALSE**");
                    }
                }
            }
            catch(Exception e)
            {
            }
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                                                   System.currentTimeMillis() +
                                                   BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS +
                                                   (int) (Math.random() * 15000d) + 5000,
                                                   alarmIntent);
        }
        else
        {
            //alarmManager.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP,
            //                      SystemClock.elapsedRealtime() +
            //                      BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS +
            //                      (int) (Math.random() * 15000d) + 5000,
            //                      alarmIntent);

            alarmManager.setExact(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() +
                                                           BATTERY_OPTIMIZATION_SLEEP_IN_MILLIS +
                                                           (int) (Math.random() * 15000d) +
                                                           5000, alarmIntent);
        }
    }

    private void check_if_still_bootstrapping()
    {
        try
        {
            if (tox_self_get_connection_status() != TOX_CONNECTION_NONE.value)
            {
                // KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): toxcore's online right after a return of battery
                // saving is as old as the sleep: the bootstrap of the return counts as done once its check is over,
                // when the loop asks again.
                if (ReturnCheck.SHARED.selfChecking(SystemClock.elapsedRealtime()))
                {
                    append_logger_msg(TAG + "::check_if_still_bootstrapping:checking");
                }
                else
                {
                    bootstrapping = false;
                    append_logger_msg(TAG + "::check_if_still_bootstrapping:false");
                    ReconnectBackoffCoordinator.get().onConnectionRestored();
                    ConnectionQualityMonitor.get().onBootstrapFinished(true);
                }
            }
            else if (bootstrapping)
            {
                ConnectionQualityMonitor.get().onBootstrapFinished(false);
            }
        }
        catch(Exception e)
        {
            append_logger_msg(TAG + "::check_if_still_bootstrapping:EE:001");
        }

        try
        {
            tox_notification_change_wrapper(tox_self_get_connection_status(),"");
            append_logger_msg(TAG + "::tox_notification_change:" + tox_self_get_connection_status());
        }
        catch (Exception e)
        {
            e.printStackTrace();
            append_logger_msg(TAG + "::check_if_still_bootstrapping:EE:002");
        }
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): our node as the app reads it changed with no word of toxcore,
     * as a check of a return to the screen started or ended: what reads it reads it again, as after toxcore's own word
     * on it.
     */
    private static void own_node_shown_changed()
    {
        WakeService.get().poke();
        HelperGroup.observe_own_node();
        ProfileTabConnectionIndicator.updateAsync();
        AirRepository.requestRefresh();
        AirNoNetworkBand.nodeChanged();
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66 and 69): toxcore said our node's status, from its callback,
     * right after the app took it and before anything reads it.
     */
    static void own_node_said(final int tox_connection)
    {
        ReturnCheck.SHARED.ownNodeSaid(tox_connection);
        pause_meter.ownNode(tox_connection, SystemClock.elapsedRealtime());
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66 and 69): toxcore said a friend's link is
     * {@code tox_connection}, from its callback; {@code connection_before} is the link as the app last had it. From
     * none to TCP or UDP it is brought up (FileResume.friendCameBack).
     */
    static void friend_link_said(final int connection_before, final int tox_connection)
    {
        if (FileResume.friendCameBack(connection_before, tox_connection))
        {
            ReturnCheck.SHARED.friendLinkUp();
        }
        pause_meter.friendLink(tox_connection != TOX_CONNECTION_NONE.value, SystemClock.elapsedRealtime());
    }

    private void send_or_resend_pending_messages()
    {
        // KHANDAQ (power, task 10, P3): the passes read the database only while one of them can act
        // (OutboxPollGate). Their times move on either way, so each comes back at its usual distance.
        final boolean poll = outbox_gate.shouldPoll(System.currentTimeMillis(), outbox_sequence());

        if ((last_resend_pending_messages0_ms + (30 * 1000)) < System.currentTimeMillis())
        {
            last_resend_pending_messages0_ms = System.currentTimeMillis();
            if (poll)
            {
                resend_old_messages(null);
            }
        }

        if ((last_resend_pending_messages1_ms + (30 * 1000)) < System.currentTimeMillis())
        {
            last_resend_pending_messages1_ms = System.currentTimeMillis();
            if (poll)
            {
                resend_v3_messages(null);
            }
        }

        if ((last_resend_pending_messages2_ms + (30 * 1000)) < System.currentTimeMillis())
        {
            last_resend_pending_messages2_ms = System.currentTimeMillis();
            if (poll)
            {
                resend_v2_messages(false);
            }
        }

        if ((last_resend_pending_messages3_ms + (120 * 1000)) < System.currentTimeMillis())
        {
            last_resend_pending_messages3_ms = System.currentTimeMillis();
            if (poll)
            {
                resend_v2_messages(true);
            }
        }

        if ((last_resend_unsent_text_messages_ms + (15 * 1000)) < System.currentTimeMillis())
        {
            last_resend_unsent_text_messages_ms = System.currentTimeMillis();
            if (poll)
            {
                resend_unsent_text_messages();
            }
        }

        if ((last_delivery_watchdog_ms + MessageDeliveryWatchdog.WATCH_INTERVAL_MS) < System.currentTimeMillis())
        {
            last_delivery_watchdog_ms = System.currentTimeMillis();
            if (poll)
            {
                MessageDeliveryWatchdog.tick();
            }
        }

        if (poll && outbox_gate.shouldCheck(System.currentTimeMillis(), outbox_sequence()))
        {
            check_outbox();
        }
    }

    private void start_queued_filetransfers()
    {
        if ((last_start_queued_fts_ms + (4 * 1000)) < System.currentTimeMillis())
        {
            last_start_queued_fts_ms = System.currentTimeMillis();
            // KHANDAQ (power, task 10, P3): no SELECT while no outbox pass can act (OutboxPollGate).
            final boolean poll = outbox_gate.shouldPoll(System.currentTimeMillis(), outbox_sequence());
            // HelperGeneric.logI(TAG, "start_queued_outgoing_FTs ============================================");

            try
            {
                // KHANDAQ (0.2.56): a file whose copy for sending is still being written is no transfer yet, however
                // long ago it was sent: its copy queues it once complete (OutgoingFilePreparation).
                List<com.zoffcc.applications.sorm.Message> pending_ft = !poll ? null : orma.selectFromMessage().
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                        ft_outgoing_startedEq(false).
                        ft_outgoing_queuedEq(false).
                        ft_outgoing_preparingEq(false).
                        stateEq(TOX_FILE_CONTROL_PAUSE.value).
                        sent_timestampLt(System.currentTimeMillis() - 1500).
                        orderBySent_timestampAsc().
                        toList();

                if ((pending_ft != null) && (pending_ft.size() > 0))
                {
                    Iterator<com.zoffcc.applications.sorm.Message> pending_it = pending_ft.iterator();
                    while (pending_it.hasNext())
                    {
                        Message m_pending = (Message) pending_it.next();
                        set_message_queueing_from_id(m_pending.id, true);
                    }
                }

                List<com.zoffcc.applications.sorm.Message> m_v1 = !poll ? null : orma.selectFromMessage().
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                        ft_outgoing_queuedEq(true).
                        ft_outgoing_preparingEq(false).
                        stateNotEq(TOX_FILE_CONTROL_CANCEL.value).
                        orderBySent_timestampAsc().
                        toList();

                // HelperGeneric.logI(TAG, "start_queued_outgoing_FTs:000:" + m_v1);

                if ((m_v1 != null) && (m_v1.size() > 0))
                {
                    // HelperGeneric.logI(TAG, "start_queued_outgoing_FTs:001:" + m_v1.size());

                    final java.util.HashSet<String> started_pubkeys = new java.util.HashSet<>();
                    Iterator<com.zoffcc.applications.sorm.Message> ii = m_v1.iterator();
                    while (ii.hasNext())
                    {
                        Message m_resend_ft = (Message) ii.next();

                        if (started_pubkeys.contains(m_resend_ft.tox_friendpubkey))
                        {
                            continue;
                        }

                        if (HelperFiletransfer.has_active_outgoing_filetransfer_for_pubkey(m_resend_ft.tox_friendpubkey))
                        {
                            continue;
                        }

                        started_pubkeys.add(m_resend_ft.tox_friendpubkey);

                        if (m_resend_ft.sent_push < 1)
                        {
                            HelperFriend.wake_for_outgoing_file(m_resend_ft.tox_friendpubkey, m_resend_ft.id,
                                                                m_resend_ft.sent_timestamp);
                        }
                        HelperGeneric.logI(TAG, "start_ft:sent ping to push url");
                        if (is_friend_online_real(tox_friend_by_public_key__wrapper(m_resend_ft.tox_friendpubkey)) != 0)
                        {
                            start_outgoing_ft(m_resend_ft);
                        }
                    }
                }
            }
            catch (Exception ignored)
            {
            }

            // KHANDAQ (0.2.56): our group files that wait for a member go once their group has one. Nothing else
            // brought them back: a member's arrival and the group's connection only ever retried incoming files.
            try
            {
                NgcGroupFileTransfer.resumeWaitingSends();
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "resumeWaitingSends:EE:" + e.getMessage());
            }
        }
    }

    // KHANDAQ (power, task 10, P3): whether the outbox passes read the database (OutboxPollGate).
    static final OutboxPollGate outbox_gate = new OutboxPollGate();

    static long outbox_sequence()
    {
        return outbox_gate.sequence(com.zoffcc.applications.sorm.OrmaDatabase.message_writes.get());
    }

    /**
     * KHANDAQ (power, task 10, P3): whether any outbox pass can act, read with the conditions of the passes
     * (OutboxPollGate.judge). On the tox thread, after the passes; a failure keeps them on.
     */
    private static void check_outbox()
    {
        final long now = System.currentTimeMillis();
        final long before = outbox_sequence();
        try
        {
            final Map<String, Boolean> online = new java.util.HashMap<>();
            final List<OutboxPollGate.TextRow> texts = new ArrayList<>();
            // KHANDAQ (ANR, 16.12.2026): our texts without a receipt, by index_transit_on_Message (schema 10256), not
            // by the index of TRIFA_MESSAGE_TYPE, which holds nearly every row of Message.
            for (final com.zoffcc.applications.sorm.Message m : orma.selectFromMessage().
                    directionInTransitEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    readEq(false).
                    toList())
            {
                texts.add(new OutboxPollGate.TextRow(outbox_friend_online(online, m.tox_friendpubkey),
                                                     m.sent_timestamp));
            }
            final List<OutboxPollGate.FileRow> files = new ArrayList<>();
            for (final com.zoffcc.applications.sorm.Message m : orma.selectFromMessage().
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    ft_outgoing_startedEq(false).
                    ft_outgoing_queuedEq(false).
                    ft_outgoing_preparingEq(false).
                    stateEq(TOX_FILE_CONTROL_PAUSE.value).
                    toList())
            {
                files.add(new OutboxPollGate.FileRow(outbox_friend_online(online, m.tox_friendpubkey), false,
                                                     m.sent_push, m.sent_timestamp));
            }
            for (final com.zoffcc.applications.sorm.Message m : orma.selectFromMessage().
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    ft_outgoing_queuedEq(true).
                    ft_outgoing_preparingEq(false).
                    stateNotEq(TOX_FILE_CONTROL_CANCEL.value).
                    toList())
            {
                files.add(new OutboxPollGate.FileRow(outbox_friend_online(online, m.tox_friendpubkey), true,
                                                     m.sent_push, m.sent_timestamp));
            }
            // KHANDAQ (NOT-03): the wakes of texts are WakeService's, on its own clock; no pass here waits for one.
            final OutboxPollGate.Verdict verdict = OutboxPollGate.judge(now, texts, files,
                                                                        HelperGroup.outbox_group_work_pending());
            outbox_gate.checked(now, before, outbox_sequence(), verdict);
        }
        catch (Exception e)
        {
            outbox_gate.checkFailed();
            HelperGeneric.logI(TAG, "check_outbox:EE:" + e.getMessage());
        }
    }

    /** As the passes ask: online directly, or (msgV2) through a relay. Once per friend and check. */
    private static boolean outbox_friend_online(final Map<String, Boolean> online, final String friend_pubkey)
    {
        Boolean known = online.get(friend_pubkey);
        if (known == null)
        {
            final long fn = tox_friend_by_public_key__wrapper(friend_pubkey);
            known = (is_friend_online_real(fn) != 0) || (is_friend_online(fn) != 0);
            online.put(friend_pubkey, known);
        }
        return known;
    }

    // KHANDAQ (RU 2026-11, docs/NETWORK.md rule 4): the offline interval with ±30 % jitter, drawn again each time.
    private static long offline_bootstrap_interval_ms = TOX_BOOTSTRAP_AGAIN_AFTER_OFFLINE_MILLIS;

    private void check_if_need_bootstrap_again()
    {
        // KHANDAQ (RU 2026-11, C5): whether this internet still lets the node through (RestrictedNetworkMode). Not
        // through a proxy: then the proxy is what lets it through or not, and the Network screen says how it answers.
        final long now_ms = SystemClock.elapsedRealtime();
        final boolean network = HAVE_INTERNET_CONNECTIVITY && !NetworkConnectivityMonitor.defaultNetworkLost()
                                && !bootstrap_through_proxy();
        if (RestrictedNetworkMode.MODE.update(network, global_self_connection_status != TOX_CONNECTION_NONE.value,
                                              now_ms))
        {
            NetworkDiagnosticsLog.log("restricted", RestrictedNetworkMode.MODE.summary(now_ms));
            AirRepository.requestRefresh();
        }
        if (RestrictedNetworkMode.MODE.slow(now_ms))
        {
            // A pass every 2 to 5 minutes, the fast set only, instead of the offline timer's 15 s below.
            if (RestrictedNetworkMode.MODE.slowPassDue(now_ms))
            {
                bootstrap_me(true);
            }
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            if (HAVE_INTERNET_CONNECTIVITY)
            {
                if (global_self_last_went_offline_timestamp != -1)
                {
                    if (global_self_last_went_offline_timestamp + offline_bootstrap_interval_ms <
                        System.currentTimeMillis())
                    {
                        HelperGeneric.logI(TAG, "offline and we have internet connectivity --> bootstrap again ...");
                        global_self_last_went_offline_timestamp = System.currentTimeMillis();
                        offline_bootstrap_interval_ms = BootstrapPlanner.jitter(TOX_BOOTSTRAP_AGAIN_AFTER_OFFLINE_MILLIS,
                                                                                Math.random());

                        bootstrapping = true;
                        HelperGeneric.logI(TAG, "bootrapping:set to true[2]");
                        try
                        {
                            tox_notification_change(context_s, nmn2, TOX_CONNECTION_NONE.value, "");
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        ReconnectBackoffCoordinator.get().scheduleReconnect(
                                ReconnectBackoffCoordinator.Reason.OFFLINE_PERIODIC, false);

                        check_if_still_bootstrapping();
                    }
                }
            }
        }
    }

    void start_me()
    {
        HelperGeneric.logI(TAG, "start_me");
        notification2 = tox_notification_setup(this, nmn2);
        int type = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        }
        try
        {
            ServiceCompat.startForeground(this,
                                          HelperToxNotification.ONGOING_NOTIFICATION_ID,
                                          notification2,
                                          type);
            in_foreground = true;
        }
        catch (RuntimeException e)
        {
            // KHANDAQ (SYS-03, section 7, commit 8): Android 12 and later may refuse the foreground to an app in the
            // background (ForegroundServiceStartNotAllowedException), 14 and later a type it does not allow. A start by
            // itself then ends as one that brought no Tox (ToxStart.alone); before, the exception ended the process.
            HelperGeneric.logI(TAG, "start_me:EE:" + e.getClass().getSimpleName());
        }
    }

    /** Whether the system took the service into the foreground (start_me). */
    private boolean in_foreground = false;

    /** KHANDAQ (RU 2026-11, C5): the app came to the front; restricted-network passes go at full speed again. */
    static void on_app_foreground()
    {
        resume_full_speed(RestrictedNetworkMode.Resume.FOREGROUND);
        HelperGroup.reset_group_dht_nudge_backoff(); // KHANDAQ (power, task 10, P4)
    }

    /** KHANDAQ (RU 2026-11, C5): a push woke the app; restricted-network passes go at full speed again. */
    static void on_push_wake()
    {
        PowerSignals.wake(IteratePacer.Wake.PUSH); // KHANDAQ (power, task 10, P1)
        resume_full_speed(RestrictedNetworkMode.Resume.PUSH_WAKE);
    }

    private static void resume_full_speed(final RestrictedNetworkMode.Resume why)
    {
        final long now_ms = SystemClock.elapsedRealtime();
        final boolean was_slow = RestrictedNetworkMode.MODE.resume(why, now_ms);
        // docs/NETWORK.md rule 13: while the node is offline, whatever the pace was, a pass now with the backoff from
        // its first step. The rests and failed passes are cleared at most once per 5 minutes (BootstrapPlanner.wake):
        // while a message waits, wakes come every 15 to 25 s.
        if (is_tox_started && global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            final boolean started_over = bootstrap_planner.wake(now_ms);
            NetworkDiagnosticsLog.log("resume", why.name() + " was_slow=" + was_slow + " started_over=" + started_over);
            ReconnectBackoffCoordinator.get().scheduleReconnect(ReconnectBackoffCoordinator.Reason.BACKGROUND_WAKE,
                                                                true);
        }
    }

    static void on_network_changed()
    {
        ReconnectBackoffCoordinator.get().scheduleReconnect(ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE, true);
    }

    /** User-initiated or UI-triggered reconnect (bootstrap burst + pending flush). */
    static void requestManualReconnect()
    {
        NetworkDiagnosticsLog.log("reconnect_manual", "requested");
        PowerSignals.wake(IteratePacer.Wake.USER); // KHANDAQ (power, task 10, P1)
        ReconnectBackoffCoordinator.get().scheduleReconnect(ReconnectBackoffCoordinator.Reason.MANUAL, true);
    }

    static void on_network_reconnect_attempt(final ReconnectBackoffCoordinator.Reason reason, final int attempt)
    {
        if (orma == null || !is_tox_started)
        {
            NetworkDiagnosticsLog.log("reconnect_skip", "tox not ready reason=" + reason);
            return;
        }
        append_logger_msg(TAG + "::on_network_reconnect_attempt reason=" + reason + " attempt=" + attempt);
        NetworkDiagnosticsLog.log("reconnect_attempt", reason + " attempt=" + attempt);
        ConnectionQualityMonitor.get().onBootstrapStarted();
        // KHANDAQ (RU 2026-11): the offline timer starts again from this attempt. It was set 15 s back, so
        // check_if_need_bootstrap_again() asked for one more attempt right after every attempt.
        global_self_last_went_offline_timestamp = System.currentTimeMillis();
        if (attempt == 0 && (reason == ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE
                             || reason == ReconnectBackoffCoordinator.Reason.MANUAL))
        {
            // Another network, or the user asked: relays that failed before get their chance again at once (rule 13).
            // On another network the handshakes begun on the old one leave the budget to it, and every name is looked
            // up again (rule 8).
            final long now_ms = SystemClock.elapsedRealtime();
            bootstrap_planner.startOver(now_ms, reason == ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE);
            if (reason == ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE)
            {
                bootstrap_hosts.forget();
                own_nodes_watch.forget();
            }
            // C5: and restricted-network passes go at full speed; another network gets its own 3 minutes.
            RestrictedNetworkMode.MODE.resume(reason == ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE
                                              ? RestrictedNetworkMode.Resume.NETWORK_CHANGE
                                              : RestrictedNetworkMode.Resume.MANUAL, now_ms);
            // KHANDAQ (power, task 10, P4): and the DHT nudges of public groups start over at 20 s.
            HelperGroup.reset_group_dht_nudge_backoff();
        }
        bootstrap_me(reason == ReconnectBackoffCoordinator.Reason.NETWORK_CHANGE || attempt == 0);
        wakeup_tox_thread();
    }

    // KHANDAQ (RU 2026-11): bootstrap by the contract in docs/NETWORK.md, "Bootstrap list, tiers and the fast set".
    // BootstrapPlanner decides what each pass hands to toxcore; bootstrap_pass() feeds it and makes the calls. Each
    // time it starts over, toxcore forgets the stalls of the relays (wave 2, C2, rule 19).
    static final BootstrapPlanner bootstrap_planner = new BootstrapPlanner(TrifaToxService::forget_tcp_relay_stalls);
    // C10: the nodes of the last pass, for the tiers of the relays in "Copy diagnostics" (NetworkDiagnosticsReport).
    static volatile List<BootstrapPlanner.Node> last_bootstrap_nodes = Collections.emptyList();
    // Rule 8: a node given by name is looked up on this thread, never on the tox thread.
    private static final BootstrapHostResolver bootstrap_hosts = new BootstrapHostResolver(
            Executors.newSingleThreadExecutor(r -> {
                final Thread t = new Thread(r, "bootstrap-dns");
                t.setDaemon(true);
                return t;
            }));
    // KHANDAQ (task 45, docs/NETWORK.md rule 58): what the passes and toxcore's relay report saw of the person's own
    // nodes, for the states under them.
    static final OwnBootstrapPass.Watch own_nodes_watch = new OwnBootstrapPass.Watch();

    /**
     * KHANDAQ (RU 2026-11, rule 9): the fast set alone, for a caller that wants the network now without a pass of
     * its own (a group join). It replaces the fixed bursts KHANDAQ_BURST_UDP and KHANDAQ_BURST_TCP; the caps and
     * rests of BootstrapPlanner apply to it as to any pass.
     */
    static void bootstrap_fast_set()
    {
        tox_thread_tasks.run("bootstrap_fast_set:bg", () -> {
            synchronized (bootstrapListsLock)
            {
                bootstrap_pass(true);
            }
        });
    }

    /**
     * One pass: UDP bootstrap, then the relays to add, as BootstrapPlanner says. The caller holds bootstrapListsLock.
     * Every address here is an IP literal, so no call waits for DNS, on whichever thread it runs. On a restricted
     * network (C5) a pass runs every 2 to 5 minutes only, with the fast set.
     */
    private static void bootstrap_pass(final boolean fast_only_asked)
    {
        // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, no pass, whoever asks: the start, a network change, a
        // wake, a group join, the offline re-bootstrap.
        if (NetworkHold.held())
        {
            return;
        }
        final long started_ms = SystemClock.elapsedRealtime();
        final RestrictedNetworkMode.Pace pace = RestrictedNetworkMode.MODE.pace(started_ms, Math.random());
        if (pace == RestrictedNetworkMode.Pace.WAIT)
        {
            NetworkDiagnosticsLog.log("bootstrap_pass", "restricted: waits for the slow pace");
            return;
        }
        final boolean fast_only = fast_only_asked || pace == RestrictedNetworkMode.Pace.SLOW;
        final long started_wall_ms = System.currentTimeMillis();
        final List<BootstrapPlanner.Node> nodes = bootstrap_nodes(started_ms);
        last_bootstrap_nodes = nodes;
        // Rules 10 and 11 ask whether the node itself is online; a connected relay alone proves nothing, and the
        // restricted-network clock restarts only when the node connects (rule 14, check_if_need_bootstrap_again).
        final boolean online = global_self_connection_status != TOX_CONNECTION_NONE.value;
        // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 16 and 17): offline, every pass, a slow one of the restricted mode
        // too, first has toxcore drop the relays that keep stalling, and only then reads the report: what toxcore
        // dropped is gone from it, and the pass is planned with those of the list resting.
        final TcpRelayStalls.Dropped dropped = tcp_relay_stalls.drop(online, nodes, own_node_keys(), started_ms);
        String report = null;
        try
        {
            report = MainActivity.tox_get_all_tcp_relays();
        }
        catch (Throwable t)
        {
            HelperGeneric.logI(TAG, "bootstrap_pass:relays:EE:" + t.getMessage());
        }
        final BootstrapPlanner.Pass pass = bootstrap_planner.plan(nodes, report, started_ms, fast_only,
                                                                  !direct_connections_only(), online);
        own_nodes_saw(report, pass.relays, started_ms);
        int udp_ok = 0;
        for (final BootstrapPlanner.Endpoint e : pass.udp)
        {
            try
            {
                if (bootstrap_single_wrapper(e.host, e.port, e.key) == 0)
                {
                    udp_ok++;
                }
            }
            catch (Exception ex)
            {
                HelperGeneric.logI(TAG, "bootstrap_pass:udp:EE:" + ex.getMessage());
            }
        }
        for (final BootstrapPlanner.Endpoint e : pass.relays)
        {
            try
            {
                HelperGeneric.add_tcp_relay_single_wrapper(e.host, e.port, e.key);
            }
            catch (Exception ex)
            {
                HelperGeneric.logI(TAG, "bootstrap_pass:tcp:EE:" + ex.getMessage());
            }
        }
        final long took_ms = SystemClock.elapsedRealtime() - started_ms;
        final NetworkDiagnosticsReport.Pass record =
                new NetworkDiagnosticsReport.Pass(started_wall_ms, fast_only, took_ms, udp_ok, pass.udp.size(),
                                                  pass.relays.size(), pass.connected, pass.settling, pass.resting,
                                                  dropped.count, dropped.keys);
        // A dropped relay goes by the first 8 digits of its key, as the logs name keys, and no address.
        NetworkDiagnosticsLog.log("bootstrap_pass",
                                  (fast_only ? "fast" : "full") + " udp=" + udp_ok + "/" + pass.udp.size() + " relays=" +
                                  BootstrapPlanner.describe(pass.relays, nodes) + " connected=" + pass.connected +
                                  " settling=" + pass.settling + " resting=" + pass.resting + " ms=" + took_ms +
                                  NetworkDiagnosticsReport.droppedOf(record));
        NetworkDiagnosticsReport.recordPass(record);
    }

    /**
     * The nodes of a pass: the person's own, then the two tables; a name stands for its addresses once looked up.
     * KHANDAQ (task 45, docs/NETWORK.md rules 54 and 56): the person's nodes are read anew for every pass; under Only
     * my nodes no row of the tables is even read, and the built-in list, its fast set and rule 9's fallback stay out.
     */
    private static List<BootstrapPlanner.Node> bootstrap_nodes(final long now_ms)
    {
        final BootstrapHostResolver.Lookup lookup = bootstrap_lookup();
        final List<OwnBootstrapNodes.Node> own;
        final boolean only_mine;
        try
        {
            final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context_s);
            own = OwnBootstrapNodesStore.nodes(settings);
            only_mine = OwnBootstrapNodesStore.onlyMine(settings);
        }
        catch (Exception e)
        {
            // Whether Only my nodes is on cannot be told: this pass takes no node rather than the built-in ones.
            NetworkDiagnosticsLog.log("bootstrap_pass", "own nodes unreadable: " + e.getClass().getSimpleName());
            return Collections.emptyList();
        }
        final List<BootstrapPlanner.Row> udp = only_mine ? Collections.<BootstrapPlanner.Row>emptyList()
                                                         : bootstrap_rows(BootstrapNodeEntryDB.rows_from_db(true),
                                                                          lookup, now_ms);
        final List<BootstrapPlanner.Row> tcp = only_mine ? Collections.<BootstrapPlanner.Row>emptyList()
                                                         : bootstrap_rows(BootstrapNodeEntryDB.rows_from_db(false),
                                                                          lookup, now_ms);
        return OwnBootstrapPass.nodes(BootstrapNodeEntryDB.DEFAULT_NODE_INFO, BootstrapNodeEntryDB.FAST_NODES, udp, tcp,
                                      own, only_mine, own_nodes_network(),
                                      name -> bootstrap_hosts.addresses(name, lookup, now_ms), bootstrap_ip());
    }

    private static List<BootstrapPlanner.Row> bootstrap_rows(
            final List<com.zoffcc.applications.sorm.BootstrapNodeEntryDB> db_rows,
            final BootstrapHostResolver.Lookup lookup, final long now_ms)
    {
        final List<BootstrapPlanner.Row> out = new ArrayList<>();
        for (final com.zoffcc.applications.sorm.BootstrapNodeEntryDB r : db_rows)
        {
            if (r != null && r.key_hex != null)
            {
                for (final String ip : bootstrap_hosts.addresses(r.ip, lookup, now_ms))
                {
                    out.add(new BootstrapPlanner.Row(ip, r.port, r.key_hex));
                }
            }
        }
        return out;
    }

    /** KHANDAQ (task 45, rule 56): the network this run of Tox has, as a pass treats the person's own nodes. */
    static OwnBootstrapPass.Network own_nodes_network()
    {
        final OwnBootstrapNodes.Proxy proxy;
        if (MainActivity.PREF__own_proxy != null || NetworkHold.held())
        {
            proxy = OwnBootstrapNodes.Proxy.OWN;
        }
        else if (PREF__orbot_enabled)
        {
            proxy = OwnBootstrapNodes.Proxy.TOR;
        }
        else
        {
            proxy = OwnBootstrapNodes.Proxy.NONE;
        }
        return new OwnBootstrapPass.Network(MainActivity.PREF__udp_enabled == 1, PREF__ipv6_enabled, proxy,
                                            direct_connections_only());
    }

    /** The person's own nodes; empty when the preferences cannot be read. */
    private static List<OwnBootstrapNodes.Node> own_nodes()
    {
        try
        {
            return OwnBootstrapNodesStore.nodes(PreferenceManager.getDefaultSharedPreferences(context_s));
        }
        catch (Exception e)
        {
            return Collections.emptyList();
        }
    }

    /** Rule 59: the keys of the person's own nodes, for what a pass says of the relays toxcore dropped. */
    private static Set<String> own_node_keys()
    {
        final Set<String> out = new HashSet<>();
        for (final OwnBootstrapNodes.Node n : own_nodes())
        {
            out.add(n.key);
        }
        return out;
    }

    /** Each own node's relay endpoints, its name as found so far; no name is looked up for this. */
    private static Map<String, List<String>> own_relay_endpoints(final List<OwnBootstrapNodes.Node> own)
    {
        return OwnBootstrapPass.relayEndpoints(own, bootstrap_hosts::known);
    }

    /** Rule 58: the relay report a pass read, and the relays it took, for the states of the person's own nodes. */
    private static void own_nodes_saw(final String report, final List<BootstrapPlanner.Endpoint> relays,
                                      final long now_ms)
    {
        final List<OwnBootstrapNodes.Node> own = own_nodes();
        final Map<String, List<String>> endpoints = own_relay_endpoints(own);
        own_nodes_watch.report(endpoints, BootstrapPlanner.parseConnected(report), now_ms);
        own_nodes_watch.took(endpoints, relays, now_ms);
    }

    /**
     * KHANDAQ (task 45, rule 58): for a screen that shows the states of the person's own nodes, toxcore's relay report
     * read again, on the tox thread as a pass reads it (rule 20); from any thread, and nothing waits for it.
     */
    static void own_nodes_look()
    {
        tox_thread_tasks.run("own_nodes_look", () -> {
            String report = null;
            try
            {
                report = MainActivity.tox_get_all_tcp_relays();
            }
            catch (Throwable t)
            {
                return;
            }
            own_nodes_watch.report(own_relay_endpoints(own_nodes()), BootstrapPlanner.parseConnected(report),
                                   SystemClock.elapsedRealtime());
        });
    }

    /** KHANDAQ (task 45, rule 58): the state of each of {@code nodes}, in their order, as the passes saw them. */
    static List<OwnBootstrapNodes.State> own_node_states(final List<OwnBootstrapNodes.Node> nodes)
    {
        final OwnBootstrapPass.Network network = own_nodes_network();
        final List<OwnBootstrapNodes.State> out = new ArrayList<>();
        for (final OwnBootstrapNodes.Node n : nodes)
        {
            final OwnBootstrapNodes.Lookup lookup = n.kind == OwnBootstrapNodes.Kind.NAME
                                                    ? bootstrap_hosts.lookupOf(n.address)
                                                    : OwnBootstrapNodes.Lookup.FOUND;
            out.add(OwnBootstrapNodes.stateOf(network.useOf(n), n.kind, lookup, own_nodes_watch.connected(n),
                                              own_nodes_watch.unanswered(n)));
        }
        return out;
    }

    /** KHANDAQ (task 45, rule 58): the line of none answering is due: Only my nodes, offline, and every node silent. */
    static boolean own_nodes_none_answer(final boolean only_mine, final List<OwnBootstrapNodes.State> states)
    {
        return OwnBootstrapNodes.noneAnswers(only_mine, global_self_connection_status != TOX_CONNECTION_NONE.value,
                                             states);
    }

    /**
     * KHANDAQ (task 45, rule 59): every address of the person's own nodes the network log could print: each address,
     * each name and what it was found to stand for.
     */
    static List<String> own_node_addresses()
    {
        final List<String> out = new ArrayList<>();
        for (final OwnBootstrapNodes.Node n : own_nodes())
        {
            out.add(n.address);
            out.addAll(OwnBootstrapPass.addresses(n, true, bootstrap_hosts::known));
        }
        return out;
    }

    /**
     * How a node given by name is looked up now: by the system resolver, or through Tor when Orbot is on, so that the
     * name does not leave by plain DNS. Through the user's own proxy not at all (C7): toxcore cannot have that proxy
     * look a name up, and plain DNS would go past it.
     */
    private static BootstrapHostResolver.Lookup bootstrap_lookup()
    {
        if (MainActivity.PREF__own_proxy != null)
        {
            return null;
        }
        if (PREF__orbot_enabled)
        {
            return host -> {
                final String ip = TorHelper.TorResolve(host);
                return ip == null ? Collections.<String>emptyList() : Collections.singletonList(ip);
            };
        }
        return host -> {
            final List<String> out = new ArrayList<>();
            for (final InetAddress a : InetAddress.getAllByName(host))
            {
                out.add(a.getHostAddress());
            }
            return out;
        };
    }

    /**
     * The address families a pass hands toxcore (rule 7); no IPv6 while PREF__ipv6_enabled is off. Through a proxy,
     * whatever the network (an IPv6-only one too), IPv4 for every node that has it and IPv6 only for one without: the
     * proxy reaches the nodes, and may well have no IPv6. Without one, IPv6 when the network has it: an address
     * toxcore cannot even connect to would cost its relay a pass; and IPv6 first for every node when the network has
     * no IPv4 route.
     */
    private static BootstrapPlanner.Ip bootstrap_ip()
    {
        if (!PREF__ipv6_enabled)
        {
            return BootstrapPlanner.Ip.V4;
        }
        if (bootstrap_through_proxy())
        {
            return BootstrapPlanner.Ip.PROXY;
        }
        if (!NetworkConnectivityMonitor.globalIpv6())
        {
            return BootstrapPlanner.Ip.V4;
        }
        return NetworkConnectivityMonitor.ipv6Only() ? BootstrapPlanner.Ip.V6_ONLY : BootstrapPlanner.Ip.DUAL;
    }

    /**
     * Tox talks through a proxy: Orbot's, or the user's own (C7); or holds its network for an own proxy that cannot be
     * used (NET-02), which counts as one: no UDP.
     */
    static boolean bootstrap_through_proxy()
    {
        return PREF__orbot_enabled || (MainActivity.PREF__own_proxy != null) || NetworkHold.held();
    }

    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 48): toxcore's loop, unless this run of Tox holds its network: its first
     * turn would connect to the relays the profile saved, past the proxy that cannot be used, and a group's turn to
     * the relays of its saved members. Every tox_iterate of the app goes through here. KHANDAQ (Android NET-09, rules
     * 66, 67, 69 and 70): right before it, the pause of the loop since the last one ends (LoopPause), and a return to
     * the screen starts its check (ScreenReturn); right after it, the end of this one is kept, whether it threw or not,
     * and what toxcore says from then on is new to the check of a pause that ended with the screen on.
     */
    static void tox_iterate_unless_held()
    {
        if (NetworkHold.held())
        {
            return;
        }
        final long paused_ms = loop_pause.ends(LoopPause.Kind.LOOP, tox_session_number.get(),
                                               SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(),
                                               System.currentTimeMillis());
        final ScreenReturn.Check check = screen_return.before(paused_ms, tox_session_number.get(),
                                                              SystemClock.elapsedRealtime());
        if (check != ScreenReturn.Check.NONE)
        {
            screen_return_starts(check == ScreenReturn.Check.AFTER_THE_END);
        }
        try
        {
            MainActivity.tox_iterate();
        }
        finally
        {
            loop_pause.iterated(tox_session_number.get(), SystemClock.elapsedRealtime(), SystemClock.uptimeMillis());
            if (check == ScreenReturn.Check.AT_THE_END)
            {
                ReturnCheck.SHARED.socketsRead();
            }
        }
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rules 67 and 69): a return to the screen from a pause of the loop
     * (ScreenReturn), on the tox thread right before a tox_iterate, checked as the return of battery saving with the
     * screen on is: for 15 s the passes plan as offline, and the check of the return starts with toxcore's status of
     * our node. While toxcore says it is online, what reads our node reads it again, and the pass of the return goes at
     * once; offline, the passes go by their backoff, as before (rules 13 and 41). {@code sockets_read}: the screen came
     * on after the end of the pause, so the loop has read the sockets since, and what toxcore says from now on is new.
     */
    private static void screen_return_starts(final boolean sockets_read)
    {
        final long back_ms = SystemClock.elapsedRealtime();
        final int status = tox_self_get_connection_status();
        final boolean online = status != TOX_CONNECTION_NONE.value;
        bootstrap_planner.doubtConnectedRelays(back_ms);
        ReturnCheck.SHARED.returned(online, back_ms);
        if (sockets_read)
        {
            ReturnCheck.SHARED.socketsRead();
        }
        NetworkDiagnosticsLog.log("screen_return", "screen=" + (sockets_read ? "came_on" : "on") + " status="
                                                   + NetworkDiagnosticsReport.connectionName(status));
        if (online)
        {
            own_node_shown_changed();
            bootstrap_me(true);
        }
    }

    /**
     * KHANDAQ (Android NET-09, docs/NETWORK.md rules 66, 67 and 70): the return of battery saving ends the pause of its
     * sleep before the friends and our node are read from toxcore again: how long it was in ms, -1 for none, as while
     * this run of Tox holds its network.
     */
    static long end_battery_saving_pause()
    {
        if (NetworkHold.held())
        {
            return -1L;
        }
        return loop_pause.ends(LoopPause.Kind.BATTERY, tox_session_number.get(), SystemClock.elapsedRealtime(),
                               SystemClock.uptimeMillis(), System.currentTimeMillis());
    }

    /**
     * KHANDAQ (NET-03, batch 0.2.112): UDP as the core takes it (create_tox in jni-c-toxcore.c): Use UDP on, and no
     * proxy, which carries TCP alone.
     */
    static boolean udp_in_effect()
    {
        return NetworkDefaults.udp(MainActivity.PREF__udp_enabled == 1, bootstrap_through_proxy());
    }

    /**
     * "Direct connections only" in effect: on, and UDP in effect, so no proxy. A proxy carries relay connections only
     * (toxcore sends no UDP through it), so with both Tox could reach nothing; Settings lets only one of them on, and a
     * pair saved before that keeps the proxy. With Use UDP off the same: no direct path is left (NET-03).
     */
    static boolean direct_connections_only()
    {
        return NetworkDefaults.directOnly(PREF__force_udp_only, udp_in_effect());
    }

    // KHANDAQ: bootstrap runs the native bootstrap (and once resolved node hostnames with BLOCKING
    // getaddrinfo) — it must NEVER run on the UI thread. Several callers reach here from a main-thread
    // Handler (ReconnectBackoffCoordinator, group-foreground nudge, network-change), which froze the
    // app >5s and ANR'd it, especially on flaky networks where reconnect fires often. Centralize the
    // guard here so EVERY caller is protected: on the main thread, hand the work to a dedicated
    // single-thread executor.
    private static final java.util.concurrent.ExecutorService bootstrap_executor =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    // KHANDAQ (wave 2, docs/NETWORK.md rule 20): and a pass runs on the tox thread while that thread owns a live tox
    // instance. Run on bootstrap_executor or on a group thread, a pass called tox_get_all_tcp_relays, tox_bootstrap and
    // tox_add_tcp_relay beside the tox_iterate of the tox thread: each call waited for toxcore's lock, and could come
    // in while a callback of that tox_iterate had let it go, the drop of a stalled relay too. From another thread a
    // pass now waits in this queue for the next tox_iterate of the tox thread, and its caller goes on; on the tox
    // thread it runs at once. Before the first session starts, a pass runs as before: at once on the caller's thread,
    // on bootstrap_executor from the main thread. KHANDAQ (task 48): once a session has ended, until the next starts,
    // a pass is dropped with a line in the log, as is one the tox thread left queued when its loop died: it never
    // runs in the session after its own. A bootstrap pass is made again by the start of the next session
    // (bootstrap_me(true)), the look at the own nodes by the screen, and a forget of the stalls by the first drop of the
    // next session (TcpRelayStalls). The rate limits (the minimum interval, the planner's caps, the restricted-network
    // pace) are applied when the pass runs, as before.
    static final ToxThreadTasks tox_thread_tasks = new ToxThreadTasks(
            () -> Looper.myLooper() == Looper.getMainLooper(), bootstrap_executor, TrifaToxService::wakeup_tox_thread,
            (what, t) -> HelperGeneric.logI(TAG, what + ":EE:" + t.getMessage()),
            what -> HelperGeneric.logI(TAG, what + ":dropped, its tox session has ended"));

    // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 16 to 20): toxcore's calls on the relays that stall, the natives of
    // MainActivity behind the load check of TcpRelayStalls. An offline pass makes the drop, on the tox thread as every
    // pass; a start over of bootstrap_planner has the forget made there too, through tox_thread_tasks.
    static final TcpRelayStalls tcp_relay_stalls = new TcpRelayStalls(bootstrap_planner, new TcpRelayStalls.Natives()
    {
        @Override
        public long drop(final ByteBuffer droppedKeys)
        {
            return MainActivity.tox_khandaq_drop_stalled_tcp_relays(droppedKeys);
        }

        @Override
        public void forget()
        {
            MainActivity.tox_khandaq_forget_tcp_relay_stalls();
        }
    }, tox_thread_tasks, what -> NetworkDiagnosticsLog.log("tcp_relay_stalls", what));

    /** KHANDAQ (wave 2, C2, docs/NETWORK.md rule 19): bootstrap_planner started over. */
    private static void forget_tcp_relay_stalls()
    {
        tcp_relay_stalls.forgetSoon();
    }

    // KHANDAQ (Android NET-09, docs/NETWORK.md rule 66): the pauses of the loop of more than 30 s, for diagnostics.
    static final PauseMeter pause_meter = new PauseMeter();
    // KHANDAQ (Android NET-09, rules 66, 67 and 70): toxcore's calls at the end of a pause of the loop, on the tox
    // thread: the drop of the quiet links behind the load check of LoopPause, the forget of the stalls as a start over
    // of the passes has it made, and our node's status.
    static final LoopPause loop_pause = new LoopPause(new LoopPause.Natives()
    {
        @Override
        public long dropQuietFriendLinks()
        {
            return MainActivity.tox_khandaq_drop_quiet_friend_links();
        }

        @Override
        public void forgetRelayStalls()
        {
            tcp_relay_stalls.forgetSoon();
        }

        @Override
        public int selfConnection()
        {
            return MainActivity.tox_self_get_connection_status();
        }
    }, pause_meter, what -> NetworkDiagnosticsLog.log("loop_pause", what));
    // KHANDAQ (Android NET-09, rules 67 and 69): which pause of the loop is a return to the screen, on the tox thread,
    // by the screen as the pacer of the loop last heard it.
    static final ScreenReturn screen_return = new ScreenReturn(() -> PowerSignals.pacer.isScreenOn());

    static void bootstrap_me(boolean force)
    {
        tox_thread_tasks.run("bootstrap_me:bg", () -> bootstrap_me__run(force));
    }

    private static void bootstrap_me__run(boolean force)
    {
        append_logger_msg(TAG + "::" + "calling bootstrap_me()");
        if (force)
        {
            global_last_bootstrap_ts = System.currentTimeMillis();
            append_logger_msg(TAG + "::" + "calling bootstrap_me__real() [force]");
            bootstrap_me__real();
            return;
        }

        if (global_last_bootstrap_ts > -1)
        {
            if ((global_last_bootstrap_ts + (TOX_BOOTSTRAP_MIN_INTERVAL_SECS * 1000)) <= System.currentTimeMillis())
            {
                final long dt = System.currentTimeMillis() - global_last_bootstrap_ts;
                append_logger_msg(TAG + "::" + "calling bootstrap_me__real() [delta time s: " + (dt / 1000) + " (min s: " + TOX_BOOTSTRAP_MIN_INTERVAL_SECS + " )]");
                global_last_bootstrap_ts = System.currentTimeMillis();
                bootstrap_me__real();
            }
        }
        else
        {
            global_last_bootstrap_ts = System.currentTimeMillis();
            append_logger_msg(TAG + "::" + "calling bootstrap_me__real() [startup]");
            bootstrap_me__real();
        }
    }

    static void bootstrap_me__real()
    {
        synchronized (bootstrapListsLock)
        {
            bootstrap_me__real_locked();
        }
    }

    static void bootstrap_me__real_locked()
    {
        HelperGeneric.logI(TAG, "bootstrap_me");
        bootstrap_pass(false);
    }

    // KHANDAQ (NOT-03, docs/WAKE.md section 3, 15.12.2026): the wakes of a text that waits go by WakeService (WakePlan's
    // slots per contact, kept in memory, W9), not by a pass here with a schedule per message in sent_push. A file row
    // written with this sent_push is kept out of the file pass's one wake (an album's items after its first). Text
    // rows still get it (a caption, a part but the last), but nothing reads sent_push of a text any more.
    static final int PUSH_WAKE_MAX_ATTEMPTS = 10;

    static void resend_v3_messages(final String friend_pubkey)
    {
        // loop through "old msg version" msgV3 1-on-1 text messages that have "resend_count < MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION" --------------
        // KHANDAQ (fix/android-refused-resend, 20.12.2026): only texts toxcore has not taken (message_id < 0). Those it
        // took are the delivery watchdog's: it sends them again each tick once their receipt is due, and gives a
        // person who comes back one pass with a new budget. This pass sent them too, every 30 s and from their
        // first second, and spent one of their attempts between two ticks (two a tick in the logs of 20.12).
        try
        {
            int max_resend_count_per_iteration = 20;

            if (friend_pubkey != null)
            {
                max_resend_count_per_iteration = 20;
            }

            int cur_resend_count_per_iteration = 0;

            List<com.zoffcc.applications.sorm.Message> m_v1 = null;
            if (friend_pubkey != null)
            {
                m_v1 = orma.selectFromMessage().
                        directionEq(1).
                        msg_versionEq(0).
                        tox_friendpubkeyEq(friend_pubkey).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        resend_countLt(MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION).
                        message_idLt(0L).
                        readEq(false).
                        orderBySent_timestampAsc().
                        toList();
            }
            else
            {
                m_v1 = orma.selectFromMessage().
                        directionEq(1).
                        msg_versionEq(0).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        resend_countLt(MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION).
                        message_idLt(0L).
                        readEq(false).
                        orderBySent_timestampAsc().
                        toList();
            }

            if ((m_v1 != null) && (m_v1.size() > 0))
            {
                Iterator<Message> ii = m_v1.iterator();
                while (ii.hasNext())
                {
                    Message m_resend_v1 = ii.next();
                    if (friend_pubkey == null)
                    {
                        if (is_friend_online_real(tox_friend_by_public_key__wrapper(m_resend_v1.tox_friendpubkey)) == 0)
                        {
                            continue;
                        }
                    }

                    if (get_friend_msgv3_capability(m_resend_v1.tox_friendpubkey) != 1)
                    {
                        continue;
                    }

                    tox_friend_resend_msgv3_wrapper(m_resend_v1);
                    cur_resend_count_per_iteration++;
                    if (cur_resend_count_per_iteration >= max_resend_count_per_iteration)
                    {
                        break;
                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "resend_v3_messages:EE:" + e.getMessage());
        }
        // loop through all pending outgoing 1-on-1 text messages --------------
    }

    static void resend_old_messages(final String friend_pubkey)
    {
        // KHANDAQ (fix/android-refused-resend): as resend_v3_messages, only texts toxcore has not taken.
        try
        {
            int max_resend_count_per_iteration = 10;

            if (friend_pubkey != null)
            {
                max_resend_count_per_iteration = 20;
            }

            int cur_resend_count_per_iteration = 0;

            // HINT: cutoff time "now" minus 25 seconds
            final long cutoff_sent_time = System.currentTimeMillis() - (25 * 1000);
            List<com.zoffcc.applications.sorm.Message> m_v0 = null;

            if (friend_pubkey != null)
            {
                // HINT: this is the generic resend for all friends, that happens in regular intervals
                //       only resend if the original sent timestamp is at least 25 seconds in the past
                //       to try to avoid resending when the read receipt is very late.
                m_v0 = orma.selectFromMessage().
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        msg_versionEq(0).
                        tox_friendpubkeyEq(friend_pubkey).
                        readEq(false).
                        resend_countLt(2).
                        message_idLt(0L).
                        orderBySent_timestampAsc().
                        sent_timestampLt(cutoff_sent_time).
                        toList();
            }
            else
            {
                // HINT: this is the specific resend for 1 friend only, when that friend comes online
                m_v0 = orma.selectFromMessage().
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        msg_versionEq(0).
                        readEq(false).
                        resend_countLt(2).
                        message_idLt(0L).
                        orderBySent_timestampAsc().
                        toList();
            }

            if ((m_v0 != null) && (m_v0.size() > 0))
            {
                Iterator<com.zoffcc.applications.sorm.Message> ii = m_v0.iterator();
                while (ii.hasNext())
                {
                    Message m_resend_v0 = (Message) ii.next();

                    if (friend_pubkey == null)
                    {
                        if (is_friend_online_real(tox_friend_by_public_key__wrapper(m_resend_v0.tox_friendpubkey)) == 0)
                        {
                            // HelperGeneric.logI(TAG, "resend_old_messages:RET:01:" +
                            //            get_friend_name_from_pubkey(m_resend_v0.tox_friendpubkey));
                            continue;
                        }
                    }

                    if (get_friend_msgv3_capability(m_resend_v0.tox_friendpubkey) == 1)
                    {
                        // HelperGeneric.logI(TAG, "resend_old_messages:RET:02:" +
                        //            get_friend_name_from_pubkey(m_resend_v0.tox_friendpubkey));
                        continue;
                    }

                    // HelperGeneric.logI(TAG, "resend_old_messages:tox_friend_resend_msgv3_wrapper:" + m_resend_v0.text + " : m=" +
                    //            m_resend_v0 + " : " + get_friend_name_from_pubkey(m_resend_v0.tox_friendpubkey));
                    tox_friend_resend_msgv3_wrapper(m_resend_v0);

                    cur_resend_count_per_iteration++;

                    if (cur_resend_count_per_iteration >= max_resend_count_per_iteration)
                    {
                        break;
                    }

                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void resend_v2_messages(boolean at_relay)
    {
        // KHANDAQ (UX-1, NET-01): nothing goes while our own node is not online; the resend comes once it is back.
        if (!HelperGroup.own_node_online_now())
        {
            return;
        }
        // loop through all pending outgoing 1-on-1 text messages V2 (resend) --------------
        try
        {
            final int max_resend_count_per_iteration = 10;
            int cur_resend_count_per_iteration = 0;

            List<com.zoffcc.applications.sorm.Message> m_v1 = orma.selectFromMessage().
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    msg_versionEq(1).
                    readEq(false).
                    msg_at_relayEq(at_relay).
                    orderBySent_timestampAsc().
                    toList();


            if ((m_v1 != null) && (m_v1.size() > 0))
            {
                Iterator<com.zoffcc.applications.sorm.Message> ii = m_v1.iterator();
                while (ii.hasNext())
                {
                    Message m_resend_v2 = (Message) ii.next();

                    if (is_friend_online(tox_friend_by_public_key__wrapper(m_resend_v2.tox_friendpubkey)) == 0)
                    {
                        continue;
                    }

                    if ((m_resend_v2.msg_id_hash == null) ||
                        (m_resend_v2.msg_id_hash.equalsIgnoreCase(""))) // resend msgV2 WITHOUT hash
                    {
                        // HelperGeneric.logI(TAG, "resend_msgV2_WITHOUT_hash:f=" +
                        //           get_friend_name_from_pubkey(m_resend_v2.tox_friendpubkey) + " m=" + m_resend_v2);
                        // KHANDAQ (task 31): with its row, whose end goes before it (the audit of MSG-34, 2f).
                        MainActivity.send_message_result result = tox_friend_send_message_wrapper(
                                m_resend_v2.tox_friendpubkey, 0, m_resend_v2.text, (m_resend_v2.sent_timestamp / 1000),
                                true, null, m_resend_v2.id);

                        if (result != null)
                        {
                            long res = result.msg_num;

                            if (HelperFriend.is_dm_message_send_success(res))
                            {
                                m_resend_v2.resend_count = 1; // we sent the message successfully
                                m_resend_v2.message_id = res;
                            }
                            else
                            {
                                m_resend_v2.resend_count = 0; // sending was NOT successfull
                                m_resend_v2.message_id = -1;
                            }

                            if (result.msg_v2)
                            {
                                m_resend_v2.msg_version = 1;
                            }
                            else
                            {
                                m_resend_v2.msg_version = 0;
                            }

                            if ((result.msg_hash_hex != null) && (!result.msg_hash_hex.equalsIgnoreCase("")))
                            {
                                // msgV2 message -----------
                                m_resend_v2.msg_id_hash = result.msg_hash_hex;
                                // msgV2 message -----------
                            }

                            if ((result.msg_hash_v3_hex != null) && (!result.msg_hash_v3_hex.equalsIgnoreCase("")))
                            {
                                // msgV3 message -----------
                                m_resend_v2.msg_idv3_hash = result.msg_hash_v3_hex;
                                // msgV3 message -----------
                            }

                            if ((result.raw_message_buf_hex != null) &&
                                (!result.raw_message_buf_hex.equalsIgnoreCase("")))
                            {
                                // save raw message bytes of this v2 msg into the database
                                // we need it if we want to resend it later
                                m_resend_v2.raw_msgv2_bytes = result.raw_message_buf_hex;
                            }

                            update_message_in_db_messageid(m_resend_v2);
                            // KHANDAQ (#193): persist the freshly minted msgv3 hash (delete/edit/
                            // reaction anchor) — it was memory-only, so those features silently
                            // skipped sending for resent messages.
                            update_message_in_db_msg_idv3_hash(m_resend_v2);
                            update_message_in_db_resend_count(m_resend_v2);
                            update_message_in_db_no_read_recvedts(m_resend_v2);
                        }
                    }
                    else // resend msgV2 with hash
                    {
                        final int raw_data_length = (m_resend_v2.raw_msgv2_bytes.length() / 2);
                        byte[] raw_msg_resend_data = hex_to_bytes(m_resend_v2.raw_msgv2_bytes);

                        ByteBuffer msg_text_buffer_resend_v2 = ByteBuffer.allocateDirect(raw_data_length);
                        msg_text_buffer_resend_v2.put(raw_msg_resend_data, 0, raw_data_length);

                        int res = tox_util_friend_resend_message_v2(
                                tox_friend_by_public_key__wrapper(m_resend_v2.tox_friendpubkey),
                                msg_text_buffer_resend_v2, raw_data_length);


                        String relay = get_relay_for_friend(m_resend_v2.tox_friendpubkey);
                        if (relay != null)
                        {
                            int res_relay = tox_util_friend_resend_message_v2(tox_friend_by_public_key__wrapper(relay),
                                                                              msg_text_buffer_resend_v2,
                                                                              raw_data_length);

                        }
                    }

                    cur_resend_count_per_iteration++;

                    if (cur_resend_count_per_iteration >= max_resend_count_per_iteration)
                    {
                        break;
                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        // loop through all pending outgoing 1-on-1 text messages V2 (resend the resend) --------------
    }

    static void resend_unsent_text_messages()
    {
        try
        {
            List<com.zoffcc.applications.sorm.Message> unsent = orma.selectFromMessage().
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    message_idEq(-1).
                    readEq(false).
                    orderBySent_timestampAsc().
                    toList();

            if ((unsent == null) || (unsent.isEmpty()))
            {
                return;
            }

            if (split_waiting_texts_that_cannot_go_whole(unsent))
            {
                unsent = orma.selectFromMessage().
                        directionEq(1).
                        TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                        message_idEq(-1).
                        readEq(false).
                        orderBySent_timestampAsc().
                        toList();
                if ((unsent == null) || (unsent.isEmpty()))
                {
                    return;
                }
            }

            int sent_this_round = 0;
            final int max_per_round = 10;
            // KHANDAQ (UX-1, NET-01): while our own node is not online every friend counts as offline here: nothing
            // goes (head-and-field, "Our own node is off or connecting"), and a friend is woken as then.
            final boolean own_node_online = HelperGroup.own_node_online_now();
            // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a file of ours still to be
            // offered waits for the offer, with the parts it goes on in, and goes right after it
            // (DirectCaptionHold.sendAfterOffer).
            final java.util.Set<Long> waiting_for_file = DirectCaptionHold.waitingRows(unsent);
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a whole text that waits for its person's first keepalive holds
            // the texts written after it, which go after it, in their order.
            final java.util.Set<String> waiting_whole = new java.util.HashSet<>();
            final long now = System.currentTimeMillis();
            Iterator<com.zoffcc.applications.sorm.Message> ii = unsent.iterator();

            while (ii.hasNext())
            {
                Message m_unsent = (Message) ii.next();

                if (waiting_for_file.contains(m_unsent.id))
                {
                    continue;
                }

                final long friendnum = tox_friend_by_public_key__wrapper(m_unsent.tox_friendpubkey);
                if (!own_node_online
                    || is_friend_online_real(friendnum) == 0)
                {
                    // KHANDAQ (redesign, stage 2): messages now queue while our own node is offline too.
                    // KHANDAQ (NOT-03, docs/WAKE.md section 3): their friend is woken by WakeService, by the slots of
                    // the newest text that waits.
                    continue;
                }

                if (waiting_whole.contains(m_unsent.tox_friendpubkey)
                    || DirectTextRoute.waitsWhole(m_unsent, friendnum, now))
                {
                    waiting_whole.add(m_unsent.tox_friendpubkey);
                    continue;
                }

                // KHANDAQ (redesign, stage 2): the chat's tray can edit or cancel a queued text until it
                // leaves. Under the tray's lock, read the row again and send what it holds now (nothing if
                // it was cancelled or already left), and write the result before the lock is released.
                synchronized (AirChatPanel.UNSENT_LOCK)
                {
                    final List<com.zoffcc.applications.sorm.Message> fresh = orma.selectFromMessage().
                            idEq(m_unsent.id).
                            message_idEq(-1).
                            readEq(false).
                            toList();
                    if ((fresh == null) || fresh.isEmpty())
                    {
                        continue;
                    }
                    m_unsent = fresh.get(0);

                    if (!send_waiting_row(m_unsent, m_unsent.sent_timestamp / 1000))
                    {
                        continue;
                    }
                }

                sent_this_round++;
                if (sent_this_round >= max_per_round)
                {
                    break;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "resend_unsent_text_messages:EE:" + e.getMessage());
        }
    }

    /**
     * A waiting text of ours, {@code m_unsent} as read again under AirChatPanel.UNSENT_LOCK, sent to toxcore with the
     * msgV3 stamp {@code stamp_sec}, and what came of it written to its row. False when its person is not known.
     * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): resend_unsent_text_messages passes the whole seconds of
     * its row's sent time; the caption that waited for the offer of its file goes with the second it goes in
     * (DirectCaptionHold.sendAfterOffer), its row keeping its own.
     */
    static boolean send_waiting_row(final Message m_unsent, final long stamp_sec)
    {
        // KHANDAQ (owner task 4): an album's caption goes with the tag its row keeps, and wakes nobody.
        // KHANDAQ (15.12.2026, inbox #171): so does the line of a forwarded file.
        final String caption_id = ForwardLine.isChosenTextId(m_unsent.msg_idv3_hash) ? m_unsent.msg_idv3_hash : null;
        MainActivity.send_message_result result;
        // KHANDAQ (task 31): with its row, whose end goes before it, never the timer held now: a text that
        // waited while the timer changed keeps the end it was written with (the audit of MSG-34, 2f).
        if (caption_id == null)
        {
            // KHANDAQ (task 57, LONG-TEXTS.md 4.3): under the id it waits under, its wakes carried and a row of its
            // preview in the person's chat holds: its own once it has one, the same at every attempt.
            result = tox_friend_send_message_wrapper(m_unsent.tox_friendpubkey, 0, m_unsent.text, stamp_sec, true,
                                                     PushPreviewSender.waitingTextId(m_unsent), m_unsent.id);
        }
        else
        {
            result = tox_friend_send_message_wrapper(m_unsent.tox_friendpubkey, 0, m_unsent.text, stamp_sec, false,
                                                     caption_id, m_unsent.id);
        }

        if (result == null)
        {
            return false;
        }

        long res = result.msg_num;
        if (HelperFriend.is_dm_message_send_success(res))
        {
            m_unsent.resend_count = 1;
            m_unsent.message_id = res;
        }
        else
        {
            m_unsent.resend_count = 0;
            m_unsent.message_id = -1;
        }

        if (result.msg_v2)
        {
            m_unsent.msg_version = 1;
        }

        if ((result.msg_hash_hex != null) && (!result.msg_hash_hex.isEmpty()))
        {
            m_unsent.msg_id_hash = result.msg_hash_hex;
        }

        if ((result.msg_hash_v3_hex != null) && (!result.msg_hash_v3_hex.isEmpty()))
        {
            m_unsent.msg_idv3_hash = result.msg_hash_v3_hex;
        }

        if ((result.raw_message_buf_hex != null) && (!result.raw_message_buf_hex.isEmpty()))
        {
            m_unsent.raw_msgv2_bytes = result.raw_message_buf_hex;
        }

        update_message_in_db_messageid(m_unsent);
        // KHANDAQ (#193): PERSIST the msgv3 hash the resend just minted. It was only kept
        // in memory, so a later delete-for-both / edit / reaction re-read the row from the
        // DB, found an empty anchor and silently skipped sending the wire packet: the
        // peer never saw the delete. (The recipient stored THIS hash, so it must match.)
        update_message_in_db_msg_idv3_hash(m_unsent);
        update_message_in_db_resend_count(m_unsent);
        HelperMessage.update_message_in_db_no_read_recvedts_now(m_unsent);
        if (HelperFriend.is_dm_message_send_success(res))
        {
            // KHANDAQ (redesign, stage 2): the open chat turns its clock into the "sent" check.
            HelperMessage.update_single_message(m_unsent, true);
        }
        return true;
    }

    /**
     * KHANDAQ (0.2.56): a waiting text that one message cannot carry left, once its friend was online, as
     * one message cut at TOX_MSGV3_MAX_MESSAGE_LENGTH whenever chunks could not carry it right then (the
     * friend's app does not put them together, its keepalive has not said so yet since it came online, or
     * the text is over what chunks carry): the end was lost without a word. Such a row now becomes the
     * parts it goes as, each a waiting row of its own in order, as a long text to such a friend is split
     * when it is new (MessageSplitter, QA live F13). A friend who is offline may still take it whole later.
     * The new rows are written before the row is cut, and taken back when one cannot be written, so no part
     * is lost or sent twice. Returns whether a row was split.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): it waits whole, too, for 10 s from the friend's link while they are
     * remembered as putting chunks together (DirectTextRoute). It was cut here as their link came up, before their
     * first keepalive could say they take chunks.
     */
    static boolean split_waiting_texts_that_cannot_go_whole(final List<com.zoffcc.applications.sorm.Message> unsent)
    {
        boolean split = false;
        final long now = System.currentTimeMillis();
        for (final com.zoffcc.applications.sorm.Message candidate : unsent)
        {
            if (!MessageChunker.needsChunks(candidate.text))
            {
                continue;
            }
            final long friendnum = tox_friend_by_public_key__wrapper(candidate.tox_friendpubkey);
            if ((friendnum < 0) || (is_friend_online_real(friendnum) == 0)
                || DirectTextRoute.friend(candidate.tox_friendpubkey, friendnum, true, now).goesWhole(candidate.text))
            {
                continue;
            }
            synchronized (AirChatPanel.UNSENT_LOCK)
            {
                final List<com.zoffcc.applications.sorm.Message> fresh = orma.selectFromMessage().
                        idEq(candidate.id).
                        message_idEq(-1).
                        readEq(false).
                        toList();
                if ((fresh == null) || fresh.isEmpty())
                {
                    continue;
                }
                final com.zoffcc.applications.sorm.Message m = fresh.get(0);
                final List<String> parts = MessageSplitter.splitWaitingText(m.text);
                if (parts.size() < 2)
                {
                    continue;
                }
                final List<Long> added = new ArrayList<>(parts.size() - 1);
                for (int i = 1; i < parts.size(); i++)
                {
                    final long row_id = AirChatPanel.queueUnsentText(m.tox_friendpubkey, parts.get(i),
                                                                     MessageSplitter.partSentTimestamp(
                                                                             m.sent_timestamp, i));
                    if (row_id <= 0)
                    {
                        break;
                    }
                    added.add(row_id);
                }
                if (added.size() != parts.size() - 1)
                {
                    for (final long row_id : added)
                    {
                        orma.deleteFromMessage().idEq(row_id).execute();
                    }
                    HelperGeneric.logI(TAG, "split_waiting_texts:keep_whole id=" + m.id + " parts=" + parts.size());
                    continue;
                }
                orma.updateMessage().idEq(m.id).text(parts.get(0)).execute();
                m.text = parts.get(0);
                // KHANDAQ (0.2.56): the parts are a second apart (MessageSplitter.PART_GAP_MS), and may run ahead of
                // the clock: a text written next goes after the last one (DirectTextStamps).
                DirectTextStamps.OUTGOING.sentAt(m.tox_friendpubkey,
                                                 MessageSplitter.partSentTimestamp(m.sent_timestamp, parts.size() - 1));
                HelperMessage.update_single_message(m, true);
                HelperGeneric.logI(TAG, "split_waiting_texts:id=" + m.id + " parts=" + parts.size());
                split = true;
            }
        }
        return split;
    }

    private static volatile long last_wakeup_ms = 0L;

    static void wakeup_tox_thread()
    {
        // Coalesce rapid wakeups. Group maintenance / resend paths call this many times per second
        // (one per group per pass), which floods logs, burns CPU and churns the tox iterate thread.
        // A wakeup only needs to nudge the thread to iterate sooner, so collapsing bursts to at most
        // one per 150ms is safe and keeps iteration at a healthy, steady cadence.
        final long now = System.currentTimeMillis();
        if (now - last_wakeup_ms < 150L)
        {
            return;
        }
        last_wakeup_ms = now;
        // This will wakeup the tox_iterate() thread and go online as quick as possible
        // only useful if in Batterysavings-Mode
        try
        {
            if (trifa_service_thread != null)
            {
                trigger_proper_wakeup_outside_tox_service_thread();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    @Override
    public boolean onUnbind(Intent intent)
    {
        HelperGeneric.logI(TAG, "onUnbind");
        return super.onUnbind(intent);
    }

    @Override
    public void unbindService(ServiceConnection conn)
    {
        HelperGeneric.logI(TAG, "unbindService");
        super.unbindService(conn);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent)
    {
        // KHANDAQ (#2 fix): the app was swiped away from recents. Stop global voice playback so a
        // voice note does not keep playing after the app is fully closed (this foreground service
        // otherwise keeps the process — and the static MediaPlayer — alive).
        try
        {
            ChatVoicePlaybackManager.releaseAll();
        }
        catch (Throwable e)
        {
            e.printStackTrace();
        }
        HelperGeneric.logI(TAG, "onTaskRemoved: released voice playback");
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy()
    {
        HelperGeneric.logI(TAG, "onDestroy");
        try
        {
            ChatVoicePlaybackManager.releaseAll();
        }
        catch (Throwable ignored)
        {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent)
    {
        HelperGeneric.logI(TAG, "onBind");
        return null;
    }

    // ------------------------------


    static String default_self_display_name(String tox_id)
    {
        if (tox_id == null)
        {
            return "Contact";
        }

        String hex = tox_id.replace(" ", "").replace("tox:", "").trim();
        if (hex.length() >= 6)
        {
            return hex.substring(hex.length() - 6).toUpperCase(java.util.Locale.ENGLISH);
        }

        if (!hex.isEmpty())
        {
            return hex.toUpperCase(java.util.Locale.ENGLISH);
        }

        return "Contact";
    }

    static boolean is_legacy_trifa_profile_name(String name)
    {
        if (name == null)
        {
            return false;
        }

        String trimmed = name.trim();
        if (trimmed.isEmpty())
        {
            return false;
        }

        return trimmed.regionMatches(true, 0, "TRIfA", 0, 5);
    }

    static boolean is_legacy_trifa_profile_status(String status)
    {
        if (status == null)
        {
            return false;
        }

        String trimmed = status.trim();
        if (trimmed.isEmpty())
        {
            return false;
        }

        return trimmed.equalsIgnoreCase("this is TRIfA") || trimmed.regionMatches(true, 0, "TRIfA", 0, 5);
    }

    // --------------- JNI ---------------
    // --------------- JNI ---------------
    // --------------- JNI ---------------
    static void logger(int level, String text)
    {
        HelperGeneric.logI(TAG, text);
    }

    /*
     * This is called by native methods to check/fix broken UTF-8 Strings
     */
    static String safe_string(byte[] in)
    {
        // HelperGeneric.logI(TAG, "safe_string:in=" + in);
        String out = "";

        try
        {
            out = new String(in, StandardCharsets.UTF_8);  // Best way to decode using "UTF-8"
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "safe_string:EE:" + e.getMessage());
            try
            {
                out = new String(in);
            }
            catch (Exception e2)
            {
                e2.printStackTrace();
                HelperGeneric.logI(TAG, "safe_string:EE2:" + e2.getMessage());
            }
        }

        // HelperGeneric.logI(TAG, "safe_string:out=" + out);
        return out;
    }
    // --------------- JNI ---------------
    // --------------- JNI ---------------
    // --------------- JNI ---------------
}
