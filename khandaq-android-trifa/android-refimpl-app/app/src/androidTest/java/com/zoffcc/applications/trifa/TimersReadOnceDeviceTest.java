package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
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
import android.widget.TextView;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility, APP-13 m3, 28.12.2026; docs/SPOKEN.md section 4): on a device, the three timers whose words
 * run since APP-13 a3b (RunningLine): the time of a video circle as it records, locked (CircleOverlay); the time of a
 * voice note as it records, locked (the chat's bar, ChatVoiceRecordingUiHelper); the state line of a call while the
 * call is up (CallStateSpeech). Each is read as TalkBack's focus comes to it, with the time it shows then, and nothing
 * is read at its seconds while the focus stays on it; the call's line says Connected once as the call comes up, and
 * Call ended as a change of its text. Nothing records and no camera opens: the overlay and the bar are shown by the
 * calls the recorder and the chat make, with no recorder; the circle's time is set ten times a second (the recorder
 * sets it once a frame, its text changing at each second), the bar's each 200 ms, as the chat sets it; the call's
 * line is the test's own with the call screen's words, as no call is made.
 * TalkBack is the test's own UiAutomation, which asks for touch exploration as TalkBack does: its focus is the action
 * the framework hands a view, and what it reads is taken from the events it is told as TalkBack takes them by its log
 * on Android 16, as TalkBackReads of the JVM tests takes them ({@link Reads}). The views stand in the app's first
 * screen; no profile is made, and UDP and the local network are off before the app's first start. The words are the
 * English ones of res/values, written here as a phone in English says them.
 */
@RunWith(AndroidJUnit4.class)
public class TimersReadOnceDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String BACK = "Back";
    private static final String STOP = "Stop";
    private static final String CALLING = "Calling";
    private static final String CONNECTED = "Connected";
    private static final String ENDED = "Call ended";
    /** The recorder's work: none, nothing records. */
    private static final CircleOverlay.Actions NONE = new CircleOverlay.Actions()
    {
        @Override
        public void stop()
        {
        }

        @Override
        public void cancel()
        {
        }

        @Override
        public void switchCamera()
        {
        }

        @Override
        public void send()
        {
        }

        @Override
        public void delete()
        {
        }
    };

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    private Activity screen;
    @Nullable
    private LinearLayout column;
    private Button back;
    @Nullable
    private ChatVoiceRecordingUiHelper helper;
    @Nullable
    private CircleOverlay overlay;
    @Nullable
    private Reads reads;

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
            if ((overlay != null) && (overlay.getParent() != null))
            {
                overlay.dismiss();
            }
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

    /**
     * The circle locked, TalkBack's focus on its time from 0:00: the time set ten times a second for six seconds; the
     * focus to Stop, the time on to 0:07, the focus back. The time is read as the focus comes to
     * it, 0:00 and 0:07, and never at a second.
     */
    @Test
    public void the_time_of_a_circle_is_read_as_talkbacks_focus_comes_to_it_and_not_at_its_seconds()
    {
        spoken(true);
        front();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, true);
            return null;
        });
        settle();
        final TextView time = onMain(() -> showing(overlay, overlay.timeText()));
        assertNotNull("the circle's time", time);
        final View stop = onMain(() -> byWords(overlay, STOP));
        assertNotNull("the circle's Stop", stop);
        listen();
        give(time);
        for (long ms = 100L; ms <= 6000L; ms += 100L)
        {
            final long elapsed = ms;
            SystemClock.sleep(100L);
            onMain(() -> {
                overlay.setElapsed(elapsed);
                return null;
            });
        }
        settle();
        give(stop);
        onMain(() -> {
            overlay.setElapsed(7000L);
            return null;
        });
        settle();
        give(time);
        assertRead("the circle's time", Arrays.asList("focus '0:00'", "focus '0:07'"));
    }

    /**
     * The bar of a voice note locked, TalkBack's focus on its time from 0:00: the time set each 200 ms, as the chat
     * sets it while it records (MessageListActivity), the same time five times a second, with a level for the wave,
     * for six seconds; the focus to Pause, the time on to 0:07, the focus back. The time is read as the focus comes to
     * it, 0:00 and 0:07, and never at a second.
     */
    @Test
    public void the_time_of_a_voice_note_is_read_as_talkbacks_focus_comes_to_it_and_not_at_its_seconds()
    {
        spoken(true);
        front();
        onMain(() -> {
            helper.show();
            helper.setLockedUi(true);
            return null;
        });
        settle();
        final View timer = onMain(() -> column.findViewById(R.id.voice_recording_timer));
        final View pause = onMain(() -> column.findViewById(R.id.voice_recording_pause));
        assertNotNull("the bar's time", timer);
        assertNotNull("the bar's Pause", pause);
        listen();
        give(timer);
        for (int tick = 1; tick <= 30; tick++)
        {
            final String shown = "0:0" + (tick / 5);
            SystemClock.sleep(200L);
            onMain(() -> {
                helper.setTimerText(shown);
                helper.addLevel(0.5f);
                return null;
            });
        }
        settle();
        give(pause);
        onMain(() -> {
            helper.setTimerText("0:07");
            return null;
        });
        settle();
        give(timer);
        assertRead("the voice note's time", Arrays.asList("focus '0:00'", "focus '0:07'"));
    }

    /**
     * The state line of a call, "Calling", TalkBack's focus on it; the call up, its timer from 0:00 and a tick a
     * second, half a second off the whole seconds after it, where Connected ends (SAYING_MS after it), so that no tick
     * meets its end; the focus to Back and back; the call's end as the call screen ends it (show_call_ended:
     * Connected's end, then its words). The line says Connected once, its time is read as the focus comes to it, 0:06,
     * and never at a tick, and Call ended is read as a change of its text.
     */
    @Test
    public void the_time_of_a_call_is_read_as_talkbacks_focus_comes_to_it_and_connected_is_said_once()
    {
        assertEquals("Connected ends at a whole second after it", 0L, CallStateSpeech.SAYING_MS % 1000L);
        spoken(true);
        final TextView line = frontLine();
        final CallStateSpeech words = onMain(() -> {
            final CallStateSpeech made = new CallStateSpeech(line, CONNECTED);
            made.state(false);
            line.setText(CALLING);
            return made;
        });
        settle();
        listen();
        give(line);
        final long up = SystemClock.uptimeMillis();
        onMain(() -> {
            words.state(true);
            line.setText("0:00");
            return null;
        });
        for (int second = 1; second <= 6; second++)
        {
            final String time = "0:0" + second;
            SystemClock.sleep(Math.max(0L, up + 500L + 1000L * second - SystemClock.uptimeMillis()));
            onMain(() -> {
                words.state(true);
                line.setText(time);
                return null;
            });
        }
        settle();
        give(back);
        give(line);
        onMain(() -> {
            words.end();
            line.setText(ENDED);
            return null;
        });
        settle();
        assertRead("the call's line",
                   Arrays.asList("focus '" + CALLING + "'", "live '" + CONNECTED + "'", "focus '0:06'",
                                 "focused '" + ENDED + "'"));
    }

    /**
     * What TalkBack reads of one view, from the events the service is told, as TalkBack takes them by its log on
     * Android 16 (TalkBackReads of the JVM tests): the view as its focus comes to it ("focus"); a change of the view
     * as a live region that tells its text or its description ("live"); a change of its description, else its text,
     * else its state, while the focus stands on it ("focused"); empty words say nothing, as a description taken off.
     * The view is the one the focus comes to first; where the focus stands, the events tell. Each node is read as its
     * event comes, where UiAutomation's listener runs, the app's main thread (as CallStateSpeechDeviceTest reads it).
     */
    private static final class Reads implements UiAutomation.OnAccessibilityEventListener
    {
        private final long t0 = SystemClock.uptimeMillis();
        private final List<String> readings = new ArrayList<>();
        /** Each event of the view, with its node as it was read then. */
        private final List<String> events = new ArrayList<>();
        @Nullable
        private AccessibilityNodeInfo watched;
        @Nullable
        private AccessibilityNodeInfo focus;

        @Override
        public void onAccessibilityEvent(final AccessibilityEvent event)
        {
            final int type = event.getEventType();
            if ((type != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                && (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))
            {
                return;
            }
            final AccessibilityNodeInfo node = event.getSource();
            if (node == null)
            {
                return;
            }
            final int what = event.getContentChangeTypes();
            synchronized (this)
            {
                if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    focus = node;
                    if (watched == null)
                    {
                        watched = node;
                    }
                }
                if (!node.equals(watched))
                {
                    return;
                }
                events.add("+" + (SystemClock.uptimeMillis() - t0) + " " + AccessibilityEvent.eventTypeToString(type)
                           + " changes=" + what + " live=" + node.getLiveRegion() + " '"
                           + text(node.getContentDescription()) + "' '" + text(node.getText()) + "'");
                if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    add("focus", shown(node));
                }
                else if ((node.getLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE)
                         && ((what & (AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                                      | AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION)) != 0))
                {
                    add("live", shown(node));
                }
                else if (node.equals(focus))
                {
                    if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                    {
                        add("focused", text(node.getContentDescription()));
                    }
                    else if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT) != 0)
                    {
                        add("focused", text(node.getText()));
                    }
                    else if (((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION) != 0)
                             && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R))
                    {
                        add("focused", text(node.getStateDescription()));
                    }
                }
            }
        }

        private void add(@NonNull final String how, @NonNull final String words)
        {
            if (!words.isEmpty())
            {
                readings.add(how + " '" + words + "'");
            }
        }

        @NonNull
        synchronized List<String> readings()
        {
            return new ArrayList<>(readings);
        }

        @NonNull
        synchronized List<String> events()
        {
            return new ArrayList<>(events);
        }

        /** What a node says as a screen reader reads it: its description, else its text. */
        @NonNull
        private static String shown(@NonNull final AccessibilityNodeInfo node)
        {
            final String description = text(node.getContentDescription());
            return description.isEmpty() ? text(node.getText()) : description;
        }

        @NonNull
        private static String text(@Nullable final CharSequence words)
        {
            return (words == null) ? "" : words.toString();
        }
    }

    /** What TalkBack reads from now on: the view its focus comes to first. */
    private void listen()
    {
        reads = new Reads();
        ui.setOnAccessibilityEventListener(reads);
    }

    /** What TalkBack read of the view, in turn, every event of it read first; then it reads nothing more. */
    private void assertRead(@NonNull final String what, @NonNull final List<String> want)
    {
        assertNotNull(reads);
        instr.waitForIdleSync();
        ui.setOnAccessibilityEventListener(null);
        final List<String> got = reads.readings();
        log(what + ": read " + got + "; its events " + reads.events());
        assertEquals(what + ": what TalkBack read of it, in turn", want, got);
    }

    /**
     * The app's first screen in front, in touch mode, and over it a Back, the row of Cancel and Lock of the bar of a
     * voice note, and the row of the field with its microphone and the bar over it, bound as both chats bind it
     * (ChatVoiceRecordingUiHelper.bind), as the chat of a person draws it.
     */
    private void front()
    {
        screen = startScreen();
        onMain(() -> {
            final LayoutInflater inflater = LayoutInflater.from(screen);
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            back = new Button(screen);
            back.setText(BACK);
            column.addView(back);
            column.addView(inflater.inflate(R.layout.chat_voice_recording_hints, column, false));
            final FrameLayout emojiBar = new FrameLayout(screen);
            emojiBar.setId(R.id.emoji_bar);
            final LinearLayout input = new LinearLayout(screen);
            input.setId(R.id.emoji_bar_input);
            final EditText field = new EditText(screen);
            field.setHint("Message");
            final ImageButton mic = new ImageButton(screen);
            mic.setId(R.id.ml_button_recaudio);
            mic.setContentDescription("Microphone");
            input.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            input.addView(mic);
            emojiBar.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
            emojiBar.addView(inflater.inflate(R.layout.chat_voice_recording_bar, emojiBar, false));
            column.addView(emojiBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.BOTTOM));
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
            if (helper != null)
            {
                helper.airStyle = true;
            }
            return null;
        });
        assertNotNull("the bar binds", helper);
        settle();
    }

    /** The app's first screen in front, in touch mode, and over it a Back and a line of the call screen's own id. */
    @NonNull
    private TextView frontLine()
    {
        screen = startScreen();
        final TextView line = onMain(() -> {
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            back = new Button(screen);
            back.setText(BACK);
            column.addView(back);
            final TextView made = new TextView(screen);
            made.setId(R.id.right_left_text_1);
            made.setText(CALLING);
            column.addView(made);
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            return made;
        });
        settle();
        return line;
    }

    @NonNull
    private static Activity startScreen()
    {
        instr.setInTouchMode(true);
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity steady = steady();
        assertNotNull("a screen of the app that stays in front", steady);
        assertEquals("the phone speaks English", "en", Locale.getDefault().getLanguage());
        return steady;
    }

    /** The text of {@code view} or of a view in it that shows {@code words}. */
    @Nullable
    private static TextView showing(@Nullable final View view, @NonNull final CharSequence words)
    {
        if (view instanceof TextView)
        {
            return TextUtils.equals(((TextView) view).getText(), words) ? (TextView) view : null;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final TextView found = showing(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    @Nullable
    private static View byWords(@Nullable final View view, @NonNull final String words)
    {
        if (view == null)
        {
            return null;
        }
        if (words.contentEquals(String.valueOf(view.getContentDescription())))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = byWords(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** TalkBack's focus put on {@code view}, as its swipe puts it, and the screen at rest after it. */
    private void give(@NonNull final View view)
    {
        onMain(() -> view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus put on " + onMain(() -> named(view)), onMain(view::isAccessibilityFocused));
    }

    /** A view by its words: what TalkBack says of it first. */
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
        if ((view instanceof TextView) && !TextUtils.isEmpty(((TextView) view).getText()))
        {
            return ((TextView) view).getText().toString();
        }
        return view.getClass().getSimpleName()
               + ((view.getId() == View.NO_ID) ? "" : " " + view.getResources().getResourceEntryName(view.getId()));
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

    /**
     * The screen at rest: the drawing done, the events sent, past the 100 ms a window keeps between two changes of its
     * content it sends.
     */
    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void log(@NonNull final String line)
    {
        Log.i(TAG, "timers " + line);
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
