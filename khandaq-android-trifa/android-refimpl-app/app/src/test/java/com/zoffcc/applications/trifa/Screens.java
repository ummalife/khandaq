package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;

import org.junit.rules.ExternalResource;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

import java.util.ArrayList;
import java.util.List;

/**
 * The screens a unit test builds with Robolectric (26.12.2026, APP-13 level 1). Every screen built through this rule
 * is closed after the test, the last built first, from whatever state the test left it in: ActivityController.close()
 * pauses, stops and destroys it as far as it got, and does nothing to one the test destroyed itself.
 * <p>
 * Why: a RecyclerView attached to a screen is held by the GapWorker of its thread (a ThreadLocal of RecyclerView) till
 * it is detached, and Robolectric runs the tests of an SDK on one thread of its own, which lives as long as the JVM. So
 * a screen left open kept its list, and through the list's context its whole test, in the heap of the JVM that runs
 * every unit test: about 108 MB at each run of ReplyTargetFocusTest before APP-13 a12. A test builds its screens with
 * this rule, or closes in its @After what it built with Robolectric (ScreensClosedWiringTest).
 */
public final class Screens extends ExternalResource
{
    private final List<ActivityController<? extends Activity>> built = new ArrayList<>();

    /** Robolectric.buildActivity(type), closed after the test. */
    public <T extends Activity> ActivityController<T> build(final Class<T> type)
    {
        return kept(Robolectric.buildActivity(type));
    }

    /** Robolectric.buildActivity(type, intent), closed after the test. */
    public <T extends Activity> ActivityController<T> build(final Class<T> type, final Intent intent)
    {
        return kept(Robolectric.buildActivity(type, intent));
    }

    private <T extends Activity> ActivityController<T> kept(final ActivityController<T> controller)
    {
        built.add(controller);
        return controller;
    }

    /** Closes every screen of the test, each even if closing one before it failed; the first failure is thrown. */
    @Override
    protected void after()
    {
        RuntimeException failed = null;
        for (int i = built.size() - 1; i >= 0; i--)
        {
            try
            {
                built.get(i).close();
            }
            catch (RuntimeException e)
            {
                if (failed == null)
                {
                    failed = e;
                }
                else
                {
                    failed.addSuppressed(e);
                }
            }
        }
        if (failed != null)
        {
            throw failed;
        }
    }
}
