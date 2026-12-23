package com.zoffcc.applications.trifa;

import android.content.Context;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line of a forwarded file in the chat on
 * screen (ForwardLineUi): found by its tag between two people and in Saved Messages, by its tag and the first text of
 * its author within 5 s in a group, on both sides; the row of the line drawn by its file, its words the caption of a
 * picture, and the file with it wherever the chat takes one: Delete, a reply, a forward. Before, a forwarded photo
 * stood as a message of the sender's own, on both sides, with nothing to say whose it was (the testers' report).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ForwardLineUiTest
{
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String A = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    /** Members who relayed rows of the history ("via" of the cases of "relayed" in tools/forwards). */
    private static final String Z = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4";
    private static final String W = "E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5";
    private static final String MARK = "↪ ";
    private static final byte[] SEA = {1, 2, 3, 4, 5, 6, 7, 8};
    private static final byte[] WAVES = {8, 7, 6, 5, 4, 3, 2, 1};

    private Context context;
    private String gid;
    private String savedToxId;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private List<Long> directSelection;
    private List<Long> groupSelection;

    @Before
    public void setUp()
    {
        context = ReplyCaptionTest.words(RuntimeEnvironment.getApplication());
        TrifaToxService.orma = new InMemoryOrma();
        savedToxId = TRIFAGlobals.global_my_toxid;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        directSelection = new ArrayList<>(MainActivity.selected_messages);
        groupSelection = new ArrayList<>(MainActivity.selected_group_messages);
        TRIFAGlobals.global_my_toxid = ReplyCaptionTest.ME + "000000000000";
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x71);
        NamesIncomingBypassTest.Tox.reset(171L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, A, "Amina");
        gid = HelperGroup.tox_group_by_groupnum__wrapper(171L);
    }

    @After
    public void tearDown()
    {
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages.addAll(directSelection);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(groupSelection);
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_forwarded_file_says_whom_it_came_from_on_both_sides()
    {
        // Ours, the line right after it; theirs, whose line came first and a minute apart; a voice note of theirs with
        // a line and no words; a line of another forward; a photo with no tag and a forwarded text after it.
        final Message ours = file(10, "me", 0, "sea.jpg", ForwardLine.tag(SEA, ForwardLine.FILE));
        final Message oursLine = line(11, "me", 300, ForwardLine.tag(SEA, ForwardLine.LINE),
                                      MARK + "Forwarded from Omar\nThe sea this morning");
        final Message theirsLine = line(12, "A", 60_000, ForwardLine.tag(WAVES, ForwardLine.LINE),
                                        MARK + "Forwarded from Bilal\nThe waves");
        final Message hello = text(13, "A", 61_000, "Salam");
        final Message theirs = file(14, "A", 120_000, "waves.jpg", ForwardLine.tag(WAVES, ForwardLine.FILE));
        final Message voice = file(15, "A", 180_000, "voice_1.file.m4a", ForwardLine.tag(SEA, ForwardLine.FILE));
        final Message voiceLine = line(16, "A", 180_200, ForwardLine.tag(SEA, ForwardLine.LINE),
                                       MARK + "Forwarded from Omar");
        final Message plain = file(17, "A", 240_000, "plain.jpg", null);
        final Message forwarded = text(18, "A", 240_300, MARK + "Forwarded from Bilal\nNot a caption");
        final MessagelistAdapter chat = showDirect(ours, oursLine, theirsLine, hello, theirs, voice, voiceLine, plain,
                                                   forwarded);

        assertSame(oursLine, chat.line_index.lineOf(10));
        assertSame(theirsLine, chat.line_index.lineOf(14));
        assertSame("its author's line of its forward, not ours of the same id", voiceLine, chat.line_index.lineOf(15));
        assertNull(chat.line_index.lineOf(17));
        assertTrue(chat.line_index.hides(11));
        assertTrue(chat.line_index.hides(12));
        assertFalse(chat.line_index.hides(13));
        assertFalse("a forwarded text stands on its own", chat.line_index.hides(18));
        assertEquals(14L, chat.line_index.fileOf(12));

        // Ours says it too, at our side; theirs at theirs; the words are a picture's caption, a voice note has none.
        final AirForward.Shown sent = ForwardLineUi.shown(ours, oursLine);
        assertTrue(sent.ours);
        assertEquals("Omar", sent.line.name);
        assertEquals("The sea this morning", sent.words);
        assertEquals("Forwarded from " + NameRules.isolate("Omar"), ForwardLineUi.said(context, ours, sent));
        final AirForward.Shown came = ForwardLineUi.shown(theirs, theirsLine);
        assertFalse(came.ours);
        assertEquals("Bilal", came.line.name);
        assertTrue(ForwardLineUi.isPicture(theirs));
        assertFalse(ForwardLineUi.isPicture(voice));
        assertEquals("", ForwardLineUi.shown(voice, voiceLine).words);
        assertSame("a reply names a photo by the words of its line", oursLine, chat.pictureCaptionOf(ours));
        assertNull("a voice note has no caption", chat.pictureCaptionOf(voice));
        assertEquals("The waves", MediaAlbumUi.shownText(context, chat.pictureCaptionOf(theirs)));

        // A file forwarded with its line takes no other caption, and a header is no caption of a photo without one.
        assertFalse(ChatCaptionHelper.is_caption_pair(ours, oursLine));
        assertFalse(ChatCaptionHelper.is_caption_pair(ours, text(19, "me", 400, "Look")));
        assertFalse(ChatCaptionHelper.is_caption_pair(plain, forwarded));
        assertFalse("the line of another file, its header alone", ChatCaptionHelper.is_caption_pair(
                plain, line(20, "A", 240_400, ForwardLine.tag(WAVES, ForwardLine.LINE), MARK + "Forwarded from Omar")));
        assertTrue(ChatCaptionHelper.is_caption_pair(plain, text(21, "A", 240_400, "Look")));

        // Delete takes the line with its file; a quote of the line leads to its file.
        assertEquals(Arrays.asList(10L, 11L), deletedDirect(10L));
        assertEquals(Arrays.asList(15L, 16L), deletedDirect(15L));
        assertEquals(4, chat.findPositionForReply(ReplyCaptionTest.head(12, 60_000, null, "")));
    }

    @Test
    public void in_a_group_the_line_is_the_first_text_of_its_author_within_5_s()
    {
        final GroupMessage photo = groupFile(30, A, 0, "sea.jpg", ForwardLine.tag(SEA, ForwardLine.FILE));
        final GroupMessage other = groupText(31, ReplyCaptionTest.ME, 100, "Hello");
        final GroupMessage line = groupText(32, A, 400, MARK + "Forwarded from Omar\nThe sea");
        final GroupMessage late = groupFile(33, A, 60_000, "late.jpg", ForwardLine.tag(WAVES, ForwardLine.FILE));
        final GroupMessage lateLine = groupText(34, A, 65_001, MARK + "Forwarded from Omar");
        final GroupMessage voice = groupFile(35, A, 120_000, "voice_1.file.m4a", ForwardLine.tag(WAVES,
                                                                                                 ForwardLine.FILE));
        final GroupMessage aside = groupText(36, A, 120_100, MARK + "Forwarded from Omar");
        aside.private_message = 1;
        final GroupMessage voiceLine = groupText(37, A, 120_200, MARK + "Forwarded from Bilal");
        final GroupMessage ours = groupFile(38, ReplyCaptionTest.ME, 180_000, "ours.jpg",
                                            ForwardLine.tag(SEA, ForwardLine.FILE));
        final GroupMessage oursLine = groupText(39, ReplyCaptionTest.ME, 180_300, MARK + "Forwarded from Amina\nHi");
        final GroupMessage plain = groupFile(40, A, 240_000, "plain.jpg", null);
        final GroupMessage forwarded = groupText(41, A, 240_300, MARK + "Forwarded from Omar\nNot a caption");
        final GroupMessagelistAdapter group = showGroup(photo, other, line, late, lateLine, voice, aside, voiceLine,
                                                        ours, oursLine, plain, forwarded);

        assertSame("another's text between them", line, group.line_index.lineOf(30));
        assertNull("5 s and a millisecond after it", group.line_index.lineOf(33));
        assertFalse(group.line_index.hides(34));
        assertSame("past a private message of its author", voiceLine, group.line_index.lineOf(35));
        assertFalse(group.line_index.hides(36));
        assertSame(oursLine, group.line_index.lineOf(38));
        assertTrue(ForwardLineUi.shown(ours, oursLine).ours);
        assertEquals("Amina", ForwardLineUi.shown(ours, oursLine).line.name);
        assertNull("a photo with no tag takes no line", group.line_index.lineOf(40));
        assertFalse(ChatCaptionHelper.is_group_caption_pair(plain, forwarded));
        assertFalse(ChatCaptionHelper.is_group_caption_pair(photo, groupText(42, A, 300, "Look")));

        assertEquals(Arrays.asList(30L, 32L), deletedGroup(30L));
        assertEquals(Arrays.asList(38L, 39L), deletedGroup(38L));
        assertEquals("Hi", MediaAlbumUi.shownText(context, group.pictureCaptionOf(ours)));
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): every case of "relayed" in
     * tools/forwards, files of a group and their lines that came by its history, the rows as the phone keeps them with
     * the member that relayed each: the line of a file is a text of its author as an album groups them, through the
     * member that relayed both when they name nobody, and whoever relayed them when both name their author. The search
     * of one file, the search of the chat and the chat on screen find the same.
     */
    @Test
    public void every_case_of_the_relayed_files()
    {
        int cases = 0;
        for (final JsonElement one : ForwardLineVectorsTest.vectors().getAsJsonArray("relayed"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String what = c.get("what").getAsString();
            assertEquals(what, "group", c.get("where").getAsString());
            final List<GroupMessage> rows = new ArrayList<>();
            final List<ForwardLine.Row> read = new ArrayList<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final GroupMessage m = relayedRow(r.getAsJsonObject());
                rows.add(m);
                read.add(ForwardLineUi.rowOf(m));
            }
            final int[] all = ForwardLineUi.lineIndexes(rows, true);
            final GroupMessagelistAdapter group = showGroup(rows.toArray(new GroupMessage[0]));
            for (final Map.Entry<String, JsonElement> expected : c.getAsJsonObject("lineOf").entrySet())
            {
                final long file = Long.parseLong(expected.getKey());
                final Long line = expected.getValue().isJsonNull() ? null : expected.getValue().getAsLong();
                int at = 0;
                while (rows.get(at).id != file)
                {
                    at++;
                }
                final int found = ForwardLine.lineOf(read, at, true);
                assertEquals(what, line, (found < 0) ? null : rows.get(found).id);
                assertEquals(what + ", the search of the chat", found, all[at]);
                final Object shown = group.line_index.lineOf(file);
                final Long shownId = (shown == null) ? null : ((GroupMessage) shown).id;
                assertEquals(what + ", the chat on screen", line, shownId);
                if (line != null)
                {
                    assertTrue(what, group.line_index.hides(line));
                }
            }
            cases++;
        }
        assertEquals(9, cases);
    }

    /** A row of a case of "relayed" as the phone keeps it: its author confirmed or not, and who relayed it. */
    private GroupMessage relayedRow(final JsonObject row)
    {
        final long id = row.get("row").getAsLong();
        final String author = relayedKey(row.get("author").getAsString());
        final long ms = row.get("ms").getAsLong();
        final String kind = row.get("kind").getAsString();
        final GroupMessage m = "text".equals(kind)
                               ? groupText(id, author, ms, row.get("text").getAsString())
                               : groupFile(id, author, ms, "voice".equals(kind) ? "voice_1.file.m4a" : "sea.jpg",
                                           row.get("id").getAsString());
        m.TRIFA_SYNC_TYPE = row.get("confirmed").getAsBoolean()
                            ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value
                            : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        if (!row.get("via").isJsonNull())
        {
            m.tox_group_peer_pubkey_syncer_01 = relayedKey(row.get("via").getAsString());
        }
        return m;
    }

    private static String relayedKey(final String who)
    {
        switch (who)
        {
            case "A":
                return A;
            case "Z":
                return Z;
            default:
                assertEquals("W", who);
                return W;
        }
    }

    @Test
    public void a_file_kept_in_saved_messages_stands_at_the_side_of_whom_its_line_names()
    {
        final Message kept = file(50, "me", 0, "sea.jpg", ForwardLine.tag(SEA, ForwardLine.FILE));
        final Message note = line(51, "me", 0, ForwardLine.tag(SEA, ForwardLine.LINE),
                                  MARK + "Amina" + AirForward.DOT + "Lessons\nThe sea");
        final Message ours = file(52, "me", 60_000, "ours.jpg", null);
        final Message ourCaption = text(53, "me", 60_200, "Dates to buy");
        for (final Message row : Arrays.asList(kept, note, ours, ourCaption))
        {
            row.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        }
        final MessagelistAdapter saved = showDirect(kept, note, ours, ourCaption);

        assertSame(note, saved.line_index.lineOf(50));
        assertFalse("at Amina's side", AirTranscript.ours(kept));
        assertEquals("Amina", ForwardLineUi.shownInSaved(kept).line.name);
        assertEquals("Lessons", ForwardLineUi.shownInSaved(kept).line.group);
        assertTrue("a file of our own", AirTranscript.ours(ours));
        assertNull(ForwardLineUi.shownInSaved(ours));
        // In the run of a text kept there under the same line.
        final Message keptText = text(54, "me", 0, MARK + "Amina" + AirForward.DOT + "Lessons\nHi");
        keptText.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(AirTranscript.directRunKey(keptText).author, AirTranscript.directRunKey(kept).author);
        assertEquals("", AirTranscript.directRunKey(ours).author);
    }

    /**
     * A forwarded album draws its line itself: its caption, whose header goes over the grid and whose words under it;
     * the line search leaves its items to it. In a chat with a person and in a group.
     */
    @Test
    public void a_forwarded_album_says_whom_it_came_from_over_its_grid()
    {
        final String id = "0123456789abcdef";
        final Message first = file(60, "A", 0, "1.jpg",
                                   ForwardLine.forwardedAlbum(MediaAlbumTest.item(id, 0, 2, 0, true)));
        final Message second = file(61, "A", 100, "2.jpg",
                                    ForwardLine.forwardedAlbum(MediaAlbumTest.item(id, 1, 2, 0, true)));
        final Message caption = line(62, "A", 300, ForwardLine.forwardedAlbum(MediaAlbumTest.caption(id, 2, 0)),
                                     MARK + "Forwarded from Omar\nOur trip");
        final MessagelistAdapter chat = showDirect(first, second, caption);
        final MediaAlbumUi.Album album = chat.album_index.albumOf(60);
        assertTrue(album.forwarded());
        assertEquals("Our trip", album.captionText(context));
        assertEquals("Forwarded from " + NameRules.isolate("Omar"), album.forwardSaid(context));
        assertEquals("Our trip", MediaAlbumUi.quoteOf(context, false, 61));
        assertNull("the album draws its line", chat.line_index.lineOf(60));
        assertFalse(chat.line_index.hides(62));

        // Not forwarded: no line over it, its caption as it is.
        final String other = "fedcba9876543210";
        final Message plain = file(70, "A", 60_000, "3.jpg", MediaAlbumTest.item(other, 0, 2, 0, true));
        final Message plain2 = file(71, "A", 60_100, "4.jpg", MediaAlbumTest.item(other, 1, 2, 0, true));
        final Message plainCaption = line(72, "A", 60_300, MediaAlbumTest.caption(other, 2, 0), "The garden");
        final MessagelistAdapter again = showDirect(plain, plain2, plainCaption);
        assertFalse(again.album_index.albumOf(70).forwarded());
        assertNull(again.album_index.albumOf(70).forwardSaid(context));
        assertEquals("The garden", again.album_index.albumOf(70).captionText(context));

        // In a group: its caption by time, as an album's is; its items take no line of their own.
        final GroupMessage one = groupFile(80, A, 0, "1.jpg",
                                           ForwardLine.forwardedAlbum(MediaAlbumTest.item(id, 0, 2, 0, true)));
        final GroupMessage two = groupFile(81, A, 100, "2.jpg",
                                           ForwardLine.forwardedAlbum(MediaAlbumTest.item(id, 1, 2, 0, true)));
        final GroupMessage itsLine = groupText(82, A, 400, MARK + "Forwarded from Omar");
        final GroupMessagelistAdapter group = showGroup(one, two, itsLine);
        assertTrue(group.album_index.albumOf(80).forwarded());
        assertEquals("Forwarded from " + NameRules.isolate("Omar"), group.album_index.albumOf(80).forwardSaid(context));
        assertNull("a header alone: no caption", group.album_index.albumOf(80).captionText(context));
        assertNull(group.line_index.lineOf(80));
        assertNull(group.line_index.lineOf(81));
        assertFalse(group.line_index.hides(82));
    }

    // ---- the selection a Delete takes ----

    private static List<Long> deletedDirect(final Long... picked)
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages.addAll(Arrays.asList(picked));
        MediaAlbumActions.expandSelectionForDelete();
        return new ArrayList<>(MainActivity.selected_messages);
    }

    private static List<Long> deletedGroup(final Long... picked)
    {
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(Arrays.asList(picked));
        MediaAlbumActions.expandSelectionForDelete();
        return new ArrayList<>(MainActivity.selected_group_messages);
    }

    // ---- a chat on screen ----

    private MessagelistAdapter showDirect(final Message... rows)
    {
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.message_list_fragment = chat;
        return chat.adapter;
    }

    private GroupMessagelistAdapter showGroup(final GroupMessage... rows)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.group_message_list_fragment = group;
        return group.adapter;
    }

    private static Message text(final long id, final String author, final long ms, final String words)
    {
        return ReplyCaptionTest.directText(id, author, ms, words);
    }

    private static Message line(final long id, final String author, final long ms, final String tag,
                                final String words)
    {
        final Message m = text(id, author, ms, words);
        m.msg_idv3_hash = tag;
        return m;
    }

    private static Message file(final long id, final String author, final long ms, final String name,
                                final String tag)
    {
        final Message m = ReplyCaptionTest.directFile(id, author, ms, name);
        m.ft_id_anchor_hex = tag;
        return m;
    }

    private GroupMessage groupText(final long id, final String author, final long ms, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = author;
        m.direction = ReplyCaptionTest.ME.equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    private GroupMessage groupFile(final long id, final String author, final long ms, final String name,
                                   final String tag)
    {
        final GroupMessage m = groupText(id, author, ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.msg_id_hash = tag;
        return m;
    }
}
