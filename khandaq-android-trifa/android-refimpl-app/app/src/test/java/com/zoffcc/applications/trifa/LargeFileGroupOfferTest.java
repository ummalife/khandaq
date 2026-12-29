package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a group file over 200 MiB goes as the v2 offer. Its packets carry
 * version 0x02, its BEGIN the hash of the file and of the notice for old members; a new member hides that notice and
 * takes the file only by a tap, with room for it, and checks it whole by its hash. The packets and the rules are
 * tested here; what calls toxcore is read from the sources (comments left out).
 */
public class LargeFileGroupOfferTest
{
    private static final long MIB = 1024L * 1024L;
    private static final byte[] MSG_ID = new byte[32];
    private static final String RES = "src/main/res/";
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";

    @Test
    public void the_version_of_a_group_file_follows_its_size()
    {
        assertEquals(0x01, NgcGroupFileTransfer.versionOf(1L));
        assertEquals(0x01, NgcGroupFileTransfer.versionOf(200L * MIB));
        assertEquals(0x02, NgcGroupFileTransfer.versionOf(200L * MIB + 1L));
        assertEquals(0x02, NgcGroupFileTransfer.versionOf(2048L * MIB));
    }

    @Test
    public void the_chunks_and_requests_of_a_v2_file_carry_its_version_and_the_layout_of_v1()
    {
        final byte[] payload = {1, 2, 3};
        final byte[] v1 = NgcGroupFileTransfer.buildChunkPacket(MSG_ID, 7, payload, payload.length, (byte) 0x01);
        final byte[] v2 = NgcGroupFileTransfer.buildChunkPacket(MSG_ID, 7, payload, payload.length, (byte) 0x02);
        assertEquals(NgcGroupFileTransfer.FILE_CHUNK_HEADER + 3, v2.length);
        assertEquals(0x02, v2[6]);
        assertEquals(NgcGroupFileTransfer.PKT_FILE_CHUNK, v2[7]);
        v1[6] = 0x02;
        assertArrayEquals("only the version differs", v1, v2);

        final byte[][] listed = NgcGroupFileTransfer.buildListedFileRequestPackets(MSG_ID, new int[]{0, 58_115},
                                                                                   (byte) 0x02);
        assertEquals(1, listed.length);
        assertEquals(0x02, listed[0][6]);
        assertEquals(NgcGroupFileTransfer.PKT_FILE_REQUEST, listed[0][7]);
        final byte[] whole = NgcGroupFileTransfer.buildFileRequestPacket(MSG_ID, 3, null, (byte) 0x02);
        assertEquals(0x02, whole[6]);
        // The calls of before stay v1, so a file up to 200 MiB goes as every client takes it.
        assertEquals(0x01, NgcGroupFileTransfer.buildListedFileRequestPackets(MSG_ID, new int[]{1})[0][6]);
        assertEquals(0x01, NgcGroupFileTransfer.buildFileRequestPacket(MSG_ID, 3, null)[6]);
    }

    @Test
    public void the_notice_is_the_one_of_the_vectors_in_all_four_languages() throws Exception
    {
        final JsonObject begin = JsonParser.parseString(read(VECTORS)).getAsJsonObject().getAsJsonObject("beginV2");
        final String en = string(read(RES + "values/strings_air_files.xml"), "air_file_update_notice_format", "en");
        final String notice = LargeFileOffer.noticeText(en, begin.get("name").getAsString(), "1.2 GB");
        assertEquals(begin.get("noticeText").getAsString(), notice);
        assertEquals(begin.get("expectNoticeHashHex").getAsString(),
                     GroupFileHashes.hex(LargeFileRules.noticeHash(notice)));

        final String[][] expected = {
                {"values-ru", "⁨clip.mp4⁩ (1.2 GB): обновите Khandaq, чтобы получить этот файл."},
                {"values-ar", "⁨clip.mp4⁩ (1.2 GB): حدّث Khandaq لتحصل على هذا الملف."},
                {"values-zh-rCN", "⁨clip.mp4⁩（1.2 GB）：请更新 Khandaq 以接收此文件。"},
        };
        for (final String[] language : expected)
        {
            final String format = string(read(RES + language[0] + "/strings_air_files.xml"),
                                         "air_file_update_notice_format", language[0]);
            final String text = LargeFileOffer.noticeText(format, "clip.mp4", "1.2 GB");
            assertEquals(language[0], language[1], text);
            // A member of any language hides it: it reads like a notice.
            assertTrue(language[0], LargeFileNotices.looksLikeNotice(text));
        }
        // A name that holds "%2$s" stays a name.
        assertEquals("⁨a%2$s.mp4⁩ (1 GB): update Khandaq to get this file.",
                     LargeFileOffer.noticeText(en, "a%2$s.mp4", "1 GB"));
    }

    @Test
    public void a_new_member_hides_the_notice_whose_begin_came_before_it_or_within_10_s()
    {
        final MemoryStore store = new MemoryStore();
        final LargeFileNotices notices = new LargeFileNotices(store);
        final String text = LargeFileOffer.noticeText("%1$s (%2$s): update Khandaq to get this file.", "clip.mp4",
                                                      "1.2 GB");
        final byte[] hash = LargeFileRules.noticeHash(text);

        // The BEGIN first, as toxcore hands them over on one connection.
        notices.beginCame("GROUP", "aa", hash, 1_000L);
        assertEquals(LargeFileNotices.Fate.HIDE, notices.textCame("group", "AA", text, 1_200L));

        // The text first: held, then hidden when the BEGIN comes within 10 s, shown when it does not.
        assertEquals(LargeFileNotices.Fate.HOLD, notices.textCame("group", "BB", text, 5_000L));
        notices.beginCame("group", "BB", hash, 15_000L);
        assertEquals(LargeFileNotices.Fate.HIDE, notices.release("group", "BB", text, 5_000L));
        assertEquals(LargeFileNotices.Fate.HOLD, notices.textCame("group", "CC", text, 5_000L));
        assertEquals(LargeFileNotices.Fate.SHOW, notices.release("group", "CC", text, 5_000L));

        // Another sender, another group or another text is not hidden by that BEGIN.
        assertEquals(LargeFileNotices.Fate.HOLD, notices.textCame("other", "AA", text, 1_200L));
        assertEquals(LargeFileNotices.Fate.HOLD,
                     notices.textCame("group", "AA", text.replace("clip", "clap"), 1_200L));

        // A text that does not read like a notice never waits.
        assertEquals(LargeFileNotices.Fate.SHOW, notices.textCame("group", "AA", "update Khandaq", 1_200L));
        assertEquals(LargeFileNotices.Fate.SHOW, notices.textCame("group", "AA", "⁨clip⁩ is here", 1_200L));

        // The history brings no BEGIN later: hidden when one ever came, in this run or an earlier one.
        final LargeFileNotices afterRestart = new LargeFileNotices(store);
        assertEquals(LargeFileNotices.Fate.HIDE, afterRestart.syncedTextCame("group", "aa", text));
        assertEquals(LargeFileNotices.Fate.SHOW, afterRestart.syncedTextCame("group", "dd", text));
    }

    @Test
    public void a_held_notice_given_back_is_taken_once()
    {
        final LargeFileNotices notices = new LargeFileNotices(null);
        final String text = "⁨clip.mp4⁩ (1.2 GB): update Khandaq to get this file.";
        assertFalse(notices.takeReleased(3L, 4L, 5L, text));
        notices.markReleased(3L, 4L, 5L, text);
        assertFalse(notices.takeReleased(3L, 4L, 6L, text));
        assertTrue(notices.takeReleased(3L, 4L, 5L, text));
        assertFalse(notices.takeReleased(3L, 4L, 5L, text));
    }

    @Test
    public void a_held_notice_goes_back_under_the_number_its_sender_has_then()
    {
        final String alice = "AA11";
        final java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
        // Still there under the same number: the number is not looked up again.
        assertEquals(5L, LargeFileNotices.peerAtRelease(alice, 5L, "aa11", () -> {
            asked.incrementAndGet();
            return 9L;
        }));
        assertEquals(0, asked.get());
        // Left and came back meanwhile: the number the key has now.
        assertEquals(9L, LargeFileNotices.peerAtRelease(alice, 5L, null, () -> 9L));
        // Left, and number 5 went to someone who came: not under 5, not at all.
        assertEquals(-1L, LargeFileNotices.peerAtRelease(alice, 5L, "BB22", () -> -2L));
        assertEquals(-1L, LargeFileNotices.peerAtRelease(alice, 5L, null, () -> -2L));
        // A sender without a key goes back as it came.
        assertEquals(5L, LargeFileNotices.peerAtRelease(null, 5L, "BB22", () -> -2L));
    }

    @Test
    public void the_hashes_of_a_file_are_kept_by_group_and_message()
    {
        final MemoryStore store = new MemoryStore();
        final byte[] file = LargeFileRules.sha256("clip".getBytes(StandardCharsets.UTF_8));
        final byte[] notice = LargeFileRules.noticeHash("notice");
        GroupFileHashes.put(store, "GROUP", "ABCD", new GroupFileHashes.Pair(file, notice));
        final GroupFileHashes.Pair kept = GroupFileHashes.get(store, "group", "abcd");
        assertArrayEquals(file, kept.file);
        assertArrayEquals(notice, kept.notice);
        // A value that is not two hashes is none.
        store.put(GroupFileHashes.key("group", "ef"), "00:11");
        assertEquals(null, GroupFileHashes.get(store, "group", "ef"));
        GroupFileHashes.forget(store, "group", "abcd");
        assertEquals(null, GroupFileHashes.get(store, "group", "abcd"));
    }

    @Test
    public void a_large_copy_takes_the_hash_of_what_it_read() throws IOException
    {
        assertTrue("no size known", GroupOutgoingCopy.hashesWhileCopied(0L, true));
        assertFalse(GroupOutgoingCopy.hashesWhileCopied(200L * MIB, true));
        assertTrue(GroupOutgoingCopy.hashesWhileCopied(200L * MIB + 1L, true));
        // With v2 sending off no copy is hashed: no group file over 200 MiB goes.
        assertFalse(GroupOutgoingCopy.hashesWhileCopied(0L, false));
        assertFalse(GroupOutgoingCopy.hashesWhileCopied(200L * MIB + 1L, false));
        assertTrue(code("GroupOutgoingCopy.java").contains(
                "hashesWhileCopied(expectedBytes, LargeFileRules.GROUP_V2_SEND)"));

        final byte[] bytes = new byte[300_000];
        for (int i = 0; i < bytes.length; i++)
        {
            bytes[i] = (byte) (i * 31);
        }
        final GroupOutgoingCopy.CountingInput in =
                GroupOutgoingCopy.CountingInput.of(new ByteArrayInputStream(bytes)).hashing();
        assertEquals(5L, in.skip(5L));
        final byte[] buffer = new byte[65_536];
        while (in.read(buffer) != -1)
        {
            // read to the end
        }
        assertEquals(bytes.length, in.count);
        assertArrayEquals("a skipped byte is hashed too", LargeFileRules.sha256(bytes), in.digest.digest());
        assertArrayEquals(LargeFileRules.sha256(bytes), GroupFileHashes.sha256Of(new ByteArrayInputStream(bytes)));
    }

    @Test
    public void a_v2_offer_goes_with_its_hashes_and_its_notice_after_the_begin() throws Exception
    {
        final String ngc = code("NgcGroupFileTransfer.java");
        final String send = body(ngc, "private static void sendChunkedFrom(");
        assertFalse(send.contains("fileSize > KHANDAQ_V1_FILE_TRANSFER_BYTES"));
        final int begin = send.indexOf("send.begin()");
        final int notice = send.indexOf("LargeFileOffer.sendNotice(");
        assertTrue("the notice goes right after the BEGIN", begin > 0 && notice > begin);
        assertTrue(send.contains("beginPacketFor(g, msgId, fileSize, totalChunks, version, notice, toGroup)"));
        assertTrue(send.contains("(version == VERSION_V2) && !LargeFileOffer.noticeSent(g)"));
        assertTrue(send.contains("buildChunkPacket(msgId, idx, readBuf, toRead, version)"));
        final String selective = body(ngc, "private static void sendGroupFileSelectiveOnWorker(");
        assertTrue(selective.contains("beginPacketFor(g, msgId, fileSize, totalChunks, version, personal, false)"));
        assertTrue(selective.contains("buildChunkPacket(msgId, idx, readBuf, toRead, version)"));
        assertTrue(body(ngc, "static byte[] beginPacketFor(").contains(
                "LargeFileRules.beginV2(msgId, g.file_name, fileSize, hashes.file, hashes.notice, 0)"));
        // The hash is taken while the picked file is copied, not by a read of its own.
        assertTrue(code("GroupOutgoingCopy.java").contains("in.hashing()"));
    }

    @Test
    public void a_member_takes_a_v2_file_by_a_tap_with_room_for_it_and_checks_it_whole() throws Exception
    {
        final String main = code("MainActivity.java");
        assertTrue(body(main, "private static boolean routeNgcChunkedFileTransferPacket(").contains(
                "data[6] != NgcGroupFileTransfer.VERSION_V1 && data[6] != NgcGroupFileTransfer.VERSION_V2"));

        final String ngc = code("NgcGroupFileTransfer.java");
        final String begin = body(ngc, "static void handleIncomingBegin(");
        assertTrue(begin.contains("LargeFileRules.parseBeginV2("));
        assertTrue("version follows size", begin.contains("versionOf(v2.sizeBytes) != VERSION_V2"));
        assertTrue(begin.contains("LargeFileNotices.SHARED.beginCame(groupId, beginFromPubkey, v2.noticeHash"));
        assertTrue(begin.contains("((v2 != null) && !wantedV2(groupId, msgIdHex))"));
        assertTrue(body(ngc, "private static IncomingAssembly createAssembly(").contains("!roomFor("));
        final String chunk = body(ngc, "static void handleIncomingChunk(");
        assertTrue(chunk.contains("((data[6] == VERSION_V2) && !wantedV2(groupId, msgIdHex))"));
        final String apply = body(ngc, "private static void applyChunk(");
        assertTrue(apply.contains("data[6] != versionOf(asm.totalSize)"));
        assertTrue(apply.contains("checkWholeThenComplete("));
        final String check = body(ngc, "private static void checkWholeThenComplete(");
        assertTrue("off the tox thread", check.contains("CHECK_EXECUTOR.execute("));
        assertTrue(check.contains("LargeFileOffer.hasHash(asm.outPath, expected)"));
        assertTrue(check.contains("HASH_MISSES_BEFORE_FAIL"));
        assertTrue(body(ngc, "static void handleIncomingFileRequest(")
                           .contains("data[6] != versionOf(outgoing.filesize)"));
    }

    @Test
    public void the_receive_paths_hide_the_notice() throws Exception
    {
        final String group = code("HelperGroup.java");
        final String live = body(group, "static void android_tox_callback_group_message_cb_method_wrapper(");
        final int fate = live.indexOf("LargeFileNotices.SHARED.textCame(");
        assertTrue(fate > 0);
        assertTrue("before it is kept", fate < live.indexOf("insert_into_group_message_db("));
        assertTrue(live.contains("hold_large_file_notice("));
        final String hold = body(group, "private static void hold_large_file_notice(");
        assertTrue(hold.contains("LargeFileRules.NOTICE_HOLD_MS"));
        // The text goes back under the number its sender has 10 s later, and nowhere once they left.
        final int peer = hold.indexOf("LargeFileNotices.peerAtRelease(");
        assertTrue(peer > 0);
        assertTrue(hold.indexOf("if (sender_now < 0)", peer) > 0);
        assertTrue(hold.contains("android_tox_callback_group_message_cb_method_wrapper(group_number, sender_now,"));
        assertTrue(hold.contains("markReleased(group_number, sender_now,"));
        final String synced = body(group, "static void handle_incoming_sync_group_message(");
        final int hide = synced.indexOf("LargeFileNotices.SHARED.syncedTextCame(");
        assertTrue(hide > 0);
        assertTrue(hide < synced.indexOf("check_group_message_sequence_gap("));
    }

    /** g_opts of the tests. */
    private static final class MemoryStore implements LargeFileNotices.Store, GroupFileHashes.Store
    {
        private final Set<String> marks = new HashSet<>();
        private final java.util.Map<String, String> values = new java.util.HashMap<>();

        @Override
        public boolean has(final String key)
        {
            return marks.contains(key);
        }

        @Override
        public void put(final String key)
        {
            marks.add(key);
        }

        @Override
        public String get(final String key)
        {
            return values.get(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            values.put(key, value);
        }

        @Override
        public void remove(final String key)
        {
            values.remove(key);
        }
    }

    private static String code(final String name) throws IOException
    {
        return AntispamOnRequestTest.code(read("src/main/java/com/zoffcc/applications/trifa/" + name));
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
            else if (c == '}' && --depth == 0)
            {
                return text.substring(open, i + 1);
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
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
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
