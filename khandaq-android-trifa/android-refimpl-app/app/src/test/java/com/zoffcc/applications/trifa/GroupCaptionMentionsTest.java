package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): the caption of photos and videos sent to a group
 * carries the block of the members its words name, as a text from the field of the chat does. Send makes it once
 * (MediaSendPreviewHelper.groupCaptionAtSend), and it goes with the caption however long that waits for its files: in
 * its rows, the first of them holding the block and the first words, as the caption of an album, and as a text when
 * every file was refused. A caption to a person carries its words alone. The fields of a BEGIN are
 * GroupCaptionFieldsTest's, the wakes GroupCaptionMentionWakeTest's. Tox below is GroupObserverQueueTest.Tox: one group
 * of ours, connected, with personA, personB and personC in it besides us; the rest is the app's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupCaptionMentionsTest.Tox.class})
public class GroupCaptionMentionsTest
{
    static final String SELF_KEY = key("5E");
    static final String PERSON_A = key("A1");
    static final String PERSON_B = key("B2");
    static final String PERSON_C = key("C3");
    static final String TOPIC = "91afa260d5159acd";
    static final int PUBLIC = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(3800L);

    private InMemoryOrma db;
    private Context context;
    private final App app = new App();
    /** The group toxcore knows, connected, with personA, personB and personC in it besides us. */
    private String group;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;
    /** The dates of the rows of captions the test wrote, each held until its file's offer (GroupCaptionHold). */
    private final List<Long> held = new ArrayList<>();

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        group = app.start(db, 0x3B, GROUPS.incrementAndGet(), GROUP_NUMBERS.incrementAndGet(), PUBLIC);
        start = System.currentTimeMillis() - 60_000L;
    }

    @After
    public void tearDown() throws Exception
    {
        quiet();
        for (final long at : held)
        {
            GroupCaptionHold.drop(group, at);
        }
        app.stop();
    }

    // ---- what Send makes ----

    /** "@personA see" under a photo: its row is the block that names personA, then its words, which the chat shows. */
    @Test(timeout = 30_000L)
    public void a_caption_naming_a_member_goes_with_the_block_of_that_member()
    {
        final String wire = MediaSendPreviewHelper.groupCaptionAtSend("@personA see", group, null, 1, false);
        assertEquals(block(PERSON_A, "personA") + "@personA see", wire);
        final List<GroupMessage> rows = captionRows(ourFile(start), wire, null);
        assertEquals(1, rows.size());
        assertEquals(wire, rows.get(0).text);
        assertEquals("@personA see", GroupMessageLayoutHelper.plainTextForMessage(context, rows.get(0)));
        assertEquals("words that name nobody go alone", "the sea",
                     MediaSendPreviewHelper.groupCaptionAtSend("the sea", group, null, 1, false));
    }

    /**
     * A caption longer than a message of the group, with no line break of its own: its first part is the block and its
     * first words, each part a message of the group, in General and in a topic, whose block opens every part before the
     * block of mentions; the preview weighs those rows. Cut as words alone, the line break after the block was the only
     * one: the block went alone.
     */
    @Test(timeout = 30_000L)
    public void a_long_caption_opens_its_first_part_with_the_block_and_its_first_words()
    {
        final String mentions = block(PERSON_A, "personA");
        final String wire = mentions + "@personA " + words(3000);
        int n = 0;
        for (final String topic : new String[]{null, TOPIC})
        {
            final String opens = ForumTopicRules.blockFor(topic);
            final List<GroupMessage> rows = captionRows(ourFile(start + 10_000L * n++), wire, topic);
            assertTrue(rows.size() + " rows", rows.size() > 1);
            assertTrue(rows.get(0).text, rows.get(0).text.startsWith(opens + mentions + "@personA salam salam"));
            final StringBuilder joined = new StringBuilder();
            for (final GroupMessage row : rows)
            {
                assertTrue(row.text, row.text.startsWith(opens));
                assertTrue(row.text, utf8(row.text) <= AirGroupModel.COMPOSE_LIMIT_BYTES);
                joined.append(joined.length() == 0 ? "" : " ").append(row.text.substring(opens.length()));
            }
            assertEquals("every word once, in its order", wire, joined.toString());
            assertEquals("the rows the preview weighs are those written", textsOf(rows),
                         utf8(MediaSendPreviewHelper.groupCaptionMessages(wire, topic)));
            assertEquals(rows.size(), MediaSendPreviewHelper.groupCaptionRows(wire, topic));
        }
    }

    /**
     * A caption whose rows its batch did not write goes at its file's offer as it is written then
     * (MediaSendPreviewHelper.sendGroupCaption with the time of its file): its first part, the block and its first
     * words.
     */
    @Test(timeout = 30_000L)
    public void a_caption_written_as_it_goes_opens_its_first_part_with_the_block_and_its_first_words()
    {
        final String mentions = block(PERSON_A, "personA");
        final String wire = mentions + "@personA " + words(2000);
        MediaSendPreviewHelper.sendGroupCaption(context, group, wire, ourFile(start).sent_timestamp, null);
        final List<String> texts = Tox.texts();
        assertTrue(texts.toString(), texts.size() > 1);
        assertTrue(texts.get(0), texts.get(0).startsWith(mentions + "@personA salam salam"));
        for (final String text : texts)
        {
            assertTrue(text, utf8(text) <= AirGroupModel.COMPOSE_LIMIT_BYTES);
        }
    }

    /**
     * A block that would leave its first part no room for words stays out (AirGroupModel.headFits): the handles still
     * name the members as words. The block of nineteen members with handles of five letters takes 1362 bytes with its
     * line break: under the 1372 of a part in General, over the 1348 of a part in a topic; one of twenty takes 1433.
     */
    @Test(timeout = 30_000L)
    public void a_block_that_would_leave_the_first_part_no_room_stays_out()
    {
        final StringBuilder nineteen = new StringBuilder();
        for (int i = 0; i < 20; i++)
        {
            final String handle = "memb" + (char) ('a' + i);
            Tox.member(10L + i, key(String.format(Locale.ROOT, "%02X", 0x40 + i)), handle);
            if (i < 19)
            {
                nineteen.append('@').append(handle).append(' ');
            }
        }
        final String words19 = nineteen.toString().trim();
        final String words20 = words19 + " @membt";
        final String wire19 = MediaSendPreviewHelper.groupCaptionAtSend(words19, group, null, 1, false);
        assertTrue("the block of nineteen opens it in General", wire19.endsWith("][KQ/m]\n" + words19));
        assertEquals(1362, utf8(wire19) - utf8(words19));
        assertEquals("in a topic it would leave no room", words19,
                     MediaSendPreviewHelper.groupCaptionAtSend(words19, group, TOPIC, 1, false));
        assertEquals("the block of twenty leaves no room in General", words20,
                     MediaSendPreviewHelper.groupCaptionAtSend(words20, group, null, 1, false));
        assertEquals(words20, MediaSendPreviewHelper.groupCaptionAtSend(words20, group, TOPIC, 1, false));
    }

    /**
     * The caption of an album is one message of 1334 bytes at most (DESIGN-media-albums.md 6): a block that would make
     * it more stays out, though the words of a photo, or of photos sent each on its own, take it. The caption an album
     * keeps for its wake is the one Send made, its block too (MediaAlbumSend.captionOf).
     */
    @Test(timeout = 30_000L)
    public void the_caption_of_an_album_stays_one_message_and_is_kept_with_its_block()
    {
        final String mentions = block(PERSON_A, "personA");
        final String full = fill("@personA ", MediaAlbum.CAPTION_MAX_BYTES);
        assertEquals(MediaAlbum.CAPTION_MAX_BYTES, utf8(full));
        assertEquals("an album of three", full, MediaSendPreviewHelper.groupCaptionAtSend(full, group, null, 3, true));
        assertEquals("one photo", mentions + full,
                     MediaSendPreviewHelper.groupCaptionAtSend(full, group, null, 1, true));
        assertEquals("three photos each on its own", mentions + full,
                     MediaSendPreviewHelper.groupCaptionAtSend(full, group, null, 3, false));
        final String words = "@personA the sea";
        final String wire = MediaSendPreviewHelper.groupCaptionAtSend(words, group, null, 3, true);
        assertEquals(mentions + words, wire);
        final MediaAlbum.Plan album = MediaAlbumSend.planForNames(Arrays.asList("1.jpg", "2.jpg", "3.jpg"),
                                                                  Arrays.asList(false, false, false), wire);
        assertNotNull(album);
        assertEquals(wire, MediaAlbumSend.captionOf(album.albumId));
    }

    /**
     * A member renamed after Send, before the caption went: the caption goes at its file's offer with the block Send
     * made, as do rows written after the rename, and an album keeps it; made again as the caption goes, it would name
     * nobody.
     */
    @Test(timeout = 30_000L)
    public void a_member_renamed_after_send_is_the_one_its_block_names() throws Exception
    {
        final GroupWholeSendTest.Wire wire = new GroupWholeSendTest.Wire();
        GroupWholeSend.useForTest(wire, () -> false, null);
        final String mentions = block(PERSON_A, "personA");
        final String caption = MediaSendPreviewHelper.groupCaptionAtSend("@personA look", group, null, 1, false);
        final MediaAlbum.Plan album = MediaAlbumSend.planForNames(
                Arrays.asList("1.jpg", "2.jpg"), Arrays.asList(false, false),
                MediaSendPreviewHelper.groupCaptionAtSend("@personA look", group, null, 2, true));
        assertNotNull(album);
        final GroupMessage photo = ourFile(start);
        final List<Long> rows = MediaSendPreviewHelper.writeWaitingGroupCaption(group, caption, photo.sent_timestamp,
                                                                                null);
        held.addAll(rows);

        Tox.member(3L, PERSON_A, "Zed");
        assertEquals("Send now names nobody", "@personA look",
                     MediaSendPreviewHelper.groupCaptionAtSend("@personA look", group, null, 1, false));
        waiting(photo, caption, rows);
        OutgoingAttachmentQueue.groupFileOffered(group, photo.msg_id_hash);
        assertEquals("it goes with the block Send made", Collections.singletonList(mentions + "@personA look (wakes)"),
                     wire.events);
        assertEquals("rows written after the rename", mentions + "@personA look",
                     captionRows(ourFile(start + 10_000L), caption, null).get(0).text);
        assertEquals("the album keeps it", mentions + "@personA look", MediaAlbumSend.captionOf(album.albumId));
    }

    /** A send to a person carries its words alone: Send makes the block only for a send to a group. */
    @Test
    public void a_send_to_a_person_carries_its_words_alone()
    {
        assertEquals("@personA look", MediaSendPreviewHelper.groupCaptionAtSend("@personA look", null, null, 1, false));
        final String media = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertInOrder(body(media, "staticvoidsendConfirmedMedia("),
                      "finalStringwords=(caption==null||caption.trim().isEmpty())?null:caption.trim();",
                      "finalList<Uri>sendable=OutgoingFileLimit.keepFitting(context,uris,TARGET_GROUP.equals(target));",
                      "finalStringcaptionText=TARGET_GROUP.equals(target)?groupCaptionAtSend(words,groupId,activityPeer"
                      + "?HelperFileReply.topicForGroupSend(groupId):topic,sendable.size(),grouped):words;",
                      "if(TARGET_GROUP.equals(target)){");
    }

    /**
     * Every file refused: the caption goes as a text with its block, cut as a text from the field is
     * (AirGroupModel.textMessages): the block and the first words in the first part.
     */
    @Test(timeout = 30_000L)
    public void a_caption_whose_files_were_all_refused_goes_as_a_text_with_its_block()
    {
        final GroupWholeSendTest.Wire wire = new GroupWholeSendTest.Wire();
        GroupWholeSend.useForTest(wire, () -> false, null);
        final String caption = MediaSendPreviewHelper.groupCaptionAtSend("@personA " + words(2000), group, null, 0,
                                                                         false);
        MediaSendPreviewHelper.sendGroupCaption(context, group, caption, 0L, null);
        final List<String> texts = new ArrayList<>();
        for (final String event : wire.events)
        {
            if (!event.startsWith("map "))
            {
                texts.add(event.replace(" (wakes)", ""));
            }
        }
        assertTrue(wire.events.toString(), texts.size() > 1);
        assertTrue(texts.get(0), texts.get(0).startsWith(block(PERSON_A, "personA") + "@personA salam salam"));
        for (final String text : texts)
        {
            assertTrue(text, utf8(text) <= AirGroupModel.COMPOSE_LIMIT_BYTES);
        }
    }

    /**
     * An edit of the first row of our caption in place keeps the block Send made: what it saves and sends is the block
     * and the new words, weighed with the block (HelperMessageEdit).
     */
    @Test
    public void an_edit_of_a_caption_keeps_its_block()
    {
        final String mentions = block(PERSON_A, "personA");
        final GroupMessage row = new GroupMessage();
        row.text = mentions + "@personA see";
        assertEquals(mentions + "@personA the sea", HelperMessageEdit.editedGroupText(row, "@personA the sea"));
        final String room = fill("a", AirGroupModel.COMPOSE_LIMIT_BYTES - utf8(mentions));
        assertFalse(HelperMessageEdit.isGroupCaptionInPlaceEditTooLong(mentions + room));
        assertTrue(HelperMessageEdit.isGroupCaptionInPlaceEditTooLong(mentions + room + "a"));
    }

    /**
     * A forward of our caption, the block Send made in it: only its words go, under its photo (as the chat shows them,
     * MediaAlbumUi.shownText) and picked alone, to a person, into another group and into Saved Messages; no key of a
     * member of this group goes with them.
     */
    @Test(timeout = 30_000L)
    public void a_forward_of_a_caption_takes_its_words_and_no_key_of_its_members()
    {
        final String words = "@personA @personB the sea";
        final GroupMessage caption = ownRow(GroupMentionHelper.MENTION_BLOCK_PREFIX + PERSON_A + ":personA;" + PERSON_B
                                            + ":personB" + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n" + words,
                                            start);
        assertEquals("under its photo", words, MediaAlbumUi.shownText(context, caption));

        final AirForwardSend.Source source = AirForwardSend.sourceOf(context, true,
                                                                     Collections.singletonList(caption.id));
        assertEquals(1, source.picks.size());
        final AirForwardSend.Ready ready = AirForwardSend.readyOf(context, source.picks.get(0), true);
        assertFalse(ready.gone);
        final List<AirForwardTargets.Chat> chosen = Arrays.asList(
                new AirForwardTargets.Chat(AirRepository.FRIEND_PREFIX + key("D4"), AirForwardTargets.Kind.PERSON,
                                           "Friend", false, -1, 3L, "", AirForwardTargets.Gone.NONE, null),
                new AirForwardTargets.Chat(AirRepository.GROUP_PREFIX + key("E7").toLowerCase(Locale.ROOT),
                                           AirForwardTargets.Kind.GROUP, "Lessons", false, -1, 2L, "",
                                           AirForwardTargets.Gone.NONE, null),
                new AirForwardTargets.Chat(AirRepository.SAVED_ID, AirForwardTargets.Kind.SAVED, "Saved Messages",
                                           false, -1, 1L, "", AirForwardTargets.Gone.NONE, null));
        final Map<String, AirForwardTargets.Chat> byId = new HashMap<>();
        for (final AirForwardTargets.Chat chat : chosen)
        {
            byId.put(chat.id, chat);
        }
        final List<String> handed = new ArrayList<>();
        AirForwardSend.each(AirForwardTargets.plan(chosen, Collections.singletonList(ready.fact()), null), byId,
                            Collections.singletonList(ready), "Failed", (chat, pieces) -> {
                    handed.add(chat.id + " " + pieces);
                    return new AirForwardTargets.Outcome(chat.id, chat.title, true, "");
                });
        assertEquals(handed.toString(), 3, handed.size());
        for (final String piece : handed)
        {
            assertTrue(piece, piece.contains(words));
            assertFalse(piece, piece.contains(GroupMentionHelper.MENTION_BLOCK_PREFIX));
            assertFalse(piece, piece.contains(PERSON_A));
            assertFalse(piece, piece.contains(PERSON_B));
        }
    }

    // ---- the app (wiring) ----

    /**
     * Every place a caption to a group is cut cuts it with its block of mentions as its head (captionParts), as
     * textParts cuts a text: the block opens the first part with the first words.
     */
    @Test
    public void every_cut_of_a_caption_keeps_its_block_with_its_first_words()
    {
        final String media = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertTrue(body(media, "privatestaticList<int[]>captionParts(").contains(
                "returnAirGroupModel.textParts(trimmed,GroupMentionHelper.parse(trimmed).bodyText,topic);"));
        assertTrue(body(media, "staticvoidsendGroupCaption(finalContextcontext,finalStringgroupId,finalStringcaption,"
                               + "finallongfileSentTimestamp").contains(
                "finalList<int[]>parts=captionParts(trimmed,topic);"));
        assertTrue(body(media, "staticintgroupCaptionRows(").contains("returncaptionParts(trimmed,topic).size();"));
        assertTrue(body(media, "staticList<byte[]>groupCaptionMessages(").contains(
                "for(finalint[]part:captionParts(trimmed,topic))"));
        assertTrue(body(media, "staticList<Long>writeWaitingGroupCaption(").contains(
                "finalList<int[]>parts=captionParts(trimmed,topic);"));
        assertFalse(media.contains("AirGroupModel.textParts(trimmed,trimmed,"));
    }

    /**
     * The caption of a send to a group lists the members after "@" as the field of the chat does, above the row of the
     * caption, the group read off the main thread (its members online, and those who may be named while the list is
     * hidden from us), and the list goes with the screen. A send to a person lists nobody.
     */
    @Test
    public void the_caption_of_a_send_to_a_group_lists_its_members_after_at() throws Exception
    {
        final String preview = bare(read(JAVA + "MediaSendPreviewActivity.java"));
        assertInOrder(preview,
                      "captionField.setFilters(newandroid.text.InputFilter[]{newKhandaqEmojiShown.FieldFilter()});",
                      "bindCaptionMentions();");
        assertInOrder(body(preview, "privatevoidbindCaptionMentions()"),
                      "finalStringgroup=getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_GROUP_ID);",
                      "if((group==null)||!MediaSendPreviewHelper.TARGET_GROUP.equals(getIntent().getStringExtra("
                      + "MediaSendPreviewHelper.EXTRA_TARGET))){return;}",
                      "captionMentions=newGroupMentionInputController();",
                      "captionMentions.bind(this,captionField,findViewById(R.id.media_preview_caption_row),()->group);",
                      "newThread(()->{", "finalAirGroupPanel.Snapshotsnapshot=AirGroupPanel.read(group);",
                      "runOnUiThread(()->{", "captionMentions.showGroup(snapshot);",
                      "},\"caption-mentions\").start();");
        assertInOrder(body(preview, "protectedvoidonPause()"), "super.onPause();",
                      "if(captionMentions!=null){captionMentions.dismiss();}");

        final Document screen = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                new ByteArrayInputStream(read("src/main/res/layout/activity_media_send_preview.xml")
                                                 .getBytes(StandardCharsets.UTF_8)));
        final Element row = byId(screen.getDocumentElement(), "media_preview_caption_row");
        assertNotNull("the row of the caption", row);
        assertEquals("LinearLayout", row.getTagName());
        assertNotNull("the field in it", byId(row, "media_preview_caption"));
        assertNotNull("and Send", byId(row, "media_preview_send"));
    }

    // ---- helpers ----

    /** The block of mentions that names the member {@code memberKey} by {@code handle}, with its line break. */
    static String block(final String memberKey, final String handle)
    {
        return GroupMentionHelper.MENTION_BLOCK_PREFIX + memberKey + ":" + handle
               + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n";
    }

    /** Words of about {@code bytes} bytes, with no line break: "salam" again and again. */
    static String words(final int bytes)
    {
        final StringBuilder out = new StringBuilder();
        while (out.length() < bytes)
        {
            out.append("salam ");
        }
        return out.toString().trim();
    }

    /** {@code head} and "a" after it, {@code bytes} bytes in all. */
    static String fill(final String head, final int bytes)
    {
        final StringBuilder out = new StringBuilder(head);
        while (out.length() < bytes)
        {
            out.append('a');
        }
        return out.toString();
    }

    static int utf8(final String text)
    {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    static List<String> utf8(final List<byte[]> messages)
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] message : messages)
        {
            out.add(new String(message, StandardCharsets.UTF_8));
        }
        return out;
    }

    static List<String> textsOf(final List<GroupMessage> rows)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.text);
        }
        return out;
    }

    /** The element under {@code root} whose id is {@code id}, or null. */
    private static Element byId(final Element root, final String id)
    {
        final NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element element = (Element) all.item(i);
            if (("@+id/" + id).equals(element.getAttribute("android:id")))
            {
                return element;
            }
        }
        return null;
    }

    /** The rows of the caption {@code wire} of {@code file}, as its batch writes them to wait for the file's offer. */
    private List<GroupMessage> captionRows(final GroupMessage file, final String wire, final String topic)
    {
        final List<Long> at = MediaSendPreviewHelper.writeWaitingGroupCaption(group, wire, file.sent_timestamp, topic);
        held.addAll(at);
        assertFalse("its rows are written", at.isEmpty());
        return rowsAt(db, group, at);
    }

    /** Our rows of text in {@code group} dated {@code at}, in that order. */
    static List<GroupMessage> rowsAt(final InMemoryOrma db, final String group, final List<Long> at)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        for (final long ms : at)
        {
            GroupMessage found = null;
            for (final GroupMessage m : db.selectFromGroupMessage().toList())
            {
                if (group.equalsIgnoreCase(m.group_identifier) && (m.sent_timestamp == ms) && (m.direction == 1)
                    && (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value))
                {
                    assertTrue("one row at " + ms, found == null);
                    found = m;
                }
            }
            assertNotNull("a row at " + ms, found);
            rows.add(found);
        }
        return rows;
    }

    /**
     * The caption {@code words} of a batch whose last file is {@code file}, its rows {@code rows} written and held, as
     * stageGroupBatch registers it to go at the file's offer (OutgoingAttachmentQueue.GroupCaption).
     */
    @SuppressWarnings("unchecked")
    static void waiting(final GroupMessage file, final String words, final List<Long> rows) throws Exception
    {
        final Constructor<?> caption = Class.forName(OutgoingAttachmentQueue.class.getName() + "$GroupCaption")
                .getDeclaredConstructor(Context.class, String.class, String.class, String.class, List.class,
                                        Runnable.class);
        caption.setAccessible(true);
        final Method key = OutgoingAttachmentQueue.class.getDeclaredMethod("captionKey", String.class, String.class);
        key.setAccessible(true);
        final Field captions = OutgoingAttachmentQueue.class.getDeclaredField("groupCaptions");
        captions.setAccessible(true);
        final Runnable released = () -> {
        };
        ((Map<String, Object>) captions.get(null)).put(
                (String) key.invoke(null, file.group_identifier, file.msg_id_hash),
                caption.newInstance(RuntimeEnvironment.getApplication(), file.group_identifier, file.msg_id_hash,
                                    words, new ArrayList<>(rows), released));
    }

    /** Until no pass of a queue runs on a thread of its own (HelperGroup's "grp-pending-flush-"), 20 s at most. */
    static void quiet() throws InterruptedException
    {
        final long until = System.currentTimeMillis() + 20_000L;
        while (true)
        {
            boolean running = false;
            for (final Thread t : Thread.getAllStackTraces().keySet())
            {
                running |= t.isAlive() && t.getName().startsWith("grp-pending-flush-")
                           && !t.getName().equals("grp-pending-flush-delay");
            }
            if (!running)
            {
                return;
            }
            assertTrue("a pass of the queue still runs after 20 s", System.currentTimeMillis() < until);
            Thread.sleep(10L);
        }
    }

    /** The row of our file in the group, as a send writes it, ours to send still. */
    private GroupMessage ourFile(final long sentTimestamp)
    {
        return App.ourFile(db, group, String.format(Locale.ROOT, "%064X", 0xD80000L + FILES.incrementAndGet()),
                           sentTimestamp);
    }

    /** Our row of text in the group as it went, dated {@code sentTimestamp}. */
    private GroupMessage ownRow(final String text, final long sentTimestamp)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = SELF_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = text;
        m.message_id_tox = "0A000021";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.id = db.insertIntoGroupMessage(m);
        assertTrue(m.id > 0L);
        return m;
    }

    static String key(final String hexByte)
    {
        final StringBuilder out = new StringBuilder(64);
        while (out.length() < 64)
        {
            out.append(hexByte);
        }
        return out.toString();
    }

    /**
     * What the tests change of the app, and give back: the database, our node online, the queue's settle, toxcore's
     * one group with personA, personB and personC in it, and the sender of texts (toxcore's, as the app has it).
     */
    static final class App
    {
        private int selfConnection;
        private boolean started;
        private java.util.concurrent.Executor writer;
        private GroupResendSettle settle;
        private java.util.function.LongSupplier clock;
        private java.util.function.BiConsumer<String, Long> look;

        /** Starts it all; the group's id. */
        String start(final InMemoryOrma db, final int fill, final int n, final long groupNumber, final int privacy)
        {
            TrifaToxService.orma = db;
            writer = OwnSentLedger.writer;
            OwnSentLedger.writer = Runnable::run;
            OwnSentLedger.forgetRead();
            // Our own node online, directly, all along (HelperGroup.own_node_group_wait_ms).
            selfConnection = TRIFAGlobals.global_self_connection_status;
            TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
            settle = HelperGroup.group_resend_settle;
            clock = HelperGroup.group_resend_clock;
            look = HelperGroup.group_resend_look;
            HelperGroup.group_resend_settle = new GroupResendSettle();
            HelperGroup.group_resend_clock = System::currentTimeMillis;
            HelperGroup.group_resend_look = (key, ms) -> {
            };
            started = TrifaToxService.is_tox_started;
            TrifaToxService.is_tox_started = true;
            // The test's thread is the main one to Robolectric; the senders of the app run off it.
            GroupWholeSend.useForTest(null, () -> false, null);

            final byte[] chatId = new byte[32];
            Arrays.fill(chatId, (byte) fill);
            chatId[31] = (byte) n;
            Tox.reset(chatId);
            Tox.AWAY.clear();
            Tox.join(groupNumber, SELF_KEY);
            Tox.member(3L, PERSON_A, "personA");
            Tox.member(4L, PERSON_B, "personB");
            Tox.member(5L, PERSON_C, "personC");
            Tox.role = AirGroupModel.ROLE_USER;
            Tox.connected = true;
            final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
            assertNotNull(group);
            HelperGroup.new_or_updated_group(Tox.group, "", group, privacy);
            return group;
        }

        /** The row of our file {@code msgIdHash} in {@code group}, a photo as a send writes it, ours to send still. */
        static GroupMessage ourFile(final InMemoryOrma db, final String group, final String msgIdHash,
                                    final long sentTimestamp)
        {
            final GroupMessage m = new GroupMessage();
            m.is_new = false;
            m.tox_group_peer_pubkey = SELF_KEY;
            m.direction = 1;
            m.TOX_MESSAGE_TYPE = 0;
            m.read = true;
            m.private_message = 0;
            m.group_identifier = group;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            m.sent_timestamp = sentTimestamp;
            m.rcvd_timestamp = sentTimestamp;
            m.text = "photo.jpg";
            m.file_name = "photo.jpg";
            m.msg_id_hash = msgIdHash;
            m.message_id_tox = "";
            m.was_synced = false;
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            m.id = db.insertIntoGroupMessage(m);
            assertTrue(m.id > 0L);
            return m;
        }

        void stop()
        {
            TrifaToxService.is_tox_started = started;
            GroupWholeSend.useForTest(null, null, null);
            TRIFAGlobals.global_self_connection_status = selfConnection;
            HelperGroup.group_resend_settle = settle;
            HelperGroup.group_resend_clock = clock;
            HelperGroup.group_resend_look = look;
            OwnSentLedger.forgetRead();
            OwnSentLedger.writer = writer;
            TrifaToxService.orma = null;
            Tox.role = AirGroupModel.ROLE_USER;
            Tox.connected = true;
            Tox.AWAY.clear();
            Tox.reset(new byte[32]);
        }
    }

    /**
     * toxcore as GroupObserverQueueTest.Tox has it, with the members of {@link #AWAY} listed and not connected (toxcore
     * lists a member a while after it went), and no contact of ours in toxcore now: each one is offline.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox extends GroupObserverQueueTest.Tox
    {
        /** The peer ids of the members away. */
        static final Set<Long> AWAY = ConcurrentHashMap.newKeySet();

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return AWAY.contains(peer_id) ? 0
                                          : GroupOwnOldTextsTest.Tox.tox_group_peer_get_connection_status(group_number,
                                                                                                          peer_id);
        }

        @Implementation
        protected static long tox_friend_by_public_key(final String friend_public_key_string)
        {
            return -1L;
        }
    }
}
