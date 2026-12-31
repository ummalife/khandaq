package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
            "air_msg_menu_title", "air_msg_copy_text", "air_msg_copy_link", "air_msg_translate", "air_msg_forward",
            "air_msg_select",
            "air_msg_pinned_title", "air_msg_pinned_count_format", "air_msg_pinned_not_loaded", "air_msg_read_today",
            "air_msg_read_yesterday", "air_msg_read_on", "air_msg_delivered_today", "air_msg_delivered_yesterday",
            "air_msg_delivered_on",
            "air_forward_title", "air_forward_search", "air_forward_none",
            // KHANDAQ (inbox #122): the picker of several chats (DESIGN-forward-multi.md section 9).
            "air_forward_comment_hint", "air_forward_send_format", "air_forward_send_spoken", "air_forward_full",
            "air_forward_done_many", "air_forward_not_sent", "air_forward_deleted", "air_forward_read_only",
            "air_forward_files_away",
            // KHANDAQ (MSG-06): Copy Photo, iOS's and the desktop's words.
            "air_msg_copy_photo",
            // KHANDAQ (X-1): "read", never "seen", in the line under the menu.
            "air_msg_read",
            // KHANDAQ (docs/MESSAGE-MENU.md version 2): Save to Saved Messages and its toast.
            "air_msg_save_to_saved", "air_msg_saved_to_saved"};

    @Test
    public void a_long_press_selects_the_message_then_opens_its_menu_and_select_starts_the_bar()
    {
        final String direct = bare(read(JAVA + "MessageListActivity.java"));
        final String press = bare(body(read(JAVA + "MessageListActivity.java"),
                                       "static long_click_message_return onLongClick_message_helper("));
        assertInOrder(press, "is_selected=selected_messages.contains(message_.id);", "if(selected_messages.isEmpty())",
                      "add_to_selection(message_);", "if(!AirMessagePopup.openDirect(context,v,message_))",
                      "start_selection(context);");
        // The bar no longer starts on the press itself, only through start_selection.
        assertFalse(press.contains("startSupportActionMode"));
        assertTrue(direct.contains("staticvoidstart_selection(finalContextcontext){amode=message_list_activity"
                                   + ".startSupportActionMode(newToolbarActionMode(context));"));

        final String groupPress = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                            "static GroupMessageListActivity.long_click_message_return "
                                            + "onLongClick_message_helper("));
        assertInOrder(groupPress, "is_selected=selected_group_messages.contains(message_.id);",
                      "if(selected_group_messages.isEmpty())", "add_to_selection(message_);",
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

    /**
     * KHANDAQ (QA 20.12.2026): a message held down with the keyboard up: the keyboard goes first, then the menu comes
     * in by its message once the keyboard is gone and the log stands in the room it left (AirMenuAfterKeyboard, whose
     * test shows the wait). On Android 11 the keyboard stayed and the menu was squeezed into the room above it; on
     * Android 16 (w36) the menu came in at the first layout without the keyboard, by its message where the keyboard had
     * left it. The menu waits unseen (a tap closes it), 600 ms at most, and a menu that goes meanwhile takes its wait
     * with it.
     */
    @Test
    public void with_the_keyboard_up_the_keyboard_goes_before_the_menu_comes_in()
    {
        final String source = read(JAVA + "AirMessagePopup.java");
        // The wait is made with the keyboard up, which is asked to go before the menu's window takes the focus.
        assertInOrder(bare(body(source, "private void show()")),
                      "if(keyboardUp(decor)){keyboardWait=waitForKeyboard();hideKeyboard();}",
                      "window.showAtLocation(decor,", "light();",
                      "if(keyboardWait!=null){keyboardWait.start(KEYBOARD_WAIT_MS);}"
                      + "else{root.post(this::placeAndEnter);}");
        assertEquals("{finalWindowInsetsCompatinsets=ViewCompat.getRootWindowInsets(decor);"
                     + "return(insets!=null)&&insets.isVisible(WindowInsetsCompat.Type.ime());}",
                     bare(body(source, "private static boolean keyboardUp(final View decor)")));
        assertTrue(bare(body(source, "private void hideKeyboard()")).contains(
                "input.hideSoftInputFromWindow(decor.getWindowToken(),0);"));
        assertTrue(source.contains("private static final long KEYBOARD_WAIT_MS = 600L;"));
        // The keyboard as the insets say, before Android 11 as the room of the window; the log and the row held down.
        assertEquals("{returnnewAirMenuAfterKeyboard(decor,list,this::heldRowNow,AirMenuAfterKeyboard.keyboard("
                     + "Build.VERSION.SDK_INT,()->keyboardUp(decor),()->AirMenuAfterKeyboard.roomBottom(decor)),"
                     + "this::placeWithoutKeyboard);}",
                     bare(body(source, "private AirMenuAfterKeyboard waitForKeyboard()")));
        assertEquals("{if(keyboardWait==null){return;}endKeyboardWait();placeAndEnter();}",
                     bare(body(source, "private void placeWithoutKeyboard()")));
        // Placed as it opens and after a turn alike: by the message as the log shows it then (AirMenuRoomTest).
        assertTrue(bare(body(source, "private View messageNow()")).startsWith("{finalViewnow=heldRowNow();"));
        assertInOrder(bare(body(source, "private void endKeyboardWait()")), "keyboardWait=null;", "wait.cancel();");
        // Unseen while it waits: a tap reaches the scrim, which closes the menu; however it goes, the wait goes too.
        assertInOrder(bare(source), "root.setAlpha(0f);", "column.setVisibility(View.INVISIBLE);");
        assertTrue(bare(body(source, "private void onDismissed()")).startsWith("{endKeyboardWait();"));
        assertTrue(bare(body(source, "private void placeAndEnter()")).startsWith(
                "{if(closing||!window.isShowing()){return;}"));
        // The row of the message as the log shows it now: one that changed meanwhile binds its rows anew.
        assertEquals("{return((lit==null)||(list==null))?null:lit.rowOf(list,held.id);}",
                     bare(body(source, "private View heldRowNow()")));
        assertEquals("{finalintat=MediaAlbumUi.positionOf(list,id);finalRecyclerView.ViewHolderholder=(at<0)?null"
                     + ":view.findViewHolderForAdapterPosition(at);return(holder==null)?null:holder.itemView;}",
                     bare(body(read(JAVA + "AirMenuHighlightUi.java"), "View rowOf(final RecyclerView view")));
    }

    @Test
    public void reply_edit_and_delete_of_the_menu_are_the_selection_bars_own()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("caseREPLY:ToolbarActionMode.perform(activity,R.id.action_reply,end,end);break;"));
        // KHANDAQ (task 24): Edit of a picture's caption of ours first (CaptionEditTest), then the bar's Edit.
        assertTrue(popup.contains("ToolbarActionMode.perform(activity,R.id.action_edit,end,end);break;caseDELETE:"));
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
        assertTrue(scope.contains("delete_selected_messages(context,true,false,\"deletingMessages...\","
                                  + "answer==R.string.delete_for_everyone);end.run();},cancelled);"));
        final String ask = bare(body(mode, "private void askDelete("));
        assertTrue(ask.contains("sheet.cancel(cancelled);sheet.dialog.setOnCancelListener(d->cancelled.run());"));
    }

    /**
     * KHANDAQ (MSG-06, 10.12.2026): a photo of its own without words, whose bytes are here, offers Copy Photo in a chat
     * with a person and in a group; the item copies the photo through AirPhotoCopy (AirPhotoCopyTest) and ends the
     * selection as Copy Text does.
     */
    @Test
    public void copy_photo_is_offered_for_a_photo_without_words_and_copies_through_air_photo_copy()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        final String direct = bare(body(read(JAVA + "AirMessagePopup.java"), "static boolean openDirect("));
        assertInOrder(direct, "held.facts=facts(context,", "held.photo=(isFile&&!callRow&&(held.album==null)"
                                                          + "&&!held.facts.hasText)?AirPhotoCopy.of(context,m):null;",
                      "held.facts.photoHere=held.photo!=null;", "returnopen(activity,held);");
        final String group = bare(body(read(JAVA + "AirMessagePopup.java"), "static boolean openGroup("));
        assertInOrder(group, "held.facts=facts(context,", "held.photo=(isFile&&(held.album==null)&&!held.facts.hasText)"
                                                         + "?AirPhotoCopy.of(context,m):null;",
                      "held.facts.photoHere=held.photo!=null;", "returnopen(activity,held);");
        assertTrue(popup.contains("caseCOPY_PHOTO:AirPhotoCopy.copy(activity,held.photo);end.run();break;"));
        assertTrue(popup.contains("caseCOPY_PHOTO:returnR.string.air_msg_copy_photo;"));
        assertTrue(popup.contains("caseCOPY_CAPTION:caseCOPY_PHOTO:returnR.drawable.ic_msg_action_copy;"));
    }

    /**
     * KHANDAQ (X-1, X-9, 10.12.2026): the line under the menu says sent and read in their words, the time of a file's
     * delivery (its end of transfer, kept by HelperMessage), the time on the system's clock in the language's pattern
     * and the day in words (MessageClock), in the language's digits; Cancel sending stops the album's items of ours.
     */
    @Test
    public void the_line_under_the_menu_and_cancel_sending_are_wired()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("words.readNoTime=activity.getString(R.string.air_msg_read);"));
        assertFalse(popup.contains("R.string.air_delivery_seen"));
        assertTrue(popup.contains("words.sent=activity.getString(R.string.air_delivery_sent);"));
        // KHANDAQ (inbox #185): a moment has its words and its patterns in one place, for the line of a read and for a
        // version in the history of an edit (AirEditHistory).
        assertTrue(popup.contains("words.timePattern=MessageClock.timePattern(context,locale);"
                                  + "words.dayPattern=MessageClock.dayPattern(locale,false);"
                                  + "words.dayYearPattern=MessageClock.dayPattern(locale,true);returnwords;}"));
        assertInOrder(popup, "privateStringfooterText(){finaljava.util.Localelocale=AirUi.locale(activity);",
                      "=momentWords(activity,locale);",
                      "returnAirUi.localDigits(activity,AirMessageMenu.footerText(held.footer,",
                      "staticAirMessageMenu.WordsmomentWords(");
        assertTrue(popup.contains("HelperMessageSeen.seenAt(m),deliveredAt(m,isText,isFile));"));
        assertTrue(popup.contains("finalbooleankept=(m.direction==1)&&(m.rcvd_timestamp>0L)&&((isText&&m.read)||isFile);"));
        assertTrue(popup.contains("caseCANCEL_SENDING:MediaAlbumActions.cancelSending(activity,held.album);end.run();"
                                  + "break;"));
        assertTrue(popup.contains("caseCANCEL_SENDING:returnR.string.air_tray_cancel;"));
        final String clock = bare(read(JAVA + "MessageClock.java"));
        assertTrue(clock.contains("returnDateFormat.getBestDateTimePattern(locale,skeleton(twentyFourHours(context)));"));
        assertTrue(clock.contains("returnDateFormat.is24HourFormat(context);"));
        assertTrue(clock.contains("staticfinalStringSKELETON_24=\"Hm\";staticfinalStringSKELETON_12=\"hm\";"));
        // A file of ours is delivered when its transfer ended: that moment is kept once, as its receipt.
        final String message = bare(read(JAVA + "HelperMessage.java"));
        assertTrue(message.contains("set_message_filedb_from_id(m.id,filedb_id);if((m.direction==1)&&(filedb_id!=-1)"
                                    + "&&(m.rcvd_timestamp<=0L)){orma.updateMessage().idEq(m.id).rcvd_timestamp("
                                    + "System.currentTimeMillis()).execute();}"));
        final String album = bare(read(JAVA + "MediaAlbumActions.java"));
        assertInOrder(album, "facts.albumGoing|=cell.goingOurs();", "staticvoidcancelSending(",
                      "if(!cell.goingOurs()){continue;}", "cell.cancel(context);");
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the menu of a group's message ends with the line of its
     * reactions, after the items and over the line of the time left, as the chips show them (an album's of all its
     * rows, never a hidden member's); a tap opens Who reacted and lets the message go as an item does. A chat with a
     * person has none.
     */
    @Test
    public void the_line_of_reactions_ends_the_menu_of_a_groups_message_and_opens_who_reacted()
    {
        final String popup = read(JAVA + "AirMessagePopup.java");
        assertTrue(bare(body(popup, "static boolean openGroup(")).contains(
                "held.groupId=m.group_identifier;held.privateMessage=m.private_message!=0;"
                + "held.whoReacted=(held.album!=null)?MediaAlbumUi.reactionsOf(held.album)"
                + ":GroupHiddenMembers.shownReactions(m);returnopen(activity,held);"));
        assertFalse(bare(body(popup, "static boolean openDirect(")).contains("whoReacted"));
        assertInOrder(bare(body(popup, "private ScrollView card()")), "rows.addView(itemRow(item),",
                      "finalAirReactionWho.Lineline=AirReactionWho.menuLine(held.group,held.privateMessage,"
                      + "held.whoReacted);if(line!=null){rows.addView(hairline(),hairlineParams());"
                      + "rows.addView(AirReactionWho.menuRow(activity,line,held.groupId,this::whoReacted),",
                      "finalStringfooter=footerText();", "autoDeleteRow(");
        assertTrue(bare(body(popup, "private void whoReacted(final View from)")).contains(
                "if(closing){return;}handled=true;AirReactionWho.show(from,held.groupId,held.whoReacted);"
                + "ToolbarActionMode.clear_selection();close();"));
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

    /**
     * KHANDAQ (inbox #122, DESIGN-forward-multi.md section 3): Forward takes every message chosen, files, voice notes
     * and albums too (G1), each as a message of its own (G2), to the chats chosen in the picker; a share from another
     * app chooses there too (G7). Before, the Select bar took the texts only, joined into one, and a share had a list
     * of its own, with the groups left in it. KHANDAQ (inbox #168, section 9): the selection stays while the picker is
     * open and ends after Send, so the bar hands its end to the picker instead of running it first.
     */
    @Test
    public void forward_takes_every_message_chosen_then_lets_the_person_choose_the_chats()
    {
        final String act = bare(body(read(JAVA + "ToolbarActionMode.java"), "private boolean act("));
        assertInOrder(act, "caseR.id.action_forward:",
                      "forwarded=AirForwardSend.sourceOf(context,false,selected_messages);",
                      "forwarded=AirForwardSend.sourceOf(context,true,selected_group_messages);",
                      "AirForwardPicker.forward(context,forwarded,end);break;");
        assertFalse(act.contains("end.run();AirForwardPicker.forward(context,forwarded"));
        assertFalse(act.contains("selected_messages_text_only,true"));
        // Offered in Saved Messages too (it goes to any chat), never in a conference.
        assertTrue(bare(body(read(JAVA + "ToolbarActionMode.java"), "public boolean onPrepareActionMode(")).contains(
                "forwardVisItem.setVisible(selected_conference_messages.isEmpty()"
                + "&&MainActivity.conference_message_list_activity==null);"));
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("finalAirForwardSend.Sourcesource=AirForwardSend.sourceOf(activity,held.group,"
                                  + "Collections.singletonList(held.id));end.run();"
                                  + "AirForwardPicker.forward(activity,source);"));
        assertFalse(popup.contains("forwardToSaved"));
        // A file of its own whose bytes are here offers Forward in its menu.
        assertTrue(popup.contains("held.facts.fileHere=isFile&&!callRow&&(held.album==null)"
                                  + "&&MediaAlbumUi.Cell.hereDirect(m);"));
        assertTrue(popup.contains("held.facts.fileHere=isFile&&(held.album==null)"
                                  + "&&MediaAlbumUi.Cell.hereGroup(m);"));

        // One sound for the whole forward, once something went.
        final String told = bare(body(read(JAVA + "AirForwardPicker.java"), "static String told("));
        assertTrue(told.contains("if(result.sound){KhandaqSounds.messageSent();}"));
        // A share from another app chooses in the same picker, not in a list of its own.
        final String share = bare(read(JAVA + "ShareActivity.java"));
        assertTrue(share.contains("AirForwardPicker.pick(this,getString(R.string.share_choose_target),null,"));
        assertFalse(share.contains("FriendSelectSingleActivity"));
        assertTrue(read(RES + "menu/toolbar_message_activity.xml").contains("android:title=\"@string/air_msg_forward\""));
    }

    @Test
    public void the_menu_looks_and_moves_as_the_design_says()
    {
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("ground.setCornerRadius(res.getDimension(R.dimen.kq_radius_sheet_phone));"));
        // KHANDAQ (redesign v2, C03 menu): the kit's rows, 14 by 10, the icon in the action colour 12 before the
        // words, a hairline between each two and none round the box.
        final String card = bare(body(read(JAVA + "AirMessagePopup.java"), "private ScrollView card()"));
        assertFalse(card.contains(".setPadding("));
        assertTrue(card.contains("if(!first){rows.addView(hairline(),hairlineParams());}first=false;"
                                 + "rows.addView(itemRow(item),"));
        // KHANDAQ (21.12.2026): the box is the one that scrolls its rows (AirMenuRoomTest), its ground stays.
        assertTrue(card.contains("card.setBackground(ground);"));
        assertTrue(card.contains("card.setClipToOutline(true);"));
        assertTrue(card.contains("card.addView(rows,"));
        final String row = bare(body(read(JAVA + "AirMessagePopup.java"), "private View itemRow("));
        assertTrue(row.contains("finalintside=res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);"));
        assertTrue(row.contains("finalintvertical=res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);"));
        assertTrue(row.contains("finalinttint=danger?R.color.kq_danger:R.color.kq_accent;"));
        // The kit's .row: 54 at least (menu-row), not the bare target of 48.
        assertTrue(row.contains("row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_menu_row));"));
        assertFalse(row.contains("kq_size_target_android"));
        assertEquals(54f, BubbleTokens.dimension("kq_size_menu_row"), 0f);
        assertTrue(row.contains("iconParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));"));
        assertTrue(bare(body(read(JAVA + "AirMessagePopup.java"), "private View hairline()"))
                           .contains("line.setBackgroundColor(AirUi.color(activity,R.color.kq_line));"));
        assertTrue(popup.contains("card.setElevation(res.getDimension(R.dimen.air_message_menu_elevation));"));
        assertTrue(popup.contains("finalbooleandanger=item==AirMessageMenu.Item.DELETE;"));
        assertTrue(popup.contains("danger?R.color.kq_danger:R.color.kq_ink"));
        assertTrue(popup.contains("motion=AirMessageMenu.motion(AirUi.reducedMotion(),res.getInteger("
                                  + "R.integer.kq_dur_state),res.getInteger(R.integer.kq_dur_tap),res.getInteger("
                                  + "R.integer.kq_dur_reduced_max));"));
        assertTrue(popup.contains("AnimationUtils.loadInterpolator(activity,R.interpolator.kq_ease_out);"));
        assertTrue(popup.contains("column.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(motion.inMs)"));
        assertTrue(popup.contains("root.animate().alpha(0f).setDuration(motion.outMs).withEndAction(this::dismissNow)"));
        // The reactions on top are AirReactionBar's pill, with the button of the full list (MSG-07).
        assertTrue(popup.contains("AirReactionBar.pill(activity,HelperMessageReaction.ownEmojiOf(held.group,held.reactedId()),"
                                  + "this::react,this::openFullList);"));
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

    /**
     * KHANDAQ (19.12.2026, the RTL audit; iOS ChatMessageMenuTests.testReplyAndForwardMirrorRightToLeft): Reply and
     * Forward of the menu and of the selection bar mirror right to left, as the kit's reply and forward do; the other
     * glyphs of the menu stand as they are. Both pointed as left to right in Arabic.
     */
    @Test
    public void reply_and_forward_mirror_right_to_left()
    {
        for (final String icon : new String[]{"reply", "forward"})
        {
            assertTrue(icon, read(RES + "drawable/ic_msg_action_" + icon + ".xml").contains("android:autoMirrored=\"true\""));
        }
        for (final String icon : new String[]{"copy", "delete", "edit", "pin", "save", "select", "translate", "link"})
        {
            assertFalse(icon, read(RES + "drawable/ic_msg_action_" + icon + ".xml").contains("autoMirrored"));
        }
        for (final String icon : new String[]{"reply", "forward"})
        {
            assertTrue(icon, read(RES + "drawable/kq_ic_" + icon + ".xml").contains("android:autoMirrored=\"true\""));
        }
    }

    @Test
    public void the_pinned_plate_stands_over_the_log_of_both_chats_and_follows_its_changes()
    {
        assertInOrder(read(RES + "layout/message_list_layout.xml"), "android:id=\"@+id/air_pinned_bar\"",
                      "layout=\"@layout/air_pinned_message_bar\"", "android:id=\"@+id/msg_rv_list\"",
                      "android:layout_below=\"@id/air_pinned_bar\"", "android:layout_alignWithParentIfMissing=\"true\"");
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): in a group the card of Khandaq Community stands between
        // the plate and the log; a card that is gone leaves the log right under the plate (RelativeLayout follows the
        // rule of a view that is gone to the view it stands below).
        assertInOrder(read(RES + "layout/group_message_list_layout.xml"), "android:id=\"@+id/air_pinned_bar\"",
                      "layout=\"@layout/air_pinned_message_bar\"", "android:id=\"@+id/air_community_card\"",
                      "layout=\"@layout/air_community_card\"", "android:layout_below=\"@id/air_pinned_bar\"",
                      "android:layout_alignWithParentIfMissing=\"true\"", "android:id=\"@+id/msg_rv_list\"",
                      "android:layout_below=\"@id/air_community_card\"", "android:layout_alignWithParentIfMissing=\"true\"");
        final String plate = read(RES + "layout/air_pinned_message_bar.xml");
        assertTrue(plate.contains("@string/air_msg_pinned_title"));
        assertTrue(plate.contains("android:contentDescription=\"@string/air_chat_unpin\""));
        // KHANDAQ (UX-1): no stripe at its side, and the words begin at the padding of the plate.
        assertFalse(plate.contains("<View"));
        assertFalse(plate.contains("android:layout_marginStart"));

        final String direct = bare(read(JAVA + "MessageListFragment.java"));
        assertTrue(direct.contains("adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(pinned_refresh));"));
        assertTrue(direct.contains("AirPinnedMessageBar.bind(getView(),listingsView,"
                                   + "MessagePins.directKey(query_friend_pubkey()),"));
        assertTrue(direct.contains("AirPinnedMessageBar.soon(pinned_refresh);"));
        assertTrue(direct.contains("AirPinnedMessageBar.forget(pinned_refresh);"));
        final String group = bare(read(JAVA + "GroupMessageListFragment.java"));
        assertTrue(group.contains("adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(pinned_refresh));"));
        // KHANDAQ (GRP-16, decision 7): of the place on screen: a topic's own; the group's over General, the group and
        // its feed.
        assertTrue(group.contains("AirPinnedMessageBar.bind(getView(),listingsView,"
                                  + "MessagePins.groupKey(current_place.chatId(current_group_id)),"));
        assertTrue(group.contains("AirPinnedMessageBar.soon(pinned_refresh);"));
        assertTrue(group.contains("AirPinnedMessageBar.forget(pinned_refresh);"));

        // The menu pins under the same keys, and the plate follows at once.
        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("held.chatKey=MessagePins.directKey(m.tox_friendpubkey);"));
        // KHANDAQ (GRP-16, decision 7): a group's under the place of the message: its topic's, or the group's.
        assertTrue(popup.contains("held.chatKey=MessagePins.groupKey(ForumTopicPlace.chatIdOfRow(m));"));
        assertTrue(popup.contains("casePIN:MessagePins.pin(MessagePins.prefs(activity),held.chatKey,held.id);end.run();"
                                  + "AirPinnedMessageBar.refreshShown();break;"));
        // KHANDAQ (inbox #110): Unpin takes only the pin of the message held down.
        assertTrue(popup.contains("caseUNPIN:MessagePins.unpin(MessagePins.prefs(activity),held.chatKey,held.id);"
                                  + "end.run();AirPinnedMessageBar.refreshShown();break;"));
        // The title of the plate counts the pins.
        assertTrue(plate.contains("android:id=\"@+id/air_pinned_title\""));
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
        // KHANDAQ (inbox #110): the words of the contract, the same on every client.
        final String[] counted = {"Pinned Message %1$d of %2$d", "Закреплённое сообщение %1$d из %2$d",
                                  "رسالة مثبتة %1$d من %2$d", "置顶消息 %1$d/%2$d"};
        for (int i = 0; i < LOCALES.length; i++)
        {
            assertTrue(LOCALES[i], read(RES + LOCALES[i] + "/strings_air.xml").contains(
                    "<string name=\"air_msg_pinned_count_format\">" + counted[i] + "</string>"));
        }
        assertTrue(ru.contains("<string name=\"air_msg_read_today\">сегодня в %1$s</string>"));
        assertTrue(ru.contains("<string name=\"air_msg_delivered_today\">доставлено в %1$s</string>"));
        assertTrue(ru.contains("<string name=\"air_msg_copy_text\">Копировать текст</string>"));
        // KHANDAQ (owner task 1, copy link): the words of iOS (chat_copy_link_action), beside Copy Text in its style.
        final String[] copyLink = {"Copy Link", "Копировать ссылку", "نسخ الرابط", "复制链接"};
        for (int i = 0; i < LOCALES.length; i++)
        {
            assertTrue(LOCALES[i], read(RES + LOCALES[i] + "/strings_air.xml").contains(
                    "<string name=\"air_msg_copy_link\">" + copyLink[i] + "</string>"));
        }
    }

    /**
     * KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md 2.2, version 2): Save to Saved Messages takes what Forward takes, keeps
     * it as Send keeps it in Saved Messages, off the main thread and without the picker, and is not offered in Saved
     * Messages.
     */
    @Test
    public void save_to_saved_messages_keeps_what_forward_would_off_the_main_thread()
    {
        final String popup = read(JAVA + "AirMessagePopup.java");
        assertInOrder(bare(body(popup, "static boolean openDirect(")),
                      "finalbooleansaved=FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);",
                      "held.facts=facts(context,", "held.facts.saved=saved;");
        assertFalse(bare(body(popup, "static boolean openGroup(")).contains("held.facts.saved"));
        final String code = bare(popup);
        assertTrue(code.contains("caseSAVE_TO_SAVED:returnR.drawable.kq_ic_bookmark;"));
        assertTrue(code.contains("caseSAVE_TO_SAVED:returnR.string.air_msg_save_to_saved;"));
        assertTrue(code.contains("caseSAVE_TO_SAVED:{finalAirForwardSend.Sourcesource=AirForwardSend.sourceOf(activity,"
                                 + "held.group,Collections.singletonList(held.id));end.run();"
                                 + "AirForwardSend.saveToSaved(activity,source);break;}"));

        final String send = read(JAVA + "AirForwardSend.java");
        final String save = bare(body(send, "static void saveToSaved("));
        assertInOrder(save, "if(source.filesAway){HelperGeneric.display_toast(context.getString("
                            + "R.string.air_forward_files_away),false,300);return;}",
                      "finalThreadread=newThread(()->{", "ready.add(readyOf(app,pick,source.group));",
                      "main.post(()->keepInSaved(app,ready));", "read.start();");
        final String keep = bare(body(send, "private static void keepInSaved("));
        assertInOrder(keep, "AirRepository.SAVED_ID,AirForwardTargets.Kind.SAVED,",
                      "AirForwardTargets.plan(Collections.singletonList(saved),facts,null);",
                      "each(plan,Collections.singletonMap(saved.id,saved),ready,", "newAppSink(app));",
                      "AirForwardTargets.result(outcomes,plan.deleted);",
                      "R.string.air_msg_saved_to_saved",
                      "HelperGeneric.display_toast(words,false,300,ToastGate.Keep.UNTIL_UNLOCK);");
        // No sound and no chat opened, as a Forward to one chat would.
        assertFalse(keep.contains("KhandaqSounds"));
        assertFalse(keep.contains("openChat"));
    }

    /** KHANDAQ (owner task 1, copy link): Copy link of a message's menu, in a chat with a person and in a group. */
    @Test
    public void copy_link_is_wired_in_a_chat_with_a_person_and_in_a_group() throws Exception
    {
        final String source = read(JAVA + "AirMessagePopup.java");
        // Both menus take the row held down and the words before they ask for the facts.
        for (final String open : new String[]{"static boolean openDirect(", "static boolean openGroup("})
        {
            assertInOrder(bare(body(source, open)), "held.row=row;", "held.text=", "held.facts=facts(context,");
        }
        // The facts: the link held down in the row, else the first of the words; Copy link only with one. A group's
        // service line has none, whatever a name in it looks like: the chat shows no link there (NAMES.md 6.1).
        final String facts = bare(body(source, "private static AirMessageMenu.Facts facts("));
        assertTrue(facts.contains("held.link=held.serviceLine?null:AirMessageLinks.linkToCopy(held.text,"
                                  + "pressedLink(held.row));"));
        assertInOrder(bare(body(source, "static boolean openGroup(")), "if(isText){",
                      "held.text=GroupMessageLayoutHelper.plainTextForMessage(context,m);",
                      "held.serviceLine=GroupMessageLayoutHelper.isServiceLine(m);}",
                      "held.facts=facts(context,");
        // A text of the app's own key; KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3): an event of a topic too.
        assertTrue(bare(body(read(JAVA + "GroupMessageLayoutHelper.java"),
                             "static boolean isServiceLine(final GroupMessage message)"))
                           .contains("(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message.tox_group_peer_pubkey)"
                                     + "||message.forum_topic_taken);"));
        assertTrue(facts.contains("facts.hasLink=held.link!=null;"));
        assertTrue(bare(body(read(JAVA + "AirMessageMenu.java"), "static List<Item> items(")).contains(
                "items.add(facts.album?Item.COPY_CAPTION:Item.COPY_TEXT);"
                + "if(facts.hasLink){items.add(Item.COPY_LINK);}"));

        // The row is the container of the text in both chats: a long press on the text is the container's, and the
        // container's opens the menu with itself.
        for (final String holder : new String[]{"MessageListHolder_text_incoming_not_read.java",
                                                "MessageListHolder_text_outgoing_read.java",
                                                "MessageListHolder_text_outgoing_not_read.java",
                                                "GroupMessageListHolder_text_incoming_not_read.java",
                                                "GroupMessageListHolder_text_outgoing_read.java"})
        {
            final String code = bare(read(JAVA + holder));
            assertTrue(holder, code.contains("textView=(EmojiTextViewLinks)itemView.findViewById(R.id.m_text);"));
            assertTrue(holder, code.contains("layout_message_container.setOnLongClickListener(onlongclick_listener);"));
            assertTrue(holder, code.contains("layout_message_container.performLongClick();"));
            assertTrue(holder, code.contains("onLongClick_message_helper(context,v,"));
        }
        assertTrue(bare(body(read(JAVA + "MessageListActivity.java"),
                             "static long_click_message_return onLongClick_message_helper(")).contains(
                "AirMessagePopup.openDirect(context,v,message_)"));
        assertTrue(bare(body(read(JAVA + "GroupMessageListActivity.java"),
                             "static GroupMessageListActivity.long_click_message_return onLongClick_message_helper("))
                           .contains("AirMessagePopup.openGroup(context,v,message_)"));
        final Element container = byId(RES + "layout/air_entry_text.xml", "@+id/layout_message_container");
        assertNotNull(container);
        assertTrue("the text is inside the container", holds(container, "@+id/m_text"));

        // A caption: its view is linked as a text is (ChatCaptionHelper.show_caption, docs/LINKS.md section 16), not
        // by the system's autoLink, a tap on a link asks first as a text's does, and with a link its long press is the
        // entry's too.
        for (final String file : new String[]{"message_list_ft_incoming", "message_list_ft_incoming_compact",
                                              "message_list_ft_outgoing", "message_list_ft_outgoing_compact",
                                              "message_group_list_ft_incoming",
                                              "message_group_list_ft_incoming_compact"})
        {
            final String layout = RES + "layout/" + file + ".xml";
            assertEquals(file, "", byId(layout, "@+id/ft_caption_text").getAttribute("android:autoLink"));
            assertTrue(file, holds(byId(layout, "@+id/layout_message_container"), "@+id/ft_caption_text"));
        }
        assertInOrder(bare(body(read(JAVA + "ChatCaptionHelper.java"),
                                "static void show_caption(final View itemView, final String original, "
                                + "@Nullable final GroupCaption group,")),
                      "tv.setCustomRegex(TOXURL_PATTERN);",
                      "tv.addAutoLinkMode(ChatLinkModes.words());",
                      "tv.setAutoLinkOnClickListener((mode,matched)->AirLinkQuestion.open(context,mode,matched));",
                      "tv.setAutoLinkText(caption);",
                      "finalViewcontainer=itemView.findViewById(R.id.layout_message_container);",
                      "if(container!=null&&tv.getMovementMethod()!=null){"
                      + "tv.setOnLongClickListener(v->container.performLongClick());}");
        // KHANDAQ (MSG-17): the caption of an album and the words of the line of a forwarded picture are shown there
        // too, in the caption of the row of their file, so what the shared vectors say of a caption
        // (AirMessageLinksTest) is said of them; the menu of an album takes its links from its caption.
        assertTrue(bare(body(read(JAVA + "MediaAlbumUi.java"),
                             "private static void drawAlbum(final Context context, final View itemView, "
                             + "final Album album)"))
                           .contains("finalStringcaption=drawCaption(context,itemView,album);"));
        assertTrue(bare(body(read(JAVA + "MediaAlbumUi.java"),
                             "static String drawCaption(final Context context, final View itemView, "
                             + "final Album album)"))
                           .contains("ChatCaptionHelper.show_caption(itemView,caption,album.groupCaption(),"
                                     + "album.captionEdited());"));
        assertTrue(bare(body(read(JAVA + "ForwardLineUi.java"),
                             "static void bindFile(final View itemRoot, final Object file, "
                             + "@Nullable final Object line, final AirBubbleFill fill)"))
                           .contains("ChatCaptionHelper.show_caption(itemRoot,shown.words.trim().isEmpty()?null:"
                                     + "shown.words.trim(),false);"));
        assertTrue(bare(source).contains(
                "held.text=(held.album!=null)?held.album.captionText(context):directCaption(m);"));
        assertTrue(bare(source).contains(
                "held.text=(held.album!=null)?held.album.captionText(context):groupCaption(m);"));

        // It copies the link, not the words, says so, and has its row: the words and the glyph.
        final String popup = bare(source);
        assertTrue(popup.contains("caseCOPY_LINK:copy(activity,held.link,R.string.link_copied);end.run();break;"));
        assertTrue(popup.contains("caseCOPY_TEXT:caseCOPY_CAPTION:copy(activity,held.text,"
                                  + "R.string.text_copied_to_clipboard);end.run();break;"));
        assertTrue(popup.contains("MainActivity.clipboard.setPrimaryClip(ClipData.newPlainText(\"\",text));"
                                  + "Toast.makeText(context,copied,Toast.LENGTH_SHORT).show();"));
        assertTrue(popup.contains("caseCOPY_LINK:returnR.drawable.ic_msg_action_link;"));
        assertTrue(popup.contains("caseCOPY_LINK:returnR.string.air_msg_copy_link;"));
        final String glyph = read(RES + "drawable/ic_msg_action_link.xml");
        assertTrue(glyph.contains("Generated from Material Symbols Outlined"));
        assertTrue(glyph.contains("android:tint=\"?attr/colorControlNormal\""));

        // The links are the bubble's: its rule, its patterns and the tox: one the holders give it.
        final String links = bare(read(JAVA + "AirMessageLinks.java"));
        assertTrue(links.contains("WebAddress.find(text)"));
        assertTrue(links.contains("EmojiTextViewLinks.regexOf(AutoLinkMode.MODE_EMAIL,null)"));
        assertTrue(links.contains("EmojiTextViewLinks.regexOf(AutoLinkMode.MODE_CUSTOM,TOXURL_PATTERN)"));
        final String view = bare(read("src/main/java/com/luseen/autolinklibrary/EmojiTextViewLinks.java"));
        assertTrue(view.contains("if(anAutoLinkMode==AutoLinkMode.MODE_URL)"));
        assertTrue(view.contains("for(finalint[]address:WebAddress.find(text))"));
        assertTrue(view.contains("Stringregex=Utils.getRegexByAutoLinkMode(anAutoLinkMode,customRegex);"));
        assertTrue(view.contains("returnUtils.getRegexByAutoLinkMode(mode,customRegex);"));

        // What the toast says, in the four languages of the menu (the menu's own words: the test above).
        for (final String locale : LOCALES)
        {
            final Matcher copied = Pattern.compile("<string name=\"link_copied\">([^<]+)</string>").matcher(
                    read(RES + locale + "/strings_links.xml"));
            assertTrue(locale, copied.find());
            assertFalse(locale, copied.group(1).trim().isEmpty());
        }
    }

    /** The element of the layout at {@code path} whose android:id is {@code id}; null when none. */
    private static Element byId(final String path, final String id) throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        final Document xml = factory.newDocumentBuilder().parse(
                new ByteArrayInputStream(read(path).getBytes(StandardCharsets.UTF_8)));
        final NodeList all = xml.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element element = (Element) all.item(i);
            if (id.equals(element.getAttribute("android:id")))
            {
                return element;
            }
        }
        return null;
    }

    /** Whether an element inside {@code container} has {@code id}. */
    private static boolean holds(final Element container, final String id)
    {
        final NodeList inside = container.getElementsByTagName("*");
        for (int i = 0; i < inside.getLength(); i++)
        {
            if (id.equals(((Element) inside.item(i)).getAttribute("android:id")))
            {
                return true;
            }
        }
        return false;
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
