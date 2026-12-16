package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (16.12.2026): Android tells its friends it has no avatar, as it tells them of a new one: an avatar of size
 * 0 (tox.h, TOX_FILE_KIND_AVATAR), which Android, iOS and the desktop take as no avatar; iOS and the desktop send it at
 * every connection. Android sent nothing without an avatar, so one it removed stayed with every friend.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OwnAvatarRemovalTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long FRIEND = 7;
    private static final String KEY = "4F3B2A1C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F708";

    /** What toxcore was asked to send, one line an offer. */
    private final List<String> offers = Collections.synchronizedList(new ArrayList<>());
    private InMemoryOrma db;
    private HelperGeneric.AvatarOffer before;
    private long answer = 5;
    private CountDownLatch offered = new CountDownLatch(1);

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        MainActivity.cache_fnum_pubkey.put(FRIEND, KEY);
        before = HelperGeneric.avatar_offer;
        HelperGeneric.avatar_offer = (friend, kind, size, id, name, nameLength) ->
        {
            offers.add(friend + " kind=" + kind + " size=" + size + " id=" + describe(id) + " name='" + name + "'/" +
                       nameLength);
            offered.countDown();
            return answer;
        };
    }

    @After
    public void tearDown()
    {
        HelperGeneric.avatar_offer = before;
        MainActivity.cache_fnum_pubkey.remove(FRIEND);
        TrifaToxService.orma = null;
    }

    @Test
    public void no_avatar_goes_as_an_avatar_of_size_zero_with_its_transfer_kept()
    {
        HelperGeneric.send_no_avatar_to_friend(FRIEND);

        assertEquals(Collections.singletonList("7 kind=1 size=0 id=direct/32 name=''/0"), offers);
        final List<Filetransfer> rows = db.transfers.all();
        assertEquals(1, rows.size());
        final Filetransfer row = rows.get(0);
        assertEquals(KEY, row.tox_public_key_string);
        assertEquals(TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING.value, row.direction);
        assertEquals(ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_AVATAR.value, row.kind);
        assertEquals(5, row.file_number);
        assertEquals(0, row.filesize);
    }

    @Test
    public void an_offer_toxcore_refused_keeps_no_transfer()
    {
        answer = -3;

        HelperGeneric.send_no_avatar_to_friend(FRIEND);

        assertEquals(1, offers.size());
        assertTrue(db.transfers.all().isEmpty());
    }

    @Test
    public void a_friend_who_comes_online_hears_we_have_no_avatar() throws InterruptedException
    {
        HelperGeneric.send_avatar_to_friend(FRIEND);

        assertTrue("no offer within 5 s", offered.await(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList("7 kind=1 size=0 id=direct/32 name=''/0"), offers);
    }

    @Test
    public void removing_our_avatar_tells_the_friends_online_and_the_others_as_they_come()
    {
        assertInOrder(bare(body(read(JAVA + "ProfileContentFragment.java"), "private void removeOwnAvatar()")),
                      "del_own_avatar();",
                      "del_g_opts(\"VFS_OWN_AVATAR_FNAME\");",
                      "send_avatar_to_all_friends();");
        final String helper = read(JAVA + "HelperGeneric.java");
        assertInOrder(bare(body(helper, "public static void send_avatar_to_friend(")),
                      "Stringfname=get_vfs_image_filename_own_avatar();",
                      "if(fname!=null){",
                      "else{send_no_avatar_to_friend(friend_number_);}");
        assertInOrder(bare(body(helper, "public static void send_avatar_to_all_friends(")),
                      "if(n.TOX_CONNECTION!=TOX_CONNECTION_NONE.value){send_avatar_to_friend(");
        assertInOrder(bare(body(helper, "public static void update_friend_connection_status_helper(")),
                      "if(f.TOX_CONNECTION==TOX_CONNECTION_NONE.value){send_avatar_to_friend(");
    }

    private static String describe(final ByteBuffer id)
    {
        return id == null ? "null" : (id.isDirect() ? "direct/" : "heap/") + id.capacity();
    }
}
