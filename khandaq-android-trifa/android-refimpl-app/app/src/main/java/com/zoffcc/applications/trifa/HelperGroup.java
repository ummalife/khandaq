/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2022 Zoff <zoff@zoff.cc>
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

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import id.zelory.compressor.Compressor;

import static com.zoffcc.applications.trifa.CombinedFriendsAndConferences.COMBINED_IS_CONFERENCE;
import static com.zoffcc.applications.trifa.CombinedFriendsAndConferences.COMBINED_IS_GROUP;
import static com.zoffcc.applications.trifa.GroupMessageListActivity.NGC_VIDEO_ICON_STATE_ACTIVE;
import static com.zoffcc.applications.trifa.GroupMessageListActivity.NGC_VIDEO_ICON_STATE_INCOMING;
import static com.zoffcc.applications.trifa.GroupMessageListActivity.lookup_ngc_incoming_video_peer_list;
import static com.zoffcc.applications.trifa.GroupMessageListActivity.ml_video_icon;
import static com.zoffcc.applications.trifa.HelperFiletransfer.get_incoming_filetransfer_local_filename;
import static com.zoffcc.applications.trifa.HelperFiletransfer.save_group_incoming_file;
import static com.zoffcc.applications.trifa.HelperGeneric.bytebuffer_to_hexstring;
import static com.zoffcc.applications.trifa.HelperGeneric.bytes_to_hex;
import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;
import static com.zoffcc.applications.trifa.HelperGeneric.is_valid_tox_public_key;
import static com.zoffcc.applications.trifa.HelperGeneric.fourbytes_of_long_to_hex;
import static com.zoffcc.applications.trifa.HelperGeneric.io_file_copy;
import static com.zoffcc.applications.trifa.HelperGeneric.update_savedata_file_wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.utf8_string_from_bytes_with_padding;
import static com.zoffcc.applications.trifa.HelperMsgNotification.change_msg_notification;
import static com.zoffcc.applications.trifa.MainActivity.PREF__conference_show_system_messages;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_activity_s;
import static com.zoffcc.applications.trifa.MainActivity.group_message_list_activity;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_by_chat_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_chat_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_privacy_state;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_topic_lock;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_founder_set_password;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_founder_set_privacy_state;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_founder_set_topic_lock;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_new;
import static com.zoffcc.applications.trifa.HelperRelay.have_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.invite_to_group_own_relay;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_topic;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_set_topic;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_invite_friend;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_is_connected;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_mod_set_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_disconnect;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_leave;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_reconnect;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_offline_peer_count;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_count;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_savedpeer_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_peerlist;
import static com.zoffcc.applications.trifa.HelperFriend.format_group_peer_list_display_name;
import static com.zoffcc.applications.trifa.HelperFriend.lookup_friendlist_by_pubkey;
import static com.zoffcc.applications.trifa.MainActivity.PREF__messageview_paging;
import static com.zoffcc.applications.trifa.ToxVars.GC_MAX_SAVED_PEERS;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_grouplist;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_name_safe;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_peer_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_set_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_private_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_message;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GROUP_ID_LENGTH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_connection_status;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_name;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_toxid;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_GROUP_HISTORY_SYNC_DOUBLE_INTERVAL_SECS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_ADD;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_FILENAME_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.UINT32_MAX_JAVA;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_FILE_DIR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_for_battery_savings_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_showing_anygroupview;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.ToxVars.TOX_ERR_GROUP_INVITE_FRIEND;
import static com.zoffcc.applications.trifa.ToxVars.TOX_ERR_GROUP_NEW;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_CHAT_ID_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_MAX_GROUP_NAME_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_MAX_TOPIC_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_MAX_PART_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_PEER_PUBLIC_KEY_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_HASH_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_FILENAME_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILESIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILE_AND_HEADER_SIZE;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class HelperGroup
{
    private static final String TAG = "trifa.Hlp.Group";

    static void add_group_wrapper(final long friend_number, long group_num, String group_identifier_in, final int a_TOX_GROUP_PRIVACY_STATE)
    {
        if (group_num < 0)
        {
            Log.d(TAG, "add_group_wrapper:ERR:group number less than zero:" + group_num);
            return;
        }

        String group_identifier = group_identifier_in;


        if (group_num >= 0)
        {
            new_or_updated_group(group_num, HelperFriend.tox_friend_get_public_key__wrapper(friend_number),
                                 group_identifier_in, a_TOX_GROUP_PRIVACY_STATE);
        }
        else
        {
            //HelperGeneric.logI(TAG, "add_conference_wrapper:error=" + conference_num + " joining conference");
        }

        // save tox savedate file
        HelperGeneric.update_savedata_file_wrapper_async();
        // KHANDAQ (0.2.64): a group joined or created: friends online learn our presence in it (190/02).
        PushPreviewPeers.groupsChanged();
    }

    /**
     * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): what the row of a group keeps of its privacy: toxcore's
     * once the group synced here; before that toxcore says its default (public), which is not the group's, so a row
     * keeps what it had, and a new one keeps none (PRIVACY_UNKNOWN). The privacy callback and the self join write the
     * group's own once its state came.
     */
    static int privacy_to_store(final boolean synced, final int from_tox, final int stored)
    {
        return synced ? from_tox : stored;
    }

    static void new_or_updated_group(long group_num, String who_invited_public_key, String group_identifier, int privacy_state_in)
    {
        final boolean synced_here = group_synced(group_num);
        // KHANDAQ (inbox #74): our key in the group, among the keys we have had in it (OwnGroupKeys): a group created,
        // joined, joined again, or loaded at a start, all of which come here.
        note_own_group_key(group_num, group_identifier);
        try
        {
            // HelperGeneric.logI(TAG, "new_or_updated_group:" + "group_num=" + group_identifier);
            final GroupDB conf2 = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).toList().get(0);
            final int privacy_state = privacy_to_store(synced_here, privacy_state_in, conf2.privacy_state);
            // group already exists -> update and connect
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    privacy_state(privacy_state).
                    tox_group_number(group_num).execute();

            try
            {
                HelperGeneric.logI(TAG, "new_or_updated_group:*update*");
                final GroupDB conf3 = (GroupDB) orma.selectFromGroupDB().
                        group_identifierEq(group_identifier.toLowerCase()).toList().get(0);
                // update or add to "friendlist"
                CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
                cc.is_friend = COMBINED_IS_GROUP;
                cc.group_item = (GroupDB) GroupDB.deep_copy(conf3);
                MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
            }
            catch (Exception e3)
            {
                HelperGeneric.logI(TAG, "new_or_updated_group:EE3:" + e3.getMessage());
                // e3.printStackTrace();
            }

            if (is_group_active(group_identifier) && !is_group_we_left(group_identifier))
            {
                reconnect_group_if_disconnected(group_num, group_identifier);
            }
            sync_group_peers_from_tox_to_db(group_num);

            return;
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            HelperGeneric.logI(TAG, "new_or_updated_group:EE1:" + e.getMessage());

            // conference is new -> add
            try
            {
                String group_topic = "";
                try
                {
                    group_topic = tox_group_get_name(group_num);
                    HelperGeneric.logI(TAG, "new_or_updated_group:group_topic=" + group_topic);
                    if (group_topic == null)
                    {
                        group_topic = "";
                    }
                }
                catch (Exception e6)
                {
                    e6.printStackTrace();
                    HelperGeneric.logI(TAG, "new_or_updated_group:EE6:" + e6.getMessage());
                }

                GroupDB conf_new = new GroupDB();
                conf_new.group_identifier = group_identifier;
                conf_new.who_invited__tox_public_key_string = who_invited_public_key;
                conf_new.peer_count = -1;
                conf_new.own_peer_number = -1;
                conf_new.privacy_state = privacy_to_store(synced_here, privacy_state_in, AirGroupModel.PRIVACY_UNKNOWN);
                conf_new.group_active = true;
                conf_new.tox_group_number = group_num;
                conf_new.name = get_group_display_name(group_identifier, group_topic);
                // KHANDAQ (0.2.57, review): Khandaq Community given a row again after its profile was imported or
                // restored keeps its notification switch as it was (CommunityAutoJoin.mutesNewRow).
                // KHANDAQ (sounds v2, 30.11): the mute the profile keeps for Khandaq Community, and the old switch
                // beside it.
                conf_new.muted_until = CommunityAutoJoin.mutesNewRow(group_identifier);
                conf_new.notification_silent = ChatMute.isForever(conf_new.muted_until);
                //
                orma.insertIntoGroupDB(conf_new);
                HelperGeneric.logI(TAG, "new_or_updated_group:+ADD+");
                // KHANDAQ (task 31, docs/AUTO-DELETE.md section 10): a group this device did not hold begins with the
                // default timer as our own.
                AutoDeleteGroup.beginsWithDefault(group_identifier);

                try
                {
                    CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
                    cc.is_friend = COMBINED_IS_GROUP;
                    cc.group_item = (GroupDB) GroupDB.deep_copy(conf_new);
                    HelperGeneric.logI(TAG, "new_or_updated_group:EE4__:" + MainActivity.friend_list_fragment + " " + cc);
                    if (MainActivity.friend_list_fragment != null)
                    {
                        MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
                    }
                }
                catch (Exception e4)
                {
                    e4.printStackTrace();
                    // HelperGeneric.logI(TAG, "new_or_updated_group:EE4:" + e4.getMessage());
                }

                return;
            }
            catch (Exception e1)
            {
                e1.printStackTrace();
                HelperGeneric.logI(TAG, "new_or_updated_group:EE2:" + e1.getMessage());
            }
        }
    }

    static void update_group_in_friendlist(long group_num)
    {
        try
        {
            if (MainActivity.friend_list_fragment == null)
            {
                return;
            }

            final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
            HelperGeneric.logI(TAG, "new_or_updated_group:*update*");
            final GroupDB conf3 = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).toList().get(0);
            // update in "friendlist"
            CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
            cc.is_friend = COMBINED_IS_GROUP;
            cc.group_item = (GroupDB) GroupDB.deep_copy(conf3);
            MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
        }
        catch (Exception e3)
        {
            HelperGeneric.logI(TAG, "update_group_in_friendlist:EE3:" + e3.getMessage());
        }
    }

    public static long tox_group_by_groupid__wrapper(@NonNull String group_id_string)
    {
        // KHANDAQ (QA live, F11): a group we left is gone for the app at once, also while toxcore keeps it for its
        // leave notice (GroupPendingLeaves). Before, toxcore deleted it on the next tox_iterate.
        if (GroupPendingLeaves.holdsChatId(group_id_string))
        {
            return -1;
        }
        ByteBuffer group_id_buffer = ByteBuffer.allocateDirect(GROUP_ID_LENGTH);
        byte[] data = HelperGeneric.hex_to_bytes(group_id_string.toUpperCase());
        group_id_buffer.put(data);
        group_id_buffer.rewind();

        long res = tox_group_by_chat_id(group_id_buffer);
        if (res == UINT32_MAX_JAVA)
        {
            return -1;
        }
        else if (res < 0)
        {
            return -1;
        }
        else
        {
            return res;
        }
    }

    public static String tox_group_by_groupnum__wrapper(long groupnum)
    {
        try
        {
            ByteBuffer groupid_buf = ByteBuffer.allocateDirect(GROUP_ID_LENGTH * 2);
            if (tox_group_get_chat_id(groupnum, groupid_buf) == 0)
            {
                byte[] groupid_buffer = new byte[GROUP_ID_LENGTH];
                groupid_buf.get(groupid_buffer, 0, GROUP_ID_LENGTH);
                return bytes_to_hex(groupid_buffer);
            }
            else
            {
                return null;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return null;
        }
    }

    private static Boolean tox_group_extended_state_jni_supported = null;

    public static boolean is_tox_group_extended_state_jni_supported()
    {
        if (tox_group_extended_state_jni_supported != null)
        {
            return tox_group_extended_state_jni_supported;
        }

        try
        {
            tox_group_get_topic_lock(-1);
            tox_group_extended_state_jni_supported = Boolean.TRUE;
        }
        catch (UnsatisfiedLinkError e)
        {
            tox_group_extended_state_jni_supported = Boolean.FALSE;
            Log.w(TAG, "group topic/privacy/password JNI unavailable in native lib");
        }

        return tox_group_extended_state_jni_supported;
    }

    public static int tox_group_get_topic_lock__wrapper(final long group_num)
    {
        if (!is_tox_group_extended_state_jni_supported())
        {
            return -99;
        }

        try
        {
            return tox_group_get_topic_lock(group_num);
        }
        catch (UnsatisfiedLinkError e)
        {
            tox_group_extended_state_jni_supported = Boolean.FALSE;
            Log.w(TAG, "tox_group_get_topic_lock unavailable in native lib");
            return -99;
        }
    }

    public static int tox_group_founder_set_topic_lock__wrapper(final long group_num, final int topic_lock)
    {
        if (!is_tox_group_extended_state_jni_supported())
        {
            return -99;
        }

        try
        {
            return tox_group_founder_set_topic_lock(group_num, topic_lock);
        }
        catch (UnsatisfiedLinkError e)
        {
            tox_group_extended_state_jni_supported = Boolean.FALSE;
            Log.w(TAG, "tox_group_founder_set_topic_lock unavailable in native lib");
            return -99;
        }
    }

    public static int tox_group_founder_set_privacy_state__wrapper(final long group_num, final int privacy_state)
    {
        if (!is_tox_group_extended_state_jni_supported())
        {
            return -99;
        }

        try
        {
            return tox_group_founder_set_privacy_state(group_num, privacy_state);
        }
        catch (UnsatisfiedLinkError e)
        {
            tox_group_extended_state_jni_supported = Boolean.FALSE;
            Log.w(TAG, "tox_group_founder_set_privacy_state unavailable in native lib");
            return -99;
        }
    }

    public static int tox_group_founder_set_password__wrapper(final long group_num, @Nullable final String password)
    {
        if (!is_tox_group_extended_state_jni_supported())
        {
            return -99;
        }

        try
        {
            return tox_group_founder_set_password(group_num, password);
        }
        catch (UnsatisfiedLinkError e)
        {
            tox_group_extended_state_jni_supported = Boolean.FALSE;
            Log.w(TAG, "tox_group_founder_set_password unavailable in native lib");
            return -99;
        }
    }

    static boolean is_viewing_group_message_list(final String group_identifier)
    {
        if ((group_identifier == null) || (group_message_list_activity == null))
        {
            return false;
        }
        final String current = group_message_list_activity.get_current_group_id();
        if (current == null)
        {
            return false;
        }
        return current.equalsIgnoreCase(group_identifier);
    }

    static boolean shouldRefreshGroupMessageList(final GroupMessage m, final boolean update_group_view_flag)
    {
        return update_group_view_flag || is_viewing_group_message_list(m.group_identifier);
    }

    static long insert_into_group_message_db(final GroupMessage m, final boolean update_group_view_flag)
    {
        if (!GroupMessageLayoutHelper.isRenderableMessageForDb(m))
        {
            HelperGeneric.logI(TAG, "insert_into_group_message_db:skip empty message");
            return -1;
        }
        // KHANDAQ (tester 21.11, 8256/8261): a message deleted here is not stored again, whichever way it came. The
        // receive paths ask before their side effects (a notification, a file written); this holds for any other.
        if (HelperMessageDelete.isDeletedGroupRow(m))
        {
            HelperGeneric.logI(TAG, "insert_into_group_message_db:deleted here, not stored again");
            return -1;
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 2): nor a member's text that came after its end,
        // whichever way it came.
        if (AutoDeleteGroup.refuses(m))
        {
            HelperGeneric.logI(TAG, "insert_into_group_message_db:past its auto-delete end, not stored");
            return -1;
        }

        // KHANDAQ (owner, 28.11): the reply of a member's file may have come before its row (HelperFileReply).
        HelperFileReply.consumeWaitingGroup(m);
        // KHANDAQ (inbox #137): the full picture of a preview a new member got takes its place.
        NewMemberHistoryClient.beforeInsert(m);
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the written time of a member's text that came
        // before it.
        GroupWrittenTime.beforeInsert(m, System.currentTimeMillis());
        // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11): and its author's signature (02 51).
        GroupLiveSignature.beforeInsert(m, System.currentTimeMillis());
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8): where it stands, once, whichever way it came.
        ForumTopicPlaces.beforeInsert(m);
        // KHANDAQ (GRP-16, rule 9): an event taken, by the role toxcore gives its author now, is stored as one.
        ForumTopics.beforeInsert(m);
        // KHANDAQ (GRP-16, 12.15): read as it comes where its place is on screen, unread in another place of the group.
        ForumTopicScreens.readOnScreen(m);
        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3): a message of a member hidden here, whichever
        // way it came, is kept read and is not put into the log on screen; ChatBadgeBook makes no mark of it.
        final boolean hidden_author = GroupHiddenMembers.hides(m);
        if (hidden_author)
        {
            m.is_new = false;
        }
        long row_id = orma.insertIntoGroupMessage(m);
        // KHANDAQ (task 19 B): an unread mention of us, by our key, whichever way the message came.
        ChatBadgeBook.groupMessageStored(m, row_id);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6): its auto-delete end: ours by our own timer (a text with
        // its id sends it now), a member's by the end that waited for it.
        AutoDeleteGroup.inserted(m, row_id);

        try
        {
            if ((row_id != -1) && !hidden_author && (shouldRefreshGroupMessageList(m, update_group_view_flag)))
            {
                // KHANDAQ (task 31): a line of our own auto-delete timer shows all the same (AutoDeleteGroup.isLine).
                if ((!should_show_group_system_messages(m.group_identifier)) &&
                    (m.tox_group_peer_pubkey.equals(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)) && !AutoDeleteGroup.isLine(m))
                {
                    // HINT: dont show system message because of user PREF / community policy
                }
                else
                {
                    add_single_group_message_from_messge_id(row_id, true);
                }
            }

            return row_id;
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return row_id;
        }
    }

    /**
     * KHANDAQ (task 48): the rows stored for the group on the screen go to its log through this one thread, one after
     * the other, in the order they were stored (add_single_group_message_from_messge_id), as a person's do
     * (HelperMessage.add_single_message_from_messge_id). A thread of its own for each, as before, started 500 threads
     * for the 500 texts of a group's history sync, each of them waiting for the log while the group was not open.
     */
    private static final java.util.concurrent.ExecutorService GROUP_ROW_ADDS =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                final Thread thread = new Thread(runnable, "kq-group-row-adds");
                thread.setDaemon(true);
                return thread;
            });

    public static void add_single_group_message_from_messge_id(final long message_id, final boolean force)
    {
        // KHANDAQ (task 48): the rows stored with this one wait for the log no longer than it does.
        final long until = android.os.SystemClock.uptimeMillis() + HelperMessage.ROW_WAITS_MS;
        try
        {
            GROUP_ROW_ADDS.execute(new Runnable()
            {
                @Override
                public void run()
                {
                    if (message_id != -1)
                    {
                        try
                        {
                            GroupMessage m = (GroupMessage) orma.selectFromGroupMessage().idEq(message_id).orderByIdDesc().get(0);

                            if (m.id != -1)
                            {
                                if ((force) || (MainActivity.update_all_messages_global_timestamp +
                                                MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS <
                                                System.currentTimeMillis()))
                                {
                                    if (MainActivity.group_message_list_fragment == null)
                                    {
                                        long loop = 0;
                                        // KHANDAQ (task 48): and no longer than 8 s after the row was stored.
                                        while ((loop < 40) && (android.os.SystemClock.uptimeMillis() < until))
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

                                            if (MainActivity.group_message_list_fragment != null)
                                            {
                                                break;
                                            }
                                        }
                                    }

                                    if (MainActivity.group_message_list_fragment != null)
                                    {
                                        // KHANDAQ (GRP-16): the log of a place of a group takes the rows of that
                                        // place alone (General's, a topic's); the group and its feed take every one.
                                        if (MainActivity.group_message_list_fragment.current_group_id.toLowerCase().equals(
                                                m.group_identifier.toLowerCase())
                                            && MainActivity.group_message_list_fragment.current_place.shows(
                                                    m.forum_topic))
                                        {
                                            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a part of a whole stands at
                                            // its first alone, which shows the whole's words: read here, off the
                                            // log's lock, which its main thread takes (modify_message).
                                            if (GroupWholeShown.one(m) == null)
                                            {
                                                return;
                                            }
                                            MainActivity.update_all_messages_global_timestamp = System.currentTimeMillis();
                                            MainActivity.group_message_list_fragment.add_message(m);
                                            // KHANDAQ (task 50, 7.1): a part of a whole of ours that waits shows the
                                            // whole as its parts again.
                                            if (GroupWholeShown.waits(m))
                                            {
                                                MainActivity.group_message_list_fragment.whole_shown_again(
                                                        m.whole_first);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        catch (Exception e2)
                        {
                        }
                    }
                }
            });
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): task on the worker that hands the rows stored to the open log, after
     * the rows handed to it before (add_single_group_message_from_messge_id): a whole drawn again comes after its rows.
     */
    static void after_group_row_adds(final Runnable task)
    {
        try
        {
            GROUP_ROW_ADDS.execute(task);
        }
        catch (Exception e)
        {
            Log.i(TAG, "after_group_row_adds:EE:" + e.getMessage());
        }
    }

    public static String tox_group_peer_get_name__wrapper(String group_identifier, String group_peer_pubkey)
    {
        return tox_group_peer_get_name__wrapper(group_identifier, group_peer_pubkey, -1L);
    }

    /**
     * Whether name is no name but a label made of the member's key: the bare end of the key (what older versions
     * stored and send for an author they do not know) or a fallback label "Member #A1B2C3" (docs/NAMES.md §5.2).
     */
    static boolean is_short_hex_peer_id(final String name, final String peer_pubkey)
    {
        if (name == null || peer_pubkey == null || name.isEmpty())
        {
            return false;
        }
        return name.equalsIgnoreCase(HelperFriend.peer_pubkey_short_id(peer_pubkey))
               || NameRules.isKeyLabel(name, peer_pubkey);
    }

    /**
     * KHANDAQ (docs/NAMES.md §5): a member's name as it arrived (toxcore, the peer table, a message row, a history
     * packet) to what is shown: cleaned, or "" when it is a label of the key or cleans to nothing.
     */
    static String clean_group_peer_name(@Nullable final String raw, @Nullable final String peer_pubkey)
    {
        if (raw == null || "-1".equals(raw.trim()) || is_short_hex_peer_id(raw.trim(), peer_pubkey))
        {
            return "";
        }
        final String cleaned = NameRules.sanitizeIncomingName(raw);
        return is_short_hex_peer_id(cleaned, peer_pubkey) ? "" : cleaned;
    }

    private static String pick_non_hex_group_peer_name(final String candidate, final String peer_pubkey)
    {
        final String cleaned = clean_group_peer_name(candidate, peer_pubkey);
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * KHANDAQ (docs/NAMES.md §5, §9): who a group entry is from, as shown: the member's name as the group knows it
     * now by key, else the name the entry kept, both cleaned; null when neither is a name (the caller shows
     * {@link HelperFriend#member_fallback_label}).
     */
    @Nullable
    static String group_entry_author_name(@Nullable final String group_identifier, @Nullable final String peer_pubkey,
                                          @Nullable final String kept_raw)
    {
        String now = null;
        try
        {
            if (group_identifier != null && peer_pubkey != null)
            {
                now = tox_group_peer_get_name__wrapper(group_identifier, peer_pubkey);
            }
        }
        catch (Throwable ignored)
        {
            // Not in the peer list now, or no toxcore to ask (a unit test without the native library): the name the
            // entry kept.
        }
        if (now != null && !now.isEmpty() && !"-1".equals(now) && !is_short_hex_peer_id(now, peer_pubkey))
        {
            return now;
        }
        final String kept = clean_group_peer_name(kept_raw, peer_pubkey);
        return kept.isEmpty() ? null : kept;
    }

    /**
     * KHANDAQ (02.12.2026, inbox #115): who a group entry is from, as the chat list and the notification name them
     * ({@link #tox_group_peer_get_name__wrapper}): named, a name of {@link #group_entry_author_name}, else the label of
     * the member's key ("Member #A1B2C3", docs/NAMES.md §5.2); null only for an entry with neither a name nor a key,
     * which the transcript calls "A member".
     */
    @Nullable
    static String group_entry_author_label(@Nullable final String named, @Nullable final String peer_pubkey)
    {
        if (named != null && !named.isEmpty())
        {
            return named;
        }
        return is_valid_group_peer_pubkey(peer_pubkey) ? HelperFriend.member_fallback_label(peer_pubkey) : null;
    }

    /**
     * KHANDAQ (0.2.63): the name a text or a file of the group's history goes out under (send_ngch_syncmsg,
     * send_ngch_syncfile). It was the name the author has now only, and for an author the group does not know now
     * (not in the group, no row in the peer table, no friend) that is the end of the key (peer_pubkey_short_id),
     * while the entry kept the name the author had when it came (tox_group_peername). QA-Live of 0.2.63: the
     * iPhone took a text of Windows again from this history as "0F2652", next to its live copy as "QA A".
     */
    static String history_sync_author_name(final GroupMessage m)
    {
        // KHANDAQ (docs/NAMES.md §5.2, §9): the member's own name by key (toxcore's now, else its row), cleaned; never
        // the alias a contact has on this device only (the display wrapper's fallback), nor a label of the key.
        final String own = group_peer_name_to_keep(m.group_identifier, m.tox_group_peer_pubkey, -1);
        final String clean = clean_group_peer_name(own, m.tox_group_peer_pubkey);
        return pick_history_sync_author_name(clean.isEmpty() ? own : clean, m.tox_group_peername,
                                             m.tox_group_peer_pubkey);
    }

    /**
     * KHANDAQ (docs/NAMES.md §1): the name the author of a group entry gave themselves, cleaned, for a text that goes
     * to people; never the alias a contact has on this device only, nor a label of the key. "" when there is none.
     */
    static String own_author_name(final GroupMessage m)
    {
        String own = null;
        try
        {
            own = history_sync_author_name(m);
        }
        catch (Throwable ignored)
        {
            // No toxcore to ask (a unit test without the native library): the name the entry kept.
        }
        return clean_group_peer_name(own != null ? own : m.tox_group_peername, m.tox_group_peer_pubkey);
    }

    /** The name now, unless it is empty or the end of the key only; then the name the entry kept, if that is a name. */
    static String pick_history_sync_author_name(final String now, final String kept, final String peer_pubkey)
    {
        if ((now != null) && !now.trim().isEmpty() && !is_short_hex_peer_id(now.trim(), peer_pubkey))
        {
            return now;
        }
        final String cleaned_kept = clean_group_peer_name(kept, peer_pubkey);
        if (!cleaned_kept.isEmpty())
        {
            return cleaned_kept;
        }
        if (now == null)
        {
            return "";
        }
        // KHANDAQ (docs/NAMES.md §5.2): a fallback label is never sent; an author known by the key only goes under
        // the end of the key, as before.
        return is_short_hex_peer_id(now.trim(), peer_pubkey) ? HelperFriend.peer_pubkey_short_id(peer_pubkey) : now;
    }

    /**
     * KHANDAQ (docs/NAMES.md §5.2, §5.4): the name an entry of the member keeps: the one toxcore has now, as it
     * arrived, else the one of the peer table, else the end of the key (the mark of no name, which every reader
     * takes for none). Never a label ("Member #A1B2C3") or a contact's alias.
     */
    static String group_peer_name_to_keep(final String group_identifier, final String group_peer_pubkey,
                                          final long peer_id_hint)
    {
        final String live = tox_group_peer_get_raw_name(group_identifier, group_peer_pubkey, peer_id_hint);
        if (live != null)
        {
            return live;
        }
        try
        {
            final GroupPeerDB row = lookup_group_peer_by_pubkey(group_identifier, group_peer_pubkey);
            if (row != null && !clean_group_peer_name(row.peer_name, group_peer_pubkey).isEmpty())
            {
                return row.peer_name;
            }
        }
        catch (Exception ignored)
        {
        }
        return HelperFriend.peer_pubkey_short_id(group_peer_pubkey);
    }

    /**
     * KHANDAQ (docs/NAMES.md §5.4): the name toxcore has for this member now, as it arrived, for the peer table;
     * null when toxcore has none (or only a label of the key). Shown only through {@link #clean_group_peer_name}.
     *
     * <p>KHANDAQ (task 48, PWR-03): {@code peer_id_hint} is toxcore's number of the peer when the caller has it,
     * {@link #GROUP_PEER_NOT_LISTED} when it read toxcore's list and the key is not there (toxcore is not asked), else
     * below 0: the peer is looked up by key (group_peer_number_by_key), one call into toxcore. A walk over the list
     * (get_group_peernum_from_peer_pubkey) took the key of every peer up to it, of all for one it does not list; each
     * text walked it so for the name its notification and its band give. The lookup by key also finds a peer toxcore
     * does not list yet, one not confirmed (its handshake done, its info not come; tox_group_get_peerlist and
     * tox_group_peer_count leave it out). That is safe for a name: such a peer has no name in toxcore, since its name
     * comes with its info, which confirms it (handle_gc_peer_info_response), and a change of name from a peer not
     * confirmed is dropped; so the name falls back to the records as when the walk did not find it. A peer toxcore
     * drops now (deleted at its next iteration) the list still has and the lookup by key does not: its name comes from
     * the records too. The number found so is taken for nothing but the name: for a peer in the group, see
     * group_peer_number_listed.
     */
    @Nullable
    static String tox_group_peer_get_raw_name(final String group_identifier, final String group_peer_pubkey,
                                              final long peer_id_hint)
    {
        if (group_identifier == null || group_peer_pubkey == null || group_peer_pubkey.trim().isEmpty()
            || peer_id_hint == GROUP_PEER_NOT_LISTED)
        {
            // KHANDAQ (task 48, PWR-03): nor for a key the caller found not listed in toxcore.
            return null;
        }
        try
        {
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            long peer_num = peer_id_hint;
            if (peer_num < 0)
            {
                peer_num = group_peer_number_by_key(group_num, group_peer_pubkey);
            }
            if (group_num >= 0 && peer_num >= 0)
            {
                final String res = tox_group_peer_get_name(group_num, peer_num);
                if (!clean_group_peer_name(res, group_peer_pubkey).isEmpty())
                {
                    return res;
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return null;
    }

    public static String tox_group_peer_get_name__wrapper(final String group_identifier, final String group_peer_pubkey,
                                                          final long peer_id_hint)
    {
        String default_name = "";

        if ((group_peer_pubkey == null) || (group_peer_pubkey.trim().isEmpty()))
        {
            return HelperFriend.resolve_name_for_pubkey(group_peer_pubkey, default_name);
        }

        // KHANDAQ (task 48, PWR-03): a caller that read toxcore's list and found no peer of the key asks toxcore nothing.
        if (peer_id_hint == GROUP_PEER_NOT_LISTED)
        {
            return group_peer_name_from_records(group_identifier, group_peer_pubkey);
        }
        try
        {
            long group_num = tox_group_by_groupid__wrapper(group_identifier);
            long peer_num = peer_id_hint;
            if (peer_num < 0)
            {
                // KHANDAQ (task 48, PWR-03): by key, not by a walk over the list (tox_group_peer_get_raw_name).
                peer_num = group_peer_number_by_key(group_num, group_peer_pubkey);
            }
            if (group_num >= 0 && peer_num >= 0)
            {
                final String res = tox_group_peer_get_name(group_num, peer_num);
                final String picked = pick_non_hex_group_peer_name(res, group_peer_pubkey);
                if (picked != null)
                {
                    return picked;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        return group_peer_name_from_records(group_identifier, group_peer_pubkey);
    }

    /**
     * The name of a member from what this device keeps, for when toxcore has none: the member's row, the contact
     * behind the key, else the label of the key (docs/NAMES.md §5.2).
     */
    static String group_peer_name_from_records(final String group_identifier, final String group_peer_pubkey)
    {
        String default_name = "";
        // KHANDAQ (ANR, 16.12.2026): the member's row from the group's snapshot (GroupPeerSnapshot), read by the load
        // of its log on its worker; a binding of the log asks the table only without one.
        final GroupPeerSnapshot members = GroupPeerSnapshot.of(group_identifier);
        final GroupPeerDB peer_from_db = (members != null) ? members.row(group_identifier, group_peer_pubkey)
                                                           : lookup_group_peer_by_pubkey(group_identifier,
                                                                                         group_peer_pubkey);
        if (peer_from_db != null)
        {
            final String picked = pick_non_hex_group_peer_name(peer_from_db.peer_name, group_peer_pubkey);
            if (picked != null)
            {
                default_name = picked;
            }
        }

        if (!default_name.isEmpty())
        {
            return default_name;
        }

        final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(group_peer_pubkey);
        if (friend != null)
        {
            final String friendName = HelperFriend.display_name_from_friendlist(friend, group_peer_pubkey);
            final String picked = pick_non_hex_group_peer_name(friendName, group_peer_pubkey);
            if (picked != null)
            {
                return picked;
            }
        }

        return HelperFriend.member_fallback_label(group_peer_pubkey);
    }

    static GroupPeerDB lookup_group_peer_by_pubkey(final String group_identifier, final String peer_pubkey)
    {
        if ((group_identifier == null) || (peer_pubkey == null) || (peer_pubkey.trim().isEmpty()) || (orma == null))
        {
            return null;
        }

        final String trimmed = peer_pubkey.trim();
        final String[] variants = new String[]{
                trimmed,
                trimmed.toUpperCase(java.util.Locale.ROOT),
                trimmed.toLowerCase(java.util.Locale.ROOT),
        };

        for (final String variant : variants)
        {
            try
            {
                final List<GroupPeerDB> peers = orma.selectFromGroupPeerDB().
                        group_identifierEq(group_identifier).
                        tox_group_peer_pubkeyEq(variant).toList();
                if ((peers != null) && (!peers.isEmpty()))
                {
                    return peers.get(0);
                }
            }
            catch (Exception ignored)
            {
            }
        }

        return null;
    }

    /**
     * KHANDAQ (task 19A, PWR-02): toxcore's number of the peer of this key in the group, by one call into toxcore
     * (tox_group_peer_by_public_key), -2 when there is none, as get_group_peernum_from_peer_pubkey answers after a walk
     * over the whole list. Only a whole key goes to toxcore, which reads it as hex.
     */
    static long group_peer_number_by_key(final long group_num, @Nullable final String peer_pubkey)
    {
        if (group_num < 0 || !is_valid_group_peer_pubkey(peer_pubkey))
        {
            return -2;
        }
        try
        {
            final long peer_num = MainActivity.tox_group_peer_by_public_key(group_num, peer_pubkey);
            return peer_num >= 0 ? peer_num : -2;
        }
        catch (Exception e)
        {
            return -2;
        }
    }

    /**
     * KHANDAQ (task 48, PWR-03): toxcore's number of the peer of this key among the peers it lists in the group (the
     * confirmed ones, which tox_group_peer_count counts), -2 when it lists none of this key; as
     * get_group_peernum_from_peer_pubkey answers, by a lookup by key and one read of the list, not the key of every
     * peer before it. For a caller that takes the number for a peer in the group: toxcore's lookup by key alone also
     * finds a peer not confirmed yet. A peer toxcore drops now (deleted at its next iteration) the list still has and
     * the lookup by key does not: it is not one listed here.
     */
    static long group_peer_number_listed(final long group_num, @Nullable final String peer_pubkey)
    {
        final long peer_num = group_peer_number_by_key(group_num, peer_pubkey);
        if (peer_num < 0)
        {
            return GROUP_PEER_NOT_LISTED;
        }
        try
        {
            final long[] listed = tox_group_get_peerlist(group_num);
            if (listed != null)
            {
                for (final long listed_num : listed)
                {
                    if (listed_num == peer_num)
                    {
                        return peer_num;
                    }
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return GROUP_PEER_NOT_LISTED;
    }

    /*
   this is a bit costly, asking for pubkeys of all group peers
   */
    static long get_group_peernum_from_peer_pubkey(final String group_identifier, final String peer_pubkey)
    {
        try
        {
            long group_num = tox_group_by_groupid__wrapper(group_identifier);
            long num_peers = MainActivity.tox_group_peer_count(group_num);

            if (num_peers > 0)
            {
                long[] peers = tox_group_get_peerlist(group_num);
                if (peers != null)
                {
                    long i = 0;
                    for (i = 0; i < num_peers; i++)
                    {
                        try
                        {
                            String pubkey_try = tox_group_peer_get_public_key(group_num, peers[(int) i]);
                            if ((pubkey_try != null) && (pubkey_try.equalsIgnoreCase(peer_pubkey)))
                            {
                                // we found the peer number
                                return peers[(int) i];
                            }
                        }
                        catch (Exception e)
                        {
                        }
                    }
                }
            }
            return -2;
        }
        catch (Exception e)
        {
            return -2;
        }
    }


    public static String tox_group_peer_get_public_key__wrapper(long group_num, long peer_number)
    {
        String result = null;
        try
        {
            result = MainActivity.tox_group_peer_get_public_key(group_num, peer_number);
        }
        catch (Exception ignored)
        {
        }
        return result;
    }

    /**
     * Our own public key in one group, lowercased so it compares cleanly against the peer keys that
     * come back from the transport (which arrive uppercase from some call sites and lowercase from
     * others).
     */
    public static String tox_group_self_get_public_key__wrapper(long group_num)
    {
        try
        {
            final String result = MainActivity.tox_group_self_get_public_key(group_num);
            return (result == null) ? null : result.toLowerCase(java.util.Locale.ROOT);
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    /**
     * KHANDAQ: both of these run for EVERY group on every maintenance pass. Written with
     * `toList().get(0)` they threw IndexOutOfBounds for any group that toxcore knows about but the
     * database does not — caught, but each one printed a full stack trace, so a single such group
     * filled the log with noise on a loop. Ask for one row and check.
     */
    static boolean group_db_row_exists(final String group_identifier)
    {
        try
        {
            return orma.selectFromGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    count() > 0;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // KHANDAQ (power, task 10, P2): both answers from memory while GroupDB has not been written (GroupStateCache).
    private static final GroupStateCache group_state_cache = new GroupStateCache();

    private static GroupStateCache.State group_state(final String group_identifier) throws Exception
    {
        final com.zoffcc.applications.sorm.OrmaDatabase db = orma;
        final long writes = com.zoffcc.applications.sorm.OrmaDatabase.group_db_writes.get();
        return group_state_cache.get(db, writes, group_identifier, key -> {
            final java.util.List<GroupDB> rows = db.selectFromGroupDB().
                    group_identifierEq(key).
                    limit(1).
                    toList();
            return rows.isEmpty() ? null : new GroupStateCache.State(rows.get(0).group_we_left, rows.get(0).group_active,
                                                                     rows.get(0).privacy_state);
        });
    }

    /** KHANDAQ (inbox #105): who can join the group as stored here (AirGroupModel.privacyToShow). */
    static int stored_group_privacy(final String group_identifier)
    {
        try
        {
            return group_state(group_identifier).privacy;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "stored_group_privacy:EE:" + e.getMessage());
            return AirGroupModel.PRIVACY_UNKNOWN;
        }
    }

    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): whether what we do in the chat of a group goes to it.
     * Nothing goes from a group we left with its history: no reply, edit, reaction or delete for everyone (the desktop
     * sends none either); its menus offer none of them.
     */
    static boolean group_takes_our_messages(@Nullable final String group_identifier)
    {
        return group_identifier != null && !is_group_we_left(group_identifier);
    }

    /**
     * KHANDAQ (docs/MESSAGE-MENU.md 2.2): whether a reply can be written in the group: it takes our messages and our
     * role may write there; a private message of the group is answered privately, which an observer may not either
     * (toxcore refuses it, AirGroupModel.writesPrivately). Reply is offered only then, as on iOS and the desktop.
     */
    static boolean group_may_reply(@Nullable final String group_identifier, final boolean privately)
    {
        if (!group_takes_our_messages(group_identifier))
        {
            return false;
        }
        final AirGroupModel.ComposeRight right = AirGroupPanel.composeRight(group_identifier);
        return privately ? right.writesPrivately() : right == AirGroupModel.ComposeRight.WRITE;
    }

    /**
     * KHANDAQ (MSG-07, docs/MESSAGE-MENU.md 2.1): whether our reaction can go to the group: it takes our messages and
     * we are no observer. A reaction is a custom packet, which toxcore refuses to an observer alone
     * (gc_send_custom_packet: a self role of observer, -3), whoever may write texts; the desktop asks the same
     * (GroupChatForm::canReactTo).
     */
    static boolean group_may_react(@Nullable final String group_identifier)
    {
        return group_takes_our_messages(group_identifier)
               && AirGroupPanel.composeRight(group_identifier) != AirGroupModel.ComposeRight.OBSERVER;
    }

    static boolean is_group_we_left(String group_identifier)
    {
        try
        {
            return group_state(group_identifier).weLeft;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "is_group_we_left:EE:" + e.getMessage());
            return false;
        }
    }

    static void set_group_group_we_left(String group_identifier)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    group_we_left(true).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "set_group_group_we_left:EE:" + e.getMessage());
        }
        forget_manual_group_invites_for_group(group_identifier); // KHANDAQ (0.2.60)
        // KHANDAQ (29.11.2026): our offers waiting for its members go with it (DESIGN-contact-ids.md §3).
        GroupContactExchange.groupLeft(group_identifier);
        // KHANDAQ (29.11.2026, inbox #70): and which of its members our contacts are (DESIGN-group-invite-members.md).
        GroupInviteMembers.forgetGroup(group_identifier);
        // KHANDAQ (PRS-02): and which of them asked not to be shown online (docs/DESIGN-online-badge.md 12.5).
        OnlineAsks.groupGone(group_identifier);
        // KHANDAQ (task 48, PWR-03): and when their files were last asked for.
        forget_group_peer_files_asked_in_group(group_identifier);
        // KHANDAQ (GRP-16, rule 42): and it is no group with topics any more, however it was left.
        ForumTopicPlaces.groupGone(group_identifier);
    }

    static void clear_group_group_we_left(String group_identifier)
    {
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 39): in the group again, the line of a removal goes with the
        // mark of a group that we left.
        GroupModeration.joinedAgain(group_identifier);
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    group_we_left(false).
                    execute();
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            // HelperGeneric.logI(TAG, "clear_group_group_we_left:EE:" + e.getMessage());
        }
    }

    static boolean is_group_active(String group_identifier)
    {
        try
        {
            return group_state(group_identifier).active;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "is_group_active:EE:" + e.getMessage());
            return false;
        }
    }

    static void set_group_active(String group_identifier)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    group_active(true).
                    execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "set_group_active:EE:" + e.getMessage());
        }
    }

    static void set_group_inactive(String group_identifier)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    group_active(false).
                    execute();
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            // HelperGeneric.logI(TAG, "set_group_inactive:EE:" + e.getMessage());
        }
    }

    static long ensure_group_in_tox(@NonNull String group_identifier)
    {
        // A group another live source answers for (AirLiveOverride, debug builds only) lives in the
        // database only and is never joined.
        if (AirLiveOverride.group(group_identifier) != null)
        {
            return -1;
        }
        long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num >= 0)
        {
            reconnect_group_if_disconnected(group_num, group_identifier);
            sync_group_peers_from_tox_to_db(group_num);
            return group_num;
        }

        if (is_group_we_left(group_identifier) || !is_tox_started)
        {
            return -1;
        }
        // KHANDAQ (0.2.57, review): the chat, the header, the members and the mentions of Khandaq Community all come
        // here; while it is full (CommunityAutoJoin.waitForRoom) none of them joins it again before its pause is over.
        if (CommunityAutoJoin.waitsForRoom(group_identifier))
        {
            return -1;
        }

        try
        {
            ByteBuffer join_chat_id_buffer = ByteBuffer.allocateDirect(TOX_GROUP_CHAT_ID_SIZE);
            byte[] data_join = HelperGeneric.hex_to_bytes(group_identifier.toUpperCase());
            if (data_join == null || data_join.length != TOX_GROUP_CHAT_ID_SIZE)
            {
                return -1;
            }
            join_chat_id_buffer.put(data_join);
            join_chat_id_buffer.rewind();

            // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 2, rule 6; 9.6): with the password kept for the group
            // until it synced, as toxcore saves neither a group that never synced nor its password.
            long new_group_num = MainActivity.tox_group_join(join_chat_id_buffer, TOX_GROUP_CHAT_ID_SIZE,
                                                             get_group_peer_join_name(group_identifier),
                                                             GroupPasswordJoin.heldFor(group_identifier));
            HelperGeneric.logI(TAG, "ensure_group_in_tox:join=" + new_group_num + " id=" + group_identifier);

            if (new_group_num < 0)
            {
                new_group_num = tox_group_by_groupid__wrapper(group_identifier);
                HelperGeneric.logI(TAG, "ensure_group_in_tox:resolve_existing=" + new_group_num);
            }

            if (new_group_num >= 0 && new_group_num < UINT32_MAX_JAVA)
            {
                try
                {
                    final GroupDB g = (GroupDB) orma.selectFromGroupDB().
                            group_identifierEq(group_identifier.toLowerCase()).get(0);
                    new_or_updated_group(new_group_num, g.who_invited__tox_public_key_string, group_identifier,
                                         g.privacy_state);
                }
                catch (Exception e)
                {
                    new_or_updated_group(new_group_num, "", group_identifier,
                                         ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value);
                }
                set_group_active(group_identifier);
                reconnect_group_if_disconnected(new_group_num, group_identifier);
                sync_group_peers_from_tox_to_db(new_group_num);
                HelperGeneric.update_savedata_file_wrapper_soon();
                // KHANDAQ (0.2.64): joined again: friends online learn our presence in it (190/02).
                PushPreviewPeers.groupsChanged();
                return new_group_num;
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "ensure_group_in_tox:EE:" + e.getMessage());
        }
        return -1;
    }

    @Nullable
    static String group_send_precheck_failure_reason(@NonNull String group_identifier)
    {
        if (is_group_we_left(group_identifier))
        {
            return context_s.getString(R.string.group_send_left_group);
        }

        long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num < 0)
        {
            group_num = ensure_group_in_tox(group_identifier);
        }
        if (group_num < 0)
        {
            return context_s.getString(R.string.group_send_group_not_found);
        }

        final int conn = tox_group_is_connected(group_num);
        if (conn != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            schedule_group_auto_reconnect(group_num, group_identifier);
            TrifaToxService.wakeup_tox_thread();
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
            {
                return null;
            }
        }

        int role = tox_group_self_get_role(group_num);
        if (role < 0)
        {
            role = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;
        }

        if (role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value)
        {
            return context_s.getString(R.string.group_send_observer_role);
        }

        return null;
    }

    static String group_invite_failure_message(final int res)
    {
        if (res >= 0)
        {
            return context_s.getString(R.string.group_invite_friend_failed);
        }

        if (res == -99)
        {
            return context_s.getString(R.string.add_group_failed_not_ready);
        }

        final int errCode = -res;

        if (errCode == TOX_ERR_GROUP_INVITE_FRIEND.TOX_ERR_GROUP_INVITE_FRIEND_GROUP_NOT_FOUND.ordinal())
        {
            return context_s.getString(R.string.group_send_group_not_found);
        }
        if (errCode == TOX_ERR_GROUP_INVITE_FRIEND.TOX_ERR_GROUP_INVITE_FRIEND_FRIEND_NOT_FOUND.ordinal())
        {
            return context_s.getString(R.string.group_invite_friend_not_found);
        }
        if (errCode == TOX_ERR_GROUP_INVITE_FRIEND.TOX_ERR_GROUP_INVITE_FRIEND_DISCONNECTED.ordinal())
        {
            return context_s.getString(R.string.group_invite_friend_disconnected);
        }
        if (errCode == TOX_ERR_GROUP_INVITE_FRIEND.TOX_ERR_GROUP_INVITE_FRIEND_FAIL_SEND.ordinal())
        {
            return context_s.getString(R.string.group_invite_friend_fail_send);
        }
        if (errCode == TOX_ERR_GROUP_INVITE_FRIEND.TOX_ERR_GROUP_INVITE_FRIEND_INVITE_FAIL.ordinal())
        {
            return context_s.getString(R.string.group_invite_friend_invite_fail);
        }

        HelperGeneric.logI(TAG, "group_invite_failure_message:errCode=" + errCode);
        return context_s.getString(R.string.group_invite_friend_failed);
    }

    static boolean invite_friend_to_group(@NonNull String group_identifier, @NonNull String friend_public_key)
    {
        return invite_friend_to_group(group_identifier, friend_public_key, null);
    }

    /**
     * KHANDAQ (redesign, E21): {@code say_failure} takes the words of a failed invitation, for the screen
     * that asked to say them at its Invite button; without it they come as a toast, as before. A sent or
     * queued invitation is still confirmed with a toast.
     */
    static boolean invite_friend_to_group(@NonNull String group_identifier, @NonNull String friend_public_key,
                                          @Nullable final java.util.function.Consumer<String> say_failure)
    {
        final String precheck = group_send_precheck_failure_reason(group_identifier);
        if (precheck != null)
        {
            say_failure_or_toast(precheck, say_failure);
            return false;
        }

        final long friend_num = tox_friend_by_public_key__wrapper(friend_public_key);
        if ((friend_num < 0) || (friend_num >= UINT32_MAX_JAVA))
        {
            say_failure_or_toast(context_s.getString(R.string.group_invite_friend_not_found), say_failure);
            return false;
        }

        final long group_num = ensure_group_in_tox(group_identifier);
        if (group_num < 0)
        {
            say_failure_or_toast(context_s.getString(R.string.group_send_group_not_found), say_failure);
            return false;
        }

        final int res = tox_group_invite_friend(group_num, friend_num);
        HelperGeneric.logI(TAG, "invite_friend_to_group:group=" + group_identifier + " friend=" + friend_public_key + " res=" + res);

        if (res == 1)
        {
            // KHANDAQ (29.11.2026, inbox #70): a contact who is in the group already says so now
            // (GroupInviteMembers, why 02), and that is said here.
            GroupInviteMembers.invited(group_identifier, friend_public_key);
            HelperGeneric.update_savedata_file_wrapper_async();
            display_toast(context_s.getString(R.string.group_invite_friend_success), false, 300);
            return true;
        }

        // KHANDAQ: friend and group both existed (checked above), so this is a transient send failure —
        // typically the friend flapped offline for an instant (INVITE_FAIL). Queue the invite and retry
        // on friend-online + timers instead of dropping it, mirroring how text messages get delivered
        // on reconnect.
        queue_manual_group_invite(group_identifier, friend_public_key);
        display_toast(context_s.getString(R.string.group_invite_friend_queued), false, 300);
        return false;
    }

    private static void say_failure_or_toast(final String text, @Nullable final java.util.function.Consumer<String> say_failure)
    {
        if (say_failure != null)
        {
            say_failure.accept(text);
        }
        else
        {
            display_toast(text, false, 300);
        }
    }

    static String group_send_failure_reason(final long message_id)
    {
        if (message_id == -1)
        {
            return context_s.getString(R.string.group_send_group_not_found);
        }
        else if (message_id == -2)
        {
            return context_s.getString(R.string.group_send_too_long);
        }
        else if (message_id == -3)
        {
            return context_s.getString(R.string.group_send_empty);
        }
        else if (message_id == -4)
        {
            return context_s.getString(R.string.group_send_bad_type);
        }

        if (message_id == GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
        {
            return context_s.getString(R.string.group_send_not_connected);
        }

        if (message_id == -99)
        {
            return context_s.getString(R.string.group_send_not_connected);
        }

        return context_s.getString(R.string.group_send_failed);
    }

    /**
     * Return from send_group_text_message_resilient: queue in DB, flush once our own node is online, the group is
     * connected and someone else is in it (own_node_online_now, is_group_text_send_ready).
     */
    public static final long GROUP_SEND_QUEUE_WHEN_UNCONNECTED = -98L;
    public static final String PENDING_GROUP_MESSAGE_ID_TOX = "00000000";

    private static final int GROUP_SEND_MAX_ATTEMPTS = 3;
    private static final long GROUP_SEND_PEER_RETRY_MS = 150L;
    private static final int GROUP_CONNECT_MAX_ATTEMPTS = 5;
    private static final ConcurrentHashMap<String, Integer> group_connect_attempt_count = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_connect_started_ms = new ConcurrentHashMap<>();

    static void begin_group_connect_attempt(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        group_connect_started_ms.put(key, System.currentTimeMillis());
        group_connect_attempt_count.put(key, 1);
    }

    static void bump_group_connect_attempt(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        group_connect_attempt_count.merge(key, 1, (a, b) -> Math.min(GROUP_CONNECT_MAX_ATTEMPTS, a + b));
    }

    static int get_group_connect_attempt(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return 0;
        }
        return group_connect_attempt_count.getOrDefault(group_identifier.toLowerCase(Locale.ENGLISH), 0);
    }

    static void clear_group_connect_progress(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        group_connect_attempt_count.remove(key);
        group_connect_started_ms.remove(key);
        group_post_join_discovery_until_ms.remove(key);
    }

    static long group_connect_elapsed_ms(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return 0L;
        }
        final Long started = group_connect_started_ms.get(group_identifier.toLowerCase(Locale.ENGLISH));
        if (started == null)
        {
            return 0L;
        }
        return Math.max(0L, System.currentTimeMillis() - started);
    }

    static long group_connect_reconnect_backoff_ms(@NonNull final String group_identifier)
    {
        final int attempt = Math.max(1, get_group_connect_attempt(group_identifier));
        // KHANDAQ #25: retry a stalled announce sooner (first retry at 6s instead of 15s) so
        // joining/reconnecting feels faster, still backing off to 96s to spare the DHT.
        return Math.min(120_000L, 6_000L * (1L << Math.min(attempt - 1, 4)));
    }

    static long count_group_sync_target_peers(final long group_num)
    {
        if (group_num < 0)
        {
            return 0L;
        }
        try
        {
            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers == null)
            {
                return 0L;
            }
            long sync_targets = 0L;
            for (long peer_id : peers)
            {
                if (peer_id >= 0 && peer_id != self_peer_id)
                {
                    sync_targets++;
                }
            }
            return sync_targets;
        }
        catch (Exception ignored)
        {
            return 0L;
        }
    }

    static long count_group_db_members(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return 0L;
        }
        try
        {
            long count = 0L;
            final List<GroupPeerDB> db_peers = orma.selectFromGroupPeerDB().
                    group_identifierEq(group_identifier.toLowerCase()).toList();
            for (GroupPeerDB db_peer : db_peers)
            {
                if (db_peer == null || db_peer.tox_group_peer_pubkey == null)
                {
                    continue;
                }
                if (should_hide_peer_from_member_lists(group_identifier, db_peer.peer_name, db_peer.tox_group_peer_pubkey))
                {
                    continue;
                }
                count++;
            }
            return count;
        }
        catch (Exception ignored)
        {
            return 0L;
        }
    }

    static String humanize_tox_connection(final int connection_status)
    {
        if (connection_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value)
        {
            return "direct";
        }
        if (connection_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value)
        {
            return "relay";
        }
        return "none";
    }

    /** Fan-out reachability snapshot for one group (transport paths to other peerlist entries). */
    static final class GroupMeshSnapshot
    {
        int listed;
        int direct;
        int relay;
        int none;
        int fanout;
        int groupConn;

        boolean isFullyUnreachable()
        {
            return groupConn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                   && listed > 0 && fanout == 0;
        }

        boolean isPartiallyDegraded()
        {
            return groupConn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                   && listed > 0 && fanout > 0 && fanout < listed;
        }

        boolean isDeliveryDegraded()
        {
            return isFullyUnreachable() || isPartiallyDegraded();
        }

        /** This snapshot with one more listed peer, of connection {@code conn} (a TOX_CONNECTION value). */
        @NonNull
        GroupMeshSnapshot withPeer(final int conn)
        {
            final GroupMeshSnapshot more = new GroupMeshSnapshot();
            more.groupConn = groupConn;
            more.listed = listed + 1;
            more.direct = direct + (conn == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value ? 1 : 0);
            more.relay = relay + (conn == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value ? 1 : 0);
            more.none = more.listed - more.direct - more.relay;
            more.fanout = more.direct + more.relay;
            return more;
        }
    }

    @NonNull
    static GroupMeshSnapshot compute_group_mesh_snapshot(final long group_num)
    {
        final GroupMeshSnapshot snap = new GroupMeshSnapshot();
        if (group_num < 0)
        {
            return snap;
        }
        try
        {
            snap.groupConn = tox_group_is_connected(group_num);
            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers == null)
            {
                return snap;
            }
            for (final long peer_id : peers)
            {
                if (peer_id < 0 || peer_id == self_peer_id)
                {
                    continue;
                }
                ++snap.listed;
                final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
                if (conn == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value)
                {
                    ++snap.direct;
                }
                else if (conn == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value)
                {
                    ++snap.relay;
                }
                else
                {
                    ++snap.none;
                }
            }
            snap.fanout = snap.direct + snap.relay;
        }
        catch (Exception ignored)
        {
        }
        return snap;
    }

    static boolean is_group_mesh_degraded(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return false;
        }
        final GroupMeshSnapshot snap = group_mesh_snapshot_cache.get(group_identifier.toLowerCase(Locale.ENGLISH));
        return snap != null && snap.isDeliveryDegraded();
    }

    static boolean is_group_mesh_fully_unreachable(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return false;
        }
        final GroupMeshSnapshot snap = group_mesh_snapshot_cache.get(group_identifier.toLowerCase(Locale.ENGLISH));
        return snap != null && snap.isFullyUnreachable();
    }

    /** Fan-out reachability: how many peerlist entries have direct/relay vs none (NGC sends to connected peers). */
    /**
     * KHANDAQ (task 19A, PWR-02): a peer that joined, in the mesh snapshot the maintenance took and in the log: its own
     * connection only. log_group_peer_mesh_diagnostics walked toxcore's whole list twice for each join; the
     * maintenance takes the snapshot again on its next pass (maintain_group_mesh_health).
     */
    static void note_group_peer_joined_mesh(final long group_num, final String group_identifier, final long peer_id)
    {
        if (group_num < 0 || peer_id < 0 || TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        try
        {
            if (peer_id == tox_group_self_get_peer_id(group_num))
            {
                return;
            }
            final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
            final String key = group_identifier.toLowerCase(Locale.ENGLISH);
            final GroupMeshSnapshot before = group_mesh_snapshot_cache.get(key);
            if (before != null)
            {
                group_mesh_snapshot_cache.put(key, before.withPeer(conn));
            }
            HelperGeneric.logI(TAG, "group_peer_mesh:peer gn=" + group_num + " pid=" + peer_id
                    + " conn=" + humanize_tox_connection(conn) + " reason=peer_join");
        }
        catch (Exception e)
        {
            Log.w(TAG, "note_group_peer_joined_mesh:EE:" + e.getMessage());
        }
    }

    static void log_group_peer_mesh_diagnostics(final long group_num, final String group_identifier,
                                                final String reason)
    {
        if (group_num < 0 || TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        try
        {
            final GroupMeshSnapshot snap = compute_group_mesh_snapshot(group_num);
            group_mesh_snapshot_cache.put(group_identifier.toLowerCase(Locale.ENGLISH), snap);
            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers != null)
            {
                for (final long peer_id : peers)
                {
                    if (peer_id < 0 || peer_id == self_peer_id)
                    {
                        continue;
                    }
                    final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
                    HelperGeneric.logI(TAG, "group_peer_mesh:peer gn=" + group_num + " pid=" + peer_id
                            + " conn=" + humanize_tox_connection(conn) + " reason=" + reason);
                }
            }
            HelperGeneric.logI(TAG, group_mesh_summary_line(group_num, group_identifier, reason, snap));
        }
        catch (Exception e)
        {
            Log.w(TAG, "log_group_peer_mesh_diagnostics:EE:" + e.getMessage());
        }
    }

    /** The summary line of the mesh of a group (scripts/live-qa-*.sh read it). */
    private static String group_mesh_summary_line(final long group_num, final String group_identifier,
                                                  final String reason, final GroupMeshSnapshot snap)
    {
        return "group_peer_mesh:summary gn=" + group_num + " id="
               + group_identifier_short(group_identifier, false) + " reason=" + reason
               + " group_conn=" + snap.groupConn
               + " tox_peers=" + tox_group_peer_count(group_num) + " listed=" + snap.listed
               + " fanout=" + snap.fanout + " direct=" + snap.direct + " relay=" + snap.relay
               + " none=" + snap.none
               + (snap.isDeliveryDegraded() ? " DEGRADED" : "");
    }

    /**
     * KHANDAQ (task 48, PWR-03): the summary line of the mesh after a text that came while no chat of its group was
     * open, as log_group_peer_mesh_diagnostics writes it, from the snapshot its texts take
     * (on_group_message_received_from_peer). The text walked toxcore's whole list twice more for its log, with a line
     * per member: about 1 000 calls into toxcore with 500 online. The lines per member come as before with the
     * maintenance's log every 15 s (maybe_log_group_mesh_periodic), our own join, a send and a lost connection.
     */
    static void log_group_mesh_summary_of_text(final long group_num, final String group_identifier)
    {
        if (group_num < 0 || TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        try
        {
            final String key = group_identifier.toLowerCase(Locale.ENGLISH);
            GroupMeshSnapshot snap = group_mesh_snapshot_cache.get(key);
            if (snap == null)
            {
                snap = compute_group_mesh_snapshot(group_num);
                group_mesh_snapshot_cache.put(key, snap);
            }
            HelperGeneric.logI(TAG, group_mesh_summary_line(group_num, group_identifier, "msg_recv", snap));
        }
        catch (Exception e)
        {
            Log.w(TAG, "log_group_mesh_summary_of_text:EE:" + e.getMessage());
        }
    }

    /** DEBUG QA: dump mesh for one group (hex id) or all tox groups if id is null. */
    static void qa_dump_group_mesh(@Nullable final String group_id_hex)
    {
        if (!is_tox_started)
        {
            return;
        }
        if (group_id_hex != null && !group_id_hex.isEmpty())
        {
            final long gn = tox_group_by_groupid__wrapper(group_id_hex);
            if (gn >= 0)
            {
                log_group_peer_mesh_diagnostics(gn, group_id_hex, "qa_dump");
            }
            return;
        }
        final long[] groups = MainActivity.tox_group_get_grouplist();
        if (groups == null)
        {
            return;
        }
        for (final long gn : groups)
        {
            if (gn < 0)
            {
                continue;
            }
            final String id = tox_group_by_groupnum__wrapper(gn);
            if (id != null)
            {
                log_group_peer_mesh_diagnostics(gn, id, "qa_dump");
            }
        }
    }

    /** DEBUG QA: reactivate inactive DB rows and kickstart alone/stuck groups. */
    static void qa_revive_all_stuck_groups()
    {
        if (!is_tox_started)
        {
            return;
        }
        final long[] groups = MainActivity.tox_group_get_grouplist();
        if (groups == null)
        {
            return;
        }
        for (final long gn : groups)
        {
            if (gn < 0 || is_group_leave_pending(gn))
            {
                continue;
            }
            final String id = tox_group_by_groupnum__wrapper(gn);
            if (id == null || is_group_we_left(id))
            {
                continue;
            }
            set_group_active(id);
            final int conn = tox_group_is_connected(gn);
            final long peers = Math.max(0L, tox_group_peer_count(gn));
            if (peers <= 1L
                || conn != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                send_group_invite_request_to_friends(id);
                kickstart_group_connection(gn, id);
            }
            log_group_peer_mesh_diagnostics(gn, id, "qa_revive");
        }
        TrifaToxService.wakeup_tox_thread();
    }

    static void log_group_send_diagnostics(final long group_num, final String group_identifier, final int attempt)
    {
        final long tox_peers = Math.max(0L, tox_group_peer_count(group_num));
        final long sync_targets = count_group_sync_target_peers(group_num);
        final long db_members = count_group_db_members(group_identifier);
        HelperGeneric.logI(TAG, "group_send_peers:gn=" + group_num + " id=" + group_identifier_short(group_identifier, false)
                + " attempt=" + attempt + " conn=" + tox_group_is_connected(group_num)
                + " tox_peers=" + tox_peers + " sync_targets=" + sync_targets + " db_members=" + db_members);
        log_group_peer_mesh_diagnostics(group_num, group_identifier, "send_attempt=" + attempt);
    }

    /**
     * KHANDAQ (0.2.56): whether a group text sent now reaches anybody: the group is connected and toxcore has
     * confirmed someone besides us. {@code peer_count} is tox_group_peer_count, which counts us too and is negative
     * when the query failed.
     *
     * <p>Connected alone is not enough. toxcore marks a group connected on the first sync response, before any other
     * peer is confirmed, and does not set it back to connecting when every peer has timed out; a group just created
     * is connected with only its founder. tox_group_send_message sends to the confirmed peers only and returns a
     * message id all the same, so the message showed as sent and reached no one, and in a private group no history
     * sync brought it later.
     */
    static boolean is_group_text_send_ready(final int connection_status, final long peer_count)
    {
        return connection_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
               && peer_count > 1L;
    }

    /**
     * KHANDAQ (UX-1, 02.12.2026): whether our own node is online now, directly or through a relay, as the Network
     * screen says (AirNetworkActivity.stateNow): with the system's network gone, or toxcore not connected, nothing
     * leaves this device.
     */
    static boolean own_node_online_now()
    {
        return AirConversationModel.nodeOnline(AirNetworkActivity.stateNow());
    }

    /**
     * KHANDAQ (UX-1, NET-01): what waits for a group goes once our own node is back and the group's peers have confirmed
     * again (GroupResendSettle). A test takes the clock and the looks.
     */
    static GroupResendSettle group_resend_settle = new GroupResendSettle();
    static java.util.function.LongSupplier group_resend_clock = System::currentTimeMillis;
    static java.util.function.BiConsumer<String, Long> group_resend_look = HelperGroup::look_at_group_queue_later;

    /**
     * Our own node as it is now, for the waits of the groups' queues and of a person's texts
     * (MessageDeliveryWatchdog.own_node_seen): the self connection of toxcore and the delivery watchdog's tick tell
     * it, so that our node coming back is seen with or without a text waiting.
     */
    static void observe_own_node()
    {
        final AirModel.NetworkState state = AirNetworkActivity.stateNow();
        final boolean online = AirConversationModel.nodeOnline(state);
        group_resend_settle.observe(online, group_resend_clock.getAsLong());
        MessageDeliveryWatchdog.own_node_seen(online);
        // Our group files that wait say the state of our node while it is not online: their rows follow it.
        if (state != own_node_state_shown)
        {
            own_node_state_shown = state;
            NgcGroupFileTransfer.refreshWaitingRows();
        }
    }

    /** KHANDAQ (UX-1, NET-01): our own node as the rows of our group files that wait last said it. */
    private static volatile AirModel.NetworkState own_node_state_shown = null;

    /**
     * Our own node as it was with toxcore's self connection {@code tox_connection}, before the one toxcore reports now:
     * a start of the app sees it offline first, so the first connection waits for the groups' peers too.
     */
    static void observe_own_node(final int tox_connection)
    {
        final boolean online = AirConversationModel.nodeOnline(
                AirModel.NetworkState.from(tox_connection, TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY,
                                           NetworkConnectivityMonitor.defaultNetworkLost(),
                                           RestrictedNetworkMode.MODE.restricted()));
        group_resend_settle.observe(online, group_resend_clock.getAsLong());
        MessageDeliveryWatchdog.own_node_seen(online);
    }

    /**
     * How long a text for the group waits still as far as our own node goes (GroupResendSettle.waitMs): while the group's
     * peers still confirm after our node came back, its queue is looked at again then.
     */
    static long own_node_group_wait_ms(@NonNull final String group_identifier, final long group_num)
    {
        final boolean online = own_node_online_now();
        final long peers = (online && (group_num >= 0)) ? tox_group_peer_count(group_num) : -1L;
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        final long wait = group_resend_settle.waitMs(key, online, peers, group_resend_clock.getAsLong());
        if (wait > 0L)
        {
            group_resend_look.accept(key, wait);
        }
        return wait;
    }

    /** The queue of the group {@code key} is flushed again in {@code delay_ms}, when it may have settled. */
    private static void look_at_group_queue_later(@NonNull final String key, final long delay_ms)
    {
        try
        {
            pending_group_flush_delay_exec.schedule(() -> {
                group_resend_settle.looked(key);
                schedule_pending_group_message_flush(key);
            }, delay_ms, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch (Throwable e)
        {
            group_resend_settle.looked(key);
            Log.w(TAG, "look_at_group_queue_later:EE:" + e.getMessage());
        }
    }

    static long send_group_text_message_resilient(@NonNull final String group_identifier, final long group_number,
                                                @NonNull final String message)
    {
        return send_group_text_message_resilient(group_identifier, group_number, message, true);
    }

    /**
     * KHANDAQ (0.2.69, group message wakes): {@code wakes} is false for a text that waited on this device and goes
     * now (flush_pending_group_messages_pass): it woke the members away when it began to wait, and wakes nobody again.
     * A text sent now wakes them when it goes, or at once when it has to wait (PushPreviewSender).
     */
    static long send_group_text_message_resilient(@NonNull final String group_identifier, final long group_number,
                                                @NonNull final String message, final boolean wakes)
    {
        return send_group_text_message_resilient(group_identifier, group_number, message, wakes, null);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): {@code before}, when there is one, runs once right before toxcore
     * takes the text, after the group was found ready for it, and never when the text waits: the map of a whole
     * before its first part (GroupWholeSend), so a first part that waits sends no map.
     */
    static long send_group_text_message_resilient(@NonNull final String group_identifier, final long group_number,
                                                @NonNull final String message, final boolean wakes,
                                                @Nullable final Runnable before)
    {
        final long message_id = send_group_text_message_tries(group_identifier, group_number, message, wakes, before);
        if (wakes && (message_id == GROUP_SEND_QUEUE_WHEN_UNCONNECTED))
        {
            PushPreviewSender.wakeForWaitingGroupText(group_identifier, message);
        }
        return message_id;
    }

    private static long send_group_text_message_tries(@NonNull final String group_identifier,
                                                      final long group_number, @NonNull final String message,
                                                      final boolean wakes, @Nullable final Runnable before)
    {
        long group_num = group_number;
        boolean before_ran = false;
        for (int attempt = 0; attempt < GROUP_SEND_MAX_ATTEMPTS; attempt++)
        {
            // KHANDAQ (UX-1, 02.12.2026): our own node first (head-and-field, "Our own node is off or connecting"):
            // Send waits while it is not online. toxcore counts the group connected, and its members confirmed, for
            // a while after the network goes, and took the text with a message id: it showed as sent under "No
            // network", and whether it got anywhere was up to toxcore's timeouts. It waits on this device as a text to
            // nobody does, without retries, and the delivery watchdog's flush sends it once our node is online again.
            // KHANDAQ (UX-1, NET-01): once our node is back, not before the group's peers have confirmed again
            // (GroupResendSettle): toxcore sends a group text only to the peers it has confirmed at that moment.
            final long own_node_wait = own_node_group_wait_ms(group_identifier, group_num);
            if (own_node_wait != GroupResendSettle.GOES)
            {
                HelperGeneric.logI(TAG, "send_group_text_message_resilient:"
                        + (own_node_wait == GroupResendSettle.NODE_NOT_ONLINE ? "own_node_offline" : "peers_confirm")
                        + " id=" + group_identifier_short(group_identifier, false) + " -> waits");
                return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
            }

            if (group_num < 0)
            {
                group_num = ensure_group_in_tox(group_identifier);
            }

            if (group_num < 0)
            {
                continue;
            }

            log_group_send_diagnostics(group_num, group_identifier, attempt);

            final int conn = tox_group_is_connected(group_num);
            if (conn != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                schedule_group_auto_reconnect(group_num, group_identifier);
                nudge_public_group_dht(group_num, group_identifier);
                TrifaToxService.wakeup_tox_thread();
                if (attempt + 1 >= GROUP_SEND_MAX_ATTEMPTS)
                {
                    return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
                }
                try
                {
                    Thread.sleep(GROUP_SEND_PEER_RETRY_MS);
                }
                catch (InterruptedException ignored)
                {
                    break;
                }
                continue;
            }

            final long peers = tox_group_peer_count(group_num);
            if (!is_group_text_send_ready(conn, peers))
            {
                // KHANDAQ (0.2.56): connected, but nobody else is in the group; sent now, the message would go to no
                // one. It waits on this device until a member joins (the peer join callback flushes it). No reconnect:
                // the group is connected, and a reconnect would start its discovery over; and no retries, which wait
                // for a connection the group already has.
                nudge_public_group_dht(group_num, group_identifier);
                TrifaToxService.wakeup_tox_thread();
                HelperGeneric.logI(TAG, "send_group_text_message_resilient:alone gn=" + group_num + " id="
                        + group_identifier_short(group_identifier, false) + " peers=" + peers + " -> waits");
                return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
            }

            if ((before != null) && !before_ran)
            {
                // Once, even when toxcore refuses this try and a later one takes the text.
                before_ran = true;
                try
                {
                    before.run();
                }
                catch (Exception e)
                {
                    Log.w(TAG, "send_group_text_message_resilient:before:EE:" + e.getMessage());
                }
            }
            final long message_id = tox_group_send_message(group_num, 0, message);
            if (HelperFriend.is_group_text_send_success(message_id))
            {
                global_last_activity_for_battery_savings_ts = System.currentTimeMillis();
                clear_group_connect_progress(group_identifier);
                log_group_send_diagnostics(group_num, group_identifier, attempt);
                HelperGeneric.logI(TAG, "group_msg_send:ts=" + System.currentTimeMillis() + " gn=" + group_num
                        + " gid=" + group_identifier_short(group_identifier, false) + " msg_id=" + message_id
                        + " peers=" + tox_group_peer_count(group_num) + " conn=" + tox_group_is_connected(group_num)
                        + (message.length() <= 64 ? " text=" + message : ""));
                HelperGeneric.logI(TAG, "send_group_text_message_resilient:ok gn=" + group_num + " id=" + group_identifier
                        + " peers=" + tox_group_peer_count(group_num) + " attempt=" + attempt
                        + " conn=" + tox_group_is_connected(group_num) + " msg_id=" + message_id);
                schedule_group_message_resync(group_num);
                // KHANDAQ (inbox #74): into the ledger of what we sent, with our key in the group now: when the
                // members hand the text back after a leave and a rejoin, it is ours by the ledger (OwnSentLedger).
                note_own_group_text_sent(group_identifier, group_num, message, message_id);
                // KHANDAQ (0.2.69, group message wakes): the text went, now that toxcore gave it its id: the members
                // away who are our contacts wake. Not for a text that waited: it woke them when it began to wait.
                if (wakes)
                {
                    PushPreviewSender.wakeForGroupText(group_num, group_identifier, message, message_id);
                }
                return message_id;
            }

            if (message_id == -2 || message_id == -3 || message_id == -4)
            {
                return message_id;
            }

            TrifaToxService.wakeup_tox_thread();
            if (attempt + 1 >= GROUP_SEND_MAX_ATTEMPTS)
            {
                return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
            }
            try
            {
                Thread.sleep(GROUP_SEND_PEER_RETRY_MS);
            }
            catch (InterruptedException ignored)
            {
                break;
            }
        }

        return GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
    }

    static String group_identifier_short(String group_identifier, boolean uppercase_result)
    {
        try
        {
            if (uppercase_result)
            {
                return (group_identifier.substring(group_identifier.length() - 6,
                                                   group_identifier.length())).toUpperCase(Locale.ENGLISH);
            }
            else
            {
                return group_identifier.substring(group_identifier.length() - 6, group_identifier.length());
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return group_identifier;
        }
    }

    /** Former auto-joined public group; stripped from the app in v0.2.7. */
    private static final String REMOVED_LEGACY_PUBLIC_COMMUNITY_GROUPID =
            "154b3973bd0e66304fd6179a8a54759073649e09e6e368f0334fc6ed666ab762";

    static boolean is_removed_legacy_public_community_group(final String group_identifier)
    {
        if (group_identifier == null)
        {
            return false;
        }
        return REMOVED_LEGACY_PUBLIC_COMMUNITY_GROUPID.equalsIgnoreCase(group_identifier.trim());
    }

    /** Leave tox group, mark left in DB, hide from chat list. */
    static void remove_legacy_public_community_group()
    {
        if (!is_tox_started || orma == null)
        {
            return;
        }

        final String group_identifier = REMOVED_LEGACY_PUBLIC_COMMUNITY_GROUPID;
        try
        {
            set_group_group_we_left(group_identifier);
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num >= 0)
            {
                leave_group_with_notice(group_num, "removed");
                update_savedata_file_wrapper();
            }
            HelperGeneric.logI(TAG, "remove_legacy_public_community_group:done gn=" + group_num);
        }
        catch (Exception e)
        {
            Log.w(TAG, "remove_legacy_public_community_group:EE:" + e.getMessage());
        }
    }

    /** Drop tox groups the user left or that are inactive in DB — stale savedata poisons DHT/mesh. */
    static void prune_stale_tox_groups()
    {
        if (!is_tox_started || orma == null)
        {
            return;
        }
        try
        {
            final long num_groups = MainActivity.tox_group_get_number_groups();
            if (num_groups <= 0)
            {
                return;
            }
            final long[] group_numbers = MainActivity.tox_group_get_grouplist();
            if (group_numbers == null)
            {
                return;
            }

            for (long group_num : group_numbers)
            {
                if (group_num < 0 || is_group_leave_pending(group_num))
                {
                    continue;
                }
                final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
                if (group_identifier == null || is_removed_legacy_public_community_group(group_identifier))
                {
                    continue;
                }

                boolean should_leave = false;
                try
                {
                    final GroupDB row = orma.selectFromGroupDB().
                            group_identifierEq(group_identifier.toLowerCase()).get(0);
                    should_leave = row.group_we_left || !row.group_active;
                }
                catch (Exception not_in_db)
                {
                    // KHANDAQ #202: a group present in tox but ABSENT from GroupDB is the NORMAL state right
                    // after an import (REPLACE wipes GroupDB; FIRST_LAUNCH starts empty). Leaving it here
                    // silently dropped every imported group — the "контакты группы пропадают" report. Keep it.
                    should_leave = false;
                }

                if (should_leave)
                {
                    HelperGeneric.logI(TAG, "prune_stale_tox_groups:leave gn=" + group_num + " id=" + group_identifier);
                    leave_group_with_notice(group_num, "pruned");
                    try
                    {
                        set_group_group_we_left(group_identifier);
                        set_group_inactive(group_identifier);
                    }
                    catch (Exception ignored)
                    {
                    }
                }
            }
            update_savedata_file_wrapper();
        }
        catch (Exception e)
        {
            Log.w(TAG, "prune_stale_tox_groups:EE:" + e.getMessage());
        }
    }

    static String get_group_display_name(final String group_identifier, final String raw_name)
    {
        // KHANDAQ (0.2.57): Khandaq Community goes by its own name whatever its topic says.
        return KhandaqCommunity.displayName(group_identifier, raw_name);
    }

    /**
     * KHANDAQ (0.2.57): the stored name of Khandaq Community is its own (get_group_display_name), also on a row
     * stored before (the founder's topic, an invitation's name) and on a row of it the person left, which toxcore
     * no longer names again: the screens that read the stored name (notifications, the search) say it too. Run at
     * the start, where the groups are loaded.
     */
    static void store_community_display_name()
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT)).
                    name(KhandaqCommunity.DISPLAY_NAME).
                    execute();
        }
        catch (Exception e)
        {
            Log.w(TAG, "store_community_display_name:EE:" + e.getMessage());
        }
    }

    static boolean should_show_group_system_messages(final String group_identifier)
    {
        return PREF__conference_show_system_messages;
    }

    static String format_group_member_count_subtitle(final Context context, final long online_count,
                                                     final long offline_count)
    {
        final long total = Math.max(0L, online_count) + Math.max(0L, offline_count);
        return context.getResources().getQuantityString(R.plurals.group_header_member_count,
                                                        (int) Math.min(total, Integer.MAX_VALUE), total,
                                                        Math.max(0L, online_count));
    }

    static String format_group_list_status_subtitle(final Context context, final String group_identifier)
    {
        final String connecting = format_group_connecting_status_subtitle(context, group_identifier);
        if (connecting != null && !connecting.isEmpty())
        {
            return connecting;
        }
        if (is_group_mesh_degraded(group_identifier))
        {
            return context.getString(R.string.group_header_reconnecting_peers);
        }
        final long[] counts = count_authoritative_group_members(group_identifier);
        return format_group_member_count_subtitle(context, counts[0], counts[1]);
    }

    /**
     * KHANDAQ (#9): member counts taken straight from toxcore's own NGC group state —
     * tox_group_peer_count() = confirmed peers currently online (includes self) and
     * tox_group_offline_peer_count() = saved members that are currently disconnected. Both are part
     * of the group state that NGC synchronises between peers, so every client converges on the SAME
     * "N members · M online" instead of each device deriving a different total from its own local
     * seen-peer DB (which is what made the counts disagree across clients). Cheaper than walking the
     * full peer list too. Falls back to the DB-derived roster when toxcore has no live handle yet.
     */
    // KHANDAQ (#22): this runs in the group-list row bind (UI thread, under the tox lock), so on the
    // chat/group list it was called for every visible row on every rebind/scroll — 3 JNI calls each,
    // which froze older phones. Cache the result per group for a short window: a list count does not
    // need sub-second freshness, and a scroll/tab-switch burst now reuses one computation per group.
    private static final java.util.concurrent.ConcurrentHashMap<String, long[]> ngc_member_count_cache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> ngc_member_count_cache_ts =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long NGC_MEMBER_COUNT_CACHE_TTL_MS = 1500L;

    static long[] count_authoritative_group_members(final String group_identifier)
    {
        if (group_identifier == null)
        {
            return new long[]{0L, 0L};
        }
        final AirLiveOverride.Source standIn = AirLiveOverride.group(group_identifier);
        if (standIn != null)
        {
            return standIn.groupCounts(group_identifier);
        }

        final String key = group_identifier.toLowerCase(Locale.ROOT);
        final long now = System.currentTimeMillis();
        final Long ts = ngc_member_count_cache_ts.get(key);
        if (ts != null && (now - ts) < NGC_MEMBER_COUNT_CACHE_TTL_MS)
        {
            final long[] cached = ngc_member_count_cache.get(key);
            if (cached != null)
            {
                return cached;
            }
        }

        long[] result = null;
        try
        {
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num >= 0)
            {
                // KHANDAQ (QA live, F11): a member that said it is leaving is out of the count at once; toxcore counts
                // it online until its exit, which comes about a minute later on a relay. KHANDAQ (inbox #50): so is a
                // member we removed, which toxcore counts online until its next iteration. The peer list is read only
                // while some member is gone in one of these ways.
                final java.util.Set<String> leaving = GroupPeerKeys.leavingKeys(group_identifier, now);
                final java.util.Set<String> gone = GroupPeerKeys.goneKeys(group_identifier, now);
                final long tox_online = Math.max(0L, tox_group_peer_count(group_num));
                final long online = gone.isEmpty()
                                    ? tox_online
                                    : GroupPeerKeys.onlineWithoutLeaving(tox_online,
                                                                         collect_unique_live_group_pubkeys(group_num),
                                                                         gone);
                // KHANDAQ (QA live, F11): toxcore's offline count is its saved peers, and those keep a member who
                // left until the slot is wanted for another peer. "3 members" stayed after one of three left.
                final long offline = group_offline_count_without_departed(group_identifier, group_num,
                                                                          tox_group_offline_peer_count(group_num),
                                                                          leaving);
                if (online > 0 || offline > 0)
                {
                    result = new long[]{online, offline};
                }
            }
        }
        catch (Throwable ignored)
        {
        }

        if (result == null)
        {
            result = count_visible_group_members(group_identifier);
        }

        ngc_member_count_cache.put(key, result);
        ngc_member_count_cache_ts.put(key, now);
        return result;
    }

    static String format_group_connecting_status_subtitle(final Context context, final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier) || context == null)
        {
            return null;
        }
        if (!is_group_join_still_in_progress(group_identifier))
        {
            return null;
        }
        return context.getString(R.string.group_header_reconnecting_peers);
    }

    static boolean is_group_join_still_in_progress(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return false;
        }
        if (is_group_peer_discovery_in_progress(group_identifier))
        {
            return true;
        }
        try
        {
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num < 0)
            {
                return get_group_connect_attempt(group_identifier) > 0;
            }
            final int conn = tox_group_is_connected(group_num);
            // CONNECTED (even alone as founder) is not "still connecting" — show member count instead.
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                clear_group_connect_progress(group_identifier);
                return false;
            }
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
            {
                return is_group_peer_discovery_in_progress(group_identifier);
            }
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value)
            {
                return get_group_connect_attempt(group_identifier) > 0
                        && group_connect_elapsed_ms(group_identifier) < 90_000L;
            }
            return false;
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    static boolean should_refresh_group_connect_header(final String group_identifier)
    {
        return is_group_join_still_in_progress(group_identifier)
               || is_group_mesh_degraded(group_identifier);
    }

    static String humanize_group_connection_status(final Context context, final int connection_status)
    {
        return humanize_group_connection_status(context, connection_status, null);
    }

    static String humanize_group_connection_status(final Context context, final int connection_status,
                                                   @Nullable final String group_identifier)
    {
        if (connection_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            if (group_identifier != null && is_group_mesh_degraded(group_identifier))
            {
                return context.getString(R.string.group_header_reconnecting_peers);
            }
            return context.getString(R.string.group_info_connection_connected);
        }
        if (connection_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
        {
            return context.getString(R.string.group_info_connection_connecting);
        }
        return context.getString(R.string.group_info_connection_disconnected);
    }

    static String humanize_group_role(final Context context, final int role)
    {
        if (role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_FOUNDER.value)
        {
            return context.getString(R.string.group_info_role_founder);
        }
        if (role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value)
        {
            return context.getString(R.string.group_info_role_moderator);
        }
        if (role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value)
        {
            return context.getString(R.string.group_info_role_observer);
        }
        return context.getString(R.string.group_info_role_user);
    }

    static String humanize_group_privacy(final Context context, final int privacy_state)
    {
        if (privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            return context.getString(R.string.group_info_privacy_public);
        }
        if (privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value)
        {
            return context.getString(R.string.group_info_privacy_private);
        }
        return context.getString(R.string.group_info_privacy_unknown);
    }

    static final class GroupMemberDisplay
    {
        String pubkey;
        String name;
        /**
         * KHANDAQ (docs/NAMES.md §5.5): the name before " #A1B2C3" was put next to it for a member that shares it;
         * null while it has no such tag. A mention handle is made from it.
         */
        String untagged_name;
        boolean online;
        boolean self;
        boolean probable_bot;
        int connection_status;
        long last_seen_ms;
        /** KHANDAQ (inbox #105): toxcore lists the member now. */
        boolean listed;
        /** KHANDAQ (inbox #105): the role kept here for a member toxcore does not list. */
        int stored_role = AirGroupModel.ROLE_UNKNOWN;
    }

    /** KHANDAQ (inbox #105): what the numbers and the list of a group's members are made of (GroupMemberCounts). */
    static final class GroupMembersRead
    {
        /** You, the members toxcore lists and every other one this device keeps; nobody who is gone, each key once. */
        List<GroupMemberDisplay> members = new ArrayList<>();
        /** The members that left or were removed, lower case. */
        final java.util.Set<String> gone = new java.util.HashSet<>();
        /** The keys we had in the group before the one we have now, lower case. */
        final java.util.Set<String> own_previous = new java.util.HashSet<>();
        /** The keys of both that toxcore lists all the same: in its count, and no members. */
        final List<String> listed_left_out = new ArrayList<>();
        /** toxcore's count of the peers, us included; 0 while it does not have the group. */
        long peer_count = 0L;
    }

    private static final ConcurrentHashMap<String, Long> group_peer_last_online_ms = new ConcurrentHashMap<>();

    // KHANDAQ (#50): group-peer presence is LEVEL-triggered (polled every render, no persistence),
    // unlike the EDGE-triggered + persisted 1:1 status, so a peer flickers offline during the brief
    // peer_id-rejoin / relay-flap gaps NGC churn produces. Treat a peer online if toxcore reports
    // UDP/TCP now OR it was seen live within this grace window — bounded, driven only by real sightings.
    private static final long GROUP_PEER_ONLINE_GRACE_MS = 25_000L;

    static String group_peer_seen_key(final String group_id, final String pubkey)
    {
        return group_id.toLowerCase(Locale.ENGLISH) + "|" + pubkey.toLowerCase(Locale.ENGLISH);
    }

    /**
     * KHANDAQ (task 48, PWR-03): how long a member's sightings while it is online (its texts, the reads of the list of
     * members) do not ask for its files again (touch_group_peer_online_again), on the clock that goes on while the
     * phone sleeps. Each of them read every file of the member and asked for those not here, through the 15 s of each
     * file (schedule_auto_retry_group_file_download): a member who writes much cost a read of all its files at each
     * text. A join asks at once all the same, and a member who left and comes back is asked at once by its first
     * sighting.
     */
    static final long GROUP_PEER_FILES_ASK_WINDOW_MS = 15_000L;
    /** The members whose 15 s this keeps, at most; past them, those that ended go, else all, and are asked again. */
    static final int GROUP_PEER_FILES_ASK_WINDOW_MAX = 4096;
    /** When each member's files were last asked for, by group_peer_seen_key: SystemClock.elapsedRealtime(). */
    private static final ConcurrentHashMap<String, Long> group_peer_files_asked_ms = new ConcurrentHashMap<>();

    /** A member seen online as it joins the group: its files are asked for at once. */
    static void touch_group_peer_online(final String group_id, final String pubkey)
    {
        touch_group_peer_online(group_id, pubkey, false);
    }

    /**
     * KHANDAQ (task 48, PWR-03): a member seen online again while it is in the group (its text, a read of the list of
     * members): its files are asked for once in GROUP_PEER_FILES_ASK_WINDOW_MS of the last time they were.
     */
    static void touch_group_peer_online_again(final String group_id, final String pubkey)
    {
        touch_group_peer_online(group_id, pubkey, true);
    }

    private static void touch_group_peer_online(final String group_id, final String pubkey, final boolean again)
    {
        if ((group_id == null) || (pubkey == null))
        {
            return;
        }
        final String seen_key = group_peer_seen_key(group_id, pubkey);
        group_peer_last_online_ms.put(seen_key, System.currentTimeMillis());
        if (group_peer_files_ask_due(seen_key, again, SystemClock.elapsedRealtime()))
        {
            retry_pending_incoming_group_files_for_peer(group_id, pubkey);
        }
        // KHANDAQ (#247): outgoing needed the same trigger and did not have it. A peer coming back
        // only ever revived INCOMING transfers; the outgoing sweep hung off on_group_connected, so a
        // file queued while the group was already connected but the peer absent was never
        // reconsidered — that callback had long since fired and does not fire again. The row then sat
        // at "connecting" forever. retry_pending_outgoing_group_files' own comment already claims it
        // runs on "group reconnect / peer online", so the intent was there; only the wiring was not.
        if (should_run_group_maintenance(group_id, group_last_outgoing_file_sweep_ms,
                                         GROUP_OUTGOING_FILE_SWEEP_MIN_INTERVAL_MS))
        {
            retry_pending_outgoing_group_files(group_id);
        }
    }

    // A peer sighting is a frequent event - NGC presence flickers constantly (see #84) - and the
    // outgoing sweep costs a DB select plus a blocking tombstone lookup per row, so the new trigger
    // is throttled per group rather than run on every sighting. 15s matches the per-message
    // auto-retry cooldown the sweep feeds into, so a tighter interval could not act any sooner.
    private static final long GROUP_OUTGOING_FILE_SWEEP_MIN_INTERVAL_MS = 15_000L;
    private static final ConcurrentHashMap<String, Long> group_last_outgoing_file_sweep_ms =
            new ConcurrentHashMap<>();

    /**
     * KHANDAQ (task 48, PWR-03): whether a sighting of the member of {@code seen_key} asks for its files now, at
     * {@code now_ms} (SystemClock.elapsedRealtime()): a join always, a sighting {@code again} once in
     * GROUP_PEER_FILES_ASK_WINDOW_MS. The member's 15 s start again when it does.
     */
    static boolean group_peer_files_ask_due(final String seen_key, final boolean again, final long now_ms)
    {
        final Long asked = group_peer_files_asked_ms.get(seen_key);
        if (again && (asked != null) && (now_ms - asked < GROUP_PEER_FILES_ASK_WINDOW_MS))
        {
            return false;
        }
        if ((asked == null) && (group_peer_files_asked_ms.size() >= GROUP_PEER_FILES_ASK_WINDOW_MAX))
        {
            group_peer_files_asked_ms.values().removeIf(at -> now_ms - at >= GROUP_PEER_FILES_ASK_WINDOW_MS);
            if (group_peer_files_asked_ms.size() >= GROUP_PEER_FILES_ASK_WINDOW_MAX)
            {
                group_peer_files_asked_ms.clear();
            }
        }
        group_peer_files_asked_ms.put(seen_key, now_ms);
        return true;
    }

    /** KHANDAQ (task 48, PWR-03): a member that went: its next sighting asks for its files at once. */
    static void forget_group_peer_files_asked(final String group_identifier, final String pubkey)
    {
        if ((group_identifier != null) && (pubkey != null))
        {
            group_peer_files_asked_ms.remove(group_peer_seen_key(group_identifier, pubkey));
        }
    }

    /**
     * KHANDAQ (task 48, PWR-03): a group that we left, deleted or joined again: the next sighting of each of its
     * members asks for their files at once.
     */
    static void forget_group_peer_files_asked_in_group(final String group_identifier)
    {
        if (group_identifier != null)
        {
            final String of_group = group_identifier.toLowerCase(Locale.ENGLISH) + "|";
            group_peer_files_asked_ms.keySet().removeIf(key -> key.startsWith(of_group));
        }
    }

    /** KHANDAQ (task 48, PWR-03): a new session, after a profile switch or a restart of the service in this process. */
    static void forget_all_group_peer_files_asked()
    {
        group_peer_files_asked_ms.clear();
    }

    // KHANDAQ (QA live, F11): the key comes in from the exit callback (take_exiting_group_peer_pubkey). Looked up
    // here by peer id it was always empty, toxcore having dropped the peer already, so a last sighting was never kept.
    static void record_group_peer_last_seen_on_exit(final String group_identifier, final String pubkey)
    {
        try
        {
            if (TextUtils.isEmpty(group_identifier) || TextUtils.isEmpty(pubkey))
            {
                return;
            }
            final long now = System.currentTimeMillis();
            touch_group_peer_online(group_identifier, pubkey);
            // KHANDAQ (task 48, PWR-03): it went; when it comes back, its first sighting asks for its files.
            forget_group_peer_files_asked(group_identifier, pubkey);
            orma.updateGroupPeerDB().group_identifierEq(group_identifier.toLowerCase()).
                    tox_group_peer_pubkeyEq(pubkey).
                    last_update_timestamp(now).
                    execute();
        }
        catch (Exception ignored)
        {
        }
    }

    static long resolve_group_peer_last_seen_ms(final String group_id, final String pubkey, final GroupPeerDB db)
    {
        Long from_memory = group_peer_last_online_ms.get(group_peer_seen_key(group_id, pubkey));
        final long from_db = db != null ? db.last_update_timestamp : 0L;
        if (from_memory != null && from_memory > from_db)
        {
            return from_memory;
        }
        if (from_db > 0L)
        {
            return from_db;
        }
        return from_memory != null ? from_memory : 0L;
    }

    static boolean is_group_peer_online(final int connection_status)
    {
        return connection_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value
               || connection_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    }

    static boolean is_group_message_sender_online(final GroupMessage message)
    {
        if ((message == null) || (message.group_identifier == null) || (message.tox_group_peer_pubkey == null))
        {
            return false;
        }
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the bytes of a row of the history
        // that keeps its author's signature come from its sources: one of them in the group is its sender here.
        if (GroupFileSources.sourced(message))
        {
            return GroupFileSources.hasSource(message, NgcGroupFileTransfer.sourceInGroup(message.group_identifier),
                                              System.currentTimeMillis());
        }
        return is_group_peer_key_online(message.group_identifier, message.tox_group_peer_pubkey);
    }

    /** Whether the member of {@code peer_pubkey} is in the group and online, or was seen within the grace window. */
    static boolean is_group_peer_key_online(final String group_identifier, final String peer_pubkey)
    {
        if ((group_identifier == null) || (peer_pubkey == null))
        {
            return false;
        }

        final long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num < 0)
        {
            return false;
        }

        final long peer_id = get_group_peernum_from_peer_pubkey(group_identifier, peer_pubkey);
        if (peer_id < 0)
        {
            // KHANDAQ (0.2.59, group files): a sender not in the group (it left, or timed out and comes back with a new
            // join) is away, connected as the group may be: only the sender of a file sends its chunks. It counted as
            // online, and the receive watchdog as silent: QA live of 0.2.59 saw a phone, back on another address, time
            // its sender out and give the file up a second before the sender came back. Away, the silence starts
            // again once the sender is back, and its return resumes the file (touch_group_peer_online).
            return false;
        }

        final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
        if (is_group_peer_online(conn))
        {
            return true;
        }
        // KHANDAQ (#50): grace window so the message-sender dot matches the member-list presence.
        final long last_seen = resolve_group_peer_last_seen_ms(group_identifier, peer_pubkey, null);
        return last_seen > 0 && (System.currentTimeMillis() - last_seen) <= GROUP_PEER_ONLINE_GRACE_MS;
    }

    /**
     * All other online peers in the group — chunked FT uses private fan-out to every one
     * (ghost/stale peer ids are common; picking a single lowest id often misses the real peer).
     */
    // KHANDAQ (#126): when per-peer NGC status reads NONE for everyone, unicast to all peers only if the group
    // is this small — protects large groups from a blind lossless fan-out to dozens of members.
    private static final int MAX_UNICAST_FANOUT_WHEN_STATUS_UNKNOWN = 8;

    static long[] pickChunkedFileUnicastPeerIds(final long groupNum)
    {
        if (groupNum < 0)
        {
            return new long[0];
        }
        try
        {
            final long selfPeerId = tox_group_self_get_peer_id(groupNum);
            final long[] peers = tox_group_get_peerlist(groupNum);
            if (peers == null)
            {
                return new long[0];
            }
            final java.util.ArrayList<Long> online = new java.util.ArrayList<>();
            final java.util.ArrayList<Long> reachable = new java.util.ArrayList<>();
            for (final long peerId : peers)
            {
                if (peerId < 0 || peerId == selfPeerId)
                {
                    continue;
                }
                reachable.add(peerId);
                if (!is_group_peer_online(tox_group_peer_get_connection_status(groupNum, peerId)))
                {
                    continue;
                }
                online.add(peerId);
            }
            // KHANDAQ (#126): NGC per-peer connection status frequently reads NONE even for reachable peers
            // (packets route via the group mesh), which leaves 'online' empty -> the sender latches onto a
            // ghost id / empty target and the receiver gets ~0 chunks on the first pass, limping along on slow
            // NACK recovery. When the GROUP itself is connected and SMALL, unicast to every real peer regardless
            // of cached per-peer status (a private send self-verifies via its return code). Bounded to small
            // groups so large groups keep the status-gated selection (no blind lossless fan-out to dozens).
            if (online.isEmpty() && !reachable.isEmpty()
                    && reachable.size() <= MAX_UNICAST_FANOUT_WHEN_STATUS_UNKNOWN
                    && tox_group_is_connected(groupNum)
                            == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                java.util.Collections.sort(reachable);
                final long[] out = new long[reachable.size()];
                for (int i = 0; i < reachable.size(); i++)
                {
                    out[i] = reachable.get(i);
                }
                HelperGeneric.logI(TAG, "pickChunkedFileUnicastPeerIds:status-blind fallback peers=" + reachable.size());
                return out;
            }
            java.util.Collections.sort(online);
            final long[] out = new long[online.size()];
            for (int i = 0; i < online.size(); i++)
            {
                out[i] = online.get(i);
            }
            return out;
        }
        catch (Exception ignored)
        {
            return new long[0];
        }
    }

    /**
     * @return first online peer, or {@code -1} if none
     */
    static long pickChunkedFileUnicastPeerId(final long groupNum)
    {
        final long[] ids = pickChunkedFileUnicastPeerIds(groupNum);
        return ids.length > 0 ? ids[0] : -1L;
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Long> group_file_auto_retry_ts =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final long GROUP_FILE_AUTO_RETRY_COOLDOWN_MS = 15_000L;

    static void schedule_auto_retry_group_file_download(final GroupMessage message)
    {
        schedule_auto_retry_group_file(message, false);
    }

    static void schedule_auto_retry_group_file_send(final GroupMessage message)
    {
        schedule_auto_retry_group_file(message, true);
    }

    private static void schedule_auto_retry_group_file(final GroupMessage message, final boolean outgoing)
    {
        if ((message == null) || (message.group_identifier == null) || (message.msg_id_hash == null))
        {
            return;
        }
        if (outgoing)
        {
            // KHANDAQ (0.2.56): our file is whole on this device, so isGroupMessageMediaReady said "ready" for every
            // one of them and no outgoing file was ever sent again from here. What counts is whether it is still ours
            // to send and nothing brings it (a file that waits for a member goes from the service's tick).
            if (!NgcGroupFileTransfer.needsOutgoingResume(message.group_identifier, message.msg_id_hash))
            {
                return;
            }
        }
        else
        {
            if (HelperFiletransfer.isGroupMessageMediaReady(message, null))
            {
                return;
            }
            if (!is_group_message_sender_online(message))
            {
                return;
            }
            // KHANDAQ (0.2.56): a file given up after a minute of silence asks no more by itself; its row offers to
            // download it again (NgcFileNackBudget).
            if (NgcGroupFileTransfer.hasGivenUpReceive(message.group_identifier, message.msg_id_hash))
            {
                return;
            }
        }

        final String key = ngc_file_progress_key(message.group_identifier, message.msg_id_hash);
        final long now = System.currentTimeMillis();
        final Long last = group_file_auto_retry_ts.get(key);
        if ((last != null) && ((now - last) < GROUP_FILE_AUTO_RETRY_COOLDOWN_MS))
        {
            return;
        }
        group_file_auto_retry_ts.put(key, now);

        if (main_handler_s != null)
        {
            main_handler_s.post(() ->
            {
                if (outgoing)
                {
                    // KHANDAQ (audit2 #5): automatic path — must NOT lift a user cancel.
                    resume_group_file_send(message);
                }
                else
                {
                    retry_group_incoming_file_download(message);
                }
            });
        }
    }

    static void retry_pending_incoming_group_files_for_peer(final String groupId, final String peerPubkey)
    {
        if ((groupId == null) || (peerPubkey == null) || (orma == null))
        {
            return;
        }

        try
        {
            // KHANDAQ (task 48, PWR-03): through the index of the member's key (GroupMessage.tox_group_peer_pubkeyEq and
            // the terms beside it), not every file of every group.
            final List<GroupMessage> pending = orma.selectFromGroupMessage().
                    group_identifierWithKeyEq(groupId.toLowerCase(Locale.ROOT)).
                    tox_group_peer_pubkeyEq(peerPubkey).
                    TRIFA_MESSAGE_TYPEWithKeyEq(TRIFA_MSG_FILE.value).
                    directionWithKeyEq(0).
                    toList();

            for (GroupMessage gm : pending)
            {
                if (!HelperFiletransfer.isGroupMessageMediaReady(gm, null))
                {
                    // KHANDAQ (#84): route through the 15s-cooldown'd scheduler instead of calling
                    // retry directly. NGC peer presence flickers constantly, and an unguarded retry on
                    // every sighting re-requested the in-flight download over and over. The scheduler
                    // also re-checks sender-online before firing.
                    schedule_auto_retry_group_file_download(gm);
                }
            }
            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): and the files of the history
            // whose source it is, as their author or as a member that holds them.
            for (final String fileIdHex : GroupFileSources.filesOf(groupId, peerPubkey))
            {
                final GroupMessage gm = find_group_message_by_msg_id_hash(groupId, fileIdHex);
                if (gm != null)
                {
                    group_file_source_came(gm);
                }
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "retry_pending_incoming_group_files_for_peer:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a source of the bytes of a row of the
     * history that keeps its author's signature came, into the group or by its record: a file that stopped with no
     * source, or was given up, is asked again from its first source; one that waits is asked as any file is.
     */
    static void group_file_source_came(final GroupMessage gm)
    {
        if (!GroupFileSources.sourced(gm) || HelperFiletransfer.isGroupMessageMediaReady(gm, null))
        {
            return;
        }
        if (GroupFileSources.stopped(gm) || NgcGroupFileTransfer.hasGivenUpReceive(gm.group_identifier, gm.msg_id_hash))
        {
            GroupFileSources.askedAgain(gm.group_identifier, gm.msg_id_hash);
            NgcGroupFileTransfer.restartReceiveRequests(gm.group_identifier, gm.msg_id_hash);
        }
        schedule_auto_retry_group_file_download(gm);
    }

    static boolean is_ngc_transfer_started(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        return ngc_transfer_start_ts.containsKey(ngc_file_progress_key(groupId, msgIdHash));
    }

    static void retry_pending_outgoing_group_files(final String groupId)
    {
        if ((groupId == null) || (orma == null))
        {
            return;
        }

        try
        {
            final List<GroupMessage> outgoing = orma.selectFromGroupMessage().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    toList();

            if (outgoing == null)
            {
                return;
            }

            for (GroupMessage gm : outgoing)
            {
                // KHANDAQ (0.2.56): not isGroupMessageMediaReady, which is true for every file of ours (it is whole
                // here) and so skipped them all: whether it is still ours to send and nothing brings it.
                if (!NgcGroupFileTransfer.needsOutgoingResume(gm.group_identifier, gm.msg_id_hash))
                {
                    continue;
                }
                // KHANDAQ (audit2 #5): this is the auto-resume after a crash/restart, and it is the
                // reason the tombstone is read lazily from the DB rather than kept in memory only.
                // KHANDAQ (audit3 #2): describing the guard as "skips user cancels" was wrong — the
                // call below is is_ngc_send_cancelled(), which skips a row for THREE reasons:
                //   1. the user cancelled it -> persisted tombstone, must stay cancelled forever;
                //   2. it is in ngc_cancelled_sends, the session-only cancel. KHANDAQ (0.2.56): a newer send
                //      no longer supersedes a file (cancelStaleOutgoingChunkedSends is gone), so only a user
                //      cancel puts a file there, together with its tombstone;
                //   3. the tombstone row could not be read at all right now (audit3 #1 fails closed).
                //      Nothing is cached in that case, so the row is simply reconsidered the next time
                //      this runs (group reconnect / peer online) instead of being sent blind.
                // An honest interrupted upload is in none of those states and still reaches the
                // scheduler below, which is what makes crash-then-resume work.
                if (is_ngc_send_cancelled(gm.group_identifier, gm.msg_id_hash))
                {
                    continue;
                }
                clear_ngc_file_transfer_failed(gm.group_identifier, gm.msg_id_hash);
                schedule_auto_retry_group_file_send(gm);
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "retry_pending_outgoing_group_files:EE:" + e.getMessage());
        }
    }

    static void retry_group_incoming_file_download(final GroupMessage message)
    {
        if ((message == null) || (message.group_identifier == null) || (message.msg_id_hash == null))
        {
            return;
        }
        if (HelperFiletransfer.isGroupMessageMediaReady(message, null))
        {
            return;
        }
        // KHANDAQ (#120): respect the attachment-download policy for the auto-retry callers (peer-online
        // resume, stall watchdog, scheduler). The manual onRetry path sets the bypass marker before
        // calling, so a user-initiated download is never blocked here.
        if (!ngc_incoming_download_allowed(message))
        {
            return;
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a row of the history asks by itself
        // only while fewer than 4 rows of the history of its chat come; past them it waits for a tap.
        if (!GroupFileRecordClient.asks(message))
        {
            return;
        }

        clear_ngc_file_transfer_failed(message.group_identifier, message.msg_id_hash);

        // KHANDAQ (X-5, docs/LARGE-FILES.md section 2, 12.12.2026): a file of one packet the person tapped (one not taken
        // when it came, live or relayed by the history) is asked of its author with REQUEST 0x14, as a file of chunks
        // is, and the answer (a BEGIN and its one chunk) fills its row. Asked for the history again, the file came back
        // as a row already held and was turned away (handle_incoming_sync_group_file), so the tap fetched nothing.
        // KHANDAQ (GRP-28, docs/LARGE-FILES.md section 5): so does a file of one packet whose BEGIN is here (an
        // assembly receives it), on a retry that no tap made too: it asks for its one chunk.
        if (NgcGroupFileTransfer.shouldUseChunkedTransfer(message.filesize)
            || NgcGroupFileTransfer.hasIncomingAssembly(message.group_identifier, message.msg_id_hash)
            || is_ngc_manual_download_requested(message.group_identifier, message.msg_id_hash))
        {
            // Resumable: keep partial progress (prepareRetryReceive is non-destructive); never reset UI to 0.
            NgcGroupFileTransfer.prepareRetryReceive(message);
            // KHANDAQ (#84): do NOT call record_ngc_transfer_started here — it removes
            // ngc_file_transfer_bytes_done (the map that drives the % bar), so every retry tick snapped
            // a healthy 90% download back to 0% and re-streamed from chunk 0. On RESUME we only bump the
            // last-progress timestamp (so the stall watchdog backs off) and re-issue the partial resend
            // request; the assembled chunks and byte count are preserved.
            touch_ngc_transfer_progress(message.group_identifier, message.msg_id_hash);
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): one that waited for its sender, who is back
            // (touch_group_peer_online), asks now with a new window of requests.
            NgcGroupFileTransfer.receiveSenderBack(message.group_identifier, message.msg_id_hash);
            NgcGroupFileTransfer.sendFileResendRequest(message);
            arm_ngc_incoming_file_timeout(message.group_identifier, message.msg_id_hash);
            post_group_file_progress_refresh(message.group_identifier, message.msg_id_hash);
            TrifaToxService.wakeup_tox_thread();
            return;
        }

        final long group_num = tox_group_by_groupid__wrapper(message.group_identifier);
        if (group_num < 0)
        {
            return;
        }

        final long sender_peer = get_group_peernum_from_peer_pubkey(message.group_identifier,
                message.tox_group_peer_pubkey);
        if (sender_peer >= 0
                && is_group_peer_online(tox_group_peer_get_connection_status(group_num, sender_peer)))
        {
            sync_group_message_history(group_num, sender_peer);
        }
        else
        {
            request_history_sync_from_transport_peers(group_num, message.group_identifier);
        }

        arm_ngc_incoming_file_timeout(message.group_identifier, message.msg_id_hash);
        post_group_file_progress_refresh(message.group_identifier, message.msg_id_hash);
        TrifaToxService.wakeup_tox_thread();
    }

    static boolean is_likely_automated_test_peer(final String group_identifier, final String name, final String pubkey)
    {
        // KHANDAQ (inbox #105): the contacts are read for such a name only, not for every row of a member list.
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): the contact is the one the group exchange links to the member, not the
        // friend list, where a key in a group never is (GroupMemberCounts.isTestClient).
        return is_automated_test_name(name)
               && GroupMemberCounts.isTestClient(name, false,
                                                 GroupContactExchange.contactOfMember(group_identifier, pubkey) != null);
    }

    /** KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 6): the names of automated test clients, the bot cases. */
    static boolean is_automated_test_name(@Nullable final String name)
    {
        if (name != null)
        {
            final String n = name.trim();
            if (n.matches("(?i)^(tt2|uh2)\\s+\\d+$"))
            {
                return true;
            }
            if (n.contains("TrifaMaterial") || n.contains("envsh") || n.startsWith("zzzzzoffline"))
            {
                return true;
            }
            if (n.matches("(?i)^0seid0[-_].*"))
            {
                return true;
            }
            if (n.matches("(?i)^venom-ngc.*"))
            {
                return true;
            }
        }

        return false;
    }

    static boolean should_hide_peer_from_member_lists(final String group_identifier, final String name,
                                                      final String pubkey)
    {
        return is_likely_automated_test_peer(group_identifier, name, pubkey);
    }

    static boolean is_valid_group_peer_pubkey(@Nullable final String pubkey)
    {
        return is_valid_tox_public_key(pubkey);
    }

    @Nullable
    static String resolve_group_self_pubkey(final long group_num)
    {
        if (group_num < 0)
        {
            return null;
        }
        try
        {
            final String pubkey = tox_group_self_get_public_key(group_num);
            if (!is_valid_group_peer_pubkey(pubkey))
            {
                return null;
            }
            return pubkey.trim();
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    static String resolve_group_self_raw_name(final long group_num)
    {
        if (group_num >= 0)
        {
            try
            {
                final String group_name = tox_group_self_get_name_safe(group_num);
                if (!TextUtils.isEmpty(group_name) && !"-1".equals(group_name))
                {
                    return sanitize_group_peer_name(group_name);
                }
            }
            catch (Throwable ignored)
            {
            }
        }

        try
        {
            if (tox_self_get_name_size() > 0)
            {
                final String global_name = tox_self_get_name();
                if (!TextUtils.isEmpty(global_name) && !"-1".equals(global_name))
                {
                    return sanitize_group_peer_name(global_name);
                }
            }
        }
        catch (Throwable ignored)
        {
        }

        return get_group_peer_join_name();
    }

    /**
     * KHANDAQ (docs/NAMES.md §3.3): the core side of a name the person sets (the profile's, a group's own): only a
     * name validate_own_name accepts goes to toxcore, and as it normalizes it; null for any other, and nothing is
     * sent. The UI never offers one; this refuses it on every path that would.
     */
    @Nullable
    static String own_name_to_set(@Nullable final String typed)
    {
        return OwnNameField.nameToKeep(typed, false);
    }

    /**
     * KHANDAQ (docs/NAMES.md §3.3, §3.5): the stored own name as it goes out by itself (a join, a new group, the
     * groups that follow the profile): normalized when it is valid; a legacy name that breaks the rules goes out as
     * today (trimmed, one line, cut to the group limit) until the person saves another, which the banner asks for.
     * Nothing changes silently.
     */
    static String own_name_to_announce(@Nullable final String stored)
    {
        final String valid = own_name_to_set(stored);
        return (valid != null) ? valid : sanitize_group_peer_name(stored);
    }

    /** Push profile nick into every active NGC group so member lists and messages stay in sync. */
    static void sync_self_display_name_to_all_groups(@Nullable final String name)
    {
        if (!is_tox_started || TextUtils.isEmpty(name))
        {
            return;
        }

        try
        {
            final String sanitized = own_name_to_announce(name);
            if (TextUtils.isEmpty(sanitized))
            {
                return;
            }

            final long[] groups = tox_group_get_grouplist();
            if (groups == null)
            {
                return;
            }

            for (long group_num : groups)
            {
                if (is_group_leave_pending(group_num))
                {
                    continue;
                }
                // KHANDAQ (tester 21.11, 8257): a group whose settings gave you a name of its own keeps it.
                if (get_group_own_name(tox_group_by_groupnum__wrapper(group_num)) != null)
                {
                    continue;
                }
                try
                {
                    tox_group_self_set_name(group_num, sanitized);
                }
                catch (Exception ignored)
                {
                }
            }
            TrifaToxService.wakeup_tox_thread();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sync_self_display_name_to_all_groups:EE:" + e.getMessage());
        }
    }

    static void apply_group_self_display_name(final long group_num)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        try
        {
            // KHANDAQ (tester 21.11, 8257): the group's own name when it has one; the join may have taken another.
            final String own = get_group_own_name(tox_group_by_groupnum__wrapper(group_num));
            final String nick = (own != null) ? own : resolve_group_self_raw_name(group_num);
            if (!TextUtils.isEmpty(nick))
            {
                tox_group_self_set_name(group_num, own_name_to_announce(nick));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // KHANDAQ (tester 21.11, 8257): your own name in each group (GroupOwnNames), read once per group and kept here; a
    // group without one is kept as NO_GROUP_OWN_NAME. Written under the lock. A new tox session reads them again: it
    // may be another profile's.
    private static final ConcurrentHashMap<String, String> group_own_names = new ConcurrentHashMap<>();
    private static final String NO_GROUP_OWN_NAME = "";
    private static final Object group_own_names_lock = new Object();

    /** The name the group's settings gave you in the group, or null when it goes by the profile name. */
    @Nullable
    static String get_group_own_name(@Nullable final String group_identifier)
    {
        final String row = GroupOwnNames.rowKey(group_identifier);
        if (row == null)
        {
            return null;
        }
        final String known = group_own_names.get(row);
        if (known != null)
        {
            return known.isEmpty() ? null : known;
        }
        if (orma == null)
        {
            return null;
        }
        final String read = GroupOwnNames.decode(HelperGeneric.get_g_opts(row));
        group_own_names.putIfAbsent(row, (read == null) ? NO_GROUP_OWN_NAME : read);
        return read;
    }

    /**
     * Keeps the name the group's settings set in toxcore as the group's own; the profile name, or none, makes the
     * group follow the profile name again.
     */
    static void set_group_own_name(@Nullable final String group_identifier, @Nullable final String name)
    {
        final String row = GroupOwnNames.rowKey(group_identifier);
        if ((row == null) || (orma == null))
        {
            return;
        }
        final String keep = GroupOwnNames.nameToKeep(name, get_group_peer_join_name());
        synchronized (group_own_names_lock)
        {
            if (keep == null)
            {
                HelperGeneric.del_g_opts(row);
                group_own_names.put(row, NO_GROUP_OWN_NAME);
            }
            else
            {
                HelperGeneric.set_g_opts(row, keep);
                group_own_names.put(row, keep);
            }
        }
        HelperGeneric.logI(TAG, "group own name " + ((keep == null) ? "follows the profile" : "kept") + " id="
                                + group_identifier_short(group_identifier, false));
    }

    /** At the start of a tox session: the names are read again, from the database of the profile now open. */
    static void forget_group_own_names_read()
    {
        group_own_names.clear();
    }

    /** The name a join of this group takes: the group's own name when it has one, else the profile name. */
    static String get_group_peer_join_name(@Nullable final String group_identifier)
    {
        return GroupOwnNames.joinName(get_group_own_name(group_identifier), get_group_peer_join_name());
    }

    static int compare_group_members(final boolean self1, final boolean online1, final String name1,
                                     final long last_seen1, final boolean self2, final boolean online2,
                                     final String name2, final long last_seen2)
    {
        if (self1 != self2)
        {
            return self1 ? -1 : 1;
        }
        if (online1 != online2)
        {
            return online1 ? -1 : 1;
        }
        if (!online1 && !online2 && last_seen1 != last_seen2)
        {
            return Long.compare(last_seen2, last_seen1);
        }
        final String n1 = name1 == null ? "" : name1;
        final String n2 = name2 == null ? "" : name2;
        return n1.compareToIgnoreCase(n2);
    }

    static String format_group_member_list_label(final Context context, final String pubkey, final String raw_name,
                                                 final boolean online, final boolean is_self)
    {
        String label = format_group_peer_list_display_name(pubkey, raw_name);
        if (is_self && context != null)
        {
            label = label + " (" + context.getString(R.string.add_self_contact_suffix) + ")";
        }
        return label;
    }

    static String format_group_member_last_seen_relative(final Context context, final long last_seen_ms)
    {
        if (last_seen_ms <= 0L)
        {
            return context.getString(R.string.group_member_last_seen_long_ago);
        }
        final long delta_ms = Math.max(0L, System.currentTimeMillis() - last_seen_ms);
        if (delta_ms < 60_000L)
        {
            return context.getString(R.string.group_member_last_seen_just_now);
        }
        final long minutes = delta_ms / 60_000L;
        if (minutes < 60L)
        {
            return context.getResources().getQuantityString(R.plurals.group_member_last_seen_minutes,
                                                              (int) minutes, (int) minutes);
        }
        final long hours = minutes / 60L;
        if (hours < 48L)
        {
            return context.getResources().getQuantityString(R.plurals.group_member_last_seen_hours,
                                                              (int) hours, (int) hours);
        }
        return context.getString(R.string.group_member_last_seen_long_ago);
    }

    static String format_group_member_status_line(final Context context, final boolean online, final long last_seen_ms)
    {
        if (online)
        {
            return context.getString(R.string.group_info_member_online);
        }
        if (last_seen_ms > 0L)
        {
            return format_group_member_last_seen_relative(context, last_seen_ms);
        }
        return context.getString(R.string.group_info_member_offline);
    }

    static long[] count_visible_group_members(final String group_identifier)
    {
        long online = 0L;
        long offline = 0L;
        try
        {
            final List<GroupMemberDisplay> members =
                    dedupe_group_members_for_display(collect_group_members_for_display(group_identifier));
            for (GroupMemberDisplay member : members)
            {
                if (member.online)
                {
                    online++;
                }
                else
                {
                    offline++;
                }
            }
        }
        catch (Throwable ignored)
        {
        }
        return new long[]{online, offline};
    }

    /** Unique pubkeys currently in toxcore's live group peer list. */
    static java.util.HashSet<String> collect_unique_live_group_pubkeys(final long group_num)
    {
        final java.util.HashSet<String> live_pubkeys = new java.util.HashSet<>();
        if (group_num < 0)
        {
            return live_pubkeys;
        }
        try
        {
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers == null)
            {
                return live_pubkeys;
            }
            for (long peer : peers)
            {
                try
                {
                    final String pubkey = tox_group_peer_get_public_key(group_num, peer);
                    if (!TextUtils.isEmpty(pubkey))
                    {
                        live_pubkeys.add(pubkey.toLowerCase(Locale.ENGLISH));
                    }
                }
                catch (Exception ignored)
                {
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return live_pubkeys;
    }

    static long count_unique_group_members(final String group_identifier)
    {
        return count_display_group_members(group_identifier);
    }

    static List<GroupMemberDisplay> collect_group_members_for_display(final String group_identifier)
    {
        return collect_group_members(group_identifier, null);
    }

    /**
     * KHANDAQ (inbox #105): the members for the numbers of a group and the list in its dossier (docs/MEMBERS.md). Read
     * as for the other lists, but with every row this device keeps, each with its date: those lists keep to toxcore's
     * saved peers, which are whom this device happened to save. And with the keys that are gone, and those of them that
     * toxcore lists all the same, for GroupMemberCounts to take out of its count.
     */
    static GroupMembersRead read_members_for_counts(final String group_identifier)
    {
        final GroupMembersRead read = new GroupMembersRead();
        read.members = dedupe_group_members_for_display(collect_group_members(group_identifier, read));
        return read;
    }

    /** @param read filled for {@link #read_members_for_counts}; null for the other lists */
    private static List<GroupMemberDisplay> collect_group_members(final String group_identifier,
                                                                  @Nullable final GroupMembersRead read)
    {
        final List<GroupMemberDisplay> members = new ArrayList<>();
        final AirLiveOverride.Source standIn = AirLiveOverride.group(group_identifier);
        if (standIn != null)
        {
            members.addAll(standIn.groupMembers(group_identifier));
            if (read != null)
            {
                for (final GroupMemberDisplay member : members)
                {
                    member.listed = is_group_peer_online(member.connection_status);
                    read.peer_count += member.listed ? 1L : 0L;
                }
            }
            return members;
        }
        try
        {
            long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num < 0 && is_tox_started && !is_group_we_left(group_identifier))
            {
                group_num = ensure_group_in_tox(group_identifier);
            }

            final java.util.HashSet<String> seen_pubkeys = new java.util.HashSet<>();
            if (group_num < 0)
            {
                append_group_peers_from_db(group_identifier, -1, seen_pubkeys, members, read);
                return dedupe_group_members_for_display(members);
            }

            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final String self_pubkey = resolve_group_self_pubkey(group_num);
            // KHANDAQ (QA live, F11): members that said they are leaving, out of the list while toxcore still has them;
            // KHANDAQ (inbox #50): and members we removed, which toxcore lists until its next iteration.
            final java.util.Set<String> gone = GroupPeerKeys.goneKeys(group_identifier, System.currentTimeMillis());
            // KHANDAQ (inbox #74): and the keys we had in the group before this one: ours, never a member of it.
            final java.util.Set<String> own_previous = OwnGroupKeys.previousKeys(group_identifier, self_pubkey);
            final long num_peers = tox_group_peer_count(group_num);
            if (read != null)
            {
                read.gone.addAll(gone);
                read.own_previous.addAll(own_previous);
                read.peer_count = Math.max(0L, num_peers);
            }
            if (num_peers > 0)
            {
                final long[] peers = tox_group_get_peerlist(group_num);
                if (peers != null)
                {
                    for (long peer : peers)
                    {
                        try
                        {
                            final String pubkey = tox_group_peer_get_public_key(group_num, peer);
                            if (!is_valid_group_peer_pubkey(pubkey))
                            {
                                continue;
                            }
                            final String key = pubkey.toLowerCase(Locale.ENGLISH);
                            if (seen_pubkeys.contains(key))
                            {
                                continue;
                            }
                            seen_pubkeys.add(key);
                            final boolean is_self = (self_pubkey != null && self_pubkey.equalsIgnoreCase(pubkey))
                                    || (self_peer_id >= 0 && peer == self_peer_id);
                            // Seen above, so that no row of the member can bring it back either.
                            if (!is_self && (gone.contains(key) || own_previous.contains(key)))
                            {
                                if (read != null)
                                {
                                    read.listed_left_out.add(pubkey);
                                }
                                continue;
                            }
                            String raw_name = is_self
                                    ? resolve_group_self_raw_name(group_num)
                                    : tox_group_peer_get_name(group_num, peer);
                            if (!is_self && should_hide_peer_from_member_lists(group_identifier, raw_name, pubkey))
                            {
                                if (read != null)
                                {
                                    // Hidden from the list, so in none of the numbers over it either.
                                    read.peer_count--;
                                }
                                continue;
                            }
                            GroupPeerDB peer_from_db = lookup_group_peer_by_pubkey(group_identifier, pubkey);
                            final int conn = tox_group_peer_get_connection_status(group_num, peer);
                            final boolean live_online = is_group_peer_online(conn);
                            final GroupMemberDisplay item = new GroupMemberDisplay();
                            item.pubkey = pubkey;
                            item.probable_bot = false;
                            item.connection_status = conn;
                            item.self = is_self;
                            item.listed = true;
                            item.last_seen_ms = resolve_group_peer_last_seen_ms(group_identifier, pubkey, peer_from_db);
                            // KHANDAQ (#50): online = live UDP/TCP OR seen live within the grace window.
                            final boolean within_grace = item.last_seen_ms > 0
                                    && (System.currentTimeMillis() - item.last_seen_ms) <= GROUP_PEER_ONLINE_GRACE_MS;
                            item.online = live_online || within_grace;
                            item.name = format_group_member_list_label(context_s, pubkey, raw_name, item.online, is_self);
                            // CRITICAL: refresh the seen-cache ONLY on a real live sighting, never on the
                            // grace-derived value, or item.online would latch on permanently.
                            if (live_online)
                            {
                                // KHANDAQ (task 48, PWR-03): its files once in 15 s (touch_group_peer_online_again).
                                touch_group_peer_online_again(group_identifier, pubkey);
                            }
                            ensure_group_peer_recorded(group_identifier, group_num, pubkey, raw_name, peer);
                            members.add(item);
                        }
                        catch (Throwable ignored)
                        {
                        }
                    }
                }
            }

            append_group_peers_from_db(group_identifier, group_num, seen_pubkeys, members, read);
            ensure_self_in_group_member_list(group_identifier, group_num, members, seen_pubkeys);

            try
            {
                Collections.sort(members, new Comparator<GroupMemberDisplay>()
                {
                    @Override
                    public int compare(GroupMemberDisplay a, GroupMemberDisplay b)
                    {
                        return compare_group_members(a.self, a.online, a.name, a.last_seen_ms,
                                                     b.self, b.online, b.name, b.last_seen_ms);
                    }
                });
            }
            catch (Exception ignored)
            {
            }
            return dedupe_group_members_for_display(members);
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "collect_group_members_for_display:EE:" + e.getMessage());
        }
        return members;
    }

    private static boolean prefer_group_member_for_display(final GroupMemberDisplay candidate,
                                                           final GroupMemberDisplay existing)
    {
        if (candidate.self != existing.self)
        {
            return candidate.self;
        }
        if (candidate.online != existing.online)
        {
            return candidate.online;
        }
        return candidate.last_seen_ms >= existing.last_seen_ms;
    }

    static List<GroupMemberDisplay> dedupe_group_members_for_display(final List<GroupMemberDisplay> members)
    {
        if (members == null || members.isEmpty())
        {
            return members != null ? members : new ArrayList<>();
        }

        final List<GroupMemberDisplay> self_members = new ArrayList<>();
        final List<GroupMemberDisplay> other_members = new ArrayList<>();
        for (GroupMemberDisplay member : members)
        {
            if (member == null || !is_valid_group_peer_pubkey(member.pubkey))
            {
                continue;
            }
            if (member.self)
            {
                self_members.add(member);
            }
            else
            {
                other_members.add(member);
            }
        }

        final List<GroupMemberDisplay> result = new ArrayList<>();
        final java.util.LinkedHashSet<String> seen_pubkeys = new java.util.LinkedHashSet<>();

        for (GroupMemberDisplay member : self_members)
        {
            final String key = member.pubkey.toLowerCase(Locale.ENGLISH);
            if (seen_pubkeys.add(key))
            {
                result.add(member);
            }
        }

        final List<GroupMemberDisplay> deduped_others = dedupe_non_self_group_members(other_members);
        for (GroupMemberDisplay member : deduped_others)
        {
            if (member.pubkey == null)
            {
                continue;
            }
            final String key = member.pubkey.toLowerCase(Locale.ENGLISH);
            if (seen_pubkeys.add(key))
            {
                result.add(member);
            }
        }
        tag_same_name_members(result);
        return result;
    }

    /**
     * KHANDAQ (docs/NAMES.md §5.5): anyone may call themselves what another member is called, and cleaning makes
     * look-alikes equal. Members are told apart by key only: each of two or more with the same name, or with names that
     * look alike (NameRules.sharedNameKey), is shown with " #A1B2C3" (the end of their key) next to it. Nobody is
     * dropped or merged for a name. Once per list.
     */
    static void tag_same_name_members(@Nullable final List<GroupMemberDisplay> members)
    {
        if (members == null || members.size() < 2)
        {
            return;
        }
        final Map<String, Integer> uses = new HashMap<>();
        for (final GroupMemberDisplay member : members)
        {
            final String name = member == null ? null : untagged_member_name(member);
            if (name != null && !name.isEmpty())
            {
                final String key = NameRules.sharedNameKey(name);
                final Integer seen = uses.get(key);
                uses.put(key, seen == null ? 1 : seen + 1);
            }
        }
        for (final GroupMemberDisplay member : members)
        {
            if (member == null || member.untagged_name != null || member.name == null || member.name.isEmpty()
                || NameRules.isKeyLabel(member.name, member.pubkey))
            {
                continue;
            }
            final Integer seen = uses.get(NameRules.sharedNameKey(member.name));
            if (seen != null && seen > 1)
            {
                member.untagged_name = member.name;
                member.name = member.name + " #" + NameRules.fallbackKeyTag(member.pubkey);
            }
        }
    }

    /** The member's name without the same-name tag (docs/NAMES.md §5.5). */
    static String untagged_member_name(final GroupMemberDisplay member)
    {
        return member.untagged_name != null ? member.untagged_name : member.name;
    }

    private static List<GroupMemberDisplay> dedupe_non_self_group_members(final List<GroupMemberDisplay> members)
    {
        final List<GroupMemberDisplay> result = new ArrayList<>();
        final java.util.LinkedHashMap<String, GroupMemberDisplay> by_pubkey = new java.util.LinkedHashMap<>();
        final java.util.LinkedHashMap<String, GroupMemberDisplay> by_name = new java.util.LinkedHashMap<>();

        for (GroupMemberDisplay member : members)
        {
            if (member == null || !is_valid_group_peer_pubkey(member.pubkey))
            {
                continue;
            }

            final String pubkey_key = member.pubkey.toLowerCase(Locale.ENGLISH);
            final GroupMemberDisplay existing_pk = by_pubkey.get(pubkey_key);
            if (existing_pk == null || prefer_group_member_for_display(member, existing_pk))
            {
                by_pubkey.put(pubkey_key, member);
            }

            final String name_key = normalize_group_peer_name_key(member.name);
            if (!TextUtils.isEmpty(name_key))
            {
                final GroupMemberDisplay existing_name = by_name.get(name_key);
                if (existing_name == null || prefer_group_member_for_display(member, existing_name))
                {
                    by_name.put(name_key, member);
                }
            }
        }

        final java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (GroupMemberDisplay member : by_name.values())
        {
            if (member.pubkey == null)
            {
                continue;
            }
            final String key = member.pubkey.toLowerCase(Locale.ENGLISH);
            if (seen.add(key))
            {
                result.add(member);
            }
        }
        for (GroupMemberDisplay member : by_pubkey.values())
        {
            if (member.pubkey == null)
            {
                continue;
            }
            final String key = member.pubkey.toLowerCase(Locale.ENGLISH);
            if (seen.add(key))
            {
                result.add(member);
            }
        }
        return result;
    }

    static long count_display_group_members(final String group_identifier)
    {
        try
        {
            return dedupe_group_members_for_display(collect_group_members_for_display(group_identifier)).size();
        }
        catch (Throwable ignored)
        {
            return 0L;
        }
    }

    private static void ensure_self_in_group_member_list(final String group_identifier, final long group_num,
                                                         final List<GroupMemberDisplay> members,
                                                         final java.util.HashSet<String> seen_pubkeys)
    {
        if (group_num < 0)
        {
            return;
        }

        try
        {
            final String self_pubkey = resolve_group_self_pubkey(group_num);
            if (self_pubkey == null)
            {
                return;
            }

            final String raw_name = resolve_group_self_raw_name(group_num);
            for (GroupMemberDisplay member : members)
            {
                if (member.pubkey != null && member.pubkey.equalsIgnoreCase(self_pubkey))
                {
                    member.self = true;
                    member.name = format_group_member_list_label(context_s, self_pubkey, raw_name, member.online, true);
                    return;
                }
            }

            long self_peer_id = -1L;
            try
            {
                self_peer_id = tox_group_self_get_peer_id(group_num);
            }
            catch (Exception ignored)
            {
            }

            int conn = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
            if (self_peer_id >= 0)
            {
                try
                {
                    conn = tox_group_peer_get_connection_status(group_num, self_peer_id);
                }
                catch (Exception ignored)
                {
                }
            }

            final GroupMemberDisplay item = new GroupMemberDisplay();
            item.pubkey = self_pubkey;
            item.probable_bot = false;
            item.connection_status = conn;
            item.online = is_group_peer_online(conn);
            item.self = true;
            item.last_seen_ms = System.currentTimeMillis();
            item.name = format_group_member_list_label(context_s, self_pubkey, raw_name, item.online, true);
            members.add(item);
            seen_pubkeys.add(self_pubkey.toLowerCase(Locale.ENGLISH));
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "ensure_self_in_group_member_list:EE:" + e.getMessage());
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.HashSet<String>>
            saved_peer_roster_cache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long>
            saved_peer_roster_cache_ts = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> saved_peer_roster_inflight =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private static final long SAVED_PEER_ROSTER_TTL_MS = 8_000L;

    /**
     * toxcore's bounded saved-peer roster for a loaded group. Read from a short-TTL cache that is
     * (re)populated ONLY on a background thread, never inline. Querying GC_MAX_SAVED_PEERS slots is
     * one tox JNI call each (each contends the tox lock); doing that inline on the UI thread for
     * every group-list row rebind froze the app (ANR). Returns null when the group is not loaded or
     * before the first population completes, so callers transiently keep the full DB list (the count
     * self-corrects within ~1s once the cache is warm). The returned set is read-only.
     */
    private static java.util.HashSet<String> get_saved_peer_roster_cached(final String group_identifier,
                                                                          final long group_num)
    {
        if (group_num < 0 || TextUtils.isEmpty(group_identifier))
        {
            return null;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        final long now = System.currentTimeMillis();
        final Long ts = saved_peer_roster_cache_ts.get(key);
        final boolean fresh = ts != null && (now - ts) < SAVED_PEER_ROSTER_TTL_MS;
        if (!fresh && saved_peer_roster_inflight.add(key))
        {
            final Thread t = new Thread(() ->
            {
                try
                {
                    // Re-resolve the group number here (it can change) so we never query a stale/wrong group.
                    final long gn = tox_group_by_groupid__wrapper(key);
                    if (gn >= 0)
                    {
                        final java.util.HashSet<String> roster = new java.util.HashSet<>();
                        for (long slot = 0; slot < GC_MAX_SAVED_PEERS; slot++)
                        {
                            try
                            {
                                final String saved_pk = tox_group_savedpeer_get_public_key(gn, slot);
                                if (!TextUtils.isEmpty(saved_pk) && !"-1".equalsIgnoreCase(saved_pk))
                                {
                                    roster.add(saved_pk.toLowerCase(Locale.ENGLISH));
                                }
                            }
                            catch (Exception ignored)
                            {
                            }
                        }
                        saved_peer_roster_cache.put(key, roster);
                        saved_peer_roster_cache_ts.put(key, System.currentTimeMillis());
                    }
                }
                catch (Throwable ignored)
                {
                }
                finally
                {
                    saved_peer_roster_inflight.remove(key);
                }
            }, "roster-cache");
            t.setDaemon(true);
            t.start();
        }
        return saved_peer_roster_cache.get(key);
    }

    /**
     * KHANDAQ (inbox #50): toxcore's saved peers give the key of a member we removed as a member away from the kick
     * on (they skip a peer marked for deletion), while a read made when the member was online lacks it (they leave the
     * members online out), and toxcore's offline count has it. So the roster as read is taken with the key, until it
     * is read again. If toxcore keeps no slot for the key (a group with more members than it saves), that read tells.
     */
    private static void add_to_saved_peer_roster_cache(final String group_identifier, final String pubkey)
    {
        saved_peer_roster_cache.computeIfPresent(group_identifier.toLowerCase(Locale.ENGLISH), (group, roster) -> {
            final java.util.HashSet<String> with = new java.util.HashSet<>(roster);
            with.add(pubkey.toLowerCase(Locale.ENGLISH));
            return with;
        });
    }

    /** @param read filled for {@link #read_members_for_counts}, with every row kept; null for the other lists */
    private static void append_group_peers_from_db(final String group_identifier, final long group_num,
                                                   final java.util.HashSet<String> seen_pubkeys,
                                                   final List<GroupMemberDisplay> members,
                                                   @Nullable final GroupMembersRead read)
    {
        try
        {
            String self_pubkey = null;
            if (group_num >= 0)
            {
                self_pubkey = resolve_group_self_pubkey(group_num);
            }

            // When the group is loaded in toxcore, restrict offline/historical members to the pubkeys
            // toxcore still keeps in its bounded, mesh-synced saved-peer roster. The local GroupPeerDB
            // is never pruned and accumulates stale ephemeral NGC pubkeys (a fresh key is assigned on
            // every rejoin), which made the SAME group show different member totals on different
            // devices. When the group is not loaded (group_num < 0) we keep the full DB so something
            // still shows offline.
            // Querying all GC_MAX_SAVED_PEERS slots is one tox JNI call per slot (each contends the
            // tox lock). This runs via the group-list subtitle on the UI thread for every row rebind,
            // so doing it uncached froze the app (ANR). Use a short-TTL cache instead.
            // KHANDAQ (inbox #105): the numbers and the dossier go by the date of a row, whoever toxcore saved.
            final java.util.HashSet<String> tox_known_pubkeys =
                    read != null ? null : get_saved_peer_roster_cached(group_identifier, group_num);
            // KHANDAQ (QA live 2026-11-14): toxcore leaves out of the roster the members online when it is read, so
            // a roster read while a member was online lacks them. At their exit the page, read at once, dropped them
            // until the roster was read again (up to 8 s): a member who closed the app looked as if they had left.
            // A member seen online after the roster was read is not judged by it.
            final Long roster_read_ms = saved_peer_roster_cache_ts.get(group_identifier.toLowerCase(Locale.ENGLISH));
            // KHANDAQ (inbox #74): a key we had in the group before the one we have now is ours: no member, away or
            // gone. With the group not in toxcore, every key we had in it.
            final java.util.Set<String> own_previous = OwnGroupKeys.previousKeys(group_identifier, self_pubkey);
            if (read != null)
            {
                read.own_previous.addAll(own_previous);
                final GroupDepartures departed = group_departures(group_identifier);
                if (departed != null)
                {
                    for (final String key : departed.keys())
                    {
                        // One that toxcore lists is gone only while its mark waits for an exit, which is in here already.
                        if (!seen_pubkeys.contains(key))
                        {
                            read.gone.add(key);
                        }
                    }
                }
            }

            final List<GroupPeerDB> db_peers = orma.selectFromGroupPeerDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    orderByLast_update_timestampDesc().toList();
            for (GroupPeerDB db_peer : db_peers)
            {
                if (db_peer == null || db_peer.tox_group_peer_pubkey == null)
                {
                    continue;
                }
                final String pubkey = db_peer.tox_group_peer_pubkey.trim();
                if (pubkey.isEmpty())
                {
                    continue;
                }
                final String key = pubkey.toLowerCase(Locale.ENGLISH);
                if (seen_pubkeys.contains(key))
                {
                    continue;
                }
                if (own_previous.contains(key) || (read != null && read.gone.contains(key)))
                {
                    seen_pubkeys.add(key);
                    continue;
                }
                // Skip stale DB rows that toxcore no longer tracks (keeps counts consistent across
                // devices). Only applied when we actually have toxcore's roster (group loaded).
                if (tox_known_pubkeys != null && !tox_known_pubkeys.contains(key)
                    && !AirGroupModel.seenSinceRosterRead(
                        resolve_group_peer_last_seen_ms(group_identifier, pubkey, db_peer), roster_read_ms))
                {
                    continue;
                }
                seen_pubkeys.add(key);

                final String peer_name = db_peer.peer_name;
                if (should_hide_peer_from_member_lists(group_identifier, peer_name, pubkey))
                {
                    continue;
                }

                final GroupMemberDisplay item = new GroupMemberDisplay();
                item.pubkey = pubkey;
                item.probable_bot = false;
                item.connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
                item.online = false;
                item.self = self_pubkey != null && self_pubkey.equalsIgnoreCase(pubkey);
                item.stored_role = db_peer.Tox_Group_Role;
                item.last_seen_ms = resolve_group_peer_last_seen_ms(group_identifier, pubkey, db_peer);
                item.name = format_group_member_list_label(context_s, pubkey, peer_name, false, item.self);
                members.add(item);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "append_group_peers_from_db:EE:" + e.getMessage());
        }
    }

    static boolean is_valid_group_title_string(final String value)
    {
        return (value != null) && (value.length() > 0) && (!value.equals("-1"));
    }

    static String sanitize_group_title(final String raw_title)
    {
        if (raw_title == null)
        {
            return "";
        }

        String cleaned = raw_title.trim().replace("\r", "").replace("\n", "");
        return HelperGeneric.truncate_utf8_to_max_bytes(cleaned, TOX_GROUP_MAX_GROUP_NAME_LENGTH);
    }

    static String sanitize_group_topic(final String raw_title)
    {
        if (raw_title == null)
        {
            return "";
        }

        String cleaned = raw_title.trim().replace("\r", "").replace("\n", "");
        return HelperGeneric.truncate_utf8_to_max_bytes(cleaned, TOX_GROUP_MAX_TOPIC_LENGTH);
    }

    static String sanitize_group_peer_name(final String raw_name)
    {
        if ((raw_name == null) || (raw_name.trim().isEmpty()))
        {
            return "User";
        }

        String cleaned = raw_name.trim().replace("\r", "").replace("\n", "");
        return HelperGeneric.truncate_utf8_to_max_bytes(cleaned, TOX_GROUP_MAX_PART_LENGTH);
    }

    static String group_create_failure_message(final long group_num)
    {
        if (group_num == -99)
        {
            return context_s.getString(R.string.add_group_failed_not_ready);
        }

        if (group_num >= 0)
        {
            return context_s.getString(R.string.add_private_group_failed);
        }

        final int errCode = (int) (-group_num);
        if (errCode == TOX_ERR_GROUP_NEW.TOX_ERR_GROUP_NEW_NAME_TOO_LONG.ordinal())
        {
            return context_s.getString(R.string.add_group_failed_name_too_long);
        }
        if (errCode == TOX_ERR_GROUP_NEW.TOX_ERR_GROUP_NEW_PEER_NAME_TOO_LONG.ordinal())
        {
            return context_s.getString(R.string.add_group_failed_peer_name_too_long);
        }
        if (errCode == TOX_ERR_GROUP_NEW.TOX_ERR_GROUP_NEW_TOO_MANY.ordinal())
        {
            return context_s.getString(R.string.add_group_failed_too_many);
        }
        if (errCode == TOX_ERR_GROUP_NEW.TOX_ERR_GROUP_NEW_INIT.ordinal())
        {
            return context_s.getString(R.string.add_group_failed_not_ready);
        }

        HelperGeneric.logI(TAG, "group_create_failure_message:errCode=" + errCode);
        return context_s.getString(R.string.add_private_group_failed);
    }

    static boolean create_new_group(final int privacy_state, final String raw_group_name,
                                    final int success_string_id, final int failure_string_id,
                                    final String system_message)
    {
        return create_new_group(privacy_state, raw_group_name, success_string_id, failure_string_id,
                system_message, null);
    }

    static boolean create_new_group(final int privacy_state, final String raw_group_name,
                                    final int success_string_id, final int failure_string_id,
                                    final String system_message, @Nullable final String founder_password)
    {
        return create_new_group_id(privacy_state, raw_group_name, success_string_id, failure_string_id,
                                   system_message, founder_password) != null;
    }

    /**
     * Creates the group and returns its ID, or null when it was not created (a toast said why).
     * KHANDAQ (redesign, E15): "New group" invites and opens it right after; with {@code success_string_id}
     * 0 no toast says it was created, the opened group shows it.
     */
    @Nullable
    static String create_new_group_id(final int privacy_state, final String raw_group_name,
                                      final int success_string_id, final int failure_string_id,
                                      final String system_message, @Nullable final String founder_password)
    {
        return create_new_group_id(privacy_state, raw_group_name, success_string_id, failure_string_id,
                                   system_message, founder_password, null);
    }

    /**
     * KHANDAQ (redesign, E21): as above; {@code say_failure} takes the words when the group was not
     * created, for the screen that asked to say them at its button. Without it they come as a toast.
     */
    @Nullable
    static String create_new_group_id(final int privacy_state, final String raw_group_name,
                                      final int success_string_id, final int failure_string_id,
                                      final String system_message, @Nullable final String founder_password,
                                      @Nullable final java.util.function.Consumer<String> say_failure)
    {
        if (!HelperFriend.is_tox_profile_ready())
        {
            say_failure_or_toast(context_s.getString(R.string.add_group_failed_not_ready), say_failure);
            return null;
        }

        final String group_name = sanitize_group_title(raw_group_name);
        if (group_name.isEmpty())
        {
            say_failure_or_toast(context_s.getString(R.string.add_group_failed_empty_name), say_failure);
            return null;
        }

        final String peer_name = sanitize_group_peer_name(get_group_peer_join_name());
        HelperGeneric.logI(TAG, "create_new_group:name=" + group_name + " peer=" + peer_name + " privacy=" + privacy_state);

        final long new_group_num = tox_group_new(privacy_state, group_name, peer_name);
        HelperGeneric.logI(TAG, "create_new_group:groupnum=" + new_group_num);

        if ((new_group_num < 0) || (new_group_num >= UINT32_MAX_JAVA))
        {
            say_failure_or_toast(group_create_failure_message(new_group_num), say_failure);
            return null;
        }

        HelperGeneric.update_savedata_file_wrapper_async();

        final ByteBuffer groupid_buf = ByteBuffer.allocateDirect(GROUP_ID_LENGTH * 2);
        if (tox_group_get_chat_id(new_group_num, groupid_buf) != 0)
        {
            HelperGeneric.logI(TAG, "create_new_group:get_chat_id failed groupnum=" + new_group_num);
            say_failure_or_toast(context_s.getString(failure_string_id), say_failure);
            return null;
        }

        final byte[] groupid_buffer = new byte[GROUP_ID_LENGTH];
        groupid_buf.get(groupid_buffer, 0, GROUP_ID_LENGTH);
        final String group_identifier = bytes_to_hex(groupid_buffer);
        final int resolved_privacy_state = tox_group_get_privacy_state(new_group_num);

        HelperGeneric.logI(TAG, "create_new_group:ok num=" + new_group_num + " id=" + group_identifier);

        // KHANDAQ (X-3, section 6): the founder's Set or None as this device set it (GroupPasswordJoin.setHere).
        boolean password_set = false;
        if (founder_password != null && !founder_password.isEmpty())
        {
            final int pwd_res = tox_group_founder_set_password__wrapper(new_group_num, founder_password);
            if (pwd_res < 0)
            {
                Log.w(TAG, "create_new_group:set_password failed res=" + pwd_res);
            }
            else
            {
                password_set = true;
                HelperGeneric.update_savedata_file_wrapper_async();
            }
        }
        GroupPasswordJoin.noteSetHere(group_identifier, password_set);

        add_group_wrapper(0, new_group_num, group_identifier, resolved_privacy_state);
        // KHANDAQ (inbox #137): the founder's record starts here; a group made here asks nobody for history.
        NewMemberHistoryClient.onJoined(group_identifier, false);
        if (success_string_id != 0)
        {
            display_toast(context_s.getString(success_string_id), false, 300);
        }
        add_system_message_to_group_chat(group_identifier, system_message);
        set_group_active(group_identifier);
        if (resolved_privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            // tox_group_new may already leave the group CONNECTED — reconnect would drop to CONNECTING.
            if (tox_group_is_connected(new_group_num) !=
                TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                kickstart_public_group_dht(new_group_num, group_identifier);
            }
            else
            {
                clear_group_connect_progress(group_identifier);
            }
        }
        else if (have_own_relay())
        {
            invite_to_group_own_relay(new_group_num);
        }
        if (tox_group_is_connected(new_group_num) ==
            TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            clear_group_connect_progress(group_identifier);
        }

        try
        {
            final GroupDB conf3 = (GroupDB) orma.selectFromGroupDB().group_identifierEq(
                    group_identifier.toLowerCase()).toList().get(0);
            CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
            cc.is_friend = COMBINED_IS_GROUP;
            cc.group_item = (GroupDB) GroupDB.deep_copy(conf3);
            if (MainActivity.friend_list_fragment != null)
            {
                MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "create_new_group:friendlist:EE:" + e.getMessage());
        }

        return group_identifier;
    }

    /**
     * KHANDAQ (redesign, E15): the invitations "New group" sends to the contacts chosen on it, without a
     * toast for each. One that does not go at once (the contact flapped offline that instant) waits in the
     * manual invitation queue, as from the dossier. Returns how many went at once.
     */
    static int invite_friends_to_new_group(@NonNull final String group_identifier,
                                           @NonNull final List<String> friend_public_keys)
    {
        final long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num < 0)
        {
            return 0;
        }
        int sent = 0;
        for (final String key : friend_public_keys)
        {
            final long friend_num = tox_friend_by_public_key__wrapper(key);
            if ((friend_num < 0) || (friend_num >= UINT32_MAX_JAVA))
            {
                continue;
            }
            final int res = tox_group_invite_friend(group_num, friend_num);
            HelperGeneric.logI(TAG, "invite_friends_to_new_group:group=" + group_identifier_short(group_identifier, false)
                                    + " friend_num=" + friend_num + " res=" + res);
            if (res == 1)
            {
                sent++;
            }
            else
            {
                queue_manual_group_invite(group_identifier, key);
            }
        }
        if (sent > 0)
        {
            HelperGeneric.update_savedata_file_wrapper_async();
        }
        return sent;
    }

    /**
     * The title a group is shown under: its topic, else its name, else the stored name. KHANDAQ (docs/NAMES.md §8):
     * as display-safe text (no bidi controls, control or invisible characters, one line); a title of nothing but
     * those counts as none.
     */
    static String get_effective_group_title(final long group_num, final String group_identifier)
    {
        if (group_num >= 0)
        {
            try
            {
                final String topic = group_display_text(tox_group_get_topic(group_num));
                if (is_valid_group_title_string(topic))
                {
                    return get_group_display_name(group_identifier, topic);
                }

                final String name = group_display_text(tox_group_get_name(group_num));
                if (is_valid_group_title_string(name))
                {
                    return get_group_display_name(group_identifier, name);
                }
            }
            catch (Exception ignored)
            {
            }
        }

        try
        {
            GroupDB g = (GroupDB) orma.selectFromGroupDB().group_identifierEq(group_identifier.toLowerCase()).get(0);
            return get_group_display_name(group_identifier, group_display_text(g.name));
        }
        catch (Exception ignored)
        {
        }

        return get_group_display_name(group_identifier, "");
    }

    /**
     * KHANDAQ (docs/NAMES.md §8): a group name or topic as it is shown, display-safe; stored as it arrived.
     * KHANDAQ (task 27, docs/DESIGN-emoji.md): without the emoji the rules hide.
     */
    static String group_display_text(@Nullable final String raw)
    {
        return KhandaqEmojiShown.lineOrNothing(NameRules.sanitizeDisplayText(raw)).trim();
    }

    /**
     * KHANDAQ (0.2.56): the name a group is listed under: the title toxcore has for it (get_effective_group_title),
     * else the stored name, else the start of its ID. As the chat list and the group's dialogs name it.
     */
    static String group_list_title(@Nullable final String effective_title, @Nullable final String stored_name,
                                   @Nullable final String group_identifier)
    {
        // KHANDAQ (docs/NAMES.md §8): display-safe whichever it is.
        final String effective = group_display_text(effective_title);
        if (!effective.isEmpty())
        {
            return effective;
        }
        final String stored = group_display_text(stored_name);
        if (!stored.isEmpty())
        {
            return stored;
        }
        return group_identifier == null ? "" : group_identifier.substring(0, Math.min(8, group_identifier.length()));
    }

    /**
     * KHANDAQ (0.2.56): stores the group's title as toxcore has it at the join, by the rule the start of the app
     * applies (TrifaToxService, where the groups are loaded): its topic, else its name, and nothing while toxcore
     * has neither, so a name the group has (the invitation's, MainActivity.join_invite) is not replaced by an
     * empty one.
     *
     * <p>A group joined by its ID is stored before toxcore knows its name, and toxcore does not report the topic it
     * gets with the join (handle_gc_topic calls back only once connected), so the stored name stayed empty until
     * the app started again. The chat list asks toxcore and showed the name; the lists that read the stored one
     * (sharing into a chat, the search) showed the start of the ID.
     */
    static void store_group_title_from_tox(final long group_num, final String group_identifier)
    {
        if (group_num < 0 || TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        try
        {
            final String topic = tox_group_get_topic(group_num);
            if (is_valid_group_title_string(topic))
            {
                update_group_in_db_name(group_identifier, topic);
                update_group_in_db_topic(group_identifier, topic);
                return;
            }
            final String name = tox_group_get_name(group_num);
            if (is_valid_group_title_string(name))
            {
                update_group_in_db_name(group_identifier, name);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "store_group_title_from_tox:EE:" + e.getMessage());
        }
    }

    static boolean save_group_title_if_changed(final String group_identifier, final String raw_title)
    {
        final String new_title = sanitize_group_topic(raw_title);
        if (new_title.length() < 1)
        {
            return false;
        }

        final long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num < 0)
        {
            return false;
        }

        final String current_title = get_effective_group_title(group_num, group_identifier);
        if (new_title.equals(current_title))
        {
            return true;
        }

        TrifaToxService.wakeup_tox_thread();
        final int res;
        try
        {
            res = tox_group_set_topic(group_num, new_title);
        }
        catch (LinkageError linkErr)
        {
            HelperGeneric.logI(TAG, "save_group_title_if_changed:no JNI tox_group_set_topic: " + linkErr.getMessage());
            return false;
        }
        if (res == 1)
        {
            update_group_in_db_name(group_identifier, new_title);
            update_group_in_db_topic(group_identifier, new_title);
            update_group_in_friendlist(group_identifier);
            update_group_in_groupmessagelist(group_identifier);
            HelperGeneric.update_savedata_file_wrapper_async();
            return true;
        }

        HelperGeneric.logI(TAG, "save_group_title_if_changed:failed res=" + res + " group=" + group_identifier);
        return false;
    }

    /** For {@link #ensure_group_peer_recorded}: the caller has no peer number; toxcore's list is looked through. */
    static final long GROUP_PEER_NUMBER_UNKNOWN = -1L;
    /**
     * For {@link #ensure_group_peer_recorded}: the caller read toxcore's whole list and the key is not in it. KHANDAQ
     * (task 48, PWR-03): as the hint of tox_group_peer_get_raw_name and tox_group_peer_get_name__wrapper, toxcore is
     * not asked for the name: the names of the records.
     */
    static final long GROUP_PEER_NOT_LISTED = -2L;

    static void ensure_group_peer_recorded(final String group_identifier, final long group_number,
                                           final String peer_pubkey, final String peer_name_hint)
    {
        ensure_group_peer_recorded(group_identifier, group_number, peer_pubkey, peer_name_hint,
                                   GROUP_PEER_NUMBER_UNKNOWN);
    }

    /**
     * A member's row in GroupPeerDB, made when it is missing, named when it has no name. KHANDAQ (task 19A, PWR-02):
     * {@code peer_number} is toxcore's number of the peer when the caller has it (a join, a walk over the peer list),
     * {@link #GROUP_PEER_NOT_LISTED} when the caller knows toxcore does not list the key, else
     * {@link #GROUP_PEER_NUMBER_UNKNOWN}. Each call walked toxcore's whole peer list for the number, up to twice, and a
     * walk over the list called it for every peer: one member who came to a group of 1000 with 290 online cost about
     * 46 000 calls into toxcore. A row that has its name needs nothing from toxcore at all.
     */
    static void ensure_group_peer_recorded(final String group_identifier, final long group_number,
                                           final String peer_pubkey, final String peer_name_hint,
                                           final long peer_number)
    {
        if (group_identifier == null || peer_pubkey == null || peer_pubkey.isEmpty()
                || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(peer_pubkey)
                || "-1".equalsIgnoreCase(peer_pubkey))
        {
            return;
        }
        // KHANDAQ (QA live, F11): a member who left stays in toxcore's saved peers, and the import of those
        // (sync_saved_group_peers_to_db) wrote the deleted row straight back. Only the member itself, in the group
        // again, brings such a key back (GroupDepartures), and that clears the mark first. A member that said it is
        // leaving is out already, while toxcore still lists it until its exit.
        if (is_group_peer_departed(group_identifier, peer_pubkey)
            || GroupPeerKeys.isLeaving(group_identifier, peer_pubkey, System.currentTimeMillis()))
        {
            return;
        }

        try
        {
            final GroupPeerDB existing = lookup_group_peer_by_pubkey(group_identifier, peer_pubkey);
            // KHANDAQ (docs/NETWORK.md C6 rule 36): a member recorded before this device saw it in the group (a mute,
            // toxcore's saved peers) is first seen when a caller has it from toxcore's list of peers. The long
            // catch-up serves it only rows written after that.
            if (existing != null && existing.first_join_timestamp <= 0L && group_number >= 0 && peer_number >= 0)
            {
                orma.updateGroupPeerDB().group_identifierEq(existing.group_identifier).
                        tox_group_peer_pubkeyEq(existing.tox_group_peer_pubkey).
                        first_join_timestamp(System.currentTimeMillis()).
                        execute();
            }
            if (existing != null && !TextUtils.isEmpty(existing.peer_name))
            {
                // Recorded and named: what follows would change nothing.
                return;
            }
            long peer_num = peer_number;
            if (peer_num == GROUP_PEER_NUMBER_UNKNOWN)
            {
                peer_num = get_group_peernum_from_peer_pubkey(group_identifier, peer_pubkey);
            }

            // KHANDAQ (docs/NAMES.md §5.4): the row keeps the name as it arrived; whatever shows it cleans it.
            String resolved_name = null;
            if (!clean_group_peer_name(peer_name_hint, peer_pubkey).isEmpty())
            {
                resolved_name = peer_name_hint;
            }
            if (TextUtils.isEmpty(resolved_name) && peer_num >= 0)
            {
                resolved_name = tox_group_peer_get_raw_name(group_identifier, peer_pubkey, peer_num);
            }
            if (TextUtils.isEmpty(resolved_name))
            {
                // toxcore has no name for it (tox_group_peer_get_name__wrapper would find the same): the records'.
                final String known = group_peer_name_from_records(group_identifier, peer_pubkey);
                resolved_name = is_short_hex_peer_id(known, peer_pubkey) ? null : known;
            }

            if (existing != null)
            {
                if (!TextUtils.isEmpty(resolved_name) && TextUtils.isEmpty(existing.peer_name))
                {
                    orma.updateGroupPeerDB().group_identifierEq(group_identifier.toLowerCase()).
                            tox_group_peer_pubkeyEq(existing.tox_group_peer_pubkey).
                            peer_name(resolved_name).
                            execute();
                    GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): the members' snapshot is old
                }
                return;
            }

            // KHANDAQ (QA live 2026-11-14): a member recorded from toxcore's saved peers, offline, has no role toxcore
            // reports; it was stored as a member, and an offline founder was shown as one. No role until one is known.
            int role = AirGroupModel.ROLE_UNKNOWN;
            if (group_number >= 0)
            {
                try
                {
                    if (peer_num >= 0)
                    {
                        role = AirGroupModel.roleToStore(AirGroupModel.ROLE_UNKNOWN,
                                                         tox_group_peer_get_role(group_number, peer_num),
                                                         group_peer_role_is_known(group_number, peer_pubkey));
                    }
                }
                catch (Exception ignored)
                {
                }
            }

            final GroupPeerDB p = new GroupPeerDB();
            p.group_identifier = group_identifier;
            p.tox_group_peer_pubkey = peer_pubkey;
            p.peer_name = resolved_name;
            // KHANDAQ (inbox #105): when this device last saw the member in the group, so none for one that toxcore
            // does not list: a saved peer, whom this device may never have seen.
            p.last_update_timestamp = (group_number >= 0 && peer_num >= 0) ? System.currentTimeMillis() : 0L;
            // KHANDAQ (docs/NETWORK.md C6 rule 36): and when it first saw it, by the same rule; 0 until then.
            p.first_join_timestamp = (group_number >= 0 && peer_num >= 0) ? System.currentTimeMillis() : 0L;
            p.Tox_Group_Role = role;
            orma.insertIntoGroupPeerDB(p);
            GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): the members' snapshot is old
            OnlineAsks.memberRowWritten(group_identifier, peer_pubkey); // KHANDAQ (PRS-02): what came before the row
        }
        catch (Exception e)
        {
            try
            {
                int role = AirGroupModel.ROLE_UNKNOWN;
                long peer_num = peer_number;
                if (group_number >= 0)
                {
                    if (peer_num == GROUP_PEER_NUMBER_UNKNOWN)
                    {
                        peer_num = get_group_peernum_from_peer_pubkey(group_identifier, peer_pubkey);
                    }
                    if (peer_num >= 0)
                    {
                        final int peer_role = tox_group_peer_get_role(group_number, peer_num);
                        if (peer_role >= 0)
                        {
                            role = peer_role;
                        }
                    }
                }
                update_group_peer_in_db(group_number, group_identifier, peer_num, peer_pubkey, role);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /** Copy live + saved tox peers into GroupPeerDB (peer_join is not fired for existing peers). */
    static void sync_group_peers_from_tox_to_db(final long group_number)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (group_identifier == null)
            {
                return;
            }

            final java.util.HashSet<String> live_pubkeys = new java.util.HashSet<>();
            // KHANDAQ (inbox #105): asked before the peers are read: what comes in between is newer than their list
            // (GroupDepartures.listed).
            final long listed_at_ms = System.currentTimeMillis();
            final java.util.Set<String> waiting = GroupPeerKeys.goneKeys(group_identifier, listed_at_ms);
            final long num_peers = tox_group_peer_count(group_number);
            if (num_peers > 0)
            {
                final long[] peers = tox_group_get_peerlist(group_number);
                if (peers != null)
                {
                    for (long peer : peers)
                    {
                        try
                        {
                            final String pubkey = tox_group_peer_get_public_key(group_number, peer);
                            if (TextUtils.isEmpty(pubkey))
                            {
                                continue;
                            }
                            // KHANDAQ (QA live, F11): for this peer's exit, when toxcore no longer has the key.
                            GroupPeerKeys.remember(group_identifier, peer, pubkey);
                            final String key = pubkey.toLowerCase(Locale.ENGLISH);
                            live_pubkeys.add(key);
                            // KHANDAQ (task 48, PWR-03): its files once in 15 s (touch_group_peer_online_again).
                            touch_group_peer_online_again(group_identifier, pubkey);
                            int role = tox_group_peer_get_role(group_number, peer);
                            if (role < 0)
                            {
                                role = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;
                            }
                            end_group_departure(group_identifier, pubkey, departed -> departed.listed(
                                    pubkey, waiting.contains(key), listed_at_ms, System.currentTimeMillis()));
                            ensure_group_peer_recorded(group_identifier, group_number, pubkey, null, peer);
                            update_group_peer_in_db(group_number, group_identifier, peer, pubkey, role);
                        }
                        catch (Throwable ignored)
                        {
                        }
                    }
                }
            }

            // Keep offline members in GroupPeerDB. KHANDAQ (docs/NAMES.md §5.5): members are keyed by their key only;
            // a row is never dropped because another key goes by the same name (anyone may take a member's name).
            sync_saved_group_peers_to_db(group_number, group_identifier, live_pubkeys);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sync_group_peers_from_tox_to_db:EE:" + e.getMessage());
        }
    }

    /**
     * Import toxcore's saved peer roster into GroupPeerDB so offline/historical members stay visible.
     */
    private static void sync_saved_group_peers_to_db(final long group_number,
                                                     @NonNull final String group_identifier,
                                                     @NonNull final java.util.HashSet<String> live_pubkeys)
    {
        if (group_number < 0)
        {
            return;
        }
        try
        {
            // KHANDAQ (QA live, F11): the whole roster as read, for dropping the marks of members who left once
            // toxcore no longer keeps their key; only after a read without failures.
            final java.util.HashSet<String> saved = new java.util.HashSet<>();
            boolean read_whole_roster = true;
            for (long slot = 0; slot < GC_MAX_SAVED_PEERS; slot++)
            {
                try
                {
                    final String pubkey = tox_group_savedpeer_get_public_key(group_number, slot);
                    if (TextUtils.isEmpty(pubkey) || "-1".equalsIgnoreCase(pubkey))
                    {
                        continue;
                    }
                    final String key = pubkey.toLowerCase(Locale.ENGLISH);
                    saved.add(key);
                    if (live_pubkeys.contains(key))
                    {
                        continue;
                    }
                    // Not among the peers toxcore listed a moment ago: no walk over them looks for it again.
                    ensure_group_peer_recorded(group_identifier, group_number, pubkey, null, GROUP_PEER_NOT_LISTED);
                }
                catch (Exception ignored)
                {
                    read_whole_roster = false;
                }
            }
            if (read_whole_roster)
            {
                forget_group_departures_not_saved(group_identifier, saved);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sync_saved_group_peers_to_db:EE:" + e.getMessage());
        }
    }

    /**
     * Remove DB rows not in the live tox peer list. NGC rejoin creates a new
     * ephemeral pubkey per session; keeping saved_peers entries inflated counts.
     */
    private static void prune_stale_group_peers_from_db(@NonNull final String group_identifier,
                                                        @NonNull final java.util.HashSet<String> live_pubkeys)
    {
        try
        {
            final List<GroupPeerDB> db_peers = orma.selectFromGroupPeerDB().
                    group_identifierEq(group_identifier.toLowerCase()).toList();
            for (GroupPeerDB db_peer : db_peers)
            {
                if (db_peer == null || db_peer.tox_group_peer_pubkey == null)
                {
                    continue;
                }
                final String key = db_peer.tox_group_peer_pubkey.toLowerCase(Locale.ENGLISH);
                if (live_pubkeys.contains(key))
                {
                    continue;
                }
                orma.deleteFromGroupPeerDB().
                        group_identifierEq(group_identifier.toLowerCase()).
                        tox_group_peer_pubkeyEq(db_peer.tox_group_peer_pubkey).
                        execute();
                GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): the members' snapshot is old
                group_peer_last_online_ms.remove(group_peer_seen_key(group_identifier, db_peer.tox_group_peer_pubkey));
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "prune_stale_group_peers_from_db:EE:" + e.getMessage());
        }
    }

    /** The order of members of one name in a list (dedupe_non_self_group_members); never who a member is. */
    @Nullable
    static String normalize_group_peer_name_key(@Nullable final String raw_name)
    {
        final String cleaned = NameRules.sanitizeIncomingName(raw_name);
        if (TextUtils.isEmpty(cleaned))
        {
            return null;
        }
        return cleaned.toLowerCase(Locale.ENGLISH);
    }

    static void record_group_peer_on_join(final long group_number, final String group_identifier,
                                          final long peer_id, final String group_peer_pubkey, final int peer_role)
    {
        if (TextUtils.isEmpty(group_identifier) || TextUtils.isEmpty(group_peer_pubkey))
        {
            return;
        }
        // KHANDAQ (QA live, F11): the key is remembered for this peer's exit, when toxcore no longer has it; and a
        // key that left and joins again (a peer reconnecting keeps its key) is a member again. KHANDAQ (inbox #50): so
        // is a key we removed.
        GroupPeerKeys.remember(group_identifier, peer_id, group_peer_pubkey);
        GroupPeerKeys.forgetLeaveNotice(group_identifier, group_peer_pubkey);
        GroupPeerKeys.forgetRemoved(group_identifier, group_peer_pubkey);
        clear_group_peer_departed(group_identifier, group_peer_pubkey);
        // KHANDAQ (task 19A, PWR-02): the member who came, and no one else. A join read toxcore's whole list of peers
        // into the database again (sync_group_peers_from_tox_to_db) and walked it twice more for the mesh log: with 500
        // online one member who came cost about 4 600 calls into toxcore and 2 000 queries. The others are as they
        // were; the maintenance reads the whole list every 30 s (GROUP_PEER_SYNC_INTERVAL_MS), and our own join reads
        // it at once (add_group_peer_to_db).
        touch_group_peer_online(group_identifier, group_peer_pubkey);
        ensure_group_peer_recorded(group_identifier, group_number, group_peer_pubkey, null, peer_id);
        update_group_peer_in_db(group_number, group_identifier, peer_id, group_peer_pubkey, peer_role);
        note_group_peer_joined_mesh(group_number, group_identifier, peer_id);
        clear_group_connect_progress(group_identifier);

        // KHANDAQ (audit #2 finding 1, step 3): the arriving peer needs our signing key before it can
        // verify anything we wrote. Announcing only when WE connect misses it entirely — the packet
        // goes out while the peer list is still empty and nothing follows for ten minutes, which is
        // exactly how the first version of this looked correct and delivered nothing.
        announce_hsk_to_new_peer(group_number, group_identifier, group_peer_pubkey);
    }

    /**
     * KHANDAQ (QA live, F11): a member said it is leaving (GroupPeerKeys.isLeaveNotice). Its key is taken now,
     * while toxcore still has the peer; the exit that follows reads the notice (take_group_leave_notice).
     *
     * <p>The member is out of the group at once: its rows go, the member list and the counts leave it out, and
     * the group says it left. toxcore keeps listing the peer, online, until its exit, which comes at once after
     * the QUIT but about a minute later on a relay, where the QUIT is lost and the exit comes as a timeout (QA
     * live 2026-11-14: 54 s). That exit adds nothing. A notice that no exit follows lapses
     * (on_group_leave_notice_lapsed).
     */
    static void on_group_leave_notice(final long group_number, final long peer_id)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            final String pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            if (TextUtils.isEmpty(group_identifier) || !is_valid_group_peer_pubkey(pubkey))
            {
                HelperGeneric.logI(TAG, "on_group_leave_notice:no_key gn=" + group_number + " pid=" + peer_id);
                return;
            }
            final long noticed_ms = System.currentTimeMillis();
            if (!GroupPeerKeys.noteLeaveNotice(group_identifier, pubkey, noticed_ms))
            {
                HelperGeneric.logI(TAG, "on_group_leave_notice:again id=" + group_identifier_short(group_identifier,
                        false) + " pid=" + peer_id + " pubkey=" + pubkey.substring(0, 6));
                return;
            }
            HelperGeneric.logI(TAG, "on_group_leave_notice:id=" + group_identifier_short(group_identifier, false)
                    + " pid=" + peer_id + " pubkey=" + pubkey.substring(0, 6));
            // The name now, while toxcore still has the peer; its exit is told nothing more. KHANDAQ (GRP-31,
            // docs/GROUP-HIDDEN-LIST.md rule 23): no line while the member list is hidden from us.
            final String left_message = should_show_group_system_messages(group_identifier)
                                        && GroupHiddenList.writesPeerLines(group_identifier)
                    ? formatGroupPeerLeftMessage(group_number, group_identifier, peer_id,
                                                 ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value, pubkey)
                    : null;
            forget_group_member_for_good(group_identifier, pubkey);
            on_group_members_changed(group_identifier);
            update_group_in_friendlist(group_identifier);
            update_group_in_groupmessagelist(group_identifier, true);
            if (left_message != null)
            {
                add_system_message_to_group_chat(group_identifier, left_message);
            }
            schedule_group_leave_notice_lapse(group_identifier, pubkey, noticed_ms);
        }
        catch (Exception e)
        {
            Log.w(TAG, "on_group_leave_notice:EE:" + e.getMessage());
        }
    }

    private static final java.util.concurrent.ScheduledExecutorService group_leave_notice_exec =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                final Thread t = new Thread(r, "ngc-leave-notice");
                t.setDaemon(true);
                return t;
            });

    private static void schedule_group_leave_notice_lapse(final String group_identifier, final String pubkey,
                                                          final long noticed_ms)
    {
        try
        {
            group_leave_notice_exec.schedule(() -> on_group_leave_notice_lapsed(group_identifier, pubkey, noticed_ms),
                                             GroupPeerKeys.LEAVE_NOTICE_WINDOW_MS + 1_000L,
                                             java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch (Throwable t)
        {
            Log.w(TAG, "schedule_group_leave_notice_lapse:EE:" + t.getMessage());
        }
    }

    /**
     * KHANDAQ (QA live, F11): a member said it was leaving and no exit followed within the notice's window. If
     * toxcore still has it, confirmed, it is in the group after all, and a member again; else it stays out.
     */
    private static void on_group_leave_notice_lapsed(final String group_identifier, final String pubkey,
                                                     final long noticed_ms)
    {
        try
        {
            if (!GroupPeerKeys.dropLapsedLeaveNotice(group_identifier, pubkey, noticed_ms,
                                                     System.currentTimeMillis()))
            {
                return;
            }
            final long group_number = tox_group_by_groupid__wrapper(group_identifier);
            if (group_number < 0)
            {
                return;
            }
            final long peer_id = get_group_peernum_from_peer_pubkey(group_identifier, pubkey);
            final boolean still_there = (peer_id >= 0) && group_peer_role_is_known(group_number, peer_id);
            HelperGeneric.logI(TAG, "on_group_leave_notice_lapsed:id=" + group_identifier_short(group_identifier, false)
                    + " pubkey=" + pubkey.substring(0, 6) + " still_there=" + still_there);
            if (!still_there)
            {
                return;
            }
            clear_group_peer_departed(group_identifier, pubkey);
            on_group_member_back(group_identifier, group_number);
        }
        catch (Throwable t)
        {
            Log.w(TAG, "on_group_leave_notice_lapsed:EE:" + t.getMessage());
        }
    }

    /** A member that was out of the group is in it after all: its row is written, and the screens read it. */
    private static void on_group_member_back(final String group_identifier, final long group_number)
    {
        sync_group_peers_from_tox_to_db(group_number);
        on_group_members_changed(group_identifier);
        update_group_in_friendlist(group_identifier);
        update_group_in_groupmessagelist(group_identifier, true);
    }

    static boolean take_group_leave_notice(final String group_identifier, final String pubkey)
    {
        return GroupPeerKeys.takeLeaveNotice(group_identifier, pubkey, System.currentTimeMillis());
    }

    /**
     * KHANDAQ (QA live, F11): the user leaves the group (leave, delete, the app removing a group the user left).
     * The other members hear it first (a leave notice), because toxcore's QUIT that follows is the same one an app
     * sends when it closes. Not for a rejoin of a stuck instance: that member stays.
     *
     * <p>toxcore deletes a group on the next tox_iterate after tox_group_leave, before it could resend a notice
     * lost on a relay. A notice toxcore queued for another member is therefore followed by the leave only
     * {@link GroupPendingLeaves#LEAVE_DELAY_MS} later (run_pending_group_leaves); for the app the group is gone at
     * once.
     */
    static void leave_group_with_notice(final long group_num, final String part_message)
    {
        if (group_num < 0 || is_group_leave_pending(group_num))
        {
            return;
        }
        // A friend's late answer to our join by ID is taken at once (group_invite_cb): it would bring the user back
        // into the group they leave, as on the desktop and iOS.
        clear_pending_friend_assisted_join(tox_group_by_groupnum__wrapper(group_num));
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): the founder's word for the group goes with it.
        GroupFounderWord.groupGone(tox_group_by_groupnum__wrapper(group_num));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 21): leaving the group forgets the topics held for it.
        ForumTopics.groupLeft(tox_group_by_groupnum__wrapper(group_num));
        int sent = 0;
        try
        {
            final byte[] notice = GroupPeerKeys.leaveNoticePacket();
            sent = tox_group_send_custom_packet(group_num, 1, notice, notice.length);
            HelperGeneric.logI(TAG, "leave_group_with_notice:gn=" + group_num + " notice=" + sent);
        }
        catch (Exception e)
        {
            Log.w(TAG, "leave_group_with_notice:EE:" + e.getMessage());
        }
        // KHANDAQ (0.2.69, group message wakes): the friends online learn a little later that we left (190/02 and
        // 190/03 without the group), or their messages there would still wake us. The group is gone for the app from
        // here on, also while toxcore keeps it for the leave notice (GroupPendingLeaves).
        PushPreviewPeers.groupsChanged();
        // KHANDAQ (0.2.59): with no notice to wait for (no other member, or its send failed) the group is left on the
        // tox thread too, at its next pass, not here. toxcore deletes a group only in a tox_iterate and saves it with
        // the profile until then, and this thread cannot tell which iterate follows its tox_group_leave: left here,
        // the profile the leave or the delete saved at once still held the group, and an app killed before the next
        // save had it back at the next start. The tox thread saves the profile after the iterate that deleted it
        // (run_pending_group_leaves), and the persisted list leaves it at the next start until then.
        final boolean notice_queued = GroupPendingLeaves.noticeWasQueued(sent, tox_group_peer_count(group_num));
        if (record_pending_group_leave(group_num, part_message, notice_queued ? GroupPendingLeaves.LEAVE_DELAY_MS : 0L))
        {
            return;
        }
        tox_group_leave(group_num, part_message);
    }

    // KHANDAQ (QA live, F11): the chat ids of the groups being left (GroupPendingLeaves), so that a group the app
    // was killed in the middle of leaving is left at the next start. One g_opts row (no schema change).
    private static final String PENDING_GROUP_LEAVES_KEY = "kqngcpendingleaves";
    private static final Object pending_group_leaves_store_lock = new Object();

    /** KHANDAQ (QA live, F11): true while we leave this group: toxcore still has it, the app does not. */
    static boolean is_group_leave_pending(final long group_number)
    {
        return GroupPendingLeaves.holdsGroupNumber(group_number);
    }

    private static boolean record_pending_group_leave(final long group_num, final String part_message,
                                                      final long delay_ms)
    {
        final long now = System.currentTimeMillis();
        final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
        if (!GroupPendingLeaves.record(group_num, group_identifier, part_message, now, delay_ms))
        {
            return false;
        }
        save_pending_group_leaves();
        // The battery saving mode must not put the tox loop to sleep before the leave is due.
        global_last_activity_for_battery_savings_ts = now;
        HelperGeneric.logI(TAG, "pending_group_leave:recorded gn=" + group_num + " id="
                + group_identifier_short(group_identifier, false) + " due_in_ms=" + delay_ms);
        return true;
    }

    private static void save_pending_group_leaves()
    {
        synchronized (pending_group_leaves_store_lock)
        {
            final java.util.Set<String> chat_ids = GroupPendingLeaves.chatIds();
            if (chat_ids.isEmpty())
            {
                HelperGeneric.del_g_opts(PENDING_GROUP_LEAVES_KEY);
            }
            else
            {
                HelperGeneric.set_g_opts(PENDING_GROUP_LEAVES_KEY, GroupPendingLeaves.encode(chat_ids));
            }
        }
    }

    private static final GroupPendingLeaves.Tox pending_group_leave_tox = new GroupPendingLeaves.Tox()
    {
        @Override
        public String chatIdOf(final long group_number)
        {
            return tox_group_by_groupnum__wrapper(group_number);
        }

        @Override
        public void leave(final long group_number, final String part_message)
        {
            tox_group_leave(group_number, part_message);
        }
    };

    /** On the tox thread. True when toxcore left the group; false when its number holds another group or none. */
    private static boolean leave_pending_group_now(final GroupPendingLeaves.Leave leave, final String event)
    {
        final boolean left = GroupPendingLeaves.leaveNow(leave, pending_group_leave_tox);
        HelperGeneric.logI(TAG, "pending_group_leave:" + event + " gn=" + leave.groupNumber + " id="
                + group_identifier_short(leave.chatId, false) + " left=" + left);
        return left;
    }

    /**
     * KHANDAQ (QA live, F11): on the tox thread, after each tox_iterate of its loop. That iterate deleted the groups
     * left on the pass before; the leaves due now follow. The profile is saved once toxcore no longer has a group,
     * and only then is it taken off the persisted list.
     */
    static void run_pending_group_leaves()
    {
        if (GroupPendingLeaves.isEmpty())
        {
            return;
        }
        try
        {
            boolean done = GroupPendingLeaves.dropLeft();
            for (final GroupPendingLeaves.Leave leave : GroupPendingLeaves.takeDue(System.currentTimeMillis()))
            {
                if (!leave_pending_group_now(leave, leave.cancelled ? "left_for_rejoin" : "due"))
                {
                    done = true;
                }
            }
            if (done)
            {
                update_savedata_file_wrapper();
                save_pending_group_leaves();
            }
        }
        catch (Throwable t)
        {
            Log.w(TAG, "run_pending_group_leaves:EE:" + t.getMessage());
        }
    }

    /**
     * KHANDAQ (QA live, F11): on the tox thread, when its loop has stopped and before tox is killed (quit, log out,
     * profile switch or delete): every group being left is left now, and the profile is saved without it.
     */
    static void flush_pending_group_leaves()
    {
        if (GroupPendingLeaves.isEmpty())
        {
            return;
        }
        try
        {
            for (final GroupPendingLeaves.Leave leave : GroupPendingLeaves.takeAll())
            {
                leave_pending_group_now(leave, "flushed");
            }
            // toxcore deletes a group it left only in a tox_iterate, and saves it with the profile until then. Held
            // (NET-02), it does not turn: the left groups stay in the persisted list, and the next start finishes them.
            TrifaToxService.tox_iterate_unless_held();
            GroupPendingLeaves.dropLeft();
            // The stop interrupts this thread, and an interrupted thread skips the save (semaphore_tox_savedata).
            final boolean interrupted = Thread.interrupted();
            try
            {
                update_savedata_file_wrapper();
            }
            finally
            {
                if (interrupted)
                {
                    Thread.currentThread().interrupt();
                }
            }
            save_pending_group_leaves();
        }
        catch (Throwable t)
        {
            Log.w(TAG, "flush_pending_group_leaves:EE:" + t.getMessage());
        }
    }

    /**
     * KHANDAQ (QA live, F11): on the tox thread, right after the tox instance is created from the saved profile and
     * before its groups are read into the list and the database. A group the app was leaving when it was killed is
     * left now, without a notice: it could not be delivered any more. toxcore deletes it in the first tox_iterate,
     * and run_pending_group_leaves saves the profile then.
     */
    static void leave_groups_pending_at_last_stop()
    {
        try
        {
            GroupPendingLeaves.clear();
            if (MainActivity.identity_load_blocked)
            {
                // Not the user's profile (#244): its groups say nothing about the list, which waits for the real one.
                return;
            }
            final java.util.Set<String> stored = GroupPendingLeaves.decode(
                    HelperGeneric.get_g_opts(PENDING_GROUP_LEAVES_KEY));
            if (stored.isEmpty())
            {
                return;
            }
            for (final String group_identifier : stored)
            {
                final long group_num = tox_group_by_groupid__wrapper(group_identifier);
                if (group_num >= 0)
                {
                    tox_group_leave(group_num, null);
                    GroupPendingLeaves.noteLeft(group_num, group_identifier);
                }
                HelperGeneric.logI(TAG, "pending_group_leave:startup gn=" + group_num + " id="
                        + group_identifier_short(group_identifier, false) + " left=" + (group_num >= 0));
            }
            // What toxcore no longer has is done; the rest waits for the first tox_iterate.
            save_pending_group_leaves();
        }
        catch (Throwable t)
        {
            Log.w(TAG, "leave_groups_pending_at_last_stop:EE:" + t.getMessage());
        }
    }

    static boolean on_tox_thread()
    {
        return Thread.currentThread() == TrifaToxService.ToxServiceThread;
    }

    /**
     * KHANDAQ (QA live, F11): before a join (by ID or link, an invitation): is the group still being left? toxcore
     * still has the old instance then; tox_group_join fails and tox_group_invite_accept makes a second one. The wait
     * ends (GroupPendingLeaves.cancel) and the tox thread leaves the old instance on its next pass, without a new
     * notice; the join runs once toxcore has deleted it. True when the join can run; false if the old instance is
     * still there after the wait. The tox thread cannot wait for itself: there it is false at once, and the caller
     * runs the join again from another thread.
     */
    static boolean finish_pending_group_leave_before_join(final String group_identifier)
    {
        if (!GroupPendingLeaves.holdsChatId(group_identifier))
        {
            return true;
        }
        final GroupPendingLeaves.Leave cancelled = GroupPendingLeaves.cancel(group_identifier,
                                                                              System.currentTimeMillis());
        HelperGeneric.logI(TAG, "pending_group_leave:cancelled_by_rejoin gn="
                + ((cancelled != null) ? cancelled.groupNumber : -1L) + " id="
                + group_identifier_short(group_identifier, false));
        if (on_tox_thread())
        {
            return false;
        }
        final long deadline = System.currentTimeMillis() + PENDING_GROUP_LEAVE_REJOIN_WAIT_MS;
        while (GroupPendingLeaves.holdsChatId(group_identifier) && System.currentTimeMillis() < deadline)
        {
            TrifaToxService.wakeup_tox_thread();
            try
            {
                Thread.sleep(50L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return !GroupPendingLeaves.holdsChatId(group_identifier);
    }

    // Two passes of the tox loop: the leave, then the tox_iterate that deletes the group. Ample also on a slow loop.
    private static final long PENDING_GROUP_LEAVE_REJOIN_WAIT_MS = 3_000L;

    /**
     * KHANDAQ (QA live, F11): the key of a peer that is leaving. toxcore 0.2.19 drops the peer before it calls
     * peer_exit (group_chats.c, peer_delete), so asked by peer id it has no key any more; the key is the one this
     * device remembered while the peer was there (GroupPeerKeys). The remembered entry goes either way: toxcore
     * gives the id to the next peer that joins.
     */
    static String take_exiting_group_peer_pubkey(final long group_number, final String group_identifier,
                                                 final long peer_id)
    {
        final String remembered = GroupPeerKeys.take(group_identifier, peer_id);
        final String live = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
        return is_valid_group_peer_pubkey(live) ? live : remembered;
    }

    /**
     * Drop a peer from the members DB only when it left (it sent a leave notice first) or was kicked.
     * A member whose app closed, timed out or lost its connection stays in the roster, offline.
     */
    static void remove_group_peer_from_db_on_exit(final long group_number, final String group_identifier,
                                                  final String pubkey, final int exit_type,
                                                  final boolean said_it_was_leaving)
    {
        try
        {
            if (!GroupPeerKeys.leftForGood(exit_type, said_it_was_leaving))
            {
                record_group_peer_last_seen_on_exit(group_identifier, pubkey);
                return;
            }

            if (TextUtils.isEmpty(group_identifier) || TextUtils.isEmpty(pubkey))
            {
                HelperGeneric.logI(TAG, "remove_group_peer_from_db_on_exit:no_key exit_type=" + exit_type);
                return;
            }
            // KHANDAQ (QA live, F11): a key that is in the group right now did not leave. That is a peer that came
            // back under the same key before its old entry was dropped, or a stale remembered key.
            if (get_group_peernum_from_peer_pubkey(group_identifier, pubkey) >= 0)
            {
                return;
            }
            forget_group_member_for_good(group_identifier, pubkey);
            HelperGeneric.logI(TAG, "remove_group_peer_from_db_on_exit:id="
                    + group_identifier_short(group_identifier, false)
                    + " exit_type=" + exit_type + " pubkey=" + pubkey.substring(0, 6));
            sync_group_peers_from_tox_to_db(group_number);
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (inbox #50, 29.11.2026; iOS #368, desktop #365): toxcore took our kick of the member with this key
     * (GroupMemberActions.kickPeer). toxcore calls back nothing for it: gc_kick_peer marks the peer for deletion with
     * no exit (GC_EXIT_TYPE_NO_CALLBACK), drops it at its next iteration and lists it until then. So the member was set
     * an observer and stayed one of the members, offline: in the dossier, the side panel, the header's count, the
     * wakes of our group messages and after a start, since the import of toxcore's saved peers wrote its row back.
     *
     * <p>Now it goes as at a kick's exit (remove_group_peer_from_db_on_exit), without that exit's check that toxcore
     * no longer lists the key: the key is marked and its rows go, and while toxcore still lists the peer it is out of
     * the members and the count (GroupPeerKeys.noteRemoved). Until the same key is back in it (GroupDepartures).
     */
    static void forget_group_member_we_removed(final String group_identifier, final String pubkey)
    {
        if (TextUtils.isEmpty(group_identifier) || !is_valid_group_peer_pubkey(pubkey))
        {
            return;
        }
        try
        {
            // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): our sends going there send it
            // nothing more (GroupFileHolderServe.memberExcluded).
            GroupFileHolderServe.memberExcluded(group_identifier, pubkey);
            GroupPeerKeys.noteRemoved(group_identifier, pubkey, System.currentTimeMillis());
            // A leave notice of the member is used up by its exit, which this removal does not have: the key is out of
            // the count as a removed one, which toxcore counts among its saved peers from the kick on.
            GroupPeerKeys.forgetLeaveNotice(group_identifier, pubkey);
            forget_group_member_for_good(group_identifier, pubkey);
            add_to_saved_peer_roster_cache(group_identifier, pubkey);
            HelperGeneric.logI(TAG, "forget_group_member_we_removed:id=" + group_identifier_short(group_identifier, false)
                    + " pubkey=" + pubkey.substring(0, 6));
            on_group_members_changed(group_identifier);
            update_group_in_friendlist(group_identifier);
            update_group_in_groupmessagelist(group_identifier, true);
        }
        catch (Exception e)
        {
            Log.w(TAG, "forget_group_member_we_removed:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): this device forgets when it first saw the member in the group, at toxcore's
     * kick event naming its key or a ban of it that comes to hold here: its next sight is its first, and a long
     * catch-up of the group serves it nothing written before that. Its rows stay; a quit and an unban change nothing.
     * Each send of ours going there sends it nothing more (DESIGN-ngc-signed-history-sync.md section 12 rule 7).
     */
    static void forget_group_peer_first_sight(final String group_identifier, final String pubkey)
    {
        if (TextUtils.isEmpty(group_identifier) || !is_valid_group_peer_pubkey(pubkey))
        {
            return;
        }
        try
        {
            GroupFileHolderServe.memberExcluded(group_identifier, pubkey);
            // Rows carry the key in either case (see lookup_group_peer_by_pubkey).
            for (final GroupPeerDB row : orma.selectFromGroupPeerDB().
                    group_identifierEq(group_identifier.toLowerCase(Locale.ROOT)).toList())
            {
                if (row != null && pubkey.equalsIgnoreCase(row.tox_group_peer_pubkey) && row.first_join_timestamp > 0L)
                {
                    orma.updateGroupPeerDB().group_identifierEq(row.group_identifier).
                            tox_group_peer_pubkeyEq(row.tox_group_peer_pubkey).
                            first_join_timestamp(0L).
                            execute();
                    HelperGeneric.logI(TAG, "forget_group_peer_first_sight:id="
                                            + group_identifier_short(group_identifier, false) + " pubkey="
                                            + pubkey.substring(0, 6));
                }
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "forget_group_peer_first_sight:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (QA live, F11): the member left the group (its leave notice, or its exit after one or a kick): the
     * key is marked and its rows go.
     */
    private static void forget_group_member_for_good(final String group_identifier, final String pubkey)
    {
        // Marked before the row goes, so that nothing that finds the row missing can write it back. toxcore keeps
        // the key in its saved peers, and the import of those (sync_saved_group_peers_to_db) re-created the row.
        mark_group_peer_departed(group_identifier, pubkey);
        // Rows carry the key in either case (see lookup_group_peer_by_pubkey).
        final List<GroupPeerDB> rows = orma.selectFromGroupPeerDB().
                group_identifierEq(group_identifier.toLowerCase()).toList();
        for (final GroupPeerDB row : rows)
        {
            if ((row != null) && pubkey.equalsIgnoreCase(row.tox_group_peer_pubkey))
            {
                orma.deleteFromGroupPeerDB().
                        group_identifierEq(group_identifier.toLowerCase()).
                        tox_group_peer_pubkeyEq(row.tox_group_peer_pubkey).
                        execute();
                GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): the members' snapshot is old
            }
        }
        group_peer_last_online_ms.remove(group_peer_seen_key(group_identifier, pubkey));
        OnlineAsks.memberGone(group_identifier, pubkey); // KHANDAQ (PRS-02): one who comes back says it again
    }

    // KHANDAQ (QA live, F11): the keys this device saw leave a group for good, kept for as long as toxcore's saved
    // peers may still hold them. One g_opts row per group (no schema change), read once per group and then kept
    // here; written under the lock.
    private static final String GROUP_DEPARTED_PEERS_KEY_PREFIX = "kqngcdeparted_";
    private static final ConcurrentHashMap<String, GroupDepartures> group_departed_peers = new ConcurrentHashMap<>();
    private static final Object group_departed_peers_lock = new Object();

    /** The group's marked keys; null before the database is open (they are read again next time). */
    @Nullable
    private static GroupDepartures group_departures(final String group_identifier)
    {
        final String id = group_identifier.toLowerCase(Locale.ROOT);
        final GroupDepartures known = group_departed_peers.get(id);
        if ((known != null) || (orma == null))
        {
            return known;
        }
        final GroupDepartures read = new GroupDepartures(GroupPeerKeys.decodeDepartures(
                HelperGeneric.get_g_opts(GROUP_DEPARTED_PEERS_KEY_PREFIX + id)));
        final GroupDepartures earlier = group_departed_peers.putIfAbsent(id, read);
        return (earlier != null) ? earlier : read;
    }

    static boolean is_group_peer_departed(final String group_identifier, final String pubkey)
    {
        if (TextUtils.isEmpty(group_identifier) || TextUtils.isEmpty(pubkey))
        {
            return false;
        }
        final GroupDepartures departed = group_departures(group_identifier);
        return (departed != null) && departed.contains(pubkey);
    }

    private static void mark_group_peer_departed(final String group_identifier, final String pubkey)
    {
        synchronized (group_departed_peers_lock)
        {
            final GroupDepartures departed = group_departures(group_identifier);
            if ((departed != null) && departed.mark(pubkey, System.currentTimeMillis()))
            {
                save_group_departures(group_identifier, departed);
            }
        }
    }

    /** A key that joins again is a member again. */
    private static void clear_group_peer_departed(final String group_identifier, final String pubkey)
    {
        end_group_departure(group_identifier, pubkey, departed -> departed.clear(pubkey));
    }

    /** Whether {@code back} took the key's mark away (GroupDepartures); the group's stored row follows. */
    private static boolean end_group_departure(final String group_identifier, final String pubkey,
                                               final java.util.function.Predicate<GroupDepartures> back)
    {
        if (!is_group_peer_departed(group_identifier, pubkey))
        {
            return false;
        }
        synchronized (group_departed_peers_lock)
        {
            final GroupDepartures departed = group_departures(group_identifier);
            if ((departed == null) || !back.test(departed))
            {
                return false;
            }
            save_group_departures(group_identifier, departed);
            return true;
        }
    }

    /**
     * Drops the marks of keys toxcore no longer keeps in its saved peers: such a key comes back only by being in the
     * group again, which clears its mark anyway. {@code saved} is the whole saved roster, lower case.
     */
    private static void forget_group_departures_not_saved(final String group_identifier,
                                                          final java.util.Set<String> saved)
    {
        final GroupDepartures marked = group_departures(group_identifier);
        if ((marked == null) || marked.isEmpty())
        {
            return;
        }
        // KHANDAQ (QA live, F11): a member that said it is leaving is still online in toxcore, and toxcore leaves the
        // members online out of its saved peers: its mark stays for when its exit comes. KHANDAQ (inbox #50): so does
        // the mark of a member we removed, which toxcore lists until its next iteration: its saved peers have the key
        // only while toxcore keeps a slot for it.
        final java.util.Set<String> gone = GroupPeerKeys.goneKeys(group_identifier, System.currentTimeMillis());
        final java.util.Set<String> keep;
        if (gone.isEmpty())
        {
            keep = saved;
        }
        else
        {
            keep = new java.util.HashSet<>(saved);
            keep.addAll(gone);
        }
        synchronized (group_departed_peers_lock)
        {
            final GroupDepartures departed = group_departures(group_identifier);
            if ((departed != null) && departed.retain(keep))
            {
                save_group_departures(group_identifier, departed);
            }
        }
    }

    /** toxcore's offline count without the members this device saw leave (GroupPeerKeys.offlineWithoutDeparted). */
    private static long group_offline_count_without_departed(final String group_identifier, final long group_num,
                                                             final long tox_offline,
                                                             final java.util.Set<String> leaving)
    {
        final GroupDepartures departed = group_departures(group_identifier);
        if ((departed == null) || departed.isEmpty())
        {
            return Math.max(0L, tox_offline);
        }
        return GroupPeerKeys.offlineWithoutDeparted(tox_offline, departed.keys(),
                                                    get_saved_peer_roster_cached(group_identifier, group_num),
                                                    leaving);
    }

    private static void save_group_departures(final String group_identifier, final GroupDepartures departed)
    {
        final String key = GROUP_DEPARTED_PEERS_KEY_PREFIX + group_identifier.toLowerCase(Locale.ROOT);
        if (departed.isEmpty())
        {
            HelperGeneric.del_g_opts(key);
        }
        else
        {
            HelperGeneric.set_g_opts(key, GroupPeerKeys.encodeDepartures(departed.keys()));
        }
    }

    /**
     * KHANDAQ (redesign, stage 5): a group joined from an invitation card goes by the invitation's name until
     * toxcore has its own (its name and topic come with the connection), as iOS passes the invitation's name
     * when it accepts. Before, the group stood under the first characters of its ID for as long as it took
     * to connect. A name the group already has is never replaced.
     */
    static void name_group_from_invitation(final String group_identifier, final String invitation_name)
    {
        try
        {
            final String id = group_identifier.toLowerCase();
            final List<GroupDB> rows = orma.selectFromGroupDB().group_identifierEq(id).toList();
            if (rows.isEmpty())
            {
                return;
            }
            final String name = AirInviteStore.placeholderName(rows.get(0).name, invitation_name);
            if (name.isEmpty())
            {
                return;
            }
            orma.updateGroupDB().group_identifierEq(id).name(get_group_display_name(id, name)).execute();
            update_group_in_friendlist(id);
            update_group_in_groupmessagelist(id);
        }
        catch (Exception e)
        {
            Log.i(TAG, "name_group_from_invitation:EE:" + e.getClass().getSimpleName());
        }
    }

    static void update_group_in_db_name(final String group_identifier, final String name)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    name(get_group_display_name(group_identifier, name)).
                    execute();
        }
        catch (Exception ignored)
        {
        }
    }

    static void update_group_in_db_topic(final String group_identifier, final String topic)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    topic(topic).
                    execute();
        }
        catch (Exception ignored)
        {
        }
    }

    static void update_group_in_db_privacy_state(final String group_identifier, final int a_TOX_GROUP_PRIVACY_STATE)
    {
        try
        {
            orma.updateGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).
                    privacy_state(a_TOX_GROUP_PRIVACY_STATE).
                    execute();
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (16.12.2026): the files of every file message of a deleted group, a member's in the encrypted store and
     * the copy made of one of ours for sending, each passed to {@code deleteFiles} once, here and now, while their rows
     * still say where they are. It took every second incoming file only (two {@code next()} a turn), never our copies,
     * and handed them to the task of a selection in the chat, which raced the thread of
     * {@code delete_group_all_messages} and found no row of the ones it deleted first: a deleted group left its files
     * on the device. The person's own originals are never touched ({@code MainActivity.delete_files_of_group_message}).
     */
    static void delete_group_all_files(final String group_identifier,
                                       final java.util.function.Consumer<GroupMessage> deleteFiles)
    {
        final List<GroupMessage> rows;
        try
        {
            rows = orma.selectFromGroupMessage().group_identifierEq(group_identifier.toLowerCase()).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    orderByIdAsc().
                    toList();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return;
        }
        for (final GroupMessage row : rows)
        {
            try
            {
                deleteFiles.accept(row);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
    }

    static void delete_group_all_messages(final String group_identifier)
    {
        Thread t = new Thread()
        {
            @Override
            public void run()
            {
                // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the sends of its files, stopped before the
                // group was left (GroupListHolder.delete_group_now), end before the files go.
                HelperMessageDelete.awaitSendsOfDeletedGroup(group_identifier);
                // KHANDAQ (16.12.2026): the group's files first, on this thread, before their rows go.
                delete_group_all_files(group_identifier, MainActivity::delete_files_of_group_message);
                try
                {
                    HelperGeneric.logI(TAG, "group_conference_all_messages:del");
                    orma.deleteFromGroupMessage().group_identifierEq(group_identifier.toLowerCase()).execute();
                    ChatBadgeBook.chatGone(ChatBadgeBook.groupChat(group_identifier)); // task 19 B: and the marks
                    ChatResumeStore.chatGone(MessagePins.groupKey(group_identifier)); // inbox #123: and its place
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    HelperGeneric.logI(TAG, "group_conference_all_messages:EE:" + e.getMessage());
                }
            }
        };
        t.start();
    }

    static void delete_group(final String group_identifier)
    {
        try
        {
            HelperGeneric.logI(TAG, "delete_group:del");
            orma.deleteFromGroupDB().group_identifierEq(group_identifier.toLowerCase()).execute();
            // KHANDAQ (sounds v2, 30.11): the chat's own channels go with its row (docs/SOUNDS.md, rule 13).
            ChatMuteStore.chatDeleted(group_identifier);
            // KHANDAQ (task 16, stage 3, part 2): and its own wallpaper (design/DESIGN.md "Chat backgrounds").
            ProfileAppearance.chatGone(group_identifier);
            // KHANDAQ (inbox #123): and the place the group was left at (DESIGN-resume-position.md section 5).
            ChatResumeStore.chatGone(MessagePins.groupKey(group_identifier));
            // KHANDAQ (docs/GROUP-PHOTO.md rule 30): and its photo, the state and the JPEG.
            GroupPhotos.groupGone(group_identifier);
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 28): and the state of its member list.
            GroupHiddenList.groupGone(group_identifier);
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 74): and the entries of its moderation and its line.
            GroupModeration.groupGone(group_identifier);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 21): and the topics held for it.
            ForumTopics.groupLeft(group_identifier);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "delete_group:EE:" + e.getMessage());
        }
        forget_manual_group_invites_for_group(group_identifier); // KHANDAQ (0.2.60)
        // KHANDAQ (29.11.2026): our offers waiting for its members go with it (DESIGN-contact-ids.md §3).
        GroupContactExchange.groupLeft(group_identifier);
        // KHANDAQ (29.11.2026, inbox #70): and which of its members our contacts are (DESIGN-group-invite-members.md).
        GroupInviteMembers.forgetGroup(group_identifier);
        // KHANDAQ (PRS-02): and which of them asked not to be shown online (docs/DESIGN-online-badge.md 12.5).
        OnlineAsks.groupGone(group_identifier);
        // KHANDAQ (task 48, PWR-03): and when their files were last asked for.
        forget_group_peer_files_asked_in_group(group_identifier);
        // KHANDAQ (tester 21.11, 8257): deleted for good, the group's own name goes with it.
        set_group_own_name(group_identifier, null);
        // KHANDAQ (tester 21.11, 8256/8261): and what was deleted in it.
        HelperMessageDelete.forgetGroupDeletes(group_identifier);
        // KHANDAQ (inbox #10, 27.11): and what replies in it quoted.
        HelperReply.forgetDeletedReplyTargets(ReplyTargetTombstones.group(group_identifier));
    }

    static void update_group_in_friendlist(final String group_identifier)
    {
        try
        {
            if (group_identifier == null || MainActivity.friend_list_fragment == null)
            {
                return;
            }
            // KHANDAQ (power, task 10, P2): no row read for a list nobody sees; it reloads every row when it resumes.
            if (!FriendListFragment.rows_resumed())
            {
                AirRepository.requestRefresh();
                return;
            }

            final GroupDB conf3 = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(group_identifier.toLowerCase()).toList().get(0);

            CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
            cc.is_friend = COMBINED_IS_GROUP;
            cc.group_item = (GroupDB) GroupDB.deep_copy(conf3);
            MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
        }
        catch (Exception e1)
        {
            // HelperGeneric.logI(TAG, "update_group_in_friendlist:EE1:" + e1.getMessage());
            // e1.printStackTrace();
        }
    }

    static void update_group_peer_in_db(final long group_number, final String group_identifier,
                                        final long peerid, final String group_peer_pubkey,
                                        int aTox_Group_Role)
    {
        try
        {
            if (group_identifier == null || group_peer_pubkey == null)
            {
                return;
            }

            final GroupPeerDB existing = lookup_group_peer_by_pubkey(group_identifier, group_peer_pubkey);
            if (existing == null)
            {
                // Nothing to update.
                return;
            }

            String peer_name = null;
            // KHANDAQ: resolve the name by PUBKEY (the wrapper maps it to the peer's CURRENT peer_id
            // internally). NEVER resolve by the raw peer_id here — NGC reuses peer_ids on rejoin, so a
            // stale id would attach another peer's name to this pubkey and relabel their messages.
            // KHANDAQ (docs/NAMES.md §5.4): the row keeps the name as it arrived (toxcore's now, else the one it has);
            // whatever shows it cleans it.
            try
            {
                peer_name = tox_group_peer_get_raw_name(group_identifier, group_peer_pubkey, peerid);
            }
            catch (Exception ignored)
            {
            }

            if (peer_name == null && !clean_group_peer_name(existing.peer_name, group_peer_pubkey).isEmpty())
            {
                peer_name = existing.peer_name;
            }

            // No name: the mark of none (the end of the key). A contact's name or alias is not the member's; the
            // readers find it by key (tox_group_peer_get_name__wrapper).
            if (peer_name == null)
            {
                peer_name = HelperFriend.peer_pubkey_short_id(group_peer_pubkey);
            }

            // KHANDAQ (QA live 2026-11-14): an offline member is shown with the stored role; an offline founder was
            // sometimes shown as a member. Only a role toxcore reports for a peer it has confirmed, in a connected
            // group, is stored.
            final int role = AirGroupModel.roleToStore(existing.Tox_Group_Role, aTox_Group_Role,
                                                       group_peer_role_is_known(group_number, group_peer_pubkey));

            // The row found above, by the group and the key exactly as it stores them: the lookup finds a key stored in
            // either case, and an update by the key as toxcore spells it (upper case) would change nothing in a row
            // stored in lower case.
            orma.updateGroupPeerDB().group_identifierEq(existing.group_identifier).
                    tox_group_peer_pubkeyEq(existing.tox_group_peer_pubkey).
                    peer_name(peer_name).
                    Tox_Group_Role(role).
                    // KHANDAQ (inbox #105): a member toxcore lists (it comes with its peer id) is seen now.
                    last_update_timestamp(peerid >= 0 ? System.currentTimeMillis() : existing.last_update_timestamp).
                    execute();
            GroupPeerSnapshot.renamed(existing.peer_name, peer_name); // KHANDAQ (ANR, 16.12.2026): and the snapshot
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (QA live 2026-11-14): whether the role toxcore reports for this peer is the member's own: the group
     * is connected and toxcore has confirmed the peer. After a member's exit toxcore keeps adding it back,
     * unconfirmed, while it tries to reconnect, and reports a peer it has not confirmed as a plain member: the
     * founder, offline, was shown as a member every other read of the group's page. A peer toxcore has not
     * confirmed has no name yet: toxcore takes the name from the peer's info, the packet that confirms the peer.
     */
    static boolean group_peer_role_is_known(final long group_number, final long peer_id)
    {
        if (peer_id < 0 || !group_roles_are_known(group_number))
        {
            return false;
        }
        try
        {
            return !TextUtils.isEmpty(tox_group_peer_get_name(group_number, peer_id));
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    /** As above, for a member known by key: its peer id now, as toxcore has it. */
    static boolean group_peer_role_is_known(final long group_number, final String peer_pubkey)
    {
        if (group_number < 0 || TextUtils.isEmpty(peer_pubkey))
        {
            return false;
        }
        try
        {
            return group_peer_role_is_known(group_number,
                                            MainActivity.tox_group_peer_by_public_key(group_number, peer_pubkey));
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    /**
     * Whether toxcore's roles for the group's other members can be trusted. They can once the group is
     * connected; before it syncs, toxcore reports every member it has not confirmed as a plain member.
     */
    static boolean group_roles_are_known(final long group_number)
    {
        if (group_number < 0)
        {
            return false;
        }
        try
        {
            return tox_group_is_connected(group_number)
                   == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (QA live 2026-11-14): a member joined or left the group. The member count is read again at once,
     * not from its cache, and the group's page on screen reads the group now. Until its next read, up to 3 s
     * later, it showed the count from before.
     */
    static void on_group_members_changed(final String group_identifier)
    {
        if (group_identifier == null)
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ROOT);
        request_group_maintenance(); // KHANDAQ (power, task 10, P2)
        TrifaToxService.outbox_gate.wake(); // KHANDAQ (power, task 10, P3): its waiting texts may go now
        ngc_member_count_cache_ts.remove(key);
        ngc_member_count_cache.remove(key);
        AirGroupDossierActivity.membersChanged(group_identifier);
        // KHANDAQ (29.11.2026): an offer of ours waiting for a member goes once they are online here
        // (DESIGN-contact-ids.md §3).
        GroupContactExchange.membersChanged(key);
        // KHANDAQ (29.11.2026, inbox #70): an invite list of the group that is open: a contact who left it can be
        // chosen again (DESIGN-group-invite-members.md §3).
        FriendSelectSingleActivity.group_members_changed(key);
    }

    static void group_notification_silent_peer_set(final String group_identifier, final String group_peer_pubkey, boolean silent)
    {
        try
        {
            if ((group_identifier == null) || (group_peer_pubkey == null))
            {
                return;
            }

            // KHANDAQ (inbox #105): a mute is no sight of the member, so it moves no date (docs/MEMBERS.md).
            final GroupPeerDB existing = lookup_group_peer_by_pubkey(group_identifier, group_peer_pubkey);

            if (existing != null)
            {
                orma.updateGroupPeerDB().group_identifierEq(group_identifier).
                        tox_group_peer_pubkeyEq(existing.tox_group_peer_pubkey).
                        notification_silent(silent).
                        execute();
                return;
            }

            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            // As in ensure_group_peer_recorded: no role until toxcore reports one for a connected group.
            int role = AirGroupModel.ROLE_UNKNOWN;
            try
            {
                final long peer_num = get_group_peernum_from_peer_pubkey(group_identifier, group_peer_pubkey);
                if ((group_num >= 0) && (peer_num >= 0))
                {
                    role = AirGroupModel.roleToStore(AirGroupModel.ROLE_UNKNOWN,
                                                     tox_group_peer_get_role(group_num, peer_num),
                                                     group_peer_role_is_known(group_num, group_peer_pubkey));
                }
            }
            catch (Exception ignored)
            {
            }

            GroupPeerDB p = new GroupPeerDB();
            p.group_identifier = group_identifier;
            p.tox_group_peer_pubkey = group_peer_pubkey;
            // KHANDAQ (docs/NAMES.md §5.2, §5.4): the name as it arrived, never a label of the key.
            p.peer_name = tox_group_peer_get_raw_name(group_identifier, group_peer_pubkey, -1L);
            p.last_update_timestamp = 0L;
            // KHANDAQ (docs/NETWORK.md C6 rule 36): nor its first sight, which the long catch-up serves it by: 0 until
            // toxcore lists it (ensure_group_peer_recorded).
            p.first_join_timestamp = 0L;
            p.Tox_Group_Role = role;
            p.notification_silent = silent;

            try
            {
                orma.insertIntoGroupPeerDB(p);
                GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): the members' snapshot is old
                OnlineAsks.memberRowWritten(group_identifier, group_peer_pubkey); // KHANDAQ (PRS-02)
            }
            catch (Exception insert_error)
            {
                orma.updateGroupPeerDB().group_identifierEq(group_identifier).
                        tox_group_peer_pubkeyEq(group_peer_pubkey).
                        notification_silent(silent).
                        execute();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static boolean group_notification_silent_peer_get(final String group_identifier, final String group_peer_pubkey)
    {
        final GroupPeerDB peer = lookup_group_peer_by_pubkey(group_identifier, group_peer_pubkey);
        return (peer != null) && peer.notification_silent;
    }

    static void update_group_messages_peer_role(String group_identifier, String group_peer_pubkey, int aTox_Group_Role)
    {
        try
        {
            if ((group_identifier != null) && (group_peer_pubkey != null))
            {
                orma.updateGroupMessage()
                        .group_identifierEq(group_identifier)
                        .tox_group_peer_pubkeyEq(group_peer_pubkey)
                        .tox_group_peer_roleEq(-1)
                        .tox_group_peer_role(aTox_Group_Role);
            }
        }
        catch (Exception e)
        {
        }
    }

    /**
     * Our own join of the group (group_self_join_cb): our row, then toxcore's whole list, whose members were there
     * before us and come with no join of their own, and the mesh log of all of them.
     */
    static void add_group_peer_to_db(final long group_number, final String group_identifier,
                                     final long peerid, final String group_peer_pubkey, int aTox_Group_Role)
    {
        record_group_peer_on_join(group_number, group_identifier, peerid, group_peer_pubkey, aTox_Group_Role);
        // KHANDAQ (task 48, PWR-03): we are in the group again: the members there before us are asked for their files
        // at once by the read of the list below.
        forget_group_peer_files_asked_in_group(group_identifier);
        sync_group_peers_from_tox_to_db(group_number);
        log_group_peer_mesh_diagnostics(group_number, group_identifier, "self_join pid=" + peerid);
    }

    static boolean is_group_muted_or_kicked_peer(final long group_number, final long peerid)
    {
        try
        {
            String group_id = "-1";
            GroupDB group_temp = null;
            try
            {
                group_id = tox_group_by_groupnum__wrapper(group_number);
                group_temp = (GroupDB) orma.selectFromGroupDB().group_identifierEq(group_id.toLowerCase()).toList().get(0);
            }
            catch(Exception ignored)
            {
            }
            if (group_temp == null)
            {
                // Do not drop custom packets (file chunks) when GroupDB is not yet synced.
                return false;
            }

            final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peerid);
            if (peer_pubkey == null)
            {
                return false;
            }

            return is_group_muted_or_kicked_peer(group_id, peer_pubkey);
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    static boolean is_group_muted_or_kicked_peer(final String group_identifier, final String group_peer_pubkey)
    {
        try
        {
            final int peer_role = orma.selectFromGroupPeerDB().group_identifierEq(group_identifier.toLowerCase()).
                    tox_group_peer_pubkeyEq(group_peer_pubkey).toList().get(0).Tox_Group_Role;
            return peer_role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;
        }
        catch(Exception e)
        {
            return false;
        }
    }

    static void update_group_in_groupmessagelist(final String group_identifier)
    {
        update_group_in_groupmessagelist(group_identifier, false);
    }

    static void update_group_in_groupmessagelist(final String group_identifier, final boolean force_refresh)
    {
        if (group_identifier == null || group_message_list_activity == null)
        {
            return;
        }

        final String group_id_lower = group_identifier.toLowerCase();
        final Runnable refresh_runnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (group_message_list_activity == null)
                    {
                        return;
                    }

                    final String current_group_id = group_message_list_activity.get_current_group_id();
                    if (current_group_id == null
                            || !current_group_id.toLowerCase().equals(group_id_lower))
                    {
                        return;
                    }

                    if (force_refresh)
                    {
                        group_message_list_activity.update_group_all_users_real();
                    }
                    else
                    {
                        group_message_list_activity.update_group_all_users();
                    }
                }
                catch (Exception e1)
                {
                    HelperGeneric.logI(TAG, "update_group_in_groupmessagelist:EE1:" + e1.getMessage());
                    e1.printStackTrace();
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(refresh_runnable);
        }
        else
        {
            refresh_runnable.run();
        }
    }

    private static final long GROUP_RECONNECT_SUPPRESS_MS = 5L * 60L * 1000L;
    private static final java.util.Map<String, Long> group_peer_reconnect_until = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 3): whether "joined the group" would only tell that a
     * member this device knew already came online, while their presence shows approximately. Reads the database.
     */
    static boolean join_tells_presence(final String group_identifier, final String peer_pubkey)
    {
        return AirMemberPresence.approximateRead(group_identifier, peer_pubkey)
               && (lookup_group_peer_by_pubkey(group_identifier, peer_pubkey) != null);
    }

    static void notify_group_peer_joined(final long group_number, final long peer_id)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (TextUtils.isEmpty(group_identifier))
            {
                return;
            }
            if (!should_show_group_system_messages(group_identifier))
            {
                return;
            }
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 23): not while the member list is hidden from us.
            if (!GroupHiddenList.writesPeerLines(group_identifier))
            {
                return;
            }
            if (shouldSuppressReconnectJoin(group_identifier, peer_id))
            {
                return;
            }
            add_system_message_to_group_chat(group_identifier,
                    formatGroupPeerJoinedMessage(group_number, peer_id));
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "notify_group_peer_joined:EE:" + e.getMessage());
        }
    }

    static void notify_group_peer_exit(final long group_number, final long peer_id, final int exit_type,
                                       final boolean said_it_was_leaving, final String exit_peer_pubkey)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (TextUtils.isEmpty(group_identifier))
            {
                return;
            }

            // KHANDAQ (QA live, F11): only a member that said it was leaving, or was kicked, "left the group". A
            // QUIT without a leave notice is an app that closed: no notice, as for a timeout.
            if (!GroupPeerKeys.leftForGood(exit_type, said_it_was_leaving))
            {
                markGroupPeerReconnectNoise(group_identifier, peer_id);
                return;
            }
            // The group was told at the member's leave notice (on_group_leave_notice); its exit adds nothing.
            if (!GroupPeerKeys.exitTellsTheLeave(exit_type, said_it_was_leaving))
            {
                return;
            }

            if (!should_show_group_system_messages(group_identifier))
            {
                return;
            }
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 23): not while the member list is hidden from us.
            if (!GroupHiddenList.writesPeerLines(group_identifier))
            {
                return;
            }

            add_system_message_to_group_chat(group_identifier,
                    formatGroupPeerLeftMessage(group_number, group_identifier, peer_id, exit_type, exit_peer_pubkey));
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "notify_group_peer_exit:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #138, 04.12.2026): whether the name toxcore gives a member renames them: it shows otherwise than
     * the name the group kept for them. toxcore tells of a member's name each time the member sends it, the same name
     * again too (handle_gc_nick: a client sends its name at each join of a group and each save of its profile), and
     * each of those wrote "X changed their name". A name kept as no name (none yet, a label of the key) to a name is a
     * rename, as before.
     */
    static boolean is_group_peer_rename(@Nullable final String kept_raw, @Nullable final String new_raw,
                                        @Nullable final String peer_pubkey)
    {
        return !clean_group_peer_name(kept_raw, peer_pubkey).equals(clean_group_peer_name(new_raw, peer_pubkey));
    }

    /** KHANDAQ (inbox #138): the name the group keeps for the member of that key, as it arrived; null for none. */
    @Nullable
    static String group_peer_kept_raw_name(@Nullable final String group_identifier, @Nullable final String peer_pubkey)
    {
        try
        {
            final GroupPeerDB kept = lookup_group_peer_by_pubkey(group_identifier, peer_pubkey);
            return kept != null ? kept.peer_name : null;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * @param kept_raw the name the group kept for the member before toxcore told of this one
     *                 ({@link #group_peer_kept_raw_name}, read before the row takes the new name)
     */
    static void notify_group_peer_name_changed(final long group_number, final long peer_id,
                                               @Nullable final String kept_raw)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (TextUtils.isEmpty(group_identifier))
            {
                return;
            }

            final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            String peer_name = null;
            try
            {
                // KHANDAQ: resolve by pubkey (stable), not the volatile peer_id. As it arrived (docs/NAMES.md §5.4).
                peer_name = tox_group_peer_get_raw_name(group_identifier, peer_pubkey, peer_id);
            }
            catch (Exception ignored)
            {
            }

            if (peer_name != null)
            {
                // KHANDAQ (task 48): the name the group kept, sent again at each connection of the member, writes none
                // of the member's texts and reads the open log no more; a new name, or a first one, as before.
                if (!peer_name.equals(kept_raw))
                {
                    refresh_group_messages_peer_name(group_identifier, peer_pubkey, peer_name);
                }
                // KHANDAQ (inbox #138): the same name sent again is no rename.
                if (!is_group_peer_rename(kept_raw, peer_name, peer_pubkey))
                {
                    return;
                }
            }

            if (isGroupPeerReconnectSuppressed(group_identifier, peer_id))
            {
                return;
            }
            if (!should_show_group_system_messages(group_identifier))
            {
                return;
            }
            // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 23): not while the member list is hidden from us.
            if (!GroupHiddenList.writesPeerLines(group_identifier))
            {
                return;
            }
            add_system_message_to_group_chat(group_identifier,
                    formatGroupPeerRenamedMessage(group_number, peer_id));
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "notify_group_peer_name_changed:EE:" + e.getMessage());
        }
    }

    static void refresh_group_messages_peer_name(final String group_identifier, final String peer_pubkey,
                                                 final String peer_name)
    {
        if (TextUtils.isEmpty(group_identifier) || TextUtils.isEmpty(peer_pubkey) || TextUtils.isEmpty(peer_name))
        {
            return;
        }

        // KHANDAQ (docs/NAMES.md §5.4): the rows keep the name as it arrived; a name that cleans to nothing (or a
        // label of the key) is no name to keep.
        if (clean_group_peer_name(peer_name, peer_pubkey).isEmpty())
        {
            return;
        }

        try
        {
            orma.updateGroupMessage().
                    group_identifierEq(group_identifier.toLowerCase(Locale.ROOT)).
                    tox_group_peer_pubkeyEq(peer_pubkey.toUpperCase(Locale.ROOT)).
                    tox_group_peername(peer_name).
                    execute();
        }
        catch (Exception ignored)
        {
        }

        try
        {
            if (MainActivity.group_message_list_fragment != null
                    && group_identifier.equalsIgnoreCase(MainActivity.group_message_list_fragment.current_group_id))
            {
                // KHANDAQ (audit): the old code posted the SYNCHRONOUS update_all_messages (full DB
                // read+sort) to the UI thread. The async variant reads off the UI thread and posts only
                // the adapter update.
                try
                {
                    MainActivity.group_message_list_fragment.update_all_messages_async();
                }
                catch (Exception ignored)
                {
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static boolean isReconnectNoiseSystemMessage(final String text)
    {
        if (text == null || text.isEmpty())
        {
            return false;
        }

        return text.contains("TOX_GROUP_EXIT_TYPE_TIMEOUT")
                || text.contains("TOX_GROUP_EXIT_TYPE_DISCONNECTED");
    }

    static String formatSystemMessageForDisplay(final Context context, final String raw)
    {
        if (context == null || raw == null)
        {
            return raw == null ? "" : raw;
        }

        if (isReconnectNoiseSystemMessage(raw))
        {
            return "";
        }

        // KHANDAQ (testers' ideas, 0.2.67): a line stored in English with toxcore's names in it, in the app's words.
        final int legacy = legacy_group_line_res(raw);
        if (legacy != 0)
        {
            final long peer = legacy_role_line_peer(raw);
            return peer < 0 ? context.getString(legacy)
                            : context.getString(legacy, context.getString(R.string.group_sys_peer_number, peer));
        }

        if (raw.startsWith("You joined the group"))
        {
            return context.getString(R.string.group_sys_you_joined);
        }

        if (raw.startsWith("privacy state changed to:"))
        {
            return raw.replace("privacy state changed to:", context.getString(R.string.group_sys_privacy_changed));
        }

        try
        {
            if (raw.contains(" joined the group"))
            {
                final String peerLabel = raw.replace("peer ", "").replace(" joined the group", "").trim();
                return context.getString(R.string.group_sys_peer_joined, peerLabel);
            }
            if (raw.contains(" left the group: "))
            {
                final int split = raw.indexOf(" left the group: ");
                final String peerLabel = raw.substring(raw.indexOf("peer ") + 5, split).trim();
                final String reason = raw.substring(split + " left the group: ".length()).trim();
                return context.getString(R.string.group_sys_peer_left, peerLabel, humanizeExitReason(context, reason));
            }
            if (raw.contains(" changed name"))
            {
                final String peerLabel = raw.replace("peer ", "").replace(" changed name", "").trim();
                return context.getString(R.string.group_sys_peer_renamed, peerLabel);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "formatSystemMessageForDisplay:EE:" + e.getMessage());
        }

        return raw;
    }

    // KHANDAQ (testers' ideas, 0.2.67): the service lines that were stored in English, some with toxcore's names in
    // them ("privacy state changed to: TOX_GROUP_PRIVACY_STATE_PUBLIC"), are stored in the app's words now, in the
    // language of the phone, as the lines of members joining and leaving are. Lines stored before keep their English
    // and are said the same way when shown (formatSystemMessageForDisplay, legacy_group_line_res).
    private static final String LEGACY_CREATED_OPEN = "You created the Group (as Public Group)";
    private static final String LEGACY_CREATED_INVITE_ONLY = "You created the Group (as Private [invite only] Group)";
    private static final String LEGACY_PRIVACY_PREFIX = "privacy state changed to:";
    private static final Pattern LEGACY_ROLE_LINE = Pattern.compile(
            "^peer (\\d{1,10}) changed role to (TOX_GROUP_MOD_EVENT_[A-Z]+)$");

    /** "You joined the group". */
    @Nullable
    static String group_joined_line()
    {
        return group_line(R.string.group_sys_you_joined);
    }

    /** The first line of a group we made: open to anyone with its key, or by invitation only. */
    @Nullable
    static String group_created_line(final boolean invite_only)
    {
        return group_line(invite_only ? R.string.group_sys_you_created_invite_only : R.string.group_sys_you_created_open);
    }

    /** Who can join the group now; null for a state toxcore does not name, which then adds no line. */
    @Nullable
    static String group_privacy_line(final int privacy_state)
    {
        final int words = group_privacy_line_res(privacy_state);
        return words == 0 ? null : group_line(words);
    }

    /** A member's new role, with their name; null for an event that sets no role (a kick), which adds no line. */
    @Nullable
    static String group_role_line(final long group_number, final long peer_id, final int mod_event)
    {
        final int words = group_role_line_res(mod_event);
        if (words == 0)
        {
            return null;
        }
        try
        {
            // KHANDAQ (owner, 30.11.2026): with the member's key, so that a tap on the name opens them.
            final GroupSystemLine.Kind kind = GroupSystemLine.Kind.ofWords(words);
            final String label = resolveGroupPeerLabel(group_number, peer_id);
            return kind == null ? groupNotifyContext().getString(words, label)
                                : group_member_line(kind, resolveGroupPeerKey(group_number, peer_id), label, 0);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "group_role_line:EE:" + e.getMessage());
            return null;
        }
    }

    @StringRes
    static int group_privacy_line_res(final int privacy_state)
    {
        if (privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            return R.string.group_sys_privacy_open;
        }
        if (privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value)
        {
            return R.string.group_sys_privacy_invite_only;
        }
        return 0;
    }

    @StringRes
    static int group_role_line_res(final int mod_event)
    {
        if (mod_event == ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_MODERATOR.value)
        {
            return R.string.group_sys_peer_now_moderator;
        }
        if (mod_event == ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_USER.value)
        {
            return R.string.group_sys_peer_now_member;
        }
        if (mod_event == ToxVars.Tox_Group_Mod_Event.TOX_GROUP_MOD_EVENT_OBSERVER.value)
        {
            return R.string.group_sys_peer_now_observer;
        }
        return 0;
    }

    /** The words a line stored in English before 0.2.67 is said in now; 0 when it is none of those lines. */
    @StringRes
    static int legacy_group_line_res(@Nullable final String raw)
    {
        if (raw == null)
        {
            return 0;
        }
        if (raw.equals(LEGACY_CREATED_OPEN))
        {
            return R.string.group_sys_you_created_open;
        }
        if (raw.equals(LEGACY_CREATED_INVITE_ONLY))
        {
            return R.string.group_sys_you_created_invite_only;
        }
        if (raw.startsWith(LEGACY_PRIVACY_PREFIX))
        {
            final String state = raw.substring(LEGACY_PRIVACY_PREFIX.length()).trim();
            for (final ToxVars.TOX_GROUP_PRIVACY_STATE known : ToxVars.TOX_GROUP_PRIVACY_STATE.values())
            {
                if (state.equals(ToxVars.TOX_GROUP_PRIVACY_STATE.value_str(known.value)))
                {
                    return group_privacy_line_res(known.value);
                }
            }
            return 0;
        }
        final Matcher role = LEGACY_ROLE_LINE.matcher(raw);
        if (role.matches())
        {
            for (final ToxVars.Tox_Group_Mod_Event event : ToxVars.Tox_Group_Mod_Event.values())
            {
                if (role.group(2).equals(ToxVars.Tox_Group_Mod_Event.value_str(event.value)))
                {
                    return group_role_line_res(event.value);
                }
            }
        }
        return 0;
    }

    /** The peer number a role line stored in English names, which is all it kept of the member; -1 for other lines. */
    static long legacy_role_line_peer(@Nullable final String raw)
    {
        if (raw == null)
        {
            return -1;
        }
        final Matcher role = LEGACY_ROLE_LINE.matcher(raw);
        return role.matches() ? Long.parseLong(role.group(1)) : -1;
    }

    @Nullable
    private static String group_line(@StringRes final int words)
    {
        try
        {
            return groupNotifyContext().getString(words);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "group_line:EE:" + e.getMessage());
            return null;
        }
    }

    private static String humanizeExitReason(final Context context, final String reason)
    {
        if (reason == null)
        {
            return "";
        }

        if (reason.contains("TOX_GROUP_EXIT_TYPE_QUIT"))
        {
            return context.getString(R.string.group_sys_exit_quit);
        }
        if (reason.contains("TOX_GROUP_EXIT_TYPE_KICK"))
        {
            return context.getString(R.string.group_sys_exit_kick);
        }
        if (reason.contains("TOX_GROUP_EXIT_TYPE_SYNC_ERROR"))
        {
            return context.getString(R.string.group_sys_exit_sync_error);
        }
        if (reason.contains("TOX_GROUP_EXIT_TYPE_SELF_DISCONNECTED"))
        {
            return context.getString(R.string.group_sys_exit_self_disconnected);
        }

        return reason;
    }

    /** How a member left the group, in the app's words (toxcore's name of the exit for one it has none for). */
    static String group_exit_word(final Context context, final int exit_type)
    {
        return humanizeExitReason(context, ToxVars.Tox_Group_Exit_Type.value_str(exit_type));
    }

    /**
     * KHANDAQ (owner, 30.11.2026): a service line naming one member, stored with the member's key in the group
     * (GroupSystemLine), so that a tap on the name opens the member as a tap on an author does. Without the key the
     * name stays words. The plain line as before if the template of the language cannot be drawn.
     */
    private static String group_member_line(final GroupSystemLine.Kind kind, @Nullable final String peer_pubkey,
                                            final String label, final int exit_type)
    {
        final Context ctx = groupNotifyContext();
        final List<GroupSystemLine.Arg> args = new ArrayList<>(2);
        args.add(GroupSystemLine.Arg.member(peer_pubkey, label));
        if (kind == GroupSystemLine.Kind.LEFT)
        {
            args.add(GroupSystemLine.Arg.exit(exit_type));
        }
        final String stored = GroupSystemLine.compose(GroupSystemLine.words(ctx), kind, args);
        return stored != null ? stored : ctx.getString(kind.words, label, group_exit_word(ctx, exit_type));
    }

    /** The key of a member by the peer number toxcore gives now, for the line it is named in; null for none. */
    @Nullable
    private static String resolveGroupPeerKey(final long group_number, final long peer_id)
    {
        return GroupSystemLine.memberKey(tox_group_peer_get_public_key__wrapper(group_number, peer_id));
    }

    private static String formatGroupPeerJoinedMessage(final long group_number, final long peer_id)
    {
        return group_member_line(GroupSystemLine.Kind.JOINED, resolveGroupPeerKey(group_number, peer_id),
                                 resolveGroupPeerLabel(group_number, peer_id), 0);
    }

    private static String formatGroupPeerLeftMessage(final long group_number, final String group_identifier,
                                                     final long peer_id, final int exit_type,
                                                     final String exit_peer_pubkey)
    {
        // KHANDAQ (QA live, F11): toxcore has dropped the peer by now, so its name is found by the key it had.
        String label = null;
        if (is_valid_group_peer_pubkey(exit_peer_pubkey))
        {
            try
            {
                label = pick_non_hex_group_peer_name(
                        tox_group_peer_get_name__wrapper(group_identifier, exit_peer_pubkey, peer_id), exit_peer_pubkey);
            }
            catch (Exception ignored)
            {
            }
        }
        if (label == null || label.isEmpty() || label.equals("-1"))
        {
            label = resolveGroupPeerLabel(group_number, peer_id);
        }
        // The key toxcore gave with the exit names the member; the peer's number may stand for another one by now,
        // so without that key the name stays words.
        return group_member_line(GroupSystemLine.Kind.LEFT, GroupSystemLine.memberKey(exit_peer_pubkey), label,
                                 exit_type);
    }

    private static String formatGroupPeerRenamedMessage(final long group_number, final long peer_id)
    {
        return group_member_line(GroupSystemLine.Kind.RENAMED, resolveGroupPeerKey(group_number, peer_id),
                                 resolveGroupPeerLabel(group_number, peer_id), 0);
    }

    /**
     * KHANDAQ (docs/GROUP-PHOTO.md rule 37): "%1$s changed the group photo." or "... removed ...", for a change a
     * founder or moderator sent to the group and this device took, or our own (peer_id below 0): a service line of
     * this device alone, shown and hidden with the others.
     */
    static void add_group_photo_line(final String group_identifier, final long group_number, final long peer_id,
                                     final boolean removed)
    {
        try
        {
            final long peer = peer_id >= 0 ? peer_id : MainActivity.tox_group_self_get_peer_id(group_number);
            add_system_message_to_group_chat(group_identifier, group_member_line(
                    removed ? GroupSystemLine.Kind.PHOTO_REMOVED : GroupSystemLine.Kind.PHOTO_CHANGED,
                    resolveGroupPeerKey(group_number, peer), resolveGroupPeerLabel(group_number, peer), 0));
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "add_group_photo_line:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 26): "%1 hid the member list" or "%1 made the member list
     * visible", naming the founder or moderator who changed it, ourselves for our own change ({@code peer_id} below
     * 0). A service line of this device alone, shown and hidden with the others (SET-04).
     */
    static void add_group_hidden_list_line(final String group_identifier, final long group_number, final long peer_id,
                                           final boolean hidden)
    {
        try
        {
            final long peer = peer_id >= 0 ? peer_id : MainActivity.tox_group_self_get_peer_id(group_number);
            add_system_message_to_group_chat(group_identifier, group_member_line(
                    hidden ? GroupSystemLine.Kind.LIST_HIDDEN : GroupSystemLine.Kind.LIST_SHOWN,
                    resolveGroupPeerKey(group_number, peer), resolveGroupPeerLabel(group_number, peer), 0));
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "add_group_hidden_list_line:EE:" + e.getMessage());
        }
    }

    private static String resolveGroupPeerLabel(final long group_number, final long peer_id)
    {
        // KHANDAQ: resolve via PUBKEY (captured from the still-valid peer_id at the callback instant),
        // so a later peer_id reuse can't put the wrong name in a "joined/left/renamed" notice.
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            if (group_identifier != null && peer_pubkey != null && !peer_pubkey.isEmpty())
            {
                final String by_pubkey = tox_group_peer_get_name__wrapper(group_identifier, peer_pubkey, peer_id);
                if (by_pubkey != null && !by_pubkey.isEmpty() && !by_pubkey.equals("-1"))
                {
                    return by_pubkey;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            final String peer_name = tox_group_peer_get_name(group_number, peer_id);
            if (peer_name != null && !peer_name.isEmpty() && !peer_name.equals("-1"))
            {
                return peer_name;
            }
        }
        catch (Exception ignored)
        {
        }

        return groupNotifyContext().getString(R.string.group_sys_peer_number, peer_id);
    }

    private static Context groupNotifyContext()
    {
        if (context_s != null)
        {
            return context_s;
        }
        if (main_activity_s != null)
        {
            return main_activity_s;
        }
        throw new IllegalStateException("group notify context unavailable");
    }

    private static String groupPeerEventKey(final String group_identifier, final long peer_id)
    {
        if (group_identifier == null)
        {
            return ":" + peer_id;
        }
        return group_identifier.toLowerCase() + ":" + peer_id;
    }

    private static void markGroupPeerReconnectNoise(final String group_identifier, final long peer_id)
    {
        group_peer_reconnect_until.put(groupPeerEventKey(group_identifier, peer_id),
                System.currentTimeMillis() + GROUP_RECONNECT_SUPPRESS_MS);
    }

    private static boolean isGroupPeerReconnectSuppressed(final String group_identifier, final long peer_id)
    {
        final Long until = group_peer_reconnect_until.get(groupPeerEventKey(group_identifier, peer_id));
        if (until == null)
        {
            return false;
        }

        if (System.currentTimeMillis() > until)
        {
            group_peer_reconnect_until.remove(groupPeerEventKey(group_identifier, peer_id));
            return false;
        }

        return true;
    }

    private static boolean shouldSuppressReconnectJoin(final String group_identifier, final long peer_id)
    {
        return isGroupPeerReconnectSuppressed(group_identifier, peer_id);
    }

    static void add_system_message_to_group_chat(final String group_identifier, final String system_message)
    {
        add_system_message_to_group_chat(group_identifier, system_message, false);
    }

    /**
     * @param force when true, insert the system message even if the user disabled group system
     *              messages. Used for important, actionable notices (e.g. the UDP-blocked hint).
     */
    static void add_system_message_to_group_chat(final String group_identifier, final String system_message,
                                                 final boolean force)
    {
        // KHANDAQ #202: self-join can fire before the group chat_id is materialized (null identifier),
        // notably during the post-import reconnect burst. group_identifier.toLowerCase() below would NPE
        // in an unwrapped callback and crash the app — guard it.
        if (group_identifier == null)
        {
            return;
        }
        if (!force && !should_show_group_system_messages(group_identifier))
        {
            return;
        }

        if (system_message == null || system_message.isEmpty())
        {
            return;
        }

        GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        m.direction = 0; // msg received
        m.TOX_MESSAGE_TYPE = 0;
        m.read = false;
        m.tox_group_peername = "System";
        m.private_message = 0;
        m.group_identifier = group_identifier.toLowerCase();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.rcvd_timestamp = System.currentTimeMillis();
        m.sent_timestamp = System.currentTimeMillis();
        m.text = system_message;
        m.message_id_tox = "";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;

        if (group_message_list_activity != null)
        {
            if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_identifier.toLowerCase()))
            {
                HelperGroup.insert_into_group_message_db(m, true);
            }
            else
            {
                HelperGroup.insert_into_group_message_db(m, false);
            }
        }
        else
        {
            long new_msg_id = HelperGroup.insert_into_group_message_db(m, false);
        }
    }

    /** True if at least one online, non-relay friend exists that we could ask to invite us. */
    private static boolean has_invitable_online_friend()
    {
        try
        {
            final long[] friends = MainActivity.tox_self_get_friend_list();
            if (friends == null)
            {
                return false;
            }
            for (final long friend_number : friends)
            {
                if (MainActivity.tox_friend_get_connection_status(friend_number) == TOX_CONNECTION_NONE.value)
                {
                    continue;
                }
                final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
                if (pubkey != null && HelperRelay.is_any_relay(pubkey))
                {
                    continue;
                }
                return true;
            }
        }
        catch (Exception ignored)
        {
        }
        return false;
    }

    /**
     * When a PUBLIC group has been stuck CONNECTING with no reachable peers for a long time and we
     * have no online friend to pull us in via the friend-assisted invite path, the local network is
     * almost certainly blocking UDP peer discovery. Insert a one-shot, actionable hint into the group
     * chat so the user knows the workaround (have a member add them as a contact and invite them),
     * instead of staring at "connecting…" forever. Re-arms once the group recovers (peer_count > 1).
     */
    private static void maybe_hint_udp_blocked(final long group_num, @NonNull final String group_identifier)
    {
        if (group_udp_hint_shown.contains(group_identifier))
        {
            return; // already hinted for this group until it recovers
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return; // device is fully offline -> not a group-specific discovery problem; don't mislead
        }
        final Long alone_since = group_alone_since_ms.get(group_identifier);
        final long alone_ms = (alone_since == null) ? -1L : (System.currentTimeMillis() - alone_since);
        if (alone_ms < GROUP_UDP_BLOCKED_HINT_AFTER_MS)
        {
            return;
        }
        if (has_invitable_online_friend())
        {
            // friend-assisted invite can still rescue the join; don't cry wolf. Log once so this
            // decision is observable when debugging "why didn't the hint show".
            if (group_udp_hint_suppress_logged.add(group_identifier))
            {
                HelperGeneric.logI(TAG, "maybe_hint_udp_blocked:suppressed-has-friend id="
                        + group_identifier_short(group_identifier, false) + " alone_ms=" + alone_ms);
            }
            return;
        }
        group_udp_hint_shown.add(group_identifier);
        String hint;
        try
        {
            hint = context_s.getString(R.string.group_udp_blocked_hint);
        }
        catch (Exception e)
        {
            hint = "Can't connect to this group. Your network may be blocking peer discovery " +
                   "(common on mobile data or in some regions). Ask a member to add you as a contact " +
                   "and invite you into the group.";
        }
        add_system_message_to_group_chat(group_identifier, hint, true);
        HelperGeneric.logI(TAG, "maybe_hint_udp_blocked:shown id="
                + group_identifier_short(group_identifier, false) + " gn=" + group_num);
    }

    /** KHANDAQ (task 48, docs/NETWORK.md rule 20): the texts held back now (hold_large_file_notice). */
    static final LargeFileNotices.Holds held_large_file_notices = new LargeFileNotices.Holds(
            line -> HelperGeneric.logI(TAG, "group_message_cb: " + line));

    /**
     * KHANDAQ (task 48, docs/NETWORK.md rule 20): on the tox thread, before its session ends (TrifaToxService, right
     * before tox_thread_tasks.close): each text still held back is released now, while toxcore still has its group.
     */
    static void release_held_large_file_notices()
    {
        final int released = held_large_file_notices.releaseAll();
        if (released > 0)
        {
            HelperGeneric.logI(TAG, "group_message_cb: " + released + " held notices released, the session ends");
        }
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a text that reads like the notice of a file over 200 MiB, whose
     * BEGIN has not come, waits 10 s from when it came, and its notification with it. Then it is hidden when the BEGIN
     * came meanwhile, and otherwise given to the receive path again, which takes it as any text (takeReleased), under
     * the peer number its sender has then (LargeFileNotices.peerAtRelease). KHANDAQ (task 48): once, also when its
     * session ends before the 10 s (release_held_large_file_notices). KHANDAQ (GRP-28): one that came to us alone
     * goes back as one that came to us alone.
     */
    private static void hold_large_file_notice(final long group_number, final long peer_id, final int message_type,
                                               final String message_orig, final long length, final long message_id,
                                               final boolean is_private_message, final String group_id,
                                               final String sender_pubkey, final long came_at_ms)
    {
        final LargeFileNotices.Holds.Hold hold = held_large_file_notices.hold("gn=" + group_number, () -> {
            if (LargeFileNotices.SHARED.release(group_id, sender_pubkey, message_orig, came_at_ms)
                == LargeFileNotices.Fate.HIDE)
            {
                HelperGeneric.logI(TAG, "group_message_cb: held notice of a file we get, not shown gn=" + group_number);
                return;
            }
            final long sender_now = LargeFileNotices.peerAtRelease(
                    sender_pubkey, peer_id, tox_group_peer_get_public_key__wrapper(group_number, peer_id),
                    () -> get_group_peernum_from_peer_pubkey(group_id, sender_pubkey));
            if (sender_now < 0)
            {
                HelperGeneric.logI(TAG, "group_message_cb: held notice of a member who left, not shown gn="
                                        + group_number);
                return;
            }
            LargeFileNotices.SHARED.markReleased(group_number, sender_now, message_id, message_orig);
            android_tox_callback_group_message_cb_method_wrapper(group_number, sender_now, message_type,
                                                                 message_orig, length, message_id,
                                                                 is_private_message);
        });
        final Runnable release = () -> TrifaToxService.tox_thread_tasks.run("ngc_notice_release", hold::release,
                                                                            hold::lost);
        if ((main_handler_s == null) || !main_handler_s.postDelayed(release, LargeFileRules.NOTICE_HOLD_MS))
        {
            release.run();
        }
    }

    static void android_tox_callback_group_message_cb_method_wrapper(long group_number, long peer_id, int a_TOX_MESSAGE_TYPE, String message_orig, long length, long message_id, boolean is_private_message)
    {
        // HelperGeneric.logI(TAG, "android_tox_callback_group_message_cb_method_wrapper:gn=" + group_number + " peerid=" + peer_id +
        //           " message=" + message_orig + " is_private_message=" + is_private_message);

        long res = tox_group_self_get_peer_id(group_number);
        if (res == peer_id)
        {
            // HINT: do not add our own messages, they are already in the DB!
            HelperGeneric.logI(TAG, "group_message_cb:gn=" + group_number + " peerid=" + peer_id + " ignoring own message");
            return;
        }

        // KHANDAQ (#59): the volatile self-peer-id check above misses our OWN message when peer ids
        // have churned (a rejoin reassigns ids) — it then lands as an INCOMING message attributed to
        // "another" peer. Also drop it by the STABLE self pubkey (mirrors the iOS #51 fix).
        final String self_pubkey_for_echo = resolve_group_self_pubkey(group_number);
        final String sender_pubkey_for_echo = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
        if ((self_pubkey_for_echo != null) && (sender_pubkey_for_echo != null) &&
            self_pubkey_for_echo.equalsIgnoreCase(sender_pubkey_for_echo))
        {
            HelperGeneric.logI(TAG, "group_message_cb:gn=" + group_number + " ignoring own message by pubkey");
            return;
        }

        global_last_activity_for_battery_savings_ts = System.currentTimeMillis();
        TrifaToxService.wakeup_tox_thread();

        // TODO: add message ID later --------
        String message_ = "";
        String message_id_ = "";
        message_ = message_orig;
        message_id_ = "";
        // TODO: add message ID later --------

        if (!GroupMessageLayoutHelper.hasNonBlankText(message_))
        {
            HelperGeneric.logI(TAG, "group_message_cb: ignoring empty message from peer " + peer_id);
            return;
        }

        if (!is_private_message)
        {
            message_id_ = fourbytes_of_long_to_hex(message_id);
            check_group_message_sequence_gap(group_number, message_id);
        }

        // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): the text that tells an old member to update Khandaq for a
        // file over 200 MiB is hidden here, where the file comes, and waits 10 s for its BEGIN when that has not come.
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): one that came to us alone too.
        if (LargeFileNotices.looksLikeNotice(message_)
            && !LargeFileNotices.SHARED.takeReleased(group_number, peer_id, message_id, message_))
        {
            final String notice_group_id = tox_group_by_groupnum__wrapper(group_number);
            final long came_at_ms = System.currentTimeMillis();
            final LargeFileNotices.Fate fate = LargeFileNotices.SHARED.textCame(notice_group_id,
                                                                                sender_pubkey_for_echo, message_,
                                                                                came_at_ms);
            if (fate == LargeFileNotices.Fate.HIDE)
            {
                HelperGeneric.logI(TAG, "group_message_cb: notice of a file we get, not shown gn=" + group_number);
                return;
            }
            if (fate == LargeFileNotices.Fate.HOLD)
            {
                hold_large_file_notice(group_number, peer_id, a_TOX_MESSAGE_TYPE, message_orig, length, message_id,
                                       is_private_message, notice_group_id, sender_pubkey_for_echo, came_at_ms);
                return;
            }
        }

        boolean do_notification = true;
        boolean do_badge_update = true;
        String group_id = "-1";
        GroupDB group_temp = null;

        try
        {
            group_id = tox_group_by_groupnum__wrapper(group_number);
            group_temp = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(group_id.toLowerCase()).
                    toList().get(0);
        }
        catch (Exception e)
        {
        }

        if (group_id.compareTo("-1") == 0)
        {
            AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_message_unreadable), true);
            return;
        }

        // KHANDAQ (stage 5): no row for the group (left, deleted, or not written yet) is the same case as a
        // row for another group; it threw a NullPointerException on the Tox thread before.
        if (group_temp == null || group_temp.group_identifier == null
            || group_temp.group_identifier.toLowerCase().compareTo(group_id.toLowerCase()) != 0)
        {
            AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_message_unreadable), true);
            return;
        }

        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor a text of the group that an entry of its
        // moderation keeps out: one that a deletion names, one up to a purge of its author, and any while its author
        // is banned here. Nothing tells of it: not the member's presence, a notification or a receipt.
        if (!is_private_message && !GroupModeration.admitsLive(group_id, sender_pubkey_for_echo,
                                                               GroupModerationRules.WHAT_MESSAGE, message_id_))
        {
            return;
        }

        final String peer_pubkey = HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, peer_id);
        on_group_message_received_from_peer(group_id, group_number, peer_pubkey);

        final boolean self_mentioned = GroupMentionHelper.isSelfMentioned(message_, group_id);
        // KHANDAQ (power, task 10, P1): the tox loop stays at full speed for a while only for a message of a private
        // group, one addressed to us or a reply to ours; any other message of a public group does not hold it.
        if (IteratePacer.groupMessageHolds(MainActivity.tox_group_get_privacy_state(group_number)
                                           != ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value,
                                           is_private_message || self_mentioned,
                                           MessageReplyHelper.repliesTo(message_, self_pubkey_for_echo)))
        {
            PowerSignals.wake(IteratePacer.Wake.GROUP_MESSAGE);
        }

        String group_title = null;
        try
        {
            if (ChatMute.isMutedNow(group_temp.muted_until))
            {
                do_notification = false;
            }
            if (group_notification_silent_peer_get(group_id, peer_pubkey))
            {
                do_notification = false;
            }
            // KHANDAQ (0.2.57, SPEC-community): a mention breaks through the mute of a group, but not of Khandaq
            // Community, where strangers write.
            if (self_mentioned
                && KhandaqCommunity.mentionBreaksMute(group_id, ChatMute.isMutedNow(group_temp.muted_until)))
            {
                do_notification = true;
            }
            group_title = group_display_text(group_temp.name); // docs/NAMES.md §8
        }
        catch (Exception e)
        {
            // e.printStackTrace();
            do_notification = false;
        }
        final String groupname = group_title;




        if (group_message_list_activity != null)
        {
            //HelperGeneric.logI(TAG,
            //      "noti_and_badge:002group:" + group_message_list_activity.get_current_group_id() + ":" + group_id);
            if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id))
            {
                // KHANDAQ (2026-11-20, notification parity): no badge for the chat on screen, but no longer
                // silence either. A message of a contact whose chat is open plays the short message sound and
                // posts nothing (show_msg_notification); a group was quiet altogether. do_notification keeps
                // what the mutes decided above, so a muted group stays quiet.
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): read as it comes only where the screen shows
                // every row of the group; on General or a topic, insert_into_group_message_db reads a row of that
                // place alone (ForumTopicScreens.readOnScreen), and one of another place counts for it.
                if (group_message_list_activity.shows_every_row_of(group_id))
                {
                    do_badge_update = false;
                }
            }
        }

        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3): a member hidden here is kept and heard by
        // nobody, a mention of us included; insert_into_group_message_db keeps the row read and out of the log.
        if (GroupHiddenMembers.isHidden(group_id, peer_pubkey))
        {
            do_notification = false;
        }
        // KHANDAQ (parity GRP-08, section 2): with Only when someone mentions you, a text to the group that does not
        // mention us is counted without a notification or its sound; a message private to us gets through, and the
        // group on screen keeps its message_in (show_msg_notification). KHANDAQ (GRP-16, 12.15): whatever place of it
        // the screen shows: General or a topic counts the rows of the other places, which kept do_badge_update.
        else if (do_badge_update && GroupAttention.switchQuietsNow(
                is_private_message ? GroupAttention.Kind.PRIVATE : GroupAttention.Kind.TEXT, self_mentioned)
                 && !HelperMsgNotification.is_viewing_group_chat(group_id))
        {
            do_notification = false;
        }

        GroupMessage m = new GroupMessage();
        m.is_new = do_badge_update;
        // m.tox_friendnum = friend_number;
        m.tox_group_peer_pubkey = peer_pubkey;
        m.direction = 0; // msg received
        // KHANDAQ (PRF-02): a "/me" line keeps its type, so that a backup carries it (ToxVars.TOX_MESSAGE_TYPE.kept).
        m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.kept(a_TOX_MESSAGE_TYPE);
        m.read = false;
        m.tox_group_peername = null;
        if (is_private_message)
        {
            m.private_message = 1;
        }
        else
        {
            m.private_message = 0;
        }
        m.group_identifier = group_id.toLowerCase();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.rcvd_timestamp = System.currentTimeMillis();
        m.sent_timestamp = System.currentTimeMillis();
        m.text = message_;
        m.message_id_tox = message_id_;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        // HelperGeneric.logI(TAG, "message_id_tox=" + message_id_ + " message_id=" + message_id);

        m.tox_group_peer_role = -1;
        try
        {
            int peer_role_get = tox_group_peer_get_role(group_number, peer_id);
            if (peer_role_get >= 0)
            {
                m.tox_group_peer_role = peer_role_get;
            }

        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            // KHANDAQ (task 48, PWR-03): of the peer toxcore names as the sender of the text, whose key it is: the key was
            // looked up in toxcore's list again, about half of it per text.
            m.tox_group_peername = group_peer_name_to_keep(m.group_identifier, m.tox_group_peer_pubkey, peer_id);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        // KHANDAQ (tester 21.11, 8256/8261): nor a message deleted here that comes again (GroupMessageTombstones).
        if (!is_private_message
            && HelperMessageDelete.isDeletedGroupText(m.group_identifier, m.tox_group_peer_pubkey, m.message_id_tox, m.text))
        {
            HelperGeneric.logI(TAG, "group_message_cb: deleted here, not stored again msg_id=" + m.message_id_tox);
            return;
        }

        // KHANDAQ (#68): drop duplicate incoming group messages BEFORE insert. NGC re-delivers a message
        // (mesh relay + lossless retransmit), firing this LIVE callback many times for the SAME message;
        // only the history-sync path had dedup, so the live path produced ~Nx copies. Match by the stable
        // (group + sender pubkey + tox message id + text) within a recent window.
        // KHANDAQ (K-01, inbox #72): a row found here may be one the history brought before the text came live; its
        // author gets the receipt of a live text all the same (confirm_live_copy_of_kept_text), and a row kept as
        // "Author not confirmed" takes the author's name (name_kept_text_by_live_copy, task #53).
        if (!is_private_message)
        {
            GroupMessage existing_dup = get_last_group_message_in_this_group_within_n_seconds_from_sender_pubkey(
                    m.group_identifier, m.tox_group_peer_pubkey, m.sent_timestamp, m.message_id_tox, 60, m.text);
            if (existing_dup != null)
            {
                HelperGeneric.logI(TAG, "group_message_cb: skip duplicate incoming group message msg_id=" + m.message_id_tox);
                confirm_live_copy_of_kept_text(group_number, peer_id, m, existing_dup);
                name_kept_text_by_live_copy(m, existing_dup);
                return;
            }

            // KHANDAQ (#89): also collapse a copy already stored under a DIFFERENT (mis-attributed) author —
            // e.g. a sync/relay peer delivered this same message first under a wrong pubkey. This LIVE
            // callback carries the authoritative real-time sender, so correct the existing row's attribution
            // and do not insert a second bubble.
            GroupMessage cross_author = find_group_message_by_msgid_and_text(m.group_identifier, m.message_id_tox, m.text);
            if (cross_author != null)
            {
                if ((cross_author.tox_group_peer_pubkey == null)
                        || !cross_author.tox_group_peer_pubkey.equalsIgnoreCase(m.tox_group_peer_pubkey))
                {
                    try
                    {
                        orma.updateGroupMessage().idEq(cross_author.id).
                                tox_group_peer_pubkey(m.tox_group_peer_pubkey).
                                tox_group_peername(m.tox_group_peername).
                                execute();
                        // KHANDAQ (task #53): the row in hand says what the database says now, so that it is named
                        // and redrawn as the live sender's (name_kept_text_by_live_copy).
                        cross_author.tox_group_peer_pubkey = m.tox_group_peer_pubkey;
                        cross_author.tox_group_peername = m.tox_group_peername;
                        HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
                    }
                    catch (Exception ignored)
                    {
                    }
                }
                HelperGeneric.logI(TAG, "group_message_cb: collapse cross-author duplicate msg_id=" + m.message_id_tox);
                confirm_live_copy_of_kept_text(group_number, peer_id, m, cross_author);
                // A row whose key could not be changed keeps another key than the live sender's: it is not named.
                name_kept_text_by_live_copy(m, cross_author);
                return;
            }
        }

        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 4): a text that came after its end is acknowledged and
        // never stored, shown, notified or counted.
        if (!is_private_message && AutoDeleteGroup.refuses(m))
        {
            HelperGeneric.logI(TAG, "group_message_cb: past its auto-delete end, not stored msg_id=" + m.message_id_tox);
            send_ngch_delivery_receipt(group_number, peer_id, message_id_);
            return;
        }

        long new_msg_id;
        if (group_message_list_activity != null)
        {
            if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id.toLowerCase()))
            {
                new_msg_id = HelperGroup.insert_into_group_message_db(m, true);
            }
            else
            {
                new_msg_id = HelperGroup.insert_into_group_message_db(m, false);
            }
        }
        else
        {
            new_msg_id = HelperGroup.insert_into_group_message_db(m, false);
            HelperGeneric.logI(TAG, "group_msg_recv:ts=" + System.currentTimeMillis() + " gn=" + group_number + " peer=" + peer_id
                    + " gid=" + group_identifier_short(group_id, false) + " tox_msg_id=" + message_id
                    + " text_len=" + (message_ != null ? message_.length() : 0)
                    + (message_ != null && message_.length() <= 64 ? " text=" + message_ : ""));
            HelperGeneric.logI(TAG, "group_message_cb:recv gn=" + group_number + " peer=" + peer_id + " gid="
                    + group_identifier_short(group_id, false) + " new_msg_id=" + new_msg_id
                    + " text_len=" + (message_ != null ? message_.length() : 0));
            log_group_mesh_summary_of_text(group_number, group_id);
        }

        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 62): an event of the topics taken is a line of its
        // topic and notifies nothing; one not taken stands in its topic as a text and notifies there.
        if (m.forum_topic_taken)
        {
            do_notification = false;
        }
        // KHANDAQ (GRP-16, rule 67): nor a text of a topic muted here, but for a mention of us, which gets through as
        // through the group's mute (not in Khandaq Community); a part of a whole too, so the whole notifies nothing.
        if (ForumTopicNotify.holdsBack(group_id, m.forum_topic, self_mentioned))
        {
            do_notification = false;
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a text a map of its author waits for is held, its
        // notification with it, until the map makes a whole of it, which notifies once, or gives it back; a private
        // message is no part of a whole. KHANDAQ (GRP-16, rule 61): each in the place it stands in.
        final boolean notifies_now = is_private_message
                                     || GroupWholeReceive.text(group_id, new_msg_id, peer_pubkey, message_,
                                                               do_notification, groupname, m.forum_topic,
                                                               m.sent_timestamp, message_id);
        ensure_group_peer_recorded(group_id, group_number, peer_pubkey, m.tox_group_peername);

        if (!is_private_message && message_id_ != null && message_id_.length() >= 4)
        {
            send_ngch_delivery_receipt(group_number, peer_id, message_id_);
        }

        HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
        HelperFriend.add_all_friends_clear_wrapper(0);

        if (do_notification && notifies_now)
        {
            final String preview = GroupMentionHelper.notificationPreviewText(m.text);
            final String notificationText = GroupMentionHelper.isSelfMentioned(m.text, group_id)
                                            ? context_s.getString(R.string.group_mention_notification_prefix) + preview
                                            : preview;
            // KHANDAQ (0.2.69, group message wakes): the event key a wake for this text carried, or what it says for
            // a text that had to wait, so that the alert a push preview already gave is not given again. A private
            // message wakes nobody.
            final PushPreviewSeen.Event event = is_private_message ? null
                                                : PushPreviewSeen.forGroupText(message_id, peer_pubkey,
                                                                               PushPreviewSender.previewText(m.text),
                                                                               m.text);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): in the notification of its place; a private
            // message in General's, the group's. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): while the hidden members do
            // not read it waits for them, and goes once they read unless its author is hidden then.
            GroupHiddenMembers.notifyUnlessHidden(group_id, peer_pubkey, () -> {
                change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m), groupname,
                                        notificationText, m.sent_timestamp, peer_pubkey, event);
            });
        }
    }

    /**
     * KHANDAQ (K-01, inbox #72, 30.11.2026): a live text whose row this phone keeps already (the dedup of the live path
     * found it). When the history brought that row, its author gets the receipt of a live text now, once in a run
     * (GroupTextReceipts.forLiveCopy), as iOS sends it: the dedup returned before the receipt, so a member who relayed
     * the text before it came live took that receipt away. Nothing is stored, shown or notified again.
     *
     * @param live the live copy as the callback made it: the sender toxcore names, the id, the words
     * @param kept the row the dedup found
     */
    private static void confirm_live_copy_of_kept_text(final long group_number, final long peer_id,
                                                       final GroupMessage live, final GroupMessage kept)
    {
        if (GroupTextReceipts.forLiveCopy(kept, live.group_identifier, live.tox_group_peer_pubkey,
                                          live.message_id_tox))
        {
            HelperGeneric.logI(TAG, "group_message_cb: the live copy of a text the history brought, receipt msg_id="
                                    + live.message_id_tox);
            send_ngch_delivery_receipt(group_number, peer_id, live.message_id_tox);
        }
    }

    /**
     * KHANDAQ (K-01, inbox #72, 30.11.2026, task #53): a live text whose row the history brought without the author's
     * name ("Author not confirmed"): the live copy, from the sender toxcore names, under the row's key, with its id and
     * its very words, proves it (GroupTextReceipts.liveCopyNamesRow), and the row takes the name
     * (attribute_synced_text_row), as the author relaying it or a signature over it gives it, and as the desktop and
     * iOS name it. Before, only those named it, so a row a member relayed before its text came live stayed unnamed for
     * good on Android. Nothing is stored again but the name, and nothing is notified. A key that was ours names nobody
     * (OwnGroupKeys), as on iOS.
     *
     * @param live the live copy as the callback made it: the sender toxcore names, the id, the words
     * @param kept the row the dedup found, with the key the database keeps for it now
     */
    private static void name_kept_text_by_live_copy(final GroupMessage live, final GroupMessage kept)
    {
        if (GroupTextReceipts.liveCopyNamesRow(kept, live.tox_group_peer_pubkey, live.message_id_tox, live.text,
                                               OwnGroupKeys.isOwnKey(live.group_identifier,
                                                                     live.tox_group_peer_pubkey)))
        {
            HelperGeneric.logI(TAG, "group_message_cb: the live copy names a text the history kept unnamed, msg_id="
                                    + live.message_id_tox);
            attribute_synced_text_row(kept);
        }
    }

    static GroupMessage get_last_group_message_in_this_group_within_n_seconds_from_sender_pubkey(
            String group_identifier, String sender_pubkey, long sent_timestamp, String message_id_tox,
            long time_delta_ms, final String message_text)
    {
        try
        {
            if ((message_id_tox == null) || (message_id_tox.length() < 8))
            {
                return null;
            }

            GroupMessage gm = (GroupMessage) orma.selectFromGroupMessage().
                    group_identifierWithIdEq(group_identifier.toLowerCase()).
                    tox_group_peer_pubkeyWithIdEq(sender_pubkey.toUpperCase()).
                    message_id_toxEq(message_id_tox.toLowerCase()).
                    sent_timestampGt(sent_timestamp - (time_delta_ms * 1000)).
                    textEq(message_text).
                    limit(1).
                    toList().
                    get(0);

            return gm;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (01.12.2026): whether the group keeps a public text of the author under this message id, sent after
     * {@code since_ms}, that a copy relayed from the history adds nothing to: one shown as theirs (it came live, or
     * their own copy or a signature proved it) or one they edited. The dedup by words misses it once an edit changed
     * the words kept: its old words would come back beside the edit as a second row. A row named by nobody
     * (TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED) and never edited does not count: K-01 keeps the words relayed under one
     * id apart until the author proves some.
     */
    static boolean group_text_held_under_id(final String group_identifier, final String author_pubkey,
                                            final String message_id_tox, final long since_ms)
    {
        try
        {
            if ((group_identifier == null) || (author_pubkey == null) || (message_id_tox == null)
                || (message_id_tox.length() < 8))
            {
                return false;
            }
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierWithIdEq(group_identifier.toLowerCase()).
                    tox_group_peer_pubkeyWithIdEq(author_pubkey.toUpperCase()).
                    message_id_toxEq(message_id_tox.toLowerCase()).
                    sent_timestampGt(since_ms).
                    toList();
            for (final GroupMessage row : rows)
            {
                if ((row.private_message == 0) && (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                    && (row.edited || (row.TRIFA_SYNC_TYPE
                                       != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)))
                {
                    return true;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "group_text_held_under_id:EE:" + e.getMessage());
        }
        return false;
    }

    // KHANDAQ (#89): find ANY peer's copy of this exact message, regardless of which peer it is attributed
    // to, keyed on the STABLE per-message id (a sender-generated random_u32 that is identical across every
    // copy/relay/sync of one logical message) + exact text. The sender-keyed dedup above cannot collapse a
    // copy whose author pubkey differs — which is exactly what happens when a relaying/sync peer re-broadcast
    // someone's message under a stale/wrong pubkey (NGC peer-id churn), producing a second bubble shown as a
    // DIFFERENT participant. message_id + exact text avoids merging two distinct people sending the same
    // short text (their ids differ); a 32-bit-id AND identical-text collision between distinct messages is
    // negligible.
    static GroupMessage find_group_message_by_msgid_and_text(
            String group_identifier, String message_id_tox, final String message_text)
    {
        try
        {
            if ((message_id_tox == null) || (message_id_tox.length() < 8) || (group_identifier == null))
            {
                return null;
            }

            return (GroupMessage) orma.selectFromGroupMessage().
                    group_identifierWithIdEq(group_identifier.toLowerCase()).
                    message_id_toxEq(message_id_tox.toLowerCase()).
                    textEq(message_text).
                    limit(1).
                    toList().
                    get(0);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (29.11.2026, P0): whether {@code row} is a private message of the group from {@code author_pubkey} with these
     * very words. The author of a row is {@code tox_group_peer_pubkey}: the member for one that came, our key in the group for
     * ours. The keys are matched whatever their case.
     */
    static boolean is_private_twin(final GroupMessage row, final String author_pubkey, final String message_text)
    {
        return (row != null) && (row.private_message != 0) && (author_pubkey != null) && (!author_pubkey.isEmpty())
               && author_pubkey.equalsIgnoreCase(row.tox_group_peer_pubkey) && (message_text != null)
               && message_text.equals(row.text);
    }

    /** Whether the group keeps a private message of {@code author_pubkey} with these very words (is_private_twin). */
    static boolean has_private_group_message_by_author_and_text(final String group_identifier, final String author_pubkey,
                                                               final String message_text)
    {
        if ((group_identifier == null) || (author_pubkey == null) || (author_pubkey.isEmpty()) || (message_text == null))
        {
            return false;
        }
        try
        {
            // KHANDAQ (task 48, PWR-03): through the index of private messages (GroupMessage.group_identifierWithPrivateEq),
            // not every row of the group, at each row of the history.
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierWithPrivateEq(group_identifier.toLowerCase(Locale.ROOT)).
                    private_messageEq(1).
                    textEq(message_text).
                    toList();
            for (final GroupMessage row : rows)
            {
                if (is_private_twin(row, author_pubkey, message_text))
                {
                    return true;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "has_private_group_message_by_author_and_text:" + e.getMessage());
        }
        return false;
    }

    /**
     * KHANDAQ (inbox #65, 29.11.2026; iOS #342): a text the history brought without its author's name
     * (TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED: nobody proved it, or it was relayed for an author whose key went stale)
     * takes the name once a copy that proves it comes: the author's own copy or one a signature covers
     * (NgcHistoryDowngradePolicy.provesAuthor, NgcSignedHistory.handleIncomingSignedText). Stored and redrawn; the
     * row stays the one row of the message. Any other row is left as it is.
     *
     * @return whether the row took the name
     */
    static boolean attribute_synced_text_row(final GroupMessage row)
    {
        if ((row == null) || (row.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value)
            || (row.TRIFA_SYNC_TYPE != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value))
        {
            return false;
        }
        try
        {
            orma.updateGroupMessage().idEq(row.id).
                    TRIFA_SYNC_TYPE(TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value).
                    execute();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "attribute_synced_text_row:EE:" + e.getMessage());
            return false;
        }
        row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        HelperGeneric.logI(TAG, "attribute_synced_text_row: proved by its author, msgid=" + row.message_id_tox);
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9): a row of the history that names its author now: its
        // event is read again, and taken when its author is a manager online.
        ForumTopics.onRowNamed(row);
        update_group_message_in_list(row);
        HelperFriend.refresh_chat_list_group_row_wrapper(row.group_identifier);
        return true;
    }

    /**
     * The rows of this text of this author that the history brought without the name (attribute_synced_text_row),
     * each attributed now: a signature over the text proved it (NgcSignedHistory.handleIncomingSignedText). By the
     * message id and the exact text, not the time: a row a member relayed carries the time that member received it,
     * the signature the time its author sent it.
     *
     * @return how many rows took the name
     */
    static int attribute_synced_text_rows(final String group_identifier, final String author_pubkey,
                                          final String message_id_tox, final String message_text)
    {
        if ((group_identifier == null) || (author_pubkey == null) || (message_id_tox == null)
            || (message_text == null))
        {
            return 0;
        }
        int attributed = 0;
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierWithIdEq(group_identifier.toLowerCase(Locale.ROOT)).
                    tox_group_peer_pubkeyWithIdEq(author_pubkey.toUpperCase(Locale.ROOT)).
                    message_id_toxEq(message_id_tox.toLowerCase(Locale.ROOT)).
                    textEq(message_text).
                    TRIFA_SYNC_TYPEWithIdEq(TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value).
                    toList();
            for (final GroupMessage row : rows)
            {
                if (attribute_synced_text_row(row))
                {
                    attributed++;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "attribute_synced_text_rows:EE:" + e.getMessage());
        }
        return attributed;
    }

    /** KHANDAQ (inbox #74): our key in the group now, among the keys we have had in it (OwnGroupKeys). */
    static void note_own_group_key(final long group_num, final String group_identifier)
    {
        try
        {
            OwnGroupKeys.noteLater(group_identifier, resolve_group_self_pubkey(group_num));
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "note_own_group_key:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #74): a text toxcore took, with the id it gave it: into the ledger of what we sent, as its bytes
     * went (a part of a long text, a reply header and the mentions included), with our key in the group now. On the
     * ledger's own thread (OwnSentLedger.later): the send waits for no database.
     */
    static void note_own_group_text_sent(final String group_identifier, final long group_num, final String message,
                                         final long message_id)
    {
        try
        {
            final String self_pubkey = resolve_group_self_pubkey(group_num);
            if (self_pubkey == null)
            {
                return;
            }
            OwnGroupKeys.noteLater(group_identifier, self_pubkey);
            OwnSentLedger.recordLater(group_identifier, fourbytes_of_long_to_hex(message_id), self_pubkey,
                                      message.getBytes(StandardCharsets.UTF_8), System.currentTimeMillis() / 1000L);
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "note_own_group_text_sent:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #74): a text relayed to us (by the history sync or the relay) under one of the keys we had in the
     * group before the one we have now (OwnGroupKeys). It is one of our own old texts, which the members hand back after
     * a leave and a rejoin, or words anybody put our old key on, since every member saw it. The ledger of what we sent
     * tells which (OwnSentLedger.classify):
     * <ul>
     * <li>ours: shown as ours, once, with the time we sent it, as sent and read, without a notification
     * (take_own_relayed_text);</li>
     * <li>nobody's: kept as a row the history brought without proof of its author is (K-01, inbox #65), never ours and
     * never a member's, with no notification.</li>
     * </ul>
     * Neither goes out again, confirms a row, steers the gap detection or gets a receipt.
     *
     * @return whether the text was taken care of here; false for a text of any other key, which goes on as before
     */
    static boolean take_relayed_text_of_own_previous_key(final String group_identifier, final long group_num,
                                                        final String syncer_pubkey, final String author_pubkey,
                                                        final String message_id_tox, final String text,
                                                        final byte[] text_utf8, final long relayed_sent_ms,
                                                        final String peer_name, final int sync_type)
    {
        // A member's text, which nearly every one is, costs a look into the keys this run read, nothing more.
        if (!OwnGroupKeys.isOwnKey(group_identifier, author_pubkey))
        {
            return false;
        }
        final boolean previous_own_key = OwnGroupKeys.isPreviousKey(group_identifier,
                                                                    resolve_group_self_pubkey(group_num),
                                                                    author_pubkey);
        final OwnSentLedger.Entry entry = previous_own_key ? OwnSentLedger.lookup(group_identifier, message_id_tox)
                                                           : null;
        final OwnSentLedger.Verdict verdict = OwnSentLedger.classify(true, previous_own_key, entry, group_identifier,
                                                                     message_id_tox, author_pubkey, text_utf8);
        if (verdict == OwnSentLedger.Verdict.NOT_OURS)
        {
            return false;
        }
        if (verdict == OwnSentLedger.Verdict.OURS)
        {
            take_own_relayed_text(group_identifier, author_pubkey, text, entry, sync_type);
            return true;
        }
        HelperGeneric.logI(TAG, "relayed text under a key we had in the group, not in the ledger of what we sent: "
                + "kept without its author, msgid=" + message_id_tox);
        group_message_add_from_sync(group_identifier, syncer_pubkey, -1, author_pubkey, TRIFA_MSG_TYPE_TEXT.value, text,
                                    text.length(), relayed_sent_ms, message_id_tox,
                                    TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value,
                                    peer_name);
        return true;
    }

    /**
     * KHANDAQ (inbox #74, spec B2): one of our old texts, as the ledger proves it. One row of ours: the time the ledger
     * has, sent, read, nothing to notify and nothing to send again; not served by us either (was_synced,
     * NgcHistoryServePolicy), the members who handed it over have it. The copy this phone kept is that row already; a
     * copy kept as a member's before this build knew our old keys becomes ours where it is.
     */
    private static void take_own_relayed_text(final String group_identifier, final String author_pubkey,
                                              final String text, final OwnSentLedger.Entry entry, final int sync_type)
    {
        final String gid = group_identifier.toLowerCase(Locale.ROOT);
        if (HelperMessageDelete.isDeletedGroupText(gid, author_pubkey, entry.messageId, text))
        {
            HelperGeneric.logI(TAG, "take_own_relayed_text: deleted here, not stored again msg_id=" + entry.messageId);
            return;
        }
        final long sent_ms = entry.sentSeconds * 1000L;
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 34 and 36): nor one that an entry of the group's moderation
        // keeps out, at the time we wrote for it.
        if (!GroupModeration.admitsHistory(gid, author_pubkey, GroupModerationRules.WHAT_MESSAGE, entry.messageId,
                                           sent_ms))
        {
            return;
        }
        GroupMessage member_copy = null;
        for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierWithIdEq(gid).
                message_id_toxEq(entry.messageId).toList())
        {
            if (row == null)
            {
                continue;
            }
            if (row.direction == 1)
            {
                return;
            }
            if ((member_copy == null) && (row.private_message == 0)
                && author_pubkey.equalsIgnoreCase(row.tox_group_peer_pubkey) && text.equals(row.text))
            {
                member_copy = row;
            }
        }

        if (member_copy != null)
        {
            orma.updateGroupMessage().idEq(member_copy.id).direction(1).read(true).is_new(false).
                    sent_timestamp(sent_ms).rcvd_timestamp(sent_ms).TRIFA_SYNC_TYPE(sync_type).
                    sync_confirmations(0).execute();
            HelperGeneric.logI(TAG, "take_own_relayed_text: a copy kept as a member's is ours msg_id=" + entry.messageId);
            final List<GroupMessage> updated = orma.selectFromGroupMessage().idEq(member_copy.id).toList();
            if ((updated != null) && !updated.isEmpty())
            {
                update_group_message_in_list(updated.get(0));
            }
            HelperFriend.refresh_chat_list_group_row_wrapper(gid);
            return;
        }

        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = author_pubkey.trim().toUpperCase(Locale.ROOT);
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.tox_group_peername = null;
        m.private_message = 0;
        m.group_identifier = gid;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent_ms;
        m.rcvd_timestamp = sent_ms;
        m.text = text;
        m.message_id_tox = entry.messageId;
        m.was_synced = true;
        m.TRIFA_SYNC_TYPE = sync_type;
        insert_into_group_message_db(m, false);
        HelperGeneric.logI(TAG, "take_own_relayed_text: ours, as the ledger has it msg_id=" + entry.messageId);
        HelperFriend.refresh_chat_list_group_row_wrapper(gid);
    }

    /**
     * KHANDAQ (K-01, inbox #72, 30.11.2026): returns whether the text was stored now as a row of its own, which alone
     * may get a delivery receipt (GroupTextReceipts.forHistoryCopy): a copy kept already, deleted here, dropped or past
     * the budget is none.
     */
    /**
     * KHANDAQ (inbox #137): with {@code new_member_row}, a row of a new member's session (docs/DESIGN-history-new-
     * members.md, rules 29 and 30): stored read, with no notification and no unread mark, and bounded by the session,
     * not by the budget of the run.
     */
    static boolean group_message_add_from_sync(final String group_identifier, final String syncer_pubkey,
                                               long peer_number2, String peer_pubkey, int a_TOX_MESSAGE_TYPE,
                                               String message, long length, long sent_timestamp_in_ms,
                                               String message_id, int sync_type, final String peer_name,
                                               final boolean new_member_row)
    {
        // HelperGeneric.logI(TAG,
        //       "group_message_add_from_sync:cf_num=" + group_identifier + " pnum=" + peer_number2 + " msg=" + message);

        if (!GroupMessageLayoutHelper.hasNonBlankText(message))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: ignoring empty message");
            return false;
        }

        // KHANDAQ (tester 21.11, 8256/8261): a message deleted here stays deleted when a member serves it again (the
        // history of the group's members and the relay's both come here).
        if (HelperMessageDelete.isDeletedGroupText(group_identifier, peer_pubkey, message_id, message))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: deleted here, not stored again msg_id=" + message_id);
            return false;
        }

        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor one that an entry of the group's moderation keeps
        // out, at the time its author's app wrote for it, whichever way of the history brought it.
        if (!GroupModeration.admitsHistory(group_identifier, peer_pubkey, GroupModerationRules.WHAT_MESSAGE,
                                           message_id, sent_timestamp_in_ms))
        {
            return false;
        }

        // KHANDAQ (inbox #74): the relay's copy of a text under a key we had in the group before the one we have now,
        // as the group's own path asks it (handle_incoming_sync_group_message). What it keeps as nobody's comes back
        // here as such.
        if ((sync_type != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
            && OwnGroupKeys.isOwnKey(group_identifier, peer_pubkey)
            && take_relayed_text_of_own_previous_key(group_identifier, tox_group_by_groupid__wrapper(group_identifier),
                                                     syncer_pubkey, peer_pubkey, message_id, message,
                                                     message.getBytes(StandardCharsets.UTF_8), sent_timestamp_in_ms,
                                                     peer_name, sync_type))
        {
            return false;
        }

        // KHANDAQ (#89): if we already have this exact message (stable msg id + text) from ANY peer — e.g.
        // the live broadcast already delivered it from the real author — do NOT insert a synced copy. A
        // relaying peer can embed a wrong/stale author pubkey (NGC peer-id churn), which the sender-keyed
        // dedup below cannot collapse, producing a second bubble attributed to a DIFFERENT participant.
        if (find_group_message_by_msgid_and_text(group_identifier, message_id, message) != null)
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: skip cross-peer duplicate msg_id=" + message_id);
            return false;
        }

        // KHANDAQ (29.11.2026, P0): a private message of this author with these very words is that private message,
        // served back as history by a client that lost its private mark; never a new message of the group. Stored, its
        // Reply quoted the private words into the group. The private row keeps no message id ("") for the dedup above.
        if (has_private_group_message_by_author_and_text(group_identifier, peer_pubkey, message))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: a private message served as history, not stored");
            return false;
        }

        long group_num_ = tox_group_by_groupid__wrapper(group_identifier);
        // KHANDAQ (0.2.57): a record that names our own key in the group is dropped on every path that brings history
        // here, the relay's (TRIFA_SYNC_TYPE_TOXPROXY) too, which comes without the key check of the group's own path.
        if (NgcHistoryDowngradePolicy.claimsOwnKey(
                (group_num_ >= 0) ? tox_group_self_get_public_key__wrapper(group_num_) : null, peer_pubkey))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: dropping a record that names our own key");
            return false;
        }
        int res = -1;
        if (peer_number2 == -1)
        {
            res = -1;
        }
        else
        {
            final long my_peer_num = tox_group_self_get_peer_id(group_num_);
            if (my_peer_num == peer_number2)
            {
                res = 1;
            }
            else
            {
                res = 0;
            }
        }

        if (res == 1)
        {
            // HINT: do not add our own messages, they are already in the DB!
            // HelperGeneric.logI(TAG, "conference_message_add_from_sync:own peer");
            return false;
        }

        boolean do_notification = true;
        boolean do_badge_update = true;
        GroupDB group_temp = null;

        try
        {
            // TODO: cache me!!
            group_temp = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(group_identifier).get(0);
        }
        catch (Exception e)
        {
        }

        if (group_temp == null)
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync:cf_num=" + group_identifier + " pnum=" + peer_number2 + " msg=" +
                       message + " we dont have the group anymore????");
            return false;
        }

        // KHANDAQ (audit2 #1, storage half): history sync had no bound of its own — a peer could keep
        // offering "history" indefinitely and every accepted record became a permanent DB row plus a
        // notification. Budget it per group. Live traffic never passes through here, so a busy group is
        // unaffected; only what arrives claiming to be OLD is capped.
        final NgcHistorySyncBudget.State sync_budget = seeded_history_sync_budget(group_identifier);
        final int synced_text_bytes = message.getBytes(StandardCharsets.UTF_8).length;
        if (!new_member_row && !NgcHistorySyncBudget.fits(sync_budget, synced_text_bytes))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: history budget exhausted for group, dropping synced msg");
            return false;
        }

        String group_title = null;
        try
        {
            if (ChatMute.isMutedNow(group_temp.muted_until))
            {
                do_notification = false;
            }
            if (group_notification_silent_peer_get(group_identifier, peer_pubkey))
            {
                do_notification = false;
            }
            group_title = group_display_text(group_temp.name); // docs/NAMES.md §8
        }
        catch (Exception e)
        {
        }
        final String groupname = group_title;

        if (group_message_list_activity != null)
        {
            // HelperGeneric.logI(TAG, "conference_message_add_from_sync:noti_and_badge:002conf:" +
            //            conference_message_list_activity.get_current_conf_id() + ":" + conf_id);

            if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_identifier))
            {
                // HelperGeneric.logI(TAG, "noti_and_badge:003:");
                // no notifcation and no badge update
                do_notification = false;
                // KHANDAQ (GRP-16): no badge only where the screen shows every row of the group (as for a text).
                if (group_message_list_activity.shows_every_row_of(group_identifier))
                {
                    do_badge_update = false;
                }
            }
        }

        if (new_member_row)
        {
            do_notification = false;
            do_badge_update = false;
        }

        // KHANDAQ (parity GRP-09 and GRP-08, docs/DESIGN-group-mentions-hidden.md): a row of a member hidden here is
        // kept and heard by nobody; with Only when someone mentions you a row that does not mention us is not either
        // (section 2, rule 7). The mention is asked only when it can still matter.
        if (GroupHiddenMembers.isHidden(group_identifier, peer_pubkey))
        {
            do_notification = false;
        }
        else if (do_notification && GroupAttention.mentionsOnly
                 && GroupAttention.switchQuietsNow(GroupAttention.Kind.TEXT,
                                                   GroupMentionHelper.isSelfMentioned(message, group_identifier)))
        {
            do_notification = false;
        }

        GroupMessage m = new GroupMessage();
        m.is_new = do_badge_update;
        m.tox_group_peer_pubkey = peer_pubkey;
        m.direction = 0; // msg received
        m.TOX_MESSAGE_TYPE = 0;
        m.read = new_member_row;
        m.tox_group_peername = peer_name;
        m.group_identifier = group_identifier.toLowerCase(Locale.ROOT);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent_timestamp_in_ms;
        m.rcvd_timestamp = System.currentTimeMillis();
        m.text = message;
        m.message_id_tox = message_id;
        m.was_synced = true;
        m.TRIFA_SYNC_TYPE = sync_type;
        HelperGeneric.logI(TAG, "add TRIFA_SYNC_TYPE=" + sync_type + " syncer_pubkey_01:" + syncer_pubkey);
        m.tox_group_peer_pubkey_syncer_01 = syncer_pubkey;
        m.tox_group_peer_pubkey_syncer_01_sent_timestamp = sent_timestamp_in_ms;

        m.tox_group_peer_role = -1;
        try
        {
            // KHANDAQ (task 48, PWR-03): of the author among the peers toxcore lists (group_peer_number_listed), not by
            // a walk over the list; none for an author it does not list, as before.
            int peer_role_get = tox_group_peer_get_role(group_num_, group_peer_number_listed(group_num_, peer_pubkey));
            if (peer_role_get >= 0)
            {
                m.tox_group_peer_role = peer_role_get;
            }

        }
        catch (Exception e)
        {
            e.printStackTrace();
        }


        if (m.tox_group_peername == null)
        {
            try
            {
                m.tox_group_peername = group_peer_name_to_keep(m.group_identifier, m.tox_group_peer_pubkey, -1L);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }

        final long new_msg_id;
        if (group_message_list_activity != null)
        {
            if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_identifier))
            {
                new_msg_id = insert_into_group_message_db(m, true);
            }
            else
            {
                new_msg_id = insert_into_group_message_db(m, false);
            }
        }
        else
        {
            new_msg_id = insert_into_group_message_db(m, false);
            // HelperGeneric.logI(TAG, "conference_message_add_from_sync:new_msg_id=" + new_msg_id);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 2; the audit of MSG-34, 2m): a row that was not stored
        // (a member's text that came after its end, one deleted here) is not booked and notifies nothing.
        if (new_msg_id == -1)
        {
            return false;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 62): nor an event of the topics taken, a line of its
        // topic; asked before the rate limit below, so that it spends none of it.
        if (m.forum_topic_taken)
        {
            do_notification = false;
        }
        // KHANDAQ (GRP-16, rule 67): nor a text of a topic muted here, as the group's mute holds back the history's (no
        // mention gets through here, as through neither); before the rate limit too.
        if (ForumTopicNotify.holdsBack(group_identifier, m.forum_topic, false))
        {
            do_notification = false;
        }

        // KHANDAQ (audit F-6): nothing in a sync packet is signed, so the author pubkey and the peer name
        // in it are whatever the syncing peer chose to put there. They may drive THIS row's display value
        // (above), but they must not create rows in the persistent peer table — that would let one peer
        // invent group members, and (for a row whose peer_name is still empty) put a name of its choosing
        // on one. So only record a peer that toxcore currently lists in the group, and let
        // ensure_group_peer_recorded resolve the name itself instead of taking the one off the wire.
        // Peers not in the peer list stay unrecorded: the message row keeps its own tox_group_peername,
        // which the list holders already fall back to when name resolution only yields a short hex id.
        if (peer_number2 >= 0)
        {
            ensure_group_peer_recorded(group_identifier, group_num_, peer_pubkey, null);
        }

        // KHANDAQ (audit2 #1): the row is stored, so book it against the per-group budget.
        if (!new_member_row)
        {
            NgcHistorySyncBudget.recordAccepted(sync_budget, synced_text_bytes);
        }

        HelperFriend.refresh_chat_list_group_row_wrapper(group_identifier);
        HelperFriend.add_all_friends_clear_wrapper(0);

        // KHANDAQ (0.2.65): the backlog of a reconnect does not notify, only a row about as fresh as a live
        // message does. The row is stored and counted unread either way. Asked before the rate limit below, so
        // the backlog does not spend the budget of what is fresh.
        if (do_notification
            && !NgcHistoryDowngradePolicy.isRecentEnoughToNotify(m.sent_timestamp, System.currentTimeMillis()))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: old row from history, storing without a notification");
            do_notification = false;
        }

        // KHANDAQ (audit2 #1, notification half): rate-limited rather than suppressed. A fresh row from
        // history still deserves to notify; it just must not be able to notify a hundred times. Rows past
        // the limit are still stored and still update the unread badge (do_badge_update above is
        // untouched) — only the notification is dropped.
        if (do_notification && !NgcHistorySyncBudget.allowNotification(sync_budget, System.currentTimeMillis()))
        {
            HelperGeneric.logI(TAG, "group_message_add_from_sync: notification rate limit hit, storing silently");
            do_notification = false;
        }

        // KHANDAQ (audit 2026-08-21, K-01) — the half of DESIGN §4.5 that was never implemented:
        // "anything not VERIFIED ... is excluded from notification". A synced row used to raise a
        // heads-up naming its claimed author with nothing having authenticated that claim, so a
        // forged record could interrupt someone under another member's name.
        //
        // Narrower than blanket suppression, because during the transition most authors still run
        // non-signing builds and every one of their genuine messages is unverified: notify when a
        // signature proves authorship, or when the peer that sent us the row IS the claimed author —
        // in which case toxcore authenticated the attribution, the same guarantee a live message has.
        // A third party's unverified claim about someone else is still stored and still displayed,
        // carrying the existing "sender not verified" marker; it just does not get to interrupt.
        if (do_notification)
        {
            final boolean syncer_is_author = syncer_pubkey != null
                                             && syncer_pubkey.equalsIgnoreCase(peer_pubkey);
            if (!NgcHistoryDowngradePolicy.allowsNotification(NgcSignedHistory.isAuthorVerified(m),
                                                              syncer_is_author))
            {
                HelperGeneric.logI(TAG, "group_message_add_from_sync: unverified relayed attribution, "
                        + "storing without a notification");
                do_notification = false;
            }
        }

        if (do_notification)
        {
            // KHANDAQ (0.2.69, group message wakes): a contact a wake brought online often gets the text by history
            // sync while it is still fresh enough to notify (above): the push preview already alerted for it.
            // KHANDAQ (GRP-16, rule 61): in the notification of its place. KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): as
            // the live one, it waits for the hidden members while they do not read.
            GroupHiddenMembers.notifyUnlessHidden(group_identifier, peer_pubkey, () -> {
                change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m), groupname,
                                        m.text, m.sent_timestamp, m.tox_group_peer_pubkey,
                                        PushPreviewSeen.forGroupText(m.message_id_tox, m.tox_group_peer_pubkey,
                                                                     PushPreviewSender.previewText(m.text), m.text));
            });
        }
        return new_msg_id != -1;
    }

    /** A row history sync brought, as every caller but a new member's session stores it. */
    static boolean group_message_add_from_sync(final String group_identifier, final String syncer_pubkey,
                                               long peer_number2, String peer_pubkey, int a_TOX_MESSAGE_TYPE,
                                               String message, long length, long sent_timestamp_in_ms,
                                               String message_id, int sync_type, final String peer_name)
    {
        return group_message_add_from_sync(group_identifier, syncer_pubkey, peer_number2, peer_pubkey,
                                           a_TOX_MESSAGE_TYPE, message, length, sent_timestamp_in_ms, message_id,
                                           sync_type, peer_name, false);
    }

    static void send_group_image(final GroupMessage g)
    {
        // @formatter:off
        /*
           40000 max bytes length for custom lossless NGC packets.
           37000 max bytes length for file and header, to leave some space for offline message syncing.

        | what      | Length in bytes| Contents                                           |
        |------     |--------        |------------------                                  |
        | magic     |       6        |  0x667788113435                                    |
        | version   |       1        |  0x01                                              |
        | pkt id    |       1        |  0x11                                              |
        | msg id    |      32        | *uint8_t  to uniquely identify the message         |
        | create ts |       4        |  uint32_t unixtimestamp in UTC of local wall clock |
        | filename  |     255        |  len TOX_MAX_FILENAME_LENGTH                       |
        |           |                |      data first, then pad with NULL bytes          |
        | data      |[1, 36701]      |  bytes of file data, zero length files not allowed!|


        header size: 299 bytes
        data   size: 1 - 36701 bytes
         */
        // @formatter:on

        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 30.12.2026): our file of one packet
        // goes to the group, as rule 7 does not decide for it as this attempt begins (NgcGroupFileTransfer
        // .sendGroupFileSmall): kept in this run for its caption (OutgoingAttachmentQueue.keepRule7Decision).
        OutgoingAttachmentQueue.keepRule7Decision(g.group_identifier, g.msg_id_hash, false);

        final long header = 6 + 1 + 1 + 32 + 4 + 255;
        long data_length = header + g.filesize;

        if ((data_length > TOX_MAX_NGC_FILE_AND_HEADER_SIZE) || (data_length < (header + 1)))
        {
            HelperGeneric.logI(TAG, "send_group_image: data length has wrong size: " + data_length);
            // KHANDAQ (0.2.56): said on its row too, which otherwise kept it as a file still to send.
            mark_ngc_file_transfer_failed(g.group_identifier, g.msg_id_hash);
            AirComposerNotice.say(context_s.getString(R.string.group_file_send_failed), true);
            return;
        }

        ByteBuffer data_buf = ByteBuffer.allocateDirect((int)data_length);

        data_buf.rewind();
        //
        data_buf.put((byte)0x66);
        data_buf.put((byte)0x77);
        data_buf.put((byte)0x88);
        data_buf.put((byte)0x11);
        data_buf.put((byte)0x34);
        data_buf.put((byte)0x35);
        //
        data_buf.put((byte)0x01);
        //
        data_buf.put((byte)0x11);
        //
        try
        {
            data_buf.put(HelperGeneric.hex_to_bytes(g.msg_id_hash), 0, 32);
        }
        catch(Exception e)
        {
            for(int jj=0;jj<32;jj++)
            {
                data_buf.put((byte)0x0);
            }
        }
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): created, when its row says it was sent, big-endian.
        data_buf.putInt((int) LargeFileRules.createdOf(g.sent_timestamp));
        //
        byte[] fn = "image.jpg".getBytes(StandardCharsets.UTF_8);
        try
        {
            if (g.file_name.getBytes(StandardCharsets.UTF_8).length <= 255)
            {
                fn = g.file_name.getBytes(StandardCharsets.UTF_8);
            }
        }
        catch(Exception ignored)
        {
        }
        data_buf.put(fn);
        for (int k=0;k<(255 - fn.length);k++)
        {
            // fill with null bytes up to 255 for the filename
            data_buf.put((byte) 0x0);
        }




        // -- now fill the data from file --
        java.io.File img_file = new java.io.File(g.filename_fullpath);




        long length_sum = 0;
        java.io.FileInputStream is = null;
        try
        {
            is = new java.io.FileInputStream(img_file);
            byte[] buffer = new byte[1024];
            int length;

            while ((length = is.read(buffer)) > 0)
            {
                data_buf.put(buffer, 0, length);
                length_sum = length_sum + length;
                HelperGeneric.logI(TAG,"put " + length + " bytes into buffer");
            }
        }
        catch(Exception e)
        {
        }
        finally
        {
            try
            {
                is.close();
            }
            catch(Exception e2)
            {
            }
        }
        HelperGeneric.logI(TAG,"put " + length_sum + " bytes TOTAL into buffer, and should match " + g.filesize);
        // -- now fill the data from file --

        if (length_sum < 1 || length_sum != g.filesize)
        {
            HelperGeneric.logI(TAG, "send_group_image: file read mismatch len=" + length_sum + " expected=" + g.filesize);
            mark_ngc_file_transfer_failed(g.group_identifier, g.msg_id_hash);
            AirComposerNotice.say(context_s.getString(R.string.group_file_send_failed), true);
            return;
        }

        final long groupNum = tox_group_by_groupid__wrapper(g.group_identifier);
        if (groupNum < 0)
        {
            HelperGeneric.logI(TAG, "send_group_image: group not found");
            mark_ngc_file_transfer_failed(g.group_identifier, g.msg_id_hash);
            AirComposerNotice.say(context_s.getString(R.string.group_file_send_failed), true);
            return;
        }

        TrifaToxService.wakeup_tox_thread();
        FileTransferDebug.logGroupConnection(groupNum);
        // KHANDAQ (0.2.56): the file goes as one packet to the group, and toxcore takes a packet for nobody and says it
        // went: with no member to send to, the file showed as sent and reached no one (as texts did, fixed in #128).
        // It waits for a member now, and goes from the service's tick once the group has one. It waited 45 s for a
        // connection before, and then for a retry that never came.
        final long[] members = pickChunkedFileUnicastPeerIds(groupNum);
        if (members.length == 0)
        {
            NgcGroupFileTransfer.waitForMember(g, "small file, nobody to send to");
            return;
        }

        record_ngc_transfer_started(g.group_identifier, g.msg_id_hash);
        notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, 0L, length_sum);

        byte[] data = new byte[(int)data_length];
        data_buf.rewind();
        data_buf.get(data);
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 2): our signature of the file (02 52), of
        // the bytes of this packet, goes to the group right after it.
        final byte[] fileSignature = GroupFileSignature.forOurSingle(g, data);
        // KHANDAQ (0.2.57): the packet goes to every member: at the pace of the relays too when one is over a relay.
        final boolean overRelay = NgcGroupFileTransfer.overRelay(groupNum, members);
        if (!NgcGroupFileTransfer.awaitPace(g, overRelay))
        {
            return;
        }
        FileTransferDebug.logGroupCustomPacketSend(groupNum, (int) data_length);
        final int sendRes = tox_group_send_custom_packet(groupNum,
                                     1,
                                     data,
                                     (int)data_length);
        FileTransferDebug.logGroupCustomPacketResult(sendRes);
        if (!is_ngc_custom_packet_send_ok(sendRes))
        {
            HelperGeneric.logI(TAG, "send_group_image: packet failed res=" + sendRes
                    + " (" + HelperGroup.describe_ngc_custom_packet_error(sendRes) + ")");
            if (sendRes == NGC_CUSTOM_PACKET_DISCONNECTED)
            {
                // KHANDAQ (0.2.56): the group lost its connection: the file waits for it, not "not sent".
                NgcGroupFileTransfer.waitForMember(g, "small file, group disconnected");
                return;
            }
            mark_ngc_file_transfer_failed(g.group_identifier, g.msg_id_hash);
            AirComposerNotice.say(context_s.getString(R.string.group_file_send_failed), true);
            return;
        }
        NgcGroupFileTransfer.spendPace(data_length, members.length, overRelay);
        GroupFileSignature.toGroup(groupNum, fileSignature);
        // KHANDAQ (owner, 28.11): the reply the file was sent with goes right after it, to the group as well.
        HelperFileReply.sendToGroup(groupNum, g);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 2): and its auto-delete end.
        AutoDeleteGroup.afterFile(g);
        // KHANDAQ (0.2.69, group message wakes): the file's first offer went (here the whole file): the members away
        // who are our contacts wake, once per file.
        PushPreviewSender.wakeForGroupFile(g, groupNum);

        notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, length_sum, length_sum);
        NgcGroupFileTransfer.outgoingSent(g);
        HelperGeneric.logI(TAG, "send_group_image:done bytes=" + length_sum + " res=" + sendRes
                + (overRelay ? " over a relay" : ""));
    }

    /** tox_group_send_custom_packet's TOX_ERR_GROUP_SEND_CUSTOM_PACKET_DISCONNECTED (5), as the JNI returns it. */
    static final int NGC_CUSTOM_PACKET_DISCONNECTED = -105;

    /** JNI returns {@code 1} on success, {@code 0} or negative on failure — never treat {@code 0} as ok. */
    static boolean is_ngc_custom_packet_send_ok(final int result)
    {
        return result > 0;
    }

    /**
     * KHANDAQ (gc IPv6 MTU): whether a live media packet of a group (NGC video or audio) of this length goes lossy: up
     * to ToxVars.MAX_GC_LOSSY_PACKET_SIZE, the largest group packet toxcore sends in one piece. A longer one goes
     * lossless, which toxcore splits into chunks; sent lossy, toxcore would refuse it and the frame would be lost.
     */
    static boolean is_ngc_media_packet_lossy(final int length)
    {
        return length <= ToxVars.MAX_GC_LOSSY_PACKET_SIZE;
    }

    static String describe_ngc_custom_packet_error(final int result)
    {
        if (result >= 0)
        {
            return "ok";
        }
        if (result == -100)
        {
            return "no_ngc";
        }
        if (result == -101)
        {
            return "no_tox";
        }
        if (result <= -100)
        {
            final int err = -(result + 100);
            switch (err)
            {
                case 1:
                    return "group_not_found";
                case 2:
                    return "too_long";
                case 3:
                    return "empty";
                case 4:
                    return "permissions";
                case 5:
                    return "disconnected";
                default:
                    return "tox_err_" + err;
            }
        }
        return "err_" + result;
    }

    static void send_group_file(final GroupMessage g)
    {
        if (g == null)
        {
            return;
        }

        // KHANDAQ (0.2.56): the file is ours to send until it went whole, across a restart too.
        NgcGroupFileTransfer.markOutgoingPending(g.group_identifier, g.msg_id_hash);
        // KHANDAQ (UX-1, NET-01): Send lets nothing go while our own node is not online (head-and-field, "Our own node
        // is off or connecting"), nor, once it is back, before the group's peers have confirmed again
        // (GroupResendSettle), as for a group's texts: toxcore counts the members confirmed for up to 58 s after the
        // network goes and took the file for nobody, and sends a packet only to the members it confirms at that moment.
        // The file waits as for a group with nobody online, and the service's tick sends it once the group settled
        // (NgcGroupFileTransfer.resumeWaitingSends), as iOS and the desktop hold it.
        if ((g.group_identifier != null)
            && (own_node_group_wait_ms(g.group_identifier, tox_group_by_groupid__wrapper(g.group_identifier))
                != GroupResendSettle.GOES))
        {
            NgcGroupFileTransfer.waitForMember(g, "our own node is not online, or the group's peers still confirm");
            return;
        }
        if (NgcGroupFileTransfer.shouldUseChunkedTransfer(g.filesize))
        {
            // KHANDAQ (0.2.56): a new file no longer stops the group's other unsent files (it called
            // cancelStaleOutgoingChunkedSends here): such a file waits for a member now, and the files that go share
            // the pace (NgcUploadPace) instead of holding a send thread. Stopped, a waiting file stayed unsent.
            NgcGroupFileTransfer.sendGroupFileChunked(g);
        }
        else
        {
            NgcGroupFileTransfer.sendGroupFileSmall(g);
        }
    }

    static void start_group_file_send_by_hash(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final GroupMessage m = find_group_message_by_msg_id_hash(groupId, msgIdHash);
        if (m != null)
        {
            send_group_file(m);
        }
    }

    private static final ConcurrentHashMap<String, Integer> ngc_file_transfer_progress = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> ngc_file_transfer_bytes_done = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> ngc_outgoing_send_complete = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> ngc_transfer_speed_last_ts = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> ngc_transfer_speed_last_bytes = new ConcurrentHashMap<>();
    // Session-only cancels ("a newer send superseded this one"). Values are always TRUE; an entry is
    // dropped again by any resume/retry, so a superseded send still resumes on its own.
    private static final ConcurrentHashMap<String, Boolean> ngc_cancelled_sends = new ConcurrentHashMap<>();
    // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rules 2 and 4): per group, in lower case, the files whose
    // serves stopped as the group was left (stop_ngc_serves_at_leave), until it lets us in again (on_group_let_us_in).
    private static final ConcurrentHashMap<String, java.util.Set<String>> ngc_serves_stopped_at_leave =
            new ConcurrentHashMap<>();
    // KHANDAQ (audit2 #5): in-memory mirror of the persisted USER cancels. This set is one-way:
    // cancel_ngc_file_send_by_user() adds, and only retry_group_file_send() (the user "retry" button)
    // removes. Nothing on the automatic-retry path may touch it.
    private static final java.util.Set<String> ngc_user_cancelled_sends =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    // Keys whose tombstone row was looked up SUCCESSFULLY and was absent. Only memoises the negative
    // answer; a positive one lands in ngc_user_cancelled_sends instead, and a failed read (audit3 #1)
    // lands in neither, so it is retried. Keeps the per-chunk gate IO-free after the first look.
    private static final java.util.Set<String> ngc_cancel_lookup_clean =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    // Serialises the authoritative mutations (user cancel / user retry) against the lazy tombstone
    // lookup, which is the only place that writes the cache from a non-user thread. Without it the
    // lookup's SQL read is a wide window in which a send thread can write its stale "not cancelled"
    // answer over a cancel the user just tapped. On the READ side it is taken at most once per key,
    // so the per-chunk gate stays lock-free after the first look. It IS taken on the UI thread, but
    // only by the two user actions (cancel / retry), which also do a short read-back of the tombstone
    // row while holding it — a tap already blocks, and correctness of the cancel wins over that.
    private static final Object ngc_cancel_state_lock = new Object();
    // KHANDAQ (audit2 #5): tombstone key prefix in the existing g_opts key/value table
    // (TRIFADatabaseGlobalsNew) — persisting there needs no schema change / no migration.
    private static final String NGC_CANCEL_TOMBSTONE_PREFIX = "kqngccancel_";
    // KHANDAQ (audit3 #1): tri-state result of looking at the tombstone row. "row is not there" and
    // "we could not find out" are NOT the same answer and must not be collapsed: the first means the
    // send is live, the second means we do not know and therefore must not emit data.
    private static final int NGC_TOMBSTONE_ABSENT = 0;
    private static final int NGC_TOMBSTONE_PRESENT = 1;
    private static final int NGC_TOMBSTONE_UNREADABLE = -1;
    // KHANDAQ (audit3 #3): keys whose tombstone lookup was kicked off by the (non-blocking) UI path and
    // has not come back yet. Purely a de-dup guard so a fast-scrolling list cannot queue the same read
    // dozens of times; entries are removed when the lookup finishes, failure included.
    private static final java.util.Set<String> ngc_cancel_lookup_inflight =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    // KHANDAQ (audit3 #3): the UI must never do the tombstone SQL itself — row binding runs on the main
    // thread and the lookup takes ngc_cancel_state_lock, which a chunk/tox thread can be holding.
    private static final java.util.concurrent.ExecutorService ngc_cancel_lookup_exec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                final Thread t = new Thread(r, "ngc-cancel-lookup");
                t.setDaemon(true);
                return t;
            });

    /**
     * KHANDAQ (audit 2026-08-20): serves incoming history-sync requests.
     *
     * <p>This used to be a bare {@code new Thread()} per request, created straight from the toxcore
     * callback. One 8-byte packet therefore bought one OS thread, and nothing bounded how many
     * packets arrived — the reachable end of that is {@code OutOfMemoryError: pthread_create failed}.
     * A bounded pool with a bounded queue turns the same flood into "the extra requests are simply
     * not served", which is the correct outcome: history sync is best-effort, an honest peer retries,
     * and {@link NgcHistoryRequestPolicy} has already collapsed the loop before it reaches here.
     *
     * <p>Two threads rather than one so a slow group cannot stall an unrelated one, and
     * DiscardPolicy rather than CallerRunsPolicy because the caller is the tox thread — running the
     * work there is exactly the stall being prevented.
     */
    private static final java.util.concurrent.ExecutorService ngc_history_serve_exec =
            new java.util.concurrent.ThreadPoolExecutor(
                    1, 2, 60L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(8),
                    r -> {
                        final Thread t = new Thread(r, "ngc-history-serve");
                        t.setDaemon(true);
                        return t;
                    },
                    new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    private static final ConcurrentHashMap<String, Boolean> ngc_file_transfer_failed = new ConcurrentHashMap<>();
    /** Last successfully sent chunk index for resume after disconnect (-1 = none). */
    private static final ConcurrentHashMap<String, Integer> ngc_outgoing_last_chunk_sent = new ConcurrentHashMap<>();

    static int ngc_outgoing_last_chunk_index(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return -1;
        }
        return ngc_outgoing_last_chunk_sent.getOrDefault(ngc_file_progress_key(groupId, msgIdHash), -1);
    }

    static void record_ngc_outgoing_chunk_sent(final String groupId, final String msgIdHash, final int chunkIndex)
    {
        if (groupId == null || msgIdHash == null || chunkIndex < 0)
        {
            return;
        }
        ngc_outgoing_last_chunk_sent.put(ngc_file_progress_key(groupId, msgIdHash), chunkIndex);
    }

    static void clear_ngc_outgoing_send_resume_state(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_outgoing_last_chunk_sent.remove(ngc_file_progress_key(groupId, msgIdHash));
    }

    /** True when chunks were sent recently — suppress duplicate FILE_REQUEST restarts. */
    static boolean is_ngc_outgoing_send_recently_active(final String groupId, final String msgIdHash,
                                                        final long withinMs)
    {
        if (groupId == null || msgIdHash == null || withinMs < 1L)
        {
            return false;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        if (ngc_outgoing_last_chunk_index(groupId, msgIdHash) < 0)
        {
            return false;
        }
        final Long last = ngc_transfer_last_progress_ts.get(key);
        return last != null && (System.currentTimeMillis() - last) < withinMs;
    }

    static boolean is_ngc_outgoing_send_complete(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final Boolean complete = ngc_outgoing_send_complete.get(ngc_file_progress_key(groupId, msgIdHash));
        return complete != null && complete;
    }

    static void mark_ngc_outgoing_send_complete(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_outgoing_send_complete.put(ngc_file_progress_key(groupId, msgIdHash), true);
        post_group_file_progress_refresh(groupId, msgIdHash);
    }

    static void clear_ngc_outgoing_send_complete(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_outgoing_send_complete.remove(ngc_file_progress_key(groupId, msgIdHash));
    }

    static long ngc_file_transfer_bytes_done_count(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return -1L;
        }
        final Long value = ngc_file_transfer_bytes_done.get(ngc_file_progress_key(groupId, msgIdHash));
        return value != null ? value : -1L;
    }

    private static final ConcurrentHashMap<String, Long> ngc_transfer_start_ts = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> ngc_transfer_last_progress_ts = new ConcurrentHashMap<>();
    // KHANDAQ (#120): incoming group files the user EXPLICITLY tapped to download. Lets the per-file
    // download bypass the global attachment-download policy (Никогда / Wi-Fi-only) for that file only.
    private static final java.util.Set<String> ngc_manual_download_requested =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    // KHANDAQ (0.2.56): no outgoing watchdog any more (arm_ngc_outgoing_file_timeout). It never fired for a file of
    // ours, which is whole on this device, and it would have said "not sent" of a file that waits for a member: the
    // send says how its file stands now (NgcGroupFileTransfer).
    private static final ConcurrentHashMap<String, Runnable> ngc_incoming_file_timeout_tasks = new ConcurrentHashMap<>();

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 5): the thread of the receive watchdog of group files
     * (arm_ngc_incoming_file_timeout). It ran on the main thread, where each round of each file read the group's
     * message from the database, wrote the file's progress to disk and sent its requests, every 3.5 s for as long as
     * the file came: a file of 2 GB comes for an hour or more. Started at the first file that comes.
     */
    private static final class NgcWatchdog
    {
        static final Handler HANDLER = start();

        private static Handler start()
        {
            final HandlerThread thread = new HandlerThread("kq-ngc-watchdog", Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            return new Handler(thread.getLooper());
        }
    }

    /** The looper of the receive watchdog, for the tests. */
    static Looper ngc_watchdog_looper()
    {
        return NgcWatchdog.HANDLER.getLooper();
    }

    private static final long NGC_INCOMING_FILE_TIMEOUT_MS = 30_000L;
    private static final long NGC_TRANSFER_STALL_MS = 30_000L;
    // KHANDAQ: how often the receiver re-checks an in-flight chunked transfer and (if it has stalled)
    // re-asks the sender for the still-missing chunks via selective NACK. iOS NACKs every ~2.5s;
    // Android used to only re-ask once per 30s timeout, so a single dropped chunk left the file stuck
    // until the user manually tapped "retry". Tick fast, but only actually NACK when no new chunk has
    // arrived for NGC_NACK_STALL_MS — a normally-progressing transfer is never disturbed.
    private static final long NGC_NACK_RETRY_MS = 3_500L;
    private static final long NGC_NACK_STALL_MS = 2_000L; // KHANDAQ (#126): first NACK at ~3.5s, not ~7s
    /** KHANDAQ (MED-16): the round of the receive watchdog of a file that waits for its sender (NgcFileNackBudget). */
    private static final long NGC_SENDER_AWAY_ROUND_MS = 15_000L;

    static float ngc_file_transfer_speed_bps(final String groupId, final String msgIdHash, final long bytesDone)
    {
        if (groupId == null || msgIdHash == null)
        {
            return 0f;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final long now = System.currentTimeMillis();
        final Long lastTs = ngc_transfer_speed_last_ts.get(key);
        final Long lastBytes = ngc_transfer_speed_last_bytes.get(key);
        ngc_transfer_speed_last_ts.put(key, now);
        ngc_transfer_speed_last_bytes.put(key, bytesDone);
        if (lastTs == null || lastBytes == null || bytesDone <= lastBytes)
        {
            return 0f;
        }
        final long deltaMs = Math.max(1L, now - lastTs);
        return ((float) (bytesDone - lastBytes) / (float) deltaMs) * 1000f;
    }

    /**
     * Session-only cancel: stops the send that is running right now. Used for internal
     * "superseded by a newer send" cancels, which MUST still auto-resume after a restart.
     * For a cancel the user asked for use {@link #cancel_ngc_file_send_by_user}.
     */
    static void cancel_ngc_file_send(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_cancelled_sends.put(ngc_file_progress_key(groupId, msgIdHash), true);
        clear_ngc_outgoing_send_complete(groupId, msgIdHash);
        clear_ngc_file_transfer_progress(groupId, msgIdHash);
        post_group_file_progress_refresh(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rules 2 and 4): the group {@code groupId} is left here: the
     * serves of the files {@code msgIdHashes} to its members stop now, as a session cancel stops them, and go again,
     * when asked, once the group lets us in again in this run (on_group_let_us_in).
     */
    static void stop_ngc_serves_at_leave(final String groupId, final java.util.Set<String> msgIdHashes)
    {
        if (groupId == null || msgIdHashes == null || msgIdHashes.isEmpty())
        {
            return;
        }
        ngc_serves_stopped_at_leave.computeIfAbsent(groupId.toLowerCase(Locale.ROOT),
                                                    k -> ConcurrentHashMap.newKeySet()).addAll(msgIdHashes);
        for (final String msgIdHash : msgIdHashes)
        {
            cancel_ngc_file_send(groupId, msgIdHash);
        }
    }

    /**
     * KHANDAQ (audit2 #5): user-initiated cancel of an outgoing group file. The cancel used to live
     * only in the static map, so after an app restart the remote FILE_REQUEST handler happily served
     * the still-persisted outgoing row again — the user believed the file was retracted. Persist a
     * tombstone so the cancel survives the process.
     * <p>
     * The tombstone is one-way: nothing but {@link #retry_group_file_send} (the user's own "retry")
     * lifts it again, so neither an automatic retry nor a slow cache reader can un-cancel it.
     */
    static void cancel_ngc_file_send_by_user(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        synchronized (ngc_cancel_state_lock)
        {
            try
            {
                // In-memory first: even if the DB write below fails, the cancel holds for this session.
                ngc_user_cancelled_sends.add(key);
                ngc_cancel_lookup_clean.remove(key);
                HelperGeneric.set_g_opts(ngc_cancel_tombstone_key(groupId, msgIdHash), "1");
                // KHANDAQ (audit3 #1): set_g_opts() swallows its own failures, and a cancel that did
                // not reach the DB is a cancel that dies at the next app start — exactly the bug the
                // tombstone exists to fix. Confirm the row and write once more if it is missing.
                if (read_persisted_ngc_cancel(groupId, msgIdHash) != NGC_TOMBSTONE_PRESENT)
                {
                    HelperGeneric.set_g_opts(ngc_cancel_tombstone_key(groupId, msgIdHash), "1");
                    if (read_persisted_ngc_cancel(groupId, msgIdHash) != NGC_TOMBSTONE_PRESENT)
                    {
                        Log.i(TAG, "cancel_ngc_file_send_by_user:tombstone not persisted");
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "cancel_ngc_file_send_by_user:EE:" + e.getMessage());
            }
        }
        cancel_ngc_file_send(groupId, msgIdHash);
        // KHANDAQ (0.2.56): the user took the file back: it no longer waits for a member, and a restart does not
        // bring it back. Its "Send again" (retry_group_file_send) makes it ours to send again.
        NgcGroupFileTransfer.forgetOutgoing(groupId, msgIdHash);
    }

    /**
     * The gate every emitting path uses: true for a persisted user cancel, for a session-only
     * "superseded" cancel, and (audit3 #1) while the tombstone row cannot be read at all. Blocking on
     * the first look per key — background/tox threads only.
     */
    static boolean is_ngc_send_cancelled(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        if (is_ngc_send_cancelled_by_user(groupId, msgIdHash))
        {
            return true;
        }
        return ngc_cancelled_sends.containsKey(ngc_file_progress_key(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (audit2 #5): true when the USER cancelled this send (as opposed to it being superseded
     * in-session). Answers from memory once the tombstone row has been looked at; the first lookup per
     * key runs under {@link #ngc_cancel_state_lock}, so it can never write its stale answer over a
     * cancel (or a user retry) that landed while it was inside SQL.
     * <p>
     * KHANDAQ (audit3 #1): this is the AUTHORITATIVE (blocking) answer — call it from sending paths
     * only. It fails CLOSED: if the tombstone row cannot be read at all, we report "cancelled" and
     * cache nothing, so the next call retries the read. The old code turned every read failure into
     * "not cancelled" and then memoised it for the whole process lifetime, i.e. one transient sqlite
     * error permanently un-cancelled a cancelled upload. Not sending a file we might have been allowed
     * to send is recoverable (the honest send resumes as soon as the DB answers again); sending a file
     * the user retracted is not.
     * <p>
     * For the UI use {@link #is_ngc_send_cancelled_by_user_cached}.
     */
    static boolean is_ngc_send_cancelled_by_user(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        if (ngc_user_cancelled_sends.contains(key))
        {
            return true;
        }
        if (ngc_cancel_lookup_clean.contains(key))
        {
            return false;
        }
        synchronized (ngc_cancel_state_lock)
        {
            // Re-check: a cancel may have landed while we were waiting for the lock.
            if (ngc_user_cancelled_sends.contains(key))
            {
                return true;
            }
            if (ngc_cancel_lookup_clean.contains(key))
            {
                return false;
            }
            final int tombstone = read_persisted_ngc_cancel(groupId, msgIdHash);
            if (tombstone == NGC_TOMBSTONE_PRESENT)
            {
                ngc_user_cancelled_sends.add(key);
                return true;
            }
            if (tombstone == NGC_TOMBSTONE_ABSENT)
            {
                ngc_cancel_lookup_clean.add(key);
                return false;
            }
            // NGC_TOMBSTONE_UNREADABLE: do NOT memoise either way, and hold the send back for now.
            return true;
        }
    }

    /**
     * KHANDAQ (audit3 #3): non-blocking view for row binding on the main thread. It answers from the
     * two in-memory sets only — no SQL, and it never takes {@link #ngc_cancel_state_lock}, which a
     * chunk/tox thread may be holding. On a cache miss it returns "not cancelled" for this frame and
     * kicks the authoritative lookup onto a background thread; when that lookup does find a tombstone
     * it forces a refresh of exactly that row, so a cancelled send still lands on the FAILED phase
     * (the phase carrying the retry button) shortly after the list first shows it.
     * <p>
     * This is deliberately weaker than {@link #is_ngc_send_cancelled_by_user}: the UI may briefly lie,
     * the sending paths may not, so nothing that emits bytes may use this variant.
     */
    static boolean is_ngc_send_cancelled_by_user_cached(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Boolean cached = ngc_user_cancel_from_cache(key);
        if (cached != null)
        {
            return cached;
        }
        schedule_ngc_cancel_lookup(groupId, msgIdHash, key);
        return false;
    }

    /**
     * The memoised tombstone answer, or null when this key has never been looked up (or the last look
     * failed). Reads the two lock-free sets only — never SQL, never {@link #ngc_cancel_state_lock}.
     */
    private static Boolean ngc_user_cancel_from_cache(final String key)
    {
        if (ngc_user_cancelled_sends.contains(key))
        {
            return Boolean.TRUE;
        }
        if (ngc_cancel_lookup_clean.contains(key))
        {
            return Boolean.FALSE;
        }
        return null;
    }

    private static void schedule_ngc_cancel_lookup(final String groupId, final String msgIdHash,
                                                   final String key)
    {
        if (!ngc_cancel_lookup_inflight.add(key))
        {
            return;
        }
        try
        {
            ngc_cancel_lookup_exec.execute(() ->
            {
                try
                {
                    // Ask the store directly rather than is_ngc_send_cancelled_by_user(): that one
                    // answers "cancelled" for an UNREADABLE tombstone too (fail closed, correct for
                    // the sending paths). Using it here would repaint the row, the rebind would miss
                    // the cache again — nothing was cached — and schedule another lookup, spinning
                    // this executor for as long as the database stays unreadable. Only a tombstone we
                    // actually read changes what the row shows.
                    //
                    // KHANDAQ (#247, found by device QA): the result must be MEMOISED here, which it
                    // was not. Reading the tombstone and only posting a refresh left the caches empty,
                    // so the rebind asked again, got "not cancelled" again, and scheduled yet another
                    // lookup — a cancelled row sat at "Ожидание отправителя" forever after an app
                    // restart while this executor re-queried the DB on every bind. That is exactly the
                    // state audit2 #5 introduced the tombstone to prevent ("a user cancel now outlives
                    // the process, so it also needs a UI state that outlives it"); the non-blocking
                    // variant added later quietly stopped delivering it.
                    //
                    // Memoised under ngc_cancel_state_lock, the same lock the blocking lookup and
                    // clear_ngc_user_cancel take, so a retry that lifts the cancel while we are reading
                    // either lands entirely before us (we then read ABSENT) or entirely after us (it
                    // removes what we just wrote). UNREADABLE still memoises nothing, so a row is
                    // reconsidered once the database can be read.
                    final int state;
                    synchronized (ngc_cancel_state_lock)
                    {
                        state = read_persisted_ngc_cancel(groupId, msgIdHash);
                        if (state == NGC_TOMBSTONE_PRESENT)
                        {
                            ngc_user_cancelled_sends.add(key);
                        }
                        else if (state == NGC_TOMBSTONE_ABSENT)
                        {
                            ngc_cancel_lookup_clean.add(key);
                        }
                    }

                    if (state == NGC_TOMBSTONE_PRESENT || ngc_user_cancel_from_cache(key))
                    {
                        // The throttle is reset first so this one-shot state change cannot be eaten
                        // by the per-chunk refresh rate limit.
                        ngc_progress_refresh_ts.remove(key);
                        post_group_file_progress_refresh(groupId, msgIdHash);
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "schedule_ngc_cancel_lookup:EE:" + e.getMessage());
                }
                finally
                {
                    // Removed on failure too: an unreadable tombstone caches nothing, so the next bind
                    // of this row is allowed to try again.
                    ngc_cancel_lookup_inflight.remove(key);
                }
            });
        }
        catch (Exception e)
        {
            ngc_cancel_lookup_inflight.remove(key);
        }
    }

    private static String ngc_cancel_tombstone_key(final String groupId, final String msgIdHash)
    {
        return NGC_CANCEL_TOMBSTONE_PREFIX + ngc_file_progress_key(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (audit3 #1): reads the tombstone row and reports ABSENT / PRESENT / UNREADABLE.
     * <p>
     * It queries orma directly instead of going through HelperGeneric.get_g_opts(): that helper
     * swallows every exception and returns null, which makes "no such row" and "the read blew up"
     * indistinguishable — exactly the confusion this method exists to remove.
     */
    private static int read_persisted_ngc_cancel(final String groupId, final String msgIdHash)
    {
        try
        {
            if (orma == null)
            {
                // DB not open (yet): unknown, not "no cancel".
                return NGC_TOMBSTONE_UNREADABLE;
            }
            final long rows = orma.selectFromTRIFADatabaseGlobalsNew().
                    keyEq(ngc_cancel_tombstone_key(groupId, msgIdHash)).count();
            return (rows > 0) ? NGC_TOMBSTONE_PRESENT : NGC_TOMBSTONE_ABSENT;
        }
        catch (Exception e)
        {
            Log.i(TAG, "read_persisted_ngc_cancel:EE:" + e.getMessage());
            return NGC_TOMBSTONE_UNREADABLE;
        }
    }

    /**
     * Lifts a user cancel. The DB row and both in-memory sets are updated under the same lock the lazy
     * lookup takes, so a send thread that is mid-lookup cannot re-memoise "cancelled" afterwards.
     */
    private static void clear_ngc_user_cancel(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        synchronized (ngc_cancel_state_lock)
        {
            try
            {
                HelperGeneric.del_g_opts(ngc_cancel_tombstone_key(groupId, msgIdHash));
                // KHANDAQ (audit3 #1): del_g_opts() swallows its own failures, so confirm the row is
                // really gone and try once more if it is not — otherwise the tombstone would come back
                // from the DB on the next launch and silently undo the retry the user just asked for.
                if (read_persisted_ngc_cancel(groupId, msgIdHash) == NGC_TOMBSTONE_PRESENT)
                {
                    HelperGeneric.del_g_opts(ngc_cancel_tombstone_key(groupId, msgIdHash));
                    if (read_persisted_ngc_cancel(groupId, msgIdHash) == NGC_TOMBSTONE_PRESENT)
                    {
                        Log.i(TAG, "clear_ngc_user_cancel:tombstone survived delete");
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "clear_ngc_user_cancel:EE:" + e.getMessage());
            }
            // In-memory always wins for this session: the user asked for the retry, so it runs now even
            // if the row could not be removed.
            ngc_user_cancelled_sends.remove(key);
            ngc_cancel_lookup_clean.add(key);
        }
    }

    /**
     * USER "retry" on an outgoing group file — the ONLY path that may lift a user cancel. Do not call
     * it from watchdogs / reconnect handlers: use {@link #resume_group_file_send} there.
     */
    static void retry_group_file_send(final GroupMessage message)
    {
        if (message == null)
        {
            return;
        }
        // KHANDAQ (audit2 #5): lift the user cancel first (DB row + both sets, atomically), then fall
        // through to the ordinary resume — which now sees an uncancelled file.
        clear_ngc_user_cancel(message.group_identifier, message.msg_id_hash);
        resume_group_file_send(message);
    }

    /**
     * KHANDAQ (audit2 #5): automatic resume of an interrupted outgoing send (stall watchdog, group
     * reconnect, retry_pending_outgoing_group_files after a crash). It clears only the session-level
     * state, never the user's cancel — an automatic retry used to run the very same body as the user's
     * "retry" button and so silently un-cancelled a cancelled file.
     */
    static void resume_group_file_send(final GroupMessage message)
    {
        if (message == null)
        {
            return;
        }
        final String groupId = message.group_identifier;
        final String msgIdHash = message.msg_id_hash;
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Boolean cached = ngc_user_cancel_from_cache(key);
        if (cached == null)
        {
            // KHANDAQ (audit3 #3): callers reach this from the main thread (the auto-retry post and
            // the retry button), with one exception — the re-entry below, which already runs on the
            // lookup thread and takes the cached branch. So on a cache miss the read must not be done
            // here on the main thread
            // (schedule_auto_retry_group_file posts here, onRetry is a tap), and the authoritative
            // tombstone check does SQL under a lock a chunk/tox thread can be holding. On a cold cache
            // do that read on the lookup thread and come back to the main thread for the send itself,
            // so the thread the transfer starts on does not change. The tombstone keeps full authority:
            // a cancelled — or unreadable, which we treat as cancelled — file simply never comes back.
            try
            {
                ngc_cancel_lookup_exec.execute(() ->
                {
                    if (is_ngc_send_cancelled_by_user(groupId, msgIdHash))
                    {
                        return;
                    }
                    if (main_handler_s != null)
                    {
                        main_handler_s.post(() -> resume_group_file_send(message));
                    }
                    else
                    {
                        // No looper (service-only context): the answer is memoised now, so re-entering
                        // here takes the synchronous path below and cannot recurse again.
                        resume_group_file_send(message);
                    }
                });
            }
            catch (Exception e)
            {
                Log.i(TAG, "resume_group_file_send:EE:" + e.getMessage());
            }
            return;
        }
        if (cached)
        {
            return;
        }
        ngc_cancelled_sends.remove(key);
        clear_ngc_outgoing_send_complete(groupId, msgIdHash);
        clear_ngc_file_transfer_failed(groupId, msgIdHash);
        send_group_file(message);
    }

    static void retry_group_file_receive(final GroupMessage message)
    {
        retry_group_incoming_file_download(message);
    }

    static boolean is_ngc_file_transfer_failed(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final Boolean failed = ngc_file_transfer_failed.get(ngc_file_progress_key(groupId, msgIdHash));
        return failed != null && failed;
    }

    static void mark_ngc_file_transfer_failed(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_file_transfer_failed.put(ngc_file_progress_key(groupId, msgIdHash), true);
        // KHANDAQ (MED-16): one that waited for its sender waits no more: given up, stopped or without room, it says so.
        NgcGroupFileTransfer.endReceiveWait(groupId, msgIdHash);
        // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 10): one a tap asked for of which nothing came says its
        // sender did not send it; read before its progress goes.
        GroupFileNotSentAgain.givenUp(groupId, msgIdHash, is_ngc_manual_download_requested(groupId, msgIdHash),
                                      ngc_file_transfer_bytes_done_count(groupId, msgIdHash));
        clear_ngc_file_transfer_progress(groupId, msgIdHash);
        post_group_file_progress_refresh(groupId, msgIdHash);
    }

    static void clear_ngc_file_transfer_failed(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_file_transfer_failed.remove(ngc_file_progress_key(groupId, msgIdHash));
    }

    static void arm_ngc_incoming_file_timeout(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }

        disarm_ngc_incoming_file_timeout(groupId, msgIdHash);

        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Runnable timeoutTask = () ->
        {
            ngc_incoming_file_timeout_tasks.remove(key);
            // KHANDAQ (PARITY MED-18): nor a round its thread took up as the person stopped the file (the stop takes
            // the watchdog off, stop_ngc_incoming_file): nothing of a file stopped here is asked for or written.
            if (is_ngc_incoming_stopped(groupId, msgIdHash))
            {
                return;
            }
            if (NgcGroupFileTransfer.isReceiveComplete(groupId, msgIdHash))
            {
                return;
            }
            // Snapshot partial progress to disk so it survives an app restart (resume, not re-download).
            // KHANDAQ (MED-16): not in each round of a file that waits for its sender: the round that began the wait
            // wrote it, and nothing of the file comes while it waits.
            if (!NgcGroupFileTransfer.isReceiveWaitingForSender(groupId, msgIdHash))
            {
                NgcGroupFileTransfer.persistIncomingProgress(groupId, msgIdHash);
            }

            // Resumable chunked transfer + sender still reachable → keep recovering via selective NACK
            // instead of dead-ending at "Download failed" (which also blocks the auto-retry path).
            // KHANDAQ (GRP-28, docs/LARGE-FILES.md section 5): so does a file of one packet whose BEGIN is here (an
            // assembly receives it), for its one chunk.
            final GroupMessage m = find_group_message_by_msg_id_hash(groupId, msgIdHash);
            if (m != null && m.direction != 1
                    && (NgcGroupFileTransfer.shouldUseChunkedTransfer(m.filesize)
                        || NgcGroupFileTransfer.hasIncomingAssembly(groupId, msgIdHash))
                    && is_group_message_sender_online(m))
            {
                // KHANDAQ (0.2.56): a file with no new chunk for a minute in a row of its sender online is given up,
                // as on iOS: it says it did not come and offers to download it again, and asks no more by itself. It
                // was asked for every few seconds for as long as its sender was online (NgcFileNackBudget caps the
                // requests as well).
                if (NgcGroupFileTransfer.receiveSilentRound(groupId, msgIdHash))
                {
                    // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the source of a row of
                    // the history gives way to the next.
                    if (NgcGroupFileTransfer.askNextSource(m))
                    {
                        arm_ngc_incoming_file_timeout(groupId, msgIdHash);
                        return;
                    }
                    HelperGeneric.logI(TAG, "ngc_incoming:silent for a minute, given up msg="
                            + msgIdHash.substring(0, Math.min(8, msgIdHash.length())));
                    // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender, in the group, hears it gave up.
                    NgcGroupFileTransfer.tellSendersStopped(m);
                    mark_ngc_file_transfer_failed(groupId, msgIdHash);
                    return;
                }
                clear_ngc_file_transfer_failed(groupId, msgIdHash);
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its sender is back after it waited for them: it asks
                // for what it misses in this round, with a new window of requests (it has had no chunk for 30 s and
                // more), and its entry goes on.
                final boolean back = NgcGroupFileTransfer.receiveSenderBack(groupId, msgIdHash);
                // Only re-ask when the transfer has actually stalled (no new chunk for a few seconds),
                // so an in-progress download isn't flooded with redundant requests. Re-arm fast so a
                // dropped chunk recovers in seconds (parity with iOS) instead of one NACK per 30s.
                if (ngc_progress_idle_for(groupId, msgIdHash, NGC_NACK_STALL_MS))
                {
                    NgcGroupFileTransfer.sendFileResendRequest(m);
                    TrifaToxService.wakeup_tox_thread();
                }
                if (back)
                {
                    HelperGeneric.logI(TAG, "ngc_incoming:its sender is back, it goes on msg="
                            + msgIdHash.substring(0, Math.min(8, msgIdHash.length())));
                    // It waited, it did not stall: its 30 s without progress (is_ngc_transfer_stalled) start now.
                    touch_ngc_transfer_progress(groupId, msgIdHash);
                    refresh_group_file_row(groupId, msgIdHash);
                }
                arm_ngc_incoming_file_timeout(groupId, msgIdHash);
                return;
            }

            // KHANDAQ (0.2.56): its sender is away: the minute of silence starts again once it is back.
            NgcGroupFileTransfer.receiveSenderAway(groupId, msgIdHash);
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file with part of it here waits for its sender, from
            // the first round that finds nothing of it for NGC_NACK_STALL_MS (on iOS its round of 2.5 s), 24 hours at
            // most, and goes on by itself once they are back (above, and touch_group_peer_online). It was given up
            // 30 s after its last chunk, its entry "Download it again", which it said from then on.
            if (ngc_progress_idle_for(groupId, msgIdHash, NGC_NACK_STALL_MS) && ngc_incoming_waits_for_sender(m))
            {
                arm_ngc_incoming_file_timeout(groupId, msgIdHash);
                return;
            }
            // Sender offline / not a chunked transfer: keep polling cheaply and only give up (show the
            // manual "retry" affordance) once there's been no progress for the full stall window.
            if (is_ngc_transfer_stalled(groupId, msgIdHash))
            {
                mark_ngc_file_transfer_failed(groupId, msgIdHash);
            }
            else
            {
                arm_ngc_incoming_file_timeout(groupId, msgIdHash);
            }
        };

        ngc_incoming_file_timeout_tasks.put(key, timeoutTask);
        // KHANDAQ (MED-16): a file that waits for its sender is looked at every NGC_SENDER_AWAY_ROUND_MS, not every
        // 3.5 s: a round reads the group's messages, and a wait lasts up to 24 hours. Their return is heard at once by
        // touch_group_peer_online (a join, a text, the member list); a round finds one back without leaving the group.
        NgcWatchdog.HANDLER.postDelayed(timeoutTask, NgcGroupFileTransfer.isReceiveWaitingForSender(groupId, msgIdHash)
                                                     ? NGC_SENDER_AWAY_ROUND_MS : NGC_NACK_RETRY_MS);
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a round of the receive watchdog found nothing of the file of a
     * member for NGC_NACK_STALL_MS and its sender away; whether it waits for them now. A file of chunks with bytes
     * here does, for NgcFileNackBudget.SENDER_AWAY_MAX_MS at most, unless it failed or is a row of the history that
     * its sources bring (GroupFileSources), as on iOS. Its entry waits for the connection with its bar and Cancel
     * (ChatTransferProgressHelper.snapshotFromGroupMessage), drawn again as the wait begins.
     */
    private static boolean ngc_incoming_waits_for_sender(final GroupMessage m)
    {
        if (m == null || m.direction == 1 || m.group_identifier == null || m.msg_id_hash == null
            || !NgcGroupFileTransfer.shouldUseChunkedTransfer(m.filesize) || GroupFileSources.sourced(m)
            || is_ngc_file_transfer_failed(m.group_identifier, m.msg_id_hash)
            || ngc_file_transfer_bytes_done_count(m.group_identifier, m.msg_id_hash) <= 0L)
        {
            return false;
        }
        final String shortId = m.msg_id_hash.substring(0, Math.min(8, m.msg_id_hash.length()));
        final boolean waited = NgcGroupFileTransfer.isReceiveWaitingForSender(m.group_identifier, m.msg_id_hash);
        if (!NgcGroupFileTransfer.receiveWaitsForSender(m.group_identifier, m.msg_id_hash,
                                                        SystemClock.elapsedRealtime()))
        {
            HelperGeneric.logI(TAG, "ngc_incoming:waited 24 h for its sender, given up msg=" + shortId);
            return false;
        }
        if (!waited)
        {
            HelperGeneric.logI(TAG, "ngc_incoming:its sender is away, it waits for them msg=" + shortId);
            refresh_group_file_row(m.group_identifier, m.msg_id_hash);
        }
        return true;
    }

    // True when no chunk has advanced this transfer's progress for at least windowMs.
    private static boolean ngc_progress_idle_for(final String groupId, final String msgIdHash, final long windowMs)
    {
        if (groupId == null || msgIdHash == null)
        {
            return true;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Long last = ngc_transfer_last_progress_ts.get(key);
        final Long started = ngc_transfer_start_ts.get(key);
        final long ref = last != null ? last : (started != null ? started : System.currentTimeMillis());
        return (System.currentTimeMillis() - ref) >= windowMs;
    }

    static void disarm_ngc_incoming_file_timeout(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }

        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Runnable timeoutTask = ngc_incoming_file_timeout_tasks.remove(key);
        if (timeoutTask != null)
        {
            NgcWatchdog.HANDLER.removeCallbacks(timeoutTask);
        }
    }

    private static String ngc_file_progress_key(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    static int ngc_file_transfer_progress_percent(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return -1;
        }
        final Integer value = ngc_file_transfer_progress.get(ngc_file_progress_key(groupId, msgIdHash));
        return value != null ? value : -1;
    }

    private static void set_ngc_file_transfer_progress(final String groupId, final String msgIdHash, final int percent)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        touch_ngc_transfer_progress(groupId, msgIdHash);
        ngc_file_transfer_progress.put(ngc_file_progress_key(groupId, msgIdHash), percent);
        post_group_file_progress_refresh(groupId, msgIdHash, percent < 100);
    }

    static void record_ngc_transfer_started(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final long now = System.currentTimeMillis();
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        ngc_transfer_start_ts.put(key, now);
        ngc_transfer_last_progress_ts.put(key, now);
        clear_ngc_outgoing_send_complete(groupId, msgIdHash);
        ngc_file_transfer_bytes_done.remove(key);
        clear_ngc_file_transfer_failed(groupId, msgIdHash);
    }

    // KHANDAQ (#120): mark that the user explicitly asked to download this incoming group file
    // (tap on the download/retry affordance), so the attachment-download policy is bypassed for it.
    static void mark_ngc_manual_download_requested(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_manual_download_requested.add(ngc_file_progress_key(groupId, msgIdHash));
        // KHANDAQ (0.2.56): and the file may ask its sender for its missing chunks again, all its requests
        // (NgcFileNackBudget): the automatic retries never give those back.
        NgcGroupFileTransfer.restartReceiveRequests(groupId, msgIdHash);
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): from its first source.
        GroupFileSources.askedAgain(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (inbox #106, task 14): the files of members declined or cancelled here, by group and message, kept in
     * g_opts under {@code STOPPED_PREFIX} so that a restart does not take them up again, and read from there once a
     * run. Nothing of such a file is written or asked for (ngc_incoming_download_allowed) until a tap asks for it
     * again (clear_ngc_incoming_stopped).
     */
    static final String STOPPED_PREFIX = "kqngcstop_";
    private static final java.util.Map<String, Boolean> ngc_incoming_stopped =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forget_group_rows_read()
    {
        synchronized (group_departed_peers_lock)
        {
            group_departed_peers.clear();
        }
        ngc_user_cancelled_sends.clear();
        ngc_cancel_lookup_clean.clear();
        ngc_incoming_stopped.clear();
        ngc_waits_for_tap.clear();
        ngc_asked_here.clear();
    }

    private static String ngc_stopped_key(final String groupId, final String msgIdHash)
    {
        return STOPPED_PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    static boolean is_ngc_incoming_stopped(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final String key = ngc_stopped_key(groupId, msgIdHash);
        Boolean stopped = ngc_incoming_stopped.get(key);
        if (stopped == null)
        {
            stopped = HelperGeneric.get_g_opts(key) != null;
            if (ngc_incoming_stopped.size() > 1024)
            {
                ngc_incoming_stopped.clear();
            }
            ngc_incoming_stopped.put(key, stopped);
        }
        return stopped;
    }

    /**
     * KHANDAQ (inbox #106, task 14): Decline on a file of a member that waits for a tap, or Cancel on one that comes:
     * the tap that wanted it goes, what came of it goes with its part and its map of chunks
     * (NgcGroupFileTransfer.dropIncoming), and its entry says it stopped, with Download again. Nothing goes to the
     * group: the members that send it are told so alone (MED-16, NgcGroupFileTransfer.tellSendersStopped). A file
     * here whole is not touched.
     */
    static void stop_ngc_incoming_file(final GroupMessage m)
    {
        if (m == null || m.group_identifier == null || m.msg_id_hash == null || m.direction != 0)
        {
            return;
        }
        if (HelperFiletransfer.isGroupMessageMediaReady(m, null))
        {
            return;
        }
        final String key = ngc_stopped_key(m.group_identifier, m.msg_id_hash);
        ngc_incoming_stopped.put(key, Boolean.TRUE);
        HelperGeneric.set_g_opts(key, "1");
        clear_ngc_manual_download_requested(m.group_identifier, m.msg_id_hash);
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): while who sends its bytes is still known.
        NgcGroupFileTransfer.tellSendersStopped(m);
        // KHANDAQ (PARITY MED-18): its watchdog asks nothing more of it.
        disarm_ngc_incoming_file_timeout(m.group_identifier, m.msg_id_hash);
        NgcGroupFileTransfer.dropIncoming(m.group_identifier, m.msg_id_hash, m.filename_fullpath);
        // Its entry is drawn again as one that stopped (Download again).
        mark_ngc_file_transfer_failed(m.group_identifier, m.msg_id_hash);
        HelperGeneric.logI(TAG, "stop_ngc_incoming_file:" + m.msg_id_hash.substring(0, Math.min(8,
                m.msg_id_hash.length())));
    }

    /** KHANDAQ (inbox #106, task 14): a tap asks for a file stopped here again. */
    static void clear_ngc_incoming_stopped(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_stopped_key(groupId, msgIdHash);
        if (!Boolean.FALSE.equals(ngc_incoming_stopped.put(key, Boolean.FALSE)))
        {
            HelperGeneric.del_g_opts(key);
        }
    }

    static void clear_ngc_manual_download_requested(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_manual_download_requested.remove(ngc_file_progress_key(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the rows of the history that wait for a
     * tap, by group and message: a row of a new member's session, and a row past the rows of the history of its chat
     * that come (GroupFileRecordClient.asks). Kept in g_opts under {@code WAITS_FOR_TAP_PREFIX}, so that a restart
     * does not take them up by themselves, and read from there once a run. Such a row comes only on a tap
     * (ngc_incoming_download_allowed), as a file of a member hidden here does; once it asks, it waits no more
     * (mark_ngc_asked_here).
     */
    static final String WAITS_FOR_TAP_PREFIX = "kqngctap_";
    private static final java.util.Map<String, Boolean> ngc_waits_for_tap =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String ngc_waits_for_tap_key(final String groupId, final String msgIdHash)
    {
        return WAITS_FOR_TAP_PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    /** KHANDAQ (GRP-28, rule 5): the row waits for a tap from now on, after a restart too. */
    static void mark_ngc_waits_for_tap(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_waits_for_tap_key(groupId, msgIdHash);
        if (!Boolean.TRUE.equals(ngc_waits_for_tap.put(key, Boolean.TRUE)))
        {
            HelperGeneric.set_g_opts(key, "1");
        }
    }

    static boolean is_ngc_waits_for_tap(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final String key = ngc_waits_for_tap_key(groupId, msgIdHash);
        Boolean waits = ngc_waits_for_tap.get(key);
        if (waits == null)
        {
            waits = HelperGeneric.get_g_opts(key) != null;
            if (ngc_waits_for_tap.size() > 1024)
            {
                ngc_waits_for_tap.clear();
            }
            ngc_waits_for_tap.put(key, waits);
        }
        return waits;
    }

    /** KHANDAQ (GRP-28, rule 5): the row waits for a tap no more, after a restart too: it asked here. */
    static void clear_ngc_waits_for_tap(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_waits_for_tap_key(groupId, msgIdHash);
        if (!Boolean.FALSE.equals(ngc_waits_for_tap.put(key, Boolean.FALSE)))
        {
            HelperGeneric.del_g_opts(key);
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the rows of the history that asked for
     * their bytes here, by themselves or on a tap (GroupFileRecordClient.asks), by group and message. Kept in g_opts
     * under {@code ASKED_HERE_PREFIX}, so that a BEGIN of such a row is taken after a restart too, as one of a row that
     * comes or was given up is, whatever the count (GroupFileRecordClient.beginTakes), and read from there once a run.
     */
    static final String ASKED_HERE_PREFIX = "kqngcasked_";
    private static final java.util.Map<String, Boolean> ngc_asked_here =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String ngc_asked_here_key(final String groupId, final String msgIdHash)
    {
        return ASKED_HERE_PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    /**
     * KHANDAQ (GRP-28, rule 5): the row asked for its bytes here, kept so after a restart too; and it waits for a tap
     * no more, as a row on iOS that a tap makes load.
     */
    static void mark_ngc_asked_here(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_asked_here_key(groupId, msgIdHash);
        if (!Boolean.TRUE.equals(ngc_asked_here.put(key, Boolean.TRUE)))
        {
            HelperGeneric.set_g_opts(key, "1");
        }
        clear_ngc_waits_for_tap(groupId, msgIdHash);
    }

    static boolean is_ngc_asked_here(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        final String key = ngc_asked_here_key(groupId, msgIdHash);
        Boolean asked = ngc_asked_here.get(key);
        if (asked == null)
        {
            asked = HelperGeneric.get_g_opts(key) != null;
            if (ngc_asked_here.size() > 1024)
            {
                ngc_asked_here.clear();
            }
            ngc_asked_here.put(key, asked);
        }
        return asked;
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the rows of the history of the group that asked for their bytes
     * here (mark_ngc_asked_here), by their transfer ids in lower case, as g_opts keeps them: one read for the group,
     * where is_ngc_asked_here reads once a file it has not seen (Clear history of a group of thousands of files).
     */
    static java.util.Set<String> ngc_asked_here_in_group(final String groupId)
    {
        final java.util.Set<String> asked = new java.util.HashSet<>();
        if ((groupId == null) || (orma == null))
        {
            return asked;
        }
        final String prefix = ngc_asked_here_key(groupId, "");
        try
        {
            // In a LIKE "_" and "%" stand for any character and "\" escapes (ESCAPE '\'): each is taken as itself. A
            // LIKE takes a letter in either case as well: the start of each key is checked as it is written.
            final String like = prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            for (final TRIFADatabaseGlobalsNew row : orma.selectFromTRIFADatabaseGlobalsNew().keyLike(like).toList())
            {
                if ((row.key != null) && row.key.startsWith(prefix))
                {
                    asked.add(row.key.substring(prefix.length()));
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "ngc_asked_here_in_group:EE:" + e.getMessage());
        }
        return asked;
    }

    // KHANDAQ (#120): the single chokepoint deciding whether we may pull/save an incoming group file
    // right now. True when the global policy permits auto-download (Always, or Wi-Fi only on Wi-Fi),
    // OR the user explicitly tapped download for this specific file.
    // KHANDAQ (0.2.57, SPEC-community item 6): in Khandaq Community, where strangers write, a file of another
    // member comes only on that tap, whatever the policy says: the pushed bytes are dropped as on "Never", and
    // nothing of it reaches the device's storage, the chat or the gallery before the tap fetches it again.
    //
    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): this is the mode alone, for a chunk that comes before its file
    // is known (NgcGroupFileTransfer.handleIncomingChunk); a file known by its name and size asks the overloads
    // below, which say the whole rule: a voice note up to 4 MiB comes under every mode.
    static boolean ngc_incoming_download_allowed(final String groupId, final String msgIdHash)
    {
        // KHANDAQ (inbox #106, task 14): a file declined or cancelled here comes only on a tap again.
        if (is_ngc_incoming_stopped(groupId, msgIdHash))
        {
            return false;
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a row of the history that waits for a
        // tap comes only on it.
        if (is_ngc_waits_for_tap(groupId, msgIdHash))
        {
            return is_ngc_manual_download_requested(groupId, msgIdHash);
        }
        return KhandaqCommunity.fileComesByItself(groupId, HelperFiletransfer.attachment_auto_download_allowed())
                || is_ngc_manual_download_requested(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 2, automatic download): whether the group file {@code fileName} of
     * {@code size} bytes comes now: by the rule (AutoDownloadPreference.comesByItself), never by itself in Khandaq
     * Community, or because the person tapped it.
     */
    static boolean ngc_incoming_download_allowed(final String groupId, final String msgIdHash, final String fileName,
                                                 final long size)
    {
        return ngc_incoming_download_allowed(groupId, msgIdHash, fileName, size, null);
    }

    /**
     * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 5): as above, with the key of the member who
     * sent it ({@code author}, null when not known): a file of a member hidden here waits for a tap, whatever its size
     * and the download setting, as every file of Khandaq Community does. So does a row of the history that waits for a
     * tap (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5).
     */
    static boolean ngc_incoming_download_allowed(final String groupId, final String msgIdHash, final String fileName,
                                                 final long size, @Nullable final String author)
    {
        if (is_ngc_incoming_stopped(groupId, msgIdHash))
        {
            return false;
        }
        if (GroupHiddenMembers.isHidden(groupId, author))
        {
            return is_ngc_manual_download_requested(groupId, msgIdHash);
        }
        if (is_ngc_waits_for_tap(groupId, msgIdHash))
        {
            return is_ngc_manual_download_requested(groupId, msgIdHash);
        }
        return KhandaqCommunity.fileComesByItself(groupId,
                                                  HelperFiletransfer.attachment_comes_by_itself(fileName, size))
               || is_ngc_manual_download_requested(groupId, msgIdHash);
    }

    /** The rule for the file of a group message, by its name, its size and its sender. */
    static boolean ngc_incoming_download_allowed(final GroupMessage m)
    {
        return (m != null) && ngc_incoming_download_allowed(m.group_identifier, m.msg_id_hash, m.file_name,
                                                            m.filesize,
                                                            (m.direction == 0) ? m.tox_group_peer_pubkey : null);
    }

    static boolean is_ngc_manual_download_requested(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        return ngc_manual_download_requested.contains(ngc_file_progress_key(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the transfer ids, in lower case, of the files of the
     * group {@code groupId} that a tap asked for in this run (mark_ngc_manual_download_requested).
     */
    static java.util.Set<String> ngc_manual_downloads_requested_in_group(final String groupId)
    {
        final java.util.Set<String> ids = new java.util.HashSet<>();
        if (groupId == null)
        {
            return ids;
        }
        final String prefix = ngc_file_progress_key(groupId, "");
        for (final String key : ngc_manual_download_requested)
        {
            if (key.startsWith(prefix))
            {
                ids.add(key.substring(prefix.length()));
            }
        }
        return ids;
    }

    static void touch_ngc_transfer_progress(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_transfer_last_progress_ts.put(ngc_file_progress_key(groupId, msgIdHash), System.currentTimeMillis());
    }

    static boolean is_ngc_transfer_stalled(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        if (is_ngc_file_transfer_failed(groupId, msgIdHash))
        {
            return true;
        }

        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final Long started = ngc_transfer_start_ts.get(key);
        if (started == null)
        {
            return false;
        }

        final Long last = ngc_transfer_last_progress_ts.get(key);
        final long ref = last != null ? last : started;
        return (System.currentTimeMillis() - ref) >= NGC_TRANSFER_STALL_MS;
    }

    static void kickstart_incoming_chunked_file_transfer(final GroupMessage message)
    {
        if (message == null || message.group_identifier == null || message.msg_id_hash == null)
        {
            return;
        }
        if (message.direction == 1)
        {
            return;
        }
        if (!NgcGroupFileTransfer.shouldUseChunkedTransfer(message.filesize))
        {
            return;
        }
        if (HelperFiletransfer.isGroupMessageMediaReady(message, null))
        {
            return;
        }
        if (is_ngc_file_transfer_failed(message.group_identifier, message.msg_id_hash)
            || NgcGroupFileTransfer.hasGivenUpReceive(message.group_identifier, message.msg_id_hash))
        {
            return;
        }
        // KHANDAQ (#120): never auto-pull when the attachment-download policy forbids it; a manual tap
        // sets the bypass marker first, so explicit downloads still proceed.
        if (!ngc_incoming_download_allowed(message))
        {
            return;
        }
        // KHANDAQ (GRP-28, rule 5): a row drawn asks as a retry does.
        if (!GroupFileRecordClient.asks(message))
        {
            return;
        }

        record_ngc_transfer_started(message.group_identifier, message.msg_id_hash);
        NgcGroupFileTransfer.prepareRetryReceive(message);
        NgcGroupFileTransfer.sendFileResendRequest(message);
        arm_ngc_incoming_file_timeout(message.group_identifier, message.msg_id_hash);
    }

    static boolean is_incoming_chunked_file_stalled(final GroupMessage message)
    {
        if (message == null || message.group_identifier == null || message.msg_id_hash == null)
        {
            return false;
        }
        // KHANDAQ (GRP-28, docs/LARGE-FILES.md section 5): a member's file of one packet reads so too, but for a row
        // of the history, whose bytes come as DESIGN-ngc-signed-history-sync.md section 12 says: one that nothing
        // brings in this run waits for a tap, which asks its sender (X-5).
        final boolean onePacket = !NgcGroupFileTransfer.shouldUseChunkedTransfer(message.filesize);
        if (message.direction == 1 || (onePacket && message.was_synced))
        {
            return false;
        }
        if (HelperFiletransfer.isGroupMessageMediaReady(message, null))
        {
            return false;
        }
        if (is_ngc_file_transfer_failed(message.group_identifier, message.msg_id_hash)
                || is_ngc_transfer_stalled(message.group_identifier, message.msg_id_hash))
        {
            return true;
        }

        final int pct = ngc_file_transfer_progress_percent(message.group_identifier, message.msg_id_hash);
        if (pct >= 0)
        {
            return false;
        }

        // KHANDAQ (inbox #69): a file this run asks for stalls by the clock of its asks, read above
        // (is_ngc_transfer_stalled), and the receive watchdog gives it up after a minute without a chunk. The age of
        // its message says nothing of an ask made after it: a tap on the file of an older message (Accept, Retry)
        // sent its request, and until the first chunk came its entry said "download interrupted". A file given up
        // asks no more by itself (kickstart_incoming_chunked_file_transfer), so its age counts again.
        // KHANDAQ (GRP-28): a file of one packet whose BEGIN is here (an assembly receives it) is asked for in this run
        // too: its sender sent it, or a tap asked for it (NgcGroupFileTransfer.prepareRetryReceive makes its assembly
        // again), and the receive watchdog asks for its chunk.
        if ((is_ngc_transfer_started(message.group_identifier, message.msg_id_hash)
             || (onePacket && NgcGroupFileTransfer.hasIncomingAssembly(message.group_identifier, message.msg_id_hash)))
            && !NgcGroupFileTransfer.hasGivenUpReceive(message.group_identifier, message.msg_id_hash))
        {
            return false;
        }

        final long ageMs = System.currentTimeMillis() - Math.max(message.rcvd_timestamp, message.sent_timestamp);
        return ageMs >= NGC_TRANSFER_STALL_MS;
    }

    static void clear_ngc_file_transfer_progress(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        ngc_file_transfer_progress.remove(key);
        ngc_file_transfer_bytes_done.remove(key);
    }

    private static final ConcurrentHashMap<String, Long> ngc_progress_refresh_ts = new ConcurrentHashMap<>();
    private static final long PROGRESS_REFRESH_MIN_INTERVAL_MS = 300L;
    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): the progress steps of one file, its bytes, speed and time left,
     * are drawn at most twice a second, as a person's file is (MainActivity.UPDATE_MESSAGES_NORMAL_MILLIS).
     */
    static final long PROGRESS_STEP_MIN_INTERVAL_MS = 500L;
    /** Appended to the key of a file in ngc_progress_refresh_ts for its progress steps (post_group_file_progress_refresh). */
    private static final String PROGRESS_STEP_KEY = "#step";

    /**
     * KHANDAQ (0.2.56): draws the row of a group file again now: its state changed (it waits for a member, or goes
     * again). Past the per-chunk throttle, which would otherwise eat a one-off change.
     */
    static void refresh_group_file_row(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        ngc_progress_refresh_ts.remove(ngc_file_progress_key(groupId, msgIdHash));
        post_group_file_progress_refresh(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (task 14): a step of the copy of our file to a group, made before its send while its row already
     * stands (GroupOutgoingCopy): the bar of the row follows it, throttled as the steps of a transfer are.
     */
    static void notify_group_file_prepare_progress(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        post_group_file_progress_refresh(groupId, msgIdHash, true);
    }

    private static void post_group_file_progress_refresh(final String groupId, final String msgIdHash)
    {
        post_group_file_progress_refresh(groupId, msgIdHash, false);
    }

    /**
     * KHANDAQ (beta 2026-11-20): progressOnly is a step of a transfer under way, which redraws the progress of
     * the row alone (MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS), as a 1:1 transfer does since #181. Every step
     * used to draw the whole row, and the whole row puts the picture of a photo or a video back: the preview of
     * a video being sent went blank and came back about twice a second (Khandaq Testers, Android, 8240).
     * Anything else (it went, it waits, it failed, it goes again) is drawn whole. The two are throttled apart,
     * so that a step cannot eat the change of state that comes right after it.
     */
    private static void post_group_file_progress_refresh(final String groupId, final String msgIdHash,
                                                         final boolean progressOnly)
    {
        if (main_handler_s == null)
        {
            return;
        }
        // Throttle per-chunk UI refreshes — rebinding the row on every chunk reloads the thumbnail and flickers.
        final String refreshKey = ngc_file_progress_key(groupId, msgIdHash) + (progressOnly ? PROGRESS_STEP_KEY : "");
        final long nowRefresh = System.currentTimeMillis();
        final Long lastRefresh = ngc_progress_refresh_ts.get(refreshKey);
        final long minInterval = progressOnly ? PROGRESS_STEP_MIN_INTERVAL_MS : PROGRESS_REFRESH_MIN_INTERVAL_MS;
        if (lastRefresh != null && (nowRefresh - lastRefresh) < minInterval)
        {
            return;
        }
        ngc_progress_refresh_ts.put(refreshKey, nowRefresh);
        main_handler_s.post(() ->
        {
            try
            {
                if (MainActivity.group_message_list_fragment == null)
                {
                    return;
                }
                if (!groupId.equalsIgnoreCase(MainActivity.group_message_list_fragment.current_group_id))
                {
                    return;
                }
                MainActivity.group_message_list_fragment.refresh_file_progress_by_hash(msgIdHash, progressOnly);
            }
            catch (Exception ignored)
            {
            }
        });
    }

    static void notify_group_file_send_progress(final String groupId, final String msgIdHash,
                                                final int chunksDone, final int chunksTotal)
    {
        if (groupId == null || msgIdHash == null || chunksTotal <= 0)
        {
            return;
        }
        final GroupMessage message = find_group_message_by_msg_id_hash(groupId, msgIdHash);
        final long bytesTotal = (message != null && message.filesize > 0L)
                ? message.filesize
                : (long) chunksTotal * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        final long bytesDone = Math.min(bytesTotal,
                (long) chunksDone * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX);
        notify_group_file_send_progress_bytes(groupId, msgIdHash, bytesDone, bytesTotal);
    }

    static void notify_group_file_recv_progress(final String groupId, final String msgIdHash,
                                                final int chunksDone, final int chunksTotal)
    {
        if (groupId == null || msgIdHash == null || chunksTotal <= 0)
        {
            return;
        }
        final GroupMessage message = find_group_message_by_msg_id_hash(groupId, msgIdHash);
        final long bytesTotal = (message != null && message.filesize > 0L)
                ? message.filesize
                : (long) chunksTotal * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
        final long bytesDone = Math.min(bytesTotal,
                (long) chunksDone * NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX);
        notify_group_file_recv_progress_bytes(groupId, msgIdHash, bytesDone, bytesTotal);
    }

    static void notify_group_file_send_progress_bytes(final String groupId, final String msgIdHash,
                                                      final long bytesDone, final long bytesTotal)
    {
        if (groupId == null || msgIdHash == null || bytesTotal <= 0L)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final long clampedDone = Math.max(0L, Math.min(bytesDone, bytesTotal));
        ngc_file_transfer_bytes_done.put(key, clampedDone);
        final int percent = (int) Math.min(100L, (100L * clampedDone) / bytesTotal);
        set_ngc_file_transfer_progress(groupId, msgIdHash, percent);
        touch_ngc_transfer_progress(groupId, msgIdHash);
        if (percent >= 100)
        {
            mark_ngc_outgoing_send_complete(groupId, msgIdHash);
            clear_ngc_file_transfer_progress(groupId, msgIdHash);
        }
    }

    static void notify_group_file_recv_progress_bytes(final String groupId, final String msgIdHash,
                                                      final long bytesDone, final long bytesTotal)
    {
        if (groupId == null || msgIdHash == null || bytesTotal <= 0L)
        {
            return;
        }
        final String key = ngc_file_progress_key(groupId, msgIdHash);
        final long clampedDone = Math.max(0L, Math.min(bytesDone, bytesTotal));
        ngc_file_transfer_bytes_done.put(key, clampedDone);
        final int percent = (int) Math.min(100L, (100L * clampedDone) / bytesTotal);
        set_ngc_file_transfer_progress(groupId, msgIdHash, percent);
        touch_ngc_transfer_progress(groupId, msgIdHash);
        if (percent >= 100)
        {
            clear_ngc_file_transfer_progress(groupId, msgIdHash);
        }
        post_group_file_progress_refresh(groupId, msgIdHash, percent < 100);
    }

    static boolean group_incoming_file_exists(final String groupId, final String msgIdHash)
    {
        return find_group_message_by_msg_id_hash(groupId, msgIdHash) != null;
    }

    /**
     * KHANDAQ (task 48, PWR-03): the letters of a file's id whose cases {@link #find_group_message_by_msg_id_hash}
     * reads apart, at most: a range of the index of the ids for each case, 16 at most.
     */
    static final int MSG_ID_HASH_CASED_LETTERS = 4;

    /**
     * A row of the group whose file has this id, ignoring case; of two, the one stored first. KHANDAQ (task 48,
     * PWR-03): it read every row of the group to compare their ids (index_group_identifier_on_GroupMessage), at each
     * BEGIN of a file, at its end, for each file a member who came back is a source of. An id of hex digits is read in
     * the index of the ids now: a stored id equal to it ignoring case begins with one of the cases of its first
     * characters, up to its fourth letter and the digits after it (a hex digit equals, ignoring case, only the same
     * digit in either case), so each case is a range of the index, and the rows of the ranges are compared as before.
     * An id of anything else is looked up as before, through the whole group.
     */
    static GroupMessage find_group_message_by_msg_id_hash(final String groupId, final String msgIdHash)
    {
        if ((groupId == null) || (msgIdHash == null) || msgIdHash.isEmpty())
        {
            return null;
        }
        if (!is_hex_text(msgIdHash))
        {
            return find_group_message_by_msg_id_hash_in_group(groupId, msgIdHash);
        }

        try
        {
            GroupMessage found = null;
            for (final String beginning : msg_id_hash_cased_beginnings(msgIdHash))
            {
                final List<GroupMessage> list = orma.selectFromGroupMessage().
                        group_identifierWithHashEq(groupId.toLowerCase(Locale.ROOT)).
                        msg_id_hashGe(beginning).
                        msg_id_hashLt(text_after_beginning(beginning)).
                        toList();
                if (list == null)
                {
                    continue;
                }
                for (final GroupMessage gm : list)
                {
                    if ((gm.msg_id_hash != null) && msgIdHash.equalsIgnoreCase(gm.msg_id_hash)
                        && ((found == null) || (gm.id < found.id)))
                    {
                        found = gm;
                    }
                }
            }
            return found;
        }
        catch (Exception ignored)
        {
        }

        return null;
    }

    /** Whether {@code text} has hex digits only, of either case. */
    private static boolean is_hex_text(final String text)
    {
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (!(((c >= '0') && (c <= '9')) || ((c >= 'a') && (c <= 'f')) || ((c >= 'A') && (c <= 'F'))))
            {
                return false;
            }
        }
        return true;
    }

    /**
     * The first characters of a hex id up to its {@link #MSG_ID_HASH_CASED_LETTERS}th letter and the digits after it,
     * in each case of their letters.
     */
    static List<String> msg_id_hash_cased_beginnings(final String hex)
    {
        int end = 0;
        int letters = 0;
        while (end < hex.length())
        {
            if (hex.charAt(end) > '9')
            {
                if (letters == MSG_ID_HASH_CASED_LETTERS)
                {
                    break;
                }
                letters++;
            }
            end++;
        }
        final char[] lower = hex.substring(0, end).toLowerCase(Locale.ROOT).toCharArray();
        final List<String> beginnings = new ArrayList<>(1 << letters);
        for (int cases = 0; cases < (1 << letters); cases++)
        {
            final char[] beginning = lower.clone();
            int letter = 0;
            for (int i = 0; i < beginning.length; i++)
            {
                if (beginning[i] > '9')
                {
                    if ((cases & (1 << letter)) != 0)
                    {
                        beginning[i] = (char) (beginning[i] - ('a' - 'A'));
                    }
                    letter++;
                }
            }
            beginnings.add(new String(beginning));
        }
        return beginnings;
    }

    /** The first text past every text that begins with {@code beginning}: its last character one higher. */
    private static String text_after_beginning(final String beginning)
    {
        final int last = beginning.length() - 1;
        return beginning.substring(0, last) + (char) (beginning.charAt(last) + 1);
    }

    /** {@link #find_group_message_by_msg_id_hash} as it was: every row of the group, compared ignoring case. */
    private static GroupMessage find_group_message_by_msg_id_hash_in_group(final String groupId,
                                                                           final String msgIdHash)
    {
        try
        {
            final List<GroupMessage> list = orma.selectFromGroupMessage().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    toList();
            if (list == null)
            {
                return null;
            }

            for (GroupMessage gm : list)
            {
                if ((gm.msg_id_hash != null) && msgIdHash.equalsIgnoreCase(gm.msg_id_hash))
                {
                    return gm;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        return null;
    }

    private static boolean should_notify_incoming_group_file(final String groupId, final String peerPubkey,
                                                             final GroupDB groupDb)
    {
        // KHANDAQ (2026-11-20, notification parity): the chat on screen is no longer asked here. Its message gets
        // the short sound and nothing posted from show_msg_notification, as a file of a contact whose chat is open.
        try
        {
            if ((groupDb != null) && ChatMute.isMutedNow(groupDb.muted_until))
            {
                return false;
            }
            if (group_notification_silent_peer_get(groupId, peerPubkey))
            {
                return false;
            }
            // KHANDAQ (parity GRP-09, GRP-08; docs/DESIGN-group-mentions-hidden.md): a file of a member hidden here is
            // heard by nobody; with Only when someone mentions you no file is, as a file mentions nobody, but the
            // group on screen keeps its message_in.
            if (GroupHiddenMembers.isHidden(groupId, peerPubkey))
            {
                return false;
            }
            if (GroupAttention.switchQuietsNow(GroupAttention.Kind.FILE, false)
                && !HelperMsgNotification.is_viewing_group_chat(groupId))
            {
                return false;
            }
        }
        catch (Exception ignored)
        {
            return false;
        }

        return true;
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): whether a file of another member whose caption mentions us is
     * told, as a text that mentions us is: through the mutes of the group and of that member where a mention breaks a
     * mute (KhandaqCommunity.mentionBreaksMute), and with Only when someone mentions you on; never for a member hidden
     * here.
     */
    private static boolean should_notify_incoming_group_file_mention(final String groupId, final String peerPubkey,
                                                                     final GroupDB groupDb)
    {
        try
        {
            final boolean muted = (groupDb != null) && ChatMute.isMutedNow(groupDb.muted_until);
            if ((muted || group_notification_silent_peer_get(groupId, peerPubkey))
                && !KhandaqCommunity.mentionBreaksMute(groupId, muted))
            {
                return false;
            }
            return !GroupHiddenMembers.isHidden(groupId, peerPubkey);
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (16.12.2026): the role a row of a member's message keeps, for the line of its author while that member is
     * not in the group's list (AirFileEntry.authorRole): its live role by its key, else -1. A row of a file kept none,
     * so it held the 0 of an int, TOX_GROUP_ROLE_FOUNDER, and a member's photo said "founder" after a restart until
     * the group was back; a text keeps its live role since before.
     */
    static int member_role_for_row(final long group_number, final String peer_pubkey)
    {
        if ((group_number < 0) || TextUtils.isEmpty(peer_pubkey))
        {
            return -1;
        }
        try
        {
            final long peer_id = MainActivity.tox_group_peer_by_public_key(group_number, peer_pubkey);
            if (peer_id >= 0)
            {
                final int role = tox_group_peer_get_role(group_number, peer_id);
                if (AirGroupModel.isKnownRole(role))
                {
                    return role;
                }
            }
        }
        catch (Throwable ignored)
        {
            // No toxcore here, or the member is not in the group: no role.
        }
        return -1;
    }

    /**
     * KHANDAQ (MSG-24, DESIGN-forward-multi.md section 3): the name a member's file came with, as its BEGIN said it
     * (asm.displayFilename, raw off the wire, which only a forward's name takes, never a path); null when it said
     * none. GroupMessage.file_name keeps the name the file is kept under here.
     */
    static String came_with_name(final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        return ((asm == null) || (asm.displayFilename == null) || asm.displayFilename.isEmpty()) ? null
                                                                                                 : asm.displayFilename;
    }

    static void update_incoming_group_file_metadata(final GroupMessage existing,
                                                  final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        if (existing == null || asm == null)
        {
            return;
        }

        final String displayName = (asm.displayFilename != null && !asm.displayFilename.isEmpty())
                ? asm.displayFilename : asm.filename;
        // KHANDAQ (security): store the SANITISED name, never the peer's raw one. displayFilename
        // comes straight off the wire (resolveDisplayFilename does no filtering), and file_name is
        // later concatenated into a path — send_ngch_syncfile reads path_name + "/" + file_name and
        // ships those bytes to a peer, and the export action uses it on both sides of a copy. So a
        // name like ../../<something> read a file outside the group directory and sent it out.
        // The raw name is still what the user sees: it stays in the message text.
        existing.file_name = HelperFiletransfer.sanitised_stored_filename(asm, displayName);
        existing.file_name_came = came_with_name(asm);
        existing.text = HelperFiletransfer.buildOutgoingFileMessageText(context_s, displayName, asm.totalSize);
        existing.filesize = asm.totalSize;
        if (asm.outPath != null)
        {
            existing.filename_fullpath = asm.outPath;
        }

        try
        {
            // KHANDAQ (P0, 0.2.112): the name it is kept under, cleaned above, as a new row has it.
            orma.updateGroupMessage().idEq(existing.id).
                    file_name(existing.file_name).
                    file_name_came(existing.file_name_came).
                    text(existing.text).
                    filesize(existing.filesize).
                    filename_fullpath(existing.filename_fullpath).
                    execute();
        }
        catch (Exception ignored)
        {
        }

        post_group_file_progress_refresh(existing.group_identifier, existing.msg_id_hash);
    }

    static void handle_incoming_group_file_begin(final long groupNumber, final long peerId,
                                                 final String groupId, final byte[] msgId,
                                                 final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
        // KHANDAQ (tester 21.11, 8256/8261): a file deleted here gets no row, and no notification, when it comes again.
        if (HelperMessageDelete.isDeletedGroupFile(groupId, asm.senderPubkey, msgIdHex))
        {
            HelperGeneric.logI(TAG, "handle_incoming_group_file_begin: deleted here, no row");
            return;
        }
        set_ngc_file_transfer_progress(groupId, msgIdHex, 0);
        clear_ngc_file_transfer_failed(groupId, msgIdHex);

        if (group_incoming_file_exists(groupId, msgIdHex))
        {
            return;
        }

        final String displayName = (asm.displayFilename != null && !asm.displayFilename.isEmpty())
                ? asm.displayFilename : asm.filename;

        try
        {
            if (tox_group_self_get_peer_id(groupNumber) == peerId)
            {
                return;
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            // KHANDAQ: prefer the sender pubkey captured at transfer start. peerId is volatile and may
            // have been reassigned to another peer (or self) by completion time → wrong attribution.
            final String peer_pubkey = (asm.senderPubkey != null && !asm.senderPubkey.isEmpty())
                    ? asm.senderPubkey
                    : tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            final GroupMessage m = new GroupMessage();
            m.is_new = true;
            m.tox_group_peer_pubkey = peer_pubkey;
            m.direction = 0;
            // KHANDAQ (16.12.2026): the member's role by its key, -1 when it is not in the group now (member_role_for_row).
            m.tox_group_peer_role = member_role_for_row(groupNumber, peer_pubkey);
            m.TOX_MESSAGE_TYPE = 0;
            m.read = false;
            m.private_message = 0;
            m.group_identifier = groupId.toLowerCase(Locale.ROOT);
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
            // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): dated by when its first BEGIN says it was sent.
            NgcGroupFileTransfer.dateTheirFile(m, asm.sentMs, System.currentTimeMillis());
            m.text = HelperFiletransfer.buildOutgoingFileMessageText(context_s, displayName, asm.totalSize);
            m.was_synced = false;
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            m.path_name = VFS_PREFIX + VFS_FILE_DIR + "/" + m.group_identifier + "/";
            // KHANDAQ (security): store the SANITISED name, never the peer's raw one. displayFilename
            // comes straight off the wire (resolveDisplayFilename does no filtering), and file_name is
            // later concatenated into a path — send_ngch_syncfile reads path_name + "/" + file_name and
            // ships those bytes to a peer, and the export action uses it on both sides of a copy. So a
            // name like ../../<something> read a file outside the group directory and sent it out.
            // The raw name is still what the user sees: it stays in the message text.
            m.file_name = HelperFiletransfer.sanitised_stored_filename(asm, displayName);
            m.file_name_came = came_with_name(asm);
            m.filename_fullpath = asm.outPath;
            m.storage_frame_work = false;
            m.filesize = asm.totalSize;
            m.msg_id_hash = msgIdHex;
            m.message_id_tox = "";
            try
            {
                ensure_group_peer_recorded(groupId, groupNumber, peer_pubkey, null);
                m.tox_group_peername = group_peer_name_to_keep(m.group_identifier, peer_pubkey, peerId);
            }
            catch (Exception ignored)
            {
            }

            final boolean viewing = (group_message_list_activity != null)
                    && group_message_list_activity.get_current_group_id().equalsIgnoreCase(groupId);
            final long row_id = insert_into_group_message_db(m, viewing);
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of its BEGIN, written with
            // its row, before the row is told, from the member whose BEGIN brought it.
            GroupBeginCaption.fromBegin(m, row_id, asm.caption, asm.captionFrom);
            // KHANDAQ (2026-11-20, notification parity): a file of another member is told when its row appears, as
            // a file of a contact is when it is offered (MainActivity). It was told when its last chunk was in: a
            // video took minutes before anyone heard of it, and in Khandaq Community, where a file of another
            // member waits for a tap (KhandaqCommunity.fileComesByItself), it was never told at all.
            // KHANDAQ (task 31; the audit of MSG-34, 3c): not one that was not stored or came after its end.
            if (AutoDeleteGroup.fileTold(groupId, row_id))
            {
                notify_incoming_group_file(groupId, m, displayName);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handle_incoming_group_file_begin:EE:" + e.getMessage());
        }
    }

    /** The notification of a file of another member, under the mutes of the group and of that member. */
    static void notify_incoming_group_file(final String groupId, final GroupMessage m, final String displayName)
    {
        GroupDB groupDb = null;
        try
        {
            groupDb = (GroupDB) orma.selectFromGroupDB().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    toList().get(0);
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a file whose caption mentions us is told as a text that
        // mentions us is.
        final boolean mentionsUs = GroupBeginCaption.mentionsUs(m);
        if (mentionsUs ? !should_notify_incoming_group_file_mention(groupId, m.tox_group_peer_pubkey, groupDb)
                       : !should_notify_incoming_group_file(groupId, m.tox_group_peer_pubkey, groupDb))
        {
            return;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 67): nor a file of a topic muted here, but for one
        // whose caption mentions us.
        if (ForumTopicNotify.holdsBack(groupId, m.forum_topic, mentionsUs))
        {
            return;
        }
        // KHANDAQ (0.2.64): the file's kind in words, as for a file of one person (MainActivity).
        // KHANDAQ (0.2.69, group message wakes): with the event key a wake for the file carried (gf:).
        // KHANDAQ (GRP-24): told as it came, as before; the time it was sent dates its row only.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): in the notification of its place.
        change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m),
                                (groupDb != null) ? groupDb.name : null,
                                HelperMsgNotification.media_label_for_filename(context_s, displayName),
                                m.rcvd_timestamp, m.tox_group_peer_pubkey, PushPreviewSeen.forGroupFile(m.msg_id_hash));
    }

    /** The copy of a file put together for a row deleted while it came. */
    private static void delete_received_group_file_copy(@Nullable final String out_path)
    {
        if (TextUtils.isEmpty(out_path))
        {
            return;
        }
        try
        {
            if (HelperFiletransfer.isIocipherVirtualPath(out_path))
            {
                new info.guardianproject.iocipher.File(out_path).delete();
            }
            else
            {
                new java.io.File(out_path).delete();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "delete_received_group_file_copy:EE:" + e.getMessage());
        }
    }

    static void handle_incoming_group_file_complete(final long groupNumber, final long peerId,
                                                    final NgcGroupFileTransfer.IncomingAssembly asm)
    {
        try
        {
            final String group_id = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            if (group_id == null)
            {
                return;
            }

            final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), true);
            clear_ngc_file_transfer_progress(asm.groupId, msgIdHex);
            disarm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
            clear_ngc_file_transfer_failed(asm.groupId, msgIdHex);
            clear_ngc_manual_download_requested(asm.groupId, msgIdHex); // KHANDAQ #120: one-shot bypass consumed

            final String displayName = (asm.displayFilename != null && !asm.displayFilename.isEmpty())
                    ? asm.displayFilename : asm.filename;

            final GroupMessage existing = find_group_message_by_msg_id_hash(asm.groupId, msgIdHex);
            if (existing != null)
            {
                // KHANDAQ (security): store the SANITISED name, never the peer's raw one. displayFilename
                // comes straight off the wire (resolveDisplayFilename does no filtering), and file_name is
                // later concatenated into a path — send_ngch_syncfile reads path_name + "/" + file_name and
                // ships those bytes to a peer, and the export action uses it on both sides of a copy. So a
                // name like ../../<something> read a file outside the group directory and sent it out.
                // The raw name is still what the user sees: it stays in the message text.
                existing.file_name = HelperFiletransfer.sanitised_stored_filename(asm, displayName);
                existing.file_name_came = came_with_name(asm);
                existing.text = HelperFiletransfer.buildOutgoingFileMessageText(context_s, displayName, asm.totalSize);
                existing.filesize = asm.totalSize;
                if (asm.outPath != null && !asm.outPath.isEmpty())
                {
                    existing.filename_fullpath = asm.outPath;
                }
                try
                {
                    // KHANDAQ (GRP-29, rule 5): the key of a row nobody confirmed is what the member who relayed it
                    // put there. As for a row of the history sync (audit F-6), it goes into the members' table only
                    // while toxcore lists it in the group: else the member who relayed it would put a member there.
                    if (existing.TRIFA_SYNC_TYPE
                        != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value
                        || get_group_peernum_from_peer_pubkey(group_id, existing.tox_group_peer_pubkey) >= 0)
                    {
                        ensure_group_peer_recorded(group_id, groupNumber, existing.tox_group_peer_pubkey, null);
                    }
                    final String livePeerName = tox_group_peer_get_raw_name(existing.group_identifier,
                            existing.tox_group_peer_pubkey, -1L);
                    if (!TextUtils.isEmpty(livePeerName))
                    {
                        existing.tox_group_peername = livePeerName;
                    }
                }
                catch (Exception ignored)
                {
                }
                try
                {
                    // KHANDAQ (P0, 0.2.112): the name it is kept under, cleaned above, as a new row has it.
                    orma.updateGroupMessage().idEq(existing.id).
                            file_name(existing.file_name).
                            file_name_came(existing.file_name_came).
                            text(existing.text).
                            filesize(existing.filesize).
                            filename_fullpath(existing.filename_fullpath).
                            tox_group_peername(existing.tox_group_peername).
                            execute();
                }
                catch (Exception ignored)
                {
                }

                if ((group_message_list_activity != null)
                    && group_message_list_activity.get_current_group_id().equalsIgnoreCase(existing.group_identifier)
                    && (MainActivity.group_message_list_fragment != null)
                    && (MainActivity.group_message_list_fragment.adapter != null)
                    && main_handler_s != null)
                {
                    // KHANDAQ (audit): this runs on the tox iterate/callback thread — the RecyclerView
                    // adapter must only be touched on the UI thread. Post it (re-check on arrival).
                    final String hex = msgIdHex;
                    main_handler_s.post(() -> {
                        try
                        {
                            if (MainActivity.group_message_list_fragment != null
                                && MainActivity.group_message_list_fragment.adapter != null)
                            {
                                MainActivity.group_message_list_fragment.adapter.remove_placeholder_by_msg_id_hash(hex);
                                MainActivity.group_message_list_fragment.refresh_file_progress_by_hash(hex);
                            }
                        }
                        catch (Exception ignored)
                        {
                        }
                    });
                }

                // KHANDAQ (2026-11-20, notification parity): no notification at the end of a file whose row was
                // there already. The row told of it when it appeared (handle_incoming_group_file_begin); or the
                // person tapped to fetch it; or it came from history, which decides on its own notification.

                HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
                HelperFriend.add_all_friends_clear_wrapper(0);
                return;
            }

            // KHANDAQ: prefer the sender pubkey captured at transfer start. peerId is volatile and may
            // have been reassigned to another peer (or self) by completion time → wrong attribution.
            final String peer_pubkey = (asm.senderPubkey != null && !asm.senderPubkey.isEmpty())
                    ? asm.senderPubkey
                    : tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            // KHANDAQ (tester 21.11, 8256/8261): its row was deleted here while it came: the copy put together goes.
            if (HelperMessageDelete.isDeletedGroupFile(group_id, peer_pubkey, msgIdHex))
            {
                HelperGeneric.logI(TAG, "handle_incoming_group_file_complete: deleted here, copy removed");
                delete_received_group_file_copy(asm.outPath);
                return;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor one that an entry of the group's
            // moderation keeps out now, one taken while it came included: the copy put together goes too.
            if (!GroupModeration.admitsLive(group_id, peer_pubkey, GroupModerationRules.WHAT_FILE, msgIdHex))
            {
                delete_received_group_file_copy(asm.outPath);
                return;
            }
            final GroupMessage m = new GroupMessage();
            m.is_new = true;
            m.tox_group_peer_pubkey = peer_pubkey;
            m.direction = 0;
            // KHANDAQ (16.12.2026): the member's role by its key, -1 when it is not in the group now (member_role_for_row).
            m.tox_group_peer_role = member_role_for_row(groupNumber, peer_pubkey);
            m.TOX_MESSAGE_TYPE = 0;
            m.read = false;
            m.private_message = 0;
            m.group_identifier = group_id.toLowerCase(Locale.ROOT);
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
            // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): dated by when its first BEGIN says it was sent.
            NgcGroupFileTransfer.dateTheirFile(m, asm.sentMs, System.currentTimeMillis());
            m.text = HelperFiletransfer.buildOutgoingFileMessageText(context_s, displayName, asm.totalSize);
            m.was_synced = false;
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            m.path_name = VFS_PREFIX + VFS_FILE_DIR + "/" + m.group_identifier + "/";
            // KHANDAQ (security): store the SANITISED name, never the peer's raw one. displayFilename
            // comes straight off the wire (resolveDisplayFilename does no filtering), and file_name is
            // later concatenated into a path — send_ngch_syncfile reads path_name + "/" + file_name and
            // ships those bytes to a peer, and the export action uses it on both sides of a copy. So a
            // name like ../../<something> read a file outside the group directory and sent it out.
            // The raw name is still what the user sees: it stays in the message text.
            m.file_name = HelperFiletransfer.sanitised_stored_filename(asm, displayName);
            m.file_name_came = came_with_name(asm);
            m.filename_fullpath = asm.outPath;
            m.storage_frame_work = false;
            m.filesize = asm.totalSize;
            m.msg_id_hash = msgIdHex;
            m.message_id_tox = "";

            if (group_message_list_activity != null
                    && group_message_list_activity.get_current_group_id().equalsIgnoreCase(m.group_identifier)
                    && MainActivity.group_message_list_fragment != null
                    && MainActivity.group_message_list_fragment.adapter != null
                    && main_handler_s != null)
            {
                // KHANDAQ (audit): off the tox thread — hop the adapter mutation to the UI thread.
                final String hex2 = m.msg_id_hash;
                main_handler_s.post(() -> {
                    try
                    {
                        if (MainActivity.group_message_list_fragment != null
                            && MainActivity.group_message_list_fragment.adapter != null)
                        {
                            MainActivity.group_message_list_fragment.adapter.remove_placeholder_by_msg_id_hash(hex2);
                        }
                    }
                    catch (Exception ignored)
                    {
                    }
                });
            }

            try
            {
                ensure_group_peer_recorded(group_id, groupNumber, peer_pubkey, null);
                m.tox_group_peername = group_peer_name_to_keep(m.group_identifier, peer_pubkey, -1L);
            }
            catch (Exception ignored)
            {
            }

            GroupDB groupDb = null;
            try
            {
                groupDb = (GroupDB) orma.selectFromGroupDB().
                        group_identifierEq(group_id.toLowerCase()).
                        toList().get(0);
            }
            catch (Exception ignored)
            {
            }

            final boolean viewing = (group_message_list_activity != null)
                    && group_message_list_activity.get_current_group_id().equalsIgnoreCase(m.group_identifier);

            final long row_id;
            if (viewing)
            {
                row_id = insert_into_group_message_db(m, true);
            }
            else
            {
                row_id = insert_into_group_message_db(m, false);
            }

            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of its BEGIN, written with
            // its row, from the member whose BEGIN brought it; a file whose caption mentions us is told as a text that
            // mentions us is.
            GroupBeginCaption.fromBegin(m, row_id, asm.caption, asm.captionFrom);
            final boolean mentionsUs = GroupBeginCaption.mentionsUs(m);
            // KHANDAQ (task 31; the audit of MSG-34, 3c): not one that was not stored or came after its end.
            if ((mentionsUs ? should_notify_incoming_group_file_mention(group_id, peer_pubkey, groupDb)
                            : should_notify_incoming_group_file(group_id, peer_pubkey, groupDb))
                && AutoDeleteGroup.fileTold(group_id, row_id))
            {
                String groupname = null;
                try
                {
                    if (groupDb != null)
                    {
                        groupname = group_display_text(groupDb.name); // docs/NAMES.md §8
                    }
                }
                catch (Exception ignored)
                {
                }
                // KHANDAQ (0.2.64): the file's kind in words, as for a file of one person (MainActivity).
                // KHANDAQ (0.2.69, group message wakes): with the event key a wake for the file carried (gf:).
                // KHANDAQ (GRP-24): told as it came, as before; the time it was sent dates its row only.
                // KHANDAQ (GRP-16, rule 61): in the notification of its place; rule 67: none for a file of a topic
                // muted here, but for one whose caption mentions us.
                if (!ForumTopicNotify.holdsBack(group_id, m.forum_topic, mentionsUs))
                {
                    change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m),
                                            groupname,
                                            HelperMsgNotification.media_label_for_filename(context_s, displayName),
                                            m.rcvd_timestamp, m.tox_group_peer_pubkey,
                                            PushPreviewSeen.forGroupFile(m.msg_id_hash));
                }
            }

            HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
            HelperFriend.add_all_friends_clear_wrapper(0);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handle_incoming_group_file_complete:EE:" + e.getMessage());
        }
    }

    static boolean is_probable_video_file(final String filename, final String mime)
    {
        if ((mime != null) && (mime.startsWith("video/")))
        {
            return true;
        }

        if (filename == null)
        {
            return false;
        }

        final String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".3gp") || lower.endsWith(".webm") ||
               lower.endsWith(".mkv") || lower.endsWith(".mov") || lower.endsWith(".m4v") ||
               lower.endsWith(".avi");
    }

    static boolean shrink_group_outgoing_file(final Context c, final Uri uri, final String filename,
                                              final MessageListActivity.outgoing_file_wrapped ofw)
    {
        String mime = null;
        try
        {
            if ((c != null) && (uri != null))
            {
                mime = c.getContentResolver().getType(uri);
            }
        }
        catch (Exception ignored)
        {
        }

        if (is_probable_video_file(filename, mime))
        {
            return shrink_video_file_for_ngc(ofw);
        }

        shrink_image_file(c, ofw);
        try
        {
            final java.io.File ff1 = new java.io.File(ofw.filepath_wrapped + "/" + ofw.filename_wrapped);
            return ff1.length() <= TOX_MAX_NGC_FILESIZE;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    private static int find_track_index(final MediaExtractor extractor, final String prefix)
    {
        for (int i = 0; i < extractor.getTrackCount(); i++)
        {
            final MediaFormat format = extractor.getTrackFormat(i);
            final String mime = format.getString(MediaFormat.KEY_MIME);
            if ((mime != null) && (mime.startsWith(prefix)))
            {
                return i;
            }
        }
        return -1;
    }

    private static void copy_track_samples(final MediaExtractor extractor, final MediaMuxer muxer,
                                           final int muxer_track_index, final long max_pts_us)
    {
        final ByteBuffer buffer = ByteBuffer.allocate(512 * 1024);
        final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

        while (true)
        {
            final int sampleSize = extractor.readSampleData(buffer, 0);
            if (sampleSize < 0)
            {
                break;
            }

            final long sampleTime = extractor.getSampleTime();
            if (sampleTime > max_pts_us)
            {
                break;
            }

            bufferInfo.offset = 0;
            bufferInfo.size = sampleSize;
            bufferInfo.presentationTimeUs = sampleTime;
            bufferInfo.flags = extractor.getSampleFlags();
            muxer.writeSampleData(muxer_track_index, buffer, bufferInfo);
            extractor.advance();
        }
    }

    private static boolean trim_video_to_duration(final File src, final File dst, final long max_duration_ms,
                                                  final boolean include_audio)
    {
        if (dst.exists())
        {
            dst.delete();
        }

        MediaExtractor extractor = null;
        MediaMuxer muxer = null;
        try
        {
            extractor = new MediaExtractor();
            extractor.setDataSource(src.getAbsolutePath());

            final int video_track = find_track_index(extractor, "video/");
            if (video_track < 0)
            {
                return false;
            }

            int audio_track = -1;
            if (include_audio)
            {
                audio_track = find_track_index(extractor, "audio/");
            }

            muxer = new MediaMuxer(dst.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            extractor.selectTrack(video_track);
            final int out_video = muxer.addTrack(extractor.getTrackFormat(video_track));
            extractor.unselectTrack(video_track);

            int out_audio = -1;
            if (audio_track >= 0)
            {
                extractor.selectTrack(audio_track);
                out_audio = muxer.addTrack(extractor.getTrackFormat(audio_track));
                extractor.unselectTrack(audio_track);
            }

            muxer.start();
            final long max_pts_us = max_duration_ms * 1000L;

            extractor.selectTrack(video_track);
            copy_track_samples(extractor, muxer, out_video, max_pts_us);
            extractor.unselectTrack(video_track);

            if (out_audio >= 0)
            {
                extractor.selectTrack(audio_track);
                copy_track_samples(extractor, muxer, out_audio, max_pts_us);
                extractor.unselectTrack(audio_track);
            }

            muxer.stop();
            return dst.exists() && (dst.length() > 0);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "trim_video_to_duration:EE:" + e.getMessage());
            return false;
        }
        finally
        {
            if (muxer != null)
            {
                try
                {
                    muxer.release();
                }
                catch (Exception ignored)
                {
                }
            }
            if (extractor != null)
            {
                extractor.release();
            }
            if (dst.exists() && (dst.length() < 1))
            {
                dst.delete();
            }
        }
    }

    static boolean shrink_video_file_for_ngc(final MessageListActivity.outgoing_file_wrapped ofw)
    {
        try
        {
            final java.io.File src = new java.io.File(ofw.filepath_wrapped + "/" + ofw.filename_wrapped);
            HelperGeneric.logI(TAG, "shrink_video_file_for_ngc:fsize_before=" + src.length());

            if (src.length() <= TOX_MAX_NGC_FILESIZE)
            {
                return true;
            }

            final long[] durations_ms = new long[]{5000, 3000, 2000, 1000, 700, 500, 300, 200, 100};
            final java.io.File tmp = new java.io.File(ofw.filepath_wrapped,
                    "ngc_vid_" + System.currentTimeMillis() + ".mp4");

            for (final long duration_ms : durations_ms)
            {
                // KHANDAQ (#F3): keep the AUDIO track when shrinking a group video to fit the NGC
                // size cap. It used to strip audio (include_audio=false) → recipients got a silent
                // clip ("can't hear the video joke"). Audio is cheap; the duration ladder below just
                // trims to a shorter length that still fits WITH sound.
                if (trim_video_to_duration(src, tmp, duration_ms, true))
                {
                    if ((tmp.length() > 0) && (tmp.length() <= TOX_MAX_NGC_FILESIZE))
                    {
                        io_file_copy(tmp, src);
                        tmp.delete();
                        HelperGeneric.logI(TAG, "shrink_video_file_for_ngc:fsize_after=" + src.length());
                        return true;
                    }
                }
                if (tmp.exists())
                {
                    tmp.delete();
                }
            }

            HelperGeneric.logI(TAG, "shrink_video_file_for_ngc:failed");
            return false;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "shrink_video_file_for_ngc:EE:" + e.getMessage());
            return false;
        }
    }

    static void shrink_image_file(Context c, MessageListActivity.outgoing_file_wrapped ofw)
    {
        try
        {
            java.io.File ff1 = new java.io.File(ofw.filepath_wrapped + "/" + ofw.filename_wrapped);
            HelperGeneric.logI(TAG, "shrink_image_file:fsize_before=" + ff1.length());

            long new_len = ff1.length();
            int max_width = 800;
            java.io.File ff2 = null;

            final int[] qualityies = new int[]{70, 50, 30, 10, 4, 2, 1, 0};
            int count = 0;
            int quality = qualityies[count];

            while (new_len > TOX_MAX_NGC_FILESIZE)
            {
                if (quality == 0)
                {
                    // @formatter:off
                    ff2 = new Compressor(c).
                            setMaxWidth(max_width).
                            setMaxHeight(max_width).
                            setQuality(quality).
                            setCompressFormat(Bitmap.CompressFormat.PNG).
                            compressToFile(ff1);
                    // @formatter:on
                }
                else
                {
                    // @formatter:off
                    ff2 = new Compressor(c).
                            setMaxWidth(max_width).
                            setQuality(quality).
                            setCompressFormat(Bitmap.CompressFormat.WEBP).
                            compressToFile(ff1);
                    // @formatter:on
                }
                new_len = ff2.length();
                HelperGeneric.logI(TAG, "shrink_image_file:fsize_after=" +
                           new_len + " " + quality + " " + max_width + " " + ff2.getAbsolutePath());
                count++;
                if (count < qualityies.length)
                {
                    quality = qualityies[count];
                    HelperGeneric.logI(TAG, "shrink_image_file:A:count=" + count + " qualityies.length=" + qualityies.length + " quality=" + quality);
                }
                else
                {
                    HelperGeneric.logI(TAG, "shrink_image_file:B:count=" + count + " qualityies.length=" + qualityies.length + " quality=" + quality);
                }

                if (quality > 0)
                {
                    max_width = max_width - 20;
                }
                else
                {
                    max_width = max_width / 2;
                    if (max_width < 30)
                    {
                        max_width = 30;
                    }
                }

                if (max_width <= 30)
                {
                    try
                    {
                        io_file_copy(ff2, ff1);
                        HelperGeneric.logI(TAG, "shrink_image_file:file copied:BREAK");
                    }
                    catch (Exception e)
                    {
                        HelperGeneric.logI(TAG, "shrink_image_file:file copy error:EE003:BREAK" + e.getMessage());
                    }
                    try
                    {
                        ff2.delete();
                        HelperGeneric.logI(TAG, "shrink_image_file:temp file deleted:001:BREAK");
                    }
                    catch (Exception ignored)
                    {
                    }
                    break;
                }

                if (new_len <= TOX_MAX_NGC_FILESIZE)
                {
                    try
                    {
                        io_file_copy(ff2, ff1);
                        HelperGeneric.logI(TAG, "shrink_image_file:file copied");
                    }
                    catch (Exception e)
                    {
                        HelperGeneric.logI(TAG, "shrink_image_file:file copy error:EE003" + e.getMessage());
                    }
                    try
                    {
                        ff2.delete();
                        HelperGeneric.logI(TAG, "shrink_image_file:temp file deleted:001");
                    }
                    catch (Exception ignored)
                    {
                    }
                    break;
                }
                else
                {
                    try
                    {
                        ff2.delete();
                        HelperGeneric.logI(TAG, "shrink_image_file:temp file deleted:002");
                    }
                    catch (Exception ignored)
                    {
                    }
                }
            }

            HelperGeneric.logI(TAG, "shrink_image_file:fsize_after:END=" + ff1.length() + " " + ff1.getAbsolutePath());

            if (ff1.length() > TOX_MAX_NGC_FILESIZE)
            {
                AirComposerNotice.say(context_s.getString(R.string.group_image_shrink_failed), true);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "shrink_image_file:compressToFile:EE003:" + e.getMessage());
            e.printStackTrace();
        }
    }

    static String get_group_peer_join_name()
    {
        String peer_name = "User";

        if ((global_my_name != null) && (global_my_name.trim().length() > 0))
        {
            peer_name = global_my_name.trim();
        }
        else if ((global_my_toxid != null) && (global_my_toxid.length() >= 6))
        {
            peer_name = global_my_toxid.substring(global_my_toxid.length() - 6).toUpperCase(Locale.ENGLISH);
        }

        // KHANDAQ (docs/NAMES.md §3.3, §3.5): the profile name normalized when valid, a legacy one as today.
        return own_name_to_announce(peer_name);
    }

    // KHANDAQ (power, task 10, P2): maintain_all_groups once a second and on the next tick after a group event.
    static final long GROUP_MAINTENANCE_INTERVAL_MS = 1_000L;
    private static final MaintenanceSchedule group_maintenance = new MaintenanceSchedule(GROUP_MAINTENANCE_INTERVAL_MS);
    /** KHANDAQ (power, task 10, P1): which groups have trouble, from the maintenance pass, for the 20 ms loop. */
    private static final FastGroupIterate fast_group_iterate = new FastGroupIterate();

    /** A member came or went, we joined, a group connected, its chat came to the front: maintain on the next tick. */
    static void request_group_maintenance()
    {
        group_maintenance.request();
    }
    private static final ConcurrentHashMap<String, Long> group_last_peer_sync_ms = new ConcurrentHashMap<>();
    private static final long GROUP_PEER_SYNC_INTERVAL_MS = 30_000L;
    /**
     * KHANDAQ (task 19A, PWR-02): a group's recovery after a peer's transport was lost (handle_group_peer_transport_lost)
     * runs once in this time; the maintenance looks at the mesh on each pass besides (maintain_group_mesh_health).
     */
    private static final ConcurrentHashMap<String, Long> group_last_transport_recovery_ms = new ConcurrentHashMap<>();
    static final long GROUP_TRANSPORT_RECOVERY_MS = 30_000L;
    private static final long GROUP_KICKSTART_MIN_INTERVAL_MS = 20_000L;
    private static final ConcurrentHashMap<String, Long> group_last_kickstart_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_reconnect_ms = new ConcurrentHashMap<>();
    // KHANDAQ #25: when the user opens a chat we force one reconnect bypassing the backoff,
    // rate-limited by this so rapid open/close cannot hammer the DHT announce.
    private static final long GROUP_USER_RECONNECT_MIN_INTERVAL_MS = 5_000L;
    private static final ConcurrentHashMap<String, Long> group_last_user_reconnect_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_connecting_resync_ms = new ConcurrentHashMap<>();
    // groups stuck alone: toxcore onion announce search backs off exponentially (up to 1h),
    // tox_group_reconnect resets it to fast 3s lookups — escalate when alone too long
    private static final ConcurrentHashMap<String, Long> group_alone_since_ms = new ConcurrentHashMap<>();
    // separate rate-limit map: nudges update group_last_kickstart_ms every 60s, which would
    // otherwise block the 180s escalation gate from ever firing
    private static final ConcurrentHashMap<String, Long> group_last_escalate_ms = new ConcurrentHashMap<>();
    private static final long GROUP_ALONE_ESCALATE_MS = 180_000L;
    private static final ConcurrentHashMap<Long, Boolean> group_message_resync_running = new ConcurrentHashMap<>();
    /** Last seen tox group message id per group_num (for gap detection). */
    private static final ConcurrentHashMap<Long, Long> last_group_tox_message_id = new ConcurrentHashMap<>();
    private static final long[] GROUP_MESSAGE_RESYNC_DELAYS_MS = {500L, 1_500L, 4_000L, 10_000L, 30_000L};
    private static final long GROUP_POST_JOIN_DISCOVERY_MS = 15_000L;
    private static final long GROUP_POST_JOIN_NUDGE_MS = 2_000L;
    private static final long GROUP_FRIEND_FALLBACK_AFTER_MS = 10_000L;
    // If a PUBLIC group stays CONNECTING with no reachable peers this long AND we have no online
    // friend to pull us in via the friend-assisted invite path, the local network is almost
    // certainly blocking UDP peer discovery (common on mobile carriers / restrictive regions, where
    // the DHT/onion announce-lookup that a chat-id join depends on cannot complete). NGC public-group
    // discovery legitimately takes 30-90s, so this threshold is deliberately well past that to avoid
    // false alarms. When it trips we surface a one-shot, actionable hint in the group chat.
    private static final long GROUP_UDP_BLOCKED_HINT_AFTER_MS = 120_000L;
    private static final java.util.Set<String> group_udp_hint_shown = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> group_udp_hint_suppress_logged = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<String, Long> group_post_join_discovery_until_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> group_post_join_discovery_running = new ConcurrentHashMap<>();
    private static final long GROUP_POST_JOIN_DISCOVERY_COOLDOWN_MS = 60_000L;
    private static final ConcurrentHashMap<String, Long> group_last_post_join_discovery_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_mesh_log_ms = new ConcurrentHashMap<>();
    private static final long GROUP_MESH_LOG_INTERVAL_MS = 15_000L;
    /** First recovery attempt after broken peer transport detected. */
    private static final long GROUP_MESH_DEGRADED_ESCALATE_MS = 2_000L;
    /** Minimum gap between mesh recovery bursts. */
    private static final long GROUP_MESH_RECOVERY_COOLDOWN_MS = 5_000L;
    /** After this long degraded, force tox_group_reconnect to reset DHT announce backoff. */
    private static final long GROUP_MESH_KICKSTART_AFTER_MS = 12_000L;
    private static final long GROUP_MESH_KICKSTART_COOLDOWN_MS = 30_000L;
    /** Proactive keepalive to peers with conn=NONE (stimulates toxcore reconnect). */
    private static final long GROUP_MESH_KEEPALIVE_INTERVAL_MS = 8_000L;
    private static final ConcurrentHashMap<String, Long> group_mesh_degraded_since_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Integer> group_last_mesh_fanout = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_mesh_recovery_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_mesh_kickstart_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> group_last_mesh_keepalive_ms = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, GroupMeshSnapshot> group_mesh_snapshot_cache =
            new ConcurrentHashMap<>();

    static boolean should_run_group_maintenance(final String group_identifier, final ConcurrentHashMap<String, Long> map,
                                                final long min_interval_ms)
    {
        if (group_identifier == null)
        {
            return false;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        final long now = System.currentTimeMillis();
        final long last = map.getOrDefault(key, 0L);
        if (now - last < min_interval_ms)
        {
            return false;
        }
        map.put(key, now);
        return true;
    }

    static void schedule_group_auto_reconnect(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started || group_identifier == null)
        {
            return;
        }
        if (is_group_we_left(group_identifier) || !is_group_active(group_identifier))
        {
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return;
        }
        final int conn = tox_group_is_connected(group_num);
        if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
        {
            TrifaToxService.wakeup_tox_thread();
            return;
        }
        final long backoff_ms = group_connect_reconnect_backoff_ms(group_identifier);
        if (!should_run_group_maintenance(group_identifier, group_last_reconnect_ms, backoff_ms))
        {
            return;
        }
        if (reconnect_group_if_disconnected(group_num, group_identifier))
        {
            TrifaToxService.wakeup_tox_thread();
        }
        sync_group_peers_from_tox_to_db(group_num);
        HelperGeneric.logI(TAG, "schedule_group_auto_reconnect:id=" + group_identifier_short(group_identifier, false)
                + " gn=" + group_num + " conn=" + tox_group_is_connected(group_num)
                + " peers=" + tox_group_peer_count(group_num));
    }

    /**
     * KHANDAQ #25: the user is actively looking at the chat and it is not connected — force one
     * reconnect now, bypassing the exponential backoff. Rate-limited (5s) so rapid open/close can't
     * hammer the DHT, and still ERROR-only inside reconnect_group_if_disconnected so we never abort
     * an in-progress CONNECTING announce.
     */
    static void force_group_reconnect_user_initiated(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started || group_identifier == null)
        {
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return;
        }
        if (is_group_we_left(group_identifier) || !is_group_active(group_identifier))
        {
            return;
        }
        if (tox_group_is_connected(group_num) ==
            TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            return;
        }
        if (!should_run_group_maintenance(group_identifier, group_last_user_reconnect_ms,
                GROUP_USER_RECONNECT_MIN_INTERVAL_MS))
        {
            return;
        }
        // keep the periodic backoff clock in sync so it doesn't immediately re-fire on top of us
        group_last_reconnect_ms.put(group_identifier.toLowerCase(Locale.ENGLISH), System.currentTimeMillis());
        if (reconnect_group_if_disconnected(group_num, group_identifier))
        {
            TrifaToxService.wakeup_tox_thread();
            HelperGeneric.logI(TAG, "force_group_reconnect_user:id="
                    + group_identifier_short(group_identifier, false) + " gn=" + group_num
                    + " conn=" + tox_group_is_connected(group_num));
        }
    }

    /** After self_join — start friend-assisted discovery for groups still alone. */
    static void on_group_self_joined(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        request_group_maintenance(); // KHANDAQ (power, task 10, P2)
        // KHANDAQ (inbox #74): the key toxcore gave us at this join (OwnGroupKeys).
        note_own_group_key(group_num, group_identifier);
        apply_group_self_display_name(group_num);
        TrifaToxService.wakeup_tox_thread();
        sync_group_peers_from_tox_to_db(group_num);
        // KHANDAQ (0.2.56): toxcore has the group's name and topic now; a group joined by its ID has none stored.
        store_group_title_from_tox(group_num, group_identifier);
        update_group_in_friendlist(group_identifier);
        // KHANDAQ (29.11.2026): and our offers waiting for its members, to those online now
        // (DESIGN-contact-ids.md §3).
        GroupContactExchange.membersChanged(group_identifier);

        final int conn = tox_group_is_connected(group_num);
        final long peer_count = Math.max(0L, tox_group_peer_count(group_num));
        if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            clear_group_connect_progress(group_identifier);
            schedule_group_message_resync(group_num);
            flush_pending_group_messages(group_identifier);
            if (peer_count <= 1L)
            {
                send_group_invite_request_to_friends(group_identifier);
            }
            return;
        }

        begin_group_connect_attempt(group_identifier);
        if (peer_count <= 1L)
        {
            send_group_invite_request_to_friends(group_identifier);
        }
        if (MainActivity.tox_group_get_privacy_state(group_num) ==
            ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            schedule_post_join_peer_discovery(group_num, group_identifier);
            if (should_run_group_maintenance(group_identifier, group_last_kickstart_ms, 90_000L))
            {
                nudge_public_group_dht(group_num, group_identifier);
            }
        }
    }

    static void on_group_connected(final long group_num)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        request_group_maintenance(); // KHANDAQ (power, task 10, P2)
        final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
        if (tox_group_is_connected(group_num)
            == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            on_group_let_us_in(group_identifier);
        }
        if (group_identifier == null || is_group_we_left(group_identifier) || !is_group_active(group_identifier))
        {
            return;
        }
        clear_group_connect_progress(group_identifier);
        // KHANDAQ (audit #2 finding 1, step 3): announce our history-signing key. Sent here because
        // a peer can only learn it from a live packet, and rate-limited inside announceToGroup, so
        // a flapping group cannot turn this into traffic. Every shipped client drops version 0x02,
        // so this is inert until signing clients are rolled out.
        announce_hsk_to_group(group_num, group_identifier, false);
        // KHANDAQ (MSG-07): an observer's reactions never go; the ones kept here as waiting are taken off.
        if (tox_group_self_get_role(group_num) == AirGroupModel.ROLE_OBSERVER)
        {
            HelperMessageReaction.dropOwnUnsentGroupReactionsLater(group_identifier);
        }
        flush_pending_group_messages(group_identifier);
        retry_pending_outgoing_group_files(group_identifier);
        sync_group_peers_from_tox_to_db(group_num);
        update_group_in_friendlist(group_identifier);
        schedule_group_message_resync(group_num);

        final long peer_count = Math.max(0L, tox_group_peer_count(group_num));
        if (peer_count > 1L)
        {
            return;
        }
        send_group_invite_request_to_friends(group_identifier);
        if (MainActivity.tox_group_get_privacy_state(group_num) ==
            ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            if (should_run_group_maintenance(group_identifier, group_last_kickstart_ms, 60_000L))
            {
                nudge_public_group_dht(group_num, group_identifier);
            }
        }
    }

    /** @deprecated use {@link #on_group_connected} */
    static void on_public_group_connected(final long group_num)
    {
        on_group_connected(group_num);
    }

    static void schedule_group_message_resync(final long group_num)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        if (group_message_resync_running.putIfAbsent(group_num, Boolean.TRUE) != null)
        {
            return;
        }

        final Thread t = new Thread(() ->
        {
            try
            {
                for (long delay_ms : GROUP_MESSAGE_RESYNC_DELAYS_MS)
                {
                    Thread.sleep(delay_ms);
                    if (!is_tox_started || group_num < 0)
                    {
                        return;
                    }
                    HelperGeneric.logI(TAG, "schedule_group_message_resync:gn=" + group_num + " delay_ms=" + delay_ms
                            + " peers=" + tox_group_peer_count(group_num));
                    sync_group_message_history_to_all_peers(group_num);
                }
            }
            catch (InterruptedException ignored)
            {
            }
            finally
            {
                group_message_resync_running.remove(group_num);
            }
        }, "grp-msg-resync-" + group_num);
        t.setDaemon(true);
        t.start();
    }

    /** Detect missing tox group message ids and trigger history resync. */
    static void check_group_message_sequence_gap(final long group_number, final long tox_message_id)
    {
        if (group_number < 0 || tox_message_id <= 0)
        {
            return;
        }

        final Long last = last_group_tox_message_id.get(group_number);
        if (last != null && tox_message_id > last + 1)
        {
            HelperGeneric.logI(TAG, "group_msg_seq_gap:gn=" + group_number + " last=" + last + " got="
                    + tox_message_id + " missing=" + (tox_message_id - last - 1));
            schedule_group_message_resync(group_number);
        }

        last_group_tox_message_id.merge(group_number, tox_message_id, Math::max);
    }

    static void mark_group_peer_discovery_started(@NonNull final String group_identifier)
    {
        begin_group_connect_attempt(group_identifier);
        group_post_join_discovery_until_ms.put(group_identifier.toLowerCase(Locale.ENGLISH),
                System.currentTimeMillis() + GROUP_POST_JOIN_DISCOVERY_MS);
    }

    static boolean is_group_peer_discovery_in_progress(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return false;
        }
        final Long until = group_post_join_discovery_until_ms.get(group_identifier.toLowerCase(Locale.ENGLISH));
        if (until == null || System.currentTimeMillis() > until)
        {
            group_post_join_discovery_until_ms.remove(group_identifier.toLowerCase(Locale.ENGLISH));
            return false;
        }
        try
        {
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num < 0)
            {
                return true;
            }
            final int conn = tox_group_is_connected(group_num);
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                group_post_join_discovery_until_ms.remove(group_identifier.toLowerCase(Locale.ENGLISH));
                return false;
            }
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
            {
                return true;
            }
            final long peers = Math.max(0L, tox_group_peer_count(group_num));
            if (peers <= 1L)
            {
                return true;
            }
        }
        catch (Exception ignored)
        {
            return true;
        }
        group_post_join_discovery_until_ms.remove(group_identifier.toLowerCase(Locale.ENGLISH));
        return false;
    }

    static void schedule_post_join_peer_discovery(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started || is_group_we_left(group_identifier))
        {
            return;
        }
        if (MainActivity.tox_group_get_privacy_state(group_num) !=
            ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            return;
        }
        if (!should_run_group_maintenance(group_identifier, group_last_post_join_discovery_ms,
                GROUP_POST_JOIN_DISCOVERY_COOLDOWN_MS))
        {
            return;
        }

        mark_group_peer_discovery_started(group_identifier);
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        if (group_post_join_discovery_running.putIfAbsent(key, Boolean.TRUE) != null)
        {
            return;
        }

        final Thread t = new Thread(() ->
        {
            try
            {
                final long deadline = System.currentTimeMillis() + GROUP_POST_JOIN_DISCOVERY_MS;
                int round = 0;
                // KHANDAQ (0.2.57, review): nor for Khandaq Community the app let go of while it is full: the friends
                // this asks would invite us straight back.
                while (System.currentTimeMillis() < deadline && is_tox_started && !is_group_we_left(group_identifier)
                       && !CommunityAutoJoin.waitsForRoom(group_identifier))
                {
                    final long peers = Math.max(0L, tox_group_peer_count(group_num));
                    final int conn = tox_group_is_connected(group_num);
                    HelperGeneric.logI(TAG, "post_join_peer_discovery:gn=" + group_num + " id="
                            + group_identifier_short(group_identifier, false) + " round=" + round
                            + " peers=" + peers + " conn=" + conn + " attempt="
                            + get_group_connect_attempt(group_identifier));
                    if (peers > 1L && conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
                    {
                        clear_group_connect_progress(group_identifier);
                        sync_group_peers_from_tox_to_db(group_num);
                        update_group_in_friendlist(group_identifier);
                        update_group_in_groupmessagelist(group_identifier);
                        schedule_group_message_resync(group_num);
                        flush_pending_group_messages(group_identifier);
                        break;
                    }
                    if (group_connect_elapsed_ms(group_identifier) >= GROUP_FRIEND_FALLBACK_AFTER_MS)
                    {
                        send_group_invite_request_to_known_member_friends(group_identifier);
                        send_group_invite_request_to_friends(group_identifier);
                    }
                    nudge_public_group_dht(group_num, group_identifier);
                    TrifaToxService.wakeup_tox_thread();
                    sync_group_peers_from_tox_to_db(group_num);
                    update_group_in_friendlist(group_identifier);
                    update_group_in_groupmessagelist(group_identifier);
                    Thread.sleep(GROUP_POST_JOIN_NUDGE_MS);
                    round++;
                }
            }
            catch (InterruptedException ignored)
            {
            }
            finally
            {
                group_post_join_discovery_running.remove(key);
            }
        }, "grp-post-join-" + group_num);
        t.setDaemon(true);
        t.start();
    }

    /**
     * KHANDAQ (0.2.56): one flush of a group's waiting messages at a time. The flush runs from the watchdog's tick
     * and the connected callback (toxcore's thread), the thread a queued send starts, the post-join discovery, a
     * member's join and Retry; two at once read the same PENDING rows and both sent them, so the members got a
     * waiting message twice. A flush asked for while one runs is taken by that one as one more pass, and the caller
     * does not wait.
     */
    private static final CoalescingGate pending_group_flush_gate = new CoalescingGate();

    /**
     * KHANDAQ (0.2.56): how long after a member joins the group's waiting messages go to it. toxcore reports the join
     * once it has the member's info; the member has ours a moment later, and drops a broadcast from a peer it has no
     * info for.
     */
    static final long GROUP_PEER_JOIN_FLUSH_DELAY_MS = 2_000L;

    private static final java.util.concurrent.ScheduledExecutorService pending_group_flush_delay_exec =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                final Thread t = new Thread(r, "grp-pending-flush-delay");
                t.setDaemon(true);
                return t;
            });

    /**
     * {@link #schedule_pending_group_message_flush(String)}, {@code delay_ms} from now. The caller does not wait:
     * the delay runs on a timer thread of its own, and the flush then goes through the gate like any other.
     */
    static void schedule_pending_group_message_flush(@Nullable final String group_identifier, final long delay_ms)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        try
        {
            pending_group_flush_delay_exec.schedule(() -> schedule_pending_group_message_flush(group_identifier),
                                                    delay_ms, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch (Throwable e)
        {
            Log.w(TAG, "schedule_pending_group_message_flush:delay:EE:" + e.getMessage());
        }
    }

    static void schedule_pending_group_message_flush(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        if (!pending_group_flush_gate.request(key))
        {
            // The flush running for this group makes one more pass, which takes the message just queued.
            return;
        }
        final Thread t = new Thread(
                () -> pending_group_flush_gate.runPasses(key, () -> flush_pending_group_messages_pass(group_identifier)),
                "grp-pending-flush-" + group_identifier_short(group_identifier, false));
        t.setDaemon(true);
        try
        {
            t.start();
        }
        catch (Throwable e)
        {
            pending_group_flush_gate.abandon(key);
            Log.w(TAG, "schedule_pending_group_message_flush:EE:" + e.getMessage());
        }
    }

    static void flush_pending_group_messages(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the main thread sends no text of a group, as it takes no lane of
        // one (GroupWholeSend): asked for there (a tap on Retry), the pass runs on a thread of its own.
        if (GroupWholeSend.onMainThread())
        {
            schedule_pending_group_message_flush(group_identifier);
            return;
        }
        pending_group_flush_gate.run(group_identifier.toLowerCase(Locale.ENGLISH),
                                     () -> flush_pending_group_messages_pass(group_identifier));
    }

    /** KHANDAQ (task 50): how soon a pass that found its group's lane in use comes again. */
    private static final long PENDING_FLUSH_LANE_RETRY_MS = 300L;

    /** One pass over the group's waiting messages, oldest first; only through pending_group_flush_gate. */
    private static void flush_pending_group_messages_pass(@NonNull final String group_identifier)
    {
        if (!is_tox_started || orma == null || TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        final String id_lower = group_identifier.toLowerCase(Locale.ENGLISH);
        try
        {
            final java.util.List<GroupMessage> pending = orma.selectFromGroupMessage().
                    group_identifierWithIdEq(id_lower).
                    directionWithIdEq(1).
                    message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX).
                    orderBySent_timestampAsc().
                    toList();
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): what toxcore refused and waits no more is forgotten.
            GroupRefusedRows.keepOnly(group_identifier, pending);
            if (pending.isEmpty())
            {
                return;
            }
            long group_num = tox_group_by_groupid__wrapper(group_identifier);
            // KHANDAQ (task 50, MSG-44): while we are an observer in the group, connected, toxcore takes none of our
            // texts: they wait untried, and a role that writes runs the pass (group_we_observe).
            if (group_we_observe(group_identifier, group_num))
            {
                HelperGeneric.logI(TAG, "flush_pending_group_messages:observer id="
                        + group_identifier_short(group_identifier, false) + " waits=" + pending.size());
                return;
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the rest of a whole of ours goes first, before any other text
            // of ours to the group: the parts after its first that waited, in their order, in one hold of the lane,
            // with no map and no wake (GroupWholeSend.sendRest). A part of it refused stops its whole there: that part
            // and those of the whole after it wait on with their clock as its rest, the passes go past them
            // (GroupRefusedRows), and no text of ours waits behind them.
            final java.util.List<GroupMessage> rest = new java.util.ArrayList<>();
            for (final GroupMessage pending_msg : pending)
            {
                if (GroupWholeSend.isRest(pending_msg) && !GroupRefusedRows.refused(group_identifier, pending_msg))
                {
                    rest.add(pending_msg);
                }
            }
            if (!rest.isEmpty())
            {
                final java.util.List<String> words = new java.util.ArrayList<>(rest.size());
                for (final GroupMessage part : rest)
                {
                    words.add(part.text);
                }
                final GroupWholeSend.Stop stop = GroupWholeSend.sendRest(
                        group_identifier, group_num, words,
                        (index, message_id) -> pending_part_went(group_identifier, rest.get(index),
                                                                 java.util.Collections.singletonList(words.get(index)),
                                                                 "", 0, message_id, null));
                if (stop.at < words.size())
                {
                    if (stop.result == GroupWholeSend.LANE_IN_USE)
                    {
                        schedule_pending_group_message_flush(group_identifier, PENDING_FLUSH_LANE_RETRY_MS);
                    }
                    else if (stop.result != GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
                    {
                        Log.w(TAG, "flush_pending_group_messages:rest failed id=" + rest.get(stop.at).id + " res="
                                   + stop.result);
                        // The part refused and those of its whole after it wait on, and a pass right after this
                        // one goes past them to what waits after them.
                        final long whole_first = rest.get(stop.at).whole_first;
                        for (int i = stop.at; i < rest.size(); i++)
                        {
                            if (rest.get(i).whole_first == whole_first)
                            {
                                GroupRefusedRows.mark(group_identifier, rest.get(i).id, rest.get(i).text);
                            }
                        }
                        schedule_pending_group_message_flush(group_identifier);
                    }
                    return;
                }
            }
            for (final GroupMessage pending_msg : pending)
            {
                if (pending_msg.text == null || pending_msg.text.isEmpty() || GroupWholeSend.isRest(pending_msg))
                {
                    continue;
                }
                // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 8): a text that ended while it waited is never
                // sent; the sweep takes it.
                if (AutoDeleteGroup.hidden(pending_msg))
                {
                    continue;
                }
                // KHANDAQ (inbox #47): the caption of a batch of files, written with the batch, goes right after its
                // file's offer (OutgoingAttachmentQueue), not before: a member would get it with no photo to go into.
                if (GroupCaptionHold.holds(group_identifier, pending_msg.sent_timestamp))
                {
                    continue;
                }
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): so does the caption of a file
                // of ours that the rule holds for, with no hold of this run too (after a restart of the app), and its
                // wake goes only to the contacts of the members the file goes to.
                final GroupMessage captioned = OutgoingAttachmentQueue.captionedFile(group_num, pending_msg);
                if (OutgoingAttachmentQueue.captionWaitsFor(group_num, captioned))
                {
                    continue;
                }
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, One way a file): one that waits no more, of a file
                // whose first BEGIN is still to go while the rule decides for it, stays with the file: that BEGIN
                // carries it in its fields.
                if (GroupCaptionFields.stays(group_num, captioned, pending_msg))
                {
                    continue;
                }
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text toxcore refused waits on with its clock, and the
                // pass goes past it to the texts after it.
                if (GroupRefusedRows.refused(group_identifier, pending_msg))
                {
                    continue;
                }
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a message that waited whole goes now as one message of
                // the group, or as its parts after their map, cut from its words as they are now, in the group's lane
                // (GroupWholeSend); a pass never waits for the lane.
                // A text that waited woke the members away when it began to wait; a caption released by its file's
                // offer did not, and wakes them as it goes, with its first part. Its map, as it went, makes its row
                // the first of a whole (GroupWholeBook).
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): a text of a topic opens every part with
                // its block, and its map is of the parts without it.
                final java.util.List<String> parts = GroupWholeSend.partsOf(pending_msg.text);
                final String block = ForumTopicRules.blockOf(pending_msg.text);
                final byte[][] map = new byte[1][];
                final GroupWholeSend.Stop stop = PushPreviewSender.wakingOnly(
                        OutgoingAttachmentQueue.captionWakes(group_num, captioned), () -> GroupWholeSend.send(
                                group_identifier, group_num, parts,
                                () -> GroupCaptionHold.takeWake(group_identifier, pending_msg.sent_timestamp), false,
                                (index, message_id) -> pending_part_went(group_identifier, pending_msg, parts, block,
                                                                         index, message_id, map[0]),
                                packet -> map[0] = packet, block));
                if (stop.at >= parts.size())
                {
                    continue;
                }
                if (stop.result == GroupWholeSend.LANE_IN_USE)
                {
                    // Another text of ours goes to the group now: a pass a moment later takes what waits.
                    schedule_pending_group_message_flush(group_identifier, PENDING_FLUSH_LANE_RETRY_MS);
                    break;
                }
                if (stop.result != GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
                {
                    // A refusal stops the whole at the part refused (7.1): the parts from it on wait as its rest
                    // (pending_part_went); refused its first, the message waits whole. Either waits on with its clock,
                    // and the pass goes on to the texts after it.
                    Log.w(TAG, "flush_pending_group_messages:failed id=" + pending_msg.id + " res=" + stop.result);
                    if (stop.at == 0)
                    {
                        GroupRefusedRows.mark(group_identifier, pending_msg.id, pending_msg.text);
                    }
                    continue;
                }
                break;
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "flush_pending_group_messages:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): part index of a message that waited for the group came back from
     * toxcore, in the group's lane. The first takes the message's row, with its words and its id, the first of a whole
     * when map, its map as it went, is there (7.9, GroupWholeBook); each part after it is a row of its own, a
     * millisecond after the one before, a part of that whole. Each goes with what every text of the group goes with. A
     * part after the first that did not go, as it waits for the group or as toxcore refused it: the parts from it on
     * wait as rows of their own, in their order, written here in the lane, the rest of the whole when there is one. So
     * no word of the message is lost, its row having taken the words of its first part. Refused, they wait on with
     * their clock, and the passes go past them (GroupRefusedRows). block is the one each part opens with, "" for none.
     */
    private static void pending_part_went(@NonNull final String group_identifier, @NonNull final GroupMessage row,
                                          @NonNull final java.util.List<String> parts, @NonNull final String block,
                                          final int index, final long message_id, @Nullable final byte[] map)
    {
        final boolean first_of_whole = (row.id > 0L) && (row.whole_first == row.id);
        if ((index > 0) && !HelperFriend.is_group_text_send_success(message_id))
        {
            for (int k = index; k < parts.size(); k++)
            {
                final GroupMessage rest = GroupWholeSend.partRow(row, parts.get(k), row.sent_timestamp + k,
                                                                 PENDING_GROUP_MESSAGE_ID_TOX);
                if (first_of_whole)
                {
                    GroupWholeBook.partOf(rest, row.id, k);
                }
                final long rest_id = insert_into_group_message_db(rest, true);
                if (message_id != GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
                {
                    GroupRefusedRows.mark(group_identifier, rest_id, parts.get(k));
                }
            }
            return;
        }
        if (!HelperFriend.is_group_text_send_success(message_id))
        {
            return;
        }
        final String words = parts.get(index);
        final long sent_timestamp = row.sent_timestamp + index;
        long row_id = row.id;
        if (index == 0)
        {
            // The words of a message of one part are those of its row; of one of more, the first part's.
            orma.updateGroupMessage().idEq(row.id).
                    text(words).
                    message_id_tox(fourbytes_of_long_to_hex(message_id)).
                    execute();
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 2): its end right after it.
            AutoDeleteGroup.afterText(group_identifier, row.id);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 55): an event of ours is taken as toxcore takes its
            // text, by the role toxcore gives us now, never as it waited.
            ForumTopics.ownTextWent(row);
            if (map != null)
            {
                GroupWholeBook.ourFirst(row, GroupWholeSend.wholeWords(parts, block), map);
            }
        }
        else
        {
            // Its row is stored with its id, and so its end goes (AutoDeleteGroup.inserted).
            final GroupMessage part = GroupWholeSend.partRow(row, words, sent_timestamp,
                                                             fourbytes_of_long_to_hex(message_id));
            if (first_of_whole)
            {
                GroupWholeBook.partOf(part, row.id, index);
            }
            row_id = insert_into_group_message_db(part, true);
        }
        // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5 rule 2): and when it was written, when it waited
        // more than 10 s.
        GroupWrittenTime.afterText(group_identifier, message_id, sent_timestamp, System.currentTimeMillis());
        // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 1): and its signature.
        GroupLiveSignature.afterText(group_identifier, message_id, sent_timestamp, words);
        // KHANDAQ (UX-1, 02.12.2026): the open chat and the chat list redraw the row, so its transit mark turns into
        // the sent one as it goes. The header refresh below redraws no message: the row kept the mark it was drawn with
        // until the chat was opened again.
        if (index == 0)
        {
            final java.util.List<GroupMessage> sent = orma.selectFromGroupMessage().idEq(row_id).toList();
            if ((sent != null) && !sent.isEmpty())
            {
                update_group_message_in_list(sent.get(0));
            }
        }
        HelperFriend.refresh_chat_list_group_row_wrapper(group_identifier.toLowerCase(Locale.ENGLISH));
        update_group_in_groupmessagelist(group_identifier);
    }

    /**
     * KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md 3.2): {@code change} to a waiting message of the group made between
     * two passes of its flush, never during one, so a text changed in place does not leave with its old words: a pass
     * reads the waiting rows when it starts. False, and nothing done, while a pass runs (it makes one more after it):
     * the caller asks again a moment later. After the change a pass runs on a thread of its own, as any flush asked for.
     */
    static boolean run_with_pending_flush(@NonNull final String group_identifier, @NonNull final Runnable change)
    {
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        if (!pending_group_flush_gate.request(key))
        {
            return false;
        }
        try
        {
            change.run();
        }
        finally
        {
            final Thread t = new Thread(() -> pending_group_flush_gate.runPasses(
                    key, () -> flush_pending_group_messages_pass(group_identifier)), "grp-pending-flush-edit");
            t.setDaemon(true);
            try
            {
                t.start();
            }
            catch (Throwable e)
            {
                pending_group_flush_gate.abandon(key);
                Log.w(TAG, "run_with_pending_flush:EE:" + e.getMessage());
            }
        }
        return true;
    }

    /**
     * Faster tox_iterate while a group's chat is open, a join discovers its members, or a group connects or mends its
     * mesh. KHANDAQ (power, task 10, P1): it was also true for any active public group and for any private group with a
     * member, connected and healthy or not, so with Khandaq Community joined the loop ran at 20 ms for the life of the
     * process. Now a group's trouble counts in its first minute (FastGroupIterate), from the maintenance pass.
     */
    static boolean needs_fast_group_iterate()
    {
        if (!is_tox_started)
        {
            return false;
        }
        return group_dht_nudge_watched() || fast_group_iterate.needsFast(SystemClock.elapsedRealtime());
    }

    static void on_group_chat_foreground(@NonNull final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier) || !is_tox_started)
        {
            return;
        }
        request_group_maintenance(); // KHANDAQ (power, task 10, P2)
        TrifaToxService.wakeup_tox_thread();
        long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (group_num < 0)
        {
            group_num = ensure_group_in_tox(group_identifier);
        }
        if (group_num < 0)
        {
            return;
        }
        schedule_group_auto_reconnect(group_num, group_identifier);
        // KHANDAQ #25: opening the chat is a strong user-intent signal — don't wait out the backoff,
        // force a disconnected group to re-announce immediately (rate-limited, CONNECTING-safe).
        force_group_reconnect_user_initiated(group_num, group_identifier);
        sync_group_peers_from_tox_to_db(group_num);
        final long peers = Math.max(0L, tox_group_peer_count(group_num));
        final int conn = tox_group_is_connected(group_num);
        final boolean connected = conn ==
                TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;

        if (connected)
        {
            clear_group_connect_progress(group_identifier);
            flush_pending_group_messages(group_identifier);
        }
        else if (get_group_connect_attempt(group_identifier) == 0 && peers <= 1L)
        {
            begin_group_connect_attempt(group_identifier);
        }

        if (peers <= 1L && !connected)
        {
            if (group_connect_elapsed_ms(group_identifier) >= GROUP_FRIEND_FALLBACK_AFTER_MS)
            {
                send_group_invite_request_to_known_member_friends(group_identifier);
                send_group_invite_request_to_friends(group_identifier);
            }
            if (MainActivity.tox_group_get_privacy_state(group_num) ==
                ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
            {
                nudge_public_group_dht(group_num, group_identifier);
                schedule_post_join_peer_discovery(group_num, group_identifier);
            }
            else
            {
                send_group_invite_request_to_friends(group_identifier);
            }
        }
        else if (peers <= 1L)
        {
            send_group_invite_request_to_friends(group_identifier);
        }

        schedule_group_message_resync(group_num);
        if (connected && peers > 1L)
        {
            request_history_sync_from_transport_peers(group_num, group_identifier);
        }
        update_group_in_friendlist(group_identifier);
    }

    /**
     * If a public group stayed alone (peers<=1) longer than GROUP_ALONE_ESCALATE_MS, run a full
     * kickstart (tox_group_reconnect) in background: this resets toxcore's exponential onion
     * announce-search backoff and forces a fresh self-announce. Returns true if escalation fired.
     */
    private static boolean escalate_if_alone_too_long(final long group_num, @NonNull final String group_identifier)
    {
        final Long alone_since = group_alone_since_ms.get(group_identifier);
        final long escalate_after_ms = is_group_peer_discovery_in_progress(group_identifier)
                ? 10_000L : GROUP_ALONE_ESCALATE_MS;
        if (alone_since == null || (System.currentTimeMillis() - alone_since) < escalate_after_ms)
        {
            return false;
        }
        if (!should_run_group_maintenance(group_identifier, group_last_escalate_ms, GROUP_ALONE_ESCALATE_MS))
        {
            return false;
        }
        // restart the alone-timer so the next escalation is a full period away
        group_alone_since_ms.put(group_identifier, System.currentTimeMillis());
        // Log.i, not logI: logI compiles out unless BuildConfig.DEBUG, and this is the one line that
        // describes a group nobody can reach. #246 came from the field and could not be
        // characterised for days precisely because every group diagnostic is debug-only — the QA
        // header ("N участников · M онлайн") shows peer COUNTS, which say nothing about whether the
        // group is CONNECTED or CONNECTING, and that distinction is what decides whether the
        // stuck-group recovery may act. Rare by construction: this point is reached at most once per
        // escalation period per group. Names no user and no group (docs/KEEP-HISTORY.md, H1d): its number, state,
        // counts.
        Log.i(TAG, "escalate_if_alone_too_long:gn=" + group_num + " conn=" + tox_group_is_connected(group_num)
                + " online=" + tox_group_peer_count(group_num)
                + " offline=" + tox_group_offline_peer_count(group_num)
                + " -> kickstart (reset announce backoff)");
        send_group_invite_request_to_friends(group_identifier);
        final Thread t = new Thread(() -> kickstart_group_connection(group_num, group_identifier),
                "grp-kick-" + group_num);
        t.setDaemon(true);
        t.start();
        return true;
    }

    static void kickstart_group_connection(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return;
        }

        // KHANDAQ (RU 2026-11): the pass takes the fast set first; the burst that came before it is gone.
        TrifaToxService.bootstrap_me(true);
        TrifaToxService.wakeup_tox_thread();
        try
        {
            Thread.sleep(2000L);
        }
        catch (InterruptedException ignored)
        {
        }

        clear_group_group_we_left(group_identifier);
        set_group_active(group_identifier);
        // tox_group_reconnect() drops ALL peers and restarts the group handshake from scratch.
        // NGC public-group DHT peer discovery takes 30-90s; resetting a group that is already
        // CONNECTED or still CONNECTING aborts that slow handshake, so it never settles and peers
        // never appear (this regressed public-group joins for everyone). Only hard-reset groups
        // that are genuinely in the ERROR state; for CONNECTED/CONNECTING groups just refresh the
        // DHT/bootstrap above and let toxcore finish connecting on its own (last-known-good behavior).
        final int conn_now = tox_group_is_connected(group_num);
        // KHANDAQ (#246): a stuck-group hard reset used to hang off this branch too. It was written
        // against a misdiagnosis — the one-way peer split turned out to be a stale header, with the
        // transport working the whole time (toxcore reported the peer present while the screen did
        // not), so reconnecting the group addressed a layer that was never broken. Removed rather
        // than left dormant: an unvalidated path that drops every peer and restarts the handshake is
        // not something to carry on a hunch.
        if (conn_now == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value)
        {
            final int res = tox_group_reconnect(group_num);
            HelperGeneric.logI(TAG, "kickstart_group_connection:reconnect id=" + group_identifier + " gn=" + group_num
                    + " res=" + res + " conn=" + tox_group_is_connected(group_num) + " peers=" + tox_group_peer_count(group_num));
            HelperGeneric.update_savedata_file_wrapper_soon();
            TrifaToxService.wakeup_tox_thread();
        }
        else
        {
            HelperGeneric.logI(TAG, "kickstart_group_connection:skip-reconnect conn=" + conn_now + " id="
                    + group_identifier + " gn=" + group_num + " peers=" + tox_group_peer_count(group_num));
        }
        sync_group_peers_from_tox_to_db(group_num);
        update_group_in_friendlist(group_identifier);
    }

    static void kickstart_public_group_dht(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        if (MainActivity.tox_group_get_privacy_state(group_num) !=
            ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            return;
        }
        // KHANDAQ: kickstart_group_connection does a BLOCKING bootstrap (getaddrinfo) + Thread.sleep(2000)
        // — this is reached from create_new_group on the UI thread (AddPublicGroupActivity result), so it
        // froze the app for >2s and ANR'd right after creating a public group. Run it off the UI thread,
        // mirroring the already-threaded escalate_if_alone_too_long path.
        final Thread t = new Thread(() -> kickstart_group_connection(group_num, group_identifier),
                "grp-kick-pub-" + group_num);
        t.setDaemon(true);
        t.start();
    }

    // ---------------- friend-assisted group join ----------------
    // DHT announce lookups are slow (30-90+ s, with exponential backoff), but a
    // friend who is already inside the target group can invite us instantly over
    // the existing friend connection. On join-by-id we broadcast a small
    // "invite me to this group" lossless packet to online friends; a member
    // replies with a normal NGC invite which we auto-accept.
    public static final int LOSSLESS_PKT_GROUP_INVITE_REQUEST = 184; // custom lossless range 160..191
    private static final int GROUP_INVITE_REQUEST_VERSION = 1;
    private static final long GROUP_INVITE_REQUEST_TTL_MS = 10 * 60 * 1000L;
    private static final long GROUP_INVITE_REQUEST_RESEND_MS = 30 * 1000L;
    private static final long GROUP_INVITE_REPLY_MIN_INTERVAL_MS = 60 * 1000L;
    // chat ids (hex, lowercase) we asked friends to invite us to -> request ts
    private static final ConcurrentHashMap<String, Long> pending_friend_assisted_joins = new ConcurrentHashMap<>();
    // "<friendnum>:<id>" -> last time we sent that friend the request
    private static final ConcurrentHashMap<String, Long> last_invite_request_ms = new ConcurrentHashMap<>();
    // per-group gate for the periodic invite-request resend in maintain_all_groups
    private static final ConcurrentHashMap<String, Long> group_last_invite_request_ms = new ConcurrentHashMap<>();
    // "<friendnum>:<groupnum>" -> last time we replied to that friend with an invite
    private static final ConcurrentHashMap<String, Long> last_invite_reply_ms = new ConcurrentHashMap<>();

    /** Ask all online friends to invite us into the given public group. */
    static void send_group_invite_request_to_friends(@NonNull final String group_identifier)
    {
        send_group_invite_request_to_friends(group_identifier, null);
    }

    /** Ask online friends who are known members of this group (GroupPeerDB) to invite us. */
    static void send_group_invite_request_to_known_member_friends(@NonNull final String group_identifier)
    {
        final java.util.HashSet<String> known_pubkeys = collect_known_group_member_pubkeys(group_identifier);
        if (known_pubkeys.isEmpty())
        {
            return;
        }
        send_group_invite_request_to_friends(group_identifier, known_pubkeys);
    }

    @NonNull
    private static java.util.HashSet<String> collect_known_group_member_pubkeys(@NonNull final String group_identifier)
    {
        final java.util.HashSet<String> known_pubkeys = new java.util.HashSet<>();
        if (orma == null)
        {
            return known_pubkeys;
        }
        try
        {
            final String id_lower = group_identifier.toLowerCase(Locale.ENGLISH);
            final java.util.List<GroupPeerDB> peers = orma.selectFromGroupPeerDB().
                    group_identifierEq(id_lower).toList();
            for (final GroupPeerDB peer : peers)
            {
                if (peer.tox_group_peer_pubkey != null && !peer.tox_group_peer_pubkey.isEmpty())
                {
                    known_pubkeys.add(peer.tox_group_peer_pubkey.toLowerCase(Locale.ENGLISH));
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return known_pubkeys;
    }

    private static void send_group_invite_request_to_friends(@NonNull final String group_identifier,
                                                             @Nullable final java.util.Set<String> pubkey_filter)
    {
        send_group_invite_request_to_friends(group_identifier, pubkey_filter, false);
    }

    /**
     * @param force when true, ignore the per-friend 30s resend rate-limit. Used right after a friend
     *              comes online: that is a strong, legitimate trigger to (re)send immediately, and we
     *              must not be blocked by a rate-limit set by an earlier attempt that raced the
     *              connection transition (and got sent=0 because the friend wasn't connected yet).
     */
    private static void send_group_invite_request_to_friends(@NonNull final String group_identifier,
                                                             @Nullable final java.util.Set<String> pubkey_filter,
                                                             final boolean force)
    {
        if (!is_tox_started || global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return;
        }
        final String id_lower = group_identifier.toLowerCase(Locale.ENGLISH);
        if (id_lower.length() != TOX_GROUP_CHAT_ID_SIZE * 2)
        {
            return;
        }
        // KHANDAQ (parity GRP-05): one whose members refused us is asked again in its time; an invitation of a friend
        // would be taken by itself, to be refused again.
        if (GroupRefusals.holds(id_lower))
        {
            return;
        }
        // KHANDAQ (2026-08-23): do not broadcast a PRIVATE group's chat id. M-01 made the receiving
        // side refuse this packet for private groups — knowing the id is not membership there — so for
        // those groups every one of these is now guaranteed to be declined. What it still does is hand
        // the 32-byte chat id of a private group to every online friend, including the ones who are not
        // in it, every 30 seconds while we are trying to reconnect. That is the exact identifier M-01
        // treats as not-a-credential-but-still-sensitive, sent to people with no business having it.
        //
        // The privacy state is read from the database rather than from tox: this runs precisely when we
        // are NOT connected to the group, so tox_group_get_privacy_state has nothing to answer with. A
        // group with no row is treated as before (sent), so nothing regresses for public groups.
        try
        {
            if (orma != null)
            {
                final java.util.List<GroupDB> rows = orma.selectFromGroupDB().
                        group_identifierEq(id_lower).toList();
                if (!rows.isEmpty() && (rows.get(0).privacy_state
                        == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value))
                {
                    HelperGeneric.logI(TAG, "send_group_invite_request:skip_private:id="
                            + group_identifier_short(id_lower, false));
                    return;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        pending_friend_assisted_joins.put(id_lower, System.currentTimeMillis());

        final byte[] chat_id_bytes = HelperGeneric.hex_to_bytes(id_lower);
        final byte[] packet = new byte[2 + TOX_GROUP_CHAT_ID_SIZE];
        packet[0] = (byte) LOSSLESS_PKT_GROUP_INVITE_REQUEST;
        packet[1] = (byte) GROUP_INVITE_REQUEST_VERSION;
        System.arraycopy(chat_id_bytes, 0, packet, 2, TOX_GROUP_CHAT_ID_SIZE);

        final long[] friends = MainActivity.tox_self_get_friend_list();
        if (friends == null)
        {
            return;
        }
        final long now = System.currentTimeMillis();
        int sent = 0;
        for (final long friend_number : friends)
        {
            try
            {
                if (MainActivity.tox_friend_get_connection_status(friend_number) == TOX_CONNECTION_NONE.value)
                {
                    continue;
                }
                final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friend_number);
                if (pubkey != null && HelperRelay.is_any_relay(pubkey))
                {
                    continue;
                }
                if (pubkey_filter != null)
                {
                    if (pubkey == null || !pubkey_filter.contains(pubkey.toLowerCase(Locale.ENGLISH)))
                    {
                        continue;
                    }
                }
                final String rate_key = friend_number + ":" + id_lower;
                final Long last = last_invite_request_ms.get(rate_key);
                if (!force && last != null && (now - last) < GROUP_INVITE_REQUEST_RESEND_MS)
                {
                    continue;
                }
                last_invite_request_ms.put(rate_key, now);
                final int res = MainActivity.tox_friend_send_lossless_packet(friend_number, packet, packet.length);
                // KHANDAQ (join by ID): the JNI send returns 1 on success and a negative value on error.
                // Testing for 0 logged "sent=0" for requests that arrived.
                if (HelperFriend.is_friend_lossless_packet_send_ok(res))
                {
                    sent++;
                }
            }
            catch (Exception ignored)
            {
            }
        }
        HelperGeneric.logI(TAG, "send_group_invite_request_to_friends:id=" + group_identifier_short(id_lower, false)
                + " sent=" + sent);
    }

    /** A friend asked us to invite them into a group (lossless packet 184). */
    static void handle_group_invite_request(final long friend_number, @NonNull final byte[] data, final int length)
    {
        if (!is_tox_started || length != (2 + TOX_GROUP_CHAT_ID_SIZE) ||
            data[1] != (byte) GROUP_INVITE_REQUEST_VERSION)
        {
            return;
        }
        final String chat_id_hex =
                bytes_to_hex(Arrays.copyOfRange(data, 2, 2 + TOX_GROUP_CHAT_ID_SIZE)).toLowerCase(Locale.ENGLISH);
        final long group_num = tox_group_by_groupid__wrapper(chat_id_hex);
        if (group_num < 0)
        {
            return; // not a member of that group — silently ignore
        }
        final long now = System.currentTimeMillis();
        final String rate_key = friend_number + ":" + group_num;
        final Long last = last_invite_reply_ms.get(rate_key);
        if (last != null && (now - last) < GROUP_INVITE_REPLY_MIN_INTERVAL_MS)
        {
            return;
        }
        last_invite_reply_ms.put(rate_key, now);

        // KHANDAQ (internal audit 2026-08-22, M-01): a PRIVATE group is never joined by knowing its
        // id, so this must not hand out membership on the strength of knowing it.
        //
        // The handler used to invite any accepted friend who sent the group's 32-byte chat id, with
        // no check beyond "am I a member". For a public group that gives away nothing — the id is
        // the join credential and the DHT would let them in anyway. For a private group the id is
        // NOT the credential: membership is by invitation, and the id nonetheless travels (the group
        // info screen copies and shares it). So a friend who obtained a leaked id could make any
        // member's client invite them, silently, and read everything said afterwards.
        //
        // Refusing outright rather than prompting: this packet is a peer-assisted join for a group
        // the sender was already invited to, and a private group has an invitation path already. A
        // dialog here would be a consent prompt for an action the user never initiated, which is the
        // kind of prompt people learn to accept.
        // KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): before the group synced here toxcore says its
        // default, public, whatever the group is: a privacy not known is not public.
        final int privacy_state = MainActivity.tox_group_get_privacy_state(group_num);
        if (!group_synced(group_num)
            || privacy_state != ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            HelperGeneric.logI(TAG, "handle_group_invite_request:refused_private:fn=" + friend_number
                    + " id=" + group_identifier_short(chat_id_hex, false));
            return;
        }

        final int res = MainActivity.tox_group_invite_friend(group_num, friend_number);
        HelperGeneric.logI(TAG, "handle_group_invite_request:fn=" + friend_number
                + " id=" + group_identifier_short(chat_id_hex, false) + " invite_res=" + res);
    }

    /** Forget a pending friend-assisted join (e.g. after the invite was accepted). */
    static void clear_pending_friend_assisted_join(@Nullable final String group_identifier)
    {
        if (group_identifier != null)
        {
            pending_friend_assisted_joins.remove(group_identifier.toLowerCase(Locale.ENGLISH));
        }
    }

    /**
     * KHANDAQ (redesign, E12): true while we wait for friends to invite us into this group, a join by ID
     * we started. Such an invitation is taken at once; any other waits as a card until it is answered.
     */
    static boolean is_pending_friend_assisted_join(@Nullable final String group_identifier)
    {
        if (group_identifier == null)
        {
            return false;
        }
        final Long asked_ms = pending_friend_assisted_joins.get(group_identifier.toLowerCase(Locale.ENGLISH));
        return asked_ms != null && System.currentTimeMillis() - asked_ms <= GROUP_INVITE_REQUEST_TTL_MS;
    }

    /**
     * KHANDAQ (redesign, E12): true when we are in this group already, connected or not: toxcore holds it.
     * A group we left is gone from toxcore, so a new invitation to it is a new choice.
     */
    static boolean is_member(@Nullable final String group_identifier)
    {
        if (group_identifier == null)
        {
            return false;
        }
        try
        {
            return tox_group_by_groupid__wrapper(group_identifier.toLowerCase(Locale.ENGLISH)) >= 0;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** Friend just came online: re-send still-pending invite requests. */
    static void resend_pending_group_invite_requests()
    {
        resend_pending_group_invite_requests(false);
    }

    static void resend_pending_group_invite_requests(final boolean force)
    {
        if (pending_friend_assisted_joins.isEmpty())
        {
            return;
        }
        final long now = System.currentTimeMillis();
        for (final Map.Entry<String, Long> entry : pending_friend_assisted_joins.entrySet())
        {
            final String id_lower = entry.getKey();
            if ((now - entry.getValue()) > GROUP_INVITE_REQUEST_TTL_MS)
            {
                pending_friend_assisted_joins.remove(id_lower);
                continue;
            }
            final long group_num = tox_group_by_groupid__wrapper(id_lower);
            if (group_num >= 0 && tox_group_peer_count(group_num) > 1L &&
                tox_group_is_connected(group_num) ==
                TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                // already joined with peers — done
                pending_friend_assisted_joins.remove(id_lower);
                continue;
            }
            send_group_invite_request_to_friends(id_lower, null, force);
        }
    }

    private static final java.util.concurrent.ScheduledExecutorService group_invite_resend_exec =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                final Thread t = new Thread(r, "ngc-invite-resend");
                t.setDaemon(true);
                return t;
            });

    /**
     * A friend just came online. The friend-assisted join used to rely on a single resend at the
     * connection-status callback, but at that exact instant tox_friend_get_connection_status() can
     * still report NONE (the lossless channel isn't ready yet) -> the invite-request gets sent=0 and,
     * if the maintenance loop is slow/starved, the join can stall forever even though the friend is
     * connected. So we force-resend (bypassing the 30s rate-limit) immediately AND a couple of times
     * over the next few seconds, off the UI thread. No-op when there is no pending friend-assisted
     * join, so this is free in steady state.
     */
    static void schedule_friend_online_invite_resends()
    {
        if (pending_friend_assisted_joins.isEmpty())
        {
            return;
        }
        resend_pending_group_invite_requests(true); // immediate (caller is the tox callback thread)
        for (final long delay_ms : new long[]{3_000L, 10_000L})
        {
            try
            {
                group_invite_resend_exec.schedule(() -> {
                    try
                    {
                        resend_pending_group_invite_requests(true);
                        TrifaToxService.wakeup_tox_thread();
                    }
                    catch (Throwable t)
                    {
                        Log.w(TAG, "schedule_friend_online_invite_resends:EE:" + t.getMessage());
                    }
                }, delay_ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    // KHANDAQ: pending queue for the MANUAL "invite friend to group" action. tox_group_invite_friend
    // is a one-shot synchronous send that fails (INVITE_FAIL) whenever the friend is not FRIEND_ONLINE
    // at that exact instant. On UDP-restricted networks the friend connection flaps, so a single attempt
    // often races a momentary disconnect and the invite is silently lost — unlike text messages, which
    // are queued and retried on reconnect. We mirror that: queue (friend_pubkey -> set of group ids) and
    // re-fire on friend-online + a few timed retries until tox_group_invite_friend returns success.
    // KHANDAQ (0.2.60): the queue is GroupPendingInvites, kept with the profile's settings, so an invitation to a
    // contact who is offline survives a restart of the app and waits for them up to 30 days.
    private static final String PENDING_GROUP_INVITES_KEY = "kqngcpendinginvites";
    private static final Object pending_group_invites_store_lock = new Object();

    /**
     * KHANDAQ (0.2.60): on the tox thread when a tox instance starts, next to leave_groups_pending_at_last_stop: the
     * invitations this profile kept for contacts who were offline. Each goes when its contact comes online
     * (schedule_manual_invite_resends).
     */
    static void load_pending_manual_group_invites()
    {
        synchronized (pending_group_invites_store_lock)
        {
            try
            {
                if (MainActivity.identity_load_blocked || orma == null)
                {
                    // Not the person's profile (#244), or no database: nothing is read, nothing is written over it.
                    GroupPendingInvites.clear();
                    return;
                }
                if (GroupPendingInvites.load(HelperGeneric.get_g_opts(PENDING_GROUP_INVITES_KEY),
                                             System.currentTimeMillis()))
                {
                    save_pending_manual_group_invites();
                }
                HelperGeneric.logI(TAG, "load_pending_manual_group_invites:count=" + GroupPendingInvites.size());
            }
            catch (Throwable t)
            {
                Log.w(TAG, "load_pending_manual_group_invites:EE:" + t.getMessage());
            }
        }
    }

    /** The kept invitations to the database: only once they were read for this profile, never over another's. */
    private static void save_pending_manual_group_invites()
    {
        synchronized (pending_group_invites_store_lock)
        {
            if (!GroupPendingInvites.isLoaded())
            {
                return;
            }
            final String stored = GroupPendingInvites.encode();
            if (stored.isEmpty())
            {
                HelperGeneric.del_g_opts(PENDING_GROUP_INVITES_KEY);
            }
            else
            {
                HelperGeneric.set_g_opts(PENDING_GROUP_INVITES_KEY, stored);
            }
        }
    }

    /** KHANDAQ (0.2.60): the contact was removed: the invitations kept for them go too. */
    static void forget_manual_group_invites_for_friend(final String friend_public_key)
    {
        if (GroupPendingInvites.forgetFriend(friend_public_key))
        {
            save_pending_manual_group_invites();
        }
    }

    /** KHANDAQ (0.2.60): the group was left or deleted: the invitations kept for it go too. */
    static void forget_manual_group_invites_for_group(final String group_identifier)
    {
        if (GroupPendingInvites.forgetGroup(group_identifier))
        {
            save_pending_manual_group_invites();
        }
    }

    /**
     * KHANDAQ (29.11.2026, inbox #70): the contact told us they are in the group (GroupInviteMembers): the invitation
     * kept for them there goes, it would only ask again.
     */
    static void forget_manual_group_invite(final String friend_public_key, final String group_identifier)
    {
        if (GroupPendingInvites.remove(friend_public_key, group_identifier))
        {
            save_pending_manual_group_invites();
        }
    }

    private static void queue_manual_group_invite(final String group_identifier, final String friend_public_key)
    {
        if (GroupPendingInvites.add(friend_public_key, group_identifier, System.currentTimeMillis()))
        {
            save_pending_manual_group_invites();
        }
        HelperGeneric.logI(TAG, "queue_manual_group_invite:group=" + group_identifier + " friend=" + friend_public_key);
        // re-fire a few times in case the friend flaps back without a fresh connection-status callback
        for (final long delay_ms : new long[]{3_000L, 10_000L, 30_000L})
        {
            try
            {
                group_invite_resend_exec.schedule(() -> retry_pending_manual_group_invites(friend_public_key),
                        delay_ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /** Re-attempt any queued manual group invites for this friend; called on friend-online + timers. */
    static void retry_pending_manual_group_invites(final String friend_public_key)
    {
        if (friend_public_key == null)
        {
            return;
        }
        // KHANDAQ (0.2.60): an invitation asked for more than 30 days ago goes unsent.
        boolean changed = GroupPendingInvites.prune(System.currentTimeMillis());
        final java.util.List<String> groups = GroupPendingInvites.groupsFor(friend_public_key);
        final long friend_num = groups.isEmpty() ? -1 : tox_friend_by_public_key__wrapper(friend_public_key);
        // friend not in tox right now — keep queued, try again later
        if ((friend_num >= 0) && (friend_num < UINT32_MAX_JAVA))
        {
            for (final String group_identifier : groups)
            {
                if (is_group_we_left(group_identifier) || !group_db_row_exists(group_identifier))
                {
                    // group is gone — stop trying (and never join one the person left or deleted for it)
                    changed |= GroupPendingInvites.remove(friend_public_key, group_identifier);
                    continue;
                }
                final long group_num = ensure_group_in_tox(group_identifier);
                if (group_num < 0)
                {
                    continue; // not in toxcore right now (starting, or a full Community): later
                }
                final int res = tox_group_invite_friend(group_num, friend_num);
                HelperGeneric.logI(TAG, "retry_pending_manual_group_invites:group=" + group_identifier +
                                        " friend=" + friend_public_key + " res=" + res);
                // KHANDAQ (0.2.60): a failure of the link waits; a group or a contact toxcore lacks is refused.
                final GroupPendingInvites.Outcome outcome = GroupPendingInvites.outcomeOf(res);
                if (outcome == GroupPendingInvites.Outcome.SENT)
                {
                    // KHANDAQ (29.11.2026, inbox #70): as for an invitation that went at once.
                    GroupInviteMembers.invited(group_identifier, friend_public_key);
                    HelperGeneric.update_savedata_file_wrapper_soon();
                }
                if (outcome != GroupPendingInvites.Outcome.LATER)
                {
                    changed |= GroupPendingInvites.remove(friend_public_key, group_identifier);
                }
            }
        }
        if (changed)
        {
            save_pending_manual_group_invites();
        }
    }

    /**
     * A friend just came online — re-fire queued manual invites for them. We try immediately AND a
     * couple of times over the next seconds because at the exact connection-status instant the crypto
     * channel may not be ready yet (write_cryptpacket can still fail), so a single attempt can race the
     * transition. No-op when nothing is queued for this friend.
     */
    static void schedule_manual_invite_resends(final String friend_public_key)
    {
        if (friend_public_key == null || !GroupPendingInvites.hasFor(friend_public_key))
        {
            return;
        }
        retry_pending_manual_group_invites(friend_public_key); // immediate (caller is the tox callback thread)
        for (final long delay_ms : new long[]{3_000L, 10_000L})
        {
            try
            {
                group_invite_resend_exec.schedule(() -> {
                    try
                    {
                        retry_pending_manual_group_invites(friend_public_key);
                        TrifaToxService.wakeup_tox_thread();
                    }
                    catch (Throwable ignored)
                    {
                    }
                }, delay_ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /** Bootstrap + wakeup without tox_group_reconnect (safe while waiting for DHT peers). */
    /** Private groups: reconnect on ERROR + friend-assisted join when alone (desktop parity). */
    /**
     * KHANDAQ (audit #2 finding 1, step 3): announces this profile's history-signing key into one
     * group. Safe to call often — announceToGroup keeps its own per-group interval, and without a
     * usable Tox identity or key it simply does nothing.
     */
    static void announce_hsk_to_group(final long group_num, final String group_identifier,
                                      final boolean force)
    {
        try
        {
            final String self_tox_pub = self_tox_pub_for_hsk(group_num, group_identifier);
            if (self_tox_pub == null)
            {
                return;
            }
            NgcHskAnnounce.announceToGroup(group_num, group_identifier, self_tox_pub, force);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "announce_hsk_to_group:EE:" + e.getMessage());
        }
    }

    /**
     * The profile identity the HSK is filed under. It is used ONLY to decide whose stored key this
     * is (§4.1 re-mints on identity change); what a signature binds to is our per-group key, which
     * NgcHskAnnounce reads from the transport.
     */
    private static String self_tox_pub_for_hsk(final long group_num, final String group_identifier)
    {
        if (group_num < 0 || group_identifier == null)
        {
            return null;
        }
        return NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid());
    }

    /** Groups with a verified-authorship refresh already queued, so a burst costs one rebind. */
    private static final java.util.Set<String> pending_verified_refresh =
            java.util.Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /**
     * KHANDAQ (audit #2 finding 1, step 3): rebinds an open group chat after signatures have proved
     * some of its rows.
     *
     * A verdict lands a few milliseconds AFTER the unsigned copy inserted and drew the row (measured
     * on device: 14:12:13.676 insert, 14:12:13.680 verified), so without this the "sender not
     * verified" marker stays on screen until something else rebinds the list — the one case where
     * the marker is both wrong and visible.
     *
     * Coalesced rather than throttled: a history sync verifies many rows at once, and a throttle
     * that drops the LAST event in a burst would leave exactly the stale marker it is meant to
     * clear. One queued refresh absorbs the whole burst; a verdict arriving later queues another.
     */
    static void schedule_group_verified_refresh(final String group_identifier)
    {
        if (group_identifier == null || main_handler_s == null)
        {
            return;
        }
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        if (!pending_verified_refresh.add(key))
        {
            return;
        }
        main_handler_s.postDelayed(new Runnable()
        {
            @Override
            public void run()
            {
                pending_verified_refresh.remove(key);
                update_group_in_groupmessagelist(key, true);
            }
        }, 900L);
    }

    /** Announces to a peer that just joined, at most once per peer. See NgcHskAnnounce. */
    static void announce_hsk_to_new_peer(final long group_num, final String group_identifier,
                                         final String peer_pubkey)
    {
        try
        {
            final String self_tox_pub = self_tox_pub_for_hsk(group_num, group_identifier);
            if (self_tox_pub == null)
            {
                return;
            }
            NgcHskAnnounce.announceForNewPeer(group_num, group_identifier, self_tox_pub, peer_pubkey);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "announce_hsk_to_new_peer:EE:" + e.getMessage());
        }
    }

    static void maintain_private_group(final long group_num, @NonNull final String group_identifier,
                                       final int conn, final long peer_count)
    {
        if (peer_count > 1L)
        {
            group_alone_since_ms.remove(group_identifier);
            if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                clear_group_connect_progress(group_identifier);
            }
            return;
        }

        group_alone_since_ms.putIfAbsent(group_identifier, System.currentTimeMillis());
        if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            clear_group_connect_progress(group_identifier);
        }
        else if (get_group_connect_attempt(group_identifier) == 0)
        {
            begin_group_connect_attempt(group_identifier);
        }

        if (group_connect_elapsed_ms(group_identifier) >= GROUP_FRIEND_FALLBACK_AFTER_MS)
        {
            if (should_run_group_maintenance(group_identifier, group_last_invite_request_ms, 15_000L))
            {
                send_group_invite_request_to_known_member_friends(group_identifier);
                send_group_invite_request_to_friends(group_identifier);
            }
        }

        if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value)
        {
            schedule_group_auto_reconnect(group_num, group_identifier);
        }
        else if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
        {
            TrifaToxService.wakeup_tox_thread();
            if (peer_count <= 1L)
            {
                escalate_if_alone_too_long(group_num, group_identifier);
            }
        }
        else if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                 && peer_count <= 1L)
        {
            // KHANDAQ (#246, found by a two-emulator repro): this branch did not exist. A private
            // group that had FINISHED connecting and then lost its peers was handled by nothing —
            // ERROR reconnects, CONNECTING escalates, and CONNECTED fell off the end. So the alone
            // escalation never ran in the one state it is for, and neither did the stuck-group reset
            // that hangs off it, which is why the recovery looked dead on a real device while its
            // unit tests passed: they cover the policy, not the path that reaches it.
            //
            // Public groups already do exactly this (see maintain_all_groups, the CONNECTED branch),
            // so this restores parity rather than inventing behaviour. escalate_if_alone_too_long is
            // itself rate-limited to one pass per period, and the hard reset it can lead to is gated
            // itself rate-limited to one pass per period.
            escalate_if_alone_too_long(group_num, group_identifier);
        }
    }

    static void maybe_log_group_mesh_periodic(final long group_num, @NonNull final String group_identifier)
    {
        if (should_run_group_maintenance(group_identifier, group_last_mesh_log_ms, GROUP_MESH_LOG_INTERVAL_MS))
        {
            log_group_peer_mesh_diagnostics(group_num, group_identifier, "maintain");
        }
    }

    /** Pull history from every peer we currently have transport to. */
    static void request_history_sync_from_transport_peers(final long group_num,
                                                          @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        try
        {
            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers == null)
            {
                return;
            }
            // KHANDAQ (docs/NETWORK.md C6 rule 35): after an absence, two of them get the long request as well. Told
            // before the requests go (GRP-32): the newest row is read then, as a member's serve can come while this
            // loop still goes.
            NgcHistoryCatchUpClient.requested(group_identifier);
            for (final long peer_id : peers)
            {
                if (peer_id < 0 || peer_id == self_peer_id)
                {
                    continue;
                }
                final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
                if (!is_group_peer_online(conn))
                {
                    continue;
                }
                final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_num, peer_id);
                if (TextUtils.isEmpty(peer_pubkey))
                {
                    continue;
                }
                // KHANDAQ (task 19A, PWR-02): the request goes to the peer of this number at once, as
                // send_ngch_request(..., true) sent it from a thread of its own after two walks over the list to find
                // the number again (a thread and about 1 000 calls into toxcore per peer with 500 online).
                send_ngch_keepalive_packet(group_num, peer_id);
                sync_group_message_history(group_num, peer_id);
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "request_history_sync_from_transport_peers:EE:" + e.getMessage());
        }
    }

    /** Ping peers listed in the group but with no direct/relay transport — wakes toxcore reconnect. */
    static void ping_unreachable_group_peers(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        try
        {
            final long self_peer_id = tox_group_self_get_peer_id(group_num);
            final long[] peers = tox_group_get_peerlist(group_num);
            if (peers == null)
            {
                return;
            }
            int pinged = 0;
            for (final long peer_id : peers)
            {
                if (peer_id < 0 || peer_id == self_peer_id)
                {
                    continue;
                }
                final int conn = tox_group_peer_get_connection_status(group_num, peer_id);
                if (is_group_peer_online(conn))
                {
                    continue;
                }
                if (send_ngch_keepalive_packet(group_num, peer_id))
                {
                    pinged++;
                }
            }
            if (pinged > 0)
            {
                HelperGeneric.logI(TAG, "mesh_keepalive:gn=" + group_num + " id="
                        + group_identifier_short(group_identifier, false) + " pinged=" + pinged);
            }
        }
        catch (Exception e)
        {
            Log.w(TAG, "ping_unreachable_group_peers:EE:" + e.getMessage());
        }
    }

    /** Proactive mesh keepalive for multi-peer groups (detect broken links within seconds). */
    static void maintain_group_mesh_keepalive(final long group_num, @NonNull final String group_identifier,
                                              final int conn, final long peer_count)
    {
        if (group_num < 0 || peer_count <= 1L
            || conn != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
        {
            return;
        }
        // KHANDAQ (power, task 10, P2): the snapshot maintain_group_mesh_health took just before in this pass, not a
        // second walk of the peer list over JNI.
        final GroupMeshSnapshot cached = group_mesh_snapshot_cache.get(group_identifier.toLowerCase(Locale.ENGLISH));
        final GroupMeshSnapshot snap = (cached != null) ? cached : compute_group_mesh_snapshot(group_num);
        if (snap.listed <= 0)
        {
            return;
        }
        if (!should_run_group_maintenance(group_identifier, group_last_mesh_keepalive_ms,
                GROUP_MESH_KEEPALIVE_INTERVAL_MS))
        {
            return;
        }
        if (snap.none > 0 || snap.isPartiallyDegraded())
        {
            ping_unreachable_group_peers(group_num, group_identifier);
            if (MainActivity.tox_group_get_privacy_state(group_num) ==
                ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
            {
                nudge_public_group_dht(group_num, group_identifier);
            }
            else
            {
                send_group_invite_request_to_known_member_friends(group_identifier);
            }
            TrifaToxService.wakeup_tox_thread();
        }
    }

    static void on_group_mesh_fanout_recovered(final long group_num, @NonNull final String group_identifier)
    {
        HelperGeneric.logI(TAG, "mesh_fanout_recovered:gn=" + group_num + " id="
                + group_identifier_short(group_identifier, false));
        schedule_group_message_resync(group_num);
        sync_group_message_history_to_all_peers(group_num);
        flush_pending_group_messages(group_identifier);
        update_group_in_friendlist(group_identifier);
        update_group_in_groupmessagelist(group_identifier, true);
        TrifaToxService.wakeup_tox_thread();
    }

    static void escalate_group_mesh_recovery(final long group_num, @NonNull final String group_identifier,
                                             @NonNull final GroupMeshSnapshot snap)
    {
        HelperGeneric.logI(TAG, "mesh_recovery:gn=" + group_num + " id="
                + group_identifier_short(group_identifier, false)
                + " fanout=" + snap.fanout + "/" + snap.listed
                + " direct=" + snap.direct + " relay=" + snap.relay + " none=" + snap.none);
        TrifaToxService.wakeup_tox_thread();
        ping_unreachable_group_peers(group_num, group_identifier);
        request_history_sync_from_transport_peers(group_num, group_identifier);
        schedule_group_message_resync(group_num);
        sync_group_peers_from_tox_to_db(group_num);

        final boolean is_public = MainActivity.tox_group_get_privacy_state(group_num) ==
                ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
        if (is_public)
        {
            nudge_public_group_dht(group_num, group_identifier);
        }
        else
        {
            send_group_invite_request_to_known_member_friends(group_identifier);
            send_group_invite_request_to_friends(group_identifier);
        }

        update_group_in_friendlist(group_identifier);
        update_group_in_groupmessagelist(group_identifier);
    }

    /**
     * Detect CONNECTED groups where peer transport paths are missing (frozen chat) and recover.
     * Safe while CONNECTING — never calls tox_group_reconnect here.
     */
    static void maintain_group_mesh_health(final long group_num, @NonNull final String group_identifier,
                                           final int conn, final long peer_count)
    {
        if (group_num < 0 || TextUtils.isEmpty(group_identifier))
        {
            return;
        }

        final GroupMeshSnapshot snap = compute_group_mesh_snapshot(group_num);
        snap.groupConn = conn;
        final String key = group_identifier.toLowerCase(Locale.ENGLISH);
        group_mesh_snapshot_cache.put(key, snap);

        final int prevFanout = group_last_mesh_fanout.containsKey(key)
                ? group_last_mesh_fanout.get(key) : -1;
        group_last_mesh_fanout.put(key, snap.fanout);

        if (conn != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
            || peer_count <= 1L || snap.listed <= 0)
        {
            group_mesh_degraded_since_ms.remove(key);
            if (prevFanout == 0 && snap.fanout > 0)
            {
                on_group_mesh_fanout_recovered(group_num, group_identifier);
            }
            return;
        }

        if (!snap.isDeliveryDegraded())
        {
            if (prevFanout == 0 && snap.fanout > 0)
            {
                on_group_mesh_fanout_recovered(group_num, group_identifier);
            }
            group_mesh_degraded_since_ms.remove(key);
            return;
        }

        group_mesh_degraded_since_ms.putIfAbsent(key, System.currentTimeMillis());
        final Long degradedSince = group_mesh_degraded_since_ms.get(key);
        if (degradedSince == null
            || System.currentTimeMillis() - degradedSince < GROUP_MESH_DEGRADED_ESCALATE_MS)
        {
            return;
        }

        if (!should_run_group_maintenance(group_identifier, group_last_mesh_recovery_ms,
                GROUP_MESH_RECOVERY_COOLDOWN_MS))
        {
            return;
        }

        escalate_group_mesh_recovery(group_num, group_identifier, snap);

        if (degradedSince != null
            && System.currentTimeMillis() - degradedSince >= GROUP_MESH_KICKSTART_AFTER_MS
            && should_run_group_maintenance(group_identifier, group_last_mesh_kickstart_ms,
                    GROUP_MESH_KICKSTART_COOLDOWN_MS))
        {
            HelperGeneric.logI(TAG, "mesh_kickstart:gn=" + group_num + " id="
                    + group_identifier_short(group_identifier, false)
                    + " degraded_ms=" + (System.currentTimeMillis() - degradedSince));
            final Thread t = new Thread(() -> kickstart_group_connection(group_num, group_identifier),
                    "mesh-kickstart-" + group_num);
            t.setDaemon(true);
            t.start();
        }
    }

    /** Peer lost transport within the group (timeout/disconnect) — resync from remaining peers. */
    static void handle_group_peer_transport_lost(final long group_number, final long peer_id, final int exit_type)
    {
        if (exit_type != ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_TIMEOUT.value
            && exit_type != ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_DISCONNECTED.value)
        {
            return;
        }
        if (group_number < 0 || !is_tox_started)
        {
            return;
        }
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (TextUtils.isEmpty(group_identifier) || is_group_we_left(group_identifier))
            {
                return;
            }
            markGroupPeerReconnectNoise(group_identifier, peer_id);
            HelperGeneric.logI(TAG, "peer_transport_lost:gn=" + group_number + " pid=" + peer_id
                    + " id=" + group_identifier_short(group_identifier, false)
                    + " exit_type=" + exit_type);
            TrifaToxService.wakeup_tox_thread();
            // KHANDAQ (task 19A, PWR-02): the walks over toxcore's list (the mesh log, a ping to each peer without a
            // path, history asked of and served to each peer online) once a group in GROUP_TRANSPORT_RECOVERY_MS. Each
            // phone that went away ran them all, and a network that dropped many at once ran them for each: with 500
            // online one timeout cost about 390 000 calls into toxcore and 500 packets.
            if (should_run_group_maintenance(group_identifier, group_last_transport_recovery_ms,
                                             GROUP_TRANSPORT_RECOVERY_MS))
            {
                log_group_peer_mesh_diagnostics(group_number, group_identifier, "peer_exit pid=" + peer_id);
                ping_unreachable_group_peers(group_number, group_identifier);
                request_history_sync_from_transport_peers(group_number, group_identifier);
            }
            schedule_group_message_resync(group_number);
            group_mesh_degraded_since_ms.putIfAbsent(group_identifier.toLowerCase(Locale.ENGLISH),
                    System.currentTimeMillis());
            update_group_in_friendlist(group_identifier);
            update_group_in_groupmessagelist(group_identifier, true);
        }
        catch (Exception e)
        {
            Log.w(TAG, "handle_group_peer_transport_lost:EE:" + e.getMessage());
        }
    }

    static void on_group_message_received_from_peer(@NonNull final String group_identifier, final long group_number,
                                                    @Nullable final String peer_pubkey)
    {
        if (!TextUtils.isEmpty(peer_pubkey))
        {
            // KHANDAQ (task 48, PWR-03): its files once in 15 s of its texts (touch_group_peer_online_again).
            touch_group_peer_online_again(group_identifier, peer_pubkey);
            // KHANDAQ (inbox #105): a text of a member that is out of the group, public or private: it is in it again.
            if (end_group_departure(group_identifier, peer_pubkey, departed -> departed.liveText(
                    peer_pubkey, System.currentTimeMillis())))
            {
                GroupPeerKeys.forgetLeaveNotice(group_identifier, peer_pubkey);
                GroupPeerKeys.forgetRemoved(group_identifier, peer_pubkey);
                on_group_member_back(group_identifier, group_number);
            }
        }
        if (group_number >= 0)
        {
            // KHANDAQ (task 48, PWR-03): toxcore's whole list, read for the snapshot at each text, is read once in
            // GROUP_MAINTENANCE_INTERVAL_MS (1 s) by a group's texts; the texts between use the snapshot taken.
            final String key = group_identifier.toLowerCase(Locale.ENGLISH);
            final long now_ms = SystemClock.elapsedRealtime();
            final Long taken_ms = group_mesh_snapshot_of_text_ms.get(key);
            GroupMeshSnapshot snap = group_mesh_snapshot_cache.get(key);
            if ((snap == null) || (taken_ms == null) || (now_ms - taken_ms >= GROUP_MAINTENANCE_INTERVAL_MS))
            {
                snap = compute_group_mesh_snapshot(group_number);
                snap.groupConn = tox_group_is_connected(group_number);
                group_mesh_snapshot_cache.put(key, snap);
                group_mesh_snapshot_of_text_ms.put(key, now_ms);
            }
            if (!snap.isDeliveryDegraded())
            {
                group_mesh_degraded_since_ms.remove(key);
            }
        }
    }

    /** KHANDAQ (task 48, PWR-03): when a text of each group last took its snapshot, SystemClock.elapsedRealtime(). */
    private static final ConcurrentHashMap<String, Long> group_mesh_snapshot_of_text_ms = new ConcurrentHashMap<>();

    private static volatile long last_nudge_bootstrap_ms = 0L;
    // KHANDAQ (RU 2026-11, docs/NETWORK.md rule 4): 20 s with ±30 % jitter, drawn again after each nudge.
    // KHANDAQ (power, task 10, P4): and doubled after each nudge while nobody looks, up to 10 minutes (NudgeBackoff).
    private static volatile long nudge_bootstrap_interval_ms = 20_000L;
    private static final NudgeBackoff nudge_backoff = new NudgeBackoff();

    /** KHANDAQ (power, task 10, P4): back in the app, another network, a group found its members: 20 s again. */
    static void reset_group_dht_nudge_backoff()
    {
        nudge_backoff.reset();
        nudge_bootstrap_interval_ms = BootstrapPlanner.jitter(NudgeBackoff.BASE_MS, Math.random());
    }

    /** Someone looks: a group's chat is open, or a join still discovers its members. */
    private static boolean group_dht_nudge_watched()
    {
        if (global_showing_anygroupview)
        {
            return true;
        }
        final long now = System.currentTimeMillis();
        for (final Long until : group_post_join_discovery_until_ms.values())
        {
            if ((until != null) && (until > now))
            {
                return true;
            }
        }
        return false;
    }

    static void nudge_public_group_dht(final long group_num, @NonNull final String group_identifier)
    {
        if (group_num < 0 || !is_tox_started)
        {
            return;
        }
        if (MainActivity.tox_group_get_privacy_state(group_num) !=
            ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return;
        }
        // The post-join discovery loop calls this every ~2s. Re-bootstrapping the whole DHT that
        // often churns the routing table and keeps interrupting the in-flight NGC announce lookup
        // (which needs 30-90s undisturbed), so the group never settles and peers never appear.
        // Cap the expensive re-bootstrap to once per 20s; the cheap wakeup still runs every call.
        final long now = System.currentTimeMillis();
        if (now - last_nudge_bootstrap_ms >= nudge_bootstrap_interval_ms)
        {
            last_nudge_bootstrap_ms = now;
            nudge_bootstrap_interval_ms = nudge_backoff.afterNudge(group_dht_nudge_watched(), Math.random());
            // KHANDAQ: native bootstrap calls never run on the caller's thread (several call sites are the UI
            // thread → ANR). The pass takes the fast set first (RU 2026-11), so no burst comes before it.
            new Thread(() -> {
                try
                {
                    TrifaToxService.bootstrap_me(false);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }, "group-dht-nudge").start();
        }
        TrifaToxService.wakeup_tox_thread();
        HelperGeneric.logI(TAG, "nudge_public_group_dht:id=" + group_identifier + " gn=" + group_num
                + " peers=" + tox_group_peer_count(group_num) + " conn=" + tox_group_is_connected(group_num));
    }

    /** KHANDAQ (task 50, MSG-44): the rows of a round of pending_group_rounds, as its callers read them (limit(20)). */
    static final int PENDING_GROUP_ROUND_ROWS = 20;
    /** KHANDAQ (task 50, MSG-44): the groups one look of pending_group_rounds finds at most. */
    static final int PENDING_GROUPS_AT_MOST = 20;

    /**
     * KHANDAQ (task 50, MSG-44): the groups with texts of ours that wait, each once, by the oldest of each, as the
     * delivery watchdog and the outbox gate look at them. {@code round} reads the 20 oldest rows of ours that wait, of
     * none of the groups in its list, by the caller's own query (MessageDeliveryWatchdog, outbox_group_work_pending):
     * 20 rows of one group would hide every other, so a round of 20 rows is followed by one past the groups found,
     * until a round reads fewer, {@code found} has had 20 groups, or it ends the look. With fewer than 20 rows waiting,
     * one read, as before. A group comes as its id is stored in its oldest row.
     *
     * @return whether {@code found} ended the look
     */
    static boolean pending_group_rounds(
            @NonNull final java.util.function.Function<java.util.List<String>, java.util.List<GroupMessage>> round,
            @NonNull final java.util.function.Predicate<String> found)
    {
        // The ids as the rows store them, which the next round leaves out; and the groups, as the queue keys them.
        final java.util.List<String> past = new java.util.ArrayList<>();
        final java.util.Set<String> groups = new java.util.HashSet<>();
        for (int rounds = 0; rounds < PENDING_GROUPS_AT_MOST; rounds++)
        {
            final java.util.List<GroupMessage> rows = round.apply(java.util.Collections.unmodifiableList(past));
            if (rows == null)
            {
                return false;
            }
            boolean more = false;
            for (final GroupMessage gm : rows)
            {
                if ((gm == null) || (gm.group_identifier == null) || past.contains(gm.group_identifier))
                {
                    continue;
                }
                past.add(gm.group_identifier);
                more = true;
                if (groups.add(gm.group_identifier.toLowerCase(Locale.ENGLISH)))
                {
                    if (found.test(gm.group_identifier))
                    {
                        return true;
                    }
                    if (groups.size() >= PENDING_GROUPS_AT_MOST)
                    {
                        return false;
                    }
                }
            }
            if ((rows.size() < PENDING_GROUP_ROUND_ROWS) || !more)
            {
                return false;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (task 50, MSG-44): whether we are an observer in the group now, the group connected, by our role as its
     * field reads it (AirGroupPanel.selfRole, which AirGroupPanel.composeRight asks). toxcore takes no text of an
     * observer, and its answer comes as a failure to send, which the sender tries twice more and answers as a wait:
     * our texts there wait untried for a role that writes (the moderation callback runs the pass then), and the group
     * is no work for the outbox gate. A group not connected is not asked: its texts wait for it as before.
     */
    static boolean group_we_observe(@Nullable final String group_identifier, final long group_num)
    {
        if ((group_identifier == null) || (group_num < 0))
        {
            return false;
        }
        try
        {
            return (tox_group_is_connected(group_num)
                    == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
                   && (AirGroupPanel.selfRole(group_identifier) == AirGroupModel.ROLE_OBSERVER);
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "group_we_observe:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (task 50, MSG-44): toxcore synced the moderation list or the sanctions of the group, its event naming no
     * peer (the moderation callback), after it set the roles anew: our role may have changed with it, as after a
     * change made while we were away. Once our role writes, the pass runs, as at a change of our role named to us,
     * and reads what waits; while we are an observer still, it does not run.
     */
    static void on_group_roles_synced(final long group_num)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
            if (TextUtils.isEmpty(group_identifier) || group_we_observe(group_identifier, group_num))
            {
                return;
            }
            schedule_pending_group_message_flush(group_identifier);
        }
        catch (Throwable e)
        {
            HelperGeneric.logI(TAG, "on_group_roles_synced:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (power, task 10, P3): whether the delivery watchdog has group work it can do: a text of ours waiting, or
     * not confirmed yet, in a group where someone else is. Read with the watchdog's own queries
     * (MessageDeliveryWatchdog); member changes wake the outbox gate, so a group alone now is looked at again then.
     * KHANDAQ (task 50, MSG-44): a group where we are an observer, connected, is no work (group_we_observe): its
     * passes try nothing, and a change of our role to one that writes runs them. The texts that wait are read in
     * rounds past the groups found (pending_group_rounds) up to the first group with work, so the texts of a group
     * that is no work hide no other. KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): nor is a
     * group whose texts of ours that wait all wait for their files' offers (group_waits_for_files): the offers send
     * them.
     */
    static boolean outbox_group_work_pending()
    {
        final java.util.function.Predicate<String> work = group_identifier -> {
            if (group_identifier == null)
            {
                return false;
            }
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_we_observe(group_identifier, group_num))
            {
                return false;
            }
            if ((group_num >= 0) && (Math.max(0L, tox_group_peer_count(group_num)) > 1L))
            {
                return true;
            }
            return false;
        };
        final java.util.Set<String> waiting_for_files = new java.util.HashSet<>();
        if (pending_group_rounds(past -> {
            final GroupMessage round = orma.selectFromGroupMessage().
                    directionWithIdEq(1).
                    message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX).
                    orderBySent_timestampAsc().
                    limit(20);
            for (final String seen : past)
            {
                round.group_identifierNotEq(seen);
            }
            return round.toList();
        }, group_identifier -> {
            if (!work.test(group_identifier))
            {
                return false;
            }
            if (group_waits_for_files(group_identifier))
            {
                waiting_for_files.add(group_identifier.toLowerCase(Locale.ENGLISH));
                return false;
            }
            return true;
        }))
        {
            return true;
        }
        final java.util.HashSet<String> groups = new java.util.HashSet<>();
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): the rows of a caption of ours in the fields of
        // its file's BEGIN, and of one that did not go, are no work, and take no place of the 40 here.
        for (final GroupMessage gm : orma.selectFromGroupMessage().
                directionEq(1).
                TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                sync_confirmationsEq(0).
                orderBySent_timestampAsc().
                limit(40).
                begin_captionIsNull().
                toList())
        {
            // Nor are the texts of such a group that wait: they did not go.
            if ((gm.group_identifier != null) && PENDING_GROUP_MESSAGE_ID_TOX.equals(gm.message_id_tox)
                && waiting_for_files.contains(gm.group_identifier.toLowerCase(Locale.ENGLISH)))
            {
                continue;
            }
            groups.add(gm.group_identifier);
        }
        for (final String group_identifier : groups)
        {
            if (work.test(group_identifier))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether each text of ours that waits in
     * the group, read as its flush reads them, is the caption of a file of ours that waits for the file's offer
     * (OutgoingAttachmentQueue.captionWaitsFor), which sends it. No read where rule 7 weighs nobody
     * (GroupFileHolderServe.weighs) and decided for no file of ours in this run (OutgoingAttachmentQueue
     * .decidedInGroup).
     */
    private static boolean group_waits_for_files(@NonNull final String group_identifier)
    {
        final long group_num = tox_group_by_groupid__wrapper(group_identifier);
        if (!GroupFileHolderServe.weighs(group_num, group_identifier)
            && !OutgoingAttachmentQueue.decidedInGroup(group_identifier))
        {
            return false;
        }
        final java.util.List<GroupMessage> pending = orma.selectFromGroupMessage().
                group_identifierWithIdEq(group_identifier.toLowerCase(Locale.ENGLISH)).
                directionWithIdEq(1).
                message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX).
                orderBySent_timestampAsc().
                toList();
        for (final GroupMessage row : pending)
        {
            if (!OutgoingAttachmentQueue.captionWaitsFor(group_num,
                                                         OutgoingAttachmentQueue.captionedFile(group_num, row)))
            {
                return false;
            }
        }
        return !pending.isEmpty();
    }

    static void maintain_all_groups()
    {
        if (!is_tox_started || !group_maintenance.due(SystemClock.elapsedRealtime()))
        {
            return;
        }
        fast_group_iterate.startPass();
        try
        {
            final long num_groups = MainActivity.tox_group_get_number_groups();
            if (num_groups <= 0)
            {
                return;
            }
            final long[] group_numbers = MainActivity.tox_group_get_grouplist();
            if (group_numbers == null)
            {
                return;
            }

            for (long group_num : group_numbers)
            {
                if (group_num < 0 || is_group_leave_pending(group_num))
                {
                    continue;
                }
                final String group_identifier = tox_group_by_groupnum__wrapper(group_num);
                if (group_identifier == null || is_group_we_left(group_identifier))
                {
                    continue;
                }
                if (!is_group_active(group_identifier))
                {
                    if (is_group_we_left(group_identifier))
                    {
                        continue;
                    }
                    if (!group_db_row_exists(group_identifier))
                    {
                        // toxcore has the group, the database does not — set_group_active is an
                        // UPDATE and will not create the row, so the group stays invisible in the
                        // chat list. Worth seeing in a log rather than guessing from a stack trace.
                        HelperGeneric.logI(TAG, "maintain_all_groups:no_db_row id=" +
                                                group_identifier_short(group_identifier, false) +
                                                " gn=" + group_num);
                    }
                    set_group_active(group_identifier);
                    HelperGeneric.logI(TAG, "maintain_all_groups:reactivated_inactive id="
                            + group_identifier_short(group_identifier, false) + " gn=" + group_num);
                }

                final int conn = tox_group_is_connected(group_num);
                final long peer_count = Math.max(0L, tox_group_peer_count(group_num));
                final boolean is_public = MainActivity.tox_group_get_privacy_state(group_num) ==
                        ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
                fast_group_iterate.observe(group_identifier,
                        conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value,
                        peer_count, is_public, is_group_mesh_degraded(group_identifier),
                        SystemClock.elapsedRealtime());

                // KHANDAQ (audit #2 finding 1, step 3): periodic re-announcement, before the
                // public/private split so both kinds get it. A peer that joins after us can only
                // learn our signing key from a live packet, and on_group_connected fires only for
                // us — so without this, anyone arriving later could never verify our history.
                // announceToGroup holds a 10-minute per-group interval, so this costs one 112-byte
                // packet per group per ten minutes at most.
                announce_hsk_to_group(group_num, group_identifier, false);

                if (!is_public)
                {
                    maintain_private_group(group_num, group_identifier, conn, peer_count);
                    maintain_group_mesh_health(group_num, group_identifier, conn, peer_count);
                    maintain_group_mesh_keepalive(group_num, group_identifier, conn, peer_count);
                    if (should_run_group_maintenance(group_identifier, group_last_peer_sync_ms, GROUP_PEER_SYNC_INTERVAL_MS))
                    {
                        sync_group_peers_from_tox_to_db(group_num);
                        update_group_in_friendlist(group_identifier);
                    }
                    maybe_log_group_mesh_periodic(group_num, group_identifier);
                    continue;
                }

                if (peer_count > 1L)
                {
                    if (group_alone_since_ms.remove(group_identifier) != null)
                    {
                        reset_group_dht_nudge_backoff(); // KHANDAQ (power, task 10, P4): it found its members
                    }
                    group_udp_hint_shown.remove(group_identifier); // recovered -> re-arm the hint
                    group_udp_hint_suppress_logged.remove(group_identifier);
                }
                else
                {
                    group_alone_since_ms.putIfAbsent(group_identifier, System.currentTimeMillis());
                    if (group_connect_elapsed_ms(group_identifier) >= GROUP_FRIEND_FALLBACK_AFTER_MS)
                    {
                        if (should_run_group_maintenance(group_identifier, group_last_invite_request_ms, 15_000L))
                        {
                            send_group_invite_request_to_known_member_friends(group_identifier);
                            send_group_invite_request_to_friends(group_identifier);
                        }
                    }
                }

                if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
                {
                    final long kickstart_interval = is_group_peer_discovery_in_progress(group_identifier)
                            ? 15_000L : 60_000L;
                    if (peer_count <= 1L && !escalate_if_alone_too_long(group_num, group_identifier)
                        && should_run_group_maintenance(group_identifier, group_last_kickstart_ms, kickstart_interval))
                    {
                        nudge_public_group_dht(group_num, group_identifier);
                    }
                }
                else if (conn == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTING.value)
                {
                    TrifaToxService.wakeup_tox_thread();
                    final long kickstart_interval = is_group_peer_discovery_in_progress(group_identifier)
                            ? 15_000L : 60_000L;
                    if (peer_count <= 1L && !escalate_if_alone_too_long(group_num, group_identifier)
                        && should_run_group_maintenance(group_identifier, group_last_kickstart_ms, kickstart_interval))
                    {
                        nudge_public_group_dht(group_num, group_identifier);
                    }
                    else if (peer_count > 1L
                             && should_run_group_maintenance(group_identifier, group_last_connecting_resync_ms,
                                     30_000L))
                    {
                        schedule_group_message_resync(group_num);
                    }
                    // Stuck CONNECTING with no peers for too long and no friend to fall back on:
                    // tell the user their network is likely blocking UDP discovery (one-shot).
                    if (peer_count <= 1L)
                    {
                        maybe_hint_udp_blocked(group_num, group_identifier);
                    }
                }
                else
                {
                    schedule_group_auto_reconnect(group_num, group_identifier);
                }

                maintain_group_mesh_health(group_num, group_identifier, conn, peer_count);
                maintain_group_mesh_keepalive(group_num, group_identifier, conn, peer_count);

                if (should_run_group_maintenance(group_identifier, group_last_peer_sync_ms, GROUP_PEER_SYNC_INTERVAL_MS))
                {
                    sync_group_peers_from_tox_to_db(group_num);
                    update_group_in_friendlist(group_identifier);
                }
                maybe_log_group_mesh_periodic(group_num, group_identifier);
            }

            // KHANDAQ (power, task 10, P2): public groups were synced again every 40 ticks (0.8 s at 20 ms). The
            // member callbacks sync at once (join, exit, name) and the pass above every GROUP_PEER_SYNC_INTERVAL_MS.
        }
        catch (Exception e)
        {
            Log.w(TAG, "maintain_all_groups:EE:" + e.getMessage());
        }
        finally
        {
            fast_group_iterate.endPass();
        }
    }

    static boolean reconnect_group_if_disconnected(final long group_num, final String group_identifier)
    {
        return reconnect_group_if_disconnected(group_num, group_identifier, false);
    }

    static boolean reconnect_group_if_disconnected(final long group_num, final String group_identifier,
                                                final boolean hard_reset)
    {
        if (group_num < 0 || !is_tox_started || group_identifier == null)
        {
            return false;
        }
        // KHANDAQ (parity GRP-05): a group whose members refused us is asked again in its time (GroupRefusals).
        if (GroupRefusals.holds(group_identifier))
        {
            return false;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            return false;
        }

        try
        {
            if (!hard_reset)
            {
                // -1 = disconnected, 0 = CONNECTING, 1 = CONNECTED.
                // Only revive a genuinely disconnected group: reconnecting a
                // CONNECTING one aborts the announce lookup already in progress.
                final int conn_status = tox_group_is_connected(group_num);
                if (conn_status != TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value)
                {
                    return false;
                }
            }

            clear_group_group_we_left(group_identifier);
            set_group_active(group_identifier);
            if (hard_reset)
            {
                // Public groups: reconnect alone sets update_self_announces in toxcore.
                // disconnect first only breaks DHT announce when no TCP relay is ready yet.
                if (MainActivity.tox_group_get_privacy_state(group_num) ==
                    ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
                {
                    // fall through to reconnect only
                }
                else
                {
                    tox_group_disconnect(group_num);
                    HelperGeneric.update_savedata_file_wrapper_soon();
                    try
                    {
                        Thread.sleep(300L);
                    }
                    catch (InterruptedException ignored)
                    {
                    }
                }
            }
            final int res = tox_group_reconnect(group_num);
            HelperGeneric.logI(TAG, "reconnect_group_if_disconnected:id=" + group_identifier + " gn=" + group_num
                    + " hard=" + hard_reset + " res=" + res);
            HelperGeneric.update_savedata_file_wrapper_soon();
            TrifaToxService.wakeup_tox_thread();
            return true;
        }
        catch (Exception e)
        {
            Log.w(TAG, "reconnect_group_if_disconnected:EE:" + e.getMessage());
            return false;
        }
    }

    @Nullable
    static String normalize_public_group_chat_id(@Nullable final String group_id)
    {
        if (group_id == null)
        {
            return null;
        }
        final String cleaned = group_id.replace(" ", "").
                replace("\r", "").
                replace("\n", "").
                replaceAll("[^a-fA-F0-9]", "");
        if (cleaned.length() != TOX_GROUP_CHAT_ID_SIZE * 2)
        {
            return null;
        }
        return cleaned.toUpperCase(Locale.ENGLISH);
    }

    static boolean wait_for_tox_ready(final long timeout_ms)
    {
        final long deadline = System.currentTimeMillis() + timeout_ms;
        while (System.currentTimeMillis() < deadline)
        {
            if (is_tox_started)
            {
                return true;
            }
            TrifaToxService.wakeup_tox_thread();
            try
            {
                Thread.sleep(100L);
            }
            catch (InterruptedException ignored)
            {
            }
        }
        return is_tox_started;
    }

    static String join_public_group_failure_message(final long join_result)
    {
        if (join_result == -1L)
        {
            return MainActivity.context_s.getString(R.string.join_public_group_failed_not_ready);
        }
        if (join_result == -2L)
        {
            return MainActivity.context_s.getString(R.string.join_public_group_failed_bad_id);
        }
        if (join_result == -5L)
        {
            return MainActivity.context_s.getString(R.string.join_public_group_failed_password);
        }
        if (join_result == -6L)
        {
            return MainActivity.context_s.getString(R.string.join_public_group_failed_network);
        }
        return MainActivity.context_s.getString(R.string.join_public_group_failed);
    }

    static boolean finish_public_group_join(final long new_group_num, @NonNull final String group_identifier,
                                            final boolean show_toast)
    {
        if (new_group_num < 0 || new_group_num >= UINT32_MAX_JAVA)
        {
            return false;
        }

        String resolved_group_identifier = group_identifier;
        ByteBuffer groupid_buf = ByteBuffer.allocateDirect(GROUP_ID_LENGTH * 2);
        if (tox_group_get_chat_id(new_group_num, groupid_buf) == 0)
        {
            byte[] groupid_buffer = new byte[GROUP_ID_LENGTH];
            groupid_buf.get(groupid_buffer, 0, GROUP_ID_LENGTH);
            resolved_group_identifier = bytes_to_hex(groupid_buffer);
        }

        final int privacy_state = MainActivity.tox_group_get_privacy_state(new_group_num);
        HelperGeneric.logI(TAG, "finish_public_group_join:gn=" + new_group_num + " privacy=" + privacy_state +
                " id=" + resolved_group_identifier);

        // KHANDAQ (inbox #137): a group this device did not hold makes it a new member (rule 8).
        final boolean new_member = !NewMemberHistoryClient.heldHere(resolved_group_identifier);
        add_group_wrapper(0, new_group_num, resolved_group_identifier, privacy_state);
        clear_group_group_we_left(resolved_group_identifier);
        NewMemberHistoryClient.onJoined(resolved_group_identifier, new_member);

        if (show_toast)
        {
            display_toast(MainActivity.context_s.getString(R.string.join_public_group_joined), false, 300);
        }
        set_group_active(resolved_group_identifier);
        final int join_conn_status = tox_group_is_connected(new_group_num);
        if (privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)
        {
            // Fresh tox_group_join leaves the group CONNECTING(0) with the announce
            // lookup already running — a reconnect here would restart it from zero.
            // Kick only a disconnected group or a connected-but-peerless one.
            final long peers = tox_group_peer_count(new_group_num);
            if (join_conn_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value
                || (join_conn_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                    && peers <= 1L))
            {
                kickstart_public_group_dht(new_group_num, resolved_group_identifier);
            }
            if (peers <= 1L)
            {
                // in parallel with the DHT lookup, ask friends in the group to invite us
                send_group_invite_request_to_friends(resolved_group_identifier);
                schedule_post_join_peer_discovery(new_group_num, resolved_group_identifier);
            }
        }
        else
        {
            begin_group_connect_attempt(resolved_group_identifier);
            if (tox_group_peer_count(new_group_num) <= 1L)
            {
                send_group_invite_request_to_friends(resolved_group_identifier);
            }
            if (join_conn_status == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value)
            {
                reconnect_group_if_disconnected(new_group_num, resolved_group_identifier, true);
            }
            else if (join_conn_status ==
                     TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
            {
                clear_group_connect_progress(resolved_group_identifier);
            }
        }
        sync_group_peers_from_tox_to_db(new_group_num);
        HelperGeneric.update_savedata_file_wrapper_async();
        TrifaToxService.wakeup_tox_thread();

        try
        {
            final GroupDB conf3 = (GroupDB) orma.selectFromGroupDB().group_identifierEq(
                    resolved_group_identifier.toLowerCase()).toList().get(0);
            CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
            cc.is_friend = COMBINED_IS_GROUP;
            cc.group_item = (GroupDB) GroupDB.deep_copy(conf3);
            if (MainActivity.friend_list_fragment != null)
            {
                MainActivity.friend_list_fragment.modify_friend(cc, cc.is_friend);
            }
        }
        catch (Exception e3)
        {
            HelperGeneric.logI(TAG, "finish_public_group_join:friendlist:EE:" + e3.getMessage());
        }
        return true;
    }

    static void handle_group_join_fail_async(final long group_number, final int fail_type)
    {
        Log.w(TAG, "handle_group_join_fail_async:gn=" + group_number + " fail=" + fail_type);
        final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
        if (group_identifier == null)
        {
            return;
        }
        // KHANDAQ (0.2.57, review): Khandaq Community, full, is not asked again at once (CommunityAutoJoin.waitForRoom).
        if (KhandaqCommunity.waitsForRoom(group_identifier, fail_type))
        {
            CommunityAutoJoin.waitForRoom(group_number);
            update_group_in_friendlist(group_identifier);
            return;
        }
        // KHANDAQ (parity GRP-05, docs/GROUP-SETTINGS.md section 4): no reconnect at once. The group was reconnected
        // here at every refusal and joined by its ID four times in 25 s, never looking at why: a wrong password was
        // sent without end, and the person was told nothing. Now it is asked again in its time (GroupRefusals), the
        // person is told once for each reason, and a refusal for the password offers Enter password (GRP-10).
        GroupRefusals.refused(REFUSALS_CORE, group_identifier, fail_type);
        sync_group_peers_from_tox_to_db(group_number);
        update_group_in_friendlist(group_identifier);
        update_group_in_groupmessagelist(group_identifier);
        GroupInfoActivity.refusalChanged(group_identifier);
    }

    /**
     * KHANDAQ (0.2.57, review): toxcore lets go of a group the app keeps, with its row, its history and its marks:
     * Khandaq Community while it is full (CommunityAutoJoin.waitForRoom), so that toxcore stops asking it. No leave
     * notice: nobody let us in. A friend's late answer to our request to be invited would be taken at once and bring
     * the group straight back, so the request is forgotten too.
     */
    static void let_go_of_group_instance(final long group_num)
    {
        if (group_num < 0 || is_group_leave_pending(group_num))
        {
            return;
        }
        clear_pending_friend_assisted_join(tox_group_by_groupnum__wrapper(group_num));
        final int res = tox_group_leave(group_num, "");
        HelperGeneric.logI(TAG, "let_go_of_group_instance:gn=" + group_num + " res=" + res);
        // toxcore deletes the group on its next iterate. A save that still finds it only makes the next start ask once.
        HelperGeneric.update_savedata_file_wrapper_async();
    }

    /**
     * KHANDAQ (0.2.57, review): whether the retry of a refused join still has a group to bring back. The person may
     * have deleted it meanwhile: its row is gone then, and its "we left" mark with it, and the next try made a new
     * row, unmuted, and for Khandaq Community pinned, every ten seconds while the group refused us. Khandaq Community
     * the person left is never joined by itself again, whatever its row says (its profile's mark).
     */
    private static boolean join_fail_retry_wanted(@NonNull final String group_identifier)
    {
        return group_db_row_exists(group_identifier) && !is_group_we_left(group_identifier)
               && !CommunityAutoJoin.leftByThePerson(group_identifier);
    }

    /**
     * KHANDAQ (parity GRP-05, GRP-10): they let us in (connected, or toxcore's self join once the group's state came): a
     * refusal from now on is said again, and nothing of the invitation is kept (docs/GROUP-SETTINGS.md section 4, rule
     * 7; section 2, rule 6). A join by the group's ID is reported by the self join alone, with no connection callback.
     */
    static void on_group_let_us_in(@Nullable final String group_identifier)
    {
        if (group_identifier != null && GroupRefusals.holdsAnything(group_identifier))
        {
            GroupRefusals.connected(group_identifier);
            GroupInfoActivity.refusalChanged(group_identifier);
        }
        // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 4): in again, the serves that stopped as the group was
        // left go again when asked (stop_ngc_serves_at_leave).
        final java.util.Set<String> stopped = (group_identifier == null) ? null
                : ngc_serves_stopped_at_leave.remove(group_identifier.toLowerCase(Locale.ROOT));
        if (stopped != null)
        {
            for (final String msg_id_hash : stopped)
            {
                ngc_cancelled_sends.remove(ngc_file_progress_key(group_identifier, msg_id_hash));
            }
        }
    }

    /** KHANDAQ (parity GRP-05): the retries of the refused groups, on a thread of their own. */
    private static final java.util.concurrent.ScheduledExecutorService REFUSALS_TIMER =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
                final Thread thread = new Thread(task, "grp-refusals");
                thread.setDaemon(true);
                return thread;
            });
    private static final Object REFUSALS_TIMER_LOCK = new Object();
    @Nullable
    private static java.util.concurrent.ScheduledFuture<?> refusals_next = null;
    /** How long Enter password waits for toxcore to let go of the instance it leaves (two passes of its loop). */
    private static final long REFUSED_INSTANCE_GONE_WAIT_MS = 3_000L;

    /**
     * KHANDAQ (parity GRP-05 and GRP-10, docs/GROUP-SETTINGS.md section 4): toxcore and the screens for the rules of
     * GroupRefusals.
     */
    static final GroupRefusals.Core REFUSALS_CORE = new GroupRefusals.Core()
    {
        @Override
        public long nowMs()
        {
            return android.os.SystemClock.elapsedRealtime();
        }

        @Override
        public boolean inTox(final String chatId)
        {
            return tox_group_by_groupid__wrapper(chatId) >= 0;
        }

        @Override
        public boolean synced(final String chatId)
        {
            return group_synced(tox_group_by_groupid__wrapper(chatId));
        }

        @Override
        public boolean isPublic(final String chatId)
        {
            final int publicState = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
            final long group_num = tox_group_by_groupid__wrapper(chatId);
            if (group_synced(group_num))
            {
                return MainActivity.tox_group_get_privacy_state(group_num) == publicState;
            }
            // Never synced: toxcore holds no state of the group yet, its row says what the group was.
            try
            {
                final List<GroupDB> rows = orma.selectFromGroupDB().group_identifierEq(
                        chatId.toLowerCase(Locale.ENGLISH)).toList();
                return !rows.isEmpty() && rows.get(0).privacy_state == publicState;
            }
            catch (Exception e)
            {
                return false;
            }
        }

        @Override
        public boolean community(final String chatId)
        {
            return KhandaqCommunity.isCommunity(chatId);
        }

        @Override
        public boolean wanted(final String chatId)
        {
            return join_fail_retry_wanted(chatId);
        }

        @Override
        public void reconnect(final String chatId)
        {
            final long group_num = tox_group_by_groupid__wrapper(chatId);
            if (group_num < 0 || !is_tox_started)
            {
                return;
            }
            final int res = tox_group_reconnect(group_num);
            HelperGeneric.logI(TAG, "refused_group_asked_again:id=" + group_identifier_short(chatId, false)
                    + " gn=" + group_num + " res=" + res);
            HelperGeneric.update_savedata_file_wrapper_soon();
            TrifaToxService.wakeup_tox_thread();
        }

        @Override
        public void dropAssistedJoin(final String chatId)
        {
            clear_pending_friend_assisted_join(chatId);
        }

        @Override
        public void tell(final String chatId, final GroupJoinRefusals.Reason reason)
        {
            AirGroupPasswordPrompt.tellRefusal(chatId, reason);
        }

        @Override
        public void schedule(final long delayMs)
        {
            synchronized (REFUSALS_TIMER_LOCK)
            {
                if (refusals_next != null)
                {
                    refusals_next.cancel(false);
                }
                refusals_next = REFUSALS_TIMER.schedule(HelperGroup::retry_refused_groups, delayMs,
                                                        java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        }

        @Override
        public void leave(final String chatId)
        {
            final long group_num = tox_group_by_groupid__wrapper(chatId);
            if (group_num < 0)
            {
                return;
            }
            let_go_of_group_instance(group_num);
            // toxcore deletes a group it was asked to leave on its next iterate, and joins it again only after.
            final long deadline = System.currentTimeMillis() + REFUSED_INSTANCE_GONE_WAIT_MS;
            while (tox_group_by_groupid__wrapper(chatId) >= 0 && System.currentTimeMillis() < deadline)
            {
                TrifaToxService.wakeup_tox_thread();
                try
                {
                    Thread.sleep(50L);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        @Override
        public void joinById(final String chatId, final String password)
        {
            join_public_group_by_id(chatId, password, false);
        }
    };

    /** KHANDAQ (parity GRP-05): the refused groups whose time came; while our own node is offline, a little later. */
    private static void retry_refused_groups()
    {
        if (!is_tox_started)
        {
            return;
        }
        if (global_self_connection_status == TOX_CONNECTION_NONE.value)
        {
            REFUSALS_CORE.schedule(30_000L);
            return;
        }
        try
        {
            GroupRefusals.retryDue(REFUSALS_CORE);
        }
        catch (Exception e)
        {
            Log.w(TAG, "retry_refused_groups:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (parity GRP-05, GRP-10): whether this device has the group's shared state: toxcore gives its name then,
     * never an empty one. A group joined by its ID, or by an invitation, has none until a member gave it.
     */
    static boolean group_synced(final long group_num)
    {
        if (group_num < 0)
        {
            return false;
        }
        try
        {
            final String name = MainActivity.tox_group_get_name(group_num);
            return name != null && !name.isEmpty() && !"-1".equals(name);
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    /** {@link #group_synced(long)} of the group of {@code group_identifier}. */
    static boolean group_synced(@Nullable final String group_identifier)
    {
        return group_identifier != null && group_synced(tox_group_by_groupid__wrapper(group_identifier));
    }

    static boolean join_public_group_by_id(final String group_id, final boolean show_toast)
    {
        return join_public_group_by_id(group_id, null, show_toast);
    }

    static boolean join_public_group_by_id(final String group_id, @Nullable final String password, final boolean show_toast)
    {
        return join_public_group_by_id(group_id, password, show_toast, null);
    }

    /**
     * E21: with {@code failures}, a failed join hands its words to the screen that asked, to say at its
     * Join button, instead of a toast; {@code show_toast} then decides only the confirmation of a join.
     * The sink is called on this (worker) thread.
     */
    static boolean join_public_group_by_id(final String group_id, @Nullable final String password, final boolean show_toast,
                                           @Nullable final java.util.function.Consumer<String> failures)
    {
        return join_public_group_by_id(group_id, password, show_toast, failures, null);
    }

    /**
     * KHANDAQ (0.2.57, review): with {@code still_wanted}, a join the person did not ask for just now (Khandaq
     * Community's by itself, the retry of a refused join) asks before each step that would bring the group into
     * toxcore or give it a row, and stops once the answer is no: the person left the group or deleted it meanwhile,
     * or another tox session began (a profile import, or a logout and login, start tox again in this process). An
     * instance this join made by then is left again; one that was there before stays as it was.
     */
    static boolean join_public_group_by_id(final String group_id, @Nullable final String password, final boolean show_toast,
                                           @Nullable final java.util.function.Consumer<String> failures,
                                           @Nullable final java.util.function.BooleanSupplier still_wanted)
    {
        try
        {
            final String normalized_group_id = normalize_public_group_chat_id(group_id);
            if (normalized_group_id == null)
            {
                say_join_failure(join_public_group_failure_message(-2L), show_toast, failures);
                return false;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): a group kept with the line of a ban is not joined
            // again by its ID or its link. Asked for by the person, the toast or the screen says that line; Delete of
            // the group lifts it.
            if (GroupModeration.refusesJoin(normalized_group_id))
            {
                if (still_wanted == null)
                {
                    say_join_failure(MainActivity.context_s.getString(R.string.air_group_moderation_banned), true,
                                     failures);
                }
                return false;
            }

            HelperGeneric.logI(TAG, "join_group:group_id:>" + normalized_group_id + "<");
            if (still_wanted == null)
            {
                // KHANDAQ (parity GRP-05, GRP-10): asked for by the person: a refusal from before is said again, and a
                // password is kept for the invitation a friend answers this join with (docs/GROUP-SETTINGS.md
                // section 4, rules 7 and 8; section 2, rule 6).
                GroupRefusals.askedAgain(normalized_group_id);
                GroupPasswordJoin.keepForJoinById(normalized_group_id, password);
            }

            if (!wait_for_tox_ready(12000L))
            {
                say_join_failure(join_public_group_failure_message(-1L), show_toast, failures);
                return false;
            }
            if (!join_still_wanted(still_wanted))
            {
                HelperGeneric.logI(TAG, "join_group:no longer wanted, stopped once tox was ready");
                return false;
            }

            // KHANDAQ (QA live, F11): a group we are still leaving: the old instance goes first.
            if (!finish_pending_group_leave_before_join(normalized_group_id))
            {
                say_join_failure(join_public_group_failure_message(-1L), show_toast, failures);
                return false;
            }

            long existing_group_num = tox_group_by_groupid__wrapper(normalized_group_id);
            if (existing_group_num >= 0)
            {
                HelperGeneric.logI(TAG, "join_group:already_in_tox gn=" + existing_group_num);
                return finish_join_if_wanted(existing_group_num, normalized_group_id, show_toast, still_wanted, false);
            }

            TrifaToxService.bootstrap_fast_set();
            TrifaToxService.wakeup_tox_thread();

            ByteBuffer join_chat_id_buffer = ByteBuffer.allocateDirect(TOX_GROUP_CHAT_ID_SIZE);
            byte[] data_join = HelperGeneric.hex_to_bytes(normalized_group_id);
            if (data_join == null || data_join.length != TOX_GROUP_CHAT_ID_SIZE)
            {
                return false;
            }
            join_chat_id_buffer.put(data_join);
            join_chat_id_buffer.rewind();

            long new_group_num = -1L;
            long last_join_result = -99L;
            for (int attempt = 0; attempt < 8; attempt++)
            {
                if (attempt > 0)
                {
                    TrifaToxService.wakeup_tox_thread();
                    try
                    {
                        Thread.sleep(800L * attempt);
                    }
                    catch (InterruptedException ignored)
                    {
                    }
                    existing_group_num = tox_group_by_groupid__wrapper(normalized_group_id);
                    if (existing_group_num >= 0)
                    {
                        HelperGeneric.logI(TAG, "join_group:appeared_in_tox attempt=" + attempt + " gn=" + existing_group_num);
                        return finish_join_if_wanted(existing_group_num, normalized_group_id, show_toast, still_wanted,
                                                     false);
                    }
                }

                if (!join_still_wanted(still_wanted))
                {
                    HelperGeneric.logI(TAG, "join_group:no longer wanted, stopped before attempt=" + attempt);
                    return false;
                }
                join_chat_id_buffer.rewind();
                new_group_num = MainActivity.tox_group_join(join_chat_id_buffer, TOX_GROUP_CHAT_ID_SIZE,
                                                            get_group_peer_join_name(normalized_group_id), password);
                last_join_result = new_group_num;
                HelperGeneric.logI(TAG, "join_group:attempt=" + attempt + " groupnum=" + new_group_num);
                if ((new_group_num >= 0) && (new_group_num < UINT32_MAX_JAVA))
                {
                    break;
                }

                existing_group_num = tox_group_by_groupid__wrapper(normalized_group_id);
                if (existing_group_num >= 0)
                {
                    HelperGeneric.logI(TAG, "join_group:already_exists_after_fail gn=" + existing_group_num +
                            " err=" + new_group_num);
                    return finish_join_if_wanted(existing_group_num, normalized_group_id, show_toast, still_wanted,
                                                 false);
                }
            }

            HelperGeneric.update_savedata_file_wrapper_async();
            if ((new_group_num >= 0) && (new_group_num < UINT32_MAX_JAVA))
            {
                HelperGeneric.logI(TAG, "join_group:new groupnum:=" + new_group_num);
                return finish_join_if_wanted(new_group_num, normalized_group_id, show_toast, still_wanted, true);
            }

            say_join_failure(join_public_group_failure_message(last_join_result), show_toast, failures);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "join_group:EE01:" + e.getMessage());
        }
        return false;
    }

    private static void say_join_failure(final String words, final boolean show_toast,
                                         @Nullable final java.util.function.Consumer<String> failures)
    {
        if (failures != null)
        {
            failures.accept(words);
        }
        else if (show_toast)
        {
            display_toast(words, false, 300);
        }
    }

    /** KHANDAQ (0.2.57, review): whether a join goes on (join_public_group_by_id); a join without the question does. */
    private static boolean join_still_wanted(@Nullable final java.util.function.BooleanSupplier still_wanted)
    {
        return (still_wanted == null) || still_wanted.getAsBoolean();
    }

    /**
     * KHANDAQ (0.2.57, review): finish_public_group_join, which gives the group its row and clears its "we left" mark,
     * while the join is still wanted. Otherwise the join ends here: toxcore leaves the instance this join made
     * ({@code made_by_this_join}), which would go on looking for the group, and no row is made.
     */
    private static boolean finish_join_if_wanted(final long group_num, @NonNull final String group_identifier,
                                                 final boolean show_toast,
                                                 @Nullable final java.util.function.BooleanSupplier still_wanted,
                                                 final boolean made_by_this_join)
    {
        if (join_still_wanted(still_wanted))
        {
            return finish_public_group_join(group_num, group_identifier, show_toast);
        }
        if (made_by_this_join)
        {
            tox_group_leave(group_num, "");
        }
        HelperGeneric.logI(TAG, "join_group:no longer wanted, stopped gn=" + group_num + " left=" + made_by_this_join);
        return false;
    }

    static void do_join_public_group(Intent data)
    {
        try
        {
            final String group_id = data.getStringExtra("group_id");
            join_public_group_by_id(group_id, true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "join_group:EE01:" + e.getMessage());
        }
    }

    static void handle_incoming_group_file(long group_number, long peer_id, byte[] data, long length, long header)
    {
        // HINT: ok we have a group file
        global_last_activity_for_battery_savings_ts = System.currentTimeMillis();

        try
        {
            long res = tox_group_self_get_peer_id(group_number);
            if (res == peer_id)
            {
                // HINT: do not add our own messages, they are already in the DB!
                HelperGeneric.logI(TAG, "group_custom_packet_cb:gn=" + group_number + " peerid=" + peer_id + " ignoring own file");
                return;
            }

            boolean do_notification = true;
            boolean do_badge_update = true;
            String group_id = "-1";
            GroupDB group_temp = null;

            try
            {
                group_id = tox_group_by_groupnum__wrapper(group_number);
                group_temp = (GroupDB) orma.selectFromGroupDB().
                        group_identifierEq(group_id.toLowerCase()).
                        toList().get(0);
            }
            catch (Exception ignored)
            {
            }

            if (group_id.compareTo("-1") == 0)
            {
                AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_file_unreadable), true);
                return;
            }

            if ((group_temp != null)
                && (group_temp.group_identifier.toLowerCase().compareTo(group_id.toLowerCase()) != 0))
            {
                AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_file_unreadable), true);
                return;
            }

            final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);

            String groupname = null;
            try
            {
                if ((group_temp != null) && ChatMute.isMutedNow(group_temp.muted_until))
                {
                    do_notification = false;
                }
                if (group_notification_silent_peer_get(group_id, peer_pubkey))
                {
                    do_notification = false;
                }
                if (group_temp != null)
                {
                    groupname = group_display_text(group_temp.name); // docs/NAMES.md §8
                }
            }
            catch (Exception e)
            {
                // e.printStackTrace();
                do_notification = false;
            }

            if (group_message_list_activity != null)
            {
                //HelperGeneric.logI(TAG,
                //      "group_custom_packet_cb:noti_and_badge:002group:" + group_message_list_activity.get_current_group_id() + ":" + group_id);
                if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id))
                {
                    // KHANDAQ (2026-11-20, notification parity): as for a text (the live callback above), the chat
                    // on screen gets no badge and the short message sound from show_msg_notification.
                    // KHANDAQ (GRP-16): where the screen shows every row of the group, as for a text.
                    if (group_message_list_activity.shows_every_row_of(group_id))
                    {
                        do_badge_update = false;
                    }
                }
            }

            // KHANDAQ (parity GRP-09, GRP-08; docs/DESIGN-group-mentions-hidden.md): as for a text of the member, and a
            // file mentions nobody. KHANDAQ (GRP-16, 12.15): the group on screen keeps its sound, whatever its place.
            if (GroupHiddenMembers.isHidden(group_id, peer_pubkey))
            {
                do_notification = false;
            }
            else if (do_badge_update && GroupAttention.switchQuietsNow(GroupAttention.Kind.FILE, false)
                     && !HelperMsgNotification.is_viewing_group_chat(group_id))
            {
                do_notification = false;
            }

            ByteBuffer hash_bytes = ByteBuffer.allocateDirect(TOX_HASH_LENGTH);
            hash_bytes.put(data, 8, 32);
            //HelperGeneric.logI(TAG, "group_custom_packet_cb:filename:"+hash_bytes.arrayOffset()+" "
            //           +hash_bytes.limit()+" "+hash_bytes.array().length);
            //HelperGeneric.logI(TAG, "group_custom_packet_cb:hash_bytes hex="
            //           + HelperGeneric.bytesToHex(hash_bytes.array(),hash_bytes.arrayOffset(),hash_bytes.limit()));

            String filename = "image.jpg";
            try
            {
                ByteBuffer filename_bytes = ByteBuffer.allocateDirect(TOX_MAX_FILENAME_LENGTH);
                filename_bytes.put(data, 8 + 32 + 4, TOX_MAX_FILENAME_LENGTH);
                filename = utf8_string_from_bytes_with_padding(filename_bytes,
                                                               TOX_MAX_FILENAME_LENGTH,
                                                               "image.jpg");
                HelperGeneric.logI(TAG,"group_custom_packet_cb:filename str=" + filename);

                //HelperGeneric.logI(TAG, "group_custom_packet_cb:filename:"+filename_bytes.arrayOffset()+" "
                //+filename_bytes.limit()+" "+filename_bytes.array().length);
                //HelperGeneric.logI(TAG, "group_custom_packet_cb:filename hex="
                //           + HelperGeneric.bytesToHex(filename_bytes.array(),filename_bytes.arrayOffset(),filename_bytes.limit()));
            }
            catch(Exception e)
            {
                e.printStackTrace();
            }

            long file_size = length - header;
            if (file_size < 1)
            {
                HelperGeneric.logI(TAG, "group_custom_packet_cb: file size less than 1 byte");
                return;
            }

            String filename_corrected = get_incoming_filetransfer_local_filename(filename, group_id.toLowerCase());

            // HelperGeneric.logI(TAG, "group_custom_packet_cb:filename=" + filename + " filename_corrected=" + filename_corrected);

            GroupMessage m = new GroupMessage();
            m.is_new = do_badge_update;
            m.tox_group_peer_pubkey = peer_pubkey;
            m.direction = 0; // msg received
            // KHANDAQ (16.12.2026): the member's role by its key, -1 when it is not in the group now (member_role_for_row).
            m.tox_group_peer_role = member_role_for_row(group_number, peer_pubkey);
            m.TOX_MESSAGE_TYPE = 0;
            m.read = false;
            m.tox_group_peername = null;
            m.private_message = 0;
            m.group_identifier = group_id.toLowerCase();
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
            // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): dated by when its packet says it was sent.
            NgcGroupFileTransfer.dateTheirFile(m, LargeFileRules.createdSentMs(data, (int) length),
                                               System.currentTimeMillis());
            m.message_id_tox = "";
            m.was_synced = false;
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            m.path_name = VFS_PREFIX + VFS_FILE_DIR + "/" + m.group_identifier + "/";
            m.file_name = filename_corrected;
            // KHANDAQ (MSG-24): the name it came with, which a forward sends it under.
            m.file_name_came = filename;
            m.filename_fullpath = m.path_name + m.file_name;
            m.storage_frame_work = false;
            m.msg_id_hash = bytebuffer_to_hexstring(hash_bytes, true);
            m.filesize = file_size;

            if (group_incoming_file_exists(group_id, m.msg_id_hash))
            {
                HelperGeneric.logI(TAG, "group_custom_packet_cb:duplicate file msg_id_hash=" + m.msg_id_hash);
                return;
            }
            // KHANDAQ (tester 21.11, 8256/8261): nor a file deleted here, before anything is written.
            if (HelperMessageDelete.isDeletedGroupFile(group_id, peer_pubkey, m.msg_id_hash))
            {
                HelperGeneric.logI(TAG, "group_custom_packet_cb:deleted here, not stored again");
                return;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor one that an entry of the group's
            // moderation keeps out, before anything is written either.
            if (!GroupModeration.admitsLive(group_id, peer_pubkey, GroupModerationRules.WHAT_FILE, m.msg_id_hash))
            {
                return;
            }
            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 3): its author's signature (02 52)
            // follows it from the same peer, of the bytes it carries; the row they make is stored below.
            GroupFileSignature.onOffer(m.group_identifier, peer_pubkey, GroupFileSignature.ofSingle(data, (int) length),
                                       System.currentTimeMillis());

            try
            {
                m.tox_group_peername = group_peer_name_to_keep(m.group_identifier, m.tox_group_peer_pubkey, -1L);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            m.text = HelperFiletransfer.buildOutgoingFileMessageText(context_s, filename_corrected, file_size);

            info.guardianproject.iocipher.File f1 = new info.guardianproject.iocipher.File(
                    m.path_name + "/" + m.file_name);
            info.guardianproject.iocipher.File f2 = new info.guardianproject.iocipher.File(f1.getParent());
            f2.mkdirs();

            // KHANDAQ (#120 / Figma "Загрузка вложений"): only auto-save the group file when policy allows
            // (Всегда, or Только Wi-Fi on Wi-Fi) OR the user explicitly tapped download for it. On Никогда
            // the message is still inserted (shown as not-downloaded) so a later manual tap re-fetches it.
            if (ngc_incoming_download_allowed(group_id, m.msg_id_hash, m.file_name, m.filesize, peer_pubkey))
            {
                save_group_incoming_file(m.path_name, m.file_name, data, header, file_size);
            }

            final long new_msg_id;
            if (group_message_list_activity != null)
            {
                if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id.toLowerCase()))
                {
                    new_msg_id = insert_into_group_message_db(m, true);
                }
                else
                {
                    new_msg_id = insert_into_group_message_db(m, false);
                }
            }
            else
            {
                new_msg_id = insert_into_group_message_db(m, false);
                HelperGeneric.logI(TAG, "group_custom_packet_cb:new_msg_id=" + new_msg_id);
            }

            HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
        HelperFriend.add_all_friends_clear_wrapper(0);

            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 67): nor a file of a topic muted here; a file
            // mentions nobody.
            if (ForumTopicNotify.holdsBack(group_id, m.forum_topic, false))
            {
                do_notification = false;
            }
            // KHANDAQ (task 31; the audit of MSG-34, 3c): not one that was not stored or came after its end.
            if (do_notification && AutoDeleteGroup.fileTold(group_id, new_msg_id))
            {
                // KHANDAQ (0.2.64): the file's kind in words, as for a file of one person (MainActivity).
                // KHANDAQ (0.2.69, group message wakes): with the event key a wake for the file carried (gf:).
                // KHANDAQ (GRP-24): told as it came, as before; the time it was sent dates its row only.
                // KHANDAQ (GRP-16, rule 61): in the notification of its place.
                change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m), groupname,
                                        HelperMsgNotification.media_label_for_filename(context_s, filename_corrected),
                                        m.rcvd_timestamp, m.tox_group_peer_pubkey,
                                        PushPreviewSeen.forGroupFile(m.msg_id_hash));
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static void send_ngch_request(final String group_identifier, final String peer_pubkey)
    {
        send_ngch_request(group_identifier, peer_pubkey, false);
    }

    static void send_ngch_request(final String group_identifier, final String peer_pubkey, final boolean immediate)
    {
        // KHANDAQ (task 19A, PWR-02): the peer's number by one call into toxcore (group_peer_number_by_key), here and
        // as the request goes; each was a walk over toxcore's whole list, two for each member who joined a public group.
        try
        {
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            long res = tox_group_self_get_peer_id(group_num);
            if (res == group_peer_number_by_key(group_num, peer_pubkey))
            {
                return;
            }
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (docs/NETWORK.md C6 rule 35): as with a request to all, after an absence two members get the long
        // request as well.
        NgcHistoryCatchUpClient.requested(group_identifier);

        final Thread t = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    if (!immediate)
                    {
                        final Random rand = new Random();
                        Thread.sleep(1000L * (1 + rand.nextInt(7)));
                    }
                    final long group_num = tox_group_by_groupid__wrapper(group_identifier);
                    send_ngch_keepalive_packet(group_num, group_peer_number_by_key(group_num, peer_pubkey));
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** Lightweight private packet to unreachable group peers (keepalive + history-sync request). */
    static boolean send_ngch_keepalive_packet(final long group_num, final long peer_id)
    {
        if (group_num < 0 || peer_id < 0 || !is_tox_started)
        {
            return false;
        }
        try
        {
            if (peer_id == tox_group_self_get_peer_id(group_num))
            {
                return false;
            }
            final int data_length = 6 + 1 + 1;
            final ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);
            data_buf.put((byte) 0x66);
            data_buf.put((byte) 0x77);
            data_buf.put((byte) 0x88);
            data_buf.put((byte) 0x11);
            data_buf.put((byte) 0x34);
            data_buf.put((byte) 0x35);
            data_buf.put((byte) 0x1);
            data_buf.put((byte) 0x1);
            final byte[] data = new byte[data_length];
            data_buf.rewind();
            data_buf.get(data);
            final int result = tox_group_send_custom_private_packet(group_num, peer_id, 1, data, data_length);
            return is_ngc_custom_packet_send_ok(result);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    static void send_ngch_delivery_receipt(final long group_number, final long peer_id, final String message_id_tox)
    {
        if (group_number < 0 || peer_id < 0 || message_id_tox == null || message_id_tox.length() < 4)
        {
            return;
        }

        final Thread t = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    Thread.sleep(200);
                    final int data_length = 6 + 1 + 1 + 4;
                    final ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);
                    data_buf.put((byte) 0x66);
                    data_buf.put((byte) 0x77);
                    data_buf.put((byte) 0x88);
                    data_buf.put((byte) 0x11);
                    data_buf.put((byte) 0x34);
                    data_buf.put((byte) 0x35);
                    data_buf.put((byte) 0x1);
                    data_buf.put((byte) 0x4);
                    try
                    {
                        data_buf.put(HelperGeneric.hex_to_bytes(message_id_tox), 0, 4);
                    }
                    catch (Exception e)
                    {
                        return;
                    }
                    final byte[] data = new byte[data_length];
                    data_buf.rewind();
                    data_buf.get(data);
                    final int result = tox_group_send_custom_private_packet(group_number, peer_id, 1, data, data_length);
                    HelperGeneric.logI(TAG, "send_ngch_delivery_receipt:gn=" + group_number + " peer=" + peer_id
                            + " msg_id=" + message_id_tox + " result=" + result);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };
        t.start();
    }

    static void handle_incoming_group_delivery_receipt(final long group_number, final long peer_id,
                                                      final byte[] data, final int length)
    {
        if (length < (6 + 1 + 1 + 4))
        {
            return;
        }

        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (group_identifier == null)
            {
                return;
            }

            final String message_id_tox = HelperGeneric.bytesToHex(data, 8, 4).toLowerCase(Locale.ENGLISH);
            final String acker_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
            // KHANDAQ (0.2.56): a peer that confirmed our row is not served it again (NgcHistoryServeLedger).
            NgcHistoryServeLedger.markHeld(group_identifier, acker_pubkey, message_id_tox);
            bump_outgoing_group_delivery_confirmation(group_identifier, message_id_tox, acker_pubkey);
            HelperGeneric.logI(TAG, "group_delivery_ack:recv gn=" + group_number + " peer=" + peer_id + " msg_id=" + message_id_tox);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handle_incoming_group_delivery_receipt:EE:" + e.getMessage());
        }
    }

    private static void bump_outgoing_group_delivery_confirmation(final String group_identifier,
                                                                  final String message_id_tox,
                                                                  final String acker_pubkey)
    {
        if (acker_pubkey == null || acker_pubkey.length() < 10)
        {
            return;
        }

        try
        {
            final List<GroupMessage> list = orma.selectFromGroupMessage().group_identifierWithIdEq(
                    group_identifier.toLowerCase()).directionWithIdEq(1).message_id_toxEq(message_id_tox).toList();
            if (list.isEmpty())
            {
                return;
            }

            final GroupMessage gmsg = list.get(0);
            if (acker_pubkey.equalsIgnoreCase(gmsg.tox_group_peer_pubkey))
            {
                return;
            }

            if (acker_pubkey.equalsIgnoreCase(gmsg.tox_group_peer_pubkey_syncer_01)
                || acker_pubkey.equalsIgnoreCase(gmsg.tox_group_peer_pubkey_syncer_02)
                || acker_pubkey.equalsIgnoreCase(gmsg.tox_group_peer_pubkey_syncer_03))
            {
                return;
            }

            final long now = System.currentTimeMillis();
            if (gmsg.sync_confirmations == 0)
            {
                orma.updateGroupMessage().group_identifierWithIdEq(group_identifier.toLowerCase()).directionWithIdEq(1).
                        message_id_toxEq(message_id_tox).sync_confirmations(1).
                        tox_group_peer_pubkey_syncer_01(acker_pubkey).
                        tox_group_peer_pubkey_syncer_01_sent_timestamp(now).execute();
                gmsg.sync_confirmations = 1;
                gmsg.tox_group_peer_pubkey_syncer_01 = acker_pubkey;
            }
            else if (gmsg.sync_confirmations == 1)
            {
                orma.updateGroupMessage().group_identifierWithIdEq(group_identifier.toLowerCase()).directionWithIdEq(1).
                        message_id_toxEq(message_id_tox).sync_confirmations(2).
                        tox_group_peer_pubkey_syncer_02(acker_pubkey).
                        tox_group_peer_pubkey_syncer_02_sent_timestamp(now).execute();
                gmsg.sync_confirmations = 2;
                gmsg.tox_group_peer_pubkey_syncer_02 = acker_pubkey;
            }
            else if (gmsg.sync_confirmations == 2)
            {
                orma.updateGroupMessage().group_identifierWithIdEq(group_identifier.toLowerCase()).directionWithIdEq(1).
                        message_id_toxEq(message_id_tox).sync_confirmations(3).
                        tox_group_peer_pubkey_syncer_03(acker_pubkey).
                        tox_group_peer_pubkey_syncer_03_sent_timestamp(now).execute();
                gmsg.sync_confirmations = 3;
                gmsg.tox_group_peer_pubkey_syncer_03 = acker_pubkey;
            }
            else
            {
                orma.updateGroupMessage().group_identifierWithIdEq(group_identifier.toLowerCase()).directionWithIdEq(1).
                        message_id_toxEq(message_id_tox).sync_confirmations(gmsg.sync_confirmations + 1).execute();
                gmsg.sync_confirmations++;
            }

            update_group_message_in_list(gmsg);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "bump_outgoing_group_delivery_confirmation:EE:" + e.getMessage());
        }
    }

    /** Push recent local messages to every online peer (fallback when tox mesh delivery is delayed). */
    static void sync_group_message_history_to_all_peers(final long group_number)
    {
        if (group_number < 0 || !is_tox_started)
        {
            return;
        }
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (group_identifier == null)
            {
                return;
            }
            // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): the 130 minutes are public groups only;
            // a privacy that cannot be read is not public.
            if (!NgcHistoryPrivacy.servesRecent(group_number))
            {
                HelperGeneric.logI(TAG, "sync_group_message_history_to_all_peers:not a public group, nothing served");
                return;
            }
            final long self_peer_id = tox_group_self_get_peer_id(group_number);
            final long[] peers = tox_group_get_peerlist(group_number);
            int sync_targets = 0;
            if (peers != null)
            {
                for (long peer_id : peers)
                {
                    if (peer_id >= 0 && peer_id != self_peer_id)
                    {
                        sync_group_message_history(group_number, peer_id);
                        sync_targets++;
                    }
                }
            }
            HelperGeneric.logI(TAG, "sync_group_message_history_to_all_peers:gn=" + group_number
                    + " gid=" + group_identifier_short(group_identifier, false)
                    + " tox_peers=" + Math.max(0L, tox_group_peer_count(group_number))
                    + " sync_targets=" + sync_targets);
        }
        catch (Exception e)
        {
            Log.w(TAG, "sync_group_message_history_to_all_peers:EE:" + e.getMessage());
        }
    }

    static void request_group_media_resync(final GroupMessage message)
    {
        if (message == null || message.group_identifier == null)
        {
            return;
        }

        try
        {
            final long group_num = tox_group_by_groupid__wrapper(message.group_identifier);
            if (group_num >= 0)
            {
                sync_group_message_history_to_all_peers(group_num);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "request_group_media_resync:EE:" + e.getMessage());
        }
    }

    static void sync_group_message_history(final long group_number, final long peer_id)
    {
        sync_group_message_history(group_number, peer_id, NgcHistoryCatchUp.PLAIN);
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rules 35 and 36): {@code long_since} is the since of a long request, in Unix seconds
     * (NgcHistoryCatchUp.readRequest), or NgcHistoryCatchUp.PLAIN: after the 130 minutes the serve sends its long part,
     * of the member's missed rows from then.
     */
    static void sync_group_message_history(final long group_number, final long peer_id, final long long_since)
    {
        // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): every serve of the 130 minutes comes here,
        // the answer to 01 01 and every path that serves by itself (the group connecting or opened, a member back, a
        // reconnect, the network back, a resync after a message or a file that did not get through): only in a public
        // group, and a privacy that cannot be read is not public. A new member's session serves on its own path
        // (NewMemberHistoryServer, rule 14).
        if (!NgcHistoryPrivacy.servesRecent(group_number))
        {
            HelperGeneric.logI(TAG, "sync_group_message_history:not a public group, nothing served");
            return;
        }
        final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
        final String group_identifier = tox_group_by_groupnum__wrapper(group_number);

        try
        {
            // KHANDAQ (task 19A, PWR-02): the peer is the one of this number; its number was found again by a walk over
            // toxcore's whole list of peers for the key the number gave.
            long res = tox_group_self_get_peer_id(tox_group_by_groupid__wrapper(group_identifier));
            if (res == peer_id)
            {
                // HINT: ignore self
                HelperGeneric.logI(TAG, "sync_group_message_history:dont send to self");
                return;
            }
        }
        catch(Exception ignored)
        {
        }

        // KHANDAQ (audit 2026-08-20): an 8-byte packet must not be able to buy a full history
        // rebuild, and certainly not one per packet. Serving this scans the group's whole message
        // table out of the encrypted database and re-sends every matching row, so an unlimited loop
        // from one peer was a remote denial of service; iOS has had the same 20s per-peer cooldown
        // since OCTNgcGroupHistSync.m was written. Keyed on the peer's stable public key, because
        // NGC peer ids churn and the attacker can cause that churn.
        // KHANDAQ (docs/NETWORK.md C6 rule 36): and the long part of a long request 30 minutes after the last one to
        // the member; within the 20 s a long request gets its long part alone.
        final long request_ms = System.currentTimeMillis();
        final boolean serves_recent = NgcHistoryRequestPolicy.allowRequest(group_identifier, peer_pubkey, request_ms);
        final boolean serves_long = long_since >= 0L
                                    && NgcHistoryRequestPolicy.allowLongPart(group_identifier, peer_pubkey, request_ms);
        if (!serves_recent && !serves_long)
        {
            HelperGeneric.logI(TAG, "sync_group_message_history:request cooldown -> dropping");
            return;
        }

        final Runnable serve_history = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    final int history_window_seconds = TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK;
                    final long serve_ms = System.currentTimeMillis();
                    final long sync_from_ts = history_window_seconds <= 0
                            ? 0
                            : serve_ms - (history_window_seconds * 1000L);

                    // HelperGeneric.logI(TAG, "sync_group_message_history:sync_from_ts:" + sync_from_ts);

                    final List<com.zoffcc.applications.sorm.GroupMessage> rows_of_serve =
                            orma.selectFromGroupMessage()
                            .group_identifierEq(group_identifier)
                            // .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                            .private_messageEq(0)
                            .tox_group_peer_pubkeyNotEq("-1")
                            .sent_timestampGt(sync_from_ts)
                            .orderByRcvd_timestampAsc()
                            .toList();
                    Iterator<com.zoffcc.applications.sorm.GroupMessage> i1 = rows_of_serve.iterator();

                    // HelperGeneric.logI(TAG, "sync_group_message_history:i1:" + i1);

                    // KHANDAQ (0.2.56): rows this peer is known to hold are left out (NgcHistoryServeLedger).
                    // Every serve used to re-send the whole window, and the churn of one member served every
                    // member again: 200-370 packets a minute for an hour after a 64-part text in QA.
                    // KHANDAQ (docs/NETWORK.md C6 rule 36): none when the long part goes alone.
                    final NgcHistoryServeLedger.Serve ledger_serve = !serves_recent ? null
                            : NgcHistoryServeLedger.beginServe(group_identifier, peer_pubkey,
                                                               System.currentTimeMillis());
                    // KHANDAQ (docs/NETWORK.md C6 rule 36): the rows of the long part, between since and the 130
                    // minutes, written after this device first saw the member.
                    final GroupPeerDB asker_row = serves_long
                            ? lookup_group_peer_by_pubkey(group_identifier, peer_pubkey) : null;
                    // Read only when they can be there: none of a member never seen, or seen first within the 130
                    // minutes. The database gives the newest rows of text and file after the later of since and the
                    // first sight, first-hand, not the member's own, NgcHistoryCatchUp.LONG_PART_READ of them at most;
                    // longPart checks each row again.
                    final long long_from = (asker_row == null) ? 0L
                            : Math.max(long_since * 1000L, asker_row.first_join_timestamp);
                    final NgcHistoryCatchUp.LongPart long_part =
                            (asker_row == null || asker_row.first_join_timestamp <= 0L || long_from >= sync_from_ts)
                            ? NgcHistoryCatchUp.LongPart.NONE
                            : NgcHistoryCatchUp.longPart(orma.selectFromGroupMessage()
                                                                 .group_identifierEq(group_identifier)
                                                                 .private_messageEq(0)
                                                                 .tox_group_peer_pubkeyNotEq("-1")
                                                                 .tox_group_peer_pubkeyNotEq(peer_pubkey)
                                                                 .was_syncedEq(false)
                                                                 .TRIFA_MESSAGE_TYPEGe(TRIFA_MSG_TYPE_TEXT.value)
                                                                 .TRIFA_MESSAGE_TYPELe(TRIFA_MSG_FILE.value)
                                                                 .sent_timestampGt(long_from)
                                                                 .sent_timestampLe(sync_from_ts)
                                                                 .orderBySent_timestampDesc()
                                                                 .orderByIdDesc()
                                                                 .limit(NgcHistoryCatchUp.LONG_PART_READ)
                                                                 .toList(),
                                                         long_since, serve_ms, asker_row.first_join_timestamp,
                                                         peer_pubkey, NgcHistoryCatchUp.APP);
                    // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records (02 53) of
                    // the files among these rows, each in its file's place; and of those of the long part, under one
                    // cap with the 130 minutes, which do not go again when the long part goes alone.
                    final GroupFileRecordServer.Plan file_records = GroupFileRecordServer.ofServe(
                            group_identifier, peer_pubkey, rows_of_serve, long_part.files,
                            packet -> GroupFileRecordServer.toMember(group_identifier, peer_pubkey, packet));
                    // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of a whole right before the first of its
                    // parts that goes, once for the 130 minutes and their long part, which are one serve; one that
                    // toxcore refused is tried no more, and its parts go as before.
                    final GroupWholeRelayed.Serve wholes = new GroupWholeRelayed.Serve(group_identifier,
                            packet -> GroupFileRecordServer.toMember(group_identifier, peer_pubkey, packet));

                    while (serves_recent && i1.hasNext())
                    {
                        try
                        {
                            GroupMessage gm = (GroupMessage) i1.next();
                            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): nor a row that an entry of the
                            // group's moderation keeps out, one stored before the entry came included.
                            if (!GroupModeration.serves(gm))
                            {
                                continue;
                            }
                            // KHANDAQ (29.11.2026, P0): what of a row may be served is decided in one place
                            // (NgcHistoryServePolicy): never a private message, of either direction, nor a
                            // second-hand row (audit F-6, round 5: we only hand out history we received
                            // first-hand), nor our message that still waits for its id (0.2.56).
                            if (!NgcHistoryServePolicy.isServable(gm))
                            {
                                continue;
                            }
                            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1): never a row that ended or has
                            // 60 s or less left.
                            if (!AutoDeleteGroup.serves(gm))
                            {
                                continue;
                            }
                            if (!gm.tox_group_peer_pubkey.equalsIgnoreCase("-1"))
                            {
                                //HelperGeneric.logI(TAG, "sync_group_message_history:sync:sent_ts="
                                //           + gm.sent_timestamp + " syncts=" + sync_from_ts + " "
                                //           + gm.tox_group_peer_pubkey + " " +
                                //           gm.message_id_tox + " " + gm.msg_id_hash);
                                if (gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                                {
                                    final long syncFileSize = gm.filesize > 0L ? gm.filesize : 0L;
                                    if (NgcGroupFileTransfer.shouldUseChunkedTransfer(syncFileSize))
                                    {
                                        // KHANDAQ (task 41): a file the history does not send whole goes as its
                                        // record, after its end (task 31), as a row does.
                                        if (file_records.has(gm))
                                        {
                                            AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                                            file_records.send(gm);
                                        }
                                        continue;
                                    }
                                    if (!NgcHistoryServeLedger.shouldSend(ledger_serve, null, gm.tox_group_peer_pubkey))
                                    {
                                        continue;
                                    }
                                    // KHANDAQ (task 31): the row's end before it.
                                    AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                                    // KHANDAQ (task 41): its signed record, when the serve has one, right before it.
                                    file_records.send(gm);
                                    send_ngch_syncfile(group_identifier, peer_pubkey, gm);
                                }
                                else
                                {
                                    // KHANDAQ (audit #2 finding 1, step 3): send the signed copy
                                    // of rows we wrote ourselves. Additionally, not instead: version
                                    // 0x02 is dropped by every shipped parser, so sending only the
                                    // signed form would make our history vanish for everyone in the
                                    // field. Only our own rows can be signed at all — the signature
                                    // is the AUTHOR's, and a relayer cannot make it, which is the
                                    // whole point of the finding. KHANDAQ (task 40, section 11): a
                                    // relayer can carry it: a member's row whose author sent its
                                    // signature with the text (02 51) goes with that signed copy.
                                    //
                                    // KHANDAQ (audit 2026-08-21, K-01): SIGNED FIRST, unsigned
                                    // second. The order used to be the other way round, and it has to
                                    // change for the anti-downgrade rule below to be implementable at
                                    // all. The 0x02 handler only records a verdict; the 0x01 packet
                                    // is what inserts the row. So a receiver deciding whether an
                                    // unsigned row is a downgrade has to be able to see the verdict
                                    // already, and with the old order it arrived a few milliseconds
                                    // AFTER — measured on device — which would have made the receiver
                                    // reject every legitimately signed message in the group.
                                    final String[] confirmed_by = gm.direction == 1
                                            ? new String[]{gm.tox_group_peer_pubkey_syncer_01,
                                                           gm.tox_group_peer_pubkey_syncer_02,
                                                           gm.tox_group_peer_pubkey_syncer_03}
                                            : null;
                                    if (!NgcHistoryServeLedger.shouldSend(ledger_serve, gm.message_id_tox,
                                                                          gm.tox_group_peer_pubkey, confirmed_by))
                                    {
                                        continue;
                                    }
                                    // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of its whole first.
                                    wholes.before(gm);
                                    // KHANDAQ (task 31): the row's end before it.
                                    AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                                    // KHANDAQ (0.2.56): a row whose signed copy did not go is sent again by the next
                                    // serve (NgcHistoryServeLedger); a row without one (a member's whose author's
                                    // signature this device did not keep) is queued as before.
                                    final boolean signed_copy_not_sent =
                                            NgcSignedHistory.sendSignedTextTo(group_identifier, peer_pubkey, gm)
                                            == NgcSignedHistory.SIGNED_COPY_NOT_SENT;
                                    if (send_ngch_syncmsg(group_identifier, peer_pubkey, gm))
                                    {
                                        // The time the device was awake: a row queued right before a sleep had
                                        // no time to go, though toxcore, whose clock counts the sleep
                                        // (docs/NETWORK.md rule 65), times the peer out at the wake.
                                        NgcHistoryServeLedger.markQueued(ledger_serve, gm.message_id_tox,
                                                                         SystemClock.uptimeMillis(),
                                                                         !signed_copy_not_sent);
                                    }
                                }
                            }
                            else
                            {
                                // HelperGeneric.logI(TAG, "sync_group_message_history:sync:ignoring system message");
                            }
                        }
                        catch (Exception e2)
                        {
                            e2.printStackTrace();
                        }
                    }

                    // KHANDAQ (docs/NETWORK.md C6 rule 36): the long part, newest first: a text with its 02 02 right
                    // before its 01 02 and never without it, a file as its signed record alone.
                    int long_sent = 0;
                    for (final GroupMessage gm : long_part.rows)
                    {
                        try
                        {
                            // Its end may have come since the part was chosen (docs/AUTO-DELETE.md section 8 rule 1).
                            if (!AutoDeleteGroup.serves(gm))
                            {
                                file_records.drop(gm);
                                continue;
                            }
                            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): nor one that an entry taken since
                            // keeps out, nor the record of such a file: the part was chosen before the 130 minutes
                            // went, and they ask of each row as it goes too.
                            if (!GroupModeration.serves(gm))
                            {
                                file_records.drop(gm);
                                continue;
                            }
                            if (gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                            {
                                if (file_records.has(gm))
                                {
                                    AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                                    file_records.send(gm);
                                }
                                continue;
                            }
                            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of its whole first, unless the 130
                            // minutes sent it.
                            wholes.before(gm);
                            AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                            if (NgcSignedHistory.sendSignedTextTo(group_identifier, peer_pubkey, gm)
                                == NgcSignedHistory.SIGNED_COPY_SENT
                                && send_ngch_syncmsg(group_identifier, peer_pubkey, gm))
                            {
                                long_sent++;
                            }
                        }
                        catch (Exception e2)
                        {
                            e2.printStackTrace();
                        }
                    }

                    HelperGeneric.logI(TAG, "sync_group_message_history:serve gid="
                            + group_identifier_short(group_identifier, false) + " peer="
                            + (peer_pubkey == null ? "null" : peer_pubkey.substring(0, Math.min(8, peer_pubkey.length())))
                            + " " + (ledger_serve == null ? "long part alone" : ledger_serve.summary())
                            + " records=" + file_records.sent() + " long=" + long_sent + "/" + long_part.rows.size());

                    // HelperGeneric.logI(TAG, "sync_group_message_history:END");
                }
                catch(Exception e)
                {
                    e.printStackTrace();
                }
            }
        };
        ngc_history_serve_exec.execute(serve_history);
    }

    /**
     * KHANDAQ (docs/NETWORK.md rule 74): a member's request for the history in a private group, {@code since} as
     * NgcHistoryCatchUp.readRequest read it: only the long form (since 0 or more) gets anything here, never the 8 bytes,
     * which wake a connection. Served to a member this device first saw in the group and does not hold banned, once in
     * 30 minutes (NgcHistoryRequestPolicy.allowLongPart): the signed texts it missed, after since up to now and after
     * that first sight, newest first, each 02 02 right before its 01 02, by the rules of the long part
     * (NgcHistoryCatchUp.privatePart); and (GRP-28) each file as its signed record (02 53) alone in its place, never
     * its 01 03.
     */
    static void serve_private_catch_up(final long group_number, final long peer_id, final long since)
    {
        if (since < 0L || !NgcHistoryPrivacy.isPrivate(group_number))
        {
            return;
        }
        final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
        final String peer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);
        if (group_identifier == null || TextUtils.isEmpty(peer_pubkey))
        {
            return;
        }
        try
        {
            if (tox_group_self_get_peer_id(group_number) == peer_id)
            {
                return;
            }
        }
        catch (Exception ignored)
        {
        }
        final GroupPeerDB asker_row = lookup_group_peer_by_pubkey(group_identifier, peer_pubkey);
        final long first_seen_ms = (asker_row == null) ? 0L : asker_row.first_join_timestamp;
        if (first_seen_ms <= 0L || GroupModeration.banned(group_identifier, peer_pubkey))
        {
            HelperGeneric.logI(TAG, "serve_private_catch_up:a member not seen here, or banned: nothing served");
            return;
        }
        if (!NgcHistoryRequestPolicy.allowLongPart(group_identifier, peer_pubkey, System.currentTimeMillis()))
        {
            HelperGeneric.logI(TAG, "serve_private_catch_up:one serve in 30 minutes -> dropping");
            return;
        }
        ngc_history_serve_exec.execute(() -> {
            try
            {
                final long serve_ms = System.currentTimeMillis();
                // The newest rows of text and file after the later of since and the first sight, first-hand, not the
                // member's own, NgcHistoryCatchUp.LONG_PART_READ of them at most; privatePart checks each row again.
                final NgcHistoryCatchUp.LongPart part = NgcHistoryCatchUp.privatePart(
                        orma.selectFromGroupMessage()
                            .group_identifierEq(group_identifier)
                            .private_messageEq(0)
                            .tox_group_peer_pubkeyNotEq("-1")
                            .tox_group_peer_pubkeyNotEq(peer_pubkey)
                            .was_syncedEq(false)
                            .TRIFA_MESSAGE_TYPEGe(TRIFA_MSG_TYPE_TEXT.value)
                            .TRIFA_MESSAGE_TYPELe(TRIFA_MSG_FILE.value)
                            .sent_timestampGt(Math.max(since * 1000L, first_seen_ms))
                            .sent_timestampLe(serve_ms)
                            .orderBySent_timestampDesc()
                            .orderByIdDesc()
                            .limit(NgcHistoryCatchUp.LONG_PART_READ)
                            .toList(),
                        since, serve_ms, first_seen_ms, peer_pubkey, NgcHistoryCatchUp.APP);
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the record (02 53) of each
                // file of the part, signed, in its file's place, under the cap of a serve's records; never its 01 03.
                final GroupFileRecordServer.Plan file_records = GroupFileRecordServer.ofServe(
                        group_identifier, peer_pubkey, Collections.emptyList(), part.files,
                        packet -> GroupFileRecordServer.toMember(group_identifier, peer_pubkey, packet));
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of a whole right before the first of its parts.
                final GroupWholeRelayed.Serve wholes = new GroupWholeRelayed.Serve(group_identifier,
                        packet -> GroupFileRecordServer.toMember(group_identifier, peer_pubkey, packet));
                int sent = 0;
                for (final GroupMessage gm : part.rows)
                {
                    // Its end may have come since the part was chosen (docs/AUTO-DELETE.md section 8 rule 1).
                    if (!AutoDeleteGroup.serves(gm))
                    {
                        file_records.drop(gm);
                        continue;
                    }
                    // Nor one that an entry of the moderation taken since keeps out (docs/GROUP-MODERATION.md rule
                    // 37), nor the record of such a file, as the long part asks of each row as it goes.
                    if (!GroupModeration.serves(gm))
                    {
                        file_records.drop(gm);
                        continue;
                    }
                    // KHANDAQ (GRP-28): a file goes as its signed record alone, right after its end.
                    if (gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                    {
                        if (file_records.has(gm))
                        {
                            AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                            file_records.send(gm);
                        }
                        continue;
                    }
                    wholes.before(gm);
                    AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);
                    if (NgcSignedHistory.sendSignedTextTo(group_identifier, peer_pubkey, gm)
                        == NgcSignedHistory.SIGNED_COPY_SENT
                        && send_ngch_syncmsg(group_identifier, peer_pubkey, gm))
                    {
                        sent++;
                    }
                }
                HelperGeneric.logI(TAG, "serve_private_catch_up:gid=" + group_identifier_short(group_identifier, false)
                                        + " peer=" + peer_pubkey.substring(0, Math.min(8, peer_pubkey.length()))
                                        + " sent=" + sent + "/" + part.rows.size() + " records="
                                        + file_records.sent());
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "serve_private_catch_up:EE:" + e.getMessage());
            }
        });
    }

    /** @return true when the record went into toxcore's queue for the peer */
    static boolean send_ngch_syncmsg(final String group_identifier, final String peer_pubkey, final GroupMessage m)
    {
        try
        {
            Random rand = new Random();
            int rndi = rand.nextInt(51);
            int n = 50 + rndi;
            // HelperGeneric.logI(TAG, "send_ngch_syncmsg: sleep for " + n + " ms");
            Thread.sleep(n);
            //
            final int header_length = 6 + 1 + 1 + 4 + 32 + 4 + 25;
            final int data_length = header_length + m.text.getBytes(StandardCharsets.UTF_8).length;

            if (data_length < (header_length + 1) || (data_length > 40000))
            {
                HelperGeneric.logI(TAG, "send_ngch_syncmsg: some error in calculating data length");
                return false;
            }

            ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);

            data_buf.rewind();
            //
            data_buf.put((byte) 0x66);
            data_buf.put((byte) 0x77);
            data_buf.put((byte) 0x88);
            data_buf.put((byte) 0x11);
            data_buf.put((byte) 0x34);
            data_buf.put((byte) 0x35);
            //
            data_buf.put((byte) 0x1);
            //
            data_buf.put((byte) 0x2);
            // should be 4 bytes
            try
            {
                data_buf.put(HelperGeneric.hex_to_bytes(m.message_id_tox), 0,4);
            }
            catch (Exception e)
            {
                data_buf.put((byte) 0x0);
                data_buf.put((byte) 0x0);
                data_buf.put((byte) 0x0);
                data_buf.put((byte) 0x0);
            }
            // should be 32 bytes
            try
            {
                data_buf.put(HelperGeneric.hex_to_bytes(m.tox_group_peer_pubkey), 0, 32);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                for(int jj=0;jj<32;jj++)
                {
                    data_buf.put((byte) 0x0);
                }
            }
            //
            // unix timestamp
            // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5 rule 6): a text its author's 02 69 dated
            // goes with the moment this member dates it by.
            long timestamp_tmp = (MessageClock.recordMs(m) / 1000);
            // HelperGeneric.logI(TAG,"send_ngch_syncmsg:outgoing_timestamp=" + timestamp_tmp);
            ByteBuffer temp_buffer = ByteBuffer.allocate(8);
            temp_buffer.putLong(timestamp_tmp).order(ByteOrder.BIG_ENDIAN);
            temp_buffer.position(4);
            data_buf.put(temp_buffer);
            //HelperGeneric.logI(TAG,"send_ngch_syncmsg:send_ts_bytes:" +
            //         HelperGeneric.bytesToHex(temp_buffer.array(), temp_buffer.arrayOffset(), temp_buffer.limit()));
            /*
            data_buf.put((byte)((timestamp_tmp >> 32) & 0xFF));
            data_buf.put((byte)((timestamp_tmp >> 16) & 0xFF));
            data_buf.put((byte)((timestamp_tmp >> 8) & 0xFF));
            data_buf.put((byte)(timestamp_tmp & 0xFF));
            */
            //
            byte[] fn = "peer".getBytes(StandardCharsets.UTF_8);
            try
            {
                final String peer_name = history_sync_author_name(m);
                fn = history_sync_name_field(peer_name);
            }
            catch(Exception e)
            {
            }
            data_buf.put(fn);
            for (int k=0;k<(TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES - fn.length);k++)
            {
                // fill with null bytes up to TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES for the peername
                data_buf.put((byte) 0x0);
            }
            // -- now fill the message text --
            fn = m.text.getBytes(StandardCharsets.UTF_8);
            data_buf.put(fn);
            //
            //
            //
            byte[] data = new byte[data_length];
            data_buf.rewind();
            data_buf.get(data);
            //HelperGeneric.logI(TAG,"send_ngch_syncmsg:send_ts_bytes_to_network:" +
            //          HelperGeneric.bytesToHex(data, 6 + 1 + 1 + 4 + 32 , 4));
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            final long peer_num = get_group_peernum_from_peer_pubkey(group_identifier, peer_pubkey);
            int result = tox_group_send_custom_private_packet(group_num, peer_num, 1, data, data_length);
            HelperGeneric.logI(TAG, "send_ngch_syncmsg:result=" + result + " gn=" + group_num + " peer_num=" + peer_num
                    + " gid=" + group_identifier_short(group_identifier, false));
            return is_ngc_custom_packet_send_ok(result);
        }
        catch(Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "send_ngch_syncmsg:EE:" + e.getMessage());
            return false;
        }
    }

    /** @return true when the record went into toxcore's queue for the peer */
    static boolean send_ngch_syncfile(final String group_identifier, final String peer_pubkey, final GroupMessage m)
    {
        try
        {
            if (m == null)
            {
                return false;
            }

            // KHANDAQ (security): this reads a file and sends its bytes to a peer, so the path it opens
            // must be inside the group's own directory. Rows stored by earlier versions can still hold a
            // peer-supplied name containing ../, which would have exfiltrated an unrelated file.
            final String sync_path = HelperFiletransfer.path_inside_dir_or_null(m.path_name, m.file_name);
            if (sync_path == null)
            {
                HelperGeneric.logI(TAG, "send_ngch_syncfile: refusing name that leaves the group directory");
                return false;
            }

            final info.guardianproject.iocipher.File f1 = new info.guardianproject.iocipher.File(sync_path);
            final java.io.File f2 = new java.io.File(sync_path);

            long f_length = 0;
            if (m.direction == 1)
            {
                f_length = f2.length();
            }
            else
            {
                f_length = f1.length();
            }

            if (f_length < 1L || NgcGroupFileTransfer.shouldUseChunkedTransfer(f_length))
            {
                HelperGeneric.logI(TAG, "send_ngch_syncfile: skip chunked/large file size=" + f_length);
                return false;
            }

            Random rand = new Random();
            int rndi = rand.nextInt(51);
            int n = 50 + rndi;
            HelperGeneric.logI(TAG, "send_ngch_syncfile: sleep for " + n + " ms");
            Thread.sleep(n);
            //
            final int header_length = 6 + 1 + 1 + 32 + 32 + 4 + 25 + 255;

            long data_length_ = header_length + f_length;

            HelperGeneric.logI(TAG, "send_ngch_syncfile: file=" + m.path_name + "__/__" + m.file_name + " " + m.filename_fullpath);
            HelperGeneric.logI(TAG, "send_ngch_syncfile: data_length=" + data_length_ + " header_length=" +
                       header_length + " filesize=" + f_length);

            if (data_length_ < (header_length + 1) || (data_length_ > 40000))
            {
                HelperGeneric.logI(TAG, "send_ngch_syncfile: some error in calculating data length");
                return false;
            }

            final int data_length = (int)data_length_;
            ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);

            data_buf.rewind();
            //
            data_buf.put((byte) 0x66);
            data_buf.put((byte) 0x77);
            data_buf.put((byte) 0x88);
            data_buf.put((byte) 0x11);
            data_buf.put((byte) 0x34);
            data_buf.put((byte) 0x35);
            //
            data_buf.put((byte) 0x1);
            //
            data_buf.put((byte) 0x3);
            // should be 32 bytes
            try
            {
                data_buf.put(HelperGeneric.hex_to_bytes(m.msg_id_hash), 0,32);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                for(int jj=0;jj<32;jj++)
                {
                    data_buf.put((byte) 0x0);
                }
            }
            // should be 32 bytes
            try
            {
                data_buf.put(HelperGeneric.hex_to_bytes(m.tox_group_peer_pubkey), 0, 32);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                for(int jj=0;jj<32;jj++)
                {
                    data_buf.put((byte) 0x0);
                }
            }
            //
            // unix timestamp
            long timestamp_tmp = (m.sent_timestamp / 1000);
            HelperGeneric.logI(TAG,"send_ngch_syncfile:outgoing_timestamp=" + timestamp_tmp);
            ByteBuffer temp_buffer = ByteBuffer.allocate(8);
            temp_buffer.putLong(timestamp_tmp).order(ByteOrder.BIG_ENDIAN);
            temp_buffer.position(4);
            data_buf.put(temp_buffer);
            //HelperGeneric.logI(TAG,"send_ngch_syncmsg:send_ts_bytes:" +
            //          HelperGeneric.bytesToHex(temp_buffer.array(), temp_buffer.arrayOffset(), temp_buffer.limit()));
            //
            byte[] fn = "peer".getBytes(StandardCharsets.UTF_8);
            try
            {
                final String peer_name = history_sync_author_name(m);
                fn = history_sync_name_field(peer_name);
            }
            catch(Exception e)
            {
            }
            data_buf.put(fn);
            for (int k=0;k<(TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES - fn.length);k++)
            {
                // fill with null bytes up to TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES for the peername
                data_buf.put((byte) 0x0);
            }
            //
            //
            //
            byte[] filename_bytes = "image.jpg".getBytes(StandardCharsets.UTF_8);
            try
            {
                if (m.file_name.getBytes(StandardCharsets.UTF_8).length > TOX_MAX_FILENAME_LENGTH)
                {
                    filename_bytes = Arrays.copyOfRange(m.file_name.getBytes(StandardCharsets.UTF_8),0,TOX_MAX_FILENAME_LENGTH);
                }
                else
                {
                    filename_bytes = m.file_name.getBytes(StandardCharsets.UTF_8);
                }
            }
            catch(Exception e)
            {
                e.printStackTrace();
            }

            try
            {
                HelperGeneric.logI(TAG,"send_ngch_syncmsg:send_ts_bytes:filename_bytes=" +
                      HelperGeneric.bytesToHex(filename_bytes, 0, filename_bytes.length));
            }
            catch(Exception e)
            {
                e.printStackTrace();
            }

            data_buf.put(filename_bytes);
            for (int k=0;k<(TOX_MAX_FILENAME_LENGTH - filename_bytes.length);k++)
            {
                // fill with null bytes up to TOX_MAX_FILENAME_LENGTH for the peername
                data_buf.put((byte) 0x0);
            }
            //
            //
            // -- now fill the file data --

            byte[] file_raw_data = null;
            if (m.direction == 1)
            {
                // outgoing file
                java.io.FileInputStream inputStream = new java.io.FileInputStream(f2);
                file_raw_data = new byte[(int)f2.length()];
                inputStream.read(file_raw_data);
                inputStream.close();
            }
            else
            {
                // incoming file
                info.guardianproject.iocipher.FileInputStream inputStream = new info.guardianproject.iocipher.FileInputStream(f1);
                file_raw_data = new byte[(int)f1.length()];
                inputStream.read(file_raw_data);
                inputStream.close();
            }

            data_buf.put(file_raw_data);
            //
            //
            //
            byte[] data = new byte[data_length];
            data_buf.rewind();
            data_buf.get(data);
            int result = tox_group_send_custom_private_packet(tox_group_by_groupid__wrapper(group_identifier),
                                                              get_group_peernum_from_peer_pubkey(group_identifier,
                                                                                                 peer_pubkey), 1, data,
                                                              data_length);
            // HelperGeneric.logI(TAG, "send_ngch_syncfile: sending request:result=" + result);
            return is_ngc_custom_packet_send_ok(result);
        }
        catch(Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "send_ngch_syncfile:EE:" + e.getMessage());
        }
        return false;
    }

    /**
     * KHANDAQ (docs/NAMES.md §9): the bytes of the 25-byte name field of a history packet (0x02, 0x03, signed v2):
     * the name cut on a code point boundary, never in the middle of a character; padded with NULs by the caller.
     */
    static byte[] history_sync_name_field(@Nullable final String name)
    {
        return HelperGeneric.truncate_utf8_to_max_bytes(name, TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES)
                            .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The name an entry that reached us through history sync keeps. The name in the packet is unsigned and
     * attacker-chosen, so the name the author has here by key wins (docs/NAMES.md §9): the member's now, else its row
     * in the member table, else the contact's own name; all as they arrived, shown cleaned. The packet's name only for
     * an author this phone does not know. Callers with no name on the wire at all (toxproxy relay sync) pass null for
     * name_from_packet.
     */
    static String resolve_synced_peer_name(final String group_identifier, final String sender_pubkey,
                                           final long sender_peer_num, final String name_from_packet)
    {
        final String member = group_peer_name_to_keep(group_identifier, sender_pubkey, sender_peer_num);
        if (!clean_group_peer_name(member, sender_pubkey).isEmpty())
        {
            return member;
        }
        try
        {
            final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(sender_pubkey);
            if (friend != null && !HelperFriend.clean_friend_name(friend.name, sender_pubkey).isEmpty())
            {
                return friend.name;
            }
        }
        catch (Exception ignored)
        {
        }
        return name_from_packet;
    }

    // KHANDAQ (audit F-6): a per-syncer rate limit on incoming history sync was tried here and removed
    // again on review. It could not bind the attack it targeted — the counter is keyed by the syncer's
    // NGC pubkey, which is minted fresh on every rejoin, so a flooder just rotates identity, and any
    // bound on the tracking table is either unbounded memory or fillable with ephemeral keys. Meanwhile
    // the only threshold that is safe for an honest peer sits far above what already hurts us (one
    // honest syncer legitimately bursts ~10k-30k packets/min right after a public-group join), so the
    // limiter bought no real protection while risking silently dropped history. Storage/CPU abuse of
    // this path has to be bounded where the cost is (per-group history caps), not by counting packets.

    static void handle_incoming_sync_group_message(final long group_number, final long peer_id, final byte[] data, final long length)
    {
        try
        {
            long res = tox_group_self_get_peer_id(group_number);
            if (res == peer_id)
            {
                // HINT: do not add our own messages, they are already in the DB!
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:gn=" + group_number + " peerid=" + peer_id + " ignoring self");
                return;
            }

            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            final String syncer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);

            ByteBuffer hash_bytes = ByteBuffer.allocateDirect(TOX_GROUP_PEER_PUBLIC_KEY_SIZE);
            hash_bytes.put(data, 8 + 4, 32);
            final String original_sender_peerpubkey = HelperGeneric.bytesToHex(hash_bytes.array(),hash_bytes.arrayOffset(),hash_bytes.limit()).toUpperCase();
            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:peerpubkey hex=" + original_sender_peerpubkey);

            // KHANDAQ (0.2.56): the peer that serves a row holds it, our own rows included, so our serves
            // leave it out for that peer. Recorded before anything below drops the record.
            NgcHistoryServeLedger.markHeld(group_identifier, syncer_pubkey, HelperGeneric.bytesToHex(data, 8, 4));

            // check for muted or kicked peers
            if (is_group_muted_or_kicked_peer(group_identifier, original_sender_peerpubkey))
            {
                return;
            }
            // check for muted or kicked peers

            if (NgcHistoryDowngradePolicy.claimsOwnKey(tox_group_self_get_public_key(group_number),
                                                       original_sender_peerpubkey))
            {
                // HINT: do not add our own messages, they are already in the DB!
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:gn=" + group_number + " peerid=" + peer_id + " ignoring myself as original sender");
                return;
            }
            //
            //
            // HINT: putting 4 bytes unsigned int in big endian format into a java "long" is more complex than i thought
            ByteBuffer timestamp_byte_buffer = ByteBuffer.allocateDirect(8);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put(data, 8+4+32, 4);
            timestamp_byte_buffer.order(ByteOrder.BIG_ENDIAN);
            timestamp_byte_buffer.rewind();
            long timestamp = timestamp_byte_buffer.getLong();
            //HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:got_ts_bytes:" +
            //          HelperGeneric.bytesToHex(data, 8+4+32, 4));
            timestamp_byte_buffer.rewind();
            //HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:got_ts_bytes:bytebuffer:" +
            //          HelperGeneric.bytesToHex(timestamp_byte_buffer.array(),
            //                                   timestamp_byte_buffer.arrayOffset(),
             //                                  timestamp_byte_buffer.limit()));

            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:timestamp=" + timestamp);

            // KHANDAQ (inbox #137): a row of a new member's open session takes the session's window, up to 7 days
            // (docs/DESIGN-history-new-members.md, rule 27); any other row keeps the 200 minutes.
            final int new_member_window = NewMemberHistoryClient.accept(group_identifier, syncer_pubkey, timestamp);
            final boolean new_member_row = new_member_window == NewMemberHistory.ACCEPT_SESSION;
            if (new_member_window == NewMemberHistory.ACCEPT_DROP)
            {
                return;
            }
            // KHANDAQ (docs/NETWORK.md rule 74): in a private group, a row of its long catch-up, from a member it asked
            // while that is open, from its since on.
            final boolean private_row = !new_member_row && NgcHistoryPrivacy.isPrivate(group_number)
                                        && NgcHistoryCatchUpClient.takesPrivate(group_identifier, syncer_pubkey,
                                                                                timestamp);
            // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): the 130 minutes come in a public group
            // only; in any other, only the rows of the server of our open session (rule 27), which serves a private
            // group its founder made Visible (rule 14).
            if (!private_row && !NgcHistoryPrivacy.takesRecent(group_number, new_member_row))
            {
                HelperGeneric.logI(TAG, "history sync: a row in a group that is not public, dropped");
                return;
            }
            // KHANDAQ (docs/NETWORK.md C6 rule 38): a row of the long catch-up, older than 200 minutes, is taken
            // back to 24 hours and 5 minutes when its author's signed copy (02 02) verified before it, checked once
            // its text is read. KHANDAQ (rule 74): one of a private group only so, whatever its age.
            boolean catch_up_row = private_row;
            if (new_member_row)
            {
                // Within the session's window: kept whatever its age.
            }
            else if (timestamp > ((System.currentTimeMillis() / 1000) + (60 * 5)))
            {
                long delta_t = timestamp - (System.currentTimeMillis() / 1000);
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:delta t=" + delta_t + " do NOT sync messages from the future");
                return;
            }
            else if (timestamp < ((System.currentTimeMillis() / 1000) - (60 * 200)))
            {
                long delta_t = (System.currentTimeMillis() / 1000) - timestamp;
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:delta t=" + (-delta_t) + " do NOT sync messages that are too old");
                if (NgcHistoryCatchUp.byAge(delta_t) != NgcHistoryCatchUp.AGE_PROVED)
                {
                    return;
                }
                catch_up_row = true;
            }

            //
            //
            //
            ByteBuffer hash_msg_id_bytes = ByteBuffer.allocateDirect(4);
            hash_msg_id_bytes.put(data, 8, 4);
            final String message_id_tox = HelperGeneric.bytesToHex(hash_msg_id_bytes.array(),hash_msg_id_bytes.arrayOffset(),hash_msg_id_bytes.limit()).toLowerCase();
            hash_msg_id_bytes.rewind();
            // KHANDAQ (audit 2026-08-21, K-01): read the sequence number here, but do not FEED it to
            // the gap detector until the record has survived the anti-downgrade gate below. These are
            // four attacker-chosen bytes, so a record that is about to be dropped as a forgery must
            // not be allowed to steer gap detection on its way out.
            final long message_seq_number = hash_msg_id_bytes.getInt() & 0xffffffffL;
            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:message_id_tox hex=" + message_id_tox);
            //
            //

            try
            {
                ByteBuffer name_buffer = ByteBuffer.allocateDirect(TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                name_buffer.put(data, 8 + 4 + 32 + 4, TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                // KHANDAQ (docs/NAMES.md §9): the whole field, up to its first NUL (the padding).
                String peer_name = HelperGeneric.name_field_from_bytes(name_buffer,
                                                                       TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:peer_name str=" + peer_name);


                //
                final int header = 6+1+1+4+32+4+25; // 73 bytes
                long text_size = length - header;
                if ((text_size < 1) || (text_size > 37000))
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: text size less than 1 byte or larger than 37000 bytes");
                    return;
                }

                byte[] text_byte_buf = Arrays.copyOfRange(data, header, (int)length);
                String message_str = new String(text_byte_buf, StandardCharsets.UTF_8);
                // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:message str=" + message_str);

                // KHANDAQ (docs/NETWORK.md C6 rule 38): a row of the long catch-up only with its author's signature.
                if (catch_up_row && !NgcSignedHistory.isVerdictPresent(group_identifier, original_sender_peerpubkey,
                                                                     message_id_tox, timestamp, text_byte_buf))
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: older than 200 minutes, unsigned");
                    return;
                }

                // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): nor the notice of a file over 200 MiB whose BEGIN
                // came here at any time; history brings no BEGIN later, so such a text is not held.
                if (LargeFileNotices.SHARED.syncedTextCame(group_identifier, original_sender_peerpubkey, message_str)
                    == LargeFileNotices.Fate.HIDE)
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: notice of a file we get, not kept");
                    return;
                }

                // KHANDAQ (inbox #74): a text under a key we had in this group before the one we have now is ours, as
                // the ledger of what we sent proves it, or nobody's; never a member's. Above the gate of K-01: neither
                // confirms a row, steers the gap detection or gets a receipt.
                if (take_relayed_text_of_own_previous_key(group_identifier, group_number, syncer_pubkey,
                                                          original_sender_peerpubkey, message_id_tox, message_str,
                                                          text_byte_buf, timestamp * 1000L, peer_name,
                                                          TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value))
                {
                    return;
                }

                // KHANDAQ (audit 2026-08-21, K-01) — the anti-downgrade gate.
                //
                // Offsets 12 and 48 of this packet are an author pubkey and a display name that
                // nobody signed; the transport authenticates the SYNCING peer only. Signed history
                // (0x02) fixes that for records that carry a signature, but accepting the unsigned
                // form unconditionally means an attacker simply omits the signed twin. So: once we
                // have learned this author's signing key from a live announcement in this group, an
                // unsigned record claiming them never shows as theirs.
                //
                // It sits HERE, above everything, deliberately. Below this point the record can bump
                // sync_confirmations (which happens before the duplicate check, so a peer rotating
                // NGC identities could otherwise walk a forged row to "the whole group agrees"),
                // steer the gap detection, produce a delivery receipt and raise a notification.
                //
                // KHANDAQ (inbox #65, 29.11.2026; iOS #342): kept, named by nobody, instead of dropped.
                // Only an author signs its own rows, so the copy any other member relays is unsigned,
                // and refusing it lost the text for good for every author whose key we saw in the
                // last day: the signed copy comes from the author's own peer only, while both of us
                // are in the group within the 200 minutes a record lives (the check above). A member
                // who had been away saw a reply quoting a message that never reached them. Such a row
                // is kept now, as a 0x03 file record has been since the internal audit of 2026-08-22,
                // and it never shows as its claimed author (rendersAsClaimedAuthor below) until the
                // author's own copy proves it (the dedup below, NgcSignedHistory.handleIncomingSignedText).
                // What the drop kept from it still holds: it does not steer the gap detection, it
                // confirms no row, no delivery receipt goes out for it, and it raises no notification
                // (allowsNotification). The dedup, the private twin and the budget ask of it what they
                // ask of every row.
                final NgcHskDirectory.Record author_hsk = NgcHskDirectory.decode(
                        HelperGeneric.get_g_opts(NgcHskDirectory.rowKey(group_identifier,
                                                                        original_sender_peerpubkey)));
                final boolean author_verified = NgcSignedHistory.isVerdictPresent(
                        group_identifier, original_sender_peerpubkey, message_id_tox, timestamp,
                        text_byte_buf);
                if (author_verified && private_row)
                {
                    // KHANDAQ (docs/NETWORK.md rule 74): taken, stored or already here, it keeps the member's catch-up
                    // open 60 s more, and the first ends the catch-up.
                    NgcHistoryCatchUpClient.privateRowCame(group_identifier, syncer_pubkey);
                }
                else if (author_verified)
                {
                    // KHANDAQ (docs/NETWORK.md C6 rule 35): older than 130 minutes, stored or already here, it answers
                    // the catch-up that asked the member who served it.
                    NgcHistoryCatchUpClient.rowCame(group_identifier, syncer_pubkey,
                                                    System.currentTimeMillis() / 1000L - timestamp);
                }
                final NgcHistoryDowngradePolicy.Decision downgrade_decision =
                        NgcHistoryDowngradePolicy.decide(author_hsk, author_verified,
                                                         System.currentTimeMillis());
                final boolean syncer_is_author = syncer_pubkey != null
                        && syncer_pubkey.equalsIgnoreCase(original_sender_peerpubkey);
                final boolean unproved = NgcHistoryDowngradePolicy.isUnproved(downgrade_decision,
                                                                             syncer_is_author);
                if (unproved)
                {
                    // Not quarantined either: the row is the store, and it is bounded like any other
                    // (NgcHistorySyncBudget in group_message_add_from_sync).
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: unsigned history for an "
                            + "author that signs, relayed by another peer: kept without its author, msgid="
                            + message_id_tox);
                }
                else if (!new_member_row && !catch_up_row)
                {
                    // KHANDAQ (docs/NETWORK.md C6): nor a row of the long catch-up, old by asking: a gap among its
                    // rows would serve the whole group again (schedule_group_message_resync) while they still come.
                    check_group_message_sequence_gap(group_number, message_seq_number);
                }

                // KHANDAQ (task 48, PWR-03): among the peers toxcore lists (group_peer_number_listed), as the walk over
                // the list found it: the number is taken for an author in the group (recorded, sent the receipt).
                long sender_peer_num = HelperGroup.group_peer_number_listed(group_number, original_sender_peerpubkey);

                GroupMessage gm = get_last_group_message_in_this_group_within_n_seconds_from_sender_pubkey(
                        group_identifier, original_sender_peerpubkey, (timestamp * 1000),
                        message_id_tox, MESSAGE_GROUP_HISTORY_SYNC_DOUBLE_INTERVAL_SECS, message_str);

                try
                {
                    // KHANDAQ (inbox #65): a copy nobody proved confirms no row (the gate above).
                    if ((!unproved) && (message_id_tox != null) && (message_id_tox.length()>1))
                    {
                        GroupMessage gmsg = (GroupMessage) orma.selectFromGroupMessage().group_identifierWithIdEq(group_identifier).
                                tox_group_peer_pubkeyWithIdEq(original_sender_peerpubkey).
                                message_id_toxEq(message_id_tox).
                                textEq(message_str).toList().get(0);
                        if (gmsg != null)
                        {
                            if (gmsg.was_synced)
                            {
                                //HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:syn_conf: message_id_tox="
                                //          +message_id_tox+ ", syncer=" + syncer_pubkey);
                                if (gmsg.sync_confirmations == 0)
                                {
                                    if (!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_01))
                                    {
                                        // its a new syncer
                                        orma.updateGroupMessage().group_identifierWithIdEq(group_identifier).tox_group_peer_pubkeyWithIdEq(
                                                original_sender_peerpubkey).message_id_toxEq(message_id_tox).textEq(
                                                message_str).sync_confirmations(gmsg.sync_confirmations + 1).
                                                tox_group_peer_pubkey_syncer_02(syncer_pubkey).
                                                tox_group_peer_pubkey_syncer_02_sent_timestamp(timestamp*1000).
                                                execute();
                                        // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:syn_conf=1, syncer=" + syncer_pubkey);
                                        gmsg.sync_confirmations++;
                                        gmsg.tox_group_peer_pubkey_syncer_02 = syncer_pubkey;
                                        update_group_message_in_list(gmsg);
                                    }
                                }
                                else if (gmsg.sync_confirmations == 1)
                                {
                                    if ((!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_01)) &&
                                        (!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_02)))
                                    {
                                        // its a new syncer
                                        orma.updateGroupMessage().group_identifierWithIdEq(group_identifier).tox_group_peer_pubkeyWithIdEq(
                                                original_sender_peerpubkey).message_id_toxEq(message_id_tox).textEq(
                                                message_str).sync_confirmations(gmsg.sync_confirmations + 1).
                                                tox_group_peer_pubkey_syncer_03(syncer_pubkey).
                                                tox_group_peer_pubkey_syncer_03_sent_timestamp(timestamp*1000).
                                                execute();
                                        // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:syn_conf=2, syncer=" + syncer_pubkey);
                                        gmsg.sync_confirmations++;
                                        gmsg.tox_group_peer_pubkey_syncer_03 = syncer_pubkey;
                                        update_group_message_in_list(gmsg);
                                    }
                                }
                                else if (gmsg.sync_confirmations == 2)
                                {
                                    if ((!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_01)) &&
                                        (!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_02)) &&
                                        (!syncer_pubkey.equals(gmsg.tox_group_peer_pubkey_syncer_03)))
                                    {
                                        // its a new syncer
                                        orma.updateGroupMessage().group_identifierWithIdEq(group_identifier).tox_group_peer_pubkeyWithIdEq(
                                                original_sender_peerpubkey).message_id_toxEq(message_id_tox).textEq(
                                                message_str).sync_confirmations(gmsg.sync_confirmations + 1).execute();
                                        // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:syn_conf=3, syncer=" + syncer_pubkey);
                                        gmsg.sync_confirmations++;
                                        update_group_message_in_list(gmsg);
                                    }
                                }
                            }
                        }
                    }
                }
                catch(Exception e)
                {
                    HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:EE003:" + e.getMessage());
                }

                if (gm != null)
                {
                    // HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:potential double message:" + message_str);
                    // KHANDAQ (inbox #65): the author's own copy, or one a signature covers, proves the row the
                    // history brought without its author: the row takes the name, and no second row comes.
                    if (NgcHistoryDowngradePolicy.provesAuthor(downgrade_decision, syncer_is_author))
                    {
                        attribute_synced_text_row(gm);
                    }
                    return;
                }

                // KHANDAQ (01.12.2026): toxcore may hand a record over again later. One of a text kept here under
                // its author and id, live, proved or edited since, whose words the dedup above does not find: no
                // second row, the edit stays, nothing is told.
                if (group_text_held_under_id(group_identifier, original_sender_peerpubkey, message_id_tox,
                                             (timestamp - MESSAGE_GROUP_HISTORY_SYNC_DOUBLE_INTERVAL_SECS) * 1000))
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: a text kept under its id already, "
                                            + "msgid=" + message_id_tox);
                    return;
                }

                // KHANDAQ (audit F-6): a locally known name beats the unsigned one carried in the packet.
                peer_name = resolve_synced_peer_name(group_identifier, original_sender_peerpubkey, sender_peer_num,
                                                     peer_name);

                // KHANDAQ (re-review 2026-08-22, KQ-03): decide here whether this row may carry the
                // author's identity at all.
                //
                // ACCEPT_KEY_STALE means the author signs, this record does not, and their key is old
                // enough that we treat them as having lost it rather than as being impersonated. That
                // is the right call for keeping history — and it is exactly the case in which another
                // member can relay a record naming an absent author. The row is kept; the identity is
                // not granted. Attribution needs a signature over this row, or the peer that relayed
                // it being the author, which the transport already authenticated. KHANDAQ (inbox #65): the
                // same holds for a row nobody proved (REJECT_DOWNGRADE, the gate above).
                // KHANDAQ (05.12.2026, K-01, rule 28): and for an author who never announced a signing key
                // (ACCEPT_LEGACY) too: nothing proves the name another member put on the row
                // (GroupTextAttribution), as on the desktop and iOS.
                final int sync_type_for_row =
                        GroupTextAttribution.syncTypeOfRelayedText(downgrade_decision, syncer_is_author);
                if (sync_type_for_row
                        == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_message: keeping relayed row "
                            + "but WITHOUT author attribution (" + downgrade_decision + ", relayed by another "
                            + "peer), msgid=" + message_id_tox);
                }

                final boolean stored = group_message_add_from_sync(group_identifier, syncer_pubkey, sender_peer_num,
                                                                   original_sender_peerpubkey,
                                                                   TRIFA_MSG_TYPE_TEXT.value, message_str,
                                                                   message_str.length(), (timestamp * 1000),
                                                                   message_id_tox, sync_type_for_row, peer_name,
                                                                   new_member_row);
                if (stored && new_member_row)
                {
                    NewMemberHistoryClient.rowStored(group_identifier, syncer_pubkey, timestamp,
                                                     text_byte_buf.length);
                }

                // KHANDAQ (inbox #65): no receipt for a row nobody proved: it would tell a forger it landed.
                // KHANDAQ (K-01, inbox #72, 30.11.2026): nor for any row named by nobody, a key gone stale relayed by
                // another member included, nor for a copy that stored nothing (GroupTextReceipts.forHistoryCopy): one
                // kept already under another key, deleted here, past the budget. The receipt went to the member the
                // packet names for each of them.
                if (!new_member_row && GroupTextReceipts.forHistoryCopy(stored, sync_type_for_row
                                                             == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value)
                    && message_id_tox != null && message_id_tox.length() >= 4)
                {
                    send_ngch_delivery_receipt(group_number, sender_peer_num, message_id_tox);
                }
            }
            catch(Exception e)
            {
                e.printStackTrace();
                HelperGeneric.logI(TAG,"handle_incoming_sync_group_message:EE002:" + e.getMessage());
            }
        }
        catch(Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "handle_incoming_sync_group_message:EE001:" + e.getMessage());
        }
    }

    static void handle_incoming_sync_group_file(final long group_number, final long peer_id, final byte[] data, final long length)
    {
        try
        {
            long res = tox_group_self_get_peer_id(group_number);
            if (res == peer_id)
            {
                // HINT: do not add our own messages, they are already in the DB!
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:gn=" + group_number + " peerid=" + peer_id + " ignoring self");
                return;
            }

            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            final String syncer_pubkey = tox_group_peer_get_public_key__wrapper(group_number, peer_id);

            ByteBuffer hash_bytes = ByteBuffer.allocateDirect(TOX_GROUP_PEER_PUBLIC_KEY_SIZE);
            hash_bytes.put(data, 8 + 32, 32);
            final String original_sender_peerpubkey = HelperGeneric.bytesToHex(hash_bytes.array(),hash_bytes.arrayOffset(),hash_bytes.limit()).toUpperCase();
            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:peerpubkey hex=" + original_sender_peerpubkey);

            // check for muted or kicked peers
            if (is_group_muted_or_kicked_peer(group_identifier, original_sender_peerpubkey))
            {
                return;
            }
            // check for muted or kicked peers

            if (NgcHistoryDowngradePolicy.claimsOwnKey(tox_group_self_get_public_key(group_number),
                                                       original_sender_peerpubkey))
            {
                // HINT: do not add our own files, they are already in the DB!
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:gn=" + group_number + " peerid=" + peer_id + " ignoring myself as original sender");
                return;
            }

            // KHANDAQ (audit round 3, F-03): the anti-downgrade gate, which until now guarded only the
            // TEXT half of history sync.
            //
            // NgcHistoryDowngradePolicy.decide was called from exactly two places, both on the text
            // path. This handler — the file history packet, 0x03 — read the claimed author out of
            // data[8+32 .. 8+63] and walked straight into group_file_add_from_sync with no check at
            // all, and the iOS twin did the same. So the exact claim that is refused outright as text
            // ("this author, whose signing key we learned from a live announcement, sent this") was
            // accepted without question as a file: a row inserted under that author's pubkey, up to
            // ~36 KiB written into the encrypted VFS, and a notification raised.
            //
            // There is no signed form of a file record — NgcHistSigParser knows PKT_SIGNED_TEXT and
            // nothing else — so author_verified is false here by construction, and that is not a gap
            // in this gate but the whole point of it: for an author known to sign, an unsigned file
            // record is precisely the downgrade the policy exists to refuse. If a signed file form is
            // ever added, the verified flag becomes real and this call site needs no other change.
            //
            // Placed HERE for the same reason the text one is placed where it is: everything below
            // can write a peer row, touch the VFS or raise a notification, and a gate next to the
            // insert would stop the file while leaving its side effects behind.
            final NgcHskDirectory.Record file_author_hsk = NgcHskDirectory.decode(
                    HelperGeneric.get_g_opts(NgcHskDirectory.rowKey(group_identifier,
                                                                    original_sender_peerpubkey)));
            // KHANDAQ (re-review 2026-08-22, KQ-03): the decision is kept, not just tested.
            //
            // The REJECT branch below was already here. What was missing is the OTHER outcome the
            // review is about: ACCEPT_KEY_STALE. A file record can never carry a signature — the
            // 0x03 packet has no signed form — so `verdictMatchesThisRow` is false by construction
            // and a stale-key author's file row was accepted AND displayed under their name, which
            // is exactly the attribution the text path stopped granting. Two paths, one rule.
            final NgcHistoryDowngradePolicy.Decision file_decision =
                    NgcHistoryDowngradePolicy.decide(file_author_hsk, false, System.currentTimeMillis());
            final boolean file_syncer_is_author = syncer_pubkey != null
                    && syncer_pubkey.equalsIgnoreCase(original_sender_peerpubkey);

            // KHANDAQ (internal audit 2026-08-22): do not REJECT here. Downgrade the attribution.
            //
            // A 0x03 record has no signed form at all, so decide() is handed verified=false for every
            // one of them and answers REJECT_DOWNGRADE for every author whose key is fresh — that is,
            // for every up-to-date member of the group. The rule therefore did not refuse a downgrade,
            // it refused the feature: a photo posted by a current client never reached anyone who was
            // offline when it was sent, and the sender saw no error.
            //
            // What the gate is actually about is a THIRD PARTY claiming somebody else's authorship,
            // and the answer to that is the one the text path already uses: store the row, but do not
            // render it as the claimed author. When the syncer IS the author, the group layer has
            // already authenticated who is speaking, so the claim needs nothing further.
            //
            // REJECT stays reachable in the policy and stays right for text, where a signed form
            // exists and its absence is a real downgrade. If a signed file form is ever added, pass
            // the real verified flag here and this call site needs no other change.
            final int file_sync_type =
                    (file_syncer_is_author
                     && NgcHistoryDowngradePolicy.rendersAsClaimedAuthor(file_decision, true))
                    ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value
                    : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
            if (file_sync_type == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
            {
                HelperGeneric.logI(TAG, "handle_incoming_sync_group_file: storing unattributed "
                        + "(decision=" + file_decision + " syncer_is_author=" + file_syncer_is_author + ")");
            }
            //
            //
            // HINT: putting 4 bytes unsigned int in big endian format into a java "long" is more complex than i thought
            ByteBuffer timestamp_byte_buffer = ByteBuffer.allocateDirect(8);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put((byte)0x0);
            timestamp_byte_buffer.put(data, 8+32+32, 4);
            timestamp_byte_buffer.order(ByteOrder.BIG_ENDIAN);
            timestamp_byte_buffer.rewind();
            long timestamp = timestamp_byte_buffer.getLong();
            //HelperGeneric.logI(TAG,"handle_incoming_sync_group_file:got_ts_bytes:" +
            //          HelperGeneric.bytesToHex(data, 8+32+32, 4));
            timestamp_byte_buffer.rewind();
            //HelperGeneric.logI(TAG,"handle_incoming_sync_group_file:got_ts_bytes:bytebuffer:" +
            //          HelperGeneric.bytesToHex(timestamp_byte_buffer.array(),
            //                                   timestamp_byte_buffer.arrayOffset(),
            //                                   timestamp_byte_buffer.limit()));

            //HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:timestamp=" + timestamp);

            // KHANDAQ (inbox #137): a row of a new member's open session takes the session's window, up to 7 days
            // (docs/DESIGN-history-new-members.md, rule 27); any other row keeps the 200 minutes.
            final int new_member_window = NewMemberHistoryClient.accept(group_identifier, syncer_pubkey, timestamp);
            final boolean new_member_row = new_member_window == NewMemberHistory.ACCEPT_SESSION;
            if (new_member_window == NewMemberHistory.ACCEPT_DROP)
            {
                return;
            }
            // KHANDAQ (11.12.2026, docs/DESIGN-history-new-members.md rule 38): the 130 minutes come in a public group
            // only; in any other, only the rows of the server of our open session (rule 27), which serves a private
            // group its founder made Visible (rule 14).
            if (!NgcHistoryPrivacy.takesRecent(group_number, new_member_row))
            {
                HelperGeneric.logI(TAG, "history sync: a row in a group that is not public, dropped");
                return;
            }
            if (new_member_row)
            {
                // Within the session's window: kept whatever its age.
            }
            else if (timestamp > ((System.currentTimeMillis() / 1000) + (60 * 5)))
            {
                long delta_t = timestamp - (System.currentTimeMillis() / 1000);
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:delta t=" + delta_t + " do NOT sync files from the future");
                return;
            }
            else if (timestamp < ((System.currentTimeMillis() / 1000) - (60 * 200)))
            {
                long delta_t = (System.currentTimeMillis() / 1000) - timestamp;
                // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:delta t=" + (-delta_t) + " do NOT sync files that are too old");
                return;
            }

            //
            //
            //
            ByteBuffer hash_msg_id_bytes = ByteBuffer.allocateDirect(32);
            hash_msg_id_bytes.put(data, 8, 32);
            final String message_id_hash = HelperGeneric.bytesToHex(hash_msg_id_bytes.array(),hash_msg_id_bytes.arrayOffset(),hash_msg_id_bytes.limit()).toUpperCase();
            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:message_id_hash hex=" + message_id_hash);
            //
            //
            try
            {
                ByteBuffer name_buffer = ByteBuffer.allocateDirect(TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                name_buffer.put(data, 8 + 32 + 32 + 4, TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                // KHANDAQ (docs/NAMES.md §9): the whole field, up to its first NUL (the padding).
                String peer_name = HelperGeneric.name_field_from_bytes(name_buffer,
                                                                       TOX_NGC_HISTORY_SYNC_MAX_PEERNAME_BYTES);
                HelperGeneric.logI(TAG,"handle_incoming_sync_group_file:peer_name str=" + peer_name);
                //
                //
                //
                ByteBuffer filename_buffer = ByteBuffer.allocateDirect(TOX_NGC_HISTORY_SYNC_MAX_FILENAME_BYTES);
                filename_buffer.put(data, 6 + 1 + 1 + 32 + 32 + 4 + 25, TOX_NGC_HISTORY_SYNC_MAX_FILENAME_BYTES);
                final String filename = utf8_string_from_bytes_with_padding(filename_buffer,
                                                                            TOX_NGC_HISTORY_SYNC_MAX_FILENAME_BYTES,
                                                                            "image.jpg");
                HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:filename=" + filename);
                //
                //
                //
                final int header = 6+1+1+32+32+4+25+255;
                long filedata_size = length - header;
                if ((filedata_size < 1) || (filedata_size > 37000))
                {
                    HelperGeneric.logI(TAG, "handle_incoming_sync_group_file: file size less than 1 byte or larger than 37000 bytes");
                    return;
                }

                byte[] file_byte_buf = Arrays.copyOfRange(data, header, (int)length);

                long sender_peer_num = HelperGroup.get_group_peernum_from_peer_pubkey(group_identifier,
                                                                                      original_sender_peerpubkey);

                try
                {
                    if (group_identifier!=null)
                    {
                        GroupMessage gm = (GroupMessage) orma.selectFromGroupMessage().group_identifierEq(group_identifier).tox_group_peer_pubkeyEq(original_sender_peerpubkey).msg_id_hashEq(
                                message_id_hash).toList().get(0);

                        if (gm != null)
                        {
                            // HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:potential double file, message_id_hash:" + message_id_hash);
                            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): the row its
                            // record made before it, waiting for these bytes, takes them.
                            if (GroupFileRecordClient.fill(gm, syncer_pubkey, file_byte_buf, new_member_row)
                                && new_member_row)
                            {
                                NewMemberHistoryClient.rowStored(group_identifier, syncer_pubkey, timestamp,
                                                                 file_byte_buf.length);
                            }
                            return;
                        }
                    }
                }
                catch(Exception e)
                {
                }

                // KHANDAQ (audit F-6): same as for synced text — a locally known name beats the packet one.
                // Resolved only after the duplicate check, so re-synced files cost no extra name lookup.
                peer_name = resolve_synced_peer_name(group_identifier, original_sender_peerpubkey, sender_peer_num,
                                                     peer_name);

                final boolean stored = group_file_add_from_sync(group_identifier, syncer_pubkey, sender_peer_num,
                                                                original_sender_peerpubkey, file_byte_buf, filename,
                                                                peer_name, (timestamp * 1000), message_id_hash,
                                                                file_sync_type, new_member_row);
                if (stored && new_member_row)
                {
                    NewMemberHistoryClient.rowStored(group_identifier, syncer_pubkey, timestamp, file_byte_buf.length);
                }
            }
            catch(Exception e)
            {
                e.printStackTrace();
                HelperGeneric.logI(TAG,"handle_incoming_sync_group_file:EE002:" + e.getMessage());
            }
        }
        catch(Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "handle_incoming_sync_group_file:EE001:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #137): a file of a new member's session, a preview ({@code 02 62}) or a voice note ({@code 02 63}
     * and its parts), kept as a file row of history sync is: the same checks of the author, the duplicate check by
     * its id, stored read and quiet (docs/DESIGN-history-new-members.md, rules 28 to 32). A preview is marked so.
     * Returns whether a row was stored.
     */
    static boolean store_new_member_file(final long group_number, final String server_pubkey, final String author,
                                         final long timestamp_seconds, final String name_from_wire,
                                         final String filename, final String message_id_hash, final byte[] bytes,
                                         final boolean preview)
    {
        try
        {
            final String group_identifier = tox_group_by_groupnum__wrapper(group_number);
            if (group_identifier == null || author == null || bytes == null || bytes.length < 1)
            {
                return false;
            }
            final String author_key = author.toUpperCase(Locale.ROOT);
            if (is_group_muted_or_kicked_peer(group_identifier, author_key)
                || NgcHistoryDowngradePolicy.claimsOwnKey(tox_group_self_get_public_key(group_number), author_key))
            {
                return false;
            }
            try
            {
                final List<GroupMessage> held = orma.selectFromGroupMessage().group_identifierEq(group_identifier)
                        .tox_group_peer_pubkeyEq(author_key).msg_id_hashEq(message_id_hash).toList();
                if (held != null && !held.isEmpty())
                {
                    // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a preview gives the row
                    // the record of its file made just before it its picture, as a preview (rule 31).
                    if (!preview || !GroupFileRecordClient.previewOver(held.get(0), server_pubkey, bytes))
                    {
                        return false;
                    }
                    mark_new_member_preview(group_identifier, message_id_hash);
                    return true;
                }
            }
            catch (Exception ignored)
            {
            }
            // Named as a relayed 01 03 is (handle_incoming_sync_group_file): by its author's own serve only.
            final boolean server_is_author = server_pubkey != null && server_pubkey.equalsIgnoreCase(author_key);
            final NgcHskDirectory.Record author_hsk = NgcHskDirectory.decode(
                    HelperGeneric.get_g_opts(NgcHskDirectory.rowKey(group_identifier, author_key)));
            final NgcHistoryDowngradePolicy.Decision decision =
                    NgcHistoryDowngradePolicy.decide(author_hsk, false, System.currentTimeMillis());
            final int sync_type =
                    (server_is_author && NgcHistoryDowngradePolicy.rendersAsClaimedAuthor(decision, true))
                    ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value
                    : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
            final long sender_peer_num = get_group_peernum_from_peer_pubkey(group_identifier, author_key);
            final String peer_name = resolve_synced_peer_name(group_identifier, author_key, sender_peer_num,
                                                              name_from_wire);
            final boolean stored = group_file_add_from_sync(group_identifier, server_pubkey, sender_peer_num,
                                                            author_key, bytes, filename, peer_name,
                                                            timestamp_seconds * 1000L, message_id_hash, sync_type,
                                                            true);
            if (stored && preview)
            {
                mark_new_member_preview(group_identifier, message_id_hash);
            }
            return stored;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "store_new_member_file:EE:" + e.getMessage());
            return false;
        }
    }

    /** A row of a new member's session is a preview (docs/DESIGN-history-new-members.md rule 31). */
    private static void mark_new_member_preview(final String group_identifier, final String message_id_hash)
    {
        try
        {
            if (context_s != null)
            {
                NewMemberHistoryStore.markPreview(NewMemberHistoryStore.prefs(context_s), group_identifier,
                                                  message_id_hash, true);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "mark_new_member_preview:EE:" + e.getMessage());
        }
    }

    /**
     * The budget of a run for the group's history (NgcHistorySyncBudget), its rows counted from the database the first
     * time in a run: by synced texts and files, and by the records of files (GroupFileRecordClient).
     */
    static NgcHistorySyncBudget.State seeded_history_sync_budget(final String group_identifier)
    {
        final NgcHistorySyncBudget.State sync_budget = NgcHistorySyncBudget.stateFor(group_identifier);
        if (!NgcHistorySyncBudget.isSeeded(sync_budget))
        {
            int already_stored = 0;
            try
            {
                already_stored = orma.selectFromGroupMessage().
                        group_identifierEq(group_identifier.toLowerCase(Locale.ROOT)).
                        was_syncedEq(true).count();
            }
            catch (Exception e)
            {
                // Seed with 0 rather than leaving it unseeded: the budget then bounds what THIS run can
                // ingest, which is the flood we care about. Leaving it unseeded would mean no row budget.
                HelperGeneric.logI(TAG, "seeded_history_sync_budget:sync budget seed failed:" + e.getMessage());
            }
            NgcHistorySyncBudget.seed(sync_budget, already_stored);
        }
        return sync_budget;
    }

    private static boolean group_file_add_from_sync(final String group_identifier, final String syncer_pubkey,
                                                    final long sender_peer_num,
                                                    final String original_sender_peerpubkey,
                                                    final byte[] file_byte_buf, final String filename,
                                                    final String peer_name,
                                                    final long timestamp, final String message_id_hash,
                                                    final int aTRIFA_SYNC_TYPE, final boolean new_member_row)
    {
        boolean stored_new_member_file_row = false;
        boolean do_notification = true;
        boolean do_badge_update = true;
        String group_id = group_identifier;
        GroupDB group_temp = null;

        global_last_activity_for_battery_savings_ts = System.currentTimeMillis();

        // KHANDAQ (tester 21.11, 8256/8261): a file deleted here stays deleted when a member serves it again.
        if (HelperMessageDelete.isDeletedGroupFile(group_identifier, original_sender_peerpubkey, message_id_hash))
        {
            HelperGeneric.logI(TAG, "group_file_add_from_sync: deleted here, not stored again");
            return false;
        }

        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor one that an entry of the group's moderation keeps
        // out, at the time its author's app wrote for it, before anything is written.
        if (!GroupModeration.admitsHistory(group_identifier, original_sender_peerpubkey,
                                           GroupModerationRules.WHAT_FILE, message_id_hash, timestamp))
        {
            return false;
        }

        // KHANDAQ (audit 2026-08-20): this path had NEITHER of the two controls that every
        // neighbouring file path has, and it is the one path where the bytes arrive unsolicited.
        //
        // 1. The user's attachment-download setting. A live single-packet group file checks
        //    ngc_incoming_download_allowed before touching the disk, and so does the chunked path.
        //    This one wrote straight into the encrypted VFS, so "Never" or "Wi-Fi only while on
        //    mobile data" was silently ignored for anything arriving through history sync — any
        //    group member could put files on the device of a user who had asked for none.
        // 2. The per-group history budget. group_message_add_from_sync, the text twin fifteen
        //    hundred lines up, seeds and charges NgcHistorySyncBudget; this did not, so the 5000-row
        //    and 8 MiB-per-session caps bounded synced text and nothing else — while a synced FILE
        //    row costs up to 36 KB rather than a few hundred bytes.
        //
        // The dedup that was supposed to bound repeats keys on msg_id_hash, which is 32 bytes taken
        // straight off the wire (attacker-chosen), so randomising it defeats the dedup entirely.
        //
        // KHANDAQ (X-5, docs/LARGE-FILES.md section 2, 12.12.2026): a file the rule does not take keeps nothing, and its
        // entry waits for the tap, which asks its author (REQUEST 0x14, retry_group_incoming_file_download): every sender
        // keeps a file of one packet for such a request and answers it with a BEGIN and its one chunk. It was refused
        // outright, with no entry, as the bytes were held nowhere to fetch later: Khandaq Community's files (which come
        // only on a tap) and every file under Never or off Wi-Fi. (A hidden member's is dropped before, by its caller.)
        final boolean takes = ngc_incoming_download_allowed(group_identifier, message_id_hash, filename,
                                                            (file_byte_buf == null) ? 0L : file_byte_buf.length,
                                                            original_sender_peerpubkey);
        if (!takes)
        {
            HelperGeneric.logI(TAG, "group_file_add_from_sync:not taken -> an entry waiting for a tap");
        }

        final NgcHistorySyncBudget.State sync_budget = seeded_history_sync_budget(group_identifier);
        // A file not taken costs its row, not its bytes.
        final int synced_file_bytes = (!takes || file_byte_buf == null) ? 0 : file_byte_buf.length;
        if (!new_member_row && !NgcHistorySyncBudget.fits(sync_budget, synced_file_bytes))
        {
            HelperGeneric.logI(TAG, "group_file_add_from_sync: history budget exhausted for group, dropping synced file");
            return false;
        }
        // Charged where the cost is actually incurred, next to the write — NOT here. This function
        // returns early further down when the row turns out to be a duplicate, and charging up front
        // would let a peer re-sending one file burn the group's whole byte budget without a single
        // row being stored, i.e. the bound would deny service instead of providing it.

        try
        {
            try
            {
                group_temp = (GroupDB) orma.selectFromGroupDB().
                        group_identifierEq(group_id.toLowerCase()).
                        toList().get(0);
            }
            catch (Exception ignored)
            {
            }

            if (group_id.compareTo("-1") == 0)
            {
                AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_file_unreadable), true);
                return false;
            }

            // KHANDAQ (stage 5): no row for the group is the same case as a row for another group.
            if (group_temp == null || group_temp.group_identifier == null
                || group_temp.group_identifier.toLowerCase().compareTo(group_id.toLowerCase()) != 0)
            {
                AirComposerNotice.sayInGroup(group_id, context_s.getString(R.string.air_group_file_unreadable), true);
                return false;
            }

            String groupname = null;
            try
            {
                if (ChatMute.isMutedNow(group_temp.muted_until))
                {
                    do_notification = false;
                }
                if (group_notification_silent_peer_get(group_identifier, original_sender_peerpubkey))
                {
                    do_notification = false;
                }
                // KHANDAQ (parity GRP-09, GRP-08; docs/DESIGN-group-mentions-hidden.md): a file of a member hidden here
                // is heard by nobody, and with Only when someone mentions you no file is.
                if (GroupHiddenMembers.isHidden(group_identifier, original_sender_peerpubkey)
                    || GroupAttention.switchQuietsNow(GroupAttention.Kind.FILE, false))
                {
                    do_notification = false;
                }
                groupname = group_display_text(group_temp.name); // docs/NAMES.md §8
            }
            catch (Exception e)
            {
                // e.printStackTrace();
                do_notification = false;
            }

            if (group_message_list_activity != null)
            {
                if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id))
                {
                    // no notifcation and no badge update
                    do_notification = false;
                    // KHANDAQ (GRP-16): no badge only where the screen shows every row of the group (as for a text).
                    if (group_message_list_activity.shows_every_row_of(group_id))
                    {
                        do_badge_update = false;
                    }
                }
            }

            String filename_corrected = get_incoming_filetransfer_local_filename(filename, group_id.toLowerCase());

            if (new_member_row)
            {
                do_notification = false;
                do_badge_update = false;
            }

            GroupMessage m = new GroupMessage();
            m.is_new = do_badge_update;
            m.tox_group_peer_pubkey = original_sender_peerpubkey;
            m.direction = 0; // msg received
            m.TOX_MESSAGE_TYPE = 0;
            m.read = new_member_row;
            m.tox_group_peername = peer_name;
            m.private_message = 0;
            m.group_identifier = group_id.toLowerCase();
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
            m.rcvd_timestamp = System.currentTimeMillis();
            m.sent_timestamp = timestamp;
            m.text = filename_corrected + "\n" + file_byte_buf.length + " bytes";
            m.message_id_tox = "";
            m.was_synced = true;
            m.TRIFA_SYNC_TYPE = aTRIFA_SYNC_TYPE;
            m.path_name = VFS_PREFIX + VFS_FILE_DIR + "/" + m.group_identifier + "/";
            m.file_name = filename_corrected;
            // KHANDAQ (MSG-24): the name it came with, which a forward sends it under.
            m.file_name_came = filename;
            m.filename_fullpath = m.path_name + m.file_name;
            m.storage_frame_work = false;
            m.msg_id_hash = message_id_hash;
            m.filesize = file_byte_buf.length;
            m.tox_group_peer_pubkey_syncer_01 = syncer_pubkey;

            m.tox_group_peer_role = -1;
            try
            {
                int peer_role_get = tox_group_peer_get_role(tox_group_by_groupid__wrapper(group_identifier),
                                                            get_group_peernum_from_peer_pubkey(group_identifier, original_sender_peerpubkey));
                if (peer_role_get >= 0)
                {
                    m.tox_group_peer_role = peer_role_get;
                }

            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            info.guardianproject.iocipher.File f1 = new info.guardianproject.iocipher.File(
                    m.path_name + "/" + m.file_name);
            info.guardianproject.iocipher.File f2 = new info.guardianproject.iocipher.File(f1.getParent());
            f2.mkdirs();

            if (takes)
            {
                save_group_incoming_file(m.path_name, m.file_name, file_byte_buf, 0, file_byte_buf.length);
            }
            stored_new_member_file_row = true;
            // Booked here, where the bytes actually reach the disk, so duplicates and early returns
            // above cost nothing. See the budget block at the top of this method.
            if (!new_member_row)
            {
                NgcHistorySyncBudget.recordAccepted(sync_budget, synced_file_bytes);
            }

            final long new_msg_id;
            if (group_message_list_activity != null)
            {
                if (group_message_list_activity.get_current_group_id().equalsIgnoreCase(group_id.toLowerCase()))
                {
                    new_msg_id = insert_into_group_message_db(m, true);
                }
                else
                {
                    new_msg_id = insert_into_group_message_db(m, false);
                }
            }
            else
            {
                new_msg_id = insert_into_group_message_db(m, false);
                HelperGeneric.logI(TAG, "group_file_add_from_sync:new_msg_id=" + new_msg_id);
            }
            // KHANDAQ (task 31; the audit of MSG-34, 3c): a file not stored, or one that came after its end (whose end
            // the serve sent before it), tells of nothing; the sweep takes it.
            if (!AutoDeleteGroup.fileTold(group_id, new_msg_id))
            {
                do_notification = false;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 67): nor a file of a topic muted here, before
            // the budget below; a file mentions nobody.
            if (ForumTopicNotify.holdsBack(group_id, m.forum_topic, false))
            {
                do_notification = false;
            }

            HelperFriend.refresh_chat_list_group_row_wrapper(group_id);
        HelperFriend.add_all_friends_clear_wrapper(0);

            // KHANDAQ (0.2.65): as for synced text, the backlog of a reconnect does not notify, only a
            // file about as fresh as a live message does; asked before the budget below.
            if (do_notification
                && !NgcHistoryDowngradePolicy.isRecentEnoughToNotify(m.sent_timestamp, System.currentTimeMillis()))
            {
                do_notification = false;
                HelperGeneric.logI(TAG, "group_file_add_from_sync: old file from history, storing without a notification");
            }

            // KHANDAQ (audit 2026-08-20): the same attention budget the synced-text path uses. A
            // fresh synced row may notify — but it may not notify a hundred times. The row is stored
            // and still updates the unread badge either way.
            if (do_notification && !NgcHistorySyncBudget.allowNotification(sync_budget, System.currentTimeMillis()))
            {
                do_notification = false;
                HelperGeneric.logI(TAG, "group_file_add_from_sync: notification budget spent, storing silently");
            }

            if (do_notification)
            {
                // KHANDAQ (QA live, F8): the file's kind in words, as for a file of one person
                // (MainActivity), not its stored text "[name]\n[N] bytes".
                // KHANDAQ (0.2.69, group message wakes): with the event key a wake for the file carried (gf:), as for a
                // synced text. KHANDAQ (GRP-16, rule 61): in the notification of its place.
                change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value, ForumTopicPlace.chatIdOfRow(m), groupname,
                                        HelperMsgNotification.media_label_for_filename(context_s, filename_corrected),
                                        m.sent_timestamp, m.tox_group_peer_pubkey,
                                        PushPreviewSeen.forGroupFile(m.msg_id_hash));
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        return stored_new_member_file_row;
    }

    static void update_group_message_in_list(final GroupMessage gmsg)
    {
        try
        {
            if ((MainActivity.group_message_list_fragment != null)
                && (gmsg.group_identifier.equals(MainActivity.group_message_list_fragment.current_group_id)))
                {
                    //
                }
            else
            {
                // we are not showing that ngc group now
                return;
            }

            Runnable myRunnable = new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        MainActivity.group_message_list_fragment.modify_message(gmsg);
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
        catch(Exception e)
        {
        }
    }

    static void ngc_update_video_incoming_peer_list(final String peer_pubkey)
    {
        lookup_ngc_incoming_video_peer_list.put(peer_pubkey, System.currentTimeMillis());
        ngc_update_video_incoming_peer_list_ts();
        // HelperGeneric.logI(TAG, "ngc_update_video_incoming_peer_list entries=" + lookup_ngc_incoming_video_peer_list.size());
    }

    static void ngc_update_video_incoming_peer_list_ts()
    {
        if (lookup_ngc_incoming_video_peer_list.isEmpty())
        {
            return;
        }
        // remove all peers that have not sent video in the last 5 seconds
        Iterator<Long> iterator = lookup_ngc_incoming_video_peer_list.values().iterator();
        while (iterator.hasNext())
        {
            if (iterator.next() < (System.currentTimeMillis() - (5 * 1000)))
            {
                iterator.remove();
            }
        }
    }

    static void ngc_purge_video_incoming_peer_list()
    {
        lookup_ngc_incoming_video_peer_list.clear();
    }

    static void ngc_set_video_call_icon(final int state)
    {
        // KHANDAQ (redesign, stage 3): the design system's video glyph in the header, tinted by state: live
        // while our video goes to the group, transit while a member's comes in, the icon button's otherwise.
        // KHANDAQ (task 56, PARITY APP-15): on a person's bars it stays a button of the bar, as
        // AirChatPanel.barsOnHeader drew it, in the role of its state there: bar-live, bar-ink (a state with no role
        // of its own on a bar) and bar-ink-2; tint is the theme's, without bars.
        final Runnable myRunnable = () ->
        {
            try
            {
                final android.widget.ImageButton icon = ml_video_icon;
                if (icon == null)
                {
                    return;
                }
                final Context context = icon.getContext();
                final android.content.res.ColorStateList tint;
                final String role;
                final int label;
                if (state == NGC_VIDEO_ICON_STATE_ACTIVE)
                {
                    tint = android.content.res.ColorStateList.valueOf(
                            AirUi.color(context, R.color.kq_live));
                    role = AirBars.LIVE;
                    label = R.string.group_live_video_toggle_active;
                }
                else if (state == NGC_VIDEO_ICON_STATE_INCOMING)
                {
                    tint = android.content.res.ColorStateList.valueOf(
                            AirUi.color(context, R.color.kq_transit));
                    role = AirBars.INK;
                    label = R.string.group_live_video_toggle_incoming;
                }
                else
                {
                    tint = androidx.core.content.ContextCompat.getColorStateList(context,
                                                                                 R.color.air_icon_button_tint);
                    role = AirBars.INK_2;
                    label = R.string.group_live_video_toggle;
                }
                final android.content.res.ColorStateList onBars = AirBars.buttonGlyph(context, role);
                androidx.core.widget.ImageViewCompat.setImageTintList(icon, onBars != null ? onBars : tint);
                icon.setContentDescription(context.getString(label));
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        };
        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    static String ngc_get_index_video_incoming_peer_list(final int wanted_index)
    {
        if (lookup_ngc_incoming_video_peer_list.isEmpty())
        {
            return "-1";
        }

        if (wanted_index < 0)
        {
            return "-1";
        }

        // remove all peers that have not sent video in the last 5 seconds
        if (lookup_ngc_incoming_video_peer_list.size() == 1)
        {
            try
            {
                final String peer_pubkey = (String) lookup_ngc_incoming_video_peer_list.keySet().toArray()[0];
                try
                {
                    HelperGeneric.logI(TAG, "ngc_get_index_video_incoming_peer_list:peer_pubkey=" + peer_pubkey.substring(0, 6));
                }
                catch(Exception e)
                {
                }
                return peer_pubkey;
            }
            catch(Exception e)
            {
                return "-1";
            }
        }

        if (wanted_index >= lookup_ngc_incoming_video_peer_list.size())
        {
            try
            {
                final String peer_pubkey = (String) lookup_ngc_incoming_video_peer_list.keySet().
                        toArray()[wanted_index % lookup_ngc_incoming_video_peer_list.size()];
                HelperGeneric.logI(TAG, "ngc_get_index_video_incoming_peer_list:peer_pubkey=" + peer_pubkey);
                return peer_pubkey;
            }
            catch(Exception e)
            {
                return "-1";
            }
        }
        else
        {
            try
            {
                final String peer_pubkey = (String) lookup_ngc_incoming_video_peer_list.keySet().toArray()[wanted_index];
                HelperGeneric.logI(TAG, "ngc_get_index_video_incoming_peer_list:peer_pubkey=" + peer_pubkey);
                return peer_pubkey;
            }
            catch(Exception e)
            {
                return "-1";
            }
        }
    }
}