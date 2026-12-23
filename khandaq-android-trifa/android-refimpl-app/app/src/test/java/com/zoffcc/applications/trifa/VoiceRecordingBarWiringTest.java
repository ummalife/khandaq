package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 4): every end of a voice note's recording gives the
 * row of the field back to TalkBack, with its own value, as each end comes to the bar's hide()
 * (VoiceRecordingBarSpeechTest has what hide() does): Send and Cancel of the bar, a tap on the button of a locked
 * recording, the lift and the slide of the hold, a note that starts playing, a failure of the recording and the
 * chat's pause, in a person's chat and in a group. The chat's pause is also the end an incoming call that is taken
 * and another app over the chat come to: the recorder has no end of its own for them (no focus of the sound, no state
 * of a call). A refused microphone ends before the bar comes. The bar's words in every language the app ships, and
 * the views the bar binds where its layouts have them.
 */
public class VoiceRecordingBarWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CHAT = JAVA + "MessageListActivity.java";
    private static final String GROUP = JAVA + "GroupMessageListActivity.java";
    private static final String HIDE = "set_recording_pop_visibilty_s(false);";

    @Test
    public void hide_is_the_one_way_the_bar_goes()
    {
        for (final String chat : new String[]{CHAT, GROUP})
        {
            assertTrue(chat, bare(body(read(chat), "static void set_recording_pop_visibilty_s(final boolean visible)"))
                    .contains("if(visible){voiceRecordingUiHelper.show();}else{voiceRecordingUiHelper.hide();}"));
            // Nothing else shows or hides the bar.
            assertFalse(chat, read(chat).contains("R.id.voice_recording_bar"));
            assertEquals(chat, 1, count(bare(read(chat)), "voiceRecordingUiHelper.hide()"));
        }
        // hide() gives the row back first, while the bar still shows the focus it may hold.
        final String hide = bare(body(read(JAVA + "ChatVoiceRecordingUiHelper.java"), "void hide()"));
        assertTrue(hide, hide.startsWith("{uncover();"));
    }

    @Test
    public void send_cancel_and_a_tap_on_a_locked_recording_give_the_row_back()
    {
        final String chat = bare(read(CHAT));
        assertTrue("Send", chat.contains("publicvoidonSend(){ml_is_rec_ok=true;ml_is_recording=false;" + bare(HIDE)
                                         + "}"));
        assertTrue("Cancel", chat.contains("publicvoidonCancel(){ml_is_rec_ok=false;ml_is_recording=false;" + bare(HIDE)
                                           + "}"));
        assertTrue("a tap on a locked recording", chat.contains("if(ml_is_recording){ml_is_rec_ok=true;"
                                                                + "ml_is_recording=false;" + bare(HIDE) + "return;}"));

        final String group = bare(read(GROUP));
        assertTrue("Send in a group", group.contains("publicvoidonSend(){signal_group_voice_recording_send();}"));
        assertTrue("Cancel in a group", group.contains("publicvoidonCancel(){signal_group_voice_recording_cancel();}"));
        assertTrue("a tap on a locked recording in a group",
                   group.contains("if(ml_is_recording){signal_group_voice_recording_send();return;}"));
        for (final String end : new String[]{"static void signal_group_voice_recording_send()",
                "static void signal_group_voice_recording_cancel()"})
        {
            assertTrue(end, bare(body(read(GROUP), end)).contains("stop_group_voice_recording_ui();"));
        }
        assertTrue("the end of a group's bar",
                   bare(body(read(GROUP), "static void stop_group_voice_recording_ui()")).contains(bare(HIDE)));
    }

    @Test
    public void the_lift_and_the_slide_of_the_hold_give_the_row_back()
    {
        final String chat = bare(read(CHAT));
        assertTrue("the lift", chat.contains("publicvoidsend(){end_voice_recording(true);}"));
        assertTrue("the slide", chat.contains("publicvoiddrop(){end_voice_recording(false);}"));
        assertInOrder(bare(body(read(CHAT), "static void end_voice_recording(final boolean send)")),
                      "if(ml_is_recording){", bare(HIDE));

        final String group = bare(read(GROUP));
        assertTrue("the lift in a group", group.contains("publicvoidsend(){end_group_voice_recording(true);}"));
        assertTrue("the slide in a group", group.contains("publicvoiddrop(){end_group_voice_recording(false);}"));
        assertInOrder(bare(body(read(GROUP), "static void end_group_voice_recording(final boolean send)")),
                      "signal_group_voice_recording_send();", "signal_group_voice_recording_cancel();");
    }

    @Test
    public void a_note_that_starts_playing_gives_the_row_back()
    {
        final String session = read(JAVA + "ChatVoiceSessionHelper.java");
        assertTrue("a note that starts playing ends a recording",
                   bare(body(session, "public static void onVoicePlaybackStarting()"))
                           .contains("cancelActiveVoiceRecording();"));
        assertInOrder(bare(body(session, "public static void cancelActiveVoiceRecording()")),
                      "MessageListActivity.cancelVoiceRecording();",
                      "GroupMessageListActivity.signal_group_voice_recording_cancel();");
        assertTrue("a person's chat ends the bar with the recording",
                   bare(body(read(CHAT), "static void cancelVoiceRecording()")).contains(bare(HIDE)));
    }

    @Test
    public void the_chats_pause_gives_the_row_back()
    {
        assertTrue("the pause of a person's chat ends the bar",
                   bare(body(read(CHAT), "protected void onPause()")).contains(bare(HIDE)));
        assertTrue("the pause of a group ends the bar",
                   bare(body(read(GROUP), "protected void onPause()")).contains("stop_group_voice_recording_ui();"));
    }

    @Test
    public void a_failure_of_the_recording_gives_the_row_back()
    {
        // Each way out of the thread that records, before it records or while, comes through the end of the bar.
        assertEnds(thread(read(CHAT)), bare(HIDE), 6);
        assertEnds(thread(read(GROUP)), "abort_group_voice_recording(false);", 5);
        assertTrue("a group's recording dropped ends the bar",
                   bare(body(read(GROUP), "static void abort_group_voice_recording(final boolean send)"))
                           .contains("stop_group_voice_recording_ui();"));
        // And the end of the thread, sent, dropped or failed.
        final String chat = thread(read(CHAT));
        assertTrue("the end of a person's chat's recording ends the bar",
                   chat.substring(chat.lastIndexOf("catch(Exceptione)")).contains(bare(HIDE)));
        final String group = thread(read(GROUP));
        final String groupEnd = group.substring(group.lastIndexOf("catch(Exceptione)"));
        assertTrue("the end of a group's recording ends the bar",
                   groupEnd.contains("stop_group_voice_recording_ui();"));
    }

    @Test
    public void a_refused_microphone_ends_before_the_bar_comes()
    {
        assertInOrder(bare(body(read(CHAT), "public boolean onLongClick(View v)")),
                      "if(!HelperCall.hasMicrophonePermission(v.getContext())){", "returnfalse;}",
                      "finalThreadml_rec_audio_thread=newThread()", "set_recording_pop_visibilty_s(true);");
        assertInOrder(bare(body(read(GROUP), "boolean start_group_voice_message_recording(final View v)")),
                      "if(!HelperCall.hasMicrophonePermission(v.getContext())){", "returnfalse;}",
                      "finalThreadml_rec_audio_thread=newThread()", "set_recording_pop_visibilty_s(true);",
                      "if(!HelperCall.hasMicrophonePermission(v.getContext())){abort_group_voice_recording(false);");
    }

    @Test
    public void the_bar_says_its_words_in_every_language_the_app_ships()
    {
        int languages = 0;
        File res = new File(RES);
        if (!res.isDirectory())
        {
            res = new File("app/" + RES);
        }
        for (final File values : res.listFiles((dir, name) -> name.startsWith("values")))
        {
            final File strings = new File(values, "strings.xml");
            if (!strings.isFile() || string(xml(strings.getPath()), "voice_recording_locked") == null)
            {
                continue;
            }
            languages++;
            final String words = string(xml(strings.getPath()), "voice_recording_title");
            assertNotNull(values.getName(), words);
            assertFalse(values.getName(), words.trim().isEmpty());
            assertFalse(values.getName(), words.contains("%"));
        }
        assertEquals("every language that says the lock", 37, languages);
        assertEquals("Recording a voice message", string(xml(RES + "values/strings.xml"), "voice_recording_title"));
    }

    @Test
    public void the_bar_binds_the_views_where_its_layouts_have_them()
    {
        for (final String layout : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final Document chat = xml(RES + "layout/" + layout);
            final Element row = byId(chat, "@+id/emoji_bar_input");
            assertNotNull(layout, row);
            assertNotNull("the microphone in the row the bar covers: " + layout, byId(row, "@+id/ml_button_recaudio"));
            final Element emojiBar = byId(chat, "@+id/emoji_bar");
            assertNotNull(layout, emojiBar);
            assertEquals(layout, emojiBar, row.getParentNode());
            assertTrue("the bar over the row, in the emoji bar: " + layout,
                       includes(emojiBar, "@layout/chat_voice_recording_bar"));
            assertTrue("the row of Cancel and Lock: " + layout,
                       includes(chat.getDocumentElement(), "@layout/chat_voice_recording_hints"));
        }
        final Document hints = xml(RES + "layout/chat_voice_recording_hints.xml");
        assertNotNull(byId(hints, "@+id/voice_recording_cancel"));
        assertNotNull(byId(hints, "@+id/voice_recording_lock"));
    }

    /** The text of the thread that records a voice note, bare. */
    private static String thread(final String source)
    {
        final String bare = bare(source);
        final int from = bare.indexOf("finalThreadml_rec_audio_thread=newThread()");
        final int to = bare.indexOf("ml_rec_audio_thread.start();", from);
        assertTrue(from >= 0 && to > from);
        return bare.substring(from, to);
    }

    /** Each return of {@code thread} comes after {@code end} in its own block, and there are {@code returns}. */
    private static void assertEnds(final String thread, final String end, final int returns)
    {
        final List<String> blocks = new ArrayList<>();
        int at = thread.indexOf("return;");
        while (at >= 0)
        {
            final String block = thread.substring(thread.lastIndexOf('{', at), at);
            assertTrue("a way out without the end of the bar: " + block, block.contains(end));
            blocks.add(block);
            at = thread.indexOf("return;", at + 1);
        }
        assertEquals(blocks.toString(), returns, blocks.size());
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

    private static boolean includes(final Element in, final String layout)
    {
        final NodeList all = in.getElementsByTagName("include");
        for (int i = 0; i < all.getLength(); i++)
        {
            if (layout.equals(((Element) all.item(i)).getAttribute("layout")))
            {
                return true;
            }
        }
        return false;
    }

    private static Element byId(final Document document, final String id)
    {
        return byId(document.getDocumentElement(), id);
    }

    private static Element byId(final Element in, final String id)
    {
        if (id.equals(in.getAttribute("android:id")))
        {
            return in;
        }
        final NodeList all = in.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element e = (Element) all.item(i);
            if (id.equals(e.getAttribute("android:id")))
            {
                return e;
            }
        }
        return null;
    }

    private static String string(final Document strings, final String name)
    {
        final NodeList all = strings.getElementsByTagName("string");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Node node = all.item(i);
            if (name.equals(((Element) node).getAttribute("name")))
            {
                return node.getTextContent();
            }
        }
        return null;
    }

    private static Document xml(final String path)
    {
        File file = new File(path);
        if (!file.isFile())
        {
            file = new File("app/" + path);
        }
        try
        {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
        }
        catch (Exception e)
        {
            throw new AssertionError(path, e);
        }
    }
}
