package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 56, PARITY APP-15 level 5, design/DESIGN.md "Colours of the whole app" and "Export and import, in
 * detail", Android): on a device, the card of Your colours and the screen of an import draw a look as this device
 * will once it is applied, and TalkBack hears them as the contract says. Your colours: the header of its card on the
 * bars, or on the surface without them, and the row of the chat list on the screens shown, not on the card's
 * chat-ground (level 5, the row's own ground being clear); the card one element, "Preview". An import, opened from a
 * link read on the phone: its header on the look's bars and its rows on the screens drawn here, the line of Android 8
 * to 10 under them, the warnings of bars and screens in their order with what Apply leaves of screens that hold it,
 * Apply waiting for a colour that cannot be read but not for the screens, and the look in force after it. Each colour
 * is read in the code and, for the header and the rows, in a picture of the screen. On the screen of an import and on
 * Your colours, Fix and Keep of a warning leave a keyboard's focus and TalkBack's on the warning that comes to their
 * place, or on the preview of an import or the side Your colours edits (docs/PARITY-settings.md, Appearance, "Where the
 * focus stays"), also while the fixes are worked out; a focus moved meanwhile stays where it was moved, and as the
 * fixes come TalkBack's focus is not given again to the words it stands on (level 5g). TalkBack is the test's own
 * UiAutomation asking for touch exploration as TalkBack does, on the views important for accessibility alone: the tree,
 * the focus and the state it is given. The appearance is a profile's kept in memory: no profile is made and nothing
 * goes out. The pictures stay in the app's files/appearance-preview.
 */
@RunWith(AndroidJUnit4.class)
public class AppearancePreviewDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String FOLDER = "appearance-preview";
    private static final long SCREEN_MS = 15_000L;
    /** The appearance of the device for an import: Air by day, an authored theme. */
    private static final String DEVICE = "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"theme\":\"air\"}";
    /** Your colours over Air by day, the seeds of the day given, none by night. */
    private static final String YOURS = "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"theme\":\"custom\","
                                        + "\"custom\":{\"base\":\"air\",\"light\":%s,\"dark\":{}}}";
    /** Bars and screens that hold nothing (AppBarsDeviceTest): screens drawn from Android 11. */
    private static final String BARS_AND_SCREENS = "{\"bars\":\"#00675a\",\"screens\":\"#fff4e0\"}";
    private static final String SCREENS_ALONE = "{\"screens\":\"#fff4e0\"}";
    /** The custom of a look imported: Air by day with the bars and screens above. */
    private static final String DRAWN = "{\"base\":\"air\",\"light\":" + BARS_AND_SCREENS + "}";
    /**
     * Air by day (vectors app.custom): bars that are hard to read on, screens that cannot be read on and lose the
     * marks, which hold Apply, and their bubble drawn all the same.
     */
    private static final String HELD = "{\"base\":\"air\",\"light\":{\"bubble-other\":\"#dfe8f5\",\"bars\":\"#808080\","
                                       + "\"screens\":\"#1c252f\"}}";
    /** Our bubble that cannot be read by day (its fix #ababab), and white screens that hold Apply by night. */
    private static final String BOTH = "{\"base\":\"air\",\"light\":{\"bubble-own\":\"#777777\"},"
                                       + "\"dark\":{\"screens\":\"#ffffff\"}}";
    /**
     * The seeds of a day with four warnings, as in ImportFocusTest and ColoursFocusTest: Their messages blend, the menu
     * and headers are hard to read, and two of the screens, which hold Apply.
     */
    private static final String FOUR_LIGHT = "{\"bubble-other\":\"#eef1f5\",\"bars\":\"#808080\","
                                             + "\"screens\":\"#1c252f\"}";
    /** Air by day with those four warnings. */
    private static final String FOUR = "{\"base\":\"air\",\"light\":" + FOUR_LIGHT + "}";

    private Instrumentation instrumentation;
    private Context context;
    @Nullable
    private String stored;
    private int nightMode;
    /** The flags of the test's UiAutomation before touch exploration was asked; -1 while it is not. */
    private int flagsBefore = -1;

    @Before
    public void setUp()
    {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        nightMode = AppCompatDelegate.getDefaultNightMode();
    }

    @After
    public void asBefore()
    {
        if (instrumentation == null)
        {
            return;
        }
        if (flagsBefore != -1)
        {
            spoken(false);
        }
        instrumentation.setInTouchMode(true);
        instrumentation.runOnMainSync(() -> AppCompatDelegate.setDefaultNightMode(nightMode));
        ProfileAppearance.close();
    }

    // ---- Your colours (level 5b) ----

    /**
     * The card of Your colours by day: with bars and screens, its header on the bar, the name in the bar's ink, and the
     * row of the chat list on the screens as this device draws them (the theme's before Android 11); with screens
     * alone, the header on that surface in ink. In the code and by the most frequent colour of each in a picture.
     */
    @Test
    public void your_colours_draws_its_header_on_the_bars_and_its_row_on_the_screens()
    {
        yoursAre("bars", BARS_AND_SCREENS, true);
        yoursAre("screens", SCREENS_ALONE, false);
    }

    private void yoursAre(@NonNull final String name, @NonNull final String light, final boolean bars)
    {
        open(String.format(YOURS, light));
        final AirColours model = AirColours.open(false);
        final int[] palette = model.shownPalette();
        final int[] shownBars = model.shownBars();
        assertEquals(name + ": the bars shown", bars, shownBars != null);
        final int surface = palette[KqDerive.index("surface")];
        assertEquals(name + ": the screens this device draws",
                     hex(KqCustomColours.drawsScreens() ? 0xFFFFF4E0 : 0xFFFFFFFF), hex(surface));
        final int header = bars ? shownBars[KqDerive.barIndex(AirBars.BAR)] : surface;
        final int ink = bars ? shownBars[KqDerive.barIndex(AirBars.INK)] : palette[KqDerive.index("ink")];
        if (bars)
        {
            assertEquals(name + ": the bar is its seed", hex(0xFF00675A), hex(header));
        }
        try (ActivityScenario<AirColoursActivity> screen = ActivityScenario.launch(AirColoursActivity.class))
        {
            final Activity shown = shownOf(screen);
            final ViewGroup card = waitForCard(shown);
            final int[] drawn = onMain(() -> {
                final View top = headerOf(card);
                final TextView person = textIn(top, AirTextPreview.QUOTED);
                assertNotNull("the name in the header", person);
                return new int[]{colourOf(top.getBackground()), person.getCurrentTextColor(), groundOf(rowOf(card))};
            });
            assertEquals(name + ": the header in the code", hex(header), hex(drawn[0]));
            assertEquals(name + ": the name in the code", hex(ink), hex(drawn[1]));
            assertEquals(name + ": the row on the screens shown, in the code", hex(surface), hex(drawn[2]));
            assertEquals(name + ": the header in a picture", hex(header),
                         hex(mostOn(shown, name + "-header", () -> headerOf(card))));
            assertEquals(name + ": the row in a picture", hex(surface),
                         hex(mostOn(shown, name + "-row", () -> rowOf(card))));
        }
        ProfileAppearance.close();
    }

    /**
     * The card of Your colours is one element for TalkBack, "Preview", with nothing heard inside it: not the name of
     * the preview's person, nor online, nor the row's last message. TalkBack's focus stands on it; a keyboard stops on
     * it once, and on nothing in it.
     */
    @Test
    public void talkback_hears_the_preview_of_your_colours_as_one_element()
    {
        open(String.format(YOURS, BARS_AND_SCREENS));
        // A keyboard's mode before the screen, as in AppearanceFocusDeviceTest: before Android 13 a window that has
        // its focus learns the mode only at its next change of focus or from a key, and a change made after that
        // does not reach it.
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<AirColoursActivity> screen = ActivityScenario.launch(AirColoursActivity.class))
        {
            final Activity shown = shownOf(screen);
            final ViewGroup card = waitForCard(shown);
            final boolean[] keyboard = onMain(() -> {
                final boolean took = card.requestFocus();
                return new boolean[]{took, card.isFocused(), card.findFocus() == card};
            });
            assertTrue("a keyboard's focus taken by the card", keyboard[0] && keyboard[1]);
            assertTrue("nothing in the card takes it", keyboard[2]);
            instrumentation.setInTouchMode(true);

            spoken(true);
            final String preview = shown.getString(R.string.air_settings_text_preview);
            final List<AccessibilityNodeInfo> nodes = waitForSaid(preview);
            final List<AccessibilityNodeInfo> cards = new ArrayList<>();
            final String online = shown.getString(R.string.air_reach_live);
            final String last = AirColoursActivity.previewEntry(shown).preview;
            for (final AccessibilityNodeInfo node : nodes)
            {
                final CharSequence described = node.getContentDescription();
                if (described != null && preview.contentEquals(described))
                {
                    cards.add(node);
                }
                final String words = wordsOf(node);
                assertNotEquals("the name in the card heard", AirTextPreview.QUOTED, words);
                assertNotEquals("online in the card heard", online, words);
                assertNotEquals("the row's last message heard", last, words);
            }
            assertEquals("one element, Preview", 1, cards.size());
            final AccessibilityNodeInfo element = cards.get(0);
            assertTrue("TalkBack stops on it", element.isFocusable());
            assertEquals("nothing in it for TalkBack", 0, element.getChildCount());
            assertTrue("TalkBack's focus put on it",
                       element.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS));
            waitUntil(5_000L, "TalkBack's focus on Preview", () -> preview.equals(focusWords()));
            shot(shown, "yours-spoken");
        }
    }

    // ---- the screen of an import (level 5c) ----

    /**
     * An import of Air by day with bars and screens: its header on the bars, its rows on the screens as this device
     * draws them, and before Android 11 the line of Your colours under the preview. An authored theme's (Ink by day):
     * the header and the rows on its surface, no line.
     */
    @Test
    public void an_import_draws_its_header_on_the_bars_and_its_rows_on_the_screens()
    {
        open(DEVICE);
        final Map<String, Object> drawn = lookOf(DRAWN);
        final KqDerive.Palette palette = drawnOf(drawn);
        assertNotNull(palette);
        assertNotNull("the look's bars", palette.bars);
        final int bar = palette.bars[KqDerive.barIndex(AirBars.BAR)];
        assertEquals(hex(0xFF00675A), hex(bar));
        final int surface = palette.colors[KqDerive.index("surface")];
        assertEquals("the screens this device draws", hex(KqCustomColours.drawsScreens() ? 0xFFFFF4E0 : 0xFFFFFFFF),
                     hex(surface));
        importIs("import-bars", drawn, bar, surface, !KqCustomColours.drawsScreens());

        final Map<String, Object> ink = readLook("{\"format\":\"khandaq-appearance\",\"version\":1,"
                                                 + "\"mode\":\"light\",\"theme\":\"ink\"}");
        assertNull("an authored theme draws its own", drawnOf(ink));
        final int inks = KqDerive.themePalette("ink", AppearanceDocument.VARIANT_LIGHT).get("surface");
        importIs("import-ink", ink, inks, inks, false);
    }

    private void importIs(@NonNull final String name, @NonNull final Map<String, Object> look, final int header,
                          final int rows, final boolean line)
    {
        try (ActivityScenario<AirAppearanceImportActivity> screen = ActivityScenario.launch(
                AirAppearanceImportActivity.forLink(context, KqExchange.linkOf(look))))
        {
            final Activity shown = shownOf(screen);
            final ViewGroup card = waitForCard(shown);
            final int[] colours = onMain(() -> new int[]{colourOf(headerOf(card).getBackground()),
                                                         colourOf(rowsOf(card).getBackground())});
            assertEquals(name + ": the header in the code", hex(header), hex(colours[0]));
            assertEquals(name + ": the rows in the code", hex(rows), hex(colours[1]));
            final String notDrawn = shown.getString(R.string.air_colours_screens_not_drawn);
            assertEquals(name + ": the line of Android 8 to 10", line,
                         onMain(() -> shownTexts(shown).contains(notDrawn)));
            assertEquals(name + ": the header in a picture", hex(header),
                         hex(mostOn(shown, name + "-header", () -> headerOf(card))));
            assertEquals(name + ": the rows in a picture", hex(rows),
                         hex(mostOn(shown, name + "-rows", () -> rowsOf(card))));
        }
    }

    /**
     * An import whose bars are hard to read on and whose screens hold Apply: its three warnings in their order, in the
     * words of Your colours with their Fix and Keep; under each of the screens the line that they keep the theme's
     * background until it is fixed, where this device draws them, none before Android 11; Apply not waiting; the
     * header on the bars and the rows on the theme's screens.
     */
    @Test
    public void an_import_warns_of_its_bars_and_screens_and_apply_passes_the_screens()
    {
        open(DEVICE);
        final Map<String, Object> look = lookOf(HELD);
        final AirColours model = modelOf(look);
        final List<String> kinds = new ArrayList<>();
        for (final AirColours.Line line : model.lines())
        {
            kinds.add(line.first().seed + " " + line.first().code);
        }
        assertEquals("[bars hard-to-read, screens unreadable, screens marks]", kinds.toString());
        assertFalse(model.importWaits());
        try (ActivityScenario<AirAppearanceImportActivity> screen = ActivityScenario.launch(
                AirAppearanceImportActivity.forLink(context, KqExchange.linkOf(look))))
        {
            final Activity shown = shownOf(screen);
            final ViewGroup card = waitForCard(shown);
            final List<String> want = warningTexts(shown, model);
            waitForWarnings(shown, want);
            final String until = shown.getString(R.string.air_appearance_screens_until_fixed);
            int lines = 0;
            for (final String text : onMain(() -> shownTexts(shown)))
            {
                lines += until.equals(text) ? 1 : 0;
            }
            assertEquals("the line under each warning of the screens", KqCustomColours.drawsScreens() ? 2 : 0, lines);
            final boolean[] bar = onMain(() -> {
                final TextView apply = button(shown, shown.getString(R.string.air_theme_apply));
                return new boolean[]{apply != null && apply.isEnabled(),
                                     shownTexts(shown).contains(shown.getString(R.string.air_colours_fix_first))};
            });
            assertTrue("Apply passes the screens", bar[0]);
            assertFalse("Fix the warning first: not shown", bar[1]);
            final int[] colours = onMain(() -> new int[]{colourOf(headerOf(card).getBackground()),
                                                         colourOf(rowsOf(card).getBackground())});
            assertEquals("the header on the bars", hex(0xFF808080), hex(colours[0]));
            assertEquals("the rows on the theme's screens", hex(0xFFFFFFFF), hex(colours[1]));
            assertEquals("the header in a picture", hex(0xFF808080),
                         hex(mostOn(shown, "import-held-header", () -> headerOf(card))));
            assertEquals("the rows in a picture", hex(0xFFFFFFFF),
                         hex(mostOn(shown, "import-held-rows", () -> rowsOf(card))));
        }
    }

    /**
     * The same import heard: from the card to Apply, in the order of the tree TalkBack is given, "Preview", before
     * Android 11 the line of Your colours, each warning with its Fix and Keep, those of the screens with what Apply
     * leaves of them after the language's mark between sentences where this device draws them, the words of what
     * Apply replaces, Cancel and Apply, which stands with no state. Nothing else is heard: not the line alone, not
     * the names in the rows or in the header. TalkBack's focus put on the first warning of the screens reads it so.
     */
    @Test
    public void talkback_hears_each_warning_of_the_screens_with_what_apply_leaves()
    {
        open(DEVICE);
        final Map<String, Object> look = lookOf(HELD);
        final AirColours model = modelOf(look);
        try (ActivityScenario<AirAppearanceImportActivity> screen = ActivityScenario.launch(
                AirAppearanceImportActivity.forLink(context, KqExchange.linkOf(look))))
        {
            final Activity shown = shownOf(screen);
            waitForCard(shown);
            waitForWarnings(shown, warningTexts(shown, model));
            final String preview = shown.getString(R.string.air_settings_text_preview);
            final String apply = shown.getString(R.string.air_theme_apply);
            final String until = shown.getString(R.string.air_appearance_screens_until_fixed);
            final List<String> want = new ArrayList<>();
            want.add(preview);
            final int note = AirAppearanceImportActivity.screensNote(previewOf(look));
            if (note != 0)
            {
                want.add(shown.getString(note));
            }
            String screens = null;
            for (final AirColours.Line line : model.lines())
            {
                final String words = AirColoursActivity.lineText(shown, line);
                final int after = AirAppearanceImportActivity.lineNote(line);
                final String heard = after == 0 ? words
                                                : words + SpokenJoin.of(shown).sentences + shown.getString(after);
                want.add(heard);
                if (screens == null && KqDerive.SEED_SCREENS.equals(line.first().seed))
                {
                    screens = heard;
                }
                if (line.canFix())
                {
                    want.add(shown.getString(R.string.air_colours_fix));
                }
                if (line.canKeep())
                {
                    want.add(shown.getString(R.string.air_colours_keep));
                }
            }
            want.add(shown.getString(R.string.air_appearance_apply_replaces));
            want.add(shown.getString(R.string.cancel));
            want.add(apply);
            assertNotNull(screens);

            spoken(true);
            final List<AccessibilityNodeInfo> nodes = waitForSaid(preview);
            final List<String> heard = new ArrayList<>();
            AccessibilityNodeInfo applyNode = null;
            AccessibilityNodeInfo screensNode = null;
            boolean from = false;
            for (final AccessibilityNodeInfo node : nodes)
            {
                final String words = wordsOf(node);
                assertNotEquals("the line heard alone", until, words);
                assertNotEquals("the name in the header heard", AirTextPreview.QUOTED, words);
                for (final String row : AirAppearanceImportActivity.ROW_NAMES)
                {
                    assertNotEquals("a name in the rows heard", row, words);
                }
                from = from || preview.equals(words);
                if (from && applyNode == null)
                {
                    heard.add(words);
                    if (apply.equals(words))
                    {
                        applyNode = node;
                    }
                    if (screens.equals(words) && screensNode == null)
                    {
                        screensNode = node;
                    }
                }
            }
            assertEquals("from the card to Apply", want, heard);
            assertNotNull(applyNode);
            assertTrue("Apply enabled", applyNode.isEnabled());
            final CharSequence state = AccessibilityNodeInfoCompat.wrap(applyNode).getStateDescription();
            assertTrue("Apply with no state: " + state, TextUtils.isEmpty(state));
            assertNotNull(screensNode);
            assertTrue("TalkBack's focus put on the first warning of the screens",
                       screensNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS));
            final String expected = screens;
            waitUntil(5_000L, "TalkBack's focus on the first warning of the screens",
                      () -> expected.equals(focusWords()));
            shot(shown, "import-held-spoken");
        }
    }

    /**
     * An import whose bubble by day cannot be read and whose screens by night hold Apply: Apply waits, its state
     * "Fix the warning first"; once the bubble is fixed it no longer waits, the warnings of the screens still
     * standing; Apply puts the look in force: the bubble's fix by day, the theme's screens and no bars by night.
     */
    @Test
    public void apply_of_an_import_waits_for_a_bubble_but_not_for_the_screens()
    {
        open(DEVICE);
        final Map<String, Object> look = lookOf(BOTH);
        final AirColours model = modelOf(look);
        assertEquals(3, model.lines().size());
        final KqDerive.Warning bubbleWarning = model.lines().get(0).first();
        assertEquals("bubble-own unreadable", bubbleWarning.seed + " " + bubbleWarning.code);
        assertTrue(model.importWaits());
        try (ActivityScenario<AirAppearanceImportActivity> screen = ActivityScenario.launch(
                AirAppearanceImportActivity.forLink(context, KqExchange.linkOf(look))))
        {
            final Activity shown = shownOf(screen);
            waitForCard(shown);
            waitForWarnings(shown, warningTexts(shown, model));
            final String apply = shown.getString(R.string.air_theme_apply);
            final String first = shown.getString(R.string.air_colours_fix_first);
            final boolean[] waiting = onMain(() -> {
                final TextView button = button(shown, apply);
                return new boolean[]{button != null && button.isEnabled(), shownTexts(shown).contains(first)};
            });
            assertFalse("Apply waits for the bubble", waiting[0]);
            assertTrue("Fix the warning first", waiting[1]);
            final AccessibilityNodeInfo node = nodeSaying(apply);
            assertNotNull("Apply in the tree", node);
            assertFalse(node.isEnabled());
            assertEquals("its state", first,
                         String.valueOf(AccessibilityNodeInfoCompat.wrap(node).getStateDescription()));
            shot(shown, "import-both");

            // The bubble's Fix, as a tap gives it; the warnings of the screens stay, with fixes of their own.
            final String bubble = AirColoursActivity.lineText(shown, model.lines().get(0));
            assertTrue("Fix of the bubble", onMain(() -> {
                final View fix = fixAfter(shown, bubble);
                return fix != null && fix.performClick();
            }));
            model.fix(model.lines().get(0));
            final AirColours.Job job = model.job();
            if (job != null)
            {
                job.run();
                assertTrue(model.take(job));
            }
            assertEquals(2, model.lines().size());
            assertFalse("the screens alone are left", model.importWaits());
            waitForWarnings(shown, warningTexts(shown, model));
            final boolean[] passing = onMain(() -> {
                final TextView button = button(shown, apply);
                return new boolean[]{button != null && button.isEnabled(), shownTexts(shown).contains(first)};
            });
            assertTrue("Apply passes the screens", passing[0]);
            assertFalse("Fix the warning first: not shown", passing[1]);
            shot(shown, "import-both-fixed");

            assertTrue("Apply", onMain(() -> {
                final TextView button = button(shown, apply);
                return button != null && button.performClick();
            }));
            waitUntil(SCREEN_MS, "the screen goes once the look is in place",
                      () -> screen.getState() == Lifecycle.State.DESTROYED);
        }
        final int[] day = ProfileAppearance.customInForce(false);
        final int[] night = ProfileAppearance.customInForce(true);
        assertNotNull(day);
        assertNotNull(night);
        assertEquals("the bubble's fix by day", "#ababab", KqDerive.hex(day[KqDerive.index("bubble-own")]));
        assertEquals("the theme's screens by night",
                     KqDerive.hex(KqDerive.themePalette("air", AppearanceDocument.VARIANT_DARK).get("surface")),
                     KqDerive.hex(night[KqDerive.index("surface")]));
        assertNull("no bars by night", ProfileAppearance.barsInForce(true));
    }

    // ---- the focus on the screen of an import (level 5f) ----

    /**
     * A keyboard out of touch mode on the screen of an import of a look with four warnings: Enter on a warning's Fix
     * or Keep gives the focus to the warning that comes to its place, to its Fix, or to its Keep while the fixes are
     * worked out; to the preview where the warning there has neither yet or none is left there. As the fixes come a
     * focus that waits comes to that warning's Fix, and one moved meanwhile stays where it was moved, also to the
     * preview (level 5g); a Keep pressed twice keeps the warning in its place each time. The steps but the sixth and
     * the seventh hold the fixes back until the screen has drawn itself after them: where the focus stands then, and
     * once they came; those two let them come in their own time.
     */
    @Test
    public void fix_and_keep_leave_a_keyboards_focus_on_the_warning_in_their_place()
    {
        open(DEVICE);
        // A keyboard's mode before the screen, as in talkback_hears_the_preview_of_your_colours_as_one_element.
        instrumentation.setInTouchMode(false);
        final List<String> steps = new ArrayList<>();
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            final Activity shown = shownOf(screen);
            steps.add(byKeyboard(shown, 0, true, "keyboard-1"));
            steps.add(byKeyboard(shown, 0, true, "keyboard-2"));
            steps.add(byKeyboard(shown, 1, true, "keyboard-3"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            final Activity shown = shownOf(screen);
            steps.add(movedMeanwhile(shown, 1, at -> buttonOf(at, 0, false), "keyboard-4"));
            steps.add(byKeyboard(shown, 0, false, "keyboard-5"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            final Activity shown = shownOf(screen);
            steps.add(byKeyboardInTime(shown, "keyboard-6"));
            steps.add(byKeyboardInTime(shown, "keyboard-7"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            steps.add(movedMeanwhile(shownOf(screen), 0, at -> onMain(() -> cardOf(at)), "keyboard-8"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            steps.add(keptTwice(shownOf(screen), "keyboard-9"));
        }
        assertEquals(Arrays.asList("a keyboard's Fix of 0: the Keep of 0, then the Fix of 0, of 3 warnings",
                                   "a keyboard's Fix of 0: the preview, then the Fix of 0, of 2 warnings",
                                   "a keyboard's Fix of 1: the preview, then the preview, of 0 warnings",
                                   "a keyboard's Fix of 1, moved from the preview to the Keep of 0: the Keep of 0, of 3"
                                   + " warnings",
                                   "a keyboard's Keep of 0: the Fix of 0, then the Fix of 0, of 2 warnings",
                                   "a keyboard's Fix of 0, the fixes in their own time: the Fix of 0, of 3 warnings",
                                   "a keyboard's Fix of 0, the fixes in their own time: the Fix of 0, of 2 warnings",
                                   "a keyboard's Fix of 0, moved from the Keep of 0 to the preview: the preview, of 3"
                                   + " warnings",
                                   "a keyboard's Keep of 0, twice: the Fix of 0, of 2 warnings"),
                     steps);
    }

    /**
     * TalkBack on the same screen: its focus put on a warning's Fix or Keep and its double tap there, both through the
     * tree it is given, give its focus to the words of the warning that comes to that place, or to the preview with
     * none left there, before the fixes come and once they came; moved meanwhile to the preview, it stays there. As the
     * fixes come TalkBack's focus is given nothing more: the words it stands on stay as they are (level 5g). The steps
     * but the fourth and the fifth hold the fixes back until the screen has drawn itself after them, those two let
     * them come in their own time. What TalkBack's focus was given to, in turn, at each step and as the fixes came,
     * goes to the log ("said") too.
     */
    @Test
    public void fix_and_keep_leave_talkbacks_focus_on_the_warning_in_their_place()
    {
        open(DEVICE);
        spoken(true);
        final List<String> steps = new ArrayList<>();
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            final Activity shown = shownOf(screen);
            steps.add(byTalkBack(shown, 1, false, true, null, "talkback-1"));
            steps.add(byTalkBack(shown, 0, true, true, null, "talkback-2"));
            steps.add(byTalkBack(shown, 1, true, true, null, "talkback-3"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            final Activity shown = shownOf(screen);
            steps.add(byTalkBack(shown, 0, true, false, null, "talkback-4"));
            steps.add(byTalkBack(shown, 0, true, false, null, "talkback-5"));
        }
        try (ActivityScenario<AirAppearanceImportActivity> screen = fourWarnings())
        {
            steps.add(byTalkBack(shownOf(screen), 0, true, true,
                                 at -> nodeSaying(at.getString(R.string.air_settings_text_preview)), "talkback-6"));
        }
        assertEquals(Arrays.asList("TalkBack's Keep of 1: the words of 1, then the words of 1, the same view, given []"
                                   + " as the fixes came, of 3 warnings",
                                   "TalkBack's Fix of 0: the words of 0, then the words of 0, the same view, given []"
                                   + " as the fixes came, of 2 warnings",
                                   "TalkBack's Fix of 1: the preview, then the preview, the same view, given [] as the"
                                   + " fixes came, of 0 warnings",
                                   "TalkBack's Fix of 0, the fixes in their own time: the words of 0, given [the words"
                                   + " of 0], of 3 warnings",
                                   "TalkBack's Fix of 0, the fixes in their own time: the words of 0, given [the words"
                                   + " of 0], of 2 warnings",
                                   "TalkBack's Fix of 0: the words of 0, moved to the preview, then the preview, the"
                                   + " same view, given [] as the fixes came, of 3 warnings"),
                     steps);
    }

    // ---- the focus on Your colours (level 5g) ----

    /**
     * A keyboard out of touch mode on Your colours over the colours of a day with four warnings, as in
     * ColoursFocusTest: Enter on a warning's Fix or Keep gives the focus to the warning that comes to its place, to its
     * Fix, or to its Keep while the fixes are worked out; to the side edited where the warning there has neither yet
     * or none is left there. As the fixes come a focus that waits comes to that warning's Fix and one moved meanwhile
     * stays where it was moved; a Keep pressed while they are worked out gives it to the warning that comes to its
     * place, whose Fix comes with them; a Keep pressed twice keeps the warning in its place each time. Each step holds
     * the fixes back until the screen has drawn itself after it: where the focus stands then, and once they came.
     */
    @Test
    public void fix_and_keep_of_your_colours_leave_a_keyboards_focus_on_the_warning_in_their_place()
    {
        open(String.format(YOURS, FOUR_LIGHT));
        // A keyboard's mode before the screen, as in talkback_hears_the_preview_of_your_colours_as_one_element.
        instrumentation.setInTouchMode(false);
        final List<String> steps = new ArrayList<>();
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            final Activity shown = shownOf(screen);
            steps.add(byKeyboard(shown, 0, true, "keyboard-1"));
            steps.add(byKeyboard(shown, 0, true, "keyboard-2"));
            steps.add(byKeyboard(shown, 1, true, "keyboard-3"));
        }
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            steps.add(movedMeanwhile(shownOf(screen), 1, at -> buttonOf(at, 0, false), "keyboard-4"));
        }
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            steps.add(keptMeanwhile(shownOf(screen), 1, 0, "keyboard-5"));
        }
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            steps.add(keptTwice(shownOf(screen), "keyboard-6"));
        }
        assertEquals(Arrays.asList("a keyboard's Fix of 0: the Keep of 0, then the Fix of 0, of 3 warnings",
                                   "a keyboard's Fix of 0: the side, then the Fix of 0, of 2 warnings",
                                   "a keyboard's Fix of 1: the side, then the side, of 0 warnings",
                                   "a keyboard's Fix of 1, moved from the side to the Keep of 0: the Keep of 0, of 3"
                                   + " warnings",
                                   "a keyboard's Keep of 0 while the fixes of a Fix of 1 are worked out: the Fix of 0,"
                                   + " of 2 warnings",
                                   "a keyboard's Keep of 0, twice: the Fix of 0, of 2 warnings"),
                     steps);
    }

    /**
     * TalkBack on Your colours over the same colours: its focus put on a warning's Fix or Keep and its double tap
     * there, through the tree it is given, give its focus to the words of the warning that comes to that place, before
     * the fixes come and once they came; moved meanwhile to the Keep of the warning there, it stays on it. As the
     * fixes come TalkBack's focus is given nothing more: the words it stands on stay as they are. The steps but the
     * last hold the fixes back until the screen has drawn itself after them, the last lets them come in their own
     * time. What TalkBack's focus was given to on the way goes to the log ("said") too.
     */
    @Test
    public void fix_and_keep_of_your_colours_leave_talkbacks_focus_on_the_warning_in_their_place()
    {
        open(String.format(YOURS, FOUR_LIGHT));
        spoken(true);
        final List<String> steps = new ArrayList<>();
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            final Activity shown = shownOf(screen);
            steps.add(byTalkBack(shown, 1, false, true, null, "talkback-1"));
            steps.add(byTalkBack(shown, 0, true, true, null, "talkback-2"));
        }
        try (ActivityScenario<AirColoursActivity> screen = yoursWithFour())
        {
            final Activity shown = shownOf(screen);
            steps.add(byTalkBack(shown, 0, true, true, at -> nodeOf(at, 0, false), "talkback-3"));
            steps.add(byTalkBack(shown, 0, true, false, null, "talkback-4"));
        }
        assertEquals(Arrays.asList("TalkBack's Keep of 1: the words of 1, then the words of 1, the same view, given []"
                                   + " as the fixes came, of 3 warnings",
                                   "TalkBack's Fix of 0: the words of 0, then the words of 0, the same view, given []"
                                   + " as the fixes came, of 2 warnings",
                                   "TalkBack's Fix of 0: the words of 0, moved to the Keep of 0, then the Keep of 0,"
                                   + " the same view, given [] as the fixes came, of 3 warnings",
                                   "TalkBack's Fix of 0, the fixes in their own time: the words of 0, given [the words"
                                   + " of 0], of 2 warnings"),
                     steps);
    }

    /** Your colours over the colours of a day with four warnings, open, each warning shown with its fix. */
    @NonNull
    private ActivityScenario<AirColoursActivity> yoursWithFour()
    {
        final ActivityScenario<AirColoursActivity> screen = ActivityScenario.launch(AirColoursActivity.class);
        try
        {
            final Activity shown = shownOf(screen);
            waitForCard(shown);
            waitUntil(SCREEN_MS, "the four warnings of the colours, with their fixes",
                      () -> onMain(() -> fixesKnown(shown) && warningRows(shown).size() == 4));
            settle();
            return screen;
        }
        catch (RuntimeException | Error e)
        {
            screen.close();
            throw e;
        }
    }

    // ---- the steps of both screens ----

    /** The screen of an import of the look with four warnings, open, each warning shown with its fix. */
    @NonNull
    private ActivityScenario<AirAppearanceImportActivity> fourWarnings()
    {
        final Map<String, Object> look = lookOf(FOUR);
        final ActivityScenario<AirAppearanceImportActivity> screen = ActivityScenario.launch(
                AirAppearanceImportActivity.forLink(context, KqExchange.linkOf(look)));
        try
        {
            final Activity shown = shownOf(screen);
            waitForCard(shown);
            waitForWarnings(shown, warningTexts(shown, modelOf(look)));
            assertEquals("the warnings of the look", 4, (int) onMain(() -> warningRows(shown).size()));
            return screen;
        }
        catch (RuntimeException | Error e)
        {
            screen.close();
            throw e;
        }
    }

    /**
     * A keyboard's Enter on the Fix ({@code fix}) or the Keep of the warning in {@code place}, the fixes it asks for
     * held back until the screen has drawn itself: where the focus stands then, and once they came.
     */
    @NonNull
    private String byKeyboard(@NonNull final Activity screen, final int place, final boolean fix,
                              @NonNull final String name)
    {
        final Runnable release = enter(screen, place, fix);
        try
        {
            final String held = onMain(() -> keyboardFocus(screen));
            shot(screen, focusShot(screen, name + "-held"));
            release.run();
            fixesCome(screen);
            shot(screen, focusShot(screen, name));
            return noted("a keyboard's " + what(place, fix) + ": " + held + ", then " + where(screen, false));
        }
        finally
        {
            release.run();
        }
    }

    /**
     * A keyboard's Enter on the Fix of the warning in {@code place}, held as in byKeyboard, and its focus moved to the
     * view {@code to} finds before the fixes come: where it waited, and where it is once they came.
     */
    @NonNull
    private String movedMeanwhile(@NonNull final Activity screen, final int place,
                                  @NonNull final Function<Activity, View> to, @NonNull final String name)
    {
        final Runnable release = enter(screen, place, true);
        try
        {
            final String waited = onMain(() -> keyboardFocus(screen));
            final View target = to.apply(screen);
            assertNotNull("where the focus is moved, after the " + what(place, true), target);
            final String moved = onMain(() -> whatIs(screen, target));
            assertTrue("a keyboard's focus moved", onMain(() -> target.requestFocus() && target.isFocused()));
            release.run();
            fixesCome(screen);
            shot(screen, focusShot(screen, name));
            return noted("a keyboard's " + what(place, true) + ", moved from " + waited + " to " + moved + ": "
                         + where(screen, false));
        }
        finally
        {
            release.run();
        }
    }

    /**
     * KHANDAQ (APP-15 level 5g): a keyboard's Enter on the Fix of the warning in {@code fixed}, held as in byKeyboard,
     * then on the Keep of the warning in {@code kept} before the fixes that Fix asks for come: where its focus is once
     * they came.
     */
    @NonNull
    private String keptMeanwhile(@NonNull final Activity screen, final int fixed, final int kept,
                                 @NonNull final String name)
    {
        final Runnable release = enter(screen, fixed, true);
        try
        {
            final View keep = buttonOf(screen, kept, false);
            assertTrue("a keyboard's focus on the " + what(kept, false),
                       onMain(() -> keep.requestFocus() && keep.isFocused()));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            settle();
            release.run();
            fixesCome(screen);
            shot(screen, focusShot(screen, name));
            return noted("a keyboard's " + what(kept, false) + " while the fixes of a " + what(fixed, true)
                         + " are worked out: " + where(screen, false));
        }
        finally
        {
            release.run();
        }
    }

    /**
     * KHANDAQ (APP-15 level 5g): a keyboard's Enter on the Keep of the warning in place 0, and again on the Keep then
     * in that place: the second keeps the warning that came there, not the one kept before, whichever view the Keep
     * is.
     */
    @NonNull
    private String keptTwice(@NonNull final Activity screen, @NonNull final String name)
    {
        for (int time = 0; time < 2; time++)
        {
            enter(screen, 0, false).run();
            fixesCome(screen);
        }
        shot(screen, focusShot(screen, name));
        return noted("a keyboard's " + what(0, false) + ", twice: " + where(screen, false));
    }

    /** A keyboard's Enter on the Fix of the first warning, the fixes in their own time: where the focus is then. */
    @NonNull
    private String byKeyboardInTime(@NonNull final Activity screen, @NonNull final String name)
    {
        final View fix = buttonOf(screen, 0, true);
        assertTrue("a keyboard's focus on the " + what(0, true), onMain(() -> fix.requestFocus() && fix.isFocused()));
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        fixesCome(screen);
        shot(screen, focusShot(screen, name));
        return noted("a keyboard's " + what(0, true) + ", the fixes in their own time: " + where(screen, false));
    }

    /**
     * A keyboard's focus put on the Fix ({@code fix}) or the Keep of the warning in {@code place}, and its Enter there,
     * the screen drawn after it; the fixes it asks for are held until the Runnable given back runs.
     */
    @NonNull
    private Runnable enter(@NonNull final Activity screen, final int place, final boolean fix)
    {
        final View button = buttonOf(screen, place, fix);
        assertTrue("a keyboard's focus on the " + what(place, fix),
                   onMain(() -> button.requestFocus() && button.isFocused()));
        final Runnable release = holdFixes(screen);
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        settle();
        assertEquals("the fixes known after the " + what(place, fix), !fix, onMain(() -> fixesKnown(screen)));
        return release;
    }

    /**
     * TalkBack's focus put on the Fix ({@code fix}) or the Keep of the warning in {@code place} and its double tap
     * there, through the tree it is given. With {@code hold} the fixes it asks for are held back until the screen has
     * drawn itself, and TalkBack's focus is moved meanwhile to the node {@code to} finds, or left where the step gave
     * it for null: where it stands then and once they came, whether on the same view, and what it was given as they
     * came. Without, once they came in their own time: where it stands, and what it was given since the double tap.
     * What it was given on the way goes to the log too.
     */
    @NonNull
    private String byTalkBack(@NonNull final Activity screen, final int place, final boolean fix, final boolean hold,
                              @Nullable final Function<Activity, AccessibilityNodeInfo> to, @NonNull final String name)
    {
        final String what = what(place, fix);
        final AccessibilityNodeInfo node = nodeOf(screen, place, fix);
        assertNotNull("the " + what + " in the tree", node);
        assertTrue("TalkBack's focus put on the " + what,
                   node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS));
        waitUntil(5_000L, "TalkBack's focus on the " + what, () -> node.equals(spokenNode()));
        settle();
        // The events of TalkBack's focus from here on: the first of their words, and their description.
        final List<String[]> given = Collections.synchronizedList(new ArrayList<>());
        final UiAutomation ui = instrumentation.getUiAutomation();
        ui.setOnAccessibilityEventListener(event -> {
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
                && TextUtils.equals(context.getPackageName(), event.getPackageName()))
            {
                final CharSequence described = event.getContentDescription();
                given.add(new String[]{event.getText().isEmpty() ? null : String.valueOf(event.getText().get(0)),
                                       described == null ? null : described.toString()});
            }
        });
        final Runnable release = hold ? holdFixes(screen) : () -> {
        };
        try
        {
            assertTrue("TalkBack's double tap on the " + what, node.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            if (!hold)
            {
                fixesCome(screen);
                shot(screen, focusShot(screen, name));
                final List<String> said = said(screen, given);
                Log.i(TAG, "said TalkBack's " + what + ", the fixes in their own time: " + said);
                return noted("TalkBack's " + what + ", the fixes in their own time: " + talkBackOn(screen) + ", given "
                             + said + ", of " + onMain(() -> warningRows(screen).size()) + " warnings");
            }
            settle();
            assertEquals("the fixes known after the " + what, !fix, onMain(() -> fixesKnown(screen)));
            String held = talkBackOn(screen);
            if (to != null)
            {
                final AccessibilityNodeInfo target = to.apply(screen);
                assertNotNull("where TalkBack's focus is moved, after the " + what, target);
                assertTrue("TalkBack's focus moved",
                           target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS));
                waitUntil(5_000L, "TalkBack's focus moved", () -> target.equals(spokenNode()));
                settle();
                held += ", moved to " + talkBackOn(screen);
            }
            final View before = onMain(() -> spokenView(screen));
            final int atStep = given.size();
            shot(screen, focusShot(screen, name + "-held"));
            release.run();
            fixesCome(screen);
            shot(screen, focusShot(screen, name));
            final View now = onMain(() -> spokenView(screen));
            final List<String> said = said(screen, given);
            final List<String> came = said.subList(Math.min(atStep, said.size()), said.size());
            Log.i(TAG, "said TalkBack's " + what + ": " + said.subList(0, said.size() - came.size()) + " at the step, "
                       + came + " as the fixes came");
            return noted("TalkBack's " + what + ": " + held + ", then " + talkBackOn(screen)
                         + (now == null ? "" : now == before ? ", the same view" : ", another view") + ", given " + came
                         + " as the fixes came, of " + onMain(() -> warningRows(screen).size()) + " warnings");
        }
        finally
        {
            release.run();
            ui.setOnAccessibilityEventListener(null);
        }
    }

    /** What TalkBack's focus was given to by each event of {@code given}, in turn, as whatSays says it. */
    @NonNull
    private List<String> said(@NonNull final Activity screen, @NonNull final List<String[]> given)
    {
        return onMain(() -> {
            final List<String> out = new ArrayList<>();
            synchronized (given)
            {
                for (final String[] event : given)
                {
                    out.add(whatSays(screen, event[0], event[1]));
                }
            }
            return out;
        });
    }

    /**
     * The node of the Fix ({@code fix}) or the Keep of the warning in {@code place} in the tree TalkBack is given: the
     * first after the words of that warning, before those of the next.
     */
    @Nullable
    private AccessibilityNodeInfo nodeOf(@NonNull final Activity screen, final int place, final boolean fix)
    {
        final List<String> words = onMain(() -> warningWords(screen));
        final String label = screen.getString(fix ? R.string.air_colours_fix : R.string.air_colours_keep);
        int at = -1;
        for (final AccessibilityNodeInfo node : saying())
        {
            final CharSequence text = node.getText();
            final int warning = text == null ? -1 : words.indexOf(text.toString());
            if (warning >= 0)
            {
                at = warning;
            }
            else if (at == place && label.equals(wordsOf(node)))
            {
                return node;
            }
        }
        return null;
    }

    @Nullable
    private AccessibilityNodeInfo spokenNode()
    {
        return instrumentation.getUiAutomation().findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    }

    /**
     * What TalkBack's focus stands on: the view of the screen it is on, as whatIs says it, else its node in the tree it
     * is given (whatSays); "nowhere" for none.
     */
    @NonNull
    private String talkBackOn(@NonNull final Activity screen)
    {
        final String view = onMain(() -> {
            final View on = spokenView(screen);
            return on == null ? null : whatIs(screen, on);
        });
        if (view != null)
        {
            return view;
        }
        final AccessibilityNodeInfo focus = spokenNode();
        if (focus == null)
        {
            return "nowhere";
        }
        final CharSequence text = focus.getText();
        final CharSequence described = focus.getContentDescription();
        return onMain(() -> whatSays(screen, text, described));
    }

    /**
     * KHANDAQ (APP-15 level 5g): the view of the screen TalkBack's focus stands on, as the node of each view says it;
     * null for none.
     */
    @Nullable
    private static View spokenView(@NonNull final Activity screen)
    {
        return spokenIn(screen.getWindow().getDecorView());
    }

    @Nullable
    private static View spokenIn(@NonNull final View view)
    {
        if (view.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                final View found = spokenIn(((ViewGroup) view).getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Where a keyboard's focus or TalkBack's stands on the screen of an import or Your colours, and how many warnings
     * it shows.
     */
    @NonNull
    private String where(@NonNull final Activity screen, final boolean talkBack)
    {
        final String on = talkBack ? talkBackOn(screen) : onMain(() -> keyboardFocus(screen));
        return on + ", of " + onMain(() -> warningRows(screen).size()) + " warnings";
    }

    /** Until the screen knows the fixes of the warnings it shows, and has drawn them. */
    private void fixesCome(@NonNull final Activity screen)
    {
        waitUntil(SCREEN_MS, "the fixes of the warnings", () -> onMain(() -> fixesKnown(screen)));
        settle();
    }

    /** The Fix ({@code fix}) or the Keep of the warning in {@code place}, as the screen shows it now. */
    @NonNull
    private View buttonOf(@NonNull final Activity screen, final int place, final boolean fix)
    {
        final View button = onMain(() -> warningButton(screen, place, fix));
        assertNotNull("no " + what(place, fix) + " in " + onMain(() -> warningWords(screen)), button);
        return button;
    }

    /**
     * The fixes the screen of an import or Your colours works out next held until the Runnable given back runs: its
     * worker first waits for it. So the screen draws itself after a step before they come.
     */
    @NonNull
    private static Runnable holdFixes(@NonNull final Activity screen)
    {
        final ExecutorService fixes = fieldOf(screen, "fixes");
        final CountDownLatch held = new CountDownLatch(1);
        fixes.execute(() -> {
            try
            {
                held.await();
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        return held::countDown;
    }

    /**
     * Whether the screen of an import or Your colours knows the fixes of the warnings it shows (AirColours.fixesKnown).
     */
    private static boolean fixesKnown(@NonNull final Activity screen)
    {
        final AirColours colours = fieldOf(screen, screen instanceof AirColoursActivity ? "model" : "colours");
        return colours != null && colours.fixesKnown();
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private static <T> T fieldOf(@NonNull final Activity screen, @NonNull final String name)
    {
        try
        {
            final Field field = screen.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(screen);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("the screen's " + name, e);
        }
    }

    /**
     * The rows of the warnings of the screen of an import or Your colours, in their order: the last part of the section
     * of its preview holds them, each with its words first.
     */
    @NonNull
    private static List<ViewGroup> warningRows(@NonNull final Activity screen)
    {
        final List<ViewGroup> rows = new ArrayList<>();
        final ViewGroup card = cardOf(screen);
        if (card != null && card.getParent() instanceof ViewGroup)
        {
            final ViewGroup section = (ViewGroup) card.getParent();
            final View warnings = section.getChildAt(section.getChildCount() - 1);
            if (warnings != card && warnings instanceof ViewGroup)
            {
                for (int i = 0; i < ((ViewGroup) warnings).getChildCount(); i++)
                {
                    rows.add((ViewGroup) ((ViewGroup) warnings).getChildAt(i));
                }
            }
        }
        return rows;
    }

    /** The words of each warning the screen of an import or Your colours shows, in their order. */
    @NonNull
    private static List<String> warningWords(@NonNull final Activity screen)
    {
        final List<String> words = new ArrayList<>();
        for (final ViewGroup row : warningRows(screen))
        {
            words.add(String.valueOf(((TextView) row.getChildAt(0)).getText()));
        }
        return words;
    }

    @Nullable
    private static View warningButton(@NonNull final Activity screen, final int place, final boolean fix)
    {
        final List<ViewGroup> rows = warningRows(screen);
        return place < rows.size()
               ? button(rows.get(place), screen.getString(fix ? R.string.air_colours_fix : R.string.air_colours_keep))
               : null;
    }

    /** Where a keyboard's focus stands on the screen of an import or Your colours, as whatIs says it. */
    @NonNull
    private static String keyboardFocus(@NonNull final Activity screen)
    {
        return whatIs(screen, screen.getWindow().getDecorView().findFocus());
    }

    /**
     * What {@code view} is on the screen of an import or Your colours: "the words of N", "the Fix of N" or "the Keep of
     * N" of the warning shown in place N, "the preview", "the side" (Light or Dark of Your colours, the side edited),
     * else the name of its id or its class; "nowhere" for none.
     */
    @NonNull
    private static String whatIs(@NonNull final Activity screen, @Nullable final View view)
    {
        if (view == null)
        {
            return "nowhere";
        }
        if (view == cardOf(screen))
        {
            return "the preview";
        }
        final String side = sideKey() + ":";
        for (View at = view; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null)
        {
            final String key = AirFocusKeep.keyOf(at);
            if (key != null && key.startsWith(side))
            {
                return "the side";
            }
        }
        final List<ViewGroup> rows = warningRows(screen);
        for (int place = 0; place < rows.size(); place++)
        {
            if (view == rows.get(place).getChildAt(0))
            {
                return "the words of " + place;
            }
            for (final boolean fix : new boolean[]{true, false})
            {
                if (view == warningButton(screen, place, fix))
                {
                    return "the " + what(place, fix);
                }
            }
        }
        if (view.getId() != View.NO_ID)
        {
            try
            {
                return screen.getResources().getResourceEntryName(view.getId());
            }
            catch (Resources.NotFoundException e)
            {
                // An id made in code: the view's class tells it.
            }
        }
        return view.getClass().getSimpleName();
    }

    /**
     * What a node or an event of TalkBack's focus is on the screen of an import or Your colours, by its words and its
     * description: "the preview" (its description), "the words of N" of the warning shown in place N (its words), else
     * those words.
     */
    @NonNull
    private static String whatSays(@NonNull final Activity screen, @Nullable final CharSequence text,
                                   @Nullable final CharSequence described)
    {
        if (described != null && screen.getString(R.string.air_settings_text_preview).contentEquals(described))
        {
            return "the preview";
        }
        final int place = text == null ? -1 : warningWords(screen).indexOf(text.toString());
        if (place >= 0)
        {
            return "the words of " + place;
        }
        return "'" + (!TextUtils.isEmpty(described) ? described : text) + "'";
    }

    @NonNull
    private static String what(final int place, final boolean fix)
    {
        return (fix ? "Fix" : "Keep") + " of " + place;
    }

    /** A step's outcome, in the log as it comes. */
    @NonNull
    private static String noted(@NonNull final String step)
    {
        Log.i(TAG, "focus " + step);
        return step;
    }

    /** KHANDAQ (APP-15 level 5g): the name of a picture of a step of the focus, by its screen and the step's name. */
    @NonNull
    private static String focusShot(@NonNull final Activity screen, @NonNull final String name)
    {
        return (screen instanceof AirColoursActivity ? "yours-focus-" : "import-focus-") + name;
    }

    /** The key of the side Your colours edits, as its control carries it with the place of the side after it. */
    @NonNull
    private static String sideKey()
    {
        try
        {
            final Field field = AirColoursActivity.class.getDeclaredField("KEY_SIDE");
            field.setAccessible(true);
            return (String) field.get(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("the key of the side of Your colours", e);
        }
    }

    // ---- the looks ----

    /** Opens an appearance kept in memory and puts its mode in force, as a profile that opens does. */
    private void open(@NonNull final String json)
    {
        stored = json;
        final String choice = ProfileAppearance.open(new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                return stored;
            }

            @Override
            public void write(@NonNull final String written)
            {
                stored = written;
            }
        }, null, false);
        instrumentation.runOnMainSync(() -> ProfileAppearance.apply(choice));
    }

    /**
     * A look of a person's colours whose custom is {@code custom}, read as a file is: by day, as a look without a mode
     * would follow the system's.
     */
    @NonNull
    private static Map<String, Object> lookOf(@NonNull final String custom)
    {
        return readLook("{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"light\",\"theme\":\"custom\","
                        + "\"custom\":" + custom + "}");
    }

    @NonNull
    private static Map<String, Object> readLook(@NonNull final String json)
    {
        final KqExchange.Read read = KqExchange.readFile(json.getBytes(StandardCharsets.UTF_8));
        assertTrue(json, read.ok);
        assertNotNull(read.look);
        return read.look;
    }

    /** The preview of a look over the appearance open, as the screen of an import makes it. */
    @NonNull
    private static AppearanceDocument previewOf(@NonNull final Map<String, Object> look)
    {
        return AirAppearanceImportActivity.previewDocument(ProfileAppearance.documentJson(), look, null, null);
    }

    @Nullable
    private static KqDerive.Palette drawnOf(@NonNull final Map<String, Object> look)
    {
        return ProfileAppearance.drawnOf(previewOf(look), AppearanceDocument.VARIANT_LIGHT);
    }

    /** The warnings of a look by day, as the screen of an import has them once their fixes have come. */
    @NonNull
    private static AirColours modelOf(@NonNull final Map<String, Object> look)
    {
        final AirColours model = AirAppearanceImportActivity.coloursOf(previewOf(look), false);
        assertNotNull(model);
        final AirColours.Job job = model.job();
        if (job != null)
        {
            job.run();
            assertTrue(model.take(job));
        }
        return model;
    }

    /** The words of the warnings on the screen, in order: each warning's, its line, its Fix and its Keep. */
    @NonNull
    private static List<String> warningTexts(@NonNull final Activity screen, @NonNull final AirColours model)
    {
        final List<String> out = new ArrayList<>();
        for (final AirColours.Line line : model.lines())
        {
            out.add(AirColoursActivity.lineText(screen, line));
            final int after = AirAppearanceImportActivity.lineNote(line);
            if (after != 0)
            {
                out.add(screen.getString(after));
            }
            if (line.canFix())
            {
                out.add(screen.getString(R.string.air_colours_fix));
            }
            if (line.canKeep())
            {
                out.add(screen.getString(R.string.air_colours_keep));
            }
        }
        return out;
    }

    /** Until the warnings on the screen are {@code want}, in order and next to each other (their fixes come apart). */
    private void waitForWarnings(@NonNull final Activity screen, @NonNull final List<String> want)
    {
        final AtomicReference<List<String>> seen = new AtomicReference<>();
        final long until = SystemClock.uptimeMillis() + SCREEN_MS;
        while (true)
        {
            final List<String> texts = onMain(() -> shownTexts(screen));
            seen.set(texts);
            final int start = texts.indexOf(want.get(0));
            if (start >= 0 && start + want.size() <= texts.size()
                && texts.subList(start, start + want.size()).equals(want))
            {
                return;
            }
            if (SystemClock.uptimeMillis() > until)
            {
                fail("the warnings " + want + ": not in " + SCREEN_MS + " ms; the screen says " + seen.get());
            }
            SystemClock.sleep(200L);
        }
    }

    // ---- the views ----

    /** The card of a preview: the element TalkBack hears as "Preview", once the screen shows it. */
    @NonNull
    private ViewGroup waitForCard(@NonNull final Activity screen)
    {
        final AtomicReference<ViewGroup> card = new AtomicReference<>();
        waitUntil(SCREEN_MS, "the card of the preview", () -> {
            card.set(onMain(() -> cardOf(screen)));
            return card.get() != null;
        });
        settle();
        return card.get();
    }

    @Nullable
    private static ViewGroup cardOf(@NonNull final Activity screen)
    {
        final View found = described(screen.getWindow().getDecorView(),
                                     screen.getString(R.string.air_settings_text_preview));
        return found instanceof ViewGroup ? (ViewGroup) found : null;
    }

    @Nullable
    private static View described(@NonNull final View view, @NonNull final String words)
    {
        if (view.isShown() && view.getContentDescription() != null && words.contentEquals(view.getContentDescription()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = described(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The header of a card (AirColoursActivity.previewHeader): the bar over its hairline. */
    @NonNull
    private static View headerOf(@NonNull final ViewGroup card)
    {
        return ((ViewGroup) card.getChildAt(0)).getChildAt(0);
    }

    /** The row of the chat list in the card of Your colours: the card's part that holds a row's name. */
    @NonNull
    private static View rowOf(@NonNull final ViewGroup card)
    {
        View part = card.findViewById(R.id.air_row_name);
        assertNotNull("the row in the card", part);
        while (part.getParent() != card)
        {
            part = (View) part.getParent();
        }
        return part;
    }

    /** The rows of the chat list of an import: what follows its card. */
    @NonNull
    private static View rowsOf(@NonNull final ViewGroup card)
    {
        final ViewGroup section = (ViewGroup) card.getParent();
        return section.getChildAt(section.indexOfChild(card) + 1);
    }

    @Nullable
    private static TextView textIn(@NonNull final View view, @NonNull final String words)
    {
        if (view instanceof TextView && words.contentEquals(((TextView) view).getText()))
        {
            return (TextView) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final TextView found = textIn(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The words of every text shown on a screen, in the order of its views. */
    @NonNull
    private static List<String> shownTexts(@NonNull final Activity screen)
    {
        final List<String> out = new ArrayList<>();
        texts(screen.getWindow().getDecorView(), out);
        return out;
    }

    private static void texts(@NonNull final View view, @NonNull final List<String> out)
    {
        if (!view.isShown())
        {
            return;
        }
        if (view instanceof TextView && !TextUtils.isEmpty(((TextView) view).getText()))
        {
            out.add(((TextView) view).getText().toString());
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                texts(group.getChildAt(i), out);
            }
        }
    }

    /** The button shown with these words. */
    @Nullable
    private static TextView button(@NonNull final Activity screen, @NonNull final String words)
    {
        final List<TextView> found = new ArrayList<>();
        buttons(screen.getWindow().getDecorView(), words, found);
        return found.isEmpty() ? null : found.get(0);
    }

    private static void buttons(@NonNull final View view, @NonNull final String words,
                                @NonNull final List<TextView> out)
    {
        if (!view.isShown())
        {
            return;
        }
        if (view instanceof TextView && view.isClickable() && words.contentEquals(((TextView) view).getText()))
        {
            out.add((TextView) view);
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                buttons(group.getChildAt(i), words, out);
            }
        }
    }

    /** The Fix of the warning whose words are {@code words}: the first Fix shown after them. */
    @Nullable
    private static View fixAfter(@NonNull final Activity screen, @NonNull final String words)
    {
        final TextView warning = textIn(screen.getWindow().getDecorView(), words);
        if (warning == null)
        {
            return null;
        }
        final ViewParent row = warning.getParent();
        return row instanceof View ? button((View) row, screen.getString(R.string.air_colours_fix)) : null;
    }

    @Nullable
    private static TextView button(@NonNull final View within, @NonNull final String words)
    {
        final List<TextView> found = new ArrayList<>();
        buttons(within, words, found);
        return found.isEmpty() ? null : found.get(0);
    }

    // ---- the colours ----

    /** The colour of a ground of its own: a plain colour, a shape's fill, or the state of a selector now; else none. */
    @Nullable
    private static Integer colourOrNone(@Nullable final Drawable ground)
    {
        Drawable now = ground;
        if (now instanceof DrawableContainer)
        {
            now = now.getCurrent();
        }
        if (now instanceof ColorDrawable)
        {
            return ((ColorDrawable) now).getColor();
        }
        if (now instanceof GradientDrawable)
        {
            final ColorStateList fill = ((GradientDrawable) now).getColor();
            return fill == null ? null : fill.getDefaultColor();
        }
        return null;
    }

    private static int colourOf(@Nullable final Drawable ground)
    {
        final Integer colour = colourOrNone(ground);
        if (colour == null)
        {
            throw new AssertionError("no colour of its own: " + ground);
        }
        return colour;
    }

    /** What a view stands on: its own ground when it is opaque, else the nearest opaque one under it. */
    private static int groundOf(@NonNull final View view)
    {
        View at = view;
        while (at != null)
        {
            final Integer colour = colourOrNone(at.getBackground());
            if (colour != null && Color.alpha(colour) == 0xFF)
            {
                return colour;
            }
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        throw new AssertionError("no ground under " + view);
    }

    /**
     * The colour most pixels of a view have in a picture of the screen, the view brought onto it first: its part not
     * covered by the bars of the screen.
     */
    private int mostOn(@NonNull final Activity screen, @NonNull final String name, @NonNull final Supplier<View> part)
    {
        onMain(() -> {
            final View view = part.get();
            return view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true);
        });
        settle();
        final Rect seen = onMain(() -> {
            final View view = part.get();
            final Rect visible = new Rect();
            if (!view.getGlobalVisibleRect(visible))
            {
                return null;
            }
            final int[] window = new int[2];
            view.getRootView().getLocationOnScreen(window);
            visible.offset(window[0], window[1]);
            return visible;
        });
        assertNotNull(name + ": on the screen", seen);
        assertTrue(name + ": a part of it to read, " + seen, seen.width() > 8 && seen.height() > 8);
        final Bitmap picture = MainScreenDevice.shot(screen, FOLDER, name);
        assertNotNull(name + ": a picture", picture);
        return MainScreenDevice.mostOf(picture, seen);
    }

    private void shot(@NonNull final Activity screen, @NonNull final String name)
    {
        MainScreenDevice.shot(screen, FOLDER, name);
    }

    private static String hex(final int colour)
    {
        return String.format("#%08X", colour);
    }

    // ---- TalkBack ----

    /**
     * TalkBack's touch exploration for the app, asked by the test's UiAutomation on the views important for
     * accessibility alone, as TalkBack asks; or the flags it had given back.
     */
    private void spoken(final boolean on)
    {
        final UiAutomation ui = instrumentation.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        if (on)
        {
            if (flagsBefore == -1)
            {
                flagsBefore = info.flags;
            }
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            info.flags &= ~AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        }
        else
        {
            info.flags = flagsBefore & ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            flagsBefore = -1;
        }
        ui.setServiceInfo(info);
        final AccessibilityManager manager = (AccessibilityManager) context.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        waitUntil(5_000L, "touch exploration " + (on ? "on" : "off") + " for the app",
                  () -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on);
    }

    /** The nodes of the tree TalkBack is given that say something, in its order, once one says {@code words}. */
    @NonNull
    private List<AccessibilityNodeInfo> waitForSaid(@NonNull final String words)
    {
        final AtomicReference<List<AccessibilityNodeInfo>> nodes = new AtomicReference<>();
        waitUntil(SCREEN_MS, "'" + words + "' in the tree", () -> {
            nodes.set(saying());
            for (final AccessibilityNodeInfo node : nodes.get())
            {
                if (words.equals(wordsOf(node)))
                {
                    return true;
                }
            }
            return false;
        });
        return nodes.get();
    }

    @NonNull
    private List<AccessibilityNodeInfo> saying()
    {
        final List<AccessibilityNodeInfo> out = new ArrayList<>();
        final AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
        if (root != null)
        {
            saying(root, out);
        }
        return out;
    }

    private static void saying(@NonNull final AccessibilityNodeInfo node,
                               @NonNull final List<AccessibilityNodeInfo> out)
    {
        if (!TextUtils.isEmpty(wordsOf(node)))
        {
            out.add(node);
        }
        for (int i = 0; i < node.getChildCount(); i++)
        {
            final AccessibilityNodeInfo child = node.getChild(i);
            if (child != null)
            {
                saying(child, out);
            }
        }
    }

    @Nullable
    private AccessibilityNodeInfo nodeSaying(@NonNull final String words)
    {
        for (final AccessibilityNodeInfo node : saying())
        {
            if (words.equals(wordsOf(node)))
            {
                return node;
            }
        }
        return null;
    }

    /** What a node says: its description, else its text. */
    @NonNull
    private static String wordsOf(@NonNull final AccessibilityNodeInfo node)
    {
        final CharSequence words = !TextUtils.isEmpty(node.getContentDescription()) ? node.getContentDescription()
                                                                                    : node.getText();
        return words == null ? "" : words.toString();
    }

    @Nullable
    private String focusWords()
    {
        final AccessibilityNodeInfo focus = instrumentation.getUiAutomation().findFocus(
                AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        return focus == null ? null : wordsOf(focus);
    }

    // ---- the screen at rest ----

    @NonNull
    private static <A extends Activity> Activity shownOf(@NonNull final ActivityScenario<A> screen)
    {
        final AtomicReference<Activity> shown = new AtomicReference<>();
        screen.onActivity(shown::set);
        assertNotNull(shown.get());
        return shown.get();
    }

    /** What the screen has, read on its own thread; what fails there fails the test, not the app. */
    private <T> T onMain(@NonNull final Supplier<T> what)
    {
        final AtomicReference<T> value = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try
            {
                value.set(what.get());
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
}
