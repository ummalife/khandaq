package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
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
                "if (type == 0) { holdThen(one, held -> { if (!held.uris.isEmpty()) { add_attachment(this,"
                + " intent_fixup, intent, tox_friend_by_public_key__wrapper(id), false); KhandaqSounds.messageSent(); }"
                + " MessageListActivity.show_messagelist_for_friend(this, id, null); this.finish(); }); }",
                "else if (type == 2) { holdThen(one, held -> { if (held.uris.isEmpty()) { openChosen(id, type);"
                + " this.finish(); return; } GroupLongSend.sendOrAsk(this, id, one, closingIfLeft(held,"
                + " GroupLongSend.files(this, one, () -> { add_attachment_ngc(this, intent_fixup, intent, id, false);");
        // The screen whose right to read the file ends with it closes once the file is opened, not before.
        assertEquals(2, count(image, "this.finish();"));
        assertEquals(1, count(share, "add_attachment(this, "));
        assertEquals(1, count(share, "add_attachment_ngc(this, "));
    }

    @Test
    public void the_files_shared_to_one_chat_go_once_they_are_opened() throws Exception
    {
        final String share = flat(code("ShareActivity.java"));
        ChatPinsTest.assertInOrder(body(share, "void handleSendMultipleImages(Intent intent, String id, int type)"),
                                   "if (openPreview(imageUris, id, type)) { return; }",
                                   "holdThen(imageUris, held -> sendShared(held, id, type));");
        final String sent = body(share, "private void sendShared(final SharedSources.Prepared held, final String id,"
                                        + " final int type)");
        ChatPinsTest.assertInOrder(
                sent, "final List<Uri> imageUris = held.uris;",
                "MediaSendPreviewHelper.dispatchAttachments(this, imageUris, MediaSendPreviewHelper.TARGET_FRIEND,",
                "GroupLongSend.sendOrAsk(this, id, shared, closingIfLeft(held, GroupLongSend.files(this, shared,"
                + " () -> { MediaSendPreviewHelper.dispatchAttachments(this, shared,"
                + " MediaSendPreviewHelper.TARGET_GROUP, -1, id, false);");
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
                                   "holdThen(uris, held -> sendPreviewed(id, type, data, held)); return;",
                                   "finishUnlessNewerShare();");
        final String sent = body(share, "private void sendPreviewed(final String id, final int type, final Intent data,"
                                        + " final SharedSources.Prepared held)");
        ChatPinsTest.assertInOrder(
                sent, "if (held.uris.isEmpty()) { openChosen(id, type); finishUnlessNewerShare(); return; }",
                "data.putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(held.uris));",
                "MediaSendPreviewHelper.handlePreviewResult(this, data, MediaSendPreviewHelper.TARGET_GROUP, -1, id,"
                + " false, () -> GroupMessageListActivity.show_messagelist_for_id(this, id, null), held::release,"
                + " this::finishUnlessNewerShare);",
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
                body(share, "private void holdThen(final List<Uri> uris, final SharedSources.Sending send)"),
                "stopPreparing(); t1.setText(R.string.air_file_preparing);",
                "preparing = SharedSources.prepare(this, uris, SharedSources.OPEN_TIMEOUT_MS,"
                + " getString(R.string.air_file_prepare_failed), held -> { preparing = null;", "send.send(held);");
        assertEquals(1, count(share, "SharedSources.prepare("));
        assertTrue(body(share, "private void stopPreparing()").contains(
                "if (preparing != null) { preparing.cancel(); preparing = null; }"));
        assertTrue(share.contains("protected void onDestroy() { stopPreparing(); super.onDestroy(); }"));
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
                "if ((chats.size() == 1) && ((comment == null) || comment.trim().isEmpty()) && ((chats.get(0).kind =="
                + " AirForwardTargets.Kind.SAVED) || \"text/plain\".equals(type) || (uris.size() <="
                + " SharedSources.MAX_HELD))) {",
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
                                    + " activityPeer, @Nullable final Runnable afterGroup, @Nullable final Runnable"
                                    + " left, @Nullable final Runnable done)");
        ChatPinsTest.assertInOrder(
                preview, "if (uris == null || uris.isEmpty()) { if (left != null) { left.run(); } if (done != null) {"
                         + " done.run(); } return; }",
                "private boolean went = false;", "public void toGroup() { went = true;",
                "public void toPerson(final String publicKey, final long friendNumber) { went = true;",
                "public void done() { if (!went && (left != null)) { left.run(); } if (done != null) { done.run(); }"
                + " }");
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
