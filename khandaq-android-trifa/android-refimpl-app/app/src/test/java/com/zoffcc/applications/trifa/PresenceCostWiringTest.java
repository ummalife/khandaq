package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, PWR-02): the wiring of what presence costs, read from the sources with their comments left out,
 * as the other wiring tests do: the screens need an activity and toxcore. GroupPresenceCostTest,
 * GroupHeaderTickCostTest and CoalescedReadTest count the work itself.
 */
public class PresenceCostWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_header_of_a_group_is_read_one_at_a_time_and_a_tick_looks_first()
    {
        final String activity = code("GroupMessageListActivity.java");
        final String set = ChatPinsTest.bare(ChatPinsTest.body(activity, "void set_peer_count_header()"));
        assertFalse(set, set.contains("Thread"));
        assertTrue(set, set.endsWith("header_reads.request(true);}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(activity, "private void tick_peer_count_header()"))
                           .equals("{header_reads.request(false);}"));
        assertTrue(ChatPinsTest.bare(activity).contains(
                "privatefinalCoalescedReadheader_reads=newCoalescedRead(this::read_peer_count_header);"));
        final String read = ChatPinsTest.bare(ChatPinsTest.body(activity, "private void read_peer_count_header("));
        assertTrue(read.contains("AirGroupPanel.readIfChanged(header_look,group_id,whole,System.currentTimeMillis());"));
        assertTrue(read.contains("if(snapshot!=null&&main_handler_s!=null){main_handler_s.post(()->panel.show(snapshot));}"));

        // The tick of the open conversation, and every event, through them.
        final String tick = ChatPinsTest.bare(ChatPinsTest.body(activity, "private void start_group_connect_header_refresh()"));
        assertTrue(tick.contains("publicvoidrun(){tick_peer_count_header();"));
        assertFalse(tick.contains("set_peer_count_header();"));
        final String update = ChatPinsTest.bare(ChatPinsTest.body(activity, "synchronized void update_group_all_users()"));
        assertFalse(update.contains("Thread"));
        assertTrue(update.contains("group_handler.postDelayed(update_group_all_users_later,wait_ms+2);"));
    }

    @Test
    public void the_group_dossier_polls_with_a_look()
    {
        final String dossier = code("AirGroupDossierActivity.java");
        final String bare = ChatPinsTest.bare(dossier);
        assertTrue(bare.contains("publicvoidrun(){refresh(false);main.postDelayed(this,POLL_MS);}"));
        final String refresh = ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void refresh(final boolean whole)"));
        assertTrue(refresh.contains("if(!look.readWhole(id,whole,System.currentTimeMillis())){return;}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "private void refresh()")).equals("{refresh(true);}"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(dossier, "static void groupChanged(final String groupIdentifier)"))
                           .equals("{readAgainIfShown(groupIdentifier);}"));

        // What the look does not see is told: a member's name and role, the group's title.
        final String main = code("MainActivity.java");
        for (final String callback : new String[]{"static void android_tox_callback_group_peer_name_cb_method(",
                                                  "static void android_tox_callback_group_moderation_cb_method(",
                                                  "static void android_tox_callback_group_topic_cb_method("})
        {
            final String body = ChatPinsTest.bare(ChatPinsTest.body(main, callback));
            assertTrue(callback, body.contains("AirGroupDossierActivity.groupChanged("));
        }
    }

    @Test
    public void a_walk_over_the_peers_hands_each_its_number()
    {
        final String group = code("HelperGroup.java");
        final String sync = ChatPinsTest.bare(ChatPinsTest.body(group, "static void sync_group_peers_from_tox_to_db("));
        assertTrue(sync.contains("ensure_group_peer_recorded(group_identifier,group_number,pubkey,null,peer);"));
        final String saved = ChatPinsTest.bare(ChatPinsTest.body(group, "private static void sync_saved_group_peers_to_db("));
        assertTrue(saved.contains(
                "ensure_group_peer_recorded(group_identifier,group_number,pubkey,null,GROUP_PEER_NOT_LISTED);"));
        final String join = ChatPinsTest.bare(ChatPinsTest.body(group, "static void record_group_peer_on_join("));
        assertTrue(join.contains("ensure_group_peer_recorded(group_identifier,group_number,group_peer_pubkey,null,peer_id);"));
        final String ensure = ChatPinsTest.bare(ChatPinsTest.body(group, "final long peer_number)"));
        // A row with its name: nothing from toxcore; the number is looked for only when the caller has none.
        final int named = ensure.indexOf("if(existing!=null&&!TextUtils.isEmpty(existing.peer_name)){return;}");
        final int look = ensure.indexOf(
                "if(peer_num==GROUP_PEER_NUMBER_UNKNOWN){peer_num=get_group_peernum_from_peer_pubkey(");
        assertTrue(named >= 0);
        assertTrue(look > named);
        for (int at = ensure.indexOf("get_group_peernum_from_peer_pubkey("); at >= 0;
             at = ensure.indexOf("get_group_peernum_from_peer_pubkey(", at + 1))
        {
            assertTrue(ensure.substring(Math.max(0, at - 80), at).contains("==GROUP_PEER_NUMBER_UNKNOWN"));
        }
        assertFalse(ensure.contains("tox_group_peer_get_raw_name(group_identifier,peer_pubkey,-1L)"));
        assertFalse(ensure.contains("tox_group_peer_get_name__wrapper("));
    }

    @Test
    public void a_contacts_status_reads_the_hidden_lists_only_while_one_is_shown()
    {
        final String helper = ChatPinsTest.bare(ChatPinsTest.body(code("HelperGeneric.java"),
                                                                   "public static void update_friend_connection_status_helper("));
        assertFalse(helper.contains("add_all_friends_clear_wrapper("));
        assertEquals(2, count(helper, "HelperFriend.friend_presence_changed_in_lists();"));
        final String lists = ChatPinsTest.bare(ChatPinsTest.body(code("HelperFriend.java"),
                                                                  "static void friend_presence_changed_in_lists()"));
        assertTrue(lists.startsWith("{if(is_list_shown(MainActivity.friend_list_fragment)"
                                    + "||is_list_shown(MainActivity.contacts_list_fragment)){add_all_friends_clear_wrapper(0);return;}"));
        // KHANDAQ (PRS-03): a report Air's first seconds online wait for; it builds the list as any change does.
        assertTrue(lists.endsWith("AirRepository.presenceReported();}"));
        final String reported = ChatPinsTest.bare(ChatPinsTest.body(code("AirRepository.java"),
                                                                     "static void presenceReported()"));
        assertEquals("{OWN_NODE_SHOWN.presenceChanged(SystemClock.elapsedRealtime());requestRefresh();}", reported);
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
