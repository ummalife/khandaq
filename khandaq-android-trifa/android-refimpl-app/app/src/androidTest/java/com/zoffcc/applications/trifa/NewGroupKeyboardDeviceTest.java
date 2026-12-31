package com.zoffcc.applications.trifa;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-01): New group on a device with the keyboard up, as a person writes the name of a group. The column of
 * the screen ends at the bar with Create group, which rides over the keyboard, and the bar cut the first contact to
 * invite. Six contacts of this profile, in its database and in toxcore so that each can be invited; the name field
 * tapped, the keyboard of the device up. The first contact stands whole over the bar while the name field stays whole
 * under the header, and a contact the bar cuts, tapped, comes whole into sight. A screen that gives no cut to begin
 * with proves nothing: the test says so and fails.
 */
@RunWith(AndroidJUnit4.class)
public class NewGroupKeyboardDeviceTest
{
    private static final String TAG = "KQNEWGROUP";
    private static final int CONTACTS = 6;
    private static final long WAIT_MS = 20_000L;

    private final List<String> keys = new ArrayList<>();
    private Instrumentation instrumentation;
    private AirNewGroupActivity screen;

    @Before
    public void the_screen_open_with_the_keyboard_up()
    {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        final Context app = instrumentation.getTargetContext();
        assertNotNull("the main screen of a test profile", MainScreenDevice.open());
        for (int i = 1; i <= CONTACTS; i++)
        {
            final String key = randomKey();
            keys.add(key);
            insertContact(key, String.format(Locale.ROOT, "Probe %d", i));
            assertTrue("contact " + i + " in toxcore", waitFor(() -> inToxcore(key)));
        }
        final Intent open = new Intent(app, AirNewGroupActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(open);
        assertTrue("New group in front", waitFor(() -> MainScreenDevice.resumed() instanceof AirNewGroupActivity));
        screen = (AirNewGroupActivity) MainScreenDevice.resumed();
        MainScreenDevice.settle();
        assertTrue("the six contacts on the screen", rowCount() >= CONTACTS);

        final int[] field = middle(screen.findViewById(R.id.air_ng_name_field));
        tap(field[0], field[1]);
        assertTrue("the keyboard of the device up", waitFor(this::keyboardUp));
        settle();
    }

    @After
    public void the_screen_closed_and_the_contacts_gone()
    {
        if (screen != null)
        {
            instrumentation.runOnMainSync(() -> screen.finish());
            waitFor(() -> screen.isDestroyed());
        }
        for (final String key : keys)
        {
            instrumentation.runOnMainSync(() -> FriendListHolder.delete_friend_now(key));
        }
    }

    @Test
    public void the_first_contact_stands_whole_over_the_bar_with_the_keyboard_up()
    {
        final Place at = place();
        Log.i(TAG, "first contact: " + at);
        // The cut the screen gave to begin with: the first contact's bottom where it stood before the column moved,
        // under the top of the bar. Without it this test proves nothing here.
        final int cutAtFirst = at.rowBottom[0] + at.scrollY - at.shownBottom;
        final int room = at.fieldTop + at.scrollY - at.shownTop;
        assertTrue("no contact cut by the bar on this screen, " + cutAtFirst + " px: nothing to prove here",
                   cutAtFirst > 0);
        assertTrue("no room for both on this screen (cut " + cutAtFirst + ", room " + room + "): nothing to prove here",
                   cutAtFirst <= room);
        assertTrue("the first contact whole over the bar: its bottom " + at.rowBottom[0] + ", the bar's top "
                   + at.shownBottom, at.rowBottom[0] <= at.shownBottom);
        assertTrue("the name field whole under the header: its top " + at.fieldTop + ", the header's bottom "
                   + at.shownTop, at.fieldTop >= at.shownTop);
    }

    @Test
    public void a_contact_the_bar_cuts_comes_whole_into_sight_when_tapped()
    {
        // The column scrolled so that the second contact stands half under the bar, as a person may leave it.
        final Place start = place();
        final int half = (start.rowBottom[1] - start.rowTop[1]) / 2;
        final int down = start.rowTop[1] - (start.shownBottom - half);
        final ScrollView scroll = screen.findViewById(R.id.air_screen_scroll);
        instrumentation.runOnMainSync(() -> scroll.scrollBy(0, down));
        settle();
        final Place cut = place();
        Log.i(TAG, "second contact before the tap: " + cut);
        assertTrue("the second contact cut by the bar before the tap: " + cut,
                   cut.rowTop[1] < cut.shownBottom && cut.rowBottom[1] > cut.shownBottom);

        tap(cut.rowMiddle[1], (cut.rowTop[1] + cut.shownBottom) / 2);
        assertTrue("the tap chose the contact", waitFor(() -> chosenCount() == 1));
        settle();
        final Place after = place();
        Log.i(TAG, "second contact after the tap: " + after);
        assertTrue("the tapped contact whole over the bar: its bottom " + after.rowBottom[1] + ", the bar's top "
                   + after.shownBottom, after.rowBottom[1] <= after.shownBottom);
        assertTrue("the tapped contact whole under the header: its top " + after.rowTop[1] + ", the header's bottom "
                   + after.shownTop, after.rowTop[1] >= after.shownTop);
        assertTrue("the keyboard still up", keyboardUp());
    }

    // ---- what the screen shows ----

    /** Where the parts of the screen stand now, in pixels of the screen. */
    private static final class Place
    {
        /** The top and the bottom of what the column shows: under the header, over the bar. */
        int shownTop;
        int shownBottom;
        int scrollY;
        int fieldTop;
        int keyboard;
        int[] rowTop;
        int[] rowBottom;
        int[] rowMiddle;

        @Override
        public String toString()
        {
            final StringBuilder rows = new StringBuilder();
            for (int i = 0; i < rowTop.length; i++)
            {
                rows.append(i == 0 ? "" : " ").append(rowTop[i]).append('-').append(rowBottom[i]);
            }
            return String.format(Locale.ROOT, "shown %d-%d, scrolled %d, field top %d, keyboard %d, rows %s",
                                 shownTop, shownBottom, scrollY, fieldTop, keyboard, rows);
        }
    }

    private Place place()
    {
        final AtomicReference<Place> read = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            final Place at = new Place();
            final ScrollView scroll = screen.findViewById(R.id.air_screen_scroll);
            at.shownTop = onScreen(scroll)[1];
            at.shownBottom = at.shownTop + scroll.getHeight();
            at.scrollY = scroll.getScrollY();
            at.fieldTop = onScreen(screen.findViewById(R.id.air_ng_name_field))[1];
            final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(screen.getWindow().getDecorView());
            at.keyboard = insets == null ? -1 : insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            // Already on the UI thread here: rowCount() would post to it and be refused.
            final int count = rows().size();
            at.rowTop = new int[count];
            at.rowBottom = new int[count];
            at.rowMiddle = new int[count];
            for (int i = 0; i < count; i++)
            {
                final View row = rowView(i);
                final int[] corner = onScreen(row);
                at.rowTop[i] = corner[1];
                at.rowBottom[i] = corner[1] + row.getHeight();
                at.rowMiddle[i] = corner[0] + row.getWidth() / 2;
            }
            read.set(at);
        });
        return read.get();
    }

    private boolean keyboardUp()
    {
        final AtomicBoolean up = new AtomicBoolean(false);
        instrumentation.runOnMainSync(() -> {
            final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(screen.getWindow().getDecorView());
            up.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime()));
        });
        return up.get();
    }

    /** Until the screen stands still: the same places three reads in a row, a quarter of a second apart. */
    private void settle()
    {
        MainScreenDevice.settle();
        final long end = SystemClock.uptimeMillis() + WAIT_MS;
        String last = "";
        int same = 0;
        while (SystemClock.uptimeMillis() < end && same < 3)
        {
            SystemClock.sleep(250L);
            final String now = place().toString();
            same = now.equals(last) ? same + 1 : 0;
            last = now;
        }
        assertEquals("the screen stood still", 3, same);
    }

    private List<?> rows()
    {
        try
        {
            final Field rows = AirNewGroupActivity.class.getDeclaredField("rows");
            rows.setAccessible(true);
            return (List<?>) rows.get(screen);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private int rowCount()
    {
        final AtomicLong count = new AtomicLong();
        instrumentation.runOnMainSync(() -> count.set(rows().size()));
        return (int) count.get();
    }

    private View rowView(final int index)
    {
        return ((AirInviteRow) rows().get(index)).view;
    }

    private int chosenCount()
    {
        final AtomicLong count = new AtomicLong();
        instrumentation.runOnMainSync(() -> {
            try
            {
                final Field chosen = AirNewGroupActivity.class.getDeclaredField("chosen");
                chosen.setAccessible(true);
                count.set(((Set<?>) chosen.get(screen)).size());
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError(e);
            }
        });
        return (int) count.get();
    }

    private static int[] onScreen(final View view)
    {
        final int[] at = new int[2];
        view.getLocationOnScreen(at);
        return at;
    }

    /** The middle of a view on the screen, read on the UI thread. */
    private int[] middle(final View view)
    {
        final int[] at = new int[2];
        instrumentation.runOnMainSync(() -> {
            final int[] corner = onScreen(view);
            at[0] = corner[0] + view.getWidth() / 2;
            at[1] = corner[1] + view.getHeight() / 2;
        });
        return at;
    }

    /** A tap of a finger on the screen at x, y: down, then up a moment later. */
    private void tap(final int x, final int y)
    {
        final UiAutomation ui = instrumentation.getUiAutomation();
        final long down = SystemClock.uptimeMillis();
        final MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        press.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue("the finger down at " + x + ", " + y, ui.injectInputEvent(press, true));
        press.recycle();
        final MotionEvent lift = MotionEvent.obtain(down, down + 60L, MotionEvent.ACTION_UP, x, y, 0);
        lift.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        assertTrue("the finger up at " + x + ", " + y, ui.injectInputEvent(lift, true));
        lift.recycle();
    }

    // ---- the contacts ----

    private static String randomKey()
    {
        final byte[] bytes = new byte[32];
        ThreadLocalRandom.current().nextBytes(bytes);
        // toxcore takes a public key only when the top bit of its last byte is clear (public_key_valid).
        bytes[31] &= 0x7F;
        final StringBuilder hex = new StringBuilder(64);
        for (final byte b : bytes)
        {
            hex.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return hex.toString();
    }

    /** A contact as a restore writes one: a row of the database, offline, never seen. */
    private static void insertContact(final String key, final String label)
    {
        final FriendList row = new FriendList();
        row.tox_public_key_string = key;
        row.name = label;
        row.alias_name = "";
        row.status_message = "";
        row.added_timestamp = System.currentTimeMillis();
        row.last_online_timestamp = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        row.last_online_timestamp_real = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        TrifaToxService.orma.insertIntoFriendList(row);
    }

    /** The contact added to toxcore as a chat of it adds it, so that it can be invited; true once it is there. */
    private boolean inToxcore(final String key)
    {
        final AtomicLong number = new AtomicLong(-1L);
        instrumentation.runOnMainSync(() -> number.set(HelperFriend.ensure_friend_in_tox_core(key)));
        return number.get() >= 0;
    }

    private static boolean waitFor(final BooleanSupplier condition)
    {
        final long end = SystemClock.uptimeMillis() + WAIT_MS;
        while (SystemClock.uptimeMillis() < end)
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        return condition.getAsBoolean();
    }
}
