package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6, 19, 20, 54 and 55): who manages the topics of a group, the id
 * of a topic we open, the title the sheet takes, and the event each change writes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicManageTest
{
    private static final String GROUP = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String LESSONS = "91afa260d5159acd";
    private static final long NOW_S = 1_798_106_400L;
    private static final String BOOKS = "\uD83D\uDCDA";

    private final boolean[] connected = {true};
    private final int[] role = {AirGroupModel.ROLE_MODERATOR};
    private AirLiveOverride.Source before;

    @Before
    public void setUp()
    {
        before = AirLiveOverride.source;
        AirLiveOverride.source = new AirLiveOverride.Source()
        {
            @Override
            public boolean ownsFriend(final String publicKey)
            {
                return false;
            }

            @Override
            public boolean ownsGroup(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId);
            }

            @Override
            public boolean groupConnected(final String groupId)
            {
                return connected[0];
            }

            @Override
            public int groupSelfRole(final String groupId)
            {
                return role[0];
            }

            @Override
            public String groupSelfPublicKey(final String groupId)
            {
                return null;
            }

            @Override
            public List<HelperGroup.GroupMemberDisplay> groupMembers(final String groupId)
            {
                return Collections.emptyList();
            }

            @Override
            public long[] groupCounts(final String groupId)
            {
                return new long[]{1, 0};
            }
        };
    }

    @After
    public void tearDown()
    {
        AirLiveOverride.source = before;
    }

    /** Rules 19 and 55: a founder and a moderator online in the group manage its topics, up to 100 of them. */
    @Test
    public void a_founder_and_a_moderator_online_in_the_group_manage_its_topics()
    {
        assertTrue(ForumTopicManage.manages(true, AirGroupModel.ROLE_FOUNDER));
        assertTrue(ForumTopicManage.manages(true, AirGroupModel.ROLE_MODERATOR));
        assertFalse(ForumTopicManage.manages(false, AirGroupModel.ROLE_FOUNDER));
        assertFalse(ForumTopicManage.manages(true, AirGroupModel.ROLE_USER));
        assertFalse(ForumTopicManage.manages(true, AirGroupModel.ROLE_OBSERVER));
        assertFalse(ForumTopicManage.manages(true, AirGroupModel.ROLE_UNKNOWN));
        assertTrue(ForumTopicManage.weManage(GROUP));
        connected[0] = false;
        assertFalse(ForumTopicManage.weManage(GROUP));
        connected[0] = true;
        role[0] = AirGroupModel.ROLE_USER;
        assertFalse(ForumTopicManage.weManage(GROUP));
        role[0] = AirGroupModel.ROLE_FOUNDER;
        assertTrue(ForumTopicManage.weManage(GROUP));
        assertFalse(ForumTopicManage.weManage(null));
        assertTrue(ForumTopicManage.opensMore(0));
        assertTrue(ForumTopicManage.opensMore(99));
        assertFalse(ForumTopicManage.opensMore(100));
    }

    /** 12.1: the id of a topic we open is 8 bytes at random, never all zero, and none of those held. */
    @Test
    public void a_new_topic_takes_an_id_at_random_never_all_zero_nor_one_held()
    {
        final byte[][] draws = {new byte[8], bytes(LESSONS), bytes("0123456789ABCDEF")};
        final int[] drawn = {0};
        final Random random = new Random()
        {
            @Override
            public void nextBytes(final byte[] out)
            {
                System.arraycopy(draws[drawn[0]++], 0, out, 0, out.length);
            }
        };
        final Map<String, Object> held = new HashMap<>();
        held.put(LESSONS, Boolean.TRUE);
        assertEquals("0123456789abcdef", ForumTopicManage.newId(random, held));
        assertEquals(3, drawn[0]);
    }

    /** Rule 6: a title is what was typed without the white space around it, 1 to 128 bytes, no control character. */
    @Test
    public void a_title_is_what_was_typed_without_the_white_space_around_it()
    {
        assertEquals("Lessons", ForumTopicManage.title("  Lessons \n"));
        assertNull(ForumTopicManage.title(null));
        assertNull(ForumTopicManage.title(""));
        assertNull(ForumTopicManage.title(" \t "));
        assertNull(ForumTopicManage.title("Les\u0007sons"));
        final char[] most = new char[64];
        Arrays.fill(most, '\u0436');
        assertEquals(new String(most), ForumTopicManage.title(new String(most)));
        assertNull(ForumTopicManage.title(new String(most) + "a"));
    }

    /**
     * Rules 6 and 20: the event of each change, its sentence in the writer's words (WireWords; English here), its at
     * now for new and past what is held for the others; close and open say the title held, Unnamed topic with none.
     */
    @Test
    public void an_event_says_its_topic_in_the_writers_words_with_the_at_of_rule_20()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final String opened = ForumTopicManage.eventText(words, LESSONS, ForumTopicRules.OP_NEW, BOOKS, "Lessons",
                                                         null, NOW_S);
        assertEquals("[KQ|tc|" + LESSONS + "|new|" + NOW_S + "|" + BOOKS + "|"
                     + ForumTopicRules.b64("Lessons".getBytes(StandardCharsets.UTF_8))
                     + "]\nNew topic: \u00ABLessons\u00BB", opened);
        final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(opened);
        assertNotNull(read.event);
        assertEquals(BOOKS, read.event.icon);
        assertEquals("Lessons", read.event.title);
        final byte[] opener = new byte[32];
        Arrays.fill(opener, (byte) 0x22);
        final ForumTopicListRules.Topic held = new ForumTopicListRules.Topic(
                NOW_S, opener, NOW_S + 50L, BOOKS.getBytes(StandardCharsets.UTF_8),
                "Lessons".getBytes(StandardCharsets.UTF_8), NOW_S + 70L, false);
        assertEquals("[KQ|tc|" + LESSONS + "|close|" + (NOW_S + 71L) + "||]\nTopic closed: \u00ABLessons\u00BB",
                     ForumTopicManage.eventText(words, LESSONS, ForumTopicRules.OP_CLOSE, "", null, held, NOW_S));
        assertEquals("[KQ|tc|" + LESSONS + "|edit|" + (NOW_S + 51L) + "||"
                     + ForumTopicRules.b64("Rules".getBytes(StandardCharsets.UTF_8))
                     + "]\nTopic renamed: \u00ABRules\u00BB",
                     ForumTopicManage.eventText(words, LESSONS, ForumTopicRules.OP_EDIT, "", "Rules", held, NOW_S));
        assertEquals("[KQ|tc|" + LESSONS + "|open|" + (NOW_S + 200L) + "||]\nTopic reopened: \u00ABLessons\u00BB",
                     ForumTopicManage.eventText(words, LESSONS, ForumTopicRules.OP_OPEN, "", null, held,
                                                NOW_S + 200L));
        assertEquals("[KQ|tc|" + LESSONS + "|open|" + NOW_S + "||]\nTopic reopened: \u00ABUnnamed topic\u00BB",
                     ForumTopicManage.eventText(words, LESSONS, ForumTopicRules.OP_OPEN, "", null, null, NOW_S));
        // Its words are the writer's when every client reads them, else English (WireWords).
        assertTrue(ChatPinsTest.bare(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/"
                                                       + "ForumTopicManage.java"))
                           .contains("finalContextwords=WireWords.context(context);"));
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
