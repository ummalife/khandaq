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

import org.khandaq.messenger.R;

import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.database.Cursor;
import android.util.Log;
import android.widget.TextView;
import android.widget.Toast;

import com.zoffcc.applications.sorm.ConferenceMessage;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import androidx.appcompat.app.AlertDialog;

import static com.zoffcc.applications.trifa.HelperFriend.send_friend_msg_receipt_v2_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.hexstring_to_bytebuffer;
import static com.zoffcc.applications.trifa.HelperGeneric.long_date_time_format_or_empty;
import static com.zoffcc.applications.trifa.HelperGeneric.trfia_sync_type_to_str;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TRIFAGlobals.PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after;
import static com.zoffcc.applications.trifa.TRIFAGlobals.PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static com.zoffcc.applications.trifa.ToxVars.TOX_HASH_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class HelperMessage
{
    private static final String TAG = "trifa.Hlp.Message";

    synchronized static void update_message_in_db(final Message m)
    {
        final Thread t = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    orma.updateMessage().
                            idEq(m.id).
                            read(m.read).
                            text(m.text).
                            sent_timestamp(m.sent_timestamp).
                            rcvd_timestamp(m.rcvd_timestamp).
                            filename_fullpath(m.filename_fullpath).
                            execute();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };
        t.start();
    }

    synchronized static void update_message_in_db_no_read_recvedts(final Message m)
    {
        final Thread t = new Thread()
        {
            @Override
            public void run()
            {
                update_message_in_db_no_read_recvedts_now(m);
            }
        };
        t.start();
    }

    /**
     * The same write on the caller's thread. KHANDAQ (redesign, stage 2): the resend of a queued text
     * makes it while it holds the tray's lock, so an edit or a cancel from the tray cannot land between
     * the send and the write and be overwritten by the text that already left.
     */
    static void update_message_in_db_no_read_recvedts_now(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    text(m.text).
                    sent_timestamp(m.sent_timestamp).
                    msg_version(m.msg_version).
                    filename_fullpath(m.filename_fullpath).
                    raw_msgv2_bytes(m.raw_msgv2_bytes).
                    msg_id_hash(m.msg_id_hash).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_filename_fullpath_friendnum_and_filenum(long friend_number, long file_number, String filename_fullpath)
    {
        try
        {
            long ft_id = orma.selectFromFiletransfer().
                    tox_public_key_stringEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    file_numberEq(file_number).orderByIdDesc().get(0).id;

            update_message_in_db_filename_fullpath_from_id(orma.selectFromMessage().
                    filetransfer_idEq(ft_id).
                    tox_friendpubkeyEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    get(0).id, filename_fullpath);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_filename_fullpath_from_id(long msg_id, String filename_fullpath)
    {
        try
        {
            orma.updateMessage().idEq(msg_id).filename_fullpath(filename_fullpath).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_filename_fullpath(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    filename_fullpath(m.filename_fullpath).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_read_rcvd_timestamp_rawmsgbytes(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    read(m.read).
                    raw_msgv2_bytes(m.raw_msgv2_bytes).
                    rcvd_timestamp(m.rcvd_timestamp).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_messageid(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    message_id(m.message_id).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_filetransfer_kind(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    filetransfer_kind(m.filetransfer_kind).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // KHANDAQ: when a friend comes back online, re-arm every outgoing text message that still has no
    // read receipt (read==false) by zeroing its send_retries. The delivery watchdog then resends them
    // to the now-reachable friend and the incoming msgV3 receipts flip their status to delivered/read
    // — this re-syncs delivery status and clears "failed" indicators left over from while the contact
    // was offline (the watchdog stops retrying once send_retries hits the max, so without this reset a
    // message that maxed out while offline would stay red forever).
    static void rearm_unacked_direct_messages_on_reconnect(final String friend_pubkey)
    {
        if (friend_pubkey == null)
        {
            return;
        }
        try
        {
            final java.util.List<Message> unacked = orma.selectFromMessage().
                    tox_friendpubkeyEq(friend_pubkey).
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value).
                    readEq(false).
                    message_idGt(-1L).
                    toList();
            if ((unacked == null) || unacked.isEmpty())
            {
                return;
            }
            for (final Message m : unacked)
            {
                if (m == null)
                {
                    continue;
                }
                m.send_retries = 0;
                orma.updateMessage().idEq(m.id).send_retries(0).execute();
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rearm_unacked_direct_messages_on_reconnect:EE:" + e.getMessage());
        }
    }

    static void update_message_in_db_resend_count(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    resend_count(m.resend_count).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void update_message_in_db_msg_idv3_hash(final Message m)
    {
        try
        {
            orma.updateMessage().
                    idEq(m.id).
                    msg_idv3_hash(m.msg_idv3_hash).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public static void add_single_conference_message_from_messge_id(final long message_id, final boolean force)
    {
        try
        {
            if (MainActivity.conference_message_list_fragment != null)
            {
                Thread t = new Thread()
                {
                    @Override
                    public void run()
                    {
                        if (message_id != -1)
                        {
                            try
                            {
                                ConferenceMessage m = orma.selectFromConferenceMessage().idEq(
                                        message_id).orderByIdDesc().get(0);

                                if (m.id != -1)
                                {
                                    if ((force) || (MainActivity.update_all_messages_global_timestamp +
                                                    MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                                                    System.currentTimeMillis()))
                                    {
                                        MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                                        MainActivity.conference_message_list_fragment.add_message(m, true, false);
                                    }
                                }
                            }
                            catch (Exception e2)
                            {
                            }
                        }
                    }
                };
                t.start();
            }
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    public static void add_single_message_from_messge_id(final long message_id, final boolean force)
    {
        try
        {
            // Log.i(TAG, "add_single_message_from_messge_id:1:message_id=" + message_id);
            Thread t = new Thread()
            {
                @Override
                public void run()
                {
                    if (message_id != -1)
                    {
                        // Log.i(TAG, "add_single_message_from_messge_id:2:message_id=" + message_id);

                        try
                        {
                            Message m = (Message) orma.selectFromMessage().idEq(message_id).orderByIdDesc().get(0);

                            if (m.id != -1)
                            {
                                // Log.i(TAG, "add_single_message_from_messge_id:m.id=" + m.id);

                                if ((force) || (MainActivity.update_all_messages_global_timestamp +
                                                MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                                                System.currentTimeMillis()))
                                {
                                    // Log.i(TAG, "add_single_message_from_messge_id:add_message()");

                                    if (MainActivity.message_list_fragment == null)
                                    {
                                        // ok, we need to wait for onResume to finish
                                        // Log.i(TAG,
                                        //       "add_single_message_from_messge_id:ok, we need to wait for onResume to finish");
                                        long loop = 0;

                                        while (loop < 40)  // wait 8 sec., then give up
                                        {
                                            loop++;

                                            try
                                            {
                                                Thread.sleep(200);
                                            }
                                            catch (InterruptedException e)
                                            {
                                                e.printStackTrace();
                                            }

                                            if (MainActivity.message_list_fragment != null)
                                            {
                                                // got it
                                                break;
                                            }
                                        }
                                    }

                                    if (MainActivity.message_list_fragment != null)
                                    {
                                        MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                                        MainActivity.message_list_fragment.add_message(m, true, false);
                                    }
                                }
                            }
                        }
                        catch (Exception e2)
                        {
                            Log.i(TAG, "add_single_message_from_messge_id:EE1:" + e2.getMessage());
                        }
                    }
                }
            };
            t.start();
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            Log.i(TAG, "add_single_message_from_messge_id:EE2:" + e.getMessage());
        }
    }

    public static void update_single_message_from_messge_id(final long message_id, final boolean force)
    {
        // KHANDAQ (redesign): Air's row and its delivery mark follow this change.
        AirRepository.requestRefresh();
        try
        {
            if (MainActivity.message_list_fragment != null)
            {
                Thread t = new Thread()
                {
                    @Override
                    public void run()
                    {
                        if (message_id != -1)
                        {
                            try
                            {
                                Message m = (Message) orma.selectFromMessage().idEq(message_id).orderByIdDesc().get(0);

                                if (m.id != -1)
                                {
                                    if ((force) || (MainActivity.update_all_messages_global_timestamp +
                                                    MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                                                    System.currentTimeMillis()))
                                    {
                                        MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                                        MainActivity.message_list_fragment.modify_message(m);
                                    }
                                }
                            }
                            catch (Exception e2)
                            {
                            }
                        }
                    }
                };
                t.start();
            }
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    public static void update_single_message_from_ftid(final long filetransfer_id, final boolean force)
    {
        // KHANDAQ (redesign): Air's row and its delivery mark follow this change. Transfer progress
        // comes through here many times a second, so Air takes it at a slower pace.
        AirRepository.requestRefreshLowPriority();
        try
        {
            if (MainActivity.message_list_fragment != null)
            {
                Thread t = new Thread()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            Message m = (Message) orma.selectFromMessage().filetransfer_idEq(filetransfer_id).orderByIdDesc().get(
                                    0);

                            if (m.id != -1)
                            {
                                if ((force) || (MainActivity.update_all_messages_global_timestamp +
                                                MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                                                System.currentTimeMillis()))
                                {
                                    MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                                    MainActivity.message_list_fragment.modify_message(m);
                                }
                            }
                        }
                        catch (Exception e2)
                        {
                            e2.printStackTrace();
                        }
                    }
                };
                t.start();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "update_message_view:EE:" + e.getMessage());
        }
    }

    public static void update_single_message(Message m, boolean force)
    {
        // KHANDAQ (redesign): a delivery state changed; the Air row's mark and "in transit" count follow.
        AirRepository.requestRefresh();
        try
        {
            if (MainActivity.message_list_fragment != null)
            {
                if ((force) ||
                    (MainActivity.update_all_messages_global_timestamp + MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                     System.currentTimeMillis()))
                {
                    MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                    MainActivity.message_list_fragment.modify_message(m);
                }
            }
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            Log.i(TAG, "update_message_view:EE:" + e.getMessage());
        }
    }

    public static long get_message_id_from_filetransfer_id_and_friendnum(long filetransfer_id, long friend_number)
    {
        try
        {
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:=====================================");
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:" + orma.selectFromMessage().toList().size());
            //
            //            int i = 0;
            //            for (i = 0; i < orma.selectFromMessage().toList().size(); i++)
            //            {
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:****");
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:#" + i + ":" + orma.selectFromMessage().toList().get(i));
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:****");
            //            }
            //
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:=====================================");
            //
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2=====================================");
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2" + orma.selectFromMessage().filetransfer_idEq(filetransfer_id).toList().size());
            //
            //            for (i = 0; i < orma.selectFromMessage().filetransfer_idEq(filetransfer_id).toList().size(); i++)
            //            {
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2****");
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2#" + i + ":" + orma.selectFromMessage().toList().get(i));
            //                Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2****");
            //            }
            //
            //            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:2=====================================");
            //


            // Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:messages:filetransfer_id=" + filetransfer_id +
            //            " friend_number=" + friend_number);
            List<com.zoffcc.applications.sorm.Message> m = orma.selectFromMessage().
                    filetransfer_idEq(filetransfer_id).
                    tox_friendpubkeyEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    orderByIdDesc().toList();

            if (m.size() == 0)
            {
                return -1;
            }

            return m.get(0).id;
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "get_message_id_from_filetransfer_id_and_friendnum:EE:" + e.getMessage());
            return -1;
        }
    }

    public static long get_message_id_from_filetransfer_id(final long filetransfer_id)
    {
        try
        {
            List<com.zoffcc.applications.sorm.Message> m = orma.selectFromMessage().
                    filetransfer_idEq(filetransfer_id).
                    orderByIdDesc().toList();

            if (m.size() == 0)
            {
                return -1;
            }

            return m.get(0).id;
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "get_message_id_from_filetransfer_id:EE:" + e.getMessage());
            return -1;
        }
    }

    public static void set_message_state_from_friendnum_and_filenum(long friend_number, long file_number, int state)
    {
        try
        {
            long ft_id = orma.selectFromFiletransfer().
                    tox_public_key_stringEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    file_numberEq(file_number).orderByIdDesc().get(0).id;
            // Log.i(TAG,
            //       "set_message_state_from_friendnum_and_filenum:ft_id=" + ft_id + " friend_number=" + friend_number +
            //       " file_number=" + file_number);
            set_message_state_from_id(orma.selectFromMessage().
                    filetransfer_idEq(ft_id).
                    tox_friendpubkeyEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    get(0).id, state);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "set_message_state_from_friendnum_and_filenum:EE:" + e.getMessage());
        }
    }

    public static void set_message_state_from_id(long message_id, int state)
    {
        try
        {
            orma.updateMessage().idEq(message_id).state(state).execute();
            // Log.i(TAG, "set_message_state_from_id:message_id=" + message_id + " state=" + state);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "set_message_state_from_id:EE:" + e.getMessage());
        }
    }

    public static void set_message_start_sending_from_id(long message_id)
    {
        try
        {
            orma.updateMessage().idEq(message_id).ft_outgoing_started(true).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "set_message_start_sending_from_id:EE:" + e.getMessage());
        }
    }

    public static void set_message_queueing_from_id(long message_mid, boolean ft_outgoing_queued)
    {
        try
        {
            orma.updateMessage().idEq(message_mid).ft_outgoing_queued(ft_outgoing_queued).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public static void set_message_filedb_from_friendnum_and_filenum(long friend_number, long file_number, long filedb_id)
    {
        try
        {
            long ft_id = orma.selectFromFiletransfer().
                    tox_public_key_stringEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    file_numberEq(file_number).
                    orderByIdDesc().
                    get(0).id;
            // Log.i(TAG,
            //       "set_message_filedb_from_friendnum_and_filenum:ft_id=" + ft_id + " friend_number=" + friend_number +
            //       " file_number=" + file_number);
            final Message m = orma.selectFromMessage().
                    filetransfer_idEq(ft_id).
                    tox_friendpubkeyEq(HelperFriend.tox_friend_get_public_key__wrapper(friend_number)).
                    orderByIdDesc().
                    get(0);
            set_message_filedb_from_id(m.id, filedb_id);
            // KHANDAQ (X-1, docs/MESSAGE-MENU.md 3.3): a file of ours is delivered when its transfer ended, the person
            // holding it whole; that moment is its receipt, as a text's receipt keeps its own, for the line under the
            // menu ("delivered at 15:32").
            if ((m.direction == 1) && (filedb_id != -1) && (m.rcvd_timestamp <= 0L))
            {
                orma.updateMessage().idEq(m.id).rcvd_timestamp(System.currentTimeMillis()).execute();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "set_message_filedb_from_friendnum_and_filenum:EE:" + e.getMessage());
        }
    }

    public static void set_message_filedb_from_id(long message_id, long filedb_id)
    {
        try
        {
            orma.updateMessage().idEq(message_id).filedb_id(filedb_id).execute();
            // Log.i(TAG, "set_message_filedb_from_id:message_id=" + message_id + " filedb_id=" + filedb_id);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "set_message_filedb_from_id:EE:" + e.getMessage());
        }
    }

    public static void set_message_msg_at_relay_from_id(long message_id, boolean msg_at_relay)
    {
        try
        {
            orma.updateMessage().idEq(message_id).msg_at_relay(msg_at_relay).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            // Log.i(TAG, "set_message_msg_at_relay_from_id:EE:" + e.getMessage());
        }
    }

    static long insert_into_message_db(final Message m, final boolean update_message_view_flag)
    {
        // KHANDAQ (redesign): Air's row and its delivery mark follow this change.
        AirRepository.requestRefresh();
        // Thread t = new Thread()
        //{
        //    @Override
        //    public void run()
        //    {
        // Log.i(TAG, "insert_into_message_db:m=" + m);

        // KHANDAQ (#179): a delete-for-both for this incoming message raced its delivery
        // (offline-message flood) — honor the tombstone and never insert the row at all.
        try
        {
            if (HelperMessageDelete.consume_pending_delete(m))
            {
                return -1;
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 4): a message of theirs that came after its end is
        // never stored; its sender still gets its receipt (the caller acknowledges a row that was not stored).
        if (AutoDeleteFriend.refuses(m))
        {
            return -1;
        }

        // KHANDAQ (owner, 28.11): the reply of a file of theirs may have come before its row (HelperFileReply).
        HelperFileReply.consumeWaitingDirect(m);

        long row_id = -1;
        try
        {
            row_id = orma.insertIntoMessage(m);
        }
        catch (Exception e)
        {
            return -1;
        }

        // KHANDAQ (task 31): its end under the chat's auto-delete timer, and its deletion planned.
        AutoDeleteFriend.inserted(m, row_id);

        // KHANDAQ (#1): a read-ACK for this outgoing message may have arrived before this insert
        // committed (both peers online). Apply it now so the row renders ✓✓ instead of a clock.
        try
        {
            if (row_id != -1 && consume_pending_msgv3_ack(m))
            {
                m.id = row_id;
                update_message_in_db_read_rcvd_timestamp_rawmsgbytes(m);
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (#9): an edit for this incoming message may have raced its delivery — apply it now.
        try
        {
            if (row_id != -1 && HelperMessageEdit.consume_pending_edit(m))
            {
                m.id = row_id;
                orma.updateMessage().idEq(row_id).
                        text(m.text).
                        edited(true).
                        edited_timestamp(m.edited_timestamp).
                        execute();
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (0.2.57): a row from the person whose conversation is on screen may be the newest one seen.
        try
        {
            if (row_id != -1)
            {
                HelperMessageSeen.onIncomingItem(m);
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (inbox #61): the person's unread count is kept for a second, so a second message within it left
        // the row's count one short until the next build. It is counted again once the row is stored, and the list
        // builds again after that. (The row's words and time are read from the database at every build.)
        if (row_id != -1)
        {
            ChatListUiHelper.invalidate_unread_count_friend(m.tox_friendpubkey);
            AirRepository.requestRefresh();
        }

        try
        {
            if ((row_id != -1) && (update_message_view_flag))
            {
                // Log.i(TAG, "insert_into_message_db:add_single_message_from_messge_id, force=true");
                add_single_message_from_messge_id(row_id, true);
            }

            return row_id;
        }
        catch (Exception e)
        {
            Log.i(TAG, "insert_into_message_db:EE:" + e.getMessage());
            e.printStackTrace();
            return row_id;
        }

        //    }
        //};
        //t.start();
    }

    static void delete_selected_messages(final Context c, final boolean update_message_list, final boolean update_friend_list, final String dialog_text)
    {
        delete_selected_messages(c, update_message_list, update_friend_list, dialog_text, true);
    }

    // KHANDAQ (#205): send_to_peer=false → «Удалить у меня» (local only, no KQ retract packet).
    static void delete_selected_messages(final Context c, final boolean update_message_list, final boolean update_friend_list, final String dialog_text, final boolean send_to_peer)
    {
        ProgressDialog progressDialog2 = null;

        try
        {
            new MainActivity.delete_selected_messages_asynchtask(c, progressDialog2, update_message_list,
                                                                 update_friend_list, dialog_text, send_to_peer).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "delete_selected_messages:EE2:" + e.getMessage());
        }
    }

    static void copy_selected_messages(Context c)
    {
        try
        {
            if (!MainActivity.selected_messages_text_only.isEmpty())
            {
                // sort ascending (lowest ID on top)
                Collections.sort(MainActivity.selected_messages_text_only, new Comparator<Long>()
                {
                    public int compare(Long o1, Long o2)
                    {
                        return o1.compareTo(o2);
                    }
                });
                StringBuilder copy_text = new StringBuilder();
                boolean first = true;
                Iterator i = MainActivity.selected_messages_text_only.iterator();

                while (i.hasNext())
                {
                    try
                    {
                        if (first)
                        {
                            first = false;
                            copy_text = new StringBuilder(GroupMentionHelper.cleanForClipboard(
                                    orma.selectFromMessage().idEq((Long) i.next()).get(0).text));
                        }
                        else
                        {
                            copy_text.append("\n").append(GroupMentionHelper.cleanForClipboard(
                                    orma.selectFromMessage().idEq((Long) i.next()).get(0).text));
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }

                // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji.
                MainActivity.clipboard.setPrimaryClip(ClipData.newPlainText("",
                        KhandaqEmojiShown.typed(copy_text.toString())));
                Toast.makeText(c, R.string.text_copied_to_clipboard, Toast.LENGTH_SHORT).show();
                MainActivity.selected_messages.clear();
                MainActivity.selected_messages_incoming_file.clear();
                MainActivity.selected_messages_text_only.clear();

                try
                {
                    // need to redraw all items again here, to remove the selections
                    MainActivity.message_list_fragment.adapter.redraw_all_items();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
    }

    static void show_select_conference_message_info(Context c)
    {
        try
        {
            if (!MainActivity.selected_conference_messages.isEmpty())
            {
                // sort ascending (lowest ID on top)
                Collections.sort(MainActivity.selected_conference_messages, new Comparator<Long>()
                {
                    public int compare(Long o1, Long o2)
                    {
                        return o1.compareTo(o2);
                    }
                });
                StringBuilder copy_text = new StringBuilder();
                boolean first = true;
                Iterator i = MainActivity.selected_conference_messages.iterator();

                if (i.hasNext())
                {
                    try
                    {
                        final ConferenceMessage m = (ConferenceMessage) orma.selectFromConferenceMessage().idEq((Long) i.next()).get(0);

                        // @formatter:off
                        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(c);
                        builder.
                                setMessage(
                                        "id:"+m.id+"\n"+
                                        "message_id_tox:"+m.message_id_tox+"\n"+
                                        "direction:"+m.direction+"\n"+
                                        "was_synced:"+m.was_synced+"\n"+
                                        "read:"+m.read+"\n"+
                                        "tox_peerpubkey:"+m.tox_peerpubkey+"\n"+
                                        "conference_identifier:"+m.conference_identifier+"\n"+
                                        "is_new:"+m.is_new+"\n"+
                                        "sent_timestamp:"+m.sent_timestamp+"\n"+
                                        "sent_timestamp:"+long_date_time_format_or_empty(m.sent_timestamp)+"\n"+
                                        "rcvd_timestamp:"+m.rcvd_timestamp+"\n"+
                                        "rcvd_timestamp:"+long_date_time_format_or_empty(m.rcvd_timestamp)+"\n"+
                                        "TOX_MESSAGE_TYPE:"+m.TOX_MESSAGE_TYPE+"\n"
                                ).
                                setTitle("Message Info").
                                setCancelable(false).
                                setPositiveButton("OK", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                }).
                                setNegativeButton("Cancel", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                });

                        final AlertDialog alert = builder.create();
                        alert.show();
                        // @formatter:on
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }

                MainActivity.selected_conference_messages.clear();

                try
                {
                    // need to redraw all items again here, to remove the selections
                    MainActivity.conference_message_list_fragment.adapter.redraw_all_items();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
    }

    static void show_select_group_message_info(Context c)
    {
        try
        {
            if (!MainActivity.selected_group_messages.isEmpty())
            {
                // sort ascending (lowest ID on top)
                Collections.sort(MainActivity.selected_group_messages, new Comparator<Long>()
                {
                    public int compare(Long o1, Long o2)
                    {
                        return o1.compareTo(o2);
                    }
                });
                StringBuilder copy_text = new StringBuilder();
                boolean first = true;
                Iterator i = MainActivity.selected_group_messages.iterator();

                if (i.hasNext())
                {
                    try
                    {
                        final GroupMessage m = (GroupMessage) orma.selectFromGroupMessage().idEq((Long) i.next()).get(0);

                        String group_peer_pubkey_name_txt = tox_group_peer_get_name__wrapper(m.group_identifier, m.tox_group_peer_pubkey);
                        if ((group_peer_pubkey_name_txt == null) || (group_peer_pubkey_name_txt.equals("")) || (group_peer_pubkey_name_txt.equals("-1")))
                        {
                            group_peer_pubkey_name_txt = m.tox_group_peer_pubkey;
                        }

                        String tox_group_peer_pubkey_syncer_01_name_txt = tox_group_peer_get_name__wrapper(m.group_identifier, m.tox_group_peer_pubkey_syncer_01);
                        if ((tox_group_peer_pubkey_syncer_01_name_txt == null) || (tox_group_peer_pubkey_syncer_01_name_txt.equals("")) || (tox_group_peer_pubkey_syncer_01_name_txt.equals("-1")))
                        {
                            tox_group_peer_pubkey_syncer_01_name_txt = m.tox_group_peer_pubkey_syncer_01;
                        }

                        String tox_group_peer_pubkey_syncer_02_name_txt = tox_group_peer_get_name__wrapper(m.group_identifier, m.tox_group_peer_pubkey_syncer_02);
                        if ((tox_group_peer_pubkey_syncer_02_name_txt == null) || (tox_group_peer_pubkey_syncer_02_name_txt.equals("")) || (tox_group_peer_pubkey_syncer_02_name_txt.equals("-1")))
                        {
                            tox_group_peer_pubkey_syncer_02_name_txt = m.tox_group_peer_pubkey_syncer_02;
                        }

                        String tox_group_peer_pubkey_syncer_03_name_txt = tox_group_peer_get_name__wrapper(m.group_identifier, m.tox_group_peer_pubkey_syncer_03);
                        if ((tox_group_peer_pubkey_syncer_03_name_txt == null) || (tox_group_peer_pubkey_syncer_03_name_txt.equals("")) || (tox_group_peer_pubkey_syncer_03_name_txt.equals("-1")))
                        {
                            tox_group_peer_pubkey_syncer_03_name_txt = m.tox_group_peer_pubkey_syncer_03;
                        }

                        // @formatter:off
                        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(c);
                        builder.
                                setMessage(
                                        "id:"+m.id+"\n"+
                                        "message_id_tox:"+m.message_id_tox+"\n"+
                                        "direction:"+m.direction+"\n"+
                                        "private_message:"+m.private_message+"\n"+
                                        "was_synced:"+m.was_synced+"\n"+
                                        "TRIFA_SYNC_TYPE:"+trfia_sync_type_to_str(m.TRIFA_SYNC_TYPE)+"\n"+
                                        "sync_confirmations:"+m.sync_confirmations+"\n"+
                                        "sync_1:"+tox_group_peer_pubkey_syncer_01_name_txt+"\n"+
                                        "sync_1_sent_timestamp:"+m.tox_group_peer_pubkey_syncer_01_sent_timestamp+"\n"+
                                        "sync_1_sent_timestamp:"+long_date_time_format_or_empty(m.tox_group_peer_pubkey_syncer_01_sent_timestamp)+"\n"+
                                        "sync_2:"+tox_group_peer_pubkey_syncer_02_name_txt+"\n"+
                                        "sync_2_sent_timestamp:"+m.tox_group_peer_pubkey_syncer_02_sent_timestamp+"\n"+
                                        "sync_2_sent_timestamp:"+long_date_time_format_or_empty(m.tox_group_peer_pubkey_syncer_02_sent_timestamp)+"\n"+
                                        "sync_3:"+tox_group_peer_pubkey_syncer_03_name_txt+"\n"+
                                        "sync_3_sent_timestamp:"+m.tox_group_peer_pubkey_syncer_03_sent_timestamp+"\n"+
                                        "sync_3_sent_timestamp:"+long_date_time_format_or_empty(m.tox_group_peer_pubkey_syncer_03_sent_timestamp)+"\n"+
                                        "read:"+m.read+"\n"+
                                        "tox_group_peer_pubkey:"+group_peer_pubkey_name_txt+"\n"+
                                        "group_identifier:"+m.group_identifier+"\n"+
                                        "is_new:"+m.is_new+"\n"+
                                        "msg_id_hash:"+m.msg_id_hash+"\n"+
                                        "sent_timestamp:"+m.sent_timestamp+"\n"+
                                        "sent_timestamp:"+long_date_time_format_or_empty(m.sent_timestamp)+"\n"+
                                        "rcvd_timestamp:"+m.rcvd_timestamp+"\n"+
                                        "rcvd_timestamp:"+long_date_time_format_or_empty(m.rcvd_timestamp)+"\n"+
                                        "TOX_MESSAGE_TYPE:"+m.TOX_MESSAGE_TYPE+"\n"+
                                        "filename_fullpath:"+m.filename_fullpath+"\n"
                                ).
                                setTitle("Message Info").
                                setCancelable(false).
                                setPositiveButton("OK", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                }).
                                setNegativeButton("Cancel", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                });

                        final AlertDialog alert = builder.create();
                        alert.show();
                        try
                        {
                            TextView textView = (TextView)alert.getWindow().getDecorView().findViewById(android.R.id.message);
                            textView.setTextIsSelectable(true);
                        }
                        catch(Exception e)
                        {
                        }
                        // @formatter:on
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }

                MainActivity.selected_group_messages.clear();

                try
                {
                    // need to redraw all items again here, to remove the selections
                    MainActivity.group_message_list_fragment.adapter.redraw_all_items();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
    }

    static void show_select_message_info(Context c)
    {
        try
        {
            if (!MainActivity.selected_messages_text_only.isEmpty())
            {
                // sort ascending (lowest ID on top)
                Collections.sort(MainActivity.selected_messages_text_only, new Comparator<Long>()
                {
                    public int compare(Long o1, Long o2)
                    {
                        return o1.compareTo(o2);
                    }
                });

                Iterator<Long> i = MainActivity.selected_messages_text_only.iterator();

                if (i.hasNext())
                {
                    try
                    {
                        final Message m = (Message) orma.selectFromMessage().idEq(i.next()).get(0);

                        // @formatter:off
                        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(c);
                        builder.
                                setMessage(
                                        "id:"+m.id+"\n"+
                                        "message_id:"+m.message_id+"\n"+
                                        "direction:"+m.direction+"\n"+
                                        "state:"+m.state+"\n"+
                                        "read:"+m.read+"\n"+
                                        "msg_version:"+m.msg_version+"\n"+
                                        "msg_at_relay:"+m.msg_at_relay+"\n"+
                                        "sent_push:"+m.sent_push+"\n"+
                                        "resend_count:"+m.resend_count+"\n"+
                                        "send_retries:"+m.send_retries+"\n"+
                                        "is_new:"+m.is_new+"\n"+
                                        "msg_id_hash:"+m.msg_id_hash+"\n"+
                                        "msg_idv3_hash:"+m.msg_idv3_hash+"\n"+
                                        "sent_timestamp:"+m.sent_timestamp+"\n"+
                                        "sent_timestamp_ms:"+m.sent_timestamp_ms+"\n"+
                                        "sent_timestamp:"+long_date_time_format_or_empty(m.sent_timestamp)+"\n"+
                                        "rcvd_timestamp:"+m.rcvd_timestamp+"\n"+
                                        "rcvd_timestamp_ms:"+m.rcvd_timestamp_ms+"\n"+
                                        "rcvd_timestamp:"+long_date_time_format_or_empty(m.rcvd_timestamp)+"\n"+
                                        "TOX_MESSAGE_TYPE:"+m.TOX_MESSAGE_TYPE+"\n"
                                           ).
                                setTitle("Message Info").
                                setCancelable(false).
                                setPositiveButton("OK", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                }).
                                setNegativeButton("Cancel", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                });

                        final AlertDialog alert = builder.create();
                        alert.show();
                        // @formatter:on
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }

                MainActivity.selected_messages.clear();
                MainActivity.selected_messages_incoming_file.clear();
                MainActivity.selected_messages_text_only.clear();

                try
                {
                    // need to redraw all items again here, to remove the selections
                    MainActivity.message_list_fragment.adapter.redraw_all_items();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
            else // --  filetransfer message --
            {
                // sort ascending (lowest ID on top)
                Collections.sort(MainActivity.selected_messages, new Comparator<Long>()
                {
                    public int compare(Long o1, Long o2)
                    {
                        return o1.compareTo(o2);
                    }
                });

                Iterator<Long> i = MainActivity.selected_messages.iterator();

                if (i.hasNext())
                {
                    try
                    {
                        final Message m = (Message) orma.selectFromMessage().idEq(i.next()).get(0);
                        Filetransfer f = null;
                        try
                        {
                            f = (Filetransfer) orma.selectFromFiletransfer().idEq(m.filetransfer_id).get(0);
                        }
                        catch (Exception e)
                        {
                        }

                        // @formatter:off
                        String ft_data="** NULL **"+"\n";
                        if (f != null)
                        {
                            ft_data = "id:"+f.id+"\n"+
                                      "message_id:"+f.message_id+"\n"+
                                      "kind:"+f.kind+"\n"+
                                      "state:"+f.state+"\n"+
                                      "direction:"+f.direction+"\n"+
                                      "file_number:"+f.file_number+"\n"+
                                      "ft_accepted:"+f.ft_accepted+"\n"+
                                      "ft_outgoing_started:"+f.ft_outgoing_started+"\n"+
                                      "filesize:"+f.filesize+"\n"+
                                      "current_position:"+f.current_position+"\n"+
                                      "path_name:"+f.path_name+"\n"+
                                      "storage_frame_work:"+f.storage_frame_work+"\n"
                                      ;
                        }

                        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(c);
                        builder.
                                setMessage(
                                        "  ------------ MSG ------------  \n"+
                                        "id:"+m.id+"\n"+
                                        "message_id:"+m.message_id+"\n"+
                                        "direction:"+m.direction+"\n"+
                                        "state:"+m.state+"\n"+
                                        "read:"+m.read+"\n"+
                                        "msg_version:"+m.msg_version+"\n"+
                                        "msg_at_relay:"+m.msg_at_relay+"\n"+
                                        "sent_push:"+m.sent_push+"\n"+
                                        "resend_count:"+m.resend_count+"\n"+
                                        "send_retries:"+m.send_retries+"\n"+
                                        "is_new:"+m.is_new+"\n"+
                                        "msg_id_hash:"+m.msg_id_hash+"\n"+
                                        "msg_idv3_hash:"+m.msg_idv3_hash+"\n"+
                                        "sent_timestamp:"+m.sent_timestamp+"\n"+
                                        "sent_timestamp_ms:"+m.sent_timestamp_ms+"\n"+
                                        "sent_timestamp:"+long_date_time_format_or_empty(m.sent_timestamp)+"\n"+
                                        "rcvd_timestamp:"+m.rcvd_timestamp+"\n"+
                                        "rcvd_timestamp_ms:"+m.rcvd_timestamp_ms+"\n"+
                                        "rcvd_timestamp:"+long_date_time_format_or_empty(m.rcvd_timestamp)+"\n"+
                                        "TOX_MESSAGE_TYPE:"+m.TOX_MESSAGE_TYPE+"\n"+
                                        "  ------------ FTM ------------  \n"+
                                        "ft_outgoing_queued:"+m.ft_outgoing_queued+"\n"+
                                        "ft_outgoing_started:"+m.ft_outgoing_started+"\n"+
                                        "ft_accepted:"+m.ft_accepted+"\n"+
                                        "storage_frame_work:"+m.storage_frame_work+"\n"+
                                        "filetransfer_id:"+m.filetransfer_id+"\n"+
                                        "filedb_id:"+m.filedb_id+"\n"+
                                        "filename_fullpath:"+m.filename_fullpath+"\n"+
                                        "  ------------ FTR ------------  \n"+
                                        ft_data
                                ).
                                setTitle("Filetransfer Info").
                                setCancelable(false).
                                setPositiveButton("OK", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                }).
                                setNegativeButton("Cancel", new DialogInterface.OnClickListener()
                                {
                                    public void onClick(DialogInterface dialog, int id)
                                    {
                                        dialog.dismiss();
                                    }
                                });

                        final AlertDialog alert = builder.create();
                        alert.show();
                        // @formatter:on
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }

                MainActivity.selected_messages.clear();
                MainActivity.selected_messages_incoming_file.clear();
                MainActivity.selected_messages_text_only.clear();

                try
                {
                    // need to redraw all items again here, to remove the selections
                    MainActivity.message_list_fragment.adapter.redraw_all_items();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }
    }

    static void save_selected_messages(Context c)
    {
        ProgressDialog progressDialog2 = null;

        // KHANDAQ (user video 17.08): nothing selected, nothing to export. The buttons in a fading
        // ActionMode bar stay tappable for the whole ~200 ms animation, and by then
        // onDestroyActionMode has already cleared the selection — so a tap landing there used to
        // spin up a progress dialog over an empty list and finish with "files exported to:" and no
        // path. Refuse the run instead of performing a no-op that reports success.
        if (MainActivity.selected_messages_incoming_file.isEmpty())
        {
            Log.i(TAG, "save_selected_messages: nothing selected, ignoring");
            return;
        }

        try
        {
            try
            {
                progressDialog2 = ProgressDialog.show(c, "", "exporting Messages ...");
                progressDialog2.setCanceledOnTouchOutside(false);
                progressDialog2.setOnCancelListener(new DialogInterface.OnCancelListener()
                {
                    @Override
                    public void onCancel(DialogInterface dialog)
                    {
                    }
                });
            }
            catch (Exception e3)
            {
                e3.printStackTrace();
                Log.i(TAG, "save_selected_messages:EE1:" + e3.getMessage());
            }

            new MainActivity.save_selected_messages_asynchtask(c, progressDialog2).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "save_selected_messages:EE2:" + e.getMessage());
        }
    }

    static boolean get_message_in_db_sent_push_is_read(final String friend_pubkey, final long sent_timestamp)
    {
        boolean ret = false;
        try
        {
            Message m = (Message) orma.selectFromMessage().
                    tox_friendpubkeyEq(friend_pubkey).
                    sent_timestampBetween(sent_timestamp - PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev,
                                          sent_timestamp + PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after).
                    directionEq(1).
                    orderBySent_timestampAsc().
                    limit(1).toList().get(0);

            return m.read;
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }

        return ret;
    }

    static void update_message_in_db_sent_push_set(final String friend_pubkey, final long sent_timestamp)
    {
        try
        {
            // KHANDAQ: no sent_pushEq(0) filter anymore — a wake ping can be re-sent with backoff while the
            // message stays undelivered, so we must also find rows already pushed >=1 time to bump their counter.
            Message m = (Message) orma.selectFromMessage().
                    tox_friendpubkeyEq(friend_pubkey).
                    sent_timestampBetween(sent_timestamp - PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev,
                                          sent_timestamp + PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after).
                    directionEq(1).
                    orderBySent_timestampAsc().
                    limit(1).toList().get(0);

            // Log.i(TAG, "update_message_in_db_sent_push_set:ts=" + sent_timestamp + " m=" + m);

            // KHANDAQ: sent_push doubles as the wake-attempt counter — increment, not set-to-1, so
            // resend_push_for_v3_messages can space retries by count (backoff) and cap them.
            final int next_push_count = m.sent_push + 1;

            orma.updateMessage().
                    tox_friendpubkeyEq(friend_pubkey).
                    idEq(m.id).
                    sent_push(next_push_count).
                    execute();

            m.sent_push = next_push_count;

            update_single_message(m, true);
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    /**
     * KHANDAQ (0.2.64): the outgoing message a wake sent at about sent_timestamp is for, found as
     * update_message_in_db_sent_push_set finds the one it counts the wake for; null when there is none.
     */
    static Message outgoing_message_for_wake(final String friend_pubkey, final long sent_timestamp)
    {
        try
        {
            final List<Message> found = orma.selectFromMessage().
                    tox_friendpubkeyEq(friend_pubkey).
                    sent_timestampBetween(sent_timestamp - PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_prev,
                                          sent_timestamp + PUSH_URL_TRIGGER_GET_MESSAGE_FOR_delta_ms_after).
                    directionEq(1).
                    orderBySent_timestampAsc().
                    limit(1).toList();
            return ((found == null) || found.isEmpty()) ? null : found.get(0);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (0.2.56): after the wake for its slot (PushBackoffPolicy.slotToSend), a message waits for the slot
     * after it. Never moves a message back: another wake may have moved it further meanwhile.
     */
    static void update_message_in_db_sent_push_after_slot(final long message_id, final int slot)
    {
        try
        {
            orma.updateMessage().
                    idEq(message_id).
                    sent_pushLt(slot + 1).
                    sent_push(slot + 1).
                    execute();

            final Message m = (Message) orma.selectFromMessage().
                    idEq(message_id).
                    toList().get(0);

            update_single_message(m, true);
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    static void send_msgv3_high_level_ack(final long friend_number, String msgV3hash_hex_string)
    {
        if (msgV3hash_hex_string.length() < TOX_HASH_LENGTH)
        {
            return;
        }
        ByteBuffer hash_bytes = hexstring_to_bytebuffer(msgV3hash_hex_string);

        long t_sec = (System.currentTimeMillis() / 1000);
        long res = MainActivity.tox_messagev3_friend_send_message(friend_number, TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK.value,
                                                                  "_", hash_bytes, t_sec);
    }

    // KHANDAQ (#1): read-ACKs (msgV3 hash) that arrived BEFORE their outgoing row was committed.
    // With both peers online the ACK races the insert on the UI thread; the old code did a synchronous
    // lookup on the tox thread, threw on the empty list, and lost the ACK forever — the message then
    // fell back to a clock. We now stash such ACKs (hash → ACK receive timestamp, seconds) and apply
    // them from insert_into_message_db when the row finally lands.
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> pending_incoming_msgv3_acks =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Called from insert_into_message_db for a freshly-inserted outgoing message: if a read-ACK for
     *  its msgV3 hash already arrived, apply it now so it shows ✓✓ instead of a clock. */
    static boolean consume_pending_msgv3_ack(final Message m)
    {
        if (m == null || m.direction != 1 || m.msg_idv3_hash == null || m.msg_idv3_hash.isEmpty())
        {
            return false;
        }
        final Long ackTs = pending_incoming_msgv3_acks.remove(m.msg_idv3_hash);
        if (ackTs == null)
        {
            return false;
        }
        m.rcvd_timestamp = (ackTs > 0) ? ackTs * 1000 : System.currentTimeMillis();
        m.read = true;
        return true;
    }

    static void process_msgv3_high_level_ack(final long friend_number, String msgV3hash_hex_string, long message_timestamp)
    {
        // KHANDAQ (crash hotfix): a HIGH_LEVEL_ACK can arrive with NO msgV3 hash (msgV3hash_bin == null in
        // receive_incoming_message → hex string stays null). ConcurrentHashMap forbids a null key, so the
        // put() below crashed the app (NPE on the main thread) on every such incoming ACK. An ACK with no
        // hash can't be correlated to any row anyway → nothing to do.
        if (msgV3hash_hex_string == null || msgV3hash_hex_string.isEmpty())
        {
            return;
        }

        final String friend_pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);

        // Register the ACK FIRST, then look up the row. This closes the race window: if the row isn't
        // committed yet, insert_into_message_db will consume this pending entry when it lands; if it
        // already exists, we consume the entry here. Cheap guard against unbounded growth.
        if (pending_incoming_msgv3_acks.size() > 500)
        {
            pending_incoming_msgv3_acks.clear();
        }
        pending_incoming_msgv3_acks.put(msgV3hash_hex_string, message_timestamp);

        Message m = null;
        try
        {
            final java.util.List<Message> list = orma.selectFromMessage().
                    msg_idv3_hashEq(msgV3hash_hex_string).
                    tox_friendpubkeyEq(friend_pubkey).
                    directionEq(1).
                    orderByIdDesc().
                    toList();
            if (!list.isEmpty())
            {
                m = list.get(0);
            }
        }
        catch (Exception e)
        {
            return; // leave the pending entry for insert_into_message_db to pick up
        }

        if (m == null)
        {
            return; // row not committed yet → applied on insert
        }

        // Row exists → drop the pending entry (also handles duplicate/resent ACKs for already-read rows).
        pending_incoming_msgv3_acks.remove(msgV3hash_hex_string);
        if (m.read)
        {
            return;
        }

        final Message m2 = m;
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (message_timestamp > 0)
                    {
                        m2.rcvd_timestamp = message_timestamp * 1000;
                    }
                    else
                    {
                        m2.rcvd_timestamp = System.currentTimeMillis();
                    }
                    m2.read = true;
                    HelperMessage.update_message_in_db_read_rcvd_timestamp_rawmsgbytes(m2);
                    HelperMessage.update_single_message(m2, true);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    static void sync_messagev2_answer(ByteBuffer raw_message_buf_wrapped, long friend_number, ByteBuffer msg_id_buffer, String real_sender_as_hex_string, String msg_id_as_hex_string_wrapped)
    {
        // we got an "msg receipt" from the relay
        // Log.i(TAG, "friend_sync_message_v2_cb:TOX_FILE_KIND_MESSAGEV2_ANSWER");
        final String message_id_hash_as_hex_string = msg_id_as_hex_string_wrapped;

        try
        {
            // Log.i(TAG, "friend_sync_message_v2_cb:message_id_hash_as_hex_string=" + message_id_hash_as_hex_string +
            //            " friendpubkey=" + real_sender_as_hex_string);

            final List<com.zoffcc.applications.sorm.Message> mlist = orma.selectFromMessage().
                    msg_id_hashEq(message_id_hash_as_hex_string).
                    tox_friendpubkeyEq(real_sender_as_hex_string).
                    directionEq(1).
                    readEq(false).
                    toList();

            if (mlist.size() > 0)
            {
                final Message m = (Message) mlist.get(0);

                if (m != null)
                {
                    Runnable myRunnable = new Runnable()
                    {
                        @Override
                        public void run()
                        {
                            try
                            {
                                long msg_wrapped_sec = MainActivity.tox_messagev2_get_ts_sec(raw_message_buf_wrapped);
                                long msg_wrapped_ms = MainActivity.tox_messagev2_get_ts_ms(raw_message_buf_wrapped);
                                m.raw_msgv2_bytes = "";
                                m.rcvd_timestamp = (msg_wrapped_sec * 1000) + msg_wrapped_ms;
                                m.read = true;
                                update_message_in_db_read_rcvd_timestamp_rawmsgbytes(m);
                                m.resend_count = 2;
                                update_message_in_db_resend_count(m);
                                update_single_message(m, true);
                            }
                            catch (Exception e)
                            {
                                e.printStackTrace();
                            }
                            send_friend_msg_receipt_v2_wrapper(friend_number, 4, msg_id_buffer,
                                                               (System.currentTimeMillis() / 1000));
                        }
                    };

                    if (main_handler_s != null)
                    {
                        main_handler_s.post(myRunnable);
                    }
                    return;
                }
            }
        }
        catch (Exception e)
        {
        }

        send_friend_msg_receipt_v2_wrapper(friend_number, 4, msg_id_buffer, (System.currentTimeMillis() / 1000));
    }
}
