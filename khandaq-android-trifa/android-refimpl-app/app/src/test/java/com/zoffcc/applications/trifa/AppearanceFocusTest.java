package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Looper;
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
import android.widget.ScrollView;
import android.widget.SeekBar;

import androidx.appcompat.app.AppCompatDelegate;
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
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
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
