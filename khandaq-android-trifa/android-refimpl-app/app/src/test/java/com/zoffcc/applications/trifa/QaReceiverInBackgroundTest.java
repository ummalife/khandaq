package com.zoffcc.applications.trifa;

import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (17.12.2026, the redesign's snapshot walk): a QA broadcast (debug builds only) while the profile is not
 * running and no screen of the app is in front started TrifaToxService from the background, and its startForeground
 * crashed the app on Android 12+ (ForegroundServiceStartNotAllowedException). Then the broadcast does nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class QaReceiverInBackgroundTest
{
    /** What the receiver started: services and screens. */
    private static final class Starts extends ContextWrapper
    {
        final List<String> started = new CopyOnWriteArrayList<>();

        Starts(final Context base)
        {
            super(base);
        }

        @Override
        public ComponentName startService(final Intent service)
        {
            started.add("service " + service.getComponent().getClassName());
            return service.getComponent();
        }

        @Override
        public void startActivity(final Intent intent)
        {
            started.add("activity " + intent.getComponent().getClassName());
        }

        @Override
        public Context getApplicationContext()
        {
            return this;
        }
    }

    private static final String NOTHING_KNOWN = "org.khandaq.qa.KQ_TEST_NOTHING";

    private BooleanSupplier inFrontBefore;
    private boolean startedBefore;
    private Context appBefore;

    @Before
    public void keep()
    {
        inFrontBefore = QaGroupBroadcastReceiver.in_front;
        startedBefore = TrifaToxService.TOX_SERVICE_STARTED;
        appBefore = MainActivity.context_s;
    }

    @After
    public void putBack()
    {
        QaGroupBroadcastReceiver.in_front = inFrontBefore;
        TrifaToxService.TOX_SERVICE_STARTED = startedBefore;
        MainActivity.context_s = appBefore;
    }

    @Test
    public void only_a_screen_in_front_counts_as_in_front()
    {
        assertTrue(QaGroupBroadcastReceiver.in_front_at(
                android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND));
        // A receiver at work in the background is IMPORTANCE_SERVICE (PROCESS_STATE_RECEIVER).
        for (final int not : new int[]{android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
                                       android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE,
                                       android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE,
                                       android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED})
        {
            assertTrue(String.valueOf(not), !QaGroupBroadcastReceiver.in_front_at(not));
        }
    }

    @Test
    public void in_the_background_with_the_profile_not_running_a_broadcast_starts_nothing()
    {
        final Starts context = new Starts(RuntimeEnvironment.getApplication());
        TrifaToxService.TOX_SERVICE_STARTED = false;
        QaGroupBroadcastReceiver.in_front = () -> false;

        new QaGroupBroadcastReceiver().onReceive(context, new Intent(NOTHING_KNOWN));

        assertTrue("started from the background: " + context.started, context.started.isEmpty());
    }

    @Test
    public void in_front_or_with_the_profile_running_it_starts_the_service_as_before()
    {
        TrifaToxService.TOX_SERVICE_STARTED = false;
        QaGroupBroadcastReceiver.in_front = () -> true;
        final Starts front = new Starts(RuntimeEnvironment.getApplication());
        new QaGroupBroadcastReceiver().onReceive(front, new Intent(NOTHING_KNOWN));
        assertEquals("service " + TrifaToxService.class.getName(), front.started.get(0));

        // The service runs already: a start of it only reaches onStartCommand, nothing is put in front.
        TrifaToxService.TOX_SERVICE_STARTED = true;
        QaGroupBroadcastReceiver.in_front = () -> false;
        final Starts running = new Starts(RuntimeEnvironment.getApplication());
        new QaGroupBroadcastReceiver().onReceive(running, new Intent(NOTHING_KNOWN));
        assertEquals("[service " + TrifaToxService.class.getName() + "]", running.started.toString());
    }
}
