package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (APP-13 a11, docs/SPOKEN.md section 4, "The message the person went to"): the presses whose message takes
 * TalkBack's focus as it glows (ReplyTargetFocusTest), by the sources: the list of what a search found and the chats'
 * down button need the app's resources, which the unit tests do not load. These presses alone follow their jump: the
 * strip of a pinned message, the gallery's way back and a search as its query is typed bring a message up with no
 * press of a control of the log, and move no focus.
 */
public class ReplyTargetFocusWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final Pattern FOLLOW = Pattern.compile("ReplyTargetJump\\s*\\.\\s*follow\\s*\\(");

    /** The tap on a quote: the jump it makes, while the chat can tell the reply it comes from. */
    @Test
    public void a_quote_follows_its_jump()
    {
        assertInOrder(bare(body(read(JAVA + "ReplyReturn.java"), "static void tap(")),
                      "tapping=newTap(quote,meta);",
                      "ReplyTargetJump.follow(quote,()->{jump.onReplyQuoteClicked(meta);returntrue;});",
                      "tapping=outer;");
    }

    /** Up and Down of the bar of a search, and a row of the list of what it found. */
    @Test
    public void up_and_down_of_a_search_and_a_row_of_its_list_follow_their_step()
    {
        final String session = bare(read(JAVA + "ChatSearchSession.java"));
        assertTrue(session.contains(
                "bar.older.setOnClickListener(v->ReplyTargetJump.follow(v,()->{older();returntrue;}));"));
        assertTrue(session.contains(
                "bar.newer.setOnClickListener(v->ReplyTargetJump.follow(v,()->{newer();returntrue;}));"));
        assertTrue(bare(body(read(JAVA + "ChatSearchList.java"), "public void onBindViewHolder(")).contains(
                "holder.itemView.setOnClickListener(v->ReplyTargetJump.follow(v,()->{onTap.accept(hit.id);"
                + "returntrue;}));"));
    }

    /** The down button of a chat with one person and of a group, on its way back to a reply. */
    @Test
    public void the_down_button_follows_its_way_back_in_both_chats()
    {
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            assertTrue(chat, bare(body(read(JAVA + chat), "public void scroll_to_bottom(")).startsWith(
                    "{final" + chat.replace("Activity.java", "Fragment") + "shown=MainActivity."));
            assertTrue(chat, bare(body(read(JAVA + chat), "public void scroll_to_bottom(")).contains(
                    "if((shown!=null)&&ReplyTargetJump.follow(v,shown::back_to_reply)){return;}"));
        }
    }

    /** No other place follows a jump: the pinned strip, the gallery's way back and a typed search do not. */
    @Test
    public void nothing_else_follows_a_jump()
    {
        final Map<String, Integer> expected = new TreeMap<>();
        expected.put("ChatSearchList", 1);
        expected.put("ChatSearchSession", 2);
        expected.put("GroupMessageListActivity", 1);
        expected.put("MessageListActivity", 1);
        expected.put("ReplyReturn", 1);
        final Map<String, Integer> found = new TreeMap<>();
        for (final File file : SpokenAnnounceTest.sources())
        {
            final String name = SpokenAnnounceTest.nameOf(file);
            if ("ReplyTargetJump".equals(name))
            {
                continue;
            }
            final Matcher follow = FOLLOW.matcher(bare(SpokenAnnounceTest.text(file)));
            while (follow.find())
            {
                found.merge(name, 1, Integer::sum);
            }
        }
        assertEquals(expected, found);
    }
}
