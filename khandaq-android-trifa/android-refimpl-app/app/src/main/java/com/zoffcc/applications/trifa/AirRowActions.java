package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.InputFilter;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * KHANDAQ (X-1, CNT-07, 12.12.2026): what the menu of a row of the chat list does beyond what the rows did before
 * (docs/MESSAGE-MENU.md 5.1), and what deleting the chats chosen in the list does: the items AirRowMenu names shown in
 * the row's XML menu, the destructive ones in the danger colour; the facts of a group and the groups of Invite to group
 * read off the main thread; Invite to group as the desktop's submenu; Copy Group ID; Rename of a group; Delete of a
 * conversation, the contact staying, as iOS and the desktop delete a chat; Delete of Saved Messages, every note.
 */
final class AirRowActions
{
    private static final String TAG = "trifa.AirRowActions";
    private static final Object WORKER_LOCK = new Object();
    private static Handler worker = null;
    /** The submenu of Invite to group: To new group, then a separator, then the groups (the desktop's). */
    private static final int INVITE_NEW_GROUP = 1;
    private static final int INVITE_GROUPS = 2;

    private AirRowActions()
    {
    }

    private static Handler main()
    {
        return new Handler(Looper.getMainLooper());
    }

    static Handler worker()
    {
        synchronized (WORKER_LOCK)
        {
            if (worker == null)
            {
                final HandlerThread thread = new HandlerThread("air-row", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            return worker;
        }
    }

    // ---- the menu ----

    /** The item of the row's XML menu for an item of AirRowMenu; 0 for Mute notifications, which ChatMuteMenu adds. */
    static int menuId(final AirRowMenu.Item item)
    {
        switch (item)
        {
            case PIN:
            case UNPIN:
                return R.id.item_toggle_pin;
            case FAVORITE:
            case UNFAVORITE:
                return R.id.item_toggle_favorite;
            case WALLPAPER:
                return R.id.item_wallpaper;
            case INFO:
                return R.id.item_info;
            case SELECT:
                return R.id.item_select;
            case INVITE_TO_GROUP:
                return R.id.item_invite_to_group;
            case COPY_GROUP_ID:
                return R.id.item_copy_group_id;
            case RENAME:
                return R.id.item_rename;
            case LEAVE_GROUP:
                return R.id.item_leave;
            case DELETE:
                return R.id.item_delete;
            case REMOVE_CONTACT:
                return R.id.item_remove_contact;
            case MUTE:
            default:
                return 0;
        }
    }

    /**
     * The items of AirRowMenu a row shows, as {@code facts} says: Select only where the list can choose
     * ({@code selects}).
     */
    static List<AirRowMenu.Item> items(final AirRowMenu.Facts facts, final boolean selects)
    {
        final List<AirRowMenu.Item> items = new ArrayList<>(AirRowMenu.items(facts));
        if (!selects)
        {
            items.remove(AirRowMenu.Item.SELECT);
        }
        return items;
    }

    /**
     * Shows the items of the row's XML menu that {@code items} names and hides the others AirRowMenu knows; what cannot
     * be taken back is drawn in the danger colour, and PopupMenu draws its separator, the line between two groups.
     */
    static void show(final Context context, final Menu menu, final List<AirRowMenu.Item> items)
    {
        final Set<Integer> shown = new HashSet<>();
        for (final AirRowMenu.Item item : items)
        {
            shown.add(menuId(item));
        }
        for (final AirRowMenu.Item item : EnumSet.allOf(AirRowMenu.Item.class))
        {
            final int id = menuId(item);
            final MenuItem found = id == 0 ? null : menu.findItem(id);
            if (found == null)
            {
                continue;
            }
            found.setVisible(shown.contains(id));
            if (item.destructive() && shown.contains(id))
            {
                found.setTitle(danger(context, found.getTitle()));
            }
        }
        androidx.core.view.MenuCompat.setGroupDividerEnabled(menu, true);
    }

    /** A title in the danger colour, for an item that cannot be taken back. */
    static CharSequence danger(final Context context, final CharSequence title)
    {
        final String text = title == null ? "" : title.toString();
        final SpannableString styled = new SpannableString(text);
        styled.setSpan(new ForegroundColorSpan(AirUi.color(context, R.color.kq_danger)), 0, text.length(),
                       Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    // ---- a group's facts ----

    /** What the menu of a group's row needs of toxcore and the database. */
    static final class GroupFacts
    {
        final boolean joined;
        final boolean renames;
        final boolean sharesKey;

        GroupFacts(final boolean joined, final boolean renames, final boolean sharesKey)
        {
            this.joined = joined;
            this.renames = renames;
            this.sharesKey = sharesKey;
        }
    }

    /** Reads the group's facts off the main thread and hands them to {@code then} on the main thread. */
    static void readGroup(final String groupId, final Consumer<GroupFacts> then)
    {
        worker().post(() -> {
            final GroupFacts facts = groupFacts(groupId);
            main().post(() -> then.accept(facts));
        });
    }

    /**
     * Joined: the profile has not marked the group left. Renames: in toxcore, and our role may change its name, as the
     * group settings decide it (AirGroupSettingsModel.canEditTopic). Shares its key: open to anyone with it, as the
     * dossier shows the key (AirGroupModel.showsKey). toxcore and the database, so never on the main thread.
     */
    static GroupFacts groupFacts(final String groupId)
    {
        final GroupDB row = storedGroup(groupId);
        final boolean joined = row == null || !row.group_we_left;
        boolean renames = false;
        int toxPrivacy = AirGroupModel.PRIVACY_UNKNOWN;
        boolean connected = false;
        boolean inTox = false;
        boolean synced = false;
        try
        {
            final long num = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (num >= 0)
            {
                inTox = true;
                // KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): no key to copy before the group synced.
                synced = HelperGroup.group_synced(num);
                final int role = MainActivity.tox_group_self_get_role(num);
                int lock = -1;
                if (HelperGroup.is_tox_group_extended_state_jni_supported())
                {
                    lock = HelperGroup.tox_group_get_topic_lock__wrapper(num);
                }
                renames = AirGroupSettingsModel.canEditTopic(AirGroupModel.isKnownRole(role) ? role : -1, lock);
                toxPrivacy = MainActivity.tox_group_get_privacy_state(num);
                connected = MainActivity.tox_group_is_connected(num)
                            == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "groupFacts:EE:" + e.getMessage());
        }
        // KHANDAQ (GRP-05, section 6, rule 6): nor while toxcore does not hold the group (the first seconds after a
        // start), whose stored privacy may be the public an older version stored at a join by its ID.
        final boolean unsynced = AirGroupModel.privacyUnknownHere(inTox, synced, !joined);
        final int privacy = AirGroupModel.privacyToShow(toxPrivacy, connected,
                                                        row != null ? row.privacy_state : AirGroupModel.PRIVACY_UNKNOWN,
                                                        unsynced);
        return new GroupFacts(joined, joined && renames, joined && AirGroupModel.showsKey(privacy));
    }

    @Nullable
    private static GroupDB storedGroup(final String groupId)
    {
        if (groupId == null || TrifaToxService.orma == null)
        {
            return null;
        }
        try
        {
            final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB()
                                                           .group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                                                           .toList();
            return rows == null || rows.isEmpty() ? null : rows.get(0);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "storedGroup:EE:" + e.getMessage());
            return null;
        }
    }

    // ---- Invite to group ----

    /** A group of the submenu: its name as the list says it, and whether the contact is in it already. */
    static final class InviteGroup
    {
        final String groupId;
        final String title;
        final boolean member;

        InviteGroup(final String groupId, final String title, final boolean member)
        {
            this.groupId = groupId;
            this.title = title;
            this.member = member;
        }
    }

    /** Reads the groups of Invite to group off the main thread and hands them to {@code then} on the main thread. */
    static void readInviteGroups(final String friendKey, final Consumer<List<InviteGroup>> then)
    {
        worker().post(() -> {
            final List<InviteGroup> groups = inviteGroups(friendKey);
            main().post(() -> then.accept(groups));
        });
    }

    /**
     * The groups we are in, by name, each with whether the contact is in it already (GroupInviteMembers, as the
     * dossier's Invite shows it). toxcore and the database, so never on the main thread.
     */
    static List<InviteGroup> inviteGroups(final String friendKey)
    {
        final List<InviteGroup> out = new ArrayList<>();
        if (TextUtils.isEmpty(friendKey) || TrifaToxService.orma == null)
        {
            return out;
        }
        final String contact = friendKey.toUpperCase(Locale.ROOT);
        try
        {
            final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_we_leftEq(false).toList();
            if (rows == null)
            {
                return out;
            }
            for (final GroupDB row : rows)
            {
                if (TextUtils.isEmpty(row.group_identifier)
                    || HelperGroup.is_removed_legacy_public_community_group(row.group_identifier))
                {
                    continue;
                }
                final boolean member = GroupInviteMembers.contactsInGroup(row.group_identifier).contains(contact);
                out.add(new InviteGroup(row.group_identifier, GroupListHolder.group_title_for_dialog(row), member));
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "inviteGroups:EE:" + e.getMessage());
        }
        Collections.sort(out, (a, b) -> a.title.compareToIgnoreCase(b.title));
        return out;
    }

    /**
     * The submenu of Invite to group, the desktop's: To new group (a new group with the contact chosen in it), then each
     * group; one the contact is in already is shown and cannot be chosen. The invitation goes as the dossier's Invite
     * does, offline too (HelperGroup.invite_friend_to_group, which says how it went).
     */
    static void fillInvite(final Context context, @Nullable final SubMenu sub, final String friendKey,
                           final List<InviteGroup> groups)
    {
        if (sub == null)
        {
            return;
        }
        sub.clear();
        sub.add(INVITE_NEW_GROUP, Menu.NONE, 0, R.string.air_row_invite_new_group).setOnMenuItemClickListener(item -> {
            AirNewGroupActivity.open(context, false, friendKey);
            return true;
        });
        int order = 1;
        for (final InviteGroup group : groups)
        {
            final String item = context.getString(R.string.air_row_invite_group_format, NameRules.isolate(group.title));
            final MenuItem added = sub.add(INVITE_GROUPS, Menu.NONE, order++,
                                           group.member ? context.getString(R.string.air_row_invite_member_format, item)
                                                        : item);
            added.setEnabled(!group.member);
            added.setOnMenuItemClickListener(clicked -> {
                worker().post(() -> HelperGroup.invite_friend_to_group(group.groupId, friendKey));
                return true;
            });
        }
    }

    // ---- Copy Group ID ----

    /** The group's key to the clipboard, as the dossier's Copy puts it. */
    static void copyGroupId(final Context context, final String groupId)
    {
        final ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || TextUtils.isEmpty(groupId))
        {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.air_group_key),
                                                       groupId.toUpperCase(Locale.ROOT)));
        // From Android 13 the system shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            Toast.makeText(context, R.string.air_group_key_copied, Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Rename of a group ----

    /**
     * Rename in the menu of a group's row: the group settings' name in a dialog, as Rename of a contact's row has the
     * dossier's. It starts with the name the group goes by now; an empty one is not sent, and what is sent is checked,
     * set and stored as the group settings do it (HelperGroup.save_group_title_if_changed).
     */
    static void renameGroup(@Nullable final Activity activity, final String groupId)
    {
        if (activity == null || TextUtils.isEmpty(groupId))
        {
            return;
        }
        worker().post(() -> {
            final String current = currentGroupName(groupId);
            main().post(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed())
                {
                    showRenameGroup(activity, groupId, current);
                }
            });
        });
    }

    /** The name the group goes by now: its topic while there is one, else the name it was created with. */
    private static String currentGroupName(final String groupId)
    {
        String topic = null;
        String name = null;
        try
        {
            final long num = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (num >= 0)
            {
                topic = MainActivity.tox_group_get_topic(num);
                name = MainActivity.tox_group_get_name(num);
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "groupName:EE:" + e.getMessage());
        }
        final GroupDB row = storedGroup(groupId);
        if (TextUtils.isEmpty(topic) && row != null)
        {
            topic = row.topic;
        }
        if (TextUtils.isEmpty(name) && row != null)
        {
            name = row.name;
        }
        return AirGroupSettingsModel.topicFieldValue(AirGroupSettingsModel.GROUP_NAME_WORDS,
                                                     topic == null ? null : NameRules.sanitizeDisplayText(topic),
                                                     name == null ? null : NameRules.sanitizeDisplayText(name));
    }

    private static void showRenameGroup(final Activity activity, final String groupId, final String current)
    {
        final EditText input = AirChatPanel.dialogField(activity, current, false);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new AirUtf8Limit(ToxVars.TOX_GROUP_MAX_TOPIC_LENGTH)});
        input.setText(current);
        input.setSelection(input.length());
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity)
                .setTitle(R.string.air_gs_group_name)
                .setView(AirChatPanel.dialogBox(activity, input))
                .setNegativeButton(R.string.cancel, (d, which) -> AirChatPanel.hideKeyboardFrom(activity, input))
                .setPositiveButton(R.string.air_tray_save, (d, which) -> {
                    AirChatPanel.hideKeyboardFrom(activity, input);
                    // The group settings never clear the name: an empty one is not sent.
                    final String name = AirGroupModel.cleanName(String.valueOf(input.getText()));
                    if (name.isEmpty())
                    {
                        return;
                    }
                    final String sent = HelperGroup.sanitize_group_topic(name);
                    final Context app = activity.getApplicationContext();
                    worker().post(() -> {
                        final boolean saved = HelperGroup.save_group_title_if_changed(groupId, sent);
                        AirRepository.requestRefresh();
                        if (!saved && !sent.equals(current))
                        {
                            main().post(() -> ToastGate.show(app, app.getText(R.string.air_group_setting_not_saved),
                                                             Toast.LENGTH_SHORT, ToastGate.Keep.LIFE));
                        }
                    });
                })
                .create();
        AirChatPanel.showKeyboardWith(dialog);
        AirUi.showDialog(activity, dialog, false);
        final Runnable check = () -> {
            final Button save = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
            if (save != null)
            {
                final boolean valid = !AirGroupModel.cleanName(String.valueOf(input.getText())).isEmpty();
                save.setEnabled(valid);
                save.setAlpha(valid ? 1f : AirChatPanel.DISABLED_ALPHA);
            }
        };
        input.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                check.run();
            }
        });
        check.run();
        input.requestFocus();
    }

    // ---- Delete ----

    /** Delete in the menu of a person's row: iOS's question, then the conversation goes and the contact stays. */
    static void askDeleteConversation(final Context context, final String friendKey)
    {
        AirQuestion.ask(context, context.getString(R.string.air_delete_chat_title),
                        context.getString(R.string.air_delete_chat_message), context.getString(R.string.layout___delete),
                        true, () -> deleteConversation(context.getApplicationContext(), friendKey));
    }

    /** Delete in the menu of Saved Messages: every note goes, the row staying. */
    static void askDeleteSaved(final Context context)
    {
        AirQuestion.ask(context, context.getString(R.string.air_delete_chat_title), null,
                        context.getString(R.string.layout___delete), true,
                        () -> deleteSavedNotes(context.getApplicationContext()));
    }

    /**
     * A conversation with a person goes from this device, as iOS deletes a chat and the desktop its conversation: its
     * history and what still waits for them, as Clear history (FriendHistory), its draft, its pin, its star and its own
     * sound; the contact stays, a row with no conversation. Nothing goes to the person.
     */
    static void deleteConversation(final Context context, final String friendKey)
    {
        if (TextUtils.isEmpty(friendKey))
        {
            return;
        }
        final String chatKey = ChatFavoritesHelper.friendKey(friendKey);
        final SharedPreferences pins = ChatPins.prefs(context);
        if (ChatPins.isPinned(pins, chatKey))
        {
            ChatPins.toggle(pins, chatKey);
        }
        if (ChatFavoritesHelper.isFavorite(context, chatKey))
        {
            ChatFavoritesHelper.toggleFavoriteKey(context, chatKey);
        }
        worker().post(() -> {
            ChatDraftHelper.clear_friend_draft(friendKey);
            FriendHistory.clearHere(friendKey);
            // KHANDAQ (a chat's own sound, 30.11.2026, as iOS's ChatNotifications.chatWillBeDeleted): it goes with it.
            ChatMuteStore.setSound(ChatMuteStore.Kind.CONTACT, friendKey, ChatSound.DEFAULT);
            AirRepository.onFriendMessageDeleted(friendKey);
        });
    }

    /** Every note of Saved Messages goes from this device, with this device's copies of their files. */
    static void deleteSavedNotes(final Context context)
    {
        worker().post(() -> {
            FriendHistory.clearHere(FavoritesChatHelper.CHAT_ID);
            AirRepository.onFriendMessageDeleted(FavoritesChatHelper.CHAT_ID);
        });
    }
}
