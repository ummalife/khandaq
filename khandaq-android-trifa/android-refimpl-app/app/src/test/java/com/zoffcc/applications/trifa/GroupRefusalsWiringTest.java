package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity GRP-05 and GRP-10): where the rules of GroupRefusals and the steps of GroupPasswordJoin are wired
 * into the app, pinned on the sources: toxcore's callbacks, what reconnects a group by itself, the invitations and the
 * card. Each is a line a merge resolved the easy way would drop with every other test still passing.
 */
public class GroupRefusalsWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void a_refusal_goes_to_the_rules_and_reconnects_nothing_at_once()
    {
        final String helper = read(TRIFA + "HelperGroup.java");
        final String fail = method(helper, "static void handle_group_join_fail_async(final long group_number, final int fail_type)");
        final int community = fail.indexOf("if (KhandaqCommunity.waitsForRoom(group_identifier, fail_type))");
        final int rules = fail.indexOf("GroupRefusals.refused(REFUSALS_CORE, group_identifier, fail_type);");
        assertTrue(community > 0 && rules > community);
        assertFalse(fail.contains("reconnect_group_if_disconnected("));
        assertFalse(fail.contains("join_public_group_by_id("));
        assertFalse(helper.contains("schedule_group_join_fail_retry"));
        assertTrue(fail.contains("GroupInfoActivity.refusalChanged(group_identifier);"));
    }

    @Test
    public void what_reconnects_a_group_by_itself_leaves_a_refused_one_until_its_time()
    {
        final String helper = read(TRIFA + "HelperGroup.java");
        final String reconnect = method(helper, "static boolean reconnect_group_if_disconnected(final long group_num, final String group_identifier,\n");
        final int held = reconnect.indexOf("if (GroupRefusals.holds(group_identifier))");
        assertTrue(held > 0 && held < reconnect.indexOf("tox_group_reconnect(group_num)"));
        final String ask = method(helper, "private static void send_group_invite_request_to_friends(@NonNull final String group_identifier,\n"
                                          + "                                                             @Nullable final java.util.Set<String> pubkey_filter,\n"
                                          + "                                                             final boolean force)");
        final int askHeld = ask.indexOf("if (GroupRefusals.holds(id_lower))");
        assertTrue(askHeld > 0 && askHeld < ask.indexOf("pending_friend_assisted_joins.put("));
        // The retry itself reconnects, on the timer of the rules, and only while our node is online.
        final String retry = method(helper, "private static void retry_refused_groups()");
        assertTrue(retry.indexOf("REFUSALS_CORE.schedule(30_000L);") < retry.indexOf("GroupRefusals.retryDue(REFUSALS_CORE);"));
        assertTrue(helper.contains("final int res = tox_group_reconnect(group_num);\n"
                                   + "            HelperGeneric.logI(TAG, \"refused_group_asked_again:id=\""));
    }

    @Test
    public void connected_and_asked_again_forget_left_forgets_too()
    {
        final String helper = read(TRIFA + "HelperGroup.java");
        final String connected = method(helper, "static void on_group_connected(final long group_num)");
        final int letIn = connected.indexOf("on_group_let_us_in(group_identifier);");
        assertTrue(letIn > 0 && letIn < connected.indexOf("if (group_identifier == null || is_group_we_left(group_identifier)"));
        final String forget = method(helper, "static void on_group_let_us_in(@Nullable final String group_identifier)");
        assertTrue(forget.contains("GroupRefusals.connected(group_identifier);"));
        // A join by the ID is reported by the self join alone (seen on the emulator, 12.12.2026): it forgets too.
        final String selfJoin = method(read(TRIFA + "MainActivity.java"),
                                       "static void android_tox_callback_group_self_join_cb_method(long group_number)");
        assertTrue(selfJoin.contains("HelperGroup.on_group_let_us_in(group_identifier);"));
        final String join = method(helper, "@Nullable final java.util.function.BooleanSupplier still_wanted)");
        final int person = join.indexOf("if (still_wanted == null)");
        assertTrue(person > 0 && join.indexOf("GroupRefusals.askedAgain(normalized_group_id);", person) > person);
        assertTrue(join.indexOf("GroupPasswordJoin.keepForJoinById(normalized_group_id, password);", person) > person);
        final String holder = read(TRIFA + "GroupListHolder.java");
        assertTrue(method(holder, "static void leave_group(final String group_identifier)")
                           .contains("GroupRefusals.left(group_identifier);"));
        assertTrue(method(holder, "static void delete_group_now(final GroupDB f2, final boolean files_stopped)")
                           .contains("GroupRefusals.left(f2.group_identifier);"));
        // A start of the app joins a group that never synced with the password kept for it.
        assertTrue(method(helper, "static long ensure_group_in_tox(@NonNull String group_identifier)")
                           .contains("GroupPasswordJoin.heldFor(group_identifier));"));
    }

    @Test
    public void an_invitation_is_taken_with_its_password()
    {
        final String main = read(TRIFA + "MainActivity.java");
        final String invite = method(main, "static void android_tox_callback_group_invite_cb_method(");
        // 9.5 first: an instance of the join that waits would be taken for membership below.
        final int waits = invite.indexOf("if (incoming_id != null && GroupPasswordJoin.waitsFor(incoming_id))");
        final int member = invite.indexOf("HelperGroup.is_member(incoming_id) && HelperGroup.group_synced(incoming_id)");
        assertTrue(waits > 0 && member > waits);
        assertTrue(invite.indexOf("join_group_invite(friend_number, invite_data, invite_data_length, false, step.password);",
                                  waits) < member);
        assertTrue(invite.contains("GroupPasswordJoin.invitedTo(incoming_id, inviter_key);"));
        assertTrue(invite.contains("join_group_invite(friend_number, invite_data, invite_data_length, false, "
                                   + "GroupPasswordJoin.heldFor(incoming_id));"));
        final String accept = method(main, "static String join_group_invite(long friend_number,");
        assertTrue(accept.contains("(password == null || password.isEmpty()) ? null : password);"));
        assertTrue(accept.contains("GroupRefusals.askedAgain(group_identifier);"));
        final String card = method(main, "static String join_invite(final AirInviteStore.Invite invite, @Nullable final String typed)");
        final int step = card.indexOf("GroupPasswordJoin.joinCard(chat_id, invite.inviterKey, typed);");
        assertTrue(step > 0 && card.indexOf("join_group_invite(friend_number, data, data.length, true, step.password);") > step);
    }

    @Test
    public void the_card_offers_join_with_a_password_and_the_app_tells_refusals()
    {
        final String layout = read(RES + "layout/air_request_card.xml");
        assertTrue(layout.contains("android:id=\"@+id/air_request_join_password\""));
        final String adapter = read(TRIFA + "AirAdapter.java");
        assertTrue(adapter.contains("AirGroupPasswordPrompt.joinWithPassword(activity, v, request);"));
        assertTrue(adapter.contains("joinWithPassword.setVisibility(next.kind == AirModel.Request.Kind.GROUP_INVITE ? View.VISIBLE : View.GONE);"));
        assertTrue(read(TRIFA + "MainApplication.java").contains("AirGroupPasswordPrompt.register(this);"));
        final String settings = read(TRIFA + "GroupInfoActivity.java");
        assertTrue(settings.contains("refused.setOnClickListener(v -> AirGroupPasswordPrompt.enterPassword(this, groupId));"));
        assertTrue(read(TRIFA + "AirGroupPanel.java").contains("words = waitingText(activity, current.waitingInviter);"));
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
