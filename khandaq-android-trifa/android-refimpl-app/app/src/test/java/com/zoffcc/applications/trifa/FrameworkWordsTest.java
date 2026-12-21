package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (09.12.2026; design/DESIGN.md, "Our words, not the system's"): our screens say our words, not the
 * platform's or a library's. Android has no words of its own in Tajik, Turkmen, Somali, Hausa, Pashto, Kurdish,
 * Sindhi, Uyghur and Yoruba, and for Punjabi only Gurmukhi ("pa", API 29 to 36), which Punjabi in Shahmukhi does not
 * take: its OK and Cancel were English there. So our dialogs take our strings, the pickers of a mute too, and the words of the
 * libraries our screens show stand in our strings where a library has none (values/strings_library.xml): uCrop, the
 * photo editor, has its words in 11 of our 37 languages, and Crop, Rotate and Scale in 9.
 */
public class FrameworkWordsTest
{
    private static final String JAVA = "src/main/java/";
    private static final String RES = "src/main/res/";
    private static final String LIBRARY = "strings_library.xml";
    /** The uCrop whose words UCROP_SHOWN lists; another version needs its words read again. */
    private static final String UCROP = "com.github.yalantis:ucrop:2.2.8";
    /**
     * uCrop 2.2.8's words a crop shows (its res/, read on 09.12.2026): the title, the tabs Crop, Rotate and Scale, the
     * check that ends a crop (its title, for TalkBack and a long press) and Original among the aspect ratios. Its other
     * two strings are not translatable and never shown.
     */
    private static final List<String> UCROP_SHOWN = Arrays.asList("ucrop_label_edit_photo", "ucrop_crop", "ucrop_rotate",
                                                                  "ucrop_scale", "ucrop_menu_crop",
                                                                  "ucrop_label_original");

    /** The words of libraries our screens show, by name, with the string of ours each stands in. */
    private static final Map<String, String> LIBRARY_WORDS = new LinkedHashMap<>();

    static
    {
        LIBRARY_WORDS.put("call_notification_answer_action", "air_call_answer");
        LIBRARY_WORDS.put("call_notification_answer_video_action", "air_call_answer_video");
        LIBRARY_WORDS.put("call_notification_decline_action", "air_call_decline");
        LIBRARY_WORDS.put("call_notification_incoming_text", "air_call_incoming");
        LIBRARY_WORDS.put("exo_controls_play_description", "circle_play");
        LIBRARY_WORDS.put("exo_controls_pause_description", "air_voice_pause");
        LIBRARY_WORDS.put("ucrop_label_edit_photo", "media_send_edit_photo");
        LIBRARY_WORDS.put("ucrop_crop", "photo_crop_crop");
        LIBRARY_WORDS.put("ucrop_rotate", "photo_crop_rotate");
        LIBRARY_WORDS.put("ucrop_scale", "air_wallpaper_scale");
        LIBRARY_WORDS.put("ucrop_menu_crop", "photo_crop_crop");
        LIBRARY_WORDS.put("ucrop_label_original", "photo_crop_original");
    }

    @Test
    public void no_screen_of_ours_says_the_platforms_words() throws IOException
    {
        final List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get(JAVA)))
        {
            for (final Path file : files.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList()))
            {
                final String[] lines = AppCompatWordsTest.read(file.toString()).split("\n", -1);
                for (int i = 0; i < lines.length; i++)
                {
                    if (lines[i].contains("android.R.string."))
                    {
                        found.add(file.getFileName() + ":" + (i + 1));
                    }
                }
            }
        }
        assertEquals(new ArrayList<String>(), found);
    }

    @Test
    public void the_pickers_of_a_mute_say_our_words_on_both_buttons() throws IOException
    {
        final String menu = AppCompatWordsTest.read(JAVA + "com/zoffcc/applications/trifa/ChatMuteMenu.java");
        final String date = section(menu, "private static void pickDate(", "\n    }\n");
        assertTrue(date.contains("date.setButton(DialogInterface.BUTTON_POSITIVE, context.getString(R.string.error_ok_button), date);"));
        assertTrue(date.contains("date.setButton(DialogInterface.BUTTON_NEGATIVE, context.getString(R.string.cancel), date);"));
        assertTrue(date.indexOf("BUTTON_NEGATIVE") < date.indexOf("date.show();"));
        final String time = section(menu, "private static void pickTime(", "\n    }\n");
        assertTrue(time.contains("time.setButton(DialogInterface.BUTTON_POSITIVE, context.getString(R.string.air_mute_picker_button), time);"));
        assertTrue(time.contains("time.setButton(DialogInterface.BUTTON_NEGATIVE, context.getString(R.string.cancel), time);"));
        assertTrue(time.indexOf("BUTTON_NEGATIVE") < time.indexOf("time.show();"));
    }

    /**
     * Every word of a library on our screens stands in a string of ours, which every language of the set has; the
     * Shahmukhi folder holds the same, so that the libraries' Gurmukhi "pa" does not take its place.
     */
    @Test
    public void the_libraries_words_on_our_screens_stand_in_our_strings() throws IOException
    {
        final Map<String, String> standing = references(RES + "values/" + LIBRARY);
        assertEquals(LIBRARY_WORDS, standing);
        // Each stands in ours in every language: none is a word of its own to translate.
        final Matcher untranslatable = Pattern.compile("<string name=\"([a-z_]+)\" translatable=\"false\">")
                                              .matcher(AppCompatWordsTest.read(RES + "values/" + LIBRARY));
        final List<String> names = new ArrayList<>();
        while (untranslatable.find())
        {
            names.add(untranslatable.group(1));
        }
        assertEquals(new ArrayList<>(LIBRARY_WORDS.keySet()), names);
        assertEquals(LIBRARY_WORDS, references(RES + "values-pa-rPK/" + LIBRARY));
        final List<String> missing = new ArrayList<>();
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String qualifier = AppLanguageList.QUALIFIERS[i];
            final String folder = "en".equals(AppLanguageList.LANGUAGES[i]) ? "values" : "values-" + qualifier;
            final String words = folderText(folder);
            for (final String ours : LIBRARY_WORDS.values())
            {
                if (!words.contains("<string name=\"" + ours + "\""))
                {
                    missing.add(folder + ": " + ours);
                }
            }
        }
        assertEquals(new ArrayList<String>(), missing);
    }

    /**
     * Both crops of the app are uCrop's: a photo's to send (PhotoCropActivity, from MediaSendPreviewActivity) and the
     * avatar's (AvatarCropActivity, on it). Each word of it they show stands in ours, so the 26 languages it lacks (28
     * for the tabs) say ours, not English; none of them sets a title of its own past the library's word.
     */
    @Test
    public void the_photo_editor_says_our_words_where_ucrop_has_none() throws IOException
    {
        assertTrue("uCrop changed: read its words again into UCROP_SHOWN",
                   AppCompatWordsTest.read("build.gradle").contains("implementation '" + UCROP + "'"));
        final Map<String, String> standing = references(RES + "values/" + LIBRARY);
        final Map<String, String> shahmukhi = references(RES + "values-pa-rPK/" + LIBRARY);
        final List<String> missing = new ArrayList<>();
        for (final String word : UCROP_SHOWN)
        {
            if (!LIBRARY_WORDS.containsKey(word) || !standing.containsKey(word) || !shahmukhi.containsKey(word))
            {
                missing.add(word);
            }
        }
        assertEquals(new ArrayList<String>(), missing);
        final String trifa = JAVA + "com/zoffcc/applications/trifa/";
        assertTrue(AppCompatWordsTest.read(trifa + "PhotoCropActivity.java")
                                     .contains("public class PhotoCropActivity extends UCropActivity"));
        assertTrue(AppCompatWordsTest.read(trifa + "AvatarCropActivity.java")
                                     .contains("public class AvatarCropActivity extends PhotoCropActivity"));
        assertTrue(AppCompatWordsTest.read(trifa + "MediaSendPreviewActivity.java")
                                     .contains("com.yalantis.ucrop.UCrop.of(source, dest)"));
        final List<String> titled = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get(JAVA)))
        {
            for (final Path file : files.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList()))
            {
                if (AppCompatWordsTest.read(file.toString()).contains("setToolbarTitle("))
                {
                    titled.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(new ArrayList<String>(), titled);
    }

    /** The names a file of strings gives and the strings of ours they refer to, in its order. */
    private static Map<String, String> references(final String path) throws IOException
    {
        final Map<String, String> found = new LinkedHashMap<>();
        if (!Files.isRegularFile(Paths.get(path)))
        {
            return found;
        }
        final Matcher entry = Pattern.compile("<string name=\"([a-z_]+)\"[^>]*>@string/([a-z_0-9]+)</string>")
                                     .matcher(AppCompatWordsTest.read(path));
        while (entry.find())
        {
            found.put(entry.group(1), entry.group(2));
        }
        return found;
    }

    /** Every file of strings of a resource folder, one after another. */
    private static String folderText(final String folder) throws IOException
    {
        final StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(Paths.get(RES + folder)))
        {
            for (final Path file : files.filter(p -> p.toString().endsWith(".xml")).sorted().collect(Collectors.toList()))
            {
                text.append(AppCompatWordsTest.read(file.toString()));
            }
        }
        return text.toString();
    }

    private static String section(final String source, final String start, final String end)
    {
        final int from = source.indexOf(start);
        assertTrue(start, from >= 0);
        final int to = source.indexOf(end, from);
        assertTrue(start, to > from);
        return source.substring(from, to);
    }
}
