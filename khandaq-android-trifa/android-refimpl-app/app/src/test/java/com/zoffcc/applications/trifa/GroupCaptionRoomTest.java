package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the room of our caption in the fields of its file's
 * first BEGIN, where rule 7 decides for the file, as the preview of a send weighs it: at most 14 messages, and in a
 * tail of v1 their bytes within 12,284 less 2 for each, the messages counted as the send writes its rows, the block
 * of the topic of the send in each; a video recorded here, which its send makes smaller first, in a tail of v1.
 * Every screen that opens the preview gives it the topic of its send. The vectors are read from the repository; the
 * screen of the preview, which needs the app's resources this JVM run has not, is read from its source, as the other
 * tests of the screen do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupCaptionRoomTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    /** A gallery's provider: it says which item is a photo. */
    private static final String AUTHORITY = "org.khandaq.test.room";
    private static final byte V1 = NgcGroupFileTransfer.VERSION_V1;
    private static final byte V2 = NgcGroupFileTransfer.VERSION_V2;
    private static final int MESSAGE = BeginFields.MESSAGE_MAX_BYTES;
    /** A topic of a group, and the block each message of it opens with (docs/DESIGN-group-topics.md 12.2). */
    private static final String TOPIC = "91afa260d5159acd";
    private static final String BLOCK = "[KQ|t|" + TOPIC + "]\n";
    private static final String GROUP = "5e1f0c2a9b8d7e6f5a4b3c2d1e0f9a8b7c6d5e4f3a2b1c0d9e8f7a6b5c4d3e2f";
    private static JsonObject vectors;

    @Rule
    public final Screens screens = new Screens();

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    // ---- the room ----

    /**
     * tailFieldsWrite: a caption has room in the fields of a BEGIN of v2 where its field is written, and in a tail of
     * v1 where it leaves its poster a room of 0 bytes or more.
     */
    @Test
    public void a_caption_has_room_in_the_fields_of_a_begin_as_the_vectors_write_them()
    {
        final JsonArray cases = vectors.getAsJsonArray("tailFieldsWrite");
        assertEquals(10, cases.size());
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String what = one.get("what").getAsString();
            final List<byte[]> messages = new ArrayList<>();
            for (final JsonElement length : one.getAsJsonArray("messageLengths"))
            {
                final byte[] message = new byte[length.getAsInt()];
                Arrays.fill(message, (byte) 'a');
                messages.add(message);
            }
            assertEquals(what + " (v1)", !one.get("expectPosterRoom").isJsonNull(),
                         GroupCaptionFields.hasRoom(messages, V1));
            assertEquals(what + " (v2)", !one.get("expectFieldsLength").isJsonNull(),
                         GroupCaptionFields.hasRoom(messages, V2));
        }
        assertFalse(GroupCaptionFields.hasRoom(null, V1));
        assertFalse(GroupCaptionFields.hasRoom(null, V2));
    }

    /**
     * A caption is weighed in the rows a send writes it in: trimmed, cut as a caption of the group is
     * (AirGroupModel.textParts), each message with the block of the topic of the send. Nine messages in a tail of v1
     * hold 12,266 bytes, the most; a BEGIN of v2 holds 14 messages and never 15. In a topic each message holds 1,348
     * bytes of words and the 24 of its block, so the same words have less room there.
     */
    @Test
    public void a_caption_is_weighed_in_the_rows_a_send_writes_it_in_with_the_block_of_its_topic()
    {
        assertTrue("no caption", GroupCaptionFields.captionHasRoom(null, null, V1));
        assertTrue(GroupCaptionFields.captionHasRoom(" \n ", TOPIC, V1));
        assertTrue(MediaSendPreviewHelper.groupCaptionMessages(" \n ", TOPIC).isEmpty());

        final List<byte[]> nine = MediaSendPreviewHelper.groupCaptionMessages(" " + a(12_266) + "\n", null);
        assertEquals("trimmed, in messages of 1,372 bytes", 9, nine.size());
        assertEquals(MESSAGE, nine.get(0).length);
        assertEquals(12_266 - 8 * MESSAGE, nine.get(8).length);
        assertTrue("the most of a tail of v1", GroupCaptionFields.captionHasRoom(a(12_266), null, V1));
        assertFalse("one byte more", GroupCaptionFields.captionHasRoom(a(12_267), null, V1));
        assertTrue("in a BEGIN of v2", GroupCaptionFields.captionHasRoom(a(12_267), null, V2));
        assertTrue("fourteen messages", GroupCaptionFields.captionHasRoom(a(14 * MESSAGE), null, V2));
        assertFalse("never fifteen", GroupCaptionFields.captionHasRoom(a(14 * MESSAGE + 1), null, V2));
        assertFalse(GroupCaptionFields.captionHasRoom(a(14 * MESSAGE + 1), null, V1));

        final int words = MESSAGE - BLOCK.length();
        final List<byte[]> topic = MediaSendPreviewHelper.groupCaptionMessages(a(12_050), TOPIC);
        assertEquals(9, topic.size());
        for (final byte[] message : topic)
        {
            assertTrue("its block opens each", new String(message, StandardCharsets.UTF_8).startsWith(BLOCK));
        }
        assertEquals(MESSAGE, topic.get(0).length);
        assertEquals(BLOCK.length() + 12_050 - 8 * words, topic.get(8).length);
        assertTrue("the most of a tail of v1 in a topic", GroupCaptionFields.captionHasRoom(a(12_050), TOPIC, V1));
        assertFalse("one byte more", GroupCaptionFields.captionHasRoom(a(12_051), TOPIC, V1));
        assertTrue("the same words without a topic", GroupCaptionFields.captionHasRoom(a(12_051), null, V1));
        assertTrue(GroupCaptionFields.captionHasRoom(a(14 * words), TOPIC, V2));
        assertFalse(GroupCaptionFields.captionHasRoom(a(14 * words + 1), TOPIC, V2));
    }

    // ---- the preview ----

    /**
     * With the switch on, the preview of a send to a group where rule 7 decides keeps Send off, and shows the line of
     * an album's caption too long, for a caption with no room in the fields of the first BEGIN of its last item: in
     * the topic the screen that opened it gave, by the version of that item (GroupCaptionFields.previewVersion), read
     * off the main thread once that item is another, a tail of v1 until then. An album's caption keeps its own limit.
     */
    @Test
    public void the_preview_keeps_send_off_for_a_caption_with_no_room_in_the_fields_of_its_last_item()
    {
        final String screen = bare(read(JAVA + "MediaSendPreviewActivity.java"));
        assertTrue(screen.contains("sendTopic=getIntent().getStringExtra(MediaSendPreviewHelper.EXTRA_TOPIC);"));
        assertInOrder(body(screen, "privatebooleancaptionAllowed()"),
                      "if(captionInFields&&!GroupCaptionFields.captionHasRoom(caption,sendTopic,roomVersion)){"
                      + "returnfalse;}",
                      "return!sendsAlbum()||MediaAlbum.captionFits(caption);");
        assertInOrder(body(screen, "privatevoidrefreshCaptionLimit()"), "weighCaptionRoom();",
                      "finalbooleanallowed=captionAllowed();", "sendButton.setEnabled(allowed);");
        assertInOrder(body(screen, "privatevoidweighCaptionRoom()"),
                      "if(!GroupCaptionFields.sendOn||(group==null)||(uris==null)||uris.isEmpty()"
                      + "||!MediaSendPreviewHelper.TARGET_GROUP.equals(getIntent().getStringExtra("
                      + "MediaSendPreviewHelper.EXTRA_TARGET))){captionInFields=false;return;}",
                      "finalUrilast=uris.get(uris.size()-1);if(last.equals(roomItem)){return;}",
                      "roomItem=last;captionInFields=true;roomVersion=NgcGroupFileTransfer.VERSION_V1;",
                      "newThread(()->{",
                      "finalbooleanweighs=GroupFileHolderServe.weighs(HelperGroup.tox_group_by_groupid__wrapper("
                      + "group),group);",
                      "finallongbytes=HelperFiletransfer.resolve_uri_file_size(app,last);",
                      "finalbyteversion=GroupCaptionFields.previewVersion(last.toString(),bytes);",
                      "runOnUiThread(()->{if(last.equals(roomItem)&&!isFinishing()){captionInFields=weighs;"
                      + "roomVersion=version;refreshCaptionLimit();}});");
        // The caption goes with the last item: a move of the items weighs it again.
        assertInOrder(body(screen, "privatebooleanmoveItem(finalintfrom,finalintto)"),
                      "uris.add(to,uris.remove(from));", "refreshCaptionLimit();", "returntrue;");
    }

    /**
     * The preview weighs the caption of a video the camera recorded for a chat here by a tail of v1, whatever its size:
     * the send fits that video into the box of Camera quality first (VideoShrink), and a tail of v1 has the least room.
     * Any other item is weighed by the version its size makes, by a tail of v1 while its size is unread.
     */
    @Test
    public void the_preview_weighs_a_video_recorded_here_by_a_tail_of_v1()
    {
        final String here = "content://" + KhandaqProviders.STD_FILE_PROVIDER + "/tmpdir/";
        final String picked = "content://media/external/video/media/41";
        final long large = TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES + 1L;
        assertEquals("recorded here", V1, GroupCaptionFields.previewVersion(here + "VID_1766000000.mp4", large));
        assertEquals(V1, GroupCaptionFields.previewVersion(here + "VID_1766000000.mp4", 1_000L));
        assertEquals("picked", V2, GroupCaptionFields.previewVersion(picked, large));
        assertEquals("of another name there", V2, GroupCaptionFields.previewVersion(here + "clip.mp4", large));
        assertEquals(V1, GroupCaptionFields.previewVersion(picked, TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES));
        assertEquals("its size unread", V1, GroupCaptionFields.previewVersion(picked, 0L));
        assertEquals(V2, GroupCaptionFields.previewVersion(null, large));
    }

    /**
     * The preview is opened in one place, which gives it the topic of the send: a send of the group's screen goes into
     * the place on screen (HelperFileReply.topicForGroupSend), any other to a group into the topic its opener chose. A
     * send to a person, and one in General, give none, and the room is then that of the words alone.
     */
    @Test
    public void the_preview_is_given_the_topic_of_its_send_and_none_without_one()
    {
        Robolectric.setupContentProvider(ComposerMediaPasteTest.MediaProvider.class, AUTHORITY);
        final Activity from = screens.build(Activity.class).setup().get();
        assertEquals(TOPIC, topicOf(opened(from, MediaSendPreviewHelper.TARGET_GROUP, GROUP, false, TOPIC)));
        assertNull("in General", topicOf(opened(from, MediaSendPreviewHelper.TARGET_GROUP, GROUP, false, null)));
        assertNull("to a person", topicOf(opened(from, MediaSendPreviewHelper.TARGET_FRIEND, null, false, TOPIC)));
        // A send of the group's screen: the place on screen, and no screen shows the group here.
        assertNull(topicOf(opened(from, MediaSendPreviewHelper.TARGET_GROUP, GROUP, true, TOPIC)));

        final String helper = bare(read(JAVA + "MediaSendPreviewHelper.java"));
        assertInOrder(body(helper, "staticbooleanlaunchPreviewIfNeeded(finalActivityactivity,finalIntentdata,"
                                   + "finalStringtarget,finallongfriendnum,finalStringgroupId,"
                                   + "finalbooleanactivityPeer,finalbooleanasFiles,@NullablefinalStringtopic)"),
                      "finalIntentpreview=newIntent(activity,MediaSendPreviewActivity.class);",
                      "finalStringsendTopic=!TARGET_GROUP.equals(target)?null:(activityPeer"
                      + "?HelperFileReply.topicForGroupSend(groupId):topic);",
                      "if(sendTopic!=null){preview.putExtra(EXTRA_TOPIC,sendTopic);}",
                      "activity.startActivityForResult(preview,REQUEST_PREVIEW);");
        assertTrue(helper.contains("returnlaunchPreviewIfNeeded(activity,data,target,friendnum,groupId,activityPeer,"
                                   + "asFiles,null);"));
    }

    /**
     * Every opener of the preview, read in the sources of the app, and what it gives as the topic of its send: the
     * sends of the group's screen, the place on screen; those of a person's chat, none; the share, the topic it chose
     * for the group (null for General). No other screen opens the preview.
     */
    @Test
    public void every_opener_of_the_preview_gives_it_the_topic_of_its_send() throws IOException
    {
        final List<String> opens = new ArrayList<>();
        final List<String> calls = new ArrayList<>();
        for (final File source : sources())
        {
            final String code = bare(text(source));
            if (code.contains("MediaSendPreviewActivity.class"))
            {
                opens.add(source.getName());
            }
            for (int at = code.indexOf("launchPreviewIfNeeded("); at >= 0;
                 at = code.indexOf("launchPreviewIfNeeded(", at + 1))
            {
                if (code.startsWith("staticbooleanlaunchPreviewIfNeeded(", at - "staticboolean".length())
                    || code.startsWith("returnlaunchPreviewIfNeeded(", at - "return".length()))
                {
                    continue;
                }
                calls.add(source.getName() + ": " + arguments(code, at + "launchPreviewIfNeeded(".length()));
            }
        }
        Collections.sort(calls);
        assertEquals(Collections.singletonList("MediaSendPreviewHelper.java"), opens);
        assertEquals(Arrays.asList(
                "GroupMessageListActivity.java: this,data,MediaSendPreviewHelper.TARGET_GROUP,-1,group_id,true",
                "GroupMessageListActivity.java: this,data,MediaSendPreviewHelper.TARGET_GROUP,-1,group_id,true,true",
                "GroupMessageListActivity.java: this,picked,MediaSendPreviewHelper.TARGET_GROUP,-1,group_id,true",
                "MessageListActivity.java: this,data,MediaSendPreviewHelper.TARGET_FRIEND,friendnum,null,true",
                "MessageListActivity.java: this,data,MediaSendPreviewHelper.TARGET_FRIEND,friendnum,null,true,true",
                "MessageListActivity.java: this,picked,MediaSendPreviewHelper.TARGET_FRIEND,fn,null,true",
                "ShareActivity.java: this,shared,group?MediaSendPreviewHelper.TARGET_GROUP"
                + ":MediaSendPreviewHelper.TARGET_FRIEND,group?-1:tox_friend_by_public_key__wrapper(id),"
                + "group?id:null,false,false,topicOf(place)"), calls);
    }

    // ---- helpers ----

    /** The preview {@code from} opens for a photo picked, to {@code target}: the intent it starts. */
    private static Intent opened(final Activity from, final String target, final String groupId,
                                 final boolean screen, final String topic)
    {
        final Intent picked = new Intent().setData(Uri.parse("content://" + AUTHORITY + "/photo/1.jpg"));
        assertTrue(MediaSendPreviewHelper.launchPreviewIfNeeded(from, picked, target, -1L, groupId, screen, false,
                                                                topic));
        final ShadowActivity.IntentForResult started = shadowOf(from).getNextStartedActivityForResult();
        assertNotNull("the preview was opened", started);
        assertEquals(MediaSendPreviewHelper.REQUEST_PREVIEW, started.requestCode);
        assertEquals(MediaSendPreviewActivity.class.getName(), started.intent.getComponent().getClassName());
        return started.intent;
    }

    private static String topicOf(final Intent preview)
    {
        return preview.getStringExtra(MediaSendPreviewHelper.EXTRA_TOPIC);
    }

    /** The arguments of the call whose list opens at {@code from} in {@code code}, parentheses balanced. */
    private static String arguments(final String code, final int from)
    {
        int depth = 1;
        int end = from;
        for (; depth > 0; end++)
        {
            final char c = code.charAt(end);
            depth += (c == '(') ? 1 : ((c == ')') ? -1 : 0);
        }
        return code.substring(from, end - 1);
    }

    /** The Java sources of the app's package. */
    private static List<File> sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + JAVA);
            final File[] files = dir.listFiles((parent, name) -> name.endsWith(".java"));
            if (files != null)
            {
                return Arrays.asList(files);
            }
        }
        throw new AssertionError(JAVA + " not found from " + new File("").getAbsolutePath());
    }

    private static String text(final File source) throws IOException
    {
        return new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
    }

    private static String a(final int n)
    {
        final char[] out = new char[n];
        Arrays.fill(out, 'a');
        return new String(out);
    }
}
