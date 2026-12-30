package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (30.12.2026): a file sent to a group from its screen, or shared to it from another app, starts once.
 * add_outgoing_file starts its send itself (startTransferImmediately) once its row and its copy stand, and gives back
 * the handle of a file started. A second start after it sent a file of one packet a second time once the first had
 * gone: the guard of a send in flight holds only while it goes. A batch of the queue stages its files without a start
 * and starts each once (OutgoingAttachmentQueue).
 */
public class GroupFileStartsOnceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_file_attached_or_shared_to_a_group_starts_once()
    {
        final String group = bare(read(JAVA + "GroupMessageListActivity.java"));
        final String attach = body(group, "staticvoidadd_attachment_ngc(Contextc,Intentdata,Intentorig_intent,"
                                          + "Stringgroupid_local,booleanactivity_group_num,@NullablefinalStringtopic)");
        assertInOrder(attach, "\"add_outgoing_file:add_outgoing_file:thread_01\"",
                      "add_outgoing_file(c,send_group_id,data.getData().toString(),fileName_,data.getData(),0,false,"
                      + "activity_group_num,false,true,reply);",
                      "\"add_outgoing_file:add_outgoing_file:thread_02\"",
                      "add_outgoing_file(c,groupid_local,data.getData().toString(),fileName_,data.getData(),0,false,"
                      + "activity_group_num,false,true,into_topic);");
        assertEquals(2, occurrences(attach, "add_outgoing_file(c,"));
        assertEquals(0, occurrences(attach, "start_group_file_send_by_hash("));
        assertEquals(0, occurrences(attach, "send_group_file("));
        // add_outgoing_file starts it, once, after its row and its copy, and then gives back its handle.
        assertInOrder(body(group, "staticGroupOutgoingFileHandleadd_outgoing_file(Contextc,Stringgroupid,"
                                  + "Stringfilepath,Stringfilename,Uriuri,longfile_size_manual,booleanreal_file_path,"
                                  + "booleanupdate_message_view,booleanuse_file_size_manual,"
                                  + "finalbooleanstartTransferImmediately,"),
                      "if(startTransferImmediately){",
                      "HelperGroup.record_ngc_transfer_started(m.group_identifier,m.msg_id_hash);send_group_file(m);",
                      "returnnewGroupOutgoingFileHandle(");
        // The queue stages a batch without a start, and starts each file once.
        assertTrue(bare(read(JAVA + "OutgoingAttachmentQueue.java")).contains(
                "GroupMessageListActivity.add_attachment_from_uri(appContext,uri,groupId,activityPeer,false,reply)"));
    }

    /** How many times {@code part} stands in {@code text}. */
    private static int occurrences(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
