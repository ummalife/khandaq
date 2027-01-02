package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): what an import over the profile left outside the tables it wipes, taken away at
 * the start of toxcore that loads the save it brought (ImportLeftovers.atStart), by the rule of the own key. With
 * another own key than the profile had before the import, every row kept by the key of a contact or of a group goes,
 * with the rows of the records of contacts and groups (the blocks stay), the stars, the pins, what the groups show a
 * new member and the push previews; with the same key, or a key before that is not known, only what is kept for the
 * chats the save does not have. The marks of Khandaq Community stay, each under the start of its own key. The rows of
 * messages and files go either way, the import took every one, and so do the notifications of the main space, the
 * files sent and the files of the chats no row names. Chats that do not read take nothing kept by a key; a read of the
 * rows or of a holder of files that fails takes none of them. The rule runs once for an import, and the caches of the
 * rows the start does not read again forget what they held.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ImportLeftoversTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** The own key of the profile before the import, and another one a save brought. */
    private static final String BEFORE = "A1".repeat(32);
    private static final String OTHER = "B2".repeat(32);
    /** A contact, a group and a conference the save has, and a contact and a group it does not. */
    private static final String PERSON = "C3".repeat(32);
    private static final String GONE = "D4".repeat(32);
    private static final String GROUP = "5e".repeat(32);
    private static final String GONE_GROUP = "6f".repeat(32);
    private static final String CONFERENCE = "7a".repeat(32);
    /** A message's hash. */
    private static final String HASH = "0c".repeat(32);

    /**
     * The families of rows kept by the key of a chat, by their writers: the start of their keys, what the key after it
     * is, the class that writes them and a literal of it that the start of the keys is made of.
     */
    private static final Object[][] FAMILIES = {
            {"draft_f_", ImportLeftovers.Kind.CONTACT, "ChatDraftHelper", "draft_f_"},
            {"draft_reply_f_", ImportLeftovers.Kind.CONTACT, "ChatDraftHelper", "draft_reply_f_"},
            {"kqad_f_", ImportLeftovers.Kind.CONTACT, "AutoDeleteBook", "kqad_f_"},
            {"kqdel_f_", ImportLeftovers.Kind.CONTACT, "HelperMessageDelete", "kqdel_f_"},
            {"kqseen_w_", ImportLeftovers.Kind.CONTACT, "HelperMessageSeen", "kqseen_w_"},
            {"kqseen_p_", ImportLeftovers.Kind.CONTACT, "HelperMessageSeen", "kqseen_p_"},
            {"kqseen_t_", ImportLeftovers.Kind.CONTACT, "HelperMessageSeen", "kqseen_t_"},
            {"khandaq_pushcap_", ImportLeftovers.Kind.CONTACT, "KhandaqPushCapability", "khandaq_pushcap_"},
            {"kqdmsendstop_", ImportLeftovers.Kind.CONTACT, "HelperFileReoffer", "kqdmsendstop_"},
            {"kq_contact_id:", ImportLeftovers.Kind.CONTACT, "ContactIds", "kq_contact_id:"},
            {"kq_chunks_friend:", ImportLeftovers.Kind.CONTACT, "DirectTextRoute", "kq_chunks_friend:"},
            {"kq_online_ask_contact:", ImportLeftovers.Kind.CONTACT, "OnlineAsks", "kq_online_ask_contact:"},
            {"kq_reply_deleted:f:", ImportLeftovers.Kind.CONTACT, "ReplyTargetTombstones", "kq_reply_deleted:"},
            {"draft_g_", ImportLeftovers.Kind.GROUP, "ChatDraftHelper", "draft_g_"},
            {"draft_reply_g_", ImportLeftovers.Kind.GROUP, "ChatDraftHelper", "draft_reply_g_"},
            {"kqad_g_", ImportLeftovers.Kind.GROUP, "AutoDeleteBook", "kqad_g_"},
            {"kqngcdeleted_", ImportLeftovers.Kind.GROUP, "GroupMessageTombstones", "kqngcdeleted_"},
            {"kqngccancel_", ImportLeftovers.Kind.GROUP, "HelperGroup", "kqngccancel_"},
            {"kqngcstop_", ImportLeftovers.Kind.GROUP, "HelperGroup", "kqngcstop_"},
            {"kqngctap_", ImportLeftovers.Kind.GROUP, "HelperGroup", "kqngctap_"},
            {"kqngcasked_", ImportLeftovers.Kind.GROUP, "HelperGroup", "kqngcasked_"},
            {"kqngcdeparted_", ImportLeftovers.Kind.GROUP, "HelperGroup", "kqngcdeparted_"},
            {"kqngcselfname_", ImportLeftovers.Kind.GROUP, "GroupOwnNames", "kqngcselfname_"},
            {"kqngcsend_", ImportLeftovers.Kind.GROUP, "NgcGroupFileTransfer", "kqngcsend_"},
            {"kqngcresume_", ImportLeftovers.Kind.GROUP, "NgcGroupFileTransfer", "kqngcresume_"},
            {"kqngcwant_", ImportLeftovers.Kind.GROUP, "NgcGroupFileTransfer", "kqngcwant_"},
            {"kqhsksec_", ImportLeftovers.Kind.GROUP, "NgcHskStore", "kqhsksec_"},
            {"kqhskpub_", ImportLeftovers.Kind.GROUP, "NgcHskStore", "kqhskpub_"},
            {"kqhskowner_", ImportLeftovers.Kind.GROUP, "NgcHskStore", "kqhskowner_"},
            {"kqhskdir_", ImportLeftovers.Kind.GROUP, "NgcHskDirectory", "kqhskdir_"},
            {"kqhistver_", ImportLeftovers.Kind.GROUP, "NgcSignedHistory", "kqhistver_"},
            {"kqngcsha_", ImportLeftovers.Kind.GROUP, "GroupFileHashes", "kqngcsha_"},
            {"kqftail:", ImportLeftovers.Kind.GROUP, "GroupFileTails", "kqftail:"},
            {"kq_group_password_join:", ImportLeftovers.Kind.GROUP, "GroupPasswordJoin", "kq_group_password_join:"},
            {"kq_group_password_set:", ImportLeftovers.Kind.GROUP, "GroupPasswordJoin", "kq_group_password_set:"},
            {"kqnotice_", ImportLeftovers.Kind.GROUP, "LargeFileNotices", "kqnotice_"},
            {"kq_online_ask_member:", ImportLeftovers.Kind.GROUP, "OnlineAsks", "kq_online_ask_member:"},
            {"kq_reply_deleted:g:", ImportLeftovers.Kind.GROUP, "ReplyTargetTombstones", "kq_reply_deleted:"},
            {"kq_group_contact_offer_to:", ImportLeftovers.Kind.GROUP, "GroupContactExchange",
             "kq_group_contact_offer_to:"},
            {"kq_group_contact_waiting:", ImportLeftovers.Kind.GROUP, "GroupContactExchange",
             "kq_group_contact_waiting:"},
            {"kq_group_contact_claim:", ImportLeftovers.Kind.GROUP, "GroupContactExchange", "kq_group_contact_claim:"},
            {"kq_group_contact_member:", ImportLeftovers.Kind.GROUP, "GroupContactExchange",
             "kq_group_contact_member:"},
            {"kq_group_contact_denied:", ImportLeftovers.Kind.GROUP, "GroupContactExchange",
             "kq_group_contact_denied:"},
            {"kq_group_invite_member:", ImportLeftovers.Kind.GROUP, "GroupInviteMembers", "kq_group_invite_member:"},
            {"kq_group_invited:", ImportLeftovers.Kind.GROUP, "GroupInviteMembers", "kq_group_invited:"},
            {"kqownsent_", ImportLeftovers.Kind.GROUP, "OwnSentLedger", "kqownsent_"},
            {"kqownslot_", ImportLeftovers.Kind.GROUP, "OwnSentLedger", "kqownslot_"},
            {"kqownmeta_", ImportLeftovers.Kind.GROUP, "OwnSentLedger", "kqownmeta_"},
            {"kqownkeys_", ImportLeftovers.Kind.GROUP, "OwnGroupKeys", "kqownkeys_"},
            {"community.autoJoinDone:", ImportLeftovers.Kind.OWN, "KhandaqCommunity", "community.autoJoinDone"},
            {"community.left:", ImportLeftovers.Kind.OWN, "KhandaqCommunity", "community.left"},
            {"community.muted:", ImportLeftovers.Kind.OWN, "KhandaqCommunity", "community.muted"},
            {"community.soundRestored:", ImportLeftovers.Kind.OWN, "KhandaqCommunity", "community.soundRestored"},
            {"community.hintSeen:", ImportLeftovers.Kind.OWN, "KhandaqCommunity", "community.hintSeen"},
            {"kqpr_", ImportLeftovers.Kind.MESSAGE, "PushRows", "kqpr_"},
            {"kqngcprep_", ImportLeftovers.Kind.MESSAGE, "GroupOutgoingCopy", "kqngcprep_"},
            {"kqfcap:", ImportLeftovers.Kind.MESSAGE, "GroupCaptionFields", "kqfcap:"},
    };

    /** The rows under one key each that keep records of contacts and groups, by their writers; not the blocks. */
    private static final String[][] RECORDS = {
            {"air_contact_marks", "AirContactMarks"},
            {"air_group_invites", "AirInviteStore"},
            {"air_incoming_requests", "AirRequestStore"},
            {"air_accepted_requests", "AirRequestStore"},
            {"air_answered_group_offers", "AirRequestStore"},
            {"air_restored_contacts", "AirRequestStore"},
            {"group_hidden_members", "GroupHiddenMembers"},
            {"wake_address_book", "WakeAddressBook"},
            {"push_route_friends", "PushRoutes"},
            {"kq_restored_groups_left", "RestoredGroupsHint"},
            {"kqngcpendingleaves", "HelperGroup"},
            {"kqngcpendinginvites", "HelperGroup"},
            {"kqowngroups", "OwnSentLedger"},
            {"kq_group_invite_member_groups", "GroupInviteMembers"},
            {"kq_group_invited_groups", "GroupInviteMembers"},
    };

    /** Rows that stay whatever the key: of the device, of the relay, of the profile, and the blocks. */
    private static final String[] STAYING = {
            "air_blocked_keys", "NotificationToken", "khandaq_pushcap_token", "khandaq_pushcap_pending_cid",
            "khandaq_pushcap_pending_cap", "khandaq_pushcap_nonce_41", "push_route_cap", "push_route_id",
            "push_route_at", "push_route_token", "push_route_revoke", "kq_group_contact_offer:5f1e",
            "kq_online_seen_by", "appearance", "VFS_OWN_AVATAR_FNAME", "kqad_default", "kqfcap_since",
            "kqownbackfill", "kqgroupfile_private_rule_since", "LOGFRIEND_TOXID", "bootstrap_defaults_version",
    };

    /** The forgets of the caches of rows that the start does not read again. */
    private static final String[] FORGETS = {
            "ChatDraftHelper.forget_all_read();", "AirContactMarks.forgetRead();", "AirInviteStore.forgetRead();",
            "AirRequestStore.forgetRead();", "GroupHiddenMembers.forgetRead();", "GroupPasswordJoin.forgetRead();",
            "HelperGroup.forget_group_rows_read();", "NgcGroupFileTransfer.forgetRead();",
            "HelperMessageSeen.forgetRead();", "PushRoutes.forgetRead();", "LargeFileNotices.forgetRead();",
    };

    private Context context;
    private SharedPreferences prefs;
    private NotificationManager nm;
    private OrmaDatabase ormaBefore;
    private ImportLeftovers.Store storeBefore;
    private final InMemoryOrma db = new InMemoryOrma();
    private final MemoryStore store = new MemoryStore();

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        clearAll();
        nm = context.getSystemService(NotificationManager.class);
        nm.cancelAll();
        ormaBefore = TrifaToxService.orma;
        TrifaToxService.orma = db;
        storeBefore = ImportLeftovers.store;
        ImportLeftovers.store = store;
    }

    @After
    public void tearDown()
    {
        clearAll();
        nm.cancelAll();
        TrifaToxService.orma = ormaBefore;
        ImportLeftovers.store = storeBefore;
    }

    private void clearAll()
    {
        prefs.edit().clear().commit();
        ChatPins.prefs(context).edit().clear().commit();
        NewMemberHistoryStore.prefs(context).edit().clear().commit();
        PushPreviewStore.wipeAll(context);
    }

    // ---- the marks ----

    /**
     * The import writes the own key before it beside the mark, in the one commit of the mark; a second import before
     * the chats loaded keeps the first one's and is taken away again; the load of the chats takes all three, in one
     * commit. Without an anchor there is no key before.
     */
    @Test
    public void the_key_before_goes_beside_the_mark_in_its_commit_and_the_load_takes_them_all()
    {
        final MemoryPreferences memory = new MemoryPreferences();
        memory.edit().putString("kq_own_tox_pubkey", BEFORE).commit();
        final int before = memory.commits;
        assertTrue(ImportHold.begin(memory));
        assertEquals("one commit", before + 1, memory.commits);
        assertEquals(BEFORE, memory.getString(ImportHold.KEY_BEFORE, null));
        assertFalse(memory.contains(ImportHold.SWEPT));

        memory.edit().putBoolean(ImportHold.SWEPT, true).putString("kq_own_tox_pubkey", OTHER).commit();
        assertTrue(ImportHold.begin(memory));
        assertEquals("the key before the first import", BEFORE, memory.getString(ImportHold.KEY_BEFORE, null));
        assertFalse("the second import is taken away again", memory.contains(ImportHold.SWEPT));

        memory.edit().putBoolean(ImportHold.SWEPT, true).commit();
        final int loaded = memory.commits;
        ImportHold.chatsLoaded(memory);
        assertEquals("one commit", loaded + 1, memory.commits);
        for (final String key : new String[]{ImportHold.PREF, ImportHold.KEY_BEFORE, ImportHold.SWEPT})
        {
            assertFalse(key, memory.contains(key));
        }

        final MemoryPreferences none = new MemoryPreferences();
        assertTrue(ImportHold.begin(none));
        assertTrue(ImportHold.holds(none));
        assertFalse("no anchor, no key before", none.contains(ImportHold.KEY_BEFORE));

        // A mark without a key before (of a build before this one): the anchor is the key the save brought by now.
        final MemoryPreferences older = new MemoryPreferences();
        older.edit().putBoolean(ImportHold.PREF, true).putString("kq_own_tox_pubkey", OTHER).commit();
        assertTrue(ImportHold.begin(older));
        assertFalse("not known", older.contains(ImportHold.KEY_BEFORE));
    }

    /** The key before and the mark that the rule ran are the profile's: Delete takes them, a set aside carries them. */
    @Test
    public void delete_takes_the_key_before_and_the_mark_of_the_rule_and_a_set_aside_carries_them()
    {
        assertTrue(KeptProfiles.carried(false).contains(ImportHold.KEY_BEFORE));
        assertTrue(KeptProfiles.carried(false).contains(ImportHold.SWEPT));
        prefs.edit().putString("kq_own_tox_pubkey", BEFORE).commit();
        assertTrue(ImportHold.begin(context));
        prefs.edit().putBoolean(ImportHold.SWEPT, true).commit();
        assertEquals(BEFORE, prefs.getString(ImportHold.KEY_BEFORE, null));
        DbSecretKeyStorage.wipeUserProfile(context);
        assertFalse(prefs.contains(ImportHold.KEY_BEFORE));
        assertFalse(prefs.contains(ImportHold.SWEPT));
    }

    // ---- the rows of g_opts ----

    /** With another own key every row kept by a chat goes, and the records; the blocks and the rest stay. */
    @Test
    public void another_own_key_takes_every_row_kept_by_a_chat_and_the_records_of_contacts_and_groups()
    {
        final Rows rows = rows();
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));

        assertEquals("every row of a chat or of a message", Collections.emptyList(), left(rows.everyFamily()));
        assertEquals("the marks of the Community, each profile's own", rows.own, left(rows.own));
        assertEquals("the records of contacts and groups", Collections.emptyList(), left(records()));
        assertEquals("the blocks, the device, the relay and the profile", Arrays.asList(STAYING), left(STAYING));
        assertTrue(prefs.getBoolean(ImportHold.SWEPT, false));
        assertTrue("the load of the chats takes the mark", ImportHold.holds(context));
    }

    /** With the same key only the rows of the chats the save does not have go, and those of messages and files. */
    @Test
    public void the_same_own_key_takes_only_the_rows_of_the_chats_the_save_does_not_have()
    {
        final Rows rows = rows();
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));

        assertEquals("those of the chats it has", rows.present, left(rows.present));
        assertEquals("the marks of the Community", rows.own, left(rows.own));
        assertEquals("those of the chats it has not and of messages", Collections.emptyList(),
                     left(rows.absent));
        assertEquals("the records of contacts and groups", Arrays.asList(records()), left(records()));
        assertEquals(Arrays.asList(STAYING), left(STAYING));
        assertTrue(prefs.getBoolean(ImportHold.SWEPT, false));
    }

    /** A key before that is not known (a mark of a build before this one) takes the rule of the same key. */
    @Test
    public void a_key_before_not_known_takes_the_rule_of_the_same_key()
    {
        final Rows rows = rows();
        prefs.edit().putBoolean(ImportHold.PREF, true).commit();
        ImportLeftovers.atStart(context, chats(OTHER));

        assertEquals("those of the chats it has", rows.present, left(rows.present));
        assertEquals(Collections.emptyList(), left(rows.absent));
        assertEquals("the records of contacts and groups", Arrays.asList(records()), left(records()));
        assertTrue(prefs.getBoolean(ImportHold.SWEPT, false));

        // Nor does a key before that does not read.
        final Rows again = rows();
        prefs.edit().putString(ImportHold.KEY_BEFORE, "not a key").remove(ImportHold.SWEPT).commit();
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals(again.present, left(again.present));
        assertEquals(Arrays.asList(records()), left(records()));
    }

    /** Chats that do not read take no row kept by a key with the same key, and all of them with another one. */
    @Test
    public void chats_that_do_not_read_take_nothing_kept_by_a_key_with_the_same_own_key()
    {
        final Rows rows = rows();
        markImport(BEFORE);
        ImportLeftovers.atStart(context, unreadable(BEFORE));
        assertEquals("every row kept by a key", rows.keyed(), left(rows.keyed()));
        assertEquals(rows.own, left(rows.own));
        assertEquals("those of messages go all the same", Collections.emptyList(), left(rows.messages));
        assertTrue("it does not run again", prefs.getBoolean(ImportHold.SWEPT, false));

        final Rows other = rows();
        markImport(BEFORE);
        ImportLeftovers.atStart(context, unreadable(OTHER));
        assertEquals(Collections.emptyList(), left(other.everyFamily()));
    }

    /** A read of the rows that fails takes none of them, and the rule does not run again for that import. */
    @Test
    public void a_read_of_the_rows_that_fails_takes_none_of_them()
    {
        final Rows rows = rows();
        markImport(BEFORE);
        db.globalsReadsFail = true;
        ImportLeftovers.atStart(context, chats(OTHER));
        db.globalsReadsFail = false;
        assertEquals(rows.everyFamily(), left(rows.everyFamily()));
        assertEquals(Arrays.asList(records()), left(records()));
        assertTrue(prefs.getBoolean(ImportHold.SWEPT, false));
    }

    /** Without the mark of an import nothing goes; after the rule ran once for an import, nothing goes again. */
    @Test
    public void the_rule_runs_once_for_an_import_and_never_without_one()
    {
        final Rows rows = rows();
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals("no import", rows.everyFamily(), left(rows.everyFamily()));
        assertFalse(prefs.contains(ImportHold.SWEPT));

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals(Collections.emptyList(), left(rows.everyFamily()));
        final Rows later = rows();
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals("once", later.everyFamily(), left(later.everyFamily()));
    }

    /**
     * The families by their writers: each start of keys is made of a literal of the class that writes them, and the
     * rule knows exactly these families and these records; the blocks are not among the records.
     */
    @Test
    public void the_rule_knows_the_families_of_rows_and_the_records_by_their_writers()
    {
        final Map<String, ImportLeftovers.Kind> expected = new LinkedHashMap<>();
        for (final Object[] family : FAMILIES)
        {
            expected.put((String) family[0], (ImportLeftovers.Kind) family[1]);
            final String writer = read(JAVA + family[2] + ".java");
            assertTrue(family[0] + " in " + family[2], writer.contains("\"" + family[3] + "\""));
        }
        final Map<String, ImportLeftovers.Kind> known = new LinkedHashMap<>();
        for (final ImportLeftovers.Family family : ImportLeftovers.FAMILIES)
        {
            assertNull("one family for " + family.prefix, known.put(family.prefix, family.kind));
        }
        assertEquals(expected, known);

        final List<String> records = new ArrayList<>();
        for (final String[] record : RECORDS)
        {
            records.add(record[0]);
            final String writer = read(JAVA + record[1] + ".java");
            assertTrue(record[0] + " in " + record[1], writer.contains("\"" + record[0] + "\""));
        }
        assertEquals(new TreeSet<>(records), new TreeSet<>(ImportLeftovers.OTHER_KEY_ROWS));
        assertFalse("a block protects the person", ImportLeftovers.OTHER_KEY_ROWS.contains(AirBlockList.OPTS_KEY));
    }

    // ---- outside g_opts ----

    /**
     * The stars of the chats the save does not have go with the same key, and the list of chats takes their pins; with
     * another key the stars and the pins go. Whether Saved is unpinned is the person's choice, and it stays.
     */
    @Test
    public void the_stars_of_chats_not_brought_go_and_another_own_key_takes_the_stars_and_the_pins()
    {
        final SharedPreferences pins = ChatPins.prefs(context);
        final Set<String> stars = new HashSet<>(Arrays.asList(ChatFavoritesHelper.friendKey(PERSON),
                                                              ChatFavoritesHelper.friendKey(GONE),
                                                              ChatFavoritesHelper.groupKey(GROUP),
                                                              ChatFavoritesHelper.groupKey(GONE_GROUP),
                                                              ChatFavoritesHelper.conferenceKey(CONFERENCE)));
        pins.edit().putStringSet(ChatFavoritesHelper.PREFS_KEY, stars)
            .putString(ChatPins.PINNED, ChatFavoritesHelper.friendKey(PERSON)).putBoolean(ChatPins.SAVED_UNPINNED, true)
            .commit();
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertEquals(new TreeSet<>(Arrays.asList(ChatFavoritesHelper.friendKey(PERSON),
                                                 ChatFavoritesHelper.groupKey(GROUP),
                                                 ChatFavoritesHelper.conferenceKey(CONFERENCE))),
                     new TreeSet<>(pins.getStringSet(ChatFavoritesHelper.PREFS_KEY, Collections.emptySet())));
        assertTrue("the list of chats takes the pins of chats not there", pins.contains(ChatPins.PINNED));
        assertTrue(pins.contains(ChatPins.SAVED_UNPINNED));

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));
        for (final String key : new String[]{ChatFavoritesHelper.PREFS_KEY, ChatPins.PINNED})
        {
            assertFalse(key, pins.contains(key));
        }
        assertTrue("the choice about Saved", pins.getBoolean(ChatPins.SAVED_UNPINNED, false));
    }

    /** What the groups show a new member: of the groups not brought with the same key, all of it with another. */
    @Test
    public void what_groups_not_brought_show_a_new_member_goes_and_another_own_key_takes_all_of_it()
    {
        final SharedPreferences history = NewMemberHistoryStore.prefs(context);
        NewMemberHistoryStore.choose(history, GROUP, true);
        NewMemberHistoryStore.choose(history, GONE_GROUP, true);
        NewMemberHistoryStore.served(history, GONE_GROUP, PERSON, 1_767_350_000_000L);
        NewMemberHistoryStore.markPreview(history, GONE_GROUP, HASH, true);
        assertEquals(4, history.getAll().keySet().stream().filter(key -> key.contains(GONE_GROUP)).count());
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        for (final String key : history.getAll().keySet())
        {
            assertFalse(key, key.contains(GONE_GROUP));
        }
        assertEquals(NewMemberHistory.SETTING_VISIBLE, NewMemberHistoryStore.own(history, GROUP));

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals(Collections.emptyMap(), history.getAll());
    }

    /** The keys of the push previews of contacts not brought go with the same key; with another, all of them. */
    @Test
    public void the_push_previews_of_contacts_not_brought_go_and_another_own_key_takes_them_all()
    {
        final byte[] k = new byte[32];
        Arrays.fill(k, (byte) 7);
        assertNotNull(PushPreviewStore.masterKey(context));
        PushPreviewStore.storePeerKey(context, PERSON, k);
        PushPreviewStore.storePeerKey(context, GONE, k);
        PushPreviewStore.allowSender(context, GONE);
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertNull(PushPreviewStore.peerKey(context, GONE));
        assertFalse(PushPreviewStore.isAllowedSender(context, GONE));
        assertArrayEquals(k, PushPreviewStore.peerKey(context, PERSON));
        assertNotNull("the master key stays", PushPreviewStore.existingMasterKey(context));

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));
        assertNull(PushPreviewStore.existingMasterKey(context));
        assertNull(PushPreviewStore.peerKey(context, PERSON));
    }

    /** The channels of chats not brought go with the same key; with another, those of every chat; the app's stay. */
    @Test
    public void the_channels_of_chats_not_brought_go_and_another_own_key_takes_every_chat_channel()
    {
        final String app = SoundChannels.id(SoundChannels.Kind.MESSAGES, SoundSet.WOOD, SoundPolicy.Variant.STILL, 7L);
        nm.createNotificationChannel(new NotificationChannel(app, app, NotificationManager.IMPORTANCE_DEFAULT));
        final String person = channel(PERSON);
        final String gone = channel(GONE);
        final String group = channel(GROUP.toUpperCase(Locale.ROOT));
        final String goneGroup = channel(GONE_GROUP);
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertEquals(new TreeSet<>(Arrays.asList(app, person, group)), channels());
        assertNull(nm.getNotificationChannel(gone));
        assertNull(nm.getNotificationChannel(goneGroup));

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(OTHER));
        assertEquals(Collections.singleton(app), channels());
    }

    /** The notifications of the main space go, those of the second stay, with the same key too. */
    @Test
    public void the_notifications_of_the_main_space_go_and_those_of_the_second_stay()
    {
        nm.notify(null, 7001, note());
        nm.notify("khandaq_wake_waiting", 1, note());
        final String second = SpaceNotifications.TAG_PREFIX + "khandaq_msg:AB";
        nm.notify(second, 20100, note());
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        final List<String> shown = new ArrayList<>();
        for (final StatusBarNotification one : nm.getActiveNotifications())
        {
            shown.add(one.getTag() + " " + one.getId());
        }
        assertEquals(Collections.singletonList(second + " 20100"), shown);
    }

    /** The copies of the files sent go, with the same key too, unless a profile is set aside. */
    @Test
    public void the_copies_of_the_files_sent_go_unless_a_profile_is_set_aside() throws IOException
    {
        final File copy = touch(new File(new File(new File(context.getExternalFilesDir(null), "outgoing"), "kqf_1"),
                                         "photo.jpg"));
        final File info = touch(new File(new File(KeptProfiles.folder(context), "profile.kept-20270101T112030Z"),
                                         KeptProfiles.INFO));
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertTrue("a profile set aside keeps its copies there", copy.isFile());

        assertTrue(info.delete());
        assertTrue(info.getParentFile().delete());
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertFalse(copy.exists());
        assertFalse(new File(context.getExternalFilesDir(null), "outgoing").exists());
    }

    /**
     * The files of the chats that no row names go, and a folder of a chat the save does not have once empty; a file a
     * row names stays, with its map of parts, however the row spells its path. The own photo is not among them.
     */
    @Test
    public void the_files_of_the_chats_no_row_names_go_and_those_a_row_names_stay()
    {
        final String dir = TRIFAGlobals.VFS_FILE_DIR;
        store.file(dir + PERSON + "/photo.jpg");
        store.file(dir + PERSON + "/avatar.png");
        store.file(dir + GROUP + "/clip.mp4");
        store.file(dir + GROUP + "/clip.mp4.rxmap");
        store.file(dir + GROUP + "/doc.pdf");
        store.file(dir + GONE + "/kept.bin");
        store.file(dir + GONE + "/old.jpg");
        store.file(dir + GONE_GROUP + "/left.png");
        store.file(dir + CONFERENCE + "/slides.pdf");
        store.file(TRIFAGlobals.VFS_OWN_AVATAR_DIR + "avatar.png");
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.filename_fullpath = "/datadir/files//" + PERSON + "/photo.jpg";
        db.insertIntoMessage(m);
        final FriendList f = new FriendList();
        f.tox_public_key_string = PERSON;
        f.avatar_pathname = dir + PERSON + "/";
        f.avatar_filename = "avatar.png";
        db.insertIntoFriendList(f);
        final GroupMessage clip = new GroupMessage();
        clip.group_identifier = GROUP;
        clip.filename_fullpath = dir + GROUP + "/clip.mp4";
        db.insertIntoGroupMessage(clip);
        final GroupMessage doc = new GroupMessage();
        doc.group_identifier = GROUP;
        doc.path_name = dir + GROUP;
        doc.file_name = "doc.pdf";
        db.insertIntoGroupMessage(doc);
        final FileDB kept = new FileDB();
        kept.path_name = dir + GONE + "/";
        kept.file_name = "kept.bin";
        db.insertIntoFileDB(kept);

        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertEquals(new TreeSet<>(Arrays.asList(dir + GONE + "/old.jpg", dir + GONE_GROUP + "/left.png",
                                                 dir + GONE_GROUP, dir + CONFERENCE + "/slides.pdf")),
                     new TreeSet<>(store.deleted));
        assertTrue("the folder of a chat the save has", store.isFolder(dir + CONFERENCE));
        assertTrue(store.has(TRIFAGlobals.VFS_OWN_AVATAR_DIR + "avatar.png"));
    }

    /** A read of a holder of files that fails takes no file. */
    @Test
    public void a_read_of_a_holder_of_files_that_fails_takes_no_file()
    {
        for (final String table : new String[]{"FriendList", "Message", "GroupMessage", "FileDB"})
        {
            store.file(TRIFAGlobals.VFS_FILE_DIR + GONE + "/old.jpg");
            db.failingTables.add(table);
            markImport(BEFORE);
            ImportLeftovers.atStart(context, chats(BEFORE));
            db.failingTables.remove(table);
            assertEquals(table, Collections.emptyList(), store.deleted);
        }
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertEquals(Arrays.asList(TRIFAGlobals.VFS_FILE_DIR + GONE + "/old.jpg", TRIFAGlobals.VFS_FILE_DIR + GONE),
                     store.deleted);
    }

    /** Chats that do not read take the files no row names, but no folder of a chat. */
    @Test
    public void chats_that_do_not_read_take_no_folder_of_a_chat()
    {
        store.file(TRIFAGlobals.VFS_FILE_DIR + GONE + "/old.jpg");
        markImport(BEFORE);
        ImportLeftovers.atStart(context, unreadable(BEFORE));
        assertEquals(Collections.singletonList(TRIFAGlobals.VFS_FILE_DIR + GONE + "/old.jpg"), store.deleted);
        assertTrue(store.isFolder(TRIFAGlobals.VFS_FILE_DIR + GONE));
    }

    /** The gate of the files of the chats: inside their folder only, never the folder itself, nothing through "..". */
    @Test
    public void the_gate_of_the_files_of_the_chats_lets_a_delete_go_inside_their_folder_only()
    {
        assertTrue(DeleteGuard.allowsInChatFiles(TRIFAGlobals.VFS_FILE_DIR + PERSON + "/photo.jpg"));
        assertTrue(DeleteGuard.allowsInChatFiles("/datadir/files//" + PERSON));
        for (final String path : new String[]{null, "", "/", "/datadir", "/datadir/files", "/datadir/files/",
                                              "/datadir/files/../myavatar/avatar.png", "/datadir/files/" + PERSON
                                                                                      + "/../../myavatar/avatar.png",
                                              "/datadir/files/" + PERSON + "/../" + GONE + "/old.jpg",
                                              "/datadir/myavatar/avatar.png", "/tempdir/files/41",
                                              "datadir/files/" + PERSON})
        {
            final int refused = ShadowLog.getLogsForTag("trifa.DeleteGuard").size();
            assertFalse(String.valueOf(path), DeleteGuard.allowsInChatFiles(path));
            assertEquals("a refusal is written to the log", refused + 1,
                         ShadowLog.getLogsForTag("trifa.DeleteGuard").size());
        }
        // Only the rule of the import asks it.
        final List<String> asking = new ArrayList<>();
        for (final Path source : sources())
        {
            if (read(source.toString()).contains("allowsInChatFiles("))
            {
                asking.add(source.getFileName().toString());
            }
        }
        Collections.sort(asking);
        assertEquals(Arrays.asList("DeleteGuard.java", "ImportLeftovers.java"), asking);
    }

    // ---- the caches ----

    /** The caches of the rows forget what they held: a draft and a stop read before the rule are not read after it. */
    @Test
    public void the_caches_of_the_rows_forget_what_the_rule_took()
    {
        HelperGeneric.set_g_opts("draft_f_" + GONE, "see you at five");
        HelperGeneric.set_g_opts("kqngcstop_" + GONE_GROUP + "|" + HASH, "1");
        ChatDraftHelper.read_all(true);
        assertEquals("see you at five", ChatDraftHelper.load_friend_draft(GONE));
        assertTrue(HelperGroup.is_ngc_incoming_stopped(GONE_GROUP, HASH));
        markImport(BEFORE);
        ImportLeftovers.atStart(context, chats(BEFORE));
        assertTrue(TextUtils.isEmpty(ChatDraftHelper.load_friend_draft(GONE)));
        assertFalse(HelperGroup.is_ngc_incoming_stopped(GONE_GROUP, HASH));

        final String rule = read(JAVA + "ImportLeftovers.java");
        for (final String forget : FORGETS)
        {
            assertTrue(forget, rule.contains(forget));
        }
    }

    // ---- the wiring ----

    /** The start runs the rule first, before it leaves groups or reads any row again, once; the second space never. */
    @Test
    public void the_start_of_toxcore_runs_the_rule_before_it_reads_any_row_again()
    {
        final String start = method(read(JAVA + "TrifaToxService.java"), "void tox_thread_start_fg()");
        final String call = "ImportLeftovers.atStart(TrifaToxService.this, ImportLeftovers.TOXCORE);";
        final int rule = start.indexOf(call);
        assertTrue(rule > start.indexOf("// ------ correct startup order ------"));
        assertEquals("once", rule, start.lastIndexOf("ImportLeftovers.atStart("));
        for (final String reads : new String[]{"HelperGroup.leave_groups_pending_at_last_stop();",
                                               "HelperGroup.load_pending_manual_group_invites();",
                                               "HelperGroup.forget_group_own_names_read();",
                                               "HelperMessageDelete.forgetGroupDeletesRead();",
                                               "OwnSentLedger.forgetRead();", "ChatDraftHelper.read_all_later();",
                                               "OnlineAsks.readLater();",
                                               "DirectTextRoute.readLater();", "WakeService.get().restart();",
                                               "load_and_add_all_friends();"})
        {
            final int at = start.indexOf(reads);
            assertTrue(reads, at > rule);
        }
        // An import goes into the main space only (ToxProfileImportHelper), whose rows these are.
        final String atStart = method(read(JAVA + "ImportLeftovers.java"), "static void atStart(@NonNull final Context "
                                                                             + "context, @NonNull final Chats chats)");
        assertTrue(atStart.contains("if (Spaces.secondLive())"));
    }

    // ---- helpers ----

    /** The rows of every family and record put in g_opts: those that stay with the same key and those that go. */
    private Rows rows()
    {
        final Rows rows = new Rows();
        for (final Object[] family : FAMILIES)
        {
            final String prefix = (String) family[0];
            switch ((ImportLeftovers.Kind) family[1])
            {
                case CONTACT:
                    rows.put(rows.present, prefix + PERSON + "|" + HASH);
                    rows.put(rows.absent, prefix + GONE);
                    break;
                case GROUP:
                    rows.put(rows.present, prefix + GROUP + "|" + HASH);
                    rows.put(rows.present, prefix + CONFERENCE.toUpperCase(Locale.ROOT));
                    rows.put(rows.absent, prefix + GONE_GROUP + ":" + PERSON);
                    break;
                case OWN:
                    rows.put(rows.own, prefix + BEFORE.substring(0, 8));
                    rows.put(rows.own, prefix + "E5E5E5E5");
                    break;
                default:
                    rows.put(rows.absent, prefix + HASH);
                    rows.put(rows.messages, prefix + "17");
                    break;
            }
        }
        // A copy of a row set aside goes and stays with its row.
        rows.put(rows.present, "draft_f_" + PERSON + "~kept-1767350000000");
        rows.put(rows.absent, "draft_f_" + GONE + "~kept-1767350000000");
        for (final String record : records())
        {
            HelperGeneric.set_g_opts(record, "[]");
        }
        for (final String staying : STAYING)
        {
            HelperGeneric.set_g_opts(staying, "1");
        }
        return rows;
    }

    private static String[] records()
    {
        return Arrays.stream(RECORDS).map(r -> r[0]).toArray(String[]::new);
    }

    /** The keys of {@code keys} still in g_opts, in their order. */
    private List<String> left(final Collection<String> keys)
    {
        final Set<String> stored = new HashSet<>();
        for (final TRIFADatabaseGlobalsNew row : db.selectFromTRIFADatabaseGlobalsNew().toList())
        {
            stored.add(row.key);
        }
        return keys.stream().filter(stored::contains).collect(Collectors.toList());
    }

    private List<String> left(final String[] keys)
    {
        return left(Arrays.asList(keys));
    }

    /** The mark of an import with the own key before it, the rule not run yet. */
    private void markImport(final String keyBefore)
    {
        prefs.edit().putBoolean(ImportHold.PREF, true).putString(ImportHold.KEY_BEFORE, keyBefore)
             .remove(ImportHold.SWEPT).commit();
    }

    /** The chats of a save with the own key {@code ownKey}: the person, the group and the conference. */
    private static ImportLeftovers.Chats chats(final String ownKey)
    {
        return chats(ownKey, PERSON, GROUP.toUpperCase(Locale.ROOT), CONFERENCE);
    }

    private static ImportLeftovers.Chats chats(final String ownKey, final String... keys)
    {
        return new ImportLeftovers.Chats()
        {
            @Override
            public String ownKey()
            {
                return ownKey;
            }

            @Override
            public Collection<String> keys()
            {
                return Arrays.asList(keys);
            }
        };
    }

    /** A save whose chats do not read. */
    private static ImportLeftovers.Chats unreadable(final String ownKey)
    {
        return new ImportLeftovers.Chats()
        {
            @Override
            public String ownKey()
            {
                return ownKey;
            }

            @Override
            public Collection<String> keys()
            {
                return null;
            }
        };
    }

    private String channel(final String chat)
    {
        final String id = SoundChannels.chatId(SoundChannels.chatPart(chat), SoundSet.WOOD, SoundPolicy.Variant.STILL,
                                               7L);
        nm.createNotificationChannel(new NotificationChannel(id, "Chat", NotificationManager.IMPORTANCE_HIGH));
        return id;
    }

    private Set<String> channels()
    {
        final Set<String> ids = new TreeSet<>();
        for (final NotificationChannel one : nm.getNotificationChannels())
        {
            ids.add(one.getId());
        }
        return ids;
    }

    private Notification note()
    {
        return new Notification.Builder(context, "khandaq_chat_x").setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle("Night Shift").setContentText("See you at five").build();
    }

    private static File touch(final File file) throws IOException
    {
        final File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs())
        {
            throw new IOException("not made: " + parent);
        }
        Files.write(file.toPath(), "left by the profile".getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** The rows put, by what the rule of the same key does with them. */
    private static final class Rows
    {
        /** Rows of the chats the save has. */
        final List<String> present = new ArrayList<>();
        /** The marks of Khandaq Community, each under the start of an own key, which stay. */
        final List<String> own = new ArrayList<>();
        final List<String> absent = new ArrayList<>();
        /** Rows of messages, which go whatever the chats. */
        final List<String> messages = new ArrayList<>();

        void put(final List<String> into, final String key)
        {
            HelperGeneric.set_g_opts(key, "1");
            into.add(key);
        }

        List<String> everyFamily()
        {
            final List<String> all = new ArrayList<>(present);
            all.addAll(absent);
            all.addAll(messages);
            return all;
        }

        /** The rows kept by the key of a chat. */
        List<String> keyed()
        {
            final Set<String> messageFamilies = new HashSet<>();
            for (final Object[] family : FAMILIES)
            {
                if (family[1] == ImportLeftovers.Kind.MESSAGE)
                {
                    messageFamilies.add((String) family[0]);
                }
            }
            final List<String> keyed = new ArrayList<>();
            for (final String key : everyFamily())
            {
                if (messageFamilies.stream().noneMatch(key::startsWith))
                {
                    keyed.add(key);
                }
            }
            return keyed;
        }
    }

    /** The encrypted store in memory: each path to whether it is a folder; the deletes in their order. */
    private static final class MemoryStore implements ImportLeftovers.Store
    {
        final TreeMap<String, Boolean> entries = new TreeMap<>();
        final List<String> deleted = new ArrayList<>();

        void file(final String path)
        {
            final String p = clean(path);
            for (int at = p.indexOf('/', 1); at > 0; at = p.indexOf('/', at + 1))
            {
                entries.put(p.substring(0, at), true);
            }
            entries.put(p, false);
        }

        boolean has(final String path)
        {
            return entries.containsKey(clean(path));
        }

        private static String clean(final String path)
        {
            final String p = path.replaceAll("/+", "/");
            return (p.length() > 1 && p.endsWith("/")) ? p.substring(0, p.length() - 1) : p;
        }

        @Override
        public String[] list(final String folder)
        {
            final String f = clean(folder);
            if (!Boolean.TRUE.equals(entries.get(f)))
            {
                return null;
            }
            final List<String> names = new ArrayList<>();
            for (final String path : entries.keySet())
            {
                if (path.startsWith(f + "/") && path.indexOf('/', f.length() + 1) < 0)
                {
                    names.add(path.substring(f.length() + 1));
                }
            }
            return names.toArray(new String[0]);
        }

        @Override
        public boolean isFolder(final String path)
        {
            return Boolean.TRUE.equals(entries.get(clean(path)));
        }

        @Override
        public boolean delete(final String path)
        {
            final String p = clean(path);
            if (!entries.containsKey(p) || (isFolder(p) && list(p).length > 0))
            {
                return false;
            }
            entries.remove(p);
            deleted.add(p);
            return true;
        }
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        assertEquals(signature + " is declared once", start, source.lastIndexOf(signature));
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static List<Path> sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final Path dir = Paths.get(root + "src/main/java");
            if (Files.isDirectory(dir))
            {
                try (Stream<Path> walk = Files.walk(dir))
                {
                    return walk.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
                }
                catch (IOException e)
                {
                    throw new AssertionError(e.getMessage());
                }
            }
        }
        throw new AssertionError("src/main/java not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(name).isAbsolute() ? new File(name) : new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
