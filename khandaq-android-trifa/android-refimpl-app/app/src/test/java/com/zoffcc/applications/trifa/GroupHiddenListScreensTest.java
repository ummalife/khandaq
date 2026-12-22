package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 5 and 6): what a member who sees the list hidden is shown: the
 * rows of Members, in their order, with the old ones under their heading (rule 18); the @mentions of the founder, the
 * moderators and the authors (rule 21); no Add to contacts for the others (rule 22); and the words of the switch, the
 * note, the line under the list, the key's note and the two service lines in every language the app offers.
 */
public class GroupHiddenListScreensTest
{
    private static final long NOW = 1_765_843_200_000L;
    private static final String RES = "src/main/res";

    private static String key(final int value)
    {
        return String.format(Locale.ROOT, "%02X%062X", value, value);
    }

    private static final String SELF = key(0x01);
    private static final String FOUNDER = key(0x0F);
    private static final String MODERATOR = key(0x0E);
    private static final String ANN = key(0xA1);
    private static final String BOB = key(0xB2);
    private static final String OLD_MODERATOR = key(0x0D);
    private static final String OLD_USER = key(0xC3);

    private static AirGroupModel.Member member(final String key, final int role, final boolean self,
                                               final long lastSeenMs)
    {
        return new AirGroupModel.Member(key, key.substring(0, 4), role, !self, lastSeenMs, self);
    }

    /** A group of seven: you, its founder, a moderator, Ann and Bob, and a moderator and a member long gone. */
    private static AirGroupPanel.Snapshot group(final boolean hidden)
    {
        final List<AirGroupModel.Member> live = new ArrayList<>();
        live.add(member(FOUNDER, AirGroupModel.ROLE_FOUNDER, false, NOW));
        live.add(member(ANN, AirGroupModel.ROLE_USER, false, NOW));
        live.add(member(MODERATOR, AirGroupModel.ROLE_MODERATOR, false, NOW));
        live.add(member(BOB, AirGroupModel.ROLE_OBSERVER, false, NOW));
        final List<AirGroupModel.Member> known = new ArrayList<>();
        final long longAgo = NOW - 400L * 24 * 3600 * 1000;
        known.add(member(OLD_MODERATOR, AirGroupModel.ROLE_UNKNOWN, false, longAgo));
        known.add(member(OLD_USER, AirGroupModel.ROLE_UNKNOWN, false, longAgo));
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.PRIVACY_PRIVATE, true, NOW, member(SELF, AirGroupModel.ROLE_USER, true, NOW), live,
                known, Collections.<String>emptyList(), Collections.<String>emptyList(), 5L);
        final AirGroupPanel.Snapshot snapshot = new AirGroupPanel.Snapshot(
                "0123456789ABCDEF", "Neighbours", counts, AirGroupModel.ComposeRight.WRITE,
                AirModel.NetworkState.DIRECT, true);
        snapshot.listHidden = hidden;
        // The role last known: one shown as unknown while not seen is a moderator still by the one stored here.
        snapshot.managers = hidden ? new HashSet<>(Arrays.asList(FOUNDER, MODERATOR, OLD_MODERATOR))
                                   : Collections.<String>emptySet();
        return snapshot;
    }

    private static List<String> keys(final List<AirGroupModel.Member> members)
    {
        final List<String> keys = new ArrayList<>();
        for (final AirGroupModel.Member m : members)
        {
            keys.add(m.publicKey);
        }
        return keys;
    }

    @Test
    public void members_shows_the_founder_the_moderators_and_you_in_their_order_and_the_numbers_stay()
    {
        final AirGroupPanel.Snapshot shown = group(false);
        assertEquals(shown.members, AirGroupDossierActivity.listedMembers(shown, shown.members));

        final AirGroupPanel.Snapshot hidden = group(true);
        final List<String> all = keys(hidden.members);
        final List<String> listed = keys(AirGroupDossierActivity.listedMembers(hidden, hidden.members));
        final List<String> expected = new ArrayList<>(all);
        expected.retainAll(Arrays.asList(SELF, FOUNDER, MODERATOR, OLD_MODERATOR));
        assertEquals("the rows of MEMBERS.md, in their order, those the list shows", expected, listed);
        assertEquals(4, listed.size());
        // The part "Not seen for a long time" keeps its moderator, and its heading with them.
        assertEquals(Collections.singletonList(OLD_MODERATOR),
                     keys(AirGroupDossierActivity.listedMembers(hidden, hidden.counts.old)));
        assertEquals(7, hidden.members.size());

        // Nobody else but the founder and you: the old part has nobody under its heading.
        final AirGroupPanel.Snapshot few = group(true);
        few.managers = new HashSet<>(Collections.singletonList(FOUNDER));
        assertTrue(AirGroupDossierActivity.listedMembers(few, few.counts.old).isEmpty());
    }

    private static HelperGroup.GroupMemberDisplay display(final String key, final String name)
    {
        final HelperGroup.GroupMemberDisplay member = new HelperGroup.GroupMemberDisplay();
        member.pubkey = key.toLowerCase(Locale.ROOT);
        member.name = name;
        return member;
    }

    @Test
    public void the_mentions_offer_the_founder_the_moderators_and_the_authors_in_their_order()
    {
        final List<HelperGroup.GroupMemberDisplay> offered = Arrays.asList(
                display(ANN, "Ann"), display(FOUNDER, "Founder"), display(BOB, "Bob"), display(MODERATOR, "Moderator"),
                display(OLD_USER, "Old"));
        final Set<String> managers = new HashSet<>(Arrays.asList(FOUNDER, MODERATOR));
        final Set<String> authors = new HashSet<>(Collections.singletonList(BOB));
        final List<String> names = new ArrayList<>();
        for (final HelperGroup.GroupMemberDisplay m : GroupMentionInputController.mentionable(offered, managers,
                                                                                               authors))
        {
            names.add(m.name);
        }
        assertEquals(Arrays.asList("Founder", "Bob", "Moderator"), names);
        assertTrue(GroupMentionInputController.mentionable(offered, Collections.<String>emptySet(),
                                                           Collections.<String>emptySet()).isEmpty());
    }

    @Test
    public void no_add_to_contacts_for_a_member_the_list_hides_and_a_contact_stays_one()
    {
        final AirGroupMemberChoices.Member m = new AirGroupMemberChoices.Member();
        m.listed = true;
        m.key = true;
        m.role = AirGroupModel.ROLE_USER;
        m.selfRole = AirGroupModel.ROLE_USER;
        assertTrue(AirGroupMemberChoices.sheet(m).contains(AirGroupMemberChoices.Choice.ADD_FRIEND));
        m.hiddenByList = true;
        final List<AirGroupMemberChoices.Choice> sheet = AirGroupMemberChoices.sheet(m);
        assertFalse(sheet.contains(AirGroupMemberChoices.Choice.ADD_FRIEND));
        assertTrue("the rest as today", sheet.contains(AirGroupMemberChoices.Choice.PRIVATE_MESSAGE));
        assertTrue(sheet.contains(AirGroupMemberChoices.Choice.MUTE));
        m.contact = true;
        assertTrue(AirGroupMemberChoices.sheet(m).contains(AirGroupMemberChoices.Choice.OPEN_CHAT));
    }

    // ---- the words ----

    private static final String[] SCREEN = {"air_hidden_list_switch", "air_hidden_list_note", "air_hidden_list_offline",
                                            "air_hidden_list_others", "air_group_member_key_note_alone"};
    private static final String[] LINES = {"group_sys_peer_hid_list", "group_sys_peer_showed_list"};

    private static Map<String, String> strings(final File dir)
    {
        final Map<String, String> out = new HashMap<>();
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".xml"));
        assertNotNull(dir.getPath(), files);
        for (final File file : files)
        {
            try
            {
                final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                        .getElementsByTagName("string");
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Element e = (Element) nodes.item(i);
                    out.put(e.getAttribute("name"), e.getTextContent());
                }
            }
            catch (Exception e)
            {
                throw new AssertionError(file.getPath(), e);
            }
        }
        return out;
    }

    private static File res()
    {
        final File here = new File(RES);
        return here.isDirectory() ? here : new File("app/" + RES);
    }

    @Test
    public void the_english_words_are_the_contracts()
    {
        final Map<String, String> en = strings(new File(res(), "values"));
        assertEquals("Hide the member list", en.get("air_hidden_list_switch"));
        assertEquals("Members will see only the founder and moderators in the list. Members with an older version or"
                     + " another app will still see everyone. New members may see the list while no founder or"
                     + " moderator is online.", en.get("air_hidden_list_note"));
        assertEquals("The other members are hidden", en.get("air_hidden_list_others"));
        assertEquals("%1$s hid the member list", en.get("group_sys_peer_hid_list"));
        assertEquals("%1$s made the member list visible", en.get("group_sys_peer_showed_list"));
        assertEquals("This key is theirs in this group only and does not add them as a contact.",
                     en.get("air_group_member_key_note_alone"));
    }

    @Test
    public void every_language_has_the_words_of_the_hidden_list()
    {
        final File[] dirs = res().listFiles(
                (d, name) -> name.startsWith("values") && new File(d, name + "/strings_air_group_photo.xml").isFile());
        assertNotNull(dirs);
        final Map<String, String> en = strings(new File(res(), "values"));
        int languages = 0;
        for (final File dir : dirs)
        {
            final Map<String, String> s = strings(dir);
            final String folder = dir.getName();
            for (final String name : SCREEN)
            {
                final String text = s.get(name);
                assertNotNull(folder + " " + name, text);
                assertFalse(folder + " " + name, text.trim().isEmpty() || text.contains("%"));
                if (!"values".equals(folder))
                {
                    assertNotEquals(folder + " " + name, en.get(name), text);
                }
            }
            for (final String name : LINES)
            {
                final String text = s.get(name);
                assertNotNull(folder + " " + name, text);
                assertEquals(folder + " " + name, text.indexOf("%1$s"), text.lastIndexOf("%1$s"));
                assertTrue(folder + " " + name, text.contains("%1$s") && text.indexOf('%') == text.lastIndexOf('%'));
                assertFalse(folder + " " + name + ": no full stop, as the other service lines",
                            text.endsWith(".") || text.endsWith("。") || text.endsWith("۔"));
                if (!"values".equals(folder))
                {
                    assertNotEquals(folder + " " + name, en.get(name), text);
                }
            }
            assertNotEquals(folder, s.get("group_sys_peer_hid_list"), s.get("group_sys_peer_showed_list"));
            // The key's note without its last sentence, the one that points to Add to contacts.
            final String whole = s.get("air_group_member_key_note");
            final String alone = s.get("air_group_member_key_note_alone");
            assertTrue(folder, whole.startsWith(alone) && whole.length() > alone.length() + 1);
            languages++;
        }
        assertEquals("36 languages and English", 37, languages);
    }
}
