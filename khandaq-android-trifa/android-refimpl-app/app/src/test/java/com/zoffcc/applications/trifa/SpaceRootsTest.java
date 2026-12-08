package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): where a space keeps what is its own. The second space's folders
 * are named by its id alone (32 lowercase hex characters) and nothing else; the main space's photos keep "main".
 */
public class SpaceRootsTest
{
    private static final String ID = "00112233445566778899aabbccddeeff";
    private static final File FILES = new File("/data/user/0/app/files");
    private static final File CACHE = new File("/data/user/0/app/cache");
    private static final File EXTERNAL = new File("/storage/emulated/0/Android/data/app/files");
    private static final File NO_BACKUP = new File("/data/user/0/app/no_backup");

    @Test
    public void the_second_space_lives_under_folders_named_by_its_id()
    {
        final File space = SpaceRoots.spaceDir(FILES, ID);
        assertEquals(new File(FILES, "spaces/" + ID), space);
        assertEquals(new File(space, "dbs"), SpaceRoots.dbsDir(space));
        assertEquals(new File(space, "vfs"), SpaceRoots.vfsDir(space));
        assertEquals(new File(space, "dbs/settings.db"), SpaceRoots.settingsDb(space));
        assertEquals(new File(space, "key.bin"), SpaceRoots.keyFile(space));
        assertEquals(new File(CACHE, "spaces/" + ID), SpaceRoots.cacheDir(CACHE, ID));
        assertEquals(new File(EXTERNAL, "spaces/" + ID), SpaceRoots.externalDir(EXTERNAL, ID));
        assertEquals(new File(NO_BACKUP, "wallpapers/" + ID), SpaceRoots.photosDir(NO_BACKUP, ID));
    }

    @Test
    public void the_main_space_keeps_its_photos_where_they_were()
    {
        assertEquals(new File(NO_BACKUP, "wallpapers/main"), SpaceRoots.photosDir(NO_BACKUP, null));
    }

    @Test
    public void nothing_but_an_id_names_a_folder()
    {
        for (final String bad : new String[]{"", "main", "00112233445566778899AABBCCDDEEFF", ID + "0",
                                             ID.substring(1), "../" + ID.substring(3), "0011223344556677889g9aabbccddeef"})
        {
            try
            {
                SpaceRoots.spaceDir(FILES, bad);
                fail("a folder named " + bad);
            }
            catch (IllegalArgumentException expected)
            {
                // refused
            }
            assertFalse(bad, Spaces.isId(bad));
        }
        assertTrue(Spaces.isId(ID));
    }

    @Test
    public void an_id_reads_back_as_its_bytes()
    {
        final byte[] bytes = new byte[16];
        for (int i = 0; i < 16; i++)
        {
            bytes[i] = (byte) (i * 17);
        }
        assertEquals(ID, Spaces.idText(bytes));
        assertArrayEquals(bytes, Spaces.idBytes(ID));
        assertNull(Spaces.idBytes("not an id"));
    }

    @Test
    public void the_device_keeps_its_own_preference_files()
    {
        // The language, the updates and the libraries' own files are the device's; every other file is the space's.
        for (final String device : new String[]{"lingver_preference", "khandaq_update", "com.google.android.gms.appid",
                                                "FirebaseHeartBeat", "androidx.work.util.preferences"})
        {
            assertTrue(device, Spaces.deviceFile(device));
        }
        for (final String space : new String[]{"org.khandaq.messenger_preferences", "khandaq_push_preview",
                                               "message_pins", "chat_favorites", "khandaq_links", "emoji-recent-manager"})
        {
            assertFalse(space, Spaces.deviceFile(space));
        }
    }
}
