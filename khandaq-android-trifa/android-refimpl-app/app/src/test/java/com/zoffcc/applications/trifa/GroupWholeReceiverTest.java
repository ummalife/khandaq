package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the receiver of the maps (02 6E) and texts of a group, where the
 * runs of the reference (LongTextVectorsTest, wholeRuns) do not reach: the 64 maps of a group, the first pushed out by
 * the next of any member; the end of a map at its 60th second to the millisecond, by the text that comes then and by
 * the timer; one member whatever the case of its key; and what the notice of a whole gives the app: its rows as the
 * app named them, its words with the block of its first part, and its map as it came. No key is known here, so every
 * map of a good form is taken unchecked (7.3); its signature is none.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupWholeReceiverTest
{
    private static final String GROUP = "6e".repeat(32);
    /** The block of a topic (docs/DESIGN-group-topics.md 12.2) and its line feed. */
    private static final String BLOCK = "[KQ|t|91afa260d5159acd]\n";
    private static final GroupLiveSignature.Keys NO_KEY = new GroupLiveSignature.Keys()
    {
        @Override
        public String ours(final String groupId)
        {
            return null;
        }

        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            return null;
        }

        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return null;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return false;
        }
    };

    @Before
    public void noKeyKnown()
    {
        GroupWholeMap.useForTest(NO_KEY, null);
    }

    @After
    public void appKeys()
    {
        GroupWholeMap.useForTest(null, null);
    }

    /**
     * A group keeps 64 maps that wait: 8 of each of 8 members here, the first of them holding its first part. The map
     * of a ninth member pushes that one out, as it comes, and its part notifies then, a message of its own.
     */
    @Test
    public void theMapAfterSixtyFourOfAGroupPushesOutItsFirst()
    {
        final WholeReceiverProbe receiver = new WholeReceiverProbe(GROUP);
        assertEquals("[]", said(map(receiver, member(1), 0, "a1", "z")));
        assertEquals("taken, its notification held", "[]",
                     said(receiver.text(100, member(1), bytes("a1"), 1)));
        long at = 2;
        for (int m = 1; m <= 8; m++)
        {
            for (int k = (m == 1) ? 1 : 0; k < 8; k++)
            {
                assertEquals("map " + k + " of member " + m, "[]",
                             said(map(receiver, member(m), at++, "m" + m + "k" + k, "z")));
            }
        }
        assertEquals("[65 [100]]", said(map(receiver, member(9), at, "n9", "z")));
        assertEquals("the map pushed out takes no more", "[66 [101]]",
                     said(receiver.text(101, member(1), bytes("z"), 66)));
    }

    /**
     * A map waits 60 s from when it came: a text that comes at its 60th second to the millisecond finds it ended, its
     * part notified then and the text a message of its own; a millisecond before, the text is its last part.
     */
    @Test
    public void aMapEndsAtItsSixtiethSecondToTheMillisecond()
    {
        final WholeReceiverProbe late = new WholeReceiverProbe(GROUP);
        map(late, member(1), 0, "ab", "cd");
        assertEquals("[]", said(late.text(1, member(1), bytes("ab"), 1)));
        assertEquals("[60000 [1], 60000 [2]]", said(late.text(2, member(1), bytes("cd"), 60_000)));

        final WholeReceiverProbe inTime = new WholeReceiverProbe(GROUP);
        map(inTime, member(1), 0, "ab", "cd");
        assertEquals("[]", said(inTime.text(1, member(1), bytes("ab"), 1)));
        assertEquals("[59999 [1, 2] abcd]", said(inTime.text(2, member(1), bytes("cd"), 59_999)));
    }

    /**
     * The timer the app sets for each map: a map ends at its 60th second, and its parts notify at that time, also
     * when the timer comes later; the maps end in the order they came, and an ended map takes no text after.
     */
    @Test
    public void theTimerEndsEachMapAtItsSixtiethSecondInTheOrderTheyCame()
    {
        final WholeReceiverProbe receiver = new WholeReceiverProbe(GROUP);
        map(receiver, member(1), 0, "ab", "cd");
        assertEquals("[]", said(receiver.text(1, member(1), bytes("ab"), 5)));
        map(receiver, member(2), 30_000, "efg", "h");
        assertEquals("[]", said(receiver.text(2, member(2), bytes("efg"), 30_001)));
        assertEquals("[]", said(receiver.tick(59_999)));
        assertEquals("[60000 [1]]", said(receiver.tick(60_000)));
        assertEquals("[]", said(receiver.tick(60_001)));
        assertEquals("[90000 [2]]", said(receiver.tick(120_000)));
        assertEquals("[120001 [3]]", said(receiver.text(3, member(1), bytes("cd"), 120_001)));

        final WholeReceiverProbe both = new WholeReceiverProbe(GROUP);
        map(both, member(2), 0, "ab", "cd");
        map(both, member(1), 10, "efg", "h");
        both.text(1, member(1), bytes("efg"), 11);
        both.text(2, member(2), bytes("ab"), 12);
        assertEquals("[60000 [2], 60010 [1]]", said(both.tick(100_000)));
    }

    /** A member is its key, whatever the case of its letters: the app has it in capitals, toxcore in small ones. */
    @Test
    public void aMemberIsItsKeyWhateverTheCaseOfItsLetters()
    {
        final WholeReceiverProbe receiver = new WholeReceiverProbe(GROUP);
        final String upper = member(10);
        final String lower = upper.toLowerCase(Locale.ROOT);
        map(receiver, lower, 0, "ab", "cd");
        assertEquals("[]", said(receiver.text(7, upper, bytes("ab"), 1)));
        assertEquals("[2 [7, 9] abcd]", said(receiver.text(9, lower, bytes("cd"), 2)));
    }

    /**
     * The notice of a whole: its rows as the app named them, in the order of its parts; its words, the block of its
     * first part and its parts put together without theirs; and its map, the bytes the app gave as the map, those
     * after them not. A text of its own has a notice of its row alone, with no words and no map.
     */
    @Test
    public void aWholeGivesItsRowsItsWordsAndItsMapAsItCame()
    {
        final WholeReceiverProbe receiver = new WholeReceiverProbe(GROUP);
        // Cyrillic, two bytes a letter: each part ends between two letters.
        final String one = "\u041c\u0438\u0440 ";
        final String two = "\u0432\u0430\u043c";
        final String three = " \u0432\u0441\u0435\u043c";
        final byte[] packet = packet(one, two, three);
        final byte[] given = Arrays.copyOf(packet, packet.length + 3);
        given[packet.length] = 0x02;
        assertEquals("[]", said(receiver.map(member(1), given, packet.length, 0)));
        assertEquals("[]", said(receiver.text(205, member(1), bytes(BLOCK + one), 1)));
        assertEquals("[]", said(receiver.text(101, member(1), bytes(BLOCK + two), 2)));
        final List<WholeReceiverProbe.Notice> whole = receiver.text(999, member(1), bytes(BLOCK + three), 3);
        assertEquals(1, whole.size());
        assertEquals(3L, whole.get(0).at);
        assertArrayEquals(new long[]{205, 101, 999}, whole.get(0).rows);
        assertEquals(BLOCK + one + two + three, whole.get(0).words);
        assertArrayEquals(packet, whole.get(0).map);

        final List<WholeReceiverProbe.Notice> own = receiver.text(1000, member(1), bytes("ok"), 4);
        assertEquals(1, own.size());
        assertEquals(4L, own.get(0).at);
        assertArrayEquals(new long[]{1000}, own.get(0).rows);
        assertNull(own.get(0).words);
        assertNull(own.get(0).map);
    }

    /** The key of member n, in capitals as the app keeps keys. */
    private static String member(final int n)
    {
        return String.format(Locale.ROOT, "%02X", n).repeat(32);
    }

    private static byte[] bytes(final String text)
    {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** The map of these parts, its signature none: taken unchecked, since no key is known. */
    private static byte[] packet(final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(bytes(part));
        }
        return GroupWholeMap.packet(GroupWholeMap.signed(bytes), new byte[NgcHistSigParser.SIGNATURE_SIZE]);
    }

    private static List<WholeReceiverProbe.Notice> map(final WholeReceiverProbe receiver, final String member,
                                                       final long at, final String... parts)
    {
        final byte[] packet = packet(parts);
        return receiver.map(member, packet, packet.length, at);
    }

    /** The notices, each its time, its rows and the words of a whole. */
    private static String said(final List<WholeReceiverProbe.Notice> notices)
    {
        final List<String> out = new ArrayList<>();
        for (final WholeReceiverProbe.Notice notice : notices)
        {
            out.add(notice.at + " " + Arrays.toString(notice.rows)
                    + ((notice.words != null) ? " " + notice.words : ""));
        }
        return out.toString();
    }
}
