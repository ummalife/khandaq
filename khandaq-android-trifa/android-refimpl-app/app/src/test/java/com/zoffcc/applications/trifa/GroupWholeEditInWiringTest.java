package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 5): where an edit of a part of a whole of a member is wired,
 * read from the source. The path of an edit (HelperMessageEdit.handleIncomingGroupEdit) unbinds the whole of the row it
 * changes after every check it makes, once the row holds the new words and their edit is kept, and before the log
 * draws the row: the log read again for the whole reads the new words, and draws the row as a message of its own.
 */
public class GroupWholeEditInWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void an_edit_of_a_part_unbinds_its_whole_after_every_check_once_the_row_holds_its_words()
    {
        final String edit = bare(body(read(JAVA + "HelperMessageEdit.java"), "static void handleIncomingGroupEdit("));
        assertInOrder(edit,
                      "if(!GroupModeration.admitsLive(groupIdentifier,senderPubkey,GroupModerationRules.WHAT_EDIT,"
                      + "null)){return;}",
                      "if(gm==null||gm.direction!=0||gm.private_message!=0){",
                      "if(ForumTopicRules.readEvent(gm.text).event!=null){return;}",
                      "if(gm.edited&&editTs<gm.edited_timestamp){return;}",
                      "if(gm.edited&&editTs==gm.edited_timestamp&&newText.equals(gm.text)){return;}",
                      "update.execute();EditHistoryBook.keep(was,newText);",
                      "if(gm.whole_first>0L){GroupWholeBook.unbind(groupIdentifier,gm.whole_first);gm.whole_first=0L;"
                      + "gm.whole_index=0;}updateGroupMessageInUi(gm);");
        assertEquals("one unbind", 2, edit.split("GroupWholeBook\\.unbind\\(", -1).length);
    }
}
