package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0): how long ago a person was seen ("5 min ago", "3 h ago", "2 d ago") is a counted text
 * in every language, as on iOS, so a language with forms by number (Bosnian, Ukrainian, Arabic) can give them.
 * PluralResourcesTest holds the categories and the arguments of each language.
 */
public class ReachPluralsTest
{
    private static final String[] KEYS = {"air_reach_minutes", "air_reach_hours", "air_reach_days"};

    @Test
    public void minutes_hours_and_days_away_are_counted_in_every_language()
    {
        for (final String folder : LANGUAGES)
        {
            final String strings = read(RES + folder + "/strings_air.xml");
            for (final String key : KEYS)
            {
                assertTrue(folder + " " + key, strings.contains("<plurals name=\"" + key + "\">"));
                assertFalse(folder + " " + key, strings.contains("<string name=\"" + key + "\">"));
            }
        }
        final String away = body(java("AirUi.java"), "static String awayText(final Context context, final long secondsAgo)");
        assertTrue(away.contains("context.getResources().getQuantityString(R.plurals.air_reach_minutes, amount, amount)"));
        assertTrue(away.contains("context.getResources().getQuantityString(R.plurals.air_reach_hours, amount, amount)"));
        assertTrue(away.contains("context.getResources().getQuantityString(R.plurals.air_reach_days, amount, amount)"));
    }
}
