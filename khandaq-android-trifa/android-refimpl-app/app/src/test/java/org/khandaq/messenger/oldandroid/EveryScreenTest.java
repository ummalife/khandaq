package org.khandaq.messenger.oldandroid;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.robolectric.Shadows;

import java.util.Map;
import java.util.TreeMap;

/** KHANDAQ (21.12.2026): each screen of the manifest, with an empty intent but for the few that need more. */
public class EveryScreenTest extends OnOldAndroid
{
    /** A fault every screen has is seen on a few; the rest would only take the time and the memory of the run. */
    private static final int ENOUGH = 5;

    @Test
    public void every_screen_of_the_manifest_opens() throws Exception
    {
        start("ar", "en-US");
        final Map<String, Throwable> failed = new TreeMap<>();
        for (final ComponentInfo info : ours(PackageManager.GET_ACTIVITIES))
        {
            if (info.name.endsWith(".AirColoursActivity") && Build.VERSION.SDK_INT > Build.VERSION_CODES.O_MR1)
            {
                // Its preview stands in another configuration (KqPalette.Themed): from Android 9 on Robolectric loses
                // the theme a context is made in that way, a phone does not.
                continue;
            }
            try
            {
                final Screen screen = new Screen(intentOf(info.name));
                screen.draw();
                screen.leaveAndComeBack();
                screen.close();
            }
            catch (Throwable t)
            {
                failed.put(info.name, t);
                if (failed.size() == ENOUGH)
                {
                    break;
                }
            }
        }
        none(failed);
    }

    /** An empty intent, or what a screen cannot do without: the app opens it with nothing else. */
    private static Intent intentOf(final String name) throws ClassNotFoundException
    {
        final Class<?> type = Class.forName(name);
        switch (type.getSimpleName())
        {
            case "GroupMessageListActivity":
                return OldAndroidProfile.chatOfGroup(app());
            case "ConferenceAudioActivity":
            case "ConferenceMessageListActivity":
                return new Intent(app(), type).putExtra("conf_id", "ab");
            case "ImageviewerActivity":
                return new Intent(app(), type).putExtra("image_filename", "/photo.jpg");
            case "CallingActivity":
                // A call that comes to a locked phone; Robolectric cannot unlock one that is open.
                Shadows.shadowOf((KeyguardManager) app().getSystemService(Context.KEYGUARD_SERVICE))
                       .setKeyguardLocked(true);
                return new Intent(app(), type);
            default:
                return new Intent(app(), type);
        }
    }
}
