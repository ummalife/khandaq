package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-07 and A-34, 23.12.2026; docs/SPOKEN.md sections 4 and 5): on a device, the bar of a voice
 * note that records, from the chat's own layouts (chat_voice_recording_bar, chat_voice_recording_hints) over a row of
 * the field with its microphone, bound as both chats bind it (ChatVoiceRecordingUiHelper.bind). The bar is shown,
 * locked and hidden by the helper's own calls: nothing records, the microphone of the row is a plain button with no
 * listener, and no permission is asked. TalkBack is the test's own UiAutomation, which asks for touch exploration as
 * TalkBack does: its focus is the action the framework hands a control, and what it is told is every event it gets;
 * the row under the bar is what the service reads of it. A keyboard is the window out of touch mode. The bar stands
 * in the app's first screen under a Back of its own; no profile is made, and UDP and the local network are off before
 * the app's first start. The words are the English ones of res/values, written here as a phone in English says them.
 */
@RunWith(AndroidJUnit4.class)
public class VoiceRecordingDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String RECORDING = "Recording a voice message";
    private static final String LOCKED = "Recording locked: tap the button to send";
    private static final String SEND = "Send voice message";
    private static final String PAUSE = "Pause recording";
    private static final String MIC = "Microphone";

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    @Nullable
    private LinearLayout column;
    private ChatVoiceRecordingUiHelper helper;
    private Button back;
    private EditText field;
    private ImageButton mic;
    private View send;
    private View pause;
    private View lock;
    /** The controls TalkBack's focus came to, in turn, and every announcement, as the service was told them. */
    private final List<String> told = Collections.synchronizedList(new ArrayList<>());
    private final List<String> announced = Collections.synchronizedList(new ArrayList<>());
    /** The changes of a pane the service was told: "appeared", "title" or "gone", and the first of its words. */
    private final List<String> panes = Collections.synchronizedList(new ArrayList<>());
    /** The controls a keyboard's focus came to, in turn. */
    private final List<String> keys = Collections.synchronizedList(new ArrayList<>());

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    @After
    public void asBefore()
    {
        ui.setOnAccessibilityEventListener(null);
        onMain(() -> {
            if (helper != null)
            {
                helper.hide();
            }
            if ((column != null) && (column.getParent() instanceof ViewGroup))
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            return null;
        });
        spoken(false);
        instr.setInTouchMode(true);
    }

    @Test
    public void talkbacks_focus_goes_to_send_and_back_and_the_row_under_the_bar_is_not_read()
    {
        spoken(true);
        front(false);
        give(mic);
        told.clear();
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        assertSpokenOn("the bar came over the microphone", send);
        assertEquals("Send alone was told", Collections.singletonList(SEND), told);
        final String[] covered = rowNodes();
        log("talkback: the row as the service reads it while covered: " + covered[0] + "; " + covered[1]);
        assertEquals("the microphone under the bar is not read", "none", covered[0]);
        assertEquals("the field under the bar is not read", "none", covered[1]);

        told.clear();
        onMain(() -> {
            helper.hide();
            return null;
        });
        settle();
        assertSpokenOn("the bar went from Send", mic);
        assertEquals("the microphone alone was told", Collections.singletonList(MIC), told);
        final String[] uncovered = rowNodes();
        log("talkback: the row as the service reads it again: " + uncovered[0] + "; " + uncovered[1]);
        assertEquals("the microphone read again", MIC, uncovered[0]);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    @Test
    public void a_keyboards_focus_goes_to_send_and_back()
    {
        front(true);
        assertFalse("a keyboard's window", onMain(() -> mic.isInTouchMode()));
        focusOn(mic);
        keys.clear();
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        assertKeyOn("the bar came over the microphone", send, SEND);
        keys.clear();
        onMain(() -> {
            helper.hide();
            return null;
        });
        settle();
        assertKeyOn("the bar went from Send", mic, MIC);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    @Test
    public void a_focus_elsewhere_stays_and_lock_gives_its_focus_to_pause()
    {
        spoken(true);
        front(false);
        give(back);
        told.clear();
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        assertSpokenOn("the bar came while TalkBack stood on Back", back);
        assertEquals("nothing moved TalkBack's focus", Collections.emptyList(), told);

        give(lock);
        told.clear();
        onMain(() -> {
            helper.setLockedUi(true);
            return null;
        });
        settle();
        assertSpokenOn("the recording locked from Lock", pause);
        assertEquals("Pause alone was told", Collections.singletonList(PAUSE), told);

        give(back);
        told.clear();
        onMain(() -> {
            helper.hide();
            return null;
        });
        settle();
        assertSpokenOn("the bar went while TalkBack stood on Back", back);
        assertEquals("nothing moved TalkBack's focus", Collections.emptyList(), told);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    @Test
    public void the_bar_says_the_recording_the_lock_and_again_at_the_next_show()
    {
        spoken(true);
        front(false);
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        log("pane: shown, the service was told " + panes);
        assertTrue("the pane said as it came: " + panes, panes.contains("appeared: " + RECORDING));
        panes.clear();
        onMain(() -> {
            helper.setLockedUi(true);
            return null;
        });
        settle();
        log("pane: locked, the service was told " + panes);
        assertTrue("the lock said: " + panes, panes.contains("title: " + LOCKED));
        onMain(() -> {
            helper.hide();
            return null;
        });
        settle();
        panes.clear();
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        log("pane: shown again, the service was told " + panes);
        assertTrue("said again at the next show: " + panes, panes.contains("appeared: " + RECORDING));
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    @Test
    public void cancel_and_lock_are_said_as_buttons()
    {
        front(false);
        onMain(() -> {
            helper.show();
            return null;
        });
        settle();
        for (final int id : new int[]{R.id.voice_recording_cancel, R.id.voice_recording_lock})
        {
            final AccessibilityNodeInfo node = node(id);
            log("button: " + node.getText() + " is a " + node.getClassName());
            assertEquals(String.valueOf(node.getText()), Button.class.getName(), String.valueOf(node.getClassName()));
            assertTrue(node.isClickable());
        }
    }

    /**
     * The app's first screen in front, a window of a keyboard or of a finger, and the bar of a voice note over a row
     * of the field in it, under a Back of its own; what the service gets recorded from then on.
     */
    private void front(final boolean keyboard)
    {
        instr.setInTouchMode(!keyboard);
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        assertEquals("the phone speaks English", "en", Locale.getDefault().getLanguage());
        onMain(() -> {
            final LayoutInflater inflater = LayoutInflater.from(screen);
            back = new Button(screen);
            back.setText("Back");
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(back);
            column.addView(inflater.inflate(R.layout.chat_voice_recording_hints, column, false));
            final FrameLayout emojiBar = new FrameLayout(screen);
            emojiBar.setId(R.id.emoji_bar);
            final LinearLayout input = new LinearLayout(screen);
            input.setId(R.id.emoji_bar_input);
            field = new EditText(screen);
            field.setHint("Message");
            mic = new ImageButton(screen);
            mic.setId(R.id.ml_button_recaudio);
            mic.setContentDescription(MIC);
            input.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            input.addView(mic);
            emojiBar.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
            emojiBar.addView(inflater.inflate(R.layout.chat_voice_recording_bar, emojiBar, false));
            column.addView(emojiBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            helper = ChatVoiceRecordingUiHelper.bind(emojiBar, new ChatVoiceRecordingUiHelper.RecordingActionListener()
            {
                @Override
                public void onSend()
                {
                }

                @Override
                public void onCancel()
                {
                }
            });
            // As the chat of a person draws it (MessageListActivity).
            helper.airStyle = true;
            send = column.findViewById(R.id.voice_recording_send);
            pause = column.findViewById(R.id.voice_recording_pause);
            lock = column.findViewById(R.id.voice_recording_lock);
            screen.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
                if (now != null)
                {
                    keys.add(named(now));
                }
            });
            return null;
        });
        assertNotNull("the bar binds", helper);
        settle();
        ui.setOnAccessibilityEventListener(event -> {
            // Read off the event alone: a node read here, on the app's main thread, waits for the app's own
            // (SpokenLineDeviceTest.READER).
            final int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                told.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                told.add("announcement '" + words(event) + "'");
                announced.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            {
                final int change = event.getContentChangeTypes();
                final String first = event.getText().isEmpty() ? "" : String.valueOf(event.getText().get(0));
                if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED) != 0)
                {
                    panes.add("appeared: " + first);
                }
                else if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE) != 0)
                {
                    panes.add("title: " + first);
                }
                else if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0)
                {
                    panes.add("gone");
                }
            }
        });
    }

    /** TalkBack's focus put on {@code control}, as its swipe puts it. */
    private void give(@NonNull final View control)
    {
        onMain(() -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus put on " + onMain(() -> named(control)) + "; it is on " + spokenName(),
                   onMain(control::isAccessibilityFocused));
    }

    /** A keyboard's focus put on {@code control}. */
    private void focusOn(@NonNull final View control)
    {
        onMain(control::requestFocus);
        settle();
        assertTrue("a keyboard's focus put on " + onMain(() -> named(control)) + "; it is on " + focusName(),
                   onMain(control::isFocused));
    }

    private void assertSpokenOn(@NonNull final String step, @NonNull final View control)
    {
        final String on = spokenName();
        log(step + ": TalkBack's focus on " + on + " (the service: " + serviceFocus() + "), told " + told);
        assertTrue(step + ": TalkBack's focus on " + onMain(() -> named(control)) + "; it is on " + on,
                   onMain(control::isAccessibilityFocused));
    }

    private void assertKeyOn(@NonNull final String step, @NonNull final View control, @NonNull final String alone)
    {
        log(step + ": a keyboard's focus on " + focusName() + ", went " + keys);
        assertTrue(step + ": a keyboard's focus on " + alone + "; it is on " + focusName(),
                   onMain(control::isFocused));
        assertEquals(step + ": straight there, through no other control", Collections.singletonList(alone), keys);
    }

    /**
     * The microphone and the field of the row as the service reads the window: the words of each node it would read,
     * or "none" where it reads none (no node, or a node not important for it).
     */
    @NonNull
    private String[] rowNodes()
    {
        final String[] read = new String[2];
        final int[] ids = {R.id.ml_button_recaudio, View.NO_ID};
        for (int i = 0; i < ids.length; i++)
        {
            final AccessibilityNodeInfo found = (ids[i] == View.NO_ID) ? fieldNode() : maybeNode(ids[i]);
            read[i] = ((found == null) || !found.isImportantForAccessibility()) ? "none"
                    : String.valueOf(TextUtils.isEmpty(found.getContentDescription()) ? found.getHintText()
                                                                                      : found.getContentDescription());
        }
        return read;
    }

    @Nullable
    private AccessibilityNodeInfo fieldNode()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        return (root == null) ? null : findEditable(root);
    }

    @Nullable
    private static AccessibilityNodeInfo findEditable(@NonNull final AccessibilityNodeInfo node)
    {
        if (node.isEditable() && "Message".contentEquals(String.valueOf(node.getHintText())))
        {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++)
        {
            final AccessibilityNodeInfo child = node.getChild(i);
            final AccessibilityNodeInfo found = (child == null) ? null : findEditable(child);
            if (found != null)
            {
                return found;
            }
        }
        return null;
    }

    @Nullable
    private AccessibilityNodeInfo maybeNode(final int id)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null)
        {
            return null;
        }
        for (final AccessibilityNodeInfo one : root.findAccessibilityNodeInfosByViewId(
                app.getResources().getResourceName(id)))
        {
            if (one.isVisibleToUser())
            {
                return one;
            }
        }
        return null;
    }

    @NonNull
    private AccessibilityNodeInfo node(final int id)
    {
        final AtomicReference<AccessibilityNodeInfo> found = new AtomicReference<>();
        waitFor(() -> {
            found.set(maybeNode(id));
            return found.get() != null;
        }, 10_000L);
        assertNotNull(app.getResources().getResourceEntryName(id) + ": its node", found.get());
        return found.get();
    }

    /** What TalkBack's focus stands on, as the service finds it. */
    @NonNull
    private static String serviceFocus()
    {
        final AccessibilityNodeInfo focus = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focus == null)
        {
            return "nothing";
        }
        return "'" + (TextUtils.isEmpty(focus.getContentDescription()) ? focus.getText()
                                                                         : focus.getContentDescription()) + "'";
    }

    @NonNull
    private String spokenName()
    {
        return onMain(() -> named(spokenFocus(column)));
    }

    @NonNull
    private String focusName()
    {
        return onMain(() -> named(mic.getRootView().findFocus()));
    }

    @Nullable
    private static View spokenFocus(@Nullable final View view)
    {
        if (view == null)
        {
            return null;
        }
        if (view.isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = spokenFocus(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** A control by its words: what TalkBack says of it first. */
    @NonNull
    private static String named(@Nullable final View view)
    {
        if (view == null)
        {
            return "nothing";
        }
        if (!TextUtils.isEmpty(view.getContentDescription()))
        {
            return view.getContentDescription().toString();
        }
        if ((view instanceof android.widget.TextView) && !TextUtils.isEmpty(((android.widget.TextView) view).getText()))
        {
            return ((android.widget.TextView) view).getText().toString();
        }
        return view.getClass().getSimpleName()
               + ((view.getId() == View.NO_ID) ? "" : " " + view.getResources().getResourceEntryName(view.getId()));
    }

    @NonNull
    private static String words(@NonNull final AccessibilityEvent event)
    {
        return TextUtils.isEmpty(event.getContentDescription()) ? TextUtils.join("", event.getText())
                                                                : event.getContentDescription().toString();
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private static void spoken(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        if (on)
        {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        else
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        ui.setServiceInfo(info);
        final AccessibilityManager manager = (AccessibilityManager) app.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on, 5_000L));
    }

    /** The screen at rest: the drawing done, the events sent. */
    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void log(@NonNull final String line)
    {
        Log.i(TAG, "recording " + line);
    }

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
    @Nullable
    private static Activity steady()
    {
        Activity last = null;
        long since = 0L;
        final long end = SystemClock.uptimeMillis() + 60_000L;
        while (SystemClock.uptimeMillis() < end)
        {
            final Activity now = resumed();
            if ((now == null) || (now instanceof StartMainActivityWrapper))
            {
                last = null;
            }
            else if (now != last)
            {
                last = now;
                since = SystemClock.uptimeMillis();
            }
            else if (SystemClock.uptimeMillis() - since >= 3000L)
            {
                return now;
            }
            SystemClock.sleep(250L);
        }
        return null;
    }

    @Nullable
    private static Activity resumed()
    {
        return onMain(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                return a;
            }
            return null;
        });
    }

    /**
     * What {@code what} gives on the main thread. What fails there fails the test on its own thread: a failure on the
     * main thread would end the app's process, and the run with it.
     */
    private static <T> T onMain(@NonNull final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            try
            {
                got.set(what.get());
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        if (thrown.get() != null)
        {
            throw new AssertionError("on the main thread: " + thrown.get(), thrown.get());
        }
        return got.get();
    }

    private static boolean waitFor(@NonNull final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
