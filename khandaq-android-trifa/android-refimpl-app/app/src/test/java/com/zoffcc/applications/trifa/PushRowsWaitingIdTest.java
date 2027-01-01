package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 57, docs/LONG-TEXTS.md 4.3): a text of ours that waits goes under one id, the same at every attempt and
 * every wake: its own once it has one, else the one it waits under, which its wakes carry, which it leaves with, and
 * which a delete for everyone of it names. That id is the HMAC-SHA256, under this installation's key M, of the person's
 * key, the row's id and its time; none without M. The time of a row that waits does not change: an attempt that fails,
 * a change of its words where it waits, a restart, Retry. With another M (the key lost with a reinstall) the id is
 * another, and the person's row from a push is taken by its words.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class PushRowsWaitingIdTest
{
    private static final long PERSON_D = 5L;
    private static final String PERSON_D_KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    /** A contact toxcore does not know: a delete for everyone to them waits, as for one offline. */
    private static final String AWAY_KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
    private static final byte[] LABEL = "khandaq waiting text id v1".getBytes(StandardCharsets.US_ASCII);

    private InMemoryOrma db;
    private Context context;
    private Context contextBefore;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = RuntimeEnvironment.getApplication();
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = context;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appStarted = TrifaToxService.is_tox_started;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        TrifaToxService.is_tox_started = true;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
        now = System.currentTimeMillis();
        assertNotNull(PushPreviewStore.masterKey(context));

        final FriendList personD = new FriendList();
        personD.tox_public_key_string = PERSON_D_KEY;
        personD.name = "Yucca";
        personD.TOX_CONNECTION = UDP;
        personD.TOX_CONNECTION_real = UDP;
        personD.TOX_CONNECTION_on_off = 1;
        personD.TOX_CONNECTION_on_off_real = 1;
        personD.msgv3_capability = 1;
        personD.capabilities = ToxVars.TOX_CAPABILITY_MSGV3;
        personD.is_relay = false;
        db.insertIntoFriendList(personD);
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.is_tox_started = appStarted;
        TrifaToxService.orma = null;
        MainActivity.context_s = contextBefore;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
        PushPreviewStore.wipeAll(context);
    }

    // ---- the id ----

    @Test
    public void the_id_is_the_hmac_of_the_person_the_row_and_its_time_under_the_installations_key() throws Exception
    {
        final byte[] master = PushPreviewStore.existingMasterKey(context);
        final byte[] person = PushPreviewCrypto.unhex(PERSON_D_KEY, 32);
        final String id = PushPreviewCrypto.waitingTextId(master, person, 42L, 1_798_761_600_123L);
        assertEquals(hmac(master, person, 42L, 1_798_761_600_123L), id);
        assertTrue(id, id.matches("[0-9A-F]{64}"));
        assertEquals("the same at every call", id, PushPreviewCrypto.waitingTextId(master, person, 42L,
                                                                                    1_798_761_600_123L));
        // Each of what it is made of makes another.
        assertNotEquals(id, PushPreviewCrypto.waitingTextId(master, person, 43L, 1_798_761_600_123L));
        assertNotEquals(id, PushPreviewCrypto.waitingTextId(master, person, 42L, 1_798_761_600_124L));
        assertNotEquals(id, PushPreviewCrypto.waitingTextId(master, PushPreviewCrypto.unhex(AWAY_KEY, 32), 42L,
                                                            1_798_761_600_123L));
        final byte[] another = master.clone();
        another[0] ^= 1;
        assertNotEquals(id, PushPreviewCrypto.waitingTextId(another, person, 42L, 1_798_761_600_123L));
        // Two rows written in the same millisecond.
        assertNotEquals(PushPreviewCrypto.waitingTextId(master, person, 7L, 1_798_761_600_000L),
                        PushPreviewCrypto.waitingTextId(master, person, 8L, 1_798_761_600_000L));
        // Not what anyone who knows the keys, the row and the time could make without M.
        assertNotEquals(PushPreviewCrypto.hex(PushPreviewCrypto.sha256(person, longs(42L, 1_798_761_600_123L)))
                                         .toUpperCase(Locale.ROOT), id);
        assertNotEquals(hmac(new byte[32], person, 42L, 1_798_761_600_123L), id);
    }

    @Test
    public void no_id_is_derived_without_the_secret()
    {
        final byte[] master = PushPreviewStore.existingMasterKey(context);
        final byte[] person = PushPreviewCrypto.unhex(PERSON_D_KEY, 32);
        assertNull(PushPreviewCrypto.waitingTextId(null, person, 42L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(new byte[0], person, 42L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(Arrays.copyOf(master, 31), person, 42L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(master, null, 42L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(master, Arrays.copyOf(person, 31), 42L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(master, person, 0L, 1_798_761_600_123L));
        assertNull(PushPreviewCrypto.waitingTextId(master, person, -1L, 1_798_761_600_123L));

        final Message m = db.selectFromMessage().idEq(waiting("See you at six", now - 60_000L)).toList().get(0);
        assertNotNull(PushPreviewSender.waitingTextId(m));
        PushPreviewStore.wipeAll(context);
        assertNull("without M, as on a device that never made one", PushPreviewSender.waitingTextId(m));
        assertNotNull(PushPreviewStore.masterKey(context));
        MainActivity.context_s = null;
        assertNull(PushPreviewSender.waitingTextId(m));
    }

    @Test
    public void a_text_of_ours_goes_under_its_own_id_once_it_has_one_else_the_one_it_waits_under()
    {
        final Message waits = row(waiting("See you at six", now - 60_000L));
        assertEquals(PushPreviewCrypto.waitingTextId(PushPreviewStore.existingMasterKey(context),
                                                     PushPreviewCrypto.unhex(PERSON_D_KEY, 32), waits.id,
                                                     waits.sent_timestamp), PushPreviewSender.waitingTextId(waits));
        assertEquals("", waits.msg_idv3_hash);

        final Message own = textRow(PERSON_D_KEY, "On my way", now - 50_000L, -1L);
        own.msg_idv3_hash = "ab".repeat(32);
        own.id = db.insertIntoMessage(own);
        assertEquals("AB".repeat(32), PushPreviewSender.waitingTextId(own));

        // One that left without an id, to a client without msgV3, has none to name.
        final Message left = textRow(PERSON_D_KEY, "Peace", now - 40_000L, 101L);
        left.id = db.insertIntoMessage(left);
        assertNull(PushPreviewSender.waitingTextId(left));

        final Message saved = textRow(FavoritesChatHelper.CHAT_ID, "A note", now - 30_000L, -1L);
        saved.id = db.insertIntoMessage(saved);
        assertNull(PushPreviewSender.waitingTextId(saved));

        final Message theirs = textRow(PERSON_D_KEY, "Hello", now - 20_000L, -1L);
        theirs.direction = 0;
        theirs.id = db.insertIntoMessage(theirs);
        assertNull(PushPreviewSender.waitingTextId(theirs));

        final Message file = textRow(PERSON_D_KEY, "clip1.mp4", now - 10_000L, -1L);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        file.id = db.insertIntoMessage(file);
        assertNull(PushPreviewSender.waitingTextId(file));
        assertNull(PushPreviewSender.waitingTextId(null));
    }

    // ---- the same at every attempt and every wake ----

    @Test
    public void a_waiting_text_leaves_under_the_id_its_wakes_carried_the_same_at_every_attempt()
    {
        final byte[] k = new byte[PushPreviewCrypto.KEY_BYTES];
        Arrays.fill(k, (byte) 0x3C);
        PushPreviewStore.storePeerKey(context, PERSON_D_KEY, k);
        final long sent = now - 60_000L;
        final long id = waiting("See you at six", sent);
        final String waitsUnder = PushPreviewSender.waitingTextId(row(id));
        assertNotNull(waitsUnder);

        // Its wakes, one after the other: the same id, the same event.
        final PushPreviewSender.Preview first = PushPreviewSender.forMessageWake(PERSON_D_KEY, sent);
        final PushPreviewSender.Preview second = PushPreviewSender.forMessageWake(PERSON_D_KEY, sent);
        assertNotNull(first);
        assertEquals("t:" + waitsUnder, opened(k, first).eventKey);
        assertEquals("See you at six", opened(k, first).body);
        assertEquals("t:" + waitsUnder, opened(k, second).eventKey);
        assertEquals(first.pid, second.pid);

        // toxcore refuses the first attempt; the next one goes.
        ReturnResendTest.Tox.refuse(-1L);
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(-1L, row(id).message_id);
        assertEquals(sent, row(id).sent_timestamp);
        ReturnResendTest.Tox.refuse(0L);
        TrifaToxService.resend_unsent_text_messages();

        assertEquals(List.of("See you at six"), ReturnResendTest.Tox.texts());
        assertEquals(List.of(waitsUnder), ReturnResendTest.Tox.hashes());
        final Message left = row(id);
        assertTrue(left.message_id >= 100L);
        assertEquals(waitsUnder, left.msg_idv3_hash);
        assertEquals(sent, left.sent_timestamp);
        assertEquals(waitsUnder, PushPreviewSender.waitingTextId(left));
    }

    @Test
    public void a_waiting_text_keeps_its_time_and_its_id_through_a_change_of_its_words_a_restart_and_retry()
    {
        final long sent = now - 60_000L;
        final long id = waiting("See you at six", sent);
        final String waitsUnder = PushPreviewSender.waitingTextId(row(id));

        assertEquals(HelperMessageEdit.SaveOutcome.SAVED,
                     HelperMessageEdit.saveDirectEdit(PERSON_D, row(id), "See you at seven"));
        assertEquals("See you at seven", row(id).text);
        assertEquals(sent, row(id).sent_timestamp);
        assertEquals("", row(id).msg_idv3_hash);
        assertEquals(waitsUnder, PushPreviewSender.waitingTextId(row(id)));

        // A restart reads the row and M again from where they are kept.
        final Message reread = db.selectFromMessage().idEq(id).toList().get(0);
        assertEquals(waitsUnder, PushPreviewCrypto.waitingTextId(
                PushPreviewCrypto.unhex(context.getSharedPreferences(PushPreviewStore.PREFS_MASTER,
                                                                     Context.MODE_PRIVATE)
                                               .getString(PushPreviewStore.KEY_MASTER, null), 32),
                PushPreviewCrypto.unhex(PERSON_D_KEY, 32), reread.id, reread.sent_timestamp));

        // Retry by hand, then the queue's pass: it goes under the id it waited under, with its new words.
        MessageDeliveryRetryHelper.retryDirectMessage(context, row(id));
        assertEquals(sent, row(id).sent_timestamp);
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(List.of("See you at seven"), ReturnResendTest.Tox.texts());
        assertEquals(List.of(waitsUnder), ReturnResendTest.Tox.hashes());
        assertEquals(sent, row(id).sent_timestamp);
    }

    @Test
    public void with_another_key_the_id_is_another_and_the_row_from_a_push_is_taken_by_its_words()
    {
        final long id = waiting("See you at six", now - 60_000L);
        final String before = PushPreviewSender.waitingTextId(row(id));
        // Reinstalled, or restored: M is made anew.
        PushPreviewStore.wipeAll(context);
        assertNotNull(PushPreviewStore.masterKey(context));
        final String after = PushPreviewSender.waitingTextId(row(id));
        assertNotNull(after);
        assertNotEquals(before, after);

        // On the person's device: the row from the wake under the first id, then the text under the second.
        final PushPreviewPayload p = PushPreviewPayload.text("See you at six", before, "Yucca", now / 1000L - 60L);
        assertEquals(PushRows.Outcome.ROW, PushRows.put(PERSON_D_KEY, "0a".repeat(16), p, p.toJson().length,
                                                        now - 30_000L));
        HelperGeneric.receive_incoming_message(0, 0, PERSON_D, "See you at six", null, 0, null,
                                               PushPreviewCrypto.unhex(after, 32), now / 1000L - 60L);
        int theirs = 0;
        for (final Message m : db.messages.all())
        {
            if (m.direction == 0)
            {
                theirs++;
                assertEquals(PushRows.NONE, m.push_row);
                assertEquals(after, m.msg_idv3_hash);
            }
        }
        assertEquals(1, theirs);
    }

    // ---- a delete for everyone ----

    @Test
    public void a_delete_for_everyone_of_a_text_that_never_left_names_the_id_it_waited_under()
    {
        final Message waits = textRow(AWAY_KEY, "See you at six", now - 60_000L, -1L);
        waits.id = db.insertIntoMessage(waits);
        final String waitsUnder = PushPreviewSender.waitingTextId(waits);
        assertNotNull(waitsUnder);

        HelperMessageDelete.sendOwnFriendDelete(waits);

        final String queued = HelperGeneric.get_g_opts("kqdel_f_" + AWAY_KEY);
        assertNotNull(queued);
        assertTrue(queued, queued.contains(waitsUnder));

        // One that left without an id names none, as before.
        final Message left = textRow(AWAY_KEY, "Peace", now - 50_000L, 101L);
        left.id = db.insertIntoMessage(left);
        HelperMessageDelete.sendOwnFriendDelete(left);
        assertEquals(queued, HelperGeneric.get_g_opts("kqdel_f_" + AWAY_KEY));
    }

    // ---- helpers ----

    private static String hmac(final byte[] master, final byte[] person, final long rowId, final long sentMs)
            throws Exception
    {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(master, "HmacSHA256"));
        mac.update(LABEL);
        mac.update(person);
        mac.update(longs(rowId, sentMs));
        return PushPreviewCrypto.hex(mac.doFinal()).toUpperCase(Locale.ROOT);
    }

    private static byte[] longs(final long one, final long two)
    {
        return ByteBuffer.allocate(16).putLong(one).putLong(two).array();
    }

    private static PushPreviewPayload opened(final byte[] k, final PushPreviewSender.Preview preview)
    {
        final PushPreviewPayload p = PushPreviewPayload.parse(PushPreviewCrypto.open(k, preview.sealed));
        assertNotNull(p);
        return p;
    }

    /** Our text to PersonD that has not gone: no number, no hash. */
    private long waiting(final String text, final long sentMs)
    {
        return db.insertIntoMessage(textRow(PERSON_D_KEY, text, sentMs, -1L));
    }

    private Message row(final long id)
    {
        return db.selectFromMessage().idEq(id).toList().get(0);
    }

    private static Message textRow(final String key, final String text, final long sentMs, final long messageId)
    {
        final Message m = new Message();
        m.tox_friendpubkey = key;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TEXT;
        m.read = false;
        m.is_new = false;
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.msg_version = 0;
        m.message_id = messageId;
        m.resend_count = 0;
        m.sent_push = 0;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return m;
    }
}
