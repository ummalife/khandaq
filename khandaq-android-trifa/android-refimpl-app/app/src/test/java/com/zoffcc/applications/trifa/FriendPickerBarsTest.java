package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.view.Window;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (21.12.2026): the contact picker of Invite and of a new call (FriendSelectSingleActivity) is a list activity,
 * so the frame of the app's screens (AirScreenActivity) does not style its window: the theme put the surface under the
 * status bar and left the navigation bar black, in the light theme too. Both stand on the ground of the page now, and
 * their icons can be read on it, by the one rule of the frame (AirScreenActivity.styleBars).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class FriendPickerBarsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int GROUND = 0xFF336699;

    @Rule
    public final Screens screens = new Screens();

    private void bothBarsStandOnTheGround(final boolean lightTheme)
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        AirScreenActivity.styleBars(screen, GROUND);
        final Window window = screen.getWindow();
        assertEquals(GROUND, window.getStatusBarColor());
        assertEquals(GROUND, window.getNavigationBarColor());
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        assertEquals(lightTheme, bars.isAppearanceLightStatusBars());
        assertEquals(lightTheme, bars.isAppearanceLightNavigationBars());
    }

    @Test
    public void both_bars_stand_on_the_ground_with_dark_icons_in_the_light_theme()
    {
        bothBarsStandOnTheGround(true);
    }

    @Test
    @Config(qualifiers = "night")
    public void both_bars_stand_on_the_ground_with_light_icons_in_the_dark_theme()
    {
        bothBarsStandOnTheGround(false);
    }

    @Test
    public void the_picker_and_the_frame_of_the_screens_have_one_rule()
    {
        final String picker = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "FriendSelectSingleActivity.java"), "protected void onCreate("));
        ChatPinsTest.assertInOrder(picker,
                                   "getWindow().setBackgroundDrawable(newColorDrawable(AirUi.color(this,"
                                   + "R.color.kq_bg)));",
                                   "setContentView(page(",
                                   "AirScreenActivity.styleBars(this,AirUi.color(this,R.color.kq_bg));");
        final String frame = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "AirScreenActivity.java"), "private void styleWindow()"));
        assertTrue(frame.contains("styleBars(this,ground);"));
    }
}
