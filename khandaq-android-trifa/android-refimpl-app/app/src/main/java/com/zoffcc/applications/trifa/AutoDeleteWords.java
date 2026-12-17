package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md sections 1 and 9): the words of auto-delete on Android: a period's name by the
 * largest unit that measures it (AutoDelete.name), in the plural forms and digits of the app's language; the time left
 * for the line under the menu; and the choices of a timer, Off, 1 hour, 1 day, 1 week, 1 month and Other period, with
 * the notes under the title.
 */
final class AutoDeleteWords
{
    private AutoDeleteWords()
    {
    }

    /** "Off", "1 hour", "6 hours", "2 days", "1 week", "2 months", "1 year", in the app's digits. */
    static String name(final Context context, final long seconds)
    {
        return words(context, AutoDelete.name(seconds));
    }

    /** The time left until an end, for the line under the menu: "Deletes in 6 days". */
    static String remaining(final Context context, final long expiresMs, final long nowMs)
    {
        return AirUi.localDigits(context, context.getString(R.string.air_autodelete_remaining,
                                                            words(context, AutoDelete.remaining(expiresMs, nowMs))));
    }

    static String words(final Context context, final AutoDelete.Name n)
    {
        final Resources res = context.getResources();
        final int count = (int) Math.min(Integer.MAX_VALUE, n.count);
        final String text;
        switch (n.unit)
        {
            case AutoDelete.Name.OFF:
                text = context.getString(R.string.air_autodelete_off);
                break;
            case AutoDelete.Name.YEAR:
                text = context.getString(R.string.air_autodelete_year);
                break;
            case AutoDelete.Name.MONTH:
                text = res.getQuantityString(R.plurals.air_autodelete_months, count, count);
                break;
            case AutoDelete.Name.WEEK:
                text = res.getQuantityString(R.plurals.air_autodelete_weeks, count, count);
                break;
            case AutoDelete.Name.DAY:
                text = res.getQuantityString(R.plurals.air_autodelete_days, count, count);
                break;
            case AutoDelete.Name.HOUR:
                text = res.getQuantityString(R.plurals.air_autodelete_hours, count, count);
                break;
            default:
                text = res.getQuantityString(R.plurals.air_autodelete_minutes, count, count);
                break;
        }
        return AirUi.localDigits(context, text);
    }

    /**
     * The choices of a timer (section 9, rule 2): the first page, the one held checked, and Other period, which opens
     * the longer list; a period held that no list has stands checked at the top of it. The notes stand under the
     * choices (section 11, rule 3; the audit of MSG-34, 2e). chosen hears the period picked, Off as 0; a pick of the
     * period held changes nothing.
     */
    static void choose(final Context context, final String title, final CharSequence notes, final long held,
                       final LongConsumer chosen)
    {
        final List<Long> first = new ArrayList<>();
        for (final long p : AutoDelete.OFFERED)
        {
            first.add(p);
        }
        final List<String> labels = new ArrayList<>();
        for (final long p : first)
        {
            labels.add(name(context, p));
        }
        labels.add(context.getString(R.string.air_autodelete_other));
        final int checked = first.contains(held) ? first.indexOf(held) : first.size();
        final String[] terms = labels.toArray(new String[0]);
        final ScreenshotGuard.DialogBuilder builder = new ScreenshotGuard.DialogBuilder(context);
        final AlertDialog dialog = builder
                .setCustomTitle(head(context, title))
                .setSingleChoiceItems(choiceRows(builder.getContext(), terms), checked, (d, which) -> {
                    d.dismiss();
                    if (which < first.size())
                    {
                        if (first.get(which) != held)
                        {
                            chosen.accept(first.get(which));
                        }
                    }
                    else
                    {
                        other(context, title, held, chosen);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        // The notes end the list, after the choices: a short screen scrolls to them, and the buttons stay in sight
        // (a view of its own under the list would share the height with it). Not one of the choices.
        if (notes != null && notes.length() > 0)
        {
            dialog.getListView().addFooterView(notes(context, notes), null, false);
        }
        hairlines(context, dialog);
        AirUi.showDialog(context, dialog, false);
    }

    private static void other(final Context context, final String title, final long held, final LongConsumer chosen)
    {
        final List<Long> periods = new ArrayList<>();
        boolean listed = false;
        for (final long p : AutoDelete.OFFERED)
        {
            listed |= p == held;
        }
        for (final long p : AutoDelete.OTHER)
        {
            listed |= p == held;
        }
        if (!listed)
        {
            periods.add(held);
        }
        for (final long p : AutoDelete.OTHER)
        {
            periods.add(p);
        }
        final String[] labels = new String[periods.size()];
        for (int i = 0; i < labels.length; i++)
        {
            labels[i] = name(context, periods.get(i));
        }
        final ScreenshotGuard.DialogBuilder builder = new ScreenshotGuard.DialogBuilder(context);
        final AlertDialog dialog = builder
                .setTitle(title)
                .setSingleChoiceItems(choiceRows(builder.getContext(), labels), periods.indexOf(held), (d, which) -> {
                    d.dismiss();
                    if (periods.get(which) != held)
                    {
                        chosen.accept(periods.get(which));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        hairlines(context, dialog);
        AirUi.showDialog(context, dialog, false);
    }

    /**
     * KHANDAQ (redesign v2, C03 auto): the kit's terms are rows with a hairline in the line colour between each two;
     * none over the notes that end the list.
     */
    /**
     * KHANDAQ (redesign v2, C03 auto): the terms of a timer as rows of settings (AirSettingRow): 48 at least
     * (settings-row), 14 in from the sides and 10 over and under. The row is the dialog's own row of a single choice,
     * the one its theme names (singleChoiceItemLayout, as setSingleChoiceItems with words takes it), so its radio, its
     * words and what a tap does stay as they were.
     */
    static ListAdapter choiceRows(final Context themed, final CharSequence[] labels)
    {
        final TypedArray style = themed.obtainStyledAttributes(null, androidx.appcompat.R.styleable.AlertDialog,
                                                               androidx.appcompat.R.attr.alertDialogStyle, 0);
        final int layout = style.getResourceId(androidx.appcompat.R.styleable.AlertDialog_singleChoiceItemLayout,
                                               android.R.layout.simple_list_item_single_choice);
        style.recycle();
        final Resources res = themed.getResources();
        final int least = res.getDimensionPixelSize(R.dimen.kq_size_settings_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        return new ArrayAdapter<CharSequence>(themed, layout, android.R.id.text1, labels)
        {
            @Override
            public boolean hasStableIds()
            {
                return true;
            }

            @Override
            public long getItemId(final int position)
            {
                return position;
            }

            @NonNull
            @Override
            public View getView(final int position, @Nullable final View convertView, @NonNull final ViewGroup parent)
            {
                final View row = super.getView(position, convertView, parent);
                row.setMinimumHeight(least);
                if (row instanceof TextView)
                {
                    ((TextView) row).setMinHeight(least);
                }
                row.setPaddingRelative(side, vertical, side, vertical);
                return row;
            }
        };
    }

    private static void hairlines(final Context context, final AlertDialog dialog)
    {
        final ListView list = dialog.getListView();
        if (list == null)
        {
            return;
        }
        list.setDivider(new ColorDrawable(AirUi.color(context, R.color.kq_line)));
        list.setDividerHeight(context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_hairline));
        list.setFooterDividersEnabled(false);
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 3): Apply to chats, under the default timer of Settings >
     * Privacy: the picker of forwards (MSG-24) with several chosen at once, of the chats with a person and the groups
     * where this device may have a timer (no Saved Messages, no Khandaq Community, no group left; a group where we are
     * an observer dimmed, Read only). Apply makes the default the timer of each chat with a person chosen and our own
     * timer in each group chosen, as a change made in its row: not marked default.
     */
    static void applyToChats(final Context context)
    {
        final long period = AutoDeleteFriend.defaultPeriod();
        AirForwardPicker.pickFor(context, context.getString(R.string.air_autodelete_apply), AutoDeleteWords::takesTimer,
                                 id -> observerIn(id) ? context.getString(R.string.air_forward_read_only) : "",
                                 context.getString(R.string.air_theme_apply), (chats, comment) -> {
                    final List<String> ids = new ArrayList<>();
                    for (final AirForwardTargets.Chat chat : chats)
                    {
                        ids.add(chat.id);
                    }
                    new Thread(() -> apply(ids, period), "kq-autodelete-apply").start();
                }, null);
    }

    /** Whether a row of the chat list may take a timer here: a person's chat, or a group but Khandaq Community. */
    static boolean takesTimer(final AirModel.Entry entry)
    {
        if (AirForwardPicker.isPerson(entry))
        {
            return true;
        }
        return entry != null && entry.id != null && entry.id.startsWith(AirRepository.GROUP_PREFIX)
               && entry.id.length() > AirRepository.GROUP_PREFIX.length()
               && !KhandaqCommunity.isCommunity(entry.id.substring(AirRepository.GROUP_PREFIX.length()));
    }

    private static boolean observerIn(final String groupId)
    {
        try
        {
            final long number = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            return number >= 0 && MainActivity.tox_group_self_get_role(number) == AirGroupModel.ROLE_OBSERVER;
        }
        catch (Throwable e)
        {
            return false;
        }
    }

    /** The period made the timer of each chat by its id of the chat list ("f:" key, "g:" group id), as its row does. */
    static void apply(final List<String> chatIds, final long period)
    {
        for (final String id : chatIds)
        {
            if (id.startsWith(AirRepository.FRIEND_PREFIX))
            {
                AutoDeleteFriend.change(id.substring(AirRepository.FRIEND_PREFIX.length())
                                          .toUpperCase(java.util.Locale.ROOT), period, false);
            }
            else if (id.startsWith(AirRepository.GROUP_PREFIX))
            {
                AutoDeleteGroup.setOwn(id.substring(AirRepository.GROUP_PREFIX.length())
                                         .toLowerCase(java.util.Locale.ROOT), period, false);
            }
        }
    }

    /** The notes under the choices, as the dialogs of the app write a caption. */
    private static View notes(final Context context, final CharSequence notes)
    {
        final Resources res = context.getResources();
        final TextView n = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        n.setText(notes);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_24);
        n.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_8), side,
                             res.getDimensionPixelSize(R.dimen.kq_space_8));
        return n;
    }

    private static View head(final Context context, final String title)
    {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(context);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        final Resources res = context.getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_24);
        final int top = res.getDimensionPixelSize(R.dimen.kq_space_16);
        box.setPaddingRelative(side, top, side, res.getDimensionPixelSize(R.dimen.kq_space_8));
        final TextView t = AirScreenKit.text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        t.setText(title);
        box.addView(t);
        return box;
    }
}
