package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): where a reaction, a reply, a forward and a copy of a whole
 * take it by its first part, read from the source. A reaction of a member (HelperMessageReaction
 * .handleIncomingGroupReaction) stands on the row GroupWholeBook.standsOn gives, after the checks of the row it names
 * and before anything of that row is read; a whole made takes the reactions of its later parts (GroupWholeBook.theirs).
 * Reply on the row chosen (HelperReply.replyToSelectedGroupMessage), Forward (the row of a group of
 * FavoritesChatHelper.forwardText) and Copy of the rows chosen (HelperConference.copy_selected_group_messages) take
 * the message the row stands in, as the log shows it (GroupWholeShown.whole); Copy Text of the menu takes the row the
 * log shows (AirMessagePopup.openGroup).
 */
public class GroupWholeReactReplyInWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_reaction_of_a_member_stands_on_the_whole_and_a_whole_made_takes_those_of_its_parts()
    {
        final String reaction = bare(body(read(JAVA + "HelperMessageReaction.java"),
                                          "static void handleIncomingGroupReaction("));
        assertInOrder(reaction,
                      "if(gm==null){return;}",
                      "if(gm.private_message!=0){return;}gm=GroupWholeBook.standsOn(gm);"
                      + "finalStringactor=senderPubkey.toUpperCase(Locale.ENGLISH);finalStringoldJson=gm.reactions;",
                      "orma.updateGroupMessage().idEq(gm.id).reactions(newJson).execute();",
                      "ChatBadgeBook.groupReactionChanged(gm,ours,actor,");
        assertEquals("one standsOn", 2, reaction.split("GroupWholeBook\\.standsOn\\(", -1).length);
        final String theirs = bare(body(read(JAVA + "GroupWholeBook.java"), "static boolean theirs("));
        assertTrue(theirs.contains("oneMention(parts);oneReactions(parts);GroupWholeShown.changed(group,rows[0],true);"
                                   + "returntrue;}"));
    }

    @Test
    public void reply_and_forward_take_the_message_the_row_stands_in()
    {
        final String reply = bare(body(read(JAVA + "HelperReply.java"), "static void replyToSelectedGroupMessage("));
        assertTrue(reply.contains("finaljava.util.List<GroupMessage>rows=orma.selectFromGroupMessage().idEq(messageId)"
                                  + ".toList();if(!rows.isEmpty()){rows.set(0,GroupWholeShown.whole(rows.get(0)));"
                                  + "ChatReplyPreviewController.startReplyToGroupMessage(context,rows.get(0));}"));
        final String helper = read(JAVA + "FavoritesChatHelper.java");
        assertTrue(bare(body(helper, "static ForwardText forwardText("))
                           .contains(":groupRow(wire,orma.selectFromGroupMessage().idEq(id).get(0));"));
        assertTrue(bare(body(helper, "private static ForwardRow groupRow(final Context context, final GroupMessage"))
                           .contains("finalGroupMessagem=GroupWholeShown.whole(row);returngroupRow(context,m,"
                                     + "NameRules.withoutKeyTagIsolates(GroupMessageLayoutHelper.plainTextForMessage("
                                     + "context,m)));"));
    }

    @Test
    public void copy_of_the_rows_chosen_and_copy_text_of_the_menu_take_the_message_the_row_stands_in()
    {
        final String copy = bare(body(read(JAVA + "HelperConference.java"),
                                      "static void copy_selected_group_messages("));
        assertEquals("both reads", 3, copy.split(java.util.regex.Pattern.quote(
                "GroupMessageLayoutHelper.plainTextForMessage(c,GroupWholeShown.whole(orma.selectFromGroupMessage()"
                + ".idEq((Long)i.next()).get(0)))"), -1).length);
        assertTrue(bare(body(read(JAVA + "AirMessagePopup.java"), "static boolean openGroup("))
                           .contains("held.text=GroupMessageLayoutHelper.plainTextForMessage(context,m);"));
        assertTrue(bare(read(JAVA + "GroupMessageListActivity.java")).contains("AirMessagePopup.openGroup(context,v,"
                                                                              + "message_)"));
    }
}
