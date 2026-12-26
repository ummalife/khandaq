package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): where a delete of a part of a whole takes the whole, read
 * from the source. A delete for everyone 0x42 of a member (HelperMessageDelete.handleIncomingGroupDelete) takes the
 * other parts after every check it makes, once its own row went: each as a delete of its author naming it, with the
 * same checks and its own tombstone. A delete here (deleteGroupMessageHere: the moderation and the end of a timer)
 * takes them once its row went too, each as a delete here; a part read before its whole went goes no second time,
 * though what is open on it, its files and its notification let it go first all the same. Delete for me and Delete
 * for everyone
 * (MainActivity.delete_selected_group_messages_asynchtask) take the other parts of each whole chosen with it.
 */
public class GroupWholeDeleteInWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_delete_of_a_member_takes_the_other_parts_after_every_check_once_its_row_went()
    {
        final String delete = bare(body(read(JAVA + "HelperMessageDelete.java"),
                                        "static void handleIncomingGroupDelete("));
        assertInOrder(delete,
                      "if(gm==null){GROUP_TOMBSTONES.recordUnseen(",
                      "if(!takesGroupDelete(gm,senderPubkey)){return;}",
                      "GROUP_TOMBSTONES.record(gm,GroupMessageTombstones.Origin.REMOTE,",
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();",
                      "AirRepository.onGroupMessageDeleted(groupIdentifier);",
                      "MainActivity.group_message_list_fragment.update_all_messages_async();}}catch(Exceptionignored){}"
                      + "for(finalGroupMessagepart:GroupWholeBook.takeApart(gm)){finalbyte[]naming="
                      + "buildGroupDeletePacket(part.message_id_tox,System.currentTimeMillis()/1000L);if(naming!=null)"
                      + "{handleIncomingGroupDelete(group_number,peer_id,naming,naming.length);}}}catch(Exceptione){");
        assertEquals("one takeApart", 2, delete.split("GroupWholeBook\\.takeApart\\(", -1).length);
    }

    @Test
    public void a_delete_here_takes_the_other_parts_once_its_row_went_and_a_part_gone_with_them_goes_no_second_time()
    {
        final String here = bare(body(read(JAVA + "HelperMessageDelete.java"), "static void deleteGroupMessageHere("));
        assertInOrder(here,
                      "if(gm==null||gm.group_identifier==null){return;}AutoDeleteOpen.groupMessageGone(gm);"
                      + "dropFilesAndNotification(gm);if(GroupWholeBook.wentWithItsWhole(gm)){return;}"
                      + "try{GROUP_TOMBSTONES.record(gm,GroupMessageTombstones.Origin.LOCAL,",
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();",
                      "post(AirPinnedMessageBar::refreshShown);}catch(Exceptionignored){}"
                      + "for(finalGroupMessagepart:GroupWholeBook.takeApart(gm)){deleteGroupMessageHere(part);}}");
        assertEquals("one takeApart", 2, here.split("GroupWholeBook\\.takeApart\\(", -1).length);
    }

    @Test
    public void delete_for_me_and_for_everyone_take_the_other_parts_of_each_whole_chosen()
    {
        final String task = bare(body(body(read(JAVA + "MainActivity.java"),
                                           "static class delete_selected_group_messages_asynchtask"),
                                      "protected String doInBackground(Void... voids)"));
        assertInOrder(task,
                      "{ids_snapshot.addAll(GroupWholeBook.otherPartIds(ids_snapshot));Collections.sort(ids_snapshot,",
                      "HelperMessageDelete.rememberDeletedGroupMessage(m_to_delete);",
                      "HelperMessageDelete.sendOwnGroupDelete(m_to_delete);",
                      "orma.deleteFromGroupMessage().idEq(message_id_to_delete).execute();");
        assertEquals("one otherPartIds", 2, task.split("GroupWholeBook\\.otherPartIds\\(", -1).length);
    }
}
