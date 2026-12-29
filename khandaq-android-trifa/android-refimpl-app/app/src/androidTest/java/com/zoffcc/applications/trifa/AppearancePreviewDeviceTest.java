package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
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
 * is read in the code and, for the header and the rows, in a picture of the screen. TalkBack is the test's own
 * UiAutomation asking for touch exploration as TalkBack does, on the views important for accessibility alone: the
 * tree, the focus and the state it is given. The appearance is a profile's kept in memory: no profile is made and
 * nothing goes out. The pictures stay in the app's files/appearance-preview.
 */
@RunWith(AndroidJUnit4.class)
public class AppearancePreviewDeviceTest
{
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
