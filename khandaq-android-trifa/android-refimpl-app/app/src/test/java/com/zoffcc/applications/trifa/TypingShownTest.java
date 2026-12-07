package com.zoffcc.applications.trifa;

import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.AirConversationModel.PresenceLine;
import static com.zoffcc.applications.trifa.AirModel.Reach;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 28): "typing" under the name in the title of a person's chat. toxcore calls back only when the person
 * starts or stops; the title read a flag that only that callback set and that every pause of the chat cleared, so a
 * chat opened while the person typed, or brought back to the screen, said "online" while the list's row said "typing".
 * The title now reads the mark the list keeps by key (AirRepository), which a stale mark ends for both; the callback
 * reaches it as before. toxcore is the stand-in {@link Tox}: Amina, friend 9.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {TypingShownTest.Tox.class})
public class TypingShownTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long AMINA = 9L;
    private static final String AMINA_KEY = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final long T0 = 1_795_000_000_000L;

    private final AtomicInteger chatReads = new AtomicInteger();

    @Before
    public void setUp()
    {
        MainActivity.cache_fnum_pubkey.clear();
        AirRepository.markTyping(AMINA_KEY, false, T0);
        // The open chat reads again when the repository says something changed (AirChatPanel's watcher).
        AirRepository.chatWatcher = chatReads::incrementAndGet;
    }

    @After
    public void tearDown()
    {
        AirRepository.chatWatcher = null;
        AirRepository.markTyping(AMINA_KEY, false, T0);
        MainActivity.cache_fnum_pubkey.clear();
    }

    @Test
    public void a_chat_opened_while_the_person_types_says_typing_at_once()
    {
        AirRepository.onFriendTyping(AMINA, 1);
        assertEquals(1, chatReads.get());
        // Read when the chat opens, or comes back to the screen: no callback comes then.
        assertTrue(AirRepository.isTyping(AMINA_KEY));
        assertTrue(AirRepository.isTyping(AMINA_KEY.toLowerCase(Locale.ROOT)));
        assertEquals(PresenceLine.Kind.TYPING, PresenceLine.of(Reach.DIRECT, AirRepository.isTyping(AMINA_KEY)).kind);
        assertEquals(PresenceLine.Kind.TYPING, PresenceLine.of(Reach.RELAY, AirRepository.isTyping(AMINA_KEY)).kind);

        AirRepository.onFriendTyping(AMINA, 0);
        assertEquals(2, chatReads.get());
        assertFalse(AirRepository.isTyping(AMINA_KEY));
        assertEquals(PresenceLine.Kind.ONLINE, PresenceLine.of(Reach.DIRECT, AirRepository.isTyping(AMINA_KEY)).kind);
    }

    @Test
    public void a_start_that_changes_nothing_reads_nothing_again()
    {
        AirRepository.onFriendTyping(AMINA, 1);
        AirRepository.onFriendTyping(AMINA, 1);
        assertEquals(1, chatReads.get());
        AirRepository.onFriendTyping(AMINA, 0);
        AirRepository.onFriendTyping(AMINA, 0);
        assertEquals(2, chatReads.get());
        // A friend number toxcore has no key for marks nobody.
        AirRepository.onFriendTyping(404L, 1);
        assertEquals(2, chatReads.get());
    }

    @Test
    public void a_stale_mark_ends_typing_and_a_start_after_it_is_a_start()
    {
        assertTrue(AirRepository.markTyping(AMINA_KEY, true, T0));
        assertFalse(AirRepository.markTyping(AMINA_KEY, true, T0 + 1_000L));
        assertTrue(AirRepository.isTyping(AMINA_KEY, T0 + 1_000L + AirRepository.TYPING_STALE_MS));
        assertFalse(AirRepository.isTyping(AMINA_KEY, T0 + 1_001L + AirRepository.TYPING_STALE_MS));

        assertTrue(AirRepository.markTyping(AMINA_KEY, true, T0 + 100_000L));
        // The mark was kept: a start long after it, with no stop between, changes what is said.
        assertTrue(AirRepository.markTyping(AMINA_KEY, true, T0 + 100_001L + AirRepository.TYPING_STALE_MS));
        assertTrue(AirRepository.markTyping(AMINA_KEY, false, T0 + 200_000L));
        assertFalse(AirRepository.markTyping(AMINA_KEY, false, T0 + 200_001L));
    }

    @Test
    public void the_list_and_the_open_chat_read_again_when_the_mark_goes_stale()
    {
        AirRepository.onFriendTyping(AMINA, 1);
        assertEquals(1, chatReads.get());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirRepository.TYPING_STALE_MS));
        assertEquals(1, chatReads.get());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_500L));
        assertEquals(2, chatReads.get());
    }

    @Test
    public void notes_to_yourself_and_an_unknown_chat_never_say_typing()
    {
        assertFalse(AirRepository.isTyping(null));
        assertFalse(AirRepository.isTyping(FavoritesChatHelper.CHAT_ID));
    }

    @Test
    public void the_title_reads_the_mark_kept_by_key()
    {
        final String panel = read(JAVA + "AirChatPanel.java");
        final String presence = method(panel, "private String presenceText(");
        assertTrue(presence.contains("PresenceLine.of(\n                s.reach, AirRepository.isTyping(publicKey), s.groupSeen);"));
        // Not the flag of the open chat, which a pause cleared and only a change set.
        assertFalse(presence.contains("friend_is_typing"));
        // A start or a stop of the open chat's person draws the title again at once.
        assertTrue(method(panel, "void onTypingChanged()").contains("bindHeader(shown);"));
    }

    @Test
    public void the_callback_reaches_the_list_and_the_open_chat()
    {
        final String main = read(JAVA + "MainActivity.java");
        final String callback = method(main, "static void android_tox_callback_friend_typing_cb_method(");
        final int mark = callback.indexOf("AirRepository.onFriendTyping(friend_number, typing);");
        assertTrue(mark > 0);
        assertTrue(mark < callback.indexOf("message_list_activity.set_friend_typing_indicator(typing);"));

        final String chat = read(JAVA + "MessageListActivity.java");
        assertTrue(method(chat, "public void set_friend_typing_indicator(").contains("airPanel.onTypingChanged();"));

        // toxcore calls the method by this name and signature in both of its callback sets.
        final String jni = read("../../jni-c-toxcore/jni-c-toxcore.c");
        assertEquals(2, count(jni, "tox_callback_friend_typing(tox_global, friend_typing_cb);"));
        assertTrue(jni.contains("\"android_tox_callback_friend_typing_cb_method\", \"(JI)V\")"));
        assertTrue(main.contains("static void android_tox_callback_friend_typing_cb_method(long friend_number, final int typing)"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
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

    /** toxcore: Amina is friend 9; no other number has a key. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        @Implementation
        protected static String tox_friend_get_public_key(final long friend_number)
        {
            return friend_number == AMINA ? AMINA_KEY : null;
        }
    }
}
