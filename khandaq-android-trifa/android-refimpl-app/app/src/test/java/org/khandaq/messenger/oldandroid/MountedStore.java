package org.khandaq.messenger.oldandroid;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import info.guardianproject.iocipher.VirtualFileSystem;

/**
 * KHANDAQ (SYS-03): the encrypted store, which has no native library here, mounted while {@link #mounted} says so: the
 * profile is open in the process, as the first screen asks it (StartMainActivityWrapper.route).
 */
@Implements(value = VirtualFileSystem.class, isInAndroidSdk = false)
public class MountedStore
{
    static volatile boolean mounted;

    @Implementation
    protected boolean isMounted()
    {
        return mounted;
    }
}
