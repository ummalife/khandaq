package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.encoder.ByteMatrix;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 20, docs/DESIGN-my-profile.md): My profile on Android. Who you are first, the four actions, then a
 * compact card with the QR code of your link that opens full screen at full brightness; Reset link the one change of
 * the antispam; nothing of the page lost. The app's own resources are not loaded in the unit tests: the code is drawn
 * here by its own view with the design tokens read from the generated files (BubbleTokens) at the densities of the
 * contract, with Robolectric's native graphics, and read back with zxing; what needs the app's strings and layouts is
 * checked in the sources, as LinkWiringTest does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirYouScreenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The fixed ID of the desktop's test of the page: a key, the antispam 297A3343, its check 5908. */
    private static final String ID =
            "DC43B11E32BDAFE763689CBFDC35F5A49DE19F8F68441D9FFFB8AEAE3A827951" + "297A3343" + "5908";
    /** The longest name hint a link carries: 64 bytes of UTF-8. */
    private static final String LONG_NAME = repeat("Д", 32);
    private static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    // ---- the code on the card (D3, section 4.4) ----

    @Test
    public void the_code_on_the_card_reads_back_as_the_link_at_every_density() throws Exception
    {
        for (final String name : new String[]{null, LONG_NAME})
        {
            final String link = OwnLink.of(ID, name);
            assertNotNull(link);
            assertEquals(name == null ? 107 : 194, link.getBytes(StandardCharsets.UTF_8).length);
            for (final float density : new float[]{1f, 2f, 2.625f})
            {
                for (final boolean dark : new boolean[]{false, true})
                {
                    final String where = (name == null ? "no name" : "long name") + " at " + density
                                         + (dark ? " dark" : " light");
                    final Context context = tokens(density, dark);
                    final AirQrView code = new AirQrView(context);
                    code.setText(link);
                    final Bitmap picture = draw(code, BubbleTokens.color("kq_surface", dark));
                    // qr-compact: 160dp, the quiet zone included.
                    assertEquals(where, Math.round(160 * density), picture.getWidth());
                    assertEquals(where, Math.round(160 * density), picture.getHeight());

                    final Result read = decode(picture);
                    assertEquals(where, link, read.getText());
                    // F6: the level of today on Android, zxing's default.
                    assertEquals(where, "L", String.valueOf(read.getResultMetadata()
                                                               .get(ResultMetadataType.ERROR_CORRECTION_LEVEL)));

                    final int modules = code.moduleCount();
                    final int[] dark0 = darkBounds(picture);
                    final int width = dark0[2] - dark0[0] + 1;
                    final int height = dark0[3] - dark0[1] + 1;
                    assertEquals(where, width, height);
                    assertEquals(where, 0, width % modules);
                    final int pitch = width / modules;
                    // A whole number of pixels a module, at least qr-module-min (2dp).
                    assertTrue(where + ": " + pitch, pitch >= Math.round(2 * density));
                    final int quiet = AirQrView.QUIET_MODULES * pitch;
                    assertTrue(where, dark0[0] >= quiet && dark0[1] >= quiet);
                    assertTrue(where, picture.getWidth() - 1 - dark0[2] >= quiet);
                    assertTrue(where, picture.getHeight() - 1 - dark0[3] >= quiet);
                    assertEveryModuleWhole(where, picture, dark0, modules, pitch);
                }
            }
        }
    }

    @Test
    public void the_symbol_is_the_one_of_today() throws Exception
    {
        // F6: the same symbol encodeAsBitmap makes (MultiFormatWriter, no hints), without its quiet zone.
        for (final String name : new String[]{null, LONG_NAME})
        {
            final String link = OwnLink.of(ID, name);
            final ByteMatrix ours = AirQrView.encode(link);
            assertNotNull(ours);
            final BitMatrix today = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0);
            assertEquals(ours.getWidth() + 2 * AirQrView.QUIET_MODULES, today.getWidth());
            for (int y = 0; y < ours.getHeight(); y++)
            {
                for (int x = 0; x < ours.getWidth(); x++)
                {
                    assertEquals(x + "," + y, ours.get(x, y) == 1,
                                 today.get(x + AirQrView.QUIET_MODULES, y + AirQrView.QUIET_MODULES));
                }
            }
        }
    }

    @Test
    public void a_code_too_large_for_its_side_grows_instead_of_shrinking()
    {
        assertEquals(160, AirQrView.sideFor(41, 160, 2));
        assertEquals((177 + 8) * 2, AirQrView.sideFor(177, 160, 2));
        assertEquals(160, AirQrView.sideFor(0, 160, 2));
        assertEquals(2, AirQrView.modulePixels(65 - 8, 160));
        assertEquals(1, AirQrView.modulePixels(400, 160));
    }

    @Test
    public void without_an_id_the_card_shows_no_code()
    {
        final AirQrView code = new AirQrView(tokens(1f, false));
        code.setText(OwnLink.of(ID, null));
        assertTrue(code.moduleCount() > 0);
        code.setText(null);
        assertEquals(0, code.moduleCount());
        final Bitmap picture = draw(code, BubbleTokens.color("kq_surface", false));
        assertEquals(null, darkBounds(picture));
        assertFalse(AirYouScreen.idReady(null));
        assertFalse(AirYouScreen.idReady(ID.substring(0, 64)));
        assertTrue(AirYouScreen.idReady(ID));
    }

    // ---- full screen (D2, section 4.3) ----

    @Test
    public void the_full_screen_code_is_whole_modules_up_to_qr_max()
    {
        // A 390dp phone at 3x: 1170 px less the margins of space-24, qr-max 400dp = 1200 px.
        final int side = AirQrFullScreen.side(41, 1170 - 2 * 72, 1200, 480);
        assertEquals(0, side % (41 + 8));
        assertTrue(side <= 1170 - 2 * 72);
        assertTrue(side > 480);
        // A tablet: no larger than qr-max.
        assertTrue(AirQrFullScreen.side(53, 3000, 1200, 480) <= 1200);
        // Never under the compact side.
        assertEquals(480, AirQrFullScreen.side(53, 100, 1200, 480));
    }

    /**
     * KHANDAQ (inbox #182, Khandaq Testers 06.12.2026: "at night it blinds"): the full-screen code is no brighter by
     * itself; Brightness under it turns full brightness on, and off again, on the dialog's own window, which the system
     * takes away with its brightness when it closes.
     */
    @Test
    public void the_full_screen_window_is_bright_only_by_a_tap()
    {
        final Dialog dialog = new Dialog(ApplicationProvider.getApplicationContext(),
                                         android.R.style.Theme_DeviceDefault_NoActionBar);
        assertNotNull(dialog.getWindow());
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
                     dialog.getWindow().getAttributes().screenBrightness, 0f);
        AirQrFullScreen.setBrightness(dialog.getWindow(), true);
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL,
                     dialog.getWindow().getAttributes().screenBrightness, 0f);
        AirQrFullScreen.setBrightness(dialog.getWindow(), false);
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
                     dialog.getWindow().getAttributes().screenBrightness, 0f);
        final String qr = code("AirQrFullScreen.java");
        final String show = body(qr, "static Dialog show(");
        assertTrue(show.contains("final Window window = dialog.getWindow();"));
        assertFalse("nothing raises it as it opens", show.contains("setBrightness(") || show.contains("raiseBrightness("));
        assertTrue(show.replaceAll("\\s+", "").contains("column.addView(brightness(activity,dialog),brightParams);"));
        final String button = body(qr, "private static View brightness(").replaceAll("\\s+", "");
        assertTrue(button.contains("activity.getString(R.string.air_wallpaper_brightness),R.drawable.kq_ic_sun"));
        assertTrue(button.contains("button.setOnClickListener(brightnessTap(dialog));"));
        final String tap = body(qr, "static View.OnClickListener brightnessTap(").replaceAll("\\s+", "");
        assertTrue(tap.contains("finalbooleanfull=!v.isSelected();setBrightness(window,full);v.setSelected(full);"));
        assertTrue("a switch for TalkBack", button.contains("info.setCheckable(true);info.setChecked(host.isSelected());"));
        assertFalse(show.contains("getActivity().getWindow()") || show.contains("activity.getWindow()"));
    }

    /**
     * KHANDAQ (accessibility, APP-13 a6; docs/SPOKEN.md section 4): a tap of Brightness sends a screen reader no event
     * of its own. The system's event of the click, which the view sends after the tap's work, is the one that goes,
     * and it finds the switch turned: on while the window is at full brightness, off once it is not. The tap sent a
     * second event of a click besides it.
     */
    @Test
    public void a_tap_of_brightness_goes_out_as_the_systems_one_click_with_the_switch_turned() throws Exception
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        final Activity activity = screen.get();
        final View button = new View(activity);
        final List<Boolean> clicks = new ArrayList<>();
        final FrameLayout root = new FrameLayout(activity)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                if (child == button && event.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED)
                {
                    clicks.add(button.isSelected());
                }
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        root.addView(button, new FrameLayout.LayoutParams(48, 48));
        activity.setContentView(root);
        final Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        assertNotNull(dialog.getWindow());
        final AccessibilityManager accessibility = ShadowAccessibilityManager.getInstance(activity);
        shadowOf(accessibility).setEnabled(true);
        try
        {
            button.setOnClickListener(AirQrFullScreen.brightnessTap(dialog));
            assertTrue(button.performClick());
            assertEquals("one event of a click, which finds it on", Collections.singletonList(true), clicks);
            assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL,
                         dialog.getWindow().getAttributes().screenBrightness, 0f);
            clicks.clear();
            assertTrue(button.performClick());
            assertEquals("one event of a click, which finds it off", Collections.singletonList(false), clicks);
            assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE,
                         dialog.getWindow().getAttributes().screenBrightness, 0f);
        }
        finally
        {
            shadowOf(accessibility).setEnabled(false);
            screen.pause().stop().destroy();
        }
    }

    /**
     * Redesign v2, the kit's "My QR code": the bar with the arrow that closes it (TalkBack: Close, the button it
     * replaces) and the title; from My profile the whole ID, Copy ID and Copy link, and Share profile at the foot, the
     * same clipboard words and the same link sent as My profile's tiles. Settings and the appearance keep the code
     * alone.
     */
    @Test
    public void the_full_screen_code_is_the_kit_s_page_with_my_profile_s_actions()
    {
        final String page = bare(code("AirQrFullScreen.java"));
        final String bar = body(page, "private static View bar(final Activity activity, final Dialog dialog,");
        assertTrue(bar.contains("back.setImageResource(R.drawable.kq_ic_arrow_left);"));
        assertTrue(bar.contains("back.setContentDescription(activity.getString(R.string.air_you_qr_close));"));
        assertTrue(bar.contains("back.setOnClickListener(v -> dialog.dismiss());"));
        assertTrue(bar.contains("R.style.TextAppearance_KQ_Air_BarTitle"));
        final String show = body(page, "static Dialog show(");
        // Two branches of the one page: our own code (My profile) and the code alone (Settings, an appearance).
        final int first = show.indexOf("if (ownId != null)");
        final int second = show.indexOf("if (ownId != null)", first + 1);
        assertTrue(first > 0 && second > first);
        assertEquals("no third branch", -1, show.indexOf("if (ownId != null)", second + 1));
        final String own = body(show.substring(first), "if (ownId != null)");
        final int id = own.indexOf("AirStepKit.idCard(activity, activity.getString(R.string.profile_label_myid), "
                                   + "ownId, null)");
        final int copyId = own.indexOf("copy(root, ownId, R.string.profile_label_myid, R.string.air_you_copied)");
        final int copyLink = own.indexOf("copy(root, link, R.string.link_copy, R.string.link_copied)");
        assertTrue(id >= 0 && copyId > id && copyLink > copyId);
        final String foot = body(show.substring(second), "if (ownId != null)");
        assertTrue(foot.contains("share.setOnClickListener(v -> share(activity, link, name));"));
        assertTrue(foot.contains("R.string.link_share_profile"));
        // Nothing of ours outside the two branches: Share profile, the ID and the copies only with our own code.
        assertEquals(1, show.split("R.string.link_share_profile", -1).length - 1);
        assertEquals(1, show.split("AirStepKit.idCard\\(", -1).length - 1);
        assertEquals(2, show.split("copy\\(root,", -1).length - 1);
        assertEquals(2, own.split("copy\\(root,", -1).length - 1);
        // My profile and Settings' profile card open our own code (W1); an appearance opens the code alone.
        assertTrue(body(page, "static Dialog showOwn(final Activity activity, final String link,")
                           .contains("AirQrView.LEVEL, toxId);"));
        assertFalse(page.contains("static Dialog show(final Activity activity, final String link, "
                                  + "@Nullable final String name)"));
        assertTrue(body(page, "private static Dialog show(final Activity activity, final String link, "
                              + "@StringRes final int titleText, @StringRes final int said, @Nullable final String "
                              + "name, @StringRes final int caption, final ErrorCorrectionLevel level)")
                           .contains("return show(activity, link, titleText, said, name, caption, level, null);"));
        final String settings = bare(code("SettingsTabFragment.java"));
        assertTrue(settings.contains("AirQrFullScreen.showOwn(activity, OwnLink.of(id, own), own, id);"));
        assertFalse(settings.contains("AirQrFullScreen.show(activity,"));
        assertTrue(show.contains("ViewCompat.setOnApplyWindowInsetsListener(root,"));
        assertTrue(show.contains("ScreenshotGuard.mark(dialog);"));
        // The same words to another app as My profile's Share profile, with the same preview (task 46, LinkShare).
        final String send = body(page, "private static void share(final Activity activity, final String link, "
                                       + "@Nullable final String name)");
        assertTrue(send.contains("LinkShare.own(activity, link, name, activity.getString(R.string.link_share_profile));"));
        final String fragment = bare(code("ProfileContentFragment.java"));
        assertTrue(body(fragment, "public void shareProfile()")
                           .contains("LinkShare.own(activity, link, TRIFAGlobals.global_my_name, "
                                     + "getString(R.string.link_share_profile));"));
        // The appearance's export keeps the code without our actions (Settings opens our own page since W1).
        assertTrue(body(page, "static Dialog showAppearance(final Activity activity, final String link)")
                           .contains("ErrorCorrectionLevel.M);"));
        assertFalse(page.contains("air_you_qr_close), false)"));
    }

    // ---- the wide place (2.2) ----

    /**
     * Under 576 dp of room who you are, the actions and the card stand one under the other; from 576 dp the card
     * stands upright at the end beside who you are, space-32 between them, and the actions run under both; mirrored
     * right to left.
     */
    @Test
    public void from_576_dp_the_card_stands_upright_beside_who_you_are()
    {
        final float density = 2f;
        final Context context = tokens(density, false);
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final int room = AirYouScreen.Head.besideRoom(context.getResources());
        assertEquals(576 * 2, room);
        final int cardWidth = Math.round((160 + 2 * 16) * density);
        for (final int direction : new int[]{View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL})
        {
            final boolean rtl = direction == View.LAYOUT_DIRECTION_RTL;
            final Block who = new Block(context, 300);
            final Block actions = new Block(context, 100);
            final Card card = new Card(context, 200, cardWidth);
            final AirYouScreen.Head head = new AirYouScreen.Head(context, who, actions, card);
            head.setLayoutDirection(direction);

            lay(head, room - 1);
            assertFalse(head.wide());
            assertFalse(card.upright);
            assertEquals(room - 1, card.getWidth());
            assertEquals(0, who.getTop());
            assertEquals(300 + Math.round(24 * density), actions.getTop());
            assertEquals(actions.getBottom() + Math.round(8 * density), card.getTop());
            assertEquals(room - 1, who.getWidth());

            lay(head, room);
            final String where = rtl ? "right to left" : "left to right";
            assertTrue(where, head.wide());
            assertTrue(where, card.upright);
            assertEquals(where, cardWidth, card.getWidth());
            assertEquals(where, room - cardWidth - Math.round(32 * density), who.getWidth());
            assertEquals(where, 0, card.getTop());
            assertEquals(where, 0, who.getTop());
            assertEquals(where, rtl ? 0 : room - cardWidth, card.getLeft());
            assertEquals(where, rtl ? room - who.getWidth() : 0, who.getLeft());
            assertEquals(where, 300 + Math.round(24 * density), actions.getTop());
            assertEquals(where, room, actions.getWidth());
        }
    }

    // ---- the tiles (2.1, item 4; test 8) ----

    /** Redesign v2: two a row as the kit's profile, however narrow the labels; one a row when one does not fit. */
    @Test
    public void the_tiles_stand_two_or_one_a_row()
    {
        final List<AirYouScreen.LabelFit> narrow = Collections.nCopies(4, width -> width >= 60);
        assertEquals(2, AirYouScreen.tileColumns(328, 8, 8, narrow));
        // (328 - 8) / 2 - 2 * 8 = 144: a label of 144 stands, one of 145 does not.
        final List<AirYouScreen.LabelFit> edge = Arrays.asList(width -> width >= 60, width -> width >= 144,
                                                               width -> width >= 60, width -> width >= 60);
        assertEquals(2, AirYouScreen.tileColumns(328, 8, 8, edge));
        final List<AirYouScreen.LabelFit> one = Arrays.asList(width -> width >= 60, width -> width >= 145,
                                                              width -> width >= 60, width -> width >= 60);
        assertEquals(1, AirYouScreen.tileColumns(328, 8, 8, one));
    }

    /**
     * Redesign v2, the kit's profile: the glyph over the label on a card at least 76 high, Share profile filled in the
     * action colour, the others' glyphs in the action colour and Reset link's in the danger colour; the code's card
     * says Make bigger while there is a code.
     */
    @Test
    public void the_actions_and_the_code_s_card_are_the_kit_s()
    {
        final String screen = bare(code("AirYouScreen.java"));
        final String tile = body(screen, "Tile(final Context context, @DrawableRes final int icon, "
                                         + "@StringRes final int words, final Tone tone)");
        assertTrue(tile.contains("setBackgroundResource(R.drawable.air_bg_button_accent);"));
        assertTrue(tile.contains("setBackgroundResource(R.drawable.air_bg_plate);"));
        assertTrue(tile.contains("setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_you_action));"));
        assertTrue("no circle under the glyph", !tile.contains("OVAL") && !tile.contains("kq_size_tile_phone"));
        assertTrue(tile.contains("R.style.TextAppearance_KQ_Air_LabelStrong"));
        final String tint = body(screen, "private void tint()");
        assertTrue(tint.contains("tone == Tone.FILLED ? R.color.kq_on_accent"));
        assertTrue(tint.contains("tone == Tone.DANGER ? R.color.kq_danger : R.color.kq_accent;"));
        assertTrue("a tile waiting for the ID is quiet", tint.contains("!isEnabled() ? R.color.kq_ink_3"));
        assertTrue(BubbleTokens.read("src/main/res/values/kq_dimens.xml")
                           .contains("<dimen name=\"kq_size_you_action\">76dp</dimen>"));
        assertTrue(body(screen, "private void bindReady(final boolean ready)")
                           .contains("qrCard.bigger.setVisibility(ready ? View.VISIBLE : View.GONE);"));
        final String card = body(screen, "QrCard(final Context context)");
        assertTrue(card.contains("bigger.setText(R.string.air_you_qr_bigger);"));
        assertTrue(card.contains("context.getDrawable(R.drawable.kq_ic_maximize_2)"));
        // The kit's words, and the ones the calls already say for Make bigger.
        final String[] words = {"Make bigger", "Увеличить", "تكبير", "放大"};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(words[i], string(LANGUAGES[i], "strings_air.xml", "air_you_qr_bigger"));
            assertEquals(string(LANGUAGES[i], "strings_air_calls.xml", "air_call_view_bigger"),
                         string(LANGUAGES[i], "strings_air.xml", "air_you_qr_bigger"));
        }
    }

    @Test
    public void no_word_of_a_tile_is_broken_in_four_languages_at_large_text()
    {
        final float label = BubbleTokens.dimension("kq_text_label");
        final int s8 = Math.round(BubbleTokens.dimension("kq_space_8"));
        final int s12 = Math.round(BubbleTokens.dimension("kq_space_12"));
        final int s16 = Math.round(BubbleTokens.dimension("kq_space_16"));
        final int glyph = Math.round(BubbleTokens.dimension("kq_size_icon"));
        for (final String language : LANGUAGES)
        {
            final String[] words = {string(language, "strings_links.xml", "link_share_profile"),
                                     string(language, "strings_links.xml", "link_copy"),
                                     string(language, "strings_air.xml", "air_you_copy"),
                                     string(language, "strings_links.xml", "link_reset")};
            for (final float scale : new float[]{1f, 1.3f, 2f})
            {
                for (final int phone : new int[]{320, 360, 412})
                {
                    final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
                    paint.setTextSize(label * scale);
                    final List<AirYouScreen.LabelFit> fits = new ArrayList<>();
                    for (final String word : words)
                    {
                        fits.add(width -> AirYouScreen.labelFits(word, paint, width, AirYouScreen.TILE_LINES));
                    }
                    // The column of the page has space-16 on either side; the tiles stand space-8 apart with
                    // space-8 inside.
                    final int width = phone - 2 * s16;
                    final int columns = AirYouScreen.tileColumns(width, s8, s8, fits);
                    if (columns > 1)
                    {
                        final int inner = (width - (columns - 1) * s8) / columns - 2 * s8;
                        for (final String word : words)
                        {
                            assertTrue(language + " " + scale + " " + phone + " " + word,
                                       AirYouScreen.labelFits(word, paint, inner, AirYouScreen.TILE_LINES));
                        }
                    }
                    else
                    {
                        // One a row: the label beside the glyph has the width less the tile's padding, the glyph and
                        // the gap.
                        final int beside = width - s12 - glyph - s12 - s12;
                        for (final String word : words)
                        {
                            assertTrue(language + " " + scale + " " + phone + " " + word,
                                       AirYouScreen.labelFits(word, paint, beside, Integer.MAX_VALUE));
                        }
                    }
                }
            }
        }
    }

    @Test
    public void a_word_wider_than_its_place_does_not_fit()
    {
        final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setTextSize(12);
        final int word = Math.round(paint.measureText("Поделиться"));
        assertFalse(AirYouScreen.labelFits("Поделиться профилем", paint, word - 1, 9));
        assertTrue(AirYouScreen.labelFits("Поделиться профилем", paint, word + 1, 2));
        assertFalse(AirYouScreen.labelFits("x", paint, 0, 2));
    }

    // ---- the order, the element map and the wiring (sections 2 and 3; tests 1, 2, 4, 5, 6) ----

    @Test
    public void who_you_are_comes_first_then_the_actions_then_the_code()
    {
        final String screen = bare(code("AirYouScreen.java"));
        final String build = body(screen, "AirYouScreen(final LinearLayout column, final Actions actions,");
        final int photo = build.indexOf("photo = new AirTileView(context);");
        final int name = build.indexOf("new HugRow(context, nameField,");
        final int presence = build.indexOf("presenceButton = presencePill(presenceDot, presence);");
        final int status = build.indexOf("new HugRow(context, statusField,");
        final int share = build.indexOf("new Tile(context, R.drawable.kq_ic_share, R.string.link_share_profile, "
                                        + "Tile.Tone.FILLED)");
        final int qr = build.indexOf("qrCard = new QrCard(context);");
        final int details = build.indexOf("detailsRow = detailsRow(detailsChevron);");
        final int[] order = {photo, name, presence, status, share, qr, details};
        for (int i = 0; i < order.length; i++)
        {
            assertTrue("element " + i, order[i] >= 0);
            assertTrue("element " + i, i == 0 || order[i - 1] < order[i]);
        }
        // The photo at avatar-large in the kit's corners, the code at qr-compact (AirQrView's own side).
        assertTrue(build.contains("getDimensionPixelSize(R.dimen.kq_size_avatar_large)"));
        assertFalse(build.contains("photo.setCornerRadius("));
        assertTrue(bare(code("AirQrView.java")).contains("side = res.getDimensionPixelSize(R.dimen.kq_size_qr_compact);"));
    }

    /**
     * Redesign v2, the kit's profile: the camera at the photo's corner, the state of the node in words after its dot
     * under the name, the status a quiet line with the pencil after it, the Status row with its glyph.
     */
    @Test
    public void the_head_is_the_kit_s_photo_with_its_camera_the_state_in_words_and_the_status_line()
    {
        final String screen = bare(code("AirYouScreen.java"));
        final String build = body(screen, "AirYouScreen(final LinearLayout column, final Actions actions,");
        assertTrue(build.contains("photoButton.addView(AirScreenKit.photoAction(context, R.drawable.kq_ic_camera),"));
        assertTrue(build.contains("AirScreenKit.veilPhoto(photo, photoSide);"));
        // The dot of the node is no longer on the photo: the camera is there; the dot stands before the words.
        assertFalse(screen.contains("photoDot"));
        assertTrue(body(screen, "void bindNetwork(final AirModel.NetworkState network)")
                           .contains("presence.setTextColor(AirUi.color(context, wordsColor(network)));"));
        assertEquals(R.color.kq_live, AirYouScreen.wordsColor(AirModel.NetworkState.DIRECT));
        assertEquals(R.color.kq_live, AirYouScreen.wordsColor(AirModel.NetworkState.RELAY));
        assertEquals(R.color.kq_ink_2, AirYouScreen.wordsColor(AirModel.NetworkState.CONNECTING));
        assertEquals(R.color.kq_ink_2, AirYouScreen.wordsColor(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.color.kq_ink_2, AirYouScreen.wordsColor(AirModel.NetworkState.OFFLINE));
        final String pill = body(screen, "private LinearLayout presencePill(final View dot, final TextView words)");
        assertFalse("on no ground", pill.contains("setBackground("));
        // Tester #232 (18.12.2026): the state in the tight group of the kit, as tall as the pencils' target (32).
        assertTrue("the group's height", pill.contains("pill.setMinimumHeight(res.getDimensionPixelSize("
                                                       + "R.dimen.air_you_edit_target));"));
        // The status line: no card, no quote; the pencil after it as after the name.
        assertFalse(screen.contains("statusCard") || screen.contains("QUOTE_"));
        assertTrue(build.contains("new HugRow(context, statusField, editGlyph(R.string.air_you_edit_status, "
                                  + "v -> editStatus()));"));
        assertTrue(build.contains("statusField.setTextColor(AirUi.color(context, R.color.kq_ink_2));"));
        assertTrue(body(screen, "private ImageView editGlyph(@StringRes final int said,")
                           .contains("glyph.setImageResource(R.drawable.kq_ic_pencil);"));
        assertTrue(build.contains(".icon(R.drawable.kq_ic_circle_dot);"));
    }

    /**
     * Tester #232 (18.12.2026; the kit's .id-edit, a 16 glyph): the pencil after the name and the status stands at its
     * target, the glyph inside it. Measured free it took its drawable's own 24 plus the padding, 40 high.
     */
    @Test
    public void the_pencil_stands_at_its_target_not_at_its_drawable_s_size()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setSize(24, 24);
        final ImageView glyph = new ImageView(context);
        glyph.setImageDrawable(drawable);
        glyph.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        glyph.setPadding(8, 8, 8, 8);
        glyph.setMinimumWidth(32);
        glyph.setMinimumHeight(32);
        final TextView field = new TextView(context);
        field.setText("Amina");
        final AirYouScreen.HugRow row = new AirYouScreen.HugRow(context, field, glyph);
        row.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertEquals(32, glyph.getMeasuredWidth());
        assertEquals(32, glyph.getMeasuredHeight());
        assertEquals(Math.max(32, field.getMeasuredHeight()), row.getMeasuredHeight());
    }

    @Test
    public void every_element_of_the_page_before_keeps_a_place()
    {
        final String screen = bare(code("AirYouScreen.java"));
        // The four tiles and what they do.
        assertTrue(screen.contains("new Tile(context, R.drawable.kq_ic_link, R.string.link_copy, Tile.Tone.PLAIN)"));
        assertTrue(screen.contains("new Tile(context, R.drawable.kq_ic_copy, R.string.air_you_copy, Tile.Tone.PLAIN)"));
        assertTrue(screen.contains("new Tile(context, R.drawable.kq_ic_refresh, R.string.link_reset, "
                                   + "Tile.Tone.DANGER)"));
        assertTrue(screen.contains("tiles[0].setOnClickListener(v -> actions.shareProfile());"));
        assertTrue(screen.contains("tiles[1].setOnClickListener(v -> actions.copyLink());"));
        assertTrue(screen.contains("tiles[2].setOnClickListener(v -> actions.copyId());"));
        assertTrue(screen.contains("tiles[3].setOnClickListener(v -> actions.resetLink());"));
        // The photo and its menu, the name and its error, the status, the parts of the ID, Password and PIN,
        // Log out with what it means, deleting the profile.
        for (final String kept : new String[]{"actions.changePhoto(hasPhoto);", "OwnNameField.watch(nameField,",
                                              "actions::commitName", "actions::commitStatus",
                                              "addPart(parts, R.string.air_you_part_key)",
                                              "addPart(parts, R.string.air_you_part_antispam)",
                                              "addPart(parts, R.string.air_you_part_check)",
                                              "R.string.air_you_security", "actions.openSecurity()",
                                              "actions.logOut()", "logoutMeaning(passwordSet, lockFormat)",
                                              "actions.deleteProfile()", "R.string.air_you_photo_hint"})
        {
            assertTrue(kept, screen.contains(kept));
        }
        // Change antispam is gone into Reset link (F2): no word of it is left in the app's code or strings.
        for (final String language : LANGUAGES)
        {
            assertFalse(language, BubbleTokens.read("src/main/res/" + language + "/strings_air.xml")
                                              .contains("air_you_antispam"));
        }
        assertFalse(screen.contains("changeAntispam"));
        assertFalse(bare(code("ProfileContentFragment.java")).contains("changeAntispam"));
        // KHANDAQ (task 20): the hidden legacy block gets no QR code of its own any more.
        final String fragment = bare(code("ProfileContentFragment.java"));
        assertFalse(fragment.contains("mytoxid_imageview"));
        assertFalse(fragment.contains("showQrModal"));
        assertFalse(BubbleTokens.read("src/main/res/layout/fragment_profile_content.xml").contains("mytoxid_imageview"));
    }

    /**
     * Redesign v2, the kit's profile: Details, its parts and Password and PIN on one plate, Log out and deleting the
     * profile on another at the bottom; each row with its glyph, Log out with what it means under its words, Delete in
     * the danger colour.
     */
    @Test
    public void details_and_leaving_are_the_kit_s_rows()
    {
        final String screen = bare(code("AirYouScreen.java"));
        final String build = body(screen, "AirYouScreen(final LinearLayout column, final Actions actions,");
        assertTrue(build.contains("AirScreenKit.addSection(column, null, null, "
                                  + "AirScreenKit.plateOf(context, detailsRow, parts, security));"));
        assertTrue(build.contains("R.string.air_you_security), true) .icon(R.drawable.kq_ic_key_round);"));
        assertTrue(build.contains("R.string.air_you_logout), true) .icon(R.drawable.kq_ic_log_out) "
                                  + ".detail(context.getString(logoutMeaning(passwordSet, lockFormat)));"));
        assertTrue(build.contains("R.string.air_you_delete), true) .icon(R.drawable.kq_ic_trash) .danger();"));
        assertTrue(build.indexOf("logout.setOnClickListener(v -> actions.logOut());")
                   < build.indexOf("delete.setOnClickListener(v -> actions.deleteProfile());"));
        assertFalse("no more plain buttons for them", build.contains("AirScreenKit.button("));
        final String row = body(screen, "private View detailsRow(final ImageView chevron)");
        assertTrue(row.contains("glyph.setImageResource(R.drawable.kq_ic_id_card);"));
        assertTrue(row.contains("chevron.setImageResource(R.drawable.kq_ic_chevron_down);"));
        assertTrue("it still opens and closes for TalkBack",
                   row.contains("ACTION_EXPAND") && row.contains("ACTION_COLLAPSE"));
    }

    /**
     * KHANDAQ (S2; docs/DESIGN-spaces.md 3.3): the second space has no Log out and no Delete profile, on the page and
     * in More: its lock leaves it, Lock beside your photo in Chats among the ways, and Delete this space in Settings >
     * Privacy > Lock erases it, as on iOS and the desktop. Password and PIN stays; there it opens the space's Lock
     * page.
     */
    @Test
    public void the_second_space_has_no_log_out_and_no_delete_profile()
    {
        final String build = body(bare(code("AirYouScreen.java")),
                                  "AirYouScreen(final LinearLayout column, final Actions actions,");
        final int leaving = build.indexOf("if (!Spaces.secondLive()) { "
                                          + "final AirSettingRow logout = new AirSettingRow(");
        assertTrue("Log out and Delete profile only in the main space", leaving >= 0);
        final String inside = body(build.substring(leaving), "if (!Spaces.secondLive())");
        assertTrue(inside.contains("logout.setOnClickListener(v -> actions.logOut());"));
        assertTrue(inside.contains("delete.setOnClickListener(v -> actions.deleteProfile());"));
        assertTrue("their plate too", inside.contains("AirScreenKit.addSection(column, null, null, leave);"));
        assertEquals(build.indexOf("actions.logOut()"), build.lastIndexOf("actions.logOut()"));
        assertEquals(build.indexOf("actions.deleteProfile()"), build.lastIndexOf("actions.deleteProfile()"));
        final String fragment = bare(code("ProfileContentFragment.java"));
        assertTrue("nor in More", body(fragment, "public void onCreateMenu(@NonNull final Menu menu,").contains(
                "if (!Spaces.secondLive()) { item(more, R.id.air_you_more_logout, R.string.air_you_logout, "
                + "youActions::logOut); }"));
        assertTrue(fragment.contains("startActivity(new Intent(requireContext(), Spaces.secondLive() "
                                     + "? AirLockSettingsActivity.class : ProfileDetailsActivity.class));"));
    }

    /**
     * Redesign v2, the kit's question cards: Reset link?, Log out? and Delete the profile from this device? stand under
     * their hero, centred, with the verb filled and Cancel as a link, the same words and verbs and the same work after
     * them. Only the new ways in (AirSheet.card, AirQuestion.confirm) draw the card, from My profile alone: every
     * other question and sheet is as it was, and the second space keeps its own question.
     */
    @Test
    public void the_profile_s_questions_are_the_kit_s_cards_with_the_same_words_and_answers()
    {
        final String fragment = bare(code("ProfileContentFragment.java"));
        final String logOut = body(fragment, "public void logOut()");
        final int leave = logOut.indexOf("AirQuestion.confirm(requireContext(), "
                                         + "AirScreenKit.heroDisc(requireContext(), R.drawable.kq_ic_log_out), "
                                         + "getString(R.string.air_you_logout_title), "
                                         + "getString(AirYouScreen.logoutMeaning(passwordSet, lockFormat)), "
                                         + "getString(R.string.air_you_logout), 0, false, () -> performLogout());");
        assertTrue(leave > logOut.indexOf("SpaceKeeper.close(requireActivity(), true);"));
        final String delete = body(fragment, "public void deleteProfile()");
        final int space = delete.indexOf("AirQuestion.ask(requireContext(), "
                                         + "getString(R.string.air_space_delete_question), "
                                         + "getString(R.string.air_space_delete_warning), "
                                         + "getString(R.string.air_space_delete_verb), true, () -> {");
        final int own = delete.indexOf("AirQuestion.confirm(requireContext(), hero, "
                                       + "getString(R.string.air_you_delete_title), "
                                       + "getString(R.string.air_you_delete_message_format, NameRules.isolate(name)), "
                                       + "getString(R.string.air_you_delete_action), R.drawable.kq_ic_trash, true, "
                                       + "() -> {");
        assertTrue(space > 0 && own > space);
        assertTrue(delete.indexOf("delete.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_DELETE);") < own);
        assertTrue(delete.indexOf("ProfileDetailsActivity.wipeProfile(activity);") > own);
        assertTrue(delete.contains("final View hero = screen != null ? screen.photoHero(name) "
                                   + ": AirScreenKit.heroDisc(requireContext(), R.drawable.kq_ic_trash);"));
        final String hero = body(bare(code("AirYouScreen.java")), "View photoHero(final String name)");
        assertTrue(hero.contains("hero.bind(AirTileView.Kind.ME, name, 0);"));
        assertTrue(hero.contains("ProfileTabAvatarHelper.loadOwnPhotoInto(hero.photoView(), context, shownPhoto);"));
        assertTrue(hero.contains("View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS"));

        // The card is My profile's alone: three questions, nothing else asks through it.
        int cards = 0;
        for (final File file : sourceFiles())
        {
            final String text = code(file.getName());
            final int found = text.split("AirQuestion\\.confirm\\(", -1).length - 1;
            if (file.getName().equals("ProfileContentFragment.java"))
            {
                cards += found;
            }
            else if (file.getName().equals("AirBatteryQuestion.java"))
            {
                // QA 18.12.2026: the battery question is the kit's card too, once (both ways reach it).
                assertEquals(file.getName(), 1, found);
            }
            else if (file.getName().equals("AirChatPanel.java"))
            {
                // C08: Block, asked from a contact's dossier (AirBlockCardTest); since registry C08 (19.12.2026) also
                // Remove contact and Clear history (ContactQuestionsKitTest).
                assertEquals(file.getName(), 3, found);
            }
            else
            {
                assertEquals(file.getName(), 0, found);
                if (file.getName().equals("LockEraseQuestion.java"))
                {
                    // Redesign v2, C01 (as iOS): Erase everything is the kit's card too, with its own verb that waits
                    // for the hold (IosParityGlyphsTest).
                    assertEquals(file.getName(), 2, text.split("AirSheet\\.card\\(", -1).length);
                }
                else if (file.getName().equals("AirGroupPasswordPrompt.java"))
                {
                    // Registry C08 (19.12.2026): the group's password is asked on the kit's card with its field
                    // (ContactQuestionsKitTest, GroupPasswordSheetTest).
                    assertEquals(file.getName(), 2, text.split("AirSheet\\.card\\(", -1).length);
                }
                else if (!file.getName().equals("AirQuestion.java"))
                {
                    assertFalse(file.getName(), text.contains("AirSheet.card("));
                }
            }
        }
        assertEquals(3, cards);
        // Every other question is the sheet it was: its heading, its words, its verb and Cancel.
        final String question = bare(code("AirQuestion.java"));
        assertTrue(body(question, "static BottomSheetDialog ask(")
                           .contains("final AirSheet sheet = AirSheet.create(context, question, consequence);"));
        assertTrue(body(question, "static BottomSheetDialog ask(")
                           .contains("sheet.verbThen(verb, danger, onVerb); sheet.cancel(null);"));
        assertTrue(body(question, "static BottomSheetDialog confirm(")
                           .contains("sheet.fillVerbThen(verb, glyph, danger, onVerb); sheet.cancelLink();"));
        final String sheet = bare(code("AirSheet.java"));
        assertTrue(body(sheet, "static AirSheet create(")
                           .contains("return new AirSheet(activity, null, title, words);"));
        final String built = body(sheet, "private AirSheet(final Activity activity, @Nullable final View hero,");
        assertTrue(built.contains("if (hero == null) { titleView = AirScreenKit.text(context, "
                                  + "R.style.TextAppearance_KQ_Heading, R.color.kq_ink);"));
        // Centred words only under a hero: the other sheets keep theirs at the start.
        assertTrue(body(sheet, "TextView words(")
                           .contains("if (centred) { view.setGravity(Gravity.CENTER_HORIZONTAL);"));
        assertTrue(built.contains("centred = hero != null;"));
    }

    /** The app's Java sources, from the module directory (Gradle) or the project root (an IDE). */
    private static File[] sourceFiles()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File folder = new File(root + JAVA);
            if (folder.isDirectory())
            {
                final File[] files = folder.listFiles((dir, name) -> name.endsWith(".java"));
                assertTrue(files != null && files.length > 0);
                return files;
            }
        }
        throw new AssertionError("no sources at " + JAVA);
    }

    @Test
    public void reset_link_asks_first_and_names_the_old_id()
    {
        final String fragment = bare(code("ProfileContentFragment.java"));
        final String reset = body(fragment, "public void resetLink()");
        assertTrue(reset.contains("askNewAntispam(R.string.link_reset_title, R.string.link_reset_message, "
                                  + "R.string.link_reset_action, R.string.link_reset_done);"));
        // Asked from below (redesign v2: the kit's card under the link tile's refresh), the verb in the danger colour,
        // nothing changed before it.
        final String ask = body(fragment, "private void askNewAntispam(");
        final int asked = ask.indexOf("AirQuestion.confirm(requireContext(), AirScreenKit.heroDisc(requireContext(), "
                                      + "R.drawable.kq_ic_refresh), getString(title), getString(message), "
                                      + "getString(verb), 0, true, () -> {");
        assertTrue(asked >= 0 && asked < ask.indexOf("set_new_random_nospam_value();"));
        // F2: the question says what stops working, the old ID too, in the four languages.
        final String[] words = {"old ID", "прежний ID", "معرّفك القديم", "旧 ID"};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertTrue(LANGUAGES[i], string(LANGUAGES[i], "strings_links.xml", "link_reset_message").contains(words[i]));
        }
    }

    @Test
    public void before_the_id_the_actions_wait()
    {
        final String screen = bare(code("AirYouScreen.java"));
        final String ready = body(screen, "private void bindReady(final boolean ready)");
        assertTrue(ready.contains("for (final Tile tile : tiles) { tile.setEnabled(ready); }"));
        assertTrue(ready.contains("qrCard.setEnabled(ready);"));
        assertTrue(ready.contains("qrCard.hint.setText(ready ? R.string.air_you_qr_scan : R.string.myid_not_ready);"));
        final String bind = body(screen, "void bindId(@Nullable final String toxId)");
        assertTrue(bind.contains("bindReady(false);"));
        assertTrue(bind.contains("bindReady(true);"));
        assertTrue(body(screen, "AirYouScreen(final LinearLayout column, final Actions actions,")
                           .contains("bindReady(false);"));
    }

    @Test
    public void more_holds_five_working_items_on_this_tab_only()
    {
        final String fragment = bare(code("ProfileContentFragment.java"));
        final String create = body(fragment, "public void onCreateMenu(@NonNull final Menu menu,");
        assertTrue(create.contains("if (!youTabShown() || you == null) { return; }"));
        assertTrue(create.contains("more.getItem().setIcon(R.drawable.kq_ic_more);"));
        final String[] items = {"item(more, R.id.air_you_more_edit_name, R.string.air_you_edit_name, () -> you.editName());",
                                "item(more, R.id.air_you_more_edit_status, R.string.air_you_edit_status, () -> you.editStatus());",
                                "item(more, R.id.air_you_more_change_photo, R.string.air_you_change_photo, () -> youActions.changePhoto(you.hasPhoto()));",
                                "item(more, R.id.air_you_more_show_qr, R.string.profile_show_qr, () -> {",
                                "item(more, R.id.air_you_more_logout, R.string.air_you_logout, youActions::logOut);"};
        int last = -1;
        for (final String item : items)
        {
            final int at = create.indexOf(item);
            assertTrue(item, at > last);
            last = at;
        }
        // Each item answers its own tap: MainActivity's onOptionsItemSelected takes every item it is given.
        assertTrue(fragment.contains("more.add(Menu.NONE, id, Menu.NONE, title).setOnMenuItemClickListener(item -> {"));
        assertTrue(body(fragment, "public void onPrepareMenu(@NonNull final Menu menu)")
                           .contains("showQr.setEnabled(you != null && you.idReady());"));
        assertTrue(fragment.contains("requireActivity().addMenuProvider(youMenu, getViewLifecycleOwner(), "
                                     + "Lifecycle.State.RESUMED);"));
        assertTrue(bare(code("ProfileTabFragment.java")).contains("((ProfileContentFragment) f).onYouTabShown(!hidden);"));
    }

    @Test
    public void the_state_is_the_one_of_the_network_screen_and_opens_it()
    {
        assertEquals(R.color.kq_live, AirYouScreen.dotColor(AirModel.NetworkState.DIRECT));
        assertEquals(R.color.kq_live, AirYouScreen.dotColor(AirModel.NetworkState.RELAY));
        assertEquals(R.color.kq_ink_3, AirYouScreen.dotColor(AirModel.NetworkState.CONNECTING));
        assertEquals(R.color.kq_ink_3, AirYouScreen.dotColor(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.color.kq_danger, AirYouScreen.dotColor(AirModel.NetworkState.OFFLINE));
        final String screen = bare(code("AirYouScreen.java"));
        final String bind = body(screen, "void bindNetwork(final AirModel.NetworkState network)");
        assertTrue(bind.contains("presence.setText(presenceOf(network));"));
        assertTrue(bind.contains("connectionPart.setText(AirNetworkActivity.linkOf(network));"));
        assertTrue(screen.contains("pill.setOnClickListener(v -> actions.openNetwork());"));
        final String fragment = bare(code("ProfileContentFragment.java"));
        assertTrue(body(fragment, "public void openNetwork()").contains("AirNetworkActivity.open(requireContext());"));
        assertTrue(fragment.contains("you.bindNetwork(AirNetworkActivity.stateNow());"));
        // The card opens the code full screen.
        assertTrue(body(fragment, "public void showQr(final String link, @Nullable final String name)")
                           .contains("AirQrFullScreen.showOwn(activity, link, name, id);"));
    }

    /**
     * KHANDAQ (task 20, follow-up): the pill says only online, connecting (a restricted network too) or offline; how
     * the node is linked is the Connection part of Details, first, in the words of the Network screen's Link row.
     */
    @Test
    public void the_pill_says_online_connecting_or_offline_and_details_say_the_link()
    {
        assertEquals(R.string.air_you_presence_online, AirYouScreen.presenceOf(AirModel.NetworkState.DIRECT));
        assertEquals(R.string.air_you_presence_online, AirYouScreen.presenceOf(AirModel.NetworkState.RELAY));
        assertEquals(R.string.air_network_title_connecting, AirYouScreen.presenceOf(AirModel.NetworkState.CONNECTING));
        assertEquals(R.string.air_network_title_connecting, AirYouScreen.presenceOf(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.string.air_you_presence_offline, AirYouScreen.presenceOf(AirModel.NetworkState.OFFLINE));
        assertEquals(R.string.air_network_link_direct, AirNetworkActivity.linkOf(AirModel.NetworkState.DIRECT));
        assertEquals(R.string.air_network_link_relay, AirNetworkActivity.linkOf(AirModel.NetworkState.RELAY));
        assertEquals(R.string.air_network_link_none, AirNetworkActivity.linkOf(AirModel.NetworkState.CONNECTING));
        assertEquals(R.string.air_network_link_none, AirNetworkActivity.linkOf(AirModel.NetworkState.RESTRICTED));
        assertEquals(R.string.air_network_link_none, AirNetworkActivity.linkOf(AirModel.NetworkState.OFFLINE));
        // The Network screen reads its Link row from the same place.
        assertTrue(bare(code("AirNetworkActivity.java")).contains("final int linkRes = linkOf(next);"));
        // Connection comes first in Details, before the parts of the ID.
        final String screen = bare(code("AirYouScreen.java"));
        final int connection = screen.indexOf("connectionPart = addConnectionPart(parts);");
        final int key = screen.indexOf("keyPart = addPart(parts, R.string.air_you_part_key);");
        assertTrue(connection > 0 && connection < key);
        for (final String language : LANGUAGES)
        {
            for (final String name : new String[]{"air_you_presence_online", "air_you_presence_offline",
                                                  "air_you_connection"})
            {
                assertFalse(language + " " + name, string(language, "strings_air.xml", name).isEmpty());
            }
            // Short words: the pill no longer says how the node is linked.
            assertFalse(language, string(language, "strings_air.xml", "air_you_presence_online")
                    .equals(string(language, "strings_air.xml", "air_network_title_direct")));
        }
    }

    /** KHANDAQ (task 20, F2): the antispam changes only after Reset link's question; no button changes it at a tap. */
    @Test
    public void the_antispam_changes_only_after_the_question()
    {
        assertFalse(BubbleTokens.read("src/main/res/layout/fragment_profile_content.xml").contains("new_nospam_button"));
        final String fragment = bare(code("ProfileContentFragment.java"));
        final String call = "set_new_random_nospam_value();";
        assertEquals(fragment.indexOf(call), fragment.lastIndexOf(call));
        assertTrue(body(fragment, "private void askNewAntispam(").contains(call));
    }

    @Test
    public void the_page_is_my_profile_in_four_languages()
    {
        assertTrue(bare(code("MainActivity.java")).contains("tabTitleRes = R.string.air_you_page_title;"));
        final String[][] words = {
                {"My profile", "My QR code", "Scan to add me", "Share profile"},
                {"Мой профиль", "Мой QR-код", "Отсканируйте, чтобы добавить меня", "Поделиться профилем"},
                {"ملفي الشخصي", "رمز QR الخاص بي", "امسح الرمز لإضافتي", "مشاركة الملف الشخصي"},
                {"我的资料", "我的二维码", "扫码添加我", "分享个人资料"}};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(words[i][0], string(LANGUAGES[i], "strings_air.xml", "air_you_page_title"));
            assertEquals(words[i][1], string(LANGUAGES[i], "strings_air.xml", "air_you_qr_title"));
            assertEquals(words[i][2], string(LANGUAGES[i], "strings_air.xml", "air_you_qr_scan"));
            assertEquals(words[i][3], string(LANGUAGES[i], "strings_links.xml", "link_share_profile"));
            for (final String key : new String[]{"air_you_qr_opens", "air_you_more", "air_you_edit_name",
                                                 "air_you_edit_status", "air_you_change_photo", "air_you_qr_close"})
            {
                assertFalse(LANGUAGES[i] + " " + key, string(LANGUAGES[i], "strings_air.xml", key).isEmpty());
            }
        }
    }

    // ---- helpers ----

    /** A part of the page of a fixed height, as wide as it is given. */
    private static class Block extends View
    {
        private final int height;

        Block(final Context context, final int height)
        {
            super(context);
            this.height = height;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height);
        }
    }

    /** A card of a fixed height and upright width that keeps whether it was asked to stand upright. */
    private static final class Card extends Block implements AirYouScreen.UprightCard
    {
        private final int uprightWidth;
        boolean upright;

        Card(final Context context, final int height, final int uprightWidth)
        {
            super(context, height);
            this.uprightWidth = uprightWidth;
        }

        @Override
        public int uprightWidth()
        {
            return uprightWidth;
        }

        @Override
        public void setUpright(final boolean upright)
        {
            this.upright = upright;
        }
    }

    /** The view measured at {@code width} and laid out at the size it asks for. */
    private static void lay(final View view, final int width)
    {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    /** A context whose dimensions and colours are the tokens at {@code density}, light or dark. */
    private static Context tokens(final float density, final boolean dark)
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final DisplayMetrics metrics = new DisplayMetrics();
        metrics.setTo(real.getDisplayMetrics());
        metrics.density = density;
        metrics.scaledDensity = density;
        metrics.densityDpi = Math.round(160 * density);
        final Configuration configuration = new Configuration(real.getConfiguration());
        configuration.densityDpi = metrics.densityDpi;
        final Resources resources = new Resources(real.getAssets(), metrics, configuration)
        {
            @Override
            public float getDimension(final int id)
            {
                final String name = BubbleTokens.name(R.dimen.class, id);
                return name == null ? super.getDimension(id) : BubbleTokens.dimension(name) * density;
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                final String name = BubbleTokens.name(R.dimen.class, id);
                return name == null ? super.getDimensionPixelSize(id) : Math.round(getDimension(id));
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                final String name = BubbleTokens.colorName(id);
                return name == null ? super.getColor(id, theme) : BubbleTokens.color(name, dark);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    /** The view laid out at the size it asks for, drawn on {@code ground}. */
    private static Bitmap draw(final View view, final int ground)
    {
        view.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
        final Bitmap bitmap = Bitmap.createBitmap(view.getMeasuredWidth(), view.getMeasuredHeight(),
                                                  Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(ground);
        view.draw(canvas);
        return bitmap;
    }

    private static Result decode(final Bitmap picture) throws Exception
    {
        final int[] pixels = new int[picture.getWidth() * picture.getHeight()];
        picture.getPixels(pixels, 0, picture.getWidth(), 0, 0, picture.getWidth(), picture.getHeight());
        final BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(picture.getWidth(), picture.getHeight(), pixels)));
        final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        return new QRCodeReader().decode(bitmap, hints);
    }

    private static boolean isDark(final int pixel)
    {
        final int r = (pixel >> 16) & 0xFF;
        final int g = (pixel >> 8) & 0xFF;
        final int b = pixel & 0xFF;
        return r + g + b < 3 * 128;
    }

    /** {left, top, right, bottom} of the dark pixels inside the white card, or null when there are none. */
    private static int[] darkBounds(final Bitmap picture)
    {
        int left = Integer.MAX_VALUE;
        int top = Integer.MAX_VALUE;
        int right = -1;
        int bottom = -1;
        // The corners of the card show the ground, dark in the dark theme: only its inside counts.
        final int inset = Math.max(1, picture.getWidth() / 16);
        for (int y = inset; y < picture.getHeight() - inset; y++)
        {
            for (int x = inset; x < picture.getWidth() - inset; x++)
            {
                if (isDark(picture.getPixel(x, y)))
                {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                }
            }
        }
        return right < 0 ? null : new int[]{left, top, right, bottom};
    }

    /** Every module one colour inside, so the modules are whole pixels and none blurs into the next. */
    private static void assertEveryModuleWhole(final String where, final Bitmap picture, final int[] bounds,
                                               final int modules, final int pitch)
    {
        for (int my = 0; my < modules; my++)
        {
            for (int mx = 0; mx < modules; mx++)
            {
                final boolean first = isDark(picture.getPixel(bounds[0] + mx * pitch, bounds[1] + my * pitch));
                for (int y = 0; y < pitch; y++)
                {
                    for (int x = 0; x < pitch; x++)
                    {
                        final boolean dark = isDark(picture.getPixel(bounds[0] + mx * pitch + x,
                                                                     bounds[1] + my * pitch + y));
                        if (dark != first)
                        {
                            throw new AssertionError(where + ": module " + mx + "," + my + " is not whole");
                        }
                    }
                }
            }
        }
    }

    private static String string(final String language, final String file, final String key)
    {
        final Matcher matcher = Pattern.compile("<string name=\"" + key + "\">([^<]*)</string>")
                                       .matcher(BubbleTokens.read("src/main/res/" + language + "/" + file));
        assertTrue(language + " " + key, matcher.find());
        return matcher.group(1).replace("\\'", "'");
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read(JAVA + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", " ").trim();
    }

    /** The body of the first method whose head starts with {@code head}, braces balanced. */
    private static String body(final String text, final String head)
    {
        final int start = text.indexOf(head);
        assertTrue(head, start >= 0);
        final int open = text.indexOf('{', start + head.length());
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}' && --depth == 0)
            {
                return text.substring(open + 1, i);
            }
        }
        throw new AssertionError("unbalanced: " + head);
    }

    private static String repeat(final String text, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(text);
        }
        return out.toString();
    }
}
