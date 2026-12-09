package com.zoffcc.applications.trifa;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.lifecycle.ViewModel;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): the work of the import screen, off the
 * main thread. One worker reads a file through the ContentResolver in bounded chunks (KqExchange.readCapped) or a link,
 * reads the look as untrusted input (KqExchange), decodes a picture that came with it the stage 3 way (upright, at the
 * kept size of this phone, under a new id, its samples taken again) or the stored file of the wallpaper the look
 * leaves in place, for the preview; at Apply it encodes the picture again (the JPEG ladder, nothing but its pixels)
 * and writes the file, the document and the sweep (ProfileAppearance.applyLook). Each result comes back on the main
 * thread. A screen made again keeps the work (a ViewModel); one that finishes drops its pixels. Nothing here logs more
 * than the step, the code of a refusal and a size in bytes.
 */
public final class KqLookWork extends ViewModel
{
    private static final String TAG = "trifa.KqLookWork";

    /** Where the work stands; main thread. */
    enum State
    {
        IDLE, READING, READY, REFUSED, APPLYING, APPLIED
    }

    /** What the worker hands back, on the main thread. */
    interface Listener
    {
        /** The state changed: read, refused, applying, back to the preview. */
        void changed();

        /**
         * Apply is done: the choice of the mode it leaves, or null when nothing was written; {@code failed} when that
         * was not a Cancel or leaving but a picture or a file that could not be written.
         */
        void applied(@Nullable String choice, boolean failed);
    }

    /** Where a look comes from: a file or a link, read on the worker. */
    private interface Source
    {
        @NonNull
        KqExchange.Read read();
    }

    private final ExecutorService worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    /** Counts Cancel and leaving: an Apply given before one writes nothing. */
    private final AtomicInteger applies = new AtomicInteger();

    @NonNull
    private State state = State.IDLE;
    @Nullable
    private String code;
    @Nullable
    private Map<String, Object> look;
    /** The picture that came with the look, decoded at the kept size; null without one. */
    @Nullable
    private Bitmap picture;
    @Nullable
    private String photoId;
    @Nullable
    private String[] samples;
    /** The stored picture of the wallpaper the look leaves in place, for the preview; null without one. */
    @Nullable
    private Bitmap own;
    @Nullable
    private Listener listener;

    public KqLookWork()
    {
        this(Executors.newSingleThreadExecutor(run -> {
            final Thread thread = new Thread(run, "kq-look");
            thread.setDaemon(true);
            return thread;
        }));
    }

    /** The work on a worker of the caller's (the tests hold it to give Cancel its turn). */
    @VisibleForTesting
    KqLookWork(@NonNull final ExecutorService worker)
    {
        this.worker = worker;
    }

    /** The screen that hears the results (null when it goes); main thread. */
    void listen(@Nullable final Listener heard)
    {
        listener = heard;
    }

    @NonNull
    State state()
    {
        return state;
    }

    /** The code of the refusal while refused: too_large, not_appearance, damaged, newer, photo, or a link's. */
    @Nullable
    String code()
    {
        return code;
    }

    /** The look read, from READY on. */
    @Nullable
    Map<String, Object> look()
    {
        return look;
    }

    /** The picture of the look's photo as this phone will keep it, while one came with it. */
    @Nullable
    Bitmap picture()
    {
        return picture;
    }

    /** The new id of the look's photo, while one came with it. */
    @Nullable
    String photoId()
    {
        return photoId;
    }

    /** The samples of the look's photo, taken again here, while one came with it. */
    @Nullable
    String[] samples()
    {
        return samples == null ? null : samples.clone();
    }

    /** The stored picture of the wallpaper of every chat that the look leaves in place, once decoded. */
    @Nullable
    Bitmap own()
    {
        return own;
    }

    /** A file chosen with the system's "open": read through the ContentResolver, the cap counted while reading. */
    void readFile(@NonNull final ContentResolver resolver, @NonNull final Uri uri, final int screenLongest)
    {
        read(() -> {
            try (InputStream in = resolver.openInputStream(uri))
            {
                if (in == null)
                {
                    throw new IOException("open");
                }
                return KqExchange.readFile(KqExchange.readCapped(in));
            }
            catch (KqExchange.Refused refused)
            {
                return KqExchange.Read.refused(refused.code, refused.detail);
            }
            catch (IOException | RuntimeException e)
            {
                // A provider that does not open or breaks off: the words of a damaged file, the step to the log.
                Log.i(TAG, "import: file not read");
                return KqExchange.Read.refused(KqExchange.DAMAGED, "read");
            }
        }, screenLongest);
    }

    /** A link of kind a, scanned, pasted or opened from outside. */
    void readLink(@NonNull final String link, final int screenLongest)
    {
        read(() -> KqExchange.readLink(link), screenLongest);
    }

    private void read(@NonNull final Source source, final int screenLongest)
    {
        if (state != State.IDLE)
        {
            return;
        }
        state = State.READING;
        execute(() -> {
            KqExchange.Read read = source.read();
            Bitmap decoded = null;
            String id = null;
            String[] taken = null;
            Bitmap kept = null;
            if (read.ok && read.picture != null)
            {
                try
                {
                    decoded = KqPhotoPictures.decode(read.picture, screenLongest);
                    taken = KqPhoto.sampleWords(KqPhotoPictures.samples(decoded));
                    id = KqPhoto.newId(random);
                }
                catch (IOException | RuntimeException | OutOfMemoryError e)
                {
                    // A picture that does not decode: "photo" (design/DESIGN.md "Import is untrusted input", 5).
                    read = KqExchange.Read.refused(KqExchange.PHOTO, "decode");
                    decoded = null;
                }
            }
            if (read.ok && read.look != null && KqExchange.photoLeftBehind(read.look))
            {
                final File file = ProfileAppearance.exportPhoto();
                kept = file == null ? null : KqPhotoPictures.decodeStored(file, screenLongest);
            }
            if (!read.ok)
            {
                Log.i(TAG, "import: refused " + read.code);
            }
            final KqExchange.Read result = read;
            final Bitmap madePicture = decoded;
            final String madeId = id;
            final String[] madeSamples = taken;
            final Bitmap madeOwn = kept;
            main.post(() -> {
                code = result.code;
                look = result.look;
                picture = madePicture;
                photoId = madeId;
                samples = madeSamples;
                own = madeOwn;
                state = result.ok ? State.READY : State.REFUSED;
                tell();
            });
        });
    }

    /**
     * Apply: the look as the screen holds it (a person's colours fixed there among it) replaces the look of the open
     * profile; a photo that came with it is encoded again first. Cancel or leaving meanwhile drops the work.
     */
    void apply(@NonNull final Map<String, Object> chosen)
    {
        if (state != State.READY)
        {
            return;
        }
        state = State.APPLYING;
        tell();
        final int ticket = applies.get();
        final Bitmap kept = picture;
        final String id = photoId;
        final String[] taken = samples;
        execute(() -> {
            String choice = null;
            try
            {
                byte[] jpeg = null;
                if (KqExchange.travelled(chosen))
                {
                    if (kept == null)
                    {
                        throw new IOException("no pixels");
                    }
                    jpeg = KqPhotoPictures.encode(kept).data;
                }
                if (ticket == applies.get())
                {
                    choice = ProfileAppearance.applyLook(chosen, id, taken, jpeg);
                }
            }
            catch (IOException | RuntimeException | OutOfMemoryError e)
            {
                Log.i(TAG, "import: encode failed");
            }
            final String result = choice;
            final boolean failed = result == null && ticket == applies.get();
            main.post(() -> {
                state = result != null ? State.APPLIED : State.READY;
                final Listener heard = listener;
                if (heard != null)
                {
                    heard.applied(result, failed);
                }
                tell();
            });
        });
    }

    /** Cancel, Back or leaving: an Apply under way writes nothing. */
    void cancelApply()
    {
        applies.incrementAndGet();
    }

    private void execute(@NonNull final Runnable step)
    {
        try
        {
            worker.execute(step);
        }
        catch (RejectedExecutionException e)
        {
            // The screen went: nothing is left to tell.
            Log.i(TAG, "import: worker gone");
        }
    }

    private void tell()
    {
        final Listener heard = listener;
        if (heard != null)
        {
            heard.changed();
        }
    }

    @Override
    protected void onCleared()
    {
        // The screen goes: its pixels go with it, and an Apply under way writes nothing.
        cancelApply();
        worker.shutdownNow();
        picture = null;
        own = null;
        listener = null;
    }
}
