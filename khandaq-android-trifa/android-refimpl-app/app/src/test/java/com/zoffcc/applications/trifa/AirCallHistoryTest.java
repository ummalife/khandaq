package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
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
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The Calls tab (redesign v2, C07; the owner, 16.12.2026): its rows are the call entries the conversations keep, read
 * as the conversation reads them, and nothing else: who, which way, missed or not answered, the length, when.
 */
public class AirCallHistoryTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long NOW = 1_796_126_400_000L;
    private static final String[][] WORDS = {
            {"Missed call", "No answer", "Call, %1$s"},
            {"Пропущенный звонок", "Без ответа", "Звонок, %1$s"},
            {"مكالمة فائتة", "لم يتم الرد", "مكالمة، %1$s"},
            {"未接来电", "无人接听", "通话，%1$s"},
    };

    /** The English words, the app's digits as given. */
    private static final class English implements AirCallHistory.Words
    {
        private final Map<Integer, String> texts = new HashMap<>();
        private final char zero;

        English(final char zero)
        {
            this.zero = zero;
            texts.put(R.string.air_call_missed, "Missed call");
            texts.put(R.string.air_call_no_answer, "No answer");
            texts.put(R.string.air_call_incoming, "Incoming call");
            texts.put(R.string.air_call_outgoing, "Outgoing call");
            texts.put(R.string.air_call_entry_format, "Call, %1$s");
        }

        @Override
        public String text(final int id)
        {
            return texts.get(id);
        }

        @Override
        public String text(final int id, final String argument)
        {
            return texts.get(id).replace("%1$s", argument);
        }

        @Override
        public String digits(final String ascii)
        {
            return AirConversationModel.localDigits(ascii, zero);
        }
    }

    /** Every entry shown but those named, read with the four languages above. */
    private static final class Rows implements AirCallHistory.Source
    {
        final Set<Long> hidden = new HashSet<>();

        @Override
        public HelperCall.StoredCall stored(final Message m)
        {
            return HelperCall.readStoredCall(m.text, WORDS);
        }

        @Override
        public boolean shown(final Message m)
        {
            return !hidden.contains(m.id);
        }
    }

    private static Message entry(final long id, final String key, final String text, final int calledBy,
                                 final long whenMs)
    {
        final Message m = HelperCall.callEntry(key, text, false, whenMs);
        m.id = id;
        m.filetransfer_kind = calledBy;
        return m;
    }

    private static AirCallHistory.Entry one(final String text, final int calledBy)
    {
        final Message m = entry(1L, "A1", text, calledBy, NOW);
        return AirCallHistory.read(m, HelperCall.readStoredCall(m.text, WORDS));
    }

    /** The words, and the length after them where it stands apart. */
    private static String meta(final AirCallHistory.Entry e, final char zero)
    {
        final String length = AirCallHistory.metaLength(e, new English(zero));
        return AirCallHistory.metaWords(e, new English(zero)) + ((length == null) ? "" : " [" + length + "]");
    }

    private static String meta(final String text, final int calledBy)
    {
        return meta(one(text, calledBy), '0');
    }

    @Test
    public void an_answered_call_says_which_way_and_how_long()
    {
        assertEquals("Outgoing call [4:12]", meta("Call, 4:12", HelperCall.CALLED_BY_US));
        assertEquals("Incoming call [1:02:03]", meta("Звонок, 1:02:03", HelperCall.CALLED_BY_THEM));
        assertEquals(AirCallHistory.Glyph.OUTGOING, AirCallHistory.glyph(one("Call, 4:12", HelperCall.CALLED_BY_US)));
        assertEquals(AirCallHistory.Glyph.INCOMING,
                     AirCallHistory.glyph(one("Call, 4:12", HelperCall.CALLED_BY_THEM)));
        assertFalse(AirCallHistory.danger(one("Call, 4:12", HelperCall.CALLED_BY_THEM)));
    }

    @Test
    public void the_length_is_in_the_digits_of_the_app()
    {
        final String arabic = "\u0645\u0643\u0627\u0644\u0645\u0629\u060C \u0664:\u0661\u0662";
        assertEquals("Outgoing call [\u0664:\u0661\u0662]", meta(one(arabic, HelperCall.CALLED_BY_US), '\u0660'));
        // Who called not known: the words of the conversation hold the length, and nothing stands apart.
        assertEquals("Call, \u0664:\u0661\u0662", meta(one(arabic, 0), '\u0660'));
    }

    @Test
    public void talkback_hears_the_row_in_reading_order()
    {
        assertEquals("\u2068Amina\u2069, Incoming call, 4:12, 12:41",
                     AirCallHistory.spoken("Amina", "Incoming call", "4:12", "12:41", SpokenJoin.ENGLISH));
        assertEquals("Missed call, 12:41",
                     AirCallHistory.spoken(" ", "Missed call", null, "12:41", SpokenJoin.ENGLISH));
        assertEquals("\u2068Amina\u2069, No answer",
                     AirCallHistory.spoken("Amina", "No answer", "", null, SpokenJoin.ENGLISH));
    }

    @Test
    public void a_missed_call_is_said_in_words_and_marked_danger()
    {
        final AirCallHistory.Entry missed = one("Пропущенный звонок", HelperCall.CALLED_BY_THEM);
        assertEquals(AirCallHistory.Outcome.MISSED, missed.outcome);
        assertEquals("Missed call", meta(missed, '0'));
        assertEquals(AirCallHistory.Glyph.MISSED, AirCallHistory.glyph(missed));
        assertTrue(AirCallHistory.danger(missed));
        // Older builds kept no side: a missed call was theirs all the same.
        assertEquals(AirCallHistory.Direction.IN, one("Missed call", 0).direction);
    }

    @Test
    public void no_answer_there_is_ours()
    {
        final AirCallHistory.Entry none = one("无人接听", 0);
        assertEquals(AirCallHistory.Outcome.NO_ANSWER, none.outcome);
        assertEquals(AirCallHistory.Direction.OUT, none.direction);
        assertEquals("No answer", meta(none, '0'));
        assertEquals(AirCallHistory.Glyph.OUTGOING, AirCallHistory.glyph(none));
        assertFalse(AirCallHistory.danger(none));
    }

    @Test
    public void an_answered_call_of_an_older_build_does_not_guess_who_called()
    {
        final AirCallHistory.Entry old = one("Call, 4:12", 0);
        assertEquals(AirCallHistory.Direction.UNKNOWN, old.direction);
        assertEquals(AirCallHistory.Glyph.CALL, AirCallHistory.glyph(old));
        assertEquals("Call, 4:12", meta(old, '0'));
    }

    @Test
    public void other_words_are_shown_as_kept_on_the_side_the_conversation_puts_them()
    {
        final AirCallHistory.Entry before46 = one("Incoming video call", 0);
        assertEquals(AirCallHistory.Outcome.OTHER, before46.outcome);
        assertEquals(AirCallHistory.Direction.IN, before46.direction);
        assertEquals("Incoming video call", meta(before46, '0'));
        final AirCallHistory.Entry failed = one("Call failed", 0);
        assertEquals(AirCallHistory.Outcome.OTHER, failed.outcome);
        assertEquals(AirCallHistory.Direction.OUT, failed.direction);
        assertEquals("Call failed", meta(failed, '0'));
        assertEquals(AirCallHistory.Direction.OUT, one("Call failed", HelperCall.CALLED_BY_US).direction);
    }

    @Test
    public void the_side_is_the_one_the_conversation_gives_the_entry()
    {
        final String[] texts = {"Call, 4:12", "Missed call", "No answer", "Incoming voice call", "Call failed"};
        for (final String text : texts)
        {
            for (final int calledBy : new int[]{HelperCall.CALLED_BY_US, HelperCall.CALLED_BY_THEM})
            {
                final Message m = entry(1L, "A1", text, calledBy, NOW);
                final boolean out = one(text, calledBy).direction == AirCallHistory.Direction.OUT;
                assertEquals(text, HelperCall.weCalled(m), out);
            }
        }
        // Without a kept side the conversation reads the words in the app's languages; outside the app, the old ones.
        assertFalse(HelperCall.weCalled(entry(1L, "A1", "Incoming voice call", 0, NOW)));
        assertEquals(AirCallHistory.Direction.IN, one("Incoming voice call", 0).direction);
        assertNull(HelperCall.keptSide(entry(1L, "A1", "Call, 4:12", 0, NOW)));
    }

    @Test
    public void the_rows_are_the_shown_entries_of_people_newest_first()
    {
        final Rows rows = new Rows();
        final Message early = entry(1L, "A1", "Call, 0:47", HelperCall.CALLED_BY_US, NOW - 60_000L);
        final Message late = entry(2L, "B2", "Missed call", HelperCall.CALLED_BY_THEM, NOW);
        final Message sameTime = entry(3L, "A1", "No answer", HelperCall.CALLED_BY_US, NOW);
        final Message hidden = entry(4L, "C3", "Call, 1:00", HelperCall.CALLED_BY_US, NOW + 1L);
        rows.hidden.add(4L);
        final Message saved = entry(5L, FavoritesChatHelper.CHAT_ID, "Call, 1:00", HelperCall.CALLED_BY_US, NOW);
        final Message noPerson = entry(6L, "-1", "Call, 1:00", HelperCall.CALLED_BY_US, NOW);
        final Message blank = entry(7L, " ", "Call, 1:00", HelperCall.CALLED_BY_US, NOW);
        final Message message = new Message();
        message.id = 8L;
        message.tox_friendpubkey = "A1";
        message.direction = 1;
        message.message_id = 42L;
        message.resend_count = 0;
        message.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        message.sent_timestamp = NOW + 5L;
        message.text = "Call, 4:12";
        final List<Message> all = new ArrayList<>(Arrays.asList(early, late, sameTime, hidden, saved, noPerson,
                                                                blank, message, null));
        final List<AirCallHistory.Entry> shown = AirCallHistory.entries(all, rows);
        assertEquals(3, shown.size());
        assertEquals(3L, shown.get(0).rowId);
        assertEquals(2L, shown.get(1).rowId);
        assertEquals(1L, shown.get(2).rowId);
        assertEquals("B2", shown.get(1).personKey);
        assertEquals(NOW, shown.get(1).timeMs);
        assertTrue(AirCallHistory.entries(Collections.emptyList(), rows).isEmpty());
        assertTrue(AirCallHistory.entries(null, rows).isEmpty());
    }

    @Test
    public void a_day_ends_at_midnight_where_the_phone_is()
    {
        final TimeZone istanbul = TimeZone.getTimeZone("Europe/Istanbul");
        // 2026-12-01 20:30, 21:30 UTC: 23:30 on the 1st and 00:30 on the 2nd in Istanbul; then two on the 3rd.
        final long first = 1_796_157_000_000L;
        final List<AirCallHistory.Entry> entries = AirCallHistory.entries(Arrays.asList(
                entry(1L, "A1", "Call, 0:10", HelperCall.CALLED_BY_US, first),
                entry(2L, "A1", "Call, 0:10", HelperCall.CALLED_BY_US, first + 3_600_000L),
                entry(3L, "B2", "Missed call", HelperCall.CALLED_BY_THEM, first + 2 * 86_400_000L),
                entry(4L, "B2", "Missed call", HelperCall.CALLED_BY_THEM, first + 2 * 86_400_000L + 60_000L)),
                new Rows());
        final List<AirCallHistory.Day> days = AirCallHistory.byDay(entries, istanbul);
        assertEquals(3, days.size());
        assertEquals(Arrays.asList(4L, 3L), ids(days.get(0)));
        assertEquals(Collections.singletonList(2L), ids(days.get(1)));
        assertEquals(Collections.singletonList(1L), ids(days.get(2)));
        assertEquals(first + 2 * 86_400_000L + 60_000L, days.get(0).timeMs);
        // The same two in UTC are one day.
        assertEquals(2, AirCallHistory.byDay(entries, TimeZone.getTimeZone("UTC")).size());
        assertTrue(AirCallHistory.byDay(Collections.emptyList(), istanbul).isEmpty());
    }

    private static List<Long> ids(final AirCallHistory.Day day)
    {
        final List<Long> out = new ArrayList<>();
        for (final AirCallHistory.Entry e : day.entries)
        {
            out.add(e.rowId);
        }
        return out;
    }

    @Test
    public void the_tab_writes_nothing_and_stores_nothing_new() throws IOException
    {
        final String source = new String(Files.readAllBytes(new File(JAVA + "AirCallHistory.java").toPath()),
                                          StandardCharsets.UTF_8);
        for (final String write : new String[]{"orma.", "insert_into", "update_", "deleteFrom", "execute(",
                                               "SharedPreferences", "TrifaToxService", "filetransfer_kind"})
        {
            assertFalse(write, source.contains(write));
        }
    }

    @Test
    public void the_words_are_the_app_strings_shared_with_ios() throws IOException
    {
        final String english = new String(Files.readAllBytes(
                new File("src/main/res/values/strings_air_calls.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(english.contains("<string name=\"air_call_outgoing\">Outgoing call</string>"));
        assertTrue(english.contains("<string name=\"air_calls_empty\">No calls yet</string>"));
        assertEquals(R.string.air_calls_empty, AirCallHistory.emptyWords());
    }
}
