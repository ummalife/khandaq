package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13 a9, docs/SPOKEN.md section 4, the third way): Retry stands under the words of an entry of ours Not
 * sent and goes as the text goes again (AirTranscript.bindState); with the person away its press takes the text out
 * of the log into the tray. The focus on Retry, TalkBack's or a keyboard's, went with it: TalkBack's to nowhere, a
 * keyboard's to the top of the screen. Now it follows the text. Where the text stays in the log, the entry takes the
 * focus before Retry goes (AirTranscript.showRetry, AirFocusKeep.handOver), and says its new state. Where it goes to
 * the tray, the place the tray shows it at takes the focus that waited for it (AirRetryFocus), within two seconds of
 * the press and with the chat in front. A Retry that stays (refused again), one gone already, an entry that shows
 * another message now, a focus that stood elsewhere and a press with no focus move nothing, and nothing is announced.
 * The entry and the tray need the app's resources, which the unit tests do not load: they are built here as their
 * layouts build them, and their wiring is read in their sources (RetryFocusWiringTest).
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): where a focus goes is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class RetryFocusTest
{
    /** The text of the entry, as the log and the tray know it. */
    private static final long ID = 41L;
    /** What the entry says, Not sent, and as it goes again. */
    private static final String NOT_SENT = "You, See you at six, 9:41 PM, not sent";
    private static final String IN_TRANSIT = "You, See you at six, 9:41 PM, in transit";

    /** A chat: a screen with a life of its own, which AirChatSpeech.open asks. */
    public static class Chat extends ComponentActivity
    {
    }

    @Rule
    public final Screens screens = new Screens();

    private ActivityController<Chat> screen;
    private AccessibilityManager accessibility;
    private LinearLayout log;
    private LinearLayout entry;
    private TextView retry;
    private TextView trayRow;
    private Button send;
    /** The controls TalkBack's focus came to, in turn, as they told it. */
    private final List<String> focused = new ArrayList<>();
    /** Every announcement of the screen. */
    private final List<String> announced = new ArrayList<>();
    /** The controls a keyboard's focus came to, in turn. */
    private final List<String> keyboard = new ArrayList<>();

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        accessibility = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
        AppLockHelper.markProcessUnlocked();
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        // Nothing waits past the test.
        idle(AirRetryFocus.FOLLOW_MS + 1L);
        AirRetryFocus.followed();
    }

    // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next
    // traversal (as AppearanceFocusTest says): where TalkBack's focus stands is read before the next one, and the
    // events tell where it went.

    // ---- the text stays in the log ----

    @Test
    public void talkbacks_focus_on_retry_goes_to_its_entry_as_the_message_leaves_not_sent()
    {
        open(true);
        spoken();
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        // As bindState does: the entry says its new state, then Retry goes.
        entry.setContentDescription(IN_TRANSIT);
        AirTranscript.showRetry(retry, entry, false, true);

        assertEquals(View.GONE, retry.getVisibility());
        assertTrue("TalkBack's focus on the entry", spokenOn(entry));
        idle(100L);
        assertEquals("the entry takes it, and no other control", List.of("the entry"), focused);
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void a_keyboards_focus_goes_the_same_way()
    {
        open(false);
        assertFalse("a keyboard's window", retry.isInTouchMode());
        assertTrue(retry.requestFocus());
        keyboard.clear();

        AirTranscript.showRetry(retry, entry, false, true);
        idle(100L);

        assertEquals(View.GONE, retry.getVisibility());
        assertTrue("Enter on Retry: the keyboard's focus on the entry", entry.isFocused());
        assertEquals("straight to the entry, through no other control", List.of("the entry"), keyboard);
        assertEquals("no TalkBack, no focus of its", List.of(), focused);
    }

    @Test
    public void a_retry_refused_again_stays_and_keeps_its_focus()
    {
        open(false);
        spoken();
        assertTrue(retry.requestFocus());
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        AirTranscript.showRetry(retry, entry, true, true);

        assertEquals(View.VISIBLE, retry.getVisibility());
        assertTrue("TalkBack's focus stays on Retry", spokenOn(retry));
        idle(100L);
        assertTrue("a keyboard's too", retry.isFocused());
        assertEquals(List.of(), focused);
        assertEquals(List.of(), keyboard);
    }

    @Test
    public void a_focus_that_stood_elsewhere_stays_there()
    {
        open(false);
        spoken();
        assertTrue(send.requestFocus());
        assertTrue(send.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        AirTranscript.showRetry(retry, entry, false, true);

        assertEquals(View.GONE, retry.getVisibility());
        assertTrue("TalkBack's focus stays on Send", spokenOn(send));
        idle(100L);
        assertTrue("a keyboard's too", send.isFocused());
        assertEquals("no control takes TalkBack's focus", List.of(), focused);
        assertEquals("nor a keyboard's", List.of(), keyboard);
    }

    /** The holder drawn for another message as the list goes on: its Retry went with the message it was for. */
    @Test
    public void an_entry_that_shows_another_message_now_takes_no_focus()
    {
        open(false);
        spoken();
        assertTrue(retry.requestFocus());
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        AirTranscript.showRetry(retry, entry, false, false);

        assertEquals(View.GONE, retry.getVisibility());
        assertFalse("TalkBack's focus not given to the entry of another message", spokenOn(entry));
        idle(100L);
        assertFalse("nor a keyboard's", entry.isFocused());
        assertEquals(List.of(), focused);
        assertFalse(keyboard.contains("the entry"));
    }

    @Test
    public void a_retry_gone_already_or_coming_back_moves_nothing()
    {
        open(false);
        spoken();
        AirTranscript.showRetry(retry, entry, false, true);
        assertEquals(View.GONE, retry.getVisibility());
        assertTrue(send.requestFocus());
        assertTrue(send.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
        keyboard.clear();

        // The same state drawn again, then Not sent again: Retry comes back, the focus where the person left it.
        AirTranscript.showRetry(retry, entry, false, true);
        assertEquals(View.GONE, retry.getVisibility());
        AirTranscript.showRetry(retry, entry, true, true);

        assertEquals(View.VISIBLE, retry.getVisibility());
        assertTrue("TalkBack's focus stays on Send", spokenOn(send));
        idle(100L);
        assertTrue("a keyboard's too", send.isFocused());
        assertEquals(List.of(), focused);
        assertEquals(List.of(), keyboard);
    }

    @Test
    public void a_fingers_tap_with_no_screen_reader_moves_nothing()
    {
        open(true);
        assertTrue("a finger's window", retry.isInTouchMode());

        AirTranscript.showRetry(retry, entry, false, true);
        idle(100L);

        assertEquals(View.GONE, retry.getVisibility());
        assertNull("no control holds a keyboard's focus", screen.get().getWindow().getDecorView().findFocus());
        assertEquals(List.of(), focused);
    }

    @Test
    public void the_same_entry_is_the_one_whose_mark_showed_the_message()
    {
        final AirConversationModel.EntryStatus failed = AirConversationModel.EntryStatus.FAILED;
        assertTrue(AirTranscript.showed(new AirTranscript.MarkState(ID, failed), ID));
        assertTrue("its Retry pressed", AirTranscript.showed(new AirTranscript.MarkState(ID, failed, true), ID));
        assertTrue("in another state", AirTranscript.showed(
                new AirTranscript.MarkState(ID, AirConversationModel.EntryStatus.TRANSIT), ID));
        assertFalse("another message", AirTranscript.showed(new AirTranscript.MarkState(ID + 1L, failed), ID));
        assertFalse("a holder that showed none", AirTranscript.showed(null, ID));
        assertFalse(AirTranscript.showed("41", ID));
    }

    // ---- the text goes to the tray, the person away ----

    @Test
    public void talkbacks_focus_on_retry_follows_its_text_to_the_tray()
    {
        open(true);
        spoken();
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();

        AirRetryFocus.pressed(retry, ID);
        assertEquals("the text waited for", ID, AirRetryFocus.followed());
        toTray();

        assertTrue("TalkBack's focus on the text's entry in the tray", spokenOn(trayRow));
        assertEquals("nothing waits any more", -1L, AirRetryFocus.followed());
        idle(100L);
        assertEquals("the tray's entry takes it, and no other control", List.of("the tray's entry"), focused);
        assertEquals("nothing announced", List.of(), announced);
    }

    @Test
    public void a_keyboards_focus_follows_it_too()
    {
        open(false);
        assertTrue(retry.requestFocus());
        keyboard.clear();

        AirRetryFocus.pressed(retry, ID);
        toTray();
        idle(100L);

        assertTrue("the keyboard's focus on the text's entry in the tray", trayRow.isFocused());
        assertEquals("taken from where the log left it", "the tray's entry", keyboard.get(keyboard.size() - 1));
        assertEquals("no TalkBack, no focus of its", List.of(), focused);
    }

    @Test
    public void the_focus_goes_to_the_text_once_and_to_no_other()
    {
        open(true);
        spoken();
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        AirRetryFocus.pressed(retry, ID);
        takeFromLog();
        focused.clear();

        AirRetryFocus.cameTo(ID + 1L, send);
        assertFalse("another text's place takes none", spokenOn(send));
        assertEquals("the text still waited for", ID, AirRetryFocus.followed());
        trayRow.setVisibility(View.VISIBLE);
        AirRetryFocus.cameTo(ID, trayRow);
        assertTrue(spokenOn(trayRow));
        AirRetryFocus.cameTo(ID, send);

        assertTrue("the second place of the text takes none", spokenOn(trayRow));
        idle(100L);
        assertEquals(List.of("the tray's entry"), focused);
    }

    @Test
    public void a_press_with_no_focus_on_retry_waits_for_nothing()
    {
        open(true);
        assertTrue("a finger's window", retry.isInTouchMode());

        AirRetryFocus.pressed(retry, ID);
        assertEquals("a finger's tap with no screen reader", -1L, AirRetryFocus.followed());
        toTray();
        idle(100L);

        assertNull("no control holds a keyboard's focus", screen.get().getWindow().getDecorView().findFocus());
        assertEquals(List.of(), focused);
    }

    @Test
    public void a_text_that_comes_past_two_seconds_takes_no_focus()
    {
        open(false);
        spoken();
        assertTrue(retry.requestFocus());
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        AirRetryFocus.pressed(retry, ID);
        takeFromLog();
        idle(AirRetryFocus.FOLLOW_MS - 100L);
        assertEquals("still waited for at the end of its time", ID, AirRetryFocus.followed());
        idle(101L);
        assertEquals("not past it", -1L, AirRetryFocus.followed());
        focused.clear();
        keyboard.clear();

        trayRow.setVisibility(View.VISIBLE);
        AirRetryFocus.cameTo(ID, trayRow);

        assertFalse("TalkBack's focus moved by nothing", spokenOn(trayRow));
        idle(100L);
        assertFalse("nor a keyboard's", trayRow.isFocused());
        assertEquals(List.of(), focused);
        assertFalse(keyboard.contains("the tray's entry"));
    }

    @Test
    public void with_the_chat_behind_another_screen_nothing_moves_then_or_after()
    {
        open(false);
        spoken();
        assertTrue(retry.requestFocus());
        assertTrue(retry.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        AirRetryFocus.pressed(retry, ID);
        takeFromLog();
        screen.pause();
        assertFalse("the chat not in front", AirChatSpeech.open(trayRow));
        focused.clear();
        keyboard.clear();

        trayRow.setVisibility(View.VISIBLE);
        AirRetryFocus.cameTo(ID, trayRow);
        assertEquals("nothing waits when the chat is back", -1L, AirRetryFocus.followed());
        screen.resume();
        AirRetryFocus.cameTo(ID, trayRow);

        assertFalse("TalkBack's focus moved by nothing", spokenOn(trayRow));
        idle(100L);
        assertFalse("nor a keyboard's", trayRow.isFocused());
        assertEquals(List.of(), focused);
        assertFalse(keyboard.contains("the tray's entry"));
    }

    /** The log takes the entry away, as the list removes the row of a text that went to the tray. */
    private void takeFromLog()
    {
        log.removeView(entry);
    }

    /** The log takes the entry away, then the tray shows the text and gives its place what waited for it. */
    private void toTray()
    {
        takeFromLog();
        trayRow.setVisibility(View.VISIBLE);
        AirRetryFocus.cameTo(ID, trayRow);
    }

    /**
     * A chat with an entry of ours Not sent in its log, as its layout builds it (air_entry_text): its words on the
     * container, which a tap and a long press open, the text under them, read through the container, and the row under
     * the text with Retry; the tray under the log with the entry of a text it is to show, not yet shown; Back over them
     * and Send under them, in a window of a finger or a keyboard. Back is the window's first control: where the
     * framework puts a keyboard's focus a control took with it as it went.
     */
    private void open(final boolean finger)
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(finger);
        screen = screens.build(Chat.class).setup();
        final Context context = screen.get();
        final Button back = new Button(context);
        back.setText("Back");
        back.setTag("Back");
        entry = new LinearLayout(context);
        entry.setOrientation(LinearLayout.VERTICAL);
        entry.setContentDescription(NOT_SENT);
        entry.setOnClickListener(v -> {
        });
        entry.setOnLongClickListener(v -> true);
        entry.setFocusable(true);
        entry.setAccessibilityDelegate(recorder("the entry"));
        entry.setTag("the entry");
        final TextView text = new TextView(context);
        text.setText("See you at six");
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        retry = new TextView(context);
        retry.setText("Not sent. Retry");
        retry.setContentDescription("Not sent. Retry. Sends the message again");
        retry.setClickable(true);
        retry.setFocusable(true);
        retry.setAccessibilityDelegate(recorder("Retry"));
        retry.setTag("Retry");
        meta.addView(retry);
        entry.addView(text);
        entry.addView(meta);
        log = new LinearLayout(context);
        log.setOrientation(LinearLayout.VERTICAL);
        log.addView(entry);
        trayRow = new TextView(context);
        trayRow.setText("9:41 PM, See you at six");
        trayRow.setClickable(true);
        trayRow.setFocusable(true);
        trayRow.setVisibility(View.GONE);
        trayRow.setAccessibilityDelegate(recorder("the tray's entry"));
        trayRow.setTag("the tray's entry");
        send = new Button(context);
        send.setText("Send");
        send.setAccessibilityDelegate(recorder("Send"));
        send.setTag("Send");
        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(back);
        root.addView(log);
        root.addView(trayRow);
        root.addView(send);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        assertTrue("the chat in front", AirChatSpeech.open(root));
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            if (now != null)
            {
                keyboard.add(String.valueOf(now.getTag()));
            }
        });
    }

    /** Each control of the screen by its name in the lists of where a focus went. */
    private View.AccessibilityDelegate recorder(final String name)
    {
        return new View.AccessibilityDelegate()
        {
            @Override
            public void sendAccessibilityEventUnchecked(@NonNull final View host,
                                                        @NonNull final AccessibilityEvent event)
            {
                if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    focused.add(name);
                }
                else if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
                {
                    announced.add(name);
                }
                super.sendAccessibilityEventUnchecked(host, event);
            }
        };
    }

    /** TalkBack on: touch exploration, as a screen reader asks it. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    private static boolean spokenOn(final View view)
    {
        return view.createAccessibilityNodeInfo().isAccessibilityFocused();
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
