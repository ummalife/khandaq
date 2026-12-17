package com.zoffcc.applications.trifa;

import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, the owner's decision of 16.12.2026, COORDINATION.md 13a): the bottom tabs of the main screen
 * and the page of each, in the order the bar shows them: Chats, Contacts, Calls, Settings.
 *
 * <p>{@link #create} is the one place a page comes in: the owner of a page adds its line there in its own commit
 * ({@code case CALLS: return new <its page>();}), its page an {@link AirTabPage}. A tab whose page has not landed
 * returns null, and the bar does not show it (no empty tab).
 */
final class AirTabs
{
    enum Tab
    {
        CHATS("chats", "tab_air", R.id.main_screen_air, R.string.tab_chats, R.drawable.kq_ic_messages_square),
        CONTACTS("contacts", "air_tab_contacts", R.id.air_tab_contacts, R.string.tab_contacts,
                 R.drawable.kq_ic_contact_round),
        CALLS("calls", "air_tab_calls", R.id.air_tab_calls, R.string.air_settings_calls, R.drawable.kq_ic_phone),
        SETTINGS("settings", "tab_settings", R.id.bottom_nav_settings, R.string.tab_settings,
                 R.drawable.kq_ic_settings);

        /** The name the host keeps the current tab by, across a rebuild of the activity. */
        @NonNull
        final String key;
        /** The tag of its page in the FragmentManager: Chats and Settings keep the tags of the screens before. */
        @NonNull
        final String tag;
        /** Its id among the screens of the main screen (MainActivity.currentMainTab). */
        @IdRes
        final int id;
        @StringRes
        final int label;
        @DrawableRes
        final int icon;

        Tab(@NonNull final String key, @NonNull final String tag, @IdRes final int id, @StringRes final int label,
            @DrawableRes final int icon)
        {
            this.key = key;
            this.tag = tag;
            this.id = id;
            this.label = label;
            this.icon = icon;
        }

        /** The tab of that name, or null for a name of no tab (a state saved by another build). */
        @Nullable
        static Tab named(@Nullable final String key)
        {
            for (final Tab tab : values())
            {
                if (tab.key.equals(key))
                {
                    return tab;
                }
            }
            return null;
        }

        /** The tab of that main-screen id, or null for a screen that is no tab (My profile, the old tabs). */
        @Nullable
        static Tab ofId(@IdRes final int id)
        {
            for (final Tab tab : values())
            {
                if (tab.id == id)
                {
                    return tab;
                }
            }
            return null;
        }
    }

    private AirTabs()
    {
    }

    /**
     * KHANDAQ (redesign v2, W7): where Back and the up arrow of My profile go: the tab it was opened from ({@code from},
     * Settings from its card, Chats from the photo at the top of Chats), Chats when it was opened from none.
     */
    @IdRes
    static int backFromProfile(@Nullable final Tab from)
    {
        return (from != null) ? from.id : Tab.CHATS.id;
    }

    /** A new page for the tab, or null while its page has not landed. */
    @Nullable
    static Fragment create(@NonNull final Tab tab)
    {
        switch (tab)
        {
            case CHATS:
                return new AirFragment();
            case CONTACTS:
                return new AirContactsPage();
            case CALLS:
                return new AirCallsPage();
            case SETTINGS:
                return new SettingsTabFragment();
            default:
                return null;
        }
    }
}
