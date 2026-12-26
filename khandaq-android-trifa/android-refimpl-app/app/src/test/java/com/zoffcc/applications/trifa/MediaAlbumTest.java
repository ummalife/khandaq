package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner task 4): the media album rules beyond the shared vectors (DESIGN-media-albums.md): what a send makes,
 * the caption's limit, the grid read right to left, how a chat's rows assemble (copies, empty cells, the 90 s, the
 * caption between two people and in a group), the reactions and the unread count of an album, and its one
 * notification.
 */
public class MediaAlbumTest
{
    static final String ALBUM = "0123456789abcdef";
    static final String OTHER_ALBUM = "fedcba9876543210";
    private static final String FRIEND = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    static String item(final String album, final int index, final int count, final int videos, final boolean caption)
    {
        return item(album, index, count, videos, caption, (byte) index);
    }

    static String item(final String album, final int index, final int count, final int videos, final boolean caption,
                       final byte random)
    {
        final byte[] tail = new byte[16];
        Arrays.fill(tail, random);
        return MediaAlbum.makeTag(album, index, count, videos, caption, tail);
    }

    static String caption(final String album, final int count, final int videos)
    {
        return item(album, -1, count, videos, true, (byte) 0x7F);
    }

    private static MediaAlbum.Row file(final long n, final String author, final String id, final long timeMs,
                                       final long movedMs)
    {
        return new MediaAlbum.Row(n, true, author, id, timeMs, false, movedMs);
    }

    private static MediaAlbum.Row text(final long n, final String author, final String id, final long timeMs,
                                       final boolean plain)
    {
        return new MediaAlbum.Row(n, false, author, id, timeMs, plain, -1L);
    }

    // ---- what goes ----

    @Test
    public void a_send_makes_an_album_of_two_to_twenty_photos_and_videos_only()
    {
        final Random random = new Random(7);
        assertNull(MediaAlbum.plan(names(1), kinds(1, 0), null, random));
        // KHANDAQ (task 14, 03.12.2026): 20 at most, it was 10.
        assertNull("the 21st goes one by one", MediaAlbum.plan(names(21), kinds(21, 0), null, random));
        for (final int count : new int[]{2, 11, 15, 20})
        {
            final MediaAlbum.Plan plan = MediaAlbum.plan(names(count), kinds(count, count / 3), "Trip", random);
            assertNotNull("n=" + count, plan);
            assertEquals(count, plan.itemIds.size());
            final MediaAlbum.Tag last = MediaAlbum.readTag(plan.itemIds.get(count - 1), MediaAlbum.Where.FILE);
            assertNotNull("n=" + count, last);
            assertEquals(count - 1, last.index);
            assertEquals(count, last.count);
            assertEquals(count / 3, last.videos);
            assertTrue(last.hasCaption);
        }
        final List<Boolean> withDocument = kinds(3, 0);
        withDocument.set(1, null);
        assertNull("a document is never part of an album", MediaAlbum.plan(names(3), withDocument, null, random));
        assertNull(MediaAlbum.plan(names(3), kinds(2, 0), null, random));

        final MediaAlbum.Plan ten = MediaAlbum.plan(names(10), kinds(10, 4), "  ", random);
        assertNotNull(ten);
        assertEquals(10, ten.count);
        assertEquals(4, ten.videos);
        assertFalse("blank words are no caption", ten.hasCaption);
        assertNull(ten.captionId);
        for (int index = 0; index < 10; index++)
        {
            final MediaAlbum.Tag tag = MediaAlbum.readTag(ten.itemIds.get(index), MediaAlbum.Where.FILE);
            assertNotNull(tag);
            assertEquals(ten.albumId, tag.albumId);
            assertEquals(index, tag.index);
            assertEquals(10, tag.count);
            assertEquals(4, tag.videos);
            assertFalse(tag.hasCaption);
            // A tag is a file's id only: a text that carries one is an ordinary text.
            assertNull(MediaAlbum.readTag(ten.itemIds.get(index), MediaAlbum.Where.TEXT));
        }
    }

    @Test
    public void the_caption_takes_the_caption_tag_and_the_items_say_there_is_one()
    {
        final MediaAlbum.Plan plan = MediaAlbum.plan(Arrays.asList("a.jpg", "A.JPG", "b.mp4"),
                                                     Arrays.asList(false, false, true), "Trip", new Random(3));
        assertNotNull(plan);
        assertTrue(plan.hasCaption);
        final MediaAlbum.Tag caption = MediaAlbum.readTag(plan.captionId, MediaAlbum.Where.TEXT);
        assertNotNull(caption);
        assertTrue(caption.isCaption());
        assertEquals(plan.albumId, caption.albumId);
        assertNull("a caption's tag is no file's id", MediaAlbum.readTag(plan.captionId, MediaAlbum.Where.FILE));
        assertTrue(MediaAlbum.readTag(plan.itemIds.get(0), MediaAlbum.Where.FILE).hasCaption);
        // Two names that differ only in case go apart, as the receiver stores them.
        assertEquals(Arrays.asList("a.jpg", "A_2.JPG", "b.mp4"), plan.names);
        assertEquals("caption tag hex as a query finds it",
                     "4B514101" + plan.albumId.toUpperCase(Locale.ROOT), plan.captionId.substring(0, 24));
        assertEquals("FF", plan.captionId.substring(24, 26));
    }

    @Test
    public void the_caption_fits_one_message_of_1334_bytes()
    {
        assertTrue(MediaAlbum.captionFits(null));
        assertTrue(MediaAlbum.captionFits(repeat("a", 1334)));
        assertFalse(MediaAlbum.captionFits(repeat("a", 1335)));
        // Two bytes a letter in Cyrillic, four an emoji.
        assertTrue(MediaAlbum.captionFits(repeat("ж", 667)));
        assertFalse(MediaAlbum.captionFits(repeat("ж", 668)));
        assertTrue(MediaAlbum.captionFits(repeat("😀", 333)));
        assertFalse(MediaAlbum.captionFits(repeat("😀", 334)));
    }

    // ---- the grid ----

    @Test
    public void read_right_to_left_the_grid_is_mirrored_and_keeps_its_gaps()
    {
        final MediaAlbum.Drawn ltr = MediaAlbum.drawnCells(3, 300, false);
        final MediaAlbum.Drawn rtl = MediaAlbum.drawnCells(3, 300, true);
        assertEquals(ltr.height, rtl.height);
        // The big one stands on the right, the two small ones on the left.
        assertEquals(0, ltr.cells[0][0]);
        assertEquals(300 - ltr.cells[0][2], rtl.cells[0][0]);
        assertEquals(0, rtl.cells[1][0]);
        assertEquals(0, rtl.cells[2][0]);
        for (int i = 0; i < 3; i++)
        {
            assertEquals("same sizes", ltr.cells[i][2], rtl.cells[i][2]);
            assertEquals(ltr.cells[i][3], rtl.cells[i][3]);
            assertEquals(ltr.cells[i][1], rtl.cells[i][1]);
            assertEquals("mirrored", 300 - ltr.cells[i][0] - ltr.cells[i][2], rtl.cells[i][0]);
        }
        // Each row of 5 (2, then 3) fills the width with gaps of 2 between neighbours.
        final MediaAlbum.Drawn five = MediaAlbum.drawnCells(5, 301, true);
        assertEquals(301, five.cells[0][0] + five.cells[0][2]);
        assertEquals(2, five.cells[0][0] - (five.cells[1][0] + five.cells[1][2]));
        assertEquals(0, five.cells[1][0]);
        assertEquals(0, MediaAlbum.drawnCells(1, 300, true).cells.length);
        // KHANDAQ (task 14): 20 at most, it was 10.
        assertEquals(0, MediaAlbum.drawnCells(21, 300, false).height);
        assertTrue(MediaAlbum.drawnCells(20, 300, false).height > 0);
    }

    // ---- receiving ----

    @Test
    public void items_assemble_by_index_whatever_order_they_come_in_and_copies_are_hidden()
    {
        final long now = 1_000_000L;
        final List<MediaAlbum.Row> rows = new ArrayList<>();
        rows.add(file(10, FRIEND, item(ALBUM, 2, 3, 0, false), 100, -1));
        rows.add(file(11, FRIEND, item(ALBUM, 0, 3, 0, false), 101, -1));
        rows.add(file(12, FRIEND, item(ALBUM, 1, 3, 0, false), 102, -1));
        rows.add(file(13, FRIEND, item(ALBUM, 0, 3, 0, false), 103, -1));
        final MediaAlbum.Assembly assembly = MediaAlbum.assemble(true, now, rows);
        assertEquals(1, assembly.grids.size());
        final MediaAlbum.Grid grid = assembly.grids.get(0);
        assertEquals("the earliest item stands for it", 10L, grid.anchor);
        assertEquals(Arrays.asList(11L, 12L, 10L), grid.cells);
        assertEquals(Collections.singletonList(13L), grid.copies);
        assertEquals(Arrays.asList(11L, 12L, 13L), assembly.hidden);
        assertEquals(11L, grid.firstItem());
        assertTrue(assembly.isHidden(13L));
        assertFalse(assembly.isHidden(10L));
        assertEquals(grid, assembly.gridOf(13L));
        assertEquals(grid, assembly.gridAt(10L));
        assertNull(assembly.gridAt(11L));
        assertEquals(-1L, assembly.quietAtMs);
    }

    @Test
    public void a_missing_item_is_an_empty_cell_while_the_album_moves_and_not_after_90_s()
    {
        final long moved = 500_000L;
        final List<MediaAlbum.Row> rows = Arrays.asList(
                file(1, FRIEND, item(ALBUM, 0, 3, 0, false), 100, moved - 1000),
                file(2, FRIEND, item(ALBUM, 2, 3, 0, false), 101, moved));
        final MediaAlbum.Assembly moving = MediaAlbum.assemble(true, moved + 89_999L, rows);
        assertEquals(Arrays.asList(1L, -1L, 2L), moving.grids.get(0).cells);
        assertEquals("redrawn when it goes quiet", moved + MediaAlbum.QUIET_MS, moving.quietAtMs);

        final MediaAlbum.Assembly quiet = MediaAlbum.assemble(true, moved + MediaAlbum.QUIET_MS, rows);
        assertEquals(Arrays.asList(1L, 2L), quiet.grids.get(0).cells);
        assertEquals(Arrays.asList(1L, -1L, 2L), quiet.grids.get(0).items);
        assertEquals(-1L, quiet.quietAtMs);

        // One item here, and quiet: a photo of its own, as today.
        final MediaAlbum.Assembly one = MediaAlbum.assemble(
                true, moved + MediaAlbum.QUIET_MS, Collections.singletonList(rows.get(0)));
        assertTrue(one.grids.isEmpty());
        assertTrue(one.hidden.isEmpty());
    }

    @Test
    public void an_item_that_says_otherwise_or_another_author_stands_on_its_own()
    {
        final List<MediaAlbum.Row> rows = Arrays.asList(
                file(1, FRIEND, item(ALBUM, 0, 2, 0, false), 100, -1),
                file(2, FRIEND, item(ALBUM, 1, 3, 0, false), 101, -1),
                file(3, "self", item(ALBUM, 1, 2, 0, false), 102, -1));
        final MediaAlbum.Assembly assembly = MediaAlbum.assemble(true, 1_000_000L, rows);
        assertTrue(assembly.grids.isEmpty());
        assertTrue(assembly.hidden.isEmpty());
    }

    @Test
    public void between_two_people_the_caption_is_found_by_its_tag_even_when_it_came_first()
    {
        final List<MediaAlbum.Row> rows = Arrays.asList(
                text(1, FRIEND, caption(ALBUM, 2, 0), 99, true),
                file(2, FRIEND, item(ALBUM, 0, 2, 0, true), 100, -1),
                file(3, FRIEND, item(ALBUM, 1, 2, 0, true), 101, -1),
                text(4, FRIEND, caption(OTHER_ALBUM, 2, 0), 102, true));
        final MediaAlbum.Assembly assembly = MediaAlbum.assemble(true, 1_000_000L, rows);
        assertEquals(1, assembly.grids.size());
        assertEquals(1L, assembly.grids.get(0).caption);
        assertEquals(Arrays.asList(1L, 3L), assembly.hidden);
        assertFalse("a caption whose album is not here is a text", assembly.isHidden(4L));
    }

    @Test
    public void in_a_group_the_caption_is_the_authors_first_plain_text_within_5_s_after_the_last_item()
    {
        final String member = "77";
        final List<MediaAlbum.Row> rows = new ArrayList<>(Arrays.asList(
                file(1, member, item(ALBUM, 0, 2, 0, true), 1_000, -1),
                file(2, member, item(ALBUM, 1, 2, 0, true), 2_000, -1),
                text(3, "88", null, 2_100, true),
                text(4, member, null, 2_200, false),
                text(5, member, null, 7_000, true),
                text(6, member, null, 7_001, true)));
        MediaAlbum.Assembly assembly = MediaAlbum.assemble(false, 10_000L, rows);
        assertEquals("another member's text, a private one, then the author's at 5 s", 5L,
                     assembly.grids.get(0).caption);
        assertFalse(assembly.isHidden(6L));

        rows.set(4, text(5, member, null, 7_001, true));
        rows.remove(5);
        assembly = MediaAlbum.assemble(false, 10_000L, rows);
        assertEquals("past 5 s the text is a text", -1L, assembly.grids.get(0).caption);

        // Without the caption flag no text is taken.
        final List<MediaAlbum.Row> bare = Arrays.asList(
                file(1, member, item(ALBUM, 0, 2, 0, false), 1_000, -1),
                file(2, member, item(ALBUM, 1, 2, 0, false), 2_000, -1),
                text(3, member, null, 2_100, true));
        assertEquals(-1L, MediaAlbum.assemble(false, 10_000L, bare).grids.get(0).caption);
    }

    // ---- reactions and unread ----

    @Test
    public void the_album_shows_the_reactions_of_all_its_rows_a_person_once_per_emoji()
    {
        assertEquals("[{\"e\":\"👍\",\"p\":[\"a\",\"b\"]},{\"e\":\"❤\",\"p\":[\"a\"]}]",
                     MediaAlbum.mergedReactions(Arrays.asList(
                             "[{\"e\":\"👍\",\"p\":[\"a\"]}]",
                             null,
                             "not json",
                             "[{\"e\":\"👍\",\"p\":[\"a\",\"b\"]},{\"e\":\"❤\",\"p\":[\"a\"]}]",
                             "[{\"e\":\"😮\",\"p\":[]}]")));
        assertNull(MediaAlbum.mergedReactions(Arrays.asList(null, "", "[]")));
    }

    /**
     * KHANDAQ (MSG-46): the times its rows keep come along, last, each member's from the first row that keeps one, for
     * the list Who reacted; nothing but times is no reaction.
     */
    @Test
    public void the_album_keeps_the_times_of_its_rows_each_members_from_the_first_that_keeps_one()
    {
        assertEquals("[{\"e\":\"👍\",\"p\":[\"a\",\"c\"]},{\"e\":\"❤\",\"p\":[\"b\"]},"
                     + "{\"e\":\"\",\"p\":[],\"t\":{\"a\":10,\"b\":20},\"s\":{\"a\":9,\"c\":30}}]",
                     MediaAlbum.mergedReactions(Arrays.asList(
                             "[{\"e\":\"👍\",\"p\":[\"a\"]},{\"e\":\"\",\"p\":[],\"t\":{\"a\":10},\"s\":{\"a\":9}}]",
                             "[{\"e\":\"❤\",\"p\":[\"b\"]},{\"e\":\"\",\"p\":[],\"t\":{\"a\":11,\"b\":20}}]",
                             "[{\"e\":\"👍\",\"p\":[\"c\",\"a\"]},"
                             + "{\"e\":\"\",\"p\":[],\"t\":{},\"s\":{\"a\":12,\"c\":30}}]")));
        assertEquals("[{\"e\":\"👍\",\"p\":[\"a\"]},{\"e\":\"\",\"p\":[],\"t\":{\"a\":10}}]",
                     MediaAlbum.mergedReactions(Arrays.asList(
                             "[{\"e\":\"👍\",\"p\":[\"a\"]},{\"e\":\"\",\"p\":[],\"t\":{\"a\":10}}]")));
        assertNull(MediaAlbum.mergedReactions(Arrays.asList("[{\"e\":\"\",\"p\":[],\"t\":{\"a\":10}}]")));
    }

    @Test
    public void an_album_with_its_caption_counts_once_among_the_unread()
    {
        final List<MediaAlbum.Row> unread = Arrays.asList(
                file(1, FRIEND, item(ALBUM, 0, 3, 0, true), 100, 100),
                file(2, FRIEND, item(ALBUM, 1, 3, 0, true), 101, 101),
                file(3, FRIEND, item(ALBUM, 2, 3, 0, true), 102, 102),
                text(4, FRIEND, caption(ALBUM, 3, 0), 103, true));
        // 4 rows of the album and 2 other texts: 3 messages.
        assertEquals(3, MediaAlbum.countedUnread(6, true, unread));
        assertEquals(6, MediaAlbum.countedUnread(6, true, Collections.<MediaAlbum.Row>emptyList()));
        // One item only: a photo with its caption, two messages.
        assertEquals(2, MediaAlbum.countedUnread(2, true, Arrays.asList(unread.get(0), unread.get(3))));
    }

    // ---- the shapes (task 14, part 2) ----

    /**
     * KHANDAQ (task 14, part 2, 03.12.2026, DESIGN-media-albums.md 4.3): the grid an album draws is that of its count
     * while a cell has no picture, and that of the shapes once every cell has one; shapes that lay nothing out, or
     * fewer of them than cells, leave the grid of the count.
     */
    @Test
    public void an_album_is_drawn_by_its_shapes_once_every_cell_has_one()
    {
        final MediaAlbum.Drawn count = MediaAlbum.drawnCells(3, 400, false);
        assertArrayEquals(count.cells, MediaAlbum.drawnFor(3, null, 400, false).cells);
        assertArrayEquals(count.cells, MediaAlbum.drawnFor(3, new int[]{1500, 667}, 400, false).cells);
        assertArrayEquals(count.cells, MediaAlbum.drawnFor(3, new int[]{1500, 0, 1001}, 400, false).cells);
        final int[] shapes = {1500, 667, 1001};
        final MediaAlbum.Drawn shaped = MediaAlbum.drawnFor(3, shapes, 400, false);
        assertArrayEquals(MediaAlbum.drawnShapedCells(shapes, 400, false).cells, shaped.cells);
        assertEquals(MediaAlbum.drawnShapedCells(shapes, 400, false).height, shaped.height);
        // The landscape alone in its row, as wide as the grid; the portrait beside the square, narrower than it.
        assertEquals(400, shaped.cells[0][2]);
        assertTrue(shaped.cells[1][2] < shaped.cells[2][2]);
        assertNotEquals(count.height, shaped.height);
        // Mirrored for a language written from the right, as the grid of the count is.
        final MediaAlbum.Drawn mirrored = MediaAlbum.drawnFor(3, shapes, 400, true);
        assertEquals(400 - shaped.cells[1][0] - shaped.cells[1][2], mirrored.cells[1][0]);
    }

    // ---- the progress of the whole album (task 14) ----

    private static MediaAlbum.ItemMove move(final MediaAlbum.Move move, final long size, final long moved)
    {
        return new MediaAlbum.ItemMove(move, size, moved);
    }

    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2): the items whole of the count; for ours the share of
     * the bytes that went while one still goes or waits to go, then how many were not sent; for theirs only while one
     * comes. The desktop's test of Air::Album::progressOf has the same numbers.
     */
    @Test
    public void the_progress_of_an_album_counts_its_items_and_bytes()
    {
        // 20 of ours: 7 went whole, one half way, the rest wait their turn.
        final List<MediaAlbum.ItemMove> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++)
        {
            twenty.add(move((i < 7) ? MediaAlbum.Move.WHOLE : MediaAlbum.Move.WAITS, 1000, 0));
        }
        twenty.set(7, move(MediaAlbum.Move.MOVES, 1000, 600));
        MediaAlbum.Progress progress = MediaAlbum.progressOf(true, 20, twenty);
        assertEquals(MediaAlbum.Progress.Says.SENDING, progress.says);
        assertEquals(7, progress.whole);
        assertEquals(20, progress.count);
        assertEquals(38, progress.percent);
        assertEquals(0, progress.failed);
        // A sample past its size counts as its size.
        twenty.set(7, move(MediaAlbum.Move.MOVES, 1000, 5000));
        assertEquals(40, MediaAlbum.progressOf(true, 20, twenty).percent);

        // Nothing goes any more: two failed, the rest went.
        for (int i = 0; i < 20; i++)
        {
            twenty.set(i, move(MediaAlbum.Move.WHOLE, 1000, 0));
        }
        twenty.set(3, move(MediaAlbum.Move.FAILED, 1000, 200));
        twenty.set(15, move(MediaAlbum.Move.FAILED, 1000, 0));
        progress = MediaAlbum.progressOf(true, 20, twenty);
        assertEquals(MediaAlbum.Progress.Says.NOT_SENT, progress.says);
        assertEquals(18, progress.whole);
        assertEquals(2, progress.failed);
        // While one of them goes again, the album goes.
        twenty.set(3, move(MediaAlbum.Move.WAITS, 1000, 0));
        progress = MediaAlbum.progressOf(true, 20, twenty);
        assertEquals(MediaAlbum.Progress.Says.SENDING, progress.says);
        assertEquals(90, progress.percent);
        assertEquals(1, progress.failed);
        // All of it went: nothing to say.
        twenty.set(3, move(MediaAlbum.Move.WHOLE, 1000, 0));
        twenty.set(15, move(MediaAlbum.Move.WHOLE, 1000, 0));
        assertEquals(MediaAlbum.Progress.Says.NOTHING, MediaAlbum.progressOf(true, 20, twenty).says);

        // 15 that come: 4 here whole, one comes, 10 not here yet.
        final List<MediaAlbum.ItemMove> fifteen = new ArrayList<>();
        for (int i = 0; i < 15; i++)
        {
            fifteen.add(move((i < 4) ? MediaAlbum.Move.WHOLE : MediaAlbum.Move.NOTHING, 1000, 0));
        }
        fifteen.set(4, move(MediaAlbum.Move.MOVES, 1000, 100));
        progress = MediaAlbum.progressOf(false, 15, fifteen);
        assertEquals(MediaAlbum.Progress.Says.RECEIVED, progress.says);
        assertEquals(4, progress.whole);
        assertEquals(15, progress.count);
        // One of theirs that waits moves nothing, and one that failed is no failure of ours to tell.
        fifteen.set(4, move(MediaAlbum.Move.WAITS, 1000, 0));
        assertEquals(MediaAlbum.Progress.Says.NOTHING, MediaAlbum.progressOf(false, 15, fifteen).says);
        fifteen.set(4, move(MediaAlbum.Move.FAILED, 1000, 0));
        assertEquals(MediaAlbum.Progress.Says.NOTHING, MediaAlbum.progressOf(false, 15, fifteen).says);

        // Nothing here, or files of no bytes, say no share they cannot have.
        assertEquals(MediaAlbum.Progress.Says.NOTHING,
                     MediaAlbum.progressOf(true, 2, Arrays.asList(null, move(null, 0, 0))).says);
        progress = MediaAlbum.progressOf(true, 2, Arrays.asList(move(MediaAlbum.Move.WAITS, 0, 0), null));
        assertEquals(MediaAlbum.Progress.Says.SENDING, progress.says);
        assertEquals(0, progress.percent);
        assertEquals(MediaAlbum.Progress.Says.NOTHING, MediaAlbum.progressOf(true, 2, null).says);
    }

    // ---- notifications ----

    @Test
    public void the_first_row_of_an_album_alerts_and_the_later_ones_only_update_it()
    {
        final MediaAlbum.AlertGate gate = new MediaAlbum.AlertGate();
        final MediaAlbum.AlertGate.Verdict first = gate.file(FRIEND, FRIEND, item(ALBUM, 1, 3, 1, true), 1_000L);
        assertTrue(first.album);
        assertTrue(first.alerts);
        assertEquals(3, first.count);
        assertEquals(1, first.videos);
        assertNull(first.caption);
        final MediaAlbum.AlertGate.Verdict again = gate.file(FRIEND, FRIEND, item(ALBUM, 1, 3, 1, true), 1_500L);
        assertTrue("the same row told again alerts as it did", again.alerts);
        assertFalse(gate.file(FRIEND, FRIEND, item(ALBUM, 0, 3, 1, true), 2_000L).alerts);
        final MediaAlbum.AlertGate.Verdict caption = gate.personText(FRIEND, FRIEND, caption(ALBUM, 3, 1), "Trip",
                                                                     3_000L);
        assertTrue(caption.album);
        assertFalse(caption.alerts);
        assertEquals("Trip", caption.caption);
        final MediaAlbum.AlertGate.Verdict last = gate.file(FRIEND, FRIEND, item(ALBUM, 2, 3, 1, true), 4_000L);
        assertFalse(last.alerts);
        assertEquals("the caption stays known", "Trip", last.caption);
        assertFalse(gate.file(FRIEND, FRIEND, "AB", 4_000L).album);
        assertFalse(gate.personText(FRIEND, FRIEND, item(ALBUM, 0, 3, 1, true), "x", 4_000L).album);

        // Another chat's album of the same id is another album; after 30 minutes it alerts again.
        assertTrue(gate.file("OTHER", "OTHER", item(ALBUM, 0, 3, 1, true), 5_000L).alerts);
        assertTrue(gate.file(FRIEND, FRIEND, item(ALBUM, 0, 3, 1, true),
                             4_000L + MediaAlbum.AlertGate.FORGET_MS + 1).alerts);
    }

    @Test
    public void a_caption_that_came_first_alerts_for_the_album()
    {
        final MediaAlbum.AlertGate gate = new MediaAlbum.AlertGate();
        final MediaAlbum.AlertGate.Verdict caption = gate.personText(FRIEND, FRIEND, caption(ALBUM, 2, 0), "Hi",
                                                                     1_000L);
        assertTrue(caption.alerts);
        assertEquals("Hi", caption.caption);
        assertFalse(gate.file(FRIEND, FRIEND, item(ALBUM, 0, 2, 0, true), 1_100L).alerts);
        assertFalse(gate.file(FRIEND, FRIEND, item(ALBUM, 1, 2, 0, true), 1_200L).alerts);
    }

    @Test
    public void in_a_group_the_caption_after_the_last_item_updates_the_albums_notification()
    {
        final MediaAlbum.AlertGate gate = new MediaAlbum.AlertGate();
        final String group = "GROUP";
        assertTrue(gate.file(group, "77", item(ALBUM, 0, 2, 0, true), 1_000L).alerts);
        assertFalse("before the last item a text is a text", gate.groupText(group, "77", true, "x", 1_100L).album);
        assertFalse(gate.file(group, "77", item(ALBUM, 1, 2, 0, true), 2_000L).alerts);
        assertFalse(gate.groupText(group, "88", true, "x", 2_100L).album);
        assertFalse(gate.groupText(group, "77", false, "private", 2_200L).album);
        final MediaAlbum.AlertGate.Verdict caption = gate.groupText(group, "77", true, "Trip", 3_000L);
        assertTrue(caption.album);
        assertFalse(caption.alerts);
        assertEquals("Trip", caption.caption);
        assertFalse("taken once", gate.groupText(group, "77", true, "next", 3_100L).album);

        final MediaAlbum.AlertGate late = new MediaAlbum.AlertGate();
        late.file(group, "77", item(ALBUM, 1, 2, 0, true), 1_000L);
        assertFalse(late.groupText(group, "77", true, "late", 1_000L + MediaAlbum.CAPTION_WINDOW_MS + 1).album);
    }

    @Test
    public void the_notification_says_what_the_album_holds_with_the_caption_on_the_next_line()
    {
        assertEquals("📷 Album: 5 photos", MediaAlbum.alertText(5, 0, null, MediaAlbum.ENGLISH));
        assertEquals("📷 Album: 3 photos, 2 videos", MediaAlbum.alertText(5, 2, " ", MediaAlbum.ENGLISH));
        assertEquals("🎬 Album: 4 videos\nSea", MediaAlbum.alertText(4, 4, "Sea", MediaAlbum.ENGLISH));
        assertEquals("1 photo, 1 video", MediaAlbum.holdsText(2, 1, MediaAlbum.ENGLISH));
    }

    // ---- helpers ----

    private static List<String> names(final int n)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++)
        {
            out.add("IMG_" + i + ".jpg");
        }
        return out;
    }

    private static List<Boolean> kinds(final int n, final int videos)
    {
        final List<Boolean> out = new ArrayList<>();
        for (int i = 0; i < n; i++)
        {
            out.add(i >= n - videos);
        }
        return out;
    }

    static String repeat(final String s, final int n)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++)
        {
            out.append(s);
        }
        return out.toString();
    }

    @Test
    public void new_album_ids_are_never_all_zero_and_differ()
    {
        final Random zeros = new Random()
        {
            private int calls = 0;

            @Override
            public void nextBytes(final byte[] bytes)
            {
                Arrays.fill(bytes, (byte) ((calls++ == 0) ? 0 : 5));
            }
        };
        assertEquals("0505050505050505", MediaAlbum.newAlbumId(zeros));
        assertNotEquals(MediaAlbum.newAlbumId(new Random(1)), MediaAlbum.newAlbumId(new Random(2)));
    }

    @Test
    public void a_videos_cell_says_its_length_whole()
    {
        // QA 01.12: the length a cell shows over itself, whatever the share of the grid it is cropped to.
        assertEquals("0:04", MediaAlbum.videoLength(4_000));
        assertEquals("0:04", MediaAlbum.videoLength(4_999));
        assertEquals("12:34", MediaAlbum.videoLength(754_000));
        assertEquals("1:02:03", MediaAlbum.videoLength(3_723_000));
        assertNull(MediaAlbum.videoLength(0));
        assertNull(MediaAlbum.videoLength(-1));
    }

    @Test
    public void talkback_says_the_album_as_the_list_of_chats_does()
    {
        // QA 01.12: the entry said "12:08, Photo, 67 KB", its first photo only.
        assertEquals("12:08, Album: 4 photos, 1 video",
                     MediaAlbum.spoken(null, "12:08", 5, 1, null, MediaAlbum.ENGLISH, SpokenJoin.ENGLISH));
        assertEquals("Isa, 12:08, Album: 10 photos, Ten items",
                     MediaAlbum.spoken("Isa", "12:08", 10, 0, "Ten items", MediaAlbum.ENGLISH, SpokenJoin.ENGLISH));
        assertEquals("Album: 2 videos",
                     MediaAlbum.spoken(" ", null, 2, 2, "", MediaAlbum.ENGLISH, SpokenJoin.ENGLISH));
    }
}
