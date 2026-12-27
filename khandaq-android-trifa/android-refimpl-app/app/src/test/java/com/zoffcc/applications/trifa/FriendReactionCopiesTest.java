package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-46, docs/DESIGN-chatlist-badges.md 2.1 rule 1): a person's reaction may come again, a copy of its
 * packet (the resend after a reconnect, the sender's reactions_pending). A copy of the reaction the person shows is no
 * new one, also once ours came after it: their chip stays where it is, and the copy neither marks the chat again nor
 * notifies again once both were seen. Only a reaction that shows anew marks and notifies, as on iOS.
 *
 * <p>The receive path runs as it is (HelperMessageReaction.handleIncomingFriendReaction), its database in memory
 * (InMemoryOrma), the marks of the chat list too; toxcore is ReturnResendTest's stand-in, with one friend. A
 * notification shows as the chat's key among those the app keeps up
 * (HelperMsgNotification.global_active_notifications).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class FriendReactionCopiesTest
{
    /** The friend of ReturnResendTest's stand-in of toxcore, and the friend's key. */
    private static final long FRIEND = 5L;
    private static final String FRIEND_KEY = repeat("5E", 32);
    /** The msgV3 id of our text the friend reacts to. */
    private static final String TEXT_HASH = repeat("3D", 32);
    /** When the friend reacts first, in seconds. */
    private static final long T = 1_795_867_300L;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private InMemoryOrma db;
    private Context appContext;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
        // The words of a notification are the app's strings, as a phone in English shows them.
        appContext = MainActivity.context_s;
        MainActivity.context_s = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        HelperMsgNotification.global_active_notifications.clear();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());

        final FriendList friend = new FriendList();
        friend.tox_public_key_string = FRIEND_KEY;
        friend.name = "Yucca";
        db.insertIntoFriendList(friend);
    }

    @After
    public void tearDown()
    {
        ChatBadgeBook.useStoreForTest(null);
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.context_s = appContext;
        TrifaToxService.orma = null;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
    }

    @Test
    public void a_copy_of_their_reaction_after_ours_keeps_their_chip_first_and_neither_marks_nor_notifies_again()
            throws Exception
    {
        final long id = db.insertIntoMessage(ourText());
        reactFrom("❤️", true, T);
        assertEquals(Collections.singletonList("❤️"), chips(id));
        assertEquals(1, marks());
        assertTrue(notified());

        // The chat is opened, and ours goes after theirs.
        seen(id);
        ours(id, "👍");
        assertEquals(Arrays.asList("❤️", "👍"), chips(id));

        // A copy of their packet comes again: no new reaction, no mark, no notification, the chips as they were.
        reactFrom("❤️", true, T);
        assertEquals(0, marks());
        assertFalse(notified());
        assertEquals(Arrays.asList("❤️", "👍"), chips(id));

        // Another reaction of theirs is a new one; taken back, it takes its mark.
        reactFrom("🔥", true, T + 60);
        assertEquals(Arrays.asList("👍", "🔥"), chips(id));
        assertEquals(1, marks());
        assertTrue(notified());
        reactFrom("🔥", false, T + 70);
        assertEquals(Collections.singletonList("👍"), chips(id));
        assertEquals(0, marks());
    }

    @Test
    public void a_copy_of_their_reaction_under_the_emoji_ours_shares_keeps_them_first_and_neither_marks_nor_notifies()
            throws Exception
    {
        final long id = db.insertIntoMessage(ourText());
        reactFrom("❤️", true, T);
        seen(id);
        ours(id, "❤️");
        assertEquals(Arrays.asList(FRIEND_KEY, HelperMessageReaction.OWN_MARKER), actorsOf(id, "❤️"));

        reactFrom("❤️", true, T);
        assertEquals(0, marks());
        assertFalse(notified());
        assertEquals(Arrays.asList(FRIEND_KEY, HelperMessageReaction.OWN_MARKER), actorsOf(id, "❤️"));
    }

    @Test
    public void the_receive_path_keeps_a_copy_as_it_is_and_notifies_for_a_reaction_that_shows_anew()
    {
        final String comes = bare(body(read(JAVA + "HelperMessageReaction.java"),
                                       "static void handleIncomingFriendReaction("));
        assertTrue(comes.contains("finalStringbefore=actorEmoji(oldJson,actor);"
                                  + "finalStringnewJson=(add&&emoji.equals(before))?oldJson"
                                  + ":applyActor(oldJson,actor,emoji,add);"));
        assertTrue(comes.contains("finalbooleangiven=add&&!emoji.equals(before)"
                                  + "&&emoji.equals(actorEmoji(newJson,actor));"));
        assertTrue(comes.contains("if(given&&KhandaqEmojiShown.offered(emoji)){"
                                  + "notifyFriendReaction(m,senderPubkey,emoji,hashHex);}"));
    }

    // ---- helpers ----

    /** A reaction of the friend to our text, as HelperMessageReaction.toggleOwnFriendReaction sends one. */
    private static void reactFrom(final String emoji, final boolean add, final long tsSeconds)
    {
        final byte[] packet = HelperMessageReaction.buildFriendReactionPacket(
                TEXT_HASH, HelperMessageReaction.ANCHOR_MSGV3_HASH, tsSeconds, emoji, add);
        assertNotNull(packet);
        HelperMessageReaction.handleIncomingFriendReaction(FRIEND, packet, packet.length);
    }

    /** Ours put on the text as a pick of the bar of the menu puts it (HelperMessageReaction.toggledOwn). */
    private void ours(final long id, final String emoji)
    {
        db.updateMessage().idEq(id).reactions(HelperMessageReaction.toggledOwn(row(id).reactions, emoji)).execute();
    }

    /** The chat opened: its marks seen, its notification taken away. */
    private void seen(final long id)
    {
        ChatBadgeBook.get().seen(ChatBadgeBook.friendChat(FRIEND_KEY),
                                 Collections.singletonList(ChatBadgeBook.entryOf(id)));
        HelperMsgNotification.global_active_notifications.remove(FRIEND_KEY);
        assertEquals(0, marks());
        assertFalse(notified());
    }

    /** The reactions the row of the friend's chat in the chat list marks. */
    private static int marks()
    {
        return ChatBadgeBook.summaryOf(ChatBadgeBook.friendChat(FRIEND_KEY)).reactions;
    }

    /** Whether a notification of the friend's chat is up. */
    private static boolean notified()
    {
        return HelperMsgNotification.global_active_notifications.contains(FRIEND_KEY);
    }

    /** The emoji of the chips under the text, in their order. */
    private List<String> chips(final long id) throws Exception
    {
        final List<String> order = new ArrayList<>();
        final String reactions = row(id).reactions;
        if (reactions == null)
        {
            return order;
        }
        final JSONArray entries = new JSONArray(reactions);
        for (int i = 0; i < entries.length(); i++)
        {
            if (entries.getJSONObject(i).getJSONArray("p").length() > 0)
            {
                order.add(entries.getJSONObject(i).getString("e"));
            }
        }
        return order;
    }

    /** Those under {@code emoji} on the text, in their order. */
    private List<String> actorsOf(final long id, final String emoji) throws Exception
    {
        final List<String> actors = new ArrayList<>();
        final JSONArray entries = new JSONArray(row(id).reactions);
        for (int i = 0; i < entries.length(); i++)
        {
            final JSONObject entry = entries.getJSONObject(i);
            if (emoji.equals(entry.optString("e")))
            {
                final JSONArray p = entry.getJSONArray("p");
                for (int j = 0; j < p.length(); j++)
                {
                    actors.add(p.getString(j));
                }
            }
        }
        return actors;
    }

    private Message row(final long id)
    {
        return db.selectFromMessage().idEq(id).toList().get(0);
    }

    /** Our text to the friend, sent: its msgV3 id is what the friend's reactions name. */
    private static Message ourText()
    {
        final Message m = new Message();
        m.tox_friendpubkey = FRIEND_KEY;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "See you at six";
        m.msg_idv3_hash = TEXT_HASH;
        m.sent_timestamp = (T - 100) * 1000L;
        m.rcvd_timestamp = m.sent_timestamp;
        m.read = true;
        return m;
    }

    private static String repeat(final String s, final int times)
    {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            b.append(s);
        }
        return b.toString();
    }
}
