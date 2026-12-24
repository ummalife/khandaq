package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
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
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34): where each row of a group stands as the rows are
 * stored one after another (ForumTopicPlaces.beforeInsert), against the family "placed" of
 * tools/topics/topic_vectors.json, read from the repository: the caption and the line of rows of the history through
 * one member, through two, kept without the member and proved; a reply to a row nobody confirmed, to a private one, to
 * one beside another message of its author, to a picture by the words of its caption and over the same words of
 * another member; the caption, the line and the reply that come after the update to a row stored before the topics;
 * words that came before a photo dated before them. Every row of every case is compared, and every row that stands
 * elsewhere is named, before the count of the cases.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForumTopicPlacedVectorsTest
{
    private static final String VECTORS = "../../../tools/topics/topic_vectors.json";
    private static final String GROUP = "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20";
    /** The authors ("A", "B") and the members who relayed rows of the history ("Z", "W"), by their keys here. */
    private static final String A = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String B = "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String Z = "4444444444444444444444444444444444444444444444444444444444444444";
    private static final String W = "5555555555555555555555555555555555555555555555555555555555555555";
    /** The start of a case: its rows are dated "ms" after it. */
    private static final long T = 1_700_000_000_000L;
    /** The id a head names its message by on the device of the replier: no row's here, as the reference's 0. */
    private static final long NO_ROW = 9_000L;
    /** The cases of the family: a case added to tools/topics/topic_vectors.json is counted here too. */
    private static final int CASES = 21;

    private static JsonArray placed;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        placed = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonArray("placed");
    }

    private Context before;

    /** The words come as the name of their resource: the unit tests run without the app's resources. */
    @Before
    public void setUp()
    {
        ForumTopicPlaces.forgetGroupsForTest();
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
        ForumTopicPlaces.forgetGroupsForTest();
        MainActivity.context_s = before;
    }

    @Test
    public void every_row_of_every_case_stands_where_the_reference_puts_it()
    {
        final List<String> elsewhere = new ArrayList<>();
        for (final JsonElement one : placed)
        {
            final JsonObject placedCase = one.getAsJsonObject();
            final String id = placedCase.get("id").getAsString();
            final JsonObject standsIn = placedCase.getAsJsonObject("expect").getAsJsonObject("standsIn");
            ForumTopicPlaces.forgetGroupsForTest();
            final ForumTopicPlacesTest.Kept kept = new ForumTopicPlacesTest.Kept();
            final JsonArray log = placedCase.getAsJsonArray("log");
            assertEquals(id + ": a place for each row", log.size(), standsIn.size());
            for (final JsonElement each : log)
            {
                final JsonObject row = each.getAsJsonObject();
                final GroupMessage m = rowOf(row);
                // Rule 34: a row stored before this device knew the topics, as the step 10264 leaves it.
                final GroupMessage stored = flag(row, "before") ? kept.storedBefore(m) : kept.store(m);
                final String number = row.get("row").getAsString();
                assertEquals(id + ": the rows are stored in their order", Long.parseLong(number), stored.id);
                final String want = standsIn.get(number).getAsString();
                final String got = standsIn(stored);
                if (!want.equals(got))
                {
                    elsewhere.add(id + " row " + number + ": expected " + want + ", stands in " + got);
                }
            }
        }
        assertTrue("rows that stand elsewhere (" + elsewhere.size() + "):\n" + String.join("\n", elsewhere),
                   elsewhere.isEmpty());
        // Last, so that the rows of a new case are named before its count.
        assertEquals("the cases of the family (a case added to topic_vectors.json is counted in CASES too)", CASES,
                     placed.size());
    }

    /** Where a stored row stands, as the vectors write it: a topic, "general" or "none" for a private message. */
    private static String standsIn(final GroupMessage m)
    {
        if (m.forum_topic != null)
        {
            return m.forum_topic;
        }
        return (m.private_message != 0) ? "none" : "general";
    }

    /** A row of a log as this device keeps it. */
    private static GroupMessage rowOf(final JsonObject row)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = keyOf(row.get("author").getAsString());
        m.direction = 0;
        m.sent_timestamp = T + row.get("ms").getAsLong();
        m.rcvd_timestamp = m.sent_timestamp;
        if ("photo".equals(row.get("kind").getAsString()))
        {
            final String name = "photo" + row.get("row").getAsString() + ".jpg";
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            m.msg_id_hash = row.get("fileId").getAsString();
            m.text = name;
            m.file_name = name;
        }
        else
        {
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.text = textOf(row);
        }
        // A row whose author nobody confirmed (KQ-03), and the member that relayed a row of the history, as the phone
        // keeps them (GRP-29).
        if (!row.get("confirmed").getAsBoolean())
        {
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        }
        else if (flag(row, "history"))
        {
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        }
        if (row.has("via") && !row.get("via").isJsonNull())
        {
            m.tox_group_peer_pubkey_syncer_01 = keyOf(row.get("via").getAsString());
        }
        m.private_message = flag(row, "private") ? 1 : 0;
        return m;
    }

    /** The text of a row as its author's client writes it: the block of its topic, then the head of a reply. */
    private static String textOf(final JsonObject row)
    {
        final String words = row.get("words").getAsString();
        String text = words;
        if (row.has("head") && !row.get("head").isJsonNull())
        {
            final JsonObject head = row.getAsJsonObject("head");
            final boolean nobody = head.get("author").isJsonNull();
            final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
            meta.localMessageId = NO_ROW;
            // A head of a reply to a row nobody confirmed names nobody: no tail, no name.
            meta.senderPubkeyTail = nobody ? ""
                                           : MessageReplyHelper.pubkeyTail(keyOf(head.get("author").getAsString()));
            meta.senderName = nobody ? "" : "someone";
            meta.sortTimestampMs = T + head.get("ms").getAsLong();
            meta.previewText = head.get("words").getAsString();
            text = MessageReplyHelper.encode(meta, words);
        }
        final JsonElement block = row.get("block");
        return ((block == null) || block.isJsonNull()) ? text : "[KQ|t|" + block.getAsString() + "]\n" + text;
    }

    private static boolean flag(final JsonObject row, final String name)
    {
        return row.has(name) && !row.get(name).isJsonNull() && row.get(name).getAsBoolean();
    }

    private static String keyOf(final String who)
    {
        switch (who)
        {
            case "A":
                return A;
            case "B":
                return B;
            case "Z":
                return Z;
            case "W":
                return W;
            default:
                throw new AssertionError("nobody of the vectors: " + who);
        }
    }
}
