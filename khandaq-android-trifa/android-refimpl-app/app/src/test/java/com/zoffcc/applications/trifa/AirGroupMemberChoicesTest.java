package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.ADD_FRIEND;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.BOT_INFO;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.COPY_ID;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.DETAILS;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.HIDE;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.KICK;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MAKE_MODERATOR;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MAKE_OBSERVER;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MAKE_USER;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MUTE;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.OPEN_CHAT;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.PRIVATE_MESSAGE;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.SHOW;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.UNMUTE;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_FOUNDER;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_MODERATOR;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_OBSERVER;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_UNKNOWN;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_USER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * What the sheet of a group member and the member's own screen offer (redesign stage 5), in the order of
 * docs/GROUP-SETTINGS.md section 7 (X-3; the cases themselves run in GroupSettingsMenuVectorsTest), and only what this
 * phone's role allows and what toxcore's list of the members makes possible, so nothing stands disabled.
 */
public class AirGroupMemberChoicesTest
{
    /** A member toxcore lists, not a contact, neither muted nor hidden: the facts the cases change one at a time. */
    private static AirGroupMemberChoices.Member member(final int role, final int selfRole)
    {
        final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
        m.listed = true;
        m.role = role;
        m.selfRole = selfRole;
        return m;
    }

    @Test
    public void the_sheet_keeps_the_order_of_the_contract_with_removing_after_the_roles()
    {
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): Key and link before the roles, Remove last.
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, DETAILS, MAKE_MODERATOR, MAKE_OBSERVER, KICK),
                     AirGroupMemberChoices.sheet(member(ROLE_USER, ROLE_FOUNDER)));
        final AirGroupMemberChoices.Member contact = member(ROLE_OBSERVER, ROLE_MODERATOR);
        contact.contact = true;
        contact.id = true;
        contact.muted = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, COPY_ID, UNMUTE, HIDE, DETAILS, MAKE_USER, KICK),
                     AirGroupMemberChoices.sheet(contact));
    }

    @Test
    public void the_sheet_of_a_plain_member_offers_no_role_or_removal()
    {
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, DETAILS),
                     AirGroupMemberChoices.sheet(member(ROLE_MODERATOR, ROLE_USER)));
        // A moderator over another moderator, or anyone over the founder: nothing to change.
        final AirGroupMemberChoices.Member moderator = member(ROLE_MODERATOR, ROLE_MODERATOR);
        moderator.contact = true;
        moderator.id = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, COPY_ID, MUTE, HIDE, DETAILS),
                     AirGroupMemberChoices.sheet(moderator));
        final AirGroupMemberChoices.Member founder = member(ROLE_FOUNDER, ROLE_FOUNDER);
        founder.contact = true;
        founder.id = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, COPY_ID, MUTE, HIDE, DETAILS),
                     AirGroupMemberChoices.sheet(founder));
    }

    @Test
    public void a_role_not_shown_yet_offers_no_role_or_removal_even_to_the_founder()
    {
        // The group is not connected: the rows show no role (AirGroupModel.shownRole), so neither do the choices.
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, DETAILS),
                     AirGroupMemberChoices.sheet(member(ROLE_UNKNOWN, ROLE_FOUNDER)));
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE),
                     AirGroupMemberChoices.screen(member(ROLE_UNKNOWN, ROLE_FOUNDER)));
    }

    @Test
    public void a_member_toxcore_does_not_list_gets_what_their_key_allows()
    {
        // KHANDAQ (X-3, section 7): no private message, no role and no Remove without a peer number; they failed.
        final AirGroupMemberChoices.Member gone = member(ROLE_USER, ROLE_FOUNDER);
        gone.listed = false;
        assertEquals(Arrays.asList(ADD_FRIEND, MUTE, HIDE, DETAILS), AirGroupMemberChoices.sheet(gone));
        // KHANDAQ (GRP-02, rule 5): their own page too, with no field for a private message.
        assertEquals(Arrays.asList(ADD_FRIEND, MUTE, HIDE), AirGroupMemberChoices.screen(gone));
        assertFalse(GroupPeerInfoActivity.writesHere(gone));
        assertTrue(AirGroupMemberChoices.needsListed(PRIVATE_MESSAGE));
        assertTrue(AirGroupMemberChoices.needsListed(KICK));
        assertTrue(AirGroupMemberChoices.needsListed(MAKE_OBSERVER));
        assertFalse(AirGroupMemberChoices.needsListed(MUTE));
        assertFalse(AirGroupMemberChoices.needsListed(DETAILS));
        // An observer writes no private message (toxcore refuses it); ourselves and a group we left: nothing.
        assertFalse(AirGroupMemberChoices.sheet(member(ROLE_USER, ROLE_OBSERVER)).contains(PRIVATE_MESSAGE));
        final AirGroupMemberChoices.Member self = member(ROLE_FOUNDER, ROLE_FOUNDER);
        self.self = true;
        assertTrue(AirGroupMemberChoices.sheet(self).isEmpty());
        final AirGroupMemberChoices.Member left = member(ROLE_USER, ROLE_FOUNDER);
        left.groupLeft = true;
        assertTrue(AirGroupMemberChoices.sheet(left).isEmpty());
    }

    @Test
    public void copy_id_is_offered_only_for_a_contact_whose_whole_id_is_known()
    {
        // A member's key in a group adds no contact: their sheet has no Copy ID until the two traded IDs.
        assertFalse(AirGroupMemberChoices.sheet(member(ROLE_USER, ROLE_USER)).contains(COPY_ID));
        // A contact added on another path, whose ID this group never told us: the conversation, no Copy ID.
        final AirGroupMemberChoices.Member contact = member(ROLE_USER, ROLE_USER);
        contact.contact = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, MUTE, HIDE, DETAILS), AirGroupMemberChoices.sheet(contact));
        contact.id = true;
        assertTrue(AirGroupMemberChoices.sheet(contact).contains(COPY_ID));
        // An ID known from the exchange of someone who is not a contact (case m17): no Copy ID.
        final AirGroupMemberChoices.Member exchanged = member(ROLE_USER, ROLE_USER);
        exchanged.id = true;
        assertFalse(AirGroupMemberChoices.sheet(exchanged).contains(COPY_ID));
    }

    @Test
    public void hide_follows_the_mute_and_a_hidden_member_offers_show()
    {
        // KHANDAQ (parity GRP-09): as the desktop's member menu, Hide their messages after the mute.
        final AirGroupMemberChoices.Member hidden = member(ROLE_USER, ROLE_FOUNDER);
        hidden.hidden = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, SHOW, DETAILS, MAKE_MODERATOR, MAKE_OBSERVER,
                                   KICK),
                     AirGroupMemberChoices.sheet(hidden));
        hidden.muted = true;
        assertFalse(AirGroupMemberChoices.sheet(hidden).contains(HIDE));
        final AirGroupMemberChoices.Member shown = member(ROLE_USER, ROLE_USER);
        shown.muted = true;
        assertFalse(AirGroupMemberChoices.sheet(shown).contains(SHOW));
    }

    @Test
    public void a_test_client_also_says_what_it_is_before_the_roles()
    {
        final AirGroupMemberChoices.Member bot = member(ROLE_USER, ROLE_MODERATOR);
        bot.botName = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, DETAILS, BOT_INFO, MAKE_OBSERVER, KICK),
                     AirGroupMemberChoices.sheet(bot));
        bot.contact = true;
        assertFalse("a contact is no test client", AirGroupMemberChoices.sheet(bot).contains(BOT_INFO));
        assertFalse(AirGroupMemberChoices.sheet(member(ROLE_USER, ROLE_USER)).contains(BOT_INFO));
    }

    @Test
    public void the_screen_puts_removing_last_and_your_own_screen_has_no_actions()
    {
        // KHANDAQ (GRP-02, section 7, rule 5): the items of the sheet but Key and link.
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, MAKE_MODERATOR, MAKE_OBSERVER, KICK),
                     AirGroupMemberChoices.screen(member(ROLE_USER, ROLE_FOUNDER)));
        final AirGroupMemberChoices.Member contact = member(ROLE_OBSERVER, ROLE_MODERATOR);
        contact.contact = true;
        contact.id = true;
        contact.hidden = true;
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, COPY_ID, MUTE, SHOW, MAKE_USER, KICK),
                     AirGroupMemberChoices.screen(contact));
        // An observer: no Write privately in the list; the page keeps its field off with the reason.
        final AirGroupMemberChoices.Member byObserver = member(ROLE_USER, ROLE_OBSERVER);
        byObserver.contact = true;
        assertEquals(Arrays.asList(OPEN_CHAT, MUTE, HIDE), AirGroupMemberChoices.screen(byObserver));
        assertTrue(GroupPeerInfoActivity.writesHere(byObserver));
        final AirGroupMemberChoices.Member self = member(ROLE_FOUNDER, ROLE_FOUNDER);
        self.self = true;
        assertTrue(AirGroupMemberChoices.screen(self).isEmpty());
        assertFalse(GroupPeerInfoActivity.writesHere(self));
        // A member of a group we left: nothing, the field neither (rule 1).
        final AirGroupMemberChoices.Member left = member(ROLE_USER, ROLE_FOUNDER);
        left.groupLeft = true;
        assertTrue(AirGroupMemberChoices.screen(left).isEmpty());
        assertFalse(GroupPeerInfoActivity.writesHere(left));
    }

    @Test
    public void the_page_shows_the_mute_as_one_switch_and_the_private_message_as_its_field()
    {
        // Muted or not, the same rows: a turn of the switch does not build them again.
        final AirGroupMemberChoices.Member member = member(ROLE_USER, ROLE_FOUNDER);
        member.muted = true;
        assertEquals(Arrays.asList(ADD_FRIEND, MUTE, HIDE, MAKE_MODERATOR, MAKE_OBSERVER, KICK),
                     GroupPeerInfoActivity.pageRows(AirGroupMemberChoices.screen(member)));
        member.muted = false;
        assertEquals(Arrays.asList(ADD_FRIEND, MUTE, HIDE, MAKE_MODERATOR, MAKE_OBSERVER, KICK),
                     GroupPeerInfoActivity.pageRows(AirGroupMemberChoices.screen(member)));
    }

    @Test
    public void a_name_in_the_chat_of_a_group_we_left_opens_nothing()
    {
        // KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 1).
        final String key = "6D1D1120B88808F8000000000000000000000000000000000000000000000001";
        final String group = "be2a86a500000000000000000000000000000000000000000000000000000001";
        assertTrue(GroupMessageListActivity.opens_group_peer_info(key, group, false));
        assertFalse(GroupMessageListActivity.opens_group_peer_info(key, group, true));
        assertFalse(GroupMessageListActivity.opens_group_peer_info(null, group, false));
        assertFalse(GroupMessageListActivity.opens_group_peer_info(key, null, false));
        assertFalse(GroupMessageListActivity.opens_group_peer_info("-1", group, false));
        assertFalse(GroupMessageListActivity.opens_group_peer_info(TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, group,
                                                                    false));
    }

    @Test
    public void each_role_choice_stands_for_its_member_action_and_back()
    {
        for (final AirGroupModel.MemberAction action : AirGroupModel.MemberAction.values())
        {
            assertEquals(action, AirGroupMemberChoices.action(AirGroupMemberChoices.of(action)));
        }
        assertNull(AirGroupMemberChoices.action(PRIVATE_MESSAGE));
        assertNull(AirGroupMemberChoices.action(MUTE));
        assertNull(AirGroupMemberChoices.action(DETAILS));
    }

    @Test
    public void leaving_the_member_screen_never_sends_and_the_old_list_dialog_is_gone() throws Exception
    {
        final String screen = read("GroupPeerInfoActivity.java");
        final int pause = screen.indexOf("protected void onPause()");
        assertTrue(pause >= 0);
        final String onPause = screen.substring(pause, screen.indexOf("super.onPause();", pause));
        assertFalse(onPause.contains("sendPrivateGroupMessage"));
        assertFalse(onPause.contains("tox_group_send_private_message"));
        assertTrue(onPause.contains("keepPrivateDraft"));

        final String actions = read("GroupMemberActions.java");
        assertFalse(actions.contains("AlertDialog"));
        assertTrue(actions.contains("AirGroupMemberChoices.sheet(member)"));
    }

    /**
     * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 5): the member's page shows their key in the group, its
     * sentence and Copy by the rule of the page (AirGroupMemberChoices.pageShowsKey), read at each show: a contact's
     * page had them next to Open the conversation.
     */
    @Test
    public void the_member_screen_shows_the_key_in_the_group_by_the_rule_of_the_page() throws Exception
    {
        final String screen = read("GroupPeerInfoActivity.java");
        final int at = screen.indexOf("private void show(final State s)");
        assertTrue(at >= 0);
        final String show = screen.substring(at, screen.indexOf("\n    }\n", at));
        assertTrue(show.contains("keySection.setVisibility(AirGroupMemberChoices.pageShowsKey(s.facts)"));
        assertTrue(screen.contains("keySection = AirScreenKit.addSection(column, "
                                   + "getString(R.string.air_group_member_key_title)"));
    }

    /**
     * KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): the member's screen says that their link to a
     * contact, kept before the proof, waits for that contact (GroupContactExchange.keptLinkWaits), never for a contact,
     * read at each show.
     */
    @Test
    public void the_member_screen_says_a_link_kept_before_the_proof_waits_for_its_contact() throws Exception
    {
        final String screen = read("GroupPeerInfoActivity.java");
        assertTrue(screen.contains("keptLink = GroupContactExchange.keptLinkWaits(groupId, peerKey);"));
        assertTrue(screen.contains("state.keptLink = keptLink && !friend;"));
        assertTrue(screen.contains("AirScreenKit.note(this, getString(R.string.air_group_member_kept_link))"));
        final int at = screen.indexOf("private void show(final State s)");
        assertTrue(at >= 0);
        final String show = screen.substring(at, screen.indexOf("\n    }\n", at));
        assertTrue(show.contains("keptSection.setVisibility(s.keptLink ? View.VISIBLE : View.GONE);"));
    }

    /**
     * KHANDAQ (MEMBERS.md v2, the walk of 15.12.2026): an automated test client who is not a contact has no row in the
     * dossier, so their page found none to read and said "member, offline" of one who had just written in the group.
     * While toxcore lists them, the page reads their link from toxcore, as the row of a member is read: among the peers
     * toxcore lists, not by key alone, which finds one it has not confirmed too (GroupMemberPageLinkTest).
     */
    @Test
    public void a_test_clients_page_says_what_toxcore_says_of_their_link() throws Exception
    {
        final String screen = read("GroupPeerInfoActivity.java");
        final int at = screen.indexOf(
                "private static State read(final String groupId, final String peerKey, final int muteTurns)");
        assertTrue(at >= 0);
        final String read = screen.substring(at, screen.indexOf("\n    }\n", at));
        final int bot = read.indexOf("HelperGroup.is_automated_test_name(known)");
        assertTrue(bot >= 0);
        final String branch = read.substring(bot, read.indexOf("member = new AirGroupModel.Member(", bot));
        assertTrue(branch.contains("HelperGroup.group_peer_number_listed(groupNum, peerKey)"));
        assertFalse(branch.contains("tox_group_peer_by_public_key("));
        assertTrue(branch.contains("GroupContactExchange.contactOfMember(groupId, peerKey) == null"));
        assertTrue(branch.contains("link = MainActivity.tox_group_peer_get_connection_status(groupNum, peerId);"));
        assertTrue(branch.contains("online = link != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;"));
        // The member the page shows takes that presence, never the one of a row it does not have.
        assertTrue(java.util.regex.Pattern.compile("roleOf\\(groupId, groupNum, peerKey\\),\\s+online, member == null")
                                          .matcher(read).find());
        assertFalse(read.contains("member != null && member.online, member == null ? 0L"));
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
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
