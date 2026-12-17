package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.AirMessageMenu.Item.COPY_CAPTION;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.DELETE;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.DOWNLOAD_ALL;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.FORWARD;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.PIN;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.REPLY;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.REPORT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.SAVE_TO_SAVED;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.SAVE_ALL;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.SELECT;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.SEND_AGAIN;
import static com.zoffcc.applications.trifa.AirMessageMenu.Item.TRANSLATE;
import static com.zoffcc.applications.trifa.MediaAlbumTest.ALBUM;
import static com.zoffcc.applications.trifa.MediaAlbumTest.caption;
import static com.zoffcc.applications.trifa.MediaAlbumTest.item;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner task 4): what the Android screens decide of a media album: the items of its menu in Telegram's order,
 * its one notification as the chat's notification and the push previews remember it, its wake, the viewer's page
 * turn, the order in the preview's strip and the picker's limit.
 */
public class MediaAlbumUiTest
{
    private static final String FRIEND = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String MEMBER = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0";
    private static final long NOW_S = 1763571600L;

    // ---- the menu (DESIGN-media-albums.md 1.4) ----

    private static AirMessageMenu.Facts album(final boolean own, final boolean group, final boolean caption)
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.own = own;
        facts.group = group;
        facts.canReply = true;
        facts.canPin = true;
        facts.hasText = caption;
        facts.canTranslate = caption;
        facts.canReport = true;
        facts.album = true;
        return facts;
    }

    @Test
    public void an_albums_menu_copies_its_caption_and_forwards_saves_or_fetches_it_whole_before_delete()
    {
        final AirMessageMenu.Facts came = album(false, false, true);
        came.albumHere = true;
        came.albumSavable = true;
        came.albumWaiting = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_CAPTION, TRANSLATE, FORWARD, SAVE_TO_SAVED, DOWNLOAD_ALL, SAVE_ALL,
                                   DELETE, SELECT), AirMessageMenu.items(came));

        // Our own album: nothing to fetch; without a caption nothing to copy. KHANDAQ (task 14, 03.12.2026): what of
        // it is here is saved into the gallery, as on iOS and the desktop.
        final AirMessageMenu.Facts sent = album(true, false, false);
        sent.albumHere = true;
        sent.albumSavable = true;
        assertEquals(Arrays.asList(REPLY, PIN, FORWARD, SAVE_TO_SAVED, SAVE_ALL, DELETE, SELECT),
                     AirMessageMenu.items(sent));
        // KHANDAQ (task 14): one of ours whose items failed sends them again, after Save all and before Delete.
        sent.albumFailed = true;
        assertEquals(Arrays.asList(REPLY, PIN, FORWARD, SAVE_TO_SAVED, SAVE_ALL, SEND_AGAIN, DELETE, SELECT),
                     AirMessageMenu.items(sent));
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md 2.1): Send again is for an album of ours only.
        came.albumFailed = true;
        assertEquals(Arrays.asList(REPLY, PIN, COPY_CAPTION, TRANSLATE, FORWARD, SAVE_TO_SAVED, DOWNLOAD_ALL, SAVE_ALL,
                                   DELETE, SELECT), AirMessageMenu.items(came));

        // Nothing of it here yet, in a group: Download all, no Forward; Report as for any message of a member.
        final AirMessageMenu.Facts offered = album(false, true, false);
        offered.albumWaiting = true;
        assertEquals(Arrays.asList(REPLY, PIN, DOWNLOAD_ALL, DELETE, REPORT, SELECT), AirMessageMenu.items(offered));

        // A photo with a caption that is no album keeps Copy text and no Forward.
        final AirMessageMenu.Facts photo = album(false, false, true);
        photo.album = false;
        photo.albumHere = true;
        photo.albumSavable = true;
        assertFalse(AirMessageMenu.items(photo).contains(COPY_CAPTION));
        assertFalse(AirMessageMenu.items(photo).contains(FORWARD));
        assertFalse(AirMessageMenu.items(photo).contains(SAVE_ALL));
    }

    // ---- the progress of the whole album (task 14) ----

    private static MediaAlbumUi.Cell cell(final boolean own, final ChatTransferProgressHelper.Phase phase,
                                          final long done, final long total)
    {
        final MediaAlbumUi.Cell cell = new MediaAlbumUi.Cell();
        cell.own = own;
        cell.snapshot = (phase == null) ? null
                                        : new ChatTransferProgressHelper.Snapshot(phase, done, total, 0, 0f, own, true);
        return cell;
    }

    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2): what a cell does, as the progress of its album counts
     * it. Ours waits for its turn and fails; theirs that waits for Accept, waits or stopped moves nothing; Send again
     * of the album's menu takes only ours that failed.
     */
    @Test
    public void a_cell_says_what_it_does_to_the_progress_of_its_album()
    {
        MediaAlbum.ItemMove move = cell(true, ChatTransferProgressHelper.Phase.COMPLETE, 0, 1000).move();
        assertEquals(MediaAlbum.Move.WHOLE, move.move);
        assertEquals(1000L, move.size);
        move = cell(false, ChatTransferProgressHelper.Phase.TRANSFERRING, 300, 1000).move();
        assertEquals(MediaAlbum.Move.MOVES, move.move);
        assertEquals(300L, move.moved);
        assertEquals(MediaAlbum.Move.WAITS, cell(true, ChatTransferProgressHelper.Phase.PENDING, 0, 9).move().move);
        assertEquals(MediaAlbum.Move.NOTHING, cell(false, ChatTransferProgressHelper.Phase.PENDING, 0, 9).move().move);

        final MediaAlbumUi.Cell failedOurs = cell(true, ChatTransferProgressHelper.Phase.FAILED, 0, 9);
        assertEquals(MediaAlbum.Move.FAILED, failedOurs.move().move);
        assertTrue(failedOurs.failedOurs());
        final MediaAlbumUi.Cell failedTheirs = cell(false, ChatTransferProgressHelper.Phase.FAILED, 0, 9);
        assertEquals(MediaAlbum.Move.NOTHING, failedTheirs.move().move);
        assertFalse(failedTheirs.failedOurs());
        assertFalse(cell(true, ChatTransferProgressHelper.Phase.TRANSFERRING, 1, 9).failedOurs());
        assertFalse(cell(true, null, 0, 0).failedOurs());

        // Offered and not accepted: its snapshot says it transfers, and nothing of it moves.
        final MediaAlbumUi.Cell offered = cell(false, ChatTransferProgressHelper.Phase.TRANSFERRING, 0, 9);
        offered.waiting = true;
        assertEquals(MediaAlbum.Move.NOTHING, offered.move().move);

        // Nothing moves: theirs that is here is whole, ours or theirs not here is nothing yet.
        final MediaAlbumUi.Cell here = cell(false, ChatTransferProgressHelper.Phase.IDLE, 0, 0);
        here.here = true;
        assertEquals(MediaAlbum.Move.WHOLE, here.move().move);
        assertEquals(MediaAlbum.Move.NOTHING, cell(false, null, 0, 0).move().move);
        assertEquals(MediaAlbum.Move.NOTHING, cell(true, ChatTransferProgressHelper.Phase.IDLE, 0, 0).move().move);

        // A cell of each kind, counted as the album over them shows it.
        final List<MediaAlbum.ItemMove> moves = Arrays.asList(
                cell(true, ChatTransferProgressHelper.Phase.COMPLETE, 0, 1000).move(),
                cell(true, ChatTransferProgressHelper.Phase.TRANSFERRING, 500, 1000).move(),
                failedOurs.move());
        final MediaAlbum.Progress progress = MediaAlbum.progressOf(true, 3, moves);
        assertEquals(MediaAlbum.Progress.Says.SENDING, progress.says);
        assertEquals(1, progress.whole);
        assertEquals(1, progress.failed);
        // 1000 + 500 of 1000 + 1000 + 9 bytes, rounded down.
        assertEquals(74, progress.percent);
    }

    // ---- one notification (5.5) ----

    @Test
    public void between_two_people_the_first_row_alerts_and_the_others_update_the_chats_notification()
    {
        final MediaAlbum.AlertGate gate = new MediaAlbum.AlertGate();
        final PushPreviewSeen seen = new PushPreviewSeen();
        final MemoryPreferences prefs = new MemoryPreferences();
        final String first = item(ALBUM, 0, 3, 1, true);

        final MediaAlbumAlerts.Shown one = MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, FRIEND, null,
                PushPreviewSeen.forFile(FRIEND, first, PushPreviewPayload.KIND_PHOTO, "a.jpg"), "a.jpg", 1_000L);
        assertNotNull(one);
        assertEquals("📷 Album: 2 photos, 1 video", one.text);
        assertTrue(one.event.marks.contains(PushPreviewSeen.albumMark(ALBUM)));
        assertFalse("the first row alerts", seen.toxArrived(prefs, one.event, 1_000L));

        final MediaAlbumAlerts.Shown captionRow = MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, FRIEND, null,
                PushPreviewSeen.forText(FRIEND, caption(ALBUM, 3, 1), "Trip", "Trip"), "Trip", 2_000L);
        assertNotNull(captionRow);
        assertEquals("📷 Album: 2 photos, 1 video\nTrip", captionRow.text);
        assertTrue("the caption updates it silently", seen.toxArrived(prefs, captionRow.event, 2_000L));

        final MediaAlbumAlerts.Shown video = MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, FRIEND, null,
                PushPreviewSeen.forFile(FRIEND, item(ALBUM, 2, 3, 1, true), PushPreviewPayload.KIND_VIDEO, "c.mp4"),
                "c.mp4", 3_000L);
        assertEquals("📷 Album: 2 photos, 1 video\nTrip", video.text);
        assertTrue(seen.toxArrived(prefs, video.event, 3_000L));

        // Any other row is left as it is.
        assertNull(MediaAlbumAlerts.of(gate, MediaAlbum.ENGLISH, FRIEND, null,
                                       PushPreviewSeen.forFile(FRIEND, MediaAlbumTest.repeat("ab", 32),
                                                               PushPreviewPayload.KIND_PHOTO, "x.jpg"), "x", 4_000L));
        assertNull(MediaAlbumAlerts.of(gate, MediaAlbum.ENGLISH, FRIEND, null,
                                       PushPreviewSeen.forReaction(first, "👍"), "👍", 4_000L));
        assertNull(MediaAlbumAlerts.of(gate, MediaAlbum.ENGLISH, FRIEND, null, null, "x", 4_000L));
    }

    @Test
    public void in_a_group_the_caption_after_the_last_item_joins_the_albums_notification()
    {
        final MediaAlbum.AlertGate gate = new MediaAlbum.AlertGate();
        final String group = "GROUPID";
        final MediaAlbumAlerts.Shown first = MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, group, MEMBER, PushPreviewSeen.forGroupFile(item(ALBUM, 0, 2, 0, true)),
                "a.jpg", 1_000L);
        assertEquals("📷 Album: 2 photos", first.text);
        MediaAlbumAlerts.of(gate, MediaAlbum.ENGLISH, group, MEMBER,
                            PushPreviewSeen.forGroupFile(item(ALBUM, 1, 2, 0, true)), "b.jpg", 2_000L);
        final MediaAlbumAlerts.Shown caption = MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, group, MEMBER, PushPreviewSeen.forGroupText(5L, MEMBER, "Trip", "Trip"),
                "Trip", 3_000L);
        assertNotNull(caption);
        assertEquals("📷 Album: 2 photos\nTrip", caption.text);
        assertTrue(caption.event.marks.contains(PushPreviewSeen.albumMark(ALBUM)));
        assertNull("a text later is a text", MediaAlbumAlerts.of(
                gate, MediaAlbum.ENGLISH, group, MEMBER, PushPreviewSeen.forGroupText(6L, MEMBER, "x", "x"), "x",
                3_100L));
    }

    // ---- the wake (5.6) ----

    /** The English words with an album's, as PushPreviewReceiver gives them. */
    private static final class WithAlbum implements PushPreviewText.Labels
    {
        private static final PushPreviewText.Labels EN = PushPreviewTextTest.EN;

        @Override
        public String album(final int count, final int videos)
        {
            return MediaAlbum.alertText(count, videos, null, MediaAlbum.ENGLISH);
        }

        @Override
        public String appTitle()
        {
            return EN.appTitle();
        }

        @Override
        public String newMessage()
        {
            return EN.newMessage();
        }

        @Override
        public String newReaction()
        {
            return EN.newReaction();
        }

        @Override
        public String voice()
        {
            return EN.voice();
        }

        @Override
        public String video()
        {
            return EN.video();
        }

        @Override
        public String photo()
        {
            return EN.photo();
        }

        @Override
        public String file()
        {
            return EN.file();
        }

        @Override
        public String fileNamed(final String name)
        {
            return EN.fileNamed(name);
        }

        @Override
        public String reactionToText(final String emoji, final String text)
        {
            return EN.reactionToText(emoji, text);
        }

        @Override
        public String reactionToVoice(final String emoji)
        {
            return EN.reactionToVoice(emoji);
        }

        @Override
        public String reactionToVideo(final String emoji)
        {
            return EN.reactionToVideo(emoji);
        }

        @Override
        public String reactionToPhoto(final String emoji)
        {
            return EN.reactionToPhoto(emoji);
        }

        @Override
        public String reactionToFile(final String emoji)
        {
            return EN.reactionToFile(emoji);
        }

        @Override
        public String reactionToMessage(final String emoji)
        {
            return EN.reactionToMessage(emoji);
        }

        @Override
        public String location()
        {
            return EN.location();
        }

        @Override
        public String reactionToLocation(final String emoji)
        {
            return EN.reactionToLocation(emoji);
        }
    }

    private static PushPreviewPayload wake(final String itemId, final String captionText)
    {
        final MediaAlbum.Tag tag = MediaAlbum.readTag(itemId, MediaAlbum.Where.FILE);
        return PushPreviewPayload.file(PushPreviewPayload.albumKind(tag), null, itemId, "Isa", NOW_S)
                                 .inAlbum(tag, captionText);
    }

    @Test
    public void the_wake_of_an_album_says_what_it_holds_and_its_caption_and_reads_back()
    {
        final String first = item(ALBUM, 0, 5, 2, true);
        final PushPreviewPayload sent = wake(first, "Trip");
        final PushPreviewPayload read = PushPreviewPayload.parse(sent.toJson());
        assertNotNull(read);
        assertEquals(PushPreviewPayload.KIND_PHOTO, read.kind);
        assertEquals(PushPreviewPayload.fileEventKey(first), read.eventKey);
        assertEquals(ALBUM, read.albumId);
        assertEquals(5, read.albumCount);
        assertEquals(2, read.albumVideos);
        assertEquals("Trip", read.albumCaption);
        assertNull("no file name of an item", read.body);

        final PushPreviewText.Labels words = new WithAlbum();
        final PushPreviewText.Shown shown = PushPreviewText.select(read, null, true, NOW_S, words);
        assertEquals("Isa", shown.title);
        assertEquals("📷 Album: 3 photos, 2 videos\nTrip", shown.body);
        final PushPreviewPayload videos = PushPreviewPayload.parse(wake(item(ALBUM, 0, 4, 4, false), null).toJson());
        assertEquals(PushPreviewPayload.KIND_VIDEO, videos.kind);
        assertEquals("🎬 Album: 4 videos", PushPreviewText.select(videos, null, true, NOW_S, words).body);
        // KHANDAQ (task 14, 03.12.2026): an album of 20 is told so; one past it is told as a file of its own.
        final String twenty =
                new String(wake(item(ALBUM, 0, 20, 5, false), null).toJson(), StandardCharsets.UTF_8);
        final PushPreviewPayload most = PushPreviewPayload.parse(twenty.getBytes(StandardCharsets.UTF_8));
        assertEquals(ALBUM, most.albumId);
        assertEquals(20, most.albumCount);
        assertEquals("📷 Album: 15 photos, 5 videos", PushPreviewText.select(most, null, true, NOW_S, words).body);
        assertTrue(twenty.contains(",\"an\":20,"));
        final PushPreviewPayload past = PushPreviewPayload.parse(
                twenty.replace(",\"an\":20,", ",\"an\":21,").getBytes(StandardCharsets.UTF_8));
        assertNotNull(past);
        assertNull(past.albumId);
        assertEquals(0, past.albumCount);

        // The app shown the album's preview knows every row of it as told already.
        final PushPreviewSeen seen = new PushPreviewSeen();
        final MemoryPreferences prefs = new MemoryPreferences();
        final PushPreviewSeen.Event preview = PushPreviewSeen.forPreview(FRIEND, read);
        assertTrue(preview.marks.contains(PushPreviewSeen.albumMark(ALBUM)));
        seen.pushShown(prefs, preview, 1_000L);
        final MediaAlbumAlerts.Shown third = MediaAlbumAlerts.of(
                new MediaAlbum.AlertGate(), MediaAlbum.ENGLISH, FRIEND, null,
                PushPreviewSeen.forFile(FRIEND, item(ALBUM, 3, 5, 2, true), PushPreviewPayload.KIND_VIDEO, "d.mp4"),
                "d.mp4", 2_000L);
        assertTrue(seen.toxArrived(prefs, third.event, 2_000L));
    }

    @Test
    public void an_old_receiver_gets_the_photo_wake_it_knows_and_unsound_album_fields_are_dropped()
    {
        final String first = item(ALBUM, 0, 3, 0, true);
        final PushPreviewPayload plain = PushPreviewPayload.file(PushPreviewPayload.KIND_PHOTO, null, first, "Isa",
                                                                 NOW_S);
        final String old = new String(plain.toJson(), StandardCharsets.UTF_8);
        final String album = new String(wake(first, "Trip").toJson(), StandardCharsets.UTF_8);
        // The same fields in the same order, and the album's four after them, which an old app ignores.
        assertTrue(album.startsWith(old.substring(0, old.length() - 1) + ",\"al\":\"" + ALBUM + "\""));
        assertTrue(album.endsWith(",\"an\":3,\"av\":0,\"ac\":\"Trip\"}"));
        // The old app's words for it: a photo.
        assertEquals("📷 Photo", PushPreviewText.select(PushPreviewPayload.parse(old.getBytes(StandardCharsets.UTF_8)),
                                                       null, true, NOW_S, PushPreviewTextTest.EN).body);

        final String base = old.substring(0, old.length() - 1);
        for (final String fields : new String[]{",\"al\":\"0123456789abcde\",\"an\":3,\"av\":0",
                                                ",\"al\":\"0123456789abcdeg\",\"an\":3,\"av\":0",
                                                ",\"al\":\"" + ALBUM + "\",\"an\":21,\"av\":0",
                                                ",\"al\":\"" + ALBUM + "\",\"an\":1,\"av\":0",
                                                ",\"al\":\"" + ALBUM + "\",\"an\":3,\"av\":4",
                                                ",\"al\":\"" + ALBUM + "\",\"an\":\"3\",\"av\":0",
                                                ",\"al\":\"" + ALBUM + "\",\"av\":0"})
        {
            final PushPreviewPayload read = PushPreviewPayload.parse((base + fields + "}")
                                                                             .getBytes(StandardCharsets.UTF_8));
            assertNotNull(fields, read);
            assertNull(fields, read.albumId);
            assertEquals(fields, "📷 Photo", PushPreviewText.select(read, null, true, NOW_S,
                                                                   new WithAlbum()).body);
        }
    }

    @Test
    public void only_item_0_of_an_album_wakes()
    {
        assertTrue(MediaAlbumSend.wakes(item(ALBUM, 0, 3, 0, false)));
        assertFalse(MediaAlbumSend.wakes(item(ALBUM, 1, 3, 0, false)));
        assertFalse(MediaAlbumSend.wakes(item(ALBUM, 2, 3, 0, false)));
        assertTrue("a file of its own", MediaAlbumSend.wakes(MediaAlbumTest.repeat("ab", 32)));
        assertTrue(MediaAlbumSend.wakes(null));
    }

    // ---- the viewer (4.3) ----

    @Test
    public void a_throw_sideways_turns_the_page_the_way_the_language_reads()
    {
        assertEquals(1, MediaAlbumViewer.step(-200, 10, -2000, 100, 500, false, false));
        assertEquals(-1, MediaAlbumViewer.step(200, 10, 2000, 100, 500, false, false));
        assertEquals("right to left the next one is to the left", -1,
                     MediaAlbumViewer.step(-200, 10, -2000, 100, 500, true, false));
        assertEquals(1, MediaAlbumViewer.step(200, 10, 2000, 100, 500, true, false));
        assertEquals("a zoomed-in photo pans", 0, MediaAlbumViewer.step(-200, 0, -2000, 100, 500, false, true));
        assertEquals("too short", 0, MediaAlbumViewer.step(-99, 0, -2000, 100, 500, false, false));
        assertEquals("too slow", 0, MediaAlbumViewer.step(-200, 0, -499, 100, 500, false, false));
        assertEquals("down closes the viewer, it is no page turn", 0,
                     MediaAlbumViewer.step(-200, 150, -2000, 100, 500, false, false));
        assertEquals("a throw back against the drag", 0, MediaAlbumViewer.step(-200, 0, 2000, 100, 500, false, false));
    }

    @Test
    public void the_viewer_knows_the_message_of_an_image_by_its_cache_key()
    {
        assertEquals(42L, MediaAlbumViewer.idOfCacheKey("/a/b#c.jpg#42"));
        assertEquals(-1L, MediaAlbumViewer.idOfCacheKey("/a/b.jpg"));
        assertEquals(-1L, MediaAlbumViewer.idOfCacheKey("/a/b.jpg#"));
        assertEquals(-1L, MediaAlbumViewer.idOfCacheKey("/a/b.jpg#x"));
        assertEquals(-1L, MediaAlbumViewer.idOfCacheKey(null));
    }

    @Test
    public void the_length_of_a_video_turns_to_the_narrow_plate_where_the_full_one_overflows_its_cell()
    {
        // The time 25 wide after a glyph of 12 and a gap of 4, 6 to the plate's sides and 6 in from the cell's: 65.
        assertFalse(MediaAlbumUi.CellView.lengthIsNarrow(25f, 12, 4, 6, 6, 65));
        assertFalse(MediaAlbumUi.CellView.lengthIsNarrow(25f, 12, 4, 6, 6, 120));
        assertTrue(MediaAlbumUi.CellView.lengthIsNarrow(25f, 12, 4, 6, 6, 64));
        assertTrue(MediaAlbumUi.CellView.lengthIsNarrow(25.5f, 12, 4, 6, 6, 65));
        // A longer length needs a wider cell.
        assertTrue(MediaAlbumUi.CellView.lengthIsNarrow(44f, 12, 4, 6, 6, 80));
    }

    // ---- the preview (1.1) ----

    @Test
    public void a_thumbnail_dragged_in_the_strip_moves_the_item_on_screen_with_it()
    {
        // 0 1 2 3 4, item 1 dragged to 3: 0 2 3 1 4.
        assertEquals(3, MediaSendPreviewActivity.movedIndex(1, 1, 3));
        assertEquals(1, MediaSendPreviewActivity.movedIndex(2, 1, 3));
        assertEquals(2, MediaSendPreviewActivity.movedIndex(3, 1, 3));
        assertEquals(0, MediaSendPreviewActivity.movedIndex(0, 1, 3));
        assertEquals(4, MediaSendPreviewActivity.movedIndex(4, 1, 3));
        // Item 3 dragged to 1: 0 3 1 2 4.
        assertEquals(1, MediaSendPreviewActivity.movedIndex(3, 3, 1));
        assertEquals(2, MediaSendPreviewActivity.movedIndex(1, 3, 1));
        assertEquals(3, MediaSendPreviewActivity.movedIndex(2, 3, 1));
        assertEquals(4, MediaSendPreviewActivity.movedIndex(4, 3, 1));
    }

    @Test
    public void one_send_takes_at_most_twenty_whatever_the_picker_takes()
    {
        // KHANDAQ (task 14, 03.12.2026): 20, it was 10.
        assertEquals(20, MediaSendPreviewHelper.sendItemLimit(0));
        assertEquals(20, MediaSendPreviewHelper.sendItemLimit(100));
        assertEquals(5, MediaSendPreviewHelper.sendItemLimit(5));
        assertEquals(19, MediaSendPreviewHelper.addMoreRoom(1, MediaSendPreviewHelper.sendItemLimit(100)));
        assertEquals(10, MediaSendPreviewHelper.addMoreRoom(10, MediaSendPreviewHelper.sendItemLimit(0)));
        assertEquals(0, MediaSendPreviewHelper.addMoreRoom(20, MediaSendPreviewHelper.sendItemLimit(0)));
    }
}
