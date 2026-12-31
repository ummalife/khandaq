/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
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
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.FriendList;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

import static com.zoffcc.applications.trifa.CombinedFriendsAndConferences.COMBINED_IS_FRIEND;
import static com.zoffcc.applications.trifa.FriendListFragment.fl_loading_progressbar;
import static com.zoffcc.applications.trifa.HelperConference.add_conference_wrapper;
import static com.zoffcc.applications.trifa.HelperFriend.delete_friend;
import static com.zoffcc.applications.trifa.HelperFriend.delete_friend_all_files;
import static com.zoffcc.applications.trifa.HelperFriend.delete_friend_all_filetransfers;
import static com.zoffcc.applications.trifa.HelperFriend.delete_friend_all_messages;
import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;
import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.HelperGeneric.is_nightmode_active;
import static com.zoffcc.applications.trifa.HelperGeneric.long_date_time_format;
import static com.zoffcc.applications.trifa.HelperRelay.get_pushurl_for_friend;
import static com.zoffcc.applications.trifa.HelperRelay.get_relay_for_friend;
import static com.zoffcc.applications.trifa.HelperRelay.have_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.invite_to_all_conferences_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.invite_to_all_groups_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.invite_to_conference_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.send_all_friend_pubkeys_to_relay;
import static com.zoffcc.applications.trifa.HelperRelay.send_relay_pubkey_to_all_friends;
import static com.zoffcc.applications.trifa.HelperRelay.set_friend_as_own_relay_in_db;
import static com.zoffcc.applications.trifa.MainActivity.PREF__show_friendnumber_on_friendlist;
import static com.zoffcc.applications.trifa.MainActivity.cache_confid_confnum;
import static com.zoffcc.applications.trifa.MainActivity.cache_fnum_pubkey;
import static com.zoffcc.applications.trifa.MainActivity.cache_pubkey_fnum;
import static com.zoffcc.applications.trifa.MainActivity.contacts_list_fragment;
import static com.zoffcc.applications.trifa.MainActivity.friend_list_fragment;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_invite;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_new;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_delete;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_get_connection_ip;
import static com.zoffcc.applications.trifa.MainActivity.toxav_add_av_groupchat;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_NOW;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_ON_STARTUP_DONE_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOGFRIEND_TOXID_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOG_FRIEND_TOXID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.ONE_HOUR_IN_MS;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONFERENCE_TYPE.TOX_CONFERENCE_TYPE_AV;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONFERENCE_TYPE.TOX_CONFERENCE_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class FriendListHolder extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
{
    private static final String TAG = "trifa.FriendListHolder";

    private FriendList friendlist;
    private Context context;

    private TextView textView;
    private TextView statusText;
    private TextView ip_addr_text;
    private TextView unread_count;
    private de.hdodenhof.circleimageview.CircleImageView avatar;
    private ImageView f_status_icon;
    private ImageView f_user_status_icon;
    private ImageView f_notification;
    private ImageView f_relay_icon;
    private TextView f_last_online_timestamp;
    private TextView chatTimeView;
    private ViewGroup friend_line_container;

    synchronized static void remove_progress_dialog()
    {
        try
        {
            fl_loading_progressbar.setVisibility(View.GONE);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public FriendListHolder(View itemView, Context c)
    {
        super(itemView);

        // Log.i(TAG, "FriendListHolder");

        this.context = c;

        textView = (TextView) itemView.findViewById(R.id.f_name);
        statusText = (TextView) itemView.findViewById(R.id.f_status_message);
        ip_addr_text = (TextView) itemView.findViewById(R.id.f_ip_addr_text);

        unread_count = (TextView) itemView.findViewById(R.id.f_unread_count);
        avatar = (de.hdodenhof.circleimageview.CircleImageView) itemView.findViewById(R.id.f_avatar_icon);
        f_status_icon = (ImageView) itemView.findViewById(R.id.f_status_icon);
        f_user_status_icon = (ImageView) itemView.findViewById(R.id.f_user_status_icon);
        f_relay_icon = (ImageView) itemView.findViewById(R.id.f_relay_icon);
        f_notification = (ImageView) itemView.findViewById(R.id.f_notification);
        f_last_online_timestamp = (TextView) itemView.findViewById(R.id.f_last_online_timestamp);
        chatTimeView = (TextView) itemView.findViewById(R.id.f_chat_time);

        friend_line_container = (ViewGroup) itemView.findViewById(R.id.chat_list_row);
    }

    public void bindFriendList(FriendList fl)
    {
        if (fl == null)
        {
            textView.setText("*ERROR*");
            statusText.setText("fl == null");
            return;
        }

        // Log.i(TAG, "bindFriendList:" + fl.name + " alias=" + fl.alias_name);

        this.friendlist = fl;

        itemView.setOnClickListener(this);
        itemView.setOnLongClickListener(this);

        try
        {
            ip_addr_text.setText(fl.ip_addr_str);
        }
        catch(Exception ignored)
        {
        }

        if (fl.last_online_timestamp == LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE)
        {
            friend_line_container.setBackgroundColor(context.getResources().getColor(R.color.md_amber_300));
        }
        else if (fl.added_timestamp > (System.currentTimeMillis() - ONE_HOUR_IN_MS))
        {
            friend_line_container.setBackgroundColor(context.getResources().getColor(R.color.md_amber_700));
        }
        else
        {
            friend_line_container.setBackgroundResource(R.drawable.friend_list_item_ripple);
        }

        // Log.i(TAG, "lot=" + fl.last_online_timestamp + " -> " + LAST_ONLINE_TIMSTAMP_ONLINE_NOW);
        if (fl.last_online_timestamp_real == LAST_ONLINE_TIMSTAMP_ONLINE_NOW)
        {
            f_last_online_timestamp.setText("now");
        }
        else if (fl.last_online_timestamp_real == LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE)
        {
            f_last_online_timestamp.setText("never");
        }
        else if (fl.last_online_timestamp_real > LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE)
        {
            f_last_online_timestamp.setText("" + long_date_time_format(fl.last_online_timestamp_real));
        }
        else
        {
            f_last_online_timestamp.setText("");
        }

        // KHANDAQ (#22): reuse one cached icon-font drawable per state instead of rebuilding it on
        // every row bind (expensive on older phones while scrolling).
        f_notification.setImageDrawable(cachedNotificationIcon(context, ChatMute.isMutedNow(fl.muted_until)));
        f_notification.setOnClickListener(this);

        String name_prefix = "";

        if (PREF__show_friendnumber_on_friendlist)
        {
            final long fn = tox_friend_by_public_key__wrapper(fl.tox_public_key_string);
            if (fn >= 0)
            {
                name_prefix = "" + fn + " ";
            }
        }

        // KHANDAQ (perf): fl is already the bound FriendList row — derive the display name from it
        // directly instead of get_friend_name_from_pubkey() which re-queries selectFromFriendList
        // (up to 3x) per row on every scroll bind.
        // KHANDAQ (docs/NAMES.md §5.4): the alias, else the name, cleaned (display_name_from_friendlist); else the
        // key's label.
        String display_name = HelperFriend.display_name_from_friendlist(fl, fl.tox_public_key_string);
        if ((display_name == null) || display_name.isEmpty())
        {
            display_name = HelperFriend.contact_fallback_label(fl.tox_public_key_string);
        }
        textView.setText(name_prefix + display_name);

        statusText.setText(fl.status_message);

        /*
        statusText.setText("ft:s:" + tox_friend_by_public_key__wrapper(fl.tox_public_key_string) + " " +
                           tox_file_sending_active(tox_friend_by_public_key__wrapper(fl.tox_public_key_string)) + "/" +
                           tox_file_receiving_active(tox_friend_by_public_key__wrapper(fl.tox_public_key_string)) +
                           " " + fl.status_message);
         */

        f_status_icon.setVisibility(View.VISIBLE);
        f_relay_icon.setVisibility(View.INVISIBLE);

        String relay_ = get_relay_for_friend(fl.tox_public_key_string);

        if (relay_ != null) // friend HAS a relay
        {
            FriendList relay_fl = main_get_friend(tox_friend_by_public_key__wrapper(relay_));

            if (relay_fl != null)
            {
                if (fl.TOX_CONNECTION_real == 0)
                {
                    f_status_icon.setImageResource(R.drawable.circle_red);
                }
                else
                {
                    f_status_icon.setImageResource(R.drawable.circle_green);
                }

                if (relay_fl.TOX_CONNECTION_real == 0)
                {
                    f_relay_icon.setImageResource(R.drawable.circle_red);
                }
                else
                {
                    f_relay_icon.setImageResource(R.drawable.circle_green);
                }

                f_status_icon.setVisibility(View.VISIBLE);
                f_relay_icon.setVisibility(View.VISIBLE);
            }
        }
        else // friend has no relay
        {
            // Log.d(TAG, "004");

            // KHANDAQ (perf): use the already-bound fl.push_url instead of get_pushurl_for_friend()
            // which re-runs selectFromFriendList per row on every scroll bind.
            // KHANDAQ (NOT-03, docs/WAKE.md A3): only an address a wake goes to, never one of a relay of others.
            if (HelperFriend.can_wake_address(fl.tox_public_key_string, fl.push_url))
            {
                // friend has push support
                f_relay_icon.setImageResource(R.drawable.circle_orange);
                f_relay_icon.setVisibility(View.VISIBLE);
            }

            if (fl.TOX_CONNECTION == 0)
            {
                f_status_icon.setImageResource(R.drawable.circle_red);
            }
            else
            {
                f_status_icon.setImageResource(R.drawable.circle_green);
            }
        }

        if (fl.TOX_USER_STATUS == 0)
        {
            f_user_status_icon.setImageResource(R.drawable.circle_green);
        }
        else if (fl.TOX_USER_STATUS == 1)
        {
            f_user_status_icon.setImageResource(R.drawable.circle_orange);
        }
        else
        {
            f_user_status_icon.setImageResource(R.drawable.circle_red);
        }

        // KHANDAQ (#22): short-TTL cached so this DB COUNT isn't re-run for every row on every scroll.
        final int new_messages_count = ChatListUiHelper.cached_friend_unread_count(fl.tox_public_key_string);
        ChatListUiHelper.bind_unread_badge(unread_count, new_messages_count);
        apply_telegram_chat_row(fl);
        ChatBubbleUiHelper.fill_friend_list_avatar(context, fl.tox_public_key_string, display_name, avatar);
    }

    private void apply_telegram_chat_row(final FriendList fl)
    {
        ChatListUiHelper.prepare_telegram_row(friend_line_container, textView, statusText, chatTimeView,
                                              f_notification, f_status_icon, f_user_status_icon, f_relay_icon,
                                              ip_addr_text);
        if (ChatDraftHelper.has_friend_draft(fl.tox_public_key_string)
                || ChatListUiHelper.friend_has_messages(fl.tox_public_key_string))
        {
            statusText.setText(ChatListUiHelper.friend_last_message_preview(context, fl.tox_public_key_string));
            ChatListUiHelper.bind_preview_text_color(statusText,
                    ChatDraftHelper.has_friend_draft(fl.tox_public_key_string));
        }
        else
        {
            FriendPresenceHelper.bind_contact_list_presence_subtitle(statusText, context, fl);
        }
        if (chatTimeView != null)
        {
            chatTimeView.setText(ChatListUiHelper.format_chat_list_time(context,
                    ChatListUiHelper.friend_last_message_timestamp_ms(fl.tox_public_key_string)));
        }
        try
        {
            avatar.setBorderWidth(0);
        }
        catch (Exception ignored)
        {
        }
    }

    public void friend_toggle_notification_silent()
    {
        // KHANDAQ (sounds v2, 30.11): the switch mutes for good and unmutes, through ChatMuteStore (rule 11).
        if (!ChatMute.isMutedNow(this.friendlist.muted_until))
        {
            this.friendlist.notification_silent = true;
            this.friendlist.muted_until = ChatMute.FOREVER;
            ChatMuteStore.set(ChatMuteStore.Kind.CONTACT, this.friendlist.tox_public_key_string, ChatMute.FOREVER);

            final Drawable d_notification = new IconicsDrawable(context).
                    icon(GoogleMaterial.Icon.gmd_notifications_off).
                    color(context.getResources().
                            getColor(R.color.icon_colors)).
                    alpha(FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED);
            f_notification.setImageDrawable(d_notification);

            try
            {
                if (friend_list_fragment != null)
                {
                    // TODO: dirty hack, make better
                    final boolean sorted_reload = true;
                    if (!sorted_reload)
                    {
                        CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
                        cc.is_friend = COMBINED_IS_FRIEND;
                        cc.friend_item = this.friendlist;
                        friend_list_fragment.modify_friend(cc, cc.is_friend);
                    }
                    else
                    {
                        friend_list_fragment.add_all_friends_clear(0);
                    }
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
        else
        {
            this.friendlist.notification_silent = false;
            this.friendlist.muted_until = 0L;
            ChatMuteStore.set(ChatMuteStore.Kind.CONTACT, this.friendlist.tox_public_key_string, 0L);

            final Drawable d_notification = new IconicsDrawable(context).
                    icon(GoogleMaterial.Icon.gmd_notifications_active).
                    color(context.getResources().
                            getColor(R.color.icon_colors)).
                    alpha(FL_NOTIFICATION_ICON_ALPHA_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_SELECTED);
            f_notification.setImageDrawable(d_notification);

            try
            {
                if (friend_list_fragment != null)
                {
                    // TODO: dirty hack, make better
                    final boolean sorted_reload = true;
                    if (!sorted_reload)
                    {
                        CombinedFriendsAndConferences cc = new CombinedFriendsAndConferences();
                        cc.is_friend = COMBINED_IS_FRIEND;
                        cc.friend_item = this.friendlist;
                        friend_list_fragment.modify_friend(cc, cc.is_friend);
                    }
                    else
                    {
                        friend_list_fragment.add_all_friends_clear(0);
                    }
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
    }

    // KHANDAQ (#22): the 2 notification icon-font drawables, built once and reused across all rows.
    // Uses the application context so they don't hold an activity; same size/alpha everywhere, so a
    // single shared instance is safe (only displayed, never mutated per-view).
    private static Drawable s_notification_silent_icon = null;
    private static Drawable s_notification_active_icon = null;

    private static Drawable cachedNotificationIcon(final Context context, final boolean silent)
    {
        final Context app = context.getApplicationContext();
        if (silent)
        {
            if (s_notification_silent_icon == null)
            {
                s_notification_silent_icon = new IconicsDrawable(app).
                        icon(GoogleMaterial.Icon.gmd_notifications_off).
                        color(app.getResources().getColor(R.color.icon_colors)).
                        alpha(FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED);
            }
            return s_notification_silent_icon;
        }
        if (s_notification_active_icon == null)
        {
            s_notification_active_icon = new IconicsDrawable(app).
                    icon(GoogleMaterial.Icon.gmd_notifications_active).
                    color(app.getResources().getColor(R.color.icon_colors)).
                    alpha(FL_NOTIFICATION_ICON_ALPHA_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_SELECTED);
        }
        return s_notification_active_icon;
    }

    @Override
    public void onClick(View v)
    {
        Log.i(TAG, "onClick");
        try
        {
            if (v.equals(f_notification))
            {
                AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(v.getContext());
                builder.setTitle(v.getContext().getString(R.string.FriendListHolder_toggle_notification_silent_title));
                builder.setMessage(v.getContext().getString(R.string.FriendListHolder_toggle_notification_silent_message));

                builder.setNegativeButton(v.getContext().getString(R.string.MainActivity_no_button), null);
                builder.setPositiveButton(v.getContext().getString(R.string.MainActivity_yes_button), new DialogInterface.OnClickListener()
                {
                    @Override
                    public void onClick(DialogInterface dialog, int which)
                    {
                        friend_toggle_notification_silent();
                    }
                });

                AlertDialog dialog = builder.create();
                dialog.show();
            }
            else
            {
                if (contacts_list_fragment != null && !contacts_list_fragment.isHidden())
                {
                    long friend_num_temp_safety = tox_friend_by_public_key__wrapper(this.friendlist.tox_public_key_string);
                    Intent intent = new Intent(v.getContext(), FriendInfoActivity.class);
                    intent.putExtra("friendnum", friend_num_temp_safety);
                    intent.putExtra("friend_pubkey", this.friendlist.tox_public_key_string);
                    v.getContext().startActivity(intent);
                }
                else
                {
                    show_messagelist_acticvity_for_friend(v.getContext(), this.friendlist.tox_public_key_string);
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "onClick:EE:" + e.getMessage());
        }
    }

    static void show_delete_friend_confirm_dialog(final View view, final FriendList f2)
    {
        // KHANDAQ (redesign, E21): the question of the dossier's Remove, from below and in the app's
        // language, with the verb on the button; it was "Delete Friend?" in English with Yes.
        final Context context = view.getContext();
        String name = HelperFriend.display_name_from_friendlist(f2, f2.tox_public_key_string);
        if (TextUtils.isEmpty(name))
        {
            name = HelperFriend.contact_fallback_label(f2.tox_public_key_string);
        }
        AirQuestion.ask(context, context.getString(R.string.air_dossier_remove_title_format, NameRules.isolate(name)),
                        context.getString(R.string.air_dossier_remove_message),
                        context.getString(R.string.air_dossier_remove), true,
                        () -> delete_friend_now(f2.tox_public_key_string));
    }

    /**
     * Removes a friend with every message and file, from the database and from toxcore. Runs on the
     * caller's thread, which has always been the main thread. KHANDAQ (redesign, stage 2): shared by the
     * list's confirmation and the chat dossier's, and it also forgets the contact's presence marks.
     */
    static void delete_friend_now(final String pubkey)
    {
        try
        {
            long friend_num_temp = tox_friend_by_public_key__wrapper(pubkey);

            Log.i(TAG, "onMenuItemClick:1:fn=" + friend_num_temp);

            // delete friends files -------
            Log.i(TAG, "onMenuItemClick:1.c:fnum=" + friend_num_temp);
            delete_friend_all_files(pubkey);
            // delete friend  files -------

            // delete friends FTs -------
            Log.i(TAG, "onMenuItemClick:1.d:fnum=" + friend_num_temp);
            delete_friend_all_filetransfers(pubkey);
            // delete friend  FTs -------

            // delete friends messages -------
            Log.i(TAG, "onMenuItemClick:1.b:fnum=" + friend_num_temp);
            delete_friend_all_messages(pubkey);
            // delete friend  messages -------

            // delete friend -------
            // Log.i(TAG, "onMenuItemClick:1.a:pubkey=" + pubkey);
            delete_friend(pubkey);
            // KHANDAQ (CNT-04): and from the list Air built last, at once, before it is built again below: a list that
            // comes (Chats, Contacts, the one the chat of a removal closes onto) no longer shows them.
            AirRepository.forgetPerson(pubkey);
            // delete friend -------

            // delete friend - tox ----
            Log.i(TAG, "onMenuItemClick:4");
            if (friend_num_temp > -1)
            {
                int res = tox_friend_delete(friend_num_temp);
                cache_pubkey_fnum.clear();
                cache_fnum_pubkey.clear();
                HelperGeneric.update_savedata_file_wrapper_async(); // save toxcore datafile (friend removed)
                Log.i(TAG, "onMenuItemClick:5:res=" + res);
            }
            // delete friend - tox ----

            // load all friends into data list ---
            Log.i(TAG, "onMenuItemClick:6");
            try
            {
                if (friend_list_fragment != null)
                {
                    // reload the whole friend list (removing just this row would be lighter)
                    friend_list_fragment.add_all_friends_clear(0);
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            Log.i(TAG, "onMenuItemClick:7");
            // load all friends into data list ---
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
        }
        AirContactMarks.forget(pubkey);
        // KHANDAQ (QA live, F2): so does the mark of their request we accepted.
        AirRequestStore.forgetAccepted(pubkey);
        // KHANDAQ (redesign, E12): their invitations go too, toxcore joins only through them.
        AirInviteStore.removeFrom(pubkey);
        // KHANDAQ (0.2.57): how far they had seen our messages, and the seen anchor that waited for them.
        HelperMessageSeen.forgetFriend(pubkey);
        AirRepository.requestRefresh();
    }

    static void show_confirm_addrelay_dialog(final View view, final FriendList f2)
    {
        AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(view.getContext());
        builder.setTitle("add as Relay?");
        builder.setMessage("Do you want to add this Friend as your Relay?");

        builder.setNegativeButton("Cancel", null);
        builder.setPositiveButton("Yes", new DialogInterface.OnClickListener()
        {
            @Override
            public void onClick(DialogInterface dialog, int which)
            {
                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            // long friend_num_temp = tox_friend_by_public_key__wrapper(f2.tox_public_key_string);
                            if (set_friend_as_own_relay_in_db(f2.tox_public_key_string))
                            {
                                // load all friends into data list ---
                                Log.i(TAG, "onMenuItemClick:6");
                                try
                                {
                                    if (friend_list_fragment != null)
                                    {
                                        // reload friendlist
                                        friend_list_fragment.add_all_friends_clear(0);
                                    }
                                }
                                catch (Exception e)
                                {
                                    e.printStackTrace();
                                }

                                Log.i(TAG, "onMenuItemClick:7");
                                // load all friends into data list ---
                            }

                            send_all_friend_pubkeys_to_relay(f2.tox_public_key_string);
                            send_relay_pubkey_to_all_friends(f2.tox_public_key_string);
                            invite_to_all_conferences_own_relay(f2.tox_public_key_string);
                            invite_to_all_groups_own_relay(f2.tox_public_key_string);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                            Log.i(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                        }
                    }
                };
                // TODO: use own handler
                if (view.getHandler() != null)
                {
                    view.getHandler().post(myRunnable);
                }
            }
        });

        AlertDialog dialog = builder.create();
        dialog.show();
    }

    @Override
    public boolean onLongClick(final View v)
    {
        Log.i(TAG, "onLongClick");
        return show_row_menu(v, this.friendlist);
    }

    /** The row's menu of the old list: a conversation, without Select. */
    static boolean show_row_menu(final View v, final FriendList f2)
    {
        return show_row_menu(v, f2, true, null);
    }

    /**
     * KHANDAQ (redesign): the row's action menu, anchored to {@code v}; the old list and Air share it.
     * KHANDAQ (X-1, 12.12.2026): its items are AirRowMenu's (docs/MESSAGE-MENU.md 5.1) for a conversation with a
     * person, or for a contact with no conversation ({@code conversation} false); {@code select} starts choosing chats
     * with this one, none hides Select. The groups of Invite to group are read first, off the main thread.
     */
    static boolean show_row_menu(final View v, final FriendList f2, final boolean conversation,
                                 @Nullable final Runnable select)
    {
        if (f2 == null)
        {
            return false;
        }
        AirRowActions.readInviteGroups(f2.tox_public_key_string, groups -> {
            if (v.isAttachedToWindow())
            {
                show_row_menu_now(v, f2, conversation, select, groups);
            }
        });
        return true;
    }

    private static void show_row_menu_now(final View v, final FriendList f2, final boolean conversation,
                                          @Nullable final Runnable select,
                                          final List<AirRowActions.InviteGroup> groups)
    {
        final Context context = v.getContext();
        final String key = f2.tox_public_key_string;
        final boolean saved = FavoritesChatHelper.isFavoritesChat(key);
        final String chatKey = ChatFavoritesHelper.friendKey(key);
        final AirRowMenu.Facts facts = saved ? AirRowMenu.Facts.saved(false)
                                             : conversation
                                               ? AirRowMenu.Facts.person(ChatPins.isPinned(ChatPins.prefs(context),
                                                                                           chatKey),
                                                                         ChatFavoritesHelper.isFavorite(context, chatKey))
                                               : AirRowMenu.Facts.contact();
        final List<AirRowMenu.Item> items = AirRowActions.items(facts, select != null);
        if (saved)
        {
            // KHANDAQ (wave 1): Saved Messages, a row of its own in Air, is pinned from that row (AirFragment).
            items.remove(AirRowMenu.Item.PIN);
            items.remove(AirRowMenu.Item.UNPIN);
        }

        PopupMenu menu = new PopupMenu(context, v);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener()
        {
            @Override
            public boolean onMenuItemClick(MenuItem item)
            {
                int id = item.getItemId();
                switch (id)
                {
                    case R.id.item_info:
                        // KHANDAQ (redesign, E10): what there is to know about a contact is the dossier of
                        // its conversation, not a screen of its own: Information opens the chat with the
                        // dossier unfolded.
                        Intent intent = new Intent(v.getContext(), MessageListActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        intent.putExtra("friendnum", tox_friend_by_public_key__wrapper(f2.tox_public_key_string));
                        intent.putExtra("friend_pubkey", f2.tox_public_key_string);
                        intent.putExtra(MessageListActivity.EXTRA_OPEN_DOSSIER, true);
                        v.getContext().startActivity(intent);
                        break;

                    case R.id.item_rename:
                        // KHANDAQ (0.2.60): the dossier's nickname dialog, from the row itself.
                        AirChatPanel.renameContact(AirSheet.activityOf(v.getContext()), f2.tox_public_key_string);
                        break;

                    case R.id.item_wallpaper:
                    {
                        // KHANDAQ (X-1): the person's own wallpaper, titled with their name, as the dossier opens it.
                        final String wallpaper = AirWallpapers.personChat(f2.tox_public_key_string);
                        if (wallpaper != null)
                        {
                            v.getContext().startActivity(AirWallpaperActivity.forChat(
                                    v.getContext(), wallpaper,
                                    HelperFriend.display_name_from_friendlist(f2, f2.tox_public_key_string)));
                        }
                        break;
                    }

                    case R.id.item_select:
                        if (select != null)
                        {
                            select.run();
                        }
                        break;

                    case R.id.item_create_conference:
                        int res_conf_new = tox_conference_new();
                        if (res_conf_new >= 0)
                        {
                            cache_confid_confnum.clear();

                            // conference was created, now invite the selected friend
                            long friend_num_temp_safety2 = tox_friend_by_public_key__wrapper(f2.tox_public_key_string);
                            if (friend_num_temp_safety2 >= 0)
                            {
                                int res_conf_invite = tox_conference_invite(friend_num_temp_safety2, res_conf_new);
                                if (res_conf_invite < 1)
                                {
                                    Log.d(TAG, "onMenuItemClick:info:tox_conference_invite:ERR:" + res_conf_invite);
                                }
                                else
                                {
                                    // invite also my ToxProxy -------------
                                    if (have_own_relay())
                                    {
                                        invite_to_conference_own_relay(res_conf_new);
                                    }
                                    // invite also my ToxProxy -------------
                                    add_conference_wrapper(friend_num_temp_safety2, res_conf_new, "",
                                                           TOX_CONFERENCE_TYPE_TEXT.value, false);
                                    HelperGeneric.update_savedata_file_wrapper_async();
                                }
                            }
                        }
                        break;
                    case R.id.item_create_av_conference:
                        long res_conf_av_new = toxav_add_av_groupchat();
                        if (res_conf_av_new >= 0)
                        {
                            HelperGeneric.update_savedata_file_wrapper_async();
                            // conference was created, now invite the selected friend
                            long friend_num_temp_safety2 = tox_friend_by_public_key__wrapper(f2.tox_public_key_string);
                            if (friend_num_temp_safety2 >= 0)
                            {
                                int res_conf_invite = tox_conference_invite(friend_num_temp_safety2, res_conf_av_new);
                                if (res_conf_invite < 1)
                                {
                                    Log.d(TAG, "onMenuItemClick:info:AV:tox_conference_invite:ERR:" + res_conf_invite);
                                }
                                else
                                {
                                    add_conference_wrapper(friend_num_temp_safety2, res_conf_av_new, "",
                                                           TOX_CONFERENCE_TYPE_AV.value, false);
                                    HelperGeneric.update_savedata_file_wrapper_async();
                                }
                            }
                        }
                        break;
                    case R.id.item_add_toxproxy:
                        if (!have_own_relay())
                        {
                            show_confirm_addrelay_dialog(v, f2);
                            // add as ToxProxy relay -----------------
                        }
                        break;
                    case R.id.item_toggle_favorite:
                        ChatFavoritesHelper.toggleFavoriteFriend(v.getContext(), f2);
                        notifyFavoriteChanged(v);
                        break;
                    case R.id.item_toggle_pin:
                        // KHANDAQ (wave 1, 30.11.2026): to the top of the list or back to its place.
                        ChatPins.toggleFromMenu(v, ChatFavoritesHelper.friendKey(f2.tox_public_key_string));
                        break;
                    case R.id.item_dummy01:
                        break;
                    case R.id.item_delete:
                        // KHANDAQ (X-1, 12.12.2026): the conversation goes from this device, the contact stays (iOS);
                        // every note of Saved Messages.
                        if (FavoritesChatHelper.isFavoritesChat(f2.tox_public_key_string))
                        {
                            AirRowActions.askDeleteSaved(v.getContext());
                        }
                        else
                        {
                            AirRowActions.askDeleteConversation(v.getContext(), f2.tox_public_key_string);
                        }
                        break;
                    case R.id.item_remove_contact:
                        // KHANDAQ (X-1, 12.12.2026): what "Delete" did: the contact and the conversation go.
                        // delete friend -----------------
                        try
                        {
                            if ((f2.tox_public_key_string != null) &&
                                (f2.tox_public_key_string.toUpperCase().equals(LOG_FRIEND_TOXID)))
                            {
                                // removing the log friend
                                del_g_opts(LOGFRIEND_ON_STARTUP_DONE_DB_KEY);
                                del_g_opts(LOGFRIEND_TOXID_DB_KEY);
                                try
                                {
                                    long friend_num_temp = tox_friend_by_public_key__wrapper(f2.tox_public_key_string);

                                    Log.i(TAG, "onMenuItemClick:1:fn=" + friend_num_temp);

                                    // delete friends files -------
                                    Log.i(TAG, "onMenuItemClick:1.c:fnum=" + friend_num_temp);
                                    delete_friend_all_files(f2.tox_public_key_string);
                                    // delete friend  files -------

                                    // delete friends FTs -------
                                    Log.i(TAG, "onMenuItemClick:1.d:fnum=" + friend_num_temp);
                                    delete_friend_all_filetransfers(f2.tox_public_key_string);
                                    // delete friend  FTs -------

                                    // delete friends messages -------
                                    Log.i(TAG, "onMenuItemClick:1.b:fnum=" + friend_num_temp);
                                    delete_friend_all_messages(f2.tox_public_key_string);
                                    // delete friend  messages -------

                                    // delete friend -------
                                    // Log.i(TAG, "onMenuItemClick:1.a:pubkey=" + f2.tox_public_key_string);
                                    delete_friend(f2.tox_public_key_string);
                                    // delete friend -------

                                    // delete friend - tox ----
                                    Log.i(TAG, "onMenuItemClick:4");
                                    if (friend_num_temp > -1)
                                    {
                                        int res = tox_friend_delete(friend_num_temp);
                                        cache_pubkey_fnum.clear();
                                        cache_fnum_pubkey.clear();
                                        HelperGeneric.update_savedata_file_wrapper_async(); // save toxcore datafile (friend removed)
                                        Log.i(TAG, "onMenuItemClick:5:res=" + res);
                                    }
                                    // delete friend - tox ----

                                    // load all friends into data list ---
                                    Log.i(TAG, "onMenuItemClick:6");
                                    try
                                    {
                                        if (friend_list_fragment != null)
                                        {
                                            // reload friendlist
                                            // TODO: only remove 1 item, don't clear all!! this can crash
                                            friend_list_fragment.add_all_friends_clear(0);
                                        }
                                    }
                                    catch (Exception e)
                                    {
                                        e.printStackTrace();
                                    }

                                    Log.i(TAG, "onMenuItemClick:7");
                                    // load all friends into data list ---
                                }
                                catch (Exception e)
                                {
                                    e.printStackTrace();
                                    Log.i(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                                }
                            }
                            else
                            {
                                show_delete_friend_confirm_dialog(v, f2);
                            }
                        }
                        catch(Exception e)
                        {
                            show_delete_friend_confirm_dialog(v, f2);
                        }
                        // delete friend -----------------
                        break;
                }
                return true;
            }
        });

        menu.inflate(R.menu.menu_friendlist_item);
        // KHANDAQ (wave 1): Saved Messages, a row of its own in Air, is pinned from that row (AirFragment).
        ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin), v.getContext(),
                              FavoritesChatHelper.isFavoritesChat(f2.tox_public_key_string)
                              ? null : ChatFavoritesHelper.friendKey(f2.tox_public_key_string));
        final MenuItem favoriteItem = menu.getMenu().findItem(R.id.item_toggle_favorite);
        if (favoriteItem != null)
        {
            final boolean isFavorite = ChatFavoritesHelper.isFavorite(v.getContext(),
                    ChatFavoritesHelper.friendKey(f2.tox_public_key_string));
            favoriteItem.setTitle(isFavorite ? R.string.chat_filter_remove_favorite : R.string.chat_filter_add_favorite);
        }
        // KHANDAQ (X-1): the items of this kind of row, in their one order (AirRowMenu), what cannot be taken back last.
        AirRowActions.show(context, menu.getMenu(), items);
        AirRowActions.fillInvite(context, menu.getMenu().findItem(R.id.item_invite_to_group).getSubMenu(),
                                 f2.tox_public_key_string, groups);
        MenuItem add_toxproxy_item = menu.getMenu().findItem(R.id.item_add_toxproxy);
        // KHANDAQ (redesign, E10): relay settings are developer tracing, as in the profile's advanced
        // section; a consumer menu offered "add as Tox proxy" next to Information.
        final boolean developer_details = org.khandaq.messenger.BuildConfig.DEBUG && MainActivity.INSANE_TRACE_LOGGING;
        add_toxproxy_item.setVisible(developer_details && !have_own_relay() && conversation);
        // KHANDAQ (sounds v2, 30.11): Mute notifications, a block of its own (ChatMuteMenu, docs/SOUNDS.md rule 11), in
        // the group of the items around it (X-1).
        if (items.contains(AirRowMenu.Item.MUTE))
        {
            ChatMuteMenu.add(v.getContext(), menu.getMenu(),
                    new ChatMuteMenu.Chat(ChatMuteStore.Kind.CONTACT, f2.tox_public_key_string, f2.muted_until,
                                          f2.chat_sound), null, R.id.row_menu_main);
        }
        menu.show();
    }

    static void show_messagelist_acticvity_for_friend(Context c, String friend_pubkey)
    {
        // KHANDAQ: do NOT flash the "Please wait ..." card on the chat list when opening a chat —
        // it is a needless transition indicator that overlays the list every time.

        Intent intent = new Intent(c, MessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("friendnum", tox_friend_by_public_key__wrapper(friend_pubkey));
        intent.putExtra("friend_pubkey", friend_pubkey);
        c.startActivity(intent);
    }

    static void notifyFavoriteChanged(final View view)
    {
        android.content.Context context = view.getContext();
        // A themed view may sit on a ContextThemeWrapper around the activity.
        while (!(context instanceof MainActivity) && context instanceof android.content.ContextWrapper)
        {
            final android.content.Context base = ((android.content.ContextWrapper) context).getBaseContext();
            if (base == null || base == context)
            {
                break;
            }
            context = base;
        }
        if (context instanceof MainActivity)
        {
            ((MainActivity) context).onChatFavoriteChanged();
        }
        AirRepository.requestRefresh();
    }
}
