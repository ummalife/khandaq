package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): every case of
 * tools/push-rows/push_rows_vectors.json through the app's own code (PushRows), its database in memory: when a row is
 * cut, the time it stands at, the words a text takes a row by, and one person's chat through pushes, texts, deletes for
 * everyone, reads and sweeps, with the rows it shows and the anchor a read receipt may name after each step. A text
 * goes as receive_incoming_message takes it: a copy by its hash is passed over, then it takes a row (PushRows.take) and
 * goes in with what the person had of that row; a delete for everyone as handleIncomingFriendDelete takes it. The
 * cases are read from the file the reference writes, never copied here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PushRowsVectorsTest
{
    private static final String VECTORS = "../../../tools/push-rows/push_rows_vectors.json";
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;

    private static JsonObject vectors;

    private InMemoryOrma db;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors at " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void the_file_is_the_contracts_and_its_numbers_are_the_apps()
    {
        assertEquals("docs/PUSH_PREVIEWS.md", vectors.get("contract").getAsString());
        assertEquals(1, vectors.get("version").getAsInt());
        assertEquals(PushRows.CHARACTERS, vectors.get("characters").getAsInt());
        assertEquals(PushPreviewPayload.TEXT_CHARACTERS, vectors.get("characters").getAsInt());
        assertEquals(PushRows.CUT_BYTES, vectors.get("cutBytes").getAsInt());
        assertEquals(PushRows.STALE_MS, vectors.get("staleMs").getAsLong());
        assertEquals(PushRows.MARK_MS, vectors.get("markMs").getAsLong());
        assertEquals(PushRows.ORPHAN_MS, vectors.get("orphanMs").getAsLong());
        assertEquals(PushRows.MAX_KEPT, vectors.get("maxKept").getAsInt());
        assertTrue(vectors.getAsJsonArray("clients").toString().contains("android"));
    }

    @Test
    public void a_row_is_cut_as_the_cases_say()
    {
        final JsonArray cases = cases("cut");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            assertEquals(name(c), c.get("cut").getAsBoolean(),
                         PushRows.isCut(c.get("b").getAsString(), c.get("bytes").getAsInt()));
        }
    }

    @Test
    public void a_row_stands_at_the_time_the_cases_say()
    {
        final JsonArray cases = cases("time");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            final long ts = c.get("ts").getAsLong();
            final long came = c.get("came").getAsLong();
            assertEquals(name(c), c.get("time").getAsLong(), PushRows.rowTime(ts, came));
            assertEquals(name(c), c.get("stale").getAsBoolean(), PushRows.isStale(ts, came));
        }
    }

    @Test
    public void a_text_takes_a_row_by_the_words_the_cases_say()
    {
        final JsonArray cases = cases("words");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            assertEquals(name(c), c.get("takes").getAsBoolean(),
                         PushRows.takes(c.get("b").getAsString(), c.get("cut").getAsBoolean(), text(c, "text"),
                                        text(c, "shown")));
        }
    }

    @Test
    public void one_chat_goes_as_the_cases_say()
    {
        final JsonArray cases = cases("events");
        assertTrue(cases.size() > 0);
        int steps = 0;
        for (final JsonElement e : cases)
        {
            final JsonObject c = e.getAsJsonObject();
            db = new InMemoryOrma();
            TrifaToxService.orma = db;
            final String sender = c.get("sender").getAsString();
            int index = 0;
            for (final JsonElement s : c.getAsJsonArray("steps"))
            {
                final JsonObject step = s.getAsJsonObject();
                final String where = name(c) + ", step " + index + " (" + step.get("do").getAsString() + ")";
                final String got = run(sender, step);
                if (step.has("outcome"))
                {
                    assertEquals(where, step.get("outcome").getAsString(), got);
                }
                assertEquals(where, expectedRows(step), shownRows(sender));
                assertEquals(where, text(step, "anchor"), anchor(sender));
                index++;
                steps++;
            }
        }
        assertTrue("every step of every case ran", steps > cases.size());
    }

    // ---- one step ----

    private String run(final String sender, final JsonObject step)
    {
        final long at = step.has("at") ? step.get("at").getAsLong() : 0L;
        switch (step.get("do").getAsString())
        {
            case "push":
            {
                final String h = text(step, "h");
                final PushPreviewPayload p = PushPreviewPayload.text(text(step, "b"),
                                                                     h == null ? null : h.substring(2), "sailor",
                                                                     step.get("ts").getAsLong());
                return PushRows.put(sender, step.get("pid").getAsString(), p, step.get("bytes").getAsInt(), at)
                               .name().toLowerCase(Locale.ROOT);
            }
            case "text":
                return text(sender, text(step, "hash"), step.get("text").getAsString(), text(step, "shown"),
                            step.get("second").getAsLong(), at);
            case "own":
            {
                final Message m = row(sender, 1, step.get("text").getAsString(), text(step, "hash"),
                                      step.get("second").getAsLong() * 1000L, at, false);
                db.insertIntoMessage(m);
                return null;
            }
            case "delete":
                return delete(sender, step.get("hash").getAsString(), at);
            case "read":
                db.updateMessage().tox_friendpubkeyEq(sender).is_new(false).execute();
                return null;
            case "sweep":
                PushRows.sweep(at);
                return null;
            case "repeat":
                // The relay's silent repeat carries no preview: PushPreviewReceiver wakes Tox and puts nothing.
                return null;
            default:
                throw new AssertionError("a step this does not know: " + step);
        }
    }

    /** A text of theirs over Tox, as receive_incoming_message takes it (PushRowsWiringTest holds the order there). */
    private String text(final String sender, final String hash, final String words, final String shown,
                        final long second, final long at)
    {
        if (hash != null)
        {
            // A copy of a text that is here, theirs or ours by its hash: passed over, a receipt goes for it again.
            if (db.selectFromMessage().tox_friendpubkeyEq(sender).directionEq(0).msg_idv3_hashEq(hash)
                  .push_rowEq(PushRows.NONE).count() > 0
                || db.selectFromMessage().tox_friendpubkeyEq(sender).directionEq(1).msg_idv3_hashEq(hash).count() > 0)
            {
                return "copy";
            }
        }
        final Message m = row(sender, 0, words, hash, second * 1000L, at, true);
        final Message taken = PushRows.take(m, shown, at);
        if (taken != null)
        {
            m.is_new = m.is_new && taken.is_new;
        }
        db.insertIntoMessage(m);
        if (taken == null)
        {
            return "new";
        }
        return (hash != null) && hash.equalsIgnoreCase(taken.msg_idv3_hash) ? "hash" : "words";
    }

    /** A delete for everyone of theirs (187), as HelperMessageDelete.handleIncomingFriendDelete takes it. */
    private String delete(final String sender, final String hash, final long at)
    {
        final List<Message> found;
        synchronized (PushRows.LOCK)
        {
            PushRows.deleted(sender, hash, at);
            found = db.selectFromMessage().msg_idv3_hashEq(hash).tox_friendpubkeyEq(sender).directionEq(0)
                      .orderByIdDesc().toList();
        }
        if (found == null || found.isEmpty())
        {
            return "none";
        }
        db.deleteFromMessage().idEq(found.get(0).id).execute();
        return "gone";
    }

    private static Message row(final String sender, final int direction, final String words, final String hash,
                               final long sentMs, final long at, final boolean unread)
    {
        final Message m = new Message();
        m.tox_friendpubkey = sender;
        m.direction = direction;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TEXT;
        m.read = direction == 1;
        m.is_new = unread;
        m.message_id = direction == 1 ? 100L : -1L;
        m.text = words;
        m.sent_timestamp = sentMs;
        m.sent_timestamp_ms = 0;
        m.rcvd_timestamp = at;
        m.rcvd_timestamp_ms = 0;
        m.msg_version = 0;
        m.msg_idv3_hash = hash == null ? "" : hash;
        m.sent_push = 0;
        m.push_row = PushRows.NONE;
        return m;
    }

    // ---- what the chat shows ----

    private List<String> shownRows(final String sender)
    {
        final List<Message> rows = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if (sender.equalsIgnoreCase(m.tox_friendpubkey))
            {
                rows.add(m);
            }
        }
        Collections.sort(rows, (one, other) -> {
            final int byTime = Long.compare(one.sent_timestamp, other.sent_timestamp);
            if (byTime != 0)
            {
                return byTime;
            }
            final int byCame = Long.compare(one.rcvd_timestamp, other.rcvd_timestamp);
            return byCame != 0 ? byCame : Long.compare(one.id, other.id);
        });
        final List<String> out = new ArrayList<>();
        for (final Message m : rows)
        {
            final String who = PushRows.isPushRow(m) ? "push" : (m.direction == 1 ? "own" : "tox");
            final String hash = (m.msg_idv3_hash == null || m.msg_idv3_hash.isEmpty()) ? null : m.msg_idv3_hash;
            out.add(who + " | " + m.text + " | " + hash + " | unread " + m.is_new
                    + (PushRows.isPushRow(m) ? " | cut " + (m.push_row == PushRows.CUT) : ""));
        }
        return out;
    }

    private static List<String> expectedRows(final JsonObject step)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : step.getAsJsonArray("rows"))
        {
            final JsonObject r = e.getAsJsonObject();
            final String who = r.get("who").getAsString();
            final String hash = text(r, "hash");
            out.add(who + " | " + r.get("text").getAsString() + " | " + ((hash == null) || hash.isEmpty() ? null : hash)
                    + " | unread "
                    + r.get("unread").getAsBoolean() + ("push".equals(who) ? " | cut " + r.get("cut").getAsBoolean()
                                                                          : ""));
        }
        return out;
    }

    /** The anchor a read receipt of the chat names (HelperMessageSeen): a row from a push never is one. */
    private String anchor(final String sender)
    {
        final List<Message> rows = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if (sender.equalsIgnoreCase(m.tox_friendpubkey))
            {
                rows.add(m);
            }
        }
        final HelperMessageSeen.Candidate newest = HelperMessageSeen.newestCandidate(rows);
        return newest == null ? null : newest.idHex;
    }

    // ---- reading the file ----

    private static JsonArray cases(final String kind)
    {
        return vectors.getAsJsonObject("cases").getAsJsonArray(kind);
    }

    private static String name(final JsonObject c)
    {
        return c.get("name").getAsString();
    }

    private static String text(final JsonObject object, final String name)
    {
        final JsonElement value = object.get(name);
        return ((value == null) || value.isJsonNull()) ? null : value.getAsString();
    }
}
