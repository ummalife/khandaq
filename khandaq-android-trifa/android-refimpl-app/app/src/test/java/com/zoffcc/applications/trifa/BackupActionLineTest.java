package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7 and 10.1): a "/me" line keeps its type in its row as it comes, a backup
 * Android makes carries it as "action", and a backup restored here keeps it, so that a "/me" from the desktop or iOS
 * goes on being one after a backup passes through Android.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BackupActionLineTest
{
    private static final String PERSON = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036";
    private static final String GROUP = "882321a41fa5250e0d46c3157372b41efb6b460c8d311e481cc357f8552f1dc2";
    private static final String MEMBER = "B2F10AF75048AECFB6072DCB2C6A2F44A60F7B883EC06417DD317834040C17A3";
    private static final int ACTION = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_ACTION.value;
    private static final int NORMAL = ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value;
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void aMeLineIsKeptAsAnActionAndEveryOtherTypeAsANormalText()
    {
        assertEquals(ACTION, ToxVars.TOX_MESSAGE_TYPE.kept(ACTION));
        assertEquals(NORMAL, ToxVars.TOX_MESSAGE_TYPE.kept(NORMAL));
        assertEquals(NORMAL, ToxVars.TOX_MESSAGE_TYPE.kept(ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_HIGH_LEVEL_ACK.value));
        assertEquals(NORMAL, ToxVars.TOX_MESSAGE_TYPE.kept(-1));
        assertTrue(ToxVars.TOX_MESSAGE_TYPE.isAction(ACTION));
        assertFalse(ToxVars.TOX_MESSAGE_TYPE.isAction(NORMAL));
    }

    /** Where a text comes, from a person and in a group, its row takes the type toxcore gave it. */
    @Test
    public void aTextThatComesKeepsTheTypeToxcoreGaveIt() throws IOException
    {
        final String person = code("HelperGeneric.java");
        assertTrue(person.contains(bare("m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.kept(tox_message_type);")));
        final String group = code("HelperGroup.java");
        assertTrue(group.contains(bare("m.TOX_MESSAGE_TYPE = ToxVars.TOX_MESSAGE_TYPE.kept(a_TOX_MESSAGE_TYPE);")));
    }

    @Test
    public void aBackupCarriesAMeLineAsAnActionAndNothingElse() throws IOException
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = PERSON;
        db.insertIntoFriendList(friend);
        db.insertIntoMessage(personText("waves", ACTION, 1_000_000L));
        db.insertIntoMessage(personText("Salam", NORMAL, 1_000_001L));
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "Hiking club";
        db.insertIntoGroupDB(group);
        db.insertIntoGroupMessage(groupText("is on the way", ACTION, 2_000_000L));
        db.insertIntoGroupMessage(groupText("Who walks on Saturday?", NORMAL, 2_000_001L));

        final List<Map<String, Object>> person = lines("person");
        assertEquals(2, person.size());
        assertEquals("waves", person.get(0).get("text"));
        assertEquals(Boolean.TRUE, person.get(0).get("action"));
        assertFalse(person.get(1).containsKey("action"));

        final List<Map<String, Object>> groupLines = lines("group");
        assertEquals(2, groupLines.size());
        assertEquals("is on the way", groupLines.get(0).get("text"));
        assertEquals(Boolean.TRUE, groupLines.get(0).get("action"));
        assertFalse(groupLines.get(1).containsKey("action"));
    }

    @Test
    public void aRestoredMeLineIsKeptAsAnAction() throws IOException
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.chat(header("person", PERSON));
        restore.message(line(PERSON, "waves", true, 1_000_000L));
        restore.message(line(PERSON, "Salam", false, 1_000_001L));
        restore.chat(header("group", GROUP.toUpperCase(java.util.Locale.ROOT)));
        restore.message(line(MEMBER, "is on the way", true, 2_000_000L));
        restore.message(line(MEMBER, "Who walks on Saturday?", false, 2_000_001L));

        final Map<String, Integer> person = new LinkedHashMap<>();
        for (final Message m : db.selectFromMessage().toList())
        {
            person.put(m.text, m.TOX_MESSAGE_TYPE);
        }
        assertEquals(Integer.valueOf(ACTION), person.get("waves"));
        assertEquals(Integer.valueOf(NORMAL), person.get("Salam"));
        final Map<String, Integer> group = new LinkedHashMap<>();
        for (final GroupMessage m : db.selectFromGroupMessage().toList())
        {
            group.put(m.text, m.TOX_MESSAGE_TYPE);
        }
        assertEquals(Integer.valueOf(ACTION), group.get("is on the way"));
        assertEquals(Integer.valueOf(NORMAL), group.get("Who walks on Saturday?"));
        assertNull(group.get("waves"));
    }

    private static Message personText(final String text, final int type, final long t)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = type;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.sent_timestamp = t;
        return m;
    }

    private static GroupMessage groupText(final String text, final int type, final long t)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = MEMBER;
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = type;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.message_id_tox = "";
        m.sent_timestamp = t;
        return m;
    }

    private static Map<String, Object> header(final String kind, final String key)
    {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", kind);
        header.put("key", key);
        return header;
    }

    private static Map<String, Object> line(final String from, final String text, final boolean action, final long t)
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", from);
        line.put("text", text);
        if (action)
        {
            line.put("action", true);
        }
        return line;
    }

    private static List<Map<String, Object>> lines(final String kind) throws IOException
    {
        final List<Map<String, Object>> out = new ArrayList<>();
        for (final BackupExport.Chat chat : new AndroidBackupSource(RuntimeEnvironment.getApplication()).chats())
        {
            final String name = chat.getClass().getSimpleName();
            if (kind.equals("Person".equals(name) ? "person" : "Group".equals(name) ? "group" : "saved"))
            {
                chat.lines(line -> out.add(line.line));
            }
        }
        return out;
    }

    private static String code(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File file = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return bare(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            }
        }
        throw new AssertionError("no " + name + " from " + new File("").getAbsolutePath());
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
