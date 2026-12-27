package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 26): how circles play in the conversation (docs/VIDEO-MESSAGES.md section 5), with the player the app
 * uses for videos (Media3 ExoPlayer, MediaViewerActivity). Once here a circle autoplays muted and looping while it is
 * at least half on screen; at most one does, the one nearest the end of the log; none with reduced motion
 * (AirUi.reducedMotion: the system's animator scale at 0) or in Battery Saver (PowerManager, and its broadcast), and
 * none while one plays with sound. A tap plays it with sound from the start on the media stream, the way a voice note
 * plays: it grows to 280 (at once with reduced motion), its ring runs, its plate counts the time left down; a second
 * tap pauses; scrolling it away, playing another one or leaving the conversation stops it and it shrinks back. Played
 * with sound to its end, a circle of theirs loses its unread dot (CircleRows.markPlayed); a muted autoplay never does.
 * Everything on the main thread; a file of the encrypted store is opened as a video's is (ChatMediaHelper).
 */
final class CirclePlayback
{
    private static final String TAG = "trifa.CirclePlayback";
    /** The share of a circle on screen it needs to autoplay, and to go on playing with sound. */
    static final float SHOWN_SHARE = 0.5f;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService OPEN = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "circle-open");
        t.setDaemon(true);
        return t;
    });

    /** The tiles on screen now. */
    private static final Set<CircleTileView> TILES = Collections.newSetFromMap(new WeakHashMap<>());
    /** The lists whose scrolling is heard. */
    private static final Set<RecyclerView> LISTS = Collections.newSetFromMap(new WeakHashMap<>());

    @Nullable
    private static ExoPlayer player;
    @Nullable
    private static CircleTileView playing;
    /** The tile that plays plays with sound (else muted, looping). */
    private static boolean sound;
    private static boolean paused;
    /** A file being opened for this tile. */
    @Nullable
    private static CircleTileView opening;
    private static boolean powerWatched;
    @VisibleForTesting
    static Boolean powerSaverForTests = null;
    @VisibleForTesting
    static Boolean reducedMotionForTests = null;
    /** The players made and not released yet: one at most (CirclePlaybackTest). */
    @VisibleForTesting
    static int livePlayers;

    /** Where a player stands, in ms: CirclePlaybackTest gives one of its own, as nothing is decoded there. */
    interface Playhead
    {
        long durationMs();

        long positionMs();
    }

    @VisibleForTesting
    static Playhead playheadForTests = null;

    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md): the circle the chain plays next (PlayNextChain), with sound once at least
     * half of it is on screen, until {@link #nextUntil} (uptime); none: NO_NEXT.
     */
    private static final long NO_NEXT = Long.MIN_VALUE;
    private static long nextRow = NO_NEXT;
    private static boolean nextGroup;
    private static long nextUntil;

    /**
     * KHANDAQ (APP-10, 15.12.2026): the ring and the plate of the circle that plays with sound, once a frame of the
     * screen (CircleFrames), where a timer of 100 ms stepped them 10 times a second.
     */
    private static final CircleFrames RING = new CircleFrames(CirclePlayback::tick);
    private static final Runnable UPDATE = CirclePlayback::update;
    /** The time for the next circle to come on screen is up (task 29); not UPDATE, which soon() takes back. */
    private static final Runnable NEXT_TIME_UP = CirclePlayback::update;

    private static final RecyclerView.OnScrollListener SCROLL = new RecyclerView.OnScrollListener()
    {
        @Override
        public void onScrolled(final RecyclerView recyclerView, final int dx, final int dy)
        {
            soon();
        }
    };

    private CirclePlayback()
    {
    }

    // ---- the choice (plain, for the tests) ----

    /** A circle on screen as the choice sees it. */
    static final class Candidate
    {
        /** How much of it is on screen, 0 to 1. */
        final float shown;
        /** Its bottom on screen: the larger, the nearer the end of the log. */
        final int bottom;
        /** Its file is here. */
        final boolean here;

        Candidate(final float shown, final int bottom, final boolean here)
        {
            this.shown = shown;
            this.bottom = bottom;
            this.here = here;
        }
    }

    /**
     * Which circle autoplays: the one nearest the end of the log of those here and at least half on screen; -1 for none,
     * and none with reduced motion, in the power saver, or while one plays with sound.
     */
    static int autoplay(final List<Candidate> circles, final boolean reducedMotion, final boolean powerSaver,
                        final boolean soundPlays)
    {
        if (reducedMotion || powerSaver || soundPlays)
        {
            return -1;
        }
        int best = -1;
        for (int i = 0; i < circles.size(); i++)
        {
            final Candidate c = circles.get(i);
            if (!c.here || c.shown < SHOWN_SHARE)
            {
                continue;
            }
            if (best < 0 || c.bottom > circles.get(best).bottom)
            {
                best = i;
            }
        }
        return best;
    }

    /** Whether a circle playing with sound goes on: while at least half of it is on screen. */
    static boolean keepsSound(final float shown)
    {
        return shown >= SHOWN_SHARE;
    }

    /** Whether playing ends the unread dot: only with sound, to its end. */
    static boolean clearsDot(final boolean withSound, final boolean toTheEnd)
    {
        return withSound && toTheEnd;
    }

    // ---- the tiles ----

    static void attached(final CircleTileView tile, @Nullable final RecyclerView list)
    {
        TILES.add(tile);
        if (list != null && LISTS.add(list))
        {
            list.addOnScrollListener(SCROLL);
        }
        watchPower(tile.getContext());
        soon();
    }

    static void detached(final CircleTileView tile)
    {
        TILES.remove(tile);
        if (tile == playing || tile == opening)
        {
            stop();
        }
        soon();
    }

    static void bound(final CircleTileView tile)
    {
        soon();
    }

    /** The tile shows another circle now: what played in it stops. */
    static void released(final CircleTileView tile)
    {
        if (tile == playing || tile == opening)
        {
            stop();
        }
    }

    static boolean isPlaying(final CircleTileView tile)
    {
        return tile == playing && player != null;
    }

    static boolean isSounding(final CircleTileView tile)
    {
        return isPlaying(tile) && sound;
    }

    /** Leaving the conversation, or a recording starts: everything stops, and no next one starts (task 29). */
    static void stopAll()
    {
        stop();
        PlayNextChain.cancel();
    }

    /**
     * KHANDAQ (task 29): the chain plays this circle next, with sound as a tap plays it, once at least half of it is on
     * screen within {@code withinMs} (the log may be on its way to it); else the chain ends at it.
     */
    static void playWhenShown(final boolean group, final long rowId, final long withinMs)
    {
        nextGroup = group;
        nextRow = rowId;
        nextUntil = android.os.SystemClock.uptimeMillis() + withinMs;
        soon();
        MAIN.removeCallbacks(NEXT_TIME_UP);
        MAIN.postDelayed(NEXT_TIME_UP, withinMs + 1L);
    }

    /** No circle waits to be played next. */
    static void forgetNext()
    {
        nextRow = NO_NEXT;
        MAIN.removeCallbacks(NEXT_TIME_UP);
        PlaybackFocus.settle();
    }

    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md): a voice note starts: a circle that plays with sound stops and shrinks back,
     * one sound at a time, as a circle's tap pauses a voice note.
     */
    static void stopSound()
    {
        if (playing != null && sound)
        {
            stop();
            soon();
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the message of this row went at its end. Its circle stops
     * at once, with sound or muted, and the chain goes no further than it; a chain that waited to play it next waits no
     * more. The list takes the row's tile out a moment later, which stopped it only then.
     */
    static void messageGone(final boolean group, final long rowId)
    {
        if (nextRow == rowId && nextGroup == group)
        {
            forgetNext();
        }
        if (!showsRow(playing, group, rowId) && !showsRow(opening, group, rowId))
        {
            return;
        }
        stop();
        PlayNextChain.cancel();
        soon();
    }

    private static boolean showsRow(@Nullable final CircleTileView tile, final boolean group, final long rowId)
    {
        final CircleTileView.Binding b = tile == null ? null : tile.binding();
        return b != null && b.group == group && b.rowId == rowId;
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): the circle of this row plays with sound now, not paused, or waits
     * to be played next (playWhenShown): what the chain says of it is still to the point.
     */
    static boolean playsOrWaits(final boolean group, final long rowId)
    {
        return ((nextRow == rowId) && (nextGroup == group)) || (soundPlays() && showsRow(playing, group, rowId));
    }

    /** A circle plays with sound now, not paused (PlaybackFocus). */
    static boolean soundPlays()
    {
        return playing != null && player != null && sound && !paused;
    }

    /**
     * The audio focus went (PlaybackFocus), or a recording starts (ChatVoiceSessionHelper): the circle that plays with
     * sound pauses, as a second tap pauses it.
     */
    static void pauseSound()
    {
        if (soundPlays())
        {
            paused = true;
            player.pause();
        }
    }

    @VisibleForTesting
    static boolean waitsForNext()
    {
        return nextRow != NO_NEXT;
    }

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the sound went to the earpiece or came back (EarPlayback). The
     * circle that plays with sound takes the voice call's usage there, or the media's again, where it is: the player
     * makes its audio again with a short gap, and the audio focus is not its own, so any usage goes.
     */
    static void routeChanged()
    {
        final ExoPlayer p = player;
        if (p != null && sound)
        {
            p.setAudioAttributes(attributes(EarPlayback.atTheEar()), false);
        }
    }

    /** The voice call's usage at the ear, the media's elsewhere. */
    static AudioAttributes attributes(final boolean ear)
    {
        return ear ? new AudioAttributes.Builder().setUsage(C.USAGE_VOICE_COMMUNICATION)
                                                  .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
                   : new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                                                  .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build();
    }

    /** The usage of the circle that plays with sound, -1 for none (the tests). */
    @VisibleForTesting
    static int soundUsage()
    {
        final ExoPlayer p = player;
        return (p != null && sound) ? p.getAudioAttributes().usage : -1;
    }

    /** The circle the chain plays next is at least half on screen: it plays with sound; true when it did. */
    private static boolean playNextIfShown()
    {
        if (nextRow == NO_NEXT)
        {
            return false;
        }
        if (android.os.SystemClock.uptimeMillis() > nextUntil)
        {
            nextRow = NO_NEXT;
            PlaybackFocus.settle();
            return false;
        }
        for (final CircleTileView t : TILES)
        {
            final CircleTileView.Binding b = t.binding();
            if (b == null || b.rowId != nextRow || b.group != nextGroup || !b.here || !t.isAttachedToWindow()
                || !keepsSound(shown(t)))
            {
                continue;
            }
            nextRow = NO_NEXT;
            stop();
            open(t, true);
            return true;
        }
        return false;
    }

    private static void soon()
    {
        MAIN.removeCallbacks(UPDATE);
        MAIN.post(UPDATE);
    }

    /** What plays follows what is on screen. */
    static void update()
    {
        if (playNextIfShown())
        {
            return;
        }
        final CircleTileView now = playing;
        if (now != null && sound)
        {
            if (!keepsSound(shown(now)))
            {
                // Scrolled away: it stops and shrinks back.
                stop();
            }
            else
            {
                return;
            }
        }
        final List<CircleTileView> tiles = new ArrayList<>();
        final List<Candidate> circles = new ArrayList<>();
        for (final CircleTileView t : TILES)
        {
            final CircleTileView.Binding b = t.binding();
            if (b == null || !t.isAttachedToWindow() || !t.isShown())
            {
                continue;
            }
            // Where it ends in the window: the lower, the nearer the end of the log (the newest row is at the bottom).
            final Rect visible = new Rect();
            final boolean any = t.getGlobalVisibleRect(visible);
            tiles.add(t);
            circles.add(new Candidate(shown(t), any ? visible.bottom : Integer.MIN_VALUE, b.here));
        }
        final Context context = tiles.isEmpty() ? null : tiles.get(0).getContext();
        final int chosen = autoplay(circles, reducedMotion(), context != null && powerSaver(context), false);
        final CircleTileView target = (chosen < 0) ? null : tiles.get(chosen);
        if (target == playing || (target != null && target == opening))
        {
            return;
        }
        stop();
        if (target != null)
        {
            open(target, false);
        }
    }

    /** A tap on a circle that is here: with sound from the start, or a pause, or on again after a pause. */
    static void tap(final CircleTileView tile)
    {
        if (tile == playing && sound && player != null)
        {
            if (paused)
            {
                paused = false;
                player.play();
                RING.start();
                // KHANDAQ (task 29): on again, it holds the audio focus again (PlaybackFocus).
                PlaybackFocus.take();
            }
            else
            {
                paused = true;
                player.pause();
                PlaybackFocus.settle();
            }
            return;
        }
        stop();
        // A voice note that plays stops: one sound at a time. KHANDAQ (task 29): and no next one the chain waits for
        // starts after this tap.
        ChatVoicePlaybackManager.pause();
        PlayNextChain.cancel();
        open(tile, true);
    }

    /** The screen reader's Play: with sound from the start, or on again after a pause. */
    static void play(final CircleTileView tile)
    {
        if (tile == playing && sound && !paused)
        {
            return;
        }
        tap(tile);
    }

    /** The screen reader's Pause: only what plays with sound. */
    static void pause(final CircleTileView tile)
    {
        if (tile == playing && sound && !paused)
        {
            tap(tile);
        }
    }

    // ---- the player ----

    private static void open(final CircleTileView tile, final boolean withSound)
    {
        final CircleTileView.Binding b = tile.binding();
        if (b == null || !b.here || b.path == null)
        {
            return;
        }
        opening = tile;
        final Context app = tile.getContext().getApplicationContext();
        final String path = b.path;
        final boolean framework = b.storageFramework;
        OPEN.execute(() -> {
            Uri uri = null;
            try
            {
                uri = ChatMediaHelper.resolvePlaybackUri(app, path, null, framework, "video/mp4");
            }
            catch (Exception e)
            {
                Log.i(TAG, "open: not playable");
            }
            final Uri found = uri;
            MAIN.post(() -> {
                if (opening != tile)
                {
                    return;
                }
                opening = null;
                if (found != null && tile.isAttachedToWindow())
                {
                    start(tile, found, withSound);
                }
            });
        });
    }

    private static void start(final CircleTileView tile, final Uri uri, final boolean withSound)
    {
        final ExoPlayer p = new ExoPlayer.Builder(tile.getContext()).build();
        // The media stream, as a voice note plays; muted while it autoplays. KHANDAQ (task 49): with sound at the ear
        // (the next one of a chain), the voice call's.
        p.setAudioAttributes(attributes(withSound && EarPlayback.atTheEar()), false);
        p.setVolume(withSound ? 1f : 0f);
        p.setRepeatMode(withSound ? Player.REPEAT_MODE_OFF : Player.REPEAT_MODE_ONE);
        p.setVideoTextureView(tile.video());
        p.setMediaItem(MediaItem.fromUri(uri));
        p.addListener(new Player.Listener()
        {
            @Override
            public void onRenderedFirstFrame()
            {
                if (playing == tile)
                {
                    tile.videoDrawn();
                }
            }

            @Override
            public void onPlaybackStateChanged(final int state)
            {
                if (state == Player.STATE_ENDED && playing == tile)
                {
                    ended(tile, sound);
                }
            }
        });
        player = p;
        livePlayers++;
        playing = tile;
        sound = withSound;
        paused = false;
        tile.showVideo(true);
        p.prepare();
        p.play();
        if (withSound)
        {
            tile.setGrown(true, true);
            RING.start();
            // KHANDAQ (task 29, docs/PLAY-NEXT.md section 9): with sound it holds the audio focus (PlaybackFocus).
            PlaybackFocus.take();
        }
    }

    /** The player of {@code tile} came to the end; package-private for CirclePlaybackTest. */
    static void ended(final CircleTileView tile, final boolean withSound)
    {
        final CircleTileView.Binding b = tile.binding();
        final boolean chained = withSound && b != null;
        if (b != null && !b.ours && clearsDot(withSound, true))
        {
            CircleRows.markPlayed(tile.getContext(), b.group, b.rowId);
            b.unread = false;
            tile.setDotShown(false);
            // KHANDAQ (task 26, 08.12.2026): and the screen reader no longer hears "not played yet".
            final Runnable spokenChanged = tile.spokenChanged;
            if (spokenChanged != null)
            {
                spokenChanged.run();
            }
        }
        stop();
        soon();
        // KHANDAQ (task 29, docs/PLAY-NEXT.md): played with sound to its end, the next one may start (PlayNextChain).
        if (chained)
        {
            PlayNextChain.circleEnded(b.group, b.rowId);
        }
    }

    /**
     * Once a frame while a circle plays with sound: the player's position, read once, moves its ring and its plate.
     * Paused, this frame shows where it stopped and is the last one until it plays on.
     */
    private static void tick()
    {
        final ExoPlayer p = player;
        final CircleTileView tile = playing;
        if (p == null || tile == null || !sound)
        {
            RING.stop();
            return;
        }
        final Playhead fake = playheadForTests;
        final long duration = (fake != null) ? fake.durationMs() : p.getDuration();
        final long position = (fake != null) ? fake.positionMs() : p.getCurrentPosition();
        if (duration > 0)
        {
            tile.setPlayed(position / (float) duration, duration - position);
        }
        if (paused)
        {
            RING.stop();
        }
    }

    private static void stop()
    {
        RING.stop();
        opening = null;
        final ExoPlayer p = player;
        final CircleTileView tile = playing;
        final boolean wasSound = sound;
        player = null;
        playing = null;
        sound = false;
        paused = false;
        if (p != null)
        {
            p.release();
            livePlayers--;
        }
        if (tile != null)
        {
            tile.showVideo(false);
            tile.videoGone();
            tile.setRest();
            if (wasSound)
            {
                tile.setGrown(false, true);
            }
        }
        if (wasSound)
        {
            PlaybackFocus.settle();
        }
    }

    // ---- what is on screen ----

    private static float shown(final CircleTileView tile)
    {
        final int area = tile.getWidth() * tile.getHeight();
        if (area <= 0 || !tile.isShown())
        {
            return 0f;
        }
        final Rect visible = new Rect();
        if (!tile.getGlobalVisibleRect(visible))
        {
            return 0f;
        }
        return (visible.width() * (float) visible.height()) / area;
    }

    static boolean reducedMotion()
    {
        return (reducedMotionForTests != null) ? reducedMotionForTests : AirUi.reducedMotion();
    }

    static boolean powerSaver(final Context context)
    {
        if (powerSaverForTests != null)
        {
            return powerSaverForTests;
        }
        final PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null && power.isPowerSaveMode();
    }

    /**
     * Battery Saver turned on stops the autoplay at once; turned off, it may start again. KHANDAQ (ANR, 17.12.2026):
     * registered once a process on OPEN, not on the main thread at the first circle shown (the emulator walk 9 caught
     * the main thread there, in a stop of 514 ms opening a chat with a circle); its news come on the main thread still.
     */
    private static void watchPower(final Context context)
    {
        if (powerWatched)
        {
            return;
        }
        powerWatched = true;
        final Context app = context.getApplicationContext();
        OPEN.execute(() -> {
            try
            {
                androidx.core.content.ContextCompat.registerReceiver(app, new BroadcastReceiver()
                {
                    @Override
                    public void onReceive(final Context c, final Intent intent)
                    {
                        if (!sound)
                        {
                            stop();
                        }
                        soon();
                    }
                }, new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                   androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
            }
            catch (Exception e)
            {
                Log.i(TAG, "power: not watched");
            }
        });
    }
}
