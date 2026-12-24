package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NAMES.md §5, §11, §12.2): the bypass test. Every vector of tools/names/name_vectors.json goes in as
 * the bytes a peer sends (input_hex as it is, input as UTF-8), through the path a name takes from toxcore on this
 * phone, and comes out where the person sees it:
 *
 * <ul>
 * <li>the bytes become a Java string as the JNI makes it (TrifaToxService.safe_string, called by
 * c_safe_string_from_java), and that string cleans to the vector's name;</li>
 * <li>a group member: the name callback's store (HelperGroup.update_group_peer_in_db) and the record of a member
 * that wrote (ensure_group_peer_recorded) keep the name as it arrived and never a label; the members (dossier, side
 * panel, mention list) and the author of an entry (the bubble, the chat list, forwarding) show it cleaned, else
 * "Member #A1B2C3", while the member is in the group and after it is gone;</li>
 * <li>a contact: the friend name callback (MainActivity.android_tox_callback_friend_name_cb_method) keeps the name
 * as it arrived; the name shown everywhere a contact is named is the cleaned one, else "Contact #A1B2C3".</li>
 * </ul>
 *
 * <p>toxcore is the stand-in {@link Tox}; the database is InMemoryOrma, a fresh one per vector.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class NamesIncomingBypassTest
{
    private static final long SELF = 0L;
    private static final long PEER = 3L;
    private static final long FRIEND = 7L;
    private static final String SELF_KEY = "0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E0E";

    /** The caches of the member reads are per group: every vector has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private JsonObject doc;
    private String key;

    @Before
    public void setUp() throws Exception
    {
        doc = JsonParser.parseString(new String(NameRulesVectorsTest.resourceBytes(), StandardCharsets.UTF_8))
                        .getAsJsonObject();
        key = doc.get("fallback_public_key").getAsString().toUpperCase(Locale.ROOT);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        MainActivity.cache_fnum_pubkey.remove(FRIEND);
        Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void every_vector_from_the_wire_is_shown_cleaned_and_kept_as_it_arrived() throws Exception
    {
        final List<String> failures = new ArrayList<>();
        int checked = 0;
        for (final JsonElement e : doc.getAsJsonArray("cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            if (c.has("input_utf16"))
            {
                // A lone surrogate: no UTF-8 bytes on the wire carry it.
                continue;
            }
            checked++;
            final String id = c.get("id").getAsString();
            final byte[] wire = c.has("input_hex") ? NameRulesVectorsTest.unhex(c.get("input_hex").getAsString())
                                                   : c.get("input").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject inc = c.getAsJsonObject("incoming");
            final String cleaned = inc.get("name").getAsString();
            final String memberShown = cleaned.isEmpty() ? "Member #" + tag(key) : cleaned;
            if (inc.has("display_en"))
            {
                expect(failures, id + ": vector display_en", inc.get("display_en").getAsString(), memberShown);
            }
            final String contactShown = cleaned.isEmpty() ? "Contact #" + tag(key) : cleaned;

            // The JNI's string of the bytes.
            final String arrived = TrifaToxService.safe_string(wire);
            expect(failures, id + ": cleaned from the JNI string", cleaned, NameRules.sanitizeIncomingName(arrived));

            group(id, arrived, cleaned, memberShown, failures);
            contact(id, arrived, cleaned, contactShown, failures);
        }
        assertTrue("no vectors", checked > 100);
        assertTrue(failures.size() + " failures of " + checked + " vectors:\n" + String.join("\n", failures),
                   failures.isEmpty());
    }

    private void group(final String id, final String arrived, final String cleaned, final String shown,
                       final List<String> failures)
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x4E);
        chatId[30] = (byte) (n >> 8);
        chatId[31] = (byte) n;
        Tox.reset(300L + n, chatId);
        Tox.member(PEER, key, arrived);
        final String gid = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(gid);
        final GroupDB g = new GroupDB();
        g.group_identifier = gid;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);

        // A text of the member arrives: its row is recorded with the name toxcore has; then the name callback.
        HelperGroup.ensure_group_peer_recorded(gid, Tox.group, key, arrived);
        HelperGroup.update_group_peer_in_db(Tox.group, gid, PEER, key, 2);
        final GroupPeerDB row = HelperGroup.lookup_group_peer_by_pubkey(gid, key);
        if (row == null)
        {
            failures.add(id + ": no row of the member");
            return;
        }
        if (!cleaned.isEmpty())
        {
            expect(failures, id + ": member row keeps the name as it arrived", arrived, row.peer_name);
        }
        else if (row.peer_name != null && row.peer_name.contains("#"))
        {
            failures.add(id + ": member row keeps a label: " + row.peer_name);
        }
        // The name an entry of the member keeps (GroupMessage.tox_group_peername).
        final String kept = HelperGroup.group_peer_name_to_keep(gid, key, PEER);
        if (!cleaned.isEmpty())
        {
            expect(failures, id + ": the entry keeps the name as it arrived", arrived, kept);
        }
        else if (kept != null && kept.contains("#"))
        {
            failures.add(id + ": the entry keeps a label: " + kept);
        }

        // The members, as the dossier, the side panel and the mention list read them.
        String member = null;
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.dedupe_group_members_for_display(
                HelperGroup.collect_group_members_for_display(gid)))
        {
            if (key.equalsIgnoreCase(m.pubkey))
            {
                member = m.name;
            }
        }
        expect(failures, id + ": members", shown, member);

        // The author of an entry, as the bubble, the chat list and forwarding name it.
        expect(failures, id + ": entry author", shown, author(gid, arrived));

        // The member is gone: the name the peer table and the entry kept.
        Tox.exit(PEER);
        expect(failures, id + ": entry author, member gone", shown, author(gid, arrived));

        // A service line naming the member (joined, left, renamed): its block keeps the name as it arrived, the line
        // shows it cleaned, else the label of the key in the block.
        final GroupSystemLine.Stored line = GroupSystemLine.parse(GroupSystemLine.compose(
                LINE_WORDS, GroupSystemLine.Kind.JOINED,
                Collections.singletonList(GroupSystemLine.Arg.member(key, arrived))));
        if (line == null)
        {
            failures.add(id + ": no service line");
            return;
        }
        expect(failures, id + ": service line keeps the name as it arrived", arrived, line.args.get(0).name);
        final GroupSystemLine.Rendered drawn = GroupSystemLine.render(LINE_WORDS.template(line.kind), line.args,
                                                                      LINE_WORDS);
        expect(failures, id + ": service line", shown, drawn == null ? null : drawn.names.get(0).fullName);
    }

    /** The words of a service line as the app's English has them. */
    private static final GroupSystemLine.Words LINE_WORDS = new GroupSystemLine.Words()
    {
        @Override
        public String template(final GroupSystemLine.Kind kind)
        {
            return "%1$s joined the group";
        }

        @Override
        public String exitWord(final int exitType)
        {
            return "";
        }
    };

    private String author(final String gid, final String kept)
    {
        final String name = HelperGroup.group_entry_author_name(gid, key, kept);
        return name != null ? name : HelperFriend.member_fallback_label(key);
    }

    private void contact(final String id, final String arrived, final String cleaned, final String shown,
                         final List<String> failures)
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final FriendList f = new FriendList();
        f.tox_public_key_string = key;
        db.insertIntoFriendList(f);
        MainActivity.cache_fnum_pubkey.put(FRIEND, key);
        Tox.friendName = arrived;

        MainActivity.android_tox_callback_friend_name_cb_method(FRIEND, arrived, arrived.length());

        final FriendList row = HelperFriend.lookup_friendlist_by_pubkey(key);
        assertNotNull(row);
        if (!cleaned.isEmpty())
        {
            expect(failures, id + ": contact row keeps the name as it arrived", arrived, row.name);
        }
        expect(failures, id + ": contact shown", shown, HelperFriend.get_friend_name_from_pubkey(key));
        expect(failures, id + ": contact shown (row)", shown, HelperFriend.friend_shown_name(row));
        expect(failures, id + ": contact resolved", shown, HelperFriend.resolve_name_for_pubkey(key, arrived));
    }

    private static String tag(final String publicKey)
    {
        return publicKey.substring(publicKey.length() - 6).toUpperCase(Locale.ROOT);
    }

    private static void expect(final List<String> failures, final String what, final Object want, final Object got)
    {
        if (want == null ? got != null : !want.equals(got))
        {
            failures.add(what + " = " + got + ", want " + want);
        }
    }

    // ---- toxcore ----

    /** toxcore as far as a member's and a contact's name ask it: one group with one member, one contact. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static volatile long group = -1L;
        static volatile String friendName;
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> LISTED = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            LISTED.clear();
            NAMES.clear();
            friendName = null;
        }

        static void member(final long peer, final String publicKey, final String name)
        {
            LISTED.put(peer, publicKey);
            NAMES.put(peer, name);
        }

        static void exit(final long peer)
        {
            LISTED.remove(peer);
            NAMES.remove(peer);
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (group_number != group)
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : LISTED.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return group_number == group ? LISTED.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (group_number != group)
            {
                return null;
            }
            final long[] peers = new long[LISTED.size()];
            int i = 0;
            for (final Long peer : LISTED.keySet())
            {
                peers[i++] = peer;
            }
            Arrays.sort(peers);
            return peers;
        }

        /** A peer by its key, as toxcore finds it (HelperGroup asks so for a name and for a peer it lists). */
        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key_string)
        {
            if ((group_number != group) || peer_public_key_string == null)
            {
                return -1L;
            }
            for (final Long peer : LISTED.keySet())
            {
                if (peer_public_key_string.equalsIgnoreCase(LISTED.get(peer)))
                {
                    return peer;
                }
            }
            return -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : -1;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return (group_number == group && LISTED.containsKey(peer_id)) ? 2 : 0;
        }

        @Implementation
        protected static String tox_group_savedpeer_get_public_key(final long group_number, final long slot_num)
        {
            return "-1";
        }

        @Implementation
        protected static long tox_group_offline_peer_count(final long group_number)
        {
            return 0L;
        }

        @Implementation
        protected static String tox_friend_get_name(final long friend_number)
        {
            return friend_number == FRIEND ? friendName : "-1";
        }
    }
}
