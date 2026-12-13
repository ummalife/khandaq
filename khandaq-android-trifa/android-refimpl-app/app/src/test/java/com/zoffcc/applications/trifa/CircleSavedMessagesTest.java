package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md sections 3 and 4): a circle recorded in Saved Messages is kept there as a
 * saved file is, nothing sent, under its tag (the message's {@code ft_id_anchor_hex}, where an album's item keeps its
 * id), and its row reads as a circle of the tag's length, ours, with no delivery mark. The circle's send of a
 * conversation (MessageListActivity's circle host) hands the file to {@code add_outgoing_file} inside
 * {@code MediaAlbumSend.writing}, which keeps it here for Saved Messages (FavoritesChatHelper.sendLocalOutgoingFile).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CircleSavedMessagesTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private Context context;
    private String outgoingBefore;

    @Before
    public void setUp() throws IOException
    {
        context = RuntimeEnvironment.getApplication();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        outgoingBefore = MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
        MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = folder.newFolder("outgoing").getAbsolutePath() + "/";
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = outgoingBefore;
    }

    private File recorded(final String name, final int bytes) throws IOException
    {
        final File dir = folder.newFolder("recorded");
        final File file = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(new byte[bytes]);
        }
        return file;
    }

    private Message row(final long id)
    {
        for (final Message m : db.messages.all())
        {
            if (m.id == id)
            {
                return m;
            }
        }
        throw new AssertionError("no row " + id);
    }

    @Test
    public void a_circle_kept_in_saved_messages_keeps_its_tag_and_reads_as_a_circle_of_ours()
    {
        final String tag = VideoMessages.writeTagHex(3_400L, VideoMessages.SIDE_PX, new byte[20]);
        final File file;
        try
        {
            file = recorded("circle_1a2b3c4d.mp4", 40_000);
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
        final Long id = MediaAlbumSend.writing(new String[]{tag, file.getName()},
                () -> FavoritesChatHelper.sendLocalOutgoingFile(context, file.getParent(), file.getName(),
                                                                file.length(), false));
        assertNotNull(id);
        assertTrue("kept: " + id, id > 0L);
        final Message m = row(id);
        assertEquals("in Saved Messages", FavoritesChatHelper.CHAT_ID, m.tox_friendpubkey);
        assertEquals("ours", 1, m.direction);
        assertEquals("its tag is the id it is kept under", tag.toUpperCase(Locale.ROOT), m.ft_id_anchor_hex);
        assertTrue("its file is kept here", new File(m.filename_fullpath).isFile());
        assertEquals(file.length(), new File(m.filename_fullpath).length());
        final VideoMessages.Shown circle = CircleRows.direct(m);
        assertNotNull("a circle", circle);
        assertTrue(circle.isCircle());
        assertEquals(3_400L, circle.durationMs);
        assertEquals("no delivery mark in Saved Messages", AirConversationModel.EntryStatus.NONE,
                     AirFileEntry.outgoingDirectStatus(m, true));
    }

    @Test
    public void a_file_kept_without_a_tag_stays_a_video()
    {
        final File file;
        try
        {
            file = recorded("clip.mp4", 40_000);
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
        final long id = FavoritesChatHelper.sendLocalOutgoingFile(context, file.getParent(), file.getName(),
                                                                  file.length(), false);
        assertTrue(id > 0L);
        assertNull(CircleRows.direct(row(id)));
    }
}
