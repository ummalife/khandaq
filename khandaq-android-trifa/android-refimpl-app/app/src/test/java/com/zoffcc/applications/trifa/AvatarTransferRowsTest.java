package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (16.12.2026): the rows of our avatar transfers to a friend go when the friend goes offline, as toxcore's
 * transfers do. A receiver that neither takes nor cancels an avatar (a picture, or the avatar of size 0 that says we
 * have none, sent at every connection) left its row until the next start of the app: one more at each connection.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AvatarTransferRowsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON_A = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final String PERSON_D = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2";
    private static final int OUT = TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING.value;
    private static final int IN = TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_INCOMING.value;
    private static final int AVATAR = ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_AVATAR.value;
    private static final int DATA = ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA.value;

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
    public void a_friend_gone_takes_the_rows_of_our_avatars_to_them_and_nothing_else()
    {
        row(PERSON_A, OUT, AVATAR, 0, 1);
        row(PERSON_A, OUT, AVATAR, 2, 0);
        final long file = row(PERSON_A, OUT, DATA, 3, 4000);
        final long theirs = row(PERSON_A, IN, AVATAR, 65536, 900);
        final long other = row(PERSON_D, OUT, AVATAR, 0, 0);

        HelperFiletransfer.forget_outgoing_avatar_transfers(PERSON_A);

        assertEquals(Arrays.asList(file, theirs, other), ids());
    }

    @Test
    public void the_friend_going_offline_forgets_them_and_a_relay_does_not()
    {
        final String helper = bare(body(read(JAVA + "HelperGeneric.java"),
                                        "public static void update_friend_connection_status_helper("));
        assertInOrder(helper, "if(a_TOX_CONNECTION==TOX_CONNECTION_NONE.value){",
                      "if(!from_relay){HelperFiletransfer.forget_outgoing_avatar_transfers(f.tox_public_key_string);}",
                      "}else{went_online=true;");
    }

    private long row(final String key, final int direction, final int kind, final long fileNumber, final long size)
    {
        final Filetransfer f = new Filetransfer();
        f.tox_public_key_string = key;
        f.direction = direction;
        f.kind = kind;
        f.file_number = fileNumber;
        f.filesize = size;
        return db.insertIntoFiletransfer(f);
    }

    private List<Long> ids()
    {
        final List<Long> ids = new ArrayList<>();
        for (final Filetransfer f : db.transfers.all())
        {
            ids.add(f.id);
        }
        return ids;
    }
}
