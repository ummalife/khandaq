package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_packet;

/**
 * KHANDAQ (inbox #137): the founder's setting History for new members (docs/DESIGN-history-new-members.md, section
 * 1). Only the founder changes it and only the founder's {@code 02 66} is taken; Khandaq Community is Visible without
 * any packet. A member keeps what it heard and passes it on to nobody.
 */
final class NewMemberHistorySetting
{
    private static final String TAG = "trifa.NewMemberHistory";
    private static final ScheduledExecutorService LATER = Executors.newSingleThreadScheduledExecutor();
    private static final Random RANDOM = new Random();

    private NewMemberHistorySetting()
    {
    }

    private static boolean isFounder(final int role)
    {
        return role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_FOUNDER.value;
    }

    /** A {@code 02 66} from a peer, to the group or to us (rule 6). */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final Context context = context_s;
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        if (context == null || groupId == null || NewMemberHistory.isCommunity(groupId))
        {
            return;
        }
        final SharedPreferences prefs = NewMemberHistoryStore.prefs(context);
        final int held = NewMemberHistoryStore.held(prefs, groupId);
        final int after = NewMemberHistory.settingAfter(groupId, isFounder(tox_group_peer_get_role(groupNumber,
                                                                                                    peerId)),
                                                        data, length, held);
        if (after != held)
        {
            NewMemberHistoryStore.hold(prefs, groupId, after);
            HelperGeneric.logI(TAG, "setting gid=" + HelperGroup.group_identifier_short(groupId, false) + " now="
                                    + after);
        }
    }

    /** A peer joined: the founder who chose on this device tells it, after 5 to 11 s (rule 6). */
    static void onPeerJoined(final long groupNumber, final long peerId)
    {
        final Context context = context_s;
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        if (context == null || groupId == null || NewMemberHistory.isCommunity(groupId)
            || !isFounder(tox_group_self_get_role(groupNumber)))
        {
            return;
        }
        final int own = NewMemberHistoryStore.own(NewMemberHistoryStore.prefs(context), groupId);
        final String peerKey = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
        if (own == NewMemberHistory.SETTING_UNKNOWN || peerKey == null)
        {
            return;
        }
        LATER.schedule(() -> NewMemberHistoryServer.send(groupId, peerKey,
                                                         NewMemberHistory.setting(
                                                                 own == NewMemberHistory.SETTING_VISIBLE)),
                       5_000L + RANDOM.nextInt(6_001), TimeUnit.MILLISECONDS);
    }

    /** What the founder's control shows: the value held, Hidden when none was ever heard (rule 3). */
    static boolean isVisible(final Context context, final String groupId)
    {
        return NewMemberHistoryStore.held(NewMemberHistoryStore.prefs(context), groupId)
               == NewMemberHistory.SETTING_VISIBLE;
    }

    /** Whether the control is offered: to the founder, never for Khandaq Community (rules 2 and 4). */
    static boolean offered(final String groupId, final boolean founder)
    {
        return founder && !NewMemberHistory.isCommunity(groupId);
    }

    /**
     * The founder chose: the choice is kept on this device and sent to the group. Returns false when toxcore did not
     * take the packet, and then nothing is kept.
     */
    static boolean choose(final Context context, final String groupId, final boolean visible)
    {
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        if (groupNumber < 0 || NewMemberHistory.isCommunity(groupId)
            || !isFounder(tox_group_self_get_role(groupNumber)))
        {
            return false;
        }
        final byte[] packet = NewMemberHistory.setting(visible);
        if (!HelperGroup.is_ngc_custom_packet_send_ok(tox_group_send_custom_packet(groupNumber, 1, packet,
                                                                                    packet.length)))
        {
            return false;
        }
        NewMemberHistoryStore.choose(NewMemberHistoryStore.prefs(context), groupId, visible);
        return true;
    }
}
