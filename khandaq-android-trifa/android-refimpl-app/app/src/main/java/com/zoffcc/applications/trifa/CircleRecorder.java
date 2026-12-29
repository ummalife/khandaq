package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.io.File;
import java.security.SecureRandom;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 26): one recording of a circle (docs/VIDEO-MESSAGES.md sections 1 and 2), held or locked, from the
 * first hold to the file that goes: the source (CircleSource: the camera and the microphone), the encoder
 * (CircleEncoder) and what is on screen (CircleOverlay). Its end follows the contract's {@code after_recording}: under a
 * second nothing goes; a held one goes when the finger is lifted; Stop on a locked one opens its preview, where Send
 * sends and Delete deletes. At a minute it stops by itself, as if lifted or stopped. The file lives in the app's
 * private cache until it is sent (the conversation copies it, as a voice note) or deleted, and nothing else of it is
 * written. One recording at a time, on the main thread; the file is finished and sent on a thread of its own.
 * KHANDAQ (APP-13 a15): a screen over the conversation holds its preview, paused (away, back); the circle goes with
 * its conversation (gone, and another conversation in front), and the files of circles that an app the system
 * stopped left are deleted as a conversation opens (sweep).
 */
final class CircleRecorder implements CircleOverlay.Actions
{
    private static final String TAG = "trifa.CircleRecorder";
    private static final String DIR = "circles";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "circle-finish");
        t.setDaemon(true);
        return t;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /**
     * KHANDAQ (APP-13 a15): the names of the circles this process began, each kept before its file is made
     * (newFile), from any thread; the sweep keeps their files and those finish() makes of them.
     */
    private static final Set<String> MADE = ConcurrentHashMap.newKeySet();
    /** The files finish() makes of a circle's own: its retry, and the scratch of its cleaning. */
    private static final String RETRY = "retry_";
    private static final String CLEAN = ".clean";

    /** What a conversation does with a circle that goes. */
    interface Host
    {
        /**
         * Sends the circle's file under {@code name} with {@code tagHex} as its file id, to the person or the group of
         * the conversation. Called on a worker thread; the file may be deleted once this returns.
         */
        void send(File file, String name, String tagHex);

        /** Says a short line over the conversation: the failure, or that it was too short. */
        void say(int text);
    }

    /** A circle ready to go: its file, its name and its tag. */
    static final class Made
    {
        final File file;
        final String name;
        final String tagHex;
        final long durationMs;

        Made(final File file, final String name, final String tagHex, final long durationMs)
        {
            this.file = file;
            this.name = name;
            this.tagHex = tagHex;
            this.durationMs = durationMs;
        }
    }

    /** What the cap leaves of an encode: keep it, make it once more at the retry bit rate, or give up. */
    enum CapStep
    {
        KEEP,
        RETRY,
        FAIL
    }

    @Nullable
    private static CircleRecorder current;

    private final Activity activity;
    private final Host host;
    private boolean locked;
    private boolean ending;
    @Nullable
    private CircleSource source;
    @Nullable
    private CircleEncoder encoder;
    @Nullable
    private CircleOverlay overlay;
    @Nullable
    private Made previewing;
    /**
     * KHANDAQ (APP-13 a15): a screen came over the conversation: its preview waits there paused, and a circle still
     * being finished comes to its preview so (hold), until the conversation is on the screen again (back).
     */
    private boolean away;
    /**
     * KHANDAQ (APP-13 a15): a call was on as a screen came over the conversation or as it came back: the preview has
     * no sound from then on.
     */
    private boolean muted;
    /**
     * KHANDAQ (APP-13 a15): the conversation went while the file was being finished (Back, its screen destroyed,
     * another conversation in front): nothing of it stays, and nothing is said.
     */
    private boolean gone;
    private int width;
    private int height;
    /**
     * KHANDAQ (task 43, SET-16): Mirror video messages as the recording started (CircleMirror); it holds until the
     * recording ends.
     */
    private boolean mirrorOn;
    /**
     * KHANDAQ (APP-10, 15.12.2026): the ring and the time of the recording, once a frame of the screen (CircleFrames),
     * where a timer of 50 ms stepped them 20 times a second.
     */
    private final CircleFrames frames = new CircleFrames(this::tick);
    /** The time recorded, in ms: CircleFramesTest gives its own, as no encoder records there. */
    @VisibleForTesting
    static LongSupplier elapsedForTests = null;

    private CircleRecorder(final Activity activity, final Host host)
    {
        this.activity = activity;
        this.host = host;
    }

    /** Whether a circle records, ends or waits in its preview: the button starts nothing then. */
    static boolean busy()
    {
        return current != null;
    }

    /** The recording on screen, or null. */
    @Nullable
    static CircleRecorder current()
    {
        return current;
    }

    /**
     * Starts a recording: held ({@code locked} false) for the hold of the button, locked at once for the screen
     * reader's double tap. False when none starts (one already runs, or the encoder could not start).
     */
    static boolean start(final Activity activity, final Host host, final boolean locked)
    {
        if (current != null || activity == null || activity.isFinishing())
        {
            return false;
        }
        final CircleRecorder recorder = new CircleRecorder(activity, host);
        current = recorder;
        if (!recorder.begin(locked))
        {
            current = null;
            return false;
        }
        return true;
    }

    private boolean begin(final boolean lockedAtOnce)
    {
        locked = lockedAtOnce;
        // A voice note that plays stops, as before a voice note records.
        ChatVoiceSessionHelper.onVoiceRecordingStarting();
        CirclePlayback.stopAll();
        final File dir = new File(activity.getCacheDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs())
        {
            Log.i(TAG, "start: no folder");
            return false;
        }
        final File file = newFile(dir);
        mirrorOn = CircleMirror.isOn(PreferenceManager.getDefaultSharedPreferences(activity));
        source = CircleSource.forRecording(activity);
        encoder = new CircleEncoder(file, VideoMessages.VIDEO_KBPS, source.sound());
        try
        {
            encoder.start();
        }
        catch (Exception e)
        {
            Log.i(TAG, "start: encoder failed");
            encoder = null;
            source.close();
            source = null;
            host.say(R.string.circle_failed);
            return false;
        }
        overlay = CircleOverlay.show(activity, this, locked);
        source.open(new CircleSource.Sink()
        {
            @Override
            public SurfaceTexture input(final int w, final int h, final int rotationDegrees)
            {
                width = w;
                height = h;
                final CircleEncoder e = encoder;
                return (e == null) ? null : e.newInput(w, h, rotationDegrees);
            }

            @Override
            public void rotation(final int w, final int h, final int rotationDegrees)
            {
                final CircleEncoder e = encoder;
                if (e != null)
                {
                    e.setRotation(w, h, rotationDegrees);
                }
            }

            @Override
            public void held(final int rotationDegrees)
            {
                final CircleEncoder e = encoder;
                if (e != null)
                {
                    e.setHeldRotation(rotationDegrees);
                }
            }

            @Override
            public void mirrored(final boolean mirrored)
            {
                if (overlay != null)
                {
                    overlay.setMirrored(mirrored);
                }
                // KHANDAQ (task 43, docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): the file as the live
                // circle shows it while the setting is on, for each camera CameraX binds.
                final CircleEncoder e = encoder;
                if (e != null)
                {
                    e.setFileMirrored(CircleMirror.fileMirrored(mirrored, mirrorOn));
                }
            }

            @Override
            public void failed()
            {
                fail();
            }
        });
        frames.start();
        return true;
    }

    /** The view on screen shows the picture too (CircleOverlay, while its TextureView has a surface). */
    void preview(@Nullable final SurfaceTexture target, final int w, final int h)
    {
        final CircleEncoder e = encoder;
        if (e != null)
        {
            e.setPreview(target, w, h);
        }
    }

    /** Once a frame while it records: the time recorded, read once, fills the ring; a failure or the minute ends it. */
    private void tick()
    {
        final CircleEncoder e = encoder;
        if (e == null || ending)
        {
            frames.stop();
            return;
        }
        final LongSupplier fake = elapsedForTests;
        final long elapsed = (fake != null) ? fake.getAsLong() : e.elapsedMs();
        if (overlay != null)
        {
            overlay.setElapsed(elapsed);
        }
        if (e.failed())
        {
            fail();
            return;
        }
        if (VideoMessages.stopsAt(elapsed))
        {
            // At the minute: a held one goes at once, a locked one goes to its preview.
            end();
        }
    }

    // ---- the gesture (AirVoiceHold, through the conversation) ----

    /** Slid up: the recording goes on hands-free. */
    void lock()
    {
        if (!ending && !locked)
        {
            locked = true;
            if (overlay != null)
            {
                overlay.setLocked();
            }
        }
    }

    /** The finger lifted on a held recording. */
    void lifted()
    {
        end();
    }

    // ---- the buttons (CircleOverlay.Actions) ----

    @Override
    public void stop()
    {
        end();
    }

    @Override
    public void cancel()
    {
        if (previewing != null)
        {
            delete();
            return;
        }
        drop(false);
    }

    @Override
    public void switchCamera()
    {
        if (source != null && !ending)
        {
            source.switchCamera();
        }
    }

    @Override
    public void send()
    {
        final Made made = previewing;
        if (made == null)
        {
            return;
        }
        previewing = null;
        close();
        WORK.execute(() -> sendAndForget(made));
    }

    @Override
    public void delete()
    {
        final Made made = previewing;
        previewing = null;
        close();
        if (made != null)
        {
            WORK.execute(() -> forget(made.file));
        }
    }

    /** Dropped: slid to the start edge, a press the system took, or the conversation left. */
    void drop(final boolean tooShort)
    {
        if (ending && previewing == null)
        {
            return;
        }
        ending = true;
        frames.stop();
        final CircleEncoder e = encoder;
        encoder = null;
        closeSource();
        close();
        if (e != null)
        {
            WORK.execute(e::cancel);
        }
        if (tooShort)
        {
            host.say(R.string.voice_recording_too_short);
        }
    }

    // ---- a screen over the conversation, and its end (APP-13 a15) ----

    /** What a screen that comes over the conversation, or the conversation's end, does to its circle. */
    enum Away
    {
        /** The preview, or a circle still being finished after Stop, waits under it, paused. */
        HOLD,
        /** A circle that records is dropped, nothing sent. */
        DROP,
        /** The conversation goes, and its circle with it, the file too, said nowhere. */
        GONE
    }

    /**
     * A screen over the conversation, a call's, a dialog's or the recent apps: a circle that records ({@code live})
     * is dropped, as before; the preview, and a circle still being finished after Stop, wait under it, paused. With
     * the conversation finishing (Back) its circle goes.
     */
    @VisibleForTesting
    static Away away(final boolean live, final boolean finishing)
    {
        if (finishing)
        {
            return Away.GONE;
        }
        return live ? Away.DROP : Away.HOLD;
    }

    /** The conversation's onPause: a screen comes over it, or it goes (away(boolean, boolean)). */
    static void away(final Activity activity)
    {
        final CircleRecorder r = current;
        if (r == null || r.activity != activity)
        {
            return;
        }
        switch (away(!r.ending, activity.isFinishing()))
        {
            case DROP:
                r.drop(false);
                return;
            case GONE:
                r.goneNow();
                return;
            case HOLD:
            default:
                r.hold();
        }
    }

    /**
     * The conversation's onResume: its preview stays paused and plays on at the first tap, with no sound once a call
     * was seen; the circle of another conversation goes, one circle being in the app at a time.
     */
    static void back(final Activity activity)
    {
        final CircleRecorder r = current;
        if (r == null)
        {
            return;
        }
        if (r.activity != activity)
        {
            r.goneNow();
            return;
        }
        r.away = false;
        r.muted = r.muted || KhandaqSounds.inCall(activity);
        if (r.previewing != null && r.overlay != null)
        {
            r.overlay.quiet(r.muted);
        }
    }

    /** The conversation's onDestroy, its screen built again too: its circle goes with it. */
    static void gone(final Activity activity)
    {
        final CircleRecorder r = current;
        if (r != null && r.activity == activity)
        {
            r.goneNow();
        }
    }

    /**
     * The conversation's onCreate: the files of circles that an app the system stopped left in the cache are
     * deleted, after what waits on the worker thread; the circles this process began stay, one begun while the sweep
     * waits too, as their names are read when it runs.
     */
    static void sweep(final Context context)
    {
        final Context app = context.getApplicationContext();
        final File dir = new File(context.getCacheDir(), DIR);
        WORK.execute(() -> sweepNow(app, dir, MADE));
    }

    /** The file of a new circle in {@code dir}, its name kept as one this process began before the file is made. */
    static File newFile(final File dir)
    {
        final String name = VideoMessages.newFileName(RANDOM);
        MADE.add(name);
        return new File(dir, name);
    }

    /**
     * A screen comes over the conversation: the preview pauses where it stands and says Play (CircleOverlay.hold).
     */
    private void hold()
    {
        away = true;
        muted = muted || KhandaqSounds.inCall(activity);
        if (previewing != null && overlay != null)
        {
            overlay.hold(muted);
        }
    }

    /** The conversation goes: the preview with its file, a circle that records, or one still being finished. */
    private void goneNow()
    {
        if (previewing != null)
        {
            delete();
        }
        else if (!ending)
        {
            drop(false);
        }
        else
        {
            // Off the screen now; its file is deleted once it is made, and nothing is said (finished).
            gone = true;
            close();
        }
    }

    /**
     * On the worker thread: each file in {@code dir} but those of the circles named in {@code names} is deleted, and
     * only in a folder of the app's own (DeleteGuard): one the guard refuses keeps all it holds.
     */
    private static void sweepNow(final Context context, final File dir, final Set<String> names)
    {
        final File[] files = DeleteGuard.allows(context, dir) ? dir.listFiles() : null;
        if (files == null)
        {
            return;
        }
        for (final File f : files)
        {
            if (!madeHere(names, f.getName()) && !f.delete())
            {
                Log.i(TAG, "sweep: not deleted");
            }
        }
    }

    /** Whether {@code fileName} is a file of a circle named in {@code names}: its own, its retry, their cleaning. */
    private static boolean madeHere(final Set<String> names, final String fileName)
    {
        String name = fileName;
        if (name.startsWith(".") && name.endsWith(CLEAN))
        {
            name = name.substring(1, name.length() - CLEAN.length());
        }
        if (name.startsWith(RETRY))
        {
            name = name.substring(RETRY.length());
        }
        return names.contains(name);
    }

    // ---- the end ----

    private void end()
    {
        final CircleEncoder e = encoder;
        if (ending || e == null)
        {
            return;
        }
        final VideoMessages.After after = VideoMessages.afterRecording(e.elapsedMs(), locked);
        if (after == VideoMessages.After.DROP)
        {
            drop(true);
            return;
        }
        ending = true;
        frames.stop();
        encoder = null;
        // The camera is released the moment the recording ends.
        closeSource();
        if (overlay != null)
        {
            overlay.setEnding();
        }
        WORK.execute(() -> {
            final Made made = finish(e, RANDOM);
            MAIN.post(() -> finished(made, after));
        });
    }

    private void finished(@Nullable final Made made, final VideoMessages.After after)
    {
        if (made == null)
        {
            close();
            // KHANDAQ (APP-13 a15): nothing is said over a conversation that went.
            if (!gone)
            {
                host.say(R.string.circle_failed);
            }
            return;
        }
        switch (then(after, !gone && overlay != null && !activity.isFinishing()))
        {
            case PREVIEW:
                previewing = made;
                overlay.showPreview(made.file);
                // KHANDAQ (APP-13 a15): finished under a screen over the conversation, it waits there held; on the
                // screen, with no sound once a call was seen.
                if (away)
                {
                    hold();
                }
                else
                {
                    overlay.quiet(muted);
                }
                return;
            case SEND:
                close();
                WORK.execute(() -> sendAndForget(made));
                return;
            case FORGET:
            default:
                close();
                WORK.execute(() -> forget(made.file));
        }
    }

    /** What follows a finished circle. */
    enum Then
    {
        PREVIEW,
        SEND,
        FORGET
    }

    /**
     * A held one goes; a locked one waits in its preview while its conversation stands, on the screen or under a
     * screen over it (APP-13 a15), and nothing of it goes without Send: with the conversation gone it is deleted.
     */
    @VisibleForTesting
    static Then then(final VideoMessages.After after, final boolean stands)
    {
        if (after == VideoMessages.After.PREVIEW)
        {
            return stands ? Then.PREVIEW : Then.FORGET;
        }
        return (after == VideoMessages.After.SEND) ? Then.SEND : Then.FORGET;
    }

    private void sendAndForget(final Made made)
    {
        try
        {
            host.send(made.file, made.name, made.tagHex);
        }
        catch (Exception e)
        {
            Log.i(TAG, "send: failed");
        }
        forget(made.file);
    }

    private void fail()
    {
        if (ending)
        {
            return;
        }
        drop(false);
        host.say(R.string.circle_failed);
    }

    private void closeSource()
    {
        final CircleSource s = source;
        source = null;
        if (s != null)
        {
            s.close();
        }
    }

    private void close()
    {
        if (overlay != null)
        {
            overlay.dismiss();
            overlay = null;
        }
        if (current == this)
        {
            current = null;
        }
    }

    private static void forget(final File file)
    {
        if (file.exists() && !file.delete())
        {
            Log.i(TAG, "forget: not deleted");
        }
    }

    // ---- the file (on the worker thread) ----

    /**
     * Finishes the encode and makes it a circle: over the cap it is made once more at the retry bit rate, and still
     * over it is not sent; its tag says its length as the file has it and its side. Null when nothing can go.
     */
    @Nullable
    static Made finish(final CircleEncoder encoder, final SecureRandom random)
    {
        final CircleEncoder.Written written = encoder.finish();
        if (written == null)
        {
            return null;
        }
        File file = written.file;
        CapStep step = capStep(file.length(), false);
        if (step == CapStep.RETRY)
        {
            final File again = new File(file.getParentFile(), RETRY + file.getName());
            final boolean made = CircleReencode.run(file, again, VideoMessages.RETRY_VIDEO_KBPS);
            forget(file);
            if (!made)
            {
                return null;
            }
            if (!again.renameTo(file))
            {
                file = again;
            }
            step = capStep(file.length(), true);
        }
        if (step != CapStep.KEEP)
        {
            Log.i(TAG, "finish: over the cap");
            forget(file);
            return null;
        }
        // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 8): a circle is media: the times and the version of the system
        // the muxer writes go before it is sent or kept (a circle to a person goes as it is written, not through the copy
        // for sending). Our encoder writes no place and no device, so one this cannot walk still goes.
        try
        {
            MediaMetadata.cleanFile(file, new File(file.getParentFile(), "." + file.getName() + CLEAN));
        }
        catch (MediaMetadata.Unreadable | java.io.IOException e)
        {
            Log.i(TAG, "finish: not cleaned");
        }
        final long duration = tagLength(measuredMs(file), written.durationMs);
        if (duration < 0)
        {
            forget(file);
            return null;
        }
        return new Made(file, file.getName(), VideoMessages.newTagHex(random, duration, VideoMessages.SIDE_PX),
                        duration);
    }

    /** Within the cap the file stays; over it, once made again at the retry bit rate, or not sent. */
    @VisibleForTesting
    static CapStep capStep(final long bytes, final boolean retried)
    {
        if (bytes > 0 && bytes <= VideoMessages.CAP_BYTES)
        {
            return CapStep.KEEP;
        }
        return (bytes > 0 && !retried) ? CapStep.RETRY : CapStep.FAIL;
    }

    /**
     * The length the tag says: the file's own (within 100 ms of it, section 9), else the encoder's count, in the bounds
     * of a tag; -1 for a file shorter than a second by more than that.
     */
    @VisibleForTesting
    static long tagLength(final long measuredMs, final long countedMs)
    {
        final long ms = (measuredMs > 0) ? measuredMs : countedMs;
        if (ms < VideoMessages.MIN_MS - 100L)
        {
            return -1L;
        }
        return Math.max(VideoMessages.MIN_MS, Math.min(VideoMessages.MAX_MS, ms));
    }

    /** The file's length as its container says; -1 when it cannot be read. */
    static long measuredMs(final File file)
    {
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        try
        {
            r.setDataSource(file.getAbsolutePath());
            final String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return (d == null) ? -1L : Long.parseLong(d);
        }
        catch (Exception e)
        {
            return -1L;
        }
        finally
        {
            try
            {
                r.release();
            }
            catch (Exception ignored)
            {
                // released
            }
        }
    }

    /** For the tests: the conversation's context. */
    Context context()
    {
        return activity;
    }
}
