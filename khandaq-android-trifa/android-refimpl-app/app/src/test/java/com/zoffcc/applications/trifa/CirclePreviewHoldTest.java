package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;

import androidx.media3.exoplayer.ExoPlayer;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (APP-13 a15, docs/VIDEO-MESSAGES.md sections 1 and 6): a screen that comes over the conversation, a
 * call's, a dialog's or the recent apps, holds the preview of a circle: paused where it stands, saying Play, with
 * its Send and Delete; a call's screen also turns its sound off from then on, the file keeping its sound. A circle
 * that records is dropped, as before, and one still being finished after Stop comes to its preview so. The circle
 * goes with its conversation, and nothing is said: at Back, as its screen is destroyed (built again too) and as
 * another conversation comes in front, where a circle let go to be sent still goes; and the files that an app the
 * system stopped left in the cache are deleted as a conversation opens, never one this process began, and only in a
 * folder of the app's own (DeleteGuard). The recorder is made as begin() makes it, without the camera and the
 * codecs (CircleFramesTest), and with no overlay, whose drawings need the app's resources, which the unit tests
 * lack: the player's work runs on the app's player, the overlay's wiring is read from its source, and
 * CircleOverlayFocusDeviceTest runs the overlay on a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CirclePreviewHoldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final float EPS = 1e-4f;

    /** A folder outside the app's own, deleted after the test. */
    @Rule
    public final TemporaryFolder elsewhere = new TemporaryFolder();

    private final List<ActivityController<Activity>> screens = new ArrayList<>();
    /** What the recorder said over its conversation, in turn. */
    private final List<Integer> said = Collections.synchronizedList(new ArrayList<>());
    /** The names of the circles it sent, in turn. */
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private final CircleRecorder.Host host = new CircleRecorder.Host()
    {
        @Override
        public void send(final File file, final String name, final String tagHex)
        {
            sent.add(name);
        }

        @Override
        public void say(final int text)
        {
            said.add(text);
        }
    };

    @After
    public void noCircleAfter() throws Exception
    {
        field("current").set(null, null);
        work();
        for (final ActivityController<Activity> screen : screens)
        {
            screen.pause().stop().destroy();
        }
    }

    @Test
    public void a_screen_over_the_conversation_holds_the_preview_drops_a_live_circle_and_its_end_takes_all()
    {
        assertEquals("the preview, or a circle being finished", CircleRecorder.Away.HOLD,
                     CircleRecorder.away(false, false));
        assertEquals("a circle that records, as before", CircleRecorder.Away.DROP, CircleRecorder.away(true, false));
        assertEquals("Back: the preview goes", CircleRecorder.Away.GONE, CircleRecorder.away(false, true));
        assertEquals("Back: a circle that records goes", CircleRecorder.Away.GONE, CircleRecorder.away(true, true));
    }

    @Test
    public void the_preview_stays_with_its_file_under_a_screen_and_a_live_circle_is_dropped() throws Exception
    {
        final Activity chat = screen();
        final File file = file(chat, "circle_0a0b0c0d.mp4");
        previewing(chat, file);
        CircleRecorder.away(chat);
        assertTrue("under a screen over it, the preview stays", CircleRecorder.busy());
        work();
        assertTrue("and its file", file.exists());
        CircleRecorder.back(chat);
        assertTrue("back on the screen, it stays", CircleRecorder.busy());
        work();
        assertTrue("with its file", file.exists());

        field("current").set(null, null);
        ending(chat, true);
        CircleRecorder.away(chat);
        assertTrue("a circle being finished after Stop stays for its preview", CircleRecorder.busy());

        field("current").set(null, null);
        recorder(chat);
        CircleRecorder.away(chat);
        assertFalse("a circle that records is dropped", CircleRecorder.busy());
        assertEquals("nothing said", Collections.emptyList(), said);
    }

    @Test
    public void back_takes_a_circle_being_finished_with_its_conversation_and_nothing_is_said() throws Exception
    {
        final Activity chat = screen();
        final File file = file(chat, "circle_1a1b1c1d.mp4");
        final CircleRecorder ending = ending(chat, true);
        chat.finish();
        CircleRecorder.away(chat);
        assertFalse("at Back, the circle being finished goes at once", CircleRecorder.busy());
        finished(ending, made(file), VideoMessages.After.PREVIEW);
        work();
        assertFalse("its file deleted once made, no preview", file.exists());

        final CircleRecorder failing = ending(chat, true);
        CircleRecorder.away(chat);
        finished(failing, null, VideoMessages.After.PREVIEW);

        final File shown = file(chat, "circle_1e1e1e1e.mp4");
        previewing(chat, shown);
        CircleRecorder.away(chat);
        assertFalse("at Back, the preview goes", CircleRecorder.busy());
        work();
        assertFalse("with its file", shown.exists());
        assertEquals("nothing said, a failed finish neither", Collections.emptyList(), said);
    }

    @Test
    public void the_conversation_destroyed_takes_its_circle_and_another_ones_end_takes_none() throws Exception
    {
        final Activity chat = screen();
        final Activity other = screen();
        final File file = file(chat, "circle_2a2b2c2d.mp4");
        final CircleRecorder ending = ending(chat, true);
        CircleRecorder.away(chat);
        CircleRecorder.gone(other);
        assertTrue("the end of another conversation takes none", CircleRecorder.busy());
        CircleRecorder.gone(chat);
        assertFalse("its own end takes it at once", CircleRecorder.busy());
        finished(ending, made(file), VideoMessages.After.PREVIEW);
        work();
        assertFalse("its file deleted once made, no preview", file.exists());

        final CircleRecorder failing = ending(chat, true);
        CircleRecorder.gone(chat);
        finished(failing, null, VideoMessages.After.PREVIEW);

        final File shown = file(chat, "circle_2e2e2e2e.mp4");
        previewing(chat, shown);
        CircleRecorder.away(chat);
        CircleRecorder.gone(chat);
        assertFalse("the screen built again: the preview goes", CircleRecorder.busy());
        work();
        assertFalse("with its file", shown.exists());
        assertEquals("nothing said, a failed finish neither", Collections.emptyList(), said);
    }

    @Test
    public void another_conversation_in_front_takes_the_circle_of_the_first() throws Exception
    {
        final Activity chat = screen();
        final Activity other = screen();
        final File shown = file(chat, "circle_3e3e3e3e.mp4");
        previewing(chat, shown);
        CircleRecorder.away(chat);
        CircleRecorder.back(other);
        assertFalse("another conversation in front: the preview of the first goes", CircleRecorder.busy());
        work();
        assertFalse("with its file", shown.exists());

        final File file = file(chat, "circle_3a3b3c3d.mp4");
        final CircleRecorder ending = ending(chat, true);
        CircleRecorder.away(chat);
        CircleRecorder.back(other);
        assertFalse("and a circle of the first being finished, at once", CircleRecorder.busy());
        finished(ending, made(file), VideoMessages.After.PREVIEW);
        work();
        assertFalse("its file deleted once made, no preview", file.exists());
        assertEquals("nothing said", Collections.emptyList(), said);
    }

    @Test
    public void a_circle_let_go_to_be_sent_still_goes_as_its_conversation_goes() throws Exception
    {
        final Activity chat = screen();
        final File file = file(chat, "circle_4a4b4c4d.mp4");
        final CircleRecorder ending = ending(chat, false);
        chat.finish();
        CircleRecorder.away(chat);
        finished(ending, made(file), VideoMessages.After.SEND);
        work();
        assertEquals("sent", Collections.singletonList(file.getName()), sent);
        assertFalse("and its file deleted", file.exists());
        assertEquals("nothing said", Collections.emptyList(), said);
    }

    @Test
    public void the_held_player_is_paused_and_a_calls_screen_turns_its_sound_off_from_then_on()
    {
        final ExoPlayer player = new ExoPlayer.Builder(screen()).build();
        try
        {
            player.play();
            CircleOverlay.hold(player, false);
            assertFalse("under a screen over it, paused", player.getPlayWhenReady());
            assertEquals("with its sound", 1f, player.getVolume(), EPS);
            CircleOverlay.toggle(player);
            assertTrue("the first tap plays it on", player.getPlayWhenReady());
            assertEquals("with its sound", 1f, player.getVolume(), EPS);

            CircleOverlay.hold(player, true);
            assertFalse("under a call's screen, paused", player.getPlayWhenReady());
            assertEquals("with no sound", 0f, player.getVolume(), EPS);
            CircleOverlay.quiet(player, false);
            assertEquals("the call over: no sound from then on", 0f, player.getVolume(), EPS);
            CircleOverlay.toggle(player);
            assertTrue("the first tap plays it on", player.getPlayWhenReady());
            assertEquals("with no sound", 0f, player.getVolume(), EPS);
        }
        finally
        {
            player.release();
        }
    }

    @Test
    public void a_tap_that_plays_the_preview_in_a_call_plays_it_with_no_sound()
    {
        final ExoPlayer player = new ExoPlayer.Builder(screen()).build();
        try
        {
            CircleOverlay.quiet(player, false);
            CircleOverlay.toggle(player);
            assertTrue(player.getPlayWhenReady());
            assertEquals("no call: with its sound", 1f, player.getVolume(), EPS);
            CircleOverlay.toggle(player);
            CircleOverlay.quiet(player, true);
            CircleOverlay.toggle(player);
            assertTrue(player.getPlayWhenReady());
            assertEquals("in a call: with no sound", 0f, player.getVolume(), EPS);
        }
        finally
        {
            player.release();
        }
    }

    @Test
    public void the_overlay_pauses_its_player_before_it_says_play_and_a_tap_asks_for_a_call_first()
    {
        final String overlay = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "CircleOverlay.java"));
        assertEquals("held: paused, then it says what a tap does",
                     "{if(player==null){return;}hold(player,call);sayPreview();}",
                     ChatPinsTest.body(overlay, "voidhold(finalbooleancall)"));
        assertEquals("{player.pause();quiet(player,call);}",
                     ChatPinsTest.body(overlay, "staticvoidhold(finalPlayerplayer,finalbooleancall)"));
        assertEquals("the player's sound off, the file as it is", "{if(call){player.setVolume(0f);}}",
                     ChatPinsTest.body(overlay, "staticvoidquiet(finalPlayerplayer,finalbooleancall)"));
        assertEquals("{if(player!=null){quiet(player,call);}}",
                     ChatPinsTest.body(overlay, "voidquiet(finalbooleancall)"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(overlay, "voidtogglePreview()"), "if(player==null){return;}",
                                   "quiet(player,KhandaqSounds.inCall(getContext()));", "toggle(player);",
                                   "sayPreview();");
        assertEquals("the sound set nowhere else", overlay.indexOf("setVolume("), overlay.lastIndexOf("setVolume("));
    }

    @Test
    public void the_recorder_holds_its_preview_under_a_screen_and_one_finished_there_comes_held()
    {
        final String recorder = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "CircleRecorder.java"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(recorder, "privatevoidhold()"), "away=true;",
                                   "muted=muted||KhandaqSounds.inCall(activity);",
                                   "if(previewing!=null&&overlay!=null){overlay.hold(muted);}");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(recorder, "privatevoidfinished("), "casePREVIEW:",
                                   "previewing=made;", "overlay.showPreview(made.file);", "if(away){hold();}",
                                   "else{overlay.quiet(muted);}", "return;");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(recorder, "staticvoidback(finalActivityactivity)"),
                                   "r.away=false;", "r.muted=r.muted||KhandaqSounds.inCall(activity);",
                                   "if(r.previewing!=null&&r.overlay!=null){r.overlay.quiet(r.muted);}");
    }

    @Test
    public void the_sweep_deletes_what_a_stopped_app_left_and_keeps_a_circle_begun_while_it_waits() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final File dir = new File(context.getCacheDir(), "circles");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final String old = "circle_0f0e0d0c.mp4";
        final File[] left = {touch(new File(dir, old)), touch(new File(dir, "retry_" + old)),
                             touch(new File(dir, "." + old + ".clean"))};
        final CountDownLatch sending = new CountDownLatch(1);
        // A send that takes its time on the worker thread, ahead of the sweep.
        workThread().execute(() -> {
            try
            {
                sending.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        CircleRecorder.sweep(context);
        final File begun = CircleRecorder.newFile(dir);
        final File[] kept = {touch(begun), touch(new File(dir, "retry_" + begun.getName())),
                             touch(new File(dir, "." + begun.getName() + ".clean"))};
        sending.countDown();
        work();
        for (final File f : left)
        {
            assertFalse("left by a stopped app: " + f.getName(), f.exists());
        }
        for (final File f : kept)
        {
            assertTrue("begun while the sweep waited: " + f.getName(), f.exists());
            assertTrue(f.delete());
        }
    }

    @Test
    public void the_sweep_goes_only_into_a_folder_of_the_apps_own() throws Exception
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final File cache = elsewhere.newFolder("cache");
        final Context outside = new ContextWrapper(app)
        {
            @Override
            public File getCacheDir()
            {
                return cache;
            }
        };
        final File dir = new File(cache, "circles");
        assertTrue(dir.mkdirs());
        assertFalse("a folder of the test that is not the app's own", DeleteGuard.allows(app, dir));
        final File old = touch(new File(dir, "circle_0f0e0d0c.mp4"));
        CircleRecorder.sweep(outside);
        work();
        assertTrue("a folder the delete guard refuses keeps its files", old.exists());
    }

    // ---- the recorder, as begin() and end() leave it, with no camera, no encoder and no overlay ----

    private Activity screen()
    {
        final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
        screens.add(screen);
        return screen.get();
    }

    /** A circle of {@code chat} that records, the one in the app. */
    private CircleRecorder recorder(final Activity chat) throws Exception
    {
        final Constructor<CircleRecorder> make =
                CircleRecorder.class.getDeclaredConstructor(Activity.class, CircleRecorder.Host.class);
        make.setAccessible(true);
        final CircleRecorder recorder = make.newInstance(chat, host);
        field("current").set(null, recorder);
        return recorder;
    }

    /** A circle stopped ({@code locked}) or let go whose file is being finished, as end() leaves it. */
    private CircleRecorder ending(final Activity chat, final boolean locked) throws Exception
    {
        final CircleRecorder recorder = recorder(chat);
        field("locked").setBoolean(recorder, locked);
        field("ending").setBoolean(recorder, true);
        return recorder;
    }

    /** A circle in its preview of {@code file}, as finished() leaves it. */
    private void previewing(final Activity chat, final File file) throws Exception
    {
        field("previewing").set(ending(chat, true), made(file));
    }

    private static CircleRecorder.Made made(final File file)
    {
        return new CircleRecorder.Made(file, file.getName(),
                                       VideoMessages.writeTagHex(5_000L, 480, new byte[VideoMessages.RANDOM_BYTES]),
                                       5_000L);
    }

    /** The file finished on the worker thread comes back to the main thread (end()). */
    private static void finished(final CircleRecorder recorder, final CircleRecorder.Made made,
                                 final VideoMessages.After after) throws Exception
    {
        final Method m = CircleRecorder.class.getDeclaredMethod("finished", CircleRecorder.Made.class,
                                                                VideoMessages.After.class);
        m.setAccessible(true);
        m.invoke(recorder, made, after);
    }

    private static File file(final Context context, final String name) throws IOException
    {
        final File dir = new File(context.getCacheDir(), "circles");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        return touch(new File(dir, name));
    }

    private static File touch(final File file) throws IOException
    {
        assertTrue(file.getName(), file.exists() || file.createNewFile());
        return file;
    }

    private static ExecutorService workThread() throws Exception
    {
        return (ExecutorService) field("WORK").get(null);
    }

    /** What waits on the recorder's worker thread done. */
    private static void work() throws Exception
    {
        workThread().submit(() -> {
        }).get(10, TimeUnit.SECONDS);
    }

    private static Field field(final String name) throws NoSuchFieldException
    {
        final Field f = CircleRecorder.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
}
