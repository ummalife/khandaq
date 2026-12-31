package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowChoreographer;
import org.robolectric.util.ReflectionHelpers;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): the band of a message (AirBand.show) says the
 * sender and the text once it came down, by its words, a live region described as them for a moment (SpokenOnce):
 * once, in sight, not before its way down is over, with animations on and off; it comes down from above the screen.
 * Put away on its way down, in sight, it says nothing, and nothing is said as it goes. After the words the band reads
 * as before: one button with the sender and the text, what a tap opens and Put away; the words that said them are no
 * button and have no hint, as a live region is read with its role and its hint.
 * <p>
 * What a screen reader hears is read as TalkBack reads the events (SpokenHeard), after each step of the main thread's
 * clock ({@link Steps}), each with the band's state then and the live region of the window that says it, by its name
 * and whether it is in sight. Frames come on the clock, one each 16 ms as a screen draws them, from
 * BubbleRows.framesOnTheClock: Robolectric's own come at once, each 1 ms of the clock on, and the whole way of a band
 * would pass within one step.
 * Each test sets the duration scale it runs with and checks it. The band comes over a screen with content in front,
 * as AirBand's callbacks of the screens keep it (resumed, set here as they set it; register is not called: its
 * callbacks start the app's service). A unit test has none of the app's resources: the screen has the app's words,
 * sizes and colours (AirReactionFacesTest.appContext) and the band's own sizes (air_band_dimens.xml), and its window
 * is put in sight, as the system puts a window on a device: Robolectric's stays out of sight.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBandSpokenTest
{
    /** A step of the main thread's clock between two reads: a frame of the screen ({@link #framesOnTheClock}). */
    static final long STEP_MS = 16L;

    @Rule
    public final Screens screens = new Screens();

    private BandScreen screen;
    private ShadowAccessibilityManager accessibility;
    private Steps steps;
    /** The band AirBand.show put up. */
    @Nullable
    private View shown = null;

    @Before
    public void setUp()
    {
        // Animations on: this test's own setting, not the one a test before it left.
        motion(true);
        screen = screens.build(BandScreen.class).setup().get();
        final LinearLayout column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        final TextView chats = new TextView(screen);
        chats.setText("Chats");
        column.addView(chats);
        screen.setContentView(column);
        inSight(column);
        assertTrue("the screen's row in sight", chats.createAccessibilityNodeInfo().isVisibleToUser());
        // The screen in front, as AirBand's callbacks of the screens keep it.
        ReflectionHelpers.setStaticField(AirBand.class, "resumed", new WeakReference<Activity>(screen));
        accessibility = shadowOf((AccessibilityManager) screen.getSystemService(Context.ACCESSIBILITY_SERVICE));
        accessibility.setEnabled(true);
        accessibility.setTouchExplorationEnabled(true);
        final SpokenHeard reader = new SpokenHeard(accessibility);
        reader.heard();
        steps = new Steps(reader, screen.getWindow().getDecorView(), this::state, this::name);
        framesOnTheClock();
    }

    @After
    public void tearDown()
    {
        AirBand.dismiss(false);
        ReflectionHelpers.setStaticField(AirBand.class, "resumed", new WeakReference<Activity>(null));
        motion(true);
        if (accessibility != null)
        {
            accessibility.setTouchExplorationEnabled(false);
            accessibility.setEnabled(false);
        }
    }

    @Test
    public void says_its_words_once_it_came_down_and_reads_as_before_after_them()
    {
        final long down = AirUi.duration(screen, R.integer.kq_dur_layout);
        final String spoken = content().spoken(SpokenJoin.of(screen));
        final boolean[] up = new boolean[1];
        final List<Said> came = steps.during(show(up), down + SpokenOnce.SAYING_MS + 500L);
        assertTrue("the band up over a screen with content", up[0]);
        assertEquals("said once, by its words, once it came down, in sight",
                     Collections.singletonList("live: " + spoken + " (down, seen, by the words)"), Steps.texts(came));
        assertTrue("not before its way down is over, " + down + " ms: " + came.get(0).at, came.get(0).at >= down);
        // It came down from above the screen: out of sight over it at a step before its words, down at them.
        final long above = steps.firstRead("above");
        assertTrue("above the screen before its words, at " + above + " ms; its words at " + came.get(0).at + " ms",
                   (above >= 0L) && (above < came.get(0).at));
        readsAsBefore(spoken);
        final List<Said> goes = steps.during(null, AirBandRule.BAND_MS);
        assertEquals("gone by then", "away", state());
        assertEquals("nothing said as it goes", Collections.emptyList(), Steps.texts(goes));
    }

    @Test
    public void says_its_words_once_it_stands_down_with_animations_off()
    {
        motion(false);
        final String spoken = content().spoken(SpokenJoin.of(screen));
        final boolean[] up = new boolean[1];
        final List<Said> came = steps.during(show(up), SpokenOnce.SAYING_MS + 500L);
        assertTrue("the band up over a screen with content", up[0]);
        assertEquals("said once, by its words, as it stands down, in sight",
                     Collections.singletonList("live: " + spoken + " (down, seen, by the words)"), Steps.texts(came));
        readsAsBefore(spoken);
        final List<Said> goes = steps.during(null, AirBandRule.BAND_MS);
        assertEquals("gone by then", "away", state());
        assertEquals("nothing said as it goes", Collections.emptyList(), Steps.texts(goes));
    }

    @Test
    public void says_nothing_put_away_on_its_way_down()
    {
        final long down = AirUi.duration(screen, R.integer.kq_dur_layout);
        final boolean[] up = new boolean[1];
        // Put away at the first step it is seen on its way down, waited for no longer than its way down takes.
        final List<Said> said = new ArrayList<>(steps.during(show(up), down, "coming"));
        assertTrue("the band up over a screen with content", up[0]);
        assertEquals("the band never travelled", "coming", state());
        said.addAll(steps.during(() -> AirBand.dismiss(false), AirBandRule.BAND_MS));
        assertEquals("put away", "away", state());
        assertEquals("nothing said", Collections.emptyList(), Steps.texts(said));
    }

    /** The band of a text from a contact, as AirBand.forMessage makes it for a chat. */
    private static AirBand.Content content()
    {
        return new AirBand.Content("A contact", "See you at five", AirTileView.Kind.PERSON, "A contact", 0, null,
                                   AirBand.Content.Opens.FRIEND, null, R.string.air_band_hint_chat);
    }

    /** AirBand.show of {@link #content}, whether it showed in {@code up}; the band it put up kept. */
    private Runnable show(final boolean[] up)
    {
        return () -> {
            up[0] = AirBand.show(content());
            shown = ReflectionHelpers.getStaticField(AirBand.class, "band");
        };
    }

    /**
     * The band after its words: one button with the sender and the text, what a tap opens and Put away; its words no
     * live region and with no description again, and no button and no hint, as they were when they said them.
     */
    private void readsAsBefore(final String spoken)
    {
        assertNotNull("the band up", shown);
        final AccessibilityNodeInfo band = shown.createAccessibilityNodeInfo();
        assertEquals("the band a button", Button.class.getName(), String.valueOf(band.getClassName()));
        assertEquals("with the sender and the text", spoken, String.valueOf(band.getContentDescription()));
        assertEquals("and what a tap opens", screen.getString(R.string.air_band_hint_chat),
                     String.valueOf(band.getHintText()));
        CharSequence putAway = null;
        for (final AccessibilityNodeInfo.AccessibilityAction action : band.getActionList())
        {
            if (action.getId() == AccessibilityNodeInfo.ACTION_DISMISS)
            {
                putAway = action.getLabel();
            }
        }
        assertEquals("and Put away", screen.getString(R.string.air_band_dismiss), String.valueOf(putAway));
        final View words = words(shown);
        assertEquals("its words no live region again", View.ACCESSIBILITY_LIVE_REGION_NONE,
                     words.getAccessibilityLiveRegion());
        assertNull("and with no description", words.getContentDescription());
        final AccessibilityNodeInfo node = words.createAccessibilityNodeInfo();
        assertNotEquals("its words no button", Button.class.getName(), String.valueOf(node.getClassName()));
        assertNull("and with no hint", node.getHintText());
    }

    /**
     * The band's state as it is read, by its own place and way: above the screen (wholly out of sight over it), coming
     * (on its way down, part of it in sight), down, leaving (up and out), or away (out of its window).
     */
    private String state()
    {
        final View band = shown;
        if ((band == null) || !band.isAttachedToWindow())
        {
            return "away";
        }
        if (!band.isEnabled())
        {
            return "leaving";
        }
        final float way = band.getTranslationY();
        if (way == 0f)
        {
            return "down";
        }
        if (band.getBottom() + way <= 0f)
        {
            return "above";
        }
        return (way < 0f) ? "coming" : "below";
    }

    /** A live region by its place in the band: the band, its words, else its kind. */
    private String name(final View view)
    {
        if (view == shown)
        {
            return "the band";
        }
        if ((shown != null) && (view == words(shown)))
        {
            return "the words";
        }
        return view.getClass().getSimpleName();
    }

    /** The words of a band: the column of the sender and the text, an element of its own to a screen reader. */
    private static View words(final View band)
    {
        View words = null;
        final ViewGroup group = (ViewGroup) band;
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View child = group.getChildAt(i);
            if ((child.getClass() == LinearLayout.class)
                && (child.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_YES))
            {
                assertNull("one column of words", words);
                words = child;
            }
        }
        assertNotNull("the band's words", words);
        return words;
    }

    /** Animations on, or off as the system's setting of them at 0 does it (BubbleRows.motion); checked. */
    static void motion(final boolean on)
    {
        BubbleRows.motion(on);
        final float scale = ReflectionHelpers.callStaticMethod(ValueAnimator.class, "getDurationScale");
        assertEquals(on ? "animations on" : "animations off", on ? 1f : 0f, scale, 0f);
    }

    /**
     * Frames on the clock, one each {@link #STEP_MS} of it as a screen draws them (BubbleRows.framesOnTheClock), in
     * place of Robolectric's own, which come at once and end an animation within one step; checked. Robolectric
     * puts its own back after each test.
     */
    static void framesOnTheClock()
    {
        BubbleRows.framesOnTheClock();
        assertTrue("frames on the clock", ShadowChoreographer.isPaused());
        assertEquals("a frame each step", Duration.ofMillis(STEP_MS), ShadowChoreographer.getFrameDelay());
    }

    /** The window of {@code view} in sight, as the system puts a window on a device, the main thread run after. */
    static void inSight(final View view)
    {
        if (view.getWindowVisibility() != View.VISIBLE)
        {
            ReflectionHelpers.callInstanceMethod(view.getRootView().getParent(), "dispatchAppVisibility",
                                                 ReflectionHelpers.ClassParameter.from(boolean.class, true));
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        assertEquals("the window in sight", View.VISIBLE, view.getWindowVisibility());
    }

    /**
     * What TalkBack says while a band moves, read as TalkBack reads the events (SpokenHeard) after each step of the
     * main thread's clock ({@link #STEP_MS}): each with the band's state as it is read, and the live region of the
     * window that says it then, by its name and whether its node is visible to the user (in the window's bounds, not
     * transparent). Main thread.
     */
    static final class Steps
    {
        private final SpokenHeard reader;
        private final View window;
        private final Supplier<String> state;
        private final Function<View, String> names;
        /** When each state was first read at a step of the last {@link #during}, in ms from its act. */
        private final Map<String, Long> firstReads = new HashMap<>();

        Steps(final SpokenHeard reader, final View window, final Supplier<String> state,
              final Function<View, String> names)
        {
            this.reader = reader;
            this.window = window;
            this.state = state;
            this.names = names;
        }

        /** What is said in {@code ms} from {@code act}, run first (null for none), read after each step. */
        List<Said> during(@Nullable final Runnable act, final long ms)
        {
            return during(act, ms, null);
        }

        /**
         * What is said from {@code act}, run first (null for none), read after each step: for {@code ms}, or until the
         * first step at which the state reads {@code until} (null for none), whichever comes first.
         */
        List<Said> during(@Nullable final Runnable act, final long ms, @Nullable final String until)
        {
            assertEquals("nothing said since the last read", Collections.emptyList(), reader.heard());
            firstReads.clear();
            final List<Said> said = new ArrayList<>();
            final long from = SystemClock.uptimeMillis();
            if (act != null)
            {
                act.run();
            }
            boolean reached = false;
            while (!reached && (SystemClock.uptimeMillis() - from < ms))
            {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MS));
                final String now = state.get();
                firstReads.putIfAbsent(now, SystemClock.uptimeMillis() - from);
                reached = now.equals(until);
                for (final String words : reader.heard())
                {
                    final List<View> live = new ArrayList<>();
                    liveRegions(window, live);
                    final View by = (live.size() == 1) ? live.get(0) : null;
                    said.add(new Said(words, state.get(),
                                      (by != null) && by.createAccessibilityNodeInfo().isVisibleToUser(),
                                      (by != null) ? names.apply(by) : (live.size() + " live regions"),
                                      SystemClock.uptimeMillis() - from));
                }
            }
            return said;
        }

        /** When the state first read {@code name} at a step of the last {@link #during}, in ms from its act, or -1. */
        long firstRead(final String name)
        {
            final Long at = firstReads.get(name);
            return (at == null) ? -1L : at;
        }

        /** The views from {@code view} down that are live regions now. */
        private static void liveRegions(final View view, final List<View> into)
        {
            if (view.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE)
            {
                into.add(view);
            }
            if (view instanceof ViewGroup)
            {
                final ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++)
                {
                    liveRegions(group.getChildAt(i), into);
                }
            }
        }

        /** Each thing said as its words, the band's state, its sight and the live region that said it. */
        static List<String> texts(final List<Said> said)
        {
            final List<String> texts = new ArrayList<>();
            for (final Said one : said)
            {
                texts.add(one.toString());
            }
            return texts;
        }
    }

    /** One thing TalkBack says (SpokenHeard), as a band was then. */
    static final class Said
    {
        final String words;
        final String state;
        /** Whether the live region that said it is in sight as it is read. */
        final boolean seen;
        /** The live region that said it, by its name. */
        final String by;
        /** When it is read, in ms from the start of what was done. */
        final long at;

        Said(final String words, final String state, final boolean seen, final String by, final long at)
        {
            this.words = words;
            this.state = state;
            this.seen = seen;
            this.by = by;
            this.at = at;
        }

        @Override
        public String toString()
        {
            return words + " (" + state + ", " + (seen ? "seen" : "unseen") + ", by " + by + ")";
        }
    }

    /**
     * A screen with the app's words, sizes and colours (AirReactionFacesTest.appContext) and the band's own sizes, of
     * air_band_dimens.xml, which BubbleTokens does not read.
     */
    public static class BandScreen extends Activity
    {
        private Resources ours = null;

        @Override
        public Resources getResources()
        {
            if (getBaseContext() == null)
            {
                return super.getResources();
            }
            if (ours == null)
            {
                ours = withBandSizes(AirReactionFacesTest.appContext().getResources());
            }
            return ours;
        }
    }

    /** {@code app} with the sizes of air_band_dimens.xml, each a size of the tokens or one of its own. */
    private static Resources withBandSizes(final Resources app)
    {
        final Map<String, String> band = BubbleTokens.values("values/air_band_dimens.xml");
        return new Resources(app.getAssets(), app.getDisplayMetrics(), app.getConfiguration())
        {
            @Nullable
            private String bandSize(final int id)
            {
                final String name = BubbleTokens.name(R.dimen.class, id);
                return (name == null) ? null : band.get(name);
            }

            @Override
            public float getDimension(final int id)
            {
                final String value = bandSize(id);
                if (value == null)
                {
                    return app.getDimension(id);
                }
                return value.startsWith("@dimen/") ? BubbleTokens.dimension(value.substring("@dimen/".length()))
                                                   : Float.parseFloat(value.replaceAll("[a-z]+$", ""));
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return (bandSize(id) == null) ? app.getDimensionPixelSize(id) : Math.round(getDimension(id));
            }

            @Override
            public String getString(final int id)
            {
                return app.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return app.getString(id, formatArgs);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return app.getText(id);
            }

            @Override
            public String getQuantityString(final int id, final int quantity, final Object... formatArgs)
            {
                return app.getQuantityString(id, quantity, formatArgs);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return app.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return app.getInteger(id);
            }

            @Override
            public void getValue(final int id, final TypedValue outValue, final boolean resolveRefs)
            {
                app.getValue(id, outValue, resolveRefs);
            }

            @Override
            public float getFloat(final int id)
            {
                return app.getFloat(id);
            }

            @Override
            public Drawable getDrawable(final int id, final Theme theme)
            {
                return app.getDrawable(id, theme);
            }

            @Override
            public Configuration getConfiguration()
            {
                return app.getConfiguration();
            }
        };
    }
}
