package com.zoffcc.applications.trifa;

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
import android.net.Uri;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.viewpager2.widget.ViewPager2;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-13 and A-14): on a device, the preview of what goes (MediaSendPreviewActivity), opened on
 * three photos the test writes into the app's cache, Group on as it opens. A caption too long for an album: the words
 * under the field are said once as they come, by the line that shows them (one change of its description that an
 * accessibility service gets), not again at another key while they stay, and again when they come back; the field
 * reads them as its error while the caption does not fit, and Send stays off. The strip: each thumbnail says its kind
 * and its place, the one on screen is selected, Move earlier and Move later are its actions but past an end, and one
 * moved keeps its view and TalkBack's focus, which it takes again to say its new place; Send gives the new order; once
 * one is removed, those left say their new places. No profile is made: UDP and the local network are off before the
 * app's first start.
 */
@RunWith(AndroidJUnit4.class)
public class MediaPreviewSpokenDeviceTest
{
    /** Past an album's 1334 bytes of caption (MediaAlbum.CAPTION_MAX_BYTES). */
    private static final String TOO_LONG = new String(new char[1400]).replace('\0', 'a');

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;
    private static final ArrayList<Uri> PHOTOS = new ArrayList<>();

    @Nullable
    private ActivityScenario<MediaSendPreviewActivity> scenario;
    @Nullable
    private MediaSendPreviewActivity screen;
    /** What an accessibility service got of the line under the field: the words of each change of it, in order. */
    private final List<String> lineChanges = new ArrayList<>();
    /** The words of each element TalkBack's focus came to, in order. */
    private final List<String> focusWords = new ArrayList<>();

    @BeforeClass
    public static void threePhotos() throws IOException
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        PHOTOS.clear();
        final int[] colours = {Color.rgb(46, 125, 50), Color.rgb(21, 101, 192), Color.rgb(198, 40, 40)};
        for (int i = 0; i < colours.length; i++)
        {
            final File file = new File(app.getCacheDir(), "a11y-preview-" + (i + 1) + ".jpg");
            final Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
            new Canvas(bitmap).drawColor(colours[i]);
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
            }
            bitmap.recycle();
            PHOTOS.add(Uri.fromFile(file));
        }
    }

    /** The preview open on the three photos, its strip laid out. */
    @Before
    public void thePreviewOpen()
    {
        final Intent open = new Intent(app, MediaSendPreviewActivity.class)
                .putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(PHOTOS));
        scenario = ActivityScenario.launchActivityForResult(open);
        final AtomicReference<MediaSendPreviewActivity> opened = new AtomicReference<>();
        scenario.onActivity(opened::set);
        screen = opened.get();
        assertNotNull("the preview open", screen);
        assertTrue("Group on, as it opens with two items or more",
                   onMain(() -> ((CompoundButton) screen.findViewById(R.id.media_preview_group)).isChecked()));
        listen();
    }

    @After
    public void thePreviewClosed()
    {
        spoken(false);
        ui.setOnAccessibilityEventListener(null);
        if (scenario != null)
        {
            scenario.close();
        }
    }

    @Test
    public void a_caption_too_long_is_said_once_as_it_comes_and_the_field_reads_it_as_its_error()
    {
        final TextView line = onMain(() -> screen.findViewById(R.id.media_preview_caption_error));
        final EditText field = onMain(() -> screen.findViewById(R.id.media_preview_caption));
        final View send = onMain(() -> screen.findViewById(R.id.media_preview_send));
        final String words = screen.getString(R.string.album_caption_too_long);
        assertNull("a caption that fits has no error", errorOf(field));
        assertTrue(onMain(send::isEnabled));

        // Past the limit: the line shows the words and says them once; the field takes them as its error.
        type(field, TOO_LONG);
        assertEquals(View.VISIBLE, (int) onMain(line::getVisibility));
        assertTrue("the words said by the line", waitFor(() -> said(words) == 1, 3_000L));
        assertEquals(words, errorOf(field));
        assertFalse("Send stays off", onMain(send::isEnabled));

        // Another key while the words stay: nothing said again.
        assertTrue("the words said and done", waitFor(() -> onMain(() -> line.getContentDescription() == null),
                                                     SpokenOnce.SAYING_MS + 2_000L));
        type(field, TOO_LONG + "b");
        SystemClock.sleep(1_500L);
        assertEquals("said once while they stay", 1, said(words));
        assertEquals(words, errorOf(field));

        // It fits again: the words go, and the field has no error.
        type(field, "A caption that fits");
        assertEquals(View.GONE, (int) onMain(line::getVisibility));
        assertNull(errorOf(field));
        assertTrue(onMain(send::isEnabled));

        // Too long again: the words come back, and are said again.
        type(field, TOO_LONG);
        assertTrue("the words said again as they come back", waitFor(() -> said(words) == 2, 3_000L));
        assertEquals(words, errorOf(field));
    }

    @Test
    public void each_thumbnail_says_its_place_and_moves_one_place_by_its_actions()
    {
        final RecyclerView strip = onMain(() -> screen.findViewById(R.id.media_preview_thumbs));
        assertTrue("the three thumbnails laid out", waitFor(() -> onMain(() -> thumb(strip, 2) != null), 10_000L));
        final String photo = screen.getString(R.string.media_label_photo);
        final String parts = SpokenJoin.of(screen).parts;
        final String earlier = screen.getString(R.string.album_move_earlier);
        final String later = screen.getString(R.string.album_move_later);
        for (int i = 0; i < 3; i++)
        {
            final int at = i;
            final View each = onMain(() -> thumb(strip, at));
            assertEquals(photo + parts + screen.getString(R.string.album_strip_place, i + 1, 3), words(each));
            assertEquals("the one on screen is selected", i == 0, selected(each));
            assertEquals("thumbnail " + i + ": Move earlier but at the start", i > 0, actionId(each, earlier) != 0);
            assertEquals("thumbnail " + i + ": Move later but at the end", i < 2, actionId(each, later) != 0);
        }

        // TalkBack's focus on the first thumbnail, the one on screen; Move later.
        spoken(true);
        final View first = onMain(() -> thumb(strip, 0));
        assertTrue(onMain(() -> first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                                                                  null)));
        assertTrue("TalkBack's focus on the first thumbnail", waitFor(() -> focused(first), 3_000L));
        final String moved = photo + parts + screen.getString(R.string.album_strip_place, 2, 3);
        synchronized (focusWords)
        {
            focusWords.clear();
        }
        final int moveLater = actionId(first, later);
        assertTrue(onMain(() -> first.performAccessibilityAction(moveLater, null)));
        assertTrue("the strip at rest", waitFor(() -> onMain(() -> !strip.isAnimating()
                                                                    && !strip.hasPendingAdapterUpdates()), 5_000L));
        instr.waitForIdleSync();
        assertSame("the thumbnail moved keeps its view", first, onMain(() -> thumb(strip, 1)));
        assertEquals(moved, words(first));
        assertTrue("still the one on screen", selected(first));
        assertTrue("in the middle, both moves", (actionId(first, earlier) != 0) && (actionId(first, later) != 0));
        assertTrue("TalkBack's focus stays on it", waitFor(() -> focused(first), 3_000L));
        assertTrue("it says its new place", waitFor(() -> {
            synchronized (focusWords)
            {
                return focusWords.contains(moved);
            }
        }, 3_000L));
        assertEquals("the item on screen stays on screen", 1,
                     (int) onMain(() -> ((ViewPager2) screen.findViewById(R.id.media_preview_pager)).getCurrentItem()));

        // Send: the items go in the order the strip shows.
        instr.runOnMainSync(() -> screen.findViewById(R.id.media_preview_send).performClick());
        final Instrumentation.ActivityResult result = scenario.getResult();
        assertEquals(Activity.RESULT_OK, result.getResultCode());
        assertEquals(Arrays.asList(PHOTOS.get(1), PHOTOS.get(0), PHOTOS.get(2)), result.getResultData()
                .getParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST));
    }

    @Test
    public void the_thumbnails_left_say_their_new_places_once_one_is_removed()
    {
        final RecyclerView strip = onMain(() -> screen.findViewById(R.id.media_preview_thumbs));
        assertTrue("the three thumbnails laid out", waitFor(() -> onMain(() -> thumb(strip, 2) != null), 10_000L));
        final String photo = screen.getString(R.string.media_label_photo);
        final String parts = SpokenJoin.of(screen).parts;
        final String earlier = screen.getString(R.string.album_move_earlier);
        final String later = screen.getString(R.string.album_move_later);
        final View second = onMain(() -> thumb(strip, 1));

        // The photo on screen, the first, removed: the two left say their places of two, each in the view it had.
        instr.runOnMainSync(() -> screen.findViewById(R.id.media_preview_remove).performClick());
        assertTrue("the strip at rest", waitFor(() -> onMain(() -> !strip.isAnimating()
                                                                    && !strip.hasPendingAdapterUpdates()), 5_000L));
        instr.waitForIdleSync();
        assertSame("the thumbnail left keeps its view", second, onMain(() -> thumb(strip, 0)));
        for (int i = 0; i < 2; i++)
        {
            final int at = i;
            final View each = onMain(() -> thumb(strip, at));
            assertEquals(photo + parts + screen.getString(R.string.album_strip_place, i + 1, 2), words(each));
            assertEquals("thumbnail " + i + ": Move earlier but at the start", i > 0, actionId(each, earlier) != 0);
            assertEquals("thumbnail " + i + ": Move later but at the end", i < 1, actionId(each, later) != 0);
        }
        assertTrue("the one on screen is selected", selected(second));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** The view of the thumbnail at {@code at}, null while it has none (main thread). */
    @Nullable
    private static View thumb(final RecyclerView strip, final int at)
    {
        final RecyclerView.ViewHolder holder = strip.findViewHolderForAdapterPosition(at);
        return (holder == null) ? null : holder.itemView;
    }

    private static String words(final View view)
    {
        return onMain(() -> String.valueOf(view.getContentDescription()));
    }

    private static boolean selected(final View view)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
            try
            {
                return info.isSelected();
            }
            finally
            {
                info.recycle();
            }
        });
    }

    /** Whether TalkBack's focus stands on {@code view}, as an accessibility service reads it. */
    private static boolean focused(final View view)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
            try
            {
                return info.isAccessibilityFocused();
            }
            finally
            {
                info.recycle();
            }
        });
    }

    /** The id of the action of {@code view} named {@code label}, 0 for none (main thread or not). */
    private static int actionId(final View view, final String label)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
            try
            {
                for (final AccessibilityNodeInfo.AccessibilityAction action : info.getActionList())
                {
                    if ((action.getLabel() != null) && label.contentEquals(action.getLabel()))
                    {
                        return action.getId();
                    }
                }
                return 0;
            }
            finally
            {
                info.recycle();
            }
        });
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
        final AccessibilityManager manager = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> onMain(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on),
                           5_000L));
    }

    /**
     * Every change of the line under the field that an accessibility service gets, by the words it tells, and the words
     * of each element TalkBack's focus comes to.
     */
    private void listen()
    {
        final String lineClass = TextView.class.getName();
        ui.setOnAccessibilityEventListener(event -> {
            // The event's own fields only: a node read here would wait on the app's main thread (SpokenLineDeviceTest).
            if ((event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                && (event.getContentDescription() != null))
            {
                synchronized (focusWords)
                {
                    focusWords.add(event.getContentDescription().toString());
                }
            }
            if ((event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && ((event.getContentChangeTypes() & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
                && lineClass.contentEquals(String.valueOf(event.getClassName()))
                && (event.getContentDescription() != null))
            {
                synchronized (lineChanges)
                {
                    lineChanges.add(event.getContentDescription().toString());
                }
            }
        });
    }

    /** How many changes of a line told {@code words}. */
    private int said(final String words)
    {
        synchronized (lineChanges)
        {
            int n = 0;
            for (final String told : lineChanges)
            {
                n += words.equals(told) ? 1 : 0;
            }
            return n;
        }
    }

    private static void type(final EditText field, final String text)
    {
        instr.runOnMainSync(() -> field.setText(text));
        instr.waitForIdleSync();
    }

    /** The error the field tells an accessibility service, null for none. */
    @Nullable
    private static String errorOf(final EditText field)
    {
        return onMain(() -> {
            final AccessibilityNodeInfo info = field.createAccessibilityNodeInfo();
            try
            {
                if (info.isContentInvalid() != (info.getError() != null))
                {
                    return "invalid " + info.isContentInvalid() + " with the error " + info.getError();
                }
                return (info.getError() == null) ? null : info.getError().toString();
            }
            finally
            {
                info.recycle();
            }
        });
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

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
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
