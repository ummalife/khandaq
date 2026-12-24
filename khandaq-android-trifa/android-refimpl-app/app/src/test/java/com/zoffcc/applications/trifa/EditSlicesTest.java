package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 6.2): an edit of version 2 of 186 is put together again whole, in any order, and
 * a receiver holds at most 2 edits being put together for a friend and 16 in all, a new one pushing out the one fed
 * longest ago, and drops one fed nothing for 60 s. The cases of the reference run in LongTextVectorsTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class EditSlicesTest
{
    private static final String HASH = "4E0E8F760A3E9FC0675BB300813D79C545C5EF5338EC726D5F6650B01E31970D";
    private static final long FRIEND = 50_601L;

    @Test
    public void aLongEditGoesInSlicesAndComesBackWholeInAnyOrder()
    {
        final StringBuilder words = new StringBuilder();
        for (int i = 0; i < HelperMessageEdit.MAX_EDIT_TEXT_CHARS; i++)
        {
            words.append((i % 7 == 6) ? ' ' : '\u0436');
        }
        final String text = words.toString();
        final List<byte[]> packets = HelperMessageEdit.buildFriendEditPackets(HASH, 1_798_110_000L, text);
        assertNotNull(packets);
        assertEquals((text.getBytes(StandardCharsets.UTF_8).length + EditSlices.SLICE_BYTES - 1) / EditSlices.SLICE_BYTES,
                     packets.size());
        final List<byte[]> shuffled = new ArrayList<>(packets);
        Collections.reverse(shuffled);
        final EditSlices.Assembler slices = new EditSlices.Assembler();
        EditSlices.Edit edit = null;
        for (int i = 0; i < shuffled.size(); i++)
        {
            final byte[] packet = shuffled.get(i);
            edit = HelperMessageEdit.readFriendEdit(FRIEND, packet, packet.length, slices, 1_000L);
            if (i < shuffled.size() - 1)
            {
                assertNull(edit);
            }
        }
        assertNotNull(edit);
        assertEquals(2, edit.version);
        assertEquals(HASH, edit.hashHex);
        assertEquals(1_798_110_000L, edit.editTs);
        assertEquals(text, edit.text);
        assertEquals(0, slices.size());
    }

    @Test
    public void anEditOfUpTo1300BytesStaysOnePacketOfVersion1()
    {
        final List<byte[]> packets = HelperMessageEdit.buildFriendEditPackets(HASH, 7L, "Fixed words");
        assertNotNull(packets);
        assertEquals(1, packets.size());
        assertEquals(1, packets.get(0)[3]);
        final EditSlices.Edit edit = HelperMessageEdit.readFriendEdit(FRIEND, packets.get(0), packets.get(0).length,
                                                                      new EditSlices.Assembler(), 0L);
        assertNotNull(edit);
        assertEquals(1, edit.version);
        assertEquals("Fixed words", edit.text);
    }

    @Test
    public void aFriendHasTwoEditsBeingPutTogetherAndANewOnePushesOutTheOneFedLongestAgo()
    {
        final EditSlices.Assembler slices = new EditSlices.Assembler();
        assertNull(feed(slices, FRIEND, 1L, 0, 2, "a", 0L));
        assertNull(feed(slices, FRIEND, 2L, 0, 2, "b", 1_000L));
        assertNull(feed(slices, FRIEND, 3L, 0, 2, "c", 2_000L));
        assertEquals(2, slices.size());
        // The second and the third end; the first was pushed out, and its last slice starts it again, alone.
        assertEquals("bB", feed(slices, FRIEND, 2L, 1, 2, "B", 3_000L).text);
        assertEquals("cC", feed(slices, FRIEND, 3L, 1, 2, "C", 4_000L).text);
        assertNull(feed(slices, FRIEND, 1L, 1, 2, "A", 5_000L));
        assertEquals(1, slices.size());
    }

    @Test
    public void sixteenAreBeingPutTogetherInAllAndANewOnePushesOutTheOneFedLongestAgo()
    {
        final EditSlices.Assembler slices = new EditSlices.Assembler();
        for (int friend = 0; friend < EditSlices.ASSEMBLIES_ALL; friend++)
        {
            assertNull(feed(slices, friend, 9L, 0, 2, "x", friend * 1_000L));
        }
        assertEquals(EditSlices.ASSEMBLIES_ALL, slices.size());
        assertNull(feed(slices, 99L, 9L, 0, 2, "x", 20_000L));
        assertEquals(EditSlices.ASSEMBLIES_ALL, slices.size());
        // The second friend's is still there; the first friend's went, and its last slice starts it again, alone.
        assertEquals("xy", feed(slices, 1L, 9L, 1, 2, "y", 21_000L).text);
        assertNull(feed(slices, 0L, 9L, 1, 2, "y", 22_000L));
        assertEquals(EditSlices.ASSEMBLIES_ALL, slices.size());
    }

    @Test
    public void anEditFedNothingFor60SecondsIsDroppedAndASliceHeldAlreadyFeedsNothing()
    {
        final EditSlices.Assembler slices = new EditSlices.Assembler();
        assertNull(feed(slices, FRIEND, 1L, 0, 2, "a", 0L));
        assertEquals("ab", feed(slices, FRIEND, 1L, 1, 2, "b", EditSlices.ASSEMBLY_IDLE_MS - 1L).text);

        assertNull(feed(slices, FRIEND, 2L, 0, 2, "a", 100_000L));
        // The same slice again is dropped and feeds nothing: 60 s after the first, the edit is dropped.
        assertNull(feed(slices, FRIEND, 2L, 0, 2, "a", 150_000L));
        assertNull(feed(slices, FRIEND, 2L, 1, 2, "b", 100_000L + EditSlices.ASSEMBLY_IDLE_MS));
        assertEquals(1, slices.size());
    }

    /** A packet 186 of version 2 from {@code friend}, of an edit at {@code editTs}, with the slice {@code words}. */
    private static EditSlices.Edit feed(final EditSlices.Assembler slices, final long friend, final long editTs,
                                        final int index, final int count, final String words, final long now)
    {
        final byte[] slice = words.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[EditSlices.HEADER_BYTES + slice.length];
        packet[0] = (byte) HelperMessageEdit.PKT_MSG_EDIT;
        packet[1] = 'K';
        packet[2] = 'Q';
        packet[3] = EditSlices.VERSION;
        for (int i = 0; i < 32; i++)
        {
            packet[4 + i] = (byte) Integer.parseInt(HASH.substring(2 * i, 2 * i + 2), 16);
        }
        packet[39] = (byte) editTs;
        packet[40] = (byte) index;
        packet[41] = (byte) count;
        System.arraycopy(slice, 0, packet, EditSlices.HEADER_BYTES, slice.length);
        return slices.feed(friend, packet, packet.length, now);
    }
}
