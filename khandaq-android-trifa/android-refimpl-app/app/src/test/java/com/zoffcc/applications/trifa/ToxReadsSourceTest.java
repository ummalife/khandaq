package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, docs/NETWORK.md rules 62 and 63): what the JNI library reads of toxcore in two calls, a size and
 * then a copy, each under toxcore's lock but not under one, while the tox thread's tox_iterate and the calls of other
 * threads change toxcore's state in between. jni-c-toxcore/test/run_tox_reads_test.sh runs the reads on a stand-in
 * toxcore whose state changes between the two (design/check.sh); this holds where the library reads them and how: no
 * array of it sized at run time by what toxcore said; the 11 texts in room for the most toxcore keeps of each, through
 * tox_text_read of tox_reads.h; the 4 lists and the save through the bounded calls that
 * patches/apply_khandaq_bounded_reads.py gives toxcore, in the build of each of the 4 ABIs; and no copy of a text, a
 * list or the save anywhere else in the library. The code is read without its comments.
 */
public class ToxReadsSourceTest
{
    private static final String JNI = "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c";
    private static final String READS = "khandaq-android-trifa/jni-c-toxcore/tox_reads.h";
    private static final String PATCH = "khandaq-android-trifa/patches/apply_khandaq_bounded_reads.py";
    private static final String DEPS = "khandaq-android-trifa/circle_scripts/deps.sh";
    private static final String WORKFLOW = ".github/workflows/android-native-so.yml";
    private static final String RUN = "khandaq-android-trifa/jni-c-toxcore/test/run_tox_reads_test.sh";
    private static final String CHECK = "design/check.sh";
    private static final String PREFIX = "Java_com_zoffcc_applications_trifa_MainActivity_";

    /** A text: its JNI function, the copy of toxcore's it reads, its kind in tox_reads.h, its room. */
    private static final String[][] TEXTS = {
            {"tox_1self_1get_1name", "tox_self_get_name", "TOX_TEXT_SELF_NAME", "TOX_MAX_NAME_LENGTH"},
            {"tox_1self_1get_1status_1message", "tox_self_get_status_message", "TOX_TEXT_SELF_STATUS",
             "TOX_MAX_STATUS_MESSAGE_LENGTH"},
            {"tox_1friend_1get_1name", "tox_friend_get_name", "TOX_TEXT_FRIEND_NAME", "TOX_MAX_NAME_LENGTH"},
            {"tox_1friend_1get_1status_1message", "tox_friend_get_status_message", "TOX_TEXT_FRIEND_STATUS",
             "TOX_MAX_STATUS_MESSAGE_LENGTH"},
            {"tox_1conference_1peer_1get_1name", "tox_conference_peer_get_name", "TOX_TEXT_CONFERENCE_PEER_NAME",
             "TOX_MAX_NAME_LENGTH"},
            {"tox_1conference_1offline_1peer_1get_1name", "tox_conference_offline_peer_get_name",
             "TOX_TEXT_CONFERENCE_OFFLINE_PEER_NAME", "TOX_MAX_NAME_LENGTH"},
            {"tox_1conference_1get_1title", "tox_conference_get_title", "TOX_TEXT_CONFERENCE_TITLE",
             "TOX_MAX_NAME_LENGTH"},
            {"tox_1group_1self_1get_1name", "tox_group_self_get_name", "TOX_TEXT_GROUP_SELF_NAME",
             "TOX_MAX_NAME_LENGTH"},
            {"tox_1group_1peer_1get_1name", "tox_group_peer_get_name", "TOX_TEXT_GROUP_PEER_NAME",
             "TOX_MAX_NAME_LENGTH"},
            {"tox_1group_1get_1name", "tox_group_get_name", "TOX_TEXT_GROUP_NAME", "TOX_GROUP_MAX_GROUP_NAME_LENGTH"},
            {"tox_1group_1get_1topic", "tox_group_get_topic", "TOX_TEXT_GROUP_TOPIC", "TOX_GROUP_MAX_TOPIC_LENGTH"},
    };

    /** A list: its JNI function, the copy of toxcore's it replaces, its kind in tox_reads.h, the bounded call. */
    private static final String[][] LISTS = {
            {"tox_1self_1get_1friend_1list", "tox_self_get_friend_list", "TOX_LIST_FRIENDS",
             "tox_khandaq_self_get_friend_list_bounded"},
            {"tox_1conference_1get_1chatlist", "tox_conference_get_chatlist", "TOX_LIST_CONFERENCES",
             "tox_khandaq_conference_get_chatlist_bounded"},
            {"tox_1group_1get_1grouplist", "tox_group_get_grouplist", "TOX_LIST_GROUPS",
             "tox_khandaq_group_get_grouplist_bounded"},
            {"tox_1group_1get_1peerlist", "tox_group_get_peerlist", "TOX_LIST_GROUP_PEERS",
             "tox_khandaq_group_get_peerlist_bounded"},
    };

    @Test
    public void no_array_of_the_library_is_sized_at_run_time_by_what_toxcore_said() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final Matcher array = Pattern.compile("(?m)^[ \\t]+(?:const[ \\t]+)?(?:unsigned[ \\t]+|struct[ \\t]+)?\\w+"
                                              + "[ \\t]+\\**(\\w+)\\[([^\\]\\n]+)\\][ \\t]*[;=]").matcher(c);
        final List<String> atRunTime = new ArrayList<>();
        final List<String> fromToxcore = new ArrayList<>();
        while (array.find())
        {
            final String bound = array.group(2);
            final List<String> names = runTimeNames(bound);
            if (names.isEmpty())
            {
                continue;
            }
            final String declared = array.group(1) + "[" + bound + "]";
            atRunTime.add(declared);
            // What the function sets those names to before the array: a call of toxcore's sizes it.
            final String before = c.substring(c.lastIndexOf("\n}\n", array.start()) + 1, array.start());
            boolean sized = bound.matches("(?s).*\\btox_\\w+\\s*\\(.*");
            for (final String name : names)
            {
                final Matcher set = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=(?!=)([^;]*);").matcher(before);
                while (set.find())
                {
                    sized |= set.group(1).matches("(?s).*\\btox_\\w+\\s*\\(.*");
                }
            }
            if (sized)
            {
                fromToxcore.add(declared);
            }
        }
        assertTrue("arrays sized by what toxcore said: " + fromToxcore, fromToxcore.isEmpty());
        // The search sees arrays sized at run time: the two of a fixed length that tox.h asks for (60301 bytes).
        assertEquals(atRunTime.toString(), 2, atRunTime.stream().filter("result_c[length]"::equals).count());
        assertEquals(2, count(c, "size_t length = 60301;"));
    }

    @Test
    public void the_texts_are_read_in_room_for_the_most_toxcore_keeps_until_their_size_holds() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final String h = ToxProfileKeyOnceTest.code(read(READS));
        assertEquals(1, count(c, "#include \"tox_reads.h\""));
        assertEquals(1, count(h, "#define TOX_READS 3"));
        for (final String[] text : TEXTS)
        {
            final String body = flat(function(c, PREFIX + text[0] + "("));
            final Matcher room = Pattern.compile("uint8_t (\\w+)\\[" + text[3] + "\\]; const long length = "
                                                 + "tox_text_read\\(&" + text[2] + ", tox_global, [^;]*, \\1, "
                                                 + "sizeof\\(\\1\\)\\);").matcher(body);
            assertTrue(text[0] + ": " + body, room.find());
            assertTrue(text[0] + ": " + body, body.contains("c_safe_string_from_java((char *)" + room.group(1)
                                                            + ", (size_t)length)"));
            // The size and the copy of the text are read in tox_reads.h alone, once each.
            final String kind = flat(between(h, "static const Tox_Text " + text[2] + " = {", "};"));
            assertTrue(kind, kind.contains("\"" + text[1] + "\""));
            assertEquals(text[1], 0, count(c, text[1] + "("));
            assertEquals(text[1], 1, count(h, text[1] + "("));
            assertEquals(text[1], 1, count(h, text[1] + "_size("));
        }
        // A read: a size beyond the room is not copied; the text is taken at the size it had before and after the
        // copy; else it is read again, TOX_READS reads at most, and then given up with a line in the log.
        final String read = flat(between(h, "static long tox_text_read(", "\n}\n"));
        final int beyond = read.indexOf("if (before > room)");
        final int copied = read.indexOf("if (!kind->copy(tox, a, b, text))");
        final int held = read.indexOf("if (after == before) { return (long)after; }");
        final int gaveUp = read.indexOf("dbg(0, \"%s:ERROR:its size changed in each of %d reads, not read\", "
                                        + "kind->what, TOX_READS);");
        assertTrue(read, read.contains("for (int i = 0; i < TOX_READS; i++)"));
        assertTrue(read, beyond > 0 && copied > beyond && held > copied && gaveUp > held);
    }

    @Test
    public void the_lists_and_the_save_are_read_through_the_bounded_calls_of_toxcore() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final String h = ToxProfileKeyOnceTest.code(read(READS));
        final String patch = read(PATCH);
        for (final String[] list : LISTS)
        {
            final String body = flat(function(c, PREFIX + list[0] + "("));
            assertTrue(list[0] + ": " + body, body.contains("= tox_list_read(&" + list[2] + ", tox_global, "));
            assertTrue(list[0] + ": " + body, body.contains("jlongArray result = tox_list_to_java(env, "));
            assertEquals(list[1], 0, count(c, list[1] + "("));
            assertEquals(list[3], 1, count(h, list[3] + "("));
            // Declared in tox.h and defined in tox.c.
            assertEquals(list[3], 2, count(patch, list[3] + "(const Tox *tox"));
        }
        // Into Java's array from memory of its own, not from an array on the stack, and no array of no array.
        final String java = flat(function(c, "static jlongArray tox_list_to_java("));
        assertTrue(java, java.contains("if (result == NULL) { return NULL; }"));
        assertTrue(java, java.contains("jlong *buffer = calloc((count > 0) ? count : 1, sizeof(jlong));"));
        assertEquals(0, count(c, "jlong buffer["));
        // The save of the profile and its export.
        for (final String save : new String[]{"void update_savedata_file(const Tox *tox,",
                                              "void export_savedata_file_unsecure(const Tox *tox,"})
        {
            final String body = flat(between(c, save, "\n}\n"));
            assertEquals(body, 1, count(body, "char *savedata = (char *)tox_savedata_read(tox, &size, &allocated);"));
        }
        assertEquals(0, count(c, "tox_get_savedata("));
        assertEquals(0, count(c, "tox_get_savedata_size("));
        assertEquals(2, count(h, "tox_khandaq_get_savedata_bounded("));
        assertEquals(2, count(patch, "tox_khandaq_get_savedata_bounded(const Tox *tox"));
        // A save read: written only into room for all of it, and never handed on empty. The buffer of a call that
        // wrote nothing into it goes with a plain free; the others hold the plaintext of the save, which their caller
        // wipes whole.
        final String save = flat(between(h, "static uint8_t *tox_savedata_read(", "\n}\n"));
        assertTrue(save, save.contains("for (int i = 0; i < TOX_READS && needed > 0; i++)"));
        assertTrue(save, save.contains("needed = tox_khandaq_get_savedata_bounded(tox, savedata, capacity); "
                                       + "if (needed > 0 && needed <= capacity) { *size = needed; "
                                       + "*allocated = capacity; return savedata; } free(savedata); }"));
        assertEquals(1, count(save, "free("));
        // A list read: its count first, then TOX_READS reads at most with room for what toxcore said last.
        final String read = flat(between(h, "static uint32_t *tox_list_read(", "\n}\n"));
        assertTrue(read, read.contains("if (!kind->read(tox, a, NULL, 0, &needed))"));
        assertTrue(read, read.contains("for (int i = 0; i < TOX_READS; i++) { const uint32_t capacity = needed;"));
        assertTrue(read, read.contains("if (needed <= capacity) { *count = needed; return list; }"));
        assertTrue(read, read.contains("dbg(0, \"%s:ERROR:it grew in each of %d reads, not read\", kind->what, "
                                       + "TOX_READS);"));
    }

    @Test
    public void every_abi_builds_its_toxcore_with_the_bounded_calls() throws IOException
    {
        final String deps = read(DEPS);
        final String run = "cd \"$_s_\"/c-toxcore && python3 /root/work/patches/apply_khandaq_bounded_reads.py "
                           + "toxcore || exit 1 ; cd \"$_s_\"";
        assertEquals(4, count(deps, run));
        assertEquals(4, count(deps, "apply_khandaq_bounded_reads.py"));
        // In the build of each ABI, after the DHT save, the last patch of toxcore before it.
        int from = 0;
        for (int abi = 0; abi < 4; abi++)
        {
            final int previous = deps.indexOf("apply_khandaq_dht_save.py toxcore || exit 1", from);
            final int bounded = deps.indexOf(run, from);
            final int next = deps.indexOf("apply_khandaq_dht_save.py toxcore || exit 1", previous + 1);
            assertTrue("ABI " + abi, previous >= 0 && bounded > previous && (next < 0 ? abi == 3 : next > bounded));
            from = bounded + 1;
        }
        final String workflow = read(WORKFLOW);
        assertTrue(workflow, workflow.contains("bounded_sites=$(grep -c apply_khandaq_bounded_reads.py "
                                               + "/root/work/circle_scripts/deps.sh)"));
        assertTrue(workflow, workflow.contains("[ \"$bounded_sites\" -eq 4 ]"));
        assertTrue(workflow, workflow.contains("for g in toxcore/tox.h toxcore/tox.c; do\n"
                                               + "              if grep -q 'KHANDAQ (task 48, bounded reads' "
                                               + "\"$tree/$g\"; then"));
    }

    @Test
    public void the_c_test_of_the_reads_runs_with_the_design_checks() throws IOException
    {
        assertEquals(1, count(read(CHECK),
                              "bash \"$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_tox_reads_test.sh\""));
        final String run = read(RUN);
        assertTrue(run, run.contains("SANITIZE=\"-fsanitize=address,undefined -fno-sanitize-recover=undefined"));
        // Each function the reads are in, taken out of jni-c-toxcore.c as it is.
        for (final String[] place : TEXTS)
        {
            assertEquals(place[0], 1, words(run, PREFIX + place[0]));
        }
        for (final String[] place : LISTS)
        {
            assertEquals(place[0], 1, words(run, PREFIX + place[0]));
        }
        assertEquals(1, words(run, "update_savedata_file"));
        assertEquals(1, words(run, "export_savedata_file_unsecure"));
    }

    /** The names a bound reads at run time: those not in capitals, outside sizeof. */
    private static List<String> runTimeNames(final String bound)
    {
        final List<String> names = new ArrayList<>();
        final Matcher name = Pattern.compile("\\b[A-Za-z_]\\w*\\b").matcher(bound.replaceAll("sizeof\\s*\\([^)]*\\)",
                                                                                              " "));
        while (name.find())
        {
            if (!name.group().equals(name.group().toUpperCase()))
            {
                names.add(name.group());
            }
        }
        return names;
    }

    /** A function of the library, from the line that opens it to its closing brace. */
    private static String function(final String code, final String opening)
    {
        assertEquals(opening, 1, count(code, opening));
        return between(code, opening, "\n}\n");
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    /** How often a name stands in the text as a word of its own. */
    private static int words(final String text, final String name)
    {
        final Matcher m = Pattern.compile("(?<!\\w)" + Pattern.quote(name) + "(?!\\w)").matcher(text);
        int found = 0;
        while (m.find())
        {
            found++;
        }
        return found;
    }

    private static int count(final String text, final String part)
    {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    private static String between(final String text, final String start, final String end)
    {
        final int from = text.indexOf(start);
        assertTrue(start, from >= 0);
        final int to = text.indexOf(end, from);
        assertTrue(start, to > from);
        return text.substring(from, to + end.length());
    }

    private static String read(final String relative) throws IOException
    {
        return new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(relative).toPath()),
                          StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
