package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the header line of a forwarded message (design/DESIGN.md, "Bubbles: the conversation on
 * every client", Replies, forwards, reactions): whom the bubble names on a line of its own, and the words after it. The
 * line as Android, iOS and the desktop write it, in the languages of the apps. The text itself is never changed.
 */
public class AirForwardTest
{
    private static final String MARK = "\u21AA ";
    private static final String PERSON_A = "Ample";
    private static final String WORDS = "The lesson is at nine.";

    // ---- what the clients write ----

    @Test
    public void the_header_of_android_names_the_person()
    {
        final AirForward forward = forward("Ample");
        assertEquals(Collections.singletonList(PERSON_A), said(forward));
        assertEquals(WORDS, forward.words);
    }

    @Test
    public void the_header_of_android_names_the_member_and_the_group_each_isolated()
    {
        final List<String> both = Collections.singletonList(PERSON_A + " | Study circle 2");
        assertEquals(both, said(forward(isolated("Ample") + " \u00B7 " + isolated("Study circle 2"))));
        // As it was written before the names of a sentence were isolated.
        assertEquals(both, said(forward("Ample \u00B7 Study circle 2")));
    }

    @Test
    public void the_header_of_ios_and_the_desktop_names_the_person_in_every_language()
    {
        for (final String from : new String[]{
                "Forwarded from ", "\u041F\u0435\u0440\u0435\u0441\u043B\u0430\u043D\u043E \u043E\u0442 ",
                "\u0645\u0639\u0627\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627 \u0645\u0646 ",
                "\u0623\u064F\u0639\u064A\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627 \u0645\u0646 ",
                "\u8F6C\u53D1\u81EA", "\u8F6C\u53D1\u81EA "})
        {
            final AirForward forward = forward(from + "Ample");
            assertEquals(from, Collections.singletonList(PERSON_A), said(forward));
            assertEquals(from, WORDS, forward.words);
        }
    }

    @Test
    public void a_header_without_a_name_names_nobody()
    {
        for (final String label : new String[]{
                "Forwarded", "\u041F\u0435\u0440\u0435\u0441\u043B\u0430\u043D\u043E",
                "\u0645\u0639\u0627\u062F \u062A\u0648\u062C\u064A\u0647\u0647\u0627", "\u5DF2\u8F6C\u53D1",
                "Forwarded from", "Forwarded from (null)", "Forwarded from null", "(null)", "\u8F6C\u53D1\u81EA",
                "Forwarded from \u200B"})
        {
            assertEquals(label, Collections.singletonList(""), said(forward(label)));
        }
    }

    // ---- a name somebody else wrote ----

    @Test
    public void a_name_is_cleaned_as_any_name_from_somebody_else()
    {
        assertEquals(Collections.singletonList(PERSON_A), said(forward("Am\u202Eple \u2713")));
        // A group keeps its own rules: one line, no controls.
        assertEquals(Collections.singletonList(PERSON_A + " | Class 5"), said(forward("Ample \u00B7 Cl\u202Eass  5")));
        // Nothing of a person's name in it: it names nobody, as the other clients read it (tools/forwards).
        assertEquals(Collections.singletonList(""), said(forward("2026")));
        // Nobody, with the group: what a client writes for a member whose authorship nobody confirmed.
        assertEquals(Collections.singletonList(" | Class 5"), said(forward("Forwarded \u00B7 Class 5")));
    }

    @Test
    public void the_apps_words_for_a_person_without_a_name_stay_whole()
    {
        assertEquals(Collections.singletonList("Member #A1B2C3"), said(forward("Member #A1B2C3")));
        assertEquals(Collections.singletonList("Member #A1B2C3 | Study circle"),
                     said(forward(isolated("Member #A1B2C3") + " \u00B7 " + isolated("Study circle"))));
        assertTrue(AirForward.isLabel("Member #A1B2C3"));
        assertFalse(AirForward.isLabel("Member #a1b2c3"));
        assertFalse(AirForward.isLabel(null));
    }

    // ---- which texts are forwarded ones ----

    @Test
    public void a_message_forwarded_again_has_a_line_for_each_time()
    {
        final AirForward twice = AirForward.of(MARK + "Birch\n" + MARK + "Ample\n" + WORDS);
        assertNotNull(twice);
        assertEquals(Arrays.asList("Birch", PERSON_A), said(twice));
        assertEquals(WORDS, twice.words);
        // Not without end: what follows the third stays words.
        final String rest = MARK + "Ample\n" + WORDS;
        final AirForward often = AirForward.of(MARK + "Birch\n" + MARK + "Birch\n" + MARK + "Birch\n" + rest);
        assertNotNull(often);
        assertEquals(AirForward.MAX_HEADERS, often.said.size());
        assertEquals(rest, often.words);
    }

    @Test
    public void the_next_message_of_several_forwarded_at_once_stays_words()
    {
        final String next = "Salam\n\n" + MARK + "Birch\nSee you there";
        final AirForward forward = AirForward.of(MARK + "Ample\n" + next);
        assertNotNull(forward);
        assertEquals(Collections.singletonList(PERSON_A), said(forward));
        assertEquals(next, forward.words);
    }

    @Test
    public void any_other_text_is_no_forwarded_one()
    {
        for (final String text : new String[]{
                null, "", "salam", "\u21AA", MARK, MARK + "\n" + WORDS, "\u21AAAmple\n" + WORDS,
                WORDS + "\n" + MARK + "Ample", "\n" + MARK + "Ample\n" + WORDS,
                // A header with no words after it is what the person wrote.
                MARK + "Ample", MARK + "Ample\n", MARK + "Ample\n \n",
                // Words, not a name.
                MARK + repeat("a", AirForward.HEADER_MAX_CHARS + 1) + "\n" + WORDS})
        {
            assertNull(text, AirForward.of(text));
            assertSame(text, text, AirForward.words(text));
        }
        assertEquals(WORDS, AirForward.words(MARK + "Ample\n" + WORDS));
        assertEquals(MARK + "Birch", AirForward.words(MARK + "Ample\n" + MARK + "Birch"));
        // Spaces before the mark and a line end of another system change nothing.
        assertEquals(WORDS, AirForward.words(" \t" + MARK + "Ample\r\n" + WORDS));
        assertEquals(Collections.singletonList(PERSON_A), said(AirForward.of(MARK + "Ample\r\n" + WORDS)));
    }

    // ---- where it is drawn ----

    @Test
    public void the_bubble_says_where_it_came_from_and_the_words_stand_without_the_header()
    {
        final String transcript = code("AirTranscript.java");
        for (final String bind : new String[]{"static void bindText(", "static void bindGroupText("})
        {
            final String body = bare(body(transcript, bind));
            assertTrue(bind, body.contains(bare("forwardOf(m, parsed.bodyText)")));
            assertTrue(bind, body.contains(bare("AirLongText.isCut(shown == null ? parsed.bodyText : shown.words)")));
            // Before the sentence TalkBack says, which takes its words.
            final int line = body.indexOf("bindForward(views,shown==null?null:shown.line,");
            assertTrue(bind, line > 0);
            assertTrue(bind, line < Math.max(body.indexOf("bindState("), body.indexOf("bindGroupState(")));
        }
        // A service line is never read as a message.
        assertTrue(bare(body(transcript, "static void bindGroupText(")).contains(
                bare("final AirForward.Shown shown = line || parsed == null ? null : forwardOf(m, parsed.bodyText);")));
        final String line = bare(body(transcript, "private static void bindForward("));
        assertTrue(line.contains(bare("views.forward.setVisibility(forward == null ? View.GONE : View.VISIBLE);")));
        assertTrue(line.contains(bare("new SpannableString(forwardLine(context, forward, authorLabel))")));
        assertTrue(line.contains(bare("views.forward.setTextColor(AirUi.color(context, fill.meta));")));
        // The search of the chat is marked in it, as it is in the words.
        assertTrue(line.contains(bare("AirSystemLine.markQuery(context, line, search);")));
        assertTrue(bare(body(transcript, "private static CharSequence spokenWords(")).contains(
                bare("views.forward.getText() + SpokenJoin.of(views.forward.getContext()).parts + words")));

        for (final String holder : new String[]{"MessageListHolder_text_incoming_not_read.java",
                                                "MessageListHolder_text_outgoing_not_read.java",
                                                "MessageListHolder_text_outgoing_read.java"})
        {
            final String source = bare(code(holder));
            assertTrue(holder, source.contains(bare("AirLongText.shown(AirForward.words(parsedMessage.bodyText),")));
            assertFalse(holder, source.contains(bare("AirLongText.shown(parsedMessage.bodyText,")));
        }
        assertTrue(bare(code("GroupMentionHelper.java")).contains(bare("AirForward.words(parsed.bodyText)")));
        // The reader of a long text and the copy still have the whole of it.
        for (final String whole : new String[]{"AirLongTextActivity.java", "ToolbarActionMode.java",
                                               "MessageReplyHelper.java"})
        {
            assertFalse(whole, code(whole).contains("AirForward."));
        }
        // A forward writes one header over the words, by the rule of the clients (inbox #113).
        assertTrue(bare(body(code("FavoritesChatHelper.java"), "String written(final boolean toSaved,")).contains(
                bare("return AirForward.write(from, ours, ownName, confirmed, authorLabel, said, toSaved, groupTitle,"
                     + " nobody);")));
    }

    @Test
    public void the_line_is_a_label_in_the_meta_colour_between_the_note_and_the_quote()
    {
        final String entry = BubbleTokens.read("src/main/res/layout/air_entry_text.xml");
        final int line = entry.indexOf("android:id=\"@+id/air_entry_forward\"");
        assertTrue(line > entry.indexOf("android:id=\"@+id/air_entry_note\""));
        assertTrue(line < entry.indexOf("@layout/chat_message_reply_quote"));
        final String view = entry.substring(line, entry.indexOf("/>", line));
        assertTrue(view.contains("android:textAppearance=\"@style/TextAppearance.KQ.Label\""));
        assertTrue(view.contains("android:textColor=\"?attr/kqBubbleOtherMeta\""));
        assertTrue(view.contains("android:importantForAccessibility=\"no\""));
        final String english = BubbleTokens.read("src/main/res/values/strings.xml");
        assertTrue(english.contains("<string name=\"chat_forwarded_from_format\">Forwarded from %1$s</string>"));
        assertTrue(english.contains("<string name=\"chat_forwarded_noname\">Forwarded</string>"));
        final String russian = BubbleTokens.read("src/main/res/values-ru/strings.xml");
        assertTrue(russian.contains("<string name=\"chat_forwarded_from_format\">"
                                    + "\u041F\u0435\u0440\u0435\u0441\u043B\u0430\u043D\u043E"
                                    + " \u043E\u0442 %1$s</string>"));
        assertTrue(russian.contains("<string name=\"chat_forwarded_noname\">"));
    }

    // ---- helpers ----

    private static AirForward forward(final String label)
    {
        final AirForward forward = AirForward.of(MARK + label + "\n" + WORDS);
        assertNotNull(label, forward);
        return forward;
    }

    /** Whom the header lines name, the outer first: "name" or "name | group", "" for nobody. */
    private static List<String> said(final AirForward forward)
    {
        assertNotNull(forward);
        final List<String> all = new ArrayList<>();
        for (final AirForward.Said one : forward.said)
        {
            all.add(one.group == null ? one.name : one.name + " | " + one.group);
        }
        return all;
    }

    private static String isolated(final String name)
    {
        return "\u2068" + name + "\u2069";
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder all = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            all.append(part);
        }
        return all.toString();
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String body(final String source, final String head)
    {
        return ChatPinsTest.body(source, head);
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
