package com.zoffcc.applications.trifa;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

import java.util.Calendar;

/**
 * KHANDAQ (sounds v2, 30.11): "Mute notifications" of a chat (docs/SOUNDS.md, rule 11), in the chat list's context
 * menu, the chat's header menu and its dossier: "Unmute" first while the chat is muted, then the fixed times, "Until a
 * date and time" and "Forever". Each item carries its own click listener, so a menu that adds them needs nothing else:
 * PopupMenu and the options menu ask an item's own listener first. The items stand in a group of their own at the end
 * of the menu, apart from what the menu had.
 */
final class ChatMuteMenu
{
    /** The group of the items, so that a menu built again can take them out first. */
    static final int GROUP = 0x4b4d5554;

    /** After every item a menu has from its XML. */
    private static final int ORDER = 1000;

    /** The items' ids: outside the range of R.id, so that no menu's own item has one of them. */
    static final int ID_UNMUTE = 0x4b4d0001;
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

    /** The fixed times' words, in the order of ChatMute.FOR_SECONDS. */
    @StringRes
    static final int[] FOR_WORDS = {R.string.air_mute_for_1h, R.string.air_mute_for_8h, R.string.air_mute_for_12h,
                                    R.string.air_mute_for_1d, R.string.air_mute_for_3d};

    private ChatMuteMenu()
    {
    }

    /** A chat whose notifications the menu turns, with its mute of the moment the menu opens. */
    static final class Chat
    {
        final ChatMuteStore.Kind kind;
        final String key;
        final long mutedUntil;

        Chat(final ChatMuteStore.Kind kind, final String key, final long mutedUntil)
        {
            this.kind = kind;
            this.key = key;
            this.mutedUntil = mutedUntil;
        }
    }

    /** Adds "Mute notifications" with its items as a submenu at the end of a menu. */
    static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed)
    {
        if ((context == null) || (menu == null) || (chat == null) || (chat.key == null)
            || FavoritesChatHelper.isFavoritesChat(chat.key))
        {
            return;
        }
        final SubMenu sub = menu.addSubMenu(GROUP, Menu.NONE, ORDER, R.string.air_mute_menu);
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
        add(context, menu, new Chat(kind, key, ChatMuteStore.read(kind, key)), null);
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
        for (int i = 0; i < ChatMute.FOR_SECONDS.length; i++)
        {
            final long seconds = ChatMute.FOR_SECONDS[i];
            item(menu, ID_FOR + i, order++, FOR_WORDS[i],
                 () -> set(chat, ChatMute.forTime(seconds, ChatMute.nowSec()), changed));
        }
        item(menu, ID_UNTIL_DATE, order++, R.string.air_mute_until_date, () -> pickDate(context, chat, changed));
        item(menu, ID_FOREVER, order, R.string.air_mute_forever, () -> set(chat, ChatMute.FOREVER, changed));
    }

    private static void item(final Menu menu, final int id, final int order, @StringRes final int title,
                             final Runnable action)
    {
        final MenuItem item = menu.add(GROUP, id, order, title);
        item.setOnMenuItemClickListener(clicked -> {
            action.run();
            return true;
        });
    }

    private static void set(final Chat chat, final long mutedUntil, final Runnable changed)
    {
        writer.set(chat.kind, chat.key, mutedUntil, changed);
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
        time.show();
    }

    /**
     * What the dossier's Notifications row says: "On", "Muted until <time>" or "Muted". The time is the clock time for
     * today and a date with the time otherwise, in the person's locale.
     */
    static String stateText(final Context context, final long mutedUntil, final long nowSec)
    {
        if (!ChatMute.isMuted(mutedUntil, nowSec))
        {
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
