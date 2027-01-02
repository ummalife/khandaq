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
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): where auto-delete hangs in the code of a chat with a person, read from the
 * sources: toxcore hands over 165 and 166 and the packet callback passes them on; the timer goes to a friend who comes
 * online; a message of theirs is refused or given its end where every message is stored; the end of ours goes before
 * each first send, part send, resend and offer; what ended goes at the start; the database has its table; Delete for
 * me and auto-delete take the files of a message by one function.
 */
public class AutoDeleteWiringTest
{
    private static final String JAVA = "com/zoffcc/applications/trifa/";

    private static String code(final String name)
    {
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            final File file = new File(root + JAVA + name);
            if (file.isFile())
            {
                try
                {
                    return bare(AntispamOnRequestTest.code(
                            new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)));
                }
                catch (final IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static void has(final String file, final String what)
    {
        assertTrue(file + " has " + what, code(file).contains(bare(what)));
    }

    /** Each place of before comes before the next place of after, every time after is there. */
    private static void before(final String file, final String before, final String after, final int times)
    {
        final String code = code(file);
        int from = 0;
        int seen = 0;
        while (true)
        {
            final int at = code.indexOf(bare(after), from);
            if (at < 0)
            {
                break;
            }
            final int lead = code.lastIndexOf(bare(before), at);
            assertTrue(file + ": " + before + " comes before " + after + " #" + (seen + 1), lead >= from && lead >= 0);
            seen++;
            from = at + 1;
        }
        assertTrue(file + ": " + after + " " + times + " times", seen == times);
    }

    @Test
    public void toxcore_hands_over_165_and_166_and_the_callback_passes_them_on()
    {
        has("MainActivity.java", "tox_callback_friend_lossless_packet_per_pktid(AutoDelete.PKT_TIMER)");
        has("MainActivity.java", "tox_callback_friend_lossless_packet_per_pktid(AutoDelete.PKT_END)");
        has("MainActivity.java", "AutoDeleteFriend.onTimerPacket(friend_number, data, (int) length)");
        has("MainActivity.java", "AutoDeleteFriend.onEndPacket(friend_number, data, (int) length)");
        has("MainActivity.java", "AutoDeleteFriend.onFriendOnline(friend_number, f.tox_public_key_string)");
    }

    @Test
    public void every_message_is_refused_or_given_its_end_where_it_is_stored()
    {
        before("HelperMessage.java", "AutoDeleteFriend.refuses(m)", "row_id = orma.insertIntoMessage(m);", 1);
        before("HelperMessage.java", "row_id = orma.insertIntoMessage(m);", "AutoDeleteFriend.inserted(m, row_id);", 1);
    }

    @Test
    public void the_end_of_ours_goes_before_each_send_and_offer()
    {
        // right before each: a resend, a first send in parts, a first send whole
        has("HelperGeneric.java", "AutoDeleteFriend.beforeText(friendnum, m.tox_friendpubkey, m.msg_idv3_hash,"
                                  + " m.sent_timestamp / 1000, m.id); long res; if (MessageChunker.needsChunks(m.text))");
        // (the row a text waited in, -1 for a new one: a_text_that_waited_goes_with_the_end_of_its_row)
        has("HelperGeneric.java", "AutoDeleteFriend.beforeText(friendnum_to_use, friend_pubkey,"
                                  + " bytebuffer_to_hexstring(hash_bytes, true), timestamp_unixtime_seconds, row_id);"
                                  + " final boolean sent = MessageChunker.sendChunked(");
        has("HelperGeneric.java", "AutoDeleteFriend.beforeText(friendnum_to_use, friend_pubkey,"
                                  + " bytebuffer_to_hexstring(hash_bytes, true), timestamp_unixtime_seconds, row_id);"
                                  + " long res = MainActivity.tox_messagev3_friend_send_message(");
        before("HelperGeneric.java", "AutoDeleteFriend.beforeText(", "MainActivity.tox_messagev3_friend_send_message(",
               2);
        // one end before the two ways toxcore is asked to offer the file
        before("HelperFiletransfer.java", "AutoDeleteFriend.beforeOffer(",
               "long file_number = -1; if (TOX_CAPABILITY_DECODE(tox_friend_get_capabilities(friendNum)).ftv2)", 1);
    }

    @Test
    public void what_ended_goes_at_the_start_and_the_database_has_its_table()
    {
        has("TrifaToxService.java", "AutoDeleteFriend.start();");
        // The version reaches it (AutoDeleteBookStoreTest; later steps may follow it).
        has("MainActivity.java", "if (new_version == 10252) { run_multi_sql(AutoDeleteBook.SCHEMA_SQL); }");
    }

    @Test
    public void a_message_past_its_end_is_left_out_where_it_is_read()
    {
        has("MessageListFragment.java", "data_values = AutoDeleteFriend.shown(data_values);");
        has("MessageListFragment.java", "return AirTranscript.withoutTrayRows(AutoDeleteFriend.shown(ml));");
        has("AirRepository.java", "if (!bySent.isEmpty() && AutoDeleteFriend.hidden(bySent.get(0)))");
        has("AirRepository.java", "if (!byReceived.isEmpty() && AutoDeleteFriend.hidden(byReceived.get(0)))");
        has("AirRepository.java", "|| AutoDeleteFriend.hidden(message) || AutoDeleteFriend.isLine(message))");
        has("ChatListUiHelper.java", "count = AutoDeleteFriend.unread(friendPubkey, count);");
        has("ChatListFilterHelper.java", "final int unread = AutoDeleteFriend.unread(friend.tox_public_key_string,");
        has("FriendListFragment.java", "int new_messages_count = AutoDeleteFriend.unread(n.tox_public_key_string,");
        has("FriendListFragment.java", "new_messages_count = AutoDeleteFriend.unread(n.tox_public_key_string,");
        has("AirUnreadMark.java", "if (m != null && !AutoDeleteFriend.hidden(m))");
        has("GlobalSearchActivity.java", "final List<Message> msgs = AutoDeleteFriend.shown(");
        final String main = code("MainActivity.java");
        final String notify = bare("if (AutoDeleteFriend.hidden(m)) { do_notification = false; } if (do_notification)");
        assertTrue("both files of theirs are no notification past their end",
                   main.indexOf(notify) >= 0 && main.indexOf(notify, main.indexOf(notify) + 1) > 0);
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2e; section 11, rule 3): under the row of the dossier as under the choices, the
     * notice of our change the person has not sent back, said again at once when what the book holds changes and as
     * `unsupported` once its minute is over; the notes stand under the choices, the default's with the note of older
     * apps; a friend who goes offline lets a change of less than a minute wait for the next connection.
     */
    @Test
    public void the_person_is_told_under_the_row_and_the_choices_what_waits()
    {
        has("AirChatPanel.java", "dossier.showAutoDelete(AutoDeleteWords.name(activity, held.timer.period),"
                                 + " autoDeleteNotice(held, now));");
        has("AirChatPanel.java", "MAIN.postDelayed(autoDeleteNoticeDue,"
                                 + " Math.max(0L, held.sentAtMs + AutoDelete.UNCONFIRMED_AFTER_MS - now) + 1000L);");
        has("AirChatPanel.java", "final String notice = autoDeleteNotice(held, System.currentTimeMillis());");
        has("AirChatPanel.java", "AutoDeleteFriend.watch(autoDeleteWatcher);");
        has("AirChatPanel.java", "AutoDeleteFriend.unwatch(autoDeleteWatcher);");
        has("AutoDeleteFriend.java", "for (final Watcher w : watchers) { w.heldChanged(pubkey); }");
        has("AirDossier.java", "autoDeleteNote.setVisibility(noticed ? View.VISIBLE : View.GONE);");
        // KHANDAQ (redesign v2, W2): the title of the sheet, the notes under the terms.
        has("AutoDeleteWords.java", "final AirSheet sheet = AirSheet.create(context, title, null);");
        has("AutoDeleteWords.java", "words.setText(notes); sheet.add(words, R.dimen.kq_space_12);");
        has("SettingsTabFragment.java", "getString(R.string.air_autodelete_default_note) + \"\\n\" +"
                                        + " getString(R.string.air_autodelete_note_old),");
        has("MainActivity.java", "if (a_TOX_CONNECTION == TOX_CONNECTION_NONE.value"
                                 + " && f.TOX_CONNECTION_real != TOX_CONNECTION_NONE.value)"
                                 + " { AutoDeleteFriend.onFriendOffline(f.tox_public_key_string); }");
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2f; section 6, rule 2): a text that waited goes with the end of its row: every
     * resend of a waiting row hands the wrapper its row, and the wrapper hands it to the end before the text, whole
     * or in chunks (AutoDeleteFriend.periodBefore); none of them sends the timer held now any more.
     */
    @Test
    public void a_text_that_waited_goes_with_the_end_of_its_row()
    {
        has("HelperGeneric.java", "AutoDeleteFriend.beforeText(friendnum_to_use, friend_pubkey,"
                                  + " bytebuffer_to_hexstring(hash_bytes, true), timestamp_unixtime_seconds, row_id);"
                                  + " final boolean sent = MessageChunker.sendChunked(");
        has("HelperGeneric.java", "AutoDeleteFriend.beforeText(friendnum_to_use, friend_pubkey,"
                                  + " bytebuffer_to_hexstring(hash_bytes, true), timestamp_unixtime_seconds, row_id);"
                                  + " long res = MainActivity.tox_messagev3_friend_send_message(");
        assertFalse("no end of the timer held now", code("HelperGeneric.java").contains(
                bare("timestamp_unixtime_seconds, -1L);")));
        has("HelperGeneric.java", "return tox_friend_send_message_wrapper(friend_pubkey, a_TOX_MESSAGE_TYPE, message,"
                                  + " timestamp_unixtime_seconds, may_wake, preset_msgv3_id, -1L);");
        // KHANDAQ (task 57): a waiting text goes under the id it waits under (PushRowsWaitingIdTest).
        has("TrifaToxService.java", "stamp_sec, true, PushPreviewSender.waitingTextId(m_unsent), m_unsent.id);");
        has("TrifaToxService.java", "stamp_sec, false, caption_id, m_unsent.id);");
        has("TrifaToxService.java", "if (!send_waiting_row(m_unsent, m_unsent.sent_timestamp / 1000))");
        has("TrifaToxService.java", "(m_resend_v2.sent_timestamp / 1000), true, null, m_resend_v2.id);");
        has("MessageDeliveryWatchdog.java", "m.tox_friendpubkey, 0, m.text, (m.sent_timestamp / 1000), true, null,"
                                            + " m.id);");
        has("MessageDeliveryRetryHelper.java", "(message.sent_timestamp / 1000), true, null, message.id);");
        has("AutoDeleteFriend.java", "final long period = periodBefore(pubkey, sentSeconds, rowId);");
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2m; section 6 rule 4, section 8 rule 2): a text that was not stored, one that came
     * after its end among them, tells of nothing on the paths that notified it all the same: msgV2 from the person or
     * through a relay (its receipt still goes, as on the msgV3 path) and a group's row from the history sync.
     */
    @Test
    public void a_text_that_was_not_stored_tells_of_nothing_on_every_path()
    {
        has("HelperGeneric.java", "HelperFriend.send_friend_msg_receipt_v2_wrapper(friend_number, msg_type,"
                                  + " msg_id_buffer, (pin_timestamp / 1000)); if (db_result == -1) { return; }");
        has("HelperGeneric.java", "HelperFriend.send_friend_msg_receipt_v2_wrapper(friend_number_real_sender, msg_type,"
                                  + " msg_id_buffer, (pin_timestamp / 1000)); if (db_result == -1) { return; }");
        has("HelperGroup.java", "new_msg_id = insert_into_group_message_db(m, false); } if (new_msg_id == -1)"
                                + " { return false; }");
        has("HelperMessage.java", "if (AutoDeleteFriend.refuses(m)) { return -1; }");
    }

    /**
     * KHANDAQ (the audit of MSG-34, 3c; section 15): a member's file stored after its end tells of nothing on each of
     * the four ways a file of a group comes (its BEGIN, whole at its end, in one packet, the history sync).
     */
    @Test
    public void a_file_of_a_group_after_its_end_is_never_told_of()
    {
        has("HelperGroup.java", "final long row_id = insert_into_group_message_db(m, viewing);");
        has("HelperGroup.java", "if (AutoDeleteGroup.fileTold(groupId, row_id))"
                                + " { notify_incoming_group_file(groupId, m, displayName); }");
        has("HelperGroup.java", "if ((mentionsUs ? should_notify_incoming_group_file_mention(group_id, peer_pubkey,"
                                + " groupDb) : should_notify_incoming_group_file(group_id, peer_pubkey, groupDb))"
                                + " && AutoDeleteGroup.fileTold(group_id, row_id))");
        has("HelperGroup.java", "if (do_notification && AutoDeleteGroup.fileTold(group_id, new_msg_id))");
        has("HelperGroup.java", "if (!AutoDeleteGroup.fileTold(group_id, new_msg_id)) { do_notification = false; }");
    }

    /**
     * KHANDAQ (the audit of MSG-34, 2h; section 7): at its end, or at Delete for me, a member's file that still comes
     * stops coming here, as Cancel stops it; a file here whole is left to the deletion of the files.
     */
    @Test
    public void a_file_of_a_member_that_still_comes_stops_coming_at_its_end()
    {
        has("HelperMessageDelete.java", "else if (gm.direction == 0 && gm.TRIFA_MESSAGE_TYPE =="
                                        + " TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value && gm.msg_id_hash != null"
                                        + " && !HelperFiletransfer.isGroupMessageMediaReady(gm, null))"
                                        + " { NgcGroupFileTransfer.dropIncoming(gm.group_identifier,"
                                        + " gm.msg_id_hash, gm.filename_fullpath); }");
    }

    @Test
    public void the_person_sees_the_timer_its_choices_and_the_time_left()
    {
        has("AirDossier.java", "autoDeleteRow.setOnClickListener(v -> listener.onDossierAutoDelete());");
        has("AirChatPanel.java", "AutoDeleteWords.choose(activity, activity.getString(R.string.air_autodelete_title),");
        has("AirChatPanel.java", "AutoDeleteFriend.change(key, period, false);");
        has("AirMessagePopup.java", "held.autoDeleteEnd = AutoDeleteFriend.expiresOf(m);");
        has("AirMessagePopup.java", "rows.addView(autoDeleteRow(AutoDeleteWords.remaining(activity, held.autoDeleteEnd,"
                                    + " now)),");
        has("SettingsTabFragment.java", "AutoDeleteFriend.setDefaultPeriod(period);");
        has("HelperFriend.java", "AutoDeleteFriend.beginsWithDefault(friend_public_key);");
        // KHANDAQ (redesign v2, C03 auto; W2): both lists are the kit's sheet (AirSheet) of choice rows
        // (AirSettingRow.asChoice: 48, 10 by 14, the check on the term held), a hairline between each two, scrolling
        // when long; a tap closes the sheet, then does what it did (nothing for the term held). No system dialog.
        final String words = code("AutoDeleteWords.java");
        assertFalse(words.contains("AlertDialog"));
        assertFalse(words.contains("setSingleChoiceItems"));
        final String term = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AutoDeleteWords.java"), "private static AirSettingRow term("));
        ChatPinsTest.assertInOrder(term, "newAirSettingRow(sheet.context,words,false).asChoice();",
                                   "row.setChosen(heldNow);", "row.setOnClickListener(v->sheet.dismissThen(then));");
        has("AutoDeleteWords.java", "plate.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);");
        has("AutoDeleteWords.java", "line.setColor(AirUi.color(context, R.color.kq_line));");
        has("AutoDeleteWords.java", "scroll.setMaxHeight(Math.round(res.getDisplayMetrics().heightPixels * TERMS_SCREEN_SHARE));");
        has("AutoDeleteWords.java", "rows.add(term(sheet, name(context, p), p == held, (p == held) ? null : () -> chosen.accept(p)));");
        has("AutoDeleteWords.java", "rows.add(term(sheet, context.getString(R.string.air_autodelete_other), !offered,"
                                    + " () -> other(context, title, held, chosen)));");
        assertEquals(2, words.split("sheet\\.cancel\\(null\\);sheet\\.show\\(\\);", -1).length - 1);
    }

    @Test
    public void a_service_line_is_drawn_as_one_and_is_no_message()
    {
        has("AirTranscript.java", "look(views, m.id, AirBubbleRow.Side.CENTER, AirBubbleLayout.Kind.LINE,"
                                  + " AirBubbleFill.SERVICE);");
        has("AirTranscript.java", "serviceLine(views, line);");
        // TalkBack says whose an entry is only of one that has an author (MSG-34 by hand, 15.12.2026).
        has("AirTranscript.java", "if (speaksAuthor(m))");
        has("AirMessagePopup.java",
            "final boolean callRow = HelperMessageEdit.isLocalCallLogRow(m) || AutoDeleteFriend.isLine(m);");
        has("AirRepository.java", "if (message.direction != 1 || HelperMessageEdit.isLocalCallLogRow(message) ||"
                                  + " AutoDeleteFriend.isLine(message))");
        has("AndroidBackupSource.java", "if (AutoDeleteFriend.isLine(m)) { continue; }");
        has("AirForwardSend.java", "&& !AutoDeleteFriend.isLine(m))");
    }

    @Test
    public void delete_for_me_and_auto_delete_take_the_files_by_one_function()
    {
        has("MainActivity.java", "delete_files_of_message(m_to_delete);");
        has("HelperMessageDelete.java", "MainActivity.delete_files_of_message(m);");
        has("MainActivity.java", "delete_files_of_group_message(m_to_delete);");
        has("HelperMessageDelete.java", "MainActivity.delete_files_of_group_message(gm);");
    }

    // ---- groups ----

    @Test
    public void the_end_of_a_group_message_is_read_from_the_group_and_from_a_member_alone()
    {
        before("MainActivity.java", "if (is_group_muted_or_kicked_peer(group_number, peer_id))",
               "AutoDeleteGroup.onEndPacket(group_number, peer_id, data, length, false);", 1);
        before("MainActivity.java", "AutoDeleteGroup.onEndPacket(group_number, peer_id, data, length, false);",
               "NgcHistSigParser.isSignedPacket(data, (int) length, NgcHistSigParser.PKT_HSK_ANNOUNCE)", 1);
        before("MainActivity.java", "AutoDeleteGroup.onEndPacket(group_number, peer_id, data, length, true);",
               "if (NewMemberHistory.isOurs(data, length))", 1);
        has("MainActivity.java", "AutoDeleteGroup.onPeerJoined(temp_group_identifier, group_peer_pubkey);");
    }

    @Test
    public void every_group_message_is_refused_or_given_its_end_where_it_is_stored()
    {
        before("HelperGroup.java", "if (AutoDeleteGroup.refuses(m))", "long row_id = orma.insertIntoGroupMessage(m);",
               1);
        before("HelperGroup.java", "long row_id = orma.insertIntoGroupMessage(m);",
               "AutoDeleteGroup.inserted(m, row_id);", 1);
        // the live text: acknowledged, never stored or notified
        before("HelperGroup.java", "if (!is_private_message && AutoDeleteGroup.refuses(m))",
               "if (group_message_list_activity != null) { if (group_message_list_activity.get_current_group_id()"
               + ".equalsIgnoreCase(group_id.toLowerCase())) { new_msg_id = HelperGroup.insert_into_group_message_db(m,"
               + " true); }",
               1);
    }

    @Test
    public void the_end_of_ours_follows_each_text_file_and_begin_and_waiting_ones_never_go_once_ended()
    {
        has("HelperGroup.java", "if (AutoDeleteGroup.hidden(pending_msg)) { continue; }");
        // KHANDAQ (task 50): a message that waited takes its row with its first part, and each part after it is a row
        // of its own, whose end goes as it is stored (AutoDeleteGroup.inserted).
        has("HelperGroup.java", "message_id_tox(fourbytes_of_long_to_hex(message_id)). execute();"
                                + " AutoDeleteGroup.afterText(group_identifier, row.id);");
        before("HelperGroup.java", "final GroupMessage part = GroupWholeSend.partRow(row, words, sent_timestamp,"
                                   + " fourbytes_of_long_to_hex(message_id));",
               "row_id = insert_into_group_message_db(part, true);", 1);
        has("HelperGroup.java", "HelperFileReply.sendToGroup(groupNum, g); AutoDeleteGroup.afterFile(g);");
        before("NgcGroupFileTransfer.java", "HelperFileReply.sendToMember(groupNum, peerId, g);",
               "AutoDeleteGroup.afterFileToMember(groupNum, peerId, g);", 2);
    }

    @Test
    public void the_history_serves_no_row_near_its_end_and_sends_the_end_before_the_row()
    {
        has("HelperGroup.java", "if (!AutoDeleteGroup.serves(gm)) { continue; }"
                                + " if (!gm.tox_group_peer_pubkey.equalsIgnoreCase(\"-1\"))");
        // A file: its end before its record (task 41, GroupFileRecordServerTest) and the file.
        has("HelperGroup.java", "AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);"
                                + " file_records.send(gm); send_ngch_syncfile(group_identifier, peer_pubkey, gm);");
        has("HelperGroup.java", "AutoDeleteGroup.beforeServe(group_identifier, peer_pubkey, gm);"
                                + " final boolean signed_copy_not_sent =");
        has("NewMemberHistoryServer.java",
            "final boolean servable = NgcHistoryServePolicy.isServable(gm) && AutoDeleteGroup.serves(gm);");
        before("NewMemberHistoryServer.java", "AutoDeleteGroup.beforeServe(groupId, asker, gm);",
               "switch (pick.form)", 1);
    }

    @Test
    public void a_group_message_past_its_end_is_left_out_where_it_is_read()
    {
        has("GroupMessageListFragment.java", "return AutoDeleteGroup.shown(load_group_messages_of_members_shown());");
        has("ChatListUiHelper.java", "count = AutoDeleteGroup.unread(lower, count);");
        has("ChatListUiHelper.java", "messages = AutoDeleteGroup.shown(messages);");
        has("ChatListUiHelper.java", "messages = AutoDeleteGroup.shown(GroupHiddenMembers.shown(");
        has("ChatListFilterHelper.java", "final int unread = AutoDeleteGroup.unread(group.group_identifier,");
        has("FriendListFragment.java", "int new_messages_count = AutoDeleteGroup.unread(n.group_identifier,");
        has("FriendListFragment.java", "new_messages_count = AutoDeleteGroup.unread(n.group_identifier,");
        has("AirRepository.java", "|| AutoDeleteGroup.hidden(message) || GroupHiddenMembers.hides(message))");
        has("GlobalSearchActivity.java", "final List<GroupMessage> gmsgs = AutoDeleteGroup.shown(");
    }

    @Test
    public void a_member_sees_its_own_timer_the_time_left_and_a_new_group_takes_the_default()
    {
        // KHANDAQ (redesign v2, W4): after the card of options and Notifications, before Leave.
        has("GroupInfoActivity.java", "buildNotifications(s);\n        buildAutoDelete(s);\n        buildLeave(s);");
        has("GroupInfoActivity.java", "if (!AutoDeleteGroup.offers(groupId, s.selfRole, s.left))");
        has("GroupInfoActivity.java", "AutoDeleteGroup.setOwn(id, period, false);");
        has("AirMessagePopup.java", "held.autoDeleteEnd = AutoDeleteGroup.expiresOf(m);");
        before("HelperGroup.java", "orma.insertIntoGroupDB(conf_new);",
               "AutoDeleteGroup.beginsWithDefault(group_identifier);", 1);
        has("AutoDeleteFriend.java", "else if (d.chat.startsWith(AutoDeleteBook.GROUP)) {"
                                     + " AutoDeleteGroup.goes(d.messageId); }");
    }

    @Test
    public void the_lines_of_our_own_group_timer_show_while_the_apps_other_lines_are_hidden()
    {
        has("GroupMessageListFragment.java", "tox_group_peer_pubkeyWithIdEq(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)."
                                             + " message_id_toxEq(AutoDeleteGroup.LINE_MARK). toList());");
        has("HelperGroup.java", "(m.tox_group_peer_pubkey.equals(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)) &&"
                                + " !AutoDeleteGroup.isLine(m))");
        has("AutoDeleteGroup.java", "m.message_id_tox = LINE_MARK;");
    }

    @Test
    public void the_notes_after_a_restore_say_how_many_had_ended()
    {
        has("AndroidBackupImport.java", "notes.put(\"autoDeleted\", autoDeleted);");
        has("StartMainActivityWrapper.java", "final int autoDeleted = notes.optInt(\"autoDeleted\"); if (autoDeleted > 0)"
                                             + " { out.append(AirUi.localDigits(this, getResources().getQuantityString("
                                             + "R.plurals.air_autodelete_restored, autoDeleted, autoDeleted)))");
    }

    @Test
    public void a_contact_asked_here_or_accepted_here_begins_with_the_default()
    {
        has("HelperFriend.java", "if (persist_new_friend_contact(friend_public_key, friendnum)) {"
                                 + " AutoDeleteFriend.beginsWithDefault(friend_public_key);");
        has("HelperFriend.java", "update_single_friend_in_friendlist_view(f);"
                                 + " AutoDeleteFriend.beginsWithDefault(friend_public_key);");
        // New contact's request (send_friend_request), the path a person takes
        has("HelperFriend.java", "return context_s.getString(R.string.add_friend_failed); }"
                                 + " AutoDeleteFriend.beginsWithDefault(friend_public_key);"
                                 + " AirBlockList.unblock(friend_public_key);");
    }

    @Test
    public void the_backup_writes_the_default_timer_of_the_profile()
    {
        // KHANDAQ (SYS-08): a default that does not read fails the backup, never "none".
        has("AndroidBackupSource.java",
            "public long autoDeleteDefault() { return AutoDeleteFriend.defaultPeriodOrFail(); }");
        has("BackupExport.java", "if (autoDeleteDefault > 0) { profile.put(\"autoDeleteDefault\", autoDeleteDefault); }");
        has("BackupContent.java", "sink.autoDeleteDefault(checkAutoDeleteDefault(profile));");
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the sweep, and it alone, tells what is open on a message
     * that ends (AutoDeleteOpen) before anything else of it goes: the choice of Select, its voice note and its circle.
     */
    @Test
    public void what_is_open_on_a_message_that_ends_hears_of_it_from_the_sweep()
    {
        has("HelperMessageDelete.java", "static void deleteFriendMessageHere(final Message m) {"
                                        + " if (m == null || m.tox_friendpubkey == null) { return; }"
                                        + " AutoDeleteOpen.friendMessageGone(m);");
        has("HelperMessageDelete.java", "static void deleteGroupMessageHere(final GroupMessage gm) {"
                                        + " if (gm == null || gm.group_identifier == null) { return; }"
                                        + " AutoDeleteOpen.groupMessageGone(gm);");
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): a viewer of a photo, a video or a document says what it
     * shows as it opens and that it closed, so that it closes when its message goes at its end (AutoDeleteOpen).
     */
    @Test
    public void a_viewer_closes_when_its_message_ends()
    {
        for (final String viewer : new String[]{"ImageviewerActivity_SD.java", "MediaViewerActivity.java",
                                                "PdfViewerActivity.java"})
        {
            has(viewer, "super.onCreate(savedInstanceState); AutoDeleteOpen.viewerShows(this, getIntent());");
            has(viewer, "protected void onDestroy() { AutoDeleteOpen.viewerCloses(this);");
        }
    }

    @Test
    public void the_header_of_a_chat_with_a_person_shows_the_timer_and_says_it()
    {
        has("AirChatPanel.java", "autoDeleteMark = activity.findViewById(R.id.air_chat_autodelete);");
        has("AirChatPanel.java", "autoDeleteMark.setVisibility(autoDelete > 0 ? View.VISIBLE : View.GONE);");
        has("AirChatPanel.java", "activity.getString(R.string.air_autodelete_spoken,"
                                 + " AutoDeleteWords.name(activity, autoDelete))");
        has("AirChatPanel.java", "for (final String part : new String[]{spokenPresence, spokenTimer})");
        // the header follows a change made in the row
        has("AirChatPanel.java", "if (shown != null) { bindHeader(shown); }");
    }
}
