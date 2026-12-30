package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): every case of tools/groups/mention_vectors.json,
 * read from the repository, never from a copy, as each place of Android that asks whether a message of a group
 * mentions us reads it. "receive": a text that came, as the receive paths ask it (GroupMentionHelper.isSelfMentioned),
 * where a text under a key of ours asks nothing; "colour": the fill of the text in the chat, by the holder of a
 * member's text and then AirTranscript.fillOf; "captions": the rows of a caption that came in the fields of its file's
 * BEGIN, of which one that mentions us is enough (GroupBeginCaption.mentionsUs).
 *
 * <p>Each case is a group of its own: toxcore the stand-in of GroupJoinExitCostTest with the members of the case, our
 * key and our name in it those of the case, the keys this profile had there before a rejoin as OwnGroupKeys keeps
 * them, and the database in memory. A text comes from the first member of the case that is not us, one of ours from
 * us.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupMentionVectorsTest
{
    private static final String VECTORS = "../../../tools/groups/mention_vectors.json";
    private static final String[] READERS = {"receive", "colour", "captions"};

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private InMemoryOrma db;
    /** The group of the case read now. */
    private String group;

    @Before
    public void database()
    {
        OwnGroupKeys.forgetRead();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        TrifaToxService.is_tox_started = true;
    }

    @After
    public void tearDown()
    {
        OwnGroupKeys.forgetRead();
        GroupJoinExitCostTest.Tox.reset(-1L, new byte[32]);
        TrifaToxService.is_tox_started = startedBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void every_case_comes_to_what_the_vectors_say() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                 StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("docs/DESIGN-group-mentions-hidden.md", doc.get("rule").getAsString());
        assertEquals(1, doc.get("section").getAsInt());
        final JsonArray cases = doc.getAsJsonArray("cases");
        assertEquals("the vectors have another number of cases", 39, cases.size());

        final Map<String, List<String>> otherwise = noCase();
        int n = 0;
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final boolean mentionsUs = c.get("mentionsUs").getAsBoolean();
            final boolean ours = c.get("ours").getAsBoolean();
            groupOf(++n, c);
            final String author = ours ? c.get("self").getAsString() : firstOtherMember(c);
            if (c.has("rows"))
            {
                if (captionMentionsUs(author, c.getAsJsonArray("rows")) != mentionsUs)
                {
                    otherwise.get("captions").add(id);
                }
                continue;
            }
            final String text = c.get("text").getAsString();
            if (receivedMentionsUs(author, text) != mentionsUs)
            {
                otherwise.get("receive").add(id);
            }
            if (colouredAsMention(author, ours, text) != mentionsUs)
            {
                otherwise.get("colour").add(id);
            }
        }
        assertEquals("the readers read these cases otherwise than the vectors", noCase(), otherwise);
    }

    // ---- the readers ----

    /** Whether a text that came mentions us, as the receive paths ask it; a text under a key of ours asks nothing. */
    private boolean receivedMentionsUs(final String author, final String text)
    {
        return !OwnGroupKeys.isOwnKey(group, author) && GroupMentionHelper.isSelfMentioned(text, group);
    }

    /** Whether the chat colours the text as one that mentions us: the holder's check, then the fill of its bubble. */
    private boolean colouredAsMention(final String author, final boolean ours, final String text) throws Exception
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.direction = ours ? 1 : 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        final Method check = GroupMessageListHolder_text_incoming_not_read.class.getDeclaredMethod(
                "mentionsSelf", GroupMentionHelper.ParsedGroupText.class, GroupMessage.class);
        check.setAccessible(true);
        final boolean mentionsYou = (Boolean) check.invoke(null, GroupMentionHelper.parse(text), m);
        return AirTranscript.fillOf(m, mentionsYou) == AirBubbleFill.MENTION;
    }

    /** Whether the caption of a file of the author whose rows are these texts mentions us (GroupBeginCaption). */
    private boolean captionMentionsUs(final String author, final JsonArray rows)
    {
        final GroupMessage file = new GroupMessage();
        file.group_identifier = group;
        file.tox_group_peer_pubkey = author;
        file.direction = 0;
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        file.sent_timestamp = 1_000L;
        // The mark of the bytes its caption came in, as its BEGIN left it.
        file.begin_caption = repeat("C4", 32);
        file.id = db.insertIntoGroupMessage(file);
        long at = file.sent_timestamp;
        for (final JsonElement text : rows)
        {
            final GroupMessage row = new GroupMessage();
            row.group_identifier = group;
            row.tox_group_peer_pubkey = author;
            row.direction = 0;
            row.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            row.begin_caption = Long.toString(file.id);
            row.sent_timestamp = ++at;
            row.text = text.getAsString();
            db.insertIntoGroupMessage(row);
        }
        return GroupBeginCaption.mentionsUs(file);
    }

    // ---- the group of a case ----

    /**
     * The group of case n: toxcore lists its members, gives us our key and our name in it; the profile's row keeps our
     * key there now, the newest, and before it the keys we had there.
     */
    private void groupOf(final int n, final JsonObject c)
    {
        final String self = c.get("self").getAsString();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x2E);
        chatId[31] = (byte) n;
        GroupJoinExitCostTest.Tox.reset(900L + n, chatId);
        GroupJoinExitCostTest.Tox.selfKey = self;
        long peer = 1L;
        for (final JsonElement element : c.getAsJsonArray("members"))
        {
            final JsonObject member = element.getAsJsonObject();
            final String key = member.get("key").getAsString();
            if (key.equals(self))
            {
                GroupJoinExitCostTest.Tox.selfName = member.get("name").getAsString();
            }
            else
            {
                GroupJoinExitCostTest.Tox.member(peer++, key, member.get("name").getAsString());
            }
        }
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Mentions";
        db.insertIntoGroupDB(g);
        OwnGroupKeys.note(group, self, true);
        for (final JsonElement earlier : c.getAsJsonArray("earlier"))
        {
            OwnGroupKeys.note(group, earlier.getAsString(), false);
        }
    }

    private static String firstOtherMember(final JsonObject c)
    {
        final String self = c.get("self").getAsString();
        for (final JsonElement element : c.getAsJsonArray("members"))
        {
            final String key = element.getAsJsonObject().get("key").getAsString();
            if (!key.equals(self))
            {
                return key;
            }
        }
        throw new AssertionError(c.get("id").getAsString() + ": no member but us");
    }

    /** The ids each reader reads otherwise than the vectors: none yet. */
    private static Map<String, List<String>> noCase()
    {
        final Map<String, List<String>> lists = new LinkedHashMap<>();
        for (final String reader : READERS)
        {
            lists.put(reader, new ArrayList<>());
        }
        return lists;
    }

    private static String repeat(final String twoHex, final int times)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }
}
