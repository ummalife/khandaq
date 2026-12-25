package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54 and 55): where a founder and a moderator manage the topics of
 * a group, and only while they are online in it: New topic in the menu of the list of topics while fewer than 100 are
 * held; Rename topic, and Close topic or Reopen topic as the topic is, in the menu of the screen of a topic and on a
 * long press on its row. The sheet of New topic: the field of the name, under it the row Icon, which opens the app's
 * list of emoji for one, taken when it is an icon, and No icon. Create opens the new topic over the list. Our event is
 * taken as toxcore takes its text, at once or from the queue of the group, never as it waits there.
 */
public class ForumTopicManageWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String source(final String file)
    {
        return ChatPinsTest.bare(BubbleTokens.read(TRIFA + file));
    }

    @Test
    public void new_topic_is_in_the_menu_of_the_list_while_we_manage_and_fewer_than_100_are_held()
    {
        final String list = BubbleTokens.read(TRIFA + "ForumTopicListActivity.java");
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(list, "public boolean onCreateOptionsMenu(final Menu menu)")),
                "menu.add(Menu.NONE,R.id.forum_topic_new,Menu.NONE,R.string.forum_topic_new);",
                "menu.add(Menu.NONE,R.id.forum_topic_show_as_messages,Menu.NONE,");
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(list, "public boolean onPrepareOptionsMenu(final Menu menu)")),
                "finalMenuItemnewTopic=menu.findItem(R.id.forum_topic_new);",
                "finalMap<String,ForumTopicListRules.Topic>held=ForumTopicScreens.heldIfRead(groupId);",
                "newTopic.setVisible(ForumTopicManage.weManage(groupId)&&(held!=null)"
                + "&&ForumTopicManage.opensMore(held.size()));");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "public boolean onOptionsItemSelected("))
                           .startsWith("{if((item.getItemId()==R.id.forum_topic_new)&&(groupId!=null))"
                                       + "{ForumTopicManage.askNew(this,groupId);returntrue;}"));
        // The menu follows what is held as the list reads it.
        final String show = "private void show(final ForumTopicScreens.ListRead read)";
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, show)).startsWith("{shown=read;invalidateOptionsMenu();"));
        // A long press on a topic's row.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(list, "public boolean onMenu(final View anchor, final AirModel"))
                           .startsWith("{returnForumTopicManage.rowMenu(ForumTopicListActivity.this,anchor,groupId,"
                                       + "ForumTopicScreens.placeOfEntry(entry.id));}"));
    }

    @Test
    public void rename_close_and_reopen_are_in_the_menu_of_a_topic_and_of_its_row_while_we_manage()
    {
        final String screen = BubbleTokens.read(TRIFA + "GroupMessageListActivity.java");
        final String create = "public boolean onCreateOptionsMenu(android.view.Menu menu)";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, create)),
                "R.string.forum_topic_show_as_messages).setCheckable(true).setChecked(true);}",
                "ForumTopicManage.addTopicItems(menu,forum_place);", "returnsuper.onCreateOptionsMenu(menu);");
        final String prepare = "public boolean onPrepareOptionsMenu(android.view.Menu menu)";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, prepare)),
                "ForumTopicManage.prepareTopicItems(menu,shown_group_id(),forum_place);",
                "returnsuper.onPrepareOptionsMenu(menu);");
        final String select = "public boolean onOptionsItemSelected(android.view.MenuItem";
        ChatPinsTest.assertInOrder(
                ChatPinsTest.bare(ChatPinsTest.body(screen, select)),
                "if(GroupChatOverflow.select(item.getItemId(),overflowHost)){returntrue;}",
                "if(ForumTopicManage.selected(this,item.getItemId(),shown_group_id(),forum_place)){returntrue;}",
                "if(item.getItemId()==R.id.forum_topic_show_as_messages)");
        final String manage = source("ForumTopicManage.java");
        // A topic's row: its items, Rename topic and Close topic while we manage, then its mute (ForumTopicMuteTest);
        // a row with none opens no menu.
        ChatPinsTest.assertInOrder(manage, "staticbooleanrowMenu(",
                                   "if(!rowItems(activity,menu.getMenu(),groupId,place)){returnfalse;}",
                                   "menu.setOnMenuItemClickListener(item->selected(activity,item.getItemId(),groupId,"
                                   + "place));", "menu.show();returntrue;");
        ChatPinsTest.assertInOrder(manage, "staticbooleanrowItems(",
                                   "if(weManage(groupId)){menu.add(Menu.NONE,R.id.forum_topic_rename,Menu.NONE,"
                                   + "R.string.forum_topic_rename);",
                                   "menu.add(Menu.NONE,R.id.forum_topic_close,Menu.NONE,closeWords(groupId,"
                                   + "place.topic));");
        ChatPinsTest.assertInOrder(manage, "staticvoidprepareTopicItems(",
                                   "finalbooleanmanages=(place.kind==ForumTopicPlace.Kind.TOPIC)&&weManage(groupId);",
                                   "rename.setVisible(manages);close.setVisible(manages);");
        assertTrue(manage.contains("return((held!=null)&&held.closed)?R.string.forum_topic_reopen"
                                   + ":R.string.forum_topic_close;"));
    }

    /**
     * Decision 9 (12.15): Rename keeps the icon held, one that another client gave of up to 64 bytes too
     * (ForumTopicScreensTest), unless another is chosen or No icon takes it off.
     */
    @Test
    public void a_rename_keeps_the_icon_held_of_up_to_64_bytes()
    {
        ChatPinsTest.assertInOrder(source("ForumTopicManage.java"), "privatestaticvoidask(",
                                   "finalString[]icon={\"\"};",
                                   "if(ForumTopicRules.iconOk(held.iconText())){icon[0]=held.iconText();}",
                                   "finalStringchosen=icon[0];");
    }

    @Test
    public void the_sheet_takes_a_title_and_one_emoji_that_is_an_icon_and_create_opens_the_topic()
    {
        final String manage = source("ForumTopicManage.java");
        ChatPinsTest.assertInOrder(manage, "privatestaticvoidask(",
                                   "name.setFilters(newInputFilter[]{newAirUtf8Limit("
                                   + "ForumTopicRules.TITLE_MAX_BYTES)});",
                                   "newAirSettingRow(context,activity.getString(R.string.forum_topic_icon),true);",
                                   "newAirSettingRow(context,activity.getString(R.string.forum_topic_no_icon),",
                                   "noIcon.setVisibility(icon[0].isEmpty()?View.GONE:View.VISIBLE);",
                                   "finalRunnablecheck=()->verb.setEnabled(title(name.getText())!=null);");
        // The app's list of emoji, for one that is an icon (rule 6).
        assertTrue(manage.contains("finalViewlist=AirReactionList.make(activity,emoji->{if(ForumTopicRules.iconOk"
                                   + "(emoji)){sheet.dismissThen(()->picked.picked(emoji));}});"));
        // Create: a new id, the event new, then the topic over the list, as its row opens it.
        ChatPinsTest.assertInOrder(manage, "privatestaticvoidcreate(",
                                   "if(!opensMore(held.size())){return;}",
                                   "finalStringtopicId=newId(RANDOM,held);",
                                   "if(!write(app,groupId,topicId,ForumTopicRules.OP_NEW,icon,title,null)){return;}",
                                   "activity.startActivity(ForumTopicScreens.placeIntent(activity,groupId,"
                                   + "ForumTopicPlace.ofTopic(topicId),title));");
        // Sent as a text of ours with no file, while we manage.
        ChatPinsTest.assertInOrder(manage, "staticbooleanwrite(", "if(!weManage(groupId)){",
                                   "MediaSendPreviewHelper.sendGroupCaption(context,groupId,eventText(context,topicId,"
                                   + "op,icon,title,held,System.currentTimeMillis()/1000L),0L,null);");
    }

    @Test
    public void our_event_is_taken_as_toxcore_takes_its_text_from_the_queue_never_as_it_waits()
    {
        ChatPinsTest.assertInOrder(source("HelperGroup.java"), "privatestaticvoidpending_part_went(",
                                   "AutoDeleteGroup.afterText(group_identifier,row.id);",
                                   "ForumTopics.ownTextWent(row);", "if(map!=null)",
                                   "update_group_message_in_list(sent.get(0));");
        ChatPinsTest.assertInOrder(source("ForumTopics.java"), "privatebooleantake(@NullablefinalGroupMessagem,"
                                                               + "finalbooleanwent)",
                                   "if(!went&&(m.direction==1)&&HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals("
                                   + "m.message_id_tox)){returnfalse;}",
                                   "finalStringgroupId=GroupPhotoBook.id(m.group_identifier);");
    }
}
