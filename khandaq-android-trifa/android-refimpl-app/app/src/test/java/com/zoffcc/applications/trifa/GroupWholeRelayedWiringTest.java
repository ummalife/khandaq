package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): where the maps of the history are wired, read from the source. A
 * map of the history (02 6E) comes to us alone: it is read after the check of the observers, a member a moderator
 * muted or kicked, and before the check of the size; on the group a map is the live one. Each row of the history (01
 * 02) makes the maps of its author look, right after the receive path handled it, stored or found here already; a
 * live text makes none look. A whole of the history is bound as a live one is, and notifies nothing: neither it nor
 * the book reads the mutes of the group or of its members, so a muted group puts its wholes together too. The app's
 * clock counts the sleep.
 */
public class GroupWholeRelayedWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void aMapOfTheHistoryComesToUsAloneAfterTheCheckOfTheObserversAndBeforeTheCheckOfTheSize()
    {
        final String main = read(JAVA + "MainActivity.java");
        final String own = bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method("));
        assertInOrder(own, "if(is_group_muted_or_kicked_peer(group_number,peer_id)){return;}",
                      "if(GroupWholeMap.isWholeMap(data,length)){GroupWholeRelayed.onPacket(group_number,peer_id,data,"
                      + "length);return;}",
                      "finallongheader=6+1+1;");
        assertEquals(1, count(bare(main), "GroupWholeRelayed.onPacket("));
        assertFalse(bare(body(main, "static void android_tox_callback_group_custom_packet_cb_method("))
                            .contains("GroupWholeRelayed"));
        assertTrue(bare(read(JAVA + "GroupWholeRelayed.java")).contains(
                "relayed(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),data,length,SystemClock"
                + ".elapsedRealtime());"));
    }

    @Test
    public void aRowOfTheHistoryMakesTheMapsOfItsAuthorLookRightAfterTheReceivePathHandledIt()
    {
        final String main = read(JAVA + "MainActivity.java");
        final String own = bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method("));
        assertInOrder(own, "elseif((data[6]==(byte)0x1)&&(data[7]==(byte)0x2)){",
                      "handle_incoming_sync_group_message(group_number,peer_id,data,length);GroupWholeRelayed"
                      + ".onHistoryRow(group_number,data,length);}}",
                      "elseif((data[6]==(byte)0x1)&&(data[7]==(byte)0x3)){");
        assertEquals(1, count(bare(main), "GroupWholeRelayed.onHistoryRow("));
        assertEquals("the map and the row", 2, count(bare(main), "GroupWholeRelayed."));
        assertTrue(bare(read(JAVA + "GroupWholeRelayed.java")).contains(
                "historyRow(HelperGroup.tox_group_by_groupnum__wrapper(groupNumber),data,length,SystemClock"
                + ".elapsedRealtime());"));
        // A live text makes none look.
        assertFalse(bare(body(read(JAVA + "HelperGroup.java"),
                              "static void android_tox_callback_group_message_cb_method_wrapper("))
                            .contains("GroupWholeRelayed"));
    }

    @Test
    public void aWholeOfTheHistoryIsBoundAsALiveOneAndNotifiesNothingWhateverTheMutes()
    {
        final String relayed = read(JAVA + "GroupWholeRelayed.java");
        assertTrue(bare(relayed).contains("returnGroupWholeBook.theirs(groupId,author,rows,words,map);"));
        assertTrue(bare(relayed).contains("!GroupWholeReceive.holds(m.id)"));
        for (final String file : new String[]{"GroupWholeRelayed.java", "GroupWholeBook.java"})
        {
            final String source = bare(read(JAVA + file));
            for (final String mute : new String[]{"notification_silent", "muted_until", "ChatMute",
                                                  "change_msg_notification", "HelperMsgNotification"})
            {
                assertFalse(file + " reads " + mute, source.contains(mute));
            }
        }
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
