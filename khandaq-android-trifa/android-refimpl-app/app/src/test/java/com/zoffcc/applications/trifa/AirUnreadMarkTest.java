package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (testers' ideas, 0.2.67): a chat or a group opened with unread messages opens at the first of them,
 * under "Unread messages" (AirUnreadMark). What was unread is read before the chat clears it, the first row of
 * the log among it carries the mark, and the mark stays there until the chat is left. Back in the chat, the mark is
 * over the first message that came meanwhile (01.12.2026, inbox #104); the letters are those of
 * tools/absence/absence_vectors.json, which names these tests.
 */
public class AirUnreadMarkTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    /** When the message 0 of a log was received; each comes a second after the one before. */
    private static final long T = 1_700_000_000_000L;
    private static final long SECOND = 1_000L;
    private static final long HOUR = 3_600L * SECOND;

    /** A log showing these message ids, in this order; of others, but for those that are ours. */
    private static final class Log implements AirUnreadMark.Rows, AirUnreadMark.Entries
    {
        long[] ids;
        final Set<Long> ours = new HashSet<>();

        Log(final long... ids)
        {
            this.ids = ids;
        }

        @Override
        public List<AirAbsence.Row> after(final long lastRow)
        {
            final List<AirAbsence.Row> came = new ArrayList<>();
            for (final long id : ids)
            {
                if (id > lastRow)
                {
                    came.add(new AirAbsence.Row(id, T + id * SECOND, !ours.contains(id), id));
                }
            }
            return came;
        }

        @Override
        public long idAt(final int position)
        {
            return (position >= 0 && position < ids.length) ? ids[position] : AirUnreadMark.NONE;
        }
    }

    private static Set<Long> ids(final Long... ids)
    {
        return new HashSet<>(Arrays.asList(ids));
    }

    @Test
    public void the_first_row_of_the_log_among_the_unread_carries_the_mark()
    {
        // A group sorts its log by the later of sent and received: the unread row with the lowest id need not be
        // the first one shown.
        final Log log = new Log(10, 11, 15, 12, 16);
        assertEquals(2, AirUnreadMark.firstUnreadPosition(log, 5, ids(12L, 15L, 16L)));
        // Rows the log leaves out (hidden system lines, a filter) are no place for the mark.
        assertEquals(-1, AirUnreadMark.firstUnreadPosition(log, 5, ids(99L)));
        assertEquals(-1, AirUnreadMark.firstUnreadPosition(log, 5, ids()));
        assertEquals(-1, AirUnreadMark.firstUnreadPosition(log, 2, ids(15L)));
        assertEquals(-1, AirUnreadMark.firstUnreadPosition(null, 5, ids(15L)));
    }

    @Test
    public void the_mark_is_placed_once_and_stays_until_the_chat_is_left()
    {
        final Log log = new Log(1, 2, 3, 4);
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.capture(ids(3L, 4L));
        assertEquals(2, mark.resolve(4));
        assertEquals(3L, mark.anchorId());
        // Taken once: a second load of the log does not open the chat there again.
        assertEquals(-1, mark.resolve(4));

        // Messages that come in while the chat is open do not move it.
        log.ids = new long[]{1, 2, 3, 4, 5, 6};
        mark.capture(ids(5L, 6L));
        assertEquals(-1, mark.resolve(6));
        assertEquals(3L, mark.anchorId());
    }

    @Test
    public void a_chat_with_nothing_unread_has_no_mark_until_there_is_some()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.capture(ids());
        mark.capture(null);
        assertEquals(-1, mark.resolve(3));
        assertEquals(AirUnreadMark.NONE, mark.anchorId());

        // Messages that came before it is in front for the first time: those are what is unread now.
        log.ids = new long[]{1, 2, 3, 7, 8};
        mark.capture(ids(7L, 8L));
        assertEquals(3, mark.resolve(5));
        assertEquals(7L, mark.anchorId());
    }

    @Test
    public void unread_rows_the_log_does_not_show_leave_no_mark()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.capture(ids(40L));
        assertEquals(-1, mark.resolve(3));
        assertEquals(AirUnreadMark.NONE, mark.anchorId());
    }

    /** The chat, whose log ends with the message 3, left there and then, at its end or not. */
    private static AirUnreadMark leftAfterThree(final Log log, final boolean atEnd)
    {
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.left(3, atEnd, T + 3 * SECOND + 500, HOUR);
        return mark;
    }

    @Test
    public void vector_a_back_in_the_chat_its_log_goes_to_the_first_that_came()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, true);
        log.ids = new long[]{1, 2, 3, 4, 5, 6};
        // Away, nothing is marked; what was unread is the absence's to say.
        assertEquals(-1, mark.resolveAbsence(6, T + HOUR));
        mark.capture(ids(5L, 6L));
        mark.back(T + HOUR, HOUR, false);
        assertEquals(-1, mark.resolve(6));
        assertEquals(3, mark.resolveAbsence(6, T + HOUR));
        assertEquals(4L, mark.anchorId());

        // Once: a later load of the log does not go there again, and what comes then is seen as it comes.
        log.ids = new long[]{1, 2, 3, 4, 5, 6, 7};
        assertEquals(-1, mark.resolveAbsence(7, T + HOUR + SECOND));
        assertEquals(4L, mark.anchorId());
    }

    @Test
    public void vector_b_the_log_of_a_person_who_reads_further_up_stays()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, false);
        log.ids = new long[]{1, 2, 3, 4, 5, 6};
        mark.back(T + HOUR, HOUR, false);
        assertEquals(-1, mark.resolveAbsence(6, T + HOUR));
        assertEquals(4L, mark.anchorId());
    }

    @Test
    public void vector_f_a_second_absence_moves_the_mark()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, true);
        log.ids = new long[]{1, 2, 3, 4};
        mark.back(T + HOUR, HOUR, false);
        assertEquals(3, mark.resolveAbsence(4, T + HOUR));
        assertEquals(4L, mark.anchorId());

        mark.left(4, true, T + 4 * SECOND + 500, HOUR);
        log.ids = new long[]{1, 2, 3, 4, 5, 6};
        mark.back(T + 2 * HOUR, HOUR, false);
        assertEquals(4, mark.resolveAbsence(6, T + 2 * HOUR));
        assertEquals(5L, mark.anchorId());
    }

    @Test
    public void vector_g_one_of_ours_leaves_the_mark_where_it_is()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, true);
        log.ids = new long[]{1, 2, 3, 4, 5};
        mark.back(T + HOUR, HOUR, false);
        assertEquals(3, mark.resolveAbsence(5, T + HOUR));
        log.ids = new long[]{1, 2, 3, 4, 5, 6};
        log.ours.add(6L);
        assertEquals(-1, mark.resolveAbsence(6, T + HOUR + 10 * SECOND));
        assertEquals(4L, mark.anchorId());
    }

    @Test
    public void vectors_d_h_and_k_with_nothing_from_others_the_mark_stays()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.capture(ids(2L, 3L));
        assertEquals(1, mark.resolve(3));
        for (int i = 1; i <= 2; i++)
        {
            mark.left(3, true, T + 3 * SECOND + 500, HOUR);
            mark.back(T + i * HOUR, HOUR, false);
            assertEquals(-1, mark.resolveAbsence(3, T + i * HOUR));
            assertEquals(2L, mark.anchorId());
        }
        mark.left(3, true, T + 3 * SECOND + 500, HOUR);
        log.ids = new long[]{1, 2, 3, 4};
        log.ours.add(4L);
        mark.back(T + 3 * HOUR, HOUR, false);
        assertEquals(-1, mark.resolveAbsence(4, T + 3 * HOUR));
        assertEquals(2L, mark.anchorId());
    }

    @Test
    public void vector_i_left_with_a_search_in_it_the_chat_marks_nothing()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, true);
        mark.left(null, false, true);
        log.ids = new long[]{1, 2, 3, 4};
        mark.back(T + HOUR, HOUR, true);
        assertEquals(-1, mark.resolveAbsence(4, T + HOUR));
        assertEquals(AirUnreadMark.NONE, mark.anchorId());
    }

    @Test
    public void vector_j_what_was_unread_as_the_chat_opened_comes_first()
    {
        // Left before its log came.
        final Log log = new Log();
        final AirUnreadMark mark = new AirUnreadMark(log, log);
        mark.capture(ids(2L, 3L));
        mark.left(0, true, T + 3 * SECOND + 500, HOUR);
        log.ids = new long[]{1, 2, 3, 4};
        mark.back(T + HOUR, HOUR, true);
        assertEquals(1, mark.resolve(4));
        assertEquals(2L, mark.anchorId());
        assertEquals(-1, mark.resolveAbsence(4, T + HOUR));
        assertEquals(2L, mark.anchorId());
    }

    @Test
    public void vectors_n_o_and_p_what_was_missed_comes_under_the_mark()
    {
        final Log log = new Log(1, 2, 3);
        final long back = T + 3 * SECOND + 500;
        final AirUnreadMark mark = leftAfterThree(log, true);
        mark.back(back, HOUR, true);
        assertEquals(-1, mark.resolveAbsence(3, back));
        // One after another, they take the mark and the log rests there.
        log.ids = new long[]{1, 2, 3, 4};
        assertEquals(3, mark.resolveAbsence(4, back + SECOND));
        assertEquals(4L, mark.anchorId());
        log.ids = new long[]{1, 2, 3, 4, 5};
        assertEquals(3, mark.resolveAbsence(5, back + 2 * SECOND));
        assertEquals(4L, mark.anchorId());
        // Half a minute later, or once the person is at work, the log follows what comes; the mark stays.
        assertEquals(-1, mark.resolveAbsence(5, back + 31 * SECOND));
        mark.touched();
        assertEquals(-1, mark.resolveAbsence(5, back + 3 * SECOND));
        assertEquals(4L, mark.anchorId());

        // With nothing marked by then, nothing is marked any more.
        final Log quiet = new Log(1, 2, 3);
        final AirUnreadMark late = leftAfterThree(quiet, true);
        late.back(back, HOUR, true);
        assertEquals(-1, late.resolveAbsence(3, back));
        quiet.ids = new long[]{1, 2, 3, 34};
        assertEquals(-1, late.resolveAbsence(4, back + 31 * SECOND));
        late.touched();
        assertEquals(-1, late.resolveAbsence(4, back + SECOND));
        assertEquals(AirUnreadMark.NONE, late.anchorId());
    }

    /** The log is read off the main thread, and the person may have taken it before it came. */
    @Test
    public void vector_p_a_touch_before_the_first_load_leaves_the_log_where_it_is()
    {
        final Log log = new Log(1, 2, 3);
        final AirUnreadMark mark = leftAfterThree(log, true);
        log.ids = new long[]{1, 2, 3, 4, 5};
        mark.back(T + HOUR, HOUR, true);
        mark.touched();
        assertEquals("the log stays", -1, mark.resolveAbsence(5, T + HOUR));
        assertEquals("the mark is put all the same", 4L, mark.anchorId());
    }

    /** Between the scroll to the row and the layout that brings it in, the person may have taken the log. */
    @Test
    public void vector_p_a_touch_as_the_log_goes_to_the_mark_leaves_it_there()
    {
        final String open = method(read(JAVA + "AirUnreadMark.java"), "private void openAt(");
        final int guard = open.indexOf("if ((top != target) && ((absence == null) || !absence.touched))");
        assertTrue(guard > open.indexOf("public void onGlobalLayout()"));
        assertTrue(open.indexOf("list.scrollBy(0, top - target);") > guard);
        assertEquals("nothing else moves it", open.indexOf("scrollBy("), open.lastIndexOf("scrollBy("));
    }

    @Test
    public void a_chat_tells_its_mark_that_it_is_left_back_and_worked_in()
    {
        final String[][] chats = {
                // KHANDAQ (MSG-13): a search leaves the log whole; the files alone leave messages out.
                // KHANDAQ (ANR, 16.12.2026): a chat's resume reads what is unread with the log, on the load's worker.
                {"MessageListFragment.java", "MessageListActivity.java", "!show_only_files",
                 "update_all_messages_async(true, false, true);", "synchronized void add_message(final Message m, "},
                // KHANDAQ (ANR, 16.12.2026): a group's resume reads what is unread with the log, on the load's worker.
                {"GroupMessageListFragment.java", "GroupMessageListActivity.java",
                 "!group_show_only_files", "update_all_messages_async(true);",
                 "synchronized void add_message(final GroupMessage m)"},
        };
        for (final String[] chat : chats)
        {
            final String fragment = read(JAVA + chat[0]);
            assertTrue(chat[0], method(fragment, "public View onCreateView(").contains("}, this::rows_after);"));
            assertTrue(chat[0], method(fragment, "public void onPause()")
                                        .contains("unread_mark.left(listingsView, " + chat[2] + ", is_at_bottom);"));
            final String resumed = method(fragment, "public void onResume()");
            final int back = resumed.indexOf("unread_mark.back();");
            assertTrue(chat[0], back > resumed.indexOf("capture_unread("));
            assertTrue(chat[0], resumed.indexOf(chat[3]) > back);
            // Counted by the receipt, as is_new is set; an album where it stands; no line of the app.
            final String came = method(fragment, "private List<AirAbsence.Row> rows_after(final long last_row)");
            assertTrue(chat[0], came.contains("new AirAbsence.Row(m.id, m.rcvd_timestamp, "));
            assertTrue(chat[0], came.contains("m.direction == 0"));
            assertTrue(chat[0], came.contains("(album == null) ? m.id : album.anchor"));
            assertEquals(chat[0], chat[0].startsWith("Group"),
                         came.contains("!TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey)"));
            final String added = method(fragment, chat[4]);
            final int follow = added.indexOf("unread_mark.follow(listingsView, ");
            assertTrue(chat[0], follow > added.indexOf("adapter.add_item(m);"));
            assertTrue(chat[0], added.indexOf("listingsView.scrollToPosition(") > follow);
            assertTrue(chat[0], method(fragment, "public void onScrollStateChanged(")
                                        .contains("unread_mark.touched();"));
            assertTrue(chat[1], method(read(JAVA + chat[1]), "public void onUserInteraction()")
                                        .contains("AirUnreadMark.personAtWork();"));
        }
        assertTrue(method(read(JAVA + "ChatInputBarHelper.java"), "static void bindMicSendTextWatcher(")
                           .contains("AirUnreadMark.personAtWork();"));
    }

    @Test
    public void the_opened_row_stands_in_the_middle_or_its_mark_at_the_top()
    {
        assertEquals(400, AirUnreadMark.openedTop(1000, 200));
        assertEquals(0, AirUnreadMark.openedTop(1000, 1000));
        // A row taller than the log keeps its mark and its start in view.
        assertEquals(0, AirUnreadMark.openedTop(1000, 1600));
        assertEquals(0, AirUnreadMark.openedTop(0, 40));
    }

    @Test
    public void what_was_unread_is_read_before_each_reset_of_a_conversation()
    {
        final String fragment = read(JAVA + "MessageListFragment.java");
        // KHANDAQ (ANR, 16.12.2026): read as the chat comes to the front, with the log, on the load's worker
        // (read_front): what is unread first, then the one reset; never on the main thread.
        final String front = method(fragment, "private Set<Long> read_front()");
        final int read = front.indexOf("AirUnreadMark.unreadOfFriend(fpk)");
        final int reset = front.indexOf("is_new(");
        assertTrue(read > 0 && reset > read);
        assertEquals("one reset", reset, front.lastIndexOf("is_new("));
        // The plain log only: not the files of the chat. KHANDAQ (MSG-13): a search leaves the log whole.
        assertTrue(front.contains("show_only_files ? null : AirUnreadMark.unreadOfFriend(fpk)"));
        assertFalse(front.contains("search_messages_text"));
        for (final String method : new String[]{"public View onCreateView(", "public void onResume()"})
        {
            assertFalse(method, method(fragment, method).contains("is_new("));
            assertFalse(method, method(fragment, method).contains("unreadOfFriend("));
        }
        assertTrue(method(fragment, "public void onResume()")
                           .contains("update_all_messages_async(true, false, true);"));
        final String created = method(fragment, "public View onCreateView(");
        assertTrue(created.contains("unread_mark.restore(savedInstanceState, query_friend_pubkey());"));
        assertTrue(created.contains("listingsView.addItemDecoration(unread_mark);"));
        // The chat opens there after the load, and the jump button below turns ink as for new messages under it.
        final String load = method(fragment, "void update_all_messages_async(final boolean from_resume_fragment, "
                                             + "final boolean scroll_to_end_if_at_bottom,");
        final int unread = load.indexOf("final Set<Long> unread_ids = unread ? read_front() : null;");
        assertTrue(unread > 0 && unread < load.indexOf("ml = get_messages();"));
        // What was unread goes to the mark also from a load a newer one takes the place of: its flags are cleared.
        final int captured = load.indexOf("unread_mark.capture(unread_ids);");
        assertTrue(captured > 0 && captured < load.indexOf("if (loadGen != message_load_generation)"));
        assertTrue(load.indexOf("unread_mark.place(listingsView")
                   > load.indexOf("adapter.add_list_clear(ml, readAfter, holds);"));
        assertTrue(load.contains("tint_jump_button(true);"));
        assertTrue(method(fragment, "public void onSaveInstanceState(")
                           .contains("unread_mark.save(outState, query_friend_pubkey());"));
    }

    @Test
    public void what_was_unread_is_read_before_each_reset_of_a_group()
    {
        final String fragment = read(JAVA + "GroupMessageListFragment.java");
        // KHANDAQ (ANR, 16.12.2026): the open and the resume read it with the log, on the load's worker (read_log):
        // what is unread first, then the one reset; never on the main thread.
        final String read = method(fragment, "LogRead read_log(final boolean unread)");
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): of the place on screen: General's or a topic's alone, the
        // group's elsewhere; one reset of the three.
        final int capture = read.indexOf("AirUnreadMark.unreadOfGroup(current_group_id, current_place)");
        final int reset = read.indexOf("is_new(");
        assertTrue(capture > 0 && reset > capture);
        assertEquals("a reset of each kind of place", 3, read.split("is_new\\(", -1).length - 1);
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(read),
                                   "if(place.kind==ForumTopicPlace.Kind.GENERAL){",
                                   "is_newUnread().forum_topicIsNull().is_new(false).execute();}",
                                   "elseif(place.kind==ForumTopicPlace.Kind.TOPIC){",
                                   "is_newUnread().forum_topicPlainEq(place.topic).is_new(false).execute();}", "else{",
                                   "is_newUnread().is_new(false).execute();}");
        assertTrue(read.contains("!group_show_only_files"));
        assertFalse(read.contains("group_search_messages_text"));
        assertTrue(method(fragment, "FirstRead<LogRead> read_open_log()").contains("read_log(true)"));
        assertTrue(method(fragment, "public void onResume()").contains("update_all_messages_async(true);"));
        final String created = method(fragment, "public View onCreateView(");
        assertFalse(created.contains("is_new("));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the mark of the place on screen, each place its own.
        final int restored = created.indexOf("unread_mark.restore(savedInstanceState, "
                                             + "current_place.viewId(current_group_id));");
        assertTrue(restored > 0 && restored < created.indexOf("unread_mark.capture(read.unread);"));
        assertTrue(created.contains("listingsView.addItemDecoration(unread_mark);"));
        // The group's log read in time is in the adapter in onCreateView: the mark is placed once the adapter has it.
        assertTrue(created.indexOf("unread_mark.place(listingsView, null);") > created.indexOf("listingsView.setAdapter(adapter);"));
        // A log read later, or again: what was unread goes to the mark, the log to the list, then the mark is placed.
        final String shown = method(fragment, "private void show_log(");
        final int list = shown.indexOf("adapter.add_list_clear(read.log, readAfter, holds);");
        assertTrue(list > shown.indexOf("unread_mark.capture(read.unread);"));
        assertTrue(shown.indexOf("unread_mark.capture(read.unread);") > 0);
        assertTrue(shown.indexOf("unread_mark.place(listingsView, null);") > list);
        assertTrue(method(fragment, "public void onSaveInstanceState(")
                           .contains("unread_mark.save(outState, current_place.viewId(current_group_id));"));
    }

    @Test
    public void unread_means_what_the_list_counts_and_came_from_others()
    {
        final String mark = read(JAVA + "AirUnreadMark.java");
        assertTrue(mark.contains("tox_friendpubkeyEq(friendPubkey).\n                    is_newUnread().directionEq(0).toList()"));
        assertTrue(mark.contains("group_identifierEq(groupIdentifier.toLowerCase()).is_newUnread().directionEq(0).toList()"));
        // The list's unread count is the same flag (is_newUnread, UnreadIndexTest).
        assertTrue(read(JAVA + "ChatListUiHelper.java").contains("tox_friendpubkeyEq(friendPubkey).is_newUnread().count()"));
        // TalkBack hears the mark once, as the chat opens there; under a lock, once it goes (LockHoldsWordsTest).
        assertTrue(mark.contains("ToastGate.say(list, list.getContext().getString(R.string.air_unread_mark));"));
    }

    @Test
    public void the_mark_reads_as_the_day_does()
    {
        final String layout = read(RES + "layout/air_unread_mark.xml");
        assertTrue(layout.contains("android:text=\"@string/air_unread_mark\""));
        // KHANDAQ (redesign v2, C03 chat): the kit's words of a day, 12 medium in ink-2 with no plate, in the middle.
        assertTrue(layout.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.TimeMedium\""));
        assertTrue(layout.contains("android:textColor=\"?attr/kqInk2\""));
        assertFalse(layout.contains("android:background="));
        assertTrue(layout.contains("android:gravity=\"center\""));
        final String entry = read(RES + "layout/air_entry_text.xml");
        assertTrue(entry.contains("android:id=\"@+id/message_text_date\""));
        assertFalse(entry.contains("@drawable/air_bg_service_plate"));
        assertTrue(entry.contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.TimeMedium\""));
        // As wide as its words, at most as the widest bubble of the log, 8 under what stands over it.
        final String mark = read(JAVA + "AirUnreadMark.java").replaceAll("\\s+", "");
        assertTrue(mark.contains("finalintwidest=AirBubbleRow.widestIn(parent.getResources(),width);"));
        assertTrue(mark.contains("View.MeasureSpec.makeMeasureSpec(widest,View.MeasureSpec.AT_MOST)"));
        assertTrue(mark.contains("outRect.top=parent.getResources().getDimensionPixelSize(R.dimen.kq_space_8)"
                                 + "+mark.getMeasuredHeight();"));
        // It ends the run before it.
        assertTrue(mark.contains("AirBubbles.marked(list.getAdapter(),list.getContext(),position);"));
    }

    @Test
    public void the_mark_is_there_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "Unread messages"},
                {"values-ru", "Непрочитанные сообщения"},
                {"values-ar", "رسائل غير مقروءة"},
                {"values-zh-rCN", "未读消息"},
        };
        for (final String[] language : expected)
        {
            final Matcher found = Pattern.compile("<string name=\"air_unread_mark\">([^<]*)</string>")
                                         .matcher(read(RES + language[0] + "/strings_air.xml"));
            assertTrue(language[0], found.find());
            assertEquals(language[0], language[1], found.group(1));
        }
    }

    /** The body of the method whose declaration starts with {@code signature}. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        assertEquals(signature + " is declared once", start, source.lastIndexOf(signature));
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
