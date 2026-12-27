package com.zoffcc.applications.trifa;

import android.content.Context;
import android.provider.Settings;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-9, 10.12.2026): the time of a message and the rule of an edit (docs/MESSAGE-TIME-AND-EDITS.md) against
 * every case of tools/message-time-edit/time_edit_vectors.json, read from the repository: which clock the system's
 * setting gives (MessageClock), what a time of day written in English, Russian, Arabic and Chinese says on that clock,
 * and whether a text of ours may be edited and how (HelperMessageEdit.editWay).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MessageTimeEditVectorsTest
{
    private static final String VECTORS = "../../../tools/message-time-edit/time_edit_vectors.json";
    private static final Locale[] LANGUAGES = {Locale.forLanguageTag("en-US"), Locale.forLanguageTag("ru-RU"),
                                               Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("zh-CN")};

    private static JsonObject vectors;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @After
    public void systemClockAutomatic()
    {
        Settings.System.putString(context().getContentResolver(), Settings.System.TIME_12_24, null);
    }

    /**
     * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): every case of the one moment a message is dated by, on a
     * row kept as this phone keeps it (a text of a person without the trailer, a file and a call line keep when they
     * came as their sent time too; ours has no time it came): the moment of its bubble, of the row of the list of chats
     * whose last message it is, and of the head of a reply to it.
     */
    @Test
    public void every_shown_case_dates_the_bubble_the_row_and_the_head_alike()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("shown"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            final String name = c.get("name").getAsString();
            final boolean ours = f.get("ours").getAsBoolean();
            final long arrived = f.get("arrivedMs").isJsonNull() ? 0L : f.get("arrivedMs").getAsLong();
            final long sent = f.get("sentMs").isJsonNull() ? arrived : f.get("sentMs").getAsLong();
            final long shown = c.getAsJsonObject("expect").get("shownMs").getAsLong();
            if ("group".equals(f.get("chat").getAsString()))
            {
                final GroupMessage m = new GroupMessage();
                m.direction = ours ? 1 : 0;
                m.sent_timestamp = sent;
                m.rcvd_timestamp = arrived;
                m.was_synced = !f.get("sentMs").isJsonNull();
                if ("file".equals(f.get("kind").getAsString()))
                {
                    // KHANDAQ (GRP-24): a group's file is no row of the history: a member's is dated as the paths that
                    // make its row date it, by the time its packet says (GroupFileTimeTest reads it from the packet).
                    m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
                    m.was_synced = false;
                    if (!ours)
                    {
                        NgcGroupFileTransfer.dateTheirFile(m, f.get("sentMs").isJsonNull() ? 0L : sent, arrived);
                    }
                }
                assertEquals(name, shown, MessageClock.shownMs(m));
                assertEquals(name, shown, HelperGeneric.group_message_time_ms(m, ours));
                assertEquals(name, shown, AirRepository.shownMs(m));
                assertEquals(name, shown, HelperReply.replyDate(m));
            }
            else
            {
                final Message m = new Message();
                m.direction = ours ? 1 : 0;
                m.sent_timestamp = sent;
                m.rcvd_timestamp = arrived;
                assertEquals(name, shown, MessageClock.shownMs(m));
                assertEquals(name, HelperGeneric.short_time_format(shown),
                             HelperGeneric.format_chat_message_time(m, ours));
                assertEquals(name, shown, AirRepository.shownMs(m));
                // KHANDAQ (version 11, 2.4): the head of a reply to a person's text names it by the second it says.
                assertEquals(name, ours ? shown : sent, HelperReply.replyDate(m));
            }
            cases++;
        }
        assertEquals(16, cases);
    }

    /** KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): the window and the link are the contract's. */
    @Test
    public void the_window_and_the_link_of_a_text_of_a_person_are_the_contracts()
    {
        final JsonObject numbers = vectors.getAsJsonObject("place");
        assertEquals(numbers.get("windowMs").getAsLong(), DirectTextPlace.LIVE_WINDOW_MS);
        assertEquals(numbers.get("linkMs").getAsLong(), DirectTextPlace.LINK_STOOD_MS);
    }

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): every place case on a row stored as
     * receive_incoming_message stores a person's text, placed by DirectTextPlace with how long the link had stood and
     * where the message it quotes stands: where the log stands it, the moment of its bubble, of the row of the list and
     * of its first version in the history of an edit, and the time the head of a reply to it carries.
     */
    @Test
    public void every_place_case_stands_dates_and_names_a_text_of_a_person_alike()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("place"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            final JsonObject expect = c.getAsJsonObject("expect");
            final String name = c.get("name").getAsString();
            final long arrived = f.get("arrivedMs").getAsLong();
            final long sentSec = f.get("sentMs").isJsonNull() ? 0L : f.get("sentMs").getAsLong() / 1000L;
            final long link = f.get("linkMs").isJsonNull() ? -1L : f.get("linkMs").getAsLong();
            final long quoted = f.get("quotedMs").isJsonNull() ? 0L : f.get("quotedMs").getAsLong();
            final Message m = new Message();
            m.tox_friendpubkey = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0047";
            m.direction = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.rcvd_timestamp = arrived;
            m.sent_timestamp = (sentSec > 0L) ? sentSec * 1000L : arrived;
            new DirectTextPlace().place(m, sentSec, link, () -> quoted);
            final long shown = expect.get("shownMs").getAsLong();
            final boolean came = "came".equals(expect.get("stands").getAsString());
            assertEquals(name, came ? arrived : m.sent_timestamp, DirectTextPlace.placeMs(m));
            assertEquals(name, shown, MessageClock.shownMs(m));
            assertEquals(name, HelperGeneric.short_time_format(shown),
                         HelperGeneric.format_chat_message_time(m, false));
            assertEquals(name, shown, AirRepository.shownMs(m));
            assertEquals(name, shown, EditHistoryBook.firstMs(m));
            assertEquals(name, expect.get("headMs").getAsLong(), HelperReply.replyDate(m));
            cases++;
        }
        assertEquals(8, cases);
    }

    /**
     * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the row of a person, of a group and of Saved Messages says
     * the moment of the message it shows (AirRepository.shownMs), and keeps its place in the list by when that came (its
     * activity, the coordinator's D1): it said when the message came. Read in the code of AirRepository.
     */
    @Test
    public void the_row_of_a_chat_says_the_moment_of_its_last_message() throws Exception
    {
        final String repository = new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/AirRepository.java").toPath()), StandardCharsets.UTF_8);
        for (final String[] entry : new String[][]{{"private static AirModel.Entry friendEntry(", "private static AirModel.Reach friendReach("},
                                                   {"static AirModel.Entry groupEntry(", "private static AirModel.Entry conferenceEntry("},
                                                   {"private static AirModel.Entry savedEntry(", "// ---- message search"}})
        {
            final int start = repository.indexOf(entry[0]);
            final int end = repository.indexOf(entry[1], start + 1);
            assertTrue(entry[0], (start >= 0) && (end > start));
            final String body = repository.substring(start, end).replaceAll("\\s+", " ");
            assertTrue(entry[0], body.contains("format_chat_list_time(context, shownMs(last))"));
            assertFalse(entry[0], body.contains("format_chat_list_time(context, activity)"));
            assertTrue(entry[0], body.contains(" activity, "));
        }
    }

    @Test
    public void the_window_of_an_edit_is_the_contracts()
    {
        assertEquals(vectors.get("windowMs").getAsLong(), HelperMessageEdit.EDIT_WINDOW_MS);
    }

    @Test
    public void the_clock_is_the_systems_setting_else_its_regions_default()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("cycle"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            final String setting = f.get("setting").getAsString();
            // A region whose default is 12 hours (en-US) or 24 (ru-RU).
            RuntimeEnvironment.setQualifiers("h12".equals(f.get("regionDefault").getAsString()) ? "en-rUS" : "ru-rRU");
            Settings.System.putString(context().getContentResolver(), Settings.System.TIME_12_24,
                                      "auto".equals(setting) ? null : setting);
            assertEquals(c.get("name").getAsString(), c.get("expect").getAsString(),
                         MessageClock.twentyFourHours(context()) ? "h23" : "h12");
            cases++;
        }
        assertEquals(4, cases);
    }

    @Test
    public void a_time_of_day_says_its_hour_minute_and_half_of_the_day_never_its_seconds()
    {
        final TimeZone zone = TimeZone.getTimeZone("GMT+03:00");
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("clock"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            final JsonObject expect = c.getAsJsonObject("expect");
            final boolean twentyFour = "h23".equals(f.get("cycle").getAsString());
            final int hour = f.get("hour").getAsInt();
            final int minute = f.get("minute").getAsInt();
            for (final Locale language : LANGUAGES)
            {
                final String pattern = android.text.format.DateFormat.getBestDateTimePattern(
                        language, MessageClock.skeleton(twentyFour));
                final String words = MessageClock.format(pattern, at(hour, minute, f.get("second").getAsInt(), zone),
                                                         zone, language);
                final String where = name + " " + language + " \"" + words + "\" (" + pattern + ")";
                final List<Integer> numbers = numbers(words);
                assertEquals(where + ": the hour and the minute, no third number", 2, numbers.size());
                assertEquals(where, expect.get("hour").getAsInt(), (int) numbers.get(0));
                assertEquals(where, expect.get("minute").getAsInt(), (int) numbers.get(1));
                if (!twentyFour)
                {
                    // The same digits half a day apart read differently: the half of the day is written.
                    final String other = MessageClock.format(pattern, at((hour + 12) % 24, minute, 0, zone), zone,
                                                             language);
                    assertNotEquals(where, words, other);
                }
            }
            assertEquals(name, false, expect.get("seconds").getAsBoolean());
            cases++;
        }
        assertEquals(10, cases);
    }

    @Test
    public void every_edit_case_says_whether_and_how()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("edit"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject expect = c.getAsJsonObject("expect");
            final HelperMessageEdit.EditWay way = HelperMessageEdit.editWay(editFacts(c.getAsJsonObject("facts")));
            assertEquals(c.get("name").getAsString(), expect.get("editable").getAsBoolean(),
                         way != HelperMessageEdit.EditWay.NONE);
            assertEquals(c.get("name").getAsString(),
                         expect.get("how").isJsonNull() ? null : expect.get("how").getAsString(), how(way));
            cases++;
        }
        assertEquals(23, cases);
    }

    /** KHANDAQ (14.12.2026, inbox #154, version 3 of the rule): a forwarded text is never edited, every case of it. */
    @Test
    public void every_forward_case_is_never_edited()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("forward"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject facts = c.getAsJsonObject("facts");
            assertTrue(c.get("name").getAsString(), facts.get("forwarded").getAsBoolean());
            assertFalse(c.get("name").getAsString(), c.getAsJsonObject("expect").get("editable").getAsBoolean());
            assertEquals(c.get("name").getAsString(), HelperMessageEdit.EditWay.NONE,
                         HelperMessageEdit.editWay(editFacts(facts)));
            cases++;
        }
        assertEquals(5, cases);
    }

    /**
     * KHANDAQ (14.12.2026, inbox #154): a forwarded text is never edited, read off its words as the chat reads the line
     * "Forwarded from" over them (AirForward.of): a forward kept in Saved Messages, our text forwarded to a person,
     * delivered or never left, to a group; the In transit tray reads it alike. A text that only has the mark further on
     * is no forward and keeps its Edit.
     */
    @Test
    public void a_forwarded_text_is_never_edited()
    {
        final long now = System.currentTimeMillis();
        final String hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        final String line = AirForward.MARK + "Forwarded from Amina\n";

        final Message note = own(line + "Buy dates", "", false, -1L, now - 60_000L);
        note.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(note, now));
        final Message androidLine = own(AirForward.MARK + "Amina" + AirForward.DOT + "Lessons\nBuy dates", "", false,
                                        -1L, now - 60_000L);
        androidLine.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(androidLine, now));
        final Message delivered = own(line + "Salam", hash, true, 5L, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(delivered, now));
        final Message queued = own(line + "Salam", "", false, -1L, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(queued, now));
        assertTrue(HelperMessageEdit.isForwarded(HelperMessageEdit.directEditBody(queued.text)));

        final GroupMessage sent = ownGroup("0A0B0C0D", now - 60_000L);
        sent.sync_confirmations = 1;
        sent.text = line + "Salam all";
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWay(sent, now));
        final GroupMessage pending = ownGroup(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, now - 60_000L);
        pending.text = line + "Salam all";
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWay(pending, now));

        final Message markFurtherOn = own("See " + line + "Buy dates", "", false, -1L, now - 60_000L);
        markFurtherOn.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(HelperMessageEdit.EditWay.LOCAL, HelperMessageEdit.directEditWay(markFurtherOn, now));
        final Message lineAlone = own(line, "", false, -1L, now - 60_000L);
        lineAlone.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals("a header that no words follow is words", HelperMessageEdit.EditWay.LOCAL,
                     HelperMessageEdit.directEditWay(lineAlone, now));
    }

    /** The In transit tray offers no Edit of a forward either: it asks what the menu asks of its words. */
    @Test
    public void the_tray_offers_no_edit_of_a_forward() throws Exception
    {
        final String tray = new String(Files.readAllBytes(
                new File("src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java").toPath()),
                                       StandardCharsets.UTF_8).replaceAll("\\s+", "");
        // KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): by the menu's rule, which knows a forward
        // (TransitEditInFieldTest).
        assertTrue(tray.contains("finalbooleaneditable=markup!=null&&location==null"
                                 + "&&HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m,now));"));
    }

    /**
     * The facts of the rule as HelperMessageEdit reads them off a row: what the tray calls never left (no message id
     * and no hash), the receipt (read), the hash an edit names; a group's pending id and its message id.
     */
    @Test
    public void the_rows_of_the_database_give_the_facts_of_the_rule()
    {
        final long now = System.currentTimeMillis();
        final String hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

        final Message delivered = own("hello", hash, true, 5L, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.directEditWay(delivered, now));
        // Left, its receipt not come yet: no Edit (before: offered, and taken).
        final Message left = own("hello", hash, false, 5L, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(left, now));
        // Never left: in place, at any age.
        final Message queued = own("hello", "", false, -1L, now - 5L * 24 * 60 * 60 * 1000);
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE, HelperMessageEdit.directEditWay(queued, now));
        // Delivered to a client without msgV3: nothing names it.
        final Message plain = own("hello", "", true, 5L, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(plain, now));
        final Message old = own("hello", hash, true, 5L, now - HelperMessageEdit.EDIT_WINDOW_MS);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(old, now));
        final Message call = own("Missed call", "", true, -1L, now - 60_000L);
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(call, now));
        final Message theirs = own("hello", hash, true, 5L, now - 60_000L);
        theirs.direction = 0;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(theirs, now));
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(null, now));

        final GroupMessage pending = ownGroup(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX, now - 60_000L);
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE, HelperMessageEdit.groupEditWay(pending, now));
        final GroupMessage sent = ownGroup("0A0B0C0D", now - 60_000L);
        sent.sync_confirmations = 1;
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWay(sent, now));
        sent.private_message = 1;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWay(sent, now));

        // A note whose markup cannot be told from its words: no Edit, as the reference says (main, 10.12.2026).
        final Message note = own("[KQ|x]\u0000a\nb\u0007", "", false, -1L, now - 60_000L);
        note.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(note, now));
        final Message plainNote = own("a note", "", false, -1L, now - 400L * 24 * 60 * 60 * 1000);
        plainNote.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertEquals(HelperMessageEdit.EditWay.LOCAL, HelperMessageEdit.directEditWay(plainNote, now));

        // The menu and the Select bar offer Edit whenever the rule gives a way, in place too (X-9).
        assertTrue(HelperMessageEdit.menuOffersEdit(HelperMessageEdit.EditWay.PACKET));
        assertTrue(HelperMessageEdit.menuOffersEdit(HelperMessageEdit.EditWay.LOCAL));
        assertTrue(HelperMessageEdit.menuOffersEdit(HelperMessageEdit.EditWay.IN_PLACE));
        assertFalse(HelperMessageEdit.menuOffersEdit(HelperMessageEdit.EditWay.NONE));
    }

    // ---- the mapping ----

    private static Message own(final String text, final String hash, final boolean read, final long messageId,
                               final long sentAt)
    {
        final Message m = new Message();
        m.direction = 1;
        m.tox_friendpubkey = "A1B2";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.msg_idv3_hash = hash;
        m.read = read;
        m.message_id = messageId;
        m.sent_timestamp = sentAt;
        return m;
    }

    private static GroupMessage ownGroup(final String messageIdTox, final long sentAt)
    {
        final GroupMessage gm = new GroupMessage();
        gm.direction = 1;
        gm.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        gm.text = "hello group";
        gm.message_id_tox = messageIdTox;
        gm.sent_timestamp = sentAt;
        return gm;
    }

    /** What HelperMessageEdit.directEditFacts and groupEditFacts read of a row, from the facts of a case. */
    static HelperMessageEdit.EditFacts editFacts(final JsonObject f)
    {
        final String chat = f.get("chat").getAsString();
        final String kind = f.get("kind").getAsString();
        final String state = f.get("state").getAsString();
        final HelperMessageEdit.EditFacts facts = new HelperMessageEdit.EditFacts();
        facts.saved = "saved".equals(chat);
        facts.ours = f.has("ours") && f.get("ours").getAsBoolean();
        facts.text = "text".equals(kind) || "caption".equals(kind);
        facts.groupPrivate = f.has("groupPrivate") && f.get("groupPrivate").getAsBoolean();
        facts.wordsApart = !f.has("wordsApart") || f.get("wordsApart").getAsBoolean();
        facts.forwarded = f.has("forwarded") && f.get("forwarded").getAsBoolean();
        facts.chunked = f.has("chunked") && f.get("chunked").getAsBoolean();
        facts.queued = "queued".equals(state);
        facts.failed = "failed".equals(state);
        facts.reached = "group".equals(chat) ? "sent".equals(state) : ("delivered".equals(state) || "read".equals(state));
        // A text that went has the id an edit names (its msgV3 hash, a group's message id), with a receipt or not.
        facts.addressed = !facts.queued;
        facts.ageMs = f.get("ageMs").getAsLong();
        return facts;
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

    private static List<Integer> numbers(final String words)
    {
        final List<Integer> out = new ArrayList<>();
        int value = -1;
        for (int i = 0; i < words.length(); i++)
        {
            final int digit = Character.digit(words.charAt(i), 10);
            if (digit >= 0)
            {
                value = (value < 0) ? digit : value * 10 + digit;
            }
            else if (value >= 0)
            {
                out.add(value);
                value = -1;
            }
        }
        if (value >= 0)
        {
            out.add(value);
        }
        return out;
    }

    private static long at(final int hour, final int minute, final int second, final TimeZone zone)
    {
        final Calendar calendar = Calendar.getInstance(zone);
        calendar.clear();
        calendar.set(2026, Calendar.DECEMBER, 10, hour, minute, second);
        return calendar.getTimeInMillis();
    }

    private static Context context()
    {
        return ApplicationProvider.getApplicationContext();
    }
}
