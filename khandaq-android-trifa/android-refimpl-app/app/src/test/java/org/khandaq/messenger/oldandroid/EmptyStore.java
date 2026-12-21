package org.khandaq.messenger.oldandroid;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import info.guardianproject.iocipher.File;

/** KHANDAQ (21.12.2026): the encrypted store without its native library: every folder of it is there and empty. */
@Implements(value = File.class, isInAndroidSdk = false)
public class EmptyStore
{
    @Implementation
    protected File[] listFiles()
    {
        return new File[0];
    }
}
