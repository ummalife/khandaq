package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #138, 04.12.2026): "X changed their name" only for a new name. toxcore tells of a member's name each
 * time the member sends it (handle_gc_nick has no check of its own), and a client sends its name at each join of a
 * group and each save of its profile, so the same name sent again wrote the line once more. The line is written when
 * the name shows otherwise than the one the group kept, read before the row takes the new one.
 */
public class GroupRenameLineTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Test
    public void the_same_name_sent_again_is_no_rename()
    {
        assertFalse(HelperGroup.is_group_peer_rename("Isa", "Isa", KEY));
        // What only cleans to the same name: an invisible character, a line break at its end.
        assertFalse(HelperGroup.is_group_peer_rename("Isa", "I​sa", KEY));
        assertFalse(HelperGroup.is_group_peer_rename("Isa\n", "Isa", KEY));
        // A label of the key is no name either, kept or sent.
        assertFalse(HelperGroup.is_group_peer_rename(HelperFriend.peer_pubkey_short_id(KEY), "-1", KEY));
    }

    @Test
    public void a_new_name_is_a_rename()
    {
        assertTrue(HelperGroup.is_group_peer_rename("Isa", "Yusuf", KEY));
        // The first name of a member kept with none, or with the label of the key: as before.
        assertTrue(HelperGroup.is_group_peer_rename(null, "Isa", KEY));
        assertTrue(HelperGroup.is_group_peer_rename(HelperFriend.peer_pubkey_short_id(KEY), "Isa", KEY));
        // A name in other letters is another name.
        assertTrue(HelperGroup.is_group_peer_rename("Isa", "Иса", KEY));
    }

    @Test
    public void the_kept_name_is_read_before_the_row_takes_the_new_one()
    {
        final String callback = bare(body(code("MainActivity.java"),
                                          "static void android_tox_callback_group_peer_name_cb_method("));
        final String kept = bare("final String kept_name = HelperGroup.group_peer_kept_raw_name(temp_group_identifier,"
                                 + " group_peer_pubkey);");
        final String stored = bare("update_group_peer_in_db(group_number, temp_group_identifier, peer_id,"
                                   + " group_peer_pubkey, peer_role);");
        final String told = bare("HelperGroup.notify_group_peer_name_changed(group_number, peer_id, kept_name);");
        assertTrue(callback.contains(kept));
        assertTrue(callback.indexOf(kept) < callback.indexOf(stored));
        assertTrue(callback.indexOf(stored) < callback.indexOf(told));

        final String notify = bare(body(code("HelperGroup.java"), "static void notify_group_peer_name_changed("));
        final String guard = bare("if (!is_group_peer_rename(kept_raw, peer_name, peer_pubkey)) { return; }");
        assertTrue(notify.contains(guard));
        // Checked before anything is written.
        assertTrue(notify.indexOf(guard) < notify.indexOf(bare("add_system_message_to_group_chat(")));
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static String read(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found");
    }
}
