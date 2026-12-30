package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-20, A-21, A-22, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"):
 * the screens of the appearance keep TalkBack's focus and a keyboard's with AirFocusKeep (its behaviour:
 * AppearanceFocusTest). Their wiring is read in their sources, which need the app's resources to run: every remake of
 * the theme names the control the focus comes back to, or none; Appearance gives it back as it is made again and as it
 * draws itself again; the interface size's slider waits for a pause and is chosen as the screen is left; Your colours,
 * Chat wallpaper and Sound set keep it through every drawing of their column, and the screen of an import through Fix
 * and Keep of its warnings (its behaviour on the app's own screen: ImportFocusTest of testOldAndroid).
 */
public class AppearanceFocusWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** The code of the method that starts with {@code signature}, inside its braces, as {@link ChatPinsTest#bare}. */
    private static String code(final String source, final String signature)
    {
        final String method = bare(body(source, signature));
        return method.substring(1, method.length() - 1);
    }

    /** The place of the parenthesis that closes the one at {@code open} in {@code text}. */
    private static int closing(final String text, final int open)
    {
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '(')
            {
                depth++;
            }
            else if (text.charAt(i) == ')' && --depth == 0)
            {
                return i;
            }
        }
        throw new AssertionError("unbalanced at " + open);
    }

    /**
     * How same compares each property of a view (AirFocusKeep.same); those of the first lines are read or pressed, set
     * or not.
     */
    private static Map<String, String[]> compared()
    {
        final Map<String, String[]> compared = new LinkedHashMap<>();
        compared.put("text", new String[]{"TextUtils.equals(text.getText(),next.getText())"});
        // KHANDAQ (APP-15 level 6): a description of the view's own, not the words a line says for a time (SpokenOnce).
        compared.put("description",
                     new String[]{"TextUtils.equals(ownDescription(kept),ownDescription(fresh))",
                                  "finalObjectspoken=view.getTag(R.id.air_line_spoken);returnspokeninstanceofSpokenOnce"
                                  + "&&((SpokenOnce)spoken).saying()?null:view.getContentDescription();"});
        compared.put("state description", new String[]{"TextUtils.equals(ViewCompat.getStateDescription(kept),"
                                                       + "ViewCompat.getStateDescription(fresh))"});
        compared.put("checked", new String[]{"keptinstanceofCheckable&&((Checkable)kept).isChecked()!=((Checkable)"
                                             + "fresh).isChecked()"});
        compared.put("enabled", new String[]{"kept.isEnabled()!=fresh.isEnabled()"});
        compared.put("selected", new String[]{"kept.isSelected()!=fresh.isSelected()"});
        compared.put("shown", new String[]{"kept.getVisibility()!=fresh.getVisibility()"});
        compared.put("focusable", new String[]{"kept.isFocusable()!=fresh.isFocusable()",
                                               "kept.isFocusableInTouchMode()!=fresh.isFocusableInTouchMode()"});
        compared.put("clickable", new String[]{"kept.isClickable()!=fresh.isClickable()",
                                               "kept.isLongClickable()!=fresh.isLongClickable()"});
        compared.put("important for accessibility",
                     new String[]{"kept.getImportantForAccessibility()!=fresh.getImportantForAccessibility()"});
        compared.put("heading", new String[]{"ViewCompat.isAccessibilityHeading(kept)!=ViewCompat"
                                             + ".isAccessibilityHeading(fresh)"});
        compared.put("key", new String[]{"TextUtils.equals(keyOf(kept),keyOf(fresh))"});
        // The role of a view in no window, as the new drawing is, by its own class name (roleOf).
        compared.put("role", new String[]{"!sameRole(kept,fresh)", "TextUtils.equals(roleOf(kept,node),roleOf(fresh,"
                                          + "next))&&TextUtils.equals(node.getHintText(),next.getHintText())",
                                          "finalCharSequencenamed=node.getClassName();returnnamed!=null?named:view"
                                          + ".getAccessibilityClassName();"});
        // KHANDAQ (APP-15 level 6): a padding set by start and end by them, as a view in no window yet resolves them
        // from left to right and one shown in the direction of its screen; one set by left and right by them.
        compared.put("padding", new String[]{"kept.isPaddingRelative()!=fresh.isPaddingRelative()",
                                             "(kept.isPaddingRelative()?kept.getPaddingStart()!=fresh.getPaddingStart()"
                                             + "||kept.getPaddingEnd()!=fresh.getPaddingEnd():kept.getPaddingLeft()!="
                                             + "fresh.getPaddingLeft()||kept.getPaddingRight()!=fresh"
                                             + ".getPaddingRight())",
                                             "kept.getPaddingTop()!=fresh.getPaddingTop()",
                                             "kept.getPaddingBottom()!=fresh.getPaddingBottom()"});
        compared.put("ground", new String[]{"!sameGround(kept,kept.getBackground(),fresh.getBackground())"});
        compared.put("text colours", new String[]{"sameColours(text.getTextColors(),next.getTextColors())"});
        compared.put("text size", new String[]{"text.getTextSize()==next.getTextSize()"});
        compared.put("type", new String[]{"Objects.equals(text.getTypeface(),next.getTypeface())"});
        compared.put("line height", new String[]{"text.getLineHeight()==next.getLineHeight()"});
        compared.put("gravity", new String[]{"text.getGravity()==next.getGravity()"});
        // The alignment a text of the new drawing is drawn with: added to its row it reads the default until it is
        // measured (drawnAlignment).
        compared.put("alignment", new String[]{"text.getTextAlignment()==drawnAlignment(next)",
                                               "fresh.measure(View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec"
                                               + ".UNSPECIFIED),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec"
                                               + ".UNSPECIFIED));returnfresh.getTextAlignment();"});
        // KHANDAQ (APP-15 level 6): the direction of its words, read once measured (the card of a link).
        compared.put("text direction", new String[]{"text.getTextAlignment()==drawnAlignment(next)&&text"
                                                    + ".getTextDirection()==next.getTextDirection()"});
        compared.put("least size", new String[]{"text.getMinHeight()==next.getMinHeight()",
                                                "text.getMinWidth()==next.getMinWidth()"});
        compared.put("lines", new String[]{"text.getMaxLines()==next.getMaxLines()",
                                           "text.getEllipsize()==next.getEllipsize()"});
        compared.put("orientation", new String[]{"((LinearLayout)kept).getOrientation()==((LinearLayout)fresh)"
                                                 + ".getOrientation()"});
        // KHANDAQ (APP-15 level 5h): what Chat wallpaper sets on its views besides (Your photo is an AirSettingRow).
        compared.put("row gravity", new String[]{"((LinearLayout)kept).getGravity()==((LinearLayout)fresh)"
                                                 + ".getGravity()"});
        compared.put("least size of a view", new String[]{"kept.getMinimumWidth()!=fresh.getMinimumWidth()",
                                                          "kept.getMinimumHeight()!=fresh.getMinimumHeight()"});
        compared.put("what is drawn over it", new String[]{"!sameGround(kept,kept.getForeground(),fresh"
                                                           + ".getForeground())", "kept.getForegroundGravity()!="
                                                                                  + "fresh.getForegroundGravity()"});
        compared.put("clip", new String[]{"kept.getClipToOutline()!=fresh.getClipToOutline()"});
        compared.put("hyphenation", new String[]{"text.getHyphenationFrequency()==next.getHyphenationFrequency()"});
        compared.put("checked state", new String[]{"node.isCheckable()==next.isCheckable()&&node.isChecked()==next"
                                                   + ".isChecked()"});
        return compared;
    }

    /**
     * Each item of the styles {@code styles}, of the styles they come from and of the styles they name, in every
     * folder of values, is known, and what it sets is compared ({@code compared}).
     */
    private static void itemsKnown(final Set<String> styles, final Map<String, String[]> compared)
    {
        final Map<String, String[]> items = new LinkedHashMap<>();
        items.put("background", new String[]{"ground"});
        items.put("minHeight", new String[]{"least size"});
        items.put("minWidth", new String[]{"least size"});
        items.put("gravity", new String[]{"gravity"});
        items.put("paddingStart", new String[]{"padding"});
        items.put("paddingEnd", new String[]{"padding"});
        items.put("textAppearance", new String[]{"text size", "type", "line height", "text colours"});
        items.put("textColor", new String[]{"text colours"});
        items.put("maxLines", new String[]{"lines"});
        items.put("ellipsize", new String[]{"lines"});
        items.put("clickable", new String[]{"clickable"});
        items.put("focusable", new String[]{"focusable"});
        items.put("textSize", new String[]{"text size"});
        items.put("fontFamily", new String[]{"type"});
        items.put("lineHeight", new String[]{"line height"});
        final Map<String, List<String[]>> declared = new HashMap<>();
        final Pattern block = Pattern.compile("(?s)<style\\s+name=\"([^\"]+)\"(?:\\s+parent=\"([^\"]*)\")?\\s*>(.*?)"
                                              + "</style>");
        for (final String file : new String[]{"air_styles.xml", "kq_type.xml", "air_type.xml"})
        {
            for (final String values : valuesFolders(file))
            {
                final Matcher declaration = block.matcher(values);
                while (declaration.find())
                {
                    declared.computeIfAbsent(declaration.group(1), name -> new ArrayList<>()).add(
                            new String[]{declaration.group(2), declaration.group(3)});
                }
            }
        }
        final Pattern item = Pattern.compile("<item\\s+name=\"(?:android:)?(\\w+)\">\\s*([^<]*?)\\s*</item>");
        final List<String> waiting = new ArrayList<>(styles);
        final Set<String> seen = new HashSet<>();
        while (!waiting.isEmpty())
        {
            final String name = waiting.remove(0);
            if (!seen.add(name))
            {
                continue;
            }
            final List<String[]> found = declared.get(name);
            assertTrue("the style " + name + " in air_styles.xml, kq_type.xml or air_type.xml", found != null);
            for (final String[] declaration : found)
            {
                final String parent = declaration[0] == null && name.contains(".")
                                      ? name.substring(0, name.lastIndexOf('.'))
                                      : declaration[0] == null ? "" : declaration[0].replace("@style/", "");
                if (!parent.isEmpty() && declared.containsKey(parent))
                {
                    waiting.add(parent);
                }
                final Matcher entry = item.matcher(declaration[1]);
                while (entry.find())
                {
                    assertTrue("an item of " + name + " that the drawing in place does not know: " + entry.group(1),
                               items.containsKey(entry.group(1)));
                    for (final String property : items.get(entry.group(1)))
                    {
                        assertTrue(entry.group(1) + " sets the " + property, compared.containsKey(property));
                    }
                    if (entry.group(2).startsWith("@style/"))
                    {
                        waiting.add(entry.group(2).substring("@style/".length()));
                    }
                }
            }
        }
    }

    /** The text of the file {@code name} of each folder of values of the app's resources that has one. */
    private static List<String> valuesFolders(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File[] folders = new File(root + "src/main/res").listFiles(
                    (dir, folder) -> folder.startsWith("values") && new File(dir, folder + "/" + name).isFile());
            if (folders != null)
            {
                Arrays.sort(folders);
                final List<String> texts = new ArrayList<>();
                for (final File folder : folders)
                {
                    texts.add(read("src/main/res/" + folder.getName() + "/" + name));
                }
                assertFalse(name + " in a folder of values", texts.isEmpty());
                return texts;
            }
        }
        throw new AssertionError("src/main/res not found from " + new File("").getAbsolutePath());
    }

    @Test
    public void every_remake_of_the_theme_keeps_the_key_it_is_given_or_none()
    {
        final String helper = read(JAVA + "ThemeTransitionHelper.java");
        final String flat = bare(helper);
        assertInOrder(code(helper, "static void recreateWithCrossfade(@NonNull final Activity activity, "
                                   + "@Nullable final String focusKey)"),
                      "captureSnapshot(activity);", "AirFocusKeep.keepAcrossRemake(focusKey);", "activity.recreate();");
        assertInOrder(code(helper, "private static void recreateWithThemeCrossfade("),
                      "captureSnapshot(activity);", "AirFocusKeep.keepAcrossRemake(focusKey);",
                      "ProfileAppearance.choose(darkModePrefValue);");
        // The ways in that name no control keep none: a key of an earlier remake never reaches this one.
        assertEquals("recreateWithCrossfade(activity,null);",
                     code(helper, "static void recreateWithCrossfade(@NonNull final Activity activity)"));
        assertEquals("recreateWithThemeCrossfade(activity,darkModePrefValue,null);",
                     code(helper, "static void recreateWithThemeCrossfade(@NonNull final Activity activity, "
                                  + "@NonNull final String darkModePrefValue)"));
        assertEquals("applyThemeChoice(activity,darkModePrefValue,null);",
                     code(helper, "static void applyThemeChoice(@NonNull final Activity activity, "
                                  + "@NonNull final String darkModePrefValue)"));
        assertEquals("remakeInChoice(activity,darkModePrefValue,null);",
                     code(helper, "static void remakeInChoice(@NonNull final Activity activity, "
                                  + "@NonNull final String darkModePrefValue)"));
        // A mode keeps the key when the window turns to the other side, which makes it again; Restore default
        // appearance keeps it either way.
        assertTrue(flat.contains("staticvoidapplyThemeChoice(@NonNullfinalActivityactivity,@NonNullfinalString"
                                 + "darkModePrefValue,@NullablefinalStringfocusKey){if(nightOf(darkModePrefValue)!="
                                 + "HelperGeneric.is_nightmode_active(activity)){recreateWithThemeCrossfade(activity,"
                                 + "darkModePrefValue,focusKey);return;}ProfileAppearance.choose(darkModePrefValue);"));
        assertTrue(flat.contains("staticvoidremakeInChoice(@NonNullfinalActivityactivity,@NonNullfinalString"
                                 + "darkModePrefValue,@NullablefinalStringfocusKey){if(nightOf(darkModePrefValue)!="
                                 + "HelperGeneric.is_nightmode_active(activity)){recreateWithThemeCrossfade(activity,"
                                 + "darkModePrefValue,focusKey);return;}ProfileAppearance.choose(darkModePrefValue);"
                                 + "recreateWithCrossfade(activity,focusKey);}"));
    }

    @Test
    public void appearance_gives_the_focus_back_where_each_remake_was_asked()
    {
        final String tab = read(JAVA + "SettingsTabFragment.java");
        // Made again, the screen takes the key whatever it shows, and the section gives the focus back.
        assertInOrder(code(tab, "public void onViewCreated(View view, @Nullable Bundle savedInstanceState)"),
                      "finalStringfocusKey=AirFocusKeep.takeKept();",
                      "if(reopen!=null){openSection(reopen);AirFocusKeep.restore(sectionScreen,focusKey);}");
        final String flat = bare(tab);
        assertTrue("the mode", flat.contains("ThemeTransitionHelper.applyThemeChoice(activity,THEME_VALUES[index],"
                                             + "AirFocusKeep.key(KEY_MODE,index));}},KEY_MODE);"));
        assertTrue("a theme's card", flat.contains(
                "ThemeTransitionHelper.recreateWithCrossfade(activity,AirThemeCards.focusKey(theme));"));
        assertTrue("Black background",
                   flat.contains("ThemeTransitionHelper.recreateWithCrossfade(activity,KEY_BLACK);"));
        assertTrue(flat.contains("AirFocusKeep.mark(row,KEY_BLACK);"));
        assertTrue(flat.contains("AirFocusKeep.mark(row,KEY_COLOURS);"));
        assertTrue(flat.contains("AirFocusKeep.mark(row,KEY_WALLPAPER);"));
        // Cancel and Apply of a preview go with their bar: the focus to the theme in force.
        assertInOrder(code(tab, "private void showPreviewBar("),
                      "if(ProfileAppearance.cancelPreview()&&activity!=null){ThemeTransitionHelper"
                      + ".recreateWithCrossfade(activity,themeInForceKey());}",
                      "if(ProfileAppearance.applyPreview()&&activity!=null){ThemeTransitionHelper"
                      + ".recreateWithCrossfade(activity,themeInForceKey());}");
        assertEquals("finalStringtheme=ProfileAppearance.theme();returnAirThemeCards.indexOf(theme)>=0?"
                     + "AirThemeCards.focusKey(theme):KEY_COLOURS;",
                     code(tab, "private static String themeInForceKey()"));
        assertTrue(flat.contains("AirFocusKeep.mark(restore,KEY_RESTORE);"));
        assertTrue("Restore default appearance", flat.contains(
                "ThemeTransitionHelper.remakeInChoice(activity,ProfileAppearance.restoreDefaults(),KEY_RESTORE);"));

        final String cards = bare(read(JAVA + "AirThemeCards.java"));
        assertTrue(cards.contains("AirFocusKeep.mark(card,focusKey(theme));"));
        assertTrue(cards.contains("staticStringfocusKey(@NonNullfinalStringtheme){return\"theme:\"+theme;}"));
    }

    @Test
    public void the_section_drawn_again_and_made_again_in_a_new_size_keeps_the_focus()
    {
        final String tab = read(JAVA + "SettingsTabFragment.java");
        assertInOrder(code(tab, "private void showAppearanceAgain(@NonNull final String focusKey)"),
                      "finalStringheld=AirFocusKeep.keyNow(sectionScreen,focusKey);",
                      "openSection(SettingsSection.APPEARANCE);", "AirFocusKeep.restore(screen,held);");
        // The key of the control that holds the focus as the activity is made again; a remake under way is the one,
        // and an activity that finishes is not made again (AppearanceFocusTest runs it on one).
        assertEquals("remakeInInterfaceSize(getActivity(),sectionScreen,focusKey);",
                     code(tab, "private void remakeInInterfaceSize(@NonNull final String focusKey)"));
        assertEquals("if(activity!=null&&!activity.isChangingConfigurations()&&!activity.isFinishing()){"
                     + "ThemeTransitionHelper.recreateWithCrossfade(activity,screen!=null?AirFocusKeep.keyNow(screen,"
                     + "focusKey):focusKey);}",
                     code(tab, "static void remakeInInterfaceSize(@Nullable final Activity activity,"));
        assertTrue(bare(tab).contains("finalAirTextSettingstext=newAirTextSettings(context,this::showAppearanceAgain,"
                                      + "this::remakeInInterfaceSize);textSettings=text;"));

        final String text = read(JAVA + "AirTextSettings.java");
        final String flat = bare(text);
        assertTrue("the callbacks carry the key", flat.contains("privatefinalConsumer<String>restored;")
                                                  && flat.contains("privatefinalConsumer<String>resized;"));
        assertInOrder(code(text, "private boolean chosen(final KqTypeScale.Kind kind, final float factor,"),
                      "if(Callstate.state==0&&pickSize(kind,factor)){resized.accept(focusKey);returntrue;}",
                      "showSize(kind);returnfalse;");
        // Each preset of a size, the line spacing's answers, Heavier text and Default carry their keys.
        assertTrue(flat.contains("chosen(kind,KqTypeScale.preset(index),AirFocusKeep.key(sizeKey(kind),index));},"
                                 + "sizeKey(kind));"));
        assertTrue(flat.contains("pickSpacing(index);showDefault();},KEY_SPACING);"));
        assertTrue(flat.contains("AirFocusKeep.mark(heavierRow,KEY_HEAVIER);"));
        assertTrue(flat.contains("AirFocusKeep.mark(defaultRow,KEY_DEFAULT);"));
        assertTrue(flat.contains("dropWaiting();(pickDefault()?resized:restored).accept(KEY_DEFAULT);"));
    }

    @Test
    public void a_step_of_the_interface_size_waits_for_its_pause_and_is_kept_as_the_screen_is_left()
    {
        final String text = read(JAVA + "AirTextSettings.java");
        assertInOrder(code(text, "private View exactRow("), "AirFocusKeep.mark(slider,exactKey(kind));",
                      "steps[at]=newAirFocusKeep.Steps(slider,kind==KqTypeScale.Kind.INTERFACE,",
                      "progress->showExact(kind,sliderFactor(kind,progress)),",
                      "progress->chosen(kind,sliderFactor(kind,progress),exactKey(kind)));",
                      "slider.setOnSeekBarChangeListener(steps[at]);");
        assertFalse("the slider's own listener went", text.contains("new SeekBar.OnSeekBarChangeListener()"));
        assertTrue("a preset of the same size drops a step that waits", bare(text).contains(
                "if(steps[at]!=null){steps[at].drop();}chosen(kind,KqTypeScale.preset(index),"));
        assertEquals("finalAirFocusKeep.StepsinterfaceSteps=steps[KqTypeScale.Kind.INTERFACE.ordinal()];return"
                     + "interfaceSteps!=null&&interfaceSteps.chooseWaiting();", code(text, "boolean chooseWaiting()"));

        final String tab = read(JAVA + "SettingsTabFragment.java");
        // Left with Back, its remake is the one made: none of its own for the preview Back cancels.
        assertInOrder(code(tab, "private void closeSection()"),
                      "finalbooleanresized=textSettings!=null&&textSettings.chooseWaiting();",
                      "if(ProfileAppearance.cancelPreview()&&activity!=null&&!resized){ThemeTransitionHelper"
                      + ".recreateWithCrossfade(activity);}");
        assertInOrder(code(tab, "public void onPause()"),
                      "if(textSettings!=null){textSettings.chooseWaiting();}", "followConnection(false);");
        assertInOrder(code(tab, "private void dropSectionRows()"),
                      "if(textSettings!=null){textSettings.chooseWaiting();textSettings=null;}");
        assertInOrder(code(tab, "private void askRestoreAppearance(final Context context)"),
                      "if(textSettings!=null){textSettings.dropWaiting();}",
                      "ThemeTransitionHelper.remakeInChoice(activity,ProfileAppearance.restoreDefaults(),"
                      + "KEY_RESTORE);");
        assertEquals(1500L, AirFocusKeep.STEP_PAUSE_MS);
    }

    @Test
    public void a_segment_carries_its_keys_in_both_its_forms()
    {
        final String kit = read(JAVA + "AirScreenKit.java");
        assertTrue(bare(kit).contains("finalSegmentChoicesegment=newSegmentChoice(context,name,labels,spoken,selected,"
                                      + "listener);segment.keepFocus(focusKey);returnsegment;"));
        assertEquals("for(inti=0;i<options.length;i++){AirFocusKeep.mark(options[i],AirFocusKeep.key(key,i));"
                     + "AirFocusKeep.mark(radios[i],AirFocusKeep.key(key,i));}",
                     code(kit, "private void keepFocus(final String key)"));
    }

    @Test
    public void your_colours_keep_the_focus_through_every_drawing_of_their_column()
    {
        final String screen = read(JAVA + "AirColoursActivity.java");
        final String flat = bare(screen);
        assertTrue("made again by Apply", code(screen, "protected void onCreate(@Nullable final Bundle "
                                                       + "savedInstanceState)")
                .endsWith("buildBar();build(AirFocusKeep.takeKept());"));
        assertEquals("buildAt(AirFocusKeep.keys(AirFocusKeep.keyNow(findViewById(R.id.air_screen_root)),otherwise));",
                     code(screen, "private void build(@Nullable final String... otherwise)"));
        // KHANDAQ (APP-15 level 6): the column drawn anew and laid in place, the warnings drawn into the box that
        // stands, the focus given only where it moved.
        final String built = code(screen, "private void buildAt(@Nullable final String... focus)");
        assertInOrder(built, "finalViewscreen=findViewById(R.id.air_screen_root);",
                      "finalLinearLayoutdrawn=newLinearLayout(this);", "finalLinearLayoutbox=newLinearLayout(this);",
                      "warnings=box;AirScreenKit.addSection(drawn,null,null,preview(),box);",
                      "AirScreenKit.addSection(drawn,getString(AirColours.groupName(seed)),null,groupNote(seed),group("
                      + "seed));", "AirScreenKit.addSection(drawn,null,null,AirScreenKit.leading(reset));",
                      "showWarnings();AirFocusKeep.redraw(column,drawn);warnings=AirFocusKeep.standing(box);",
                      "AirFocusKeep.restoreInPlace(screen,focus);askFixes();");
        assertFalse("no part of the column drawn anew", built.contains("removeAllViews"));
        assertFalse("every section in the new drawing", built.contains("addSection(column,"));
        // The preview is drawn anew each time, a class of its own that same takes for no plain view: it holds the row
        // of the chat list and the conversation, whose views it does not compare; no control in it holds a focus.
        assertTrue(code(screen, "private View preview()").contains("finalPreviewCardcard=newPreviewCard(themed);"));
        assertTrue(flat.contains("staticfinalclassPreviewCardextendsLinearLayout{"));
        // So is the segment of the side, a class of the kit's own: its answer chosen, pressed again, does nothing.
        assertTrue(bare(read(JAVA + "AirScreenKit.java")).contains(
                "privatestaticfinalclassSegmentChoiceextendsLinearLayout{"));
        assertEquals("lastChosen=key;choice.run();build(AirFocusKeep.keys(key,otherwise));",
                     code(screen, "private void changed(@NonNull final String key,"));
        // Every chip, the side edited, Reset and Apply carry their keys; each choice names its own.
        assertTrue(flat.contains("index->changed(AirFocusKeep.key(KEY_SIDE,index),()->model.editDark(index==1)),"
                                 + "KEY_SIDE));"));
        assertTrue(flat.contains("()->changed(themes,()->model.pickThemes(seed))),themes));"));
        assertTrue(flat.contains("()->changed(key,()->model.pickSwatch(seed,index))),key));"));
        assertTrue(flat.contains("chosen==AirColours.CHOSEN_OTHER,()->otherColour(seed)),chipKey(seed,\"other\")));"));
        assertTrue(flat.contains("picked->changed(chipKey(seed,\"other\"),()->model.pickOther(seed,picked)));"));
        assertTrue(flat.contains("reset.setOnClickListener(v->changed(KEY_RESET,model::reset,KEY_APPLY));"
                                 + "AirFocusKeep.mark(reset,KEY_RESET);"));
        // Cancel and Apply go with the bar: the focus to the control last chosen.
        assertTrue(flat.contains("cancel.setOnClickListener(v->{model.cancel();build(lastChosen);});"));
        assertTrue(flat.contains("ThemeTransitionHelper.recreateWithCrossfade(this,lastChosen);}});"
                                 + "AirFocusKeep.mark(applyButton,KEY_APPLY);"));
        // A warning's Fix and Keep go with it, by the rule of the screen of an import (APP-15 level 5g): each acts on
        // the warning now in its place, and the focus comes to the warning then in that place, else to the side.
        assertTrue(flat.contains("fix.setOnClickListener(v->fixAt(place));AirFocusKeep.mark(fix,AirFocusKeep.key("
                                 + "KEY_WARNING,place)+\":fix\");"));
        assertTrue(flat.contains("keep.setOnClickListener(v->keepAt(place));AirFocusKeep.mark(keep,AirFocusKeep.key("
                                 + "KEY_WARNING,place)+\":keep\");"));
        assertTrue(flat.contains("AirFocusKeep.mark(words,AirFocusKeep.key(KEY_WARNING,place));"));
        assertEquals("finalAirColours.Lineline=lineAt(place);if(line==null){return;}model.fix(line);lastChosen="
                     + "chosenKey(line.first().seed);finalString[]keys=warningPlace(place);focusWaits=model"
                     + ".fixesKnown()?null:keys;buildAt(keys);", code(screen, "private void fixAt(final int place)"));
        assertEquals("finalAirColours.Lineline=lineAt(place);if(line!=null){model.keep(line);}showWarnings();"
                     + "focusAt(place);", code(screen, "private void keepAt(final int place)"));
        assertEquals("finalList<AirColours.Line>lines=model.lines();returnplace>=0&&place<lines.size()?lines.get("
                     + "place):null;", code(screen, "private AirColours.Line lineAt(final int place)"));
        assertEquals("finalStringwarning=AirFocusKeep.key(KEY_WARNING,place);returnnewString[]{warning,warning+"
                     + "\":fix\",warning+\":keep\",AirFocusKeep.key(KEY_SIDE,model.editingDark()?1:0)};",
                     code(screen, "private String[] warningPlace(final int place)"));
        // While the fixes are worked out a keyboard's focus waits for the Fix of the warning in that place.
        assertEquals("finalString[]keys=warningPlace(place);focusWaits=model.fixesKnown()?null:keys;AirFocusKeep"
                     + ".restore(findViewById(R.id.air_screen_root),keys);",
                     code(screen, "private void focusAt(final int place)"));
        // The warnings the fixes worked out apart are drawn again in place under a focus that stays, and one that
        // waits where it was given comes to the Fix.
        assertEquals("if(warnings!=null){finalLinearLayoutfresh=newLinearLayout(this);intplace=0;for(final"
                     + "AirColours.Lineline:model.lines()){fresh.addView(warningRow(line,place++),AirScreenKit"
                     + ".matchWidth());}AirFocusKeep.redraw(warnings,fresh);}showBar();",
                     code(screen, "private void showWarnings()"));
        assertInOrder(flat, "if(!isDestroyed()&&model.take(job)){",
                      "finalString[]keys=AirFocusKeep.afterWait(screen,focusWaits);focusWaits=null;showWarnings();"
                      + "AirFocusKeep.restoreInPlace(screen,keys);");
    }

    @Test
    public void the_screen_of_an_import_keeps_the_focus_on_its_warnings()
    {
        final String screen = read(JAVA + "AirAppearanceImportActivity.java");
        final String flat = bare(screen);
        // The preview carries its key, and each part of a warning its own, by the warning's place among them.
        assertTrue("the preview", flat.contains("returnAirFocusKeep.mark(card,KEY_PREVIEW);"));
        // Drawn again in place (APP-15 level 5g), each by its place.
        assertEquals("if(warnings!=null){finalLinearLayoutfresh=newLinearLayout(this);if(colours!=null){intplace=0;"
                     + "for(finalAirColours.Lineline:colours.lines()){fresh.addView(warningRow(line,place++),"
                     + "AirScreenKit.matchWidth());}}AirFocusKeep.redraw(warnings,fresh);}showBar();",
                     code(screen, "private void showWarnings()"));
        assertTrue("its words", flat.contains("AirFocusKeep.mark(words,AirFocusKeep.key(KEY_WARNING,place));"));
        assertTrue("its Fix", flat.contains("fix.setOnClickListener(v->fixAt(place));AirFocusKeep.mark(fix,"
                                            + "AirFocusKeep.key(KEY_WARNING,place)+\":fix\");"));
        assertTrue("its Keep", flat.contains("keep.setOnClickListener(v->keepAt(place));AirFocusKeep.mark(keep,"
                                             + "AirFocusKeep.key(KEY_WARNING,place)+\":keep\");"));
        // A warning's Fix and Keep go with it: each acts on the warning now in its place, and the focus comes to the
        // warning then in that place, else to the preview.
        assertEquals("finalAirColours.Lineline=lineAt(place);if(colours==null||look==null||line==null){return;}"
                     + "colours.fix(line);look=KqExchange.withCustom(look,colours.base,colours.light(),colours"
                     + ".dark());build();focusAt(place);", code(screen, "private void fixAt(final int place)"));
        assertEquals("finalAirColours.Lineline=lineAt(place);if(colours!=null&&line!=null){colours.keep(line);}"
                     + "showWarnings();focusAt(place);", code(screen, "private void keepAt(final int place)"));
        assertEquals("finalList<AirColours.Line>lines=colours!=null?colours.lines():null;returnlines!=null&&place"
                     + ">=0&&place<lines.size()?lines.get(place):null;",
                     code(screen, "private AirColours.Line lineAt(final int place)"));
        assertEquals("finalStringwarning=AirFocusKeep.key(KEY_WARNING,place);returnnewString[]{warning,warning+"
                     + "\":fix\",warning+\":keep\",KEY_PREVIEW};",
                     code(screen, "private static String[] warningPlace(final int place)"));
        // While the fixes are worked out a keyboard's focus waits for the Fix of the warning in that place.
        assertEquals("finalString[]keys=warningPlace(place);focusWaits=colours!=null&&!colours.fixesKnown()?keys:"
                     + "null;AirFocusKeep.restore(findViewById(R.id.air_screen_root),keys);",
                     code(screen, "private void focusAt(final int place)"));
        // The warnings drawn again in place as their fixes come keep the focus where it stands, and bring one that
        // waits where it was given to the Fix.
        assertInOrder(flat, "if(!isDestroyed()&&model==colours&&model.take(job)){",
                      "finalString[]keys=AirFocusKeep.afterWait(screen,focusWaits);focusWaits=null;showWarnings();"
                      + "AirFocusKeep.restoreInPlace(screen,keys);");
    }

    /**
     * KHANDAQ (APP-15 level 5g): the warnings of Your colours and of an import are drawn again in place
     * (AirFocusKeep.redraw), and a view stays only when it is the same as its new drawing (same) in all a person reads
     * or presses of it and in its look. Each property the screens set on a view of a warning is compared there: by
     * their code, the kit's text and button, and the styles these name; and so is each property a screen reader reads
     * or a person presses, set or not. A call or an item of a style not known here fails, and a view whose look is its
     * meaning is drawn anew or compared by its drawing.
     */
    @Test
    public void a_drawing_in_place_compares_every_property_the_warnings_set()
    {
        final String keep = read(JAVA + "AirFocusKeep.java");
        final String same = code(keep, "private static boolean same(@NonNull final View kept, @NonNull final View "
                                       + "fresh)") + code(keep, "private static boolean sameRole(")
                            + code(keep, "private static CharSequence roleOf(")
                            + code(keep, "private static int drawnAlignment(")
                            + code(keep, "private static CharSequence ownDescription(");
        final Map<String, String[]> compared = compared();
        for (final Map.Entry<String, String[]> property : compared.entrySet())
        {
            for (final String comparison : property.getValue())
            {
                assertTrue("the drawing in place compares the " + property.getKey() + ": " + comparison,
                           same.contains(comparison));
            }
        }

        // Each call the screens make on a view of a warning, and what it sets. A view that stays takes the
        // LayoutParams of its new drawing (redraw), and its handlers take what they act on as they are pressed
        // (no_handler_of_a_warning_holds_the_warning_drawn_before): those two are not compared, on purpose.
        final Map<String, String[]> sets = new LinkedHashMap<>();
        sets.put("setOrientation", new String[]{"orientation"});
        sets.put("setPadding", new String[]{"padding"});
        sets.put("setText", new String[]{"text"});
        sets.put("setContentDescription", new String[]{"description"});
        sets.put("setImportantForAccessibility", new String[]{"important for accessibility"});
        sets.put("setTextColor", new String[]{"text colours"});
        sets.put("setTextAlignment", new String[]{"alignment"});
        sets.put("setTextAppearance", new String[]{"text size", "type", "line height", "text colours"});
        sets.put("mark", new String[]{"key"});
        sets.put("markAsButton", new String[]{"role"});
        sets.put("addView", new String[0]);
        sets.put("setOnClickListener", new String[0]);
        // The calls that set nothing on a view.
        final Set<String> reads = new HashSet<>(Arrays.asList("getDimensionPixelSize", "text", "button", "matchWidth",
                                                              "key", "lineText", "canFix", "canKeep", "getChildCount",
                                                              "getText", "of", "color"));
        final String kit = read(JAVA + "AirScreenKit.java");
        final String[] views = {code(read(JAVA + "AirColoursActivity.java"), "private View warningRow("),
                                code(read(JAVA + "AirAppearanceImportActivity.java"), "private View warningRow("),
                                code(kit, "static TextView text(final Context context,"),
                                code(kit, "static TextView button(final Context context,")};
        final Set<String> styles = new TreeSet<>();
        final Pattern call = Pattern.compile("\\.(\\w+)\\(");
        final Pattern style = Pattern.compile("R\\.style\\.(\\w+)");
        for (final String part : views)
        {
            final Matcher set = call.matcher(part);
            while (set.find())
            {
                final String name = set.group(1);
                assertTrue("a call on a view of a warning that the drawing in place does not know: " + name,
                           reads.contains(name) || sets.containsKey(name));
                for (final String property : sets.getOrDefault(name, new String[0]))
                {
                    assertTrue(name + " sets the " + property, compared.containsKey(property));
                }
            }
            final Matcher named = style.matcher(part);
            while (named.find())
            {
                styles.add(named.group(1).replace('_', '.'));
            }
        }
        assertEquals(new TreeSet<>(Arrays.asList("TextAppearance.KQ.Caption", "TextAppearance.KQ.Label",
                                                 "Widget.KQ.Air.Button", "Widget.KQ.Air.Button.Ink")), styles);

        itemsKnown(styles, compared);

        // A view whose look is its meaning is drawn anew (one of another class than a text, a row or a frame of the
        // platform's own or a group of the app plain now, a text with an icon by it), and a ground is the same only as
        // it draws the same.
        assertTrue(same.startsWith("if(kept.getClass()!=fresh.getClass()||!plain(kept)||"));
        assertEquals("returnview.getClass()==TextView.class||view.getClass()==LinearLayout.class||view.getClass()=="
                     + "FrameLayout.class||viewinstanceofPlainGroup&&viewinstanceofViewGroup&&((PlainGroup)view)"
                     + ".plainNow();", code(keep, "private static boolean plain(@NonNull final View view)"));
        assertTrue(same.contains("noIcon(text)&&noIcon(next)"));
        assertTrue(code(keep, "private static boolean sameGround(").contains(
                "for(finalint[]state:STATES){drawIn(first,one,kept,state);drawIn(second,two,kept,state);if(!first"
                + ".sameAs(second)){returnfalse;}}"));
        assertTrue(code(keep, "static void redraw(@NonNull final ViewGroup into,").contains(
                "if(stood!=null&&same(stood,next)){stood.setLayoutParams(params);"));
    }

    /**
     * KHANDAQ (APP-15 level 5h): Chat wallpaper draws its column, the lines of its fit and its tiles in place, so each
     * call its parts make on a view, and each item of the styles they name, sets what the drawing in place compares
     * (a_drawing_in_place_compares_every_property_the_warnings_set reads how), or is known as one that needs none: the
     * LayoutParams, which a view that stays takes from its new drawing, and a handler, which takes what it acts on as
     * it is pressed (the model's choice by a key or a place); a call on a view the drawing in place never keeps (an
     * image, a slider, a ring of work, a picture drawn in code with no state of its own, KqWallpaper); a call on a
     * drawable of a ground, which is compared by its drawing. A call or an item not known here fails.
     */
    @Test
    public void chat_wallpaper_draws_in_place_only_what_the_drawing_in_place_compares()
    {
        final String screen = read(JAVA + "AirWallpaperActivity.java");
        final String colours = read(JAVA + "AirColoursActivity.java");
        final String row = read(JAVA + "AirSettingRow.java");
        final String kit = read(JAVA + "AirScreenKit.java");
        final String[] parts = {code(screen, "private void buildAt(@Nullable final String... focus)"),
                                code(screen, "private View preview()"), code(screen, "private View onWallpaper("),
                                code(screen, "private void showFit(@NonNull final LinearLayout into)"),
                                code(screen, "private View lineWith("), code(screen, "private View tiles()"),
                                code(screen, "private View photoRow("), code(screen, "private View tile("),
                                code(screen, "private View solidColours()"), code(screen, "private View settings()"),
                                code(screen, "private View blurAgain()"), code(screen, "private View sliderRow("),
                                code(screen, "private View sliderEnd("), code(colours, "static View swatch("),
                                code(colours, "private static View chip("), code(colours, "static View pill("),
                                code(row, "AirSettingRow(final Context context, final CharSequence titleText, final "
                                          + "boolean opens)"),
                                code(row, "AirSettingRow icon("), code(row, "AirSettingRow asChoice()"),
                                code(row, "void setChosen(final boolean chosen)"),
                                code(kit, "static LinearLayout addSection("), code(kit, "static TextView heading("),
                                code(kit, "static TextView note("), code(kit, "static LinearLayout plate(final "
                                                                             + "Context context)"),
                                code(kit, "static LinearLayout plateOf("), code(kit, "static View leading("),
                                code(kit, "static TextView text(final Context context,"),
                                code(kit, "static TextView button(final Context context,")};
        final Set<String> styles = setsOnlyWhatIsCompared("Chat wallpaper", parts);
        assertEquals(new TreeSet<>(Arrays.asList("TextAppearance.KQ.Air.BodyStrong",
                                                 "TextAppearance.KQ.Air.CaptionStrong",
                                                 "TextAppearance.KQ.Air.LabelRegular", "TextAppearance.KQ.Body",
                                                 "TextAppearance.KQ.Caption", "TextAppearance.KQ.Heading",
                                                 "TextAppearance.KQ.Label", "Widget.KQ.Air.Button",
                                                 "Widget.KQ.Air.Button.Ink")), styles);
        itemsKnown(styles, compared());
    }

    /**
     * KHANDAQ (APP-15 level 6): Your colours draws its column in place, so each call its parts make on a view, and each
     * item of the styles they name, sets what the drawing in place compares, or is known as one that needs none, as
     * those of Chat wallpaper (chat_wallpaper_draws_in_place_only_what_the_drawing_in_place_compares): its sections,
     * the names of its groups and the lines under them, the chips of a group, Reset colours. The preview and the
     * segment of the side are of classes the drawing in place never keeps
     * (your_colours_keep_the_focus_through_every_drawing_of_their_column); the warnings are read by
     * a_drawing_in_place_compares_every_property_the_warnings_set.
     */
    @Test
    public void your_colours_draw_in_place_only_what_the_drawing_in_place_compares()
    {
        final String screen = read(JAVA + "AirColoursActivity.java");
        final String kit = read(JAVA + "AirScreenKit.java");
        final String[] parts = {code(screen, "private void buildAt(@Nullable final String... focus)"),
                                code(screen, "private TextView groupNote(@NonNull final String seed)"),
                                code(screen, "private View group(@NonNull final String seed)"),
                                code(screen, "Flow(@NonNull final Context context)"),
                                code(screen, "private static View chip("), code(screen, "static View swatch("),
                                code(screen, "private static GradientDrawable dot("), code(screen, "static View pill("),
                                code(kit, "static LinearLayout addSection("), code(kit, "static TextView heading("),
                                code(kit, "static TextView note("), code(kit, "static View leading("),
                                code(kit, "static TextView text(final Context context,"),
                                code(kit, "static TextView button(final Context context,")};
        final Set<String> styles = setsOnlyWhatIsCompared("Your colours", parts);
        assertEquals(new TreeSet<>(Arrays.asList("TextAppearance.KQ.Caption", "TextAppearance.KQ.Heading",
                                                 "TextAppearance.KQ.Label", "Widget.KQ.Air.Button",
                                                 "Widget.KQ.Air.Button.Ink")), styles);
        itemsKnown(styles, compared());
        // The chips of a group in a group of the app's own that is plain: its look is all in its chips.
        assertTrue(bare(screen).contains("staticfinalclassFlowextendsViewGroupimplementsAirFocusKeep.PlainGroup{"));
    }

    /**
     * KHANDAQ (APP-15 level 6): the card of a link draws itself in place (LinkCardActivity.render), so each call its
     * parts make on a view, and each item of the styles they name, sets what the drawing in place compares, or is
     * known as one that needs none, as those of Chat wallpaper
     * (chat_wallpaper_draws_in_place_only_what_the_drawing_in_place_compares): the name, the label and the whole ID set
     * left to right, Show the whole ID, the line of the relation, the button of the action and the line under it
     * (AirUi.showUnder), the words of a refusal and their button. The line under is marked as one, and by nothing else.
     */
    @Test
    public void the_card_of_a_link_draws_in_place_only_what_the_drawing_in_place_compares()
    {
        final String card = read(JAVA + "LinkCardActivity.java");
        final String ui = read(JAVA + "AirUi.java");
        final String kit = read(JAVA + "AirScreenKit.java");
        final String under = code(ui, "private static TextView lineUnder(");
        final String[] parts = {code(card, "private void render(@Nullable final String held)"),
                                code(card, "private void renderCard(@NonNull final LinearLayout into,"),
                                code(card, "private void renderError(@NonNull final LinearLayout into,"),
                                code(ui, "static boolean showUnder("), under,
                                code(kit, "static LinearLayout addSection("), code(kit, "static TextView heading("),
                                code(kit, "static TextView note("),
                                code(kit, "static TextView body(final Context context,"),
                                code(kit, "static View leading("),
                                code(kit, "static TextView text(final Context context,"),
                                code(kit, "static TextView button(final Context context,")};
        final Set<String> styles = setsOnlyWhatIsCompared("the card of a link", parts);
        assertEquals(new TreeSet<>(Arrays.asList("TextAppearance.KQ.Air.LabelRegular", "TextAppearance.KQ.Caption",
                                                 "TextAppearance.KQ.Heading", "TextAppearance.KQ.Mono",
                                                 "Widget.KQ.Air.Button", "Widget.KQ.Air.Button.Ink")), styles);
        itemsKnown(styles, compared());
        assertEquals("the line under, marked as one", 1, under.split("\\.setTag\\(", -1).length - 1);
        assertTrue(under.contains("line.setTag(R.id.air_note_under,Boolean.TRUE);"));
    }

    /**
     * KHANDAQ (APP-15 level 5h, level 6): each call the code {@code parts} of the screen {@code screen} make on a view
     * sets what the drawing in place compares (compared), or is known as one that needs none, as
     * chat_wallpaper_draws_in_place_only_what_the_drawing_in_place_compares names them; a call not known here fails.
     * The styles the parts name, by their names in the resources.
     */
    private static Set<String> setsOnlyWhatIsCompared(final String screen, final String[] parts)
    {
        final Map<String, String[]> compared = compared();
        final Map<String, String[]> sets = new LinkedHashMap<>();
        sets.put("setOrientation", new String[]{"orientation"});
        sets.put("setGravity", new String[]{"gravity", "row gravity"});
        sets.put("setPadding", new String[]{"padding"});
        sets.put("setPaddingRelative", new String[]{"padding"});
        sets.put("setText", new String[]{"text"});
        sets.put("setContentDescription", new String[]{"description"});
        sets.put("setStateDescription", new String[]{"state description"});
        sets.put("setImportantForAccessibility", new String[]{"important for accessibility"});
        sets.put("setAccessibilityHeading", new String[]{"heading"});
        sets.put("setTextColor", new String[]{"text colours"});
        sets.put("setTextAlignment", new String[]{"alignment"});
        sets.put("setTextDirection", new String[]{"text direction"});
        sets.put("setTextAppearance", new String[]{"text size", "type", "line height", "text colours"});
        // KHANDAQ (APP-15 level 6): words that can be selected can be focused and pressed (the whole ID of a link).
        sets.put("setTextIsSelectable", new String[]{"focusable", "clickable"});
        sets.put("setSelected", new String[]{"selected"});
        sets.put("setEnabled", new String[]{"enabled"});
        sets.put("setFocusable", new String[]{"focusable"});
        sets.put("setClickable", new String[]{"clickable"});
        sets.put("setVisibility", new String[]{"shown"});
        sets.put("setMinimumHeight", new String[]{"least size of a view"});
        sets.put("setBackground", new String[]{"ground"});
        sets.put("setBackgroundResource", new String[]{"ground"});
        sets.put("setClipToOutline", new String[]{"clip"});
        sets.put("setMaxLines", new String[]{"lines"});
        sets.put("setEllipsize", new String[]{"lines"});
        sets.put("setSingleLine", new String[]{"lines"});
        sets.put("setHyphenationFrequency", new String[]{"hyphenation"});
        sets.put("mark", new String[]{"key"});
        sets.put("markAsButton", new String[]{"role"});
        // A delegate's node: the role TalkBack reads, and whether it is checked (a choice of AirSettingRow).
        sets.put("setAccessibilityDelegate", new String[]{"role", "checked state"});
        sets.put("setClassName", new String[]{"role"});
        sets.put("setCheckable", new String[]{"checked state"});
        sets.put("setChecked", new String[]{"checked state"});
        // The LayoutParams and the handlers; setChosen and addSection are read among the parts. A tag marks a view
        // for the code (the line under a control, AirUi.lineUnder), not for a person.
        for (final String none : new String[]{"addView", "addSection", "setLayoutParams", "setMarginStart",
                                              "setMarginEnd", "setOnClickListener", "setChosen", "setTag"})
        {
            sets.put(none, new String[0]);
        }
        final Set<String> neverKept = new HashSet<>(Arrays.asList(
                "setImageResource", "setImageTintList", "setMax", "setProgress", "setProgressTintList",
                "setProgressBackgroundTintList", "setThumbTintList", "setOnSeekBarChangeListener", "setIndeterminate",
                "setIndeterminateTintList", "setOutlineProvider", "setRoundRect"));
        final Set<String> ofAGround = new HashSet<>(Arrays.asList("setShape", "setCornerRadius", "setStroke",
                                                                  "setColor"));
        final Pattern[] calls = {Pattern.compile("\\.((?:set|add)[A-Z]\\w*|mark\\w*)\\("),
                                 Pattern.compile("(?<![\\w.])((?:set|add)[A-Z]\\w*)\\(")};
        final Pattern style = Pattern.compile("R\\.style\\.(\\w+)");
        final Set<String> styles = new TreeSet<>();
        for (final String part : parts)
        {
            for (final Pattern call : calls)
            {
                final Matcher set = call.matcher(part);
                while (set.find())
                {
                    final String name = set.group(1);
                    assertTrue("a call on a view of " + screen + " that the drawing in place does not know: "
                               + name,
                               sets.containsKey(name) || neverKept.contains(name) || ofAGround.contains(name));
                    for (final String property : sets.getOrDefault(name, new String[0]))
                    {
                        assertTrue(name + " sets the " + property, compared.containsKey(property));
                    }
                }
            }
            final Matcher named = style.matcher(part);
            while (named.find())
            {
                styles.add(named.group(1).replace('_', '.'));
            }
        }
        return styles;
    }

    /**
     * KHANDAQ (APP-15 level 5g): a view of a warning that stays as the warnings are drawn again in place keeps its
     * handlers, so each handler of a warning's row takes the warning it acts on by its place as it is pressed, and none
     * holds a warning drawn before: on Your colours and on the screen of an import.
     */
    @Test
    public void no_handler_of_a_warning_holds_the_warning_drawn_before()
    {
        final Pattern handler = Pattern.compile("\\w+\\.(?:set\\w*(?:Listener|Delegate|Callback)|add\\w*(?:Listener|"
                                                + "Callback)|(?:replace|add)AccessibilityAction)\\(");
        for (final String name : new String[]{"AirColoursActivity.java", "AirAppearanceImportActivity.java"})
        {
            final String screen = read(JAVA + name);
            final String row = code(screen, "private View warningRow(@NonNull final AirColours.Line line, final int "
                                            + "place)");
            final List<String> handlers = new ArrayList<>();
            final Matcher set = handler.matcher(row);
            while (set.find())
            {
                handlers.add(row.substring(set.start(), closing(row, set.end() - 1) + 1));
            }
            assertEquals(name + ": every handler of a warning's row, by its place",
                         Arrays.asList("fix.setOnClickListener(v->fixAt(place))",
                                       "keep.setOnClickListener(v->keepAt(place))"), handlers);
            assertEquals(name + ": no other handler", 2, row.split("->", -1).length - 1);
            assertFalse(name + ": no class of a handler",
                        Pattern.compile("new[\\w.]*(?:Listener|Callback|Delegate|DelegateCompat)\\(").matcher(row)
                                .find());
            // Each takes the warning now in its place as it is pressed.
            for (final String method : new String[]{"private void fixAt(final int place)",
                                                    "private void keepAt(final int place)"})
            {
                assertTrue(name + ": " + method,
                           code(screen, method).startsWith("finalAirColours.Lineline=lineAt(place);"));
            }
            assertTrue(name + ": the warnings shown now", code(screen, "private AirColours.Line lineAt(final int "
                                                                       + "place)").contains(".lines()"));
        }
    }

    @Test
    public void chat_wallpaper_keeps_the_focus_through_every_drawing_of_its_screen()
    {
        final String screen = read(JAVA + "AirWallpaperActivity.java");
        final String flat = bare(screen);
        assertEquals("buildAt(AirFocusKeep.keys(AirFocusKeep.keyNow(findViewById(R.id.air_screen_root)),otherwise));",
                     code(screen, "private void build(@Nullable final String... otherwise)"));
        // KHANDAQ (APP-15 level 5h): the column drawn anew and laid in place, the focus given only where it moved.
        final String built = code(screen, "private void buildAt(@Nullable final String... focus)");
        assertInOrder(built, "finalViewscreen=findViewById(R.id.air_screen_root);",
                      "finalLinearLayoutdrawn=newLinearLayout(this);",
                      "AirScreenKit.addSection(drawn,null,null,preview,fit);", "drawChoice();",
                      "AirFocusKeep.redraw(column,drawn);", "preview=AirFocusKeep.standing(preview);fit=AirFocusKeep"
                                                            + ".standing(fit);tiles=AirFocusKeep.standing(tiles);",
                      "AirFocusKeep.restoreInPlace(screen,focus);");
        assertFalse("no part of the column drawn anew", built.contains("removeAllViews"));
        assertFalse("every section in the new drawing", built.contains("addSection(column,"));
        // The tiles and the lines drawn again on their own (a slider, a photo's work) keep it too, in place.
        assertEquals("finalViewscreen=findViewById(R.id.air_screen_root);finalStringheld=AirFocusKeep.keyNow(screen);"
                     + "drawChoice();AirFocusKeep.restoreInPlace(screen,held);",
                     code(screen, "private void showChoice()"));
        final String choice = code(screen, "private void drawChoice()");
        assertInOrder(choice, "onWallpaper(preview,model.written());", "showFit(lines);AirFocusKeep.redraw(fit,lines);",
                      "drawn.addView(tiles(),", "AirFocusKeep.redraw(tiles,drawn);showBar();");
        assertFalse("no line of the fit nor a tile drawn anew", choice.contains("removeAllViews"));
        // The value a slider shows is the one standing, an earlier drawing's when it read the same.
        assertTrue(flat.contains("AirFocusKeep.standing(value).setText(AirUi.isolatedValue(this,text));"));
        // The groups of the tiles and of the colours of Solid colour, and Your photo, only lay out their views.
        assertTrue(flat.contains("staticfinalclassGridextendsViewGroupimplementsAirFocusKeep.PlainGroup{"));
        assertTrue(bare(read(JAVA + "AirColoursActivity.java")).contains(
                "staticfinalclassFlowextendsViewGroupimplementsAirFocusKeep.PlainGroup{"));
        final String row = read(JAVA + "AirSettingRow.java");
        assertTrue(bare(row).contains("finalclassAirSettingRowextendsLinearLayoutimplementsAirFocusKeep.PlainGroup{"));
        // A row with a switch is never laid in place: its tap and what TalkBack reads of it hold its switch.
        assertEquals("returntoggle==null;", code(row, "public boolean plainNow()"));
        // A row that stays takes each view it holds again from its new drawing, then points its chevron as it stands.
        final String stood = code(row, "public void stoodFor(@NonNull final View fresh)");
        final Matcher held = Pattern.compile("private (?:LinearLayout|TextView|ImageView) (\\w+);").matcher(row);
        int views = 0;
        while (held.find())
        {
            final String part = held.group(1);
            assertTrue("AirSettingRow takes its " + part + " again from a new drawing",
                       stood.contains(part + "=AirFocusKeep.standing(drawn." + part + ");")
                       || stood.contains(part + "=drawn." + part + "!=null?AirFocusKeep.standing(drawn." + part
                                         + "):null;"));
            views++;
        }
        assertEquals("the views AirSettingRow holds", 9, views);
        assertTrue(stood.endsWith("dangerous=drawn.dangerous;dropdown=drawn.dropdown;pointChevron();"));
        assertEquals("changed(key,choice,()->null);",
                     code(screen, "private void changed(@NonNull final String key, @NonNull final Runnable choice)"));
        assertEquals("photoFailed=false;lastChosen=key;choice.run();build(key,then.get());",
                     code(screen, "private void changed(@NonNull final String key, @NonNull final Runnable choice,\n"));
        assertEquals("photoFailed=false;choice.run();build(lastChosen,chosenKey());",
                     code(screen, "private void barGoes(@NonNull final Runnable choice)"));
        // Every control carries its key; each choice names its own.
        assertTrue(flat.contains("finalStringkey=AirFocusKeep.key(KEY_TILE,index);grid.addView(AirFocusKeep.mark(tile("
                                 + "model.name(this,i),model.tile(i),i==chosen,()->changed(key,()->model.pickTile("
                                 + "index))),key));"));
        assertTrue(flat.contains("row.setOnClickListener(v->changed(KEY_PHOTO,model::pickHeldPhoto));}"
                                 + "AirFocusKeep.mark(row,KEY_PHOTO);"));
        assertTrue(flat.contains("()->changed(key,()->model.pickSwatch(index))),key));"));
        assertTrue(flat.contains("picked->changed(KEY_OTHER,()->model.pickOther(picked)))),KEY_OTHER));"));
        assertTrue(flat.contains("AirFocusKeep.mark(slider,KEY_SETTING+setting);"));
        assertTrue(flat.contains("another.setOnClickListener(v->openPicker(KEY_ANOTHER));"
                                 + "AirFocusKeep.mark(another,KEY_ANOTHER);"));
        // Set back, Reset and a Fix go with their choice: the focus to the wallpaper, or the colour, chosen then.
        assertTrue(flat.contains("setBack.setOnClickListener(v->changed(KEY_SET_BACK,model::setBack,this::chosenKey));"
                                 + "AirFocusKeep.mark(setBack,KEY_SET_BACK);"));
        assertTrue(flat.contains("reset.setOnClickListener(v->changed(KEY_RESET,model::reset,this::chosenKey));"
                                 + "AirFocusKeep.mark(reset,KEY_RESET);"));
        assertTrue(flat.contains("()->changed(KEY_FIX+side,()->model.pickFix(side),this::swatchKey),KEY_FIX+side)"));
        assertTrue(flat.contains("fix.setOnClickListener(v->onTap.run());AirFocusKeep.mark(fix,key);"));
        // Cancel and Apply go with the bar, also once Apply's file is written.
        assertTrue(flat.contains("cancel.setOnClickListener(v->barGoes(this::cancelChoice));"));
        assertTrue(code(screen, "private void apply()").endsWith("barGoes(model::apply);"));
        assertEquals("model.applied(pending,wrote);build(lastChosen,chosenKey());",
                     code(screen, "public void applied(@NonNull final AirWallpapers.Pending pending, final boolean "
                                  + "wrote)"));
        // The picker gives the focus back to the control that opened it, also when it is cancelled.
        assertTrue(code(screen, "private void openPicker(@NonNull final String from)").contains("pickedFrom=from;"));
        assertTrue(flat.contains("AirFocusKeep.restore(findViewById(R.id.air_screen_root),pickedFrom);return;}"
                                 + "work.pick(getContentResolver(),uri,KqPhotoPictures.screenLongest(this));"
                                 + "build(pickedFrom);"));
        assertEquals("photoFailed=false;model.pickPhoto(id,samples);build(pickedFrom);",
                     code(screen, "public void picked(@NonNull final String id, @NonNull final int[] samples)"));
        assertEquals("photoFailed=true;build(pickedFrom);", code(screen, "public void failed()"));
    }

    @Test
    public void sound_set_keeps_the_focus_on_the_set_picked()
    {
        final String screen = read(JAVA + "AirSoundSetActivity.java");
        assertInOrder(code(screen, "private void build(@Nullable final String... otherwise)"),
                      "finalViewscreen=findViewById(R.id.air_screen_root);",
                      "finalString[]focus=AirFocusKeep.keys(AirFocusKeep.keyNow(screen),otherwise);",
                      "column.removeAllViews();", "rows.add(AirFocusKeep.mark(row,KEY_PHONE));",
                      "rows.add(AirFocusKeep.mark(row,setKey(set)));", "AirFocusKeep.restore(screen,focus);");
        assertInOrder(code(screen, "private void pick(final String set, final boolean overPhoneSound)"),
                      "SoundChannels.setChanged(this,nm,set,variantsNow());", "build(setKey(set));",
                      "play(SoundChannels.setSoundUri(this,set));");
        assertEquals("return\"sound:\"+set;", code(screen, "static String setKey(@NonNull final String set)"));
    }

    @Test
    public void the_contract_is_written_with_the_settings()
    {
        final String settings = read("../../../docs/PARITY-settings.md");
        final int appearance = settings.indexOf("### Appearance");
        final int contract = settings.indexOf("**Where the focus stays", appearance);
        assertTrue(contract > appearance && contract < settings.indexOf("### Notifications"));
        final String words = settings.substring(contract, settings.indexOf("\n\n", contract));
        for (final String screen : new String[]{"Appearance", "Interface size", "Your colours", "Chat wallpaper",
                                                "Sound set", "the screen of an import", "1.5 s", "AppearanceFocusTest",
                                                "ImportFocusTest", "ColoursFocusTest", "WallpaperFocusTest",
                                                "WallpaperKeyboardFocusTest", "AppearanceFocusDeviceTest",
                                                "ColoursColumnFocusTest", "ColoursColumnKeyboardFocusTest"})
        {
            assertTrue(screen, words.contains(screen));
        }
        final int sounds = settings.indexOf("### Sounds");
        assertTrue("and under Sounds", settings.indexOf("Sound set keeps TalkBack's focus", sounds) > sounds
                                       && settings.indexOf("Sound set keeps TalkBack's focus", sounds)
                                          < settings.indexOf("### Privacy"));
        assertTrue(read("../../../docs/PARITY.md").contains("(`AirFocusKeep`"));
    }
}
