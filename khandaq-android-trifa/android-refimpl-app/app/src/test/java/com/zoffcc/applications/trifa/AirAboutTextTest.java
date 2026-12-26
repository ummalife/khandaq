package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Settings > About (redesign stage 5): the build string wraps only after its own hyphens, toxcore's
 * version reads as on iOS, and the page is built from the parts of Settings with the build details kept
 * to debug builds.
 */
public class AirAboutTextTest
{
    /** The zero-width space AirAboutText puts after a hyphen. */
    private static final String BREAK = String.valueOf((char) 0x200B);

    @Test
    public void the_build_string_may_break_after_each_hyphen()
    {
        assertEquals("1a2b-" + BREAK + "0c3-" + BREAK + "9f1-" + BREAK + "33-" + BREAK + "arm64-" + BREAK + "v8a",
                     AirAboutText.breakableAtSeparators("1a2b-0c3-9f1-33-arm64-v8a"));
        assertEquals("????-" + BREAK + "000-" + BREAK + "000-" + BREAK + "33-" + BREAK + "x86_64",
                     AirAboutText.breakableAtSeparators("????-000-000-33-x86_64"));
    }

    @Test
    public void a_value_without_a_hyphen_or_ending_in_one_is_left_alone()
    {
        assertEquals("0.2.45", AirAboutText.breakableAtSeparators("0.2.45"));
        assertEquals("????????", AirAboutText.breakableAtSeparators("????????"));
        assertEquals("x86_64", AirAboutText.breakableAtSeparators("x86_64"));
        assertEquals("abc-", AirAboutText.breakableAtSeparators("abc-"));
        assertEquals("", AirAboutText.breakableAtSeparators(""));
        assertEquals("", AirAboutText.breakableAtSeparators(null));
    }

    @Test
    public void taking_the_breaks_out_gives_the_build_string_back()
    {
        final String build = "1a2b-0c3-9f1-35-armeabi-v7a";
        assertEquals(build, AirAboutText.breakableAtSeparators(build).replace(BREAK, ""));
    }

    @Test
    public void toxcore_version_reads_as_on_ios()
    {
        assertEquals("0.2.21", AirAboutText.toxcoreVersion(0, 2, 21));
        assertEquals("1.0.0", AirAboutText.toxcoreVersion(1, 0, 0));
    }

    @Test
    public void the_page_is_built_from_the_settings_parts_and_keeps_the_debug_gate() throws Exception
    {
        final String page = read("Aboutpage.java");
        assertTrue(page.contains("extends AirScreenActivity"));
        assertTrue(page.contains("AirScreenKit.addSection("));
        assertTrue(page.contains("if (BuildConfig.DEBUG)"));
        assertTrue(page.contains("AirAboutText.breakableAtSeparators("));
        assertFalse(page.contains("R.layout.activity_about"));
        assertFalse(page.contains("tg_chat_"));
        assertFalse(page.contains("setAllCaps"));
        assertFalse(page.contains("DEBUG_TAP_COUNT"));
    }

    /**
     * KHANDAQ (redesign v2, C11 About; DIFFS.md W1, main's decisions 17.12.2026): the kit's block of the app on top,
     * its icon (Khandaq Community's tile, the app's icon) at the hero tile's side and its name; then the kit's card of
     * glyph rows with the links the app has: Check for updates (refresh-cw) with its switch where the copy checks,
     * and no card where it does not. What is Tox is no row of it since G-21 (26.12.2026), as iOS never had it.
     * The kit's Source code has no address in the app: not drawn. Every other row stays.
     */
    @Test
    public void the_page_opens_with_the_kits_block_and_card_of_links() throws Exception
    {
        final String page = SettingsParitySource.java("Aboutpage.java");
        final String create = SettingsParitySource.body(page, "protected void onCreate(");
        final String[] order = {"addAppBlock();", "addLinkSection();", "addVersionSections();", "addLegalSection();",
                                "addDebugSection();"};
        int at = -1;
        for (final String step : order)
        {
            final int next = create.indexOf(step);
            assertTrue(step, next > at);
            at = next;
        }
        final String block = SettingsParitySource.body(page, "private void addAppBlock()");
        assertTrue(block.contains("getDimensionPixelSize(R.dimen.kq_size_hero_tile);"));
        assertTrue(block.contains("logo.showCommunityLogo();"));
        assertTrue(block.contains("AirScreenKit.pageTitle(this, getString(R.string.app_name));"));
        assertTrue(block.contains("name.setTextDirection(View.TEXT_DIRECTION_LTR);"));
        final String links = SettingsParitySource.body(page, "private void addLinkSection()");
        assertFalse(page.contains("Aboutpage_6"));
        assertFalse(page.contains("TOX_INFO_URL"));
        assertTrue(links.contains("final LinearLayout plate = AirScreenKit.plate(this); addUpdateRows(plate); "
                                  + "if (plate.getChildCount() > 0) { "
                                  + "AirScreenKit.addSection(column, null, null, plate); }"));
        final String updates = SettingsParitySource.body(page, "private void addUpdateRows(final LinearLayout plate)");
        assertTrue(updates.contains("if (!check.supported()) { return; }"));
        assertTrue(updates.contains(".icon(R.drawable.kq_ic_refresh_cw);"));
        assertTrue(updates.contains("auto.withSwitch(check.auto(), (button, on) -> check.setAuto(on));"));
        // The licences keep their card with the licence note; What is Tox is in no card any more.
        final String legal = SettingsParitySource.body(page, "private void addLegalSection()");
        assertFalse(legal.contains("Aboutpage_6"));
        assertTrue(legal.contains("getString(R.string.Aboutpage_license), AirScreenKit.plateOf(this, licences));"));
        assertFalse("no address for the source code", page.contains("SOURCE"));
        // The site, the owner and the licences with the kit's glyphs of a link.
        assertTrue(page.contains("getString(R.string.Aboutpage_website), true) .icon(R.drawable.kq_ic_globe);"));
        assertTrue(page.contains("getString(R.string.about_credit_owner), true) .icon(R.drawable.kq_ic_user_round);"));
        assertTrue(page.contains("getString(R.string.Aboutpage_opensource), true) .icon(R.drawable.kq_ic_file_text);"));
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
