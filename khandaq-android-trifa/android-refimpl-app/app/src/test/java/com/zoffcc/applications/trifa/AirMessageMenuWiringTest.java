package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message held down (AirMessagePopup), in the sources: the long press
 * opens it with the message selected, its items do what the selection bar's do (Reply builds the quote the same way),
 * Message Info and the group's Export are gone from what people see, the pinned plate stands over the log, and the
 * words are there in the four languages.
 */
public class AirMessageMenuWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static final String[] NEW_STRINGS = {
            "air_msg_menu_title", "air_msg_copy_text", "air_msg_translate", "air_msg_forward", "air_msg_select",
            "air_msg_pinned_title", "air_msg_pinned_not_loaded", "air_msg_read_today", "air_msg_read_yesterday",
            "air_msg_read_on", "air_msg_delivered_today", "air_msg_delivered_yesterday", "air_msg_delivered_on",
            "air_forward_title", "air_forward_search", "air_forward_none", "air_forward_done"};

    @Test
    public void a_long_press_selects_the_message_then_opens_its_menu_and_select_starts_the_bar()
    {
        final String direct = bare(read(JAVA + "MessageListActivity.java"));
        final String press = bare(body(read(JAVA + "MessageListActivity.java"),
                                       "static long_click_message_return onLongClick_message_helper("));
        assertInOrder(press, "is_selected=selected_messages.contains(message_.id);", "if(selected_messages.isEmpty())",
                      "add_to_selection(v,message_);", "if(!AirMessagePopup.openDirect(context,v,message_))",
                      "start_selection(context);");
        // The bar no longer starts on the press itself, only through start_selection.
        assertFalse(press.contains("startSupportActionMode"));
        assertTrue(direct.contains("staticvoidstart_selection(finalContextcontext){amode=message_list_activity"
                                   + ".startSupportActionMode(newToolbarActionMode(context));"));

        final String groupPress = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                            "static GroupMessageListActivity.long_click_message_return "
                                            + "onLongClick_message_helper("));
        assertInOrder(groupPress, "is_selected=selected_group_messages.contains(message_.id);",
                      "if(selected_group_messages.isEmpty())", "add_to_selection(v,message_);",
                      "if(!AirMessagePopup.openGroup(context,v,message_))", "start_selection(context);");
        assertFalse(groupPress.contains("startSupportActionMode"));

        // A tap asks the selection, not the row's stale flag: the menu lets its message go without the row knowing.
        assertTrue(bare(body(read(JAVA + "MessageListActivity.java"), "static boolean onClick_message_helper("))
                           .startsWith("{is_selected=selected_messages.contains(message_.id);"));
        assertTrue(bare(body(read(JAVA + "GroupMessageListActivity.java"), "static boolean onClick_message_helper("))
                           .startsWith("{is_selected=selected_group_messages.contains(message_.id);"));

        // Select keeps the message and starts the bar; leaving the menu any other way lets the message go.
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("caseSELECT:default:if(held.group){GroupMessageListActivity.start_selection(activity);}"
                                  + "else{MessageListActivity.start_selection(activity);}break;"));
        assertTrue(popup.contains("if(!handled){ToolbarActionMode.clear_selection();}"));
        // The menu goes with its screen.
        assertTrue(bare(body(read(JAVA + "MessageListActivity.java"), "protected void onPause()"))
                           .contains("AirMessagePopup.dismissShown();"));
        assertTrue(bare(body(read(JAVA + "GroupMessageListActivity.java"), "protected void onPause()"))
                           .contains("AirMessagePopup.dismissShown();"));
    }

    @Test
    public void reply_edit_and_delete_of_the_menu_are_the_selection_bars_own()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("caseREPLY:ToolbarActionMode.perform(activity,R.id.action_reply,end,end);break;"));
        assertTrue(popup.contains("caseEDIT:ToolbarActionMode.perform(activity,R.id.action_edit,end,end);break;"));
        assertTrue(popup.contains("caseDELETE:ToolbarActionMode.perform(activity,R.id.action_delete,end,end);break;"));

        final String mode = read(JAVA + "ToolbarActionMode.java");
        // The bar's items go through the same switch.
        assertTrue(bare(body(mode, "public boolean onActionItemClicked(")).endsWith(
                "returnact(item.getItemId(),mode::finish,NOTHING);}"));
        assertTrue(bare(body(mode, "static boolean perform(")).equals(
                "{returnnewToolbarActionMode(context).act(itemId,end,cancelled);}"));
        // Reply builds its quote as before: HelperReply, then ChatReplyPreviewController and quoteForDisplay.
        final String act = bare(body(mode, "private boolean act("));
        assertInOrder(act, "caseR.id.action_reply:", "replyToSelectedDirectMessage(context);",
                      "replyToSelectedGroupMessage(context);", "end.run();break;");
        assertFalse(act.contains("mode."));
        // Delete asks for me or for everyone, as before; let go, the bar stays and the menu lets the message go.
        final String scope = bare(body(mode, "private void showDeleteScopeFor1on1("));
        assertTrue(scope.contains(".setNegativeButton(android.R.string.cancel,(d,which)->cancelled.run())"
                                  + ".setOnCancelListener(d->cancelled.run()).show();"));
        assertTrue(scope.contains("delete_selected_messages(context,true,false,\"deletingMessages...\",which==0);"
                                  + "end.run();"));
    }

    @Test
    public void message_info_is_for_debugging_and_a_group_offers_no_export()
    {
        final String mode = read(JAVA + "ToolbarActionMode.java");
        assertTrue(bare(mode).contains("staticfinalbooleanMESSAGE_INFO=org.khandaq.messenger.BuildConfig.DEBUG"
                                       + "&&MainActivity.INSANE_TRACE_LOGGING;"));
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java",
                                              "ConferenceMessageListActivity.java"})
        {
            final String code = bare(read(JAVA + chat));
            assertFalse(chat, code.contains("amode_info_menu_item.setVisible(true);"));
            assertEquals(chat, 3, count(code, "amode_info_menu_item.setVisible(ToolbarActionMode.MESSAGE_INFO);"));
        }
        // The group's Export did nothing ("TODO: write me"): it is not offered, and the case is gone.
        final String group = bare(read(JAVA + "GroupMessageListActivity.java"));
        assertFalse(group.contains("amode_save_menu_item.setVisible(true);"));
        assertEquals(3, count(group, "amode_save_menu_item.setVisible(false);"));
        assertFalse(mode.contains("TODO: write me"));
        assertTrue(bare(body(mode, "private boolean act(")).contains(
                "caseR.id.action_save:action_active=true;if((selected_group_messages.isEmpty())"
                + "&&(MainActivity.group_message_list_activity==null)){save_selected_messages(context);}end.run();"));
    }

    @Test
    public void forward_reads_the_texts_then_lets_the_person_choose_the_chat()
    {
        final String act = bare(body(read(JAVA + "ToolbarActionMode.java"), "private boolean act("));
        assertInOrder(act, "caseR.id.action_forward:",
                      "forwarded=FavoritesChatHelper.forwardText(context,selected_messages_text_only,true);",
                      "forwarded=FavoritesChatHelper.forwardText(context,selected_group_messages_text_only,false);",
                      "end.run();AirForwardPicker.open(context,forwarded);break;");
        // Offered in Saved Messages too (it goes to any chat), never in a conference.
        assertTrue(bare(body(read(JAVA + "ToolbarActionMode.java"), "public boolean onPrepareActionMode(")).contains(
                "forwardVisItem.setVisible(selected_conference_messages.isEmpty()"
                + "&&MainActivity.conference_message_list_activity==null);"));
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("finalStringtext=FavoritesChatHelper.forwardText(activity,"
                                  + "Collections.singletonList(held.id),!held.group);end.run();"
                                  + "AirForwardPicker.open(activity,text);"));

        // The chosen chat gets it as this device's own message, with one sound for the whole forward.
        final String deliver = bare(body(read(JAVA + "AirForwardPicker.java"), "private static void deliver("));
        assertTrue(deliver.contains("FavoritesChatHelper.forwardTextToFavorites(context,forwarded);"));
        assertTrue(deliver.contains("MessageListActivity.send_caption_text(publicKey,forwarded,forwarded);"));
        assertTrue(deliver.contains("MediaSendPreviewHelper.sendGroupCaption(app,groupId,forwarded)"));
        assertTrue(deliver.contains("if(sent){KhandaqSounds.messageSent();}"));
        assertEquals(1, count(deliver, "KhandaqSounds.messageSent();"));
        // The forward to Saved Messages plays no sound of its own.
        assertFalse(body(read(JAVA + "FavoritesChatHelper.java"), "static void forwardTextToFavorites(")
                            .contains("KhandaqSounds"));
        assertTrue(read(RES + "menu/toolbar_message_activity.xml").contains("android:title=\"@string/air_msg_forward\""));
    }

    @Test
    public void the_menu_looks_and_moves_as_the_design_says()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("ground.setCornerRadius(res.getDimension(R.dimen.kq_radius_sheet));"));
        assertTrue(popup.contains("card.setElevation(res.getDimension(R.dimen.air_message_menu_elevation));"));
        assertTrue(popup.contains("finalbooleandanger=item==AirMessageMenu.Item.DELETE;"));
        assertTrue(popup.contains("danger?R.color.kq_danger:R.color.kq_ink"));
        assertTrue(popup.contains("motion=AirMessageMenu.motion(AirUi.reducedMotion(),res.getInteger("
                                  + "R.integer.kq_dur_state),res.getInteger(R.integer.kq_dur_tap),res.getInteger("
                                  + "R.integer.kq_dur_reduced_max));"));
        assertTrue(popup.contains("AnimationUtils.loadInterpolator(activity,R.interpolator.kq_ease_out);"));
        assertTrue(popup.contains("column.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(motion.inMs)"));
        assertTrue(popup.contains("root.animate().alpha(0f).setDuration(motion.outMs).withEndAction(this::dismissNow)"));
        // The reactions on top are the pill of the selection bar.
        assertTrue(popup.contains("AirReactionBar.pill(activity,HelperMessageReaction.ownEmojiOf(held.group,held.reactedId()),"
                                  + "this::react);"));
        // The haptic of a long press is the system's: the press is consumed, so View.performLongClick plays it.
        assertTrue(bare(body(read(JAVA + "MessageListActivity.java"),
                             "static long_click_message_return onLongClick_message_helper("))
                           .contains("ret.ret_value=true;returnret;"));
        // An icon for each item, the four new ones drawn as the others.
        for (final String icon : new String[]{"translate", "select", "pin", "report"})
        {
            assertTrue(icon, popup.contains("R.drawable.ic_msg_action_" + icon + ";"));
            final String drawable = read(RES + "drawable/ic_msg_action_" + icon + ".xml");
            assertTrue(icon, drawable.contains("Generated from Material Symbols Outlined"));
            assertTrue(icon, drawable.contains("android:tint=\"?attr/colorControlNormal\""));
        }
    }

    @Test
    public void the_pinned_plate_stands_over_the_log_of_both_chats_and_follows_its_changes()
    {
        for (final String layout : new String[]{"message_list_layout.xml", "group_message_list_layout.xml"})
        {
            final String xml = read(RES + "layout/" + layout);
            assertInOrder(xml, "android:id=\"@+id/air_pinned_bar\"", "layout=\"@layout/air_pinned_message_bar\"",
                          "android:id=\"@+id/msg_rv_list\"", "android:layout_below=\"@id/air_pinned_bar\"",
                          "android:layout_alignWithParentIfMissing=\"true\"");
        }
        final String plate = read(RES + "layout/air_pinned_message_bar.xml");
        assertTrue(plate.contains("@string/air_msg_pinned_title"));
        assertTrue(plate.contains("android:contentDescription=\"@string/air_chat_unpin\""));

        final String direct = bare(read(JAVA + "MessageListFragment.java"));
        assertTrue(direct.contains("adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(pinned_refresh));"));
        assertTrue(direct.contains("AirPinnedMessageBar.bind(getView(),listingsView,"
                                   + "MessagePins.directKey(query_friend_pubkey()),"));
        assertTrue(direct.contains("AirPinnedMessageBar.soon(pinned_refresh);"));
        assertTrue(direct.contains("AirPinnedMessageBar.forget(pinned_refresh);"));
        final String group = bare(read(JAVA + "GroupMessageListFragment.java"));
        assertTrue(group.contains("adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(pinned_refresh));"));
        assertTrue(group.contains("AirPinnedMessageBar.bind(getView(),listingsView,"
                                  + "MessagePins.groupKey(current_group_id),"));
        assertTrue(group.contains("AirPinnedMessageBar.soon(pinned_refresh);"));
        assertTrue(group.contains("AirPinnedMessageBar.forget(pinned_refresh);"));

        // The menu pins under the same keys, and the plate follows at once.
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("held.chatKey=MessagePins.directKey(m.tox_friendpubkey);"));
        assertTrue(popup.contains("held.chatKey=MessagePins.groupKey(m.group_identifier);"));
        assertTrue(popup.contains("casePIN:MessagePins.pin(MessagePins.prefs(activity),held.chatKey,held.id);end.run();"
                                  + "AirPinnedMessageBar.refreshShown();break;"));
    }

    @Test
    public void translate_is_offered_only_when_the_phone_can_and_android_lets_the_app_see_it()
    {
        final String manifest = bare(read("src/main/AndroidManifest.xml"));
        assertTrue(manifest.contains("<queries><intent><actionandroid:name=\"android.intent.action.TRANSLATE\"/>"
                                     + "</intent><intent><actionandroid:name=\"android.intent.action.PROCESS_TEXT\"/>"
                                     + "<dataandroid:mimeType=\"text/plain\"/></intent></queries>"));
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("facts.canTranslate=facts.hasText&&translateIntent(context,held.text)!=null;"));
        assertTrue(popup.contains("returnIntent.createChooser(process,context.getString(R.string.air_msg_translate));"));
    }

    @Test
    public void the_new_words_are_there_in_the_four_languages_without_long_dashes()
    {
        final Pattern dash = Pattern.compile("[\\u2012\\u2013\\u2014\\u2015]");
        for (final String locale : LOCALES)
        {
            final String xml = read(RES + locale + "/strings_air.xml");
            for (final String name : NEW_STRINGS)
            {
                final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]+)</string>").matcher(xml);
                assertTrue(locale + " " + name, found.find());
                assertFalse(locale + " " + name, found.group(1).trim().isEmpty());
                assertFalse(locale + " " + name + " has a long dash", dash.matcher(found.group(1)).find());
            }
        }
        final String ru = read(RES + "values-ru/strings_air.xml");
        assertTrue(ru.contains("<string name=\"air_msg_pinned_title\">Закреплённое сообщение</string>"));
        assertTrue(ru.contains("<string name=\"air_msg_read_today\">сегодня в %1$s</string>"));
        assertTrue(ru.contains("<string name=\"air_msg_delivered_today\">доставлено в %1$s</string>"));
        assertTrue(ru.contains("<string name=\"air_msg_copy_text\">Копировать текст</string>"));
    }

    private static int count(final String text, final String part)
    {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            count++;
        }
        return count;
    }
}
