package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityNodeProviderCompat;
import androidx.customview.widget.ExploreByTouchHelper;
import androidx.test.core.app.ApplicationProvider;

import com.luseen.autolinklibrary.AutoLinkMode;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 30.11.2026): the members a service line names, on the text of the entry (AirSystemLine): a tap on a
 * name gives the holder's tap the member's key, TalkBack has each such name as a button of its own, and our own name,
 * a name without a key and a line stored before are words. The app's resources are not loaded in the unit tests, so
 * the tone, the face and the words of a button come from a style of the test's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirSystemLineTest
{
    private static final String PERSON_A = "DFE8032B0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF012379E5";
    private static final String PERSON_C = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String SELF = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final int PERSON_A_TONE = 0xFF0B6E4F;
    private static final int OTHER_TONE = 0xFF3446A8;
    private static final int WIDTH = 1000;

    private static final AirSystemLine.Style STYLE = new AirSystemLine.Style()
    {
        @Override
        public int colorOf(final String key)
        {
            return PERSON_A.equals(key) ? PERSON_A_TONE : OTHER_TONE;
        }

        @Override
        public Typeface faceOf(final String name)
        {
            return Typeface.DEFAULT_BOLD;
        }

        @Override
        public String buttonLabel(final String name)
        {
            return "Open menu for " + name;
        }
    };

    private Context context;
    private final List<String> opened = new ArrayList<>();
    private final AirSystemLine.MemberTap tap = (from, key) -> opened.add(key);

    @BeforeClass
    public static void installTheEmojiSet()
    {
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        opened.clear();
    }

    // ---- a tap ----

    @Test
    public void a_tap_on_a_name_opens_that_member_and_a_tap_beside_it_opens_none()
    {
        final GroupSystemLine.Rendered line = joined(PERSON_A, "Ample");
        final TextView text = bound(line, SELF, null);
        // Not a link: no movement method and no clickable span; the tap is matched by where the name's words are.
        assertNull(text.getMovementMethod());
        assertEquals(0, spans(text, ClickableSpan.class).length);

        tapAt(text, line.names.get(0));
        assertEquals(Collections.singletonList(PERSON_A), opened);

        // A long press on the name is the entry's (its actions), not a tap.
        press(text, line.names.get(0), ViewConfiguration.getLongPressTimeout() + 100);
        assertEquals(Collections.singletonList(PERSON_A), opened);

        // On the words of the line: nothing opens.
        final Layout layout = text.getLayout();
        final int at = line.text.indexOf("group");
        final float x = (layout.getPrimaryHorizontal(at) + layout.getPrimaryHorizontal(at + 4)) / 2f;
        tap(text, x + text.getTotalPaddingLeft(), middleOfLine(text, layout.getLineForOffset(at)));
        assertEquals(Collections.singletonList(PERSON_A), opened);

        // The touch is the text's, as on any entry's text; a long press on it is the entry's (the holder's).
        assertTrue(text.isClickable());
        assertTrue(text.isLongClickable());
        assertFalse(text.hasOnClickListeners());
    }

    @Test
    public void each_of_two_names_opens_its_own_member()
    {
        final GroupSystemLine.Rendered line = GroupSystemLine.render("%2$s removed %1$s",
                Arrays.asList(GroupSystemLine.Arg.member(PERSON_A, "Ample"), GroupSystemLine.Arg.member(PERSON_C, "Ample")),
                null);
        final TextView text = bound(line, SELF, null);
        tapAt(text, line.names.get(1));
        tapAt(text, line.names.get(0));
        assertEquals(Arrays.asList(PERSON_A, PERSON_C), opened);
    }

    // ---- what is words ----

    @Test
    public void our_own_name_a_name_without_a_key_and_a_line_stored_before_are_words()
    {
        for (final GroupSystemLine.Rendered line : new GroupSystemLine.Rendered[]{
                joined(SELF, "Me"), joined(null, "Ample"), GroupSystemLine.Rendered.plain("Ample joined the group")})
        {
            final TextView text = bound(line, SELF.toLowerCase(), null);
            assertEquals(line.text, text.getText().toString());
            assertEquals(0, spans(text, AirSystemLine.NameSpan.class).length);
            assertEquals(0, spans(text, ClickableSpan.class).length);
            assertEquals(0, spans(text, AirAdapter.FaceSpan.class).length);
            assertNull(text.getMovementMethod());
            assertNull(AirSystemLine.buttonsOf(text));
            assertFalse(ViewCompat.hasAccessibilityDelegate(text));
            if (!line.names.isEmpty())
            {
                tapAt(text, line.names.get(0));
            }
        }
        assertTrue(opened.isEmpty());
    }

    @Test
    public void without_the_holders_tap_no_name_opens()
    {
        final TextView text = new AirEntryTextView(context);
        AirSystemLine.bind(text, joined(PERSON_A, "Ample"), SELF, STYLE, null, null);
        assertEquals(0, spans(text, AirSystemLine.NameSpan.class).length);
        assertNull(AirSystemLine.buttonsOf(text));
    }

    @Test
    public void a_member_named_like_a_link_a_quote_or_a_place_gives_a_line_of_words_only()
    {
        // Audit A-1: the line is never read as a message, also in a row that showed a message with a link before.
        for (final String hostile : new String[]{"www.evil.example", "[KQ|1|AAAA|0|Admin]x", "khandaq-location:1,2"})
        {
            for (final GroupSystemLine.Rendered line : new GroupSystemLine.Rendered[]{
                    joined(PERSON_A, hostile), GroupSystemLine.Rendered.plain(hostile + " joined the group")})
            {
                final AirEntryTextView text = new AirEntryTextView(context);
                text.addAutoLinkMode(AutoLinkMode.MODE_URL);
                text.setAutoLinkText("see https://e.example");
                assertTrue(spans(text, ClickableSpan.class).length > 0);
                assertNotNull(text.getMovementMethod());

                AirSystemLine.bind(text, line, SELF, STYLE, tap, null);
                assertEquals(line.text, text.getText().toString());
                // KHANDAQ (docs/NAMES.md 5): a member's name cleaned; a line stored before as words, as it reads.
                assertTrue(text.getText().toString().contains(
                        line.names.isEmpty() ? hostile : NameRules.sanitizeIncomingName(hostile)));
                assertNull(text.getMovementMethod());
                assertEquals(0, spans(text, ClickableSpan.class).length);
                assertEquals(0, spans(text, URLSpan.class).length);
                assertEquals(0, text.getAutoLinkMask());
            }
            // Copied, forwarded and quoted as it is shown: a line stored before keeps the name as it reads.
            final String stored = hostile + " joined the group";
            assertEquals(stored,
                         GroupMessageLayoutHelper.plainTextForMessage(context, GroupSystemLineTest.systemRow(stored)));
        }
        // A member's message is copied as before, without its quote's header.
        final GroupMessage message = GroupSystemLineTest.systemRow("[KQ|1|AAAA|0|Admin]x");
        message.tox_group_peer_pubkey = PERSON_C;
        assertEquals(GroupMentionHelper.cleanForClipboard(message.text),
                     GroupMessageLayoutHelper.plainTextForMessage(context, message));
    }

    // ---- how a name looks ----

    @Test
    public void a_name_is_in_the_members_tone_a_step_bolder_and_not_underlined()
    {
        final GroupSystemLine.Rendered line = joined(PERSON_A, "Ample");
        final TextView text = bound(line, SELF, null);
        final GroupSystemLine.Name name = line.names.get(0);
        final Spanned shown = (Spanned) text.getText();
        final AirSystemLine.NameSpan[] links = shown.getSpans(0, shown.length(), AirSystemLine.NameSpan.class);
        assertEquals(1, links.length);
        assertEquals(PERSON_A, links[0].key);
        assertEquals(name.start, shown.getSpanStart(links[0]));
        assertEquals(name.end, shown.getSpanEnd(links[0]));
        final TextPaint paint = new TextPaint();
        paint.setUnderlineText(true);
        links[0].updateDrawState(paint);
        assertEquals(PERSON_A_TONE, paint.getColor());
        assertFalse(paint.isUnderlineText());
        final AirAdapter.FaceSpan[] faces = shown.getSpans(0, shown.length(), AirAdapter.FaceSpan.class);
        assertEquals(1, faces.length);
        assertEquals(name.start, shown.getSpanStart(faces[0]));
        assertEquals(name.end, shown.getSpanEnd(faces[0]));
        // The isolates and the words of the line keep the line's look.
        assertEquals(0, shown.getSpans(0, name.start, CharacterStyle.class).length);
        assertEquals(0, shown.getSpans(name.end, shown.length(), CharacterStyle.class).length);
    }

    @Test
    public void markup_in_a_name_is_shown_cleaned_as_words()
    {
        for (final String hostile : new String[]{"<b>Ample</b>", "<script>alert(1)</script>", "https://e.example @all"})
        {
            final GroupSystemLine.Rendered line = joined(PERSON_A, hostile);
            final TextView text = bound(line, SELF, null);
            final String shown = text.getText().toString();
            final GroupSystemLine.Name name = line.names.get(0);
            // KHANDAQ (docs/NAMES.md 5): what the rules leave of it, "b PersonA b".
            assertEquals(NameRules.sanitizeIncomingName(hostile), shown.substring(name.start, name.end));
            assertEquals(GroupSystemLine.FSI, shown.charAt(name.start - 1));
            assertEquals(GroupSystemLine.PDI, shown.charAt(name.end));
            // Only the name's own spans: no bold of a tag, no link of an address, no mention.
            for (final Object span : spans(text, CharacterStyle.class))
            {
                assertTrue(span.getClass().getName(),
                           span instanceof AirSystemLine.NameSpan || span instanceof AirAdapter.FaceSpan);
            }
        }
    }

    @Test
    public void the_chats_search_is_marked_in_the_line()
    {
        // The mark's colours are tokens (ChatSearchMarks.mark, W9): read through the tokens' context.
        context = BubbleTokens.context(context, 1f);
        final GroupSystemLine.Rendered line = joined(PERSON_A, "Ample");
        final TextView text = bound(line, SELF, "JOINED");
        final Spanned shown = (Spanned) text.getText();
        final BackgroundColorSpan[] marks = shown.getSpans(0, shown.length(), BackgroundColorSpan.class);
        assertEquals(1, marks.length);
        assertEquals(line.text.indexOf("joined"), shown.getSpanStart(marks[0]));
        // The name still opens the member.
        assertEquals(1, shown.getSpans(0, shown.length(), AirSystemLine.NameSpan.class).length);
    }

    // ---- TalkBack ----

    @Test
    public void talkback_has_each_name_as_a_button_that_opens_the_member()
    {
        final GroupSystemLine.Rendered line = GroupSystemLine.render("%1$s and %2$s",
                Arrays.asList(GroupSystemLine.Arg.member(PERSON_A, "Ample"), GroupSystemLine.Arg.member(PERSON_C, "Birch")),
                null);
        final TextView text = bound(line, SELF, null);
        final AirSystemLine.NameButtons buttons = AirSystemLine.buttonsOf(text);
        assertNotNull(buttons);
        assertTrue(ViewCompat.hasAccessibilityDelegate(text));
        assertNotNull(text.getAccessibilityNodeProvider());
        final AccessibilityNodeProviderCompat provider = buttons.getAccessibilityNodeProvider(text);
        assertNotNull(provider);

        // The text holds the buttons and says nothing itself: the row says the line.
        final AccessibilityNodeInfoCompat host = provider.createAccessibilityNodeInfo(ExploreByTouchHelper.HOST_ID);
        assertNull(host.getText());
        assertNull(host.getContentDescription());
        assertFalse(host.isClickable());
        assertFalse(host.isLongClickable());
        assertEquals(2, host.getChildCount());

        final String[] labels = {"Open menu for Ample", "Open menu for Birch"};
        for (int id = 0; id < 2; id++)
        {
            final AccessibilityNodeInfoCompat node = provider.createAccessibilityNodeInfo(id);
            assertEquals(labels[id], String.valueOf(node.getContentDescription()));
            assertEquals(Button.class.getName(), String.valueOf(node.getClassName()));
            assertTrue(node.isClickable());
            // Over the words of the name (asked of the buttons themselves: Robolectric's copy of a node, which the
            // provider hands out, drops its bounds in the parent).
            final AccessibilityNodeInfoCompat own = AccessibilityNodeInfoCompat.obtain();
            buttons.onPopulateNodeForVirtualView(id, own);
            final Rect box = new Rect();
            own.getBoundsInParent(box);
            final GroupSystemLine.Name name = line.names.get(id);
            final Layout layout = text.getLayout();
            final float middle = (layout.getPrimaryHorizontal(name.start) + layout.getPrimaryHorizontal(name.end)) / 2f;
            assertFalse(box.isEmpty());
            assertTrue(box.contains((int) middle + text.getTotalPaddingLeft(),
                                    (int) middleOfLine(text, layout.getLineForOffset(name.start))));
        }
        assertTrue(provider.performAction(1, AccessibilityNodeInfoCompat.ACTION_CLICK, null));
        assertTrue(provider.performAction(0, AccessibilityNodeInfoCompat.ACTION_CLICK, null));
        assertEquals(Arrays.asList(PERSON_C, PERSON_A), opened);
    }

    @Test
    public void the_full_name_is_said_when_the_line_cuts_it()
    {
        final String full = "Abdurrahman ibn Abdulmuttalib ibn Hashim al-Qurashi";
        final TextView text = bound(joined(PERSON_A, full), SELF, null);
        final AccessibilityNodeInfoCompat node =
                AirSystemLine.buttonsOf(text).getAccessibilityNodeProvider(text).createAccessibilityNodeInfo(0);
        // KHANDAQ (docs/NAMES.md 5): the name as the rules leave it, its hyphen between two letters with it.
        assertEquals("Open menu for " + full, String.valueOf(node.getContentDescription()));
        assertFalse(text.getText().toString().contains(full));
    }

    @Test
    public void a_row_used_again_for_another_entry_has_no_buttons_left()
    {
        final TextView text = bound(joined(PERSON_A, "Ample"), SELF, null);
        assertNotNull(AirSystemLine.buttonsOf(text));
        AirSystemLine.clear(text);
        assertNull(AirSystemLine.buttonsOf(text));
        // No buttons left for TalkBack: the text is a plain text again.
        assertNull(text.getAccessibilityNodeProvider());
        // And again for a line: its own buttons, once.
        AirSystemLine.bind(text, joined(PERSON_C, "Birch"), SELF, STYLE, tap, null);
        final AirSystemLine.NameButtons again = AirSystemLine.buttonsOf(text);
        assertEquals(1, again.count());
        AirSystemLine.bind(text, GroupSystemLine.Rendered.plain("Birch joined the group"), SELF, STYLE, tap, null);
        assertNull(AirSystemLine.buttonsOf(text));
    }

    // ---- helpers ----

    private static GroupSystemLine.Rendered joined(final String key, final String name)
    {
        return GroupSystemLine.render("%1$s joined the group",
                                      Collections.singletonList(GroupSystemLine.Arg.member(key, name)), null);
    }

    private TextView bound(final GroupSystemLine.Rendered line, final String selfKey, final String query)
    {
        final AirEntryTextView text = new AirEntryTextView(context);
        // As in a row of the list, so that the text can be bound again once it is laid out.
        text.setLayoutParams(new ViewGroup.LayoutParams(WIDTH, ViewGroup.LayoutParams.WRAP_CONTENT));
        AirSystemLine.bind(text, line, selfKey, STYLE, tap, query);
        text.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        text.layout(0, 0, WIDTH, text.getMeasuredHeight());
        return text;
    }

    private static Object[] spans(final TextView text, final Class<?> type)
    {
        final CharSequence shown = text.getText();
        return shown instanceof Spanned ? ((Spanned) shown).getSpans(0, shown.length(), type) : new Object[0];
    }

    private static float middleOfLine(final TextView text, final int line)
    {
        final Layout layout = text.getLayout();
        return text.getTotalPaddingTop() + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
    }

    private static void tapAt(final TextView text, final GroupSystemLine.Name name)
    {
        press(text, name, 50);
    }

    private static void press(final TextView text, final GroupSystemLine.Name name, final long millis)
    {
        final Layout layout = text.getLayout();
        final float x = (layout.getPrimaryHorizontal(name.start) + layout.getPrimaryHorizontal(name.end)) / 2f;
        touch(text, x + text.getTotalPaddingLeft(), middleOfLine(text, layout.getLineForOffset(name.start)), millis);
    }

    private static void tap(final TextView text, final float x, final float y)
    {
        touch(text, x, y, 50);
    }

    private static void touch(final TextView text, final float x, final float y, final long millis)
    {
        final long now = SystemClock.uptimeMillis();
        final MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        final MotionEvent up = MotionEvent.obtain(now, now + millis, MotionEvent.ACTION_UP, x, y, 0);
        text.dispatchTouchEvent(down);
        text.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }
}
