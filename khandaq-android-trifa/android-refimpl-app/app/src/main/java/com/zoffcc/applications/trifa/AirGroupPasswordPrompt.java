package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spanned;
import android.text.TextWatcher;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (GRP-05 and GRP-10, docs/GROUP-SETTINGS.md section 4, rules 4, 6 and 9): what the person sees of a group
 * whose members do not let us in, and the field of a group's password, as iOS's AirGroupPasswordPrompt and
 * AirGroupPasswordEntry.
 *
 * <ul>
 * <li>A refusal is told once for each reason (GroupRefusals), over the screen in front, naming the group: "Invalid
 * group password.", "This group is full. The peer limit has been reached.", or "Could not join group."; a refusal
 * for the password offers Enter password where it can be given (rule 6). While no screen with content is in front
 * (the app is away, locked, or on its lock), the newest refusal of each group waits for the next one.</li>
 * <li>The field: Group password, its placeholder "If the founder set one", hidden characters with the eye, a keystroke
 * that takes the password past 32 bytes refused (the white space around it does not count, section 2), and Join.
 * Join with a password on an invitation takes an empty field as Join (9.1); Enter password keeps Join off while the
 * field is empty, and in a group this device is in says first that it is joined again as a new member (rule 6).</li>
 * </ul>
 */
final class AirGroupPasswordPrompt
{
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> resumed = new WeakReference<>(null);
    /** The refusals not told yet, by chat id, the newest of each group; main thread only. */
    private static final Map<String, GroupJoinRefusals.Reason> WAITING = new LinkedHashMap<>();

    private AirGroupPasswordPrompt()
    {
    }

    /** Follows the screens of the app, from MainApplication: a refusal that waits is told on the next one. */
    static void register(final Application app)
    {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityResumed(@NonNull final Activity a)
            {
                resumed = new WeakReference<>(a);
                MAIN.post(AirGroupPasswordPrompt::tellWaiting);
            }

            @Override
            public void onActivityPaused(@NonNull final Activity a)
            {
                if (resumed.get() == a)
                {
                    resumed = new WeakReference<>(null);
                }
            }

            @Override
            public void onActivityCreated(@NonNull final Activity a, @Nullable final Bundle state)
            {
            }

            @Override
            public void onActivityStarted(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivityStopped(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity a, @NonNull final Bundle state)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity a)
            {
            }
        });
    }

    // ---- the words ----

    /** Why the members do not let us in, in the words iOS and the desktop say it. */
    @StringRes
    static int reasonText(final GroupJoinRefusals.Reason reason)
    {
        switch (reason)
        {
            case INVALID_PASSWORD:
                return R.string.air_group_join_refused_password;
            case PEER_LIMIT:
                return R.string.air_group_join_refused_full;
            case UNKNOWN:
            default:
                return R.string.air_invite_join_failed;
        }
    }

    /** Whether the field takes {@code typed}: at most 32 bytes once the white space around it is off. */
    static boolean takes(@Nullable final CharSequence typed)
    {
        return GroupPasswordJoin.typed(typed == null ? "" : typed.toString()).fits;
    }

    /** Whether Join is on for what the field holds: Enter password needs a password, as the group refused ours. */
    static boolean canJoin(@Nullable final CharSequence typed, final boolean enter)
    {
        final GroupPasswordJoin.Typed t = GroupPasswordJoin.typed(typed == null ? "" : typed.toString());
        return t.fits && (!enter || !t.clean.isEmpty());
    }

    /** Refuses a keystroke that would take the password past 32 bytes, its white space around not counted. */
    static final class LimitFilter implements InputFilter
    {
        @Override
        public CharSequence filter(final CharSequence source, final int start, final int end, final Spanned dest,
                                   final int dstart, final int dend)
        {
            final StringBuilder next = new StringBuilder(dest.length() + end - start);
            next.append(dest, 0, dstart).append(source, start, end).append(dest, dend, dest.length());
            return takes(next) ? null : "";
        }
    }

    // ---- a refusal, told ----

    /** Any thread: the refusal of the group is told over the screen in front, or when one comes. */
    static void tellRefusal(@NonNull final String chatId, @NonNull final GroupJoinRefusals.Reason reason)
    {
        MAIN.post(() -> {
            WAITING.remove(chatId);
            WAITING.put(chatId, reason);
            tellWaiting();
        });
    }

    @Nullable
    private static Activity front()
    {
        final Activity a = resumed.get();
        if (a == null || a.isFinishing() || a.isDestroyed() || AirBand.screenOf(a) != AirBandRule.Screen.CONTENT)
        {
            return null;
        }
        if (AppLockHelper.isGateUp(a))
        {
            return null;
        }
        final KeyguardManager keyguard = (KeyguardManager) a.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked() ? null : a;
    }

    private static void tellWaiting()
    {
        final Activity activity = front();
        if (activity == null || WAITING.isEmpty())
        {
            return;
        }
        final Map.Entry<String, GroupJoinRefusals.Reason> first = WAITING.entrySet().iterator().next();
        WAITING.remove(first.getKey());
        final String chatId = first.getKey();
        final GroupJoinRefusals.Reason reason = first.getValue();
        // Left or deleted since: nothing to tell.
        if (!HelperGroup.group_db_row_exists(chatId) || HelperGroup.is_group_we_left(chatId))
        {
            tellWaiting();
            return;
        }
        final String title = NameRules.isolate(groupTitle(chatId));
        final boolean enter = reason == GroupJoinRefusals.Reason.INVALID_PASSWORD
                              && GroupRefusals.offersPasswordEntry(HelperGroup.REFUSALS_CORE, chatId);
        // KHANDAQ (redesign v2, C06): said from below, as the app's questions are (AirSheet): Enter password where it
        // is offered, else OK; the next refusal waiting follows once it closes.
        final AirSheet sheet = AirSheet.create(activity, title, activity.getString(reasonText(reason)));
        if (sheet == null)
        {
            tellWaiting();
            return;
        }
        // A verb or Cancel sets what follows the close (AirSheet.dismissThen): each of them tells the next one too.
        final Runnable next = () -> MAIN.post(AirGroupPasswordPrompt::tellWaiting);
        if (enter)
        {
            sheet.verbThen(activity.getString(R.string.air_group_enter_password), false, () -> {
                enterPassword(activity, chatId);
                next.run();
            });
            sheet.cancel(next);
        }
        else
        {
            sheet.verb(activity.getString(R.string.error_ok_button), false, v -> sheet.dismiss());
        }
        sheet.dialog.setOnDismissListener(d -> next.run());
        sheet.show();
    }

    /**
     * Rule 9.4: while a join of the group by its ID after Enter password waits for an invitation (a group by
     * invitation only answers no request for one), who to ask: the contact whose invitation was taken while they are
     * one, else a member; null while no such join waits. Off the main thread: it reads the contacts.
     */
    @Nullable
    static String waitingLine(final Context context, @Nullable final String chatId)
    {
        final String inviter = GroupPasswordJoin.lineFor(chatId);
        if (inviter == null)
        {
            return null;
        }
        if (!inviter.isEmpty() && HelperFriend.lookup_friendlist_by_pubkey(inviter) != null)
        {
            final String name = HelperFriend.get_friend_name_from_pubkey(inviter);
            if (name != null && !name.trim().isEmpty())
            {
                return context.getString(R.string.air_group_ask_inviter_format, NameRules.isolate(name));
            }
        }
        return context.getString(R.string.air_group_ask_member);
    }

    /** The group as the chat list names it. */
    static String groupTitle(final String chatId)
    {
        final String title = HelperGroup.get_effective_group_title(
                HelperGroup.tox_group_by_groupid__wrapper(chatId), chatId);
        return HelperGroup.group_list_title(title, null, chatId);
    }

    // ---- the field ----

    /**
     * The question with the field, from below as the app's forms ask (AirSheet; redesign v2, C06): the title, the
     * note, the field, Join, off while what is typed may not go, and Cancel; {@code onJoin} gets what was typed, on
     * the main thread. Null when the activity is gone and nothing was shown. KHANDAQ (redesign v2, registry C08,
     * 19.12.2026): the kit's card from below, as the invitation's card answers: the tile of a secret over the title,
     * Join filled in the action colour with the check of the card's Join, Cancel as a link.
     */
    @Nullable
    static AirSheet ask(final Activity activity, @StringRes final int title, @Nullable final CharSequence message,
                        final boolean enter, final java.util.function.Consumer<String> onJoin)
    {
        final AirSheet sheet = AirSheet.card(activity, AirScreenKit.heroDisc(activity, R.drawable.kq_ic_lock_keyhole),
                                             activity.getString(title), message);
        if (sheet == null)
        {
            return null;
        }
        final String placeholder = activity.getString(R.string.air_group_password_if_set);
        final AirStepKit.LineField line = new AirStepKit.LineField(sheet.context, placeholder, true);
        line.edit.setId(R.id.air_group_password_field);
        line.edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        line.edit.setSaveEnabled(false);
        line.edit.setFilters(new InputFilter[]{new LimitFilter()});
        line.setContentDescription(activity.getString(R.string.air_gs_password));
        sheet.add(line, R.dimen.kq_space_16);
        final TextView join = sheet.fillVerb(activity.getString(R.string.air_invite_join), R.drawable.kq_ic_check,
                                             false, v -> {
            final String typed = line.text();
            sheet.dismissThen(() -> onJoin.accept(typed));
        });
        join.setEnabled(canJoin("", enter));
        line.edit.addTextChangedListener(new TextWatcher()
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
                join.setEnabled(canJoin(s, enter));
            }
        });
        sheet.cancelLink();
        sheet.withKeyboard().show();
        AirStepKit.showKeyboard(line.edit);
        return sheet;
    }

    /** Enter password for the group where it is offered: the field, then the join of the group by its ID with it. */
    static void enterPassword(final Activity activity, final String chatId)
    {
        if (!GroupRefusals.offersPasswordEntry(HelperGroup.REFUSALS_CORE, chatId))
        {
            return;
        }
        final CharSequence note = GroupRefusals.rejoinsAsNewMember(HelperGroup.REFUSALS_CORE, chatId)
                                  ? activity.getString(R.string.air_group_rejoin_new_member) : null;
        ask(activity, R.string.air_group_enter_password, note, true, typed -> {
            new Thread(() -> {
                GroupRefusals.enterPassword(HelperGroup.REFUSALS_CORE, chatId, typed);
                MAIN.post(() -> {
                    HelperGroup.update_group_in_friendlist(chatId);
                    HelperGroup.update_group_in_groupmessagelist(chatId);
                    GroupInfoActivity.refusalChanged(chatId);
                });
            }, "grp-enter-password").start();
        });
    }

    /**
     * Join with a password on an invitation's card (9.1): the field, then the invitation taken with it. Joined, the
     * card goes and the group opens, as Join does; the contact who invites must be online, as for Join.
     */
    static void joinWithPassword(final Activity activity, final View anchor, final AirModel.Request request)
    {
        if (!request.inviterOnline)
        {
            AirToast.show(anchor, activity.getString(R.string.air_invite_wait_format,
                                                     NameRules.isolate(request.inviterName)));
            return;
        }
        final String id = request.id;
        ask(activity, R.string.air_invite_join_password, null, false, typed -> new Thread(() -> {
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): invitations that do not read, read again now, are said so.
            if (!AirInviteStore.readsNow())
            {
                MAIN.post(() -> {
                    if (anchor.isAttachedToWindow())
                    {
                        AirToast.show(anchor, activity.getString(R.string.add_friend_failed_not_ready));
                    }
                });
                return;
            }
            final AirInviteStore.Invite invite = AirInviteStore.find(id);
            final String joined = invite == null ? null : MainActivity.join_invite(invite, typed);
            MAIN.post(() -> {
                if (joined != null)
                {
                    AirInviteStore.remove(id);
                    if (!activity.isFinishing() && !activity.isDestroyed())
                    {
                        GroupListHolder.open_group_chat(activity, joined);
                    }
                    return;
                }
                if (anchor.isAttachedToWindow())
                {
                    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): or the line of a ban that refused it.
                    AirToast.show(anchor, activity.getString(GroupModeration.joinFailedWords(
                            invite, R.string.air_invite_join_failed)));
                }
            });
        }, "air-invite-join-password").start());
    }
}
