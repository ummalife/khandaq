package com.zoffcc.applications.trifa;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Locale;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-46, 26.12.2026; docs/MESSAGE-MENU.md section 3.6): when each reaction of a group's message was given,
 * as the list Who reacted shows it. It is kept beside the time of each member's newest packet, in the same entry
 * ("s" beside "t"): the time the packet carried, never later than it came here, the time it came for a packet without
 * one, and ours when it was picked. A record kept before it has the time of the packet alone, shown never later than
 * now. GroupPacketCopiesTest runs it through the receive path.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupReactionTimesTest
{
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String actor(final int n)
    {
        return String.format(Locale.ROOT, "%064X", n);
    }

    @Test
    public void when_a_reaction_was_given_is_kept_beside_the_time_of_its_packet() throws Exception
    {
        String json = HelperMessageReaction.applyActor(null, actor(1), "👍", true);
        json = WhoReactedApi.withGroupReactionTimes(json, actor(1), 100L, 90L);
        assertEquals(100L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertEquals(90L, WhoReactedApi.groupReactionShownTime(json, actor(1)));
        assertEquals("👍", HelperMessageReaction.actorEmoji(json, actor(1)));
        // A time of 0 leaves the one kept, of either.
        json = WhoReactedApi.withGroupReactionTimes(json, actor(1), 120L, 0L);
        assertEquals(120L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertEquals(90L, WhoReactedApi.groupReactionShownTime(json, actor(1)));
        json = WhoReactedApi.withGroupReactionTimes(json, actor(1), 0L, 95L);
        assertEquals(120L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertEquals(95L, WhoReactedApi.groupReactionShownTime(json, actor(1)));
        assertEquals(0L, WhoReactedApi.groupReactionShownTime(json, actor(2)));

        // Ours alone: the entry holds an empty "t" still, by which every client knows it, and stays last.
        String ours = WhoReactedApi.withGroupReactionTimes(
                HelperMessageReaction.applyActor(null, OWN, "❤️", true), OWN, 0L, 50L);
        final JSONObject entry = new JSONArray(ours).getJSONObject(1);
        assertEquals(0, entry.getJSONObject("t").length());
        assertEquals(50L, entry.getJSONObject("s").getLong(OWN));
        assertEquals("❤️", HelperMessageReaction.actorEmoji(ours, OWN));
        ours = HelperMessageReaction.applyActor(ours, actor(1), "👍", true);
        assertEquals(50L, WhoReactedApi.groupReactionShownTime(ours, OWN));
        assertTrue(new JSONArray(ours).getJSONObject(2).has("s"));

        // No time given, no "s": the entry is the one a build before this version writes.
        final String sent = HelperMessageReaction.withGroupReactionTime(
                HelperMessageReaction.applyActor(null, actor(1), "👍", true), actor(1), 100L);
        assertFalse(new JSONArray(sent).getJSONObject(1).has("s"));
    }

    @Test
    public void the_list_shows_the_time_kept_else_that_of_the_packet_never_later_than_now() throws Exception
    {
        final long now = 1000L;
        String json = HelperMessageReaction.applyActor(null, actor(1), "👍", true);
        assertEquals(0L, WhoReactedApi.groupReactionShownAt(json, actor(1), now));
        json = HelperMessageReaction.withGroupReactionTime(json, actor(1), 5000L);
        assertEquals(now, WhoReactedApi.groupReactionShownAt(json, actor(1), now));
        json = HelperMessageReaction.withGroupReactionTime(json, actor(1), 400L);
        assertEquals(400L, WhoReactedApi.groupReactionShownAt(json, actor(1), now));
        json = WhoReactedApi.withGroupReactionTimes(json, actor(1), 0L, 300L);
        assertEquals(300L, WhoReactedApi.groupReactionShownAt(json, actor(1), now));
        assertEquals(300L, WhoReactedApi.shownAt(WhoReactedApi.timesEntry(new JSONArray(json)),
                                                         actor(1), now));
        assertNull(WhoReactedApi.timesEntry(new JSONArray("[{\"e\":\"👍\",\"p\":[\"x\"]}]")));
        assertEquals(0L, WhoReactedApi.shownAt(null, actor(1), now));
        assertEquals(0L, WhoReactedApi.groupReactionShownAt(null, actor(1), now));
        assertEquals(0L, WhoReactedApi.groupReactionShownAt("not json", actor(1), now));

        // Kept when a reaction comes: its packet's time, never later than it came; the time it came for none.
        assertEquals(400L, WhoReactedApi.shownTimeOf(400L, now));
        assertEquals(now, WhoReactedApi.shownTimeOf(5000L, now));
        assertEquals(now, WhoReactedApi.shownTimeOf(0L, now));
        WhoReactedApi.clock(() -> 777L);
        try
        {
            assertEquals(777L, WhoReactedApi.nowSeconds());
        }
        finally
        {
            WhoReactedApi.clock(null);
        }
        assertTrue(Math.abs(WhoReactedApi.nowSeconds() - System.currentTimeMillis() / 1000L) < 5L);
    }

    @Test
    public void the_times_given_stay_within_the_bound_of_the_times_kept() throws Exception
    {
        // As many members timed as may react to a message, by either time; the oldest of a member who shows no
        // reaction goes first, by the newer of their two times, and never the member just timed.
        final int max = HelperMessageReaction.MAX_REACTION_TIMES;
        String json = HelperMessageReaction.applyActor(null, actor(0), "👍", true);
        for (int i = 0; i < max; i++)
        {
            json = (i % 2 == 0) ? WhoReactedApi.withGroupReactionTimes(json, actor(i), 1000L + i, 0L)
                                : WhoReactedApi.withGroupReactionTimes(json, actor(i), 0L, 1000L + i);
        }
        assertEquals(max, timed(json));
        json = WhoReactedApi.withGroupReactionTimes(json, actor(max), 0L, 5000L);
        assertEquals(max, timed(json));
        assertEquals(1000L, HelperMessageReaction.groupReactionTime(json, actor(0)));
        assertEquals(0L, WhoReactedApi.groupReactionShownTime(json, actor(1)));
        assertEquals(1002L, HelperMessageReaction.groupReactionTime(json, actor(2)));
        assertEquals(5000L, WhoReactedApi.groupReactionShownTime(json, actor(max)));
        assertEquals("👍", HelperMessageReaction.actorEmoji(json, actor(0)));
    }

    @Test
    public void ours_is_kept_when_picked_and_a_whole_made_takes_along_when_each_was_given()
    {
        final String own = bare(body(read(JAVA + "HelperMessageReaction.java"), "static void toggleOwnGroupReaction("));
        assertTrue(own.contains("finalStringnewJson=toggledOwn(gm.reactions,emoji);"));
        assertTrue(own.contains("finalStringkept=add?withGroupReactionTimes(newJson,OWN_MARKER,0,nowSeconds()):newJson;"
                                + "finalbooleanaddressable=groupRowAddressable(gm);"
                                + "orma.updateGroupMessage().idEq(gm.id).reactions(kept)."));
        assertTrue(own.contains("gm.reactions=kept;"));
        final String comes = bare(body(read(JAVA + "HelperMessageReaction.java"),
                                       "static void handleIncomingGroupReaction("));
        assertTrue(comes.contains("finalbooleangiven=add&&!emoji.equals(actorEmoji(oldJson,actor))"
                                  + "&&emoji.equals(actorEmoji(applied,actor));"
                                  + "finallongsentAt=(time!=0&&!sameSecond)?time:0;"
                                  + "finallongshownAt=given?shownTimeOf(time,nowSeconds()):0;"));
        final String whole = bare(body(read(JAVA + "GroupWholeBook.java"), "private static void oneReactions("));
        assertTrue(whole.contains("finallonggiven=(emoji==null)?0:HelperMessageReaction.groupReactionShownTime("
                                  + "part.reactions,actor);"));
        assertTrue(whole.contains("reactions=HelperMessageReaction.withGroupReactionTimes(reactions,actor,0,given);"));
        assertTrue(whole.contains("reactions=HelperMessageReaction.withGroupReactionTimes(reactions,actor,"
                                  + "(time>kept)?time:0,given);"));
    }

    /** How many members the entry of the times names, by either time. */
    private static int timed(final String json) throws Exception
    {
        final JSONObject entry = WhoReactedApi.timesEntry(new JSONArray(json));
        final java.util.Set<String> keys = new java.util.HashSet<>();
        for (final String name : new String[]{"t", "s"})
        {
            final JSONObject times = entry.optJSONObject(name);
            for (final java.util.Iterator<String> it = (times == null) ? null : times.keys();
                 (it != null) && it.hasNext(); )
            {
                keys.add(it.next());
            }
        }
        return keys.size();
    }
}
