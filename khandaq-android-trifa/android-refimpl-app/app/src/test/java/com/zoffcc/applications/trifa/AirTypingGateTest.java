package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 28): the field of a one-to-one conversation tells the person that we type only with Settings > Privacy >
 * Show that I'm typing on, never from Saved Messages, only for what the person types (the field has the focus: a draft
 * or a shared text the app puts in is not typing), never while a sent message is being edited, as on iOS, and only
 * while the field holds something to send, so emptying it stops at once, as on the desktop. The watcher that tells
 * toxcore is pinned in the source, as PrivacyPreferenceTest pins the switch.
 */
public class AirTypingGateTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_switch_and_saved_messages_decide_first()
    {
        assertTrue(AirTypingGate.mayAnnounce(true, false));
        assertFalse(AirTypingGate.mayAnnounce(false, false));
        assertFalse(AirTypingGate.mayAnnounce(true, true));
        assertFalse(AirTypingGate.mayAnnounce(false, true));
    }

    @Test
    public void what_the_person_types_into_the_field_is_typing()
    {
        assertTrue(AirTypingGate.announces(true, false, false, true, "a"));
        assertTrue(AirTypingGate.announces(true, false, false, true, "\u0633\u0644\u0627\u0645"));
        assertTrue(AirTypingGate.announces(true, false, false, true, "\uD83D\uDE00"));
        assertTrue(AirTypingGate.announces(true, false, false, true, "  hi  "));
    }

    @Test
    public void an_emptied_field_is_not_typing()
    {
        assertFalse(AirTypingGate.announces(true, false, false, true, ""));
        assertFalse(AirTypingGate.announces(true, false, false, true, null));
        assertFalse(AirTypingGate.announces(true, false, false, true, "   "));
        assertFalse(AirTypingGate.announces(true, false, false, true, "\n\t"));
        // The residue EmojiEditText leaves in an emptied field.
        assertFalse(AirTypingGate.announces(true, false, false, true, "\u200B"));
    }

    @Test
    public void text_the_app_puts_in_is_not_typing()
    {
        // A draft or a shared text goes into the field before the person touches it: the field has no focus.
        assertFalse(AirTypingGate.announces(true, false, false, false, "the draft"));
    }

    @Test
    public void the_edit_of_a_sent_message_is_not_typing()
    {
        // iOS: "an edit is not a new message on its way".
        assertFalse(AirTypingGate.announces(true, false, true, true, "the message, fixed"));
        assertTrue(AirTypingGate.announces(true, false, false, true, "the message, fixed"));
    }

    @Test
    public void the_field_rests_as_long_as_on_ios()
    {
        // ChatInputViewManager.swift: inactivityTimeout = 4.0.
        assertEquals(4_000L, AirTypingGate.IDLE_MS);
        assertEquals(AirTypingGate.IDLE_MS, MessageListActivity.TYPING_FLAG_DEACTIVATE_DELAY_IN_MILLIS);
    }

    @Test
    public void off_or_in_saved_messages_nothing_is_typing()
    {
        assertFalse(AirTypingGate.announces(false, false, false, true, "a"));
        assertFalse(AirTypingGate.announces(true, true, false, true, "a"));
    }

    @Test
    public void the_field_the_air_chat_shows_is_the_one_whose_watcher_tells_toxcore()
    {
        final String chat = read(JAVA + "MessageListActivity.java");
        assertTrue(chat.contains("ml_new_message = (com.vanniktech.emoji.EmojiEditText) findViewById(R.id.ml_new_message);"));
        assertTrue(chat.contains("ml_new_message.addTextChangedListener(new TextWatcher()"));
        // The Air composer is that view, not a field of its own.
        assertTrue(read(JAVA + "AirChatPanel.java").contains("field = activity.findViewById(R.id.ml_new_message);"));
        final String layout = read(RES + "layout/activity_message_list.xml");
        assertEquals(layout.indexOf("@+id/ml_new_message"), layout.lastIndexOf("@+id/ml_new_message"));
        assertTrue(layout.contains("@+id/ml_new_message"));
    }

    @Test
    public void the_watcher_asks_the_gate_and_stops_at_once_when_it_says_no()
    {
        final String watcher = watcher(read(JAVA + "MessageListActivity.java"));
        final int gate = watcher.indexOf("if (!AirTypingGate.announces(PrivacyPreference.sendsTyping,");
        final int start = watcher.indexOf("global_typing = 1;");
        assertTrue(gate > 0 && gate < start);
        final String refusal = watcher.substring(gate, watcher.indexOf("return;", gate));
        assertTrue(refusal.contains("FavoritesChatHelper.isFavoritesChat(friend_pubkey),"));
        assertTrue(refusal.contains("ChatReplyPreviewController.isEditActive(),"));
        assertTrue(refusal.contains("ml_new_message.hasFocus(), s))"));
        // The stop sends "not typing" only after a start (it checks global_typing == 1 first).
        assertTrue(refusal.contains("stop_self_typing_indicator();"));
        // The switch still goes first: off, neither a start nor a stop is sent.
        assertTrue(watcher.indexOf("if (!PrivacyPreference.sendsTyping)") < gate);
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
