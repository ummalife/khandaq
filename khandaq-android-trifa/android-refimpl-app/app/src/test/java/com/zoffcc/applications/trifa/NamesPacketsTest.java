package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NAMES.md §4, §9): names inside Khandaq packets, each finding of the audit a regression test.
 *
 * <ul>
 * <li>History sync (0x02, 0x03, signed v2): the sender cuts the 25-byte name on a code point boundary and sends the
 * member's own name, never the alias a contact has on this device; the receiver reads the whole field up to its first
 * NUL (the decoder dropped the last byte of a full field); an entry keeps the name its author has here by key, the
 * packet's only for an author unknown here.</li>
 * <li>Reply headers: the quote names its author by the key tail, as this device knows them; the header's name only
 * cleaned, for an author it does not know. A reply goes out under the author's own name by key, cleaned, never the
 * alias a contact has on this device. Every case of the heads: ReplyHeadsTest.</li>
 * <li>Mentions: an entry of a received block counts only with a key of 64 hex and the handle this device derives for
 * that key; handles come from cleaned names, and a member without a name has "u" and 8 hex of its key.</li>
 * </ul>
 * Push previews: PushPreviewTextTest.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class NamesPacketsTest
{
    private static final String ISA = key("A1");
    private static final String OMAR = key("B2");
    private static final String BILAL = key("C3");
    private static final String STRANGER = key("D4");
    private static final String OWN = key("E5");
    private static final String ISA_NAME = "\u0418\u0441\u0430";
    private static final String MOM = "\u041c\u0430\u043c\u0430";
    private static final String RLO = "\u202e";
    private static final String QUOTED = "Salam";
    private static final long QUOTED_MS = 1_795_000_000_000L;
    /** "Ali " and twelve Cyrillic letters: 28 bytes; byte 25 is the first of the eleventh letter. */
    private static final String LONG_NAME = "Ali \u0414\u0430\u0433\u0435\u0441\u0442\u0430\u043d\u043e\u0432\u0438"
                                            + "\u0447";
    private static final String CODE_DIR =
            "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/";

    private InMemoryOrma db;
    private String savedToxId;
    private String savedName;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        savedToxId = TRIFAGlobals.global_my_toxid;
        savedName = TRIFAGlobals.global_my_name;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        TRIFAGlobals.global_my_name = savedName;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    // ---- history sync ----

    @Test
    public void the_sender_cuts_the_name_on_a_character() throws Exception
    {
        assertEquals(28, LONG_NAME.getBytes(StandardCharsets.UTF_8).length);
        final byte[] field = HelperGroup.history_sync_name_field(LONG_NAME);
        assertEquals(24, field.length);
        assertEquals(LONG_NAME.substring(0, 14), new String(field, StandardCharsets.UTF_8));
        // An emoji is four bytes: whole or not at all.
        final String smiles = "Ali " + repeat("\ud83d\ude00", 6);
        assertEquals("Ali " + repeat("\ud83d\ude00", 5),
                     new String(HelperGroup.history_sync_name_field(smiles), StandardCharsets.UTF_8));
        assertEquals("Isa", new String(HelperGroup.history_sync_name_field("Isa"), StandardCharsets.UTF_8));
        assertEquals(0, HelperGroup.history_sync_name_field(null).length);

        // Both builders of the history and the signed one send the name this way.
        final String group = code("HelperGroup.java");
        assertEquals(2, count(group, "fn = history_sync_name_field(peer_name);"));
        assertFalse(group.contains("Arrays.copyOfRange(peer_name.getBytes"));
        assertTrue(code("NgcSignedHistory.java").contains(
                "HelperGroup.history_sync_name_field(HelperGroup.history_sync_author_name(m))"));
    }

    @Test
    public void the_receiver_reads_the_whole_field_up_to_its_first_nul() throws Exception
    {
        final String full = ISA_NAME + " \u0414\u0430\u0433\u0435\u0441\u0442\u0430\u043d\u0438";
        assertEquals(25, full.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(full, HelperGeneric.utf8_string_from_bytes_with_padding(field(full), 25, "peer"));
        assertEquals(full, HelperGeneric.name_field_from_bytes(field(full), 25));
        // The padding is not part of the name.
        assertEquals("Ali", HelperGeneric.name_field_from_bytes(field("Ali"), 25));
        // Nor what a forged field hides after a NUL.
        assertEquals("Ali", HelperGeneric.name_field_from_bytes(field("Ali\0" + MOM), 25));
        // A field of NULs is no name.
        assertEquals("", HelperGeneric.name_field_from_bytes(field(""), 25));
        assertEquals("peer", HelperGeneric.utf8_string_from_bytes_with_padding(field(""), 25, "peer"));
        // A character an old sender cut in two: its first byte is dropped when the name is shown.
        final ByteBuffer cut = ByteBuffer.allocateDirect(25);
        cut.put(LONG_NAME.getBytes(StandardCharsets.UTF_8), 0, 25);
        final String kept = HelperGeneric.name_field_from_bytes(cut, 25);
        assertEquals(LONG_NAME.substring(0, 14), NameRules.sanitizeIncomingName(kept));

        // Both receivers (text and file) read it so.
        assertEquals(2, count(code("HelperGroup.java"), "HelperGeneric.name_field_from_bytes(name_buffer,"));
    }

    @Test
    public void a_synced_entry_keeps_the_name_its_author_has_here()
    {
        final String gid = group(91L, (byte) 0x91);
        NamesIncomingBypassTest.Tox.member(3L, ISA, ISA_NAME);
        // A member that is gone, known by its row.
        peerRow(gid, OMAR, "Omar");
        // A contact that is no member: its own name, not the alias this device gave it.
        friend(BILAL, "Bilal", MOM);

        assertEquals(ISA_NAME, HelperGroup.resolve_synced_peer_name(gid, ISA, 3L, MOM));
        assertEquals(ISA_NAME, HelperGroup.resolve_synced_peer_name(gid, ISA, -1L, MOM));
        assertEquals("Omar", HelperGroup.resolve_synced_peer_name(gid, OMAR, -1L, MOM));
        assertEquals("Bilal", HelperGroup.resolve_synced_peer_name(gid, BILAL, -1L, MOM));
        // Only an author unknown here goes under the packet's name: kept as it came, shown cleaned.
        final String forged = "Kh" + RLO + "andaq";
        assertEquals(forged, HelperGroup.resolve_synced_peer_name(gid, STRANGER, -1L, forged));
        assertEquals("Khandaq", HelperGroup.group_entry_author_name(gid, STRANGER, forged));
        assertNull(HelperGroup.resolve_synced_peer_name(gid, STRANGER, -1L, null));
    }

    @Test
    public void the_history_goes_out_under_the_members_own_name_never_a_local_alias()
    {
        final String gid = group(92L, (byte) 0x92);
        NamesIncomingBypassTest.Tox.member(3L, ISA, ISA_NAME + "\u200b");
        friend(BILAL, "Bilal", MOM);
        assertEquals("Bilal", HelperGroup.history_sync_author_name(entry(gid, BILAL, "Bilal")));
        // Nothing kept: the end of the key, as before; the alias never.
        assertEquals(HelperFriend.peer_pubkey_short_id(BILAL),
                     HelperGroup.history_sync_author_name(entry(gid, BILAL, null)));
        // A member now: its name, cleaned.
        assertEquals(ISA_NAME, HelperGroup.history_sync_author_name(entry(gid, ISA, MOM)));
    }

    // ---- reply headers ----

    @Test
    public void a_quote_in_a_chat_with_one_person_names_its_author_as_this_device_knows_them()
    {
        TRIFAGlobals.global_my_toxid = OWN + "000000000000";
        TRIFAGlobals.global_my_name = "Isa";
        friend(BILAL, "Bilal", "");
        final Message m = new Message();
        m.tox_friendpubkey = BILAL;

        assertEquals("Bilal", quoted(m, BILAL, MOM));
        // KHANDAQ (inbox #115): ours only over a message that we sent.
        assertEquals(MOM, quoted(m, OWN, MOM));
        assertFalse(quote(m, OWN).authorIsSelf);
        final Message ours = new Message();
        ours.tox_friendpubkey = BILAL;
        ours.direction = 1;
        ours.sent_timestamp = QUOTED_MS;
        ours.text = QUOTED;
        db.insertIntoMessage(ours);
        assertEquals("", quoted(m, OWN, MOM));
        // Neither of the two: the header's name, cleaned.
        assertEquals("Isa", quoted(m, STRANGER, "I" + RLO + "sa"));
        assertEquals("", quoted(m, STRANGER, "\u200b"));

        // KHANDAQ (01.12.2026, #102): whose it is, for the tone of the name.
        assertEquals(BILAL, quote(m, BILAL).authorKey);
        assertFalse(quote(m, BILAL).authorIsSelf);
        assertTrue(quote(m, OWN).authorIsSelf);
        assertNull(quote(m, STRANGER).authorKey);
        assertFalse(quote(m, STRANGER).authorIsSelf);
        // Saved Messages are ours.
        final Message saved = new Message();
        saved.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertTrue(quote(saved, FavoritesChatHelper.CHAT_ID).authorIsSelf);
    }

    @Test
    public void a_quote_in_a_group_names_its_author_by_the_key_tail()
    {
        final String gid = group(93L, (byte) 0x93);
        NamesIncomingBypassTest.Tox.member(3L, ISA, ISA_NAME);
        HelperGroup.sync_group_peers_from_tox_to_db(93L);
        peerRow(gid, OMAR, "Omar");
        final GroupMessage m = new GroupMessage();
        m.group_identifier = gid;

        assertEquals(ISA_NAME, quoted(m, ISA, MOM));
        assertEquals("Omar", quoted(m, OMAR, MOM));
        assertEquals("Khandaq", quoted(m, STRANGER, "Kh" + RLO + "andaq"));

        // KHANDAQ (01.12.2026, #102): the member whose tone the name has; nobody's for one unknown here.
        final MessageReplyHelper.ReplyMeta omar = meta(OMAR, MOM);
        HelperReply.nameQuotedAuthor(omar, m);
        assertTrue(OMAR.equalsIgnoreCase(omar.authorKey));
        assertFalse(omar.authorIsSelf);
        final MessageReplyHelper.ReplyMeta stranger = meta(STRANGER, MOM);
        HelperReply.nameQuotedAuthor(stranger, m);
        assertNull(stranger.authorKey);
    }

    @Test
    public void a_reply_goes_out_under_the_authors_own_name_never_a_local_alias()
    {
        final android.content.Context context =
                new GroupRelayedHistoryTest.AppStrings(org.robolectric.RuntimeEnvironment.getApplication());
        final String gid = group(94L, (byte) 0x94);
        NamesIncomingBypassTest.Tox.member(3L, ISA, ISA_NAME + "\u200b");
        friend(ISA, "Isa", MOM);
        friend(BILAL, "Bi" + RLO + "lal", MOM);
        friend(OMAR, "", MOM);

        // A group: the header travels to every member.
        assertEquals(ISA_NAME, groupReplyName(context, gid, ISA, MOM));
        assertEquals("Bilal", groupReplyName(context, gid, BILAL, "Bi" + RLO + "lal"));
        // KHANDAQ (inbox #115): no name: neither the end of the key nor a word of our language.
        assertEquals("", groupReplyName(context, gid, OMAR, null));

        // A chat with one person: the name they gave themselves, cleaned.
        assertEquals("Isa", directReplyName(context, ISA));
        assertEquals("Bilal", directReplyName(context, BILAL));
        assertEquals("", directReplyName(context, OMAR));
    }

    @Test
    public void the_message_menus_reply_builds_its_header_where_the_selection_bar_does() throws Exception
    {
        // The menu of a message (AirMessagePopup) replies through the selection bar's action, so its header names
        // the author as startReplyToMessage and startReplyToGroupMessage do (above).
        final String popup = code("AirMessagePopup.java");
        assertTrue(popup.contains("ToolbarActionMode.perform(activity, R.id.action_reply, end, end);"));
        final String bar = code("ToolbarActionMode.java");
        assertTrue(bar.contains("replyToSelectedDirectMessage(context);"));
        assertTrue(bar.contains("replyToSelectedGroupMessage(context);"));
        final String reply = code("HelperReply.java");
        assertTrue(reply.contains("ChatReplyPreviewController.startReplyToMessage(context, rows.get(0));"));
        assertTrue(reply.contains("ChatReplyPreviewController.startReplyToGroupMessage(context, rows.get(0));"));
    }

    // ---- mentions ----

    @Test
    public void a_mention_counts_only_with_the_handle_this_device_derives_for_its_key()
    {
        final List<HelperGroup.GroupMemberDisplay> members = Arrays.asList(
                member(ISA, ISA_NAME), member(OMAR, HelperFriend.member_fallback_label(OMAR)),
                member(BILAL, "Bilal"));
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(members);
        assertEquals(ISA_NAME, handles.get(ISA));
        assertEquals("Bilal", handles.get(BILAL));
        // A member without a name: its label makes no handle.
        assertEquals("u" + OMAR.substring(0, 8), handles.get(OMAR));

        final List<GroupMentionHelper.MentionEntry> accepted = GroupMentionHelper.acceptedMentions(Arrays.asList(
                mention(ISA, ISA_NAME),
                mention(ISA, "Bilal"),
                mention(BILAL, "Bilal"),
                mention("XYZ", "Bilal"),
                mention(BILAL.substring(2), "Bilal"),
                mention(STRANGER, "Stranger"),
                mention(OMAR, "Member_B"),
                mention(OMAR, "u" + OMAR.substring(0, 8)),
                mention(BILAL, "<b>Bilal"),
                mention(BILAL, "Bil al")), handles);
        final List<String> got = new ArrayList<>();
        for (final GroupMentionHelper.MentionEntry e : accepted)
        {
            got.add(e.pubkey.substring(0, 2) + ":" + e.handle);
        }
        assertEquals(Arrays.asList("A1:" + ISA_NAME, "C3:Bilal", "B2:u" + OMAR.substring(0, 8)), got);

        // In a group: a block that gives this key another member's handle names nobody.
        final String gid = group(94L, (byte) 0x94);
        NamesIncomingBypassTest.Tox.member(3L, ISA, ISA_NAME);
        NamesIncomingBypassTest.Tox.member(4L, BILAL, "Bilal");
        assertFalse(GroupMentionHelper.blockNamesKey(GroupMentionHelper.parse(
                "[KQ|m|" + ISA + ":Bilal][KQ/m]\n@Bilal hi"), gid, ISA));
        assertTrue(GroupMentionHelper.blockNamesKey(GroupMentionHelper.parse(
                "[KQ|m|" + ISA + ":" + ISA_NAME + "][KQ/m]\n@" + ISA_NAME + " hi"), gid, ISA));
    }

    // ---- helpers ----

    private static String group(final long number, final byte fill)
    {
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, fill);
        NamesIncomingBypassTest.Tox.reset(number, chatId);
        return HelperGroup.tox_group_by_groupnum__wrapper(number);
    }

    private void peerRow(final String gid, final String key, final String name)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = gid;
        row.tox_group_peer_pubkey = key;
        row.peer_name = name;
        row.last_update_timestamp = System.currentTimeMillis();
        row.first_join_timestamp = System.currentTimeMillis();
        db.insertIntoGroupPeerDB(row);
    }

    private void friend(final String key, final String name, final String alias)
    {
        final FriendList f = new FriendList();
        f.tox_public_key_string = key;
        f.name = name;
        f.alias_name = alias;
        db.insertIntoFriendList(f);
    }

    private static GroupMessage entry(final String gid, final String key, final String kept)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = key;
        m.tox_group_peername = kept;
        return m;
    }

    private static String groupReplyName(final android.content.Context context, final String gid, final String key,
                                         final String kept)
    {
        final GroupMessage m = entry(gid, key, kept);
        m.direction = 0;
        m.text = "Salam";
        ChatReplyPreviewController.startReplyToGroupMessage(context, m);
        return ChatReplyPreviewController.peekPending().senderName;
    }

    private static String directReplyName(final android.content.Context context, final String key)
    {
        final Message m = new Message();
        m.tox_friendpubkey = key;
        m.direction = 0;
        m.text = "Salam";
        ChatReplyPreviewController.startReplyToMessage(context, m);
        return ChatReplyPreviewController.peekPending().senderName;
    }

    private static String quoted(final Message m, final String author, final String headerName)
    {
        final MessageReplyHelper.ReplyMeta meta = meta(author, headerName);
        HelperReply.nameQuotedAuthor(meta, m);
        return meta.shownName;
    }

    private static MessageReplyHelper.ReplyMeta quote(final Message m, final String author)
    {
        final MessageReplyHelper.ReplyMeta meta = meta(author, MOM);
        HelperReply.nameQuotedAuthor(meta, m);
        return meta;
    }

    private static String quoted(final GroupMessage m, final String author, final String headerName)
    {
        final MessageReplyHelper.ReplyMeta meta = meta(author, headerName);
        HelperReply.nameQuotedAuthor(meta, m);
        return meta.shownName;
    }

    private static MessageReplyHelper.ReplyMeta meta(final String author, final String headerName)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(author);
        meta.senderName = headerName;
        meta.sortTimestampMs = QUOTED_MS;
        meta.previewText = QUOTED;
        return meta;
    }

    private static HelperGroup.GroupMemberDisplay member(final String key, final String name)
    {
        final HelperGroup.GroupMemberDisplay m = new HelperGroup.GroupMemberDisplay();
        m.pubkey = key;
        m.name = name;
        return m;
    }

    private static GroupMentionHelper.MentionEntry mention(final String key, final String handle)
    {
        final GroupMentionHelper.MentionEntry e = new GroupMentionHelper.MentionEntry();
        e.pubkey = key;
        e.handle = handle;
        return e;
    }

    private static ByteBuffer field(final String content)
    {
        final ByteBuffer buf = ByteBuffer.allocateDirect(25);
        buf.put(content.getBytes(StandardCharsets.UTF_8));
        buf.rewind();
        return buf;
    }

    private static String code(final String file) throws Exception
    {
        return new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(CODE_DIR + file).toPath()),
                          StandardCharsets.UTF_8);
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String repeat(final String s, final int times)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            sb.append(s);
        }
        return sb.toString();
    }

    private static String key(final String twoHex)
    {
        return repeat(twoHex, 32);
    }
}
