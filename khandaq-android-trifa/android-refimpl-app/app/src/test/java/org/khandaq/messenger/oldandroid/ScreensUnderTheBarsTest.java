package org.khandaq.messenger.oldandroid;

import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.junit.Test;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import androidx.core.graphics.Insets;
import androidx.core.view.ScrollingView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * KHANDAQ (21.12.2026): Android 15 and later draw the window of an app like ours behind the clock and the buttons of
 * the system, and each screen keeps clear of them itself. uCrop's own, in which a photo to send was cropped, did not:
 * its X and its check lay under the clock. No such Android runs here, so the bars are laid over each screen by hand.
 */
@Config(sdk = 34)
public class ScreensUnderTheBarsTest extends OnOldAndroid
{
    private static final int CLOCK = 48;
    private static final int BUTTONS = 96;
    /**
     * Opened and not looked at: a call hides the bars, LinkActivity shows nothing, and no button, menu or link of the
     * app leads to the others any more.
     */
    private static final Set<String> LEFT_OUT = new HashSet<>(Arrays.asList(
            "CallingActivity", "AirCallStageHarnessActivity", "LinkActivity", "AddPrivateGroupActivity",
            "AddPublicGroupActivity", "JoinPublicGroupActivity", "SelectLanguageActivity", "ImageviewerActivity",
            "TrifaSetPatternActivity", "TrifaCheckPatternActivity"));

    @Test
    public void nothing_read_or_pressed_lies_under_the_bars_of_the_system() throws Exception
    {
        start(null, "en-US");
        final Map<String, Throwable> failed = new TreeMap<>();
        for (final ComponentInfo info : ours(PackageManager.GET_ACTIVITIES))
        {
            final String name = info.name.substring(info.name.lastIndexOf('.') + 1);
            if (name.equals("AirColoursActivity"))
            {
                continue; // It cannot stand here: EveryScreenTest says why.
            }
            final Screen screen = new Screen(intentOf(info.name));
            final View decor = screen.activity().getWindow().getDecorView();
            WindowCompat.setDecorFitsSystemWindows(screen.activity().getWindow(), false);
            idle(300);
            ViewCompat.dispatchApplyWindowInsets(decor, new WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, CLOCK, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, BUTTONS)).build());
            idle(300);
            final List<String> under = new ArrayList<>();
            look(decor, decor.getHeight(), false, under);
            if (!under.isEmpty() && !LEFT_OUT.contains(name))
            {
                failed.put(name, new AssertionError(under.toString()));
            }
            screen.close();
        }
        none(failed);
    }

    /** Words and buttons under the clock, and under the system's buttons unless a list or a page scrolls them there. */
    private static void look(final View view, final int height, final boolean scrolled, final List<String> under)
    {
        final Rect seen = new Rect();
        if (!view.isShown() || !view.getGlobalVisibleRect(seen))
        {
            return;
        }
        final boolean words = view instanceof TextView && ((TextView) view).length() > 0;
        if ((words || (view instanceof ImageView && view.isClickable()))
            && (seen.top < CLOCK || (!scrolled && seen.bottom > height - BUTTONS)))
        {
            under.add(seen.toShortString() + " " + (words ? ((TextView) view).getText() : view));
        }
        if (view instanceof ViewGroup)
        {
            final boolean scrolls = scrolled || view instanceof ScrollingView || view instanceof ScrollView
                                    || view instanceof AbsListView;
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                look(((ViewGroup) view).getChildAt(i), height, scrolls, under);
            }
        }
    }
}
