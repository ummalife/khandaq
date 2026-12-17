package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06): a private message in the group feed keeps its private-soft fill, its run of one and its
 * note in the private role; its lock is the kit's small glyph, 16, 4 before the note, and the name over it stands 4
 * above (the kit's .km-author).
 */
public class PrivateNoteLookTest
{
    @Test
    public void the_lock_is_the_small_glyph_and_the_name_stands_4_above()
    {
        final String note = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AirTranscript.java"), "private static void bindPrivateNote("));
        assertTrue(note.contains("finalintsize=context.getResources().getDimensionPixelSize(R.dimen.kq_size_icon_small);"));
        assertTrue(note.contains("note.setCompoundDrawablePadding(context.getResources().getDimensionPixelSize("
                                 + "R.dimen.kq_space_4));"));
        assertTrue(note.contains("AirUi.color(context,R.color.kq_private)"));
        assertEquals(4, AirBubbleLayout.AFTER_NAME_DP);
        assertEquals(R.color.kq_private_soft, AirBubbleFill.PRIVATE.fill);
    }
}
