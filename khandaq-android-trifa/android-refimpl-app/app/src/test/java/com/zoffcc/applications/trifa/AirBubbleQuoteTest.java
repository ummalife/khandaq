package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Locale;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the quote over a reply (design/DESIGN.md, "Bubbles: the conversation on every client",
 * Replies, forwards, reactions): a plate of the bubble, the name in the tone of the quoted person, the words in the
 * bubble's ink. Whose message it is: NamesPacketsTest. What is drawn is read from the sources (comments left out).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirBubbleQuoteTest
{
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    private Context context;

    @Before
    public void setUp()
    {
        context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    private static MessageReplyHelper.ReplyMeta of(final boolean ours, final String key)
    {
        final MessageReplyHelper.ReplyMeta reply = new MessageReplyHelper.ReplyMeta();
        reply.senderName = "Amina";
        reply.authorIsSelf = ours;
        reply.authorKey = key;
        return reply;
    }

    @Test
    public void the_name_takes_the_tone_of_the_quoted_person()
    {
        final int tone = BubbleTokens.color("kq_tone_" + (AirModel.Tone.index(KEY) + 1), false);
        for (final AirBubbleFill fill : AirBubbleFill.values())
        {
            assertEquals(tone, AirTranscript.quotedColor(context, of(false, KEY), fill, true));
            // The same person has the same tone, however their key is written.
            final MessageReplyHelper.ReplyMeta lower = of(false, KEY.toLowerCase(Locale.ROOT));
            assertEquals(tone, AirTranscript.quotedColor(context, lower, fill, true));
        }
    }

    @Test
    public void ours_is_tone_5_and_nobody_known_is_the_meta_colour_of_the_bubble()
    {
        for (final AirBubbleFill fill : AirBubbleFill.values())
        {
            assertEquals(BubbleTokens.color("kq_tone_5", false),
                         AirTranscript.quotedColor(context, of(true, KEY), fill, true));
            final int meta = BubbleTokens.color(BubbleTokens.colorName(fill.meta), false);
            assertEquals(meta, AirTranscript.quotedColor(context, of(false, null), fill, true));
            assertEquals(meta, AirTranscript.quotedColor(context, of(false, ""), fill, true));
            assertEquals(meta, AirTranscript.quotedColor(context, null, fill, true));
        }
    }

    @Test
    public void the_quote_is_a_plate_of_its_bubble_with_the_words_in_its_ink()
    {
        final String style = bare(ChatPinsTest.body(code("AirTranscript.java"), "static void styleQuote("));
        assertTrue(style.contains(bare("block.setBackgroundResource(R.drawable.air_bg_quote);"
                                       + " block.setBackgroundTintList(ColorStateList.valueOf("
                                       + "AirUi.color(context, fill.plate)));")));
        assertTrue(style.contains(bare("final int h = res.getDimensionPixelSize(R.dimen.kq_space_8);"
                                       + " final int v = res.getDimensionPixelSize(R.dimen.kq_space_4);"
                                       + " block.setPaddingRelative(h, v, h, v);")));
        assertTrue(style.contains(bare(
                "TextViewCompat.setTextAppearance(name, R.style.TextAppearance_KQ_Air_LabelStrong);")));
        assertTrue(style.contains(bare("final int ink = quotedColor(context, reply, fill, inGroup);"
                                       + " name.setTextColor(ink); quoteGlyph(name, ink);")));
        // Redesign v2 (the kit's .km-quote): the reply glyph before the name, in its colour, 16 and 4 before it.
        final String glyph = bare(ChatPinsTest.body(code("AirTranscript.java"), "static void quoteGlyph("));
        assertTrue(glyph.contains(bare("AppCompatResources.getDrawable(context, R.drawable.kq_ic_reply);")));
        assertTrue(glyph.contains(bare("DrawableCompat.setTint(glyph, ink);")));
        assertTrue(glyph.contains(bare("res.getDimensionPixelSize(R.dimen.kq_size_icon_small);")));
        assertTrue(glyph.contains(bare("TextViewCompat.setCompoundDrawablesRelative(name, glyph, null, null, null);")));
        assertTrue(glyph.contains(bare("name.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_4));")));
        assertTrue(style.contains(bare("TextViewCompat.setTextAppearance(quoted, R.style.TextAppearance_KQ_Caption);")));
        assertTrue(style.contains(bare("quoted.setTextColor(AirUi.color(context, fill.ink));")));
        final String plate = BubbleTokens.read("src/main/res/drawable/air_bg_quote.xml");
        assertTrue(plate.contains("<corners android:radius=\"@dimen/kq_radius_field\" />"));
        assertEquals(8f, BubbleTokens.dimension("kq_radius_field"), 0f);
        final String block = BubbleTokens.read("src/main/res/layout/chat_message_reply_quote.xml");
        assertTrue(block.substring(block.indexOf("chat_reply_quote_text")).contains("android:maxLines=\"2\""));
    }

    @Test
    public void the_quote_of_a_text_and_of_a_file_takes_the_colours_of_its_bubble()
    {
        final String transcript = bare(code("AirTranscript.java"));
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): a chat with a person, then a group.
        assertTrue(transcript.contains(bare("styleQuote(views.group, parsed == null ? null : parsed.reply, fill, false);")));
        assertTrue(transcript.contains(bare("styleQuote(views.group, parsed == null ? null : parsed.reply, fill, true);")));
        assertTrue(bare(code("AirFileEntry.java")).contains(bare("AirTranscript.styleQuote(itemRoot, reply, fill, inGroup);")));
        // Whose it is never goes out with a reply.
        final String encode = ChatPinsTest.body(code("MessageReplyHelper.java"), "static String encode(");
        for (final String shown : new String[]{"authorKey", "authorIsSelf", "authorUnconfirmed", "shownName"})
        {
            assertFalse(shown, encode.contains(shown));
        }
        assertEquals(R.color.kq_bubble_own_plate, AirBubbleFill.OWN.plate);
        assertEquals(R.color.kq_bubble_other_plate, AirBubbleFill.OTHER.plate);
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
