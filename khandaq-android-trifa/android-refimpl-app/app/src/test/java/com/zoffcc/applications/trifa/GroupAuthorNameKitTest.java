package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W1): over the bubble of a member the name alone, as the kit's, a text and a file alike;
 * TalkBack still hears the founder's or a moderator's role with it.
 */
public class GroupAuthorNameKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_name_stands_alone_and_talkback_hears_the_role()
    {
        final String holder = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMessageListHolder_text_incoming_not_read.java"));
        assertTrue(holder.contains("entry.author=name;entry.authorSpoken=(role==AirGroupModel.ROLE_FOUNDER"
                                   + "||role==AirGroupModel.ROLE_MODERATOR)?context.getString("
                                   + "R.string.air_group_author_role_format,NameRules.isolate(name),"
                                   + "AirGroupPanel.roleName(context,role)):null;"));
        final String transcript = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirTranscript.java"));
        assertTrue(transcript.contains("spoken(context,(entry.authorSpoken!=null)?entry.authorSpoken:entry.author,"));
        assertTrue(transcript.contains("nameAuthor(views.author,!entry.system&&!ours(m)?entry.author:null,"
                                       + "entry.authorColor);"));
        final String file = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFileEntry.java"));
        assertTrue(file.contains("full=name;shown=name;"));
        assertTrue(file.contains("HelperGeneric.format_group_message_time(m,outgoing)),full,shown,color,fill);"));
        assertFalse(file.contains("outgoing?null:full,color,fill);"));
    }
}
