package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md section 7.1): every way the share screen sends files to one person or
 * group opens them first, while it may read them (holdThen, SharedSources.prepare), and sends those opened; the screen
 * says it prepares them meanwhile, and stays until then. A share closed or replaced meanwhile sends nothing. One of
 * more files than are held at once is copied while the screen stays, as to several chats. A send left at its question
 * closes the files held for it. The source, comments left out; what SharedSources does is SharedSourcesTest's.
 */
public class SharedSourcesWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_file_shared_to_a_person_or_a_group_goes_once_it_is_opened() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        final String image = body(share, "void handleSendImage(Intent intent, String id, int type)");
        ChatPinsTest.assertInOrder(
                image, "OutgoingFileLimit.tooLarge(size, group)",
                "final List<Uri> one = Collections.singletonList(imageUri);",
                "if (type == 0) { holdThen(one, id, null, held -> { if (!held.uris.isEmpty()) { add_attachment(this,"
                + " intent_fixup, intent, tox_friend_by_public_key__wrapper(id), false); KhandaqSounds.messageSent(); }"
                + " MessageListActivity.show_messagelist_for_friend(this, id, null); this.finish(); }); }",
                "else if (type == 2) { holdThen(one, id, place, held -> { if (held.uris.isEmpty()) { openChosen(id,"
                + " type, place); this.finish(); return; } if (closedSince(id, place, held)) { this.finish(); return; }"
                + " GroupLongSend.sendOrAsk(this, id, one, closingIfLeft(held, GroupLongSend.files(this, one, () -> {"
                + " add_attachment_ngc(this, intent_fixup, intent, id, false, topicOf(place));");
        // The screen whose right to read the file ends with it closes once the file is opened, not before; a topic
        // closed since it was chosen closes it too (ForwardIntoTopicTest).
        assertEquals(3, count(image, "this.finish();"));
        assertEquals(1, count(share, "add_attachment(this, "));
        assertEquals(1, count(share, "add_attachment_ngc(this, "));
    }

    @Test
    public void the_files_shared_to_one_chat_go_once_they_are_opened() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        ChatPinsTest.assertInOrder(body(share, "void handleSendMultipleImages(Intent intent, String id, int type)"),
                                   "if (openPreview(imageUris, id, type, place)) { return; }",
                                   "holdThen(imageUris, id, place, held -> sendShared(held, id, type, place));");
        final String sent = body(share, "private void sendShared(final SharedSources.Prepared held, final String id,"
                                        + " final int type, @Nullable final ForumTopicPlace place)");
        ChatPinsTest.assertInOrder(
                sent, "final List<Uri> imageUris = held.uris;",
                "MediaSendPreviewHelper.dispatchAttachments(this, imageUris, MediaSendPreviewHelper.TARGET_FRIEND,",
                "GroupLongSend.sendOrAsk(this, id, shared, closingIfLeft(held, GroupLongSend.files(this, shared,"
                + " () -> { MediaSendPreviewHelper.dispatchAttachments(this, shared,"
                + " MediaSendPreviewHelper.TARGET_GROUP, -1, id, false, null, topicOf(place));");
        assertEquals(2, count(share, "MediaSendPreviewHelper.dispatchAttachments(this, "));
        assertEquals(2, count(sent, "MediaSendPreviewHelper.dispatchAttachments(this, "));
        assertEquals(2, count(share, "sendShared("));
    }

    @Test
    public void what_the_preview_holds_goes_once_it_is_opened() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        ChatPinsTest.assertInOrder(body(share, "private void onPreviewResult(final int resultCode, final Intent data)"),
                                   "previewChatId = null; if ((id != null) && (resultCode == RESULT_OK)) {",
                                   "data.getParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST);",
                                   "holdThen(uris, id, place, held -> sendPreviewed(id, type, place, data, held));"
                                   + " return;",
                                   "finishUnlessNewerShare();");
        final String sent = body(share, "private void sendPreviewed(final String id, final int type, @Nullable final"
                                        + " ForumTopicPlace place, final Intent data, final SharedSources.Prepared"
                                        + " held)");
        ChatPinsTest.assertInOrder(
                sent, "if (held.uris.isEmpty()) { openChosen(id, type, place); finishUnlessNewerShare(); return; }",
                "data.putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(held.uris));",
                "MediaSendPreviewHelper.handlePreviewResult(this, data, MediaSendPreviewHelper.TARGET_GROUP, -1, id,"
                + " false, topicOf(place), () -> GroupMessageListActivity.show_messagelist_for_id(this, id, null,"
                + " place), held::release, this::finishUnlessNewerShare);",
                "MediaSendPreviewHelper.handlePreviewResult(this, data, MediaSendPreviewHelper.TARGET_FRIEND,");
        assertEquals(2, count(share, "MediaSendPreviewHelper.handlePreviewResult(this, "));
        assertEquals(2, count(sent, "MediaSendPreviewHelper.handlePreviewResult(this, "));
        assertEquals(2, count(share, "sendPreviewed("));
    }

    @Test
    public void the_opening_is_said_and_ends_with_the_screen_or_a_newer_share() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        ChatPinsTest.assertInOrder(
                body(share, "private void holdThen(final List<Uri> uris, final String id, @Nullable final"
                            + " ForumTopicPlace place, final SharedSources.Sending send)"),
                "stopPreparing(); t1.setText(R.string.air_file_preparing);",
                "preparing = SharedSources.prepare(this, uris, SharedSources.OPEN_TIMEOUT_MS,"
                + " getString(R.string.air_file_prepare_failed), closedRead(id, place), held -> { preparing = null;",
                "send.send(held);");
        assertEquals(1, count(share, "SharedSources.prepare("));
        assertTrue(body(share, "private void stopPreparing()").contains(
                "if (preparing != null) { preparing.cancel(); preparing = null; }"));
        assertTrue(share.contains("protected void onDestroy() { stopPreparing(); told.gone(); super.onDestroy(); }"));
        assertTrue(body(share, "private void handleShare(final Intent incoming)").startsWith(
                "private void handleShare(final Intent incoming) { stopPreparing(); intent = incoming;"));
    }

    @Test
    public void a_share_of_more_files_than_are_held_goes_as_to_several_chats() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        ChatPinsTest.assertInOrder(
                body(share, "private void shareTo(final Intent shared, final List<AirForwardTargets.Chat> chats,"),
                "final ArrayList<Uri> uris = sharedStreams(shared);",
                "if ((chats.size() == 1) && ((comment == null) || comment.trim().isEmpty())"
                + " && ((chats.get(0).kind == AirForwardTargets.Kind.SAVED) || \"text/plain\".equals(type) ||"
                + " (uris.size() <= SharedSources.MAX_HELD))) {",
                "for (final Uri uri : uris) {", "AirForwardSend.sharedFiles(app, safe);");
    }

    @Test
    public void a_send_left_at_its_question_closes_the_files_held_for_it() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        assertEquals(2, count(share, "closingIfLeft(held, GroupLongSend.files(this, "));
        ChatPinsTest.assertInOrder(
                body(share, "private static GroupLongSend.Sends closingIfLeft(final SharedSources.Prepared held,"),
                "private boolean went = false;", "public void toGroup() { went = true; sends.toGroup(); }",
                "public void toPerson(final String publicKey, final long friendNumber) { went = true;"
                + " sends.toPerson(publicKey, friendNumber); }",
                "public void done() { if (!went) { held.release(); } sends.done(); }");

        final String preview = body(flat(code("MediaSendPreviewHelper.java")),
                                    "static void handlePreviewResult(final Activity activity, final Intent data, final"
                                    + " String target, final long friendnum, final String groupId, final boolean"
                                    + " activityPeer, @Nullable final String topic, @Nullable final Runnable"
                                    + " afterGroup, @Nullable final Runnable left, @Nullable final Runnable done)");
        ChatPinsTest.assertInOrder(
                preview, "if (uris == null || uris.isEmpty()) { if (left != null) { left.run(); } if (done != null) {"
                         + " done.run(); } return; }",
                "private boolean went = false;", "public void toGroup() { went = true;",
                "public void toPerson(final String publicKey, final long friendNumber) { went = true;",
                "public void done() { if (!went && (left != null)) { left.run(); } if (done != null) { done.run(); }"
                + " }");
    }

    @Test
    public void the_paths_that_send_a_file_name_it_in_one_place() throws Exception
    {
        final String person = flat(code("MessageListActivity.java"));
        final String group = flat(code("GroupMessageListActivity.java"));
        final String album = flat(code("MediaAlbumSend.java"));
        final String[] paths = {
                body(person, "static long add_attachment_and_get_message_id(final Context c, final Intent data, final"
                             + " long friendnum_local, final boolean activity_friend_num, final boolean"
                             + " startTransferImmediately)"),
                body(person, "static void add_attachment(Context c, Intent data, Intent orig_intent, long"
                             + " friendnum_local, boolean activity_friend_num)"),
                body(group, "static GroupOutgoingFileHandle add_attachment_and_get_handle(final Context c, final Intent"
                            + " data, final String groupid_local, final boolean activity_group_num, final boolean"
                            + " startTransferImmediately, @Nullable final HelperFileReply.SendReply reply)"),
                body(group, "static void add_attachment_ngc(Context c, Intent data, Intent orig_intent, String"
                            + " groupid_local, boolean activity_group_num, @Nullable final String topic)")};
        for (final String path : paths)
        {
            ChatPinsTest.assertInOrder(path, "final String fileName = HelperFiletransfer.provider_display_name(c,"
                                             + " data.getData());",
                                       "HelperFiletransfer.resolve_attachment_display_name(c, data.getData(),"
                                       + " fileName)");
            assertFalse(path, path.contains("DocumentFile.fromSingleUri("));
            assertFalse(path, path.contains("COLUMN_DISPLAY_NAME"));
        }
        ChatPinsTest.assertInOrder(body(album, "private static String displayName(final Context context, final Uri"
                                               + " uri)"),
                                   "final String name = HelperFiletransfer.provider_display_name(context, uri);",
                                   "HelperFiletransfer.resolve_attachment_display_name(context, uri, name);");
        assertEquals(5, count(person + group + album, "HelperFiletransfer.provider_display_name("));
        // The file of a person then goes with the name given, its provider asked only its size.
        assertFalse(body(person, "static long add_outgoing_file(Context c, long friendnum, String filepath, String"
                                 + " filename, Uri uri, long file_size_manual, boolean real_file_path, boolean"
                                 + " update_message_view, boolean use_file_size_manual, final boolean"
                                 + " startTransferImmediately)").contains(".getName()"));
    }

    @Test
    public void a_file_a_share_held_is_named_as_it_was_held_before_its_provider_is_asked() throws Exception
    {
        ChatPinsTest.assertInOrder(
                body(flat(code("HelperFiletransfer.java")), "static String provider_display_name(final Context context,"
                                                            + " final Uri uri)"),
                "final String held = SharedSources.nameOf(uri); if ((held != null) && (!held.isEmpty())) { return"
                + " held; }",
                "DocumentFile.fromSingleUri(context, uri)",
                "final ContentResolver resolver = context.getApplicationContext().getContentResolver();",
                "resolver.query(uri, null, null, null, null)");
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
        return text.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")");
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

    /** The method of {@code text} that starts with {@code head}, to its closing brace. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at + head.length() - 1);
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
