package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 2): the moderation sheet of a group's Delete. A skeleton: its
 * rules are not here yet.
 */
final class GroupModerationSheet
{
    /** Where the screens' moderations are made: never the main thread (rule 8). */
    static volatile Executor WORK = Runnable::run;

    private GroupModerationSheet()
    {
    }

    /** What the sheet offers for the rows chosen, and what Continue makes of them (rules 6 to 10). */
    static final class Offer
    {
        final String groupId;
        final GroupModerationRules.Sheet sheet;
        @Nullable
        final String author;
        @Nullable
        final String keptName;
        final List<GroupMessage> members;
        final List<Long> own;
        @Nullable
        final GroupMessage chosen;

        private Offer()
        {
            groupId = "";
            sheet = null;
            author = null;
            keptName = null;
            members = Collections.emptyList();
            own = Collections.emptyList();
            chosen = null;
        }
    }

    /** The boxes as they stand when Continue is tapped (rule 7). */
    static final class Ticks
    {
        boolean report;
        boolean deleteAll;
        boolean ban;
        boolean observer;

        void setBan(final boolean on)
        {
            throw notYet("rule 7");
        }

        boolean observerOffered()
        {
            throw notYet("rule 7");
        }
    }

    /** The rest of rule 8, as the screen does it, on the main thread. */
    interface Steps
    {
        void deleteOwn(List<Long> ids);

        void makeObserver(String groupId, String key);

        void report();

        void say(CharSequence words);

        void done();

        void notDone();
    }

    @Nullable
    static Offer offer(@Nullable final GroupModeration.Here here, final List<GroupMessage> rows, final int chosen)
    {
        throw notYet("rule 6");
    }

    static GroupModeration.Action action(final Offer offer, final Ticks ticks)
    {
        throw notYet("rule 8");
    }

    static void proceed(final Context context, final Offer offer, final Ticks ticks, final CharSequence name,
                        final Steps steps)
    {
        throw notYet("rule 8");
    }

    static void moderateThen(final String groupId, final GroupModeration.Action action,
                             final Consumer<GroupModeration.Result> then)
    {
        throw notYet("rule 8");
    }

    @Nullable
    static String notDoneWords(final Context context, final GroupModeration.Result result)
    {
        throw notYet("rule 8");
    }

    static String banWords(final Context context, final GroupModeration.Result result, final boolean ban,
                           final CharSequence name)
    {
        throw notYet("rule 43");
    }

    static boolean open(final Context context, final int chosen, final List<GroupMessage> rows, final Runnable end,
                        final Runnable cancelled)
    {
        return false;
    }

    private static UnsupportedOperationException notYet(final String rule)
    {
        return new UnsupportedOperationException(rule + " is not here yet");
    }
}
