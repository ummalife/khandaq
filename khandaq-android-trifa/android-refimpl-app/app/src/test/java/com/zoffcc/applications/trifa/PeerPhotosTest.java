package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Looper;
import android.view.ViewGroup;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import de.hdodenhof.circleimageview.CircleImageView;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView): the rows
 * and headers that show a person's photo (a conference's members' drawer, the friend and group lists, the chat's
 * header, a profile, a group's bubbles, your own avatar of the older chats) ask the database and the encrypted store
 * for it off the main thread only (PeerPhotos), and a view shows the photo of the row it is bound to, never one looked
 * up for a row before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PeerPhotosTest
{
    private static final String HELPER = "src/main/java/com/zoffcc/applications/trifa/ChatBubbleUiHelper.java";
    private static final String DRAWER_ICON = "final boolean isSelf, @Nullable final String groupId)";
    private static final String PEER_AVATAR = "final boolean resizeLayout, final boolean own)";
    private static final String OWN_AVATAR = "static void fill_own_avatar_icon(";
    private static final String PERSON_A = "A1".repeat(32);
    private static final String PERSON_C = "B2".repeat(32);
    private static final String DINA = "D4".repeat(32);
    private static final String ESA = "E5".repeat(32);
    private static final String FARID = "F6".repeat(32);
    private static final String GHADA = "A7".repeat(32);
    private static final String HUDA = "B8".repeat(32);
    private static final String IMAN = "C9".repeat(32);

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
    private static class Store implements PeerPhotos.Source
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

        @Override
        public long modified(final String path)
        {
            askedOn.add(Thread.currentThread());
            asked.add("modified " + path);
            return 1234L;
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
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private PeerPhotos.Source sourceBefore;
    private Executor readerBefore;
    private Executor mainBefore;
    private LongSupplier clockBefore;
    private OrmaDatabase ormaBefore;
    private Context context;

    @Before
    public void setUp()
    {
        sourceBefore = PeerPhotos.SOURCE;
        readerBefore = PeerPhotos.READER;
        mainBefore = PeerPhotos.MAIN;
        clockBefore = PeerPhotos.CLOCK;
        ormaBefore = TrifaToxService.orma;
        PeerPhotos.MAIN = Runnable::run;
        PeerPhotos.CLOCK = now::get;
        PeerPhotos.forgetAll();
        // The app's resources, which these tests read from the sources (BubbleTokens): a row's tile needs them.
        context = withAvatarSizes(BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f));
    }

    @After
    public void tearDown()
    {
        PeerPhotos.SOURCE = sourceBefore;
        PeerPhotos.READER = readerBefore;
        PeerPhotos.MAIN = mainBefore;
        PeerPhotos.CLOCK = clockBefore;
        TrifaToxService.orma = ormaBefore;
        PeerPhotos.forgetAll();
    }

    /** The sizes of the lists' and the bubbles' avatars, which BubbleTokens does not read, over its resources. */
    private static Context withAvatarSizes(final Context base)
    {
        final Resources tokens = base.getResources();
        final Resources resources = new Resources(tokens.getAssets(), tokens.getDisplayMetrics(),
                                                  tokens.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                if (id == org.khandaq.messenger.R.dimen.tg_chat_avatar_size)
                {
                    return 54f * getDisplayMetrics().density;
                }
                if (id == org.khandaq.messenger.R.dimen.tg_chat_avatar_in_bubble)
                {
                    return 40f * getDisplayMetrics().density;
                }
                return tokens.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return Math.round(getDimension(id));
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return tokens.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return tokens.getInteger(id);
            }

            @Override
            public Configuration getConfiguration()
            {
                return tokens.getConfiguration();
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private CircleImageView avatar()
    {
        final CircleImageView avatar = new CircleImageView(context);
        avatar.setLayoutParams(new ViewGroup.LayoutParams(1, 1));
        return avatar;
    }

    /** Every row and header that shows a photo, bound once on the main thread: two people's, your own twice. */
    private void bindEveryKind(final String drawerMember, final String listed, final String inBubble,
                               final String header, final String own)
    {
        ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), drawerMember, "Dina", false, null);
        ChatBubbleUiHelper.fill_drawer_peer_icon(new ImageView(context), own, "Farid", true, null);
        ChatBubbleUiHelper.fill_friend_list_avatar(context, listed, "Ghada", avatar());
        ChatBubbleUiHelper.fill_group_peer_avatar(context, inBubble, "Huda", avatar());
        ChatBubbleUiHelper.fill_chat_header_avatar(context, header, "Iman", avatar());
        ChatBubbleUiHelper.fill_own_avatar_icon(context, avatar(), own, "Farid");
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
    public void every_row_asks_the_database_for_its_photo_off_the_main_thread_only() throws InterruptedException
    {
        final AskedOrma orma = new AskedOrma();
        TrifaToxService.orma = orma;
        for (final String key : new String[]{DINA, GHADA, HUDA, IMAN})
        {
            final FriendList friend = new FriendList();
            friend.tox_public_key_string = key;
            friend.name = "n" + key.substring(0, 2);
            orma.insertIntoFriendList(friend);
        }
        final ExecutorService reader = Executors.newSingleThreadExecutor();
        PeerPhotos.READER = reader;
        PeerPhotos.MAIN = queued::add;
        try
        {
            final Thread main = Looper.getMainLooper().getThread();
            assertSame(main, Thread.currentThread());
            bindEveryKind(DINA, GHADA, HUDA, IMAN, FARID);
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
    public void every_row_asks_the_store_for_its_photo_off_the_main_thread_only() throws InterruptedException
    {
        final Store store = new Store();
        store.photo(ESA, "esa.png", 5L);
        store.photo(PERSON_A, "ample.png", 6L);
        store.photo(PERSON_C, "birch.png", 7L);
        store.photo(GHADA, "ghada.png", 8L);
        store.own = "/own/me.png";
        store.sizes.put("/own/me.png", 10L);
        PeerPhotos.SOURCE = store;
        final ExecutorService reader = Executors.newSingleThreadExecutor();
        PeerPhotos.READER = reader;
        // The photos found would go over their rows on the main thread, which this test does not run.
        PeerPhotos.MAIN = queued::add;
        try
        {
            final Thread main = Looper.getMainLooper().getThread();
            bindEveryKind(ESA, PERSON_A, PERSON_C, GHADA, "F0".repeat(32));
            drain(reader);
            assertTrue(store.asked.toString(), store.asked.containsAll(Arrays.asList(
                    "friend " + ESA, "size /avatars/esa.png", "friend " + PERSON_A, "size /avatars/ample.png",
                    "friend " + PERSON_C, "size /avatars/birch.png", "friend " + GHADA, "size /avatars/ghada.png",
                    "own", "size /own/me.png", "modified /own/me.png")));
            // Your own tile looks up your photo, never a friend row of your key.
            assertFalse(store.asked.toString(), store.asked.contains("friend " + "F0".repeat(32)));
            for (final Thread asked : store.askedOn)
            {
                assertNotSame(asked.getName(), main, asked);
            }
            // A photo for each row that has one: four friends', your own of the drawer and of the bubbles.
            assertEquals(6, queued.size());
        }
        finally
        {
            reader.shutdownNow();
        }
    }

    @Test
    public void a_view_bound_again_shows_the_photo_of_its_own_row_only()
    {
        for (final PeerPhotos.Kind kind : new PeerPhotos.Kind[]{PeerPhotos.Kind.DRAWER, PeerPhotos.Kind.PEER})
        {
            final Store store = new Store();
            store.photo(PERSON_A, "ample.png", 5L);
            store.photo(PERSON_C, "birch.png", 7L);
            PeerPhotos.SOURCE = store;
            PeerPhotos.READER = queued::add;
            final ImageView view = new ImageView(context);
            final List<PeerPhotos.Photo> shown = new ArrayList<>();
            now.addAndGet(10_000L);

            // Bound to PersonA's row, then to PersonC's before that photo was found: only PersonC's goes over the view.
            PeerPhotos.send(view, kind, PERSON_A, null, shown::add);
            PeerPhotos.send(view, kind, PERSON_C, null, shown::add);
            runQueued();
            assertEquals(kind.name(), Collections.singletonList(
                    new PeerPhotos.Photo("/avatars/birch.png", kind.prefix + "/avatars/birch.png_7")), shown);

            // Bound to a row with nothing to look up (the fills forget first): nothing goes over it.
            shown.clear();
            now.addAndGet(10_000L);
            PeerPhotos.send(view, kind, PERSON_A, null, shown::add);
            PeerPhotos.forget(view);
            runQueued();
            assertTrue(kind.name() + shown, shown.isEmpty());

            // Bound and left alone: its photo comes.
            now.addAndGet(10_000L);
            PeerPhotos.send(view, kind, PERSON_A, null, shown::add);
            runQueued();
            assertEquals(kind.name(), Collections.singletonList(
                    new PeerPhotos.Photo("/avatars/ample.png", kind.prefix + "/avatars/ample.png_5")), shown);
        }
    }

    @Test
    public void a_photo_found_before_is_shown_at_once_and_again_only_when_it_changed()
    {
        final Store store = new Store();
        final String key = "C3".repeat(32);
        store.photo(key, "c.png", 1L);
        PeerPhotos.SOURCE = store;
        PeerPhotos.READER = queued::add;
        final ImageView view = new ImageView(context);
        final List<PeerPhotos.Photo> shown = new ArrayList<>();
        final PeerPhotos.Kind drawer = PeerPhotos.Kind.DRAWER;

        assertNull(PeerPhotos.known(drawer, key));
        PeerPhotos.send(view, drawer, key, null, shown::add);
        runQueued();
        final PeerPhotos.Photo first = new PeerPhotos.Photo("/avatars/c.png", "_drawer_avatar_/avatars/c.png_1");
        assertEquals(Collections.singletonList(first), shown);
        assertEquals(first, PeerPhotos.known(drawer, key));
        assertNull("your own is another row", PeerPhotos.known(PeerPhotos.Kind.DRAWER_OWN, key));
        assertNull("the lists' is another row", PeerPhotos.known(PeerPhotos.Kind.PEER, key));

        // The row shows it again at once; the lookup finds the same, so nothing is loaded twice.
        shown.clear();
        PeerPhotos.send(view, drawer, key, PeerPhotos.known(drawer, key), shown::add);
        assertEquals("the drawer looks up at every bind", 1, queued.size());
        runQueued();
        assertTrue(shown.toString(), shown.isEmpty());

        // A new photo since: the lookup puts it over the old one.
        store.photo(key, "c.png", 2L);
        PeerPhotos.send(view, drawer, key, PeerPhotos.known(drawer, key), shown::add);
        runQueued();
        final PeerPhotos.Photo second = new PeerPhotos.Photo("/avatars/c.png", "_drawer_avatar_/avatars/c.png_2");
        assertEquals(Collections.singletonList(second), shown);

        // No photo any more: the row hears it (null), to show the tile alone, and none is known.
        shown.clear();
        store.sizes.put("/avatars/c.png", 0L);
        PeerPhotos.send(view, drawer, key, PeerPhotos.known(drawer, key), shown::add);
        runQueued();
        assertEquals(Collections.singletonList((PeerPhotos.Photo) null), shown);
        assertNull(PeerPhotos.known(drawer, key));
    }

    @Test
    public void a_person_s_photo_is_looked_up_once_in_three_seconds_at_most()
    {
        final Store store = new Store();
        store.photo(HUDA, "huda.png", 3L);
        PeerPhotos.SOURCE = store;
        PeerPhotos.READER = queued::add;
        final List<PeerPhotos.Photo> shown = new ArrayList<>();
        final ImageView view = new ImageView(context);
        final PeerPhotos.Kind peer = PeerPhotos.Kind.PEER;
        assertEquals(3_000L, peer.freshMs);

        PeerPhotos.send(view, peer, HUDA, PeerPhotos.known(peer, HUDA), shown::add);
        assertEquals(1, queued.size());
        runQueued();
        final PeerPhotos.Photo found = new PeerPhotos.Photo("/avatars/huda.png", "_avatar_/avatars/huda.png_3");
        assertEquals(Collections.singletonList(found), shown);
        assertEquals(found, PeerPhotos.known(peer, HUDA));

        // A scroll binds the row again within 3 s: what it shows stands, the store is not asked.
        final int askedBefore = store.asked.size();
        now.addAndGet(2_999L);
        PeerPhotos.send(view, peer, HUDA, found, shown::add);
        assertTrue(queued.isEmpty());
        assertEquals(askedBefore, store.asked.size());
        // A view that does not show it (shown: the tile alone) is answered all the same.
        PeerPhotos.send(view, peer, HUDA, null, shown::add);
        assertEquals(1, queued.size());
        runQueued();
        assertEquals(Arrays.asList(found, found), shown);

        // 3 s after the last answer: looked up again, and a new photo goes over the old one.
        now.addAndGet(3_000L);
        store.photo(HUDA, "huda.png", 4L);
        PeerPhotos.send(view, peer, HUDA, found, shown::add);
        assertEquals(1, queued.size());
        runQueued();
        assertEquals(new PeerPhotos.Photo("/avatars/huda.png", "_avatar_/avatars/huda.png_4"), shown.get(2));

        // The drawer's rows and your own photo are looked up at every bind, as before: a photo you set shows at once.
        assertEquals(0L, PeerPhotos.Kind.DRAWER.freshMs);
        assertEquals(0L, PeerPhotos.Kind.DRAWER_OWN.freshMs);
        assertEquals(0L, PeerPhotos.Kind.OWN.freshMs);
        store.own = "/own/me.png";
        store.sizes.put("/own/me.png", 10L);
        PeerPhotos.send(view, PeerPhotos.Kind.OWN, "", null, shown::add);
        runQueued();
        PeerPhotos.send(view, PeerPhotos.Kind.OWN, "", PeerPhotos.known(PeerPhotos.Kind.OWN, ""), shown::add);
        assertEquals(1, queued.size());
        runQueued();
    }

    @Test
    public void another_profile_keeps_no_photo_found()
    {
        final Store store = new Store();
        store.photo(IMAN, "iman.png", 1L);
        PeerPhotos.SOURCE = store;
        PeerPhotos.READER = queued::add;
        PeerPhotos.send(new ImageView(context), PeerPhotos.Kind.PEER, IMAN, null, photo -> {
        });
        runQueued();
        assertEquals(new PeerPhotos.Photo("/avatars/iman.png", "_avatar_/avatars/iman.png_1"),
                     PeerPhotos.known(PeerPhotos.Kind.PEER, IMAN));
        PeerPhotos.forgetAll();
        assertNull(PeerPhotos.known(PeerPhotos.Kind.PEER, IMAN));
        // A start of a profile forgets them, with the contacts behind the members of its groups.
        final String service = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/TrifaToxService.java");
        assertTrue(ChatPinsTest.bare(service).contains("PeerPhotos.forgetAll();AirMemberContacts.forgetAll();"));
    }

    @Test
    public void the_photo_of_a_row_is_the_one_the_main_thread_looked_up_before()
    {
        final Store store = new Store();
        PeerPhotos.SOURCE = store;
        // Your own: the file named in g_opts, while it is not empty; the drawer's with no signature, the bubbles'
        // signed by its name, size and time.
        for (final PeerPhotos.Kind own : new PeerPhotos.Kind[]{PeerPhotos.Kind.DRAWER_OWN, PeerPhotos.Kind.OWN})
        {
            store.own = null;
            store.sizes.remove("/own/me.png");
            assertNull(PeerPhotos.read(own, PERSON_A));
            store.own = "/own/me.png";
            assertNull(PeerPhotos.read(own, PERSON_A));
            store.sizes.put("/own/me.png", 10L);
        }
        assertEquals(new PeerPhotos.Photo("/own/me.png", null), PeerPhotos.read(PeerPhotos.Kind.DRAWER_OWN, PERSON_A));
        assertEquals(new PeerPhotos.Photo("/own/me.png", "/own/me.png_10_1234"),
                     PeerPhotos.read(PeerPhotos.Kind.OWN, PERSON_A));
        // A friend's: no row, a row without a photo, an empty file: none.
        for (final PeerPhotos.Kind friend : new PeerPhotos.Kind[]{PeerPhotos.Kind.DRAWER, PeerPhotos.Kind.PEER})
        {
            store.friends.clear();
            assertNull(PeerPhotos.read(friend, PERSON_A));
            final FriendList bare = new FriendList();
            bare.tox_public_key_string = PERSON_A;
            store.friends.put(PERSON_A, bare);
            assertNull(PeerPhotos.read(friend, PERSON_A));
            assertFalse(store.asked.contains("size null/null"));
            store.photo(PERSON_A, "ample.png", 9L);
            store.sizes.put("/avatars/ample.png", 0L);
            assertNull(PeerPhotos.read(friend, PERSON_A));
            store.sizes.put("/avatars/ample.png", 1L);
        }
        assertEquals(new PeerPhotos.Photo("/avatars/ample.png", "_drawer_avatar_/avatars/ample.png_9"),
                     PeerPhotos.read(PeerPhotos.Kind.DRAWER, PERSON_A));
        assertEquals(new PeerPhotos.Photo("/avatars/ample.png", "_avatar_/avatars/ample.png_9"),
                     PeerPhotos.read(PeerPhotos.Kind.PEER, PERSON_A));
        // A store that fails: none, and nothing thrown at the reader.
        final Store failing = new Store()
        {
            @Override
            public long size(final String path)
            {
                throw new IllegalStateException("the store is not mounted");
            }
        };
        failing.photo(PERSON_A, "ample.png", 9L);
        failing.own = "/own/me.png";
        PeerPhotos.SOURCE = failing;
        for (final PeerPhotos.Kind kind : PeerPhotos.Kind.values())
        {
            assertNull(kind.name(), PeerPhotos.read(kind, PERSON_A));
        }
    }

    @Test
    public void the_rows_read_nothing_on_the_main_thread()
    {
        final String helper = BubbleTokens.read(HELPER);
        assertFalse(helper.contains("resolve_avatar_meta("));
        assertFalse(helper.contains("avatar_meta_cache"));
        for (final String fill : new String[]{DRAWER_ICON, PEER_AVATAR, OWN_AVATAR})
        {
            final String body = ChatPinsTest.bare(ChatPinsTest.body(helper, fill));
            assertFalse(fill, body.contains("orma."));
            // The length of your ID is no file's.
            assertFalse(fill, body.replace("global_my_toxid.length()", "").contains(".length()"));
            assertFalse(fill, body.contains("lastModified()"));
            assertFalse(fill, body.contains("get_vfs_image_filename_own_avatar"));
            assertFalse(fill, body.contains("get_g_opts"));
        }
        // An answer for the row a view showed before is dropped once the tile is in, before any way out after it.
        final String drawer = ChatPinsTest.bare(ChatPinsTest.body(helper, DRAWER_ICON));
        final int forget = drawer.indexOf("PeerPhotos.forget(icon);");
        assertTrue(forget > drawer.indexOf("icon.setImageDrawable(placeholder_drawable("));
        assertTrue(forget < drawer.indexOf("if(!VFS_ENCRYPT"));
        assertTrue(drawer.contains("show_photo_of(icon,isSelf?PeerPhotos.Kind.DRAWER_OWN:PeerPhotos.Kind.DRAWER,"
                                   + "avatarLookupPubkey,true,"));
        final String peer = ChatPinsTest.bare(ChatPinsTest.body(helper, PEER_AVATAR));
        final int forgetPeer = peer.indexOf("PeerPhotos.forget(avatar);");
        assertTrue(forgetPeer > peer.indexOf("set_peer_placeholder("));
        assertTrue(forgetPeer < peer.indexOf("return;"));
        assertTrue(peer.contains("if(own||!VFS_ENCRYPT||"));
        assertTrue(peer.contains("show_photo_of(avatar,PeerPhotos.Kind.PEER,peerPubkey,false,"));
        final String own = ChatPinsTest.bare(ChatPinsTest.body(helper, OWN_AVATAR));
        assertTrue(own.contains("show_photo_of(avatar,PeerPhotos.Kind.OWN,\"\",false,"));
        final String show = ChatPinsTest.bare(ChatPinsTest.body(helper, "private static void show_photo_of("));
        assertTrue(show.startsWith("{finalPeerPhotos.Photoknown=PeerPhotos.known(kind,key);"
                                   + "if(known!=null){show_peer_photo(view,known,crop);}"
                                   + "PeerPhotos.send(view,kind,key,known,photo->{"));
    }
}
