package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.app.Notification;
import android.content.Intent;
import android.view.View;

import com.zoffcc.applications.trifa.OldAndroidProfile;
import com.zoffcc.applications.trifa.TrifaToxService;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ErrorCollector;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.annotation.Nullable;

import static org.hamcrest.CoreMatchers.hasItem;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.junit.Assert.assertNotNull;

/**
 * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4, §11): Khandaq runs, its profile open, its service in the
 * foreground, and no screen, as after a start by itself; a PIN guards it. Before commit 7 the profile could show for a
 * moment before the PIN: a chat the system brings back drew before the PIN came over it, the first screen put the lock
 * first only before the sign-in page, and the notification of the service opened the main screen itself. Now a chat
 * the system brings back shows nothing under the PIN, and the first screen, from the icon and from the notification,
 * puts the PIN in front of the main screen, which is made only once the PIN is in.
 */
@Config(shadows = MountedStore.class)
public class PinBeforeOpenProfileTest extends OnOldAndroid
{
    private static final String TRIFA = "com.zoffcc.applications.trifa.";
    private static final String FIRST_SCREEN = TRIFA + "StartMainActivityWrapper";
    private static final String MAIN = TRIFA + "MainActivity";
    private static final String PIN = TRIFA + "PinActivity";

    /** Each step says what it found, also after one that failed. */
    @Rule
    public final ErrorCollector steps = new ErrorCollector();

    @Test
    public void no_frame_of_the_open_profile_comes_before_the_pin() throws Exception
    {
        start("en", "en-US");
        OldAndroidProfile.lockWithPin(app());
        OldAndroidProfile.startedWithoutScreen(app());
        final Intent command = new Intent(app(), TrifaToxService.class);
        final TrifaToxService service = Robolectric.buildService(TrifaToxService.class, command).create().get();
        service.onStartCommand(command, 0, 1);
        final Notification running = Shadows.shadowOf(service).getLastForegroundNotification();
        assertNotNull("the notification of the service", running);

        // The system brings back a chat from the recent apps: the PIN comes over it, and the chat shows nothing.
        final Screen brought = new Screen(OldAndroidProfile.chatWithContact(app()));
        steps.checkThat("the PIN over the chat", opened(), is(PIN));
        steps.checkThat("the chat under the PIN", shown(brought.activity()), is(false));
        brought.close();

        // The icon: the first screen starts the main screen and the PIN at once, the PIN on top: only it is made now.
        final List<Intent> fromIcon = firstScreen(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                                                          .setClassName(app(), FIRST_SCREEN));
        steps.checkThat("from the icon", names(fromIcon), is(Arrays.asList(MAIN, PIN)));

        // The PIN is in: the main screen is made, shows the list, and no second PIN comes.
        OldAndroidProfile.pinIn();
        final Screen main = new Screen(fromIcon.get(0));
        steps.checkThat("a second PIN", allOpened(), not(hasItem(PIN)));
        steps.checkThat("the list once the PIN is in", shown(main.activity()), is(true));

        // Away past the interval, the screens gone, Khandaq still running: the notification of the service opens the
        // first screen, which puts the PIN first again.
        main.close();
        running.contentIntent.send();
        final String tapped = opened();
        steps.checkThat("the tap on the notification of the service", tapped, is(FIRST_SCREEN));
        if (FIRST_SCREEN.equals(tapped))
        {
            final Intent tap = Shadows.shadowOf(running.contentIntent).getSavedIntent();
            steps.checkThat("from the notification", names(firstScreen(tap)), is(Arrays.asList(MAIN, PIN)));
            // The gate is up until the PIN is in, in a process unlocked before too: a chat of a message waits for it.
            steps.checkThat("the gate under that PIN", OldAndroidProfile.gateUp(app()), is(true));
        }
    }

    /** The first screen, started with {@code intent} and run until it finished: the screens it started, in order. */
    private static List<Intent> firstScreen(final Intent intent)
    {
        allOpened(); // what was started before does not count
        MountedStore.mounted = true;
        try
        {
            final Screen first = new Screen(intent);
            first.await("the next screen", () -> first.activity().isFinishing());
            final List<Intent> started = new ArrayList<>();
            // The shadow gives the latest first; each goes in front, so the list is in the order they were started.
            for (Intent next = Shadows.shadowOf(app()).getNextStartedActivity(); next != null;
                 next = Shadows.shadowOf(app()).getNextStartedActivity())
            {
                started.add(0, next);
            }
            first.close();
            return started;
        }
        finally
        {
            MountedStore.mounted = false;
        }
    }

    private static List<String> names(final List<Intent> intents)
    {
        final List<String> names = new ArrayList<>();
        for (final Intent intent : intents)
        {
            names.add(name(intent));
        }
        return names;
    }

    /**
     * The class of the screen, or for a screen of the system, which has none of ours, its action: on Android 13 and
     * later the main screen asks for the permission of notifications.
     */
    private static String name(final Intent intent)
    {
        return intent.getComponent() != null ? intent.getComponent().getClassName() : intent.getAction();
    }

    /** The screen that was started next, or null. */
    @Nullable
    private static String opened()
    {
        final Intent next = Shadows.shadowOf(app()).getNextStartedActivity();
        return next == null ? null : name(next);
    }

    /** All the screens started since the last look. */
    private static List<String> allOpened()
    {
        final List<String> all = new ArrayList<>();
        for (String next = opened(); next != null; next = opened())
        {
            all.add(next);
        }
        return all;
    }

    /** Whether what the screen shows can be seen: its content, not hidden under the lock. */
    private static boolean shown(final Activity screen)
    {
        return screen.getWindow().getDecorView().findViewById(android.R.id.content).getVisibility() == View.VISIBLE;
    }
}
