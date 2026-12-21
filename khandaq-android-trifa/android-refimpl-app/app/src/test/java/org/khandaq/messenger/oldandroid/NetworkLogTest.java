package org.khandaq.messenger.oldandroid;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.khandaq.messenger.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Google Play's reports, 21.12.2026): the log for support with as much in it as it holds. A view whose text can
 * be selected lays all of it out on the main thread, and a phone with Android 15 did not answer for longer than the
 * system waits.
 */
public class NetworkLogTest extends OnOldAndroid
{
    private static final int LINES = 500;
    private static final int LONG = 400;
    /** NetworkDiagnosticsLog.ON_SCREEN of the log and of the snapshot, and the lines over and under them. */
    private static final int MOST = 2 * 4000 + 200;

    @Test
    public void a_long_log_is_not_laid_out_whole()
    {
        start(null, "en-US");
        OldAndroidProfile.fillNetworkLog(LINES, LONG);
        final Screen screen;
        final TextView shown;
        synchronized (OldAndroidProfile.nodeReader())
        {
            // Read here, on the main thread, it would be shown by now.
            screen = new Screen(OldAndroidProfile.networkLog(app()));
            shown = screen.activity().findViewById(R.id.network_diag_text);
            assertEquals("the node is read on the main thread", "", shown.getText().toString());
        }
        screen.await("the log", () -> shown.length() > 0);
        final String text = shown.getText().toString();
        assertTrue(text, text.contains(" line " + LINES + "\n") && text.contains("HAVE_INTERNET="));
        assertTrue("the text can be selected", shown.isTextSelectable());
        assertTrue("characters in one view: " + longest(screen.activity().getWindow().getDecorView()),
                   longest(screen.activity().getWindow().getDecorView()) <= MOST);
        screen.leaveAndComeBack();
        screen.close();
    }

    private static int longest(final View view)
    {
        int most = view instanceof TextView ? ((TextView) view).length() : 0;
        if (view instanceof ViewGroup)
        {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            {
                most = Math.max(most, longest(((ViewGroup) view).getChildAt(i)));
            }
        }
        return most;
    }
}
