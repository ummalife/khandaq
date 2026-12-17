package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11 Chats; DIFFS.md W1, main's decisions 17.12.2026): the switches of Chats in the kit's groups,
 * one footnote per group instead of a line under each title. Group system messages alone on its card, its line
 * ("Who joined, left or changed their name") under the card; Hide emoji of living beings, Text formatting and Colored
 * names in groups on the next card, in the contract's order (docs/PARITY-settings.md, Chats), the line of Hide emoji
 * under it. The Groups heading of the kit stays out (PARITY rule 5, a product question).
 */
public class SettingsChatsKitTest
{
    @Test
    public void group_system_messages_has_its_line_under_its_card()
    {
        assertTrue(SettingsActivity.GeneralPreferenceFragment.lineUnderCard("conference_show_system_messages"));
        for (final String key : new String[]{"aec_active", "udp_enabled", "window_security", "orbot_enabled"})
        {
            assertFalse(key, SettingsActivity.GeneralPreferenceFragment.lineUnderCard(key));
        }
        final String settings = java("SettingsActivity.java");
        assertTrue(body(settings, "private void buildAirRows()").contains(
                "if (lineUnderCard(key) && preference instanceof TwoStatePreference) { addPlate(column, title, rows, "
                + "switchSummary((TwoStatePreference) preference)); rows.clear(); title = null; }"));
        assertTrue(body(settings, "private View switchRow(").contains(
                "row.detail(preference.getKey() != null && lineUnderCard(preference.getKey()) ? null "
                + ": switchSummary(preference));"));
        assertTrue(body(settings, "private static void addPlate(final LinearLayout column, @Nullable final CharSequence "
                                  + "title, final List<View> rows, @Nullable final CharSequence note)")
                           .contains("AirScreenKit.addSection(column, title, note,"));
    }

    @Test
    public void the_next_group_is_one_card_with_one_footnote()
    {
        final String tab = java("SettingsTabFragment.java");
        final String open = body(tab, "void openSection(final SettingsSection section)");
        final String chats = open.substring(open.indexOf("case CHATS:"), open.indexOf("break;", open.indexOf("case CHATS:")));
        assertTrue(chats.contains("AirScreenKit.addSection(sectionBottom, null, "
                                  + "getString(R.string.settings_hide_living_emoji_hint), "
                                  + "AirScreenKit.plateOf(context, livingBeingEmojiRow(context, prefs), "
                                  + "textFormattingRow(context, prefs), coloredNamesRow(context, prefs)));"));
        assertFalse(body(tab, "private AirSettingRow livingBeingEmojiRow(").contains(".detail("));
    }
}
