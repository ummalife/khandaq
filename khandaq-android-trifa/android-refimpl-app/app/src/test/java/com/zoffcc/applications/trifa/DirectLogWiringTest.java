package com.zoffcc.applications.trifa;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): a text from the person whose chat is open is looked for in the log of the chat, and the log is
 * read again only when it lacks one (DirectLogCheck, DirectLogCheckTest). Here: what the log holds, as its list holds
 * it, and the wiring of a text that comes, from the sources with their comments left out.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DirectLogWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_log_holds_its_rows_by_their_id_and_a_chat_with_no_list_yet_holds_all()
    {
        final MessagelistAdapter log = new MessagelistAdapter(ApplicationProvider.getApplicationContext(),
                                                              new ArrayList<>());
        for (long id = 1; id <= 3; id++)
        {
            final Message m = new Message();
            m.id = id;
            m.text = "Words " + id;
            log.add_item(m);
        }
        assertTrue(log.holds_all(new HashSet<>(Arrays.asList(1L, 3L))));
        assertTrue(log.holds_all(new HashSet<>()));
        assertFalse(log.holds_all(new HashSet<>(Arrays.asList(3L, 4L))));
        assertFalse(log.holds_all(new HashSet<>(Collections.singletonList(0L))));
        // A chat whose list is not made yet reads its whole log when it is.
        assertTrue(new MessageListFragment().log_holds_all(new HashSet<>(Collections.singletonList(4L))));
    }

    @Test
    public void a_text_that_comes_is_looked_for_in_the_log_and_reads_it_again_only_through_the_check()
    {
        final String generic = code("HelperGeneric.java");
        final String signature = "static void schedule_dm_chat_refresh_for_friend(final String friend_pubkey, "
                                 + "final long row_id)";
        final String schedule = ChatPinsTest.bare(ChatPinsTest.body(generic, signature));
        assertEquals("{if((friend_pubkey==null)||(friend_pubkey.length()<2)){return;}"
                     + "direct_log_check.came(friend_pubkey,row_id);}", schedule);
        // The text's row, once it is stored: a row that was not stored returned before.
        final String receive = ChatPinsTest.bare(ChatPinsTest.body(generic, "static void receive_incoming_message("));
        final int stored = receive.indexOf("if(db_result==-1){");
        final int looked = receive.indexOf("schedule_dm_chat_refresh_for_friend(m.tox_friendpubkey,db_result);");
        assertTrue(stored > 0 && looked > stored);
        // Its one call, and the method itself.
        assertEquals(2, count(ChatPinsTest.bare(generic), "schedule_dm_chat_refresh_for_friend("));
        // What the check asks of the chat on the screen: its log, and a read of it with what is unread.
        final String field = "private static final DirectLogCheck direct_log_check = new DirectLogCheck(";
        final int at = generic.indexOf(field);
        assertTrue(at > 0);
        assertEquals("privatestaticfinalDirectLogCheckdirect_log_check=newDirectLogCheck("
                     + "android.os.SystemClock::uptimeMillis,"
                     + "(run,delay_ms)->(main_handler_s!=null)&&main_handler_s.postDelayed(run,delay_ms),"
                     + "newDirectLogCheck.Chat()", ChatPinsTest.bare(generic.substring(at, generic.indexOf('{', at))));
        final String chat = ChatPinsTest.bare(ChatPinsTest.body(generic, field));
        assertTrue(chat.contains("return(list==null)||list.log_holds_all(rows);"));
        assertTrue(chat.contains("MainActivity.message_list_fragment.update_all_messages_async(false,false,true);"));
        final String holds = ChatPinsTest.bare(ChatPinsTest.body(code("MessageListFragment.java"),
                                                                  "boolean log_holds_all(final Set<Long> rows)"));
        assertEquals("{finalMessagelistAdaptershown=adapter;return(shown==null)||shown.holds_all(rows);}", holds);
    }

    private static String code(final String name)
    {
        return ChatPinsTest.read(JAVA + name);
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}
