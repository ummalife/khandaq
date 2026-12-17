package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md sections 2, 6 and 10): the gallery of a chat answers Show in chat
 * with what the conversation takes for its own chat, under the keys of ChatGalleryReturn, and reads the store only on
 * its worker: drawing an item reads nothing. It reads when what the open chat hears tells of a change, not by the
 * clock (PWR-01; the pace itself: ChatGalleryPaceTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatMediaGalleryActivityTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String AMINA = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Test
    public void show_in_chat_answers_what_the_conversation_takes()
    {
        final Intent person = ChatMediaGalleryActivity.result(42L, AMINA, false);
        assertEquals(42L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, person, AMINA, false));
        // Only for its own chat and kind.
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, person, AMINA, true));
        assertEquals(ChatGalleryReturn.NONE, ChatGalleryReturn.messageFor(Activity.RESULT_OK, person, "B2", false));
        final Intent group = ChatMediaGalleryActivity.result(7L, "abcdef", true);
        assertEquals(7L, ChatGalleryReturn.messageFor(Activity.RESULT_OK, group, "ABCDEF", true));
        assertEquals(ChatGalleryReturn.EXTRA_MESSAGE_ID, ChatMediaGalleryActivity.EXTRA_MESSAGE_ID);
        assertEquals(ChatGalleryReturn.EXTRA_CHAT_KEY, ChatMediaGalleryActivity.EXTRA_CHAT_KEY);
        assertEquals(ChatGalleryReturn.EXTRA_GROUP, ChatMediaGalleryActivity.EXTRA_GROUP);
        assertEquals(ChatGalleryReturn.GALLERY, ChatMediaGalleryActivity.class.getName());
    }

    @Test
    public void the_screen_reads_the_store_only_on_its_worker() throws IOException
    {
        final String screen = read(JAVA + "ChatMediaGalleryActivity.java");
        assertFalse("the screen asks the store nothing itself",
                    screen.contains("orma.select") || screen.contains("TrifaToxService.orma"));
        final int read = screen.indexOf("ChatGalleryRead.read(");
        assertTrue(read > 0);
        assertEquals("one read", read, screen.lastIndexOf("ChatGalleryRead.read("));
        final int worker = screen.lastIndexOf("worker.execute(() -> {", read);
        assertTrue("the read runs on the worker", worker > 0);
        assertFalse("inside the worker's task", screen.substring(worker, read).contains("});"));
        final String reader = read(JAVA + "ChatGalleryRead.java");
        // It starts, accepts or asks for nothing: no snapshot of a transfer, which may start one.
        assertFalse(reader.contains("snapshotFrom"));
        assertFalse(reader.contains("kickstart"));
        assertFalse(reader.contains("accept_incoming"));
    }

    @Test
    public void the_screen_reads_on_what_the_open_chat_hears_and_not_by_the_clock() throws IOException
    {
        final String screen = read(JAVA + "ChatMediaGalleryActivity.java");
        // PWR-01: the one timer of the screen is the pace's.
        assertEquals("one delayed post", screen.indexOf("postDelayed("), screen.lastIndexOf("postDelayed("));
        assertTrue(screen.contains("main.postDelayed(step, delayMs);"));
        // It holds the open chat's watcher while it is started and gives it back only if it is still its own.
        final int start = screen.indexOf("protected void onStart()");
        final int stop = screen.indexOf("protected void onStop()");
        assertTrue(screen.indexOf("AirRepository.chatWatcher = chatWatcher;", start) < stop);
        assertTrue(screen.indexOf("if (AirRepository.chatWatcher == chatWatcher)", stop) > stop);
        assertTrue(screen.indexOf("AutoDeleteFriend.unwatch(heldWatcher);", stop) > stop);
        // What it hears comes on any thread: the pace hears of it on the main thread.
        assertTrue(screen.contains("main.post(takeChange);"));
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
