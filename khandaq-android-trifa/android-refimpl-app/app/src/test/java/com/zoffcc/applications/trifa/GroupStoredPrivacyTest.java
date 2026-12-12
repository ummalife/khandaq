package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): the rows stored before 12.12.2026. A join by a group's ID
 * stored toxcore's default privacy, public, in the group's row, whatever the group was; since then a row keeps none
 * until the group synced. In the first seconds after a start toxcore does not hold the group yet, and the dossier and
 * the menu of its row read that stored public: the menu offered Copy Group ID of a group by invitation only (seen on the
 * emulator, 12.12.2026). A group this device is in that toxcore does not hold has no privacy known now, as one toxcore
 * holds without its shared state; a group left keeps what it stored (section 8, rule 2).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupStoredPrivacyTest.Tox.class})
public class GroupStoredPrivacyTest
{
    private static final int PUBLIC = 0;
    private static final int PRIVATE = 1;
    private static final byte[] CHAT_ID = filled(32, 0x4B);
    private static final String GROUP = HelperGeneric.bytes_to_hex(CHAT_ID).toLowerCase(java.util.Locale.ROOT);

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        Tox.reset();
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        Tox.reset();
    }

    @Test
    public void the_menu_of_a_row_offers_no_key_while_toxcore_does_not_hold_the_group()
    {
        // The row an older version stored at a join by the ID of a group by invitation only: public.
        store(PUBLIC, false);
        Tox.inTox = false;
        assertFalse("no Copy Group ID before toxcore holds the group", AirRowActions.groupFacts(GROUP).sharesKey);
        // toxcore holds it, without its shared state: as before.
        Tox.inTox = true;
        Tox.name = "";
        Tox.privacy = PUBLIC;
        assertFalse(AirRowActions.groupFacts(GROUP).sharesKey);
        // Its state came: a group open to anyone with its key offers it.
        Tox.name = "Hidden Club";
        assertTrue(AirRowActions.groupFacts(GROUP).sharesKey);
        // A group by invitation only does not, once its row holds what toxcore says (its self join and every start
        // store it, HelperGroup.new_or_updated_group).
        Tox.privacy = PRIVATE;
        HelperGroup.update_group_in_db_privacy_state(GROUP, PRIVATE);
        assertFalse(AirRowActions.groupFacts(GROUP).sharesKey);
    }

    @Test
    public void the_rule_of_a_privacy_not_known_here()
    {
        assertTrue("not in toxcore yet", AirGroupModel.privacyUnknownHere(false, false, false));
        assertTrue("in toxcore without its state", AirGroupModel.privacyUnknownHere(true, false, false));
        assertFalse("in toxcore with its state", AirGroupModel.privacyUnknownHere(true, true, false));
        assertFalse("left: what it stored", AirGroupModel.privacyUnknownHere(false, false, true));
        assertFalse(AirGroupModel.privacyUnknownHere(true, false, true));
        assertFalse(AirGroupModel.showsKey(AirGroupModel.privacyToShow(PUBLIC, false, PUBLIC,
                                                                       AirGroupModel.privacyUnknownHere(false, false,
                                                                                                        false))));
    }

    @Test
    public void the_dossier_asks_the_same_rule() throws IOException
    {
        final String dossier = read("AirGroupDossierActivity.java");
        final int read = dossier.indexOf("private static State read(final String groupId)");
        final int rule = dossier.indexOf("AirGroupModel.privacyUnknownHere(groupNum >= 0,", read);
        assertTrue(read > 0 && rule > read && rule < dossier.indexOf("state.unsynced = unsynced;", read));
        // The left of the rule is the row's, read before it.
        final int left = dossier.indexOf("left = rows.get(0).group_we_left;", read);
        assertTrue(left > read && left < rule);
    }

    private void store(final int privacy, final boolean left)
    {
        final GroupDB g = new GroupDB();
        g.group_identifier = GROUP;
        g.name = "Hidden Club";
        g.privacy_state = privacy;
        g.group_we_left = left;
        g.group_active = true;
        db.insertIntoGroupDB(g);
    }

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }

    private static String read(final String name) throws IOException
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException("not found: " + name);
    }

    /** toxcore as the menu of a row asks it: whether it holds the group, its name, its privacy, our role. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final long NUMBER = 3L;
        static volatile boolean inTox = false;
        static volatile String name = "";
        static volatile int privacy = PUBLIC;

        static void reset()
        {
            inTox = false;
            name = "";
            privacy = PUBLIC;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return inTox && Arrays.equals(id, CHAT_ID) ? NUMBER : -1L;
        }

        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            return inTox && group_number == NUMBER ? name : null;
        }

        @Implementation
        protected static int tox_group_get_privacy_state(final long group_number)
        {
            return inTox && group_number == NUMBER ? privacy : -1;
        }

        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            // TOX_GROUP_ROLE_USER
            return 2;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            return 0;
        }
    }
}
