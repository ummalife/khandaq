package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.Message;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 24, docs/LARGE-FILES.md section 11): a photo or a video of theirs before its bytes stands in the box of
 * its kind, by its name, with a mark, its caption under it; it stood as a file row until every byte was here, which for
 * a video of 155 MB from a computer to a large group takes hours. One that stopped says why, by the first that holds,
 * against the vectors every client runs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TheirFileBeforeBytesTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static JsonObject vectors;

    @BeforeClass
    public static void load() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    public void the_kind_of_a_file_before_its_bytes_and_its_box_are_those_of_the_vectors()
    {
        // The vectors are those of a phone that draws AVIF (AvifPhotoTest has the others).
        LargeFileRules.avifDrawn = Boolean.TRUE;
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("fileKind"))
        {
            final JsonObject one = element.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final JsonObject expect = one.getAsJsonObject("expect");
            final LargeFileRules.TheirFileKind kind = LargeFileRules.kindBeforeBytes(name);
            assertEquals(name, expect.get("kind").getAsString(), kind.name().toLowerCase(Locale.ROOT));
            final float box = LargeFileRules.boxBeforeShape(kind);
            if (expect.get("box").isJsonNull())
            {
                assertEquals(name, 0f, box, 0f);
                assertNull(name, AirFileEntry.beforeBytes(name));
            }
            else
            {
                final float want = expect.getAsJsonArray("box").get(0).getAsFloat()
                                   / expect.getAsJsonArray("box").get(1).getAsFloat();
                assertEquals(name, want, box, 1e-6f);
                assertEquals(name, kind, AirFileEntry.beforeBytes(name));
            }
            checked++;
        }
        LargeFileRules.avifDrawn = null;
        assertTrue(checked >= 20);
    }

    @Test
    public void why_a_file_stopped_is_that_of_the_vectors()
    {
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("stoppedNote"))
        {
            final JsonObject one = element.getAsJsonObject();
            final LargeFileRules.StoppedNote note = LargeFileRules.stoppedNote(one.get("byYou").getAsBoolean(),
                                                                               one.get("appClosed").getAsBoolean(),
                                                                               one.get("senderOnline").getAsBoolean());
            final String words = note.name().toLowerCase(Locale.ROOT).replace("_y", "Y").replace("_c", "C")
                                     .replace("_o", "O");
            assertEquals(one.toString(), one.get("expect").getAsString(), words);
            checked++;
        }
        assertTrue(checked >= 6);
    }

    @Test
    public void the_name_of_a_file_to_a_person_is_that_of_its_path_or_of_its_row()
    {
        final Message m = new Message();
        m.text = "how to get round the blocks.mp4\n155100000 bytes";
        assertEquals("how to get round the blocks.mp4", AirFileEntry.directFileName(m));
        m.filename_fullpath = "/data/files/received/clip.MOV";
        assertEquals("clip.MOV", AirFileEntry.directFileName(m));
        assertEquals(LargeFileRules.TheirFileKind.VIDEO, AirFileEntry.beforeBytes(AirFileEntry.directFileName(m)));
        final Message none = new Message();
        assertNull(AirFileEntry.directFileName(none));
    }

    @Test
    public void the_entry_draws_the_box_of_one_before_its_bytes_and_says_why_one_stopped()
    {
        final String entry = bare(read(JAVA + "AirFileEntry.java"));
        // The box: its kind by the name it came with, the plate, the mark, the first action on a tap, the box of its
        // kind and never one read from a part of the file.
        // KHANDAQ (task 26): a circle before its bytes is its own tile, never this box.
        assertTrue(entry.contains("e.before=(!circle&&!e.outgoing&&e.state!=State.DONE&&e.state!=State.PREPARING"
                                  + "&&!e.voice)?beforeBytes(e.fileName):null;if(v.preview!=null&&e.before!=null){showBefore("
                                  + "context,v,e);}"));
        // KHANDAQ (task 24, D1): the box of its kind unless the tail of its BEGIN gave its shape (BeginTailTest).
        assertInOrder(entry, "if(pictured&&e.before!=null){finalBeginTail.Tailtail=toldTail(e);"
                             + "size(v.frame,v.preview,", ":LargeFileRules.boxBeforeShape(e.before));",
                      "elseif(pictured){box(v,e);}");
        assertInOrder(bare(body(read(JAVA + "AirFileEntry.java"), "private static void showBefore(")),
                      "R.drawable.kq_ic_video:R.drawable.kq_ic_image", "finalView.OnClickListenerfirst=e.accept!=null?"
                                                                    + "e.accept:e.retry!=null?e.retry:e.cancel;",
                      "preview.setOnClickListener(first);", "preview.setVisibility(View.VISIBLE);");
        assertTrue(entry.contains("e.fileName=m.file_name;"));
        assertTrue(entry.contains("e.fileName=directFileName(m);"));
        // Why a file of a member stopped, before "did not send it again" of a tap that came to nothing.
        assertInOrder(entry, "e.note=stoppedText(context,LargeFileRules.stoppedNote(HelperGroup.is_ngc_incoming_stopped("
                             + "m.group_identifier,m.msg_id_hash),false,HelperGroup.is_group_message_sender_online(m)),"
                             + "groupSenderInSentence(context,m));",
                      "if(!outgoing&&GroupFileNotSentAgain.says(m.group_identifier,m.msg_id_hash))");
        // Its caption folds under the box in a chat with a person too.
        assertTrue(bare(read(JAVA + "ChatCaptionHelper.java")).contains(
                "returnAirFileEntry.beforeBytes(AirFileEntry.directFileName(m))!=null;"));
    }

    /**
     * KHANDAQ (task 24, 07.12.2026): the row of a member's file reads nothing of a photo or a video before its bytes,
     * so the box AirFileEntry draws stays as drawn. A load of a missing video put its play glyph, cropped to fill,
     * over the box (a blank white box on the emulator), and a load of a missing photo took its mark away.
     */
    @Test
    public void the_row_of_a_member_reads_nothing_of_a_file_before_its_bytes()
    {
        final String row = bare(read(JAVA + "GroupMessageListHolder_file_incoming_state_cancel.java"));
        assertInOrder(row, "finalbooleanboxBeforeBytes=(message_.direction==0)&&(is_image||is_video)"
                           + "&&!HelperFiletransfer.isGroupMessageMediaReady(message_,null)"
                           + "&&(AirFileEntry.beforeBytes(message_.file_name)!=null);",
                      "if(boxBeforeBytes){", "GlideApp.with(context).clear(ft_preview_image);",
                      "ft_preview_image.setTag(R.id.ft_preview_image,\"before:\"",
                      "ft_preview_image.setOnTouchListener(null);}elseif(needs_manual_download){",
                      "elseif(is_image){", "elseif(is_video)",
                      "ChatTransferProgressHelper.applyGroup(context,itemView,message_,false);");
    }

    @Test
    public void the_words_of_why_are_there_in_the_four_languages() throws Exception
    {
        final String[] keys = {"air_file_stopped_by_you", "air_file_stopped_app_closed",
                               "air_file_stopped_sender_offline_format", "air_file_stopped_silence_format"};
        for (final String locale : LOCALES)
        {
            final String strings = read(RES + locale + "/strings_air_files.xml");
            for (final String key : keys)
            {
                assertTrue(locale + " " + key, strings.contains("<string name=\"" + key + "\">"));
            }
            assertTrue(locale, strings.contains("%1$s"));
        }
        assertTrue(new File(RES + "drawable/kq_ic_image.xml").isFile());
    }
}
