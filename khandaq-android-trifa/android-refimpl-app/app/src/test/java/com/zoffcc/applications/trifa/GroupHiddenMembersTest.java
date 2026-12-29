package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity GRP-08 and GRP-09, docs/DESIGN-group-mentions-hidden.md): the list of the members hidden on this
 * phone, what it takes out of what is shown, the "m" of a group's push preview, and the places of the app that ask
 * them (the receive paths, the log, the row, the marks, the wakes, the previews, the member's sheet, Settings).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupHiddenMembersTest
{
    private static final String GROUP = repeat("4d", 32);
    private static final String OTHER_GROUP = repeat("5e", 32);
    private static final String MEMBER = repeat("B2", 32);
    private static final String OTHER = repeat("C3", 32);
    /** A whole ID with a correct check, as GroupContactPacketsTest has it. */
    private static final String CONTACT_ADDRESS =
            "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";

    private final String[] stored = new String[1];

    @Before
    public void store()
    {
        stored[0] = null;
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
    }

    @After
    public void back()
    {
        GroupHiddenMembers.useStoreForTest(null);
    }

    // ---- the list ----

    @Test
    public void a_member_is_hidden_in_their_group_alone_and_shown_again()
    {
        assertFalse(GroupHiddenMembers.isHidden(GROUP, MEMBER));
        assertTrue(GroupHiddenMembers.setHidden(GROUP.toUpperCase(Locale.ROOT), MEMBER.toLowerCase(Locale.ROOT), true));
        assertTrue(GroupHiddenMembers.isHidden(GROUP, MEMBER));
        assertTrue(GroupHiddenMembers.isHidden(GROUP.toUpperCase(Locale.ROOT), " " + MEMBER.toLowerCase(Locale.ROOT)));
        assertFalse(GroupHiddenMembers.isHidden(OTHER_GROUP, MEMBER));
        assertFalse(GroupHiddenMembers.isHidden(GROUP, OTHER));
        assertTrue(GroupHiddenMembers.isHiddenKey(MEMBER));
        assertEquals(Collections.singleton(MEMBER), GroupHiddenMembers.keysIn(GROUP));
        assertTrue(GroupHiddenMembers.keysIn(OTHER_GROUP).isEmpty());
        // Kept as the contract writes it, one line a member.
        assertEquals(GROUP + ":" + MEMBER, stored[0]);
        // Hiding again changes nothing; showing takes the line away, and the value with the last one.
        assertFalse(GroupHiddenMembers.setHidden(GROUP, MEMBER, true));
        assertTrue(GroupHiddenMembers.setHidden(GROUP, MEMBER, false));
        assertFalse(GroupHiddenMembers.isHidden(GROUP, MEMBER));
        assertFalse(GroupHiddenMembers.isHiddenKey(MEMBER));
        assertNull(stored[0]);
        assertFalse(GroupHiddenMembers.setHidden(GROUP, MEMBER, false));
    }

    @Test
    public void only_a_chat_id_and_a_member_key_are_taken()
    {
        assertFalse(GroupHiddenMembers.setHidden("not a group", MEMBER, true));
        assertFalse(GroupHiddenMembers.setHidden(GROUP, "abcd", true));
        assertFalse(GroupHiddenMembers.setHidden(null, MEMBER, true));
        assertFalse(GroupHiddenMembers.setHidden(GROUP, null, true));
        assertFalse(GroupHiddenMembers.isHidden(null, null));
        assertNull(stored[0]);
    }

    @Test
    public void the_stored_value_reads_back_in_order_and_skips_what_is_no_member()
    {
        final String value = GROUP + ":" + MEMBER + "\n" + "junk\n" + OTHER_GROUP.toUpperCase(Locale.ROOT) + ":"
                             + OTHER.toLowerCase(Locale.ROOT) + "\n" + GROUP + ":" + MEMBER + "\n" + GROUP + ":zz";
        final List<GroupHiddenMembers.Entry> read = GroupHiddenMembers.decode(value);
        assertEquals(2, read.size());
        assertEquals(GROUP, read.get(0).groupId);
        assertEquals(MEMBER, read.get(0).memberKey);
        assertEquals(OTHER_GROUP, read.get(1).groupId);
        assertEquals(OTHER, read.get(1).memberKey);
        assertEquals(GROUP + ":" + MEMBER + "\n" + OTHER_GROUP + ":" + OTHER, GroupHiddenMembers.encode(read));
        assertTrue(GroupHiddenMembers.decode(null).isEmpty());
        assertTrue(GroupHiddenMembers.decode("  ").isEmpty());
        // A list a profile already holds is read on the first question.
        stored[0] = value;
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String written)
            {
                stored[0] = written;
            }
        });
        assertTrue(GroupHiddenMembers.isHidden(OTHER_GROUP, OTHER));
        assertEquals(2, GroupHiddenMembers.snapshot().size());
    }

    @Test
    public void past_the_guard_the_oldest_go()
    {
        List<GroupHiddenMembers.Entry> list = Collections.emptyList();
        for (int i = 0; i <= GroupHiddenMembers.MAX_MEMBERS; i++)
        {
            list = GroupHiddenMembers.with(list, GROUP, String.format(Locale.ROOT, "%064X", i));
        }
        assertEquals(GroupHiddenMembers.MAX_MEMBERS, list.size());
        assertEquals(String.format(Locale.ROOT, "%064X", 1), list.get(0).memberKey);
        assertSame(list, GroupHiddenMembers.with(list, GROUP, String.format(Locale.ROOT, "%064X", 5)));
        assertSame(list, GroupHiddenMembers.without(list, OTHER_GROUP, String.format(Locale.ROOT, "%064X", 5)));
    }

    // ---- what is shown ----

    @Test
    public void the_log_leaves_out_the_messages_of_a_hidden_member_and_keeps_ours_and_the_groups_lines()
    {
        final GroupMessage theirs = message(1, MEMBER, 0);
        final GroupMessage another = message(2, OTHER, 0);
        final GroupMessage ours = message(3, MEMBER, 1);
        final GroupMessage line = message(4, TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, 0);
        final GroupMessage lowerCase = message(5, MEMBER.toLowerCase(Locale.ROOT), 0);
        final List<GroupMessage> all = Arrays.asList(theirs, another, ours, line, lowerCase);
        final Set<String> hidden = Collections.singleton(MEMBER);
        assertEquals(Arrays.asList(another, ours, line), GroupHiddenMembers.shown(all, hidden));
        // Nobody hidden: the same list, not a copy.
        assertSame(all, GroupHiddenMembers.shown(all, Collections.<String>emptySet()));
        assertEquals(5, all.size());
        assertTrue(GroupHiddenMembers.setHidden(GROUP, MEMBER, true));
        assertTrue(GroupHiddenMembers.hides(theirs));
        assertFalse(GroupHiddenMembers.hides(ours));
        assertFalse(GroupHiddenMembers.hides(another));
    }

    @Test
    public void a_hide_marks_read_the_unread_of_that_member_alone()
    {
        final GroupMessage theirs = message(1, MEMBER, 0);
        final GroupMessage another = message(2, OTHER, 0);
        final GroupMessage theirsLower = message(3, MEMBER.toLowerCase(Locale.ROOT), 0);
        assertEquals(Arrays.asList(theirs, theirsLower),
                     GroupHiddenMembers.readOnHide(Arrays.asList(theirs, another, theirsLower), MEMBER));
        assertTrue(GroupHiddenMembers.readOnHide(Arrays.asList(theirs, another), "junk").isEmpty());
        assertTrue(GroupHiddenMembers.readOnHide(null, MEMBER).isEmpty());
    }

    @Test
    public void their_reactions_are_not_drawn_and_the_others_stay_as_they_were()
    {
        String json = HelperMessageReaction.applyActor(null, OTHER, "👍", true);
        json = HelperMessageReaction.applyActor(json, MEMBER, "👍", true);
        json = HelperMessageReaction.applyActor(json, MEMBER.toLowerCase(Locale.ROOT), "❤️", true);
        json = HelperMessageReaction.applyActor(json, HelperMessageReaction.OWN_MARKER, "❤️", true);
        json = HelperMessageReaction.withGroupReactionTime(json, OTHER, 1765000000L);
        final String shown = GroupHiddenMembers.withoutHiddenReactions(json, Collections.singleton(MEMBER));
        assertEquals("👍", HelperMessageReaction.actorEmoji(shown, OTHER));
        assertNull(HelperMessageReaction.actorEmoji(shown, MEMBER));
        assertNull(HelperMessageReaction.actorEmoji(shown, MEMBER.toLowerCase(Locale.ROOT)));
        assertEquals("❤️", HelperMessageReaction.actorEmoji(shown, HelperMessageReaction.OWN_MARKER));
        // The times stay with the entries.
        assertEquals(1765000000L, HelperMessageReaction.groupReactionTime(shown, OTHER));
        // Nobody hidden, or nothing to read: as given.
        assertSame(json, GroupHiddenMembers.withoutHiddenReactions(json, Collections.<String>emptySet()));
        assertSame(json, GroupHiddenMembers.withoutHiddenReactions(json, Collections.singleton(repeat("D4", 32))));
        assertEquals("[not json", GroupHiddenMembers.withoutHiddenReactions("[not json", Collections.singleton(MEMBER)));
        assertNull(GroupHiddenMembers.withoutHiddenReactions(null, Collections.singleton(MEMBER)));
    }

    @Test
    public void a_hidden_member_makes_no_mark_as_a_blocked_key_makes_none()
    {
        assertFalse(ChatBadgeBook.BLOCKED_OR_HIDDEN.is(MEMBER));
        assertTrue(GroupHiddenMembers.setHidden(GROUP, MEMBER, true));
        assertTrue(ChatBadgeBook.BLOCKED_OR_HIDDEN.is(MEMBER));
        assertTrue(ChatBadgeBook.BLOCKED_OR_HIDDEN.is(MEMBER.toLowerCase(Locale.ROOT)));
        assertFalse(ChatBadgeBook.BLOCKED_OR_HIDDEN.is(OTHER));
    }

    // ---- the push preview's m ----

    @Test
    public void a_group_preview_carries_m_only_when_set_and_reads_it_back()
    {
        final PushPreviewPayload p = PushPreviewPayload.groupText("hi @a", 0xABCDL, MEMBER, "Isa", 7L)
                                                       .inGroup("Team", GROUP);
        assertFalse(new String(p.toJson(), StandardCharsets.UTF_8).contains("\"m\""));
        assertNull(PushPreviewPayload.parse(p.toJson()).mention);
        p.mention = 1;
        final String json = new String(p.toJson(), StandardCharsets.UTF_8);
        assertTrue(json, json.contains(",\"m\":1"));
        assertEquals(Integer.valueOf(1), PushPreviewPayload.parse(p.toJson()).mention);
        // Any other number says no mention; on an event of no group it is not read at all.
        final String two = json.replace(",\"m\":1", ",\"m\":2");
        assertEquals(Integer.valueOf(0), PushPreviewPayload.parse(two.getBytes(StandardCharsets.UTF_8)).mention);
        final PushPreviewPayload direct = PushPreviewPayload.text("hi", null, "Isa", 7L);
        direct.mention = 1;
        assertNull(PushPreviewPayload.parse(direct.toJson()).mention);
    }

    @Test
    public void a_push_of_a_contact_whose_member_is_hidden_is_known_by_its_presence_hash()
    {
        final String hash = PushPreviewCrypto.hex(PushPreviewCrypto.presenceHash(
                PushPreviewCryptoTest.bytes(GROUP, 32), PushPreviewCryptoTest.bytes(MEMBER, 32)));
        final Set<String> presence = Collections.singleton(hash.toUpperCase(Locale.ROOT));
        assertTrue(GroupMessageWakes.presenceNamesOneOf(GROUP, Collections.singleton(MEMBER), presence));
        assertFalse(GroupMessageWakes.presenceNamesOneOf(GROUP, Collections.singleton(OTHER), presence));
        assertFalse(GroupMessageWakes.presenceNamesOneOf(OTHER_GROUP, Collections.singleton(MEMBER), presence));
        assertFalse(GroupMessageWakes.presenceNamesOneOf(GROUP, Collections.<String>emptySet(), presence));
        assertFalse(GroupMessageWakes.presenceNamesOneOf("junk", Collections.singleton(MEMBER), presence));
    }

    @Test
    public void the_sender_lists_the_keys_of_the_mention_block()
    {
        final String text = "[KQ|m|" + MEMBER + ":isa;" + OTHER.toLowerCase(Locale.ROOT) + ":bob][KQ/m]\nhi @isa @bob";
        final List<String> keys = PushPreviewSender.mentionedKeys(text);
        assertEquals(2, keys.size());
        assertTrue(GroupAttention.senderMentions(true, keys, MEMBER));
        assertTrue(GroupAttention.senderMentions(true, keys, OTHER));
        assertFalse(GroupAttention.senderMentions(true, keys, repeat("D4", 32)));
        assertTrue(PushPreviewSender.mentionedKeys("hi @isa").isEmpty());
    }

    // ---- the contact exchange (3.3 rule 7) ----

    /**
     * An offer of a member hidden here to become a contact is not taken, as one of a blocked key; their accept of an
     * offer we made is, since the offer was ours (decision of 13.12). An offer of another member, of the member in another
     * group, and of the member shown again goes on.
     */
    @Test
    public void an_offer_of_a_hidden_member_is_not_taken_and_their_accept_of_ours_is()
    {
        final byte[] address = GroupContactPackets.fromHex(CONTACT_ADDRESS, GroupContactPackets.ADDRESS_BYTES);
        final byte[] nonce = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, (byte) 0xAB};
        final byte[] offer = GroupContactPackets.build(GroupContactPackets.PKT_OFFER, address, nonce);
        final byte[] accept = GroupContactPackets.build(GroupContactPackets.PKT_ACCEPT, address, nonce);
        assertTrue(GroupContactPackets.isContactPacket(offer, offer.length));
        assertTrue(GroupContactPackets.isContactPacket(accept, accept.length));
        assertTrue(GroupContactPackets.isOfferPacket(offer, offer.length));
        assertFalse(GroupContactPackets.isOfferPacket(accept, accept.length));
        assertTrue(GroupHiddenMembers.takesContactPacket(GROUP, MEMBER, offer, offer.length));

        assertTrue(GroupHiddenMembers.setHidden(GROUP, MEMBER, true));
        assertFalse("an offer of a hidden member was taken",
                    GroupHiddenMembers.takesContactPacket(GROUP.toUpperCase(Locale.ROOT), MEMBER.toLowerCase(Locale.ROOT),
                                                          offer, offer.length));
        assertTrue("the accept of our own offer was dropped",
                   GroupHiddenMembers.takesContactPacket(GROUP, MEMBER, accept, accept.length));
        assertTrue(GroupHiddenMembers.takesContactPacket(GROUP, OTHER, offer, offer.length));
        assertTrue(GroupHiddenMembers.takesContactPacket(OTHER_GROUP, MEMBER, offer, offer.length));

        assertTrue(GroupHiddenMembers.setHidden(GROUP, MEMBER, false));
        assertTrue("an offer of a member shown again was dropped",
                   GroupHiddenMembers.takesContactPacket(GROUP, MEMBER, offer, offer.length));
    }

    // ---- where the app asks them ----

    @Test
    public void the_receive_paths_keep_a_hidden_members_messages_quiet_and_out_of_the_log() throws IOException
    {
        final String group = read("HelperGroup.java");
        final String insert = between(group, "static long insert_into_group_message_db(", "public static void add_single");
        assertTrue(insert.contains("final boolean hidden_author = GroupHiddenMembers.hides(m);"));
        assertTrue(insert.contains("m.is_new = false;"));
        assertTrue(insert.contains("(row_id != -1) && !hidden_author &&"));
        final String live = between(group, "static void android_tox_callback_group_message_cb_method_wrapper(",
                                    "private static void confirm_live_copy_of_kept_text(");
        assertTrue(live.contains("if (GroupHiddenMembers.isHidden(group_id, peer_pubkey))"));
        assertTrue(live.contains("else if (do_badge_update && GroupAttention.switchQuietsNow("));
        final String sync = between(group, "static boolean group_message_add_from_sync(final String group_identifier,",
                                    "/** A row history sync brought");
        assertTrue(sync.contains("if (GroupHiddenMembers.isHidden(group_identifier, peer_pubkey))"));
        assertTrue(sync.contains("GroupAttention.switchQuietsNow(GroupAttention.Kind.TEXT,"));
        final String files = between(group, "private static boolean should_notify_incoming_group_file(",
                                     "static void update_incoming_group_file_metadata(");
        assertTrue(files.contains("GroupHiddenMembers.isHidden(groupId, peerPubkey)"));
        assertTrue(files.contains("GroupAttention.switchQuietsNow(GroupAttention.Kind.FILE, false)"));
        assertTrue(group.contains("if (GroupHiddenMembers.isHidden(groupId, author))"));
        assertTrue(group.contains("m.filesize, peer_pubkey))"));
        assertTrue(squeezed(group).contains("(file_byte_buf == null) ? 0L : file_byte_buf.length, "
                                            + "original_sender_peerpubkey);"));
        assertTrue(squeezed(read("NgcGroupFileTransfer.java")).contains(
                "ngc_incoming_download_allowed(groupId, msgIdHex, displayFilename, totalSize, beginFromPubkey)"));
        assertTrue(read("HelperMessageReaction.java").contains("if (GroupHiddenMembers.isHidden(groupIdentifier, "
                                                               + "senderPubkey))"));
        // The contact exchange asks the rule of 3.3 rule 7 (takesContactPacket), never the list alone, which would drop
        // the member's accept of our own offer too.
        final String exchange = between(squeezed(read("MainActivity.java")),
                                        "if (GroupContactPackets.isContactPacket(data, length))",
                                        "GroupContactExchange.onPacket(group_number, peer_id, data, length);");
        assertTrue(exchange.contains("if (GroupHiddenMembers.takesContactPacket( HelperGroup.tox_group_by_groupnum__wrapper("
                                     + "group_number), HelperGroup.tox_group_peer_get_public_key__wrapper(group_number, "
                                     + "peer_id), data, length))"));
        assertFalse(exchange.contains("GroupHiddenMembers.isHidden("));
        final String calls = read("GroupMessageListActivity.java");
        assertEquals(2, count(calls, "if (GroupHiddenMembers.isHidden(group_id, tox_group_peer_get_public_key__wrapper("
                                     + "group_number, peer_id)))"));
    }

    @Test
    public void the_log_the_row_the_search_and_the_reactions_show_what_the_filter_leaves() throws IOException
    {
        assertTrue(read("GroupMessageListFragment.java").contains(
                "return GroupHiddenMembers.shown(load_group_messages_stored(), GroupHiddenMembers.keysIn(current_group_id));"));
        // KHANDAQ (inbox #256): the first read, its read on past a run of members hidden here, and the newest
        // ChatListMediaLine.LOOK for the line of an album.
        assertEquals(3, count(read("ChatListUiHelper.java"),
                              "GroupHiddenMembers.shown(orma.selectFromGroupMessage()."));
        assertTrue(read("AirRepository.java").contains("|| GroupHiddenMembers.hides(message))"));
        for (final String holder : new String[]{"GroupMessageListHolder_text_incoming_not_read.java",
                                                "GroupMessageListHolder_text_outgoing_read.java",
                                                "GroupMessageListHolder_file_incoming_state_cancel.java",
                                                "GroupMessageListHolder_file_outgoing_state_cancel.java"})
        {
            final String source = read(holder);
            assertTrue(holder, source.contains("bind_reactions_row(itemView, GroupHiddenMembers.shownReactions(m_react),"));
            assertFalse(holder, source.contains("bind_reactions_row(itemView, m_react.reactions,"));
        }
        assertTrue(read("ChatBadgeBook.java").contains("static Blocked blocked = BLOCKED_OR_HIDDEN;"));
    }

    @Test
    public void the_wakes_the_previews_the_sheet_and_settings_ask_them() throws IOException
    {
        assertTrue(read("PushPreviewPeers.java").contains(
                "GroupMessageWakes.addHiddenMembers(mutedMembers, GroupHiddenMembers.snapshot());"));
        final String receiver = read("PushPreviewReceiver.java");
        assertTrue(receiver.contains("!GroupAttention.previewAlerts(p.kind, p.mention,"));
        assertTrue(receiver.indexOf("return Outcome.CHAT_OPEN;") < receiver.indexOf("return Outcome.NOT_A_MENTION;"));
        assertTrue(receiver.contains("GroupMessageWakes.presenceNamesOneOf(p.groupId, "
                                     + "GroupHiddenMembers.keysIn(p.groupId),"));
        final String sender = read("PushPreviewSender.java");
        assertTrue(sender.contains("payload.mention = GroupAttention.senderMentions(mentioned != null, mentioned, "
                                   + "wake.getValue())"));
        assertEquals(2, count(sender, ", mentionedKeys(text));"));
        assertTrue(sender.contains(
                "wakeGroupMembers(g.group_identifier, ownPeerKey, payload, payload.eventKey, null,"));
        final String actions = read("GroupMemberActions.java");
        // KHANDAQ (X-3): the menu reads it with the rest of the member's facts (AirGroupMemberChoices.Member).
        assertTrue(actions.contains("member.hidden = GroupHiddenMembers.isHidden(group_id, peer_pubkey);"));
        assertTrue(actions.contains("GroupHiddenMembers.afterChange(group_id, peer_pubkey, hidden);"));
        final String settings = read("SettingsTabFragment.java");
        assertTrue(settings.contains("GroupAttention.PREF_MENTIONS_ONLY,"));
        assertTrue(settings.contains("new Intent(context, AirHiddenMembersActivity.class)"));
        assertTrue(read("NotificationPreference.java").contains("|| GroupAttention.PREF_MENTIONS_ONLY.equals(key)"));
    }

    // ---- helpers ----

    private static GroupMessage message(final long id, final String author, final int direction)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.direction = direction;
        m.is_new = true;
        return m;
    }

    private static String between(final String source, final String start, final String end)
    {
        final int from = source.indexOf(start);
        assertTrue(start, from >= 0);
        final int to = source.indexOf(end, from);
        assertTrue(end, to > from);
        return source.substring(from, to);
    }

    /** The source with every run of white space one space, so that a check does not hang on how a line breaks. */
    private static String squeezed(final String source)
    {
        return source.replaceAll("\\s+", " ");
    }

    private static int count(final String source, final String part)
    {
        int n = 0;
        for (int at = source.indexOf(part); at >= 0; at = source.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new IOException("not found: " + name);
    }

    private static String repeat(final String part, final int times)
    {
        return String.join("", Collections.nCopies(times, part));
    }
}
