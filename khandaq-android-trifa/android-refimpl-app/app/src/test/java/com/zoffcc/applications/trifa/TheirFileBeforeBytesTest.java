package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;
import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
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
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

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
            final int[] box = LargeFileRules.boxBeforeShape(kind);
            if (expect.get("box").isJsonNull())
            {
                assertNull(name, box);
                assertNull(name, AirFileEntry.beforeBytes(name));
            }
            else
            {
                final int[] want = {expect.getAsJsonArray("box").get(0).getAsInt(),
                                    expect.getAsJsonArray("box").get(1).getAsInt()};
                assertArrayEquals(name, want, box);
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
        assertInOrder(entry, "e.before=(!circle&&!e.outgoing&&e.state!=State.DONE&&e.state!=State.PREPARING"
                             + "&&!e.voice)?beforeBytes(e.fileName):null;",
                      "if(v.preview!=null&&e.before!=null){showBefore(context,v,e);}");
        // KHANDAQ (task 24, D1): the box of its kind unless the tail of its BEGIN gave its shape (BeginTailTest).
        assertInOrder(entry, "if(pictured&&e.before!=null){finalBeginTail.Tailtail=toldTail(e);"
                             + "size(v.frame,v.preview,", ":LargeFileRules.boxBeforeShape(e.before));",
                      "elseif(pictured){box(v,e);}");
        assertInOrder(bare(body(read(JAVA + "AirFileEntry.java"), "private static void showBefore(")),
                      "R.drawable.kq_ic_video:R.drawable.kq_ic_image", "finalView.OnClickListenerfirst=e.accept!=null?"
                                                                    + "e.accept:e.retry!=null?e.retry:asksAlone(e);",
                      "preview.setOnClickListener(first);", "preview.setVisibility(View.VISIBLE);");
        assertTrue(entry.contains("e.fileName=m.file_name;"));
        assertTrue(entry.contains("e.fileName=directFileName(m);"));
        // Why a file of a member stopped, before "did not send it again" of a tap that came to nothing.
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a sender approximate, as of one online.
        // KHANDAQ (GRP-29, rule 5): by "its sender" for a row nobody confirmed (GroupRelayedHistoryTest).
        assertInOrder(entry, "e.note=stoppedText(context,LargeFileRules.stoppedNote(HelperGroup.is_ngc_incoming_stopped("
                             + "m.group_identifier,m.msg_id_hash),false,AirPresence.offeredAsOnline("
                             + "HelperGroup.is_group_message_sender_online(m),approximate)),"
                             + "groupSenderNamed(context,m));",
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
                      "MediaTap.set(ft_preview_image,null,null);}elseif(needs_manual_download){",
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

    /**
     * KHANDAQ (16.12.2026, the white bubble): a photo of a member that comes while its chat is open is drawn first as
     * the box before its bytes, whose mark is tinted, and then, in the same row, as itself. The tint of the mark stayed
     * on the view and painted the photo over in one colour (white over the poster of its BEGIN) until the chat was
     * opened again, which made the row anew.
     */
    @Test
    public void a_photo_that_comes_while_its_row_is_on_screen_is_not_painted_over_by_the_mark_of_its_box()
    {
        final Context context = appResources(ApplicationProvider.getApplicationContext());
        // The views of a member's file row that this reads (the layouts are not in the resources of these JVM tests).
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout body = new LinearLayout(context);
        body.setId(R.id.air_file_body);
        final LinearLayout container = new LinearLayout(context);
        container.setId(R.id.ft_preview_container);
        final ImageView preview = new ImageView(context);
        preview.setId(R.id.ft_preview_image);
        container.addView(preview);
        body.addView(container);
        row.addView(body);
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.file_name = "garden.jpg";
        m.text = "garden.jpg";
        m.filename_fullpath = new File(context.getFilesDir(), "garden.jpg").getAbsolutePath();
        m.filesize = 232458L;
        m.msg_id_hash = "4C45D6D76153D88D84E2860F596FA467F6119D3853C4573E7A704CE70516AA8A";
        m.group_identifier = "039203739b2bffc883e555daffff338d256b804833621728ff59de88f7d93a78";

        AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                ChatTransferProgressHelper.Phase.TRANSFERRING, 36952L, m.filesize, 15, 0f, false, true));
        assertNotNull("the mark of the box before its bytes is tinted", ImageViewCompat.getImageTintList(preview));
        assertEquals(ImageView.ScaleType.CENTER, preview.getScaleType());

        AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                ChatTransferProgressHelper.Phase.COMPLETE, m.filesize, m.filesize, 100, 0f, false, true));
        assertNull("the photo itself is drawn with no tint", ImageViewCompat.getImageTintList(preview));
        assertEquals(ImageView.ScaleType.CENTER_CROP, preview.getScaleType());
    }

    /**
     * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a tap on the box of a photo or a video of theirs
     * before its bytes starts it or asks for it again, as Accept or Download again of its row does; it never cancels,
     * declines or pauses it, which the buttons of its row do. A tap on the box of one under way cancelled it, and so
     * did one on the box of a member's file still waiting for its sender.
     */
    @Test
    public void a_tap_on_the_box_of_one_before_its_bytes_starts_it_or_asks_again_and_never_stops_it()
    {
        final Context context = appResources(ApplicationProvider.getApplicationContext());
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout body = new LinearLayout(context);
        body.setId(R.id.air_file_body);
        final LinearLayout container = new LinearLayout(context);
        container.setId(R.id.ft_preview_container);
        final ImageView preview = new ImageView(context);
        preview.setId(R.id.ft_preview_image);
        container.addView(preview);
        body.addView(container);
        final LinearLayout actions = new LinearLayout(context);
        actions.setId(R.id.air_file_actions);
        final TextView accept = action(context, actions, R.id.air_file_accept, R.drawable.air_file_action_primary);
        final TextView retry = action(context, actions, R.id.air_file_retry, R.drawable.air_file_action_quiet);
        final TextView decline = action(context, actions, R.id.air_file_decline, R.drawable.air_file_action_quiet);
        final TextView cancel = action(context, actions, R.id.air_file_cancel, R.drawable.air_file_action_quiet);
        body.addView(actions);
        row.addView(body);
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.file_name = "harbour.jpg";
        m.text = "harbour.jpg";
        m.filename_fullpath = new File(context.getFilesDir(), "harbour.jpg").getAbsolutePath();
        m.filesize = 48_000_000L;
        m.msg_id_hash = "7A1C0E5B9D3F4A2E8B6C1D0F3E5A7B9C2D4F6E8A0B1C3D5E7F9A2B4C6D8E0F1A";
        m.group_identifier = "039203739b2bffc883e555daffff338d256b804833621728ff59de88f7d93a78";
        final int mode = MainActivity.PREF__attachment_download_mode;
        try
        {
            // Under way: the box of a photo does nothing (a video's asks for it alone: TheirVideosAskedForTest),
            // Cancel of its row stops it.
            AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                    ChatTransferProgressHelper.Phase.TRANSFERRING, 9_000_000L, m.filesize, 18, 0f, false, true));
            assertEquals(View.VISIBLE, preview.getVisibility());
            assertNull("a tap on a box under way cancels nothing", shadowOf(preview).getOnClickListener());
            assertFalse(preview.isClickable());
            assertEquals(View.VISIBLE, cancel.getVisibility());
            assertNotNull(shadowOf(cancel).getOnClickListener());

            // Waiting for its sender: the same.
            AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                    ChatTransferProgressHelper.Phase.PENDING, 0L, m.filesize, 0, 0f, false, true));
            assertNull("a tap on a box that waits for its sender cancels nothing",
                       shadowOf(preview).getOnClickListener());
            assertFalse(preview.isClickable());
            assertEquals(View.VISIBLE, cancel.getVisibility());

            // Waiting for a tap (automatic download off): the box accepts it; Decline stays on its row.
            MainActivity.PREF__attachment_download_mode = 0;
            AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                    ChatTransferProgressHelper.Phase.FAILED, 0L, m.filesize, 0, 0f, false, true));
            assertEquals(View.VISIBLE, accept.getVisibility());
            assertEquals(View.VISIBLE, decline.getVisibility());
            assertSame(shadowOf(accept).getOnClickListener(), shadowOf(preview).getOnClickListener());
            assertTrue(preview.isClickable());

            // Stopped: the box asks for it again, as Download again does.
            MainActivity.PREF__attachment_download_mode = 2;
            AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                    ChatTransferProgressHelper.Phase.FAILED, 9_000_000L, m.filesize, 18, 0f, false, true));
            assertEquals(View.VISIBLE, retry.getVisibility());
            assertSame(shadowOf(retry).getOnClickListener(), shadowOf(preview).getOnClickListener());
            assertTrue(preview.isClickable());
        }
        finally
        {
            MainActivity.PREF__attachment_download_mode = mode;
        }
    }

    /**
     * KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): nothing opens by itself once all the bytes of a
     * photo, a video or a file of theirs are here. A player or a viewer that took the screen then would change it under
     * what the person does meanwhile, as typing or scrolling (WCAG 3.2.1, 3.2.5); its box shows its picture and a tap
     * opens it. What runs as the last bytes come, of a person's file and of a member's, and what draws its entry then,
     * write the message and draw its row again, and open nothing: the player and the viewers open from a tap.
     */
    @Test
    public void nothing_opens_by_itself_once_the_bytes_of_a_file_are_here()
    {
        final String[][] paths = {
                {"MainActivity.java", "static void android_tox_callback_file_recv_chunk_cb_method("},
                {"HelperMessage.java", "public static void update_single_message_from_messge_id("},
                {"MessageListFragment.java", "synchronized void modify_message("},
                {"NgcGroupFileTransfer.java", "private static void completeReceive("},
                {"NgcGroupFileTransfer.java", "private static void checkWholeThenComplete("},
                {"HelperGroup.java", "static void handle_incoming_group_file_complete("},
                {"GroupMessageListFragment.java", "synchronized void modify_message("},
                {"GroupMessageListFragment.java",
                 "synchronized void refresh_file_progress_by_hash(final String msgIdHash)"},
                {"GroupMessageListFragment.java",
                 "synchronized void refresh_file_progress_by_hash(final String msgIdHash, "},
                {"ChatTransferProgressHelper.java", "static void applyDirect("},
                {"ChatTransferProgressHelper.java", "static void applyGroup("}};
        for (final String[] path : paths)
        {
            final String code = bare(body(read(JAVA + path[0]), path[1]));
            for (final String opens : OPENS)
            {
                assertFalse(path[0] + " " + path[1] + " " + opens, code.contains(opens));
            }
        }
        // The entry of a file draws it and offers its actions; it opens nothing at all.
        final String entry = bare(read(JAVA + "AirFileEntry.java"));
        for (final String opens : OPENS)
        {
            assertFalse("AirFileEntry " + opens, entry.contains(opens));
        }
    }

    /** What opens a photo, a video or a file: ChatMediaHelper's openers, the viewers, the system's own apps. */
    private static final String[] OPENS = {"openMessageMedia(", "openGroupMessageMedia(", "openVideoViewer(",
                                           "openImageViewer(", "openGroupImageViewer(", "openPdfViewer(",
                                           "open_local_file(", "open_outgoing_message_file(",
                                           "open_local_outgoing_file", "startActivity(", "MediaViewerActivity",
                                           "PdfViewerActivity"};

    /** A button of the row, its pill marked as drawn: its ground is not in the resources of these JVM tests. */
    private static TextView action(final Context context, final LinearLayout actions, final int id, final int ground)
    {
        final TextView view = new TextView(context);
        view.setId(id);
        view.setTag(R.id.air_file_actions, ground);
        actions.addView(view);
        return view;
    }

    /** The app's words (GroupRelayedHistoryTest.AppStrings) and its colours and sizes (BubbleTokens) in one context. */
    static Context appResources(final Context base)
    {
        final Resources words = new GroupRelayedHistoryTest.AppStrings(base).getResources();
        final Context tokens = BubbleTokens.context(base, 1f);
        final Resources looks = tokens.getResources();
        final Resources both = new Resources(looks.getAssets(), looks.getDisplayMetrics(), looks.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return words.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return words.getString(id, formatArgs);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return words.getText(id);
            }

            @Override
            public float getDimension(final int id)
            {
                return looks.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return looks.getDimensionPixelSize(id);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return looks.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return looks.getInteger(id);
            }
        };
        return new ContextWrapper(tokens)
        {
            @Override
            public Resources getResources()
            {
                return both;
            }
        };
    }
}
