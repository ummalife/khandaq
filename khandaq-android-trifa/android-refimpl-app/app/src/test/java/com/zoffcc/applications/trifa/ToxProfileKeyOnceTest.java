package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-03): the key of the Tox profile's save is derived once a session, from the salt of the save,
 * and kept for its saves, as on iOS and the desktop; tox_pass_encrypt derived it again at every save. What the key
 * does is jni-c-toxcore/savedata_key.h, which jni-c-toxcore/test/run_savedata_key_test.sh runs (design/check.sh):
 * with stand-ins that count the derivations and see the wipes, and against the real toxencryptsave, whose
 * tox_pass_decrypt opens what a session saves and the other way round. This holds what the native library calls and
 * where: the load and the saves through the key alone; the key forgotten when a session starts, when tox stops or does
 * not start, and at exit(); every copy of the passphrase wiped with sodium_memzero before its free; the key kept,
 * compared and wiped as libsodium does, under one mutex; and nothing of the key, its salt or its passphrase in the
 * log, not even a length. Then the plaintext of the save, which holds the Tox secret key: each buffer of it wiped
 * whole before its free, in create_tox once tox_new is done, in update_savedata_file after the encryption, in the
 * export after the write; and a string Java cannot give, or a copy with no memory for it, ends init, the save or the
 * export with a log of words alone, never a crash in strlen. The code is read without its comments.
 */
public class ToxProfileKeyOnceTest
{
    private static final String JNI = "../../jni-c-toxcore/jni-c-toxcore.c";
    private static final String KEY = "../../jni-c-toxcore/savedata_key.h";
    private static final String RUN = "../../jni-c-toxcore/test/run_savedata_key_test.sh";
    private static final String CHECK = "../../../design/check.sh";

    @Test
    public void the_load_and_the_saves_go_through_the_key_of_the_session_alone() throws IOException
    {
        final String c = code(read(JNI));
        assertEquals(1, count(c, "#include \"savedata_key.h\""));
        // After toxencryptsave and libsodium, which the header takes from its includer.
        final int header = c.indexOf("#include \"savedata_key.h\"");
        assertTrue(c.indexOf("#include <tox/toxencryptsave.h>") >= 0 && c.indexOf("#include <sodium.h>") >= 0);
        assertTrue(header > c.indexOf("#include <tox/toxencryptsave.h>") && header > c.indexOf("#include <sodium.h>"));
        final String load = flat(between(c, "Tox *create_tox(", "\n}\n"));
        assertEquals(load, 1, count(load, "savedata_key_decrypt(passphrase, passphrase_len, savedata_enc, "
                                          + "(size_t)fsize, savedata)"));
        final String save = flat(between(c, "void update_savedata_file(const Tox *tox,", "\n}\n"));
        assertEquals(save, 1, count(save, "savedata_key_encrypt(passphrase, passphrase_len, "
                                          + "(const uint8_t *)savedata, size, savedata_enc)"));
        // No derivation of its own anywhere else in the library, and no other key.
        for (final String call : new String[]{"tox_pass_encrypt(", "tox_pass_decrypt(", "tox_pass_key_"})
        {
            assertEquals(call, 0, count(c, call));
        }
        assertEquals(1, count(c, "savedata_key_decrypt("));
        assertEquals(1, count(c, "savedata_key_encrypt("));
    }

    @Test
    public void the_key_is_forgotten_when_a_session_starts_when_tox_stops_and_when_it_does_not_start()
            throws IOException
    {
        final String c = code(read(JNI));
        assertEquals(3, count(c, "savedata_key_forget();"));
        // A session starts with no key of the one before, whatever ended that one.
        final String create = between(c, "Tox *create_tox(", "\n}\n");
        final int forget = create.indexOf("savedata_key_forget();");
        assertTrue(create, forget > 0 && forget < create.indexOf("pthread_mutex_init(&group_audio___mutex, NULL)")
                           && forget < create.indexOf("savedata_key_decrypt("));
        // After toxcore is gone, so after its last save, with toxutil or without.
        final String kill = between(c, "void Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(",
                                    "\n}\n");
        final int killed = kill.indexOf("tox_kill(tox_global_copy);");
        final int utilsKilled = kill.indexOf("tox_utils_kill(tox_global_copy);");
        final int forgotten = kill.indexOf("savedata_key_forget();");
        assertTrue(kill, killed > 0 && utilsKilled > 0 && forgotten > killed && forgotten > utilsKilled);
        // A start that fails after its save opened: no tox, so no key of its save either.
        final String init = between(c, "void Java_com_zoffcc_applications_trifa_MainActivity_init__real(", "\n}\n");
        assertEquals(init, 1, count(init, "if(tox_global == NULL)"));
        final String failed = between(init, "if(tox_global == NULL)", "return;");
        assertTrue(failed, failed.contains("savedata_key_forget();"));
        // And at exit(), once a process: Delete profile and a new password end it before tox_kill.
        final Map<String, String> functions = functions(code(read(KEY)));
        final String atExit = functions.get("savedata_key_forget_at_exit");
        assertTrue(String.valueOf(atExit), atExit != null && atExit.contains("atexit(savedata_key_forget);"));
        for (final String name : new String[]{"savedata_key_decrypt", "savedata_key_encrypt"})
        {
            final String body = functions.get(name);
            final int once = body.indexOf("pthread_once(&savedata_key_exit_once, savedata_key_forget_at_exit);");
            assertTrue(body, once > 0 && once < body.indexOf("pthread_mutex_lock(&savedata_key_mutex);"));
        }
    }

    @Test
    public void every_copy_of_the_passphrase_is_wiped_with_sodium_before_its_free() throws IOException
    {
        final String c = flat(code(read(JNI)));
        // init (its way out when tox did not start, and its end), the save and the export: one copy each.
        assertEquals(3, count(c, "khandaq_copy_java_string(env, passphrase_j)"));
        assertEquals(4, count(c, "free(passphrase);"));
        assertEquals(4, count(c, "sodium_memzero(passphrase, passphrase_len); free(passphrase);"));
        assertFalse(c.contains("memset(passphrase"));
    }

    @Test
    public void the_plaintext_of_the_save_is_wiped_whole_before_its_free() throws IOException
    {
        // A buffer that held the plaintext, the Tox secret key among it: wiped with sodium_memzero, all that was
        // allocated for it, and then freed; NULL, a buffer never allocated, let through.
        final String helper = flat(functions(code(read(KEY))).get("savedata_plaintext_free"));
        assertTrue(helper, helper.contains("static void savedata_plaintext_free(void *plaintext, size_t allocated) { "
                                           + "if (plaintext != NULL) { sodium_memzero(plaintext, allocated); "
                                           + "free(plaintext); } }"));
        // The library frees or wipes a plaintext of the save through it alone.
        final String c = code(read(JNI));
        for (final String other : new String[]{"free(savedata)", "free((void *)savedata)", "sodium_memzero(savedata,",
                                               "memset(savedata,"})
        {
            assertEquals(other, 0, count(flat(c), other));
        }
        final Pattern assigned = Pattern.compile("\\bsize\\s*=(?!=)");
        // create_tox: what was allocated, the decrypted save or the file as read, set before Only my nodes cuts the
        // save in place; wiped on the way out of a save that did not open, and once the last tox_new is done, which
        // copied what it keeps of the save and holds no pointer into it.
        final String create = flat(between(c, "Tox *create_tox(", "\n}\n"));
        assertEquals(create, 2, count(create, "savedata_plaintext_free("));
        assertEquals(create, 2, count(create, "savedata_plaintext_free(savedata, savedata_allocated);"));
        assertEquals(create, 3, count(create, "savedata_allocated ="));
        final int none = create.indexOf("size_t savedata_allocated = 0;");
        final int decrypted = create.indexOf("savedata = malloc(savedata_len); savedata_allocated = savedata_len;");
        final int asRead = create.indexOf("savedata = savedata_enc; savedata_allocated = (size_t)fsize;");
        assertTrue(create, none > 0 && decrypted > none && asRead > decrypted
                           && create.indexOf("khandaq_save_without_nodes(") > asRead);
        final String notOpened = between(create, "if(res_decrypt != true)", "return NULL;");
        assertTrue(notOpened, notOpened.contains("savedata_plaintext_free(savedata, savedata_allocated);"));
        final int wiped = create.lastIndexOf("savedata_plaintext_free(savedata, savedata_allocated);");
        final int lastNew = create.lastIndexOf("tox_new(&options, &error)");
        final int lastUtilsNew = create.lastIndexOf("tox_utils_new(&options, &error)");
        assertTrue(create, lastNew > 0 && lastUtilsNew > 0 && wiped > lastNew && wiped > lastUtilsNew);
        // update_savedata_file: the save as tox_savedata_read reads it (tox_reads.h, docs/NETWORK.md rule 63), its
        // size and all that was allocated for it each set once; wiped, all that was allocated, on each of its five ways
        // out once it is read, after which only the other buffers go, so after the encryption and the write.
        final Pattern allocatedSet = Pattern.compile("\\ballocated\\s*=(?!=)");
        final String saveRead = "char *savedata = (char *)tox_savedata_read(tox, &size, &allocated);";
        final String update = flat(between(c, "void update_savedata_file(const Tox *tox,", "\n}\n"));
        assertEquals(update, 1, count(update, saveRead));
        assertEquals(update, 1, count(assigned, withoutLiterals(update)));
        assertEquals(update, 1, count(allocatedSet, withoutLiterals(update)));
        assertEquals(update, 5, count(update, "savedata_plaintext_free("));
        assertEquals(update, 5, count(update, "savedata_plaintext_free(savedata, allocated);"));
        assertEquals(update, 5, count(Pattern.compile("savedata_plaintext_free\\(savedata, allocated\\); "
                                                      + "(free\\(savedata_enc\\); free\\(full_path_filename\\); "
                                                      + "free\\(full_path_filename_tmp\\); )?(return; \\}|\\} $)"),
                                      update));
        // The export: once, after the write.
        final String export = flat(between(c, "void export_savedata_file_unsecure(const Tox *tox,", "\n}\n"));
        assertEquals(export, 1, count(export, saveRead));
        assertEquals(export, 1, count(assigned, withoutLiterals(export)));
        assertEquals(export, 1, count(allocatedSet, withoutLiterals(export)));
        assertEquals(export, 1, count(export, "savedata_plaintext_free("));
        assertTrue(export, export.endsWith("close(fd); } savedata_plaintext_free(savedata, allocated); } "));
    }

    @Test
    public void a_string_java_cannot_give_ends_init_the_save_and_the_export_with_a_log_and_no_crash()
            throws IOException
    {
        final String c = code(read(JNI));
        // The copy: NULL when Java gives no string (no memory), its OutOfMemoryError cleared, as the log goes through
        // Java; else strdup's, NULL with no memory for it; what Java gave released.
        assertEquals("static char *khandaq_copy_java_string(JNIEnv *env, jstring string_j) { "
                     + "const char *s = (*env)->GetStringUTFChars(env, string_j, NULL); "
                     + "if (s == NULL) { (*env)->ExceptionClear(env); return NULL; } char *copy = strdup(s); "
                     + "(*env)->ReleaseStringUTFChars(env, string_j, s); return copy; } ",
                     flat(between(c, "static char *khandaq_copy_java_string(", "\n}\n")));
        for (final String direct : new String[]{"GetStringUTFChars(env, passphrase_j", "GetStringUTFChars(env, datadir",
                                                "GetStringUTFChars(env, export_full_path_of_file_j"})
        {
            assertEquals(direct, 0, count(c, direct));
        }
        // Each wrapper of the save takes its strings through it, the passphrase only when the string before it came,
        // and on a NULL ends before strlen: a log of words alone, no string and no length, what it holds freed, and
        // a return.
        final String stop = "if \\(passphrase == NULL\\) \\{ dbg\\(0, \"[^\"%]*\"\\); ";
        final String[][] wrappers = {
                {"void Java_com_zoffcc_applications_trifa_MainActivity_init__real(",
                 Pattern.quote("app_data_dir = khandaq_copy_java_string(env, datadir); char *passphrase = "
                               + "(app_data_dir != NULL) ? khandaq_copy_java_string(env, passphrase_j) : NULL; ")
                 + stop + "return; \\}"},
                {"void Java_com_zoffcc_applications_trifa_MainActivity_update_1savedata_1file__real(",
                 Pattern.quote("char *passphrase = khandaq_copy_java_string(env, passphrase_j); ")
                 + stop + "return; \\}"},
                {"void Java_com_zoffcc_applications_trifa_MainActivity_export_1savedata_1file_1unsecure(",
                 Pattern.quote("char *filename_with_path = khandaq_copy_java_string(env, export_full_path_of_file_j); "
                               + "char *passphrase = (filename_with_path != NULL) ? "
                               + "khandaq_copy_java_string(env, passphrase_j) : NULL; ")
                 + stop + "free\\(filename_with_path\\); return; \\}"}};
        for (final String[] wrapper : wrappers)
        {
            final String body = flat(between(c, wrapper[0], "\n}\n"));
            assertEquals(body, 0, count(body, "strdup("));
            assertEquals(body, 1, count(body, "strlen(passphrase)"));
            final Matcher copied = Pattern.compile(wrapper[1]).matcher(body);
            assertTrue(body, copied.find() && copied.end() < body.indexOf("strlen(passphrase)"));
            assertFalse(body, copied.find());
        }
    }

    @Test
    public void the_key_is_kept_compared_and_wiped_as_libsodium_does_under_one_mutex() throws IOException
    {
        final String h = code(read(KEY));
        final Map<String, String> functions = functions(h);
        assertEquals(new TreeSet<>(Arrays.asList("savedata_key_drop_locked", "savedata_key_is_for_locked",
                                                 "savedata_key_keep_locked", "savedata_key_forget",
                                                 "savedata_key_forget_at_exit", "savedata_key_decrypt",
                                                 "savedata_key_encrypt", "savedata_plaintext_free")),
                     new TreeSet<>(functions.keySet()));
        // What reads or changes the key, and what encrypts with it, between the lock and the unlock of one mutex,
        // which nothing leaves early; the helpers that run under it take no lock.
        final Pattern touches = Pattern.compile("\\bsavedata_key\\b|\\bsavedata_key_passphrase(_len)?\\b"
                                                + "|\\w+_locked\\(|\\btox_pass_key_\\w+\\(|\\btox_get_salt\\(");
        for (final String name : new String[]{"savedata_key_forget", "savedata_key_decrypt", "savedata_key_encrypt"})
        {
            final String body = functions.get(name);
            assertEquals(body, 1, count(body, "pthread_mutex_lock("));
            assertEquals(body, 1, count(body, "pthread_mutex_unlock("));
            final int lock = body.indexOf("pthread_mutex_lock(&savedata_key_mutex);");
            final int unlock = body.indexOf("pthread_mutex_unlock(&savedata_key_mutex);");
            assertTrue(body, lock > 0 && unlock > lock);
            assertFalse(body, body.substring(lock, unlock).contains("return"));
            final Matcher touch = touches.matcher(body);
            while (touch.find())
            {
                assertTrue(name + ": " + touch.group() + " outside the mutex",
                           touch.start() > lock && touch.start() < unlock);
            }
        }
        for (final Map.Entry<String, String> function : functions.entrySet())
        {
            if (function.getKey().endsWith("_locked") || function.getKey().equals("savedata_key_forget_at_exit")
                || function.getKey().equals("savedata_plaintext_free"))
            {
                assertFalse(function.getValue(), function.getValue().contains("pthread_mutex"));
            }
        }
        // The passphrase: another length is another passphrase at once, an equal one is compared in constant time.
        final String isFor = functions.get("savedata_key_is_for_locked");
        final int length = isFor.indexOf("passphrase_len != savedata_key_passphrase_len");
        final int compared = isFor.indexOf("sodium_memcmp(savedata_key_passphrase, passphrase, passphrase_len)");
        assertTrue(isFor, length > 0 && compared > length);
        assertEquals(1, count(h, "memcmp("));
        for (final String other : new String[]{"strcmp(", "strncmp(", "bcmp(", "memset("})
        {
            assertEquals(other, 0, count(h, other));
        }
        // The wipes: the key by tox_pass_key_free, the copy and the salt by sodium_memzero.
        final String drop = functions.get("savedata_key_drop_locked");
        for (final String part : new String[]{"tox_pass_key_free(savedata_key);", "savedata_key = NULL;",
                                              "sodium_memzero(savedata_key_passphrase, "
                                              + "sizeof(savedata_key_passphrase));",
                                              "savedata_key_passphrase_len = 0;"})
        {
            assertTrue(drop, drop.contains(part));
        }
        assertTrue(functions.get("savedata_key_forget").contains("savedata_key_drop_locked();"));
        final String keep = functions.get("savedata_key_keep_locked");
        final int keepDrops = keep.indexOf("savedata_key_drop_locked();");
        assertTrue(keep, keepDrops > 0 && keepDrops < keep.indexOf("memcpy(savedata_key_passphrase"));
        // A load drops what was kept before it derives; a key that does not open the save is freed; the salt wiped.
        final String decrypt = functions.get("savedata_key_decrypt");
        final int decryptDrops = decrypt.indexOf("savedata_key_drop_locked();");
        assertTrue(decrypt, decryptDrops > 0 && decryptDrops < decrypt.indexOf("tox_pass_key_derive_with_salt("));
        assertTrue(decrypt, decrypt.contains("tox_pass_key_free(key);"));
        final int saltWiped = decrypt.indexOf("sodium_memzero(salt, sizeof(salt));");
        assertTrue(decrypt, saltWiped > 0 && saltWiped < decrypt.indexOf("pthread_mutex_unlock("));
        // A load derives its key from the salt of the save it opens.
        final String salt = flat(decrypt);
        assertTrue(salt, salt.contains("tox_get_salt(ciphertext, salt, NULL)")
                         && salt.contains("tox_pass_key_derive_with_salt(passphrase, passphrase_len, salt, NULL)"));
        // A save takes the key kept for its passphrase alone; with another it drops that key before it derives one.
        final String encrypt = functions.get("savedata_key_encrypt");
        assertTrue(encrypt, encrypt.contains("if (savedata_key_is_for_locked(passphrase, passphrase_len))"));
        final int encryptDrops = encrypt.indexOf("savedata_key_drop_locked();");
        assertTrue(encrypt, encryptDrops > 0 && encryptDrops < encrypt.indexOf("tox_pass_key_derive("));
    }

    @Test
    public void nothing_of_the_key_its_salt_or_its_passphrase_goes_to_the_log() throws IOException
    {
        final Pattern logs = Pattern.compile("(?<![\\w])(dbg|printf|fprintf|puts|syslog|__android_log_\\w+)\\s*\\(");
        // The header logs nothing at all.
        assertFalse(logs.matcher(code(read(KEY))).find());
        // The library's log names no passphrase, salt or key of the save, as a value or in its words, nor a length.
        final String c = code(read(JNI));
        final Pattern named = Pattern.compile("\\b(passphrase\\w*|\\w*salt\\w*|savedata_key\\w*|Tox_Pass_Key)\\b");
        final Pattern said = Pattern.compile("passphrase|salt|pass_key", Pattern.CASE_INSENSITIVE);
        final List<String> calls = calls(c, logs);
        // 224 when it was written, those that are not commented out.
        assertTrue("the log calls of the library: " + calls.size(), calls.size() > 200);
        for (final String call : calls)
        {
            assertFalse(call, named.matcher(withoutLiterals(call)).find());
            assertFalse(call, said.matcher(literals(call)).find());
        }
    }

    @Test
    public void the_c_tests_of_the_key_run_with_the_design_checks() throws IOException
    {
        assertEquals(1, count(read(CHECK),
                              "bash \"$ROOT/khandaq-android-trifa/jni-c-toxcore/test/run_savedata_key_test.sh\""));
        final String run = read(RUN);
        assertTrue(run, run.contains("savedata_key_test.c") && run.contains("savedata_key_compat_test.c"));
    }

    /** The C source without its comments, each a space; string and character literals as they are. */
    static String code(final String c)
    {
        final StringBuilder out = new StringBuilder(c.length());
        int i = 0;
        while (i < c.length())
        {
            final char ch = c.charAt(i);
            if (ch == '"' || ch == '\'')
            {
                final int end = endOfLiteral(c, i);
                out.append(c, i, end);
                i = end;
            }
            else if (c.startsWith("//", i))
            {
                final int line = c.indexOf('\n', i);
                i = line < 0 ? c.length() : line;
                out.append(' ');
            }
            else if (c.startsWith("/*", i))
            {
                final int close = c.indexOf("*/", i + 2);
                assertTrue("a comment left open at " + i, close > 0);
                i = close + 2;
                out.append(' ');
            }
            else
            {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    private static int endOfLiteral(final String c, final int start)
    {
        final char quote = c.charAt(start);
        int i = start + 1;
        while (i < c.length())
        {
            final char ch = c.charAt(i);
            if (ch == '\\')
            {
                i += 2;
            }
            else if (ch == quote)
            {
                return i + 1;
            }
            else
            {
                assertTrue("a literal left open at " + start, ch != '\n');
                i++;
            }
        }
        throw new AssertionError("a literal left open at " + start);
    }

    /** Each call that pattern finds, from its name to its closing parenthesis. */
    private static List<String> calls(final String code, final Pattern pattern)
    {
        final List<String> found = new ArrayList<>();
        final Matcher m = pattern.matcher(code);
        while (m.find())
        {
            int depth = 0;
            int i = m.end() - 1;
            for (; i < code.length(); i++)
            {
                final char ch = code.charAt(i);
                if (ch == '"' || ch == '\'')
                {
                    i = endOfLiteral(code, i) - 1;
                }
                else if (ch == '(')
                {
                    depth++;
                }
                else if (ch == ')' && --depth == 0)
                {
                    break;
                }
            }
            found.add(code.substring(m.start(), Math.min(i + 1, code.length())));
        }
        return found;
    }

    /** The text of the string literals of a piece of code, one after the other. */
    private static String literals(final String code)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < code.length(); i++)
        {
            if (code.charAt(i) == '"')
            {
                final int end = endOfLiteral(code, i);
                out.append(code, i + 1, end - 1).append(' ');
                i = end - 1;
            }
        }
        return out.toString();
    }

    /** A piece of code with each string literal emptied. */
    private static String withoutLiterals(final String code)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < code.length(); i++)
        {
            if (code.charAt(i) == '"')
            {
                i = endOfLiteral(code, i) - 1;
                out.append("\"\"");
            }
            else
            {
                out.append(code.charAt(i));
            }
        }
        return out.toString();
    }

    /** The static functions of a header, by name, each from its first line to its closing brace. */
    private static Map<String, String> functions(final String code)
    {
        final Map<String, String> found = new LinkedHashMap<>();
        final Matcher m = Pattern.compile("(?m)^static [^;{=(]*?\\b(\\w+)\\(").matcher(code);
        while (m.find())
        {
            final int open = code.indexOf("\n{\n", m.end());
            final int close = code.indexOf("\n}\n", open);
            assertTrue(m.group(1), open > 0 && close > open);
            found.put(m.group(1), code.substring(m.start(), close + 3));
        }
        return found;
    }

    /** All runs of white space as one space. */
    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static int count(final String text, final String part)
    {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    private static int count(final Pattern pattern, final String text)
    {
        final Matcher m = pattern.matcher(text);
        int found = 0;
        while (m.find())
        {
            found++;
        }
        return found;
    }

    private static String between(final String text, final String start, final String end)
    {
        final int from = text.indexOf(start);
        assertTrue(start, from >= 0);
        final int to = text.indexOf(end, from);
        assertTrue(start, to > from);
        return text.substring(from, to + end.length());
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError("not found: " + name);
    }
}
