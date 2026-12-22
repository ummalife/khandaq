package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2): the parts of the kit's pages in AirScreenKit (the accent, danger, link and soft buttons, the
 * card, the hero tile, the ID card, a row's leading glyph). Unit tests run without the app's resources, so the
 * drawables, styles and wiring are checked in the source: colours come from roles only (a theme's seed and the dark
 * side follow), every button keeps a 48dp target, and the pictures stay out of TalkBack's way.
 */
public class AirPageKitTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static final String[] DRAWABLES = {"air_bg_button_accent", "air_bg_button_danger", "air_bg_button_soft",
                                               "air_bg_button_soft_on_card", "air_bg_page_card", "air_bg_page_field",
                                               "air_bg_accent_round"};

    @Test
    public void the_new_grounds_take_their_colours_from_roles_only()
    {
        final Pattern literal = Pattern.compile("android:color=\"#");
        for (String name : DRAWABLES)
        {
            final String xml = BubbleTokens.read(RES + "drawable/" + name + ".xml");
            assertFalse(name + " has a colour literal", literal.matcher(xml).find());
            assertTrue(name + " draws from theme roles", xml.contains("?attr/kq"));
        }
        final String glyph = BubbleTokens.read(JAVA + "AirGlyphButton.java");
        assertTrue("the words are quiet while the button waits",
                   glyph.contains("new int[]{AirUi.color(context, R.color.kq_ink_3), AirUi.color(context, role)}"));
    }

    @Test
    public void the_main_action_is_accent_under_on_accent_and_the_verb_of_harm_is_danger_fill()
    {
        final String accent = BubbleTokens.read(RES + "drawable/air_bg_button_accent.xml");
        assertTrue(accent.contains("?attr/kqAccent"));
        assertTrue("a pill of the Android button radius", accent.contains("@dimen/kq_radius_button_android"));
        assertTrue("the focus ring under a keyboard", accent.contains("?attr/kqFocus"));
        assertTrue(BubbleTokens.read(RES + "drawable/air_bg_button_danger.xml").contains("?attr/kqDangerFill"));
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        assertTrue(kit.contains("R.style.Widget_KQ_Air_Button_Accent, R.color.kq_on_accent"));
        assertTrue(kit.contains("R.style.Widget_KQ_Air_Button_Danger, R.color.kq_fixed_white"));
        assertTrue(kit.contains("new AirGlyphButton(context, R.style.Widget_KQ_Air_Button_Link,"));
        assertTrue("a link's words are the action colour", kit.contains("R.color.kq_accent);"));
        assertTrue("cards and soft buttons take the form radius of Android",
                   BubbleTokens.read(RES + "drawable/air_bg_page_card.xml").contains("@dimen/kq_radius_field_android"));
    }

    /**
     * The heading over a card is the kit's h3.id-title (600 in the ink, over the cards of Settings, Password and PIN,
     * New contact and Edit profile), the type use section-head: heading 600, on every Air screen at once.
     */
    @Test
    public void a_section_heading_is_the_kit_s_title_over_a_card()
    {
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        final int at = kit.indexOf("static TextView heading(final Context context, final CharSequence title)");
        assertTrue(at > 0);
        final String heading = kit.substring(at, kit.indexOf("return view;", at));
        assertTrue(heading.contains("text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);"));
        assertTrue("TalkBack hears a heading", heading.contains("ViewCompat.setAccessibilityHeading(view, true);"));
        assertTrue("addSection puts it over the parts",
                   kit.contains("section.addView(heading(context, title), matchWidth());"));
        assertTrue(BubbleTokens.read("../../../design/DESIGN.md").contains(
                "| `section-head` | `heading` 600 | interface |"));
    }

    @Test
    public void a_photo_button_is_veiled_in_the_photo_s_own_corners()
    {
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        final int start = kit.indexOf("static void veilPhoto(final AirTileView photo, final int side)");
        final String veil = kit.substring(start, kit.indexOf("\n    }\n", start));
        assertTrue("the corners of the tile", veil.contains(
                "final float radius = side * ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);"));
        assertTrue(veil.contains("pressed.setColor(AirUi.color(photo.getContext(), R.color.kq_scrim));"));
        assertTrue(veil.contains("AirUi.color(photo.getContext(), R.color.kq_focus));"));
        assertTrue(veil.contains("veil.addState(new int[]{android.R.attr.state_pressed}, pressed);"));
        assertTrue(veil.contains("veil.addState(new int[]{android.R.attr.state_focused}, focused);"));
        assertTrue("the button's state reaches the photo",
                   veil.contains("photo.setDuplicateParentStateEnabled(true);"));
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains("AirScreenKit.veilPhoto(photoTile, photoSide);"));
        assertFalse("no square veil over the round photo", first.contains("photoButton.setForeground("));
    }

    @Test
    public void every_page_button_keeps_a_48dp_target_and_grows_rather_than_cuts()
    {
        final String dimens = BubbleTokens.read(RES + "values/air_dimens.xml");
        final String tokens = BubbleTokens.read(RES + "values/kq_dimens.xml");
        assertTrue(dp(tokens, "kq_size_page_button") >= 48);
        assertTrue(dp(tokens, "kq_size_page_field") >= 48);
        assertFalse("the hand-made sizes went for the tokens", dimens.contains("air_page_button")
                                                               || dimens.contains("air_page_field"));
        assertTrue(dp(tokens, "kq_size_hero_tile") >= 48);
        assertFalse("the hero tile is the token's", dimens.contains("air_hero_tile"));
        final String styles = BubbleTokens.read(RES + "values/air_styles.xml");
        assertTrue("the link button is a Widget.KQ.Air.Button, 48dp at least",
                   styles.contains("<style name=\"Widget.KQ.Air.Button.Link\">"));
        assertTrue(styles.contains("<style name=\"Widget.KQ.Air.Button.Accent\">"));
        assertTrue(styles.contains("<style name=\"Widget.KQ.Air.ButtonSoft\" parent=\"Widget.KQ.Air.ButtonRow\">"));
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        assertTrue("the accent and danger buttons stand 50dp at least", kit.contains(
                "button.setMinHeight(context.getResources().getDimensionPixelSize(R.dimen.kq_size_page_button));"));
        assertTrue(BubbleTokens.read(JAVA + "AirStepKit.java").contains(
                "setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_page_field));"));
        assertTrue("a soft button's words take two lines rather than an ellipsis",
                   kit.contains("text.setEllipsize(null);\n        text.setMaxLines(2);"));
    }

    /**
     * The kit's .id-row, a settings row and an answer of a choice alike (the token settings-row, 48; row-block 10 and
     * row-inline 14), so a page has no rows of 56 among rows of 48; the whole row stays a target of 48 at least.
     */
    @Test
    public void a_settings_row_and_a_choice_are_the_kits_row_of_48()
    {
        final String tokens = BubbleTokens.read(RES + "values/kq_dimens.xml");
        assertTrue(dp(tokens, "kq_size_settings_row") >= 48);
        assertTrue(dp(tokens, "kq_spacing_row_block") == 10);
        assertTrue(dp(tokens, "kq_spacing_row_inline") == 14);
        final String row = BubbleTokens.read(JAVA + "AirSettingRow.java");
        assertTrue(row.contains("setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_settings_row));"));
        assertTrue(row.contains("final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);"));
        assertTrue(row.contains("final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);"));
        assertFalse(row.contains("kq_size_target_android"));
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        final String choice = kit.substring(kit.indexOf("static LinearLayout choiceRow("),
                                            kit.indexOf("static void applyChoice("));
        assertTrue(choice.contains("final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);"));
        assertTrue(choice.contains("row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_settings_row));"));
        assertTrue(choice.contains("context.getResources().getDimensionPixelSize(R.dimen.kq_spacing_row_inline));"));
    }

    /**
     * KHANDAQ (redesign v2, C11): an answer of a choice set inline, as the kit's check rows: the check at the trailing
     * side in the action colour, kept in its place while hidden; the answer's title strong in the action colour; a
     * radio button, checked or not, for TalkBack; no chevron and no value.
     */
    @Test
    public void a_choice_inline_is_the_kits_check_row()
    {
        final String row = BubbleTokens.read(JAVA + "AirSettingRow.java");
        final String choice = row.substring(row.indexOf("AirSettingRow asChoice()"),
                                            row.indexOf("SwitchCompat withSwitch("));
        assertTrue(choice.contains("chevron.setVisibility(GONE);"));
        assertTrue(choice.contains("check.setImageResource(R.drawable.kq_ic_check);"));
        assertTrue(choice.contains("R.color.kq_accent)));"));
        assertTrue(choice.contains("check.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        assertTrue(choice.contains("info.setClassName(RadioButton.class.getName());"));
        assertTrue(choice.contains("info.setChecked(host.isSelected());"));
        assertTrue(choice.contains("check.setVisibility(chosen ? VISIBLE : INVISIBLE);"));
        assertTrue(choice.contains("chosen ? R.style.TextAppearance_KQ_Air_BodyStrong"));
        assertTrue(choice.contains("chosen ? R.color.kq_accent : R.color.kq_ink"));
    }

    /**
     * KHANDAQ (redesign v2, C11): the action of a header as a glyph (the kit's reset of Appearance): at the end of the
     * bar, a target of 48, its words said by TalkBack and shown on a long press, one per bar; none unless a screen
     * asks.
     * The header of the Settings tab takes it too, for the open section, and drops it everywhere else.
     */
    @Test
    public void a_header_action_is_a_glyph_at_the_end_of_the_bar()
    {
        final String kit = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirScreenKit.java"));
        // One in the place of the one before (putBarIcon), or one more beside them (addBarIcon, W4).
        assertTrue(kit.contains("dropBarIcon(toolbar);returnaddBarIcon(toolbar,action,R.id.air_bar_action);"));
        assertTrue(kit.contains("finalContextcontext=toolbar.getContext();"
                                + "finalImageButtonbutton=newImageButton(context,null,0,"
                                + "R.style.Widget_KQ_Air_IconButton);button.setId(id);"));
        assertTrue(kit.contains("button.setContentDescription(label);TooltipCompat.setTooltipText(button,label);"));
        assertTrue(kit.contains("toolbar.addView(button,newToolbar.LayoutParams(target,target,"
                                + "Gravity.END|Gravity.CENTER_VERTICAL));"));
        assertTrue(kit.contains("finalinttarget=context.getResources().getDimensionPixelSize("
                                + "R.dimen.kq_size_target_android);"));
        final String screen = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirScreenActivity.java"));
        assertTrue(screen.contains("protectedImageButtonbarIcon(@DrawableResfinalintglyph,"
                                   + "@StringResfinalintlabel,finalRunnableonTap)"));
        final String main = ChatPinsTest.bare(BubbleTokens.read(JAVA + "MainActivity.java"));
        assertTrue(main.contains("finalAirScreenKit.BarActionaction=tabId==R.id.bottom_nav_settings&&"
                                 + "settingsFragment!=null?settingsFragment.barAction():null;"));
        assertTrue(main.contains("showTabBar(tabId);showMainBarAction(tabId);"));
        assertTrue(main.contains("updateMainBackCallback();showMainBarAction(currentMainTab);"));
        final String settings = ChatPinsTest.bare(BubbleTokens.read(JAVA + "SettingsTabFragment.java"));
        assertTrue(settings.contains("if(shownSection==SettingsSection.APPEARANCE){"
                                     + "returnnewAirScreenKit.BarAction("
                                     + "R.drawable.kq_ic_rotate_ccw,R.string.air_settings_restore_appearance,"));
        assertTrue("it asks first, as the row", settings.contains("askRestoreAppearance(context);"));
    }

    /**
     * KHANDAQ (redesign v2, X1 of the shots of W1): every switch of the app is the kit's switch of the Android phone,
     * from the tokens switch-android-*: an accent track when on, the second ink when off, the knob in the surface
     * colour, round in the track's height; no theme tint over it.
     */
    @Test
    public void every_switch_is_the_kits_android_switch()
    {
        final String track = BubbleTokens.read(RES + "drawable/air_switch_track_kit.xml");
        assertFalse("no legacy colour in its XML", track.contains("@color/"));
        assertTrue(track.contains("android:width=\"@dimen/kq_size_switch_android_width\""));
        assertTrue(track.contains("android:height=\"@dimen/kq_size_switch_android_height\""));
        final String knob = BubbleTokens.read(RES + "drawable/air_switch_knob_kit.xml");
        assertTrue(knob.contains("android:shape=\"oval\""));
        assertFalse(knob.contains("@color/"));
        assertTrue(knob.contains("android:width=\"@dimen/kq_size_switch_android_knob\""));
        final String on = BubbleTokens.read(RES + "color/air_switch_track.xml");
        assertTrue(on.contains("<item android:color=\"?attr/kqAccent\" android:state_checked=\"true\" />"));
        assertTrue(on.contains("<item android:color=\"?attr/kqInk2\" />"));
        assertTrue(BubbleTokens.read(RES + "color/air_switch_thumb.xml").contains(
                "<item android:color=\"?attr/kqSurface\" />"));
        final String row = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirSettingRow.java"));
        assertTrue(row.contains("finalSwitchCompatview=newSwitchCompat(getContext());finalResourcesres=getResources();"
                                + "kitSwitch(view);"));
        assertTrue(row.contains("view.setThumbDrawable(newInsetDrawable(AppCompatResources.getDrawable(context,"
                                + "R.drawable.air_switch_knob_kit),inset,above,inset,below));"));
        assertTrue(row.contains("view.setTrackTintList(res.getColorStateList(R.color.air_switch_track,"
                                + "context.getTheme()));"));
        assertTrue(row.contains("view.setThumbTintList(res.getColorStateList(R.color.air_switch_thumb,"
                                + "context.getTheme()));"));
        assertEquals("one place makes switches", 1, row.split("newSwitchCompat\\(", -1).length - 1);
    }

    @Test
    public void the_pictures_stay_out_of_talkbacks_way()
    {
        final String kit = BubbleTokens.read(JAVA + "AirScreenKit.java");
        assertTrue("the hero tile is a picture only", kit.contains(
                "tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);"));
        assertTrue("the ID card reads as one, title then the groups", kit.contains(
                "card.setContentDescription(title + SpokenJoin.of(context).label"
                + " + AirConversationModel.keyLines(id, 0));"));
        assertTrue("the digits run left to right in every language",
                   kit.contains("digits.setTextDirection(View.TEXT_DIRECTION_LTR);"));
        assertTrue("a field's label names it for TalkBack", kit.contains("view.setLabelFor(field.getId());"));
        final String row = BubbleTokens.read(JAVA + "AirSettingRow.java");
        assertTrue("a row's leading glyph is decoration",
                   row.contains("lead.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        assertTrue("a danger row's glyph is the danger colour",
                   row.contains("dangerous ? R.color.kq_danger : R.color.kq_accent"));
        final String glyph = BubbleTokens.read(JAVA + "AirGlyphButton.java");
        assertTrue("the glyph has the words' colour in every state",
                   glyph.contains("DrawableCompat.setTintList(glyph, getTextColors());"));
        assertTrue("the glyph stands before the words in either direction",
                   glyph.contains("getLayoutDirection() == LAYOUT_DIRECTION_RTL"));
    }

    /**
     * KHANDAQ (20.12.2026, C03 Select): a chosen chat (the list, the forward picker) is marked as iOS marks a choice
     * and design/DESIGN.md names it: switch-on under a white check, the ring in line-strong while not chosen. Accent
     * under on-accent was light blue under navy in the dark theme.
     */
    @Test
    public void a_chosen_chat_is_marked_in_the_action_colour()
    {
        final String ui = BubbleTokens.read(JAVA + "AirUi.java");
        final String method = method(ui, "static void drawRoundCheck(")
                              + method(ui, "static GradientDrawable roundCheckGround(")
                              + method(ui, "static ColorStateList roundCheckInk(");
        assertTrue(method.contains("round.setColor(color(context, R.color.kq_switch_on));"));
        assertTrue(method.contains("ColorStateList.valueOf(color(context, R.color.kq_fixed_white))"));
        assertFalse("not accent, which is light blue in the dark theme", method.contains("R.color.kq_accent"));
        assertFalse("no ink fill is left", method.contains("R.color.kq_ink)") || method.contains("kq_on_ink"));
        assertTrue("the ring while not chosen stays", method.contains("R.color.kq_line_strong"));
        assertTrue(method.contains("check.setBackground(roundCheckGround(context, marked));"));
        assertTrue(method.contains("ImageViewCompat.setImageTintList(check, roundCheckInk(context));"));
        // The list's Select (CNT-07) and the forward picker draw it, so both take it; a message in a conversation's
        // Select draws the same ground and check itself (SelectRoundMarkTest).
        assertTrue(BubbleTokens.read(JAVA + "AirAdapter.java")
                               .contains("AirUi.drawRoundCheck(context, check, chosen);"));
        assertTrue(BubbleTokens.read(JAVA + "AirForwardPicker.java")
                              .contains("AirUi.drawRoundCheck(context, holder.check, marked);"));
        final String row = BubbleTokens.read(JAVA + "AirBubbleRow.java");
        assertTrue(row.contains("AirUi.roundCheckGround(getContext(), true)"));
        assertTrue(row.contains("AirUi.roundCheckGround(getContext(), false)"));
        assertTrue(row.contains("DrawableCompat.setTintList(tick, AirUi.roundCheckInk(getContext()));"));
        assertFalse("no ink check is left in the row", row.contains("R.color.kq_ink"));
        // In the dark theme switch-on is not accent: the light blue under navy is gone from both.
        assertFalse(BubbleTokens.color("kq_switch_on", true) == BubbleTokens.color("kq_accent", true));
        assertTrue(CropBarInkTest.contrast(BubbleTokens.color("kq_fixed_white", true) & 0xFFFFFF,
                                           BubbleTokens.color("kq_switch_on", true) & 0xFFFFFF) >= 4.5);
    }

    /** The white check keeps 4.5:1 on switch-on in every side of every palette, the dark and the black ones too. */
    @Test
    public void the_white_check_reads_on_switch_on_in_every_palette()
    {
        final String palettes = BubbleTokens.read(RES + "values/kq_palettes.xml");
        final Matcher overlay = Pattern.compile("<style name=\"(ThemeOverlay\\.KQ\\.[^\"]+)\"[^>]*>(.*?)</style>",
                                                Pattern.DOTALL).matcher(palettes);
        int sides = 0;
        while (overlay.find())
        {
            final String fill = item(overlay.group(2), "kqSwitchOn");
            final String check = item(overlay.group(2), "kqFixedWhite");
            assertNotNull(overlay.group(1) + " has switch-on", fill);
            assertNotNull(overlay.group(1) + " has fixed-white", check);
            final double ratio = CropBarInkTest.contrast(Integer.parseInt(check.substring(1), 16),
                                                         Integer.parseInt(fill.substring(1), 16));
            assertTrue(overlay.group(1) + ": " + ratio, ratio >= 4.5);
            sides++;
        }
        assertEquals("six palettes, light, dark and black", 18, sides);
    }

    /** The method of {@code source} that starts with {@code signature}, to its closing brace. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        return source.substring(start, source.indexOf("\n    }\n", start));
    }

    private static String item(final String style, final String name)
    {
        final Matcher matcher = Pattern.compile("<item name=\"" + name + "\">(#[0-9A-Fa-f]{6})</item>").matcher(style);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static int dp(final String dimens, final String name)
    {
        final Matcher matcher = Pattern.compile("<dimen name=\"" + name + "\">(\\d+)dp</dimen>").matcher(dimens);
        assertTrue(name, matcher.find());
        return Integer.parseInt(matcher.group(1));
    }
}
