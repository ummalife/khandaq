package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Looper;
import android.text.Layout;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-20, A-21, A-22, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"):
 * where TalkBack's focus and a keyboard's stand after a choice of the appearance. Your colours, Chat wallpaper and
 * Sound set draw their column anew at every choice, and Appearance is made again for a theme, the mode, Black
 * background and the interface size: the focus went to the top of the screen, or nowhere. A screen here draws its
 * controls as those screens do and keeps the focus with AirFocusKeep, as they do (their wiring is read in their
 * sources, AppearanceFocusWiringTest); the screens themselves need the app's resources, which the unit tests do not
 * load. The steps of the interface size's slider (AirFocusKeep.Steps) are taken by the keys and TalkBack's adjusting of
 * a real SeekBar, and chosen into a profile's appearance.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AppearanceFocusTest
{
    /** KHANDAQ (APP-15 level 5g): the margin between the Fix and the Keep of a warning, in pixels. */
    private static final int GAP = 16;
    /** Two grounds of a warning's words: the colour of a light theme's bubble, and of a dark screen. */
    private static final int LIGHT = 0xFFEEF1F5;
    private static final int DARK = 0xFF1C252F;
    /** KHANDAQ (APP-15 level 5h): the side of a colour's dot, and a least height of a row, in pixels. */
    private static final int SIDE = 32;
    private static final int LEAST = 96;
    /** KHANDAQ (APP-15 level 6): the start and the end of a padding, in pixels, which differ as a pill's do. */
    private static final int START = 8;
    private static final int END = 24;

    /** A screen of controls with keys, drawn anew as the screens of the appearance draw theirs. */
    public static class Screen extends Activity
    {
        FrameLayout root;
        LinearLayout column;
        /** The key of the control holding a focus as the first frame was about to be drawn; null for none. */
        String atFirstFrame;
        boolean framed = false;
        /** Whether the column ends far down, a control under a tall space. */
        boolean tall = false;

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            root = new FrameLayout(this);
            final ScrollView scroll = new ScrollView(this);
            column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(column);
            root.addView(scroll);
            setContentView(root);
            draw();
            // As a screen made again does: the focus to the control the remake kept.
            AirFocusKeep.restore(root, AirFocusKeep.takeKept());
            // Laid out, the first frame about to be drawn: after the restore's own listener, before any frame.
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener()
            {
                @Override
                public boolean onPreDraw()
                {
                    if (!framed)
                    {
                        framed = true;
                        atFirstFrame = AirFocusKeep.keyNow(root);
                    }
                    return true;
                }
            });
        }

        /** The column drawn anew: new controls with the keys of the old ones. */
        void draw()
        {
            column.removeAllViews();
            for (int i = 0; i < 4; i++)
            {
                final Button choice = button(this, "Choice " + i);
                column.addView(AirFocusKeep.mark(choice, AirFocusKeep.key("choice", i)));
            }
            final EditText field = new EditText(this);
            field.setText("Field");
            column.addView(AirFocusKeep.mark(field, "field"));
            if (tall)
            {
                column.addView(new View(this),
                               new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 4000));
                final Button far = button(this, "Far");
                column.addView(AirFocusKeep.mark(far, "far"));
            }
        }

        /** A choice: the column drawn anew, the focus kept on the control holding it. */
        void choose()
        {
            final String held = AirFocusKeep.keyNow(root);
            draw();
            AirFocusKeep.restore(root, held);
        }

        Button choice(final int index)
        {
            return (Button) column.getChildAt(index);
        }

        EditText field()
        {
            return (EditText) column.getChildAt(4);
        }

        Button far()
        {
            return (Button) column.getChildAt(6);
        }

        ScrollView scroll()
        {
            return (ScrollView) column.getParent();
        }

        /** Whether the whole of {@code view} in the column stands in the scroll's window. */
        boolean inView(final View view)
        {
            final int top = scroll().getScrollY();
            return view.getTop() >= top && view.getBottom() <= top + scroll().getHeight();
        }

        SeekBar slider(final int max, final int progress)
        {
            final SeekBar slider = new SeekBar(this);
            slider.setMax(max);
            slider.setProgress(progress);
            column.addView(AirFocusKeep.mark(slider, "slider"));
            return slider;
        }
    }

    /** A button saying {@code words} as they are written (the platform's style writes a button's words in capitals). */
    static Button button(final Context context, final String words)
    {
        final Button button = new Button(context);
        button.setAllCaps(false);
        button.setText(words);
        return button;
    }

    /** An activity whose remake is only counted. */
    public static class Counting extends Activity
    {
        int remade = 0;

        @Override
        public void recreate()
        {
            remade++;
        }
    }

    /** A screen whose remake is only counted, and that runs {@code pausing} as it pauses, as Settings does. */
    public static class Pausing extends Screen
    {
        int remade = 0;
        Runnable pausing = null;

        @Override
        protected void onPause()
        {
            if (pausing != null)
            {
                pausing.run();
            }
            super.onPause();
        }

        @Override
        public void recreate()
        {
            remade++;
        }
    }

    /**
     * One choice in two forms, as AirScreenKit's segment: at measuring, the width it is given shows one form and hides
     * the other, and both carry the keys.
     */
    static final class TwoForms extends LinearLayout
    {
        final LinearLayout well;
        final LinearLayout rows;
        boolean narrow = false;

        TwoForms(final Context context)
        {
            super(context);
            setOrientation(VERTICAL);
            well = new LinearLayout(context);
            rows = new LinearLayout(context);
            rows.setOrientation(VERTICAL);
            for (int i = 0; i < 2; i++)
            {
                final Button inWell = button(context, "Well " + i);
                well.addView(AirFocusKeep.mark(inWell, AirFocusKeep.key("form", i)));
                final Button inRow = button(context, "Row " + i);
                rows.addView(AirFocusKeep.mark(inRow, AirFocusKeep.key("form", i)));
            }
            addView(well);
            addView(rows);
            rows.setVisibility(GONE);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            well.setVisibility(narrow ? GONE : VISIBLE);
            rows.setVisibility(narrow ? VISIBLE : GONE);
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    @Rule
    public final Screens screens = new Screens();

    private Application app;
    private SharedPreferences prefs;
    private AccessibilityManager accessibility;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        accessibility = ShadowAccessibilityManager.getInstance(app);
        AirFocusKeep.takeKept();
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        AirFocusKeep.takeKept();
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        prefs.edit().clear().commit();
    }

    // ---- A-20: a screen drawn anew for a choice ----

    @Test
    public void a_choice_drawn_anew_keeps_a_keyboards_focus_on_its_control()
    {
        final Screen screen = open().get();
        assertFalse("a keyboard's window", screen.root.isInTouchMode());
        assertTrue(screen.choice(2).requestFocus());
        final Button before = screen.choice(2);

        screen.choose();
        idle(100L);

        assertNotSame("a new control", before, screen.choice(2));
        assertTrue("the control of the same key holds the focus", screen.choice(2).isFocused());
        assertEquals("choice:2", AirFocusKeep.keyNow(screen.root));
    }

    @Test
    public void a_choice_drawn_anew_keeps_talkbacks_focus_on_its_control()
    {
        spoken();
        final Screen screen = open().get();
        assertTrue(screen.choice(1).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        assertEquals("TalkBack's focus first", "choice:1", AirFocusKeep.keyNow(screen.root));
        final int before = told();

        screen.choose();
        idle(100L);

        assertEquals("TalkBack's focus given to the new control of the same key, and to no other",
                     List.of("Choice 1"), spokenSince(before));
    }

    @Test
    public void a_choice_shown_in_one_of_two_forms_gets_the_focus_in_the_form_its_width_took()
    {
        spoken();
        final Screen screen = open().get();
        final TwoForms forms = new TwoForms(screen);
        screen.column.addView(forms);
        idle(100L);
        assertTrue(forms.well.getChildAt(1).isShown());

        // The next drawing is narrower: the answers stand as rows, decided as it is measured.
        forms.narrow = true;
        forms.requestLayout();
        final int before = told();
        AirFocusKeep.restore(screen.root, AirFocusKeep.key("form", 1));
        idle(100L);

        assertTrue(forms.rows.getChildAt(1).isShown());
        assertTrue("a keyboard's focus on the answer shown", forms.rows.getChildAt(1).isFocused());
        assertEquals("and TalkBack's", List.of("Row 1"), spokenSince(before));
    }

    @Test
    public void a_field_that_opens_the_keyboard_never_gets_a_keyboards_focus()
    {
        final Screen screen = open().get();
        assertTrue(screen.choice(3).requestFocus());
        assertTrue("a keyboard's focus goes on to the next key", AirFocusKeep.focus(screen.root, "field", "choice:2"));
        assertTrue(screen.choice(2).isFocused());
        assertFalse(screen.field().isFocused());

        spoken();
        final int before = told();
        assertTrue(AirFocusKeep.focus(screen.root, "field"));
        assertEquals("TalkBack's focus on the field", List.of("Field"), spokenSince(before));
        assertFalse("no keyboard comes up", screen.field().isFocused());
    }

    @Test
    public void a_fingers_taps_hold_no_focus_and_nothing_moves()
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final Screen screen = open().get();
        assertTrue("a finger's window", screen.root.isInTouchMode());
        screen.tall = true;
        screen.draw();
        idle(100L);
        assertFalse(screen.inView(screen.far()));

        assertFalse(AirFocusKeep.focus(screen.root, "far"));
        screen.choose();
        AirFocusKeep.restore(screen.root, "far");
        idle(100L);

        assertNull(screen.root.findFocus());
        assertEquals("the screen stays where it stood", 0, screen.scroll().getScrollY());
    }

    @Test
    public void the_control_given_the_focus_stays_in_view_past_a_scroll_its_screen_puts_back()
    {
        final Screen screen = open().get();
        screen.tall = true;
        screen.draw();
        idle(100L);
        assertTrue(screen.far().requestFocus());
        idle(100L);
        assertTrue(screen.inView(screen.far()));

        // Drawn anew, the screen puts its scroll back after the drawing (a post of its own, as Your colours does) to
        // where it stood, here the top, as when what is above the control grew.
        screen.choose();
        screen.scroll().post(() -> screen.scroll().scrollTo(0, 0));
        idle(100L);

        assertTrue(screen.far().isFocused());
        assertTrue("the control in view", screen.inView(screen.far()));
    }

    // ---- A-22: a screen made again ----

    @Test
    public void a_screen_made_again_gives_the_focus_to_the_control_kept_by_its_first_frame()
    {
        spoken();
        final ActivityController<Screen> controller = open();
        AirFocusKeep.keepAcrossRemake("choice:3");
        final int before = told();

        final Screen again = remake(controller);

        assertTrue(again.framed);
        assertEquals("before TalkBack puts its own focus on the new window", "choice:3", again.atFirstFrame);
        assertTrue(again.choice(3).isFocused());
        assertEquals(List.of("Choice 3"), spokenSince(before));
        assertNull("taken once", AirFocusKeep.takeKept());
    }

    @Test
    public void a_screen_made_again_with_no_key_kept_focuses_nothing_of_its_own()
    {
        spoken();
        final ActivityController<Screen> controller = open();
        AirFocusKeep.keepAcrossRemake("choice:3");
        // A remake that names no control (a key an earlier one kept goes).
        AirFocusKeep.keepAcrossRemake(null);
        final int before = told();

        final Screen again = remake(controller);

        assertTrue(again.framed);
        assertFalse(again.choice(3).isFocused());
        assertEquals("TalkBack's focus is TalkBack's own", List.of(), spokenSince(before));
    }

    @Test
    public void taking_the_key_kept_clears_it()
    {
        AirFocusKeep.keepAcrossRemake("theme:sand");
        assertEquals("theme:sand", AirFocusKeep.takeKept());
        assertNull(AirFocusKeep.takeKept());
    }

    @Test
    public void every_remake_of_the_theme_that_names_no_control_leaves_none_kept()
    {
        final Counting activity = screens.build(Counting.class).create().get();

        AirFocusKeep.keepAcrossRemake("theme:sand");
        ThemeTransitionHelper.recreateWithCrossfade(activity);
        assertEquals(1, activity.remade);
        assertNull("no key of an earlier remake is left for this one", AirFocusKeep.takeKept());

        AirFocusKeep.keepAcrossRemake("mode:1");
        ThemeTransitionHelper.remakeInChoice(activity, ProfileAppearance.LIGHT);
        assertEquals("the same side: made again by itself", 2, activity.remade);
        assertNull(AirFocusKeep.takeKept());

        AirFocusKeep.keepAcrossRemake("mode:1");
        ThemeTransitionHelper.applyThemeChoice(activity, ProfileAppearance.DARK);
        assertEquals("the other side: AppCompat makes it again", 2, activity.remade);
        assertNull(AirFocusKeep.takeKept());
    }

    // ---- A-21: the steps of the interface size ----

    @Test
    public void three_arrow_steps_are_chosen_once_after_the_pause_that_each_step_starts_again()
    {
        final Screen screen = open().get();
        final int start = AirTextSettings.sliderProgress(KqTypeScale.Kind.INTERFACE, 1f);
        final SeekBar slider = screen.slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.INTERFACE), start);
        final List<Integer> shown = new ArrayList<>();
        final List<Integer> chosen = new ArrayList<>();
        final AirFocusKeep.Steps steps = new AirFocusKeep.Steps(slider, true, shown::add, progress -> {
            chosen.add(progress);
            return true;
        });
        slider.setOnSeekBarChangeListener(steps);

        assertTrue(arrow(slider));
        idle(AirFocusKeep.STEP_PAUSE_MS - 500L);
        assertTrue(arrow(slider));
        idle(AirFocusKeep.STEP_PAUSE_MS - 500L);
        assertTrue(arrow(slider));
        assertEquals("each step is shown at once", List.of(start + 1, start + 2, start + 3), shown);
        assertEquals("none chosen while they come", List.of(), chosen);

        idle(AirFocusKeep.STEP_PAUSE_MS - 100L);
        assertEquals(List.of(), chosen);
        idle(200L);
        assertEquals("the last, once", List.of(start + 3), chosen);
        idle(10_000L);
        assertEquals(List.of(start + 3), chosen);
        assertFalse("nothing waits", steps.chooseWaiting());
    }

    @Test
    public void talkbacks_adjusting_waits_for_the_pause_too()
    {
        spoken();
        final Screen screen = open().get();
        final SeekBar slider = screen.slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.INTERFACE), 3);
        final List<Integer> chosen = new ArrayList<>();
        slider.setOnSeekBarChangeListener(new AirFocusKeep.Steps(slider, true, progress -> { }, progress -> {
            chosen.add(progress);
            return true;
        }));

        assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        assertEquals(List.of(), chosen);
        idle(AirFocusKeep.STEP_PAUSE_MS + 100L);
        assertEquals(List.of(5), chosen);
    }

    @Test
    public void a_drag_is_chosen_as_it_ends_and_without_a_pause_each_step_at_once()
    {
        final Screen screen = open().get();
        final SeekBar slider = screen.slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.INTERFACE), 3);
        final List<Integer> shown = new ArrayList<>();
        final List<Integer> chosen = new ArrayList<>();
        final AirFocusKeep.Steps steps = new AirFocusKeep.Steps(slider, true, shown::add, progress -> {
            chosen.add(progress);
            return true;
        });
        // A finger's drag, as the slider tells it: its start, the positions it passes, its end.
        steps.onStartTrackingTouch(slider);
        slider.setProgress(4);
        steps.onProgressChanged(slider, 4, true);
        slider.setProgress(6);
        steps.onProgressChanged(slider, 6, true);
        idle(AirFocusKeep.STEP_PAUSE_MS * 3);
        assertEquals(List.of(4, 6), shown);
        assertEquals("nothing chosen during the drag", List.of(), chosen);
        steps.onStopTrackingTouch(slider);
        assertEquals(List.of(6), chosen);
        idle(AirFocusKeep.STEP_PAUSE_MS * 3);
        assertEquals(List.of(6), chosen);

        // The message size makes no screen again: each step of it is chosen at once, as before.
        final SeekBar message = screen.slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.MESSAGE), 4);
        final List<Integer> messageChosen = new ArrayList<>();
        message.setOnSeekBarChangeListener(new AirFocusKeep.Steps(message, false, progress -> { }, progress -> {
            messageChosen.add(progress);
            return false;
        }));
        assertTrue(arrow(message));
        assertEquals(List.of(5), messageChosen);
    }

    @Test
    public void a_step_waits_while_a_sheet_or_a_menu_holds_the_window()
    {
        final ActivityController<Screen> controller = open();
        final SeekBar slider = controller.get().slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.INTERFACE), 3);
        final List<Integer> chosen = new ArrayList<>();
        slider.setOnSeekBarChangeListener(new AirFocusKeep.Steps(slider, true, progress -> { }, progress -> {
            chosen.add(progress);
            return true;
        }));

        assertTrue(arrow(slider));
        controller.windowFocusChanged(false);
        idle(AirFocusKeep.STEP_PAUSE_MS * 4);
        assertEquals("the screen is not made again under it", List.of(), chosen);

        controller.windowFocusChanged(true);
        idle(AirFocusKeep.STEP_PAUSE_MS + 100L);
        assertEquals(List.of(4), chosen);
    }

    @Test
    public void three_arrow_steps_left_before_the_pause_are_kept_and_in_force_chosen_once()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, false);
        final Screen screen = open().get();
        final int start = AirTextSettings.sliderProgress(KqTypeScale.Kind.INTERFACE, ProfileAppearance.interfaceSize());
        final SeekBar slider = screen.slider(AirTextSettings.sliderSteps(KqTypeScale.Kind.INTERFACE), start);
        final int[] remakes = {0};
        // What the interface size's slider chooses: the size into the profile, the screen made again when it changed.
        final AirFocusKeep.Steps steps = new AirFocusKeep.Steps(slider, true, progress -> { }, progress -> {
            final boolean changed = AirTextSettings.pickSize(KqTypeScale.Kind.INTERFACE, AirTextSettings.sliderFactor(
                    KqTypeScale.Kind.INTERFACE, progress));
            if (changed)
            {
                remakes[0]++;
            }
            return changed;
        });
        slider.setOnSeekBarChangeListener(steps);
        final int writes = row.writes;

        assertTrue(arrow(slider));
        assertTrue(arrow(slider));
        assertTrue(arrow(slider));
        idle(AirFocusKeep.STEP_PAUSE_MS - 500L);
        assertEquals("nothing chosen yet", writes, row.writes);

        // The section left, or the screen paused, before the pause ends.
        assertTrue("chosen now, and the screen made again in it", steps.chooseWaiting());
        final float size = AirTextSettings.sliderFactor(KqTypeScale.Kind.INTERFACE, start + 3);
        assertEquals("the size shown is the size kept", size, ProfileAppearance.interfaceSize(), 0f);
        final Context base = ApplicationProvider.getApplicationContext();
        assertEquals("an activity made now is made in it",
                     KqInterfaceSize.fontScale(base.getResources().getConfiguration().fontScale, size),
                     KqInterfaceSize.attach(base).getResources().getConfiguration().fontScale, 1e-6f);
        assertEquals("written once", writes + 1, row.writes);
        assertEquals(1, remakes[0]);

        idle(AirFocusKeep.STEP_PAUSE_MS * 3);
        assertEquals("and once only", writes + 1, row.writes);
        assertEquals(1, remakes[0]);
        assertFalse(steps.chooseWaiting());
    }

    @Test
    public void a_step_that_waits_as_the_activity_closes_is_kept_and_the_activity_is_not_made_again()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, false);
        final ActivityController<Pausing> controller = screens.build(Pausing.class).setup();
        controller.windowFocusChanged(true);
        idle(100L);
        final Pausing screen = controller.get();
        final KqTypeScale.Kind kind = KqTypeScale.Kind.INTERFACE;
        final int start = AirTextSettings.sliderProgress(kind, ProfileAppearance.interfaceSize());
        final SeekBar slider = screen.slider(AirTextSettings.sliderSteps(kind), start);
        // What the interface size's slider chooses: the size into the profile, and Settings makes the activity again.
        final AirFocusKeep.Steps steps = new AirFocusKeep.Steps(slider, true, progress -> { }, progress -> {
            if (AirTextSettings.pickSize(kind, AirTextSettings.sliderFactor(kind, progress)))
            {
                SettingsTabFragment.remakeInInterfaceSize(screen, screen.root, "slider");
                return true;
            }
            return false;
        });
        slider.setOnSeekBarChangeListener(steps);
        screen.pausing = steps::chooseWaiting;
        final int writes = row.writes;

        // The app left with Home before the pause ends: chosen, and the activity made again in it, as before.
        assertTrue(arrow(slider));
        controller.pause();
        assertEquals(AirTextSettings.sliderFactor(kind, start + 1), ProfileAppearance.interfaceSize(), 0f);
        assertEquals(writes + 1, row.writes);
        assertEquals(1, screen.remade);
        assertNotNull("the control to focus in the activity made again", AirFocusKeep.takeKept());
        controller.resume();
        controller.windowFocusChanged(true);
        idle(100L);

        // Closed by Back before the pause ends: the size kept, the step gone, the activity that finishes left alone.
        assertTrue(arrow(slider));
        idle(AirFocusKeep.STEP_PAUSE_MS - 500L);
        assertEquals("nothing chosen yet", writes + 1, row.writes);
        screen.finish();
        assertTrue(screen.isFinishing());
        controller.pause();
        assertEquals("the size shown is the size kept", AirTextSettings.sliderFactor(kind, start + 2),
                     ProfileAppearance.interfaceSize(), 0f);
        assertEquals("written once", writes + 2, row.writes);
        assertEquals("an activity that finishes is not made again", 1, screen.remade);
        assertNull("nor is a control kept for an activity made later", AirFocusKeep.takeKept());

        controller.stop().destroy();
        idle(AirFocusKeep.STEP_PAUSE_MS * 3);
        assertEquals("nothing waits for the pause any more", writes + 2, row.writes);
        assertEquals(1, screen.remade);
        assertFalse(steps.chooseWaiting());
    }

    // ---- APP-15 level 5g: the warnings drawn again in place (redraw, restoreInPlace, afterWait) ----

    @Test
    public void a_warning_drawn_again_as_it_was_stays_with_talkbacks_focus_and_nothing_is_said_again()
    {
        spoken();
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1", "Words 2");
        screen.column.addView(warnings);
        idle(100L);
        final View words = wordsOf(warnings, 1);
        assertTrue(words.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final String held = AirFocusKeep.keyNow(screen.root);
        assertEquals("w:1", held);
        final int before = told();

        final LinearLayout fresh = warnings(screen, "Words 0", "Words 1", "Words 2");
        AirFocusKeep.redraw(warnings, fresh);
        AirFocusKeep.restoreInPlace(screen.root, held);

        assertSame("the words stay as they were drawn", words, wordsOf(warnings, 1));
        assertTrue("and TalkBack's focus on them", words.createAccessibilityNodeInfo().isAccessibilityFocused());
        assertEquals("the new drawing is left empty", 0, fresh.getChildCount());
        idle(100L);
        assertEquals("TalkBack says nothing again", List.of(), spokenSince(before));
    }

    @Test
    public void a_warning_that_reads_otherwise_is_drawn_anew_and_given_talkbacks_focus_once()
    {
        spoken();
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1");
        screen.column.addView(warnings);
        idle(100L);
        final View first = wordsOf(warnings, 0);
        final View second = wordsOf(warnings, 1);
        final View fix = fixOf(warnings, 1);
        assertTrue(second.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final String held = AirFocusKeep.keyNow(screen.root);
        final int before = told();

        // The same words with another description, and with a state said of them.
        final LinearLayout fresh = warnings(screen, "Words 0", "Words 1");
        wordsOf(fresh, 0).setContentDescription("Words 0, on the light side");
        ViewCompat.setStateDescription(wordsOf(fresh, 1), "Fixed");
        AirFocusKeep.redraw(warnings, fresh);
        AirFocusKeep.restoreInPlace(screen.root, held);
        idle(100L);

        assertNotSame("another description: drawn anew", first, wordsOf(warnings, 0));
        assertNotSame("another state: drawn anew", second, wordsOf(warnings, 1));
        assertSame("a Fix that reads the same stays", fix, fixOf(warnings, 1));
        assertEquals("TalkBack's focus given to the new words, once", List.of("Words 1"), spokenSince(before));
    }

    @Test
    public void a_keep_that_stays_takes_the_margin_of_its_new_drawing_as_a_fix_comes_before_it()
    {
        final Screen screen = open().get();
        // While the fixes are worked out a warning has a Keep alone; then its Fix comes before it.
        final LinearLayout warnings = column(screen, warning(screen, 0, "Words 0", false, true));
        screen.column.addView(warnings);
        idle(100L);
        final View keep = keepOf(warnings, 0);
        assertEquals(0, marginOf(keep));

        AirFocusKeep.redraw(warnings, column(screen, warning(screen, 0, "Words 0", true, true)));
        idle(100L);

        assertSame("the Keep stays", keep, keepOf(warnings, 0));
        assertEquals("after the Fix that came", "w:0:fix", AirFocusKeep.keyOf(buttonsOf(warnings, 0).getChildAt(0)));
        assertEquals("with the margin of its new drawing", GAP, marginOf(keep));
        assertEquals("and laid out with it", fixOf(warnings, 0).getRight() + GAP, keep.getLeft());
    }

    @Test
    public void the_views_a_new_drawing_has_not_go_and_each_place_takes_the_warning_now_in_it()
    {
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1", "Words 2", "Words 3");
        screen.column.addView(warnings);
        idle(100L);
        final View row = warnings.getChildAt(1);
        final View words = wordsOf(warnings, 1);
        final View fix = fixOf(warnings, 1);
        final View last = warnings.getChildAt(3);

        // A Keep of the warning in place 1: the ones after it come up a place.
        AirFocusKeep.redraw(warnings, warnings(screen, "Words 0", "Words 2", "Words 3"));
        idle(100L);

        assertEquals(3, warnings.getChildCount());
        assertSame("a row stays in its place", row, warnings.getChildAt(1));
        assertNotSame("with new words", words, wordsOf(warnings, 1));
        assertEquals("the words of the warning now in it", "Words 2", textOf(wordsOf(warnings, 1)));
        assertSame("its Fix reads the same: it stays", fix, fixOf(warnings, 1));
        assertEquals("Words 3", textOf(wordsOf(warnings, 2)));
        assertNull("the last row goes", last.getParent());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void a_ground_is_compared_by_its_drawing_and_one_of_another_colour_is_drawn_anew()
    {
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1");
        wordsOf(warnings, 0).setBackground(new ColorDrawable(LIGHT));
        wordsOf(warnings, 1).setBackground(new ColorDrawable(LIGHT));
        screen.column.addView(warnings);
        idle(100L);
        final View same = wordsOf(warnings, 0);
        final View other = wordsOf(warnings, 1);

        final LinearLayout fresh = warnings(screen, "Words 0", "Words 1");
        wordsOf(fresh, 0).setBackground(new ColorDrawable(LIGHT));
        wordsOf(fresh, 1).setBackground(new ColorDrawable(DARK));
        AirFocusKeep.redraw(warnings, fresh);

        assertSame("another drawable that draws the same colour: it stays", same, wordsOf(warnings, 0));
        assertNotSame("a ground of another colour: drawn anew", other, wordsOf(warnings, 1));
    }

    /**
     * The new drawing is in no window as it is compared, and the node of a view in none names no class of its own:
     * the role TalkBack reads of it is the class its node names once it is shown, or the one a delegate gives it
     * (AirUi.markAsButton). Plain words stay, a button read as one stays, and a text now read as a button is drawn
     * anew; both Fixes of place 1 are read alike otherwise, as important for accessibility.
     */
    @Test
    public void a_drawing_in_no_window_yet_is_compared_by_the_role_talkback_reads_of_it()
    {
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1");
        AirUi.markAsButton(fixOf(warnings, 0));
        fixOf(warnings, 1).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        screen.column.addView(warnings);
        idle(100L);
        final View words = wordsOf(warnings, 1);
        final View button = fixOf(warnings, 0);
        final View plain = fixOf(warnings, 1);

        final LinearLayout fresh = warnings(screen, "Words 0", "Words 1");
        AirUi.markAsButton(fixOf(fresh, 0));
        AirUi.markAsButton(fixOf(fresh, 1));
        fixOf(fresh, 1).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        assertNull("the node of a view in no window names no class",
                   wordsOf(fresh, 1).createAccessibilityNodeInfo().getClassName());
        AirFocusKeep.redraw(warnings, fresh);

        assertSame("plain words: they stay", words, wordsOf(warnings, 1));
        assertSame("a button read as one: it stays", button, fixOf(warnings, 0));
        assertNotSame("a text now read as a button: drawn anew", plain, fixOf(warnings, 1));
    }

    /**
     * The words of a warning start their lines at the start, as the screens make them (AirScreenKit.text). Added to its
     * row, a text of the new drawing has that alignment reset until it is measured (ViewGroup.addView,
     * View.resetRtlProperties): compared so, the words shown, measured in their window, read otherwise than the same
     * words drawn again, and were drawn anew at each drawing in place, TalkBack's focus going with them
     * (drawnAlignment). Now they stay with it, and TalkBack says nothing again. The app says it supports right to
     * left (android:supportsRtl), and so does the application here: the unit tests have no manifest of the app, and a
     * view of an application that does not say so resolves every alignment to the default (View.resolveTextAlignment).
     */
    @Test
    public void words_that_start_their_lines_at_the_start_stay_as_they_are_drawn_again()
    {
        spoken();
        final Screen screen = open().get();
        final ApplicationInfo application = screen.getApplicationInfo();
        final int flags = application.flags;
        application.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        try
        {
            final LinearLayout warnings = column(screen, startingWarning(screen, 0, "Words 0"),
                                                 startingWarning(screen, 1, "Words 1"));
            screen.column.addView(warnings);
            idle(100L);
            final View words = wordsOf(warnings, 1);
            assertEquals("shown, the words start their lines at the start", View.TEXT_ALIGNMENT_VIEW_START,
                         words.getTextAlignment());
            assertTrue(words.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            final String held = AirFocusKeep.keyNow(screen.root);
            final int before = told();

            final LinearLayout fresh = column(screen, startingWarning(screen, 0, "Words 0"),
                                              startingWarning(screen, 1, "Words 1"));
            assertEquals("added to its row, a text of the new drawing has the default until it is measured",
                         View.TEXT_ALIGNMENT_GRAVITY, wordsOf(fresh, 1).getTextAlignment());
            AirFocusKeep.redraw(warnings, fresh);
            AirFocusKeep.restoreInPlace(screen.root, held);

            assertSame("the words stay as they were drawn", words, wordsOf(warnings, 1));
            assertTrue("and TalkBack's focus on them", words.createAccessibilityNodeInfo().isAccessibilityFocused());
            idle(100L);
            assertEquals("TalkBack says nothing again", List.of(), spokenSince(before));
        }
        finally
        {
            application.flags = flags;
        }
    }

    @Test
    public void the_key_given_is_the_one_restore_gives_the_focus_by_and_no_focus_moves()
    {
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0");
        screen.column.addView(warnings);
        idle(100L);
        assertTrue(screen.choice(1).requestFocus());

        assertEquals("a keyboard: past the words, which take none of its focus", "w:0:fix",
                     AirFocusKeep.keyGiven(screen.root, "w:0", "w:0:fix", "w:0:keep"));
        assertEquals("nor a field that opens the keyboard", "choice:2",
                     AirFocusKeep.keyGiven(screen.root, "field", "choice:2"));
        assertNull("none of them on the screen", AirFocusKeep.keyGiven(screen.root, "w:3", "w:3:fix"));
        spoken();
        assertEquals("TalkBack: the first of them shown", "w:0",
                     AirFocusKeep.keyGiven(screen.root, "w:0", "w:0:fix", "w:0:keep"));
        assertEquals("a field too", "field", AirFocusKeep.keyGiven(screen.root, "field", "choice:2"));
        assertTrue("no focus moved", screen.choice(1).isFocused());
        assertFalse(wordsOf(warnings, 0).createAccessibilityNodeInfo().isAccessibilityFocused());
    }

    @Test
    public void after_a_wait_the_focus_comes_on_by_the_keys_it_waited_by_unless_it_was_moved_meanwhile()
    {
        final Screen screen = open().get();
        // While the fixes are worked out a warning has a Keep alone: a keyboard's focus waits there for its Fix.
        final LinearLayout warnings = column(screen, warning(screen, 0, "Words 0", false, true));
        screen.column.addView(warnings);
        idle(100L);
        final String[] waits = {"w:0", "w:0:fix", "w:0:keep", "choice:0"};
        assertTrue(keepOf(warnings, 0).requestFocus());
        assertArrayEquals("where the wait gave it: the keys it waited by", waits,
                          AirFocusKeep.afterWait(screen.root, waits));

        assertTrue(screen.choice(0).requestFocus());
        assertArrayEquals("moved meanwhile, also to another of those keys: where it stands", new String[]{"choice:0"},
                          AirFocusKeep.afterWait(screen.root, waits));
        assertArrayEquals("nothing waited: where it stands", new String[]{"choice:0"},
                          AirFocusKeep.afterWait(screen.root, null));

        spoken();
        assertTrue(wordsOf(warnings, 0).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                                                                   null));
        assertArrayEquals("TalkBack's, on the words the wait gave it to", waits,
                          AirFocusKeep.afterWait(screen.root, waits));
    }

    @Test
    public void a_restore_in_place_gives_nothing_while_the_focus_stands_where_it_would_give_it()
    {
        spoken();
        final Screen screen = open().get();
        assertTrue(screen.choice(1).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        int before = told();
        AirFocusKeep.restoreInPlace(screen.root, "choice:1");
        screen.root.requestLayout();
        idle(100L);
        assertEquals("nothing said again", List.of(), spokenSince(before));

        // restore itself gives it again at the next frame, after the traversal took it off (spokenSince): the
        // frame above was drawn.
        assertTrue(screen.choice(1).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        before = told();
        AirFocusKeep.restore(screen.root, "choice:1");
        screen.root.requestLayout();
        idle(100L);
        assertEquals(List.of("Choice 1"), spokenSince(before));

        // A focus that stands elsewhere is given as restore gives it.
        assertTrue(screen.choice(3).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        before = told();
        AirFocusKeep.restoreInPlace(screen.root, "choice:2");
        screen.root.requestLayout();
        idle(100L);
        assertEquals(List.of("Choice 2"), spokenSince(before));
    }

    // ---- APP-15 level 5h: Chat wallpaper drawn again in place ----

    /**
     * A colour of Solid colour on Chat wallpaper is a frame of the platform (AirColoursActivity.chip): its target, the
     * frame of its ring and its dot in it. Drawn again as it was, it stays with TalkBack's focus on it, and nothing is
     * said again; the frame of its ring stays too, and its dot, a view that draws itself, is drawn anew in it.
     */
    @Test
    public void a_frame_of_the_platform_that_reads_and_looks_as_before_stays_with_talkbacks_focus()
    {
        spoken();
        final Screen screen = open().get();
        final LinearLayout colours = colours(screen, 1);
        screen.column.addView(colours);
        idle(100L);
        final ViewGroup chip = (ViewGroup) colours.getChildAt(1);
        final ViewGroup ring = (ViewGroup) chip.getChildAt(0);
        final View dot = ring.getChildAt(0);
        assertTrue(chip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final String held = AirFocusKeep.keyNow(screen.root);
        assertEquals("c:1", held);
        final int before = told();

        AirFocusKeep.redraw(colours, colours(screen, 1));
        AirFocusKeep.restoreInPlace(screen.root, held);

        assertSame("the colour stays as it was drawn", chip, colours.getChildAt(1));
        assertSame("and the frame of its ring", ring, chip.getChildAt(0));
        assertNotSame("its dot, which draws itself, is drawn anew", dot, ring.getChildAt(0));
        assertTrue("TalkBack's focus stays on it", chip.createAccessibilityNodeInfo().isAccessibilityFocused());
        idle(100L);
        assertEquals("TalkBack says nothing again", List.of(), spokenSince(before));
    }

    /**
     * What is drawn over a view is its look too, as its ground is (a ripple, the selection of a row): a frame drawn
     * over alike stays; one with nothing over it now, or something of another kind, is drawn anew.
     */
    @Test
    public void a_frame_drawn_over_alike_stays_and_one_drawn_over_otherwise_is_drawn_anew()
    {
        final Screen screen = open().get();
        final LinearLayout frames = frames(screen, new ColorDrawable(LIGHT), new ColorDrawable(LIGHT),
                                           new ColorDrawable(LIGHT));
        screen.column.addView(frames);
        idle(100L);
        final View alike = frames.getChildAt(0);
        final View bare = frames.getChildAt(1);
        final View other = frames.getChildAt(2);

        AirFocusKeep.redraw(frames, frames(screen, new ColorDrawable(LIGHT), null, new GradientDrawable()));

        assertSame("drawn over alike: it stays", alike, frames.getChildAt(0));
        assertNotSame("nothing over it now: drawn anew", bare, frames.getChildAt(1));
        assertNotSame("something of another kind over it: drawn anew", other, frames.getChildAt(2));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void what_is_drawn_over_a_view_is_compared_by_its_drawing_and_another_colour_is_drawn_anew()
    {
        final Screen screen = open().get();
        final LinearLayout warnings = warnings(screen, "Words 0", "Words 1");
        warnings.getChildAt(0).setForeground(new ColorDrawable(LIGHT));
        warnings.getChildAt(1).setForeground(new ColorDrawable(LIGHT));
        screen.column.addView(warnings);
        idle(100L);
        final View same = warnings.getChildAt(0);
        final View other = warnings.getChildAt(1);

        final LinearLayout fresh = warnings(screen, "Words 0", "Words 1");
        fresh.getChildAt(0).setForeground(new ColorDrawable(LIGHT));
        fresh.getChildAt(1).setForeground(new ColorDrawable(DARK));
        AirFocusKeep.redraw(warnings, fresh);

        assertSame("another drawable over it that draws the same colour: it stays", same, warnings.getChildAt(0));
        assertNotSame("another colour over it: drawn anew", other, warnings.getChildAt(1));
    }

    /**
     * The gravity of a row, the least size of a view, whether it is clipped to its outline and how the words of a text
     * break are its look too (the tiles of Chat wallpaper and its rows set them): a row drawn alike stays, one drawn
     * otherwise is drawn anew, and so are words that break otherwise, in a row that stays.
     */
    @Test
    public void a_row_of_another_gravity_least_size_or_clip_and_words_that_break_otherwise_are_drawn_anew()
    {
        final Screen screen = open().get();
        final LinearLayout shown = column(screen, line(screen), line(screen), line(screen), line(screen),
                                          line(screen));
        screen.column.addView(shown);
        idle(100L);
        final View[] lines = new View[shown.getChildCount()];
        for (int i = 0; i < lines.length; i++)
        {
            lines[i] = shown.getChildAt(i);
        }
        final View words = ((ViewGroup) lines[4]).getChildAt(0);

        final LinearLayout fresh = column(screen, line(screen), line(screen), line(screen), line(screen),
                                          line(screen));
        ((LinearLayout) fresh.getChildAt(1)).setGravity(Gravity.CENTER);
        fresh.getChildAt(2).setMinimumHeight(LEAST);
        fresh.getChildAt(3).setClipToOutline(true);
        ((TextView) ((ViewGroup) fresh.getChildAt(4)).getChildAt(0)).setHyphenationFrequency(
                Layout.HYPHENATION_FREQUENCY_NORMAL);
        AirFocusKeep.redraw(shown, fresh);

        assertSame("drawn alike: it stays", lines[0], shown.getChildAt(0));
        assertNotSame("another gravity: drawn anew", lines[1], shown.getChildAt(1));
        assertNotSame("another least height: drawn anew", lines[2], shown.getChildAt(2));
        assertNotSame("clipped to its outline now: drawn anew", lines[3], shown.getChildAt(3));
        assertSame("the row of words that break otherwise stays", lines[4], shown.getChildAt(4));
        assertNotSame("and its words are drawn anew", words, ((ViewGroup) shown.getChildAt(4)).getChildAt(0));
    }

    /**
     * A row read as one answer of a choice (AirSettingRow.asChoice: Your photo, with a photo) is read checked or not
     * by its delegate: drawn again read as before, it stays; read otherwise, it is drawn anew.
     */
    @Test
    public void a_choice_read_checked_otherwise_is_drawn_anew()
    {
        final Screen screen = open().get();
        final LinearLayout shown = column(screen, choice(screen, true), choice(screen, true));
        screen.column.addView(shown);
        idle(100L);
        final View alike = shown.getChildAt(0);
        final View other = shown.getChildAt(1);

        AirFocusKeep.redraw(shown, column(screen, choice(screen, true), choice(screen, false)));

        assertSame("read checked as before: it stays", alike, shown.getChildAt(0));
        assertNotSame("read not checked now: drawn anew", other, shown.getChildAt(1));
    }

    /**
     * The tiles of Chat wallpaper are in a group of the screen's own that only lays them out
     * (AirWallpaperActivity.Grid): drawn again, the group stays, a tile that reads and looks as before stays in it,
     * and the two whose choice moved are drawn anew. The group is not shown: it lays its tiles out by the app's
     * resources, which the unit tests do not load.
     */
    @Test
    public void the_grid_of_the_tiles_stays_and_keeps_a_tile_that_reads_as_before()
    {
        final Screen screen = open().get();
        final LinearLayout shown = holding(screen, grid(screen, 1));
        final ViewGroup grid = (ViewGroup) shown.getChildAt(0);
        final View still = grid.getChildAt(0);
        final View was = grid.getChildAt(1);
        final View now = grid.getChildAt(2);

        AirFocusKeep.redraw(shown, holding(screen, grid(screen, 2)));

        assertSame("the grid stays", grid, shown.getChildAt(0));
        assertSame("a tile that reads and looks as before stays in it", still, grid.getChildAt(0));
        assertNotSame("the tile chosen before: drawn anew", was, grid.getChildAt(1));
        assertNotSame("the tile chosen now: drawn anew", now, grid.getChildAt(2));
    }

    /**
     * KHANDAQ (APP-15 level 5h): a group of the app's own that only lays out its views (AirFocusKeep.PlainGroup) is
     * compared as a row of the platform is: drawn again alike it stays, the views of its new drawing laid in it in
     * place, and it is told of the drawing it stood for (stoodFor), whose views that stayed stand for the ones shown
     * (standing). One that is not plain now, and a group of the app's own with no mark, are drawn anew; a view drawn
     * anew stands for itself.
     */
    @Test
    public void a_plain_group_of_the_app_stays_and_is_told_of_the_drawing_it_stood_for()
    {
        final Screen screen = open().get();
        final LinearLayout shown = column(screen, plain(screen, true), plain(screen, false), new Unmarked(screen));
        screen.column.addView(shown);
        idle(100L);
        final Plain group = (Plain) shown.getChildAt(0);
        final View words = group.getChildAt(0);
        final View notNow = shown.getChildAt(1);
        final View other = shown.getChildAt(2);
        final Plain next = plain(screen, true);
        final View nextWords = next.getChildAt(0);

        AirFocusKeep.redraw(shown, column(screen, next, plain(screen, false), new Unmarked(screen)));

        assertSame("a plain group drawn alike stays", group, shown.getChildAt(0));
        assertSame("and its words in it", words, group.getChildAt(0));
        assertSame("it is told of the drawing it stood for", next, group.told);
        assertSame("which stands for it", group, AirFocusKeep.standing(next));
        assertSame("and whose words stand for those shown", words, AirFocusKeep.standing(nextWords));
        assertNotSame("a group not plain now: drawn anew", notNow, shown.getChildAt(1));
        assertNull("and told of nothing", ((Plain) shown.getChildAt(1)).told);
        assertNotSame("a group of the app's own with no mark: drawn anew", other, shown.getChildAt(2));
        assertSame("a view drawn anew stands for itself", shown.getChildAt(2),
                   AirFocusKeep.standing(shown.getChildAt(2)));
    }

    /**
     * KHANDAQ (APP-15 level 6): a padding set by start and end (View.setPaddingRelative: the pills of Your colours)
     * is compared by its start and its end. The view shown resolved them on a screen from right to left, its start on
     * the right, and its new drawing, in no window yet, from left to right: compared by left and right, a row drawn
     * alike was never the same and was drawn anew, and one with its start and end swapped was the same. A padding set
     * by left and right is compared by them, and one set the other way than before is drawn anew. The application
     * says it supports right to left, as the app does
     * (words_that_start_their_lines_at_the_start_stay_as_they_are_drawn_again).
     */
    @Test
    public void a_padding_set_by_start_and_end_is_compared_by_them_from_right_to_left()
    {
        final Screen screen = open().get();
        final ApplicationInfo application = screen.getApplicationInfo();
        final int flags = application.flags;
        application.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        try
        {
            final LinearLayout shown = column(screen, padded(screen, true, START, END),
                                              padded(screen, true, START, END), padded(screen, false, START, END),
                                              padded(screen, true, START, END));
            shown.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            screen.column.addView(shown);
            idle(100L);
            final View[] rows = new View[shown.getChildCount()];
            for (int i = 0; i < rows.length; i++)
            {
                rows[i] = shown.getChildAt(i);
            }
            assertEquals("shown from right to left, its start on the right", START, rows[0].getPaddingRight());

            AirFocusKeep.redraw(shown, column(screen, padded(screen, true, START, END),
                                              padded(screen, true, END, START), padded(screen, false, START, END),
                                              padded(screen, false, START, END)));

            assertSame("the same start and end: it stays", rows[0], shown.getChildAt(0));
            assertNotSame("its start and end swapped: drawn anew", rows[1], shown.getChildAt(1));
            assertSame("the same left and right: it stays", rows[2], shown.getChildAt(2));
            assertNotSame("set by start and end, drawn again by left and right: drawn anew", rows[3],
                          shown.getChildAt(3));
        }
        finally
        {
            application.flags = flags;
        }
    }

    /**
     * KHANDAQ (APP-15 level 6): the direction of a text is compared (View.getTextDirection: the label and the whole ID
     * of the card of a link are set left to right, LinkCardActivity.renderCard). A text set left to right, drawn again
     * so, stays, and one that takes its direction from its group, drawn again so, stays; a text drawn again in the
     * other direction is drawn anew. The texts are shown on a screen from right to left, and the application says it
     * supports right to left, as the app does (a_padding_set_by_start_and_end_is_compared_by_them_from_right_to_left).
     */
    @Test
    public void a_text_set_in_another_direction_is_drawn_anew_and_one_in_the_same_stays()
    {
        final Screen screen = open().get();
        final ApplicationInfo application = screen.getApplicationInfo();
        final int flags = application.flags;
        application.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        try
        {
            final LinearLayout shown = column(screen, directed(screen, View.TEXT_DIRECTION_LTR),
                                              directed(screen, View.TEXT_DIRECTION_LTR),
                                              directed(screen, View.TEXT_DIRECTION_INHERIT),
                                              directed(screen, View.TEXT_DIRECTION_INHERIT));
            shown.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            screen.column.addView(shown);
            idle(100L);
            final View[] texts = new View[shown.getChildCount()];
            for (int i = 0; i < texts.length; i++)
            {
                texts[i] = ((ViewGroup) shown.getChildAt(i)).getChildAt(0);
            }
            assertEquals("shown left to right", View.TEXT_DIRECTION_LTR, texts[0].getTextDirection());

            AirFocusKeep.redraw(shown, column(screen, directed(screen, View.TEXT_DIRECTION_LTR),
                                              directed(screen, View.TEXT_DIRECTION_INHERIT),
                                              directed(screen, View.TEXT_DIRECTION_INHERIT),
                                              directed(screen, View.TEXT_DIRECTION_LTR)));

            assertSame("left to right as before: it stays", texts[0], ((ViewGroup) shown.getChildAt(0)).getChildAt(0));
            assertNotSame("left to right no more: drawn anew", texts[1],
                          ((ViewGroup) shown.getChildAt(1)).getChildAt(0));
            assertSame("its direction from its group as before: it stays", texts[2],
                       ((ViewGroup) shown.getChildAt(2)).getChildAt(0));
            assertNotSame("left to right now: drawn anew", texts[3], ((ViewGroup) shown.getChildAt(3)).getChildAt(0));
        }
        finally
        {
            application.flags = flags;
        }
    }

    /**
     * KHANDAQ (APP-15 level 6): a line that says its words (AirUi.sayOnLine: a failure under a button, the card of a
     * link) is described as them for SpokenOnce.SAYING_MS, and that description is not its own: drawn again with the
     * same words, it stays as it is, and says them to their end. Before, it was not the same as its new drawing, which
     * has no description, and was drawn anew as it said them: a screen reader that had not read the change yet could
     * miss them. A line described by words of its own is drawn anew when drawn again without them.
     */
    @Test
    public void a_line_that_says_its_words_stays_as_it_is_drawn_again_with_them()
    {
        final Screen screen = open().get();
        final TextView saying = wordsLine(screen);
        final TextView described = wordsLine(screen);
        described.setContentDescription("Words");
        final LinearLayout shown = holding(screen, saying);
        shown.addView(described);
        screen.column.addView(shown);
        idle(100L);
        final SpokenOnce says = AirUi.heldForWords(saying, null);
        assertNotNull("the line says its words itself", says);
        says.say("Words");
        assertTrue("and says them now", says.saying());

        final LinearLayout fresh = holding(screen, wordsLine(screen));
        fresh.addView(wordsLine(screen));
        AirFocusKeep.redraw(shown, fresh);

        assertSame("a line that says its words, drawn again with them: it stays", saying, shown.getChildAt(0));
        assertTrue("and says them still", says.saying());
        assertNotSame("a line described by words of its own, drawn again without them: drawn anew", described,
                      shown.getChildAt(1));
        idle(SpokenOnce.SAYING_MS + 100L);
        assertFalse("said to their end", says.saying());
        assertNull("and described as nothing after", saying.getContentDescription());
    }

    // ---- the means ----

    private ActivityController<Screen> open()
    {
        final ActivityController<Screen> controller = screens.build(Screen.class).setup();
        controller.windowFocusChanged(true);
        idle(100L);
        return controller;
    }

    private static Screen remake(final ActivityController<Screen> controller)
    {
        controller.recreate();
        controller.visible();
        controller.windowFocusChanged(true);
        idle(100L);
        return controller.get();
    }

    /** TalkBack on: the screen reader of touch exploration. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    /** How many events the screens told TalkBack so far. */
    private int told()
    {
        return shadowOf(accessibility).getSentAccessibilityEvents().size();
    }

    /**
     * The words of each control TalkBack's focus was given to after the first {@code before} events. (A window of
     * Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next traversal:
     * the events tell where it went.)
     */
    private List<String> spokenSince(final int before)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> spoken = new ArrayList<>();
        for (int i = before; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                spoken.add(event.getText().isEmpty() ? "" : event.getText().get(0).toString());
            }
        }
        return spoken;
    }

    /**
     * KHANDAQ (APP-15 level 5g): the warnings {@code words}, drawn as Your colours and the screen of an import draw
     * theirs (AirColoursActivity.warningRow): a row for each, keyed by its place, with its words, then a row of its
     * Fix and its Keep.
     */
    private static LinearLayout warnings(final Context context, final String... words)
    {
        final LinearLayout[] rows = new LinearLayout[words.length];
        for (int place = 0; place < words.length; place++)
        {
            rows[place] = warning(context, place, words[place], true, true);
        }
        return column(context, rows);
    }

    private static LinearLayout column(final Context context, final LinearLayout... rows)
    {
        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        for (final LinearLayout row : rows)
        {
            column.addView(row);
        }
        return column;
    }

    /** The warning in {@code place}: its words, then its Fix ({@code fix}) and its Keep ({@code keep}), GAP apart. */
    private static LinearLayout warning(final Context context, final int place, final String words, final boolean fix,
                                        final boolean keep)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final TextView text = new TextView(context);
        text.setText(words);
        row.addView(AirFocusKeep.mark(text, AirFocusKeep.key("w", place)));
        final LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        if (fix)
        {
            buttons.addView(AirFocusKeep.mark(press(context, "Fix"), AirFocusKeep.key("w", place) + ":fix"), apart(0));
        }
        if (keep)
        {
            buttons.addView(AirFocusKeep.mark(press(context, "Keep"), AirFocusKeep.key("w", place) + ":keep"),
                            apart(buttons.getChildCount() == 0 ? 0 : GAP));
        }
        row.addView(buttons);
        return row;
    }

    /**
     * KHANDAQ (APP-15 level 5g): the warning in {@code place} with its words made to start their lines at the start
     * before its row holds them, as the kit makes a text and warningRow then puts it in the row (AirScreenKit.text;
     * the unit tests have none of the app's resources, which the kit's text appearance and ink are); then its Fix.
     */
    private static LinearLayout startingWarning(final Context context, final int place, final String words)
    {
        final LinearLayout row = warning(context, place, words, true, false);
        final TextView text = new TextView(context);
        text.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        text.setText(words);
        row.removeViewAt(0);
        row.addView(AirFocusKeep.mark(text, AirFocusKeep.key("w", place)), 0);
        return row;
    }

    /**
     * KHANDAQ (APP-15 level 5h): three colours in a row, keyed by their place, as Chat wallpaper draws those of Solid
     * colour (AirColoursActivity.chip): a target said by its colour, chosen for {@code chosen}, around the frame of
     * its ring (drawn for the one chosen) around its dot.
     */
    private static LinearLayout colours(final Context context, final int chosen)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int place = 0; place < 3; place++)
        {
            final View dot = new View(context);
            dot.setBackground(new ColorDrawable(place == 1 ? LIGHT : DARK));
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final FrameLayout ring = new FrameLayout(context);
            ring.setPadding(4, 4, 4, 4);
            if (place == chosen)
            {
                final GradientDrawable outline = new GradientDrawable();
                outline.setShape(GradientDrawable.OVAL);
                outline.setStroke(2, DARK);
                ring.setBackground(outline);
            }
            ring.addView(dot, new FrameLayout.LayoutParams(SIDE, SIDE));
            final FrameLayout target = new FrameLayout(context);
            target.addView(ring);
            target.setContentDescription(place == 1 ? "#eef1f5" : "#1c252f");
            target.setSelected(place == chosen);
            target.setFocusable(true);
            target.setClickable(true);
            AirUi.markAsButton(target);
            row.addView(AirFocusKeep.mark(target, AirFocusKeep.key("c", place)));
        }
        return row;
    }

    /** Frames keyed by their place, each with words in it and {@code over} drawn over it. */
    private static LinearLayout frames(final Context context, final android.graphics.drawable.Drawable... over)
    {
        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        for (int place = 0; place < over.length; place++)
        {
            final TextView words = new TextView(context);
            words.setText("Frame " + place);
            final FrameLayout frame = new FrameLayout(context);
            frame.addView(words);
            frame.setForeground(over[place]);
            column.addView(AirFocusKeep.mark(frame, AirFocusKeep.key("f", place)));
        }
        return column;
    }

    /** KHANDAQ (APP-15 level 6): a row of words in the direction {@code direction} (View.setTextDirection). */
    private static LinearLayout directed(final Context context, final int direction)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView words = wordsLine(context);
        words.setTextDirection(direction);
        row.addView(words);
        return row;
    }

    /** KHANDAQ (APP-15 level 6): a line of words, "Words". */
    private static TextView wordsLine(final Context context)
    {
        final TextView line = new TextView(context);
        line.setText("Words");
        return line;
    }

    /**
     * KHANDAQ (APP-15 level 6): a row of words with its padding set by start and end ({@code relative}), else by left
     * and right: {@code start} or the left, then {@code end} or the right.
     */
    private static LinearLayout padded(final Context context, final boolean relative, final int start, final int end)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView words = new TextView(context);
        words.setText("Words");
        row.addView(words);
        if (relative)
        {
            row.setPaddingRelative(start, 0, end, 0);
        }
        else
        {
            row.setPadding(start, 0, end, 0);
        }
        return row;
    }

    /** A row of words that break as the tiles of Chat wallpaper say their names: never inside a word. */
    private static LinearLayout line(final Context context)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final TextView words = new TextView(context);
        words.setText("Words");
        words.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        row.addView(words);
        return row;
    }

    /** A row read as one answer of a choice, checked for {@code checked}, as AirSettingRow.asChoice reads its own. */
    private static LinearLayout choice(final Context context, final boolean checked)
    {
        final LinearLayout row = new LinearLayout(context);
        final TextView words = new TextView(context);
        words.setText("Answer");
        row.addView(words);
        row.setFocusable(true);
        row.setClickable(true);
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(RadioButton.class.getName());
                info.setCheckable(true);
                info.setChecked(checked);
            }
        });
        return row;
    }

    /**
     * Three tiles in the group of Chat wallpaper's tiles, keyed by their place, each said by its name and chosen for
     * {@code chosen}, its name under it, as AirWallpaperActivity.tile draws them.
     */
    private static ViewGroup grid(final Context context, final int chosen)
    {
        final ViewGroup grid = new AirWallpaperActivity.Grid(context);
        for (int place = 0; place < 3; place++)
        {
            final TextView name = new TextView(context);
            name.setText("Tile " + place);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.addView(name);
            tile.setContentDescription("Tile " + place);
            tile.setSelected(place == chosen);
            tile.setFocusable(true);
            tile.setClickable(true);
            grid.addView(AirFocusKeep.mark(tile, AirFocusKeep.key("t", place)));
        }
        return grid;
    }

    /** KHANDAQ (APP-15 level 5h): a group of words, marked plain (AirFocusKeep.PlainGroup) now or not. */
    private static Plain plain(final Context context, final boolean now)
    {
        final Plain group = new Plain(context, now);
        final TextView words = new TextView(context);
        words.setText("Words");
        group.addView(words);
        return group;
    }

    /** A group of the app's own that only lays out its views, plain now or not; what it was told it stood for. */
    private static final class Plain extends LinearLayout implements AirFocusKeep.PlainGroup
    {
        private final boolean now;
        @Nullable
        View told;

        Plain(final Context context, final boolean now)
        {
            super(context);
            this.now = now;
        }

        @Override
        public boolean plainNow()
        {
            return now;
        }

        @Override
        public void stoodFor(@NonNull final View fresh)
        {
            told = fresh;
        }
    }

    /** A group of the app's own with no mark. */
    private static final class Unmarked extends LinearLayout
    {
        Unmarked(final Context context)
        {
            super(context);
        }
    }

    /** A column holding {@code view}, in no window. */
    private static LinearLayout holding(final Context context, final View view)
    {
        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(view);
        return column;
    }

    /** A text that is pressed, as the Fix and the Keep of the screens (AirScreenKit.button). */
    private static TextView press(final Context context, final String words)
    {
        final TextView button = new TextView(context);
        button.setText(words);
        button.setFocusable(true);
        button.setClickable(true);
        return button;
    }

    private static LinearLayout.LayoutParams apart(final int marginStart)
    {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(marginStart);
        return params;
    }

    private static View wordsOf(final ViewGroup warnings, final int place)
    {
        return ((ViewGroup) warnings.getChildAt(place)).getChildAt(0);
    }

    private static ViewGroup buttonsOf(final ViewGroup warnings, final int place)
    {
        return (ViewGroup) ((ViewGroup) warnings.getChildAt(place)).getChildAt(1);
    }

    private static View fixOf(final ViewGroup warnings, final int place)
    {
        return keyed(buttonsOf(warnings, place), AirFocusKeep.key("w", place) + ":fix");
    }

    private static View keepOf(final ViewGroup warnings, final int place)
    {
        return keyed(buttonsOf(warnings, place), AirFocusKeep.key("w", place) + ":keep");
    }

    private static View keyed(final ViewGroup group, final String key)
    {
        for (int i = 0; i < group.getChildCount(); i++)
        {
            if (key.equals(AirFocusKeep.keyOf(group.getChildAt(i))))
            {
                return group.getChildAt(i);
            }
        }
        throw new AssertionError("no " + key);
    }

    private static int marginOf(final View view)
    {
        return ((LinearLayout.LayoutParams) view.getLayoutParams()).getMarginStart();
    }

    private static String textOf(final View view)
    {
        return ((TextView) view).getText().toString();
    }

    /** A step by a keyboard's arrow: the slider moves by its key increment, as no finger moves it. */
    private static boolean arrow(final SeekBar slider)
    {
        return slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, new KeyEvent(KeyEvent.ACTION_DOWN,
                                                                          KeyEvent.KEYCODE_DPAD_RIGHT));
    }

    private static void idle(final long millis)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }
}
