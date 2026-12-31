package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.MediaPlayer;
import android.os.HandlerThread;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestRule;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.util.DataSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): each voice note's player tells its events on a thread of its own,
 * made with it and ended once it is let go, so that what a player says as the route changes waits on no one; what it
 * tells comes to the bubbles and the chain on the main thread, as before. A player its thread made too late is let go
 * there, and route after route leaves one thread.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class VoicePlayerThreadsTest
{
    private static final int NOTE_MS = 180_000;
    private static final int SHORT_MS = 2_000;

    private final List<String> files = new ArrayList<>();
    private final List<MediaPlayer> made = new CopyOnWriteArrayList<>();
    private final Map<MediaPlayer, Thread> madeOn = new ConcurrentHashMap<>();
    private final List<String> ticks = new CopyOnWriteArrayList<>();
    private final ChatVoicePlaybackManager.Listener bubble =
            (path, playing, positionMs) -> ticks.add(onMain() + " " + playing + " " + positionMs);
    private ActivityController<Activity> screen;
    private Activity chat;
    private Context app;

    /** The app waits for the threads of the ear and of the players as long as the tests do. */
    @Rule
    public final TestRule patient = EarTestRig.patient();

    @Before
    public void aChat()
    {
        app = ApplicationProvider.getApplicationContext();
        EarPlayback.forget();
        ChatVoicePlaybackManager.releaseAll();
        EarTestRig.idle();
        PlaybackFocus.remember(app);
        ShadowMediaPlayer.setCreateListener((player, shadow) -> {
            made.add(player);
            madeOn.put(player, Thread.currentThread());
        });
        screen = Robolectric.buildActivity(Activity.class).setup();
        chat = screen.get();
        ChatVoicePlaybackManager.attach(bubble);
    }

    @After
    public void nothingPlays()
    {
        EarPlayback.forget();
        for (final String path : files)
        {
            ChatVoicePlaybackManager.stopAndForget(path);
        }
        ChatVoicePlaybackManager.releaseAll();
        PlaybackFocus.release();
        EarTestRig.idle();
        ShadowMediaPlayer.setCreateListener(null);
        PlaybackFocus.remember(null);
        PlayNextChain.cancel();
        VoicePlaybackSpeed.current = VoicePlaybackSpeed.NORMAL;
        screen.pause().stop().destroy();
    }

    @AfterClass
    public static void theAppWaitsAsOnAPhoneAgain()
    {
        EarTestRig.assertPhoneWaits();
    }

    @Test
    public void the_note_tells_its_events_off_the_main_thread()
    {
        final String note = file("voice_1A2B3C4D.file.m4a", NOTE_MS);

        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();

        assertTrue(ChatVoicePlaybackManager.isPlaying());
        final Thread events = threadOf(newest());
        assertNotSame("not on the main thread", Looper.getMainLooper().getThread(), events);
        assertTrue(events.isAlive());
        assertTrue(events.getName(), events.getName().startsWith(EarTestRig.PLAYER_THREADS));
        assertSame("made on its own thread", events, madeOn.get(newest()));
    }

    @Test
    public void at_the_ear_a_new_player_on_a_thread_of_its_own_and_the_old_one_ends()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        playing();
        final MediaPlayer before = newest();
        final Thread first = threadOf(before);

        phone.raised();

        final MediaPlayer after = newest();
        assertNotSame("a player made for the earpiece", before, after);
        final Thread second = threadOf(after);
        assertNotSame("a thread of its own", first, second);
        assertNotSame(Looper.getMainLooper().getThread(), second);
        assertTrue(second.isAlive());
        assertEquals("the old one let go", ShadowMediaPlayer.State.END, shadowOf(before).getState());
        assertFalse("and its thread ended", first.isAlive());
        assertEquals(List.of(second), EarTestRig.playerThreads());
        assertTrue(ChatVoicePlaybackManager.isPlaying());
    }

    @Test
    public void its_end_error_and_seek_reach_the_bubbles_and_the_chain_on_main()
    {
        final String song = file("song.m4a", NOTE_MS);
        ChatVoicePlaybackManager.play(song, false);
        EarTestRig.idle();
        ticks.clear();

        // A seek: the bubbles hear it as it is asked and once the player is there.
        ChatVoicePlaybackManager.seekTo(song, 60_000);
        EarTestRig.idle();
        assertTrue(ticks.toString(), ticks.size() >= 2);
        for (final String tick : ticks)
        {
            assertTrue(tick, tick.startsWith("main "));
        }

        // The end: nothing of it before the main thread runs, then the place goes and the bubbles hear it.
        final String note = file("voice_5E6F7A8B.file.m4a", SHORT_MS);
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        ticks.clear();
        ShadowSystemClock.advanceBy(Duration.ofMillis(SHORT_MS + 500L));
        EarTestRig.threadsAtRest();
        assertTrue("the place is kept until the main thread hears the end",
                   ChatVoicePlaybackManager.positionMs(note) > 0);
        assertEquals(List.of(), ticks);
        EarTestRig.idle();
        assertEquals(0, ChatVoicePlaybackManager.positionMs(note));
        assertFalse(ChatVoicePlaybackManager.isPlaying());
        assertTrue(ticks.toString(), ticks.contains("main false 0"));

        // An error: the note is taken back on the main thread, not before it runs.
        ChatVoicePlaybackManager.play(song, false);
        EarTestRig.idle();
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        shadowOf(newest()).postEvent(
                (player, shadow) -> shadow.invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0));
        EarTestRig.threadsAtRest();
        assertTrue("still the active note until the main thread runs", ChatVoicePlaybackManager.isActivePath(song));
        EarTestRig.idle();
        assertFalse(ChatVoicePlaybackManager.isActivePath(song));
        for (final String tick : ticks)
        {
            assertTrue(tick, tick.startsWith("main "));
        }
    }

    @Test
    public void an_event_does_not_wait_for_the_class_lock()
    {
        final String note = file("voice_1A2B3C4D.file.m4a", NOTE_MS);
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        final MediaPlayer player = newest();
        final CountDownLatch locked = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final Thread holder = new Thread(() -> {
            synchronized (ChatVoicePlaybackManager.class)
            {
                locked.countDown();
                // Held longer than the test waits for the event below: an event that waits for the lock fails.
                await(letGo, 2L * EarTestRig.HANG_MS);
            }
        }, "kq-test-lock");
        holder.start();
        await(locked, EarTestRig.HANG_MS);
        final CountDownLatch past = new CountDownLatch(1);
        final boolean went;
        try
        {
            shadowOf(player).postEvent((p, shadow) -> shadow.invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0));
            shadowOf(player).postEvent((p, shadow) -> past.countDown());
            went = await(past, EarTestRig.HANG_MS);
        }
        finally
        {
            letGo.countDown();
            join(holder);
        }
        assertTrue("the player's thread went on past its error while the lock was held", went);
        EarTestRig.idle();
        assertFalse("the error took the note back", ChatVoicePlaybackManager.isActivePath(note));
    }

    @Test
    public void after_releaseAll_no_player_thread_lives()
    {
        final String note = file("voice_1A2B3C4D.file.m4a", NOTE_MS);
        final String other = file("voice_5E6F7A8B.file.m4a", NOTE_MS);
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        final List<HandlerThread> before = EarTestRig.playerThreads();

        ChatVoicePlaybackManager.stopAndForget(note);
        EarTestRig.idle();
        assertEquals("the player stays, and its thread", before, EarTestRig.playerThreads());
        ChatVoicePlaybackManager.play(other, false);
        EarTestRig.idle();
        assertEquals("another note in the same player, on its thread", before, EarTestRig.playerThreads());

        ChatVoicePlaybackManager.releaseAll();
        EarTestRig.idle();
        assertEquals(List.of(), EarTestRig.playerThreads());
    }

    @Test
    public void a_late_event_of_a_player_let_go_reaches_nothing()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final String note = playing();
        final MediaPlayer before = newest();
        phone.raised();
        final MediaPlayer after = newest();
        assertNotSame(before, after);
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(before).getState());
        final int at = ChatVoicePlaybackManager.positionMs(note);

        // What the player let go might still have said, late: its end, then an error.
        shadowOf(before).invokeCompletionListener();
        shadowOf(before).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0);
        EarTestRig.idle();

        assertTrue("the note plays on in its new player", ChatVoicePlaybackManager.isPlaying());
        assertTrue(ChatVoicePlaybackManager.isActivePath(note));
        assertEquals("from where it was", at, ChatVoicePlaybackManager.positionMs(note));
        assertSame(after, newest());
    }

    @Test
    public void a_player_made_too_late_on_its_thread_is_let_go_with_it()
    {
        // The phone's half second, as this test is of it.
        ChatVoicePlaybackManager.playerWaitMsForTests = null;
        // The player's thread: 0 before it comes to its player, 1 held there, 2 let go.
        final AtomicInteger held = new AtomicInteger();
        final CountDownLatch letGo = new CountDownLatch(1);
        ShadowMediaPlayer.setCreateListener((player, shadow) -> {
            made.add(player);
            madeOn.put(player, Thread.currentThread());
            final boolean onItsThread = Thread.currentThread().getName().startsWith(EarTestRig.PLAYER_THREADS);
            if (onItsThread && held.compareAndSet(0, 1))
            {
                await(letGo, EarTestRig.HANG_MS);
                held.set(2);
            }
        });
        final String note = file("voice_1A2B3C4D.file.m4a", NOTE_MS);

        try
        {
            final long from = System.nanoTime();
            ChatVoicePlaybackManager.play(note, false);
            final long tookMs = (System.nanoTime() - from) / 1_000_000L;

            assertTrue("the main thread waited half a second: " + tookMs + " ms", tookMs >= 450L);
            // On a busy machine the player's thread may come to its player after the half second: late as well.
            assertTrue("then made one itself, not waiting for the player's thread, which is held",
                       held.get() != 2);
            assertTrue(ChatVoicePlaybackManager.isPlaying());
        }
        finally
        {
            // The late player's thread goes on, whatever the checks above said.
            letGo.countDown();
        }
        EarTestRig.idle();

        assertEquals("a player's thread was asked first, and let go", 2, held.get());
        assertEquals("the late one and the one that plays", 2, made.size());
        MediaPlayer late = null;
        int alive = 0;
        for (final MediaPlayer player : made)
        {
            if (madeOn.get(player) != Looper.getMainLooper().getThread())
            {
                late = player;
            }
            if (shadowOf(player).getState() != ShadowMediaPlayer.State.END)
            {
                alive++;
            }
        }
        assertNotNull(late);
        assertEquals("the late one is let go on its thread", ShadowMediaPlayer.State.END, shadowOf(late).getState());
        assertEquals("one player lives", 1, alive);
        assertEquals("and no thread of a player", List.of(), EarTestRig.playerThreads());
        assertTrue(ChatVoicePlaybackManager.isPlaying());
    }

    @Test
    public void five_route_changes_leave_one_player_thread()
    {
        final EarTestRig phone = EarTestRig.phone(app);
        final AudioDeviceInfo headphones = EarTestRig.device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP);
        playing();

        for (int change = 1; change <= 5; change++)
        {
            if (change % 2 == 1)
            {
                // To the ear: the headphones gone, the phone away and back.
                shadowOf(phone.audio).removeOutputDevice(headphones, true);
                EarTestRig.idle();
                phone.raised();
                assertTrue("change " + change, EarPlayback.atTheEar());
            }
            else
            {
                // Back without a pause: headphones at the ear.
                shadowOf(phone.audio).addOutputDevice(headphones, true);
                EarTestRig.idle();
                assertFalse("change " + change, EarPlayback.atTheEar());
            }
            assertTrue("change " + change + ": " + EarTestRig.playerThreads(),
                       EarTestRig.playerThreads().size() <= 2);
        }
        EarTestRig.idle();

        assertEquals("a player for each route", 6, made.size());
        final Set<Thread> threads = new HashSet<>();
        for (final MediaPlayer player : made)
        {
            threads.add(madeOn.get(player));
        }
        assertEquals("each on a thread of its own", 6, threads.size());
        assertEquals(1, EarTestRig.playerThreads().size());
        assertSame(threadOf(newest()), EarTestRig.playerThreads().get(0));
        assertTrue(ChatVoicePlaybackManager.isPlaying());
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** A voice note of 3 minutes plays in the chat on the screen, 10 seconds in. */
    private String playing()
    {
        EarPlayback.chatShown(chat);
        final String note = file("voice_1A2B3C4D.file.m4a", NOTE_MS);
        ChatVoicePlaybackManager.play(note, false);
        EarTestRig.idle();
        EarTestRig.clock(10_000L);
        assertTrue(ChatVoicePlaybackManager.isPlaying());
        return note;
    }

    private String file(final String name, final int ms)
    {
        final String path = "/kq-test/" + System.nanoTime() + "/" + name;
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(path), new ShadowMediaPlayer.MediaInfo(ms, 0));
        files.add(path);
        return path;
    }

    private MediaPlayer newest()
    {
        assertFalse("no player made", made.isEmpty());
        return made.get(made.size() - 1);
    }

    /** The thread a player tells its events on. */
    private static Thread threadOf(final MediaPlayer player)
    {
        return shadowOf(player).getHandler().getLooper().getThread();
    }

    private static String onMain()
    {
        return (Looper.myLooper() == Looper.getMainLooper()) ? "main" : Thread.currentThread().getName();
    }

    private static boolean await(final CountDownLatch latch, final long ms)
    {
        try
        {
            return latch.await(ms, TimeUnit.MILLISECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void join(final Thread thread)
    {
        try
        {
            thread.join(EarTestRig.HANG_MS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
