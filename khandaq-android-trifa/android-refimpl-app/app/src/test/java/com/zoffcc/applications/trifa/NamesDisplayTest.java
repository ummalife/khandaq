package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NAMES.md §5.5, §6, §8): the findings of the audit on Android, each a regression test.
 *
 * <ul>
 * <li>§5.5: two members with the same name both stay (rows and list) and are told apart by key; neither the sync
 * of the peers nor a join drops a member for a name another key took.</li>
 * <li>§6.2: a name in a sentence is isolated (FSI .. PDI), so an RTL or RLO name keeps the text after it in order.</li>
 * <li>§6.1: what Html.fromHtml coloured is a span now.</li>
 * <li>§8: a file's name, a group's name, its topic and an invitation's group name are shown display-safe; the type
 * of a file is that of the name shown; the name kept on disk is the display-safe one.</li>
 * <li>X-5: a name that cleans to nothing shows the key's label, and no initial is taken from the label.</li>
 * <li>§7: our own name (the profile's in the chat list's header and the profile bar, ours in a group's settings) is
 * shown through the same display path, cleaned; its editors keep it as it is.</li>
 * </ul>
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class NamesDisplayTest
{
    private static final String FSI = "\u2068";
    private static final String PDI = "\u2069";
    private static final String RLO = "\u202e";
    private static final String ISA_A = key("A1");
    private static final String ISA_B = key("B2");
    private static final String ISA_C = key("C3");
    private static final String OMAR = key("D4");

    private InMemoryOrma db;
    private Context context;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    // ---- §5.5: same name, different person ----

    @Test
    public void two_members_with_one_name_both_stay_and_are_told_apart_by_key()
    {
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x5A);
        NamesIncomingBypassTest.Tox.reset(77L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, ISA_A, "\u0418\u0441\u0430");
        // The look-alike: cleaning makes it the same name (§5.5).
        NamesIncomingBypassTest.Tox.member(4L, ISA_B, "\u0418\u200b\u0441\u0430");
        NamesIncomingBypassTest.Tox.member(5L, OMAR, "Omar");
        final String gid = HelperGroup.tox_group_by_groupnum__wrapper(77L);
        assertNotNull(gid);
        final GroupDB g = new GroupDB();
        g.group_identifier = gid;
        g.name = "Study circle";
        db.insertIntoGroupDB(g);
        // A third member of that name, away: known from an earlier run.
        final GroupPeerDB away = new GroupPeerDB();
        away.group_identifier = gid;
        away.tox_group_peer_pubkey = ISA_C;
        away.peer_name = "\u0418\u0441\u0430";
        away.last_update_timestamp = System.currentTimeMillis();
        away.first_join_timestamp = System.currentTimeMillis();
        db.insertIntoGroupPeerDB(away);

        HelperGroup.sync_group_peers_from_tox_to_db(77L);
        HelperGroup.record_group_peer_on_join(77L, gid, 4L, ISA_B, 2);
        HelperGroup.sync_group_peers_from_tox_to_db(77L);

        for (final String k : new String[]{ISA_A, ISA_B, ISA_C, OMAR})
        {
            assertNotNull("the row of " + k.substring(58) + " stays", HelperGroup.lookup_group_peer_by_pubkey(gid, k));
        }

        final Map<String, String> shown = new TreeMap<>();
        for (final HelperGroup.GroupMemberDisplay m : HelperGroup.dedupe_group_members_for_display(
                HelperGroup.collect_group_members_for_display(gid)))
        {
            if (!m.self)
            {
                shown.put(m.pubkey.toUpperCase(java.util.Locale.ROOT), m.name);
            }
        }
        assertEquals("\u0418\u0441\u0430 #A1A1A1", shown.get(ISA_A));
        assertEquals("\u0418\u0441\u0430 #B2B2B2", shown.get(ISA_B));
        assertEquals("Omar", shown.get(OMAR));

        // A mention handle is made from the name without the tag: both get the key suffix of §4, not "#".
        final List<HelperGroup.GroupMemberDisplay> list = new ArrayList<>();
        list.add(member(ISA_A, "\u0418\u0441\u0430"));
        list.add(member(ISA_B, "\u0418\u0441\u0430"));
        HelperGroup.tag_same_name_members(list);
        assertEquals("\u0418\u0441\u0430 #A1A1A1", list.get(0).name);
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(list);
        assertTrue(handles.get(ISA_A), handles.get(ISA_A).startsWith("\u0418\u0441\u0430_"));
        assertTrue(handles.get(ISA_B), handles.get(ISA_B).startsWith("\u0418\u0441\u0430_"));
        // Once per list: a second pass does not tag again.
        HelperGroup.tag_same_name_members(list);
        assertEquals("\u0418\u0441\u0430 #A1A1A1", list.get(0).name);
    }

    /** The pairs of §5.5, in the list of contacts and among the members of a group: both tagged, or none. */
    @Test
    public void names_that_look_alike_are_told_apart_by_key() throws Exception
    {
        final JsonArray pairs = JsonParser.parseString(
                new String(NameRulesVectorsTest.resourceBytes(), StandardCharsets.UTF_8))
                                          .getAsJsonObject().getAsJsonArray("shared_name_cases");
        assertEquals(64, pairs.size());
        for (final JsonElement e : pairs)
        {
            final JsonObject pair = e.getAsJsonObject();
            final String id = pair.get("id").getAsString();
            final String one = pair.getAsJsonArray("names").get(0).getAsString();
            final String other = pair.getAsJsonArray("names").get(1).getAsString();
            final boolean same = pair.get("same").getAsBoolean();
            final String oneShown = same ? one + " #A1A1A1" : one;
            final String otherShown = same ? other + " #B2B2B2" : other;

            final Map<String, Integer> nameUses = new TreeMap<>();
            AirRepository.countName(nameUses, one);
            AirRepository.countName(nameUses, other);
            AirRepository.countName(nameUses, "Omar");
            assertEquals(id, oneShown, AirRepository.sameNameTagged(one, ISA_A, nameUses));
            assertEquals(id, otherShown, AirRepository.sameNameTagged(other, ISA_B, nameUses));
            assertEquals(id, "Omar", AirRepository.sameNameTagged("Omar", OMAR, nameUses));

            final List<HelperGroup.GroupMemberDisplay> members = new ArrayList<>();
            members.add(member(ISA_A, one));
            members.add(member(ISA_B, other));
            members.add(member(OMAR, "Omar"));
            HelperGroup.tag_same_name_members(members);
            assertEquals(id, oneShown, members.get(0).name);
            assertEquals(id, otherShown, members.get(1).name);
            assertEquals(id, "Omar", members.get(2).name);
            // Only the comparison folds: the name a handle is made of is as it was.
            assertEquals(id, other, HelperGroup.untagged_member_name(members.get(1)));
        }
    }

    @Test
    public void a_name_of_nothing_is_the_key_label_and_gives_no_initial()
    {
        assertEquals("Member #A1A1A1", HelperFriend.member_fallback_label(ISA_A));
        assertEquals("Contact #A1A1A1", HelperFriend.contact_fallback_label(ISA_A));
        assertTrue(HelperGroup.is_short_hex_peer_id("Member #A1A1A1", ISA_A));
        assertTrue(HelperFriend.is_placeholder_friend_name("Contact #A1A1A1", ISA_A));
        assertEquals("", HelperGroup.clean_group_peer_name("\u200b\u202e\u2066", ISA_A));
        assertEquals("M", AirModel.Initials.from("Member #A1A1A1"));
        assertEquals("\u0418", AirModel.Initials.from("\u0418\u0441\u0430 #A1A1A1"));
    }

    /**
     * KHANDAQ (02.12.2026, inbox #115): a member whose name is no name ("12345", tools/names "digits-only") or who has
     * none is named by the label of their key wherever their message shows: its entry in the chat, the preview in the
     * list of chats and the notification. The entry said "A member" there; that is left for an entry with neither a
     * name nor a key.
     */
    @Test
    public void a_member_without_a_name_is_named_alike_in_the_chat_the_list_and_the_notification()
    {
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6B);
        NamesIncomingBypassTest.Tox.reset(78L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, ISA_A, "12345");
        NamesIncomingBypassTest.Tox.member(4L, ISA_B, "");
        NamesIncomingBypassTest.Tox.member(5L, OMAR, "Omar");
        final String gid = HelperGroup.tox_group_by_groupnum__wrapper(78L);
        assertNotNull(gid);
        final String[][] members = {{ISA_A, "12345", "Member #A1A1A1"}, {ISA_B, "", "Member #B2B2B2"},
                                    {OMAR, "Omar", "Omar"}};
        for (final String[] one : members)
        {
            final String key = one[0];
            final String shown = one[2];
            final GroupMessage m = new GroupMessage();
            m.group_identifier = gid;
            m.tox_group_peer_pubkey = key;
            m.tox_group_peername = one[1];
            m.direction = 0;
            m.text = "Salam";
            // The entry in the chat (GroupMessageListHolder_text_incoming_not_read.entryAuthorName).
            assertEquals(one[1], shown, HelperGroup.group_entry_author_label(
                    HelperGroup.group_entry_author_name(gid, key, m.tox_group_peername), key));
            // The preview in the list of chats.
            assertEquals(one[1],
                         context.getString(R.string.chat_list_preview_sender, NameRules.isolate(shown), "Salam"),
                         ChatListUiHelper.air_group_preview(context, m));
            // Redesign v2 (C02): the row draws the same name strong before the words (AirRowPreview).
            final ChatListUiHelper.Preview parts = ChatListUiHelper.air_group_preview_parts(context, m);
            assertEquals(one[1], shown, parts.author);
            assertEquals(one[1], "Salam", parts.text);
            // The notification (HelperMsgNotification.show_msg_notification names the member so).
            assertEquals(one[1], shown, HelperGroup.tox_group_peer_get_name__wrapper(gid, key));
        }
        // "A member": an entry with neither a name nor a key.
        assertNull(HelperGroup.group_entry_author_label(null, null));
        assertNull(HelperGroup.group_entry_author_label("", ""));
        assertNull(HelperGroup.group_entry_author_label(null, "A1A1A1"));
        assertEquals("Omar", HelperGroup.group_entry_author_label("Omar", null));
    }

    /**
     * KHANDAQ (task 14, part 2; scripts/check-names-android.py): a file of a member a tap asked for that came to
     * nothing says "%s did not send it again" with the member named as their entry names them, cleaned and isolated:
     * by key now, else by the name the entry kept; the label of the key, whole, for a member without a name; "A member"
     * for an entry with neither. It took the name the entry kept as it arrived, markup and overrides included.
     */
    @Test
    public void a_file_not_sent_again_names_its_member_cleaned_and_isolated()
    {
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x7C);
        NamesIncomingBypassTest.Tox.reset(79L, chatId);
        final String overridden = RLO + "Yu​suf Rahman";
        NamesIncomingBypassTest.Tox.member(3L, ISA_A, overridden);
        NamesIncomingBypassTest.Tox.member(4L, ISA_B, "");
        final String gid = HelperGroup.tox_group_by_groupnum__wrapper(79L);
        assertNotNull(gid);
        // In the group now, by a name with an override and a zero-width space.
        assertEquals(FSI + "Yusuf" + PDI, AirFileEntry.groupSenderInSentence(context, file(gid, ISA_A, overridden)));
        // Away: the name the entry kept, with markup in it.
        assertEquals(FSI + "Omar" + PDI,
                     AirFileEntry.groupSenderInSentence(context, file(gid, OMAR, "Omar<br/>Pay now")));
        // Without a name: the label of the key, whole, not its first word.
        assertEquals(FSI + "Member #B2B2B2" + PDI, AirFileEntry.groupSenderInSentence(context, file(gid, ISA_B, "")));
        // Neither a name nor a key.
        assertEquals(FSI + "A member" + PDI, AirFileEntry.groupSenderInSentence(context, file(gid, null, "​")));
        assertEquals(FSI + "Omar" + PDI + " did not send it again. It may no longer be on their device.",
                     context.getString(R.string.air_file_not_sent_again_format,
                                       AirFileEntry.groupSenderInSentence(context, file(gid, OMAR, "Omar</b>"))));
    }

    private static GroupMessage file(final String gid, final String key, final String keptName)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = key;
        m.tox_group_peername = keptName;
        m.direction = 0;
        m.file_name = "lecture.mp4";
        return m;
    }

    // ---- §6.2: isolation ----

    @Test
    public void a_name_in_a_sentence_is_isolated()
    {
        final String rtl = "\u0639\u0644\u064a";
        assertEquals(FSI + rtl + PDI + ": hi", HelperMsgNotification.with_group_member(context, rtl, "hi"));
        // Whatever the name holds, the text after it stays after it.
        final String line = HelperMsgNotification.with_group_member(context, RLO + "evil", "pay now");
        assertTrue(line, line.startsWith(FSI) && line.endsWith(PDI + ": pay now"));
        assertEquals(FSI + rtl + PDI, NameRules.isolate(rtl));
    }

    // ---- §6.1: no HTML ----

    @Test
    public void the_key_is_coloured_by_a_span_not_by_html()
    {
        final CharSequence text = FriendInfoActivity.in_color("<b>" + ISA_A + "</b>", 0xFF331BC5);
        assertEquals("<b>" + ISA_A + "</b>", text.toString());
        final ForegroundColorSpan[] spans = ((Spanned) text).getSpans(0, text.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals(0xFF331BC5, spans[0].getForegroundColor());
    }

    // ---- §8: display-safe file names, group names, topics ----

    @Test
    public void a_file_name_is_shown_and_typed_display_safe()
    {
        // Drawn as "invoiceexe.pdf" with the override; shown as what it is.
        assertEquals("invoicefdp.exe", HelperFiletransfer.display_name_from_message_text("invoice" + RLO + "fdp.exe\n12"));
        final GroupMessage gm = new GroupMessage();
        gm.file_name = "invoice" + RLO + "fdp.exe";
        assertEquals("invoicefdp.exe", HelperFiletransfer.groupFileDisplayLabel(context, gm));
        // The type is that of the name shown: an invisible character after the extension hides it no longer.
        assertEquals("image/png", HelperFiletransfer.guess_mime_type_from_filename("photo.png\u2069"));
    }

    @Test
    public void the_name_kept_on_disk_is_the_display_safe_one() throws Exception
    {
        final String code = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(
                "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/"
                + "HelperFiletransfer.java").toPath()), StandardCharsets.UTF_8);
        final int at = code.indexOf("public static String get_incoming_filetransfer_local_filename(");
        assertTrue(at >= 0);
        final String head = code.substring(at, code.indexOf("static String incoming_local_name(", at));
        assertTrue(head, head.contains("return incoming_local_name(incoming_filename, "));
        final int local = code.indexOf("static String incoming_local_name(");
        final String first = code.substring(local, code.indexOf("if (taken.test(result))", local));
        assertTrue(first, first.contains("String result = cleaned_incoming_name(incoming_filename);"));
        final int cleaned = code.indexOf("static String cleaned_incoming_name(final String incoming_filename)");
        final String call = "filter_out_specials_from_filepath(\n"
                            + "                NameRules.sanitizeDisplayText(incoming_filename))";
        assertTrue(code.substring(cleaned, code.indexOf("return ", cleaned)).contains(call));
        assertEquals("invoicefdp.exe", HelperFiletransfer.cleaned_incoming_name("invoice" + RLO + "fdp.exe"));
        assertEquals("invoicefdp.exe", HelperFiletransfer.incoming_local_name("invoice" + RLO + "fdp.exe",
                                                                               name -> false));
    }

    @Test
    public void group_names_topics_and_invitations_are_display_safe()
    {
        final String gid = "64077ffa0000000000000000000000000000000000000000000000000000beef";
        assertEquals("Book club night", HelperGroup.group_list_title("Book" + RLO + " club\nnight", null, gid));
        assertEquals("Reading circle", HelperGroup.group_list_title("\u2067\u200b", "Reading\u2028circle", gid));
        assertEquals("64077ffa", HelperGroup.group_list_title(RLO, "\u2066", gid));
        final AirModel.Request invite = AirModel.Request.invite("1", ISA_A, "Gr" + RLO + "oup\nX", "Isa", false,
                                                                false, "", 0L);
        assertEquals("Group X", invite.groupName);
    }

    @Test
    public void our_own_name_is_shown_cleaned() throws Exception
    {
        // A name kept from before the rules is shown as the others see it.
        assertEquals("Isa", NameRules.sanitizeIncomingName(" Is" + RLO + "a\u200b "));
        final String dir = "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/";
        assertTrue(source(dir + "AirRepository.java").contains(
                "final String name = NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name);"));
        assertTrue(source(dir + "MainActivity.java").contains(
                "String display_name = NameRules.sanitizeIncomingName(global_my_name);"));
        final String group = source(dir + "GroupInfoActivity.java");
        assertTrue(group.contains("final String shownName = NameRules.sanitizeIncomingName(s.selfName);"));
        // KHANDAQ (redesign v2, W4): the kit's label over the value.
        assertTrue(group.contains(".labelOver(shownName);"));
        assertTrue(group.contains("staticRow(name, nameTitle, shownName);"));
    }

    @Test
    public void the_media_viewer_names_the_sender_as_the_chat_does()
    {
        // KHANDAQ (owner task 4, QA 01.12): over a photo or a video the viewer showed our own name as kept.
        final String kept = TRIFAGlobals.global_my_name;
        try
        {
            TRIFAGlobals.global_my_name = " QA" + RLO + "074\u200b ";
            final com.zoffcc.applications.sorm.Message own = new com.zoffcc.applications.sorm.Message();
            own.direction = 1;
            final String shown = ChatMediaHelper.senderNameForMessage(own);
            assertEquals(NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name), shown);
            assertFalse(shown.contains(RLO));
            assertFalse(shown.contains("\u200b"));

            // another person's name: cleaned too, the alias first
            final com.zoffcc.applications.sorm.FriendList omar = new com.zoffcc.applications.sorm.FriendList();
            omar.tox_public_key_string = OMAR;
            omar.name = "Om" + RLO + "ar\u200b";
            db.insertIntoFriendList(omar);
            final com.zoffcc.applications.sorm.Message theirs = new com.zoffcc.applications.sorm.Message();
            theirs.direction = 0;
            theirs.tox_friendpubkey = OMAR;
            assertEquals("Omar", ChatMediaHelper.senderNameForMessage(theirs));
        }
        finally
        {
            TRIFAGlobals.global_my_name = kept;
        }
    }

    @Test
    public void the_forward_sheet_and_the_pinned_bar_show_names_as_the_chat_list_does() throws Exception
    {
        final String dir = "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/";
        // The forward sheet lists the chat list's rows, whose titles the readers cleaned (AirRepository), and says
        // the chats chosen, in the bar and in the toast, isolated (KHANDAQ, inbox #122).
        final String picker = source(dir + "AirForwardPicker.java");
        assertTrue(picker.contains("final AirRepository.Data[] data = {AirRepository.snapshot()};"));
        assertTrue(picker.contains("choice.fill(chatsOf(data[0].entries, leftGroups(data[0].sources),"));
        assertTrue(picker.contains("holder.name.setText(chat.title);"));
        assertTrue(picker.contains("titles.add(NameRules.isolate(chat.title));"));
        assertEquals(1, count(picker, "context.getString(R.string.air_forward_not_sent, NameRules.isolate(line.title),"));

        // The pinned message's plate shows its words as a copy takes them: a service line's member by the name
        // rules, never the name as it came.
        assertTrue(source(dir + "GroupMessageListFragment.java").contains(
                ": GroupMessageLayoutHelper.plainTextForMessage("));
        final Context context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final String raw = "<b>Am" + RLO + "ina</b>\u200b";
        final String stored = GroupSystemLine.compose(GroupSystemLine.words(context), GroupSystemLine.Kind.JOINED,
                                                      java.util.Collections.singletonList(
                                                              GroupSystemLine.Arg.member(ISA_A, raw)));
        assertNotNull(stored);
        final String words = GroupMessageLayoutHelper.plainTextForMessage(context,
                                                                          GroupSystemLineTest.systemRow(stored));
        assertTrue(words, words.contains(NameRules.isolate("b Amina b")));
        assertTrue(words, !words.contains("<b>") && !words.contains(RLO) && !words.contains("\u200b"));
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

    private static String source(final String relative) throws Exception
    {
        return new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(relative).toPath()), StandardCharsets.UTF_8);
    }

    private static HelperGroup.GroupMemberDisplay member(final String key, final String name)
    {
        final HelperGroup.GroupMemberDisplay m = new HelperGroup.GroupMemberDisplay();
        m.pubkey = key;
        m.name = name;
        return m;
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }
}
