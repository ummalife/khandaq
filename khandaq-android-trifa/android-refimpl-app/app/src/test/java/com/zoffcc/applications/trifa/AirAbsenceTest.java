package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #104): where "Unread messages" goes as a chat that was left is back (AirAbsence.lineOf),
 * against the cases the clients share, read from the repository (tools/absence/absence_vectors.json), never from a
 * copy; then what those do not say. What AirUnreadMark makes of it is in AirUnreadMarkTest.
 */
public class AirAbsenceTest
{
    private static final String VECTORS = "../../../tools/absence/absence_vectors.json";
    private static final long SECOND = 1_000L;
    private static final long HOUR = 3_600L * SECOND;
    /** When the chat was left: the rows 1 to 9 were in its log. */
    private static final long LEAVING = 1_700_000_000_000L;
    private static final long LAST_ROW = 9L;
    private static final long FIRST_TO_COME = 10L;
    private static final long BACK = LEAVING + HOUR;
    /** How long the phone had slept by the leaving. */
    private static final long SLEPT = 7L * HOUR;

    private static JsonObject doc;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
    }

    private static List<AirAbsence.Row> rowsOf(final JsonObject vector)
    {
        final List<AirAbsence.Row> shown = new ArrayList<>();
        for (final JsonElement e : vector.getAsJsonArray("shown"))
        {
            final JsonObject row = e.getAsJsonObject();
            shown.add(new AirAbsence.Row(row.get("arrival").getAsLong(), row.get("dateMs").getAsLong(),
                                         row.get("counts").getAsBoolean(), row.get("entry").getAsLong()));
        }
        return shown;
    }

    private static AirAbsence absenceOf(final JsonObject how)
    {
        final long lastRow = how.get("nextArrival").getAsLong() - 1L;
        final AirAbsence absence = new AirAbsence(lastRow, how.get("leftMs").getAsLong(), SLEPT,
                                                  how.get("atEnd").getAsBoolean());
        absence.back(how.get("backMs").getAsLong(), SLEPT, how.get("catchesUp").getAsBoolean());
        absence.touched = how.get("touched").getAsBoolean();
        return absence;
    }

    @Test
    public void the_times_are_those_of_the_rule()
    {
        assertEquals(doc.get("slackMs").getAsLong(), AirAbsence.SLACK_MS);
        assertEquals(doc.get("catchUpMs").getAsLong(), AirAbsence.CATCH_UP_MS);
    }

    @Test
    public void every_case_of_the_clients()
    {
        assertTrue(doc.getAsJsonArray("cases").size() > 0);
        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            final JsonObject vector = e.getAsJsonObject();
            final String says = vector.get("letter").getAsString() + ": " + vector.get("says").getAsString();
            final AirAbsence absence = absenceOf(vector.getAsJsonObject("absence"));
            final long nowMs = vector.get("nowMs").getAsLong();
            final JsonObject expect = vector.getAsJsonObject("expect");

            final AirAbsence.Line line = AirAbsence.lineOf(rowsOf(vector), absence, nowMs);
            assertEquals(says, expect.get("count").getAsInt(), line.count);
            assertEquals(says, expect.get("entry").getAsLong(), line.entry);
            assertEquals(says, expect.get("moves").getAsBoolean(), line.moves);
            assertEquals(says, expect.get("goesOn").getAsBoolean(), absence.goesOn(nowMs));
        }
    }

    @Test
    public void vector_k_back_twice_with_nothing_between()
    {
        final List<AirAbsence.Row> shown = new ArrayList<>();
        for (long id = FIRST_TO_COME; id < FIRST_TO_COME + 3; id++)
        {
            shown.add(new AirAbsence.Row(id, LEAVING + id * SECOND, true, id));
        }
        final AirAbsence once = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        once.back(BACK, SLEPT, false);
        assertEquals(3, AirAbsence.lineOf(shown, once, BACK).count);

        final AirAbsence again = new AirAbsence(FIRST_TO_COME + 2, BACK + SECOND, SLEPT, true);
        again.back(BACK + 2 * SECOND, SLEPT, false);
        final AirAbsence.Line line = AirAbsence.lineOf(shown, again, BACK + 2 * SECOND);
        assertEquals(0, line.count);
        assertEquals(AirUnreadMark.NONE, line.entry);
        assertFalse(line.moves);
    }

    @Test
    public void vector_n_a_phone_that_slept_was_cut_off()
    {
        final AirAbsence slept = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        slept.back(BACK, SLEPT + AirAbsence.SLEPT_MS + 1, false);
        assertTrue(slept.goesOn(BACK + 29 * SECOND));

        final AirAbsence awake = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        awake.back(BACK, SLEPT + AirAbsence.SLEPT_MS, false);
        assertFalse(awake.goesOn(BACK + SECOND));
    }

    @Test
    public void a_chat_that_is_still_away_has_nothing_to_catch_up()
    {
        final AirAbsence away = new AirAbsence(LAST_ROW, LEAVING, SLEPT, true);
        assertFalse(away.isBack());
        assertFalse(away.goesOn(LEAVING + SECOND));
        away.back(BACK, SLEPT, true);
        assertTrue(away.isBack());
        assertTrue(away.goesOn(BACK + SECOND));
    }
}
