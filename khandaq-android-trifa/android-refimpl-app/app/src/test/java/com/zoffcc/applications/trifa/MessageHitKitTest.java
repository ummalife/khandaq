package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02): a message the list's search found is the kit's row: the time in ink-2 as a chat's row,
 * a group's message after who wrote it and a dot (named as the chat's row names them), the match strong in ink on the
 * tint, as the kit's mark.
 */
public class MessageHitKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_hit_carries_who_wrote_a_groups_message()
    {
        final AirModel.MessageHit plain = new AirModel.MessageHit("gm:1", "g:AB", "Hike", "list of things", "Mon");
        assertEquals("", plain.author);
        final AirModel.MessageHit personD = plain.by("Yucca");
        assertEquals("Yucca", personD.author);
        assertEquals("list of things", personD.snippet);
        assertNotEquals(plain, personD);
        assertEquals(plain, personD.by(""));
    }

    @Test
    public void the_row_draws_the_author_then_the_words_with_the_match_on_the_tint()
    {
        final String adapter = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirAdapter.java"));
        assertTrue(adapter.contains("finalStringbefore=next.author.isEmpty()?\"\":NameRules.isolate(next.author)+\"\\u00b7\";"));
        assertTrue(adapter.contains("finalintstart=before.length()+range[0];"));
        assertTrue(adapter.contains("styled.setSpan(newBackgroundColorSpan(tint),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);"));
        assertTrue(adapter.contains("finalinttint=AirUi.color(context,R.color.kq_selected);"));
        final String row = ChatPinsTest.read("src/main/res/layout/air_message_row.xml");
        final int time = row.indexOf("android:id=\"@+id/air_message_time\"");
        assertTrue(row.substring(time, row.indexOf("/>", time)).contains("android:textColor=\"?attr/kqInk2\""));
        // Who wrote it is read with the hits, named as the chat's row names them.
        final String repo = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirRepository.java"));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): and the topic it stands in, which a hit opens.
        assertTrue(repo.contains("ChatListUiHelper.group_message_author(context,message),"
                                 + "ForumTopicRules.isTopicId(message.forum_topic)?message.forum_topic:null));"));
        assertTrue(repo.contains(".by(item.author));"));
        final String helper = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatListUiHelper.java"));
        assertTrue(helper.contains("finalStringsender=group_message_author(context,message);"
                                   + "returnsender.isEmpty()?body:body.by(sender);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "ChatListUiHelper.java"),
                                                       "static String group_message_author("))
                               .startsWith("{if(message.direction==1){return\"\";}"));
    }
}
