package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): where a serve of the history sends the map of a whole, read from
 * the source. The 130 minutes and their long part are one serve, with one set of the wholes whose map it tried; a new
 * member's session is another. In both the map goes right before all that goes with the row it is tried at: in the
 * 130 minutes and the long part right before the row's end (02 68) and signed copy (02 02), in a session before the
 * records (02 53) of the files due before the row too, and a map toxcore refused ten times over ends the session as a
 * row does (docs/DESIGN-history-new-members.md rule 23). A serve of maps is made in those two serves alone, which
 * serve a public group alone, or a group its founder made Visible to a new member (rule 14), and to the member that
 * asked: the map goes where the rows go.
 */
public class GroupWholeServeWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String SERVE_130 = "static void sync_group_message_history(final long group_number, "
                                            + "final long peer_id, final long long_since)";

    @Test
    public void theRecentRowsAndTheLongPartShareOneServeOfMapsTriedRightBeforeTheEndOfARow()
    {
        final String serve = bare(body(read(JAVA + "HelperGroup.java"), SERVE_130));
        // Behind the rule of the history and the check of ourselves, as the rows (GroupHistoryPrivacyTest).
        assertInOrder(serve, "if(!NgcHistoryPrivacy.servesRecent(group_number)){", "if(res==peer_id){",
                      "finalGroupFileRecordServer.Planfile_records=GroupFileRecordServer.ofServe(group_identifier,"
                      + "peer_pubkey,rows_of_serve,long_part.files,packet->GroupFileRecordServer.toMember("
                      + "group_identifier,peer_pubkey,packet));",
                      "finalGroupWholeRelayed.Servewholes=newGroupWholeRelayed.Serve(group_identifier,packet->"
                      + "GroupFileRecordServer.toMember(group_identifier,peer_pubkey,packet));",
                      "while(serves_recent&&i1.hasNext()){",
                      "if(!NgcHistoryServeLedger.shouldSend(ledger_serve,gm.message_id_tox,gm.tox_group_peer_pubkey,"
                      + "confirmed_by)){continue;}wholes.before(gm);AutoDeleteGroup.beforeServe(group_identifier,"
                      + "peer_pubkey,gm);finalbooleansigned_copy_not_sent=",
                      "for(finalGroupMessagegm:long_part.rows){",
                      "if(file_records.has(gm)){AutoDeleteGroup.beforeServe(group_identifier,peer_pubkey,gm);"
                      + "file_records.send(gm);}continue;}wholes.before(gm);AutoDeleteGroup.beforeServe("
                      + "group_identifier,peer_pubkey,gm);if(NgcSignedHistory.sendSignedTextTo(");
        assertEquals(1, count(serve, "newGroupWholeRelayed.Serve("));
        assertEquals("before a text of the 130 minutes and one of the long part", 2, count(serve, "wholes.before("));
    }

    @Test
    public void aNewMembersSessionTriesTheMapBeforeTheRecordsOfItsRowAndStopsWhenItIsRefused()
    {
        final String serve = bare(body(read(JAVA + "NewMemberHistoryServer.java"), "private static void serve("));
        assertInOrder(serve,
                      "finalGroupFileRecordServer.Planrecords=GroupFileRecordServer.ofSession(groupId,asker,window,"
                      + "packet->send(groupId,asker,packet));",
                      "finalGroupWholeRelayed.Servewholes=newGroupWholeRelayed.Serve(groupId,packet->{pause(50,50);"
                      + "returnsend(groupId,asker,packet);});",
                      "for(finalNewMemberHistory.Pickpick:selection.send){if(HelperGroup"
                      + ".get_group_peernum_from_peer_pubkey(groupId,asker)<0){return;}if(!wholes.before("
                      + "(GroupMessage)pick.row.tag)){status=NewMemberHistory.STATUS_STOPPED;break;}"
                      + "finalGroupMessagegm=(GroupMessage)pick.row.tag;finalintbefore=sendRecords(groupId,asker,"
                      + "records,records.due(gm));");
        assertEquals(1, count(serve, "newGroupWholeRelayed.Serve("));
        assertEquals(1, count(serve, "wholes.before("));
    }

    @Test
    public void theMapOfTheHistoryGoesFromTheTwoServesAlone()
    {
        int serves = 0;
        int files = 0;
        for (final File f : sources())
        {
            files++;
            final String name = f.getName();
            final String code = bare(read(JAVA + name));
            final int made = count(code, "newGroupWholeRelayed.Serve(");
            assertTrue(name, made == 0 || name.equals("HelperGroup.java")
                             || name.equals("NewMemberHistoryServer.java"));
            serves += made;
            if (!name.equals("GroupWholeRelayed.java"))
            {
                assertFalse(name, code.contains("GroupWholeRelayed.packet(")
                                  || code.contains("GroupWholeRelayed.served("));
            }
        }
        assertTrue(files > 100);
        assertEquals("the serve of the 130 minutes and a new member's session", 2, serves);
        // In GroupWholeRelayed the map is written for a serve alone: its definition and one call.
        final String relayed = bare(read(JAVA + "GroupWholeRelayed.java"));
        assertEquals(2, count(relayed, "packet("));
        assertEquals(1, count(relayed, "returnpacket(entry.map,"));
    }

    @Test
    public void theServeStillReadsItsTwoQueriesOfRowsAndAWholeIsReadOnlyWhenTheBookKeepsIt()
    {
        // GroupPrivateMessagesTest takes the first query after the rows of the serve for the long part's: the serve
        // reads two as before, the 130 minutes' and the long part's; GroupWholeRelayed reads the parts of a whole.
        final String serve = bare(body(read(JAVA + "HelperGroup.java"), SERVE_130));
        assertEquals(2, count(serve, "orma.selectFromGroupMessage()"));
        final String served = bare(body(read(JAVA + "GroupWholeRelayed.java"), "static byte[] served("));
        assertInOrder(served, "finalGroupWholeBook.Entryentry=GroupWholeBook.of(first);if(entry==null){returnnull;}",
                      "TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId.toLowerCase("
                      + "Locale.ROOT)).whole_firstEq(first).toList()");
        assertEquals(1, count(served, "selectFromGroupMessage()"));
    }

    private static File[] sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + JAVA);
            if (dir.isDirectory())
            {
                final File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
                assertNotNull(files);
                return files;
            }
        }
        throw new AssertionError("no sources");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }
}
