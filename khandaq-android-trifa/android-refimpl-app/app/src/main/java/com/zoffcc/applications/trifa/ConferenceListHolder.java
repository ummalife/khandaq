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
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.ConferenceDB;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.FriendListFragment.fl_loading_progressbar;
import static com.zoffcc.applications.trifa.HelperConference.conference_identifier_short;
import static com.zoffcc.applications.trifa.HelperConference.delete_conference;
import static com.zoffcc.applications.trifa.HelperConference.delete_conference_all_messages;
import static com.zoffcc.applications.trifa.HelperConference.get_conference_title_from_confid;
import static com.zoffcc.applications.trifa.HelperConference.set_conference_inactive;
import static com.zoffcc.applications.trifa.HelperGeneric.update_savedata_file_wrapper;
import static com.zoffcc.applications.trifa.MainActivity.cache_confid_confnum;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_delete;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_offline_peer_count;
import static com.zoffcc.applications.trifa.MainActivity.tox_conference_peer_count;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_SELECTED;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONFERENCE_TYPE.TOX_CONFERENCE_TYPE_AV;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class ConferenceListHolder extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
{
    private static final String TAG = "trifa.ConferenceLstHldr";

    private ConferenceDB conference;
    private Context context;

    private TextView textView;
    private TextView statusText;
    private TextView unread_count;
    private de.hdodenhof.circleimageview.CircleImageView avatar;
    private ImageView imageView;
    private ImageView imageView2;
    private ImageView f_notification;
    private ViewGroup f_conf_container_parent;
    private TextView chatTimeView;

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

    public ConferenceListHolder(View itemView, Context c)
    {
        super(itemView);

        // Log.i(TAG, "FriendListHolder");

        this.context = c;

        f_conf_container_parent = (ViewGroup) itemView.findViewById(R.id.chat_list_row);
        chatTimeView = (TextView) itemView.findViewById(R.id.f_chat_time);

        textView = (TextView) itemView.findViewById(R.id.f_name);
        statusText = (TextView) itemView.findViewById(R.id.f_status_message);
        unread_count = (TextView) itemView.findViewById(R.id.f_unread_count);
        avatar = (de.hdodenhof.circleimageview.CircleImageView) itemView.findViewById(R.id.f_avatar_icon);
        imageView = (ImageView) itemView.findViewById(R.id.f_status_icon);
        imageView2 = (ImageView) itemView.findViewById(R.id.f_user_status_icon);
        f_notification = (ImageView) itemView.findViewById(R.id.f_notification);
    }

    public void bindFriendList(ConferenceDB fl)
    {
        if (fl == null)
        {
            textView.setText("*ERROR*");
            statusText.setText("fl == null");
            return;
        }

        // Log.i(TAG, "bindFriendList:" + fl.tox_conference_number);

        this.conference = fl;

        itemView.setOnClickListener(this);
        itemView.setOnLongClickListener(this);

        if (ChatMute.isMutedNow(fl.muted_until))
        {
            final Drawable d_notification = new IconicsDrawable(context).
                    icon(GoogleMaterial.Icon.gmd_notifications_off).
                    color(context.getResources().
                            getColor(R.color.icon_colors)).
                    alpha(FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED);
            f_notification.setImageDrawable(d_notification);
            f_notification.setOnClickListener(this);
        }
        else
        {
            final Drawable d_notification = new IconicsDrawable(context).
                    icon(GoogleMaterial.Icon.gmd_notifications_active).
                    color(context.getResources().
                            getColor(R.color.icon_colors)).
                    alpha(FL_NOTIFICATION_ICON_ALPHA_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_SELECTED);
            f_notification.setImageDrawable(d_notification);
            f_notification.setOnClickListener(this);
        }

        final Drawable conf_icon;
        if (fl.kind == TOX_CONFERENCE_TYPE_AV.value)
        {
            conf_icon = new IconicsDrawable(context).icon(GoogleMaterial.Icon.gmd_music_note).
                    color(context.getResources().getColor(R.color.tg_chat_preview)).sizeDp(28);
        }
        else
        {
            conf_icon = new IconicsDrawable(context).icon(GoogleMaterial.Icon.gmd_group).
                    color(context.getResources().getColor(R.color.tg_chat_preview)).sizeDp(28);
        }
        avatar.setImageDrawable(conf_icon);

        try
        {
            if (fl.conference_active)
            {
                long user_count = tox_conference_peer_count(fl.tox_conference_number);
                long offline_user_count = tox_conference_offline_peer_count(fl.tox_conference_number);

                if (user_count < 0)
                {
                    user_count = 0;
                }

                // KHANDAQ (docs/NAMES.md §6.1): plain text with a bold span, never through Html.fromHtml.
                final SpannableStringBuilder status = new SpannableStringBuilder();
                status.append("#").append(String.valueOf(fl.tox_conference_number)).append(" ")
                      .append(conference_identifier_short(fl.conference_identifier, true)).append(" ");
                final int bold_from = status.length();
                status.append("Users:").append(String.valueOf(user_count)).append("(")
                      .append(String.valueOf(offline_user_count)).append(")");
                status.setSpan(new StyleSpan(Typeface.BOLD), bold_from, status.length(),
                               Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                statusText.setText(status);
            }
            else
            {
                statusText.setText("#" + fl.tox_conference_number + " "
                                   //
                                   + conference_identifier_short(fl.conference_identifier, true)
                                   //
                );
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            statusText.setText("#" + fl.tox_conference_number);
        }

        if (fl.conference_active)
        {
            imageView.setImageResource(R.drawable.circle_green);
        }
        else
        {
            imageView.setImageResource(R.drawable.circle_red);
        }

        // use this field as "conference title"
        textView.setText(get_conference_title_from_confid(fl.conference_identifier));

        imageView2.setVisibility(View.INVISIBLE);

        // KHANDAQ (audit #24): use the short-TTL cache instead of a synchronous SQLCipher COUNT per row
        // bind (the COUNT re-ran during fling scrolling -> main-thread stutter / ANR on old devices).
        int new_messages_count = ChatListUiHelper.cached_conference_unread_count(fl.conference_identifier);
        ChatListUiHelper.bind_unread_badge(unread_count, new_messages_count);
        apply_telegram_chat_row(fl);
    }

    private void apply_telegram_chat_row(final ConferenceDB fl)
    {
        ChatListUiHelper.prepare_telegram_row(f_conf_container_parent, textView, statusText, chatTimeView,
                                              f_notification, imageView, imageView2, null, null);
        if (chatTimeView != null)
        {
            chatTimeView.setText("");
        }
        try
        {
            avatar.setBorderWidth(0);
        }
        catch (Exception ignored)
        {
        }
    }

    @Override
    public void onClick(View v)
    {
        Log.i(TAG, "onClick");
        try
        {
            if (v.equals(f_notification))
            {
                // KHANDAQ (sounds v2, 30.11): the switch mutes for good and unmutes, through ChatMuteStore (rule 11).
                if (!ChatMute.isMutedNow(this.conference.muted_until))
                {
                    this.conference.notification_silent = true;
                    this.conference.muted_until = ChatMute.FOREVER;
                    ChatMuteStore.set(ChatMuteStore.Kind.CONFERENCE, this.conference.conference_identifier,
                                      ChatMute.FOREVER);

                    final Drawable d_notification = new IconicsDrawable(context).
                            icon(GoogleMaterial.Icon.gmd_notifications_off).
                            color(context.getResources().
                                    getColor(R.color.icon_colors)).
                            alpha(FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED).sizeDp(
                            FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED);
                    f_notification.setImageDrawable(d_notification);
                }
                else
                {
                    this.conference.notification_silent = false;
                    this.conference.muted_until = 0L;
                    ChatMuteStore.set(ChatMuteStore.Kind.CONFERENCE, this.conference.conference_identifier, 0L);

                    final Drawable d_notification = new IconicsDrawable(context).
                            icon(GoogleMaterial.Icon.gmd_notifications_active).
                            color(context.getResources().
                                    getColor(R.color.icon_colors)).
                            alpha(FL_NOTIFICATION_ICON_ALPHA_SELECTED).sizeDp(FL_NOTIFICATION_ICON_SIZE_DP_SELECTED);
                    f_notification.setImageDrawable(d_notification);
                }
            }
            else
            {
                // KHANDAQ: don't flash the "Please wait ..." card on the list when opening a conference.
                open_conference(v.getContext(), this.conference);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "onClick:EE:" + e.getMessage());
        }
    }

    /** KHANDAQ (redesign): opens an audio conference or a text one; the old list and Air share it. */
    static void open_conference(final Context c, final ConferenceDB conference)
    {
        final Intent intent = new Intent(c, conference.kind == TOX_CONFERENCE_TYPE_AV.value
                                            ? ConferenceAudioActivity.class : ConferenceMessageListActivity.class);
        intent.putExtra("conf_id", conference.conference_identifier);
        c.startActivity(intent);
    }

    @Override
    public boolean onLongClick(final View v)
    {
        Log.i(TAG, "onLongClick");
        return show_row_menu(v, this.conference);
    }

    /** KHANDAQ (redesign): the row's action menu, anchored to {@code v}; the old list and Air share it. */
    static boolean show_row_menu(final View v, final ConferenceDB f2)
    {
        if (f2 == null)
        {
            return false;
        }

        PopupMenu menu = new PopupMenu(v.getContext(), v);
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener()
        {
            @Override
            public boolean onMenuItemClick(MenuItem item)
            {
                int id = item.getItemId();
                switch (id)
                {
                    case R.id.item_info:
                        // show conference info page -----------------
                        Intent intent = new Intent(v.getContext(), ConferenceInfoActivity.class);
                        intent.putExtra("conf_id", f2.conference_identifier);
                        v.getContext().startActivity(intent);
                        // show conference info page -----------------
                        break;
                    case R.id.item_leave:
                        // leave conference -----------------
                        show_confirm_conference_leave_dialog(v, f2);
                        // leave conference -----------------
                        break;
                    case R.id.item_toggle_favorite:
                        ChatFavoritesHelper.toggleFavoriteConference(v.getContext(), f2);
                        FriendListHolder.notifyFavoriteChanged(v);
                        break;
                    case R.id.item_toggle_pin:
                        // KHANDAQ (wave 1, 30.11.2026): to the top of the list or back to its place.
                        ChatPins.toggleFromMenu(v, ChatFavoritesHelper.conferenceKey(f2.conference_identifier));
                        break;
                    case R.id.item_dummy01:
                        break;
                    case R.id.item_delete:
                        // delete conference -----------------
                        show_confirm_conference_del_dialog(v, f2);
                        // delete conference -----------------
                        break;
                }
                return true;
            }
        });
        menu.inflate(R.menu.menu_conferencelist_item);

        try
        {
            if ((f2.tox_conference_number == -1) || (!f2.conference_active))
            {
                menu.getMenu().findItem(R.id.item_leave).setVisible(false);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        final MenuItem favoriteItem = menu.getMenu().findItem(R.id.item_toggle_favorite);
        if (favoriteItem != null)
        {
            final boolean isFavorite = ChatFavoritesHelper.isFavorite(v.getContext(),
                    ChatFavoritesHelper.conferenceKey(f2.conference_identifier));
            favoriteItem.setTitle(isFavorite ? R.string.chat_filter_remove_favorite : R.string.chat_filter_add_favorite);
        }
        ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin), v.getContext(),
                              ChatFavoritesHelper.conferenceKey(f2.conference_identifier));

        // KHANDAQ (sounds v2, 30.11): Mute notifications, a block of its own (ChatMuteMenu, docs/SOUNDS.md rule 11).
        ChatMuteMenu.add(v.getContext(), menu.getMenu(),
                new ChatMuteMenu.Chat(ChatMuteStore.Kind.CONFERENCE, f2.conference_identifier, f2.muted_until,
                                      f2.chat_sound), null);
        menu.show();

        return true;

    }

    static void show_confirm_conference_leave_dialog(final View view, final ConferenceDB f2)
    {
        AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(view.getContext());
        builder.setTitle("Leave Conference?");
        builder.setMessage("Do you want to leave this Conference?");

        builder.setNegativeButton("Cancel", null);
        builder.setPositiveButton("Yes", new DialogInterface.OnClickListener()
        {
            @Override
            public void onClick(DialogInterface dialog, int which)
            {
                if ((f2.tox_conference_number > -1) && (f2.conference_active))
                {
                    tox_conference_delete(f2.tox_conference_number);
                    cache_confid_confnum.clear();
                    HelperGeneric.update_savedata_file_wrapper_async(); // KHANDAQ (ANR): conference already deleted in live tox; persist off-thread
                }

                set_conference_inactive(f2.conference_identifier);

                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            try
                            {
                                if (MainActivity.friend_list_fragment != null)
                                {
                                    // reload friendlist
                                    // TODO: only remove 1 item, don't clear all!! this can crash
                                    MainActivity.friend_list_fragment.add_all_friends_clear(0);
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
                            Log.i(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                        }
                    }
                };

                // TODO: use own handler
                if (main_handler_s != null)
                {
                    main_handler_s.post(myRunnable);
                }
            }
        });

        AlertDialog dialog = builder.create();
        // KHANDAQ (task 16, X-8): this cannot be taken back: the action in danger, the way out in the second ink.
        AirUi.showDialog(view.getContext(), dialog, true);
    }

    static void show_confirm_conference_del_dialog(final View view, final ConferenceDB f2)
    {
        AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(view.getContext());
        builder.setTitle("Delete Conference?");
        builder.setMessage("Do you want to delete this Conference including all Messages?");

        builder.setNegativeButton("Cancel", null);
        builder.setPositiveButton("Yes", new DialogInterface.OnClickListener()
        {
            @Override
            public void onClick(DialogInterface dialog, int which)
            {
                if ((f2.tox_conference_number > -1) && (f2.conference_active))
                {
                    tox_conference_delete(f2.tox_conference_number);
                    cache_confid_confnum.clear();
                    HelperGeneric.update_savedata_file_wrapper_async(); // KHANDAQ (ANR): conference already deleted in live tox; persist off-thread
                }

                Log.i(TAG, "onMenuItemClick:info:33");
                delete_conference_all_messages(f2.conference_identifier);
                delete_conference(f2.conference_identifier);
                Log.i(TAG, "onMenuItemClick:info:34");

                set_conference_inactive(f2.conference_identifier);

                Runnable myRunnable2 = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        try
                        {
                            try
                            {
                                if (MainActivity.friend_list_fragment != null)
                                {
                                    // reload friendlist
                                    // TODO: only remove 1 item, don't clear all!! this can crash
                                    MainActivity.friend_list_fragment.add_all_friends_clear(0);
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
                            Log.i(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                        }
                    }
                };

                // TODO: use own handler
                if (main_handler_s != null)
                {
                    main_handler_s.post(myRunnable2);
                }
            }
        });

        AlertDialog dialog = builder.create();
        // KHANDAQ (task 16, X-8): this cannot be taken back: the action in danger, the way out in the second ink.
        AirUi.showDialog(view.getContext(), dialog, true);
    }
}
