package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import androidx.annotation.Nullable;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity GRP-05 and GRP-10): the cases of docs/GROUP-SETTINGS.md, read from the repository, never from a copy.
 * Version 1 (tools/groups/group_settings_vectors.json): the member limits as typed and the full groups through
 * AirGroupSettingsModel, the passwords as typed through GroupPasswordJoin.typed, the runs of refusals through
 * GroupJoinRefusals. Version 2 (group_settings_v2_vectors.json), the 16 invitations step by step through what the app
 * runs: the steps of GroupPasswordJoin kept by the group's chat id, and GroupRefusals over a stand-in of toxcore and the
 * screens.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupSettingsVectorsTest
{
    private static final String V1 = "../../../tools/groups/group_settings_vectors.json";
    private static final String V2 = "../../../tools/groups/group_settings_v2_vectors.json";
    private static final String CHAT = repeat("c1", 32);

    private final Map<String, String> stored = new HashMap<>();

    @Before
    public void store()
    {
        stored.clear();
        GroupPasswordJoin.useStoreForTest(new GroupPasswordJoin.Store()
        {
            @Override
            public String read(final String key)
            {
                return stored.get(key);
            }

            @Override
            public void write(final String key, final String value)
            {
                if (value == null)
                {
                    stored.remove(key);
                }
                else
                {
                    stored.put(key, value);
                }
            }
        });
        GroupRefusals.RUNS.clear();
    }

    @After
    public void back()
    {
        GroupPasswordJoin.useStoreForTest(null);
        GroupRefusals.RUNS.clear();
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(part);
        }
        return out.toString();
    }

    private static JsonObject read(final String path) throws Exception
    {
        final File file = new File(path);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    @Nullable
    private static String text(final JsonObject object, final String key)
    {
        final JsonElement value = object.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    // ---- version 1 ----

    @Test
    public void the_member_limits_and_the_full_groups_of_version_1() throws Exception
    {
        final JsonObject doc = read(V1);
        assertEquals(1, doc.get("contract_version").getAsInt());
        final JsonObject constants = doc.getAsJsonObject("constants");
        assertEquals(AirGroupSettingsModel.PEER_LIMIT_MAX, constants.get("peer_limit_max").getAsInt());
        assertEquals(AirGroupSettingsModel.PEER_LIMIT_MAX_CHARS, constants.get("peer_limit_max_chars").getAsInt());
        final JsonArray limits = doc.getAsJsonArray("peer_limit_cases");
        assertEquals(41, limits.size());
        for (final JsonElement element : limits)
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(text(c, "id"), c.get("expect").getAsInt(), AirGroupSettingsModel.peerLimit(text(c, "text")));
        }
        final JsonArray full = doc.getAsJsonArray("full_cases");
        assertEquals(7, full.size());
        for (final JsonElement element : full)
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(text(c, "id"), c.get("expect").getAsBoolean(),
                         AirGroupSettingsModel.isFull(c.get("peers").getAsLong(), c.get("limit").getAsInt()));
        }
    }

    @Test
    public void the_passwords_as_typed_of_version_1() throws Exception
    {
        final JsonObject doc = read(V1);
        assertEquals(GroupPasswordJoin.PASSWORD_LIMIT_BYTES,
                     doc.getAsJsonObject("constants").get("password_limit_bytes").getAsInt());
        final JsonArray cases = doc.getAsJsonArray("password_cases");
        assertEquals(17, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = text(c, "id");
            final JsonObject expect = c.getAsJsonObject("expect");
            final GroupPasswordJoin.Typed typed = GroupPasswordJoin.typed(text(c, "typed"));
            assertEquals(id, text(expect, "clean"), typed.clean);
            assertEquals(id, expect.get("bytes").getAsInt(), typed.clean.getBytes(StandardCharsets.UTF_8).length);
            // KHANDAQ (batch 0.2.111): the bytes toxcore gets, those of the desktop and iOS (GroupTextBytes).
            final StringBuilder hex = new StringBuilder();
            for (final byte b : GroupTextBytes.of(typed.clean))
            {
                hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
            }
            assertEquals(id, text(expect, "utf8"), hex.toString());
            assertEquals(id, expect.get("fits").getAsBoolean(), typed.fits);
        }
    }

    @Test
    public void the_runs_of_refusals_of_version_1() throws Exception
    {
        final JsonObject doc = read(V1);
        final JsonArray retry = doc.getAsJsonObject("constants").getAsJsonArray("retry_seconds");
        assertEquals(GroupJoinRefusals.RETRY_DELAYS_MS.length, retry.size());
        for (int i = 0; i < retry.size(); i++)
        {
            assertEquals(retry.get(i).getAsLong() * 1000L, GroupJoinRefusals.RETRY_DELAYS_MS[i]);
        }
        final JsonArray cases = doc.getAsJsonArray("refusal_cases");
        assertEquals(8, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = text(c, "id");
            final boolean member = c.get("member").getAsBoolean();
            final JsonArray told = c.getAsJsonObject("expect").getAsJsonArray("told");
            final JsonArray waits = c.getAsJsonObject("expect").getAsJsonArray("wait_seconds");
            final GroupJoinRefusals runs = new GroupJoinRefusals();
            long now = 5_000_000L;
            int index = 0;
            for (final JsonElement reason : c.getAsJsonArray("reasons"))
            {
                now += 7_000L;
                final String label = id + ", refusal " + (index + 1);
                assertEquals(label, told.get(index).getAsBoolean(), runs.note(CHAT, reason(reason.getAsString()), member, now));
                final long due = runs.dueMs(CHAT);
                if (waits.get(index).isJsonNull())
                {
                    assertEquals(label, -1L, due);
                }
                else
                {
                    assertEquals(label, waits.get(index).getAsLong() * 1000L, due - now);
                }
                assertTrue(label, runs.holds(CHAT));
                index++;
            }
            runs.forget(CHAT.toUpperCase(java.util.Locale.ROOT));
            assertFalse(id, runs.holds(CHAT));
        }
    }

    private static GroupJoinRefusals.Reason reason(final String name)
    {
        switch (name)
        {
            case "invalid_password":
                return GroupJoinRefusals.Reason.INVALID_PASSWORD;
            case "peer_limit":
                return GroupJoinRefusals.Reason.PEER_LIMIT;
            default:
                return GroupJoinRefusals.Reason.UNKNOWN;
        }
    }

    private static int failType(final String name)
    {
        switch (name)
        {
            case "invalid_password":
                return ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD.value;
            case "peer_limit":
                return ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_PEER_LIMIT.value;
            default:
                return ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_UNKNOWN.value;
        }
    }

    // ---- version 2: the invitations ----

    /** toxcore and the screens as the invitation cases see them: a group never synced, public, not Community. */
    static final class StandIn implements GroupRefusals.Core
    {
        long now = 9_000_000L;
        boolean synced = false;
        boolean isPublic = true;
        boolean community = false;
        boolean wanted = true;
        boolean inTox = true;
        final List<String> told = new ArrayList<>();
        final List<String> did = new ArrayList<>();
        long scheduled = -1L;

        @Override
        public long nowMs()
        {
            return now;
        }

        @Override
        public boolean inTox(final String chatId)
        {
            return inTox;
        }

        @Override
        public boolean synced(final String chatId)
        {
            return synced;
        }

        @Override
        public boolean isPublic(final String chatId)
        {
            return isPublic;
        }

        @Override
        public boolean community(final String chatId)
        {
            return community;
        }

        @Override
        public boolean wanted(final String chatId)
        {
            return wanted;
        }

        @Override
        public void reconnect(final String chatId)
        {
            did.add("reconnect");
        }

        @Override
        public void dropAssistedJoin(final String chatId)
        {
            did.add("dropAssistedJoin");
        }

        @Override
        public void tell(final String chatId, final GroupJoinRefusals.Reason reason)
        {
            told.add(reason.name());
        }

        @Override
        public void schedule(final long delayMs)
        {
            scheduled = delayMs;
        }

        @Override
        public void leave(final String chatId)
        {
            did.add("leave");
        }

        @Override
        public void joinById(final String chatId, final String password)
        {
            did.add("joinById:" + password);
        }
    }

    @Test
    public void the_invitations_of_version_2_step_by_step() throws Exception
    {
        final JsonObject doc = read(V2);
        assertEquals(2, doc.get("contract_version").getAsInt());
        assertEquals(GroupPasswordJoin.PASSWORD_LIMIT_BYTES, doc.get("password_limit_bytes").getAsInt());
        final JsonArray cases = doc.getAsJsonObject("cases").getAsJsonArray("invitation");
        assertEquals(16, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = text(c, "name");
            store();
            // What a case starts with: a password kept, a join by its ID that waits (as the profile keeps them).
            final GroupPasswordJoin start = new GroupPasswordJoin();
            start.held = text(c, "held");
            start.waits = c.has("waits") && c.get("waits").getAsBoolean();
            if (start.keepsAnything())
            {
                stored.put("kq_group_password_join:" + CHAT, start.serialized());
            }
            final StandIn core = new StandIn();
            final JsonArray steps = c.getAsJsonArray("steps");
            final JsonArray expected = c.getAsJsonArray("expect");
            assertEquals(name, steps.size(), expected.size());
            String lastFrom = null;
            for (int i = 0; i < steps.size(); i++)
            {
                final JsonObject step = steps.get(i).getAsJsonObject();
                final JsonObject expect = expected.get(i).getAsJsonObject();
                final String label = name + ", step " + (i + 1);
                List<String> done = new ArrayList<>();
                String password = null;
                Long wait = null;
                final int toldBefore = core.told.size();
                switch (text(step, "event"))
                {
                    case "invited":
                    {
                        lastFrom = text(step, "from");
                        final GroupPasswordJoin.Step taken = GroupPasswordJoin.invitedTo(CHAT, lastFrom);
                        done = taken.actions;
                        password = taken.password;
                        if (taken.has(GroupPasswordJoin.TAKE_BY_ITSELF))
                        {
                            GroupRefusals.askedAgain(CHAT);
                        }
                        break;
                    }
                    case "join":
                    {
                        final GroupPasswordJoin.Step taken = GroupPasswordJoin.joinCard(CHAT, lastFrom, text(step, "typed"));
                        done = taken.actions;
                        password = taken.password;
                        if (taken.has(GroupPasswordJoin.TAKE))
                        {
                            GroupRefusals.askedAgain(CHAT);
                        }
                        break;
                    }
                    case "refused":
                    {
                        core.now += 1_000L;
                        GroupRefusals.refused(core, CHAT, failType(text(step, "reason")));
                        final long due = GroupRefusals.RUNS.dueMs(CHAT);
                        wait = due < 0 ? null : (due - core.now) / 1000L;
                        break;
                    }
                    case "enter":
                    {
                        final GroupPasswordJoin.Step taken = GroupRefusals.enterPassword(core, CHAT, text(step, "typed"));
                        done = taken.actions;
                        password = taken.password;
                        break;
                    }
                    case "synced":
                        GroupRefusals.connected(CHAT);
                        break;
                    case "left":
                        GroupRefusals.left(CHAT);
                        break;
                    default:
                        throw new AssertionError(label + ": no such event");
                }
                final List<String> doExpected = new ArrayList<>();
                for (final JsonElement action : expect.getAsJsonArray("do"))
                {
                    doExpected.add(action.getAsString());
                }
                assertEquals(label + ": do", doExpected, done);
                assertEquals(label + ": password", text(expect, "password"), password);
                assertEquals(label + ": told", expect.get("told").getAsBoolean(), core.told.size() > toldBefore);
                final JsonElement waitExpected = expect.get("wait");
                assertEquals(label + ": wait", waitExpected.isJsonNull() ? null : waitExpected.getAsLong(), wait);
                assertEquals(label + ": offer", text(expect, "offer"),
                             GroupPasswordJoin.asksFor(CHAT) ? "enterPassword" : null);
                assertEquals(label + ": held", text(expect, "held"), GroupPasswordJoin.heldFor(CHAT));
                final String line = GroupPasswordJoin.lineFor(CHAT);
                assertEquals(label + ": line", text(expect, "line"), line == null || line.isEmpty() ? null : line);
                if (done.contains(GroupPasswordJoin.JOIN_BY_ID))
                {
                    // 9.3: the instance left, then the group joined by its ID with the password.
                    assertEquals(label, "joinById:" + password, core.did.get(core.did.size() - 1));
                    assertEquals(label, "leave", core.did.get(core.did.size() - 2));
                }
            }
        }
    }

    /**
     * KHANDAQ (X-3, section 6; the coordinator's decision of 12.12.2026): the founder's Set or None as this device set
     * it, kept with the profile as a fact, never the password; unknown for a group set elsewhere; gone with the group.
     */
    @Test
    public void the_founder_s_set_or_none_is_what_this_device_set()
    {
        assertNull(GroupPasswordJoin.setHere(CHAT));
        GroupPasswordJoin.noteSetHere(CHAT, true);
        assertEquals(Boolean.TRUE, GroupPasswordJoin.setHere(CHAT.toUpperCase(java.util.Locale.ROOT)));
        assertEquals("1", stored.get("kq_group_password_set:" + CHAT));
        GroupPasswordJoin.noteSetHere(CHAT, false);
        assertEquals(Boolean.FALSE, GroupPasswordJoin.setHere(CHAT));
        // A sync forgets the steps of an invitation, not the founder's fact.
        GroupRefusals.connected(CHAT);
        assertEquals(Boolean.FALSE, GroupPasswordJoin.setHere(CHAT));
        GroupRefusals.left(CHAT);
        assertNull(GroupPasswordJoin.setHere(CHAT));
        assertTrue(stored.isEmpty());
    }

    /** What is kept between starts of the app: the password, the join that waits and its line (9.6). */
    @Test
    public void a_join_that_waits_is_kept_with_the_profile_and_read_again()
    {
        final StandIn core = new StandIn();
        GroupPasswordJoin.invitedTo(CHAT, "aa11");
        GroupPasswordJoin.joinCard(CHAT, "aa11", null);
        GroupRefusals.refused(core, CHAT, failType("invalid_password"));
        GroupRefusals.enterPassword(core, CHAT, " secret ");
        final String row = stored.get("kq_group_password_join:" + CHAT);
        assertTrue(row, row != null && row.contains("secret"));
        // Another start: the steps are read again from the profile.
        final Map<String, String> kept = new HashMap<>(stored);
        store();
        stored.putAll(kept);
        assertTrue(GroupPasswordJoin.waitsFor(CHAT));
        assertEquals("secret", GroupPasswordJoin.heldFor(CHAT));
        assertEquals("aa11", GroupPasswordJoin.lineFor(CHAT));
        final GroupPasswordJoin.Step taken = GroupPasswordJoin.invitedTo(CHAT, "bb22");
        assertEquals(GroupPasswordJoin.TAKE_BY_ITSELF, taken.actions.get(0));
        assertEquals("secret", taken.password);
        // Synced: nothing of it is kept.
        GroupRefusals.connected(CHAT);
        assertNull(stored.get("kq_group_password_join:" + CHAT));
        assertNull(GroupPasswordJoin.fromSerialized("not json").held);
        // A chat id in capitals is the same group.
        GroupPasswordJoin.keepForJoinById(CHAT.toUpperCase(java.util.Locale.ROOT), " abc ");
        assertEquals("abc", GroupPasswordJoin.heldFor(CHAT));
    }
}
