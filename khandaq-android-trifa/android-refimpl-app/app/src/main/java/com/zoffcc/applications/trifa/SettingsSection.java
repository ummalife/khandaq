package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * KHANDAQ (task 19C, G-28): the sections of Settings, in the order every client lists them (design/DESIGN.md, "Settings
 * on the phone"). Each opens a screen of its own; Debugging is a section only in debug builds.
 * KHANDAQ (redesign v2, C11): each with the kit's glyph, and in the kit's groups, which the list sets apart by gaps:
 * Appearance (and the language) | Notifications, Sounds | Privacy, Chats, Data and storage, Calls | Profile transfer,
 * Network, Startup | Help, About; Debugging by itself after them.
 */
enum SettingsSection
{
    APPEARANCE(R.string.air_settings_appearance, R.drawable.kq_ic_palette, 0),
    NOTIFICATIONS(R.string.air_settings_notifications, R.drawable.kq_ic_bell, 1),
    SOUNDS(R.string.air_settings_sounds, R.drawable.kq_ic_volume_2, 1),
    PRIVACY(R.string.air_privacy_title, R.drawable.kq_ic_lock_keyhole, 2),
    CHATS(R.string.air_pref_section_chats, R.drawable.kq_ic_message_circle, 2),
    DATA_AND_STORAGE(R.string.air_settings_data_storage, R.drawable.kq_ic_hard_drive, 2),
    CALLS(R.string.air_settings_calls, R.drawable.kq_ic_phone, 2),
    PROFILE_TRANSFER(R.string.air_settings_transfer, R.drawable.kq_ic_arrow_left_right, 3),
    NETWORK(R.string.air_settings_network, R.drawable.kq_ic_network, 3),
    STARTUP(R.string.air_settings_startup, R.drawable.kq_ic_power, 3),
    HELP(R.string.air_settings_help, R.drawable.kq_ic_circle_help, 4),
    ABOUT(R.string.air_settings_about, R.drawable.kq_ic_info, 4),
    DEBUGGING(R.string.air_settings_debug, R.drawable.kq_ic_code_xml, 5);

    /** The section's name: its row in Settings and the title over its screen. */
    @StringRes
    final int title;
    /** The glyph at the leading side of its row. */
    @DrawableRes
    final int icon;
    /** The group of the list it stands in, counted from the top. */
    final int group;

    SettingsSection(@StringRes final int title, @DrawableRes final int icon, final int group)
    {
        this.title = title;
        this.icon = icon;
        this.group = group;
    }

    /**
     * The sections Settings lists, in order: all of them, but Debugging only in a debug build and those the open space
     * has (inThisSpace).
     */
    static List<SettingsSection> listed(final boolean debugBuild)
    {
        final List<SettingsSection> sections = new ArrayList<>();
        for (final SettingsSection section : values())
        {
            if ((section != DEBUGGING || debugBuild) && section.inThisSpace())
            {
                sections.add(section);
            }
        }
        return sections;
    }

    /** The sections Settings lists, in their groups: {@link #listed} cut where the group changes. */
    static List<List<SettingsSection>> groups(final boolean debugBuild)
    {
        final List<List<SettingsSection>> groups = new ArrayList<>();
        List<SettingsSection> group = null;
        for (final SettingsSection section : listed(debugBuild))
        {
            if (group == null || group.get(0).group != section.group)
            {
                group = new ArrayList<>();
                groups.add(group);
            }
            group.add(section);
        }
        return groups;
    }

    /**
     * The section of a name kept by {@link #name()}, null for none, for one this version does not have and for one the
     * open space has not (inThisSpace).
     */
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
                return section.inThisSpace() ? section : null;
            }
        }
        return null;
    }

    /**
     * KHANDAQ (S2; docs/DESIGN-spaces.md 3.3): whether the open space has this section: the second space has no Profile
     * transfer, as on iOS and the desktop, since the file of its profile would carry the space's contacts out of it.
     */
    boolean inThisSpace()
    {
        return (this != PROFILE_TRANSFER) || !Spaces.secondLive();
    }
}
