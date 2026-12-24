package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;

import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): the edit of a message still in the In transit tray is
 * made in the field, as iOS makes it (ChatPrivateController.presentMessageEditor, updateEditInTransit,
 * cancelSendingOfTheEdit): the plate over the field has the clock and "In transit", Cancel sending under it; the plate
 * follows the tray, so once the text left it is the plate of an edit again; Save is the field's, by the rule asked
 * again on the row read by its id (docs/MESSAGE-TIME-AND-EDITS.md 3.2, QA-09: nothing goes twice, no other message
 * changes, no receipt made up). The draft the field held comes back when the edit ends, as on iOS (ChatMessageEditor).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class TransitEditInFieldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String BAR = "src/main/res/layout/chat_reply_preview_bar.xml";
    private static final long NOW = 1_790_000_000_000L;
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static Message own(final String text, final long messageId, final String hash, final boolean read)
    {
        final Message m = new Message();
        m.id = 41;
        m.direction = 1;
        m.tox_friendpubkey = "A1B2";
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        m.message_id = messageId;
        m.msg_idv3_hash = hash;
        m.read = read;
        m.sent_timestamp = NOW - 60_000L;
        return m;
    }

    private static AirChatPanel.TrayItem entry(final Message m) throws Exception
    {
        final Method textItem = AirChatPanel.class.getDeclaredMethod("textItem", Message.class, String.class, long.class,
                                                                     long[].class);
        textItem.setAccessible(true);
        return (AirChatPanel.TrayItem) textItem.invoke(null, m, "12:30", NOW, new long[]{m.id});
    }

    @Test
    public void the_pencil_of_an_entry_asks_the_rule_of_the_menu() throws Exception
    {
        // Never left: changed where it waits (IN_PLACE), the pencil is there.
        final Message queued = own("Bring water", -1L, null, false);
        assertEquals(HelperMessageEdit.EditWay.IN_PLACE, HelperMessageEdit.directEditWay(queued, NOW));
        final AirChatPanel.TrayItem waiting = entry(queued);
        assertNotNull(waiting);
        assertTrue(waiting.editable);
        assertTrue(waiting.neverLeft);
        assertEquals("Bring water", waiting.body);
        // Left, its receipt not come: no Edit (MSG-03 rule 5, as iOS's tray); it had the correction before.
        final Message left = own("Bring water", 7L, HASH, false);
        assertEquals(HelperMessageEdit.EditWay.NONE, HelperMessageEdit.directEditWay(left, NOW));
        assertFalse(entry(left).editable);
        // A forwarded text and a location never.
        final String forwarded = AirForward.MARK + "Forwarded from Amina\nSalam";
        assertTrue(HelperMessageEdit.isForwarded(forwarded));
        assertFalse(entry(own(forwarded, -1L, null, false)).editable);
        final String place = "khandaq-location:43.35000,42.43900";
        assertNotNull(HelperLocationMessage.parse(place));
        assertFalse(entry(own(place, -1L, null, false)).editable);
        final String panel = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirChatPanel.java"),
                                                                 "private static TrayItem textItem("));
        assertTrue(panel.contains("HelperMessageEdit.menuOffersEdit(HelperMessageEdit.directEditWay(m,now))"));
        assertFalse(panel.contains("directEditBlockReason"));
    }

    @Test
    public void the_entry_is_edited_in_the_field_under_the_plate_of_an_edit_in_transit()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        // Read by its id off the main thread, asked the rule again, then the field's edit in transit mode.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void editTrayItem(")),
                                   "finallongid=item.id;", "worker().post(()->{finalMessagem=readMessage(id);",
                                   "MAIN.post(()->{if(destroyed){return;}",
                                   "if(m==null||!trayIds.contains(id)||!HelperMessageEdit.menuOffersEdit("
                                   + "HelperMessageEdit.directEditWay(m,System.currentTimeMillis()))){"
                                   + "sayTrayProblem(R.string.air_tray_already_left);return;}",
                                   "ChatReplyPreviewController.startEditDirectMessage(activity,m);"
                                   + "ChatReplyPreviewController.setEditInTransit(true);");
        // The dialog is gone, and with it a second way to save: Save is the field's (MessageListActivity).
        assertFalse(panel.contains("saveTrayEdit"));
        assertFalse(panel.contains("R.string.air_tray_edit_title"));
        // The pencil and the row's TalkBack action open it, and the row's Edit.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private View newTrayRow("))
                               .contains("if(current!=null&&current.editable&&!trayDeparting){editTrayItem(current);}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void bindTrayRow("))
                               .contains("if(current!=null&&!trayDeparting){editTrayItem(current);}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void showTrayActions("))
                               .contains("actions.add(()->editTrayItem(item));"));
    }

    @Test
    public void the_plate_follows_the_tray_and_cancel_sending_ends_the_edit_first()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        // Wherever the tray's ids change: its binding and the departure when the person came online.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "private boolean bindTray(")),
                                   "trayIds=ids;", "updateEditInTransit();");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void departTray(")),
                                   "trayIds=newArrayList<>();updateEditInTransit();");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void updateEditInTransit("))
                               .contains("ChatReplyPreviewController.setEditInTransit(trayIds.contains(edited.id));"
                                         + "updateCounter();"));
        // Cancel sending under the plate: the edit ends with nothing saved, the draft back, then the message is
        // called off as the tray's Cancel sending does.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void cancelSendingOfTheEdit(")),
                                   "finalMessageedited=ChatReplyPreviewController.peekEditDirect();",
                                   "if(edited==null||!ChatReplyPreviewController.isEditInTransit()||trayDeparting){"
                                   + "return;}",
                                   "ChatReplyPreviewController.clear();cancelTrayItem(edited.id);");
        assertTrue(ChatPinsTest.bare(panel).contains(
                "finalViewcancelSending=activity.findViewById(R.id.chat_reply_cancel_sending);if(cancelSending!=null)"
                + "{cancelSending.setOnClickListener(v->cancelSendingOfTheEdit());}"));
        // An entry being edited, called off from its row: the edit ends, the field keeps the words.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void cancelTrayItem("))
                               .contains("for(finalMessagegone:removed){ChatReplyPreviewController.messageGone(false,"
                                         + "gone.id);}"));
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 6.1): in transit it changes where it waits, by the limit of an edit
        // as by the packet: 4096 characters of words, counted as the counter of a new text counts them.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void updateCounter("))
                               .contains("finalAirConversationModel.TextCountersaid=AirConversationModel.textCounter("
                                         + "body,0,true);"));
    }

    @Test
    public void the_plate_has_the_clock_and_in_transit_and_cancel_sending_under_it()
    {
        final Element bar = PresenceInTitleTest.xml(BAR).getDocumentElement();
        assertEquals("vertical", bar.getAttribute("android:orientation"));
        final Element row = PresenceInTitleTest.byId(bar, "chat_reply_row");
        assertEquals("horizontal", row.getAttribute("android:orientation"));
        assertEquals("center_vertical", row.getAttribute("android:gravity"));
        for (final String id : new String[]{"chat_reply_glyph", "chat_reply_header", "chat_reply_preview_text",
                                            "chat_reply_cancel"})
        {
            assertTrue(id, PresenceInTitleTest.hasId(row, id));
        }
        final Element cancel = PresenceInTitleTest.byId(bar, "chat_reply_cancel_sending");
        assertEquals(bar, cancel.getParentNode());
        assertEquals("@string/air_tray_cancel", cancel.getAttribute("android:text"));
        assertEquals("?attr/kqDanger", cancel.getAttribute("android:textColor"));
        assertEquals("@style/Widget.KQ.Air.Button.Link", cancel.getAttribute("style"));
        assertEquals("@dimen/kq_size_target_android", cancel.getAttribute("android:minHeight"));
        assertEquals("gone", cancel.getAttribute("android:visibility"));

        final String controller = ChatPinsTest.read(JAVA + "ChatReplyPreviewController.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void showEditMode(")),
                                   "finalbooleaninTransit=isEditInTransit();",
                                   "showGlyph(inTransit?R.drawable.kq_ic_clock_3:R.drawable.kq_ic_pencil);",
                                   "headerView.setText(context.getString(inTransit?R.string.air_filter_transit:"
                                   + "R.string.chat_edit_header));",
                                   "showCancelSending(inTransit);");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void setEditInTransit(")),
                                   "if(pendingEditDirect==null||inTransit==pendingEditInTransit){return;}",
                                   "pendingEditInTransit=inTransit;", "showEditMode(bar.getContext());");
        // A reply's plate and a hidden one never show it.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void show("))
                               .contains("showGlyph(R.drawable.kq_ic_reply);showCancelSending(false);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void hideBar("))
                               .contains("showCancelSending(false);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void unbind("))
                               .contains("cancelSendingView=null;"));
    }

    @Test
    public void the_plate_stands_right_over_the_field_under_the_tray()
    {
        // As the kit's foot and iOS's: the tray, then the plate, then the field.
        final String chat = ChatPinsTest.read("src/main/res/layout/activity_message_list.xml");
        ChatPinsTest.assertInOrder(chat, "android:id=\"@+id/air_tray\"", "<include layout=\"@layout/chat_reply_preview_bar\" />",
                                   "<include layout=\"@layout/chat_voice_recording_hints\" />",
                                   "android:id=\"@+id/emoji_bar\"");
        assertEquals(chat.indexOf("@layout/chat_reply_preview_bar"), chat.lastIndexOf("@layout/chat_reply_preview_bar"));
        // The dialog's title went with the dialog.
        assertFalse(ChatPinsTest.read("src/main/res/values/strings_air.xml").contains("\"air_tray_edit_title\""));
    }

    @Test
    public void the_draft_waits_until_the_edit_ends_as_on_ios()
    {
        final String controller = ChatPinsTest.read(JAVA + "ChatReplyPreviewController.java");
        // Kept as an edit begins, unless an edit holds the field already.
        for (final String start : new String[]{"static void startEditDirectMessage(final Context context, final Message "
                                               + "message, final boolean isCaption)",
                                               "static void startEditGroupMessage(final Context context, final "
                                               + "GroupMessage message, final boolean isCaption)"})
        {
            final String body = ChatPinsTest.bare(ChatPinsTest.body(controller, start));
            assertTrue(start, body.indexOf("keepDraftBeforeEdit();") < body.indexOf("pendingReply=null;"));
        }
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void keepDraftBeforeEdit("))
                               .contains("if(!isEditActive()){draftBeforeEdit=(inputField==null)?null:String.valueOf("
                                         + "inputField.getText());}"));
        // Back when the edit is cancelled, and after a Save in both chats; an edit that cannot be saved keeps its words.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void clear(")),
                                   "finalStringdraft=takeDraftBeforeEdit();",
                                   "if(wasEdit&&inputField!=null){putInField(draft);}");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(controller, "static void messageGone("))
                               .contains("draftBeforeEdit=null;"));
        // A reply chosen meanwhile ends the edit first, as on iOS: Send saved the edit under a reply's plate before.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(controller, "private static void show(")),
                                   "if(isEditActive()){clear();}", "pendingReply=meta;");
        final String chat = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "MessageListActivity.java"),
                "public void send_text_message(final String friend_pubkey, final String message, final boolean "
                + "rawStandalone)"));
        assertTrue(chat.contains("if(outcome==HelperMessageEdit.SaveOutcome.SAVED){ChatReplyPreviewController"
                                 + ".giveBackDraft(ml_new_message);}"));
        assertFalse(chat.contains("ChatReplyPreviewController.clear();HelperGeneric.clear_chat_input_field("
                                  + "ml_new_message);"));
        final String group = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"),
                                                                 "synchronized public void send_message_onclick("));
        assertTrue(group.contains("if(outcome==HelperMessageEdit.SaveOutcome.SAVED){ChatReplyPreviewController"
                                  + ".giveBackDraft(ml_new_group_message);}"));
        assertFalse(group.contains("ChatReplyPreviewController.clear();HelperGeneric.clear_chat_input_field("
                                   + "ml_new_group_message);"));
    }
}
