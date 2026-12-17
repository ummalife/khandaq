package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (redesign v2, the owner's decision of 16.12.2026): a page of a bottom tab of the main screen.
 *
 * <p>A page is an androidx {@code Fragment} with a public constructor without arguments that implements this. The host
 * ({@link MainActivity}) adds it once, under the tag of its tab ({@link AirTabs.Tab#tag}), and switches the tabs with
 * show and hide, so a page keeps its view, its scroll and its search while another tab shows. Its state goes in its
 * {@code onSaveInstanceState} and its arguments, never in static fields; a page given back hidden after a rebuild does
 * no work until {@link #onTabShown}. It draws its own top bar (its title a heading for TalkBack) and pads it for the
 * status bar; the host lays the tab bar and takes the navigation bar's inset. No read of the database in a row's
 * binding, no new storage, no service started for a hidden page, no window flags.
 */
interface AirTabPage
{
    /** The page is now on screen: chosen, the host back in the foreground, or given back as the current tab. */
    void onTabShown();

    /**
     * Another tab took its place, or the host left the foreground: stop what only a visible page needs and close its
     * menus and sheets.
     */
    void onTabHidden();

    /** Its tab tapped while it shows: back to the page's start (the top of its list). */
    default void onTabReselected()
    {
    }

    /** Back while it shows: true when the page took it (a search to close), false and the host goes to Chats. */
    default boolean onTabBack()
    {
        return false;
    }
}
