package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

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
    /** The most of the screen the terms of a timer take before they scroll. */
    private static final float TERMS_SCREEN_SHARE = 0.6f;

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
        final AirSheet sheet = AirSheet.create(context, title, null);
        if (sheet == null)
        {
            return;
        }
        final List<AirSettingRow> rows = new ArrayList<>();
        boolean offered = false;
        for (final long p : AutoDelete.OFFERED)
        {
            offered |= p == held;
            rows.add(term(sheet, name(context, p), p == held, (p == held) ? null : () -> chosen.accept(p)));
        }
        // Other period opens the longer list; it stands checked for a period held that the first page has not.
        rows.add(term(sheet, context.getString(R.string.air_autodelete_other), !offered,
                      () -> other(context, title, held, chosen)));
        sheet.add(terms(sheet.context, rows), R.dimen.kq_space_12);
        // The notes under the choices, not one of them.
        if (notes != null && notes.length() > 0)
        {
            final TextView words = AirScreenKit.text(sheet.context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
            words.setText(notes);
            sheet.add(words, R.dimen.kq_space_12);
        }
        sheet.cancel(null);
        sheet.show();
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
        final AirSheet sheet = AirSheet.create(context, title, null);
        if (sheet == null)
        {
            return;
        }
        final List<AirSettingRow> rows = new ArrayList<>();
        for (final long p : periods)
        {
            rows.add(term(sheet, name(context, p), p == held, (p == held) ? null : () -> chosen.accept(p)));
        }
        sheet.add(terms(sheet.context, rows), R.dimen.kq_space_12);
        sheet.cancel(null);
        sheet.show();
    }

    /**
     * KHANDAQ (redesign v2, C03 auto; W2): a term of a timer as the kit's choice row (AirSettingRow.asChoice: 48 at
     * least, 14 in from the sides and 10 over and under, the check and the action colour on the one held, a radio
     * button to TalkBack). A tap closes the sheet, then does {@code then} (nothing for the term held).
     */
    private static AirSettingRow term(final AirSheet sheet, final String words, final boolean heldNow,
                                      @Nullable final Runnable then)
    {
        final AirSettingRow row = new AirSettingRow(sheet.context, words, false).asChoice();
        row.setChosen(heldNow);
        row.setOnClickListener(v -> sheet.dismissThen(then));
        return row;
    }

    /**
     * The terms on the plate of the sheet, a hairline in the line colour between each two, as the kit's rows; a list
     * longer than most of the screen scrolls (Other period holds some twenty).
     */
    private static View terms(final Context context, final List<AirSettingRow> rows)
    {
        final Resources res = context.getResources();
        final LinearLayout plate = AirScreenKit.plateOf(context, rows.toArray(new View[0]));
        final GradientDrawable line = new GradientDrawable();
        line.setColor(AirUi.color(context, R.color.kq_line));
        line.setSize(0, res.getDimensionPixelSize(R.dimen.kq_stroke_hairline));
        plate.setDividerDrawable(line);
        plate.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        final AirCappedScrollView scroll = new AirCappedScrollView(context);
        scroll.setMaxHeight(Math.round(res.getDisplayMetrics().heightPixels * TERMS_SCREEN_SHARE));
        scroll.addView(plate, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 3): Apply to chats, under the default timer of Settings >
     * Privacy: the picker of forwards (MSG-24) with several chosen at once, of the chats with a person and the groups
     * where this device may have a timer (no Saved Messages, no Khandaq Community, no group left; a group where we are
     * an observer dimmed, Read only). Apply makes the default the timer of each chat with a person chosen and our own
     * timer in each group chosen, as a change made in its row: not marked default. KHANDAQ (docs/KEEP-HISTORY.md,
     * SYS-08): a default that does not read goes to no chat, and a chat whose timer does not read keeps it; both are
     * said with the line of a messenger still loading.
     */
    static void applyToChats(final Context context)
    {
        final long period;
        try
        {
            period = AutoDeleteFriend.defaultPeriodOrFail();
        }
        catch (AutoDeleteBook.NotRead e)
        {
            notReady(context);
            return;
        }
        AirForwardPicker.pickFor(context, context.getString(R.string.air_autodelete_apply), AutoDeleteWords::takesTimer,
                                 id -> observerIn(id) ? context.getString(R.string.air_forward_read_only) : "",
                                 context.getString(R.string.air_theme_apply), (chats, comment) -> {
                    final List<String> ids = new ArrayList<>();
                    for (final AirForwardTargets.Chat chat : chats)
                    {
                        ids.add(chat.id);
                    }
                    new Thread(() -> {
                        if (apply(ids, period) > 0)
                        {
                            notReady(context);
                        }
                    }, "kq-autodelete-apply").start();
                }, null);
    }

    /** KHANDAQ (SYS-08): the line that a setting did not read, from any thread. */
    private static void notReady(final Context context)
    {
        ToastGate.show(context.getApplicationContext(), context.getText(R.string.add_friend_failed_not_ready),
                       Toast.LENGTH_SHORT, ToastGate.Keep.LIFE);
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

    /**
     * The period made the timer of each chat by its id of the chat list ("f:" key, "g:" group id), as its row does.
     * KHANDAQ (SYS-08): a chat whose timer does not read keeps it; the number of such chats.
     */
    static int apply(final List<String> chatIds, final long period)
    {
        int refused = 0;
        for (final String id : chatIds)
        {
            try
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
            catch (AutoDeleteBook.NotRead e)
            {
                refused++;
            }
        }
        return refused;
    }

}
