package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.UpdateAvailability;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 15): what Play's answer means for the window (docs/UPDATES.md section 13). Play has the update for
 * this device, of at least the entry's build, with the flow the action needs: available. Play has none, or a lower
 * build: not available, and then nothing is offered and nothing required. Anything else, no answer within 10 s, or an
 * error: unknown, and the manifest decides alone. The listener hears once.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PlayAvailabilityTest
{
    private final Context context = ApplicationProvider.getApplicationContext();
    private final Handler main = new Handler(Looper.getMainLooper());

    @Test
    public void readsPlaysAnswerAsTheContractSays()
    {
        assertEquals(UpdatePolicy.Store.NOT_AVAILABLE,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_NOT_AVAILABLE, 0, false, 10840));
        assertEquals(UpdatePolicy.Store.NOT_AVAILABLE,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_NOT_AVAILABLE, 10840, true, 10840));
        assertEquals(UpdatePolicy.Store.AVAILABLE,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_AVAILABLE, 10840, true, 10840));
        assertEquals(UpdatePolicy.Store.AVAILABLE,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_AVAILABLE, 10850, true, 10840));
        assertEquals("a lower build than the entry's", UpdatePolicy.Store.NOT_AVAILABLE,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_AVAILABLE, 10839, true, 10840));
        assertEquals("the flow the action needs is not allowed", UpdatePolicy.Store.UNKNOWN,
                     PlayAvailability.storeOf(UpdateAvailability.UPDATE_AVAILABLE, 10840, false, 10840));
        assertEquals(UpdatePolicy.Store.UNKNOWN,
                     PlayAvailability.storeOf(UpdateAvailability.UNKNOWN, 10840, true, 10840));
        assertEquals(UpdatePolicy.Store.UNKNOWN,
                     PlayAvailability.storeOf(UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS, 10840,
                                              true, 10840));
    }

    @Test
    public void asksForTheImmediateFlowOnlyWhenRequired()
    {
        assertEquals(AppUpdateType.IMMEDIATE, PlayAvailability.typeFor(true));
        assertEquals(AppUpdateType.FLEXIBLE, PlayAvailability.typeFor(false));
    }

    private List<PlayAvailability.Answer> ask(final AppUpdateManager manager, final long build, final int type)
    {
        final List<PlayAvailability.Answer> heard = new ArrayList<>();
        PlayAvailability.ask(manager, build, type, main, heard::add);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayAvailability.TIMEOUT_MS * 2));
        return heard;
    }

    @Test
    public void asksTheFakeManagerOfPlay()
    {
        final FakeAppUpdateManager play = new FakeAppUpdateManager(context);
        play.setUpdateAvailable(10840);
        List<PlayAvailability.Answer> heard = ask(play, 10840, AppUpdateType.FLEXIBLE);
        assertEquals(1, heard.size());
        assertEquals(UpdatePolicy.Store.AVAILABLE, heard.get(0).store);
        assertNotNull("its answer starts the flow", heard.get(0).info);
        assertFalse(heard.get(0).downloaded);

        assertEquals(UpdatePolicy.Store.NOT_AVAILABLE, ask(play, 10850, AppUpdateType.FLEXIBLE).get(0).store);

        play.setUpdateAvailable(10840, AppUpdateType.FLEXIBLE);
        assertEquals(UpdatePolicy.Store.UNKNOWN, ask(play, 10840, AppUpdateType.IMMEDIATE).get(0).store);

        play.setUpdateNotAvailable();
        heard = ask(play, 10840, AppUpdateType.FLEXIBLE);
        assertEquals(1, heard.size());
        assertEquals(UpdatePolicy.Store.NOT_AVAILABLE, heard.get(0).store);
    }

    @Test
    public void knowsAFlexibleUpdatePlayHasDownloaded()
    {
        final FakeAppUpdateManager play = new FakeAppUpdateManager(context);
        play.setUpdateAvailable(10840);
        final List<PlayAvailability.Answer> first = ask(play, 10840, AppUpdateType.FLEXIBLE);
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final List<Integer> ended = new ArrayList<>();
        PlayAvailability.startFlow(play, first.get(0).info, activity, AppUpdateType.FLEXIBLE, ended::add);
        assertTrue(play.isConfirmationDialogVisible());
        play.userAcceptsUpdate();
        play.downloadStarts();
        play.downloadCompletes();
        assertTrue(ask(play, 10840, AppUpdateType.FLEXIBLE).get(0).downloaded);
    }

    /** An AppUpdateManager whose getAppUpdateInfo is the one given; any other call fails the test. */
    private static AppUpdateManager manager(final Supplier<Object> info)
    {
        return (AppUpdateManager) Proxy.newProxyInstance(AppUpdateManager.class.getClassLoader(),
                                                         new Class<?>[]{AppUpdateManager.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getAppUpdateInfo"))
                    {
                        return info.get();
                    }
                    throw new AssertionError("not asked of Play here: " + method.getName());
                });
    }

    @Test
    public void takesNoAnswerWithinTenSecondsAsUnknownAndHearsOnce()
    {
        final TaskCompletionSource<Object> never = new TaskCompletionSource<>();
        final List<PlayAvailability.Answer> heard = new ArrayList<>();
        PlayAvailability.ask(manager(never::getTask), 10840, AppUpdateType.FLEXIBLE, main, heard::add);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayAvailability.TIMEOUT_MS - 1));
        assertTrue("not before the 10 s", heard.isEmpty());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2));
        assertEquals(1, heard.size());
        assertEquals(UpdatePolicy.Store.UNKNOWN, heard.get(0).store);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayAvailability.TIMEOUT_MS * 3));
        assertEquals(1, heard.size());
    }

    @Test
    public void takesAnErrorOfPlayAsUnknown()
    {
        assertEquals(UpdatePolicy.Store.UNKNOWN,
                     ask(manager(() -> Tasks.forException(new IllegalStateException("no Play"))), 10840,
                         AppUpdateType.FLEXIBLE).get(0).store);
        final List<PlayAvailability.Answer> thrown = ask(manager(() -> {
            throw new SecurityException("no Play");
        }), 10840, AppUpdateType.FLEXIBLE);
        assertEquals(1, thrown.size());
        assertEquals(UpdatePolicy.Store.UNKNOWN, thrown.get(0).store);
    }
}
