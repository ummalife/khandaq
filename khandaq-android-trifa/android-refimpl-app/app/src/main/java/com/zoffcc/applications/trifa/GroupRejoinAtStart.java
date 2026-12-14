package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupDB;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * KHANDAQ (14.12.2026, docs/GROUP-SETTINGS.md section 2, rule 7): toxcore saves a group only once it synced, so a group
 * joined by its ID that had not synced when the app closed is gone from toxcore at the next start, while its row and
 * its chat stay. Its messages, its members and our presence in it waited until the person opened its chat
 * (HelperGroup.ensure_group_in_tox). Now, once a tox session, when our node first connects, each such group is joined
 * by its ID again, with the password kept for it until it synced (section 2, rule 6), as the desktop does before its
 * start (Core::rejoinStoredGroups) and iOS once its node is online (syncGroupsWithTox).
 * <p>
 * A row does not tell a join by its ID from an invitation's: a group an invitation began that had not synced is joined
 * by its ID too, as on iOS. Nothing here asks the friends for an invitation (184): such a group's row keeps no privacy
 * before it synced, and the chat id of a group by invitation only would go to every friend online.
 */
final class GroupRejoinAtStart
{
    private static final String TAG = "trifa.GroupRejoin";
    private static final int NO_SESSION = -1;

    /** The tox session (TrifaToxService.tox_session_number) whose groups were joined again: once a session. */
    private static final AtomicInteger DONE_SESSION = new AtomicInteger(NO_SESSION);

    /** What the choice reads of a group's row. */
    static final class Row
    {
        final String groupId;
        final boolean active;
        final boolean weLeft;

        Row(final String groupId, final boolean active, final boolean weLeft)
        {
            this.groupId = groupId;
            this.active = active;
            this.weLeft = weLeft;
        }
    }

    private GroupRejoinAtStart()
    {
    }

    /**
     * Our node is connected: the first time after the start, and every time it comes back. The groups are joined again
     * at the first of them only, on a thread of their own: a join waits for toxcore and saves the profile, and this is
     * called on the tox thread.
     */
    static void onNodeConnected()
    {
        final int session = TrifaToxService.tox_session_number.get();
        if (!firstFor(session))
        {
            return;
        }
        final Thread t = new Thread(() -> {
            try
            {
                joinAgain(session);
            }
            catch (Throwable e)
            {
                Log.w(TAG, "rejoin_at_start:EE:" + e.getMessage());
            }
        }, "khandaq-group-rejoin");
        t.setDaemon(true);
        t.start();
    }

    /** True for the first call of a tox session only. */
    static boolean firstFor(final int session)
    {
        return DONE_SESSION.getAndSet(session) != session;
    }

    /**
     * The chat ids of the groups to join again: each row of a group this device is in (active, not left) whose group
     * toxcore does not hold, but for a group being left (GroupPendingLeaves) and Khandaq Community, which joins by its
     * own rules (CommunityAutoJoin).
     */
    static List<String> due(final List<Row> rows, final Predicate<String> inToxcore, final Predicate<String> beingLeft)
    {
        final List<String> ids = new ArrayList<>();
        for (final Row row : rows)
        {
            if ((row.groupId == null) || !row.active || row.weLeft || KhandaqCommunity.isCommunity(row.groupId))
            {
                continue;
            }
            if (beingLeft.test(row.groupId) || inToxcore.test(row.groupId))
            {
                continue;
            }
            ids.add(row.groupId);
        }
        return ids;
    }

    private static void joinAgain(final int session)
    {
        // Not the person's profile (#244): a stand-in identity joins nothing.
        if ((TrifaToxService.orma == null) || !CommunityAutoJoin.sessionGoesOn(session)
            || MainActivity.identity_load_blocked)
        {
            return;
        }
        final List<Row> rows = new ArrayList<>();
        for (final GroupDB g : TrifaToxService.orma.selectFromGroupDB().toList())
        {
            rows.add(new Row(g.group_identifier, g.group_active, g.group_we_left));
        }
        final List<String> ids = due(rows, id -> HelperGroup.tox_group_by_groupid__wrapper(id) >= 0,
                                     GroupPendingLeaves::holdsChatId);
        int joined = 0;
        for (final String id : ids)
        {
            // A profile import, or a logout and login, started another session meanwhile: its groups are not ours.
            if (!CommunityAutoJoin.sessionGoesOn(session))
            {
                return;
            }
            if (HelperGroup.ensure_group_in_tox(id) >= 0)
            {
                joined++;
            }
        }
        if (!ids.isEmpty())
        {
            HelperGeneric.logI(TAG, "rejoin_at_start: joined again " + joined + " of " + ids.size()
                                    + " groups toxcore had not saved");
        }
    }
}
