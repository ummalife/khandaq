package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.MESSAGE_ARRIVED;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.MESSAGE_SENT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, CNT-11, NOT-09): your own status on the phone, as on the desktop. Status on My profile, under
 * the status line, picks Online, Away or Busy; it is kept on this device and given to Tox whenever Tox is up. Nothing
 * sets Away by itself. While Busy, with "Sound while Busy" (Settings, Notifications) off, messages come without a
 * sound, as the desktop keeps its chat sounds.
 */
public class OwnStatusTest
{
    @After
    public void restore()
    {
        OwnStatus.keep(new MemoryPreferences(), OwnStatus.ONLINE);
    }

    @Test
    public void the_status_picked_is_kept_and_read_back_and_unknown_values_are_online()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        assertEquals(OwnStatus.BUSY, OwnStatus.keep(prefs, OwnStatus.BUSY));
        assertEquals(OwnStatus.BUSY, prefs.getInt(OwnStatus.PREF_STATUS, -1));
        assertEquals(OwnStatus.BUSY, OwnStatus.chosen());

        OwnStatus.keep(new MemoryPreferences(), OwnStatus.ONLINE);
        OwnStatus.load(prefs);
        assertEquals(OwnStatus.BUSY, OwnStatus.chosen());

        assertEquals(OwnStatus.ONLINE, OwnStatus.keep(prefs, 7));
        assertEquals(OwnStatus.ONLINE, OwnStatus.of(-1));
        assertEquals(OwnStatus.AWAY, OwnStatus.of(OwnStatus.AWAY));
    }

    @Test
    public void busy_without_sound_while_busy_silences_messages_and_only_then()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        OwnStatus.load(prefs);
        OwnStatus.keep(prefs, OwnStatus.BUSY);
        assertTrue(OwnStatus.silencesMessages(null));
        OwnStatus.setBusySound(prefs, true);
        assertFalse(OwnStatus.silencesMessages(null));
        assertTrue((Boolean) prefs.getAll().get(OwnStatus.PREF_BUSY_SOUND));
        OwnStatus.setBusySound(prefs, false);
        OwnStatus.keep(prefs, OwnStatus.AWAY);
        assertFalse(OwnStatus.silencesMessages(null));
        OwnStatus.keep(prefs, OwnStatus.ONLINE);
        assertFalse(OwnStatus.silencesMessages(null));
    }

    @Test
    public void busy_quiet_keeps_message_in_the_notification_and_message_out_without_a_sound()
    {
        final long now = 600_000L;
        final SoundPolicy.Facts open = new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true).nowMs(now);
        final SoundPolicy.Facts away = new SoundPolicy.Facts().systemNotification(true).nowMs(now);
        assertEquals(SoundPolicy.Sound.MESSAGE_IN, SoundPolicy.decide(MESSAGE_ARRIVED, open));
        assertEquals(SoundPolicy.Sound.NOTIFICATION, SoundPolicy.decide(MESSAGE_ARRIVED, away));
        assertEquals(SoundPolicy.Sound.MESSAGE_OUT, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts()));

        assertEquals(SoundPolicy.Sound.NONE, SoundPolicy.decide(MESSAGE_ARRIVED, open.busyQuiet(true)));
        assertEquals(SoundPolicy.Sound.NONE, SoundPolicy.decide(MESSAGE_ARRIVED, away.busyQuiet(true)));
        assertEquals(SoundPolicy.Sound.NONE,
                     SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts().busyQuiet(true)));
    }

    @Test
    public void my_profile_shows_the_row_under_the_status_line_and_tox_gets_the_status_at_its_start()
    {
        final String page = java("AirYouScreen.java");
        assertTrue(page.contains("statusRow, AirScreenKit.plateOf(context, ownStatusRow));"));
        assertTrue(page.contains("ownStatusRow.setOnClickListener(v -> actions.chooseStatus());"));
        assertTrue(body(page, "void bindOwnStatus(final int status)").contains("OwnStatus.words(status)"));

        final String choose = body(java("ProfileContentFragment.java"), "public void chooseStatus()");
        // Registry C10 (19.12.2026): the kit's sheet of choice rows (ProfileKitSheetsTest), the one held checked.
        assertTrue(choose, choose.contains(".asChoice();"));
        assertTrue(choose, choose.contains("row.setChosen(status == held);"));
        assertTrue(choose, choose.contains("OwnStatus.choose("));
        assertTrue(choose, choose.contains("you.bindOwnStatus(OwnStatus.chosen());"));

        final String service = java("TrifaToxService.java");
        final int started = service.indexOf("is_tox_started = true;");
        final int given = service.indexOf("OwnStatus.toxStarted(getApplicationContext());");
        assertTrue(started > 0 && given > started);
        // No Away by itself on a phone.
        assertFalse(java("OwnStatus.java").contains("idle"));
    }

    @Test
    public void notifications_have_sound_while_busy_and_every_sound_reads_it()
    {
        final String settings = java("SettingsTabFragment.java");
        assertTrue(settings.contains("OwnStatus.setBusySound(prefs, checked)"));
        assertTrue(settings.contains(
                "AirScreenKit.plateOf(context, sound, busySound)"));
        final String sounds = java("KhandaqSounds.java");
        assertEquals(2, sounds.split("busyQuiet\\(OwnStatus\\.silencesMessages\\(context\\)\\)", -1).length - 1);
    }

    @Test
    public void the_words_speak_all_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_you_own_status", "air_you_own_status_online",
                                                  "air_you_own_status_away", "air_you_own_status_busy",
                                                  "air_settings_busy_sound", "air_settings_busy_sound_note"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
        }
        assertEquals("В сети", string("values-ru", "air_you_own_status_online"));
        assertEquals("Отошёл", string("values-ru", "air_you_own_status_away"));
        assertEquals("Занят", string("values-ru", "air_you_own_status_busy"));
    }
}
