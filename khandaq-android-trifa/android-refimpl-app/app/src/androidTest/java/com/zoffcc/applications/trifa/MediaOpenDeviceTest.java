package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-02, docs/MEDIA-BOX.md section 7): a photo of Saved Messages opened in the app on a device
 * by every way in. The node's click and long click go through the accessibility framework as TalkBack's double tap and
 * its double tap and hold send them (Switch Access sends the click), Enter goes to the picture in a keyboard's focus,
 * and a finger's tap is injected on the screen, where it opens the photo once. The profile is made here if the
 * install has none, with UDP and the local network off before its first start; Saved Messages sends nothing out.
 */
@RunWith(AndroidJUnit4.class)
public class MediaOpenDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final long OPEN_MS = 8000L;
    private static final long CHOOSE_MS = 5000L;
    private static final String[] VIEWERS = {ImageviewerActivity_SD.class.getName(),
                                             ImageviewerActivity.class.getName(),
                                             MediaViewerActivity.class.getName()};

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    /** The resource name of the picture, as the accessibility framework reports it. */
    private static String pictureId;
    private final List<Instrumentation.ActivityMonitor> viewers = new ArrayList<>();

    @BeforeClass
    public static void aProfileWithAPhotoInSavedMessages() throws Exception
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        // The ids of views, and every window: the message's menu (AirMessagePopup) is a window of its own.
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                      | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        pictureId = app.getResources().getResourceName(R.id.ft_preview_image);
        // The network switches of a test profile, before its first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        if (!waitFor(KhandaqFirstRun::profileIsOpen, 15_000L))
        {
            firstLaunch();
        }
        assertTrue("a profile open", waitFor(KhandaqFirstRun::profileIsOpen, 90_000L));
        assertFalse(settings.getBoolean(NetworkDefaults.UDP, true));
        assertFalse(settings.getBoolean(NetworkDefaults.LAN, true));
        FavoritesChatHelper.ensureInitialized(app);
        // The folder of the copies of what is sent is set as the node starts (ToxStart): a profile made just now has
        // it a moment later.
        assertTrue("the folder of what is sent", waitFor(
                () -> !TextUtils.isEmpty(MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR), 60_000L));
        final File jpeg = new File(app.getCacheDir(), "a11y-media-open.jpg");
        writePhoto(jpeg);
        final long row = FavoritesChatHelper.sendLocalOutgoingFile(app, jpeg.getParent(), jpeg.getName(),
                                                                   jpeg.length(), false);
        Log.i(TAG, "photo in Saved Messages: row " + row);
        assertTrue("the photo is in Saved Messages", row > 0L);
    }

    /** The first launch, as a person goes: a name, Next, Continue without a password, Create profile. */
    private static void firstLaunch()
    {
        final AccessibilityNodeInfo field = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(app.getString(R.string.air_first_name_placeholder)))
            {
                if (n.isEditable())
                {
                    return n;
                }
            }
            return null;
        }, 30_000L);
        assertNotNull("the page of the name", field);
        final Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "qa");
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text));
        assertTrue("Next", clickText(app.getString(R.string.air_first_next)));
        if (waitForNode(() -> first(byText(app.getString(R.string.air_first_password_skip))), 10_000L) != null)
        {
            assertTrue(clickText(app.getString(R.string.air_first_password_skip)));
        }
        assertTrue("Create profile", clickText(app.getString(R.string.air_first_create)));
        Log.i(TAG, "first launch walked");
    }

    private static void writePhoto(final File file) throws Exception
    {
        final Bitmap bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(46, 125, 50));
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.rgb(255, 214, 0));
        canvas.drawCircle(600f, 450f, 260f, paint);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        bitmap.recycle();
    }

    @Before
    public void savedMessagesWithItsPhoto()
    {
        endSelect();
        FavoritesChatHelper.openChat(app);
        assertTrue("Saved Messages in front", waitFor(() -> {
            awayFromOthers();
            return chat() != null;
        }, 20_000L));
        assertNotNull("the photo's picture", waitForNode(MediaOpenDeviceTest::pictureNode, 20_000L));
        for (final String viewer : VIEWERS)
        {
            viewers.add(instr.addMonitor(viewer, null, false));
        }
    }

    @After
    public void closeWhatOpened()
    {
        for (final Instrumentation.ActivityMonitor monitor : viewers)
        {
            final Activity opened = monitor.getLastActivity();
            if (opened != null)
            {
                instr.runOnMainSync(opened::finish);
            }
            instr.removeMonitor(monitor);
        }
        viewers.clear();
        endSelect();
        instr.setInTouchMode(true);
        waitFor(() -> chat() != null, 10_000L);
    }

    // ---- the ways in ----

    @Test
    public void the_photo_is_a_button_named_by_its_kind()
    {
        final AccessibilityNodeInfo picture = pictureNode();
        assertNotNull(picture);
        assertEquals(app.getString(R.string.media_label_photo), String.valueOf(picture.getContentDescription()));
        assertTrue(picture.isClickable());
        assertTrue(picture.isLongClickable());
        assertTrue(picture.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
        assertTrue(picture.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK));
    }

    @Test
    public void a_screen_readers_double_tap_opens_the_photo()
    {
        final AccessibilityNodeInfo picture = pictureNode();
        assertNotNull(picture);
        assertTrue(picture.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        assertTrue("the viewer of the photo", waitFor(() -> hits() > 0, OPEN_MS));
        assertFalse("nothing chosen", choosing());
    }

    @Test
    public void the_photo_in_a_keyboards_focus_shows_it()
    {
        final View picture = pictureView();
        assertNotNull(picture);
        final Drawable ring = onMain(picture::getForeground);
        assertNotNull("a focus ring", ring);
        assertNull("nothing at rest", onMain(ring::getCurrent));
        focusThePicture();
        assertTrue(onMain(picture::isFocused));
        assertNotNull("the ring while focused", onMain(ring::getCurrent));
    }

    @Test
    public void enter_on_the_photo_in_a_keyboards_focus_opens_it()
    {
        focusThePicture();
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        assertTrue("the viewer of the photo", waitFor(() -> hits() > 0, OPEN_MS));
    }

    @Test
    public void a_screen_readers_double_tap_and_hold_and_a_held_enter_open_the_messages_menu()
    {
        // As a long press on the bubble: the message is held and its menu (AirMessagePopup) comes, Select in it.
        final AccessibilityNodeInfo picture = pictureNode();
        assertNotNull(picture);
        assertTrue(picture.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK));
        assertTrue("the message's menu", waitFor(MediaOpenDeviceTest::menuUp, CHOOSE_MS));
        assertEquals("its message held", 1, MainActivity.selected_messages.size());
        closeMenu();
        assertTrue("let go with Back", waitFor(() -> MainActivity.selected_messages.isEmpty(), CHOOSE_MS));

        focusThePicture();
        final long down = SystemClock.uptimeMillis();
        instr.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 400L);
        instr.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER,
                                       0));
        assertTrue("the message's menu by a held Enter", waitFor(MediaOpenDeviceTest::menuUp, CHOOSE_MS));
        SystemClock.sleep(1000L);
        assertEquals("a long press opens nothing", 0, hits());
        closeMenu();
    }

    @Test
    public void in_select_a_double_tap_lets_its_message_go_and_opens_nothing()
    {
        final View picture = pictureView();
        assertNotNull(picture);
        final View row = onMain(() -> rowOf(picture));
        assertNotNull("the row of the picture", row);
        // Select as a finger starts it: a long press on the bubble, then Select in the message's menu.
        assertTrue(onMain(row::performLongClick));
        assertTrue("the message's menu", waitFor(MediaOpenDeviceTest::menuUp, CHOOSE_MS));
        assertTrue("Select", clickText(app.getString(R.string.air_msg_select)));
        assertTrue("the bar of Select", waitFor(MediaOpenDeviceTest::choosing, CHOOSE_MS));
        assertEquals(1, MainActivity.selected_messages.size());
        final AccessibilityNodeInfo node = waitForNode(MediaOpenDeviceTest::pictureNode, 5000L);
        assertNotNull(node);
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        assertTrue("its message let go", waitFor(() -> MainActivity.selected_messages.isEmpty(), CHOOSE_MS));
        SystemClock.sleep(1000L);
        assertEquals("nothing opened", 0, hits());
    }

    @Test
    public void a_fingers_tap_opens_it_once()
    {
        final AccessibilityNodeInfo picture = pictureNode();
        assertNotNull(picture);
        final Rect at = new Rect();
        picture.getBoundsInScreen(at);
        finger(at.centerX(), at.centerY());
        assertTrue("the viewer of the photo", waitFor(() -> hits() > 0, OPEN_MS));
        SystemClock.sleep(1500L);
        assertEquals("opened once", 1, hits());
    }

    // ---- plumbing ----

    /**
     * A dialog of the system over ours goes with Back. The launcher is the active window only while the chat starts
     * (the runner finishes every screen between tests): nothing is done about it.
     */
    private static void awayFromOthers()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final CharSequence of = (root == null) ? null : root.getPackageName();
        if ((of != null) && ("android".contentEquals(of) || "com.android.systemui".contentEquals(of)))
        {
            Log.i(TAG, "a window of " + of + " over the app: Back");
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            SystemClock.sleep(800L);
        }
    }

    private int hits()
    {
        int sum = 0;
        for (final Instrumentation.ActivityMonitor monitor : viewers)
        {
            sum += monitor.getHits();
        }
        return sum;
    }

    /**
     * What {@code what} gives on the main thread. No assertion runs there: one that failed would end the app's process,
     * and the run with it.
     */
    private static <T> T onMain(final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        instr.runOnMainSync(() -> got.set(what.get()));
        return got.get();
    }

    /** The message's menu is up (AirMessagePopup, a window of its own): its Select is in the active window. */
    private static boolean menuUp()
    {
        for (final AccessibilityNodeInfo n : byText(app.getString(R.string.air_msg_select)))
        {
            if (app.getString(R.string.air_msg_select).contentEquals(n.getText() == null ? "" : n.getText()))
            {
                return true;
            }
        }
        return false;
    }

    /** Back out of the message's menu, if it is up: nothing done, its message let go. */
    private static void closeMenu()
    {
        if (menuUp())
        {
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            waitFor(() -> !menuUp(), 5000L);
        }
    }

    /** No menu, no bar of Select, nothing chosen. */
    private static void endSelect()
    {
        closeMenu();
        instr.runOnMainSync(() -> {
            if (MessageListActivity.amode != null)
            {
                MessageListActivity.amode.finish();
            }
            ToolbarActionMode.clear_selection();
        });
    }

    private static boolean choosing()
    {
        final boolean[] on = {false};
        instr.runOnMainSync(() -> on[0] = MessageListActivity.amode != null);
        return on[0];
    }

    /** Out of touch mode, as a keyboard's first key takes the window, and the picture in the focus. */
    private static void focusThePicture()
    {
        final View picture = pictureView();
        assertNotNull(picture);
        instr.setInTouchMode(false);
        // A window learns that it left touch mode from a key, as with a person's keyboard: Tab, then the picture.
        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB);
        instr.waitForIdleSync();
        final boolean[] focused = {false};
        instr.runOnMainSync(() -> focused[0] = picture.requestFocus());
        assertTrue("the picture takes a keyboard's focus", focused[0]);
        instr.waitForIdleSync();
    }

    private static void finger(final int x, final int y)
    {
        final long down = SystemClock.uptimeMillis();
        final MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        press.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue(ui.injectInputEvent(press, true));
        press.recycle();
        final MotionEvent lift = MotionEvent.obtain(down, down + 80L, MotionEvent.ACTION_UP, x, y, 0);
        lift.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue(ui.injectInputEvent(lift, true));
        lift.recycle();
    }

    /** Saved Messages in front, or null. */
    private static MessageListActivity chat()
    {
        final MessageListActivity[] found = {null};
        instr.runOnMainSync(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                if (a instanceof MessageListActivity)
                {
                    found[0] = (MessageListActivity) a;
                }
            }
        });
        return found[0];
    }

    /** The picture of the newest photo on the screen, the lowest one. */
    private static View pictureView()
    {
        final MessageListActivity chat = chat();
        if (chat == null)
        {
            return null;
        }
        final View[] found = {null};
        instr.runOnMainSync(() -> found[0] = lowest(chat.getWindow().getDecorView(), null));
        return found[0];
    }

    private static View lowest(final View view, final View best)
    {
        View found = best;
        if (view.getId() == R.id.ft_preview_image && view.isShown())
        {
            final int[] at = new int[2];
            view.getLocationOnScreen(at);
            int[] bestAt = null;
            if (found != null)
            {
                bestAt = new int[2];
                found.getLocationOnScreen(bestAt);
            }
            if (bestAt == null || at[1] > bestAt[1])
            {
                found = view;
            }
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                found = lowest(group.getChildAt(i), found);
            }
        }
        return found;
    }

    /** The row of the message whose picture this is, or null. */
    private static View rowOf(final View picture)
    {
        View at = picture;
        while (at != null && at.getId() != R.id.layout_message_container)
        {
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        return at;
    }

    /** The node of the lowest picture on the screen, or null. */
    private static AccessibilityNodeInfo pictureNode()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null)
        {
            return null;
        }
        AccessibilityNodeInfo best = null;
        int bestTop = Integer.MIN_VALUE;
        for (final AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByViewId(pictureId))
        {
            final Rect at = new Rect();
            n.getBoundsInScreen(at);
            if (n.isVisibleToUser() && at.top > bestTop)
            {
                best = n;
                bestTop = at.top;
            }
        }
        return best;
    }

    /** The nodes with the text in the active window, else in any other window on the display. */
    private static List<AccessibilityNodeInfo> byText(final String text)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final List<AccessibilityNodeInfo> found = new ArrayList<>();
        if (root != null)
        {
            found.addAll(root.findAccessibilityNodeInfosByText(text));
        }
        if (found.isEmpty())
        {
            for (final AccessibilityWindowInfo window : ui.getWindows())
            {
                final AccessibilityNodeInfo other = window.getRoot();
                if (other != null)
                {
                    found.addAll(other.findAccessibilityNodeInfosByText(text));
                }
            }
        }
        return found;
    }

    private static AccessibilityNodeInfo first(final List<AccessibilityNodeInfo> nodes)
    {
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** Clicks the node that says {@code text}, or the nearest clickable one around it. */
    private static boolean clickText(final String text)
    {
        final AccessibilityNodeInfo found = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(text))
            {
                if (text.contentEquals(n.getText() == null ? "" : n.getText())
                    || text.contentEquals(n.getContentDescription() == null ? "" : n.getContentDescription()))
                {
                    return n;
                }
            }
            return null;
        }, 15_000L);
        AccessibilityNodeInfo at = found;
        while (at != null && !at.isClickable())
        {
            at = at.getParent();
        }
        final boolean done = at != null && at.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        SystemClock.sleep(1500L);
        return done;
    }

    interface NodeSource
    {
        AccessibilityNodeInfo get();
    }

    private static AccessibilityNodeInfo waitForNode(final NodeSource source, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            final AccessibilityNodeInfo n = source.get();
            if (n != null)
            {
                return n;
            }
            SystemClock.sleep(250L);
        }
        while (SystemClock.uptimeMillis() < end);
        return null;
    }

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(200L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
