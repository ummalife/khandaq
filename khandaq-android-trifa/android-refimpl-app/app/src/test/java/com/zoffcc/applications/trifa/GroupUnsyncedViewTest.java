package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.ADD_FRIEND;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.BOT_INFO;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.HIDE;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.KICK;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MAKE_OBSERVER;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.MUTE;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.OPEN_CHAT;
import static com.zoffcc.applications.trifa.AirGroupMemberChoices.Choice.PRIVATE_MESSAGE;
import static com.zoffcc.applications.trifa.AirGroupModel.PRIVACY_PRIVATE;
import static com.zoffcc.applications.trifa.AirGroupModel.PRIVACY_PUBLIC;
import static com.zoffcc.applications.trifa.AirGroupModel.PRIVACY_UNKNOWN;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_FOUNDER;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_MODERATOR;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_USER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): before a group synced on this device (a join by its ID, or
 * an invitation taken, that no member answered yet) toxcore holds its defaults, public and a limit of 100, not the
 * group's settings. The dossier and the settings showed the key of a group by invitation only, Copy, the QR code and
 * "Open to anyone with the group key", and the limit 100. Now the privacy is not known then: no key, Who can join says
 * Connecting, the limit has no number; and what the row of the group keeps of its privacy is never that default. With
 * them, two parts of sections 7 and 8: What is this bot? on the member's own page, and the field of a group left.
 */
public class GroupUnsyncedViewTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_group_not_synced_has_no_privacy_whatever_toxcore_or_the_row_says()
    {
        // toxcore's default and the default stored at the join: before, the key of the group was shown.
        assertEquals(PRIVACY_UNKNOWN, AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PUBLIC, true));
        assertEquals(PRIVACY_UNKNOWN, AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_UNKNOWN, true));
        assertEquals(PRIVACY_UNKNOWN, AirGroupModel.privacyToShow(PRIVACY_PUBLIC, true, PRIVACY_PRIVATE, true));
        assertFalse(AirGroupModel.showsKey(AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PUBLIC, true)));
        // Synced, as before: toxcore's once connected, else the stored one first.
        assertEquals(PRIVACY_PRIVATE, AirGroupModel.privacyToShow(PRIVACY_PRIVATE, true, PRIVACY_PUBLIC, false));
        assertEquals(PRIVACY_PRIVATE, AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PRIVATE, false));
        assertEquals(PRIVACY_PUBLIC, AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PUBLIC, false));
        assertEquals(AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PRIVATE),
                     AirGroupModel.privacyToShow(PRIVACY_PUBLIC, false, PRIVACY_PRIVATE, false));
    }

    @Test
    public void the_row_never_keeps_the_default_of_a_group_not_synced()
    {
        // Not synced: the row keeps what it had; a new row keeps none.
        assertEquals(PRIVACY_PRIVATE, HelperGroup.privacy_to_store(false, PRIVACY_PUBLIC, PRIVACY_PRIVATE));
        assertEquals(PRIVACY_UNKNOWN, HelperGroup.privacy_to_store(false, PRIVACY_PUBLIC, PRIVACY_UNKNOWN));
        // Synced: toxcore's.
        assertEquals(PRIVACY_PRIVATE, HelperGroup.privacy_to_store(true, PRIVACY_PRIVATE, PRIVACY_PUBLIC));
        assertEquals(PRIVACY_PUBLIC, HelperGroup.privacy_to_store(true, PRIVACY_PUBLIC, PRIVACY_UNKNOWN));
    }

    @Test
    public void the_member_s_own_page_offers_what_is_this_bot_after_the_mute()
    {
        // KHANDAQ (GRP-02, section 7, rule 5): as the sheet, but Key and link; Hide comes with the mute.
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, ADD_FRIEND, MUTE, HIDE, BOT_INFO, MAKE_OBSERVER, KICK),
                     AirGroupMemberChoices.screen(member(false, false, true, ROLE_USER, ROLE_MODERATOR)));
        // A contact is no test client; a name of a person offers none.
        assertEquals(Arrays.asList(PRIVATE_MESSAGE, OPEN_CHAT, MUTE, HIDE),
                     AirGroupMemberChoices.screen(member(false, true, true, ROLE_USER, ROLE_USER)));
        final AirGroupMemberChoices.Member person = member(false, false, false, ROLE_USER, ROLE_FOUNDER);
        assertFalse(AirGroupMemberChoices.screen(person).contains(BOT_INFO));
        assertTrue(AirGroupMemberChoices.screen(member(true, false, true, ROLE_FOUNDER, ROLE_FOUNDER)).isEmpty());
    }

    /** A member toxcore lists, as the page reads them. */
    private static AirGroupMemberChoices.Member member(final boolean self, final boolean contact, final boolean botName,
                                                       final int role, final int selfRole)
    {
        final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
        m.self = self;
        m.contact = contact;
        m.botName = botName;
        m.listed = true;
        m.role = role;
        m.selfRole = selfRole;
        return m;
    }

    @Test
    public void the_screens_read_the_sync()
    {
        final String dossier = read(TRIFA + "AirGroupDossierActivity.java");
        assertTrue(dossier.contains("final boolean unsynced = AirGroupModel.privacyUnknownHere(groupNum >= 0,\n"
                                    + "                                                                  groupNum >= 0 && HelperGroup.group_synced(groupNum),\n"
                                    + "                                                                  left);"));
        assertTrue(dossier.contains("AirGroupModel.privacyToShow(toxPrivacy, group.groupConnected, storedPrivacy, unsynced);"));
        assertTrue(dossier.contains("(s.unsynced ? R.string.air_network_title_connecting : 0)"));
        // Copy and the QR code ask the same privacy as the key they show.
        assertTrue(dossier.contains("return s != null && AirGroupModel.showsKey(s.privacy);"));
        final String settings = read(TRIFA + "GroupInfoActivity.java");
        assertTrue(settings.contains("s.unsynced = !Boolean.TRUE.equals(ask(\"synced\", () -> HelperGroup.group_synced(num)));"));
        assertTrue(settings.contains("s.peerLimit = !s.unsynced && limit != null && limit > 0 ? limit : 0;"));
        final int connecting = settings.indexOf("if (s.unsynced)\n        {\n            // KHANDAQ (GRP-05, section 6, rule 6)");
        assertTrue(connecting > 0 && connecting < settings.indexOf("else if (s.founder() && s.extended)"));
        final String helper = read(TRIFA + "HelperGroup.java");
        assertTrue(helper.contains("final int privacy_state = privacy_to_store(synced_here, privacy_state_in, conf2.privacy_state);"));
        assertTrue(helper.contains("conf_new.privacy_state = privacy_to_store(synced_here, privacy_state_in, AirGroupModel.PRIVACY_UNKNOWN);"));
        // The menu of the group's row offers Copy group key as the dossier shows the key.
        final String rows = read(TRIFA + "AirRowActions.java");
        assertTrue(rows.contains("synced = HelperGroup.group_synced(num);"));
        assertTrue(rows.contains("final boolean unsynced = AirGroupModel.privacyUnknownHere(inTox, synced, !joined);"));
        assertTrue(rows.contains("row != null ? row.privacy_state : AirGroupModel.PRIVACY_UNKNOWN,\n"
                                 + "                                                        unsynced);"));
        // A friend who asks to be invited (M-01) is refused while the group's privacy is not known.
        assertTrue(helper.contains("if (!group_synced(group_num)\n"
                                   + "            || privacy_state != ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value)"));
        final String main = read(TRIFA + "MainActivity.java");
        final int guard = main.indexOf("if (HelperGroup.group_synced(new_group_num))\n            {\n"
                                       + "                update_group_in_db_privacy_state(group_identifier, new_privacy_state);");
        assertTrue(guard > 0);
        assertTrue(main.contains("update_group_in_db_privacy_state(group_identifier, tox_group_get_privacy_state(group_number));"));
    }

    @Test
    public void a_group_left_says_so_in_place_of_the_field_and_the_page_shows_the_bot()
    {
        final String panel = read(TRIFA + "AirGroupPanel.java");
        assertTrue(panel.contains("snapshot.left = HelperGroup.is_group_we_left(groupId);"));
        final int left = panel.indexOf(
                "if (GroupLeaveSteps.field(GroupLeaveSteps.State.listed(s.left)) == GroupLeaveSteps.Field.LEFT_BAR)\n        {");
        assertTrue(left > 0 && left < panel.indexOf("else if (writes)"));
        // KHANDAQ (GRP-33): "You left this group.", or why we are out of it (GroupModeration.leftWords).
        assertTrue(panel.indexOf("setText(readOnlyText, activity.getString(s.leftWords));", left) > left);
        final String page = read(TRIFA + "GroupPeerInfoActivity.java");
        assertTrue(page.contains("HelperGroup.is_automated_test_name(member.name)"));
        assertTrue(page.contains("row.setOnClickListener(v -> GroupMemberActions.showBotInfoDialog(this, peer_pubkey));"));
    }

    private static String read(final String path)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
