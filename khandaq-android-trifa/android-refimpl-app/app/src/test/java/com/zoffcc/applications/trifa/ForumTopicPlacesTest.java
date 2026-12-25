package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): where a row of a group stands as it is stored
 * (ForumTopicPlaces), over rows of a group kept here: a file by its id; the caption of an album, of a photo and the
 * line of a forwarded file where their file stands, as the chat draws them together; an event in its topic; a reply
 * where the message it quotes stands, when that message is here, as the quote over the reply finds it among the rows
 * of the while of its head (a picture by the words of its caption), and as a text when that message is private or of
 * an author nobody confirmed; a text by its block. A private message and a line of this device stand in no topic, and
 * a place is put once: a file that comes after its caption moves nothing. The ids are those of
 * tools/topics/topic_vectors.json ("where"); its family "placed" is ForumTopicPlacedVectorsTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicPlacesTest
{
    private static final String GROUP = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String OTHER_GROUP = "2102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    private static final String AMINA = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String OMAR = "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String LESSONS = "91afa260d5159acd";
    private static final String NEWS = "5e36ec6f20716a9c";
    private static final String QA = "1a8100766f942e6e";
    /** A photo of a topic: the tag of a file alone, "KQT", with the id of QA. */
    private static final String PHOTO_OF_QA = "4B5154011A8100766F942E6E4FF791C73C572F4EE05EBF1D3A884B8F6565851F";
    /** A photo of News, as the vectors' reply to a photo has it. */
    private static final String PHOTO_OF_NEWS = "4B5154015E36EC6F20716A9C682272DB95C8555BA72DCCC732A5F6523CDB664C";
    /** A file of General. */
    private static final String PHOTO_OF_GENERAL = "9ED0FAD6075B862626E1A57EC1BF74FA75802373B09389EAE6061E596F8F4811";
    /** An album of 3 in News, with its caption: the album tag, flags 05. */
    private static final String ALBUM = "4B51410140985C6A599A1F0B";
    private static final String ALBUM_TAIL = "00055E36EC6F20716A9C1713165FA0A30D82";
    /** The same album with no caption: flags 04. */
    private static final String ALBUM_TAIL_NO_CAPTION = "00045E36EC6F20716A9C1713165FA0A30D82";
    /** A file forwarded into Lessons, whose line follows it. */
    private static final String FORWARDED = "4B5146018F9BA8D7DB87B395000191AFA260D5159ACD4642A9E299050F3E4431";
    private static final long T = 1_700_000_000_000L;

    /** The rows of the group as the database keeps them; ForumTopicPlacedVectorsTest stores the vectors' rows so. */
    static final class Kept implements ForumTopicPlaces.Rows
    {
        final List<GroupMessage> rows = new ArrayList<>();
        int latest;
        int dated;

        /** Stores {@code m} as the app does: its place first, then its row. */
        GroupMessage store(final GroupMessage m)
        {
            ForumTopicPlaces.useForTest(this);
            ForumTopicPlaces.beforeInsert(m);
            m.id = rows.size() + 1;
            rows.add(m);
            return m;
        }

        /** A row stored before this version: it stands in General (rule 34), whatever it carries. */
        GroupMessage storedBefore(final GroupMessage m)
        {
            m.forum_topic = null;
            m.id = rows.size() + 1;
            rows.add(m);
            return m;
        }

        @Override
        public List<GroupMessage> latest(final String group, final int max)
        {
            latest++;
            final List<GroupMessage> out = new ArrayList<>();
            for (int i = rows.size() - 1; (i >= 0) && (out.size() < max); i--)
            {
                if (rows.get(i).group_identifier.equals(group))
                {
                    out.add(rows.get(i));
                }
            }
            return out;
        }

        @Override
        public List<GroupMessage> dated(final String group, final long fromMs, final long toMs)
        {
            dated++;
            final List<GroupMessage> out = new ArrayList<>();
            for (final GroupMessage row : rows)
            {
                // As sorm's Between: both ends left out.
                final boolean sent = (row.sent_timestamp > fromMs) && (row.sent_timestamp < toMs);
                final boolean came = (row.rcvd_timestamp > fromMs) && (row.rcvd_timestamp < toMs);
                if (row.group_identifier.equals(group) && (sent || came))
                {
                    out.add(row);
                }
            }
            return out;
        }
    }

    private Context before;

    @Before
    public void setUp()
    {
        ForumTopicPlaces.everythingGone();
        before = MainActivity.context_s;
        final Context app = RuntimeEnvironment.getApplication();
        final Resources named = new Resources(app.getAssets(), app.getResources().getDisplayMetrics(),
                                              app.getResources().getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return "#" + id;
            }
        };
        MainActivity.context_s = new ContextWrapper(app)
        {
            @Override
            public Resources getResources()
            {
                return named;
            }
        };
    }

    @After
    public void tearDown()
    {
        ForumTopicPlaces.useForTest(null);
        ForumTopicPlaces.everythingGone();
        MainActivity.context_s = before;
    }

    private static GroupMessage text(final String author, final long ms, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = ms;
        m.rcvd_timestamp = ms;
        m.text = text;
        return m;
    }

    private static GroupMessage file(final String author, final long ms, final String id, final String name)
    {
        final GroupMessage m = text(author, ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = id;
        m.file_name = name;
        return m;
    }

    private static String in(final String topic, final String words)
    {
        return "[KQ|t|" + topic + "]\n" + words;
    }

    /** A reply to the words {@code quoted} of {@code author} dated {@code quotedMs}, as the clients write one. */
    private static String reply(final String author, final long quotedMs, final String quoted, final String words)
    {
        final MessageReplyHelper.ReplyMeta head = new MessageReplyHelper.ReplyMeta();
        head.localMessageId = 9_000L;
        head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(author);
        head.sortTimestampMs = quotedMs;
        head.senderName = "Omar";
        head.previewText = quoted;
        return MessageReplyHelper.encode(head, words);
    }

    @Test
    public void a_file_stands_in_the_topic_of_its_id()
    {
        final Kept kept = new Kept();
        assertEquals(QA, kept.store(file(AMINA, T, PHOTO_OF_QA, "sea.jpg")).forum_topic);
        assertEquals(NEWS, kept.store(file(AMINA, T, ALBUM + "0003" + ALBUM_TAIL, "1.jpg")).forum_topic);
        assertNull(kept.store(file(AMINA, T, PHOTO_OF_GENERAL, "sea.jpg")).forum_topic);
        final GroupMessage secret = file(AMINA, T, PHOTO_OF_QA, "sea.jpg");
        secret.private_message = 1;
        assertNull(kept.store(secret).forum_topic);
        // A file is never a caption: nothing else is read for it.
        assertEquals(0, kept.latest);
    }

    @Test
    public void a_text_stands_by_its_block_an_event_in_its_topic_and_a_private_one_in_none()
    {
        final Kept kept = new Kept();
        assertEquals(LESSONS, kept.store(text(AMINA, T, in(LESSONS, "Hello"))).forum_topic);
        assertNull(kept.store(text(AMINA, T + 10_000L, "Hello")).forum_topic);
        assertNull(kept.store(text(AMINA, T + 20_000L, "[KQ|t|91AFA260D5159ACD]\nHello")).forum_topic);
        assertEquals(NEWS, kept.store(text(AMINA, T + 30_000L,
                                           "[KQ|tc|5e36ec6f20716a9c|close|1798106400||]\nTopic closed: «News»"))
                .forum_topic);
        assertEquals(LESSONS, kept.store(text(AMINA, T + 40_000L, in(LESSONS,
                                                                       "[KQ|tc|5e36ec6f20716a9c|close|1798106400||]"
                                                                       + "\nTopic closed: «News»"))).forum_topic);
        final GroupMessage secret = text(AMINA, T + 50_000L, in(LESSONS, "Hello"));
        secret.private_message = 1;
        assertNull(kept.store(secret).forum_topic);
        final GroupMessage line = text(TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, T + 60_000L, in(LESSONS, "x"));
        assertNull(kept.store(line).forum_topic);
    }

    @Test
    public void the_caption_of_an_album_stands_where_the_album_stands()
    {
        final Kept kept = new Kept();
        for (int index = 0; index < 3; index++)
        {
            assertEquals(NEWS, kept.store(file(AMINA, T + index * 100L, ALBUM + "0" + index + "03" + ALBUM_TAIL,
                                               index + ".jpg")).forum_topic);
        }
        kept.store(text(OMAR, T + 400L, in(QA, "Nice")));
        // The vectors' caption-of-an-album: its block says Lessons, its album News.
        assertEquals(NEWS, kept.store(text(AMINA, T + 1_500L, in(LESSONS, "The sea at dawn"))).forum_topic);
        // A text after the caption is a text.
        assertEquals(LESSONS, kept.store(text(AMINA, T + 1_600L, in(LESSONS, "And at noon"))).forum_topic);
    }

    @Test
    public void a_text_long_after_the_album_or_of_another_member_is_no_caption()
    {
        final Kept kept = new Kept();
        for (int index = 0; index < 3; index++)
        {
            kept.store(file(AMINA, T + index * 100L, ALBUM + "0" + index + "03" + ALBUM_TAIL, index + ".jpg"));
        }
        assertEquals(LESSONS, kept.store(text(OMAR, T + 1_000L, in(LESSONS, "Nice"))).forum_topic);
        assertEquals(LESSONS, kept.store(text(AMINA, T + 200L + 5_001L, in(LESSONS, "Late"))).forum_topic);
    }

    @Test
    public void the_caption_of_a_photo_stands_where_the_photo_stands()
    {
        final Kept kept = new Kept();
        kept.store(file(AMINA, T, PHOTO_OF_QA, "sea.jpg"));
        // As an older client writes it: no block.
        assertEquals(QA, kept.store(text(AMINA, T + 2_000L, "The sea at dawn")).forum_topic);

        final Kept general = new Kept();
        general.store(file(AMINA, T, PHOTO_OF_GENERAL, "sea.jpg"));
        assertNull(general.store(text(AMINA, T + 2_000L, in(LESSONS, "The sea at dawn"))).forum_topic);
    }

    @Test
    public void a_text_after_a_document_after_a_photo_of_another_member_or_after_another_row_is_no_caption()
    {
        final Kept document = new Kept();
        document.store(file(AMINA, T, PHOTO_OF_QA, "notes.pdf"));
        assertNull(document.store(text(AMINA, T + 1_000L, "Read this")).forum_topic);

        final Kept others = new Kept();
        others.store(file(OMAR, T, PHOTO_OF_QA, "sea.jpg"));
        assertNull(others.store(text(AMINA, T + 1_000L, "Nice")).forum_topic);

        final Kept between = new Kept();
        between.store(file(AMINA, T, PHOTO_OF_QA, "sea.jpg"));
        between.store(text(OMAR, T + 500L, "Hi"));
        assertNull(between.store(text(AMINA, T + 1_000L, "The sea at dawn")).forum_topic);
    }

    @Test
    public void the_line_of_a_forwarded_file_stands_where_the_file_stands()
    {
        final Kept kept = new Kept();
        assertEquals(LESSONS, kept.store(file(AMINA, T, FORWARDED, "sea.jpg")).forum_topic);
        assertEquals(LESSONS, kept.store(text(AMINA, T + 300L, in(NEWS, "\u21AA Omar"))).forum_topic);

        final Kept older = new Kept();
        older.store(file(AMINA, T, FORWARDED, "sea.jpg"));
        assertEquals(LESSONS, older.store(text(AMINA, T + 300L, "\u21AA Omar")).forum_topic);
    }

    /**
     * Rule 33, "where their file stands": a file of a topic stored before this version stands in General, whatever its
     * id names (rule 34), and so do its caption and its line that come after the change: with their file, as the chat
     * draws them, never in the topic of its id away from it. In a group with topics, so the latest rows are read.
     */
    @Test
    public void the_caption_and_the_line_of_a_file_stored_before_the_topics_stand_with_it_in_general()
    {
        ForumTopicPlaces.groupHasTopics(GROUP);
        final Kept photo = new Kept();
        photo.storedBefore(file(AMINA, T, PHOTO_OF_QA, "sea.jpg"));
        assertNull(photo.store(text(AMINA, T + 2_000L, "The sea at dawn")).forum_topic);
        assertEquals(1, photo.latest);

        final Kept forwarded = new Kept();
        forwarded.storedBefore(file(AMINA, T, FORWARDED, "sea.jpg"));
        assertNull(forwarded.store(text(AMINA, T + 300L, "\u21AA Omar")).forum_topic);

        final Kept album = new Kept();
        for (int index = 0; index < 3; index++)
        {
            album.storedBefore(file(AMINA, T + index * 100L, ALBUM + "0" + index + "03" + ALBUM_TAIL, index + ".jpg"));
        }
        assertNull(album.store(text(AMINA, T + 1_500L, in(LESSONS, "The sea at dawn"))).forum_topic);
        // A text after the caption is a text.
        assertEquals(LESSONS, album.store(text(AMINA, T + 1_600L, in(LESSONS, "And at noon"))).forum_topic);
    }

    @Test
    public void a_caption_that_comes_before_its_file_stays_where_it_was_put()
    {
        final Kept kept = new Kept();
        final GroupMessage caption = kept.store(text(AMINA, T + 2_000L, "The sea at dawn"));
        kept.store(file(AMINA, T, PHOTO_OF_QA, "sea.jpg"));
        assertNull(caption.forum_topic);
    }

    @Test
    public void a_reply_stands_where_the_message_it_quotes_stands_when_that_message_is_here()
    {
        final Kept kept = new Kept();
        final GroupMessage quoted = kept.store(text(OMAR, T, in(NEWS, "Where do we meet?")));
        assertEquals(NEWS, quoted.forum_topic);
        // An older client writes no block: the reply goes with its message.
        assertEquals(NEWS, kept.store(text(AMINA, T + 60_000L, reply(OMAR, T, "Where do we meet?", "Here")))
                .forum_topic);
        // A reply of a topic to a message of another one goes with its message too.
        assertEquals(NEWS, kept.store(text(AMINA, T + 70_000L, in(QA, reply(OMAR, T, "Where do we meet?",
                                                                               "Here")))).forum_topic);
        // Each reply looks once among the rows dated near its message; the text it quotes looks for none.
        assertEquals(2, kept.dated);
    }

    @Test
    public void a_reply_of_a_topic_to_a_message_of_general_stands_in_general()
    {
        final Kept kept = new Kept();
        kept.store(text(OMAR, T, "Where do we meet?"));
        assertNull(kept.store(text(AMINA, T + 60_000L, in(LESSONS, reply(OMAR, T, "Where do we meet?", "Here"))))
                           .forum_topic);
        assertEquals(1, kept.dated);
    }

    @Test
    public void a_reply_whose_message_is_not_here_stands_as_a_text()
    {
        final Kept kept = new Kept();
        assertEquals(LESSONS, kept.store(text(AMINA, T + 60_000L,
                                              in(LESSONS, reply(OMAR, T, "Where do we meet?", "Here")))).forum_topic);
        assertNull(kept.store(text(AMINA, T + 70_000L, reply(OMAR, T, "Where do we meet?", "Here"))).forum_topic);
        assertEquals(2, kept.dated);
    }

    @Test
    public void a_private_message_of_the_quoted_author_or_one_of_another_group_is_not_it()
    {
        final Kept kept = new Kept();
        kept.store(text(AMINA, T, in(NEWS, "Where do we meet?")));
        final GroupMessage secret = text(OMAR, T, in(NEWS, "Where do we meet?"));
        secret.private_message = 1;
        kept.store(secret);
        final GroupMessage elsewhere = text(OMAR, T, in(NEWS, "Where do we meet?"));
        elsewhere.group_identifier = OTHER_GROUP;
        kept.store(elsewhere);
        // The private words of the author the head names come before the same words of another member (tools/replies,
        // target) and are quoted to nobody: the reply stands as a text. Another group's rows are not looked among.
        assertEquals(QA, kept.store(text(AMINA, T + 60_000L, in(QA, reply(OMAR, T, "Where do we meet?", "Here"))))
                .forum_topic);
        assertNull(kept.store(text(AMINA, T + 70_000L, reply(OMAR, T, "Where do we meet?", "Here"))).forum_topic);
    }

    @Test
    public void a_reply_quotes_a_message_of_the_while_of_its_head_alone()
    {
        final Kept kept = new Kept();
        kept.store(text(OMAR, T + 1_000L, in(NEWS, "Anyone?")));
        // The quoted words 7 s after the time the head names: read with the captions of the while, never quoted.
        kept.store(text(AMINA, T + 7_000L, in(QA, "Where do we meet?")));
        assertEquals(NEWS, kept.store(text(AMINA, T + 60_000L, in(LESSONS, reply(OMAR, T, "Where do we meet?",
                                                                                   "Here")))).forum_topic);
    }

    @Test
    public void a_photo_says_the_words_of_its_caption_that_comes_after_the_while_of_the_head()
    {
        final Kept kept = new Kept();
        kept.store(text(OMAR, T - 1_000L, in(QA, "Anyone?")));
        kept.store(file(OMAR, T + 3_000L, PHOTO_OF_NEWS, "sea.jpg"));
        // Its caption 3 s after it, 6 s after the time the head names.
        assertEquals(NEWS, kept.store(text(OMAR, T + 6_000L, "The sea at dawn")).forum_topic);
        assertEquals(NEWS, kept.store(text(AMINA, T + 60_000L, in(LESSONS, reply(OMAR, T, "The sea at dawn",
                                                                                   "Lovely")))).forum_topic);
    }

    @Test
    public void words_stored_before_a_photo_are_no_caption_of_it_and_a_reply_to_them_quotes_the_words()
    {
        final Kept kept = new Kept();
        assertEquals(LESSONS, kept.store(text(OMAR, T + 500L, in(LESSONS, "The sea at dawn"))).forum_topic);
        // The photo came after the words, dated before them: the rows are in the order they were stored
        // (docs/DESIGN-group-topics.md 12.8 rule 33), so the words are no caption of it, and stay where they stood.
        assertEquals(NEWS, kept.store(file(OMAR, T, PHOTO_OF_NEWS, "sea.jpg")).forum_topic);
        assertEquals(LESSONS, kept.store(text(AMINA, T + 60_000L, in(QA, reply(OMAR, T, "The sea at dawn",
                                                                                "Lovely")))).forum_topic);
    }

    @Test
    public void an_item_of_an_album_says_the_words_of_the_caption_of_its_album()
    {
        final Kept kept = new Kept();
        kept.store(text(AMINA, T - 100L, in(QA, "The sea at dawn")));
        for (int index = 0; index < 3; index++)
        {
            kept.store(file(AMINA, T + index * 100L, ALBUM + "0" + index + "03" + ALBUM_TAIL, index + ".jpg"));
        }
        assertEquals(NEWS, kept.store(text(AMINA, T + 1_500L, in(LESSONS, "The sea at dawn"))).forum_topic);
        assertEquals(NEWS, kept.store(text(OMAR, T + 60_000L, in(LESSONS, reply(AMINA, T, "The sea at dawn",
                                                                                  "Lovely")))).forum_topic);
    }

    @Test
    public void an_item_of_an_album_without_a_caption_says_no_words()
    {
        final Kept kept = new Kept();
        for (int index = 0; index < 3; index++)
        {
            kept.store(file(AMINA, T + index * 100L, ALBUM + "0" + index + "03" + ALBUM_TAIL_NO_CAPTION,
                            index + ".jpg"));
        }
        // The album says it has no caption: the words after it are a text, and its last item does not say them.
        assertEquals(QA, kept.store(text(AMINA, T + 300L, in(QA, "The sea at dawn"))).forum_topic);
        assertEquals(QA, kept.store(text(OMAR, T + 60_000L, in(LESSONS, reply(AMINA, T + 200L, "The sea at dawn",
                                                                                "Lovely")))).forum_topic);
    }

    @Test
    public void without_its_rows_a_message_stands_by_itself()
    {
        final ForumTopicPlaces.Rows broken = new ForumTopicPlaces.Rows()
        {
            @Override
            public List<GroupMessage> latest(final String group, final int max)
            {
                throw new IllegalStateException("no database");
            }

            @Override
            public List<GroupMessage> dated(final String group, final long fromMs, final long toMs)
            {
                return Collections.emptyList();
            }
        };
        ForumTopicPlaces.useForTest(broken);
        final GroupMessage m = text(AMINA, T, in(LESSONS, "Hello"));
        ForumTopicPlaces.beforeInsert(m);
        assertEquals(LESSONS, m.forum_topic);
        ForumTopicPlaces.beforeInsert(null);
        // And the profile's database, when it is not open, gives no rows.
        ForumTopicPlaces.useForTest(null);
        final com.zoffcc.applications.sorm.OrmaDatabase open = TrifaToxService.orma;
        TrifaToxService.orma = null;
        try
        {
            assertTrue(ForumTopicPlaces.DATABASE.latest(GROUP, 3).isEmpty());
            assertTrue(ForumTopicPlaces.DATABASE.dated(GROUP, 0L, 1L).isEmpty());
            final GroupMessage alone = text(AMINA, T, in(NEWS, "Hello"));
            ForumTopicPlaces.beforeInsert(alone);
            assertEquals(NEWS, alone.forum_topic);
        }
        finally
        {
            TrifaToxService.orma = open;
        }
    }

    /**
     * The profile's database, here sorm's terms read in memory, gives the rows of the group sent or received near a
     * time, both ends left out, each once: the ones sent within first, then the ones only received within, each by its
     * time of sending; and a reply stored with it stands where the message it quotes stands.
     */
    @Test
    public void the_database_gives_the_rows_of_the_group_sent_or_received_near_a_time_each_once()
    {
        final com.zoffcc.applications.sorm.OrmaDatabase open = TrifaToxService.orma;
        final InMemoryOrma memory = new InMemoryOrma();
        TrifaToxService.orma = memory;
        ForumTopicPlaces.useForTest(null);
        try
        {
            // Sent and received: both within; long before, within; within, long after; at the ends; both within.
            final long[][] times = {{T, T}, {T - 60_000L, T + 1_000L}, {T + 2_000L, T + 90_000L},
                                    {T - 5_001L, T + 5_001L}, {T + 4_000L, T - 4_000L}};
            final List<Long> ids = new ArrayList<>();
            for (final long[] at : times)
            {
                final GroupMessage row = text(OMAR, at[0], "Where do we meet?");
                row.rcvd_timestamp = at[1];
                ids.add(memory.insertIntoGroupMessage(row));
            }
            final GroupMessage elsewhere = text(OMAR, T, "Where do we meet?");
            elsewhere.group_identifier = OTHER_GROUP;
            memory.insertIntoGroupMessage(elsewhere);
            final List<Long> dated = new ArrayList<>();
            for (final GroupMessage row : ForumTopicPlaces.DATABASE.dated(GROUP, T - 5_001L, T + 5_001L))
            {
                dated.add(row.id);
            }
            assertEquals(Arrays.asList(ids.get(0), ids.get(2), ids.get(4), ids.get(1)), dated);

            memory.insertIntoGroupMessage(text(OMAR, T + 600_000L, "Shall we go?"));
            final GroupMessage news = text(OMAR, T + 900_000L, in(NEWS, "And when?"));
            ForumTopicPlaces.beforeInsert(news);
            assertEquals(NEWS, news.forum_topic);
            memory.insertIntoGroupMessage(news);
            final GroupMessage toGeneral = text(AMINA, T + 960_000L, in(LESSONS, reply(OMAR, T + 600_000L,
                                                                                         "Shall we go?", "Yes")));
            ForumTopicPlaces.beforeInsert(toGeneral);
            assertNull(toGeneral.forum_topic);
            final GroupMessage toNews = text(AMINA, T + 970_000L, reply(OMAR, T + 900_000L, "And when?", "Soon"));
            ForumTopicPlaces.beforeInsert(toNews);
            assertEquals(NEWS, toNews.forum_topic);
        }
        finally
        {
            TrifaToxService.orma = open;
        }
    }

    /**
     * Task 48: a group this device knows no topics of pays nothing for them as its rows are stored. Its texts, its
     * replies and its captions stand in General with no row read, as every row of the group does: the message a reply
     * quotes and the file of a caption too. The same rows of a group known to have topics stand there as well, each
     * read for. A row that carries a topic of its own is placed as before, and from then on the group's rows are placed
     * by the rows they follow.
     */
    @Test
    public void a_group_without_topics_pays_nothing_for_them_as_its_rows_are_stored()
    {
        final Kept none = new Kept();
        none.store(text(OMAR, T, "Where do we meet?"));
        assertNull(none.store(file(AMINA, T + 1_000L, PHOTO_OF_GENERAL, "sea.jpg")).forum_topic);
        assertNull(none.store(text(AMINA, T + 2_000L, "The sea at dawn")).forum_topic);
        assertNull(none.store(text(AMINA, T + 60_000L, reply(OMAR, T, "Where do we meet?", "Here"))).forum_topic);
        assertNull(none.store(text(AMINA, T + 70_000L, reply(OMAR, T - 600_000L, "Gone", "Here"))).forum_topic);
        assertEquals(0, none.latest);
        assertEquals(0, none.dated);
        assertFalse(ForumTopicPlaces.knowsTopicsOf(GROUP));

        ForumTopicPlaces.groupHasTopics(GROUP);
        final Kept known = new Kept();
        known.store(text(OMAR, T, "Where do we meet?"));
        known.store(file(AMINA, T + 1_000L, PHOTO_OF_GENERAL, "sea.jpg"));
        assertNull(known.store(text(AMINA, T + 2_000L, "The sea at dawn")).forum_topic);
        assertNull(known.store(text(AMINA, T + 60_000L, reply(OMAR, T, "Where do we meet?", "Here"))).forum_topic);
        assertNull(known.store(text(AMINA, T + 70_000L, reply(OMAR, T - 600_000L, "Gone", "Here"))).forum_topic);
        assertEquals(4, known.latest);
        assertEquals(2, known.dated);

        ForumTopicPlaces.everythingGone();
        final Kept first = new Kept();
        assertEquals(LESSONS, first.store(text(OMAR, T, in(LESSONS, "Where do we meet?"))).forum_topic);
        assertEquals(1, first.latest);
        assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
        assertFalse(ForumTopicPlaces.knowsTopicsOf(OTHER_GROUP));
        assertEquals(LESSONS, first.store(text(AMINA, T + 60_000L, reply(OMAR, T, "Where do we meet?", "Here")))
                .forum_topic);
        assertEquals(1, first.dated);
    }

    /**
     * Task 48, as the cost of a text in a group is counted (each query of the profile's database, sorm's terms read in
     * memory): a text and a reply of a group without topics read nothing; of a group with topics, a text reads its
     * group's latest rows and a reply those and the rows sent and received near the time its head names.
     */
    @Test
    public void a_row_of_a_group_without_topics_reads_nothing_of_the_database_as_it_is_placed()
    {
        final com.zoffcc.applications.sorm.OrmaDatabase open = TrifaToxService.orma;
        final int[] reads = {0};
        final InMemoryOrma memory = new InMemoryOrma()
        {
            @Override
            public GroupMessage selectFromGroupMessage()
            {
                reads[0]++;
                return super.selectFromGroupMessage();
            }
        };
        TrifaToxService.orma = memory;
        ForumTopicPlaces.useForTest(null);
        try
        {
            memory.insertIntoGroupMessage(text(OMAR, T, "Where do we meet?"));
            final GroupMessage text = text(AMINA, T + 1_000L, "Hello");
            final GroupMessage reply = text(AMINA, T + 60_000L, reply(OMAR, T, "Where do we meet?", "Here"));
            ForumTopicPlaces.beforeInsert(text);
            ForumTopicPlaces.beforeInsert(reply);
            assertNull(text.forum_topic);
            assertNull(reply.forum_topic);
            assertEquals(0, reads[0]);

            ForumTopicPlaces.groupHasTopics(GROUP);
            ForumTopicPlaces.beforeInsert(text(AMINA, T + 2_000L, "Hello"));
            assertEquals(1, reads[0]);
            ForumTopicPlaces.beforeInsert(text(AMINA, T + 61_000L, reply(OMAR, T, "Where do we meet?", "Here")));
            assertEquals(4, reads[0]);
        }
        finally
        {
            TrifaToxService.orma = open;
        }
    }

    /**
     * Rule 42 (12.15): a row of a member hidden here puts no group into topics. In a group this device knows no topics
     * of it stands in General, its block or the id of its file read for nothing, as it will when the profile opens
     * again; in a group with topics it stands where it would, out of sight as every row of a member hidden here.
     */
    @Test
    public void a_row_of_a_member_hidden_here_puts_no_group_into_topics()
    {
        final String[] stored = {null};
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
        try
        {
            assertTrue(GroupHiddenMembers.setHidden(GROUP, AMINA, true));
            final Kept kept = new Kept();
            assertNull(kept.store(text(AMINA, T, in(LESSONS, "Hello"))).forum_topic);
            assertNull(kept.store(file(AMINA, T + 1_000L, PHOTO_OF_QA, "sea.jpg")).forum_topic);
            assertFalse(ForumTopicPlaces.knowsTopicsOf(GROUP));
            // A member shown here puts it into topics, as before; a hidden member's row stands where it would then.
            assertEquals(LESSONS, kept.store(text(OMAR, T + 2_000L, in(LESSONS, "Hello"))).forum_topic);
            assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
            assertEquals(LESSONS, kept.store(text(AMINA, T + 3_000L, in(LESSONS, "Hello"))).forum_topic);
            assertEquals(QA, kept.store(file(AMINA, T + 4_000L, PHOTO_OF_QA, "sea.jpg")).forum_topic);
        }
        finally
        {
            GroupHiddenMembers.useStoreForTest(null);
        }
    }

    /**
     * Rule 42 (12.15): an event of a member hidden here puts no group into topics either, whatever its author's role:
     * in a group this device knows no topics of it stands in General, out of sight, the topic it names read for
     * nothing, so that a text made as an event by anybody hidden here turns no group into one with topics; taken by
     * the role of its author (rule 9) it still opens or changes its topic. In a group with topics it stands in the
     * topic it names (rule 8).
     */
    @Test
    public void an_event_of_a_member_hidden_here_puts_no_group_into_topics()
    {
        final String[] stored = {null};
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
        try
        {
            assertTrue(GroupHiddenMembers.setHidden(GROUP, AMINA, true));
            final String closed = "[KQ|tc|5e36ec6f20716a9c|close|1798106400||]\nTopic closed: \u00abNews\u00bb";
            final Kept kept = new Kept();
            assertNull(kept.store(text(AMINA, T, closed)).forum_topic);
            assertFalse(ForumTopicPlaces.knowsTopicsOf(GROUP));
            // The same event of a member shown here stands in the topic it names, and puts the group into topics.
            assertEquals(NEWS, kept.store(text(OMAR, T + 1_000L, closed)).forum_topic);
            assertTrue(ForumTopicPlaces.knowsTopicsOf(GROUP));
            assertEquals(NEWS, kept.store(text(AMINA, T + 2_000L, closed)).forum_topic);
        }
        finally
        {
            GroupHiddenMembers.useStoreForTest(null);
        }
    }
}
