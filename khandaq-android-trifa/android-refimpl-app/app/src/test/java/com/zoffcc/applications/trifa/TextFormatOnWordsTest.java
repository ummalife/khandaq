package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.text.Spanned;
import android.text.style.ClickableSpan;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md sections 2, 4 and 5, MSG-32): what TextFormat finds, on the words of a bubble
 * (EmojiTextViewLinks): the spans of each choice, the marks Hide the marks takes out with the links moved along, the
 * quote lines under Off too, nothing for words not asked to be formatted, and where the app asks for it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TextFormatOnWordsTest
{
    private static final String PAGE = "https://example.com/page";
    private static final String WORDS = "say *hi* to `make` at " + PAGE;
    private static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/";

    @BeforeClass
    public static void installTheSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @After
    public void backToTheDefault()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.KEEP);
        ChatWordsLook.setColoredNamesInGroups(prefs(), true);
    }

    @Test
    public void keep_the_marks_styles_each_span_with_its_marks()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.KEEP);
        final EmojiTextViewLinks bubble = bubble(WORDS, true);
        final Spanned shown = (Spanned) bubble.getText();
        assertEquals(WORDS, shown.toString());
        assertEquals(TextFormat.BOLD, TextFormatOnWords.stylesAt(shown, WORDS.indexOf("*hi*")));
        assertEquals(TextFormat.BOLD, TextFormatOnWords.stylesAt(shown, WORDS.indexOf("hi")));
        assertEquals(TextFormat.CODE, TextFormatOnWords.stylesAt(shown, WORDS.indexOf("make")));
        assertEquals(0, TextFormatOnWords.stylesAt(shown, WORDS.indexOf("say")));
        assertEquals(PAGE, linkOf(shown));
    }

    @Test
    public void hide_the_marks_takes_them_out_and_the_link_moves_with_the_words()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.HIDE);
        final EmojiTextViewLinks bubble = bubble(WORDS, true);
        final Spanned shown = (Spanned) bubble.getText();
        final String drawn = "say hi to make at " + PAGE;
        assertEquals(drawn, shown.toString());
        assertEquals(TextFormat.BOLD, TextFormatOnWords.stylesAt(shown, drawn.indexOf("hi")));
        assertEquals(TextFormat.CODE, TextFormatOnWords.stylesAt(shown, drawn.indexOf("make")));
        assertEquals(PAGE, linkOf(shown));
    }

    @Test
    public void off_draws_the_words_as_typed_and_the_quote_lines()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.OFF);
        final String words = "> a *quote*\nand *more*";
        final EmojiTextViewLinks bubble = bubble(words, true);
        final Spanned shown = (Spanned) bubble.getText();
        assertEquals(words, shown.toString());
        assertEquals(0, TextFormatOnWords.stylesAt(shown, words.indexOf("quote")));
        assertEquals(0, TextFormatOnWords.stylesAt(shown, words.indexOf("more")));
        assertTrue(TextFormatOnWords.quoteAt(shown, 0));
        assertTrue(TextFormatOnWords.quoteAt(shown, words.indexOf("quote")));
        assertFalse(TextFormatOnWords.quoteAt(shown, words.indexOf("more")));
    }

    @Test
    public void words_not_asked_to_be_formatted_are_drawn_as_typed()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.HIDE);
        // A file's name, a system line: set without formatNextWords.
        final EmojiTextViewLinks bubble = bubble(WORDS, false);
        assertEquals(WORDS, bubble.getText().toString());
        assertFalse(TextFormatOnWords.isFormatted(bubble.getText()));
        // It is asked for the next words alone.
        final EmojiTextViewLinks once = bubble(WORDS, true);
        assertTrue(TextFormatOnWords.isFormatted(once.getText()));
        once.setAutoLinkText(WORDS);
        assertEquals(WORDS, once.getText().toString());
        assertFalse(TextFormatOnWords.isFormatted(once.getText()));
    }

    @Test
    public void a_group_s_words_are_formatted_and_a_mention_is_no_mark()
    {
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.HIDE);
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks bubble = new EmojiTextViewLinks(activity);
        GroupMentionHelper.bindMessageText(bubble, GroupMentionHelper.parse("a *bold* word"), null, null,
                                           (mode, matched) -> {
                                           });
        final Spanned shown = (Spanned) bubble.getText();
        assertEquals("a bold word", shown.toString());
        assertEquals(TextFormat.BOLD, TextFormatOnWords.stylesAt(shown, 2));
        // Its mentions are never marks (section 3.6): an underscore of a handle opens no span.
        final java.util.List<int[]> mentions = GroupMentionHelper.mentionRanges(
                "hi @a_b and _c_", java.util.Collections.singletonList(entry("a_b")));
        assertEquals(1, mentions.size());
        assertEquals(3, mentions.get(0)[0]);
        assertEquals(7, mentions.get(0)[1]);
    }

    @Test
    public void a_new_choice_moves_the_generation_and_a_stored_value_out_of_range_is_the_default()
    {
        final int before = ChatWordsLook.generation();
        ChatWordsLook.setTextFormatting(prefs(), TextFormat.OFF);
        assertNotEquals(before, ChatWordsLook.generation());
        assertEquals(TextFormat.OFF, prefs().getInt(ChatWordsLook.PREF_TEXT_FORMATTING, -1));
        final int again = ChatWordsLook.generation();
        ChatWordsLook.setColoredNamesInGroups(prefs(), false);
        assertNotEquals(again, ChatWordsLook.generation());
        assertFalse(ChatWordsLook.coloredNamesInGroups());
        prefs().edit().putInt(ChatWordsLook.PREF_TEXT_FORMATTING, 7).apply();
        ChatWordsLook.read(prefs());
        assertEquals(TextFormat.KEEP, ChatWordsLook.textFormatting());
        assertEquals(TextFormat.KEEP, ChatWordsLook.clamp(-1));
    }

    @Test
    public void colored_names_off_draws_a_group_s_names_in_the_ink_and_a_chat_s_in_their_tones()
    {
        // The context of the palette, as AirBubbleQuoteTest draws a quote with it.
        final android.content.Context context = BubbleTokens.context(
                androidx.test.core.app.ApplicationProvider.getApplicationContext(), 1f);
        final int tone = 0xFF112233;
        final int ink = AirUi.color(context, AirBubbleFill.OTHER.ink);
        final int meta = AirUi.color(context, AirBubbleFill.OTHER.meta);
        assertEquals(tone, AirTranscript.nameColor(context, true, false, tone, AirBubbleFill.OTHER));
        ChatWordsLook.setColoredNamesInGroups(prefs(), false);
        assertEquals(ink, AirTranscript.nameColor(context, true, false, tone, AirBubbleFill.OTHER));
        assertEquals(tone, AirTranscript.nameColor(context, false, false, tone, AirBubbleFill.OTHER));
        assertEquals(meta, AirTranscript.nameColor(context, true, true, tone, AirBubbleFill.OTHER));
        // The name of a quote in a group, ours too, in the ink; in a chat with a person in its tone.
        final MessageReplyHelper.ReplyMeta reply = new MessageReplyHelper.ReplyMeta();
        reply.authorIsSelf = true;
        assertEquals(ink, AirTranscript.quotedColor(context, reply, AirBubbleFill.OTHER, true));
        assertEquals(AirUi.youColor(context), AirTranscript.quotedColor(context, reply, AirBubbleFill.OTHER, false));
    }

    @Test
    public void the_app_asks_for_it_where_the_contract_says() throws Exception
    {
        for (final String holder : new String[]{"MessageListHolder_text_outgoing_read.java",
                                                "MessageListHolder_text_outgoing_not_read.java",
                                                "MessageListHolder_text_incoming_not_read.java"})
        {
            final String code = read(holder);
            final int ask = code.indexOf("if (!HelperMessageEdit.isLocalCallLogRow(m))\n            {\n"
                                         + "                textView.formatNextWords(null);");
            assertTrue(holder, ask > 0 && ask < code.indexOf("textView.setAutoLinkText(AirLongText.shown(", ask));
        }
        final String caption = read("ChatCaptionHelper.java");
        assertTrue(caption.indexOf("tv.formatNextWords(null);") < caption.indexOf("tv.setAutoLinkText(caption);"));
        final String group = read("GroupMentionHelper.java");
        assertTrue(group.contains("textView.formatNextWords(mentionRanges(body, effectiveMentions));"));
        final String longText = read("AirLongTextActivity.java");
        assertTrue(longText.contains("holder.text.formatNextWords(null);\n            holder.text.setAutoLinkText("));
        final String transcript = read("AirTranscript.java");
        assertTrue(transcript.contains(
                "text.setFormatInks(AirUi.color(context, fill.meta), AirUi.color(context, fill.plate));"));
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            assertTrue(fragment, read(fragment).contains("if (words_look_drawn != ChatWordsLook.generation())"));
        }
        // KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): read in AppSettings, as the main screen starts and
        // each time it comes back.
        final String main = read("MainActivity.java");
        assertEquals(2, main.split("AppSettings\\.load\\(this, settings\\);", -1).length - 1);
        assertEquals(1, read("AppSettings.java").split("ChatWordsLook\\.read\\(settings\\);", -1).length - 1);
        final String settings = read("SettingsTabFragment.java");
        // Redesign v2 (C11 Chats): the three on one card, Text formatting between the other two (the contract's order).
        final int living = settings.indexOf("AirScreenKit.plateOf(context, livingBeingEmojiRow(context, prefs),\n");
        final int rows = settings.indexOf("textFormattingRow(context, prefs),\n"
                                          + "                                                             coloredNamesRow(context, prefs)));");
        assertTrue(living > 0 && rows > living);
    }

    private static GroupMentionHelper.MentionEntry entry(final String handle)
    {
        final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
        entry.handle = handle;
        return entry;
    }

    /** A bubble as a holder sets it up, with or without formatNextWords. */
    private static EmojiTextViewLinks bubble(final String words, final boolean formatted)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiTextViewLinks bubble = new EmojiTextViewLinks(activity);
        bubble.setCustomRegex(TOXURL_PATTERN);
        bubble.addAutoLinkMode(ChatLinkModes.words());
        if (formatted)
        {
            bubble.formatNextWords(null);
        }
        bubble.setAutoLinkText(words);
        return bubble;
    }

    private static String linkOf(final Spanned shown)
    {
        final ClickableSpan[] links = shown.getSpans(0, shown.length(), ClickableSpan.class);
        assertEquals(1, links.length);
        return shown.subSequence(shown.getSpanStart(links[0]), shown.getSpanEnd(links[0])).toString();
    }

    private static SharedPreferences prefs()
    {
        return PreferenceManager.getDefaultSharedPreferences(
                org.robolectric.RuntimeEnvironment.getApplication());
    }

    private static String read(final String name) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + MAIN + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError(name + " not found");
    }
}
