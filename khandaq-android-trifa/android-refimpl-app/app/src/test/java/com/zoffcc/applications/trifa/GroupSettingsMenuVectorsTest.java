package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-3, docs/GROUP-SETTINGS.md sections 6 and 7): the {@code view}, {@code menu} and {@code bot} cases of
 * tools/groups/group_settings_v2_vectors.json, read from the repository, never from a copy: what a member and the founder
 * see of the password and the member limit through AirGroupSettingsModel.settingsView, the items of a member's menu in
 * their order through AirGroupMemberChoices.sheet, and the names of automated test clients through
 * HelperGroup.is_automated_test_name; and the English words of the items as the app has them.
 */
public class GroupSettingsMenuVectorsTest
{
    private static final String V2 = "../../../tools/groups/group_settings_v2_vectors.json";
    private static JsonObject doc;

    private static final Map<String, AirGroupMemberChoices.Choice> ITEMS = new HashMap<>();
    private static final Map<String, Integer> ROLES = new HashMap<>();

    static
    {
        ITEMS.put("write", AirGroupMemberChoices.Choice.PRIVATE_MESSAGE);
        ITEMS.put("open", AirGroupMemberChoices.Choice.OPEN_CHAT);
        ITEMS.put("add", AirGroupMemberChoices.Choice.ADD_FRIEND);
        ITEMS.put("copyId", AirGroupMemberChoices.Choice.COPY_ID);
        ITEMS.put("mute", AirGroupMemberChoices.Choice.MUTE);
        ITEMS.put("unmute", AirGroupMemberChoices.Choice.UNMUTE);
        ITEMS.put("hide", AirGroupMemberChoices.Choice.HIDE);
        ITEMS.put("show", AirGroupMemberChoices.Choice.SHOW);
        ITEMS.put("details", AirGroupMemberChoices.Choice.DETAILS);
        ITEMS.put("botInfo", AirGroupMemberChoices.Choice.BOT_INFO);
        ITEMS.put("makeModerator", AirGroupMemberChoices.Choice.MAKE_MODERATOR);
        ITEMS.put("makeMember", AirGroupMemberChoices.Choice.MAKE_USER);
        ITEMS.put("makeObserver", AirGroupMemberChoices.Choice.MAKE_OBSERVER);
        ITEMS.put("remove", AirGroupMemberChoices.Choice.KICK);
        ROLES.put("founder", AirGroupModel.ROLE_FOUNDER);
        ROLES.put("moderator", AirGroupModel.ROLE_MODERATOR);
        ROLES.put("member", AirGroupModel.ROLE_USER);
        ROLES.put("observer", AirGroupModel.ROLE_OBSERVER);
    }

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(V2);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
        assertEquals("docs/GROUP-SETTINGS.md", doc.get("rule").getAsString());
        assertEquals(2, doc.get("contract_version").getAsInt());
    }

    private static JsonArray cases(final String kind)
    {
        return doc.getAsJsonObject("cases").getAsJsonArray(kind);
    }

    @Test
    public void what_a_member_and_the_founder_see_of_the_password_and_the_limit()
    {
        final JsonArray cases = cases("view");
        assertEquals(11, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject group = c.getAsJsonObject("group");
            final AirGroupSettingsModel.SettingsView view = AirGroupSettingsModel.settingsView(
                    group.get("founder").getAsBoolean(), group.get("connected").getAsBoolean(),
                    !group.get("password").getAsString().isEmpty(), group.get("peerLimit").getAsInt(),
                    group.get("peers").getAsLong(), group.has("asksPassword") && group.get("asksPassword").getAsBoolean());
            final JsonObject expect = c.getAsJsonObject("expect");
            final JsonArray rows = expect.getAsJsonArray("rows");
            assertEquals(name, rows.size(), view.rows.size());
            for (int i = 0; i < rows.size(); i++)
            {
                final JsonObject row = rows.get(i).getAsJsonObject();
                final AirGroupSettingsModel.SettingsRow got = view.rows.get(i);
                final String label = name + ", row " + (i + 1);
                assertEquals(label, row.get("row").getAsString(), got.row);
                assertEquals(label, row.get("opens").getAsBoolean(), got.opens);
                assertEquals(label, row.get("enabled").getAsBoolean(), got.enabled);
                if ("password".equals(got.row))
                {
                    assertEquals(label, row.get("value").getAsString(), got.value);
                    assertEquals(label, row.get("enterPassword").getAsBoolean(), got.enterPassword);
                }
                else if (row.get("value").isJsonNull())
                {
                    assertNull(label, got.limit);
                }
                else
                {
                    assertEquals(label, Integer.valueOf(row.get("value").getAsInt()), got.limit);
                }
            }
            final List<String> notes = new ArrayList<>();
            for (final JsonElement note : expect.getAsJsonArray("notes"))
            {
                notes.add(note.getAsString());
            }
            assertEquals(name, notes, view.notes);
        }
        // While toxcore cannot say Set or None (GRP-05, AirGroupSettingsModel.passwordShown) the row has no value, but
        // the refusal still says itself.
        assertNull(AirGroupSettingsModel.settingsView(false, true, null, 10, 2, false).rows.get(0).value);
        assertEquals(AirGroupSettingsModel.SettingsRow.REFUSED,
                     AirGroupSettingsModel.settingsView(false, false, null, 0, 1, true).rows.get(0).value);
    }

    @Test
    public void the_member_menu_in_its_order()
    {
        final JsonArray cases = cases("menu");
        assertEquals(21, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(c.get("name").getAsString(), expected(c), AirGroupMemberChoices.sheet(member(c)));
        }
    }

    /**
     * KHANDAQ (GRP-02, section 7, rule 5): the member's own page offers the items of rule 2 but Key and link, in their
     * order and on their conditions: every {@code menu} case without {@code details}. Its own list had no Copy ID and no
     * Hide or Show, and offered Add to contacts and the mute for a member of a group we left.
     */
    @Test
    public void the_member_s_own_page_offers_the_menu_but_key_and_link()
    {
        final JsonArray cases = cases("menu");
        assertEquals(21, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final List<AirGroupMemberChoices.Choice> expected = expected(c);
            expected.remove(AirGroupMemberChoices.Choice.DETAILS);
            final AirGroupMemberChoices.Member member = member(c);
            final String name = c.get("name").getAsString();
            assertEquals(name, expected, AirGroupMemberChoices.screen(member));
            // The field with Send is the page's Write privately: there for a member toxcore lists, in a group we are
            // in, never on our own page (an observer sees it off, with the reason).
            assertEquals(name, member.listed && !member.self && !member.groupLeft,
                         GroupPeerInfoActivity.writesHere(member));
            if (expected.contains(AirGroupMemberChoices.Choice.PRIVATE_MESSAGE))
            {
                assertTrue(name, GroupPeerInfoActivity.writesHere(member));
            }
            // KHANDAQ (GRP-02, rule 5): their key in the group while they are not a contact.
            assertEquals(name, c.getAsJsonObject("page").get("keyBox").getAsBoolean(),
                         AirGroupMemberChoices.pageShowsKey(member));
        }
    }

    /** What a {@code menu} case says of the member, as AirGroupMemberChoices reads it. */
    private static AirGroupMemberChoices.Member member(final JsonObject c)
    {
        final JsonObject m = c.getAsJsonObject("member");
        final AirGroupMemberChoices.Member member = new AirGroupMemberChoices.Member();
        member.self = m.get("self").getAsBoolean();
        member.groupLeft = m.get("groupLeft").getAsBoolean();
        member.listed = m.get("listed").getAsBoolean();
        member.key = m.get("key").getAsBoolean();
        member.contact = m.get("contact").getAsBoolean();
        member.id = m.get("id").getAsBoolean();
        member.muted = m.get("muted").getAsBoolean();
        member.hidden = m.get("hidden").getAsBoolean();
        member.botName = HelperGroup.is_automated_test_name(m.get("name").getAsString());
        member.role = ROLES.get(m.get("role").getAsString());
        member.selfRole = ROLES.get(m.get("selfRole").getAsString());
        return member;
    }

    /** The items a {@code menu} case expects, in their order. */
    private static List<AirGroupMemberChoices.Choice> expected(final JsonObject c)
    {
        final List<AirGroupMemberChoices.Choice> expected = new ArrayList<>();
        for (final JsonElement item : c.getAsJsonArray("expect"))
        {
            expected.add(ITEMS.get(item.getAsString()));
        }
        return expected;
    }

    @Test
    public void the_names_of_automated_test_clients()
    {
        final JsonArray cases = cases("bot");
        assertEquals(19, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            assertEquals(c.get("name").getAsString(), c.get("expect").getAsBoolean(),
                         HelperGroup.is_automated_test_name(c.get("text").getAsString()));
        }
    }

    @Test
    public void the_items_say_the_words_of_the_contract() throws Exception
    {
        final JsonObject words = doc.getAsJsonObject("words");
        final Map<String, String> english = strings();
        final Map<String, String> keys = new HashMap<>();
        keys.put("write", "air_group_member_write");
        keys.put("open", "air_group_member_open");
        keys.put("add", "group_member_action_add_friend");
        keys.put("copyId", "group_member_action_copy_id");
        keys.put("mute", "air_group_member_mute");
        keys.put("unmute", "air_group_member_unmute");
        keys.put("hide", "air_group_member_hide");
        keys.put("show", "air_group_member_show");
        keys.put("details", "air_group_member_details");
        keys.put("makeModerator", "air_group_make_moderator");
        keys.put("makeMember", "air_group_make_user");
        keys.put("makeObserver", "air_group_make_observer");
        keys.put("remove", "air_group_kick");
        keys.put("botInfo", "group_member_action_bot_info");
        keys.put("botTitle", "group_member_action_bot_info_title");
        keys.put("botBody", "group_member_action_bot_info_body");
        keys.put("notHere", "air_group_member_not_here_format");
        keys.put("joinWithPassword", "air_invite_join_password");
        keys.put("passwordField", "air_gs_password");
        keys.put("passwordPlaceholder", "air_group_password_if_set");
        keys.put("enterPassword", "air_group_enter_password");
        keys.put("invalidPassword", "air_group_join_refused_password");
        keys.put("askInviter", "air_group_ask_inviter_format");
        keys.put("askMember", "air_group_ask_member");
        keys.put("passwordRemove", "air_gs_password_remove");
        keys.put("passwordSet", "air_gs_password_set");
        keys.put("passwordNone", "air_gs_password_none");
        keys.put("passwordNote", "air_gs_password_note");
        keys.put("full", "air_gs_limit_full");
        keys.put("leaveTitle", "air_group_leave_title_format");
        keys.put("leaveMessageOpen", "air_group_leave_message");
        keys.put("leaveMessageInviteOnly", "air_group_leave_message_invite_only");
        keys.put("leaveKeep", "air_group_leave_keep");
        keys.put("leaveDelete", "air_group_leave_delete");
        keys.put("leaveNote", "air_group_leave_note");
        keys.put("leftBar", "group_send_left_group");
        keys.put("deleteTitle", "air_group_delete_title_format");
        keys.put("deleteMessage", "air_group_delete_message");
        keys.put("delete", "layout___delete");
        for (final Map.Entry<String, String> entry : keys.entrySet())
        {
            final String contract = words.get(entry.getKey()).getAsString().replace("%1", "%1$s");
            assertEquals(entry.getKey(), contract, english.get(entry.getValue()));
        }
    }

    @Test
    public void the_dossier_says_the_name_a_group_was_made_with_while_it_goes_by_another()
    {
        assertEquals("Book club", AirGroupDossierActivity.originalLine("Book club", "Readers"));
        assertNull(AirGroupDossierActivity.originalLine("Book club", "Book club"));
        assertNull(AirGroupDossierActivity.originalLine("", "Readers"));
        assertNull(AirGroupDossierActivity.originalLine(null, "Readers"));
    }

    /**
     * Where the rules are wired into the screens, pinned on the sources: the member's sheet, a member gone when an item
     * runs, the rows of section 6, the question of Leave in the dossier and the row, the line under Leave, Delete of a
     * group left, and the name a group was made with.
     */
    @Test
    public void the_screens_use_the_rules() throws Exception
    {
        final String actions = source("GroupMemberActions.java");
        assertTrue(actions.contains("final java.util.List<AirGroupMemberChoices.Choice> choices = AirGroupMemberChoices.sheet(member);"));
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): a member approximate is offered as one listed.
        // KHANDAQ (task 48): listed among the peers toxcore lists, as the page reads it (GroupMemberListedTest).
        assertTrue(actions.replaceAll("\\s+", "").contains(
                "member.listed=AirPresence.offeredAsOnline(HelperGroup.group_peer_number_listed(group_num,peer_pubkey)"
                + ">=0,AirMemberPresence.approximate(group_id,peer_pubkey));"));
        assertTrue(actions.contains("if (choices.isEmpty())"));
        final int gone = actions.indexOf("if (AirGroupMemberChoices.needsListed(choice) && HelperGroup.group_peer_number_listed(");
        assertTrue(gone > 0 && actions.indexOf("R.string.air_group_member_not_here_format", gone) > gone);
        // The member's own page offers what the sheet offers but Key and link, read as the sheet reads it (rule 5).
        final String page = source("GroupPeerInfoActivity.java");
        assertTrue(page.contains("final List<AirGroupMemberChoices.Choice> rows = pageRows(AirGroupMemberChoices.screen(s.facts));"));
        assertTrue(page.contains("messageSection.setVisibility(writesHere(s.facts) ? View.VISIBLE : View.GONE);"));
        assertTrue(page.contains("facts.id = id;") && page.contains("facts.hidden = hidden;")
                   && page.contains("facts.groupLeft = left;")
                   && page.contains("facts.listed = AirPresence.offeredAsOnline(state.listed, member.approximate);"));
        // Rule 1: a name in the chat of a group we left opens nothing.
        assertTrue(source("GroupMessageListActivity.java").contains(
                "&& HelperGroup.is_group_we_left(group_identifier)))"));
        final String settings = source("GroupInfoActivity.java");
        assertTrue(settings.contains("final AirGroupSettingsModel.SettingsView view = AirGroupSettingsModel.settingsView("));
        // No number before the group synced (section 6, rule 6, GroupUnsyncedViewTest).
        assertTrue(settings.contains("s.peerLimit = !s.unsynced && limit != null && limit > 0 ? limit : 0;"));
        // Set or None as toxcore holds it, the founder's as this device set it while toxcore cannot say
        // (GroupPasswordNativeTest); the password set without its white space around.
        assertTrue(settings.contains("AirGroupSettingsModel.passwordShown(s.toxPassword, s.founder(), s.passwordSetHere), s.peerLimit,"));
        assertTrue(settings.contains("GroupPasswordJoin.noteSetHere(groupId, password != null);"));
        assertTrue(settings.contains("final String clean = GroupPasswordJoin.typed(text).clean;"));
        assertTrue(source("HelperGroup.java").contains("GroupPasswordJoin.noteSetHere(group_identifier, password_set);"));
        final String dossier = source("AirGroupDossierActivity.java");
        assertTrue(dossier.contains("GroupListHolder.ask_leave(this, groupId, s.group.title,"));
        assertTrue(dossier.contains("getString(R.string.air_group_leave_note), leave);"));
        // KHANDAQ (GRP-19): the dossier's last action and its Delete go by the leave cases (GroupLeaveVectorsTest).
        assertTrue(dossier.contains("final GroupLeaveSteps.DossierEnd end = GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(s.left));"));
        assertTrue(dossier.contains("deleteSection.setVisibility(end == GroupLeaveSteps.DossierEnd.DELETE ? View.VISIBLE : View.GONE);"));
        assertTrue(dossier.contains("GroupListHolder.take_leave_step(groupId, step);"));
        assertTrue(dossier.contains("R.string.air_group_dossier_original_name_format"));
        final String holder = source("GroupListHolder.java");
        assertTrue(holder.contains("ask_leave(view.getContext(), f2.group_identifier, group_title_for_dialog(f2),"));
        // The question's answers and what each does are the leave cases' (GroupLeaveSteps).
        final int answers = holder.indexOf("for (final GroupLeaveSteps.Choice answer : GroupLeaveSteps.answers(ask))");
        final int verb = holder.indexOf("sheet.verbThen(context.getString(GroupLeaveSteps.answer(ask, answer)), true, () -> {");
        assertTrue(answers > 0 && verb > answers);
        assertTrue(holder.indexOf("take_leave_step(group_identifier, step);", verb) > verb);
        final int take = holder.indexOf("static void take_leave_step(");
        // KHANDAQ (MED-16, rules 2 and 3): its files stop before it is left, and a delete after it does not stop them
        // again (GroupLeaveStopTest).
        final String stop = "HelperMessageDelete.stopFilesOfLeftGroup(group_identifier);";
        assertTrue(take > 0 && holder.indexOf("if (step.leaves)\n        {\n            " + stop
                                              + "\n            leave_group(group_identifier);", take) > take
                   && holder.indexOf("if (step.deletes)\n        {\n"
                                     + "            delete_group_by_id(group_identifier, step.leaves);", take) > take);
        // A group left: no Notifications, no words of who gets a message, and it says so under its name (rule 2).
        assertTrue(dossier.contains("notificationsSection.setVisibility(s.left ? View.GONE : View.VISIBLE);"));
        assertTrue(dossier.contains("else if (writes && !s.left)"));
        final String panel = source("AirGroupPanel.java");
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): the words of the left bar unless a removal or a
        // ban says why (GroupModeration.leftWords).
        assertTrue(panel.contains("int leftWords = R.string.group_send_left_group;"));
        assertTrue(panel.contains("if (s.left)\n        {\n            return context.getString(s.leftWords);"));
        assertTrue(panel.contains("final String header = s.left ? activity.getString(s.leftWords)"));
    }

    private static String source(final String name) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found");
    }

    /** The English strings of the app, every values/*.xml, as Android reads their escapes. */
    private static Map<String, String> strings() throws Exception
    {
        final Map<String, String> out = new HashMap<>();
        File dir = new File("src/main/res/values");
        if (!dir.isDirectory())
        {
            dir = new File("app/src/main/res/values");
        }
        final java.util.regex.Pattern one = java.util.regex.Pattern.compile(
                "<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", java.util.regex.Pattern.DOTALL);
        final File[] files = dir.listFiles((d, n) -> n.endsWith(".xml"));
        assertTrue(files != null && files.length > 0);
        for (final File f : files)
        {
            final java.util.regex.Matcher m = one.matcher(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            while (m.find())
            {
                out.put(m.group(1), m.group(2).replace("\\'", "'").replace("\\\"", "\"").replace("&amp;", "&"));
            }
        }
        return out;
    }
}
