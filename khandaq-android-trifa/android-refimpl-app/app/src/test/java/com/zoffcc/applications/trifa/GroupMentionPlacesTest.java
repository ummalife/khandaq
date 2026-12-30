package com.zoffcc.applications.trifa;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): what Android does with a text of a group that
 * mentions us, through the live receive path as it is
 * (HelperGroup.android_tox_callback_group_message_cb_method_wrapper) on the bed of ForumTopicReceiveTest: toxcore the
 * stand-in GroupHistoryPrivacyTest.Tox, the app's database on the SQLite of Android. Only when someone mentions you
 * tells of a mention alone, a mention breaks the mute of the group, and the chat colours a stored text as its
 * notification reads it. A forward names nobody; a token that the block gives to another key is theirs, a key no
 * member has here too; and B, the handle the app derives for us, with "_" and the first 4 or 8 hex of our key, as a
 * device that lists other members makes it, names us.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupMentionPlacesTest
{
    private static final long MANAGER = 5L;
    private static final long MEMBER = 6L;
    private static final String MANAGER_KEY = key("A5");
    private static final String MEMBER_KEY = key("B6");
    /** A key no member of the group has. */
    private static final String NOT_LISTED = key("D7");
    private static final int PUBLIC = 0;

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    /** No key of any member is known: a map is taken unchecked. */
    private static final GroupLiveSignature.Keys NO_KEY = new GroupLiveSignature.Keys()
    {
        @Override
        public String ours(final String groupId)
        {
            return null;
        }

        @Override
        public byte[] sign(final String groupId, final byte[] preimage)
        {
            return null;
        }

        @Override
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return null;
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return false;
        }
    };

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private boolean wasStarted;
    private boolean switchBefore;
    private Context contextBefore;
    private WholeReceiveProbe probe;
    private String group;
    /** Our own key in the group, as toxcore gives it. */
    private String self;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        GroupWholeMap.useForTest(NO_KEY, null);
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        world.now = System.currentTimeMillis();
        GroupModeration.use(new GroupModeration(world));
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        switchBefore = GroupAttention.mentionsOnly;
        GroupAttention.mentionsOnly = false;
        contextBefore = MainActivity.context_s;
        // The notification of a mention opens with the app's words for it (group_mention_notification_prefix).
        MainActivity.context_s = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        NgcHistorySyncBudget.resetAllForTest();
        HelperMsgNotification.global_active_notifications.clear();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x7A);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(800L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        GroupHistoryPrivacyTest.Tox.member(MANAGER, MANAGER_KEY, "Manager");
        GroupHistoryPrivacyTest.Tox.member(MEMBER, MEMBER_KEY, "Member");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        self = HelperGroup.tox_group_self_get_public_key__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(self);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Group";
        g.who_invited__tox_public_key_string = "";
        TrifaToxService.orma.insertIntoGroupDB(g);
        // No contact has the key of the group: the friend lookup of a notification answers from its cache.
        MainActivity.cache_pubkey_fnum.put(group, -1L);
        MainActivity.cache_pubkey_fnum.put(group.toUpperCase(Locale.ROOT), -1L);
        probe = new WholeReceiveProbe();
        probe.now = 1_000L;
    }

    @After
    public void tearDown()
    {
        probe.close();
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.context_s = contextBefore;
        GroupAttention.mentionsOnly = switchBefore;
        GroupWholeMap.useForTest(null, null);
        GroupLiveSignature.useForTest(null, null, null);
        TrifaToxService.is_tox_started = wasStarted;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Only when someone mentions you: a forward whose header line names us is quiet, its words having been written
     * for another chat; our handle with the suffix of 4 hex of our key is told of.
     */
    @Test
    public void with_only_mentions_a_forward_that_names_us_is_quiet_and_a_suffix_of_our_key_is_told_of()
    {
        GroupAttention.mentionsOnly = true;
        final String b = ourHandle();
        comesLive(MEMBER, 0x0F000001, forwardFrom(b));
        assertTrue("a forward that names us was told of", HelperMsgNotification.global_active_notifications.isEmpty());

        comesLive(MEMBER, 0x0F000002, suffixed(b, 4) + " look at this");
        assertTrue("a suffix of 4 hex of our key was not told of",
                   HelperMsgNotification.global_active_notifications.contains(group));
    }

    /**
     * The mute of the group (docs/SOUNDS.md, rule 11): a token of ours that the block gives to a key no member has is
     * no mention of us and the group stays quiet; our handle with the suffix of 8 hex of our key breaks the mute.
     */
    @Test
    public void a_mute_of_the_group_holds_a_token_the_block_gives_another_key_and_a_suffix_of_our_key_breaks_it()
    {
        muteTheGroup();
        final String b = ourHandle();
        comesLive(MEMBER, 0x0F000011, block(NOT_LISTED, b) + "@" + b + " look at this");
        assertTrue("a token the block gives to another key broke the mute",
                   HelperMsgNotification.global_active_notifications.isEmpty());

        comesLive(MEMBER, 0x0F000012, suffixed(b, 8) + " look at this");
        assertTrue("a suffix of 8 hex of our key did not break the mute",
                   HelperMsgNotification.global_active_notifications.contains(group));
    }

    /** The colour of a stored text in the chat is the mention its notification reads in it, no more and no less. */
    @Test
    public void the_chat_colours_a_text_as_its_notification_reads_it() throws Exception
    {
        final String b = ourHandle();
        comesLive(MEMBER, 0x0F000021, forwardFrom(b));
        assertFalse("a forward that names us is coloured", colouredAsMention(only(0x0F000021)));

        comesLive(MEMBER, 0x0F000022, suffixed(b, 4) + " look at this");
        assertTrue("a suffix of 4 hex of our key is not coloured", colouredAsMention(only(0x0F000022)));

        comesLive(MEMBER, 0x0F000023, block(NOT_LISTED, b) + "@" + b + " look at this");
        assertFalse("a token the block gives to another key is coloured", colouredAsMention(only(0x0F000023)));
    }

    // ---- what comes ----

    /** A text that comes live (toxcore's group message callback) from the member toxcore names. */
    private static void comesLive(final long fromPeer, final int msgId, final String text)
    {
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(GroupHistoryPrivacyTest.Tox.group, fromPeer, 0,
                                                                         text, text.length(), msgId & 0xffffffffL,
                                                                         false);
    }

    /** A text forwarded from the member of the handle, its header line as the clients write it, and its words. */
    private static String forwardFrom(final String handle)
    {
        return AirForward.MARK + "Forwarded from @" + handle + "\nLook at this";
    }

    /** The token of the handle with "_" and the first {@code digits} hex of our key. */
    private String suffixed(final String handle, final int digits)
    {
        return "@" + handle + "_" + self.substring(0, digits);
    }

    /** The block of mentions that gives the handle to the key, as a client writes it before the words. */
    private static String block(final String key, final String handle)
    {
        final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
        entry.pubkey = key;
        entry.handle = handle;
        return GroupMentionHelper.encodeMentionsBlock("", Arrays.asList(entry));
    }

    /** This device's mute of the group, for good, written as the app writes it (ChatMuteStore). */
    private void muteTheGroup()
    {
        ChatMuteStore.set(ChatMuteStore.Kind.GROUP, group, ChatMute.FOREVER);
    }

    /** Our handle in the group, as the app derives the handles of its members (GroupMentionHelper). */
    private String ourHandle()
    {
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(
                HelperGroup.dedupe_group_members_for_display(HelperGroup.collect_group_members_for_display(group)));
        for (final Map.Entry<String, String> entry : handles.entrySet())
        {
            if (entry.getKey().equalsIgnoreCase(self))
            {
                return entry.getValue();
            }
        }
        throw new AssertionError("no handle of ours among " + handles.keySet());
    }

    /** Whether the chat colours the row as one that mentions us: the holder's check, then the fill of its bubble. */
    private static boolean colouredAsMention(final GroupMessage row) throws Exception
    {
        final Method check = GroupMessageListHolder_text_incoming_not_read.class.getDeclaredMethod(
                "mentionsSelf", GroupMentionHelper.ParsedGroupText.class, GroupMessage.class);
        check.setAccessible(true);
        final boolean mentionsYou = (Boolean) check.invoke(null, GroupMentionHelper.parse(row.text), row);
        return AirTranscript.fillOf(row, mentionsYou) == AirBubbleFill.MENTION;
    }

    // ---- rows and values ----

    private static GroupMessage only(final int msgId)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage()
                                                            .message_id_toxEq(String.format(Locale.ROOT, "%08x",
                                                                                            msgId)).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }
}
