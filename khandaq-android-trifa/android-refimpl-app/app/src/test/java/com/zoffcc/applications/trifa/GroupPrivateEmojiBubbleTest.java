package com.zoffcc.applications.trifa;

import com.vanniktech.emoji.EmojiManager;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (02.12.2026, DESIGN.md: Bubbles): one to three emoji to the whole group stand large, without a bubble; a
 * private message in the feed of a group keeps its bubble, its lock and its note whatever it holds, even one emoji. As
 * the desktop has it (ChatMessage::updateLargeEmoji) and iOS.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPrivateEmojiBubbleTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String SMILE = "🙂";
    private static final String HEART = "❤️";

    @Before
    public void setUp()
    {
        EmojiManager.install(new KhandaqGoogleEmojiProvider());
    }

    @Test
    public void an_emoji_to_the_group_is_large_and_a_private_one_keeps_its_bubble()
    {
        final GroupMentionHelper.ParsedGroupText one = GroupMentionHelper.parse(SMILE);
        final GroupMentionHelper.ParsedGroupText two = GroupMentionHelper.parse(SMILE + HEART);
        assertTrue(AirTranscript.isLargeEmoji(message(false, false), one));
        assertTrue(AirTranscript.isLargeEmoji(message(true, false), two));
        // A private one, theirs or ours.
        assertFalse(AirTranscript.isLargeEmoji(message(false, true), one));
        assertFalse(AirTranscript.isLargeEmoji(message(true, true), two));
        // Words with the emoji are a text, private or not; and without a message there is nothing to draw large.
        assertFalse(AirTranscript.isLargeEmoji(message(false, false), GroupMentionHelper.parse("ok " + SMILE)));
        assertFalse(AirTranscript.isLargeEmoji(null, one));
    }

    @Test
    public void the_feed_asks_the_message_for_the_size_of_its_words_and_for_its_bubble()
    {
        final String transcript = ChatPinsTest.read(JAVA + "AirTranscript.java");
        final String before = ChatPinsTest.bare(ChatPinsTest.body(transcript, "static void beforeGroupText("));
        final String bind = ChatPinsTest.bare(ChatPinsTest.body(transcript, "static void bindGroupText("));
        assertTrue(before.contains("bodySize(text,!line&&isLargeEmoji(m,parsed)?parsed.bodyText:null);"));
        assertTrue(bind.contains("isLargeEmoji(m,parsed)?AirBubbleLayout.Kind.EMOJI:AirBubbleLayout.Kind.BUBBLE"));
        // Never by the words alone, which do not say to whom the message went.
        assertFalse(before.contains("isLargeEmoji(parsed)"));
        assertFalse(bind.contains("isLargeEmoji(parsed)"));
    }

    private static GroupMessage message(final boolean ours, final boolean toOne)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = ours ? 1 : 0;
        m.private_message = toOne ? 1 : 0;
        return m;
    }
}
