package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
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
import java.util.Arrays;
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
 * KHANDAQ (APP-13 a7): with them, the conversation under the overlay out of what the service reads from the lock
 * until the overlay goes, a focus in it going to Stop first, and a keyboard's focus kept in the overlay while the
 * file is finished. There the service is as TalkBack is: told no event of a view out of the reading and given none
 * of its nodes, where UiAutomation by itself is told and given them.
 * KHANDAQ (APP-13 a8): keys of a keyboard, pressed as a keyboard presses them, move its focus round the overlay's
 * controls and never under it, and the first key after a circle begun at a touch takes it to the overlay; a finger's
 * tap on the overlay's veil, which takes nothing, puts the window back in touch mode.
 * KHANDAQ (APP-13 a15): the preview under a screen over it, held at the pause of the app's screen as a
 * conversation's onPause holds it (CircleRecorder.away): the app goes to the background at Home and comes back as
 * a tap on its icon brings it (StartMainActivityWrapper), the screen the same. The preview stays paused, says Play,
 * keeps its Send and Delete and the conversation under it out of the reading, and plays on at the first tap; after
 * a call's screen it has no sound from then on.
 */
@RunWith(AndroidJUnit4.class)
public class CircleOverlayFocusDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String CAMERA = "Record a video message";
    private static final String STOP = "Stop";
    private static final String SEND = "Send";
    private static final String CANCEL = "Cancel";
    private static final String SWITCH = "Switch camera";
    private static final String DELETE = "Delete";
    /** The circle of the preview, which plays, as a tap on it does (air_voice_pause), or Play where it is paused. */
    private static final String PAUSE = "Pause";
    private static final String PLAY = "Play";
    private static final int SHIFT = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
    private static final int META = KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON;
    /** The circle while its file is finished, as a keyboard comes to it (circle_kind, APP-13 a7). */
    private static final String KIND = "Video message";
    private static final String BACK = "Back";
    /** What the service reads of controls it reads none of. */
    private static final String NOT_READ = "none";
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
    /** Whether the test's UiAutomation by itself is told the events of views out of the reading and given them. */
    private static boolean unreadByDefault;
    private static Context app;

    private Activity screen;
    @Nullable
    private LinearLayout column;
    private Button back;
    private EditText field;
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
        unreadByDefault = (info.flags & AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS) != 0;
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
        asTalkBack(false);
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
     * TalkBack's focus elsewhere in the conversation, on Back over the row: held, the overlay leaves it there; locked,
     * it goes to Stop as the conversation leaves the reading, where it went with it (APP-13 a7); from there as from
     * the camera button, to Send at the preview and to the camera button as the overlay goes. Each control the focus
     * comes to is told alone, to the service as TalkBack is, the camera button too, back in the reading as it takes
     * the focus; and neither Stop nor Send tells a keyboard's focus that went nowhere.
     */
    @Test
    public void a_focus_elsewhere_in_the_conversation_goes_to_stop_and_no_control_of_the_overlay_tells_a_focus()
    {
        asTalkBack(true);
        spoken(true);
        front(false);
        give(back);
        told.clear();
        focused.clear();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            return null;
        });
        settle();
        assertSpokenOn("held while TalkBack stood on Back", back);
        assertEquals("held: nothing moved TalkBack's focus", Collections.emptyList(), told);

        onMain(() -> {
            overlay.setLocked();
            return null;
        });
        settle();
        assertSpokenOn("locked while TalkBack stood on Back", inOverlay(STOP));
        assertEquals("locked: Stop alone was told", Collections.singletonList(STOP), told);
        assertEquals("locked: no event of a keyboard's focus", Collections.emptyList(), focused);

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
        assertEquals("the preview: no event of a keyboard's focus", Collections.emptyList(), focused);

        told.clear();
        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertSpokenOn("the overlay gone", camera);
        assertEquals("the overlay gone: the camera button alone was told", Collections.singletonList(CAMERA), told);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * The conversation under the overlay, Back and the camera button, as the service reads the window, the service
     * as TalkBack is (APP-13 a7):
     * read while the circle is held; out of the reading from the lock, through the end and the preview, while Stop
     * and then Send of the overlay are read; read again as the overlay goes, each view of the screen with the value
     * it had, after a second lock too.
     */
    @Test
    public void the_conversation_under_the_overlay_leaves_the_reading_from_the_lock_until_it_goes()
    {
        asTalkBack(true);
        spoken(true);
        front(false);
        final List<Integer> before = onMain(this::importances);
        assertEquals("before: Back read", BACK, read(BACK));
        assertEquals("before: the camera button read", CAMERA, read(CAMERA));
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            return null;
        });
        settle();
        assertEquals("held: Back read", BACK, read(BACK));
        assertEquals("held: the camera button read", CAMERA, read(CAMERA));

        onMain(() -> {
            overlay.setLocked();
            overlay.setLocked();
            return null;
        });
        settle();
        log("locked twice: the screen's views " + onMain(this::importances) + ", were " + before);
        assertEquals("locked: Back out of the reading", NOT_READ, read(BACK));
        assertEquals("locked: the camera button out of the reading", NOT_READ, read(CAMERA));
        assertEquals("locked: Stop read", STOP, read(STOP));

        final File file = previewFile();
        onMain(() -> {
            overlay.setEnding();
            overlay.showPreview(file);
            return null;
        });
        settle();
        assertEquals("the preview: Back out of the reading", NOT_READ, read(BACK));
        assertEquals("the preview: the camera button out of the reading", NOT_READ, read(CAMERA));
        assertEquals("the preview: Send read", SEND, read(SEND));

        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertEquals("gone: Back read again", BACK, read(BACK));
        assertEquals("gone: the camera button read again", CAMERA, read(CAMERA));
        assertEquals("gone: each view of the screen with the value it had", before, onMain(this::importances));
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
     * A keyboard's focus on the camera button, locked on Stop (APP-13 a7): as the circle stops and its file is
     * finished, it goes to the circle, "Video message", before Stop and the row's other buttons turn off, which can
     * hold none; at the preview to Send; as the overlay goes, back to the camera button. Each step straight there,
     * through no other control. It fell into the conversation under the overlay as Stop turned off.
     */
    @Test
    public void a_keyboards_focus_stays_in_the_overlay_while_the_file_is_finished_and_goes_to_send()
    {
        front(true);
        assertFalse("a keyboard's window", onMain(() -> camera.isInTouchMode()));
        focusOn(camera);
        keys.clear();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            overlay.setLocked();
            return null;
        });
        settle();
        assertKeyOn("locked", inOverlay(STOP), STOP);

        keys.clear();
        onMain(() -> {
            overlay.setEnding();
            return null;
        });
        settle();
        assertKeyOn("the file being finished", inOverlay(KIND), KIND);

        keys.clear();
        final File file = previewFile();
        onMain(() -> {
            overlay.showPreview(file);
            return null;
        });
        settle();
        assertKeyOn("the preview", inOverlay(SEND), SEND);

        keys.clear();
        onMain(() -> {
            overlay.dismiss();
            return null;
        });
        settle();
        assertKeyOn("the overlay gone from Send", camera, CAMERA);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * A keyboard's focus on Stop as the circle locks (APP-13 a8): Tab goes round Cancel, Switch camera and Stop, and
     * Shift+Tab back round them; an arrow at the edge of the row leaves it where it is; Meta+Tab, to the next group of
     * controls, finds none, with a group under the overlay, as the conversation's toolbar is one. As the file is
     * finished Tab and Shift+Tab leave it on the circle; in the preview Tab goes round the circle, Delete and Send. No
     * key takes it into the conversation under the overlay: Tab went on from Stop to Back.
     */
    @Test
    public void keys_move_a_keyboards_focus_round_the_overlays_controls_and_never_under_it()
    {
        front(true);
        assertFalse("a keyboard's window", onMain(() -> camera.isInTouchMode()));
        onMain(() -> {
            column.setKeyboardNavigationCluster(true);
            return null;
        });
        focusOn(camera);
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            overlay.setLocked();
            return null;
        });
        settle();
        final View stop = inOverlay(STOP);
        final View cancel = inOverlay(CANCEL);
        keys.clear();
        assertWent("locked", Collections.emptyList(), stop);

        for (int i = 0; i < 4; i++)
        {
            press(KeyEvent.KEYCODE_TAB, 0);
        }
        assertWent("Tab four times", Arrays.asList(CANCEL, SWITCH, STOP, CANCEL), cancel);
        keys.clear();
        for (int i = 0; i < 4; i++)
        {
            press(KeyEvent.KEYCODE_TAB, SHIFT);
        }
        assertWent("Shift+Tab four times", Arrays.asList(STOP, SWITCH, CANCEL, STOP), stop);

        keys.clear();
        press(KeyEvent.KEYCODE_DPAD_UP, 0);
        press(KeyEvent.KEYCODE_DPAD_DOWN, 0);
        press(KeyEvent.KEYCODE_DPAD_RIGHT, 0);
        assertWent("up, down and right from Stop, the edge", Collections.emptyList(), stop);
        for (int i = 0; i < 3; i++)
        {
            press(KeyEvent.KEYCODE_DPAD_LEFT, 0);
        }
        assertWent("left three times from Stop", Arrays.asList(SWITCH, CANCEL), cancel);
        keys.clear();
        press(KeyEvent.KEYCODE_TAB, META);
        press(KeyEvent.KEYCODE_TAB, META | SHIFT);
        assertWent("Meta+Tab and Meta+Shift+Tab", Collections.emptyList(), cancel);

        keys.clear();
        onMain(() -> {
            overlay.setEnding();
            return null;
        });
        settle();
        final View circle = inOverlay(KIND);
        press(KeyEvent.KEYCODE_TAB, 0);
        press(KeyEvent.KEYCODE_TAB, SHIFT);
        assertWent("the file being finished, then Tab and Shift+Tab", Collections.singletonList(KIND), circle);

        keys.clear();
        final File file = previewFile();
        onMain(() -> {
            overlay.showPreview(file);
            return null;
        });
        settle();
        final String round = onMain(() -> overlay.previewPlays()) ? PAUSE : PLAY;
        for (int i = 0; i < 3; i++)
        {
            press(KeyEvent.KEYCODE_TAB, 0);
        }
        assertWent("the preview, then Tab three times", Arrays.asList(SEND, round, DELETE, SEND), inOverlay(SEND));
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * A circle begun at a touch, the field written in with a finger holding the focus, as Stop takes none in touch
     * mode (APP-13 a8): a keyboard's first key, Tab, takes the focus to Stop and moves it no further, and the next goes
     * on in the overlay; after a tap, Tab as the file is finished takes it to the circle, and after a tap, Shift+Tab in
     * the preview to Send, and no further back, as a first key with a modifier only places the focus too. Tab took it
     * from the field into the conversation under the overlay.
     */
    @Test
    public void a_circle_begun_at_a_touch_gives_a_keyboards_first_key_to_the_overlay()
    {
        front(false);
        assertTrue("a finger's window", onMain(() -> camera.isInTouchMode()));
        onMain(field::requestFocus);
        settle();
        assertTrue("the field written in with a finger holds the focus", onMain(field::isFocused));
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            overlay.setLocked();
            return null;
        });
        settle();
        assertTrue("locked at a touch: the field keeps the focus, Stop takes none", onMain(field::isFocused));
        keys.clear();
        press(KeyEvent.KEYCODE_TAB, 0);
        assertWent("the first key", Collections.singletonList(STOP), inOverlay(STOP));
        press(KeyEvent.KEYCODE_TAB, 0);
        assertWent("the next key", Arrays.asList(STOP, CANCEL), inOverlay(CANCEL));

        tapVeil();
        onMain(() -> {
            overlay.setEnding();
            return null;
        });
        settle();
        keys.clear();
        press(KeyEvent.KEYCODE_TAB, 0);
        assertWent("the file being finished, the first key", Collections.singletonList(KIND), inOverlay(KIND));

        tapVeil();
        final File file = previewFile();
        onMain(() -> {
            overlay.showPreview(file);
            return null;
        });
        settle();
        keys.clear();
        press(KeyEvent.KEYCODE_TAB, SHIFT);
        assertWent("the preview, the first key, Shift+Tab", Collections.singletonList(SEND), inOverlay(SEND));
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * KHANDAQ (APP-13 a15): the preview held at the pause of the screen, which goes to the background and comes
     * back: paused, the circle says Play to the service as TalkBack is, Send and Delete stay, Back and the camera
     * button out of the reading still; TalkBack's double tap on the circle plays it on. Nothing announced.
     */
    @Test
    public void the_preview_under_a_screen_over_it_stays_paused_with_send_and_delete_and_the_first_tap_plays_it()
    {
        asTalkBack(true);
        spoken(true);
        front(false);
        showPreview();
        assertTrue("the preview plays", onMain(() -> overlay.previewPlays()));
        inOverlay(PAUSE);
        awayAndBack(false);
        log("back from Home: TalkBack's focus on " + serviceFocus());
        assertFalse("back: the preview paused", onMain(() -> overlay.previewPlays()));
        assertEquals("back: the circle says Play", PLAY, read(PLAY));
        assertEquals("back: Send", SEND, read(SEND));
        assertEquals("back: Delete", DELETE, read(DELETE));
        assertTrue("back: Send and Delete stand", onMain(() -> overlay.showsPreviewButtons()));
        assertEquals("back: Back out of the reading", NOT_READ, read(BACK));
        assertEquals("back: the camera button out of the reading", NOT_READ, read(CAMERA));
        final View circle = inOverlay(PLAY);
        assertTrue("the circle takes TalkBack's double tap",
                   onMain(() -> circle.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)));
        settle();
        assertTrue("the first tap plays it on", onMain(() -> overlay.previewPlays()));
        inOverlay(PAUSE);
        assertEquals("nothing announced", Collections.emptyList(), announced);
    }

    /**
     * KHANDAQ (APP-13 a15): the preview held at the pause of the screen with a call on, as under a call's screen:
     * back, it is paused with no sound, and after the call, as the conversation's onResume finds none, the first tap
     * plays it on with no sound still; the file is not touched, only the player's volume.
     */
    @Test
    public void a_calls_screen_over_the_preview_turns_its_sound_off_from_then_on()
    {
        front(false);
        showPreview();
        assertEquals("the preview with its sound", 1f, onMain(() -> overlay.previewVolume()), 0.0001f);
        final long bytes = preview.length();
        awayAndBack(true);
        assertFalse("back: the preview paused", onMain(() -> overlay.previewPlays()));
        assertEquals("back: no sound", 0f, onMain(() -> overlay.previewVolume()), 0.0001f);
        onMain(() -> {
            overlay.quiet(false);
            return null;
        });
        final View circle = inOverlay(PLAY);
        onMain(circle::performClick);
        settle();
        assertTrue("the first tap plays it on", onMain(() -> overlay.previewPlays()));
        assertEquals("with no sound from then on", 0f, onMain(() -> overlay.previewVolume()), 0.0001f);
        assertEquals("the file as it was", bytes, preview.length());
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
            back.setText(BACK);
            column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            column.addView(back);
            final FrameLayout emojiBar = new FrameLayout(screen);
            emojiBar.setId(R.id.emoji_bar);
            final LinearLayout input = new LinearLayout(screen);
            field = new EditText(screen);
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

    /** The overlay over the row in its preview of the test's file, as Stop on a locked circle leaves it. */
    private void showPreview()
    {
        final File file = previewFile();
        onMain(() -> {
            overlay = CircleOverlay.show(screen, NONE, false);
            overlay.setLocked();
            overlay.setEnding();
            overlay.showPreview(file);
            return null;
        });
        settle();
    }

    /**
     * The screen to the background at Home and back in front as a tap on the app's icon brings it, the same screen;
     * at its pause the overlay held as a conversation's onPause holds it (CircleRecorder.away), with a call on or
     * none.
     */
    private void awayAndBack(final boolean call)
    {
        final Application application = (Application) app.getApplicationContext();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        final Application.ActivityLifecycleCallbacks holds = atPause(screen, () -> {
            try
            {
                overlay.hold(call);
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        application.registerActivityLifecycleCallbacks(holds);
        try
        {
            assertTrue("Home", ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME));
            assertTrue("the screen under Home", waitFor(() -> inStage(Stage.STOPPED), 10_000L));
        }
        finally
        {
            application.unregisterActivityLifecycleCallbacks(holds);
        }
        if (thrown.get() != null)
        {
            throw new AssertionError("held at the pause: " + thrown.get(), thrown.get());
        }
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        assertTrue("the same screen in front again", waitFor(() -> inStage(Stage.RESUMED), 10_000L));
        settle();
    }

    /** Whether the test's screen stands in {@code stage}. */
    private boolean inStage(@NonNull final Stage stage)
    {
        return onMain(() -> ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)
                .contains(screen));
    }

    /** At the pause of {@code screen} alone, {@code then}, on the main thread, as a conversation's onPause runs. */
    @NonNull
    private static Application.ActivityLifecycleCallbacks atPause(@NonNull final Activity screen,
                                                                  @NonNull final Runnable then)
    {
        return new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityPaused(@NonNull final Activity activity)
            {
                if (activity == screen)
                {
                    then.run();
                }
            }

            @Override
            public void onActivityCreated(@NonNull final Activity activity, @Nullable final Bundle state)
            {
            }

            @Override
            public void onActivityStarted(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivityResumed(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivityStopped(@NonNull final Activity activity)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity activity, @NonNull final Bundle state)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity activity)
            {
            }
        };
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

    /**
     * What the service reads of the controls with {@code words} in the window in front: the words, where it reads one
     * of them, or NOT_READ, where it reads none (no node, or only nodes not important for it, as under a view hidden
     * with its descendants, which a screen reader is not given). The words in any case: a button's node has its text
     * as the button shows it, in capitals where its style puts them, as the test's Back ("BACK", 24.12.2026).
     */
    @NonNull
    private static String read(@NonNull final String words)
    {
        final AtomicReference<String> got = new AtomicReference<>(NOT_READ);
        assertTrue("the window in front for the service", waitFor(() -> {
            final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null)
            {
                return false;
            }
            for (final AccessibilityNodeInfo one : root.findAccessibilityNodeInfosByText(words))
            {
                final CharSequence said = TextUtils.isEmpty(one.getContentDescription()) ? one.getText()
                                                                                         : one.getContentDescription();
                if (one.isVisibleToUser() && one.isImportantForAccessibility()
                    && words.equalsIgnoreCase(String.valueOf(said)))
                {
                    got.set(words);
                }
            }
            return true;
        }, 10_000L));
        return got.get();
    }

    /** The value of importance for accessibility of each view of the screen's content, the overlay left out. */
    @NonNull
    private List<Integer> importances()
    {
        final ViewGroup content = screen.findViewById(android.R.id.content);
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < content.getChildCount(); i++)
        {
            final View child = content.getChildAt(i);
            if (!(child instanceof CircleOverlay))
            {
                values.add(child.getImportantForAccessibility());
            }
        }
        return values;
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

    /** The controls a keyboard's focus came to, in turn, since {@code keys} was cleared, and where it stands. */
    private void assertWent(@NonNull final String step, @NonNull final List<String> want, @NonNull final View on)
    {
        log(step + ": a keyboard's focus on " + focusName() + ", went " + keys);
        assertEquals(step + ": the controls a keyboard's focus came to, in turn", want, keys);
        assertTrue(step + ": a keyboard's focus on " + onMain(() -> named(on)) + "; it is on " + focusName(),
                   onMain(on::isFocused));
    }

    /**
     * A key of a keyboard pressed and let go, with {@code meta} held (KeyEvent.META_*), as a keyboard sends it: the
     * window has done with both when it returns.
     */
    private static void press(final int code, final int meta)
    {
        final long down = SystemClock.uptimeMillis();
        instr.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0, meta));
        instr.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, meta));
        instr.waitForIdleSync();
    }

    /**
     * A finger's tap on the overlay's veil between its circle and its row, which takes nothing: the window in touch
     * mode again, where a control that a finger gives no focus loses a keyboard's.
     */
    private void tapVeil()
    {
        final View row = onMain(() -> (View) byWords(overlay, STOP).getParent());
        final int[] at = onMain(() -> {
            final Rect circle = overlay.circleBox();
            final int room = Math.round(32 * overlay.getResources().getDisplayMetrics().density);
            if (row.getTop() - circle.bottom < room)
            {
                return null;
            }
            final int[] xy = new int[2];
            overlay.getLocationOnScreen(xy);
            return new int[]{xy[0] + overlay.getWidth() / 2, xy[1] + (circle.bottom + row.getTop()) / 2};
        });
        assertNotNull("room on the veil between the circle and the row", at);
        final long down = SystemClock.uptimeMillis();
        final MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, at[0], at[1], 0);
        final MotionEvent lift = MotionEvent.obtain(down, down + 60L, MotionEvent.ACTION_UP, at[0], at[1], 0);
        instr.sendPointerSync(press);
        instr.sendPointerSync(lift);
        press.recycle();
        lift.recycle();
        instr.waitForIdleSync();
        assertTrue("a finger's window again", onMain(() -> overlay.isInTouchMode()));
        assertEquals("no keyboard's focus left in the overlay", "nothing", focusName());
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

    /**
     * The test's service as TalkBack is, told no event of a view out of the reading and given none of its nodes, as
     * an accessibility service is that does not ask for them (FLAG_INCLUDE_NOT_IMPORTANT_VIEWS); or as UiAutomation
     * is by itself.
     */
    private static void asTalkBack(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        if (on || !unreadByDefault)
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        }
        else
        {
            info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        }
        ui.setServiceInfo(info);
        log("the service " + (on ? "as TalkBack is" : "as UiAutomation is by itself") + ": events and nodes of "
            + "views out of the reading " + (((info.flags & AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS)
                                              != 0) ? "given" : "not given"));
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
