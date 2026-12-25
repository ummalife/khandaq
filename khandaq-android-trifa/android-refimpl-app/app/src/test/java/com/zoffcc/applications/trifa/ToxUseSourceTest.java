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
 * KHANDAQ (task 48, docs/NETWORK.md rule 64): tox_kill freed the tox instance, its ToxAV and the coders of a group's
 * video and audio while a call of another thread was still in toxcore with them, and a call after it gave toxcore a
 * NULL that it never checks. jni-c-toxcore/test/run_tox_use_test.sh runs all of jni-c-toxcore.c on stand-ins of
 * toxcore whose instances are never freed, only marked (design/check.sh): a call under way when tox_kill begins, one
 * held between its second read and its use, one held between its first read and its count, 8 threads through
 * tox_kill, one that hangs, and each of the functions of tox_use_wrappers.txt once tox_kill has run. This holds how the
 * library takes them: through tox_use.h alone, each take read, then counted with the pointer read again and used only
 * when both reads found it, and followed by its check for NULL, every atomic of it sequentially consistent (the count
 * and the second read, the exchange and the wait, are each a write followed by a read of another variable, which only
 * that order keeps from passing each other); the flag of ToxAV that tox_kill clears first while the calls of ToxAV
 * check it, read and written by such atomics alone; tox_kill frees only when no call that took them is under way and
 * says so in the log otherwise; init gives them to the calls once each is made. The code is read without its comments.
 */
public class ToxUseSourceTest
{
    private static final String JNI = "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c";
    private static final String USE = "khandaq-android-trifa/jni-c-toxcore/tox_use.h";
    private static final String TEST = "khandaq-android-trifa/jni-c-toxcore/test/";
    private static final String CHECK = "design/check.sh";
    private static final String PREFIX = "Java_com_zoffcc_applications_trifa_MainActivity_";
    private static final String[] FOUR = {"tox_global", "tox_av_global", "tox_av_ngc_vcoders_global",
                                          "tox_av_ngc_acoders_global"};
    /** The take of each of the four: its function, the type it gives and the name of what it read. */
    private static final String[][] TAKES = {{"tox_use_tox", "Tox", "tox"}, {"tox_use_av", "ToxAV", "av"},
                                             {"tox_use_vcoders", "void", "vcoders"},
                                             {"tox_use_acoders", "void", "acoders"}};
    /** The orders weaker than sequentially consistent, in C11's names and in those of the builtins. */
    private static final String[] WEAKER = {"memory_order_relaxed", "memory_order_consume", "memory_order_acquire",
                                            "memory_order_release", "memory_order_acq_rel", "__ATOMIC_RELAXED",
                                            "__ATOMIC_CONSUME", "__ATOMIC_ACQUIRE", "__ATOMIC_RELEASE",
                                            "__ATOMIC_ACQ_REL", "_explicit("};
    private static final Pattern TAKE = Pattern.compile("TOX_TAKE(_AV|_VCODERS|_ACODERS)?\\((\\w+)\\);");
    /** The brace that opens a function of the library, and the one that closes it: each on a line of its own. */
    private static final Pattern OPENS = Pattern.compile("(?m)^\\{[ \\t]*$");
    private static final Pattern CLOSES = Pattern.compile("(?m)^\\}[ \\t]*$");

    @Test
    public void the_instance_its_toxav_and_the_coders_are_taken_through_tox_use_h_alone() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final String h = ToxProfileKeyOnceTest.code(read(USE));
        assertEquals(1, count(c, "#include \"tox_use.h\""));
        assertTrue(c.indexOf("#include \"tox_use.h\"") > c.indexOf("#include <tox/toxav.h>"));
        for (final String name : FOUR)
        {
            assertEquals(name, 0, words(c, name));
            // Declared, read twice in its take, set by init and taken away by tox_kill: nowhere else.
            assertEquals(name, 5, words(h, name));
            assertEquals(name, 1, count(h, " *" + name + " = NULL;"));
            assertEquals(name, 2, count(h, "__atomic_load_n(&" + name + ", __ATOMIC_SEQ_CST)"));
            assertEquals(name, 1, count(h, "__atomic_store_n(&" + name + ", "));
            assertEquals(name, 1, count(h, "__atomic_exchange_n(&" + name + ", NULL, __ATOMIC_SEQ_CST)"));
        }
    }

    @Test
    public void each_take_reads_counts_and_reads_again_and_is_checked_before_its_use() throws IOException
    {
        final String h = flat(ToxProfileKeyOnceTest.code(read(USE)));
        assertTrue(h, h.contains("#define TOX_USE_COUNTED int TOX_USE_CALL __attribute__((cleanup(tox_use_end))) = 0"));
        assertTrue(h, h.contains("#define TOX_TAKE(tox) TOX_USE_COUNTED; Tox *const tox = tox_use_tox(&TOX_USE_CALL)"));
        assertTrue(h, h.contains("#define TOX_TAKE_AV(av) TOX_USE_COUNTED; ToxAV *const av = "
                                 + "tox_use_av(&TOX_USE_CALL)"));
        assertTrue(h, h.contains("#define TOX_TAKE_VCODERS(vcoders) TOX_USE_COUNTED; void *const vcoders = "
                                 + "tox_use_vcoders(&TOX_USE_CALL)"));
        assertTrue(h, h.contains("#define TOX_TAKE_ACODERS(acoders) TOX_USE_COUNTED; void *const acoders = "
                                 + "tox_use_acoders(&TOX_USE_CALL)"));
        // Counted in once, by a take that found one, and out once, at the end of its call.
        assertEquals(1, count(h, "__atomic_add_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST)"));
        assertEquals(1, count(h, "__atomic_sub_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST)"));
        assertTrue(h, h.contains("static inline void tox_use_count(int *counted) { "
                                 + "(void)__atomic_add_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST); *counted = 1; }"));
        assertTrue(h, h.contains("static inline void tox_use_end(int *counted) { if (*counted) { "
                                 + "(void)__atomic_sub_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST); } }"));
        // Each take: its first read, nothing counted when it found nothing; its count; its second read, which must find
        // the same, or the call returns, which counts it out; only then what it read.
        for (int i = 0; i < FOUR.length; i++)
        {
            final String fn = TAKES[i][0];
            final String v = TAKES[i][2];
            final String load = "__atomic_load_n(&" + FOUR[i] + ", __ATOMIC_SEQ_CST)";
            final String take = between(h, "static inline " + TAKES[i][1] + " *" + fn + "(int *counted) {",
                                        "return " + v + "; }");
            final int first = take.indexOf(TAKES[i][1] + " *const " + v + " = " + load + ";");
            final int none = take.indexOf("if (" + v + " == NULL) { return NULL; }");
            final int counted = take.indexOf("tox_use_count(counted);");
            final int again = take.indexOf("if (" + load + " != " + v + ") { return NULL; }");
            final int gives = take.indexOf("return " + v + ";");
            assertTrue(fn + ": " + take, first > 0 && none > first && counted > none && again > counted
                                         && gives > again);
            assertEquals(fn, 1, count(take, "tox_use_count("));
            assertEquals(fn, 2, count(take, load));
        }
        // Every take of the library, then at once its check, which returns.
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final Matcher take = TAKE.matcher(c);
        int takes = 0;
        while (take.find())
        {
            takes++;
            final String var = Pattern.quote(take.group(2));
            final Matcher check = Pattern.compile("\\s*if\\s*\\(\\s*(?:" + var + "\\s*==\\s*NULL|!\\s*" + var
                                                  + ")\\s*\\)\\s*\\{[^{}]*?\\breturn\\b[^;]*;\\s*\\}")
                                         .matcher(c.substring(take.end()));
            assertTrue(take.group() + " at " + take.start(), check.lookingAt());
        }
        assertEquals(takes, count(c, "TOX_TAKE"));
        // The functions that take one, each in the list the C test calls once tox_kill has run, and no other.
        final List<String> listed = listed();
        final List<String> taking = new ArrayList<>();
        for (final String body : bodies(c))
        {
            if (body.contains("TOX_TAKE"))
            {
                taking.add(body);
            }
        }
        assertEquals(listed.toString(), taking.size(), listed.size());
        for (final String name : listed)
        {
            final String wrapper = definition(c, PREFIX + name);
            final String body = wrapper != null ? wrapper : definition(c, name);
            assertTrue(name, body != null && body.contains("TOX_TAKE"));
        }
    }

    @Test
    public void every_atomic_of_tox_use_h_is_sequentially_consistent() throws IOException
    {
        final String h = ToxProfileKeyOnceTest.code(read(USE));
        for (final String weaker : WEAKER)
        {
            assertEquals(weaker, 0, count(h, weaker));
        }
        // Each builtin names its order last, and it is always the sequentially consistent one.
        final int atomics = count(h, "__atomic_");
        assertTrue(h, atomics > 0);
        assertEquals(atomics, count(flat(h), ", __ATOMIC_SEQ_CST)"));
        assertEquals(0, count(h, "<stdatomic.h>"));
    }

    @Test
    public void the_flag_of_toxav_is_read_and_written_atomically_alone() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        // tox_kill clears it first, while the calls of ToxAV of other threads check it: as a plain bool, a data race.
        assertEquals(1, count(c, "\nbool global_toxav_valid = false;\n"));
        final int loads = count(c, "__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST)");
        final int stores = count(c, "__atomic_store_n(&global_toxav_valid, false, __ATOMIC_SEQ_CST);")
                           + count(c, "__atomic_store_n(&global_toxav_valid, true, __ATOMIC_SEQ_CST);");
        assertTrue(loads + " loads, " + stores + " stores", loads > 0 && stores > 0);
        assertEquals(1 + loads + stores, words(c, "global_toxav_valid"));
        final String kill = flat(between(c, "void Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(",
                                         "\n}\n"));
        assertTrue(kill, kill.contains("thiz) { __atomic_store_n(&global_toxav_valid, false, __ATOMIC_SEQ_CST); "));
    }

    @Test
    public void tox_kill_frees_them_only_when_no_call_that_took_them_is_under_way() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final String kill = flat(between(c, "void Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(",
                                         "\n}\n"));
        final int joined = kill.lastIndexOf("pthread_join(tid[2], NULL);");
        final int retire = kill.indexOf("if (tox_use_retire(&tox, &av, &vcoders, &acoders, &under_way, &waited_ms)) {");
        final String freed = "dbg(2, \"tox_kill:no call under way after %ld ms\", waited_ms); "
                             + "toxav_ngc_video_kill(vcoders); toxav_ngc_audio_kill(acoders); toxav_kill(av); "
                             + "#ifdef TOX_HAVE_TOXUTIL tox_utils_kill(tox); #else tox_kill(tox); #endif "
                             + "pthread_mutex_destroy(&group_audio___mutex); } else { dbg(0, \"tox_kill:ERROR:%d "
                             + "calls still under way after %ld ms, toxcore not freed\", under_way, waited_ms); } "
                             + "savedata_key_forget();";
        assertTrue(kill, joined > 0 && retire > joined && kill.indexOf(freed) > retire);
        // Freed nowhere else.
        for (final String call : new String[]{"tox_kill(", "tox_utils_kill(", "toxav_kill(", "toxav_ngc_video_kill(",
                                              "toxav_ngc_audio_kill("})
        {
            assertEquals(call, 1, words(c, call));
        }
        // The wait: all four taken away first, then until no call is under way, TOX_USE_WAIT_MS at most.
        final String h = ToxProfileKeyOnceTest.code(read(USE));
        assertEquals(1, count(h, "#define TOX_USE_WAIT_MS 2000"));
        final String wait = flat(between(h, "static inline bool tox_use_retire(", "\n}\n"));
        final int last = wait.indexOf("*acoders = __atomic_exchange_n(&tox_av_ngc_acoders_global, NULL, "
                                      + "__ATOMIC_SEQ_CST);");
        final int loop = wait.indexOf("for (;;) { const int calls = __atomic_load_n(&tox_use_calls, __ATOMIC_SEQ_CST);");
        final int none = wait.indexOf("if (calls == 0) { *under_way = 0; *waited_ms = waited; return true; }");
        final int gaveUp = wait.indexOf("if (waited >= TOX_USE_WAIT_MS) { *under_way = calls; *waited_ms = waited; "
                                        + "return false; }");
        assertTrue(wait, last > 0 && loop > last && none > loop && gaveUp > none);
    }

    @Test
    public void init_gives_the_calls_each_once_it_is_made() throws IOException
    {
        final String c = ToxProfileKeyOnceTest.code(read(JNI));
        final String init = flat(between(c, "void Java_com_zoffcc_applications_trifa_MainActivity_init__real(",
                                         "\n}\n"));
        final int made = init.indexOf("Tox *const tox = create_tox(");
        final int failed = init.indexOf("if(tox == NULL) {");
        final int published = init.indexOf("tox_use_publish_tox(tox);");
        assertTrue(init, made > 0 && failed > made && published > init.indexOf("return; }", failed));
        assertTrue(init, init.indexOf("ToxAV *const av = toxav_new(tox, &rc); tox_use_publish_av(av);") > published);
        assertTrue(init, init.indexOf("tox_use_publish_coders(toxav_ngc_video_init(") > published);
        for (final String publish : new String[]{"tox_use_publish_tox(", "tox_use_publish_av(",
                                                 "tox_use_publish_coders("})
        {
            assertEquals(publish, 1, count(c, publish));
        }
    }

    @Test
    public void the_c_test_of_the_stop_runs_with_the_design_checks() throws IOException
    {
        assertEquals(1, count(read(CHECK),
                              "bash \"$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_tox_use_test.sh\""));
        final String run = read(TEST + "run_tox_use_test.sh");
        assertTrue(run, run.contains("gen_tox_use.py\" stubs") && run.contains("gen_tox_use.py\" calls"));
        assertTrue(run, run.contains("\"$HERE/tox_use_wrappers.txt\""));
        assertTrue(run, run.contains("apply_khandaq_bounded_reads.py"));
        final String test = read(TEST + "tox_use_test.c");
        assertTrue(test, test.contains("#include <jni-c-toxcore.c>"));
        assertTrue(test, test.contains("#define TOX_USE_TEST_PAUSE() tox_use_test_pause()"));
        assertTrue(test, test.contains("#define TOX_USE_TEST_PAUSE_UNCOUNTED() tox_use_test_pause_uncounted()"));
        for (final String name : new String[]{"under way", "counted", "uncounted", "through", "hangs", "peer list",
                                              "after"})
        {
            assertEquals(name, 1, count(test, "{\"" + name + "\", case_"));
        }
    }

    /** The names of tox_use_wrappers.txt, each a function of jni-c-toxcore.c that takes an instance. */
    private static List<String> listed() throws IOException
    {
        final List<String> names = new ArrayList<>();
        for (final String line : read(TEST + "tox_use_wrappers.txt").split("\n"))
        {
            final String text = line.replaceAll("#.*", "").trim();
            if (!text.isEmpty())
            {
                names.add(text.split("\\s+")[0]);
            }
        }
        return names;
    }

    /** The body of the one definition of a function of the library, or null when it has none or more. */
    private static String definition(final String c, final String name)
    {
        String found = null;
        int definitions = 0;
        final Matcher m = Pattern.compile("(?<!\\w)" + Pattern.quote(name) + "\\(").matcher(c);
        while (m.find())
        {
            final Matcher open = OPENS.matcher(c);
            final int end = c.indexOf(';', m.start());
            if (open.find(m.start()) && (end < 0 || open.start() < end))
            {
                definitions++;
                final Matcher close = CLOSES.matcher(c);
                assertTrue(name, close.find(open.end()));
                found = c.substring(open.start(), close.end());
            }
        }
        return definitions == 1 ? found : null;
    }

    /** The bodies of the functions of the library, each between its braces on lines of their own. */
    private static List<String> bodies(final String c)
    {
        final List<String> found = new ArrayList<>();
        final Matcher open = OPENS.matcher(c);
        final Matcher close = CLOSES.matcher(c);
        int from = 0;
        while (open.find(from))
        {
            assertTrue("a function left open at " + open.start(), close.find(open.end()));
            found.add(c.substring(open.start(), close.end()));
            from = close.end();
        }
        return found;
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    /** How often a name stands in the text as a word of its own. */
    private static int words(final String text, final String name)
    {
        final Matcher m = Pattern.compile("(?<!\\w)" + Pattern.quote(name)).matcher(text);
        int found = 0;
        while (m.find())
        {
            final int end = m.end();
            if (name.endsWith("(") || name.endsWith(")") || end >= text.length()
                || !Character.isLetterOrDigit(text.charAt(end)) && text.charAt(end) != '_')
            {
                found++;
            }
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
