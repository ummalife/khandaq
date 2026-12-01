package com.zoffcc.applications.trifa;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026): what lets a copy of a group's custom packet change nothing (GroupPacketCopiesTest) is kept
 * within bounds: the time of each member's newest reaction on a message, and the offers of contacts answered here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPacketCopiesBoundsTest
{
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String MEMBER = "89ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF01234567";
    private static final String NONCE = "0102030405060708";

    @Test
    public void the_time_of_a_reaction_stays_with_the_reactions_and_out_of_sight() throws Exception
    {
        String json = HelperMessageReaction.applyActor(null, actor(1), "👍", true);
        json = HelperMessageReaction.withGroupReactionTime(json, actor(1), 100L);
        assertEquals(100L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertEquals(0L, HelperMessageReaction.groupReactionTime(json, actor(2)));
        assertEquals("👍", HelperMessageReaction.actorEmoji(json, actor(1)));

        // Our own reaction, a removal and a newer time keep it; nobody is found in it.
        json = HelperMessageReaction.applyActor(json, HelperMessageReaction.OWN_MARKER, "🔥", true);
        json = HelperMessageReaction.applyActor(json, actor(1), "👍", false);
        assertEquals(100L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertNull(HelperMessageReaction.actorEmoji(json, actor(1)));
        assertNull(HelperMessageReaction.actorEmoji(json, ""));
        json = HelperMessageReaction.withGroupReactionTime(json, actor(1), 4_294_967_295L);
        assertEquals(4_294_967_295L, HelperMessageReaction.groupReactionTime(json, actor(1)));

        // With no reaction left the times are all there is: no chip, and still the time.
        json = HelperMessageReaction.applyActor(json, HelperMessageReaction.OWN_MARKER, "🔥", false);
        assertNotNull(json);
        assertEquals(1, new JSONArray(json).length());
        assertEquals(0, new JSONArray(json).getJSONObject(0).getJSONArray("p").length());
        assertEquals(4_294_967_295L, HelperMessageReaction.groupReactionTime(json, actor(1)));

        // Twelve emoji still find their places, the times not counted among them; a thirteenth does not.
        final String[] emoji = {"❤️", "👍", "👎", "😂", "😮", "😢", "🔥", "🙏", "👏", "🎉", "💯", "🤝", "🌙"};
        for (int i = 0; i < emoji.length; i++)
        {
            json = HelperMessageReaction.applyActor(json, actor(10 + i), emoji[i], true);
        }
        assertEquals("🤝", HelperMessageReaction.actorEmoji(json, actor(21)));
        assertNull(HelperMessageReaction.actorEmoji(json, actor(22)));
        assertEquals(4_294_967_295L, HelperMessageReaction.groupReactionTime(json, actor(1)));
    }

    @Test
    public void the_reaction_times_kept_stay_bounded() throws Exception
    {
        // As many times as members may react to a message; the oldest of a member who shows no reaction goes first.
        final int max = HelperMessageReaction.MAX_REACTION_TIMES;
        final JSONObject times = new JSONObject();
        for (int i = 0; i < max; i++)
        {
            times.put(actor(i), 1000L + i);
        }
        final JSONObject shown = new JSONObject();
        shown.put("e", "👍");
        shown.put("p", new JSONArray(Collections.singletonList(actor(0))));
        final JSONObject kept = new JSONObject();
        kept.put("e", "");
        kept.put("p", new JSONArray());
        kept.put("t", times);
        final String full = new JSONArray(Arrays.asList(shown, kept)).toString();

        String json = HelperMessageReaction.withGroupReactionTime(full, actor(max), 5000L);
        assertEquals(max, timesIn(json));
        assertEquals(1000L, HelperMessageReaction.groupReactionTime(json, actor(0)));
        assertEquals(0L, HelperMessageReaction.groupReactionTime(json, actor(1)));
        assertEquals(1002L, HelperMessageReaction.groupReactionTime(json, actor(2)));
        assertEquals(5000L, HelperMessageReaction.groupReactionTime(json, actor(max)));
        assertEquals("👍", HelperMessageReaction.actorEmoji(json, actor(0)));

        // A member already kept takes a newer time in place.
        json = HelperMessageReaction.withGroupReactionTime(json, actor(2), 6000L);
        assertEquals(max, timesIn(json));
        assertEquals(6000L, HelperMessageReaction.groupReactionTime(json, actor(2)));
    }

    @Test
    public void the_offers_answered_stay_bounded_and_read_back()
    {
        final String key = AirRequestStore.offerKey(" " + GROUP.toUpperCase(Locale.ROOT),
                                                    MEMBER.toLowerCase(Locale.ROOT), NONCE.toUpperCase(Locale.ROOT));
        assertEquals(GROUP + ":" + MEMBER + ":" + NONCE, key);
        assertNull(AirRequestStore.offerKey(GROUP, MEMBER.substring(2), NONCE));
        assertNull(AirRequestStore.offerKey(GROUP, MEMBER, NONCE + "00"));
        assertNull(AirRequestStore.offerKey("", MEMBER, NONCE));
        assertNull(AirRequestStore.offerKey(GROUP + ":x", MEMBER, NONCE));
        assertNull(AirRequestStore.offerKey(null, MEMBER, NONCE));

        final int max = AirRequestStore.MAX_ANSWERED;
        List<String> answered = Collections.emptyList();
        for (int i = 0; i <= max; i++)
        {
            answered = AirRequestStore.withAnswered(answered, offer(i), max);
        }
        assertEquals(max, answered.size());
        assertFalse(answered.contains(offer(0)));
        assertEquals(offer(max), answered.get(max - 1));
        // Answered again, it is the newest.
        answered = AirRequestStore.withAnswered(answered, offer(1), max);
        assertEquals(max, answered.size());
        assertEquals(offer(1), answered.get(max - 1));

        assertEquals(answered, AirRequestStore.decodeAnswered(AirRequestStore.encodeAnswered(answered), max));
        assertEquals(Collections.singletonList(offer(3)),
                     AirRequestStore.decodeAnswered("[\"" + offer(3) + "\", 5, \"a:b:c\", null, {}]", max));
        assertTrue(AirRequestStore.decodeAnswered("{", max).isEmpty());
        assertTrue(AirRequestStore.decodeAnswered(null, max).isEmpty());
    }

    private static String actor(final int n)
    {
        return String.format(Locale.ROOT, "%064X", n);
    }

    @Test
    public void our_reactions_on_a_message_go_with_times_that_grow()
    {
        assertEquals(1000L, HelperMessageReaction.nextReactionTime(0L, 1000L));
        assertEquals(1000L, HelperMessageReaction.nextReactionTime(997L, 1000L));
        assertEquals(1001L, HelperMessageReaction.nextReactionTime(1000L, 1000L));
        assertEquals(1002L, HelperMessageReaction.nextReactionTime(1001L, 1000L));
        assertEquals(1000L, HelperMessageReaction.nextReactionTime(4_294_967_295L, 1000L));

        // Three taps on one message in one second and one on another: each message goes its own way, and once the
        // clock is past the last, now goes again.
        final String one = GROUP + ":times-one";
        final String other = GROUP + ":times-other";
        assertEquals(2000L, HelperMessageReaction.nextGroupReactionTime(one, 2000L));
        assertEquals(2001L, HelperMessageReaction.nextGroupReactionTime(one, 2000L));
        assertEquals(2000L, HelperMessageReaction.nextGroupReactionTime(other, 2000L));
        assertEquals(2002L, HelperMessageReaction.nextGroupReactionTime(one, 2000L));
        assertEquals(2003L, HelperMessageReaction.nextGroupReactionTime(one, 2003L));
        assertEquals(2010L, HelperMessageReaction.nextGroupReactionTime(other, 2010L));
    }

    private static String offer(final int n)
    {
        return AirRequestStore.offerKey(GROUP, MEMBER, String.format(Locale.ROOT, "%016x", n));
    }

    private static int timesIn(final String json) throws Exception
    {
        final JSONArray entries = new JSONArray(json);
        for (int i = 0; i < entries.length(); i++)
        {
            final JSONObject times = entries.getJSONObject(i).optJSONObject("t");
            if (times != null)
            {
                return times.length();
            }
        }
        return 0;
    }
}
