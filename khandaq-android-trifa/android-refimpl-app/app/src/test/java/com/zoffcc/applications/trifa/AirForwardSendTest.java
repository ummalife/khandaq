package com.zoffcc.applications.trifa;

import android.content.Context;
import android.net.Uri;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md sections 3, 5 and 6): what Send of a forward does round the rule
 * (AirForwardSend): the messages taken from the chat, read again at Send, and handed to every chat chosen through a
 * send path, here one that records what it is handed. Before, a forward went to one chat, with the texts only, joined
 * into one message (G1, G2), and an album went to Saved Messages only.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirForwardSendTest
{
    private static final String PERSON_A_KEY = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String PERSON_A = AirRepository.FRIEND_PREFIX + PERSON_A_KEY;
    private static final String LESSONS = AirRepository.GROUP_PREFIX
                                          + "5717d1e05717d1e05717d1e05717d1e05717d1e05717d1e05717d1e05717d1e0";
    private static final String FAILED = "Failed";

    private InMemoryOrma db;
    private Context context;

    @Before
    public void setUp()
    {
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    // ---- the send glue (vectors: "send", "album") ----

    @Test
    public void a_forward_goes_to_every_chat_chosen_each_once()
    {
        final Recorder sink = new Recorder();
        final List<AirForwardTargets.Chat> chosen = Arrays.asList(person(), group(), saved());
        final List<AirForwardSend.Ready> ready = Arrays.asList(
                AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, "kept here", "for people"),
                AirForwardSend.Ready.file(new File("notes.pdf"), "notes.pdf"),
                AirForwardSend.Ready.album(Arrays.asList(new File("1.jpg"), new File("2.mp4")),
                                           Arrays.asList("1.jpg", "2.mp4"), Arrays.asList(false, true), "The trip"),
                AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.LOCATION, "pin kept", "pin"));

        final List<AirForwardTargets.Outcome> outcomes = send(chosen, ready, "  Look  ", sink);

        // Each chat once, in the order marked, the comment first, then each message as a message of its own.
        assertEquals(Arrays.asList(
                PERSON_A + " [TEXT Look, TEXT for people, FILE [notes.pdf], ALBUM The trip [1.jpg, 2.mp4], TEXT pin]",
                LESSONS + " [TEXT Look, TEXT for people, FILE [notes.pdf], ALBUM The trip [1.jpg, 2.mp4], TEXT pin]",
                AirRepository.SAVED_ID
                + " [TEXT Look, TEXT kept here, FILE [notes.pdf], ALBUM The trip [1.jpg, 2.mp4], TEXT pin kept]"),
                     sink.calls);
        final AirForwardTargets.Result result = AirForwardTargets.result(outcomes, 0);
        assertNull(result.open);
        assertEquals(Collections.singletonList(
                new AirForwardTargets.ToastLine(AirForwardTargets.ToastLine.Kind.FORWARDED, 3, "", "")), result.lines);
        assertTrue(result.sound);
        assertEquals("Forwarded to chats: 3", AirForwardPicker.toastText(context, result.lines));
    }

    @Test
    public void a_chat_that_fails_is_named_and_the_others_get_theirs()
    {
        final Recorder sink = new Recorder();
        sink.failing.add(PERSON_A);
        final List<AirForwardTargets.Outcome> outcomes = send(
                Arrays.asList(person(), group(), saved()),
                Collections.singletonList(AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, "k", "p")), "",
                sink);
        assertEquals(Arrays.asList(LESSONS + " [TEXT p]", AirRepository.SAVED_ID + " [TEXT k]"), sink.calls);
        final AirForwardTargets.Result result = AirForwardTargets.result(outcomes, 0);
        assertTrue(result.held);
        assertTrue(result.sound);
        assertEquals("Forwarded to chats: 2\nNot sent to " + NameRules.isolate("Ample") + ": " + FAILED,
                     AirForwardPicker.toastText(context, result.lines));

        // A message deleted meanwhile is said after the rest; one chat that took it opens, with the words under it.
        final AirForwardTargets.Result one = AirForwardTargets.result(
                Collections.singletonList(new AirForwardTargets.Outcome(LESSONS, "Lessons", true, "")), 1);
        assertEquals(LESSONS, one.open);
        assertEquals("A deleted message was not forwarded", AirForwardPicker.toastText(context, one.lines));
    }

    /** G2: two messages chosen go as two messages, not one text of both. */
    @Test
    public void two_messages_go_as_two_messages()
    {
        final Recorder sink = new Recorder();
        send(Collections.singletonList(person()),
             Arrays.asList(AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, "one", "one"),
                           AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, "two", "two")), "", sink);
        assertEquals(Collections.singletonList(PERSON_A + " [TEXT one, TEXT two]"), sink.calls);
    }

    @Test
    public void an_album_is_forwarded_as_one_album()
    {
        final Recorder sink = new Recorder();
        final List<File> files = Arrays.asList(new File("1.jpg"), new File("2.jpg"), new File("3.jpg"));
        final List<String> names = Arrays.asList("1.jpg", "2.jpg", "3.jpg");
        final List<Boolean> videos = Arrays.asList(false, false, false);
        send(Arrays.asList(person(), group()),
             Collections.singletonList(AirForwardSend.Ready.album(files, names, videos, "Caption")), "", sink);
        assertEquals(Arrays.asList(PERSON_A + " [ALBUM Caption [1.jpg, 2.jpg, 3.jpg]]",
                                   LESSONS + " [ALBUM Caption [1.jpg, 2.jpg, 3.jpg]]"), sink.calls);
        // Each chat gets an album of its own: a new id, its items in their order, its caption.
        final MediaAlbum.Plan first = MediaAlbumSend.planForNames(names, videos, "Caption");
        final MediaAlbum.Plan second = MediaAlbumSend.planForNames(names, videos, "Caption");
        assertNotNull(first);
        assertNotNull(second);
        assertNotEquals(first.albumId, second.albumId);
        assertTrue(first.hasCaption);
        assertEquals(3, first.itemIds.size());
    }

    /**
     * KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a photo goes on with the caption the chat on screen
     * shows under it, chosen alone or with its caption, which never goes apart; a later text chosen with it goes as a
     * message of its own. Each chat is handed the file with its caption, which its send path sends right after the
     * file, as the Send of a picture with a caption does; a file without one, a circle and a file sent as a file take
     * none.
     */
    @Test
    public void a_picture_goes_with_its_caption() throws Exception
    {
        final File kept = File.createTempFile("kq-winter", ".jpg");
        kept.deleteOnExit();
        try (FileOutputStream out = new FileOutputStream(kept))
        {
            out.write(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0});
        }
        final String winter = "How is your winter going?";
        final long at = 1_795_000_000_000L;
        final Message photo = direct("", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        photo.direction = 1;
        photo.filedb_id = -1;
        photo.filename_fullpath = kept.getAbsolutePath();
        photo.sent_timestamp = at;
        photo.id = db.insertIntoMessage(photo);
        final Message caption = direct(winter, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        caption.direction = 1;
        caption.sent_timestamp = at + 300L;
        caption.id = db.insertIntoMessage(caption);
        final Message later = direct("Salam", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        later.direction = 1;
        later.sent_timestamp = at + 60_000L;
        later.id = db.insertIntoMessage(later);
        final MessageListFragment shown = MainActivity.message_list_fragment;
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(Arrays.asList(photo, caption, later)));
        MainActivity.message_list_fragment = chat;
        final String ourName = TRIFAGlobals.global_my_name;
        TRIFAGlobals.global_my_name = "Yucca";
        try
        {
            for (final List<Long> chosen : Arrays.asList(Collections.singletonList(photo.id),
                                                        Arrays.asList(caption.id, photo.id)))
            {
                final AirForwardSend.Source source = AirForwardSend.sourceOf(context, false, chosen);
                assertEquals(chosen.toString(), 1, source.picks.size());
                assertEquals(chosen.toString(), winter, source.picks.get(0).caption);
            }
            final AirForwardSend.Source two = AirForwardSend.sourceOf(context, false,
                                                                      Arrays.asList(later.id, photo.id));
            assertEquals(2, two.picks.size());
            assertEquals(winter, two.picks.get(0).caption);
            assertNull(two.picks.get(1).caption);

            final AirForwardSend.Ready ready = AirForwardSend.readyOf(context, two.picks.get(0), false);
            assertEquals(AirForwardTargets.Fact.Kind.FILE, ready.kind);
            assertEquals(winter, ready.caption);
            final Recorder sink = new Recorder();
            send(Arrays.asList(person(), group(), saved()), Collections.singletonList(ready), "", sink);
            // KHANDAQ (inbox #171, section 5.1): to people with its line, which names us and says its caption; into
            // Saved Messages, ours, with its caption alone, as before.
            final String handed = " [FILE " + winter + " [" + kept.getName() + "]";
            final String line = " line \u21AA " + NameRules.isolate("Yucca") + "|" + winter;
            assertEquals(Arrays.asList(PERSON_A + handed + line + "]", LESSONS + handed + line + "]",
                                       AirRepository.SAVED_ID + handed + "]"), sink.calls);

            // The send path takes the caption of a picture, and of nothing else.
            final AirForwardSend.Piece picture = new AirForwardSend.Piece(
                    AirForwardSend.Piece.Kind.FILE, winter, Collections.singletonList(kept),
                    Collections.singletonList(kept.getName()), Collections.singletonList(false));
            assertEquals(winter, AirForwardSend.captionOf(picture));
            picture.asFile = true;
            assertNull(AirForwardSend.captionOf(picture));
            assertNull(AirForwardSend.captionOf(new AirForwardSend.Piece(
                    AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(kept),
                    Collections.singletonList(kept.getName()), Collections.singletonList(false))));
        }
        finally
        {
            MainActivity.message_list_fragment = shown;
            TRIFAGlobals.global_my_name = ourName;
        }
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a file forwarded with its line goes with
     * the forward tag of a new forward id, and its line, right after it, with the tag of the line; a circle with a new
     * circle tag that says so and carries that forward id; an album with the tags of a new album, each saying it was
     * forwarded, its caption its line. Without a line, as before.
     */
    /**
     * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the line of a forwarded file wakes nobody; the wake of its file, of a
     * circle forwarded and of an album forwarded (its item 0) finds it, and a file of its own finds none.
     */
    @Test
    public void the_wake_of_a_forwarded_file_finds_its_line()
    {
        final AirForwardSend.Piece photo = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "The sea", Collections.singletonList(new File("sea.jpg")),
                Collections.singletonList("sea.jpg"), Collections.singletonList(false));
        photo.line = "\u21AA Forwarded from Ample\nThe sea";
        final String file = AirForwardSend.going(photo, true).plan.itemIds.get(0);
        assertEquals(photo.line, PushPreviewSender.lineOfForwardedFile(file, null));
        final PushPreviewPayload wake = PushPreviewPayload.file(PushPreviewPayload.KIND_PHOTO, null, file, "Isa", 1L)
                                                          .forwardedWith(PushPreviewSender.lineOfForwardedFile(file,
                                                                                                               null));
        assertEquals("Ample", wake.forwardName);
        assertEquals("The sea", wake.forwardCaption);

        final AirForwardSend.Piece circle = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(new File("circle_0a0b0c0d.mp4")),
                Collections.singletonList("circle_0a0b0c0d.mp4"), Collections.singletonList(true));
        circle.circle = new VideoMessages.Tag(4_000, 480);
        circle.line = "\u21AA Forwarded";
        final String round = AirForwardSend.going(circle, true).plan.itemIds.get(0);
        assertEquals(circle.line, PushPreviewSender.lineOfForwardedFile(round, null));

        final AirForwardSend.Piece album = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.ALBUM, "Our trip", Arrays.asList(new File("1.jpg"), new File("2.mp4")),
                Arrays.asList("1.jpg", "2.mp4"), Arrays.asList(false, true));
        album.line = "\u21AA Forwarded from Ample\nOur trip";
        final String first = AirForwardSend.going(album, true).plan.itemIds.get(0);
        final MediaAlbum.Tag tag = MediaAlbum.readTag(first, MediaAlbum.Where.FILE);
        assertEquals(album.line, PushPreviewSender.lineOfForwardedFile(first, tag));
        final PushPreviewPayload albumWake = PushPreviewPayload.file(PushPreviewPayload.albumKind(tag), null, first,
                                                                     "Isa", 1L)
                .inAlbum(tag, MediaAlbumSend.captionOf(tag.albumId))
                .forwardedWith(PushPreviewSender.lineOfForwardedFile(first, tag));
        assertEquals("Our trip", albumWake.albumCaption);
        assertEquals("Ample", albumWake.forwardName);
        assertNull(albumWake.forwardCaption);

        // A file of its own, an album of its own, a line's own tag: none.
        assertNull(PushPreviewSender.lineOfForwardedFile(repeatHex("AB"), null));
        final MediaAlbum.Plan own = MediaAlbumSend.planForNames(Arrays.asList("1.jpg", "2.jpg"),
                                                                Arrays.asList(false, false), "Our trip");
        assertNull(PushPreviewSender.lineOfForwardedFile(own.itemIds.get(0),
                                                         MediaAlbum.readTag(own.itemIds.get(0), MediaAlbum.Where.FILE)));
        photo.line = "\u21AA Forwarded from Ample\nThe sea";
        final AirForwardSend.Going again = AirForwardSend.going(photo, true);
        assertNull(PushPreviewSender.lineOfForwardedFile(again.plan.captionId, null));
    }

    private static String repeatHex(final String two)
    {
        final StringBuilder out = new StringBuilder(64);
        for (int i = 0; i < 32; i++)
        {
            out.append(two);
        }
        return out.toString();
    }

    @Test
    public void a_forwarded_file_goes_with_its_line_tied_to_it_by_its_tag()
    {
        final String line = "\u21AA Forwarded from Ample\nThe sea";
        final AirForwardSend.Piece photo = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "The sea", Collections.singletonList(new File("sea.jpg")),
                Collections.singletonList("sea.jpg"), Collections.singletonList(false));
        photo.line = line;
        final AirForwardSend.Going going = AirForwardSend.going(photo, true);
        assertEquals(line, going.text);
        assertNotNull(going.plan);
        final ForwardLine.Tag file = ForwardLine.read(going.plan.itemIds.get(0));
        final ForwardLine.Tag tied = ForwardLine.read(going.plan.captionId);
        assertEquals("forward", file.kind);
        assertEquals(ForwardLine.FILE, file.index);
        assertEquals("forward", tied.kind);
        assertEquals(ForwardLine.LINE, tied.index);
        assertEquals(file.forwardId, tied.forwardId);
        assertTrue(ForwardLine.isLineOfPersonFile(going.plan.itemIds.get(0), going.plan.captionId));
        assertTrue(ForwardLine.isChosenTextId(going.plan.captionId));
        assertEquals(Collections.singletonList("sea.jpg"), going.plan.names);
        // Kept in Saved Messages, its note keeps the tag of the line.
        final long note = FavoritesChatHelper.sendTextMessage(line, false, going.plan.captionId);
        assertEquals(going.plan.captionId, db.selectFromMessage().idEq(note).toList().get(0).msg_idv3_hash);
        // Each forward of it, and each chat, a new forward id.
        final String again = AirForwardSend.going(photo, true).plan.itemIds.get(0);
        assertNotEquals(file.forwardId, ForwardLine.read(again).forwardId);

        final AirForwardSend.Piece circle = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(new File("circle_0a0b0c0d.mp4")),
                Collections.singletonList("circle_0a0b0c0d.mp4"), Collections.singletonList(true));
        circle.circle = new VideoMessages.Tag(4_000, 480);
        circle.line = "\u21AA Forwarded from Ample";
        final AirForwardSend.Going round = AirForwardSend.going(circle, true);
        final ForwardLine.Tag circleTag = ForwardLine.read(round.plan.itemIds.get(0));
        assertEquals("circle", circleTag.kind);
        assertTrue(circleTag.forwarded);
        assertNotNull("still a circle of its length and side", VideoMessages.readTag(round.plan.itemIds.get(0)));
        assertEquals(4_000, VideoMessages.readTag(round.plan.itemIds.get(0)).durationMs);
        assertEquals(circleTag.forwardId, ForwardLine.read(round.plan.captionId).forwardId);
        assertEquals(circle.line, round.text);

        final List<File> files = Arrays.asList(new File("1.jpg"), new File("2.mp4"));
        final AirForwardSend.Piece album = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.ALBUM, "Our trip", files, Arrays.asList("1.jpg", "2.mp4"),
                Arrays.asList(false, true));
        album.line = "\u21AA Forwarded from Ample\nOur trip";
        final AirForwardSend.Going many = AirForwardSend.going(album, true);
        assertEquals(album.line, many.text);
        assertTrue(many.plan.hasCaption);
        for (final String id : many.plan.itemIds)
        {
            assertEquals("album", ForwardLine.read(id).kind);
            assertTrue(id, ForwardLine.read(id).forwarded);
            assertNotNull("an item to a reader of albums", MediaAlbum.readTag(id, MediaAlbum.Where.FILE));
        }
        assertTrue(ForwardLine.read(many.plan.captionId).forwarded);
        assertTrue(MediaAlbum.readTag(many.plan.captionId, MediaAlbum.Where.TEXT).hasCaption);
        // An item over the limit: the rest go as files of their own, the line after them.
        assertNull(AirForwardSend.going(album, false).plan);
        assertEquals(album.line, AirForwardSend.going(album, false).text);

        // Without a line, as before: the caption, a circle's own tag, an album with no forward in its tags.
        photo.line = null;
        assertNull(AirForwardSend.going(photo, true).plan);
        assertEquals("The sea", AirForwardSend.going(photo, true).text);
        circle.line = null;
        assertFalse(ForwardLine.read(AirForwardSend.going(circle, true).plan.itemIds.get(0)).forwarded);
        album.line = null;
        assertFalse(ForwardLine.read(AirForwardSend.going(album, true).plan.itemIds.get(0)).forwarded);
        assertEquals("Our trip", AirForwardSend.going(album, true).text);
    }

    // ---- what Forward takes from the chat (G1) ----

    @Test
    public void a_file_here_is_taken_with_the_texts_and_goes_to_a_person_and_a_group() throws Exception
    {
        final File kept = File.createTempFile("kq-forward", ".pdf");
        kept.deleteOnExit();
        try (FileOutputStream out = new FileOutputStream(kept))
        {
            out.write("the notes".getBytes(StandardCharsets.UTF_8));
        }
        final long text = db.insertIntoMessage(direct("Salam", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value));
        final Message file = direct("", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        file.direction = 1;
        file.filedb_id = -1;
        file.filename_fullpath = kept.getAbsolutePath();
        final long fileId = db.insertIntoMessage(file);
        final long pin = db.insertIntoMessage(direct(HelperLocationMessage.encode(41.0, 29.0),
                                                     TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value));

        // Chosen out of order: they go in the order of the log.
        final AirForwardSend.Source source = AirForwardSend.sourceOf(context, false,
                                                                     new HashSet<>(Arrays.asList(pin, fileId, text)));
        assertFalse(source.filesAway);
        assertNull(source.privateOf);
        final List<AirForwardSend.Ready> ready = new ArrayList<>();
        for (final AirForwardSend.Pick pick : source.picks)
        {
            ready.add(AirForwardSend.readyOf(context, pick, false));
        }
        assertEquals(Arrays.asList(AirForwardTargets.Fact.Kind.TEXT, AirForwardTargets.Fact.Kind.FILE,
                                   AirForwardTargets.Fact.Kind.LOCATION), kinds(ready));
        assertEquals(kept, ready.get(1).files.get(0));
        assertTrue(ready.get(0).toPeople, ready.get(0).toPeople.contains("Salam"));

        final Recorder sink = new Recorder();
        send(Arrays.asList(person(), group()), ready, "", sink);
        assertEquals(2, sink.calls.size());
        for (final String call : sink.calls)
        {
            // KHANDAQ (inbox #171): with its line, a file of ours that names us (no name: nobody).
            assertTrue(call, call.contains(", FILE [" + kept.getName() + "] line \u21AA "));
        }

        // Deleted since it was chosen: gone, and said.
        db.deleteFromMessage().idEq(text).execute();
        assertTrue(AirForwardSend.readyOf(context, source.picks.get(0), false).gone);
    }

    @Test
    public void a_file_not_here_yet_stops_the_forward_and_a_call_line_is_left_out()
    {
        final Message coming = direct("", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        coming.direction = 0;
        coming.filedb_id = -1;
        final long comingId = db.insertIntoMessage(coming);
        final long text = db.insertIntoMessage(direct("Salam", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value));
        assertTrue(AirForwardSend.sourceOf(context, false, Arrays.asList(text, comingId)).filesAway);
        assertEquals("Files that are not on this device yet can't be forwarded",
                     context.getString(org.khandaq.messenger.R.string.air_forward_files_away));

        final Message call = direct("Missed call", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        call.message_id = -1;
        final long callId = db.insertIntoMessage(call);
        final AirForwardSend.Source source = AirForwardSend.sourceOf(context, false, Arrays.asList(callId, text));
        assertEquals(1, source.picks.size());
        assertEquals(text, source.picks.get(0).id);
    }

    // ---- the words (vectors: "words") ----

    @Test
    public void the_words_of_the_forward_are_translated() throws Exception
    {
        final String[] names = {"air_forward_comment_hint", "air_forward_send_format", "air_forward_send_spoken",
                                "air_forward_full", "air_forward_done_many", "air_forward_not_sent",
                                "air_forward_deleted", "air_forward_read_only", "air_forward_files_away"};
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String xml = new String(Files.readAllBytes(new File("src/main/res/" + folder + "/strings_air.xml")
                                                                     .toPath()), StandardCharsets.UTF_8);
            final Map<String, String> words = new HashMap<>();
            final Matcher m = Pattern.compile("<string name=\"(air_forward_[a-z_]+)\">([^<]*)</string>").matcher(xml);
            while (m.find())
            {
                words.put(m.group(1), m.group(2));
            }
            for (final String name : names)
            {
                assertTrue(folder + " " + name, words.containsKey(name) && !words.get(name).trim().isEmpty());
            }
            // The cap is written into the words (section 9): a change of it changes them.
            assertTrue(folder, words.get("air_forward_full").contains(String.valueOf(AirForwardTargets.MAX_CHATS)));
            assertTrue(folder, words.get("air_forward_not_sent").contains("%1$s")
                               && words.get("air_forward_not_sent").contains("%2$s"));
        }
        assertEquals("Send (3)", AirForwardPicker.sendLabel(context, 3));
        assertEquals("Send to chats: 3", AirForwardPicker.sendSpoken(context, 3));
        assertEquals("You can choose up to 20 chats",
                     context.getString(org.khandaq.messenger.R.string.air_forward_full));
    }

    // ---- helpers ----

    private List<AirForwardTargets.Outcome> send(final List<AirForwardTargets.Chat> chosen,
                                                 final List<AirForwardSend.Ready> ready, final String comment,
                                                 final AirForwardSend.Sink sink)
    {
        final List<AirForwardTargets.Fact> facts = new ArrayList<>();
        for (final AirForwardSend.Ready one : ready)
        {
            facts.add(one.fact());
        }
        final Map<String, AirForwardTargets.Chat> byId = new HashMap<>();
        for (final AirForwardTargets.Chat chat : chosen)
        {
            byId.put(chat.id, chat);
        }
        return AirForwardSend.each(AirForwardTargets.plan(chosen, facts, comment), byId, ready, FAILED, sink);
    }

    // ---- a group: what follows a file waits for its line ----

    /**
     * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): in a group the first text of ours after a file's offer is
     * the file's line, so nothing else of ours may go between the two. A forward hands the group what follows a file
     * only once its line went (AirForwardSend.toGroupInOrder): every piece went at once before, and the offer of the
     * next file, or a forwarded text, went between a file and its line. The group here sends as NGC does (FakeNgc).
     */
    @Test
    public void in_a_group_what_follows_a_file_waits_for_its_line()
    {
        final AirForwardSend.Piece sea = forwardedFile("sea.jpg", "\u21AA Forwarded from Ample\nThe sea");
        final AirForwardSend.Piece salam = new AirForwardSend.Piece(AirForwardSend.Piece.Kind.TEXT,
                                                                    "\u21AA Forwarded from Ample\nSalam",
                                                                    Collections.emptyList(), Collections.emptyList(),
                                                                    Collections.emptyList());
        final AirForwardSend.Piece hill = forwardedFile("hill.jpg", "\u21AA Forwarded from Yucca");
        final AirForwardSend.Piece notes = forwardedFile("notes.pdf", null);
        final FakeNgc ngc = new FakeNgc();

        AirForwardSend.toGroupInOrder(Arrays.asList(groupSend(sea), groupSend(salam), groupSend(hill),
                                                    groupSend(notes)), ngc, Runnable::run);
        // The first file is handed at once, and nothing after it before its line.
        assertEquals(Collections.emptyList(), ngc.wire);
        assertEquals(1, ngc.waiting());

        ngc.offer();
        assertEquals(Arrays.asList("file sea.jpg", "text \u21AA Forwarded from Ample|The sea",
                                   "text \u21AA Forwarded from Ample|Salam",
                                   "file hill.jpg", "text \u21AA Forwarded from Yucca",
                                   "file notes.pdf"), ngc.wire);
    }

    private static AirForwardSend.Piece forwardedFile(final String name, final String line)
    {
        final AirForwardSend.Piece piece = new AirForwardSend.Piece(
                AirForwardSend.Piece.Kind.FILE, "", Collections.singletonList(new File(name)),
                Collections.singletonList(name), Collections.singletonList(false));
        piece.line = line;
        return piece;
    }

    private static AirForwardSend.GroupSend groupSend(final AirForwardSend.Piece piece)
    {
        final List<Uri> uris = new ArrayList<>();
        for (final File file : piece.files)
        {
            uris.add(Uri.fromFile(file));
        }
        return new AirForwardSend.GroupSend(piece, uris);
    }

    private static AirForwardTargets.Chat person()
    {
        return new AirForwardTargets.Chat(PERSON_A, AirForwardTargets.Kind.PERSON, "Ample", false, -1, 3L, "",
                                          AirForwardTargets.Gone.NONE, null);
    }

    private static AirForwardTargets.Chat group()
    {
        return new AirForwardTargets.Chat(LESSONS, AirForwardTargets.Kind.GROUP, "Lessons", false, -1, 2L, "",
                                          AirForwardTargets.Gone.NONE, null);
    }

    private static AirForwardTargets.Chat saved()
    {
        return new AirForwardTargets.Chat(AirRepository.SAVED_ID, AirForwardTargets.Kind.SAVED, "Saved Messages",
                                          false, -1, 1L, "", AirForwardTargets.Gone.NONE, null);
    }

    private static Message direct(final String words, final int type)
    {
        final Message message = new Message();
        message.tox_friendpubkey = PERSON_A_KEY;
        message.direction = 0;
        message.TRIFA_MESSAGE_TYPE = type;
        message.text = words;
        return message;
    }

    private static List<AirForwardTargets.Fact.Kind> kinds(final List<AirForwardSend.Ready> ready)
    {
        final List<AirForwardTargets.Fact.Kind> kinds = new ArrayList<>();
        for (final AirForwardSend.Ready one : ready)
        {
            kinds.add(one.gone ? null : one.kind);
        }
        return kinds;
    }

    /**
     * A group as NGC sends to it: a text goes at once; the offer of a file when its send comes to it, the latest file
     * handed first, as a photo overtakes a video in flight; a file's text right at its offer, and what waits for that
     * text then; a file with no text lets what follows go once it is handed over, as the group's queue does.
     */
    private static final class FakeNgc implements AirForwardSend.GroupWire
    {
        final List<String> wire = new ArrayList<>();
        private final List<Runnable> offers = new ArrayList<>();

        @Override
        public void text(final String text)
        {
            wire.add("text " + text.replace('\n', '|'));
        }

        @Override
        public void media(final AirForwardSend.Piece piece, final List<Uri> uris, final AirForwardSend.Going going,
                          final Runnable released)
        {
            final String text = going.text;
            offers.add(() -> {
                wire.add("file " + piece.names.get(0));
                if (text != null)
                {
                    text(text);
                    released.run();
                }
            });
            if (text == null)
            {
                released.run();
            }
        }

        int waiting()
        {
            return offers.size();
        }

        /** The offers go, the latest file handed first, until none waits. */
        void offer()
        {
            while (!offers.isEmpty())
            {
                offers.remove(offers.size() - 1).run();
            }
        }
    }

    /** A send path that records what each chat is handed, and fails for the chats named. */
    private static final class Recorder implements AirForwardSend.Sink
    {
        final List<String> calls = new ArrayList<>();
        final Set<String> failing = new HashSet<>();

        @Override
        public AirForwardTargets.Outcome take(final AirForwardTargets.Chat chat, final List<AirForwardSend.Piece> pieces)
        {
            if (failing.contains(chat.id))
            {
                throw new IllegalStateException("no network");
            }
            calls.add(chat.id + " " + pieces);
            return new AirForwardTargets.Outcome(chat.id, chat.title, true, "");
        }
    }
}
