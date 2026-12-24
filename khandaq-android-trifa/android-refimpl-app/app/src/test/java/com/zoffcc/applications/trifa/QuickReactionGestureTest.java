package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ArrayAdapter;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.vanniktech.emoji.emoji.Emoji;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md sections 2, 3 and 8): a double tap on a message of a row as the conversation
 * draws it, with the fingers' events in their real order and times. On the words it puts the double-tap reaction and a
 * second takes it back; on a link, a chip and a button it does what their taps do and puts nothing; a photo's tap
 * waits for the window of a double tap and opens once, within 350 ms of the lift, and a double tap there puts the
 * reaction and opens nothing; a line that takes none, Select and Off put nothing and wait for nothing. The screen
 * reader has the reaction as the first action of the message; the tick and the chip's motion come only when ours
 * changes; Saved Messages keep it through the function the bar of the menu calls, with no packet. The full list
 * offers no emoji a reaction cannot carry.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class QuickReactionGestureTest
{
    private static final String THUMBS = "\uD83D\uDC4D";
    private static final String FIRE = "\uD83D\uDD25";
    private static final String WORDS = "Salaam, the meeting is at noon https://example.com/plan";
    private static final String KEY = "d:41";

    private Context context;
    private AirBubbleRow row;
    private TextView words;
    private View picture;
    private View button;
    private ViewGroup chips;

    /** What the message holds, as the database would after each toggle. */
    private final AtomicReference<String> reactions = new AtomicReference<>();
    /** What a double tap puts now: null is a line that takes none, Select or Off. */
    private final AtomicReference<String> armed = new AtomicReference<>(THUMBS);
    private final List<String> toggled = new ArrayList<>();
    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger linkTaps = new AtomicInteger();
    private final AtomicInteger buttonTaps = new AtomicInteger();
    private final List<String> chipTaps = new ArrayList<>();
    private final AtomicInteger menus = new AtomicInteger();
    private OrmaDatabase ormaBefore;
    private float animatorScaleBefore;

    @Before
    public void drawTheRow()
    {
        ormaBefore = TrifaToxService.orma;
        animatorScaleBefore = ValueAnimator.getDurationScale();
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        context = AirReactionFacesTest.appContext();
        row = new AirBubbleRow(context);
        row.setId(R.id.layout_message_container);
        row.setOnLongClickListener(v -> {
            menus.incrementAndGet();
            return true;
        });
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        row.addView(body, wrap());
        final AirBubbleLayout bubble = new AirBubbleLayout(context);
        bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFD9EFEA, 0xFFC3E3DB, 0xFFF4F5F8, 0x420A0C10);
        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(12, 12, 12, 12);
        bubble.addView(column, wrap());
        body.addView(bubble, wrap());

        picture = new View(context);
        MediaTap.set(picture, new MediaTap(context, () -> false, opened::incrementAndGet, row), "Photo");
        column.addView(picture, new LinearLayout.LayoutParams(160, 120));

        words = new TextView(context);
        words.setId(R.id.m_text);
        words.setTextSize(16);
        final SpannableString shown = new SpannableString(WORDS);
        final int link = WORDS.indexOf("https://");
        shown.setSpan(new ClickableSpan()
        {
            @Override
            public void onClick(final View widget)
            {
                linkTaps.incrementAndGet();
            }
        }, link, WORDS.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        words.setText(shown);
        words.setMovementMethod(LinkMovementMethod.getInstance());
        column.addView(words, new LinearLayout.LayoutParams(260, ViewGroup.LayoutParams.WRAP_CONTENT));

        // A control of the message of its own, as the button of a file.
        button = new View(context);
        button.setOnClickListener(v -> buttonTaps.incrementAndGet());
        column.addView(button, new LinearLayout.LayoutParams(48, 48));

        final AirReactionsLayout chipRow = new AirReactionsLayout(context);
        chipRow.setId(R.id.reactions_row);
        body.addView(chipRow, wrap());
        chips = chipRow;

        activity.setContentView(row, new ViewGroup.LayoutParams(400, ViewGroup.LayoutParams.WRAP_CONTENT));
        idle(0);
        attach();
    }

    @After
    public void putItBack()
    {
        TrifaToxService.orma = ormaBefore;
        animatorScale(animatorScaleBefore);
    }

    /**
     * The system's scale of animations, as a person sets it in the developer options: 0 is no animation, which the
     * app reads as reduced motion (AirUi.reducedMotion). The window of a test may leave it at 0.
     */
    private static void animatorScale(final float scale)
    {
        try
        {
            ValueAnimator.class.getMethod("setDurationScale", float.class).invoke(null, scale);
        }
        catch (final ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** The row bound again, as the list binds it after a change: its chips, then its double tap. */
    private void attach()
    {
        drawAgain();
        idle(0);
    }

    /** As {@link #attach}, read before the frames that follow it: the test's looper runs a motion out in one idle. */
    private void drawAgain()
    {
        ChatReactionsUiHelper.bind_reactions_row(row, reactions.get(), null, chipTaps::add);
        QuickReactionApi.attach(row, KEY, armed::get, reactions::get, emoji -> {
            toggled.add(emoji);
            reactions.set(QuickReactionApi.toggledOwn(reactions.get(), emoji));
        });
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private float[] centreOf(final View view)
    {
        final Rect box = new Rect(0, 0, view.getWidth(), view.getHeight());
        row.offsetDescendantRectToMyCoords(view, box);
        return new float[]{box.exactCenterX(), box.exactCenterY()};
    }

    /** The middle of the character at {@code offset} of the words, in the row. */
    private float[] characterOf(final int offset)
    {
        final Layout layout = words.getLayout();
        assertNotNull(layout);
        final int line = layout.getLineForOffset(offset);
        final float x = (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f
                        + words.getTotalPaddingLeft();
        final float y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f + words.getTotalPaddingTop();
        final Rect box = new Rect(0, 0, 0, 0);
        row.offsetDescendantRectToMyCoords(words, box);
        return new float[]{box.left + x, box.top + y};
    }

    private float[] plainWords()
    {
        return characterOf(2);
    }

    private float[] theLink()
    {
        return characterOf(WORDS.indexOf("example"));
    }

    private void event(final int action, final float[] at, final long down)
    {
        final MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0], at[1], 0);
        row.dispatchTouchEvent(event);
        event.recycle();
    }

    /** A finger down for {@code held} ms and up; the time of the lift. */
    private long tap(final float[] at, final long held)
    {
        final long down = SystemClock.uptimeMillis();
        event(MotionEvent.ACTION_DOWN, at, down);
        idle(held);
        event(MotionEvent.ACTION_UP, at, down);
        return SystemClock.uptimeMillis();
    }

    private long tap(final float[] at)
    {
        return tap(at, 50);
    }

    private void doubleTap(final float[] at)
    {
        tap(at);
        idle(70);
        tap(at);
    }

    private String ours()
    {
        return HelperMessageReaction.actorEmoji(reactions.get(), HelperMessageReaction.OWN_MARKER);
    }

    // ---- where on the message ----

    @Test
    public void each_part_of_the_message_is_routed_to_what_the_vectors_name_it()
    {
        attach();
        reactions.set(QuickReactionApi.toggledOwn(null, FIRE));
        attach();
        assertEquals("words", at(plainWords()));
        assertEquals("link", at(theLink()));
        assertEquals("picture", at(centreOf(picture)));
        assertEquals("button", at(centreOf(button)));
        assertEquals("chip", at(centreOf(chips.getChildAt(0))));
        // The bubble round the words, where no part of its own stands: the padding of the column.
        final Rect bubble = new Rect(0, 0, words.getWidth(), words.getHeight());
        row.offsetDescendantRectToMyCoords(words, bubble);
        assertEquals("meta", at(new float[]{bubble.left - 6, bubble.top}));
        // The empty width of the row beside the bubble is no part of it.
        assertNull(at(new float[]{row.getWidth() - 2, 4}));
    }

    private String at(final float[] point)
    {
        return QuickReactionApi.partAt(row, point[0], point[1]);
    }

    // ---- what a double tap does ----

    @Test
    public void a_double_tap_on_the_words_puts_the_reaction_and_a_second_takes_it_back()
    {
        doubleTap(plainWords());
        assertEquals(Arrays.asList(THUMBS), toggled);
        assertEquals(THUMBS, ours());
        attach();
        idle(400);
        doubleTap(plainWords());
        assertEquals("one toggle a double tap, the bar's own rule", Arrays.asList(THUMBS, THUMBS), toggled);
        assertNull(ours());
        assertEquals(0, linkTaps.get());
    }

    @Test
    public void two_taps_too_far_apart_for_a_double_tap_put_nothing()
    {
        final float[] one = characterOf(0);
        final float[] other = characterOf(WORDS.indexOf("noon") + 1);
        assertTrue("as far apart as the test needs",
                   Math.hypot(other[0] - one[0], other[1] - one[1])
                   > ViewConfiguration.get(row.getContext()).getScaledDoubleTapSlop());
        tap(one);
        idle(70);
        tap(other);
        idle(500);
        assertTrue(toggled.isEmpty());
        assertNull(ours());
    }

    @Test
    public void a_tap_on_a_link_then_one_on_the_words_beside_it_put_nothing()
    {
        // Both taps of a double tap on what takes it (section 2.3): the first was the link's.
        final float[] link = theLink();
        final float[] beside = plainWordsNearest(link);
        assertTrue("as close as a double tap's",
                   Math.hypot(beside[0] - link[0], beside[1] - link[1])
                   <= ViewConfiguration.get(row.getContext()).getScaledDoubleTapSlop());
        assertEquals("words", at(beside));
        tap(link);
        idle(70);
        tap(beside);
        idle(500);
        assertEquals(1, linkTaps.get());
        assertTrue(toggled.isEmpty());
    }

    /** The middle of the character of the plain words, before the link, nearest {@code point}. */
    private float[] plainWordsNearest(final float[] point)
    {
        float[] best = null;
        double nearest = Double.MAX_VALUE;
        for (int offset = 0; offset < WORDS.indexOf("https://"); offset++)
        {
            if (Character.isWhitespace(WORDS.charAt(offset)))
            {
                continue;
            }
            final float[] at = characterOf(offset);
            final double distance = Math.hypot(at[0] - point[0], at[1] - point[1]);
            if (distance < nearest)
            {
                nearest = distance;
                best = at;
            }
        }
        return best;
    }

    @Test
    public void a_tap_on_the_words_puts_nothing()
    {
        tap(plainWords());
        idle(500);
        tap(plainWords());
        idle(500);
        assertTrue(toggled.isEmpty());
    }

    @Test
    public void a_double_tap_on_a_link_a_chip_and_a_button_does_what_their_taps_do_and_puts_nothing()
    {
        reactions.set(QuickReactionApi.toggledOwn(null, FIRE));
        attach();
        doubleTap(theLink());
        idle(500);
        assertEquals(2, linkTaps.get());
        doubleTap(centreOf(button));
        idle(500);
        assertEquals(2, buttonTaps.get());
        doubleTap(centreOf(chips.getChildAt(0)));
        idle(500);
        assertEquals(Arrays.asList(FIRE, FIRE), chipTaps);
        assertTrue("no reaction from any of them", toggled.isEmpty());
    }

    @Test
    public void a_tap_on_a_photo_waits_for_the_window_and_opens_it_once_within_350_ms_of_the_lift()
    {
        final long lifted = tap(centreOf(picture));
        assertEquals("nothing opens at the lift: a second tap may come", 0, opened.get());
        long waited = 0;
        while ((opened.get() == 0) && (waited < 1000))
        {
            idle(5);
            waited = SystemClock.uptimeMillis() - lifted;
        }
        System.out.println("QuickReaction: a photo opened " + waited + " ms after the lift of a tap of 50 ms");
        assertEquals(1, opened.get());
        assertTrue("opened " + waited + " ms after the lift", waited <= 350);
        assertTrue("opened " + waited + " ms after the lift, once the window passed", waited >= 200);
        idle(1000);
        assertEquals("once", 1, opened.get());
        assertTrue(toggled.isEmpty());
    }

    @Test
    public void a_double_tap_on_a_photo_puts_the_reaction_and_opens_nothing()
    {
        doubleTap(centreOf(picture));
        idle(1000);
        assertEquals(0, opened.get());
        assertEquals(Arrays.asList(THUMBS), toggled);
    }

    @Test
    public void a_long_press_on_a_photo_opens_the_menu_and_never_the_photo()
    {
        tap(centreOf(picture), 900);
        idle(1000);
        assertEquals(1, menus.get());
        assertEquals(0, opened.get());
        assertTrue(toggled.isEmpty());
    }

    @Test
    public void where_the_line_takes_none_in_select_and_with_off_nothing_reacts_and_nothing_waits()
    {
        armed.set(null);
        attach();
        tap(centreOf(picture));
        assertEquals("a photo opens at the lift, as today", 1, opened.get());
        idle(500);
        doubleTap(plainWords());
        doubleTap(centreOf(picture));
        idle(1000);
        assertTrue(toggled.isEmpty());
        assertNull(ours());
    }

    @Test
    public void a_row_used_again_for_another_message_forgets_the_tap_it_held()
    {
        tap(centreOf(picture));
        QuickReactionApi.attach(row, null, null, null, null);
        idle(1000);
        assertEquals("the held tap of the message before opens nothing", 0, opened.get());
    }

    @Test
    public void the_same_message_drawn_again_keeps_the_tap_it_held()
    {
        // A row is drawn again for its own message as its state changes (a receipt, the progress of its file).
        tap(centreOf(picture));
        attach();
        idle(1000);
        assertEquals("the photo still opens once", 1, opened.get());
        assertTrue(toggled.isEmpty());
    }

    // ---- the screen reader (section 2.6) ----

    private AccessibilityNodeInfo.AccessibilityAction action()
    {
        final AccessibilityNodeInfo info = row.createAccessibilityNodeInfo();
        AccessibilityNodeInfo.AccessibilityAction first = null;
        for (final AccessibilityNodeInfo.AccessibilityAction one : info.getActionList())
        {
            if ((one.getId() >>> 24) == 0x7f)
            {
                first = one;
                break;
            }
        }
        if ((first == null) || (first.getId() != QuickReactionApi.id("kq_quick_reaction_action")))
        {
            return null;
        }
        return first;
    }

    @Test
    public void the_screen_reader_has_the_reaction_as_the_first_action_of_the_message()
    {
        final AccessibilityNodeInfo.AccessibilityAction react = action();
        assertNotNull("the first action of the message's own", react);
        assertEquals("React with " + THUMBS, react.getLabel().toString());
        assertTrue(row.performAccessibilityAction(react.getId(), null));
        assertEquals(Arrays.asList(THUMBS), toggled);
        attach();
        final AccessibilityNodeInfo.AccessibilityAction remove = action();
        assertNotNull(remove);
        assertEquals("Remove reaction " + THUMBS, remove.getLabel().toString());
        assertTrue(row.performAccessibilityAction(remove.getId(), null));
        assertNull(ours());

        armed.set(null);
        attach();
        assertNull("none where a double tap puts none", action());
        assertFalse(row.performAccessibilityAction(QuickReactionApi.id("kq_quick_reaction_action"), null));
        assertEquals(2, toggled.size());
    }

    // ---- the feedback (section 3) ----

    @Test
    public void the_tick_and_the_motion_come_only_when_ours_changes()
    {
        animatorScale(1f);
        doubleTap(plainWords());
        assertEquals(HapticFeedbackConstants.CONFIRM, shadowOf(row).lastHapticFeedbackPerformed());
        // The row drawn again with the chip: it comes in from 0.6 with a fade, in the state time.
        drawAgain();
        final View chip = chips.getChildAt(0);
        assertEquals(THUMBS, chip.getTag(QuickReactionApi.id("kq_reaction_chip_emoji")));
        assertEquals(0.6f, chip.getScaleX(), 0.001f);
        assertEquals(0.6f, chip.getScaleY(), 0.001f);
        assertEquals(0f, chip.getAlpha(), 0.001f);
        assertEquals("kq_dur_state", 200L, chip.animate().getDuration());
        idle(260);
        assertEquals(1f, chip.getScaleX(), 0.001f);
        assertEquals(1f, chip.getAlpha(), 0.001f);
        // Drawn again without a double tap: no motion.
        drawAgain();
        final View again = chips.getChildAt(0);
        assertEquals(1f, again.getAlpha(), 0.001f);
        assertEquals(1f, again.getScaleX(), 0.001f);
        // Taken back: the chip that held ours alone fades at once, in the tap time.
        idle(400);
        doubleTap(plainWords());
        idle(150);
        assertEquals(0f, again.getAlpha(), 0.001f);
    }

    @Test
    public void with_reduced_motion_the_chip_comes_in_with_a_fade_alone()
    {
        animatorScale(0f);
        doubleTap(plainWords());
        assertEquals(THUMBS, ours());
        // The row drawn again with the chip, read before the frame of its fade.
        drawAgain();
        final View chip = chips.getChildAt(0);
        assertEquals(THUMBS, chip.getTag(QuickReactionApi.id("kq_reaction_chip_emoji")));
        assertEquals("a fade", 0f, chip.getAlpha(), 0.001f);
        assertEquals("no change of size", 1f, chip.getScaleX(), 0.001f);
        assertEquals(1f, chip.getScaleY(), 0.001f);
        assertEquals("kq_dur_reduced_max", 120L, chip.animate().getDuration());
        idle(130);
        assertEquals(1f, chip.getAlpha(), 0.001f);
    }

    @Test
    public void a_double_tap_that_changes_nothing_gives_no_tick()
    {
        // A message of twelve emoji, none of them ours: a thirteenth goes nowhere.
        final StringBuilder twelve = new StringBuilder("[");
        for (int i = 0; i < 12; i++)
        {
            twelve.append(i == 0 ? "" : ",").append("{\"e\":\"").append(new String(Character.toChars(0x1F600 + i)))
                  .append("\",\"p\":[\"").append(String.format("%064X", i + 1)).append("\"]}");
        }
        reactions.set(twelve.append("]").toString());
        attach();
        doubleTap(plainWords());
        assertEquals(Arrays.asList(THUMBS), toggled);
        assertNull(ours());
        assertNotEquals(HapticFeedbackConstants.CONFIRM, shadowOf(row).lastHapticFeedbackPerformed());
    }

    // ---- Saved Messages, through the function of the bar ----

    @Test
    public void a_double_tap_on_a_note_of_saved_messages_keeps_ours_through_the_bars_function_and_sends_nothing()
            throws Exception
    {
        final InMemoryOrma db = new InMemoryOrma();
        final Message note = new Message();
        note.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        note.direction = 1;
        note.message_id = 3;
        note.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        note.text = "the list for tomorrow";
        note.id = db.insertIntoMessage(note);
        TrifaToxService.orma = db;
        QuickReactionApi.attachDirect(row, note);

        doubleTap(plainWords());
        drain();
        Message kept = db.selectFromMessage().idEq(note.id).toList().get(0);
        assertEquals(THUMBS, HelperMessageReaction.actorEmoji(kept.reactions, HelperMessageReaction.OWN_MARKER));
        assertFalse("nothing waits to go: Saved Messages send no packet", kept.reactions_pending);

        QuickReactionApi.attachDirect(row, kept);
        idle(400);
        doubleTap(plainWords());
        drain();
        kept = db.selectFromMessage().idEq(note.id).toList().get(0);
        assertNull(HelperMessageReaction.actorEmoji(kept.reactions, HelperMessageReaction.OWN_MARKER));
    }

    private static void drain() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        HelperMessageReaction.reaction_executor.execute(done::countDown);
        assertTrue(done.await(5, TimeUnit.SECONDS));
    }

    // ---- the full list (D13) ----

    @Test
    public void the_full_list_leaves_out_every_emoji_a_reaction_cannot_carry()
    {
        final Emoji thumbs = new Emoji(new int[]{0x1F44D}, new String[]{"thumbsup"}, 0, false);
        final Emoji family = new Emoji(new int[]{0x1F468, 0x200D, 0x1F469, 0x200D, 0x1F467}, new String[]{"family"}, 0,
                                       false);
        final Emoji flag = new Emoji(new int[]{0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F},
                                     new String[]{"england"}, 0, false);
        final GridView page = new GridView(context);
        final ArrayAdapter<Emoji> emoji = new ArrayAdapter<>(context, 0, new ArrayList<>(
                Arrays.asList(thumbs, family, flag)));
        page.setAdapter(emoji);
        QuickReactionApi.leaveOutLongOf(page);
        assertEquals(1, emoji.getCount());
        assertEquals(thumbs, emoji.getItem(0));
        // The recents filled anew: left out again.
        emoji.clear();
        emoji.addAll(family, thumbs);
        assertEquals(1, emoji.getCount());
        assertEquals(thumbs, emoji.getItem(0));
        assertTrue(QuickReactionApi.carried(THUMBS));
        assertFalse(QuickReactionApi.carried(family.getUnicode()));
        assertFalse(QuickReactionApi.carried(""));
        assertFalse(QuickReactionApi.carried(null));
    }

    // ---- the words of the action ----

    @Test
    public void the_action_says_remove_where_ours_is_that_emoji_already()
    {
        assertEquals("React with " + THUMBS, QuickReactionApi.actionLabel(context, THUMBS, null));
        final String ours = QuickReactionApi.toggledOwn(null, THUMBS);
        assertEquals("Remove reaction " + THUMBS, QuickReactionApi.actionLabel(context, THUMBS, ours));
        assertEquals("React with " + FIRE, QuickReactionApi.actionLabel(context, FIRE, ours));
    }
}
