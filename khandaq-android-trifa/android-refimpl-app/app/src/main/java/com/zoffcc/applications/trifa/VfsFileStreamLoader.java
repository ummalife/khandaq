package com.zoffcc.applications.trifa;

import android.util.Log;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.bumptech.glide.signature.ObjectKey;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (task 18, X1b): Glide reads a file of the encrypted store as a stream of it, decrypted as it is read. Nothing
 * of the file is written anywhere else on the way. The stream is read through a buffer of {@link #READ_BUFFER_BYTES},
 * so that the store is read in large pieces whatever the decoder asks for.
 */
public final class VfsFileStreamLoader implements ModelLoader<info.guardianproject.iocipher.File, InputStream>
{
    private static final String TAG = "trifa.VfsFileStreamLoader";

    /** The least the store is asked for at a time, but at the end of a file. */
    static final int READ_BUFFER_BYTES = 64 * 1024;

    /** Where the files are read from: the encrypted store, or a folder of plain files in tests. */
    @VisibleForTesting
    interface Store
    {
        long length(info.guardianproject.iocipher.File file);

        InputStream open(info.guardianproject.iocipher.File file) throws IOException;
    }

    private static final Store VFS = new Store()
    {
        @Override
        public long length(info.guardianproject.iocipher.File file)
        {
            return file.length();
        }

        @Override
        public InputStream open(info.guardianproject.iocipher.File file) throws IOException
        {
            return new info.guardianproject.iocipher.FileInputStream(file);
        }
    };

    private final Store store;

    VfsFileStreamLoader(Store store)
    {
        this.store = store;
    }

    @Nullable
    @Override
    public LoadData<InputStream> buildLoadData(@NonNull info.guardianproject.iocipher.File model, int width, int height,
                                               @NonNull Options options)
    {
        // The length is part of the key: a file still being received is another source once it has grown.
        return new LoadData<>(new ObjectKey(model.getAbsolutePath() + ":" + store.length(model)),
                              new Fetcher(model, store));
    }

    @Override
    public boolean handles(@NonNull info.guardianproject.iocipher.File model)
    {
        return true;
    }

    @VisibleForTesting
    static final class Fetcher implements DataFetcher<InputStream>
    {
        private final info.guardianproject.iocipher.File file;
        private final Store store;
        private InputStream stream;

        Fetcher(info.guardianproject.iocipher.File file, Store store)
        {
            this.file = file;
            this.store = store;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super InputStream> callback)
        {
            try
            {
                stream = new BufferedInputStream(store.open(file), READ_BUFFER_BYTES);
            }
            catch (IOException | RuntimeException e)
            {
                Log.i(TAG, "loadData:not readable");
                callback.onLoadFailed(e instanceof IOException ? (IOException) e : new IOException(e));
                return;
            }
            callback.onDataReady(stream);
        }

        /** Runs on the thread that read the stream, once the decoder is done with it. */
        @Override
        public void cleanup()
        {
            final InputStream open = stream;
            stream = null;
            if (open != null)
            {
                try
                {
                    open.close();
                }
                catch (IOException e)
                {
                    Log.i(TAG, "cleanup:close failed");
                }
            }
        }

        /**
         * Runs on the main thread, maybe while a decoder reads the stream on another: the stream is closed only by
         * {@link #cleanup()}, which Glide calls after the read.
         */
        @Override
        public void cancel()
        {
        }

        @NonNull
        @Override
        public Class<InputStream> getDataClass()
        {
            return InputStream.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource()
        {
            return DataSource.LOCAL;
        }
    }

    public static final class Factory implements ModelLoaderFactory<info.guardianproject.iocipher.File, InputStream>
    {
        private final Store store;

        public Factory()
        {
            this(VFS);
        }

        @VisibleForTesting
        Factory(Store store)
        {
            this.store = store;
        }

        @NonNull
        @Override
        public ModelLoader<info.guardianproject.iocipher.File, InputStream> build(
                @NonNull MultiModelLoaderFactory multiFactory)
        {
            return new VfsFileStreamLoader(store);
        }

        @Override
        public void teardown()
        {
        }
    }
}
