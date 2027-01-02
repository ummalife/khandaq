package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): a contact removed takes its draft with the message the draft answers, and its
 * star, as Delete of the conversation takes them (AirRowActions.deleteConversation): the same key added again starts
 * without them. Its deletes for both of our messages that wait for it stay (HelperMessageDelete): the person asked for
 * them, and they go out if that key comes back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class RemovedContactTest
{
    private static final String PEER = "4C7E19A2D05B83F6E21C9A4D7B0E53F8C6A19D2E74B05C8F3A6E1D94B27C05E8";
    private static final String OTHER = "9B2D05E7C41A63F8D2E90B5C7A14E36D8F0C2B9A5E71D46C3B08F2A9D5E17C64";

    private Context context;
    private Context contextBefore;
    private OrmaDatabase ormaBefore;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = context;
        ormaBefore = TrifaToxService.orma;
        TrifaToxService.orma = new InMemoryOrma();
        context.getSharedPreferences(ChatPins.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        TrifaToxService.orma = ormaBefore;
        MainActivity.context_s = contextBefore;
        context.getSharedPreferences(ChatPins.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
    }

    /** What the drafts wrote is in the database (ChatDraftHelper.WRITER). */
    private static void settle() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        ChatDraftHelper.WRITER.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
    }

    @Test
    public void a_removed_contact_takes_its_draft_and_its_star_and_leaves_the_deletes_that_wait_for_it()
            throws Exception
    {
        HelperGeneric.set_g_opts("draft_f_" + PEER, "half a line");
        HelperGeneric.set_g_opts("draft_reply_f_" + PEER, "{\"id\":41}");
        HelperGeneric.set_g_opts("kqdel_f_" + PEER, "5d41402abc4b2a76b9719d911017c592");
        HelperGeneric.set_g_opts("draft_f_" + OTHER, "another line");
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, ChatFavoritesHelper.friendKey(PEER)));
        assertTrue(ChatFavoritesHelper.toggleFavoriteKey(context, ChatFavoritesHelper.friendKey(OTHER)));

        // The removal every way of removing a contact goes through (FriendListHolder.delete_friend_now).
        HelperFriend.delete_friend(PEER);
        settle();
        assertNull("its draft", HelperGeneric.get_g_opts("draft_f_" + PEER));
        assertNull("the message its draft answered", HelperGeneric.get_g_opts("draft_reply_f_" + PEER));
        assertFalse("its star", ChatFavoritesHelper.isFavorite(context, ChatFavoritesHelper.friendKey(PEER)));
        assertEquals("5d41402abc4b2a76b9719d911017c592", HelperGeneric.get_g_opts("kqdel_f_" + PEER));
        assertEquals("another line", HelperGeneric.get_g_opts("draft_f_" + OTHER));
        assertTrue(ChatFavoritesHelper.isFavorite(context, ChatFavoritesHelper.friendKey(OTHER)));
    }
}
