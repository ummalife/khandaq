package org.khandaq.messenger.oldandroid;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowActivity;

/**
 * KHANDAQ (21.12.2026): counts how often the app's screens ask to be made again. One opened from nothing, with the look
 * and the language it was started with, has no reason to ask: asking at each start was the flicker of Android 8 to 12
 * (#1874).
 */
@Implements(className = "com.zoffcc.applications.trifa.KqActivity", isInAndroidSdk = false)
public class CountedRemakes extends ShadowActivity
{
    static int asked;

    @Implementation
    protected void recreate()
    {
        asked++;
    }
}
