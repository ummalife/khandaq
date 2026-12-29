package org.khandaq.messenger.oldandroid;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 56, APP-15 level 5): a preview of colours is drawn in a context of a side of its own
 * (KqPalette.Themed), whose resources are made for that side. Its theme starts as a copy of its screen's, and on
 * Android 9 the copy kept only the platform's attributes: neither Your colours nor the screen of an import opened on a
 * phone. Here the screen of an import, opened from a link of a person's colours, shows its preview and its rows, and
 * every context of a side resolves each attribute its screen resolves. Your colours opens in EveryScreenTest.
 */
public class PreviewThemeTest extends OnOldAndroid
{
    @Test
    public void the_preview_of_an_import_opens_in_the_theme_of_its_screen()
    {
        start(null, "en-US");
        final Screen screen = new Screen(OldAndroidProfile.importOfColours(app()));
        screen.await("the preview of the look and its rows", () -> OldAndroidProfile.previewShown(screen.activity()));
        assertEquals("what a context of a side does not resolve of its screen", "[]",
                     OldAndroidProfile.unresolvedOnItsSide(screen.activity()).toString());
        screen.draw();
        screen.leaveAndComeBack();
        screen.close();
    }
}
