package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.zoffcc.applications.trifa.ToxSaveContactNamesTest.named;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.friends;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.nospamKeys;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.save;
import static com.zoffcc.applications.trifa.ToxSaveSummaryTest.section;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7): a person's name lives in the Tox save of a backup, not in the line of
 * their chat. The restore (AndroidBackupImport) writes into the row of each contact the name the save keeps of them,
 * as toxcore would give it at the first start, so that the list names them from the first moment; one the save does
 * not name stays without a name, and the first start fills it as before (TrifaToxService, stored_friend_name_at_start).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class RestoredNamesFromSaveTest
{
    private static final String OWN_KEY = "872F45C1BAF8AC12C854003E6420C7459339056FF6E40E5BAD8B123AC397E117";
    private static final String KEY_NAMED = "A1".repeat(32);
    private static final String KEY_REQUEST = "C3".repeat(32);
    private static final String KEY_NAMELESS = "07".repeat(32);
    private static final String KEY_PLACEHOLDER = "29".repeat(32);
    private static final String KEY_ABSENT = "3A".repeat(32);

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
    public void a_restored_contact_has_the_name_its_save_keeps()
    {
        final Map<String, FriendList> rows = restore(person(KEY_NAMED, null), person(KEY_REQUEST, null),
                                                     person(KEY_NAMELESS, null), person(KEY_ABSENT, null));
        assertEquals("Contact one", rows.get(KEY_NAMED).name);
        // A request of ours that waits has no name in the save, one without a name there none either.
        assertEquals("", rows.get(KEY_REQUEST).name);
        assertEquals("", rows.get(KEY_NAMELESS).name);
        // A chat with nobody of the save (a contact the save lost): no name, as before.
        assertEquals("", rows.get(KEY_ABSENT).name);
    }

    @Test
    public void an_alias_stays_beside_the_name()
    {
        final Map<String, FriendList> rows = restore(person(KEY_NAMED, "Alias label"),
                                                     person(KEY_NAMELESS, "Second alias"));
        assertEquals("Contact one", rows.get(KEY_NAMED).name);
        assertEquals("Alias label", rows.get(KEY_NAMED).alias_name);
        assertEquals("", rows.get(KEY_NAMELESS).name);
        assertEquals("Second alias", rows.get(KEY_NAMELESS).alias_name);
    }

    /** A placeholder is never a name (docs/NAMES.md 5.2): the row waits for the name, as with none. */
    @Test
    public void a_placeholder_in_the_save_is_no_name()
    {
        assertEquals("", restore(person(KEY_PLACEHOLDER, null)).get(KEY_PLACEHOLDER).name);
    }

    // ---- helpers ----

    /** The save of the profile restored: its own keys and four contacts, then the end section. */
    private static byte[] profileSave()
    {
        return save(nospamKeys(OWN_KEY, "B66A6A0E"),
                    friends(named(3, KEY_NAMED, "Contact one"),
                            named(1, KEY_REQUEST, "Request one"),
                            named(3, KEY_NAMELESS, ""),
                            named(3, KEY_PLACEHOLDER, "friend #3")),
                    section(255, new byte[0]));
    }

    private static Map<String, Object> person(final String key, final String alias)
    {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "person");
        header.put("key", key);
        if (alias != null)
        {
            header.put("alias", alias);
        }
        return header;
    }

    /** The identity first, then the chats, in the order a backup holds them; the rows by their key. */
    @SafeVarargs
    private final Map<String, FriendList> restore(final Map<String, Object>... chats)
    {
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        restore.identity(profileSave());
        for (final Map<String, Object> chat : chats)
        {
            restore.chat(chat);
        }
        final Map<String, FriendList> rows = new HashMap<>();
        for (final FriendList row : db.selectFromFriendList().toList())
        {
            rows.put(row.tox_public_key_string, row);
        }
        assertEquals(chats.length, rows.size());
        return rows;
    }
}
