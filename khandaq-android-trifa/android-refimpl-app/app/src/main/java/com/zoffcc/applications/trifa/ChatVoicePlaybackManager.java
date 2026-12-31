package com.zoffcc.applications.trifa;

import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.preference.PreferenceManager;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * KHANDAQ: global (app-scoped) voice message playback — Telegram-style.
 * <p>
 * Before this, every voice bubble owned its own MediaPlayer, so playback died whenever the
 * RecyclerView recycled the row (scrolling), the chat was left (fragment onPause), or the row was
 * re-bound ({@code refreshPlayer()} reset progress to 0). Testers reported: "аудио останавливается,
 * когда смотришь чат или заходишь в другой чат; и не показывает, где ты остановился".
 * <p>
 * This manager owns ONE MediaPlayer for the whole app:
 * - playback survives row recycling and chat/group switches (nothing view-bound holds it);
 * - a per-file resume position is remembered for the whole session — pausing (or being displaced by
 *   another voice) stores the position, and both the bubble UI and the next play resume from it;
 * - single-playback is inherent (starting one voice pauses the previous one, keeping its position);
 * - bubbles are passive listeners: they attach on bind and render whatever state the manager has.
 * <p>
 * Files can live on the plain filesystem (outgoing voice) or inside the encrypted IOCipher VFS
 * (incoming voice) — {@code vfs} selects the data source.
 */
public final class ChatVoicePlaybackManager
{
    private static final String TAG = "trifa.VoicePlayback";

    public interface Listener
    {
        /** Fired on the UI thread ~2x/sec while playing and on every state change. */
        void onVoicePlaybackTick(String activePath, boolean playing, int positionMs);
    }

    private static MediaPlayer mp = null;
    private static String activePath = null;
    private static boolean activeVfs = false;
    private static boolean prepared = false;
    /** KHANDAQ (task 49): the player was made for the earpiece (the voice call stream), not for the media. */
    private static boolean mpEar = false;

    private static final ConcurrentHashMap<String, Integer> savedPosMs = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Integer> durationsMs = new ConcurrentHashMap<>();
    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md): what the last seek by hand left of a file to play, while it counts: an end
     * reached right after a seek to the end is the hand's, and the next voice note or circle does not start
     * (PlayNext.goesOn). Forgotten once the file starts again from its beginning and at its end.
     */
    private static final ConcurrentHashMap<String, Long> handSeekLeftMs = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<WeakReference<Listener>> listeners = new CopyOnWriteArrayList<>();

    private static final Handler ui = new Handler(Looper.getMainLooper());
    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): each player is made on a thread of its own and tells its events
     * there, so that what it is told as the route changes waits on nothing on the main thread; the thread ends as its
     * player is let go. What the player tells is done on the main thread, as before.
     */
    private static final String PLAYER_THREAD = "khandaq-voice-player-";
    /** How long a player made on its own thread is waited for, before one is made where it is asked for. */
    private static final long PLAYER_WAIT_MS = 500L;
    /**
     * The tests' own wait in place of PLAYER_WAIT_MS, null for the phone's: on a test machine short of processor
     * time a player's thread may take longer than that, and the player made here would not be the one tested.
     */
    @VisibleForTesting
    static volatile Long playerWaitMsForTests = null;
    private static final AtomicInteger playerThreads = new AtomicInteger();
    /** The thread of each player made on one, until that player is let go (under the class lock). */
    private static final IdentityHashMap<MediaPlayer, HandlerThread> threadOf = new IdentityHashMap<>();
    private static final Runnable ticker = new Runnable()
    {
        @Override
        public void run()
        {
            notifyTick();
            if (isPlaying())
            {
                ui.postDelayed(this, 400);
            }
        }
    };

    private ChatVoicePlaybackManager()
    {
    }

    // ---------------------------------------------------------------- playback control

    public static synchronized void play(final String path, final boolean vfs)
    {
        if (path == null)
        {
            return;
        }
        // KHANDAQ (task 29, docs/PLAY-NEXT.md): a start or a resume opens the chain from this note, and a circle that
        // plays with sound stops: one sound at a time.
        PlayNextChain.voiceStarts();
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            CirclePlayback.stopSound();
        }
        else
        {
            ui.post(CirclePlayback::stopSound);
        }
        try
        {
            if (path.equals(activePath) && mp != null && prepared)
            {
                // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): made for the other route while it rested (the ear
                // came or went meanwhile): made again for this one first, at the same place.
                if (mpEar != EarPlayback.atTheEar())
                {
                    rebuild(EarPlayback.atTheEar());
                }
                if (!mp.isPlaying())
                {
                    mp.start();
                }
                applySpeed();
                PlaybackFocus.take();
                startTicker();
                notifyTick();
                return;
            }

            rememberActivePosition();

            if (mp == null)
            {
                mp = newPlayer();
            }
            else
            {
                try
                {
                    mp.reset();
                }
                catch (Exception ignored)
                {
                }
            }
            prepared = false;
            activePath = path;
            activeVfs = vfs;

            setSource(mp, path, vfs);
            // KHANDAQ (task 49): at the ear (the next one of a chain) the voice call stream, else the media.
            mpEar = EarPlayback.atTheEar();
            mp.setAudioStreamType(stream(mpEar));
            wire(mp, path);
            mp.prepare();
            prepared = true;
            try
            {
                durationsMs.put(path, mp.getDuration());
            }
            catch (Exception ignored)
            {
            }

            // KHANDAQ (owner, 30.11): from where it was paused or put by the knob, however close to the end, and from
            // the start once it is where the bubble shows it reset (MediaSeek.startAt). It used to start from 0 within
            // the last second: a 2 s file put at 1.5 s before its first play started over, and the knob went back.
            final Integer resume = savedPosMs.get(path);
            if (resume != null && resume > 0)
            {
                try
                {
                    final int from = MediaSeek.startAt(resume, mp.getDuration());
                    if (from > 0)
                    {
                        mp.seekTo(from);
                    }
                    else
                    {
                        handSeekLeftMs.remove(path);
                    }
                }
                catch (Exception ignored)
                {
                }
            }
            else
            {
                // KHANDAQ (task 29): from its beginning, no seek by hand counts any more.
                handSeekLeftMs.remove(path);
            }
            mp.start();
            applySpeed();
            PlaybackFocus.take();
            startTicker();
            notifyTick();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "play:EE:" + e.getMessage());
            stopAndForget(path);
        }
    }

    public static synchronized void pause()
    {
        try
        {
            if (mp != null && prepared && mp.isPlaying())
            {
                mp.pause();
                rememberActivePosition();
            }
        }
        catch (Exception ignored)
        {
        }
        notifyTickOnUi();
        PlaybackFocus.settle();
    }

    /**
     * Seek within the active file, or stage a start position for a non-active one (play() starts there). The place is
     * held within the file's length when it is known (MediaSeek.clamp); a paused file stays paused.
     */
    public static synchronized void seekTo(final String path, final int ms)
    {
        if (path == null)
        {
            return;
        }
        final Integer known = durationsMs.get(path);
        final int at = MediaSeek.clamp(ms, (known != null) ? known : 0);
        savedPosMs.put(path, at);
        // KHANDAQ (task 29): what this seek by hand left to play, when the length is known.
        if (known != null && known > 0)
        {
            handSeekLeftMs.put(path, (long) (known - at));
        }
        else
        {
            handSeekLeftMs.remove(path);
        }
        if (path.equals(activePath) && mp != null && prepared)
        {
            try
            {
                mp.seekTo(at);
            }
            catch (Exception ignored)
            {
            }
        }
        notifyTickOnUi();
    }

    /** Drop playback/state of a file (e.g. it was deleted or failed to play). */
    public static synchronized void stopAndForget(final String path)
    {
        if (path != null && path.equals(activePath))
        {
            if (mp != null)
            {
                // KHANDAQ (MSG-34, 15.12.2026): stop() first, which tells the system the player stopped
                // (PlayerBase.baseStop); reset() alone silences it but leaves it counted as playing (dumpsys audio
                // said "started" after the note had gone). A player that cannot stop, idle or in error, refuses with
                // IllegalStateException, and reset() takes it back all the same.
                try
                {
                    mp.stop();
                }
                catch (IllegalStateException ignored)
                {
                }
                try
                {
                    mp.reset();
                }
                catch (Exception ignored)
                {
                }
            }
            activePath = null;
            prepared = false;
        }
        if (path != null)
        {
            savedPosMs.remove(path);
            handSeekLeftMs.remove(path);
        }
        notifyTickOnUi();
        PlaybackFocus.settle();
    }

    // KHANDAQ (#2 fix): fully stop and release the global player. Called when the app is swiped
    // from recents (TrifaToxService.onTaskRemoved) so a voice note does not keep playing after the
    // app is fully closed — the foreground service otherwise keeps the process (and this static
    // MediaPlayer) alive. Unlike stopAndForget, this releases native resources and nulls the player.
    public static synchronized void releaseAll()
    {
        try { ui.removeCallbacks(ticker); } catch (Exception ignored) {}
        try
        {
            if (mp != null)
            {
                try
                {
                    mp.reset();
                }
                finally
                {
                    // Its thread ends with it, even when the reset could not be done.
                    letGo(mp);
                }
            }
        }
        catch (Exception ignored)
        {
        }
        mp = null;
        activePath = null;
        activeVfs = false;
        prepared = false;
        mpEar = false;
        PlaybackFocus.settle();
    }

    // ---------------------------------------------------------------- the ear

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the sound went to the earpiece or came back (EarPlayback). A
     * player takes its stream before it prepares, so the active file gets a player made again for the new route, at the
     * same place and speed, playing on when it played and paused when it was. False only when the file that plays
     * could not be made for the earpiece: everything stays as it was. One that plays and cannot be made back for the
     * media pauses, so that it does not go on in the voice call stream away from the ear; a paused one that could not
     * be made again is tried again as it plays next (play).
     */
    static synchronized boolean routeChanged()
    {
        final boolean toEar = EarPlayback.atTheEar();
        if (mp == null || !prepared || activePath == null || mpEar == toEar)
        {
            return true;
        }
        final boolean playing = isPlaying();
        if (rebuild(toEar))
        {
            return true;
        }
        if (playing && !toEar)
        {
            pause();
        }
        return !playing;
    }

    private static int stream(final boolean ear)
    {
        return ear ? AudioManager.STREAM_VOICE_CALL : AudioManager.STREAM_MUSIC;
    }

    /**
     * The active file in a player made for the earpiece or the media: prepared while the old one goes on, then the old
     * one pauses, the new one goes to where it stopped and plays on at the same speed when it played; the old one is
     * let go. False, with the old one as it was, when the new one could not be prepared.
     */
    private static boolean rebuild(final boolean ear)
    {
        final MediaPlayer old = mp;
        final String path = activePath;
        final MediaPlayer fresh = newPlayer();
        try
        {
            setSource(fresh, path, activeVfs);
            fresh.setAudioStreamType(stream(ear));
            wire(fresh, path);
            fresh.prepare();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "rebuild:EE:" + e.getMessage());
            letGo(fresh);
            return false;
        }
        boolean playing = false;
        int at = 0;
        try
        {
            playing = old.isPlaying();
            if (playing)
            {
                old.pause();
            }
            at = old.getCurrentPosition();
        }
        catch (Exception ignored)
        {
        }
        mp = fresh;
        mpEar = ear;
        if (at > 0)
        {
            try
            {
                fresh.seekTo(at, MediaPlayer.SEEK_CLOSEST);
            }
            catch (Exception ignored)
            {
            }
        }
        if (playing)
        {
            fresh.start();
            applySpeed();
            startTicker();
        }
        // The old one stops for the system first (MSG-34), and its callbacks no longer count (wire).
        try
        {
            old.stop();
        }
        catch (IllegalStateException ignored)
        {
        }
        letGo(old);
        notifyTickOnUi();
        return true;
    }

    /**
     * KHANDAQ (task 49): a player made on a thread of its own; when that thread has not made it within PLAYER_WAIT_MS,
     * one made here, as before, with a line in the log, and the late one is let go on its thread, which then ends.
     */
    private static MediaPlayer newPlayer()
    {
        final PlayerThread thread = new PlayerThread(PLAYER_THREAD + playerThreads.incrementAndGet());
        thread.start();
        final Long forTests = playerWaitMsForTests;
        final long waitMs = (forTests != null) ? forTests : PLAYER_WAIT_MS;
        final MediaPlayer made = thread.take(waitMs);
        if (made != null)
        {
            threadOf.put(made, thread);
            return made;
        }
        HelperGeneric.logI(TAG, "a player made here: its own thread made none in " + waitMs + " ms");
        return new MediaPlayer();
    }

    /** A player let go, and its own thread ends with it. */
    private static void letGo(final MediaPlayer player)
    {
        try
        {
            player.release();
        }
        catch (Exception ignored)
        {
        }
        final HandlerThread thread = threadOf.remove(player);
        if (thread != null)
        {
            thread.quitSafely();
        }
    }

    /** The thread a player is made on and tells its events on. */
    private static final class PlayerThread extends HandlerThread
    {
        @Nullable
        private MediaPlayer player;
        /** The thread tried to make its player. */
        private boolean tried;
        /** The one who asked went on without it. */
        private boolean late;

        PlayerThread(final String name)
        {
            super(name);
        }

        @Override
        protected void onLooperPrepared()
        {
            MediaPlayer made = null;
            try
            {
                made = new MediaPlayer();
            }
            catch (RuntimeException e)
            {
                HelperGeneric.logI(TAG, "player thread:EE:" + e.getMessage());
            }
            final boolean letGo;
            synchronized (this)
            {
                player = made;
                tried = true;
                letGo = late || made == null;
                notifyAll();
            }
            if (letGo)
            {
                if (made != null)
                {
                    try
                    {
                        made.release();
                    }
                    catch (Exception ignored)
                    {
                    }
                }
                quit();
            }
        }

        /** Its player, or null when none came within {@code ms}: then the thread lets go of a late one and ends. */
        @Nullable
        synchronized MediaPlayer take(final long ms)
        {
            final long until = System.nanoTime() + ms * 1_000_000L;
            try
            {
                while (!tried)
                {
                    final long left = until - System.nanoTime();
                    if (left <= 0L)
                    {
                        break;
                    }
                    wait(Math.max(1L, left / 1_000_000L));
                }
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            if (!tried)
            {
                late = true;
                return null;
            }
            return player;
        }
    }

    // ---------------------------------------------------------------- speed

    // KHANDAQ (testers' ideas, 0.2.67): voice notes play at 1x, 1.5x or 2x (VoicePlaybackSpeed), the pill on
    // the note that plays goes to the next; the bubbles of both directions call these. KHANDAQ (owner, 30.11): and
    // 1.25x, for audio files too; a change of speed keeps the place, the player is neither reset nor sought.

    /** A tap on the speed pill: the next speed, kept, and at once on the note that plays. */
    public static float cycleSpeed(final Context context)
    {
        final float speed = VoicePlaybackSpeed.cycle(PreferenceManager.getDefaultSharedPreferences(context));
        synchronized (ChatVoicePlaybackManager.class)
        {
            applySpeed();
        }
        notifyTickOnUi();
        return speed;
    }

    /** What the pill shows: "1.5x", in the digits of the app's language. */
    public static String speedLabel(final Context context)
    {
        return context.getString(R.string.air_voice_speed_format, speedNumber(context));
    }

    /** What TalkBack says of the pill: "Playback speed 1.5". */
    public static String speedDescription(final Context context)
    {
        return context.getString(R.string.air_voice_speed_a11y, speedNumber(context));
    }

    /** KHANDAQ (29.11): the speed notes play at, for the knob that moves on by itself between ticks. */
    public static float speed()
    {
        return VoicePlaybackSpeed.current;
    }

    private static String speedNumber(final Context context)
    {
        return VoicePlaybackSpeed.number(AirUi.locale(context), VoicePlaybackSpeed.current);
    }

    /**
     * The speed on the player while it plays, with the pitch kept. Only while it plays: on a paused player a
     * speed in setPlaybackParams starts it, so play() sets the speed after each start instead.
     */
    private static void applySpeed()
    {
        try
        {
            if (mp != null && prepared && mp.isPlaying())
            {
                mp.setPlaybackParams(VoicePlaybackSpeed.params(VoicePlaybackSpeed.current));
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "applySpeed:EE:" + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- state queries

    public static synchronized boolean isPlaying()
    {
        try
        {
            return mp != null && prepared && mp.isPlaying();
        }
        catch (Exception e)
        {
            return false;
        }
    }

    public static synchronized boolean isActivePath(final String path)
    {
        return path != null && path.equals(activePath);
    }

    public static synchronized int positionMs(final String path)
    {
        if (path == null)
        {
            return 0;
        }
        if (path.equals(activePath) && mp != null && prepared)
        {
            try
            {
                return mp.getCurrentPosition();
            }
            catch (Exception ignored)
            {
            }
        }
        final Integer saved = savedPosMs.get(path);
        return saved != null ? saved : 0;
    }

    /**
     * Duration of a voice file. Cached; on a cache miss a short-lived probe player reads it once
     * (that is what every bubble bind used to do anyway — now it happens once per file per session).
     */
    public static int durationMs(final String path, final boolean vfs)
    {
        if (path == null)
        {
            return 0;
        }
        final Integer cached = durationsMs.get(path);
        if (cached != null)
        {
            return cached;
        }
        MediaPlayer probe = null;
        try
        {
            probe = new MediaPlayer();
            setSource(probe, path, vfs);
            probe.prepare();
            final int dur = probe.getDuration();
            durationsMs.put(path, dur);
            return dur;
        }
        catch (Exception e)
        {
            return 0;
        }
        finally
        {
            if (probe != null)
            {
                try
                {
                    probe.release();
                }
                catch (Exception ignored)
                {
                }
            }
        }
    }

    // ---------------------------------------------------------------- listeners

    public static void attach(final Listener l)
    {
        if (l == null)
        {
            return;
        }
        for (Iterator<WeakReference<Listener>> it = listeners.iterator(); it.hasNext(); )
        {
            final Listener existing = it.next().get();
            if (existing == l)
            {
                return;
            }
        }
        prune();
        listeners.add(new WeakReference<>(l));
    }

    private static void prune()
    {
        for (WeakReference<Listener> ref : listeners)
        {
            if (ref.get() == null)
            {
                listeners.remove(ref);
            }
        }
    }

    // ---------------------------------------------------------------- internals

    /**
     * What the player of {@code path} tells: its end, an error, a seek done. KHANDAQ (task 49): a player let go for
     * another route (rebuild) tells nothing.
     */
    private static void wire(final MediaPlayer target, final String path)
    {
        target.setOnCompletionListener(new MediaPlayer.OnCompletionListener()
        {
            @Override
            public void onCompletion(MediaPlayer player)
            {
                onMain(() -> {
                    // finished: forget the resume position so the next play starts from 0
                    final Long seekLeft;
                    synchronized (ChatVoicePlaybackManager.class)
                    {
                        if (player != mp)
                        {
                            return;
                        }
                        if (activePath != null)
                        {
                            savedPosMs.remove(activePath);
                        }
                        seekLeft = handSeekLeftMs.remove(path);
                        try
                        {
                            player.seekTo(0);
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                    notifyTickOnUi();
                    // KHANDAQ (task 29): it reached the end of its file by playing; the next one may start
                    // (PlayNextChain), once the bubbles heard that this one is at rest; else the focus goes.
                    ui.post(() -> PlayNextChain.voiceEnded(path, seekLeft));
                    PlaybackFocus.settle();
                });
            }
        });
        target.setOnErrorListener(new MediaPlayer.OnErrorListener()
        {
            @Override
            public boolean onError(MediaPlayer player, int what, int extra)
            {
                onMain(() -> {
                    synchronized (ChatVoicePlaybackManager.class)
                    {
                        if (player != mp)
                        {
                            return;
                        }
                    }
                    stopAndForget(path);
                });
                return true;
            }
        });
        target.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener()
        {
            @Override
            public void onSeekComplete(MediaPlayer player)
            {
                onMain(() -> {
                    // KHANDAQ (#82): the knob hears at once that the player is where it was put, and the ticks go on
                    // for a note that plays: a player that calls itself paused while it seeks (some phones) stopped
                    // them at a tick that came meanwhile.
                    synchronized (ChatVoicePlaybackManager.class)
                    {
                        if ((player == mp) && isPlaying())
                        {
                            startTicker();
                        }
                    }
                    notifyTickOnUi();
                });
            }
        });
    }

    private static void setSource(final MediaPlayer player, final String path, final boolean vfs)
            throws java.io.IOException
    {
        if (vfs)
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            {
                player.setDataSource(new VFileMediaDataSource(
                        new info.guardianproject.iocipher.RandomAccessFile(path, "r")));
            }
            else
            {
                throw new java.io.IOException("VFS media needs Android M+");
            }
        }
        else
        {
            player.setDataSource(path);
        }
    }

    private static void rememberActivePosition()
    {
        try
        {
            if (activePath != null && mp != null && prepared)
            {
                savedPosMs.put(activePath, mp.getCurrentPosition());
            }
        }
        catch (Exception ignored)
        {
        }
    }

    private static void startTicker()
    {
        ui.removeCallbacks(ticker);
        ui.postDelayed(ticker, 400);
    }

    /** KHANDAQ (task 49): what a player told, on the main thread: at once when it is told there, else after it. */
    private static void onMain(final Runnable r)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            r.run();
        }
        else
        {
            ui.post(r);
        }
    }

    private static void notifyTickOnUi()
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            notifyTick();
        }
        else
        {
            ui.post(new Runnable()
            {
                @Override
                public void run()
                {
                    notifyTick();
                }
            });
        }
    }

    private static void notifyTick()
    {
        final String path;
        final boolean playing;
        final int pos;
        synchronized (ChatVoicePlaybackManager.class)
        {
            path = activePath;
            playing = isPlaying();
            pos = (path != null) ? positionMs(path) : 0;
        }
        for (WeakReference<Listener> ref : listeners)
        {
            final Listener l = ref.get();
            if (l == null)
            {
                listeners.remove(ref);
                continue;
            }
            try
            {
                l.onVoicePlaybackTick(path, playing, pos);
            }
            catch (Exception ignored)
            {
            }
        }
    }
}
