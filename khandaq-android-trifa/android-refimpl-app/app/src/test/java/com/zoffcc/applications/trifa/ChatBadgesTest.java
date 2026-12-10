package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Configuration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us on the chat list
 * (docs/DESIGN-chatlist-badges.md), against the cases the clients share, read from the repository
 * (tools/chatlist-badges/badge_vectors.json), never from a copy. Each chat case runs its events through the hooks the
 * app calls where it stores a reaction or a message (ChatBadgeBook), with the words a message carries on the wire (the
 * reply head and the mention block, read by MessageReplyHelper and GroupMentionHelper), as HelperMessageReaction and
 * HelperGroup hand them over; the row, the seen rule, where a chat opens and the counts through the functions the list
 * and the log call. What lies round them (the store, the buttons) is in ChatBadgeBookTest and ChatBadgeJumpsTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatBadgesTest
{
    private static final String VECTORS = "../../../tools/chatlist-badges/badge_vectors.json";
    private static final String GROUP = "0f0e0d0c0b0a09080706050403020100f0e0d0c0b0a090807060504030201000";

    private static JsonObject doc;
    private String savedToxId;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
    }

    @Before
    public void setUp()
    {
        savedToxId = TRIFAGlobals.global_my_toxid;
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_my_toxid = savedToxId;
        ChatBadgeBook.useStoreForTest(null);
        ChatBadgeBook.selfKeys = groupIdentifier -> null;
        ChatBadgeBook.blocked = ChatBadgeBook.BLOCKED_OR_HIDDEN;
    }

    private static JsonArray cases(final String section)
    {
        return doc.getAsJsonObject("cases").getAsJsonArray(section);
    }

    /** The key a name of the vectors stands for: 64 hexadecimal digits in upper case, as a key in a group. */
    static String keyOf(final String name)
    {
        try
        {
            final byte[] hash = MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder();
            for (final byte b : hash)
            {
                hex.append(String.format(Locale.ROOT, "%02X", b));
            }
            return hex.toString();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    private static List<String> strings(final JsonElement value)
    {
        final List<String> out = new ArrayList<>();
        if (value != null && value.isJsonArray())
        {
            for (final JsonElement one : value.getAsJsonArray())
            {
                out.add(one.getAsString());
            }
        }
        return out;
    }

    /** A store in memory that keeps what the book writes, as the database would. */
    static final class MemoryStore implements ChatBadgeBook.Store
    {
        final Map<String, ChatBadgeBook.Kept> rows = new java.util.LinkedHashMap<>();
        int loads = 0;
        int writes = 0;

        private static String key(final String chat, final ChatBadges.Mark mark)
        {
            return chat + "|" + mark.entry + "|" + mark.kind.code + "|" + mark.actor;
        }

        @Override
        public List<ChatBadgeBook.Kept> load()
        {
            loads++;
            return new ArrayList<>(rows.values());
        }

        @Override
        public void write(final String chat, final List<ChatBadges.Mark> gone, final List<ChatBadges.Mark> added)
        {
            writes++;
            for (final ChatBadges.Mark mark : gone)
            {
                rows.remove(key(chat, mark));
            }
            for (final ChatBadges.Mark mark : added)
            {
                // INSERT OR REPLACE: a row replaced goes to the end, as a new id.
                rows.remove(key(chat, mark));
                rows.put(key(chat, mark), new ChatBadgeBook.Kept(chat, mark));
            }
        }

        @Override
        public void clearChat(final String chat)
        {
            rows.values().removeIf(kept -> kept.chat.equals(chat));
        }

        @Override
        public void clearAll()
        {
            rows.clear();
        }
    }

    /**
     * One chat of a case on this client: its messages in the order of the log, as the rows of the database would
     * hold them (the words, the reactions, whether still new), and the hooks of ChatBadgeBook for each event, as the
     * app calls them: a message of a group once it is stored, a reaction once it changed what the message holds (a
     * copy that comes again changes nothing, HelperMessageReaction), an edit of the author, a deletion, a block.
     */
    private static final class VectorChat
    {
        final boolean group;
        final String me;
        final Set<String> blocked = new HashSet<>();
        final Map<String, Long> rowIds = new HashMap<>();
        final Map<Long, String> names = new HashMap<>();
        final Map<String, GroupMessage> groupRows = new HashMap<>();
        final Map<String, Message> friendRows = new HashMap<>();
        final Map<String, Map<String, String>> reactions = new HashMap<>();
        final Map<String, String> authors = new HashMap<>();
        /** The reply of each message as it came: an edit changes its words and keeps whom it answers. */
        final Map<String, JsonElement> replies = new HashMap<>();
        final List<String> order = new ArrayList<>();
        final Map<String, Long> times = new HashMap<>();
        final String chat;
        final String person;
        private long nextRow = 100L;

        VectorChat(final JsonObject chatCase)
        {
            group = "group".equals(chatCase.get("kind").getAsString());
            me = chatCase.get("me").getAsString();
            blocked.addAll(strings(chatCase.get("blocked")));
            // Android does not hide the messages of a member (GRP-09 is not on the phones): a hidden key of the
            // vectors runs as a blocked one, the nearest this client has.
            blocked.addAll(strings(chatCase.get("hidden")));
            person = keyOf("K_A");
            chat = group ? ChatBadgeBook.groupChat(GROUP) : ChatBadgeBook.friendChat(person);
            // Our own Tox ID: the key we write under between two people.
            TRIFAGlobals.global_my_toxid = keyOf(me) + "000000000000";
            ChatBadgeBook.selfKeys = groupIdentifier -> keyOf(me);
            final Set<String> blockedKeys = new HashSet<>();
            for (final String name : blocked)
            {
                blockedKeys.add(keyOf(name));
            }
            ChatBadgeBook.blocked = key -> key != null && blockedKeys.contains(key.toUpperCase(Locale.ROOT));
            for (final JsonElement message : chatCase.getAsJsonArray("messages"))
            {
                add(message.getAsJsonObject(), false);
            }
        }

        private void updateBlocked()
        {
            final Set<String> blockedKeys = new HashSet<>();
            for (final String name : blocked)
            {
                blockedKeys.add(keyOf(name));
            }
            ChatBadgeBook.blocked = key -> key != null && blockedKeys.contains(key.toUpperCase(Locale.ROOT));
        }

        ChatBadgeBook book()
        {
            return ChatBadgeBook.get();
        }

        void run(final JsonObject event)
        {
            final String what = event.get("do").getAsString();
            final String id = event.has("msg") ? event.get("msg").getAsString() : null;
            switch (what)
            {
                case "message":
                    add(event, true);
                    break;
                case "react":
                    react(id, event.get("by").getAsString(), event.get("emoji").getAsString());
                    break;
                case "unreact":
                    react(id, event.get("by").getAsString(), null);
                    break;
                case "edit":
                    edit(id, event);
                    break;
                case "seen":
                    if (rowIds.containsKey(id))
                    {
                        if (group)
                        {
                            groupRows.get(id).is_new = false;
                        }
                        book().seen(chat, Collections.singletonList(ChatBadgeBook.entryOf(rowIds.get(id))));
                    }
                    break;
                case "delete":
                    if (rowIds.containsKey(id))
                    {
                        final long row = rowIds.remove(id);
                        order.remove(id);
                        if (group)
                        {
                            ChatBadgeBook.groupMessageGone(GROUP, row);
                        }
                        else
                        {
                            ChatBadgeBook.friendMessageGone(person, row);
                        }
                    }
                    break;
                case "block":
                    blocked.add(event.get("key").getAsString());
                    updateBlocked();
                    ChatBadgeBook.keysBlocked(Collections.singletonList(keyOf(event.get("key").getAsString())));
                    break;
                case "markMentionsRead":
                    for (final ChatBadges.Mark mark : book().marks(chat))
                    {
                        final String name = names.get(Long.parseLong(mark.entry));
                        if (mark.kind == ChatBadges.Kind.MENTION && groupRows.containsKey(name))
                        {
                            groupRows.get(name).is_new = false;
                        }
                    }
                    book().clear(chat, ChatBadges.Kind.MENTION);
                    break;
                case "markReactionsSeen":
                    book().clear(chat, ChatBadges.Kind.REACTION);
                    break;
                case "clearHistory":
                    rowIds.clear();
                    order.clear();
                    ChatBadgeBook.chatGone(chat);
                    break;
                default:
                    throw new AssertionError("An event this test does not know: " + what);
            }
        }

        JsonObject state()
        {
            final ChatBadges.Summary summary = book().summary(chat);
            final JsonObject reacted = new JsonObject();
            reacted.addProperty("count", summary.reactions);
            reacted.addProperty("messages", summary.reactedMessages);
            if (summary.emoji.isEmpty())
            {
                reacted.add("emoji", com.google.gson.JsonNull.INSTANCE);
            }
            else
            {
                reacted.addProperty("emoji", summary.emoji);
            }
            reacted.add("target", nameOf(summary.reactionTarget));
            final JsonObject mentioned = new JsonObject();
            mentioned.addProperty("count", summary.mentions);
            mentioned.add("target", nameOf(summary.mentionTarget));
            final JsonObject state = new JsonObject();
            state.add("reactions", reacted);
            state.add("mentions", mentioned);
            return state;
        }

        private JsonElement nameOf(final String entry)
        {
            if (entry.isEmpty())
            {
                return com.google.gson.JsonNull.INSTANCE;
            }
            return new com.google.gson.JsonPrimitive(names.get(Long.parseLong(entry)));
        }

        /** A time between those of the messages round {@code place}, so that times keep the log's order. */
        private long timeAt(final int place)
        {
            final long step = 1_000_000L;
            final long before = place > 0 ? times.get(order.get(place - 1)) : 1_700_000_000_000L;
            if (place >= order.size())
            {
                return before + step;
            }
            return (before + times.get(order.get(place))) / 2;
        }

        /** The words of a message as they come: the head of its reply, its mention block, a text. */
        private String wordsOf(final JsonObject message, final long timeMs)
        {
            String body = message.has("text") ? message.get("text").getAsString() : "Words";
            final List<GroupMentionHelper.MentionEntry> mentions = new ArrayList<>();
            for (final String name : strings(message.get("mentions")))
            {
                final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
                entry.pubkey = keyOf(name);
                entry.handle = "m" + mentions.size();
                mentions.add(entry);
            }
            body = GroupMentionHelper.encodeMentionsBlock(body, mentions);
            if (message.has("replyTo") && !message.get("replyTo").isJsonNull())
            {
                final MessageReplyHelper.ReplyMeta head = new MessageReplyHelper.ReplyMeta();
                head.localMessageId = 7;
                head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(keyOf(message.get("replyTo").getAsString()));
                head.sortTimestampMs = timeMs - 1000L;
                head.senderName = message.get("replyTo").getAsString();
                head.previewText = "Earlier words";
                body = MessageReplyHelper.encode(head, body);
            }
            return body;
        }

        private void add(final JsonObject from, final boolean counts)
        {
            final String id = from.get("id").getAsString();
            if (rowIds.containsKey(id))
            {
                // A copy that came again (a relay, the history sync): HelperGroup finds it before it stores one.
                return;
            }
            final int place = from.has("at") ? from.get("at").getAsInt() : order.size();
            final long timeMs = timeAt(place);
            final String author = from.get("author").getAsString();
            final long row = nextRow++;
            rowIds.put(id, row);
            names.put(row, id);
            times.put(id, timeMs);
            authors.put(id, author);
            if (from.has("replyTo"))
            {
                replies.put(id, from.get("replyTo"));
            }
            order.add(place, id);
            final Map<String, String> held = new HashMap<>();
            if (from.has("reactions"))
            {
                for (final Map.Entry<String, JsonElement> one : from.getAsJsonObject("reactions").entrySet())
                {
                    held.put(one.getKey(), one.getValue().getAsString());
                }
            }
            reactions.put(id, held);
            if (group)
            {
                final GroupMessage m = new GroupMessage();
                m.id = row;
                m.group_identifier = GROUP;
                m.tox_group_peer_pubkey = keyOf(author);
                m.direction = author.equals(me) ? 1 : 0;
                m.private_message = from.has("private") && from.get("private").getAsBoolean() ? 1 : 0;
                m.sent_timestamp = timeMs;
                m.text = wordsOf(from, timeMs);
                m.is_new = counts;
                groupRows.put(id, m);
                if (counts)
                {
                    // HelperGroup.insert_into_group_message_db, after the row is in.
                    ChatBadgeBook.groupMessageStored(m, row);
                }
            }
            else
            {
                final Message m = new Message();
                m.id = row;
                m.tox_friendpubkey = person;
                m.direction = author.equals(me) ? 1 : 0;
                m.sent_timestamp = timeMs;
                m.is_new = counts;
                friendRows.put(id, m);
            }
        }

        /** A reaction that reaches the device; null emoji for one taken back. */
        private void react(final String id, final String by, final String emoji)
        {
            if (!rowIds.containsKey(id))
            {
                // HelperMessageReaction finds no message: nothing is stored, nothing is told.
                return;
            }
            if (group && by.equals(me))
            {
                // Our own packet coming back is dropped as an echo before anything is looked at.
                return;
            }
            final Map<String, String> held = reactions.get(id);
            final String before = held.get(by);
            if ((emoji == null && before == null) || (emoji != null && emoji.equals(before)))
            {
                // The same as the message holds: applyActor changes nothing, so nothing is told.
                return;
            }
            if (emoji == null)
            {
                held.remove(by);
            }
            else
            {
                held.put(by, emoji);
            }
            if (group)
            {
                final GroupMessage gm = groupRows.get(id);
                final boolean ours = gm.direction == 1 || keyOf(me).equalsIgnoreCase(gm.tox_group_peer_pubkey);
                ChatBadgeBook.groupReactionChanged(gm, ours, keyOf(by), emoji);
            }
            else
            {
                // Between two people the actor is the person, or we are (our own reaction, never received).
                final String actor = by.equals(me) ? TRIFAGlobals.global_my_toxid.substring(0, 64) : keyOf(by);
                ChatBadgeBook.friendReactionChanged(friendRows.get(id), actor, emoji);
            }
        }

        private void edit(final String id, final JsonObject event)
        {
            if (!rowIds.containsKey(id) || !group)
            {
                return;
            }
            final GroupMessage gm = groupRows.get(id);
            final JsonObject words = new JsonObject();
            words.add("mentions", event.get("mentions"));
            if (event.has("replyTo"))
            {
                replies.put(id, event.get("replyTo"));
            }
            if (replies.containsKey(id))
            {
                words.add("replyTo", replies.get(id));
            }
            gm.text = wordsOf(words, gm.sent_timestamp);
            // HelperMessageEdit.handleIncomingGroupEdit, after the row is written.
            ChatBadgeBook.groupMessageEdited(gm);
        }
    }

    @Test
    public void theVectorsAreThere()
    {
        assertEquals("docs/DESIGN-chatlist-badges.md", doc.get("rule").getAsString());
        assertTrue(cases("chat").size() >= 28);
        assertEquals(7, cases("seen").size());
        assertEquals(9, cases("flags").size());
        assertEquals(4, cases("open").size());
        assertEquals(6, cases("count").size());
    }

    @Test
    public void everyChatCaseOfTheVectors()
    {
        for (final JsonElement element : cases("chat"))
        {
            final JsonObject chatCase = element.getAsJsonObject();
            ChatBadgeBook.useStoreForTest(new MemoryStore());
            final VectorChat chat = new VectorChat(chatCase);
            for (final JsonElement event : chatCase.getAsJsonArray("events"))
            {
                chat.run(event.getAsJsonObject());
            }
            assertEquals(chatCase.get("name").getAsString() + ": " + chatCase.get("says").getAsString(),
                         chatCase.getAsJsonObject("expect"), chat.state());
        }
    }

    @Test
    public void everySeenCaseOfTheVectors()
    {
        for (final JsonElement element : cases("seen"))
        {
            final JsonObject one = element.getAsJsonObject();
            final JsonArray row = one.getAsJsonArray("row");
            final JsonArray view = one.getAsJsonArray("view");
            assertEquals(one.get("name").getAsString() + ": " + one.get("says").getAsString(),
                         one.get("expect").getAsBoolean(),
                         ChatBadges.rowSeen(row.get(0).getAsLong(), row.get(1).getAsLong(), view.get(0).getAsLong(),
                                            view.get(1).getAsLong(), one.get("onScreen").getAsBoolean()));
        }
    }

    private static int count(final JsonObject row, final String name)
    {
        return row.has(name) ? row.get(name).getAsInt() : 0;
    }

    @Test
    public void everyFlagsCaseOfTheVectors()
    {
        for (final JsonElement element : cases("flags"))
        {
            final JsonObject one = element.getAsJsonObject();
            final JsonObject row = one.getAsJsonObject("row");
            final boolean pinned = row.has("pinned") && row.get("pinned").getAsBoolean();
            final List<String> said = new ArrayList<>();
            for (final ChatBadges.RowFlag flag : ChatBadges.rowFlags(count(row, "transit"), count(row, "reactions"),
                                                                     count(row, "mentions"), count(row, "unread"),
                                                                     pinned))
            {
                said.add(flag.vectorName);
            }
            assertEquals(one.get("name").getAsString() + ": " + one.get("says").getAsString(),
                         strings(one.get("expect")), said);

            // The row of the list says the same with the marks of its chat (AirModel.Entry.flags).
            final ChatBadges.Summary summary =
                    new ChatBadges.Summary(count(row, "reactions"), count(row, "reactions"), "❤️", "m1", 1L,
                                           count(row, "mentions"), "m2", 2L);
            final AirModel.Entry entry = new AirModel.Entry("f:" + keyOf("K_A"), AirModel.EntryKind.DIRECT, "A",
                                                            AirModel.Reach.group(0), "", AirModel.PreviewStyle.MESSAGE,
                                                            null, "", 1L, count(row, "transit"),
                                                            count(row, "unread"), false, null, 0)
                    .withPin(pinned ? 1 : AirModel.Entry.PIN_NONE).withBadges(summary);
            final List<String> drawn = new ArrayList<>();
            for (final ChatBadges.RowFlag flag : entry.flags())
            {
                drawn.add(flag.vectorName);
            }
            assertEquals(one.get("name").getAsString() + " on the row", strings(one.get("expect")), drawn);
            assertEquals(one.get("name").getAsString() + ": the pin", drawn.contains("pin"), entry.pinMarkShows());
        }
    }

    @Test
    public void everyOpenCaseOfTheVectors()
    {
        for (final JsonElement element : cases("open"))
        {
            final JsonObject one = element.getAsJsonObject();
            final JsonObject row = one.getAsJsonObject("row");
            final ChatBadges.OpenAt at = ChatBadges.openAt(count(row, "unread"), row.has("mentionTarget"),
                                                           row.has("reactionTarget"));
            final JsonObject said = new JsonObject();
            said.addProperty("at", at.name().toLowerCase(Locale.ROOT));
            if (at == ChatBadges.OpenAt.MENTION)
            {
                said.addProperty("msg", row.get("mentionTarget").getAsString());
            }
            else if (at == ChatBadges.OpenAt.REACTION)
            {
                said.addProperty("msg", row.get("reactionTarget").getAsString());
            }
            assertEquals(one.get("name").getAsString() + ": " + one.get("says").getAsString(),
                         one.getAsJsonObject("expect"), said);
        }
    }

    @Test
    public void everyCountCaseOfTheVectors()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final Configuration english = new Configuration(app.getResources().getConfiguration());
        english.setLocale(Locale.ENGLISH);
        final Context context = app.createConfigurationContext(english);
        for (final JsonElement element : cases("count"))
        {
            final JsonObject one = element.getAsJsonObject();
            assertEquals("the count " + one.get("count").getAsInt(), one.get("expect").getAsString(),
                         AirUi.countText(context, one.get("count").getAsInt()));
        }
    }

    @Test
    public void marksKeptComeBackInTheirOrder()
    {
        final List<ChatBadges.Mark> kept = new ArrayList<>();
        kept.add(new ChatBadges.Mark(ChatBadges.Kind.REACTION, "5", 50L, "A", "👍"));
        kept.add(new ChatBadges.Mark(ChatBadges.Kind.MENTION, "7", 70L, "B", ""));
        kept.add(new ChatBadges.Mark(ChatBadges.Kind.REACTION, "3", 30L, "B", "❤️"));
        // The same person on the same message, kept again later: the newest wins.
        kept.add(new ChatBadges.Mark(ChatBadges.Kind.REACTION, "5", 50L, "A", "😂"));
        // A mention kept twice counts once.
        kept.add(new ChatBadges.Mark(ChatBadges.Kind.MENTION, "7", 70L, "B", ""));
        final ChatBadges badges = new ChatBadges(kept);
        final ChatBadges.Summary summary = badges.summary();
        assertEquals(2, summary.reactions);
        assertEquals(2, summary.reactedMessages);
        assertEquals("😂", summary.emoji);
        assertEquals("3", summary.reactionTarget);
        assertEquals(1, summary.mentions);
        assertEquals("7", summary.mentionTarget);
        assertFalse(badges.holds("9"));
        assertTrue(badges.holdsMention("7"));
    }

    @Test
    public void aLargeGroupCountsFromItsMarksAlone()
    {
        // 10 000 messages, 500 of them unread mentions of us (§8): the summary comes from the marks, and the first
        // jump goes to the oldest mention by its id.
        final MemoryStore store = new MemoryStore();
        final String chat = ChatBadgeBook.groupChat(GROUP);
        for (int i = 0; i < 10_000; i++)
        {
            if (i % 20 == 3)
            {
                final long row = 20_000L - i;
                store.rows.put(chat + "|" + row, new ChatBadgeBook.Kept(chat, new ChatBadges.Mark(
                        ChatBadges.Kind.MENTION, ChatBadgeBook.entryOf(row), 1_700_000_000_000L + i * 1000L,
                        keyOf("K_A"), "")));
            }
        }
        ChatBadgeBook.useStoreForTest(store);
        final long started = System.nanoTime();
        // What the build of the chat list asks for each row (AirRepository), by the id of the row.
        final ChatBadges.Summary summary = ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + GROUP);
        for (int i = 0; i < 10_000; i++)
        {
            // A row bound 10 000 times reads memory only.
            assertEquals(summary, ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + GROUP));
        }
        final long tookMs = (System.nanoTime() - started) / 1_000_000L;
        assertEquals(500, summary.mentions);
        assertEquals(ChatBadgeBook.entryOf(20_000L - 3), summary.mentionTarget);
        assertEquals("one read of the store, at the start", 1, store.loads);
        assertTrue("10 000 summaries took " + tookMs + " ms", tookMs < 5_000L);
    }
}
