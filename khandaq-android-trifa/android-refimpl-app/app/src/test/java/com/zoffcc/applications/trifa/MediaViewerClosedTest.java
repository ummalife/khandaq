package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * A viewer of a photo or a video of an album lets its page go as it closes (26.12.2026, APP-13 level 2). The page a
 * viewer shows (MediaAlbumViewer.SHOWN, a WeakHashMap by viewer) holds a gesture detector, and its listener holds the
 * viewer: the value kept its own key, so every viewer opened from an album stayed in memory with its whole screen till
 * the app's process ended, on a phone as in the tests. Both viewers now let the page go in their onDestroy.
 * <p>
 * The two viewers are screens of the app (KqActivity, AppCompat), and the unit tests have neither the app's resources
 * nor its themes, so no unit test makes one (the 23 that build one of the app's screens stop at get()). Their onDestroy
 * is read in their code, as AutoDeleteWiringTest reads it; what it does is checked on a viewer of the test that takes
 * and lets go of its page as they do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaViewerClosedTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** Three photos of ours that are here, as the chat's album has them. */
    private final List<Object> rows = new ArrayList<>();
    /** The viewer that nothing is to hold once it closed; closed here if its test failed first. */
    private ActivityController<PhotoViewer> gone;

    @Before
    public void setUp() throws Exception
    {
        for (int i = 0; i < 3; i++)
        {
            final File file = folder.newFile("item-" + (i + 1) + ".jpg");
            Files.write(file.toPath(), new byte[]{1, 2, 3});
            final Message m = new Message();
            m.id = 901 + i;
            m.direction = 1;
            m.filename_fullpath = file.getAbsolutePath();
            m.text = file.getName();
            rows.add(m);
        }
    }

    @After
    public void tearDown()
    {
        if (gone != null)
        {
            gone.close();
        }
    }

    @Test
    public void both_viewers_let_their_page_go_in_their_on_destroy_and_nowhere_else()
    {
        final List<String> wrong = new ArrayList<>();
        for (final String name : new String[]{"ImageviewerActivity_SD.java", "MediaViewerActivity.java"})
        {
            final String code = bare(read(JAVA + name));
            if (!body(code, "protectedvoidonDestroy()").contains("MediaAlbumViewer.detach(this);"))
            {
                wrong.add(name + ": its onDestroy keeps the page of its album");
            }
            else if (code.split("MediaAlbumViewer\\.detach\\(", -1).length != 2)
            {
                wrong.add(name + ": it lets the page go elsewhere too, while it is still open");
            }
        }
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test
    public void a_viewer_that_closes_leaves_no_page_behind_and_one_still_open_keeps_its_own()
    {
        final ActivityController<PhotoViewer> first = screens.build(PhotoViewer.class, openedOn(0)).setup();
        final ActivityController<PhotoViewer> second = screens.build(PhotoViewer.class, openedOn(1)).setup();
        assertTrue("the first viewer pages", shown().containsKey(first.get()));
        assertTrue("the second viewer pages", shown().containsKey(second.get()));

        first.pause().stop().destroy();
        assertFalse("the viewer closed left its page", shown().containsKey(first.get()));
        assertTrue("the viewer still open lost its page", shown().containsKey(second.get()));

        second.pause().stop().destroy();
        assertFalse("the last viewer closed left its page", shown().containsKey(second.get()));
    }

    @Test
    public void a_viewer_closed_is_held_by_nothing_of_its_album()
    {
        final WeakReference<PhotoViewer> closed = closedAfterItPaged();
        for (int i = 0; (i < 10) && (closed.get() != null); i++)
        {
            shadowOf(Looper.getMainLooper()).idle();
            System.gc();
        }
        assertNull("the viewer closed is still held", closed.get());
    }

    /** A viewer opens on the first photo with its page, and closes; only a weak reference to it is given back. */
    private WeakReference<PhotoViewer> closedAfterItPaged()
    {
        gone = Robolectric.buildActivity(PhotoViewer.class, openedOn(0)).setup();
        assertTrue("the viewer pages", shown().containsKey(gone.get()));
        gone.pause().stop().destroy();
        final WeakReference<PhotoViewer> closed = new WeakReference<>(gone.get());
        gone = null;
        return closed;
    }

    /** The chat opens its album on the photo {@code at}: the intent of the viewer the chat starts. */
    private Intent openedOn(final int at)
    {
        final Activity chat = screens.build(Activity.class).setup().get();
        final List<int[]> places = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            places.add(new int[]{i + 1, rows.size()});
        }
        final List<String> captions = new ArrayList<>(Collections.nCopies(rows.size(), (String) null));
        MediaAlbumViewer.pages(chat, rows, places, captions, at);
        final Intent intent = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertNotNull("the album opened no viewer", intent);
        return intent;
    }

    private static Map<?, ?> shown()
    {
        return ReflectionHelpers.getStaticField(MediaAlbumViewer.class, "SHOWN");
    }

    /**
     * A viewer of a photo as the two of the app are to their album: it takes its page as it opens and lets it go as it
     * closes, in its onDestroy (theirs is read above).
     */
    public static class PhotoViewer extends Activity
    {
        @Override
        protected void onCreate(final Bundle savedInstanceState)
        {
            super.onCreate(savedInstanceState);
            MediaAlbumViewer.attach(this, MediaAlbumViewer.idOfCacheKey(getIntent().getStringExtra("image_cache_key")),
                                    null);
        }

        @Override
        protected void onDestroy()
        {
            MediaAlbumViewer.detach(this);
            super.onDestroy();
        }
    }
}
