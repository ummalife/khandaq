package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (accessibility A-20, A-21, A-22, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"):
 * on a device, a choice that draws a screen again, or makes it again, leaves a keyboard's focus and TalkBack's on the
 * control that made it: a set of Sound set, a tile of Chat wallpaper, a colour of Your colours, and Apply of Your
 * colours, which makes the screen again under the cross-fade. A keyboard is the window out of touch mode and its Enter;
 * TalkBack is the test's own UiAutomation, which asks for touch exploration as TalkBack does, its focus and its double
 * tap the actions the framework hands the control. The appearance is a profile's kept in memory: no profile is made
 * and nothing goes out. Each step leaves a picture in the app's files/focus-shots, also when the focus is lost.
 */
@RunWith(AndroidJUnit4.class)
public class AppearanceFocusDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final long SCREEN_MS = 10_000L;

    private Instrumentation instrumentation;
    private Context context;
    @Nullable
    private String stored;

    @Before
    public void anAppearanceInMemory()
    {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        ProfileAppearance.open(new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                return stored;
            }

            @Override
            public void write(@NonNull final String json)
            {
                stored = json;
            }
        }, null, true);
    }

    @After
    public void asBefore()
    {
        spoken(false);
        instrumentation.setInTouchMode(true);
        ProfileAppearance.close();
    }

    @Test
    public void sound_set_keeps_a_keyboards_focus_on_the_set_picked()
    {
        choose("sound-set-keyboard", AirSoundSetActivity.class, aSetNotChosen(), false, false);
    }

    @Test
    public void sound_set_keeps_talkbacks_focus_on_the_set_picked()
    {
        choose("sound-set-talkback", AirSoundSetActivity.class, aSetNotChosen(), true, false);
    }

    @Test
    public void chat_wallpaper_keeps_a_keyboards_focus_on_the_tile_picked()
    {
        choose("wallpaper-keyboard", AirWallpaperActivity.class, aTileNotChosen(), false, false);
    }

    @Test
    public void chat_wallpaper_keeps_talkbacks_focus_on_the_tile_picked()
    {
        choose("wallpaper-talkback", AirWallpaperActivity.class, aTileNotChosen(), true, false);
    }

    @Test
    public void your_colours_keep_a_keyboards_focus_on_the_colour_picked()
    {
        choose("colours-keyboard", AirColoursActivity.class, aColourNotChosen(), false, false);
    }

    @Test
    public void your_colours_keep_talkbacks_focus_on_the_colour_picked()
    {
        choose("colours-talkback", AirColoursActivity.class, aColourNotChosen(), true, false);
    }

    @Test
    public void apply_of_your_colours_gives_a_keyboards_focus_back_to_the_colour_in_the_screen_made_again()
    {
        choose("apply-keyboard", AirColoursActivity.class, aColourNotChosen(), false, true);
    }

    @Test
    public void apply_of_your_colours_gives_talkbacks_focus_back_to_the_colour_in_the_screen_made_again()
    {
        choose("apply-talkback", AirColoursActivity.class, aColourNotChosen(), true, true);
    }

    /**
     * The screen opened; the focus put on the first control {@code target} takes; the control chosen by Enter or by
     * TalkBack's double tap; then the focus looked for on that control drawn again. With {@code apply}, Apply of the
     * bar too (a colour that waits for a fix is passed for the next one), and the focus looked for in the screen made
     * again.
     */
    private <A extends Activity> void choose(@NonNull final String name, @NonNull final Class<A> screen,
                                             @NonNull final Predicate<View> target, final boolean talkBack,
                                             final boolean apply)
    {
        if (talkBack)
        {
            spoken(true);
        }
        else
        {
            instrumentation.setInTouchMode(false);
        }
        try (ActivityScenario<A> ignored = ActivityScenario.launch(screen))
        {
            settle();
            Activity shown = resumed();
            assertNotNull(name + ": no screen", shown);
            final List<String> passed = new ArrayList<>();
            Place place;
            while (true)
            {
                place = on(shown, a -> Place.of(column(a), v -> target.test(v) && !passed.contains(label(v))));
                assertNotNull(name + ": no control to choose (passed " + passed + ")", place);
                final Place chosen = place;
                final View before = on(shown, a -> chosen.in(column(a)));
                assertNotNull(name + ": " + chosen + " not found", before);
                give(shown, before, talkBack);
                shot(name + "-" + passed.size() + "-1-on-it");
                act(shown, before, talkBack);
                settle();
                shot(name + "-" + passed.size() + "-2-chosen");
                check(name, shown, place, before, talkBack);
                if (!apply || on(shown, a -> applyButton(a).isEnabled()))
                {
                    break;
                }
                passed.add(place.label);
                assertTrue(name + ": Apply waits after " + passed, passed.size() < 6);
            }
            if (apply)
            {
                final Activity old = shown;
                give(shown, on(shown, AppearanceFocusDeviceTest::applyButton), talkBack);
                act(shown, on(shown, AppearanceFocusDeviceTest::applyButton), talkBack);
                waitUntil(SCREEN_MS, name + ": the screen made again", () -> {
                    final Activity now = resumed();
                    return now != null && now != old && screen.isInstance(now);
                });
                settle();
                shown = resumed();
                shot(name + "-3-applied");
                check(name + " after Apply", shown, place, null, talkBack);
            }
        }
    }

    /** The focus put on the control: a keyboard's, or TalkBack's. */
    private void give(@NonNull final Activity shown, @NonNull final View control, final boolean talkBack)
    {
        on(shown, a -> talkBack ? control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                                                                     null)
                                : control.requestFocus());
        settle();
        final boolean held = on(shown, a -> talkBack ? control.isAccessibilityFocused()
                                                     : a.getCurrentFocus() == control);
        assertTrue("the focus put on " + named(control) + "; it is on "
                   + on(shown, a -> named(talkBack ? spokenFocus(a.getWindow().getDecorView()) : a.getCurrentFocus())),
                   held);
    }

    /** The control chosen: Enter of a keyboard, or TalkBack's double tap (the click of its node). */
    private void act(@NonNull final Activity shown, @NonNull final View control, final boolean talkBack)
    {
        if (talkBack)
        {
            assertTrue("the click of " + named(control),
                       on(shown, a -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)));
        }
        else
        {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        }
    }

    /** The focus on the control of {@code place}, drawn again ({@code before} is the control as it was, or none). */
    private void check(@NonNull final String name, @NonNull final Activity shown, @NonNull final Place place,
                       @Nullable final View before, final boolean talkBack)
    {
        final String[] seen = new String[1];
        final boolean kept = on(shown, a -> {
            final View now = place.in(column(a));
            final View focus = talkBack ? spokenFocus(a.getWindow().getDecorView()) : a.getCurrentFocus();
            seen[0] = (talkBack ? "TalkBack's" : "a keyboard's") + " focus on " + named(focus) + ", the control "
                      + (now == null ? "gone" : (now == before ? "not drawn again" : "drawn again"));
            return now != null && now != before && focus == now;
        });
        Log.i(TAG, "focus " + name + ": " + place + ": " + seen[0] + (kept ? ": kept" : ": LOST"));
        assertTrue(name + ": the focus stays on " + place + "; " + seen[0], kept);
    }

    /** A set of Sound set not chosen now. */
    @NonNull
    private Predicate<View> aSetNotChosen()
    {
        final List<String> names = new ArrayList<>();
        for (final String set : SoundSet.ALL)
        {
            names.add(context.getString(AirSoundSetActivity.nameOf(set)));
        }
        return v -> v instanceof LinearLayout && v.isClickable() && !v.isSelected() && names.contains(label(v));
    }

    /** A tile of Chat wallpaper not chosen now. */
    @NonNull
    private static Predicate<View> aTileNotChosen()
    {
        return v -> v.getParent() instanceof AirWallpaperActivity.Grid && v.isClickable() && !v.isSelected();
    }

    /** A colour of Your colours not chosen now, a swatch said by its #rrggbb. */
    @NonNull
    private static Predicate<View> aColourNotChosen()
    {
        return v -> v.getParent() instanceof AirColoursActivity.Flow && v.isClickable() && !v.isSelected()
                    && label(v).startsWith("#");
    }

    @NonNull
    private static View column(@NonNull final Activity activity)
    {
        final View column = activity.findViewById(R.id.air_screen_column);
        assertNotNull("the column of " + activity.getClass().getSimpleName(), column);
        return column;
    }

    @NonNull
    private static View applyButton(@NonNull final Activity activity)
    {
        final Place apply = Place.of(activity.getWindow().getDecorView(), v -> v.isClickable()
                && activity.getString(R.string.air_theme_apply).contentEquals(label(v)));
        final View view = apply == null ? null : apply.in(activity.getWindow().getDecorView());
        assertNotNull("Apply of the bar", view);
        return view;
    }

    /**
     * A control by its words and its place among the controls with the same words: the same in every drawing of the
     * screen, also in a screen made again.
     */
    private static final class Place
    {
        final String label;
        final int occurrence;

        private Place(@NonNull final String label, final int occurrence)
        {
            this.label = label;
            this.occurrence = occurrence;
        }

        @Nullable
        static Place of(@NonNull final View root, @NonNull final Predicate<View> target)
        {
            final List<View> all = new ArrayList<>();
            controls(root, all);
            for (final View v : all)
            {
                if (target.test(v))
                {
                    int before = 0;
                    for (final View w : all)
                    {
                        if (w == v)
                        {
                            break;
                        }
                        before += label(w).equals(label(v)) ? 1 : 0;
                    }
                    return new Place(label(v), before);
                }
            }
            return null;
        }

        @Nullable
        View in(@NonNull final View root)
        {
            final List<View> all = new ArrayList<>();
            controls(root, all);
            int seen = 0;
            for (final View v : all)
            {
                if (label(v).equals(label) && seen++ == occurrence)
                {
                    return v;
                }
            }
            return null;
        }

        @NonNull
        @Override
        public String toString()
        {
            return "'" + label + "'" + (occurrence > 0 ? " (" + (occurrence + 1) + ")" : "");
        }
    }

    /** The clickable views shown under {@code view}, in the order of the tree. */
    private static void controls(@NonNull final View view, @NonNull final List<View> into)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return;
        }
        if (view.isClickable())
        {
            into.add(view);
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                controls(group.getChildAt(i), into);
            }
        }
    }

    /** What a control says: its description, else the words of its texts. */
    @NonNull
    private static String label(@NonNull final View view)
    {
        if (!TextUtils.isEmpty(view.getContentDescription()))
        {
            return view.getContentDescription().toString();
        }
        final StringBuilder words = new StringBuilder();
        texts(view, words);
        return words.toString().trim();
    }

    private static void texts(@NonNull final View view, @NonNull final StringBuilder into)
    {
        if (view instanceof TextView && !TextUtils.isEmpty(((TextView) view).getText()))
        {
            into.append(((TextView) view).getText()).append(' ');
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                texts(group.getChildAt(i), into);
            }
        }
    }

    @Nullable
    private static View spokenFocus(@NonNull final View view)
    {
        if (view.isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = spokenFocus(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    @NonNull
    private static String named(@Nullable final View view)
    {
        return view == null ? "nothing" : view.getClass().getSimpleName() + " '" + label(view) + "'";
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private void spoken(final boolean on)
    {
        final UiAutomation ui = instrumentation.getUiAutomation();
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
        final AccessibilityManager manager = (AccessibilityManager) context.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        waitUntil(5_000L, "touch exploration " + (on ? "on" : "off") + " for the app",
                  () -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on);
    }

    @Nullable
    private Activity resumed()
    {
        final AtomicReference<Activity> found = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(
                    Stage.RESUMED))
            {
                found.set(a);
            }
        });
        return found.get();
    }

    /** What the screen has, read on its own thread; what fails there fails the test, not the app. */
    private <T> T on(@NonNull final Activity activity, @NonNull final Function<Activity, T> what)
    {
        final AtomicReference<T> value = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try
            {
                value.set(what.apply(activity));
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        if (thrown.get() instanceof Error)
        {
            throw (Error) thrown.get();
        }
        if (thrown.get() != null)
        {
            throw new AssertionError(thrown.get());
        }
        return value.get();
    }

    /** The screen at rest: the drawing done and the focus given back after its first frame. */
    private void settle()
    {
        instrumentation.waitForIdleSync();
        SystemClock.sleep(700L);
        instrumentation.waitForIdleSync();
    }

    private static void waitUntil(final long ms, @NonNull final String what, @NonNull final BooleanSupplier done)
    {
        final long until = SystemClock.uptimeMillis() + ms;
        while (!done.getAsBoolean())
        {
            if (SystemClock.uptimeMillis() > until)
            {
                fail(what + ": not in " + ms + " ms");
            }
            SystemClock.sleep(100L);
        }
    }

    /** A picture of the screen, kept in files/focus-shots for the walk to take. */
    private void shot(@NonNull final String name)
    {
        final Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        if (bitmap == null)
        {
            Log.i(TAG, "shot " + name + ": no picture");
            return;
        }
        final File dir = new File(context.getFilesDir(), "focus-shots");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png")))
        {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        catch (Exception e)
        {
            Log.i(TAG, "shot " + name + ": " + e);
        }
    }
}
