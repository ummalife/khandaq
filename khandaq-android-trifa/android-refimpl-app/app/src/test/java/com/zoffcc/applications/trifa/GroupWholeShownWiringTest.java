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
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the places that show a group's messages read them through
 * GroupWholeShown, read from the source. The log as it is read, and read again when a whole changed while it read; a
 * row as it comes to the open log, read off the log's lock, and a row that changes, its whole drawn again off the main
 * thread; each change of a whole in the book; the list of chats and a topic's newest message; both searches; the reader
 * of a long text. What each does is in GroupWholeShownTest.
 */
public class GroupWholeShownWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String file)
    {
        return read(JAVA + file);
    }

    /**
     * The log reads each whole at its first, over what the auto-delete leaves. A load notes the generation of the
     * wholes of its group before its read, and once it is shown, loads again when it grew; the open's read alike.
     */
    @Test
    public void the_log_reads_each_whole_at_its_first_and_again_when_one_changed_while_it_read()
    {
        final String fragment = code("GroupMessageListFragment.java");
        assertEquals("{returnGroupWholeShown.shown(load_group_messages_not_ended());}",
                     bare(body(fragment, "private java.util.List<GroupMessage> load_group_messages_for_display()")));
        assertEquals("{returnAutoDeleteGroup.shown(load_group_messages_of_members_shown());}",
                     bare(body(fragment, "private java.util.List<GroupMessage> load_group_messages_not_ended()")));
        assertInOrder(bare(body(fragment, "void update_all_messages_async(final boolean unread)")),
                      "finalStringwholes_of=current_group_id;finallongwholes=GroupWholeShown.generation(wholes_of);",
                      "finalLogReadread=read_log(unread);",
                      "show_log(read,readAfter,holds);",
                      "if(wholes!=GroupWholeShown.generation(wholes_of)){update_all_messages_async();}");
        assertInOrder(bare(body(fragment, "public View onCreateView(")),
                      "finallongopen_wholes=GroupWholeShown.generation(current_group_id);",
                      "finalOpenLogopen=newOpenLog(MAIN::post,read->show_open_log(read,open_holds,open_wholes));",
                      "finalFirstRead<LogRead>first=read_open_log();");
        assertInOrder(bare(body(fragment, "private void show_open_log(")),
                      "show_log(read,0L,holds);",
                      "if(wholes!=GroupWholeShown.generation(current_group_id)){update_all_messages_async();}");
    }

    /**
     * A row that comes is read for its whole on the worker of the adds, before the log takes it and off its lock: a
     * part that stands nowhere is not handed to it, and a part of ours that waits draws its whole again. A row that
     * changes draws its whole again through that worker; that drawing reads the rows of the whole wherever they were
     * stored (a whole of the history may have come newest first), keeps those the log shows, asks a read under way to
     * read again, and draws on the main thread.
     */
    @Test
    public void a_row_that_comes_or_changes_shows_its_whole_as_it_stands_now_off_the_log_lock()
    {
        final String helper = code("HelperGroup.java");
        assertInOrder(bare(body(helper, "public static void add_single_group_message_from_messge_id(")),
                      ".current_place.shows(m.forum_topic)){",
                      "if(GroupWholeShown.one(m)==null){return;}",
                      "MainActivity.group_message_list_fragment.add_message(m);",
                      "if(GroupWholeShown.waits(m)){MainActivity.group_message_list_fragment.whole_shown_again("
                      + "m.whole_first);}");
        assertEquals("{try{GROUP_ROW_ADDS.execute(task);}catch(Exceptione){Log.i(TAG,\"after_group_row_adds:EE:\"+"
                     + "e.getMessage());}}",
                     bare(body(helper, "static void after_group_row_adds(final Runnable task)")));

        final String fragment = code("GroupMessageListFragment.java");
        assertTrue(bare(body(fragment, "synchronized void modify_message(final GroupMessage m)")).startsWith(
                "{if((m!=null)&&(m.whole_first>0L)){finallongfirst=m.whole_first;"
                + "HelperGroup.after_group_row_adds(()->whole_shown_again(first));return;}"));
        assertFalse(bare(body(fragment, "synchronized void add_message(final GroupMessage m)"))
                            .contains("GroupWholeShown"));
        assertInOrder(bare(body(fragment, "void whole_shown_again(final long firstId)")),
                      "orma.selectFromGroupMessage().group_identifierEq(group.toLowerCase()).whole_firstEq(firstId)"
                      + ".toList();",
                      "GroupWholeShown.shown(AutoDeleteGroup.shown(GroupHiddenMembers.shown(place.shownOf(rows),"
                      + "GroupHiddenMembers.keysIn(group))));",
                      "GroupWholeShown.again(group);",
                      "MAIN.post(()->{",
                      "shown_in.remove_item(row);",
                      "if(!shown_in.update_item(s)){shown_in.add_item(s);}");
    }

    /** Each whole the book binds, ours or theirs, and each it unbinds, is shown again where it stands. */
    @Test
    public void each_change_of_a_whole_in_the_book_asks_to_show_it_again()
    {
        final String book = code("GroupWholeBook.java");
        assertInOrder(bare(body(book, "static void ourFirst(")),
                      "OrmaDatabase.run_update_with_args(KEEP_SQL,first.id,words,",
                      "GroupWholeShown.changed(first.group_identifier,first.id,true);");
        assertTrue(bare(body(book, "static boolean theirs(")).endsWith(
                "oneMention(parts);oneReactions(parts);GroupWholeShown.changed(group,rows[0],true);returntrue;}"));
        assertTrue(bare(body(book, "static void unbind(")).endsWith(
                "OrmaDatabase.run_update_with_args(FORGET_SQL,firstId);"
                + "GroupWholeShown.changed(groupId,firstId,false);}"));
    }

    /** The newest message of a group and of General and a topic: a whole at its first, both reads of the list. */
    @Test
    public void the_list_of_chats_and_a_topic_read_a_whole_at_its_first()
    {
        assertInOrder(bare(body(code("ChatListUiHelper.java"),
                                "private static GroupLastMsg cached_group_last_msg(final String group_identifier)")),
                      "messages=AutoDeleteGroup.shown(messages);messages=GroupWholeShown.shown(messages);"
                      + "if(messages.isEmpty()&&",
                      "orderByRcvd_timestampDesc().limit(HIDDEN_RUN_READ).toList(),hidden));"
                      + "messages=GroupWholeShown.shown(messages);}");
        assertTrue(bare(body(code("ForumTopicScreens.java"), "static GroupMessage newestShown(")).contains(
                "finalList<GroupMessage>shown=GroupWholeShown.shown(AutoDeleteGroup.shown(GroupHiddenMembers.shown("
                + "read,hidden)));"));
    }

    /** Both searches find a whole by its words, once, as the message at its first. */
    @Test
    public void both_searches_find_a_whole_by_its_words_once_at_its_first()
    {
        assertTrue(bare(code("GlobalSearchActivity.java")).contains(
                "finalList<GroupMessage>gmsgs=AutoDeleteGroup.shown(GroupWholeShown.found("
                + "orma.selectFromGroupMessage().textLike(likePattern).toList(),likePattern));"));
        assertTrue(bare(body(code("AirRepository.java"),
                             "private static List<AirModel.MessageHit> findMessages(final String needle)")).contains(
                "for(finalGroupMessagemessage:GroupWholeShown.found(TrifaToxService.orma.selectFromGroupMessage()"
                + ".textLike(pattern).orderBySent_timestampDesc().limit(MESSAGE_HITS_MAX).toList(),pattern))"));
    }

    /** The reader of a long text opened at a whole reads the whole's words; a row that stands nowhere, its own. */
    @Test
    public void the_reader_of_a_long_text_reads_the_whole()
    {
        assertInOrder(bare(body(code("AirLongTextActivity.java"), "private static String readText(")),
                      "finalGroupMessageshown=GroupWholeShown.one(rows.get(0));",
                      "GroupMessageLayoutHelper.displayTextForMessage(context,(shown!=null)?shown:rows.get(0))");
    }
}
