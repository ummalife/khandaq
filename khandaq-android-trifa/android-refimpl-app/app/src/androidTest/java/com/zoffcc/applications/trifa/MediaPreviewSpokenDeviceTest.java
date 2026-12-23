package com.zoffcc.applications.trifa;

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
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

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
 * KHANDAQ (accessibility A-13): on a device, the preview of what goes (MediaSendPreviewActivity), opened on three
 * photos the test writes into the app's cache, Group on as it opens. A caption too long for an album: the words under
 * the field are said once as they come, by the line that shows them (one change of its description that an
 * accessibility service gets), not again at another key while they stay, and again when they come back; the field
 * reads them as its error while the caption does not fit, and Send stays off. Nothing is sent, and no profile is
 * made: UDP and the local network are off before the app's first start.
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

    // ------------------------------------------------------------------------------------------------ helpers

    /** Every change of the line under the field that an accessibility service gets, by the words it tells. */
    private void listen()
    {
        final String lineClass = TextView.class.getName();
        ui.setOnAccessibilityEventListener(event -> {
            // The event's own fields only: a node read here would wait on the app's main thread (SpokenLineDeviceTest).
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
