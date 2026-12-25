package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds v2, 30.11): where the vibration setting (docs/SOUNDS.md, rules 12 and 13) is loaded and read: once
 * per process from the old switch, the same way for the app and the push handler, by the ringer mode of each
 * notification, and the row in Settings, Sounds. Pinned in the source as the other wiring tests do.
 */
public class VibrationWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void every_process_loads_the_setting_and_follows_it()
    {
        final String app = flat(code("MainApplication.java"));
        assertTrue(app.indexOf("KhandaqVibration.load(sp);") > app.indexOf("SoundSet.load(sp);"));
        assertTrue(app.contains("if (KhandaqVibration.concerns(key)) { KhandaqVibration.load(sharedPreferences); }"));
        // The running app reads it the one way, no longer the old boolean with two defaults: in AppSettings, as the
        // main screen starts and each time it comes back (docs/DESIGN-start-without-screen.md, commit 2).
        final String main = code("MainActivity.java");
        final String reads = code("AppSettings.java");
        assertEquals(2, count(main, "AppSettings.load(this, settings);"));
        assertEquals(1, count(reads, "KhandaqVibration.load(settings);"));
        assertFalse(main.contains("KhandaqVibration.load("));
        assertFalse(main.contains("PREF__notification_vibrate = settings.getBoolean("));
        assertFalse(reads.contains("PREF__notification_vibrate"));
    }

    @Test
    public void each_notification_vibrates_by_the_setting_and_the_ringer_of_its_moment()
    {
        final String notifications = flat(code("HelperMsgNotification.java"));
        assertTrue(notifications.contains("final boolean vibrate_now = KhandaqVibration.vibratesNow(context_s);"));
        assertTrue(notifications.contains("PREF__notification_sound, vibrate_now, chat_key, nf_title, chat_sound));"));
        assertTrue(notifications.contains("|| (vibrate_now && !ChatSound.NONE.equals(chat_sound))"));
        assertTrue(notifications.contains("KhandaqVibration.variants(KhandaqVibration.setting));"));
        assertFalse(notifications.contains("PREF__notification_vibrate"));
        final String push = flat(code("PushPreviewReceiver.java"));
        assertTrue(push.contains("final boolean vibrate = KhandaqVibration.vibratesNow(context);"));
        assertFalse(push.contains("notifications_new_message_vibrate"));
        assertFalse(code("AirSoundSetActivity.java").contains("PREF__notification_vibrate"));
    }

    @Test
    public void settings_hold_vibration_between_the_sound_set_and_sounds_in_chat_and_the_channels_follow()
    {
        final String settings = flat(code("SettingsTabFragment.java"));
        // KHANDAQ (redesign v2, C11): Sounds in chat after them, on its own card.
        assertTrue(settings.contains("AirScreenKit.plateOf(context, soundSetRow, vibrationRow(context, prefs))); "
                                     + "AirScreenKit.addSection(sectionTop, null, "
                                     + "getString(R.string.air_settings_chat_sounds_note), "
                                     + "AirScreenKit.plateOf(context, chatSounds));"));
        final String row = flat(body(code("SettingsTabFragment.java"),
                                     "private AirSettingRow vibrationRow(final Context context, final SharedPreferences prefs)"));
        final int before = row.indexOf("KhandaqVibration.variants(KhandaqVibration.setting);");
        final int choose = row.indexOf("KhandaqVibration.choose(prefs, chosen);");
        final int follow = row.indexOf("SoundChannels.vibrationChanged(context, nm, SoundSet.chosen, "
                                       + "KhandaqVibration.variants(chosen), before);");
        assertTrue(before > 0 && before < choose && choose < follow);
    }

    @Test
    public void the_words_are_there_in_all_four_languages()
    {
        final String[] names = {"air_vibration", "air_vibration_always", "air_vibration_silent", "air_vibration_never"};
        final String[][] expected = {
                {"values", "Vibration", "Always", "Only in silent mode", "Never"},
                {"values-ru", "Вибрация", "Всегда", "Только в беззвучном режиме", "Никогда"},
                {"values-ar", "الاهتزاز", "دائمًا", "في الوضع الصامت فقط", "أبدًا"},
                {"values-zh-rCN", "振动", "始终", "仅在静音模式下", "从不"},
        };
        for (final String[] language : expected)
        {
            final String strings = read("src/main/res/" + language[0] + "/strings_air.xml");
            for (int i = 0; i < names.length; i++)
            {
                final Matcher found = Pattern.compile("<string name=\"" + names[i] + "\">([^<]*)</string>").matcher(
                        strings);
                assertTrue(language[0] + " " + names[i], found.find());
                assertEquals(language[0] + " " + names[i], language[i + 1], found.group(1));
            }
        }
    }

    // ---- helpers ----

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    private static File file(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }
}
