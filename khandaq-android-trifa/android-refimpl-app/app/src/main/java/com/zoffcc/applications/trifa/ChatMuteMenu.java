package com.zoffcc.applications.trifa;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * KHANDAQ (sounds v2, 30.11): "Mute notifications" of a chat (docs/SOUNDS.md, rule 11), in the chat list's context
 * menu, the chat's header menu and its dossier: "Unmute" first while the chat is muted, then "Choose sound", "Turn off
 * sound" (or "Turn on sound"), "Vibrate only" (rules 10 and 12), the fixed times, "Until a date and time" and
 * "Forever". Each item carries its own click listener, so a menu that adds them needs nothing else:
 * PopupMenu and the options menu ask an item's own listener first. The items stand in a group of their own at the end
 * of the menu, apart from what the menu had; a row menu of the list keeps its items but Pin in the secondary category
 * (wave 1), so it reads Pin, Mute notifications, then the rest, as in Telegram.
 */
final class ChatMuteMenu
{
    /** The group of the items, so that a menu built again can take them out first. */
    static final int GROUP = 0x4b4d5554;

    /** After every item a menu has from its XML in the menu's own category (not those in the secondary one). */
    private static final int ORDER = 1000;

    /** The items' ids: outside the range of R.id, so that no menu's own item has one of them. */
    static final int ID_UNMUTE = 0x4b4d0001;
    static final int ID_CHOOSE_SOUND = 0x4b4d0002;
    static final int ID_SOUND_OFF = 0x4b4d0003;
    static final int ID_VIBRATE_ONLY = 0x4b4d0004;
    /** The fixed times are ID_FOR + their index in ChatMute.FOR_SECONDS. */
    static final int ID_FOR = 0x4b4d0010;
    static final int ID_UNTIL_DATE = 0x4b4d0020;
    static final int ID_FOREVER = 0x4b4d0021;

    /** Where a choice goes. */
    interface Writer
    {
        void set(ChatMuteStore.Kind kind, String key, long mutedUntil, Runnable then);
    }

    /** ChatMuteStore, which writes on its own thread. */
    static Writer writer = ChatMuteStore::setAsync;

    /** Where a chat's own sound goes. */
    interface SoundWriter
    {
        void set(ChatMuteStore.Kind kind, String key, String chatSound, Runnable then);
    }

    static SoundWriter soundWriter = ChatMuteStore::setSoundAsync;

    /** Where "Choose sound" and "Until a date and time" open their pickers. */
    interface Pickers
    {
        void sound(Context context, Chat chat, Runnable changed);

        void date(Context context, Chat chat, Runnable changed);
    }

    /** The phone's dialogs; KHANDAQ (task 19A): a test of a menu counts the pickers it opens. */
    static Pickers pickers = new Pickers()
    {
        @Override
        public void sound(final Context context, final Chat chat, final Runnable changed)
        {
            pickSound(context, chat, changed);
        }

        @Override
        public void date(final Context context, final Chat chat, final Runnable changed)
        {
            pickDate(context, chat, changed);
        }
    };

    /** The fixed times' words, in the order of ChatMute.FOR_SECONDS. */
    @StringRes
    static final int[] FOR_WORDS = {R.string.air_mute_for_1h, R.string.air_mute_for_8h, R.string.air_mute_for_12h,
                                    R.string.air_mute_for_1d, R.string.air_mute_for_3d};

    private ChatMuteMenu()
    {
    }

    /** A chat whose notifications the menu turns, with its mute and own sound of the moment the menu opens. */
    static final class Chat
    {
        final ChatMuteStore.Kind kind;
        final String key;
        final long mutedUntil;
        final String chatSound;

        Chat(final ChatMuteStore.Kind kind, final String key, final long mutedUntil, final String chatSound)
        {
            this.kind = kind;
            this.key = key;
            this.mutedUntil = mutedUntil;
            this.chatSound = ChatSound.of(chatSound);
        }
    }

    /** Adds "Mute notifications" with its items as a submenu at the end of a menu. */
    static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed)
    {
        add(context, menu, chat, changed, GROUP);
    }

    /**
     * KHANDAQ (X-1, 12.12.2026): the block in the menu of a row of the chat list, in {@code group}, the group of the
     * items around it: PopupMenu draws a separator between two groups, and the row's menu has one only before what
     * cannot be taken back (docs/MESSAGE-MENU.md 5.1).
     */
    static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed, final int group)
    {
        if ((context == null) || (menu == null) || (chat == null) || (chat.key == null)
            || FavoritesChatHelper.isFavoritesChat(chat.key))
        {
            return;
        }
        final SubMenu sub = menu.addSubMenu(group, Menu.NONE, ORDER, R.string.air_mute_menu);
        fill(context, sub, chat, changed);
    }

    /** The header menu of a chat, built again with the chat's mute of this moment each time it opens. */
    static void refresh(final Context context, final Menu menu, final ChatMuteStore.Kind kind, final String key)
    {
        if (menu == null)
        {
            return;
        }
        menu.removeGroup(GROUP);
        add(context, menu, new Chat(kind, key, ChatMuteStore.read(kind, key), ChatMuteStore.readSound(kind, key)),
            null);
    }

    /** The items alone, for a menu of their own (the dossier's Notifications row). */
    static void show(final Context context, final View anchor, final Chat chat, final Runnable changed)
    {
        final PopupMenu popup = new PopupMenu(context, anchor);
        fill(context, popup.getMenu(), chat, changed);
        popup.show();
    }

    static void fill(final Context context, final Menu menu, final Chat chat, final Runnable changed)
    {
        int order = ORDER;
        if (ChatMute.isMutedNow(chat.mutedUntil))
        {
            item(menu, ID_UNMUTE, order++, R.string.air_mute_unmute, () -> set(chat, 0L, changed));
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 66): a topic has no sound of its own; every place of
        // a group sounds as the group.
        if (chat.kind != ChatMuteStore.Kind.TOPIC)
        {
            item(menu, ID_CHOOSE_SOUND, order++, R.string.air_chat_sound_choose,
                 () -> pickers.sound(context, chat, changed));
            final boolean off = ChatSound.NONE.equals(chat.chatSound);
            item(menu, ID_SOUND_OFF, order++, off ? R.string.air_chat_sound_on : R.string.air_chat_sound_off,
                 () -> setSound(chat, off ? ChatSound.DEFAULT : ChatSound.NONE, changed));
            final boolean vibrateOnly = ChatSound.VIBRATE.equals(chat.chatSound);
            item(menu, ID_VIBRATE_ONLY, order++, R.string.air_chat_sound_vibrate,
                 () -> setSound(chat, vibrateOnly ? ChatSound.DEFAULT : ChatSound.VIBRATE, changed))
                    .setCheckable(true).setChecked(vibrateOnly);
        }
        for (int i = 0; i < ChatMute.FOR_SECONDS.length; i++)
        {
            final long seconds = ChatMute.FOR_SECONDS[i];
            item(menu, ID_FOR + i, order++, FOR_WORDS[i],
                 () -> set(chat, ChatMute.forTime(seconds, ChatMute.nowSec()), changed));
        }
        item(menu, ID_UNTIL_DATE, order++, R.string.air_mute_until_date, () -> pickers.date(context, chat, changed));
        item(menu, ID_FOREVER, order, R.string.air_mute_forever, () -> set(chat, ChatMute.FOREVER, changed));
    }

    private static MenuItem item(final Menu menu, final int id, final int order, @StringRes final int title,
                                 final Runnable action)
    {
        final MenuItem item = menu.add(GROUP, id, order, title);
        item.setOnMenuItemClickListener(clicked -> {
            action.run();
            return true;
        });
        return item;
    }

    private static void set(final Chat chat, final long mutedUntil, final Runnable changed)
    {
        writer.set(chat.kind, chat.key, mutedUntil, changed);
    }

    private static void setSound(final Chat chat, final String chatSound, final Runnable changed)
    {
        soundWriter.set(chat.kind, chat.key, chatSound, changed);
    }

    /** The values of "Choose sound" in its order: Default, each set, No sound (rule 10). */
    static List<String> soundChoices()
    {
        final List<String> values = new ArrayList<>();
        values.add(ChatSound.DEFAULT);
        values.addAll(SoundSet.ALL);
        values.add(ChatSound.NONE);
        return values;
    }

    /** The words of soundChoices: "Default (<the global set>)", each set's name, "No sound". */
    static String[] soundWords(final Context context)
    {
        final List<String> values = soundChoices();
        final String[] words = new String[values.size()];
        for (int i = 0; i < words.length; i++)
        {
            final String value = values.get(i);
            if (ChatSound.DEFAULT.equals(value))
            {
                words[i] = context.getString(R.string.air_chat_sound_default,
                                             context.getString(AirSoundSetActivity.nameOf(SoundSet.chosen)));
            }
            else if (ChatSound.NONE.equals(value))
            {
                words[i] = context.getString(R.string.air_chat_sound_none);
            }
            else
            {
                words[i] = context.getString(AirSoundSetActivity.nameOf(value));
            }
        }
        return words;
    }

    /**
     * "Choose sound": Default, each set, No sound. Tapping a row picks it and plays its notification, as on the
     * Sound set screen (rule 9); Vibrate only has no row here and shows none picked.
     */
    private static void pickSound(final Context context, final Chat chat, final Runnable changed)
    {
        final List<String> values = soundChoices();
        final Ringtone[] playing = {null};
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(context)
                .setTitle(R.string.air_chat_sound_choose)
                .setSingleChoiceItems(soundWords(context), values.indexOf(chat.chatSound), (d, which) -> {
                    final String value = values.get(which);
                    setSound(chat, value, changed);
                    playing[0] = preview(context, playing[0], value);
                })
                .setPositiveButton(R.string.error_ok_button, null)
                .create();
        dialog.setOnDismissListener(d -> playing[0] = preview(context, playing[0], ChatSound.NONE));
        AirUi.showDialog(context, dialog, false);
    }

    /** Stops the sound before and plays a choice's notification once; none for No sound. */
    @Nullable
    private static Ringtone preview(final Context context, @Nullable final Ringtone before, final String chatSound)
    {
        if (before != null)
        {
            try
            {
                before.stop();
            }
            catch (Exception ignored)
            {
                // Already done.
            }
        }
        final Uri sound = ChatSound.NONE.equals(chatSound) ? null
                                                           : HelperMsgNotification.app_sound_uri(context, chatSound);
        if (sound == null)
        {
            return null;
        }
        try
        {
            final Ringtone ringtone = RingtoneManager.getRingtone(context, sound);
            if (ringtone != null)
            {
                ringtone.setAudioAttributes(HelperMsgNotification.notification_sound_attributes());
                ringtone.play();
            }
            return ringtone;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * "Until a date and time": the date, then the time, in the phone's pickers; a time not later than now is refused,
     * one more than a year ahead counts as Forever (ChatMute.picked).
     */
    private static void pickDate(final Context context, final Chat chat, final Runnable changed)
    {
        final Calendar at = Calendar.getInstance();
        at.add(Calendar.HOUR_OF_DAY, 1);
        final DatePickerDialog date = new DatePickerDialog(context, (view, year, month, day) -> {
            at.set(year, month, day);
            pickTime(context, chat, at, changed);
        }, at.get(Calendar.YEAR), at.get(Calendar.MONTH), at.get(Calendar.DAY_OF_MONTH));
        date.getDatePicker().setMinDate(System.currentTimeMillis() - 1000L);
        date.setTitle(R.string.air_mute_picker_title);
        // Our words on the buttons: the platform's own OK and Cancel are English in the languages it has no words for.
        date.setButton(DialogInterface.BUTTON_POSITIVE, context.getString(R.string.error_ok_button), date);
        date.setButton(DialogInterface.BUTTON_NEGATIVE, context.getString(R.string.cancel), date);
        // KHANDAQ (accessibility A-58): Esc of a hardware keyboard is Cancel here too, as Back is.
        AirUi.escapeIsBack(date);
        date.show();
    }

    private static void pickTime(final Context context, final Chat chat, final Calendar at, final Runnable changed)
    {
        final TimePickerDialog time = new TimePickerDialog(context, (view, hour, minute) -> {
            at.set(Calendar.HOUR_OF_DAY, hour);
            at.set(Calendar.MINUTE, minute);
            at.set(Calendar.SECOND, 0);
            at.set(Calendar.MILLISECOND, 0);
            final long until = ChatMute.picked(at.getTimeInMillis() / 1000L, ChatMute.nowSec());
            if (until == ChatMute.REFUSED)
            {
                Toast.makeText(context, R.string.air_mute_picker_error, Toast.LENGTH_SHORT).show();
                pickTime(context, chat, at, changed);
                return;
            }
            set(chat, until, changed);
        }, at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE), DateFormat.is24HourFormat(context));
        time.setTitle(R.string.air_mute_picker_title);
        time.setButton(DialogInterface.BUTTON_POSITIVE, context.getString(R.string.air_mute_picker_button), time);
        time.setButton(DialogInterface.BUTTON_NEGATIVE, context.getString(R.string.cancel), time);
        AirUi.escapeIsBack(time);
        time.show();
    }

    /**
     * What the dossier's Notifications row says: "On", "Sound off", "Vibrate only", "Muted until <time>" or "Muted".
     * The time is the clock time for today and a date with the time otherwise, in the person's locale.
     */
    static String stateText(final Context context, final long mutedUntil, final String chatSound, final long nowSec)
    {
        if (!ChatMute.isMuted(mutedUntil, nowSec))
        {
            final String sound = ChatSound.of(chatSound);
            if (ChatSound.NONE.equals(sound))
            {
                return context.getString(R.string.air_mute_state_sound_off);
            }
            if (ChatSound.VIBRATE.equals(sound))
            {
                return context.getString(R.string.air_chat_sound_vibrate);
            }
            return context.getString(R.string.air_mute_state_on);
        }
        if (ChatMute.isForever(mutedUntil))
        {
            return context.getString(R.string.air_mute_state_muted);
        }
        return context.getString(R.string.air_mute_state_until, timeText(context, mutedUntil * 1000L,
                                                                          nowSec * 1000L));
    }

    static String timeText(final Context context, final long ms, final long nowMs)
    {
        int flags = DateUtils.FORMAT_SHOW_TIME;
        if (!sameDay(ms, nowMs))
        {
            flags |= DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH;
        }
        return DateUtils.formatDateTime(context, ms, flags);
    }

    private static boolean sameDay(final long a, final long b)
    {
        final Calendar one = Calendar.getInstance();
        one.setTimeInMillis(a);
        final Calendar two = Calendar.getInstance();
        two.setTimeInMillis(b);
        return (one.get(Calendar.YEAR) == two.get(Calendar.YEAR))
               && (one.get(Calendar.DAY_OF_YEAR) == two.get(Calendar.DAY_OF_YEAR));
    }
}
