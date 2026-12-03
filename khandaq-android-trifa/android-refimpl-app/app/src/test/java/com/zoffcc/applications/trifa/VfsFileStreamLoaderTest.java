package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.bumptech.glide.Priority;
import com.bumptech.glide.Registry;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.signature.ObjectKey;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, X1b): Glide reads a file of the encrypted store as a stream of it. The store is a folder of plain
 * files here (the JVM has no IOCipher), reached through the loader's {@link VfsFileStreamLoader.Store}.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class VfsFileStreamLoaderTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** The plain files standing for the store, and every read the loader asks of them. */
    private final class PlainStore implements VfsFileStreamLoader.Store
    {
        final List<Integer> asked = new ArrayList<>();
        final List<InputStream> opened = new ArrayList<>();
        boolean closed;

        File plain(info.guardianproject.iocipher.File file)
        {
            return new File(folder.getRoot(), file.getName());
        }

        @Override
        public long length(info.guardianproject.iocipher.File file)
        {
            return plain(file).length();
        }

        @Override
        public InputStream open(info.guardianproject.iocipher.File file) throws IOException
        {
            final InputStream in = new FilterInputStream(new FileInputStream(plain(file)))
            {
                @Override
                public int read() throws IOException
                {
                    asked.add(1);
                    return super.read();
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException
                {
                    asked.add(len);
                    return super.read(b, off, len);
                }

                @Override
                public void close() throws IOException
                {
                    closed = true;
                    super.close();
                }
            };
            opened.add(in);
            return in;
        }
    }

    /** Takes what the fetcher hands over, and looks at the app's folders while the stream is open. */
    private static final class Taken implements DataFetcher.DataCallback<InputStream>
    {
        InputStream data;
        Exception failure;
        Runnable whileOpen;

        @Override
        public void onDataReady(InputStream data)
        {
            this.data = data;
            if (whileOpen != null)
            {
                whileOpen.run();
            }
        }

        @Override
        public void onLoadFailed(Exception e)
        {
            failure = e;
        }
    }

    private static byte[] bytes(final int n)
    {
        final byte[] b = new byte[n];
        for (int i = 0; i < n; i++)
        {
            b[i] = (byte) (i * 131 + (i >> 8));
        }
        return b;
    }

    /** Every file under the folders where the app keeps anything of its own, the store's tmpdir among them. */
    private static TreeSet<String> appFiles(final Context context)
    {
        final TreeSet<String> found = new TreeSet<>();
        for (File root : new File[]{context.getCacheDir(), context.getExternalCacheDir(), context.getFilesDir(),
                context.getExternalFilesDir(null), context.getCodeCacheDir()})
        {
            list(root, found);
        }
        return found;
    }

    private static void list(final File f, final TreeSet<String> found)
    {
        if (f == null || !f.exists())
        {
            return;
        }
        final File[] children = f.listFiles();
        if (children == null)
        {
            found.add(f.getAbsolutePath() + ":" + f.length());
            return;
        }
        for (File child : children)
        {
            list(child, found);
        }
    }

    /** Reads it as decoders do: a header in small pieces, then the rest. */
    private static byte[] readLikeADecoder(final InputStream in) throws IOException
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < 12; i++)
        {
            final int b = in.read();
            if (b < 0)
            {
                return out.toByteArray();
            }
            out.write(b);
        }
        final byte[] small = new byte[16];
        for (int i = 0; i < 8; i++)
        {
            final int n = in.read(small, 0, small.length);
            if (n < 0)
            {
                return out.toByteArray();
            }
            out.write(small, 0, n);
        }
        final byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) >= 0)
        {
            out.write(chunk, 0, n);
        }
        return out.toByteArray();
    }

    private Taken load(final PlainStore store, final info.guardianproject.iocipher.File file, final Runnable whileOpen)
    {
        final ModelLoader<info.guardianproject.iocipher.File, InputStream> loader =
                new VfsFileStreamLoader.Factory(store).build(null);
        assertTrue(loader.handles(file));
        final ModelLoader.LoadData<InputStream> data = loader.buildLoadData(file, 320, 320, new Options());
        assertNotNull(data);
        final Taken taken = new Taken();
        taken.whileOpen = whileOpen;
        data.fetcher.loadData(Priority.NORMAL, taken);
        return taken;
    }

    @Test
    public void files_of_the_store_are_read_by_the_streaming_loader()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Registry registry = new Registry();
        new MyGlideModule().registerComponents(context, null, registry);

        final List<ModelLoader<info.guardianproject.iocipher.File, ?>> loaders =
                registry.getModelLoaders(new info.guardianproject.iocipher.File("/chat/photo.jpg"));
        assertFalse(loaders.isEmpty());
        assertTrue("a file of the store goes to " + loaders.get(0).getClass().getName(),
                   loaders.get(0) instanceof VfsFileStreamLoader);
        for (ModelLoader<info.guardianproject.iocipher.File, ?> loader : loaders)
        {
            assertFalse("a loader that copies the file out is still registered: " + loader.getClass().getName(),
                        loader.getClass().getSimpleName().equals("FileLoader2"));
        }
    }

    @Test
    public void the_loader_gives_the_bytes_of_the_file_and_writes_nothing() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final File tmpdir = new File(context.getExternalFilesDir(null), "tmpdir");
        assertTrue(tmpdir.isDirectory() || tmpdir.mkdirs());
        final byte[] source = bytes(300 * 1024 + 17);
        Files.write(new File(folder.getRoot(), "photo.jpg").toPath(), source);
        final info.guardianproject.iocipher.File file = new info.guardianproject.iocipher.File("/chat/photo.jpg");
        final PlainStore store = new PlainStore();

        final TreeSet<String> before = appFiles(context);
        final TreeSet<String> during = new TreeSet<>();
        final Taken taken = load(store, file, () -> during.addAll(appFiles(context)));

        assertNull(taken.failure);
        assertNotNull(taken.data);
        assertEquals("a file appeared in the app's folders while the picture was read", before, during);
        assertArrayEquals(source, readLikeADecoder(taken.data));
        assertEquals(before, appFiles(context));
        assertEquals(0, tmpdir.list().length);
        assertEquals(1, store.opened.size());
    }

    @Test
    public void the_store_is_read_in_large_pieces() throws Exception
    {
        final byte[] source = bytes(5 * VfsFileStreamLoader.READ_BUFFER_BYTES / 2);
        Files.write(new File(folder.getRoot(), "large.webp").toPath(), source);
        final PlainStore store = new PlainStore();
        final Taken taken = load(store, new info.guardianproject.iocipher.File("/chat/large.webp"), null);

        assertArrayEquals(source, readLikeADecoder(taken.data));
        assertFalse(store.asked.isEmpty());
        for (int asked : store.asked)
        {
            assertTrue("the store was asked for " + asked + " bytes", asked >= VfsFileStreamLoader.READ_BUFFER_BYTES);
        }
        // 2.5 buffers of bytes, and the read that finds the end.
        assertEquals(4, store.asked.size());
    }

    @Test
    public void the_stream_is_closed_by_cleanup_and_not_by_cancel() throws Exception
    {
        Files.write(new File(folder.getRoot(), "voice.png").toPath(), bytes(1000));
        final info.guardianproject.iocipher.File file = new info.guardianproject.iocipher.File("/chat/voice.png");
        final PlainStore store = new PlainStore();
        final ModelLoader.LoadData<InputStream> data =
                new VfsFileStreamLoader.Factory(store).build(null).buildLoadData(file, 10, 10, new Options());
        final Taken taken = new Taken();
        data.fetcher.loadData(Priority.HIGH, taken);

        // The main thread cancels while a decoder may still read on another thread.
        data.fetcher.cancel();
        assertFalse(store.closed);
        assertEquals(1000, readLikeADecoder(taken.data).length);

        data.fetcher.cleanup();
        assertTrue(store.closed);
        data.fetcher.cleanup();
    }

    @Test
    public void a_file_that_cannot_be_opened_fails_the_load() throws Exception
    {
        final PlainStore store = new PlainStore();
        final Taken taken = load(store, new info.guardianproject.iocipher.File("/chat/gone.jpg"), null);

        assertNull(taken.data);
        assertTrue(String.valueOf(taken.failure), taken.failure instanceof FileNotFoundException);
        assertTrue(store.opened.isEmpty());
    }

    @Test
    public void the_key_changes_when_the_file_grows() throws Exception
    {
        final File plain = new File(folder.getRoot(), "incoming.jpg");
        Files.write(plain.toPath(), bytes(10));
        final info.guardianproject.iocipher.File file = new info.guardianproject.iocipher.File("/chat/incoming.jpg");
        final ModelLoader<info.guardianproject.iocipher.File, InputStream> loader =
                new VfsFileStreamLoader.Factory(new PlainStore()).build(null);

        final ModelLoader.LoadData<InputStream> part = loader.buildLoadData(file, 10, 10, new Options());
        Files.write(plain.toPath(), bytes(20));
        final ModelLoader.LoadData<InputStream> whole = loader.buildLoadData(file, 10, 10, new Options());

        assertEquals(new ObjectKey("/chat/incoming.jpg:10"), part.sourceKey);
        assertEquals(new ObjectKey("/chat/incoming.jpg:20"), whole.sourceKey);
    }
}
