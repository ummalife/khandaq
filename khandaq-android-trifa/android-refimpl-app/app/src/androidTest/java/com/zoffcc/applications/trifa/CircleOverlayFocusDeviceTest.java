package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Dialog;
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
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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
import java.io.File;
import java.io.IOException;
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
 * KHANDAQ (accessibility, APP-13 a6, 24.12.2026; docs/SPOKEN.md sections 4 and 5): on a device, the overlay of a video
 * message (CircleOverlay) over a row of the field with its camera button, shown held, locked, ending, in its preview
 * and gone by the calls the recorder makes (CircleRecorder: show, lock, end, finished, close). Nothing records and no
 * camera opens: no recorder runs, the camera button of the row is a plain button with no listener, the preview's file
 * is an empty one of the test's own, which plays nothing, and no permission is asked. And Brightness of a full-screen
 * code (AirQrFullScreen.showAppearance), clicked as TalkBack clicks it. TalkBack is the test's own UiAutomation, which
 * asks for touch exploration as TalkBack does: its focus is the action the framework hands a control, and what it is
 * told is every event it gets. A keyboard is the window out of touch mode. The overlay stands in the app's first
 * screen, over a Back of the test's own; no profile is made, and UDP and the local network are off before the app's
 * first start. The words are the English ones of res/values, written here as a phone in English says them.
 */
@RunWith(AndroidJUnit4.class)
public class CircleOverlayFocusDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String CAMERA = "Record a video message";
    private static final String STOP = "Stop";
    private static final String SEND = "Send";
    private static final String BRIGHTNESS = "Brightness";
    /** What the full-screen code shows: any text, no link the test opens. */
    private static final String CODE = "khandaq-device-test";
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
    private ImageButton camera;
    @Nullable
    private CircleOverlay overlay;
    @Nullable
    private Dialog dialog;
    @Nullable
    private File preview;
    /** The controls TalkBack's focus came to, in turn, as the service was told them. */
    private final List<String> told = Collections.synchronizedList(new ArrayList<>());
    /** The events of a keyboard's focus the service was told, by the words of their control. */
    private final List<String> focused = Collections.synchronizedList(new ArrayList<>());
    private final List<String> announced = Collections.synchronizedList(new ArrayList<>());
    /** The events of a click the service was told, by the words of their control. */
    private final List<String> clicks = Collections.synchronizedList(new ArrayList<>());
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
            if ((overlay != null) && (overlay.getParent() != null))
            {
                overlay.dismiss();
            }
            if (dialog != null)
            {
                dialog.dismiss();
            }
            if ((column != null) && (column.getParent() instanceof ViewGroup))
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            return null;
        });
        if (preview != null)
        {
            assertTrue("the preview's file of the test taken away", !preview.exists() || preview.delete());
        }
        spoken(false);
        instr.setInTouchMode(true);
    }

    /**
     * TalkBack's focus on the camera button: held, the overlay leaves it there; locked, it goes to Stop; at the
     * preview, which comes after the ending, to Send in Stop's place; as the overlay goes, back to the camera button.
     * Each control the focus comes to is told alone, and no control tells a keyboard's focus.
     */
    @Test
    public void talkbacks_focus_goes_from_the_camera_button_to_stop_to_send_and_back()
    {
        spoken(true);
        front(false);
        give(camera);
        told.clear();
        focused.clear();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            return null;
        });
        settle();
        assertSpokenOn("held, the overlay over the camera button", camera);
        assertEquals("held, nothing was told", Collections.emptyList(), told);

        onMain(() -> {
            overlay.setLocked();
            return null;
        });
        settle();
        assertSpokenOn("locked", inOverlay(STOP));
        assertEquals("locked: Stop alone was told", Collections.singletonList(STOP), told);

        told.clear();
        final File file = previewFile();
        onMain(() -> {
            overlay.setEnding();
            overlay.showPreview(file);
            return null;
        });
        settle();
        assertSpokenOn("the preview", inOverlay(SEND));
        assertEquals("the preview: Send alone was told", Collections.singletonList(SEND), told);

        told.clear();
        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertSpokenOn("the overlay gone", camera);
        assertEquals("the overlay gone: the camera button alone was told", Collections.singletonList(CAMERA), told);
        assertEquals("no control told a keyboard's focus", Collections.emptyList(), focused);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * TalkBack's focus elsewhere, on Back over the row: the overlay held, locked, in its preview and gone leaves it
     * there. Nothing is told, and neither Stop nor Send tells a keyboard's focus that went nowhere.
     */
    @Test
    public void a_focus_elsewhere_stays_and_no_control_of_the_overlay_tells_a_focus()
    {
        spoken(true);
        front(false);
        give(back);
        told.clear();
        focused.clear();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            overlay.setLocked();
            return null;
        });
        settle();
        assertSpokenOn("locked while TalkBack stood on Back", back);
        assertEquals("locked: nothing moved TalkBack's focus", Collections.emptyList(), told);
        assertEquals("locked: no event of a keyboard's focus", Collections.emptyList(), focused);

        final File file = previewFile();
        onMain(() -> {
            overlay.setEnding();
            overlay.showPreview(file);
            return null;
        });
        settle();
        assertSpokenOn("the preview while TalkBack stood on Back", back);
        assertEquals("the preview: nothing moved TalkBack's focus", Collections.emptyList(), told);
        assertEquals("the preview: no event of a keyboard's focus", Collections.emptyList(), focused);

        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertSpokenOn("the overlay gone while TalkBack stood on Back", back);
        assertEquals("gone: nothing moved TalkBack's focus", Collections.emptyList(), told);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * A keyboard's focus on the camera button: locked, it goes straight to Stop; the overlay gone from there, as at
     * Cancel, it comes straight back to the camera button.
     */
    @Test
    public void a_keyboards_focus_goes_from_the_camera_button_to_stop_and_back()
    {
        front(true);
        assertFalse("a keyboard's window", onMain(() -> camera.isInTouchMode()));
        focusOn(camera);
        keys.clear();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            return null;
        });
        settle();
        assertEquals("held: the keyboard's focus stays", Collections.emptyList(), keys);
        onMain(() -> {
            overlay.setLocked();
            return null;
        });
        settle();
        assertKeyOn("locked", inOverlay(STOP), STOP);
        keys.clear();
        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertKeyOn("the overlay gone from Stop", camera, CAMERA);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * Brightness clicked as TalkBack clicks it: each click is one event of a click, the system's, and turns the switch
     * and the window's brightness, on and then off.
     */
    @Test
    public void a_click_of_brightness_is_one_event_of_a_click_and_turns_the_switch()
    {
        spoken(true);
        front(false);
        onMain(() -> {
            dialog = AirQrFullScreen.showAppearance(screen, CODE);
            return null;
        });
        assertNotNull("the full-screen code opens", dialog);
        settle();
        final float[] want = {WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL,
                              WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE};
        for (int i = 0; i < want.length; i++)
        {
            final boolean on = (i == 0);
            final AccessibilityNodeInfo node = brightness();
            clicks.clear();
            assertTrue("Brightness takes the click", node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            settle();
            log("brightness: clicked " + (on ? "on" : "off") + ", the service was told the clicks " + clicks);
            assertEquals("one event of a click, the system's", Collections.singletonList(BRIGHTNESS), clicks);
            final AccessibilityNodeInfo after = brightness();
            assertTrue("Brightness is a switch", after.isCheckable());
            assertEquals("the switch " + (on ? "on" : "off"), on, after.isChecked());
            final float level = onMain(() -> dialog.getWindow().getAttributes().screenBrightness);
            assertEquals("the window's brightness", want[i], level, 0.0001f);
        }
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * The app's first screen in front, a window of a keyboard or of a finger, and over it a Back and a row of the
     * field with its camera button; what the service gets recorded from then on.
     */
    private void front(final boolean keyboard)
    {
        instr.setInTouchMode(!keyboard);
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        assertEquals("the phone speaks English", "en", Locale.getDefault().getLanguage());
        onMain(() -> {
            back = new Button(screen);
            back.setText("Back");
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(back);
            final FrameLayout emojiBar = new FrameLayout(screen);
            emojiBar.setId(R.id.emoji_bar);
            final LinearLayout input = new LinearLayout(screen);
            final EditText field = new EditText(screen);
            field.setHint("Message");
            camera = new ImageButton(screen);
            camera.setId(R.id.ml_button_recaudio);
            camera.setContentDescription(CAMERA);
            input.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            input.addView(camera);
            emojiBar.addView(input, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
            column.addView(emojiBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.BOTTOM));
            screen.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
                if (now != null)
                {
                    keys.add(named(now));
                }
            });
            return null;
        });
        settle();
        ui.setOnAccessibilityEventListener(event -> {
            // Read off the event alone: a node read here, on the app's main thread, waits for the app's own
            // (SpokenLineDeviceTest.READER).
            final int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                told.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED)
            {
                focused.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_VIEW_CLICKED)
            {
                clicks.add(words(event));
            }
            else if (type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                announced.add(words(event));
            }
        });
    }

    /** An empty file of the test's own for the preview: the player finds nothing in it to play. */
    @NonNull
    private File previewFile()
    {
        preview = new File(app.getCacheDir(), "kq-circle-device-test.mp4");
        try
        {
            assertTrue("the preview's file of the test", preview.exists() || preview.createNewFile());
        }
        catch (IOException e)
        {
            throw new AssertionError("the preview's file of the test: " + e, e);
        }
        return preview;
    }

    /** The control of the overlay with {@code words}, as TalkBack names it. */
    @NonNull
    private View inOverlay(@NonNull final String words)
    {
        final View found = onMain(() -> byWords(overlay, words));
        assertNotNull("the overlay's " + words, found);
        return found;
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

    /** Brightness of the full-screen code, as the service finds it in the window in front. */
    @NonNull
    private AccessibilityNodeInfo brightness()
    {
        final AtomicReference<AccessibilityNodeInfo> found = new AtomicReference<>();
        waitFor(() -> {
            final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null)
            {
                return false;
            }
            for (final AccessibilityNodeInfo one : root.findAccessibilityNodeInfosByText(BRIGHTNESS))
            {
                if (one.isVisibleToUser() && one.isClickable()
                    && BRIGHTNESS.contentEquals(String.valueOf(one.getContentDescription())))
                {
                    found.set(one);
                    return true;
                }
            }
            return false;
        }, 10_000L);
        assertNotNull("Brightness in the window in front", found.get());
        return found.get();
    }

    /** TalkBack's focus put on {@code control}, as its swipe puts it. */
    private void give(@NonNull final View control)
    {
        onMain(() -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus put on " + onMain(() -> named(control)),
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
        final String on = serviceFocus();
        log(step + ": TalkBack's focus on " + on + ", told " + told + ", events of a keyboard's focus " + focused);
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
    private String focusName()
    {
        return onMain(() -> named(camera.getRootView().findFocus()));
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
        Log.i(TAG, "circle " + line);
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
