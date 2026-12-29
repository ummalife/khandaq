package org.khandaq.messenger.oldandroid;

import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;

import org.junit.Test;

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
}
