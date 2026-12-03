package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * KHANDAQ (task 19C, G-28): the sections of Settings, in the order every client lists them (design/DESIGN.md, "Settings
 * on the phone"). Each opens a screen of its own; Debugging is a section only in debug builds.
 */
enum SettingsSection
{
    APPEARANCE(R.string.air_settings_appearance),
    NOTIFICATIONS(R.string.air_settings_notifications),
    SOUNDS(R.string.air_settings_sounds),
    PRIVACY(R.string.air_privacy_title),
    CHATS(R.string.air_pref_section_chats),
    DATA_AND_STORAGE(R.string.air_settings_data_storage),
    CALLS(R.string.air_settings_calls),
    PROFILE_TRANSFER(R.string.air_settings_transfer),
    NETWORK(R.string.air_settings_network),
    STARTUP(R.string.air_settings_startup),
    HELP(R.string.air_settings_help),
    ABOUT(R.string.air_settings_about),
    DEBUGGING(R.string.air_settings_debug);

    /** The section's name: its row in Settings and the title over its screen. */
    @StringRes
    final int title;

    SettingsSection(@StringRes final int title)
    {
        this.title = title;
    }

    /** The sections Settings lists, in order: all of them, but Debugging only in a debug build. */
    static List<SettingsSection> listed(final boolean debugBuild)
    {
        final List<SettingsSection> sections = new ArrayList<>();
        for (final SettingsSection section : values())
        {
            if (section != DEBUGGING || debugBuild)
            {
                sections.add(section);
            }
        }
        return sections;
    }

    /** The section of a name kept by {@link #name()}, null for none or one this version does not have. */
    @Nullable
    static SettingsSection named(@Nullable final String name)
    {
        if (name == null)
        {
            return null;
        }
        for (final SettingsSection section : values())
        {
            if (section.name().equals(name))
            {
                return section;
            }
        }
        return null;
    }
}
