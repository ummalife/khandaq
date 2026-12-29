package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The edge under the header of an Air screen (stage 5, before the release): a form the keyboard lifts
 * slides under a drawn edge, as under the Air header and the conversation's and as the opaque navigation
 * bar on iOS. Redesign v2: the header of an Air screen is the kit's bar, a 64dp band of the surface over
 * the page's ground, and that change of ground is the edge, with no line; the first-launch and sign-in
 * pages keep an open header until their redesign. You and Settings, the two pages of the main screen
 * under its own header, closed it with a line until that header became the kit's bar as well (19.12.2026).
 */
public class AirHeaderRuleTest
{
    private static final String DIR = "src/main/";
    private static final String JAVA = "java/com/zoffcc/applications/trifa/";

    @Test
    public void the_header_is_a_band_of_the_surface_with_no_line_under_it() throws Exception
    {
        for (final String name : new String[]{"res/layout/air_screen.xml", "res/layout/air_long_text.xml"})
        {
            final String layout = read(name);
            final int toolbar = layout.indexOf("@+id/air_screen_toolbar");
            final int closed = layout.indexOf("/>", toolbar);
            assertTrue(name, toolbar > 0 && closed > toolbar);
            final String view = layout.substring(toolbar, closed);
            assertTrue(name, view.contains("android:background=\"?attr/kqSurface\""));
            assertTrue(name, view.contains("android:minHeight=\"@dimen/kq_size_bar_android\""));
            assertTrue(name + ": the way back stands in the middle of the bar",
                       view.contains("app:buttonGravity=\"center_vertical\""));
            assertFalse(name, layout.contains("air_screen_rule"));
            assertFalse(name, layout.contains("?attr/kqLine"));
        }
        final String frame = read(JAVA + "AirScreenActivity.java");
        assertTrue(frame.contains("toolbar.setTitleTextAppearance(this, R.style.TextAppearance_KQ_Air_BarTitle);"));
        assertFalse(frame.contains("air_screen_rule"));
        assertTrue("the system bars take the header's colour, also edge to edge", frame.contains(
                "final int ground = AirUi.color(this, headerRule() ? R.color.kq_surface : R.color.kq_bg);"));
        assertTrue(frame.contains("window.setStatusBarColor(ground);"));
        assertTrue(frame.contains("frame.setBackgroundColor(ground);"));
    }

    @Test
    public void every_screen_keeps_it_but_the_lock() throws Exception
    {
        final String frame = read(JAVA + "AirScreenActivity.java");
        assertTrue(frame.contains("if (!headerRule())\n        {\n            toolbar.setBackgroundColor("
                                  + "AirUi.color(this, R.color.kq_bg));"));
        final String pin = read(JAVA + "PinActivity.java");
        assertTrue(pin.contains("protected boolean headerRule()\n    {\n        return !isUnlockIntent();\n    }"));
        assertTrue("the lock's ground runs under the clear system bars",
                   pin.contains("findViewById(android.R.id.content).setBackgroundColor(ground);"));
        for (final String kept : new String[]{"AirFirstLaunchActivity", "AirIdReadyActivity", "CheckPasswordActivity",
                                              "AirUpdateRequiredActivity", "AirNewContactActivity",
                                              "AirNewGroupActivity",
                                              "AirNetworkActivity",
                                              "AirBlockedActivity", "AirGroupDossierActivity", "GroupInfoActivity",
                                              "GroupPeerInfoActivity", "ProfileDetailsActivity",
                                              "ChangePasswordActivity", "Aboutpage"})
        {
            final String source = read(JAVA + kept + ".java");
            assertTrue(kept, source.contains("extends AirScreenActivity"));
            assertFalse(kept, source.contains("headerRule()"));
            assertFalse(kept, source.contains("air_screen_toolbar"));
        }
    }

    /**
     * KHANDAQ (redesign v2, C02, C11): the header of the main screen over Settings and My profile is the kit's bar too,
     * a band of the surface with no line under it: over the list of Settings, on the same surface, as the top bar of
     * Chats over its list; over a section of Settings and over My profile the change of ground is its edge. Until
     * 19.12.2026 it stood on the page's ground and closed with main_header_rule, a seam over the list of Settings once
     * that lay on the surface (QA, 18.12.2026).
     */
    @Test
    public void the_main_header_over_settings_and_my_profile_is_a_band_of_the_surface_with_no_line() throws Exception
    {
        final String layout = read("res/layout/activity_main.xml");
        final int header = layout.indexOf("@+id/main_header_container");
        final int toolbar = layout.indexOf("@+id/toolbar", header);
        final int tabs = layout.indexOf("@layout/chat_list_filter_tabs", toolbar);
        final int closed = layout.indexOf("</LinearLayout>", tabs);
        assertTrue(header > 0 && toolbar > header && tabs > toolbar && closed > tabs);
        assertTrue(layout.substring(header, toolbar).contains("android:background=\"?attr/kqSurface\""));
        assertTrue(layout.substring(toolbar, layout.indexOf("/>", toolbar))
                         .contains("android:background=\"?attr/kqSurface\""));
        final String whole = layout.substring(header, closed);
        assertFalse(whole.contains("main_header_rule"));
        assertFalse(whole.contains("?attr/kqLine"));
        assertFalse(layout.contains("main_header_rule"));

        // In the palette in force, as the header is shown.
        final String main = read(JAVA + "MainActivity.java");
        final String shown = main.substring(main.indexOf("private void updateMainToolbarForTab("));
        assertTrue(shown.contains("final int bar = AirBars.colour(this, AirBars.BAR, R.color.kq_surface);\n"
                                  + "            header.setBackgroundColor(bar);"));
        assertTrue(shown.contains("toolbarView.setBackgroundColor(bar);"));
        assertFalse(shown.substring(0, shown.indexOf("applyMainSystemBars();")).contains("R.color.kq_bg"));

        // The header stands over You and Settings only: Air draws its own, and so do the pages of
        // Contacts and Calls (redesign v2, AirTabPage); every other screen lands on Air. The pages themselves draw no
        // line under it.
        assertTrue(main.contains("final int tabId = requestedTabId == R.id.bottom_nav_profile\n"
                                 + "                          || (asked != null && tabPages.get(asked) != null) ? requestedTabId"
                                 + " : R.id.main_screen_air;"));
        assertTrue(main.contains("final boolean air = tabId == R.id.main_screen_air || tabId == R.id.air_tab_contacts\n"
                                 + "                            || tabId == R.id.air_tab_calls;"));
        assertTrue(main.contains("header.setVisibility(air ? View.GONE : View.VISIBLE);"));
        for (final String page : new String[]{"MainActivity", "ProfileContentFragment", "AirYouScreen",
                                              "SettingsTabFragment"})
        {
            assertFalse(page, read(JAVA + page + ".java").contains("main_header_rule"));
        }
    }

    /**
     * KHANDAQ (redesign v2, X2 of the shots of W1): one size of the title on every page, the kit's: the bar of a
     * screen of its own, the header of Settings, its sections and My profile, and the pages of Contacts and Calls.
     */
    @Test
    public void every_page_has_one_size_of_its_title() throws Exception
    {
        final String bar = "android:textAppearance=\"@style/TextAppearance.KQ.Air.BarTitle\"";
        assertTrue(read("res/layout/main_toolbar_branding.xml").contains(bar));
        assertTrue(read("res/layout/air_contacts_page.xml").contains(bar));
        assertTrue(read("res/layout/air_calls_page.xml").contains(bar));
        assertTrue(read(JAVA + "AirScreenActivity.java").contains(
                "toolbar.setTitleTextAppearance(this, R.style.TextAppearance_KQ_Air_BarTitle);"));
        assertFalse(read("res/layout/main_toolbar_branding.xml").contains("TextAppearance.KQ.Heading"));
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + DIR + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
