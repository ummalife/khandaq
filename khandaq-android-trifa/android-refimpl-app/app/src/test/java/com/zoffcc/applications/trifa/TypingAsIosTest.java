package com.zoffcc.applications.trifa;

import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 28, the coordinator's decisions of 07.12): typing behaves as on iOS. No time ends "typing" in the title
 * or the list: someone typing for long on an iPhone, which says it once, must not lose it; a link that ends does end it
 * (toxcore neither clears it nor calls back then, and says it again on the next link). The field rests four seconds
 * before "not typing" goes, as iOS's does, so a short pause does not make the word blink; and the edit of a sent
 * message tells nobody that we type. The paths run from toxcore's entry points in MainActivity, with the stand-in
 * toxcore of TypingShownTest (PersonA, friend 9).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {TypingShownTest.Tox.class})
public class TypingAsIosTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long PERSON_A = 9L;
    private static final String PERSON_A_KEY = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;

    private final AtomicInteger chatReads = new AtomicInteger();

    @Before
    public void setUp()
    {
        MainActivity.cache_fnum_pubkey.clear();
        MainActivity.android_tox_callback_friend_typing_cb_method(PERSON_A, 0);
        // The open chat reads again when the repository says something changed (AirChatPanel's watcher).
        AirRepository.chatWatcher = chatReads::incrementAndGet;
    }

    @After
    public void tearDown()
    {
        AirRepository.chatWatcher = null;
        MainActivity.android_tox_callback_friend_typing_cb_method(PERSON_A, 0);
        MainActivity.cache_fnum_pubkey.clear();
    }

    @Test
    public void someone_typing_for_long_stays_typing()
    {
        MainActivity.android_tox_callback_friend_typing_cb_method(PERSON_A, 1);
        assertEquals(1, chatReads.get());
        // Two minutes with nothing more from toxcore: nothing reads again, and the mark stays.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertEquals(1, chatReads.get());
        assertTrue(AirRepository.isTyping(PERSON_A_KEY));
        // No clock ends a mark: the stop does, or the end of the link.
        final String repository = read(JAVA + "AirRepository.java");
        assertFalse(repository.contains("TYPING_STALE"));
    }

    @Test
    public void a_link_that_ends_ends_typing()
    {
        MainActivity.android_tox_callback_friend_typing_cb_method(PERSON_A, 1);
        assertTrue(AirRepository.isTyping(PERSON_A_KEY));
        assertEquals(1, chatReads.get());

        MainActivity.android_tox_callback_friend_connection_status_cb_method(PERSON_A, NONE);
        assertFalse(AirRepository.isTyping(PERSON_A_KEY));
        assertEquals(2, chatReads.get());

        // A new link says nothing of typing until toxcore gives the person's state again.
        MainActivity.android_tox_callback_friend_connection_status_cb_method(PERSON_A, UDP);
        assertFalse(AirRepository.isTyping(PERSON_A_KEY));
        MainActivity.android_tox_callback_friend_typing_cb_method(PERSON_A, 1);
        assertTrue(AirRepository.isTyping(PERSON_A_KEY));
    }

    @Test
    public void a_link_that_ends_while_nobody_types_reads_nothing_again()
    {
        MainActivity.android_tox_callback_friend_connection_status_cb_method(PERSON_A, NONE);
        assertEquals(0, chatReads.get());
        assertFalse(AirRepository.isTyping(PERSON_A_KEY));
    }

    @Test
    public void the_field_rests_four_seconds_before_not_typing()
    {
        // iOS's inactivityTimeout (ChatInputViewManager.swift); it was one second here.
        assertEquals(4_000L, MessageListActivity.TYPING_FLAG_DEACTIVATE_DELAY_IN_MILLIS);
        final String watcher = watcher(read(JAVA + "MessageListActivity.java"));
        assertTrue(watcher.contains("Thread.sleep(TYPING_FLAG_DEACTIVATE_DELAY_IN_MILLIS);"));
    }

    @Test
    public void the_edit_of_a_sent_message_tells_nobody_that_we_type()
    {
        final String watcher = watcher(read(JAVA + "MessageListActivity.java"));
        final int gate = watcher.indexOf("if (!AirTypingGate.announces(");
        assertTrue(gate > 0);
        final String asked = watcher.substring(gate, watcher.indexOf("return;", gate));
        assertTrue(asked.contains("ChatReplyPreviewController.isEditActive(),"));
        assertTrue(gate < watcher.indexOf("global_typing = 1;"));
    }

    /** The body of the field's afterTextChanged in MessageListActivity. */
    private static String watcher(final String chat)
    {
        final int start = chat.indexOf("public void afterTextChanged(Editable s)");
        assertTrue(start > 0);
        final int end = chat.indexOf("public void beforeTextChanged(", start);
        assertTrue(end > start);
        return chat.substring(start, end);
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }
}
