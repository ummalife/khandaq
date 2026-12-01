package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.BubbleRows.bubble;
import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #109): a reply to a photo or a video quotes the caption the chat shows under it, and a tap
 * on a quote leads to the row that shows the quoted message: against the cases the clients share, read from the
 * repository (tools/replies/reply_vectors.json), never from a copy, then what a reply to a picture says of it and the
 * light.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ReplyCaptionTest
{
    private static final String VECTORS = "../../../tools/replies/reply_vectors.json";
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String A = key("A1");
    private static final String B = key("B2");
    private static final String ME = key("C3");
    private static final String SEA = "The sea this morning";
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final int ROW = 100;
    /** The light of a message in frames of 16 ms. */
    private static final int LIGHT = (int) (ReplyTargetJump.FLASH_MS / 16);

    private Context context;
    private String gid;
    private String savedToxId;
    private String savedName;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;

    @Before
    public void setUp()
    {
        context = words(RuntimeEnvironment.getApplication());
        TrifaToxService.orma = new InMemoryOrma();
        savedToxId = TRIFAGlobals.global_my_toxid;
        savedName = TRIFAGlobals.global_my_name;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        TRIFAGlobals.global_my_toxid = ME + "000000000000";
        TRIFAGlobals.global_my_name = "Yusuf";
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6D);
        NamesIncomingBypassTest.Tox.reset(109L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, A, "Amina");
        NamesIncomingBypassTest.Tox.member(4L, B, "Bilal");
        gid = HelperGroup.tox_group_by_groupnum__wrapper(109L);
    }

    @After
    public void tearDown()
    {
        ChatReplyPreviewController.clear();
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        TRIFAGlobals.global_my_name = savedName;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    // ---- the cases of the clients ----

    @Test
    public void every_case_of_the_vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonArray cases = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                  StandardCharsets.UTF_8))
                                          .getAsJsonObject().getAsJsonArray("cases");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String says = one.get("says").getAsString();
            final Chat chat = new Chat(one);
            final Map<Long, Long> shownBy = new HashMap<>();
            for (final Map.Entry<String, JsonElement> entry : one.getAsJsonObject("shownBy").entrySet())
            {
                shownBy.put(Long.parseLong(entry.getKey()), entry.getValue().getAsLong());
            }

            for (final JsonElement r : one.getAsJsonArray("log"))
            {
                final JsonObject row = r.getAsJsonObject();
                final long id = number(row, "row");
                assertEquals(says + " Row " + id, (long) shownBy.get(id),
                             chat.leadsTo(head(id, number(row, "ms"), null, "")));
                assertEquals(says + " Row " + id + " is folded", shownBy.get(id) != id, chat.folds(id));
            }
            for (final JsonElement q : one.getAsJsonArray("quotes"))
            {
                final JsonObject ask = q.getAsJsonObject();
                final long id = number(ask, "row");
                final String said = chat.reply(id).previewText;
                if (ask.get("quotes").isJsonNull())
                {
                    assertEquals(says + " Row " + id, chat.label(id), said);
                }
                else
                {
                    assertEquals(says + " Row " + id,
                                 ReplyTargetMatcher.oneLine(chat.row(number(ask, "quotes")).get("words").getAsString()),
                                 ReplyTargetMatcher.oneLine(said));
                }
            }
            for (final JsonElement t : one.getAsJsonArray("taps"))
            {
                final JsonObject tap = t.getAsJsonObject();
                final MessageReplyHelper.ReplyMeta head =
                        head(number(tap, "id"), number(tap, "ms"),
                             tap.get("author").isJsonNull() ? null : tap.get("author").getAsString(),
                             tap.get("words").getAsString());
                final long leads = tap.get("leadsTo").isJsonNull() ? -1L : number(tap, "leadsTo");
                assertEquals(says + " " + tap, leads, chat.leadsTo(head));
                // A client from before the rule: what it found, where this one shows it.
                final long before = chat.before(head);
                assertEquals(says + " before: " + tap, tap.has("before") ? number(tap, "before") : leads,
                             (before < 0) ? -1L : shownBy.get(before));
            }
        }
    }

    // ---- what a reply says of a picture ----

    @Test
    public void a_reply_names_the_picture_and_says_its_caption()
    {
        // A group: the id, the time and the author of the photo, the words of its caption.
        final GroupMessage photo = groupFile(2, A, 0, "photo.jpg");
        final GroupMessage caption = groupText(3, A, 300, SEA);
        final GroupMessagelistAdapter group = showGroup(photo, caption);
        ChatReplyPreviewController.startReplyToGroupMessage(context, photo);
        final MessageReplyHelper.ReplyMeta inGroup = ChatReplyPreviewController.peekPending();
        assertEquals(2L, inGroup.localMessageId);
        assertEquals(T0, inGroup.sortTimestampMs);
        assertEquals(tail(A), inGroup.senderPubkeyTail);
        assertEquals("Amina", inGroup.senderName);
        assertEquals(SEA, inGroup.previewText);
        // What goes out says the same.
        final MessageReplyHelper.ReplyMeta sent =
                MessageReplyHelper.parse(MessageReplyHelper.encode(inGroup, "Beautiful")).reply;
        assertEquals(2L, sent.localMessageId);
        assertEquals(tail(A), sent.senderPubkeyTail);
        assertEquals(SEA, sent.previewText);

        // As the log shows it when the reply is begun: edited, then deleted.
        caption.text = "The sea, all day";
        assertEquals("The sea, all day", group.captionOf(photo).text);
        ChatReplyPreviewController.startReplyToGroupMessage(context, photo);
        assertEquals("The sea, all day", ChatReplyPreviewController.peekPending().previewText);
        showGroup(photo);
        ChatReplyPreviewController.startReplyToGroupMessage(context, photo);
        assertEquals(GroupRelayedHistoryTest.AppStrings.value("media_label_photo"),
                     ChatReplyPreviewController.peekPending().previewText);

        // A caption that mentions a member is quoted as the chat shows it, without the block of the mention.
        final GroupMentionHelper.MentionEntry bilal = new GroupMentionHelper.MentionEntry();
        bilal.pubkey = B;
        bilal.handle = "Bilal";
        caption.text = GroupMentionHelper.encodeMentionsBlock("@Bilal look", Collections.singletonList(bilal));
        showGroup(photo, caption);
        ChatReplyPreviewController.startReplyToGroupMessage(context, photo);
        assertEquals("@Bilal look", ChatReplyPreviewController.peekPending().previewText);

        // Between two people, theirs and ours.
        final Message theirs = directFile(5, "A", 0, "clip.mp4");
        final Message words = directText(6, "A", 300, SEA);
        final Message ours = directFile(7, "me", 60_000, "photo.jpg");
        final Message ourWords = directText(8, "me", 60_001, "And mine");
        final MessagelistAdapter direct = showDirect(theirs, words, ours, ourWords);
        assertEquals(SEA, direct.captionOf(theirs).text);
        assertNull(direct.captionOf(words));
        ChatReplyPreviewController.startReplyToMessage(context, theirs);
        final MessageReplyHelper.ReplyMeta toThem = ChatReplyPreviewController.peekPending();
        assertEquals(5L, toThem.localMessageId);
        assertEquals(T0, toThem.sortTimestampMs);
        assertEquals(tail(A), toThem.senderPubkeyTail);
        assertEquals(SEA, toThem.previewText);
        ChatReplyPreviewController.startReplyToMessage(context, ours);
        final MessageReplyHelper.ReplyMeta toUs = ChatReplyPreviewController.peekPending();
        assertEquals(7L, toUs.localMessageId);
        assertEquals(tail(ME), toUs.senderPubkeyTail);
        assertEquals("And mine", toUs.previewText);
    }

    @Test
    public void a_file_is_asked_for_its_caption_and_a_text_is_not()
    {
        final ReplyTargetMatcher.Row file = ReplyTargetMatcher.directRow(directFile(2, "A", 0, "photo.jpg"), tail(ME),
                                                                         () -> SEA);
        assertEquals(SEA, file.words());
        final ReplyTargetMatcher.Row text = ReplyTargetMatcher.groupRow(groupText(3, A, 0, "hi"), () -> {
            throw new AssertionError("a text has words of its own");
        });
        assertEquals("hi", text.words());
        assertNull(ReplyTargetMatcher.groupRow(groupFile(4, A, 0, "photo.jpg"), () -> null).words());
    }

    // ---- the light ----

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void the_tap_lights_the_bubble_that_shows_the_message()
    {
        // Forty texts with a photo and its caption among them, as one entry.
        final List<Message> log = new ArrayList<>();
        for (int i = 0; i < 40; i++)
        {
            log.add((i == 20) ? directFile(100 + i, "me", i * 60_000L, "photo.jpg")
                              : directText(100 + i, "me", (i == 21) ? (20 * 60_000L + 300) : (i * 60_000L),
                                           (i == 21) ? SEA : ("message " + i)));
        }
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final Context tokens = BubbleTokens.context(screen, 1f);
        final MessagelistAdapter adapter = new MessagelistAdapter(context, log)
        {
            @Override
            public int getItemViewType(final int position)
            {
                return ChatCaptionHelper.is_merged_caption(ReplyCaptionTest.this.context, log, position, album_index)
                       ? 1 : 0;
            }

            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
            {
                // A folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone.
                final View row = BubbleRows.row(tokens, (viewType == 1) ? 0 : ROW);
                row.setVisibility((viewType == 1) ? View.GONE : View.VISIBLE);
                return new RecyclerView.ViewHolder(row)
                {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
            {
                bubble(holder.itemView).bindMessage(position + 1L);
            }
        };
        assertEquals(1, adapter.getItemViewType(21));
        final RecyclerView list = new RecyclerView(screen);
        list.setLayoutManager(new LinearLayoutManager(screen));
        list.setAdapter(adapter);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(5);

        // By the caption's words, by the label, and by the head of the caption itself: the photo, in the middle, alone.
        final long photoMs = 20 * 60_000L;
        final MessageReplyHelper.ReplyMeta[] heads = {head(0, photoMs, "me", SEA), head(0, photoMs, "me", "Photo"),
                                                      head(121, photoMs + 300, "me", SEA)};
        for (final MessageReplyHelper.ReplyMeta head : heads)
        {
            list.scrollToPosition(0);
            frames(2 * LIGHT);
            ReplyTargetJump.show(list, adapter.findPositionForReply(head));
            for (int i = 0; (i < 200) && (lit(list, 20) == 0f); i++)
            {
                frames(1);
            }
            frames(LIGHT / 2);
            assertEquals(head.previewText, 1f, lit(list, 20), 0f);
            assertEquals(head.previewText, 0f, lit(list, 19), 0f);
            assertEquals(head.previewText, 0f, lit(list, 22), 0f);
            final View row = list.findViewHolderForAdapterPosition(20).itemView;
            assertEquals(head.previewText, HEIGHT / 2, (row.getTop() + row.getBottom()) / 2, 1);
        }
    }

    private static float lit(final RecyclerView list, final int position)
    {
        final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
        return (row == null) ? 0f : bubble(row.itemView).ground().selected();
    }

    // ---- a chat on screen ----

    /** A case of the vectors on the rows of the client. */
    private final class Chat
    {
        private final JsonArray log;
        private final List<Message> messages = new ArrayList<>();
        private final List<GroupMessage> groupMessages = new ArrayList<>();
        private MessagelistAdapter direct = null;
        private GroupMessagelistAdapter group = null;

        Chat(final JsonObject one)
        {
            log = one.getAsJsonArray("log");
            final boolean inGroup = one.get("group").getAsBoolean();
            for (final JsonElement e : log)
            {
                final JsonObject row = e.getAsJsonObject();
                if (inGroup)
                {
                    groupMessages.add(groupRow(row));
                }
                else
                {
                    messages.add(directRow(row));
                }
            }
            if (inGroup)
            {
                group = showGroup(groupMessages.toArray(new GroupMessage[0]));
            }
            else
            {
                direct = showDirect(messages.toArray(new Message[0]));
            }
        }

        JsonObject row(final long id)
        {
            for (final JsonElement e : log)
            {
                if (number(e.getAsJsonObject(), "row") == id)
                {
                    return e.getAsJsonObject();
                }
            }
            throw new AssertionError("no row " + id);
        }

        private int positionOf(final long id)
        {
            return MediaAlbumUi.positionOf((group != null) ? groupMessages : messages, id);
        }

        private long idAt(final int position)
        {
            return (position < 0) ? -1L : number(log.get(position).getAsJsonObject(), "row");
        }

        /** The row a tap on this quote leads to, -1 for none. */
        long leadsTo(final MessageReplyHelper.ReplyMeta head)
        {
            return idAt((group != null) ? group.findPositionForReply(head) : direct.findPositionForReply(head));
        }

        /** The row a client from before found: a picture said nothing. */
        long before(final MessageReplyHelper.ReplyMeta head)
        {
            final List<ReplyTargetMatcher.Row> rows = new ArrayList<>();
            for (final Message m : messages)
            {
                rows.add(ReplyTargetMatcher.directRow(m, tail(ME), () -> null));
            }
            for (final GroupMessage m : groupMessages)
            {
                rows.add(ReplyTargetMatcher.groupRow(m, () -> null));
            }
            return idAt(ReplyTargetMatcher.find(rows, head));
        }

        /** Whether another row shows this one. */
        boolean folds(final long id)
        {
            final int at = positionOf(id);
            return (group != null)
                   ? (ChatCaptionHelper.is_merged_group_caption(context, groupMessages, at, group.album_index)
                      || group.album_index.hides(id))
                   : (ChatCaptionHelper.is_merged_caption(context, messages, at, direct.album_index)
                      || direct.album_index.hides(id));
        }

        /** A reply begun to this row. */
        MessageReplyHelper.ReplyMeta reply(final long id)
        {
            ChatReplyPreviewController.clear();
            if (group != null)
            {
                ChatReplyPreviewController.startReplyToGroupMessage(context, groupMessages.get(positionOf(id)));
            }
            else
            {
                ChatReplyPreviewController.startReplyToMessage(context, messages.get(positionOf(id)));
            }
            final MessageReplyHelper.ReplyMeta begun = ChatReplyPreviewController.peekPending();
            assertNotNull("a reply to row " + id, begun);
            return begun;
        }

        /** What a quote says of a file that has no caption. */
        String label(final long id)
        {
            final JsonObject row = row(id);
            if (row.has("album"))
            {
                int items = 0;
                for (final JsonElement e : log)
                {
                    final JsonObject other = e.getAsJsonObject();
                    items += (!"text".equals(other.get("kind").getAsString()) && other.has("album")) ? 1 : 0;
                }
                if (items > 1)
                {
                    return MediaAlbum.albumText((int) number(row.getAsJsonObject("album"), "count"), 0,
                                                MediaAlbumUi.words(context));
                }
            }
            final String kind = row.get("kind").getAsString();
            return "file".equals(kind) ? fileName(row)
                                       : GroupRelayedHistoryTest.AppStrings.value("media_label_" + kind);
        }
    }

    private GroupMessagelistAdapter showGroup(final GroupMessage... rows)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.group_message_list_fragment = group;
        return group.adapter;
    }

    private MessagelistAdapter showDirect(final Message... rows)
    {
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.message_list_fragment = chat;
        return chat.adapter;
    }

    // ---- rows ----

    private static String fileName(final JsonObject row)
    {
        switch (row.get("kind").getAsString())
        {
            case "photo":
                return "photo" + number(row, "row") + ".jpg";
            case "video":
                return "clip" + number(row, "row") + ".mp4";
            default:
                return "report.pdf";
        }
    }

    private static String tagOf(final JsonObject row)
    {
        final JsonObject album = row.getAsJsonObject("album");
        final String id = String.format(java.util.Locale.ROOT, "%016x", 0x0123456789abcdefL + number(album, "of"));
        return MediaAlbumTest.item(id, (int) number(album, "index"), (int) number(album, "count"), 0,
                                   album.get("caption").getAsBoolean());
    }

    private GroupMessage groupRow(final JsonObject row)
    {
        final boolean text = "text".equals(row.get("kind").getAsString());
        final String author = keyOf(row.get("author").getAsString());
        final long ms = number(row, "ms");
        final GroupMessage m = text ? groupText(number(row, "row"), author, ms, row.get("words").getAsString())
                                    : groupFile(number(row, "row"), author, ms, fileName(row));
        if (!row.get("confirmed").getAsBoolean())
        {
            m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        }
        if (row.has("album") && !text)
        {
            m.msg_id_hash = tagOf(row);
        }
        m.private_message = (row.has("private") && row.get("private").getAsBoolean()) ? 1 : 0;
        return m;
    }

    private Message directRow(final JsonObject row)
    {
        final boolean text = "text".equals(row.get("kind").getAsString());
        final String author = row.get("author").getAsString();
        final long ms = number(row, "ms");
        final Message m = text ? directText(number(row, "row"), author, ms, row.get("words").getAsString())
                               : directFile(number(row, "row"), author, ms, fileName(row));
        if (row.has("album"))
        {
            if (text)
            {
                m.msg_idv3_hash = tagOf(row);
            }
            else
            {
                m.ft_id_anchor_hex = tagOf(row);
            }
        }
        return m;
    }

    private GroupMessage groupText(final long id, final String author, final long ms, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = author;
        m.direction = ME.equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    private GroupMessage groupFile(final long id, final String author, final long ms, final String name)
    {
        final GroupMessage m = groupText(id, author, ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        return m;
    }

    private static Message directText(final long id, final String author, final long ms, final String words)
    {
        final Message m = new Message();
        m.id = id;
        m.tox_friendpubkey = A;
        m.direction = "me".equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    /** A file that is here and shows its picture. */
    private static Message directFile(final long id, final String author, final long ms, final String name)
    {
        final Message m = directText(id, author, ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.filedb_id = id;
        m.filetransfer_id = -1L;
        m.filename_fullpath = "content://khandaq/" + id;
        return m;
    }

    private static MessageReplyHelper.ReplyMeta head(final long id, final long ms, final String author,
                                                     final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = id;
        meta.senderPubkeyTail = (author == null) ? "" : tail(keyOf(author));
        meta.sortTimestampMs = T0 + ms;
        meta.senderName = "someone";
        meta.previewText = words;
        return meta;
    }

    private static String keyOf(final String author)
    {
        return "me".equals(author) ? ME : "A".equals(author) ? A : B;
    }

    private static String key(final String pair)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            key.append(pair);
        }
        return key.toString();
    }

    private static String tail(final String key)
    {
        return MessageReplyHelper.pubkeyTail(key);
    }

    private static long number(final JsonObject from, final String name)
    {
        return from.get(name).getAsLong();
    }

    /** The app's strings in English (GroupRelayedHistoryTest) and the plurals they leave out. */
    private static Context words(final Context base)
    {
        final Resources strings = new GroupRelayedHistoryTest.AppStrings(base).getResources();
        final Resources resources = new Resources(strings.getAssets(), strings.getDisplayMetrics(),
                                                  strings.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return strings.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return strings.getString(id, formatArgs);
            }

            @NonNull
            @Override
            public CharSequence getText(final int id)
            {
                return strings.getText(id);
            }

            @NonNull
            @Override
            public String getQuantityString(final int id, final int quantity, final Object... formatArgs)
            {
                return quantity + " photos";
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }
}
