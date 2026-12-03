/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.engine.cache.DiskCache;
import com.bumptech.glide.load.engine.cache.DiskCacheAdapter;
import com.bumptech.glide.module.AppGlideModule;

import java.io.File;

@GlideModule
public final class MyGlideModule extends AppGlideModule
{
    private static final String TAG = "trifa.MyGlideModule";

    /**
     * KHANDAQ (task 18, X1): pictures stay in Glide's memory only. Most of what Glide draws here comes from the
     * encrypted store, and nothing of it is written out decoded. With no disk cache Glide decodes from the source
     * whenever a picture is not in memory, whatever DiskCacheStrategy a call site asks for.
     */
    @Override
    public void applyOptions(Context context, GlideBuilder builder)
    {
        builder.setDiskCache(new DiskCacheAdapter.Factory());
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final Thread cleaner = new Thread(() -> removeOldDiskCache(app), "glide-old-disk-cache");
        cleaner.setDaemon(true);
        cleaner.start();
    }

    /**
     * The folder where an earlier version's Glide kept its disk cache. Removed at every start of Glide, which costs one
     * check once it is gone.
     */
    static File oldDiskCacheDir(Context context)
    {
        final File cacheDir = context.getCacheDir();
        return cacheDir == null ? null : new File(cacheDir, DiskCache.Factory.DEFAULT_DISK_CACHE_DIR);
    }

    static void removeOldDiskCache(Context context)
    {
        final File dir = oldDiskCacheDir(context);
        if (dir != null && dir.exists())
        {
            final boolean removed = deleteTree(dir);
            Log.i(TAG, "removeOldDiskCache:removed=" + removed);
        }
    }

    private static boolean deleteTree(File f)
    {
        boolean ok = true;
        // A link is removed as itself; what it points to is not ours to delete.
        final boolean link = java.nio.file.Files.isSymbolicLink(f.toPath());
        final File[] children = (!link && f.isDirectory()) ? f.listFiles() : null;
        if (children != null)
        {
            for (File child : children)
            {
                ok &= deleteTree(child);
            }
        }
        return f.delete() && ok;
    }

    @Override
    public void registerComponents(Context context, Glide glide, Registry registry)
    {
        super.registerComponents(context, glide, registry);
        Log.i(TAG, "registerComponents");
        //
        // -- old: migrate away from this --
        registry.prepend(info.guardianproject.iocipher.File.class, java.io.FileInputStream.class,
                         new com.zoffcc.applications.trifa.FileLoader2.StreamFactory());
        // -- old: migrate away from this --
        //
        // -- new --
        registry.prepend(info.guardianproject.iocipher.FileInputStream.class, java.io.InputStream.class,
                         new GlideVFSLoader.Factory());
        // -- new --
    }

    // Disable manifest parsing to avoid adding similar modules twice.
    @Override
    public boolean isManifestParsingEnabled()
    {
        Log.i(TAG, "isManifestParsingEnabled");
        return false;
    }
}