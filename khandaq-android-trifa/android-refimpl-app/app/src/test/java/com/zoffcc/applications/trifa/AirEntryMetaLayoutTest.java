package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.Collections;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 28.11.2026; #102, 01.12.2026): the meta of a bubble (the edited word, the time, our mark) at its end
 * edge, on the last line of the text when that line leaves room for it and the 8 before it within the widest bubble (a
 * narrower bubble grows for it), else on a line of its own under the text. The text is laid out for real here (native
 * graphics), and the rule reads the laid-out last line, so these are the cases of the shared spec: a short line, two
 * lines ending short, a last line that is full, a right-to-left paragraph in a left-to-right screen and the mirror
 * cases, the edited word in the meta, Read more and Retry, a body that is not a text, a picture, a large emoji.
 * Then the direction of a paragraph without a letter in the transcript's own text view (AirTextDirection): figures run
 * left to right in every screen, emoji and signs as the screen does.
 * The views are the framework's at 1dp to 1px; the app's own resources are not loaded in the unit tests.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirEntryMetaLayoutTest
{
    private static final int WIDTH = 360;
    private static final int BODY_PX = 16;
    private static final int CAPTION_PX = 12;
    private static final int MARK_PX = 18;
    private static final int GAP_TO_TEXT = 8;
    private static final int GAP_IN_META = 4;
    /** KHANDAQ (inbox #134): the widest a voice note gets, as on iOS (ChatVoiceMessageView.widest). */
    private static final int VOICE_WIDEST = 240;

    private Context context;

    /** The views of one entry, laid out. */
    private static final class Entry
    {
        AirEntryMetaLayout frame;
        View body;
        TextView edited;
        TextView time;
        View mark;
    }

    @BeforeClass
    public static void installTheEmojiSet()
    {
        // The transcript's text view is an emoji text view, which wants a set installed.
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
    }

    private TextView words(final String text, final int px)
    {
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        view.setIncludeFontPadding(false);
        view.setPadding(0, 0, 0, 0);
        view.setText(text);
        return view;
    }

    private TextView text(final String text)
    {
        final TextView view = words(text, BODY_PX);
        // As air_entry_text: each paragraph aligned by its own direction.
        view.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        return view;
    }

    /** As m_text: the transcript's own text view, with its direction rule, at the size of text(). */
    private TextView entryText(final String text)
    {
        final AirEntryTextView view = new AirEntryTextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, BODY_PX);
        view.setIncludeFontPadding(false);
        view.setPadding(0, 0, 0, 0);
        view.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        view.setText(text);
        return view;
    }

    /** Where the character after the start of {@code part} stands on its line, from the left. */
    private static float x(final TextView text, final String part)
    {
        return text.getLayout().getPrimaryHorizontal(text.getText().toString().indexOf(part) + 1);
    }

    /** An entry whose body is {@code body}, with the edited word and our mark when asked, laid out WIDTH wide. */
    private Entry entry(final View body, final boolean rtlScreen, final boolean edited, final boolean mark)
    {
        final Entry e = new Entry();
        e.frame = new AirEntryMetaLayout(context);
        e.frame.setLayoutDirection(rtlScreen ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        e.body = body;
        e.frame.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        e.edited = words("edited", CAPTION_PX);
        e.edited.setId(R.id.air_entry_edited);
        e.edited.setVisibility(edited ? View.VISIBLE : View.GONE);
        e.frame.addView(e.edited, wrap());
        e.time = words("12:34", CAPTION_PX);
        e.time.setId(R.id.date_time);
        e.frame.addView(e.time, wrap());
        e.mark = new View(context);
        e.mark.setId(R.id.m_icon);
        e.mark.setVisibility(mark ? View.VISIBLE : View.GONE);
        e.frame.addView(e.mark, new LinearLayout.LayoutParams(MARK_PX, MARK_PX));
        layOut(e);
        return e;
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static void layOut(final Entry e)
    {
        layOut(e, WIDTH);
    }

    private static void layOut(final Entry e, final int width)
    {
        e.frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        e.frame.layout(0, 0, width, e.frame.getMeasuredHeight());
    }

    /** As a bubble does: measured in the widest it may be, then laid out in the width its content takes. */
    private static void layOutInBubble(final Entry e, final int widest)
    {
        e.frame.measure(View.MeasureSpec.makeMeasureSpec(widest, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        layOut(e, e.frame.getMeasuredWidth());
    }

    /** As a text with a mention or an emoji picture in it: what changes in it changes inside the layout it has. */
    private Entry spannableEntry(final CharSequence words)
    {
        return spannableEntry(words, words.length());
    }

    /** The same, bold from {@code boldFrom} before it is measured for the first time. */
    private Entry spannableEntry(final CharSequence words, final int boldFrom)
    {
        final TextView text = text("");
        text.setText(new SpannableString(words), TextView.BufferType.SPANNABLE);
        if (boldFrom < words.length())
        {
            bold(text, boldFrom);
        }
        final Entry e = entry(text, false, false, true);
        // As m_text: it asks for a layout when a span comes on it.
        text.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
        return e;
    }

    private static void bold(final TextView text, final int from)
    {
        ((Spannable) text.getText()).setSpan(new StyleSpan(Typeface.BOLD), from, text.length(),
                                             Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** A letter that is wider when it is bold, whether the widths of letters are whole pixels or not. */
    private static String letters(final int count)
    {
        return String.join("", Collections.nCopies(count, "e"));
    }

    /** The same bubble: as wide and as high, its last line as long, its mark in the same place. */
    private static void assertSameBubble(final Entry expected, final Entry actual)
    {
        final Layout wanted = ((TextView) expected.body).getLayout();
        final Layout layout = ((TextView) actual.body).getLayout();
        assertEquals(wanted.getLineCount(), layout.getLineCount());
        final int last = wanted.getLineCount() - 1;
        assertEquals(wanted.getLineMax(last), layout.getLineMax(last), 0.01f);
        assertEquals(expected.frame.getWidth(), actual.frame.getWidth());
        assertEquals(expected.frame.getHeight(), actual.frame.getHeight());
        assertEquals(expected.frame.isMetaOnLastLine(), actual.frame.isMetaOnLastLine());
        assertEquals(expected.mark.getLeft(), actual.mark.getLeft());
        assertEquals(expected.mark.getTop(), actual.mark.getTop());
        assertEquals(timeBaseline(expected), timeBaseline(actual));
    }

    /** A body that is not a text: a block {@code width} wide and {@code height} high. */
    private LinearLayout block(final int width, final int height)
    {
        final LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(new View(context), new LinearLayout.LayoutParams(width, height));
        return block;
    }

    /** Read more or Retry, as the row under the text holds it. */
    private LinearLayout actions(final Entry e, final String words)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setId(R.id.air_entry_meta);
        row.addView(words(words, CAPTION_PX), wrap());
        e.frame.addView(row, wrap());
        return row;
    }

    private static int metaTop(final Entry e)
    {
        final boolean marked = e.mark.getVisibility() != View.GONE;
        return marked ? Math.min(e.time.getTop(), e.mark.getTop()) : e.time.getTop();
    }

    private static int metaBottom(final Entry e)
    {
        final boolean marked = e.mark.getVisibility() != View.GONE;
        return marked ? Math.max(e.time.getBottom(), e.mark.getBottom()) : e.time.getBottom();
    }

    private static int lastBaseline(final TextView text)
    {
        final Layout layout = text.getLayout();
        return text.getTop() + text.getTotalPaddingTop() + layout.getLineBaseline(layout.getLineCount() - 1);
    }

    private static int timeBaseline(final Entry e)
    {
        return e.time.getTop() + e.time.getBaseline();
    }

    /** The meta's width: the visible pieces 4 apart. */
    private static int metaWidth(final Entry e)
    {
        int width = 0;
        int pieces = 0;
        for (final View piece : new View[]{e.edited, e.time, e.mark})
        {
            if (piece.getVisibility() != View.GONE)
            {
                width += piece.getWidth();
                pieces++;
            }
        }
        return width + Math.max(0, pieces - 1) * GAP_IN_META;
    }

    private static final int FILE_GLYPH = 40;
    private static final int FILE_GAP = 10;

    /**
     * A file's head as chat_file_attachment_row has it: its glyph, then its name over its size line, both as wide as
     * the head leaves them; {@code line} gets the size line.
     */
    private LinearLayout fileHead(final String name, final String size, final TextView[] line)
    {
        final LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.addView(new View(context), new LinearLayout.LayoutParams(FILE_GLYPH, FILE_GLYPH));
        final LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(words(name, BODY_PX), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        line[0] = words(size, CAPTION_PX);
        words.addView(line[0], new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fill.setMarginStart(FILE_GAP);
        head.addView(words, fill);
        return head;
    }

    /** The left of {@code view} in {@code frame}'s coordinates. */
    private static int leftIn(final View frame, final View view)
    {
        int left = 0;
        for (View at = view; at != frame; at = (View) at.getParent())
        {
            left += at.getLeft();
        }
        return left;
    }

    /** The baseline of the last line of {@code text} in {@code frame}'s coordinates. */
    private static int lastBaselineIn(final View frame, final TextView text)
    {
        int top = 0;
        for (View at = text; at != frame; at = (View) at.getParent())
        {
            top += at.getTop();
        }
        final Layout layout = text.getLayout();
        return top + text.getTotalPaddingTop() + layout.getLineBaseline(layout.getLineCount() - 1);
    }

    /** A line of "x" as wide as the body leaves when the meta must not fit beside it. */
    private String fullLine()
    {
        return fullLine('x');
    }

    private String fullLine(final char letter)
    {
        final TextView probe = text("");
        final StringBuilder line = new StringBuilder().append(letter);
        // The longest run of it that still makes one line WIDTH wide: no room left for the meta beside it.
        while (probe.getPaint().measureText(line.toString() + letter) <= WIDTH - 2)
        {
            line.append(letter);
        }
        return line.toString();
    }

    // ---- the cases of the spec ----

    @Test
    public void a_short_line_has_the_meta_on_it_at_the_trailing_edge()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(1, text.getLayout().getLineCount());
        // At the right edge, the mark outermost, the time 4 before it, on the baseline of the line.
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(e.mark.getLeft() - GAP_IN_META, e.time.getRight());
        assertEquals(lastBaseline(text), timeBaseline(e));
        // The mark is centred on the line of the time.
        assertEquals(e.time.getTop() + (e.time.getHeight() - MARK_PX) / 2, e.mark.getTop());
        // No line of its own: the entry is no taller than its text (and the meta in it).
        assertTrue(e.frame.getHeight() <= Math.max(text.getHeight(), e.mark.getBottom()));
        // The text stands at its side, as wide as its words are.
        assertEquals(0, text.getLeft());
        assertTrue(text.getRight() + GAP_TO_TEXT <= e.time.getLeft());
    }

    @Test
    public void a_bubble_is_as_wide_as_its_line_and_the_meta_after_it_and_its_text_is_laid_out_once()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        layOutInBubble(e, WIDTH);
        final Layout once = text.getLayout();
        assertTrue(e.frame.isMetaOnLastLine());
        // The line, 8, the meta: not a pixel more.
        assertEquals((int) Math.ceil(once.getLineMax(0)) + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertEquals(e.frame.getWidth(), e.mark.getRight());
        // The second measure, in the width the bubble takes, reads the lines of the first.
        layOut(e, e.frame.getWidth());
        assertSame(once, text.getLayout());
        assertTrue(e.frame.isMetaOnLastLine());
    }

    @Test
    public void a_bubble_narrower_than_the_widest_grows_for_the_meta_of_its_last_line()
    {
        // The last line is the widest of the bubble, and there is room for the meta beside it.
        final TextView text = text("Salam\nto everyone in here");
        final Entry e = entry(text, false, false, true);
        layOutInBubble(e, WIDTH);
        assertEquals(2, text.getLayout().getLineCount());
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals((int) Math.ceil(text.getLayout().getLineMax(1)) + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertEquals(lastBaseline(text), timeBaseline(e));

        // A last line shorter than the one above it takes the meta without growing, when the room is already there.
        final TextView shorter = text("A line that is the widest\nshort");
        final Entry room = entry(shorter, false, false, true);
        layOutInBubble(room, WIDTH);
        assertTrue(room.frame.isMetaOnLastLine());
        assertEquals((int) Math.ceil(shorter.getLayout().getLineMax(0)), room.frame.getWidth());
        assertEquals(room.frame.getWidth(), room.mark.getRight());
    }

    @Test
    public void a_bubble_that_may_not_grow_takes_a_line_for_its_meta_and_is_as_wide_as_the_text()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        final int line = (int) Math.ceil(text.getLayout().getLineMax(0));
        final int needed = line + GAP_TO_TEXT + metaWidth(e);
        layOutInBubble(e, needed);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(needed, e.frame.getWidth());
        // One pixel less in the widest bubble: the next line, at the same end edge.
        layOutInBubble(e, needed - 1);
        assertFalse(e.frame.isMetaOnLastLine());
        assertTrue(e.frame.isMetaOnOwnLine());
        assertEquals(Math.max(line, metaWidth(e)), e.frame.getWidth());
        assertEquals(e.frame.getWidth(), e.mark.getRight());
        assertEquals(text.getBottom(), metaTop(e));
    }

    @Test
    public void a_long_text_is_broken_in_the_widest_bubble_and_what_its_lines_leave_is_cut_off()
    {
        final TextView text = text("The words of a message that takes more than the one line it would have in a screen "
                                   + "as wide as this one is");
        final Entry e = entry(text, false, false, true);
        layOutInBubble(e, WIDTH);
        final Layout layout = text.getLayout();
        assertTrue(layout.getLineCount() > 1);
        int widest = 0;
        for (int i = 0; i < layout.getLineCount(); i++)
        {
            widest = Math.max(widest, (int) Math.ceil(layout.getLineMax(i)));
        }
        final int last = (int) Math.ceil(layout.getLineMax(layout.getLineCount() - 1));
        final int withMeta = last + GAP_TO_TEXT + metaWidth(e);
        assertEquals(withMeta <= WIDTH ? Math.max(widest, withMeta) : widest, e.frame.getWidth());
        assertTrue(e.frame.getWidth() <= WIDTH);
        // Nothing is laid out again for the width the bubble takes.
        layOut(e, e.frame.getWidth());
        assertSame(layout, text.getLayout());
    }

    /** Under the map of a place the words get the width of the bubble at once, and the rows live through a turn. */
    @Test
    public void a_text_whose_bubble_gets_narrower_is_broken_in_the_width_it_has_now()
    {
        final TextView text = text("The words of a message that takes more than the one line it would have in a screen "
                                   + "as wide as this one is");
        final Entry e = entry(text, false, false, true);
        final int before = text.getLayout().getLineCount();
        layOut(e, WIDTH / 2);
        final Layout layout = text.getLayout();
        assertTrue(layout.getLineCount() > before);
        for (int i = 0; i < layout.getLineCount(); i++)
        {
            assertTrue(layout.getLineMax(i) <= WIDTH / 2f);
        }
        assertTrue(text.getRight() <= WIDTH / 2);
        assertEquals(WIDTH / 2, e.mark.getRight());

        // A line that has room in the narrower bubble too is not laid out again.
        final TextView line = text("Salam");
        final Entry one = entry(line, false, false, true);
        final Layout once = line.getLayout();
        layOut(one, WIDTH / 2);
        assertSame(once, line.getLayout());
        assertEquals(WIDTH / 2, one.mark.getRight());
    }

    /** It asks for a layout until it is laid out, and the second measure of its bubble is not the answer to it. */
    @Test
    public void a_new_text_is_laid_out_once_for_both_measures_of_its_bubble()
    {
        final Entry e = spannableEntry("Salam");
        final TextView text = (TextView) e.body;
        text.setText(new SpannableString(String.join(" ", Collections.nCopies(23, letters(4)))),
                     TextView.BufferType.SPANNABLE);
        final int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        e.frame.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.AT_MOST), any);
        final Layout broken = text.getLayout();
        assertTrue(broken.getLineCount() > 1);
        assertTrue(e.frame.getMeasuredWidth() < WIDTH);
        e.frame.measure(View.MeasureSpec.makeMeasureSpec(e.frame.getMeasuredWidth(), View.MeasureSpec.EXACTLY), any);
        assertTrue(text.isLayoutRequested());
        assertSame(broken, text.getLayout());
    }

    /** A mention turns bold after the measure: the lines of the text change inside the layout it keeps. */
    @Test
    public void lines_that_change_inside_the_layout_of_a_text_are_read_again()
    {
        // The last line, which the bubble grows for, stays narrower than the one above it.
        final String words = letters(30) + "\n" + letters(24);
        final Entry e = spannableEntry(words);
        final TextView text = (TextView) e.body;
        layOutInBubble(e, WIDTH);
        final Layout layout = text.getLayout();
        final int plain = e.frame.getWidth();
        bold(text, 31);
        assertTrue(text.isLayoutRequested());
        layOutInBubble(e, WIDTH);
        assertSame("the layout it had", layout, text.getLayout());

        final Entry anew = spannableEntry(words, 31);
        layOutInBubble(anew, WIDTH);
        assertTrue("a wider last line", anew.frame.getWidth() > plain);
        assertSameBubble(anew, e);
        assertEquals((int) Math.ceil(layout.getLineMax(1)) + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertEquals(e.frame.getWidth(), e.mark.getRight());
    }

    /** The same in a bubble that gives the text its width at once, under the map of a place. */
    @Test
    public void a_line_that_becomes_two_inside_the_layout_of_a_text_is_measured_again()
    {
        final String words = fullLine('e');
        final Entry e = spannableEntry(words);
        final TextView text = (TextView) e.body;
        assertEquals(1, text.getLayout().getLineCount());
        assertFalse(e.frame.isMetaOnLastLine());
        bold(text, 0);
        assertTrue(text.isLayoutRequested());
        layOut(e);

        final Entry anew = spannableEntry(words, 0);
        layOut(anew);
        assertEquals(2, ((TextView) anew.body).getLayout().getLineCount());
        assertTrue(anew.frame.isMetaOnLastLine());
        assertSameBubble(anew, e);
    }

    @Test
    public void paragraphs_of_both_directions_each_stand_at_their_own_side_of_the_bubble()
    {
        // Arabic, then Latin: one starts at the right of the bubble, the other at its left.
        final TextView text = text("\u0627\u0644\u0633\u0644\u0627\u0645 \u0639\u0644\u064A\u0643\u0645"
                                   + " \u0648\u0631\u062D\u0645\u0629\nSalam");
        final Entry e = entry(text, false, false, true);
        layOutInBubble(e, WIDTH);
        final Layout layout = text.getLayout();
        assertEquals(Layout.DIR_RIGHT_TO_LEFT, layout.getParagraphDirection(0));
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, layout.getParagraphDirection(1));
        // The text is laid out in the width the bubble takes, so the sides are the bubble's.
        assertEquals(e.frame.getWidth(), layout.getWidth());
        assertEquals(e.frame.getWidth(), Math.round(layout.getLineRight(0)));
        assertEquals(0, Math.round(layout.getLineLeft(1)));
    }

    @Test
    public void read_more_and_retry_stand_under_the_text_and_the_meta_shares_their_line()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        final LinearLayout row = actions(e, "Read more");
        layOut(e);
        assertTrue(e.frame.isMetaBesideActions());
        assertFalse(e.frame.isMetaOnLastLine());
        assertFalse(e.frame.isMetaOnOwnLine());
        // At the start edge right under the text; the meta at the end edge, on the baseline of the words.
        assertEquals(0, row.getLeft());
        assertEquals(text.getBottom(), row.getTop());
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(row.getTop() + row.getChildAt(0).getTop() + row.getChildAt(0).getBaseline(), timeBaseline(e));
        // In a bubble of its own width: the row, 8 and the meta.
        layOutInBubble(e, WIDTH);
        assertEquals(row.getWidth() + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());

        // No 8 left beside the row: the meta goes to the line under it.
        layOutInBubble(e, row.getWidth() + GAP_TO_TEXT + metaWidth(e) - 1);
        assertFalse(e.frame.isMetaBesideActions());
        assertTrue(e.frame.isMetaOnOwnLine());
        assertEquals(row.getBottom(), metaTop(e));
        assertEquals(e.frame.getWidth(), e.mark.getRight());

        // Mirrored: the row at the right, the meta at the left edge.
        final TextView arabic = text("\u0627\u0644\u0633\u0644\u0627\u0645");
        final Entry rtl = entry(arabic, true, false, true);
        final LinearLayout other = actions(rtl, "\u0627\u0642\u0631\u0623");
        layOut(rtl);
        assertTrue(rtl.frame.isMetaBesideActions());
        assertEquals(WIDTH, other.getRight());
        assertEquals(0, rtl.mark.getLeft());

        // A row that is gone takes no room, and the meta is back on the line of the text.
        row.setVisibility(View.GONE);
        layOut(e);
        assertTrue(e.frame.isMetaOnLastLine());
    }

    @Test
    public void two_lines_ending_short_have_the_meta_on_the_second()
    {
        final TextView text = text(fullLine() + " short");
        final Entry e = entry(text, false, false, false);
        assertEquals(2, text.getLayout().getLineCount());
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(lastBaseline(text), timeBaseline(e));
        assertTrue(timeBaseline(e) > text.getTop() + text.getLayout().getLineBottom(0));
        // Without a mark (theirs) the time itself ends at the edge.
        assertEquals(WIDTH, e.time.getRight());
    }

    @Test
    public void a_full_last_line_puts_the_meta_on_a_line_of_its_own_under_the_text()
    {
        final TextView text = text(fullLine());
        final Entry e = entry(text, false, false, true);
        assertEquals(1, text.getLayout().getLineCount());
        assertFalse(e.frame.isMetaOnLastLine());
        assertTrue(e.frame.isMetaOnOwnLine());
        // Right under the text, at the trailing edge, the line as tall as the meta.
        assertEquals(text.getBottom(), metaTop(e));
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(text.getHeight() + (metaBottom(e) - metaTop(e)), e.frame.getHeight());
    }

    @Test
    public void the_rule_reads_the_room_left_on_the_line_not_the_characters()
    {
        // The same count of characters, narrow and wide: only the room on the line decides.
        final String narrow = "iiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiiii";
        final String wide = "WWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW";
        final TextView probe = text("");
        assertTrue(probe.getPaint().measureText(narrow) < WIDTH / 2f);
        final Entry thin = entry(text(narrow), false, false, true);
        assertTrue(thin.frame.isMetaOnLastLine());
        final TextView wideText = text(wide);
        final Entry thick = entry(wideText, false, false, true);
        final Layout layout = wideText.getLayout();
        final float room = WIDTH - layout.getLineRight(layout.getLineCount() - 1);
        assertEquals(room >= GAP_TO_TEXT + metaWidth(thick), thick.frame.isMetaOnLastLine());
    }

    @Test
    public void the_gap_before_the_meta_is_8()
    {
        // The caption of a picture is as wide as the picture, so its line is read in the whole of its box.
        final TextView text = text("Salam");
        final int whole = View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY);
        final int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        text.measure(whole, any);
        // A meta that leaves exactly the gap on the line fits; one pixel wider does not.
        final float lineRight = text.getLayout().getLineRight(0);
        final int exact = (int) Math.floor(WIDTH - lineRight - GAP_TO_TEXT);
        assertTrue(AirEntryMetaLayout.fitsOnLastLine(text.getLayout(), 0, WIDTH, false, exact, GAP_TO_TEXT));
        assertFalse(AirEntryMetaLayout.fitsOnLastLine(text.getLayout(), 0, WIDTH, false, exact + 1, GAP_TO_TEXT));
        // The same in a right-to-left screen, on the left of a right-to-left line.
        final TextView arabic = text("السلام");
        arabic.measure(whole, any);
        final float lineLeft = arabic.getLayout().getLineLeft(0);
        assertTrue(lineLeft > GAP_TO_TEXT);
        final int mirrored = (int) Math.floor(lineLeft - GAP_TO_TEXT);
        assertTrue(AirEntryMetaLayout.fitsOnLastLine(arabic.getLayout(), 0, WIDTH, true, mirrored, GAP_TO_TEXT));
        assertFalse(AirEntryMetaLayout.fitsOnLastLine(arabic.getLayout(), 0, WIDTH, true, mirrored + 1, GAP_TO_TEXT));
        // No text laid out: never on its line.
        assertFalse(AirEntryMetaLayout.fitsOnLastLine(null, 0, WIDTH, false, 1, GAP_TO_TEXT));
    }

    @Test
    public void a_right_to_left_paragraph_in_a_left_to_right_screen_takes_a_line_for_its_meta()
    {
        final TextView text = text("السلام عليكم");
        final Entry e = entry(text, false, false, true);
        final Layout layout = text.getLayout();
        assertEquals(Layout.DIR_RIGHT_TO_LEFT, layout.getParagraphDirection(0));
        // It stands at the side of its own direction, the right edge, so the right side of its line has no room.
        assertEquals(WIDTH, text.getRight());
        assertFalse(e.frame.isMetaOnLastLine());
        assertTrue(e.frame.isMetaOnOwnLine());
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(text.getBottom(), metaTop(e));
        // However wide the bubble may be: it is as wide as the words, the meta under them.
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnOwnLine());
        assertEquals(Math.max((int) Math.ceil(text.getLayout().getLineMax(0)), metaWidth(e)), e.frame.getWidth());
    }

    @Test
    public void in_a_right_to_left_screen_the_meta_stands_at_the_left_mirrored()
    {
        final TextView text = text("السلام عليكم");
        final Entry e = entry(text, true, true, true);
        assertTrue(e.frame.isMetaOnLastLine());
        // The trailing edge is the left one: the mark outermost, then the time, then edited, 4 apart.
        assertEquals(0, e.mark.getLeft());
        assertEquals(e.mark.getRight() + GAP_IN_META, e.time.getLeft());
        assertEquals(e.time.getRight() + GAP_IN_META, e.edited.getLeft());
        assertEquals(lastBaseline(text), timeBaseline(e));
        // And the text, at the right edge, ends to the right of the meta, 8 or more after it.
        assertEquals(WIDTH, text.getRight());
        assertTrue(text.getLeft() + text.getLayout().getLineLeft(0) >= e.edited.getRight() + GAP_TO_TEXT);
        // The same in a bubble of its own width.
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(0, e.mark.getLeft());
        assertEquals(e.frame.getWidth(), text.getRight());
        assertEquals((int) Math.ceil(text.getLayout().getLineMax(0)) + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
    }

    @Test
    public void a_left_to_right_paragraph_in_a_right_to_left_screen_takes_a_line_for_its_meta()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, true, false, true);
        final Layout layout = text.getLayout();
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, layout.getParagraphDirection(0));
        assertEquals(0, text.getLeft());
        assertEquals(0, Math.round(layout.getLineLeft(0)));
        assertFalse(e.frame.isMetaOnLastLine());
        assertEquals(0, e.mark.getLeft());
        assertEquals(text.getBottom(), metaTop(e));
    }

    @Test
    public void the_edited_word_leads_the_meta_before_the_time()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, true, true);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(e.mark.getLeft() - GAP_IN_META, e.time.getRight());
        assertEquals(e.time.getLeft() - GAP_IN_META, e.edited.getRight());
        // On one baseline with the time and the text.
        assertEquals(e.edited.getTop() + e.edited.getBaseline(), timeBaseline(e));
        assertEquals(lastBaseline(text), timeBaseline(e));
    }

    @Test
    public void the_meta_of_a_failed_or_edited_entry_that_does_not_fit_goes_under_it_whole()
    {
        final TextView text = text(fullLine());
        final Entry e = entry(text, false, true, true);
        assertTrue(e.frame.isMetaOnOwnLine());
        assertTrue(e.edited.getTop() >= text.getBottom() - 1);
        assertEquals(e.time.getLeft() - GAP_IN_META, e.edited.getRight());
    }

    @Test
    public void a_body_that_is_not_a_text_is_narrowed_by_the_meta_which_stands_level_with_its_bottom()
    {
        final View file = block(100, 48);
        final Entry e = entry(file, false, false, true);
        final int meta = metaWidth(e);
        assertFalse(e.frame.isMetaOnLastLine());
        assertFalse(e.frame.isMetaOnOwnLine());
        // body trailing <= meta leading - 8, and the meta at the edge, its bottom the body's.
        assertEquals(WIDTH - meta - GAP_TO_TEXT, file.getWidth());
        assertTrue(file.getRight() <= e.time.getLeft() - GAP_TO_TEXT);
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(file.getBottom(), Math.max(e.time.getBottom(), e.mark.getBottom()));
        assertEquals(48, e.frame.getHeight());

        // Mirrored in a right-to-left screen: the body from the right, the meta at the left edge.
        final View other = block(100, 48);
        final Entry rtl = entry(other, true, false, true);
        assertEquals(WIDTH, other.getRight());
        assertEquals(0, rtl.mark.getLeft());
        assertTrue(other.getLeft() >= rtl.time.getRight() + GAP_TO_TEXT);
    }

    @Test
    public void a_bubble_of_a_file_is_as_wide_as_it_and_the_meta_and_a_wide_one_has_the_meta_under_it()
    {
        final View file = block(100, 48);
        final Entry e = entry(file, false, false, true);
        layOutInBubble(e, WIDTH);
        assertEquals(100 + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertEquals(100, file.getWidth());

        // It leaves less than the gap beside it: a line of its own, and the body has the whole width.
        final View wide = block(WIDTH - metaWidth(e) - GAP_TO_TEXT + 1, 48);
        final Entry under = entry(wide, false, false, true);
        layOutInBubble(under, WIDTH);
        assertTrue(under.frame.isMetaOnOwnLine());
        assertEquals(wide.getBottom(), metaTop(under));
        assertEquals(under.frame.getWidth(), under.mark.getRight());
        assertEquals(48 + metaBottom(under) - metaTop(under), under.frame.getHeight());
    }

    @Test
    public void a_file_s_meta_ends_the_line_it_names_by_the_rule_of_the_text()
    {
        final TextView[] size = new TextView[1];
        final LinearLayout head = fileHead("report.pdf", "PDF \u00b7 49 KB", size);
        final Entry e = entry(head, false, false, true);
        e.frame.setMetaAnchor(size[0]);
        layOut(e);
        assertTrue(e.frame.isMetaOnAnchor());
        assertFalse(e.frame.isMetaOnOwnLine());
        // On the size line's baseline at its end edge; the head keeps the whole width and the meta adds no height.
        assertEquals(lastBaselineIn(e.frame, size[0]), timeBaseline(e));
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(WIDTH, head.getWidth());
        assertEquals(head.getHeight(), e.frame.getHeight());
        assertTrue(leftIn(e.frame, size[0]) + size[0].getLayout().getLineRight(0) + GAP_TO_TEXT <= e.time.getLeft());

        // Mirrored in a right-to-left screen: at the line's left edge.
        final TextView[] arabic = new TextView[1];
        final LinearLayout other = fileHead("\u062a\u0642\u0631\u064a\u0631.pdf",
                                            "\u0645\u0644\u0641 \u00b7 \u0664\u0669 \u0643.\u0628.", arabic);
        final Entry rtl = entry(other, true, false, true);
        rtl.frame.setMetaAnchor(arabic[0]);
        layOut(rtl);
        assertTrue(rtl.frame.isMetaOnAnchor());
        assertEquals(0, rtl.mark.getLeft());
        assertEquals(lastBaselineIn(rtl.frame, arabic[0]), timeBaseline(rtl));
    }

    @Test
    public void a_file_s_bubble_grows_for_the_meta_of_its_line_and_takes_the_old_place_when_it_may_not()
    {
        // The size line is the widest of the head: the bubble grows by the gap and the meta.
        final TextView[] size = new TextView[1];
        final LinearLayout head = fileHead("a.pdf", "PDF \u00b7 49 KB", size);
        final Entry e = entry(head, false, false, true);
        e.frame.setMetaAnchor(size[0]);
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnAnchor());
        final int line = (int) Math.ceil(size[0].getLayout().getLineWidth(0));
        assertEquals(FILE_GLYPH + FILE_GAP + line + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertEquals(e.frame.getWidth(), e.mark.getRight());

        // A name wider than the line and the meta: no growth.
        final TextView[] small = new TextView[1];
        final LinearLayout named = fileHead("a rather long name of a file.pdf", "PDF \u00b7 1 KB", small);
        final Entry wide = entry(named, false, false, true);
        wide.frame.setMetaAnchor(small[0]);
        layOutInBubble(wide, WIDTH);
        assertTrue(wide.frame.isMetaOnAnchor());
        final LinearLayout alone = fileHead("a rather long name of a file.pdf", "PDF \u00b7 1 KB", new TextView[1]);
        alone.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.AT_MOST),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertTrue(alone.getMeasuredWidth() < WIDTH);
        assertEquals(alone.getMeasuredWidth(), wide.frame.getWidth());

        // The widest bubble has no room for them: the meta under the body, as without the line.
        final TextView[] tight = new TextView[1];
        final LinearLayout narrow = fileHead("a.pdf", "PDF \u00b7 49 KB", tight);
        final Entry under = entry(narrow, false, false, true);
        under.frame.setMetaAnchor(tight[0]);
        layOutInBubble(under, FILE_GLYPH + FILE_GAP + line + GAP_TO_TEXT + metaWidth(e) - 1);
        assertFalse(under.frame.isMetaOnAnchor());
        assertTrue(under.frame.isMetaOnOwnLine());
        assertEquals(narrow.getBottom(), metaTop(under));

        // A line that is not shown: beside the body, level with its bottom, as without one.
        final TextView[] gone = new TextView[1];
        final LinearLayout hidden = fileHead("report.pdf", "PDF \u00b7 49 KB", gone);
        gone[0].setVisibility(View.GONE);
        final Entry beside = entry(hidden, false, false, true);
        beside.frame.setMetaAnchor(gone[0]);
        layOut(beside);
        assertFalse(beside.frame.isMetaOnAnchor());
        assertTrue(hidden.getRight() <= beside.time.getLeft() - GAP_TO_TEXT);
        assertEquals(hidden.getBottom(), metaBottom(beside));
    }

    @Test
    public void new_words_on_a_file_s_line_lay_its_meta_out_again_and_the_same_words_do_not()
    {
        // The 0.2.115 regression pass (19.12.2026): a file whose size changed on the way had its time over its new
        // size, as the meta kept the end the old, shorter words left it.
        final TextView[] size = new TextView[1];
        final LinearLayout head = fileHead("kq_ui.xml", "XML \u00b7 6 KB", size);
        final Entry e = entry(head, false, false, true);
        e.frame.setMetaAnchor(size[0]);
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnAnchor());

        // The framework's own: a line as wide as its row takes new words of the same height in place, with no layout.
        size[0].setText("XML \u00b7 16 KB");
        assertFalse(e.frame.isLayoutRequested());

        AirEntryMetaLayout.setAnchorWords(size[0], "XML \u00b7 1,016 KB");
        assertTrue(e.frame.isLayoutRequested());
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnAnchor());
        assertTrue(leftIn(e.frame, size[0]) + size[0].getLayout().getLineRight(0) + GAP_TO_TEXT <= e.time.getLeft());

        // The same words again, as a file under way is drawn each second: no layout for them.
        AirEntryMetaLayout.setAnchorWords(size[0], "XML \u00b7 1,016 KB");
        assertFalse(e.frame.isLayoutRequested());
        // None either: no words where there were none.
        final TextView[] empty = new TextView[1];
        final Entry quiet = entry(fileHead("a.pdf", "", empty), false, false, true);
        AirEntryMetaLayout.setAnchorWords(empty[0], null);
        layOut(quiet);
        AirEntryMetaLayout.setAnchorWords(empty[0], "");
        assertFalse(quiet.frame.isLayoutRequested());
    }

    @Test
    public void a_voice_note_takes_the_widest_bubble_up_to_240_and_leaves_the_meta_its_room()
    {
        final View player = new View(context);
        player.setMinimumHeight(48);
        final Entry e = entry(player, false, false, true);
        e.frame.setElastic(true);
        // A bubble that leaves it less than 240: all of it.
        layOutInBubble(e, 280);
        assertEquals(280, e.frame.getWidth());
        assertEquals(280 - GAP_TO_TEXT - metaWidth(e), player.getWidth());
        assertFalse(e.frame.isMetaOnOwnLine());
        assertEquals(player.getBottom(), metaBottom(e));
        // KHANDAQ (inbox #134): a wider one, 240 of it, as on iOS, and the bubble no wider than the note and its meta.
        layOutInBubble(e, WIDTH);
        assertEquals(VOICE_WIDEST, player.getWidth());
        assertEquals(VOICE_WIDEST + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertFalse(e.frame.isMetaOnOwnLine());
        assertEquals(player.getBottom(), metaBottom(e));
    }

    /**
     * KHANDAQ (inbox #134): on a tablet the widest bubble is up to 520 (kq_size_bubble_measure); a voice note took all
     * of it, its wave stretched over the whole bubble. It is 240 wide there too, the meta beside it.
     */
    @Test
    @Config(qualifiers = "sw600dp-w600dp-h960dp-port-mdpi")
    public void on_a_tablet_sw600dp_a_voice_note_is_240_wide_not_the_widest_bubble()
    {
        assertVoiceNoteInTheWidestBubbleOfTheScreen();
    }

    @Test
    @Config(qualifiers = "sw720dp-w1280dp-h720dp-land-mdpi")
    public void on_a_tablet_sw720dp_a_voice_note_is_240_wide_not_the_widest_bubble()
    {
        assertVoiceNoteInTheWidestBubbleOfTheScreen();
    }

    /** A voice note in the widest bubble of this screen (dp are pixels here: mdpi), as AirBubbleWidth gives it. */
    private void assertVoiceNoteInTheWidestBubbleOfTheScreen()
    {
        final int screen = context.getResources().getDisplayMetrics().widthPixels;
        // air_bubble_margin is 16 on a tablet; no tile beside the bubble of a conversation; the column is the whole log
        // (inbox #138).
        final int widest = AirBubbleWidth.widest(AirBubbleWidth.column(screen), 16, 0, 520, 1f);
        final View player = new View(context);
        player.setMinimumHeight(48);
        final Entry e = entry(player, false, false, true);
        e.frame.setElastic(true);
        layOutInBubble(e, widest);
        assertTrue("the widest bubble " + widest, widest > VOICE_WIDEST + GAP_TO_TEXT + metaWidth(e));
        assertEquals(VOICE_WIDEST, player.getWidth());
        assertEquals(VOICE_WIDEST + GAP_TO_TEXT + metaWidth(e), e.frame.getWidth());
        assertFalse(e.frame.isMetaOnOwnLine());
        assertEquals(player.getBottom(), metaBottom(e));
    }

    @Test
    public void a_call_row_is_a_block_the_meta_stands_beside()
    {
        final TextView call = text("Outgoing call");
        final Entry e = entry(call, false, false, true);
        assertTrue(e.frame.isMetaOnLastLine());
        e.frame.setTextBody(false);
        layOut(e);
        assertFalse(e.frame.isMetaOnLastLine());
        assertFalse(e.frame.isMetaOnOwnLine());
        assertEquals(WIDTH - metaWidth(e) - GAP_TO_TEXT, call.getWidth());
        assertEquals(call.getBottom(), Math.max(e.time.getBottom(), e.mark.getBottom()));
        // A recycled row back to a text reads its last line again.
        e.frame.setTextBody(true);
        layOut(e);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(lastBaseline(call), timeBaseline(e));
    }

    /** A picture {@code width} by {@code height} and a caption under it, as the body of a photo holds them. */
    private LinearLayout photo(final View picture, final int width, final int height, final TextView caption)
    {
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(picture, new LinearLayout.LayoutParams(width, height));
        if (caption != null)
        {
            body.addView(caption, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return body;
    }

    @Test
    public void a_photo_with_a_caption_has_the_meta_on_the_caption_by_the_rule_of_the_text()
    {
        final View picture = new View(context);
        final TextView caption = text("A caption");
        final LinearLayout body = photo(picture, WIDTH, 120, caption);
        final Entry e = entry(body, false, false, true);
        e.frame.setPicture(picture, WIDTH, 120);
        e.frame.setTailText(caption);
        layOut(e);
        // The picture is as wide as the bubble, the caption as the picture.
        assertEquals(WIDTH, body.getWidth());
        assertEquals(WIDTH, picture.getWidth());
        assertEquals(WIDTH, caption.getWidth());
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(body.getTop() + caption.getTop() + caption.getTotalPaddingTop()
                     + caption.getLayout().getLineBaseline(0), timeBaseline(e));
        // 8 under the caption: the picture's bubble has no padding of its own.
        assertEquals(Math.max(body.getBottom(), metaBottom(e)) + AirEntryMetaLayout.UNDER_PICTURE_BOTTOM_DP,
                     e.frame.getHeight());

        // A caption whose last line is full: the meta on the next line, at the caption's end edge. Its height is the
        // same, so the caption asks for no pass; the bind of a row sets the time with it (AirFileEntry), which asks.
        caption.setText(fullLine());
        e.time.setText("12:34");
        layOut(e);
        assertTrue(e.frame.isMetaOnOwnLine());
        assertEquals(body.getBottom(), metaTop(e));
        assertEquals(WIDTH, e.mark.getRight());

        // A caption that is gone leaves a picture alone.
        caption.setVisibility(View.GONE);
        e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
        layOut(e);
        assertFalse(e.frame.isMetaOnLastLine());
        assertFalse(e.frame.isMetaOnOwnLine());
        assertEquals(body.getBottom(), e.frame.getHeight());
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): under a caption of ours that did not go with its
     * photo stands the mark of one not sent, the last line of the body: the meta follows that line as it follows the
     * caption's last line without it, and the caption keeps its lines. Without the caption the mark is no tail.
     */
    @Test
    public void a_caption_that_did_not_go_has_the_meta_on_the_line_of_its_mark()
    {
        final View picture = new View(context);
        final TextView caption = text("A caption");
        final LinearLayout body = photo(picture, WIDTH, 120, caption);
        final TextView notSent = words("not sent", CAPTION_PX);
        notSent.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        body.addView(notSent, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        final Entry e = entry(body, false, false, true);
        e.frame.setPicture(picture, WIDTH, 120);
        e.frame.setTailText(caption);
        e.frame.setTailMark(notSent);
        layOut(e);
        assertEquals(1, caption.getLayout().getLineCount());
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals("on the line of the mark", body.getTop() + lastBaseline(notSent), timeBaseline(e));
        assertEquals(Math.max(body.getBottom(), metaBottom(e)) + AirEntryMetaLayout.UNDER_PICTURE_BOTTOM_DP,
                     e.frame.getHeight());

        // A caption that went: no mark, the meta on the caption's last line again.
        notSent.setVisibility(View.GONE);
        layOut(e);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(body.getTop() + lastBaseline(caption), timeBaseline(e));

        // No caption: the picture alone, whatever the mark.
        notSent.setVisibility(View.VISIBLE);
        caption.setVisibility(View.GONE);
        e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
        layOut(e);
        assertFalse(e.frame.isMetaOnLastLine());
        assertFalse(e.frame.isMetaOnOwnLine());
    }

    /**
     * The state and the actions of a file under its picture, as chat_file_attachment_row holds them: the bar, the line
     * of state, then the actions (air_file_actions), each 48 high with 16 after its words.
     */
    private LinearLayout fileRow(final String action)
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.addView(new View(context), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 6));
        row.addView(words("2.8 MB of 4.7 MB", CAPTION_PX), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout actions = new LinearLayout(context);
        actions.setId(R.id.air_file_actions);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        final TextView word = words(action, BODY_PX);
        word.setId(R.id.air_file_cancel);
        word.setMinHeight(48);
        word.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        word.setPaddingRelative(0, 0, 16, 0);
        actions.addView(word, wrap());
        row.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * KHANDAQ (inbox #228): under a photo or a video the time and the mark end the line of its action (Save to phone,
     * Cancel), on the baseline of its words, at the side under a picture; the bar and the state keep the whole width
     * and the block keeps its height. An action that leaves no room for them puts them on the line under it.
     */
    @Test
    public void under_a_picture_the_meta_ends_the_line_of_the_files_action()
    {
        final int side = AirEntryMetaLayout.UNDER_PICTURE_SIDE_DP;
        for (final boolean rtl : new boolean[]{false, true})
        {
            final View picture = new View(context);
            final LinearLayout body = photo(picture, WIDTH, 120, null);
            final LinearLayout row = fileRow("Cancel");
            body.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
            final Entry e = entry(body, rtl, false, true);
            e.frame.setPicture(picture, WIDTH, 120);
            e.frame.setRow(row);
            layOut(e);
            final View actions = row.getChildAt(2);
            final TextView word = (TextView) ((ViewGroup) actions).getChildAt(0);
            assertTrue(e.frame.isMetaOnRowActions());
            assertFalse(e.frame.isMetaOnOwnLine());
            assertEquals(body.getTop() + row.getTop() + actions.getTop() + word.getTop() + word.getBaseline(),
                         timeBaseline(e));
            assertEquals(rtl ? side : WIDTH - side, rtl ? e.mark.getLeft() : e.mark.getRight());
            assertEquals("the bar keeps the width under the picture", WIDTH - 2 * side, row.getChildAt(0).getWidth());
            assertEquals(body.getBottom() + AirEntryMetaLayout.UNDER_PICTURE_BOTTOM_DP, e.frame.getHeight());

            // Words that leave no room for the meta: it takes the line under them, at the same edge.
            word.setText(fullLine());
            layOut(e);
            assertFalse(e.frame.isMetaOnRowActions());
            assertTrue(e.frame.isMetaOnOwnLine());
            assertEquals(body.getBottom(), metaTop(e));
            assertEquals(rtl ? side : WIDTH - side, rtl ? e.mark.getLeft() : e.mark.getRight());
        }
    }

    @Test
    public void over_a_picture_with_nothing_under_it_the_meta_stands_on_a_plate_6_from_its_end_corner()
    {
        for (final boolean rtl : new boolean[]{false, true})
        {
            final View picture = new View(context);
            final Entry e = entry(photo(picture, 200, 150, null), rtl, false, true);
            e.frame.setPicture(picture, 200, 150);
            e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
            e.frame.setPlateColor(0x8C000000);
            layOut(e, 200);
            assertTrue(e.frame.isMetaOver());
            assertEquals(150, e.frame.getHeight());
            final RectF plate = e.frame.plate();
            assertEquals(150 - 6, Math.round(plate.bottom));
            assertEquals(rtl ? 6 : 200 - 6, Math.round(rtl ? plate.left : plate.right));
            // Padding 6 at the sides, 2 over and under the meta.
            assertEquals(metaWidth(e) + 2 * 6, Math.round(plate.width()));
            assertEquals(metaBottom(e) - metaTop(e) + 2 * 2, Math.round(plate.height()));
            assertEquals(rtl ? 12 : 200 - 12, rtl ? e.mark.getLeft() : e.mark.getRight());
            assertEquals(150 - 6 - 2, metaBottom(e));
        }
    }

    @Test
    public void the_length_of_a_video_stands_in_the_top_start_corner_of_its_picture()
    {
        for (final boolean rtl : new boolean[]{false, true})
        {
            final View picture = new View(context);
            final Entry e = entry(photo(picture, 200, 150, null), rtl, false, true);
            final TextView length = words("0:04", CAPTION_PX);
            length.setId(R.id.air_media_length);
            e.frame.addView(length, wrap());
            e.frame.setPicture(picture, 200, 150);
            e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
            layOut(e, 200);
            assertEquals(6, length.getTop());
            assertEquals(rtl ? 200 - 6 : 6, rtl ? length.getRight() : length.getLeft());
        }
    }

    @Test
    public void a_picture_wider_than_the_bubble_is_taken_down_in_proportion()
    {
        final View picture = new View(context);
        final Entry e = entry(photo(picture, 300, 150, null), false, false, true);
        e.frame.setPicture(picture, 300, 150);
        e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
        assertEquals(200, e.frame.pictureWidth(200));
        assertEquals(300, e.frame.pictureWidth(WIDTH));
        layOut(e, 200);
        assertEquals(200, picture.getWidth());
        assertEquals(100, picture.getHeight());
        // And back, in a wider log.
        layOut(e, 300);
        assertEquals(300, picture.getWidth());
        assertEquals(150, picture.getHeight());
    }

    @Test
    public void the_meta_of_a_large_emoji_stands_on_a_plate_2_under_it_at_its_end_edge()
    {
        for (final boolean ours : new boolean[]{false, true})
        {
            for (final boolean rtl : new boolean[]{false, true})
            {
                final View emoji = block(150, 60);
                final Entry e = entry(emoji, rtl, false, true);
                e.frame.setPlace(AirEntryMetaLayout.Place.UNDER, ours);
                e.frame.setPlateColor(0xFFE6E2D8);
                layOutInBubble(e, WIDTH);
                final String at = ours + " " + rtl;
                final RectF plate = e.frame.plate();
                assertEquals(at, 150, e.frame.getWidth());
                assertEquals(at, 60 + 2, Math.round(plate.top));
                assertEquals(at, e.frame.getHeight(), Math.round(plate.bottom));
                assertEquals(at, metaWidth(e) + 2 * 10, Math.round(plate.width()));
                assertEquals(at, metaBottom(e) - metaTop(e) + 2 * 4, Math.round(plate.height()));
                assertEquals(at, rtl ? 0 : 150, Math.round(rtl ? plate.left : plate.right));
            }
        }
    }

    @Test
    public void an_emoji_narrower_than_the_plate_stands_at_its_own_side_of_it()
    {
        final View emoji = block(20, 20);
        final Entry e = entry(emoji, false, false, true);
        e.frame.setPlace(AirEntryMetaLayout.Place.UNDER, true);
        layOutInBubble(e, WIDTH);
        // Ours at the end edge, which is the plate's too.
        assertEquals(metaWidth(e) + 2 * 10, e.frame.getWidth());
        assertEquals(e.frame.getWidth(), emoji.getRight());
        e.frame.setPlace(AirEntryMetaLayout.Place.UNDER, false);
        layOutInBubble(e, WIDTH);
        assertEquals(0, emoji.getLeft());
        final Rect box = new Rect();
        e.frame.bodyBox(box);
        assertEquals(new Rect(0, 0, 20, 20), box);
    }

    @Test
    public void a_mark_that_is_gone_takes_no_room()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, false);
        assertEquals(WIDTH, e.time.getRight());
        assertEquals(0, e.mark.getWidth());
    }

    // ---- reactions inside the bubble (redesign v2, C03; design/DESIGN.md, Reactions) ----

    /** A reaction chip of a size of its own, as tall as the kit's pill. */
    private static final class Pill extends View
    {
        private final int width;

        Pill(final Context context, final int width)
        {
            super(context);
            this.width = width;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(CHIP_HEIGHT, heightMeasureSpec));
        }
    }

    private static final int CHIP_HEIGHT = 24;

    /**
     * As a row holds them: the frame in the bubble, the reactions under it in the same body, which the meta adopts;
     * then laid out again.
     */
    private AirReactionsLayout reactions(final Entry e, final int... widths)
    {
        final LinearLayout home = new LinearLayout(context);
        home.setOrientation(LinearLayout.VERTICAL);
        home.addView(e.frame, wrap());
        // The gap between chips is a token: read through the tokens' context.
        final AirReactionsLayout chips = new AirReactionsLayout(BubbleTokens.context(context, 1f));
        chips.setId(R.id.reactions_row);
        for (final int width : widths)
        {
            chips.addView(new Pill(chips.getContext(), width));
        }
        home.addView(chips, wrap());
        e.frame.adoptReactions(chips);
        layOut(e);
        return chips;
    }

    private static int centre(final View view)
    {
        return view.getTop() + view.getHeight() / 2;
    }

    @Test
    public void reactions_stand_inside_the_bubble_before_the_edited_word_the_time_and_the_mark()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, true, true);
        final AirReactionsLayout chips = reactions(e, 30, 30);
        assertSame(e.frame, chips.getParent());
        assertTrue(chips.inside());
        assertTrue(e.frame.isMetaOnLastLine());
        // [chips][edited][time][mark] from the start of the meta to the end edge, 4 apart.
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(e.mark.getLeft() - GAP_IN_META, e.time.getRight());
        assertEquals(e.time.getLeft() - GAP_IN_META, e.edited.getRight());
        assertEquals(e.edited.getLeft() - GAP_IN_META, chips.getRight());
        assertEquals(30 + 4 + 30, chips.getWidth());
        // On the last line of the text, centred on the line of the time, 8 or more after the words.
        assertEquals(lastBaseline(text), timeBaseline(e));
        assertTrue(Math.abs(centre(chips) - centre(e.time)) <= 1);
        assertTrue(text.getRight() + GAP_TO_TEXT <= chips.getLeft());
        // The bubble grows for them: no taller than the text and the chips' line.
        assertTrue(e.frame.getHeight() <= Math.max(text.getBottom(), chips.getBottom()));
    }

    @Test
    public void a_bubble_is_as_wide_as_its_line_and_the_meta_with_its_reactions()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        final AirReactionsLayout chips = reactions(e, 30);
        layOutInBubble(e, WIDTH);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals((int) Math.ceil(text.getLayout().getLineMax(0)) + GAP_TO_TEXT + 30 + GAP_IN_META + metaWidth(e),
                     e.frame.getWidth());
        assertEquals(e.time.getLeft() - GAP_IN_META, chips.getRight());
    }

    @Test
    public void reactions_that_leave_the_last_line_no_room_put_the_meta_on_a_line_of_its_own()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        final AirReactionsLayout chips = reactions(e, 140, 140);
        // Without them the meta would stand on the line; with them the line has no room.
        final int line = (int) Math.ceil(text.getLayout().getLineMax(0));
        assertTrue(line + GAP_TO_TEXT + metaWidth(e) <= WIDTH);
        assertTrue(line + GAP_TO_TEXT + chips.getWidth() + GAP_IN_META + metaWidth(e) > WIDTH);
        assertFalse(e.frame.isMetaOnLastLine());
        assertTrue(e.frame.isMetaOnOwnLine());
        // On one line under the text, at the end edge, the chips before the time.
        assertTrue(chips.getTop() >= text.getBottom());
        assertEquals(WIDTH, e.mark.getRight());
        assertEquals(e.time.getLeft() - GAP_IN_META, chips.getRight());
        assertEquals(CHIP_HEIGHT, chips.getHeight());
        assertTrue(Math.abs(centre(chips) - centre(e.time)) <= 1);
        assertEquals(chips.getBottom(), e.frame.getHeight());
    }

    @Test
    public void reactions_wider_than_the_bubble_wrap_over_the_line_of_the_time_never_into_the_text()
    {
        final TextView text = text("Salam");
        final Entry e = entry(text, false, false, true);
        final AirReactionsLayout chips = reactions(e, 200, 200);
        assertTrue(e.frame.isMetaOnOwnLine());
        // Two lines of chips in what the time and the mark leave of the width.
        assertEquals(CHIP_HEIGHT + 4 + CHIP_HEIGHT, chips.getHeight());
        assertTrue(chips.getRight() <= e.time.getLeft() - GAP_IN_META);
        assertTrue(chips.getLeft() >= 0);
        // Their last line on the line of the time, the first over it, all of it under the text.
        assertTrue(Math.abs(chips.getBottom() - CHIP_HEIGHT / 2 - centre(e.time)) <= 1);
        assertTrue(chips.getTop() >= text.getBottom());
        assertEquals(chips.getBottom(), e.frame.getHeight());
    }

    @Test
    public void in_a_right_to_left_screen_the_reactions_stand_after_the_time_mirrored()
    {
        final TextView text = text("السلام عليكم");
        final Entry e = entry(text, true, false, true);
        final AirReactionsLayout chips = reactions(e, 30);
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(0, e.mark.getLeft());
        assertEquals(e.mark.getRight() + GAP_IN_META, e.time.getLeft());
        assertEquals(e.time.getRight() + GAP_IN_META, chips.getLeft());
        assertTrue(text.getLeft() + text.getLayout().getLineLeft(0) >= chips.getRight() + GAP_TO_TEXT);
    }

    @Test
    public void under_a_large_emoji_and_with_a_picture_without_a_caption_the_reactions_go_back_under_the_bubble()
    {
        final Entry e = entry(block(150, 60), false, false, true);
        final AirReactionsLayout chips = reactions(e, 30);
        final ViewGroup home = (ViewGroup) e.frame.getParent();
        assertSame(e.frame, chips.getParent());
        // A large emoji: its meta on a plate under it, the chips under the bubble, after it in the row.
        e.frame.setPlace(AirEntryMetaLayout.Place.UNDER, false);
        assertSame(home, chips.getParent());
        assertEquals(1, home.indexOfChild(chips));
        assertFalse(chips.inside());
        e.frame.setPlace(AirEntryMetaLayout.Place.BY_BODY, false);
        assertSame(e.frame, chips.getParent());
        assertTrue(chips.inside());
        // A photo, a video, a circle or an album without a caption, its meta on the line of its actions too.
        e.frame.setReactionsUnder(true);
        assertSame(home, chips.getParent());
        assertFalse(chips.inside());
        e.frame.setReactionsUnder(false);
        assertSame(e.frame, chips.getParent());
        // Over a picture with nothing under it.
        e.frame.setPlace(AirEntryMetaLayout.Place.OVER, false);
        assertSame(home, chips.getParent());
        // Back, the meta lays them out again, and a meta without them is as it was.
        e.frame.setPlace(AirEntryMetaLayout.Place.BY_BODY, false);
        layOut(e);
        assertEquals(e.time.getLeft() - GAP_IN_META, chips.getRight());
        chips.setVisibility(View.GONE);
        layOut(e);
        final Entry without = entry(block(150, 60), false, false, true);
        assertEquals(without.frame.getHeight(), e.frame.getHeight());
        assertEquals(without.time.getLeft(), e.time.getLeft());
        assertEquals(without.mark.getTop(), e.mark.getTop());
    }

    // ---- a paragraph without a letter (AirTextDirection) ----

    @Test
    public void figures_without_a_letter_run_left_to_right_in_a_right_to_left_screen_and_the_meta_takes_a_line()
    {
        final String place = HelperLocationMessage.coordinatesText(39.92077, 32.85411);
        assertEquals("39.92077, 32.85411", place);
        for (final String figures : new String[]{place, "+7 999 123 45 67", "15:30", "\u0661\u0665:\u0663\u0660"})
        {
            final TextView text = entryText(figures);
            final Entry e = entry(text, true, false, true);
            final Layout layout = text.getLayout();
            assertEquals(figures, Layout.DIR_LEFT_TO_RIGHT, layout.getParagraphDirection(0));
            // It starts at the left, as English does: the trailing side of this screen has no room for the meta.
            assertEquals(figures, 0, text.getLeft());
            assertEquals(figures, 0, Math.round(layout.getLineLeft(0)));
            assertFalse(figures, e.frame.isMetaOnLastLine());
            assertTrue(figures, e.frame.isMetaOnOwnLine());
            assertEquals(figures, 0, e.mark.getLeft());
            assertEquals(figures, text.getBottom(), metaTop(e));
        }
        // The groups keep their order: the latitude before the longitude, a phone number from its country code on.
        final TextView coordinates = entryText(place);
        entry(coordinates, true, false, false);
        assertTrue(x(coordinates, "39") < x(coordinates, "32"));
        final TextView phone = entryText("+7 999 123 45 67");
        entry(phone, true, false, false);
        assertTrue(x(phone, "999") < x(phone, "67"));
        // The platform's first-strong default, which this replaces, gave them the screen's direction: groups reversed.
        final TextView platform = text(place);
        entry(platform, true, false, false);
        assertEquals(Layout.DIR_RIGHT_TO_LEFT, platform.getLayout().getParagraphDirection(0));
        assertTrue(x(platform, "39") > x(platform, "32"));
    }

    @Test
    public void in_a_left_to_right_screen_figures_keep_the_meta_on_their_line()
    {
        final TextView text = entryText("15:30");
        final Entry e = entry(text, false, false, true);
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, text.getLayout().getParagraphDirection(0));
        assertTrue(e.frame.isMetaOnLastLine());
        assertEquals(lastBaseline(text), timeBaseline(e));
    }

    @Test
    public void signs_without_a_letter_or_a_figure_run_as_the_screen_does()
    {
        final TextView rtl = entryText("?!");
        final Entry inRtl = entry(rtl, true, false, true);
        assertEquals(Layout.DIR_RIGHT_TO_LEFT, rtl.getLayout().getParagraphDirection(0));
        assertTrue(inRtl.frame.isMetaOnLastLine());
        final TextView ltr = entryText("?!");
        final Entry inLtr = entry(ltr, false, false, true);
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, ltr.getLayout().getParagraphDirection(0));
        assertTrue(inLtr.frame.isMetaOnLastLine());
    }

    @Test
    public void a_letter_decides_before_a_figure()
    {
        // "The hour 15:30" in Arabic, and the figure first: right to left by the letters, in a left-to-right screen.
        for (final String words : new String[]{"\u0627\u0644\u0633\u0627\u0639\u0629 15:30",
                                               "15:30 \u0627\u0644\u0633\u0627\u0639\u0629"})
        {
            final TextView text = entryText(words);
            entry(text, false, false, true);
            assertEquals(words, Layout.DIR_RIGHT_TO_LEFT, text.getLayout().getParagraphDirection(0));
        }
        final TextView latin = entryText("At 15:30");
        entry(latin, true, false, true);
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, latin.getLayout().getParagraphDirection(0));
    }

    @Test
    public void each_paragraph_takes_its_own_direction()
    {
        // "Call me" in Arabic over a phone number, in a right-to-left screen.
        final TextView text = entryText("\u0627\u062A\u0635\u0644 \u0628\u064A\n+7 999 123 45 67");
        final Entry e = entry(text, true, false, true);
        final Layout layout = text.getLayout();
        assertEquals(2, layout.getLineCount());
        assertEquals(Layout.DIR_RIGHT_TO_LEFT, layout.getParagraphDirection(0));
        assertEquals(Layout.DIR_LEFT_TO_RIGHT, layout.getParagraphDirection(1));
        // The meta follows the last paragraph, which starts at the left: a line of its own.
        assertTrue(e.frame.isMetaOnOwnLine());
    }

    @Test
    public void the_rule_by_itself()
    {
        final AirTextDirection rtl = AirTextDirection.forInterface(true);
        final AirTextDirection ltr = AirTextDirection.forInterface(false);
        // Figures of any script: European, Arabic-Indic, Extended Arabic-Indic; a keycap holds one too.
        for (final String figures : new String[]{"15:30", "\u0661\u0665", "\u06F1\u06F5", "1\uFE0F\u20E3", "#1"})
        {
            assertFalse(figures, rtl.isRtl(figures, 0, figures.length()));
            assertFalse(figures, ltr.isRtl(figures, 0, figures.length()));
            assertFalse(figures, rtl.isRtl(figures.toCharArray(), 0, figures.length()));
        }
        // Emoji and signs: the screen's direction.
        for (final String signs : new String[]{"\uD83D\uDC4D\uD83D\uDE42", "?!", " "})
        {
            assertTrue(signs, rtl.isRtl(signs, 0, signs.length()));
            assertFalse(signs, ltr.isRtl(signs, 0, signs.length()));
        }
        // Letters: the first one with a direction, in either screen.
        assertTrue(ltr.isRtl("\u0645\u0631\u062D\u0628\u0627 15", 0, 8));
        assertFalse(rtl.isRtl("Salam 15", 0, 8));
        // Only the range asked about: the paragraph of figures after an Arabic one.
        final String two = "\u0645\u0631\u062D\u0628\u0627\n15:30";
        assertTrue(rtl.isRtl(two, 0, 5));
        assertFalse(rtl.isRtl(two, 6, 5));
    }
}
