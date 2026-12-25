package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54 and 55): New topic, Rename topic, Close topic and Reopen topic,
 * offered to a founder and a moderator while they are online in the group. Each writes its event (rule 6) with the at
 * of rule 20, its sentence in the writer's language (WireWords), and sends it as a text of ours with no file goes
 * (MediaSendPreviewHelper.sendGroupCaption): it is taken as toxcore takes its text, by the role toxcore gives us then,
 * at once or from the queue of the group (ForumTopics.ownTextWent), never as it waits there. The menu of a topic's row
 * offers every member the topic's own mute too (12.15, rule 66).
 */
final class ForumTopicManage
{
    private static final String TAG = "trifa.ForumTopicManage";
    private static final Random RANDOM = new SecureRandom();

    private ForumTopicManage()
    {
    }

    /** Rule 55: whether we manage the topics of a group, connected or not, with our role in it. Pure. */
    static boolean manages(final boolean connected, final int role)
    {
        return connected && GroupPhotoRules.isManager(role);
    }

    /** Rule 55: whether we manage the topics of the group now: online in it, founder or moderator as toxcore says. */
    static boolean weManage(@Nullable final String groupId)
    {
        if (groupId == null)
        {
            return false;
        }
        final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);
        if (standIn != null)
        {
            return manages(standIn.groupConnected(groupId), standIn.groupSelfRole(groupId));
        }
        try
        {
            final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            return (groupNum >= 0L) && manages(
                    MainActivity.tox_group_is_connected(groupNum)
                    == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value,
                    MainActivity.tox_group_self_get_role(groupNum));
        }
        catch (Throwable e)
        {
            Log.i(TAG, "weManage:EE:" + e.getMessage());
            return false;
        }
    }

    /** Rule 19: New topic is offered only while fewer than 100 topics are held. */
    static boolean opensMore(final int held)
    {
        return held < ForumTopicListRules.LIMIT_TOPICS;
    }

    /** 12.1: the id of a topic we open: 8 bytes at random, never all zero, and none of those held. */
    static String newId(final Random random, final Map<String, ?> held)
    {
        while (true)
        {
            final byte[] bytes = new byte[ForumTopicListRules.ID_BYTES];
            random.nextBytes(bytes);
            final String id = ForwardLine.hex(bytes).toLowerCase(Locale.ROOT);
            if (ForumTopicRules.isTopicId(id) && !held.containsKey(id))
            {
                return id;
            }
        }
    }

    /**
     * A title as the sheet takes it: what was typed, without the white space around it; null when that is nothing or
     * no title (rule 6: 1 to 128 bytes of UTF-8 with no control character).
     */
    @Nullable
    static String title(@Nullable final CharSequence typed)
    {
        final String words = (typed == null) ? "" : typed.toString().trim();
        return words.isEmpty() ? null : ForumTopicRules.title(words.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Rule 6: the text of the event {@code op} of the topic {@code topicId}: for new and edit with the icon and the
     * title that it sets; for close and open with the title of {@code held} in its sentence (Unnamed topic with none).
     * The sentence in the writer's language when every client reads it, else in English (WireWords); its at by rule
     * 20, from what {@code held} holds and {@code nowS}.
     */
    static String eventText(final Context context, final String topicId, final String op, final String icon,
                            @Nullable final String title, @Nullable final ForumTopicListRules.Topic held,
                            final long nowS)
    {
        final Context words = WireWords.context(context);
        return ForumTopicRules.writeEvent(topicId, op, ForumTopicListRules.writeAt(op, held, nowS), icon, title,
                                          words.getString(ForumTopicScreens.eventWords(op), "%1"),
                                          words.getString(R.string.forum_topic_unnamed),
                                          (held == null) ? null : held.titleText());
    }

    /**
     * Rules 54 and 66: the menu of a topic's row in the list, on a long press, with the items {@link #rowItems} gives;
     * none for General. Whether a menu opened.
     */
    static boolean rowMenu(final Activity activity, final View anchor, @Nullable final String groupId,
                           @Nullable final ForumTopicPlace place)
    {
        final PopupMenu menu = new PopupMenu(activity, anchor);
        if (!rowItems(activity, menu.getMenu(), groupId, place))
        {
            return false;
        }
        menu.setOnMenuItemClickListener(item -> selected(activity, item.getItemId(), groupId, place));
        menu.show();
        return true;
    }

    /**
     * Rules 54 and 66: the items of the menu of a topic's row: Rename topic, and Close topic or Reopen topic as it is
     * held, while we manage the topics of the group; then Mute notifications of the topic, for every member of a group
     * not left. None for General, whose mute is the group's. Whether there is any.
     */
    static boolean rowItems(final Context context, final Menu menu, @Nullable final String groupId,
                            @Nullable final ForumTopicPlace place)
    {
        if ((groupId == null) || (place == null) || (place.kind != ForumTopicPlace.Kind.TOPIC))
        {
            return false;
        }
        boolean any = false;
        if (weManage(groupId))
        {
            menu.add(Menu.NONE, R.id.forum_topic_rename, Menu.NONE, R.string.forum_topic_rename);
            menu.add(Menu.NONE, R.id.forum_topic_close, Menu.NONE, closeWords(groupId, place.topic));
            any = true;
        }
        if (!HelperGroup.is_group_we_left(groupId))
        {
            final String key = place.chatId(groupId);
            ChatMuteMenu.add(context, menu, new ChatMuteMenu.Chat(ChatMuteStore.Kind.TOPIC, key,
                                                                  ChatMuteStore.read(ChatMuteStore.Kind.TOPIC, key),
                                                                  ChatSound.DEFAULT), null);
            any = true;
        }
        return any;
    }

    /** Rule 54: the items of the menu of a topic's screen, Rename topic and Close topic or Reopen topic. */
    static void addTopicItems(final Menu menu, final ForumTopicPlace place)
    {
        if (place.kind == ForumTopicPlace.Kind.TOPIC)
        {
            menu.add(Menu.NONE, R.id.forum_topic_rename, Menu.NONE, R.string.forum_topic_rename);
            menu.add(Menu.NONE, R.id.forum_topic_close, Menu.NONE, R.string.forum_topic_close);
        }
    }

    /**
     * Rule 55: the items of the menu of a topic's screen shown only while we manage the topics of the group, Close
     * topic or Reopen topic as the topic is held (from memory: the screen reads its topics as it opens).
     */
    static void prepareTopicItems(final Menu menu, @Nullable final String groupId, final ForumTopicPlace place)
    {
        final MenuItem rename = menu.findItem(R.id.forum_topic_rename);
        final MenuItem close = menu.findItem(R.id.forum_topic_close);
        if ((rename == null) || (close == null))
        {
            return;
        }
        final boolean manages = (place.kind == ForumTopicPlace.Kind.TOPIC) && weManage(groupId);
        rename.setVisible(manages);
        close.setVisible(manages);
        if (manages)
        {
            close.setTitle(closeWords(groupId, place.topic));
        }
    }

    /** Close topic, or Reopen topic for a topic held closed. Memory only. */
    private static int closeWords(@Nullable final String groupId, @Nullable final String topicId)
    {
        final Map<String, ForumTopicListRules.Topic> read = ForumTopicScreens.heldIfRead(groupId);
        final ForumTopicListRules.Topic held = (read == null) ? null : read.get(topicId);
        return ((held != null) && held.closed) ? R.string.forum_topic_reopen : R.string.forum_topic_close;
    }

    /** What an item of the menu of a topic, its screen's or its row's, does; whether it was one of them. */
    static boolean selected(final Activity activity, final int item, @Nullable final String groupId,
                            final ForumTopicPlace place)
    {
        if ((groupId == null) || (place.kind != ForumTopicPlace.Kind.TOPIC)
            || ((item != R.id.forum_topic_rename) && (item != R.id.forum_topic_close)))
        {
            return false;
        }
        final String topicId = place.topic;
        final Context app = activity.getApplicationContext();
        ForumTopicScreens.READS.execute(() -> {
            final ForumTopicListRules.Topic held = ForumTopicBook.held(groupId).get(topicId);
            if (item == R.id.forum_topic_rename)
            {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing())
                    {
                        ask(activity, groupId, topicId, held);
                    }
                });
                return;
            }
            write(app, groupId, topicId, ((held != null) && held.closed) ? ForumTopicRules.OP_OPEN
                                                                         : ForumTopicRules.OP_CLOSE, "", null, held);
        });
        return true;
    }

    /** Rule 54: New topic, from the menu of the list of topics. */
    static void askNew(final Activity activity, final String groupId)
    {
        ask(activity, groupId, null, null);
    }

    /**
     * Rule 54: the sheet of New topic, or of Rename topic for the topic {@code topicId} held as {@code held}: the field
     * of its name and, under it, the row Icon, which opens the app's list of emoji for one, taken when it is an icon
     * (ForumTopicRules.iconOk); No icon, under it while there is one, takes it off. Create, or Save for a rename, is on
     * while the field holds a title (rule 6). Create opens the new topic over the list, as its row does. Main thread.
     */
    private static void ask(final Activity activity, final String groupId, @Nullable final String topicId,
                            @Nullable final ForumTopicListRules.Topic held)
    {
        final boolean renames = (topicId != null);
        final AirSheet sheet = AirSheet.create(activity, activity.getString(renames ? R.string.forum_topic_rename
                                                                                    : R.string.forum_topic_new), null);
        if (sheet == null)
        {
            return;
        }
        final Context context = sheet.context;
        final EditText name = GroupMemberActions.privateMessageField(context);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setMaxLines(1);
        name.setHint(R.string.forum_topic_name);
        name.setFilters(new InputFilter[]{new AirUtf8Limit(ForumTopicRules.TITLE_MAX_BYTES)});
        final String[] icon = {""};
        if (held != null)
        {
            final String kept = held.titleText();
            if (kept != null)
            {
                name.setText(kept);
                name.setSelection(name.length());
            }
            if (ForumTopicRules.iconOk(held.iconText()))
            {
                icon[0] = held.iconText();
            }
        }
        sheet.add(name, R.dimen.kq_space_16);
        final LinearLayout plate = AirScreenKit.plate(context);
        final AirSettingRow iconRow = new AirSettingRow(context, activity.getString(R.string.forum_topic_icon), true);
        final AirSettingRow noIcon = new AirSettingRow(context, activity.getString(R.string.forum_topic_no_icon),
                                                       false);
        final Runnable shown = () -> {
            iconRow.setValue(icon[0].isEmpty() ? null : icon[0]);
            noIcon.setVisibility(icon[0].isEmpty() ? View.GONE : View.VISIBLE);
        };
        iconRow.setOnClickListener(v -> pickIcon(activity, picked -> {
            icon[0] = picked;
            shown.run();
        }));
        noIcon.setOnClickListener(v -> {
            icon[0] = "";
            shown.run();
        });
        plate.addView(iconRow, AirScreenKit.matchWidth());
        plate.addView(noIcon, AirScreenKit.matchWidth());
        shown.run();
        sheet.add(plate, R.dimen.kq_space_12);
        final Context app = activity.getApplicationContext();
        final TextView verb = sheet.verb(activity.getString(renames ? R.string.air_gs_save : R.string.air_create),
                                         false, v -> {
                    final String title = title(name.getText());
                    if (title == null)
                    {
                        return;
                    }
                    final String chosen = icon[0];
                    sheet.dismissThen(() -> {
                        if (renames)
                        {
                            ForumTopicScreens.READS.execute(
                                    () -> write(app, groupId, topicId, ForumTopicRules.OP_EDIT, chosen, title,
                                                ForumTopicBook.held(groupId).get(topicId)));
                        }
                        else
                        {
                            create(activity, groupId, chosen, title);
                        }
                    });
                });
        final Runnable check = () -> verb.setEnabled(title(name.getText()) != null);
        name.addTextChangedListener(new TextWatcher()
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
        sheet.cancel(null);
        if (sheet.withKeyboard().show())
        {
            AirStepKit.showKeyboard(name);
        }
    }

    /**
     * The icon of a topic: one emoji of the app's list (AirReactionList, the full list of reactions), taken when it
     * is an icon (rule 6, ForumTopicRules.iconOk); the pick closes the list.
     */
    private static void pickIcon(final Activity activity, final AirReactionList.Pick picked)
    {
        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.forum_topic_icon), null);
        if (sheet == null)
        {
            return;
        }
        final View list = AirReactionList.make(activity, emoji -> {
            if (ForumTopicRules.iconOk(emoji))
            {
                sheet.dismissThen(() -> picked.picked(emoji));
            }
        });
        if (list == null)
        {
            return;
        }
        sheet.add(list, R.dimen.kq_space_12);
        sheet.cancel(null);
        sheet.show();
    }

    /**
     * Create: the event new of a topic of a new id, with the icon and the title chosen, then the topic over the list.
     * Not while we no longer manage the topics, nor at 100 topics held (rule 19).
     */
    private static void create(final Activity activity, final String groupId, final String icon, final String title)
    {
        final Context app = activity.getApplicationContext();
        ForumTopicScreens.READS.execute(() -> {
            final Map<String, ForumTopicListRules.Topic> held = ForumTopicBook.held(groupId);
            if (!opensMore(held.size()))
            {
                return;
            }
            final String topicId = newId(RANDOM, held);
            if (!write(app, groupId, topicId, ForumTopicRules.OP_NEW, icon, title, null))
            {
                return;
            }
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing())
                {
                    activity.startActivity(ForumTopicScreens.placeIntent(activity, groupId,
                                                                         ForumTopicPlace.ofTopic(topicId), title));
                }
            });
        });
    }

    /**
     * Sends the event {@code op} of the topic {@code topicId} held as {@code held}, while we manage the topics of the
     * group: a text of ours with no file, in the group's lane, off the main thread. Whether it went to be sent.
     */
    static boolean write(final Context context, final String groupId, final String topicId, final String op,
                         final String icon, @Nullable final String title,
                         @Nullable final ForumTopicListRules.Topic held)
    {
        if (!weManage(groupId))
        {
            Log.i(TAG, "write:not a manager now");
            return false;
        }
        MediaSendPreviewHelper.sendGroupCaption(context, groupId,
                                                eventText(context, topicId, op, icon, title, held,
                                                          System.currentTimeMillis() / 1000L), 0L, null);
        return true;
    }
}
