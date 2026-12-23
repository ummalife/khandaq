package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Notifications): a forwarded file and its line alert once,
 * against every case of "alerts" in tools/forwards/forward_vectors.json, through the gate as the notifications pass it
 * (ForwardLineAlerts.of with the events the app makes), and where the app passes them through it.
 */
public class ForwardLineAlertsTest
{
    private static final String VECTORS = "../../../tools/forwards/forward_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String CHAT = "C0".repeat(32);

    @Test
    public void every_case_of_the_alerts()
    {
        int cases = 0;
        for (final JsonElement one : vectors().getAsJsonArray("alerts"))
        {
            final JsonObject c = one.getAsJsonObject();
            final String what = c.get("what").getAsString();
            final boolean group = c.get("where").getAsString().equals("group");
            final JsonObject alerts = c.getAsJsonObject("alerts");
            final JsonObject folds = c.getAsJsonObject("folds");
            final ForwardLineAlerts.Gate gate = new ForwardLineAlerts.Gate();
            // The event marks the notifications carried, as PushPreviewSeen remembers them for 30 minutes: a row that
            // carries one again comes quietly.
            final Map<String, Long> carried = new HashMap<>();
            final Map<String, String> kinds = new HashMap<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                final String key = row.get("row").getAsString();
                final String at = what + " row " + key;
                final String kind = row.get("kind").getAsString();
                final String author = row.get("author").getAsString();
                final String id = row.get("id").isJsonNull() ? null : row.get("id").getAsString();
                final String text = row.has("text") ? row.get("text").getAsString() : null;
                final String shown = (text != null) ? text : label(kind);
                final long ms = row.get("ms").getAsLong();
                kinds.put(key, kind);
                final PushPreviewSeen.Event event = event(group, key, kind, author, id, text, row);
                final ForwardLineAlerts.Shown got = ForwardLineAlerts.of(gate, ForwardLineAlerts.ENGLISH, CHAT,
                                                                         group ? author : null, event, text, shown,
                                                                         ms);
                final PushPreviewSeen.Event sent = (got != null) ? got.event : event;
                boolean quiet = false;
                if (sent != null)
                {
                    for (final String mark : sent.marks)
                    {
                        if (!PushPreviewSeen.isEventMark(mark))
                        {
                            continue;
                        }
                        final Long before = carried.get(mark);
                        quiet |= (before != null) && (ms - before <= PushPreviewSeen.REMEMBER_MS);
                        carried.put(mark, ms);
                    }
                }
                assertEquals(at + ": alerts", alerts.get(key).getAsBoolean(), !quiet);
                if (folds.has(key))
                {
                    assertNotNull(at + ": no pair", got);
                    final JsonObject fold = folds.getAsJsonObject(key);
                    final JsonObject line = fold.getAsJsonObject("line");
                    final String said = ForwardLineAlerts.ENGLISH.forwarded(
                            new AirForward.Line(AirForward.Line.Kind.SAID, line.get("name").getAsString(),
                                                line.has("group") ? line.get("group").getAsString() : null));
                    final String after = fold.get("words").getAsString();
                    final String file = (text == null) ? shown : label(kinds.get(fold.get("with").getAsString()));
                    assertEquals(at + ": folded", file + "\n" + said + (after.isEmpty() ? "" : "\n" + after),
                                 got.text);
                }
                else if (got != null)
                {
                    assertEquals(at + ": a row that alerts says what it says", shown, got.text);
                }
            }
            cases++;
        }
        assertTrue(cases >= 15);
    }

    @Test
    public void a_notification_passes_the_gate_of_the_line_after_the_album()
    {
        final String alerts = bare(read(JAVA + "HelperMsgNotification.java"));
        assertInOrder(alerts, "finalMediaAlbumAlerts.Shownalbum=MediaAlbumAlerts.of(context_s,key,group_peer_key,"
                              + "event,shown_text);",
                      "finalForwardLineAlerts.Shownline=(album!=null)?null:ForwardLineAlerts.of(context_s,key,"
                      + "group_peer_key,event,notification_text,shown_text);",
                      "finalStringtext=(album!=null)?album.text:(line!=null)?line.text:shown_text;",
                      "show_msg_notification(notification_title,text,key,sent_at_ms,group_peer_key,"
                      + "(album!=null)?album.event:(line!=null)?line.event:event);");
        // The event keeps the id it came with, whatever it says, also with the mark of an album or a pair.
        final String file = ForwardLine.tag(ForwardLine.newForwardId(), ForwardLine.FILE);
        final PushPreviewSeen.Event event = PushPreviewSeen.forFile(CHAT, file, PushPreviewPayload.KIND_PHOTO, "a.jpg");
        assertEquals(file, event.wireId);
        assertNull(event.albumWireId);
        final PushPreviewSeen.Event marked = PushPreviewSeen.withMark(event, PushPreviewSeen.forwardLineMark("p"));
        assertEquals(file, marked.wireId);
        assertEquals(MediaAlbum.Where.FILE, marked.where);
        assertEquals(event.marks.size() + 1, marked.marks.size());
        // An album folds its line as its caption; a line's own tag, a reaction and a row of no event pass by.
        final ForwardLineAlerts.Gate gate = new ForwardLineAlerts.Gate();
        assertFalse(ForwardLineAlerts.saysALineFollows(ForwardLine.read(ForwardLine.forwardedAlbum(
                MediaAlbum.plan(java.util.Arrays.asList("a.jpg", "b.jpg"), java.util.Arrays.asList(false, false),
                                null, new java.util.Random(3)).itemIds.get(0)))));
        assertNull(ForwardLineAlerts.of(gate, ForwardLineAlerts.ENGLISH, CHAT, null,
                                        PushPreviewSeen.forFile(CHAT, ForwardLine.tag(ForwardLine.newForwardId(),
                                                                                      ForwardLine.LINE),
                                                                PushPreviewPayload.KIND_PHOTO, "a.jpg"),
                                        null, "Photo", 0L));
        assertNull(ForwardLineAlerts.of(gate, ForwardLineAlerts.ENGLISH, CHAT, null,
                                        PushPreviewSeen.forReaction("AB".repeat(32), "❤"), null, "x", 0L));
        assertNull(ForwardLineAlerts.of(gate, ForwardLineAlerts.ENGLISH, CHAT, null, null, "x", "x", 0L));
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): every case of "unread", the unread rows of each
     * chat in their order as the count reads them: a file and its line count once.
     */
    @Test
    public void every_case_of_the_unread()
    {
        int cases = 0;
        for (final JsonElement one : vectors().getAsJsonArray("unread"))
        {
            final JsonObject c = one.getAsJsonObject();
            final boolean group = c.get("where").getAsString().equals("group");
            final java.util.List<ForwardLine.Row> unread = new java.util.ArrayList<>();
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                final JsonObject row = r.getAsJsonObject();
                if (row.has("read") && row.get("read").getAsBoolean())
                {
                    continue;
                }
                unread.add(new ForwardLine.Row(!row.get("kind").getAsString().equals("text"),
                                               row.get("author").getAsString(), row.get("ms").getAsLong(),
                                               row.get("id").isJsonNull() ? null : row.get("id").getAsString(),
                                               row.has("text") ? row.get("text").getAsString() : null,
                                               (row.has("private") && row.get("private").getAsBoolean())
                                               || (row.has("place") && row.get("place").getAsBoolean())));
            }
            assertEquals(c.get("what").getAsString(), c.get("counts").getAsInt(),
                         unread.size() - ForwardLine.linesCountedWithTheirFiles(unread, group));
            cases++;
        }
        assertTrue(cases >= 11);
    }

    /**
     * KHANDAQ (15.12.2026): the list of chats counts a file and its line once, after an album with its caption; and
     * opening a chat reads every row of it at once, the line with its file.
     */
    @Test
    public void the_list_counts_a_file_with_its_line_once_and_opening_the_chat_reads_both()
    {
        final String list = bare(read(JAVA + "ChatListUiHelper.java"));
        assertInOrder(list, "count=MediaAlbumUi.countedFriendUnread(friendPubkey,count);",
                      "count=ForwardLineUi.countedFriendUnread(friendPubkey,count);");
        assertInOrder(list, "count=MediaAlbumUi.countedGroupUnread(lower,count);",
                      "count=ForwardLineUi.countedGroupUnread(lower,count);");
        // KHANDAQ (task 48): every unread row of the chat, of any kind; PWR-03: by the term of the index of the unread
        // rows (UnreadIndexTest).
        assertTrue(bare(read(JAVA + "MessageListFragment.java"))
                           .contains("orma.updateMessage().tox_friendpubkeyEq(fpk).is_newUnread().is_new(false)"
                                     + ".execute();"));
        assertTrue(bare(read(JAVA + "GroupMessageListFragment.java"))
                           .contains("orma.updateGroupMessage().group_identifierEq(current_group_id.toLowerCase())"
                                     + ".is_newUnread().is_new(false).execute();"));
    }

    /** The words of the notification of a file of {@code kind}, as the app puts a label on a file. */
    private static String label(final String kind)
    {
        switch (kind)
        {
            case "photo":
                return "📷 Photo";
            case "voice":
                return "🎤 Voice message";
            case "circle":
                return "📹 Video message";
            default:
                return "📎 " + kind;
        }
    }

    /**
     * The event the app makes for a row as it comes (HelperGeneric, HelperGroup, HelperMsgNotification): a private
     * message of a group none; a group's text by toxcore's message id, here the row's.
     */
    private static PushPreviewSeen.Event event(final boolean group, final String row, final String kind,
                                               final String author, final String id, final String text,
                                               final JsonObject json)
    {
        if (json.has("private") && json.get("private").getAsBoolean())
        {
            return null;
        }
        if (!kind.equals("text"))
        {
            return group ? PushPreviewSeen.forGroupFile(id)
                         : PushPreviewSeen.forFile(author, id, PushPreviewPayload.KIND_FILE, kind);
        }
        return group ? PushPreviewSeen.forGroupText(String.format(java.util.Locale.ROOT, "%08X", Integer.parseInt(row)),
                                                    author, text, text)
                     : PushPreviewSeen.forText(author, id, text, text);
    }

    private static JsonObject vectors()
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        try
        {
            return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject();
        }
        catch (final java.io.IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
