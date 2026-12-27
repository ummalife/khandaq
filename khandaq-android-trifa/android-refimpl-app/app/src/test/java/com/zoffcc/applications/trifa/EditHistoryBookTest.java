package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #185, design/DESIGN.md "Text and its meta", The history of an edit): the versions of edited messages
 * in the table of step 10258, on a real SQLite file with the tables of a new profile (AppSchemaForTest): read back in
 * the order they were kept with the original marked, bounded, and gone with their message's row by each shape of
 * delete the app runs, the triggers set again by the start after a step builds a table of messages again. Then, read
 * from the source, the ways a message goes that delete no row, the places that delete rows, and the edits that keep
 * the words they replace once they are stored.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class EditHistoryBookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON_C = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String PERSON_A = "C1C2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String MEMBER = "B1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String OTHER_GROUP = "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";
    private static final long T0 = 1766300000000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        step();
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        if (db != null)
        {
            db.close();
        }
    }

    /** Step 10258 as MainActivity runs it: the table and its index (run_multi_sql, at each ';'), then the triggers. */
    private void step()
    {
        for (final String one : EditHistoryBook.SCHEMA_SQL.split(";"))
        {
            if (!one.trim().isEmpty())
            {
                db.execSQL(one);
            }
        }
        EditHistoryBook.setTriggers();
    }

    @Test
    public void the_step_adds_the_table_empty_with_its_index_and_its_triggers()
    {
        assertEquals(1, schema("table", EditHistoryBook.TABLE, EditHistoryBook.TABLE));
        assertEquals(1, schema("index", "index_message_on_" + EditHistoryBook.TABLE, EditHistoryBook.TABLE));
        assertEquals(1, schema("trigger", EditHistoryBook.TABLE + "_of_Message", "Message"));
        assertEquals(1, schema("trigger", EditHistoryBook.TABLE + "_of_GroupMessage", "GroupMessage"));
        assertEquals(0, count());
        // Each start sets them again where missing: twice is as once.
        EditHistoryBook.start();
        EditHistoryBook.start();
        assertEquals(2, number("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE '"
                               + EditHistoryBook.TABLE + "%'"));

        assertTrue(AppSchemaForTest.version() >= 10258);
        final String main = ChatPinsTest.read(JAVA + "MainActivity.java");
        final String step = main.substring(main.indexOf("if (new_version == 10258)"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(step, "if (new_version == 10258)")).equals(
                "{run_multi_sql(EditHistoryBook.SCHEMA_SQL);EditHistoryBook.setTriggers();}"));
        // At the start, before the auto-delete timer deletes anything.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "TrifaToxService.java")).contains(
                "EditHistoryBook.start();AutoDeleteFriend.start();"));
    }

    @Test
    public void the_versions_read_back_newest_first_in_the_order_they_were_kept_the_original_marked()
    {
        final long id = message(PERSON_C, "See you at six");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "See you at five", T0, true, "See you at six");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "See you at six", T0 + 60_000L, false, "See you at seven");
        // A clock behind: the order is that of the keeping, never of the moments.
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "See you at seven", T0 - 3_600_000L, false, "Tomorrow");
        final List<EditHistoryBook.Version> versions = EditHistoryBook.versions(EditHistoryBook.PERSON, id);
        assertEquals(3, versions.size());
        assertEquals("See you at seven", versions.get(0).text);
        assertEquals(3L, versions.get(0).seq);
        assertEquals(T0 - 3_600_000L, versions.get(0).writtenMs);
        assertFalse(versions.get(0).first);
        assertEquals("See you at six", versions.get(1).text);
        assertEquals(T0 + 60_000L, versions.get(1).writtenMs);
        assertEquals("See you at five", versions.get(2).text);
        assertEquals(1L, versions.get(2).seq);
        assertTrue(versions.get(2).first);

        // A message of a group under the same row id is another message.
        EditHistoryBook.keep(EditHistoryBook.GROUP, id, "Bring dates", T0, true, "Bring water");
        assertEquals(1, EditHistoryBook.versions(EditHistoryBook.GROUP, id).size());
        assertEquals(3, EditHistoryBook.versions(EditHistoryBook.PERSON, id).size());

        // Nothing kept: no words, the same words, no row.
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, null, T0, false, "x");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "", T0, false, "x");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "Tomorrow", T0, false, "Tomorrow");
        EditHistoryBook.keep(EditHistoryBook.PERSON, 0L, "words", T0, false, "x");
        EditHistoryBook.keep(EditHistoryBook.PERSON, -1L, "words", T0, false, "x");
        EditHistoryBook.keep(null, "x");
        assertEquals(4, count());
        assertTrue(EditHistoryBook.versions(EditHistoryBook.PERSON, id + 1).isEmpty());
    }

    /**
     * The words an edit is about to replace: the first ones under the moment their bubble says, those of an edit under
     * the moment of that edit, and no longer the first.
     */
    @Test
    public void the_words_before_an_edit_carry_the_moment_they_were_written_and_are_first_only_once()
    {
        final Message theirs = new Message();
        theirs.id = 7L;
        theirs.text = "See you at five";
        theirs.sent_timestamp = T0;
        theirs.rcvd_timestamp = T0 + 5_000L;
        assertWas(EditHistoryBook.PERSON, 7L, "See you at five", T0, true, EditHistoryBook.was(theirs));
        theirs.edited = true;
        theirs.edited_timestamp = T0 / 1000L + 90L;
        assertWas(EditHistoryBook.PERSON, 7L, "See you at five", T0 + 90_000L, false, EditHistoryBook.was(theirs));

        final GroupMessage members = new GroupMessage();
        members.id = 9L;
        members.text = "Bring dates";
        // A member's live text says no time of its own: when it came (docs/MESSAGE-TIME-AND-EDITS.md section 2.4).
        members.sent_timestamp = T0;
        members.rcvd_timestamp = T0 + 5_000L;
        assertWas(EditHistoryBook.GROUP, 9L, "Bring dates", T0 + 5_000L, true, EditHistoryBook.was(members));
        members.edited = true;
        members.edited_timestamp = T0 / 1000L + 90L;
        assertWas(EditHistoryBook.GROUP, 9L, "Bring dates", T0 + 90_000L, false, EditHistoryBook.was(members));
    }

    private static void assertWas(final int kind, final long id, final String words, final long writtenMs,
                                  final boolean first, final EditHistoryBook.Was was)
    {
        assertEquals(kind, was.kind);
        assertEquals(id, was.messageId);
        assertEquals(words, was.words);
        assertEquals(writtenMs, was.writtenMs);
        assertEquals(first, was.first);
    }

    @Test
    public void a_message_keeps_twenty_versions_at_most_the_original_and_the_newest_always()
    {
        final long id = message(PERSON_C, "v30");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "v0", T0, true, "v1");
        for (int i = 1; i < 30; i++)
        {
            EditHistoryBook.keep(EditHistoryBook.PERSON, id, "v" + i, T0 + i * 1000L, false, "v" + (i + 1));
        }
        final List<EditHistoryBook.Version> versions = EditHistoryBook.versions(EditHistoryBook.PERSON, id);
        assertEquals(EditHistoryBook.MOST_VERSIONS, versions.size());
        // The 19 newest (seq 30 to 12), then the original (seq 1); seq 2 to 11 went, the oldest first.
        for (int i = 0; i < 19; i++)
        {
            assertEquals("v" + (29 - i), versions.get(i).text);
            assertEquals(30L - i, versions.get(i).seq);
        }
        assertEquals("v0", versions.get(19).text);
        assertTrue(versions.get(19).first);
        assertEquals(1L, versions.get(19).seq);
    }

    @Test
    public void a_message_keeps_thirty_two_kib_of_words_at_most_counted_in_utf8()
    {
        // A note of Saved Messages: an original of 2000 bytes, then versions of 1500 letters, 3000 bytes each.
        final long id = message(FavoritesChatHelper.CHAT_ID, "now");
        EditHistoryBook.keep(EditHistoryBook.PERSON, id, "a".repeat(2000), T0, true, "x");
        for (int i = 0; i < 20; i++)
        {
            EditHistoryBook.keep(EditHistoryBook.PERSON, id, i + "\u0628".repeat(1500), T0 + i, false, "x");
        }
        List<EditHistoryBook.Version> versions = EditHistoryBook.versions(EditHistoryBook.PERSON, id);
        long bytes = 0L;
        for (final EditHistoryBook.Version v : versions)
        {
            bytes += v.text.getBytes(StandardCharsets.UTF_8).length;
        }
        assertTrue(bytes <= EditHistoryBook.MOST_BYTES);
        // 2000 + 10 x 3001 fits, 2000 + 11 x 3001 does not: the original and the ten newest.
        assertEquals(11, versions.size());
        assertTrue(versions.get(0).text.startsWith("19"));
        assertTrue(versions.get(9).text.startsWith("10"));
        assertTrue(versions.get(10).first);

        // A version past the bound on its own stays while it is the newest, and goes first after it.
        final long other = message(FavoritesChatHelper.CHAT_ID, "now");
        EditHistoryBook.keep(EditHistoryBook.PERSON, other, "first", T0, true, "x");
        EditHistoryBook.keep(EditHistoryBook.PERSON, other, "b".repeat(EditHistoryBook.MOST_BYTES + 1), T0 + 1, false,
                             "x");
        assertEquals(2, EditHistoryBook.versions(EditHistoryBook.PERSON, other).size());
        EditHistoryBook.keep(EditHistoryBook.PERSON, other, "small", T0 + 2, false, "x");
        versions = EditHistoryBook.versions(EditHistoryBook.PERSON, other);
        assertEquals(2, versions.size());
        assertEquals("small", versions.get(0).text);
        assertEquals("first", versions.get(1).text);
    }

    @Test
    public void each_shape_of_delete_the_app_runs_takes_the_versions_of_the_rows_it_deletes()
    {
        final long personCA = edited(EditHistoryBook.PERSON, message(PERSON_C, "a"));
        final long personCB = edited(EditHistoryBook.PERSON, message(PERSON_C, "b"));
        final long personA = edited(EditHistoryBook.PERSON, message(PERSON_A, "c"));
        final long note = edited(EditHistoryBook.PERSON, message(FavoritesChatHelper.CHAT_ID, "d"));
        final long memberA = edited(EditHistoryBook.GROUP, groupMessage(GROUP, MEMBER, "e"));
        final long memberB = edited(EditHistoryBook.GROUP, groupMessage(GROUP, MEMBER, "f"));
        final long ours = edited(EditHistoryBook.GROUP, groupMessage(GROUP, "OWN", "g"));
        final long elsewhere = edited(EditHistoryBook.GROUP, groupMessage(OTHER_GROUP, MEMBER, "h"));
        // A row of a person and a row of a group under the same id: two messages.
        assertEquals(personCA, memberA);
        assertEquals(16, count());

        // Delete for me, Delete for everyone and the end of the timer: the row by its id.
        db.execSQL("DELETE FROM Message WHERE id = ?", new Object[]{personCA});
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, personCA));
        assertEquals(2, versionsOf(EditHistoryBook.GROUP, memberA));
        assertEquals(2, versionsOf(EditHistoryBook.PERSON, personCB));
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{memberA});
        assertEquals(0, versionsOf(EditHistoryBook.GROUP, memberA));
        assertEquals(2, versionsOf(EditHistoryBook.PERSON, personCB));
        assertEquals(12, count());

        // Clear history, Delete chat, Delete contact and Block: the chat's rows.
        db.execSQL("DELETE FROM Message WHERE tox_friendpubkey = ?", new Object[]{PERSON_C});
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, personCB));
        assertEquals(2, versionsOf(EditHistoryBook.PERSON, personA));

        // Remove system messages: one author's rows of the group (here a member's).
        db.execSQL("DELETE FROM GroupMessage WHERE group_identifier = ? AND tox_group_peer_pubkey = ?",
                   new Object[]{GROUP, MEMBER});
        assertEquals(0, versionsOf(EditHistoryBook.GROUP, memberB));
        assertEquals(2, versionsOf(EditHistoryBook.GROUP, ours));
        assertEquals(2, versionsOf(EditHistoryBook.GROUP, elsewhere));

        // Delete group and its Clear history: the group's rows.
        db.execSQL("DELETE FROM GroupMessage WHERE group_identifier = ?", new Object[]{GROUP});
        assertEquals(0, versionsOf(EditHistoryBook.GROUP, ours));
        assertEquals(2, versionsOf(EditHistoryBook.GROUP, elsewhere));
        assertEquals(6, count());

        // A profile imported over this one: every row, which a table with a trigger deletes one by one.
        db.execSQL("DELETE FROM Message");
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, personA));
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, note));
        db.execSQL("DELETE FROM GroupMessage");
        assertEquals(0, count());
        // And the table emptied after the rows, for what no trigger saw.
        EditHistoryBook.keep(EditHistoryBook.GROUP, 777L, "of no row", T0, true, "x");
        assertEquals(1, count());
        EditHistoryBook.everythingGone();
        assertEquals(0, count());
    }

    @Test
    public void a_step_that_builds_the_table_again_loses_its_trigger_and_the_start_sets_it_and_sweeps()
    {
        final long kept = edited(EditHistoryBook.PERSON, message(PERSON_C, "kept"));
        final long gone = edited(EditHistoryBook.PERSON, message(PERSON_C, "gone"));
        final long group = edited(EditHistoryBook.GROUP, groupMessage(GROUP, MEMBER, "group"));
        final long orphan = 9999L;
        EditHistoryBook.keep(EditHistoryBook.GROUP, orphan, "of no row", T0, true, "x");
        // As the app's steps build a table of messages again: the rows with their ids, the triggers not.
        db.execSQL("CREATE TABLE `__temp_Message` AS SELECT * FROM `Message`");
        db.execSQL("DROP TABLE `Message`");
        db.execSQL("ALTER TABLE `__temp_Message` RENAME TO `Message`");
        assertEquals(0, schema("trigger", EditHistoryBook.TABLE + "_of_Message", "Message"));
        assertEquals(7, count());
        db.execSQL("DELETE FROM Message WHERE id = ?", new Object[]{gone});
        assertEquals(2, versionsOf(EditHistoryBook.PERSON, gone));

        EditHistoryBook.start();
        assertEquals(1, schema("trigger", EditHistoryBook.TABLE + "_of_Message", "Message"));
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, gone));
        assertEquals(0, versionsOf(EditHistoryBook.GROUP, orphan));
        assertEquals(2, versionsOf(EditHistoryBook.PERSON, kept));
        assertEquals(2, versionsOf(EditHistoryBook.GROUP, group));
        db.execSQL("DELETE FROM Message WHERE id = ?", new Object[]{kept});
        assertEquals(0, versionsOf(EditHistoryBook.PERSON, kept));
    }

    /**
     * The ways a message goes that delete no row of it, each read from its source: a profile imported over this one
     * empties the table with the messages; Delete profile and Erase everything delete the folder of the database the
     * table is in, and the book keeps nothing anywhere else; a restore builds its database by the steps, with no
     * versions written into it.
     */
    @Test
    public void the_ways_that_delete_no_row_take_the_table_whole()
    {
        final String imported = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "HelperGeneric.java"),
                "static void import_toxsave_file_unsecure(final Context context, @NonNull final File f_src)"));
        ChatPinsTest.assertInOrder(imported, "orma.deleteFromMessage().execute();",
                                   "orma.deleteFromGroupMessage().execute();", "EditHistoryBook.everythingGone();");

        final String book = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "EditHistoryBook.java"));
        for (final String elsewhere : new String[]{"SharedPreferences", "getDir(", "getFilesDir", "getCacheDir",
                                                   "java.io", "newFile(", "Context"})
        {
            assertFalse(elsewhere, book.contains(elsewhere));
        }
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "DbSecretKeyStorage.java"),
                                                       "static void wipeUserProfile(final Context context)")).contains(
                "deleteRecursive(context,context.getDir(\"dbs\",Context.MODE_PRIVATE));"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AppLockHelper.java"),
                                                       "static void finishErase(final Context c)")).contains(
                "DbSecretKeyStorage.wipeUserProfile(c);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "StartMainActivityWrapper.java")),
                                   "if(AppLockHelper.erasePending(this))", "AppLockHelper.finishErase(this);",
                                   "ProfileDetailsActivity.finishPendingWipe(this);");
        final String pending = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "ProfileDetailsActivity.java"),
                "static void finishPendingWipe(final Context context)"));
        assertTrue(pending.contains("DbSecretKeyStorage.wipeUserProfile(context);"));

        final String restore = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AndroidBackupImport.java"));
        assertTrue(restore.contains("MainActivity.open_profile_database(database.getAbsolutePath(),key);"));
        assertFalse(restore.contains("EditHistory"));
        assertFalse(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AndroidBackupSource.java")).contains("EditHistory"));
    }

    /** Every way a message goes that the design names deletes its row, so the trigger takes its versions. */
    @Test
    public void the_ways_a_message_goes_delete_its_row()
    {
        final String delete = ChatPinsTest.read(JAVA + "HelperMessageDelete.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(delete, "private static void deleteLocalFriendMessage("))
                               .contains("orma.deleteFromMessage().idEq(m.id).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(delete, "static void handleIncomingFriendDelete(")).contains(
                "deleteLocalFriendMessage(m);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(delete, "static void deleteFriendMessageHere(")).contains(
                "deleteLocalFriendMessage(m);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(delete, "static void deleteGroupMessageHere(")).contains(
                "orma.deleteFromGroupMessage().idEq(gm.id).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(delete, "static void handleIncomingGroupDelete(")).contains(
                "orma.deleteFromGroupMessage().idEq(gm.id).execute();"));
        final String main = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "MainActivity.java"));
        assertTrue(main.contains("orma.deleteFromMessage().idEq(message_id_to_delete).execute();"));
        assertTrue(main.contains("orma.deleteFromGroupMessage().idEq(message_id_to_delete).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "FriendHistory.java"),
                                                       "static void clearHere(")).contains(
                "orma.deleteFromMessage().tox_friendpubkeyEq(friendPubkey).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "HelperFriend.java"),
                                                       "static void delete_friend_all_messages(")).contains(
                "orma.deleteFromMessage().tox_friendpubkeyEq(friend_pubkey).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "FriendListHolder.java"),
                                                       "static void delete_friend_now(")).contains(
                "delete_friend_all_messages(pubkey);"));
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "public void onDossierBlock()")).contains(
                "removeContact(key);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void removeContact(")).contains(
                "FriendListHolder.delete_friend_now(key);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "HelperGroup.java"),
                                                       "static void delete_group_all_messages(")).contains(
                "orma.deleteFromGroupMessage().group_identifierEq(group_identifier.toLowerCase()).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupListHolder.java"),
                                                       "static void delete_group_now(")).contains(
                "delete_group_all_messages(f2.group_identifier);"));
        final String dossier = ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "private static void clearHistoryHere(")).contains(
                "TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).execute();"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void askRemoveSystem()")).contains(
                "TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).tox_group_peer_pubkeyEq("));
    }

    /**
     * Each edit keeps the words it replaces once its row took it: read before the update, kept after it, so a failed
     * update keeps nothing; an edit that waited for its message keeps the words the message came with as the original.
     */
    @Test
    public void each_edit_keeps_the_words_it_replaced_once_the_row_took_it()
    {
        final String edits = ChatPinsTest.read(JAVA + "HelperMessageEdit.java");
        final String[][] ways = {
                {"private static void applyFriendEdit(", "EditHistoryBook.was(m);", "orma.updateMessage().idEq(m.id)"},
                {"static boolean sendOwnFriendEdit(", "EditHistoryBook.was(m);", "orma.updateMessage().idEq(m.id)"},
                {"static void handleIncomingGroupEdit(", "EditHistoryBook.was(gm);",
                 "orma.updateGroupMessage().idEq(gm.id)"},
                {"static boolean sendOwnGroupEdit(", "EditHistoryBook.was(gm);",
                 "orma.updateGroupMessage().idEq(gm.id)"},
                {"static boolean editLocalDirectMessage(", "EditHistoryBook.was(m);",
                 "orma.updateMessage().idEq(m.id)"}};
        for (final String[] way : ways)
        {
            final String body = ChatPinsTest.bare(ChatPinsTest.body(edits, way[0]));
            ChatPinsTest.assertInOrder(body, "finalEditHistoryBook.Waswas=" + way[1], way[2], "execute();",
                                       "EditHistoryBook.keep(was,newText);");
        }
        final String came = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "HelperMessage.java"),
                                                                "static long insert_into_message_db("));
        ChatPinsTest.assertInOrder(came, "finalStringcameWith=m.text;", "HelperMessageEdit.consume_pending_edit(m)",
                                   "orma.updateMessage().idEq(row_id).text(m.text).edited(true)", "execute();",
                                   "EditHistoryBook.keep(EditHistoryBook.PERSON,row_id,cameWith,"
                                   + "EditHistoryBook.firstMs(m),true,m.text);");
    }

    // ---- helpers ----

    private long message(final String chat, final String text)
    {
        db.execSQL("INSERT INTO Message (message_id, tox_friendpubkey, direction, TOX_MESSAGE_TYPE, read, is_new,"
                   + " text, sent_timestamp, rcvd_timestamp) VALUES (1, ?, 1, 0, 1, 0, ?, ?, ?)",
                   new Object[]{chat, text, T0, T0});
        return number("SELECT last_insert_rowid()");
    }

    private long groupMessage(final String group, final String author, final String text)
    {
        db.execSQL("INSERT INTO GroupMessage (group_identifier, tox_group_peer_pubkey, direction, TOX_MESSAGE_TYPE,"
                   + " read, is_new, text, sent_timestamp, rcvd_timestamp) VALUES (?, ?, 0, 0, 1, 0, ?, ?, ?)",
                   new Object[]{group, author, text, T0, T0});
        return number("SELECT last_insert_rowid()");
    }

    /** Two versions of the message of row {@code id}: its original and one edit. */
    private long edited(final int kind, final long id)
    {
        EditHistoryBook.keep(kind, id, "first words", T0, true, "second words");
        EditHistoryBook.keep(kind, id, "second words", T0 + 1000L, false, "words now");
        return id;
    }

    private int versionsOf(final int kind, final long id)
    {
        return EditHistoryBook.versions(kind, id).size();
    }

    private int count()
    {
        return (int) number("SELECT COUNT(*) FROM `" + EditHistoryBook.TABLE + "`");
    }

    private int schema(final String type, final String name, final String table)
    {
        final List<String> args = new ArrayList<>();
        args.add(type);
        args.add(name);
        args.add(table);
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE type = ? AND name = ? AND tbl_name = ?",
                                    args.toArray(new String[0])))
        {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    private long number(final String sql)
    {
        try (Cursor c = db.rawQuery(sql, null))
        {
            c.moveToFirst();
            return c.getLong(0);
        }
    }
}
