package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text of PersonD that a push told
 * of stands in the chat as a row from a push, and the text that comes over Tox later, through the app's receive path as
 * it is (HelperGeneric.receive_incoming_message), takes that row: by its hash, else by its words. One row, with the
 * text's words and time, read or unread as the person had the row, and no second notification; a copy of it and the
 * relay's preview of it again put nothing. A row from a push is never the anchor of a read receipt. A delete for
 * everyone (packet 187, HelperMessageDelete.handleIncomingFriendDelete) takes the row away, and its preview puts none
 * again; one of a text that is not here changes nothing. A row whose text does not come goes once a later text of its
 * sender came two minutes ago.
 *
 * <p>The sound (docs/SOUNDS.md rules 1 and 3), through the receiver of the pushes as it is
 * (PushPreviewReceiver.present, reached by reflection) where a case needs it: with PersonD's chat on screen the push
 * shows nothing and its row rings once, as the text would have, the text that takes the row rings for nothing, and a
 * text that came before its push rings and the push puts no row; with another chat on screen the push shows its
 * notification, as before, and neither the row nor the text that takes it rings. A ring is change_msg_notification
 * telling of PersonD, which the JVM tests see as HelperMsgNotification.global_active_notifications: what it plays there
 * is its main thread's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class PushRowsReceiveTest
{
    private static final long PERSON_D = 5L;
    private static final String PERSON_D_KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final String HASH_A = "A1".repeat(32);
    private static final String HASH_B = "B2".repeat(32);
    private static final String HASH_C = "C3".repeat(32);
    private static final String HASH_D = "D4".repeat(32);
    private static final String HASH_E = "E5".repeat(32);
    private static final String HASH_F = "F6".repeat(32);
    /** A contact whose chat is on screen instead of PersonD's. */
    private static final String PERSON_E_KEY = "6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E6E";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final AtomicLong PIDS = new AtomicLong(0x7000L);

    @Rule
    public final Screens screens = new Screens();

    private InMemoryOrma db;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;
    private MessageListActivity chatBefore;
    private Context contextBefore;
    private Handler handlerBefore;
    /** The receiver's context, where a test runs the receiver (receiver()). */
    private Context context;
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appStarted = TrifaToxService.is_tox_started;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        chatBefore = MainActivity.message_list_activity;
        contextBefore = MainActivity.context_s;
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.message_list_activity = null;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        TrifaToxService.is_tox_started = true;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        HelperMsgNotification.global_active_notifications.clear();
        ReturnResendTest.Tox.reset();
        now = System.currentTimeMillis();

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
        MainActivity.message_list_activity = chatBefore;
        if (context != null)
        {
            PushPreviewStore.wipeAll(context);
        }
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
        TrifaToxService.orma = null;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        HelperMsgNotification.global_active_notifications.clear();
        ReturnResendTest.Tox.reset();
    }

    @Test
    public void a_text_a_push_told_of_takes_its_row_once_with_its_words_and_time_and_no_second_notification()
    {
        final long second = now / 1000L - 40L;
        assertEquals(PushRows.Outcome.ROW, push("See you at six", HASH_A, second, now - 20_000L));
        final Message row = only();
        assertEquals(PushRows.WHOLE, row.push_row);
        assertTrue(row.is_new);
        assertEquals(HASH_A, row.msg_idv3_hash);

        comes("See you at six", HASH_A, second);

        final Message text = only();
        assertEquals(PushRows.NONE, text.push_row);
        assertEquals("See you at six", text.text);
        assertEquals(HASH_A, text.msg_idv3_hash);
        assertEquals(second * 1000L, text.sent_timestamp);
        assertTrue("unread, as the row was", text.is_new);
        assertTrue(text.id > row.id);
        assertFalse("the push told of it: no second notification",
                    HelperMsgNotification.global_active_notifications.contains(PERSON_D_KEY));
        assertTrue("its receipt goes, as for any text", ReturnResendTest.Tox.hashes().contains(HASH_A));

        // A copy of it, and the relay's preview of it again, put nothing.
        comes("See you at six", HASH_A, second + 7L);
        assertEquals(PushRows.Outcome.HELD, push("See you at six", HASH_A, second, now - 10_000L));
        assertEquals(text.id, only().id);
        assertEquals(HASH_A, anchor());
    }

    @Test
    public void a_row_read_before_its_text_came_gives_the_text_as_read()
    {
        final long second = now / 1000L - 40L;
        push("See you at six", HASH_A, second, now - 20_000L);
        // The person opened the chat and saw it: the chat's read mark.
        db.updateMessage().tox_friendpubkeyEq(PERSON_D_KEY).is_new(false).execute();

        comes("See you at six", HASH_A, second);

        assertFalse(only().is_new);
        assertEquals(PushRows.NONE, only().push_row);
    }

    @Test
    public void a_text_no_push_told_of_comes_and_notifies_as_before()
    {
        push("See you at six", HASH_A, now / 1000L - 40L, now - 20_000L);

        comes("Peace be upon you", HASH_B, now / 1000L - 5L);

        assertEquals(2, theirs().size());
        assertTrue(HelperMsgNotification.global_active_notifications.contains(PERSON_D_KEY));
        assertEquals(1, fromPush().size());
        assertEquals("See you at six", fromPush().get(0).text);
    }

    @Test
    public void a_text_whose_push_had_no_hash_takes_its_row_by_its_words()
    {
        final long second = now / 1000L - 40L;
        assertEquals(PushRows.Outcome.ROW, push("On my way", null, second, now - 20_000L));
        assertEquals("", only().msg_idv3_hash);

        comes("On my way", HASH_C, second);

        final Message text = only();
        assertEquals(PushRows.NONE, text.push_row);
        assertEquals(HASH_C, text.msg_idv3_hash);
        assertFalse(HelperMsgNotification.global_active_notifications.contains(PERSON_D_KEY));
    }

    @Test
    public void a_text_takes_the_row_of_its_hash_whatever_words_its_preview_had()
    {
        // It was changed where it waited after its wake went.
        final long second = now / 1000L - 40L;
        push("See you at 6", HASH_A, second, now - 20_000L);

        comes("See you at six, in the courtyard", HASH_A, second);

        assertEquals("See you at six, in the courtyard", only().text);
        assertEquals(PushRows.NONE, only().push_row);
    }

    @Test
    public void a_row_from_a_push_is_never_the_anchor_of_a_read_receipt()
    {
        comes("Peace be upon you", HASH_B, now / 1000L - 100L);
        assertEquals(HASH_B, anchor());
        push("See you at six", HASH_A, now / 1000L - 40L, now - 20_000L);
        assertEquals("the row from a push is newer, and not the anchor", HASH_B, anchor());
        db.deleteFromMessage().msg_idv3_hashEq(HASH_B).execute();
        assertNull(anchor());
    }

    @Test
    public void a_delete_for_everyone_takes_the_row_away_and_its_preview_puts_none_again()
    {
        final long second = now / 1000L - 40L;
        push("See you at six", HASH_A, second, now - 20_000L);

        delete(HASH_A);

        assertTrue(theirs().isEmpty());
        assertEquals(PushRows.Outcome.MARKED, push("See you at six", HASH_A, second, now - 10_000L));
        assertTrue(theirs().isEmpty());
    }

    @Test
    public void a_delete_for_everyone_of_a_text_not_here_changes_nothing_and_no_preview_of_it_puts_a_row()
    {
        comes("Peace be upon you", HASH_B, now / 1000L - 100L);
        final List<Message> before = theirs();

        delete(HASH_D);
        // Packets that are not one: short, and of another kind.
        HelperMessageDelete.handleIncomingFriendDelete(PERSON_D, new byte[]{(byte) 187, 'K', 'Q'}, 3);
        final byte[] other = HelperMessageDelete.buildFriendDeletePacket(HASH_D, now / 1000L);
        other[1] = 'X';
        HelperMessageDelete.handleIncomingFriendDelete(PERSON_D, other, other.length);

        assertEquals(before.size(), theirs().size());
        assertEquals(before.get(0).id, theirs().get(0).id);
        assertEquals(PushRows.Outcome.MARKED, push("Deleted before it left", HASH_D, now / 1000L - 30L,
                                                   now - 5_000L));
        assertEquals(1, theirs().size());
    }

    @Test
    public void a_row_whose_text_does_not_come_goes_two_minutes_after_a_later_text_of_its_sender_came()
    {
        final long second = now / 1000L - 300L;
        push("See you at six", HASH_A, second, now - 200_000L);
        // An earlier text of theirs leaves it.
        comes("Peace be upon you", HASH_B, second - 60L);
        PushRows.sweep(System.currentTimeMillis() + PushRows.ORPHAN_MS + 1_000L);
        assertEquals(1, fromPush().size());

        // A later one, under another hash and with other words.
        comes("Where are you?", HASH_C, second + 60L);
        PushRows.sweep(System.currentTimeMillis() + PushRows.ORPHAN_MS - 30_000L);
        assertEquals("within two minutes it stays", 1, fromPush().size());
        PushRows.sweep(System.currentTimeMillis() + PushRows.ORPHAN_MS + 1_000L);
        assertTrue(fromPush().isEmpty());
        assertEquals(2, theirs().size());
    }

    /**
     * Case 1: PersonD's chat on screen, the push first. The receiver shows nothing (CHAT_OPEN), and the row it puts
     * rings once, as its text would have as it came; the relay's preview of it again puts nothing and rings for
     * nothing, nor does the text that takes the row.
     */
    @Test
    public void with_the_chat_on_screen_the_push_shows_nothing_its_row_rings_once_and_the_text_that_takes_it_does_not()
            throws Exception
    {
        receiver();
        onScreen(PERSON_D_KEY);
        final long second = now / 1000L - 5L;

        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake("Salam, I am at the door", HASH_E, second));
        assertTrue("its row rings, as its text would have", rowRang());
        assertEquals(PushRows.WHOLE, only().push_row);
        assertFalse("read: the chat is on screen", only().is_new);
        assertEquals(Collections.emptyList(), posted());

        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake("Salam, I am at the door", HASH_E, second));
        assertFalse("its preview again puts nothing and rings for nothing", rowRang());
        assertEquals(PushRows.WHOLE, only().push_row);

        HelperMsgNotification.global_active_notifications.clear();
        comes("Salam, I am at the door", HASH_E, second);
        assertEquals(PushRows.NONE, only().push_row);
        assertFalse("the text that takes it rings for nothing", rang());
    }

    /** The rules of the text's own path hold for the row: a chat muted rings for nothing, on screen too. */
    @Test
    public void with_the_chat_on_screen_muted_the_row_of_a_push_rings_for_nothing() throws Exception
    {
        db.updateFriendList().tox_public_key_stringEq(PERSON_D_KEY).muted_until(now + 3_600_000L).execute();
        onScreen(PERSON_D_KEY);

        HelperMsgNotification.global_active_notifications.clear();
        assertEquals(PushRows.Outcome.ROW, push("Salam, I am at the door", HASH_E, now / 1000L - 5L, now - 1_000L));
        assertFalse(rang());
        assertEquals(1, fromPush().size());
    }

    /**
     * Case 2: PersonD's chat on screen, the text first. It rings as before; the push that comes after it
     * puts no row and rings for nothing, one with its hash and one with its words alone.
     */
    @Test
    public void with_the_chat_on_screen_a_text_before_its_push_rings_and_the_push_puts_no_row_and_rings_for_nothing()
            throws Exception
    {
        receiver();
        onScreen(PERSON_D_KEY);
        final long second = now / 1000L - 5L;

        HelperMsgNotification.global_active_notifications.clear();
        comes("Back at nine", HASH_F, second);
        assertTrue("the text rings, as before", rang());
        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake("Back at nine", HASH_F, second));
        assertFalse("its push puts no row and rings for nothing", rowRang());

        HelperMsgNotification.global_active_notifications.clear();
        comes("Leaving now", HASH_C, second + 1L);
        assertTrue(rang());
        assertEquals(PushPreviewReceiver.Outcome.CHAT_OPEN, wake("Leaving now", null, second + 1L));
        assertFalse("a push with its words alone puts no row either", rowRang());

        assertEquals(2, theirs().size());
        assertTrue(fromPush().isEmpty());
    }

    /**
     * Case 3: another chat on screen. The receiver shows the push's notification, as before; a row that
     * goes in while PersonD's chat is not on screen rings for nothing, and neither does the text that takes it.
     */
    @Test
    public void with_another_chat_on_screen_the_push_shows_its_notification_and_neither_row_nor_text_rings()
            throws Exception
    {
        receiver();
        onScreen(PERSON_E_KEY);
        final long second = now / 1000L - 5L;

        assertEquals(PushPreviewReceiver.Outcome.SHOWN, wake("Salam, I am at the door", HASH_E, second));
        assertEquals(Collections.singletonList(HelperMsgNotification.msg_notification_tag(PERSON_D_KEY)), posted());
        assertEquals(1, fromPush().size());

        HelperMsgNotification.global_active_notifications.clear();
        assertEquals(PushRows.Outcome.ROW, push("On my way to you", HASH_F, second, now - 1_000L));
        assertFalse("a row with its chat not on screen rings for nothing", rang());
        comes("On my way to you", HASH_F, second);
        assertFalse("nor does the text that takes it", rang());
        comes("Salam, I am at the door", HASH_E, second);
        assertFalse(rang());
        assertTrue(fromPush().isEmpty());
        assertEquals(2, theirs().size());
    }

    // ---- helpers ----

    /** The receiver of the pushes as it runs: its context, the main thread's handler, this device's key, PersonD. */
    private void receiver()
    {
        context = new ForumTopicPushTest.AppWords(RuntimeEnvironment.getApplication());
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        assertNotNull(PushPreviewStore.masterKey(context));
        assertTrue(PushPreviewStore.allowSender(context, PERSON_D_KEY));
    }

    /** The chat of {@code key} on screen, as MessageListActivity is while it shows that chat. */
    private void onScreen(final String key)
    {
        final MessageListActivity chat = screens.build(MessageListActivity.class).get();
        chat.friend_pubkey = key;
        MainActivity.message_list_activity = chat;
    }

    /**
     * PersonD's preview of a text, sealed for this device as PersonD seals it, through the receiver as it is; what it
     * asks of the main thread (the chat taking the preview in, PushRows.importKept) waits for rowRang or posted.
     */
    private PushPreviewReceiver.Outcome wake(final String words, final String hash, final long second) throws Exception
    {
        final PushPreviewPayload p = PushPreviewPayload.text(words, hash, "Yucca", second);
        final byte[] key = PushPreviewCrypto.friendKey(PushPreviewStore.existingMasterKey(context),
                                                       PushPreviewCrypto.unhex(PERSON_D_KEY,
                                                                               PushPreviewCrypto.PUBLIC_KEY_BYTES));
        final Method present = PushPreviewReceiver.class.getDeclaredMethod("present", Context.class, String.class,
                                                                           String.class, String.class);
        present.setAccessible(true);
        return (PushPreviewReceiver.Outcome) present.invoke(null, context, PERSON_D_KEY,
                                                            PushPreviewCrypto.seal(key, p.toJson()),
                                                            String.format(Locale.ROOT, "%032x",
                                                                          PIDS.incrementAndGet()));
    }

    /**
     * Whether PersonD's chat rang once the main thread took in what the receiver kept and RINGS did what it was given;
     * what rang before is forgotten first.
     */
    private static boolean rowRang() throws InterruptedException
    {
        HelperMsgNotification.global_active_notifications.clear();
        shadowOf(Looper.getMainLooper()).idle();
        return rang();
    }

    /** Whether PersonD's chat rang, once RINGS did what it was given (PushRows.ringOnScreen). */
    private static boolean rang() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        PushRows.RINGS.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        return HelperMsgNotification.global_active_notifications.contains(PERSON_D_KEY);
    }

    /** The tags of the message notifications up now, once what the main thread was asked to do is done. */
    private static List<String> posted()
    {
        shadowOf(Looper.getMainLooper()).idle();
        final NotificationManager nm = RuntimeEnvironment.getApplication().getSystemService(NotificationManager.class);
        final List<String> out = new ArrayList<>();
        for (final StatusBarNotification n : nm.getActiveNotifications())
        {
            if (n.getId() == HelperMsgNotification.MSG_NOTIFICATION_ID)
            {
                out.add(n.getTag());
            }
        }
        Collections.sort(out);
        return out;
    }

    /** A text's preview from PersonD, opened, as PushRows.importKept puts it. */
    private static PushRows.Outcome push(final String words, final String hash, final long tsSeconds, final long came)
    {
        final PushPreviewPayload p = PushPreviewPayload.text(words, hash, "Yucca", tsSeconds);
        assertNotNull(p.toJson());
        return PushRows.put(PERSON_D_KEY, String.format(Locale.ROOT, "%032x", PIDS.incrementAndGet()), p,
                            p.toJson().length, came);
    }

    /** A text of PersonD over Tox, as toxcore hands it to the app. */
    private static void comes(final String words, final String hash, final long second)
    {
        HelperGeneric.receive_incoming_message(0, 0, PERSON_D, words, null, 0, null,
                                               PushPreviewCrypto.unhex(hash, 32), second);
    }

    /** A delete for everyone of PersonD (packet 187), as the lossless packet dispatcher hands it over. */
    private void delete(final String hash)
    {
        final byte[] packet = HelperMessageDelete.buildFriendDeletePacket(hash, now / 1000L);
        assertNotNull(packet);
        HelperMessageDelete.handleIncomingFriendDelete(PERSON_D, packet, packet.length);
    }

    private List<Message> theirs()
    {
        final List<Message> out = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if ((m.direction == 0) && PERSON_D_KEY.equals(m.tox_friendpubkey))
            {
                out.add(m);
            }
        }
        return out;
    }

    private List<Message> fromPush()
    {
        final List<Message> out = new ArrayList<>();
        for (final Message m : theirs())
        {
            if (PushRows.isPushRow(m))
            {
                out.add(m);
            }
        }
        return out;
    }

    private Message only()
    {
        final List<Message> rows = theirs();
        assertEquals("one row: " + rows, 1, rows.size());
        return rows.get(0);
    }

    private String anchor()
    {
        final HelperMessageSeen.Candidate newest = HelperMessageSeen.newestCandidate(db.messages.all());
        return (newest == null) ? null : newest.idHex;
    }
}
