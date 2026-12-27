package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11.2026): a service line of a group names its members by their keys (GroupSystemLine). Each
 * name stands where its template has the placeholder, in every shipped language, between the isolates, as plain
 * words; the block a line is stored with is read strictly, and only from a line this device wrote (K-01).
 */
public class GroupSystemLineTest
{
    private static final String PERSON_A = "DFE8032B0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF012379E5";
    private static final String PERSON_C = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    /** The label of a member's key in English (strings_names.xml). */
    private static final String LABEL = "Member #%1$s";
    private static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static final Map<GroupSystemLine.Kind, String> TEMPLATE_NAMES = new EnumMap<>(GroupSystemLine.Kind.class);

    static
    {
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.JOINED, "group_sys_peer_joined");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.LEFT, "group_sys_peer_left");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.RENAMED, "group_sys_peer_renamed");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.NOW_MODERATOR, "group_sys_peer_now_moderator");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.NOW_MEMBER, "group_sys_peer_now_member");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.NOW_OBSERVER, "group_sys_peer_now_observer");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.PHOTO_CHANGED, "group_sys_peer_changed_photo");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.PHOTO_REMOVED, "group_sys_peer_removed_photo");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.LIST_HIDDEN, "group_sys_peer_hid_list");
        TEMPLATE_NAMES.put(GroupSystemLine.Kind.LIST_SHOWN, "group_sys_peer_showed_list");
    }

    // ---- where a name stands ----

    @Test
    public void each_name_stands_where_its_template_has_the_placeholder_in_every_language()
    {
        for (final String folder : LANGUAGES)
        {
            final Map<String, String> strings = strings(folder);
            final GroupSystemLine.Words words = words(strings);
            for (final GroupSystemLine.Kind kind : GroupSystemLine.Kind.values())
            {
                final String template = strings.get(TEMPLATE_NAMES.get(kind));
                assertNotNull(folder + " " + kind, template);
                final GroupSystemLine.Rendered line = GroupSystemLine.render(template, args(kind, PERSON_A, "Ample"), words);
                assertNotNull(folder + " " + kind, line);
                assertEquals(folder + " " + kind, 1, line.names.size());
                final GroupSystemLine.Name name = line.names.get(0);
                assertEquals(folder + " " + kind, "Ample", line.text.substring(name.start, name.end));
                assertEquals(PERSON_A, name.key);
                // The words before the name are the template's words before its placeholder, and the name is isolated.
                final int placeholder = template.indexOf("%1$s");
                assertEquals(folder + " " + kind, template.substring(0, placeholder), line.text.substring(0, name.start - 1));
                assertEquals(GroupSystemLine.FSI, line.text.charAt(name.start - 1));
                assertEquals(GroupSystemLine.PDI, line.text.charAt(name.end));
                assertFalse(folder + " " + kind, line.text.contains("%"));
            }
            // The way out of the group is the language's word, not toxcore's name.
            final GroupSystemLine.Rendered left = GroupSystemLine.render(strings.get("group_sys_peer_left"),
                    args(GroupSystemLine.Kind.LEFT, PERSON_A, "Ample"), words);
            assertTrue(folder, left.text.contains(strings.get("group_sys_exit_kick")));
            assertFalse(folder, left.text.contains("TOX_GROUP"));
        }
    }

    @Test
    public void a_right_to_left_line_keeps_a_latin_name_in_its_place()
    {
        final Map<String, String> arabic = strings("values-ar");
        final String template = arabic.get("group_sys_peer_now_observer");
        final GroupSystemLine.Rendered line = GroupSystemLine.render(template,
                args(GroupSystemLine.Kind.NOW_OBSERVER, PERSON_A, "Ample Bint Alp"), words(arabic));
        final GroupSystemLine.Name name = line.names.get(0);
        // In the middle of the Arabic words, after the first one: where the template has it, isolated from them.
        assertTrue(name.start > 1);
        assertEquals("Ample Bint Alp", line.text.substring(name.start, name.end));
        assertEquals(template.substring(template.indexOf("%1$s") + 4), line.text.substring(name.end + 1));
        // An Arabic name in a left-to-right line, the same.
        final GroupSystemLine.Rendered english = GroupSystemLine.render(strings("values").get("group_sys_peer_joined"),
                args(GroupSystemLine.Kind.JOINED, PERSON_A, "\u0623\u0645\u064A\u0646\u0629"), words(strings("values")));
        final GroupSystemLine.Name arabicName = english.names.get(0);
        assertEquals("\u0623\u0645\u064A\u0646\u0629", english.text.substring(arabicName.start, arabicName.end));
        assertEquals(" joined the group", english.text.substring(arabicName.end + 1));
    }

    @Test
    public void two_names_in_one_line_each_keep_their_own_member()
    {
        // A line of two members, its placeholders out of order, two members of one name, a name that is a word of it.
        final List<GroupSystemLine.Arg> args = Arrays.asList(GroupSystemLine.Arg.member(PERSON_A, "removed"),
                                                             GroupSystemLine.Arg.member(PERSON_C, "removed"));
        final GroupSystemLine.Rendered line = GroupSystemLine.render("%2$s removed %1$s", args, words(strings("values")));
        assertEquals(2, line.names.size());
        final GroupSystemLine.Name first = line.names.get(0);
        final GroupSystemLine.Name second = line.names.get(1);
        assertEquals(PERSON_C, first.key);
        assertEquals(PERSON_A, second.key);
        assertEquals(1, first.start);
        assertEquals("removed", line.text.substring(first.start, first.end));
        assertEquals("removed", line.text.substring(second.start, second.end));
        assertTrue(first.end < second.start);
        assertEquals(GroupSystemLine.FSI + "removed" + GroupSystemLine.PDI + " removed " + GroupSystemLine.FSI + "removed"
                     + GroupSystemLine.PDI, line.text);
        // Placeholders without positions take the arguments in order.
        final GroupSystemLine.Rendered plain = GroupSystemLine.render("%s and %s, 100%%", args, words(strings("values")));
        assertEquals(PERSON_A, plain.names.get(0).key);
        assertEquals(PERSON_C, plain.names.get(1).key);
        assertTrue(plain.text.endsWith(", 100%"));
    }

    @Test
    public void a_template_with_any_other_placeholder_is_not_drawn()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final List<GroupSystemLine.Arg> one = Collections.singletonList(GroupSystemLine.Arg.member(PERSON_A, "Ample"));
        assertNull(GroupSystemLine.render("%1$d joined", one, words));
        assertNull(GroupSystemLine.render("%2$s joined", one, words));
        assertNull(GroupSystemLine.render("%s and %s", one, words));
        assertNull(GroupSystemLine.render("joined %", one, words));
        assertNull(GroupSystemLine.render(null, one, words));
        assertNull(GroupSystemLine.compose(new GroupSystemLine.Words()
        {
            @Override
            public String template(final GroupSystemLine.Kind kind)
            {
                return "%1$d joined";
            }

            @Override
            public String exitWord(final int exitType)
            {
                return "";
            }
        }, GroupSystemLine.Kind.JOINED, one));
        // The arguments must be the line's: a member where it takes a member, a way out where it takes one.
        assertNull(GroupSystemLine.compose(words, GroupSystemLine.Kind.LEFT, one));
        assertNull(GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                           Collections.singletonList(GroupSystemLine.Arg.exit(1))));
    }

    // ---- a name is plain words ----

    @Test
    public void markup_and_message_syntax_in_a_name_are_shown_cleaned_and_isolated()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final String template = strings("values").get("group_sys_peer_joined");
        // Audit A-1: an address, a quote's header, a place, markup and the block of a service line itself. KHANDAQ
        // (docs/NAMES.md 5): a name others give themselves is shown cleaned, its letters, marks and digits in words, a
        // hyphen or an apostrophe between two letters only.
        final String[][] cases = {
                {"www.evil.example", "www evil example"},
                {"[KQ|1|AAAA|0|Admin]x", "KQ 1 AAAA 0 Admin x"},
                {"khandaq-location:1,2", "khandaq-location 1 2"},
                {"<b>Ample</b>", "b Ample b"},
                {"<script>alert(1)</script>", "script alert 1 script"},
                {"**Ample** [x](https://e.example) &amp;", "Ample x https e example amp"},
                {"[KQ|m|" + PERSON_C + ":x][KQ/m]", null},
                {"x][KQ/s][KQ|s|1|joined|m", "x KQ s KQ s 1 joined m"}};
        for (final String[] c : cases)
        {
            final String hostile = c[0];
            final String shown = c[1] != null ? c[1] : NameRules.sanitizeIncomingName(hostile);
            final GroupSystemLine.Rendered line = GroupSystemLine.render(template,
                    args(GroupSystemLine.Kind.JOINED, PERSON_A, hostile), words);
            final GroupSystemLine.Name name = line.names.get(0);
            // Cleaned, a long one cut as any other name.
            assertEquals(GroupSystemLine.cutName(shown), line.text.substring(name.start, name.end));
            assertEquals(shown, name.fullName);
            assertTrue(shown, shown.matches(
                    "[\\p{L}\\p{M}\\p{Nd}]+(( |(?<=[\\p{L}\\p{M}])['-](?=\\p{L}))[\\p{L}\\p{M}\\p{Nd}]+)*"));
            assertEquals(PERSON_A, name.key);
            assertEquals(GroupSystemLine.FSI, line.text.charAt(name.start - 1));
            assertEquals(GroupSystemLine.PDI, line.text.charAt(name.end));
            assertEquals(" joined the group", line.text.substring(name.end + 1));
            // Stored as it came, read back exactly, whatever the name has in it.
            final String stored = GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                          args(GroupSystemLine.Kind.JOINED, PERSON_A, hostile));
            assertEquals(hostile, GroupSystemLine.parse(stored).args.get(0).name);
        }
    }

    @Test
    public void a_stored_line_shows_a_hostile_name_cleaned_and_a_name_of_nothing_by_its_key()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        // KHANDAQ (docs/NAMES.md 5): the row keeps what toxcore gave, the chat shows what the rules leave of it.
        final String hostile = "\u202Egnp.exe\u200B<b>";
        final String stored = GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                      args(GroupSystemLine.Kind.JOINED, PERSON_A, hostile));
        assertEquals(hostile, GroupSystemLine.parse(stored).args.get(0).name);
        final GroupSystemLine.Rendered line = GroupSystemLine.renderRow(words, systemRow(stored));
        assertNotNull(line);
        final GroupSystemLine.Name name = line.names.get(0);
        assertEquals("gnp exe b", name.fullName);
        assertEquals("gnp exe b", line.text.substring(name.start, name.end));
        assertEquals(GroupSystemLine.FSI + "gnp exe b" + GroupSystemLine.PDI + " joined the group", line.text);
        assertEquals(PERSON_A, name.key);

        // KHANDAQ (docs/NAMES.md 5.2): nothing left of a name, a label or the bare end of the key an older line
        // stored: the label of the key the block keeps.
        for (final String nothing : new String[]{"", "\u202E\u200B\u0007", "-1", "Member #2379E5", "2379E5"})
        {
            final GroupSystemLine.Rendered labelled = GroupSystemLine.renderRow(words, systemRow(
                    GroupSystemLine.compose(words, GroupSystemLine.Kind.LEFT,
                                            args(GroupSystemLine.Kind.LEFT, PERSON_A, nothing))));
            assertNotNull(nothing, labelled);
            assertEquals(nothing, "Member #2379E5", labelled.names.get(0).fullName);
            assertEquals(PERSON_A, labelled.names.get(0).key);
        }
        // In the language the line is shown in.
        final GroupSystemLine.Words english = words(strings("values"));
        final GroupSystemLine.Words russian = new GroupSystemLine.Words()
        {
            @Override
            public String template(final GroupSystemLine.Kind kind)
            {
                return english.template(kind);
            }

            @Override
            public String exitWord(final int exitType)
            {
                return english.exitWord(exitType);
            }

            @Override
            public String memberLabelFormat()
            {
                return "\u0423\u0447\u0430\u0441\u0442\u043D\u0438\u043A #%1$s";
            }
        };
        assertEquals("\u0423\u0447\u0430\u0441\u0442\u043D\u0438\u043A #2379E5", GroupSystemLine.renderRow(
                russian, systemRow(GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                           args(GroupSystemLine.Kind.JOINED, PERSON_A, ""))))
                .names.get(0).fullName);
        // Without a key there is no label: the cleaned words, or nothing.
        assertEquals("Peer 3", GroupSystemLine.shownName("Peer 3", null, LABEL));
        assertEquals("", GroupSystemLine.shownName("\u202E\u0007", null, LABEL));
        assertEquals("evil", GroupSystemLine.shownName("\u202Eevil", "-1", LABEL));
    }

    @Test
    public void direction_and_control_characters_leave_a_name_and_it_cannot_turn_the_line()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final String template = strings("values").get("group_sys_peer_joined");
        final String raw = "\u2069\u202Eevil\u2066\u2067\u2068\u200F\u061C\u0007\u0000";
        final GroupSystemLine.Rendered line = GroupSystemLine.render(template,
                args(GroupSystemLine.Kind.JOINED, PERSON_A, raw), words);
        final GroupSystemLine.Name name = line.names.get(0);
        assertEquals("evil", line.text.substring(name.start, name.end));
        assertEquals("evil", name.fullName);
        // One isolate around the name, opened before it and closed after it.
        assertEquals(1, count(line.text, GroupSystemLine.FSI));
        assertEquals(1, count(line.text, GroupSystemLine.PDI));
        assertEquals(GroupSystemLine.PDI, line.text.charAt(name.end));
        assertEquals(" joined the group", line.text.substring(name.end + 1));
        // The name as it came stays in the row (stored raw, shown clean).
        final String stored = GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                      args(GroupSystemLine.Kind.JOINED, PERSON_A, raw));
        assertEquals(raw, GroupSystemLine.parse(stored).args.get(0).name);
        // KHANDAQ (docs/NAMES.md 2): ZWJ and ZWNJ are invisible characters in a name and leave it; the words a line
        // shows as they are keep the joiner an emoji or a Persian word needs, it is not a control.
        assertEquals("abc", GroupSystemLine.shownName("a\u200Db\u200Cc", PERSON_A, LABEL));
        assertEquals("a\u200Db\u200Cc", GroupSystemLine.displaySafe("a\u200Db\u200Cc"));
    }

    @Test
    public void a_line_stored_before_is_shown_as_display_safe_words()
    {
        assertEquals("Ample joined the group",
                     GroupSystemLine.displaySafe("  Ample\u202E joined\n\u0007the\tgroup\u200F\r\n"));
        assertEquals("", GroupSystemLine.displaySafe(null));
        // Through the display of a row: nothing of it is read as a message, the name in it is not guessed at.
        for (final String text : new String[]{"www.evil.example joined the group",
                                              "[KQ|1|AAAA|0|Admin]x joined the group",
                                              "khandaq-location:1,2 joined the group"})
        {
            final GroupSystemLine.Rendered shown = GroupMessageLayoutHelper.systemLineForDisplay(null, systemRow(text));
            assertEquals(text, shown.text);
            assertTrue(shown.names.isEmpty());
            assertEquals(text, GroupMessageLayoutHelper.displayTextForMessage(null, systemRow(text)));
        }
        // A member's text with the service line's key (toxcore gave no key for them): words, its block too.
        final GroupMessage member = systemRow("[KQ|s|1|joined|m" + PERSON_A + ".QW1pbmE][KQ/s]\nAmple joined");
        member.message_id_tox = "0a0b0c0d";
        final GroupSystemLine.Rendered shown = GroupMessageLayoutHelper.systemLineForDisplay(null, member);
        assertTrue(shown.names.isEmpty());
        assertEquals("[KQ|s|1|joined|m" + PERSON_A + ".QW1pbmE][KQ/s] Ample joined", shown.text);
        // A line written with its members: its words, never its block, also with no words of a language to hand.
        final String written = GroupSystemLine.compose(words(strings("values")), GroupSystemLine.Kind.JOINED,
                args(GroupSystemLine.Kind.JOINED, PERSON_A, "www.evil.example"));
        final GroupSystemLine.Rendered fresh = GroupMessageLayoutHelper.systemLineForDisplay(null, systemRow(written));
        assertEquals(GroupSystemLine.parse(written).shownWhenStored, fresh.text);
        assertFalse(fresh.text.contains("[KQ"));
        // Connection noise stays hidden.
        assertEquals("", GroupMessageLayoutHelper.systemLineForDisplay(null,
                systemRow("Ample left the group (TOX_GROUP_EXIT_TYPE_TIMEOUT)")).text);
    }

    @Test
    public void a_name_is_one_line_and_a_long_one_is_cut_inside_itself()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final String template = strings("values").get("group_sys_peer_joined");
        final GroupSystemLine.Rendered broken = GroupSystemLine.render(template,
                args(GroupSystemLine.Kind.JOINED, PERSON_A, "  Ample\nBint\r\nAlp\u2028 "), words);
        final GroupSystemLine.Name one = broken.names.get(0);
        assertEquals("Ample Bint Alp", broken.text.substring(one.start, one.end));

        final StringBuilder longName = new StringBuilder("Abd");
        for (int i = 1; i < 20; i++)
        {
            longName.append(" Abd");
        }
        // KHANDAQ (docs/NAMES.md 5): what the rules leave of the name, at most 64 characters, is what the line cuts.
        final String cleaned = NameRules.sanitizeIncomingName(longName.toString());
        assertTrue(cleaned, cleaned.length() > GroupSystemLine.NAME_MAX_CHARS);
        final GroupSystemLine.Rendered line = GroupSystemLine.render(template,
                args(GroupSystemLine.Kind.JOINED, PERSON_A, longName.toString()), words);
        final GroupSystemLine.Name name = line.names.get(0);
        final String shown = line.text.substring(name.start, name.end);
        assertTrue(shown.length() <= GroupSystemLine.NAME_MAX_CHARS);
        assertTrue(shown.endsWith(GroupSystemLine.NAME_CUT));
        assertTrue(cleaned.startsWith(shown.substring(0, shown.length() - 1)));
        // The cut is in the name: the isolate closes after it and the rest of the line is whole.
        assertEquals(" joined the group", line.text.substring(name.end + 1));
        // The full name stays for TalkBack.
        assertEquals(cleaned, name.fullName);
        // A cut never splits a character of two code units.
        final StringBuilder faces = new StringBuilder();
        for (int i = 0; i < 40; i++)
        {
            faces.append("\uD83D\uDE00");
        }
        final String cut = GroupSystemLine.cutName(faces.toString());
        assertFalse(Character.isHighSurrogate(cut.charAt(cut.length() - 2)));
    }

    // ---- stored and read ----

    @Test
    public void a_line_is_stored_with_its_members_and_read_back()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final String stored = GroupSystemLine.compose(words, GroupSystemLine.Kind.LEFT,
                Arrays.asList(GroupSystemLine.Arg.member(PERSON_A.toLowerCase(), "Ample|]\n[x]."),
                              GroupSystemLine.Arg.exit(ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value)));
        assertNotNull(stored);
        assertTrue(stored, stored.startsWith("[KQ|s|1|left|m" + PERSON_A + "."));
        final GroupSystemLine.Stored read = GroupSystemLine.parse(stored);
        assertNotNull(read);
        assertEquals(GroupSystemLine.Kind.LEFT, read.kind);
        assertEquals(PERSON_A, read.args.get(0).key);
        assertEquals("Ample|]\n[x].", read.args.get(0).name);
        assertEquals(ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value, read.args.get(1).exitType);
        // After the block, the line as it was shown: search and older readers find its words.
        assertTrue(read.shownWhenStored.contains("left the group (was removed)"));
        assertFalse(read.shownWhenStored.contains("[KQ"));

        // A member the group gave no key for is stored without one, and their name is words.
        final String keyless = GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                       args(GroupSystemLine.Kind.JOINED, null, "Ample"));
        assertTrue(keyless, keyless.startsWith("[KQ|s|1|joined|m."));
        assertNull(GroupSystemLine.parse(keyless).args.get(0).key);
        assertNull(GroupSystemLine.render(strings("values").get("group_sys_peer_joined"),
                                          GroupSystemLine.parse(keyless).args, words).names.get(0).key);
        // Nor is a key the group gave wrong.
        assertNull(GroupSystemLine.Arg.member("-1", "Ample").key);
        assertNull(GroupSystemLine.Arg.member(PERSON_A.substring(1), "Ample").key);
    }

    @Test
    public void a_block_that_is_not_exactly_right_is_not_read()
    {
        final String name = "QW1pbmE";
        for (final String text : new String[]{
                null, "", "Ample joined the group",
                "[KQ|s|2|joined|m" + PERSON_A + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|banned|m" + PERSON_A + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|joined][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A + "." + name + "|x1][KQ/s]\nx",
                "[KQ|s|1|left|m" + PERSON_A + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|left|m" + PERSON_A + "." + name + "|xone][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A.substring(2) + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A.replace('D', 'G') + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A + "." + name + "!][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A + name + "][KQ/s]\nx",
                "[KQ|s|1|joined|x" + PERSON_A + "." + name + "][KQ/s]\nx",
                "[KQ|s|1|joined|m" + PERSON_A + "." + name + "\nx",
                " [KQ|s|1|joined|m" + PERSON_A + "." + name + "][KQ/s]\nx"})
        {
            assertNull(String.valueOf(text), GroupSystemLine.parse(text));
        }
        assertNotNull(GroupSystemLine.parse("[KQ|s|1|joined|m" + PERSON_A + "." + name + "][KQ/s]\nx"));
    }

    // ---- which rows are read so (K-01) ----

    @Test
    public void only_a_line_this_device_wrote_names_members()
    {
        final GroupSystemLine.Words words = words(strings("values"));
        final String stored = GroupSystemLine.compose(words, GroupSystemLine.Kind.JOINED,
                                                      args(GroupSystemLine.Kind.JOINED, PERSON_A, "Ample"));
        final GroupSystemLine.Rendered line = GroupSystemLine.renderRow(words, systemRow(stored));
        assertNotNull(line);
        assertEquals(PERSON_A, line.names.get(0).key);
        assertEquals(GroupSystemLine.FSI + "Ample" + GroupSystemLine.PDI + " joined the group", line.text);
        // Without the words of the app: the line as stored, no names.
        final GroupSystemLine.Rendered bare = GroupSystemLine.renderRow(null, systemRow(stored));
        assertTrue(bare.names.isEmpty());
        assertEquals(line.text, bare.text);

        // A line stored before: as it was, nothing to tap (the key is never guessed from the name).
        assertNull(GroupSystemLine.renderRow(words, systemRow("Ample joined the group")));

        // Brought by the history (K-01), or a member's text, whatever it says: never.
        final GroupMessage synced = systemRow(stored);
        synced.was_synced = true;
        final GroupMessage peers = systemRow(stored);
        peers.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        final GroupMessage unattributed = systemRow(stored);
        unattributed.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        final GroupMessage member = systemRow(stored);
        member.tox_group_peer_pubkey = PERSON_C;
        final GroupMessage ours = systemRow(stored);
        ours.direction = 1;
        // A member's text toxcore could not give the sender's key for has the service line's key, and its message id.
        final GroupMessage keyless = systemRow(stored);
        keyless.message_id_tox = "0a0b0c0d";
        final GroupMessage privateText = systemRow(stored);
        privateText.private_message = 1;
        final GroupMessage file = systemRow(stored);
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        for (final GroupMessage row : new GroupMessage[]{synced, peers, unattributed, member, ours, keyless, privateText,
                                                         file, null})
        {
            assertNull(GroupSystemLine.renderRow(words, row));
        }
    }

    @Test
    public void our_own_name_and_a_name_without_a_key_do_not_open_a_member()
    {
        assertTrue(GroupSystemLine.opensMember(PERSON_A, PERSON_C));
        assertTrue(GroupSystemLine.opensMember(PERSON_A.toLowerCase(), null));
        assertFalse(GroupSystemLine.opensMember(PERSON_A, PERSON_A.toLowerCase()));
        assertFalse(GroupSystemLine.opensMember(PERSON_A, " " + PERSON_A + " "));
        assertFalse(GroupSystemLine.opensMember(null, PERSON_C));
        assertFalse(GroupSystemLine.opensMember("-1", PERSON_C));
        assertFalse(GroupSystemLine.opensMember("Ample", PERSON_C));
    }

    // ---- helpers ----

    private static int count(final String text, final char c)
    {
        int found = 0;
        for (int i = 0; i < text.length(); i++)
        {
            if (text.charAt(i) == c)
            {
                found++;
            }
        }
        return found;
    }

    private static List<GroupSystemLine.Arg> args(final GroupSystemLine.Kind kind, final String key, final String name)
    {
        final List<GroupSystemLine.Arg> args = new ArrayList<>();
        args.add(GroupSystemLine.Arg.member(key, name));
        if (kind == GroupSystemLine.Kind.LEFT)
        {
            args.add(GroupSystemLine.Arg.exit(ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value));
        }
        return args;
    }

    static GroupMessage systemRow(final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        m.direction = 0;
        m.tox_group_peername = "System";
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = "";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.group_identifier = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        m.text = text;
        return m;
    }

    /** The words of a language as the app has them, toxcore's ways out in its words as HelperGroup puts them. */
    static GroupSystemLine.Words words(final Map<String, String> strings)
    {
        return new GroupSystemLine.Words()
        {
            @Override
            public String template(final GroupSystemLine.Kind kind)
            {
                return strings.get(TEMPLATE_NAMES.get(kind));
            }

            @Override
            public String exitWord(final int exitType)
            {
                if (exitType == ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_KICK.value)
                {
                    return strings.get("group_sys_exit_kick");
                }
                if (exitType == ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value)
                {
                    return strings.get("group_sys_exit_quit");
                }
                return ToxVars.Tox_Group_Exit_Type.value_str(exitType);
            }
        };
    }

    /** The strings of a resource folder, unescaped as aapt does for these ones. */
    static Map<String, String> strings(final String folder)
    {
        final Map<String, String> out = new HashMap<>();
        try
        {
            File file = new File("src/main/res/" + folder + "/strings.xml");
            if (!file.isFile())
            {
                file = new File("app/src/main/res/" + folder + "/strings.xml");
            }
            final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                                                         .getElementsByTagName("string");
            for (int i = 0; i < nodes.getLength(); i++)
            {
                final Element element = (Element) nodes.item(i);
                out.put(element.getAttribute("name"), element.getTextContent().replace("\\'", "'").replace("\\\"", "\""));
            }
        }
        catch (Exception e)
        {
            throw new AssertionError(folder, e);
        }
        return out;
    }
}
