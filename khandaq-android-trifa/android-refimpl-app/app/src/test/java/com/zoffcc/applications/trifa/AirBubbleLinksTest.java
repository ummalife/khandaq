package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;

import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): links and mentions in a bubble (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Colours): a link in the link colour of the bubble, underlined; a mention in the bubble's ink, in a weight of
 * 600 or more, not underlined. Both stay a tap away.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBubbleLinksTest
{
    private static final int INK = 0xFF0F1218;
    private static final int LINK = 0xFF05604F;

    private EmojiTextViewLinks words;

    @Before
    public void setUp()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        EmojiManager.install(new GoogleEmojiProvider());
        words = new EmojiTextViewLinks(context);
        // As AirTranscript.bodyFace and inkWords give it them.
        words.enableUnderLine();
        words.setTextColor(INK);
        words.setMentionModeColor(LINK);
        words.setHashtagModeColor(LINK);
        words.setUrlModeColor(LINK);
        words.setEmailModeColor(LINK);
        words.setCustomModeColor(LINK);
    }

    /** How the words {@code part} of the text are drawn. */
    private TextPaint drawn(final String part)
    {
        final Spanned text = (Spanned) words.getText();
        final int at = text.toString().indexOf(part);
        final ClickableSpan[] spans = text.getSpans(at, at + part.length(), ClickableSpan.class);
        assertEquals(part, 1, spans.length);
        final TextPaint paint = new TextPaint();
        spans[0].updateDrawState(paint);
        return paint;
    }

    @Test
    public void a_link_is_underlined_in_its_colour_and_a_mention_is_ink_without_a_line()
    {
        final GroupMentionHelper.ParsedGroupText parsed = new GroupMentionHelper.ParsedGroupText();
        parsed.bodyText = "@amina see https://khandaq.org and write to a@khandaq.org";
        GroupMentionHelper.bindMessageText(words, parsed, null, null, (mode, matched) -> { });

        final TextPaint link = drawn("https://khandaq.org");
        assertTrue(link.isUnderlineText());
        assertEquals(LINK, link.getColor());
        final TextPaint mention = drawn("@amina");
        assertFalse(mention.isUnderlineText());
        // The ink of its bubble, whatever the view had before.
        assertEquals(INK, mention.getColor());
    }

    @Test
    public void a_text_whose_links_were_never_underlined_stays_so()
    {
        // The old conference rows ask for no line.
        final EmojiTextViewLinks old = new EmojiTextViewLinks(ApplicationProvider.getApplicationContext());
        old.setUrlModeColor(LINK);
        old.addAutoLinkMode(AutoLinkMode.MODE_URL);
        old.setAutoLinkText("https://khandaq.org");
        words = old;
        assertFalse(drawn("https://khandaq.org").isUnderlineText());
    }

    @Test
    public void a_mention_of_a_member_is_bold_in_the_ink_of_its_bubble()
    {
        final String helper = AntispamOnRequestTest.code(BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/GroupMentionHelper.java")).replaceAll("\\s+", "");
        assertTrue(helper.contains("finalintmentionColor=textView.getCurrentTextColor();"));
        assertTrue(helper.contains("spannable.setSpan(newStyleSpan(Typeface.BOLD),index,end,"
                                   + "Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);"));
        assertTrue(helper.contains("spannable.setSpan(newForegroundColorSpan(mentionColor),index,end,"
                                   + "Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);"));
        assertFalse(helper.contains("UnderlineSpan"));
    }

    @Test
    public void the_words_of_a_bubble_have_its_inks_before_they_are_set()
    {
        // A link keeps the colour it was set with, so the inks come first.
        final String ink = AntispamOnRequestTest.code(BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/AirTranscript.java")).replaceAll("\\s+", "");
        assertTrue(ink.contains("finalintink=AirUi.color(context,fill.ink);finalintlink=AirUi.color(context,fill.link);"
                                + "text.setTextColor(ink);text.setLinkTextColor(link);text.setMentionModeColor(ink);"
                                + "text.setHashtagModeColor(link);text.setUrlModeColor(link);"
                                + "text.setPhoneModeColor(link);text.setEmailModeColor(link);"
                                + "text.setCustomModeColor(link);"));
        for (final String holder : new String[]{"MessageListHolder_text_outgoing_not_read",
                                                "MessageListHolder_text_outgoing_read",
                                                "MessageListHolder_text_incoming_not_read"})
        {
            final String bind = code(holder);
            assertTrue(holder, bind.indexOf("AirTranscript.beforeText(textView,m,parsedMessage);") > 0);
            assertTrue(holder, bind.indexOf("AirTranscript.beforeText(textView,m,parsedMessage);")
                               < bind.indexOf("textView.setAutoLinkText"));
        }
        for (final String holder : new String[]{"GroupMessageListHolder_text_outgoing_read",
                                                "GroupMessageListHolder_text_incoming_not_read"})
        {
            final String bind = code(holder);
            final int before = bind.indexOf("AirTranscript.beforeGroupText(textView,m,parsedGroup,");
            assertTrue(holder, before > 0);
            assertTrue(holder, bind.indexOf("GroupMessageBubbleTextHelper.bind(textView,parsedGroup,", before) > before);
            assertTrue(holder, bind.indexOf("AirTranscript.bindGroupText(itemView,m,parsedGroup,", before) > before);
        }
        // The tokens of the fills.
        assertEquals(R.color.kq_bubble_own_link, AirBubbleFill.OWN.link);
        for (final AirBubbleFill fill : new AirBubbleFill[]{AirBubbleFill.OTHER, AirBubbleFill.MENTION,
                                                            AirBubbleFill.PRIVATE})
        {
            assertEquals(R.color.kq_bubble_other_link, fill.link);
        }
    }

    private static String code(final String holder)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/" + holder + ".java")).replaceAll("\\s+", "");
    }
}
