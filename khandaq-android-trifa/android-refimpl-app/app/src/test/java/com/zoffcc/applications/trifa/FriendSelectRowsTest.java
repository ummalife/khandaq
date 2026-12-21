package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.RelayListDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 17.12.2026): the rows of the list to choose a contact or a group from (sharing, inviting to a group)
 * asked the database on the main thread at every bind (main_get_friend, get_relay_for_friend and
 * get_pushurl_for_friend) and inflated a new row each time; they are drawn from what the list read, made once and used
 * again, and the relays are read once off the main thread.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FriendSelectRowsTest
{
    private static final String CONTACT = "A1".repeat(32);
    private static final String MEMBER = "B2".repeat(32);
    private static final String PUSHED = "C3".repeat(32);
    private static final String RELAY = "D4".repeat(32);
    private static final String STRANGER_RELAY = "E5".repeat(32);
    private static final long RELAY_NUMBER = 4_242L;

    /** Counts the queries of the contacts' tables asked on the main thread; a contact's relay from a list. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<String> onMain = new CopyOnWriteArrayList<>();
        final Map<String, String> relays = new java.util.concurrent.ConcurrentHashMap<>();

        private void note(final String table)
        {
            if (Thread.currentThread() == Looper.getMainLooper().getThread())
            {
                onMain.add(table);
            }
        }

        @Override
        public FriendList selectFromFriendList()
        {
            note("FriendList");
            return super.selectFromFriendList();
        }

        @Override
        public RelayListDB selectFromRelayListDB()
        {
            note("RelayListDB");
            final AtomicReference<String> owner = new AtomicReference<>();
            return new RelayListDB()
            {
                @Override
                public RelayListDB own_relayEq(final boolean own_relay)
                {
                    return this;
                }

                @Override
                public RelayListDB tox_public_key_string_of_ownerEq(final String tox_public_key_string_of_owner)
                {
                    owner.set(tox_public_key_string_of_owner);
                    return this;
                }

                @Override
                public List<RelayListDB> toList()
                {
                    final String relay = relays.get(owner.get());
                    if (relay == null)
                    {
                        return Collections.emptyList();
                    }
                    final RelayListDB row = new RelayListDB();
                    row.tox_public_key_string = relay;
                    return Collections.singletonList(row);
                }
            };
        }
    }

    private OrmaDatabase ormaBefore;
    private Executor photosReaderBefore;
    private Executor photosMainBefore;
    private AskedOrma db;
    private final AtomicInteger made = new AtomicInteger();
    private Context context;

    @Before
    public void open()
    {
        ormaBefore = TrifaToxService.orma;
        photosReaderBefore = PeerPhotos.READER;
        photosMainBefore = PeerPhotos.MAIN;
        db = new AskedOrma();
        TrifaToxService.orma = db;
        // A person's photo is looked up on its own reader (PeerPhotos), which these rows leave alone.
        PeerPhotos.READER = command -> {
        };
        PeerPhotos.MAIN = Runnable::run;
        PeerPhotos.forgetAll();
        // The app's resources from the sources (BubbleTokens), and its row built here: the JVM has no layouts.
        final Context tokens = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final Resources sized = withWords(tokens.getResources());
        final LayoutInflater rows = new LayoutInflater(tokens)
        {
            @Override
            public LayoutInflater cloneInContext(final Context newContext)
            {
                return this;
            }

            @Override
            public View inflate(final int resource, final ViewGroup root, final boolean attachToRoot)
            {
                assertEquals(R.layout.friend_select_single_single_list_item_view_custom, resource);
                made.incrementAndGet();
                return row(context);
            }
        };
        context = new ContextWrapper(tokens)
        {
            @Override
            public Object getSystemService(final String name)
            {
                return Context.LAYOUT_INFLATER_SERVICE.equals(name) ? rows : super.getSystemService(name);
            }

            @Override
            public Resources getResources()
            {
                return sized;
            }
        };
    }

    @After
    public void close()
    {
        PeerPhotos.READER = photosReaderBefore;
        PeerPhotos.MAIN = photosMainBefore;
        PeerPhotos.forgetAll();
        MainActivity.cache_pubkey_fnum.remove(RELAY);
        MainActivity.cache_fnum_pubkey.remove(RELAY_NUMBER);
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void the_rows_are_drawn_from_what_the_list_read_with_nothing_asked_and_made_once_for_each_kind()
    {
        final FriendSelectSingle online = new FriendSelectSingle("Contact one", CONTACT).as_read(
                friend(CONTACT, 2, null));
        final FriendSelectSingle member = new FriendSelectSingle("Contact two", MEMBER).as_read(
                friend(MEMBER, 0, null));
        member.already_member = true;
        final FriendSelectSingle group = new FriendSelectSingle("A group", "ab".repeat(32), 2);
        final FriendSelectSingle saved = new FriendSelectSingle("Saved", FavoritesChatHelper.CHAT_ID,
                                                                FriendSelectSingle.TYPE_FAVORITES);
        final FriendSelectSingleAdapter adapter = adapter(online, member, group, saved);
        final ViewGroup parent = new FrameLayout(context);

        // A contact, a group and the saved chat each have rows of their own kind.
        assertEquals(3, adapter.getViewTypeCount());
        assertEquals(Arrays.asList(0, 0, 1, 2), Arrays.asList(adapter.getItemViewType(0), adapter.getItemViewType(1),
                                                              adapter.getItemViewType(2), adapter.getItemViewType(3)));

        final View first = adapter.getView(0, null, parent);
        assertEquals(1, made.get());
        final int ink = name(first).getCurrentTextColor();
        assertEquals("Contact one", name(first).getText().toString());
        assertEquals(context.getString(R.string.group_info_member_online), status(first).getText().toString());
        assertEquals(AirUi.color(context, R.color.kq_live), status(first).getCurrentTextColor());

        // Given again for the next row, the same row is drawn for it, with no row made.
        assertSame(first, adapter.getView(1, first, parent));
        assertEquals(1, made.get());
        assertEquals("Contact two", name(first).getText().toString());
        assertEquals(context.getString(R.string.air_invite_already_member), status(first).getText().toString());
        assertEquals(AirUi.color(context, R.color.kq_ink_2), name(first).getCurrentTextColor());

        // And back: the name in its ink again, not the grey of a contact in the group.
        assertSame(first, adapter.getView(0, first, parent));
        assertEquals(ink, name(first).getCurrentTextColor());
        assertEquals(context.getString(R.string.group_info_member_online), status(first).getText().toString());

        final View groupRow = adapter.getView(2, null, parent);
        assertEquals(2, made.get());
        assertEquals(context.getString(R.string.air_group_dossier_title), status(groupRow).getText().toString());
        assertEquals("A group", name(groupRow).getText().toString());

        assertEquals("the contacts' tables asked on the main thread", Collections.emptyList(), db.onMain);
    }

    // ---- KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the online dot of a contact ----

    @Test
    public void the_dot_stands_on_the_tile_of_a_contact_online_and_on_nothing_else()
    {
        final FriendSelectSingle online = read("Contact one", CONTACT, 1);
        final FriendSelectSingle away = read("Contact two", PUSHED, 0);
        final FriendSelectSingle member = read("Contact three", MEMBER, 2);
        member.already_member = true;
        final FriendSelectSingleAdapter adapter = adapter(
                online, away, member, new FriendSelectSingle("A group", "ab".repeat(32), 2),
                new FriendSelectSingle("Saved", FavoritesChatHelper.CHAT_ID, FriendSelectSingle.TYPE_FAVORITES));
        final ViewGroup parent = new FrameLayout(context);

        final View row = adapter.getView(0, null, parent);
        assertTrue("through a relay is online too", tile(row).presenceShown());
        assertEquals("said once, by the words", null, status(row).getContentDescription());
        assertSame(row, adapter.getView(1, row, parent));
        assertFalse(tile(row).presenceShown());
        assertEquals(context.getString(R.string.group_info_member_offline), status(row).getText().toString());

        // In the group already, and online: the note says why it is not offered, the dot that they are online.
        assertSame(row, adapter.getView(2, row, parent));
        assertTrue(tile(row).presenceShown());
        assertEquals(context.getString(R.string.air_invite_already_member) + ", "
                     + context.getString(R.string.air_reach_live), status(row).getContentDescription().toString());
        assertSame(row, adapter.getView(1, row, parent));
        assertEquals("the words of the row before are gone", null, status(row).getContentDescription());

        assertFalse("a group", tile(adapter.getView(3, null, parent)).presenceShown());
        assertFalse("Saved Messages", tile(adapter.getView(4, null, parent)).presenceShown());
        // Given the row of somebody online and in the group already, neither keeps their dot or what is said of them.
        for (final int other : new int[]{3, 4})
        {
            assertSame(row, adapter.getView(2, row, parent));
            assertTrue(tile(row).presenceShown());
            assertNotNull(status(row).getContentDescription());
            assertSame(row, adapter.getView(other, row, parent));
            assertFalse("the dot of the row before, row " + other, tile(row).presenceShown());
            assertNull("the words of the row before, row " + other, status(row).getContentDescription());
        }
    }

    @Test
    public void one_contact_coming_online_draws_one_row_and_with_our_node_offline_nothing_is_said()
    {
        final FriendSelectSingle one = read("Contact one", CONTACT, 2);
        final FriendSelectSingle two = read("Contact two", PUSHED, 0);
        final FriendSelectSingle three = read("Contact three", MEMBER, 0);
        final FriendSelectSingleAdapter adapter = adapter(one, two, three);
        final LinearLayout list = new LinearLayout(context);
        for (int i = 0; i < 3; i++)
        {
            list.addView(adapter.getView(i, null, list));
        }
        // The first read finds what the list read.
        assertEquals(0, adapter.show_reach(reach(AirModel.NetworkState.DIRECT, one), list));
        assertEquals(1, adapter.show_reach(reach(AirModel.NetworkState.DIRECT, one, two), list));
        assertTrue(tile(list.getChildAt(1)).presenceShown());
        assertEquals(context.getString(R.string.group_info_member_online),
                     status(list.getChildAt(1)).getText().toString());
        assertEquals(AirUi.color(context, R.color.kq_live), status(list.getChildAt(1)).getCurrentTextColor());
        assertFalse(tile(list.getChildAt(2)).presenceShown());
        // Our node connects through a relay: nothing else to say.
        assertEquals(0, adapter.show_reach(reach(AirModel.NetworkState.RELAY, one, two), list));
        assertEquals(1, adapter.show_reach(reach(AirModel.NetworkState.RELAY, two), list));
        assertFalse(tile(list.getChildAt(0)).presenceShown());

        for (final AirModel.NetworkState own : new AirModel.NetworkState[]{AirModel.NetworkState.OFFLINE,
                                                                            AirModel.NetworkState.CONNECTING})
        {
            adapter.show_reach(reach(own, two), list);
            for (int i = 0; i < 3; i++)
            {
                assertFalse(own.name(), tile(list.getChildAt(i)).presenceShown());
                assertEquals(own.name(), View.GONE, status(list.getChildAt(i)).getVisibility());
            }
            // A row scrolled in is drawn by the same.
            final View row = adapter.getView(1, null, list);
            assertFalse(tile(row).presenceShown());
            assertEquals(View.GONE, status(row).getVisibility());
        }
        assertEquals("back online every row has its word again", 3,
                     adapter.show_reach(reach(AirModel.NetworkState.DIRECT, two), list));
        assertEquals(View.VISIBLE, status(list.getChildAt(2)).getVisibility());
        assertEquals("the contacts' tables asked on the main thread", Collections.emptyList(), db.onMain);
    }

    @Test
    public void the_open_list_follows_the_presence_and_keeps_its_order() throws Exception
    {
        final String list = ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/FriendSelectSingleActivity.java");
        final String bare = ChatPinsTest.bare(list);
        assertTrue(bare.contains("follow_reach=now->{if(adapter!=null){adapter.show_reach(now,getListView());}};"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "protected void onStart()"))
                               .contains("AirRepository.watchReach(follow_reach);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "protected void onStop()"))
                               .contains("AirRepository.unwatchReach(follow_reach);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "protected void onCreate(")).contains(
                "follow_reach.accept(AirContactReach.unread(AirNetworkActivity.stateNow()));"));
        // Nothing arranges the rows again for it.
        assertFalse(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/FriendSelectSingleAdapter.java"), "int show_reach(")
                                .contains("notifyDataSetChanged"));
    }

    /** A contact's row as the list read it, linked by {@code connection}. */
    private static FriendSelectSingle read(final String name, final String key, final int connection)
    {
        return new FriendSelectSingle(name, key).as_read(friend(key, connection, null));
    }

    /** What AirRepository reads when {@code online} alone are online. */
    private static AirContactReach reach(final AirModel.NetworkState own, final FriendSelectSingle... online)
    {
        final Map<String, AirModel.Reach> byKey = new java.util.HashMap<>();
        for (final FriendSelectSingle row : online)
        {
            byKey.put(row.pubkey, AirModel.Reach.DIRECT.known(own));
        }
        return new AirContactReach(own, byKey);
    }

    @Test
    public void the_relays_are_read_once_off_the_main_thread_and_drawn_by_their_rows() throws Exception
    {
        db.insertIntoFriendList(friend(RELAY, 1, null));
        db.relays.put(CONTACT, RELAY);
        MainActivity.cache_pubkey_fnum.put(RELAY, RELAY_NUMBER);
        MainActivity.cache_fnum_pubkey.put(RELAY_NUMBER, RELAY);

        final AtomicReference<Map<String, FriendSelectSingle.Relay>> read = new AtomicReference<>();
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final Thread reader = new Thread(() -> {
            try
            {
                read.set(FriendSelectSingleAdapter.read_relays(Arrays.asList(CONTACT, PUSHED)));
            }
            catch (Throwable e)
            {
                failed.set(e);
            }
        }, "test-pick-reader");
        reader.start();
        reader.join(20_000L);
        assertNull(failed.get());
        final Map<String, FriendSelectSingle.Relay> relays = read.get();
        assertNotNull(relays);
        assertEquals(Collections.singleton(CONTACT), relays.keySet());
        assertEquals(RELAY, relays.get(CONTACT).key);
        assertEquals(Integer.valueOf(1), relays.get(CONTACT).connection_real);

        // Its row: both dots, the contact's and its relay's (green, both online).
        final FriendSelectSingle relayed = new FriendSelectSingle("Contact one", CONTACT).as_read(
                friend(CONTACT, 2, null));
        relayed.relay = relays.get(CONTACT);
        // A relay that is not a friend of ours: no relay's dot.
        final FriendSelectSingle stranger = new FriendSelectSingle("Contact two", MEMBER).as_read(
                friend(MEMBER, 2, null));
        stranger.relay = new FriendSelectSingle.Relay(STRANGER_RELAY, null);
        // No relay, a push address read with the list: the push dot.
        final FriendSelectSingle pushed = new FriendSelectSingle("Contact three", PUSHED).as_read(
                friend(PUSHED, 0, "https://push.example/abc"));
        assertEquals("https://push.example/abc", pushed.push_url);
        final FriendSelectSingleAdapter adapter = adapter(relayed, stranger, pushed);
        final ViewGroup parent = new FrameLayout(context);

        final View row = adapter.getView(0, null, parent);
        assertEquals(View.VISIBLE, relayIcon(row).getVisibility());
        assertEquals(R.drawable.circle_green, dot(statusIcon(row)));
        assertEquals(R.drawable.circle_green, dot(relayIcon(row)));

        assertSame(row, adapter.getView(1, row, parent));
        assertEquals(View.INVISIBLE, relayIcon(row).getVisibility());
        assertNull("no dot is left of the row drawn before", statusIcon(row).getDrawable());

        assertSame(row, adapter.getView(2, row, parent));
        assertEquals(View.VISIBLE, relayIcon(row).getVisibility());
        assertEquals(R.drawable.circle_orange, dot(relayIcon(row)));
        assertNull(statusIcon(row).getDrawable());

        // Offline, its relay offline: both red.
        relayed.connection_real = 0;
        relayed.relay = new FriendSelectSingle.Relay(RELAY, 0);
        assertSame(row, adapter.getView(0, row, parent));
        assertEquals(R.drawable.circle_red, dot(statusIcon(row)));
        assertEquals(R.drawable.circle_red, dot(relayIcon(row)));

        assertEquals("the contacts' tables asked on the main thread", Collections.emptyList(), db.onMain);
    }

    @Test
    public void the_list_reads_its_rows_once_and_their_bind_asks_nothing() throws Exception
    {
        final String base = "src/main/java/com/zoffcc/applications/trifa/";
        final String list = new String(Files.readAllBytes(Paths.get(base + "FriendSelectSingleActivity.java")),
                                       StandardCharsets.UTF_8);
        // The list is read on the list's reader (read_rows), shown hidden until then, and shown by show_rows.
        final String open = list.substring(list.indexOf("protected void onCreate("),
                                           list.indexOf("protected void onResume()"));
        assertFalse(open.contains("orma."));
        final int adapterSet = open.indexOf("this.setListAdapter(adapter);");
        final int hidden = open.indexOf("lv.setVisibility(View.INVISIBLE);");
        final int reader = open.indexOf("GROUP_MEMBERS_READER.execute(() -> {");
        assertTrue(adapterSet > 0 && hidden > adapterSet && reader > hidden);
        assertTrue(open.indexOf("read = read_rows(offline, ngc_groups, favorites, in_group);", reader) > reader);
        assertTrue(open.indexOf("runOnUiThread(() -> show_rows(rows, nothing_to_choose));", reader) > reader);
        final String rows = list.substring(list.indexOf("static List<FriendSelectSingle> read_rows("),
                                           list.indexOf("private void show_rows("));
        assertTrue(rows.contains("rows.add(new FriendSelectSingle(row_name(f), f.tox_public_key_string).as_read(f));"));
        assertTrue(rows.contains("FriendSelectSingleAdapter.read_relays(keys);"));

        final String adapter = new String(Files.readAllBytes(Paths.get(base + "FriendSelectSingleAdapter.java")),
                                          StandardCharsets.UTF_8);
        final String bind = adapter.substring(adapter.indexOf("public View getView("));
        for (final String read : new String[]{"main_get_friend(", "get_relay_for_friend(", "get_pushurl_for_friend(",
                                              "orma."})
        {
            assertFalse(read, bind.contains(read));
        }
        assertTrue(bind.contains("if (holder == null)"));
    }

    @Test
    public void the_list_is_read_off_the_main_thread_with_what_its_rows_show() throws Exception
    {
        db.insertIntoFriendList(friend(CONTACT, 2, null));
        db.insertIntoFriendList(friend(MEMBER, 1, null));
        db.insertIntoFriendList(friend(PUSHED, 0, "https://push.example/abc"));
        db.insertIntoFriendList(friend(RELAY, 1, null));
        db.relays.put(CONTACT, RELAY);
        MainActivity.cache_pubkey_fnum.put(RELAY, RELAY_NUMBER);
        MainActivity.cache_fnum_pubkey.put(RELAY_NUMBER, RELAY);
        final com.zoffcc.applications.sorm.GroupPeerDB inGroup = new com.zoffcc.applications.sorm.GroupPeerDB();
        inGroup.group_identifier = "ab".repeat(32);
        inGroup.tox_group_peer_pubkey = MEMBER;
        db.insertIntoGroupPeerDB(inGroup);
        final com.zoffcc.applications.sorm.GroupDB group = new com.zoffcc.applications.sorm.GroupDB();
        group.group_identifier = "cd".repeat(32);
        group.name = "Walk group";
        db.insertIntoGroupDB(group);

        // Inviting to the group: everyone but its member, offline too, no groups.
        final List<FriendSelectSingle> invite = readOffMain(1, 0, null, "ab".repeat(32));
        final List<String> keys = new ArrayList<>();
        for (final FriendSelectSingle row : invite)
        {
            keys.add(row.pubkey);
        }
        assertEquals(new java.util.HashSet<>(Arrays.asList(CONTACT, PUSHED, RELAY)), new java.util.HashSet<>(keys));
        final FriendSelectSingle contact = invite.get(keys.indexOf(CONTACT));
        assertEquals(2, contact.connection_real);
        assertNotNull("its relay read with the list", contact.relay);
        assertEquals(RELAY, contact.relay.key);
        assertEquals(Integer.valueOf(1), contact.relay.connection_real);
        assertEquals("https://push.example/abc", invite.get(keys.indexOf(PUSHED)).push_url);
        assertNull(invite.get(keys.indexOf(PUSHED)).relay);

        // Sharing: the saved chat first, the online contacts, then the groups.
        final List<FriendSelectSingle> share = readOffMain(0, 1, "Saved", null);
        assertEquals(FriendSelectSingle.TYPE_FAVORITES, share.get(0).getType());
        assertEquals("Saved", share.get(0).getName());
        assertEquals(2, share.get(share.size() - 1).getType());
        assertEquals("cd".repeat(32), share.get(share.size() - 1).pubkey);
        for (final FriendSelectSingle row : share)
        {
            assertFalse("an offline contact offered", PUSHED.equals(row.pubkey));
        }

        // Nothing to choose: an empty list, which says so and closes (show_rows).
        TrifaToxService.orma = new AskedOrma();
        assertTrue(readOffMain(0, 0, null, null).isEmpty());
        TrifaToxService.orma = db;
        assertEquals("the contacts' tables asked on the main thread", Collections.emptyList(), db.onMain);
    }

    // ---- helpers ----

    /** FriendSelectSingleActivity.read_rows on a thread of its own, as on the list's reader. */
    private static List<FriendSelectSingle> readOffMain(final int offline, final int groups, final String favorites,
                                                        final String inGroup) throws Exception
    {
        final AtomicReference<List<FriendSelectSingle>> read = new AtomicReference<>();
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final Thread reader = new Thread(() -> {
            try
            {
                read.set(FriendSelectSingleActivity.read_rows(offline, groups, favorites, inGroup));
            }
            catch (Throwable e)
            {
                failed.set(e);
            }
        }, "test-pick-rows");
        reader.start();
        reader.join(20_000L);
        assertNull(failed.get());
        assertNotNull(read.get());
        return read.get();
    }

    /** The words and the dots of a row named by their id, which the sources' tokens do not hold. */
    private static Resources withWords(final Resources tokens)
    {
        return new Resources(tokens.getAssets(), tokens.getDisplayMetrics(), tokens.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                return tokens.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return tokens.getDimensionPixelSize(id);
            }

            @Override
            public float getFloat(final int id)
            {
                return tokens.getFloat(id);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return tokens.getColor(id, theme);
            }

            /** A dot by its id: the JVM has none of the app's drawables. */
            @Override
            public Drawable getDrawable(final int id, final Theme theme)
            {
                return new ColorDrawable(id);
            }

            /** The words of a row by their id: the JVM has none of the app's strings. */
            @Override
            public CharSequence getText(final int id)
            {
                return "@string/" + id;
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
    }

    private FriendSelectSingleAdapter adapter(final FriendSelectSingle... rows)
    {
        return new FriendSelectSingleAdapter(context, R.layout.friend_select_single_single_list_item_view_custom,
                                             new ArrayList<>(Arrays.asList(rows)));
    }

    private static FriendList friend(final String key, final int connection, final String pushUrl)
    {
        final FriendList f = new FriendList();
        f.tox_public_key_string = key;
        f.name = "name";
        f.TOX_CONNECTION = connection;
        f.TOX_CONNECTION_real = connection;
        f.TOX_CONNECTION_on_off = connection == 0 ? 0 : 1;
        f.push_url = pushUrl;
        return f;
    }

    /** The row of the layout, by its ids: the JVM cannot inflate the app's layouts. */
    private static View row(final Context context)
    {
        final LinearLayout row = new LinearLayout(context);
        final AirTileView avatar = new AirTileView(context);
        avatar.setId(R.id.f_avatar_icon);
        avatar.setLayoutParams(new LinearLayout.LayoutParams(50, 50));
        row.addView(avatar);
        final ImageView status = new ImageView(context);
        status.setId(R.id.f_status_icon);
        status.setVisibility(View.GONE);
        row.addView(status);
        final ImageView relay = new ImageView(context);
        relay.setId(R.id.f_relay_icon);
        relay.setVisibility(View.GONE);
        row.addView(relay);
        final TextView name = new TextView(context);
        name.setId(R.id.textViewName);
        name.setTextColor(Color.rgb(1, 2, 3));
        row.addView(name);
        final TextView presence = new TextView(context);
        presence.setId(R.id.textViewStatus);
        row.addView(presence);
        return row;
    }

    private static AirTileView tile(final View row)
    {
        return row.findViewById(R.id.f_avatar_icon);
    }

    private static TextView name(final View row)
    {
        return row.findViewById(R.id.textViewName);
    }

    private static TextView status(final View row)
    {
        return row.findViewById(R.id.textViewStatus);
    }

    private static ImageView statusIcon(final View row)
    {
        return row.findViewById(R.id.f_status_icon);
    }

    private static ImageView relayIcon(final View row)
    {
        return row.findViewById(R.id.f_relay_icon);
    }

    private static int dot(final ImageView icon)
    {
        assertNotNull("a dot is drawn", icon.getDrawable());
        return ((ColorDrawable) icon.getDrawable()).getColor();
    }
}
