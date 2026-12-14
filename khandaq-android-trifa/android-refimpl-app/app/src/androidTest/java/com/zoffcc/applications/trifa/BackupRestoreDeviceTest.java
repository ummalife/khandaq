package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 10.4 step 4): every backup a client's own writer made
 * (tools/profile-backup/made_by_clients.json, packed into this test's assets), built into this device's own database
 * and media store by the restore's builder (AndroidBackupImport, as ProfileRestore.build runs it at the start):
 * SQLCipher and IOCipher on the device, the identity a Tox save, and in the database a row for every line of every
 * chat, a call too (a row of ours with its side in filetransfer_kind, as the call log keeps one), a text of theirs kept
 * as one that came (read false: read, the list drew it as "..."), a text not sent as one whose sending failed, and each
 * group we are in active (inactive, the first start left it). The JVM tests write the lines into a database in memory
 * (BackupOtherClientsRestoreTest); this is the whole file into the real one. Run on a fresh install, with no profile
 * open in the process: the builder refuses to run beside one.
 */
@RunWith(AndroidJUnit4.class)
public class BackupRestoreDeviceTest
{
    private static JSONObject made;

    @BeforeClass
    public static void loadNativeLibraryAndBackups() throws Exception
    {
        System.loadLibrary("jni-c-toxcore");
        final InputStream in =
                InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("made_by_clients.json");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; )
        {
            bytes.write(buffer, 0, n);
        }
        in.close();
        made = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
    }

    private static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    @Test
    public void everyBackupAClientMadeIsBuiltIntoThisDevicesOwnDatabase() throws Exception
    {
        assertNull("no profile open in the process under test", TrifaToxService.orma);
        final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final JSONArray backups = made.getJSONArray("backups");
        assertTrue(backups.length() >= 4);
        int unsentSeen = 0;
        for (int i = 0; i < backups.length(); i++)
        {
            final JSONObject backup = backups.getJSONObject(i);
            final String which = backup.getString("client") + " " + i;
            final File folder = new File(app.getCacheDir(), "restore-device-test-" + i);
            deleteTree(folder);
            assertTrue(folder.mkdirs());
            final File database = new File(folder, "main.db");
            final File store = new File(folder, "files.db");
            final ProfileRestore.Built built;
            try (BackupV2.Reader reader = new BackupV2.Reader(
                    new ByteArrayInputStream(unhex(backup.getString("file"))), LockVault.NATIVE,
                    backup.getString("password")))
            {
                built = new AndroidBackupImport(app).build(reader, database, store);
            }
            assertNotNull(which, built);
            assertTrue(which + ": the identity is a Tox save", ProfileRestore.isToxSave(built.save));
            assertTrue(which, database.isFile() && store.isFile());
            assertNull("the builder closed its database", TrifaToxService.orma);
            MainActivity.open_profile_database(database.getAbsolutePath(), built.key);
            try
            {
                final JSONArray chats = backup.getJSONObject("reads").getJSONArray("chats");
                for (int c = 0; c < chats.length(); c++)
                {
                    final JSONObject chat = chats.getJSONObject(c);
                    final JSONObject header = chat.getJSONObject("header");
                    final JSONArray lines = chat.getJSONArray("messages");
                    final String kind = header.getString("chat");
                    final String where = which + ", chat " + c + " (" + kind + ")";
                    if ("group".equals(kind))
                    {
                        final String id = header.getString("key").toLowerCase(Locale.ROOT);
                        final java.util.List<com.zoffcc.applications.sorm.GroupDB> groups = TrifaToxService.orma
                                .selectFromGroupDB().group_identifierEq(id).toList();
                        assertEquals(where, 1, groups.size());
                        assertEquals(where, !header.optBoolean("left", false), groups.get(0).group_active);
                        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage()
                                .group_identifierEq(id).orderBySent_timestampAsc().toList();
                        assertEquals(where, lines.length(), rows.size());
                        for (int l = 0; l < lines.length(); l++)
                        {
                            final JSONObject line = lines.getJSONObject(l);
                            assertEquals(where, line.getLong("t"), rows.get(l).sent_timestamp);
                            assertEquals(where, "me".equals(line.optString("from")) ? 1 : 0, rows.get(l).direction);
                        }
                        continue;
                    }
                    final String chatId = "saved".equals(kind) ? FavoritesChatHelper.CHAT_ID : header.getString("key");
                    final List<Message> rows = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(chatId)
                            .orderBySent_timestampAsc().toList();
                    assertEquals(where, lines.length(), rows.size());
                    for (int l = 0; l < lines.length(); l++)
                    {
                        final JSONObject line = lines.getJSONObject(l);
                        final Message row = rows.get(l);
                        assertEquals(where, line.getLong("t"), row.sent_timestamp);
                        final boolean ours = "me".equals(line.optString("from"));
                        if (line.has("call"))
                        {
                            // The call log keeps every call as a row of ours, the side in filetransfer_kind.
                            assertEquals(where, 1, row.direction);
                            assertEquals(where, ours ? HelperCall.CALLED_BY_US : HelperCall.CALLED_BY_THEM,
                                         row.filetransfer_kind);
                            continue;
                        }
                        assertEquals(where, ours ? 1 : 0, row.direction);
                        if (line.has("text"))
                        {
                            assertEquals(where, line.getString("text"), row.text);
                            if (!ours)
                            {
                                assertEquals(where, false, row.read);
                            }
                        }
                        if ("unsent".equals(line.optString("state")))
                        {
                            // Failed, outside every loop that sends by itself
                            // (MessageDeliveryRetryHelper.isDirectFailed).
                            assertEquals(where, 0, row.message_id);
                            assertEquals(where, MessageDeliveryWatchdog.MAX_SEND_RETRIES, row.send_retries);
                            unsentSeen++;
                        }
                    }
                }
            }
            finally
            {
                OrmaDatabase.shutdown();
                TrifaToxService.orma = null;
                deleteTree(folder);
            }
        }
        assertTrue("a text not sent in the backups", unsentSeen > 0);
    }

    /**
     * KHANDAQ (PRF-02, 14.12.2026): the repair a start runs once (AndroidBackupImport.repairRestoredTextsOnce) on a
     * device's own database: a text of theirs kept as read, as a restore of 0.2.109 or 0.2.110 wrote it, is written as
     * one that came; a text of ours with its receipt and a file of theirs stay as they are; a second start does
     * nothing.
     */
    @Test
    public void theTextsARestoreKeptAsReadAreRepairedOnce() throws Exception
    {
        assertNull("no profile open in the process under test", TrifaToxService.orma);
        final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File folder = new File(app.getCacheDir(), "restore-device-test-repair");
        deleteTree(folder);
        assertTrue(folder.mkdirs());
        MainActivity.open_profile_database(new File(folder, "main.db").getAbsolutePath(),
                                           "repair-test-key-not-a-secret");
        try
        {
            final String friend = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";
            final long theirs = insert(friend, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, true);
            final long ours = insert(friend, 1, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, true);
            final long file = insert(friend, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value, true);
            assertTrue(AndroidBackupImport.repairRestoredTextsOnce());
            assertEquals(false, readOf(theirs));
            assertEquals(true, readOf(ours));
            assertEquals(true, readOf(file));
            insert(friend, 0, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, true);
            assertEquals(false, AndroidBackupImport.repairRestoredTextsOnce());
        }
        finally
        {
            OrmaDatabase.shutdown();
            TrifaToxService.orma = null;
            deleteTree(folder);
        }
    }

    private static long insert(final String friend, final int direction, final int type, final boolean read)
    {
        final Message m = new Message();
        m.tox_friendpubkey = friend;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = type;
        m.text = "words";
        m.read = read;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        return TrifaToxService.orma.insertIntoMessage(m);
    }

    private static boolean readOf(final long id)
    {
        return TrifaToxService.orma.selectFromMessage().idEq(id).toList().get(0).read;
    }

    private static void deleteTree(final File file)
    {
        final File[] children = file.listFiles();
        if (children != null)
        {
            for (final File child : children)
            {
                deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
