package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (tester, Khandaq Testers 19.12.2026, 0.2.113; the owner's lock of 16.12: dark, no photo and no name): after
 * the code of the lock of level 2 the sign-in page stood about a second with the profile's tile and name over "Opening
 * the profile" (video: from 2.49 to 4.21 s, 1 s of it whole), and so did a profile that opens by itself. While the
 * profile opens the page shows the app's tile, as the lock does, and the bar saying it opens; its window names no
 * profile either.
 */
public class SignInOpeningTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_opening_page_shows_the_app_s_tile_and_no_profile()
    {
        final String page = ChatPinsTest.read(JAVA + "CheckPasswordActivity.java");
        final String opening = ChatPinsTest.bare(ChatPinsTest.body(page, "private void showOpening()"));
        assertTrue(opening, opening.contains("titleWindow(getString(R.string.air_signin_opening));addBrandTile();"));
        assertTrue(opening.contains("bar.setBusy(getString(R.string.air_signin_opening));"));
        for (final String profile : new String[]{"addPortrait(", "loadProfileName(", "nameView", "windowTitle(",
                                                 "profileName"})
        {
            assertFalse(profile, opening.contains(profile));
        }
        final String tile = ChatPinsTest.bare(ChatPinsTest.body(page, "private void addBrandTile()"));
        assertTrue(tile, tile.contains("tile.setImageResource(R.drawable.launch_tile_night);"));
        assertTrue(tile.contains("getResources().getDimensionPixelSize(R.dimen.air_brand_tile);"));
        assertTrue(tile.contains("tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        // The lock shows the same tile at the same size.
        final String lock = ChatPinsTest.read(JAVA + "PinActivity.java");
        assertTrue(lock.contains("tile.setImageResource(R.drawable.launch_tile_night);"));
        assertTrue(lock.contains("res.getDimensionPixelSize(R.dimen.air_brand_tile);"));
    }

    /** Both ways into it: the profile still logged in, and the key the lock of level 2 opened. */
    @Test
    public void both_ways_a_profile_opens_without_its_password_come_to_that_page()
    {
        final String page = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "CheckPasswordActivity.java"));
        final String unlock = ChatPinsTest.body(page, "privatevoidfinishUnlock(finalStringtry_password_hash)");
        assertTrue(unlock, unlock.contains("showOpening();"));
        assertTrue(page.contains("finishUnlock(PREF__DB_secrect_key__user_hash);"));
        assertTrue(page.contains("Log.i(TAG,\"auto_generated_password:true\");finishUnlock(key);"));
    }
}
