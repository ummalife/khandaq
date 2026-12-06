package com.zoffcc.applications.trifa;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModel;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo", "Performance"): the pixels of the photo on the
 * screen of Chat wallpaper, off the main thread. One worker does every step in turn: the decoding of a picture the
 * picker gave (upright, at the kept size) or of the stored file, the blur, the samples, and at Apply the JPEG and its
 * write; each result comes back on the main thread. The screen keeps the scaled picture and one blurred preview of it,
 * two bitmaps at most, and drops them when it goes (a ViewModel: a screen made again keeps them, one that finishes
 * clears them). Nothing here logs more than the step that failed and a size.
 */
public final class KqPhotoWork extends ViewModel
{
    private static final String TAG = "trifa.KqPhotoWork";

    /** What the worker hands back, on the main thread. */
    interface Listener
    {
        /** A picture the picker gave is decoded: its new id and its samples. */
        void picked(@NonNull String id, @NonNull int[] samples);

        /** The picture did not decode, or decoded to nothing: "This picture could not be opened". */
        void failed();

        /** The samples of the photo held, taken again (a blur, or its file when its entry keeps none). */
        void sampled(@NonNull String id, @NonNull int[] samples);

        /** The pixels shown changed (a stored file decoded), or the work went idle. */
        void shown();

        /** Apply's write is done: wrote or not. */
        void applied(@NonNull AirWallpapers.Pending pending, boolean wrote);
    }

    /** The photo's pixels: its id, the scaled picture, its blurred preview (null at blur 0) and that blur. */
    private static final class Pixels
    {
        @Nullable
        final String id;
        @Nullable
        final Bitmap kept;
        @Nullable
        final Bitmap preview;
        final int blur;

        Pixels(@Nullable final String id, @Nullable final Bitmap kept, @Nullable final Bitmap preview, final int blur)
        {
            this.id = id;
            this.kept = kept;
            this.preview = preview;
            this.blur = blur;
        }

        @Nullable
        Bitmap shown()
        {
            return preview != null ? preview : kept;
        }
    }

    private static final Pixels NONE = new Pixels(null, null, null, 0);

    private final ExecutorService worker = Executors.newSingleThreadExecutor(run -> {
        final Thread thread = new Thread(run, "kq-photo");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    /** The pixels as the main thread shows them. */
    @NonNull
    private Pixels shown = NONE;
    /** The pixels as the worker left them (the worker's own: each step starts from the one before). */
    @NonNull
    private Pixels last = NONE;
    /** Counts Cancel and leaving: an Apply given before one writes nothing. */
    private final AtomicInteger applies = new AtomicInteger();
    /** Steps given to the worker and not back yet (the tile's ring stands meanwhile). */
    private int busy = 0;
    /** The photo whose stored file is being decoded, null for none (main thread). */
    @Nullable
    private String loading = null;
    @Nullable
    private Listener listener;

    /** The screen that hears the results (null when it goes); main thread. */
    void listen(@Nullable final Listener heard)
    {
        listener = heard;
    }

    /** Whether a step is under way: the tile shows its ring, Apply waits. */
    boolean busy()
    {
        return busy > 0;
    }

    /** Whether the stored file of a photo is being decoded. */
    boolean loading(@Nullable final String id)
    {
        return id != null && id.equals(loading);
    }

    /** Whether the pixels shown are those of a photo. */
    boolean holds(@Nullable final String id)
    {
        return id != null && id.equals(shown.id) && shown.kept != null;
    }

    /** The picture of a photo as it will be stored (blurred), or null when this photo's pixels are not here. */
    @Nullable
    Bitmap picture(@Nullable final String id)
    {
        return holds(id) ? shown.shown() : null;
    }

    private void start()
    {
        busy++;
    }

    private void done(@NonNull final Runnable then)
    {
        main.post(() -> {
            busy = Math.max(0, busy - 1);
            then.run();
            final Listener heard = listener;
            if (heard != null && busy == 0)
            {
                heard.shown();
            }
        });
    }

    /**
     * A picture the picker gave: decoded at the kept size for a screen of {@code screenLongest} pixels, sampled, given
     * a new id. The pixels shown stay until it has decoded; when it does not, they stay, and failed() says so.
     */
    void pick(@NonNull final ContentResolver resolver, @NonNull final Uri uri, final int screenLongest)
    {
        start();
        worker.execute(() -> {
            try
            {
                final Bitmap kept = KqPhotoPictures.decode(resolver, uri, screenLongest);
                final int[] samples = KqPhotoPictures.samples(kept);
                final String id = KqPhoto.newId(random);
                final Pixels made = new Pixels(id, kept, null, 0);
                last = made;
                done(() -> {
                    shown = made;
                    final Listener heard = listener;
                    if (heard != null)
                    {
                        heard.picked(id, samples);
                    }
                });
            }
            catch (IOException | RuntimeException | OutOfMemoryError e)
            {
                Log.i(TAG, "photo: decode failed");
                done(() -> {
                    final Listener heard = listener;
                    if (heard != null)
                    {
                        heard.failed();
                    }
                });
            }
        });
    }

    /**
     * The blur of the photo held set to {@code blur}: its preview made again from the scaled picture (none at 0), its
     * samples taken again. The preview drawn meanwhile is the scaled picture, so the old one is let go first.
     */
    void blur(@NonNull final String id, final int blur)
    {
        if (holds(id))
        {
            shown = new Pixels(shown.id, shown.kept, null, shown.blur);
        }
        start();
        worker.execute(() -> {
            final Pixels from = last;
            if (from.kept == null || !id.equals(from.id))
            {
                done(() -> { });
                return;
            }
            // The old preview goes before the new one is made: two bitmaps at most.
            last = new Pixels(from.id, from.kept, null, from.blur);
            try
            {
                Bitmap preview = null;
                if (!KqPhoto.still(KqPhoto.boxRadii(KqPhoto.blurSigma(blur, Math.max(from.kept.getWidth(),
                                                                                    from.kept.getHeight())))))
                {
                    preview = Bitmap.createBitmap(from.kept.getWidth(), from.kept.getHeight(),
                                                  Bitmap.Config.ARGB_8888);
                    KqPhotoPictures.blurInto(from.kept, preview, blur);
                }
                final Pixels made = new Pixels(id, from.kept, preview, blur);
                final int[] samples = KqPhotoPictures.samples(made.shown());
                last = made;
                done(() -> {
                    shown = made;
                    final Listener heard = listener;
                    if (heard != null)
                    {
                        heard.sampled(id, samples);
                    }
                });
            }
            catch (RuntimeException | OutOfMemoryError e)
            {
                Log.i(TAG, "photo: blur failed, " + from.kept.getWidth() + "x" + from.kept.getHeight());
                done(() -> { });
            }
        });
    }

    /**
     * The stored file of a photo decoded for the screen (it is blurred already); its samples taken too when its entry
     * keeps none ({@code sample}). A file that does not decode leaves nothing shown.
     */
    void load(@NonNull final String id, @NonNull final File file, final int screenLongest, final boolean sample)
    {
        start();
        loading = id;
        worker.execute(() -> {
            final Bitmap kept = KqPhotoPictures.decodeStored(file, screenLongest);
            if (kept == null)
            {
                Log.i(TAG, "photo: stored file did not decode");
                done(() -> loading = null);
                return;
            }
            final int[] samples = sample ? KqPhotoPictures.samples(kept) : null;
            final Pixels made = new Pixels(id, kept, null, 0);
            last = made;
            done(() -> {
                shown = made;
                loading = null;
                final Listener heard = listener;
                if (heard != null && samples != null)
                {
                    heard.sampled(id, samples);
                }
            });
        });
    }

    /** No photo shown any more (Cancel back to a wallpaper without one): the pixels go. */
    void drop()
    {
        if (shown == NONE)
        {
            return;
        }
        shown = NONE;
        worker.execute(() -> last = NONE);
    }

    /**
     * Apply: with {@code file}, the JPEG of the photo as it will be stored (the ladder, nothing but its pixels) made
     * after every step given before, then the file, the document and the sweep (AirWallpapers.write); without, the
     * document and the sweep only.
     */
    void apply(@NonNull final AirWallpapers.Pending pending, final boolean file)
    {
        start();
        final int ticket = applies.get();
        worker.execute(() -> {
            boolean wrote = false;
            try
            {
                byte[] jpeg = null;
                if (file)
                {
                    final Pixels from = last;
                    final Bitmap picture = from.shown();
                    if (picture == null || from.id == null || !from.id.equals(pending.background.photo))
                    {
                        throw new IOException("no pixels");
                    }
                    jpeg = KqPhotoPictures.encode(picture).data;
                }
                // Cancel or leaving meanwhile drops the work: nothing is written.
                if (ticket == applies.get())
                {
                    wrote = AirWallpapers.write(pending, jpeg);
                }
            }
            catch (IOException | RuntimeException | OutOfMemoryError e)
            {
                Log.i(TAG, "photo: encode failed");
            }
            final boolean result = wrote;
            done(() -> {
                final Listener heard = listener;
                if (heard != null)
                {
                    heard.applied(pending, result);
                }
            });
        });
    }

    /** Cancel, or the screen left: an Apply under way writes nothing. */
    void cancelApply()
    {
        applies.incrementAndGet();
    }

    @Override
    protected void onCleared()
    {
        // The screen goes: its bitmaps go with it, and an Apply under way writes nothing.
        cancelApply();
        worker.shutdownNow();
        shown = NONE;
        last = NONE;
        listener = null;
    }
}
