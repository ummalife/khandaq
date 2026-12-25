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
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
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
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 62 and 67): what a text of a group with topics notifies,
 * through the live receive path as it is (HelperGroup.android_tox_callback_group_message_cb_method_wrapper), with
 * toxcore the stand-in GroupHistoryPrivacyTest.Tox and the app's database on the SQLite of Android, the table of the
 * topics and the book of the wholes with it, so that an event is taken and a whole is made as on a phone. The
 * notification of a text of its own is the key the receive path adds (HelperMsgNotification); that of a whole is what
 * the wire of the wholes is given (WholeReceiveProbe).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class ForumTopicReceiveTest
{
    private static final long MANAGER = 5L;
    private static final long MEMBER = 6L;
    private static final String MANAGER_KEY = key("A5");
    private static final String MEMBER_KEY = key("B6");
    private static final String LESSONS = "91afa260d5159acd";
    private static final String QUESTIONS = "71ff5caae09d3612";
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
        NgcHistorySyncBudget.resetAllForTest();
        HelperMsgNotification.global_active_notifications.clear();
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x6D);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(700L + n, chatId);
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
        // No contact has any of these keys: the friend lookup of a notification answers from its cache.
        for (final String key : new String[]{group, group + "#" + LESSONS, group + "#" + QUESTIONS})
        {
            MainActivity.cache_pubkey_fnum.put(key, -1L);
            MainActivity.cache_pubkey_fnum.put(key.toUpperCase(Locale.ROOT), -1L);
        }
        // toxcore gives the manager the role of a moderator, as ForumTopics asks it; anything else as the app does.
        ForumTopics.use(new ForumTopics(new ManagerPlatform(new ForumTopics.AppPlatform())));
        probe = new WholeReceiveProbe();
        probe.now = 1_000L;
    }

    @After
    public void tearDown()
    {
        probe.close();
        ForumTopics.use(null);
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.cache_pubkey_fnum.clear();
        ForumTopicPlaces.everythingGone();
        ForumTopicScreens.heldChanged(null);
        GroupWholeMap.useForTest(null, null);
        GroupLiveSignature.useForTest(null, null, null);
        TrifaToxService.is_tox_started = wasStarted;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Rule 62: an event of the topics that a manager wrote is taken as its row is stored, a line of its topic that
     * notifies nothing; the same event of a member, which is not taken, stands in its topic as a text and notifies
     * there, under the topic's key (rule 61).
     */
    @Test
    public void an_event_taken_notifies_nothing_and_one_not_taken_notifies_in_its_topic()
    {
        final long nowS = System.currentTimeMillis() / 1000L;
        comesLive(MANAGER, 0x0E000001, newTopic(LESSONS, "Lessons", nowS));
        final GroupMessage taken = only(0x0E000001);
        assertTrue("the event of the manager is taken", taken.forum_topic_taken);
        assertEquals(LESSONS, taken.forum_topic);
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        comesLive(MEMBER, 0x0E000002, newTopic(QUESTIONS, "Questions", nowS));
        final GroupMessage notTaken = only(0x0E000002);
        assertFalse("the event of a member is not taken", notTaken.forum_topic_taken);
        assertEquals(QUESTIONS, notTaken.forum_topic);
        assertEquals("[" + group + "#" + QUESTIONS + "]",
                     HelperMsgNotification.global_active_notifications.toString());
    }

    /**
     * Rule 67: a text of a topic muted here notifies nothing, while a text of General and one of another topic notify,
     * each under the key of its place (rule 61); the mute ended, the topic's next text notifies again.
     */
    @Test
    public void a_text_of_a_topic_muted_here_notifies_nothing_and_one_of_another_place_does()
    {
        muteHere(LESSONS, ChatMute.FOREVER);
        comesLive(MEMBER, 0x0E000011, ForumTopicRules.writeBlock(LESSONS, "In the topic muted here"));
        assertEquals(LESSONS, only(0x0E000011).forum_topic);
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        comesLive(MEMBER, 0x0E000012, ForumTopicRules.writeBlock(QUESTIONS, "In another topic"));
        comesLive(MEMBER, 0x0E000013, "In General");
        assertTrue(HelperMsgNotification.global_active_notifications.contains(group + "#" + QUESTIONS));
        assertTrue(HelperMsgNotification.global_active_notifications.contains(group));
        assertEquals(2, HelperMsgNotification.global_active_notifications.size());

        muteHere(LESSONS, System.currentTimeMillis() / 1000L - 1L);
        comesLive(MEMBER, 0x0E000014, ForumTopicRules.writeBlock(LESSONS, "After the mute"));
        assertTrue(HelperMsgNotification.global_active_notifications.contains(group + "#" + LESSONS));
    }

    /**
     * Rule 67 and docs/LONG-TEXTS.md 7.4: a whole whose parts stand in a topic muted here notifies nothing, as each of
     * its parts would not have; the same whole in a topic not muted notifies once, in the place of its first part.
     */
    @Test
    public void a_whole_in_a_topic_muted_here_notifies_nothing_and_in_a_topic_not_muted_once_in_its_place()
    {
        muteHere(LESSONS, ChatMute.FOREVER);
        map(MEMBER_KEY, "Peace be ", "upon you");
        comesLive(MEMBER, 0x0E000021, ForumTopicRules.writeBlock(LESSONS, "Peace be "));
        comesLive(MEMBER, 0x0E000022, ForumTopicRules.writeBlock(LESSONS, "upon you"));
        final GroupMessage first = only(0x0E000021);
        assertEquals("the parts made a whole", first.id, only(0x0E000022).whole_first);
        assertTrue("a whole in a topic muted here notified: " + probe.alerted, probe.alerted.isEmpty());
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        map(MEMBER_KEY, "Peace be ", "upon you all");
        comesLive(MEMBER, 0x0E000023, ForumTopicRules.writeBlock(QUESTIONS, "Peace be "));
        comesLive(MEMBER, 0x0E000024, ForumTopicRules.writeBlock(QUESTIONS, "upon you all"));
        assertEquals(1, probe.alerted.size());
        assertTrue(probe.alerted.get(0).notifies);
        assertEquals(QUESTIONS, probe.alerted.get(0).topic);
        assertEquals(ForumTopicRules.writeBlock(QUESTIONS, "Peace be upon you all"), probe.alerted.get(0).words);
    }

    /**
     * Rule 67: a mention of us gets through the mute of a topic, as through the group's: a text of a topic muted here
     * that names us notifies, in the place it stands in; one that names nobody stays quiet.
     */
    @Test
    public void a_mention_of_us_gets_through_the_mute_of_a_topic_as_through_the_groups()
    {
        final Context before = MainActivity.context_s;
        // The notification of a mention opens with the app's words for it (group_mention_notification_prefix).
        MainActivity.context_s = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        try
        {
            muteHere(LESSONS, ChatMute.FOREVER);
            final Map.Entry<String, String> us = ourHandle();
            comesLive(MEMBER, 0x0E000031, ForumTopicRules.writeBlock(LESSONS, "Nobody named here"));
            assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                       HelperMsgNotification.global_active_notifications.isEmpty());

            comesLive(MEMBER, 0x0E000032, ForumTopicRules.writeBlock(LESSONS, mentions(us) + "Look at this"));
            assertEquals(LESSONS, only(0x0E000032).forum_topic);
            assertEquals("[" + group + "#" + LESSONS + "]",
                         HelperMsgNotification.global_active_notifications.toString());
        }
        finally
        {
            MainActivity.context_s = before;
        }
    }

    /**
     * Rule 67: a text the history brings of a topic muted here notifies nothing, as the group's mute holds back one of
     * the group; a fresh one of another topic notifies, in its place (rule 61).
     */
    @Test
    public void a_text_from_the_history_of_a_topic_muted_here_notifies_nothing_and_one_of_another_topic_does()
    {
        muteHere(LESSONS, ChatMute.FOREVER);
        assertTrue(comesFromHistory(0x0E000041, ForumTopicRules.writeBlock(LESSONS, "From the history")));
        assertEquals(LESSONS, only(0x0E000041).forum_topic);
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        assertTrue(comesFromHistory(0x0E000042, ForumTopicRules.writeBlock(QUESTIONS, "From the history too")));
        assertEquals("[" + group + "#" + QUESTIONS + "]",
                     HelperMsgNotification.global_active_notifications.toString());
    }

    /**
     * Rule 67: a file of a member whose row appears as it begins to come, in a topic muted here by its id (12.4 rule
     * 12), notifies nothing; one of another topic notifies, in its place.
     */
    @Test
    public void a_file_whose_row_appears_in_a_topic_muted_here_notifies_nothing_and_one_of_another_topic_does()
    {
        muteHere(LESSONS, ChatMute.FOREVER);
        final String muted = fileId(0x51, LESSONS);
        begins(muted);
        assertEquals(LESSONS, fileRow(muted).forum_topic);
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        begins(fileId(0x52, QUESTIONS));
        assertEquals("[" + group + "#" + QUESTIONS + "]",
                     HelperMsgNotification.global_active_notifications.toString());
    }

    /**
     * Rule 67: a file of a member that comes whole with no row before it, in a topic muted here by its id, notifies
     * nothing as its row is stored; one of another topic notifies, in its place.
     */
    @Test
    public void a_file_that_comes_whole_in_a_topic_muted_here_notifies_nothing_and_one_of_another_topic_does()
    {
        muteHere(LESSONS, ChatMute.FOREVER);
        final String muted = fileId(0x61, LESSONS);
        completes(muted);
        assertEquals(LESSONS, fileRow(muted).forum_topic);
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        completes(fileId(0x62, QUESTIONS));
        assertEquals("[" + group + "#" + QUESTIONS + "]",
                     HelperMsgNotification.global_active_notifications.toString());
    }

    // ---- what comes ----

    /** A text that comes live (toxcore's group message callback) from the member toxcore names. */
    private static void comesLive(final long fromPeer, final int msgId, final String text)
    {
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(GroupHistoryPrivacyTest.Tox.group, fromPeer, 0,
                                                                         text, text.length(), msgId & 0xffffffffL,
                                                                         false);
    }

    /**
     * A text the member wrote just now, that the history brings from the member itself, so that its author is the
     * one who sent it (HelperGroup.group_message_add_from_sync). Whether it was stored.
     */
    private boolean comesFromHistory(final int msgId, final String text)
    {
        return HelperGroup.group_message_add_from_sync(group, MEMBER_KEY, -1L, MEMBER_KEY, 0, text, text.length(),
                                                       System.currentTimeMillis(),
                                                       String.format(Locale.ROOT, "%08x", msgId),
                                                       TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value,
                                                       "Member");
    }

    /** The first chunk of the member's file came: its row appears (HelperGroup.handle_incoming_group_file_begin). */
    private void begins(final String idHex)
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = assembly(idHex);
        HelperGroup.handle_incoming_group_file_begin(asm.groupNumber, MEMBER, group, asm.msgId, asm);
    }

    /** The member's file came whole, no row of it here before (HelperGroup.handle_incoming_group_file_complete). */
    private void completes(final String idHex)
    {
        HelperGroup.handle_incoming_group_file_complete(GroupHistoryPrivacyTest.Tox.group, MEMBER, assembly(idHex));
    }

    /** The assembly of a photo of the member with this id, none of its bytes kept (no path). */
    private NgcGroupFileTransfer.IncomingAssembly assembly(final String idHex)
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.msgId = HelperGeneric.hex_to_bytes(idHex);
        asm.groupId = group;
        asm.groupNumber = GroupHistoryPrivacyTest.Tox.group;
        asm.peerId = MEMBER;
        asm.senderPubkey = MEMBER_KEY;
        asm.filename = "photo.jpg";
        asm.displayFilename = "photo.jpg";
        asm.totalSize = 4_096L;
        return asm;
    }

    /** Our key as the handles of the members of the group have it, with our handle (GroupMentionHelper). */
    private Map.Entry<String, String> ourHandle()
    {
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(
                HelperGroup.dedupe_group_members_for_display(HelperGroup.collect_group_members_for_display(group)));
        for (final Map.Entry<String, String> entry : handles.entrySet())
        {
            if (entry.getKey().equalsIgnoreCase(self))
            {
                return entry;
            }
        }
        throw new AssertionError("no handle of ours among " + handles.keySet());
    }

    /** The block of mentions that names a member by key and handle, as a client writes it before the words. */
    private static String mentions(final Map.Entry<String, String> member)
    {
        final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
        entry.pubkey = member.getKey();
        entry.handle = member.getValue();
        return GroupMentionHelper.encodeMentionsBlock("", Arrays.asList(entry));
    }

    /** The map of these parts from member, as toxcore hands it over, its signature none. */
    private void map(final String member, final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(part.getBytes(StandardCharsets.UTF_8));
        }
        final byte[] packet = GroupWholeMap.packet(GroupWholeMap.signed(bytes),
                                                   new byte[NgcHistSigParser.SIGNATURE_SIZE]);
        probe.map(group, member, self, packet, packet.length);
    }

    /** The event that opens the topic with its title, written at {@code atS} as the app writes it (rule 6). */
    private static String newTopic(final String topic, final String title, final long atS)
    {
        return ForumTopicRules.writeEvent(topic, "new", atS, "\uD83D\uDCDA", title, "New topic: %1", "Unnamed topic",
                                          null);
    }

    /** This device's own mute of the topic of the group, as its table keeps it (ForumTopicMuteTest.muteHere). */
    private void muteHere(final String topic, final long mutedUntil)
    {
        ForumTopicMuteTest.muteHere(db, GroupPhotoBook.id(group), topic, mutedUntil);
    }

    // ---- rows ----

    private static GroupMessage only(final int msgId)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage()
                                                            .message_id_toxEq(String.format(Locale.ROOT, "%08x",
                                                                                            msgId)).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private static GroupMessage fileRow(final String idHex)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage()
                                                            .msg_id_hashEq(idHex.toUpperCase(Locale.ROOT)).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    // ---- values ----

    /** The id of a new file of the member, n its last bytes, in the topic (ForumTopicRules.fileIdIn). */
    private static String fileId(final int n, final String topic)
    {
        return ForumTopicRules.fileIdIn(String.format(Locale.ROOT, "%064X", n), topic);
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

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }

    /** The app's way to toxcore, with the manager a moderator and ourselves a member; we send nothing to a member. */
    private static final class ManagerPlatform implements ForumTopics.Platform
    {
        private final ForumTopics.Platform app;

        ManagerPlatform(final ForumTopics.Platform app)
        {
            this.app = app;
        }

        @Override
        public long nowMs()
        {
            return app.nowMs();
        }

        @Override
        public long elapsedMs()
        {
            return app.elapsedMs();
        }

        @Override
        public int random(final int bound)
        {
            return app.random(bound);
        }

        @Override
        public void run(final Runnable task)
        {
            app.run(task);
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            return app.schedule(task, delayMs);
        }

        @Override
        public long groupNumber(final String groupId)
        {
            return app.groupNumber(groupId);
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return app.groupId(groupNumber);
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            return GroupPhotoRules.ROLE_USER;
        }

        @Override
        public long selfPeerId(final long groupNumber)
        {
            return app.selfPeerId(groupNumber);
        }

        @Override
        public String selfKey(final long groupNumber)
        {
            return app.selfKey(groupNumber);
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            return (peerId == MANAGER) ? GroupPhotoRules.ROLE_MODERATOR : app.peerRole(groupNumber, peerId);
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return app.peerKey(groupNumber, peerId);
        }

        @Override
        public long peerId(final String groupId, final String peerKey)
        {
            return app.peerId(groupId, peerKey);
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            return false;
        }

        @Override
        public boolean community(final String groupId)
        {
            return app.community(groupId);
        }

        @Override
        public boolean markTaken(final long rowId)
        {
            return app.markTaken(rowId);
        }
    }
}
