package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (batch 0.2.111): a group's password and its messages reach toxcore as standard UTF-8 (GroupTextBytes), not
 * through GetStringUTFChars, modified UTF-8 by the JNI contract (an emoji as 6 bytes of CESU). The vectors' bytes are in
 * GroupSettingsVectorsTest (password_cases, utf8).
 */
public class GroupTextBytesTest
{
    private static final String[] BRIDGES = {"tox_1group_1founder_1set_1password(", "tox_1group_1join(",
                                             "tox_1group_1invite_1accept(", "tox_1group_1send_1message(",
                                             "tox_1group_1send_1private_1message(",
                                             "tox_1group_1send_1private_1message_1by_1peerpubkey("};

    @Test
    public void an_emoji_is_its_four_bytes_not_six_of_cesu()
    {
        assertArrayEquals(new byte[]{(byte) 0xf0, (byte) 0x9f, (byte) 0x94, (byte) 0x91}, GroupTextBytes.of("🔑"));
        assertArrayEquals("пароль 🔑 سر".getBytes(StandardCharsets.UTF_8), GroupTextBytes.of("пароль 🔑 سر"));
        assertEquals(0, GroupTextBytes.of("").length);
        assertNull(GroupTextBytes.of(null));
    }

    @Test
    public void the_natives_take_bytes_and_the_string_forms_convert() throws IOException
    {
        final String main = source("MainActivity.java").replaceAll("\\s+", " ");
        for (final String declaration : new String[]{
                "public static native long tox_group_join(@NonNull ByteBuffer chat_id_buffer, long chat_id_length, @NonNull String my_peer_name, @Nullable byte[] password);",
                "public static native int tox_group_founder_set_password(long group_number, @Nullable byte[] password);",
                "public static native long tox_group_send_message(long group_number, int a_TOX_MESSAGE_TYPE, @NonNull byte[] message);",
                "public static native int tox_group_send_private_message(long group_number, long peer_id, int a_TOX_MESSAGE_TYPE, @NonNull byte[] message);",
                "public static native int tox_group_send_private_message_by_peerpubkey(long group_number, @NonNull String peer_public_key_string, int a_TOX_MESSAGE_TYPE, @NonNull byte[] message);",
                "public static native long tox_group_invite_accept(long friend_number, @NonNull ByteBuffer invite_data_buffer, long invite_data_length, @NonNull String my_peer_name, @Nullable byte[] password);"})
        {
            assertTrue(declaration, main.contains(declaration));
        }
        assertEquals(6, count(main, "GroupTextBytes.of("));
        // No native of these takes the text as a String any more.
        assertFalse(main.contains("native long tox_group_send_message(long group_number, int a_TOX_MESSAGE_TYPE, @NonNull String"));
        assertFalse(main.contains("native int tox_group_founder_set_password(long group_number, @Nullable String"));
    }

    @Test
    public void the_bridges_read_the_bytes_and_no_modified_utf8() throws IOException
    {
        final String jni = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(
                "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c").toPath()), StandardCharsets.UTF_8);
        for (final String bridge : BRIDGES)
        {
            final int start = jni.indexOf("Java_com_zoffcc_applications_trifa_MainActivity_" + bridge);
            assertTrue(bridge, start >= 0);
            final String body = jni.substring(start, jni.indexOf("\n}\n", start));
            assertTrue(bridge, body.contains("jni_get_java_bytes(env, "));
            assertTrue(bridge, body.contains("jni_release_java_bytes(&"));
            // Only the hex of a key may still be read as a String (ASCII, the same in modified UTF-8).
            final int strings = count(body, "GetStringUTFChars(env, ");
            assertEquals(bridge, bridge.endsWith("by_1peerpubkey(") ? 1 : 0, strings);
            assertFalse(bridge, body.contains("#ifdef JAVA_LINUX"));
        }
        final String helper = jni.substring(jni.indexOf("static int jni_get_java_bytes("),
                                            jni.indexOf("\n}\n", jni.indexOf("static void jni_release_java_bytes(")));
        assertTrue(helper.contains("GetByteArrayRegion(env, array, 0, length, (jbyte *)out->bytes);"));
        assertTrue(helper.contains("sodium_memzero(in->bytes, in->length);"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String source(final String name) throws IOException
    {
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File file = new File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
