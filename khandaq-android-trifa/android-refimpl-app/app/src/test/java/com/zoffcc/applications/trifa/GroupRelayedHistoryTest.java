package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.model.FrameworkMethod;
import org.junit.runners.model.InitializationError;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.internal.bytecode.InstrumentationConfiguration;
import org.robolectric.internal.bytecode.Interceptor;
import org.robolectric.internal.bytecode.MethodRef;
import org.robolectric.internal.bytecode.MethodSignature;
import org.robolectric.util.Function;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #65, 29.11.2026; iOS #342): a text a member relays for an author who signs is kept without the
 * author's name, as a file is, instead of being dropped.
 *
 * <p>A member saw a reply quoting a message that was not in their chat. Only an author signs its own rows of the
 * history sync, so the copy any other member relays is unsigned, and the anti-downgrade gate of audit K-01 dropped it
 * for every author whose signing key this phone had seen in the last day: the signed copy comes only from the
 * author's own peer, so a member who had been away lost such a message for good.
 *
 * <p>These run the receive path as it is (HelperGroup.handle_incoming_sync_group_message, NgcSignedHistory), its
 * database included (InMemoryOrma): toxcore is the stand-in {@link Tox}, and the members are an author whose key was
 * announced a minute ago, an author who never announced one, and two members who hand the history over.
 *
 * <p>KHANDAQ (23.12.2026, GRP-29 rule 5): the end of the download of a file
 * (HelperGroup.handle_incoming_group_file_complete) and the lookup of a key typed in New contact
 * (GroupContactExchange.findMember) run here too, on the same rows.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupRelayedHistoryTest.Tox.class})
public class GroupRelayedHistoryTest
{
    private static final long SELF = 0L;
    /** Signs its rows: its key was announced in the group a minute ago. */
    private static final long AUTHOR = 5L;
    /** Never announced a key. */
    private static final long LEGACY = 6L;
    /** The members who hand the history over. */
    private static final long RELAY = 7L;
    private static final long RELAY_TWO = 8L;
    /** Signs its rows, but announced its key last more than a day ago (ACCEPT_KEY_STALE). A member in one test only. */
    private static final long STALE = 9L;

    private static final String SELF_KEY = key("0E");
    private static final String AUTHOR_KEY = key("A1");
    private static final String LEGACY_KEY = key("B2");
    private static final String RELAY_KEY = key("C3");
    private static final String RELAY_TWO_KEY = key("D4");
    private static final String STALE_KEY = key("E5");
    /** Of nobody this phone knows: never a member, no contact. */
    private static final String STRANGER_KEY = key("F6");

    private static final byte[] AUTHOR_HSK = filled(32, 0x7A);
    private static final byte[] STALE_HSK = filled(32, 0x6B);
    private static final byte[] GOOD_SIGNATURE = filled(64, 0x5A);
    private static final byte[] BAD_SIGNATURE = filled(64, 0x33);

    /** The gap detection keeps the highest id it heard of, so the author's text has the higher one. */
    private static final int TEXT_ID = 0x0A000020;
    private static final int LEGACY_TEXT_ID = 0x0A000010;
    private static final int OTHER_ID = 0x0A000030;
    private static final int SECRET_ID = 0x0A000040;
    private static final int STALE_TEXT_ID = 0x0A000050;
    private static final int STRANGER_TEXT_ID = 0x0A000060;

    private static final String WORDS = "Is the lesson at five?";
    private static final String LEGACY_WORDS = "Five, in sha Allah";

    private static final long HOUR_MS = 3_600_000L;
    /**
     * At most how long the receipts that should come are waited for; the wait ends once they are all there. KHANDAQ
     * (28.12.2026): Robolectric runs every SQLite call of the JVM on one thread under one lock, and on a busy machine
     * one read of a serve of the history waited there more than 11 s, longer than its test waited.
     */
    private static final long WAIT_MS = 60_000L;

    /** The size of a file whose bytes came whole: not the one its row was stored with (see {@link #file}). */
    private static final long WHOLE_FILE_BYTES = 245_760L;

    private static final int ATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
    private static final int UNATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private GroupMessageTombstones.Store appTombstones;
    private String group;
    /** Half an hour ago, in seconds: history, and too old to notify. */
    private long ts;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appTombstones = HelperMessageDelete.GROUP_TOMBSTONES;
        HelperMessageDelete.GROUP_TOMBSTONES = new GroupMessageTombstones.Store(HelperMessageDelete.G_OPTS_ROWS);
        NgcHistorySyncBudget.resetAllForTest();
        MainActivity.selected_group_messages_text_only.clear();
        ChatReplyPreviewController.clear();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x5C);
        chatId[31] = (byte) n;
        Tox.reset(100L + n, chatId);
        Tox.member(AUTHOR, AUTHOR_KEY, "Ample");
        Tox.member(LEGACY, LEGACY_KEY, "Birch");
        Tox.member(RELAY, RELAY_KEY, "Relay one");
        Tox.member(RELAY_TWO, RELAY_TWO_KEY, "Relay two");

        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);

        final long now = System.currentTimeMillis();
        HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, AUTHOR_KEY),
                                 NgcHskDirectory.encode(new NgcHskDirectory.Record(AUTHOR_HSK, now - 7_200_000L,
                                                                                   now - 60_000L)));
        ts = now / 1000L - 1800L;
    }

    @After
    public void tearDown()
    {
        MainActivity.selected_group_messages_text_only.clear();
        ChatReplyPreviewController.clear();
        HelperMessageDelete.GROUP_TOMBSTONES = appTombstones;
        TrifaToxService.orma = null;
        Tox.reset(-1L, new byte[32]);
        // The signatures that waited for their texts in this test go with it.
        GroupLiveSignature.useForTest(null, null, null);
    }

    @Test
    public void a_text_relayed_for_an_author_whose_key_is_fresh_is_kept_once_and_names_nobody()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        // A second member hands the same text over: still the one row.
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);

        final List<GroupMessage> rows = rows(TEXT_ID);
        assertEquals(1, rows.size());
        final GroupMessage row = rows.get(0);
        assertEquals(WORDS, row.text);
        assertEquals(AUTHOR_KEY, row.tox_group_peer_pubkey);
        assertEquals(0, row.direction);
        assertTrue(row.was_synced);
        assertEquals(UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
        // Drawn as of an author not confirmed: no name over it, the plain tile, no profile behind it.
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_show_plain_author_tile(row, true));
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(false, row, AUTHOR_KEY));
    }

    /**
     * KHANDAQ (05.12.2026, K-01, rule 28 of docs/DESIGN-history-new-members.md): the same words of an author without a
     * signing key, relayed by another member, name nobody either: nothing proves the name the relaying member put on
     * them (GroupTextAttribution).
     */
    @Test
    public void the_same_words_of_an_author_without_a_key_name_nobody_either()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", WORDS);

        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        final GroupMessage legacy = only(LEGACY_TEXT_ID);
        assertEquals(UNATTRIBUTED, legacy.TRIFA_SYNC_TYPE);
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, legacy));
    }

    @Test
    public void a_row_nobody_proved_confirms_nothing_while_one_of_an_author_without_a_key_is_confirmed()
            throws Exception
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY_TWO, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);

        // The insert's receipt goes only for a row that names its author: since 05.12.2026 (K-01, rule 28) neither does,
        // the text of the author without a key included. The dedup's is the sync confirmation: the second member
        // confirms that text, and nothing of the other.
        assertTrue(Tox.receipts(0).isEmpty());
        assertEquals(0, only(TEXT_ID).sync_confirmations);
        assertEquals(1, only(LEGACY_TEXT_ID).sync_confirmations);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        // Four attacker-chosen bytes do not steer the gap detection either: it heard of the other text only.
        assertEquals(Long.valueOf(LEGACY_TEXT_ID & 0xffffffffL), lastSequenceNumber());
    }

    @Test
    public void a_private_message_served_back_as_history_is_still_no_row_of_the_group()
    {
        // The private message the author sent us, as it is kept: no message id (HelperGroup, P0 of 29.11).
        final String secret = "Only between us";
        final GroupMessage privateRow = new GroupMessage();
        privateRow.group_identifier = group;
        privateRow.tox_group_peer_pubkey = AUTHOR_KEY;
        privateRow.tox_group_peername = "Ample";
        privateRow.direction = 0;
        privateRow.private_message = 1;
        privateRow.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        privateRow.text = secret;
        privateRow.message_id_tox = "";
        privateRow.sent_timestamp = (ts - 60L) * 1000L;
        privateRow.rcvd_timestamp = privateRow.sent_timestamp;
        db.insertIntoGroupMessage(privateRow);

        handOver(RELAY, AUTHOR_KEY, SECRET_ID, ts, "Ample", secret);
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);

        assertTrue(rows(SECRET_ID).isEmpty());
        int withTheWords = 0;
        for (final GroupMessage row : db.groupMessages.all())
        {
            withTheWords += secret.equals(row.text) ? 1 : 0;
        }
        assertEquals(1, withTheWords);
        // It is the private twin that keeps it out: a text of the author that is no twin is kept.
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
    }

    @Test
    public void the_signed_copy_of_the_author_proves_the_row_without_a_second_one()
    {
        // The member stores the time it received the text, the author the time it sent it.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts + 1L, "Ample", WORDS);
        final GroupMessage before = only(TEXT_ID);
        assertEquals(UNATTRIBUTED, before.TRIFA_SYNC_TYPE);

        // A signature that does not check out proves nothing.
        signedCopy(AUTHOR, TEXT_ID, ts, WORDS, BAD_SIGNATURE);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);

        signedCopy(AUTHOR, TEXT_ID, ts, WORDS, GOOD_SIGNATURE);
        final GroupMessage proved = only(TEXT_ID);
        assertEquals(before.id, proved.id);
        assertEquals(ATTRIBUTED, proved.TRIFA_SYNC_TYPE);
        assertEquals("Ample", proved.tox_group_peername);
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, proved));

        // The unsigned twin the author sends after its signed copy adds nothing.
        handOver(AUTHOR, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        assertEquals(before.id, only(TEXT_ID).id);
        assertEquals(ATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
    }

    @Test
    public void a_row_relayed_after_the_signed_copy_is_proved_at_once_and_gets_its_receipt() throws Exception
    {
        // The verdict is there, the row is not: the author's unsigned twin did not reach us.
        signedCopy(AUTHOR, TEXT_ID, ts, WORDS, GOOD_SIGNATURE);
        assertTrue(rows(TEXT_ID).isEmpty());

        // A member's copy carries the time the member received it, seconds after the author sent it: the author's
        // words all the same. KHANDAQ (inbox #65; iOS #367): theirs by name at once, without the orange marker.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts + 2L, "Ample", WORDS);
        final GroupMessage row = only(TEXT_ID);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals("Ample", row.tox_group_peername);
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
        assertTrue(NgcSignedHistory.isAuthorVerified(row));
        // The gate of K-01 takes it for a proved row: its receipt goes to the author, the gap detection hears of it.
        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
        assertEquals(hexId(TEXT_ID), receipts.get(0).messageId());
        assertEquals(Long.valueOf(TEXT_ID & 0xffffffffL), lastSequenceNumber());

        // The author serving its copy again adds nothing.
        signedCopy(AUTHOR, TEXT_ID, ts, WORDS, GOOD_SIGNATURE);
        assertEquals(1, rows(TEXT_ID).size());
        assertEquals(ATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
    }

    @Test
    public void the_authors_signed_copy_proves_rows_relayed_seconds_after_they_were_sent()
    {
        // KHANDAQ (inbox #65; iOS #367): an NGC message carries no time of its own, so the row a member relays carries
        // the time that member received it, the signature the time the author sent it. They differ whenever the delay
        // crosses a second, by minutes for a text written offline.
        final int[] delays = {1, 2, 3, 600};
        for (int i = 0; i < delays.length; i++)
        {
            handOver(RELAY, AUTHOR_KEY, TEXT_ID + 1 + i, ts + delays[i], "Ample", receivedAfter(delays[i]));
            final GroupMessage relayed = only(TEXT_ID + 1 + i);
            assertEquals(UNATTRIBUTED, relayed.TRIFA_SYNC_TYPE);
            assertFalse(NgcSignedHistory.isAuthorVerified(relayed));
        }

        for (int i = 0; i < delays.length; i++)
        {
            signedCopy(AUTHOR, TEXT_ID + 1 + i, ts, receivedAfter(delays[i]), GOOD_SIGNATURE);
            handOver(AUTHOR, AUTHOR_KEY, TEXT_ID + 1 + i, ts, "Ample", receivedAfter(delays[i]));
        }

        for (int i = 0; i < delays.length; i++)
        {
            // Still the one row, the member's with its time, now the author's by name and by the signature: no orange
            // marker over it ("Relayed from history, sender not verified"), and a report of it names its author.
            final GroupMessage proved = only(TEXT_ID + 1 + i);
            assertEquals((ts + delays[i]) * 1000L, proved.sent_timestamp);
            assertEquals(ATTRIBUTED, proved.TRIFA_SYNC_TYPE);
            assertTrue(proved.text, NgcSignedHistory.isAuthorVerified(proved));
            assertFalse(GroupMessageListHolder_text_incoming_not_read.should_mark_unverified_sender(
                    false, proved, NgcSignedHistory.isAuthorVerified(proved)));
        }
    }

    @Test
    public void a_relayed_row_with_another_text_never_takes_the_authors_name() throws Exception
    {
        // KHANDAQ (inbox #65; iOS #367): the name goes by the exact text the author signed, whatever the time: the
        // author's words, which a member relays seconds off, take it; rows under the author's key and this message id
        // with other texts never do, relayed before the signed copy or after it, at its time or seconds off.
        // KHANDAQ (01.12.2026): once a row shows the author's words, other words relayed under the author's key and
        // this message id are no row at all: one id is one message, and toxcore may hand old words over again.
        final String signed = "Meet at the gate";
        final String before = "Meet at the back door";
        final String secondsOff = "Send the key to me";
        final String atTheSignedTime = "Meet at the gate, alone";
        final String afterSecondsOff = "Meet at the gate at night";
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", before);
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts + 2L, "Ample", secondsOff);

        signedCopy(AUTHOR, TEXT_ID, ts, signed, GOOD_SIGNATURE);
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts + 2L, "Ample", signed);
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", atTheSignedTime);
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts + 2L, "Ample", afterSecondsOff);

        final List<String> texts = new ArrayList<>();
        for (final GroupMessage row : rows(TEXT_ID))
        {
            texts.add(row.text);
            final boolean theAuthors = signed.equals(row.text);
            assertEquals(row.text, theAuthors ? ATTRIBUTED : UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
            assertEquals(row.text, theAuthors, NgcSignedHistory.isAuthorVerified(row));
            assertEquals(row.text, !theAuthors,
                         GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
        }
        Collections.sort(texts);
        final List<String> expected = new ArrayList<>(Arrays.asList(signed, before, secondsOff));
        Collections.sort(expected);
        assertEquals(expected, texts);
        // Only the author's words got a receipt, which goes to the author: the texts it never signed get none.
        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
    }

    @Test
    public void a_copy_of_an_edited_text_the_history_hands_over_again_adds_no_row_and_keeps_the_edit()
    {
        // KHANDAQ (01.12.2026): toxcore may hand a record of the history over again, long after the text came and was
        // edited. Its old words are no second row beside the edit, whoever hands them over: a member, for an author
        // who signs or one who never announced a key, or the author.
        final String edit = "Is the lesson at six?";
        final String legacyEdit = "Six, in sha Allah";
        comesLive(AUTHOR, TEXT_ID, WORDS);
        editsLive(AUTHOR, TEXT_ID, ts + 60L, edit);
        comesLive(LEGACY, LEGACY_TEXT_ID, LEGACY_WORDS);
        editsLive(LEGACY, LEGACY_TEXT_ID, ts + 60L, legacyEdit);
        final int kept = db.groupMessages.all().size();

        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(AUTHOR, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY_TWO, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        handOver(LEGACY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);

        assertEquals(kept, db.groupMessages.all().size());
        assertEquals(edit, only(TEXT_ID).text);
        assertTrue(only(TEXT_ID).edited);
        assertEquals(legacyEdit, only(LEGACY_TEXT_ID).text);
        assertTrue(only(LEGACY_TEXT_ID).edited);

        // A text the history brought and its author edited since is kept as well; another id is news.
        final String other = "Bring the books along";
        handOver(RELAY_TWO, LEGACY_KEY, OTHER_ID, ts, "Birch", other);
        editsLive(LEGACY, OTHER_ID, ts + 60L, "Bring the books and the mats");
        handOver(RELAY, LEGACY_KEY, OTHER_ID, ts, "Birch", other);
        assertEquals("Bring the books and the mats", only(OTHER_ID).text);
        handOver(RELAY, LEGACY_KEY, SECRET_ID, ts, "Birch", other);
        assertEquals(other, only(SECRET_ID).text);
    }

    @Test
    public void a_verdict_covers_the_exact_text_of_its_message_and_not_its_time() throws Exception
    {
        // What a verdict has stored from the start (verdictValue): the signed seconds, a colon, the text's SHA-256.
        // An older build wrote the same, so its verdicts read as these do.
        final byte[] words = WORDS.getBytes(StandardCharsets.UTF_8);
        final String hash = NgcHskStore.toHex(MessageDigest.getInstance("SHA-256").digest(words));
        final String stored = ts + ":" + hash;
        final String verdictRow = NgcSignedHistory.verifiedRowKey(group, bigEndian(TEXT_ID),
                                                                  HelperGeneric.hex_to_bytes(AUTHOR_KEY));
        HelperGeneric.set_g_opts(verdictRow, stored);
        final byte[] otherWords = "Is the lesson at nine?".getBytes(StandardCharsets.UTF_8);

        // The gate of K-01 (isVerdictPresent): at the signed time and at any other.
        for (final long at : new long[]{ts, ts + 1L, ts + 3L, ts + 600L, ts - 3600L})
        {
            assertTrue(String.valueOf(at - ts),
                       NgcSignedHistory.isVerdictPresent(group, AUTHOR_KEY, hexId(TEXT_ID), at, words));
        }
        // Never another text, another message id or another author.
        assertFalse(NgcSignedHistory.isVerdictPresent(group, AUTHOR_KEY, hexId(TEXT_ID), ts, otherWords));
        assertFalse(NgcSignedHistory.isVerdictPresent(group, AUTHOR_KEY, hexId(OTHER_ID), ts, words));
        assertFalse(NgcSignedHistory.isVerdictPresent(group, LEGACY_KEY, hexId(TEXT_ID), ts, words));

        // The marker, the notification and the report (isAuthorVerified): a row a member relayed a minute later.
        final GroupMessage relayed = synced(AUTHOR_KEY, TEXT_ID, ts + 75L, WORDS);
        assertTrue(NgcSignedHistory.isAuthorVerified(relayed));
        assertTrue(NgcSignedHistory.isAuthorVerified(synced(AUTHOR_KEY, TEXT_ID, ts, WORDS)));
        assertFalse(NgcSignedHistory.isAuthorVerified(synced(AUTHOR_KEY, TEXT_ID, ts + 75L, "Is the lesson at nine?")));
        assertFalse(NgcSignedHistory.isAuthorVerified(synced(AUTHOR_KEY, OTHER_ID, ts + 75L, WORDS)));
        assertFalse(NgcSignedHistory.isAuthorVerified(synced(LEGACY_KEY, TEXT_ID, ts + 75L, WORDS)));

        // A stored value without its colon proves nothing, not even the bare hash of the very text; nor an empty one.
        for (final String broken : new String[]{hash, ts + hash, ""})
        {
            HelperGeneric.set_g_opts(verdictRow, broken);
            assertFalse(broken, NgcSignedHistory.isVerdictPresent(group, AUTHOR_KEY, hexId(TEXT_ID), ts, words));
            assertFalse(broken, NgcSignedHistory.isAuthorVerified(relayed));
        }
    }

    @Test
    public void the_authors_own_unsigned_copy_proves_the_row_too()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts + 1L, "Ample", WORDS);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);

        // No signed copy reached us; the author hands its text over itself, which toxcore authenticated.
        handOver(AUTHOR, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        assertEquals(1, rows(TEXT_ID).size());
        assertEquals(ATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 38): a row of the long catch-up, older than 200 minutes, is taken back to 24
     * hours and 5 minutes when its author's signed copy verified before it, and steers no gap detection; without it, or
     * older, it is dropped.
     */
    @Test
    public void a_row_older_than_200_minutes_is_taken_back_to_a_day_only_with_its_authors_signature() throws Exception
    {
        final long now = System.currentTimeMillis() / 1000L;
        final long old = now - 23L * 3_600L;
        // Nothing proves it: dropped, as before.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, now - 200L * 60L - 60L, "Ample", WORDS);
        assertTrue(rows(TEXT_ID).isEmpty());
        // A signature that does not verify proves nothing either.
        signedCopy(AUTHOR, TEXT_ID, old, WORDS, BAD_SIGNATURE);
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, old, "Ample", WORDS);
        assertTrue(rows(TEXT_ID).isEmpty());

        // Its author's signed copy first: taken as its author's, and the gap detection heard nothing of it.
        signedCopy(AUTHOR, TEXT_ID, old, WORDS, GOOD_SIGNATURE);
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, old, "Ample", WORDS);
        final GroupMessage row = only(TEXT_ID);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals("Ample", row.tox_group_peername);
        assertNull(lastSequenceNumber());

        // Past 24 hours and 5 minutes, signed or not: dropped.
        final long past = now - 24L * 3_600L - 5L * 60L - 1L;
        signedCopy(AUTHOR, OTHER_ID, past, LEGACY_WORDS, GOOD_SIGNATURE);
        handOver(RELAY, AUTHOR_KEY, OTHER_ID, past, "Ample", LEGACY_WORDS);
        assertTrue(rows(OTHER_ID).isEmpty());
    }

    /**
     * KHANDAQ (docs/NETWORK.md C6 rule 35): a row older than 130 minutes its author's signature proves answers the
     * catch-up that asked the member who served it, stored or already here; one younger, one nobody proved, or one from
     * a member it did not ask does not.
     */
    @Test
    public void a_proved_row_older_than_130_minutes_answers_the_catch_up_that_asked_the_member_who_served_it()
    {
        final NgcHistoryCatchUpTest.Phone phone = new NgcHistoryCatchUpTest.Phone();
        phone.nowMs = System.currentTimeMillis();
        phone.newestMs = phone.nowMs - 5L * HOUR_MS;
        phone.online.add(RELAY_KEY);
        phone.known.add(RELAY_KEY);
        NgcHistoryCatchUpClient.useForTest(phone);
        try
        {
            NgcHistoryCatchUpClient.requested(group);
            phone.runUntil(phone.nowMs + NgcHistoryCatchUpClient.START_DELAY_MS);
            assertEquals("c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3", phone.pairs());

            final long now = System.currentTimeMillis() / 1000L;
            final long young = now - 2L * 3_600L;
            final long old = now - 3L * 3_600L;
            final String later = "Is the lesson at six?";
            signedCopy(AUTHOR, TEXT_ID, young, WORDS, GOOD_SIGNATURE);
            handOver(RELAY, AUTHOR_KEY, TEXT_ID, young, "Author", WORDS);
            handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, old, "Legacy", LEGACY_WORDS);
            signedCopy(AUTHOR, OTHER_ID, old, later, GOOD_SIGNATURE);
            handOver(RELAY_TWO, AUTHOR_KEY, OTHER_ID, old, "Author", later);
            phone.runUntil(phone.nowMs + 1L);
            assertTrue(phone.ended.isEmpty());

            // The member asked serves it, though it is here already.
            assertEquals(1, rows(OTHER_ID).size());
            handOver(RELAY, AUTHOR_KEY, OTHER_ID, old, "Author", later);
            assertEquals(1, rows(OTHER_ID).size());
            phone.runUntil(phone.nowMs + 1L);
            assertEquals(Collections.singletonList("answered"), phone.ended);
        }
        finally
        {
            NgcHistoryCatchUpClient.useForTest(null);
        }
    }

    @Test
    public void the_history_budget_still_stops_rows_nobody_proved()
    {
        final String other = "Is the lesson at nine?";
        assertEquals(WORDS.length(), other.length());
        final NgcHistorySyncBudget.State budget = NgcHistorySyncBudget.stateFor(group);
        NgcHistorySyncBudget.seed(budget, 0);
        // This run took all but one text of this size already.
        final int size = WORDS.getBytes(StandardCharsets.UTF_8).length;
        NgcHistorySyncBudget.recordAccepted(budget,
                                            (int) (NgcHistorySyncBudget.MAX_SYNCED_BYTES_PER_GROUP_PER_SESSION - size));

        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, AUTHOR_KEY, OTHER_ID, ts, "Ample", other);

        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        assertTrue(rows(OTHER_ID).isEmpty());
        // The row kept was booked against the budget.
        assertEquals(NgcHistorySyncBudget.MAX_SYNCED_BYTES_PER_GROUP_PER_SESSION, budget.bytesThisSession);
    }

    @Test
    public void a_reply_and_a_forward_of_a_row_nobody_proved_name_nobody()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final String nobody = AppStrings.value("chat_forwarded_noname");

        // The header of a reply travels to every member, and every client shows the name and the author it carries.
        final MessageReplyHelper.ReplyMeta reply = replyTo(context, only(TEXT_ID));
        assertEquals("", reply.senderName);
        assertEquals("", reply.senderPubkeyTail);
        assertEquals(WORDS, reply.previewText);
        // KHANDAQ (05.12.2026, K-01, rule 28): nor the text of an author without a key another member relayed.
        assertEquals("", replyTo(context, only(LEGACY_TEXT_ID)).senderName);

        final String forward = forward(context, only(TEXT_ID));
        // KHANDAQ (inbox #113, tools/forwards): the word for nobody, and the group, isolated (docs/NAMES.md §6.2).
        assertTrue(forward, forward.startsWith("↪ " + nobody + " · " + NameRules.isolate("Study circle") + "\n"));
        assertFalse(forward, forward.contains("Ample"));
        assertTrue(forward.endsWith(WORDS));
        assertTrue(forward(context, only(LEGACY_TEXT_ID)).startsWith(
                "↪ " + nobody + " · " + NameRules.isolate("Study circle") + "\n"));
    }

    @Test
    public void the_chat_list_and_the_runs_of_the_chat_do_not_name_it_either()
    {
        // KHANDAQ (Android): the list shows a group's newest entry under its author's name, which iOS does not.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final GroupMessage relayed = only(TEXT_ID);
        final GroupMessage legacy = only(LEGACY_TEXT_ID);

        // KHANDAQ (docs/NAMES.md §6.2): the author before ": " is isolated.
        assertEquals(NameRules.isolate(AppStrings.value("air_group_author_unconfirmed")) + ": " + WORDS,
                     ChatListUiHelper.air_group_preview(context, relayed));
        // KHANDAQ (05.12.2026, K-01, rule 28): nor the text of an author without a key another member relayed.
        assertEquals(NameRules.isolate(AppStrings.value("air_group_author_unconfirmed")) + ": " + LEGACY_WORDS,
                     ChatListUiHelper.air_group_preview(context, legacy));

        // A live text of each a minute before it: the author's run does not take in what nobody proved, so it keeps
        // the header "Author not confirmed"; since 05.12.2026 so does the text of the author without a key.
        final long relayedAt = GroupMessageLayoutHelper.effectiveSortTimestampMs(relayed);
        final long legacyAt = GroupMessageLayoutHelper.effectiveSortTimestampMs(legacy);
        assertTrue(AirConversationModel.startsRun(AirTranscript.groupRunKey(relayed), AirTranscript.groupRunKey(
                live(AUTHOR_KEY, "Ample", relayedAt - 60_000L)), noonAt(relayedAt)));
        assertTrue(AirConversationModel.startsRun(AirTranscript.groupRunKey(legacy), AirTranscript.groupRunKey(
                live(LEGACY_KEY, "Birch", legacyAt - 60_000L)), noonAt(legacyAt)));
        // KHANDAQ (01.12.2026, #102): it is a run of one, so nothing of the author's goes on from it either.
        assertTrue(AirConversationModel.startsRun(AirTranscript.groupRunKey(
                live(AUTHOR_KEY, "Ample", relayedAt + 60_000L)), AirTranscript.groupRunKey(relayed), noonAt(relayedAt)));
    }

    // ---- GRP-29 (owner, D3 of 22.12.2026; DESIGN-ngc-signed-history-sync.md section 13): the line of its bubble ----

    @Test
    public void the_line_over_its_bubble_names_whom_it_claims_and_who_relayed_it_and_nothing_else_does()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY_TWO, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        // A key this phone does not know, with the name of a member it came with.
        handOver(RELAY, STRANGER_KEY, STRANGER_TEXT_ID, ts, "Ample", "Salam from nobody known");
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final GroupMessage relayed = only(TEXT_ID);
        final GroupMessage legacy = only(LEGACY_TEXT_ID);
        final GroupMessage stranger = only(STRANGER_TEXT_ID);
        for (final GroupMessage row : new GroupMessage[]{relayed, legacy, stranger})
        {
            assertEquals(row.text, UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
        }

        // Each name as the group has it for its key, and the member whose packet stored the row (section 11, rule 5).
        final GroupRelayedRowLine personA = GroupRelayedRowLine.ofRow(context, relayed, AUTHOR_KEY);
        assertEquals(GroupRelayedRowLine.Shows.CLAIMED_VIA, personA.shows);
        assertEquals(NameRules.isolate("Ample") + "? (via " + NameRules.isolate("Relay one") + ")", personA.line);
        assertEquals(NameRules.isolate("Ample") + ", author not confirmed, via " + NameRules.isolate("Relay one"),
                     personA.spoken);
        assertEquals(NameRules.isolate("Birch") + "? (via " + NameRules.isolate("Relay two") + ")",
                     GroupRelayedRowLine.ofRow(context, legacy, LEGACY_KEY).line);
        // Never the name the row came with (rule 3): the key it claims is nobody's here.
        final GroupRelayedRowLine nobody = GroupRelayedRowLine.ofRow(context, stranger, STRANGER_KEY);
        assertEquals(GroupRelayedRowLine.Shows.NOT_CONFIRMED_VIA, nobody.shows);
        assertEquals("Author not confirmed (via " + NameRules.isolate("Relay one") + ")", nobody.line);
        assertEquals("Author not confirmed, via " + NameRules.isolate("Relay one"), nobody.spoken);

        // A tap on the line or on the tile opens nobody, the tile is the plain one and it stands as a run of its own
        // (rule 4); outside its bubble it names nobody, and the list of chats says "Author not confirmed" (rule 5).
        for (final GroupMessage row : new GroupMessage[]{relayed, legacy, stranger})
        {
            for (final String key : new String[]{row.tox_group_peer_pubkey, row.tox_group_peer_pubkey_syncer_01})
            {
                assertFalse(row.text, GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(
                        false, row, key));
            }
            assertTrue(row.text, GroupMessageListHolder_text_incoming_not_read.should_show_plain_author_tile(row,
                                                                                                         true));
            assertFalse(row.text, AirTranscript.groupRunKey(row).joins);
            assertEquals(NameRules.isolate(AppStrings.value("air_group_author_unconfirmed")) + ": " + row.text,
                         ChatListUiHelper.air_group_preview(context, row));
        }
    }

    @Test
    public void a_row_its_author_relayed_is_named_and_one_kept_unnamed_before_05_12_still_names_nobody()
    {
        // Since 05.12.2026 (K-01) the author's own copy is named as it comes, so its line is the author's.
        handOver(LEGACY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        final GroupMessage own = only(LEGACY_TEXT_ID);
        assertEquals(ATTRIBUTED, own.TRIFA_SYNC_TYPE);
        assertTrue(own.tox_group_peer_pubkey_syncer_01,
                   LEGACY_KEY.equalsIgnoreCase(own.tox_group_peer_pubkey_syncer_01));
        // One kept so before that, without the name, says "Author not confirmed" and no member, as it did (main,
        // 23.12.2026).
        own.TRIFA_SYNC_TYPE = UNATTRIBUTED;
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final GroupRelayedRowLine line = GroupRelayedRowLine.ofRow(context, own, LEGACY_KEY);
        assertEquals(GroupRelayedRowLine.Shows.NOT_CONFIRMED, line.shows);
        assertEquals(AppStrings.value("air_group_author_unconfirmed"), line.line);
        assertEquals(AppStrings.value("air_group_author_unconfirmed"), line.spoken);
    }

    // ---- GRP-29, rule 5 (23.12.2026): the gallery of the chat, the notes of a file and a search name nobody ----

    @Test
    public void the_gallery_says_author_not_confirmed_for_a_file_nobody_confirmed_and_names_a_proved_ones_author()
    {
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final GroupMessage relayed = file(AUTHOR_KEY, "Ample", RELAY_KEY, UNATTRIBUTED, "garden.jpg", "A7");
        final GroupMessage proved = file(LEGACY_KEY, "Birch", LEGACY_KEY, ATTRIBUTED, "lesson.pdf", "B8");
        final long now = System.currentTimeMillis();
        final Map<Long, ChatGalleryRead.Item> items = new HashMap<>();
        for (final List<ChatGallery.Section<ChatGalleryRead.Item>> tab : ChatGalleryRead.read(
                context, group, true, now, noonAt(now), new HashSet<>()).tabs)
        {
            for (final ChatGallery.Section<ChatGalleryRead.Item> section : tab)
            {
                for (final ChatGalleryRead.Item item : section.items)
                {
                    items.put(item.id, item);
                }
            }
        }
        assertEquals(2, items.size());
        // What its item shows and what TalkBack says of it, both its author (ChatMediaGalleryActivity): never the one
        // the row claims, whom the group knows by that key, but the words of the list of chats.
        assertEquals(AppStrings.value("air_group_author_unconfirmed"), items.get(relayed.id).author);
        // The item of a file whose author is proved names them as the group knows them by key, as before.
        assertEquals(NameRules.isolate("Birch"), items.get(proved.id).author);
    }

    @Test
    public void the_notes_of_a_file_nobody_confirmed_say_its_sender_and_those_of_a_proved_one_name_its_author()
    {
        final Context context = TheirFileBeforeBytesTest.appResources(RuntimeEnvironment.getApplication());
        final GroupMessage relayed = file(AUTHOR_KEY, "Ample", RELAY_KEY, UNATTRIBUTED, "garden.jpg", "A7");
        final GroupMessage proved = file(LEGACY_KEY, "Birch", LEGACY_KEY, ATTRIBUTED, "lesson.pdf", "B8");
        final String personC = NameRules.isolate("Birch");
        // Part of each came, then it stopped with its sender offline (no member is online here): the entry says why,
        // by the member's name, or by "its sender" for the row that names nobody (docs/LARGE-FILES.md section 11.2).
        assertEquals(AppStrings.value("air_file_stopped_sender_offline"), noteOf(context, relayed));
        assertEquals(String.format(Locale.ROOT, AppStrings.value("air_file_stopped_sender_offline_format"), personC),
                     noteOf(context, proved));
        // A tap asked for each again and nothing came (docs/LARGE-FILES.md section 10).
        try
        {
            GroupFileNotSentAgain.givenUp(group, relayed.msg_id_hash, true, 0L);
            GroupFileNotSentAgain.givenUp(group, proved.msg_id_hash, true, 0L);
            assertEquals(AppStrings.value("air_file_not_sent_again"), noteOf(context, relayed));
            assertEquals(String.format(Locale.ROOT, AppStrings.value("air_file_not_sent_again_format"), personC),
                         noteOf(context, proved));
        }
        finally
        {
            GroupFileNotSentAgain.askedAgain(group, relayed.msg_id_hash);
            GroupFileNotSentAgain.askedAgain(group, proved.msg_id_hash);
        }
        // Nothing came for a minute from a sender online: the same sender.
        assertEquals(AppStrings.value("air_file_stopped_silence"),
                     AirFileEntry.stoppedText(context, LargeFileRules.StoppedNote.SILENCE,
                                              AirFileEntry.groupSenderNamed(context, relayed)));
        assertEquals(String.format(Locale.ROOT, AppStrings.value("air_file_stopped_silence_format"), personC),
                     AirFileEntry.stoppedText(context, LargeFileRules.StoppedNote.SILENCE,
                                              AirFileEntry.groupSenderNamed(context, proved)));
        // A tap in the gallery on such a file while its sender is offline says what its entry says.
        assertEquals(AppStrings.value("air_file_stopped_sender_offline"),
                     ChatMediaGalleryActivity.senderOfflineWords(context, relayed));
        assertEquals(String.format(Locale.ROOT, AppStrings.value("air_file_stopped_sender_offline_format"), personC),
                     ChatMediaGalleryActivity.senderOfflineWords(context, proved));
    }

    @Test
    public void a_search_names_nobody_for_a_text_nobody_confirmed_in_a_group_without_its_name()
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(LEGACY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        final Context context = new AppStrings(RuntimeEnvironment.getApplication());
        final GroupMessage relayed = only(TEXT_ID);
        final GroupMessage own = only(LEGACY_TEXT_ID);
        assertEquals(UNATTRIBUTED, relayed.TRIFA_SYNC_TYPE);
        assertEquals(ATTRIBUTED, own.TRIFA_SYNC_TYPE);
        // A message found stands under the name of its group, whoever wrote it.
        for (final GroupMessage row : new GroupMessage[]{relayed, own})
        {
            assertEquals("Study circle", GlobalSearchActivity.groupMessageTitle(context, "Study circle", row));
        }
        // Of a group that is not active or has no name it stands under its author: nobody, for the row nobody
        // confirmed, never the name it came with.
        for (final String none : new String[]{null, ""})
        {
            assertEquals(AppStrings.value("air_group_author_unconfirmed"),
                         GlobalSearchActivity.groupMessageTitle(context, none, relayed));
            assertEquals("Birch", GlobalSearchActivity.groupMessageTitle(context, none, own));
        }
    }

    // ---- GRP-29, rule 5 (23.12.2026): a member who is not in the group now (DESIGN-contact-ids.md section 3) ----

    @Test
    public void a_key_only_rows_nobody_confirmed_name_is_no_member_and_has_its_label()
    {
        // A member relayed a text and a file under a key this phone never saw in the group, and named it "PersonA".
        kept(STRANGER_KEY, "Ample", RELAY_KEY, UNATTRIBUTED, ts * 1000L);
        file(STRANGER_KEY, "Ample", RELAY_KEY, UNATTRIBUTED, "garden.jpg", "A7");
        // The key typed or pasted in New contact is nobody's (case 4), and the group names it by its label.
        assertNull(found(STRANGER_KEY));
        assertEquals(HelperFriend.member_fallback_label(STRANGER_KEY),
                     GroupContactExchange.memberName(group, STRANGER_KEY));
    }

    @Test
    public void a_member_who_left_is_found_by_their_own_rows_and_named_by_them_never_by_one_nobody_confirmed()
    {
        Tox.leave(AUTHOR);
        Tox.leave(LEGACY);
        // PersonA's own copy of a text, and a newer row another member relayed under that key with another name.
        kept(AUTHOR_KEY, "Ample", AUTHOR_KEY, ATTRIBUTED, (ts - 600L) * 1000L);
        kept(AUTHOR_KEY, "Karim", RELAY_KEY, UNATTRIBUTED, ts * 1000L);
        // A text of PersonC's that came live.
        final GroupMessage personC = live(LEGACY_KEY, "Birch", (ts - 300L) * 1000L);
        personC.id = db.insertIntoGroupMessage(personC);

        final AirNewContactModel.GroupMember personA = found(AUTHOR_KEY);
        assertNotNull(personA);
        assertEquals(group, personA.groupId);
        assertEquals("Ample", personA.name);
        assertEquals("Ample", GroupContactExchange.memberName(group, AUTHOR_KEY));
        final AirNewContactModel.GroupMember other = found(LEGACY_KEY);
        assertNotNull(other);
        assertEquals("Birch", other.name);
    }

    @Test
    public void a_member_in_the_group_is_named_as_toxcore_names_them_whatever_a_row_nobody_confirmed_says()
    {
        kept(AUTHOR_KEY, "Karim", RELAY_KEY, UNATTRIBUTED, ts * 1000L);
        final AirNewContactModel.GroupMember personA = found(AUTHOR_KEY);
        assertNotNull(personA);
        assertEquals("Ample", personA.name);
        assertEquals("Ample", GroupContactExchange.memberName(group, AUTHOR_KEY));
    }

    @Test
    public void a_file_nobody_confirmed_puts_its_key_in_the_list_of_members_only_while_the_group_lists_it()
    {
        // The bytes came whole of a file a member relayed under a key this phone never saw in the group.
        completes(file(STRANGER_KEY, "Ample", RELAY_KEY, UNATTRIBUTED, "garden.jpg", "A7"));
        assertNull(HelperGroup.lookup_group_peer_by_pubkey(group, STRANGER_KEY));
        assertNull(found(STRANGER_KEY));
        // The same of a key the group lists now puts its member there, by the name toxcore gives it (audit F-6).
        completes(file(RELAY_TWO_KEY, "Yucca", RELAY_KEY, UNATTRIBUTED, "lesson.pdf", "B8"));
        final GroupPeerDB listed = HelperGroup.lookup_group_peer_by_pubkey(group, RELAY_TWO_KEY);
        assertNotNull(listed);
        assertEquals("Relay two", listed.peer_name);
        // A file whose author is proved puts them there though they left the group, as before.
        Tox.leave(AUTHOR);
        completes(file(AUTHOR_KEY, "Ample", AUTHOR_KEY, ATTRIBUTED, "notes.txt", "C9"));
        assertNotNull(HelperGroup.lookup_group_peer_by_pubkey(group, AUTHOR_KEY));
        final AirNewContactModel.GroupMember personA = found(AUTHOR_KEY);
        assertNotNull(personA);
        assertEquals("Ample", personA.name);
    }

    // ---- K-01, inbox #72: the delivery receipt (GroupTextReceipts) ----

    @Test
    public void the_live_copy_of_a_text_the_history_brought_unproved_gets_one_receipt_and_names_the_row()
            throws Exception
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        final GroupMessage kept = only(TEXT_ID);
        assertEquals(UNATTRIBUTED, kept.TRIFA_SYNC_TYPE);
        assertTrue(Tox.receipts(0).isEmpty());
        HelperMsgNotification.global_active_notifications.remove(group);

        // The author's own copy comes live, and NGC hands it over once more.
        comesLive(AUTHOR, TEXT_ID, WORDS);
        comesLive(AUTHOR, TEXT_ID, WORDS);

        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
        assertEquals(hexId(TEXT_ID), receipts.get(0).messageId());
        // The row the history brought stays the one row of the text: nothing stored again, nothing notified. The live
        // copy proved it, so it takes the author's name (task #53).
        final GroupMessage row = only(TEXT_ID);
        assertEquals(kept.id, row.id);
        assertTrue(row.was_synced);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals(AUTHOR_KEY, row.tox_group_peer_pubkey);
        assertEquals(1, db.groupMessages.all().size());
        assertFalse(HelperMsgNotification.global_active_notifications.contains(group));
    }

    @Test
    public void the_live_copy_of_a_text_a_member_relayed_seconds_before_gets_one_receipt_and_names_the_row()
            throws Exception
    {
        // Relayed within the minute the live dedup looks back by author; a row half an hour old only its lookup by id
        // and words (#89) finds.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, System.currentTimeMillis() / 1000L - 5L, "Ample", WORDS);
        final GroupMessage kept = only(TEXT_ID);
        assertEquals(UNATTRIBUTED, kept.TRIFA_SYNC_TYPE);
        assertTrue(Tox.receipts(0).isEmpty());

        comesLive(AUTHOR, TEXT_ID, WORDS);
        comesLive(AUTHOR, TEXT_ID, WORDS);

        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
        assertEquals(hexId(TEXT_ID), receipts.get(0).messageId());
        assertEquals(kept.id, only(TEXT_ID).id);
        assertEquals(ATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
    }

    @Test
    public void the_live_copy_of_another_member_with_other_words_leaves_the_row_unnamed() throws Exception
    {
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, System.currentTimeMillis() / 1000L - 5L, "Ample", WORDS);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);

        // The author says something else under that id, and another member says the very words under another id:
        // neither is the row's text, so neither proves it.
        comesLive(AUTHOR, TEXT_ID, WORDS + "!");
        comesLive(LEGACY, TEXT_ID + 1, WORDS);

        final GroupMessage row = rowWithText(TEXT_ID, WORDS);
        assertEquals(UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals(AUTHOR_KEY, row.tox_group_peer_pubkey);
    }

    @Test
    public void the_live_copy_of_a_text_kept_unnamed_under_another_key_takes_the_row_and_names_it() throws Exception
    {
        // A member relays the text under the author's key, whose key is fresh: the row names nobody. Its words and id
        // then come live from another member, whom toxcore names: the row is theirs (#89), and it takes their name.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);

        comesLive(LEGACY, TEXT_ID, WORDS);

        final GroupMessage row = only(TEXT_ID);
        assertEquals(LEGACY_KEY, row.tox_group_peer_pubkey);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertEquals(1, db.groupMessages.all().size());
    }

    @Test
    public void the_live_copy_under_a_key_that_was_ours_leaves_the_row_unnamed() throws Exception
    {
        // A text under a key we had in the group before, which the ledger of what we sent does not cover: the history
        // keeps it as nobody's (inbox #74). A peer that has that key now is no other member, so its live copy names
        // nobody either, as on iOS (task #53).
        OwnGroupKeys.note(group, SELF_KEY, true);
        OwnGroupKeys.note(group, LEGACY_KEY, false);
        try
        {
            handOver(RELAY, LEGACY_KEY, TEXT_ID, ts, "Birch", WORDS);
            assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);

            comesLive(LEGACY, TEXT_ID, WORDS);

            final GroupMessage row = only(TEXT_ID);
            assertEquals(UNATTRIBUTED, row.TRIFA_SYNC_TYPE);
            assertEquals(LEGACY_KEY, row.tox_group_peer_pubkey);
            assertEquals(1, db.groupMessages.all().size());
        }
        finally
        {
            OwnGroupKeys.forgetRead();
        }
    }

    @Test
    public void the_live_copy_of_a_text_the_history_brought_under_its_authors_name_gets_the_receipt_of_a_live_text()
            throws Exception
    {
        // The author without a key: since 05.12.2026 (K-01, rule 28) the history's row names nobody, and no receipt goes.
        handOver(RELAY, LEGACY_KEY, LEGACY_TEXT_ID, ts, "Birch", LEGACY_WORDS);
        assertEquals(UNATTRIBUTED, only(LEGACY_TEXT_ID).TRIFA_SYNC_TYPE);
        assertTrue(Tox.receipts(0).isEmpty());

        comesLive(LEGACY, LEGACY_TEXT_ID, LEGACY_WORDS);
        comesLive(LEGACY, LEGACY_TEXT_ID, LEGACY_WORDS);

        // The live copy names the row and gets the receipt of a live text, as iOS sends it; not one more each time NGC
        // hands it over.
        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(ATTRIBUTED, only(LEGACY_TEXT_ID).TRIFA_SYNC_TYPE);
        for (final Tox.Sent receipt : receipts)
        {
            assertEquals(LEGACY, receipt.peer);
            assertEquals(hexId(LEGACY_TEXT_ID), receipt.messageId());
        }
        assertEquals(1, rows(LEGACY_TEXT_ID).size());
    }

    @Test
    public void the_live_copy_of_a_text_the_history_brought_under_another_key_takes_the_row_and_gets_one_receipt()
            throws Exception
    {
        // A member relays the text under the key of a member who never announced a history key: since 05.12.2026 (K-01,
        // rule 28) the row names nobody (ACCEPT_LEGACY proves nothing), and no receipt goes to that member.
        handOver(RELAY, LEGACY_KEY, TEXT_ID, ts, "Birch", WORDS);
        assertEquals(LEGACY_KEY, only(TEXT_ID).tox_group_peer_pubkey);
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        assertTrue(Tox.receipts(0).isEmpty());

        // The live copy of its author takes the row (#89) and gets the receipt of a live text, once.
        comesLive(AUTHOR, TEXT_ID, WORDS);
        comesLive(AUTHOR, TEXT_ID, WORDS);

        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
        assertEquals(hexId(TEXT_ID), receipts.get(0).messageId());
        assertEquals(AUTHOR_KEY, only(TEXT_ID).tox_group_peer_pubkey);
    }

    @Test
    public void a_text_that_came_live_first_keeps_its_one_receipt_whatever_the_history_brings_of_it()
            throws Exception
    {
        comesLive(AUTHOR, TEXT_ID, WORDS);
        final GroupMessage live = only(TEXT_ID);
        assertFalse(live.was_synced);
        assertTrue(HelperMsgNotification.global_active_notifications.contains(group));
        HelperMsgNotification.global_active_notifications.remove(group);

        // A member and the author hand it over, NGC hands it over once more, and a member relays its id and words
        // under the key of another member, a copy kept already under another key (#89).
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(AUTHOR, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        comesLive(AUTHOR, TEXT_ID, WORDS);
        handOver(RELAY, LEGACY_KEY, TEXT_ID, ts, "Birch", WORDS);

        final List<Tox.Sent> receipts = Tox.receipts(1);
        assertEquals(1, receipts.size());
        assertEquals(AUTHOR, receipts.get(0).peer);
        assertEquals(hexId(TEXT_ID), receipts.get(0).messageId());
        assertEquals(live.id, only(TEXT_ID).id);
        assertFalse(HelperMsgNotification.global_active_notifications.contains(group));
    }

    @Test
    public void a_text_only_the_history_brought_and_nobody_proved_gets_no_receipt() throws Exception
    {
        // An author who signs, and one whose key went stale: it was announced last a day and an hour ago.
        Tox.member(STALE, STALE_KEY, "Stale");
        final long now = System.currentTimeMillis();
        HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, STALE_KEY),
                                 NgcHskDirectory.encode(new NgcHskDirectory.Record(STALE_HSK, now - 26 * HOUR_MS,
                                                                                   now - 25 * HOUR_MS)));
        final String staleWords = "Who keeps the key of the hall?";

        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY_TWO, AUTHOR_KEY, TEXT_ID, ts, "Ample", WORDS);
        handOver(RELAY, STALE_KEY, STALE_TEXT_ID, ts, "Stale", staleWords);
        handOver(RELAY_TWO, STALE_KEY, STALE_TEXT_ID, ts, "Stale", staleWords);

        // Each row names nobody ("Author not confirmed"), the stale key's by KQ-03, and neither gets a receipt.
        assertEquals(UNATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        assertEquals(UNATTRIBUTED, only(STALE_TEXT_ID).TRIFA_SYNC_TYPE);
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, only(STALE_TEXT_ID)));
        assertTrue(Tox.receipts(0).isEmpty());
    }

    @Test
    public void a_row_its_author_proves_without_coming_live_gets_no_receipt_until_the_live_copy_comes()
            throws Exception
    {
        // Proved by the author's signed copy; the member relayed it a second after it was sent.
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts + 1L, "Ample", WORDS);
        signedCopy(AUTHOR, TEXT_ID, ts, WORDS, GOOD_SIGNATURE);
        assertEquals(ATTRIBUTED, only(TEXT_ID).TRIFA_SYNC_TYPE);
        // Proved by the author handing its own copy over.
        final String other = "Bring the books along";
        handOver(RELAY, AUTHOR_KEY, OTHER_ID, ts, "Ample", other);
        handOver(AUTHOR, AUTHOR_KEY, OTHER_ID, ts, "Ample", other);
        assertEquals(ATTRIBUTED, only(OTHER_ID).TRIFA_SYNC_TYPE);
        // The name, and no receipt, as on iOS: a signed copy records a verdict, the dedup a sync confirmation.
        assertTrue(Tox.receipts(0).isEmpty());

        comesLive(AUTHOR, TEXT_ID, WORDS);
        comesLive(AUTHOR, OTHER_ID, other);

        final List<Tox.Sent> receipts = Tox.receipts(2);
        assertEquals(2, receipts.size());
        final List<String> ids = new ArrayList<>();
        for (final Tox.Sent receipt : receipts)
        {
            assertEquals(AUTHOR, receipt.peer);
            ids.add(receipt.messageId());
        }
        Collections.sort(ids);
        assertEquals(Arrays.asList(hexId(TEXT_ID), hexId(OTHER_ID)), ids);
        assertEquals(1, rows(TEXT_ID).size());
        assertEquals(1, rows(OTHER_ID).size());
    }

    // ---- the author's signature of a text, 02 51 (task 40, DESIGN-ngc-signed-history-sync.md section 11) ----

    @Test
    public void a_text_that_came_live_keeps_its_authors_signature_which_a_serve_sends_as_the_authors_copy()
    {
        comesLive(AUTHOR, TEXT_ID, WORDS);
        liveSignature(AUTHOR, TEXT_ID, ts, GOOD_SIGNATURE);
        final GroupMessage row = only(TEXT_ID);
        assertEquals(ts, row.author_sig_ts);
        assertEquals(NgcHskStore.toHex(GOOD_SIGNATURE), row.author_sig);

        // A serve of the row to a member sends the author's signed copy (right before the unsigned one, as the serves
        // call it): the author's key, the id, the kept time and signature, the words and the name the 01 02 carries.
        assertEquals(NgcSignedHistory.SIGNED_COPY_SENT, NgcSignedHistory.sendSignedTextTo(group, RELAY_KEY, row));
        final List<Tox.Sent> copies = Tox.signedCopies();
        assertEquals(1, copies.size());
        assertEquals(RELAY, copies.get(0).peer);
        final NgcHistSigParser.SignedText st = NgcHistSigParser.parseSignedText(copies.get(0).data,
                                                                               copies.get(0).data.length);
        assertNotNull(st);
        assertArrayEquals(HelperGeneric.hex_to_bytes(AUTHOR_KEY), st.authorPub);
        assertArrayEquals(bigEndian(TEXT_ID), st.msgId);
        assertEquals(ts, st.timestamp);
        assertArrayEquals(GOOD_SIGNATURE, st.signature);
        assertEquals(WORDS, new String(st.textUtf8, StandardCharsets.UTF_8));
        assertArrayEquals(Arrays.copyOf(HelperGroup.history_sync_name_field(HelperGroup.history_sync_author_name(row)),
                                        NgcHistSigParser.PEERNAME_SIZE), st.peerNameRaw);
        assertTrue(new String(st.peerNameRaw, StandardCharsets.UTF_8).startsWith("Ample"));

        // A member's text that came without one has no signed copy to send, as before.
        comesLive(LEGACY, LEGACY_TEXT_ID, LEGACY_WORDS);
        assertEquals(NgcSignedHistory.SIGNED_COPY_NONE,
                     NgcSignedHistory.sendSignedTextTo(group, RELAY_KEY, only(LEGACY_TEXT_ID)));
        assertEquals(1, Tox.signedCopies().size());
    }

    @Test
    public void a_text_a_member_serves_with_its_authors_kept_signature_is_named_here()
    {
        // On the member that serves it: the author's text with the signature the author sent with it.
        final GroupMessage served = synced(AUTHOR_KEY, TEXT_ID, ts, WORDS);
        served.author_sig_ts = ts;
        served.author_sig = NgcHskStore.toHex(GOOD_SIGNATURE);
        final byte[] copy = NgcSignedHistory.buildKeptSignedText(served);
        assertNotNull(copy);

        // Here: that member's signed copy, the author is away, then its unsigned copy with the time it received it.
        NgcSignedHistory.handleIncomingSignedText(Tox.group, RELAY, copy, copy.length);
        handOver(RELAY, AUTHOR_KEY, TEXT_ID, ts + 3L, "Ample", WORDS);
        final GroupMessage row = only(TEXT_ID);
        assertEquals(ATTRIBUTED, row.TRIFA_SYNC_TYPE);
        assertTrue(NgcSignedHistory.isAuthorVerified(row));
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(false, row, AUTHOR_KEY));
    }

    @Test
    public void an_edit_drops_the_kept_signature_and_the_signature_of_the_new_words_is_kept_again()
    {
        final String edit = "Is the lesson at six?";
        comesLive(AUTHOR, TEXT_ID, WORDS);
        liveSignature(AUTHOR, TEXT_ID, ts, GOOD_SIGNATURE);
        assertNotNull(only(TEXT_ID).author_sig);

        editsLive(AUTHOR, TEXT_ID, ts + 60L, edit);
        assertEquals(edit, only(TEXT_ID).text);
        assertNull(only(TEXT_ID).author_sig);
        assertEquals(0L, only(TEXT_ID).author_sig_ts);
        // Until the signature of the new words comes, a serve sends the row unsigned, as before.
        assertEquals(NgcSignedHistory.SIGNED_COPY_NONE,
                     NgcSignedHistory.sendSignedTextTo(group, RELAY_KEY, only(TEXT_ID)));

        liveSignature(AUTHOR, TEXT_ID, ts, GOOD_SIGNATURE);
        assertEquals(ts, only(TEXT_ID).author_sig_ts);
        assertEquals(NgcHskStore.toHex(GOOD_SIGNATURE), only(TEXT_ID).author_sig);
        // An edit that leaves the words as they are keeps it.
        editsLive(AUTHOR, TEXT_ID, ts + 120L, edit);
        assertEquals(NgcHskStore.toHex(GOOD_SIGNATURE), only(TEXT_ID).author_sig);
    }

    @Test
    public void a_signature_that_is_not_the_authors_of_that_text_is_not_kept()
    {
        comesLive(AUTHOR, TEXT_ID, WORDS);
        comesLive(LEGACY, LEGACY_TEXT_ID, LEGACY_WORDS);
        // One that does not check out.
        liveSignature(AUTHOR, TEXT_ID, ts, BAD_SIGNATURE);
        // The author's, sent by another member under a key of its own: no text of that member has the id.
        final long now = System.currentTimeMillis();
        HelperGeneric.set_g_opts(NgcHskDirectory.rowKey(group, RELAY_KEY),
                                 NgcHskDirectory.encode(new NgcHskDirectory.Record(AUTHOR_HSK, now - 7_200_000L,
                                                                                   now - 60_000L)));
        liveSignature(RELAY, TEXT_ID, ts, GOOD_SIGNATURE);
        // One of a member whose key this device never learned.
        liveSignature(LEGACY, LEGACY_TEXT_ID, ts, GOOD_SIGNATURE);

        assertNull(only(TEXT_ID).author_sig);
        assertNull(only(LEGACY_TEXT_ID).author_sig);
        assertEquals(NgcSignedHistory.SIGNED_COPY_NONE,
                     NgcSignedHistory.sendSignedTextTo(group, RELAY_KEY, only(TEXT_ID)));
    }

    @Test
    public void a_signature_that_came_before_its_text_is_kept_when_the_text_comes()
    {
        liveSignature(AUTHOR, TEXT_ID, ts, GOOD_SIGNATURE);
        assertTrue(rows(TEXT_ID).isEmpty());

        comesLive(AUTHOR, TEXT_ID, WORDS);
        assertEquals(ts, only(TEXT_ID).author_sig_ts);
        assertEquals(NgcHskStore.toHex(GOOD_SIGNATURE), only(TEXT_ID).author_sig);
    }

    // ---- what the members send ----

    /** A text of the history, unsigned (0x01 0x02), as HelperGroup.send_ngch_syncmsg puts it together. */
    private static void handOver(final long fromPeer, final String authorKey, final int msgId, final long tsSeconds,
                                 final String name, final String text)
    {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        System.arraycopy(bigEndian(msgId), 0, packet, 8, 4);
        System.arraycopy(HelperGeneric.hex_to_bytes(authorKey), 0, packet, 12, 32);
        System.arraycopy(bigEndian((int) tsSeconds), 0, packet, 44, 4);
        final byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(nameBytes, 0, packet, 48, Math.min(25, nameBytes.length));
        System.arraycopy(body, 0, packet, 73, body.length);
        HelperGroup.handle_incoming_sync_group_message(Tox.group, fromPeer, packet, packet.length);
    }

    /** The author's signed copy of a text (0x02 0x02), signed with the key the group learned for the author. */
    private static void signedCopy(final long fromPeer, final int msgId, final long tsSeconds, final String text,
                                   final byte[] signature)
    {
        final byte[] packet = NgcHistSigParser.buildSignedText(bigEndian(msgId), HelperGeneric.hex_to_bytes(AUTHOR_KEY),
                                                               tsSeconds, new byte[NgcHistSigParser.PEERNAME_SIZE],
                                                               text.getBytes(StandardCharsets.UTF_8), signature);
        assertNotNull(packet);
        NgcSignedHistory.handleIncomingSignedText(Tox.group, fromPeer, packet, packet.length);
    }

    /**
     * The author's signature of a text (0x02 0x51), as GroupLiveSignature.afterText sends it, through the group's
     * packet callback from the member toxcore names.
     */
    private static void liveSignature(final long fromPeer, final int msgId, final long tsSeconds,
                                      final byte[] signature)
    {
        final byte[] packet = GroupLiveSignature.packet(bigEndian(msgId), tsSeconds, signature);
        assertNotNull(packet);
        MainActivity.android_tox_callback_group_custom_packet_cb_method(Tox.group, fromPeer, packet, packet.length);
    }

    /** A text that comes live (toxcore's group message callback) from the member toxcore names, with the id NGC gave it. */
    private static void comesLive(final long fromPeer, final int msgId, final String text)
    {
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(Tox.group, fromPeer, 0, text, text.length(),
                                                                         msgId & 0xffffffffL, false);
    }

    /** An edit of a text (0x41), from the member toxcore names, as HelperMessageEdit.sendOwnGroupEdit builds it. */
    private static void editsLive(final long fromPeer, final int msgId, final long editSeconds, final String text)
    {
        final byte[] packet = HelperMessageEdit.buildGroupEditPacket(hexId(msgId), editSeconds, text);
        assertNotNull(packet);
        HelperMessageEdit.handleIncomingGroupEdit(Tox.group, fromPeer, packet, packet.length);
    }

    // ---- what we do with a row ----

    private static MessageReplyHelper.ReplyMeta replyTo(final Context context, final GroupMessage row)
    {
        ChatReplyPreviewController.startReplyToGroupMessage(context, row);
        final MessageReplyHelper.ParsedMessage sent =
                MessageReplyHelper.parse(ChatReplyPreviewController.composeOutgoingText("Who wrote this?"));
        assertNotNull(sent.reply);
        assertEquals("Who wrote this?", sent.bodyText);
        return sent.reply;
    }

    /** What a forward of the row puts in Saved Messages. */
    private String forward(final Context context, final GroupMessage row)
    {
        final int before = db.messages.all().size();
        MainActivity.selected_group_messages_text_only.add(row.id);
        FavoritesChatHelper.forwardSelectedGroupMessages(context);
        final List<Message> saved = db.messages.all();
        assertEquals(before + 1, saved.size());
        return saved.get(saved.size() - 1).text;
    }

    private GroupMessage live(final String authorKey, final String name, final long atMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = authorKey;
        m.tox_group_peername = name;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "Salam";
        m.sent_timestamp = atMs;
        m.rcvd_timestamp = atMs;
        return m;
    }

    /** A row the history brought, as it is stored: the author's key, the message id, the time it carries. */
    private GroupMessage synced(final String authorKey, final int msgId, final long tsSeconds, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = authorKey;
        m.tox_group_peername = "Ample";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = ATTRIBUTED;
        m.was_synced = true;
        m.message_id_tox = hexId(msgId);
        m.text = text;
        m.sent_timestamp = tsSeconds * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        return m;
    }

    /**
     * A file of the group that the history brought, stored as the phone keeps one: the key of the author it claims and
     * the name it came with, the member whose packet stored it, whether its author is proved; none of its bytes here,
     * and no path for them (the encrypted store of the phone is not in these JVM tests).
     */
    private GroupMessage file(final String authorKey, final String name, final String relayerKey, final int syncType,
                              final String fileName, final String hashByte)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = authorKey;
        m.tox_group_peername = name;
        m.tox_group_peer_pubkey_syncer_01 = relayerKey;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.TRIFA_SYNC_TYPE = syncType;
        m.was_synced = true;
        m.msg_id_hash = key(hashByte);
        m.file_name = fileName;
        m.text = fileName;
        m.filesize = 232_458L;
        m.sent_timestamp = ts * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /**
     * A text of the history, stored as the phone keeps one, as {@link #file} is: nothing of it went through the list of
     * the group's members.
     */
    private GroupMessage kept(final String authorKey, final String name, final String relayerKey, final int syncType,
                              final long sentMs)
    {
        final GroupMessage m = live(authorKey, name, sentMs);
        m.tox_group_peer_pubkey_syncer_01 = relayerKey;
        m.TRIFA_SYNC_TYPE = syncType;
        m.was_synced = true;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /**
     * The bytes of the file of the row came whole from a member that sends it (NgcGroupFileTransfer, its assembly
     * complete), and the row took them.
     */
    private void completes(final GroupMessage row)
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.msgId = HelperGeneric.hex_to_bytes(row.msg_id_hash);
        asm.groupId = group;
        asm.groupNumber = Tox.group;
        asm.peerId = RELAY;
        asm.senderPubkey = RELAY_KEY;
        asm.filename = row.file_name;
        asm.displayFilename = row.file_name;
        asm.totalSize = WHOLE_FILE_BYTES;
        HelperGroup.handle_incoming_group_file_complete(Tox.group, RELAY, asm);
        for (final GroupMessage stored : db.groupMessages.all())
        {
            if (stored.id == row.id)
            {
                assertEquals(WHOLE_FILE_BYTES, stored.filesize);
                return;
            }
        }
        throw new AssertionError("no row " + row.id);
    }

    /** The member of one of our groups the key is (GroupContactExchange.findMember), with Tox up as on a phone. */
    private static AirNewContactModel.GroupMember found(final String key)
    {
        final boolean wasUp = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        try
        {
            return GroupContactExchange.findMember(key);
        }
        finally
        {
            TrifaToxService.is_tox_started = wasUp;
        }
    }

    /** The note of the entry of a member's file of which part came before it stopped (AirFileEntry.applyGroupState). */
    private static String noteOf(final Context context, final GroupMessage m)
    {
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout body = new LinearLayout(context);
        body.setId(R.id.air_file_body);
        final TextView note = new TextView(context);
        note.setId(R.id.ft_file_progress_detail);
        // The glyph of an earlier note stands, so none is read: the drawables are not in the resources of these JVM
        // tests.
        final ColorDrawable glyph = new ColorDrawable(Color.BLACK);
        glyph.setBounds(0, 0, 1, 1);
        note.setCompoundDrawablesRelative(glyph, null, null, null);
        body.addView(note);
        row.addView(body);
        AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                ChatTransferProgressHelper.Phase.FAILED, 36_952L, m.filesize, 15, 0f, false, true));
        return String.valueOf(note.getText());
    }

    /** A zone in which this moment is noon, so that a minute before it is the same day whenever the test runs. */
    private static TimeZone noonAt(final long atMs)
    {
        final long day = 86_400_000L;
        return new SimpleTimeZone((int) (day / 2L - Math.floorMod(atMs, day)), "noon");
    }

    // ---- what is stored ----

    private List<GroupMessage> rows(final int msgId)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (hexId(msgId).equals(row.message_id_tox))
            {
                out.add(row);
            }
        }
        return out;
    }

    private GroupMessage only(final int msgId)
    {
        final List<GroupMessage> rows = rows(msgId);
        assertEquals("rows of " + hexId(msgId), 1, rows.size());
        return rows.get(0);
    }

    /** The one row of this id with these very words. */
    private GroupMessage rowWithText(final int msgId, final String text)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : rows(msgId))
        {
            if (text.equals(row.text))
            {
                out.add(row);
            }
        }
        assertEquals("rows of " + hexId(msgId) + " with these words", 1, out.size());
        return out.get(0);
    }

    /** The highest message id the gap detection heard of in this group, or null. */
    @SuppressWarnings("unchecked")
    private static Long lastSequenceNumber() throws Exception
    {
        final Field f = HelperGroup.class.getDeclaredField("last_group_tox_message_id");
        f.setAccessible(true);
        return ((Map<Long, Long>) f.get(null)).get(Tox.group);
    }

    // ---- values ----

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    private static String hexId(final int msgId)
    {
        return String.format(Locale.ROOT, "%08x", msgId);
    }

    private static String receivedAfter(final int seconds)
    {
        return "Received " + seconds + " s after it was sent";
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

    // ---- toxcore ----

    /** toxcore, as far as the receive path asks it: one group, its members, what goes out, the signature check. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final class Sent
        {
            final long peer;
            final byte[] data;

            Sent(final long peer, final byte[] data)
            {
                this.peer = peer;
                this.data = data;
            }

            boolean isReceipt()
            {
                return data.length >= 12 && data[6] == 0x01 && data[7] == 0x04;
            }

            String messageId()
            {
                return String.format(Locale.ROOT, "%02x%02x%02x%02x", data[8] & 0xff, data[9] & 0xff,
                                     data[10] & 0xff, data[11] & 0xff);
            }
        }

        static volatile long group = -1L;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> KEYS = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        private static final List<Sent> SENT = new CopyOnWriteArrayList<>();

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            KEYS.clear();
            NAMES.clear();
            SENT.clear();
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            KEYS.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        /** The member left the group: toxcore lists it no more. */
        static void leave(final long peer)
        {
            KEYS.remove(peer);
            NAMES.remove(peer);
        }

        /**
         * The delivery receipts sent (each goes from a thread of its own after 200 ms): once there are as many as
         * expected, and a while longer for any that should not have gone.
         */
        static List<Sent> receipts(final int expected) throws InterruptedException
        {
            final long until = System.currentTimeMillis() + WAIT_MS;
            while (count() < expected && System.currentTimeMillis() < until)
            {
                Thread.sleep(25L);
            }
            Thread.sleep(600L);
            final List<Sent> out = new ArrayList<>();
            for (final Sent s : SENT)
            {
                if (s.isReceipt())
                {
                    out.add(s);
                }
            }
            return out;
        }

        /** The signed copies of texts (0x02 0x02) sent so far, in order. */
        static List<Sent> signedCopies()
        {
            final List<Sent> out = new ArrayList<>();
            for (final Sent s : SENT)
            {
                if (s.data.length >= 8 && s.data[6] == 0x02 && s.data[7] == 0x02)
                {
                    out.add(s);
                }
            }
            return out;
        }

        private static int count()
        {
            int n = 0;
            for (final Sent s : SENT)
            {
                n += s.isReceipt() ? 1 : 0;
            }
            return n;
        }

        /**
         * KHANDAQ (12.12.2026, rule 38): the group has its shared state here (toxcore knows its name), so its privacy is
         * read; toxcore's public before the state came would be its default and count as unreadable.
         */
        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            return group_number == group ? "Family" : null;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (group_number != group)
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : KEYS.get(peer_id);
        }

        /** The groups we are in: this one (GroupContactExchange looks a key up in them). */
        @Implementation
        protected static long[] tox_group_get_grouplist()
        {
            return group >= 0L ? new long[]{group} : new long[0];
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return group_number == group ? KEYS.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (group_number != group)
            {
                return null;
            }
            final long[] peers = new long[KEYS.size()];
            int i = 0;
            for (final Long peer : KEYS.keySet())
            {
                peers[i++] = peer;
            }
            Arrays.sort(peers);
            return peers;
        }

        /** A peer by its key, as toxcore finds it (HelperGroup asks so for a name and for a peer it lists). */
        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key_string)
        {
            if ((group_number != group) || peer_public_key_string == null)
            {
                return -1L;
            }
            for (final Long peer : KEYS.keySet())
            {
                if (peer_public_key_string.equalsIgnoreCase(KEYS.get(peer)))
                {
                    return peer;
                }
            }
            return -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            // TOX_GROUP_ROLE_USER
            return (group_number == group && KEYS.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (group_number == group)
            {
                SENT.add(new Sent(peer_id, Arrays.copyOf(data, data_length)));
            }
            return 1;
        }

        @Implementation
        protected static int khandaq_ed25519_verify(final byte[] message, final int messageLength,
                                                    final byte[] signature, final byte[] publicKey)
        {
            return Arrays.equals(signature, GOOD_SIGNATURE) && Arrays.equals(publicKey, AUTHOR_HSK) ? 0 : -1;
        }
    }

    /**
     * Robolectric with toxcore in place: MainActivity, whose natives {@link Tox} stands in for, is instrumented, and so
     * is HelperGroup for one thing only. The receive path reads the author and the message id through
     * ByteBuffer.allocateDirect(n).array(): ART backs a direct buffer with an array, the JVM does not, so here such a
     * buffer is a heap one (no test-patched native lib: nothing of this reaches a build of the app).
     */
    public static final class Runner extends RobolectricTestRunner
    {
        public Runner(final Class<?> testClass) throws InitializationError
        {
            super(testClass);
        }

        @Override
        protected InstrumentationConfiguration createClassLoaderConfig(final FrameworkMethod method)
        {
            return new InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
                    .addInstrumentedClass(MainActivity.class.getName())
                    .addInstrumentedClass(HelperGroup.class.getName())
                    .build();
        }

        /**
         * Robolectric's clock, which an instrumented class reads for System.currentTimeMillis(), stands still at
         * its start; the receive path weighs a record's time against the wall clock (the 200 minutes a record
         * lives, how fresh a key is), as the rest of the app and this test do. So the wall clock it is.
         */
        @Override
        protected Collection<Interceptor> findInterceptors()
        {
            final MethodRef wallClock = new MethodRef(System.class, "currentTimeMillis");
            final List<Interceptor> all = new ArrayList<>();
            for (final Interceptor interceptor : super.findInterceptors())
            {
                if (!Arrays.asList(interceptor.getMethodRefs()).contains(wallClock))
                {
                    all.add(interceptor);
                }
            }
            all.add(new HeapBuffers());
            return all;
        }
    }

    /**
     * ByteBuffer.allocateDirect(n), called by an instrumented class, is ByteBuffer.allocate(n). Public, with a public
     * constructor: Robolectric makes it anew in its sandbox for each call site it links.
     */
    public static final class HeapBuffers extends Interceptor
    {
        public HeapBuffers()
        {
            super(new MethodRef(ByteBuffer.class, "allocateDirect"));
        }

        @Override
        public Function<Object, Object> handle(final MethodSignature methodSignature)
        {
            return (theClass, value, params) -> ByteBuffer.allocate((Integer) params[0]);
        }

        @Override
        public MethodHandle getMethodHandle(final String methodName, final MethodType type)
                throws NoSuchMethodException, IllegalAccessException
        {
            return MethodHandles.lookup().findStatic(ByteBuffer.class, "allocate",
                                                     MethodType.methodType(ByteBuffer.class, int.class));
        }
    }

    /**
     * The app's strings, which a unit test has no resources for (testOptions leave includeAndroidResources off):
     * read from res/values, as a phone in English shows them.
     */
    static final class AppStrings extends ContextWrapper
    {
        private static Map<Integer, String> names;
        private static Map<String, String> values;
        private final Resources resources;

        AppStrings(final Context base)
        {
            super(base);
            final Resources system = base.getResources();
            // An id that is none of the app's strings (the platform's own) goes to the resources Robolectric has.
            resources = new Resources(system.getAssets(), system.getDisplayMetrics(), system.getConfiguration())
            {
                @Override
                public String getString(final int id)
                {
                    final String text = text(id);
                    return text != null ? text : super.getString(id);
                }

                @Override
                public String getString(final int id, final Object... formatArgs)
                {
                    final String text = text(id);
                    return text != null ? String.format(Locale.ROOT, text, formatArgs) : super.getString(id, formatArgs);
                }

                @Override
                public CharSequence getText(final int id)
                {
                    final String text = text(id);
                    return text != null ? text : super.getText(id);
                }
            };
        }

        @Override
        public Resources getResources()
        {
            return resources;
        }

        static synchronized String value(final String name)
        {
            load();
            final String v = values.get(name);
            assertNotNull("no string " + name, v);
            return v;
        }

        /** The app's string with this id, null for an id that is not one. */
        private static synchronized String text(final int id)
        {
            load();
            final String name = names.get(id);
            return name == null ? null : value(name);
        }

        private static void load()
        {
            if (names != null)
            {
                return;
            }
            final Map<Integer, String> byId = new HashMap<>();
            for (final Field f : R.string.class.getFields())
            {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class)
                {
                    try
                    {
                        byId.put(f.getInt(null), f.getName());
                    }
                    catch (IllegalAccessException e)
                    {
                        throw new AssertionError(e);
                    }
                }
            }
            final Map<String, String> byName = new HashMap<>();
            final Pattern string = Pattern.compile("<string\\s+name=\"([^\"]+)\"[^>]*>(.*?)</string>", Pattern.DOTALL);
            for (final File xml : valuesFiles())
            {
                try
                {
                    final Matcher m = string.matcher(new String(Files.readAllBytes(xml.toPath()), StandardCharsets.UTF_8));
                    while (m.find())
                    {
                        byName.put(m.group(1), m.group(2).replace("\\'", "'").replace("\\\"", "\"")
                                                         .replace("&amp;", "&").replace("&lt;", "<")
                                                         .replace("&gt;", ">"));
                    }
                }
                catch (IOException e)
                {
                    throw new AssertionError(xml.getPath(), e);
                }
            }
            names = byId;
            values = byName;
        }

        private static File[] valuesFiles()
        {
            // Gradle runs unit tests from the module directory; an IDE may use the project root.
            for (final String root : new String[]{"src/main/res/values", "app/src/main/res/values"})
            {
                final File[] files = new File(root).listFiles((dir, name) -> name.endsWith(".xml"));
                if (files != null && files.length > 0)
                {
                    return files;
                }
            }
            throw new AssertionError("res/values not found from " + new File("").getAbsolutePath());
        }
    }
}
