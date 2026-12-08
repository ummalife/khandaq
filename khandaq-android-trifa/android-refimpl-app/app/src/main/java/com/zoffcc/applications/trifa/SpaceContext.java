package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import java.io.File;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): the base context of an activity or a service while the second
 * space runs (Spaces.wrap): its preferences, the folders of its database and its IOCipher container, its cache and its
 * external files are the space's, so the app's code reaches the space wherever it asks a context for them, the base
 * contexts it keeps included (MainActivity.context_s). Everything else is the context it wraps. Never made in a process
 * of the main space.
 */
final class SpaceContext extends ContextWrapper
{
    SpaceContext(final Context base)
    {
        super(base);
    }

    @Override
    public SharedPreferences getSharedPreferences(final String name, final int mode)
    {
        final SharedPreferences space = Spaces.preferences(name);
        return space != null ? space : super.getSharedPreferences(name, mode);
    }

    @Override
    public File getDir(final String name, final int mode)
    {
        final File space = Spaces.dir(getBaseContext(), name);
        return space != null ? space : super.getDir(name, mode);
    }

    @Override
    public File getCacheDir()
    {
        final File space = Spaces.cacheDir(getBaseContext());
        return space != null ? space : super.getCacheDir();
    }

    @Override
    public File getExternalFilesDir(final String type)
    {
        if (Spaces.liveId() == null)
        {
            return super.getExternalFilesDir(type);
        }
        // The space's own, or none: never the main space's when the phone gives the app no external files.
        return Spaces.externalFilesDir(getBaseContext(), type);
    }

    @Override
    public File[] getExternalFilesDirs(final String type)
    {
        if (Spaces.liveId() == null)
        {
            return super.getExternalFilesDirs(type);
        }
        final File space = Spaces.externalFilesDir(getBaseContext(), type);
        return space != null ? new File[]{space} : new File[0];
    }
}
