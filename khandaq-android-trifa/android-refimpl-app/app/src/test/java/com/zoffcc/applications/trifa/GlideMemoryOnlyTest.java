package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.engine.cache.DiskCache;
import com.bumptech.glide.signature.ObjectKey;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, X1): what Glide draws stays in its memory. Its disk cache keeps nothing, and the folder where an
 * earlier version kept one is removed.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GlideMemoryOnlyTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static DiskCache.Factory diskCacheFactoryOf(final GlideBuilder builder) throws Exception
    {
        final Field field = GlideBuilder.class.getDeclaredField("diskCacheFactory");
        field.setAccessible(true);
        return (DiskCache.Factory) field.get(builder);
    }

    private static void write(final File file, final String text) throws IOException
    {
        final File parent = file.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    public void glide_keeps_nothing_on_disk() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final GlideBuilder builder = new GlideBuilder();
        new MyGlideModule().applyOptions(context, builder);

        // Without a factory of ours Glide builds its default disk cache in the app's cache folder.
        final DiskCache.Factory factory = diskCacheFactoryOf(builder);
        assertNotNull("Glide is left with its default disk cache", factory);

        final DiskCache cache = factory.build();
        final ObjectKey key = new ObjectKey("a picture of the encrypted store");
        final boolean[] written = {false};
        cache.put(key, file ->
        {
            written[0] = true;
            try
            {
                write(file, "decoded");
            }
            catch (IOException e)
            {
                return false;
            }
            return true;
        });
        assertFalse("the disk cache asked for the picture's bytes", written[0]);
        assertNull("the disk cache hands back a file", cache.get(key));
    }

    @Test
    public void the_disk_cache_of_an_earlier_version_is_removed() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final File old = new File(context.getCacheDir(), DiskCache.Factory.DEFAULT_DISK_CACHE_DIR);
        write(new File(old, "journal"), "libcore.io.DiskLruCache");
        write(new File(old, "0f1e2d3c.0"), "decoded");
        write(new File(new File(old, "nested"), "1a2b.0"), "decoded");
        final File other = new File(context.getCacheDir(), "other.tmp");
        write(other, "not Glide's");

        assertEquals(old, MyGlideModule.oldDiskCacheDir(context));
        MyGlideModule.removeOldDiskCache(context);

        assertFalse("the old disk cache is still there", old.exists());
        assertTrue("something else of the cache folder went with it", other.isFile());

        // Once it is gone, a start of Glide finds nothing to do.
        MyGlideModule.removeOldDiskCache(context);
        assertFalse(old.exists());
    }
}
