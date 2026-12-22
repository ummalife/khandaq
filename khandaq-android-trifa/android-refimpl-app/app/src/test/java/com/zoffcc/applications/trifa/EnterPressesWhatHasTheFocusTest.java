package com.zoffcc.applications.trifa;

import android.os.Bundle;
import android.text.InputType;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-09, WCAG 2.1.1, 22.12.2026): in a chat, Enter sends the message only from the input field.
 * The chats of a person, of a group and of an old conference sent the draft on every Enter of a hardware keyboard,
 * whatever had the focus: Enter never reached the microphone, Attach, the header, a bubble, Retry or Read more, so none
 * of them could be pressed from a keyboard, and where the field held a draft the draft went instead. The chat here is
 * the framework's views, routed as the three chats route a key (ChatInputBarHelper.sendsFromField); the wiring of the
 * three is checked in their sources.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class EnterPressesWhatHasTheFocusTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** The three chats, and the field each sends from. */
    private static final String[][] CHATS = {
            {"MessageListActivity.java", "ml_new_message"},
            {"GroupMessageListActivity.java", "ml_new_group_message"},
            {"ConferenceMessageListActivity.java", "ml_new_conf_message"},
    };

    /** A chat in the framework's views: Attach, the field with a draft, the microphone. */
    public static class Chat extends PinKeysTest.Framed
    {
        EditText field;
        View attach;
        View microphone;
        final List<String> sent = new ArrayList<>();
        final List<String> pressed = new ArrayList<>();

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            final LinearLayout bar = new LinearLayout(this);
            attach = control("Attach");
            field = new EditText(this);
            // The chats' field is multi-line: the soft keyboard's Enter is a line break there.
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            field.setText("Salam");
            microphone = control("Microphone");
            bar.addView(attach, new LinearLayout.LayoutParams(100, 50));
            bar.addView(field, new LinearLayout.LayoutParams(300, 50));
            bar.addView(microphone, new LinearLayout.LayoutParams(100, 50));
            setContentView(bar);
        }

        private View control(final String name)
        {
            final View view = new View(this);
            view.setContentDescription(name);
            view.setFocusable(true);
            view.setOnClickListener(v -> pressed.add(name));
            return view;
        }

        /** As the three chats route a key: a send key sends from the field, and any other view takes its keys. */
        @Override
        public boolean dispatchKeyEvent(final KeyEvent event)
        {
            if (ChatInputBarHelper.sendsFromField(event, getCurrentFocus(), field))
            {
                sent.add(field.getText().toString());
                field.setText("");
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        /** Enter pressed and let go, with {@code flags}. */
        void enter(final int flags)
        {
            dispatchKeyEvent(enterKey(KeyEvent.ACTION_DOWN, flags));
            dispatchKeyEvent(enterKey(KeyEvent.ACTION_UP, flags));
        }
    }

    /**
     * The IME's send action, a send key whatever the device (ChatInputBarHelper.isSendKey): a unit test has no keyboard
     * device to give a physical Enter, whose way through the chat is the same.
     */
    private static final int SEND = KeyEvent.FLAG_EDITOR_ACTION;
    /** The soft keyboard's Enter, a line break in the field. */
    private static final int SOFT = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;

    private static KeyEvent enterKey(final int action, final int flags)
    {
        return new KeyEvent(0L, 0L, action, KeyEvent.KEYCODE_ENTER, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags);
    }

    private static Chat chat()
    {
        return Robolectric.buildActivity(Chat.class).setup().get();
    }

    @Test
    public void enter_on_attach_presses_attach_and_sends_nothing()
    {
        final Chat chat = chat();
        assertTrue(chat.attach.requestFocus());
        assertTrue("what the chat is given", chat.getCurrentFocus() == chat.attach);

        chat.enter(SEND);

        assertEquals(List.of("Attach"), chat.pressed);
        assertEquals("the draft is not sent", List.of(), chat.sent);
        assertEquals("and stays in the field", "Salam", chat.field.getText().toString());
    }

    @Test
    public void enter_on_the_microphone_presses_it_and_sends_nothing()
    {
        final Chat chat = chat();
        assertTrue(chat.microphone.requestFocus());

        chat.enter(SEND);

        assertEquals(List.of("Microphone"), chat.pressed);
        assertEquals(List.of(), chat.sent);
    }

    @Test
    public void enter_in_the_field_sends_the_draft_and_presses_nothing()
    {
        final Chat chat = chat();
        assertTrue(chat.field.requestFocus());

        chat.enter(SEND);

        assertEquals(List.of("Salam"), chat.sent);
        assertEquals(List.of(), chat.pressed);
    }

    @Test
    public void only_a_send_key_in_the_field_sends()
    {
        final Chat chat = chat();
        final View field = chat.field;
        assertTrue(ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_DOWN, SEND), field, field));
        assertFalse("its release", ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_UP, SEND), field, field));
        assertFalse("the soft keyboard's Enter is a line break",
                    ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_DOWN, SOFT), field, field));
        assertFalse("another view has the focus",
                    ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_DOWN, SEND), chat.attach, field));
        assertFalse("nothing has the focus",
                    ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_DOWN, SEND), null, field));
        assertFalse("a chat with no field yet",
                    ChatInputBarHelper.sendsFromField(enterKey(KeyEvent.ACTION_DOWN, SEND), null, null));
    }

    @Test
    public void the_three_chats_send_only_from_their_field()
    {
        for (final String[] chat : CHATS)
        {
            final String dispatch = dispatchOf(chat[0]);
            assertTrue(chat[0], dispatch.contains("if(ChatInputBarHelper.sendsFromField(event,getCurrentFocus(),"
                                                  + chat[1] + ")){send_message_onclick(null);returntrue;}"
                                                  + "returnsuper.dispatchKeyEvent(event);}"));
            assertFalse(chat[0] + ": one rule for the send key", dispatch.contains("isSendKeyEvent("));
        }
        // Esc on a hardware keyboard still closes the open dossier first.
        ChatPinsTest.assertInOrder(dispatchOf("MessageListActivity.java"),
                                   "if(airPanel!=null&&airPanel.handleKey(event)){returntrue;}",
                                   "ChatInputBarHelper.sendsFromField(");
    }

    @Test
    public void every_screen_that_sends_on_a_key_sends_only_from_its_field()
    {
        final File[] files = sources().listFiles((dir, name) -> name.endsWith(".java"));
        assertNotNull(sources().getAbsolutePath(), files);
        final TreeSet<String> sending = new TreeSet<>();
        final TreeSet<String> sendKey = new TreeSet<>();
        for (final File file : files)
        {
            // The sources as they are: a comment stripper would take "image/*" in a string for a comment's start.
            final String code = ChatPinsTest.read(JAVA + file.getName());
            if (code.contains("boolean dispatchKeyEvent(") && code.contains("send_message_onclick("))
            {
                sending.add(file.getName());
            }
            if (code.contains("ChatInputBarHelper.isSendKeyEvent("))
            {
                sendKey.add(file.getName());
            }
        }
        final TreeSet<String> chats = new TreeSet<>();
        for (final String[] chat : CHATS)
        {
            chats.add(chat[0]);
        }
        assertEquals("a screen that sends on a key is one of the three, held above", chats, sending);
        assertEquals("the send key is asked through sendsFromField alone", new TreeSet<String>(), sendKey);
    }

    /** The body of a chat's dispatchKeyEvent without comments and whitespace, cut from the source as it is. */
    private static String dispatchOf(final String chat)
    {
        return ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + chat),
                                                   "public boolean dispatchKeyEvent(KeyEvent event)"));
    }

    private static File sources()
    {
        final File here = new File(JAVA);
        return here.isDirectory() ? here : new File("app/" + JAVA);
    }
}
