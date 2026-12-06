package com.zoffcc.applications.trifa;

import android.text.InputFilter;
import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 27 with task 24, docs/DESIGN-emoji.md): an edited caption lets no removed emoji through, and a caption
 * of removed emoji alone, which comes into the field empty, saved so is unchanged: it never goes for everyone as a
 * caption saved empty does; words left as they were but for removed emoji save nothing. The same rule as iOS
 * (ChatMessageEditor, GroupCaptionEditTests).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CaptionEmojiTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RAINBOW_FLAG = "🏳️‍🌈";

    @Test
    public void the_field_of_an_edit_takes_no_removed_emoji()
    {
        // The field of a chat, which a caption's edit fills, carries the filter of the rules (AirChatPanel).
        assertTrue(bare(read(JAVA + "AirChatPanel.java")).contains("withRules[filters.length]=newKhandaqEmojiShown.FieldFilter();"));
        final EditText field = new EditText(RuntimeEnvironment.getApplication());
        field.setFilters(new InputFilter[]{new KhandaqEmojiShown.FieldFilter()});
        field.setText("At the lake " + RAINBOW_FLAG);
        assertEquals("At the lake ", field.getText().toString());
        field.getText().append("At the river " + RAINBOW_FLAG);
        assertFalse(field.getText().toString().contains("🌈"));
        field.setText(RAINBOW_FLAG);
        assertEquals("a caption of removed emoji alone comes in empty", "", field.getText().toString());
    }

    @Test
    public void words_left_as_they_were_but_for_removed_emoji_save_nothing()
    {
        // The field held "At the lake" of "At the lake 🏳️‍🌈": saved untouched, no edit goes.
        assertTrue(HelperMessageEdit.isUnchangedBody("At the lake " + RAINBOW_FLAG, "At the lake"));
        assertTrue(HelperMessageEdit.isUnchangedBody("At " + RAINBOW_FLAG + " the lake", "At  the lake"));
        assertTrue("as before", HelperMessageEdit.isUnchangedBody("At the lake", "At the lake"));
        assertTrue("a field without the filter", HelperMessageEdit.isUnchangedBody("At the lake " + RAINBOW_FLAG,
                                                                                   "At the lake " + RAINBOW_FLAG));
        assertFalse(HelperMessageEdit.isUnchangedBody("At the lake " + RAINBOW_FLAG, "At the river"));
        assertFalse("a face is no removed emoji", HelperMessageEdit.isUnchangedBody("At the lake \uD83D\uDE02",
                                                                                     "At the lake"));
    }

    @Test
    public void a_caption_of_removed_emoji_alone_saved_empty_is_unchanged()
    {
        assertTrue(HelperMessageEdit.emptySaveRemoves("At the lake"));
        assertTrue(HelperMessageEdit.emptySaveRemoves("At the lake " + RAINBOW_FLAG));
        assertTrue("a face is no removed emoji", HelperMessageEdit.emptySaveRemoves("😂"));
        assertFalse(HelperMessageEdit.emptySaveRemoves(RAINBOW_FLAG));
        assertFalse(HelperMessageEdit.emptySaveRemoves(RAINBOW_FLAG + " 🍺 "));
        assertFalse(HelperMessageEdit.emptySaveRemoves(""));
        assertFalse(HelperMessageEdit.emptySaveRemoves(null));
        // The words of the caption as the editor holds them, a reply's header aside.
        assertFalse(HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.directEditBody(RAINBOW_FLAG)));
        assertFalse(HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.groupEditBody(RAINBOW_FLAG)));

        // Both chats ask it before a caption saved empty goes.
        assertInOrder(bare(body(read(JAVA + "MessageListActivity.java"),
                                "public void send_text_message(final String friend_pubkey, final String message, "
                                + "final boolean rawStandalone)")),
                      "if(ChatReplyPreviewController.isCaptionEditActive()){",
                      "if(caption!=null&&HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.directEditBody("
                      + "caption.text))){",
                      "HelperMessageEdit.removeDirectCaption(this,caption);");
        assertInOrder(bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                "synchronized public void send_message_onclick(View view)")),
                      "if(ChatReplyPreviewController.isCaptionEditActive()){",
                      "if(caption!=null&&HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.groupEditBody("
                      + "caption.text))){",
                      "HelperMessageEdit.removeGroupCaption(this,caption);");
    }
}
