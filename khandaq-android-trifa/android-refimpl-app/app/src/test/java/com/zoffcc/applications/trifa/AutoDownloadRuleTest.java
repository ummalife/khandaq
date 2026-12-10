package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 2, automatic download): the one rule of what comes without a tap, for
 * a person's file and a group file, held against the shared vectors (autoDownload, the cases of a phone), and where
 * each path asks it (the source, comments left out).
 */
public class AutoDownloadRuleTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static JsonObject vectors;
    private static final long MIB = 1024L * 1024L;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Test
    public void the_limits_are_the_ones_of_the_vectors()
    {
        final JsonObject c = vectors.getAsJsonObject("constants");
        assertEquals(c.get("phoneAutoBytes").getAsLong(), AutoDownloadPreference.PHONE_AUTO_BYTES);
        assertEquals(c.get("voiceAutoBytes").getAsLong(), AutoDownloadPreference.VOICE_AUTO_BYTES);
        assertEquals(c.get("v1GroupCapBytes").getAsLong(), AutoDownloadPreference.PHONE_AUTO_BYTES);
    }

    @Test
    public void every_case_of_a_phone_answers_as_the_vectors_say()
    {
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonArray("autoDownload"))
        {
            final JsonObject v = e.getAsJsonObject();
            if (!"phone".equals(v.get("device").getAsString()))
            {
                continue;
            }
            cases++;
            final int mode = mode(v.get("choice").getAsString());
            final boolean onWifi = v.get("onWifi").getAsBoolean();
            final long size = v.get("size").getAsLong();
            final boolean voice = v.get("voice").getAsBoolean();
            final boolean community = v.get("community").getAsBoolean();
            final boolean auto = "auto".equals(v.get("expect").getAsString());
            assertEquals(v.toString(), auto, AutoDownloadPreference.comesByItself(mode, onWifi, size, voice, community));
            if (!community)
            {
                // A person's file, the three switches on as they are by default, with their caps (TRIFAGlobals, which
                // a JVM test cannot load): the same answer.
                assertEquals(v.toString(), auto,
                             AutoDownloadPreference.allows(mode, onWifi, true, true, true, size, null, voice,
                                                           12L * MIB, 200L * MIB, 200L * MIB));
            }
        }
        assertEquals("the cases of a phone", 15, cases);
    }

    @Test
    public void a_voice_note_is_one_by_its_name()
    {
        assertTrue(AutoDownloadPreference.isVoiceNoteName("rec_2026_1a2b.file.m4a"));
        assertTrue(AutoDownloadPreference.isVoiceNoteName("REC.FILE.M4A"));
        assertFalse(AutoDownloadPreference.isVoiceNoteName(".file.m4a"));
        assertFalse(AutoDownloadPreference.isVoiceNoteName("song.m4a"));
        assertFalse(AutoDownloadPreference.isVoiceNoteName("song.mp3"));
        assertFalse(AutoDownloadPreference.isVoiceNoteName("a.file.m4a.zip"));
        assertFalse(AutoDownloadPreference.isVoiceNoteName(null));
    }

    @Test
    public void each_path_asks_the_rule() throws Exception
    {
        // A person's file: a voice note by its name, no longer any sound.
        final String person = flat(body(code("HelperFiletransfer.java"), "static boolean auto_download_allows("));
        assertTrue(person.contains("final boolean voice = AutoDownloadPreference.isVoiceNoteName(name);"));
        assertFalse(person.contains("audio/"));
        final String group = flat(body(code("HelperFiletransfer.java"), "static boolean attachment_comes_by_itself("));
        assertTrue(group.contains("AutoDownloadPreference.comesByItself(mode, (mode == 1) && is_on_wifi(), size,"
                                  + " AutoDownloadPreference.isVoiceNoteName(name), false);"));

        final String helper = code("HelperGroup.java");
        // KHANDAQ (inbox #106): a file declined or cancelled here first comes on a tap alone (GroupFileStopTest).
        // KHANDAQ (parity GRP-09): with the key of who sent it, so that a member hidden here sends nothing that comes
        // by itself (docs/DESIGN-group-mentions-hidden.md 3.3 rule 5).
        assertTrue(flat(helper).contains("static boolean ngc_incoming_download_allowed(final String groupId, final"
                                         + " String msgIdHash, final String fileName, final long size) { return"
                                         + " ngc_incoming_download_allowed(groupId, msgIdHash, fileName, size, null); }"));
        assertTrue(flat(helper).contains("final long size, @Nullable final String author) { if"
                                         + " (is_ngc_incoming_stopped(groupId, msgIdHash)) { return false; } if"
                                         + " (GroupHiddenMembers.isHidden(groupId, author)) { return"
                                         + " is_ngc_manual_download_requested(groupId, msgIdHash); } return"
                                         + " KhandaqCommunity.fileComesByItself(groupId,"
                                         + " HelperFiletransfer.attachment_comes_by_itself(fileName, size)) ||"
                                         + " is_ngc_manual_download_requested(groupId, msgIdHash); }"));
        assertTrue(flat(helper).contains("return (m != null) && ngc_incoming_download_allowed(m.group_identifier,"
                                         + " m.msg_id_hash, m.file_name, m.filesize, (m.direction == 0) ?"
                                         + " m.tox_group_peer_pubkey : null);"));
        assertTrue(flat(helper).contains("ngc_incoming_download_allowed(group_id, m.msg_id_hash, m.file_name,"
                                         + " m.filesize, peer_pubkey)"));
        assertTrue(flat(helper).contains("ngc_incoming_download_allowed(group_identifier, message_id_hash, filename,"
                                         + " (file_byte_buf == null) ? 0L : file_byte_buf.length,"
                                         + " original_sender_peerpubkey)"));
        // The offer of a group file is known by its name, its size and its sender; a chunk before it, by the mode alone.
        final String ngc = flat(code("NgcGroupFileTransfer.java"));
        assertTrue(ngc.contains("HelperGroup.ngc_incoming_download_allowed(groupId, msgIdHex, displayFilename,"
                                + " totalSize, beginFromPubkey)"));
        assertEquals(1, count(ngc, "HelperGroup.ngc_incoming_download_allowed(groupId, msgIdHex)"));
        // Every entry, album cell and retry asks it with its message: nothing asks the mode alone for a known file.
        for (final String file : new String[]{"AirFileEntry.java", "ChatMediaHelper.java",
                                              "ChatTransferProgressHelper.java",
                                              "GroupMessageListHolder_file_incoming_state_cancel.java",
                                              "MediaAlbumUi.java", "HelperGroup.java"})
        {
            assertFalse(file, code(file).matches("(?s).*ngc_incoming_download_allowed\\(\\w+\\.group_identifier,"
                                                 + " \\w+\\.msg_id_hash\\).*"));
        }
    }

    private static int mode(final String choice)
    {
        switch (choice)
        {
            case "never":
                return 0;
            case "wifiOnly":
                return 1;
            case "always":
                return 2;
            default:
                throw new AssertionError("no choice " + choice + " on a phone");
        }
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static String code(final String file) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + file);
            if (f.isFile())
            {
                return AntispamOnRequestTest.code(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError(file + " not found from " + new File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }
}
