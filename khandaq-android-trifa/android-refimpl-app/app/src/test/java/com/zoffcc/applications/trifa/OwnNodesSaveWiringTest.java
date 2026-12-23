package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): under Only my nodes toxcore starts from a save without the nodes
 * of the last run. The cutting is own_nodes_save.h, run on the shared vectors by
 * jni-c-toxcore/test/run_own_nodes_save_test.sh (design/check.sh); this holds where the native library cuts and what
 * hands it the switch.
 */
public class OwnNodesSaveWiringTest
{
    private static final String JNI = "../../jni-c-toxcore/jni-c-toxcore.c";

    @Test
    public void create_tox_hands_toxcore_the_save_without_its_nodes_while_only_my_nodes_is_on() throws IOException
    {
        final String c = read(JNI);
        assertEquals(1, count(c, "#include \"own_nodes_save.h\""));
        final String create = between(c, "Tox *create_tox(", "\n}\n");
        // After the save is read and decrypted, before toxcore is handed it, and only while the switch is on.
        final int plain = create.indexOf("savedata = savedata_enc;");
        final int decrypted = create.indexOf("fsize = (long)savedata_len;");
        final int asked = create.indexOf("if (khandaq_own_nodes_only == 1)");
        final int cut = create.indexOf(
                "fsize = (long)khandaq_save_without_nodes(savedata, (size_t)fsize, &save_read);");
        final int handed = create.indexOf("options.savedata_data = savedata;");
        final int length = create.indexOf("options.savedata_length = (size_t)fsize;");
        assertTrue(create, plain > 0 && decrypted > 0 && asked > plain && asked > decrypted);
        assertTrue(create, cut > asked && create.indexOf('}', asked) > cut && handed > cut && length > handed);
        // Once, and there alone.
        assertEquals(1, count(c, "khandaq_save_without_nodes("));
        // Its log line says sizes, never a node.
        final String block = create.substring(asked, create.indexOf('}', asked));
        assertTrue(block, block.contains("dbg(2, \"create_tox:own nodes only:save read=%d bytes=%ld kept=%ld\", "
                                         + "save_read, whole, fsize);"));
        assertFalse(block, block.contains("%s"));
    }

    @Test
    public void the_switch_is_set_by_the_app_alone_and_read_by_create_tox_alone() throws IOException
    {
        final String c = read(JNI);
        assertEquals(1, count(c, "static int khandaq_own_nodes_only = 0;"));
        final String setter = between(c, "Java_com_zoffcc_applications_trifa_MainActivity_"
                                         + "khandaq_1set_1own_1nodes_1only(JNIEnv *env, jclass clazz, jint on)",
                                      "\n}\n");
        assertTrue(setter, setter.contains("khandaq_own_nodes_only = (on == 1) ? 1 : 0;"));
        // The declaration, the setter's write and create_tox's read: nothing else touches it.
        assertEquals(3, count(c, "khandaq_own_nodes_only"));
        final String java = read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java");
        assertEquals(1, count(java, "public static native void khandaq_set_own_nodes_only(int on);"));
    }

    private static int count(final String text, final String part)
    {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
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
