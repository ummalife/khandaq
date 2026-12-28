package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5 and 12.15), over the app's sources: the screens of a group with
 * topics. It opens on its list of them, and a text shared to it opens General (T4, decision 6). General and each topic
 * are a conversation of their own: their log, their unread rows and the flags cleared, a row that comes while one is
 * open, and what they keep (the place left at, the pins, the badges, the unread mark, the draft and the reply begun).
 * Another place opened over a screen builds it for that place; the row of the group says the topic of its last
 * message; a message found opens the place it stands in, with the list under it; an event taken is a service line;
 * the feed (Show as messages) draws each topic's title over its messages; what is held for the topics, and a group
 * that goes, tell the screens.
 */
public class ForumTopicScreenWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String source(final String file)
    {
        return BubbleTokens.read(TRIFA + file);
    }

    private static int count(final String text, final String part)
    {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    @Test
    public void a_group_with_topics_opens_on_its_list_and_a_text_shared_to_it_on_general()
    {
        // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): a place chosen in the share opens instead.
        final String open = ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                              "static void show_messagelist_for_id(Context c, String id, "
                                              + "String fill_out_text, @Nullable ForumTopicPlace place)");
        ChatPinsTest.assertInOrder(open, "if ((place == null) && ForumTopicScreens.opensOnList(c, id, fill_out_text))",
                                   "ForumTopicScreens.openList(c, id);", "return;",
                                   "new Intent(c, GroupMessageListActivity.class)",
                                   "intent.putExtra(ForumTopicPlace.EXTRA, ForumTopicScreens.sharedPlace(id, "
                                   + "fill_out_text, place));", "c.startActivity(intent);");
        final String row = ChatPinsTest.body(source("GroupListHolder.java"),
                                             "static void open_group_chat(final Context c, final String "
                                             + "group_identifier)");
        ChatPinsTest.assertInOrder(row, "if (ForumTopicScreens.opensOnList(c, group_identifier, null))",
                                   "ForumTopicScreens.openList(c, group_identifier);", "return;",
                                   "new Intent(c, GroupMessageListActivity.class)");
        ChatPinsTest.assertInOrder(source("GlobalSearchActivity.java"),
                                   "ForumTopicScreens.openPlace(this, row.targetId, place,",
                                   "if (ForumTopicScreens.opensOnList(this, row.targetId, null))",
                                   "ForumTopicScreens.openList(this, row.targetId);", "return;",
                                   "new Intent(this, GroupMessageListActivity.class)");
        // The list is a screen of the app, opened by the app alone.
        final String manifest = BubbleTokens.read("src/main/AndroidManifest.xml");
        final Matcher list = Pattern.compile("<activity[^>]*android:name=\"com\\.zoffcc\\.applications\\.trifa"
                                             + "\\.ForumTopicListActivity\"[^>]*>").matcher(manifest);
        assertTrue(list.find());
        assertTrue(list.group(), list.group().contains("android:exported=\"false\""));
    }

    @Test
    public void the_screen_takes_its_place_before_its_log_is_made_and_keeps_it()
    {
        final String screen = source("GroupMessageListActivity.java");
        final String create = ChatPinsTest.body(screen, "protected void onCreate(Bundle savedInstanceState)");
        ChatPinsTest.assertInOrder(create, "String place_value = intent.getStringExtra(ForumTopicPlace.EXTRA);",
                                   "group_id = saved_group_id;",
                                   "place_value = savedInstanceState.getString(SAVED_PLACE);",
                                   "group_id_prev = group_id;",
                                   "forum_place = ForumTopicPlace.of(place_value, "
                                   + "ForumTopicPlaces.knowsTopicsOf(group_id));",
                                   "setContentView(R.layout.activity_group_message_list);",
                                   "airPanel.placeTitle = this::place_title;", "read_place_title();");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(screen, "protected void onSaveInstanceState(Bundle outState)"),
                                   "outState.putString(\"saved_group_id\", id_to_save);",
                                   "outState.putString(SAVED_PLACE, forum_place.extra());");
        // The place comes to the log with the group, wherever the group's id does.
        final String fragment = source("GroupMessageListFragment.java");
        final Matcher group = Pattern.compile("current_group_id = mla\\.get_current_group_id\\(\\);").matcher(fragment);
        int places = 0;
        while (group.find())
        {
            assertTrue(fragment.startsWith("current_place = mla.get_current_place();",
                                           skipBlanks(fragment, group.end())));
            places++;
        }
        assertEquals(2, places);
    }

    @Test
    public void the_header_of_general_or_a_topic_says_its_title_over_the_name_of_the_group()
    {
        final String panel = source("AirGroupPanel.java");
        // Before the first read, over the group's name and picture.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(panel, "void showFirst(final String groupId)"),
                                   "setText(name, title);", "bindTile(groupId, title, null);",
                                   "final String place = placeTitle.get();", "if (place != null)",
                                   "setText(name, place);", "setText(counts, title);");
        // Each read: the title of the place, the group's name under it in place of the counts, and said in that order
        // before the line of the group.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(panel, "void show(final Snapshot s)"),
                                   "final String place = placeTitle.get();",
                                   "setText(name, (place != null) ? place : s.title);", "if (place != null)",
                                   "setText(counts, s.title);", "else",
                                   "setText(counts, s.left || !nodeOnline ? header",
                                   "final StringBuilder title = new StringBuilder(NameRules.isolate(s.title));",
                                   "placeFirst(title, place);",
                                   "appendSentence(title, header, SpokenJoin.of(activity));",
                                   "setDescription(infoTap, title.toString());");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(panel, "private void placeFirst(final StringBuilder spoken,"),
                                   "if (place == null)", "return;",
                                   "final StringBuilder first = new StringBuilder(NameRules.isolate(place));",
                                   "appendSentence(first, spoken.toString(), SpokenJoin.of(activity));",
                                   "spoken.replace(0, spoken.length(), first.toString());");
        // The title follows a read of the topics held.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(panel, "void placeChanged()"), "if (shown != null)",
                                   "show(shown);");
        assertTrue(ChatPinsTest.body(source("GroupMessageListActivity.java"), "void read_place_title()")
                               .contains("airPanel.placeChanged();"));
    }

    @Test
    public void another_place_opened_over_the_screen_builds_it_again_for_that_place()
    {
        final String again = ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                               "protected void onNewIntent(Intent intent)");
        ChatPinsTest.assertInOrder(again, "final String shown = shown_group_id();",
                                   "ForumTopicPlace.of(intent.getStringExtra(ForumTopicPlace.EXTRA),",
                                   "!TextUtils.isEmpty(intent.getStringExtra(\"fillouttext\"))",
                                   "(!shared && new_group_id.equalsIgnoreCase(shown) && new_place.equals(forum_place))",
                                   "open_dossier_if_asked(intent);", "return;",
                                   "ChatDraftHelper.save_group_draft(chat_id(), ", "group_id_prev = new_group_id;",
                                   "forum_place = new_place;", "recreate();");
    }

    @Test
    public void the_log_of_a_screen_is_the_rows_of_its_place()
    {
        final String fragment = source("GroupMessageListFragment.java");
        assertTrue(ChatPinsTest.body(fragment, "private java.util.List<GroupMessage> load_group_messages_stored()")
                               .contains("return current_place.shownOf(load_group_messages_of_group());"));
        // A row that the place does not show is no row of its log as the log is read again (inbox #67).
        final String holds = ChatPinsTest.body(fragment, "private java.util.function.Predicate<GroupMessage> "
                                                         + "read_holds()");
        assertEquals(holds, 2, count(holds, "place.shows(m.forum_topic)"));
        assertTrue(holds, holds.contains("place.showsEveryRow() ? (m -> true)"));
    }

    @Test
    public void a_screen_reads_and_clears_the_unread_rows_of_its_place_alone()
    {
        final String read = ChatPinsTest.body(source("GroupMessageListFragment.java"),
                                              "LogRead read_log(final boolean unread)");
        ChatPinsTest.assertInOrder(read, "final ForumTopicPlace place = current_place;",
                                   "AirUnreadMark.unreadOfGroup(current_group_id, current_place)",
                                   "if (place.kind == ForumTopicPlace.Kind.GENERAL)",
                                   "is_newUnread().forum_topicIsNull().", "is_new(false).execute();",
                                   "else if (place.kind == ForumTopicPlace.Kind.TOPIC)",
                                   "is_newUnread().forum_topicPlainEq(place.topic).", "is_new(false).execute();",
                                   "else", "is_newUnread().", "is_new(false).execute();");
        assertTrue(ChatPinsTest.body(source("AirUnreadMark.java"), "static Set<Long> unreadOfGroup(final String "
                                                                   + "groupIdentifier, final ForumTopicPlace place)")
                               .contains("place.shows(m.forum_topic)"));
        // The term of a topic is read from the unread rows, not by the index of the rows of topics.
        assertTrue(BubbleTokens.read("src/main/java/com/zoffcc/applications/sorm/GroupMessage.java")
                               .contains("\" and +forum_topic=?\""));
    }

    @Test
    public void a_row_that_comes_joins_the_log_only_where_its_place_is_shown()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(
                                           source("HelperGroup.java"),
                                           "public static void add_single_group_message_from_messge_id(")),
                                   "if(MainActivity.group_message_list_fragment.current_group_id.toLowerCase().equals("
                                   + "m.group_identifier.toLowerCase())&&MainActivity.group_message_list_fragment"
                                   + ".current_place.shows(m.forum_topic)){",
                                   "MainActivity.group_message_list_fragment.add_message(m);");
    }

    @Test
    public void a_row_that_comes_is_read_as_it_comes_where_its_place_or_every_row_of_its_group_is_on_screen()
    {
        final String helper = source("HelperGroup.java");
        for (final String receiver : new String[]{
                "static void android_tox_callback_group_message_cb_method_wrapper(",
                "static boolean group_message_add_from_sync(",
                "static void handle_incoming_group_file(",
                "private static boolean group_file_add_from_sync("})
        {
            ChatPinsTest.assertInOrder(ChatPinsTest.body(helper, receiver),
                                       "group_message_list_activity.shows_every_row_of(", "do_badge_update = false;");
        }
        assertTrue(ChatPinsTest.body(source("GroupMessageListActivity.java"), "boolean shows_every_row_of(")
                               .contains("forum_place.showsEveryRow()"));
        // General or a topic on screen reads a row of its own as it is stored, once its place is known.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(helper, "static long insert_into_group_message_db(final "
                                                             + "GroupMessage m,"),
                                   "ForumTopicPlaces.beforeInsert(m);", "ForumTopics.beforeInsert(m);",
                                   "ForumTopicScreens.readOnScreen(m);", "GroupHiddenMembers.hides(m)",
                                   "orma.insertIntoGroupMessage(m)");
    }

    @Test
    public void what_a_screen_keeps_is_kept_by_its_place()
    {
        final String fragment = source("GroupMessageListFragment.java");
        assertTrue(ChatPinsTest.body(fragment, "String resume_key()")
                               .contains("MessagePins.groupKey(current_place.viewId(current_group_id))"));
        assertTrue(ChatPinsTest.body(fragment, "void refresh_pinned_bar()")
                               .contains("MessagePins.groupKey(current_place.chatId(current_group_id))"));
        assertTrue(fragment.contains("ChatBadgeJumps.attach(view, "
                                     + "ChatBadgeBook.groupChat(current_place.viewId(current_group_id)),"));
        assertTrue(fragment.contains("unread_mark.restore(savedInstanceState, "
                                     + "current_place.viewId(current_group_id));"));
        assertTrue(fragment.contains("unread_mark.save(outState, current_place.viewId(current_group_id));"));
        // A pin made on a message goes to the place it stands in, from the feed too.
        assertTrue(source("AirMessagePopup.java")
                           .contains("held.chatKey = MessagePins.groupKey(ForumTopicPlace.chatIdOfRow(m));"));
        // The marks of a message are kept by its place: its reaction, its mention, its edit.
        final String book = source("ChatBadgeBook.java");
        assertFalse(book, book.contains("groupChat(gm.group_identifier)"));
        assertFalse(book, book.contains("groupChat(m.group_identifier)"));
        assertEquals(3, count(book, "groupChatOf(gm)") + count(book, "groupChatOf(m)"));
    }

    @Test
    public void the_draft_and_the_reply_of_a_screen_are_those_of_its_place()
    {
        final String screen = source("GroupMessageListActivity.java");
        assertFalse(screen, Pattern.compile("ChatDraftHelper\\.[a-z_]+\\((send_)?group_id").matcher(screen).find());
        // The feed made again opens the draft that its opening holds (rule 47, ForumTopicFeedDraftWiringTest).
        assertTrue(screen.contains("(goes_on != null) ? goes_on.holds() : chat_id(), this::take_late_draft);"));
        assertEquals(2, count(screen, "ChatDraftHelper.save_group_draft(chat_id(), "));
        assertEquals(2, count(screen, "ChatDraftHelper.save_group_reply(chat_id(),"));
        assertTrue(screen.contains("ChatDraftHelper.clear_group_draft(chat_id());"));
        assertTrue(screen.contains("ChatDraftHelper.save_group_draft(send_chat_id, restored);"));
        assertTrue(ChatPinsTest.body(screen, "String chat_id()").contains("forum_place.chatId(shown_group_id())"));
    }

    /**
     * A text that did not go from the queue of the group comes back to the draft of the place it was written in, not
     * to the group's: the place's id is taken as the text goes, before the queue, and given to what finishes it.
     */
    @Test
    public void a_text_that_did_not_go_from_the_queue_comes_back_to_the_draft_of_its_place()
    {
        final String screen = source("GroupMessageListActivity.java");
        assertTrue(ChatPinsTest.bare(screen).contains(
                "privatevoidfinish_group_text_send(finalStringsend_group_id,finalStringsend_chat_id,"));
        final String finish = ChatPinsTest.bare(ChatPinsTest.body(screen, "private void finish_group_text_send("));
        assertTrue(finish, finish.contains("ChatDraftHelper.save_group_draft(send_chat_id,restored);"));
        assertFalse(finish, finish.contains("ChatDraftHelper.save_group_draft(send_group_id"));
        final String send = ChatPinsTest.bare(
                ChatPinsTest.body(screen, "synchronized public void send_message_onclick("));
        // What else it is given for a text of the feed: ForumTopicFeedDraftWiringTest.
        ChatPinsTest.assertInOrder(send, "finalStringsend_chat_id=chat_id();", "GROUP_TEXT_SENDER.execute(",
                                   "finish_group_text_send(send_group_id,send_chat_id,wire,unsent_start,stop.result");
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 53 and 60): a topic takes what is written in it, with its
     * block (12.2) and the tags of its files (12.4), as every place does. A topic closed takes nothing of a member who
     * is no manager: where we may write in the group, the bar of a read-only group, The topic is closed, stands in
     * place of its field, from before the first read of the group on, and a reply begun goes with the field. Send, the
     * paperclip, a voice note and a circle say so and send nothing into a topic closed to us, a reply begun before it
     * closed either: Send keeps the text in the field with its reply, whatever calls it (Enter too). A Save of an edit
     * begun before its topic closed says so. The screen of General reads the topics too: a reply its draft keeps goes
     * into a topic.
     */
    @Test
    public void a_topic_takes_what_is_written_in_it_and_one_closed_to_us_nothing()
    {
        final String screen = source("GroupMessageListActivity.java");
        assertFalse(source("ForumTopicPlace.java").contains("boolean writes()"));
        assertFalse(screen.contains("forum_place.writes()"));
        final String closed = "{AirComposerNotice.say(getString(R.string.forum_topic_closed),false);return;}";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "synchronized public void send_message_onclick(")),
                "if(ChatReplyPreviewController.isEditActive())",
                "AirComposerNotice.say(getString(ForumTopicScreens.closedToUs(egm.group_identifier,egm.forum_topic)"
                + "?R.string.forum_topic_closed:HelperMessageEdit.noWayReason(HelperMessageEdit.groupEditFacts(egm,"
                + "System.currentTimeMillis()))),false);",
                "finalStringtopic=forum_place.sendsInto(ChatReplyPreviewController.peekPending());",
                "if(ForumTopicScreens.closedToUs(group_id,topic))" + closed,
                "msg=ChatReplyPreviewController.composeOutgoingText(withMentions);");
        final String attach = ChatPinsTest.bare(ChatPinsTest.body(screen, "public void send_attatchment(View view)"));
        assertTrue(attach, attach.startsWith("{if(ForumTopicScreens.closedToUs(group_id,forum_place.sendsInto("
                                             + "ChatReplyPreviewController.peekPending())))" + closed));
        final String files = "if(ForumTopicScreens.closedToUs(groupid,HelperFileReply.topicForGroupSend(groupid))){";
        final String reply = "finalHelperFileReply.SendReplyreply=HelperFileReply.forGroupFile(groupid);";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "static void send_group_voice_recording_file(")),
                files + "AirComposerNotice.say(context.getString(R.string.forum_topic_closed),false);return;}", reply);
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(screen),
                                   "finalCircleRecorder.Hostcircle_host=newCircleRecorder.Host(){",
                                   files + "say(R.string.forum_topic_closed);return;}", reply);
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onCreate(Bundle savedInstanceState)")),
                "airPanel=newAirGroupPanel(this);",
                "airPanel.placeClosed=()->ForumTopicScreens.closedToUs(shown_group_id(),forum_place.topic);",
                "airPanel.showFirst(group_id);");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "void read_place_title()"))
                           .startsWith("{if(forum_place.kind==ForumTopicPlace.Kind.GROUP){return;}"));
        final String panel = source("AirGroupPanel.java");
        final String away = "composer.setVisibility(View.GONE);hintRow.setVisibility(View.GONE);";
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "void showFirst(final String groupId)")),
                                   "if(placeClosed.getAsBoolean()){" + away + "}",
                                   "finalSnapshotlast=LAST_SHOWN.get(");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(panel, "void show(final Snapshot s)")),
                                   "finalbooleanwrites=s.right==AirGroupModel.ComposeRight.WRITE;",
                                   "==GroupLeaveSteps.Field.LEFT_BAR)",
                                   "elseif(writes&&placeClosed.getAsBoolean()){if((composer.getVisibility()"
                                   + "==View.VISIBLE)||searchHolds){ChatReplyPreviewController.clear();}" + away
                                   + "readOnly.setVisibility(View.VISIBLE);setText(readOnlyText,activity.getString("
                                   + "R.string.forum_topic_closed));ask.setVisibility(View.GONE);"
                                   + "readOnlyWhy.setVisibility(View.GONE);}elseif(writes){");
    }

    /**
     * Rule 53: no swipe answers a message of a topic closed to us, as no Reply in its menu does (GroupReplyRightTest
     * asks the menu, the Select bar and the start of a reply).
     */
    @Test
    public void a_message_of_a_topic_closed_to_us_gets_no_swipe()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(source("GroupMessageListFragment.java")),
                                   "publicObjectmessageKeyAt(intposition){",
                                   "if(ForumTopicScreens.closedToUs(m.group_identifier,m.forum_topic)){returnnull;}",
                                   "returnReplySwipeCallback.messageKey(m.id,m);");
    }

    @Test
    public void the_row_of_a_group_says_the_topic_of_its_last_message()
    {
        // "Topic › Author" where the parts of a message are read; a draft shows alone, as before.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("AirRepository.java"),
                                                     "static AirModel.Entry groupEntry(final Context context, final "
                                                     + "GroupDB group, final int transitCount,"),
                                   "if (!TextUtils.isEmpty(draft))", "else if (last != null)",
                                   "parts = ChatListMediaLine.group(context, ChatListUiHelper.group_last_log("
                                   + "groupId), last).preview;",
                                   "parts = parts.by(ForumTopicScreens.previewAuthor(context, groupId, last, "
                                   + "parts.author));", ".withPreview(parts.author, parts.media, parts.kind);");
    }

    @Test
    public void a_message_found_opens_the_place_it_stands_in()
    {
        ChatPinsTest.assertInOrder(source("AirRepository.java"), "hits.add(new AirModel.MessageHit(item.id, chat.id,",
                                   ".inTopic(item.topic).by(item.author));");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("AirFragment.java"),
                                                     "public void onOpenMessage(final AirModel.MessageHit hit)"),
                                   "if (ForumTopicScreens.openMessageHit(getContext(), hit))", "return;",
                                   "openChat(hit.chatId);");
    }

    @Test
    public void an_event_taken_is_a_service_line_in_the_words_of_the_reader()
    {
        final String layout = source("GroupMessageLayoutHelper.java");
        assertTrue(ChatPinsTest.body(layout, "static boolean isServiceLine(final GroupMessage message)")
                               .contains("message.forum_topic_taken"));
        assertTrue(ChatPinsTest.body(layout, "public static RowLayout layoutFor(final GroupMessage message, "
                                             + "final int position, final Context context)")
                               .contains("final boolean isSystem = isServiceLine(message);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(layout, "static GroupSystemLine.Rendered systemLineForDisplay("),
                                   "message.forum_topic_taken ? ForumTopicScreens.eventLine(context, message) : null",
                                   "return GroupSystemLine.Rendered.plain(GroupSystemLine.displaySafe(event));");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("GroupMessagelistAdapter.java"),
                                                     "public int getItemViewType(int position)"),
                                   "if (my_msg.forum_topic_taken)", "return Message_model.TEXT_INCOMING_HAVE_READ;",
                                   "if (my_msg.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)");
        assertEquals(2, count(source("GroupMessageListHolder_text_incoming_not_read.java"),
                              "|| m.forum_topic_taken;"));
        assertTrue(source("AirMessagePopup.java")
                           .contains("held.serviceLine = GroupMessageLayoutHelper.isServiceLine(m);"));
        assertTrue(ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                     "static boolean isServiceLine(@Nullable final GroupMessage m)")
                               .contains("|| m.forum_topic_taken"));
    }

    @Test
    public void the_feed_draws_the_title_of_each_topic_over_its_messages_and_says_it()
    {
        ChatPinsTest.assertInOrder(source("GroupMessageListFragment.java"),
                                   "listingsView.addItemDecoration(unread_mark);", "if (current_place.titles())",
                                   "feed_titles = new ForumTopicFeedTitles(",
                                   "listingsView.addItemDecoration(feed_titles);",
                                   "adapter.feed_titles = feed_titles;");
        final String adapter = source("GroupMessagelistAdapter.java");
        // In the full bind and in a bind in part, after each step that sets what the row says, before the last one.
        assertEquals(2, count(adapter, "ForumTopicFeedTitles.spoken(feed_titles, holder.itemView, position);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(adapter, "public void onBindViewHolder(RecyclerView.ViewHolder "
                                                              + "holder, int position)"),
                                   "MediaAlbumUi.afterBind(", "AirBubbles.boundGroup(",
                                   "ForumTopicFeedTitles.spoken(feed_titles, holder.itemView, position);",
                                   "menu_highlight.bound(holder, position);");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(adapter, "public void onBindViewHolder(@NonNull "
                                                              + "RecyclerView.ViewHolder holder, int position,"),
                                   "MediaAlbumUi.afterBind(", "AirBubbles.boundGroup(",
                                   "ForumTopicFeedTitles.spoken(feed_titles, holder.itemView, position);",
                                   "menu_highlight.bound(holder, position);", "return;");
        // Show as messages: on in the list's menu, off in the feed's, for the group on this device.
        final String screen = source("GroupMessageListActivity.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(screen, "public boolean onCreateOptionsMenu(android.view.Menu "
                                                             + "menu)"),
                                   "if (forum_place.kind == ForumTopicPlace.Kind.FEED)",
                                   "R.string.forum_topic_show_as_messages).setCheckable(true).setChecked(true);");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(screen, "public boolean onOptionsItemSelected(android.view"
                                                             + ".MenuItem item)"),
                                   "if (item.getItemId() == R.id.forum_topic_show_as_messages)",
                                   "ForumTopicScreens.setShowsAsMessages(this, shown_group_id(), false);",
                                   "ForumTopicScreens.openList(this, shown_group_id());", "finish();");
    }

    @Test
    public void what_is_held_for_the_topics_and_a_group_that_goes_tell_the_screens()
    {
        final String book = source("ForumTopicBook.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(book, "static synchronized ForumTopicListRules.Offer offer("),
                                   "ForumTopicPlaces.groupHasTopics(", "ForumTopicScreens.heldChanged(g);");
        assertTrue(ChatPinsTest.body(book, "static synchronized void forget(")
                               .contains("ForumTopicScreens.heldChanged(g);"));
        assertTrue(ChatPinsTest.body(book, "static synchronized void everythingGone(")
                               .contains("ForumTopicScreens.heldChanged(null);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("ForumTopics.java"), "static void groupLeft("),
                                   "ForumTopicBook.forget(g);", "ForumTopicScreens.groupGone(g);");
        // The list reads its rows again when the list of chats is told of a change, from its start to its stop.
        final String list = source("ForumTopicListActivity.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(list, "protected void onStart()"),
                                   "AirRepository.chatWatcher = chatWatcher;", "pace.start();");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(list, "protected void onStop()"), "pace.stop();",
                                   "if (AirRepository.chatWatcher == chatWatcher)",
                                   "AirRepository.chatWatcher = null;");
        assertTrue(ChatPinsTest.body(source("ForumTopicScreens.java"), "static void heldChanged(")
                               .contains("AirRepository.requestRefresh();"));
    }

    @Test
    public void a_place_opened_from_outside_the_list_has_the_list_under_it()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("ForumTopicScreens.java"), "static void openPlace("),
                                   "if (showsAsMessages(context, groupId))", "listIntent(context, groupId)",
                                   "context.startActivities(new Intent[]{list, opened});");
    }

    /**
     * Information of the row of a group with topics reads nothing (12.15). It opened the conversation of the group with
     * the dossier over it, which for a group with topics is its feed, and the feed read every unread row of every
     * place. It opens the dossier alone, over the list of chats: its Files opens the gallery over it, and a message
     * there opens the place it stands in, at the message, with the list of topics under it.
     */
    @Test
    public void information_of_a_group_with_topics_opens_its_dossier_alone_and_reads_nothing()
    {
        // A screen of a group with topics opened with no place is its feed.
        assertEquals(ForumTopicPlace.FEED, ForumTopicPlace.of(null, true));
        final String row = ChatPinsTest.bare(ChatPinsTest.body(source("GroupListHolder.java"),
                                                               "private static void show_row_menu_now("));
        final String info = row.substring(row.indexOf("caseR.id.item_info:"), row.indexOf("caseR.id.item_leave:"));
        ChatPinsTest.assertInOrder(info, "if(ForumTopicPlaces.knowsTopicsOf(f2.group_identifier)){"
                                         + "AirGroupDossierActivity.openAlone(v.getContext(),f2.group_identifier);"
                                         + "break;}",
                                   "Intentintent=newIntent(v.getContext(),GroupMessageListActivity.class);");
        final String dossier = source("AirGroupDossierActivity.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(dossier, "static void openAlone(")),
                                   "intent.putExtra(EXTRA_GROUP_ID,groupId);", "intent.putExtra(EXTRA_ALONE,true);",
                                   "context.startActivity(intent);");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "protected void onCreate("))
                               .contains("alone=getIntent().getBooleanExtra(EXTRA_ALONE,false);"));
        // Files: the gallery over the dossier, with no conversation under it to open it.
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void finishWith(")),
                                   "if(alone&&ACTION_FILES.equals(action)){ChatGalleryReturn.open(this,groupId,true);"
                                   + "return;}", "setResult(RESULT_OK,", "finish();");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(dossier, "protected void onActivityResult(")),
                                   "if(requestCode==ChatGalleryReturn.REQUEST_CODE){",
                                   "finallongid=ChatGalleryReturn.messageFor(resultCode,data,groupId,true);",
                                   "ForumTopicScreens.openMessage(this,groupId,id,this::finish);", "return;}",
                                   "GroupInvite.picked(");
        // The place of the message, read off the main thread, opens at it, as the gallery's message comes up in the
        // log loaded on the return.
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("ForumTopicScreens.java"), "static void openMessage("),
                                   "READS.execute(", "placeOfRow(id)", "openPlace(activity, groupId, place, title, id);",
                                   "then.run();");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                                       "protected void onCreate(Bundle savedInstanceState)"))
                               .contains("landing=(savedInstanceState==null)?intent.getLongExtra("
                                         + "ForumTopicScreens.EXTRA_LANDING,ChatGalleryReturn.NONE)"
                                         + ":savedInstanceState.getLong(SAVED_LANDING,ChatGalleryReturn.NONE);"));
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source("GroupMessageListFragment.java"),
                                                                       "public void onResume()")),
                                   "current_place=mla.get_current_place();", "finallonglanding=mla.take_landing();",
                                   "if(landing!=ChatGalleryReturn.NONE){land_gallery_message(landing);}",
                                   "open_log.resumed();");
    }

    /**
     * KHANDAQ (MED-29, 12.15 rule 51): Files of the dossier over General or a topic opens the gallery of the whole
     * group. A message chosen there that the log of the place on screen does not hold is read for the place it stands
     * in, off the main thread: another place of the group opens at it on this screen, in place of the one shown, the
     * list of topics under it as before; one of this place, or not on this device, is said not here, as before. The
     * feed and a group without topics show every row: they bring it up, or say it, as before. The screen is singleTop,
     * so the place opens in it (onNewIntent), built again with the message, which its saved state carries over.
     */
    @Test
    public void a_message_of_another_place_chosen_in_the_gallery_over_general_or_a_topic_opens_that_place()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source("GroupMessageListFragment.java"),
                                                                       "private void land_gallery(")),
                                   "finalActivityscreen=getActivity();", "finalForumTopicPlaceplace=current_place;",
                                   "if((screen==null)||place.showsEveryRow()||(gallery_log.positionOf(id)>=0)){"
                                   + "ChatGalleryReturn.land(id,gallery_log);return;}",
                                   "ForumTopicScreens.openGalleryMessage(screen,current_group_id,place,id,"
                                   + "gallery_log::notInChat);");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source("ForumTopicScreens.java"),
                                                                       "static void openGalleryMessage(")),
                                   "READS.execute(", "finalForumTopicPlacethere=elsewhere(shown,placeOfRowIfHere(id));",
                                   "held(groupId);", "titleIfRead(screen,groupId,there)", "screen.runOnUiThread(",
                                   "if(screen.isFinishing()||screen.isDestroyed()){return;}",
                                   "if(there==null){notHere.run();return;}",
                                   "screen.startActivity(landed(placeIntent(screen,groupId,there,title),id));");
        final String screen = source("GroupMessageListActivity.java");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onNewIntent(")),
                                   "forum_place=new_place;",
                                   "rebuilt_landing=intent.getLongExtra(ForumTopicScreens.EXTRA_LANDING,"
                                   + "ChatGalleryReturn.NONE);", "recreate();");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onSaveInstanceState("))
                               .contains("if(rebuilt_landing!=ChatGalleryReturn.NONE){outState.putLong(SAVED_LANDING,"
                                         + "rebuilt_landing);}"));
    }

    /**
     * A Leave or a Delete from the dossier, over a topic, General, the feed or alone, closes the group's list of topics
     * too (12.15): the list of chats comes back, as before the topics, and not a list of a group left, whose topics
     * went with it. The screen under the dossier goes as before.
     */
    @Test
    public void a_leave_or_a_delete_from_the_dossier_closes_the_list_of_its_group_too()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source("AirGroupDossierActivity.java"),
                                                                       "private void finishWith(")),
                                   "if(ACTION_LEFT.equals(action)){ForumTopicListActivity.closeFor(groupId);}",
                                   "setResult(RESULT_OK,", "finish();");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                                       "private void on_group_dossier_result("))
                               .contains("if(AirGroupDossierActivity.ACTION_LEFT.equals(action)){finish();}"));
        final String list = source("ForumTopicListActivity.java");
        assertTrue(ChatPinsTest.body(list, "protected void onCreate(").contains("OPEN.add(new WeakReference<>(this));"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(list, "static void closeFor("), "for (", "list.finish();");
    }

    /**
     * With Only when someone mentions you, a group on screen keeps its short sound for a text and a file that do not
     * mention us, whatever place of it the screen shows (12.15), as before the topics: General or a topic counts the
     * rows of the other places as unread, and that took the sound away. A row that history sync brings has none on
     * screen, as before.
     */
    @Test
    public void a_group_on_screen_keeps_its_short_sound_with_only_mentions_whatever_place_it_shows()
    {
        final String helper = source("HelperGroup.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(helper,
                                                       "static void android_tox_callback_group_message_cb_method_wrapper("))
                               .contains("elseif(do_badge_update&&GroupAttention.switchQuietsNow(is_private_message?"
                                         + "GroupAttention.Kind.PRIVATE:GroupAttention.Kind.TEXT,self_mentioned)"
                                         + "&&!HelperMsgNotification.is_viewing_group_chat(group_id)){"
                                         + "do_notification=false;}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(helper, "static void handle_incoming_group_file(long group_number,"))
                               .contains("elseif(do_badge_update&&GroupAttention.switchQuietsNow("
                                         + "GroupAttention.Kind.FILE,false)"
                                         + "&&!HelperMsgNotification.is_viewing_group_chat(group_id)){"
                                         + "do_notification=false;}"));
        for (final String sync : new String[]{"static boolean group_message_add_from_sync(",
                                              "private static boolean group_file_add_from_sync("})
        {
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(helper, sync)),
                                       "if(group_message_list_activity.get_current_group_id().equalsIgnoreCase(",
                                       "do_notification=false;", "group_message_list_activity.shows_every_row_of(");
        }
    }

    /**
     * A text refused comes back to the field only on a screen of the place it was written in (12.15): the field is that
     * of the screen opened last, which may show another place by then, whose draft it became as that screen went. It
     * comes back to the draft of its own place either way.
     */
    @Test
    public void a_text_refused_comes_back_to_the_field_only_on_a_screen_of_its_place()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                                                       "private void finish_group_text_send(")),
                                   "finalGroupMessageListActivityfield_screen=groupActivityFrom("
                                   + "ml_new_group_message.getContext());",
                                   "if((field_screen!=null)&&send_chat_id.equals(field_screen.chat_id())){"
                                   + "ml_new_group_message.setText(restored);",
                                   "}ChatDraftHelper.save_group_draft(send_chat_id,restored);");
    }

    /**
     * A topic renamed while its screen was away is told to the screen in front alone (ForumTopicScreens.heldChanged):
     * the screen reads its title again as it comes back, and does not keep the one its opener gave it (12.15).
     */
    @Test
    public void the_title_of_a_topic_renamed_while_its_screen_was_away_is_read_as_it_comes_back()
    {
        ChatPinsTest.assertInOrder(ChatPinsTest.body(source("GroupMessageListActivity.java"),
                                                     "protected void onResume()"),
                                   "MainActivity.group_message_list_activity = this;", "read_place_title();");
    }

    /** The first index at or after {@code from} that is not white space. */
    private static int skipBlanks(final String text, final int from)
    {
        int at = from;
        while ((at < text.length()) && Character.isWhitespace(text.charAt(at)))
        {
            at++;
        }
        return at;
    }
}
