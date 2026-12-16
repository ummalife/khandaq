package com.zoffcc.applications.trifa;

import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): the first look of a chat (the
 * person, the tray of what waits for them) asks the database on the worker only; the main thread waits for it, a
 * moment at most (AirChatPanel.readFirstLook, FirstRead).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirChatFirstLookTest
{
    private static final String KEY = "C3".repeat(32);

    /** The profile's tables in memory, each query kept with the thread that asked it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> tables = new CopyOnWriteArrayList<>();

        private void asked(final String table)
        {
            askedOn.add(Thread.currentThread());
            tables.add(table);
        }

        @Override
        public FriendList selectFromFriendList()
        {
            asked("FriendList");
            return super.selectFromFriendList();
        }

        @Override
        public Message selectFromMessage()
        {
            asked("Message");
            return super.selectFromMessage();
        }

        @Override
        public GroupMessage selectFromGroupMessage()
        {
            asked("GroupMessage");
            return super.selectFromGroupMessage();
        }

        @Override
        public GroupDB selectFromGroupDB()
        {
            asked("GroupDB");
            return super.selectFromGroupDB();
        }

        @Override
        public GroupPeerDB selectFromGroupPeerDB()
        {
            asked("GroupPeerDB");
            return super.selectFromGroupPeerDB();
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            asked("TRIFADatabaseGlobalsNew");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }

        @Override
        public Filetransfer selectFromFiletransfer()
        {
            asked("Filetransfer");
            return super.selectFromFiletransfer();
        }

        @Override
        public FileDB selectFromFileDB()
        {
            asked("FileDB");
            return super.selectFromFileDB();
        }
    }

    private OrmaDatabase before;
    private AskedOrma orma;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
    }

    @After
    public void close()
    {
        TrifaToxService.orma = before;
    }

    @Test(timeout = 30_000L)
    public void the_first_look_asks_the_database_on_the_worker_only()
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = KEY;
        friend.name = "Amina";
        orma.insertIntoFriendList(friend);
        // A text of ours she has: she is away, so the tray is asked for (its words are the app's resources, which
        // these tests do not have, so nothing waits in it).
        final Message delivered = new Message();
        delivered.tox_friendpubkey = KEY;
        delivered.direction = 1;
        delivered.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        delivered.read = true;
        delivered.text = "salam";
        delivered.sent_timestamp = System.currentTimeMillis();
        orma.insertIntoMessage(delivered);

        final Thread main = Looper.getMainLooper().getThread();
        assertSame(main, Thread.currentThread());
        final FirstRead<?> look = AirChatPanel.readFirstLook(ApplicationProvider.getApplicationContext(), KEY, false);
        assertTrue(look.awaitInTime(20_000L, Runnable::run, late -> fail("came later: " + late)));
        assertNotNull("the look was read", look.value());

        // The person and the tray were asked of the database, every time on the worker.
        assertTrue(orma.tables.toString(), orma.tables.contains("FriendList"));
        assertTrue(orma.tables.toString(), orma.tables.contains("Message"));
        for (final Thread asked : orma.askedOn)
        {
            assertNotSame(asked.getName(), main, asked);
        }
    }
}
