package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the history through the receive path as it is
 * (MainActivity's private packet callback), its database included (InMemoryOrma), toxcore the stand-in
 * GroupHistoryPrivacyTest.Tox. A member serves the history of a public group: each row (01 02) with its signed copy
 * (02 02), and the map of a whole (02 6E) before the row of its first part; the history-signing key of the whole's
 * author is known here. Whether the serve sends each copy right before its row, or all of them ahead of the rows as
 * one block and the map after that block, the map binds its author's texts as one whole once the last of them is
 * stored, each proved by its copy; another member's row stays a message of its own. These are the runs h01 and h09 of
 * the reference (tools/long-texts/long_text_vectors.json), their packets signed as the stand-in toxcore verifies.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupWholeRelayedInTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final int PUBLIC = 0;
    /** The members of the reference, each a member of the stand-in with a name of its own; C serves. */
    private static final String[] LABELS = {"A", "B", "C"};
    private static final String[] NAMES = {"Ample", "Brisk", "Server"};
    private static final long FIRST_PEER = 5L;
    private static final long SERVER = FIRST_PEER + 2;
    /** The history-signing key and the signature the stand-in toxcore verifies (GroupHistoryPrivacyTest). */
    private static final byte[] HSK = filled(32, 0x7A);
    private static final byte[] GOOD_SIGNATURE = filled(64, 0x5A);
    /** A group of its own for each test: what the app keeps of a group in memory is not the last test's. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private JsonObject vectors;
    private InMemoryOrma db;
    private boolean wasStarted;
    private String group;
    /** The time of the rows: ten minutes ago, the time of each its id in seconds after that. */
    private long ts;

    @Before
    public void setUp() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryRequestPolicy.resetAllForTest();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        WholeRelayedProbe.reset();
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x6E);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(600L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        for (int i = 0; i < LABELS.length; i++)
        {
            GroupHistoryPrivacyTest.Tox.member(FIRST_PEER + i, key(LABELS[i]), NAMES[i]);
        }
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);
        ts = System.currentTimeMillis() / 1000L - 600L;
    }

    @After
    public void tearDown()
    {
        WholeRelayedProbe.reset();
        ChatBadgeBook.useStoreForTest(null);
        NgcHistoryRequestPolicy.resetAllForTest();
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    /** The map before the copy of the whole's first part, each copy right before its row: the serve of h01. */
    @Test
    public void a_map_binds_the_rows_of_a_serve_that_sends_each_copy_right_before_its_row()
    {
        assertRun("h01", true);
    }

    /** The copies ahead of the rows as one block, the map after it, right before the first part's row: h09. */
    @Test
    public void a_map_binds_the_rows_of_a_serve_that_sends_the_copies_ahead_of_them_as_one_block()
    {
        assertRun("h09", false);
    }

    /**
     * The run name of the reference, each packet from the member that serves through the receive path, then what its
     * database holds against what the reference shows: each message of more than one row a whole of those rows in
     * their order, the first its first and the others no longer new; each of one row of no whole; every row of a
     * member whose key is known here proved by its copy. With copyBeforeEachRow, the copy of a row of the history goes
     * right before it, as a serve sends it that sends no block of copies.
     */
    private void assertRun(final String name, final boolean copyBeforeEachRow)
    {
        final JsonObject run = run(name);
        final Set<String> known = new HashSet<>();
        for (final JsonElement label : run.getAsJsonArray("known"))
        {
            known.add(key(label.getAsString()));
            final long now = System.currentTimeMillis();
            HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, key(label.getAsString())),
                                     NgcHskDirectory.encode(new NgcHskDirectory.Record(HSK, now - 7_200_000L,
                                                                                       now - 60_000L)));
        }
        for (final JsonElement e : run.getAsJsonArray("events"))
        {
            final JsonObject event = e.getAsJsonObject();
            final String kind = event.get("kind").getAsString();
            if (kind.equals("relayed"))
            {
                served(signedHere(bytes(event.get("packet").getAsString())));
                continue;
            }
            final String author = key(event.get("from").getAsString());
            final int id = (int) Long.parseLong(event.get("id").getAsString(), 16);
            final String words = event.get("words").getAsString();
            if (kind.equals("signed"))
            {
                served(copy(author, id, words));
                continue;
            }
            assertEquals(name + " plays the history", "history", kind);
            if (copyBeforeEachRow)
            {
                served(copy(author, id, words));
            }
            served(row(author, id, words));
        }

        int rows = 0;
        for (final JsonElement s : run.getAsJsonArray("shown"))
        {
            final JsonObject shown = s.getAsJsonObject();
            final String author = key(shown.get("from").getAsString());
            final List<GroupMessage> parts = new ArrayList<>();
            final StringBuilder words = new StringBuilder();
            for (final JsonElement id : shown.getAsJsonArray("ids"))
            {
                final GroupMessage m = stored(name, author, id.getAsString());
                parts.add(m);
                words.append(m.text);
            }
            rows += parts.size();
            assertEquals(name + ": the words of " + shown.get("ids"), shown.get("words").getAsString(),
                         words.toString());
            for (int i = 0; i < parts.size(); i++)
            {
                final GroupMessage m = parts.get(i);
                final String what = name + ": row " + m.message_id_tox + " of " + shown.get("from").getAsString();
                if (parts.size() == 1)
                {
                    assertEquals(what + " is of no whole", 0L, m.whole_first);
                    assertEquals(what + " is at no place", 0, m.whole_index);
                }
                else
                {
                    assertEquals(what + " is of the whole of its first part", parts.get(0).id, m.whole_first);
                    assertEquals(what + " is at its place", i + 1, m.whole_index);
                    assertFalse(what + " counts as unread no more", i > 0 && m.is_new);
                }
                assertEquals(what + " proved by its copy", known.contains(author),
                             NgcSignedHistory.isAuthorVerified(m));
            }
        }
        assertEquals(name + ": the rows stored", rows, db.groupMessages.all().size());
    }

    private JsonObject run(final String name)
    {
        for (final JsonElement element : vectors.getAsJsonObject("cases").getAsJsonArray("wholeRuns"))
        {
            if (name.equals(element.getAsJsonObject().get("name").getAsString()))
            {
                return element.getAsJsonObject();
            }
        }
        throw new AssertionError("no run " + name);
    }

    /** A packet of the member that serves, as toxcore hands it to the app. */
    private static void served(final byte[] data)
    {
        MainActivity.android_tox_callback_group_custom_private_packet_cb_method(GroupHistoryPrivacyTest.Tox.group,
                                                                                SERVER, data, data.length);
    }

    /** A map of the history of the reference, its signature the one the stand-in toxcore verifies. */
    private static byte[] signedHere(final byte[] relayed)
    {
        final byte[] packet = relayed.clone();
        final int size = GroupWholeMap.length(packet[NgcHistSigParser.HEADER_SIZE + 1] & 0xFF);
        System.arraycopy(GOOD_SIGNATURE, 0, packet, size - GOOD_SIGNATURE.length, GOOD_SIGNATURE.length);
        return packet;
    }

    /** The signed copy (02 02) of a text of author under id, signed as the stand-in toxcore verifies. */
    private byte[] copy(final String author, final int id, final String words)
    {
        final byte[] signed = NgcHistSigParser.buildSignedText(bigEndian(id), HelperGeneric.hex_to_bytes(author),
                                                               ts + id, new byte[NgcHistSigParser.PEERNAME_SIZE],
                                                               words.getBytes(StandardCharsets.UTF_8),
                                                               GOOD_SIGNATURE);
        assertNotNull(signed);
        return signed;
    }

    /** The row of the history (01 02) of a text of author under id, as HelperGroup.send_ngch_syncmsg makes it. */
    private byte[] row(final String author, final int id, final String words)
    {
        final byte[] body = words.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(bigEndian(id), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(author), 0, packet, 12, 32);
        System.arraycopy(bigEndian((int) (ts + id)), 0, packet, 44, 4);
        final byte[] name = NAMES[Arrays.asList(LABELS).indexOf(label(author))].getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, packet, 48, name.length);
        System.arraycopy(body, 0, packet, 73, body.length);
        return packet;
    }

    /** The one row of author under the message id. */
    private GroupMessage stored(final String name, final String author, final String id)
    {
        final List<GroupMessage> found = new ArrayList<>();
        for (final GroupMessage m : db.groupMessages.all())
        {
            if (id.equals(m.message_id_tox) && author.equalsIgnoreCase(m.tox_group_peer_pubkey))
            {
                found.add(m);
            }
        }
        assertEquals(name + ": the rows of " + label(author) + " under " + id, 1, found.size());
        return found.get(0);
    }

    private String key(final String label)
    {
        return vectors.getAsJsonObject("group").getAsJsonObject("members").getAsJsonObject(label).get("key")
                      .getAsString().toUpperCase(Locale.ROOT);
    }

    private String label(final String key)
    {
        for (final String label : LABELS)
        {
            if (key(label).equalsIgnoreCase(key))
            {
                return label;
            }
        }
        throw new AssertionError("no member " + key);
    }

    private static byte[] bigEndian(final int v)
    {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
