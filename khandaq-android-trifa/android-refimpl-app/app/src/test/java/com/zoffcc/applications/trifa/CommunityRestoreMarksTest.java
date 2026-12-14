package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6; docs/PROFILE-BACKUP.md section 6, rule 11): a profile a restore
 * writes is not a new one. Before this the restore wrote none of the Community's marks, so the first connection after
 * it joined Khandaq Community by itself, also for a person who had left it or deleted it. The marks are those of the
 * "restore" cases of tools/community-hint/community_hint_vectors.json, under the key of the restored save
 * (people.me of tools/profile-backup/profile_backup_vectors.json), in the database the restore writes (in memory here).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CommunityRestoreMarksTest
{
    private static final String HINT_VECTORS = "../../../tools/community-hint/community_hint_vectors.json";
    private static final String JAVA = "com/zoffcc/applications/trifa/";

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void theSaveGivesItsPublicKey() throws IOException
    {
        final JsonObject me = ProfileRestoreTest.vectors().getAsJsonObject("people").getAsJsonObject("me");
        final byte[] save = hex(me.get("save").getAsString());
        assertEquals(me.get("public").getAsString(), ProfileRestore.publicKeyOf(save));
        assertNull("no save", ProfileRestore.publicKeyOf(null));
        assertNull("not a Tox save", ProfileRestore.publicKeyOf("toxEsave and more".getBytes(StandardCharsets.UTF_8)));
        assertNull("the magic alone", ProfileRestore.publicKeyOf(Arrays.copyOf(save, 8)));
        assertNull("cut inside the keys", ProfileRestore.publicKeyOf(Arrays.copyOf(save, 8 + 8 + 4 + 16)));
        final byte[] longer = save.clone();
        longer[8] = (byte) 0xff;
        longer[9] = (byte) 0xff;
        longer[10] = (byte) 0xff;
        longer[11] = (byte) 0x7f;
        longer[12] = 2;
        assertNull("a first section longer than the save", ProfileRestore.publicKeyOf(longer));
    }

    @Test
    public void aRestoredProfileNeverJoinsTheCommunityByItself() throws IOException
    {
        final JsonArray cases = hintVectors().getAsJsonArray("restore");
        assertEquals(2, cases.size());
        final JsonObject plain = cases.get(0).getAsJsonObject();
        assertFalse(plain.get("backupHintSeen").getAsBoolean());
        final JsonObject marks = plain.getAsJsonObject("marks");
        assertEquals(Arrays.asList("autoJoinDone", "soundRestored"), sorted(marks.keySet()));

        final JsonObject me = ProfileRestoreTest.vectors().getAsJsonObject("people").getAsJsonObject("me");
        final String own = me.get("public").getAsString();
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.identity(hex(me.get("save").getAsString()));
        restore.communityMarks();

        final boolean done = "true".equals(
                HelperGeneric.get_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_AUTO_JOIN_DONE, own)));
        final boolean sound = "true".equals(
                HelperGeneric.get_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_SOUND_RESTORED, own)));
        assertEquals(marks.get("autoJoinDone").getAsBoolean(), done);
        assertEquals(marks.get("soundRestored").getAsBoolean(), sound);
        assertNull("left is not set", HelperGeneric.get_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_LEFT, own)));
        assertNull("no mute is made up",
                   HelperGeneric.get_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_MUTED, own)));
        // The marks are the restored profile's own, under the start of its key, never another's.
        assertNull(HelperGeneric.get_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_AUTO_JOIN_DONE,
                                                                     own.replace(own.charAt(0), 'F' == own.charAt(0) ? 'E' : 'F'))));
        // Connected, the Community not in the save: never joined by itself.
        assertFalse(KhandaqCommunity.shouldAutoJoin(true, done, false, false));
    }

    @Test
    public void aSaveWithoutAKeyMarksNothing()
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.identity("not a save".getBytes(StandardCharsets.UTF_8));
        restore.communityMarks();
        assertEquals(0, TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew().count());
    }

    /** The restore writes the marks into the database it builds, after every section was read. */
    @Test
    public void theRestoreWritesTheMarksOfEveryProfileItBuilds() throws IOException
    {
        final String build = method(code("AndroidBackupImport.java"),
                                    "public ProfileRestore.Built build(final InputStream content");
        final int read = build.indexOf("BackupContent.read(content, this);");
        final int marks = build.indexOf("communityMarks();");
        final int built = build.indexOf("return new ProfileRestore.Built(");
        assertTrue("the content is read", read > 0);
        assertTrue("the marks after it", marks > read);
        assertTrue("before the profile is handed over", built > marks);
    }

    private static List<String> sorted(final java.util.Set<String> keys)
    {
        return new java.util.ArrayList<>(new TreeSet<>(keys));
    }

    private static JsonObject hintVectors() throws IOException
    {
        final File file = new File(HINT_VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static String code(final String name) throws IOException
    {
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            final File file = new File(root + JAVA + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath().toLowerCase(Locale.ROOT));
    }

    /** The body of the method that starts with {@code head}, to its closing brace. */
    private static String method(final String code, final String head)
    {
        final int start = code.indexOf(head);
        assertTrue(head, start >= 0);
        int depth = 0;
        for (int i = code.indexOf('{', start); i < code.length(); i++)
        {
            if (code.charAt(i) == '{')
            {
                depth++;
            }
            else if (code.charAt(i) == '}' && --depth == 0)
            {
                return code.substring(start, i + 1);
            }
        }
        throw new AssertionError(head);
    }
}
