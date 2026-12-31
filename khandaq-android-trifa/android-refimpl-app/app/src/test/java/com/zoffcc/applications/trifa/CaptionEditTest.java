package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 24): the caption of a photo, a video, a file or an album of ours is edited from the menu of its picture,
 * by the rules of a text. The caption is a text of its own that goes right after its file (DESIGN-media-albums.md 2.3),
 * and its edit goes as the edit of any text (186 to a person by its msgV3 id, 0x41 in a group by its message id). The
 * menu held the file, which has no words, so it had no Edit. Saved empty, the caption goes as Delete takes a text of
 * ours (the owner's decision D3, 06.12.2026: the other clients drop an empty edit), and an edited caption says "edited"
 * by the time of its picture.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CaptionEditTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/layout/";
    private static final String[] FILE_ROWS = {
            "message_list_ft_outgoing.xml", "message_list_ft_outgoing_compact.xml", "message_list_ft_incoming.xml",
            "message_list_ft_incoming_compact.xml", "message_group_list_ft_incoming.xml",
            "message_group_list_ft_incoming_compact.xml"};

    @After
    public void tearDown()
    {
        ChatReplyPreviewController.clear();
    }

    private static Message direct(final int direction, final String text)
    {
        final Message m = new Message();
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.tox_friendpubkey = "A1B2";
        return m;
    }

    private static GroupMessage group(final int direction, final String text, final int privateMessage)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.private_message = privateMessage;
        return m;
    }

    @Test
    public void the_caption_of_ours_is_the_text_edit_changes_and_no_other_is()
    {
        final Message ours = direct(1, "At the lake");
        assertSame(ours, HelperMessageEdit.ownDirectCaption(ours));
        assertNull("someone else's caption", HelperMessageEdit.ownDirectCaption(direct(0, "At the lake")));
        assertNull("no caption", HelperMessageEdit.ownDirectCaption(null));
        final Message file = direct(1, "photo.jpg");
        file.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        assertNull("a file is no caption", HelperMessageEdit.ownDirectCaption(file));
        assertNull("a row of another chat", HelperMessageEdit.ownDirectCaption(group(1, "At the lake", 0)));

        final GroupMessage ourGroup = group(1, "At the lake", 0);
        assertSame(ourGroup, HelperMessageEdit.ownGroupCaption(ourGroup));
        assertNull(HelperMessageEdit.ownGroupCaption(group(0, "At the lake", 0)));
        assertNull("a private message", HelperMessageEdit.ownGroupCaption(group(1, "At the lake", 1)));
        assertNull(HelperMessageEdit.ownGroupCaption(ours));
    }

    @Test
    public void an_edit_of_a_caption_is_saved_empty_and_the_button_saves_it_then()
    {
        assertFalse(ChatInputBarHelper.showsSend(""));
        assertTrue(ChatInputBarHelper.showsSend("words"));

        ChatReplyPreviewController.startEditGroupMessage(RuntimeEnvironment.getApplication(), group(1, "x", 0));
        assertTrue(ChatReplyPreviewController.isEditActive());
        assertFalse("an edit of a text is not saved empty", ChatReplyPreviewController.isCaptionEditActive());
        assertFalse(ChatInputBarHelper.showsSend(""));

        final GroupMessage caption = group(1, "At the lake", 0);
        ChatReplyPreviewController.startEditGroupMessage(RuntimeEnvironment.getApplication(), caption, true);
        assertTrue(ChatReplyPreviewController.isCaptionEditActive());
        assertTrue("the button records a voice note over an empty caption", ChatInputBarHelper.showsSend(""));
        assertSame(caption, ChatReplyPreviewController.consumeEditGroup());
        assertFalse(ChatReplyPreviewController.isCaptionEditActive());
        assertFalse(ChatInputBarHelper.showsSend(""));

        ChatReplyPreviewController.startEditDirectMessage(RuntimeEnvironment.getApplication(), direct(1, "At the lake"),
                                                          true);
        assertTrue(ChatReplyPreviewController.isCaptionEditActive());
        ChatReplyPreviewController.clear();
        assertFalse("a cancelled edit stayed one of a caption", ChatReplyPreviewController.isCaptionEditActive());
    }

    /**
     * KHANDAQ (task 24, 07.12.2026): Send over an empty caption reaches the save that takes the caption away, in a
     * person's chat and in Saved Messages too. An empty field returned before it got there: on the emulator a
     * caption cleared and saved stayed, and its edit with it; a group's Send saves the edit first.
     */
    @Test
    public void send_over_an_empty_caption_takes_it_away_in_a_chat_with_a_person()
    {
        final String send = bare(body(read(JAVA + "MessageListActivity.java"),
                                      "synchronized public void send_message_onclick("));
        assertInOrder(send, "if(normalized.isEmpty()&&ChatReplyPreviewController.isCaptionEditActive()){",
                      "send_text_message(pk,normalized);}return;}", "if(!normalized.isEmpty()){");
        final String save = bare(body(read(JAVA + "MessageListActivity.java"), "public void send_text_message("
                                                                               + "final String friend_pubkey, final "
                                                                               + "String message,"));
        assertInOrder(save, "if(ChatReplyPreviewController.isCaptionEditActive()){",
                      "HelperMessageEdit.removeDirectCaption(this,caption);");
        final String group = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                       "synchronized public void send_message_onclick("));
        assertInOrder(group, "if(ChatReplyPreviewController.isEditActive()){",
                      "if(newBody==null||newBody.trim().isEmpty())",
                      "HelperMessageEdit.removeGroupCaption(this,caption);");
    }

    @Test
    public void the_menu_of_a_picture_of_ours_edits_its_caption()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        final String direct = bare(body(read(JAVA + "AirMessagePopup.java"), "static boolean openDirect("));
        assertInOrder(direct, "held.captionDirect=HelperMessageEdit.ownDirectCaption((held.album!=null)?held.album.caption"
                              + ":directCaptionRow(m));",
                      // KHANDAQ (X-1, X-9): a caption under the rule of a text (MessageMenuVectorsTest).
                      "held.facts.canEdit=(isText&&HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m,"
                      + "now)))||((held.captionDirect!=null)&&HelperMessageEdit.menuOffersEdit(HelperMessageEdit"
                      + ".directEditWay(held.captionDirect,now)));");
        final String group = bare(body(read(JAVA + "AirMessagePopup.java"), "static boolean openGroup("));
        assertInOrder(group, "held.captionGroup=HelperMessageEdit.ownGroupCaption((held.album!=null)?held.album.caption"
                             + ":groupCaptionRow(m));",
                      // KHANDAQ (GRP-19): in the chat of its group, none in a group we left (groupEditWayHere).
                      "held.facts.canEdit=(isText&&HelperMessageEdit.menuOffersEdit(HelperMessageEdit.groupEditWayHere(m,"
                      + "now)))||((held.captionGroup!=null)&&HelperMessageEdit.menuOffersEdit(HelperMessageEdit"
                      + ".groupEditWayHere(held.captionGroup,now)));");
        assertTrue(popup.contains("caseEDIT:if(held.captionDirect!=null){HelperMessageEdit.editDirectCaption(activity,"
                                  + "held.captionDirect);end.run();break;}if(held.captionGroup!=null){HelperMessageEdit"
                                  + ".editGroupCaption(activity,held.captionGroup);end.run();break;}"));
        // The rules of a text: the reason it cannot be edited now is said, as for a text (ChatEditBlockReasonTest).
        final String edit = bare(read(JAVA + "HelperMessageEdit.java"));
        // KHANDAQ (X-9): by the rule of a text (HelperMessageEdit.editWay), the reason in its words when none.
        assertTrue(edit.contains("finalEditFactsf=directEditFacts(caption,System.currentTimeMillis());"
                                 + "finalintreason=(editWay(f)!=EditWay.NONE)?0:noWayReason(f);"
                                 + "if(reason!=0){AirComposerNotice.say(context.getString(reason),false);return;}"
                                 + "ChatReplyPreviewController.startEditDirectMessage(context,caption,true);"));
        assertTrue(edit.contains("finalEditFactsf=groupEditFacts(caption,System.currentTimeMillis());"
                                 + "finalintreason=(editWay(f)!=EditWay.NONE)?0:noWayReason(f);"
                                 + "if(reason!=0){AirComposerNotice.say(context.getString(reason),false);return;}"
                                 + "ChatReplyPreviewController.startEditGroupMessage(context,caption,true);"));
    }

    @Test
    public void a_caption_saved_empty_goes_as_delete_takes_a_text_of_ours()
    {
        final String direct = bare(body(read(JAVA + "MessageListActivity.java"),
                                        "public void send_text_message(final String friend_pubkey, final String "
                                        + "message, final boolean rawStandalone)"));
        assertInOrder(direct, "if(newBody==null||newBody.trim().isEmpty()){",
                      "if(ChatReplyPreviewController.isCaptionEditActive()){",
                      "HelperMessageEdit.removeDirectCaption(this,caption);");
        final String group = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                       "synchronized public void send_message_onclick(View view)"));
        assertInOrder(group, "if(newBody==null||newBody.trim().isEmpty()){",
                      "if(ChatReplyPreviewController.isCaptionEditActive()){",
                      "HelperMessageEdit.removeGroupCaption(this,caption);");
        final String edit = bare(read(JAVA + "HelperMessageEdit.java"));
        // For both, from Saved Messages on this device alone; in a group for everyone, as Delete does.
        assertTrue(edit.contains("MainActivity.selected_messages.add(caption.id);HelperMessage.delete_selected_messages("
                                 + "context,true,false,\"deletingMessages...\",!FavoritesChatHelper.isFavoritesChat("
                                 + "caption.tox_friendpubkey));"));
        assertTrue(edit.contains("MainActivity.selected_group_messages.add(caption.id);HelperConference"
                                 + ".delete_selected_group_messages(context,true,\"deletingMessages...\");"));
        // The button saves: it follows showsSend wherever it is drawn.
        assertTrue(bare(read(JAVA + "ChatInputBarHelper.java")).contains(
                "updateMicSendIcon(micSendButton,micIcon,sendIcon,showsSend(s));"));
        assertFalse(bare(read(JAVA + "AirChatPanel.java")).contains("has_sendable_chat_text(field.getText())"));
    }

    @Test
    public void an_edited_caption_says_so_by_the_time()
    {
        final Context context = RuntimeEnvironment.getApplication();
        final FrameLayout row = new FrameLayout(context);
        final TextView edited = new TextView(context);
        edited.setId(R.id.air_entry_edited);
        edited.setVisibility(View.GONE);
        row.addView(edited);

        ChatCaptionHelper.show_caption(row, "At the river", true);
        assertEquals(View.VISIBLE, edited.getVisibility());
        ChatCaptionHelper.show_caption(row, "At the river", false);
        assertEquals(View.GONE, edited.getVisibility());
        ChatCaptionHelper.show_caption(row, "  ", true);
        assertEquals("no caption, nothing edited to say", View.GONE, edited.getVisibility());
        ChatCaptionHelper.show_caption(row, "At the river", true);
        ChatCaptionHelper.show_caption(row, null);
        assertEquals("a row used again for a file without a caption", View.GONE, edited.getVisibility());

        final Message caption = direct(1, "The garden");
        caption.edited = true;
        final MediaAlbumUi.Album album = new MediaAlbumUi.Album(false, null, java.util.Collections.emptyList(), caption);
        assertTrue(album.captionEdited());
        assertFalse(new MediaAlbumUi.Album(false, null, java.util.Collections.emptyList(), null).captionEdited());
        assertTrue(bare(read(JAVA + "MediaAlbumUi.java")).contains(
                "ChatCaptionHelper.show_caption(itemView,caption,album.groupCaption(),album.captionEdited());"));
        assertTrue(bare(read(JAVA + "ChatCaptionHelper.java")).contains(
                "show_caption(holder.itemView,(caption==null)?null:caption.text,(caption!=null)&&caption.edited);"));
    }

    /** Every row of a file has "edited" in its meta, before the time, as a text's row has (air_entry_text.xml). */
    @Test
    public void every_row_of_a_file_has_edited_before_its_time() throws Exception
    {
        for (final String name : FILE_ROWS)
        {
            final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new File(RES + name));
            final NodeList metas = doc.getElementsByTagName("com.zoffcc.applications.trifa.AirEntryMetaLayout");
            boolean found = false;
            for (int i = 0; i < metas.getLength(); i++)
            {
                String before = null;
                final NodeList children = metas.item(i).getChildNodes();
                for (int j = 0; j < children.getLength(); j++)
                {
                    final Node child = children.item(j);
                    if (!(child instanceof Element))
                    {
                        continue;
                    }
                    final String id = ((Element) child).getAttribute("android:id");
                    if ("@+id/date_time".equals(id))
                    {
                        assertEquals(name, "@+id/air_entry_edited", before);
                        found = true;
                    }
                    if ("@+id/air_entry_edited".equals(id))
                    {
                        // The words are the layout's: show_caption only shows or hides them.
                        assertEquals(name, "@string/message_edited_marker", ((Element) child).getAttribute("android:text"));
                        assertEquals(name, "gone", ((Element) child).getAttribute("android:visibility"));
                    }
                    before = id;
                }
            }
            assertTrue(name + " has no time in its meta", found);
        }
    }
}
