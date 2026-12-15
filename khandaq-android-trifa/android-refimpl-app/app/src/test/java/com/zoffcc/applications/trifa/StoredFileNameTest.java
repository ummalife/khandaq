package com.zoffcc.applications.trifa;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (P0, 0.2.112): the name of a file of a group is always cleaned when its row is written or updated, and a
 * stored file is read or deleted only in its own folder: a stored name is joined into a path only when it is one part
 * of a path (HelperFiletransfer.path_inside_dir_or_null), checked inside the helpers of the store and at every place
 * that builds a path from a row; a name refused is logged by where, never by itself. A row an earlier version wrote
 * with a name that is refused still finds its file by its full path when that stands in its folder. The name of a file
 * that came is cleaned on every path it comes by (0x11, BEGIN 0x12, 0x03, 02 62/63 and a resume), and a file that
 * resumes goes on only in its folder.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StoredFileNameTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String DIR = "/vfs/files/ABCDEF0123/";
    private static final String[] REFUSED = {"../a.jpg", "a/../b.jpg", "../../x", "/abs/a.jpg", "a/b.jpg", "a\\b.jpg",
                                             "..\\a.jpg", ".", ".."};
    /** Names that came on any path: a parent, separators of both kinds, dot references and absolute names. */
    private static final String[] CAME = {"../a.jpg", "a/../../b.jpg", "/", "a/b.jpg", "\\", "a\\b.jpg", "..\\a.jpg",
                                          "..", ".", "...", ".hidden", "/data/local/tmp/a.jpg", "C:\\Temp\\a.jpg",
                                          "", null};

    @Before
    public void setUp()
    {
        ShadowLog.clear();
    }

    @Test
    public void a_stored_name_is_joined_into_a_path_only_in_its_folder()
    {
        for (final String name : REFUSED)
        {
            assertNull(name, HelperFiletransfer.path_inside_dir_or_null(DIR, name));
        }
        assertNull(HelperFiletransfer.path_inside_dir_or_null(DIR, ""));
        assertNull(HelperFiletransfer.path_inside_dir_or_null(DIR, null));
        assertNull(HelperFiletransfer.path_inside_dir_or_null(null, "a.jpg"));
        for (final String name : new String[]{"plan.pdf", "voice_1A2B3C4D.file.m4a", "..a.jpg", "a..b.jpg",
                                              "Report (1) ok.pdf", "фото.jpg"})
        {
            assertEquals(name, DIR + name, HelperFiletransfer.path_inside_dir_or_null(DIR, name));
            assertEquals(name, DIR + name, HelperFiletransfer.path_inside_dir_or_null(DIR.substring(0,
                    DIR.length() - 1), name));
        }
    }

    @Test
    public void a_refused_name_is_logged_by_where_never_by_itself()
    {
        assertNull(HelperFiletransfer.stored_path_or_null(DIR, "../secret.jpg", "test"));
        final List<ShadowLog.LogItem> items = ShadowLog.getLogsForTag("trifa.Hlp.Filetransfer");
        assertEquals(1, items.size());
        assertEquals("stored_path_or_null:refused at test", items.get(0).msg);
        assertFalse(items.get(0).msg.contains("secret"));
        // A name that passes, or none at all, says nothing.
        assertEquals(DIR + "a.jpg", HelperFiletransfer.stored_path_or_null(DIR, "a.jpg", "test"));
        assertNull(HelperFiletransfer.stored_path_or_null(DIR, "", "test"));
        assertEquals(1, ShadowLog.getLogsForTag("trifa.Hlp.Filetransfer").size());
    }

    @Test
    public void a_row_of_a_group_finds_its_stored_file_by_its_full_path_when_its_name_is_refused()
    {
        assertEquals("a.jpg", HelperFiletransfer.stored_name_of(DIR, "a.jpg", DIR + "other.jpg", "test"));
        for (final String name : REFUSED)
        {
            // The file it is kept in, in its folder.
            assertEquals(name, "kept_ab12.jpg", HelperFiletransfer.stored_name_of(DIR, name, DIR + "kept_ab12.jpg",
                                                                                 "test"));
            assertEquals(name, "kept_ab12.jpg",
                         HelperFiletransfer.stored_name_of(DIR.substring(0, DIR.length() - 1), name,
                                                           DIR + "kept_ab12.jpg", "test"));
            // Nothing in another folder, none when the full path names no file of its own, and none without one.
            assertNull(name, HelperFiletransfer.stored_name_of(DIR, name, "/vfs/files/OTHER/kept.jpg", "test"));
            assertNull(name, HelperFiletransfer.stored_name_of(DIR, name, DIR + "sub/kept.jpg", "test"));
            assertNull(name, HelperFiletransfer.stored_name_of(DIR, name, DIR, "test"));
            assertNull(name, HelperFiletransfer.stored_name_of(DIR, name, DIR + "..", "test"));
            assertNull(name, HelperFiletransfer.stored_name_of(DIR, name, null, "test"));
        }
    }

    /** Both updates of the row of a member's file write the name it is kept under, cleaned, as a new row has it. */
    @Test
    public void the_row_of_a_members_file_keeps_the_cleaned_name_after_an_update()
    {
        final String group = read(JAVA + "HelperGroup.java");
        assertFalse(bare(group).contains("file_name(displayName)"));
        assertInOrder(bare(body(group, "static void update_incoming_group_file_metadata(")),
                      "existing.file_name=HelperFiletransfer.sanitised_stored_filename(asm,displayName);",
                      "file_name(existing.file_name).");
        assertInOrder(bare(body(group, "static void handle_incoming_group_file_complete(")),
                      "existing.file_name=HelperFiletransfer.sanitised_stored_filename(asm,displayName);",
                      "file_name(existing.file_name).");
    }

    /** Every read and every delete of a stored file checks its path first, and uses the path it checked. */
    @Test
    public void every_read_and_delete_of_a_stored_file_checks_its_path()
    {
        final String generic = read(JAVA + "HelperGeneric.java");
        assertInOrder(bare(body(generic, "static void delete_vfs_file(String vfs_path_name, String vfs_file_name)")),
                      "HelperFiletransfer.stored_path_or_null(vfs_path_name,vfs_file_name,\"delete_vfs_file\");",
                      "if(path==null){return;}", "newinfo.guardianproject.iocipher.File(path);");
        assertInOrder(bare(body(generic, "static String copy_vfs_file_to_real_file(String src_path_name, String "
                                         + "src_file_name, String dst_path_name, String appl)")),
                      "HelperFiletransfer.stored_path_or_null(src_path_name,src_file_name,",
                      "if(src==null){returnnull;}", "newinfo.guardianproject.iocipher.File(src);");
        final String transfer = read(JAVA + "HelperFiletransfer.java");
        assertInOrder(bare(body(transfer, "static long get_vfs_file_length(String path_name, String file_name)")),
                      "stored_path_or_null(path_name,file_name,\"get_vfs_file_length\");",
                      "if(path==null){return-1L;}", "newinfo.guardianproject.iocipher.File(path);",
                      "newjava.io.File(path);");

        final String main = bare(body(read(JAVA + "MainActivity.java"),
                                      "static void delete_files_of_group_message(final GroupMessage m_to_delete)"));
        assertInOrder(main, "HelperFiletransfer.stored_name_of(m_to_delete.path_name,m_to_delete.file_name,",
                      "newinfo.guardianproject.iocipher.File(path)");
        assertFalse(main.contains("m_to_delete.path_name+\"/\"+m_to_delete.file_name"));
        assertInOrder(bare(body(read(JAVA + "AirGroupDossierActivity.java"),
                                "private static void deleteLocalCopy(final GroupMessage m)")),
                      "HelperFiletransfer.stored_name_of(m.path_name,m.file_name,m.filename_fullpath,",
                      "HelperGeneric.delete_vfs_file(m.path_name,name);");

        final String favorites = read(JAVA + "FavoritesChatHelper.java");
        assertInOrder(bare(body(favorites, "private static LocalFileSource resolveGroupMessageFileSource("
                                           + "final GroupMessage message)")),
                      "HelperFiletransfer.stored_name_of(message.path_name,message.file_name,",
                      "resolveStoredFileSource(message.path_name,name,message.filesize);");
        assertInOrder(bare(body(favorites, "private static LocalFileSource resolveStoredFileSource(")),
                      "HelperFiletransfer.stored_path_or_null(pathName,fileName,\"resolveStoredFileSource\")==null",
                      "get_vfs_file_length(pathName,fileName);");
        assertTrue(bare(body(read(JAVA + "BeginTailPictures.java"), "private static String pathOf("))
                           .contains("path=HelperFiletransfer.stored_path_or_null(g.path_name,g.file_name,"));
        assertTrue(bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                             "private static OutgoingFileSource openOutgoingFileSource(final GroupMessage g)"))
                           .contains("path=HelperFiletransfer.stored_path_or_null(g.path_name,g.file_name,"));
    }

    /**
     * The name a file that came is kept under: the display-safe one, always one part of a path, free or taken, and a
     * name that is one part already is kept as it is.
     */
    @Test
    public void a_name_that_came_is_kept_as_one_part_of_a_path()
    {
        assertEquals("_._a.jpg", HelperFiletransfer.cleaned_incoming_name("../a.jpg"));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name("/"));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name("\\"));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name(".."));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name("."));
        assertEquals("_data_local_tmp_a.jpg", HelperFiletransfer.cleaned_incoming_name("/data/local/tmp/a.jpg"));
        assertEquals("C__Temp_a.jpg", HelperFiletransfer.cleaned_incoming_name("C:\\Temp\\a.jpg"));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name(""));
        assertEquals("_", HelperFiletransfer.cleaned_incoming_name(null));
        for (final String name : CAME)
        {
            assertKeptInItsFolder("cleaning", name);
        }
        for (final String name : new String[]{"plan.pdf", "voice_1A2B3C4D.file.m4a", "a..b.jpg", "Report (1) ok.pdf",
                                              "фото.jpg"})
        {
            assertEquals(name, name, HelperFiletransfer.cleaned_incoming_name(name));
            assertEquals(name, name, HelperFiletransfer.incoming_local_name(name, n -> false));
        }
        // A name taken gets a random part before its extension, and stays one part of a path.
        final String taken = HelperFiletransfer.incoming_local_name("plan.pdf", "plan.pdf"::equals);
        assertTrue(taken, taken.startsWith("plan.pdf_") && taken.endsWith(".pdf"));
        assertTrue(taken, HelperFiletransfer.is_one_part_of_a_path(taken));
        assertFalse(HelperFiletransfer.is_one_part_of_a_path(null));
        assertFalse(HelperFiletransfer.is_one_part_of_a_path(""));
    }

    /** 0x11, a file in one packet: its row keeps the cleaned name, and its file is written by it. */
    @Test
    public void a_file_in_one_packet_keeps_a_cleaned_name()
    {
        final String live = bare(body(read(JAVA + "HelperGroup.java"),
                                      "static void handle_incoming_group_file(long group_number, long peer_id, "
                                      + "byte[] data, long length, long header)"));
        assertInOrder(live, "Stringfilename_corrected=get_incoming_filetransfer_local_filename(filename,"
                            + "group_id.toLowerCase());",
                      "m.file_name=filename_corrected;", "m.filename_fullpath=m.path_name+m.file_name;",
                      "newinfo.guardianproject.iocipher.File(m.path_name+\"/\"+m.file_name);");
        assertFalse(live.contains("m.file_name=filename;"));
        for (final String name : CAME)
        {
            assertKeptInItsFolder("0x11", name);
        }
    }

    /**
     * BEGIN 0x12: the entry of a file not taken and the assembly of one taken keep the cleaned name, and both rows of
     * it (its BEGIN, its end) keep the name of the assembly when it is one part of a path, else the cleaned one.
     */
    @Test
    public void a_file_that_begins_keeps_a_cleaned_name()
    {
        final String ngc = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(ngc, "static void handleIncomingBegin(")),
                      "meta.filename=get_incoming_filetransfer_local_filename(displayFilename,groupId);",
                      "meta.outPath=VFS_PREFIX+VFS_FILE_DIR+\"/\"+groupId+\"/\"+meta.filename;",
                      "HelperGroup.handle_incoming_group_file_begin(groupNumber,peerId,groupId,msgId,meta);");
        assertInOrder(bare(body(ngc, "private static IncomingAssembly createAssembly(")),
                      "finalStringlocalName=get_incoming_filetransfer_local_filename(displayFilename,groupId);",
                      "StringoutPath=vfsDir+localName;",
                      "asm.filename=outPath.substring(outPath.lastIndexOf('/')+1);", "asm.outPath=outPath;");
        final String group = read(JAVA + "HelperGroup.java");
        for (final String head : new String[]{"static void handle_incoming_group_file_begin(",
                                              "static void handle_incoming_group_file_complete("})
        {
            assertInOrder(bare(body(group, head)), "m.file_name=HelperFiletransfer.sanitised_stored_filename(asm,"
                                                   + "displayName);", "m.filename_fullpath=asm.outPath;");
        }
        for (final String name : CAME)
        {
            assertKeptInItsFolder("0x12", name);
            final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
            asm.displayFilename = name;
            asm.filename = HelperFiletransfer.incoming_local_name(name, n -> false);
            assertEquals(name, asm.filename, HelperFiletransfer.sanitised_stored_filename(asm, name));
            // An assembly that holds no such name: the row still keeps one part of a path.
            for (final String held : new String[]{null, "", name})
            {
                asm.filename = held;
                final String kept = HelperFiletransfer.sanitised_stored_filename(asm, name);
                assertTrue(name + " " + held + " -> " + kept, HelperFiletransfer.is_one_part_of_a_path(kept));
            }
            assertTrue(name, HelperFiletransfer.is_one_part_of_a_path(
                    HelperFiletransfer.sanitised_stored_filename(null, name)));
        }
    }

    /** 0x03, a file of the history of the group: its row keeps the cleaned name, and its file is written by it. */
    @Test
    public void a_file_of_the_history_keeps_a_cleaned_name()
    {
        final String group = read(JAVA + "HelperGroup.java");
        assertTrue(bare(body(group, "static void handle_incoming_sync_group_file(")).contains(
                "group_file_add_from_sync(group_identifier,syncer_pubkey,sender_peer_num,original_sender_peerpubkey,"
                + "file_byte_buf,filename,"));
        assertSyncRowKeepsTheCleanedName(group);
        for (final String name : CAME)
        {
            assertKeptInItsFolder("0x03", name);
        }
    }

    /** 02 62/63, a file served to a new member: it is stored by the path of the history, with its cleaned name. */
    @Test
    public void a_file_served_to_a_new_member_keeps_a_cleaned_name()
    {
        final String client = bare(read(JAVA + "NewMemberHistoryClient.java"));
        assertTrue(client.contains("HelperGroup.store_new_member_file(groupNumber,peerKey,p.author,p.ts,p.name,"
                                   + "p.filename,"));
        assertTrue(client.contains("HelperGroup.store_new_member_file(groupNumber,peerKey,v.head.author,v.head.ts,"
                                   + "v.head.name,v.head.filename,"));
        final String group = read(JAVA + "HelperGroup.java");
        assertTrue(bare(body(group, "static boolean store_new_member_file(")).contains(
                "group_file_add_from_sync(group_identifier,server_pubkey,sender_peer_num,author_key,bytes,filename,"));
        assertSyncRowKeepsTheCleanedName(group);
        for (final String name : CAME)
        {
            assertKeptInItsFolder("0262", name);
        }
    }

    /**
     * A file that resumes: its name is cleaned again, and it goes on in the file its row names only when that stands
     * in the group's folder, else in a new one there; its assembly keeps the name of the file it is written to.
     */
    @Test
    public void a_file_that_resumes_goes_on_only_in_its_folder()
    {
        final String ngc = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(ngc, "private static IncomingAssembly restoreAssemblyFromMessage(")),
                      "finalStringdisplayFilename=resolveDisplayFilenameFromMessage(message);",
                      "createAssembly(groupNumber,-1L,groupId,msgId,msgIdHex,displayFilename,message.filesize,"
                      + "chunkPayload,totalChunks,message);");
        final String create = bare(body(ngc, "private static IncomingAssembly createAssembly("));
        assertInOrder(create, "StringoutPath=vfsDir+localName;",
                      "HelperFiletransfer.kept_full_path_in_dir_or_null(vfsDir,dbMessage.filename_fullpath,",
                      "outPath=keptPath;", "asm.filename=outPath.substring(outPath.lastIndexOf('/')+1);");
        assertFalse(create.contains("outPath=dbMessage.filename_fullpath;"));

        for (final String name : CAME)
        {
            // An old row's own name is cleaned again by createAssembly.
            assertKeptInItsFolder("resume", name);
            // A row that names a file by such a name goes on in none ("..." and ".hidden" are names, not references).
            if ((name != null) && !HelperFiletransfer.is_one_part_of_a_path(name))
            {
                assertNull(name, HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, DIR + name, "test"));
            }
        }
        assertEquals(DIR + "kept_ab12.jpg",
                     HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, DIR + "kept_ab12.jpg", "test"));
        assertEquals(DIR + "kept_ab12.jpg",
                     HelperFiletransfer.kept_full_path_in_dir_or_null(DIR.substring(0, DIR.length() - 1),
                                                                     DIR + "kept_ab12.jpg", "test"));
        // Its group's folder by its id in either case, as rows have it.
        assertEquals("/vfs/files/abcdef0123/a.jpg",
                     HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, "/vfs/files/abcdef0123/a.jpg", "test"));
        for (final String elsewhere : new String[]{"/vfs/files/OTHER/a.jpg", DIR + "sub/a.jpg",
                                                   "/vfs/files/ABCDEF0123/../ABCDEF0123/a.jpg", "/data/local/tmp/a.jpg",
                                                   "a.jpg", DIR})
        {
            assertNull(elsewhere, HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, elsewhere, "test"));
        }
        ShadowLog.clear();
        assertNull(HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, "/vfs/files/OTHER/secret.jpg", "test"));
        final List<ShadowLog.LogItem> items = ShadowLog.getLogsForTag("trifa.Hlp.Filetransfer");
        assertEquals(1, items.size());
        assertEquals("stored_path_or_null:refused at test", items.get(0).msg);
        // A row that names no file says nothing.
        assertNull(HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, null, "test"));
        assertNull(HelperFiletransfer.kept_full_path_in_dir_or_null(DIR, "", "test"));
        assertEquals(1, ShadowLog.getLogsForTag("trifa.Hlp.Filetransfer").size());
    }

    /** The row of a file of the history keeps the cleaned name, and its file is written by it. */
    private static void assertSyncRowKeepsTheCleanedName(final String group)
    {
        final String sync = bare(body(group, "private static boolean group_file_add_from_sync("));
        assertInOrder(sync, "Stringfilename_corrected=get_incoming_filetransfer_local_filename(filename,"
                            + "group_id.toLowerCase());",
                      "m.file_name=filename_corrected;", "m.filename_fullpath=m.path_name+m.file_name;",
                      "newinfo.guardianproject.iocipher.File(m.path_name+\"/\"+m.file_name);");
        assertFalse(sync.contains("m.file_name=filename;"));
    }

    /** The name a path keeps for a name that came, free and taken, is one part of a path in the group's folder. */
    private static void assertKeptInItsFolder(final String path, final String came)
    {
        for (final boolean taken : new boolean[]{false, true})
        {
            final String kept = HelperFiletransfer.incoming_local_name(came, n -> taken);
            final String what = path + " " + came + " taken=" + taken + " -> " + kept;
            assertTrue(what, HelperFiletransfer.is_one_part_of_a_path(kept));
            assertFalse(what, kept.startsWith("."));
            assertEquals(what, DIR + kept, HelperFiletransfer.path_inside_dir_or_null(DIR, kept));
        }
    }
}
