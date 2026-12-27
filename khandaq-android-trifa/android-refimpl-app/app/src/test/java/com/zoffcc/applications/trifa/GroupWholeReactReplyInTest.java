package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ClipboardManager;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.GroupWholeDeleteInTest.ourWhole;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.assertWhole;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.id;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.idOf;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.packet;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.read;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.rowsOfGroup;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.text;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.texts;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): a reaction (0x43), a reply and a forward of a whole name
 * its first part, and a forward and a copy take its whole words; a reaction or a reply that names another part, as a
 * client before this version may send one, stands on the whole. A reaction of a member as toxcore hands it over
 * (HelperMessageReaction.handleIncomingGroupReaction) that names a later part stands on the first, and those that came
 * on its later parts before it was one go there as it is made (GroupWholeBook.theirs), the newest of each member by
 * its time, ours where the first holds none, with the mark in the chat list of a new one to a message of ours; the
 * same reaction as on the first moves nobody and was given when first given there (MSG-46); ours on a whole names its
 * first part. Reply on a whole chosen (HelperReply.replyToSelectedGroupMessage) quotes its whole
 * words; a reply of a client before this version that names a later part goes to the whole, as the log looks for it
 * (GroupMessagelistAdapter.findPositionForReply, ReplyTargetMatcher). Forward (FavoritesChatHelper.forwardText) and
 * Copy of the rows chosen (HelperConference.copy_selected_group_messages) take the whole's words, by any of its parts,
 * and so does Copy Text of the menu, which takes the row the log shows. On a real SQLite file with the tables of a
 * profile, through the live path of the wholes (GroupWholeReceive), toxcore being GroupPrivateMessageEditTest.Tox; no
 * key of the members here is known, so their maps are taken unchecked (7.3). No reaction of ours here goes to a
 * message of a member: an added one wakes its author 3 s later on a thread of its own
 * (PushPreviewSender.wakeForGroupReaction), which outlives the test and reads the database of the next. The helpers of
 * the rows are GroupWholeEditInTest's, a whole of ours GroupWholeDeleteInTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, application = Application.class, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class GroupWholeReactReplyInTest
{
    private static final long GROUP_NUMBER = 50L;
    /** Three members, toxcore's peers and their keys in capitals as toxcore gives them. */
    private static final long B = 3L;
    private static final long C = 4L;
    private static final long D = 5L;
    private static final String B_KEY = "BB".repeat(32);
    private static final String C_KEY = "CC".repeat(32);
    private static final String D_KEY = "DD".repeat(32);
    /** Our key in the group as the live path of the wholes is told it. */
    private static final String SELF = "5E".repeat(32);
    private static final String NAME = "Halaqa";
    /** Three reactions the rules offer, the bar's first three. */
    private static final String ONE = HelperMessageReaction.QUICK_REACTIONS[0];
    private static final String TWO = HelperMessageReaction.QUICK_REACTIONS[1];
    private static final String THREE = HelperMessageReaction.QUICK_REACTIONS[2];
    /** When the texts came, in milliseconds. */
    private static final long T0 = 1_795_870_000_000L;
    /** When the first reaction here was sent, in seconds, as a reaction carries it. */
    private static final long REACTED = 1_795_870_100L;
    /** KHANDAQ (MSG-46): now, in seconds, by the clock of the reactions where a test sets it, after each one here. */
    private static final long NOW = REACTED + 600L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupMessageListFragment savedLog;
    private GroupMessageListActivity savedScreen;
    private Handler savedHandler;
    private ClipboardManager savedClipboard;
    private List<Long> savedChosen;
    private WholeReceiveProbe probe;
    private Context context;
    /** The group as its rows say it, in small letters, as toxcore's chat id gives it. */
    private String group;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        savedLog = MainActivity.group_message_list_fragment;
        savedScreen = MainActivity.group_message_list_activity;
        savedHandler = MainActivity.main_handler_s;
        savedClipboard = MainActivity.clipboard;
        savedChosen = new ArrayList<>(MainActivity.selected_group_messages);
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        GroupWholeMap.useForTest(new GroupWholeStoredNewestFirstTest.KnownKeys(new HashMap<>()), null);
        AutoDeleteGroup.useForTest(null, null, null, null);
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        MainActivity.group_message_list_fragment = null;
        MainActivity.group_message_list_activity = null;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6e);
        GroupPrivateMessageEditTest.Tox.reset(GROUP_NUMBER, chatId);
        GroupPrivateMessageEditTest.Tox.member(B, B_KEY);
        GroupPrivateMessageEditTest.Tox.member(C, C_KEY);
        GroupPrivateMessageEditTest.Tox.member(D, D_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP_NUMBER);
        assertEquals("6e".repeat(32), group);
        probe = new WholeReceiveProbe();
        probe.now = T0;
        // The words of the app (a unit test has no resources of the app).
        context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
    }

    @After
    public void tearDown()
    {
        if (probe != null)
        {
            probe.close();
        }
        ChatReplyPreviewController.clear();
        GroupPrivateMessageEditTest.Tox.reset(-1L, new byte[32]);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(savedChosen);
        MainActivity.clipboard = savedClipboard;
        MainActivity.group_message_list_fragment = savedLog;
        MainActivity.group_message_list_activity = savedScreen;
        MainActivity.main_handler_s = savedHandler;
        AutoDeleteGroup.useForTest(null, null, null, null);
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        GroupWholeMap.useForTest(null, null);
        if (group != null)
        {
            ChatListUiHelper.invalidate_group_last_message(group);
        }
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /**
     * A reaction of a member that names a later part of a whole, as a client before this version may send one, stands
     * on the whole at its first part, the newest of each member by its time across the parts, as one that names the
     * first does; the later parts hold none, and the log shows the whole with them.
     */
    @Test
    public void a_reaction_that_names_a_later_part_stands_on_the_whole_at_its_first()
    {
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");

        reacts(C, rows[1], REACTED, ONE, true);
        assertEquals("C's reaction naming part 2 stands on the whole", ONE, emojiOf(rows[0], C_KEY));
        // A newer one of C naming part 3 is C's reaction to the whole now; one sent before it, naming part 2 again,
        // changes nothing.
        reacts(C, rows[2], REACTED + 2L, TWO, true);
        reacts(C, rows[1], REACTED + 1L, THREE, true);
        assertEquals("C's newest", TWO, emojiOf(rows[0], C_KEY));
        // One that names the first part, as this version sends one, stands there as before.
        reacts(D, rows[0], REACTED + 3L, ONE, true);
        assertEquals("D's naming the first part", ONE, emojiOf(rows[0], D_KEY));

        assertNull("part 2 holds no reaction", read(rows[1]).reactions);
        assertNull("part 3 holds no reaction", read(rows[2]).reactions);
        final List<GroupMessage> shown = GroupWholeShown.shown(rowsOfGroup(group));
        assertEquals(Collections.singletonList("abcdef"), texts(shown));
        assertEquals(TWO, HelperMessageReaction.actorEmoji(shown.get(0).reactions, C_KEY));
        assertEquals(ONE, HelperMessageReaction.actorEmoji(shown.get(0).reactions, D_KEY));
    }

    /**
     * The reactions that came on the parts of a whole before it was one, each on the part it named, stand on it as it
     * is made: of each member the newest by its time, wherever it was, the time kept with it, so that a copy of an
     * older one changes nothing; ours where the first holds none. The later parts keep none.
     */
    @Test
    public void the_reactions_that_came_on_its_parts_before_it_was_one_stand_on_it_the_newest_of_each()
    {
        map(B_KEY, "gh", "ij", "kl");
        final long first = came(B_KEY, "gh");
        final long second = came(B_KEY, "ij");
        assertWhole(second, 0L, 0);
        // C on part 1, then newer on part 2; D on part 2, then newer on part 1; ours on part 2, as it was shown, as
        // the bar keeps it (toggledOwn), not sent (see the class).
        reacts(C, first, REACTED, ONE, true);
        reacts(C, second, REACTED + 1L, TWO, true);
        reacts(D, second, REACTED + 2L, ONE, true);
        reacts(D, first, REACTED + 3L, THREE, true);
        TrifaToxService.orma.updateGroupMessage().idEq(second)
                            .reactions(HelperMessageReaction.toggledOwn(read(second).reactions, THREE)).execute();
        assertEquals(TWO, emojiOf(second, C_KEY));
        assertEquals(THREE, emojiOf(second, HelperMessageReaction.OWN_MARKER));

        final long third = came(B_KEY, "kl");
        assertWhole(third, first, 3);

        assertEquals("C's newest, on part 2", TWO, emojiOf(first, C_KEY));
        assertEquals("D's newest, on part 1", THREE, emojiOf(first, D_KEY));
        assertEquals("ours, on part 2", THREE, emojiOf(first, HelperMessageReaction.OWN_MARKER));
        assertNull("part 2 keeps none", read(second).reactions);
        // C's time went with it: a copy of C's older one, naming the first part, changes nothing.
        reacts(C, first, REACTED, ONE, true);
        assertEquals(TWO, emojiOf(first, C_KEY));
        final List<GroupMessage> shown = GroupWholeShown.shown(rowsOfGroup(group));
        assertEquals(Collections.singletonList("ghijkl"), texts(shown));
        assertEquals(TWO, HelperMessageReaction.actorEmoji(shown.get(0).reactions, C_KEY));
    }

    /**
     * KHANDAQ (MSG-46, design/DESIGN.md "Who reacted"): the reaction a member holds on the first part, theirs on a
     * later part too, is no new one as the whole is made: they keep their place under its emoji, and its chip its
     * place, given when they first gave it; the time of their newest packet goes with it, so that one sent between
     * the two changes nothing.
     */
    @Test
    public void a_newer_one_of_the_same_reaction_on_a_later_part_moves_nobody_and_keeps_when_it_was_given()
    {
        HelperMessageReaction.clockForTests = () -> NOW;
        try
        {
            map(B_KEY, "mn", "op", "qr");
            final long first = came(B_KEY, "mn");
            final long second = came(B_KEY, "op");
            // On part 1 C alone under ONE, then D and B under TWO; on part 2 C and D again with the same, later.
            reacts(C, first, REACTED, ONE, true);
            reacts(D, first, REACTED + 1L, TWO, true);
            reacts(B, first, REACTED + 2L, TWO, true);
            reacts(C, second, REACTED + 3L, ONE, true);
            reacts(D, second, REACTED + 4L, TWO, true);
            final List<String> before = whoReacted(first);
            assertEquals(Arrays.asList(who(C_KEY, ONE, REACTED), who(D_KEY, TWO, REACTED + 1L),
                                       who(B_KEY, TWO, REACTED + 2L)), before);

            assertWhole(came(B_KEY, "qr"), first, 3);

            assertEquals("nobody moves, each given when first given", before, whoReacted(first));
            // C's newest went with it: C's TWO sent between C's two ONEs, naming the first part, changes nothing.
            reacts(C, first, REACTED + 2L, TWO, true);
            assertEquals(before, whoReacted(first));
            assertNull("part 2 keeps none", read(second).reactions);
        }
        finally
        {
            HelperMessageReaction.clockForTests = null;
        }
    }

    /**
     * KHANDAQ (MSG-46): the same reaction given to a later part before the first: the whole has it given then, the
     * time of the newest packet staying; so with ours, and with one kept before the time each was given was kept,
     * which counts as given when its packet was sent, as Who reacted shows it.
     */
    @Test
    public void an_older_one_of_the_same_reaction_on_a_later_part_gives_the_whole_its_earlier_time_ours_too()
    {
        HelperMessageReaction.clockForTests = () -> NOW;
        try
        {
            map(B_KEY, "st", "uv", "wx");
            final long first = came(B_KEY, "st");
            final long second = came(B_KEY, "uv");
            reacts(C, second, REACTED, ONE, true);
            reacts(C, first, REACTED + 2L, ONE, true);
            // D's TWO on part 1 as a build before the time each was given kept it: the time of its packet alone.
            write(first, HelperMessageReaction.withGroupReactionTime(
                    HelperMessageReaction.applyActor(read(first).reactions, D_KEY, TWO, true), D_KEY, REACTED + 1L));
            reacts(D, second, REACTED + 3L, TWO, true);
            // Ours, THREE on both, picked on part 2 first.
            write(second, ours(read(second).reactions, THREE, REACTED + 4L));
            write(first, ours(read(first).reactions, THREE, REACTED + 5L));
            final String own = HelperMessageReaction.OWN_MARKER;
            assertEquals(Arrays.asList(who(own, THREE, REACTED + 5L), who(C_KEY, ONE, REACTED + 2L),
                                       who(D_KEY, TWO, REACTED + 1L)), whoReacted(first));

            assertWhole(came(B_KEY, "wx"), first, 3);

            assertEquals("each given when first given", Arrays.asList(
                    who(own, THREE, REACTED + 4L), who(C_KEY, ONE, REACTED), who(D_KEY, TWO, REACTED + 1L)),
                         whoReacted(first));
            // D's newest went with it: D's ONE sent before it, naming the first part, changes nothing.
            reacts(D, first, REACTED + 2L, ONE, true);
            assertEquals(TWO, emojiOf(first, D_KEY));
        }
        finally
        {
            HelperMessageReaction.clockForTests = null;
        }
    }

    /**
     * A whole of ours that came back as the history brings one, under our key in the group: the marks in the chat list
     * of the new reactions to its later parts go to its first, as it is made, where the reaction of their member
     * stands; one older than the member's reaction to the first goes.
     */
    @Test
    public void the_mark_of_a_new_reaction_to_a_later_part_of_a_whole_of_ours_goes_to_its_first()
    {
        final String ourKey = MainActivity.tox_group_self_get_public_key(GROUP_NUMBER);
        assertNotNull(ourKey);
        final String chat = ChatBadgeBook.groupChat(group);
        final long[] rows = {backFromTheHistory(ourKey, "mn"), backFromTheHistory(ourKey, "op")};
        reacts(C, rows[1], ourKey, REACTED, ONE, true);
        reacts(D, rows[1], ourKey, REACTED + 4L, THREE, true);
        reacts(D, rows[0], ourKey, REACTED + 5L, TWO, true);
        assertEquals(new TreeSet<>(Arrays.asList(mark(rows[1], C_KEY, ONE), mark(rows[1], D_KEY, THREE),
                                                 mark(rows[0], D_KEY, TWO))), reactionMarks(chat));

        assertTrue(WholeReceiveProbe.theirs(group, ourKey, rows, "mnop", packet("mn", "op")));

        assertEquals("C's on its first, D's newest", new TreeSet<>(Arrays.asList(mark(rows[0], C_KEY, ONE),
                                                                                  mark(rows[0], D_KEY, TWO))),
                     reactionMarks(chat));
        assertEquals(ONE, emojiOf(rows[0], C_KEY));
        assertEquals(TWO, emojiOf(rows[0], D_KEY));
        final ChatBadges.Summary summary = ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + group);
        assertEquals(2, summary.reactions);
        assertEquals(ChatBadgeBook.entryOf(rows[0]), summary.reactionTarget);
    }

    /** Our reaction on a whole of ours, from the bar over the message held down, names its first part. */
    @Test
    public void our_reaction_to_a_whole_names_its_first_part()
    {
        final long[] rows = ourWhole(group, probe.now, 0x0A000001L, "qr", "st");
        final int before = GroupPrivateMessageEditTest.Tox.sent().size();

        HelperMessageReaction.toggleOwnReaction(true, rows[0], ONE);
        reactionsDone();

        assertEquals(ONE, emojiOf(rows[0], HelperMessageReaction.OWN_MARKER));
        assertNull(read(rows[1]).reactions);
        assertEquals(Collections.singletonList("0a000001 " + SELF), reactionsSent(before));
    }

    /** Reply on a whole chosen names its first part and quotes the whole's words. */
    @Test
    public void reply_on_a_whole_chosen_names_its_first_part_and_quotes_its_whole_words()
    {
        final long[] rows = whole(B_KEY, "uv", "wx", "yz");
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(rows[0]);

        HelperReply.replyToSelectedGroupMessage(context);

        final MessageReplyHelper.ReplyMeta reply = ChatReplyPreviewController.peekPending();
        assertNotNull("a reply is begun", reply);
        assertEquals("it names the first part", rows[0], reply.localMessageId);
        assertEquals("it quotes the whole's words", "uvwxyz", reply.previewText);
        assertEquals(MessageReplyHelper.pubkeyTail(B_KEY), reply.senderPubkeyTail);
    }

    /**
     * A reply of a client before this version that names a later part of a whole, by its time, its author and that
     * part's words, goes to the whole where the log shows it, as the log looks for the message of a reply.
     */
    @Test
    public void a_reply_of_a_client_before_this_version_naming_a_later_part_goes_to_the_whole()
    {
        probe.now = T0 - 3_000L;
        came(B_KEY, "salam");
        probe.now = T0;
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        probe.now = T0 + 1_000L;
        came(C_KEY, "wa alaykum");
        final List<GroupMessage> log = GroupWholeShown.shown(rowsOfGroup(group));
        assertEquals(Arrays.asList("salam", "abcdef", "wa alaykum"), texts(log));
        final List<ReplyTargetMatcher.Row> looked = new ArrayList<>();
        for (final GroupMessage m : log)
        {
            looked.add(ReplyTargetMatcher.groupRow(m, () -> null));
        }
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        // Its row id on the replier's phone names nothing here.
        meta.localMessageId = 0x7777L;
        meta.sortTimestampMs = read(rows[1]).sent_timestamp;
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(B_KEY);
        meta.previewText = "cd";

        assertEquals("the whole", 1, ReplyTargetMatcher.find(looked, meta));
    }

    /** A forward of a whole takes the whole's words, to people and into Saved Messages, by any of its parts. */
    @Test
    public void a_forward_of_a_whole_takes_its_whole_words_by_any_of_its_parts()
    {
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        for (int k = 0; k < rows.length; k++)
        {
            final FavoritesChatHelper.ForwardText forward = FavoritesChatHelper.forwardText(context, rows[k], false);
            assertEquals("to people, by part " + (k + 1), "abcdef", lastLine(forward.toPeople));
            assertEquals("into Saved Messages, by part " + (k + 1), "abcdef", lastLine(forward.toSaved));
        }
    }

    /**
     * Copy of the rows chosen takes the whole's words for a whole among them, in their order; Copy Text of the menu
     * takes the row the log shows (AirMessagePopup.openGroup), the first of a whole with the whole's words.
     */
    @Test
    public void copy_of_the_rows_chosen_and_copy_text_of_the_menu_take_the_whole_words()
    {
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        probe.now = T0 + 1_000L;
        final long other = came(C_KEY, "gh");
        final ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        MainActivity.clipboard = clipboard;
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.add(other);
        MainActivity.selected_group_messages.add(rows[0]);

        HelperConference.copy_selected_group_messages(context);

        assertNotNull(clipboard.getPrimaryClip());
        assertEquals("abcdef\ngh", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        final GroupMessage shown = GroupWholeShown.shown(rowsOfGroup(group)).get(0);
        assertEquals("abcdef", GroupMessageLayoutHelper.plainTextForMessage(context, shown));
    }

    // ---- rows, reactions and marks ----

    /** The map of these parts from member at the wire's time, as toxcore hands it over. */
    private void map(final String member, final String... parts)
    {
        final byte[] packet = packet(parts);
        probe.map(group, member, SELF, packet, packet.length);
    }

    /** A whole of member as it comes: its map, then each of its texts. The rows of its parts, in their order. */
    private long[] whole(final String member, final String... parts)
    {
        map(member, parts);
        final long[] rows = new long[parts.length];
        for (int i = 0; i < parts.length; i++)
        {
            rows[i] = came(member, parts[i]);
        }
        for (int i = 0; i < rows.length; i++)
        {
            assertWhole(rows[i], rows[0], i + 1);
        }
        return rows;
    }

    /**
     * A text of member to the group that comes at the wire's time: stored as the receive path stores it, then handed
     * over as one that would notify as a message of its own. Its row.
     */
    private long came(final String member, final String words)
    {
        final long row = text(group, member, words, probe.now, "00000000");
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(idOf(row)).execute();
        probe.text(group, row, member, words, true, NAME, probe.now, id(row));
        return row;
    }

    /** A text under key, ours in the group, as the history brings one back: a row of the group, not one we sent. */
    private long backFromTheHistory(final String key, final String words)
    {
        final long row = text(group, key, words, probe.now, "00000000");
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(idOf(row)).execute();
        return row;
    }

    /** A reaction (0x43) from peer to the text at row of member B, sent at seconds, as toxcore hands it over. */
    private static void reacts(final long peer, final long row, final long seconds, final String emoji,
                               final boolean add)
    {
        reacts(peer, row, B_KEY, seconds, emoji, add);
    }

    /** A reaction (0x43) from peer to the text at row of author, sent at seconds, as toxcore hands it over. */
    private static void reacts(final long peer, final long row, final String author, final long seconds,
                               final String emoji, final boolean add)
    {
        final byte[] packet = HelperMessageReaction.buildGroupReactionPacket(HelperMessageReaction.ANCHOR_MSGV3_HASH,
                                                                             idOf(row), author, seconds, emoji, add);
        assertNotNull(packet);
        HelperMessageReaction.handleIncomingGroupReaction(GROUP_NUMBER, peer, packet, packet.length);
    }

    /** The emoji of actor on the row now, null for none. */
    private static String emojiOf(final long row, final String actor)
    {
        return HelperMessageReaction.actorEmoji(read(row).reactions, actor);
    }

    /** KHANDAQ (MSG-46): who reacted to the row as its sheet lists them at NOW, each by {@link #who}. */
    private static List<String> whoReacted(final long row)
    {
        final List<String> out = new ArrayList<>();
        for (final AirReactionWho.Person person : AirReactionWho.people(read(row).reactions, NOW, null))
        {
            out.add(who(person.key, person.emoji, person.at));
        }
        return out;
    }

    /** KHANDAQ (MSG-46): a row of Who reacted: the key, the emoji and when it was given, in seconds. */
    private static String who(final String key, final String emoji, final long at)
    {
        return key + " " + emoji + " " + at;
    }

    /** KHANDAQ (MSG-46): the reactions of the row as a build kept them. */
    private static void write(final long row, final String reactions)
    {
        TrifaToxService.orma.updateGroupMessage().idEq(row).reactions(reactions).execute();
    }

    /** KHANDAQ (MSG-46): the reactions with ours, emoji, picked at seconds, as the bar keeps it (not sent here). */
    private static String ours(final String reactions, final String emoji, final long seconds)
    {
        return HelperMessageReaction.withGroupReactionTimes(HelperMessageReaction.toggledOwn(reactions, emoji),
                                                            HelperMessageReaction.OWN_MARKER, 0, seconds);
    }

    /** What our reactions queued so far did, done: they go on a thread of their own. */
    private static void reactionsDone()
    {
        try
        {
            HelperMessageReaction.reaction_executor.submit(() -> {
            }).get(10L, TimeUnit.SECONDS);
        }
        catch (Exception e)
        {
            throw new AssertionError("the thread of the reactions: " + e, e);
        }
    }

    /** The reactions (0x43) that went to the group since before sent ones, each the id and the author it names. */
    private static List<String> reactionsSent(final int before)
    {
        final List<String> out = new ArrayList<>();
        final List<byte[]> sent = GroupPrivateMessageEditTest.Tox.sent();
        for (final byte[] p : sent.subList(before, sent.size()))
        {
            if (p.length > 79 && p[6] == 0x01 && p[7] == HelperMessageReaction.NGC_PKT_MSG_REACTION)
            {
                final StringBuilder author = new StringBuilder();
                for (int i = 41; i < 73; i++)
                {
                    author.append(String.format(Locale.ROOT, "%02X", p[i]));
                }
                out.add(String.format(Locale.ROOT, "%02x%02x%02x%02x", p[9], p[10], p[11], p[12]) + " " + author);
            }
        }
        return out;
    }

    /** A mark of a new reaction, as {@link #reactionMarks} gives it. */
    private static String mark(final long row, final String actor, final String emoji)
    {
        return ChatBadgeBook.entryOf(row) + " " + actor + " " + emoji;
    }

    /** The marks of new reactions the chat list keeps for chat, each its message, its member and its emoji. */
    private static Set<String> reactionMarks(final String chat)
    {
        final Set<String> out = new TreeSet<>();
        for (final ChatBadges.Mark mark : ChatBadgeBook.get().marks(chat))
        {
            if (mark.kind == ChatBadges.Kind.REACTION)
            {
                out.add(mark.entry + " " + mark.actor + " " + mark.emoji);
            }
        }
        return out;
    }

    /** The last line of a forward: its words, under its header. */
    private static String lastLine(final String text)
    {
        return text.substring(text.lastIndexOf('\n') + 1);
    }
}
