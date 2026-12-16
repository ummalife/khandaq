package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;
import android.widget.ImageView;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView): a row of a
 * conference's members' drawer asks the database and the encrypted store for its photo off the main thread only
 * (DrawerPhotos), and an icon shows the photo of the row it is bound to, never one looked up for a row before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DrawerPhotosTest
{
    private static final String HELPER = "src/main/java/com/zoffcc/applications/trifa/ChatBubbleUiHelper.java";
    private static final String DRAWER_ICON = "final boolean isSelf, @Nullable final String groupId)";
    // Each test has keys of its own: what was found for a row is kept for the next binds (DrawerPhotos.known).
    private static final String AMINA = "A1".repeat(32);
    private static final String BILAL = "B2".repeat(32);
    private static final String DINA = "D4".repeat(32);
    private static final String ESA = "E5".repeat(32);
    private static final String FARID = "F6".repeat(32);

    /** The profile's tables in memory, each query kept with the thread that asked it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> tables = new CopyOnWriteArrayList<>();

        @Override
        public FriendList selectFromFriendList()
        {
            askedOn.add(Thread.currentThread());
            tables.add("FriendList");
            return super.selectFromFriendList();
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            askedOn.add(Thread.currentThread());
            tables.add("TRIFADatabaseGlobalsNew");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }
    }

    /** Friends and files as a test wants them; the threads that asked, kept. */
    private static class Store implements DrawerPhotos.Source
    {
        final Map<String, FriendList> friends = new HashMap<>();
        final Map<String, Long> sizes = new HashMap<>();
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> asked = new CopyOnWriteArrayList<>();
        String own;

        @Override
        public String ownPhoto()
        {
            askedOn.add(Thread.currentThread());
            asked.add("own");
            return own;
        }

        @Override
        public FriendList friend(final String key)
        {
            askedOn.add(Thread.currentThread());
            asked.add("friend " + key);
            return friends.get(key);
        }

        @Override
        public long size(final String path)
        {
            askedOn.add(Thread.currentThread());
            asked.add("size " + path);
            final Long size = sizes.get(path);
            return size == null ? 0L : size;
        }

        void photo(final String key, final String file, final long updated)
        {
            final FriendList friend = new FriendList();
            friend.tox_public_key_string = key;
            friend.avatar_pathname = "/avatars";
            friend.avatar_filename = file;
            friend.avatar_update_timestamp = updated;
            friends.put(key, friend);
            sizes.put("/avatars/" + file, 100L);
        }
    }

    private final List<Runnable> queued = new ArrayList<>();
    private DrawerPhotos.Source sourceBefore;
    private Executor readerBefore;
    private Executor mainBefore;
    private OrmaDatabase ormaBefore;
    private Context context;

    @Before
    public void setUp()
    {
        sourceBefore = DrawerPhotos.SOURCE;
        readerBefore = DrawerPhotos.READER;
        mainBefore = DrawerPhotos.MAIN;
        ormaBefore = TrifaToxService.orma;
        DrawerPhotos.MAIN = Runnable::run;
        // The app's resources, which these tests read from the sources (BubbleTokens): a row's tile needs them.
        context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    @After
    public void tearDown()
    {
        DrawerPhotos.SOURCE = sourceBefore;
        DrawerPhotos.READER = readerBefore;
        DrawerPhotos.MAIN = mainBefore;
        TrifaToxService.orma = ormaBefore;
    }

    private void runQueued()
    {
        final List<Runnable> now = new ArrayList<>(queued);
        queued.clear();
        for (final Runnable runnable : now)
        {
            runnable.run();
        }
    }

    private static void drain(final ExecutorService reader) throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        reader.execute(done::countDown);
        assertTrue("the reader answered", done.await(20, TimeUnit.SECONDS));
    }

    @Test(timeout = 30_000L)
    public void a_row_asks_the_database_for_its_photo_off_the_main_thread_only() throws InterruptedException
    {
        final AskedOrma orma = new AskedOrma();
        TrifaToxService.orma = orma;
        final FriendList dina = new FriendList();
        dina.tox_public_key_string = DINA;
        dina.name = "Dina";
        orma.insertIntoFriendList(dina);
        final ExecutorService reader = Executors.newSingleThreadExecutor();
        DrawerPhotos.READER = reader;
        DrawerPhotos.MAIN = queued::add;
        try
        {
            final Thread main = Looper.getMainLooper().getThread();
            assertSame(main, Thread.currentThread());
            // A member's row, and your own (whose photo's name is in g_opts).
            ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), DINA, "Dina", false, null);
            ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), FARID, "Farid", true, null);
            drain(reader);
            assertTrue(orma.tables.toString(), orma.tables.contains("FriendList"));
            assertTrue(orma.tables.toString(), orma.tables.contains("TRIFADatabaseGlobalsNew"));
            for (final Thread asked : orma.askedOn)
            {
                assertNotSame(asked.getName(), main, asked);
            }
        }
        finally
        {
            reader.shutdownNow();
        }
    }

    @Test(timeout = 30_000L)
    public void a_row_asks_the_store_for_its_photo_off_the_main_thread_only() throws InterruptedException
    {
        final Store store = new Store();
        store.photo(ESA, "esa.png", 5L);
        store.own = "/own/me.png";
        DrawerPhotos.SOURCE = store;
        final ExecutorService reader = Executors.newSingleThreadExecutor();
        DrawerPhotos.READER = reader;
        // Esa's photo is found: it would go over his row on the main thread, which this test does not run.
        DrawerPhotos.MAIN = queued::add;
        try
        {
            final Thread main = Looper.getMainLooper().getThread();
            ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), ESA, "Esa", false, null);
            ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), FARID, "Farid", true, null);
            drain(reader);
            assertTrue(store.asked.toString(), store.asked.containsAll(
                    Arrays.asList("friend " + ESA, "size /avatars/esa.png", "own", "size /own/me.png")));
            assertEquals(1, queued.size());
            for (final Thread asked : store.askedOn)
            {
                assertNotSame(asked.getName(), main, asked);
            }
        }
        finally
        {
            reader.shutdownNow();
        }
    }

    @Test
    public void an_icon_bound_again_shows_the_photo_of_its_own_row_only()
    {
        final Store store = new Store();
        store.photo(AMINA, "amina.png", 5L);
        store.photo(BILAL, "bilal.png", 7L);
        DrawerPhotos.SOURCE = store;
        DrawerPhotos.READER = queued::add;
        final ImageView icon = new ImageView(context);
        final List<DrawerPhotos.Photo> shown = new ArrayList<>();

        // Bound to Amina's row, then to Bilal's before her photo was found: only his goes over the icon.
        DrawerPhotos.send(icon, AMINA, false, null, shown::add);
        DrawerPhotos.send(icon, BILAL, false, null, shown::add);
        runQueued();
        assertEquals(Collections.singletonList(new DrawerPhotos.Photo("/avatars/bilal.png",
                                                                      "_drawer_avatar_/avatars/bilal.png_7")), shown);

        // Bound to a row with nothing to look up (fill_drawer_peer_icon forgets first): nothing goes over it.
        shown.clear();
        DrawerPhotos.send(icon, AMINA, false, null, shown::add);
        DrawerPhotos.forget(icon);
        runQueued();
        assertTrue(shown.toString(), shown.isEmpty());

        // Bound and left alone: its photo comes.
        DrawerPhotos.send(icon, AMINA, false, null, shown::add);
        runQueued();
        assertEquals(Collections.singletonList(new DrawerPhotos.Photo("/avatars/amina.png",
                                                                      "_drawer_avatar_/avatars/amina.png_5")), shown);
    }

    @Test
    public void a_photo_found_before_is_shown_at_once_and_again_only_when_it_changed()
    {
        final Store store = new Store();
        final String key = "C3".repeat(32);
        store.photo(key, "c.png", 1L);
        DrawerPhotos.SOURCE = store;
        DrawerPhotos.READER = queued::add;
        final ImageView icon = new ImageView(context);
        final List<DrawerPhotos.Photo> shown = new ArrayList<>();

        assertNull(DrawerPhotos.known(key, false));
        DrawerPhotos.send(icon, key, false, null, shown::add);
        runQueued();
        final DrawerPhotos.Photo first = new DrawerPhotos.Photo("/avatars/c.png", "_drawer_avatar_/avatars/c.png_1");
        assertEquals(Collections.singletonList(first), shown);
        assertEquals(first, DrawerPhotos.known(key, false));
        assertNull("your own is another row", DrawerPhotos.known(key, true));

        // The row shows it again at once; the lookup finds the same, so nothing is loaded twice.
        shown.clear();
        DrawerPhotos.send(icon, key, false, DrawerPhotos.known(key, false), shown::add);
        runQueued();
        assertTrue(shown.toString(), shown.isEmpty());

        // A new photo since: the lookup puts it over the old one.
        store.photo(key, "c.png", 2L);
        DrawerPhotos.send(icon, key, false, DrawerPhotos.known(key, false), shown::add);
        runQueued();
        final DrawerPhotos.Photo second = new DrawerPhotos.Photo("/avatars/c.png", "_drawer_avatar_/avatars/c.png_2");
        assertEquals(Collections.singletonList(second), shown);

        // No photo any more: the row hears it (null), to show the tile alone, and none is known.
        shown.clear();
        store.sizes.put("/avatars/c.png", 0L);
        DrawerPhotos.send(icon, key, false, DrawerPhotos.known(key, false), shown::add);
        runQueued();
        assertEquals(Collections.singletonList((DrawerPhotos.Photo) null), shown);
        assertNull(DrawerPhotos.known(key, false));
    }

    @Test
    public void the_photo_of_a_row_is_the_one_the_main_thread_looked_up_before()
    {
        final Store store = new Store();
        DrawerPhotos.SOURCE = store;
        // Your own: the file named in g_opts, while it is not empty; with no signature, as before.
        assertNull(DrawerPhotos.read(AMINA, true));
        store.own = "/own/me.png";
        assertNull(DrawerPhotos.read(AMINA, true));
        store.sizes.put("/own/me.png", 10L);
        assertEquals(new DrawerPhotos.Photo("/own/me.png", null), DrawerPhotos.read(AMINA, true));
        // A friend's: no row, a row without a photo, an empty file: none.
        assertNull(DrawerPhotos.read(AMINA, false));
        final FriendList bare = new FriendList();
        bare.tox_public_key_string = AMINA;
        store.friends.put(AMINA, bare);
        assertNull(DrawerPhotos.read(AMINA, false));
        assertFalse(store.asked.contains("size null/null"));
        store.photo(AMINA, "amina.png", 9L);
        store.sizes.put("/avatars/amina.png", 0L);
        assertNull(DrawerPhotos.read(AMINA, false));
        store.sizes.put("/avatars/amina.png", 1L);
        assertEquals(new DrawerPhotos.Photo("/avatars/amina.png", "_drawer_avatar_/avatars/amina.png_9"),
                     DrawerPhotos.read(AMINA, false));
        // A store that fails: none, and nothing thrown at the reader.
        DrawerPhotos.SOURCE = new Store()
        {
            @Override
            public long size(final String path)
            {
                throw new IllegalStateException("the store is not mounted");
            }
        };
        ((Store) DrawerPhotos.SOURCE).photo(AMINA, "amina.png", 9L);
        assertNull(DrawerPhotos.read(AMINA, false));
    }

    @Test
    public void the_drawer_s_row_reads_nothing_on_the_main_thread()
    {
        final String drawer = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(HELPER), DRAWER_ICON));
        assertFalse(drawer, drawer.contains("orma."));
        // The length of your ID is no file's.
        assertFalse(drawer, drawer.replace("global_my_toxid.length()", "").contains(".length()"));
        assertFalse(drawer, drawer.contains("get_vfs_image_filename_own_avatar"));
        // An answer for the row the icon showed before is dropped once the tile is in, before any way out after it.
        final int forget = drawer.indexOf("DrawerPhotos.forget(icon);");
        assertTrue(forget > drawer.indexOf("icon.setImageDrawable(placeholder_drawable("));
        assertTrue(forget < drawer.indexOf("if(!VFS_ENCRYPT"));
        assertEquals(drawer.indexOf("return;", forget), drawer.indexOf("return;", drawer.indexOf("if(!VFS_ENCRYPT")));
        assertTrue(drawer.contains("finalDrawerPhotos.Photoknown=DrawerPhotos.known(avatarLookupPubkey,isSelf);"
                                   + "if(known!=null){show_drawer_photo(icon,known);}"
                                   + "DrawerPhotos.send(icon,avatarLookupPubkey,isSelf,known,photo->{"));
    }
}
