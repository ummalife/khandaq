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
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6): Set or None to everyone as toxcore holds the group's password, and
 * the password itself to the founder who opens its place, through the two bridges of jni-c-toxcore.c and the callback of
 * the password's length; while toxcore cannot say, the founder's as this device set it (GroupPasswordJoin.setHere).
 */
public class GroupPasswordNativeTest
{
    @Test
    public void the_length_toxcore_gives_is_set_or_none()
    {
        assertEquals(Boolean.TRUE, AirGroupSettingsModel.passwordHeld(6L));
        assertEquals(Boolean.TRUE, AirGroupSettingsModel.passwordHeld(32L));
        assertEquals(Boolean.FALSE, AirGroupSettingsModel.passwordHeld(0L));
        // Minus the code of Tox_Err_Group_State_Queries (1: the group is not found), -99 without a Tox, no answer at all.
        assertNull(AirGroupSettingsModel.passwordHeld(-1L));
        assertNull(AirGroupSettingsModel.passwordHeld(-99L));
        assertNull(AirGroupSettingsModel.passwordHeld(null));
    }

    @Test
    public void what_toxcore_holds_wins_and_the_fact_of_this_device_stands_in_for_the_founder_alone()
    {
        for (final Boolean setHere : new Boolean[]{null, Boolean.TRUE, Boolean.FALSE})
        {
            for (final boolean founder : new boolean[]{true, false})
            {
                assertEquals(Boolean.TRUE, AirGroupSettingsModel.passwordShown(Boolean.TRUE, founder, setHere));
                assertEquals(Boolean.FALSE, AirGroupSettingsModel.passwordShown(Boolean.FALSE, founder, setHere));
                assertEquals(founder ? setHere : null, AirGroupSettingsModel.passwordShown(null, founder, setHere));
            }
        }
        // A member of a group with a password sees Set; the view takes it as the `view` case v1 does.
        final AirGroupSettingsModel.SettingsView member = AirGroupSettingsModel.settingsView(
                false, true, AirGroupSettingsModel.passwordShown(AirGroupSettingsModel.passwordHeld(6L), false, null), 100,
                5, false);
        assertEquals(AirGroupSettingsModel.SettingsRow.SET, member.rows.get(0).value);
        assertFalse(member.rows.get(0).opens);
    }

    @Test
    public void the_founders_password_is_read_as_utf8_and_its_bytes_are_wiped()
    {
        final byte[] bytes = "كلمة سر 🔑".getBytes(StandardCharsets.UTF_8);
        final byte[] seen = bytes.clone();
        assertEquals("كلمة سر 🔑", AirGroupSettingsModel.passwordText(bytes));
        assertArrayEquals(new byte[seen.length], bytes);
        assertEquals("", AirGroupSettingsModel.passwordText(new byte[0]));
        assertEquals("", AirGroupSettingsModel.passwordText(null));
    }

    @Test
    public void the_bridges_and_the_callback_are_in_the_native_layer() throws IOException
    {
        final String jni = new String(Files.readAllBytes(NameRulesVectorsTest.repoFile(
                "khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c").toPath()), StandardCharsets.UTF_8);
        final String size = body(jni, "JNIEXPORT jlong JNICALL\n"
                                      + "Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1password_1size(");
        assertTrue(size.contains("tox_group_get_password_size(tox_global, (uint32_t)group_number, &error);"));
        assertTrue(size.contains("return (jlong)(-(error));"));
        final String password = body(jni, "JNIEXPORT jbyteArray JNICALL\n"
                                          + "Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1password(");
        assertTrue(password.contains("(size > TOX_GROUP_MAX_PASSWORD_SIZE)"));
        assertTrue(password.contains("tox_group_get_password(tox_global, (uint32_t)group_number, password, &error)"));
        // The copy in native memory is wiped on every way out after it was made.
        final int wipe = password.indexOf("sodium_memzero(password, sizeof(password));");
        assertTrue(wipe > password.indexOf("SetByteArrayRegion"));
        assertEquals(password.lastIndexOf("return"), password.indexOf("return out;"));
        assertTrue(wipe < password.indexOf("return out;"));
        // The callback tells Java the length alone.
        assertTrue(jni.contains("    tox_callback_group_password(tox_global, group_password_cb);\n"));
        assertTrue(jni.contains("\"android_tox_callback_group_password_cb_method\", \"(JJ)V\");"));
        final String callback = body(jni, "void group_password_cb(Tox *tox, uint32_t group_number, const uint8_t "
                                          + "*password, size_t length, void *user_data)\n{");
        assertTrue(callback.contains("(jlong)group_number, (jlong)length);"));
        assertFalse(callback.contains("NewByteArray"));
        assertFalse(callback.contains("NewStringUTF"));
    }

    @Test
    public void java_declares_them_and_the_settings_read_them() throws IOException
    {
        final String main = source("MainActivity.java");
        assertTrue(main.contains("public static native long tox_group_get_password_size(long group_number);"));
        assertTrue(main.contains("public static native byte[] tox_group_get_password(long group_number);"));
        assertTrue(main.contains("static void android_tox_callback_group_password_cb_method(long group_number, long length)"));
        assertTrue(main.contains("GroupInfoActivity.passwordChanged(tox_group_by_groupnum__wrapper(group_number));"));
        final String settings = source("GroupInfoActivity.java");
        assertTrue(settings.contains("s.toxPassword = AirGroupSettingsModel.passwordHeld(\n"
                                     + "                    ask(\"password\", () -> MainActivity.tox_group_get_password_size(num)));"));
        assertTrue(settings.contains("AirGroupSettingsModel.passwordShown(s.toxPassword, s.founder(), s.passwordSetHere)"));
        assertTrue(settings.contains("final String value = f == Field.PASSWORD ? founderPassword(groupId)"));
        assertTrue(settings.contains(
                "return AirGroupSettingsModel.passwordText(ask(\"password\", () -> MainActivity.tox_group_get_password(num)));"));
        assertTrue(settings.contains("java.util.Objects.equals(toxPassword, other.toxPassword)"));
    }

    private static String body(final String text, final String start)
    {
        final int from = text.indexOf(start);
        assertTrue(start, from >= 0);
        return text.substring(from, text.indexOf("\n}\n", from));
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
