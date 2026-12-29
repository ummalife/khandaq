package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

/**
 * KHANDAQ (task 56, PARITY APP-15 level 4): the main screen of a test profile on a device, for the classes that
 * draw it. The app starts as a person starts it; a first launch is walked as a person walks it (a name, no
 * password, Create profile) and "Your ID is ready" closed; then the main screen stands in front, still. Its pictures
 * go into a folder of the app's files, each with the sizes of the system bars beside it: a PNG to look at, and its
 * pixels as they are (RGBA, gzip) for two builds' pictures to be compared one by one.
 */
final class MainScreenDevice
{
    private static final String TAG = "KQA11Y";
    /** The name of the test profile. */
    private static final String NAME = "qa";
    /** How long the main screen may take to come, a first launch included. */
    private static final long WAIT_MS = 180_000L;

    private MainScreenDevice()
    {
    }

    /** The activity resumed now, null while none is. */
    @Nullable
    static Activity resumed()
    {
        final AtomicReference<Activity> front = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final Collection<Activity> shown =
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED);
            if (!shown.isEmpty())
            {
                front.set(shown.iterator().next());
            }
        });
        return front.get();
    }

    /** The screen drawn and still: the main thread idle, then the time of a motion and a frame. */
    static void settle()
    {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        SystemClock.sleep(1500);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    /**
     * The main screen of the test profile in front and still, the profile and its appearance open; null when it did
     * not come within the time (the log says what stood in front).
     */
    @Nullable
    static MainActivity open()
    {
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        if (resumed() == null)
        {
            final Context context = instrumentation.getTargetContext();
            final Intent start = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (start != null)
            {
                start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(start);
            }
        }
        final long end = SystemClock.elapsedRealtime() + WAIT_MS;
        Activity front = null;
        while (SystemClock.elapsedRealtime() < end)
        {
            instrumentation.waitForIdleSync();
            front = resumed();
            if (front instanceof AirFirstLaunchActivity)
            {
                firstLaunchStep(front);
            }
            else if (front instanceof AirIdReadyActivity)
            {
                instrumentation.runOnMainSync(front::finish);
            }
            else if (front instanceof MainActivity && ProfileAppearance.isOpen())
            {
                settle();
                if (resumed() == front)
                {
                    return (MainActivity) front;
                }
            }
            SystemClock.sleep(700);
        }
        Log.i(TAG, "main screen: none in time, in front "
                   + (front == null ? "none" : front.getClass().getSimpleName()));
        return null;
    }

    /** One step of a first launch, as a person takes it: the name and Next, no password, Create profile. */
    private static void firstLaunchStep(@NonNull final Activity first)
    {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final View root = first.getWindow().getDecorView();
            final View next = shownWithText(root, first.getString(R.string.air_first_next));
            if (next != null)
            {
                final View name = shownField(root);
                if (name instanceof EditText && ((EditText) name).getText().toString().trim().isEmpty())
                {
                    ((EditText) name).setText(NAME);
                }
                next.performClick();
                return;
            }
            final View noPassword = shownWithText(root, first.getString(R.string.air_first_password_skip));
            if (noPassword != null)
            {
                noPassword.performClick();
                return;
            }
            final View create = shownWithText(root, first.getString(R.string.air_first_create));
            if (create != null)
            {
                create.performClick();
            }
        });
    }

    /** The first view shown that can be tapped with these words. */
    @Nullable
    static View shownWithText(@NonNull final View view, @NonNull final String words)
    {
        if (view instanceof TextView && view.isShown() && view.isClickable()
            && words.contentEquals(((TextView) view).getText()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = shownWithText(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    @Nullable
    private static View shownField(@NonNull final View view)
    {
        if (view instanceof EditText && view.isShown())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = shownField(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The first view of a kind in a tree, depth first. */
    @Nullable
    static <T extends View> T firstOf(@NonNull final View view, @NonNull final Class<T> kind)
    {
        if (kind.isInstance(view))
        {
            return kind.cast(view);
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final T found = firstOf(group.getChildAt(i), kind);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** Where a view is on the screen, in the pixels of a picture of it. */
    @NonNull
    static Rect onScreen(@NonNull final View view)
    {
        final int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight());
    }

    /** The system bars of a screen: their heights at its top and at its bottom. */
    @NonNull
    static Insets systemBars(@NonNull final Activity screen)
    {
        final AtomicReference<Insets> bars = new AtomicReference<>(Insets.NONE);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(screen.getWindow().getDecorView());
            if (insets != null)
            {
                bars.set(insets.getInsets(WindowInsetsCompat.Type.systemBars()));
            }
        });
        return bars.get();
    }

    /** The colour most pixels of a part of a picture have. */
    static int mostOf(@NonNull final Bitmap picture, @NonNull final Rect part)
    {
        final Rect inside = new Rect(part);
        if (!inside.intersect(0, 0, picture.getWidth(), picture.getHeight()))
        {
            throw new AssertionError("no pixel of " + part + " in the picture");
        }
        final Map<Integer, Integer> counts = new HashMap<>();
        int best = 0;
        int bestCount = 0;
        for (int y = inside.top; y < inside.bottom; y++)
        {
            for (int x = inside.left; x < inside.right; x++)
            {
                final int colour = picture.getPixel(x, y);
                final Integer was = counts.get(colour);
                final int count = was == null ? 1 : was + 1;
                counts.put(colour, count);
                if (count > bestCount)
                {
                    bestCount = count;
                    best = colour;
                }
            }
        }
        return best;
    }

    /**
     * A picture of the screen in files/{@code folder}: {@code name}.png, its pixels in {@code name}.rgba.gz and
     * "width height top bottom" (the system bars) in {@code name}.txt. Null when the system gave no picture.
     */
    @Nullable
    static Bitmap shot(@NonNull final Activity screen, @NonNull final String folder, @NonNull final String name)
    {
        settle();
        final Bitmap taken = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        if (taken == null)
        {
            Log.i(TAG, "shot " + name + ": no picture");
            return null;
        }
        final Bitmap picture = taken.copy(Bitmap.Config.ARGB_8888, false);
        final Insets bars = systemBars(screen);
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File dir = new File(context.getFilesDir(), folder);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (OutputStream png = new FileOutputStream(new File(dir, name + ".png"));
             OutputStream raw = new GZIPOutputStream(new FileOutputStream(new File(dir, name + ".rgba.gz")));
             OutputStream sizes = new FileOutputStream(new File(dir, name + ".txt")))
        {
            picture.compress(Bitmap.CompressFormat.PNG, 100, png);
            final ByteBuffer pixels = ByteBuffer.allocate(picture.getByteCount());
            picture.copyPixelsToBuffer(pixels);
            raw.write(pixels.array());
            sizes.write((picture.getWidth() + " " + picture.getHeight() + " " + bars.top + " " + bars.bottom + "\n")
                                .getBytes("US-ASCII"));
        }
        catch (IOException e)
        {
            Log.i(TAG, "shot " + name + ": " + e.getClass().getSimpleName());
        }
        return picture;
    }
}
