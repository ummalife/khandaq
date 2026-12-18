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
 * KHANDAQ (inbox #220): at a start the main screen draws its layout while the database still opens on a thread of its
 * own (MainActivity.onCreate, ProfileStore.open), for a second on a slow phone, and only then sets up Air
 * (setupBottomNavigation). The old tabs (Contacts, Chats, Settings, Profile) and the old header were visible in the
 * layout until then: every start showed them for a moment. They are gone from the start now, and what those frames
 * show is the launcher's waiting picture (splash_bg), which goes once Air is set up.
 */
public class StartWithoutOldTabsTest
{
    private static final String MAIN = "res/layout/activity_main.xml";

    @Test
    public void the_old_tabs_and_header_are_gone_before_anything_runs() throws IOException
    {
        final String layout = read(MAIN);
        assertTrue(openTag(layout, "@+id/bottom_navigation").contains("android:visibility=\"gone\""));
        assertTrue(openTag(layout, "@+id/main_header_container").contains("android:visibility=\"gone\""));
    }

    @Test
    public void the_waiting_picture_of_the_launcher_covers_the_screen_until_it_is_set_up() throws IOException
    {
        final String layout = read(MAIN);
        final String cover = openTag(layout, "@+id/main_start_cover");
        assertTrue(cover.contains("android:layout_width=\"match_parent\""));
        assertTrue(cover.contains("android:layout_height=\"match_parent\""));
        assertTrue(cover.contains("android:background=\"@drawable/splash_bg\""));
        assertFalse("it shows from the start", cover.contains("android:visibility"));
        // The last child of the root is drawn over the others.
        final int after = layout.indexOf("/>", layout.indexOf("@+id/main_start_cover"));
        assertEquals("</RelativeLayout>", layout.substring(after + 2).trim());
        // The same picture the launcher's window has.
        assertTrue(read("res/values/styles.xml").contains(
                "<item name=\"android:windowBackground\">@drawable/splash_bg</item>"));
    }

    @Test
    public void setting_up_the_main_screen_takes_the_cover_away_and_keeps_the_tabs_gone() throws IOException
    {
        final String source = read("java/com/zoffcc/applications/trifa/MainActivity.java");
        final int at = source.indexOf("private void setupBottomNavigation(final Bundle savedInstanceState)");
        assertTrue(at >= 0);
        final String setup = source.substring(at, source.indexOf("\n    }\n", at));
        assertTrue(setup.contains("bottomNavigationView.setVisibility(View.GONE);"));
        assertTrue(setup.contains("findViewById(R.id.main_start_cover)"));
        assertTrue(setup.contains("startCover.post(() -> hideStartCover(startCover));"));
        // KHANDAQ (launch, 18.12.2026): it fades over the main screen, which takes touches at once, and goes.
        final int hide = source.indexOf("static void hideStartCover(@NonNull final View startCover)");
        assertTrue(hide >= 0);
        final String fade = source.substring(hide, source.indexOf("\n    }\n", hide));
        assertTrue(fade.contains("startCover.setClickable(false);"));
        assertTrue(fade.contains(".alpha(0f)"));
        assertTrue(fade.contains("R.integer.kq_dur_layout"));
        assertTrue(fade.contains("AirUi.reducedMotion()"));
        assertTrue(fade.contains(".withEndAction(() -> startCover.setVisibility(View.GONE))"));
        // After the tabs' transaction, which is posted first.
        assertTrue(setup.indexOf("startCover.post(") > setup.indexOf(".commitAllowingStateLoss();"));
        // And onCreateContinue sets the screen up on every path it takes.
        final int create = source.indexOf("private void onCreateContinue(final Bundle savedInstanceState)");
        final String cont = source.substring(create, source.indexOf("setupBottomNavigation(savedInstanceState);", create));
        assertFalse(cont.contains("return;"));
    }

    /** The opening tag of the view with that id, from the `<` before it to its first `>`. */
    private static String openTag(final String layout, final String id)
    {
        final int at = layout.indexOf("android:id=\"" + id + "\"");
        assertTrue(id, at >= 0);
        return layout.substring(layout.lastIndexOf('<', at), layout.indexOf('>', at) + 1);
    }

    private static String read(final String path) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/", "app/src/main/"})
        {
            final File file = new File(root + path);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
