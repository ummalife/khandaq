package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 38): Check for updates shows its window again after the screen under it was made again. A phone
 * turned with the window up left About's old screen behind, and the window's dialog said it was showing over it;
 * UpdateFlow took that for a window up and showed none until the app was restarted. The window is AirSheet's, which
 * cannot be built in the unit tests, so its wiring is pinned on the sources, with the comments left out.
 */
public class AirUpdateWindowWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** A window over a screen that is gone is no window: UpdateFlow shows the next one. */
    @Test
    public void a_window_over_a_screen_that_is_gone_is_not_showing()
    {
        final String window = bare(read(JAVA + "AirUpdateWindow.java"));
        assertTrue(body(window, "booleanshowing()").contains(
                "return!activity.isFinishing()&&!activity.isDestroyed()&&sheet.dialog.isShowing();"));
    }

    /** Why Update is off stays beside it, under the notes that scroll (AirSheet.Frame). */
    @Test
    public void the_busy_line_stays_with_update()
    {
        final String window = bare(read(JAVA + "AirUpdateWindow.java"));
        final String shown = body(window, "staticAirUpdateWindowshow(finalActivityactivity,");
        assertInOrder(shown, "sheet.addToFoot(busyLine,R.dimen.kq_space_16);",
                      "window.update=sheet.verb(themed.getString(R.string.air_update_update),false,",
                      "sheet.otherVerb(themed.getString(R.string.air_update_later),");
        assertFalse(shown.contains("sheet.add(busyLine,"));
    }

    /** About keeps its screen through a turn and a keyboard, as the other screens of the app do. */
    @Test
    public void about_keeps_its_screen_when_the_phone_turns()
    {
        final Matcher about = Pattern.compile(
                "<activity[^>]*android:name=\"com\\.zoffcc\\.applications\\.trifa\\.Aboutpage\"[^>]*>")
                .matcher(read("src/main/AndroidManifest.xml"));
        assertTrue(about.find());
        assertTrue(about.group(), about.group().contains("android:configChanges=\"screenSize|locale|touchscreen|"
                                                         + "navigation|orientation|keyboard|keyboardHidden\""));
    }
}
