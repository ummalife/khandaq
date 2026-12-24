package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.CompoundButton;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;

import com.zoffcc.applications.sorm.GroupMessage;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 2): the moderation sheet of a group's Delete. It opens in place of
 * today's question where rule 6 holds: we are a founder or a moderator of the group, it is connected, and every
 * message chosen is ours with its id or one of a member we may moderate that rule 18 can name, one of them at least a
 * member's. It shows today's title, then, while the members' messages have one author, More actions with the boxes
 * of rule 7, all off, then Continue in the danger colour and Cancel. Continue makes the entries off the main thread:
 * the deletion of each member's message with what goes with it, Delete all from, then the ban (rule 8, step 1); once
 * they went, the rest of rule 8 in its order: ours by {@code 01 42}; once those went or could not, the removal of the
 * banned author off the main thread; then on it Make observer, the mail of Report, the toast of the ban. When the
 * entries cannot be made, nothing of it is done, and a toast says why.
 *
 * <p>A moderation of the other screens (Ban and Unban of the member's sheet and page, Unban of the ban list) goes
 * through {@link #moderateThen} too, never on the main thread, its removal right after the entries.
 */
final class GroupModerationSheet
{
    /** Where the screens' moderations are made: never the main thread (rule 8). */
    static volatile Executor WORK = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "GroupModerationSheet");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** A text of rule 18 is named by its u32, 8 hex digits; a file by its 32-byte id. */
    private static final int TEXT_ID_DIGITS = 8;

    private GroupModerationSheet()
    {
    }

    /** What the sheet offers for the rows chosen, and what Continue makes of them (rules 6 to 10). */
    static final class Offer
    {
        /** In lower case, as the entries keep it. */
        final String groupId;
        final GroupModerationRules.Sheet sheet;
        /** The one author of the members' messages, in upper case; null for several (rule 10). */
        @Nullable
        final String author;
        /**
         * The author's name as its reader gives it (docs/NAMES.md §5, §6.1): the group's now, else the one their row
         * kept, cleaned; null when neither is a name, and for several authors.
         */
        @Nullable
        final String shownName;
        /** Every member's row, the ones chosen and what goes with them, in their order. */
        final List<GroupMessage> members;
        /** Our own rows among them, which go by {@code 01 42} (rule 9). */
        final List<Long> own;
        /** The member's message that Report sends: the one chosen, when one is; else null. */
        @Nullable
        final GroupMessage chosen;

        private Offer(final String groupId, final GroupModerationRules.Sheet sheet, @Nullable final String author,
                      @Nullable final String shownName, final List<GroupMessage> members, final List<Long> own,
                      @Nullable final GroupMessage chosen)
        {
            this.groupId = groupId;
            this.sheet = sheet;
            this.author = author;
            this.shownName = shownName;
            this.members = Collections.unmodifiableList(members);
            this.own = Collections.unmodifiableList(own);
            this.chosen = chosen;
        }

        boolean offers(final String box)
        {
            return sheet.boxes.contains(box);
        }
    }

    /** The boxes as they stand when Continue is tapped (rule 7). */
    static final class Ticks
    {
        boolean report;
        boolean deleteAll;
        boolean ban;
        boolean observer;

        /** Make observer goes off with Ban on, as a ban removes them, and stays off until it is turned on again. */
        void setBan(final boolean on)
        {
            ban = on;
            if (on)
            {
                observer = false;
            }
        }

        /** Make observer can be turned on: not while Ban is on (rule 7). */
        boolean observerOffered()
        {
            return !ban;
        }
    }

    /** The rest of rule 8, as the screen does it, on the main thread. */
    interface Steps
    {
        /** Ours by {@code 01 42} (rule 9), then {@code then} on the main thread once they went or could not. */
        void deleteOwn(List<Long> ids, Runnable then);

        void makeObserver(String groupId, String key);

        void report();

        void say(CharSequence words);

        void done();

        void notDone();
    }

    /**
     * Rule 6: what the sheet offers for {@code rows}, the first {@code chosen} of them the ones chosen and the rest
     * what goes with them (a photo's caption, the items of its album); null where the sheet does not open and today's
     * question asks.
     */
    @Nullable
    static Offer offer(@Nullable final GroupModeration.Here here, final List<GroupMessage> rows, final int chosen)
    {
        if (here == null || rows == null || chosen <= 0 || chosen > rows.size())
        {
            return null;
        }
        final List<GroupModerationRules.SheetMessage> picked = new ArrayList<>();
        final List<GroupMessage> members = new ArrayList<>();
        final List<Long> own = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            final GroupMessage m = rows.get(i);
            final GroupModerationRules.SheetMessage message = sheetMessage(here, m);
            if (i < chosen)
            {
                picked.add(message);
            }
            else if (message.isPrivate || !message.named || (message.author != null
                                                              && !GroupModerationRules.mayModerate(here.selfRole,
                                                                                                   message.role)))
            {
                // What goes with a message chosen goes by the same rules: one that cannot is today's question.
                return null;
            }
            if (message.author == null)
            {
                own.add(m.id);
            }
            else
            {
                members.add(m);
            }
        }
        final GroupModerationRules.Sheet sheet = GroupModerationRules.sheet(here.connected, here.selfRole, picked);
        if (sheet == null)
        {
            return null;
        }
        final String author = sheet.authors.size() == 1 ? sheet.authors.get(0) : null;
        String shownName = null;
        if (author != null)
        {
            for (final GroupMessage m : members)
            {
                if (author.equals(authorOf(m)))
                {
                    shownName = HelperGroup.group_entry_author_name(here.groupId, author, m.tox_group_peername);
                    break;
                }
            }
        }
        final GroupMessage first = rows.get(0);
        final GroupMessage reported = chosen == 1 && first.direction != 1 ? first : null;
        return new Offer(here.groupId, sheet, author, shownName, members, own, reported);
    }

    /** Rule 8, step 1: the entries of Continue, in their order. */
    static GroupModeration.Action action(final Offer offer, final Ticks ticks)
    {
        final GroupModeration.Action action = new GroupModeration.Action();
        for (final GroupMessage m : offer.members)
        {
            final String author = authorOf(m);
            if (author == null)
            {
                continue;
            }
            if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
            {
                final byte[] fileId = GroupContactPackets.fromHex(GroupPhotoRules.key(m.msg_id_hash),
                                                                  GroupModerationRules.KEY_SIZE);
                action.deleteFile(author, fileId == null ? new byte[0] : fileId);
            }
            else
            {
                action.deleteText(author, Long.parseLong(m.message_id_tox, 16));
            }
        }
        if (offer.author != null && offer.offers(GroupModerationRules.BOX_DELETE_ALL) && ticks.deleteAll)
        {
            action.purge(offer.author);
        }
        if (offer.author != null && offer.offers(GroupModerationRules.BOX_BAN) && ticks.ban)
        {
            action.ban(offer.author);
        }
        return action;
    }

    /**
     * Continue, rule 8 in its order: the entries off the main thread; once they went, ours by {@code 01 42}; once
     * those went or could not, the removal of the ban off the main thread; then on it the rest. When the entries
     * cannot be made, nothing of it is done, with the words of why. {@code name} is the author's, for the toast of
     * the ban.
     */
    static void proceed(final Context context, final Offer offer, final Ticks ticks, final CharSequence name,
                        final Steps steps)
    {
        final GroupModeration.Action action = action(offer, ticks);
        moderateThen(offer.groupId, action, false, result -> {
            if (result != GroupModeration.Result.DONE)
            {
                steps.say(notDoneWords(context, result));
                steps.notDone();
                return;
            }
            // Step 3 waits for the end of step 2, whether ours went or not: only entries not made stop rule 8.
            final Runnable removal = () -> removeThen(offer.groupId, action, () -> rest(context, offer, ticks, name,
                                                                                         steps));
            if (offer.own.isEmpty())
            {
                removal.run();
            }
            else
            {
                steps.deleteOwn(offer.own, removal);
            }
        });
    }

    /** Rule 8, steps 4 and 5, then the toast of the ban, on the main thread. */
    private static void rest(final Context context, final Offer offer, final Ticks ticks, final CharSequence name,
                             final Steps steps)
    {
        if (offer.author != null && offer.offers(GroupModerationRules.BOX_MAKE_OBSERVER) && ticks.observer
            && !ticks.ban)
        {
            steps.makeObserver(offer.groupId, offer.author);
        }
        if (offer.offers(GroupModerationRules.BOX_REPORT) && ticks.report)
        {
            steps.report();
        }
        if (offer.author != null && offer.offers(GroupModerationRules.BOX_BAN) && ticks.ban)
        {
            steps.say(banWords(context, GroupModeration.Result.DONE, true, name));
        }
        steps.done();
    }

    /**
     * A moderation made on the worker, never on the main thread; its result is told on the main thread. These screens
     * send none of ours, so the removal of a ban comes right after the entries (rule 8, step 3).
     */
    static void moderateThen(final String groupId, final GroupModeration.Action action,
                             final Consumer<GroupModeration.Result> then)
    {
        moderateThen(groupId, action, true, then);
    }

    private static void moderateThen(final String groupId, final GroupModeration.Action action,
                                     final boolean removeAtOnce, final Consumer<GroupModeration.Result> then)
    {
        WORK.execute(() -> {
            final GroupModeration.Result result = GroupModeration.moderate(groupId, action);
            if (removeAtOnce && result == GroupModeration.Result.DONE)
            {
                GroupModeration.removeTheBanned(groupId, action);
            }
            MAIN.post(() -> then.accept(result));
        });
    }

    /** Rule 8, step 3 on the worker, then {@code then} on the main thread. */
    private static void removeThen(final String groupId, final GroupModeration.Action action, final Runnable then)
    {
        WORK.execute(() -> {
            GroupModeration.removeTheBanned(groupId, action);
            MAIN.post(then);
        });
    }

    /**
     * Rule 8: why the entries could not be made: the group not connected now in today's words, else "Not done. Try
     * again."; null when they were.
     */
    @Nullable
    static String notDoneWords(final Context context, final GroupModeration.Result result)
    {
        switch (result)
        {
            case DONE:
                return null;
            case NOT_CONNECTED:
                return context.getString(R.string.group_send_not_connected);
            case NOT_ALLOWED:
            case FAILED:
            default:
                return context.getString(R.string.air_group_moderation_not_done);
        }
    }

    /** Rules 43 and 44: the toast of a Ban or an Unban, the name isolated (docs/NAMES.md 6.2), or why not. */
    static String banWords(final Context context, final GroupModeration.Result result, final boolean ban,
                           final CharSequence name)
    {
        if (result != GroupModeration.Result.DONE)
        {
            return notDoneWords(context, result);
        }
        return context.getString(ban ? R.string.air_group_moderation_banned_toast
                                     : R.string.air_group_moderation_unbanned_toast,
                                 NameRules.isolate(name.toString()));
    }

    /**
     * The Delete of a group: the sheet, where rule 6 holds, in place of today's question; false where it does not.
     * {@code end} once Continue made it all, {@code cancelled} when the sheet is let go or what it makes cannot be
     * made.
     */
    static boolean open(final Context context, final int chosen, final List<GroupMessage> rows, final Runnable end,
                        final Runnable cancelled)
    {
        final Offer offer = offer(GroupModeration.here(rows == null || rows.isEmpty() ? null
                                                                                      : rows.get(0).group_identifier),
                                  rows, chosen);
        if (offer == null)
        {
            return false;
        }
        // Today's title (MESSAGE-MENU.md 2.2), by how many the person chose.
        final String question = (chosen <= 1) ? context.getString(R.string.air_delete_message_question)
                                              : context.getResources().getQuantityString(
                R.plurals.air_delete_messages_question, chosen, chosen);
        final AirSheet sheet = AirSheet.create(context, question, null);
        if (sheet == null)
        {
            cancelled.run();
            return true;
        }
        final Ticks ticks = new Ticks();
        final String name = authorName(offer);
        if (!offer.sheet.boxes.isEmpty())
        {
            sheet.add(AirScreenKit.heading(sheet.context,
                                           context.getString(R.string.air_group_moderation_more_actions)),
                      R.dimen.kq_space_16);
            final LinearLayout plate = AirScreenKit.plate(sheet.context);
            if (offer.offers(GroupModerationRules.BOX_REPORT))
            {
                box(plate, context.getString(R.string.chat_report_action), (button, checked) -> ticks.report = checked);
            }
            if (offer.offers(GroupModerationRules.BOX_DELETE_ALL))
            {
                box(plate, context.getString(R.string.air_group_moderation_delete_all_from, NameRules.isolate(name)),
                    (button, checked) -> ticks.deleteAll = checked);
            }
            // Make observer is made below Ban, which turns it off and greys it.
            final AirSettingRow[] observerRow = {null};
            final SwitchCompat[] observerSwitch = {null};
            if (offer.offers(GroupModerationRules.BOX_BAN))
            {
                box(plate, context.getString(R.string.air_group_moderation_ban_who, NameRules.isolate(name)),
                    (button, checked) -> {
                        ticks.setBan(checked);
                        offWhileBan(observerRow[0], observerSwitch[0], ticks);
                    });
            }
            if (offer.offers(GroupModerationRules.BOX_MAKE_OBSERVER))
            {
                observerRow[0] = new AirSettingRow(sheet.context, context.getString(R.string.air_group_make_observer),
                                                   false);
                observerSwitch[0] = observerRow[0].withSwitch(false, (button, checked) -> ticks.observer = checked);
                plate.addView(observerRow[0], AirScreenKit.matchWidth());
            }
            sheet.add(plate, R.dimen.kq_space_8);
        }
        sheet.verbThen(context.getString(R.string.air_group_moderation_continue), true,
                       () -> go(context, offer, ticks, name, end, cancelled));
        sheet.cancel(cancelled);
        sheet.dialog.setOnCancelListener(d -> cancelled.run());
        if (!sheet.show())
        {
            cancelled.run();
        }
        return true;
    }

    /** A box of rule 7, off: a row with its switch, which the row's tap turns. */
    private static void box(final LinearLayout plate, final CharSequence words,
                            final CompoundButton.OnCheckedChangeListener turned)
    {
        final AirSettingRow row = new AirSettingRow(plate.getContext(), words, false);
        row.withSwitch(false, turned);
        plate.addView(row, AirScreenKit.matchWidth());
    }

    /** Make observer, off and greyed while Ban is on (rule 7). */
    private static void offWhileBan(@Nullable final AirSettingRow row, @Nullable final SwitchCompat toggle,
                                    final Ticks ticks)
    {
        if (row == null || toggle == null)
        {
            return;
        }
        final boolean offered = ticks.observerOffered();
        if (!offered)
        {
            toggle.setChecked(false);
        }
        toggle.setEnabled(offered);
        row.setEnabled(offered);
        row.setAlpha(offered ? 1f : AirChatPanel.DISABLED_ALPHA);
    }

    /**
     * The author's name as docs/NAMES.md says, for the boxes and the toast of the ban: the one of the offer, else the
     * label of their key; empty for several.
     */
    static String authorName(final Offer offer)
    {
        if (offer.author == null)
        {
            return "";
        }
        return TextUtils.isEmpty(offer.shownName) ? HelperFriend.member_fallback_label(offer.author) : offer.shownName;
    }

    /** Continue, on the screen: the mail of Report written first, from the message as it was (rule 7). */
    private static void go(final Context context, final Offer offer, final Ticks ticks, final String name,
                           final Runnable end, final Runnable cancelled)
    {
        final Intent mail = offer.chosen == null || !offer.offers(GroupModerationRules.BOX_REPORT) || !ticks.report
                            ? null : HelperMessageReport.groupReportMail(context, offer.chosen);
        proceed(context, offer, ticks, name, new Steps()
        {
            @Override
            public void deleteOwn(final List<Long> ids, final Runnable then)
            {
                // Ours go by 01 42, as Delete for everyone sends them (rule 9); the entries took the members'. The
                // ones the sheet was opened for, whatever the selection became while the entries were made. Its task
                // goes on with the rest of rule 8 once it ended.
                MainActivity.selected_group_messages.clear();
                MainActivity.selected_group_messages.addAll(ids);
                HelperConference.delete_selected_group_messages(context, true, "deleting Messages ...", true, then);
            }

            @Override
            public void makeObserver(final String groupId, final String key)
            {
                if (GroupMemberActions.setRole(groupId, key, AirGroupModel.ROLE_OBSERVER) != null)
                {
                    GroupMemberActions.toast(context, context.getString(R.string.group_role_set_failed), null);
                }
            }

            @Override
            public void report()
            {
                if (mail != null)
                {
                    HelperMessageReport.openMail(context, mail);
                }
            }

            @Override
            public void say(final CharSequence words)
            {
                GroupMemberActions.toast(context, words, null);
            }

            @Override
            public void done()
            {
                end.run();
            }

            @Override
            public void notDone()
            {
                cancelled.run();
            }
        });
    }

    /** A row of the sheet as rule 6 reads it: ours, or a member's with their role and whether toxcore lists them. */
    private static GroupModerationRules.SheetMessage sheetMessage(final GroupModeration.Here here,
                                                                  final GroupMessage m)
    {
        final boolean isPrivate = m.private_message == 1;
        if (m.direction == 1)
        {
            return new GroupModerationRules.SheetMessage(null, GroupModerationRules.ROLE_NONE, true, named(m),
                                                         isPrivate);
        }
        final String author = authorOf(m);
        if (author == null)
        {
            // No key to name it by: no entry can (rule 18).
            return new GroupModerationRules.SheetMessage("", GroupModerationRules.ROLE_NONE, false, false, isPrivate);
        }
        return new GroupModerationRules.SheetMessage(author, here.role(author), here.listed(author), named(m),
                                                     isPrivate);
    }

    /** The author's key of a member's row, in upper case; null when it is not 64 hex digits. */
    @Nullable
    private static String authorOf(final GroupMessage m)
    {
        final String key = GroupPhotoRules.key(m.tox_group_peer_pubkey);
        return GroupContactPackets.fromHex(key, GroupModerationRules.KEY_SIZE) == null ? null : key;
    }

    /** Rule 18 can name it: a text whose id is not 0, a file with its 32-byte id, not all zeros. */
    private static boolean named(final GroupMessage m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            final byte[] id = GroupContactPackets.fromHex(GroupPhotoRules.key(m.msg_id_hash),
                                                          GroupModerationRules.KEY_SIZE);
            if (id == null)
            {
                return false;
            }
            for (final byte b : id)
            {
                if (b != 0)
                {
                    return true;
                }
            }
            return false;
        }
        if (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_TYPE_TEXT.value || m.message_id_tox == null
            || m.message_id_tox.length() != TEXT_ID_DIGITS)
        {
            return false;
        }
        try
        {
            return Long.parseLong(m.message_id_tox, 16) != 0L;
        }
        catch (NumberFormatException e)
        {
            return false;
        }
    }
}
