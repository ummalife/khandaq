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
import android.util.Log;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.GroupDB;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.PopupMenu;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

import static com.zoffcc.applications.trifa.FriendListFragment.fl_loading_progressbar;
import static com.zoffcc.applications.trifa.HelperFriend.delete_friend_all_files;
import static com.zoffcc.applications.trifa.HelperGeneric.update_savedata_file_wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.delete_group;
import static com.zoffcc.applications.trifa.HelperGroup.delete_group_all_messages;
import static com.zoffcc.applications.trifa.HelperGroup.format_group_list_status_subtitle;
import static com.zoffcc.applications.trifa.HelperGroup.is_group_we_left;
import static com.zoffcc.applications.trifa.HelperGroup.set_group_group_we_left;
import static com.zoffcc.applications.trifa.HelperGroup.set_group_inactive;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.PREF__dark_mode_pref;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.group_message_list_activity;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_disconnect;
import static com.zoffcc.applications.trifa.HelperGroup.get_effective_group_title;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_is_connected;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_ALPHA_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_NOT_SELECTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FL_NOTIFICATION_ICON_SIZE_DP_SELECTED;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class GroupListHolder extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
{
    private static final String TAG = "trifa.GroupLstHldr";

    private GroupDB group;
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

    public GroupListHolder(View itemView, Context c)
    {
        super(itemView);

        // HelperGeneric.logI(TAG, "FriendListHolder");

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

    public void bindFriendList(GroupDB fl)
    {
        if (fl == null)
        {
            textView.setText("*ERROR*");
            statusText.setText("fl == null");
            return;
        }

        // HelperGeneric.logI(TAG, "bindFriendList:" + fl.tox_conference_number);

        this.group = fl;

        long group_number = tox_group_by_groupid__wrapper(fl.group_identifier);

        itemView.setOnClickListener(this);
        itemView.setOnLongClickListener(this);

        // KHANDAQ (#22): these icon-font drawables were rebuilt from scratch on every row bind (3 per
        // row) — expensive on older phones while scrolling. There are only 4 distinct variants, so
        // build each once and reuse it.
        f_notification.setImageDrawable(cachedNotificationIcon(context, ChatMute.isMutedNow(fl.muted_until)));
        f_notification.setOnClickListener(this);

        // KHANDAQ (Figma): letter-avatar on a hash-colored disc (like contact rows / iOS), instead of
        // the old grey shield/globe placeholder icon.
        ChatBubbleUiHelper.fill_friend_list_avatar(context, fl.group_identifier,
                get_effective_group_title(group_number, fl.group_identifier), avatar);

        try
        {
            statusText.setText(format_group_list_status_subtitle(context, fl.group_identifier));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            statusText.setText("#" + fl.tox_group_number);
        }

        try
        {
            if (is_group_we_left(fl.group_identifier))
            {
                imageView.setImageResource(R.drawable.circle_pink);
            }
            else
            {
                if (fl.group_active)
                {
                    // KHANDAQ (#22): reuse group_number resolved above instead of a second JNI lookup per row.
                    if (tox_group_is_connected(group_number) == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value)
                    {
                        imageView.setImageResource(R.drawable.circle_green);
                    }
                    else
                    {
                        imageView.setImageResource(R.drawable.circle_orange);
                    }
                }
                else
                {
                    imageView.setImageResource(R.drawable.circle_red);
                }
            }
        }
        catch(Exception ignored)
        {
        }

        String group_title = get_effective_group_title(group_number, fl.group_identifier);
        textView.setText(group_title);

        imageView2.setVisibility(View.INVISIBLE);

        // KHANDAQ (#22): short-TTL cached so this DB COUNT isn't re-run for every row on every scroll.
        final int new_messages_count = ChatListUiHelper.cached_group_unread_count(fl.group_identifier);
        ChatListUiHelper.bind_unread_badge(unread_count, new_messages_count);
        apply_telegram_chat_row(fl);
    }

    // KHANDAQ (#22): the 4 distinct row icons, built once and reused across all rows/binds. Uses the
    // application context so the cached drawables don't hold an activity. Same baked-in size/alpha for
    // every row, so sharing one instance is safe (they are only displayed, never mutated per-view).
    private static Drawable s_notification_silent_icon = null;
    private static Drawable s_notification_active_icon = null;
    private static Drawable s_group_public_icon = null;
    private static Drawable s_group_private_icon = null;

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

    private static Drawable cachedGroupIcon(final Context context, final boolean isPublic)
    {
        final Context app = context.getApplicationContext();
        if (isPublic)
        {
            if (s_group_public_icon == null)
            {
                s_group_public_icon = new IconicsDrawable(app).icon(GoogleMaterial.Icon.gmd_public).
                        color(app.getResources().getColor(R.color.tg_chat_preview)).sizeDp(28);
            }
            return s_group_public_icon;
        }
        if (s_group_private_icon == null)
        {
            s_group_private_icon = new IconicsDrawable(app).icon(GoogleMaterial.Icon.gmd_security).
                    color(app.getResources().getColor(R.color.tg_chat_preview)).sizeDp(28);
        }
        return s_group_private_icon;
    }

    private void apply_telegram_chat_row(final GroupDB fl)
    {
        ChatListUiHelper.prepare_telegram_row(f_conf_container_parent, textView, statusText, chatTimeView,
                                              f_notification, imageView, imageView2, null, null);
        statusText.setText(ChatListUiHelper.group_last_message_preview(context, fl.group_identifier));
        ChatListUiHelper.bind_preview_text_color(statusText,
                ChatDraftHelper.has_group_draft(fl.group_identifier));
        if (chatTimeView != null)
        {
            chatTimeView.setText(ChatListUiHelper.format_chat_list_time(context,
                    ChatListUiHelper.group_last_message_timestamp_ms(fl.group_identifier)));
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
        HelperGeneric.logI(TAG, "onClick");
        try
        {
            if (v.equals(f_notification))
            {
                // KHANDAQ (sounds v2, 30.11): the switch mutes for good and unmutes, through ChatMuteStore, which
                // keeps Khandaq Community's choice and the wake sets too (rule 11).
                if (!ChatMute.isMutedNow(this.group.muted_until))
                {
                    this.group.notification_silent = true;
                    this.group.muted_until = ChatMute.FOREVER;
                    ChatMuteStore.set(ChatMuteStore.Kind.GROUP, this.group.group_identifier, ChatMute.FOREVER);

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
                    this.group.notification_silent = false;
                    this.group.muted_until = 0L;
                    ChatMuteStore.set(ChatMuteStore.Kind.GROUP, this.group.group_identifier, 0L);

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
                // KHANDAQ: don't flash the "Please wait ..." card on the list when opening a group.
                // Public and private groups open the same screen.
                open_group_chat(v.getContext(), this.group.group_identifier);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "onClick:EE:" + e.getMessage());
        }
    }

    /** KHANDAQ (redesign): opens a group's conversation; the old list and Air share it. */
    static void open_group_chat(final Context c, final String group_identifier)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, T4): a group with topics opens on its list of them, unless
        // Show as messages is on for it here.
        if (ForumTopicScreens.opensOnList(c, group_identifier, null))
        {
            ForumTopicScreens.openList(c, group_identifier);
            return;
        }
        final Intent intent = new Intent(c, GroupMessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("group_id", group_identifier);
        c.startActivity(intent);
    }

    @Override
    public boolean onLongClick(final View v)
    {
        HelperGeneric.logI(TAG, "onLongClick");
        return show_row_menu(v, this.group);
    }

    /** The row's menu of the old list, without Select. */
    static boolean show_row_menu(final View v, final GroupDB f2)
    {
        return show_row_menu(v, f2, null);
    }

    /**
     * KHANDAQ (redesign): the row's action menu, anchored to {@code v}; the old list and Air share it.
     * KHANDAQ (X-1, 12.12.2026): its items are AirRowMenu's (docs/MESSAGE-MENU.md 5.1) for a group or Khandaq
     * Community, by what toxcore and the profile say of it, read first off the main thread: whether we are still in it,
     * whether our role may change its name, whether it shares its key; {@code select} starts choosing chats with this
     * one, none hides Select.
     */
    static boolean show_row_menu(final View v, final GroupDB f2, @Nullable final Runnable select)
    {
        if (f2 == null)
        {
            return false;
        }
        AirRowActions.readGroup(f2.group_identifier, facts -> {
            if (v.isAttachedToWindow())
            {
                show_row_menu_now(v, f2, select, facts);
            }
        });
        return true;
    }

    private static void show_row_menu_now(final View v, final GroupDB f2, @Nullable final Runnable select,
                                          final AirRowActions.GroupFacts known)
    {
        final Context context = v.getContext();
        final String chatKey = ChatFavoritesHelper.groupKey(f2.group_identifier);
        final AirRowMenu.Facts facts = AirRowMenu.Facts.group(KhandaqCommunity.isCommunity(f2.group_identifier),
                                                              ChatPins.isPinned(ChatPins.prefs(context), chatKey),
                                                              ChatFavoritesHelper.isFavorite(context, chatKey),
                                                              known.joined, known.renames, known.sharesKey);
        final List<AirRowMenu.Item> items = AirRowActions.items(facts, select != null);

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
                        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): a group with topics has no one
                        // conversation to open under its dossier, whose feed would read every place: its dossier
                        // alone, which reads nothing.
                        if (ForumTopicPlaces.knowsTopicsOf(f2.group_identifier))
                        {
                            AirGroupDossierActivity.openAlone(v.getContext(), f2.group_identifier);
                            break;
                        }
                        // KHANDAQ (task 19A, APP-09): as a contact's, Information of a group opens its conversation
                        // with the group dossier over it; the old info screen is the dossier's "Group settings".
                        Intent intent = new Intent(v.getContext(), GroupMessageListActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        intent.putExtra("group_id", f2.group_identifier);
                        intent.putExtra(MessageListActivity.EXTRA_OPEN_DOSSIER, true);
                        v.getContext().startActivity(intent);
                        break;
                    case R.id.item_wallpaper:
                    {
                        // KHANDAQ (X-1): the group's own wallpaper, titled with its name, as the dossier opens it.
                        final String wallpaper = AirWallpapers.groupChat(f2.group_identifier);
                        if (wallpaper != null)
                        {
                            v.getContext().startActivity(AirWallpaperActivity.forChat(v.getContext(), wallpaper,
                                                                                      group_title_for_dialog(f2)));
                        }
                        break;
                    }
                    case R.id.item_select:
                        if (select != null)
                        {
                            select.run();
                        }
                        break;
                    case R.id.item_copy_group_id:
                        AirRowActions.copyGroupId(v.getContext(), f2.group_identifier);
                        break;
                    case R.id.item_rename:
                        AirRowActions.renameGroup(AirSheet.activityOf(v.getContext()), f2.group_identifier);
                        break;
                    case R.id.item_leave:
                        // leave group -----------------
                        show_confirm_group_leave_dialog(v, f2);
                        // leave group -----------------
                        break;
                    case R.id.item_toggle_favorite:
                        ChatFavoritesHelper.toggleFavoriteGroup(v.getContext(), f2);
                        FriendListHolder.notifyFavoriteChanged(v);
                        break;
                    case R.id.item_toggle_pin:
                        // KHANDAQ (wave 1, 30.11.2026): to the top of the list or back to its place.
                        ChatPins.toggleFromMenu(v, ChatFavoritesHelper.groupKey(f2.group_identifier));
                        break;
                    case R.id.item_dummy01:
                        break;
                    case R.id.item_delete:
                        // delete group -----------------
                        show_confirm_group_del_dialog(v, f2);
                        // delete group -----------------
                        break;
                }
                return true;
            }
        });
        menu.inflate(R.menu.menu_grouplist_item);

        final MenuItem favoriteItem = menu.getMenu().findItem(R.id.item_toggle_favorite);
        if (favoriteItem != null)
        {
            final boolean isFavorite = ChatFavoritesHelper.isFavorite(v.getContext(),
                    ChatFavoritesHelper.groupKey(f2.group_identifier));
            favoriteItem.setTitle(isFavorite ? R.string.chat_filter_remove_favorite : R.string.chat_filter_add_favorite);
        }
        // KHANDAQ (wave 1): none for Khandaq Community, which the product pins (ChatPins.offersPin).
        ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin), v.getContext(),
                              ChatFavoritesHelper.groupKey(f2.group_identifier));
        // KHANDAQ (X-1): the items of this kind of row, in their one order (AirRowMenu), what cannot be taken back last.
        AirRowActions.show(context, menu.getMenu(), items);

        // KHANDAQ (sounds v2, 30.11): Mute notifications, a block of its own (ChatMuteMenu, docs/SOUNDS.md rule 11), in
        // the group of the items around it (X-1); none for a group we left.
        if (items.contains(AirRowMenu.Item.MUTE))
        {
            ChatMuteMenu.add(v.getContext(), menu.getMenu(),
                    new ChatMuteMenu.Chat(ChatMuteStore.Kind.GROUP, f2.group_identifier, f2.muted_until,
                                          f2.chat_sound), null, R.id.row_menu_main);
        }
        menu.show();
    }

    static void show_confirm_group_leave_dialog(final View view, final GroupDB f2)
    {
        // KHANDAQ (redesign, E13 and E21): the list's Leave asked in English, "Leave Group?" with Yes; it
        // names the group and says what leaving means, in the app's language, as iOS does, and asks from
        // below with the verb on the button.
        ask_leave(view.getContext(), f2.group_identifier, group_title_for_dialog(f2),
                  f2.privacy_state == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value, null);
    }

    /**
     * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): Leave the group asks once, from below: "Leave %1?", what
     * leaving means for a group open to anyone with its key or for one by invitation only, then Leave and keep the
     * history and Leave and delete the history in the danger colour, and Cancel. Kept, the group stays in the list as
     * one we left (rule 2); deleted, it goes from this device as Delete takes it (rule 3). {@code after} runs once the
     * group is left, either way.
     */
    static void ask_leave(final Context context, final String group_identifier, final String title,
                          final boolean invite_only, @Nullable final Runnable after)
    {
        // KHANDAQ (GRP-19): the question and what each answer does are the leave cases' (GroupLeaveSteps).
        final GroupLeaveSteps.Ask ask = GroupLeaveSteps.Ask.LEAVE;
        final AirSheet sheet = AirSheet.create(context, context.getString(GroupLeaveSteps.title(ask),
                                                                          NameRules.isolate(title)),
                                               context.getString(GroupLeaveSteps.message(ask, invite_only)));
        if (sheet == null)
        {
            return;
        }
        for (final GroupLeaveSteps.Choice answer : GroupLeaveSteps.answers(ask))
        {
            if (answer == GroupLeaveSteps.Choice.CANCEL)
            {
                sheet.cancel(null);
                continue;
            }
            final GroupLeaveSteps.Step step = GroupLeaveSteps.step(GroupLeaveSteps.State.listed(false),
                                                                   GroupLeaveSteps.Event.LEAVE, answer);
            sheet.verbThen(context.getString(GroupLeaveSteps.answer(ask, answer)), true, () -> {
                take_leave_step(group_identifier, step);
                if (after != null)
                {
                    after.run();
                }
            });
        }
        sheet.show();
    }

    /** KHANDAQ (GRP-19, section 8): what a step of GroupLeaveSteps does here: leave the group, then delete it. */
    static void take_leave_step(final String group_identifier, final GroupLeaveSteps.Step step)
    {
        // KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rules 2 and 3): its files stop first, while its members can
        // still hear us: once the group is left, the app finds it no more (GroupPendingLeaves). Deleted right after
        // (3), the group goes without its files looked at again.
        if (step.leaves)
        {
            HelperMessageDelete.stopFilesOfLeftGroup(group_identifier);
            leave_group(group_identifier);
        }
        if (step.deletes)
        {
            delete_group_by_id(group_identifier, step.leaves);
        }
    }

    /**
     * KHANDAQ (X-3, section 8, rules 3 and 5): the group goes from this device, left first while we are in it.
     * {@code files_stopped}: its files stopped as it was left right before (rule 3, take_leave_step).
     */
    static void delete_group_by_id(final String group_identifier, final boolean files_stopped)
    {
        if (group_identifier == null)
        {
            return;
        }
        final GroupDB row = new GroupDB();
        row.group_identifier = group_identifier;
        delete_group_now(row, files_stopped);
    }

    /**
     * Leaves the group in toxcore, marks it left and inactive here, closes its conversation if it is open
     * and reloads the list. The history stays until the group is deleted.
     */
    static void leave_group(final String group_identifier)
    {
        // KHANDAQ (inbox #137): the setting heard for the group, the join and its attempt go with it.
        NewMemberHistoryClient.onLeft(group_identifier);
        // KHANDAQ (inbox #123): and the place it was left at (DESIGN-resume-position.md section 5).
        ChatResumeStore.chatGone(MessagePins.groupKey(group_identifier));
        // KHANDAQ (task 16, stage 3, part 2): and the group's own wallpaper (design/DESIGN.md "Chat backgrounds").
        ProfileAppearance.chatGone(group_identifier);
        if (group_identifier != null)
        {
            // KHANDAQ (0.2.57, SPEC-community item 3): a person who leaves Khandaq Community is never put back. Marked
            // first: an auto-join under way sees it at its next step, or once it is done, and leaves again.
            CommunityAutoJoin.noteGroupLeft(group_identifier);
            final long group_num = tox_group_by_groupid__wrapper(group_identifier);
            if (group_num >= 0)
            {
                HelperGroup.leave_group_with_notice(group_num, "left");
            }
            GroupInviteAcceptPolicy.forget(group_identifier);
            // KHANDAQ (parity GRP-05, GRP-10): a group left is not asked again, and nothing of its invitation is kept.
            GroupRefusals.left(group_identifier);
            // KHANDAQ (ANR): persisted off-thread. A leave that waits for its notice (F11) keeps the group in toxcore
            // until then, and run_pending_group_leaves saves the profile again without it.
            HelperGeneric.update_savedata_file_wrapper_async();
            set_group_group_we_left(group_identifier);
            set_group_inactive(group_identifier);
            try
            {
                // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): a group that removed or banned us keeps
                // its conversation open, its field saying why.
                if (group_message_list_activity != null
                    && group_message_list_activity.get_current_group_id().equalsIgnoreCase(
                            group_identifier)
                    && GroupModeration.line(group_identifier) == null)
                {
                    group_message_list_activity.finish();
                }
            }
            catch (Exception ignored)
            {
            }
        }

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
                    HelperGeneric.logI(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable2);
        }
    }

    /** The group as its row names it, or the first characters of its ID when it has no name yet. */
    static String group_title_for_dialog(final GroupDB group)
    {
        String title = null;
        if (group.group_identifier != null)
        {
            title = HelperGroup.get_effective_group_title(tox_group_by_groupid__wrapper(group.group_identifier),
                                                          group.group_identifier);
        }
        if (title == null || title.trim().isEmpty())
        {
            title = HelperGroup.group_display_text(group.name); // docs/NAMES.md §8
        }
        if ((title == null || title.trim().isEmpty()) && group.group_identifier != null)
        {
            title = group.group_identifier.substring(0, Math.min(8, group.group_identifier.length()));
        }
        return title == null ? "" : title;
    }

    static void show_confirm_group_del_dialog(final View view, final GroupDB f2)
    {
        // KHANDAQ (redesign, E21): asked from below, named, with what deleting does and the verb on the button.
        final Context context = view.getContext();
        AirQuestion.ask(context, context.getString(R.string.air_group_delete_title_format, NameRules.isolate(group_title_for_dialog(f2))),
                        context.getString(R.string.air_group_delete_message), context.getString(R.string.layout___delete),
                        true, () -> delete_group_now(f2));
    }

    /**
     * Leaves the group in toxcore and deletes it with its messages and files from this device. {@code files_stopped}:
     * its files stopped as it was left right before (rule 3, take_leave_step), and are not looked at again.
     */
    static void delete_group_now(final GroupDB f2, final boolean files_stopped)
    {
        if (f2.group_identifier != null)
        {
            // KHANDAQ (0.2.57, SPEC-community item 3): deleting Khandaq Community leaves it for good, as Leave does;
            // marked first, as Leave marks it. Its notification switch goes with its row (review).
            CommunityAutoJoin.noteGroupDeleted(f2.group_identifier);
            // KHANDAQ (MED-16, MED-18, docs/GROUP-SETTINGS.md section 8 rule 5): its files stop first, while its
            // members can still hear it: once the group is left, the app finds it no more (GroupPendingLeaves).
            if (!files_stopped)
            {
                HelperMessageDelete.stopFilesOfDeletedGroup(f2.group_identifier);
            }
            final long group_num = tox_group_by_groupid__wrapper(f2.group_identifier);
            HelperGroup.leave_group_with_notice(group_num, "bye");
            GroupInviteAcceptPolicy.forget(f2.group_identifier);
            GroupRefusals.left(f2.group_identifier);
            // KHANDAQ (ANR): persisted off-thread; a leave that waits for its notice saves again when done (F11).
            HelperGeneric.update_savedata_file_wrapper_async();
        }

        HelperGeneric.logI(TAG, "onMenuItemClick:info:33");
        // KHANDAQ (16.12.2026): its files go first, on the thread that then deletes its messages.
        delete_group_all_messages(f2.group_identifier);
        delete_group(f2.group_identifier);
        HelperGeneric.logI(TAG, "onMenuItemClick:info:34");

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
                            MainActivity.friend_list_fragment.remove_group_from_list(f2.group_identifier);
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
                    HelperGeneric.logI(TAG, "onMenuItemClick:8:EE:" + e.getMessage());
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable2);
        }
    }

    /** Delete of the group alone (rule 5): its files stop here first. */
    static void delete_group_now(final GroupDB f2)
    {
        delete_group_now(f2, false);
    }

}
