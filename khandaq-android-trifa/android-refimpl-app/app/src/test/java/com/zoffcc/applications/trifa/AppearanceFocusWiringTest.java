package com.zoffcc.applications.trifa;

import org.junit.Test;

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
        assertInOrder(code(screen, "private void buildAt(@Nullable final String... focus)"),
                      "finalViewscreen=findViewById(R.id.air_screen_root);", "column.removeAllViews();",
                      "showWarnings();", "AirFocusKeep.restore(screen,focus);");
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
        // A warning's Fix and Keep go with it: the focus to the warning now in its place.
        assertTrue(flat.contains("model.fix(line);lastChosen=chosenKey(line.first().seed);"
                                 + "buildAt(warningPlace(place));"));
        assertTrue(flat.contains("model.keep(line);showWarnings();AirFocusKeep.restore(findViewById(R.id.air_screen_"
                                 + "root),warningPlace(place));"));
        assertTrue(flat.contains("AirFocusKeep.mark(words,AirFocusKeep.key(KEY_WARNING,place));"));
        // The warnings the fixes worked out apart are drawn again under a focus that stays.
        assertInOrder(flat, "if(!isDestroyed()&&model.take(job)){",
                      "finalStringheld=AirFocusKeep.keyNow(screen);showWarnings();AirFocusKeep.restore(screen,held);");
    }

    @Test
    public void the_screen_of_an_import_keeps_the_focus_on_its_warnings()
    {
        final String screen = read(JAVA + "AirAppearanceImportActivity.java");
        final String flat = bare(screen);
        // The preview carries its key, and each part of a warning its own, by the warning's place among them.
        assertTrue("the preview", flat.contains("returnAirFocusKeep.mark(card,KEY_PREVIEW);"));
        assertTrue("each by its place", flat.contains("warnings.addView(warningRow(line,place++),"
                                                      + "AirScreenKit.matchWidth());"));
        assertTrue("its words", flat.contains("AirFocusKeep.mark(words,AirFocusKeep.key(KEY_WARNING,place));"));
        assertTrue("its Fix", flat.contains("fix.setOnClickListener(v->fixed(line,place));AirFocusKeep.mark(fix,"
                                            + "AirFocusKeep.key(KEY_WARNING,place)+\":fix\");"));
        assertTrue("its Keep", flat.contains("colours.keep(line);}showWarnings();focusAt(place);});AirFocusKeep.mark("
                                             + "keep,AirFocusKeep.key(KEY_WARNING,place)+\":keep\");"));
        // A warning's Fix and Keep go with it: the focus to the warning now in its place, else to the preview.
        assertEquals("if(colours==null||look==null){return;}colours.fix(line);look=KqExchange.withCustom(look,"
                     + "colours.base,colours.light(),colours.dark());build();focusAt(place);",
                     code(screen, "private void fixed(@NonNull final AirColours.Line line, final int place)"));
        assertEquals("finalStringwarning=AirFocusKeep.key(KEY_WARNING,place);returnnewString[]{warning,warning+"
                     + "\":fix\",warning+\":keep\",KEY_PREVIEW};",
                     code(screen, "private static String[] warningPlace(final int place)"));
        // While the fixes are worked out a keyboard's focus waits for the Fix of the warning in that place.
        assertEquals("finalString[]keys=warningPlace(place);focusWaits=colours!=null&&!colours.fixesKnown()?keys:"
                     + "null;AirFocusKeep.restore(findViewById(R.id.air_screen_root),keys);",
                     code(screen, "private void focusAt(final int place)"));
        // The warnings drawn again as their fixes come keep the focus where it stands, and bring a keyboard's that
        // waits to the Fix.
        assertInOrder(flat, "if(!isDestroyed()&&model==colours&&model.take(job)){",
                      "finalStringheld=AirFocusKeep.keyNow(screen);finalString[]waits=focusWaits;focusWaits=null;"
                      + "showWarnings();AirFocusKeep.restore(screen,waits!=null&&Arrays.asList(waits).contains(held)"
                      + "?waits:AirFocusKeep.keys(held));");
    }

    @Test
    public void chat_wallpaper_keeps_the_focus_through_every_drawing_of_its_screen()
    {
        final String screen = read(JAVA + "AirWallpaperActivity.java");
        final String flat = bare(screen);
        assertEquals("buildAt(AirFocusKeep.keys(AirFocusKeep.keyNow(findViewById(R.id.air_screen_root)),otherwise));",
                     code(screen, "private void build(@Nullable final String... otherwise)"));
        assertInOrder(code(screen, "private void buildAt(@Nullable final String... focus)"),
                      "finalViewscreen=findViewById(R.id.air_screen_root);", "column.removeAllViews();",
                      "drawChoice();", "AirFocusKeep.restore(screen,focus);");
        // The tiles and the lines drawn again on their own (a slider, a photo's work) keep it too.
        assertEquals("finalViewscreen=findViewById(R.id.air_screen_root);finalStringheld=AirFocusKeep.keyNow(screen);"
                     + "drawChoice();AirFocusKeep.restore(screen,held);", code(screen, "private void showChoice()"));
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
                                                "ImportFocusTest", "AppearanceFocusDeviceTest"})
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
