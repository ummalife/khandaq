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
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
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
import java.util.Arrays;
import java.util.Collections;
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
 * KHANDAQ (APP-15 levels 5h and 6): a choice that changes nothing draws nothing anew. The tile of Chat wallpaper and
 * the colour of Your colours chosen, pressed again, stay the same views with the focus on them, and TalkBack's focus is
 * given nothing again (no event of it reaches the test's UiAutomation, as none would reach TalkBack); a keyboard's step
 * of Scale keeps the focus on its slider, and the row shows the value the slider says, also where it stays from an
 * earlier drawing of the column.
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
    /** The views of the app TalkBack's focus was given, as the events of it reached the test's UiAutomation. */
    private final List<String> focusGiven = Collections.synchronizedList(new ArrayList<>());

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
        instrumentation.getUiAutomation().setOnAccessibilityEventListener(null);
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

    @Test
    public void chat_wallpaper_keeps_a_keyboards_focus_on_the_tile_chosen_pressed_again()
    {
        again("wallpaper-again-keyboard", AirWallpaperActivity.class, aTileNotChosen(), false);
    }

    @Test
    public void chat_wallpaper_keeps_talkbacks_focus_on_the_tile_chosen_pressed_again()
    {
        again("wallpaper-again-talkback", AirWallpaperActivity.class, aTileNotChosen(), true);
    }

    @Test
    public void your_colours_keep_a_keyboards_focus_on_the_colour_chosen_pressed_again()
    {
        again("colours-again-keyboard", AirColoursActivity.class, aColourNotChosen(), false);
    }

    @Test
    public void your_colours_keep_talkbacks_focus_on_the_colour_chosen_pressed_again()
    {
        again("colours-again-talkback", AirColoursActivity.class, aColourNotChosen(), true);
    }

    /**
     * Honeycomb chosen by Enter, then Zellij: the column is drawn again for the second, and the row of Scale, which
     * reads as before, stays, its value a view of the earlier drawing. Then a keyboard's step of Scale by its arrow.
     */
    @Test
    public void chat_wallpaper_keeps_a_keyboards_focus_on_the_scale_stepped_and_shows_the_value_it_says()
    {
        final String name = "wallpaper-scale-keyboard";
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<AirWallpaperActivity> ignored = ActivityScenario.launch(AirWallpaperActivity.class))
        {
            settle();
            final Activity shown = resumed();
            assertNotNull(name + ": no screen", shown);
            for (final String pattern : new String[]{"honeycomb", "zellij"})
            {
                final Place tile = new Place(AirWallpapers.tileName(context, AirWallpapers.TILE_FIRST_PATTERN
                        + Arrays.asList(KqBackgroundTokens.ORDER).indexOf(pattern)), 0);
                final View control = on(shown, a -> tile.in(column(a)));
                assertNotNull(name + ": the tile " + tile, control);
                give(shown, control, false);
                act(shown, control, false);
                settle();
            }
            final String scale = context.getString(AirWallpapers.settingName(KqBackground.KEY_SCALE));
            final SeekBar slider = on(shown, a -> slider(column(a), scale));
            assertNotNull(name + ": the slider " + scale, slider);
            give(shown, slider, false);
            shot(name + "-1-on-it");
            final int before = on(shown, a -> slider.getProgress());
            // A step up: the arrow toward the plus, which a screen from right to left puts at the left.
            final boolean rightToLeft = on(shown, a -> slider.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            instrumentation.sendKeyDownUpSync(rightToLeft ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
            settle();
            shot(name + "-2-stepped");
            final boolean[] facts = new boolean[4];
            final String seen = on(shown, a -> {
                final SeekBar now = slider(column(a), scale);
                final View focus = a.getCurrentFocus();
                final TextView value = now == null ? null : valueOf(now);
                final String says = now == null ? "" : String.valueOf(ViewCompat.getStateDescription(now));
                final String showsNow = value == null ? "" : String.valueOf(value.getText());
                facts[0] = now == slider;
                facts[1] = now != null && focus == now;
                facts[2] = now != null && now.getProgress() == before + 1;
                facts[3] = value != null && showsNow.equals(AirUi.isolatedValue(a, says));
                return (now == null ? "the slider gone" : now == slider ? "the same slider" : "another slider")
                       + ", a keyboard's focus on " + named(focus) + ", progress " + before + " to "
                       + (now == null ? "-" : String.valueOf(now.getProgress())) + ", its value shown '" + showsNow
                       + "', it says '" + says + "'";
            });
            final boolean kept = facts[0] && facts[1] && facts[2] && facts[3];
            Log.i(TAG, "step " + name + ": " + seen + (kept ? ": kept" : ": LOST"));
            assertTrue(name + ": the same slider after its step; " + seen, facts[0]);
            assertTrue(name + ": the focus stays on the slider; " + seen, facts[1]);
            assertTrue(name + ": one step up; " + seen, facts[2]);
            assertTrue(name + ": the value shown is the one it says; " + seen, facts[3]);
        }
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

    /**
     * The first control {@code target} takes, chosen as {@link #choose} chooses it, then pressed again with the focus
     * still on it: the control stays the same view with the focus on it, and TalkBack's focus is given nothing
     * meanwhile.
     */
    private <A extends Activity> void again(@NonNull final String name, @NonNull final Class<A> screen,
                                            @NonNull final Predicate<View> target, final boolean talkBack)
    {
        if (talkBack)
        {
            spoken(true);
            listen();
        }
        else
        {
            instrumentation.setInTouchMode(false);
        }
        try (ActivityScenario<A> ignored = ActivityScenario.launch(screen))
        {
            settle();
            final Activity shown = resumed();
            assertNotNull(name + ": no screen", shown);
            final Place place = on(shown, a -> Place.of(column(a), target));
            assertNotNull(name + ": no control to choose", place);
            final View first = on(shown, a -> place.in(column(a)));
            assertNotNull(name + ": " + place + " not found", first);
            give(shown, first, talkBack);
            act(shown, first, talkBack);
            settle();
            check(name, shown, place, first, talkBack);
            final View chosen = on(shown, a -> place.in(column(a)));
            assertTrue(name + ": " + place + " chosen", on(shown, a -> chosen.isSelected()));
            shot(name + "-1-chosen");
            focusGiven.clear();
            act(shown, chosen, talkBack);
            settle();
            shot(name + "-2-pressed-again");
            stays(name, shown, place, chosen, talkBack);
        }
    }

    /**
     * The control of {@code place}, pressed again, still {@code was} with the focus on it; for TalkBack, with no focus
     * given to a view meanwhile. The events reach the UiAutomation on the app's main thread, a moment after they are
     * sent: the screen at rest once more before they are read.
     */
    private void stays(@NonNull final String name, @NonNull final Activity shown, @NonNull final Place place,
                       @NonNull final View was, final boolean talkBack)
    {
        settle();
        final List<String> given = new ArrayList<>(focusGiven);
        final boolean[] same = new boolean[1];
        final String[] seen = new String[1];
        final boolean held = on(shown, a -> {
            final View now = place.in(column(a));
            final View focus = talkBack ? spokenFocus(a.getWindow().getDecorView()) : a.getCurrentFocus();
            same[0] = now == was;
            seen[0] = (now == null ? "the control gone" : now == was ? "the same view" : "another view") + ", "
                      + (talkBack ? "TalkBack's" : "a keyboard's") + " focus on " + named(focus)
                      + (talkBack ? ", given " + given : "");
            return now != null && focus == now;
        });
        final boolean kept = same[0] && held && given.isEmpty();
        Log.i(TAG, "again " + name + ": " + place + ": " + seen[0] + (kept ? ": kept" : ": LOST"));
        assertTrue(name + ": " + place + " pressed again stays the same view; " + seen[0], same[0]);
        assertTrue(name + ": the focus stays on " + place + "; " + seen[0], held);
        assertTrue(name + ": TalkBack's focus is given nothing again; " + seen[0], given.isEmpty());
    }

    /** The events of TalkBack's focus given to a view of the app, as they reach the test's UiAutomation. */
    private void listen()
    {
        final String app = context.getPackageName();
        instrumentation.getUiAutomation().setOnAccessibilityEventListener(event -> {
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                && app.contentEquals(String.valueOf(event.getPackageName())))
            {
                final CharSequence said = event.getContentDescription();
                focusGiven.add(event.getClassName() + " " + event.getText()
                               + (TextUtils.isEmpty(said) ? "" : " '" + said + "'"));
            }
        });
    }

    /** The slider shown under {@code view} that TalkBack names {@code name}, or none. */
    @Nullable
    private static SeekBar slider(@NonNull final View view, @NonNull final String name)
    {
        if (view instanceof SeekBar && view.isShown() && name.contentEquals(String.valueOf(
                view.getContentDescription())))
        {
            return (SeekBar) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final SeekBar found = slider(group.getChildAt(i), name);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The value the row of {@code slider} shows: its line (the name, the value) over its track (minus, it, plus). */
    @Nullable
    private static TextView valueOf(@NonNull final SeekBar slider)
    {
        final Object track = slider.getParent();
        final Object row = track instanceof View ? ((View) track).getParent() : null;
        final View line = row instanceof ViewGroup ? ((ViewGroup) row).getChildAt(0) : null;
        final View value = line instanceof ViewGroup ? ((ViewGroup) line).getChildAt(1) : null;
        return value instanceof TextView ? (TextView) value : null;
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
