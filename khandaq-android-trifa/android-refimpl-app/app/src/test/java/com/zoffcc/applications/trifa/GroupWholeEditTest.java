package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 1): no row of ours of a whole of a group whose map went has an
 * Edit: its first part, a part after it, nor a part that waits as its rest. Each row knows its whole
 * (GroupMessage.whole_first, GroupWholeBook). The edit 0x41 names one message, and the map that went names the bytes
 * and the hash of the parts. A text that waits whole, its map not gone, changes in place (rule 2), and every other row
 * keeps its way. The `whole` cases of tools/message-time-edit/time_edit_vectors.json on rows as this phone keeps them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupWholeEditTest
{
    private static final String VECTORS = "../../../tools/message-time-edit/time_edit_vectors.json";
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    /** The row of the first part of the whole the rows here are of. */
    private static final long FIRST = 41L;
    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    /**
     * Each `whole` case on a row: a whole of more than one part that went is the row of its first part, of the whole
     * it is the first of; one that waits waits whole, a text of no whole yet (its map goes when it does).
     */
    @Test
    public void every_whole_case_says_whether_and_how_on_its_row()
    {
        final long now = System.currentTimeMillis();
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("whole"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            assertEquals(name, "group", f.get("chat").getAsString());
            assertEquals(name, "text", f.get("kind").getAsString());
            final String state = f.get("state").getAsString();
            final boolean sent = "sent".equals(state);
            assertTrue(name, sent || "queued".equals(state));
            final GroupMessage row = row(sent ? "0A0B0C0D" : HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX,
                                         now - f.get("ageMs").getAsLong());
            row.direction = f.get("ours").getAsBoolean() ? 1 : 0;
            if (sent && (f.get("parts").getAsInt() > 1))
            {
                row.id = FIRST;
                row.whole_first = FIRST;
                row.whole_index = 1;
            }
            final JsonObject expect = c.getAsJsonObject("expect");
            final HelperMessageEdit.EditWay way = HelperMessageEdit.groupEditWay(row, now);
            assertEquals(name, expect.get("editable").getAsBoolean(), HelperMessageEdit.menuOffersEdit(way));
            assertEquals(name, expect.get("how").isJsonNull() ? null : expect.get("how").getAsString(), how(way));
            cases++;
        }
        assertEquals(4, cases);
    }

    /** Its first part and a part after it that went, and a part that waits as its rest: none has an Edit. */
    @Test
    public void no_row_of_a_whole_of_ours_whose_map_went_has_an_edit()
    {
        final long now = System.currentTimeMillis();
        final GroupMessage first = part("0A0B0C0D", 1, now - 60_000L);
        final GroupMessage second = part("0A0B0C0E", 2, now - 60_000L + 1L);
        // Toxcore refused it as the queue sent it, or the group went away after the map.
        final GroupMessage rest = part(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, 3, now - 60_000L + 2L);
        for (final GroupMessage row : new GroupMessage[]{first, second, rest})
        {
            assertEquals("part " + row.whole_index, HelperMessageEdit.EditWay.NONE,
                         HelperMessageEdit.groupEditWay(row, now));
            assertFalse("part " + row.whole_index,
                        HelperMessageEdit.menuOffersEdit(HelperMessageEdit.groupEditWay(row, now)));
        }
        // At any age: a rest that waits for days, and a part that went within the window of an edit.
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWay(
                part(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, 2, now - 5L * DAY_MS), now));
        assertEquals(HelperMessageEdit.EditWay.NONE,
                     HelperMessageEdit.groupEditWay(part("0A0B0C0F", 2, now - 1_000L), now));
    }

    /** A text of one message, a text that waits whole and the rows of a whole that is one no more keep their way. */
    @Test
    public void a_row_of_no_whole_keeps_its_way()
    {
        final long now = System.currentTimeMillis();
        assertEquals(HelperMessageEdit.EditWay.PACKET,
                     HelperMessageEdit.groupEditWay(row("0A0B0C0D", now - 60_000L), now));
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE,
                     HelperMessageEdit.groupEditWay(row(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, now - 60_000L), now));
        // GroupWholeBook.unbind: the parts of a whole whose part sent now was refused are messages of their own.
        final GroupMessage unbound = part("0A0B0C0E", 2, now - 60_000L);
        unbound.whole_first = 0L;
        unbound.whole_index = 0;
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWay(unbound, now));
        // A whole of a member has none, as any message of theirs.
        final GroupMessage theirs = part("0A0B0C0D", 1, now - 60_000L);
        theirs.direction = 0;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWay(theirs, now));
    }

    /**
     * Why: it cannot be edited, never "the contact's app can't receive edits" for a part that went, nor "once it has
     * been delivered" for one that waits as the rest, which no change of its state makes editable.
     */
    @Test
    public void the_reason_for_a_row_of_a_whole_is_that_it_cannot_be_edited()
    {
        final long now = System.currentTimeMillis();
        assertEquals(R.string.chat_edit_failed, HelperMessageEdit.noWayReason(
                HelperMessageEdit.groupEditFacts(part("0A0B0C0D", 1, now - 60_000L), now)));
        assertEquals(R.string.chat_edit_failed, HelperMessageEdit.noWayReason(
                HelperMessageEdit.groupEditFacts(part(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, 3, now - 60_000L),
                                                 now)));
        // A text of one message past the window keeps its own.
        assertEquals(R.string.chat_edit_blocked_too_old, HelperMessageEdit.noWayReason(
                HelperMessageEdit.groupEditFacts(row("0A0B0C0D", now - HelperMessageEdit.EDIT_WINDOW_MS), now)));
    }

    // ---- rows ----

    /** A text of ours to the group, with toxcore's id (a member confirmed it) or the PENDING one. */
    private static GroupMessage row(final String messageIdTox, final long sentAt)
    {
        final GroupMessage gm = new GroupMessage();
        gm.id = 7L;
        gm.group_identifier = GROUP;
        gm.direction = 1;
        gm.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        gm.text = "a part of a long text";
        gm.message_id_tox = messageIdTox;
        gm.sent_timestamp = sentAt;
        gm.sync_confirmations = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdTox) ? 0 : 1;
        return gm;
    }

    /** The row of the part {@code index}, from 1, of the whole of ours whose first part's row is FIRST. */
    private static GroupMessage part(final String messageIdTox, final int index, final long sentAt)
    {
        final GroupMessage gm = row(messageIdTox, sentAt);
        gm.id = FIRST + index - 1L;
        gm.whole_first = FIRST;
        gm.whole_index = index;
        return gm;
    }

    private static String how(final HelperMessageEdit.EditWay way)
    {
        switch (way)
        {
            case LOCAL:
                return "local";
            case IN_PLACE:
                return "inPlace";
            case PACKET:
                return "packet";
            case NONE:
            default:
                return null;
        }
    }
}
