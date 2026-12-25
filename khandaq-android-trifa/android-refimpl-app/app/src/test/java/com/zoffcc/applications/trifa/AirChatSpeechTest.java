package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.activity.ComponentActivity;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.DELIVERED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.FAILED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.NONE;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SEEN;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SENDING;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SENT;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.TRANSIT;
import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-10 and A-06, WCAG 4.1.3, 22.12.2026): what TalkBack is told of the open chat by itself
 * (AirChatSpeech). A message of theirs that comes while the chat is open is told once, a burst as its newest; one of
 * ours that turns Not sent is told once, and again when it stays Not sent after its Retry; nothing is told while the
 * chat is not in front, the PIN over it above all. The chat here is a screen with its list, told as the two chats tell
 * it, and what TalkBack is given is read back; the wiring of the two chats and of the bubble is read in their sources.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirChatSpeechTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** A chat: its list, and what the chats' fragments do with AirChatSpeech, which stops as they do in onPause. */
    public static class Chat extends ComponentActivity
    {
        final AirChatSpeech speech = new AirChatSpeech();
        FrameLayout list;

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            list = new FrameLayout(this);
            setContentView(list);
        }

        @Override
        protected void onPause()
        {
            super.onPause();
            speech.stop();
        }
    }

    private Application app;
    private SharedPreferences prefs;
    private ActivityController<Chat> screen;
    private Chat chat;
    private AccessibilityManager accessibility;
    private String personName;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        AppLockHelper.markProcessUnlocked();
        screen = Robolectric.buildActivity(Chat.class).setup();
        screen.windowFocusChanged(true);
        idle(0L);
        chat = screen.get();
        accessibility = ShadowAccessibilityManager.getInstance(chat);
        shadowOf(accessibility).setEnabled(true);
        personName = AirTranscript.personName;
        assertTrue("the list is in its window", chat.list.isAttachedToWindow());
        assertTrue("its chat is in front", AirChatSpeech.open(chat.list));
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
        AirTranscript.personName = personName;
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
    }

    // ---- A-10: what comes while the chat is open ----

    @Test
    public void one_of_theirs_that_comes_is_told_once_when_no_other_follows()
    {
        chat.speech.came(chat.list, "Amina: Salam");
        idle(AirChatSpeech.SETTLE_MS - 100L);
        assertEquals("it waits for another", List.of(), said());
        idle(200L);
        assertEquals(List.of("Amina: Salam"), said());
        idle(10_000L);
        assertEquals("told once", List.of("Amina: Salam"), said());
    }

    @Test
    public void a_burst_is_told_once_as_its_newest()
    {
        for (int i = 1; i <= 30; i++)
        {
            chat.speech.came(chat.list, "Yusuf: message " + i);
            idle(50L);
        }
        idle(10_000L);
        assertEquals("no queue of thirty", List.of("Yusuf: message 30"), said());
    }

    @Test
    public void two_that_come_apart_are_told_each()
    {
        chat.speech.came(chat.list, "Amina: Salam");
        idle(AirChatSpeech.SETTLE_MS + 100L);
        chat.speech.came(chat.list, "Amina: how are you?");
        idle(AirChatSpeech.SETTLE_MS + 100L);
        assertEquals(List.of("Amina: Salam", "Amina: how are you?"), said());
    }

    @Test
    public void a_burst_that_goes_on_keeps_talkback_waiting_no_longer_than_the_longest_wait()
    {
        // One every 450 ms for 4.5 s: each comes before the one before it is told. The newest is told 2 s after the
        // first not told yet: at 2000 ms the fifth (it came at 1800), at 4250 the tenth (4050), then the last.
        for (int i = 0; i <= 10; i++)
        {
            chat.speech.came(chat.list, "Yusuf: " + i);
            if (i == 4)
            {
                assertEquals(List.of(), said());
            }
            idle(450L);
        }
        idle(10_000L);
        assertEquals("three of eleven", List.of("Yusuf: 4", "Yusuf: 9", "Yusuf: 10"), said());
    }

    @Test
    public void nothing_is_told_while_the_pin_is_over_the_chat_and_what_came_under_it_never()
    {
        // The PIN comes over the chat as AppLockHelper raises it (Lock in the header of the list does the same): the
        // PIN screen starts over the chat and the gate is up. A message waits to be told at that moment.
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.savePin(app, "4590");
        chat.speech.came(chat.list, "Amina: Salam");
        AppLockHelper.lockNow(chat);
        final Intent pin = shadowOf(chat).getNextStartedActivity();
        assertNotNull(pin);
        assertEquals(PinActivity.class.getName(), pin.getComponent().getClassName());
        assertEquals(PinActivity.MODE_UNLOCK, pin.getStringExtra(PinActivity.EXTRA_MODE));
        assertTrue(AppLockHelper.isGateUp(app));
        // The moment before the system pauses the chat under the PIN: the gate holds it.
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals("nothing with the gate up", List.of(), said());
        chat.speech.came(chat.list, "Amina: are you there?");
        // The system pauses and stops the chat under the PIN screen.
        screen.pause().stop();
        assertFalse(AirChatSpeech.open(chat.list));
        // A chat under the PIN is not asked to tell what comes (its fragment is not resumed), and nothing is told if
        // one were.
        chat.speech.came(chat.list, "Amina: hello?");
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals("nothing under the PIN", List.of(), said());

        // The right PIN: the gate goes down, and the chat is in front again.
        AppLockHelper.markProcessUnlocked();
        screen.restart().resume();
        screen.windowFocusChanged(true);
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals("what came under the PIN is never told", List.of(), said());
        chat.speech.came(chat.list, "Amina: one more");
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals(List.of("Amina: one more"), said());
        AppLockHelper.clearPin(app);
    }

    @Test
    public void nothing_is_told_once_the_chat_went_away()
    {
        // Another screen over the chat, the app in the background, the screen off: the chat is paused. What waited to
        // be told is not, even when the chat is back before its time.
        chat.speech.came(chat.list, "Amina: Salam");
        screen.pause();
        screen.resume();
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals(List.of(), said());
        // What comes while it is paused is not told either.
        screen.pause();
        assertFalse(AirChatSpeech.open(chat.list));
        chat.speech.came(chat.list, "Amina: are you there?");
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals(List.of(), said());
    }

    @Test
    public void nothing_is_told_under_the_phones_lock()
    {
        final KeyguardManager keyguard = (KeyguardManager) chat.getSystemService(Context.KEYGUARD_SERVICE);
        shadowOf(keyguard).setKeyguardLocked(true);
        chat.speech.came(chat.list, "Amina: Salam");
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals(List.of(), said());
        shadowOf(keyguard).setKeyguardLocked(false);
        chat.speech.came(chat.list, "Amina: Salam");
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertEquals(List.of("Amina: Salam"), said());
    }

    @Test
    public void nothing_is_told_from_a_list_out_of_its_window()
    {
        chat.speech.came(chat.list, "Amina: Salam");
        chat.setContentView(new FrameLayout(chat));
        idle(AirChatSpeech.LONGEST_WAIT_MS);
        assertFalse(chat.list.isAttachedToWindow());
        assertFalse(AirChatSpeech.open(chat.list));
        assertEquals(List.of(), said());
    }

    @Test
    public void the_chat_tells_only_in_front_with_no_lock()
    {
        assertTrue(AirChatSpeech.mayTell(true, true, false, false));
        assertFalse("its list out of its window", AirChatSpeech.mayTell(false, true, false, false));
        assertFalse("paused: the PIN, another screen, the background",
                    AirChatSpeech.mayTell(true, false, false, false));
        assertFalse("the app's lock up or owed", AirChatSpeech.mayTell(true, true, true, false));
        assertFalse("the phone locked", AirChatSpeech.mayTell(true, true, false, true));
    }

    @Test
    public void the_words_are_asked_for_only_while_a_screen_reader_listens()
    {
        assertTrue(AirChatSpeech.listening(chat));
        shadowOf(accessibility).setEnabled(false);
        assertFalse(AirChatSpeech.listening(chat));
        assertFalse(AirChatSpeech.listening(null));
    }

    @Test
    public void what_is_told_of_theirs_is_who_and_the_words_of_their_row()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(app);
        AirTranscript.personName = "Amina";
        final Message text = theirs("Salam alaykum");
        assertEquals(NameRules.isolate("Amina") + ": Salam alaykum", AirChatSpeech.words(words, text));
        // A file that reached us says what it brings, as the row of the chat in the list does.
        final Message photo = theirs("dunes.jpg\n41586 bytes");
        photo.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertEquals(NameRules.isolate("Amina") + ": " + words.getString(R.string.media_label_photo),
                     AirChatSpeech.words(words, photo));
        // No name known: the words alone.
        AirTranscript.personName = "";
        assertEquals("Salam alaykum", AirChatSpeech.words(words, text));
    }

    @Test
    public void what_is_told_is_only_theirs_and_no_service_row()
    {
        assertTrue(AirChatSpeech.speaks(theirs("Salam")));
        final Message ours = theirs("Salam");
        ours.direction = 1;
        assertFalse("ours", AirChatSpeech.speaks(ours));
        final Message call = theirs("Missed call");
        call.resend_count = HelperCall.LOCAL_CALL_LOG_RESEND_COUNT;
        call.message_id = -1L;
        assertFalse("the row of a call", AirChatSpeech.speaks(call));
        final Message saved = theirs("kept");
        saved.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertFalse("Saved Messages", AirChatSpeech.speaks(saved));
        final Message service = theirs("line");
        service.tox_friendpubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertFalse("a service row", AirChatSpeech.speaks(service));
        assertFalse(AirChatSpeech.speaks((Message) null));

        assertTrue(AirChatSpeech.speaks(member("Salam")));
        final GroupMessage ourInGroup = member("Salam");
        ourInGroup.direction = 1;
        assertFalse("ours", AirChatSpeech.speaks(ourInGroup));
        final GroupMessage synced = member("from before");
        synced.was_synced = true;
        assertFalse("history a member kept", AirChatSpeech.speaks(synced));
        final GroupMessage line = member("Yusuf joined");
        line.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        assertFalse("a service line", AirChatSpeech.speaks(line));
        assertFalse(AirChatSpeech.speaks((GroupMessage) null));
    }

    // ---- A-06: one of ours that is not sent ----

    @Test
    public void one_of_ours_that_turns_not_sent_on_the_screen_is_told_and_one_drawn_so_is_not()
    {
        final long id = 7L;
        for (final AirConversationModel.EntryStatus shown : new AirConversationModel.EntryStatus[]{
                TRANSIT, SENDING, SENT, DELIVERED, SEEN})
        {
            assertTrue(shown + " to Not sent", AirTranscript.turnsNotSent(new AirTranscript.MarkState(id, shown), id,
                                                                          FAILED));
        }
        assertFalse("drawn again, Not sent already", AirTranscript.turnsNotSent(new AirTranscript.MarkState(id, FAILED),
                                                                                id, FAILED));
        assertFalse("drawn anew", AirTranscript.turnsNotSent(null, id, FAILED));
        assertFalse("a holder that showed another message",
                    AirTranscript.turnsNotSent(new AirTranscript.MarkState(id + 1, SENDING), id, FAILED));
        assertFalse("no mark before", AirTranscript.turnsNotSent(new AirTranscript.MarkState(id, NONE), id, FAILED));
        assertFalse("sent", AirTranscript.turnsNotSent(new AirTranscript.MarkState(id, SENDING), id, SENT));
    }

    @Test
    public void one_that_stays_not_sent_after_its_retry_is_told_again()
    {
        final long id = 7L;
        final ImageView mark = new ImageView(chat);
        mark.setTag(R.id.air_entry_status, new AirTranscript.MarkState(id, FAILED));
        AirTranscript.retried(mark, id);
        assertTrue(AirTranscript.turnsNotSent(mark.getTag(R.id.air_entry_status), id, FAILED));
        // Only Not sent takes the press, and only for its own message.
        mark.setTag(R.id.air_entry_status, new AirTranscript.MarkState(id, SENDING));
        AirTranscript.retried(mark, id);
        assertFalse(((AirTranscript.MarkState) mark.getTag(R.id.air_entry_status)).retried);
        mark.setTag(R.id.air_entry_status, new AirTranscript.MarkState(id + 1, FAILED));
        AirTranscript.retried(mark, id);
        assertFalse(((AirTranscript.MarkState) mark.getTag(R.id.air_entry_status)).retried);
    }

    @Test
    public void not_sent_is_told_once_laid_out_while_the_chat_is_in_front()
    {
        AirChatSpeech.notSent(chat.list, "not sent, Salam");
        assertEquals("not while the list lays itself out", List.of(), said());
        idle(0L);
        assertEquals(List.of("not sent, Salam"), said());

        // Under the PIN, nothing.
        screen.pause().stop();
        AirChatSpeech.notSent(chat.list, "not sent, again");
        idle(0L);
        assertEquals(List.of("not sent, Salam"), said());
    }

    @Test
    public void not_sent_says_it_and_the_start_of_the_words()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(app);
        final String failed = words.getString(R.string.air_delivery_failed);
        assertEquals(failed + ", Salam alaykum", AirChatSpeech.notSentWords(words, "Salam alaykum"));
        assertEquals(failed, AirChatSpeech.notSentWords(words, ""));
        final StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 40; i++)
        {
            longText.append("word ");
        }
        final String told = AirChatSpeech.notSentWords(words, longText);
        assertTrue(told, told.length() <= failed.length() + 2 + ChatListUiHelper.PREVIEW_MAX_CHARS);
    }

    // ---- the wiring ----

    @Test
    public void the_two_chats_tell_what_comes_while_they_are_open_and_stop_when_they_go()
    {
        final String person = read(JAVA + "MessageListFragment.java");
        final String personAdd = bare(body(person, "synchronized void add_message(final Message m,"));
        assertInOrder(personAdd,
                      "finalStringsaid=(is_real_new_message&&(list!=null)&&AirChatSpeech.speaks(m)"
                      + "&&AirChatSpeech.listening(list.getContext()))?AirChatSpeech.words(list.getContext(),m):null;",
                      "RunnablemyRunnable=",
                      "finalintrows_before=adapter.getItemCount();adapter.add_item(m);",
                      "if(missed){return;}",
                      "if((said!=null)&&(adapter.getItemCount()>rows_before)&&isResumed()&&is_of_open_chat(m))"
                      + "{speech.came(listingsView,said);}");
        assertTrue(bare(body(person, "public void onPause()")).contains("TheirVideosAskedFor.away();speech.stop();"));

        final String group = read(JAVA + "GroupMessageListFragment.java");
        final String groupAdd = bare(body(group, "synchronized void add_message(final GroupMessage m)"));
        assertInOrder(groupAdd,
                      "finalStringsaid=((list!=null)&&AirChatSpeech.speaks(m)&&AirChatSpeech.listening("
                      + "list.getContext()))?AirChatSpeech.words(list.getContext(),m):null;",
                      "RunnablemyRunnable=",
                      "finalintrows_before=adapter.getItemCount();adapter.add_item(m);",
                      "if(missed){return;}",
                      "if((said!=null)&&(adapter.getItemCount()>rows_before)&&isResumed()){speech.came(listingsView,"
                      + "said);}");
        assertTrue(bare(body(group, "public void onPause()")).contains("TheirVideosAskedFor.away();speech.stop();"));
    }

    @Test
    public void the_bubble_tells_not_sent_from_its_mark_and_its_retry_marks_the_press()
    {
        final String state = bare(body(read(JAVA + "AirTranscript.java"), "private static void bindState("));
        assertInOrder(state,
                      "finalAirConversationModel.EntryStatusstatus=statusOf(m);",
                      "finalbooleannotSent=turnsNotSent(views.mark.getTag(R.id.air_entry_status),m.id,status);",
                      "showMark(views.mark,status,m.id,views.metaFill);",
                      "views.retry.setOnClickListener(failed?v->{retried(views.mark,m.id);"
                      + "AirRetryFocus.pressed(v,m.id);AirChatPanel.retryEntry(v.getContext(),m);}:null);",
                      "finalCharSequenceshown=views.text.getText();",
                      "if(notSent){AirChatSpeech.notSent(views.mark,AirChatSpeech.notSentWords(context,shown));}");
    }

    @Test
    public void the_words_are_the_rows_and_the_chat_is_asked_as_the_lock_and_the_screen_say()
    {
        final String speech = bare(read(JAVA + "AirChatSpeech.java"));
        assertTrue(speech.contains("returnChatListUiHelper.air_group_preview(context,m);"));
        // The lock as a toast asks it (SEC-01, docs/DESIGN-spaces.md 7.1): LockHoldsWordsTest.
        assertTrue(speech.contains("((LifecycleOwner)screen).getLifecycle().getCurrentState().isAtLeast("
                                   + "Lifecycle.State.RESUMED),ToastGate.holdsWords(screen),"
                                   + "keyguard==null||keyguard.isKeyguardLocked());"));
        // One way to tell, as the unread mark and the end of a call tell.
        assertTrue(speech.contains("chatList.announceForAccessibility(said);"));
        assertTrue(speech.contains("view.announceForAccessibility(said);"));
    }

    // ---- helpers ----

    private static Message theirs(final String text)
    {
        final Message m = new Message();
        m.id = 11L;
        m.direction = 0;
        m.tox_friendpubkey = "A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id = 0L;
        m.text = text;
        return m;
    }

    private static GroupMessage member(final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = 12L;
        m.direction = 0;
        m.tox_group_peer_pubkey = "B1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4E5F6A1B2";
        m.tox_group_peername = "Yusuf";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        return m;
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private List<String> said()
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : shadowOf(accessibility).getSentAccessibilityEvents())
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                words.add(String.valueOf(event.getText().get(0)));
            }
        }
        return words;
    }
}
