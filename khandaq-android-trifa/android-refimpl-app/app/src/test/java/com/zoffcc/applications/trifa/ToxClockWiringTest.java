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
 * KHANDAQ (NET-09, docs/NETWORK.md rule 65): toxcore's clock counts the time the device sleeps. The clock is
 * jni-c-toxcore/boot_clock.h, run on clocks of its test by jni-c-toxcore/test/run_boot_clock_test.sh (design/check.sh);
 * this holds that create_tox hands it to toxcore before each of its tox_new, and that the header of Tox_System is
 * where the native library is built against it, for each ABI.
 */
public class ToxClockWiringTest
{
    private static final String JNI = "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c";
    private static final String DEPS = "khandaq-android-trifa/circle_scripts/deps.sh";
    private static final String CHECK = "design/check.sh";

    private static final String SYSTEM = "    Tox_System khandaq_system = tox_default_system();\n"
                                         + "    khandaq_system.mono_time_callback = khandaq_boot_clock_ms;\n"
                                         + "    khandaq_system.mono_time_user_data = NULL;\n"
                                         + "    options.operating_system = &khandaq_system;\n"
                                         // Once a start, whether the kernel reads CLOCK_BOOTTIME.
                                         + "    dbg(2, \"create_tox:toxcore clock counts the sleep=%d\", "
                                         + "khandaq_boot_clock_counts_sleep());\n";

    /** How deps.sh installs what it built, toxcore among it. */
    private static final String INSTALL = "\ncd \"$_BLD_\";make install\n";

    /** Where deps.sh installs toxcore for an ABI: its prefix, as configure and the build of the library read it. */
    private static final Pattern PREFIX = Pattern.compile("--prefix=(\\S+) \\\\\n");

    @Test
    public void create_tox_hands_toxcore_the_clock_before_each_tox_new() throws IOException
    {
        final String c = read(JNI);
        assertEquals(1, count(c, "#include <tox/tox_private.h>\n"));
        assertEquals(1, count(c, "#include \"boot_clock.h\"\n"));
        final String create = between(c, "Tox *create_tox(", "\n}\n");
        // In the body of create_tox itself, after the defaults and before every tox_new, toxcore's own and toxutil's.
        final int defaults = create.indexOf("    tox_options_default(&options);\n");
        final int system = create.indexOf(SYSTEM);
        assertTrue(create, defaults > 0 && system > defaults);
        int news = 0;
        for (final String call : new String[]{"tox_new(", "tox_utils_new("})
        {
            for (int at = create.indexOf(call); at >= 0; at = create.indexOf(call, at + 1))
            {
                assertTrue(call + " at " + at, at > system);
                news++;
            }
        }
        assertEquals("the three tox_new and their toxutil forms", 6, news);
        // Nothing sets the options again, or another system, once the clock is in them.
        assertEquals(1, count(c, "options.operating_system"));
        assertEquals(1, count(c, "tox_options_default(&options);"));
        assertEquals(1, count(create, "CLEAR(options);"));
        assertTrue(create, create.indexOf("CLEAR(options);") < defaults);
        assertEquals(1, count(c, "khandaq_boot_clock_ms"));
        assertEquals(1, count(c, "khandaq_boot_clock_counts_sleep"));
    }

    @Test
    public void the_header_of_tox_system_is_installed_where_the_native_library_reads_it_for_each_abi()
            throws IOException
    {
        final String deps = read(DEPS);
        final List<Integer> installs = indexes(deps, INSTALL);
        final List<Integer> libraries = indexes(deps, "    jni-c-toxcore.c -o libjni-c-toxcore.so \\\n");
        assertEquals(4, libraries.size());
        int copies = 0;
        for (int abi = 0; abi < libraries.size(); abi++)
        {
            final int library = libraries.get(abi);
            final int start = abi == 0 ? 0 : libraries.get(abi - 1);
            // The last make install before the library of the ABI is toxcore's: the copy comes right after it.
            int install = -1;
            for (final int at : installs)
            {
                if (at > start && at < library)
                {
                    install = at;
                }
            }
            assertTrue("ABI " + abi, install > 0);
            final String steps = deps.substring(start, install);
            final Matcher prefix = PREFIX.matcher(steps);
            String last = null;
            while (prefix.find())
            {
                last = prefix.group(1);
            }
            assertTrue("ABI " + abi, last != null);
            // Right after toxcore's make install, with nothing but comments between, into its prefix.
            final String copy = "cp -av \"$_s_\"/c-toxcore/toxcore/tox_private.h " + last + "/include/tox/ || exit 1\n";
            final int at = deps.indexOf(copy, install);
            assertTrue("ABI " + abi + ": " + copy, at > install && at < library);
            for (final String line : deps.substring(install + INSTALL.length(), at).split("\n"))
            {
                assertTrue("ABI " + abi + ": " + line, line.isEmpty() || line.startsWith("#"));
            }
            // The library reads the headers from there.
            final String build = deps.substring(install, library + 400);
            assertTrue("ABI " + abi, build.contains("-std=gnu99 -I" + last + "/include \\\n"));
            copies++;
        }
        assertEquals(4, copies);
        assertEquals(4, count(deps, "c-toxcore/toxcore/tox_private.h"));
    }

    @Test
    public void the_c_test_of_the_clock_runs_with_the_design_checks() throws IOException
    {
        assertEquals(1, count(read(CHECK),
                              "bash \"$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_boot_clock_test.sh\""));
        final String run = read("khandaq-android-trifa/jni-c-toxcore/test/run_boot_clock_test.sh");
        assertTrue(run, run.contains("-Wall -Wextra -Werror") && run.contains("boot_clock_test.c"));
        final String test = read("khandaq-android-trifa/jni-c-toxcore/test/boot_clock_test.c");
        assertTrue(test, test.contains("#define KHANDAQ_CLOCK_GETTIME test_clock_gettime\n"
                                       + "#include \"../boot_clock.h\""));
    }

    private static List<Integer> indexes(final String text, final String part)
    {
        final List<Integer> found = new ArrayList<>();
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            found.add(at);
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
